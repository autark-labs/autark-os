package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;

import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.HostInventoryException;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.install.DockerComposeExecutor;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.SystemCommandRunner;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static com.autarkos.marketplace.compose.ComposePlan.require;

@Service
public class ComposeProjects {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path root;
    private final DockerOwnershipService owner;
    private final DockerInventoryService inventory;
    private final DockerComposeExecutor docker;
    private final SystemCommandRunner commands;

    record Registration(String id, String instance, ComposePlan plan, String checksum, String template, String revision) {
        public String revision() {
            return revision == null ? checksum : revision;
        }
    }
    public record View(String id, String name, String status, String address, int port, List<String> services, String template, List<String> images, Set<String> volumes) {}

    public ComposeProjects(RuntimeLayout layout, DockerOwnershipService owner, DockerInventoryService inventory,
                           DockerComposeExecutor docker, SystemCommandRunner commands) {
        this.root = layout.runtimeRoot().resolve("projects");
        this.owner = owner;
        this.inventory = inventory;
        this.docker = docker;
        this.commands = commands;
    }

    void create(String id, ComposePlan plan, String template) throws IOException {
        Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        require(root.toRealPath().equals(root), "Check the project storage directory.");
        Path dir = Files.createDirectory(root.resolve(id), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var labels = owner.labels(id, id, owner.composeProject(id));
        String yaml = plan.runtimeYaml(labels);
        var env = new StringBuilder();
        for (String name : plan.secrets()) {
            byte[] value = new byte[32];
            RANDOM.nextBytes(value);
            env.append("AUTARK_GENERATED_").append(name).append('=').append(HexFormat.of().formatHex(value)).append('\n');
        }
        var file = Files.createFile(dir.resolve(".env"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(file, env);
        Files.writeString(dir.resolve("compose.yaml"), yaml, CREATE_NEW);
        var saved = new Registration(id, owner.currentIdentity().instanceId(), plan, checksum(dir), template, UUID.randomUUID().toString());
        Files.write(dir.resolve("project.json"), JSON.writeValueAsBytes(saved), CREATE_NEW);
    }

    private String checksum(Path dir) throws IOException {
        return checksum(dir, "compose.yaml");
    }

    private String checksum(Path dir, String source) throws IOException {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            for (String name : List.of(source, ".env")) {
                Path file = dir.resolve(name);
                require(Files.isRegularFile(file, NOFOLLOW_LINKS), "Project files are missing.");
                hash.update(Files.readAllBytes(file));
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private Registration read(String id) throws IOException {
        require(id.matches("project-[a-f0-9]{32}"), "Invalid project ID.");
        Path file = root.resolve(id).resolve("project.json");
        require(file.toRealPath().equals(file), "Check the project files.");
        var saved = JSON.readValue(file.toFile(), Registration.class);
        require(id.equals(saved.id()) && owner.currentIdentity().instanceId().equals(saved.instance()),
                "This project belongs to a different installation.");
        return saved;
    }

    private List<DockerInventorySnapshot.Container> containers(String id, DockerInventorySnapshot snapshot) {
        String project = owner.composeProject(id);
        snapshot.requireMutationOwnership(id);
        var owned = snapshot.ownedContainerEvidenceFor(id, project);
        for (var container : snapshot.containers()) {
            boolean match = project.equals(container.observed().labels().get("com.docker.compose.project"));
            require(match == owned.contains(container) && (!match || id.equals(container.classification().appInstanceId())),
                    "Docker ownership changed. No project action was taken.");
        }
        return owned;
    }

    public List<View> views(DockerInventorySnapshot snapshot) {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return List.of();
        List<View> result = new ArrayList<>();
        try (var directories = Files.list(root)) {
            for (Path dir : directories.sorted().toList()) {
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(dir.resolve("project.json"), NOFOLLOW_LINKS)) continue;
                try {
                    var saved = read(dir.getFileName().toString());
                    var plan = saved.plan();
                    var services = containers(saved.id(), snapshot).stream().map(DockerInventorySnapshot.Container::runtimeStatus).toList();
                    String status = services.isEmpty() ? "Not started"
                            : services.stream().allMatch(s -> s.state().equals("exited")) ? "Stopped"
                            : services.stream().anyMatch(s -> "starting".equals(s.health())) ? "Starting"
                            : services.size() == plan.images().size() && services.stream().allMatch(s -> s.state().equals("running")
                                && !"unhealthy".equals(s.health()) && !"starting".equals(s.health())) ? "Running" : "Check services";
                    result.add(new View(saved.id(), plan.name(), status, plan.address(), plan.port(),
                            services.stream().map(s -> s.service() + " · " + s.state()).toList(), saved.template(), plan.images(), plan.volumes()));
                } catch (IOException | IllegalArgumentException | HostInventoryException invalid) {
                    // Never adopt a foreign or incomplete registration.
                }
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read project storage.");
        }
        return result;
    }

    // Only sample while My Apps is open. A stats failure must never block inventory refresh.
    Map<String, ProjectUsage> usage(List<View> projects) {
        var snapshot = inventory.requireFresh();
        var running = new LinkedHashMap<String, List<String>>();
        for (View project : projects) {
            try {
                var names = containers(project.id(), snapshot).stream()
                        .map(DockerInventorySnapshot.Container::runtimeStatus)
                        .filter(service -> "running".equals(service.state()))
                        .map(service -> service.name()).toList();
                if (!names.isEmpty()) running.put(project.id(), names);
            } catch (HostInventoryException | ComposePlan.Invalid conflict) {
                // Ownership may have changed since the app list was read.
            }
        }
        if (running.isEmpty()) return Map.of();
        var names = running.values().stream().flatMap(List::stream).toList();
        return ProjectUsage.aggregate(running, docker.stats(names), Runtime.getRuntime().availableProcessors());
    }

    // A process exit between the two atomic renames leaves the last committed
    // document beside the replacement. Only recover a file matching the registration.
    @PostConstruct
    void recoverInterruptedEdits() {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return;
        try (var dirs = Files.list(root)) {
            for (Path dir : dirs.toList()) {
                Path previous = dir.resolve("previous.yaml");
                if (!Files.isRegularFile(previous, NOFOLLOW_LINKS)) continue;
                try {
                    var saved = read(dir.getFileName().toString());
                    if (saved.checksum().equals(checksum(dir))) Files.delete(previous);
                    else if (saved.checksum().equals(checksum(dir, "previous.yaml"))) {
                        Files.move(previous, dir.resolve("compose.yaml"), ATOMIC_MOVE);
                    }
                } catch (IOException | IllegalArgumentException invalid) {
                    // Leave unverifiable files untouched. current() will block further changes.
                }
            }
        } catch (IOException unavailable) {
            // Inventory reports unavailable storage separately.
        }
    }

    Registration current(String id, String revision) throws IOException {
        var saved = read(id);
        require(saved.checksum().equals(checksum(root.resolve(id))), "Project files changed. Restore the original files before retrying.");
        require(revision == null || saved.revision().equals(revision), "Settings changed. Reopen the app and review your changes again.");
        return saved;
    }

    private boolean prepare(Path compose, String project) {
        return commands.run("docker", "compose", "-p", project, "-f", compose.toString(), "config", "--quiet").successful()
                && docker.pull(compose, project).successful();
    }

    boolean redeploy(String id, String revision, ComposePlan plan) throws IOException {
        var saved = current(id, revision);
        ProjectEdit.changes(saved.plan(), plan);
        String project = owner.composeProject(id);
        containers(id, inventory.requireFresh());
        Path dir = root.resolve(id);
        Path compose = dir.resolve("compose.yaml");
        Path staged = Files.createTempFile(dir, "proposed-", ".yaml");
        Path backup = dir.resolve("previous.yaml");
        Path registration = Files.createTempFile(dir, "proposed-", ".json");
        try {
            Files.writeString(staged, plan.runtimeYaml(owner.labels(id, id, project)));
            if (!prepare(staged, project)) return false;
            current(id, revision);
            var original = containers(id, inventory.requireFresh());
            // Keep the canonical file path and Compose project name. Never tear down the volumes.
            Files.createLink(backup, compose);
            boolean committed = false;
            try {
                Files.move(staged, compose, ATOMIC_MOVE);
                var next = new Registration(id, saved.instance(), plan, checksum(dir), saved.template(), UUID.randomUUID().toString());
                Files.write(registration, JSON.writeValueAsBytes(next));
                if (docker.up(compose, project).successful()) {
                    Files.move(registration, dir.resolve("project.json"), ATOMIC_MOVE);
                    committed = true;
                    return true;
                }
            } finally {
                if (!committed) {
                    Files.move(backup, compose, ATOMIC_MOVE);
                    restoreServices(id, original, compose, project);
                }
                Files.deleteIfExists(backup);
            }
            throw new ComposePlan.Invalid("Redeploy failed. The previous configuration was restored. Check My Apps.");
        } finally {
            Files.deleteIfExists(staged);
            Files.deleteIfExists(registration);
        }
    }

    private void restoreServices(String id, List<DockerInventorySnapshot.Container> original, Path compose, String project) {
        containers(id, inventory.requireFresh());
        boolean stopped = original.stream().allMatch(container -> "exited".equals(container.runtimeStatus().state()));
        boolean restored = docker.up(compose, project).successful();
        if (stopped) restored &= docker.stop(compose, project).successful();
        require(restored, "Previous settings restored, but services need attention. Check My Apps.");
    }

    boolean apply(String id, String action) throws IOException {
        current(id, null);
        Path dir = root.resolve(id);
        String project = owner.composeProject(id);
        Path compose = dir.resolve("compose.yaml");
        var running = containers(id, inventory.requireFresh());
        if ("install".equals(action)) require(running.isEmpty(), "This Docker project already exists.");
        return switch (action) {
            case "stop" -> docker.stop(compose, project).successful();
            case "restart" -> docker.restart(compose, project).successful();
            case "remove" -> docker.down(compose, project).successful();
            case "install", "start" -> prepare(compose, project) && docker.up(compose, project).successful();
            default -> throw new ComposePlan.Invalid("Unsupported action.");
        };
    }
}
