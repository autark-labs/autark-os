package com.autarkos.marketplace.install.models;

import java.time.Instant;

public final class InstallModels {

    private InstallModels() {
    }

    public record InstallSettings(
            String accessUrl,
            String privateAccessUrl,
            boolean tailscaleEnabled,
            String desiredAccessMode,
            String privateAccessRequirement,
            Integer expectedLocalPort,
            String expectedProtocol,
            Instant lastAccessCheckAt,
            Instant lastSuccessfulAccessAt,
            Instant lastRepairAttemptAt,
            String lastRepairStatus,
            boolean autoRepairEnabled) {

        public static InstallSettings defaults(String accessUrl) {
            return new InstallSettings(accessUrl, null, false, "local", "optional", null, "http", null, null, null, null, true);
        }
    }
}
