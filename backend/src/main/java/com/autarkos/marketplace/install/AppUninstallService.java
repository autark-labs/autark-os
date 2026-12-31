package com.autarkos.marketplace.install;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.network.tailscale.TailscaleServeResult;
import com.autarkos.network.tailscale.TailscaleService;

class AppUninstallService {

    private final InstalledAppRepository repository;
    private final DockerComposeExecutor composeExecutor;
    private final TailscaleService tailscaleService;
    private final PrivateAccessStateResolver privateAccessStateResolver;
    private final ActivityLogService activityLogService;
    private final DockerInventoryService dockerInventory;

    AppUninstallService(
            InstalledAppRepository repository,
            DockerComposeExecutor composeExecutor,
            TailscaleService tailscaleService,
            ActivityLogService activityLogService,
            DockerInventoryService dockerInventory) {
        this.repository = repository;
        this.composeExecutor = composeExecutor;
        this.tailscaleService = tailscaleService;
        this.privateAccessStateResolver = new PrivateAccessStateResolver(repository, tailscaleService);
        this.activityLogService = activityLogService;
        this.dockerInventory = dockerInventory;
    }

    InstallModels.UninstallPlan uninstallPlan(InstalledApp app) {
        return new InstallModels.UninstallPlan(app.appId(), app.appName(),
                "Remove the containers and keep the app’s folders on disk.", false,
                "No automatic checkpoint is created. Data stored only inside containers will be lost.",
                List.of("Stop the app containers", "Remove the Compose project"),
                List.of("App folders in " + app.runtimePath(), "Historical activity events"),
                List.of("Save any files you need from inside the containers before removing them."));
    }

    AppActionResult uninstall(InstalledApp app, InstallModels.InstallSettings settings, Path composeFile) {
        List<String> logs = new java.util.ArrayList<>();
        dockerInventory.requireFresh().requireMutationOwnership(app.appId());
        if (settings.tailscaleEnabled() || settings.privateAccessUrl() != null) {
            TailscaleServeResult disableResult = disablePrivateAccessMapping(app, settings);
            logs.addAll(disableResult.output());
        }
        if (!AppRuntimeFiles.isComposeFile(composeFile)) {
            throw new InstallationException("Autark-OS will not remove this app because its original Compose configuration is missing. Recover the managed app contract first.");
        }
        RuntimeModels.DockerComposeResult result = composeExecutor.down(composeFile, app.composeProject());
        logs.addAll(result.output());
        if (result.successful()) {
            String preserved = "declared app data was kept on disk";
            repository.completeUninstall(app.appId(), "Removed containers for " + app.appName() + "; " + preserved + ".");
            activitySuccess("uninstalled", "Uninstalled " + app.appName(), "Removed containers; " + preserved + ".", app.appId());
            String message = app.appName() + " was removed from Autark-OS. Declared app data was kept on disk.";
            return new AppActionResult(app.appId(), "uninstall", "removed", message, null, logs, Instant.now());
        }
        repository.recordEvent(app.appId(), "uninstall_failed", String.join("\n", result.output()));
        activityWarning("uninstall_failed", "Uninstall failed for " + app.appName(), failureReason(result.output()), app.appId());
        throw new InstallationException("Could not uninstall " + app.appName() + ". Check the recent activity for details.");
    }

    private TailscaleServeResult disablePrivateAccessMapping(InstalledApp app, InstallModels.InstallSettings settings) {
        String localUrl = firstPresent(settings.accessUrl(), app.accessUrl());
        Integer port = privateAccessStateResolver.resolve(app.appId(), settings, localUrl).expectedHttpsPort();
        if (port == null) {
            throw new InstallationException("Private link ownership could not be confirmed. No mapping was removed.");
        }
        Integer localPort = settings.expectedLocalPort() != null ? settings.expectedLocalPort() : AppPrivateAccessPorts.portFromUrl(localUrl);
        if (localPort == null) throw new InstallationException("Private link ownership could not be confirmed. No mapping was removed.");
        tailscaleService.invalidateServeConfig();
        var config = tailscaleService.serveConfig();
        var mappings = config.mappings().stream().filter(mapping -> java.util.Objects.equals(mapping.servePort(), port)).toList();
        // A request can predate Tailscale installation. Never disable a guessed port.
        if (settings.privateAccessUrl() == null && mappings.isEmpty()
                && (config.available() || "not_installed".equals(config.status()))) {
            return new TailscaleServeResult(true, null, "No private link was configured.", List.of());
        }
        if (!config.available() || (!mappings.isEmpty() && (mappings.size() != 1 || settings.privateAccessUrl() == null
                || !mappings.getFirst().matchesNodeProxy(settings.privateAccessUrl(), localPort)))) {
            throw new InstallationException("Private link ownership could not be confirmed. No mapping was removed. Review private links in Access.");
        }
        TailscaleServeResult result = tailscaleService.disableHttps(port, localPort);
        if (!result.configured()) {
            repository.recordEvent(app.appId(), "private_access_disable_failed", result.message());
            activityWarning("private_access_disable_failed", "Private link removal failed for " + app.appName(), result.message(), app.appId());
            throw new InstallationException(result.message());
        }
        return result;
    }

    private String failureReason(List<String> output) {
        String reason = output == null ? "" : String.join("\n", output).trim();
        return firstPresent(reason, "The operation failed without returning details.");
    }

    private String firstPresent(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private void activitySuccess(String action, String title, String message, String appId) {
        activityLogService.success("applications", action, title, message, appId);
    }

    private void activityWarning(String action, String title, String message, String appId) {
        activityLogService.warning("applications", action, title, message, appId);
    }
}
