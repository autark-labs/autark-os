package com.projectos.mystack.model;

import java.time.Instant;

public record MyStackItem(
        String id,
        String stackItemType,
        String linkedDeviceId,
        String displayName,
        String category,
        String brand,
        String deviceType,
        Instant lastSeenAt,
        String cloudDependencyRisk,
        boolean replacementCandidate,
        String replacementSummary,
        String replacementStatus,
        String notes,
        Instant createdAt,
        Instant updatedAt) {
}
