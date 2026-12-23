package com.autarkos.system;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.autarkos.api.AutarkOsAction;
import com.autarkos.api.AutarkOsIssue;
import com.autarkos.api.AutarkOsIssueFactory;
import com.autarkos.api.AppOperationView;
import com.autarkos.apps.ApplicationAction;
import com.autarkos.apps.ApplicationRelationship;
import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.apps.ApplicationView;
import com.autarkos.backups.BackupModels;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.models.AccessModels;

class SystemSummaryServiceTests {

    @Test
    void aggregatesAppCountsAndIssuesForHome() {
        AutarkOsIssue missingIssue = AutarkOsIssueFactory.appIssue(
                "app-missing-vaultwarden",
                "vaultwarden",
                "critical",
                "app_missing_container",
                "Vaultwarden is missing",
                "Autark-OS cannot find the container for this app.",
                AutarkOsAction.post("repair-vaultwarden", "Repair", "/api/apps/vaultwarden/repair", false, false));
        ApplicationView ready = app("appinst_homepage", "homepage", "Homepage", ApplicationRuntimeState.READY, "http://localhost:3000", List.of());
        ApplicationView missing = app("appinst_vaultwarden", "vaultwarden", "Vaultwarden", ApplicationRuntimeState.MISSING, "", List.of(missingIssue));
        SystemSummaryService service = new SystemSummaryService(
                () -> List.of(ready, missing),
                () -> ProjectSettings.defaults("autark-os-test"),
                () -> new AutarkOsIdentity("pos_test", "autark-os-test", "/runtime", "sha256:test", Instant.parse("2026-06-20T12:00:00Z"), 1),
                () -> setupStatus("ready", "Docker 29.6.0"),
                () -> "http://192.168.122.50:8082",
                () -> Instant.parse("2026-06-20T13:00:00Z"));

        SystemSummaryModels.SystemSummary summary = service.summary();

        assertThat(service.issues(setupStatus("ready", "Docker 29.6.0"))).isEqualTo(summary.issues());
        assertThat(summary.deviceName()).isEqualTo("autark-os-test");
        assertThat(summary.instanceId()).isEqualTo("pos_test");
        assertThat(summary.lanUrl()).isEqualTo("http://192.168.122.50:8082");
        assertThat(summary.docker().ready()).isTrue();
        assertThat(summary.apps().installed()).isEqualTo(2);
        assertThat(summary.apps().running()).isEqualTo(1);
        assertThat(summary.apps().needsAttention()).isEqualTo(1);
        assertThat(summary.apps().readyToOpen()).singleElement().satisfies(app -> {
            assertThat(app.appInstanceId()).isEqualTo("appinst_homepage");
            assertThat(app.name()).isEqualTo("Homepage");
            assertThat(app.url()).isEqualTo("http://localhost:3000");
        });
        assertThat(summary.issues()).containsExactly(missingIssue);
        assertThat(summary.updatedAt()).isEqualTo(Instant.parse("2026-06-20T13:00:00Z"));
    }

    @Test
    void reportsDockerUnavailableFromSetupStatus() {
        SystemSummaryService service = new SystemSummaryService(
                List::of,
                () -> ProjectSettings.defaults("autark-os-test"),
                () -> new AutarkOsIdentity("pos_test", "autark-os-test", "/runtime", "sha256:test", Instant.parse("2026-06-20T12:00:00Z"), 1),
                () -> setupStatus("needs_admin_setup", "not installed"),
                () -> "http://localhost:8082",
                Instant::now);

        SystemSummaryModels.SystemSummary summary = service.summary();

        assertThat(summary.docker().ready()).isFalse();
        assertThat(summary.issues()).anySatisfy(issue -> {
            assertThat(issue.scope()).isEqualTo("system");
            assertThat(issue.reasonCode()).isEqualTo("docker_unavailable");
        });
    }

    @Test
    void reportsBackupProtectionOnlyWhenAManagedAppHasARestorePoint() {
        ApplicationView protectedApp = app(
                "appinst_vaultwarden",
                "vaultwarden",
                "Vaultwarden",
                ApplicationRuntimeState.READY,
                "http://localhost:8090",
                List.of(),
                "protected_by_restore_point");
        SystemSummaryService service = new SystemSummaryService(
                () -> List.of(protectedApp),
                () -> ProjectSettings.defaults("autark-os-test"),
                () -> new AutarkOsIdentity("pos_test", "autark-os-test", "/runtime", "sha256:test", Instant.parse("2026-06-20T12:00:00Z"), 1),
                () -> setupStatus("ready", "Docker 29.6.0"),
                () -> "http://localhost:8082",
                Instant::now);

        SystemSummaryModels.SystemSummary summary = service.summary();

        assertThat(summary.backups().state()).isEqualTo("protected_by_restore_point");
    }

    @Test
    void reportsAnUnavailableExternalBackupDriveBeforeClaimingProtection() {
        SystemSummaryService service = new SystemSummaryService(
                List::of,
                () -> ProjectSettings.defaults("autark-os-test"),
                () -> new AutarkOsIdentity("pos_test", "autark-os-test", "/runtime", "sha256:test", Instant.parse("2026-06-20T12:00:00Z"), 1),
                () -> setupStatus("ready", "Docker 29.6.0"),
                () -> null,
                () -> "http://localhost:8082",
                Instant::now,
                () -> new BackupModels.BackupDestination("external", "missing", "/mnt/backups/autark-os", "/mnt/backups", "uuid:expected", "ext4", false, false, 0, true, "Reconnect the approved backup drive.", "Reconnect drive", Instant.now()));

        SystemSummaryModels.SystemSummary summary = service.summary();

        assertThat(summary.backups().state()).isEqualTo("destination_unavailable");
        assertThat(summary.backups().summary()).contains("Reconnect the approved backup drive");
    }

    @Test
    void usesCanonicalSetupProgressWhenAvailable() {
        SystemSummaryService service = new SystemSummaryService(
                List::of,
                () -> ProjectSettings.defaults("autark-os-test"),
                () -> new AutarkOsIdentity("pos_test", "autark-os-test", "/runtime", "sha256:test", Instant.parse("2026-06-20T12:00:00Z"), 1),
                () -> setupStatus("ready", "Docker 29.6.0"),
                () -> new SetupProgressModels.SetupProgress(1, List.of("welcome"), List.of("tailscale_connect"), "host_check", false, Instant.parse("2026-06-20T12:00:00Z")),
                () -> "http://localhost:8082",
                Instant::now);

        SystemSummaryModels.SystemSummary summary = service.summary();

        assertThat(summary.setup().complete()).isFalse();
        assertThat(summary.setup().status()).isEqualTo("in_progress");
        assertThat(summary.setup().nextStep()).isEqualTo("host_check");
    }

    private ApplicationView app(String appInstanceId, String catalogAppId, String name, ApplicationRuntimeState status, String url, List<AutarkOsIssue> issues) {
        return app(appInstanceId, catalogAppId, name, status, url, issues, "backup_disabled");
    }

    private ApplicationView app(String appInstanceId, String catalogAppId, String name, ApplicationRuntimeState status, String url, List<AutarkOsIssue> issues, String backupState) {
        AppRuntimeView runtime = new AppRuntimeView(
                catalogAppId, name, "General", "", "1.0.0", "", status,
                "/runtime/apps/" + catalogAppId, "autark-os-" + catalogAppId, url,
                new AccessModels.AppAccessRoute(url, url, null, null, "http", null, null, "not_enabled", "local"),
                null, null, Instant.parse("2026-06-20T12:30:00Z"), "", backupState,
                null, null, null, null, null, List.of(), null, List.of());
        return new ApplicationView(
                catalogAppId, name, "General", "", "", "", ApplicationRelationship.MANAGED, "installable",
                appInstanceId, AppOperationView.idle(), issues, "Installed", "Managed", "success", "success",
                new ApplicationAction("manage", "Manage", "route", "/apps", null, false, ""), List.of(), runtime, null, List.of(), false);
    }

    private SystemSetupModels.SystemSetupStatus setupStatus(String status, String dockerVersion) {
        return new SystemSetupModels.SystemSetupStatus(
                status,
                "Setup",
                "Setup summary",
                "test",
                "autarkos",
                true,
                "test",
                "8082",
                "/",
                dockerVersion,
                "not installed",
                "current-instance",
                "homelab-box",
                new SystemSetupModels.SystemSetupExistingInstallReport(false, true, "ok", "No existing Autark-OS install found", "No existing Autark-OS install found.", List.of(), List.of()),
                "install",
                List.of(),
                Instant.parse("2026-06-20T12:00:00Z"));
    }
}
