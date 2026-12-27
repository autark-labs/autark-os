package com.autarkos.fileops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.file.SimpleFileVisitor;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicLong;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.springframework.stereotype.Component;

@Component
public class LocalAutarkOsFileOperations {

    public long createPrefixedArchive(Map<String, Path> sources, Path destination) throws IOException {
        return zipStrict(sources, destination);
    }

    public void clearDirectoryContents(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            List<Path> sorted = paths.sorted(Comparator.reverseOrder()).toList();
            for (Path path : sorted) {
                if (!path.equals(directory)) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    public void deleteBackup(Path backupPath) throws IOException {
        Files.deleteIfExists(backupPath);
    }

    public void restoreAppData(Path archive, String scope, String appId, Path destination) throws IOException {
        restoreAppData(archive, scope, appId, destination, null, null);
    }

    void restoreAppData(Path archive, String scope, String appId, Path destination,
                        java.util.Set<String> expectedFolders, String jobId) throws IOException {
        Path root = destination.toAbsolutePath().normalize();
        if (root.getParent() == null || Files.isSymbolicLink(root)) throw new IOException("Invalid restore destination.");
        var metadata = ArchiveFilesystemMetadata.forRestore(ArchiveFilesystemMetadata.read(archive), scope, appId);
        var folders = ArchiveFilesystemMetadata.requireFolders(metadata, expectedFolders);
        if (expectedFolders != null && !Files.isDirectory(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The managed app folder is missing. Check Storage before restoring.");
        }
        Files.createDirectories(root);
        Path work = AtomicAppRestore.begin(root, jobId);
        try {
            Path staged = Files.copy(root, AtomicAppRestore.generation(work, jobId), StandardCopyOption.COPY_ATTRIBUTES);
            extractAppArchive(archive, scope, appId, staged, metadata);
            applyFilesystemMetadata(staged, metadata);
            AtomicAppRestore.preserve(root, staged, folders);
            AtomicAppRestore.exchange(staged, root);
        } finally {
            deleteRecursively(work);
        }
    }

    void discardInterruptedRestore(Path root, String jobId) throws IOException {
        var work = AtomicAppRestore.workspace(root, jobId);
        if (Files.notExists(work, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(work, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                || !Files.getOwner(work).equals(Files.getOwner(root.getParent()))) {
            throw new IOException("Cannot confirm restore workspace ownership.");
        }
        try (var children = Files.list(work)) {
            if (children.anyMatch(path -> !path.equals(AtomicAppRestore.generation(work, jobId))
                    || !Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))) {
                throw new IOException("Unexpected contents in restore workspace.");
            }
        }
        AtomicAppRestore.checkMounts(work);
        deleteRecursively(work);
    }

    private void extractAppArchive(Path archive, String scope, String appId, Path destination, List<ArchiveFilesystemMetadata.Entry> metadata) throws IOException {
        java.util.Set<String> expected = metadata.stream().map(ArchiveFilesystemMetadata.Entry::path).collect(java.util.stream.Collectors.toSet());
        java.util.Set<String> extracted = new java.util.HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (ArchiveFilesystemMetadata.ENTRY_NAME.equals(name)) {
                    zip.closeEntry();
                    continue;
                }
                if ("full".equals(scope)) {
                    String prefix = appId + "/";
                    if (!name.startsWith(prefix)) {
                        zip.closeEntry();
                        continue;
                    }
                    name = name.substring(prefix.length());
                }
                if (name.isBlank()) {
                    zip.closeEntry();
                    continue;
                }
                Path target = destination.resolve(name).normalize();
                if (!target.startsWith(destination)) {
                    throw new IOException("Restore point contains an unsafe file path.");
                }
                String metadataName = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
                if (!expected.contains(metadataName)) {
                    throw new IOException("Restore point contents do not match filesystem metadata.");
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                extracted.add(metadataName);
                zip.closeEntry();
            }
        }
        if (!extracted.equals(expected)) {
            throw new IOException("Restore point contents do not match filesystem metadata.");
        }
    }

    private void applyFilesystemMetadata(Path destination, List<ArchiveFilesystemMetadata.Entry> metadata) throws IOException {
        for (ArchiveFilesystemMetadata.Entry entry : metadata.stream().filter(entry -> "file".equals(entry.type())).toList()) {
            applyFilesystemMetadata(destination.resolve(entry.path()), entry);
        }
        // Extract ordinary files first. No ZIP entry is ever written through a link.
        for (var entry : metadata) {
            if (!"link".equals(entry.type())) continue;
            var link = destination.resolve(entry.path());
            var noFollow = java.nio.file.LinkOption.NOFOLLOW_LINKS;
            if (!Files.isRegularFile(link, noFollow) || Files.size(link) != 0) {
                throw new IOException("Invalid file link in backup.");
            }
            Files.delete(link);
            Files.createSymbolicLink(link, Path.of(entry.target()));
            Files.setAttribute(link, "unix:uid", (int) entry.uid(), noFollow);
            Files.setAttribute(link, "unix:gid", (int) entry.gid(), noFollow);
        }
        for (ArchiveFilesystemMetadata.Entry entry : metadata.stream().filter(entry -> "directory".equals(entry.type())).toList()) {
            applyFilesystemMetadata(destination.resolve(entry.path()), entry);
        }
    }

    private void applyFilesystemMetadata(Path path, ArchiveFilesystemMetadata.Entry entry) throws IOException {
        long currentUid = ((Number) Files.getAttribute(path, "unix:uid")).longValue();
        long currentGid = ((Number) Files.getAttribute(path, "unix:gid")).longValue();
        if (currentUid != entry.uid()) {
            Files.setAttribute(path, "unix:uid", (int) entry.uid());
        }
        if (currentGid != entry.gid()) {
            Files.setAttribute(path, "unix:gid", (int) entry.gid());
        }
        Files.setPosixFilePermissions(path, ArchiveFilesystemMetadata.permissions(entry.mode()));
    }

    private void deleteRecursively(Path directory) throws IOException {
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
            @Override
            public java.nio.file.FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                Files.delete(dir);
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
    }

    private long zipStrict(Map<String, Path> sources, Path destination) throws IOException {
        AtomicLong writtenBytes = new AtomicLong();
        Path parent = destination.toAbsolutePath().normalize().getParent();
        if (parent == null) {
            throw new IOException("Backup destination has no parent folder.");
        }
        Path staging = Files.createTempFile(parent, "." + destination.getFileName() + "-", ".tmp");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(staging))) {
                List<ArchiveFilesystemMetadata.Entry> metadata = new java.util.ArrayList<>();
                for (Map.Entry<String, Path> source : sources.entrySet()) {
                    writeDirectoryStrict(zip, source.getValue(), source.getKey(), writtenBytes);
                    metadata.addAll(ArchiveFilesystemMetadata.capture(source.getValue(), source.getKey()));
                }
                ArchiveFilesystemMetadata.write(zip, metadata);
            }
            moveArchive(staging, destination);
        } finally {
            Files.deleteIfExists(staging);
        }
        long archiveSize = Files.size(destination);
        return archiveSize > 0 ? archiveSize : writtenBytes.get();
    }

    private void moveArchive(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void writeDirectoryStrict(ZipOutputStream zip, Path source, String prefix, AtomicLong writtenBytes) throws IOException {
        if (prefix != null && !prefix.isBlank()) {
            zip.putNextEntry(new ZipEntry(prefix.replace(source.getFileSystem().getSeparator(), "/") + "/"));
            zip.closeEntry();
        }
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public java.nio.file.FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) throws IOException {
                if (!Files.isReadable(directory)) {
                    throw new java.nio.file.AccessDeniedException(directory.toString());
                }
                if (!directory.equals(source)) {
                    Path relative = source.relativize(directory);
                    String entryName = prefix == null || prefix.isBlank() ? relative.toString() : prefix + "/" + relative;
                    zip.putNextEntry(new ZipEntry(entryName.replace(directory.getFileSystem().getSeparator(), "/") + "/"));
                    zip.closeEntry();
                }
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isSymbolicLink() && !attrs.isRegularFile()) {
                    throw new IOException("Backups cannot include unsupported file type: " + source.relativize(file));
                }
                if (!attrs.isSymbolicLink() && !Files.isReadable(file)) {
                    throw new java.nio.file.AccessDeniedException(file.toString());
                }
                Path relative = source.relativize(file);
                String entryName = prefix == null || prefix.isBlank() ? relative.toString() : prefix + "/" + relative;
                var entry = new ZipEntry(entryName).setLastModifiedTime(attrs.lastModifiedTime());
                // Standard ZIP timestamps lose subsecond precision. Older backups lack this marker.
                entry.setComment("mtime-ns=" + attrs.lastModifiedTime().to(java.util.concurrent.TimeUnit.NANOSECONDS));
                zip.putNextEntry(entry);
                // Link targets are validated in metadata. Never read through a link.
                long copied = 0;
                if (!attrs.isSymbolicLink()) {
                    try (var input = Files.newInputStream(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        copied = input.transferTo(zip);
                    }
                }
                writtenBytes.addAndGet(copied);
                zip.closeEntry();
                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult visitFileFailed(Path file, IOException exception) throws IOException {
                throw exception;
            }
        });
    }
}
