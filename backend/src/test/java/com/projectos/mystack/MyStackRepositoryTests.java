package com.projectos.mystack;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.mystack.model.ReplacementStatus;
import com.projectos.mystack.repository.MyStackRepository;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.dto.DeviceClaimRequest;

class MyStackRepositoryTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void claimedDeviceCreatesLinkedStackItemWithLastSeen() {
        NetworkDeviceRepository deviceRepository = new NetworkDeviceRepository(runtimeLayout());
        MyStackRepository repository = new MyStackRepository(runtimeLayout());
        String deviceId = deviceRepository.upsertDevice(finding("front-door-ring", "Ring", "192.168.1.50"), "scan-1");
        deviceRepository.claimDevice(deviceId, new DeviceClaimRequest("Front Door", "DOORBELL", "Ring", "Front porch"), Instant.parse("2026-07-03T12:01:00Z"));

        repository.upsertDeviceItem(deviceRepository.findById(deviceId).orElseThrow(), Instant.parse("2026-07-03T12:02:00Z"));

        assertThat(repository.findAll()).singleElement().satisfies(item -> {
            assertThat(item.stackItemType()).isEqualTo("DEVICE");
            assertThat(item.linkedDeviceId()).isEqualTo(deviceId);
            assertThat(item.displayName()).isEqualTo("Front Door");
            assertThat(item.category()).isEqualTo("CAMERA");
            assertThat(item.lastSeenAt()).isEqualTo(Instant.parse("2026-07-03T12:00:00Z"));
            assertThat(item.replacementStatus()).isEqualTo(ReplacementStatus.NOT_REVIEWED.name());
        });
    }

    @Test
    void ignoredDeviceDoesNotDeleteLinkedStackItem() {
        NetworkDeviceRepository deviceRepository = new NetworkDeviceRepository(runtimeLayout());
        MyStackRepository repository = new MyStackRepository(runtimeLayout());
        String deviceId = deviceRepository.upsertDevice(finding("living-room-nest", "Google", "192.168.1.51"), "scan-1");
        deviceRepository.claimDevice(deviceId, new DeviceClaimRequest("Living Room", "THERMOSTAT", "Google Nest", "Main floor"), Instant.parse("2026-07-03T12:01:00Z"));
        repository.upsertDeviceItem(deviceRepository.findById(deviceId).orElseThrow(), Instant.parse("2026-07-03T12:02:00Z"));

        deviceRepository.setIgnored(deviceId, true, Instant.parse("2026-07-03T12:03:00Z"));

        assertThat(deviceRepository.findAll()).isEmpty();
        assertThat(repository.findAll()).singleElement()
                .satisfies(item -> assertThat(item.linkedDeviceId()).isEqualTo(deviceId));
    }

    @Test
    void replacementLabelsAreConservativeForRingAndNestDevices() {
        NetworkDeviceRepository deviceRepository = new NetworkDeviceRepository(runtimeLayout());
        MyStackRepository repository = new MyStackRepository(runtimeLayout());
        String ringId = deviceRepository.upsertDevice(finding("front-door-ring", "Ring", "192.168.1.52"), "scan-1");
        String nestId = deviceRepository.upsertDevice(finding("living-room-nest", "Google", "192.168.1.53"), "scan-1");
        deviceRepository.claimDevice(ringId, new DeviceClaimRequest("Front Door", "DOORBELL", "Ring", ""), Instant.parse("2026-07-03T12:01:00Z"));
        deviceRepository.claimDevice(nestId, new DeviceClaimRequest("Living Room", "THERMOSTAT", "Google Nest", ""), Instant.parse("2026-07-03T12:01:00Z"));

        repository.upsertDeviceItem(deviceRepository.findById(ringId).orElseThrow(), Instant.parse("2026-07-03T12:02:00Z"));
        repository.upsertDeviceItem(deviceRepository.findById(nestId).orElseThrow(), Instant.parse("2026-07-03T12:02:00Z"));

        assertThat(repository.findAll()).anySatisfy(item -> {
            assertThat(item.linkedDeviceId()).isEqualTo(ringId);
            assertThat(item.cloudDependencyRisk()).isEqualTo("HIGH");
            assertThat(item.replacementCandidate()).isTrue();
            assertThat(item.replacementSummary()).contains("local-first camera");
        }).anySatisfy(item -> {
            assertThat(item.linkedDeviceId()).isEqualTo(nestId);
            assertThat(item.cloudDependencyRisk()).isEqualTo("MEDIUM");
            assertThat(item.replacementCandidate()).isTrue();
            assertThat(item.replacementSummary()).contains("thermostat");
        });
    }

    @Test
    void userCanMarkReplacementDecision() {
        NetworkDeviceRepository deviceRepository = new NetworkDeviceRepository(runtimeLayout());
        MyStackRepository repository = new MyStackRepository(runtimeLayout());
        String deviceId = deviceRepository.upsertDevice(finding("front-door-ring", "Ring", "192.168.1.54"), "scan-1");
        deviceRepository.claimDevice(deviceId, new DeviceClaimRequest("Front Door", "DOORBELL", "Ring", ""), Instant.parse("2026-07-03T12:01:00Z"));
        String itemId = repository.upsertDeviceItem(deviceRepository.findById(deviceId).orElseThrow(), Instant.parse("2026-07-03T12:02:00Z")).id();

        repository.updateReplacementStatus(itemId, ReplacementStatus.KEEP, Instant.parse("2026-07-03T12:03:00Z"));

        assertThat(repository.findById(itemId)).get()
                .satisfies(item -> assertThat(item.replacementStatus()).isEqualTo(ReplacementStatus.KEEP.name()));
    }

    private NetworkObservationFinding finding(String hostname, String vendor, String ip) {
        return new NetworkObservationFinding(
                null,
                "IP_NEIGHBOR",
                ip,
                "aa:bb:cc:dd:ee:" + ip.substring(ip.lastIndexOf('.') + 1),
                vendor,
                hostname,
                "wlan0",
                "REACHABLE",
                "{}",
                Instant.parse("2026-07-03T12:00:00Z"),
                0.8);
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
