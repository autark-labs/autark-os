package com.autarkos.marketplace.compose;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.autarkos.host.HostModels.HostDockerContainer;
import com.autarkos.marketplace.install.DockerResourceOwnership;
import com.autarkos.marketplace.install.models.RuntimeModels.DockerResourceClassification;
import com.autarkos.marketplace.install.models.RuntimeModels.ContainerTelemetry;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.install.DockerComposeExecutor;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.install.models.RuntimeModels.DockerComposeResult;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.AutarkOsIdentity;
import com.autarkos.system.SystemCommandRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProjectEditTests {
    private static final String ID = "project-" + "b".repeat(32);
    private static final DockerComposeResult OK = new DockerComposeResult(0, List.of());
    private static final DockerComposeResult FAILURE = new DockerComposeResult(1, List.of("private diagnostics"));
    private final ProjectTemplates templates = new ProjectTemplates();
    private final DockerComposeExecutor docker = mock(DockerComposeExecutor.class);
    private final DockerInventoryService inventory = mock(DockerInventoryService.class);
    private final SystemCommandRunner commands = mock(SystemCommandRunner.class);
    @TempDir Path root;
    private ComposeProjects projects;
    private ComposeProjects.Registration saved;
    private String project;
    private Path dir;

    ProjectEditTests() throws Exception {}

    @BeforeEach
    void install() throws Exception {
        var layout = mock(RuntimeLayout.class);
        when(layout.runtimeRoot()).thenReturn(root);
        var owner = new DockerOwnershipService(() -> new AutarkOsIdentity("instance", "test", root.toString(),
                "hash", Instant.now(), 1), () -> "test", false);
        project = owner.composeProject(ID);
        projects = new ComposeProjects(layout, owner, inventory, docker, commands);
        var draft = new ProjectTemplates.Draft("homebox", null, null, null, null, null, null, null, false);
        projects.create(ID, templates.resolve(draft, "127.0.0.1", i -> 18080), "homebox");
        dir = root.resolve("projects").resolve(ID);
        saved = projects.current(ID, null);
        when(inventory.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance", List.of()));
        when(commands.run(any(String[].class))).thenReturn(new SystemCommandRunner.CommandExecutionResult(0, ""));
        when(docker.pull(any(), eq(project))).thenReturn(OK);
    }

    @Test
    void samplesOnlyRunningContainersStillOwnedByTheProject() {
        var available = DockerInventorySnapshot.available(Instant.now(), "instance", List.of(
                container("web", "Up", DockerResourceOwnership.OWNED),
                container("worker", "Exited", DockerResourceOwnership.OWNED)));
        var views = projects.views(available);
        assertThat(views).hasSize(1);
        when(inventory.requireFresh()).thenReturn(available);
        when(docker.stats(List.of("web"))).thenReturn(List.of(
                new ContainerTelemetry("web", "1%", "5MiB / 1GiB", "", "", "")));
        assertThat(projects.usage(views).get(ID).memoryBytes()).isEqualTo(5 * 1024 * 1024);
        when(inventory.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance",
                List.of(container("web", "Up", DockerResourceOwnership.FOREIGN))));
        assertThat(projects.usage(views)).isEmpty();
        verify(docker, times(1)).stats(anyList());
    }

    private DockerInventorySnapshot.Container container(String name, String status, DockerResourceOwnership ownership) {
        var labels = Map.of("com.docker.compose.project", project, "com.docker.compose.service", name);
        return new DockerInventorySnapshot.Container(new HostDockerContainer(name, "image", status, labels, "", List.of()),
                new DockerResourceClassification(ownership, ID, ID, project));
    }

    private ComposePlan edited() {
        var yaml = saved.plan().editableYaml().replace("environment:", "environment:\n      TZ: Europe/London");
        return new ProjectEdit(saved.revision(), "Lab", null, null, yaml, false)
                .resolve(saved, templates, "127.0.0.1", i -> i);
    }

    @Test
    void rawThenGuidedEditPreserveTheInstalledDocumentAndSecrets() throws Exception {
        String env = Files.readString(dir.resolve(".env"));
        when(docker.up(dir.resolve("compose.yaml"), project)).thenReturn(OK);
        assertThat(projects.redeploy(ID, saved.revision(), edited())).isTrue();
        var next = projects.current(ID, null);
        var settings = ProjectEdit.settings(next, templates);
        assertThat(settings.fields()).singleElement().satisfies(field -> assertThat(field.initial()).isEqualTo("Europe/London"));
        assertThat(settings.yaml()).contains("${API_KEY_PEPPER}", "inventory:/data").doesNotContain("AUTARK_GENERATED_", "labels:");
        assertThat(next.template()).isEqualTo("homebox");
        assertThat(next.revision()).isNotEqualTo(saved.revision());
        var change = new ProjectEdit(next.revision(), "Lab", Map.of("inventory.TZ", "Asia/Tokyo"), 18082, null, true);
        var plan = change.resolve(next, templates, "192.168.1.10", i -> i);
        assertThat(projects.redeploy(ID, next.revision(), plan)).isTrue();
        assertThat(Files.readString(dir.resolve("compose.yaml"))).contains("Asia/Tokyo", "192.168.1.10:18082:7745",
                "inventory:/data", "AUTARK_GENERATED_API_KEY_PEPPER").doesNotContain(env.trim().split("=")[1]);
        assertThat(Files.readString(dir.resolve(".env"))).isEqualTo(env);
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), edited())).hasMessageContaining("Settings changed");
        verify(docker, times(2)).up(dir.resolve("compose.yaml"), project);
        verify(docker, never()).down(any(), any());
    }

    @Test
    void protectsServiceNamesVolumeBindingsAndSecretDestinations() {
        String original = saved.plan().editableYaml();
        for (String yaml : List.of(original.replace("inventory:/data", "inventory:/other"),
                original.replace("inventory", "newname"), original.replace("API_KEY_PEPPER}", "NEW_KEY}"),
                original.replace("HBOX_AUTH_API_KEY_PEPPER", "OTHER_KEY"),
                original.replace("inventory:/data", "renamed:/data").replace("inventory: {}", "renamed: {}"))) {
            var plan = ComposePlan.build("Lab", yaml, Map.of(), null, "127.0.0.1", i -> i);
            assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), plan)).isInstanceOf(ComposePlan.Invalid.class);
        }
        verifyNoInteractions(docker);
    }

    @Test
    void failedPullLeavesRuntimeUntouchedAndFailedUpRestoresOriginalFiles() throws Exception {
        Path file = dir.resolve("compose.yaml");
        String yaml = Files.readString(file);
        when(docker.pull(any(), eq(project))).thenReturn(FAILURE, OK);
        assertThat(projects.redeploy(ID, saved.revision(), edited())).isFalse();
        verify(docker, never()).up(any(), any());
        when(docker.up(file, project)).thenReturn(FAILURE, OK);
        when(docker.stop(file, project)).thenReturn(OK);
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), edited()))
                .hasMessageContaining("previous configuration").hasMessageNotContaining("private diagnostics");
        verify(docker, times(2)).up(file, project);
        verify(docker, never()).down(any(), any());
        assertThat(Files.readString(file)).isEqualTo(yaml);
        assertThat(projects.current(ID, saved.revision())).isEqualTo(saved);
    }

    @Test
    void interruptedReplacementCanOnlyRecoverVerifiedFiles() throws Exception {
        Path file = dir.resolve("compose.yaml");
        Files.move(file, dir.resolve("previous.yaml"));
        Files.writeString(file, edited().yaml());
        projects.recoverInterruptedEdits();
        assertThat(projects.current(ID, saved.revision())).isEqualTo(saved);
        Files.writeString(dir.resolve(".env"), "changed");
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), edited())).hasMessageContaining("files changed");
        verifyNoInteractions(docker);
    }
}
