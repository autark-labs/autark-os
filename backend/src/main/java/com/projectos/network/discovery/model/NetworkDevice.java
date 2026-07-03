package com.projectos.network.discovery.model;

import java.time.Instant;

public record NetworkDevice(
        String id,
        String displayName,
        String deviceType,
        String brand,
        String model,
        String primaryIp,
        String primaryMacAddress,
        String macVendor,
        String hostname,
        Instant firstSeenAt,
        Instant lastSeenAt,
        String lastScanRunId,
        double confidenceScore,
        boolean claimed,
        boolean ignored,
        boolean suspicious,
        String notes,
        String cloudDependencyRisk,
        boolean replacementCandidate,
        String replacementSummary,
        String replacementStatus,
        Instant updatedAt) {
}
