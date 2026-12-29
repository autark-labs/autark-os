package com.autarkos.marketplace.model;

import java.util.List;

import com.autarkos.marketplace.catalog.CatalogReview.Evidence;

public record ApplicationManifest(
        String id,
        String name,
        String category,
        String description,
        String shortValue,
        String badge,
        String downloads,
        String rating,
        String image,
        String version,
        String lastUpdated,
        String size,
        String maintainer,
        String source,
        String sourceUrl,
        String documentationUrl,
        String installTime,
        String difficulty,
        String supportLevel,
        String supportSummary,
        String accessUrl,
        List<String> tags,
        List<String> bestFor,
        List<String> highlights,
        String plainLanguage,
        String technicalSummary,
        List<String> requirements,
        List<String> includes,
        List<ConfigurationItem> configuration,
        AccessManifest access,
        UsageManifest usage,
        SetupManifest setup,
        HealthManifest health,
        Evidence review,
        List<CatalogSmokeTest> smokeTests,
        RuntimeManifest runtime) {
    public static final int RECIPE_USER_ID = 1000;

    public boolean usesManagedIdentity() {
        return externalRecipe() && runtime.environment().contains("PUID=" + RECIPE_USER_ID);
    }

    public boolean externalRecipe() {
        return "Community".equals(source) || "Custom".equals(source);
    }
}
