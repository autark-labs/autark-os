package com.autarkos.marketplace.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.api.AutarkOsStates;
import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.backups.BackupRepository;
import com.autarkos.backups.BackupArchiveService;
import com.autarkos.backups.BackupProtectionPolicy;
import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.backups.RestorePoints;
import com.autarkos.fileops.AutarkOsFileOpsService;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.marketplace.install.models.GuideModels;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.ReliabilityModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.network.tailscale.TailscaleServeResult;
import com.autarkos.network.tailscale.TailscaleService;

@Service
public class AppLifecycleService {

    private static final int EVENT_LIMIT = 8;
    private final InstalledAppRepository repository;
    private final DockerComposeExecutor composeExecutor;
    private final MarketplaceCatalogService catalogService;
    private final RuntimeLayout runtimeLayout;
    private final PostInstallGuideBuilder postInstallGuideBuilder;
    private final TailscaleService tailscaleService;
    private final AppAccessChecker accessChecker;
    private final ActivityLogService activityLogService;
    private final BackupRepository backupRepository;
    private final BackupDestinationService backupDestination;
    private final AppTelemetryService appTelemetryService;
    private final AppRuntimeStatusResolver runtimeStatusResolver = new AppRuntimeStatusResolver();
    private final AppSettingsPolicy settingsPolicy;
    private final AppUninstallService uninstallService;
    private final AppHealthService healthService;
    private final AppContainerLifecycleService containerLifecycleService;
    private final AppReliabilityService reliabilityService;
    private final PrivateAccessStateResolver privateAccessStateResolver;
    private final RecoveryOperationCoordinator recoveryOperations;
    private final ManagedAppAttestationService managedApps;
    private final DockerInventoryService dockerInventory;
    private final AutarkOsJobService jobs;
    private final AutarkOsFileOpsService fileOpsService;

    public AppLifecycleService(
            InstalledAppRepository repository,
            DockerComposeExecutor composeExecutor,
            MarketplaceCatalogService catalogService,
            RuntimeLayout runtimeLayout,
            PostInstallGuideBuilder postInstallGuideBuilder,
            TailscaleService tailscaleService,
            ActivityLogService activityLogService,
            BackupRepository backupRepository,
            AppTelemetryService appTelemetryService,
            BackupDestinationService backupDestinationService,
            RecoveryOperationCoordinator recoveryOperations,
            AutarkOsFileOpsService fileOpsService,
            ManagedAppAttestationService managedApps,
            AppAccessChecker accessChecker,
            DockerInventoryService dockerInventory,
            AutarkOsJobService jobs) {
        this.repository = repository;
        this.fileOpsService = fileOpsService;
        this.composeExecutor = composeExecutor;
        this.catalogService = catalogService;
        this.runtimeLayout = runtimeLayout;
        this.postInstallGuideBuilder = postInstallGuideBuilder;
        this.tailscaleService = tailscaleService;
        this.accessChecker = Objects.requireNonNull(accessChecker, "accessChecker");
        this.settingsPolicy = new AppSettingsPolicy(repository, runtimeStatusResolver);
        this.privateAccessStateResolver = new PrivateAccessStateResolver(repository, tailscaleService);
        this.recoveryOperations = recoveryOperations;
        this.managedApps = managedApps;
        this.dockerInventory = dockerInventory;
        this.jobs = jobs;
        this.uninstallService = new AppUninstallService(repository, composeExecutor, runtimeLayout, tailscaleService,
                activityLogService, recoveryOperations, dockerInventory,
                new BackupArchiveService(new com.autarkos.system.RuntimeFileOperations(), fileOpsService,
                        backupDestinationService, backupRepository, repository, catalogService, activityLogService));
        this.healthService = new AppHealthService(repository, this::installedRelease, runtimeStatusResolver, settingsPolicy, accessChecker, activityLogService, privateAccessStateResolver, recoveryOperations);
        this.containerLifecycleService = new AppContainerLifecycleService(repository, composeExecutor, activityLogService, this::refresh);
        this.reliabilityService = new AppReliabilityService(repository, tailscaleService);
        this.activityLogService = activityLogService;
        this.backupRepository = backupRepository;
        this.backupDestination = backupDestinationService;
        this.appTelemetryService = appTelemetryService;
    }

    public List<AppRuntimeView> listApps() {
        return listApps(dockerInventory.requireFresh());
    }

    public List<AppRuntimeView> listApps(DockerInventorySnapshot inventory) {
        var apps = managedInstalledApps();
        if (apps.isEmpty()) return List.of();
        var access = privateAccessStateResolver.snapshot();
        var destination = org.springframework.util.function.SingletonSupplier.of(backupDestination::current);
        return apps.stream()
                .filter(app -> !inventory.hasOwnershipConflict(app.appId()))
                .map(app -> refresh(app, inventory, access, destination))
                .toList();
    }

    public AppRuntimeView getApp(String appId) {
        return refresh(requireManagedApp(appId, "manage"));
    }

    public RuntimeModels.AppTelemetry telemetry(String appId) {
        InstalledApp app = requireManagedApp(appId, "inspect");
        DockerInventorySnapshot inventory = dockerInventory.requireFresh();
        return appTelemetryService.telemetryForContainers(inventory.ownedContainersFor(app.appId(), app.composeProject()));
    }

    public Map<String, RuntimeModels.AppTelemetry> telemetry() {
        return appTelemetryService.telemetryForApps(managedInstalledApps(), dockerInventory.requireFresh());
    }

    public Map<String, AccessModels.AppAccessCheck> accessChecks() {
        Map<String, AccessModels.AppAccessCheck> checks = new LinkedHashMap<>();
        for (InstalledApp app : managedInstalledApps()) {
            String accessUrl = repository.settingsFor(app.appId())
                    .map(InstallModels.InstallSettings::accessUrl)
                    .filter(url -> url != null && !url.isBlank())
                    .orElse(app.accessUrl());
            checks.put(app.appId(), accessChecker.accessCheck(app.appId(), accessUrl));
        }
        return checks;
    }

    public Map<String, AppHealthSnapshot> healthSnapshots() {
        DockerInventorySnapshot inventory = dockerInventory.requireFresh();
        Map<String, AppHealthSnapshot> snapshots = new LinkedHashMap<>();
        for (InstalledApp app : managedInstalledApps()) {
            AppHealthSnapshot snapshot = healthService.healthSnapshot(app, inventory);
            snapshots.put(app.appId(), snapshot);
        }
        return snapshots;
    }

    public ReliabilityModels.AppReliabilitySummary reliabilitySummary() {
        return reliabilityService.summarize(managedInstalledApps());
    }

    public AppHealthSnapshot healthSnapshot(String appId) {
        return healthService.healthSnapshot(requireManagedApp(appId, "check"), dockerInventory.requireFresh());
    }

    public InstalledApp requireManagedApp(String appId, String action) {
        return managedApps.requireManaged(appId, action);
    }

    public record CheckpointState(InstalledApp app, String appInstanceId, boolean wasRunning, String jobId) { }

    /** Capture live state and persist recovery responsibility before any stop attempt. */
    public CheckpointState prepareCheckpoint(String appId) {
        InstalledApp app = requireManagedApp(appId, "create a checkpoint for");
        assertNoPendingSettingsRecovery(app);
        var containers = requireFreshMutationInventory(app).ownedContainersFor(appId, app.composeProject());
        if (containers.stream().anyMatch(container -> !List.of("running", "restarting", "exited", "dead", "created").contains(container.state()))) {
            throw new InstallationException("Autark-OS cannot determine whether " + app.appName() + " is stopped. No checkpoint was created.");
        }
        boolean running = containers.stream().anyMatch(container -> List.of("running", "restarting").contains(container.state()));
        String appInstanceId = repository.ownershipFor(appId).orElseThrow().appInstanceId();
        CheckpointState state = new CheckpointState(app, appInstanceId, running, jobs.executingJobId());
        recordCheckpointRecovery(state, running, running ? "pending" : "succeeded", running
                ? "This app was running. Restore its availability if the operation fails."
                : "This app was stopped. Keep it stopped if checkpoint preparation fails.");
        return state;
    }

    public void stopForCheckpoint(CheckpointState state) {
        recoveryOperations.expectCheckpointDowntime(state.app().appId());
        if (state.wasRunning()) stopAndConfirm(state.app().appId());
        confirmCheckpointStopped(state.app());
    }

    public void confirmCheckpointStopped(InstalledApp app) {
        var containers = checkpointContainers(app);
        if (containers.stream().anyMatch(container -> !List.of("exited", "dead", "created").contains(container.state()))) {
            throw new InstallationException("Autark-OS could not confirm that " + app.appName() + " is stopped. No checkpoint or restore may proceed.");
        }
    }

    public void awaitRestoredStartup(InstalledApp app) {
        var manifest = BackupProtectionPolicy.profile(app, catalogService);
        if (manifest == null) throw new InstallationException("Restore needs the original app manifest.");
        var startup = new InstallStartupChecker(composeExecutor, accessChecker)
                .waitForStartup(composeFile(app), app.composeProject(), manifest, app.accessUrl());
        if (!startup.ready()) throw new InstallationException(startup.detail());
    }

    private List<RuntimeModels.DockerContainerStatus> checkpointContainers(InstalledApp app) {
        var containers = requireFreshMutationInventory(app).ownedContainersFor(app.appId(), app.composeProject());
        var manifest = BackupProtectionPolicy.profile(app, catalogService);
        if (BackupProtectionPolicy.coordinated(manifest)) {
            var expected = manifest.runtime().services().stream().map(service -> service.name()).sorted().toList();
            var actual = containers.stream().map(container -> container.service()).sorted().toList();
            if (!expected.equals(actual)) {
                throw new InstallationException("Autark-OS could not confirm all services for " + app.appName() + ".");
            }
        }
        return containers;
    }

    public void confirmCheckpointRunning(InstalledApp app) {
        var observed = checkpointContainers(app);
        if (observed.isEmpty() || observed.stream().anyMatch(container -> !"running".equals(container.state()))) {
            throw new InstallationException("Running containers could not be confirmed for " + app.appName() + ".");
        }
    }

    public void checkpointAtomicRestore(CheckpointState state) {
        // Either complete generation is safe to resume. Legacy in-place writes and failed
        // startup rollback still require review if interrupted.
        recordCheckpointRecovery(state, state.wasRunning(), "pending",
                "Restoring all app folders together. Check the app after an interruption.");
    }

    public void checkpointDataChanging(CheckpointState state) {
        recordCheckpointRecovery(state, false, "pending", "Restore is changing app data. If interrupted, review its verified safety checkpoint in Backups before starting the app.");
    }

    public void checkpointDataReady(CheckpointState state) {
        recordCheckpointRecovery(state, true, "pending", "Restored data is ready. The app still needs to be started.");
    }

    public void failCheckpoint(CheckpointState state, boolean resumeAllowed, String message) {
        recordCheckpointRecovery(state, resumeAllowed, "failed", message);
    }

    public void completeCheckpoint(CheckpointState state, String message) {
        recordCheckpointRecovery(state, state.wasRunning(), "succeeded", message);
    }

    public java.util.Optional<String> resumeAfterCheckpoint(CheckpointState state) {
        try {
            if (state.wasRunning()) {
                requireCheckpointIdentity(state);
                recoveryOperations.expectCheckpointDowntime(state.app().appId());
                start(state.app().appId());
                if (BackupProtectionPolicy.coordinated(BackupProtectionPolicy.profile(state.app(), catalogService))) {
                    awaitRestoredStartup(state.app());
                }
                confirmCheckpointRunning(state.app());
            }
        } catch (RuntimeException exception) {
            String message = state.app().appName() + " could not resume. Open My Apps to review the app and retry starting it.";
            recordCheckpointRecovery(state, state.wasRunning(), "failed", message);
            activityLogService.warning("backup", "checkpoint_resume_failed", "App availability needs attention", message, state.app().appId());
            return java.util.Optional.of(message);
        }
        completeCheckpoint(state, state.wasRunning() ? "The app is running again." : "This operation did not start the previously stopped app.");
        return java.util.Optional.empty();
    }

    private void requireCheckpointIdentity(CheckpointState state) {
        InstalledApp current = requireManagedApp(state.app().appId(), "resume after a checkpoint");
        String currentInstance = repository.ownershipFor(current.appId()).orElseThrow().appInstanceId();
        if (!Objects.equals(state.appInstanceId(), currentInstance)) {
            throw new InstallationException("The app's ownership changed. Review it in My Apps before recovery.");
        }
    }

    private void recordCheckpointRecovery(CheckpointState state, boolean resumeAllowed, String status, String message) {
        jobs.recordAppRecovery(state.jobId(), state.app().appName(),
                new AutarkOsJobStep.Recovery(state.app().appId(), state.appInstanceId(), resumeAllowed), status, message);
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @org.springframework.core.annotation.Order(0)
    public void recoverInterruptedCheckpoints() {
        if (!recoveryOperations.appDriveReady()) return; // Job reconciliation keeps the interrupted checkpoint visible.
        recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> {
            for (var job : jobs.activeJobs()) {
                for (var step : job.steps()) {
                    var recovery = step.recovery();
                    if (recovery == null || "succeeded".equals(step.status())) continue;
                    var app = repository.findAppById(recovery.appId());
                    if (AutarkOsStates.JobType.BACKUP_RESTORE.equals(job.type()) && app.isPresent()) {
                        var state = new CheckpointState(app.get(), recovery.appInstanceId(), recovery.resumeAllowed(), job.jobId());
                        try {
                            requireCheckpointIdentity(state);
                            fileOpsService.discardInterruptedRestore(recovery.appId(), job.jobId());
                        } catch (java.io.IOException | RuntimeException unavailable) {
                            failCheckpoint(state, false,
                                    "Could not verify the interrupted restore. Check Storage and Backups before starting the app.");
                            continue;
                        }
                    }
                    if (!recovery.resumeAllowed() || app.isEmpty()) {
                        jobs.recordAppRecovery(job.jobId(), app.map(InstalledApp::appName).orElse(recovery.appId()),
                                new AutarkOsJobStep.Recovery(recovery.appId(), recovery.appInstanceId(), false), "failed", "The operation was interrupted. Review the app and its safety checkpoint in Backups before starting it.");
                        continue;
                    }
                    try {
                        resumeAfterCheckpoint(new CheckpointState(app.get(), recovery.appInstanceId(), true, job.jobId()));
                    } catch (RuntimeException recordingFailure) {
                        // The saved obligation remains unresolved. Continue with the other apps;
                        // generic job reconciliation will keep the interruption visible in Activity.
                    }
                }
            }
            return null;
        });
    }

    public AppActionResult start(String appId) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> startUnlocked(appId));
    }

    private AppActionResult startUnlocked(String appId) {
        InstalledApp app = requireManagedApp(appId, "start");
        managedApps.durableStorage(app, true);
        requireFreshMutationInventory(app);
        assertNoPendingSettingsRecovery(app);
        return containerLifecycleService.start(app, composeFile(app));
    }

    public AppActionResult stop(String appId) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> stopUnlocked(appId));
    }

    private AppActionResult stopUnlocked(String appId) {
        InstalledApp app = requireManagedApp(appId, "stop");
        requireFreshMutationInventory(app);
        assertNoPendingSettingsRecovery(app);
        return containerLifecycleService.stop(app, composeFile(app));
    }

    /**
     * Stops a managed app and confirms that Docker no longer reports one of its
     * containers as running. Backup and restore use this stricter operation so
     * a successful command alone is never treated as a safe quiescent state.
     */
    public AppActionResult stopAndConfirm(String appId) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> stopAndConfirmUnlocked(appId));
    }

    private AppActionResult stopAndConfirmUnlocked(String appId) {
        InstalledApp app = requireManagedApp(appId, "stop");
        requireFreshMutationInventory(app);
        assertNoPendingSettingsRecovery(app);
        AppActionResult result = containerLifecycleService.stop(app, composeFile(app));
        confirmCheckpointStopped(app);
        return result;
    }

    public AppActionResult restart(String appId) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> restartUnlocked(appId));
    }

    private AppActionResult restartUnlocked(String appId) {
        InstalledApp app = requireManagedApp(appId, "restart");
        managedApps.durableStorage(app, true);
        requireFreshMutationInventory(app);
        assertNoPendingSettingsRecovery(app);
        return containerLifecycleService.restart(app, composeFile(app));
    }

    public AppActionResult repair(String appId) {
        return repair(appId, false);
    }

    AppActionResult repair(String appId, boolean automatic) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> repairUnlocked(appId, automatic));
    }

    private AppActionResult repairUnlocked(String appId, boolean automatic) {
        InstalledApp app = requireManagedApp(appId, "repair");
        managedApps.durableStorage(app, true);
        DockerInventorySnapshot inventory = requireFreshMutationInventory(app);
        var pendingSettings = repository.settingsRecoveryFor(appId);
        if (pendingSettings.isPresent()) {
            if (automatic) return new AppActionResult(appId, "repair", "skipped", "Use Repair in My Apps to retry saved settings recovery.", null, List.of(), Instant.now());
            AppSettingsCheckpoint checkpoint = readSettingsCheckpoint(pendingSettings.get());
            if (!Objects.equals(app.runtimePath(), checkpoint.app().runtimePath())
                    || !Objects.equals(app.composeProject(), checkpoint.app().composeProject())) {
                throw new InstallationException("The app location changed since settings recovery was saved. Review Diagnostics before recovery.");
            }
            var recovery = recoverFailedSettingsChange(checkpoint, new InstallationException("An earlier settings change was interrupted."));
            if (repository.settingsRecoveryFor(appId).isPresent()) throw recovery;
            return new AppActionResult(appId, "repair", "succeeded", "Previous settings restored. Check the app and its access.", refresh(requireManagedApp(appId, "repair")), List.of(), Instant.now());
        }
        AppHealthSnapshot before = healthService.healthSnapshot(app, inventory);
        List<String> logs = new java.util.ArrayList<>();
        logs.add("Before repair: " + before.status() + " - " + before.message());
        String eventPrefix = automatic ? "guardian_" : "";

        boolean repairingPrivateAccess = shouldRepairPrivateAccess(before);
        if (AutarkOsStates.AppStatus.READY.equals(before.status()) && !repairingPrivateAccess) {
            saveRepairState(app, automatic ? "guardian_skipped_ready" : "manual_skipped_ready");
            repository.recordEvent(app.appId(), eventPrefix + "repair_skipped", app.appName() + " already looked ready.");
            activityInfo(eventPrefix + "repair_skipped", "Repair skipped for " + app.appName(), app.appName() + " already looks ready.", app.appId());
            return new AppActionResult(app.appId(), "repair", "skipped", app.appName() + " already looks ready. No repair was needed.", refresh(app), logs, Instant.now());
        }

        saveRepairState(app, automatic ? "guardian_repair_running" : "manual_repair_running");
        repository.recordEvent(app.appId(), eventPrefix + "repair_started", "Autark-OS noticed: " + before.message() + ". " + repairPlanLabel(before));
        activityWarning(eventPrefix + "repair_started", "Repair started for " + app.appName(), before.message() + ". " + repairPlanLabel(before), app.appId());
        if (repairingPrivateAccess) {
            try {
                repairPrivateAccess(app);
                logs.add("The existing private access configuration was repaired and verified.");
            } catch (RuntimeException exception) {
                saveRepairState(app, automatic ? "guardian_repair_failed" : "manual_repair_failed");
                repository.recordEvent(app.appId(), eventPrefix + "repair_failed", failureReason(exception));
                activityError(eventPrefix + "repair_failed", "Repair failed for " + app.appName(), failureReason(exception), app.appId(), exception);
                throw exception;
            }
        } else if (AutarkOsStates.AppStatus.PAUSED.equals(before.status())) {
            RuntimeModels.DockerComposeResult result = composeExecutor.up(composeFile(app), app.composeProject());
            logs.addAll(result.output());
            if (!result.successful()) {
                saveRepairState(app, automatic ? "guardian_repair_failed" : "manual_repair_failed");
                repository.recordEvent(app.appId(), eventPrefix + "repair_failed", failureReason(result.output()));
                activityWarning(eventPrefix + "repair_failed", "Repair failed for " + app.appName(), failureReason(result.output()), app.appId());
                throw new InstallationException("Autark-OS could not start " + app.appName() + ". Check recent activity for details.");
            }
            repository.recordEvent(app.appId(), eventPrefix + "repair_step_completed", "Started " + app.appName() + " as part of repair.");
        } else {
            RuntimeModels.DockerComposeResult result = composeExecutor.restart(composeFile(app), app.composeProject());
            logs.addAll(result.output());
            if (!result.successful()) {
                saveRepairState(app, automatic ? "guardian_repair_failed" : "manual_repair_failed");
                repository.recordEvent(app.appId(), eventPrefix + "repair_failed", failureReason(result.output()));
                activityWarning(eventPrefix + "repair_failed", "Repair failed for " + app.appName(), failureReason(result.output()), app.appId());
                throw new InstallationException("Autark-OS could not restart " + app.appName() + ". Check recent activity for details.");
            }
            repository.recordEvent(app.appId(), eventPrefix + "repair_step_completed", "Restarted " + app.appName() + " as part of repair.");
        }

        AppHealthSnapshot after = healthService.healthSnapshot(app, dockerInventory.requireFresh());
        logs.add("After repair: " + after.status() + " - " + after.message());
        boolean privateAccessRepaired = repairingPrivateAccess && "verified".equals(after.privateAccessStatus());
        String status = AutarkOsStates.AppStatus.READY.equals(after.status()) || AutarkOsStates.AppStatus.STARTING.equals(after.status()) || privateAccessRepaired ? AutarkOsStates.RestorePointStatus.COMPLETED : "needs_attention";
        String message = repairMessage(app, before, after, privateAccessRepaired);
        saveRepairState(app, automatic ? "guardian_repair_" + status : "manual_repair_" + status);
        repository.recordEvent(app.appId(), eventPrefix + "repair_completed", message);
        if (AutarkOsStates.RestorePointStatus.COMPLETED.equals(status)) {
            activitySuccess(eventPrefix + "repair_completed", "Repair completed for " + app.appName(), message, app.appId());
        } else {
            activityWarning(eventPrefix + "repair_needs_attention", "Repair still needs attention for " + app.appName(), message, app.appId());
        }
        return new AppActionResult(app.appId(), "repair", status, message, refresh(app), logs, Instant.now());
    }

    public AppRuntimeView updateSettings(String appId, InstallModels.InstallSettings settings, String planId) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE,
                () -> updateSettingsUnlocked(appId, settings, planId, SettingsAction.REVIEWED));
    }

    private enum SettingsAction { REVIEWED, REPAIR, CREATE_MISSING_LINK }

    public boolean reconcilePrivateLink(String appId) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE,
                () -> updateSettingsUnlocked(appId, null, null, SettingsAction.CREATE_MISSING_LINK) != null);
    }

    private AppRuntimeView updateSettingsUnlocked(String appId, InstallModels.InstallSettings settings, String planId, SettingsAction action) {
        boolean repairPrivate = action != SettingsAction.REVIEWED;
        boolean createOnly = action == SettingsAction.CREATE_MISSING_LINK;
        InstalledApp app = requireManagedApp(appId, "update settings for");
        managedApps.durableStorage(app, true);
        DockerInventorySnapshot inventory = requireFreshMutationInventory(app);
        assertNoPendingSettingsRecovery(app);
        InstallModels.InstallSettings current = observedSettings(app, inventory);
        if (createOnly) {
            // The scheduled snapshot is only a hint. Recheck intent, ownership and the
            // actual published port under the same lock as settings edits and recovery.
            if (!current.tailscaleEnabled() || current.expectedLocalPort() == null) return null;
            var containers = inventory.ownedContainersFor(appId, app.composeProject()).stream()
                    .filter(container -> "running".equalsIgnoreCase(container.state())).toList();
            Integer port = current.expectedLocalPort();
            String published = runtimeStatusResolver.publishedAccessUrl(containers, port, port).orElse(null);
            if (!port.equals(AppPrivateAccessPorts.portFromUrl(published))) return null;
            tailscaleService.invalidateServeConfig();
            var link = privateAccessStateResolver.resolve(appId, current, current.accessUrl());
            if (!"missing".equals(link.status()) || link.expectedHttpsPort() == null) return null;
        }
        InstallModels.InstallSettings sanitized = settingsPolicy.sanitize(createOnly ? current : settings, app);
        validateAccessChange(app, current, sanitized);
        InstallModels.AppSettingsChangePlan plan = settingsPolicy.settingsChangePlan(app, current, sanitized);
        if (createOnly && (plan.redeployRequired() || !sanitized.tailscaleEnabled())) return null;
        repository.recordEvent(app.appId(), "settings_change_planned", plan.summary());
        activityInfo("settings_change_planned", "Settings change planned for " + app.appName(), plan.summary(), app.appId());
        if (!plan.saveAllowed()) {
            repository.recordEvent(app.appId(), "settings_change_blocked", String.join(" ", plan.blockedReasons()));
            activityWarning("settings_change_blocked", "Settings change blocked for " + app.appName(), String.join(" ", plan.blockedReasons()), app.appId());
            throw new InstallationException(String.join(" ", plan.blockedReasons()));
        }
        if (!repairPrivate) {
            requireSettingsReview(planId);
            if (!settingsReviewFingerprint(app, current, sanitized).equals(planId.substring(0, 64))) {
                throw new InstallationException("The app or requested settings changed. Review the settings plan again before applying it.");
            }
        }
        // Validate ports and runtime before removing a private link or editing Compose.
        SettingsRedeploy redeploy = plan.redeployRequired() ? prepareSettingsRedeploy(app, sanitized, inventory) : null;
        repository.recordEvent(app.appId(), "settings_apply_started", "Applying settings change for " + app.appName() + ".");
        activityInfo("settings_apply_started", "Applying settings for " + app.appName(), plan.summary(), app.appId());
        boolean privateChange = repairPrivate || (plan.redeployRequired() && sanitized.tailscaleEnabled()) || current.tailscaleEnabled() != sanitized.tailscaleEnabled()
                || (current.tailscaleEnabled() && !Objects.equals(current.expectedLocalPort(), sanitized.expectedLocalPort()));
        Integer privatePort = privateChange ? (current.tailscaleEnabled()
                ? privateAccessStateResolver.resolve(app.appId(), current, current.accessUrl()).expectedHttpsPort()
                : AppPrivateAccessPorts.selectHttpsPort(app.appId(), sanitized.expectedLocalPort(), repository)) : null;
        if (repairPrivate && Objects.equals(privatePort, sanitized.expectedLocalPort())) {
            privatePort = AppPrivateAccessPorts.selectHttpsPort(appId, sanitized.expectedLocalPort(), repository);
        }
        if (privateChange && privatePort == null) throw new InstallationException("Check this app's private access before changing settings.");
        Integer previousPrivateTarget = privateChange ? previousPrivateTarget(current, privatePort) : null;
        if (createOnly && previousPrivateTarget != null) return null;
        AppSettingsCheckpoint checkpoint = new AppSettingsCheckpoint(app, current,
                redeploy == null ? null : redeploy.previousCompose(), redeploy != null && redeploy.running(),
                redeploy == null ? List.of() : redeploy.previousContainers(), privatePort, privateChange, previousPrivateTarget, sanitized.expectedLocalPort());
        repository.beginSettingsChange(appId, encodeSettingsCheckpoint(checkpoint));
        try {
            if (privateChange && previousPrivateTarget != null) {
                var removed = tailscaleService.disableHttps(privatePort, previousPrivateTarget);
                if (!removed.configured()) throw new InstallationException("The owned private link could not be changed. No other mapping was removed.");
            }
            if (current.tailscaleEnabled() && !sanitized.tailscaleEnabled()) {
                TailscaleServeResult disableResult = new TailscaleServeResult(true, null, "Owned private link removed.", List.of());
                sanitized = new InstallModels.InstallSettings(
                        sanitized.accessUrl(),
                        null,
                        false,
                        sanitized.storageSubfolders(),
                        sanitized.backup(),
                        sanitized.desiredAccessMode(),
                        "disabled",
                        sanitized.expectedLocalPort(),
                        sanitized.expectedProtocol(),
                        sanitized.lastAccessCheckAt(),
                        sanitized.lastSuccessfulAccessAt(),
                        Instant.now(),
                        disableResult.configured() ? "private_access_disabled" : "private_access_disable_failed",
                        sanitized.autoRepairEnabled());
                repository.recordEvent(app.appId(), "private_access_disabled", "Removed private HTTPS link for " + app.appName() + ".");
                activitySuccess("private_access_disabled", "Private link removed for " + app.appName(), "Autark-OS turned off private access for this app.", app.appId());
            } else if (!sanitized.tailscaleEnabled() && sanitized.privateAccessUrl() != null) {
                sanitized = new InstallModels.InstallSettings(
                        sanitized.accessUrl(),
                        null,
                        false,
                        sanitized.storageSubfolders(),
                        sanitized.backup(),
                        sanitized.desiredAccessMode(),
                        "disabled",
                        sanitized.expectedLocalPort(),
                        sanitized.expectedProtocol(),
                        sanitized.lastAccessCheckAt(),
                        sanitized.lastSuccessfulAccessAt(),
                        sanitized.lastRepairAttemptAt(),
                        sanitized.lastRepairStatus(),
                        sanitized.autoRepairEnabled());
            }
            if (plan.redeployRequired()) {
                safeRedeployForSettings(app, redeploy);
                verifySettingsRuntime(app, sanitized, redeploy);
                app = new InstalledApp(
                        app.appId(),
                        app.appName(),
                        app.status(),
                        app.runtimePath(),
                        app.composeProject(),
                        sanitized.accessUrl(),
                        app.installedAt());
            }
            if (privateChange && sanitized.tailscaleEnabled()) {
                var served = tailscaleService.serveHttps(sanitized.expectedLocalPort(), privatePort);
                if (!served.configured()) throw new InstallationException("The private link could not be updated. Check Tailscale in Access.");
                sanitized = settingsPolicy.withPrivateAccess(sanitized, served.privateUrl());
                verifySettingsPrivateMapping(privatePort, sanitized.expectedLocalPort());
            }
            repository.commitSettingsChange(app, sanitized);
        } catch (RuntimeException exception) {
            throw recoverFailedSettingsChange(checkpoint, exception);
        }
        repository.recordEvent(app.appId(), "settings_updated", "Updated application settings for " + app.appName() + ".");
        repository.recordEvent(app.appId(), "settings_apply_completed", "Applied settings for " + app.appName() + ".");
        if (createOnly) {
            activitySuccess("private_link_ready", "Private link ready for " + app.appName(),
                    "Autark-OS created and verified the requested private link.", appId);
        } else {
            activitySuccess("settings_updated", "Updated settings for " + app.appName(), "Application settings were saved.", app.appId());
        }
        return refresh(app);
    }

    public InstallModels.AppSettingsChangePlan settingsChangePlan(String appId, InstallModels.InstallSettings settings) {
        InstalledApp app = requireManagedApp(appId, "plan settings for");
        DockerInventorySnapshot inventory;
        try {
            inventory = dockerInventory.requireFresh();
        } catch (com.autarkos.host.HostInventoryException exception) {
            String reason = "Docker is unavailable, so Autark-OS cannot safely review this settings change yet.";
            return new InstallModels.AppSettingsChangePlan(appId, app.appName(), "blocked", "Docker unavailable",
                    reason, false, false, false, false, List.of(), List.of(), List.of(reason));
        }
        if (repository.settingsRecoveryFor(appId).isPresent()) {
            String reason = "Use Repair in My Apps to finish the saved settings recovery first.";
            return new InstallModels.AppSettingsChangePlan(appId, app.appName(), "blocked", "Settings recovery required",
                    reason, false, false, false, false, List.of(), List.of(), List.of(reason));
        }
        InstallModels.InstallSettings current = observedSettings(app, inventory);
        InstallModels.InstallSettings sanitized = settingsPolicy.sanitize(settings, app);
        try {
            validateAccessChange(app, current, sanitized);
        } catch (InstallationException exception) {
            return new InstallModels.AppSettingsChangePlan(appId, app.appName(), "blocked", "Access change unavailable",
                    exception.getMessage(), false, false, false, false, List.of(), List.of(), List.of(exception.getMessage()));
        }
        InstallModels.AppSettingsChangePlan plan = settingsPolicy.settingsChangePlan(app, current, sanitized);
        if (plan.saveAllowed()) {
            try {
                if (plan.redeployRequired()) prepareSettingsRedeploy(app, sanitized, inventory);
                boolean privateChange = current.tailscaleEnabled() != sanitized.tailscaleEnabled()
                        || (sanitized.tailscaleEnabled() && plan.redeployRequired());
                if (privateChange) {
                    Integer port = current.tailscaleEnabled() ? privateAccessStateResolver.resolve(appId, current, current.accessUrl()).expectedHttpsPort()
                            : AppPrivateAccessPorts.selectHttpsPort(appId, sanitized.expectedLocalPort(), repository);
                    if (port == null) throw new InstallationException("The private endpoint could not be determined.");
                    previousPrivateTarget(current, port);
                }
            } catch (InstallationException exception) {
                return new InstallModels.AppSettingsChangePlan(appId, app.appName(), "blocked", "Settings change unavailable",
                        exception.getMessage(), false, false, false, false, plan.changes(), plan.warnings(), List.of(exception.getMessage()));
            }
        }
        return plan.withPlanId(settingsReviewFingerprint(app, current, sanitized) + "." + java.util.UUID.randomUUID());
    }

    // The current listing authorizes new installs only. A refresh cannot retarget a live app.
    private java.util.Optional<ApplicationManifest> installedRelease(InstalledApp app) {
        var listed = catalogService.findById(app.appId());
        if (listed.isPresent() && !listed.get().externalRecipe()) return listed;
        return managedApps.installedCommunityRelease(app);
    }

    private InstallModels.InstallSettings observedSettings(InstalledApp app, DockerInventorySnapshot inventory) {
        var current = repository.settingsFor(app.appId()).orElseGet(() -> InstallModels.InstallSettings.defaults(app.accessUrl()));
        var manifest = installedRelease(app).orElse(null);
        var containers = inventory.ownedContainersFor(app.appId(), app.composeProject());
        String observed = runtimeStatusResolver.accessUrl(app, manifest, containers);
        return settingsPolicy.normalizeSettings(current, app, manifest, observed);
    }

    public static void requireSettingsReview(String planId) {
        if (planId == null || !planId.matches("[0-9a-f]{64}\\.[0-9a-f-]{36}")) {
            throw new InstallationException("Review the settings plan before applying this change.");
        }
    }

    private void validateAccessChange(InstalledApp app, InstallModels.InstallSettings current, InstallModels.InstallSettings requested) {
        boolean scopeChanged = current.tailscaleEnabled() != requested.tailscaleEnabled()
                || com.autarkos.network.HostAddress.isLoopbackUrl(current.accessUrl()) != com.autarkos.network.HostAddress.isLoopbackUrl(requested.accessUrl());
        if (scopeChanged) installedRelease(app).ifPresent(manifest -> InstallCustomizationResolver.accessMode(manifest,
                new InstallOptionsRequest.AccessOptions(requested.tailscaleEnabled(), requested.desiredAccessMode())));
    }

    private String settingsReviewFingerprint(InstalledApp app, InstallModels.InstallSettings current, InstallModels.InstallSettings requested) {
        try {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules()
                    .configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
            var ownership = repository.ownershipFor(app.appId()).orElseThrow(() -> new InstallationException("App ownership could not be confirmed."));
            byte[] intent = mapper.writeValueAsBytes(java.util.Arrays.asList(app.appId(), app.runtimePath(), app.composeProject(),
                    ownership.appInstanceId(), ownership.autarkOsInstanceId(), readCompose(composeFile(app)),
                    settingsIntent(current), settingsIntent(requested)));
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(intent));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException exception) {
            throw new InstallationException("The settings review could not be recorded.", exception);
        }
    }

    private List<Object> settingsIntent(InstallModels.InstallSettings settings) {
        return java.util.Arrays.asList(settings.accessUrl(), settings.privateAccessUrl(), settings.tailscaleEnabled(),
                settings.storageSubfolders(), settings.backup(), settings.desiredAccessMode(), settings.expectedLocalPort(),
                settings.expectedProtocol(), settings.autoRepairEnabled());
    }

    private SettingsRedeploy prepareSettingsRedeploy(
            InstalledApp app,
            InstallModels.InstallSettings settings,
            DockerInventorySnapshot inventory) {
        ApplicationManifest manifest = installedRelease(app)
                .orElseThrow(() -> new InstallationException("Autark-OS could not find the catalog template for " + app.appName() + "."));
        Path composePath = composeFile(app);
        String previousCompose = readCompose(composePath);
        InstallOptionsRequest options = new InstallOptionsRequest(
                new InstallOptionsRequest.PortOptions(settings.expectedLocalPort()),
                new InstallOptionsRequest.AccessOptions(settings.tailscaleEnabled(), settings.desiredAccessMode()),
                new InstallOptionsRequest.StorageOptions(settings.storageSubfolders()),
                new InstallOptionsRequest.BackupOptions(settings.backup().enabled(), settings.backup().frequency(), settings.backup().retention()));
        RuntimeModels.ResolvedRuntimeConfiguration configuration = InstallCustomizationResolver.resolveSettings(manifest, options, previousCompose);
        List<RuntimeModels.DockerContainerStatus> containers = inventory.ownedContainersFor(app.appId(), app.composeProject());
        if (containers.isEmpty()) {
            throw new InstallationException("Autark-OS cannot confirm this app's running state. Check Docker and the app in My Apps before changing its settings.");
        }
        boolean running = containers.stream().allMatch(container -> "running".equalsIgnoreCase(container.state()));
        boolean stopped = containers.stream().allMatch(container ->
                List.of("exited", "stopped", "created").contains(Objects.toString(container.state(), "").toLowerCase(java.util.Locale.ROOT)));
        if (!running && !stopped) {
            throw new InstallationException("The app is changing state or is only partly running. Wait for it to settle, or pause the whole app before changing settings.");
        }
        return new SettingsRedeploy(manifest, composePath, previousCompose, configuration, running, containers);
    }

    private record SettingsRedeploy(ApplicationManifest manifest, Path composePath, String previousCompose,
            RuntimeModels.ResolvedRuntimeConfiguration configuration, boolean running,
            List<RuntimeModels.DockerContainerStatus> previousContainers) { }

    private void safeRedeployForSettings(InstalledApp app, SettingsRedeploy redeploy) {
        Path composePath = redeploy.composePath();
        new ComposeRenderer(runtimeLayout).updatePorts(composePath, redeploy.manifest(), redeploy.configuration());
        if (!redeploy.running()) {
            repository.recordEvent(app.appId(), "settings_saved_stopped", "Saved settings for " + app.appName() + ". The app remains paused; its next start will use the new configuration.");
            return;
        }
        RuntimeModels.DockerComposeResult result = composeExecutor.up(composePath, app.composeProject());
        if (!result.successful()) {
            throw new InstallationException(failureReason(result.output()));
        }
        repository.recordEvent(app.appId(), "settings_redeploy_completed", "Updated Compose and restarted " + app.appName() + ".");
    }

    private InstallationException recoverFailedSettingsChange(AppSettingsCheckpoint checkpoint, RuntimeException applyFailure) {
        InstalledApp app = checkpoint.app();
        // Recovery must not depend on successfully writing an activity event.
        RuntimeException recoveryFailure = null;
        try {
            if (checkpoint.compose() != null) {
                restoreCompose(composeFile(app), checkpoint.compose());
                if (checkpoint.running()) {
                    var result = composeExecutor.up(composeFile(app), app.composeProject());
                    if (!result.successful()) throw new InstallationException(failureReason(result.output()));
                }
                List<RuntimeModels.DockerContainerStatus> observed = dockerInventory.requireFresh()
                        .ownedContainersFor(app.appId(), app.composeProject());
                boolean previousRuntimeRestored = observed.size() == checkpoint.containers().size()
                        && checkpoint.containers().stream().allMatch(previous ->
                        observed.stream().anyMatch(actual ->
                                Objects.equals(previous.name(), actual.name())
                                && Objects.equals(previous.service(), actual.service())
                                && Objects.equals(previous.ports(), actual.ports())
                                && (checkpoint.running() ? "running".equalsIgnoreCase(actual.state())
                                        : Objects.equals(previous.state(), actual.state()))));
                if (!previousRuntimeRestored) throw new InstallationException("Docker did not confirm the previous containers and port mappings.");
            }
            if (checkpoint.privateChange()) {
                // Remove only this attempt's exact proxy; never overwrite an unknown replacement.
                tailscaleService.invalidateServeConfig();
                var live = tailscaleService.serveConfig();
                if (!live.available()) throw new InstallationException("Private link recovery could not be inspected.");
                var mapping = live.mappings().stream().filter(item -> Objects.equals(item.servePort(), checkpoint.privatePort())).toList();
                String url = tailscaleService.privateUrlForPort(checkpoint.privatePort());
                if (!mapping.isEmpty() && !(checkpoint.previousPrivateLocalPort() != null && mapping.size() == 1
                        && mapping.getFirst().matchesNodeProxy(url, checkpoint.previousPrivateLocalPort()))) {
                    var removed = tailscaleService.disableHttps(checkpoint.privatePort(), checkpoint.proposedPrivateLocalPort());
                    if (!removed.configured()) throw new InstallationException("Private link recovery could not remove the attempted mapping safely.");
                }
                if (checkpoint.previousPrivateLocalPort() != null) {
                    var restored = tailscaleService.serveHttps(checkpoint.previousPrivateLocalPort(), checkpoint.privatePort());
                    if (!restored.configured()) throw new InstallationException("The previous private link could not be restored.");
                }
                verifySettingsPrivateMapping(checkpoint.privatePort(), checkpoint.previousPrivateLocalPort());
            }
            repository.commitSettingsChange(app, checkpoint.settings());
        } catch (RuntimeException exception) {
            recoveryFailure = exception;
        }
        String message = recoveryFailure == null
                ? "The settings change failed. The previous container configuration was restored and "
                        + (checkpoint.running() ? "the previous containers are running again." : "the previous settings are saved.")
                        + " Check the app and its access in My Apps before trying again."
                : "The settings change failed and recovery could not be confirmed. Use Repair in My Apps to retry saved recovery and review Diagnostics. Do not uninstall it to resolve this error.";
        var failure = new InstallationException(message, applyFailure);
        if (recoveryFailure != null) failure.addSuppressed(recoveryFailure);
        String eventType = recoveryFailure == null ? "settings_rollback_completed" : "settings_rollback_failed";
        try {
            repository.recordEvent(app.appId(), "settings_redeploy_failed", "The new application settings could not be applied.");
            repository.recordEvent(app.appId(), eventType, message);
            activityWarning(eventType, "Settings change failed for " + app.appName(), message, app.appId());
        } catch (RuntimeException loggingFailure) {
            failure.addSuppressed(loggingFailure);
        }
        return failure;
    }

    private String encodeSettingsCheckpoint(AppSettingsCheckpoint checkpoint) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsString(checkpoint);
        } catch (IOException exception) {
            throw new InstallationException("Autark-OS could not save the settings recovery record. No settings were changed.", exception);
        }
    }

    private AppSettingsCheckpoint readSettingsCheckpoint(String snapshot) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().readValue(snapshot, AppSettingsCheckpoint.class);
        } catch (IOException exception) {
            throw new InstallationException("The saved settings recovery record could not be read. Review Diagnostics.", exception);
        }
    }

    private void verifySettingsPrivateMapping(int privatePort, Integer localPort) {
        var config = tailscaleService.serveConfig();
        boolean matches = config.available() && (localPort == null
                ? config.mappings().stream().noneMatch(mapping -> Objects.equals(mapping.servePort(), privatePort))
                : config.mappings().stream().anyMatch(mapping -> mapping.matchesNodeProxy(tailscaleService.privateUrlForPort(privatePort), localPort)));
        if (!matches) throw new InstallationException("Tailscale did not confirm the expected private link configuration.");
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void recoverInterruptedSettings() {
        for (InstalledApp app : repository.findAllApps()) {
            if (repository.settingsRecoveryFor(app.appId()).isEmpty()) continue;
            try {
                repair(app.appId());
            } catch (RuntimeException exception) {
                activityWarning("settings_recovery_pending", "Settings recovery needs attention", "Use Repair in My Apps to retry saved settings recovery.", app.appId());
            }
        }
    }

    private String readCompose(Path composePath) {
        try {
            return Files.exists(composePath) ? Files.readString(composePath) : null;
        } catch (IOException exception) {
            throw new InstallationException("Autark-OS could not read the existing Compose file before applying settings.", exception);
        }
    }

    private void restoreCompose(Path composePath, String previousCompose) {
        if (previousCompose == null) {
            return;
        }
        try {
            Files.writeString(composePath, previousCompose);
        } catch (IOException exception) {
            throw new InstallationException("Autark-OS could not restore the previous Compose file after a failed settings change.", exception);
        }
    }

    private void repairPrivateAccess(InstalledApp app) {
        var current = observedSettings(app, requireFreshMutationInventory(app));
        if (!current.tailscaleEnabled()) throw new InstallationException("Review app settings to enable private access first.");
        updateSettingsUnlocked(app.appId(), current, null, SettingsAction.REPAIR);
    }

    private Integer previousPrivateTarget(InstallModels.InstallSettings current, int privatePort) {
        var status = tailscaleService.status();
        if (!status.connected()) throw new InstallationException("Connect this server to Tailscale before changing private access.");
        tailscaleService.invalidateServeConfig();
        var config = tailscaleService.serveConfig();
        if (!config.available()) throw new InstallationException("Private links could not be inspected. Retry the access check before changing settings.");
        var existing = config.mappings().stream().filter(mapping -> Objects.equals(mapping.servePort(), privatePort)).toList();
        if (existing.isEmpty()) return null;
        Integer localPort = current.expectedLocalPort() != null ? current.expectedLocalPort() : AppPrivateAccessPorts.portFromUrl(current.accessUrl());
        if (existing.size() != 1 || !current.tailscaleEnabled() || current.privateAccessUrl() == null || localPort == null
                || !existing.getFirst().matchesNodeProxy(current.privateAccessUrl(), localPort)) {
            throw new InstallationException("This private endpoint has a mapping whose ownership cannot be confirmed. Autark-OS will leave it unchanged. Review private links in Access.");
        }
        return localPort;
    }

    private void verifySettingsRuntime(InstalledApp app, InstallModels.InstallSettings requested, SettingsRedeploy redeploy) {
        if (!redeploy.running()) return;
        var containers = requireFreshMutationInventory(app).ownedContainersFor(app.appId(), app.composeProject());
        if (containers.size() != redeploy.previousContainers().size() || containers.stream().anyMatch(container -> !"running".equalsIgnoreCase(container.state()))) {
            throw new InstallationException("Docker did not confirm that the updated app is running.");
        }
        String observed = runtimeStatusResolver.publishedAccessUrl(containers, requested.expectedLocalPort(), requested.expectedLocalPort()).orElse(null);
        if (!Objects.equals(AppPrivateAccessPorts.portFromUrl(observed), requested.expectedLocalPort())
                || com.autarkos.network.HostAddress.isLoopbackUrl(observed) != com.autarkos.network.HostAddress.isLoopbackUrl(requested.accessUrl())) {
            throw new InstallationException("Docker did not confirm the reviewed dashboard port and access scope.");
        }
    }

    private boolean shouldRepairPrivateAccess(AppHealthSnapshot snapshot) {
        return List.of("unreachable", "missing", "mismatched", "port_conflict", "unknown").contains(snapshot.privateAccessStatus());
    }

    private String repairMessage(InstalledApp app, AppHealthSnapshot before, AppHealthSnapshot after, boolean privateAccessRepaired) {
        if (privateAccessRepaired) {
            return "Autark-OS repaired the private network link for " + app.appName() + ".";
        }
        if (AutarkOsStates.AppStatus.READY.equals(after.status())) {
            return "Autark-OS repaired " + app.appName() + ". It is ready now.";
        }
        if (AutarkOsStates.AppStatus.STARTING.equals(after.status())) {
            return "Autark-OS repaired " + app.appName() + " and it is starting now.";
        }
        if (before.status().equals(after.status())) {
            return "Autark-OS tried to repair " + app.appName() + ", but it still needs attention.";
        }
        return "Autark-OS moved " + app.appName() + " from " + before.status() + " to " + after.status() + ".";
    }

    private String repairPlanLabel(AppHealthSnapshot snapshot) {
        if (shouldRepairPrivateAccess(snapshot)) {
            return "It is recreating the private HTTPS link.";
        }
        if (AutarkOsStates.AppStatus.PAUSED.equals(snapshot.status())) {
            return "It is starting the app containers.";
        }
        return "It is restarting the app containers and checking again.";
    }

    private String failureReason(RuntimeException exception) {
        return firstPresent(exception.getMessage(), "Repair failed before Autark-OS could read a reason.");
    }

    private String failureReason(List<String> output) {
        String reason = output == null ? "" : String.join("\n", output).trim();
        return firstPresent(reason, "The repair command failed without returning details.");
    }

    private void saveRepairState(InstalledApp app, String status) {
        InstallModels.InstallSettings current = repository.settingsFor(app.appId()).orElseGet(() -> InstallModels.InstallSettings.defaults(app.accessUrl()));
        repository.saveSettings(app.appId(), new InstallModels.InstallSettings(
                current.accessUrl(),
                current.privateAccessUrl(),
                current.tailscaleEnabled(),
                current.storageSubfolders(),
                current.backup(),
                current.desiredAccessMode(),
                current.privateAccessRequirement(),
                current.expectedLocalPort(),
                current.expectedProtocol(),
                current.lastAccessCheckAt(),
                current.lastSuccessfulAccessAt(),
                Instant.now(),
                status,
                current.autoRepairEnabled()));
    }

    // Trusted install flows supply stable keys, never a URL or a second runtime.
    public void attachLauncher(String appId, String instanceId, String launcherId, String name) {
        recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> {
            var app = requireManagedApp(appId, "add a shortcut to");
            requireFreshMutationInventory(app);
            assertNoPendingSettingsRecovery(app);
            if (launcherId == null || !launcherId.matches("[a-z0-9][a-z0-9._-]{0,79}")
                    || name == null || name.isBlank() || name.length() > 80) {
                throw new InstallationException("Choose a valid shortcut name and identifier.");
            }
            if (repository.insertLauncher(appId, instanceId, launcherId, name.strip()) == 0) {
                boolean same = repository.activeLaunchers().stream().anyMatch(row -> appId.equals(row.getAppId())
                        && row.getAppInstanceId().equals(instanceId) && launcherId.equals(row.getLauncherId())
                        && row.getName().equals(name.strip()));
                if (!same) throw new InstallationException("The installation or shortcut changed. Review the app before adding a shortcut.");
            } else {
                activitySuccess("launcher_added", "Shortcut added for " + app.appName(), "The shortcut uses the existing installation.", appId);
            }
            return null;
        });
    }

    public void detachLauncher(String appId, String instanceId, String launcherId) {
        recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> {
            var app = requireManagedApp(appId, "remove a shortcut from");
            var owner = repository.ownershipFor(appId).orElseThrow();
            if (!owner.appInstanceId().equals(instanceId)) throw new InstallationException("The installation changed. Review the app again.");
            if (repository.deleteLauncher(appId, instanceId, owner.autarkOsInstanceId(), launcherId) > 0) {
                activitySuccess("launcher_removed", "Shortcut removed for " + app.appName(), "The app and its data were kept.", appId);
            }
            return null;
        });
    }

    public static final String SHARED_SERVICE_REASON = "Uninstall is unavailable while Home shortcuts depend on this app.";

    private void requireNoLaunchers(String appId) {
        if (repository.launcherCount(appId) > 0) throw new InstallationException(SHARED_SERVICE_REASON);
    }

    public InstallModels.UninstallPlan uninstallPlan(String appId) {
        InstalledApp app = requireManagedApp(appId, "plan removal for");
        requireNoLaunchers(appId);
        var storage = managedApps.durableStorage(app, true);
        return uninstallService.uninstallPlan(app, storage.community());
    }

    public AppActionResult uninstall(String appId) {
        return recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.UNINSTALL_CHECKPOINT, () -> {
            InstalledApp app = requireManagedApp(appId, "uninstall");
            requireNoLaunchers(appId);
            ManagedStorageContractService.Contract storage = managedApps.durableStorage(app, true);
            requireFreshMutationInventory(app);
            assertNoPendingSettingsRecovery(app);
            InstallModels.InstallSettings settings = repository.settingsFor(app.appId()).orElseGet(() -> InstallModels.InstallSettings.defaults(app.accessUrl()));
            CheckpointState state = prepareCheckpoint(appId);
            try {
                stopForCheckpoint(state);
                AppActionResult result = uninstallService.uninstall(app, settings, composeFile(app), storage);
                completeCheckpoint(state, storage.community() ? "App removed. Managed folders kept on disk without a checkpoint."
                        : "App removed. Its data and verified safety checkpoint were preserved.");
                return result;
            } catch (RuntimeException failure) {
                var recoveryFailure = resumeAfterCheckpoint(state);
                throw new InstallationException(failure.getMessage() + recoveryFailure.map(message -> " " + message).orElse(""), failure);
            }
        });
    }

    private AppRuntimeView refresh(InstalledApp app) {
        return refresh(app, dockerInventory.requireFresh(), privateAccessStateResolver.snapshot(), backupDestination::current);
    }

    private AppRuntimeView refresh(InstalledApp app, DockerInventorySnapshot inventory,
            PrivateAccessStateResolver.Snapshot access, java.util.function.Supplier<com.autarkos.backups.BackupModels.BackupDestination> destination) {
        ApplicationManifest manifest = installedRelease(app).orElse(null);
        inventory.requireUsable();
        List<RuntimeModels.DockerContainerStatus> containers = inventory.ownedContainersFor(app.appId(), app.composeProject());
        AppRuntimeStatus status = runtimeStatusResolver.normalize(containers, manifest);
        String category = manifest == null ? "Installed" : manifest.category();
        String description = manifest == null ? "Managed by Autark-OS." : manifest.description();
        String version = manifest == null ? "Unknown" : manifest.version();
        String image = manifest == null ? null : manifest.image();
        List<com.autarkos.marketplace.model.ConfigurationItem> appConfiguration = manifest == null || manifest.configuration() == null ? List.of() : manifest.configuration();
        String accessUrl = runtimeStatusResolver.accessUrl(app, manifest, containers);
        InstallModels.InstallSettings settings = settingsPolicy.normalizeSettings(repository.settingsFor(app.appId()).orElseGet(() -> InstallModels.InstallSettings.defaults(accessUrl)), app, manifest, accessUrl);
        if (accessUrl != null && !accessUrl.equals(app.accessUrl()) && repository.settingsRecoveryFor(app.appId()).isEmpty()) {
            repository.save(new InstalledApp(
                    app.appId(),
                    app.appName(),
                    status.friendlyStatus(),
                    app.runtimePath(),
                    app.composeProject(),
                    accessUrl,
                    app.installedAt()));
        }
        if (accessUrl != null && !accessUrl.equals(settings.accessUrl())) {
            settings = settingsPolicy.normalizeSettings(new InstallModels.InstallSettings(
                    accessUrl,
                    settings.privateAccessUrl(),
                    settings.tailscaleEnabled(),
                    settings.storageSubfolders(),
                    settings.backup(),
                    settings.desiredAccessMode(),
                    settings.privateAccessRequirement(),
                    settings.expectedLocalPort(),
                    settings.expectedProtocol(),
                    settings.lastAccessCheckAt(),
                    settings.lastSuccessfulAccessAt(),
                    settings.lastRepairAttemptAt(),
                    settings.lastRepairStatus(),
                    settings.autoRepairEnabled()), app, manifest, accessUrl);
            repository.saveSettings(app.appId(), settings);
        }
        PrivateAccessState privateAccess = privateAccessStateResolver.resolve(
                app.appId(), settings, accessUrl, access.status(), access.config());
        String verifiedPrivateUrl = privateAccess.verifiedPrivateUrl();
        GuideModels.PostInstallGuide usageGuide = usageGuide(manifest, accessUrl, verifiedPrivateUrl);
        GuideModels.AppSetupGuide setupGuide = setupGuide(manifest, accessUrl, verifiedPrivateUrl);
        AccessModels.AccessDesiredState desiredAccess = settingsPolicy.desiredAccessState(settings, manifest, accessUrl, privateAccess);
        AccessModels.AccessObservedState observedAccess = settingsPolicy.observedAccessState(settings, accessUrl, privateAccess);
        AccessModels.AppAccessRoute accessRoute = settingsPolicy.accessRoute(settings, accessUrl, observedAccess, privateAccess);
        AppHealthSnapshot healthSnapshot = healthService.healthSnapshot(app, manifest, status, accessUrl, settings, privateAccess);
        if (!recoveryOperations.plannedDowntime(app.appId())) repository.updateStatus(app.appId(), healthSnapshot.status());
        String remediationStatus = healthSnapshot.status();
        String backupState = backupState(app, settings, destination);
        ReliabilityModels.AppRemediationView remediation = AppRemediationPolicy.remediation(
                app.appName(),
                remediationStatus,
                settings.lastRepairStatus(),
                settings.autoRepairEnabled(),
                AutarkOsStates.BackupState.PROTECTED_BY_RESTORE_POINT.equals(backupState),
                isRepairAvailable(remediationStatus));
        return new AppRuntimeView(
                app.appId(),
                app.appName(),
                category,
                description,
                version,
                image,
                ApplicationRuntimeState.fromStatus(healthSnapshot.status()),
                app.runtimePath(),
                app.composeProject(),
                accessUrl,
                accessRoute,
                desiredAccess,
                observedAccess,
                app.installedAt(),
                settings.backup().label(),
                backupState,
                settings,
                RuntimeModels.AppTelemetry.unavailable(),
                healthSnapshot,
                usageGuide,
                setupGuide,
                appConfiguration,
                remediation,
                repository.eventsFor(app.appId(), EVENT_LIMIT));
    }

    private String backupState(InstalledApp app, InstallModels.InstallSettings settings,
            java.util.function.Supplier<com.autarkos.backups.BackupModels.BackupDestination> destination) {
        var points = backupRepository.containingApp(app.appId()).stream().map(RestorePoints::toDomain).toList();
        return BackupProtectionPolicy.facts(app, settings != null && settings.backup() != null && settings.backup().enabled(),
                BackupProtectionPolicy.profile(app, catalogService),
                points, points.isEmpty() ? null : destination.get()).state();
    }

    private boolean isRepairAvailable(String status) {
        return AutarkOsStates.AppStatus.NEEDS_ATTENTION.equals(status) || AutarkOsStates.AppStatus.UNAVAILABLE.equals(status) || AutarkOsStates.AppStatus.MISSING.equals(status) || AutarkOsStates.AppStatus.PAUSED.equals(status);
    }

    private GuideModels.PostInstallGuide usageGuide(ApplicationManifest manifest, String accessUrl, String privateAccessUrl) {
        if (manifest == null) {
            return null;
        }
        return postInstallGuideBuilder.build(manifest, accessUrl, privateAccessUrl, installedProvisioningValues(manifest));
    }

    private GuideModels.AppSetupGuide setupGuide(ApplicationManifest manifest, String accessUrl, String privateAccessUrl) {
        if (manifest == null) {
            return null;
        }
        return postInstallGuideBuilder.buildSetupGuide(
                manifest,
                accessUrl,
                privateAccessUrl,
                installedProvisioningValues(manifest),
                managedInstalledApps().stream().map(InstalledApp::appId).collect(java.util.stream.Collectors.toSet()));
    }

    private GuideModels.PostInstallProvisioningResult installedProvisioningValues(ApplicationManifest manifest) {
        if (!"obsidian-livesync".equals(manifest.id())) {
            return GuideModels.PostInstallProvisioningResult.empty();
        }
        Map<String, String> environment = new LinkedHashMap<>();
        for (String entry : manifest.runtime().environment()) {
            String[] parts = entry.split("=", 2);
            if (parts.length == 2) {
                environment.put(parts[0], parts[1]);
            }
        }
        return new GuideModels.PostInstallProvisioningResult(
                List.of(),
                List.of(),
                Map.of(
                        "username", environment.getOrDefault("COUCHDB_USER", "autarkos"),
                        "password", environment.getOrDefault("COUCHDB_PASSWORD", ""),
                        "database", "obsidian"));
    }

    private String firstPresent(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private List<InstalledApp> managedInstalledApps() {
        return managedApps.managedApps();
    }

    private DockerInventorySnapshot requireFreshMutationInventory(InstalledApp app) {
        DockerInventorySnapshot inventory = dockerInventory.requireFresh();
        inventory.requireMutationOwnership(app.appId());
        return inventory;
    }

    private void assertNoPendingSettingsRecovery(InstalledApp app) {
        if (repository.settingsRecoveryFor(app.appId()).isPresent()) {
            throw new InstallationException("This app has an unfinished settings change. Use Repair in My Apps before changing it again.");
        }
    }

    private void activityInfo(String action, String title, String message, String appId) {
        activityLogService.info("applications", action, title, message, appId);
    }

    private void activitySuccess(String action, String title, String message, String appId) {
        activityLogService.success("applications", action, title, message, appId);
    }

    private void activityWarning(String action, String title, String message, String appId) {
        activityLogService.warning("applications", action, title, message, appId);
    }

    private void activityError(String action, String title, String message, String appId, RuntimeException exception) {
        activityLogService.error("applications", action, title, message, appId, exception);
    }

    private Path composeFile(InstalledApp app) {
        return Path.of(app.runtimePath()).resolve("compose.yaml");
    }

}
