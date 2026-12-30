package com.autarkos.marketplace.compose;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.crypto.tink.StreamingAead;
import com.google.crypto.tink.subtle.AesGcmHkdfStreaming;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

import static com.autarkos.marketplace.compose.ComposePlan.require;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Streaming encrypted tar. No host paths, Docker labels or instance identities are portable. */
final class ProjectArchive {
    static final long LIMIT = 4L << 30;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final byte[] FORMAT = "Autark Compose v1".getBytes(StandardCharsets.US_ASCII);
    record Contents(String name, String yaml, String env) {
        void checkKeys(Set<String> expected) {
            var found = new HashSet<String>();
            String error = "Generated keys are missing or invalid. Use a complete backup.";
            require(env != null, error);
            for (String line : env.lines().toList()) {
                require(line.matches("AUTARK_GENERATED_[A-Z_][A-Z0-9_]{0,63}=[0-9a-f]{64}")
                        && found.add(line.substring("AUTARK_GENERATED_".length(), line.indexOf('='))), error);
            }
            require(found.equals(expected), error);
        }
    }

    private static StreamingAead encryption(char[] password, byte[] salt) throws GeneralSecurityException {
        var spec = new PBEKeySpec(password, salt, 600000, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return new AesGcmHkdfStreaming(key, "HmacSha256", 32, 1 << 20, 0);
        } finally {
            spec.clearPassword();
        }
    }

    static void write(Path file, char[] password, Contents contents, Map<String, Path> volumes)
            throws IOException, GeneralSecurityException {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        try (var out = Files.newOutputStream(file)) {
            out.write(salt);
            try (var tar = new TarArchiveOutputStream(encryption(password, salt).newEncryptingStream(out, FORMAT))) {
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
                byte[] metadata = JSON.writeValueAsBytes(contents);
                var entry = new TarArchiveEntry("project.json");
                entry.setSize(metadata.length);
                tar.putArchiveEntry(entry);
                tar.write(metadata);
                tar.closeArchiveEntry();
                long remaining = Math.min(LIMIT, Files.getFileStore(file).getUsableSpace() - (512L << 20));
                for (var volume : volumes.entrySet()) {
                    Path root = volume.getValue();
                    try (var walk = Files.walk(root)) {
                        for (var paths = walk.iterator(); paths.hasNext();) {
                            Path path = paths.next();
                            boolean directory = Files.isDirectory(path, NOFOLLOW_LINKS);
                            require(directory || Files.isRegularFile(path, NOFOLLOW_LINKS),
                                    "Saved folders must contain only regular files and directories. Check for links or special files.");
                            String name = volume.getKey() + "/" + root.relativize(path);
                            var item = new TarArchiveEntry(path, name, NOFOLLOW_LINKS);
                            item.setMode((int) Files.getAttribute(path, "unix:mode", NOFOLLOW_LINKS) & 0777);
                            remaining -= item.getSize() + 1024;
                            require(remaining >= 0, "Check free space. Portable backups are limited to 4 GiB.");
                            tar.putArchiveEntry(item);
                            if (!directory) {
                                try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                                    input.transferTo(tar);
                                }
                            }
                            tar.closeArchiveEntry();
                        }
                    }
                }
            }
        }
        require(Files.size(file) <= LIMIT, "Portable backups are limited to 4 GiB.");
    }

    // With no destinations, authenticate and validate every entry before creating any volumes.
    static Contents read(Path file, char[] password, Map<String, Path> destinations)
            throws IOException, GeneralSecurityException {
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] salt = input.readNBytes(16);
            require(salt.length == 16, "Choose a complete encrypted project backup.");
            try (var decrypted = encryption(password, salt).newDecryptingStream(input, FORMAT);
                 var tar = new TarArchiveInputStream(decrypted)) {
                var header = tar.getNextEntry();
                require(header != null && header.isFile() && !header.isSparse() && header.getName().equals("project.json")
                        && header.getSize() <= 262144, "Project settings are missing from this backup.");
                var contents = JSON.readValue(tar.readAllBytes(), Contents.class);
                var plan = ComposePlan.build(contents.name(), contents.yaml(), Map.of(), null, "127.0.0.1", i -> i);
                contents.checkKeys(plan.secrets());
                var roots = new HashSet<String>();
                for (var entry = tar.getNextEntry(); entry != null; entry = tar.getNextEntry()) {
                    String[] parts = entry.getName().split("/", 2);
                    require(parts.length == 2 && plan.volumes().contains(parts[0]) && entry.isCheckSumOK()
                            && (entry.isDirectory() || entry.isFile()) && !entry.isLink() && !entry.isSymbolicLink()
                            && !entry.isSparse() && entry.getSize() >= 0 && entry.getSize() <= LIMIT,
                            "Unexpected file in a saved folder.");
                    Path relative = Path.of(parts[1]);
                    require(!relative.isAbsolute() && relative.equals(relative.normalize()) && !relative.startsWith(".."),
                            "Invalid file path in a saved folder.");
                    if (parts[1].isEmpty()) {
                        require(entry.isDirectory() && roots.add(parts[0]), "Invalid saved folder.");
                    } else {
                        require(roots.contains(parts[0]), "A saved folder is missing.");
                    }
                    if (destinations != null) {
                        Path root = destinations.get(parts[0]);
                        Path target = root.resolve(relative);
                        if (entry.isDirectory()) {
                            if (!target.equals(root)) Files.createDirectory(target);
                        } else {
                            Files.copy(tar, target);
                        }
                        Files.setAttribute(target, "unix:uid", Math.toIntExact(entry.getLongUserId()), NOFOLLOW_LINKS);
                        Files.setAttribute(target, "unix:gid", Math.toIntExact(entry.getLongGroupId()), NOFOLLOW_LINKS);
                        Files.setAttribute(target, "unix:mode", entry.getMode() & 0777, NOFOLLOW_LINKS);
                        Files.setLastModifiedTime(target, entry.getLastModifiedTime());
                    }
                }
                require(roots.equals(plan.volumes()), "A named volume is missing from this backup.");
                // Tar can stop before the authenticated final segment.
                decrypted.transferTo(OutputStream.nullOutputStream());
                return contents;
            }
        }
    }
}
