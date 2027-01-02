package com.autarkos.backups;

import java.time.Instant;

public final class BackupModels {

    private BackupModels() {
    }

    public record BackupDestination(
            String kind,
            String status,
            String configuredPath,
            String mountPoint,
            String deviceIdentity,
            String filesystemType,
            boolean available,
            boolean writable,
            long usableBytes,
            boolean protectsAgainstRuntimeDriveFailure,
            String message,
            String actionLabel,
            Instant checkedAt) {
        public boolean readable() {
            return ready() || available && writable && "insufficient_space".equals(status);
        }

        public boolean ready() {
            return available && writable && "ready".equals(status);
        }
    }
}
