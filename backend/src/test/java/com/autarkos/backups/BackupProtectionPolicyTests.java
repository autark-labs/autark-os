package com.autarkos.backups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import com.autarkos.fileops.LocalAutarkOsFileOperations;
import com.autarkos.marketplace.catalog.ManifestValidator;
import com.autarkos.marketplace.catalog.ManifestYamlReader;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.model.ApplicationManifest;

class BackupProtectionPolicyTests {
    private final MarketplaceCatalogService catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());

    private String withoutStorage(boolean enabled, ApplicationManifest manifest, List<RestorePoint> points) {
        var app = new com.autarkos.marketplace.install.InstalledApp(manifest == null ? "missing" : manifest.id(),
                "App", "running", "/app", "app", "", java.time.Instant.EPOCH);
        return BackupProtectionPolicy.facts(app, enabled, manifest, points, null).state();
    }

    @Test
    void compatibleHistoryWithoutStorageCannotConfirmProtection() {
        var homepage = catalog.findById("homepage").orElseThrow();
        var valid = point("full", "homepage,syncthing", "a".repeat(64), "cold_file", 1, "verified");
        assertThat(withoutStorage(true, homepage, List.of(valid))).isEqualTo("backup_unknown");
        for (var invalid : List.of(
                point("full", "homepage-other", "a".repeat(64), "cold_file", 1, "verified"),
                point("full", "homepage", "", "cold_file", 1, "verified"),
                point("full", "homepage", "a".repeat(64), "cold_file", 2, "verified"),
                point("full", "homepage", "a".repeat(64), "sqlite_aware", 1, "verified"),
                point("full", "homepage", "a".repeat(64), "cold_file", 1, "not_checked"))) {
            assertThat(withoutStorage(true, homepage, List.of(invalid))).isEqualTo("backup_enabled_no_restore_point");
            assertThat(withoutStorage(true, homepage, List.of(invalid, valid))).isEqualTo("backup_unknown");
        }
        var unsupported = catalog.findById("immich").orElseThrow();
        assertThat(withoutStorage(true, unsupported,
                List.of(point("full", "immich", "a".repeat(64), "cold_file", 1, "verified"))))
                .isEqualTo("backup_enabled_no_restore_point");
        assertThat(withoutStorage(false, homepage, List.of(valid))).isEqualTo("backup_unknown");
        assertThat(withoutStorage(false, homepage, List.of())).isEqualTo("backup_disabled");
        assertThat(withoutStorage(true, null, List.of(valid))).isEqualTo("backup_enabled_no_restore_point");
    }

    @Test
    void fileOnlyArchivesCannotRestoreAProfileThatRequiresADatabaseDump() {
        var archive = catalog.findById("paperless-ngx").orElseThrow();
        assertThat(archive.runtime().multiService()).isTrue();
        assertThat(archive.runtime().backupStrategy()).isEqualTo("database_dump_required");
        var files = point("full", archive.id(), "a".repeat(64), "cold_file", 1, "verified");
        assertThat(BackupProtectionPolicy.isCompatible(files, archive)).isFalse();
        assertThat(withoutStorage(true, archive, List.of(files))).isEqualTo("backup_enabled_no_restore_point");
    }

    @Test
    void fullAndAppBackupsRequireTheExactServiceRelease() throws Exception {
        var profile = coordinatedProfile("a");
        var changed = coordinatedProfile("b");
        for (String scope : List.of("app", "full")) {
            var row = RestorePoints.create(profile.id(), "Documents", scope, "manual", profile.id(),
                    "/backup.zip", "completed", 1, "Checkpoint", "a".repeat(64), "cold_file", 1);
            row.updateVerification("verified", "Verified", "high", "2026-06-20T12:00:00Z");
            assertThat(BackupProtectionPolicy.isCompatible(RestorePoints.toDomain(row), profile)).isFalse();
            row.recordServiceReleases(BackupProtectionPolicy.release(profile));
            var point = RestorePoints.toDomain(row);
            assertThat(withoutStorage(true, profile, List.of(point))).isEqualTo("backup_unknown");
            assertThat(withoutStorage(true, changed, List.of(point))).isEqualTo("backup_enabled_no_restore_point");
            assertThat(BackupProtectionPolicy.isCompatible(point, catalog.findById(profile.id()).orElseThrow())).isFalse();
        }
    }

    @Test
    void incompleteServiceArchivesAreRejectedBeforeRegistration(@TempDir Path root) throws Exception {
        var profile = coordinatedProfile("a");
        var files = new LocalAutarkOsFileOperations();
        var document = Files.createDirectory(root.resolve("data"));
        Files.writeString(document.resolve("record"), "original");
        var archive = root.resolve("partial.zip");
        files.createPrefixedArchive(Map.of("data", document), archive);
        assertThatThrownBy(() ->
                new BackupContractService(catalog).requireCompleteArchive(archive, "app", profile))
                .hasMessageContaining("complete set");
    }

    private ApplicationManifest coordinatedProfile(String digest) throws Exception {
        var source = new ClassPathResource("catalog/apps/paperless-ngx/manifest.yaml");
        String yaml = source.getContentAsString(StandardCharsets.UTF_8)
                .replace("backupStrategy: database_dump_required", "backupStrategy: cold_stack")
                .replace("    - postgres\n", "    - postgres\n    - redis\n")
                .replaceAll("(?m)^(      image: .+)$", "$1@sha256:" + digest.repeat(64));
        var manifest = new ManifestYamlReader().read(new ByteArrayResource(
                yaml.getBytes(StandardCharsets.UTF_8)));
        new ManifestValidator().validate(manifest);
        return manifest;
    }

    private RestorePoint point(String scope, String included, String baseline, String strategy, int version, String verification) {
        var entity = RestorePoints.create("__full__", "All apps", scope, "manual", included,
                "/backup.zip", "completed", 1, "Checkpoint", baseline, strategy, version);
        entity.updateVerification(verification, "Verification result", "high", "2026-06-20T12:00:00Z");
        return RestorePoints.toDomain(entity);
    }
}
