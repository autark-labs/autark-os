package com.autarkos.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.install.DockerOwnershipService;
import org.springframework.stereotype.Component;

/** Read only the named volumes declared by projects in the current My Apps inventory. */
@Component
record DockerStorage(ApplicationStateService state, DockerOwnershipService owner,
                     SystemCommandRunner commands, RuntimeFileOperations files) {
    record Usage(ComposeProjects.View project, long bytes) {}
    record Snapshot(Path root, boolean stale, List<Usage> apps) {}

    Snapshot snapshot() {
        var inventory = state.snapshot();
        var root = volumeRoot();
        var projects = inventory.projects();
        var inspected = new HashSet<String>();
        if (root != null && !inventory.stale()) {
            // Inspect in one call. A missing volume need not hide the others.
            var args = new ArrayList<>(List.of("docker", "volume", "inspect", "--format",
                    "{{.Name}}|{{.Mountpoint}}|{{.Driver}}|{{if .Options}}custom{{end}}|"
                    + "{{index .Labels \"com.docker.compose.project\"}}|{{index .Labels \"com.docker.compose.volume\"}}"));
            int options = args.size();
            for (var project : projects) {
                String prefix = owner.composeProject(project.id()) + "_";
                for (String volume : project.volumes()) args.add(prefix + volume);
            }
            if (args.size() > options) inspected.addAll(commands.run(args).outputLines());
        }
        return new Snapshot(root, inventory.stale(), projects.stream()
                .map(project -> new Usage(project, measure(project, root, inspected))).toList());
    }

    private Path volumeRoot() {
        var result = commands.run("docker", "info", "--format", "{{.DockerRootDir}}");
        if (!result.successful() || !result.output().strip().startsWith("/")) return null;
        try {
            Path root = Path.of(result.output().strip()).resolve("volumes").toRealPath();
            return Files.isDirectory(root) ? root : null;
        } catch (IOException | IllegalArgumentException unavailable) {
            return null;
        }
    }

    private long measure(ComposeProjects.View project, Path root, Set<String> inspected) {
        if (project.volumes().isEmpty()) return 0;
        if (root == null) return -1;
        String prefix = owner.composeProject(project.id());
        long total = 0;
        for (String volume : project.volumes()) {
            String name = prefix + "_" + volume;
            Path path = root.resolve(name).resolve("_data");
            if (!inspected.contains(String.join("|", name, path.toString(), "local", "", prefix, volume))) return -1;
            try {
                if (!path.toRealPath().equals(path)) return -1;
            } catch (IOException unavailable) {
                return -1;
            }
            long bytes = files.measuredDirectorySize(path);
            if (bytes < 0) return -1;
            total += bytes;
        }
        return total;
    }
}
