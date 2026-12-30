package com.autarkos.system;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.apps.ApplicationView;
import com.autarkos.apps.ApplicationViews;
import com.autarkos.marketplace.compose.ComposeProjects.View;
import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.BackupModels;
import com.autarkos.api.AutarkOsAction;
import com.autarkos.api.AutarkOsIssue;
import com.autarkos.api.AutarkOsIssueFactory;

@Service
public class SystemSummaryService implements SystemSummaryProvider {

    private final Supplier<List<ApplicationView>> appViews;
    private ApplicationStateService applicationState;
    private final Supplier<ProjectSettings> settings;
    private final Supplier<AutarkOsIdentity> identity;
    private final Supplier<SystemSetupModels.SystemSetupStatus> setupStatus;
    private final Supplier<SetupProgressModels.SetupProgress> setupProgress;
    private final Supplier<String> lanUrl;
    private final Supplier<Instant> clock;
    private final Supplier<BackupModels.BackupDestination> backupDestination;
    private java.util.function.BooleanSupplier inventoryStale = () -> false;

    @Autowired
    public SystemSummaryService(
            ApplicationStateService applicationStateService,
            ProjectSettingsService settingsService,
            InstanceIdentityService identityService,
            SystemSetupService setupService,
            SetupProgressService setupProgressService,
            BackupDestinationService backupDestinationService,
            @org.springframework.beans.factory.annotation.Value("${server.port:8082}") String port) {
        this(() -> ApplicationViews.managed(applicationStateService.snapshot()), settingsService::current, identityService::current, setupService::status, setupProgressService::status, () -> "http://" + com.autarkos.network.HostAddress.lanAddress() + ":" + port, Instant::now, backupDestinationService::current);
        applicationState = applicationStateService;
        inventoryStale = () -> {
            var state = applicationStateService.snapshot();
            return state.stale() && !"running".equals(state.refreshStatus());
        };
    }

    public SystemSummaryService(
            Supplier<List<ApplicationView>> appViews,
            Supplier<ProjectSettings> settings,
            Supplier<AutarkOsIdentity> identity,
            Supplier<SystemSetupModels.SystemSetupStatus> setupStatus,
            Supplier<String> lanUrl,
            Supplier<Instant> clock) {
        this(appViews, settings, identity, setupStatus, () -> null, lanUrl, clock, () -> null);
    }

    public SystemSummaryService(
            Supplier<List<ApplicationView>> appViews,
            Supplier<ProjectSettings> settings,
            Supplier<AutarkOsIdentity> identity,
            Supplier<SystemSetupModels.SystemSetupStatus> setupStatus,
            Supplier<SetupProgressModels.SetupProgress> setupProgress,
            Supplier<String> lanUrl,
            Supplier<Instant> clock) {
        this(appViews, settings, identity, setupStatus, setupProgress, lanUrl, clock, () -> null);
    }

    public SystemSummaryService(
            Supplier<List<ApplicationView>> appViews,
            Supplier<ProjectSettings> settings,
            Supplier<AutarkOsIdentity> identity,
            Supplier<SystemSetupModels.SystemSetupStatus> setupStatus,
            Supplier<SetupProgressModels.SetupProgress> setupProgress,
            Supplier<String> lanUrl,
            Supplier<Instant> clock,
            Supplier<BackupModels.BackupDestination> backupDestination) {
        this.appViews = appViews;
        this.settings = settings;
        this.identity = identity;
        this.setupStatus = setupStatus;
        this.setupProgress = setupProgress;
        this.lanUrl = lanUrl;
        this.clock = clock;
        this.backupDestination = backupDestination;
    }

    public SystemSummaryModels.SystemSummary summary() {
        ApplicationState snapshot = applicationState == null ? null : applicationState.snapshot();
        List<ApplicationView> apps = snapshot == null ? appViews.get() : ApplicationViews.managed(snapshot);
        List<View> installed = snapshot == null ? List.of() : snapshot.projects();
        SystemSetupModels.SystemSetupStatus setup = setupStatus.get();
        ProjectSettings currentSettings = settings.get();
        AutarkOsIdentity currentIdentity = identity.get();
        List<AutarkOsIssue> issues = issues(apps, setup);
        return new SystemSummaryModels.SystemSummary(
                currentSettings.deviceName(),
                currentIdentity.instanceId(),
                lanUrl.get(),
                setup(setup, setupProgress.get()),
                docker(setup),
                access(apps, installed),
                apps(apps, installed),
                installed.isEmpty() ? backups(apps)
                        : new SystemSummaryModels.BackupSummary("manual", "Stop an app in My Apps, then use Backup & export and download the copy."),
                storage(),
                issues,
                clock.get());
    }

    private SetupProgressModels.SetupProgressSummary setup(SystemSetupModels.SystemSetupStatus setup, SetupProgressModels.SetupProgress progress) {
        if (progress != null) {
            return new SetupProgressModels.SetupProgressSummary(
                    progress.setupComplete(),
                    progress.setupComplete() ? "complete" : "in_progress",
                    progress.lastRecommendedStep(),
                    progress.setupComplete() ? "Setup is complete." : "Setup is in progress.");
        }
        boolean complete = "ready".equals(setup.status());
        return new SetupProgressModels.SetupProgressSummary(complete, setup.status(), complete ? "done" : "host_check", setup.summary());
    }

    private SystemSummaryModels.DockerSummary docker(SystemSetupModels.SystemSetupStatus setup) {
        boolean ready = setup.dockerVersion() != null
                && !setup.dockerVersion().isBlank()
                && !"not installed".equalsIgnoreCase(setup.dockerVersion())
                && !setup.dockerVersion().contains("not reachable");
        return new SystemSummaryModels.DockerSummary(ready, ready ? "Docker is ready." : "Docker is not ready for app installs.");
    }

    private SystemSummaryModels.AccessSummary access(List<ApplicationView> apps, List<View> projects) {
        boolean privateReady = apps.stream().anyMatch(app -> app.runtime() != null && app.runtime().accessRoute() != null
                && "verified".equals(app.runtime().accessRoute().privateLinkStatus()));
        boolean localReady = apps.stream().anyMatch(app -> app.runtime() != null && app.runtime().accessRoute() != null
                && app.runtime().accessRoute().localUrl() != null && !app.runtime().accessRoute().localUrl().isBlank());
        if (privateReady || projects.stream().anyMatch(p -> p.privateUrl() != null)) {
            return new SystemSummaryModels.AccessSummary("private_ready", "Private access is ready for at least one app.");
        }
        if (localReady || projects.stream().anyMatch(p -> "Running".equals(p.status()) && p.port() > 0
                && !p.privateAccess() && p.accessIssue() == null && !"127.0.0.1".equals(p.address()))) {
            return new SystemSummaryModels.AccessSummary("local_only", "Local access is ready.");
        }
        return new SystemSummaryModels.AccessSummary("not_ready", "No app access is ready yet.");
    }

    private SystemSummaryModels.AppsSummary apps(List<ApplicationView> apps, List<View> projects) {
        List<SystemSummaryModels.ReadyAppSummary> readyToOpen = apps.stream()
                .filter(app -> app.runtime() != null && app.runtime().state() == ApplicationRuntimeState.READY)
                .filter(app -> app.runtime().accessUrl() != null && !app.runtime().accessUrl().isBlank())
                .map(app -> new SystemSummaryModels.ReadyAppSummary(app.appInstanceId(), app.name(), app.runtime().accessUrl()))
                .toList();
        return new SystemSummaryModels.AppsSummary(
                apps.size() + projects.size(),
                (int) apps.stream().filter(app -> app.runtime() != null && app.runtime().state() == ApplicationRuntimeState.READY).count()
                        + (int) projects.stream().filter(p -> "Running".equals(p.status())).count(),
                (int) apps.stream().filter(app -> app.runtime() != null && List.of(ApplicationRuntimeState.MISSING, ApplicationRuntimeState.DEGRADED).contains(app.runtime().state())).count()
                        + (int) projects.stream().filter(p -> "Check services".equals(p.status()) || p.accessIssue() != null).count(),
                readyToOpen);
    }

    private SystemSummaryModels.BackupSummary backups(List<ApplicationView> apps) {
        BackupModels.BackupDestination destination = backupDestination.get();
        if (destination != null && !destination.ready()) {
            return new SystemSummaryModels.BackupSummary("destination_unavailable", destination.message());
        }
        if (inventoryStale.getAsBoolean() || apps.stream().anyMatch(app -> app.runtime() != null && AutarkOsStates.BackupState.UNKNOWN.equals(app.runtime().backupProtection()))) {
            return new SystemSummaryModels.BackupSummary("backup_unknown", "A previous backup could not be confirmed. Review Backups.");
        }
        boolean needsFirstRestorePoint = apps.stream().anyMatch(app -> app.runtime() != null && AutarkOsStates.BackupState.ENABLED_NO_RESTORE_POINT.equals(app.runtime().backupProtection()));
        boolean protectedByRestorePoint = apps.stream().anyMatch(app -> app.runtime() != null && AutarkOsStates.BackupState.PROTECTED_BY_RESTORE_POINT.equals(app.runtime().backupProtection()));
        return needsFirstRestorePoint
                ? new SystemSummaryModels.BackupSummary("needs_restore_point", "At least one app has backups enabled but no restore point yet.")
                : protectedByRestorePoint
                    ? new SystemSummaryModels.BackupSummary("protected_by_restore_point", "Verified copies cover the saved versions only. Back up later changes separately.")
                    : new SystemSummaryModels.BackupSummary("not_configured", "No restore point is required yet.");
    }

    private SystemSummaryModels.StorageSummary storage() {
        return new SystemSummaryModels.StorageSummary("unknown", "Storage details are available from the Storage page.");
    }

    @Override
    public List<AutarkOsIssue> issues(SystemSetupModels.SystemSetupStatus setup) {
        return issues(appViews.get(), setup);
    }

    private List<AutarkOsIssue> issues(List<ApplicationView> apps, SystemSetupModels.SystemSetupStatus setup) {
        java.util.ArrayList<AutarkOsIssue> issues = new java.util.ArrayList<>();
        if (!docker(setup).ready()) {
            issues.add(AutarkOsIssueFactory.systemIssue(
                    "docker-unavailable",
                    "critical",
                    "docker_unavailable",
                    "Docker is not ready",
                    "Autark-OS needs Docker before it can install or repair apps.",
                    AutarkOsAction.route("open-diagnostics", "View diagnostics", "/diagnostics")));
        }
        apps.stream().flatMap(app -> app.issues().stream()).forEach(issues::add);
        return issues;
    }
}
