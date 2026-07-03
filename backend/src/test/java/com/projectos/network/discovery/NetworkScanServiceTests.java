package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.dto.NetworkScanRequest;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.repository.NetworkScanRunRepository;
import com.projectos.network.discovery.scanner.NetworkDiscoveryScanner;
import com.projectos.network.discovery.service.NetworkScanService;

class NetworkScanServiceTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void startsScanAndPersistsScannerFindings() {
        NetworkDeviceRepository deviceRepository = new NetworkDeviceRepository(runtimeLayout());
        NetworkScanService service = new NetworkScanService(
                new NetworkScanRunRepository(runtimeLayout()),
                deviceRepository,
                List.of(new FixedScanner()));

        var run = service.start(new NetworkScanRequest("wlan0", "192.168.1.0/24", "PASSIVE_NEIGHBOR"));

        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.interfaceName()).isEqualTo("wlan0");
        assertThat(run.subnet()).isEqualTo("192.168.1.0/24");
        assertThat(run.summaryJson()).contains("\"devicesFound\":1", "\"observationsFound\":1");
        assertThat(deviceRepository.findAll()).singleElement().satisfies(device -> {
            assertThat(device.primaryIp()).isEqualTo("192.168.1.20");
            assertThat(device.primaryMacAddress()).isEqualTo("aa:bb:cc:dd:ee:ff");
        });
    }

    @Test
    void rejectsPublicAndOversizedSubnets() {
        NetworkScanService service = new NetworkScanService(new NetworkScanRunRepository(runtimeLayout()), new NetworkDeviceRepository(runtimeLayout()), List.of(new FixedScanner()));

        assertThatThrownBy(() -> service.start(new NetworkScanRequest("eth0", "8.8.8.0/24", "PASSIVE_NEIGHBOR")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("private local subnet");
        assertThatThrownBy(() -> service.start(new NetworkScanRequest("eth0", "192.168.0.0/21", "PASSIVE_NEIGHBOR")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("/22 or smaller");
    }

    @Test
    void routesNmapHostDiscoveryModeToMatchingScanner() {
        NetworkDeviceRepository deviceRepository = new NetworkDeviceRepository(runtimeLayout());
        NetworkScanService service = new NetworkScanService(
                new NetworkScanRunRepository(runtimeLayout()),
                deviceRepository,
                List.of(new FixedScanner("NMAP_HOST_DISCOVERY", "NMAP_HOST")));

        var run = service.start(new NetworkScanRequest("wlan0", "192.168.1.0/24", "NMAP_HOST_DISCOVERY"));

        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(deviceRepository.observationsForDevice(deviceRepository.findAll().getFirst().id()))
                .singleElement()
                .satisfies(observation -> assertThat(observation.source()).isEqualTo("NMAP_HOST"));
    }

    @Test
    void failedScannerRunStoresSafeFailureState() {
        NetworkScanService service = new NetworkScanService(
                new NetworkScanRunRepository(runtimeLayout()),
                new NetworkDeviceRepository(runtimeLayout()),
                List.of(new FailingScanner()));

        var run = service.start(new NetworkScanRequest("wlan0", "192.168.1.0/24", "PASSIVE_NEIGHBOR"));

        assertThat(run.status()).isEqualTo("FAILED");
        assertThat(run.errorMessage()).contains("Scanner unavailable");
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }

    private static final class FixedScanner implements NetworkDiscoveryScanner {
        private final String mode;
        private final String source;

        private FixedScanner() {
            this("PASSIVE_NEIGHBOR", "IP_NEIGHBOR");
        }

        private FixedScanner(String mode, String source) {
            this.mode = mode;
            this.source = source;
        }

        @Override
        public String mode() {
            return mode;
        }

        @Override
        public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
            return List.of(new NetworkObservationFinding(
                    null,
                    source,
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

    private static final class FailingScanner implements NetworkDiscoveryScanner {
        @Override
        public String mode() {
            return "PASSIVE_NEIGHBOR";
        }

        @Override
        public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
            throw new IllegalStateException("Scanner unavailable because nmap is missing.");
        }
    }
}
