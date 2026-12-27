package com.autarkos.marketplace.install;

import static com.autarkos.marketplace.install.AppPrivateAccessPorts.portFromUrl;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.model.ApplicationManifest;

class AppRuntimeStatusResolver {

    List<String> containerNames(List<RuntimeModels.DockerContainerStatus> containers) {
        return containers.stream()
                .map(RuntimeModels.DockerContainerStatus::name)
                .filter(name -> name != null && !name.isBlank())
                .toList();
    }

    String accessUrl(InstalledApp app, ApplicationManifest manifest, List<RuntimeModels.DockerContainerStatus> containers) {
        // Stopped containers can still report their old port configuration.
        // They publish no live dashboard; the saved address is for the next start.
        if (!containers.isEmpty() && containers.stream().allMatch(container ->
                List.of("exited", "stopped", "created").contains(java.util.Objects.toString(container.state(), "").toLowerCase(java.util.Locale.ROOT)))) {
            return manifestAccessUrl(app, manifest);
        }
        Integer manifestPort = manifest == null ? null : portFromUrl(manifest.accessUrl());
        Integer storedPort = portFromUrl(app.accessUrl());
        return publishedAccessUrl(containers, manifestPort, storedPort)
                .orElseGet(() -> manifestAccessUrl(app, manifest));
    }

    java.util.Optional<String> publishedAccessUrl(List<RuntimeModels.DockerContainerStatus> containers, Integer manifestPort, Integer storedPort) {
        List<String> ports = containers.stream()
                .map(RuntimeModels.DockerContainerStatus::ports)
                .flatMap(portsValue -> publishedPorts(portsValue).stream())
                .distinct()
                .toList();
        if (ports.isEmpty()) {
            return java.util.Optional.empty();
        }
        if (manifestPort != null && ports.contains(manifestPort.toString())) {
            return java.util.Optional.of(browserUrl(containers, manifestPort));
        }
        if (storedPort != null && ports.contains(storedPort.toString())) {
            return java.util.Optional.of(browserUrl(containers, storedPort));
        }
        return java.util.Optional.of(browserUrl(containers, Integer.parseInt(ports.get(0))));
    }

    private String browserUrl(List<RuntimeModels.DockerContainerStatus> containers, int port) {
        // Derive exposure from observed bindings, including older installs whose
        // stored preference did not actually control Compose.
        boolean networkBound = containers.stream().map(RuntimeModels.DockerContainerStatus::ports)
                .filter(java.util.Objects::nonNull)
                .map(value -> value.replace("-\\u003e", "->"))
                .anyMatch(value -> {
                    var matches = java.util.regex.Pattern.compile("(\\[[^]]+]|[0-9.]+):" + port + "->").matcher(value);
                    while (matches.find()) {
                        String bind = matches.group(1);
                        if (!bind.startsWith("127.") && !bind.equals("[::1]")) return true;
                    }
                    return false;
                });
        return "http://" + (networkBound ? com.autarkos.network.HostAddress.lanAddress() : "localhost") + ":" + port;
    }

    List<String> publishedPorts(String ports) {
        if (ports == null || ports.isBlank()) {
            return List.of();
        }
        java.util.ArrayList<String> matches = new java.util.ArrayList<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(?::|0\\.0\\.0\\.0:|\\[::]:)(\\d+)(?:->|-\\\\u003e)").matcher(ports);
        while (matcher.find()) {
            matches.add(matcher.group(1));
        }
        return matches;
    }

    String protocolFromUrl(String accessUrl) {
        if (accessUrl == null || accessUrl.isBlank()) {
            return "http";
        }
        try {
            String scheme = URI.create(accessUrl).getScheme();
            return scheme == null || scheme.isBlank() ? "http" : scheme.toLowerCase();
        } catch (IllegalArgumentException exception) {
            return "http";
        }
    }

    String manifestAccessUrl(InstalledApp app, ApplicationManifest manifest) {
        if (app.accessUrl() != null && !app.accessUrl().isBlank()) return app.accessUrl();
        if (manifest == null) {
            return app.accessUrl();
        }
        if (manifest.accessUrl() != null && !manifest.accessUrl().isBlank()) {
            return manifest.accessUrl();
        }
        return app.accessUrl();
    }

    AppRuntimeStatus normalize(List<RuntimeModels.DockerContainerStatus> containers) {
        return normalize(containers, List.of());
    }

    AppRuntimeStatus normalize(List<RuntimeModels.DockerContainerStatus> containers, ApplicationManifest manifest) {
        return normalize(containers, manifest, false);
    }

    AppRuntimeStatus normalize(List<RuntimeModels.DockerContainerStatus> containers, ApplicationManifest manifest,
            boolean checkingStartup) {
        List<String> requiredServices = manifest == null || manifest.runtime() == null || manifest.runtime().services() == null
                ? List.of()
                : manifest.runtime().services().stream()
                        .map(com.autarkos.marketplace.model.RuntimeServiceManifest::name)
                        .filter(name -> name != null && !name.isBlank())
                        .toList();
        var status = normalize(containers, requiredServices);
        // Docker can exhaust its probes while a running app is still initializing its database.
        if (!"failing".equals(status.healthCheck()) || !containers.stream().allMatch(this::running)) {
            return status;
        }
        // Install and restore enforce their own deadline. Monitoring needs actual start times.
        Instant start = containers.stream().filter(this::unhealthy)
                .map(container -> java.util.Objects.requireNonNullElse(container.startedAt(), Instant.EPOCH))
                .min(Instant::compareTo).orElse(Instant.EPOCH);
        if (checkingStartup || (manifest != null && manifest.health() != null
                && start.plusSeconds(manifest.health().startupGraceSeconds()).isAfter(Instant.now()))) {
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.STARTING, status.technicalStatus(), "starting", start);
        }
        return status;
    }

    AppRuntimeStatus normalize(List<RuntimeModels.DockerContainerStatus> containers, List<String> requiredServices) {
        if (containers.isEmpty()) {
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.STOPPED, "No managed containers found", "not running");
        }
        String technicalStatus = containers.stream()
                .map(this::technicalStatus)
                .reduce((left, right) -> left + "; " + right)
                .orElse("No managed containers found");
        List<String> missingServices = requiredServices.stream()
                .filter(required -> containers.stream().noneMatch(container -> required.equals(container.service())))
                .toList();
        if (!missingServices.isEmpty()) {
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.NEEDS_ATTENTION, technicalStatus
                    + "; missing required service(s): " + String.join(", ", missingServices), "incomplete");
        }
        if (containers.stream().anyMatch(this::unhealthy)) {
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.NEEDS_ATTENTION, technicalStatus, "failing");
        }
        if (containers.stream().anyMatch(this::starting)) {
            // The oldest still-starting service sets the deadline. A sibling restart must not extend it.
            var start = containers.stream().filter(this::starting)
                    .map(RuntimeModels.DockerContainerStatus::startedAt).filter(java.util.Objects::nonNull)
                    .min(java.time.Instant::compareTo).orElse(null);
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.STARTING, technicalStatus, "starting", start);
        }
        if (containers.stream().allMatch(this::stopped)) {
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.STOPPED, technicalStatus, "not running");
        }
        List<RuntimeModels.DockerContainerStatus> requiredContainers = requiredServices.isEmpty()
                ? containers
                : containers.stream().filter(container -> requiredServices.contains(container.service())).toList();
        if (requiredContainers.stream().anyMatch(this::stopped)) {
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.NEEDS_ATTENTION,
                    technicalStatus + "; a required service is stopped", "incomplete");
        }
        if (containers.stream().anyMatch(this::running)) {
            String health = containers.stream().anyMatch(this::healthy) ? "passing" : "running";
            return new AppRuntimeStatus(AutarkOsStates.AppStatus.READY, technicalStatus, health);
        }
        return new AppRuntimeStatus(AutarkOsStates.AppStatus.STARTING, technicalStatus, "pending");
    }

    private boolean running(RuntimeModels.DockerContainerStatus container) {
        return normalized(container.state()).equals("running");
    }

    private boolean healthy(RuntimeModels.DockerContainerStatus container) {
        return normalized(container.health()).equals("healthy");
    }

    private boolean unhealthy(RuntimeModels.DockerContainerStatus container) {
        return normalized(container.health()).equals("unhealthy");
    }

    private boolean starting(RuntimeModels.DockerContainerStatus container) {
        String health = normalized(container.health());
        String state = normalized(container.state());
        return health.equals("starting") || state.equals("created") || state.equals("restarting");
    }

    private boolean stopped(RuntimeModels.DockerContainerStatus container) {
        String state = normalized(container.state());
        return state.equals("exited") || state.equals("created") || state.equals("dead") || state.equals("removing");
    }

    private String technicalStatus(RuntimeModels.DockerContainerStatus container) {
        String state = container.state().isBlank() ? "unknown" : container.state();
        String health = container.health().isBlank() ? "no health check" : container.health();
        String name = container.name().isBlank() ? container.service() : container.name();
        return name + ": " + state + " (" + health + ")";
    }

    private String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }
}
