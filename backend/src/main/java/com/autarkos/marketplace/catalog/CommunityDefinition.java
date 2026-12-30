package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.autarkos.marketplace.model.AccessManifest;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.model.HealthManifest;
import com.autarkos.marketplace.model.RuntimeManifest;
import com.autarkos.marketplace.model.SetupManifest;
import com.autarkos.marketplace.model.UsageManifest;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

/** A restricted data format. Trust comes from the host's approved index, never the submitted JSON. */
record CommunityDefinition(int schemaVersion, String id, String name, String description, String source,
        String setup, String maintainer, Image image, Web web, List<Folder> folders, List<String> settings,
        List<String> secrets, String probe, List<String> generatedSecrets) {
    CommunityDefinition {
        generatedSecrets = generatedSecrets == null ? List.of() : List.copyOf(generatedSecrets);
    }

    record Image(String repository, String version, String digest, List<String> architectures, String registry) {
        String location() {
            return (registry == null ? "docker.io" : registry) + "/" + repository;
        }
    }
    record Web(int port, String protocol) {}
    record Folder(String name, String target) {}

    static final int MAX_BYTES = 32768;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT).build();
    private static final String ID = "[a-z][a-z0-9]*(?:-[a-z0-9]+)*";
    private static final String LINK = "https://[a-zA-Z0-9-]+(?:[.][a-zA-Z0-9-]+)+/[a-zA-Z0-9_./#-]*";
    private static final String REPOSITORY = "[a-z0-9]+(?:[._-][a-z0-9]+)*";

    static CommunityDefinition read(byte[] bytes, Map<String, String> trustedPins, String architecture) {
        var app = parse(bytes);
        require(CatalogReview.digest(bytes).equals(trustedPins.get(app.id)));
        require(app.image.architectures.contains(architecture));
        return app;
    }

    // A saved definition describes storage only. It cannot admit an app to the catalog.
    static CommunityDefinition parse(byte[] bytes) {
        require(bytes != null && bytes.length <= MAX_BYTES);
        try {
            var tree = JSON.readTree(bytes);
            require(tree != null && !tree.path("generatedSecrets").isNull() && !tree.at("/image/registry").isNull());
            var app = JSON.treeToValue(tree, CommunityDefinition.class);
            require(app != null && app.schemaVersion == 1 && validId(app.id));
            app.validate();
            return app;
        } catch (IOException error) {
            // Never include submitted values in a job, diagnostic or API error.
            throw new IllegalArgumentException("Invalid Community definition.");
        }
    }

    private void validate() {
        validateInputs();
        require(image.digest != null && image.digest.matches("sha256:[a-f0-9]{64}"));
        var platforms = image.architectures;
        require(platforms != null && !platforms.isEmpty()
                && platforms.stream().allMatch(p -> "amd64".equals(p) || "arm64".equals(p))
                && new HashSet<>(platforms).size() == platforms.size());
    }

    // Validate all owner inputs before making even an anonymous registry request.
    void validateInputs() {
        require(text(name) && text(description) && (maintainer == null || text(maintainer)), "Enter a name and keep the description to 300 characters or fewer.");
        require(source != null && source.length() <= 500 && source.matches(LINK)
                && setup != null && setup.length() <= 500 && setup.matches(LINK),
                "Use public HTTPS links with a path, without credentials or query parameters.");
        require(image != null && (image.registry == null || "ghcr.io".equals(image.registry))
                && image.repository != null && image.repository.length() <= 160
                && image.repository.matches(REPOSITORY + "/" + REPOSITORY),
                "Use a lowercase Docker Hub owner/image or ghcr.io/owner/image. Enter the tag separately.");
        require(image.version != null && image.version.length() <= 128
                && image.version.matches("[a-zA-Z0-9_][a-zA-Z0-9._-]*[0-9][a-zA-Z0-9._-]*"),
                "Choose a version tag containing a number, such as 1.2.3.");
        // Core currently probes HTTP. Do not silently downgrade HTTPS or discard required inputs.
        require(web != null && "http".equals(web.protocol) && web.port > 0 && web.port <= 65535,
                "Enter the HTTP container port between 1 and 65535.");
        require(probe == null || probe.length() <= 150 && probe.matches("/(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]*"),
                "Use a health check path such as /health with no query parameters.");
        require(settings != null && (settings.isEmpty() || settings.equals(List.of("PUID", "PGID"))
                || settings.equals(List.of("PUID", "PGID", "TZ"))) && secrets != null && secrets.isEmpty(),
                "Choose the image defaults or managed user settings. Credentials are not supported.");
        require(generatedSecrets.size() <= 8 && new HashSet<>(generatedSecrets).size() == generatedSecrets.size(),
                "Choose up to eight distinct generated secret names.");
        for (String name : generatedSecrets) {
            require(name != null && name.length() <= 64 && name.matches("[A-Z][A-Z0-9_]*_(SECRET|KEY|PEPPER|TOKEN|PASSWORD)"),
                    "Use an uppercase name such as APP_SECRET without a value.");
        }
        require(folders != null && folders.size() <= 12, "Use up to 12 managed folders.");
        Set<String> names = new HashSet<>(), targets = new HashSet<>();
        for (var folder : folders) {
            require(folder != null && validId(folder.name) && names.add(folder.name)
                    && !Set.of("config", "logs", "compose", "metadata").contains(folder.name),
                    "Use distinct lowercase folder names such as state. The names config, logs, compose and metadata are reserved.");
            String path = folder.target;
            require(path != null && path.length() <= 160
                    && (path.matches("/(?:data|config|app/data|var/lib/[a-zA-Z0-9_-]+)(?:/[a-zA-Z0-9_-]+)*")
                            || Set.of("/music", "/books", "/comics", "/tv", "/downloads", "/attachments").contains(path))
                    && targets.stream().noneMatch(t -> t.startsWith(path + "/") || path.startsWith(t + "/"))
                    && targets.add(path), "Use distinct supported container paths such as /data or /config. Paths cannot overlap.");
        }
    }

    private static boolean validId(String id) {
        return id != null && id.length() <= 48 && id.matches(ID);
    }

    private static boolean text(String value) {
        return value != null && !value.isBlank() && value.length() <= 300
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    static final class InvalidInput extends IllegalArgumentException {
        InvalidInput(String hint) { super(hint); }
    }

    private static void require(boolean condition, String hint) {
        if (!condition) throw new InvalidInput(hint);
    }

    private static void require(boolean condition) {
        if (!condition) throw new IllegalArgumentException("Unsupported or untrusted Community definition.");
    }

    List<String> changesFrom(byte[] previous) {
        if (previous == null) return List.of();
        CommunityDefinition before;
        try {
            before = parse(previous);
        } catch (IllegalArgumentException ignored) {
            return List.of("Previous permissions unavailable. Review all requested access.");
        }
        var changes = new java.util.ArrayList<String>();
        if (!source.equals(before.source)) changes.add("Project link changed from " + before.source + " to " + source + ".");
        if (!image.location().equals(before.image.location())) {
            changes.add("Source changed from " + before.image.location() + " to " + image.location() + ". Check the project link.");
        }
        if (!settings.equals(before.settings)) {
            changes.add(settings.isEmpty() ? "No longer requests managed user or timezone settings."
                    : "App settings changed to " + String.join(", ", environment()) + ". Check retained folder permissions.");
        }
        if (!image.digest.equals(before.image.digest)) changes.add("Container image changed. Review the pinned image.");
        if (!web.equals(before.web)) changes.add("HTTP port changed from " + before.web.port + " to " + web.port + ".");
        if (!Set.copyOf(generatedSecrets).equals(Set.copyOf(before.generatedSecrets))) {
            changes.add("The requested generated secrets changed. Check the app's recovery requirements.");
        }
        for (Folder f : before.folders) {
            if (!folders.contains(f)) changes.add("No longer mounts " + f.name + " at " + f.target + ".");
        }
        for (Folder f : folders) {
            if (!before.folders.contains(f)) changes.add("New storage access to " + f.name + " at " + f.target + ".");
        }
        return List.copyOf(changes);
    }

    // Saved definitions also use these stable defaults when rebuilding the runtime.
    private List<String> environment() {
        if (settings.isEmpty()) return List.of();
        String user = "PUID=" + ApplicationManifest.RECIPE_USER_ID;
        String group = "PGID=" + ApplicationManifest.RECIPE_USER_ID;
        return settings.contains("TZ") ? List.of(user, group, "TZ=Etc/UTC") : List.of(user, group);
    }

    // Presentation only. Keep the signed recipe and installer contract independent of browsing groups.
    private String category() {
        return switch (id) {
            case "homebox", "homelists", "inflower", "clickahabit", "exercise-diary", "rediary", "watch-your-nuts" -> "Home & health";
            case "dashy", "homer", "miniboard", "linksaver", "rsshub", "rss-bridge", "searxng", "firefox", "shlink-web-client" -> "Web & feeds";
            case "bentopdf", "convertx", "doocs-md", "drawio", "etherpad", "libretranslate", "raneto", "wbo", "omni-tools" -> "Productivity";
            case "adminer", "drawdb", "influxdb", "pgweb" -> "Databases";
            case "filecodebox", "filezilla", "pairdrop" -> "File sharing";
            case "apprise-api", "fluffychat", "thunderbird" -> "Communication";
            case "cyberchef", "gogs", "gotenberg", "httpbin", "it-tools", "kroki", "mailpit", "plantuml",
                    "registry-ui", "swagger-editor", "swagger-ui" -> "Development";
            case "lightalert", "openspeedtest", "pushgateway", "smokeping", "who-dat", "whoami" -> "Network & monitoring";
            case "lazylibrarian", "lidarr", "medusa", "mstream", "mylar3", "nzbhydra2", "ombi", "sickgear", "synclounge", "vlc" -> "Media";
            default -> "Other";
        };
    }

    ApplicationManifest manifest() {
        String root = "/var/lib/autark-os/apps/" + id;
        String origin = id.startsWith("custom-") ? "Custom" : "Community";
        String warning = origin + " app. Use at your own risk. Follow the upstream setup guide and keep your own backups.";
        // Spread previews across stable defaults so a queued batch does not all claim one port.
        // PortAllocator still checks availability and a changed port requires fresh consent.
        int preferredPort = 18080 + Math.floorMod(id.hashCode(), 14000);
        var runtime = new RuntimeManifest("community-" + id, "autark-os-" + id, image.location() + "@" + image.digest,
                "autark-os-" + id, root, List.of(preferredPort + ":" + web.port),
                folders.stream().map(f -> root + "/" + f.name + ":" + f.target).toList(),
                environment(), List.of("autark-os.managed=true", "autark-os.app-id=" + id, "autark-os.version=" + image.version),
                folders.stream().map(Folder::name).toList(), "review_required", 0, false, List.of(), List.of(), generatedSecrets);
        var usage = new UsageManifest("web-app", "open-app", "Open app", "Check app setup", warning,
                false, List.of("Follow the upstream setup guide at " + setup), List.of(), List.of());
        var access = new AccessManifest("web", "none", false, true, List.of(), true);
        var health = new HealthManifest("http", probe == null ? "/" : probe, 180, "Web server responded",
                "Starting", "No response", "A response only confirms that the web server answered.");
        return new ApplicationManifest(id, name, category(), description, description, "", "", "", "",
                image.version, "", "", maintainer == null ? "" : maintainer, origin, source, setup,
                "", "Advanced", origin, warning, "http://localhost:" + preferredPort, List.of(), List.of(), List.of(),
                description, description, List.of(), List.of(), List.of(), access, usage, SetupManifest.defaults(),
                health, null, List.of(), runtime);
    }
}
