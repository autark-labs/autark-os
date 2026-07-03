package com.projectos.network.discovery.model;

import java.time.Instant;

public record DeviceIdentityHint(
        String id,
        String deviceId,
        String brand,
        String deviceType,
        String modelHint,
        double confidence,
        String reason,
        Instant createdAt) {
}
