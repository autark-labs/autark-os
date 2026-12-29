package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.autarkos.marketplace.model.ApplicationManifest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;

/** Release-owned evidence for the beta batch. A manifest cannot attest to its own review. */
public record CatalogReview(Evidence evidence, Map<String, String> definitions, Map<String, List<Qualification>> qualifications) {
    public record Evidence(Check startupCheck, Check lastQualification) {}
    public record Check(String architecture, String checkedOn) {}

    public record Qualification(String version, String architecture, String checkedOn, String owner, String definitionDigest,
            boolean firstUse, boolean restart, boolean removalKeepsData, boolean access, boolean backup, boolean populatedRestore) {
        boolean verified() {
            return firstUse && restart && removalKeepsData && access && backup && populatedRestore
                    && owner != null && !owner.isBlank();
        }
    }

    public static final CatalogReview CURRENT = load();

    private static CatalogReview load() {
        try (var input = new ClassPathResource("catalog/reviewed-definitions.json").getInputStream()) {
            return new ObjectMapper().readValue(input, CatalogReview.class);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load the catalog review", error);
        }
    }

    public CatalogReview {
        definitions = Map.copyOf(definitions);
        qualifications = qualifications == null ? Map.of() : Map.copyOf(qualifications);
    }

    public boolean matches(String id, byte[] definition) {
        return digest(definition).equals(definitions.get(id));
    }

    Qualification qualification(ApplicationManifest app, String host) {
        // The reader attaches evidence only on an exact definition digest match.
        if (app.review() == null || !definitions.containsKey(app.id())) return null;
        return qualifications.getOrDefault(app.id(), List.of()).stream()
                .filter(q -> app.version().equals(q.version()) && host.equals(q.architecture())
                        && definitions.get(app.id()).equals(q.definitionDigest())
                        && q.checkedOn() != null && !q.checkedOn().isBlank())
                .findFirst().orElse(null);
    }

    static String digest(byte[] definition) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(definition);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
