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
import org.springframework.stereotype.Service;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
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

    record Registration(String id, String instance, ComposePlan plan, String checksum, String template) {}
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
        var saved = new Registration(id, owner.currentIdentity().instanceId(), plan, checksum(dir), template);
        Files.write(dir.resolve("project.json"), JSON.writeValueAsBytes(saved), CREATE_NEW);
    }

    private String checksum(Path dir) throws IOException {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            for (String name : List.of("compose.yaml", ".env")) {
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

    boolean apply(String id, String action) throws IOException {
        var saved = read(id);
        Path dir = root.resolve(id);
        require(saved.checksum().equals(checksum(dir)), "Project files changed. Restore the original files before retrying.");
        String project = owner.composeProject(id);
        Path compose = dir.resolve("compose.yaml");
        var running = containers(id, inventory.requireFresh());
        if ("install".equals(action)) require(running.isEmpty(), "This Docker project already exists.");
        return switch (action) {
            case "stop" -> docker.stop(compose, project).successful();
            case "restart" -> docker.restart(compose, project).successful();
            case "remove" -> docker.down(compose, project).successful();
            case "install", "start" -> commands.run("docker", "compose", "-p", project, "-f", compose.toString(), "config", "--quiet").successful()
                    && docker.pull(compose, project).successful() && docker.up(compose, project).successful();
            default -> throw new ComposePlan.Invalid("Unsupported action.");
        };
    }
}
