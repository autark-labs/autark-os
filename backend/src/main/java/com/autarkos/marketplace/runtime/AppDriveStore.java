package com.autarkos.marketplace.runtime;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.autarkos.marketplace.install.InstallationException;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The registered paths never change. Only the filesystem backing apps/ changes. */
public final class AppDriveStore {
    public static final String SYSTEM = "system";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path root;
    private final Path journal;
    private final Path apps;

    public record Location(String id, String label, String mount, UUID generation) {
        public boolean system() { return SYSTEM.equals(id); }
    }
    public record State(Location active, Location previous, List<String> resume, String originalKey) {
        public State(Location active, Location previous, List<String> resume) {
            this(active, previous, resume, null);
        }
    }

    public static String fileKey(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).fileKey().toString();
    }

    AppDriveStore(Path root) {
        this.root = root;
        apps = root.resolve("apps");
        journal = root.resolve(".app-drive.json");
    }

    public State state() {
        if (Files.notExists(journal, LinkOption.NOFOLLOW_LINKS)) {
            return new State(new Location(SYSTEM, "System drive", root.toString(), null), null, List.of());
        }
        try {
            return JSON.readValue(journal.toFile(), State.class);
        } catch (IOException error) {
            throw new InstallationException("App drive settings are unreadable. Check system storage.");
        }
    }

    public void save(State state) throws IOException {
        Path temp = Files.createTempFile(root, ".drive-", ".tmp");
        Files.write(temp, JSON.writeValueAsBytes(state), StandardOpenOption.SYNC);
        Files.move(temp, journal, StandardCopyOption.ATOMIC_MOVE);
        try (var directory = FileChannel.open(root)) { directory.force(true); }
    }

    public Path apps() { return apps; }

    // Bind all first-install approvals to the same parent, before any app exists.
    // Never create a replacement for a missing drive or an interrupted move.
    public void initializeAppDirectory() throws IOException {
        if (Files.notExists(journal, LinkOption.NOFOLLOW_LINKS)
                && Files.notExists(apps, LinkOption.NOFOLLOW_LINKS)
                && root.toRealPath().equals(root)) {
            Files.createDirectory(apps);
        }
    }

    public static boolean trusted(Path path) throws IOException {
        return path.toRealPath().equals(path) && Files.isDirectory(path)
                && (int) Files.getAttribute(path, "unix:uid") == 0
                && ((int) Files.getAttribute(path, "unix:mode") & 0022) == 0;
    }

    public static void check(Location location) throws IOException {
        if (location.system()) return;
        Path mount = Path.of(location.mount());
        if (!location.id().matches("uuid:[0-9a-fA-F-]{36}") || !mount.toString().matches("/mnt/[A-Za-z0-9_.-]+")
                || !trusted(mount) || !Files.getFileStore(mount).type().equals("ext4")
                || Files.getFileStore(mount).isReadOnly()
                || !Files.isSameFile(Path.of("/dev/disk/by-uuid", location.id().substring(5)),
                        Path.of(Files.getFileStore(mount).name()))
                || !mounted(mount) || !Files.getAttribute(mount, "unix:dev").equals(
                        Files.getAttribute(Path.of("/dev/disk/by-uuid", location.id().substring(5)), "unix:rdev")))
            throw new IOException("Drive changed");
    }

    private static boolean mounted(Path path) throws IOException {
        try (var lines = Files.lines(Path.of("/proc/self/mountinfo"))) {
            return lines.anyMatch(line -> line.split(" ", 6)[4].equals(path.toString().replace(" ", "\\040")));
        }
    }

    public Path folder(Location location) throws IOException {
        check(location);
        if (location.generation() == null) return apps;
        return Path.of(location.mount()).resolve(".autark-apps-" + location.generation());
    }

    public Path prepare(Location location) throws IOException {
        Path destination = folder(location);
        Files.createDirectory(destination, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        if (!location.system() && !Files.getFileStore(destination).equals(Files.getFileStore(Path.of(location.mount())))) {
            throw new IOException("Drive changed");
        }
        return destination;
    }

    public boolean connected() {
        try {
            var current = state().active();
            if (current.generation() == null) return true;
            Path data = folder(current);
            return trusted(data) && mounted(apps) && Files.isSameFile(data, apps);
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    public void requireConnected() {
        if (!connected()) throw new InstallationException("Reconnect the original app drive and check it in Storage.");
    }

    /** Persist the original before renaming it. A crash on either side of the rename is recoverable. */
    public State protectOriginal(State before) throws IOException {
        if (before.active().generation() != null) return before;
        Files.createDirectories(apps);
        if (!trusted(apps) || mounted(apps)) throw new IOException("Unexpected app folder");
        var retained = new Location(SYSTEM, "System drive", root.toString(), UUID.randomUUID());
        State original = new State(retained, null, before.resume(), fileKey(apps));
        save(original);
        Files.move(apps, folder(retained), StandardCopyOption.ATOMIC_MOVE);
        guard();
        return original;
    }

    private void guard() throws IOException {
        Files.createDirectories(apps);
        if (!trusted(apps) || mounted(apps)) throw new IOException("Unexpected app mount");
        try (var entries = Files.list(apps)) {
            if (entries.findAny().isPresent()) throw new IOException("Unexpected app data");
        }
        // Docker may run before this service. Even root must not auto-create empty bind sources.
        run(root, 15, "chattr", "+i", apps.toString());
    }

    public void attach(Location target, Location expected) throws IOException {
        Path source = folder(target);
        if (!trusted(source)) throw new IOException("Missing generation");
        if (mounted(apps)) {
            if (Files.isSameFile(source, apps)) return;
            if (expected == null || !Files.isSameFile(folder(expected), apps)) throw new IOException("Unknown mount");
            run(root, 45, "systemd-umount", apps.toString());
        }
        guard();
        // PID 1 owns this bind so the Docker daemon sees it outside the service's private namespace.
        run(root, 45, "systemd-mount", "--no-ask-password", "--options=bind", source.toString(), apps.toString());
        if (!Files.isSameFile(folder(target), apps)) throw new IOException("Mount not visible");
    }

    public void reconnect() throws IOException {
        State current = state();
        Location active = current.active();
        if (active.generation() == null || connected()) return;
        if (active.system() && current.originalKey() != null && Files.notExists(folder(active))
                && !mounted(apps) && trusted(apps) && current.originalKey().equals(fileKey(apps))) {
            // Power loss immediately before the first rename.
            Files.move(apps, folder(active), StandardCopyOption.ATOMIC_MOVE);
        }
        attach(active, current.previous());
    }

    public static String run(Path cwd, long seconds, String... command) throws IOException {
        Process process = new ProcessBuilder(command).directory(cwd.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            while (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
                if (process.getInputStream().available() > 4096 || System.nanoTime() > deadline)
                    throw new IOException("Drive operation did not complete");
            }
            if (process.exitValue() != 0)
                throw new IOException("Drive operation failed");
            return new String(process.getInputStream().readNBytes(4096)).trim();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } finally {
            process.destroyForcibly();
        }
    }
}
