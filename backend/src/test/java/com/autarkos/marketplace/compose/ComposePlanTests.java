package com.autarkos.marketplace.compose;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.install.DockerComposeExecutor;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.AutarkOsIdentity;
import com.autarkos.system.SystemCommandRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ComposePlanTests {
    private final ProjectTemplates templates = new ProjectTemplates();

    ComposePlanTests() throws Exception {}

    private ComposePlan render(String id, Map<String, String> values) {
        return templates.resolve(new ProjectTemplates.Draft(id, values, null, null, null, null, null, null, false, false),
                "127.0.0.1", ignored -> 18081);
    }

    @Test
    void allPackagedProjectsUseOneRenderer() {
        assertThat(templates.list()).hasSizeGreaterThanOrEqualTo(99);
        assertThat(templates.list()).extracting(ProjectTemplates.Template::id).doesNotHaveDuplicates();
        for (var template : templates.list()) {
            var values = new HashMap<String, String>();
            template.fields().stream().filter(ProjectTemplates.Field::required).forEach(field ->
                    values.put(field.key(), field.options() == null ? "localhost:18081" : field.options().getFirst()));
            var plan = render(template.id(), values);
            assertThat(plan.images()).as(template.id()).isNotEmpty();
            var installed = new ComposeProjects.Registration("id", "instance", plan, "checksum", template.id(), null);
            var settings = ProjectEdit.settings(installed, templates);
            var edit = new ProjectEdit(settings.revision(), settings.name(), Map.of(), null, null, false, false);
            assertThat(edit.resolve(installed, templates, "127.0.0.1", i -> i)).as(template.id()).isEqualTo(plan);
            if ("Community".equals(template.source())) {
                assertThat(plan.images()).allMatch(image -> image.contains("@sha256:"));
            }
            assertThat(ComposePlan.build(plan.name(), plan.editableYaml(), Map.of(), null, "127.0.0.1", i -> i))
                    .as(template.id()).isEqualTo(plan);
        }
        assertThat(render("it-tools", Map.of()).yaml()).contains("127.0.0.1:18081:80");
        assertThat(render("mosquitto", Map.of()).port()).isZero();
        assertThat(render("gogs", Map.of("ZONE", "America/Toronto", "USER_ID", "1201")).yaml())
                .contains("America/Toronto", "1201", "1000").doesNotContain("${ZONE}");
        assertThat(render("homebox", Map.of()).secrets()).containsExactly("API_KEY_PEPPER");
        var redmine = render("redmine", Map.of());
        assertThat(redmine.images()).hasSize(2);
        assertThat(redmine.runtimeYaml(Map.of("owner", "test"))).contains("AUTARK_GENERATED_DATABASE_PASSWORD", "AUTARK_GENERATED_SESSION_KEY");
        assertThat(redmine.volumes()).containsExactlyInAnyOrder("files", "database");
        assertThatThrownBy(() -> render("gogs", Map.of())).isInstanceOf(ComposePlan.Invalid.class);
        assertThatThrownBy(() -> render("gogs", Map.of("ZONE", "bad"))).isInstanceOf(ComposePlan.Invalid.class);
        assertThatThrownBy(() -> render("homebox", Map.of("API_KEY_PEPPER", "override"))).isInstanceOf(ComposePlan.Invalid.class);
    }

    @Test
    void acceptsOtherRegistriesAndEditableHeadlessProjects() {
        var draft = new ProjectTemplates.Draft(null, null, "Worker", "example.org:5000/tools/worker:1", null,
                "/data", "LANG=en\nPASSWORD=${APP_SECRET}", null, false, false);
        var plan = templates.resolve(draft, "127.0.0.1", i -> 18080);
        assertThat(plan.secrets()).containsExactly("APP_SECRET");
        assertThat(plan.yaml()).contains("data:/data").doesNotContain("ports:");
        assertThat(ComposePlan.build("Worker", plan.yaml(), Map.of(), null, "127.0.0.1", i -> 18080)).isEqualTo(plan);
    }

    @ParameterizedTest
    @ValueSource(strings = {"privileged: true", "network_mode: host", "volumes: [/var/run/docker.sock:/docker.sock]",
            "command: echo", "build: .", "ports: ['0.0.0.0:8000:80']", "ports: ['80:80']", "depends_on: [app]",
            "image: other", "environment: {PASSWORD: unsafe}", "environment: [PATH]", "environment: {USER: '$HOME'}",
            "environment: {USER: '${HOME:-bad}'}", "env_file: .env", "labels: {owner: bad}", "post_start: []",
            "volumes: [data:/data]\nvolumes: {data: {external: true}}", "restart: 'no'\ninclude: /tmp/file"})
    void rejectsUnsafeInputs(String line) {
        assertThatThrownBy(() -> ComposePlan.build("Test", "services:\n  app:\n    image: test\n    " + line,
                Map.of(), null, "127.0.0.1", i -> i)).isInstanceOf(ComposePlan.Invalid.class);
    }

    @Test
    void protectsSecretsAndRejectsDriftBeforeDocker(@TempDir Path root) throws Exception {
        var layout = mock(RuntimeLayout.class);
        when(layout.runtimeRoot()).thenReturn(root);
        var owner = new DockerOwnershipService(() -> new AutarkOsIdentity("instance", "test", root.toString(),
                "hash", Instant.now(), 1), () -> "test", false);
        var docker = mock(DockerComposeExecutor.class);
        var projects = new ComposeProjects(layout, owner, mock(DockerInventoryService.class), docker, mock(SystemCommandRunner.class), mock(com.autarkos.network.tailscale.TailscaleService.class));
        String id = "project-" + "a".repeat(32);
        projects.create(id, render("homebox", Map.of()), "homebox");
        Path dir = root.resolve("projects").resolve(id);
        String secret = Files.readString(dir.resolve(".env")).trim().split("=")[1];
        assertThat(secret).hasSize(64);
        assertThat(Files.readString(dir.resolve("project.json"))).doesNotContain(secret);
        assertThat(Files.readString(dir.resolve("compose.yaml"))).doesNotContain(secret);
        var empty = DockerInventorySnapshot.available(Instant.now(), "instance", List.of());
        assertThat(projects.views(empty)).singleElement().satisfies(view -> assertThat(view.status()).isEqualTo("Not started"));
        Files.writeString(dir.resolve("compose.yaml"), "changed");
        assertThatThrownBy(() -> projects.apply(id, "start")).isInstanceOf(ComposePlan.Invalid.class);
        verifyNoInteractions(docker);
    }
}
