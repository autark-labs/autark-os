package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

import com.autarkos.fileops.AtomicAppRestore;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.install.DockerComposeExecutor;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.AutarkOsIdentity;
import com.autarkos.system.SystemCommandRunner;
import com.autarkos.system.SystemCommandRunner.CommandExecutionResult;
import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.jobs.AutarkOsJobStep.BackupPause;
import com.autarkos.jobs.AutarkOsJobStep.PausedService;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.testsupport.JpaTestRepositories;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.autarkos.host.HostModels.HostDockerContainer;
import com.autarkos.marketplace.install.DockerResourceOwnership;
import com.autarkos.marketplace.install.models.RuntimeModels.DockerResourceClassification;
import com.autarkos.marketplace.install.models.RuntimeModels.DockerComposeResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProjectBackupTests {
    @TempDir Path root;
    private static final String ID = "project-" + "a".repeat(32);
    private static final String NEW = "project-" + "b".repeat(32);
    private static final String YAML = """
            services:
              app:
                image: example/app
                ports: [80]
                volumes: [data:/data, settings:/etc/app]
                environment: {PASSWORD: '${KEY}', ZONE: private-value}
            volumes: {data: {}, settings: {}}
            """;
    private final ProjectVolumes volumes = mock(ProjectVolumes.class);
    private final DockerComposeExecutor docker = mock(DockerComposeExecutor.class);

    private final DockerInventoryService inventory = mock(DockerInventoryService.class);
    private final SystemCommandRunner commands = mock(SystemCommandRunner.class);
    private final BackupDestinationService destination = mock(BackupDestinationService.class);
    private ComposeProjects projects;
    private ProjectBackups backups;
    private final AutarkOsJobService jobService = mock(AutarkOsJobService.class);
    private String project;
    private Path item;
    private Path env;
    private boolean running;
    private boolean failRestoreStart;

    @BeforeEach
    void setUp() throws IOException {
        var layout = mock(RuntimeLayout.class);
        when(layout.runtimeRoot()).thenReturn(root);
        when(destination.readableRoot()).thenReturn(root.resolve("backups"));
        when(destination.activeRoot()).thenReturn(root.resolve("backups"));
        var identity = new AutarkOsIdentity("instance", "test", root.toString(), "hash", Instant.now(), 1);
        var owner = new DockerOwnershipService(() -> identity, () -> "test", false);
        project = owner.composeProject(ID);
        var labels = Map.of("com.docker.compose.project", project, "com.docker.compose.service", "app");
        var app = new DockerInventorySnapshot.Container(
                new HostDockerContainer("app", "example/app", "Up", labels, "", List.of()),
                new DockerResourceClassification(DockerResourceOwnership.OWNED, ID, ID, project));
        when(inventory.requireFresh()).thenAnswer(i -> DockerInventorySnapshot.available(Instant.now(), "instance",
                running ? List.of(app) : List.of()));
        when(docker.stop(any(), eq(project))).thenAnswer(i -> {
            running = false;
            return new DockerComposeResult(0, List.of());
        });
        when(commands.run(anyList(), any(), anyString(), anyString())).thenAnswer(i -> {
            List<String> cmd = i.getArgument(0);
            running = !(failRestoreStart && cmd.contains("--no-deps"));
            failRestoreStart = false;
            return new CommandExecutionResult(running ? 0 : 1, "");
        });
        projects = new ComposeProjects(layout, owner, inventory, docker, commands, null, volumes, RegistryFixture.open(root));
        backups = new ProjectBackups(projects, volumes, layout, destination, jobService, new RecoveryOperationCoordinator());
        var plan = ComposePlan.build("Vaultwarden", YAML, Map.of(), null, "192.168.1.44", ignored -> 18080);
        projects.create(ID, plan, "example");
        env = root.resolve("projects/" + ID + "/.env");
        var original = folders("original");
        when(volumes.open(ID, plan.volumes(), null)).thenReturn(original);
        item = Files.createDirectories(original.get("data").resolve("photos")).resolve("item");
        Files.writeString(item, "old data");
    }

    private Map<String, Path> folders(String base) throws IOException {
        return Map.of("data", Files.createDirectories(root.resolve(base + "/data")),
                "settings", Files.createDirectories(root.resolve(base + "/settings")));
    }

    @Test
    void apiQueuesNativeWorkAndRequiresConfirmationForDestructiveActions() throws Exception {
        var state = mock(ApplicationStateService.class);
        var snapshot = new ApplicationState(projects.views(inventory.requireFresh()).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), Instant.now());
        when(state.snapshot()).thenReturn(snapshot);
        var settings = new AutarkOsRuntimeProperties();
        settings.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(settings);
        var jobs = new AutarkOsJobService(JpaTestRepositories.jobRepository(layout), Runnable::run, false);
        var runner = new ProjectBackupJobs(new RecoveryOperationCoordinator(), jobs, state);
        backups = new ProjectBackups(projects, volumes, layout, destination, jobs, runner.recovery());
        var complete = new CompleteBackups(backups, projects, JpaTestRepositories.defaultProjectSettings(), runner);
        var schedule = new BackupSchedule(JpaTestRepositories.projectSettingsRepository(layout), backups, destination, runner, complete);
        var controller = new ProjectBackupController(backups, schedule, runner, state, mock(ComposeController.class), complete);
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(post("/api/backups/projects/" + ID).contentType("application/json").content("{}")).andExpect(status().isOk());
        assertThat(backups.list()).isEmpty();
        jobs.runQueuedJobsNow();
        String json = mvc.perform(get("/api/backups")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json).contains("Vaultwarden", ID, "\"created\":\"").doesNotContain("checksum", "env", "private-value", "AUTARK_GENERATED");
        String path = "/api/backups/" + backups.list().getFirst().id();
        mvc.perform(post(path + "/restore").contentType("application/json").content("{\"replace\":true}")).andExpect(status().isBadRequest());
        mvc.perform(delete(path).param("confirmed", "false")).andExpect(status().isBadRequest());
        assertThat(jobs.list()).hasSize(1);
        Files.writeString(item, "newer data");
        mvc.perform(post(path + "/restore").contentType("application/json")
                .content("{\"replace\":true,\"confirmed\":true}")).andExpect(status().isOk());
        jobs.runQueuedJobsNow();
        assertThat(Files.readString(item)).isEqualTo("old data");
        mvc.perform(delete(path).param("confirmed", "true")).andExpect(status().isOk());
        jobs.runQueuedJobsNow();
        assertThat(backups.list()).hasSize(1);
        assertThat(jobs.list()).hasSize(3).allMatch(job -> "succeeded".equals(job.status()));

        when(destination.current()).thenReturn(new com.autarkos.backups.BackupModels.BackupDestination(
                "internal", "ready", root.toString(), "/", "local", "ext4", true, true, 1L << 30,
                false, "Ready", "", Instant.now()));
        var request = """
                {"plan":{"enabled":true,"complete":false,"projectIds":["%s"],"frequency":"daily","time":"02:15",
                  "weekday":1,"zone":"UTC","retention":"count","limit":1}}
                """;
        mvc.perform(put("/api/backups/schedule").contentType("application/json").content(request.formatted(NEW)))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/backups/schedule").contentType("application/json").content(request.formatted(ID)))
                .andExpect(status().isOk());
        var due = schedule.view().nextRun();
        mvc.perform(get("/api/backups/schedule")).andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.nextRun").value(due.toString()));
        running = true;
        schedule.dispatch(due);
        jobs.runQueuedJobsNow();
        assertThat(running).isTrue();
        assertThat(backups.list()).hasSize(2).filteredOn(ProjectBackups.Copy::scheduled).hasSize(1);
        assertThat(jobs.list()).hasSize(4).allMatch(job -> "succeeded".equals(job.status()));

        when(state.refreshNowExclusively()).thenReturn(snapshot);
        mvc.perform(post("/api/backups/sets").contentType("application/json").content("{}")).andExpect(status().isOk());
        assertThatThrownBy(() -> jobs.start("stop_app", ID, List.of(), () -> null))
                .isInstanceOf(com.autarkos.jobs.JobConflictException.class);
        jobs.runQueuedJobsNow();
        var set = complete.list().getFirst();
        assertThat(set.complete()).isTrue();
        String body = mvc.perform(get("/api/backups/sets")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("Vaultwarden", set.members().getFirst().copyId()).doesNotContain("private-value", "timeZone", "env");
        String setPath = "/api/backups/sets/" + set.id();
        mvc.perform(post(setPath + "/restore").contentType("application/json").content("{\"confirmed\":false}"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete(setPath).param("confirmed", "false")).andExpect(status().isBadRequest());
        var all = new BackupSchedule.Plan(true, List.of(), BackupSchedule.Frequency.daily, "02:00", 1, "UTC",
                BackupSchedule.Retention.all, 1, true);
        var next = schedule.configure(new BackupSchedule.Update(all, null), due).nextRun();
        schedule.dispatch(next);
        schedule.dispatch(next);
        jobs.runQueuedJobsNow();
        assertThat(complete.list()).hasSize(2).filteredOn(CompleteBackups.View::scheduled).hasSize(1);
    }

    @Test
    void completeBackupUsesExactAppCopiesAndRecoversOnFreshInstallation() throws Exception {
        var state = mock(ApplicationStateService.class);
        var runner = new ProjectBackupJobs(new RecoveryOperationCoordinator(), mock(AutarkOsJobService.class), state);
        var settings = JpaTestRepositories.defaultProjectSettings();
        var sets = new CompleteBackups(backups, projects, settings, runner);
        var plan = new BackupSchedule.Plan(true, List.of(ID), BackupSchedule.Frequency.daily, "02:00", 1,
                "UTC", BackupSchedule.Retention.all, 1, false);
        projects.create(NEW, ComposePlan.build("Homebox", "services: {web: {image: example/web, ports: [80]}}",
                Map.of(), null, "127.0.0.1", ignored -> 18081), "homebox");
        running = true;
        var snapshot = new ApplicationState(projects.views(inventory.requireFresh()).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), Instant.now());
        var hidden = spy(snapshot.applications().stream().filter(app -> ID.equals(app.id())).findFirst().orElseThrow());
        var runtime = spy(hidden.runtime());
        var preferences = mock(com.autarkos.marketplace.install.models.InstallModels.InstallSettings.class);
        when(preferences.autoRepairEnabled()).thenReturn(true);
        when(runtime.settings()).thenReturn(preferences);
        when(hidden.runtime()).thenReturn(runtime);
        when(hidden.hiddenFromHome()).thenReturn(true);
        when(state.refreshNowExclusively()).thenReturn(new ApplicationState(snapshot.applications().stream()
                .map(app -> ID.equals(app.id()) ? hidden : app).toList(), Instant.now()));
        String keys = Files.readString(env);
        sets.create(plan, false);
        assertThat(running).isTrue();
        var saved = sets.list().getFirst();
        assertThat(saved.complete()).isTrue();
        assertThat(saved.members()).hasSize(2).extracting(CompleteBackups.Member::copyId)
                .containsExactlyInAnyOrderElementsOf(backups.list().stream().map(ProjectBackups.Copy::id).toList());
        assertThatThrownBy(() -> sets.restore(saved.id(), mock(BackupSchedule.class), p -> p))
                .isInstanceOf(ComposePlan.Invalid.class).hasMessageContaining("clean installation");

        var freshLayout = mock(RuntimeLayout.class);
        var freshRoot = Files.createDirectory(root.resolve("fresh"));
        when(freshLayout.runtimeRoot()).thenReturn(freshRoot);
        var identity = new AutarkOsIdentity("new-server", "new", freshRoot.toString(), "hash", Instant.now(), 1);
        var owner = new DockerOwnershipService(() -> identity, () -> "new", false);
        var freshProjects = new ComposeProjects(freshLayout, owner, inventory, docker, commands, null, volumes, RegistryFixture.open(freshRoot));
        var freshCopies = new ProjectBackups(freshProjects, volumes, freshLayout, destination, runner.jobs(), runner.recovery());
        var freshSettings = mock(com.autarkos.system.ProjectSettingsService.class);
        var freshSets = new CompleteBackups(freshCopies, freshProjects, freshSettings, runner);
        var schedule = mock(BackupSchedule.class);
        when(state.refreshNowExclusively()).thenReturn(new ApplicationState(List.of(), Instant.now()));
        var target = folders("fresh-volumes");
        when(volumes.open(eq(ID), eq(target.keySet()), anyString())).thenReturn(target);
        running = false;
        when(commands.run(any(String[].class))).thenReturn(new CommandExecutionResult(0, ""));
        when(docker.pull(any(), anyString())).thenReturn(new DockerComposeResult(0, List.of()));
        when(docker.up(any(), anyString())).thenReturn(new DockerComposeResult(0, List.of()));
        try (var host = mockStatic(com.autarkos.network.HostAddress.class)) {
            host.when(com.autarkos.network.HostAddress::lanAddress).thenReturn("192.168.1.88");
            assertThatThrownBy(() -> freshSets.restore(saved.id(), schedule, p -> {
                if (p == 18081) throw new ComposePlan.Invalid("Port conflict");
                return p;
            })).hasMessage("Port conflict");
            assertThat(freshProjects.registeredIds()).isEmpty();
            // A same-length change in the last member must block the whole restore before the first write.
            Path last = backups.folder(false).resolve(saved.members().getLast().copyId()).resolve("data.tar");
            byte[] intact = Files.readAllBytes(last);
            byte[] damaged = intact.clone();
            damaged[damaged.length - 1] ^= 1;
            Files.write(last, damaged);
            assertThatThrownBy(() -> freshSets.restore(saved.id(), schedule, p -> p)).hasMessageContaining("damaged");
            assertThat(freshProjects.registeredIds()).isEmpty();
            verify(volumes, never()).open(anyString(), anySet(), anyString());
            verifyNoInteractions(freshSettings, schedule);
            Files.write(last, intact);
            freshSets.restore(saved.id(), schedule, p -> p);
        }
        var restored = freshProjects.current(ID, null);
        assertThat(restored.instance()).isEqualTo("new-server");
        var source = new org.sqlite.SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + freshRoot.resolve("autark-os.db"));
        var db = new org.springframework.jdbc.core.JdbcTemplate(source);
        assertThat(db.queryForList("select app_id from app_launchers", String.class)).containsExactly(NEW);
        assertThat(db.queryForList("select app_id from installed_app_settings where auto_repair_enabled=1", String.class))
                .containsExactly(ID);
        assertThat(restored.template()).isEqualTo("example");
        assertThat(restored.plan().yaml()).contains("192.168.1.88:18080:80", "private-value");
        assertThat(freshProjects.current(NEW, null).plan().yaml()).contains("127.0.0.1:18081:80");
        assertThat(Files.readString(freshRoot.resolve("projects/" + ID + "/.env"))).isEqualTo(keys);
        assertThat(Files.readString(target.get("data").resolve("photos/item"))).isEqualTo("old data");
        verify(docker).up(any(), eq(owner.composeProject(ID)));
        verify(docker, never()).up(any(), eq(owner.composeProject(NEW)));
        verify(freshSettings).update(settings.current());
        verify(schedule).restore(eq(plan), any());
        backups.delete(saved.members().getFirst().copyId());
        assertThat(sets.list().getFirst().complete()).isFalse();
        assertThat(backups.list()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"capacity", "second app", "interruption", "partial receipt", "schedule"})
    void failedCompleteRestoreLeavesCleanInstallationForRetry(String failure) throws Exception {
        projects.create(NEW, ComposePlan.build("Second", YAML, Map.of(), null, "127.0.0.1", ignored -> 18082), null);
        var other = folders("second");
        Files.writeString(other.get("data").resolve("item"), "second app");
        when(volumes.open(NEW, other.keySet(), null)).thenReturn(other);
        var state = mock(ApplicationStateService.class);
        var runner = new ProjectBackupJobs(new RecoveryOperationCoordinator(), jobService, state);
        var apps = projects.views(inventory.requireFresh()).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList();
        when(state.refreshNowExclusively()).thenReturn(new ApplicationState(apps, Instant.now()));
        var sets = new CompleteBackups(backups, projects, JpaTestRepositories.defaultProjectSettings(), runner);
        var plan = new BackupSchedule.Plan(true, List.of(ID), BackupSchedule.Frequency.daily, "02:00", 1,
                "UTC", BackupSchedule.Retention.all, 1, false);
        sets.create(plan, false);
        var set = sets.list().getFirst();
        var first = set.members().getFirst().app().id();
        var second = set.members().getLast().app().id();
        var fresh = Files.createDirectory(root.resolve("clean"));
        var layout = mock(RuntimeLayout.class);
        when(layout.runtimeRoot()).thenReturn(fresh);
        var owner = new DockerOwnershipService(() -> new AutarkOsIdentity("other", "other", fresh.toString(), "hash", Instant.now(), 1), () -> "other", false);
        when(state.refreshNowExclusively()).thenReturn(new ApplicationState(List.of(), Instant.now()));
        var settings = mock(com.autarkos.system.ProjectSettingsService.class);
        var schedule = mock(BackupSchedule.class);
        var targets = new HashMap<String, Map<String, Path>>();
        var tokens = new HashMap<String, String>();
        long total = backups.list().stream().mapToLong(ProjectBackups.Copy::bytes).sum();
        if (failure.equals("capacity")) {
            doThrow(new ComposePlan.Invalid("Drive full")).doNothing().when(volumes)
                    .requireCapacity(eq(fresh.resolve("projects")), longThat(bytes -> bytes > 0), eq(total));
        }
        if (failure.equals("schedule")) {
            doThrow(new IOException("Schedule write failed")).doNothing().when(schedule).restore(any(), any());
        }
        var retry = new java.util.concurrent.atomic.AtomicBoolean();
        when(volumes.open(anyString(), anySet(), anyString())).thenAnswer(call -> {
            String id = call.getArgument(0);
            if (!retry.get() && second.equals(id)) {
                if (failure.equals("second app")) throw new IOException("Write failed");
                if (failure.equals("interruption") || failure.equals("partial receipt")) throw new AssertionError("Power lost");
            }
            assertThat(tokens).doesNotContainKey(id);
            tokens.put(id, call.getArgument(2));
            var target = folders("retry-" + retry.get() + "/" + id);
            targets.put(id, target);
            return target;
        });
        doAnswer(call -> {
            tokens.remove((String) call.getArgument(0), (String) call.getArgument(2));
            return null;
        }).when(volumes).discardNew(anyString(), anySet(), anyString());
        try (var host = mockStatic(com.autarkos.network.HostAddress.class)) {
            host.when(com.autarkos.network.HostAddress::lanAddress).thenReturn("192.168.1.88");
            java.util.function.Supplier<ComposeProjects> reopen = () -> new ComposeProjects(layout, owner, inventory,
                    docker, commands, null, volumes, RegistryFixture.open(fresh));
            var clean = reopen.get();
            var copies = new ProjectBackups(clean, volumes, layout, destination, jobService, runner.recovery());
            var restore = new CompleteBackups(copies, clean, settings, runner);
            assertThatThrownBy(() -> restore.restore(set.id(), schedule, port -> port)).hasMessageContaining(switch (failure) {
                case "capacity" -> "Drive full";
                case "second app" -> "Write failed";
                case "interruption", "partial receipt" -> "Power lost";
                default -> "Schedule write failed";
            });
            assertThat(clean.registeredIds()).isEmpty();
            if (failure.equals("capacity")) verify(volumes, never()).open(anyString(), anySet(), anyString());
            if (failure.equals("interruption") || failure.equals("partial receipt")) {
                assertThat(tokens).containsOnlyKeys(first);
                String receipt = ".restore-" + tokens.get(first);
                var staged = fresh.resolve("projects").resolve(receipt + "-" + first);
                if (failure.equals("partial receipt")) {
                    Files.delete(staged.resolve(receipt));
                    Files.writeString(staged.resolve(".receipt.part"), "123");
                } else {
                    var unrelated = Files.writeString(staged.resolve("keep"), "unrelated data");
                    assertThatThrownBy(() -> restore.restore(set.id(), schedule, port -> port))
                            .hasMessageContaining("Restored files changed");
                    assertThat(unrelated).hasContent("unrelated data");
                    assertThat(staged.resolve(".env")).isRegularFile();
                    Files.delete(unrelated);
                }
            } else {
                assertThat(tokens).isEmpty();
                assertThat(fresh.resolve("projects")).isEmptyDirectory();
            }
            if (!failure.equals("schedule")) verifyNoInteractions(schedule, settings);
            clearInvocations(schedule, settings);
            retry.set(true);
            var restarted = reopen.get();
            var saved = new ProjectBackups(restarted, volumes, layout, destination, jobService, runner.recovery());
            new CompleteBackups(saved, restarted, settings, runner).restore(set.id(), schedule, port -> port);
            assertThat(restarted.registeredIds()).containsExactlyInAnyOrder(ID, NEW);
            assertThat(restarted.current(ID, null).plan().address()).isEqualTo("192.168.1.88");
            assertThat(restarted.current(NEW, null).plan().address()).isEqualTo("127.0.0.1");
            verify(schedule).restore(eq(plan), any());
            verify(settings).update(any());
        }
        assertThat(targets.get(ID).get("data").resolve("photos/item")).hasContent("old data");
        assertThat(targets.get(NEW).get("data").resolve("item")).hasContent("second app");
    }

    @Test
    void failedMemberKeepsTheOtherCopyAndScheduledRetentionPreservesManualSets() throws Exception {
        var state = mock(ApplicationStateService.class);
        var runner = new ProjectBackupJobs(new RecoveryOperationCoordinator(), mock(AutarkOsJobService.class), state);
        var sets = new CompleteBackups(backups, projects, JpaTestRepositories.defaultProjectSettings(), runner);
        projects.create(NEW, ComposePlan.build("Example", "services: {web: {image: example/web}}",
                Map.of(), null, "127.0.0.1", ignored -> 0), null);
        var snapshot = new ApplicationState(projects.views(inventory.requireFresh()).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), Instant.now());
        when(state.refreshNowExclusively()).thenReturn(snapshot);
        var plan = new BackupSchedule.Plan(true, List.of(), BackupSchedule.Frequency.daily, "03:00", 1,
                "UTC", BackupSchedule.Retention.count, 1, true);
        sets.create(plan, false);
        var manual = sets.list().getFirst();
        sets.create(plan, true);
        sets.create(plan, true);
        assertThat(sets.list()).hasSize(2).contains(manual);
        backups.scheduledBackup(ID, BackupSchedule.Retention.count, 1);
        backups.scheduledBackup(ID, BackupSchedule.Retention.count, 1);
        assertThat(sets.list()).allMatch(CompleteBackups.View::complete);
        Files.delete(env);
        assertThatThrownBy(() -> sets.create(plan, true)).hasMessageContaining("Incomplete backup");
        var partial = sets.list().getFirst();
        assertThat(partial.complete()).isFalse();
        assertThat(sets.list()).hasSize(3);
        assertThatThrownBy(() -> sets.restore(partial.id(), mock(BackupSchedule.class), p -> p))
                .hasMessageContaining("incomplete");
        var member = partial.members().stream().filter(m -> m.copyId() != null).findFirst().orElseThrow();
        String target = "project-" + "d".repeat(32);
        backups.restore(member.copyId(), target, false, () -> 0);
        assertThat(projects.current(target, null).plan().name()).isEqualTo("Example (restored)");
        sets.delete(partial.id());
        assertThat(sets.list()).hasSize(2).contains(manual);
        assertThat(backups.list()).hasSize(5);
    }

    @Test
    void retentionOnlyPrunesScheduledCopiesAfterSuccess() throws Exception {
        backups.backup(ID);
        var manual = backups.list().getFirst();
        backups.restore(manual.id(), ID, true, () -> 1234);
        var protectedCopies = backups.list();
        assertThat(protectedCopies).hasSize(2).noneMatch(ProjectBackups.Copy::scheduled);
        for (int i = 0; i < 3; i++) backups.scheduledBackup(ID, BackupSchedule.Retention.all, 1);
        assertThat(backups.list()).hasSize(5);
        backups.scheduledBackup(ID, BackupSchedule.Retention.count, 2);
        assertThat(backups.list()).hasSize(4).containsAll(protectedCopies);
        var aged = backups.list().getFirst();
        var index = root.resolve("backups/projects/" + aged.id() + "/index.json");
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var data = json.readTree(index.toFile());
        ((com.fasterxml.jackson.databind.node.ObjectNode)data.get("copy")).put("created", "2000-01-01T00:00:00Z");
        json.writeValue(index.toFile(), data);
        backups.scheduledBackup(ID, BackupSchedule.Retention.days, 7);
        assertThat(backups.list()).hasSize(4).containsAll(protectedCopies).noneMatch(c -> c.id().equals(aged.id()));
        var saved = backups.list();
        Files.delete(env);
        assertThatThrownBy(() -> backups.scheduledBackup(ID, BackupSchedule.Retention.count, 1)).isInstanceOf(Exception.class);
        assertThat(backups.list()).isEqualTo(saved);
    }

    @Test
    void thirtyDistinctCopiesSurviveUninstallAndRestoreAnyVersionWithoutLiveFiles() throws Exception {
        String key = Files.readString(env);
        for (int i = 0; i < 30; i++) {
            Files.writeString(item, "record " + i);
            backups.backup(ID);
        }
        var history = backups.list();
        assertThat(history).hasSize(30).extracting(ProjectBackups.Copy::id).doesNotHaveDuplicates();
        assertThat(history).isSortedAccordingTo(Comparator.comparing(ProjectBackups.Copy::created).reversed());
        projects.delete(ID, projects.current(ID, null).revision());
        assertThat(env).doesNotExist();
        assertThat(backups.list()).hasSize(30);
        backups.delete(history.getFirst().id());
        assertThat(backups.list()).hasSize(29);
        var target = folders("new");
        when(volumes.open(eq(NEW), eq(target.keySet()), anyString())).thenReturn(target);
        backups.restore(history.getLast().id(), NEW, false, () -> 19080);
        assertThat(projects.current(NEW, null).plan().name()).isEqualTo("Vaultwarden (restored)");
        assertThat(projects.current(NEW, null).plan().yaml()).contains("127.0.0.1:19080:80", "private-value");
        assertThat(Files.readString(root.resolve("projects/" + NEW + "/.env"))).isEqualTo(key);
        assertThat(Files.readString(target.get("data").resolve("photos/item"))).isEqualTo("record 0");
        assertThat(target.get("settings")).isEmptyDirectory();
        assertThatThrownBy(() -> backups.delete("../projects")).isInstanceOf(ComposePlan.Invalid.class);
        verifyNoInteractions(docker, commands);
    }

    @Test
    void inPlaceRestoresSettingsAndVolumesAndTakesIndependentSafetyCopy() throws Exception {
        backups.backup(ID);
        String point = backups.list().getFirst().id();
        String key = Files.readString(env);
        var before = projects.current(ID, null);
        projects.delete(ID, before.revision());
        var changed = ComposePlan.build("Edited", YAML.replace("private-value", "later"),
                Map.of(), null, "127.0.0.1", ignored -> 19222);
        projects.create(ID, changed, "example");
        String nextKey = Files.readString(env);
        Files.writeString(item, "new data");
        Files.writeString(item.resolveSibling("new"), "after");
        backups.restore(point, ID, true, () -> 0);
        assertThat(Files.readString(item)).isEqualTo("old data");
        assertThat(item.resolveSibling("new")).doesNotExist();
        assertThat(Files.readString(env)).isEqualTo(key);
        assertThat(projects.current(ID, null).plan().yaml()).contains("127.0.0.1:19222:80", "private-value");
        assertThat(backups.list()).hasSize(2);
        backups.restore(backups.list().getFirst().id(), ID, true, () -> 0);
        assertThat(Files.readString(item)).isEqualTo("new data");
        assertThat(Files.readString(env)).isEqualTo(nextKey);
        assertThat(Files.readString(item.resolveSibling("new"))).isEqualTo("after");
        verifyNoInteractions(docker, commands);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "short", "link", "index", "blank", "no-date", "no-checksum", "no-project"})
    void brokenCopyNeverCountsAsCoverageOrHidesAHealthyCopy(String fault) throws Exception {
        backups.backup(ID);
        var broken = backups.list().getFirst();
        Path dir = backups.folder(false).resolve(broken.id());
        Path archive = dir.resolve("data.tar");
        Path index = dir.resolve("index.json");
        switch (fault) {
            case "missing" -> Files.delete(archive);
            case "short" -> Files.writeString(archive, "partial");
            case "link" -> Files.createSymbolicLink(archive, Files.move(archive, dir.resolve("other")));
            case "index" -> Files.writeString(index, "{");
            case "blank" -> Files.writeString(index, "null");
            default -> {
                var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                var record = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(index.toFile());
                if (fault.equals("no-checksum")) record.remove("checksum");
                else ((com.fasterxml.jackson.databind.node.ObjectNode) record.get("copy"))
                        .remove(fault.equals("no-date") ? "created" : "projectId");
                mapper.writeValue(index.toFile(), record);
            }
        }
        assertThat(backups.list()).isEmpty();
        assertThatThrownBy(() -> backups.restore(broken.id(), ID, true, () -> 0)).isInstanceOf(ComposePlan.Invalid.class);
        assertThatThrownBy(() -> backups.delete(broken.id())).isInstanceOf(ComposePlan.Invalid.class);
        assertThat(index).exists();
        backups.backup(ID);
        var remaining = backups.list();
        assertThat(remaining).hasSize(1).doesNotContain(broken);
        var restored = folders("recovered");
        when(volumes.open(eq(NEW), eq(restored.keySet()), anyString())).thenReturn(restored);
        backups.restore(remaining.getFirst().id(), NEW, false, () -> 18083);
        assertThat(restored.get("data").resolve("photos/item")).hasContent("old data");
    }

    @Test
    void partialListingsRetainHealthyCopiesAndSetsWithoutDisclosingBadRecords() throws Exception {
        var state = mock(ApplicationStateService.class);
        var runner = new ProjectBackupJobs(new RecoveryOperationCoordinator(), jobService, state);
        var apps = projects.views(inventory.requireFresh()).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList();
        when(state.refreshNowExclusively()).thenReturn(new ApplicationState(apps, Instant.now()));
        var sets = new CompleteBackups(backups, projects, JpaTestRepositories.defaultProjectSettings(), runner);
        var mvc = MockMvcBuilders.standaloneSetup(new ProjectBackupController(backups, mock(BackupSchedule.class),
                runner, state, mock(ComposeController.class), sets)).build();
        var plan = new BackupSchedule.Plan(true, List.of(), BackupSchedule.Frequency.daily, "02:00", 1,
                "UTC", BackupSchedule.Retention.count, 2, true);
        sets.create(plan, true);
        var healthy = sets.list().getFirst();
        sets.create(plan, true);
        var damaged = sets.list().getFirst();
        Path base = backups.folder(false);
        Path badCopy = base.resolve(damaged.members().getFirst().copyId());
        Files.writeString(badCopy.resolve("data.tar"), "partial");
        Path badIndex = Files.createDirectory(base.resolve("e".repeat(32))).resolve("index.json");
        Files.writeString(badIndex, "{\"private-value\":");
        Path badSet = Files.writeString(base.resolve("f".repeat(32) + ".set.json"), "{");
        Files.writeString(base.resolve("d".repeat(32) + ".set.json"), "null");
        Files.writeString(base.resolve("c".repeat(32) + ".set.json"), "{\"id\":\"" + "c".repeat(32) + "\",\"settings\":{}}");
        var copies = mvc.perform(get("/api/backups")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(copies.getContentAsString()).contains(healthy.members().getFirst().copyId())
                .doesNotContain("private-value", damaged.id(), "checksum");
        assertThat(copies.getHeader("X-Autark-Unavailable")).isEqualTo("2");
        var response = mvc.perform(get("/api/backups/sets")).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsString()).contains(healthy.id(), damaged.id(), "Copy missing")
                .doesNotContain("private-value", "checksum");
        assertThat(response.getHeader("X-Autark-Unavailable")).isEqualTo("3");
        assertThatThrownBy(() -> sets.restore(damaged.id(), mock(BackupSchedule.class), p -> p))
                .hasMessageContaining("incomplete");
        sets.create(plan, true);
        assertThat(sets.list()).filteredOn(CompleteBackups.View::complete).hasSize(2).contains(healthy);
        assertThat(sets.list()).filteredOn(s -> !s.complete()).extracting(CompleteBackups.View::id).containsExactly(damaged.id());
        assertThat(badIndex).exists();
        assertThat(badSet).exists();
        assertThat(badCopy.resolve("data.tar")).hasContent("partial");
        when(destination.readableRoot()).thenThrow(new IllegalStateException("Drive offline"));
        assertThatThrownBy(backups::list).hasMessage("Drive offline");
        assertThatThrownBy(sets::list).hasMessage("Drive offline");
    }

    @Test
    void corruptionBlocksReplacementBeforeDowntimeOrLiveChanges() throws Exception {
        backups.backup(ID);
        String point = backups.list().getFirst().id();
        Files.writeString(item, "new data");
        Path file = root.resolve("backups/projects/" + point + "/data.tar");
        byte[] data = Files.readAllBytes(file);
        data[data.length - 1] ^= 1;
        Files.write(file, data);
        running = true;
        assertThatThrownBy(() -> backups.restore(point, ID, true, () -> 0)).hasMessageContaining("damaged");
        assertThat(Files.readString(item)).isEqualTo("new data");
        verifyNoInteractions(docker, commands);
    }

    @Test
    void copyFailureResumesRunningAppWithoutOverwritingEarlierCopy() throws Exception {
        running = true;
        backups.backup(ID);
        assertThat(running).isTrue();
        var previous = backups.list();
        Files.createSymbolicLink(item.resolveSibling("link"), root);
        assertThatThrownBy(() -> backups.backup(ID)).hasMessageContaining("links");
        assertThat(backups.list()).isEqualTo(previous);
        assertThat(running).isTrue();
        verify(docker, times(2)).stop(any(), any());
    }

    @Test
    void savedCopyIsAvailableEvenIfServiceCannotResume() throws Exception {
        running = true;
        doReturn(new CommandExecutionResult(1, "private")).when(commands).run(anyList(), any(), anyString(), anyString());
        assertThatThrownBy(() -> backups.backup(ID)).hasMessageContaining("Backup saved").hasMessageNotContaining("private");
        assertThat(backups.list()).hasSize(1);
    }

    @Test
    void destinationFailureLeavesServiceUntouched() {
        when(destination.activeRoot()).thenThrow(new IllegalStateException("Low space"));
        running = true;
        assertThatThrownBy(() -> backups.backup(ID)).hasMessageContaining("Low space");
        assertThat(running).isTrue();
        verifyNoInteractions(docker, commands, volumes);
    }

    @Test
    void failureToSaveRestartDetailsPreventsDowntime() {
        running = true;
        doThrow(new IllegalStateException("Disk full")).when(jobService).recordBackupPause(any());
        assertThatThrownBy(() -> backups.backup(ID)).hasMessage("Disk full");
        assertThat(running).isTrue();
        verifyNoInteractions(docker, commands, volumes);
    }

    private DockerInventorySnapshot.Container service(String name, String status, Instant started, DockerResourceOwnership ownership) {
        var labels = Map.of("com.docker.compose.project", project, "com.docker.compose.service", name);
        return new DockerInventorySnapshot.Container(
                new HostDockerContainer("container-" + name, "example/app", status, labels, "", List.of(), started),
                new DockerResourceClassification(ownership, ID, ID, project));
    }

    private String reconcile(String step, BackupPause pause) throws Exception {
        var settings = new AutarkOsRuntimeProperties();
        settings.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(settings);
        var repository = JpaTestRepositories.jobRepository(layout);
        var initial = new AutarkOsJobService(repository, Runnable::run, false);
        String subject = step.equals("complete-backup") ? AutarkOsJobService.ALL_PROJECTS : ID;
        var job = initial.start("backup", subject, List.of(AutarkOsJobStep.pending(step, "Copy")), () -> {
            initial.recordBackupPause(pause);
            // A due schedule may already be copying when ApplicationReadyEvent is delivered.
            initial.reconcileInterruptedJobs();
            assertThat(initial.findById(initial.executingJobId()).orElseThrow().status()).isEqualTo("running");
            throw new AssertionError("Simulated process exit");
        });
        assertThatThrownBy(initial::runQueuedJobsNow).hasMessage("Simulated process exit");
        var active = initial.findById(job.jobId()).orElseThrow();
        assertThat(active.steps().getFirst().backupPause()).isEqualTo(pause);
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().writeValueAsString(active))
                .doesNotContain("backupPause", "container-app", pause.stagingName());
        var restarted = new AutarkOsJobService(repository, Runnable::run, false);
        new ProjectBackups(projects, volumes, layout, destination, restarted, new RecoveryOperationCoordinator());
        restarted.reconcileInterruptedJobs();
        restarted.reconcileInterruptedJobs();
        var result = restarted.findById(job.jobId()).orElseThrow();
        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.steps().getFirst().backupPause()).isNull();
        return result.error().message();
    }

    @ParameterizedTest
    @ValueSource(strings = {"backup", "scheduled-backup", "complete-backup"})
    void interruptedCopyResumesOnlyPreviouslyRunningContainersAndRemovesOnlyItsOwnFiles(String step) throws Exception {
        var started = Instant.parse("2026-12-29T12:34:56.123456789Z");
        var idle = service("worker", "Exited (0)", started, DockerResourceOwnership.OWNED);
        var up = service("app", "Up", started, DockerResourceOwnership.OWNED);
        var down = service("app", "Exited (0)", started, DockerResourceOwnership.OWNED);
        running = true;
        when(inventory.requireFresh()).thenAnswer(i -> DockerInventorySnapshot.available(Instant.now(), "instance",
                List.of(running ? up : down, idle)));
        var pause = projects.new Pause(ID);
        running = false;
        var base = backups.folder(true);
        var staged = Files.createTempDirectory(base, ".create-");
        Files.writeString(staged.resolve("data.tar"), "partial");
        var unrelated = Files.writeString(Files.createTempDirectory(base, ".create-").resolve("data.tar"), "other");
        var saved = new BackupPause(ID, "Vaultwarden", pause.saved.revision(), pause.running, staged.getFileName().toString(),
                (long) Files.getAttribute(staged, "unix:ino"));
        assertThat(reconcile(step, saved)).contains("running again");
        verify(commands).run(eq(List.of("docker", "start", "container-app")), any(), anyString(), anyString());
        verifyNoMoreInteractions(commands);
        assertThat(staged).doesNotExist();
        assertThat(unrelated).hasContent("other");
        assertThat(backups.list()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"stopped", "restarted", "foreign", "revision", "later-stop", "restore", "missing", "offline"})
    void startupNeverGuessesWhichServiceToStart(String condition) throws Exception {
        var started = Instant.parse("2026-12-29T12:34:56Z");
        String revision = projects.current(ID, null).revision();
        var entry = service("app", condition.equals("restarted") ? "Up" : "Exited (0)",
                condition.equals("later-stop") ? started.plusSeconds(60) : started,
                condition.equals("foreign") ? DockerResourceOwnership.FOREIGN : DockerResourceOwnership.OWNED);
        when(inventory.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance",
                condition.equals("missing") ? List.of() : List.of(entry)));
        if (condition.equals("restore")) Files.writeString(env.getParent().resolveSibling("." + ID + ".restore.json"), "{}");
        if (condition.equals("offline")) when(inventory.requireFresh()).thenThrow(new IllegalStateException("Docker offline"));
        var runningBefore = List.of(new PausedService("app", "container-app", started.toString()));
        var pause = new BackupPause(ID, "Vaultwarden", condition.equals("revision") ? "older" : revision,
                condition.equals("stopped") ? List.of() : runningBefore, ".create-123", 1);
        String message = reconcile("backup", pause);
        if (condition.equals("stopped")) assertThat(message).contains("No services");
        else if (condition.equals("restarted")) assertThat(message).contains("running again");
        else assertThat(message).contains("Vaultwarden", "My Apps", "Use Start only if the whole app should run");
        verifyNoInteractions(commands, docker);
    }

    @ParameterizedTest
    @ValueSource(strings = {"replaced", "link", "unexpected"})
    void uncertainTemporaryFilesArePreserved(String condition) throws Exception {
        var staged = Files.createTempDirectory(backups.folder(true), ".create-");
        var inode = (long) Files.getAttribute(staged, "unix:ino");
        var original = Files.writeString(staged.resolve("data.tar"), "keep");
        if (condition.equals("unexpected")) Files.writeString(staged.resolve("other"), "private");
        if (condition.equals("link")) Files.createSymbolicLink(staged.resolve("index.json"), env);
        var pause = new BackupPause(ID, "Vaultwarden", projects.current(ID, null).revision(), List.of(), staged.getFileName().toString(),
                condition.equals("replaced") ? inode + 1 : inode);
        assertThat(reconcile("scheduled-backup", pause)).contains("Check the backup drive");
        assertThat(original).hasContent("keep");
        assertThat(env).exists();
    }

    private static void writePair(Path data, Path attachments, String generation) throws Exception {
        try (var db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + data.resolve("records.db"));
                var statement = db.prepareStatement("create table entries(attachment text)")) {
            statement.execute();
            try (var add = db.prepareStatement("insert into entries values (?)")) {
                add.setString(1, generation);
                add.executeUpdate();
            }
        }
        Files.writeString(attachments.resolve("photo"), generation);
    }

    // Leave the intent and both generations on disk as a terminated process would.
    // Deliberately use identical Compose and .env bytes across the two revisions.
    private void interruptRestore(int boundary) throws Exception {
        var saved = projects.current(ID, null);
        var original = folders("original");
        writePair(original.get("data"), original.get("settings"), "before");
        var change = new RestoreFolders(projects, env.getParent());
        var data = Files.createDirectory(change.stage("data", original.get("data")));
        var settings = Files.createDirectory(change.stage("settings", original.get("settings")));
        writePair(data, settings, "after");
        var next = projects.stage(change.stageProject(), ID, saved.plan(), saved.template(), Files.readString(env));
        assertThat(next.checksum()).isEqualTo(saved.checksum());
        if (boundary <= 3) {
            var count = new java.util.concurrent.atomic.AtomicInteger();
            try (var ignored = mockStatic(AtomicAppRestore.class, invocation -> {
                var result = invocation.callRealMethod();
                if (invocation.getMethod().getName().equals("exchange") && count.incrementAndGet() == boundary) {
                    throw new IOException("simulated interruption");
                }
                return result;
            })) {
                assertThatThrownBy(() -> change.publish(saved.revision(), next.revision()))
                        .hasMessage("simulated interruption");
            }
        } else {
            change.publish(saved.revision(), next.revision());
            projects.commit(next, saved.revision());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void startupResolvesEveryExchangeAndTheSqlCommitTogether(int boundary) throws Exception {
        var before = projects.current(ID, null);
        interruptRestore(boundary);
        assertThatThrownBy(() -> projects.apply(ID, "start")).hasMessageContaining("interrupted restore");
        projects.recoverInterruptedEdits();
        projects.recoverInterruptedEdits();
        var current = projects.current(ID, null);
        assertThat(current.revision().equals(before.revision())).isEqualTo(boundary <= 3);
        String expected = boundary <= 3 ? "before" : "after";
        try (var db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("original/data/records.db"));
                var statement = db.createStatement();
                var result = statement.executeQuery("select attachment from entries")) {
            assertThat(result.getString(1)).isEqualTo(expected);
        }
        assertThat(Files.readString(root.resolve("original/settings/photo"))).isEqualTo(expected);
        assertThat(RestoreFolders.pending(env.getParent())).isFalse();
    }

    @Test
    void unrecognizedFolderOrActiveConsumerKeepsBothCopiesBlockedUntilSafe() throws Exception {
        interruptRestore(1);
        running = true;
        projects.recoverInterruptedEdits();
        assertThatThrownBy(() -> projects.repair(ID, false)).hasMessageContaining("interrupted restore");
        running = false;
        Path settings = root.resolve("original/settings");
        Files.move(settings, root.resolve("saved"));
        Files.createDirectory(settings);
        projects.recoverInterruptedEdits();
        assertThatThrownBy(() -> projects.apply(ID, "start")).hasMessageContaining("interrupted restore");
        assertThatThrownBy(() -> projects.verifiedRevision(ID)).hasMessageContaining("interrupted restore");
        assertThat(projects.views(inventory.requireFresh())).isEmpty();
        assertThat(RestoreFolders.pending(env.getParent())).isTrue();
        verifyNoInteractions(commands, docker);
        Files.delete(settings);
        Files.move(root.resolve("saved"), settings);
        projects.recoverInterruptedEdits();
        assertThat(projects.current(ID, null).id()).isEqualTo(ID);
        assertThat(Files.readString(settings.resolve("photo"))).isEqualTo("before");
    }

    @Test
    void alwaysRestartCannotBringUpHalfRestoredVolumesDuringReboot() throws Exception {
        backups.backup(ID);
        var point = backups.list().getFirst().id();
        projects.delete(ID, projects.current(ID, null).revision());
        var plan = ComposePlan.build("App", YAML.replace("image: example/app", "image: example/app\n    restart: always"),
                Map.of(), null, "127.0.0.1", ignored -> 18080);
        projects.create(ID, plan, "example");
        running = true;
        assertThatThrownBy(() -> backups.restore(point, ID, true, () -> 0)).hasMessageContaining("Restore as a new app");
        assertThat(running).isTrue();
        verify(docker, never()).stop(any(), any());
    }

    @Test
    void restartFailureRollsBackAllChangesAndResumesOriginal() throws Exception {
        running = true;
        backups.backup(ID);
        String point = backups.list().getFirst().id();
        Files.writeString(item, "still current");
        var before = projects.current(ID, null);
        failRestoreStart = true;
        assertThatThrownBy(() -> backups.restore(point, ID, true, () -> 0)).hasMessageContaining("restart");
        assertThat(projects.current(ID, null)).isEqualTo(before);
        assertThat(Files.readString(item)).isEqualTo("still current");
        assertThat(running).isTrue();
        assertThat(backups.list()).hasSize(2);
    }

    @Test
    void refusesForeignVolumesAndNeverDeletesAnUnrelatedVolume() throws Exception {
        var commands = mock(SystemCommandRunner.class);
        var owner = mock(DockerOwnershipService.class);
        when(owner.composeProject(ID)).thenReturn("test");
        Files.createDirectories(root.resolve("volumes/test_data/_data"));
        when(commands.run("docker", "info", "--format", "{{.DockerRootDir}}")).thenReturn(new CommandExecutionResult(0, root.toString()));
        when(commands.run("docker", "volume", "inspect", "--format", "{{json .}}", "test_data"))
                .thenReturn(new CommandExecutionResult(0, """
                        {"Name":"test_data","Driver":"local","Options":null,"Mountpoint":"%s/volumes/test_data/_data",
                        "Labels":{"com.docker.compose.project":"another","com.docker.compose.volume":"data"}}
                        """.formatted(root)));
        var storage = new ProjectVolumes(commands, owner);
        assertThatThrownBy(() -> storage.open(ID, Set.of("data"), null)).hasMessageContaining("ownership");
        when(commands.run("docker", "volume", "ls", "-q", "--filter", "label=autark-os.restore=this-attempt"))
                .thenReturn(new CommandExecutionResult(0, "another_data"), new CommandExecutionResult(0, "test_data"));
        storage.discardNew(ID, Set.of("data"), "this-attempt");
        assertThatThrownBy(() -> storage.discardNew(ID, Set.of("data"), "this-attempt")).hasMessageContaining("ownership");
        verify(commands, never()).run("docker", "volume", "rm", "test_data");
    }
}
