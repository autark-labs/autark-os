package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import com.autarkos.system.SystemCommandRunner;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Advisory metadata only. Never pull layers, run the image or return registry diagnostics. */
record ImagePlatform(String host, String status) {
    private static final ObjectMapper JSON = new ObjectMapper();

    static String hostArchitecture() {
        return switch (System.getProperty("os.arch").toLowerCase(Locale.ROOT)) {
            case "aarch64", "arm64" -> "arm64";
            case "amd64", "x86_64" -> "amd64";
            default -> "unknown";
        };
    }

    static ImagePlatform check(SystemCommandRunner commands, String image) {
        String host = "linux/" + hostArchitecture();
        var unknown = new ImagePlatform(host, "unknown");
        if (host.endsWith("/unknown")) return unknown;
        // Compose pulls only missing images, so the local copy takes precedence over a mutable tag.
        var local = commands.run(List.of("docker", "image", "inspect", "--format", "{{.Os}}/{{.Architecture}}", image),
                Duration.ofSeconds(2), "", "");
        if (local.successful()) {
            String platform = local.output().strip();
            if (!platform.matches("[a-z0-9]+/[a-z0-9_]+")) return unknown;
            return new ImagePlatform(host, host.equals(platform) ? "match" : "mismatch");
        }
        if (local.missingCommand() || local.timedOut()) return unknown;
        var manifest = commands.run(List.of("docker", "manifest", "inspect", image), Duration.ofSeconds(4), "", "");
        if (!manifest.successful()) return unknown;
        try {
            var entries = JSON.readTree(manifest.output()).path("manifests");
            if (!entries.isArray()) return unknown;
            boolean known = false;
            for (var item : entries) {
                var platform = item.path("platform");
                String os = platform.path("os").asText("");
                String arch = platform.path("architecture").asText("");
                if ("unknown".equals(os) && "unknown".equals(arch)) continue; // OCI attestations
                if (os.isBlank() || arch.isBlank() || "unknown".equals(arch) || "unknown".equals(os)) return unknown;
                if (host.equals(os + "/" + arch)) return new ImagePlatform(host, "match");
                known = true;
            }
            return known ? new ImagePlatform(host, "mismatch") : unknown;
        } catch (IOException malformed) {
            return unknown;
        }
    }
}
