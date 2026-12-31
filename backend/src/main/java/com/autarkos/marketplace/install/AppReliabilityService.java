package com.autarkos.marketplace.install;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import com.autarkos.api.AutarkOsStates;
import com.autarkos.marketplace.install.models.ReliabilityModels;
import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationViews;

@org.springframework.stereotype.Service
public class AppReliabilityService {
    private final InstalledAppRepository repository;

    public AppReliabilityService(InstalledAppRepository repository) {
        this.repository = repository;
    }

    public ReliabilityModels.AppReliabilitySummary summarizeState(ApplicationState state) {
        Instant checkedAt = Instant.now();
        var apps = ApplicationViews.managedRuntimes(state);
        int ready = countByStatus(apps, AutarkOsStates.AppStatus.READY);
        int starting = countByStatus(apps, AutarkOsStates.AppStatus.STARTING);
        int paused = countByStatus(apps, AutarkOsStates.AppStatus.PAUSED);
        int needsAttention = countByStatus(apps, AutarkOsStates.AppStatus.NEEDS_ATTENTION);
        int unavailable = countByStatus(apps, AutarkOsStates.AppStatus.UNAVAILABLE);
        List<ReliabilityModels.AppReliabilityIssue> issues = apps.stream()
                .filter(app -> app.healthSnapshot() != null && List.of(AutarkOsStates.AppStatus.NEEDS_ATTENTION,
                        AutarkOsStates.AppStatus.UNAVAILABLE).contains(app.healthSnapshot().status()))
                .map(this::reliabilityIssue)
                .toList();
        List<ReliabilityModels.AppReliabilityActivity> allActivity = apps.stream()
                .flatMap(app -> repository.eventsFor(app.appId(), 20).stream()
                        .filter(this::isReliabilityEvent)
                        .map(event -> reliabilityActivity(app, event)))
                .sorted((left, right) -> right.createdAt().compareTo(left.createdAt()))
                .toList();
        Instant recentWindow = checkedAt.minus(Duration.ofHours(24));
        int successfulRepairs = countActivityByTone(allActivity, recentWindow, "success");
        int failedRepairs = countActivityByTone(allActivity, recentWindow, "danger");
        String posture = issues.isEmpty() ? "healthy" : unavailable > 0 ? "critical" : "warning";

        return new ReliabilityModels.AppReliabilitySummary(
                posture,
                reliabilityHeadline(posture),
                reliabilitySummaryText(posture, issues.size(), successfulRepairs, failedRepairs),
                apps.size(),
                ready,
                starting,
                paused,
                needsAttention,
                unavailable,
                (int) apps.stream().filter(app -> app.settings() != null && app.settings().tailscaleEnabled()).count(),
                (int) apps.stream().filter(app -> app.settings() != null && app.settings().autoRepairEnabled()).count(),
                successfulRepairs,
                failedRepairs,
                issues,
                allActivity.stream().limit(10).toList(),
                checkedAt);
    }

    private int countByStatus(List<AppRuntimeView> apps, String status) {
        return (int) apps.stream().filter(app -> app.healthSnapshot() != null && status.equals(app.healthSnapshot().status())).count();
    }

    private int countActivityByTone(List<ReliabilityModels.AppReliabilityActivity> activity, Instant since, String tone) {
        return (int) activity.stream()
                .filter(item -> item.createdAt().isAfter(since))
                .filter(item -> tone.equals(item.tone()))
                .count();
    }

    private ReliabilityModels.AppReliabilityIssue reliabilityIssue(AppRuntimeView app) {
        var health = app.healthSnapshot();
        boolean privateLink = "missing".equals(health.privateAccessStatus());
        boolean canRepair = privateLink || "Unhealthy".equals(health.dockerStatus());
        return new ReliabilityModels.AppReliabilityIssue(app.appId(), app.appName(), health.status(),
                health.message(), health.detail(), privateLink ? "Repair private link" :
                canRepair ? "Repair app" : "Review in My Apps", canRepair, health.checkedAt());
    }

    private boolean isReliabilityEvent(AppEvent event) {
        return event.type().startsWith("guardian_")
                || event.type().contains("repair")
                || event.type().contains("health")
                || event.type().contains("private_access");
    }

    private ReliabilityModels.AppReliabilityActivity reliabilityActivity(AppRuntimeView app, AppEvent event) {
        return new ReliabilityModels.AppReliabilityActivity(
                event.id(),
                app.appId(),
                app.appName(),
                event.type(),
                event.message(),
                eventTone(event),
                event.createdAt());
    }

    private String eventTone(AppEvent event) {
        if (event.type().contains("failed")) return "danger";
        if (event.type().contains("completed") || event.type().equals("private_access_enabled")) return "success";
        if (event.type().contains("detected") || event.type().contains("started") || event.type().contains("health_changed")) return "warning";
        return "neutral";
    }

    private String reliabilityHeadline(String posture) {
        return switch (posture) {
            case "healthy" -> "Apps are stable";
            case "critical" -> "Some apps need help";
            default -> "Stability needs a quick review";
        };
    }

    private String reliabilitySummaryText(String posture, int issueCount, int successfulRepairs, int failedRepairs) {
        if ("healthy".equals(posture)) {
            return successfulRepairs > 0
                    ? "Autark-OS recently fixed issues and no apps currently need attention."
                    : "No app stability issues are currently reported.";
        }
        if (failedRepairs > 0) {
            return "Autark-OS found " + issueCount + " issue(s), and at least one repair needs your review.";
        }
        return "Autark-OS found " + issueCount + " issue(s) and will try safe fixes when automatic repair is enabled.";
    }
}
