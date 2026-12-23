package com.autarkos.marketplace.install;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.activity.ActivityLogService;
import com.autarkos.automation.AutomationService;
import com.autarkos.backups.RecoveryOperationConflictException;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;

class AppGuardianServiceTests {

    @Test
    void healthyLocalAppGetsItsRequestedLinkAfterSignInWithoutContainerAutomation() {
        var repository = mock(InstalledAppRepository.class);
        var lifecycle = mock(AppLifecycleService.class);
        var states = mock(ApplicationStateService.class);
        var guardian = new AppGuardianService(repository, lifecycle, true, mock(ActivityLogService.class),
                mock(AutomationService.class), states);
        when(repository.findAllApps()).thenReturn(List.of(new InstalledApp("vaultwarden", "Vaultwarden", "Ready",
                "/runtime/apps/vaultwarden", "autark-os-vaultwarden", "http://localhost:8090", Instant.now())));
        when(lifecycle.reconcilePrivateLink("vaultwarden")).thenReturn(true);
        for (String status : List.of("waiting", "unknown", "missing", "verified", "mismatched")) {
            var health = new AppHealthSnapshot("vaultwarden", "Ready", "", "", "Ready", "reachable",
                    status, false, Instant.now());
            when(states.snapshot()).thenReturn(applicationStateWith(runtimeView("vaultwarden", health)));
            guardian.inspectAndRepair();
        }
        verify(lifecycle).reconcilePrivateLink("vaultwarden");
        verify(states).refreshInBackground();
        verify(lifecycle, never()).repair("vaultwarden", true);
    }

    @Test
    void privateLinkFailuresBackOffAndReconnectAllowsAnotherAttempt() {
        var repository = mock(InstalledAppRepository.class);
        var lifecycle = mock(AppLifecycleService.class);
        var states = mock(ApplicationStateService.class);
        var guardian = guardian(repository, lifecycle, states);
        when(repository.findAllApps()).thenReturn(List.of(new InstalledApp("vaultwarden", "Vaultwarden", "Ready",
                "/runtime/apps/vaultwarden", "autark-os-vaultwarden", "http://localhost:8090", Instant.now())));
        when(repository.settingsFor("vaultwarden")).thenReturn(Optional.of(settings()));
        when(lifecycle.reconcilePrivateLink("vaultwarden")).thenThrow(new IllegalStateException()).thenReturn(true);
        for (String status : List.of("missing", "missing", "waiting", "mismatched", "unknown", "missing")) {
            var health = new AppHealthSnapshot("vaultwarden", "Needs attention", "", "", "Ready", "reachable",
                    status, false, Instant.now());
            when(states.snapshot()).thenReturn(applicationStateWith(runtimeView("vaultwarden", health)));
            guardian.inspectAndRepair();
        }
        verify(lifecycle, org.mockito.Mockito.times(2)).reconcilePrivateLink("vaultwarden");
        verify(states).refreshInBackground();
        verify(lifecycle, never()).repair("vaultwarden", true);
    }

    @Test
    void scheduledGuardianReadsCachedHealthWithoutLiveProbe() {
        InstalledAppRepository repository = mock(InstalledAppRepository.class);
        AppLifecycleService lifecycleService = mock(AppLifecycleService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        InstalledApp app = new InstalledApp(
                "vaultwarden",
                "Vaultwarden",
                "Ready",
                "/runtime/apps/vaultwarden",
                "autark-os-vaultwarden",
                "http://localhost:8090",
                Instant.parse("2026-06-21T12:00:00Z"));
        when(repository.findAllApps()).thenReturn(List.of(app));
        when(repository.settingsFor("vaultwarden")).thenReturn(Optional.of(new InstallModels.InstallSettings(
                "http://localhost:8090",
                null,
                false,
                Map.of(),
                InstallModels.BackupPolicy.defaults(),
                "local",
                "optional",
                8090,
                "http",
                null,
                null,
                null,
                null,
                true)));
        when(applicationStateService.snapshot()).thenReturn(applicationStateWith(runtimeView("vaultwarden", health("Ready"))));
        AppGuardianService guardian = guardian(repository, lifecycleService, applicationStateService);

        guardian.inspectAndRepair();

        verify(lifecycleService, never()).healthSnapshot("vaultwarden");
        verify(lifecycleService, never()).repair("vaultwarden", true);
    }

    @Test
    void guardianDefersRepairWhenRecoveryWorkOwnsTheMutationSlot() {
        InstalledAppRepository repository = mock(InstalledAppRepository.class);
        AppLifecycleService lifecycleService = mock(AppLifecycleService.class);
        InstalledApp app = new InstalledApp(
                "vaultwarden", "Vaultwarden", "Ready", "/runtime/apps/vaultwarden", "autark-os-vaultwarden", "http://localhost:8090", Instant.now());
        when(repository.findAllApps()).thenReturn(List.of(app));
        when(repository.settingsFor("vaultwarden")).thenReturn(Optional.of(settings()));
        doThrow(new RecoveryOperationConflictException(
                RecoveryOperationCoordinator.Operation.APP_BACKUP,
                RecoveryOperationCoordinator.Operation.APP_LIFECYCLE))
                .when(lifecycleService).repair("vaultwarden", true);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        when(applicationStateService.snapshot()).thenReturn(applicationStateWith(runtimeView("vaultwarden", health("Needs attention"))));
        AppGuardianService guardian = guardian(repository, lifecycleService, applicationStateService);

        guardian.inspectAndRepair();

        verify(repository).recordEvent("vaultwarden", "guardian_repair_deferred", "Autark-OS will retry repair after the active recovery operation finishes.");
    }

    private AppGuardianService guardian(
            InstalledAppRepository repository,
            AppLifecycleService lifecycleService,
            ApplicationStateService applicationStateService) {
        AutomationService automation = mock(AutomationService.class);
        when(automation.recipeEnabled(AutomationService.RESTART_UNHEALTHY_APP)).thenReturn(true);
        return new AppGuardianService(
                repository,
                lifecycleService,
                true,
                mock(ActivityLogService.class),
                automation,
                applicationStateService);
    }

    private InstallModels.InstallSettings settings() {
        return new InstallModels.InstallSettings(
                "http://localhost:8090", null, false, Map.of(), InstallModels.BackupPolicy.defaults(),
                "local", "optional", 8090, "http", null, null, null, null, true);
    }

    private ApplicationState applicationStateWith(AppRuntimeView app) {
        return new ApplicationState(
                List.of(com.autarkos.testsupport.ApplicationViewTestRecords.managed(app)),
                Instant.parse("2026-06-21T12:00:00Z"));
    }

    private AppRuntimeView runtimeView(String appId, AppHealthSnapshot health) {
        return new AppRuntimeView(
                appId,
                "Vaultwarden",
                "Security",
                "Passwords",
                "1.0.0",
                "",
                ApplicationRuntimeState.fromStatus(health.status()),
                "/runtime/apps/" + appId,
                "autark-os-" + appId,
                "http://localhost:8090",
                null,
                null,
                null,
                Instant.parse("2026-06-21T12:00:00Z"),
                "Backups disabled",
                "backup_disabled",
                null,
                RuntimeModels.AppTelemetry.unavailable(),
                health,
                null,
                null,
                List.of(),
                null,
                List.of());
    }

    private AppHealthSnapshot health(String status) {
        return new AppHealthSnapshot(
                "vaultwarden",
                status,
                status,
                "Cached health",
                "Ready",
                "reachable",
                "not_configured",
                false,
                Instant.parse("2026-06-21T12:00:00Z"));
    }
}
