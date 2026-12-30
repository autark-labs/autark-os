package com.autarkos.marketplace.catalog;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import org.springframework.mock.env.MockEnvironment;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.autarkos.activity.ActivityLogService;
import com.autarkos.apps.*;
import com.autarkos.apps.recovery.AppRecoveryService;
import com.autarkos.backups.BackupService;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.api.MarketplaceExceptionHandler;
import com.autarkos.marketplace.install.*;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.ProjectSettingsRepository;
import com.autarkos.testsupport.DockerInventoryTestData;
import com.autarkos.testsupport.JpaTestRepositories;
import com.fasterxml.jackson.databind.ObjectMapper;

class CommunityCatalogTests {
    private static final String ID = "it-tools";
    @TempDir Path root;
    private RuntimeLayout layout;
    private byte[] bytes;

    @BeforeEach
    void load() throws Exception {
        bytes = new ClassPathResource("community/it-tools.json").getContentAsByteArray();
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        layout = new RuntimeLayout(properties);
    }

    private MarketplaceCatalogService approved(byte[] definition) {
        return new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator(), "x86_64",
                Map.of(ID, CatalogReview.digest(definition)), List.of(definition));
    }

    private byte[] replace(String before, String after) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        assertThat(text).contains(before);
        return text.replace(before, after).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] withFolder() {
        return replace("\"folders\": []", "\"folders\": [{\"name\":\"data\",\"target\":\"/data\"}]");
    }

    private byte[] managed() {
        return new String(withFolder(), StandardCharsets.UTF_8)
                .replace("/data\"", "/music\"")
                .replace("\"repository\":", "\"registry\":\"ghcr.io\", \"repository\":")
                .replace("\"settings\": []", "\"settings\": [\"PUID\",\"PGID\",\"TZ\"]")
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void providerSettingsAndRegistryAreReviewedAndBoundToThePlan() throws Exception {
        var recipe = CommunityDefinition.parse(managed());
        var runtime = recipe.manifest().runtime();
        assertThat(runtime.image()).startsWith("ghcr.io/corentinth/it-tools@sha256:");
        assertThat(runtime.environment()).containsExactly("PUID=1000", "PGID=1000", "TZ=Etc/UTC");
        assertThat(recipe.changesFrom(bytes)).anyMatch(s -> s.contains("ghcr.io/"))
                .anyMatch(s -> s.contains("TZ=Etc/UTC")).anyMatch(s -> s.contains("/music"));
    }

    @Test
    void rejectsUnsafeDefinitionsEvenWhenPinned() {
        for (var candidate : List.of(
                replace("\"amd64\", ", ""),
                replace("\"architectures\"", "\"other\""),
                replace("sha256:", "mutable:"),
                replace("\"repository\":", "\"registry\":\"other.test\",\"repository\":"),
                replace("\"repository\":", "\"registry\":null,\"repository\":"),
                replace("\"settings\": []", "\"settings\": [\"PUID\"]"),
                replace("\"settings\": []", "\"settings\": [\"PUID=0\",\"PGID\"]"),
                replace("\"settings\": []", "\"settings\": [\"PUID\",\"PGID\",\"PATH\"]"),
                replace("\"folders\": []", "\"folders\": [{\"name\":\"files\",\"target\":\"/downloads/../etc\"}]"),
                replace("\"probe\":", "\"privileged\": true, \"probe\":"),
                replace("\"probe\":", "\"verified\": true, \"probe\":"),
                replace("\"probe\":", "\"network\": \"host\", \"probe\":"),
                replace("\"probe\":", "\"command\": \"run\", \"probe\":"),
                replace("\"folders\": []", "\"folders\": [{\"name\":\"data\",\"target\":\"/var/run/docker.sock\"}]"),
                replace("\"folders\": []", "\"folders\": [{\"name\":\"../escape\",\"target\":\"/data\"}]"),
                replace("\"secrets\": []", "\"secrets\": [\"password\"]"),
                replace("https://", "http://"))) {
            assertThatThrownBy(() -> CommunityDefinition.read(candidate, Map.of(ID, CatalogReview.digest(candidate)), "amd64"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> CommunityDefinition.read(bytes, Map.of(), "amd64")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void generatedSecretReviewAcceptsOnlyDistinctNamesAndHasNoSideEffects() throws Exception {
        for (String input : List.of("null", "[\"PATH\"]", "[\"LD_PRELOAD\"]", "[\"APP_KEY=value\"]",
                "[\"APP_KEY\",\"APP_KEY\"]", "[null]", "[{\"value\":\"APP_KEY\"}]", "[\"app_secret\"]")) {
            var rejected = replace("\"secrets\": []", "\"secrets\": [], \"generatedSecrets\": " + input);
            assertThatThrownBy(() -> CommunityDefinition.parse(rejected)).isInstanceOf(IllegalArgumentException.class);
        }
        var definition = replace("\"secrets\": []", "\"secrets\": [], \"generatedSecrets\": [\"APP_KEY\"]");
        assertThat(CommunityDefinition.parse(definition).changesFrom(bytes)).hasSize(1);
        assertThat(layout.appRoot(ID).resolve(".autark-secrets.env")).doesNotExist();
    }

    @Test
    void controlledBetaAndUntrustedRequestsCannotBypassAdmission() throws Exception {
        var beta = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        var collision = replace("it-tools", "grafana");
        var duplicate = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator(), "aarch64",
                Map.of("grafana", CatalogReview.digest(collision), ID, CatalogReview.digest(bytes)), List.of(collision, bytes));
        assertThat(duplicate.requireInstall(ID).hostArchitecture()).isEqualTo("arm64");
        assertThat(duplicate.findById("grafana")).isEqualTo(beta.findById("grafana"));
        assertThat(duplicate.allowsInstall("grafana")).isFalse();
        var untrusted = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator(), "amd64",
                Map.of(ID, "stale"), List.of(bytes));
        for (var catalog : List.of(beta, untrusted)) {
            assertThat(catalog.findAll().stream().filter(app -> catalog.allowsInstall(app.id()))).hasSize(35);
        }
    }

    @Test
    void startupIsSeparateFromVersionHostAndLifecycleEvidence() {
        var catalog = approved(bytes);
        var app = catalog.findById("homepage").orElseThrow();
        var policy = catalog.requireInstall(app.id());
        assertThat(app.review().startupCheck()).isNotNull();
        assertThat(policy.verified()).isFalse();
        assertThat(policy.checkedOn()).isNull();
        assertThat(policy.capabilities().restore()).isEqualTo("unknown");
        String pin = CatalogReview.CURRENT.definitions().get(app.id());
        var proof = new CatalogReview.Qualification(app.version(), "amd64", "2026-12-20", "team", pin, true, true, true, true, true, true);
        var review = new CatalogReview(app.review(), CatalogReview.CURRENT.definitions(), Map.of(app.id(), List.of(proof)));
        assertThat(review.qualification(app, "amd64").verified()).isTrue();
        assertThat(review.qualification(app, "arm64")).isNull();
        assertThat(new CatalogReview.Qualification(app.version(), "amd64", proof.checkedOn(), "team", pin, true, true, true, true, true, false)
                .verified()).isFalse();
        assertThat(new CatalogReview(app.review(), Map.of(app.id(), "different-digest"), review.qualifications())
                .qualification(app, "amd64")).isNull();
        var wrong = new CatalogReview.Qualification("old", "amd64", proof.checkedOn(), "team", pin, true, true, true, true, true, true);
        assertThat(new CatalogReview(app.review(), review.definitions(), Map.of(app.id(), List.of(wrong)))
                .qualification(app, "amd64")).isNull();
    }

    @Test
    void savedReleaseCanProveStorageAfterCatalogWithdrawal() throws Exception {
        for (var definition : List.of(bytes, withFolder(), managed())) {
            var catalog = approved(definition);
            var app = catalog.findById(ID).orElseThrow();
            var folder = Files.createDirectories(layout.appRoot(ID));
            new CatalogPackageCopier(catalog).copyManifest(app, folder);
            var storage = new ManagedStorageContractService(new ManifestYamlReader(), new ManifestValidator(), null, null);
            assertThat(storage.findManifest(folder)).contains(app);
            var resolver = new InstallCustomizationResolver(new PortAllocator(), JpaTestRepositories.defaultProjectSettings());
            var compose = new ComposeRenderer(layout).render(app, folder, resolver.resolve(app, null));
            assertThat(Files.readString(compose)).contains(app.runtime().image(), "127.0.0.1:");
            var installed = new InstalledApp(ID, app.name(), "running", folder.toString(), app.runtime().composeProject(), "", Instant.now());
            var metadata = new RuntimeModels.AppRuntimeMetadata("app", ID, "host", installed.composeProject(), app.version(),
                    installed.installedAt(), ManagedStorageContractService.readComposeMounts(compose));
            assertThat(storage.require(installed, metadata, false).protectedPaths().keySet())
                    .containsExactlyElementsOf(app.runtime().backupPaths());
            String yaml = Files.readString(compose);
            if (!app.runtime().environment().isEmpty()) {
                Files.writeString(compose, yaml.replace("PUID=1000", "PUID=0"));
                assertThatThrownBy(() -> storage.require(installed, metadata, false)).isInstanceOf(InstallationException.class);
            }
            Files.writeString(compose, yaml.replace("    image:", "    env_file: ./unreviewed\n    image:"));
            assertThatThrownBy(() -> storage.require(installed, metadata, false)).isInstanceOf(InstallationException.class);
            Files.writeString(compose, "services: {}");
            assertThatThrownBy(() -> storage.require(installed, metadata, false)).isInstanceOf(InstallationException.class);
        }
    }

    @Test
    void managedIdentityCannotClaimALinkedFolder() throws Exception {
        var app = approved(managed()).findById(ID).orElseThrow();
        var appRoot = Files.createDirectories(layout.appRoot(ID));
        Files.setPosixFilePermissions(appRoot, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        var target = Files.createDirectory(root.resolve("unrelated"));
        var owner = Files.getOwner(target);
        Files.createSymbolicLink(appRoot.resolve("data"), target);
        assertThatThrownBy(() -> new RuntimeDirectoryManager(layout).prepare(app))
                .isInstanceOf(InstallationException.class).hasMessageContaining("retained folder");
        assertThat(Files.getOwner(target)).isEqualTo(owner);
        assertThat(target).isEmptyDirectory();
    }

    @Test
    void recipeBatchHasStableDistinctPreferredPorts() {
        var ports = new java.util.HashSet<String>();
        for (var name : List.of(ID, "adminer", "drawio", "openspeedtest", "custom-toolbox")) {
            byte[] raw = name.equals(ID) ? bytes : replace(ID, name);
            var app = CommunityDefinition.parse(raw).manifest();
            var port = app.runtime().ports().getFirst().split(":")[0];
            assertThat(ports.add(port)).isTrue();
            assertThat(app.accessUrl()).isEqualTo("http://localhost:" + port);
            assertThat(CommunityDefinition.parse(raw).manifest().runtime().ports()).isEqualTo(app.runtime().ports());
        }
    }

    @Test
    void withdrawnListingStaysManagedWithoutAnInstallAction() {
        var catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator());
        var saved = approved(bytes).findById(ID).orElseThrow();
        var app = new InstalledApp(ID, saved.name(), "stopped", root.toString(), "autark-os-it-tools", "", Instant.now());
        var repository = mock(InstalledAppRepository.class);
        when(repository.findAllApps()).thenReturn(List.of(app));
        var managed = mock(ManagedAppAttestationService.class);
        when(managed.attest((InstalledApp) null)).thenReturn(new ManagedAppAttestationService.Result(false, "missing", "", null, null, null));
        when(managed.attest(app)).thenReturn(new ManagedAppAttestationService.Result(true, "managed", "", app,
                mock(RuntimeModels.InstalledAppOwnershipMetadata.class), null));
        when(managed.installedCommunityRelease(app)).thenReturn(java.util.Optional.of(saved));
        var runtime = mock(AppRuntimeView.class);
        when(runtime.appId()).thenReturn(ID);
        when(runtime.state()).thenReturn(ApplicationRuntimeState.STOPPED);
        var backups = mock(BackupService.class);
        when(backups.inventoryBackupCheck(any())).thenReturn(ignored -> "Independent backups required");
        var inventory = new ApplicationInventoryService(catalog, repository, managed, mock(AppRecoveryService.class),
                backups, mock(ProjectSettingsRepository.class));
        var view = inventory.apps(DockerInventoryTestData.empty(), List.of(), List.of(runtime), Map.of())
                .stream().filter(item -> ID.equals(item.id())).findFirst().orElseThrow();
        assertThat(view.relationship()).isEqualTo(ApplicationRelationship.MANAGED);
        assertThat(view.availableActions()).extracting(ApplicationAction::id).contains("start").doesNotContain("install_copy");
        assertThat(catalog.allowsInstall(ID)).isFalse();

        var newer = approved(replace("IT-Tools", "Changed upstream title"));
        assertThat(newer.findById(ID).orElseThrow().name()).isEqualTo("Changed upstream title");
        var updated = new ApplicationInventoryService(newer, repository, managed, mock(AppRecoveryService.class),
                backups, mock(ProjectSettingsRepository.class));
        var installed = updated.apps(DockerInventoryTestData.empty(), List.of(), List.of(runtime), Map.of())
                .stream().filter(item -> ID.equals(item.id())).findFirst().orElseThrow();
        assertThat(installed.name()).isEqualTo(saved.name());
    }

    private final ObjectMapper mapper = new ObjectMapper();

    private byte[] index(long expires, List<String> revoked, Map<String, byte[]> entries) throws Exception {
        return mapper.writeValueAsBytes(Map.of("schemaVersion", 1, "revision", 1, "expires", expires,
                "revoked", revoked, "definitions", entries));
    }

    private MockEnvironment signed(byte[] data) throws Exception {
        var key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(key.getPrivate());
        signer.update(data);
        Path snapshot = Files.write(root.resolve("signed.json"),
                mapper.writeValueAsBytes(Map.of("payload", data, "signature", signer.sign())));
        return new MockEnvironment().withProperty("AUTARK_CATALOG_COMMUNITY_FILE", snapshot.toString())
                .withProperty("AUTARK_CATALOG_COMMUNITY_KEY", Base64.getEncoder().encodeToString(key.getPublic().getEncoded()))
                .withProperty("AUTARK_CATALOG_COMMUNITY_REVISION", "1");
    }

    @Test
    void signedCatalogRejectsTamperingExpiryWithdrawalAndRollback() throws Exception {
        long expiry = Instant.now().plusSeconds(3600).getEpochSecond();
        var data = index(expiry, List.of(), Map.of(ID, bytes));
        var env = signed(data);
        var catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator(), env);
        assertThat(catalog.requireInstall(ID).definitionDigest()).isEqualTo(CatalogReview.digest(bytes));
        var snapshot = Path.of(env.getRequiredProperty("AUTARK_CATALOG_COMMUNITY_FILE"));
        var envelope = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(snapshot.toFile());
        envelope.put("payload", index(expiry, List.of(), Map.of(ID, withFolder())));
        Files.write(snapshot, mapper.writeValueAsBytes(envelope));
        assertThatThrownBy(() -> catalog.checkRecipe(ID)).hasMessageContaining("changed");
        assertThat(RecipeCatalog.load(env).definitions()).isEmpty();
        assertThat(RecipeCatalog.load(signed(data).withProperty("AUTARK_CATALOG_COMMUNITY_REVISION", "2")).definitions()).isEmpty();
        assertThat(RecipeCatalog.load(signed(index(1, List.of(), Map.of(ID, bytes)))).definitions()).isEmpty();
        assertThat(RecipeCatalog.load(signed(index(expiry, List.of(ID), Map.of(ID, bytes)))).definitions()).isEmpty();
        assertThat(RecipeCatalog.load(signed(index(expiry, List.of(), Map.of("custom-test", bytes)))).definitions()).isEmpty();
        Files.delete(snapshot);
        assertThat(RecipeCatalog.load(env).definitions()).isEmpty();
        assertThat(catalog.allowsInstall("homepage")).isTrue();
    }

    @Test
    void privateRecipeUsesOwnerPinSameReviewAndNoPublicListing() throws Exception {
        var id = "custom-it-tools";
        var definition = replace(ID, id);
        var data = index(0, List.of(), Map.of(id, definition, ID, bytes));
        var file = Files.write(root.resolve("owner.json"), data);
        var env = new MockEnvironment().withProperty("AUTARK_CATALOG_CUSTOM_FILE", file.toString())
                .withProperty("AUTARK_CATALOG_CUSTOM_SHA256", CatalogReview.digest(data));
        var catalog = new MarketplaceCatalogService(new ManifestYamlReader(), new ManifestValidator(), env);
        assertThat(catalog.allowsInstall(ID)).isFalse();
        assertThat(catalog.requireInstall(id).source()).isEqualTo("custom");
        Files.writeString(file, "{}");
        assertThat(RecipeCatalog.load(env).definitions()).isEmpty();
    }
}
