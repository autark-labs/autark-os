package com.autarkos.marketplace.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.backups.BackupArchiveService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.network.tailscale.TailscaleServeResult;
import com.autarkos.network.tailscale.TailscaleService;

class AppUninstallService {

    private final InstalledAppRepository repository;
    private final DockerComposeExecutor composeExecutor;
    private final RuntimeLayout runtimeLayout;
    private final TailscaleService tailscaleService;
    private final PrivateAccessStateResolver privateAccessStateResolver;
    private final ActivityLogService activityLogService;
    private final RecoveryOperationCoordinator recoveryOperations;
    private final BackupArchiveService archives;
    private final DockerInventoryService dockerInventory;

    AppUninstallService(
            InstalledAppRepository repository,
            DockerComposeExecutor composeExecutor,
            RuntimeLayout runtimeLayout,
            TailscaleService tailscaleService,
            ActivityLogService activityLogService,
            RecoveryOperationCoordinator recoveryOperations,
            DockerInventoryService dockerInventory,
            BackupArchiveService archives) {
        this.repository = repository;
        this.composeExecutor = composeExecutor;
        this.runtimeLayout = runtimeLayout;
        this.tailscaleService = tailscaleService;
        this.privateAccessStateResolver = new PrivateAccessStateResolver(repository, tailscaleService);
        this.activityLogService = activityLogService;
        this.recoveryOperations = recoveryOperations;
        this.archives = archives;
        this.dockerInventory = dockerInventory;
    }

    InstallModels.UninstallPlan uninstallPlan(InstalledApp app, boolean community) {
        if (community) {
            return new InstallModels.UninstallPlan(app.appId(), app.appName(),
                    "Remove the app and keep its managed folders on disk.", false,
                    "No automatic checkpoint is available. Export any data you need before removing containers.",
                    List.of("Stop and remove the app containers"), List.of("Managed folders in " + app.runtimePath()),
                    List.of("Data stored only inside the container will be lost."));
        }
        boolean runtimeCheckpointPlanned = hasCheckpointableData(app);
        String checkpointMessage = runtimeCheckpointPlanned
                    ? "Autark-OS will stop the app, create and verify a safety checkpoint, then remove its containers. If the checkpoint fails, the app stays installed and Autark-OS will try to resume it if it was running. Your app data is kept on disk."
                    : "Autark-OS did not find app data to checkpoint. The remove step will still keep the app folder if it exists.";
        List<String> willStop = List.of("Stop the app containers and confirm they are stopped", "Create and verify a safety checkpoint before removing containers", "Remove the Compose project", "Hide the app from the managed Applications list");
        List<String> willKeep = List.of("Protected application data in " + app.runtimePath(), "Backups and files created outside Docker", "Historical activity events");
        return new InstallModels.UninstallPlan(
                app.appId(),
                app.appName(),
                "Autark-OS can remove the running app while keeping its declared data on disk.",
                runtimeCheckpointPlanned,
                checkpointMessage,
                willStop,
                willKeep,
                List.of("Confirm you understand that containers will be removed", "Delete data manually later if you no longer need it"));
    }

    AppActionResult uninstall(InstalledApp app, InstallModels.InstallSettings settings, Path composeFile, ManagedStorageContractService.Contract storage) {
        return recoveryOperations.runExclusive(
                RecoveryOperationCoordinator.Operation.UNINSTALL_CHECKPOINT,
                () -> uninstallUnlocked(app, settings, composeFile, storage));
    }

    private AppActionResult uninstallUnlocked(InstalledApp app, InstallModels.InstallSettings settings, Path composeFile, ManagedStorageContractService.Contract storage) {
        List<String> logs = new java.util.ArrayList<>();
        if (storage.community()) {
            logs.add("Managed folders are retained without a checkpoint.");
        } else {
            logs.add(createPreUninstallCheckpoint(app, storage.protectedPaths()));
        }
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
            repository.recordEvent(app.appId(), "uninstalled", "Removed containers for " + app.appName() + "; " + preserved + ".");
            activitySuccess("uninstalled", "Uninstalled " + app.appName(), "Removed containers; " + preserved + ".", app.appId());
            repository.deleteApp(app.appId());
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

    private String createPreUninstallCheckpoint(InstalledApp app, Map<String, Path> protectedPaths) {
        try {
            var point = archives.createCheckpoint(app, protectedPaths, "pre_uninstall");
            repository.recordEvent(app.appId(), "safety_checkpoint_created", "Saved a safety checkpoint before removing " + app.appName() + ".");
            activitySuccess("safety_checkpoint_created", "Saved safety checkpoint", "Autark-OS saved a checkpoint before removing " + app.appName() + ".", app.appId());
            return "Created and verified safety checkpoint #" + point.id();
        } catch (IOException | RuntimeException exception) {
            String reason = exception.getMessage() == null || exception.getMessage().isBlank()
                    ? "No detailed reason was returned."
                    : exception.getMessage();
            String message = "Autark-OS could not create a safety checkpoint before uninstall: " + reason;
            repository.recordEvent(app.appId(), "safety_checkpoint_failed", message);
            activityWarning("safety_checkpoint_failed", "Safety checkpoint failed", message, app.appId());
            throw new InstallationException(message, exception);
        }
    }

    private boolean hasCheckpointableData(InstalledApp app) {
        Path source = runtimeLayout.appRoot(app.appId()).toAbsolutePath().normalize();
        return Files.isDirectory(source);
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
