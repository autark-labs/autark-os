package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;

/** Offline snapshots. Only host configuration supplies trust and the expected release. */
record RecipeCatalog(Map<String, String> pins, List<byte[]> definitions, Map<String, Approval> approvals) {
    static final int LIMIT = 12 * 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).build();
    private record Signed(byte[] payload, byte[] signature) {}
    record Index(int schemaVersion, long revision, long expires, List<String> revoked,
                         Map<String, byte[]> definitions) {}

    record Approval(Path file, String digest, long expires) {
        boolean active() {
            return expires == 0 || Instant.now().getEpochSecond() < expires;
        }

        void checkCurrent() {
            try {
                if (active() && digest.equals(CatalogReview.digest(read(file)))) return;
            } catch (IOException | SecurityException ignored) {
                // Report a stable error without exposing the file path.
            }
            throw new IllegalArgumentException("Recipe catalog changed or expired. Refresh the server catalog and review again.");
        }
    }

    static RecipeCatalog load(Environment env) {
        var pins = new HashMap<String, String>();
        var entries = new java.util.ArrayList<byte[]>();
        var approvals = new HashMap<String, Approval>();
        for (boolean custom : List.of(false, true)) {
            String prefix = custom ? "AUTARK_CATALOG_CUSTOM_" : "AUTARK_CATALOG_COMMUNITY_";
            String file = env.getProperty(prefix + "FILE");
            if (file == null || file.isBlank()) continue;
            try {
                var path = Path.of(file);
                byte[] bytes = read(path);
                String digest = CatalogReview.digest(bytes);
                Index index;
                if (custom) {
                    if (!digest.equals(env.getProperty(prefix + "SHA256"))) throw new IllegalArgumentException();
                    index = decode(bytes);
                    if (index.revision() != 1 || index.expires() != 0) throw new IllegalArgumentException();
                } else {
                    index = verify(bytes, env.getRequiredProperty(prefix + "KEY"));
                    if (index.revision() != Long.parseLong(env.getRequiredProperty(prefix + "REVISION"))
                            || index.expires() <= Instant.now().getEpochSecond()) throw new IllegalArgumentException();
                }
                collect(index, custom, new Approval(path, digest, index.expires()), pins, entries, approvals);
            } catch (IOException | GeneralSecurityException | RuntimeException invalid) {
                LoggerFactory.getLogger(RecipeCatalog.class).warn(
                        "{} catalog unavailable. Check the snapshot, trust settings, revision and expiry.",
                        custom ? "Custom" : "Community");
            }
        }
        return new RecipeCatalog(Map.copyOf(pins), List.copyOf(entries), Map.copyOf(approvals));
    }

    static Index verify(byte[] bytes, String publicKey) throws IOException, GeneralSecurityException {
        if (bytes.length > LIMIT) throw new IOException();
        var signed = JSON.readValue(bytes, Signed.class);
        var key = new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey));
        var verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(key));
        verifier.update(signed.payload());
        if (!verifier.verify(signed.signature())) throw new GeneralSecurityException();
        Index index = decode(signed.payload());
        if (index.expires() <= 0 || index.expires() > 253402300799L) throw new IllegalArgumentException();
        return index;
    }

    private static Index decode(byte[] payload) throws IOException {
        Index index = JSON.readValue(payload, Index.class);
        if (index.schemaVersion() != 1 || index.revision() <= 0 || index.definitions().size() > 200
                || index.revoked().size() > 200 || index.revoked().contains(null)
                || new HashSet<>(index.revoked()).size() != index.revoked().size()) throw new IllegalArgumentException();
        return index;
    }

    RecipeCatalog withHosted(Index index, Approval approval) {
        var combined = new HashMap<>(pins);
        var entries = new java.util.ArrayList<>(definitions);
        var sources = new HashMap<>(approvals);
        collect(index, false, approval, combined, entries, sources);
        return new RecipeCatalog(Map.copyOf(combined), List.copyOf(entries), Map.copyOf(sources));
    }

    private static void collect(Index index, boolean custom, Approval approval, Map<String,String> pins,
            List<byte[]> entries, Map<String,Approval> approvals) {
        index.definitions().forEach((id, data) -> {
            if (id.startsWith("custom-") != custom || index.revoked().contains(id)
                    || data == null || data.length > CommunityDefinition.MAX_BYTES) return;
            pins.put(id, CatalogReview.digest(data));
            entries.add(data);
            approvals.put(id, approval);
        });
    }

    static byte[] read(Path path) throws IOException {
        if (!path.isAbsolute() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = stream.readNBytes(LIMIT + 1);
            if (data.length > LIMIT) throw new IOException();
            return data;
        }
    }
}
