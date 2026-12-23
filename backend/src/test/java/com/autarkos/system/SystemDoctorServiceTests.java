package com.autarkos.system;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.testsupport.JpaTestRepositories;

class SystemDoctorServiceTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void readinessAllowsAdvancedCompletionWhenOnlyDockerAndPrivateAccessNeedSetup() {
        SystemDoctorService service = service(List.of(
                ok("service-user"),
                ok("runtime-root"),
                warn("docker", "Docker", "Docker is not installed.", "Install Docker"),
                warn("tailscale", "Tailscale", "Tailscale is not connected.", "tailscale up"),
                neutral("tailscale-operator"),
                ok("systemd")));

        SystemSetupModels.SystemDoctorStatus status = service.status();

        assertThat(status.readiness().status()).isEqualTo("apps_need_docker");
        assertThat(status.readiness().canCompleteOnboarding()).isTrue();
        assertThat(status.readiness().finishAnywayRequiresAdvanced()).isTrue();
        assertThat(status.readiness().groups())
                .anySatisfy(group -> {
                    assertThat(group.id()).isEqualTo("app-installs");
                    assertThat(group.status()).isEqualTo("warning");
                })
                .anySatisfy(group -> {
                    assertThat(group.id()).isEqualTo("private-access");
                    assertThat(group.status()).isEqualTo("warning");
                });
    }

    @Test
    void optionalPrivateSetupDoesNotRequireAdvancedFinishOrHideOtherWarnings() {
        var missing = warn("tailscale", "Tailscale", "Not installed", null);
        var ready = service(List.of(ok("runtime-root"), ok("docker"), missing)).status().readiness();
        assertThat(ready.status()).isEqualTo("private_access_needs_tailscale");
        assertThat(ready.finishAnywayRequiresAdvanced()).isFalse();
        var offline = service(List.of(missing, warn("internet", "Internet", "Unavailable", null))).status().readiness();
        assertThat(offline.finishAnywayRequiresAdvanced()).isTrue();
    }

    @Test
    void readinessBlocksCompletionWhenRuntimeStorageIsNotUsable() {
        SystemDoctorService service = service(List.of(
                ok("service-user"),
                warn("runtime-root", "Runtime storage", "Autark-OS cannot write to storage.", "Repair permissions"),
                ok("docker"),
                ok("tailscale"),
                ok("tailscale-operator"),
                ok("systemd")));

        SystemSetupModels.SystemDoctorStatus status = service.status();

        assertThat(status.readiness().status()).isEqualTo("storage_needs_review");
        assertThat(status.readiness().canCompleteOnboarding()).isFalse();
        assertThat(status.readiness().finishAnywayRequiresAdvanced()).isFalse();
    }

    private SystemDoctorService service(List<SystemSetupModels.SystemSetupCheck> setupChecks) {
        RuntimeLayout runtimeLayout = runtimeLayout();
        ProjectSettingsRepository repository = JpaTestRepositories.projectSettingsRepository(runtimeLayout);
        return new SystemDoctorService(new FakeSystemSetupService(setupChecks), repository, runtimeLayout);
    }

    private RuntimeLayout runtimeLayout() {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }

    private static SystemSetupModels.SystemSetupCheck ok(String id) {
        return new SystemSetupModels.SystemSetupCheck(id, label(id), "ok", label(id) + " is ready.", "", null, null);
    }

    private static SystemSetupModels.SystemSetupCheck warn(String id, String label, String message, String actionCommand) {
        return new SystemSetupModels.SystemSetupCheck(id, label, "warning", message, "", "Fix " + label, actionCommand);
    }

    private static SystemSetupModels.SystemSetupCheck neutral(String id) {
        return new SystemSetupModels.SystemSetupCheck(id, label(id), "neutral", label(id) + " is waiting.", "", null, null);
    }

    private static String label(String id) {
        return switch (id) {
            case "runtime-root" -> "Runtime storage";
            case "tailscale-operator" -> "Tailscale Serve permission";
            default -> id;
        };
    }

    private static class FakeSystemSetupService extends SystemSetupService {
        private final List<SystemSetupModels.SystemSetupCheck> checks;

        private FakeSystemSetupService(List<SystemSetupModels.SystemSetupCheck> checks) {
            super(null, null, command -> new CommandResult(0, ""));
            this.checks = checks;
        }

        @Override
        public SystemSetupModels.SystemSetupStatus status() {
            return new SystemSetupModels.SystemSetupStatus(
                    "needs_admin_setup",
                    "Autark-OS needs host setup",
                    "Review setup.",
                    "operator",
                    "autarkos",
                    false,
                    "default",
                    "8082",
                    "/",
                    "not installed",
                    "not installed",
                    "current-instance",
                    "homelab-box",
                    new SystemSetupModels.SystemSetupExistingInstallReport(false, false, "ok", "No existing Autark-OS install found", "No existing Autark-OS install found.", java.util.List.of(), java.util.List.of()),
                    "sudo install-autark-os-service.sh",
                    checks,
                    java.time.Instant.now());
        }
    }
}
