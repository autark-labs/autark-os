package com.autarkos.marketplace.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.marketplace.install.AppReliabilityService;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.install.AppTelemetryService;

class InstalledAppsControllerTests {

    @Test
    void appListReadUsesCachedApplicationState() {
        AppReliabilityService lifecycleService = mock(AppReliabilityService.class);
        AppTelemetryService metricsService = mock(AppTelemetryService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AppRuntimeView app = appRuntimeView("vaultwarden");
        when(applicationStateService.snapshot()).thenReturn(applicationStateWith(app));
        InstalledAppsController controller = new InstalledAppsController(
                lifecycleService,
                metricsService,
                applicationStateService);

        List<AppRuntimeView> apps = controller.apps();

        assertThat(apps).containsExactly(app);
        assertThat(controller.app(app.appId())).isSameAs(app);
    }

    @Test
    void telemetryReadsTheSameManagedInventoryAsMyApps() {
        AppReliabilityService lifecycleService = mock(AppReliabilityService.class);
        AppTelemetryService metricsService = mock(AppTelemetryService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AppRuntimeView app = appRuntimeView("vaultwarden");
        when(applicationStateService.snapshot()).thenReturn(applicationStateWith(app));
        InstalledAppsController controller = new InstalledAppsController(
                lifecycleService,
                metricsService,
                applicationStateService);

        when(metricsService.sample(applicationStateService.snapshot())).thenReturn(
                new AppTelemetryService.Sample(Map.of(), Map.of(app.appId(), app.telemetry())));
        Map<String, RuntimeModels.AppTelemetry> telemetry = controller.telemetry();

        assertThat(telemetry).containsEntry("vaultwarden", app.telemetry());
        assertThat(controller.telemetry(app.appId())).isSameAs(app.telemetry());
    }

    private ApplicationState applicationStateWith(AppRuntimeView app) {
        return new ApplicationState(
                List.of(com.autarkos.testsupport.ApplicationViewTestRecords.managed(app)),
                Instant.parse("2026-06-21T12:00:00Z"));
    }

    private AppRuntimeView appRuntimeView(String appId) {
        return new AppRuntimeView(
                appId,
                "Vaultwarden",
                "Security",
                "Passwords",
                "1.0.0",
                "",
                ApplicationRuntimeState.READY,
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
                null,
                null,
                null,
                List.of(),
                null,
                List.of(), null);
    }

}
