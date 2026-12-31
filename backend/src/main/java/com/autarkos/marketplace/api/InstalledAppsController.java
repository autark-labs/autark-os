package com.autarkos.marketplace.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationViews;
import com.autarkos.marketplace.install.AppHealthSnapshot;
import com.autarkos.marketplace.install.AppReliabilityService;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.marketplace.install.models.ReliabilityModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.install.AppTelemetryService;

@RestController
@RequestMapping("/api/apps")
public class InstalledAppsController {

    private final AppReliabilityService reliability;
    private final AppTelemetryService samples;
    private final ApplicationStateService applicationStateService;

    public InstalledAppsController(AppReliabilityService reliability, AppTelemetryService samples, ApplicationStateService applicationStateService) {
        this.reliability = reliability;
        this.samples = samples;
        this.applicationStateService = applicationStateService;
    }

    @GetMapping
    public List<AppRuntimeView> apps() {
        return ApplicationViews.managedRuntimes(applicationStateService.snapshot());
    }

    @GetMapping("/access")
    public Map<String, AccessModels.AppAccessCheck> accessChecks() {
        Map<String, AccessModels.AppAccessCheck> checks = new LinkedHashMap<>();
        for (AppRuntimeView app : ApplicationViews.managedRuntimes(applicationStateService.snapshot())) {
            checks.put(app.appId(), cachedAccessCheck(app));
        }
        return checks;
    }

    @GetMapping("/telemetry")
    public Map<String, RuntimeModels.AppTelemetry> telemetry() {
        return samples.sample(applicationStateService.snapshot()).telemetry();
    }

    @GetMapping("/health")
    public Map<String, AppHealthSnapshot> healthSnapshots() {
        Map<String, AppHealthSnapshot> snapshots = new LinkedHashMap<>();
        for (AppRuntimeView app : ApplicationViews.managedRuntimes(applicationStateService.snapshot())) {
            if (app.healthSnapshot() != null) {
                snapshots.put(app.appId(), app.healthSnapshot());
            }
        }
        return snapshots;
    }

    @GetMapping("/reliability")
    public ReliabilityModels.AppReliabilitySummary reliabilitySummary() {
        return reliability.summarizeState(applicationStateService.snapshot());
    }

    @GetMapping("/{id}")
    public AppRuntimeView app(@PathVariable String id) {
        return apps().stream().filter(app -> id.equals(app.appId())).findFirst().orElseThrow(() ->
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
    }

    @GetMapping("/{id}/telemetry")
    public RuntimeModels.AppTelemetry telemetry(@PathVariable String id) {
        app(id);
        return telemetry().getOrDefault(id, RuntimeModels.AppTelemetry.unavailable());
    }

    @GetMapping("/{id}/health")
    public AppHealthSnapshot healthSnapshot(@PathVariable String id) {
        return app(id).healthSnapshot();
    }

    private AccessModels.AppAccessCheck cachedAccessCheck(AppRuntimeView app) {
        AppHealthSnapshot health = app.healthSnapshot();
        if (health == null || health.localAccessStatus() == null || "not_configured".equals(health.localAccessStatus())) {
            return AccessModels.AppAccessCheck.notConfigured(app.appId());
        }
        String message = "reachable".equals(health.localAccessStatus()) ? "App link is responding." : "App is running, but the link is not responding.";
        return new AccessModels.AppAccessCheck(app.appId(), app.accessUrl(), health.localAccessStatus(), message, health.checkedAt());
    }

}
