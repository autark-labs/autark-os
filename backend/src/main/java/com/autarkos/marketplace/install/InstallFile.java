package com.autarkos.marketplace.install;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Publish complete files only. A failed copy must never become a default on the next attempt. */
final class InstallFile {
    @FunctionalInterface
    interface Writer {
        void write(Path staging) throws IOException;
    }

    static void publish(Path target, boolean replace, Writer writer) throws IOException {
        Path staging = Files.createTempFile(target.getParent(), ".install-", ".tmp");
        try {
            writer.write(staging);
            if (replace) {
                Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                // Link creation is atomic and cannot replace a user's file created during the copy.
                Files.createLink(target, staging);
            }
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private InstallFile() {}
}
