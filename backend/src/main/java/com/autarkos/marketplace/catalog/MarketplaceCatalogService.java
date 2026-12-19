package com.autarkos.marketplace.catalog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import com.autarkos.marketplace.model.ApplicationManifest;

@Service
public class MarketplaceCatalogService {

    private static final String MANIFEST_PATTERN = "classpath:/catalog/apps/*/manifest.yaml";

    // Only packaged metadata lives for the service lifetime. Ownership and runtime state stay live.
    private final List<ApplicationManifest> manifests;
    private final Map<String, ApplicationManifest> byId;

    public MarketplaceCatalogService(ManifestYamlReader manifestYamlReader, ManifestValidator validator) {
        manifests = loadCatalog(manifestYamlReader, validator);
        byId = manifests.stream().collect(Collectors.toUnmodifiableMap(ApplicationManifest::id, Function.identity()));
    }

    public List<ApplicationManifest> findAll() {
        return manifests;
    }

    public Optional<ApplicationManifest> findById(String id) {
        return Optional.ofNullable(id == null ? null : byId.get(id));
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
