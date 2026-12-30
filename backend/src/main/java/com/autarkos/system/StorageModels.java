package com.autarkos.system;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.autarkos.backups.BackupModels;

public final class StorageModels {

    private StorageModels() {
    }

    public record AppStorageUsage(
            String appId,
            String appName,
            String status,
            String path,
            long usedBytes,
            long sevenDayGrowthBytes,
            List<StorageTrendPoint> trend,
            boolean backupEnabled,
            String backupFrequency,
            String backupState,
            Set<String> volumes) {
    }

    public record OrphanedStorage(
            String name,
            String path,
            long usedBytes,
            boolean cleanupAllowed,
            String cleanupBlockedReason) {
    }

    public record StorageRecommendation(
            String id,
            String tone,
            String title,
            String message,
            String actionLabel) {
    }

    public record StorageReport(
            String appDriveLabel, boolean appDriveConnected,
            StorageUsage dockerDisk, boolean projectsStale,
            String status,
            String headline,
            String summary,
            StorageUsage hostDisk,
            StorageUsage runtimeDisk,
            StorageUsage backupStorage,
            List<AppStorageUsage> apps,
            List<OrphanedStorage> orphanedData,
            List<StorageRecommendation> recommendations,
            InstallStorageSafety installSafety,
            BackupModels.BackupDestination backupDestination,
            Instant checkedAt) {
    }

    public record StorageTrendPoint(
            long usedBytes,
            Instant sampledAt) {
    }

    public record StorageUsage(
            String label,
            String path,
            long totalBytes,
            long usableBytes,
            long usedBytes,
            double usedPercent) {
    }
}
