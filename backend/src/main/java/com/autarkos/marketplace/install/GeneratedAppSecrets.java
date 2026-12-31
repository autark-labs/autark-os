package com.autarkos.marketplace.install;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import com.autarkos.marketplace.model.ApplicationManifest;

/** Validate an orphaned folder without creating or replacing any credentials. */
final class GeneratedAppSecrets {
    static final String FILE = ".autark-secrets.env";

    private GeneratedAppSecrets() {}

    static void verify(ApplicationManifest app, Path root, Object reference) {
        if (!("./" + FILE).equals(reference)) throw unsafe();
        Path file = root.resolve(FILE);
        List<String> names = app.runtime().generatedSecrets().stream().sorted().toList();
        if (names.isEmpty() && Files.notExists(file, NOFOLLOW_LINKS)) return;
        try {
            if (!root.toRealPath().equals(root.toAbsolutePath().normalize()) || names.isEmpty()
                    || ((int) Files.getAttribute(root, "unix:mode", NOFOLLOW_LINKS) & 0022) != 0) throw unsafe();
            // A reused ID or a different publisher must never inherit another app's credentials.
            String header = "# autark-os " + app.id() + " " + app.sourceUrl() + " "
                    + app.runtime().image().split("@", 2)[0];
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) > 4096
                    || !Files.getOwner(file, NOFOLLOW_LINKS).equals(Files.getOwner(root, NOFOLLOW_LINKS))
                    || !Files.getPosixFilePermissions(file, NOFOLLOW_LINKS).equals(PosixFilePermissions.fromString("rw-------"))
                    || !Integer.valueOf(1).equals(Files.getAttribute(file, "unix:nlink", NOFOLLOW_LINKS))) throw unsafe();
            List<String> lines = Files.readAllLines(file, StandardCharsets.US_ASCII);
            if (lines.size() != names.size() + 1 || !header.equals(lines.getFirst())) throw unsafe();
            for (int i = 0; i < names.size(); i++) {
                if (!lines.get(i + 1).matches(names.get(i) + "=[0-9a-f]{96}")) throw unsafe();
            }
        } catch (IOException | java.io.UncheckedIOException | UnsupportedOperationException failure) {
            // Never copy a parser error or the contents of a rejected file into a job.
            throw unsafe();
        }
    }

    private static InstallationException unsafe() {
        return new InstallationException("Cannot safely reuse this app's secrets. Restore the original private "
                + FILE + " file with its app data and check the recipe and file permissions.");
    }
}
