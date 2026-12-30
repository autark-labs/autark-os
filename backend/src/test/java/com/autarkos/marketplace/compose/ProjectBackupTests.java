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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProjectBackupTests {
    @TempDir Path root;
    private static final String ID = "project-" + "a".repeat(32);
    private static final char[] PASSWORD = "backup test password".toCharArray();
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

    private RuntimeLayout layout(String machine) {
        var layout = mock(RuntimeLayout.class);
        when(layout.runtimeRoot()).thenReturn(root.resolve(machine));
        return layout;
    }

    private ComposeProjects projects(String machine) {
        var identity = new AutarkOsIdentity(machine, machine, root.toString(), "hash", Instant.now(), 1);
        var owner = new DockerOwnershipService(() -> identity, () -> "test", false);
        var inventory = mock(DockerInventoryService.class);
        when(inventory.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), machine, List.of()));
        return new ComposeProjects(layout(machine), owner, inventory, docker, mock(SystemCommandRunner.class), null, volumes);
    }

    private Map<String, Path> folders(String base) throws IOException {
        return Map.of("data", Files.createDirectories(root.resolve(base + "/data")),
                "settings", Files.createDirectories(root.resolve(base + "/settings")));
    }

    @Test
    void replacementNeedsOnlyFileAndPasswordAndCannotOverwriteAnExistingApp() throws Exception {
        var source = projects("source");
        var backup = new ProjectBackups(source, volumes, layout("source"));
        var plan = ComposePlan.build("Test", YAML, Map.of(), null, "192.168.1.44", ignored -> 18080);
        source.create(ID, plan, "example");
        var original = folders("original");
        when(volumes.open(ID, plan.volumes(), null)).thenReturn(original);
        var data = Files.createDirectories(original.get("data").resolve("photos"));
        Files.writeString(data.resolve("item"), "very-private-record");
        String env = Files.readString(root.resolve("source/projects/" + ID + "/.env"));
        assertThat(backup.export(ID)).contains("${KEY}", "<redacted>").doesNotContain("private-value", "192.168.", env);
        backup.backup(ID, PASSWORD);
        Path file = backup.latest(ID);
        byte[] bytes = Files.readAllBytes(file);
        assertThat(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1))
                .doesNotContain("very-private-record", "private-value", env.strip().split("=")[1]);

        Files.createSymbolicLink(data.resolve("link"), root);
        assertThatThrownBy(() -> backup.backup(ID, PASSWORD)).hasMessageContaining("links");
        assertThat(Files.readAllBytes(file)).isEqualTo(bytes);

        Files.delete(root.resolve("source/projects/" + ID + "/.env"));
        assertThat(backup.latest(ID)).isEqualTo(file);
        assertThatThrownBy(() -> backup.backup(ID, PASSWORD)).hasMessageContaining("missing");

        var target = projects("target");
        target.create(ID, plan, "example");
        var existing = target.current(ID, null);
        String restored = "project-" + "b".repeat(32);
        var dest = folders("restored");
        when(volumes.open(eq(restored), eq(plan.volumes()), anyString())).thenReturn(dest);
        var recovery = new ProjectBackups(target, volumes, layout("target"));
        recovery.restore(restored, file, PASSWORD, () -> 19080);
        var result = target.current(restored, null);
        assertThat(result.instance()).isEqualTo("target");
        assertThat(result.plan().ownerManaged()).isTrue();
        assertThat(result.plan().yaml()).contains("127.0.0.1:19080:80", "private-value");
        assertThat(result.plan().privateUrl()).isNull();
        assertThat(Files.readString(root.resolve("target/projects/" + restored + "/.env"))).isEqualTo(env);
        assertThat(Files.readString(dest.get("data").resolve("photos/item"))).isEqualTo("very-private-record");
        assertThat(dest.get("settings")).isEmptyDirectory();
        assertThat(target.current(ID, null)).isEqualTo(existing);
        verifyNoInteractions(docker);
    }

    @Test
    void rejectsMissingKeysVolumesDamagedBackupsAndWrongPasswordsBeforeWriting() throws Exception {
        var recovery = new ProjectBackups(projects("target"), volumes, layout("target"));
        var folders = folders("original");
        Path file = root.resolve("file");
        ProjectArchive.write(file, PASSWORD, new ProjectArchive.Contents("Demo", YAML, ""), folders);
        assertThatThrownBy(() -> recovery.restore(ID, file, PASSWORD, () -> 18080)).hasMessageContaining("keys");
        var contents = new ProjectArchive.Contents("Demo", YAML, "AUTARK_GENERATED_KEY=" + "a".repeat(64) + "\n");
        ProjectArchive.write(file, PASSWORD, contents, Map.of("data", folders.get("data")));
        assertThatThrownBy(() -> recovery.restore(ID, file, PASSWORD, () -> 18080)).hasMessageContaining("volume");
        ProjectArchive.write(file, PASSWORD, contents, folders);
        assertThatThrownBy(() -> recovery.restore(ID, file, "wrong password".toCharArray(), () -> 18080)).isInstanceOf(IOException.class);
        var bytes = Files.readAllBytes(file);
        bytes[bytes.length - 1] ^= 1;
        Files.write(file, bytes);
        assertThatThrownBy(() -> recovery.restore(ID, file, PASSWORD, () -> 18080)).isInstanceOf(IOException.class);
        assertThat(root.resolve("target")).doesNotExist();
        verifyNoInteractions(volumes, docker);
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
