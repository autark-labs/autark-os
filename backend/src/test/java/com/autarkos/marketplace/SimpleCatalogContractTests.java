package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.Yaml;

import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.install.PortAllocator;
import com.autarkos.marketplace.catalog.CatalogReview;
import com.autarkos.marketplace.catalog.ManifestValidationException;
import com.autarkos.marketplace.catalog.ManifestValidator;
import com.autarkos.marketplace.catalog.ManifestYamlReader;
import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.install.CatalogPackageCopier;
import com.autarkos.marketplace.install.ComposeRenderer;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.install.InstallCustomizationResolver;
import com.autarkos.marketplace.install.ManagedStorageContractService;
import com.autarkos.marketplace.install.RuntimeDirectoryManager;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.BetaScope;

class SimpleCatalogContractTests {
    @TempDir Path root;

    @Test
    void onlyReviewedDefinitionsHaveStartupEvidenceAndNoneAreFullyQualified() {
        var catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        assertThat(BetaScope.CURRENT.apps()).hasSize(35);
        for (var app : catalog.findAll()) {
            assertThat(app.supportLevel()).isIn("Needs testing", "Experimental", "Advanced");
            if (BetaScope.allowsInstall(app.id())) {
                assertThat(app.review()).isEqualTo(new CatalogReview.Evidence(
                        new CatalogReview.Check("AMD64", "2026-09-27"), null));
                assertThat(app.source()).isNotBlank();
                assertThat(app.maintainer()).isNotBlank();
                assertThat(app.requirements()).isNotEmpty();
                assertThat(app.supportSummary()).isNotBlank();
            } else {
                assertThat(app.review()).isNull();
            }
        }
    }

    @Test
    void copiedClaimsCannotAuthorizeAChangedDefinition() throws Exception {
        var original = new ClassPathResource("catalog/apps/freshrss/manifest.yaml")
                .getContentAsString(StandardCharsets.UTF_8);
        for (var claim : List.of("Supported", "Ready")) {
            var bytes = original.replace("supportLevel: Needs testing", "badge: Verified\n  supportLevel: " + claim)
                    .getBytes(StandardCharsets.UTF_8);
            assertThat(CatalogReview.CURRENT.matches("freshrss", bytes)).isFalse();
            var changed = new ManifestYamlReader().read(new ByteArrayResource(bytes));
            assertThat(changed.review()).isNull();
            assertThat(changed.badge()).isEmpty();
            assertThatThrownBy(() -> new ManifestValidator().validate(changed))
                    .isInstanceOf(ManifestValidationException.class).hasMessageContaining("supportLevel");
        }
        assertThat(BetaScope.allowsInstall("netdata")).isFalse();
    }

    @Test
    void explicitChoicesAndRuntimeLimitsAreNotReplacedByCatalogDefaults() {
        var catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        var memos = catalog.findById("memos").orElseThrow();
        for (String mode : List.of("local", "network", "private", "local-and-private")) {
            assertThat(InstallCustomizationResolver.accessMode(memos, new InstallOptionsRequest.AccessOptions(null, mode)))
                    .isEqualTo(mode);
        }
        assertThat(InstallCustomizationResolver.accessMode(memos, new InstallOptionsRequest.AccessOptions(false))).isEqualTo("network");
        assertThat(InstallCustomizationResolver.accessMode(memos, new InstallOptionsRequest.AccessOptions(true))).isEqualTo("local-and-private");
        var syncthing = catalog.findById("syncthing").orElseThrow();
        assertThatThrownBy(() -> InstallCustomizationResolver.accessMode(syncthing, new InstallOptionsRequest.AccessOptions(true, "local-and-private")))
                .hasMessageContaining("dashboard must stay");
        var vaultwarden = catalog.findById("vaultwarden").orElseThrow();
        assertThatThrownBy(() -> InstallCustomizationResolver.accessMode(vaultwarden, new InstallOptionsRequest.AccessOptions(false, "local")))
                .hasMessageContaining("private HTTPS");
        var adguard = catalog.findById("adguard-home").orElseThrow();
        assertThatThrownBy(() -> InstallCustomizationResolver.accessMode(adguard, new InstallOptionsRequest.AccessOptions(true, "private")))
                .hasMessageContaining("host networking");
    }

    @Test
    void eligibleAppsRenderOneUnprivilegedServiceWithManagedColdBackupStorage() throws Exception {
        var catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(properties);
        var renderer = new ComposeRenderer(layout);

        assertThat(BetaScope.CURRENT.apps()).hasSize(35);
        assertThat(BetaScope.CURRENT.apps().stream().filter(BetaScope.App::starter).map(BetaScope.App::id))
                .containsExactly("freshrss", "homepage", "syncthing");
        for (var app : BetaScope.CURRENT.apps()) {
            var manifest = catalog.findById(app.id()).orElseThrow();
            var runtime = manifest.runtime();
            assertThat(runtime.multiService()).as(app.id()).isFalse();
            assertThat(runtime.privileged()).as(app.id()).isFalse();
            assertThat(runtime.network()).as(app.id()).isNotEqualTo("host");
            assertThat(runtime.backupStrategy()).as(app.id()).isEqualTo("cold_file");
            assertThat(runtime.image()).as(app.id()).doesNotEndWith(":latest");
            assertThat(runtime.volumes()).as(app.id()).allMatch(v -> v.startsWith(runtime.runtimeRoot() + "/"));

            Path appRoot = new RuntimeDirectoryManager(layout).prepare(manifest);
            new CatalogPackageCopier().copyManifest(manifest, appRoot);
            new CatalogPackageCopier().copyProvisionedFiles(manifest, appRoot);
            Path compose = renderer.render(manifest, appRoot);
            var metadata = mock(RuntimeModels.AppRuntimeMetadata.class);
            when(metadata.mountContract()).thenReturn(ManagedStorageContractService.readComposeMounts(compose));
            var installed = new InstalledApp(app.id(), manifest.name(), "Ready", appRoot.toString(),
                    runtime.composeProject(), manifest.accessUrl(), Instant.EPOCH);
            var storage = new ManagedStorageContractService(new ManifestYamlReader(), new ManifestValidator(), null, null)
                    .require(installed, metadata, false);
            assertThat(storage.protectedPaths().keySet()).as(app.id()).containsExactlyInAnyOrderElementsOf(runtime.backupPaths());
            Map<?, ?> document = new Yaml().load(Files.readString(compose));
            assertThat((Map<?, ?>) document.get("services")).hasSize(1);
            for (String folder : runtime.backupPaths()) {
                assertThat(Files.isDirectory(appRoot.resolve(folder))).as(app.id() + "/" + folder).isTrue();
            }
            assertThat(Files.isRegularFile(Path.of("../frontend/public" + manifest.image()))).as(app.id()).isTrue();

            if (manifest.usage().privateHttpsRequired()) {
                assertThat(ComposeRenderer.scopedPorts(manifest, runtime.ports(), "private").getFirst())
                        .startsWith("127.0.0.1:");
            } else if (manifest.access().privateDashboard()) {
                assertThat(ComposeRenderer.scopedPorts(manifest, runtime.ports(), "network").getFirst())
                        .startsWith("127.0.0.1:");
            }
        }
    }
}
