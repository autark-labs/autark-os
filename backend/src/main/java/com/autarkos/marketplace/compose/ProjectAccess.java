package com.autarkos.marketplace.compose;

import java.util.List;
import java.util.Objects;

import com.autarkos.network.tailscale.TailscaleServeConfig;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.network.tailscale.TailscaleStatus;

import static com.autarkos.marketplace.compose.ComposePlan.require;

/** Private HTTPS always targets a dedicated loopback binding. The approved URL pins the Tailscale node and HTTPS port. */
final class ProjectAccess {
    private final TailscaleService tailscale;

    ProjectAccess(TailscaleService tailscale) {
        this.tailscale = tailscale;
    }

    record Routes(TailscaleStatus status, TailscaleServeConfig config) {
        boolean matches(ComposePlan plan) {
            if (!ready(status) || !config.available()) return false;
            var listeners = config.mappings().stream().filter(m -> Objects.equals(m.servePort(), plan.port())).toList();
            return listeners.size() == 1 && listeners.getFirst().matchesNodeProxy(plan.privateUrl(), plan.port());
        }
    }

    private static boolean ready(TailscaleStatus status) {
        return status.connected() && Boolean.TRUE.equals(status.magicDnsReady()) && Boolean.TRUE.equals(status.httpsReady());
    }

    Routes routes() {
        var status = tailscale.status();
        return new Routes(status, status.connected() ? tailscale.serveConfig()
                : TailscaleServeConfig.unavailable("offline", "", List.of()));
    }

    boolean verified(Routes routes, ComposePlan plan) {
        return routes.matches(plan) && plan.privateUrl().equals(tailscale.privateUrlForPort(routes.status(), plan.port()));
    }

    String status(Routes routes, ComposePlan plan, boolean owned) {
        if (!ready(routes.status()) || !routes.config().available()) return "waiting";
        if (!plan.privateUrl().equals(tailscale.privateUrlForPort(routes.status(), plan.port()))) return "mismatched";
        if (owned && routes.matches(plan)) return "verified";
        boolean occupied = routes.config().mappings().stream().anyMatch(m ->
                Objects.equals(m.servePort(), plan.port()) || Objects.equals(m.targetPort(), plan.port()));
        return occupied ? "mismatched" : "missing";
    }

    ComposePlan preview(ComposePlan plan, ComposePlan previous) {
        require(plan.port() > 0, "Choose private access only for a web app.");
        // An existing project must still reach review to switch off private access when DNS or Serve is unavailable.
        if (previous != null && previous.privateUrl() != null && plan.port() == previous.port()) {
            return plan.withPrivateUrl(previous.privateUrl());
        }
        var routes = routes();
        String url = tailscale.privateUrlForPort(routes.status(), plan.port());
        require(ready(routes.status()) && url != null, "In Access, connect this server to Tailscale and enable MagicDNS and HTTPS first.");
        checkFree(routes, plan.port());
        return plan.withPrivateUrl(url);
    }

    private void checkFree(Routes routes, int port) {
        require(routes.config().available(), "Could not check private links. Check Tailscale in Access and try again.");
        require(routes.config().mappings().stream().noneMatch(m -> Objects.equals(m.servePort(), port)
                        || Objects.equals(m.targetPort(), port)),
                "Another Tailscale link uses port " + port + ". Choose a different server port in the settings or Compose editor.");
    }

    void requireUnmapped(ComposePlan plan) {
        tailscale.invalidateServeConfig();
        checkFree(routes(), plan.port());
    }

    void check(ComposePlan plan, boolean alreadyOwned) {
        if (plan.privateUrl() == null) return;
        tailscale.invalidateServeConfig();
        var routes = routes();
        require(ready(routes.status()) && plan.privateUrl().equals(tailscale.privateUrlForPort(routes.status(), plan.port())),
                "Private access changed. Check Tailscale in Access and review the app again.");
        if (!alreadyOwned || !verified(routes, plan)) checkFree(routes, plan.port());
    }

    void enable(ComposePlan plan) {
        var result = tailscale.serveHttps(plan.port());
        require(result.configured() && plan.privateUrl().equals(result.privateUrl()),
                "The app started but its private link could not be verified. Check Tailscale in Access, then restart the app.");
    }

    void disconnect(ComposePlan plan) {
        require(plan.privateUrl().equals(tailscale.privateUrlForPort(plan.port()))
                        && tailscale.disableHttps(plan.port(), plan.port()).configured(),
                "Could not safely remove this app’s private link. Check Tailscale in Access and try again.");
    }
}
