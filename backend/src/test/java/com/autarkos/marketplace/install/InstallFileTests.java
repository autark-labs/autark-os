package com.autarkos.marketplace.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class InstallFileTests {
    @TempDir Path root;

    @ParameterizedTest
    @ValueSource(strings = {"manifest.yaml", "compose.yaml", "autark-os-app.json", "defaults.ini"})
    void failedWriteDoesNotPublishPartialContentsAndAllowsRetry(String name) throws Exception {
        var target = root.resolve(name);
        boolean replace = !name.equals("defaults.ini");
        if (replace) Files.writeString(target, "original");
        assertThatThrownBy(() -> InstallFile.publish(target, replace, staging -> {
            Files.writeString(staging, "partial");
            throw new IOException("No space left on device");
        })).isInstanceOf(IOException.class);
        if (replace) assertThat(Files.readString(target)).isEqualTo("original");
        else assertThat(target).doesNotExist();
        InstallFile.publish(target, replace, staging -> Files.writeString(staging, "complete"));
        assertThat(Files.readString(target)).isEqualTo("complete");
        try (var files = Files.list(root)) {
            assertThat(files).containsExactly(target);
        }
    }
}
