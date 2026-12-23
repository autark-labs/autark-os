package com.autarkos.backups;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.autarkos.fileops.ArchiveFilesystemMetadata;
import com.autarkos.marketplace.install.InstallationException;

import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.model.ApplicationManifest;

class BackupContractService {

    private final MarketplaceCatalogService catalogService;

    BackupContractService(MarketplaceCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    ApplicationManifest profile(InstalledApp app) {
        return BackupProtectionPolicy.profile(app, catalogService);
    }

    BackupModels.BackupContract backupContract(InstalledApp app) {
        return backupContract(app, profile(app));
    }

    void requireCompleteArchive(Path archive, String scope, ApplicationManifest manifest) throws IOException {
        var entries = ArchiveFilesystemMetadata.forRestore(ArchiveFilesystemMetadata.read(archive), scope, manifest.id());
        var roots = entries.stream().filter(entry -> !entry.path().contains("/") && "directory".equals(entry.type()))
                .map(ArchiveFilesystemMetadata.Entry::path).collect(Collectors.toSet());
        if (!roots.equals(Set.copyOf(manifest.runtime().backupPaths()))
                || entries.stream().anyMatch(entry -> !roots.contains(entry.path().split("/", 2)[0]))) {
            throw new InstallationException("The backup does not contain the complete set of app data folders.");
        }
    }

    boolean compatible(RestorePoint point, InstalledApp app) {
        return BackupProtectionPolicy.isCompatible(point, profile(app));
    }

    BackupModels.BackupContract backupContract(InstalledApp app, ApplicationManifest appManifest) {
        if (appManifest == null) {
            return new BackupModels.BackupContract(
                    "review_required",
                    0,
                    "Unknown backup contract",
                    "needs_review",
                    true,
                    "Autark-OS cannot find this app's catalog backup contract.",
                    List.of("Catalog manifest was not found for " + app.appId() + "."));
        }
        List<String> backupPaths = appManifest.runtime().backupPaths();
        String declaredStrategy = appManifest.runtime().backupStrategy();
        int declaredVersion = appManifest.runtime().backupContractVersion();
        if (declaredStrategy == null || declaredStrategy.isBlank() || declaredVersion < 1) {
            return new BackupModels.BackupContract(
                    "review_required",
                    0,
                    "Backup contract needs review",
                    "needs_review",
                    true,
                    "This catalog item has not declared a versioned backup and restore contract yet.",
                    List.of("Autark-OS will keep existing restore points visible, but will not call this app protected or restore it automatically."));
        }
        if (backupPaths.isEmpty()) {
            return new BackupModels.BackupContract(
                    "review_required",
                    declaredVersion,
                    "No declared backup paths",
                    "weak",
                    true,
                    "The manifest does not declare managed backup paths yet.",
                    List.of("Autark-OS cannot prove what data should be included."));
        }
        return switch (declaredStrategy.trim().toLowerCase()) {
            case "cold_stack" -> new BackupModels.BackupContract(
                    "cold_file", declaredVersion, "All services together", "standard", false,
                    "Autark-OS stops every service and saves the files, database and settings together.",
                    List.of("Restore requires the same app and service versions.", "Keep the backup drive secure. The archive contains private settings."));
            case "cold_file" -> new BackupModels.BackupContract(
                    "cold_file", declaredVersion, "Stopped app file backup", "standard", false,
                    "Autark-OS stops this app, confirms it is stopped, then creates and verifies a managed-file restore point.",
                    List.of("Declared paths: " + String.join(", ", backupPaths), "The app is restarted after the archive is verified."));
            case "hot_file", "sqlite_aware", "database_dump_required" -> new BackupModels.BackupContract(
                    declaredStrategy.trim().toLowerCase(), declaredVersion, "Backup contract needs review", "needs_review", true,
                    "This app declares " + declaredStrategy.replace('_', ' ') + ", but this release does not yet run its required consistency hook.",
                    List.of("Declared paths: " + String.join(", ", backupPaths), "Autark-OS will not make an automatic protection or restore claim until the hook is implemented."));
            default -> new BackupModels.BackupContract(
                    "review_required", declaredVersion, "Backup contract needs review", "needs_review", true,
                    "This app declares an unsupported backup strategy: " + declaredStrategy + ".",
                    List.of("Declare cold_file, hot_file, sqlite_aware, or database_dump_required."));
        };
    }
}
