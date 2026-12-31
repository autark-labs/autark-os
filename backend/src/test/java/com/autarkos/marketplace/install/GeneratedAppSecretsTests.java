package com.autarkos.marketplace.install;

import static org.assertj.core.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import com.autarkos.marketplace.catalog.ManifestValidator;
import com.autarkos.marketplace.catalog.ManifestYamlReader;
import com.autarkos.marketplace.model.ApplicationManifest;

class GeneratedAppSecretsTests {
    @TempDir Path root;

    private ApplicationManifest recipe(String id) throws Exception {
        var template = new ClassPathResource("community/it-tools.json").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var json = template.replace("\"id\": \"it-tools\"", "\"id\": \"" + id + "\"")
                .replace("\"settings\": []", "\"settings\": [], \"generatedSecrets\": [\"APP_SECRET\", \"APP_KEY\"]");
        return new ManifestYamlReader().readInstalled(new ByteArrayResource(json.getBytes()), new ManifestValidator());
    }

    @Test
    void communityMetadataCannotClaimAnOrphanFromABundledInstallation() {
        assertThatThrownBy(() -> recipe("vaultwarden")).hasMessageContaining("cannot replace a bundled release");
    }

    private void verify(ApplicationManifest app) {
        GeneratedAppSecrets.verify(app, root, "./" + GeneratedAppSecrets.FILE);
    }

    @Test
    void refusesUnsafeOrMissingFilesWithoutReplacingOrEchoingValues() throws Exception {
        var app = recipe("it-tools");
        Path file = root.resolve(GeneratedAppSecrets.FILE);
        Files.writeString(file, "# autark-os " + app.id() + " " + app.sourceUrl() + " "
                + app.runtime().image().split("@", 2)[0] + "\nAPP_KEY=" + "a".repeat(96)
                + "\nAPP_SECRET=" + "b".repeat(96) + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        verify(app);
        assertThatThrownBy(() -> verify(recipe("other"))).isInstanceOf(InstallationException.class);
        assertThatThrownBy(() -> GeneratedAppSecrets.verify(app, root, "other.env")).isInstanceOf(InstallationException.class);
        Path sibling = root.resolve("copy");
        Files.createLink(sibling, file);
        assertThatThrownBy(() -> verify(app)).isInstanceOf(InstallationException.class);
        Files.delete(sibling);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThatThrownBy(() -> verify(app)).isInstanceOf(InstallationException.class);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        Files.writeString(file, "APP_KEY=do-not-log");
        assertThatThrownBy(() -> verify(app)).isInstanceOf(InstallationException.class)
                .hasMessageNotContaining("do-not-log");
        assertThat(Files.readString(file)).isEqualTo("APP_KEY=do-not-log");
        Files.move(file, sibling);
        Files.createSymbolicLink(file, sibling);
        assertThatThrownBy(() -> verify(app)).isInstanceOf(InstallationException.class);
        Files.delete(file);
        Files.delete(sibling);
        Files.createFile(Files.createDirectory(root.resolve("inventory")).resolve("homebox.db"));
        assertThatThrownBy(() -> verify(app)).isInstanceOf(InstallationException.class);
        assertThat(file).doesNotExist();
    }
}
