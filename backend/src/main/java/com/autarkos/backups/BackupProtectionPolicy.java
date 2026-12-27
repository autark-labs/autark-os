package com.autarkos.backups;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/** One product rule for every surface that describes an app as protected. */
public final class BackupProtectionPolicy {

    private BackupProtectionPolicy() {
    }

    public static ApplicationManifest profile(InstalledApp app, MarketplaceCatalogService catalog) {
        return catalog.findById(app.appId()).orElse(null);
    }

    public static boolean coordinated(ApplicationManifest manifest) {
        return manifest != null && manifest.runtime().multiService()
                && "cold_stack".equals(manifest.runtime().backupStrategy());
    }

    // Stored with the immutable archive baseline. A full backup can contain
    // independent releases, so check each selected app separately.
    static String release(ApplicationManifest manifest) {
        var runtime = manifest.runtime();
        var images = runtime.services().stream().map(s -> s.name() + "=" + s.image()).sorted().toList();
        return manifest.id() + "=" + BackupPlanService.digest(List.of(manifest.id(), manifest.version(),
                Integer.toString(runtime.backupContractVersion()), images.toString(), runtime.backupPaths().stream().sorted().toList().toString()));
    }

    public static boolean includesApp(RestorePoint point, String appId) {
        return "app".equals(point.scope()) ? appId.equals(point.appId())
                : "full".equals(point.scope()) && point.includedAppIds() != null
                && Arrays.stream(point.includedAppIds().split(",")).map(String::trim).anyMatch(appId::equals);
    }

    public static boolean isCompatible(RestorePoint point, ApplicationManifest manifest) {
        return manifest != null && includesApp(point, manifest.id())
                && "cold_file".equals(point.backupContractStrategy())
                && (coordinated(manifest)
                    ? point.serviceReleases().lines().anyMatch(release(manifest)::equals)
                    : "cold_file".equals(manifest.runtime().backupStrategy())
                        && point.serviceReleases().lines().noneMatch(line -> line.startsWith(manifest.id() + "=")))
                && !manifest.runtime().backupPaths().isEmpty()
                && manifest.runtime().backupContractVersion() == point.backupContractVersion()
                // Full archives currently record only the v1 stopped-file contract.
                && (!"full".equals(point.scope()) || point.backupContractVersion() == 1);
    }

    /** A verified snapshot is historical evidence, never a claim about newer file contents. */
    public static BackupModels.ProtectionFacts facts(InstalledApp app, boolean enabled, ApplicationManifest manifest,
            List<RestorePoint> points, BackupModels.BackupDestination destination) {
        RestorePoint historical = null;
        for (var point : points) {
            if (!isProtected(point) || !isCompatible(point, manifest)) continue;
            if (historical == null) historical = point;
            var snapshot = point.snapshot();
            if (snapshot == null || point.verifiedAt() == null || destination == null || !destination.ready()
                    || snapshot.destinationId() == null || snapshot.destinationId().isBlank()
                    || !snapshot.destinationId().equals(destination.deviceIdentity())
                    || !manifest.runtime().backupPaths().stream().sorted().toList().equals(snapshot.includedFolders().get(app.appId()))
                    || app.installedAt() != null && point.createdAt().isBefore(app.installedAt())) continue;
            if (available(point, destination)) {
                return factsFor(app.appId(), AutarkOsStates.BackupState.PROTECTED_BY_RESTORE_POINT, point);
            }
        }
        if (historical != null) return factsFor(app.appId(), AutarkOsStates.BackupState.UNKNOWN, historical);
        return factsFor(app.appId(), enabled ? AutarkOsStates.BackupState.ENABLED_NO_RESTORE_POINT
                : AutarkOsStates.BackupState.DISABLED, null);
    }

    private static BackupModels.ProtectionFacts factsFor(String appId, String state, RestorePoint point) {
        var snapshot = point == null ? null : point.snapshot();
        return new BackupModels.ProtectionFacts(state, point == null ? null : point.id(),
                snapshot == null ? null : snapshot.destinationId(),
                snapshot == null ? List.of() : snapshot.includedFolders().getOrDefault(appId, List.of()),
                point == null ? null : point.createdAt(), point == null ? null : point.verifiedAt(),
                point == null ? "unknown" : point.verificationStatus());
    }

    // A quick availability check, not a new checksum verification on each dashboard refresh.
    private static boolean available(RestorePoint point, BackupModels.BackupDestination destination) {
        try {
            var path = Path.of(point.path()).toAbsolutePath().normalize();
            var root = Path.of(destination.configuredPath()).toRealPath();
            var manifest = path.resolveSibling(path.getFileName() + ".manifest.json");
            return path.startsWith(root) && path.toRealPath().equals(path)
                    && Files.isRegularFile(path) && Files.isReadable(path)
                    && Files.size(path) == point.sizeBytes()
                    && !Files.getLastModifiedTime(path).toInstant().isAfter(point.verifiedAt())
                    && Files.isRegularFile(manifest, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && Files.isReadable(manifest)
                    && !Files.getLastModifiedTime(manifest).toInstant().isAfter(point.verifiedAt());
        } catch (java.io.IOException | IllegalArgumentException unavailable) {
            return false;
        }
    }

    public static boolean isProtected(RestorePoint restorePoint) {
        return restorePoint != null
                && AutarkOsStates.RestorePointStatus.COMPLETED.equalsIgnoreCase(restorePoint.status())
                && AutarkOsStates.RestorePointStatus.VERIFIED.equalsIgnoreCase(restorePoint.verificationStatus())
                && restorePoint.integrityBaselineSha256() != null
                && restorePoint.integrityBaselineSha256().matches("[a-fA-F0-9]{64}")
                && restorePoint.backupContractVersion() >= 1
                && "cold_file".equals(restorePoint.backupContractStrategy());
    }
}
