package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.host.ObservedService;
import com.autarkos.host.ObservedServiceRepository;
import com.autarkos.host.ObservedServiceScanner;
import com.autarkos.host.ObservedServiceService;
import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.catalog.ManifestValidator;
import com.autarkos.marketplace.catalog.ManifestYamlReader;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.install.InstallJob;
import com.autarkos.marketplace.install.AppRuntimeMetadataWriter;
import com.autarkos.marketplace.install.AppAccessChecker;
import com.autarkos.marketplace.install.CatalogPackageCopier;
import com.autarkos.marketplace.install.ComposeRenderer;
import com.autarkos.marketplace.install.DockerComposeExecutor;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.install.DockerResourceOwnership;
import com.autarkos.marketplace.install.DuplicateInstallAcknowledgementRequiredException;
import com.autarkos.marketplace.install.InstallCustomizationResolver;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.marketplace.install.MarketplaceInstallService;
import com.autarkos.marketplace.install.PortAllocator;
import com.autarkos.marketplace.install.PostInstallGuideBuilder;
import com.autarkos.marketplace.install.PostInstallProvisioner;
import com.autarkos.marketplace.install.RuntimeDirectoryManager;
import com.autarkos.marketplace.install.models.GuideModels;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.model.RuntimeServiceManifest;
import com.autarkos.marketplace.plan.InstallPlanService;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.network.tailscale.TailscaleServeConfig;
import com.autarkos.network.tailscale.TailscaleServeResult;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.system.AutarkOsIdentity;
import com.autarkos.testsupport.JpaTestRepositories;
import com.autarkos.testsupport.ManagedAppTestContract;

class MarketplaceInstallServiceTests {

    private final com.autarkos.system.ProjectSettingsService projectSettings = JpaTestRepositories.defaultProjectSettings();
    private com.autarkos.jobs.AutarkOsJobService jobs = mock(com.autarkos.jobs.AutarkOsJobService.class);
    private boolean appLinkReachable = true;
    private final AppAccessChecker accessChecker = new AppAccessChecker() {
        @Override
        protected com.autarkos.marketplace.install.models.AccessModels.AppAccessCheck accessCheck(String appId, String url) {
            return appLinkReachable
                    ? com.autarkos.marketplace.install.models.AccessModels.AppAccessCheck.reachable(appId, url)
                    : com.autarkos.marketplace.install.models.AccessModels.AppAccessCheck.unreachable(appId, url);
        }
    };

    @TempDir
    Path runtimeRoot;

    private MarketplaceInstallService installService(
            RuntimeLayout runtimeLayout,
            InstallPlanService installPlanService,
            RuntimeDirectoryManager directoryManager,
            CatalogPackageCopier packageCopier,
            ComposeRenderer composeRenderer,
            DockerComposeExecutor dockerComposeExecutor,
            InstalledAppRepository repository,
            InstallCustomizationResolver customizationResolver,
            PostInstallProvisioner postInstallProvisioner,
            PostInstallGuideBuilder postInstallGuideBuilder,
            TailscaleService tailscaleService) {
        AutarkOsIdentity identity = new AutarkOsIdentity(
                "current-instance", "autark-os", runtimeRoot.toString(), "runtime-hash", Instant.now(), 1);
        DockerOwnershipService ownership = new DockerOwnershipService(() -> identity, () -> "test", false);
        return installService(
                runtimeLayout, installPlanService, directoryManager, packageCopier, composeRenderer,
                dockerComposeExecutor, repository, customizationResolver, postInstallProvisioner,
                postInstallGuideBuilder, tailscaleService, mock(ActivityLogService.class), ownership,
                new AppRuntimeMetadataWriter(() -> identity, Instant::now));
    }

    private MarketplaceInstallService installService(
            RuntimeLayout runtimeLayout,
            InstallPlanService installPlanService,
            RuntimeDirectoryManager directoryManager,
            CatalogPackageCopier packageCopier,
            ComposeRenderer composeRenderer,
            DockerComposeExecutor dockerComposeExecutor,
            InstalledAppRepository repository,
            InstallCustomizationResolver customizationResolver,
            PostInstallProvisioner postInstallProvisioner,
            PostInstallGuideBuilder postInstallGuideBuilder,
            TailscaleService tailscaleService,
            ActivityLogService activityLogService,
            DockerOwnershipService ownership,
            AppRuntimeMetadataWriter metadataWriter) {
        ObservedServiceService observedServices = new ObservedServiceService(
                observedRepository(runtimeLayout), new ObservedServiceScanner());
        return new MarketplaceInstallService(installPlanService,
                directoryManager,
                packageCopier,
                composeRenderer,
                dockerComposeExecutor,
                repository,
                customizationResolver,
                postInstallProvisioner,
                postInstallGuideBuilder,
                tailscaleService,
                activityLogService,
                ownership,
                metadataWriter,
                observedServices,
                ManagedAppTestContract.service(repository, runtimeLayout, ownership.currentIdentity()),
                com.autarkos.testsupport.DockerInventoryTestData.service(com.autarkos.testsupport.DockerInventoryTestData.empty()),
                new RecoveryOperationCoordinator(),
                accessChecker,
                projectSettings, jobs);
    }

    @Test
    void installsAppThroughRuntimeAbstractionsWithCurrentGlobalDefaults() throws Exception {
        var defaults = com.autarkos.system.ProjectSettings.defaults("test");
        org.mockito.Mockito.when(projectSettings.current()).thenReturn(new com.autarkos.system.ProjectSettings(
                defaults.deviceName(), defaults.timeZone(), defaults.language(), defaults.temperatureUnit(),
                defaults.dateFormat(), defaults.timeFormat(), defaults.startOnBoot(), defaults.telemetryEnabled(),
                defaults.defaultInstallAccess(), false, false, "hourly", 21, defaults.backupTime(), Instant.now()));
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest);

        assertThat(result.status()).isEqualTo("installed");
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().backup())
                .isEqualTo(new InstallModels.BackupPolicy(false, "hourly", 21));
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().autoRepairEnabled()).isFalse();
        assertThat(Files.exists(runtimeRoot.resolve("apps/vaultwarden/manifest.yaml"))).isTrue();
        assertThat(Files.exists(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"))).isTrue();
        assertThat(Files.readString(runtimeRoot.resolve("apps/vaultwarden/compose.yaml")))
                .contains("autark-os-vaultwarden")
                .contains("8090:80")
                .contains(runtimeRoot.resolve("apps/vaultwarden/data").toString());
        assertThat(repository.findAllApps())
                .extracting(installedApp -> installedApp.appId())
                .containsExactly("vaultwarden");
    }

    @Test
    void provisionsRequiredCatalogConfigurationBeforeStartingPrometheus() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        ApplicationManifest manifest = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())
                .findById("prometheus")
                .orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest);

        assertThat(result.status()).isEqualTo("installed");
        assertThat(Files.readString(runtimeRoot.resolve("apps/prometheus/config/prometheus.yml")))
                .contains("scrape_interval: 15s")
                .contains("localhost:9090");
        assertThat(result.steps())
                .extracting(InstallModels.InstallStep::label)
                .contains("Preparing app configuration");
    }

    @Test
    void installWritesScopedDockerMetadataForOwnedApps() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        AutarkOsIdentity identity = new AutarkOsIdentity(
                "pos_abcdef1234567890",
                "homelab-box",
                runtimeRoot.toString(),
                "sha256:runtimehash",
                Instant.parse("2026-06-20T12:00:00Z"),
                1);
        DockerOwnershipService ownershipService = new DockerOwnershipService(() -> identity, () -> "0.2.0", false);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout, ownershipService),
                new FakeDockerComposeExecutor(),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService(),
                mock(ActivityLogService.class),
                ownershipService,
                new AppRuntimeMetadataWriter(() -> identity, () -> Instant.parse("2026-06-20T13:00:00Z")));

        InstallModels.InstallResult result = installService.install(manifest);

        String compose = Files.readString(runtimeRoot.resolve("apps/vaultwarden/compose.yaml"));
        String metadata = Files.readString(runtimeRoot.resolve("apps/vaultwarden/autark-os-app.json"));
        assertThat(result.status()).isEqualTo("installed");
        assertThat(repository.findAppById("vaultwarden").orElseThrow().composeProject()).isEqualTo("autarkos_homelab-box_vaultwarden");
        assertThat(repository.ownershipFor("vaultwarden")).hasValueSatisfying(ownership -> {
            assertThat(ownership.appInstanceId()).startsWith("appinst_");
            assertThat(ownership.autarkOsInstanceId()).isEqualTo("pos_abcdef1234567890");
            assertThat(ownership.installState()).isEqualTo("ready");
            assertThat(ownership.ownershipStatus()).isEqualTo("owned");
        });
        assertThat(compose)
                .contains("container_name: autarkos_homelab-box_vaultwarden")
                .contains("autark-os.instance-id=pos_abcdef1234567890")
                .contains("autark-os.compose-project=autarkos_homelab-box_vaultwarden");
        assertThat(metadata)
                .contains("\"catalogAppId\" : \"vaultwarden\"")
                .contains("\"instanceId\" : \"pos_abcdef1234567890\"")
                .contains("\"composeProject\" : \"autarkos_homelab-box_vaultwarden\"");
    }

    @Test
    void installsWithCustomizedSettingsAndPersistsThem() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        FakeTailscaleService tailscaleService = new FakeTailscaleService();
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                tailscaleService);

        InstallModels.InstallResult result = installService.install(manifest, new InstallOptionsRequest(
                new InstallOptionsRequest.PortOptions(19090),
                new InstallOptionsRequest.AccessOptions(true),
                new InstallOptionsRequest.StorageOptions(java.util.Map.of("data", "vault-data")),
                new InstallOptionsRequest.BackupOptions(true, "weekly", 4)));

        assertThat(result.accessUrl()).isEqualTo("http://localhost:19090");
        assertThat(result.steps()).allSatisfy(step ->
                assertThat(step.detail()).doesNotContain("http://localhost", "https://autark-os.example.ts.net"));
        assertThat(Files.readString(runtimeRoot.resolve("apps/vaultwarden/compose.yaml")))
                .contains("127.0.0.1:19090:80")
                .contains(runtimeRoot.resolve("apps/vaultwarden/vault-data").toString());
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().tailscaleEnabled()).isTrue();
        assertThat(tailscaleService.lastLocalPort).isEqualTo(19090);
        assertThat(tailscaleService.lastHttpsPort).isNotEqualTo(19090);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().privateAccessUrl())
                .isEqualTo("https://autark-os.example.ts.net:" + tailscaleService.lastHttpsPort);
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().backup().frequency()).isEqualTo("daily");
    }

    @Test
    void doesNotReinstallExistingAppWithoutExplicitRequest() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstalledApp existing = new InstalledApp("vaultwarden", "Vaultwarden", "Ready", runtimeRoot.resolve("apps/vaultwarden").toString(), "autark-os-vaultwarden", "http://localhost:19090", java.time.Instant.parse("2026-06-11T00:00:00Z"));
        repository.save(existing);
        writeManagedContract(repository, runtimeLayout, existing);
        repository.saveSettings("vaultwarden", new InstallModels.InstallSettings("http://localhost:19090", "https://vault.tailnet.ts.net", true, java.util.Map.of("data", "vault-data"), new InstallModels.BackupPolicy(true, "weekly", 4)));
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest);

        assertThat(result.status()).isEqualTo("already_installed");
        assertThat(result.accessUrl()).isEqualTo("http://localhost:19090");
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().backup().frequency()).isEqualTo("weekly");
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().storageSubfolders()).containsEntry("data", "vault-data");
    }

    @Test
    void repeatInstallRecognizesManagedAppWithLiveOwnedContainer() throws Exception {
        RuntimeLayout layout = runtimeLayout();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(layout);
        ObservedServiceRepository observed = observedRepository(layout);
        InstalledApp existing = new InstalledApp("syncthing", "Syncthing", "Starting",
                layout.appRoot("syncthing").toString(), "autark-os-syncthing", "http://localhost:8384", Instant.now());
        repository.save(existing);
        writeManagedContract(repository, layout, existing);
        observed.upsert(observed("docker:syncthing", "syncthing", "owned_managed", "observed"));
        var executor = new FakeDockerComposeExecutor();
        var service = installService(layout, repository, observed, null, executor);
        var manifest = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())
                .findById("syncthing").orElseThrow();

        assertThat(service.install(manifest).status()).isEqualTo("already_installed");
        var stale = new MarketplaceInstallService.Review(
                () -> { throw new AssertionError("Do not re-plan a managed installation"); },
                () -> { throw new AssertionError("Do not overwrite setup"); });
        assertThatThrownBy(() -> service.installReviewed(manifest, InstallOptionsRequest.defaults(), step -> {}, stale))
                .hasMessageContaining("already installed");
        assertThat(repository.findAppById("syncthing").orElseThrow().installedAt()).isEqualTo(existing.installedAt());
    }

    @Test
    void explicitlyReinstallsExistingApp() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstalledApp existing = new InstalledApp("vaultwarden", "Vaultwarden", "Ready", runtimeRoot.resolve("apps/vaultwarden").toString(), "autark-os-vaultwarden", "http://localhost:19090", java.time.Instant.parse("2026-06-11T00:00:00Z"));
        repository.save(existing);
        writeManagedContract(repository, runtimeLayout, existing);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest, new InstallOptionsRequest(
                new InstallOptionsRequest.PortOptions(19090),
                new InstallOptionsRequest.AccessOptions(true),
                new InstallOptionsRequest.StorageOptions(java.util.Map.of("data", "vault-data")),
                new InstallOptionsRequest.BackupOptions(true, "weekly", 4),
                true));

        assertThat(result.status()).isEqualTo("installed");
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().tailscaleEnabled()).isTrue();
        assertThat(repository.settingsFor("vaultwarden").orElseThrow().backup().frequency()).isEqualTo("daily");
    }

    @Test
    void failsInstallWhenContainerDoesNotBecomeReady() {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(List.of(new RuntimeModels.DockerContainerStatus("autark-os-vaultwarden", "vaultwarden", "exited", "", "Exited (1) 2 seconds ago", ""))),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest);

        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.message()).contains("could not start");
        assertThat(repository.findAllApps()).isEmpty();
    }

    @Test
    void completedRegistrationAndJobSurviveInterruptionBeforeWorkerReturns() {
        var layout = runtimeLayout();
        jobs = new com.autarkos.jobs.AutarkOsJobService(JpaTestRepositories.jobRepository(layout), Runnable::run, false);
        var manifest = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())
                .findById("vaultwarden").orElseThrow();
        var repository = JpaTestRepositories.installedAppRepository(layout);
        var installer = installService(layout, repository, observedRepository(layout), null);
        var queued = jobs.startReviewedWithJob("once", "install_app", manifest.id(),
                InstallJob.installJobSteps(manifest.name()), active -> {
                    var live = new java.util.ArrayList<AutarkOsJobStep>();
                    var result = installer.install(manifest, InstallOptionsRequest.defaults(), step -> {
                        InstallJob.recordStep(live, step);
                        jobs.recordProgress(active.jobId(), List.copyOf(live));
                    });
                    assertThat(result.status()).isEqualTo("installed");
                    throw new AssertionError("simulated process exit");
                });
        assertThatThrownBy(jobs::runQueuedJobsNow).hasMessage("simulated process exit");
        JpaTestRepositories.close(layout);
        var restarted = new com.autarkos.jobs.AutarkOsJobService(JpaTestRepositories.jobRepository(layout), Runnable::run, false);
        restarted.reconcileInterruptedJobs();
        assertThat(restarted.findById(queued.jobId()).orElseThrow().status()).isEqualTo("succeeded");
        assertThat(JpaTestRepositories.installedAppRepository(layout).findAppById(manifest.id())).isPresent();
    }

    @Test
    void interruptedRegistrationRollsBackSetupAndResumesOnlyTheSameOwnedRuntime() throws Exception {
        var layout = runtimeLayout();
        var manifest = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())
                .findById("vaultwarden").orElseThrow();
        var repository = JpaTestRepositories.installedAppRepository(layout);
        var observed = observedRepository(layout);
        var options = InstallOptionsRequest.defaults();
        var plans = new InstallPlanService(layout, new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings));
        var setup = JpaTestRepositories.discoverSetupRepository(layout);
        var data = Files.createDirectories(layout.appRoot(manifest.id()).resolve("data")).resolve("original.txt");
        Files.writeString(data, "family");
        var failed = installService(layout, repository, observed, null).installReviewed(manifest, options, step -> {},
                new MarketplaceInstallService.Review(() -> plans.generatePlan(manifest, options), () -> {
                    setup.save(manifest.id(), manifest.id(), new com.autarkos.discover.DiscoverSetupModels.DiscoverSetupAnswers(
                            java.util.Map.of("displayName", "Family")));
                    throw new com.autarkos.marketplace.install.InstallationException("Database full");
                }));
        assertThat(failed.status()).isEqualTo("failed");
        assertThat(failed.message()).contains("Database full");
        assertThat(repository.findAppById(manifest.id())).isEmpty();
        assertThat(repository.settingsFor(manifest.id())).isEmpty();
        assertThat(setup.recordByAppId(manifest.id())).isEmpty();
        var root = layout.appRoot(manifest.id());
        var saved = new com.autarkos.marketplace.install.AppRuntimeMetadataReader().read(root).orElseThrow();
        var retry = new MarketplaceInstallService.Review(() -> plans.generatePlan(manifest, options), () -> {});
        var installer = installService(layout, repository, observed, null);
        var marker = root.resolve(AppRuntimeMetadataWriter.METADATA_FILE);
        String original = Files.readString(marker);
        Files.writeString(marker, original.replace(saved.instanceId(), "other-instance"));
        assertThatThrownBy(() -> installer.installReviewed(manifest, options, step -> {}, retry))
                .hasMessageContaining("Review recovery");
        assertThat(Files.readString(marker)).contains("other-instance");
        Files.writeString(marker, original);
        var result = installer.installReviewed(manifest, options, step -> {}, retry);
        assertThat(result.status()).isEqualTo("installed");
        assertThat(repository.ownershipFor(manifest.id()).orElseThrow().appInstanceId()).isEqualTo(saved.appInstanceId());
        assertThat(Files.readString(data)).isEqualTo("family");
    }

    @Test
    void failedInstallAfterComposeStartsRecordsVisibleFailedInstallWithoutBlockingNextInstallAttempt() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        ObservedServiceRepository observedRepository = observedRepository(runtimeLayout);
        MarketplaceInstallService failedInstallService = installService(
                runtimeLayout,
                repository,
                observedRepository,
                null,
                new FakeDockerComposeExecutor(List.of(new RuntimeModels.DockerContainerStatus("autark-os-vaultwarden", "vaultwarden", "exited", "", "Exited (1) 2 seconds ago", ""))));

        InstallModels.InstallResult failedResult = failedInstallService.install(manifest);

        assertThat(failedResult.status()).isEqualTo("failed");
        assertThat(repository.findAppById("vaultwarden")).isEmpty();
        assertThat(observedRepository.findAllServices())
                .singleElement()
                .satisfies(service -> {
                    assertThat(service.catalogAppId()).isEqualTo("vaultwarden");
                    assertThat(service.ownershipState()).isEqualTo("failed_install");
                    assertThat(service.runtimeState()).isEqualTo("failed");
                    assertThat(service.displayName()).isEqualTo("Vaultwarden");
                    assertThat(service.metadataJson()).contains("could not start");
                });

        MarketplaceInstallService successfulInstallService = installService(
                runtimeLayout,
                repository,
                observedRepository,
                null,
                new FakeDockerComposeExecutor());

        InstallModels.InstallResult successfulResult = successfulInstallService.install(manifest);

        assertThat(successfulResult.status()).isEqualTo("installed");
        assertThat(repository.findAppById("vaultwarden")).isPresent();
        assertThat(observedRepository.findAllServices()).isEmpty();
    }

    @Test
    void healthyContainerWithBrokenWebLinkDoesNotCompleteInstallation() {
        RuntimeLayout layout = runtimeLayout();
        var repository = JpaTestRepositories.installedAppRepository(layout);
        var manifest = org.mockito.Mockito.spy(new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())
                .findById("homepage").orElseThrow());
        var health = manifest.health();
        org.mockito.Mockito.doReturn(new com.autarkos.marketplace.model.HealthManifest(
                health.type(), health.path(), 0, health.successLabel(), health.startingLabel(), health.failureLabel(), health.description()))
                .when(manifest).health();
        appLinkReachable = false;

        var result = installService(layout, repository, observedRepository(layout), null).install(manifest);

        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.message()).contains("local app link did not respond");
        assertThat(result.steps()).noneSatisfy(step -> assertThat(step.label()).isEqualTo(health.successLabel()));
        assertThat(repository.findAppById("homepage")).isEmpty();
    }

    @Test
    void failedImagePreparationDoesNotStartOrRegisterTheApp() {
        var layout = runtimeLayout();
        var repository = JpaTestRepositories.installedAppRepository(layout);
        var manifest = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())
                .findById("mealie").orElseThrow();
        var docker = new FakeDockerComposeExecutor() {
            @Override
            public RuntimeModels.DockerComposeResult pull(Path composeFile, String projectName) {
                return new RuntimeModels.DockerComposeResult(1, List.of("download interrupted"));
            }

            @Override
            public RuntimeModels.DockerComposeResult up(Path composeFile, String projectName) {
                throw new AssertionError("Starting services after a failed download");
            }
        };
        var result = installService(layout, repository, observedRepository(layout), null, docker).install(manifest);
        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.message()).contains("prepare the app images");
        assertThat(repository.findAppById("mealie")).isEmpty();
    }

    @Test
    void waitsForContainerHealthBeforeCompletingInstall() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor() {
                    private boolean starting = true;
                    @Override
                    public List<RuntimeModels.DockerContainerStatus> containers(Path composeFile, String projectName) {
                        if (!starting) return super.containers(composeFile, projectName);
                        starting = false;
                        return List.of(new RuntimeModels.DockerContainerStatus("autark-os-vaultwarden", "vaultwarden", "running", "starting", "Up (health: starting)", "0.0.0.0:8090->80/tcp"));
                    }
                },
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        var live = new java.util.ArrayList<AutarkOsJobStep>();
        var phases = new java.util.ArrayList<String>();
        var result = installService.install(manifest, InstallOptionsRequest.defaults(), step -> {
            InstallJob.recordStep(live, step);
            if ("running".equals(step.status())) {
                phases.add(live.getLast().id());
                assertThat(live.getLast().finishedAt()).isNull();
            }
        });

        assertThat(phases).containsExactly("preparing_app_images", "starting_services", "checking_app_health");
        assertThat(live).extracting(AutarkOsJobStep::id).doesNotHaveDuplicates();
        assertThat(live).noneMatch(step -> "running".equals(step.status()));
        assertThat(result.status()).isEqualTo("installed");
        assertThat(result.steps())
                .anySatisfy(step -> {
                    assertThat(step.label()).isEqualTo("Checking app health");
                    assertThat(step.detail()).contains("local app link is responding");
                });
        assertThat(repository.findAppById("vaultwarden").orElseThrow().status()).isEqualTo("Ready");
    }

    @Test
    void rendersRequiredEnvironmentForObsidianLiveSync() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("obsidian-livesync").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(List.of(new RuntimeModels.DockerContainerStatus("autark-os-obsidian-livesync", "obsidian-livesync", "running", "", "Up 2 minutes", "0.0.0.0:5984->5984/tcp"))),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest);

        assertThat(result.status()).isEqualTo("installed");
        assertThat(Files.readString(runtimeRoot.resolve("apps/obsidian-livesync/compose.yaml")))
                .contains("127.0.0.1:5984:5984")
                .contains("COUCHDB_USER=autarkos")
                .contains("COUCHDB_PASSWORD=autarkos-change-me")
                .contains("COUCHDB_SECRET=autark-os-obsidian-livesync");
        assertThat(result.postInstallGuide()).isNotNull();
        assertThat(result.postInstallGuide().values())
                .anySatisfy(value -> {
                    assertThat(value.label()).isEqualTo("Database");
                    assertThat(value.value()).isEqualTo("obsidian");
                });
    }

    @Test
    void installsLanReadyAppWhenRecommendedPrivateAccessIsNotReady() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("obsidian-livesync").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(List.of(new RuntimeModels.DockerContainerStatus("autark-os-obsidian-livesync", "obsidian-livesync", "running", "", "Up 2 minutes", "0.0.0.0:5984->5984/tcp"))),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FailingTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest);

        assertThat(result.status()).isEqualTo("installed");
        assertThat(repository.findAppById("obsidian-livesync")).isPresent();
        assertThat(result.steps())
                .filteredOn(step -> step.label().equals("Creating private HTTPS link"))
                .singleElement()
                .satisfies(step -> {
                    assertThat(step.status()).isEqualTo("warning");
                    assertThat(step.detail()).contains("Private access needs setup");
                });
        assertThat(repository.settingsFor("obsidian-livesync")).hasValueSatisfying(settings -> {
            assertThat(settings.accessUrl()).isEqualTo("http://localhost:5984");
            assertThat(settings.privateAccessUrl()).isNull();
            assertThat(settings.tailscaleEnabled()).isTrue();
            assertThat(settings.privateAccessRequirement()).isEqualTo("recommended");
            assertThat(settings.desiredAccessMode()).isEqualTo("private");
            assertThat(settings.expectedLocalPort()).isEqualTo(5984);
            assertThat(settings.expectedProtocol()).isEqualTo("http");
        });
    }

    @Test
    void rendersMultiServiceComposeForPaperless() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("paperless-ngx").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        MarketplaceInstallService installService = installService(runtimeLayout,
                new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                new FakeDockerComposeExecutor(List.of(
                        new RuntimeModels.DockerContainerStatus("autark-os-paperless-ngx-web", "web", "running", "healthy", "Up 2 minutes (healthy)", "0.0.0.0:8010->8000/tcp"),
                        new RuntimeModels.DockerContainerStatus("autark-os-paperless-ngx-broker", "broker", "running", "", "Up 2 minutes", ""),
                        new RuntimeModels.DockerContainerStatus("autark-os-paperless-ngx-db", "db", "running", "", "Up 2 minutes", ""))),
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService());

        InstallModels.InstallResult result = installService.install(manifest);
        String compose = Files.readString(runtimeRoot.resolve("apps/paperless-ngx/compose.yaml"));

        assertThat(result.status()).isEqualTo("installed");
        assertThat(result.plan().technical().containers()).hasSize(3);
        assertThat(compose)
                .contains("  web:")
                .contains("container_name: autark-os-paperless-ngx-web")
                .contains("  broker:")
                .contains("container_name: autark-os-paperless-ngx-broker")
                .contains("  db:")
                .contains("container_name: autark-os-paperless-ngx-db")
                .contains("depends_on:")
                .contains("PAPERLESS_DBHOST=db")
                .contains("POSTGRES_DB=paperless")
                .contains("8010:8000")
                .contains(runtimeRoot.resolve("apps/paperless-ngx/postgres").toString());
    }

    @Test
    void duplicateObservedServiceWithoutAcknowledgementFailsBeforeInstall() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        ObservedServiceRepository observedRepository = observedRepository(runtimeLayout);
        observedRepository.upsert(observed("docker:vaultwarden", "vaultwarden", "external_docker", "observed"));
        MarketplaceInstallService installService = installService(runtimeLayout, repository, observedRepository, null);

        InstallModels.InstallResult result = installService.install(manifest, InstallOptionsRequest.defaults());

        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.message()).contains("already sees Vaultwarden");
        assertThat(repository.findAllApps()).isEmpty();
    }

    @Test
    void duplicatePreflightRejectionUsesActionableException() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        ObservedServiceRepository observedRepository = observedRepository(runtimeLayout);
        observedRepository.upsert(observed("docker:vaultwarden", "vaultwarden", "external_docker", "observed"));
        MarketplaceInstallService installService = installService(runtimeLayout, JpaTestRepositories.installedAppRepository(runtimeLayout), observedRepository, null);

        assertThatThrownBy(() -> installService.ensureDuplicateAcknowledgement(manifest, InstallOptionsRequest.defaults()))
                .isInstanceOf(DuplicateInstallAcknowledgementRequiredException.class)
                .hasMessageContaining("already sees Vaultwarden");
    }

    @Test
    void inferredCatalogHintDoesNotRequireDuplicateAcknowledgement() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        ApplicationManifest manifest = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())
                .findById("vaultwarden").orElseThrow();
        ObservedServiceRepository observedRepository = observedRepository(runtimeLayout);
        Instant seenAt = Instant.parse("2026-06-21T12:00:00Z");
        observedRepository.upsert(new ObservedService(
                "docker:vaultwarden-helper", "docker", "vaultwarden-helper", "vaultwarden-helper",
                null, "LAN", "vaultwarden", "inferred", "external_docker", "running", "", seenAt, seenAt, "{}"));

        installService(runtimeLayout, JpaTestRepositories.installedAppRepository(runtimeLayout), observedRepository, null)
                .ensureDuplicateAcknowledgement(manifest, InstallOptionsRequest.defaults());
    }

    @Test
    void duplicateObservedServiceWithAcknowledgementProceeds() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        ObservedServiceRepository observedRepository = observedRepository(runtimeLayout);
        observedRepository.upsert(observed("docker:vaultwarden", "vaultwarden", "external_docker", "observed"));
        MarketplaceInstallService installService = installService(runtimeLayout, repository, observedRepository, null);

        InstallModels.InstallResult result = installService.install(manifest, new InstallOptionsRequest(null, null, null, null, false, true));

        assertThat(result.status()).isEqualTo("installed");
        assertThat(repository.findAllApps()).extracting(InstalledApp::appId).contains("vaultwarden");
    }

    @Test
    void previousAutarkOsServiceRemainsUntouchedEvenWithDuplicateAcknowledgement() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        ObservedServiceRepository observedRepository = observedRepository(runtimeLayout);
        observedRepository.upsert(observed("docker:autark-os-vaultwarden", "vaultwarden", "legacy_autark_os", "observed"));
        MarketplaceInstallService installService = installService(runtimeLayout, repository, observedRepository, null);

        InstallModels.InstallResult result = installService.install(manifest, new InstallOptionsRequest(null, null, null, null, false, true));

        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.message()).contains("leave it unchanged");
        assertThat(repository.findAppById("vaultwarden")).isEmpty();
    }

    @Test
    void installFailsWhenOwnershipDoesNotReconcileToManaged() {
        RuntimeLayout runtimeLayout = runtimeLayout();
        MarketplaceCatalogService catalogService = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        ApplicationManifest manifest = catalogService.findById("vaultwarden").orElseThrow();
        InstalledAppRepository repository = JpaTestRepositories.installedAppRepository(runtimeLayout);
        MarketplaceInstallService installService = installService(
                runtimeLayout,
                repository,
                observedRepository(runtimeLayout),
                new AppRuntimeMetadataWriter(
                        () -> new AutarkOsIdentity("other-instance", "autark-os", runtimeRoot.toString(), "runtime-hash", Instant.parse("2026-06-20T12:00:00Z"), 1),
                        () -> Instant.parse("2026-06-20T13:00:00Z")));

        InstallModels.InstallResult result = installService.install(manifest);

        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.message()).contains("could not confirm that this app is managed by this installation");
        assertThat(repository.findAppById("vaultwarden")).isEmpty();
        assertThat(repository.ownershipFor("vaultwarden")).isEmpty();
        assertThat(repository.settingsFor("vaultwarden")).isEmpty();
    }

    private MarketplaceInstallService installService(
            RuntimeLayout runtimeLayout,
            InstalledAppRepository repository,
            ObservedServiceRepository observedRepository,
            AppRuntimeMetadataWriter metadataWriter) {
        return installService(runtimeLayout, repository, observedRepository, metadataWriter, new FakeDockerComposeExecutor());
    }

    private void writeManagedContract(
            InstalledAppRepository repository,
            RuntimeLayout runtimeLayout,
            InstalledApp app) {
        AutarkOsIdentity identity = identity(runtimeLayout);
        repository.saveOwnershipMetadata(new RuntimeModels.InstalledAppOwnershipMetadata(
                app.appId(), "appinst_" + app.appId(), app.appId(), identity.instanceId(), app.runtimePath(),
                "ready", "owned", app.installedAt(), app.installedAt()));
        ManagedAppTestContract.write(repository, runtimeLayout, identity, app);
    }

    private MarketplaceInstallService installService(
            RuntimeLayout runtimeLayout,
            InstalledAppRepository repository,
            ObservedServiceRepository observedRepository,
            AppRuntimeMetadataWriter metadataWriter,
            DockerComposeExecutor dockerComposeExecutor) {
        InstallCustomizationResolver customizationResolver = new InstallCustomizationResolver(new FixedPortAllocator(), projectSettings);
        ObservedServiceService observedService = new ObservedServiceService(
                observedRepository,
                new ObservedServiceScanner());
        return new MarketplaceInstallService(new InstallPlanService(runtimeLayout, customizationResolver),
                new RuntimeDirectoryManager(runtimeLayout),
                new CatalogPackageCopier(),
                new ComposeRenderer(runtimeLayout),
                dockerComposeExecutor,
                repository,
                customizationResolver,
                new FakePostInstallProvisioner(),
                new PostInstallGuideBuilder(),
                new FakeTailscaleService(),
                mock(ActivityLogService.class),
                ownership(runtimeLayout),
                metadataWriter == null ? metadataWriter(runtimeLayout) : metadataWriter,
                observedService,
                ManagedAppTestContract.service(repository, runtimeLayout, identity(runtimeLayout)),
                com.autarkos.testsupport.DockerInventoryTestData.service(() -> observedInventory(observedRepository)),
                new RecoveryOperationCoordinator(),
                accessChecker,
                projectSettings, jobs);
    }

    private com.autarkos.host.DockerInventorySnapshot observedInventory(ObservedServiceRepository repository) {
        return com.autarkos.testsupport.DockerInventoryTestData.fromManaged(repository.findAllServices().stream()
                .filter(service -> "docker".equals(service.source()))
                .map(service -> new com.autarkos.testsupport.DockerInventoryTestData.Container(
                        "inferred".equals(service.catalogMatchConfidence()) ? "" : service.catalogAppId(),
                        service.fingerprint(), "running", switch (service.ownershipState()) {
                            case "owned_managed" -> DockerResourceOwnership.OWNED;
                            case "legacy_autark_os" -> DockerResourceOwnership.LEGACY_UNSCOPED;
                            case "foreign_autark_os" -> DockerResourceOwnership.FOREIGN;
                            default -> DockerResourceOwnership.UNMANAGED;
                        }, "", ""))
                .toList());
    }

    private AutarkOsIdentity identity(RuntimeLayout runtimeLayout) {
        return new AutarkOsIdentity("current-instance", "autark-os", runtimeRoot.toString(),
                "runtime-hash", Instant.parse("2026-06-20T12:00:00Z"), 1);
    }

    private DockerOwnershipService ownership(RuntimeLayout runtimeLayout) {
        return new DockerOwnershipService(() -> identity(runtimeLayout), () -> "test", false);
    }

    private AppRuntimeMetadataWriter metadataWriter(RuntimeLayout runtimeLayout) {
        return new AppRuntimeMetadataWriter(() -> identity(runtimeLayout), Instant::now);
    }

    private ObservedServiceRepository observedRepository(RuntimeLayout runtimeLayout) {
        return JpaTestRepositories.observedServiceRepository(runtimeLayout);
    }

    private ObservedService observed(String id, String catalogAppId, String ownershipState, String visibility) {
        Instant seenAt = Instant.parse("2026-06-21T12:00:00Z");
        return new ObservedService(
                id,
                "docker",
                id.replace("docker:", ""),
                catalogAppId,
                "http://localhost:8090",
                "LAN",
                catalogAppId,
                "user",
                ownershipState,
                "running",
                "",
                seenAt,
                seenAt,
                "{}");
    }

    private RuntimeLayout runtimeLayout() {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }

    private static class FakeDockerComposeExecutor implements DockerComposeExecutor {
        private final List<RuntimeModels.DockerContainerStatus> containers;

        private FakeDockerComposeExecutor() {
            this(List.of(new RuntimeModels.DockerContainerStatus("autark-os-vaultwarden", "vaultwarden", "running", "healthy", "Up 2 minutes (healthy)", "0.0.0.0:8090->80/tcp")));
        }

        private FakeDockerComposeExecutor(List<RuntimeModels.DockerContainerStatus> containers) {
            this.containers = containers;
        }

        @Override
        public RuntimeModels.DockerComposeResult pull(Path composeFile, String projectName) {
            return new RuntimeModels.DockerComposeResult(0, List.of());
        }

        @Override
        public RuntimeModels.DockerComposeResult up(Path composeFile, String projectName) {
            return new RuntimeModels.DockerComposeResult(0, List.of("fake docker compose up " + projectName));
        }

        @Override
        public RuntimeModels.DockerComposeResult stop(Path composeFile, String projectName) {
            return new RuntimeModels.DockerComposeResult(0, List.of("fake docker compose stop " + projectName));
        }

        @Override
        public RuntimeModels.DockerComposeResult restart(Path composeFile, String projectName) {
            return new RuntimeModels.DockerComposeResult(0, List.of("fake docker compose restart " + projectName));
        }

        @Override
        public RuntimeModels.DockerComposeResult down(Path composeFile, String projectName) {
            return new RuntimeModels.DockerComposeResult(0, List.of("fake docker compose down " + projectName));
        }

        @Override
        public RuntimeModels.DockerComposeResult ps(Path composeFile, String projectName) {
            return new RuntimeModels.DockerComposeResult(0, List.of("NAME STATUS", projectName + " running healthy"));
        }

        @Override
        public List<RuntimeModels.DockerContainerStatus> containers(Path composeFile, String projectName) {
            return containers;
        }

        @Override
        public List<RuntimeModels.ContainerTelemetry> stats(List<String> containerNames) {
            return List.of();
        }
    }

    private static class FixedPortAllocator extends PortAllocator {
        @Override
        public List<String> resolvePorts(ApplicationManifest manifest, com.autarkos.marketplace.api.InstallOptionsRequest.PortOptions options) {
            return resolveServicePorts(manifest, options).values().stream().flatMap(List::stream).toList();
        }

        @Override
        public Map<String, List<String>> resolveServicePorts(ApplicationManifest manifest, com.autarkos.marketplace.api.InstallOptionsRequest.PortOptions options) {
            if (!manifest.runtime().multiService()) {
                return Map.of(manifest.runtime().containerName(), fixedPorts(manifest.runtime().ports(), options));
            }
            Map<String, List<String>> ports = new LinkedHashMap<>();
            boolean explicitApplied = false;
            for (RuntimeServiceManifest service : manifest.runtime().services()) {
                if (options != null && options.hostPort() != null && !explicitApplied && !service.ports().isEmpty()) {
                    ports.put(service.name(), fixedPorts(service.ports(), options));
                    explicitApplied = true;
                } else {
                    ports.put(service.name(), service.ports());
                }
            }
            return ports;
        }

        private List<String> fixedPorts(List<String> ports, com.autarkos.marketplace.api.InstallOptionsRequest.PortOptions options) {
            if (options != null && options.hostPort() != null) {
                String containerPort = ports.isEmpty() ? "80" : ports.get(0).split(":", 2)[1];
                return List.of(options.hostPort() + ":" + containerPort);
            }
            return ports;
        }
    }

    private static class FakePostInstallProvisioner extends PostInstallProvisioner {
        @Override
        public GuideModels.PostInstallProvisioningResult provision(ApplicationManifest manifest, String accessUrl) {
            if ("obsidian-livesync".equals(manifest.id())) {
                return new GuideModels.PostInstallProvisioningResult(
                        List.of(InstallModels.InstallStep.completed("Preparing Obsidian sync", "Created the sync database.")),
                        List.of("fake post-install provisioning"),
                        java.util.Map.of(
                                "username", "autarkos",
                                "password", "autarkos-change-me",
                                "database", "obsidian"));
            }
            return GuideModels.PostInstallProvisioningResult.empty();
        }
    }

    private static class FakeTailscaleService extends TailscaleService {
        int lastLocalPort;
        int lastHttpsPort;

        @Override
        public TailscaleServeConfig serveConfig() {
            return new TailscaleServeConfig(true, "available", "No mappings", List.of(), List.of(), Instant.now());
        }

        @Override
        public TailscaleServeResult serveHttps(int localPort) {
            return serveHttps(localPort, localPort);
        }

        @Override
        public TailscaleServeResult serveHttps(int localPort, int httpsPort) {
            lastLocalPort = localPort;
            lastHttpsPort = httpsPort;
            return new TailscaleServeResult(true, "https://autark-os.example.ts.net:" + httpsPort, "Private HTTPS link is ready.", List.of("fake tailscale serve " + localPort));
        }
    }

    private static final class FailingTailscaleService extends FakeTailscaleService {
        @Override
        public TailscaleServeResult serveHttps(int localPort, int httpsPort) {
            lastLocalPort = localPort;
            lastHttpsPort = httpsPort;
            return new TailscaleServeResult(false, null, "Sign in to Tailscale before Autark-OS can create the private HTTPS link.", List.of("tailscale serve failed"));
        }
    }
}
