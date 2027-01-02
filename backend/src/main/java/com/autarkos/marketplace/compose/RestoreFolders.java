package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import com.autarkos.fileops.AtomicAppRestore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.util.FileSystemUtils;

import static com.autarkos.marketplace.compose.ComposePlan.require;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** SQLite commits the generation. Keep both sides of every exchange until that decision is durable. */
final class RestoreFolders implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROJECT = ""; // Volume names cannot be empty.
    private static final String UNSAFE = "Cannot verify the interrupted restore. Keep both copies and check storage.";
    private record Folder(Path live, Path next) {}
    private record Swap(String directory, long original, long replacement) {}
    private record Intent(String before, String after, Map<String, Swap> folders) {}

    private final ComposeProjects projects;
    private final Path project;
    private final Map<String, Folder> folders = new LinkedHashMap<>();
    private boolean published;
    private boolean completed;
    private boolean leaveForReview;

    RestoreFolders(ComposeProjects projects, Path project) {
        this.projects = projects;
        this.project = project;
    }

    private static Path marker(Path project) {
        return project.resolveSibling("." + project.getFileName() + ".restore.json");
    }

    static boolean pending(Path project) {
        return !Files.notExists(marker(project), NOFOLLOW_LINKS);
    }

    Path stageProject() throws IOException {
        return stage(PROJECT, project);
    }

    Path stage(String name, Path live) throws IOException {
        AtomicAppRestore.checkMounts(live);
        Path next = Files.createTempDirectory(live.getParent(), ".restore-").resolve("next");
        folders.put(name, new Folder(live, next));
        return next;
    }

    private static long inode(Path directory) throws IOException {
        require(Files.isDirectory(directory, NOFOLLOW_LINKS) && directory.toRealPath().equals(directory), UNSAFE);
        return (long) Files.getAttribute(directory, "unix:ino", NOFOLLOW_LINKS);
    }

    private static void flushParent(Path project) throws IOException {
        try (var parent = FileChannel.open(project.getParent(), READ)) {
            parent.force(true);
        }
    }

    void publish(String before, String after) throws IOException {
        var swaps = new LinkedHashMap<String, Swap>();
        for (var entry : folders.entrySet()) {
            var folder = entry.getValue();
            swaps.put(entry.getKey(), new Swap(folder.next().getParent().getFileName().toString(),
                    inode(folder.live()), inode(folder.next())));
        }
        Files.write(marker(project), JSON.writeValueAsBytes(new Intent(before, after, swaps)), CREATE_NEW, WRITE, SYNC);
        flushParent(project);
        published = true;
        for (var folder : folders.values()) AtomicAppRestore.exchange(folder.next(), folder.live());
    }

    // Only called after rechecking ownership and stopped consumers. Never trust a path from disk.
    static void recover(Path project, ComposeProjects.Registration saved, Map<String, Path> volumes,
                        ComposeProjects projects) throws IOException {
        require(Files.isRegularFile(marker(project), NOFOLLOW_LINKS), UNSAFE);
        var intent = JSON.readValue(marker(project).toFile(), Intent.class);
        boolean committed = saved.revision().equals(intent.after());
        require(committed != saved.revision().equals(intent.before()), UNSAFE);
        var live = new LinkedHashMap<>(volumes);
        require(live.keySet().equals(saved.plan().volumes()), UNSAFE);
        live.put(PROJECT, project);
        require(live.keySet().equals(intent.folders().keySet()), UNSAFE);
        var folders = new ArrayList<Folder>();
        var pending = new ArrayList<Folder>();
        for (var entry : live.entrySet()) {
            var swap = intent.folders().get(entry.getKey());
            require(swap.directory().matches("[.]restore-[0-9]+"), UNSAFE);
            Path path = entry.getValue();
            Path next = path.resolveSibling(swap.directory()).resolve("next");
            long current = inode(path);
            long staged = inode(next);
            boolean replaced = current == swap.replacement() && staged == swap.original();
            require(replaced || current == swap.original() && staged == swap.replacement(), UNSAFE);
            AtomicAppRestore.checkMounts(path);
            AtomicAppRestore.checkMounts(next.getParent());
            var folder = new Folder(path, next);
            folders.add(folder);
            if (replaced != committed) pending.add(folder);
        }
        // An interruption here is idempotent. The next startup checks each pair again.
        for (var folder : pending) AtomicAppRestore.exchange(folder.next(), folder.live());
        projects.verifyFiles(saved);
        finish(project, folders);
    }

    private static void finish(Path project, Collection<Folder> folders) throws IOException {
        Files.delete(marker(project));
        flushParent(project);
        discard(folders);
    }

    private static void discard(Collection<Folder> folders) throws IOException {
        for (var folder : folders) FileSystemUtils.deleteRecursively(folder.next().getParent());
    }

    void commit() {
        completed = true;
    }

    void leaveForReview() {
        leaveForReview = true;
    }

    @Override public void close() throws IOException {
        if (leaveForReview) return;
        if (completed) finish(project, folders.values());
        else if (published) projects.recoverRestore(project.getFileName().toString());
        else if (!pending(project)) discard(folders.values());
    }
}
