package com.autarkos.fileops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;

class AutarkOsFileOpsServiceTests {

    @TempDir
    Path tempDir;

    @Test
    void portableFileDatesSurviveBothArchiveLayouts() throws Exception {
        var source = Files.createDirectory(tempDir.resolve("source"));
        var file = Files.writeString(source.resolve("Résumé 1.txt"), "version one");
        var modified = java.time.Instant.parse("2021-02-03T04:05:07.123456789Z");
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.from(modified));
        for (String prefix : java.util.List.of("data", "notes/data")) {
            var archive = Files.createTempFile(tempDir, "point", ".zip");
            new LocalAutarkOsFileOperations().createPrefixedArchive(Map.of(prefix, source), archive);
            try (var zip = new java.util.zip.ZipFile(archive.toFile())) {
                var entry = zip.getEntry(prefix + "/" + file.getFileName());
                assertThat(entry.getLastModifiedTime().toInstant().getEpochSecond()).isEqualTo(modified.getEpochSecond());
                assertThat(entry.getComment()).isEqualTo("mtime-ns=1612325107123456789");
            }
        }
    }

    @Test
    void exchangePublishesACompleteFolderAndCanReverseTheSwap() throws Exception {
        var live = Files.createDirectory(tempDir.resolve("live"));
        var staged = Files.createDirectory(tempDir.resolve("staged"));
        Files.writeString(live.resolve("before"), "original data");
        Files.writeString(staged.resolve("after"), "restored data");
        AtomicAppRestore.checkMounts(live);
        AtomicAppRestore.exchange(staged, live);
        assertThat(live.resolve("after")).hasContent("restored data");
        assertThat(staged.resolve("before")).hasContent("original data");
        AtomicAppRestore.exchange(staged, live);
        assertThat(live.resolve("before")).hasContent("original data");
    }

    @Test
    void clearsOnlyTheSelectedAppDirectory() throws Exception {
        RuntimeLayout layout = layout();
        Files.createDirectories(layout.appRoot("freshrss").resolve("data"));
        Files.writeString(layout.appRoot("freshrss").resolve("data/db"), "data");
        Files.createDirectories(layout.appRoot("homepage"));
        new AutarkOsFileOpsService(layout, new LocalAutarkOsFileOperations()).clearAppRuntime("freshrss");
        assertThat(layout.appRoot("freshrss")).isEmptyDirectory();
        assertThat(layout.appRoot("homepage")).exists();
    }

    @Test
    void rejectsPathsOutsideManagedStorage() {
        AutarkOsFileOpsService service = new AutarkOsFileOpsService(layout(), new LocalAutarkOsFileOperations());
        assertThatThrownBy(() -> service.clearAppRuntime("../outside")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.createManagedArchive("freshrss", Map.of("data", tempDir),
                tempDir.resolve("outside.zip"), tempDir.resolve("backups")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void localArchiveRejectsSymbolicLinksInsteadOfSilentlyOmittingThem() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("included-before-failure.txt"), "partial data");
        Files.writeString(tempDir.resolve("outside.txt"), "outside");
        Files.createSymbolicLink(source.resolve("linked.txt"), tempDir.resolve("outside.txt"));
        Path archive = tempDir.resolve("backup.zip");

        assertThatThrownBy(() -> new LocalAutarkOsFileOperations().createPrefixedArchive(java.util.Map.of("data", source), archive))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("symbolic links");
        assertThat(archive).doesNotExist();
        try (var files = Files.list(tempDir)) {
            assertThat(files.map(path -> path.getFileName().toString()))
                    .noneMatch(name -> name.startsWith(".backup.zip-") && name.endsWith(".tmp"));
        }
    }

    @Test
    void archivesSiblingFileLinksWithoutFollowingThemAndBlocksCycles() throws Exception {
        var files = new LocalAutarkOsFileOperations();
        var source = Files.createDirectory(tempDir.resolve("source"));
        Files.writeString(source.resolve("license"), "saved");
        Files.createSymbolicLink(source.resolve("reference"), Path.of("license"));
        Files.createSymbolicLink(source.resolve("chain"), Path.of("reference"));
        var zip = tempDir.resolve("library.zip");
        files.createPrefixedArchive(java.util.Map.of("app/data", source), zip);
        try (var archive = new java.util.zip.ZipFile(zip.toFile())) {
            assertThat(archive.getEntry("app/data/license")).isNotNull();
            assertThat(archive.getEntry(ArchiveFilesystemMetadata.ENTRY_NAME)).isNotNull();
        }
        Files.createSymbolicLink(source.resolve("cycle"), Path.of("cycle"));
        assertThatThrownBy(() -> files.createPrefixedArchive(java.util.Map.of("data", source), tempDir.resolve("bad.zip")))
                .isInstanceOf(java.io.IOException.class).hasMessageContaining("symbolic links");
    }

    private RuntimeLayout layout() {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(tempDir.resolve("runtime").toString());
        return new RuntimeLayout(properties);
    }

}
