package com.projectos.network.discovery.model;

import java.time.Instant;

public record NetworkObservationFinding(
        String deviceId,
        String source,
        String ip,
        String macAddress,
        String macVendor,
        String hostname,
        String interfaceName,
        String state,
        String rawEvidenceJson,
        Instant observedAt,
        double confidenceContribution) {

    public NetworkObservationFinding withDeviceId(String deviceId) {
        return new NetworkObservationFinding(
                deviceId,
                source,
                ip,
                macAddress,
                macVendor,
                hostname,
                interfaceName,
                state,
                rawEvidenceJson,
                observedAt,
                confidenceContribution);
    }
}
