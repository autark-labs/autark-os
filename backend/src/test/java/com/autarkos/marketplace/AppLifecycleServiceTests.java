package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.apps.ApplicationState;
import com.autarkos.backups.BackupRepository;
import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.RecoveryOperationConflictException;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.backups.RestorePoint;
import com.autarkos.backups.RestorePoints;
import com.autarkos.fileops.AutarkOsFileOpsService;
import com.autarkos.fileops.LocalAutarkOsFileOperations;
import com.autarkos.marketplace.catalog.ManifestValidator;
import com.autarkos.marketplace.catalog.ManifestYamlReader;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.install.AppActionResult;
import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.install.AppAccessChecker;
import com.autarkos.marketplace.install.AppGuardianService;
import com.autarkos.marketplace.install.AppHealthSnapshot;
import com.autarkos.marketplace.install.AppLifecycleService;
import com.autarkos.marketplace.install.AppReliabilityService;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.DockerComposeExecutor;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.marketplace.install.ManagedAppAttestationService;
import com.autarkos.marketplace.install.PostInstallGuideBuilder;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.ReliabilityModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.network.tailscale.TailscaleServeResult;
import com.autarkos.network.tailscale.TailscaleServeConfig;
import com.autarkos.network.tailscale.TailscaleServeMapping;
import com.autarkos.network.tailscale.DevTailscaleService;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.network.tailscale.TailscaleStatus;
import com.autarkos.system.AutarkOsIdentity;
import com.autarkos.testsupport.JpaTestRepositories;
import com.autarkos.testsupport.ManagedAppTestContract;
import com.autarkos.testsupport.RestorePointTestRecords;

class AppLifecycleServiceTests {

    @TempDir
    Path runtimeRoot;

    InstalledAppRepository repository;
    AppLifecycleService service;
    FakeLifecycleDockerComposeExecutor composeExecutor;
    com.autarkos.jobs.AutarkOsJobService checkpointJobs;
    FakeTailscaleService tailscaleService;
    RuntimeLayout runtimeLayout;
    BackupRepository backupRepository;
    RecoveryOperationCoordinator recoveryOperations;
    BackupDestinationService backupDestinationService;
    FakeAppAccessChecker accessChecker;
    AutarkOsIdentity identity;
    MarketplaceCatalogService lifecycleCatalog;

    @BeforeEach
    void setUp() throws Exception {
        openServices();
        Path appRoot = runtimeRoot.resolve("apps/vaultwarden");
        Files.createDirectories(appRoot);
        Files.writeString(appRoot.resolve("compose.yaml"), "services:\n  vaultwarden:\n    image: vaultwarden/server:1.36.0\n    ports:\n      - '8090:80'\n    labels:\n      - autark-os.instance-id=test-owner\n");
        repository.save(new InstalledApp("vaultwarden", "Vaultwarden", "Installed", appRoot.toString(), "autark-os-vaultwarden", "http://localhost:8090", Instant.parse("2026-06-11T00:00:00Z")));
        repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                "vaultwarden",
                "appinst_vaultwarden",
                "vaultwarden",
                "pos_test",
                appRoot.toString(),
                "ready",
                "owned",
                Instant.parse("2026-06-11T00:00:00Z"),
                Instant.parse("2026-06-11T00:00:00Z")));
        ManagedAppTestContract.writeAll(repository, runtimeLayout, identity);
        repository.recordEvent("vaultwarden", "installed", "Vaultwarden installed successfully.");
    }

    void openServices() {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        runtimeLayout = new RuntimeLayout(properties);
        repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        backupRepository = JpaTestRepositories.backupRepository(runtimeLayout);
        recoveryOperations = new RecoveryOperationCoordinator();
        backupDestinationService = mock(BackupDestinationService.class);
        when(backupDestinationService.activeRoot()).thenReturn(runtimeRoot.resolve("backups"));
        composeExecutor = new FakeLifecycleDockerComposeExecutor();
        tailscaleService = new FakeTailscaleService();
        accessChecker = new FakeAppAccessChecker();
        identity = new AutarkOsIdentity("pos_test", "test", runtimeRoot.toString(),
                "runtime-hash", Instant.parse("2026-06-11T00:00:00Z"), 1);
        lifecycleCatalog = legacyDashboardCatalog();
        checkpointJobs = new com.autarkos.jobs.AutarkOsJobService(JpaTestRepositories.jobRepository(runtimeLayout), Runnable::run, false);
        service = new AppLifecycleService(
                repository,
                composeExecutor,
                lifecycleCatalog,
                runtimeLayout,
                new PostInstallGuideBuilder(),
                tailscaleService,
                mock(com.autarkos.activity.ActivityLogService.class),
                backupRepository,
                new com.autarkos.marketplace.install.AppTelemetryService(composeExecutor),
                backupDestinationService,
                recoveryOperations,
                new AutarkOsFileOpsService(runtimeLayout, new LocalAutarkOsFileOperations()),
                managedApps(),
                accessChecker,
                dockerInventory(), checkpointJobs);
    }

    @Test
    void sharedLaunchersDoNotFollowAReplacementInstallationOrAnotherOwner() {
        var previous = repository.ownershipFor("vaultwarden").orElseThrow();
        service.attachLauncher(previous.appId(), previous.appInstanceId(), "first", "First");
        for (boolean replaced : List.of(true, false)) {
            repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                    previous.appId(), replaced ? "new" : previous.appInstanceId(), previous.catalogAppId(),
                    replaced ? previous.autarkOsInstanceId() : "another-host", previous.runtimePathOrHash(),
                    previous.installState(), previous.ownershipStatus(), previous.createdAt(), previous.updatedAt()));
            assertThat(repository.activeLaunchers()).isEmpty();
            assertThat(repository.launcherCount(previous.appId())).isZero();
        }
        repository.saveOwnershipMetadata(previous);
        assertThat(repository.activeLaunchers()).hasSize(1);
    }

    @Test
    void sharedLaunchersSurviveRestartAndCannotRemoveOrRetargetTheService() throws Exception {
        var data = runtimeRoot.resolve("apps/vaultwarden/important.txt");
        Files.writeString(data, "keep this library");
        String app = "vaultwarden";
        String instance = repository.ownershipFor(app).orElseThrow().appInstanceId();
        service.uninstallPlan(app);
        service.attachLauncher(app, instance, "first", "First");
        service.attachLauncher(app, instance, "first", "First");
        service.attachLauncher(app, instance, "second", "Second");
        assertThatThrownBy(() -> service.attachLauncher(app, instance, "first", "Other")).hasMessageContaining("changed");
        assertThatThrownBy(() -> service.attachLauncher(app, "replaced", "third", "Third")).hasMessageContaining("changed");
        assertThatThrownBy(() -> service.uninstallPlan(app)).hasMessageContaining("shortcuts");
        assertThatThrownBy(() -> service.uninstall(app)).hasMessageContaining("shortcuts");

        JpaTestRepositories.close(runtimeLayout);
        openServices();
        assertThat(repository.activeLaunchers()).extracting(row -> row.getLauncherId()).containsExactly("first", "second");
        assertThatThrownBy(() -> service.detachLauncher(app, "old-instance", "second")).hasMessageContaining("changed");
        service.detachLauncher(app, instance, "first");
        service.detachLauncher(app, instance, "first");
        assertThat(repository.activeLaunchers()).extracting(row -> row.getLauncherId()).containsExactly("second");
        assertThatThrownBy(() -> service.uninstall(app)).hasMessageContaining("shortcuts");
        assertThat(repository.findAllApps()).hasSize(1);
        assertThat(data).hasContent("keep this library");
        service.detachLauncher(app, instance, "second");
        assertThat(service.uninstallPlan(app)).isNotNull();
        assertThat(repository.findAppById(app)).isPresent();
        assertThat(data).hasContent("keep this library");
    }

    @Test
    void rejectsPerAppCadenceChangesAndPreservesLegacyCadenceOnOtherEdits() {
        var original = new InstallModels.InstallSettings("http://localhost:8090", null, false,
                java.util.Map.of(), new InstallModels.BackupPolicy(true, "hourly", 3));
        repository.saveSettings("vaultwarden", original);
        var changedCadence = new InstallModels.InstallSettings("http://localhost:8090", null, false,
                java.util.Map.of(), new InstallModels.BackupPolicy(true, "weekly", 3));
        assertThat(service.settingsChangePlan("vaultwarden", changedCadence).blockedReasons())
                .anyMatch(reason -> reason.contains("shared by all apps"));
        assertThatThrownBy(() -> applySettings("vaultwarden", changedCadence))
                .hasMessageContaining("shared by all apps");
        var participation = new InstallModels.InstallSettings("http://localhost:8090", null, false,
                java.util.Map.of(), new InstallModels.BackupPolicy(false, "hourly", 5));
        applySettings("vaultwarden", participation);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().backup())
                .isEqualTo(new InstallModels.BackupPolicy(false, "hourly", 5));
    }

    @Test
    void returnsFriendlyRuntimeStatusAndRecentEvents() {
        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.state()).isEqualTo(ApplicationRuntimeState.READY);
        assertThat(app.healthSnapshot().status()).isEqualTo("Ready");
        assertThat(app.healthSnapshot()).isNotNull();
        assertThat(repository.healthFor("vaultwarden")).isPresent();
        assertThat(app.category()).isEqualTo("Security");
        assertThat(app.telemetry().cpuPercent()).isEqualTo("Unavailable");
        assertThat(app.appConfiguration()).isNotEmpty();
        assertThat(app.recentEvents()).hasSize(1);
    }

    private AppRuntimeView applySettings(String appId, InstallModels.InstallSettings settings) {
        var plan = service.settingsChangePlan(appId, settings);
        if (!plan.saveAllowed()) throw new com.autarkos.marketplace.install.InstallationException(String.join(" ", plan.blockedReasons()));
        return service.updateSettings(appId, settings, plan.planId());
    }

    @Test
    void httpsAppPrivateToggleDoesNotBlockUnrelatedPreferenceEdits() {
        var currentCatalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        when(lifecycleCatalog.findById("vaultwarden")).thenReturn(currentCatalog.findById("vaultwarden"));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden", "vaultwarden", "running", "healthy", "Up", "127.0.0.1:8090->80/tcp"));
        // A legacy server-only installation stays server-only until its owner changes access.
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings("http://localhost:8090", null, false,
                java.util.Map.of(), InstallModels.BackupPolicy.defaults(), "local", "disabled", 8090, "http", null, null, null, null, true));
        var current = repository.settingsFor("vaultwarden").orElseThrow();
        assertThat(current.tailscaleEnabled()).isFalse();
        assertThat(current.privateAccessRequirement()).isEqualTo("disabled");
        var preferences = new InstallModels.InstallSettings(current.accessUrl(), null, false,
                current.storageSubfolders(), new InstallModels.BackupPolicy(true, current.backup().frequency(), 14),
                current.desiredAccessMode(), current.privateAccessRequirement(), current.expectedLocalPort(),
                current.expectedProtocol(), null, null, null, null, current.autoRepairEnabled());

        assertThat(service.settingsChangePlan("vaultwarden", preferences).saveAllowed()).isTrue();
        var updated = applySettings("vaultwarden", preferences);
        assertThat(updated.settings().backup().frequency()).isEqualTo(current.backup().frequency());
        assertThat(updated.settings().tailscaleEnabled()).isFalse();
    }

    @Test
    void runtimeObservationFailureDoesNotTurnAnAppIntoAStoppedOrMissingApp() {
        composeExecutor.observationFails = true;

        assertThatThrownBy(() -> service.getApp("vaultwarden"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Previous application state is retained");
        assertThat(repository.findAppById("vaultwarden")).hasValueSatisfying(app ->
                assertThat(app.status()).isEqualTo("Installed"));
    }

    @Test
    void lifecycleActionConflictsWithAnActiveBackupOnAnotherThread() throws Exception {
        CountDownLatch backupStarted = new CountDownLatch(1);
        CountDownLatch releaseBackup = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            var activeBackup = executor.submit(() -> recoveryOperations.runExclusive(
                    RecoveryOperationCoordinator.Operation.APP_BACKUP,
                    () -> {
                        backupStarted.countDown();
                        try {
                            releaseBackup.await(2, TimeUnit.SECONDS);
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(exception);
                        }
                        return null;
                    }));
            assertThat(backupStarted.await(2, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> service.start("vaultwarden"))
                    .isInstanceOf(RecoveryOperationConflictException.class)
                    .hasMessageContaining("already creating an app backup");
            assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                    .isInstanceOf(RecoveryOperationConflictException.class);
            assertThat(composeExecutor.upCalled).isFalse();

            releaseBackup.countDown();
            activeBackup.get(2, TimeUnit.SECONDS);
        } finally {
            releaseBackup.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void telemetryIsLoadedOnDemandOutsideApplicationListRefresh() {
        assertThat(service.telemetry("vaultwarden").cpuPercent()).isEqualTo("1.25%");
    }

    @Test
    void lifecycleActionRejectsLegacyUnscopedAppsBeforeCallingDocker() {
        repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                "vaultwarden",
                "",
                "vaultwarden",
                "",
                runtimeRoot.resolve("apps/vaultwarden").toString(),
                "legacy_unscoped",
                "legacy_unscoped",
                Instant.parse("2026-06-11T00:00:00Z"),
                Instant.parse("2026-06-11T00:00:00Z")));

        assertThatThrownBy(() -> service.start("vaultwarden"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("not fully managed")
                .hasMessageContaining("ownership record does not belong");
        assertThat(composeExecutor.upCalled).isFalse();
    }

    @Test
    void lifecycleStartFailureExplainsPortConflictInUserLanguage() {
        composeExecutor.failUpOutput = List.of(
                "Error response from daemon: failed to bind host port 0.0.0.0:8385/tcp: address already in use");

        assertThatThrownBy(() -> service.start("vaultwarden"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Port 8385 is already in use")
                .hasMessageContaining("change the app port");
    }

    @Test
    void telemetryForAllAppsUsesAppIdsAsKeys() {
        assertThat(service.telemetry())
                .containsKey("vaultwarden")
                .extractingByKey("vaultwarden")
                .satisfies(telemetry -> assertThat(telemetry.cpuPercent()).isEqualTo("1.25%"));
    }

    @Test
    void eachAppListUsesOneFreshPrivateAccessObservationForBothHealthAndLinks() throws Exception {
        var root = runtimeLayout.appRoot("homepage");
        Files.createDirectories(root);
        var installedAt = Instant.parse("2026-06-11T00:00:00Z");
        repository.save(new InstalledApp("homepage", "Homepage", "Ready", root.toString(),
                "autark-os-homepage", "http://localhost:3000", installedAt));
        repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                "homepage", "appinst_homepage", "homepage", identity.instanceId(), root.toString(),
                "ready", "owned", installedAt, installedAt));
        ManagedAppTestContract.writeAll(repository, runtimeLayout, identity);

        assertThat(service.listApps()).hasSize(2);
        assertThat(tailscaleService.statusReads).isOne();
        assertThat(service.listApps()).hasSize(2);
        assertThat(tailscaleService.statusReads).isEqualTo(2);
    }

    @Test
    void appListOnlyIncludesOwnedInstalledApps() throws Exception {
        Path homepageRoot = runtimeRoot.resolve("apps/homepage");
        Files.createDirectories(homepageRoot);
        repository.save(new InstalledApp("homepage", "Homepage", "Ready", homepageRoot.toString(), "autark-os-homepage", "http://localhost:3000", Instant.parse("2026-06-11T00:00:00Z")));
        assertThat(service.listApps())
                .extracting(AppRuntimeView::appId)
                .containsExactly("vaultwarden");
    }

    @Test
    void accessChecksAreKeyedByAppId() {
        assertThat(service.accessChecks())
                .containsKey("vaultwarden")
                .extractingByKey("vaultwarden")
                .satisfies(check -> assertThat(check.status()).isIn("reachable", "unreachable"));
    }

    @Test
    void healthSnapshotTreatsSlowStartupAsStartingDuringGracePeriod() {
        repository.save(new InstalledApp("vaultwarden", "Vaultwarden", "Installed", runtimeRoot.resolve("apps/vaultwarden").toString(), "autark-os-vaultwarden", "http://localhost:8090", Instant.now()));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "starting",
                "Up 20 seconds (health: starting)",
                "0.0.0.0:8090->80/tcp"));

        AppHealthSnapshot snapshot = service.healthSnapshot("vaultwarden");

        assertThat(snapshot.status()).isEqualTo("Starting");
        assertThat(snapshot.startupGrace()).isTrue();
        assertThat(repository.healthFor("vaultwarden").orElseThrow().status()).isEqualTo("Starting");
    }

    @Test
    void plannedDrivePauseDoesNotRecordAHealthFailure() {
        var ready = service.getApp("vaultwarden");
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden", "vaultwarden", "exited", "", "Exited", ""));
        var during = recoveryOperations.runExclusive(RecoveryOperationCoordinator.Operation.APP_DRIVE,
                () -> service.getApp("vaultwarden"));
        assertThat(during.healthSnapshot().status()).isEqualTo("Paused");
        assertThat(during.recentEvents()).hasSameSizeAs(ready.recentEvents());
        assertThat(repository.healthFor("vaultwarden").orElseThrow().status()).isEqualTo("Ready");
        assertThat(service.getApp("vaultwarden").healthSnapshot().status()).isEqualTo("Paused");
        assertThat(repository.healthFor("vaultwarden").orElseThrow().status()).isEqualTo("Paused");
    }

    @Test
    void healthSnapshotMarksStoppedContainersAsPaused() {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "exited",
                "",
                "Exited 1 minute ago",
                "0.0.0.0:8090->80/tcp"));

        AppHealthSnapshot snapshot = service.healthSnapshot("vaultwarden");

        assertThat(snapshot.status()).isEqualTo("Paused");
        assertThat(snapshot.message()).isEqualTo("Paused");
        assertThat(snapshot.dockerStatus()).isEqualTo("Stopped");
    }

    @Test
    void runtimeViewExposesPausedAndUnreachableApplicationStates() {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "exited",
                "",
                "Exited 1 minute ago",
                "0.0.0.0:8090->80/tcp"));

        AppRuntimeView paused = service.getApp("vaultwarden");

        assertThat(paused.state()).isEqualTo(ApplicationRuntimeState.STOPPED);

        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));

        AppRuntimeView unreachable = service.getApp("vaultwarden");

        assertThat(unreachable.state()).isEqualTo(ApplicationRuntimeState.DEGRADED);
    }

    @Test
    void runningContainerWithAnUnresponsiveLocalAppLinkIsUnavailable() {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "healthy",
                "Up 1 minute (healthy)",
                "0.0.0.0:1->80/tcp"));

        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.state()).isEqualTo(ApplicationRuntimeState.DEGRADED);
        assertThat(app.healthSnapshot().detail()).contains("local app link did not answer");
    }

    @Test
    void runtimeViewRejectsStaleComposeProjectFromRuntimeMetadata() throws Exception {
        Path metadataFile = runtimeRoot.resolve("apps/vaultwarden/autark-os-app.json");
        Files.writeString(metadataFile, """
                {
                  "appInstanceId" : "appinst_vaultwarden_runtime",
                  "catalogAppId" : "vaultwarden",
                  "instanceId" : "pos_test",
                  "composeProject" : "autarkos_dev_postest_vaultwarden",
                  "manifestVersion" : "latest",
                  "createdAt" : "2026-06-11T00:00:00Z"
                }
                """);
        assertThatThrownBy(() -> service.getApp("vaultwarden"))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("runtime metadata does not match");
        assertThat(repository.findAppById("vaultwarden")).hasValueSatisfying(saved ->
                assertThat(saved.composeProject()).isEqualTo("autark-os-vaultwarden"));
        assertThat(repository.ownershipFor("vaultwarden")).hasValueSatisfying(ownership ->
                assertThat(ownership.appInstanceId()).isEqualTo("appinst_vaultwarden"));
    }

    private void assertOwnershipRetained(RuntimeModels.InstalledAppOwnershipMetadata before) {
        var after = repository.ownershipFor(before.appId()).orElseThrow();
        // Re-saving a running app refreshes its timestamp but must preserve its identity.
        assertThat(after.updatedAt()).isAfterOrEqualTo(before.updatedAt());
        assertThat(after).usingRecursiveComparison().ignoringFields("updatedAt").isEqualTo(before);
    }

    @Test
    void failedRestartLeavesDataAndOwnershipForExplicitRetry() throws Exception {
        var root = runtimeLayout.appRoot("vaultwarden");
        var data = Files.writeString(root.resolve("sample"), "unchanged");
        var owner = repository.ownershipFor("vaultwarden");
        composeExecutor.failRestart = true;
        assertThatThrownBy(() -> service.restart("vaultwarden")).hasMessageContaining("Could not restart");
        assertThat(repository.eventsFor("vaultwarden", 5)).extracting(event -> event.type())
                .contains("restart_failed").doesNotContain("restart");
        assertThat(composeExecutor.containers.getFirst().state()).isEqualTo("running");
        assertThat(data).hasContent("unchanged");
        assertThat(repository.ownershipFor("vaultwarden")).isEqualTo(owner);
        composeExecutor.failRestart = false;
        assertThat(service.restart("vaultwarden").app().state()).isEqualTo(ApplicationRuntimeState.READY);
        assertOwnershipRetained(owner.orElseThrow());
        assertThat(data).hasContent("unchanged");
    }

    @Test
    void restartRecordsLifecycleEvent() {
        AppActionResult result = service.restart("vaultwarden");

        assertThat(result.ok()).isTrue();
        assertThat(result.severity()).isEqualTo("success");
        assertThat(result.title()).isEqualTo("App restarted");
        assertThat(result.nextAction()).isEqualTo("refresh_apps");
        assertThat(result.status()).isEqualTo("completed");
        assertThat(result.app().state()).isEqualTo(ApplicationRuntimeState.READY);
        assertThat(repository.eventsFor("vaultwarden", 5))
                .extracting(event -> event.type())
                .contains("restart");
    }

    @Test
    void repairStartsPausedApp() {
        composeExecutor.transitionToStarting = true;
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "exited",
                "",
                "Exited 1 minute ago",
                "0.0.0.0:8090->80/tcp"));

        AppActionResult result = service.repair("vaultwarden");

        assertThat(result.action()).isEqualTo("repair");
        assertThat(result.message()).contains("Vaultwarden");
        assertThat(composeExecutor.upCalled).isTrue();
        assertThat(repository.eventsFor("vaultwarden", 10))
                .extracting(event -> event.type())
                .contains("repair_started", "repair_completed");
    }

    @Test
    void repairRestartsUnhealthyApp() {
        composeExecutor.transitionToStarting = true;
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));

        AppActionResult result = service.repair("vaultwarden");

        assertThat(result.action()).isEqualTo("repair");
        assertThat(composeExecutor.restartCalled).isTrue();
        assertThat(repository.eventsFor("vaultwarden", 10))
                .extracting(event -> event.type())
                .contains("repair_step_completed", "repair_completed");
    }

    @Test
    void guardianRepairsUnhealthyAppAndRecordsSteps() {
        repository.save(new InstalledApp("vaultwarden", "Vaultwarden", "Installed", runtimeRoot.resolve("apps/vaultwarden").toString(), "autark-os-vaultwarden", "http://localhost:8090", Instant.now()));
        composeExecutor.transitionToStarting = true;
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));
        AppGuardianService guardian = guardian();

        guardian.inspectAndRepair();

        assertThat(composeExecutor.restartCalled).isTrue();
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().lastRepairStatus()).isEqualTo("guardian_repair_completed");
        assertThat(repository.eventsFor("vaultwarden", 10))
                .extracting(event -> event.type())
                .contains("guardian_issue_detected", "guardian_repair_started", "guardian_repair_step_completed", "guardian_repair_completed");
    }

    @Test
    void guardianSkipsAppsWhenAutoRepairIsDisabled() {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                false,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults(),
                "local",
                "optional",
                8090,
                "http",
                null,
                null,
                null,
                null,
                false));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));
        AppGuardianService guardian = guardian();

        guardian.inspectAndRepair();

        assertThat(composeExecutor.restartCalled).isFalse();
    }

    @Test
    void guardianPersistsBackoffWhenOwnershipBlocksAutomaticRepair() {
        repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                "vaultwarden",
                "",
                "vaultwarden",
                "",
                runtimeRoot.resolve("apps/vaultwarden").toString(),
                "legacy_unscoped",
                "legacy_unscoped",
                Instant.parse("2026-06-11T00:00:00Z"),
                Instant.parse("2026-06-11T00:00:00Z")));
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                false,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults(),
                "local",
                "optional",
                8090,
                "http",
                null,
                null,
                null,
                null,
                true));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));
        AppGuardianService guardian = guardianWithoutManagedApps();

        guardian.inspectAndRepair();

        assertThat(composeExecutor.restartCalled).isFalse();
    }

    @Test
    void reliabilitySummaryHighlightsIssuesAndRepairActivity() {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));
        service.healthSnapshot("vaultwarden");
        repository.recordEvent("vaultwarden", "guardian_repair_failed", "Docker did not restart the app.");

        ReliabilityModels.AppReliabilitySummary summary = service.reliabilitySummary();

        assertThat(summary.posture()).isEqualTo("warning");
        assertThat(summary.needsAttentionApps()).isEqualTo(1);
        assertThat(summary.issues())
                .extracting(issue -> issue.appId())
                .contains("vaultwarden");
        assertThat(summary.recentFailedRepairs()).isGreaterThanOrEqualTo(1);
        assertThat(summary.recentActivity())
                .extracting(activity -> activity.type())
                .contains("guardian_repair_failed");
    }

    @Test
    void reliabilityAggregatorReportsAHealthyEmptyManagedAppSet() {
        ReliabilityModels.AppReliabilitySummary summary = new AppReliabilityService(repository, new DevTailscaleService()).summarize(List.of());

        assertThat(summary.posture()).isEqualTo("healthy");
        assertThat(summary.totalApps()).isZero();
        assertThat(summary.issues()).isEmpty();
        assertThat(summary.recentActivity()).isEmpty();
    }

    @Test
    void runtimeViewExposesCanonicalRemediationState() {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                false,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults(),
                "local",
                "optional",
                8090,
                "http",
                null,
                null,
                Instant.parse("2026-06-20T12:05:00Z"),
                "guardian_repair_running",
                true));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));

        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.remediation().state()).isEqualTo("auto_repairing");
        assertThat(app.remediation().label()).isEqualTo("Autark-OS is repairing");
        assertThat(app.remediation().nextActionLabel()).isEqualTo("Wait for repair");
    }

    @Test
    void runtimeViewDoesNotRecommendRestoreForIncompatibleBackupContract() {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                false,
                java.util.Map.of(),
                new InstallModels.BackupPolicy(true, "daily", 7),
                "local",
                "optional",
                8090,
                "http",
                null,
                null,
                Instant.parse("2026-06-20T12:05:00Z"),
                "guardian_repair_failed",
                true));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "unhealthy",
                "Up 1 minute (unhealthy)",
                "0.0.0.0:8090->80/tcp"));

        AppRuntimeView withoutRestorePoint = service.getApp("vaultwarden");

        assertThat(withoutRestorePoint.remediation().state()).isEqualTo("repair_failed");
        assertThat(withoutRestorePoint.remediation().summary()).doesNotContain("restore point");

        var incompatible = RestorePoints.create("vaultwarden", "Vaultwarden", "app", "manual", "vaultwarden",
                "/backups/vaultwarden.zip", "completed", 128, "Backup completed.", "a".repeat(64), "sqlite_aware", 1);
        incompatible.updateVerification("verified", "Checksum matched.", "high", "2026-06-20T12:00:00Z");
        backupRepository.save(incompatible);

        AppRuntimeView withRestorePoint = service.getApp("vaultwarden");

        assertThat(withRestorePoint.remediation().state()).isEqualTo("repair_failed");
        assertThat(withRestorePoint.remediation().nextActionLabel()).isEqualTo("Review repair");
    }

    @Test
    void runningContainerIsReadyEvenWhenRawStatusMentionsCreatedTime() {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "healthy",
                "Up 3 minutes (healthy), Created 4 minutes ago",
                "0.0.0.0:8090->80/tcp"));

        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.state()).isEqualTo(ApplicationRuntimeState.READY);
        assertThat(app.healthSnapshot().status()).isEqualTo("Ready");
    }

    @Test
    void refreshCorrectsStaleAccessUrlFromPublishedDockerPort() {
        repository.save(new InstalledApp("vaultwarden", "Vaultwarden", "Installed", runtimeRoot.resolve("apps/vaultwarden").toString(), "autark-os-vaultwarden", "https://vault.home", Instant.parse("2026-06-11T00:00:00Z")));

        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.accessUrl()).isEqualTo("http://" + com.autarkos.network.HostAddress.lanAddress() + ":8090");
        assertThat(repository.findAppById("vaultwarden").orElseThrow().accessUrl()).isEqualTo("http://" + com.autarkos.network.HostAddress.lanAddress() + ":8090");
    }

    @Test
    void refreshCorrectsStaleAccessUrlFromDockerJsonEscapedPorts() {
        repository.save(new InstalledApp("vaultwarden", "Vaultwarden", "Installed", runtimeRoot.resolve("apps/vaultwarden").toString(), "autark-os-vaultwarden", "https://vault.home", Instant.parse("2026-06-11T00:00:00Z")));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "healthy",
                "Up 3 minutes (healthy)",
                "0.0.0.0:8090-\\u003e80/tcp"));

        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.accessUrl()).isEqualTo("http://" + com.autarkos.network.HostAddress.lanAddress() + ":8090");
    }

    @Test
    void refreshUsesManifestWebPortForMultiPortApps() throws Exception {
        Path appRoot = runtimeRoot.resolve("apps/gitea");
        Files.createDirectories(appRoot);
        Files.writeString(appRoot.resolve("compose.yaml"), "services: {}\n");
        repository.save(new InstalledApp(
                "gitea",
                "Gitea",
                "Installed",
                appRoot.toString(),
                "autark-os-gitea",
                "http://localhost:2222",
                Instant.parse("2026-06-11T00:00:00Z")));
        registerManagedRuntime("gitea");
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-gitea",
                "gitea",
                "running",
                "",
                "Up 2 minutes",
                "0.0.0.0:2222->22/tcp, 0.0.0.0:3002->3000/tcp"));

        AppRuntimeView app = service.getApp("gitea");

        assertThat(app.accessUrl()).isEqualTo("http://" + com.autarkos.network.HostAddress.lanAddress() + ":3002");
        assertThat(repository.findAppById("gitea").orElseThrow().accessUrl()).isEqualTo("http://" + com.autarkos.network.HostAddress.lanAddress() + ":3002");
    }

    @Test
    void devModeTreatsMockPrivateLinksAsReachable() throws Exception {
        Path appRoot = runtimeRoot.resolve("apps/private-worker");
        Files.createDirectories(appRoot);
        Files.writeString(appRoot.resolve("compose.yaml"), "services: {}\n");
        repository.save(new InstalledApp(
                "private-worker",
                "Private Worker",
                "Installed",
                appRoot.toString(),
                "autark-os-private-worker",
                null,
                Instant.parse("2026-06-11T00:00:00Z")));
        registerManagedRuntime("private-worker");
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-private-worker",
                "private-worker",
                "running",
                "",
                "Up 2 minutes",
                ""));
        AppLifecycleService devService = new AppLifecycleService(
                repository,
                composeExecutor,
                lifecycleCatalog,
                runtimeLayout,
                new PostInstallGuideBuilder(),
                new com.autarkos.network.tailscale.DevTailscaleService(),
                mock(com.autarkos.activity.ActivityLogService.class),
                backupRepository,
                new com.autarkos.marketplace.install.AppTelemetryService(composeExecutor),
                backupDestinationService,
                new RecoveryOperationCoordinator(),
                new AutarkOsFileOpsService(runtimeLayout, new LocalAutarkOsFileOperations()),
                managedApps(),
                new AppAccessChecker(),
                dockerInventory(), new com.autarkos.jobs.AutarkOsJobService(com.autarkos.testsupport.JpaTestRepositories.jobRepository(runtimeLayout), Runnable::run, false));
        repository.saveSettings("private-worker", new InstallModels.InstallSettings(
                null,
                "https://autark-os-dev.tailnet.local:12890",
                true,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults(),
                "private",
                "optional",
                8090,
                "http",
                null,
                null,
                null,
                null,
                true));

        AppHealthSnapshot snapshot = devService.healthSnapshot("private-worker");

        assertThat(snapshot.status()).isEqualTo("Ready");
        assertThat(snapshot.privateAccessStatus()).isEqualTo("verified");
    }

    @Test
    void refreshExposesDesiredAndObservedAccessState() {
        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.desiredAccess().mode()).isEqualTo("network");
        assertThat(app.desiredAccess().label()).isEqualTo("Your home network");
        assertThat(app.desiredAccess().expectedLocalPort()).isEqualTo(8090);
        assertThat(app.desiredAccess().expectedProtocol()).isEqualTo("http");
        assertThat(app.observedAccess().localUrl()).isEqualTo("http://" + com.autarkos.network.HostAddress.lanAddress() + ":8090");
        assertThat(app.observedAccess().localPort()).isEqualTo(8090);
        assertThat(app.observedAccess().privateLinkStatus()).isEqualTo("not_enabled");
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().expectedLocalPort()).isEqualTo(8090);
    }

    @Test
    void refreshDoesNotUsePrivateLinkWhenItConflictsWithTheLocalHttpPort() {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                "https://autark-os.example.ts.net:8090",
                true,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults()));

        AppRuntimeView app = service.getApp("vaultwarden");

        assertThat(app.accessRoute().privateLinkStatus()).isEqualTo("port_conflict");
        assertThat(app.accessRoute().primaryOpenUrl()).isEqualTo("http://" + com.autarkos.network.HostAddress.lanAddress() + ":8090");
        assertThat(app.accessRoute().privateUrl()).isNull();
    }

    @Test
    void repairRecreatesPrivateAccessWhenStoredPrivateLinkConflictsWithLocalHttpPort() {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                "https://autark-os.example.ts.net:8090",
                true,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults(),
                "private",
                "optional",
                8090,
                "http",
                null,
                null,
                null,
                null,
                true));
        AppLifecycleService devService = new AppLifecycleService(
                repository,
                composeExecutor,
                lifecycleCatalog,
                runtimeLayout,
                new PostInstallGuideBuilder(),
                tailscaleService,
                mock(com.autarkos.activity.ActivityLogService.class),
                backupRepository,
                new com.autarkos.marketplace.install.AppTelemetryService(composeExecutor),
                backupDestinationService,
                new RecoveryOperationCoordinator(),
                new AutarkOsFileOpsService(runtimeLayout, new LocalAutarkOsFileOperations()),
                managedApps(),
                new AppAccessChecker(),
                dockerInventory(), new com.autarkos.jobs.AutarkOsJobService(com.autarkos.testsupport.JpaTestRepositories.jobRepository(runtimeLayout), Runnable::run, false));

        AppActionResult result = devService.repair("vaultwarden");

        assertThat(result.status()).isEqualTo("completed");
        assertThat(tailscaleService.lastLocalPort).isEqualTo(8090);
        assertThat(tailscaleService.lastHttpsPort).isNotEqualTo(8090);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().privateAccessUrl())
                .isEqualTo("https://autark-os.example.ts.net:" + tailscaleService.lastHttpsPort);
    }

    @Test
    void listAppsDoesNotAdoptRediscoveredManagedContainersFromDockerLabels() throws Exception {
        repository.deleteApp("vaultwarden");
        Files.createDirectories(runtimeRoot.resolve("apps/vaultwarden"));
        Files.writeString(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"), "services: {}\n");
        AppLifecycleService rediscoveryService = new AppLifecycleService(
                repository,
                composeExecutor,
                lifecycleCatalog,
                runtimeLayout,
                new PostInstallGuideBuilder(),
                new FakeTailscaleService(),
                mock(com.autarkos.activity.ActivityLogService.class),
                backupRepository,
                new com.autarkos.marketplace.install.AppTelemetryService(composeExecutor),
                backupDestinationService,
                new RecoveryOperationCoordinator(),
                new AutarkOsFileOpsService(runtimeLayout, new LocalAutarkOsFileOperations()),
                managedApps(),
                new AppAccessChecker(),
                dockerInventory(), new com.autarkos.jobs.AutarkOsJobService(com.autarkos.testsupport.JpaTestRepositories.jobRepository(runtimeLayout), Runnable::run, false));

        List<AppRuntimeView> apps = rediscoveryService.listApps();

        assertThat(apps)
                .extracting(AppRuntimeView::appId)
                .doesNotContain("vaultwarden");
        assertThat(repository.findAppById("vaultwarden")).isEmpty();
    }

    @Test
    void uninstallPlanKeepsDataByDefault() {
        InstallModels.UninstallPlan plan = service.uninstallPlan("vaultwarden");

        assertThat(plan.willStop()).contains("Remove the Compose project");
        assertThat(plan.willKeep()).anySatisfy(item -> assertThat(item).contains("apps/vaultwarden"));
        assertThat(plan.safetyCheckpointPlanned()).isTrue();
        assertThat(plan.safetyCheckpointMessage()).contains("safety checkpoint");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @org.junit.jupiter.params.provider.ValueSource(strings = "not_installed")
    void uninstallKeepsDataWhenPrivateAccessWasRequestedButNeverConfigured(String failure) {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings("http://localhost:8090",
                null, true, Map.of(), InstallModels.BackupPolicy.defaults()));
        tailscaleService.inspectionFailure = failure;

        var result = service.uninstall("vaultwarden");

        assertThat(result.status()).isEqualTo("removed");
        assertThat(result.logs()).anyMatch(line -> line.contains("Created and verified safety checkpoint"));
        assertThat(composeExecutor.downCalled).isTrue();
        assertThat(tailscaleService.disableCalled).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "not_installed,https://autark-os.example.ts.net:12890", "unavailable,", "parse_failed,"
    })
    void uninstallBlocksUnverifiedPrivateLinks(String failure, String savedUrl) {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings("http://localhost:8090",
                savedUrl, true, Map.of(), InstallModels.BackupPolicy.defaults()));
        tailscaleService.inspectionFailure = failure;

        assertThatThrownBy(() -> service.uninstall("vaultwarden")).hasMessageContaining("ownership");
        assertThat(composeExecutor.downCalled).isFalse();
        assertThat(tailscaleService.disableCalled).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {8090, 8091})
    void uninstallOnlyDisablesTheSavedPrivateLinkForTheExpectedAppPort(int targetPort) {
        tailscaleService.lastLocalPort = targetPort;
        tailscaleService.lastHttpsPort = 12890;
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090", "https://autark-os.example.ts.net:12890", true,
                Map.of(), InstallModels.BackupPolicy.defaults()));

        if (targetPort == 8090) {
            assertThat(service.uninstall("vaultwarden").status()).isEqualTo("removed");
        } else {
            assertThatThrownBy(() -> service.uninstall("vaultwarden")).hasMessageContaining("ownership");
        }
        assertThat(tailscaleService.disableCalled).isEqualTo(targetPort == 8090);
        assertThat(composeExecutor.downCalled).isEqualTo(targetPort == 8090);
    }

    @Test
    void uninstallCreatesSafetyCheckpointBeforeRemovingContainers() {
        AppActionResult result = service.uninstall("vaultwarden");

        assertThat(result.status()).isEqualTo("removed");
        assertThat(result.logs()).anySatisfy(log -> assertThat(log).contains("Created and verified safety checkpoint"));
        List<RestorePoint> restorePoints = backupRepository.forApp("vaultwarden", 5).stream()
                .map(RestorePoints::toDomain)
                .toList();
        assertThat(restorePoints)
                .anySatisfy(point -> {
                    assertThat(point.source()).isEqualTo("pre_uninstall");
                    assertThat(point.status()).isEqualTo("completed");
                    assertThat(point.path()).contains("pre-uninstall");
                    assertThat(point.integrityBaselineSha256()).matches("[a-f0-9]{64}");
                    assertThat(point.backupContractStrategy()).isEqualTo("cold_file");
                    assertThat(point.verificationStatus()).isEqualTo("verified");
                });
        assertThat(repository.eventsFor("vaultwarden", 10))
                .extracting(event -> event.type())
                .contains("safety_checkpoint_created");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void uninstallDoesNotRemoveContainersWhenItsPlannedSafetyCheckpointCannotBeCreated(boolean corruptArchive) throws Exception {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings("http://localhost:8090", null, false,
                java.util.Map.of(), new InstallModels.BackupPolicy(false, "daily", 7)));
        Path marker = runtimeLayout.appRoot("vaultwarden").resolve("data/known-records.txt");
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, "preserve records");
        AutarkOsFileOpsService fileOpsService = mock(AutarkOsFileOpsService.class);
        when(fileOpsService.createManagedArchive(eq("vaultwarden"), any(java.util.Map.class), any(Path.class), any(Path.class)))
                .thenAnswer(invocation -> {
                    assertThat(composeExecutor.containers).allMatch(container -> "exited".equals(container.state()));
                    if (!corruptArchive) throw new java.io.IOException("Autark-OS cannot read app-data.sqlite");
                    Path archive = invocation.getArgument(2);
                    Files.writeString(archive, "invalid zip archive");
                    return Files.size(archive);
                });
        AppLifecycleService checkpointFailureService = new AppLifecycleService(
                repository,
                composeExecutor,
                lifecycleCatalog,
                runtimeLayout,
                new PostInstallGuideBuilder(),
                tailscaleService,
                mock(com.autarkos.activity.ActivityLogService.class),
                backupRepository,
                new com.autarkos.marketplace.install.AppTelemetryService(composeExecutor),
                backupDestinationService,
                recoveryOperations,
                fileOpsService,
                managedApps(),
                new AppAccessChecker(),
                dockerInventory(), new com.autarkos.jobs.AutarkOsJobService(com.autarkos.testsupport.JpaTestRepositories.jobRepository(runtimeLayout), Runnable::run, false));

        assertThatThrownBy(() -> checkpointFailureService.uninstall("vaultwarden"))
                .hasMessageContaining("could not create a safety checkpoint")
                .hasMessageContaining(corruptArchive ? "could not verify" : "cannot read app-data.sqlite");
        assertThat(marker).hasContent("preserve records");
        assertThat(composeExecutor.containers).allMatch(container -> "running".equals(container.state()));

        assertThat(composeExecutor.downCalled).isFalse();
        assertThat(repository.findAppById("vaultwarden")).isPresent();
        assertThat(repository.eventsFor("vaultwarden", 10))
                .extracting(event -> event.type())
                .contains("safety_checkpoint_failed");
    }

    @Test
    void failedRegistrationRemovalCannotPublishAnUninstallSuccess() throws Exception {
        var root = runtimeLayout.appRoot("vaultwarden");
        var data = Files.writeString(root.resolve("sample"), "kept");
        var owner = repository.ownershipFor("vaultwarden").orElseThrow();
        try (var db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + runtimeLayout.databasePath());
                var statement = db.createStatement()) {
            statement.execute("create trigger reject_remove before delete on installed_apps begin select raise(abort, 'injected removal failure'); end");
            assertThatThrownBy(() -> service.uninstall("vaultwarden")).isInstanceOf(InstallationException.class);
            assertThat(composeExecutor.downCalled).isTrue();
            assertOwnershipRetained(owner);
            assertThat(composeExecutor.containers.getFirst().state()).isEqualTo("running");
            assertThat(data).hasContent("kept");
            assertThat(repository.eventsFor("vaultwarden", 10)).extracting(event -> event.type())
                    .contains("safety_checkpoint_created").doesNotContain("uninstalled");
            statement.execute("drop trigger reject_remove");
        }
        assertThat(service.uninstall("vaultwarden").status()).isEqualTo("removed");
        assertThat(repository.ownershipFor("vaultwarden")).isEmpty();
        assertThat(repository.eventsFor("vaultwarden", 10)).extracting(event -> event.type())
                .containsOnlyOnce("uninstalled");
        assertThat(data).hasContent("kept");
    }

    @Test
    void failedUninstallLeavesAppRecordVisible() {
        composeExecutor.failDown = true;

        assertThatThrownBy(() -> service.uninstall("vaultwarden"))
                .hasMessageContaining("Could not uninstall Vaultwarden");

        assertThat(repository.findAppById("vaultwarden")).isPresent();
        assertThat(repository.eventsFor("vaultwarden", 10))
                .extracting(event -> event.type())
                .contains("uninstall_failed");
    }

    @Test
    void missingComposeBlocksUninstallBeforeContainerOrRegistrationChanges() throws Exception {
        Files.delete(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"));

        assertThatThrownBy(() -> service.uninstallPlan("vaultwarden"))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("original Compose configuration is missing");
        assertThatThrownBy(() -> service.uninstall("vaultwarden"))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("original Compose configuration is missing");
        assertThat(repository.findAppById("vaultwarden")).isPresent();
    }

    @Test
    void missingComposeBlocksStartWithARecoveryActionInsteadOfRawDockerFailure() throws Exception {
        Files.delete(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"));

        assertThatThrownBy(() -> service.getApp("vaultwarden"))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("original Compose configuration is missing");
        assertThatThrownBy(() -> service.start("vaultwarden"))
                .hasMessageContaining("original Compose configuration is missing");
        assertThat(composeExecutor.upCalled).isFalse();
    }

    @Test
    void missingComposeCannotUseContainerLabelsAsMutationAuthority() throws Exception {
        Files.delete(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"));

        assertThatThrownBy(() -> service.stop("vaultwarden"))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("original Compose configuration is missing");

    }

    @Test
    void updateSettingsPersistsValidatedUserPreferences() {
        AppRuntimeView app = applySettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                true,
                java.util.Map.of(),
                new InstallModels.BackupPolicy(true, "daily", 14)));

        assertThat(app.settings().tailscaleEnabled()).isTrue();
        assertThat(app.settings().backup().frequency()).isEqualTo("daily");
        assertThat(repository.eventsFor("vaultwarden", 5))
                .extracting(event -> event.type())
                .contains("settings_updated", "settings_apply_completed");
    }

    @Test
    void privateHttpsCatalogHintNormalizesToRecommendedPrivateAccess() throws Exception {
        Path appRoot = runtimeRoot.resolve("apps/obsidian-livesync");
        Files.createDirectories(appRoot);
        Files.writeString(appRoot.resolve("compose.yaml"), "services: {}\n");
        repository.save(new InstalledApp(
                "obsidian-livesync",
                "Obsidian LiveSync",
                "Installed",
                appRoot.toString(),
                "autark-os-obsidian-livesync",
                "http://localhost:5984",
                Instant.parse("2026-06-11T00:00:00Z")));
        repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                "obsidian-livesync",
                "appinst_obsidian_livesync",
                "obsidian-livesync",
                "pos_test",
                appRoot.toString(),
                "ready",
                "owned",
                Instant.parse("2026-06-11T00:00:00Z"),
                Instant.parse("2026-06-11T00:00:00Z")));
        ManagedAppTestContract.writeAll(repository, runtimeLayout, identity);

        AppRuntimeView app = applySettings("obsidian-livesync", new InstallModels.InstallSettings(
                "http://localhost:5984",
                null,
                false,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults()));

        assertThat(app.settings().tailscaleEnabled()).isFalse();
        assertThat(app.settings().privateAccessRequirement()).isEqualTo("recommended");
        assertThat(app.desiredAccess().privateAccessRequirement()).isEqualTo("recommended");
    }

    @Test
    void settingsPlanBlocksStorageFolderChangesUntilMigrationExists() {
        InstallModels.AppSettingsChangePlan plan = service.settingsChangePlan("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                false,
                java.util.Map.of("data", "vault-data"),
                InstallModels.BackupPolicy.defaults()));

        assertThat(plan.saveAllowed()).isFalse();
        assertThat(plan.dataMigrationRequired()).isTrue();
        assertThat(plan.blockedReasons()).anyMatch(reason -> reason.contains("guarded data migration"));
        assertThatThrownBy(() -> applySettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                false,
                java.util.Map.of("data", "vault-data"),
                InstallModels.BackupPolicy.defaults())))
                .hasMessageContaining("guarded data migration");
    }

    @Test
    void occupiedPortIsRejectedBeforeRemovingPrivateAccessOrEditingCompose() throws Exception {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090", "https://autark-os.example.ts.net:12890", true,
                java.util.Map.of(), InstallModels.BackupPolicy.defaults()));
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        String original = Files.readString(compose);
        try (var occupied = new java.net.ServerSocket(0)) {
            var requested = InstallModels.InstallSettings.defaults("http://localhost:" + occupied.getLocalPort());
            assertThat(service.settingsChangePlan("vaultwarden", requested).saveAllowed()).isFalse();
            assertThatThrownBy(() -> applySettings("vaultwarden", requested))
                    .isInstanceOf(InstallationException.class);
        }
        assertThat(tailscaleService.disableCalled).isFalse();
        assertThat(composeExecutor.upCalled).isFalse();
        assertThat(Files.readString(compose)).isEqualTo(original);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().tailscaleEnabled()).isTrue();
    }

    @Test
    void uncertainRuntimeBlocksPortChangesWithoutEditingCompose() throws Exception {
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        String original = Files.readString(compose);
        var requested = InstallModels.InstallSettings.defaults("http://localhost:19090");
        composeExecutor.observationFails = true;
        assertThat(service.settingsChangePlan("vaultwarden", requested).saveAllowed()).isFalse();
        assertThatThrownBy(() -> applySettings("vaultwarden", requested))
                .hasMessageContaining("Docker is unavailable");
        composeExecutor.observationFails = false;
        composeExecutor.containers = List.of();
        assertThat(service.settingsChangePlan("vaultwarden", requested).saveAllowed()).isFalse();
        assertThatThrownBy(() -> applySettings("vaultwarden", requested))
                .hasMessageContaining("cannot confirm");
        composeExecutor.containers = List.of(
                new RuntimeModels.DockerContainerStatus("web", "web", "running", "", "Up", ""),
                new RuntimeModels.DockerContainerStatus("db", "db", "exited", "", "Exited", ""));
        assertThat(service.settingsChangePlan("vaultwarden", requested).saveAllowed()).isFalse();
        assertThatThrownBy(() -> applySettings("vaultwarden", requested))
                .hasMessageContaining("partly running");
        assertThat(composeExecutor.upCalled).isFalse();
        assertThat(Files.readString(compose)).isEqualTo(original);
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "AUTARK_SETTINGS_DOCKER_REHEARSAL", matches = "1")
    void realDockerSettingsRollbackPreservesDataAndOldAccess() throws Exception {
        String project = "autark-val03-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        Path data = runtimeRoot.resolve("rehearsal-data");
        Files.createDirectories(data);
        Files.writeString(data.resolve("index.html"), "preserved-settings-data");
        int oldPort;
        int newPort;
        try (var first = new java.net.ServerSocket(0); var second = new java.net.ServerSocket(0)) {
            oldPort = first.getLocalPort();
            newPort = second.getLocalPort();
        }
        String original = "services:\n  vaultwarden:\n    image: freshrss/freshrss:1.29.1\n"
                + "    entrypoint: [php, -S, '0.0.0.0:80', -t, /data]\n"
                + "    ports:\n      - '127.0.0.1:" + oldPort + ":80'\n"
                + "    volumes:\n      - '" + data + ":/data:ro'\n";
        Files.writeString(compose, original);
        InstalledApp app = repository.findAppById("vaultwarden").orElseThrow();
        repository.save(new InstalledApp(app.appId(), app.appName(), app.status(), app.runtimePath(), project,
                "http://localhost:" + oldPort, app.installedAt()));
        var real = new com.autarkos.marketplace.install.ProcessDockerComposeExecutor(new com.autarkos.system.SystemCommandRunner());
        composeExecutor.realObservation = real;
        updateRehearsalProject(app, project);
        try {
            var initial = real.up(compose, project);
            assertThat(initial.successful()).withFailMessage(String.join("\n", initial.output())).isTrue();
            var client = java.net.http.HttpClient.newHttpClient();
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + oldPort))
                    .timeout(java.time.Duration.ofSeconds(5)).build();
            assertThat(awaitHttpBody(client, request)).contains("preserved-settings-data");
            composeExecutor.upBehavior = (path, call) -> {
                var result = real.up(path, project);
                assertThat(result.successful()).isTrue();
                return call == 1 ? new RuntimeModels.DockerComposeResult(1, List.of("injected failure after real Compose apply")) : result;
            };
            assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:" + newPort)))
                    .hasMessageContaining("previous containers are running again");
            assertThat(composeExecutor.upCalls).isEqualTo(2);
            assertThat(compose).hasContent(original);
            assertThat(awaitHttpBody(client, request)).contains("preserved-settings-data");
            assertThat(data.resolve("index.html")).hasContent("preserved-settings-data");
            assertThat(repository.settingsRecoveryFor("vaultwarden")).isEmpty();
        } finally {
            assertThat(real.down(compose, project).successful()).isTrue();
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "AUTARK_SETTINGS_DOCKER_REHEARSAL", matches = "1")
    void realDockerReviewedPrivateAndLanBindingsPreserveData() throws Exception {
        String project = "autark-uf07-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        Path data = runtimeRoot.resolve("access-rehearsal-data");
        Files.createDirectories(data);
        Files.writeString(data.resolve("index.html"), "preserved-access-data");
        int port;
        try (var socket = new java.net.ServerSocket(0)) { port = socket.getLocalPort(); }
        Files.writeString(compose, "services:\n  vaultwarden:\n    image: freshrss/freshrss:1.29.1\n"
                + "    entrypoint: [php, -S, '0.0.0.0:80', -t, /data]\n    ports:\n      - '127.0.0.1:" + port + ":80'\n"
                + "    volumes:\n      - '" + data + ":/data:ro'\n");
        InstalledApp app = repository.findAppById("vaultwarden").orElseThrow();
        repository.save(new InstalledApp(app.appId(), app.appName(), app.status(), app.runtimePath(), project,
                "http://localhost:" + port, app.installedAt()));
        var real = new com.autarkos.marketplace.install.ProcessDockerComposeExecutor(new com.autarkos.system.SystemCommandRunner());
        composeExecutor.realObservation = real;
        updateRehearsalProject(app, project);
        composeExecutor.upBehavior = (path, call) -> real.up(path, project);
        var client = java.net.http.HttpClient.newHttpClient();
        try {
            assertThat(real.up(compose, project).successful()).isTrue();
            for (String mode : List.of("local-and-private", "private", "network")) {
                var requested = new InstallModels.InstallSettings("http://localhost:" + port, null, !mode.equals("network"),
                        java.util.Map.of(), InstallModels.BackupPolicy.defaults(), mode, "optional", port, "http", null, null, null, null, true);
                AppRuntimeView result = applySettings("vaultwarden", requested);
                assertThat(result.desiredAccess().mode()).isEqualTo(mode);
                String ports = real.containers(compose, project).getFirst().ports();
                assertThat(ports).contains((mode.equals("private") ? "127.0.0.1:" : "0.0.0.0:") + port + "->80/tcp");
                var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port))
                        .timeout(java.time.Duration.ofSeconds(5)).build();
                assertThat(awaitHttpBody(client, request)).contains("preserved-access-data");
                if (!mode.equals("network")) assertThat(result.observedAccess().privateLinkStatus()).isEqualTo("verified");
                assertThat(data.resolve("index.html")).hasContent("preserved-access-data");
            }
        } finally {
            assertThat(real.down(compose, project).successful()).isTrue();
        }
    }

    private void updateRehearsalProject(InstalledApp app, String project) throws Exception {
        Path metadata = Path.of(app.runtimePath()).resolve(com.autarkos.marketplace.install.AppRuntimeMetadataWriter.METADATA_FILE);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Files.readString(metadata));
        node.put("composeProject", project);
        Files.writeString(metadata, mapper.writeValueAsString(node));
    }

    private String awaitHttpBody(java.net.http.HttpClient client, java.net.http.HttpRequest request) throws Exception {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(8).toNanos();
        java.io.IOException last = null;
        while (System.nanoTime() < deadline) {
            try { return client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString()).body(); }
            catch (java.io.IOException starting) { last = starting; Thread.sleep(100); }
        }
        throw last == null ? new java.io.IOException("Fixture did not become ready") : last;
    }

    @Test
    void settingsApplyRejectsChangedRequestAndChangedComposeAfterReview() throws Exception {
        var requested = InstallModels.InstallSettings.defaults("http://localhost:19090");
        var plan = service.settingsChangePlan("vaultwarden", requested);
        assertThatThrownBy(() -> service.updateSettings("vaultwarden",
                InstallModels.InstallSettings.defaults("http://localhost:19091"), plan.planId()))
                .hasMessageContaining("Review the settings plan again");
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        Files.writeString(compose, Files.readString(compose) + "# changed since review\n");
        assertThatThrownBy(() -> service.updateSettings("vaultwarden", requested, plan.planId()))
                .hasMessageContaining("Review the settings plan again");
        assertThat(composeExecutor.upCalled).isFalse();
    }

    @Test
    void successfulComposeCommandWithoutRequestedBindingRollsBack() {
        composeExecutor.upBehavior = (path, call) -> new RuntimeModels.DockerComposeResult(0, List.of("command succeeded"));
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("previous containers are running again");
        assertThat(composeExecutor.upCalls).isEqualTo(2);
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isEmpty();
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().expectedLocalPort()).isEqualTo(8090);
    }

    @Test
    void signInCreatesOnlyMissingRequestedLinksWithoutRedeployingOrReplacingRoutes() {
        assertThat(service.reconcilePrivateLink("vaultwarden")).isFalse();
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090", null, true, java.util.Map.of(), InstallModels.BackupPolicy.defaults(),
                "local-and-private", "optional", 8090, "http", null, null, null, null, false));
        tailscaleService.connected = false;
        assertThat(service.reconcilePrivateLink("vaultwarden")).isFalse();
        tailscaleService.connected = true;
        assertThat(service.reconcilePrivateLink("vaultwarden")).isTrue();
        var saved = repository.settingsFor("vaultwarden").orElseThrow();
        assertThat(saved.privateAccessUrl()).startsWith("https://autark-os.example.ts.net:");
        assertThat(saved.desiredAccessMode()).isEqualTo("local-and-private");
        assertThat(saved.autoRepairEnabled()).isFalse();
        assertThat(service.getApp("vaultwarden").healthSnapshot().privateAccessStatus()).isEqualTo("verified");
        assertThat(service.reconcilePrivateLink("vaultwarden")).isFalse();
        tailscaleService.lastLocalPort = 8123;
        assertThat(service.reconcilePrivateLink("vaultwarden")).isFalse();
        assertThat(tailscaleService.lastLocalPort).isEqualTo(8123);
        assertThat(tailscaleService.disableCalled).isFalse();
        assertThat(composeExecutor.upCalled).isFalse();
        assertThat(composeExecutor.restartCalled).isFalse();
    }

    @Test
    void repairPreservesLegacyLanAndPrivateScopeWithoutRedeploy() throws Exception {
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090", "https://autark-os.example.ts.net:12890", true,
                java.util.Map.of(), InstallModels.BackupPolicy.defaults(), "private", "optional", 8090, "http",
                null, null, null, null, true));
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        String before = Files.readString(compose);
        assertThat(service.repair("vaultwarden").ok()).isTrue();
        assertThat(composeExecutor.upCalled).isFalse();
        assertThat(compose).hasContent(before);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().desiredAccessMode()).isEqualTo("local-and-private");
        assertThat(service.getApp("vaultwarden").accessUrl()).contains(com.autarkos.network.HostAddress.lanAddress());
    }

    @Test
    void localProtocolChangesAreBlockedWithoutChangingRuntime() {
        var requested = InstallModels.InstallSettings.defaults("https://localhost:8090");
        assertThat(service.settingsChangePlan("vaultwarden", requested).blockedReasons())
                .anyMatch(reason -> reason.contains("protocol"));
        assertThatThrownBy(() -> applySettings("vaultwarden", requested)).hasMessageContaining("protocol");
        assertThat(composeExecutor.upCalled).isFalse();
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isEmpty();
    }

    @Test
    void privateRollbackFailureKeepsCheckpointForNormalRepair() {
        tailscaleService.lastLocalPort = 8090;
        tailscaleService.lastHttpsPort = 12890;
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090", "https://autark-os.example.ts.net:12890", true,
                java.util.Map.of(), InstallModels.BackupPolicy.defaults()));
        composeExecutor.upBehavior = (path, call) -> new RuntimeModels.DockerComposeResult(call == 1 ? 1 : 0, List.of("result"));
        tailscaleService.failServe = true;
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("Use Repair");
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isPresent();
        assertThat(service.settingsChangePlan("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")).saveAllowed()).isFalse();
        tailscaleService.failServe = false;
        assertThat(service.repair("vaultwarden").ok()).isTrue();
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isEmpty();
        assertThat(tailscaleService.lastLocalPort).isEqualTo(8090);
    }

    @Test
    void interruptedSettingsKeepCheckpointAndRecoverOnStartup() throws Exception {
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        String original = Files.readString(compose);
        composeExecutor.upBehavior = (path, call) -> { throw new AssertionError("simulated process exit"); };
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .isInstanceOf(AssertionError.class);
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isPresent();
        assertThat(service.getApp("vaultwarden").state()).isEqualTo(ApplicationRuntimeState.DEGRADED);
        assertThatThrownBy(() -> service.start("vaultwarden")).hasMessageContaining("Use Repair");
        composeExecutor.upBehavior = null;
        service.recoverInterruptedSettings();
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isEmpty();
        assertThat(compose).hasContent(original);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().expectedLocalPort()).isEqualTo(8090);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"running", "exited"})
    void persistenceFailureRollsBackRuntimeAndAtomicallyPreservesPreviousPreferences(String state) throws Exception {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden", "vaultwarden", state, "", state, "0.0.0.0:8090->80/tcp"));
        var originalSettings = InstallModels.InstallSettings.defaults("http://localhost:8090");
        repository.saveSettings("vaultwarden", originalSettings);
        service.getApp("vaultwarden");
        originalSettings = repository.settingsFor("vaultwarden").orElseThrow();
        var originalAppUrl = repository.findAppById("vaultwarden").orElseThrow().accessUrl();
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + runtimeLayout.databasePath());
                var statement = connection.createStatement()) {
            statement.execute("create trigger reject_test_port before update on installed_app_settings when NEW.expected_local_port = 19090 begin select raise(abort, 'injected settings failure'); end");
        }
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("previous container configuration was restored");
        assertThat(composeExecutor.upCalls).isEqualTo("running".equals(state) ? 2 : 0);
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isEmpty();
        assertThat(repository.findAppById("vaultwarden").orElseThrow().accessUrl()).isEqualTo(originalAppUrl);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow()).isEqualTo(originalSettings);
    }

    @Test
    void failedRedeployRestoresPrivateLinkRemovedBySettingsChange() {
        tailscaleService.lastLocalPort = 8090;
        tailscaleService.lastHttpsPort = 12890;
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:8090", "https://autark-os.example.ts.net:12890", true,
                java.util.Map.of(), InstallModels.BackupPolicy.defaults()));
        composeExecutor.upBehavior = (path, call) -> new RuntimeModels.DockerComposeResult(call == 1 ? 1 : 0, List.of("result"));
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("previous containers are running again");
        assertThat(tailscaleService.disableCalled).isTrue();
        assertThat(tailscaleService.lastLocalPort).isEqualTo(8090);
        assertThat(tailscaleService.lastHttpsPort).isEqualTo(12890);
        assertThat(repository.settingsRecoveryFor("vaultwarden")).isEmpty();
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().tailscaleEnabled()).isTrue();
    }

    @Test
    void failedSettingsApplyReappliesOriginalComposeAndVerifiesRunningContainers() throws Exception {
        Path compose = runtimeRoot.resolve("apps/vaultwarden/compose.yaml");
        String original = Files.readString(compose).replace("'8090:80'", "'8090:80'\n      - '18091:81/udp'")
                + "    environment:\n      KEEP_ME: unchanged\n    volumes:\n      - ./data:/data\n";
        Files.writeString(compose, original);
        var previousContainers = composeExecutor.containers;
        composeExecutor.upBehavior = (path, call) -> {
            if (call == 1) {
                composeExecutor.containers = List.of();
                return new RuntimeModels.DockerComposeResult(1, List.of("partial apply failed"));
            }
            assertThat(path).hasContent(original);
            composeExecutor.containers = previousContainers;
            return new RuntimeModels.DockerComposeResult(0, List.of("restored"));
        };

        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("previous containers are running again");
        assertThat(composeExecutor.upCalls).isEqualTo(2);
        assertThat(compose).hasContent(original);
        assertThat(repository.findAppById("vaultwarden").orElseThrow().accessUrl()).isEqualTo("http://localhost:8090");
        assertThat(repository.eventsFor("vaultwarden", 20)).extracting(event -> event.type())
                .contains("settings_rollback_completed").doesNotContain("settings_apply_completed");
    }

    @Test
    void failedSettingsRollbackReportsRecoveryFailureInsteadOfFileRestorationSuccess() {
        composeExecutor.failUpOutput = List.of("Docker unavailable");
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("recovery could not be confirmed").hasMessageContaining("My Apps");
        assertThat(composeExecutor.upCalls).isEqualTo(2);
        assertThat(repository.eventsFor("vaultwarden", 20)).extracting(event -> event.type())
                .contains("settings_rollback_failed").doesNotContain("settings_rollback_completed");
    }

    @Test
    void thrownApplyFailureAlsoRunsRollbackExactlyOnce() {
        composeExecutor.upBehavior = (path, call) -> {
            if (call == 1) throw new IllegalStateException("Docker command interrupted");
            return new RuntimeModels.DockerComposeResult(0, List.of("restored"));
        };
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("previous containers are running again")
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(composeExecutor.upCalls).isEqualTo(2);
    }

    @Test
    void wrongPortsAfterRollbackAreNotConfirmedAsRecovery() {
        composeExecutor.upBehavior = (path, call) -> {
            composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                    "autark-os-vaultwarden", "vaultwarden", "running", "healthy", "Up", "0.0.0.0:19090->80/tcp"));
            return new RuntimeModels.DockerComposeResult(call == 1 ? 1 : 0, List.of("command result"));
        };
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("recovery could not be confirmed");
        assertThat(composeExecutor.upCalls).isEqualTo(2);
    }

    @Test
    void failedComposeRestoreDoesNotStartTheNewDefinitionAgain() {
        composeExecutor.upBehavior = (path, call) -> {
            try {
                Files.delete(path);
                Files.createDirectory(path);
            } catch (java.io.IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
            return new RuntimeModels.DockerComposeResult(1, List.of("partial apply failed"));
        };
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("recovery could not be confirmed");
        assertThat(composeExecutor.upCalls).isEqualTo(1);
    }

    @Test
    void rollbackCommandSuccessWithoutRuntimeEvidenceIsNotRecovery() {
        composeExecutor.upBehavior = (path, call) -> {
            if (call == 2) composeExecutor.observationFails = true;
            return new RuntimeModels.DockerComposeResult(call == 1 ? 1 : 0, List.of("command result"));
        };
        assertThatThrownBy(() -> applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090")))
                .hasMessageContaining("recovery could not be confirmed");
        assertThat(composeExecutor.upCalls).isEqualTo(2);
    }

    @Test
    void portChangeKeepsAPausedAppPaused() throws Exception {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden", "vaultwarden", "exited", "", "Exited", "0.0.0.0:8090->80/tcp"));
        var updated = applySettings("vaultwarden", InstallModels.InstallSettings.defaults("http://localhost:19090"));
        assertThat(composeExecutor.upCalled).isFalse();
        assertThat(updated.state()).isEqualTo(ApplicationRuntimeState.STOPPED);
        assertThat(updated.accessUrl()).isEqualTo("http://localhost:19090");
        assertThat(Files.readString(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"))).contains("19090:80");
    }

    @Test
    void changingLocalPortRendersComposeAndRestartsApp() throws Exception {
        InstallModels.AppSettingsChangePlan plan = service.settingsChangePlan("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:19090",
                null,
                false,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults()));
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "healthy",
                "Up 1 second (healthy)",
                "0.0.0.0:19090->80/tcp"));

        AppRuntimeView app = applySettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:19090",
                null,
                false,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults()));

        assertThat(plan.redeployRequired()).isTrue();
        assertThat(app.accessUrl()).isEqualTo("http://localhost:19090");
        assertThat(composeExecutor.upCalled).isTrue();
        assertThat(Files.readString(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"))).contains("19090:80");
        assertThat(repository.eventsFor("vaultwarden", 10))
                .extracting(event -> event.type())
                .contains("settings_change_planned", "settings_apply_started", "settings_redeploy_completed", "settings_apply_completed");
    }

    @Test
    void changingLocalPortKeepsOwnedAppVisibleInRuntimeList() {
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "healthy",
                "Up 1 second (healthy)",
                "0.0.0.0:19090->80/tcp"));

        applySettings("vaultwarden", new InstallModels.InstallSettings(
                "http://localhost:19090",
                null,
                false,
                java.util.Map.of(),
                InstallModels.BackupPolicy.defaults()));

        assertThat(service.listApps())
                .extracting(AppRuntimeView::appId)
                .contains("vaultwarden");
    }

    @Test
    void reviewedPrivateAccessChangesDashboardBindingAndPersistsVerifiedLink() {
        var result = applySettings("vaultwarden", new InstallModels.InstallSettings("http://localhost:8090", null, true,
                java.util.Map.of(), InstallModels.BackupPolicy.defaults(), "private", "optional", 8090, "http", null, null, null, null, true));
        assertThat(tailscaleService.lastLocalPort).isEqualTo(8090);
        assertThat(tailscaleService.lastHttpsPort).isNotEqualTo(8090);
        assertThat(result.settings().tailscaleEnabled()).isTrue();
        assertThat(result.desiredAccess().mode()).isEqualTo("private");
        assertThat(result.observedAccess().privateLinkStatus()).isEqualTo("verified");
        assertThat(result.accessRoute().localUrl()).startsWith("http://localhost:");
    }

    @Test
    void installedCompanionServicesExposeUsageGuide() throws Exception {
        Path appRoot = runtimeRoot.resolve("apps/obsidian-livesync");
        Files.createDirectories(appRoot);
        Files.writeString(appRoot.resolve("compose.yaml"), "services: {}\n");
        repository.save(new InstalledApp(
                "obsidian-livesync",
                "Obsidian LiveSync",
                "Installed",
                appRoot.toString(),
                "autark-os-obsidian-livesync",
                "http://localhost:5984",
                Instant.parse("2026-06-11T00:00:00Z")));
        registerManagedRuntime("obsidian-livesync");
        composeExecutor.containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-obsidian-livesync",
                "obsidian-livesync",
                "running",
                "",
                "Up 2 minutes",
                "0.0.0.0:5984->5984/tcp"));

        AppRuntimeView app = service.getApp("obsidian-livesync");

        assertThat(app.usageGuide()).isNotNull();
        assertThat(app.usageGuide().kind()).isEqualTo("companion-service");
        assertThat(app.usageGuide().values())
                .anySatisfy(value -> {
                    assertThat(value.label()).isEqualTo("Database");
                    assertThat(value.value()).isEqualTo("obsidian");
                });
    }

    @Test
    void healthProbeDoesNotOverwriteSettingsSavedWhileTheProbeWasRunning() {
        var desired = new InstallModels.InstallSettings("http://localhost:18090", null, false,
                java.util.Map.of("data", "preserved"), new InstallModels.BackupPolicy(false, "weekly", 3),
                "local", "optional", 18090, "http", null, null, null, null, false);
        accessChecker.duringProbe = () -> repository.saveSettings("vaultwarden", desired);

        service.getApp("vaultwarden");

        var saved = repository.settingsFor("vaultwarden").orElseThrow();
        assertThat(saved.accessUrl()).isEqualTo(desired.accessUrl());
        assertThat(saved.expectedLocalPort()).isEqualTo(18090);
        assertThat(saved.backup()).isEqualTo(desired.backup());
        assertThat(saved.storageSubfolders()).isEqualTo(desired.storageSubfolders());
        assertThat(saved.autoRepairEnabled()).isFalse();
        assertThat(saved.lastAccessCheckAt()).isNotNull();
    }

    private MarketplaceCatalogService legacyDashboardCatalog() {
        var catalog = org.mockito.Mockito.spy(new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator()));
        // Generic lifecycle and rollback scenarios predate Vaultwarden's HTTPS-only catalog policy.
        // Keep their ordinary dashboard fixture explicit; security policy uses the real catalog in its regression test.
        var dashboard = org.mockito.Mockito.spy(catalog.findById("vaultwarden").orElseThrow());
        when(dashboard.access()).thenReturn(new com.autarkos.marketplace.model.AccessManifest(
                "web", "local-and-private", true, true, List.of(), false));
        when(dashboard.usage()).thenReturn(com.autarkos.marketplace.model.UsageManifest.defaults());
        when(catalog.findById("vaultwarden")).thenReturn(java.util.Optional.of(dashboard));
        return catalog;
    }

    private ManagedAppAttestationService managedApps() {
        return ManagedAppTestContract.service(repository, runtimeLayout, identity);
    }

    private AppGuardianService guardian() {
        AppRuntimeView app = service.getApp("vaultwarden");
        com.autarkos.apps.ApplicationStateService applicationState = mock(com.autarkos.apps.ApplicationStateService.class);
        when(applicationState.snapshot()).thenReturn(new ApplicationState(
                List.of(com.autarkos.testsupport.ApplicationViewTestRecords.managed(app)), Instant.now()));
        return guardian(applicationState);
    }

    private AppGuardianService guardianWithoutManagedApps() {
        com.autarkos.apps.ApplicationStateService applicationState = mock(com.autarkos.apps.ApplicationStateService.class);
        when(applicationState.snapshot()).thenReturn(new ApplicationState(List.of(), Instant.now()));
        return guardian(applicationState);
    }

    private AppGuardianService guardian(com.autarkos.apps.ApplicationStateService applicationState) {
        com.autarkos.automation.AutomationService automation = mock(com.autarkos.automation.AutomationService.class);
        when(automation.recipeEnabled(com.autarkos.automation.AutomationService.RESTART_UNHEALTHY_APP)).thenReturn(true);
        return new AppGuardianService(
                repository,
                service,
                true,
                mock(com.autarkos.activity.ActivityLogService.class),
                automation,
                applicationState);
    }

    private void registerManagedRuntime(String appId) {
        InstalledApp app = repository.findAppById(appId).orElseThrow();
        repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                appId,
                "appinst_" + appId.replace('-', '_'),
                appId,
                identity.instanceId(),
                app.runtimePath(),
                "ready",
                "owned",
                app.installedAt(),
                app.installedAt()));
        ManagedAppTestContract.write(repository, runtimeLayout, identity, app);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void interruptedAtomicRestoreOnlyResumesWhenTheWorkspaceIsSafe(boolean unexpectedFiles) throws Exception {
        var job = checkpointJobs.startReviewedOnce("reviewed", com.autarkos.api.AutarkOsStates.JobType.BACKUP_RESTORE,
                "vaultwarden", List.of(com.autarkos.jobs.AutarkOsJobStep.pending("restore", "Restore data")), () -> {
                    var state = service.prepareCheckpoint("vaultwarden");
                    service.stopForCheckpoint(state);
                    service.checkpointAtomicRestore(state);
                    throw new AssertionError("Simulated interruption during publication");
                });
        assertThatThrownBy(checkpointJobs::runQueuedJobsNow).isInstanceOf(AssertionError.class);
        var work = runtimeLayout.appRoot("vaultwarden").resolveSibling(".autark-restore-vaultwarden-" + job.jobId());
        Files.createDirectories(work.resolve("generation-" + job.jobId()));
        if (unexpectedFiles) Files.writeString(work.resolve("unexpected"), "keep");
        var reloaded = new com.autarkos.jobs.AutarkOsJobService(JpaTestRepositories.jobRepository(runtimeLayout), Runnable::run, false);
        var savedHealth = repository.healthFor("vaultwarden");
        service.recoverInterruptedCheckpoints();
        assertThat(repository.healthFor("vaultwarden")).isEqualTo(savedHealth);
        reloaded.reconcileInterruptedJobs();
        service.recoverInterruptedCheckpoints();
        var interrupted = reloaded.findById(job.jobId()).orElseThrow();
        assertThat(interrupted.status()).isEqualTo("failed");
        if (unexpectedFiles) {
            assertThat(Files.readString(work.resolve("unexpected"))).isEqualTo("keep");
            assertThat(composeExecutor.upCalls).isZero();
            assertThat(interrupted.error().message()).contains("Backups");
            assertThat(interrupted.steps()).anyMatch(step -> step.recovery() != null && !step.recovery().resumeAllowed());
            return;
        }
        assertThat(work).doesNotExist();
        assertThat(composeExecutor.upCalls).isOne();
        assertThat(interrupted.error().message()).contains("Check your files", "Backups");
        assertThat(interrupted.steps()).anyMatch(step -> step.recovery() != null && "succeeded".equals(step.status()));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"resume", "data-changing", "start-fails", "ownership-changed", "app-removed"})
    void interruptedCheckpointRetainsRecoveryAcrossJobReload(String mode) {
        var job = checkpointJobs.start("backup", "vaultwarden",
                List.of(com.autarkos.jobs.AutarkOsJobStep.pending("backup", "Create backup")), () -> {
                    var state = service.prepareCheckpoint("vaultwarden");
                    service.stopForCheckpoint(state);
                    if ("data-changing".equals(mode)) service.checkpointDataChanging(state);
                    if ("app-removed".equals(mode)) repository.deleteApp("vaultwarden");
                    if ("ownership-changed".equals(mode)) checkpointJobs.recordAppRecovery(state.jobId(), "Vaultwarden",
                            new com.autarkos.jobs.AutarkOsJobStep.Recovery("vaultwarden", "old-app-instance", true), "pending", "Resume previous app");
                    throw new AssertionError("Simulated process interruption after stop");
                });
        assertThatThrownBy(checkpointJobs::runQueuedJobsNow).isInstanceOf(AssertionError.class);
        var reloadedJobs = new com.autarkos.jobs.AutarkOsJobService(JpaTestRepositories.jobRepository(runtimeLayout), Runnable::run, false);
        assertThat(reloadedJobs.findById(job.jobId()).orElseThrow().steps())
                .anyMatch(step -> step.recovery() != null && "pending".equals(step.status()));
        if ("start-fails".equals(mode)) composeExecutor.failUpOutput = List.of("Docker cannot start the app");

        service.recoverInterruptedCheckpoints();
        reloadedJobs.reconcileInterruptedJobs();

        var recovered = reloadedJobs.findById(job.jobId()).orElseThrow();
        assertThat(recovered.status()).isEqualTo("failed"); // Interrupted work never becomes a successful backup.
        var obligation = recovered.steps().stream().filter(step -> step.recovery() != null).findFirst().orElseThrow();
        assertThat(obligation.status()).isEqualTo("resume".equals(mode) ? "succeeded" : "failed");
        assertThat(composeExecutor.upCalls).isEqualTo(List.of("resume", "start-fails").contains(mode) ? 1 : 0);
        if (List.of("data-changing", "app-removed").contains(mode)) {
            assertThat(obligation.recovery().resumeAllowed()).isFalse();
            assertThat(recovered.error().message()).contains("Backups");
        }
        if ("start-fails".equals(mode)) assertThat(recovered.error().message()).contains("My Apps");
    }

    private com.autarkos.host.DockerInventoryService dockerInventory() {
        return com.autarkos.testsupport.DockerInventoryTestData.service(() -> {
            if (composeExecutor.observationFails) {
                return com.autarkos.testsupport.DockerInventoryTestData.unavailable("Docker status check timed out.");
            }
            List<RuntimeModels.DockerContainerStatus> containers = composeExecutor.containers;
            if (composeExecutor.realObservation != null) {
                InstalledApp app = repository.findAppById("vaultwarden").orElseThrow();
                containers = composeExecutor.realObservation.containers(
                        Path.of(app.runtimePath()).resolve("compose.yaml"), app.composeProject());
            }
            if (containers.isEmpty()) {
                return com.autarkos.testsupport.DockerInventoryTestData.empty();
            }
            String appId = containers.getFirst().service();
            InstalledApp app = repository.findAppById(appId).orElseGet(() ->
                    repository.findAllApps().isEmpty() ? null : repository.findAllApps().getFirst());
            String effectiveAppId = app == null ? appId : app.appId();
            String composeProject = app == null ? "autark-os-" + appId : app.composeProject();
            return com.autarkos.testsupport.DockerInventoryTestData.fromRuntime(
                    effectiveAppId, "appinst_" + effectiveAppId, composeProject, containers);
        });
    }

    private static class FakeAppAccessChecker extends AppAccessChecker {
        Runnable duringProbe = () -> { };
        @Override
        public AccessModels.AppAccessCheck localHealthCheck(String appId, ApplicationManifest manifest, String accessUrl) {
            duringProbe.run();
            return accessCheck(appId, accessUrl);
        }

        @Override
        public AccessModels.AppAccessCheck accessCheck(String appId, String accessUrl) {
            if (accessUrl == null || accessUrl.isBlank()) {
                return AccessModels.AppAccessCheck.notConfigured(appId);
            }
            return accessUrl.endsWith(":1")
                    ? AccessModels.AppAccessCheck.unreachable(appId, accessUrl)
                    : AccessModels.AppAccessCheck.reachable(appId, accessUrl);
        }
    }

    private static class FakeTailscaleService extends TailscaleService {
        int lastLocalPort;
        int lastHttpsPort;
        boolean disableCalled;
        boolean failServe;
        String inspectionFailure;

        @Override
        public TailscaleServeResult disableHttps(int httpsPort, int expectedLocalPort) {
            disableCalled = true;
            lastLocalPort = 0;
            lastHttpsPort = 0;
            return new TailscaleServeResult(true, null, "Private link removed.", List.of());
        }

        @Override
        public TailscaleServeResult serveHttps(int localPort, int httpsPort) {
            if (failServe) return new TailscaleServeResult(false, null, "Injected Tailscale failure", List.of());
            lastLocalPort = localPort;
            lastHttpsPort = httpsPort;
            return new TailscaleServeResult(true, "https://autark-os.example.ts.net:" + httpsPort, "Private HTTPS link is ready.", List.of("fake tailscale serve " + localPort));
        }

        boolean connected = true;
        int statusReads;

        @Override
        public TailscaleStatus status() {
            statusReads++;
            if (!connected) return new TailscaleStatus(true, false, "signed_out", "Signed out", null, null, List.of(), null, null, false, false, false);
            return new TailscaleStatus(true, true, "connected", "Connected", "autark-os", "autark-os.example.ts.net", List.of("100.64.0.1"), "example.ts.net", "owner", true, true, true);
        }

        @Override
        public TailscaleServeConfig serveConfig() {
            if (inspectionFailure != null) {
                return TailscaleServeConfig.unavailable(inspectionFailure, "Inspection failed", List.of());
            }
            if (lastLocalPort == 0 || lastHttpsPort == 0) {
                return new TailscaleServeConfig(true, "available", "No mappings", List.of(), List.of(), Instant.now());
            }
            return new TailscaleServeConfig(
                    true,
                    "available",
                    "Fake mapping",
                    List.of(new TailscaleServeMapping(null, "https://autark-os.example.ts.net:" + lastHttpsPort + "/", lastHttpsPort, "http://127.0.0.1:" + lastLocalPort, lastLocalPort)),
                    List.of(),
                    Instant.now());
        }
    }

    private static class FakeLifecycleDockerComposeExecutor implements DockerComposeExecutor {
        List<RuntimeModels.DockerContainerStatus> containers = List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "healthy",
                "Up 2 minutes (healthy)",
                "0.0.0.0:8090->80/tcp"));
        boolean restartCalled;
        boolean failRestart;
        boolean upCalled;
        int upCalls;
        java.util.function.BiFunction<Path, Integer, RuntimeModels.DockerComposeResult> upBehavior;
        DockerComposeExecutor realObservation;
        List<String> failUpOutput = List.of();
        boolean failDown;
        boolean downCalled;
        boolean transitionToStarting;
        boolean observationFails;
        String requiredProjectName;

        @Override
        public RuntimeModels.DockerComposeResult up(Path composeFile, String projectName) {
            upCalled = true;
            upCalls++;
            if (upBehavior != null) return upBehavior.apply(composeFile, upCalls);
            if (!failUpOutput.isEmpty()) {
                return new RuntimeModels.DockerComposeResult(1, failUpOutput);
            }
            if (transitionToStarting) {
                containers = startingContainer();
            }
            if (!transitionToStarting) containers = containers.stream().map(container -> new RuntimeModels.DockerContainerStatus(
                    container.name(), container.service(), "running", "healthy", "Up (healthy)", publishedPorts(composeFile, container))).toList();
            return new RuntimeModels.DockerComposeResult(0, List.of("started " + projectName));
        }

        private String publishedPorts(Path composeFile, RuntimeModels.DockerContainerStatus container) {
            try {
                java.util.Map<?, ?> document = new org.yaml.snakeyaml.Yaml().load(Files.readString(composeFile));
                var services = (java.util.Map<?, ?>) document.get("services");
                var service = services == null ? null : (java.util.Map<?, ?>) services.get(container.service());
                if (service == null || !(service.get("ports") instanceof List<?> ports)) return container.ports();
                return ports.stream().map(Object::toString).map(port -> {
                    String[] parts = port.split(":");
                    String host = parts.length == 3 ? parts[0] : "0.0.0.0";
                    String target = parts[parts.length - 1];
                    return host + ":" + parts[parts.length - 2] + "->" + target + (target.contains("/") ? "" : "/tcp");
                }).collect(java.util.stream.Collectors.joining(", "));
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
        }

        @Override
        public RuntimeModels.DockerComposeResult stop(Path composeFile, String projectName) {
            containers = containers.stream().map(container -> new RuntimeModels.DockerContainerStatus(
                    container.name(), container.service(), "exited", "", "Exited", container.ports())).toList();
            return new RuntimeModels.DockerComposeResult(0, List.of("stopped " + projectName));
        }

        @Override
        public RuntimeModels.DockerComposeResult restart(Path composeFile, String projectName) {
            restartCalled = true;
            if (failRestart) return new RuntimeModels.DockerComposeResult(1, List.of("restart unavailable"));
            if (transitionToStarting) {
                containers = startingContainer();
            }
            return new RuntimeModels.DockerComposeResult(0, List.of("restarted " + projectName));
        }

        @Override
        public RuntimeModels.DockerComposeResult down(Path composeFile, String projectName) {
            downCalled = true;
            if (failDown) {
                return new RuntimeModels.DockerComposeResult(1, List.of("failed to remove " + projectName));
            }
            return new RuntimeModels.DockerComposeResult(0, List.of("removed " + projectName));
        }

        @Override
        public RuntimeModels.DockerComposeResult ps(Path composeFile, String projectName) {
            return new RuntimeModels.DockerComposeResult(0, List.of("NAME STATUS", projectName + " running healthy"));
        }

        @Override
        public List<RuntimeModels.DockerContainerStatus> containers(Path composeFile, String projectName) {
            if (requiredProjectName != null && !requiredProjectName.equals(projectName)) {
                return List.of();
            }
            return containers;
        }

        @Override
        public List<RuntimeModels.ContainerTelemetry> stats(List<String> containerNames) {
            return List.of(new RuntimeModels.ContainerTelemetry(
                    "autark-os-vaultwarden",
                    "1.25%",
                    "96MiB / 2GiB",
                    "4.8%",
                    "12kB / 5kB",
                    "4MB / 1MB"));
        }

        private List<RuntimeModels.DockerContainerStatus> startingContainer() {
            return List.of(new RuntimeModels.DockerContainerStatus(
                    "autark-os-vaultwarden",
                    "vaultwarden",
                    "running",
                    "starting",
                    "Up Less than a second (health: starting)",
                    "0.0.0.0:8090->80/tcp"));
        }
    }
}
