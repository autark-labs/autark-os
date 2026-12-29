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
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;

class GeneratedAppSecretsTests {
    @TempDir Path root;

    private ApplicationManifest recipe(String id) throws Exception {
        var template = new ClassPathResource("community/it-tools.json").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var json = template.replace("\"id\": \"it-tools\"", "\"id\": \"" + id + "\"")
                .replace("\"settings\": []", "\"settings\": [], \"generatedSecrets\": [\"APP_SECRET\", \"APP_KEY\"]");
        return new ManifestYamlReader().readInstalled(new ByteArrayResource(json.getBytes()), new ManifestValidator());
    }

    @Test
    void independentValuesSurviveRerenderWithoutEnteringCompose() throws Exception {
        var app = recipe("it-tools");
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(properties);
        var renderer = new ComposeRenderer(layout);
        Path folder = new RuntimeDirectoryManager(layout).prepare(app);
        GeneratedAppSecrets.prepare(app, folder);
        Path file = folder.resolve(GeneratedAppSecrets.FILE);
        var values = Files.readAllLines(file);
        assertThat(Files.getPosixFilePermissions(file)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThat(values).hasSize(3);
        assertThat(values.get(1)).matches("APP_KEY=[a-f0-9]{96}");
        assertThat(values.get(2)).matches("APP_SECRET=[a-f0-9]{96}");
        String key = values.get(1).split("=")[1];
        assertThat(values.get(2)).doesNotContain(key);
        var compose = renderer.render(app, folder);
        assertThat(Files.readString(compose)).contains("env_file: ./" + GeneratedAppSecrets.FILE).doesNotContain(key);
        GeneratedAppSecrets.prepare(app, folder);
        renderer.render(app, folder);
        assertThat(Files.readAllLines(file)).isEqualTo(values);
        ManagedStorageContractService.readComposeMounts(compose, app);
        Files.writeString(compose, Files.readString(compose).replace(GeneratedAppSecrets.FILE, "other.env"));
        assertThatThrownBy(() -> ManagedStorageContractService.readComposeMounts(compose, app))
                .isInstanceOf(InstallationException.class);
        var other = recipe("custom-tools");
        assertThatThrownBy(() -> GeneratedAppSecrets.prepare(other, folder)).isInstanceOf(InstallationException.class);
        var second = new RuntimeDirectoryManager(layout).prepare(other);
        GeneratedAppSecrets.prepare(other, second);
        assertThat(Files.readString(second.resolve(GeneratedAppSecrets.FILE))).doesNotContain(key);
    }

    @Test
    void refusesUnsafeOrMissingFilesWithoutReplacingOrEchoingValues() throws Exception {
        var app = recipe("it-tools");
        Path file = root.resolve(GeneratedAppSecrets.FILE);
        GeneratedAppSecrets.prepare(app, root);
        Path sibling = root.resolve("copy");
        Files.createLink(sibling, file);
        assertThatThrownBy(() -> GeneratedAppSecrets.prepare(app, root)).isInstanceOf(InstallationException.class);
        Files.delete(sibling);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThatThrownBy(() -> GeneratedAppSecrets.prepare(app, root)).isInstanceOf(InstallationException.class);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        Files.writeString(file, "APP_KEY=do-not-log");
        assertThatThrownBy(() -> GeneratedAppSecrets.prepare(app, root)).isInstanceOf(InstallationException.class)
                .hasMessageNotContaining("do-not-log");
        assertThat(Files.readString(file)).isEqualTo("APP_KEY=do-not-log");
        Files.move(file, sibling);
        Files.createSymbolicLink(file, sibling);
        assertThatThrownBy(() -> GeneratedAppSecrets.prepare(app, root)).isInstanceOf(InstallationException.class);
        Files.delete(file);
        Files.delete(sibling);
        Files.createFile(Files.createDirectory(root.resolve("inventory")).resolve("homebox.db"));
        assertThatThrownBy(() -> GeneratedAppSecrets.prepare(app, root)).isInstanceOf(InstallationException.class);
        assertThat(file).doesNotExist();
    }
}
