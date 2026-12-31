package com.autarkos.marketplace.install;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.autarkos.apps.ApplicationState;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.compose.ProjectUsage;
import com.autarkos.marketplace.install.models.RuntimeModels.AppTelemetry;
import com.autarkos.monitoring.MonitoringMetricsService;
import com.autarkos.system.SystemMetricsService;

/** One on-demand sample of the owned running services, summed by installation. */
@Service
public class AppTelemetryService {
    private final ComposeProjects projects;
    private final MonitoringMetricsService monitoring;
    private final SystemMetricsService system;

    public AppTelemetryService(ComposeProjects projects, MonitoringMetricsService monitoring, SystemMetricsService system) {
        this.projects = projects;
        this.monitoring = monitoring;
        this.system = system;
    }

    public record Sample(Map<String, ProjectUsage> usage, Map<String, AppTelemetry> telemetry) {}

    public Sample sample(ApplicationState snapshot) {
        if (snapshot.stale() || snapshot.projects().isEmpty()) return new Sample(Map.of(), Map.of());
        var usage = projects.usage(snapshot.projects());
        if (usage.isEmpty()) return new Sample(usage, Map.of());
        long total = system.metrics().totalMemoryBytes();
        Instant now = Instant.now();
        Map<String, AppTelemetry> telemetry = new LinkedHashMap<>();
        usage.forEach((id, reading) -> telemetry.put(id, new AppTelemetry(
                reading.cpuPercent() + "%", reading.memoryBytes() + " B",
                total > 0 ? 100.0 * reading.memoryBytes() / total + "%" : "Unavailable",
                "Unavailable", "Unavailable", now)));
        monitoring.recordApps(telemetry);
        return new Sample(usage, telemetry);
    }
}
