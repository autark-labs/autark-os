package com.autarkos.fileops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.sun.jna.Library;
import com.sun.jna.Native;

/** Publish a complete app generation in one Linux filesystem transaction. */
public final class AtomicAppRestore {
    private static final int AT_FDCWD = -100;
    private static final int RENAME_EXCHANGE = 2;

    private interface LibC extends Library {
        int open(String path, int flags);
        int syncfs(int fd);
        int renameat2(int fromDir, String from, int toDir, String to, int flags);
        int close(int fd);
    }

    private AtomicAppRestore() {}

    public static void checkMounts(Path root) throws IOException {
        String path = root.toAbsolutePath().normalize().toString().replace("\\", "\\134")
                .replace(" ", "\\040").replace("\t", "\\011").replace("\n", "\\012");
        try (var lines = Files.lines(Path.of("/proc/self/mountinfo"))) {
            if (lines.map(line -> line.split(" ", 6)[4]).anyMatch(m -> m.equals(path) || m.startsWith(path + "/"))) {
                throw new IOException("An extra mounted drive prevents safe restore.");
            }
        }
    }

    public static void exchange(Path staged, Path root) throws IOException {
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
