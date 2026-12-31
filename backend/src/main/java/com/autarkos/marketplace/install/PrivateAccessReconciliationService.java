package com.autarkos.marketplace.install;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationView;
import com.autarkos.apps.ApplicationViews;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.network.tailscale.TailscaleServeConfig;
import com.autarkos.network.tailscale.TailscaleServeMapping;
import com.autarkos.network.tailscale.TailscaleService;

@Service
public class PrivateAccessReconciliationService {

    private final ApplicationStateService applicationStateService;
    private final TailscaleService tailscaleService;

    public PrivateAccessReconciliationService(ApplicationStateService applicationStateService, TailscaleService tailscaleService) {
        this.applicationStateService = applicationStateService;
        this.tailscaleService = tailscaleService;
    }

    public AccessModels.PrivateAccessReconciliationReport report() {
        var snapshot = applicationStateService.snapshot();
        var privateApps = ApplicationViews.managed(snapshot).stream()
                .filter(app -> app.project() != null && app.project().privateAccess())
                // Stopping deliberately withdraws a route. A failed withdrawal still needs review.
                .filter(app -> app.project().accessIssue() != null || "Running".equals(app.project().status()))
                .toList();
        if (snapshot.stale() || snapshot.updatedAt() == null) {
            return unavailableReport("unavailable", "App status is out of date",
                    "Refresh app information before checking links.", privateApps);
        }
        var status = tailscaleService.status();
        if (!status.installed()) {
            return unavailableReport(privateApps.isEmpty() ? "optional" : "warning", "Install Tailscale to verify private links",
                    "Autark-OS cannot inspect private app links until Tailscale is installed.", privateApps);
        }
        if (!status.connected()) {
            return unavailableReport(privateApps.isEmpty() ? "optional" : "warning", "Connect Tailscale to verify private links",
                    "Autark-OS cannot inspect private app links until this device is connected.", privateApps);
        }

        TailscaleServeConfig config = tailscaleService.serveConfig();
        if (!config.available()) return unavailableReport("unavailable", "Private links could not be checked", config.message(), privateApps);
        var items = privateApps.stream()
                .map(app -> describe(app, config.mappings(), snapshot.updatedAt(), null))
                .toList();
        var staleMappings = staleMappings(privateApps, config);
        long healthy = items.stream().filter(item -> "healthy".equals(item.status())).count();
        boolean warning = healthy != items.size() || !staleMappings.isEmpty();
        return new AccessModels.PrivateAccessReconciliationReport(
                warning ? "warning" : "healthy",
                warning ? "Some private links need review" : "Private links are verified",
                healthy + " of " + items.size() + " private app link(s) match Tailscale Serve."
                        + (staleMappings.isEmpty() ? "" : " " + staleMappings.size() + " unassigned mapping(s) need review."),
                items, staleMappings, snapshot.updatedAt());
    }

    private AccessModels.PrivateAccessReconciliationReport unavailableReport(String status, String headline, String summary,
            List<ApplicationView> apps) {
        var items = apps.stream().map(app -> describe(app, List.of(), null, summary)).toList();
        return new AccessModels.PrivateAccessReconciliationReport(status, headline, summary, items, List.of(), Instant.now());
    }

    // Verification belongs to the application snapshot. Serve mappings here explain the result,
    // but cannot turn an unverified, foreign or withdrawn route into a usable link.
    private AccessModels.PrivateAccessReconciliationItem describe(ApplicationView app, List<TailscaleServeMapping> mappings,
            Instant checkedAt, String unavailable) {
        var route = app.runtime().accessRoute();
        Integer localPort = route.localPort();
        Integer httpsPort = route.privatePort();
        var settings = app.runtime().settings();
        String expected = settings == null ? null : settings.privateAccessUrl();
        String status = unavailable == null ? route.privateLinkStatus() : "waiting";
        boolean verified = "verified".equals(status) && route.privateUrl() != null;
        var mapping = mappings.stream().filter(item -> Objects.equals(item.servePort(), httpsPort)).findFirst().orElse(null);
        String message = verified ? "Private link verified" : "Private link needs attention";
        String detail = verified ? "The approved private link matches the app's local port and HTTPS endpoint."
                : unavailable != null ? unavailable
                : Objects.requireNonNullElse(app.project().accessIssue(), "Review the app's private access settings.");
        return new AccessModels.PrivateAccessReconciliationItem(
                app.id(), app.name(), verified ? "healthy" : status, message, detail,
                verified ? null : "waiting".equals(status) ? "Check Tailscale" : "Review private links",
                expected, verified ? route.privateUrl() : null, localPort,
                mapping == null ? null : mapping.servePort(), mapping == null ? null : mapping.target(),
                localPort, httpsPort, expected, "https:" + httpsPort + " -> 127.0.0.1:" + localPort,
                mappings.stream().filter(item -> Objects.equals(item.servePort(), httpsPort) || Objects.equals(item.targetPort(), localPort))
                        .map(item -> "https:" + item.servePort() + " -> " + item.target()).toList(),
                detail, verified ? checkedAt : null);
    }

    private List<AccessModels.PrivateAccessStaleMapping> staleMappings(List<ApplicationView> privateApps, TailscaleServeConfig config) {
        if ("dev_mock".equals(config.status())) return List.of();
        Set<Integer> expectedPorts = privateApps.stream().map(app -> app.runtime().accessRoute().privatePort())
                .collect(Collectors.toSet());
        return config.mappings().stream()
                .filter(mapping -> mapping.servePort() != null)
                .filter(mapping -> !expectedPorts.contains(mapping.servePort()))
                .map(mapping -> new AccessModels.PrivateAccessStaleMapping(
                        mapping.serviceName() == null || mapping.serviceName().isBlank()
                                ? "port-" + mapping.servePort()
                                : mapping.serviceName() + "-" + mapping.servePort(),
                        mapping.serviceName(), mapping.endpoint(), mapping.servePort(), mapping.target(), mapping.targetPort(),
                        "Unassigned private link found",
                        "No managed app currently expects this endpoint. Autark-OS leaves it unchanged. Review it in Tailscale diagnostics.",
                        null))
                .toList();
    }
}
