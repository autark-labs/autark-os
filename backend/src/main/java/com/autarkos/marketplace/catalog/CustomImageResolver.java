package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.List;
import java.util.TreeSet;

import com.autarkos.marketplace.catalog.CommunityDefinition.Image;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Anonymous, metadata-only lookup using the same public endpoints as the contributor tool. */
@Component
class CustomImageResolver {
    private static final int LIMIT = 4 * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> INDEX_TYPES = List.of("application/vnd.oci.image.index.v1+json",
            "application/vnd.docker.distribution.manifest.list.v2+json");

    Image resolve(CommunityDefinition draft) throws IOException {
        draft.validateInputs();
        Image image = draft.image();
        String repo = image.repository();
        String version = image.version();
        var platforms = new TreeSet<String>();
        String digest;
        if (image.registry() == null) {
            var tag = get("https://hub.docker.com/v2/repositories/" + repo + "/tags/" + version, null);
            if (!active(tag, "tag_status")) throw new IOException();
            digest = tag.path("digest").asText();
            for (var platform : tag.path("images")) {
                if (active(platform, "status")) addLinux(platform, platforms);
            }
        } else {
            var token = get("https://ghcr.io/token?service=ghcr.io&scope=repository:" + repo + ":pull", null)
                    .path("token").asText();
            if (token.isBlank()) throw new IOException();
            var index = get("https://ghcr.io/v2/" + repo + "/manifests/" + version, token);
            if (!INDEX_TYPES.contains(index.path("mediaType").asText())) throw new IOException();
            digest = index.path("digest").asText();
            for (var manifest : index.path("manifests")) addLinux(manifest.path("platform"), platforms);
        }
        if (!digest.matches("sha256:[a-f0-9]{64}")) throw new IOException();
        return new Image(repo, version, digest, List.copyOf(platforms), image.registry());
    }

    private static boolean active(JsonNode node, String field) {
        return "active".equals(node.path(field).asText("active"));
    }

    private static void addLinux(JsonNode platform, TreeSet<String> platforms) {
        String arch = platform.path("architecture").asText();
        if ("linux".equals(platform.path("os").asText()) && ("amd64".equals(arch) || "arm64".equals(arch))) {
            platforms.add(arch);
        }
    }

    JsonNode get(String url, String token) throws IOException {
        var connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(10000);
        if (token != null) {
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", String.join(", ", INDEX_TYPES));
        }
        try {
            if (connection.getResponseCode() != 200) throw new IOException();
            try (var stream = connection.getInputStream()) {
                byte[] bytes = stream.readNBytes(LIMIT + 1);
                if (bytes.length > LIMIT) throw new IOException();
                var data = JSON.readTree(bytes);
                if (data == null || !data.isObject()) throw new IOException();
                if (token != null) {
                    String digest = "sha256:" + CatalogReview.digest(bytes);
                    if (!digest.equals(connection.getHeaderField("Docker-Content-Digest"))) throw new IOException();
                    ((com.fasterxml.jackson.databind.node.ObjectNode) data).put("digest", digest);
                }
                return data;
            }
        } finally {
            connection.disconnect();
        }
    }
}
