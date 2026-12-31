package com.autarkos.marketplace.compose;

import java.io.*;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.file.*;
import java.util.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

import static com.autarkos.marketplace.compose.ComposePlan.require;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

// Private local copy. Only the index is returned to the browser.
final class ProjectArchive {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long RESERVE = 512L << 20;

    record Contents(String projectId, String name, String yaml, String env, boolean ownerManaged) {
        void checkKeys(Set<String> expected) {
            var found = new HashSet<String>();
            String error = "Generated keys are missing or invalid. Check the app settings or choose another copy.";
            require(env != null, error);
            for (String line : env.lines().toList()) {
                require(line.matches("AUTARK_GENERATED_[A-Z_][A-Z0-9_]{0,63}=[0-9a-f]{64}")
                        && found.add(line.substring("AUTARK_GENERATED_".length(), line.indexOf('='))), error);
            }
            require(found.equals(expected), error);
        }
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String write(Path file, Contents contents, Map<String, Path> volumes) throws IOException {
        var hash = digest();
        try (var out = new DigestOutputStream(new BufferedOutputStream(Files.newOutputStream(file)), hash);
             var tar = new TarArchiveOutputStream(out)) {
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            byte[] metadata = JSON.writeValueAsBytes(contents);
            var entry = new TarArchiveEntry("project.json");
            entry.setSize(metadata.length);
            tar.putArchiveEntry(entry);
            tar.write(metadata);
            tar.closeArchiveEntry();
            long remaining = Files.getFileStore(file).getUsableSpace() - RESERVE;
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
                        require(remaining >= 0, "Free space on the backup drive and retry.");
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
        return HexFormat.of().formatHex(hash.digest());
    }

    static Contents read(Path file, String checksum, Map<String, Path> destinations) throws IOException {
        var hash = digest();
        try (var input = new DigestInputStream(new BufferedInputStream(Files.newInputStream(file, NOFOLLOW_LINKS)), hash);
             var tar = new TarArchiveInputStream(input)) {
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
                        && !entry.isSparse() && entry.getSize() >= 0,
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
            input.transferTo(OutputStream.nullOutputStream());
            require(checksum.equals(HexFormat.of().formatHex(hash.digest())), "This backup is damaged. Choose another copy.");
            return contents;
        }
    }
}
