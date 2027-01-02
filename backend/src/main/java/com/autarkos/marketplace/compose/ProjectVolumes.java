package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.system.SystemCommandRunner;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import static com.autarkos.marketplace.compose.ComposePlan.require;

/** Only the local Docker driver's plain, project-labelled volumes are eligible. */
@Component
class ProjectVolumes {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final SystemCommandRunner commands;
    private final DockerOwnershipService owner;

    ProjectVolumes(SystemCommandRunner commands, DockerOwnershipService owner) {
        this.commands = commands;
        this.owner = owner;
    }

    Map<String, Path> open(String id, Set<String> volumes, String restoreToken) throws IOException {
        return inspect(id, volumes, restoreToken, false);
    }

    private Path volumeRoot() throws IOException {
        var info = commands.run("docker", "info", "--format", "{{.DockerRootDir}}");
        require(info.successful() && info.output().strip().startsWith("/"), "Check local Docker storage.");
        return Path.of(info.output().strip()).resolve("volumes").toRealPath();
    }

    void requireCapacity(Path projects, long projectBytes, long volumeBytes) throws IOException {
        if (volumeBytes > 0) {
            var docker = volumeRoot();
            if (Files.getFileStore(docker).equals(Files.getFileStore(projects))) {
                projectBytes = Math.addExact(projectBytes, volumeBytes);
            } else {
                checkSpace(docker, volumeBytes);
            }
        }
        checkSpace(projects, projectBytes);
    }

    static void checkSpace(Path path, long bytes) throws IOException {
        long free = Files.getFileStore(path).getUsableSpace();
        long required = Math.addExact(bytes, 512L << 20);
        require(free >= required, "Free more space on the app drive and retry. Restoring needs "
                + Math.ceilDiv(required, 1L << 20) + " MiB free including the safety reserve.");
    }

    private Map<String, Path> inspect(String id, Set<String> volumes, String restoreToken, boolean deleting) throws IOException {
        var result = new LinkedHashMap<String, Path>();
        if (volumes.isEmpty()) return result;
        Path root = volumeRoot();
        String project = owner.composeProject(id);
        for (String volume : volumes) {
            String name = project + "_" + volume;
            if (restoreToken != null && !deleting) {
                var create = commands.run("docker", "volume", "create", "--driver", "local",
                        "--label", "com.docker.compose.project=" + project, "--label", "com.docker.compose.volume=" + volume,
                        "--label", "autark-os.restore=" + restoreToken, name);
                require(create.successful(), "Could not create storage for the restored app.");
            }
            var inspect = commands.run("docker", "volume", "inspect", "--format", "{{json .}}", name);
            require(inspect.successful(), "Missing named volume “" + volume + "”. Check Docker storage.");
            var item = JSON.readTree(inspect.output());
            var labels = item.path("Labels");
            Path path = root.resolve(name).resolve("_data");
            require(name.equals(item.path("Name").asText()) && "local".equals(item.path("Driver").asText())
                    && (item.path("Options").isNull() || item.path("Options").isObject() && item.path("Options").isEmpty())
                    && path.toString().equals(item.path("Mountpoint").asText())
                    && project.equals(labels.path("com.docker.compose.project").asText())
                    && volume.equals(labels.path("com.docker.compose.volume").asText())
                    && (restoreToken == null || restoreToken.equals(labels.path("autark-os.restore").asText()))
                    && Files.isDirectory(path) && path.toRealPath().equals(path),
                    "Cannot confirm ownership of local volume “" + volume + "”.");
            var consumers = commands.run("docker", "ps", deleting ? "-aq" : "-q", "--filter", "volume=" + name);
            require(consumers.successful() && consumers.output().isBlank(), "A saved folder may still be in use.");
            if (restoreToken != null && !deleting) {
                try (var files = Files.list(path)) {
                    require(files.findAny().isEmpty(), "Restore requires empty new volumes.");
                }
            }
            result.put(volume, path);
        }
        return result;
    }

    void delete(String id, Set<String> volumes) throws IOException {
        if (volumes.isEmpty()) return;
        String prefix = owner.composeProject(id) + "_";
        var listed = commands.run("docker", "volume", "ls", "-q", "--filter", "name=" + prefix);
        require(listed.successful(), "Could not check saved folders. Check Docker and try again.");
        var names = listed.outputLines();
        var existing = new LinkedHashSet<String>();
        for (String volume : volumes) {
            if (names.contains(prefix + volume)) existing.add(volume);
        }
        // Validate the entire set, including stopped consumers, before removing any volume.
        inspect(id, existing, null, true);
        for (String volume : existing) {
            require(commands.run("docker", "volume", "rm", prefix + volume).successful(),
                    "Could not delete all saved folders. Check Docker and retry deletion.");
        }
    }

    void discardNew(String id, Set<String> volumes, String token) throws IOException {
        if (volumes.isEmpty()) return;
        var listed = commands.run("docker", "volume", "ls", "-q", "--filter", "label=autark-os.restore=" + token);
        require(listed.successful(), "Check Docker and retry this restore.");
        String prefix = owner.composeProject(id) + "_";
        var owned = new LinkedHashSet<>(volumes);
        owned.removeIf(volume -> !listed.outputLines().contains(prefix + volume));
        var folders = inspect(id, owned, token, true);
        for (Path folder : folders.values()) com.autarkos.fileops.AtomicAppRestore.checkMounts(folder);
        for (String volume : owned) {
            require(commands.run("docker", "volume", "rm", prefix + volume).successful(),
                    "Could not release temporary storage. Check Docker and retry this restore.");
        }
    }
}
