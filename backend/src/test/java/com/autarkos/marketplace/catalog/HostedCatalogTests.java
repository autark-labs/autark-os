package com.autarkos.marketplace.catalog;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class HostedCatalogTests {
    @TempDir Path directory;
    private final ObjectMapper json = new ObjectMapper();
    private KeyPair signer;
    private String publicKey;
    private byte[] recipe;
    private byte[] response;
    private long expires;

    @BeforeEach
    void setup() throws Exception {
        signer = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        publicKey = Base64.getEncoder().encodeToString(signer.getPublic().getEncoded());
        recipe = new ClassPathResource("community/it-tools.json").getContentAsByteArray();
        expires = Instant.now().plusSeconds(3600).getEpochSecond();
        response = release(1, expires, recipe, List.of());
    }

    private byte[] release(int revision, long expiry, byte[] definition, List<String> revoked) throws Exception {
        byte[] payload = json.writeValueAsBytes(Map.of("schemaVersion", 1, "revision", revision, "expires", expiry,
                "revoked", revoked, "definitions", Map.of("it-tools", definition)));
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(signer.getPrivate());
        signature.update(payload);
        return json.writeValueAsBytes(Map.of("payload", payload, "signature", signature.sign()));
    }

    private MarketplaceCatalogService core() {
        var remote = new HostedCatalog(directory, publicKey, () -> {
            if (response == null) throw new IOException();
            return response;
        });
        return new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator(), "amd64",
                RecipeCatalog.load(new MockEnvironment()), remote);
    }

    @Test
    void ownerPreferenceSurvivesRestartButCannotOverrideServerPolicy() throws Exception {
        var env = new MockEnvironment();
        var properties = new com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(directory.toString());
        var layout = new com.autarkos.marketplace.runtime.RuntimeLayout(properties);
        java.util.function.Supplier<MarketplaceCatalogService> restart = () -> new MarketplaceCatalogService(
                new ManifestYamlReader(), new ManifestValidator(), env, layout);
        var catalog = restart.get();
        assertThat(catalog.sourceStatus().configurable()).isTrue();
        assertThat(catalog.refreshHosted()).isFalse();
        catalog.setCommunityEnabled(true);
        assertThat(restart.get().sourceStatus().state()).isEqualTo("pending");
        env.setProperty("AUTARK_CATALOG_COMMUNITY_ENABLED", "false");
        var managed = restart.get();
        assertThat(managed.sourceStatus().configurable()).isFalse();
        assertThat(managed.sourceStatus().state()).isEqualTo("disabled");
        assertThatThrownBy(() -> managed.setCommunityEnabled(true)).isInstanceOf(IllegalStateException.class);
        catalog.setCommunityEnabled(false);
        assertThat(HostedCatalog.configured(new MockEnvironment(), layout.configRoot())).isNull();
        assertThat(catalog.allowsInstall("homepage")).isTrue();
    }

    @Test
    void requiresOptInAndHonorsExplicitLocalSource() {
        var env = new MockEnvironment();
        assertThat(HostedCatalog.configured(env, directory)).isNull();
        env.setProperty("AUTARK_CATALOG_COMMUNITY_ENABLED", "true");
        assertThat(HostedCatalog.configured(env, directory)).isNotNull();
        env.setProperty("AUTARK_CATALOG_COMMUNITY_FILE", directory.resolve("fixed").toString());
        assertThat(HostedCatalog.configured(env, directory)).isNull();
    }

    @Test
    void startupAndOfflineUseOnlyTheLastSignedUnexpiredRelease() throws Exception {
        var catalog = core();
        assertThat(catalog.allowsInstall("it-tools")).isFalse();
        assertThat(catalog.refreshHosted()).isTrue();
        assertThat(catalog.findById("it-tools").orElseThrow().category()).isEqualTo("Development");
        assertThat(catalog.sourceStatus().state()).isEqualTo("current");
        assertThat(catalog.refreshHosted()).isFalse();
        assertThat(catalog.requireInstall("it-tools").definitionDigest()).isEqualTo(CatalogReview.digest(recipe));
        response = null;
        catalog = core();
        assertThat(catalog.sourceStatus().state()).isEqualTo("cached");
        assertThat(catalog.refreshHosted()).isFalse();
        assertThat(catalog.sourceStatus().state()).isEqualTo("offline");
        assertThat(catalog.allowsInstall("it-tools")).isTrue();
        Files.writeString(directory.resolve("current.snapshot"), "corrupt");
        var changed = catalog;
        assertThatThrownBy(() -> changed.checkRecipe("it-tools")).isInstanceOf(IllegalArgumentException.class);
        assertThat(core().allowsInstall("it-tools")).isFalse();
        assertThat(core().allowsInstall("homepage")).isTrue();
    }

    @Test
    void neverTrustsInvalidExpiredOrReplayedData() throws Exception {
        var catalog = core();
        var first = response;
        var corrupted = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(first);
        corrupted.put("signature", new byte[64]);
        response = json.writeValueAsBytes(corrupted);
        assertThat(catalog.refreshHosted()).isFalse();
        assertThat(catalog.sourceStatus().state()).isEqualTo("rejected");
        assertThat(catalog.allowsInstall("it-tools")).isFalse();
        response = release(2, expires, recipe, List.of());
        assertThat(catalog.refreshHosted()).isTrue();
        var approved = response;
        for (var invalid : List.of(first, release(2, expires + 1, recipe, List.of()), release(3, 1, recipe, List.of()),
                json.writeValueAsBytes(corrupted), new byte[RecipeCatalog.LIMIT + 1])) {
            response = invalid;
            assertThat(catalog.refreshHosted()).isFalse();
            assertThat(catalog.sourceStatus().state()).isEqualTo("rejected");
            assertThat(Files.readAllBytes(directory.resolve("current.snapshot"))).isEqualTo(approved);
        }
        Files.write(directory.resolve("current.snapshot"), release(4, 1, recipe, List.of()));
        catalog = core();
        assertThat(catalog.sourceStatus().state()).isEqualTo("expired");
        assertThat(catalog.allowsInstall("it-tools")).isFalse();
        response = approved;
        assertThat(catalog.refreshHosted()).isFalse();
        assertThat(catalog.allowsInstall("it-tools")).isFalse();
    }

    @Test
    void changesRequireReviewAndWithdrawalSurvivesOfflineRestart() throws Exception {
        var catalog = core();
        assertThat(catalog.refreshHosted()).isTrue();
        var before = catalog.findById("it-tools").orElseThrow();
        var oldPin = catalog.requireInstall("it-tools").definitionDigest();
        var changed = new String(recipe, StandardCharsets.UTF_8)
                .replace("\"port\": 80", "\"port\": 9090")
                .replace("\"folders\": []", "\"folders\": [{\"name\":\"archive\",\"target\":\"/data\"}]")
                .replace("corentinth/it-tools", "sample/tools")
                .getBytes(StandardCharsets.UTF_8);
        response = release(2, expires, changed, List.of());
        assertThat(catalog.refreshHosted()).isTrue();
        var policy = catalog.requireInstall("it-tools");
        assertThat(policy.definitionDigest()).isNotEqualTo(oldPin);
        assertThat(policy.changes()).contains("HTTP port changed from 80 to 9090.",
                "New storage access to archive at /data.").anyMatch(s -> s.contains("sample/tools"));
        assertThat(core().requireInstall("it-tools").changes()).isEqualTo(policy.changes());
        assertThatThrownBy(() -> catalog.communitySnapshot(before)).isInstanceOf(IllegalArgumentException.class);
        response = release(3, expires, changed, List.of("it-tools"));
        assertThat(catalog.refreshHosted()).isTrue();
        assertThat(catalog.findById("it-tools")).isEmpty();
        assertThatThrownBy(() -> catalog.requireInstall("it-tools")).isInstanceOf(RuntimeException.class);
        assertThat(core().allowsInstall("it-tools")).isFalse();
        assertThat(catalog.allowsInstall("homepage")).isTrue();
    }
}
