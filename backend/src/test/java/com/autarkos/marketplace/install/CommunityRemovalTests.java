package com.autarkos.marketplace.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.backups.BackupArchiveService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.testsupport.DockerInventoryTestData;

class CommunityRemovalTests {
    @Test
    void removalKeepsManagedFoldersWithoutClaimingACheckpoint(@TempDir Path root) throws Exception {
        var app = new InstalledApp("it-tools", "IT-Tools", "stopped", root.toString(), "autark-os-it-tools", "", Instant.now());
        var folder = Files.createDirectory(root.resolve("data"));
        var data = Files.writeString(folder.resolve("example"), "retained");
        var compose = Files.createFile(root.resolve("compose.yaml"));
        var repository = mock(InstalledAppRepository.class);
        var executor = mock(DockerComposeExecutor.class);
        when(executor.down(compose, app.composeProject())).thenReturn(new RuntimeModels.DockerComposeResult(0, List.of()));
        var inventory = mock(DockerInventoryService.class);
        when(inventory.requireFresh()).thenReturn(DockerInventoryTestData.empty());
        var archives = mock(BackupArchiveService.class);
        var service = new AppUninstallService(repository, executor, null, mock(TailscaleService.class),
                mock(ActivityLogService.class), new RecoveryOperationCoordinator(), inventory, archives);
        var plan = service.uninstallPlan(app, true);
        assertThat(plan.safetyCheckpointPlanned()).isFalse();
        assertThat(plan.safetyCheckpointMessage()).contains("No automatic checkpoint");
        var result = service.uninstall(app, InstallModels.InstallSettings.defaults(""), compose,
                new ManagedStorageContractService.Contract(app, Map.of("data", folder), true));
        assertThat(result.status()).isEqualTo("removed");
        assertThat(Files.readString(data)).isEqualTo("retained");
        verify(repository).completeUninstall(eq(app.appId()), contains("declared app data was kept on disk"));
        verify(repository, never()).deleteApp(anyString());
        verifyNoInteractions(archives);
    }
}
