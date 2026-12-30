package com.autarkos.marketplace.compose;

import java.util.List;
import java.util.Map;

import com.autarkos.marketplace.install.models.RuntimeModels.ContainerTelemetry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProjectUsageTests {
    @Test
    void totalsAllServicesOnceAndOmitsIncompleteReadings() {
        var groups = Map.of("inventory", List.of("db", "web"), "missing", List.of("web", "other"),
                "invalid", List.of("worker"), "empty", List.<String>of());
        var samples = List.of(new ContainerTelemetry("db", "10%", "1.5GiB / 4GiB", "", "", ""),
                new ContainerTelemetry("web", "2.0%", "32MiB / 4GiB", "", "", ""),
                new ContainerTelemetry("worker", "--", "--", "", "", ""),
                new ContainerTelemetry("unknown", "50%", "3GiB / 4GiB", "", "", ""));
        assertThat(ProjectUsage.aggregate(groups, samples, 4))
                .containsExactlyEntriesOf(Map.of("inventory", new ProjectUsage(3, 1568L * 1024 * 1024)));
    }

    @Test
    void suppliesLocalDownloadEstimatesForSupportedArchitectures() throws Exception {
        var templates = new ProjectTemplates().list();
        var homebox = templates.stream().filter(template -> template.id().equals("homebox")).findFirst().orElseThrow();
        if (List.of("amd64", "x86_64", "aarch64", "arm64").contains(System.getProperty("os.arch"))) {
            assertThat(homebox.downloadBytes()).isPositive();
        } else {
            assertThat(homebox.downloadBytes()).isNull();
        }
    }
}
