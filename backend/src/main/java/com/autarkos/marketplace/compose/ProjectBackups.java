package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.function.IntSupplier;

import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.backups.RecoveryOperationCoordinator.Operation;
import com.autarkos.fileops.AtomicAppRestore;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep.BackupPause;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

import static com.autarkos.marketplace.compose.ComposePlan.require;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

/** Each committed directory is one independent restore point. No live project is required to list it. */
@Service
public class ProjectBackups {
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final String ID = "[a-f0-9]{32}";
    private final ComposeProjects projects;
    private final ProjectVolumes volumes;
    private final BackupDestinationService destination;
    private final Path root;
    private final AutarkOsJobService jobs;

    public record Copy(String id, String projectId, String name, Instant created, long bytes, boolean scheduled, String setId) {}
    private record Index(Copy copy, String checksum) {}

    ProjectBackups(ComposeProjects projects, ProjectVolumes volumes, RuntimeLayout layout, BackupDestinationService destination,
                   AutarkOsJobService jobs, RecoveryOperationCoordinator recovery) {
        this.projects = projects;
        this.volumes = volumes;
        this.destination = destination;
        root = layout.runtimeRoot().resolve("projects");
        this.jobs = jobs;
        jobs.onInterruptedBackup(pause -> recovery.runExclusive(Operation.APP_BACKUP, () -> {
            recovery.expectCheckpointDowntime(pause.appId());
            return recover(pause);
        }));
    }

    private String recover(BackupPause pause) {
        String result;
        try {
            projects.resumeInterruptedBackup(pause);
            result = pause.running().isEmpty() ? "No services needed restarting for " + pause.appName() + "."
                    : "The previously running services for " + pause.appName() + " are running again.";
        } catch (IOException | RuntimeException unavailable) {
            result = "Could not confirm a safe restart for " + pause.appName()
                    + ". Check My Apps. Use Start only if the whole app should run.";
        }
        try {
            require(pause.stagingName().matches("[.]create-[0-9]+"), "Unexpected backup folder.");
            discardStaging(folder(false).resolve(pause.stagingName()), pause.stagingInode());
        } catch (IOException | RuntimeException unsafe) {
            result += " Check the backup drive for an unfinished copy.";
        }
        return "Backup interrupted. " + result + " Check Backups before retrying.";
    }

    private void discardStaging(Path staged, long inode) throws IOException {
        if (Files.notExists(staged, NOFOLLOW_LINKS)) return; // Already published or cleaned up.
        require(Files.isDirectory(staged, NOFOLLOW_LINKS)
                && inode == (long) Files.getAttribute(staged, "unix:ino", NOFOLLOW_LINKS),
                "The temporary folder changed.");
        AtomicAppRestore.checkMounts(staged);
        try (var entries = Files.list(staged)) {
            var files = entries.toList();
            require(files.stream().allMatch(file -> Set.of("data.tar", "index.json").contains(file.getFileName().toString())
                    && Files.isRegularFile(file, NOFOLLOW_LINKS)), "Unexpected files in the temporary folder.");
            for (var file : files) Files.delete(file);
        }
        Files.delete(staged);
    }

    Path folder(boolean writing) throws IOException {
        Path path = (writing ? destination.activeRoot() : destination.readableRoot()).resolve("projects");
        if (writing) Files.createDirectories(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        if (Files.exists(path, NOFOLLOW_LINKS)) require(path.toRealPath().equals(path), "Check the backup directory.");
        return path;
    }

    record Listing<T>(List<T> entries, int unavailable) {}

    // Drive and directory failures still fail the request. Only individual bad records are isolated.
    static <T> Listing<T> scan(Path folder, String pattern, Function<Path, T> read, Comparator<T> order) throws IOException {
        if (Files.notExists(folder)) return new Listing<>(List.of(), 0);
        var entries = new ArrayList<T>();
        int unavailable = 0;
        try (var files = Files.newDirectoryStream(folder)) {
            for (var file : files) {
                if (!file.getFileName().toString().matches(pattern)) continue;
                try {
                    entries.add(read.apply(file));
                } catch (ComposePlan.Invalid invalid) {
                    if (!Files.notExists(file, NOFOLLOW_LINKS)) unavailable++;
                }
            }
        }
        entries.sort(order);
        return new Listing<>(entries, unavailable);
    }

    static <T> T readRecord(Path file, Class<T> type) {
        String message = "Cannot read this backup. Check the backup drive or choose another copy.";
        require(Files.isRegularFile(file, NOFOLLOW_LINKS), message);
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            var record = JSON.readValue(input, type);
            require(record != null, message);
            return record;
        } catch (IOException unreadable) {
            throw new ComposePlan.Invalid(message);
        }
    }

    Listing<Copy> scanCopies(Path folder) throws IOException {
        return scan(folder, ID, path -> index(path).copy(), Comparator.comparing(Copy::created).reversed());
    }

    public List<Copy> list() throws IOException {
        return scanCopies(folder(false)).entries();
    }

    private Path path(String id) throws IOException {
        require(id.matches(ID), "Select a backup.");
        return folder(false).resolve(id);
    }

    private Index index(Path path) {
        require(Files.isDirectory(path, NOFOLLOW_LINKS), "Backup not found. Refresh Backups.");
        var index = readRecord(path.resolve("index.json"), Index.class);
        var copy = index.copy();
        require(copy != null && path.getFileName().toString().equals(copy.id())
                && copy.projectId() != null && copy.projectId().matches("project-" + ID)
                && copy.name() != null && !copy.name().isBlank() && copy.created() != null && copy.bytes() > 0
                && (copy.setId() == null || copy.setId().matches(ID))
                && index.checksum() != null && index.checksum().matches("[a-f0-9]{64}"), "Invalid backup record.");

        // Listing runs on every app refresh. Check the file here and hash the full archive before restore.
        String message = "Missing or incomplete backup. Choose another copy.";
        try {
            var data = Files.readAttributes(path.resolve("data.tar"), BasicFileAttributes.class, NOFOLLOW_LINKS);
            require(data.isRegularFile() && data.size() == copy.bytes(), message);
        } catch (IOException unavailable) {
            throw new ComposePlan.Invalid(message);
        }
        return index;
    }

    Copy info(String id) throws IOException {
        return index(path(id)).copy();
    }

    void delete(String id) throws IOException {
        Path dir = path(id);
        index(dir);
        Path trash = Files.move(dir, dir.resolveSibling(".delete-" + id), ATOMIC_MOVE);
        FileSystemUtils.deleteRecursively(trash);
    }

    void backup(String id) throws IOException {
        backup(id, false, null);
    }

    void scheduledBackup(String id, BackupSchedule.Retention retention, int limit) throws IOException {
        backup(id, true, null);
        if (retention == BackupSchedule.Retention.all) return;
        try {
            var copies = list().stream().filter(c -> c.scheduled() && c.setId() == null && id.equals(c.projectId())).toList();
            var cutoff = Instant.now().minus(java.time.Duration.ofDays(limit));
            for (int i = 1; i < copies.size(); i++) {
                var copy = copies.get(i);
                if (retention == BackupSchedule.Retention.count ? i >= limit : copy.created().isBefore(cutoff)) {
                    delete(copy.id());
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new ComposePlan.Invalid("Backup saved. Could not clear older scheduled copies. Check the backup drive.");
        }
    }

    boolean backup(String id, boolean scheduled, String setId) throws IOException {
        Path base = folder(true);
        try (var pause = projects.new Pause(id)) {
            save(base, pause.saved, pause, scheduled, setId);
            return pause.wasRunning();
        }
    }

    private void save(Path base, ComposeProjects.Registration saved, ComposeProjects.Pause resumeAfterCopy, boolean scheduled, String setId) throws IOException {
        String id = saved.id();
        var plan = saved.plan();
        String key = UUID.randomUUID().toString().replace("-", "");
        Path staged = Files.createTempDirectory(base, ".create-");
        long inode = (long) Files.getAttribute(staged, "unix:ino", NOFOLLOW_LINKS);
        try {
            if (resumeAfterCopy != null) {
                jobs.recordBackupPause(new BackupPause(id, plan.name(), saved.revision(), resumeAfterCopy.running,
                        staged.getFileName().toString(), inode));
                require(saved.revision().equals(resumeAfterCopy.stop().revision()), "App settings changed. Retry the backup.");
            }
            var contents = new ProjectArchive.Contents(id, plan.name(), plan.editableYaml(),
                    Files.readString(root.resolve(id).resolve(".env")), plan.ownerManaged());
            contents.checkKeys(plan.secrets());
            var sources = volumes.open(id, plan.volumes(), null);
            for (Path source : sources.values()) AtomicAppRestore.checkMounts(source);
            Path file = staged.resolve("data.tar");
            String checksum = ProjectArchive.write(file, contents, sources);
            require(saved.revision().equals(projects.stopped(id).revision()), "App settings changed. Retry the backup.");
            RuntimeException restartFailure = null;
            if (resumeAfterCopy != null) {
                try {
                    resumeAfterCopy.resume();
                } catch (RuntimeException failed) {
                    restartFailure = failed;
                }
            }
            require(contents.equals(ProjectArchive.read(file, checksum, null)), "Backup verification failed.");
            var copy = new Copy(key, id, plan.name(), Instant.now(), Files.size(file), scheduled, setId);
            JSON.writeValue(staged.resolve("index.json").toFile(), new Index(copy, checksum));
            Files.move(staged, base.resolve(key), ATOMIC_MOVE);
            if (restartFailure != null) {
                resumeAfterCopy.leaveForReview();
                throw new ComposePlan.Invalid("Backup saved, but the app did not restart. Check My Apps.");
            }
        } finally {
            discardStaging(staged, inode);
        }
    }

    record Verified(Path file, Index index, ProjectArchive.Contents contents) {}

    Verified verify(String key) throws IOException {
        Path dir = path(key);
        var index = index(dir);
        Path file = dir.resolve("data.tar");
        var contents = ProjectArchive.read(file, index.checksum(), null);
        require(contents.projectId().equals(index.copy().projectId()) && contents.name().equals(index.copy().name()),
                "Backup details changed. Choose another copy.");
        return new Verified(file, index, contents);
    }

    void restore(String key, String target, boolean replace, IntSupplier port) throws IOException {
        var verified = verify(key);
        var contents = verified.contents();
        if (replace) {
            require(target.equals(contents.projectId()), "Select the original app.");
            replace(verified.file(), verified.index(), contents);
            return;
        }
        String name = contents.name().substring(0, Math.min(contents.name().length(), 59)).stripTrailing() + " (restored)";
        var plan = ComposePlan.build(name, contents.yaml(), Map.of(), null, "127.0.0.1", ignored -> port.getAsInt()).ownerYaml();
        restoreNew(verified, target, plan, null, null);
    }

    void restoreNew(Verified verified, String target, ComposePlan plan, String template, ProjectRegistry.Preferences restored)
            throws IOException {
        String token = UUID.randomUUID().toString();
        boolean registered = false;
        try {
            var targets = volumes.open(target, plan.volumes(), token);
            extract(verified.file(), verified.index(), targets);
            projects.register(target, plan, template, verified.contents().env(), restored);
            registered = true;
        } finally {
            if (!registered) volumes.discardNew(target, plan.volumes(), token);
        }
    }

    private void extract(Path file, Index index, Map<String, Path> targets) throws IOException {
        if (!targets.isEmpty()) {
            var store = Files.getFileStore(targets.values().iterator().next());
            require(store.getUsableSpace() > index.copy().bytes() + (512L << 20), "Free space on the Docker drive before restoring.");
        }
        ProjectArchive.read(file, index.checksum(), targets);
    }

    private boolean restartsOnBoot(ComposePlan plan) {
        var services = ComposePlan.mapping(ComposePlan.parse(plan.yaml()).get("services"));
        return services.values().stream().anyMatch(service -> "always".equals(ComposePlan.mapping(service).get("restart")));
    }

    private void replace(Path file, Index index, ProjectArchive.Contents contents) throws IOException {
        String id = contents.projectId();
        var saved = projects.current(id, null);
        var current = saved.plan();
        var plan = ComposePlan.build(contents.name(), contents.yaml(), Map.of(), null,
                current.address(), ignored -> current.port()).withPrivateUrl(current.privateUrl());
        if (contents.ownerManaged()) plan = plan.ownerYaml();
        require(current.volumes().equals(plan.volumes()) && current.web().equals(plan.web()),
                "Storage or the web service changed. Restore as a new app instead.");
        require(!restartsOnBoot(current) && !restartsOnBoot(plan),
                "Docker can restart this app during recovery. Restore as a new app instead.");
        Path base = folder(true);
        Path project = root.resolve(id);
        try (var pause = projects.new Pause(id); var change = new RestoreFolders(projects, project)) {
            require(saved.revision().equals(pause.stop().revision()), "App settings changed. Review the restore again.");
            var live = volumes.open(id, plan.volumes(), null);
            var targets = new LinkedHashMap<String, Path>();
            for (var entry : live.entrySet()) targets.put(entry.getKey(), Files.createDirectory(change.stage(entry.getKey(), entry.getValue())));
            extract(file, index, targets);
            Path staged = change.stageProject();
            var next = projects.stage(staged, id, plan, saved.template(), contents.env());
            save(base, saved, null, false, null);
            change.publish(saved.revision(), next.revision());
            projects.commit(next, saved.revision());
            try {
                pause.resumeRestored();
            } catch (RuntimeException failed) {
                try {
                    pause.stop();
                } catch (IOException | RuntimeException stillActive) {
                    // Never switch folders underneath a service that may still be writing.
                    change.leaveForReview();
                    pause.leaveForReview();
                    throw new ComposePlan.Invalid("Could not stop the restored app to roll back. Check My Apps. The previous version is saved in Backups.");
                }
                projects.commit(saved, next.revision());
                throw new ComposePlan.Invalid("The restored app did not restart. Autark is reverting to the safety copy.");
            }
            change.commit();
        }
    }
}
