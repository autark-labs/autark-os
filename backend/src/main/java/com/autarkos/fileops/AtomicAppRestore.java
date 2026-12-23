package com.autarkos.fileops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import com.sun.jna.Library;
import com.sun.jna.Native;

/** Publish a complete app generation in one Linux filesystem transaction. */
final class AtomicAppRestore {
    private static final int AT_FDCWD = -100;
    private static final int RENAME_EXCHANGE = 2;

    private interface LibC extends Library {
        int open(String path, int flags);
        int syncfs(int fd);
        int renameat2(int fromDir, String from, int toDir, String to, int flags);
        int close(int fd);
    }

    private AtomicAppRestore() {}

    static Path workspace(Path root, String jobId) throws IOException {
        if (!jobId.matches("job_(once_)?[a-f0-9]{32}")) throw new IOException("Invalid restore job.");
        return root.resolveSibling(".autark-restore-" + root.getFileName() + "-" + jobId);
    }

    static Path generation(Path work, String jobId) {
        return work.resolve(jobId == null ? "generation" : "generation-" + jobId);
    }

    static Path begin(Path root, String jobId) throws IOException {
        var permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
        return jobId == null ? Files.createTempDirectory(root.getParent(), ".autark-restore-", permissions)
                : Files.createDirectory(workspace(root, jobId), permissions);
    }

    // Keep the installed release, ownership markers and non-backup settings in both
    // generations. Link files only after extraction, so ZIP writes cannot affect them.
    static void preserve(Path root, Path staged, Set<String> folders) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("App folder is unavailable.");
        checkMounts(root);
        try (var children = Files.list(root)) {
            for (Path child : children.toList()) {
                if (!folders.contains(child.getFileName().toString())) {
                    linkTree(child, staged.resolve(child.getFileName()));
                }
            }
        }
    }

    private static void linkTree(Path source, Path target) throws IOException {
        if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            Files.createLink(target, source);
        } else if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
            try (var children = Files.list(source)) {
                for (var child : children.toList()) linkTree(child, target.resolve(child.getFileName()));
            }
        } else {
            throw new IOException("An unmanaged link or special file prevents safe restore.");
        }
    }

    static void checkMounts(Path root) throws IOException {
        String path = root.toAbsolutePath().normalize().toString().replace("\\", "\\134")
                .replace(" ", "\\040").replace("\t", "\\011").replace("\n", "\\012");
        try (var lines = Files.lines(Path.of("/proc/self/mountinfo"))) {
            if (lines.map(line -> line.split(" ", 6)[4]).anyMatch(m -> m.equals(path) || m.startsWith(path + "/"))) {
                throw new IOException("An extra mounted drive prevents safe restore.");
            }
        }
    }

    static void exchange(Path staged, Path root) throws IOException {
        try {
            var libc = Native.load("c", LibC.class);
            int fd = libc.open(root.getParent().toString(), 0);
            if (fd < 0) throw new IOException("Cannot open the app drive for restore.");
            try {
                // Flush file contents and directory entries before making any of them live.
                if (libc.syncfs(fd) != 0) throw new IOException("Could not save staged data to the app drive.");
                if (libc.renameat2(AT_FDCWD, staged.toString(), AT_FDCWD, root.toString(), RENAME_EXCHANGE) != 0) {
                    throw new IOException("The app drive could not switch all folders together. Check the drive before retrying.");
                }
                if (libc.syncfs(fd) != 0) throw new IOException("Could not confirm the restored data on the app drive.");
            } finally {
                libc.close(fd);
            }
        } catch (LinkageError unavailable) {
            throw new IOException("This system cannot safely switch all app folders together.", unavailable);
        }
    }
}
