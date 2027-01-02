package com.autarkos.system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.host.HostModels;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.install.DockerResourceOwnership;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.marketplace.compose.ComposeProjects;
import java.util.Optional;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;

class UpdateInventoryServiceTests {

    private static final Instant NOW = Instant.parse("2026-09-12T12:00:00Z");

    @TempDir
    Path runtimeRoot;

    private RuntimeLayout runtimeLayout;
    private InstalledAppRepository registry;
    private ComposeProjects projects;
    private InstanceIdentityService identities;
    private DockerInventoryService docker;
    private AutarkOsIdentity identity;

    @BeforeEach
    void setUp() throws Exception {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        runtimeLayout = new RuntimeLayout(properties);
        registry = mock(InstalledAppRepository.class);
        projects = mock(ComposeProjects.class);
        identities = mock(InstanceIdentityService.class);
        docker = mock(DockerInventoryService.class);
        identity = new AutarkOsIdentity(
                "pos_current", "current", runtimeRoot.toString(), "sha256:runtime", NOW, 1);
        Files.createDirectories(runtimeLayout.configRoot());
        Files.writeString(runtimeLayout.identityPath(), "stable installation identity\n");
        when(identities.current()).thenReturn(identity);
    }

    @Test
    void evenAnEmptyCheckpointCannotReplaceAnAppInstalledLater() throws Exception {
        var added = attestation("homepage", "homepage", "autarkos_current_homepage");
        when(registry.findAllApps()).thenReturn(List.of()).thenReturn(List.of(added));
        when(docker.requireFresh()).thenReturn(inventory());
        var service = service();
        var result = service.verify(service.capture());
        assertThat(result.safe()).isFalse();
        assertThat(result.violations()).extracting(v -> v.code()).containsExactly("registration_added");
    }

    @Test
    void normalUpdateRetainsCompleteAttestationsAndContainerOwnership() throws Exception {
        var vaultwarden = attestation("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden");
        var homepage = attestation("homepage", "homepage", "autarkos_current_homepage");
        when(registry.findAllApps())
                .thenReturn(List.of(vaultwarden, homepage))
                .thenReturn(List.of(homepage, vaultwarden));
        DockerInventorySnapshot inventory = inventory(
                ownedContainer("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden"),
                ownedContainer("homepage", "homepage", "autarkos_current_homepage"));
        when(docker.requireFresh()).thenReturn(inventory, inventory);
        UpdateInventoryService service = service();

        var snapshot = service.capture();
        var verification = service.verify(snapshot);

        assertThat(snapshot.schemaVersion()).isEqualTo(2);
        assertThat(snapshot.managedApps()).extracting(app -> app.appId())
                .containsExactly("homepage", "vaultwarden");
        assertThat(snapshot.managedApps()).allSatisfy(app -> {
            assertThat(app.revision()).isEqualTo("approved-" + app.appId());
            assertThat(app.containers()).hasSize(1);
        });
        assertThat(verification.safe()).isTrue();
        assertThat(verification.summary()).contains("retained their complete identity");
        assertThat(verification.violations()).isEmpty();
    }

    @Test
    void unverifiableConfigurationCannotBecomeTheBaseline() throws Exception {
        var app = attestation("example", "example", "autarkos_current_example");
        when(registry.findAllApps()).thenReturn(List.of(app));
        when(docker.requireFresh()).thenReturn(inventory());
        when(projects.verifiedRevision("example")).thenThrow(new java.io.IOException("unavailable"));
        assertThatThrownBy(() -> service().capture())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("invalid attestation");
    }

    @Test
    void managedToRecoveryRequiredIsAnUpdateFailure() throws Exception {
        var before = attestation("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden");
        when(registry.findAllApps()).thenReturn(List.of(before)).thenReturn(List.of());
        DockerInventorySnapshot inventory = inventory(
                ownedContainer("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden"));
        when(docker.requireFresh()).thenReturn(inventory, inventory);
        UpdateInventoryService service = service();

        var verification = service.verify(service.capture());

        assertThat(verification.safe()).isFalse();
        assertThat(verification.violations()).singleElement().satisfies(violation -> {
            assertThat(violation.code()).isEqualTo("registration_missing");
            assertThat(violation.expected()).isEqualTo("managed");
            assertThat(violation.actual()).isEqualTo("registration_missing");
        });
    }

    @Test
    void missingOwnershipRecordIsReportedExactly() throws Exception {
        var before = attestation("homepage", "homepage", "autarkos_current_homepage");
        when(registry.findAllApps()).thenReturn(List.of(before));
        var ownership = registry.ownershipFor("homepage");
        when(registry.ownershipFor("homepage")).thenReturn(ownership).thenReturn(Optional.empty());
        DockerInventorySnapshot inventory = inventory(
                ownedContainer("homepage", "homepage", "autarkos_current_homepage"));
        when(docker.requireFresh()).thenReturn(inventory, inventory);

        var verification = service().verify(service().capture());

        assertThat(verification.safe()).isFalse();
        assertThat(verification.violations()).extracting(UpdateInventoryModels.Violation::code)
                .containsExactly("ownership_missing");
    }

    @Test
    void changedRevisionOrInvalidComposeFilesFailContinuity() throws Exception {
        var app = attestation("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden");
        when(registry.findAllApps()).thenReturn(List.of(app));
        DockerInventorySnapshot inventory = inventory(
                ownedContainer("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden"));
        when(docker.requireFresh()).thenReturn(inventory);
        UpdateInventoryService service = service();
        var before = service.capture();

        when(projects.verifiedRevision("vaultwarden")).thenReturn("changed")
                .thenThrow(new IllegalArgumentException("Project files changed."));
        for (int i = 0; i < 2; i++) {
            var verification = service.verify(before);
            assertThat(verification.safe()).isFalse();
            assertThat(verification.violations()).extracting(UpdateInventoryModels.Violation::code)
                    .containsExactly("compose_configuration_changed");
        }
    }

    @Test
    void changedContainerOwnershipFailsContinuity() throws Exception {
        var app = attestation("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden");
        when(registry.findAllApps()).thenReturn(List.of(app));
        when(docker.requireFresh()).thenReturn(
                inventory(ownedContainer("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden")),
                inventory(foreignContainer("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden")));
        UpdateInventoryService service = service();

        var verification = service.verify(service.capture());

        assertThat(verification.safe()).isFalse();
        assertThat(verification.violations()).extracting(UpdateInventoryModels.Violation::code)
                .containsExactly("container_ownership_changed");
        assertThat(verification.violations().getFirst().actual()).contains("ownershipState=foreign");
    }

    @Test
    void changedInstallationIdentityFileFailsContinuity() throws Exception {
        var app = attestation("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden");
        when(registry.findAllApps()).thenReturn(List.of(app));
        DockerInventorySnapshot inventory = inventory(
                ownedContainer("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden"));
        when(docker.requireFresh()).thenReturn(inventory);
        UpdateInventoryService service = service();
        var before = service.capture();

        Files.writeString(runtimeLayout.identityPath(), "replacement identity\n");
        var verification = service.verify(before);

        assertThat(verification.safe()).isFalse();
        assertThat(verification.violations()).extracting(UpdateInventoryModels.Violation::code)
                .containsExactly("identity_file_changed");
    }

    @Test
    void captureRejectsAmbiguousOrForeignManagedContainers() throws Exception {
        var app = attestation("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden");
        when(registry.findAllApps()).thenReturn(List.of(app));
        when(docker.requireFresh()).thenReturn(
                inventory(foreignContainer("vaultwarden", "vaultwarden", "autarkos_current_vaultwarden")));

        assertThatThrownBy(() -> service().capture())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid attestation");
    }

    private UpdateInventoryService service() {
        return new UpdateInventoryService(registry, projects, identities, docker, runtimeLayout);
    }

    private InstalledApp attestation(
            String appId,
            String appInstanceId,
            String composeProject) throws Exception {
        Path appRoot = runtimeRoot.resolve("projects").resolve(appId);
        InstalledApp app = new InstalledApp(
                appId,
                appId,
                "Stopped",
                appRoot.toString(),
                composeProject,
                NOW);
        RuntimeModels.InstalledAppOwnershipMetadata ownership = new RuntimeModels.InstalledAppOwnershipMetadata(
                appId,
                appInstanceId,
                appId,
                identity.instanceId(),
                appRoot.toString(),
                "installed",
                "owned",
                NOW,
                NOW);
        when(registry.ownershipFor(appId)).thenReturn(Optional.of(ownership));
        when(projects.verifiedRevision(appId)).thenReturn("approved-" + appId);
        return app;
    }

    private DockerInventorySnapshot inventory(DockerInventorySnapshot.Container... containers) {
        return DockerInventorySnapshot.available(NOW, identity.instanceId(), List.of(containers));
    }

    private DockerInventorySnapshot.Container ownedContainer(
            String appId,
            String appInstanceId,
            String composeProject) {
        return container(appId, appInstanceId, composeProject, identity.instanceId(),
                identity.runtimeRootHash(), DockerResourceOwnership.OWNED);
    }

    private DockerInventorySnapshot.Container foreignContainer(
            String appId,
            String appInstanceId,
            String composeProject) {
        return container(appId, appInstanceId, composeProject, "pos_foreign",
                "sha256:foreign", DockerResourceOwnership.FOREIGN);
    }

    private DockerInventorySnapshot.Container container(
            String appId,
            String appInstanceId,
            String composeProject,
            String ownerInstanceId,
            String runtimeRootHash,
            DockerResourceOwnership ownership) {
        Map<String, String> labels = Map.of(
                DockerOwnershipService.MANAGED, "true",
                DockerOwnershipService.APP_ID, appId,
                DockerOwnershipService.APP_INSTANCE_ID, appInstanceId,
                DockerOwnershipService.INSTANCE_ID, ownerInstanceId,
                DockerOwnershipService.RUNTIME_ROOT_HASH, runtimeRootHash,
                DockerOwnershipService.COMPOSE_PROJECT, composeProject);
        return new DockerInventorySnapshot.Container(
                new HostModels.HostDockerContainer(appId, appId + ":1.0.0", "Up", labels, ""),
                new RuntimeModels.DockerResourceClassification(ownership, appId, appInstanceId, composeProject));
    }
}
