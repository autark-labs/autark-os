package com.autarkos.backups;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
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

    public static String state(boolean enabled, ApplicationManifest manifest, List<RestorePoint> points) {
        return points.stream().anyMatch(point -> isProtected(point) && isCompatible(point, manifest))
                ? AutarkOsStates.BackupState.PROTECTED_BY_RESTORE_POINT
                : enabled ? AutarkOsStates.BackupState.ENABLED_NO_RESTORE_POINT : AutarkOsStates.BackupState.DISABLED;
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
