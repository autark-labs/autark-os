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
import com.autarkos.network.HostAddress;
import com.autarkos.network.tailscale.TailscaleService;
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
    private static final String PENDING_LINK = "Reconnect Tailscale and retry link removal. The app port stays reserved.";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path root;
    final ProjectAccess access;
    private final DockerOwnershipService owner;
    private final DockerInventoryService inventory;
    private final DockerComposeExecutor docker;
    private final SystemCommandRunner commands;
    private final ProjectVolumes volumes;

    record Registration(String id, String instance, ComposePlan plan, String checksum, String template, String revision) {
        public String revision() {
            return revision == null ? checksum : revision;
        }
    }
    public record View(String id, String name, String status, String address, int port, List<String> services, String template,
                       List<String> images, Set<String> volumes, boolean privateAccess, String privateUrl,
                       String accessIssue, List<String> internalPorts, boolean ownerManaged, List<String> logServices) {}

    public ComposeProjects(RuntimeLayout layout, DockerOwnershipService owner, DockerInventoryService inventory,
                           DockerComposeExecutor docker, SystemCommandRunner commands, TailscaleService tailscale, ProjectVolumes volumes) {
        this.access = new ProjectAccess(tailscale);
        this.root = layout.runtimeRoot().resolve("projects");
        this.owner = owner;
        this.inventory = inventory;
        this.docker = docker;
        this.commands = commands;
        this.volumes = volumes;
    }

    void create(String id, ComposePlan plan, String template) throws IOException {
        var env = new StringBuilder();
        for (String name : plan.secrets()) {
            byte[] value = new byte[32];
            RANDOM.nextBytes(value);
            env.append("AUTARK_GENERATED_").append(name).append('=').append(HexFormat.of().formatHex(value)).append('\n');
        }
        register(id, plan, template, env.toString());
    }

    Registration stopped(String id) throws IOException {
        var saved = current(id, null);
        require(containers(id, inventory.requireFresh()).stream().allMatch(c -> "exited".equals(c.runtimeStatus().state())),
                "Could not confirm that all services stopped. Check My Apps.");
        return saved;
    }

    // A short local pause keeps the app's private route and avoids a registry pull.
    final class Pause implements AutoCloseable {
        private final String id;
        private final Path compose;
        private final List<String> running;
        private boolean resumed;
        private boolean redeploy;

        Pause(String id) throws IOException {
            this.id = id;
            compose = root.resolve(id).resolve("compose.yaml");
            current(id, null);
            var services = containers(id, inventory.requireFresh()).stream()
                    .map(DockerInventorySnapshot.Container::runtimeStatus).toList();
            require(services.stream().allMatch(s -> Set.of("exited", "running").contains(s.state())),
                    "Wait for the app to finish changing state and retry.");
            running = services.stream().filter(s -> "running".equals(s.state())).map(s -> s.service()).toList();
            require(running.stream().allMatch(s -> s.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,62}")),
                    "Could not identify the running services.");
        }

        boolean wasRunning() {
            return !running.isEmpty();
        }

        Registration stop() throws IOException {
            if (!running.isEmpty()) {
                require(docker.stop(compose, owner.composeProject(id)).successful(), "Could not stop the app for copying.");
            }
            return stopped(id);
        }

        void resumeRestored() {
            redeploy = true;
            resume();
        }

        void resume() {
            if (running.isEmpty() || resumed) return;
            containers(id, inventory.requireFresh());
            var command = new ArrayList<>(List.of("docker", "compose", "-p", owner.composeProject(id), "-f", compose.toString()));
            if (redeploy) command.addAll(List.of("up", "-d", "--no-deps"));
            else command.add("start");
            command.addAll(running);
            var result = commands.run(command, SystemCommandRunner.COMPOSE_TIMEOUT, "Restart timed out.", "Restart interrupted.");
            require(result.successful() && containers(id, inventory.requireFresh()).stream()
                    .map(DockerInventorySnapshot.Container::runtimeStatus)
                    .filter(s -> "running".equals(s.state())).map(s -> s.service()).toList().containsAll(running),
                    "The app did not restart. Check its services in My Apps.");
            resumed = true;
        }

        void leaveForReview() {
            resumed = true;
        }

        @Override public void close() {
            resume();
        }
    }

    void register(String id, ComposePlan plan, String template, String env) throws IOException {
        access.check(plan, false);
        Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        require(root.toRealPath().equals(root), "Check the project storage directory.");
        writeRegistration(root.resolve(id), id, plan, template, env);
    }

    void writeRegistration(Path dir, String id, ComposePlan plan, String template, String env) throws IOException {
        Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var labels = owner.labels(id, id, owner.composeProject(id));
        String yaml = plan.runtimeYaml(labels);
        var file = Files.createFile(dir.resolve(".env"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(file, env);
        Files.writeString(dir.resolve("compose.yaml"), yaml, CREATE_NEW);
        var saved = new Registration(id, owner.currentIdentity().instanceId(), plan, checksum(dir), template, UUID.randomUUID().toString());
        Path registration = dir.resolve("pending.json");
        Files.write(registration, JSON.writeValueAsBytes(saved), CREATE_NEW);
        Files.move(registration, dir.resolve("project.json"), ATOMIC_MOVE);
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

    Registration read(String id) throws IOException {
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

    Set<String> registeredIds() throws IOException {
        if (Files.notExists(root)) return Set.of();
        try (var dirs = Files.list(root)) {
            return dirs.filter(dir -> Files.exists(dir.resolve("project.json"), NOFOLLOW_LINKS))
                    .map(dir -> dir.getFileName().toString()).collect(java.util.stream.Collectors.toSet());
        }
    }

    public List<View> views(DockerInventorySnapshot snapshot) {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return List.of();
        List<View> result = new ArrayList<>();
        ProjectAccess.Routes routes = null;
        String lan = HostAddress.lanAddress();
        try (var directories = Files.list(root)) {
            for (Path dir : directories.sorted().toList()) {
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(dir.resolve("project.json"), NOFOLLOW_LINKS)) continue;
                try {
                    var saved = read(dir.getFileName().toString());
                    var plan = saved.plan();
                    var owned = containers(saved.id(), snapshot);
                    var services = owned.stream().map(DockerInventorySnapshot.Container::runtimeStatus).toList();
                    String status = services.isEmpty() ? "Not started"
                            : services.stream().allMatch(s -> s.state().equals("exited")) ? "Stopped"
                            : services.stream().anyMatch(s -> "starting".equals(s.health())) ? "Starting"
                            : services.size() == plan.images().size() && services.stream().allMatch(s -> s.state().equals("running")
                                && !"unhealthy".equals(s.health()) && !"starting".equals(s.health())) ? "Running" : "Check services";
                    String url = null;
                    String issue = "Stopped".equals(status) && ownsLink(dir, plan) ? PENDING_LINK : null;
                    if ("Running".equals(status) && plan.port() > 0) {
                        if (!published(owned, plan)) {
                            issue = "Docker isn’t publishing the reviewed port. Check the settings and redeploy.";
                        } else if (plan.privateUrl() != null) {
                            if (routes == null) routes = access.routes();
                            if (ownsLink(dir, plan) && access.verified(routes, plan)) url = plan.privateUrl();
                            else issue = "Check Tailscale in Access, then restart this app to restore its private link.";
                        } else if (!"127.0.0.1".equals(plan.address()) && !lan.equals(plan.address())) {
                            issue = "The server’s home network address changed. Review access and redeploy.";
                        }
                    }
                    var internal = plan.port() == 0 ? services.stream().flatMap(service ->
                            Arrays.stream(Objects.toString(service.ports(), "").split(","))
                                    .map(String::trim).filter(port -> port.matches("[0-9]{1,5}/(tcp|udp)"))
                                    .map(port -> service.service() + ":" + port)).distinct().toList() : List.<String>of();
                    result.add(new View(saved.id(), plan.name(), status, plan.address(), plan.port(),
                            services.stream().map(s -> s.service() + " · " + s.state()).toList(), saved.template(), plan.images(), plan.volumes(),
                            plan.privateUrl() != null, url, issue, internal, plan.ownerManaged(),
                            services.stream().map(s -> s.service()).distinct().sorted().toList()));
                } catch (IOException | IllegalArgumentException | HostInventoryException invalid) {
                    // Never adopt a foreign or incomplete registration.
                }
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read project storage.");
        }
        return result;
    }

    private boolean published(List<DockerInventorySnapshot.Container> owned, ComposePlan plan) {
        String expected = plan.dockerBinding();
        return owned.stream().map(DockerInventorySnapshot.Container::runtimeStatus)
                .filter(service -> plan.web().equals(service.service()) && "running".equals(service.state()))
                .flatMap(service -> Arrays.stream(Objects.toString(service.ports(), "").split(",")))
                .anyMatch(binding -> expected.equals(binding.trim()));
    }

    // Record a link only after Serve confirms it. A matching pre-existing proxy is not ours to remove.
    private boolean ownsLink(Path dir, ComposePlan plan) throws IOException {
        Path marker = dir.resolve("private-link");
        return plan.privateUrl() != null && Files.isRegularFile(marker, NOFOLLOW_LINKS)
                && plan.privateUrl().equals(Files.readString(marker));
    }

    private void connect(Path dir, String id, ComposePlan plan) throws IOException {
        if (plan.privateUrl() == null) return;
        require(published(containers(id, inventory.requireFresh()), plan),
                "The app hasn’t published its web port. Check its services and restart it to create the private link.");
        boolean owned = ownsLink(dir, plan);
        access.check(plan, owned);
        access.enable(plan);
        if (!owned) Files.writeString(dir.resolve("private-link"), plan.privateUrl(), CREATE_NEW);
    }

    private void disconnect(Path dir, ComposePlan plan) throws IOException {
        if (plan.privateUrl() == null) return;
        if (!ownsLink(dir, plan)) {
            // A failed verification can leave a live proxy. Never reuse that port as server-only.
            access.requireUnmapped(plan);
            return;
        }
        access.disconnect(plan);
        Files.delete(dir.resolve("private-link"));
    }

    ImagePlatform platform(String image) {
        return ImagePlatform.check(commands, image);
    }

    List<String> logs(String id, String service) {
        try {
            var saved = current(id, null);
            var declared = ComposePlan.mapping(ComposePlan.parse(saved.plan().yaml()).get("services"));
            require(declared.containsKey(service), "Choose a service from this project.");
            var matches = containers(id, inventory.requireFresh()).stream()
                    .filter(c -> service.equals(c.runtimeStatus().service())).toList();
            require(matches.size() == 1, "This service changed or has no container. Refresh My Apps and try again.");
            return ProjectLogs.read(commands, owner, id, service, matches.getFirst().observed().name());
        } catch (ComposePlan.Invalid invalid) {
            throw invalid;
        } catch (IOException | RuntimeException failure) {
            throw new ComposePlan.Invalid("Could not verify this service. Check Docker and refresh My Apps.");
        }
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

    private void validate(Path compose, String project) {
        require(commands.run("docker", "compose", "-p", project, "-f", compose.toString(), "config", "--quiet").successful(),
                "Docker could not validate the Compose file. Check the service settings and generated keys before retrying.");
    }

    private void prepare(Path compose, String project) {
        validate(compose, project);
        var pull = docker.pull(compose, project);
        if (!pull.successful()) throw new ComposePlan.Invalid(failureHint(pull.output(),
                "Could not download the image. Check the image name, tag and server connection, then retry."));
    }

    // Classify failures without putting Docker output or environment values in Activity.
    static String failureHint(List<String> output, String fallback) {
        String text = String.join(" ", output).toLowerCase(Locale.ROOT);
        if (text.contains("no space left")) return "The server ran out of storage. Free space and try again.";
        if (text.contains("port is already allocated") || text.contains("address already in use"))
            return "The server port is in use. Choose a different port and review the change.";
        if (text.contains("no matching manifest") || text.contains("exec format error"))
            return "This image may not support your server’s processor. Choose a compatible image or tag.";
        if (text.contains("pull access denied") || text.contains("unauthorized"))
            return "The registry denied access. Check the image name and the server’s registry permissions.";
        if (text.contains("manifest unknown")) return "The registry could not find this image version. Check the tag or digest.";
        return fallback;
    }

    void redeploy(String id, String revision, ComposePlan plan) throws IOException {
        redeploy(id, revision, plan, null);
    }

    // Ordinary edits redeploy. Access reviews pin the app's state and never pull a new image.
    void redeploy(String id, String revision, ComposePlan plan, Boolean keepStopped) throws IOException {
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
            if (keepStopped == null) prepare(staged, project);
            else validate(staged, project);
            current(id, revision);
            var original = containers(id, inventory.requireFresh());
            boolean start = !Boolean.TRUE.equals(keepStopped);
            if (keepStopped != null) {
                boolean stopped = original.stream().allMatch(c -> "exited".equals(c.runtimeStatus().state()));
                boolean running = original.size() == plan.images().size()
                        && original.stream().allMatch(c -> "running".equals(c.runtimeStatus().state()));
                require(keepStopped ? stopped : running, "App status changed. Refresh Access and review the change again.");
            }
            boolean recreate = keepStopped == null || (start && !published(original, plan));
            boolean changingLink = !Objects.equals(saved.plan().privateUrl(), plan.privateUrl());
            access.check(plan, !changingLink && ownsLink(dir, saved.plan()));
            if (changingLink) disconnect(dir, saved.plan());
            // Keep the canonical file path and Compose project name. Never tear down the volumes.
            Files.createLink(backup, compose);
            boolean committed = false;
            try {
                Files.move(staged, compose, ATOMIC_MOVE);
                var next = new Registration(id, saved.instance(), plan, checksum(dir), saved.template(), UUID.randomUUID().toString());
                Files.write(registration, JSON.writeValueAsBytes(next));
                if (recreate) {
                    var result = docker.up(compose, project);
                    if (!result.successful()) {
                        throw new ComposePlan.Invalid("Redeploy failed. The previous configuration was restored. "
                                + failureHint(result.output(), "Check service logs in My Apps before trying again."));
                    }
                }
                Files.move(registration, dir.resolve("project.json"), ATOMIC_MOVE);
                committed = true;
                if (start) connect(dir, id, plan);
            } finally {
                if (!committed) {
                    Files.move(backup, compose, ATOMIC_MOVE);
                    if (recreate) restoreServices(id, original, compose, project);
                    if (original.stream().anyMatch(c -> "running".equals(c.runtimeStatus().state()))) connect(dir, id, saved.plan());
                }
                Files.deleteIfExists(backup);
            }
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

    void delete(String id, String revision) throws IOException {
        var saved = current(id, revision);
        Path dir = root.resolve(id);
        // An unsuccessful image pull or an earlier removal may have left no containers.
        if (containers(id, inventory.requireFresh()).isEmpty()) disconnect(dir, saved.plan());
        else apply(id, "remove");
        require(containers(id, inventory.requireFresh()).isEmpty(), "Containers remain. Refresh My Apps and retry deletion.");
        current(id, revision);
        var files = List.of("compose.yaml", ".env", "project.json");
        try (var contents = Files.list(dir)) {
            require(contents.allMatch(path -> files.contains(path.getFileName().toString()) && Files.isRegularFile(path, NOFOLLOW_LINKS)),
                    "Unexpected files in the project folder. Check the folder before deleting this app.");
        }
        volumes.delete(id, saved.plan().volumes());
        // Never recursively delete arbitrary paths. Keep registration until Docker cleanup succeeds.
        for (String file : files) {
            Files.deleteIfExists(dir.resolve(file));
        }
        Files.delete(dir);
    }

    String apply(String id, String action) throws IOException {
        var plan = current(id, null).plan();
        Path dir = root.resolve(id);
        String project = owner.composeProject(id);
        Path compose = dir.resolve("compose.yaml");
        var running = containers(id, inventory.requireFresh());
        if ("install".equals(action)) require(running.isEmpty(), "This Docker project already exists.");
        if ("remove".equals(action)) disconnect(dir, plan);
        else if ("install".equals(action) || "start".equals(action)) access.check(plan, ownsLink(dir, plan));
        var result = switch (action) {
            case "stop" -> docker.stop(compose, project);
            case "restart" -> docker.restart(compose, project);
            case "remove" -> docker.down(compose, project);
            case "install", "start" -> {
                prepare(compose, project);
                yield docker.up(compose, project);
            }
            default -> throw new ComposePlan.Invalid("Unsupported action.");
        };
        if (!result.successful()) throw new ComposePlan.Invalid(failureHint(result.output(),
                "Docker could not " + action + " this app. Check the services and logs in My Apps."));
        if ("stop".equals(action)) {
            // The local stop must also work when the private network is unavailable.
            try {
                disconnect(dir, plan);
            } catch (IOException | RuntimeException unavailable) {
                return "App stopped. " + PENDING_LINK;
            }
            return "App stopped.";
        }
        if (!"remove".equals(action)) connect(dir, id, plan);
        return "Compose finished. Check service status in My Apps.";
    }
}
