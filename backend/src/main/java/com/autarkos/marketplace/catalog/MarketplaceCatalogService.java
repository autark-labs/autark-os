package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.system.BetaScope;

@Service
public class MarketplaceCatalogService {

    private static final String MANIFEST_PATTERN = "classpath:/catalog/apps/*/manifest.yaml";

    public record SourceStatus(String state, Long revision, Instant lastChecked, Instant expiresAt, boolean configurable) {}
    private record Catalog(List<ApplicationManifest> manifests, Map<String, ApplicationManifest> byId,
            Map<String, CatalogPolicy> policies, Map<String, byte[]> snapshots,
            Map<String, RecipeCatalog.Approval> approvals) {}

    private final List<ApplicationManifest> bundled;
    private final String host;
    private final RecipeCatalog local;
    private CustomRecipeStore custom;
    private volatile HostedCatalog hosted;
    private Path preference;
    private boolean manual;
    private volatile Catalog active;

    @Autowired
    public MarketplaceCatalogService(ManifestYamlReader reader, ManifestValidator validator, Environment environment,
            com.autarkos.marketplace.runtime.RuntimeLayout layout) {
        this(reader, validator, System.getProperty("os.arch"), RecipeCatalog.load(environment),
                HostedCatalog.configured(environment, layout.configRoot()));
        preference = HostedCatalog.preference(environment, layout.configRoot());
        manual = !environment.getProperty("AUTARK_CATALOG_COMMUNITY_FILE", "").isBlank();
        if (environment.getProperty("AUTARK_CATALOG_CUSTOM_FILE", "").isBlank()
                && environment.getProperty("AUTARK_CATALOG_CUSTOM_SHA256", "").isBlank()) {
            custom = new CustomRecipeStore(layout.configRoot(), host);
            active = build();
        }
    }

    MarketplaceCatalogService(ManifestYamlReader reader, ManifestValidator validator, Environment environment) {
        this(reader, validator, System.getProperty("os.arch"), RecipeCatalog.load(environment), null);
    }

    public MarketplaceCatalogService(ManifestYamlReader manifestYamlReader, ManifestValidator validator) {
        this(manifestYamlReader, validator, System.getProperty("os.arch"), Map.of(), List.of());
    }

    MarketplaceCatalogService(ManifestYamlReader reader, ManifestValidator validator, String architecture,
            Map<String, String> trustedPins, List<byte[]> candidates) {
        this(reader, validator, architecture, new RecipeCatalog(trustedPins, candidates, Map.of()), null);
    }

    MarketplaceCatalogService(ManifestYamlReader reader, ManifestValidator validator, String architecture,
            RecipeCatalog local, HostedCatalog hosted) {
        this.local = local;
        this.hosted = hosted;
        host = CatalogPolicy.architecture(architecture);
        bundled = loadCatalog(reader, validator);
        active = build();
    }

    public SourceStatus sourceStatus() {
        var current = hosted;
        return current == null ? new SourceStatus(manual ? "manual" : "disabled", null, null, null, preference != null)
                : current.status(preference != null);
    }

    public synchronized void setCommunityEnabled(boolean enabled) throws IOException {
        if (preference == null) throw new IllegalStateException("Community is managed by the server.");
        if (enabled) {
            var root = Files.createDirectories(preference.getParent());
            if (!root.toRealPath().equals(root)) throw new IOException();
            if (Files.notExists(preference, LinkOption.NOFOLLOW_LINKS)) Files.createFile(preference);
            if (!Files.isRegularFile(preference, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
            if (hosted == null) hosted = HostedCatalog.hosted(root);
        } else {
            Files.deleteIfExists(preference);
            hosted = null;
        }
        active = build();
    }

    public synchronized boolean refreshHosted() {
        if (hosted == null || !hosted.refresh()) return false;
        active = build();
        return true;
    }

    String architecture() {
        return host;
    }

    synchronized List<CustomRecipeStore.Entry> customEntries() throws IOException {
        return custom == null ? null : custom.entries();
    }

    synchronized CustomRecipeStore.Entry saveCustom(byte[] bytes) throws IOException {
        if (custom == null) throw new IllegalArgumentException();
        var entry = custom.save(bytes);
        active = build();
        return entry;
    }

    synchronized CustomRecipeStore.Entry changeCustom(String id, String pin, boolean approved) throws IOException {
        if (custom == null) throw new IllegalArgumentException();
        var entry = custom.change(id, pin, approved);
        active = build();
        return entry;
    }

    private Catalog build() {
        var recipes = hosted == null ? local : hosted.combine(local);
        if (custom != null) recipes = custom.combine(recipes);
        Map<String, byte[]> previous = hosted == null ? Map.of() : hosted.baseline();
        var trustedPins = recipes.pins();
        var loaded = new ArrayList<>(bundled);
        var decisions = new HashMap<String, CatalogPolicy>();
        var approved = new HashMap<String, byte[]>();
        loaded.forEach(app -> decisions.put(app.id(), CatalogPolicy.bundled(app, host)));
        for (byte[] bytes : recipes.definitions()) {
            if (bytes == null || bytes.length > CommunityDefinition.MAX_BYTES) continue;
            try {
                byte[] snapshot = bytes.clone();
                var definition = CommunityDefinition.read(snapshot, trustedPins, host);
                var app = definition.manifest();
                if (decisions.putIfAbsent(app.id(), CatalogPolicy.community(app, host, trustedPins.get(app.id()),
                        definition.changesFrom(previous.get(app.id())))) != null) continue;
                approved.put(app.id(), snapshot);
                loaded.add(app);
            } catch (IllegalArgumentException rejected) {
                // Reject just this entry. Other apps and existing registrations must stay accessible.
            }
        }
        return new Catalog(List.copyOf(loaded), loaded.stream().collect(Collectors.toUnmodifiableMap(
                ApplicationManifest::id, Function.identity())), Map.copyOf(decisions), Map.copyOf(approved), recipes.approvals());
    }

    public Optional<byte[]> communitySnapshot(ApplicationManifest manifest) {
        var catalog = active;
        byte[] snapshot = catalog.snapshots().get(manifest.id());
        if (snapshot == null && !manifest.externalRecipe()) return Optional.empty();
        if (snapshot == null || !manifest.equals(catalog.byId().get(manifest.id()))) {
            throw new IllegalArgumentException("Catalog definition changed.");
        }
        checkRecipe(manifest.id());
        return Optional.of(snapshot.clone());
    }

    public void checkRecipe(String id) {
        var catalog = active;
        var approval = catalog.approvals().get(id);
        if (approval != null && catalog.snapshots().containsKey(id)) approval.checkCurrent();
    }

    private static boolean allowed(Catalog catalog, String id) {
        if (id == null || !catalog.policies().containsKey(id) || !catalog.policies().get(id).eligible()) return false;
        var approval = catalog.approvals().get(id);
        return !catalog.snapshots().containsKey(id) || approval == null || approval.active();
    }

    public boolean allowsInstall(String id) {
        return allowed(active, id);
    }

    public CatalogPolicy requireInstall(String id) {
        var catalog = active;
        if (!allowed(catalog, id)) throw new BetaScope.UnavailableException(BetaScope.INSTALL_UNAVAILABLE);
        return catalog.policies().get(id);
    }

    public List<ApplicationManifest> findAll() {
        return active.manifests();
    }

    public Optional<ApplicationManifest> findById(String id) {
        return Optional.ofNullable(id == null ? null : active.byId().get(id));
    }

    private static List<ApplicationManifest> loadCatalog(ManifestYamlReader reader, ManifestValidator validator) {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(MANIFEST_PATTERN);
            List<ApplicationManifest> manifests = Arrays.stream(resources)
                    .map(reader::read)
                    .sorted(Comparator.comparing(ApplicationManifest::name))
                    .toList();
            manifests.forEach(validator::validate);
            validator.validateCatalog(manifests);
            validateCatalogAssets(manifests);
            return manifests;
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to load marketplace catalog.", exception);
        }
    }

    private static void validateCatalogAssets(List<ApplicationManifest> manifests) {
        List<String> errors = new ArrayList<>();
        for (ApplicationManifest manifest : manifests) {
            String expectedIcon = "/app-images/" + manifest.id() + ".svg";
            if (!expectedIcon.equals(manifest.image())) {
                errors.add(manifest.id() + " must use its deliberate catalog icon " + expectedIcon);
            } else if (!new ClassPathResource("static" + manifest.image()).exists()) {
                errors.add(manifest.id() + " is missing catalog icon " + manifest.image());
            }
            manifest.runtime().provisionedFiles().forEach(file -> {
                ClassPathResource resource = new ClassPathResource("catalog/apps/" + manifest.id() + "/" + file.source());
                if (!resource.exists()) {
                    errors.add(manifest.id() + " is missing provisioned catalog file " + file.source());
                }
            });
        }
        if (!errors.isEmpty()) {
            throw new ManifestValidationException("catalog", errors);
        }
    }
}
