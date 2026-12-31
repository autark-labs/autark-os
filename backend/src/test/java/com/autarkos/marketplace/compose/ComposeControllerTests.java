package com.autarkos.marketplace.compose;

import java.time.Instant;
import java.util.List;

import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.install.PortAllocator;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ComposeControllerTests {
    private final ApplicationStateService state = mock(ApplicationStateService.class);
    private final AutarkOsJobService jobs = mock(AutarkOsJobService.class);
    private final ComposeProjects projects = mock(ComposeProjects.class);
    private final PortAllocator ports = mock(PortAllocator.class);
    private final ComposeController controller;

    ComposeControllerTests() throws Exception {
        controller = new ComposeController(new ProjectTemplates(), ports, jobs, projects, state, mock(BackupSchedule.class), mock(com.autarkos.marketplace.install.AppTelemetryService.class));
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(), Instant.now()));
        when(ports.isAvailable(anyInt(), eq("tcp"))).thenReturn(true);
    }

    private ComposeController.Review preview(String body) {
        var request = new MockHttpServletRequest();
        request.setContent(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return controller.preview(request);
    }

    @Test
    void allocationHonorsSqlReservationsEvenWhenAnAppCannotBeManaged() {
        when(projects.reservedPorts()).thenReturn(java.util.Set.of(18080));
        assertThat(controller.allocate(0)).isEqualTo(18081);
        assertThatThrownBy(() -> controller.allocate(18080)).hasMessageContaining("in use");
    }

    @Test
    void catalogImageAndYamlOnlyQueueAnApprovedUnchangedReviewOnce() {
        for (String body : List.of("""
                {"template":"freshrss"}
                """, """
                {"name":"Tool","image":"ghcr.io/example/tool:1","webPort":80}
                """, """
                {"name":"Worker","yaml":"services: {worker: {image: busybox}}"}
                """)) {
            var review = preview(body);
            var approved = new ComposeController.Approval(review.id(), true, review.plan().ownerManaged());
            assertThatThrownBy(() -> controller.install(new ComposeController.Approval(review.id(), false, false)))
                    .isInstanceOf(ComposePlan.Invalid.class);
            assertThat(review.plan().ownerManaged()).isEqualTo(body.contains("yaml"));
            assertThatThrownBy(() -> controller.install(new ComposeController.Approval(review.id(), true, !review.plan().ownerManaged())))
                    .hasMessageContaining("manage the Compose file");
            controller.install(approved);
            verify(jobs).startReviewedOnce(eq(review.id()), eq("install_app"), eq(review.id()), anyList(), any());
            assertThatThrownBy(() -> controller.install(approved)).isInstanceOf(ComposePlan.Invalid.class);
        }
        verify(projects, atLeastOnce()).reservedPorts();
        verify(projects, atLeastOnce()).hasTemplate(anyString());
        verifyNoMoreInteractions(projects);
    }

    @Test
    void onlyAReviewedDirectImageCanRequestPlatformHints() {
        var image = preview("{\"name\":\"Worker\",\"image\":\"registry.example.org/worker:2\"}");
        var catalog = preview("{\"template\":\"it-tools\"}");
        controller.platform(image.id());
        verify(projects).platform("registry.example.org/worker:2");
        verify(projects, atLeastOnce()).reservedPorts();
        assertThatThrownBy(() -> controller.platform(catalog.id())).isInstanceOf(ComposePlan.Invalid.class);
        assertThatThrownBy(() -> controller.platform("missing")).isInstanceOf(ComposePlan.Invalid.class);
        verify(projects, atLeastOnce()).hasTemplate(anyString());
        verifyNoMoreInteractions(projects);
    }

    @Test
    void newSqlRegistrationBlocksApprovalEvenBeforeSnapshotRefresh() {
        var review = preview("{\"template\":\"it-tools\"}");
        when(projects.hasTemplate("it-tools")).thenReturn(true);
        var approval = new ComposeController.Approval(review.id(), true, review.plan().ownerManaged());
        assertThatThrownBy(() -> controller.install(approval)).hasMessageContaining("already queued or present");
        verifyNoInteractions(jobs);
    }

    @Test
    void rejectsLostPortOrNewRegistrationBeforeEnqueue() {
        var review = preview("{\"template\":\"it-tools\"}");
        var approval = new ComposeController.Approval(review.id(), true, review.plan().ownerManaged());
        when(ports.isAvailable(review.plan().port(), "tcp")).thenReturn(false);
        assertThatThrownBy(() -> controller.install(approval)).hasMessageContaining("Port 18080 is in use");
        var project = com.autarkos.testsupport.ProjectFixtures.project("project-abc", "Renamed", "Running", "", 0,
                List.of(), "it-tools", List.of("tool"), java.util.Set.of(), false, null, null, List.of(), false, List.of());
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(project).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), Instant.now()));
        assertThatThrownBy(() -> controller.install(approval)).hasMessageContaining("already queued or present");
        assertThatThrownBy(() -> controller.action("foreign", "remove")).isInstanceOf(ComposePlan.Invalid.class);
        verifyNoInteractions(jobs);
        verify(projects, atLeastOnce()).reservedPorts();
        verify(projects, atLeastOnce()).hasTemplate(anyString());
        verifyNoMoreInteractions(projects);
    }

    @Test
    void accessPreviewUsesSavedConfigurationAndRequiresExplicitApproval() throws Exception {
        var plan = preview("{\"template\":\"it-tools\"}").plan().withAddress("192.168.1.4").ownerYaml();
        var saved = new ComposeProjects.Registration("project-a", "instance", plan, "hash", "it-tools", "rev");
        var view = com.autarkos.testsupport.ProjectFixtures.project(saved.id(), plan.name(), "Stopped", plan.address(), plan.port(),
                List.of(), saved.template(), plan.images(), plan.volumes(), false, null, null, List.of(), true, List.of());
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(view).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), Instant.now()));
        when(projects.current(eq(saved.id()), nullable(String.class))).thenReturn(saved);
        assertThatThrownBy(() -> controller.previewAccess(saved.id(), new ComposeController.AccessChange("private", "server", true)))
                .hasMessageContaining("Access changed");
        var review = controller.previewAccess(saved.id(), new ComposeController.AccessChange("lan", "server", true));
        assertThat(review.address()).isEqualTo("http://127.0.0.1:18080");
        assertThat(review.manageYaml()).isTrue();
        assertThatThrownBy(() -> controller.redeploy(saved.id(), new ComposeController.Approval(review.id(), false, true)))
                .hasMessageContaining("Review");
        verifyNoInteractions(jobs);
        controller.redeploy(saved.id(), new ComposeController.Approval(review.id(), true, true));
        verify(jobs).startReviewedOnce(eq(review.id()), eq("save_app_settings"), eq(saved.id()), anyList(), any());
    }

    @Test
    void permanentDeletionNeedsExplicitConfirmationOfTheCurrentApp() throws Exception {
        var plan = preview("{\"template\":\"it-tools\"}").plan();
        var saved = new ComposeProjects.Registration("project-a", "instance", plan, "hash", "it-tools", "revision");
        var view = com.autarkos.testsupport.ProjectFixtures.project(saved.id(), plan.name(), "Running", plan.address(), plan.port(),
                List.of(), saved.template(), plan.images(), plan.volumes(), false, null, null, List.of(), false, List.of());
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(view).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), Instant.now()));
        when(projects.current(saved.id(), null)).thenReturn(saved);
        assertThatThrownBy(() -> controller.delete(saved.id(), new ComposeController.Deletion(false, plan.name())))
                .hasMessageContaining("permanent deletion");
        assertThatThrownBy(() -> controller.delete(saved.id(), new ComposeController.Deletion(true, "Different app")))
                .hasMessageContaining("permanent deletion");
        assertThatThrownBy(() -> controller.action(saved.id(), "delete")).hasMessageContaining("Unsupported");
        verify(jobs, never()).start(any(), any(), any(), any());
        controller.delete(saved.id(), new ComposeController.Deletion(true, plan.name()));
        verify(jobs).start(eq("uninstall_app"), eq(saved.id()), any(), any());
    }

    @Test
    void redeployIsBoundToItsProjectAndReviewAndCanReuseTheOccupiedPort() throws Exception {
        var plan = preview("{\"template\":\"it-tools\"}").plan();
        var saved = new ComposeProjects.Registration("project-a", "instance", plan, "hash", "it-tools", "revision");
        var view = com.autarkos.testsupport.ProjectFixtures.project(saved.id(), plan.name(), "Running", plan.address(), plan.port(),
                List.of(), saved.template(), plan.images(), plan.volumes(), false, null, null, List.of(), false, List.of());
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(view).stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), Instant.now()));
        when(projects.current(saved.id(), "revision")).thenReturn(saved);
        when(ports.isAvailable(anyInt(), eq("tcp"))).thenReturn(false);
        var request = new MockHttpServletRequest();
        request.setContent("""
                {"revision":"revision","name":"Toolbox"}
                """.getBytes());
        var review = controller.previewEdit(saved.id(), request);
        assertThat(review.plan().port()).isEqualTo(plan.port());
        var approval = new ComposeController.Approval(review.id(), true, review.plan().ownerManaged());
        assertThatThrownBy(() -> controller.install(approval)).isInstanceOf(ComposePlan.Invalid.class);
        assertThatThrownBy(() -> controller.redeploy("project-b", approval)).isInstanceOf(ComposePlan.Invalid.class);
        controller.redeploy(saved.id(), approval);
        verify(jobs).startReviewedOnce(eq(review.id()), eq("save_app_settings"), eq(saved.id()), anyList(), any());
        assertThatThrownBy(() -> controller.redeploy(saved.id(), approval)).isInstanceOf(ComposePlan.Invalid.class);
    }
}
