package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.network.discovery.model.DeviceIdentityHint;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.dto.DeviceClaimRequest;
import com.projectos.network.discovery.dto.DeviceRenameRequest;

class NetworkDeviceRepositoryTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void mergesRepeatedSightingsByMacAndPreservesFirstSeen() {
        NetworkDeviceRepository repository = new NetworkDeviceRepository(runtimeLayout());
        Instant firstSeen = Instant.parse("2026-07-03T12:00:00Z");
        Instant secondSeen = Instant.parse("2026-07-03T12:05:00Z");
        NetworkObservationFinding first = finding("192.168.1.20", "aa:bb:cc:dd:ee:ff", "phone", firstSeen);
        NetworkObservationFinding second = finding("192.168.1.44", "aa:bb:cc:dd:ee:ff", "phone-new", secondSeen);

        String firstDeviceId = repository.upsertDevice(first, "scan-1");
        String secondDeviceId = repository.upsertDevice(second, "scan-2");

        assertThat(secondDeviceId).isEqualTo(firstDeviceId);
        assertThat(repository.findAll()).singleElement().satisfies(device -> {
            assertThat(device.id()).isEqualTo(firstDeviceId);
            assertThat(device.primaryIp()).isEqualTo("192.168.1.44");
            assertThat(device.hostname()).isEqualTo("phone-new");
            assertThat(device.firstSeenAt()).isEqualTo(firstSeen);
            assertThat(device.lastSeenAt()).isEqualTo(secondSeen);
        });
    }

    @Test
    void storesObservationForEachScanFinding() {
        NetworkDeviceRepository repository = new NetworkDeviceRepository(runtimeLayout());
        NetworkObservationFinding finding = finding("192.168.1.20", "aa:bb:cc:dd:ee:ff", "phone", Instant.parse("2026-07-03T12:00:00Z"));
        String deviceId = repository.upsertDevice(finding, "scan-1");

        repository.addObservations("scan-1", List.of(finding.withDeviceId(deviceId)));

        assertThat(repository.observationsForDevice(deviceId)).singleElement().satisfies(observation -> {
            assertThat(observation.scanRunId()).isEqualTo("scan-1");
            assertThat(observation.ip()).isEqualTo("192.168.1.20");
            assertThat(observation.macAddress()).isEqualTo("aa:bb:cc:dd:ee:ff");
            assertThat(observation.interfaceName()).isEqualTo("wlan0");
        });
    }

    @Test
    void storesAndReturnsIdentityHintsForDevice() {
        NetworkDeviceRepository repository = new NetworkDeviceRepository(runtimeLayout());
        NetworkObservationFinding finding = finding("192.168.1.20", "aa:bb:cc:dd:ee:ff", "front-door-ring", Instant.parse("2026-07-03T12:00:00Z"));
        String deviceId = repository.upsertDevice(finding, "scan-1");

        repository.replaceIdentityHints(deviceId, List.of(new DeviceIdentityHint(
                "",
                deviceId,
                "Ring",
                "DOORBELL",
                "Likely Ring doorbell",
                0.78,
                "Hostname contains ring; Amazon/Ring-family vendor",
                Instant.parse("2026-07-03T12:00:01Z"))));

        assertThat(repository.identityHintsForDevice(deviceId)).singleElement().satisfies(hint -> {
            assertThat(hint.id()).isNotBlank();
            assertThat(hint.brand()).isEqualTo("Ring");
            assertThat(hint.deviceType()).isEqualTo("DOORBELL");
            assertThat(hint.reason()).contains("Hostname contains ring");
        });
    }

    @Test
    void claimDeviceStoresUserIdentityAndPreservesClassifierHints() {
        NetworkDeviceRepository repository = new NetworkDeviceRepository(runtimeLayout());
        NetworkObservationFinding finding = finding("192.168.1.30", "aa:bb:cc:dd:ee:11", "front-door-ring", Instant.parse("2026-07-03T12:00:00Z"));
        String deviceId = repository.upsertDevice(finding, "scan-1");
        repository.replaceIdentityHints(deviceId, List.of(new DeviceIdentityHint(
                "",
                deviceId,
                "Ring",
                "DOORBELL",
                "Likely Ring doorbell",
                0.78,
                "Hostname contains ring",
                Instant.parse("2026-07-03T12:00:01Z"))));

        repository.claimDevice(deviceId, new DeviceClaimRequest("Front Door", "CAMERA", "Reolink", "Porch camera"), Instant.parse("2026-07-03T12:01:00Z"));

        assertThat(repository.findById(deviceId)).get().satisfies(device -> {
            assertThat(device.displayName()).isEqualTo("Front Door");
            assertThat(device.deviceType()).isEqualTo("CAMERA");
            assertThat(device.brand()).isEqualTo("Reolink");
            assertThat(device.notes()).isEqualTo("Porch camera");
            assertThat(device.claimed()).isTrue();
        });
        assertThat(repository.identityHintsForDevice(deviceId)).singleElement()
                .satisfies(hint -> assertThat(hint.brand()).isEqualTo("Ring"));
    }

    @Test
    void renameDeviceUpdatesUserFacingFieldsOnly() {
        NetworkDeviceRepository repository = new NetworkDeviceRepository(runtimeLayout());
        String deviceId = repository.upsertDevice(finding("192.168.1.31", "aa:bb:cc:dd:ee:12", "unknown-camera", Instant.parse("2026-07-03T12:00:00Z")), "scan-1");
        repository.claimDevice(deviceId, new DeviceClaimRequest("Old Name", "CAMERA", "Reolink", "Old notes"), Instant.parse("2026-07-03T12:01:00Z"));

        repository.renameDevice(deviceId, new DeviceRenameRequest("Driveway Camera", "Watches the driveway"), Instant.parse("2026-07-03T12:02:00Z"));

        assertThat(repository.findById(deviceId)).get().satisfies(device -> {
            assertThat(device.displayName()).isEqualTo("Driveway Camera");
            assertThat(device.deviceType()).isEqualTo("CAMERA");
            assertThat(device.brand()).isEqualTo("Reolink");
            assertThat(device.notes()).isEqualTo("Watches the driveway");
        });
    }

    @Test
    void ignoredDevicesAreHiddenFromDefaultInventoryButStillAvailableToInternals() {
        NetworkDeviceRepository repository = new NetworkDeviceRepository(runtimeLayout());
        String deviceId = repository.upsertDevice(finding("192.168.1.32", "aa:bb:cc:dd:ee:13", "ignored-device", Instant.parse("2026-07-03T12:00:00Z")), "scan-1");

        repository.setIgnored(deviceId, true, Instant.parse("2026-07-03T12:01:00Z"));

        assertThat(repository.findAll()).isEmpty();
        assertThat(repository.findAllIncludingIgnored()).singleElement()
                .satisfies(device -> assertThat(device.ignored()).isTrue());
        assertThat(repository.knownIpsInSubnet("192.168.1.0/24")).containsExactly("192.168.1.32");
    }

    private NetworkObservationFinding finding(String ip, String macAddress, String hostname, Instant observedAt) {
        return new NetworkObservationFinding(
                null,
                "IP_NEIGHBOR",
                ip,
                macAddress,
                "Example Vendor",
                hostname,
                "wlan0",
                "REACHABLE",
                "{}",
                observedAt,
                0.8);
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
