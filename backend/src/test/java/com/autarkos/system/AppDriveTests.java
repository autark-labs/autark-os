package com.autarkos.system;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.runtime.AppDriveStore;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppDriveTests {
    @TempDir Path root;
    private final AppDriveStore.Location maple = new AppDriveStore.Location(
            "uuid:" + UUID.randomUUID(), "maple", "/mnt/maple", UUID.randomUUID());

    private RuntimeLayout layout() {
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        return new RuntimeLayout(properties);
    }

    @Test
    void missingAppDriveIsNeverReplacedByAnEmptyInstallFolder() throws Exception {
        var store = layout().drives();
        store.save(new AppDriveStore.State(maple, null, List.of()));
        store.initializeAppDirectory();
        assertThat(store.apps()).doesNotExist();
    }

    @Test
    void reconnectCannotUseAnOldMoveJournalToRestartContainers() throws Exception {
        var layout = layout();
        var drive = new AppDriveService(layout, new RecoveryOperationCoordinator(), mock(ApplicationStateService.class));
        assertThat(drive.status().connected()).isTrue();
        var pending = new AppDriveStore.State(layout.drives().state().active(), null, List.of("unknown-container"));
        layout.drives().save(pending);
        assertThat(drive.status().connected()).isFalse();
        assertThatThrownBy(drive::reconnect).isInstanceOf(InstallationException.class)
                .hasMessageContaining("interrupted drive move");
        assertThat(layout.drives().state()).isEqualTo(pending);
    }

    @Test
    void missingDriveSurvivesRestartWithoutFallingBackOrChangingRegisteredPaths() throws Exception {
        var layout = layout();
        var previous = layout.drives().state().active();
        var path = layout.appRoot("freshrss");
        Files.createDirectories(path);
        var pending = new AppDriveStore.State(maple, previous, List.of("running-before-stop"));
        layout.drives().save(pending);
        var restarted = layout();
        assertThat(restarted.appRoot("freshrss")).isEqualTo(path);
        assertThat(restarted.drives().state()).isEqualTo(pending);
        assertThat(restarted.drives().connected()).isFalse();
        assertThatThrownBy(restarted.drives()::requireConnected).isInstanceOf(InstallationException.class);
        assertThatThrownBy(restarted.drives()::reconnect).isInstanceOf(java.io.IOException.class);
        assertThat(restarted.drives().state()).isEqualTo(pending);
    }

    @Test
    void unreadableJournalCannotSelectTheSystemDrive() throws Exception {
        Files.writeString(root.resolve(".app-drive.json"), "{");
        assertThat(layout().drives().connected()).isFalse();
        assertThatThrownBy(layout().drives()::state).isInstanceOf(InstallationException.class);
    }

    @Test
    void storageTotalsExcludeTheSecondViewOfAppData() throws Exception {
        Files.writeString(root.resolve("system"), "abc");
        Path apps = Files.createDirectory(root.resolve("apps"));
        Files.writeString(apps.resolve("data"), "other");
        var operations = new RuntimeFileOperations();
        assertThat(operations.directorySize(root)).isEqualTo(8);
        assertThat(operations.directorySize(root, apps)).isEqualTo(3);
    }
}
