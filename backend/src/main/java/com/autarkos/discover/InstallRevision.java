package com.autarkos.discover;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.autarkos.marketplace.catalog.CatalogPolicy;
import com.autarkos.marketplace.install.AppRuntimeMetadataWriter;
import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.plan.InstallPlan;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/** The digest binds the choices to the resolved plan. A fresh review gets its own durable job. */
final class InstallRevision {
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    static String issue(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers, InstallPlan plan, CatalogPolicy policy) {
        try {
            Path root = Path.of(plan.technical().runtimeRoot()).toAbsolutePath().normalize();
            Path parent = root;
            while (Files.notExists(parent)) parent = parent.getParent();
            if (!parent.toRealPath().equals(parent) || !Files.isDirectory(parent) || !Files.isWritable(parent)
                    || Files.getFileStore(parent).getUsableSpace() == 0) {
                throw new InstallationException("Check the app storage location and available space before installing.");
            }
            Object identity = Files.readAttributes(parent, BasicFileAttributes.class).fileKey();
            Path marker = root.resolve(AppRuntimeMetadataWriter.METADATA_FILE);
            if (!Files.notExists(marker) && (!Files.isRegularFile(marker, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || Files.size(marker) > 1024 * 1024)) {
                throw new IOException("Unexpected app metadata");
            }
            byte[] ownership = Files.notExists(marker) ? new byte[0] : Files.readAllBytes(marker);
            var reviewed = List.of(manifest, answers.values(), plan, parent.toString(), String.valueOf(identity), ownership);
            // Preserve existing bundled job IDs across upgrades. Community reviews also bind the trusted snapshot.
            return digest(policy.externalRecipe() ? List.of(reviewed, policy) : reviewed)
                    + "." + UUID.randomUUID();
        } catch (IOException failure) {
            throw new InstallationException("Check the app storage and review the installation again.", failure);
        }
    }

    static String digest(Object value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(value)));
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new InstallationException("Could not verify the installation. Check storage and review again.", failure);
        }
    }

    static final class PlanChangedException extends IllegalArgumentException {
        PlanChangedException() {
            super("Installation choices or storage changed. Review your settings and choose Install again.");
        }
    }

    static void requireCurrent(String reviewed, String current) {
        if (reviewed == null || current == null || !reviewed.matches("[a-f0-9]{64}\\.[a-f0-9-]{36}")
                || !reviewed.regionMatches(0, current, 0, 64)) {
            throw new PlanChangedException();
        }
    }

    private InstallRevision() {}
}
