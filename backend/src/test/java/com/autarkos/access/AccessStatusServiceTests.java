package com.autarkos.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.autarkos.api.AppOperationView;
import com.autarkos.apps.ApplicationAction;
import com.autarkos.apps.ApplicationRelationship;
import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.apps.ApplicationView;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.network.tailscale.TailscaleStatus;

class AccessStatusServiceTests {

    @Test
    void localAccessCanBeReadyWithoutTailscale() {
        AccessStatusService service = service(
                TailscaleStatus.notInstalled(),
                List.of(app("appinst_vaultwarden", "Vaultwarden", "local_ready", "http://host:8090", "")));

        AccessStatus status = service.status();

        assertThat(status.mode()).isEqualTo("local_only");
        assertThat(status.tailscale().mode()).isEqualTo("unavailable");
        assertThat(status.tailscale().signedIn()).isFalse();
        assertThat(status.apps()).singleElement().satisfies(app -> {
            assertThat(app.serverCanReach()).isTrue();
            assertThat(app.localUrl()).isEqualTo("http://host:8090");
        });
        assertThat(status.issues()).isEmpty();
    }

    @Test
    void privateSetupDoesNotProveReachabilityOrGrantALaunchAction() {
        var app = app("appinst_vaultwarden", "Vaultwarden", "private_waiting", "", "");
        var status = service(TailscaleStatus.notConnected("Offline"), List.of(app)).status();
        assertThat(status.apps()).singleElement().satisfies(entry -> assertThat(entry.serverCanReach()).isFalse());
        assertThat(status.actions()).extracting(action -> action.id()).doesNotContain("open-appinst_vaultwarden");
    }

    @Test
    void requestedPrivateAccessReportsSignedOutTailscale() {
        AccessStatusService service = service(
                TailscaleStatus.notConnected("Tailscale is waiting for sign in."),
                List.of(app("appinst_vaultwarden", "Vaultwarden", "private_waiting", "http://host:8090", "")));

        AccessStatus status = service.status();

        assertThat(status.mode()).isEqualTo("private_needs_setup");
        assertThat(status.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.scope()).isEqualTo("access");
            assertThat(issue.reasonCode()).isEqualTo("tailscale_not_signed_in");
            assertThat(issue.primaryAction()).isPresent();
        });
        assertThat(status.actions()).extracting(action -> action.id()).contains("open-tailscale-setup");
    }

    @Test
    void missingPrivateMappingKeepsLocalAppUsableWithoutPublishingExpectedPrivateUrl() {
        AccessStatusService service = service(
                new TailscaleStatus(true, true, "connected", "Connected.", "autark-os", "autark-os.tailnet.test", List.of("100.64.0.10"), "tailnet", "user@example.test", true, true, true),
                List.of(app("appinst_vaultwarden", "Vaultwarden", "private_needs_setup", "http://host:8090", "")));

        AccessStatus status = service.status();

        assertThat(status.mode()).isEqualTo("private_needs_setup");
        assertThat(status.apps()).singleElement().satisfies(app -> {
            assertThat(app.localUrl()).isEqualTo("http://host:8090");
            assertThat(app.privateUrl()).isEmpty();
            assertThat(app.serverCanReach()).isTrue();
        });
        assertThat(status.actions())
                .filteredOn(action -> action.id().equals("open-appinst_vaultwarden"))
                .singleElement()
                .satisfies(action -> assertThat(action.href()).contains("http://host:8090"));
    }

    @Test
    void devMockCannotBeMistakenForProductionPrivateReadiness() {
        AccessStatusService service = service(
                new TailscaleStatus(true, true, "dev", "Mocked.", "autark-os-dev", "autark-os-dev.tailnet.test", List.of("100.64.0.10"), "dev-tailnet", "dev@example.test"),
                List.of(app("appinst_vaultwarden", "Vaultwarden", "private_ready", "http://host:8090", "https://autark-os-dev.tailnet.test")));

        AccessStatus status = service.status();

        assertThat(status.mode()).isEqualTo("mocked_dev");
        assertThat(status.tailscale().mode()).isEqualTo("mock");
        assertThat(status.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.severity()).isEqualTo("info");
            assertThat(issue.reasonCode()).isEqualTo("tailscale_mock_dev");
        });
    }

    @Test
    void realPrivateAccessReadyRequiresSignedInTailscaleAndPrivateApp() {
        AccessStatusService service = service(
                new TailscaleStatus(true, true, "connected", "Connected.", "autark-os", "autark-os.tailnet.test", List.of("100.64.0.10"), "tailnet", "user@example.test", true, true, true),
                List.of(app("appinst_vaultwarden", "Vaultwarden", "private_ready", "http://host:8090", "https://autark-os.tailnet.test")));

        AccessStatus status = service.status();

        assertThat(status.mode()).isEqualTo("private_ready");
        assertThat(status.tailscale().mode()).isEqualTo("real");
        assertThat(status.tailscale().magicDnsReady()).isTrue();
        assertThat(status.tailscale().httpsReady()).isTrue();
        assertThat(status.tailscale().serveReady()).isTrue();
        assertThat(status.issues()).isEmpty();
    }

    @Test
    void dnsNameAloneDoesNotProveHttpsOrServeReadiness() {
        var status = service(new TailscaleStatus(true, true, "connected", "Connected.", "host", "host.tailnet.test",
                List.of(), "tailnet", "owner"), List.of()).status();
        assertThat(status.tailscale().httpsReady()).isNotEqualTo(Boolean.TRUE);
        assertThat(status.tailscale().serveReady()).isNotEqualTo(Boolean.TRUE);
        assertThat(status.issues()).isEmpty();
    }

    @Test
    void canonicalAppIssueIsNotRepeatedAsAHostIssue() {
        var base = app("appinst_memos", "Memos", "private_waiting", "http://localhost:5230", "");
        var issue = com.autarkos.api.AutarkOsIssueFactory.accessIssue("private-access-memos", "memos", "warning",
                "private_access_waiting", "Memos needs private setup", "Sign in on this host.",
                com.autarkos.api.AutarkOsAction.route("connect", "Connect this host", "/access?tab=advanced"));
        var withIssue = new ApplicationView(
                "memos", "Memos", "Notes", "", "", "", ApplicationRelationship.MANAGED, "installable",
                "appinst_memos", AppOperationView.idle(), List.of(issue), "Installed", "Managed", "success", "success",
                new ApplicationAction("manage", "Manage", "route", "/apps", null, false, ""), List.of(), base.runtime(), null, List.of(), false);
        assertThat(service(TailscaleStatus.notConnected("Waiting for sign in."), List.of(withIssue)).status().issues())
                .containsExactly(issue);
    }

    private AccessStatusService service(TailscaleStatus tailscaleStatus, List<ApplicationView> apps) {
        return new AccessStatusService(() -> apps, () -> tailscaleStatus, () -> "http://host:8082", () -> Instant.parse("2026-06-20T12:00:00Z"));
    }

    private ApplicationView app(String appInstanceId, String name, String accessState, String localUrl, String privateUrl) {
        String appId = appInstanceId.replace("appinst_", "");
        boolean privateRequested = accessState.startsWith("private_");
        String linkStatus = "private_ready".equals(accessState) ? "verified"
                : "private_waiting".equals(accessState) ? "waiting" : privateRequested ? "missing" : "not_enabled";
        AppRuntimeView runtime = new AppRuntimeView(
                appId, name, "Security", "", "1.0.0", "", ApplicationRuntimeState.READY,
                "/runtime/apps/" + appId, "autark-os-" + appId, localUrl,
                new AccessModels.AppAccessRoute(privateUrl.isBlank() ? localUrl : privateUrl, localUrl,
                        privateUrl.isBlank() ? null : privateUrl, null, "http", null, null, linkStatus, "network"),
                new AccessModels.AccessDesiredState(privateRequested ? "private" : "local", "", localUrl,
                        privateUrl, null, "http", privateRequested ? "required" : "optional", privateRequested, false),
                null, Instant.parse("2026-06-20T12:00:00Z"), "", "backup_disabled",
                null, null, null, null, null, List.of(), null, List.of(), null);
        var open = new ApplicationAction("open", "Open", "external", runtime.accessRoute().primaryOpenUrl(), null, false, "");
        return new ApplicationView(
                appId, name, "Security", "", "", "", ApplicationRelationship.MANAGED, "installable",
                appInstanceId, AppOperationView.idle(), List.of(), "Installed", "Managed", "success", "success",
                new ApplicationAction("manage", "Manage", "route", "/apps", null, false, ""), List.of(open), runtime, null, List.of(), false);
    }
}
