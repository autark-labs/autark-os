package com.autarkos.marketplace.compose;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.autarkos.network.tailscale.*;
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
    private final TailscaleService tailscale = mock(TailscaleService.class);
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
        projects = new ComposeProjects(layout, owner, inventory, docker, commands, tailscale);
        var draft = new ProjectTemplates.Draft("homebox", null, null, null, null, null, null, null, false, false);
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

    private static final String URL = "https://server.example.ts.net:18080";
    private static final TailscaleServeMapping LINK = new TailscaleServeMapping(null, URL, 18080, "http://127.0.0.1:18080", 18080);

    private void routes(TailscaleServeMapping... links) {
        var status = new TailscaleStatus(true, true, "connected", "", "server", "server.example.ts.net",
                List.of(), "example", "", true, true, links.length > 0);
        when(tailscale.status()).thenReturn(status);
        when(tailscale.privateUrlForPort(status, 18080)).thenReturn(URL);
        when(tailscale.privateUrlForPort(18080)).thenReturn(URL);
        when(tailscale.serveConfig()).thenReturn(new TailscaleServeConfig(true, "ok", "", List.of(links), List.of(), Instant.now()));
    }

    private DockerInventorySnapshot running(String ports) {
        var service = container("inventory", "Up", DockerResourceOwnership.OWNED);
        var docker = new HostDockerContainer("inventory", "image", "Up", service.observed().labels(), ports);
        return DockerInventorySnapshot.available(Instant.now(), "instance",
                List.of(new DockerInventorySnapshot.Container(docker, service.classification())));
    }

    @Test
    void privateAccessRequiresReviewedLoopbackAndAnUnusedEndpoint() {
        when(tailscale.status()).thenReturn(TailscaleStatus.notInstalled());
        assertThatThrownBy(() -> projects.access.preview(saved.plan(), null)).hasMessageContaining("connect this server");
        routes(LINK);
        assertThatThrownBy(() -> projects.access.preview(saved.plan(), null)).hasMessageContaining("Another Tailscale link");
        var lan = ComposePlan.build("LAN", saved.plan().editableYaml(), Map.of(), null, "192.168.1.2", i -> i);
        assertThatThrownBy(() -> projects.access.preview(lan, null)).hasMessageContaining("server-local");
        verify(tailscale, never()).serveHttps(anyInt());
    }

    @Test
    void checksObservedPortsAndReportsInternalPortsWithoutInventingWebLinks() throws Exception {
        assertThat(projects.views(running("127.0.0.1:18081->7745/tcp")).getFirst().accessIssue()).contains("port");
        var broker = templates.resolve(new ProjectTemplates.Draft("mosquitto", null, null, null, null, null, null, null,
                false, false), "127.0.0.1", i -> i);
        var other = new ComposeProjects.Registration(ID, saved.instance(), broker, saved.checksum(), "mosquitto", saved.revision());
        Files.write(dir.resolve("project.json"), new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(other));
        var view = projects.views(running("1883/tcp, 8883/tcp")).getFirst();
        assertThat(view.internalPorts()).containsExactly("inventory:1883/tcp", "inventory:8883/tcp");
        assertThat(view.port()).isZero();
        verifyNoInteractions(tailscale);
    }

    @Test
    void privateLinkFollowsRedeployStopAndStartWithoutOpeningLan() throws Exception {
        routes();
        var plan = projects.access.preview(saved.plan(), null);
        assertThat(plan.yaml()).contains("127.0.0.1:18080:7745").doesNotContain("https://");
        var live = running("127.0.0.1:18080->7745/tcp");
        when(inventory.requireFresh()).thenReturn(live);
        when(docker.up(any(), eq(project))).thenReturn(OK);
        when(docker.stop(any(), eq(project))).thenReturn(OK);
        var success = new TailscaleServeResult(true, URL, "", List.of());
        when(tailscale.serveHttps(18080)).thenReturn(success);
        assertThat(projects.redeploy(ID, saved.revision(), plan)).isTrue();
        var installed = projects.current(ID, null);
        assertThat(ProjectEdit.settings(installed, templates).privateAccess()).isTrue();
        assertThat(projects.views(live).getFirst().privateUrl()).isNull();
        routes(LINK);
        assertThat(projects.views(live).getFirst().privateUrl()).isEqualTo(URL);
        routes(new TailscaleServeMapping("public-funnel", URL, 18080, LINK.target(), 18080));
        assertThat(projects.views(live).getFirst().privateUrl()).isNull();
        when(tailscale.disableHttps(18080, 18080)).thenReturn(new TailscaleServeResult(false, null, "", List.of()));
        assertThatThrownBy(() -> projects.apply(ID, "remove")).hasMessageContaining("safely remove");
        verify(docker, never()).down(any(), any());
        routes(LINK);
        when(tailscale.disableHttps(18080, 18080)).thenReturn(success);
        assertThat(projects.apply(ID, "stop")).isTrue();
        assertThat(dir.resolve("private-link")).doesNotExist();
        routes();
        assertThat(projects.apply(ID, "start")).isTrue();
        verify(tailscale, times(2)).serveHttps(18080);
        routes(LINK);
        assertThat(projects.redeploy(ID, installed.revision(), saved.plan())).isTrue();
        assertThat(projects.views(live).getFirst().privateAccess()).isFalse();
        assertThat(dir.resolve("private-link")).doesNotExist();
    }

    private ComposePlan edited() {
        var yaml = saved.plan().editableYaml().replace("environment:", "environment:\n      TZ: Europe/London");
        return new ProjectEdit(saved.revision(), "Lab", null, null, yaml, false, false)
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
        var change = new ProjectEdit(next.revision(), "Lab", Map.of("inventory.TZ", "Asia/Tokyo"), 18082, null, true, false);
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
