package com.autarkos.backups;

import java.time.Instant;
import java.util.List;

public final class BackupModels {

    private BackupModels() {
    }

    public record AppBackupStatus(
            String appId,
            String appName,
            String status,
            boolean protectedByBackups,
            String backupFrequency,
            int backupRetention,
            int retainedRestorePointCount,
            BackupContract backupContract,
            String runtimePath,
            long dataSizeBytes,
            RestorePoint latestBackup,
            List<RestorePoint> restorePoints,
            String message,
            boolean backupAvailable,
            String backupUnavailableReason,
            String nextBackup,
            Instant checkedAt) {
    }

    public record BackupContract(
            String strategy,
            int version,
            String label,
            String confidence,
            boolean reviewRequired,
            String summary,
            List<String> details) {
    }

    public record ProtectionSummary(
            String status,
            String headline,
            int totalApps,
            int protectedApps,
            int failedBackups,
            List<RestorePoint> recentRestorePoints,
            BackupDestination destination) {
    }

    public record BackupReport(
            String status,
            String headline,
            String summary,
            BackupSettingsSummary settings,
            int totalApps,
            int protectedApps,
            int unprotectedApps,
            int failedBackups,
            long backupStorageBytes,
            String backupRoot,
            List<AppBackupStatus> apps,
            List<RestorePoint> recentRestorePoints,
            BackupDestination destination,
            Instant checkedAt) {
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
        public boolean ready() {
            return available && writable && "ready".equals(status);
        }
    }

    public record BackupDestinationRequest(String path) {
    }

    public record BackupPlanApp(String appId, String appName) {
    }

    public record BackupPlan(
            String scope, String appId, String planId, boolean executable,
            List<BackupPlanApp> apps, List<String> warnings, List<String> blockedReasons, Instant checkedAt) {
    }

    public record RestorePointPage(List<RestorePoint> items, Long nextBeforeId) { }

    public record BackupRunRequest(String planId) {
    }

    public record BackupRunResult(
            String appId,
            String appName,
            String status,
            String message,
            RestorePoint restorePoint,
            Instant completedAt) {
    }

    public record BackupSettingsSummary(
            boolean automaticBackupsEnabled,
            String frequency,
            int retentionDays,
            String backupTime,
            String timeZone,
            String nextRunLabel,
            String schedulerHealth,
            String schedulerMessage,
            RestorePoint lastRoutineRun,
            RestorePoint lastSuccessfulRoutineRun,
            RestorePoint lastSuccessfulVerification,
            String nextRoutineRun) {
    }

    public record BackupVerificationResult(
            long restorePointId,
            String status,
            String message,
            String checksumSha256,
            String restoreConfidence,
            Instant verifiedAt) {
    }
}
