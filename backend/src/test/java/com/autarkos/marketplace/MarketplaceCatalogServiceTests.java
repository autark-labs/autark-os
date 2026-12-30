package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ServerSocket;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.autarkos.host.HostDockerContainerDiscovery;
import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.install.PortAllocator;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.plan.InstallPlan;
import com.autarkos.apps.ApplicationStateService;

@SpringBootTest(properties =
        "autark-os.runtime-root=build/test-runtime/catalog-context")
class MarketplaceCatalogServiceTests {

    @Autowired
    MarketplaceCatalogService catalogService;

    @Autowired
    ApplicationStateService applicationStateService;

    @MockitoBean
    HostDockerContainerDiscovery docker;

    @Test
    void lookupsReuseValidatedPackagedManifests() {
        var catalog = catalogService.findAll();
        assertThat(catalogService.findAll()).isSameAs(catalog);
        for (var manifest : catalog) {
            assertThat(catalogService.findById(manifest.id()).orElseThrow()).isSameAs(manifest);
        }
        assertThat(catalogService.findById("unknown-app")).isEmpty();
    }

    @Test
    void loadsCatalogAppsFromManifests() {
        assertThat(catalogService.findAll())
                .extracting(ApplicationManifest::id)
                .hasSize(49)
                .contains(
                        "actual-budget",
                        "adguard-home",
                        "bazarr",
                        "freshrss",
                        "gitea",
                        "grafana",
                        "home-assistant",
                        "homepage",
                        "immich",
                        "jellyfin",
                        "memos",
                        "netdata",
                        "nextcloud",
                        "nginx-proxy-manager",
                        "obsidian-livesync",
                        "paperless-ngx",
                        "pi-hole",
                        "portainer",
                        "prometheus",
                        "prowlarr",
                        "qbittorrent",
                        "radarr",
                        "sonarr",
                        "stirling-pdf",
                        "syncthing",
                        "uptime-kuma",
                        "vaultwarden");
    }

    @Test
    void occupiedDashboardPortCannotExposeDatabaseOrBroker() throws Exception {
        var manifest = catalogService.findById("paperless-ngx").orElseThrow();
        var allocator = new PortAllocator();
        try (var occupied = new ServerSocket(0)) {
            var explicit = new InstallOptionsRequest.PortOptions(occupied.getLocalPort());
            assertThatThrownBy(() -> allocator.resolveServicePorts(manifest, explicit))
                    .hasMessageContaining("already in use");
            var ports = allocator.resolveServicePorts(manifest, null);
            assertThat(ports.get("web")).hasSize(1);
            assertThat(ports.get("broker")).isEmpty();
            assertThat(ports.get("db")).isEmpty();
        }
    }

    @Test
    void everyCatalogManifestDeclaresAccessExpectations() {
        assertThat(catalogService.findAll())
                .allSatisfy(manifest -> {
                    assertThat(manifest.access().kind()).isIn("web", "api", "background", "multi-port");
                    assertThat(manifest.access().defaultMode()).isIn("local", "private", "local-and-private", "none");
                    assertThat(manifest.access().notes()).isNotEmpty();
                });
    }

    @Test
    void everyCatalogManifestHasReleaseCompleteMetadataAndLifecycleExpectations() {
        assertThat(catalogService.findAll())
                .allSatisfy(manifest -> {
                    assertThat(manifest.image()).isEqualTo("/app-images/" + manifest.id() + ".svg");
                    assertThat(manifest.description()).isNotBlank();
                    assertThat(manifest.supportLevel()).isIn("Ready", "Advanced", "Needs testing", "Experimental");
                    assertThat(manifest.requirements()).isNotEmpty();
                    assertThat(manifest.runtime().multiService()
                            ? manifest.runtime().services().stream().flatMap(service -> service.ports().stream()).toList()
                            : manifest.runtime().ports()).isNotEmpty();
                    assertThat(manifest.runtime().multiService()
                            ? manifest.runtime().services().stream().flatMap(service -> service.volumes().stream()).toList()
                            : manifest.runtime().volumes()).isNotEmpty();
                    assertThat(manifest.runtime().backupPaths()).isNotEmpty();
                    assertThat(manifest.health().type()).isNotBlank();
                    assertThat(manifest.usage().setupSteps()).isNotEmpty();
                    assertThat(manifest.runtime().labels()).contains("autark-os.app-id=" + manifest.id());
                });
    }
}
