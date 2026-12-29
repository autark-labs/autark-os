package com.autarkos.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.install.AppLifecycleService;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.marketplace.install.ManagedAppAttestationService;
import com.autarkos.marketplace.runtime.AppDriveStore;
import com.autarkos.marketplace.runtime.AppDriveStore.Location;
import com.autarkos.marketplace.runtime.AppDriveStore.State;
import com.autarkos.marketplace.runtime.RuntimeLayout;

import static com.autarkos.marketplace.runtime.AppDriveStore.run;
import static com.autarkos.backups.RecoveryOperationCoordinator.Operation.APP_DRIVE;

@Service
public class AppDriveService {
    record Choice(String id, String label, long free, String reason) {}
    record Status(String current, String previous, boolean connected, long free, List<Choice> choices, String backup) {}
    record App(String name, boolean running) {}
    record Review(UUID token, String current, Choice target, List<App> apps, long bytes, String backup) {}
    private record Inventory(List<App> apps, List<String> containers, List<String> running, List<String> blockedStarts) {}
    private record Plan(Review review, State state, Location destination, Inventory inventory, long expires) {}

    private final AppDriveStore store;
    private final Path root;
    private final BackupDestinationService backups;
    private final ProjectSettingsRepository settings;
    private final InstalledAppRepository installed;
    private final ManagedAppAttestationService managed;
    private final DockerInventoryService docker;
    private final RecoveryOperationCoordinator operations;
    private final ApplicationStateService applications;
    private final AppLifecycleService lifecycle;
    private volatile Plan pending;

    AppDriveService(RuntimeLayout layout, BackupDestinationService backups, ProjectSettingsRepository settings,
            InstalledAppRepository installed, ManagedAppAttestationService managed, DockerInventoryService docker,
            RecoveryOperationCoordinator operations, ApplicationStateService applications, AppLifecycleService lifecycle) {
        this.store = layout.drives();
        root = layout.runtimeRoot();
        this.backups = backups;
        this.settings = settings;
        this.installed = installed;
        this.managed = managed;
        this.docker = docker;
        this.operations = operations;
        this.applications = applications;
        this.lifecycle = lifecycle;
    }

    Status status() {
        State state = store.state();
        boolean connected = store.connected() && state.resume().isEmpty();
        var values = settings.readAll();
        String backup = values.getOrDefault("backupDestinationIdentity", "");
        String label = values.getOrDefault("backupDestinationMountPoint", "");
        if (root.resolve("backups").toString().equals(values.get("backupDestination"))) label = "";
        var choices = new ArrayList<Choice>();
        if (!state.active().system()) choices.add(choice(new Location("system", "System drive", root.toString(), null), backup));
        try (var mounts = Files.lines(Path.of("/proc/self/mounts"))) {
            for (String line : mounts.toList()) {
                String[] fields = line.split(" ", 3);
                if (fields.length < 3 || !fields[0].startsWith("/dev/")) continue;
                Path path = Path.of(fields[1].replace("\\040", " "));
                if (!(path.startsWith("/mnt") || path.startsWith("/media") || path.startsWith("/run/media"))
                        || path.startsWith(root) || root.startsWith(path)) continue;
                String name = path.getFileName().toString();
                try {
                    String id = backups.inspectMount(path).identity();
                    if (!id.equals(state.active().id())) choices.add(choice(new Location(id, name, path.toString(), null), backup));
                } catch (IOException unavailable) {
                    choices.add(new Choice("", name, 0, "This drive could not be checked."));
                }
            }
        } catch (IOException unavailable) {
            throw new InstallationException("Could not list connected drives. Check storage and try again.");
        }
        choices.sort(Comparator.comparingLong(Choice::free).reversed());
        return new Status(state.active().label(), state.previous() == null ? null : state.previous().id(),
                connected, connected ? rootFree() : 0, choices,
                backup.isBlank() || label.isBlank() ? "the system drive" : Path.of(label).getFileName().toString());
    }

    private long rootFree() {
        return (Files.exists(store.apps()) ? store.apps() : root).toFile().getUsableSpace();
    }

    private Choice choice(Location target, String backup) {
        Path path = Path.of(target.mount());
        long free = path.toFile().getUsableSpace();
        String reason = "";
        try {
            if (!target.system() && (target.id().equals(backup) || Files.exists(path.resolve("autark-os-backups")))) {
                reason = "Keep this drive separate for backups.";
            } else if (!target.system() && Files.getAttribute(root, "unix:dev").equals(Files.getAttribute(path, "unix:dev"))) {
                reason = "This folder is on the system drive.";
            } else if (!target.system() && !Files.getFileStore(path).type().equals("ext4")) {
                reason = "Apps need a Linux drive formatted as ext4.";
            } else if (Files.getFileStore(path).isReadOnly()) {
                reason = "This drive is read-only.";
            } else if (!target.system() && (!path.toString().matches("/mnt/[A-Za-z0-9_.-]+")
                    || !persistent(target, Files.readAllLines(Path.of("/etc/fstab"))))) {
                reason = "This drive needs a permanent system mount under /mnt at startup.";
            } else if (!Files.isExecutable(Path.of("/usr/bin/rsync")) || !Files.isExecutable(Path.of("/usr/bin/chattr"))
                    || !Files.isExecutable(Path.of("/usr/bin/systemd-mount")) || !Files.exists(Path.of("/run/systemd/system"))
                    || !Files.getFileStore(root).type().equals("ext4")) {
                reason = "This server needs the Linux storage tools and an ext4 system drive.";
            } else if (free < 1024L * 1024 * 1024) {
                reason = "Leave at least 1 GB free after the move.";
            } else {
                AppDriveStore.check(target);
            }
        } catch (IOException unavailable) {
            reason = "Use a dedicated drive with a verified identity and administrator-only write access.";
        }
        return new Choice(target.id(), target.label(), free, reason);
    }

    static boolean persistent(Location target, List<String> lines) {
        return target.id().startsWith("uuid:") && lines.stream().map(line -> line.strip().split("\\s+"))
                .anyMatch(parts -> parts.length >= 4 && parts[0].equals("UUID=" + target.id().substring(5))
                        && parts[1].equals(target.mount()) && parts[2].equals("ext4")
                        && !List.of(parts[3].split(",")).contains("noauto"));
    }

    private Choice eligible(String id) {
        store.requireConnected();
        if (!store.state().resume().isEmpty()) throw new InstallationException("Check the current app drive before moving again.");
        var matches = status().choices().stream().filter(c -> c.id().equals(id) && c.reason().isEmpty()).toList();
        if (matches.size() != 1) throw new InstallationException("The drive changed or is unavailable. Check the drives and review again.");
        return matches.getFirst();
    }

    private Location destination(Choice choice) {
        String mount = choice.id().equals("system") ? root.toString() : "/mnt/" + choice.label();
        return new Location(choice.id(), choice.label(), mount, UUID.randomUUID());
    }

    private Inventory inventory() throws IOException {
        var registrations = installed.findAllApps();
        Set<String> ids = registrations.stream().map(app -> app.appId()).collect(Collectors.toSet());
        if (!Files.notExists(store.apps())) {
            try (var mounts = Files.lines(Path.of("/proc/self/mountinfo"))) {
                String prefix = store.apps().toString().replace(" ", "\\040") + "/";
                if (mounts.anyMatch(line -> line.split(" ", 6)[4].startsWith(prefix)))
                    throw new InstallationException("An app folder contains another mounted drive. Review storage before moving apps.");
            }
            if (!AppDriveStore.trusted(store.apps())) throw new IOException("Unexpected app folder");
            try (var entries = Files.list(store.apps())) {
                if (entries.anyMatch(path -> !ids.contains(path.getFileName().toString()) || Files.isSymbolicLink(path)))
                    throw new InstallationException("Review unrecognized app folders in Storage before moving apps.");
            }
        }
        var snapshot = docker.requireFresh();
        var apps = new ArrayList<App>();
        var containers = new ArrayList<String>();
        var running = new ArrayList<String>();
        var names = new ArrayList<String>();
        var blockedStarts = new ArrayList<String>();
        for (var app : registrations) {
            managed.verifyInventoryStorage(managed.attest(app), snapshot);
            int before = running.size();
            for (var container : snapshot.ownedContainerEvidenceFor(app.appId(), app.composeProject())) {
                String name = container.observed().name();
                names.add(name);
                String[] details = run(root, 15, "docker", "inspect", "--type=container", "--format",
                        "{{.Id}} {{.State.Status}} {{.HostConfig.RestartPolicy.Name}} {{.State.Error}}", "--", name).split(" ", 4);
                if (details.length < 3 || !Set.of("no", "unless-stopped").contains(details[2]) || !details[0].matches("[0-9a-f]{64}")
                        || !Set.of("running", "exited", "created").contains(details[1]))
                    throw new InstallationException("Wait for apps to finish starting or stopping, then review again.");
                containers.add(details[0]);
                if ("running".equals(details[1])) running.add(details[0]);
                if (blockedByGuard(details, store.apps().resolve(app.appId()))) blockedStarts.add(details[0]);
            }
            if (installed.settingsRecoveryFor(app.appId()).isPresent())
                throw new InstallationException("Finish recovering app settings in My Apps before moving.");
            apps.add(new App(app.appName(), running.size() > before));
        }
        for (var container : snapshot.containers()) {
            if (!names.contains(container.observed().name()) && container.observed().mounts().stream()
                    .anyMatch(m -> "bind".equals(m.type()) && (Path.of(m.source()).startsWith(store.apps())
                            || store.apps().startsWith(Path.of(m.source())))))
                throw new InstallationException("Another service uses this app folder. Resolve it before moving apps.");
        }
        apps.sort(Comparator.comparing(App::name));
        return new Inventory(apps, containers.stream().sorted().toList(), running.stream().sorted().toList(), blockedStarts.stream().sorted().toList());
    }

    // Only retry an automatic Docker start that failed on our immutable guard.
    static boolean blockedByGuard(String[] details, Path app) {
        return details.length == 4 && "exited".equals(details[1])
                && "unless-stopped".equals(details[2])
                && details[3].startsWith("error while creating mount source path '" + app + "/")
                && details[3].endsWith("operation not permitted");
    }

    Review review(String id) {
        return operations.runExclusive(APP_DRIVE, () -> {
            Choice target = eligible(id);
            try {
                Inventory inventory = inventory();
                long bytes = size();
                checkSpace(target, bytes);
                Review review = new Review(UUID.randomUUID(), store.state().active().label(), target,
                        inventory.apps(), bytes, status().backup());
                pending = new Plan(review, store.state(), destination(target), inventory, System.nanoTime() + 600_000_000_000L);
                return review;
            } catch (IOException failure) {
                throw new InstallationException("Could not check app storage. Check the drives and try again.");
            }
        });
    }

    private long size() throws IOException {
        return Files.notExists(store.apps()) ? 0 : Long.parseLong(run(root, 120, "du", "-sb", "--", store.apps().toString()).split("\\s+")[0]);
    }

    private void checkSpace(Choice target, long bytes) {
        if (bytes > target.free() - (1L << 30)) throw new InstallationException("There is not enough space. Choose a larger drive.");
    }

    void setup(String id) {
        operations.runExclusive(APP_DRIVE, () -> {
            if (SetupCompletionState.isComplete(settings.readAll()) || !installed.findAllApps().isEmpty())
                throw new InstallationException("Use Storage to review moving existing apps.");
            Review plan = review(id);
            move(plan.token(), ignored -> {});
            return null;
        });
    }

    void move(UUID token, Consumer<Integer> step) {
        operations.runExclusive(APP_DRIVE, () -> {
            Plan plan = pending;
            if (plan == null || !plan.review().token().equals(token) || System.nanoTime() > plan.expires())
                throw new InstallationException("This review expired. Review the move again.");
            pending = null;
            synchronized (backups) {
                try {
                    Choice target = eligible(plan.destination().id());
                    if (!store.state().equals(plan.state()) || !target.label().equals(plan.destination().label())
                            || !plan.review().backup().equals(status().backup()) || !inventory().equals(plan.inventory()))
                        throw new InstallationException("Apps or drives changed. Review the move again.");
                    checkSpace(target, size());
                    transfer(plan, step);
                } catch (IOException failure) {
                    throw new InstallationException("Could not check the drives. Check Storage before trying again.");
                } finally {
                    applications.invalidate();
                }
            }
            return null;
        });
    }

    private void transfer(Plan plan, Consumer<Integer> step) throws IOException {
        var resume = plan.inventory().running();
        State original = new State(plan.state().active(), plan.state().previous(), resume);
        Path destination = store.prepare(plan.destination());
        String destinationKey = AppDriveStore.fileKey(destination);
        store.save(original);
        boolean switched = false;
        try {
            step.accept(0);
            stop(resume);
            var stopped = inventory();
            if (!stopped.running().isEmpty() || !stopped.containers().equals(plan.inventory().containers()))
                throw new IOException("Apps changed");
            step.accept(1);
            if (Files.exists(store.apps())) {
                run(destination, 86400, "rsync", "-aHAXx", "--numeric-ids", "--", store.apps() + "/", "./");
                step.accept(2);
                if (!run(destination, 86400, "rsync", "-aHAXxnic", "--numeric-ids", "--delete", "--",
                        store.apps() + "/", "./").isEmpty()) throw new IOException("Copy mismatch");
            } else step.accept(2);
            run(destination, 300, "sync", "-f", ".");
            store.requireConnected();
            AppDriveStore.check(plan.destination());
            if (!destinationKey.equals(AppDriveStore.fileKey(destination))) throw new IOException("Destination changed");
            Inventory paused = inventory();
            if (!paused.running().isEmpty() || !paused.containers().equals(plan.inventory().containers()))
                throw new IOException("App state changed");
            original = store.protectOriginal(original);
            store.attach(plan.destination(), original.active());
            switched = true;
            store.save(new State(plan.destination(), original.active(), resume));
            step.accept(3);
            resume();
        } catch (Exception failure) {
            try {
                if (switched) stop(resume);
                if (original.active().generation() != null) {
                    store.attach(original.active(), plan.destination());
                    store.save(original);
                } else store.reconnect();
                resume();
            } catch (Exception rollback) {
                throw new InstallationException("Apps need attention. Both copies were kept. Check the original drive and app status in Storage.");
            }
            throw new InstallationException("The move stopped. The original drive is active and the other copy was kept. Check the destination before retrying.");
        }
    }

    private void stop(List<String> ids) throws IOException {
        for (String id : ids) run(root, 150, "docker", "stop", "--time", "90", id);
    }

    private void resume() throws IOException {
        var state = store.state();
        store.requireConnected();
        var current = inventory();
        if (!current.containers().containsAll(state.resume())) throw new IOException("Containers changed");
        for (String id : state.resume()) {
            if (!current.running().contains(id)) run(root, 120, "docker", "start", id);
        }
        long deadline = System.nanoTime() + 90_000_000_000L;
        for (String id : state.resume()) {
            for (int attempt = 0; ; attempt++) {
                String health = run(root, 15, "docker", "inspect", "--format",
                        "{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{end}}", id);
                if (attempt > 0 && (health.equals("running") || health.equals("running healthy"))) break;
                if (System.nanoTime() > deadline || health.contains("unhealthy") || health.startsWith("exited")) throw new IOException("Restart failed");
                waitForStartup();
            }
        }
        if (!state.resume().isEmpty()) {
            var snapshot = docker.requireFresh();
            for (var app : installed.findAllApps()) {
                var containers = snapshot.ownedContainersFor(app.appId(), app.composeProject());
                if (containers.isEmpty() || containers.stream().anyMatch(c -> !"running".equals(c.state()))) continue;
                while ("unreachable".equals(lifecycle.healthSnapshot(app.appId()).localAccessStatus())) {
                    if (System.nanoTime() > deadline) throw new IOException("Local app check failed");
                    waitForStartup();
                }
            }
        }
        store.requireConnected();
        store.save(new State(state.active(), state.previous(), List.of()));
    }

    private void waitForStartup() throws IOException {
        try { Thread.sleep(1000); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException(error); }
    }

    @EventListener(ApplicationReadyEvent.class)
    @org.springframework.core.annotation.Order(-100)
    void startup() {
        try {
            store.initializeAppDirectory();
            if (store.state().active().generation() != null || !store.state().resume().isEmpty()) reconnect();
        } catch (IOException | RuntimeException unavailable) {
            // Storage stays available so the owner can reconnect the original drive.
        }
    }

    void reconnect() {
        operations.runExclusive(APP_DRIVE, () -> {
            try {
                store.reconnect();
                store.requireConnected();
                State state = store.state();
                if (state.active().generation() != null && state.resume().isEmpty()) {
                    var retry = inventory().blockedStarts();
                    if (!retry.isEmpty()) store.save(new State(state.active(), state.previous(), retry));
                }
                if (!store.state().resume().isEmpty()) resume();
                applications.invalidate();
            } catch (IOException error) {
                throw new InstallationException("Reconnect the original drive and check that apps can start, then try again.");
            }
            return null;
        });
    }
}
