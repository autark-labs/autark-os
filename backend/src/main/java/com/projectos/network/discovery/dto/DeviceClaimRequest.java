package com.projectos.network.discovery.dto;

public record DeviceClaimRequest(
        String displayName,
        String deviceType,
        String brand,
        String notes) {
}
