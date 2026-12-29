package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import org.springframework.core.env.Environment;

/** A release is a complete replacement. Only signed bytes are ever reused after a restart. */
final class HostedCatalog {
    static final String KEY = "MCowBQYDK2VwAyEA6L/62hdZ9XMKcsFEh6HhhiSs3AQ8F+KCuOkf4NQW058=";
    private static final URI LATEST = URI.create(
            "https://github.com/autark-labs/community-catalog/releases/latest/download/community.snapshot");
    private static final Set<String> HOSTS = Set.of("github.com", "release-assets.githubusercontent.com");

    @FunctionalInterface
    interface Download { byte[] fetch() throws IOException; }

    private final Path current;
    private final Path previous;
    private final String key;
    private final Download source;
    private volatile RecipeCatalog.Index accepted;
    private RecipeCatalog.Index prior;
    private String digest;
    private volatile String state = "pending";
    private volatile Instant lastChecked;

    static Path preference(Environment env, Path configRoot) {
        if (env.containsProperty("AUTARK_CATALOG_COMMUNITY_ENABLED")
                || !env.getProperty("AUTARK_CATALOG_COMMUNITY_FILE", "").isBlank()) return null;
        return configRoot.resolve("community-catalog.enabled");
    }

    static HostedCatalog configured(Environment env, Path configRoot) {
        // An explicitly selected offline snapshot always takes precedence.
        if (!env.getProperty("AUTARK_CATALOG_COMMUNITY_FILE", "").isBlank()) return null;
        var preference = preference(env, configRoot);
        boolean enabled = preference == null ? "true".equalsIgnoreCase(env.getProperty("AUTARK_CATALOG_COMMUNITY_ENABLED"))
                : Files.isRegularFile(preference, LinkOption.NOFOLLOW_LINKS);
        return enabled ? hosted(configRoot) : null;
    }

    static HostedCatalog hosted(Path configRoot) {
        return new HostedCatalog(configRoot.resolve("community-catalog"), KEY, HostedCatalog::download);
    }

    HostedCatalog(Path directory, String key, Download source) {
        this.key = key;
        this.source = source;
        this.current = directory.resolve("current.snapshot");
        this.previous = directory.resolve("previous.snapshot");
        if (Files.notExists(current, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            var bytes = RecipeCatalog.read(current);
            accepted = RecipeCatalog.verify(bytes, key);
            digest = CatalogReview.digest(bytes);
            state = "cached";
        } catch (IOException | GeneralSecurityException | RuntimeException invalid) {
            state = "rejected";
            return;
        }
        try {
            var candidate = RecipeCatalog.verify(RecipeCatalog.read(previous), key);
            if (candidate.revision() < accepted.revision()) prior = candidate;
        } catch (IOException | GeneralSecurityException | RuntimeException ignored) {
            // A first release has no earlier permission baseline.
        }
    }

    MarketplaceCatalogService.SourceStatus status(boolean configurable) {
        boolean expired = accepted != null && accepted.expires() <= Instant.now().getEpochSecond();
        return new MarketplaceCatalogService.SourceStatus(expired ? "expired" : state,
                accepted == null ? null : accepted.revision(), lastChecked,
                accepted == null ? null : Instant.ofEpochSecond(accepted.expires()), configurable);
    }

    RecipeCatalog combine(RecipeCatalog local) {
        return accepted == null ? local : local.withHosted(accepted,
                new RecipeCatalog.Approval(current, digest, accepted.expires()));
    }

    Map<String, byte[]> baseline() {
        return prior == null ? Map.of() : prior.definitions();
    }

    boolean refresh() {
        byte[] bytes;
        try {
            bytes = source.fetch();
        } catch (IOException | IllegalArgumentException unavailable) {
            state = "offline";
            return false;
        }
        try {
            var next = RecipeCatalog.verify(bytes, key);
            String nextDigest = CatalogReview.digest(bytes);
            if (next.expires() <= Instant.now().getEpochSecond()
                    || accepted != null && (next.revision() < accepted.revision()
                    || next.revision() == accepted.revision() && !nextDigest.equals(digest))) {
                state = "rejected";
                return false;
            }
            boolean changed = !nextDigest.equals(digest);
            if (changed || !intact()) {
                if (accepted != null && changed && intact()) publish(previous, RecipeCatalog.read(current));
                publish(current, bytes);
                if (changed) prior = accepted;
                accepted = next;
                digest = nextDigest;
            }
            state = "current";
            lastChecked = Instant.now();
            return changed;
        } catch (IOException | GeneralSecurityException | RuntimeException invalid) {
            state = "rejected";
            return false;
        }
    }

    private boolean intact() {
        try {
            return CatalogReview.digest(RecipeCatalog.read(current)).equals(digest);
        } catch (IOException missing) {
            return false;
        }
    }

    private static void publish(Path file, byte[] bytes) throws IOException {
        Path dir = Files.createDirectories(file.getParent());
        if (!dir.toRealPath().equals(dir)) throw new IOException();
        var staging = Files.createTempFile(dir, ".download-", ".tmp");
        try {
            Files.write(staging, bytes);
            Files.move(staging, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    static byte[] download() throws IOException {
        URI target = LATEST;
        for (int hop = 0; hop < 4; hop++) {
            if (!"https".equals(target.getScheme()) || target.getHost() == null || !HOSTS.contains(target.getHost())
                    || target.getUserInfo() != null || target.getPort() != -1) throw new IOException();
            var connection = (HttpURLConnection) target.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            try {
                int status = connection.getResponseCode();
                if (status == 302 || status == 301 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException();
                    target = target.resolve(location);
                    continue;
                }
                if (status != 200 || connection.getContentLengthLong() > RecipeCatalog.LIMIT) throw new IOException();
                try (var stream = connection.getInputStream()) {
                    return stream.readNBytes(RecipeCatalog.LIMIT + 1);
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException();
    }
}
