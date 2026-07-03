package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.api.NetworkDiscoveryDeviceController;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.model.DeviceIdentityHint;

class NetworkDiscoveryDeviceControllerTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void exposesNetworkDevicesAndObservationEvidence() {
        NetworkDeviceRepository repository = new NetworkDeviceRepository(runtimeLayout());
        NetworkObservationFinding finding = new NetworkObservationFinding(
                null,
                "NMAP_HOST",
                "192.168.1.20",
                "aa:bb:cc:dd:ee:ff",
                "Example Vendor",
                "phone",
                "wlan0",
                "up",
                "{}",
                Instant.parse("2026-07-03T12:00:00Z"),
                0.8);
        String deviceId = repository.upsertDevice(finding, "scan-1");
        repository.addObservations("scan-1", List.of(finding.withDeviceId(deviceId)));
        repository.replaceIdentityHints(deviceId, List.of(new DeviceIdentityHint(
                "",
                deviceId,
                "Google",
                "MEDIA_DEVICE",
                "Likely Google Cast device",
                0.72,
                "mDNS advertised _googlecast._tcp",
                Instant.parse("2026-07-03T12:00:01Z"))));
        NetworkDiscoveryDeviceController controller = new NetworkDiscoveryDeviceController(repository);

        assertThat(controller.devices()).singleElement().satisfies(device -> assertThat(device.id()).isEqualTo(deviceId));
        assertThat(controller.device(deviceId).observations()).singleElement()
                .satisfies(observation -> assertThat(observation.source()).isEqualTo("NMAP_HOST"));
        assertThat(controller.device(deviceId).identityHints()).singleElement()
                .satisfies(hint -> assertThat(hint.modelHint()).contains("Google Cast"));
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
