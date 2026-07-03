package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.model.NetworkScanRun;
import com.projectos.network.discovery.repository.NetworkScanRunRepository;

class NetworkScanRunRepositoryTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void createsUpdatesAndListsScanRunsNewestFirst() {
        NetworkScanRunRepository repository = new NetworkScanRunRepository(runtimeLayout());
        Instant firstStart = Instant.parse("2026-07-03T12:00:00Z");
        Instant secondStart = Instant.parse("2026-07-03T12:01:00Z");

        NetworkScanRun first = repository.create("scan-1", firstStart, "PASSIVE_NEIGHBOR", "192.168.1.0/24", "wlan0", "local-user");
        NetworkScanRun second = repository.create("scan-2", secondStart, "PASSIVE_NEIGHBOR", "192.168.2.0/24", "eth0", "local-user");
        repository.complete(first.id(), Instant.parse("2026-07-03T12:00:03Z"), "{\"devicesFound\":0}");
        repository.fail(second.id(), Instant.parse("2026-07-03T12:01:03Z"), "Scan timed out.");

        assertThat(repository.findById(first.id())).hasValueSatisfying(run -> {
            assertThat(run.status()).isEqualTo("COMPLETED");
            assertThat(run.completedAt()).isEqualTo(Instant.parse("2026-07-03T12:00:03Z"));
            assertThat(run.summaryJson()).isEqualTo("{\"devicesFound\":0}");
        });
        assertThat(repository.findById(second.id())).hasValueSatisfying(run -> {
            assertThat(run.status()).isEqualTo("FAILED");
            assertThat(run.errorMessage()).isEqualTo("Scan timed out.");
        });
        assertThat(repository.findAll()).extracting(NetworkScanRun::id).containsExactly("scan-2", "scan-1");
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
