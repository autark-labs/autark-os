package com.autarkos.discover;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationView;
import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.install.InstallJob;
import com.autarkos.marketplace.install.MarketplaceInstallService;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class DiscoverService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final MarketplaceCatalogService catalogService;
    private final ApplicationStateService applicationStateService;
    private final DiscoverSetupService setupService;
    private final DiscoverInstallPreviewService previewService;
    private final MarketplaceInstallService marketplaceInstallService;
    private final AutarkOsJobService jobService;

    public DiscoverService(
            MarketplaceCatalogService catalogService,
            ApplicationStateService applicationStateService,
            DiscoverSetupService setupService,
            DiscoverInstallPreviewService previewService,
            MarketplaceInstallService marketplaceInstallService,
            AutarkOsJobService jobService) {
        this.catalogService = catalogService;
        this.applicationStateService = applicationStateService;
        this.setupService = setupService;
        this.previewService = previewService;
        this.marketplaceInstallService = marketplaceInstallService;
        this.jobService = jobService;
    }

    public void configureCommunity(boolean enabled) throws java.io.IOException {
        catalogService.setCommunityEnabled(enabled);
        if (enabled) catalogService.refreshHosted();
        applicationStateService.refreshNowExclusively();
    }

    static final class InventoryStarting extends RuntimeException {}

    private Map<String, ApplicationView> inventoryById() {
        var state = applicationStateService.snapshot();
        // Login can finish before the first scheduled scan. Never infer ownership from a listing.
        if (state.updatedAt() == null) state = applicationStateService.refreshNowExclusively();
        if (state.updatedAt() == null) throw new InventoryStarting();
        return state.applications().stream()
                .collect(java.util.stream.Collectors.toMap(ApplicationView::id, view -> view, (left, right) -> left));
    }

    public List<DiscoverAppView> apps() {
        var applicationsById = inventoryById();
        return catalogService.findAll().stream()
                // A refresh can add a recipe just before the canonical inventory rebuild.
                .filter(manifest -> !manifest.externalRecipe() || applicationsById.containsKey(manifest.id()))
                .filter(manifest -> catalogService.allowsInstall(manifest.id()))
                .map(manifest -> appView(manifest, requiredApplication(manifest, applicationsById.get(manifest.id()))))
                .sorted(Comparator.comparing(view -> view.application().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public Optional<DiscoverAppView> app(String appId) {
        if (!catalogService.allowsInstall(appId)) return Optional.empty();
        var applicationsById = inventoryById();
        return catalogService.findById(appId)
                .map(manifest -> appView(manifest, requiredApplication(manifest, applicationsById.get(manifest.id()))));
    }

    public DiscoverSetupModels.DiscoverSetupSchema setupSchema(String appId) {
        ApplicationManifest manifest = catalogService.findById(appId).orElseThrow(() -> new IllegalArgumentException("Unknown app: " + appId));
        return setupService.schema(manifest, catalogService.requireInstall(appId));
    }

    public DiscoverInstallModels.DiscoverInstallPreview installPreview(String appId, DiscoverSetupModels.DiscoverSetupAnswersRequest request) {
        ApplicationManifest manifest = catalogService.findById(appId).orElseThrow(() -> new IllegalArgumentException("Unknown app: " + appId));
        catalogService.checkRecipe(appId);
        return previewService.preview(manifest, request, catalogService.requireInstall(appId));
    }

    public AutarkOsJob install(String appId, DiscoverInstallModels.DiscoverInstallRequest request) {
        ApplicationManifest manifest = catalogService.findById(appId).orElseThrow(() -> new IllegalArgumentException("Unknown app: " + appId));
        validateQueuedInputs(manifest, request);
        String key = installKey(appId, request);
        var accepted = jobService.findById(AutarkOsJobService.onceJobId("review:" + key));
        if (accepted.isPresent()) return accepted.get();
        checkedPreview(manifest, request);
        String inputs;
        try {
            inputs = JSON.writeValueAsString(request);
        } catch (JsonProcessingException exception) {
            throw new InstallRevision.PlanChangedException();
        }
        var job = jobService.queueReviewedInstall(key, appId, InstallJob.installJobSteps(manifest.name()),
                inputs, active -> executeInstall(active, inputs));
        applicationStateService.invalidate();
        return job;
    }

    private static String installKey(String appId, DiscoverInstallModels.DiscoverInstallRequest request) {
        return "install:" + appId + ":" + InstallRevision.digest(request);
    }

    private void validateQueuedInputs(ApplicationManifest manifest, DiscoverInstallModels.DiscoverInstallRequest request) {
        var policy = catalogService.requireInstall(manifest.id());
        if (request == null) throw new InstallRevision.PlanChangedException();
        if (policy.externalRecipe() && !Boolean.TRUE.equals(request.communityAcknowledged())) {
            throw new IllegalArgumentException("Review the recipe risks before installing.");
        }
        if (request.reinstallRequested()) {
            throw new IllegalArgumentException("Use My Apps to review changes to an existing installation.");
        }
        // Only the current non-secret setup fields can cross a restart. Never persist
        // arbitrary request fields, nested objects or future password inputs.
        var fields = setupService.schema(manifest, policy).inputs().stream()
                .filter(input -> "choice".equals(input.type()) || "number-or-auto".equals(input.type())
                        || "displayName".equals(input.id()) || "piholeCustomDns".equals(input.id()))
                .map(DiscoverSetupModels.DiscoverSetupInput::id).toList();
        for (var entry : request.answersRequest().setupAnswers().values().entrySet()) {
            if (!fields.contains(entry.getKey()) || !(entry.getValue() instanceof String || entry.getValue() instanceof Integer)) {
                throw new IllegalArgumentException("Review the app settings before installing.");
            }
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(105)
    public void resumeInstalls() {
        jobService.resumeQueuedInstalls(this::executeInstall);
        applicationStateService.invalidate();
    }

    private DiscoverInstallModels.DiscoverInstallPreview checkedPreview(ApplicationManifest manifest,
            DiscoverInstallModels.DiscoverInstallRequest request) {
        catalogService.checkRecipe(manifest.id());
        var preview = previewService.preview(manifest, request.answersRequest(), catalogService.requireInstall(manifest.id()));
        if (!preview.valid()) throw new IllegalArgumentException(preview.blockingIssues().getFirst().message());
        InstallRevision.requireCurrent(request.planId(), preview.planId());
        return preview;
    }

    private AutarkOsJobOutcome executeInstall(AutarkOsJob active, String inputs) {
        String appId = active.subjectId();
        try {
            catalogService.requireInstall(appId);
            var request = JSON.readValue(inputs, DiscoverInstallModels.DiscoverInstallRequest.class);
            var manifest = catalogService.findById(appId).orElseThrow(InstallRevision.PlanChangedException::new);
            validateQueuedInputs(manifest, request);
            if (!active.jobId().equals(AutarkOsJobService.onceJobId("review:" + installKey(appId, request)))) {
                throw new InstallRevision.PlanChangedException();
            }
            var preview = checkedPreview(manifest, request);
            var answers = setupService.mergedAnswers(manifest, request.answersRequest(), preview.policy());
            var review = new MarketplaceInstallService.Review(
                    () -> checkedPreview(manifest, request).technicalDetails(),
                    () -> setupService.persist(appId, manifest.id(), answers));
            List<AutarkOsJobStep> liveSteps = new ArrayList<>();
            var result = marketplaceInstallService.installReviewed(manifest, installOptions(preview.installOptions(), request), step -> {
                InstallJob.recordStep(liveSteps, step);
                jobService.recordProgress(active.jobId(), List.copyOf(liveSteps));
            }, review);
            return InstallJob.installOutcome(result);
        } catch (JsonProcessingException exception) {
            throw new InstallRevision.PlanChangedException();
        } finally {
            applicationStateService.invalidate();
        }
    }

    private InstallOptionsRequest installOptions(InstallOptionsRequest options, DiscoverInstallModels.DiscoverInstallRequest request) {
        return new InstallOptionsRequest(
                options.ports(),
                options.access(),
                options.storage(),
                options.backup(),
                false,
                request != null && request.duplicateAcknowledgedRequested());
    }

    private DiscoverAppView appView(ApplicationManifest manifest, ApplicationView ownership) {
        return new DiscoverAppView(
                ownership,
                manifest,
                serviceKindLabel(manifest.usage().kind()),
                manifest.installTime(),
                manifest.difficulty(),
                setupSchema(manifest.id()), catalogService.requireInstall(manifest.id()));
    }

    private ApplicationView requiredApplication(ApplicationManifest manifest, ApplicationView application) {
        if (application == null) {
            throw new IllegalStateException("Canonical application inventory is missing " + manifest.id() + ".");
        }
        return application;
    }

    private String serviceKindLabel(String kind) {
        return switch (kind) {
            case "web-app" -> "App you open";
            case "companion-service" -> "Service you connect to";
            case "admin-service" -> "Setup tool";
            case "background-service" -> "Background service";
            case "infrastructure" -> "Infrastructure";
            default -> kind == null ? "App" : kind.replace("-", " ");
        };
    }
}
