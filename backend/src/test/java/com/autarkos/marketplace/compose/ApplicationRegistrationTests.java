package com.autarkos.marketplace.compose;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.springframework.mock.web.MockHttpServletRequest;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobStep;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;
import com.sun.net.httpserver.HttpServer;
import com.autarkos.activity.ActivityLogService;
import com.autarkos.apps.*;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.host.*;
import com.autarkos.host.HostModels.HostDockerContainer;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.api.InstalledAppsController;
import com.autarkos.marketplace.install.*;
import com.autarkos.marketplace.install.models.RuntimeModels.*;
import com.autarkos.marketplace.runtime.*;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.system.*;
import com.autarkos.testsupport.JpaTestRepositories;

/** Real Flyway SQLite, JPA, HTTP, deployed files, application-state service and serialized API.
 * Only the external daemon observations and side effects are substituted. */
class ApplicationRegistrationTests {
    @TempDir Path root;
    static final String ID = "project-" + "1".repeat(32);
    final DockerInventoryService docker = mock(DockerInventoryService.class);
    final DockerComposeExecutor executor = mock(DockerComposeExecutor.class);
    final SystemCommandRunner commands = mock(SystemCommandRunner.class);
    final RecoveryOperationCoordinator recovery = mock(RecoveryOperationCoordinator.class);
    RuntimeLayout layout;
    InstalledAppRepository repository;
    DockerOwnershipService owner;
    ComposeProjects projects;
    HttpServer server;
    JdbcTemplate sql;
    ApplicationStateService state;
    AutarkOsJobService jobs;
    ApplicationInventoryService inventory;
    int port;

    @BeforeEach void setUp() throws Exception {
        var props = new AutarkOsRuntimeProperties();
        props.setRuntimeRoot(root.toString());
        layout = new RuntimeLayout(props);
        repository = JpaTestRepositories.installedAppRepository(layout);
        var db = new SQLiteDataSource();
        db.setUrl("jdbc:sqlite:" + layout.databasePath());
        sql = new JdbcTemplate(db);
        owner = new DockerOwnershipService(() -> new AutarkOsIdentity("instance", "test", root.toString(),
                "hash", Instant.EPOCH, 1), () -> "test", false);
        projects = new ComposeProjects(layout, owner, docker, executor, commands, mock(TailscaleService.class),
                mock(ProjectVolumes.class), new ProjectRegistry(db));
        var lifecycle = new AppLifecycleService(projects, mock(ProjectBackups.class), repository,
                new AppHealthService(repository, new AppAccessChecker(), mock(ActivityLogService.class), recovery));
        inventory = new ApplicationInventoryService(repository, owner);
        jobs = new AutarkOsJobService(JpaTestRepositories.jobRepository(layout), Runnable::run, false);
        state = new ApplicationStateService(lifecycle, docker, mock(ObservedServiceService.class),
                inventory, jobs);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", request -> {
            request.sendResponseHeaders(200, -1);
            request.close();
        });
        server.start();
        port = server.getAddress().getPort();
        observe("Up");
    }

    private ComposePlan plan(String name) {
        return ComposePlan.build(name, "services: {web: {image: example/web, ports: [80]}}",
                Map.of(), null, "127.0.0.1", i -> port).ownerYaml();
    }

    private void observe(String status) {
        String project = owner.composeProject(ID);
        var labels = Map.of("com.docker.compose.project", project, "com.docker.compose.service", "web");
        var container = new DockerInventorySnapshot.Container(new HostDockerContainer("web", "example/web", status,
                labels, "127.0.0.1:" + port + "->80/tcp", List.of()),
                new DockerResourceClassification(DockerResourceOwnership.OWNED, ID, ID, project));
        when(docker.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance", List.of(container)));
    }

    @AfterEach void close() {
        state.shutdownBackgroundRefreshExecutor();
        server.stop(0);
    }

    private ApplicationView app() {
        var snapshot = state.refreshNowExclusively();
        assertThat(snapshot.stale()).as(snapshot.lastError()).isFalse();
        assertThat(snapshot.applications()).hasSize(1);
        assertThat(snapshot.projects()).containsExactly(snapshot.applications().getFirst().project());
        return snapshot.applications().getFirst();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "{\"template\":\"homebox\"}",
            "{\"name\":\"Custom image\",\"image\":\"example/app:1\",\"webPort\":80}",
            "{\"name\":\"Custom YAML\",\"yaml\":\"services: {worker: {image: example/worker}}\"}"
    })
    void approvedDiscoverJobRegistersExactlyOnceAndIsVisibleWithoutContainers(String request) throws Exception {
        when(docker.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance", List.of()));
        assertThat(state.refreshNowExclusively().applications()).isEmpty();
        var ports = mock(PortAllocator.class);
        when(ports.isAvailable(anyInt(), eq("tcp"))).thenReturn(true);
        var controller = new ComposeController(new ProjectTemplates(), ports, jobs, projects, state,
                mock(BackupSchedule.class), mock(AppTelemetryService.class));
        var body = new MockHttpServletRequest();
        body.setContent(request.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var review = controller.preview(body);
        var approval = new ComposeController.Approval(review.id(), true, review.plan().ownerManaged());
        var queued = controller.install(approval);
        assertThatThrownBy(() -> controller.install(approval)).isInstanceOf(ComposePlan.Invalid.class);
        assertThat(repository.findAllApps()).isEmpty();
        var ok = new DockerComposeResult(0, List.of());
        when(commands.run(any(String[].class))).thenReturn(new SystemCommandRunner.CommandExecutionResult(0, ""));
        when(executor.pull(any(), anyString())).thenReturn(ok);
        when(executor.up(any(), eq(owner.composeProject(review.id())))).thenAnswer(call -> {
            assertThat(repository.findAppById(review.id())).isPresent();
            assertThat(repository.settingsFor(review.id())).isPresent();
            return ok;
        });
        jobs.runQueuedJobsNow();
        assertThat(jobs.findById(queued.jobId()).orElseThrow().status()).isEqualTo("succeeded");
        verify(executor).up(any(), eq(owner.composeProject(review.id())));
        var app = state.snapshot().applications().getFirst();
        assertThat(app.id()).isEqualTo(review.id());
        assertThat(app.project().template()).isEqualTo(review.template());
        assertThat(app.catalogAppId()).isEqualTo(review.template());
        assertThat(app.operation().kind()).isEqualTo("idle");
        assertThat(app.runtime().state()).isEqualTo(ApplicationRuntimeState.STOPPED);
        assertThat(app.runtime().accessRoute().primaryOpenUrl()).isNull();
        assertThat(repository.findAllApps()).hasSize(1);
        assertThat(root.resolve("projects").resolve(app.id()).resolve("project.json")).doesNotExist();
        assertThat(controller.settings(app.id()).yaml()).isEqualTo(review.editableYaml());
    }

    @Test void terminalJobsRefreshControlsAndFailedBackupsDoNotBlockGuardian() throws Exception {
        projects.create(ID, plan("Worker"), null);
        var controller = new ComposeController(new ProjectTemplates(), mock(PortAllocator.class), jobs, projects, state,
                mock(BackupSchedule.class), mock(AppTelemetryService.class));
        assertThat(app().project().status()).isEqualTo("Running");
        when(executor.stop(any(), any())).thenAnswer(call -> {
            observe("Exited (0) 2 seconds ago");
            return new DockerComposeResult(0, List.of());
        });
        var stop = controller.action(ID, "stop");
        assertThat(app().operation().label()).isEqualTo("Pausing");
        jobs.runQueuedJobsNow();
        var stopped = state.snapshot().applications().getFirst();
        assertThat(jobs.findById(stop.jobId()).orElseThrow().status()).isEqualTo("succeeded");
        assertThat(stopped.operation().kind()).isEqualTo("idle");
        assertThat(stopped.availableActions()).extracting(ApplicationAction::id).contains("start");

        sql.update("update installed_apps set installed_at=?, status='Ready'", Instant.now().minusSeconds(1200).toString());
        projects.automaticRepair(projects.current(ID, null), true);
        observe("Up 20 minutes (unhealthy)");
        var backup = jobs.start("backup", ID, List.of(AutarkOsJobStep.pending("backup", "Backup")),
                () -> AutarkOsJobOutcome.failed("Copy failed", List.of()));
        assertThat(app().operation().kind()).isEqualTo("backing_up");
        jobs.runQueuedJobsNow();
        assertThat(jobs.findById(backup.jobId()).orElseThrow().status()).isEqualTo("failed");
        assertThat(state.snapshot().applications().getFirst().operation().kind()).isEqualTo("idle");
        var automation = mock(com.autarkos.automation.AutomationService.class);
        when(automation.recipeEnabled(anyString())).thenReturn(true);
        new AppGuardianService(repository, projects, true, mock(ActivityLogService.class), automation, state, jobs, recovery)
                .inspectAndRepair();
        assertThat(jobs.activeJobs()).singleElement().satisfies(job -> assertThat(job.type()).isEqualTo("repair_app"));
    }

    @Test void registerObserveHideRestartAndDeleteOneCustomInstallation() throws Exception {
        assertThat(state.refreshNow().applications()).isEmpty();
        projects.create(ID, plan("Custom"), null);
        var view = app();
        assertThat(view.managed()).isTrue();
        assertThat(view.hiddenFromHome()).isFalse();
        assertThat(view.launchers()).hasSize(1);
        assertThat(view.runtime().state()).isEqualTo(ApplicationRuntimeState.READY);
        assertThat(view.runtime().accessRoute()).isSameAs(view.project().accessRoute());
        assertThat(view.runtime().accessUrl()).isEqualTo("http://127.0.0.1:" + port);
        assertThat(repository.healthFor(ID).orElseThrow().localAccessStatus()).isEqualTo("reachable");
        assertThat(repository.ownershipFor(ID).orElseThrow().appInstanceId()).isEqualTo(ID);
        assertThat(repository.settingsFor(ID).orElseThrow().lastSuccessfulAccessAt()).isNotNull();
        var api = new InstalledAppsController(new AppReliabilityService(repository), mock(AppTelemetryService.class), state);
        assertThat(api.app(ID)).isSameAs(view.runtime());
        assertThat(api.healthSnapshots().get(ID)).isEqualTo(view.runtime().healthSnapshot());
        assertThat(api.reliabilitySummary().readyApps()).isEqualTo(1);
        var json = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().valueToTree(state.snapshot());
        assertThat(json.has("projects")).isFalse();
        assertThat(json.at("/applications/0/project/accessRoute/primaryOpenUrl").asText()).isEqualTo(view.runtime().accessUrl());
        assertThat(json.toString()).doesNotContain("compose_source", "compose.yaml", "environment:");
        assertThatThrownBy(() -> inventory.setHomeVisibility(ID, "wrong", false)).isInstanceOf(RuntimeException.class);
        inventory.setHomeVisibility(ID, ID, false);
        var registration = projects.current(ID, null);
        projects.automaticRepair(registration, true);
        observe("Exited (0) 2 seconds ago");
        assertThat(app().runtime().state()).isEqualTo(ApplicationRuntimeState.STOPPED);
        assertThat(app().runtime().accessRoute().primaryOpenUrl()).isNull();
        assertThat(app().hiddenFromHome()).isTrue();
        assertThat(app().runtime().settings().autoRepairEnabled()).isTrue();
        inventory.setHomeVisibility(ID, ID, true);
        assertThat(app().hiddenFromHome()).isFalse();
        when(docker.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance", List.of()));
        projects.delete(ID, registration.revision());
        assertThat(state.refreshNow().applications()).isEmpty();
        assertThat(repository.healthFor(ID)).isEmpty();
        assertThat(repository.findAllApps()).isEmpty();
        assertThat(repository.settingsFor(ID)).isEmpty();
        assertThat(repository.activeLaunchers()).isEmpty();
    }

    @Test void databaseFailureDoesNotLeavePartialRegistrationOrChangeDeployedFiles() throws Exception {
        sql.execute("create trigger reject_settings before insert on installed_app_settings begin select raise(abort, 'test'); end");
        assertThatThrownBy(() -> projects.create(ID, plan("Custom"), null)).isInstanceOf(RuntimeException.class);
        assertThat(repository.findAllApps()).isEmpty();
        assertThat(repository.activeLaunchers()).isEmpty();
        assertThat(root.resolve("projects").resolve(ID)).doesNotExist();
        sql.execute("drop trigger reject_settings");
        projects.create(ID, plan("Custom"), null);
        var original = projects.current(ID, null);
        var ok = new DockerComposeResult(0, List.of());
        when(commands.run(any(String[].class))).thenReturn(new SystemCommandRunner.CommandExecutionResult(0, ""));
        when(executor.pull(any(), anyString())).thenReturn(ok);
        when(executor.up(any(), anyString())).thenReturn(ok);
        sql.execute("create trigger reject_edit before update on installed_app_settings begin select raise(abort, 'test'); end");
        var edited = ComposePlan.build("Edited", "services: {web: {image: example/changed, ports: [80]}}",
                Map.of(), null, "127.0.0.1", i -> port).ownerYaml();
        assertThatThrownBy(() -> projects.redeploy(ID, original.revision(), edited)).isInstanceOf(RuntimeException.class);
        assertThat(projects.current(ID, null)).isEqualTo(original);
        verify(executor, times(2)).up(any(), anyString());
    }

    @Test void stoppedOrForeignAppsAreNeverRestartedByRepair() throws Exception {
        projects.create(ID, plan("Custom"), null);
        observe("Exited (0) 2 seconds ago");
        assertThatThrownBy(() -> projects.repair(ID, false)).hasMessageContaining("running");
        sql.update("update installed_apps set autark_os_instance_id='other'");
        assertThatThrownBy(() -> projects.apply(ID, "start")).hasMessageContaining("not registered");
        verifyNoInteractions(executor);
    }

    @Test void filesystemAndDockerAloneNeverCreateARegistration() throws Exception {
        projects.create(ID, plan("Custom"), null);
        sql.update("delete from installed_apps");
        assertThat(state.refreshNowExclusively().applications()).isEmpty();
        assertThatThrownBy(() -> projects.apply(ID, "start")).hasMessageContaining("not registered");
        verifyNoInteractions(executor);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"path", "owner", "identity", "project", "files", "missing", "port"})
    void inconsistentIdentityOrDeploymentBlocksControlsAndKeepsItsPort(String mismatch) throws Exception {
        projects.create(ID, plan("Custom"), "homebox");
        var dir = root.resolve("projects").resolve(ID);
        switch (mismatch) {
            case "path" -> sql.update("update installed_apps set runtime_path='/elsewhere'");
            case "owner" -> sql.update("update installed_apps set autark_os_instance_id='foreign'");
            case "identity" -> sql.update("update installed_apps set app_instance_id='other'");
            case "project" -> sql.update("update installed_apps set compose_project='other'");
            case "files" -> Files.writeString(dir.resolve("compose.yaml"), "changed");
            case "missing" -> Files.delete(dir.resolve(".env"));
            case "port" -> sql.update("update installed_app_settings set access_url='http://127.0.0.1:1'");
        }
        var snapshot = state.refreshNowExclusively();
        assertThat(snapshot.stale()).isFalse();
        assertThat(snapshot.projects()).isEmpty();
        assertThat(snapshot.applications()).singleElement().satisfies(app -> {
            assertThat(app.relationship()).isEqualTo(ApplicationRelationship.BLOCKED);
            assertThat(app.catalogAppId()).isEqualTo("homebox");
            assertThat(app.runtime()).isNull();
            assertThat(app.availableActions()).extracting(ApplicationAction::id).containsExactly("review_existing");
        });
        var controller = new ComposeController(new ProjectTemplates(), mock(PortAllocator.class), jobs, projects, state,
                mock(BackupSchedule.class), mock(AppTelemetryService.class));
        var body = new MockHttpServletRequest();
        body.setContent("{\"template\":\"homebox\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> controller.preview(body)).hasMessageContaining("already queued or present");
        assertThat(projects.reservedPorts()).contains(port);
        assertThatThrownBy(() -> projects.apply(ID, "start")).isInstanceOf(ComposePlan.Invalid.class);
        verifyNoInteractions(executor);
    }

    @Test void healthAndRepairObserveDockerAndIgnorePlannedDowntime() throws Exception {
        projects.create(ID, plan("Custom"), null);
        assertThat(app().runtime().healthSnapshot().status()).isEqualTo("Ready");
        when(recovery.plannedDowntime(ID)).thenReturn(true);
        observe("Exited (0) 2 seconds ago");
        assertThat(app().runtime().state()).isEqualTo(ApplicationRuntimeState.STOPPED);
        assertThat(repository.healthFor(ID).orElseThrow().status()).isEqualTo("Ready");
        when(recovery.plannedDowntime(ID)).thenReturn(false);
        observe("Up 5 minutes (unhealthy)");
        assertThat(app().runtime().healthSnapshot().dockerStatus()).isEqualTo("Unhealthy");
        assertThat(app().availableActions()).extracting(ApplicationAction::id).contains("repair");
        when(executor.restart(any(), anyString())).thenReturn(new DockerComposeResult(0, List.of()));
        projects.repair(ID, false);
        verify(executor).restart(any(), eq(owner.composeProject(ID)));
    }
}
