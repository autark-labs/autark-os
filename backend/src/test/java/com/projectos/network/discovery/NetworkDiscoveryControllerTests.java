package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.api.NetworkDiscoveryController;
import com.projectos.network.discovery.dto.NetworkScanRequest;
import com.projectos.network.discovery.model.InterfaceAddressSnapshot;
import com.projectos.network.discovery.model.InterfaceSnapshot;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.repository.NetworkScanRunRepository;
import com.projectos.network.discovery.scanner.NetworkDiscoveryScanner;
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
                new NetworkScanService(new NetworkScanRunRepository(runtimeLayout()), new NetworkDeviceRepository(runtimeLayout()), List.of(new FixedScanner())));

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

    private static final class FixedScanner implements NetworkDiscoveryScanner {
        @Override
        public String mode() {
            return "PASSIVE_NEIGHBOR";
        }

        @Override
        public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
            return List.of(new NetworkObservationFinding(
                    null,
                    "IP_NEIGHBOR",
                    "192.168.1.20",
                    "aa:bb:cc:dd:ee:ff",
                    "Example Vendor",
                    "phone",
                    interfaceName,
                    "REACHABLE",
                    "{}",
                    Instant.parse("2026-07-03T12:00:00Z"),
                    0.8));
        }
    }
}
