package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.*;

import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.HostInventoryException;
import com.autarkos.jobs.AutarkOsJobStep.BackupPause;
import com.autarkos.jobs.AutarkOsJobStep.PausedService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.install.DockerComposeExecutor;
import com.autarkos.marketplace.install.AppRuntimeStatusResolver;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.network.HostAddress;
import com.autarkos.network.tailscale.TailscaleService;
import com.autarkos.system.SystemCommandRunner;
import com.autarkos.marketplace.install.models.AccessModels.AppAccessRoute;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static com.autarkos.marketplace.compose.ComposePlan.require;

@Service
public class ComposeProjects {
    private static final String PENDING_LINK = "Reconnect Tailscale and retry link removal. The app port stays reserved.";
    private final ProjectRegistry registry;
    private final AppRuntimeStatusResolver runtimeStatus = new AppRuntimeStatusResolver();
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path root;
    final ProjectAccess access;
    private final DockerOwnershipService owner;
    private final DockerInventoryService inventory;
    private final DockerComposeExecutor docker;
    private final SystemCommandRunner commands;
    private final ProjectVolumes volumes;

    record Registration(String id, String instance, ComposePlan plan, String checksum, String template, String revision) {
    }
    public record View(String id, String name, String status, String address, int port, List<String> services, String template,
                       List<String> images, Set<String> volumes, boolean privateAccess, String privateUrl,
                       String accessIssue, List<String> internalPorts, boolean ownerManaged, List<String> logServices,
                       String audience, AppAccessRoute accessRoute) {
        public View withHealth(String state, String message) {
            var unavailable = new AppAccessRoute(null, null, null, accessRoute.backendTargetUrl(),
                    accessRoute.backendProtocol(), accessRoute.localPort(), accessRoute.privatePort(),
                    privateAccess ? "unavailable" : "not_enabled", accessRoute.dashboardScope());
            return new View(id, name, state, address, port, services, template, images, volumes, privateAccess,
                    null, message, internalPorts, ownerManaged, logServices, audience, unavailable);
        }
    }

    public ComposeProjects(RuntimeLayout layout, DockerOwnershipService owner, DockerInventoryService inventory,
                           DockerComposeExecutor docker, SystemCommandRunner commands, TailscaleService tailscale, ProjectVolumes volumes, ProjectRegistry registry) {
        this.registry = registry;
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
        requireStopped(id);
        return saved;
    }

    private void requireStopped(String id) {
        require(containers(id, inventory.requireFresh()).stream().allMatch(c -> "exited".equals(c.runtimeStatus().state())),
                "Could not confirm that all services stopped. Check My Apps.");
    }

    void resumeInterruptedBackup(BackupPause pause) throws IOException {
        require(pause.revision() != null && !pause.revision().isBlank(), "Missing backup revision.");
        var saved = current(pause.appId(), pause.revision());
        var live = containers(saved.id(), inventory.requireFresh()).stream()
                .map(DockerInventorySnapshot.Container::runtimeStatus).toList();
        var names = new ArrayList<String>();
        for (var expected : pause.running()) {
            var matches = live.stream().filter(s -> expected.service().equals(s.service())).toList();
            require(matches.size() == 1, "Check the app’s services in My Apps.");
            var actual = matches.getFirst();
            require(actual.name().equals(expected.container()) && actual.name().matches("[a-zA-Z0-9][a-zA-Z0-9_.-]*"),
                    "The app’s containers changed.");
            if ("running".equals(actual.state())) continue;
            // A later start followed by an intentional stop supersedes this job.
            require("exited".equals(actual.state()) && actual.startedAt() != null
                    && actual.startedAt().toString().equals(expected.startedAt()), "The service changed after the backup.");
            names.add(actual.name());
        }
        if (!names.isEmpty()) {
            // Start only the observed containers. Compose may also start stopped dependencies.
            var command = new ArrayList<>(List.of("docker", "start"));
            command.addAll(names);
            require(commands.run(command, SystemCommandRunner.COMPOSE_TIMEOUT, "Restart timed out.", "Restart interrupted.").successful(),
                    "Check the app’s services in My Apps.");
            var running = containers(saved.id(), inventory.requireFresh()).stream()
                    .map(DockerInventorySnapshot.Container::runtimeStatus).filter(s -> "running".equals(s.state()))
                    .map(s -> s.name()).toList();
            require(running.containsAll(pause.running().stream().map(PausedService::container).toList()),
                    "Check the app’s services in My Apps.");
        }
    }

    // A short local pause keeps the app's private route and avoids a registry pull.
    final class Pause implements AutoCloseable {
        private final String id;
        private final Path compose;
        final Registration saved;
        final List<PausedService> running;
        private boolean stopAttempted;
        private boolean resumed;
        private boolean redeploy;

        Pause(String id) throws IOException {
            this.id = id;
            compose = root.resolve(id).resolve("compose.yaml");
            saved = current(id, null);
            var services = containers(id, inventory.requireFresh()).stream()
                    .map(DockerInventorySnapshot.Container::runtimeStatus).toList();
            require(services.stream().allMatch(s -> Set.of("exited", "running").contains(s.state())),
                    "Wait for the app to finish changing state and retry.");
            running = services.stream().filter(s -> "running".equals(s.state()))
                    .map(s -> new PausedService(s.service(), s.name(), Objects.toString(s.startedAt(), ""))).toList();
            require(running.stream().allMatch(s -> s.service().matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,62}")),
                    "Could not identify the running services.");
        }

        boolean wasRunning() {
            return !running.isEmpty();
        }

        Registration stop() throws IOException {
            if (!running.isEmpty()) {
                stopAttempted = true;
                require(docker.stop(compose, owner.composeProject(id)).successful(), "Could not stop the app for copying.");
            }
            if (!redeploy) return stopped(id);
            requireStopped(id);
            var restored = read(id);
            verifyFiles(restored);
            return restored;
        }

        void resumeRestored() {
            redeploy = true;
            resume();
        }

        void resume() {
            if (!stopAttempted || resumed) return;
            containers(id, inventory.requireFresh());
            var command = new ArrayList<>(List.of("docker", "compose", "-p", owner.composeProject(id), "-f", compose.toString()));
            if (redeploy) command.addAll(List.of("up", "-d", "--no-deps"));
            else command.add("start");
            var services = running.stream().map(PausedService::service).toList();
            command.addAll(services);
            var result = commands.run(command, SystemCommandRunner.COMPOSE_TIMEOUT, "Restart timed out.", "Restart interrupted.");
            require(result.successful() && containers(id, inventory.requireFresh()).stream()
                    .map(DockerInventorySnapshot.Container::runtimeStatus)
                    .filter(s -> "running".equals(s.state())).map(s -> s.service()).toList().containsAll(services),
                    "The app did not restart. Check its services in My Apps.");
            resumed = true;
        }

        void leaveForReview() {
            resumed = true;
        }

        @Override public void close() {
            if (!RestoreFolders.pending(root.resolve(id))) resume();
        }
    }

    // No app is visible to the inventory or eligible to start until the whole set commits.
    final class RestoreSet {
        private final String key;
        private final Map<String, ComposePlan> plans;
        private final String token = UUID.randomUUID().toString();
        private final Map<Registration, ProjectRegistry.Preferences> staged = new LinkedHashMap<>();

        RestoreSet(String setId, Map<String, ComposePlan> plans) throws IOException {
            this.plans = plans;
            key = "completeRestore:" + owner.currentIdentity().instanceId() + ":" + setId;
            Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            require(root.toRealPath().equals(root), "Check the project storage directory.");
            String pending = registry.pendingRestore(key);
            if (pending != null) discard(pending);
            var snapshot = inventory.requireFresh();
            for (var id : plans.keySet()) {
                require(Files.notExists(root.resolve(id), NOFOLLOW_LINKS) && !RestoreFolders.pending(root.resolve(id))
                        && containers(id, snapshot).isEmpty(), "Existing app files or containers block this restore. Review My Apps.");
            }
        }

        void begin(long projectBytes, long volumeBytes) throws IOException {
            volumes.requireCapacity(root, projectBytes, volumeBytes);
            registry.beginRestore(key, token);
        }

        String token() { return token; }

        private Path temporary(String id, String attempt) {
            return root.resolve(".restore-" + attempt + "-" + id);
        }

        void prepare(String id, String template, String env, ProjectRegistry.Preferences preferences) throws IOException {
            var plan = plans.get(id);
            access.check(plan, false);
            var dir = temporary(id, token);
            var registration = stage(dir, id, plan, template, env);
            var pending = Files.writeString(dir.resolve(".receipt.part"), registration.checksum(), CREATE_NEW);
            Files.move(pending, dir.resolve(".restore-" + token), ATOMIC_MOVE);
            staged.put(registration, preferences);
        }

        void publish(Runnable settings) throws IOException {
            for (var entry : staged.keySet()) {
                Files.move(temporary(entry.id(), token), root.resolve(entry.id()));
            }
            registry.finishRestore(key, token, () -> {
                staged.forEach((app, preferences) ->
                        registry.commit(app, null, root.resolve(app.id()), owner.composeProject(app.id()), preferences));
                settings.run();
            });
            for (String id : plans.keySet()) {
                try {
                    Files.deleteIfExists(root.resolve(id).resolve(".restore-" + token));
                } catch (IOException ignored) {
                    // The committed transaction retired the token. A leftover receipt cannot authorize cleanup.
                }
            }
        }

        void rollback() throws IOException {
            if (token.equals(registry.pendingRestore(key))) discard(token);
        }

        private void discard(String attempt) throws IOException {
            require(registry.ids().isEmpty(), "Review existing apps before retrying the restore.");
            var snapshot = inventory.requireFresh();
            String receipt = ".restore-" + attempt;
            for (var entry : plans.entrySet()) {
                String id = entry.getKey();
                require(containers(id, snapshot).isEmpty(), "Review existing containers before retrying the restore.");
                Path dir = root.resolve(id);
                Path temp = temporary(id, attempt);
                if (Files.isDirectory(dir, NOFOLLOW_LINKS) && Files.isRegularFile(dir.resolve(receipt), NOFOLLOW_LINKS)) {
                    checkStaging(dir, receipt);
                    Files.move(dir, temp);
                } else if (Files.isDirectory(temp, NOFOLLOW_LINKS)) {
                    checkStaging(temp, receipt);
                }
                if (Files.isDirectory(temp, NOFOLLOW_LINKS)) {
                    for (String name : List.of(receipt, ".receipt.part", "compose.yaml", ".env")) {
                        Files.deleteIfExists(temp.resolve(name));
                    }
                    Files.delete(temp);
                }
                volumes.discardNew(id, entry.getValue().volumes(), attempt);
            }
            registry.finishRestore(key, attempt, () -> {});
        }

        private void checkStaging(Path dir, String receipt) throws IOException {
            String changed = "Restored files changed. Review app storage before retrying.";
            com.autarkos.fileops.AtomicAppRestore.checkMounts(dir);
            boolean complete = Files.exists(dir.resolve(receipt), NOFOLLOW_LINKS);
            var expected = Set.of(complete ? receipt : ".receipt.part", "compose.yaml", ".env");
            try (var files = Files.list(dir)) {
                require(files.allMatch(file -> expected.contains(file.getFileName().toString())
                        && Files.isRegularFile(file, NOFOLLOW_LINKS)), changed);
            }
            if (complete) require(checksum(dir).equals(Files.readString(dir.resolve(receipt))), changed);
        }
    }

    void register(String id, ComposePlan plan, String template, String env) throws IOException {
        access.check(plan, false);
        Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        require(root.toRealPath().equals(root), "Check the project storage directory.");
        Path dir = root.resolve(id);
        require(id.matches("project-[a-f0-9]{32}"), "Invalid project ID.");
        var registration = stage(dir, id, plan, template, env);
        try {
            registry.commit(registration, null, dir, owner.composeProject(id), null);
        } catch (RuntimeException failure) {
            Files.delete(dir.resolve("compose.yaml"));
            Files.delete(dir.resolve(".env"));
            Files.delete(dir);
            throw failure;
        }
    }

    void automaticRepair(Registration saved, boolean enabled) {
        registry.automaticRepair(saved, enabled);
    }

    void commit(Registration registration, String previous) {
        registry.commit(registration, previous, root.resolve(registration.id()), owner.composeProject(registration.id()), null);
    }

    Registration stage(Path dir, String id, ComposePlan plan, String template, String env) throws IOException {
        Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var labels = owner.labels(id, id, owner.composeProject(id));
        String yaml = plan.runtimeYaml(labels);
        var file = Files.createFile(dir.resolve(".env"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(file, env);
        Files.writeString(dir.resolve("compose.yaml"), yaml, CREATE_NEW);
        return new Registration(id, owner.currentIdentity().instanceId(), plan, checksum(dir), template, UUID.randomUUID().toString());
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
        return registry.read(id, owner.currentIdentity().instanceId(), root.resolve(id), owner.composeProject(id));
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

    boolean hasTemplate(String template) {
        return registry.hasTemplate(template);
    }

    Set<String> registeredIds() {
        return registry.ids();
    }

    Set<Integer> reservedPorts() {
        return registry.reservedPorts();
    }

    public List<View> views(DockerInventorySnapshot snapshot) {
        List<View> result = new ArrayList<>();
        ProjectAccess.Routes routes = null;
        String lan = HostAddress.lanAddress();
        for (String id : registeredIds()) {
            Path dir = root.resolve(id);
            try {
                var saved = current(id, null);
                var plan = saved.plan();
                var owned = containers(saved.id(), snapshot);
                var services = owned.stream().map(DockerInventorySnapshot.Container::runtimeStatus).toList();
                var declared = ComposePlan.mapping(ComposePlan.parse(plan.yaml()).get("services")).keySet();
                String status = runtimeStatus.projectStatus(services, List.copyOf(declared));
                String issue = null;
                String privateStatus = plan.privateUrl() == null ? "not_enabled" : "stopped";
                boolean running = "Running".equals(status);
                boolean published = running && plan.port() > 0 && published(owned, plan);
                boolean lanChanged = plan.port() > 0 && !"127.0.0.1".equals(plan.address()) && !lan.equals(plan.address());
                if (("Stopped".equals(status) || "Not started".equals(status)) && ownsLink(dir, plan)) {
                    issue = PENDING_LINK;
                } else if (running && plan.port() > 0) {
                    if (!published) {
                        issue = "Docker isn’t publishing the reviewed port. Check the settings and redeploy.";
                        if (plan.privateUrl() != null) privateStatus = "mismatched";
                    } else if (plan.privateUrl() != null) {
                        if (routes == null) routes = access.routes();
                        privateStatus = access.status(routes, plan, ownsLink(dir, plan));
                        if (!"verified".equals(privateStatus)) issue = "Check Tailscale in Access, then repair the private link.";
                    }
                    if (lanChanged) issue = "The server’s home network address changed. Review access and redeploy.";
                }
                String url = "verified".equals(privateStatus) ? plan.privateUrl() : null;
                String local = published && !lanChanged && !"private".equals(plan.audience()) ? plan.localUrl() : null;
                var route = new AppAccessRoute(plan.privateUrl() == null ? local : url, local, url,
                        plan.privateUrl() == null ? plan.localUrl() : "http://127.0.0.1:" + plan.port(),
                        "http", plan.port() == 0 ? null : plan.port(), plan.privateUrl() == null ? null : plan.port(),
                        privateStatus, "127.0.0.1".equals(plan.address()) ? "local" : "network");
                var internal = plan.port() == 0 ? services.stream().flatMap(service ->
                        Arrays.stream(Objects.toString(service.ports(), "").split(","))
                                .map(String::trim).filter(port -> port.matches("[0-9]{1,5}/(tcp|udp)"))
                                .map(port -> service.service() + ":" + port)).distinct().toList() : List.<String>of();
                result.add(new View(saved.id(), plan.name(), status, plan.address(), plan.port(),
                        services.stream().map(s -> s.service() + " · " + s.state()).toList(), saved.template(), plan.images(), plan.volumes(),
                        plan.privateUrl() != null, url, issue, internal, plan.ownerManaged(),
                        services.stream().map(s -> s.service()).distinct().sorted().toList(), plan.audience(), route));
            } catch (IOException | IllegalArgumentException | HostInventoryException conflict) {
                // Unverified ownership must not be exposed as a managed app.
                // ApplicationInventoryService reports the unmatched SQL identity as blocked.
            }
        }
        return result;
    }

    private boolean published(List<DockerInventorySnapshot.Container> owned, ComposePlan plan) {
        var expected = plan.bindings();
        return owned.stream().map(DockerInventorySnapshot.Container::runtimeStatus)
                .filter(service -> plan.web().equals(service.service()) && "running".equals(service.state()))
                .flatMap(service -> Arrays.stream(Objects.toString(service.ports(), "").split(",")))
                .map(String::trim).map(value -> value.replace("-\\u003e", "->")).filter(value -> value.contains("->"))
                .collect(java.util.stream.Collectors.toSet()).equals(expected);
    }

    // Record a link only after Serve confirms it. A matching pre-existing proxy is not ours to remove.
    private boolean ownsLink(Path dir, ComposePlan plan) throws IOException {
        return registry.ownsLink(dir.getFileName().toString(), plan.privateUrl());
    }

    private void connect(Path dir, String id, ComposePlan plan) throws IOException {
        if (plan.privateUrl() == null) return;
        require(published(containers(id, inventory.requireFresh()), plan),
                "The app hasn’t published its web port. Check its services and restart it to create the private link.");
        boolean owned = ownsLink(dir, plan);
        access.check(plan, owned);
        access.enable(plan);
        if (!owned) registry.link(id, plan.privateUrl(), true);
    }

    private void disconnect(Path dir, ComposePlan plan) throws IOException {
        if (plan.privateUrl() == null) return;
        if (!ownsLink(dir, plan)) {
            // A failed verification can leave a live proxy. Never reuse that port as server-only.
            access.requireUnmapped(plan);
            return;
        }
        access.disconnect(plan);
        registry.link(dir.getFileName().toString(), plan.privateUrl(), false);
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
    public Map<String, ProjectUsage> usage(List<View> projects) {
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

    // A crash between the file swap and SQL commit leaves previous.yaml.
    // Only recover the version matching the committed fingerprint.
    @PostConstruct
    void recoverInterruptedEdits() {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return;
        try (var dirs = Files.list(root)) {
            for (Path dir : dirs.toList()) {
                if (dir.getFileName().toString().matches("project-[a-f0-9]{32}") && RestoreFolders.pending(dir)) {
                    try {
                        recoverRestore(dir.getFileName().toString());
                    } catch (IOException | RuntimeException unsafe) {
                        // Retain both generations. current() keeps this app blocked, including automatic repair.
                    }
                    continue;
                }
                Path previous = dir.resolve("previous.yaml");
                if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(previous, NOFOLLOW_LINKS)) continue;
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

    public String verifiedRevision(String id) throws IOException {
        return current(id, null).revision();
    }

    void recoverRestore(String id) throws IOException {
        var saved = read(id);
        requireStopped(id);
        RestoreFolders.recover(root.resolve(id), saved, volumes.open(id, saved.plan().volumes(), null), this);
    }

    void verifyFiles(Registration saved) throws IOException {
        Path directory = root.resolve(saved.id());
        require(directory.toRealPath().equals(directory) && saved.checksum().equals(checksum(directory)),
                "Project files changed. Restore the original files before retrying.");
    }

    Registration current(String id, String revision) throws IOException {
        var saved = read(id);
        require(!RestoreFolders.pending(root.resolve(id)), "An interrupted restore needs attention. Check storage and restart Autark-OS.");
        verifyFiles(saved);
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
            boolean recreate = keepStopped == null || (start && (!saved.plan().bindings().equals(plan.bindings()) || !published(original, plan)));
            boolean changingLink = !Objects.equals(saved.plan().privateUrl(), plan.privateUrl());
            access.check(plan, !changingLink && ownsLink(dir, saved.plan()));
            if (changingLink) disconnect(dir, saved.plan());
            // Keep the canonical file path and Compose project name. Never tear down the volumes.
            Files.createLink(backup, compose);
            boolean committed = false;
            try {
                Files.move(staged, compose, ATOMIC_MOVE);
                var next = new Registration(id, saved.instance(), plan, checksum(dir), saved.template(), UUID.randomUUID().toString());
                if (recreate) {
                    var result = docker.up(compose, project);
                    if (!result.successful()) {
                        throw new ComposePlan.Invalid("Redeploy failed. The previous configuration was restored. "
                                + failureHint(result.output(), "Check service logs in My Apps before trying again."));
                    }
                }
                commit(next, saved.revision());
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
        var files = List.of("compose.yaml", ".env");
        try (var contents = Files.list(dir)) {
            require(contents.allMatch(path -> files.contains(path.getFileName().toString()) && Files.isRegularFile(path, NOFOLLOW_LINKS)),
                    "Unexpected files in the project folder. Check the folder before deleting this app.");
        }
        volumes.delete(id, saved.plan().volumes());
        registry.delete(saved);
        // Never recursively delete arbitrary paths. Keep registration until Docker cleanup succeeds.
        for (String file : files) {
            Files.deleteIfExists(dir.resolve(file));
        }
        Files.delete(dir);
    }

    public void repair(String id, boolean linkOnly) throws IOException {
        var plan = current(id, null).plan();
        var services = containers(id, inventory.requireFresh());
        require(services.size() == plan.images().size() && services.stream().allMatch(c ->
                "running".equals(c.runtimeStatus().state())), "Wait for all services to be running before repair.");
        if (!linkOnly) {
            require(services.stream().anyMatch(c -> "unhealthy".equals(c.runtimeStatus().health())),
                    "No unhealthy service to restart.");
            require(docker.restart(root.resolve(id).resolve("compose.yaml"), owner.composeProject(id)).successful(),
                    "Could not restart the unhealthy app.");
        } else {
            require(plan.privateUrl() != null, "This app has no private link.");
            connect(root.resolve(id), id, plan);
        }
    }

    String apply(String id, String action) throws IOException {
        if ("repair".equals(action)) {
            var saved = current(id, null);
            var live = containers(id, inventory.requireFresh());
            if (saved.plan().privateUrl() != null && published(live, saved.plan())
                    && live.stream().noneMatch(c -> "unhealthy".equals(c.runtimeStatus().health()))) {
                repair(id, true);
                return "Private link verified.";
            }
            repair(id, false);
            return "Restarted the unhealthy app. Check its status in My Apps.";
        }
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
