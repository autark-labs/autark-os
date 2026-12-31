package com.autarkos.marketplace.install;

import java.io.IOException;
import java.time.Instant;
import java.util.*;

import org.springframework.stereotype.Service;

import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.compose.ProjectBackups;
import com.autarkos.marketplace.install.models.AccessModels.*;
import com.autarkos.marketplace.install.models.RuntimeModels.AppTelemetry;

/** Assemble one managed runtime per verified SQL registration, including custom images. */
@Service
public class AppLifecycleService {
    private final ComposeProjects projects;
    private final ProjectBackups backups;
    private final InstalledAppRepository repository;
    private final AppHealthService health;

    public AppLifecycleService(ComposeProjects projects, ProjectBackups backups, InstalledAppRepository repository,
            AppHealthService health) {
        this.projects = projects;
        this.backups = backups;
        this.repository = repository;
        this.health = health;
    }

    public List<AppRuntimeView> listApps(DockerInventorySnapshot inventory) {
        var views = projects.views(inventory);
        if (views.isEmpty()) return List.of();
        Map<String, Instant> copies = new HashMap<>();
        boolean readable = true;
        try {
            for (var copy : backups.list()) copies.putIfAbsent(copy.projectId(), copy.created());
        } catch (IOException | RuntimeException unavailable) {
            // A disconnected backup drive must not hide the installed applications.
            readable = false;
        }
        var result = new ArrayList<AppRuntimeView>();
        for (var view : views) {
            var app = repository.findAppById(view.id()).orElseThrow();
            var settings = repository.settingsFor(view.id()).orElseThrow();
            var route = view.accessRoute();
            var desired = new AccessDesiredState(settings.desiredAccessMode(), switch (view.audience()) {
                case "both" -> "Home network and Tailscale";
                case "private" -> "Tailscale";
                case "lan" -> "Home network";
                case "server" -> "Server only";
                default -> "No web page";
            }, settings.accessUrl(), settings.privateAccessUrl(), settings.expectedLocalPort(), "http",
                    settings.privateAccessRequirement(), settings.tailscaleEnabled(), false);
            var status = health.observe(app, view, inventory);
            if ("unreachable".equals(status.localAccessStatus()) || ("Starting".equals(view.status()) && !status.startupGrace())) {
                view = view.withHealth(status.startupGrace() ? "Starting" : "Check services", status.detail());
                route = view.accessRoute();
            }
            var observed = new AccessObservedState(route.localUrl(), route.privateUrl(), route.localPort(), "http",
                    route.privateLinkStatus(), status.checkedAt(), "reachable".equals(status.localAccessStatus())
                    ? status.checkedAt() : settings.lastSuccessfulAccessAt(), settings.lastRepairAttemptAt(), settings.lastRepairStatus());
            Instant copy = copies.get(view.id());
            result.add(new AppRuntimeView(view.id(), view.name(), "Apps", "Compose application", "",
                    view.images().getFirst(), ApplicationRuntimeState.fromStatus(status.status()), app.runtimePath(),
                    app.composeProject(), route.primaryOpenUrl(), route, desired, observed, app.installedAt(),
                    copy == null ? "" : copy.toString(),
                    !readable ? "unknown" : copy == null ? "not_protected" : "protected_by_restore_point",
                    settings, AppTelemetry.unavailable(), status, null, null, List.of(),
                    AppRemediationPolicy.remediation(view.name(), status.status(), settings.lastRepairStatus(),
                            settings.autoRepairEnabled(), copy != null, "Unhealthy".equals(status.dockerStatus())),
                    repository.eventsFor(view.id(), 10), view));
        }
        return List.copyOf(result);
    }
}
