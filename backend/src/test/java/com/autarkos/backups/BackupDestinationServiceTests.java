package com.autarkos.backups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.ProjectSettingsRepository;

class BackupDestinationServiceTests {

    @TempDir
    Path tempDir;

    private Path externalTestRoot;

    @AfterEach
    void removeExternalTestRoot() throws IOException {
        if (externalTestRoot == null || !Files.exists(externalTestRoot)) {
            return;
        }
        try (var paths = Files.walk(externalTestRoot)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Test cleanup must not hide an assertion failure.
                }
            });
        }
    }

    @Test
    void offersWritableLocalDataMountsAndChecksIdentityBeforeCreatingAnything() throws Exception {
        assertThat(BackupDestinationService.dataMount("/dev/sda1 /media/owner/Drive\\040A ext4 rw,relatime 0 0"))
                .isEqualTo(Path.of("/media/owner/Drive A"));
        assertThat(BackupDestinationService.dataMount("/dev/sda1 /mnt/archive ext4 ro,relatime 0 0")).isNull();
        assertThat(BackupDestinationService.dataMount("/dev/sda1 /boot ext4 rw,relatime 0 0")).isNull();
        assertThat(BackupDestinationService.dataMount("remote /mnt/share nfs rw,relatime 0 0")).isNull();
        var settings = new HashMap<String, String>();
        var mount = Files.createDirectories(externalRoot());
        var service = service(settings, mount);
        var choice = service.driveChoice(mount);
        assertThat(choice.identity()).isEqualTo("external-drive");
        assertThat(Path.of(choice.path())).doesNotExist();
        assertThatThrownBy(() -> service.configure(choice.path(), "another-drive"))
                .isInstanceOf(InstallationException.class);
        assertThat(Path.of(choice.path())).doesNotExist();
        assertThat(settings).isEmpty();
        assertThat(service.configure(choice.path(), choice.identity()).ready()).isTrue();
    }

    @Test
    void configuresAnExternalDestinationAndPersistsItsMountIdentity() throws Exception {
        Map<String, String> settings = new HashMap<>();
        Path external = Files.createDirectories(externalRoot().resolve("backups"));
        BackupDestinationService service = service(settings, external);

        BackupModels.BackupDestination destination = service.configure(external.toString());

        assertThat(destination.kind()).isEqualTo("external");
        assertThat(destination.status()).isEqualTo("ready");
        assertThat(destination.protectsAgainstRuntimeDriveFailure()).isTrue();
        assertThat(settings).containsEntry(BackupDestinationService.DESTINATION_PATH, external.toString());
        assertThat(settings).containsEntry(BackupDestinationService.DESTINATION_IDENTITY, "external-drive");
    }

    @Test
    void keepsExistingArchivesReadableWhenSwitchingBetweenLocalAndExternal() throws Exception {
        Map<String, String> settings = new HashMap<>();
        Path external = Files.createDirectories(externalRoot().resolve("backups"));
        BackupDestinationService service = service(settings, external);
        Path internal = service.activeRoot();
        Path localArchive = Files.writeString(internal.resolve("local.zip"), "local backup");

        service.configure(external.toString());
        assertThat(service.activeRoot()).isEqualTo(external);
        assertThat(service.approvedRootForArchive(localArchive)).isEqualTo(internal);
        assertThat(service.archiveAvailable(localArchive)).isTrue();
        assertThat(service.archiveAvailable(internal.resolve("missing.zip"))).isFalse();
        assertThatThrownBy(() -> service.approvedRootForArchive(internal.resolveSibling("backups-other/other.zip")))
                .isInstanceOf(InstallationException.class);
        assertThat(Files.readString(localArchive)).isEqualTo("local backup");
        assertThat(external.resolve("local.zip")).doesNotExist();

        Path externalArchive = Files.writeString(external.resolve("external.zip"), "external backup");
        service.configure(internal.toString());
        assertThat(service.current().kind()).isEqualTo("internal");
        assertThat(service.activeRoot()).isEqualTo(internal);
        assertThat(service.archiveAvailable(localArchive)).isTrue();
        assertThat(service.approvedRootForArchive(externalArchive)).isEqualTo(external);
        assertThat(service.archiveAvailable(externalArchive)).isTrue();
        assertThat(Files.readString(externalArchive)).isEqualTo("external backup");
        assertThat(internal.resolve("external.zip")).doesNotExist();
        assertThatThrownBy(() -> service.approvedRootForArchive(internal.resolve("../apps/other.zip")))
                .isInstanceOf(InstallationException.class);
    }

    @Test
    void rejectedChangePreservesTheCurrentDestination() throws Exception {
        Map<String, String> settings = new HashMap<>();
        Path external = Files.createDirectories(externalRoot().resolve("backups"));
        BackupDestinationService service = service(settings, external);
        service.configure(external.toString());
        Map<String, String> saved = Map.copyOf(settings);

        assertThatThrownBy(() -> service.configure(tempDir.resolve("runtime/apps").toString()))
                .isInstanceOf(InstallationException.class);
        assertThat(settings).isEqualTo(saved);
        assertThat(service.activeRoot()).isEqualTo(external);
    }

    @Test
    void treatsADisconnectedExternalDriveAsMissingWithoutFallingBackToInternalStorage() {
        Map<String, String> settings = new HashMap<>();
        Path missing = externalRoot().resolve("backups");
        settings.put(BackupDestinationService.DESTINATION_PATH, missing.toString());
        settings.put(BackupDestinationService.DESTINATION_IDENTITY, "external-drive");
        BackupDestinationService service = service(settings, externalRoot());

        BackupModels.BackupDestination destination = service.current();

        assertThat(destination.status()).isEqualTo("missing");
        assertThat(destination.ready()).isFalse();
        assertThat(destination.message()).contains("will not fall back to internal storage");
        assertThatThrownBy(service::activeRoot)
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("will not fall back to internal storage");
    }

    @Test
    void rejectsRelativePathsBeforeTheyCanBecomeAnApprovedDestination() {
        BackupDestinationService service = service(new HashMap<>(), externalRoot());

        assertThatThrownBy(() -> service.preview("relative/backups"))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("absolute path");
    }

    @Test
    void lowSpaceBlocksNewWritesUntilTheReserveIsAvailable() throws Exception {
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(tempDir.toString());
        var layout = new RuntimeLayout(properties);
        var settings = mock(ProjectSettingsRepository.class);
        var inspector = mock(BackupDestinationService.DestinationInspector.class);
        long reserve = 512L * 1024 * 1024;
        when(inspector.inspect(org.mockito.ArgumentMatchers.any())).thenReturn(
                new BackupDestinationService.Inspection("/", "disk", "ext4", true, reserve - 1),
                new BackupDestinationService.Inspection("/", "disk", "ext4", true, reserve));
        var service = new BackupDestinationService(layout, settings, inspector);
        assertThatThrownBy(service::activeRoot).hasMessageContaining("512 MB");
        assertThat(service.activeRoot().startsWith(tempDir)).isTrue();
    }

    private BackupDestinationService service(Map<String, String> settings, Path externalRoot) {
        ProjectSettingsRepository repository = mock(ProjectSettingsRepository.class);
        when(repository.readAll()).thenAnswer(invocation -> new HashMap<>(settings));
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Map<String, String> values = invocation.getArgument(0, Map.class);
            settings.putAll(values);
            return null;
        }).when(repository).saveValues(anyMap());

        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(tempDir.resolve("runtime").toString());
        RuntimeLayout runtimeLayout = new RuntimeLayout(properties);
        return new BackupDestinationService(runtimeLayout, repository, new TestInspector(runtimeLayout.runtimeRoot(), externalRoot));
    }

    private Path externalRoot() {
        if (externalTestRoot == null) {
            externalTestRoot = Path.of(System.getProperty("user.home"), ".autark-os-destination-test-" + UUID.randomUUID()).toAbsolutePath().normalize();
        }
        return externalTestRoot;
    }

    private static final class TestInspector implements BackupDestinationService.DestinationInspector {
        private final Path runtimeRoot;
        private final Path externalRoot;

        private TestInspector(Path runtimeRoot, Path externalRoot) {
            this.runtimeRoot = runtimeRoot;
            this.externalRoot = externalRoot;
        }

        @Override
        public void createDirectories(Path path) throws IOException {
            Files.createDirectories(path);
        }

        @Override
        public BackupDestinationService.Inspection inspect(Path path) {
            Path normalized = path.toAbsolutePath().normalize();
            boolean external = normalized.startsWith(externalRoot.toAbsolutePath().normalize());
            return new BackupDestinationService.Inspection(
                    external ? externalRoot.toString() : runtimeRoot.toString(),
                    external ? "external-drive" : "runtime-drive",
                    "ext4",
                    true,
                    2L * 1024L * 1024L * 1024L);
        }
    }
}
