package com.autarkos.marketplace.install;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.autarkos.marketplace.install.models.RuntimeModels;

class AppRuntimeStatusResolverTests {

    private final AppRuntimeStatusResolver resolver = new AppRuntimeStatusResolver();

    @ParameterizedTest
    @CsvSource({
            "http://localhost, 80", "https://localhost, 443", "HTTPS://localhost, 443",
            "http://localhost:8080/path, 8080", "https://localhost:12443/path, 12443",
            "http://[::1]:8090/, 8090", "http://localhost:0, 80"
    })
    void sharesPortInterpretationAcrossRuntimeAndPrivateAccess(String url, int port) {
        assertThat(AppPrivateAccessPorts.portFromUrl(url)).isEqualTo(port);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { " ", "not a url", "http://[", "/relative", "ftp://localhost" })
    void leavesMissingOrUnparseablePortsUnknown(String url) {
        assertThat(AppPrivateAccessPorts.portFromUrl(url)).isNull();
    }

    @Test
    void classifiesContainerRuntimeStatusWithoutLifecycleServiceState() {
        AppRuntimeStatus status = resolver.normalize(List.of(new RuntimeModels.DockerContainerStatus(
                "autark-os-vaultwarden",
                "vaultwarden",
                "running",
                "healthy",
                "Up 1 minute (healthy)",
                "0.0.0.0:8090->80/tcp")));

        assertThat(status.friendlyStatus()).isEqualTo("Ready");
        assertThat(status.healthCheck()).isEqualTo("passing");
        assertThat(status.technicalStatus()).isEqualTo("autark-os-vaultwarden: running (healthy)");
    }

    @Test
    void differentServiceWithSameContainerCountCannotBeReady() {
        var running = new RuntimeModels.DockerContainerStatus("web", "web", "running", "", "Up", "");
        assertThat(resolver.projectStatus(List.of(running), List.of("database"))).isEqualTo("Check services");
        assertThat(resolver.projectStatus(List.of(running), List.of("web"))).isEqualTo("Running");
    }

    @Test
    void neverMarksAnAppReadyWhenARunningServiceHasAnExitedRequiredDependency() {
        AppRuntimeStatus status = resolver.normalize(List.of(
                new RuntimeModels.DockerContainerStatus("app", "app", "running", "", "Up", ""),
                new RuntimeModels.DockerContainerStatus("database", "database", "exited", "", "Exited (1)", "")),
                List.of("app", "database"));

        assertThat(status.friendlyStatus()).isEqualTo("Needs attention");
        assertThat(status.healthCheck()).isEqualTo("incomplete");
        assertThat(status.technicalStatus()).contains("required service is stopped");
    }

    @Test
    void neverMarksAnAppReadyWhenARequiredServiceIsMissingFromDockerObservation() {
        AppRuntimeStatus status = resolver.normalize(List.of(
                new RuntimeModels.DockerContainerStatus("app", "app", "running", "", "Up", "")),
                List.of("app", "database"));

        assertThat(status.friendlyStatus()).isEqualTo("Needs attention");
        assertThat(status.healthCheck()).isEqualTo("incomplete");
        assertThat(status.technicalStatus()).contains("missing required service(s): database");
    }

    @Test
    void reportsCreatedContainersAsStartingRatherThanReady() {
        AppRuntimeStatus status = resolver.normalize(List.of(
                new RuntimeModels.DockerContainerStatus("app", "app", "running", "", "Up", ""),
                new RuntimeModels.DockerContainerStatus("database", "database", "created", "", "Created", "")),
                List.of("app", "database"));

        assertThat(status.friendlyStatus()).isEqualTo("Starting");
        assertThat(status.healthCheck()).isEqualTo("starting");
    }

    @Test
    void startupDeadlineUsesOldestServiceStillStarting() {
        var now = java.time.Instant.now();
        var status = resolver.normalize(List.of(
                new RuntimeModels.DockerContainerStatus("web", "web", "running", "starting", "Up", "", now),
                new RuntimeModels.DockerContainerStatus("db", "db", "running", "starting", "Up", "", now.minusSeconds(30)),
                new RuntimeModels.DockerContainerStatus("cache", "cache", "running", "healthy", "Up", "", now.minusSeconds(600))),
                List.of("web", "db", "cache"));

        assertThat(status.startedAt()).isEqualTo(now.minusSeconds(30));
    }
}
