package com.autarkos.discover;

import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.api.MarketplaceExceptionHandler.ApiError;

@RestController
@RequestMapping("/api/discover/apps")
public class DiscoverController {

    private final DiscoverService discoverService;

    private final MarketplaceCatalogService catalog;

    public DiscoverController(DiscoverService discoverService, MarketplaceCatalogService catalog) {
        this.catalog = catalog;
        this.discoverService = discoverService;
    }

    @GetMapping
    public List<DiscoverAppView> apps() {
        return discoverService.apps().stream().filter(app -> catalog.allowsInstall(app.application().id())).toList();
    }

    @GetMapping("/catalog/status")
    public MarketplaceCatalogService.SourceStatus catalogStatus() {
        return catalog.sourceStatus();
    }

    @PostMapping("/catalog/community")
    public ResponseEntity<MarketplaceCatalogService.SourceStatus> community(@RequestBody java.util.Map<String, Object> request) {
        if (request.size() != 1 || !(request.get("enabled") instanceof Boolean enabled)) {
            return ResponseEntity.badRequest().build();
        }
        if (!catalog.sourceStatus().configurable()) return ResponseEntity.status(HttpStatus.CONFLICT).build();
        try {
            discoverService.configureCommunity(enabled);
            return ResponseEntity.ok(catalog.sourceStatus());
        } catch (java.io.IOException failure) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/{appId}")
    public ResponseEntity<DiscoverAppView> app(@PathVariable String appId) {
        if (!catalog.allowsInstall(appId)) {
            return ResponseEntity.notFound().build();
        }
        return discoverService.app(appId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{appId}/setup-schema")
    public DiscoverSetupModels.DiscoverSetupSchema setupSchema(@PathVariable String appId) {
        catalog.requireInstall(appId);
        return discoverService.setupSchema(appId);
    }

    @PostMapping("/{appId}/install-preview")
    public DiscoverInstallModels.DiscoverInstallPreview installPreview(@PathVariable String appId, @RequestBody(required = false) DiscoverSetupModels.DiscoverSetupAnswersRequest request) {
        catalog.requireInstall(appId);
        return discoverService.installPreview(appId, request);
    }

    @ExceptionHandler(DiscoverService.InventoryStarting.class)
    public ResponseEntity<ApiError> starting() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new ApiError(
                "inventory_starting", "Waiting for the first app inventory. Refresh Discover shortly.", List.of(), Instant.now()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> invalidChoices(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(new ApiError("invalid_install_choices",
                "Review the app permissions, risks and installation settings.", List.of(), Instant.now()));
    }

    @ExceptionHandler(InstallRevision.PlanChangedException.class)
    public ResponseEntity<ApiError> planChanged(InstallRevision.PlanChangedException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError(
                "install_plan_changed", exception.getMessage(), List.of(), Instant.now()));
    }

    @PostMapping("/{appId}/install")
    public AutarkOsJob install(@PathVariable String appId, @RequestBody(required = false) DiscoverInstallModels.DiscoverInstallRequest request) {
        catalog.requireInstall(appId);
        return discoverService.install(appId, request);
    }
}
