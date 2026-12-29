package com.autarkos.fileops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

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
    void restoresOnlyCompleteGenerationsAndPreservesTheInstallation() throws Exception {
        Path live = Files.createDirectory(tempDir.resolve("app"));
        var files = new LocalAutarkOsFileOperations();
        Path archive = tempDir.resolve("point.zip");
        Path settings = Files.writeString(live.resolve("compose.yaml"), "keep");
        var folders = Set.of("data", "database", "cache");
        for (String name : folders) {
            Files.writeString(Files.createDirectory(live.resolve(name)).resolve("value"), "saved");
        }
        files.createPrefixedArchive(Map.of("data", live.resolve("data"), "database", live.resolve("database"),
                "cache", live.resolve("cache")), archive);
        for (String name : folders) Files.writeString(live.resolve(name).resolve("value"), "current");
        var job = "job_once_" + "a".repeat(32);
        var originalRoot = Files.getAttribute(live, "unix:ino");
        assertThatThrownBy(() -> files.restoreAppData(archive, "app", "app", live, Set.of("data", "cache"), job))
                .isInstanceOf(IOException.class).hasMessageContaining("complete set");
        Path link = Files.createSymbolicLink(live.resolve("unexpected"), tempDir);
        assertThatThrownBy(() -> files.restoreAppData(archive, "app", "app", live, folders, job))
                .isInstanceOf(IOException.class).hasMessageContaining("unmanaged link");
        assertThat(Files.getAttribute(live, "unix:ino")).isEqualTo(originalRoot);
        for (String name : folders) assertThat(Files.readString(live.resolve(name).resolve("value"))).isEqualTo("current");
        Files.delete(link);
        files.restoreAppData(archive, "app", "app", live, folders, job);
        assertThat(Files.getAttribute(live, "unix:ino")).isNotEqualTo(originalRoot);
        assertThat(Files.readString(settings)).isEqualTo("keep");
        for (String name : folders) assertThat(Files.readString(live.resolve(name).resolve("value"))).isEqualTo("saved");
        assertThat(AtomicAppRestore.workspace(live, job)).doesNotExist();
    }

    @Test
    void restartDiscardsOnlyTheJobsPrivateWorkspaceAndNeverFollowsLinks() throws Exception {
        Path live = Files.createDirectory(tempDir.resolve("app"));
        Path keep = Files.writeString(live.resolve("keep"), "current");
        var files = new LocalAutarkOsFileOperations();
        String job = "job_" + "b".repeat(32);
        Path work = AtomicAppRestore.begin(live, job);
        Path other = AtomicAppRestore.begin(live, "job_" + "a".repeat(32));
        Files.createSymbolicLink(Files.createDirectory(AtomicAppRestore.generation(work, job)).resolve("link"), live);
        files.discardInterruptedRestore(live, job);
        files.discardInterruptedRestore(live, job);
        assertThat(work).doesNotExist();
        assertThat(other).isDirectory();
        Files.createDirectory(work);
        Path unknown = Files.writeString(work.resolve("other"), "unrelated");
        assertThatThrownBy(() -> files.discardInterruptedRestore(live, job)).isInstanceOf(IOException.class);
        assertThat(Files.readString(unknown)).isEqualTo("unrelated");
        Files.delete(unknown);
        Files.delete(work);
        Files.createSymbolicLink(work, live);
        assertThatThrownBy(() -> files.discardInterruptedRestore(live, job)).isInstanceOf(IOException.class);
        assertThat(Files.readString(keep)).isEqualTo("current");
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
        assertThatThrownBy(() -> service.restoreAppData(tempDir.resolve("outside.zip"), "app", "freshrss"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void localArchiveRoundTripPreservesModesOwnersAndEmptyDirectories() throws Exception {
        Path source = tempDir.resolve("source");
        Path data = source.resolve("data/settings.db");
        Path empty = source.resolve("data/empty-state");
        Files.createDirectories(empty);
        Files.writeString(data, "secret settings");
        Files.setPosixFilePermissions(source.resolve("data"), PosixFilePermissions.fromString("rwxr-x---"));
        Files.setPosixFilePermissions(data, PosixFilePermissions.fromString("rw-r-----"));
        Files.setPosixFilePermissions(empty, PosixFilePermissions.fromString("rwx------"));
        Path archive = tempDir.resolve("backup.zip");
        Path destination = tempDir.resolve("restored");

        LocalAutarkOsFileOperations operations = new LocalAutarkOsFileOperations();
        operations.createPrefixedArchive(java.util.Map.of("data", source.resolve("data")), archive);
        operations.restoreAppData(archive, "app", "vaultwarden", destination);

        assertThat(Files.readString(destination.resolve("data/settings.db"))).isEqualTo("secret settings");
        assertThat(destination.resolve("data/empty-state")).isDirectory();
        assertThat(Files.getPosixFilePermissions(destination.resolve("data/settings.db")))
                .isEqualTo(PosixFilePermissions.fromString("rw-r-----"));
        assertThat(Files.getPosixFilePermissions(destination.resolve("data/empty-state")))
                .isEqualTo(PosixFilePermissions.fromString("rwx------"));
        assertThat(Files.getAttribute(destination.resolve("data/settings.db"), "unix:uid"))
                .isEqualTo(Files.getAttribute(data, "unix:uid"));
        assertThat(Files.getAttribute(destination.resolve("data/settings.db"), "unix:gid"))
                .isEqualTo(Files.getAttribute(data, "unix:gid"));
        assertThat(ArchiveFilesystemMetadata.read(archive)).extracting(ArchiveFilesystemMetadata.Entry::path)
                .contains("data", "data/settings.db", "data/empty-state");
    }

    @Test
    void localRestoreRejectsLegacyArchiveWithoutFilesystemMetadata() throws Exception {
        Path archive = tempDir.resolve("legacy.zip");
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("data/settings.db"));
            zip.write("legacy".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        assertThatThrownBy(() -> new LocalAutarkOsFileOperations().restoreAppData(archive, "app", "vaultwarden", tempDir.resolve("restored")))
                .isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("missing filesystem metadata");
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
    void restoresSiblingFileLinksWithoutFollowingThemAndBlocksCycles() throws Exception {
        var files = new LocalAutarkOsFileOperations();
        var source = Files.createDirectory(tempDir.resolve("source"));
        Files.writeString(source.resolve("license"), "saved");
        Files.createSymbolicLink(source.resolve("reference"), Path.of("license"));
        Files.createSymbolicLink(source.resolve("chain"), Path.of("reference"));
        var zip = tempDir.resolve("library.zip");
        files.createPrefixedArchive(java.util.Map.of("app/data", source), zip);
        var restored = tempDir.resolve("restored");
        files.restoreAppData(zip, "full", "app", restored);
        assertThat(Files.readSymbolicLink(restored.resolve("data/reference"))).isEqualTo(Path.of("license"));
        assertThat(Files.readString(restored.resolve("data/reference"))).isEqualTo("saved");
        assertThat(Files.readString(restored.resolve("data/chain"))).isEqualTo("saved");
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
