package com.autarkos.discover;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.autarkos.activity.ActivityLogService;
import com.autarkos.apps.ApplicationView;
import com.autarkos.marketplace.api.MarketplaceExceptionHandler;
import com.autarkos.marketplace.catalog.ManifestValidator;
import com.autarkos.marketplace.catalog.ManifestYamlReader;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.system.BetaScope;

class DiscoverControllerTests {
    @Test
    void stalePlanReturnsAnActionableConflict() throws Exception {
        var service = mock(DiscoverService.class);
        when(service.install("homepage", null)).thenThrow(new InstallRevision.PlanChangedException());
        var mvc = MockMvcBuilders.standaloneSetup(new DiscoverController(service, new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())))
                .setControllerAdvice(new MarketplaceExceptionHandler(mock(ActivityLogService.class))).build();

        mvc.perform(post("/api/discover/apps/homepage/install"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("install_plan_changed"))
                .andExpect(jsonPath("$.message").value("Installation choices or storage changed. Review your settings and choose Install again."));
    }

    @Test
    void excludedAppCannotStartSetupPreviewOrInstallationThroughDirectApi() throws Exception {
        var service = mock(DiscoverService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new DiscoverController(service, new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator())))
                .setControllerAdvice(new MarketplaceExceptionHandler(mock(ActivityLogService.class))).build();
        var catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        var excluded = catalog.findAll().stream().map(app -> app.id()).filter(id -> !BetaScope.allowsInstall(id));
        for (String app : Stream.concat(excluded, Stream.of("unknown")).toList()) {
            mvc.perform(get("/api/discover/apps/" + app)).andExpect(status().isNotFound());
            for (var request : List.of(get("/api/discover/apps/" + app + "/setup-schema"),
                    post("/api/discover/apps/" + app + "/install-preview"),
                    post("/api/discover/apps/" + app + "/install"))) {
                mvc.perform(request).andExpect(status().isConflict())
                        .andExpect(jsonPath("$.code").value("beta_scope_deferred"))
                        .andExpect(jsonPath("$.message").value(BetaScope.INSTALL_UNAVAILABLE));
            }
        }
        verifyNoInteractions(service);
    }

    @Test
    void discoveryFiltersOnlyTheNewInstallSurfaceAndEligibleInstallStillDelegates() {
        var service = mock(DiscoverService.class);
        var included = mock(DiscoverAppView.class);
        var excluded = mock(DiscoverAppView.class);
        var includedApplication = mock(ApplicationView.class);
        var excludedApplication = mock(ApplicationView.class);
        when(included.application()).thenReturn(includedApplication);
        when(excluded.application()).thenReturn(excludedApplication);
        when(includedApplication.id()).thenReturn("freshrss");
        when(excludedApplication.id()).thenReturn("immich");
        when(service.apps()).thenReturn(List.of(included, excluded));
        var controller = new DiscoverController(service, new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator()));
        assertThat(controller.apps()).containsExactly(included);
        for (var app : BetaScope.CURRENT.apps()) {
            controller.install(app.id(), null);
            verify(service).install(app.id(), null);
        }
    }
}
