package com.autarkos.marketplace.install;

import java.time.Instant;
import org.springframework.stereotype.Service;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.api.AutarkOsStates.AppStatus;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.install.models.AccessModels.AppAccessCheck;

@Service
public class AppHealthService {
    private final InstalledAppRepository repository;
    private final AppAccessChecker checker;
    private final ActivityLogService activity;
    private final RecoveryOperationCoordinator operations;

    public AppHealthService(InstalledAppRepository repository, AppAccessChecker checker,
            ActivityLogService activity, RecoveryOperationCoordinator operations) {
        this.repository = repository;
        this.checker = checker;
        this.activity = activity;
        this.operations = operations;
    }

    AppHealthSnapshot observe(InstalledApp app, ComposeProjects.View view, DockerInventorySnapshot inventory) {
        var route = view.accessRoute();
        var containers = inventory.ownedContainersFor(app.appId(), app.composeProject());
        boolean unhealthy = containers.size() == view.images().size()
                && containers.stream().allMatch(c -> "running".equals(c.state()))
                && containers.stream().anyMatch(c -> "unhealthy".equals(c.health()));
        String docker = switch (view.status()) {
            case "Running" -> AppStatus.READY;
            case "Starting" -> AppStatus.STARTING;
            case "Stopped", "Not started" -> AppStatus.STOPPED;
            default -> unhealthy ? "Unhealthy" : AppStatus.NEEDS_ATTENTION;
        };
        var check = checkLocal(app, view);
        Instant now = Instant.now();
        Instant started = containers.stream().map(c -> c.startedAt()).filter(java.util.Objects::nonNull)
                .max(Instant::compareTo).orElse(app.installedAt());
        boolean grace = started.plusSeconds(60).isAfter(now);
        String status = switch (docker) {
            case AppStatus.STOPPED -> AppStatus.PAUSED;
            case AppStatus.STARTING -> grace ? AppStatus.STARTING : AppStatus.NEEDS_ATTENTION;
            case AppStatus.READY -> view.accessIssue() != null ? AppStatus.NEEDS_ATTENTION
                    : "unreachable".equals(check.status()) ? (grace ? AppStatus.STARTING : AppStatus.UNAVAILABLE) : AppStatus.READY;
            default -> AppStatus.NEEDS_ATTENTION;
        };
        String detail = view.accessIssue() != null ? view.accessIssue()
                : unhealthy ? "Docker reported an unhealthy service."
                : "unreachable".equals(check.status()) ? check.message() : view.status();
        var snapshot = new AppHealthSnapshot(app.appId(), status, status, detail, docker, check.status(),
                route.privateLinkStatus(), grace && (unhealthy || AppStatus.STARTING.equals(status)), now);
        if (operations.plannedDowntime(app.appId())) return snapshot;
        if (!"not_configured".equals(check.status())) {
            repository.updateAccessCheckTimestamps(app.appId(), now.toString(), "reachable".equals(check.status()) ? 1 : 0);
        }
        repository.healthFor(app.appId()).filter(previous -> !snapshot.startupGrace() && !previous.status().equals(status))
                .ifPresent(previous -> {
                    String message = app.appName() + " changed from " + previous.status() + " to " + status + ".";
                    repository.recordEvent(app.appId(), "health_changed", message);
                    if (AppStatus.READY.equals(status)) {
                        activity.success("applications", "health_changed", app.appName() + " is ready", message, app.appId());
                    } else if (AppStatus.NEEDS_ATTENTION.equals(status) || AppStatus.UNAVAILABLE.equals(status)) {
                        activity.warning("applications", "health_changed", app.appName() + " needs attention", message, app.appId());
                    }
                });
        repository.saveHealthSnapshot(snapshot);
        repository.updateStatus(app.appId(), status);
        return snapshot;
    }

    private AppAccessCheck checkLocal(InstalledApp app, ComposeProjects.View view) {
        var route = view.accessRoute();
        if (!"Running".equals(view.status()) || route.backendTargetUrl() == null
                || (view.accessIssue() != null && !"missing".equals(route.privateLinkStatus()))) {
            return AppAccessCheck.notConfigured(app.appId());
        }
        return checker.accessCheck(app.appId(), route.backendTargetUrl());
    }
}
