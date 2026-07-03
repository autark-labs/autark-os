package com.projectos.network.discovery.model;

import java.time.Instant;

public record DeviceObservation(
        String id,
        String deviceId,
        String scanRunId,
        String source,
        String ip,
        String macAddress,
        String macVendor,
        String hostname,
        String interfaceName,
        String state,
        Integer port,
        String protocol,
        String serviceName,
        String serviceProduct,
        String serviceVersion,
        String rawEvidenceJson,
        Instant observedAt,
        double confidenceContribution) {
}
