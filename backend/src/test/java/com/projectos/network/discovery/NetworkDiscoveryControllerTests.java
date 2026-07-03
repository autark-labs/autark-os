package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.api.NetworkDiscoveryController;
import com.projectos.network.discovery.dto.NetworkScanRequest;
import com.projectos.network.discovery.model.InterfaceAddressSnapshot;
import com.projectos.network.discovery.model.InterfaceSnapshot;
import com.projectos.network.discovery.repository.NetworkScanRunRepository;
import com.projectos.network.discovery.service.NetworkInterfaceService;
import com.projectos.network.discovery.service.NetworkScanService;

class NetworkDiscoveryControllerTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void exposesInterfacesAndScanRuns() {
        NetworkDiscoveryController controller = new NetworkDiscoveryController(
                new NetworkInterfaceService(() -> List.of(new InterfaceSnapshot(
                        "eth0",
                        "eth0",
                        true,
                        false,
                        false,
                        List.of(new InterfaceAddressSnapshot("192.168.1.20", 24))))),
                new NetworkScanService(new NetworkScanRunRepository(runtimeLayout())));

        assertThat(controller.interfaces()).singleElement().satisfies(candidate -> {
            assertThat(candidate.name()).isEqualTo("eth0");
            assertThat(candidate.recommended()).isTrue();
        });

        var scan = controller.startScan(new NetworkScanRequest("eth0", "192.168.1.0/24", "PASSIVE_NEIGHBOR"));

        assertThat(controller.scans()).extracting("id").containsExactly(scan.id());
        assertThat(controller.scan(scan.id()).status()).isEqualTo("COMPLETED");
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
