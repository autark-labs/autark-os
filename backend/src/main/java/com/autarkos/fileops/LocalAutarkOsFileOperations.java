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
import java.util.zip.ZipEntry;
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
