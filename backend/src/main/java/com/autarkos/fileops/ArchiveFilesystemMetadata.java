package com.autarkos.fileops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Persist POSIX metadata for rescue ZIPs made before orphan folder cleanup. */
public final class ArchiveFilesystemMetadata {

    public static final String ENTRY_NAME = ".autark-os-filesystem.json";
    private static final int SCHEMA_VERSION = 1;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private ArchiveFilesystemMetadata() {
    }

    public static List<Entry> capture(Path source, String prefix) throws IOException {
        if (!Files.isDirectory(source, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Backup source is not a directory: " + source);
        }
        List<Entry> entries = new ArrayList<>();
        if (prefix != null && !prefix.isBlank()) {
            entries.add(entry(source, prefix, "directory"));
        }
        try (var paths = Files.walk(source)) {
            for (Path path : paths.sorted(Comparator.naturalOrder()).toList()) {
                if (path.equals(source)) {
                    continue;
                }
                String relative = source.relativize(path).toString().replace(path.getFileSystem().getSeparator(), "/");
                String archivePath = prefix == null || prefix.isBlank() ? relative : prefix + "/" + relative;
                if (Files.isSymbolicLink(path)) {
                    Path target = Files.readSymbolicLink(path);
                    if (!safeSibling(target.toString())) {
                        throw new IOException("Backups cannot include symbolic links outside their folder.");
                    }
                    entries.add(new Entry(archivePath, "link", 0, unixNumber(path, "uid"), unixNumber(path, "gid"), target.toString()));
                } else if (Files.isDirectory(path)) {
                    entries.add(entry(path, archivePath, "directory"));
                } else if (Files.isRegularFile(path)) {
                    entries.add(entry(path, archivePath, "file"));
                } else {
                    throw new IOException("Backups cannot include unsupported file type: " + source.relativize(path));
                }
            }
        }
        validate(entries);
        return entries;
    }

    public static void write(ZipOutputStream zip, List<Entry> entries) throws IOException {
        zip.putNextEntry(new ZipEntry(ENTRY_NAME));
        zip.write(OBJECT_MAPPER.writeValueAsBytes(new Document(entries.stream().anyMatch(e -> "link".equals(e.type())) ? 2 : SCHEMA_VERSION, List.copyOf(entries))));
        zip.closeEntry();
    }

    private static Entry entry(Path path, String archivePath, String type) throws IOException {
        int mode = 0;
        for (PosixFilePermission permission : Files.getPosixFilePermissions(path)) {
            mode |= switch (permission) {
                case OWNER_READ -> 0400;
                case OWNER_WRITE -> 0200;
                case OWNER_EXECUTE -> 0100;
                case GROUP_READ -> 0040;
                case GROUP_WRITE -> 0020;
                case GROUP_EXECUTE -> 0010;
                case OTHERS_READ -> 0004;
                case OTHERS_WRITE -> 0002;
                case OTHERS_EXECUTE -> 0001;
            };
        }
        return new Entry(archivePath, type, mode, unixNumber(path, "uid"), unixNumber(path, "gid"), null);
    }

    private static long unixNumber(Path path, String attribute) throws IOException {
        Object value = Files.getAttribute(path, "unix:" + attribute, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        if (!(value instanceof Number number)) {
            throw new IOException("Backup filesystem does not expose numeric " + attribute + " values.");
        }
        return number.longValue();
    }

    private static boolean safeSibling(String target) {
        return target != null && !target.isBlank() && !target.equals(".") && !target.equals("..")
                && !target.contains("/") && !target.contains("\\") && !target.contains("\0");
    }

    private static void validate(List<Entry> entries) throws IOException {
        var entriesByPath = new java.util.HashMap<String, Entry>();
        for (Entry entry : entries) {
            if (entry == null || entry.path() == null || entry.path().isBlank()
                    || entry.path().startsWith("/") || entry.path().contains("\\")
                    || java.util.Arrays.stream(entry.path().split("/")).anyMatch(part -> part.isBlank() || ".".equals(part) || "..".equals(part))
                    || !("file".equals(entry.type()) || "directory".equals(entry.type()) || "link".equals(entry.type()))
                    || ("link".equals(entry.type()) != (entry.target() != null))
                    || entry.mode() < 0 || entry.mode() > 0777 || entry.uid() < 0 || entry.gid() < 0
                    || entriesByPath.put(entry.path(), entry) != null) {
                throw new IOException("Backup archive has invalid filesystem metadata.");
            }
        }
        // Validate the whole chain against the archived names, never the host filesystem.
        for (Entry entry : entries) {
            if (!"link".equals(entry.type())) continue;
            Entry current = entry;
            for (int depth = 0; depth < 8 && current != null && "link".equals(current.type()); depth++) {
                if (!safeSibling(current.target()) || !current.path().contains("/")) {
                    throw new IOException("Backup symbolic links must stay in their own folder.");
                }
                current = entriesByPath.get(Path.of(current.path()).resolveSibling(current.target()).toString());
            }
            if (current == null || !"file".equals(current.type())) {
                throw new IOException("Backup symbolic links must end at a regular file in the same folder.");
            }
        }
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record Entry(String path, String type, int mode, long uid, long gid, String target) {
    }

    private record Document(int schemaVersion, List<Entry> entries) {
    }
}
