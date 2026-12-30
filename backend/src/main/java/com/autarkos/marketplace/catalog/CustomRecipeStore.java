package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;

/** Each private recipe has a separate immutable approval. Only the owner action moves it between states. */
final class CustomRecipeStore {
    record Entry(String pin, CommunityDefinition definition, boolean approved) {}
    private final Path directory;
    private final String host;
    private final Map<String, Entry> entries = new HashMap<>();
    private final Map<String, byte[]> definitions = new HashMap<>();
    private boolean unavailable;

    CustomRecipeStore(Path root, String host) {
        this.directory = root.resolve("custom-recipes");
        this.host = host;
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            checkDirectory();
            try (var files = Files.list(directory)) {
                for (var file : files.filter(p -> p.getFileName().toString().matches("[a-f0-9]{64}[.](approved|revoked)")).toList()) {
                    String name = file.getFileName().toString();
                    String pin = name.substring(0, 64);
                    if (Files.size(file) > CommunityDefinition.MAX_BYTES) throw new IOException();
                    var bytes = RecipeCatalog.read(file);
                    Entry entry = checked(pin, bytes, name.endsWith(".approved"));
                    if (entries.size() >= 200 || entries.putIfAbsent(entry.definition.id(), entry) != null) throw new IOException();
                    definitions.put(entry.definition.id(), bytes);
                }
            }
        } catch (IOException | RuntimeException error) {
            unavailable = true;
            entries.clear();
            definitions.clear();
            LoggerFactory.getLogger(CustomRecipeStore.class).warn("Private recipes unavailable. Check owner files and approved digests.");
        }
    }

    private Entry checked(String pin, byte[] bytes, boolean approved) {
        var app = CommunityDefinition.parse(bytes);
        if (!app.id().startsWith("custom-") || !app.image().architectures().contains(host)
                || !pin.equals(CatalogReview.digest(bytes))) throw new IllegalArgumentException();
        return new Entry(pin, app, approved);
    }

    private Path file(String pin, boolean approved) {
        return directory.resolve(pin + (approved ? ".approved" : ".revoked"));
    }

    private void checkDirectory() throws IOException {
        if (unavailable || !directory.toRealPath().equals(directory)) throw new IOException();
    }

    List<Entry> entries() throws IOException {
        if (unavailable) throw new IOException();
        return entries.values().stream().sorted(java.util.Comparator.comparing(e -> e.definition.name())).toList();
    }

    Entry save(byte[] bytes) throws IOException {
        var entry = checked(CatalogReview.digest(bytes), bytes, true);
        String id = entry.definition.id();
        if (entries.size() >= 200 || entries.containsKey(id)) throw new IllegalArgumentException();
        Path root = Files.createDirectories(directory.getParent());
        if (!root.toRealPath().equals(root)) throw new IOException();
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(directory);
        checkDirectory();
        var target = file(entry.pin, true);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        var staging = Files.createTempFile(directory, ".owner-", ".tmp");
        try {
            Files.write(staging, bytes);
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(staging);
        }
        entries.put(id, entry);
        definitions.put(id, bytes.clone());
        return entry;
    }

    Entry change(String id, String pin, boolean approved) throws IOException {
        var entry = entries.get(id);
        if (entry == null || !entry.pin.equals(pin) || entry.approved == approved) throw new IllegalArgumentException();
        checkDirectory();
        var current = file(entry.pin, entry.approved);
        var target = file(entry.pin, approved);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                || !entry.pin.equals(CatalogReview.digest(RecipeCatalog.read(current)))) throw new IOException();
        Files.move(current, target, StandardCopyOption.ATOMIC_MOVE);
        var next = new Entry(entry.pin, entry.definition, approved);
        entries.put(id, next);
        return next;
    }

    RecipeCatalog combine(RecipeCatalog local) {
        var pins = new HashMap<>(local.pins());
        var candidates = new ArrayList<>(local.definitions());
        var approvals = new HashMap<>(local.approvals());
        entries.forEach((id, entry) -> {
            if (!entry.approved || pins.containsKey(id)) return;
            pins.put(id, entry.pin);
            candidates.add(definitions.get(id));
            approvals.put(id, new RecipeCatalog.Approval(file(entry.pin, true), entry.pin, 0));
        });
        return new RecipeCatalog(Map.copyOf(pins), List.copyOf(candidates), Map.copyOf(approvals));
    }
}
