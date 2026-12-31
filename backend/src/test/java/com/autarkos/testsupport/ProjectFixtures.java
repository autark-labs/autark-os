package com.autarkos.testsupport;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.apps.ApplicationView;
import com.autarkos.marketplace.compose.ComposeProjects.View;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.models.AccessModels.AppAccessRoute;

public final class ProjectFixtures {
    private ProjectFixtures() {}

    public static View project(String id, String name, String status, String address, int port,
            List<String> services, String template, List<String> images, Set<String> volumes,
            boolean privateAccess, String privateUrl, String issue, List<String> internal, boolean owner, List<String> logs) {
        String zone = port == 0 ? "none" : privateAccess ? "private" : "127.0.0.1".equals(address) ? "server" : "lan";
        String local = port > 0 && !privateAccess && "Running".equals(status) ? "http://" + address + ":" + port : null;
        return new View(id, name, status, address, port, services, template, images, volumes,
                privateAccess, privateUrl, issue, internal, owner, logs, zone, new AppAccessRoute(
                privateAccess ? privateUrl : local, local, privateUrl, local, "http", port,
                privateAccess ? port : null, privateUrl == null ? "not_enabled" : "verified"));
    }

    public static ApplicationView managedProject(View project) {
        var status = switch (java.util.Objects.toString(project.status(), "")) {
            case "Running" -> ApplicationRuntimeState.READY;
            case "Stopped", "Not started" -> ApplicationRuntimeState.STOPPED;
            default -> ApplicationRuntimeState.DEGRADED;
        };
        return ApplicationViewTestRecords.managed(new AppRuntimeView(project.id(), project.name(), "Apps", "", "", "",
                status, "", "", project.accessRoute() == null ? null : project.accessRoute().primaryOpenUrl(), project.accessRoute(), null, null, Instant.EPOCH,
                "", "", null, null, null, null, null, List.of(), null, List.of(), project));
    }
}
