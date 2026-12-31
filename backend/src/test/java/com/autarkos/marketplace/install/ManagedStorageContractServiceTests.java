package com.autarkos.marketplace.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;

import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.host.HostModels;
import com.autarkos.marketplace.catalog.ManifestValidator;
import com.autarkos.marketplace.catalog.ManifestYamlReader;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.testsupport.DockerInventoryTestData;

class ManagedStorageContractServiceTests {

    @TempDir
    Path tempDir;

    @Test
    void sharesLiveEvidenceOnlyWithinOneReportAndFailsClosedOnRefresh() throws Exception {
        Path root = prepareRuntime();
        var app = app(root);
        var metadata = metadata(ManagedStorageContractService.readComposeMounts(root.resolve("compose.yaml")));
        var captures = new AtomicInteger();
        var inventory = DockerInventoryTestData.service(() -> captures.incrementAndGet() == 1
                ? DockerInventoryTestData.empty() : DockerInventoryTestData.unavailable("offline"));
        var service = new ManagedStorageContractService(new ManifestYamlReader(), new ManifestValidator(),
                inventory, new AppRuntimeMetadataReader());

        assertThat(service.assessOrphans(List.of())).isEmpty();
        var check = service.storageCheckForReport();
        assertThat(captures.get()).isZero();
        check.accept(app, metadata);
        check.accept(app, metadata);
        assertThat(captures.get()).isOne();
        assertThatThrownBy(() -> service.require(app, metadata, true)).hasMessageContaining("offline");
        var refresh = service.storageCheckForReport();
        assertThatThrownBy(() -> refresh.accept(app, metadata)).hasMessageContaining("offline");
        assertThatThrownBy(() -> refresh.accept(app, metadata)).hasMessageContaining("offline");
        assertThat(captures.get()).isEqualTo(3);
    }

    @Test
    void provesSavedComposeMetadataAndLiveMountsAsOneContract() throws Exception {
        Path appRoot = prepareRuntime();
        List<RuntimeModels.ManagedMount> mounts = ManagedStorageContractService.readComposeMounts(appRoot.resolve("compose.yaml"));
        InstalledApp app = app(appRoot);
        RuntimeModels.AppRuntimeMetadata metadata = metadata(mounts);
        HostModels.HostDockerContainer container = new HostModels.HostDockerContainer(
                "vaultwarden", "vaultwarden/server:latest", "Up 2 minutes",
                Map.of("com.docker.compose.service", "vaultwarden"), "",
                List.of(new HostModels.HostDockerMount("bind", appRoot.resolve("data").toString(), "/data", false)));
        DockerInventorySnapshot snapshot = DockerInventorySnapshot.available(
                Instant.parse("2026-06-20T12:00:00Z"), "current-instance",
                List.of(new DockerInventorySnapshot.Container(
                        container,
                        new RuntimeModels.DockerResourceClassification(
                                DockerResourceOwnership.OWNED, "vaultwarden", "appinst_vaultwarden", "autarkos_current_vaultwarden"))));

        ManagedStorageContractService.Contract contract = service(snapshot).require(app, metadata, true);

        assertThat(contract.protectedPaths()).containsEntry("data", appRoot.resolve("data"));
    }

    @Test
    void blocksAContainerWhoseLiveMountDoesNotMatchTheRecordedContract() throws Exception {
        Path appRoot = prepareRuntime();
        List<RuntimeModels.ManagedMount> mounts = ManagedStorageContractService.readComposeMounts(appRoot.resolve("compose.yaml"));
        HostModels.HostDockerContainer container = new HostModels.HostDockerContainer(
                "vaultwarden", "vaultwarden/server:latest", "Up 2 minutes",
                Map.of("com.docker.compose.service", "vaultwarden"), "",
                List.of(new HostModels.HostDockerMount("bind", tempDir.resolve("wrong-data").toString(), "/data", false)));
        DockerInventorySnapshot snapshot = DockerInventorySnapshot.available(
                Instant.parse("2026-06-20T12:00:00Z"), "current-instance",
                List.of(new DockerInventorySnapshot.Container(
                        container,
                        new RuntimeModels.DockerResourceClassification(
                                DockerResourceOwnership.OWNED, "vaultwarden", "appinst_vaultwarden", "autarkos_current_vaultwarden"))));

        var contracts = service(snapshot);
        assertThatThrownBy(() -> contracts.verifyLive(app(appRoot), mounts, snapshot))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("live container does not use its recorded durable storage");
        assertThatThrownBy(() -> contracts.require(app(appRoot), metadata(mounts), true))
                .isInstanceOf(InstallationException.class)
                .hasMessageContaining("live container does not use its recorded durable storage");
    }

    @Test
    void refusesChangedServiceImagesEvenWhenEveryDataMountStillMatches() throws Exception {
        var root = tempDir.resolve("apps/paperless-ngx");
        Files.createDirectories(root);
        var resource = new ClassPathResource("orphan-storage/paperless-ngx.yaml");
        try (var source = resource.getInputStream()) {
            Files.copy(source, root.resolve("manifest.yaml"));
        }
        var manifest = new ManifestYamlReader().read(resource);
        var compose = root.resolve("compose.yaml");
        var yaml = new StringBuilder("services:\n");
        for (var service : manifest.runtime().services()) {
            yaml.append("  ").append(service.name()).append(":\n    image: ").append(service.image()).append("\n    volumes:\n");
            for (String volume : service.volumes()) {
                yaml.append("      - ").append(volume.replace(manifest.runtime().runtimeRoot(), root.toString())).append("\n");
            }
        }
        Files.writeString(compose, yaml);
        var app = new InstalledApp(manifest.id(), "Paperless", "Ready", root.toString(), "project", Instant.now());
        var metadata = new RuntimeModels.AppRuntimeMetadata("appinst_archive", manifest.id(), "current-instance", "project",
                manifest.version(), Instant.now(), ManagedStorageContractService.readComposeMounts(compose));
        var contracts = service(DockerInventorySnapshot.available(Instant.now(), "current-instance", List.of()));
        assertThat(contracts.require(app, metadata, false).protectedPaths()).containsKeys("postgres", "media");

        var older = new RuntimeModels.AppRuntimeMetadata("appinst_archive", manifest.id(), "current-instance", "project",
                "older", Instant.now(), metadata.mountContract());
        assertThatThrownBy(() -> contracts.require(app, older, false)).hasMessageContaining("service versions");

        var saved = Files.readString(compose);
        Files.writeString(compose, saved.replace("services:\n", "services:\n  extra:\n    image: example.invalid/extra:1\n"));
        assertThatThrownBy(() -> contracts.require(app, metadata, false)).hasMessageContaining("saved services");
        for (var dependency : manifest.runtime().services()) {
            Files.writeString(compose, saved.replace(dependency.image(), "example.invalid/service:other"));
            assertThatThrownBy(() -> contracts.require(app, metadata, false))
                    .isInstanceOf(InstallationException.class).hasMessageContaining("image");
        }
    }

    private Path prepareRuntime() throws Exception {
        Path appRoot = tempDir.resolve("vaultwarden").toAbsolutePath().normalize();
        Files.createDirectories(appRoot.resolve("data"));
        try (var source = new ClassPathResource("orphan-storage/vaultwarden.yaml").getInputStream()) {
            Files.copy(source, appRoot.resolve("manifest.yaml"));
        }
        Files.writeString(appRoot.resolve("compose.yaml"), """
                services:
                  vaultwarden:
                    image: vaultwarden/server:latest
                    volumes:
                      - "%s:/data"
                """.formatted(appRoot.resolve("data")));
        return appRoot;
    }

    private ManagedStorageContractService service(DockerInventorySnapshot snapshot) {
        return new ManagedStorageContractService(
                new ManifestYamlReader(),
                new ManifestValidator(),
                DockerInventoryTestData.service(snapshot),
                new AppRuntimeMetadataReader());
    }

    private InstalledApp app(Path appRoot) {
        return new InstalledApp("vaultwarden", "Vaultwarden", "Ready", appRoot.toString(),
                "autarkos_current_vaultwarden", Instant.parse("2026-06-20T12:00:00Z"));
    }

    private RuntimeModels.AppRuntimeMetadata metadata(List<RuntimeModels.ManagedMount> mounts) {
        return new RuntimeModels.AppRuntimeMetadata(
                "appinst_vaultwarden", "vaultwarden", "current-instance", "autarkos_current_vaultwarden",
                "1.36.0", Instant.parse("2026-06-20T12:00:00Z"), mounts);
    }
}
