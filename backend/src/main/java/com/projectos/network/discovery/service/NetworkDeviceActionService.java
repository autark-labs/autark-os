package com.projectos.network.discovery.service;

import java.time.Instant;

import org.springframework.stereotype.Service;

import com.projectos.activity.ActivityLogService;
import com.projectos.host.ActionResult;
import com.projectos.mystack.model.MyStackItem;
import com.projectos.mystack.model.ReplacementStatus;
import com.projectos.mystack.repository.MyStackRepository;
import com.projectos.mystack.repository.MyStackRepository.ReplacementLabels;
import com.projectos.network.discovery.dto.DeviceClaimRequest;
import com.projectos.network.discovery.dto.DeviceRenameRequest;
import com.projectos.network.discovery.model.NetworkDevice;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;

@Service
public class NetworkDeviceActionService {

    private final NetworkDeviceRepository deviceRepository;
    private final MyStackRepository myStackRepository;
    private final ActivityLogService activityLogService;

    public NetworkDeviceActionService(
            NetworkDeviceRepository deviceRepository,
            MyStackRepository myStackRepository,
            ActivityLogService activityLogService) {
        this.deviceRepository = deviceRepository;
        this.myStackRepository = myStackRepository;
        this.activityLogService = activityLogService;
    }

    public ActionResult claim(String deviceId, DeviceClaimRequest request) {
        Instant now = Instant.now();
        deviceRepository.claimDevice(deviceId, request, now);
        NetworkDevice device = device(deviceId);
        MyStackItem item = myStackRepository.upsertDeviceItem(device, now);
        syncReplacementLabels(device, item.replacementStatus(), now);
        activityLogService.success(
                "network",
                "device.claim",
                "Device claimed",
                device.displayName() + " was added to My Stack.",
                deviceId);
        return new ActionResult(true, "success", "Device claimed", device.displayName() + " was added to My Stack.", deviceId, "review-device");
    }

    public ActionResult rename(String deviceId, DeviceRenameRequest request) {
        Instant now = Instant.now();
        deviceRepository.renameDevice(deviceId, request, now);
        NetworkDevice device = device(deviceId);
        if (device.claimed()) {
            myStackRepository.upsertDeviceItem(device, now);
        }
        activityLogService.info(
                "network",
                "device.rename",
                "Device renamed",
                "Updated the saved name for " + device.displayName() + ".",
                deviceId);
        return new ActionResult(true, "success", "Device renamed", "Updated the saved name for " + device.displayName() + ".", deviceId, "review-device");
    }

    public ActionResult ignore(String deviceId) {
        Instant now = Instant.now();
        deviceRepository.setIgnored(deviceId, true, now);
        NetworkDevice device = device(deviceId);
        activityLogService.info(
                "network",
                "device.ignore",
                "Device ignored",
                device.displayName() + " is hidden from the default network inventory.",
                deviceId);
        return new ActionResult(true, "info", "Device ignored", device.displayName() + " is hidden from the default network inventory.", deviceId, "unignore-device");
    }

    public ActionResult unignore(String deviceId) {
        Instant now = Instant.now();
        deviceRepository.setIgnored(deviceId, false, now);
        NetworkDevice device = device(deviceId);
        activityLogService.info(
                "network",
                "device.unignore",
                "Device visible",
                device.displayName() + " is visible in the network inventory.",
                deviceId);
        return new ActionResult(true, "success", "Device visible", device.displayName() + " is visible in the network inventory.", deviceId, "review-device");
    }

    public ActionResult updateReplacementStatus(String stackItemId, ReplacementStatus status) {
        Instant now = Instant.now();
        myStackRepository.updateReplacementStatus(stackItemId, status, now);
        MyStackItem item = myStackRepository.findById(stackItemId)
                .orElseThrow(() -> new IllegalArgumentException("My Stack item was not found."));
        if (item.linkedDeviceId() != null && !item.linkedDeviceId().isBlank()) {
            deviceRepository.findById(item.linkedDeviceId()).ifPresent(device -> syncReplacementLabels(device, status.name(), now));
        }
        activityLogService.info(
                "network",
                "stack.replacement-status",
                "Replacement decision updated",
                item.displayName() + " was marked " + status.name().replace('_', ' ').toLowerCase() + ".",
                item.linkedDeviceId());
        return new ActionResult(true, "success", "Replacement decision updated", item.displayName() + " was updated.", item.id(), "review-stack");
    }

    private NetworkDevice device(String deviceId) {
        return deviceRepository.findById(deviceId)
                .orElseThrow(() -> new IllegalArgumentException("Network device was not found."));
    }

    private void syncReplacementLabels(NetworkDevice device, String replacementStatus, Instant now) {
        ReplacementLabels labels = myStackRepository.replacementLabels(device);
        deviceRepository.updateReplacementLabels(
                device.id(),
                labels.cloudDependencyRisk(),
                labels.replacementCandidate(),
                labels.replacementSummary(),
                replacementStatus,
                now);
    }
}
