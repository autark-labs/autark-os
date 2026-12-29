package com.autarkos.discover;

import java.util.List;
import java.util.Map;

import com.autarkos.discover.DiscoverSetupModels.DiscoverSetupAnswersRequest;
import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.catalog.CatalogPolicy;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.plan.InstallPlan;

public final class DiscoverInstallModels {

    private DiscoverInstallModels() {
    }

    public record DiscoverInstallIssue(
            String fieldId,
            String severity,
            String message) {
    }

    public record DiscoverInstallPreview(
            boolean valid,
            List<DiscoverInstallIssue> blockingIssues,
            List<DiscoverInstallIssue> warnings,
            List<DiscoverInstallPreviewSection> sections,
            InstallPlan technicalDetails,
            InstallOptionsRequest installOptions,
            String planId,
            CatalogPolicy policy) {
    }

    public record DiscoverInstallPreviewItem(
            String label,
            String description,
            String tone) {
    }

    public record DiscoverInstallPreviewSection(
            String id,
            String title,
            List<DiscoverInstallPreviewItem> items) {
    }

    public record DiscoverInstallRequest(
            Map<String, Object> answers,
            Boolean reinstall,
            Boolean duplicateAcknowledged,
            String planId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Boolean communityAcknowledged) {
        public DiscoverInstallRequest(Map<String, Object> answers, Boolean reinstall, Boolean duplicateAcknowledged, String planId) {
            this(answers, reinstall, duplicateAcknowledged, planId, null);
        }

        public DiscoverSetupAnswersRequest answersRequest() {
            return new DiscoverSetupAnswersRequest(answers);
        }

        public boolean reinstallRequested() {
            return Boolean.TRUE.equals(reinstall);
        }

        public boolean duplicateAcknowledgedRequested() {
            return Boolean.TRUE.equals(duplicateAcknowledged);
        }
    }

}
