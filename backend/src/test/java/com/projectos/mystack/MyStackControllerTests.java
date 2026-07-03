package com.projectos.mystack;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.projectos.marketplace.runtime.ProjectOsRuntimeProperties;
import com.projectos.marketplace.runtime.RuntimeLayout;
import com.projectos.mystack.api.MyStackController;
import com.projectos.mystack.api.MyStackController.ReplacementStatusRequest;
import com.projectos.mystack.model.ReplacementStatus;
import com.projectos.mystack.repository.MyStackRepository;
import com.projectos.activity.ActivityLogRepository;
import com.projectos.activity.ActivityLogService;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.service.NetworkDeviceActionService;
import com.projectos.network.discovery.dto.DeviceClaimRequest;

class MyStackControllerTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void listsStackItemsAndUpdatesReplacementStatus() {
        NetworkDeviceRepository deviceRepository = new NetworkDeviceRepository(runtimeLayout());
        MyStackRepository repository = new MyStackRepository(runtimeLayout());
        String deviceId = deviceRepository.upsertDevice(new NetworkObservationFinding(
                null,
                "IP_NEIGHBOR",
                "192.168.1.61",
                "aa:bb:cc:dd:ee:61",
                "Ring",
                "front-door-ring",
                "wlan0",
                "REACHABLE",
                "{}",
                Instant.parse("2026-07-03T12:00:00Z"),
                0.8), "scan-1");
        deviceRepository.claimDevice(deviceId, new DeviceClaimRequest("Front Door", "DOORBELL", "Ring", ""), Instant.parse("2026-07-03T12:01:00Z"));
        String itemId = repository.upsertDeviceItem(deviceRepository.findById(deviceId).orElseThrow(), Instant.parse("2026-07-03T12:02:00Z")).id();
        MyStackController controller = new MyStackController(repository, new NetworkDeviceActionService(
                deviceRepository,
                repository,
                new ActivityLogService(new ActivityLogRepository(runtimeLayout()))));

        assertThat(controller.items()).singleElement().satisfies(item -> {
            assertThat(item.linkedDeviceId()).isEqualTo(deviceId);
            assertThat(item.replacementCandidate()).isTrue();
        });

        assertThat(controller.updateReplacementStatus(itemId, new ReplacementStatusRequest(ReplacementStatus.DO_NOT_REPLACE)).ok()).isTrue();
        assertThat(controller.items()).singleElement()
                .satisfies(item -> assertThat(item.replacementStatus()).isEqualTo(ReplacementStatus.DO_NOT_REPLACE.name()));
    }

    private RuntimeLayout runtimeLayout() {
        ProjectOsRuntimeProperties properties = new ProjectOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        return new RuntimeLayout(properties);
    }
}
