package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.autarkos.fileops.AtomicAppRestore;
import org.springframework.util.FileSystemUtils;

/** Keep the old folders until every volume and the project settings have switched successfully. */
final class RestoreFolders implements AutoCloseable {
    private record Swap(Path live, Path next, Object original) {}
    private final List<Swap> folders = new ArrayList<>();
    private boolean committed;

    Path stage(Path live) throws IOException {
        AtomicAppRestore.checkMounts(live);
        Object original = Files.getAttribute(live, "unix:ino");
        Path next = Files.createTempDirectory(live.getParent(), ".restore-").resolve("next");
        folders.add(new Swap(live, next, original));
        return next;
    }

    void publish() throws IOException {
        for (var folder : folders) AtomicAppRestore.exchange(folder.next(), folder.live());
    }

    void commit() {
        committed = true;
    }

    @Override public void close() throws IOException {
        if (!committed) {
            for (var folder : folders.reversed()) {
                // An exchange can succeed and then fail while flushing the drive.
                if (!folder.original().equals(Files.getAttribute(folder.live(), "unix:ino"))) {
                    AtomicAppRestore.exchange(folder.next(), folder.live());
                }
            }
        }
        for (var folder : folders) FileSystemUtils.deleteRecursively(folder.next().getParent());
    }
}
