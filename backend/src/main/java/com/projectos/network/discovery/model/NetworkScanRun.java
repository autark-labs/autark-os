package com.projectos.network.discovery.model;

import java.time.Instant;

public record NetworkScanRun(
        String id,
        Instant startedAt,
        Instant completedAt,
        String status,
        String scanMode,
        String subnet,
        String interfaceName,
        String requestedBy,
        String errorMessage,
        String summaryJson) {
}
