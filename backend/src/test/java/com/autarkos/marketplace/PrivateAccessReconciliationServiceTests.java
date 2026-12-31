package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationView;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.PrivateAccessReconciliationService;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.network.tailscale.TailscaleServeConfig;
import com.autarkos.network.tailscale.TailscaleServeMapping;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.network.tailscale.TailscaleStatus;

class PrivateAccessReconciliationServiceTests {
    private static final String HTTPS = "https://server.example.ts.net:18080";
    private static final String LOOPBACK = "http://127.0.0.1:18080";
    private static final String LAN = "http://192.168.1.10:18080";
    private final TailscaleService tailscale = mock(TailscaleService.class);
    private final ApplicationStateService state = mock(ApplicationStateService.class);
    private final ApplicationView app = mock(ApplicationView.class);
    private final ComposeProjects.View project = mock(ComposeProjects.View.class);
    private final AppRuntimeView runtime = mock(AppRuntimeView.class);
    private final PrivateAccessReconciliationService reconciliation = new PrivateAccessReconciliationService(state, tailscale);
    private final Instant checkedAt = Instant.now();

    @BeforeEach
    void setup() {
        when(app.managed()).thenReturn(true);
        when(app.id()).thenReturn("project-test");
        when(app.name()).thenReturn("Vaultwarden");
        when(app.project()).thenReturn(project);
        when(project.port()).thenReturn(18080);
        when(project.status()).thenReturn("Running");
        when(project.privateAccess()).thenReturn(true);
        when(app.runtime()).thenReturn(runtime);
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(app), checkedAt));
        when(tailscale.status()).thenReturn(new TailscaleStatus(true, true, "connected", "Connected.",
                "server", "server.example.ts.net.", List.of("100.64.0.2"), "example.ts.net", null, true, true, true));
        mappings(new TailscaleServeMapping(null, HTTPS + "/", 18080, LOOPBACK, 18080));
        route("verified", false);
    }

    @Test
    void countsTheSamePortNodeProxyOnceForBothPrivateAndCombinedAccess() {
        for (boolean lan : List.of(false, true)) {
            route("verified", lan);
            var report = reconciliation.report();
            assertThat(report.status()).isEqualTo("healthy");
            assertThat(report.staleMappings()).isEmpty();
            assertThat(report.apps()).singleElement().satisfies(item -> {
                assertThat(item.appId()).isEqualTo("project-test");
                assertThat(item.status()).isEqualTo("healthy");
                assertThat(item.expectedLocalPort()).isEqualTo(18080);
                assertThat(item.expectedHttpsPort()).isEqualTo(18080);
                assertThat(item.expectedPrivateUrl()).isEqualTo(HTTPS);
                assertThat(item.actualPrivateUrl()).isEqualTo(HTTPS);
                assertThat(item.target()).isEqualTo(LOOPBACK);
                assertThat(item.desiredMapping()).isEqualTo("https:18080 -> 127.0.0.1:18080");
                assertThat(item.verifiedAt()).isEqualTo(checkedAt);
            });
        }
    }

    @Test
    void anObservedMappingCannotPromoteAnUnverifiedApp() {
        for (String status : List.of("waiting", "mismatched", "unknown")) {
            route(status, true);
            var item = reconciliation.report().apps().getFirst();
            assertThat(item.status()).isEqualTo(status);
            assertThat(item.actualPrivateUrl()).isNull();
            assertThat(item.verifiedAt()).isNull();
        }
    }

    @Test
    void keepsTechnicalEvidenceOfOccupiedAndMissingLinks() {
        route("mismatched", false);
        when(project.accessIssue()).thenReturn("Private link target changed.");
        mappings(new TailscaleServeMapping("svc:other", "tcp:18080", 18080, "http://127.0.0.1:8080", 8080));
        var item = reconciliation.report().apps().getFirst();
        assertThat(item.status()).isEqualTo("mismatched");
        assertThat(item.detail()).contains("target changed");
        assertThat(item.liveMappings()).contains("https:18080 -> http://127.0.0.1:8080");
        assertThat(item.verifiedAt()).isNull();
        route("missing", false);
        mappings();
        var missing = reconciliation.report().apps().getFirst();
        assertThat(missing.status()).isEqualTo("missing");
        assertThat(missing.actualPort()).isNull();
        assertThat(missing.actualPrivateUrl()).isNull();
    }

    @Test
    void stoppedAppDoesNotExpectAPrivateMapping() {
        when(project.status()).thenReturn("Stopped");
        mappings();
        var report = reconciliation.report();
        assertThat(report.apps()).isEmpty();
        assertThat(report.staleMappings()).isEmpty();
    }

    @Test
    void unrelatedMappingIsReportedWithoutClaimingOwnership() {
        when(app.managed()).thenReturn(false);
        var report = reconciliation.report();
        assertThat(report.apps()).isEmpty();
        assertThat(report.staleMappings()).singleElement().satisfies(mapping -> {
            assertThat(mapping.servePort()).isEqualTo(18080);
            assertThat(mapping.actionLabel()).isNull();
        });
    }

    @Test
    void staleInventoryCannotClaimAHealthyOrUnassignedRoute() {
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(app), checkedAt, "stale", null, null, true, "stale", null));
        var report = reconciliation.report();
        assertThat(report.status()).isEqualTo("unavailable");
        assertThat(report.apps().getFirst().actualPrivateUrl()).isNull();
        assertThat(report.staleMappings()).isEmpty();
        verifyNoInteractions(tailscale);
    }

    @Test
    void disconnectedOrUnreadableTailscaleSuppressesPreviouslyVerifiedLinks() {
        when(tailscale.serveConfig()).thenReturn(TailscaleServeConfig.unavailable("unavailable", "Unable to check.", List.of()));
        assertThat(reconciliation.report().apps().getFirst().actualPrivateUrl()).isNull();
        when(tailscale.status()).thenReturn(TailscaleStatus.notConnected("Not connected"));
        var item = reconciliation.report().apps().getFirst();
        assertThat(item.status()).isEqualTo("waiting");
        assertThat(item.actionLabel()).isEqualTo("Check Tailscale");
        assertThat(item.actualPrivateUrl()).isNull();
    }

    private void mappings(TailscaleServeMapping... mappings) {
        when(tailscale.serveConfig()).thenReturn(new TailscaleServeConfig(true, "available", "", List.of(mappings), List.of(), checkedAt));
    }

    private void route(String status, boolean lan) {
        String actual = "verified".equals(status) ? HTTPS : null;
        when(runtime.accessRoute()).thenReturn(new AccessModels.AppAccessRoute(actual, lan ? LAN : null, actual,
                LOOPBACK, "http", 18080, 18080, status));
        when(runtime.settings()).thenReturn(new InstallModels.InstallSettings(lan ? LAN : LOOPBACK, HTTPS,
                true, Map.of(), InstallModels.BackupPolicy.defaults(), lan ? "local-and-private" : "private",
                "required", 18080, "http", null, null, null, null, true));
    }
}
