package com.autarkos.marketplace.compose;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;

import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.install.PortAllocator;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommunityArchiveTests {
    @TempDir Path folder;
    private static final String WEB = "services: {web: {image: example/demo, ports: [80]}}";

    private ProjectTemplates load(Map<String, String> documents) throws Exception {
        var path = folder.resolve("projects.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var file : documents.entrySet()) {
                zip.putNextEntry(new ZipEntry("projects/" + file.getKey()));
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new ProjectTemplates(path.toString());
    }

    @Test
    void newProjectsReachDiscoverAndApprovalStillGatesDeployment() throws Exception {
        var templates = load(Map.of("demo/compose.yaml", WEB, "task/compose.yaml", """
                services:
                  worker:
                    image: example/worker
                    environment: {LIMIT: "${COUNT}", PASSWORD: "${KEY}"}
                """, "task/autark.yaml", """
                name: Example worker
                source: Bundled
                configuration:
                  - {key: COUNT, type: number, required: true, label: Count}
                  - {key: KEY, type: secret, label: Worker password}
                """));
        var ports = mock(PortAllocator.class);
        var jobs = mock(AutarkOsJobService.class);
        var projects = mock(ComposeProjects.class);
        var state = mock(ApplicationStateService.class);
        var controller = new ComposeController(templates, ports, jobs, projects, state, mock(BackupSchedule.class), mock(com.autarkos.marketplace.install.AppTelemetryService.class));
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(), java.time.Instant.now()));
        when(ports.isAvailable(anyInt(), eq("tcp"))).thenReturn(true);
        assertThat(controller.templates()).extracting(ProjectTemplates.Template::id)
                .contains("demo", "task", "redmine").doesNotContain("homebox").doesNotHaveDuplicates();
        assertThat(controller.templates()).filteredOn(t -> t.source().equals("Community"))
                .extracting(ProjectTemplates.Template::id).containsExactlyInAnyOrder("demo", "task");
        verifyNoInteractions(ports, jobs, projects, state, mock(BackupSchedule.class), mock(com.autarkos.marketplace.install.AppTelemetryService.class));
        var request = new MockHttpServletRequest();
        request.setContent("{\"template\":\"demo\"}".getBytes(StandardCharsets.UTF_8));
        var web = controller.preview(request).plan();
        assertThat(web.web()).isEqualTo("web");
        assertThat(web.address()).isEqualTo("127.0.0.1");
        request.setContent("{\"template\":\"task\",\"values\":{\"COUNT\":\"23\"}}".getBytes(StandardCharsets.UTF_8));
        var task = controller.preview(request).plan();
        assertThat(task.yaml()).contains("23");
        assertThat(task.port()).isZero();
        assertThat(task.secrets()).containsExactly("KEY");
        verifyNoInteractions(jobs);
        verify(projects).reservedPorts();
        verify(projects, atLeastOnce()).hasTemplate(anyString());
        verifyNoMoreInteractions(projects);
    }

    @Test
    void aBadPublicationKeepsTheWholePackagedCatalog() throws Exception {
        var original = new ProjectTemplates().list();
        assertThat(new ProjectTemplates(folder.resolve("missing.zip").toString()).list()).isEqualTo(original);
        for (var invalid : List.of(
                Map.of("redmine/compose.yaml", WEB),
                Map.of("../escape/compose.yaml", WEB),
                Map.of("huge/compose.yaml", "x".repeat(32769)),
                Map.of("unsafe/compose.yaml", "services: {app: {image: demo, privileged: true}}"),
                Map.of("bad/compose.yaml", WEB, "bad/autark.yaml", "guide: javascript:example"),
                Map.of("bad/compose.yaml", WEB, "bad/autark.yaml", "web: missing"),
                Map.of("bad/compose.yaml", WEB, "bad/autark.yaml", "configuration: [null]"),
                Map.of("bad/autark.yaml", "name: NoCompose"),
                Map.of("bad/compose.yaml", "services: {app: {image: demo, environment: ['MODE=${MODE}']}}"))) {
            var documents = new java.util.HashMap<>(invalid);
            documents.put("demo/compose.yaml", WEB);
            assertThat(load(documents).list()).as(invalid.keySet().toString()).isEqualTo(original);
        }
    }

    @Test
    void withdrawalLeavesInstalledSettingsStorageAndAccessIntact() throws Exception {
        var original = new ProjectTemplates();
        var draft = new ProjectTemplates.Draft("homebox", null, null, null, null, null, null, null, false, true, null);
        var plan = original.resolve(draft, "127.0.0.1", ignored -> 19081).withPrivateUrl("https://host.example:19081");
        var saved = new ComposeProjects.Registration("id", "owner", plan, "hash", "homebox", "revision");
        var next = load(Map.of("demo/compose.yaml", WEB));
        assertThat(ProjectEdit.settings(saved, next)).isEqualTo(ProjectEdit.settings(saved, original));
        assertThat(saved.plan()).isEqualTo(plan);
        assertThatThrownBy(() -> next.resolve(draft, "127.0.0.1", ignored -> 19081))
                .hasMessageContaining("available project");
    }
}
