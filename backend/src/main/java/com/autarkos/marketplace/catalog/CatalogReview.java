package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;

/** Release-owned evidence for the beta batch. A manifest cannot attest to its own review. */
public record CatalogReview(Evidence evidence, Map<String, String> definitions) {
    public record Evidence(Check startupCheck, Check lastQualification) {}
    public record Check(String architecture, String checkedOn) {}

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
    }

    public boolean matches(String id, byte[] definition) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(definition);
            return HexFormat.of().formatHex(digest).equals(definitions.get(id));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
