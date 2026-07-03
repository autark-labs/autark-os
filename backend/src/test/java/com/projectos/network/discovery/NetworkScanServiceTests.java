package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.dto.NetworkScanRequest;
import com.projectos.network.discovery.repository.NetworkScanRunRepository;
import com.projectos.network.discovery.service.NetworkScanService;

class NetworkScanServiceTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void startsAndCompletesValidatedNoopScanRun() {
        NetworkScanService service = new NetworkScanService(new NetworkScanRunRepository(runtimeLayout()));

        var run = service.start(new NetworkScanRequest("wlan0", "192.168.1.0/24", "PASSIVE_NEIGHBOR"));

        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.interfaceName()).isEqualTo("wlan0");
        assertThat(run.subnet()).isEqualTo("192.168.1.0/24");
        assertThat(run.summaryJson()).contains("devicesFound");
    }

    @Test
    void rejectsPublicAndOversizedSubnets() {
        NetworkScanService service = new NetworkScanService(new NetworkScanRunRepository(runtimeLayout()));

        assertThatThrownBy(() -> service.start(new NetworkScanRequest("eth0", "8.8.8.0/24", "PASSIVE_NEIGHBOR")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("private local subnet");
        assertThatThrownBy(() -> service.start(new NetworkScanRequest("eth0", "192.168.0.0/21", "PASSIVE_NEIGHBOR")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("/22 or smaller");
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
