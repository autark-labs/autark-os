package com.autarkos.network.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationState;
import com.autarkos.testsupport.ProjectFixtures;
import com.autarkos.marketplace.install.PrivateAccessReconciliationService;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.network.tailscale.TailscaleStatus;

class NetworkDiagnosticsServiceTests {
    @Test
    void countsThePrivateAppOnceWhenReconciliationDescribesItsRoute() {
        var tailscale = mock(TailscaleService.class);
        when(tailscale.status()).thenReturn(new TailscaleStatus(true, true, "connected", "", "node", "node.test",
                List.of(), "test", "", true, true, true));
        var applications = mock(ApplicationStateService.class);
        var project = ProjectFixtures.project("project-app", "Example", "Running", "127.0.0.1", 18080,
                List.of(), null, List.of(), java.util.Set.of(), true, "https://node.test:18080", null,
                List.of(), false, List.of());
        when(applications.snapshot()).thenReturn(
                new ApplicationState(List.of(ProjectFixtures.managedProject(project)), Instant.now()));
        var item = new AccessModels.PrivateAccessReconciliationItem(project.id(), project.name(), "healthy",
                "Private link verified", "", null, project.privateUrl(), project.privateUrl(), 18080, 18080,
                "127.0.0.1:18080", 18080, 18080, project.privateUrl(), "", List.of(), "", Instant.now());
        var reconciliation = mock(PrivateAccessReconciliationService.class);
        when(reconciliation.report()).thenReturn(new AccessModels.PrivateAccessReconciliationReport(
                "healthy", "Verified", "", List.of(item), List.of(), Instant.now()));

        var report = new NetworkDiagnosticsService(tailscale, applications, reconciliation).report();

        assertThat(report.appChecks()).hasSize(1);
        assertThat(report.checks()).filteredOn(check -> check.id().equals("private-apps")).singleElement()
                .satisfies(check -> assertThat(check.message()).startsWith("1 app(s)"));
    }

    @Test
    void deliberateLanOnlyUseDoesNotCreateAnOptionalTailscaleWarning() {
        var tailscale = mock(TailscaleService.class);
        when(tailscale.status()).thenReturn(TailscaleStatus.notInstalled());
        when(tailscale.devices()).thenReturn(List.of());
        var reconciliation = mock(PrivateAccessReconciliationService.class);
        when(reconciliation.report()).thenReturn(new AccessModels.PrivateAccessReconciliationReport(
                "healthy", "No private apps", "", List.of(), List.of(), Instant.now()));
        var service = new NetworkDiagnosticsService(tailscale, mock(ApplicationStateService.class), reconciliation);

        var report = service.report();

        assertThat(report.status()).isEqualTo("healthy");
        assertThat(report.headline()).isEqualTo("Network status");
        assertThat(report.checks()).noneMatch(check -> "warning".equals(check.status()));
        when(tailscale.devices()).thenThrow(new IllegalStateException("Device evidence unavailable"));
        assertThatThrownBy(service::report).hasMessageContaining("Device evidence unavailable");
    }
}
