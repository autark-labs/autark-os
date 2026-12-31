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
import com.autarkos.system.SystemCommandRunner.CommandExecutionResult;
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
    private DockerOwnershipService owner;
    private ComposeProjects projects;
    private ComposeProjects.Registration saved;
    private String project;
    private Path dir;

    ProjectEditTests() throws Exception {}

    @BeforeEach
    void install() throws Exception {
        var layout = mock(RuntimeLayout.class);
        when(layout.runtimeRoot()).thenReturn(root);
        owner = new DockerOwnershipService(() -> new AutarkOsIdentity("instance", "test", root.toString(),
                "hash", Instant.now(), 1), () -> "test", false);
        project = owner.composeProject(ID);
        projects = new ComposeProjects(layout, owner, inventory, docker, commands, tailscale, new ProjectVolumes(commands, owner), RegistryFixture.open(root));
        var draft = new ProjectTemplates.Draft("homebox", null, null, null, null, null, null, null, false, false, null);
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
        routes();
        assertThat(projects.access.preview(lan, null).audience()).isEqualTo("both");
        verify(tailscale, never()).serveHttps(anyInt());
    }

    @Test
    void checksObservedPortsAndReportsInternalPortsWithoutInventingWebLinks() throws Exception {
        assertThat(projects.views(running("127.0.0.1:18081->7745/tcp")).getFirst().accessIssue()).contains("port");
        var broker = templates.resolve(new ProjectTemplates.Draft("mosquitto", null, null, null, null, null, null, null,
                false, false, null), "127.0.0.1", i -> i);
        projects.delete(ID, saved.revision());
        projects.create(ID, broker, "mosquitto");
        var service = container("broker", "Up", DockerResourceOwnership.OWNED);
        var observed = new HostDockerContainer("broker", "image", "Up", service.observed().labels(), "1883/tcp, 8883/tcp");
        var live = DockerInventorySnapshot.available(Instant.now(), "instance",
                List.of(new DockerInventorySnapshot.Container(observed, service.classification())));
        var view = projects.views(live).getFirst();
        assertThat(view.status()).isEqualTo("Running");
        assertThat(view.internalPorts()).containsExactly("broker:1883/tcp", "broker:8883/tcp");
        assertThat(view.port()).isZero();
        verifyNoInteractions(tailscale);
    }

    @Test
    void accessOnlyEditsLeaveStoppedAndNeverStartedAppsOffline() throws Exception {
        var original = Files.readString(dir.resolve(".env"));
        var lan = saved.plan().withAddress("192.168.0.20");
        projects.redeploy(ID, saved.revision(), lan, true);
        assertThat(Files.readString(dir.resolve("compose.yaml"))).contains("192.168.0.20:18080:7745");
        when(inventory.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance",
                List.of(container("inventory", "Exited (0) 2 seconds ago", DockerResourceOwnership.OWNED))));
        routes();
        var privatePlan = projects.access.preview(lan.withAddress("127.0.0.1"), lan);
        projects.redeploy(ID, projects.current(ID, null).revision(), privatePlan, true);
        assertThat(projects.current(ID, null).plan().privateUrl()).isEqualTo(URL);
        assertThat(Files.readString(dir.resolve(".env"))).isEqualTo(original);
        verify(tailscale, never()).serveHttps(anyInt());
        verifyNoInteractions(docker);
    }

    @Test
    void accessReviewRechecksStatusAndChangesOnlyTheWebBinding() throws Exception {
        var lan = saved.plan().withAddress("192.168.0.20");
        assertThat(lan.editableYaml()).isEqualTo(saved.plan().editableYaml());
        assertThat(lan.ownerYaml().withAddress("127.0.0.1").ownerManaged()).isTrue();
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), lan, false)).hasMessageContaining("status changed");
        when(inventory.requireFresh()).thenReturn(running("127.0.0.1:18080->7745/tcp"));
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), lan, true)).hasMessageContaining("status changed");
        when(docker.up(any(), eq(project))).thenReturn(OK);
        projects.redeploy(ID, saved.revision(), lan, false);
        verify(docker).up(dir.resolve("compose.yaml"), project);
        verify(docker, never()).pull(any(), any());
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), saved.plan(), false)).hasMessageContaining("Settings changed");
    }

    @Test
    void combinedAccessSurvivesReloadAndRemovingLanRemovesItsDockerBinding() throws Exception {
        try (var host = mockStatic(com.autarkos.network.HostAddress.class)) {
            host.when(com.autarkos.network.HostAddress::lanAddress).thenReturn("192.168.1.10");
            routes();
            var both = projects.access.preview(saved.plan().withAddress("192.168.1.10"), null);
            var loopback = running("127.0.0.1:18080->7745/tcp");
            var dual = running("192.168.1.10:18080->7745/tcp, 127.0.0.1:18080->7745/tcp");
            when(inventory.requireFresh()).thenReturn(loopback, loopback, dual);
            when(docker.up(any(), eq(project))).thenReturn(OK);
            when(tailscale.serveHttps(18080)).thenReturn(new TailscaleServeResult(true, URL, "", List.of()));
            projects.redeploy(ID, saved.revision(), both, false);
            routes(LINK);
            var current = projects.current(ID, null);
            assertThat(current.plan().audience()).isEqualTo("both");
            assertThat(Files.readString(dir.resolve("compose.yaml")))
                    .contains("192.168.1.10:18080:7745", "127.0.0.1:18080:7745").doesNotContain("0.0.0.0");
            var route = projects.views(dual).getFirst().accessRoute();
            assertThat(route.primaryOpenUrl()).isEqualTo(URL);
            assertThat(route.localUrl()).isEqualTo("http://192.168.1.10:18080");
            assertThat(projects.views(loopback).getFirst().accessRoute().primaryOpenUrl()).isNull();
            routes();
            var missing = projects.views(dual).getFirst().accessRoute();
            assertThat(missing.privateLinkStatus()).isEqualTo("missing");
            assertThat(missing.primaryOpenUrl()).isNull();
            assertThat(missing.localUrl()).isEqualTo(route.localUrl());
            routes(LINK);
            when(inventory.requireFresh()).thenReturn(dual, dual, loopback);
            projects.redeploy(ID, current.revision(), current.plan().withAddress("127.0.0.1").withPrivateUrl(URL), false);
            verify(docker, times(2)).up(any(), eq(project));
            assertThat(Files.readString(dir.resolve("compose.yaml"))).doesNotContain("192.168.1.10");
            var restricted = projects.views(loopback).getFirst().accessRoute();
            assertThat(restricted.primaryOpenUrl()).isEqualTo(URL);
            assertThat(restricted.localUrl()).isNull();
        }
    }

    @Test
    void switchingToPrivateOnLoopbackChangesOnlyTheProxy() throws Exception {
        routes();
        when(inventory.requireFresh()).thenReturn(running("127.0.0.1:18080->7745/tcp"));
        when(tailscale.serveHttps(18080)).thenReturn(new TailscaleServeResult(true, URL, "", List.of()));
        projects.redeploy(ID, saved.revision(), projects.access.preview(saved.plan(), null), false);
        verify(tailscale).serveHttps(18080);
        verifyNoInteractions(docker);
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
        projects.redeploy(ID, saved.revision(), plan);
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
        projects.apply(ID, "stop");
        assertThat(RegistryFixture.open(root).ownsLink(ID, URL)).isFalse();
        routes();
        projects.apply(ID, "start");
        verify(tailscale, times(2)).serveHttps(18080);
        routes(LINK);
        projects.redeploy(ID, installed.revision(), saved.plan());
        assertThat(projects.views(live).getFirst().privateAccess()).isFalse();
        assertThat(RegistryFixture.open(root).ownsLink(ID, URL)).isFalse();
    }

    @Test
    void disconnectedPrivateAppCanStopAndBackUpButKeepsItsRouteUntilVerified() throws Exception {
        routes();
        var plan = projects.access.preview(saved.plan(), null);
        var live = running("127.0.0.1:18080->7745/tcp");
        when(inventory.requireFresh()).thenReturn(live);
        when(docker.up(any(), eq(project))).thenReturn(OK);
        when(docker.stop(any(), eq(project))).thenReturn(OK);
        var success = new TailscaleServeResult(true, URL, "", List.of());
        when(tailscale.serveHttps(18080)).thenReturn(success);
        projects.redeploy(ID, saved.revision(), plan);

        when(tailscale.privateUrlForPort(18080)).thenReturn(null);
        assertThat(projects.apply(ID, "stop")).contains("App stopped", "reserved");
        verify(docker).stop(any(), eq(project));
        var stopped = DockerInventorySnapshot.available(Instant.now(), "instance",
                List.of(container("inventory", "Exited (0) 2 seconds ago", DockerResourceOwnership.OWNED)));
        when(inventory.requireFresh()).thenReturn(stopped);
        var current = projects.stopped(ID);
        assertThat(projects.views(stopped).getFirst().accessIssue()).contains("retry link removal");
        assertThatThrownBy(() -> projects.delete(ID, current.revision())).hasMessageContaining("private link");
        assertThat(RegistryFixture.open(root).ownsLink(ID, URL)).isTrue();
        verify(docker, never()).down(any(), any());
        routes(LINK);
        when(tailscale.disableHttps(18080, 18080)).thenReturn(success);
        projects.apply(ID, "stop");
        assertThat(RegistryFixture.open(root).ownsLink(ID, URL)).isFalse();
        assertThat(projects.views(stopped).getFirst().accessIssue()).isNull();
    }

    @Test
    void failedInstallCanBeForgottenWithoutAnExistingContainerOrVolume() throws Exception {
        when(docker.pull(any(), eq(project))).thenReturn(FAILURE);
        assertThatThrownBy(() -> projects.apply(ID, "install")).hasMessageContaining("download");
        assertThatThrownBy(() -> projects.delete(ID, "stale")).hasMessageContaining("Settings changed");
        projects.delete(ID, saved.revision());
        assertThat(dir).doesNotExist();
        assertThat(projects.views(inventory.requireFresh())).isEmpty();
        verify(docker, never()).down(any(), any());
    }

    @Test
    void deleteChecksConsumersAndRetainsKeysUntilStorageRemovalSucceeds() throws Exception {
        var live = running("127.0.0.1:18080->7745/tcp");
        var empty = inventory.requireFresh();
        when(inventory.requireFresh()).thenReturn(live, live, empty);
        when(docker.down(any(), eq(project))).thenReturn(OK);
        String name = project + "_inventory";
        var mount = Files.createDirectories(root.resolve("volumes/" + name + "/_data"));
        when(commands.run("docker", "volume", "ls", "-q", "--filter", "name=" + project + "_"))
                .thenReturn(new CommandExecutionResult(0, List.of(name, name + "_other"), false));
        when(commands.run("docker", "info", "--format", "{{.DockerRootDir}}")).thenReturn(new CommandExecutionResult(0, root.toString()));
        when(commands.run("docker", "volume", "inspect", "--format", "{{json .}}", name)).thenReturn(new CommandExecutionResult(0, """
                {"Name":"%s","Driver":"local","Options":null,"Mountpoint":"%s",
                 "Labels":{"com.docker.compose.project":"%s","com.docker.compose.volume":"inventory"}}
                """.formatted(name, mount, project)));
        when(commands.run("docker", "ps", "-aq", "--filter", "volume=" + name))
                .thenReturn(new CommandExecutionResult(0, "another-container"), new CommandExecutionResult(0, ""));
        assertThatThrownBy(() -> projects.delete(ID, saved.revision())).hasMessageContaining("still be in use");
        verify(docker).down(dir.resolve("compose.yaml"), project);
        verify(commands, never()).run("docker", "volume", "rm", name);
        assertThat(projects.current(ID, null)).isEqualTo(saved);
        projects.delete(ID, saved.revision());
        verify(commands).run("docker", "volume", "rm", name);
        verify(commands, never()).run("docker", "volume", "rm", name + "_other");
        assertThat(dir).doesNotExist();
    }

    private void inspect(String containerId, String service) throws Exception {
        var labels = owner.labels(ID, ID, project);
        labels.put("com.docker.compose.project", project);
        labels.put("com.docker.compose.service", service);
        String row = containerId + "\t" + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(labels);
        when(commands.run("docker", "inspect", "--type=container", "--format", "{{.Id}}\t{{json .Config.Labels}}",
                "--", "inventory")).thenReturn(new SystemCommandRunner.CommandExecutionResult(0, row));
    }

    @Test
    void serviceLogsPinTheOwnedContainerAndFilterCredentials() throws Exception {
        String containerId = "a".repeat(64);
        when(inventory.requireFresh()).thenReturn(running("127.0.0.1:18080->7745/tcp"));
        inspect(containerId, "inventory");
        String key = Files.readString(dir.resolve(".env")).trim().split("=")[1];
        when(commands.run("docker", "logs", "--tail", "80", "--", containerId)).thenReturn(
                new SystemCommandRunner.CommandExecutionResult(0, List.of("Ready", "password: private data",
                        "Bearer abc", "key " + key, "http://test:pass@example.com", "peer 192.168.1.2",
                        "oops [line truncated]"), false),
                new SystemCommandRunner.CommandExecutionResult(1, "raw Docker error " + key));
        var logs = projects.logs(ID, "inventory");
        assertThat(logs).contains("Ready", "peer [lan-ip-redacted]");
        assertThat(String.join(" ", logs)).doesNotContain(key, "abc", "private data", "test:pass", "oops");
        assertThatThrownBy(() -> projects.logs(ID, "inventory")).hasMessageContaining("could not read")
                .hasMessageNotContaining("raw Docker").hasMessageNotContaining(key);
    }

    @Test
    void noLogReadForMissingForeignOrReplacedContainers() throws Exception {
        assertThatThrownBy(() -> projects.logs(ID, "--all")).hasMessageContaining("Choose a service");
        assertThatThrownBy(() -> projects.logs(ID, "inventory")).hasMessageContaining("no container");
        when(inventory.requireFresh()).thenReturn(DockerInventorySnapshot.available(Instant.now(), "instance",
                List.of(container("inventory", "Up", DockerResourceOwnership.FOREIGN))));
        assertThatThrownBy(() -> projects.logs(ID, "inventory")).isInstanceOf(ComposePlan.Invalid.class);
        verifyNoInteractions(commands);
        when(inventory.requireFresh()).thenReturn(running(""));
        inspect("b".repeat(64), "database");
        assertThatThrownBy(() -> projects.logs(ID, "inventory")).hasMessageContaining("container changed");
        verify(commands, never()).run(eq("docker"), eq("logs"), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void failureGuidanceNeverEchoesDockerOutput() {
        assertThat(ComposeProjects.failureHint(List.of("unauthorized: private data"), "other"))
                .contains("registry").doesNotContain("private data");
        assertThat(ComposeProjects.failureHint(List.of("bind: address already in use"), "other")).contains("port");
        assertThat(ComposeProjects.failureHint(List.of("no matching manifest for linux/arm64"), "other")).contains("processor");
        assertThat(ComposeProjects.failureHint(List.of("no space left on device"), "other")).contains("storage");
        assertThat(ComposeProjects.failureHint(List.of("arbitrary credentials"), "other")).isEqualTo("other");
    }

    @Test
    void previewAndFailedDeployDoNotTransferSettingsOwnership() throws Exception {
        var next = edited();
        assertThat(next.ownerManaged()).isTrue();
        assertThat(ProjectEdit.changes(saved.plan(), next)).anyMatch(line -> line.contains("settings form"));
        assertThat(projects.current(ID, null).plan().ownerManaged()).isFalse();
        when(docker.up(any(), eq(project))).thenReturn(FAILURE, OK);
        when(docker.stop(any(), eq(project))).thenReturn(OK);
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), next)).hasMessageContaining("restored");
        assertThat(ProjectEdit.settings(projects.current(ID, null), templates).ownerManaged()).isFalse();
    }

    private ComposePlan edited() {
        var yaml = saved.plan().editableYaml().replace("environment:", "environment:\n      TZ: Europe/London");
        return new ProjectEdit(saved.revision(), "Lab", null, null, yaml, false, false)
                .resolve(saved, templates, "127.0.0.1", i -> i);
    }

    @Test
    void approvedYamlHandoffDisablesGuidedRewritesAndRetainsDataAndKeys() throws Exception {
        String env = Files.readString(dir.resolve(".env"));
        when(docker.up(dir.resolve("compose.yaml"), project)).thenReturn(OK);
        projects.redeploy(ID, saved.revision(), edited());
        var next = projects.current(ID, null);
        var settings = ProjectEdit.settings(next, templates);
        assertThat(settings.ownerManaged()).isTrue();
        assertThat(settings.fields()).isEmpty();
        assertThat(settings.yaml()).contains("Europe/London");
        assertThat(settings.yaml()).contains("${API_KEY_PEPPER}", "inventory:/data").doesNotContain("AUTARK_GENERATED_", "labels:");
        assertThat(next.template()).isEqualTo("homebox");
        assertThat(next.revision()).isNotEqualTo(saved.revision());
        var change = new ProjectEdit(next.revision(), "Lab", Map.of("inventory.TZ", "Asia/Tokyo"), 18082, null, true, false);
        assertThatThrownBy(() -> change.resolve(next, templates, "192.168.1.10", i -> i)).hasMessageContaining("Edit Compose");
        var yaml = settings.yaml().replace("Europe/London", "Asia/Tokyo").replace("18080:", "18082:");
        var plan = new ProjectEdit(next.revision(), "Lab", null, null, yaml, true, false)
                .resolve(next, templates, "192.168.1.10", i -> i);
        projects.redeploy(ID, next.revision(), plan);
        assertThat(Files.readString(dir.resolve("compose.yaml"))).contains("Asia/Tokyo", "192.168.1.10:18082:7745",
                "inventory:/data", "AUTARK_GENERATED_API_KEY_PEPPER").doesNotContain(env.trim().split("=")[1]);
        assertThat(Files.readString(dir.resolve(".env"))).isEqualTo(env);
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), edited())).hasMessageContaining("Settings changed");
        verify(docker, times(2)).up(dir.resolve("compose.yaml"), project);
        verify(docker, never()).down(any(), any());
    }

    @Test
    void removingAndStartingContainersRetainsOwnerYamlAndGeneratedKeys() throws Exception {
        Path file = dir.resolve("compose.yaml");
        when(docker.up(file, project)).thenReturn(OK);
        when(docker.restart(file, project)).thenReturn(OK);
        when(docker.down(file, project)).thenReturn(OK);
        projects.redeploy(ID, saved.revision(), edited());
        var approved = projects.current(ID, null);
        String keys = Files.readString(dir.resolve(".env"));
        projects.apply(ID, "restart");
        projects.apply(ID, "remove");
        assertThat(projects.current(ID, null)).isEqualTo(approved);
        projects.apply(ID, "start");
        verify(docker).restart(file, project);
        verify(docker).down(file, project);
        verify(docker, times(2)).up(file, project);
        assertThat(projects.current(ID, null).plan().ownerManaged()).isTrue();
        assertThat(Files.readString(file)).contains("inventory:/data", "Europe/London");
        assertThat(Files.readString(dir.resolve(".env"))).isEqualTo(keys);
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
        assertThatThrownBy(() -> projects.redeploy(ID, saved.revision(), edited()))
                .hasMessageContaining("download the image").hasMessageNotContaining("private diagnostics");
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
