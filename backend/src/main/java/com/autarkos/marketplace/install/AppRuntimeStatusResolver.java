package com.autarkos.marketplace.install;

import java.time.Instant;
import java.util.List;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.model.ApplicationManifest;

public class AppRuntimeStatusResolver {
    /** Match the declared services, not just a count of running containers. */
    public String projectStatus(List<RuntimeModels.DockerContainerStatus> containers, List<String> required) {
        if (containers.isEmpty()) return "Not started";
        if (containers.stream().allMatch(this::stopped) && containers.stream().noneMatch(this::starting)) return "Stopped";
        if (containers.size() != required.size()) return "Check services";
        var status = normalize(containers, required);
        return switch (status.friendlyStatus()) {
            case AutarkOsStates.AppStatus.STARTING -> "Starting";
            case AutarkOsStates.AppStatus.READY -> containers.stream().allMatch(this::running) ? "Running" : "Check services";
            default -> "Check services";
        };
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
