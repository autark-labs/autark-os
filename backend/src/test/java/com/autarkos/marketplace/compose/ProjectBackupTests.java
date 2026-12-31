package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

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
        var project = owner.composeProject(ID);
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
        projects = new ComposeProjects(layout, owner, inventory, docker, commands, null, volumes);
        backups = new ProjectBackups(projects, volumes, layout, destination);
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
        var snapshot = new ApplicationState(List.of(), Instant.now(), "idle", null, null, false, "", null,
                projects.views(inventory.requireFresh()));
        when(state.snapshot()).thenReturn(snapshot);
        var settings = new AutarkOsRuntimeProperties();
        settings.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(settings);
        var jobs = new AutarkOsJobService(JpaTestRepositories.jobRepository(layout), Runnable::run, false);
        var runner = new ProjectBackupJobs(new RecoveryOperationCoordinator(), jobs, state);
        var schedule = new BackupSchedule(JpaTestRepositories.projectSettingsRepository(layout), backups, destination, runner);
        var controller = new ProjectBackupController(backups, schedule, runner, state, mock(ComposeController.class));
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
                {"plan":{"enabled":true,"projectIds":["%s"],"frequency":"daily","time":"02:15",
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
        when(commands.run("docker", "volume", "inspect", "--format", "{{index .Labels \"autark-os.restore\"}}", "test_data"))
                .thenReturn(new CommandExecutionResult(0, "someone-else"));
        storage.discardNew(ID, Set.of("data"), "this-attempt");
        verify(commands, never()).run("docker", "volume", "rm", "test_data");
    }
}
