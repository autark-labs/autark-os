package com.autarkos.marketplace.catalog;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.List;

import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.plan.InstallPlan;
import com.autarkos.system.BetaScope;

/** Eligibility authorizes a new install only. Support never grants access or changes ownership. */
public record CatalogPolicy(String source, boolean eligible, String version, String hostArchitecture, String definitionDigest,
        boolean verified, String checkedOn, Capabilities capabilities, String homeIntegration, List<String> changes) {
    public record Capabilities(String access, String backup, String restore, String updates) {}

    static String architecture(String host) {
        return switch (host.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "amd64";
            case "arm64", "aarch64" -> "arm64";
            default -> "unknown";
        };
    }

    static CatalogPolicy bundled(ApplicationManifest app, String host) {
        boolean eligible = BetaScope.allowsInstall(app.id()) && !"unknown".equals(host)
                && safeRuntime(app);
        // A release may supply full lifecycle evidence for a pinned version and platform.
        // Startup checks and the old batch-wide check are never a qualification.
        var proof = CatalogReview.CURRENT.qualification(app, host);
        return new CatalogPolicy("bundled", eligible, app.version(), host, CatalogReview.CURRENT.definitions().get(app.id()),
                eligible && proof != null && proof.verified(),
                proof == null ? null : proof.checkedOn(),
                new Capabilities(proof != null && proof.access() ? "tested" : "unknown",
                        proof != null && proof.backup() ? "tested" : "unknown",
                        proof != null && proof.populatedRestore() ? "tested" : "unknown", "deferred"), "unknown", List.of());
    }

    static CatalogPolicy community(ApplicationManifest app, String host, String pin, List<String> changes) {
        return new CatalogPolicy(app.source().toLowerCase(Locale.ROOT), safeRuntime(app), app.version(), host, pin, false, null,
                new Capabilities("unknown", "unknown", "unknown", "deferred"), "unknown", changes);
    }

    private static boolean safeRuntime(ApplicationManifest app) {
        var runtime = app.runtime();
        String root = "/var/lib/autark-os/apps/" + app.id();
        return root.equals(runtime.runtimeRoot()) && !runtime.privileged() && !runtime.multiService()
                && !"host".equalsIgnoreCase(runtime.network())
                && runtime.volumes().stream().allMatch(volume -> volume.startsWith(root + "/")
                        && !volume.contains("..") && !volume.contains("docker.sock"));
    }

    public boolean externalRecipe() {
        return "community".equals(source) || "custom".equals(source);
    }

    public void requirePlan(ApplicationManifest app, InstallPlan plan) {
        var technical = plan.technical();
        if (!eligible || !version.equals(app.version()) || !safeRuntime(app) || !app.id().equals(plan.appId())
                || !app.runtime().network().equals(technical.network())
                || technical.containers().size() != 1
                || !technical.containers().getFirst().image().equals(app.runtime().image())
                || !technical.containers().getFirst().name().equals(app.runtime().containerName())
                || !plan.customization().storageHostPaths().isEmpty()
                || technical.volumes().stream().anyMatch(v -> !v.startsWith(technical.runtimeRoot() + "/")
                        || v.contains("..") || v.contains("docker.sock")
                        || Files.isSymbolicLink(Path.of(v.split(":", 2)[0])))) {
            throw new IllegalArgumentException("The installation plan requests unsupported host access.");
        }
        if (externalRecipe() && (!technical.volumes().equals(app.runtime().volumes().stream()
                        .map(v -> technical.runtimeRoot() + v.substring(app.runtime().runtimeRoot().length())).toList())
                || technical.ports().size() != 1
                || !technical.ports().getFirst().startsWith("127.0.0.1:")
                || !technical.ports().getFirst().endsWith(":" + app.runtime().ports().getFirst().split(":")[1])
                || plan.customization().tailscaleEnabled() || plan.customization().backup().enabled())) {
            throw new IllegalArgumentException("Recipe installs require server-only access and independent backups.");
        }
    }
}
