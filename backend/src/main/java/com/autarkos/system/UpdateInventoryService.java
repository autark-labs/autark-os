package com.autarkos.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.UpdateInventoryModels.ContainerIdentity;
import com.autarkos.system.UpdateInventoryModels.ManagedApp;
import com.autarkos.system.UpdateInventoryModels.Snapshot;
import com.autarkos.system.UpdateInventoryModels.Verification;
import com.autarkos.system.UpdateInventoryModels.Violation;

@Service
public class UpdateInventoryService {

    static final int SCHEMA_VERSION = 2;

    private final InstalledAppRepository registry;
    private final ComposeProjects projects;
    private final InstanceIdentityService identityService;
    private final DockerInventoryService dockerInventory;
    private final RuntimeLayout runtimeLayout;

    public UpdateInventoryService(
            InstalledAppRepository registry,
            ComposeProjects projects,
            InstanceIdentityService identityService,
            DockerInventoryService dockerInventory,
            RuntimeLayout runtimeLayout) {
        this.registry = registry;
        this.projects = projects;
        this.identityService = identityService;
        this.dockerInventory = dockerInventory;
        this.runtimeLayout = runtimeLayout;
    }

    public Snapshot capture() {
        AutarkOsIdentity identity = identityService.current();
        Snapshot snapshot = snapshot(identity, dockerInventory.requireFresh());
        requireUsableSnapshot(snapshot);
        return snapshot;
    }

    public Verification verify(Snapshot before) {
        requireUsableSnapshot(before);
        AutarkOsIdentity identity = identityService.current();
        DockerInventorySnapshot inventory = dockerInventory.requireFresh();
        Snapshot after = snapshot(identity, inventory);
        Map<String, ManagedApp> currentById = new LinkedHashMap<>();
        for (ManagedApp app : after.managedApps()) {
            currentById.put(app.appId(), app);
        }

        List<Violation> violations = new ArrayList<>();
        verifyInstallationIdentity(before, after, violations);
        for (ManagedApp previous : before.managedApps()) {
            verifyApp(previous, currentById.remove(previous.appId()), violations);
        }
        for (String added : currentById.keySet()) {
            violations.add(new Violation(added, "registration_added", "absent", "managed",
                    "A managed app was added since the checkpoint."));
        }

        boolean safe = violations.isEmpty();
        String summary = safe
                ? "Verified that " + before.managedApps().size() + " managed app(s) retained their complete identity after the update."
                : "Update continuity verification found " + violations.size() + " managed-app identity violation(s).";
        return new Verification(
                SCHEMA_VERSION,
                Instant.now(),
                safe,
                summary,
                before,
                after,
                List.copyOf(violations));
    }

    private Snapshot snapshot(AutarkOsIdentity identity, DockerInventorySnapshot inventory) {
        List<ManagedApp> attestations = registry.findAllApps().stream()
                .map(app -> managedApp(app, inventory))
                .sorted(Comparator.comparing(ManagedApp::appId))
                .toList();
        return new Snapshot(
                SCHEMA_VERSION,
                Instant.now(),
                value(identity.instanceId()),
                value(identity.runtimeRoot()),
                value(identity.runtimeRootHash()),
                sha256(runtimeLayout.identityPath()),
                attestations);
    }

    private ManagedApp managedApp(InstalledApp app, DockerInventorySnapshot inventory) {
        var ownership = registry.ownershipFor(app.appId()).orElse(null);
        String instance = ownership == null ? "" : value(ownership.appInstanceId());
        return new ManagedApp(
                app.appId(),
                instance,
                ownership == null ? "" : value(ownership.autarkOsInstanceId()),
                value(app.runtimePath()),
                value(app.composeProject()),
                app.installedAt(),
                ownership == null ? null : ownership.createdAt(),
                verifiedRevision(app.appId()),
                containerIdentities(app.appId(), instance, app.composeProject(), inventory));
    }

    private String verifiedRevision(String id) {
        // Reuse the exact identity, Compose and environment checks that guard an app edit.
        try {
            return projects.verifiedRevision(id);
        } catch (IOException | IllegalArgumentException invalid) {
            // Capture must reject an unverifiable baseline. Verify reports the affected app.
            return "";
        }
    }

    private List<ContainerIdentity> containerIdentities(
            String appId,
            String appInstanceId,
            String composeProject,
            DockerInventorySnapshot inventory) {
        return inventory.containers().stream()
                .filter(container -> appId.equals(value(container.classification().appId()))
                        || appInstanceId.equals(value(container.classification().appInstanceId()))
                        || composeProject.equals(value(container.classification().composeProject())))
                .map(container -> new ContainerIdentity(
                        value(container.observed().name()),
                        container.classification().ownership().name().toLowerCase(java.util.Locale.ROOT),
                        value(container.classification().appInstanceId()),
                        value(container.observed().labels().get(DockerOwnershipService.INSTANCE_ID)),
                        value(container.observed().labels().get(DockerOwnershipService.RUNTIME_ROOT_HASH)),
                        value(container.classification().composeProject())))
                .sorted(Comparator.comparing(ContainerIdentity::name))
                .toList();
    }

    private void verifyInstallationIdentity(
            Snapshot before,
            Snapshot after,
            List<Violation> violations) {
        compare("", "owner_instance_changed", before.ownerInstanceId(), after.ownerInstanceId(),
                "The Autark-OS owner instance changed during the update.", violations);
        compare("", "runtime_root_changed", before.runtimeRoot(), after.runtimeRoot(),
                "The managed runtime root changed during the update.", violations);
        compare("", "runtime_root_hash_changed", before.runtimeRootHash(), after.runtimeRootHash(),
                "The managed runtime-root identity changed during the update.", violations);
        compare("", "identity_file_changed", before.identityFileSha256(), after.identityFileSha256(),
                "The installation identity file changed during the update.", violations);
    }

    private void verifyApp(
            ManagedApp previous,
            ManagedApp current,
            List<Violation> violations) {
        if (current == null) {
            violations.add(new Violation(previous.appId(), "registration_missing", "managed", "registration_missing",
                    "The managed app registration is missing."));
        } else if (current.ownershipCreatedAt() == null) {
            violations.add(new Violation(previous.appId(), "ownership_missing", "owned", "ownership_missing",
                    "The app ownership record is missing."));
        } else {
            String appId = previous.appId();
            compare(appId, "app_instance_changed", previous.appInstanceId(), current.appInstanceId(),
                    "The app-instance identity changed.", violations);
            compare(appId, "owner_instance_changed", previous.ownerInstanceId(), current.ownerInstanceId(),
                    "The app ownership record now belongs to a different Autark-OS instance.", violations);
            compare(appId, "runtime_path_changed", previous.runtimePath(), current.runtimePath(),
                    "The managed runtime path changed.", violations);
            compare(appId, "compose_project_changed", previous.composeProject(), current.composeProject(),
                    "The managed Compose project changed.", violations);
            compare(appId, "registration_replaced", instant(previous.registrationInstalledAt()), instant(current.registrationInstalledAt()),
                    "The installed-app registration was replaced.", violations);
            compare(appId, "ownership_record_replaced", instant(previous.ownershipCreatedAt()), instant(current.ownershipCreatedAt()),
                    "The ownership record was replaced.", violations);
            compare(appId, "compose_configuration_changed", previous.revision(), current.revision(),
                    "The approved Compose configuration or environment changed during the core update.", violations);
            if (!previous.containers().equals(current.containers())) {
                violations.add(new Violation(
                        appId,
                        "container_ownership_changed",
                        previous.containers().toString(),
                        current.containers().toString(),
                        "The app's container ownership identities changed during the core update."));
            }
        }
    }

    private void compare(
            String appId,
            String code,
            String expected,
            String actual,
            String message,
            List<Violation> violations) {
        if (!value(expected).equals(value(actual))) {
            violations.add(new Violation(appId, code, value(expected), value(actual), message));
        }
    }

    private void requireUsableSnapshot(Snapshot snapshot) {
        if (snapshot == null
                || snapshot.managedApps() == null
                || blank(snapshot.ownerInstanceId())
                || blank(snapshot.runtimeRoot())
                || blank(snapshot.runtimeRootHash())
                || snapshot.schemaVersion() != SCHEMA_VERSION
                || blank(snapshot.identityFileSha256())) {
            throw new IllegalArgumentException("The pre-update managed-app inventory is missing or unsupported.");
        }
        java.util.Set<String> appIds = new java.util.HashSet<>();
        for (ManagedApp app : snapshot.managedApps()) {
            if (!usableManagedApp(snapshot, app) || !appIds.add(app.appId())) {
                throw new IllegalArgumentException("The pre-update managed-app inventory contains an invalid attestation.");
            }
        }
    }

    private boolean usableManagedApp(Snapshot snapshot, ManagedApp app) {
        if (app == null
                || blank(app.appId())
                || !app.appId().equals(app.appInstanceId())
                || !snapshot.ownerInstanceId().equals(app.ownerInstanceId())
                || blank(app.runtimePath())
                || blank(app.composeProject())
                || app.registrationInstalledAt() == null
                || app.ownershipCreatedAt() == null
                || blank(app.revision())
                || app.containers() == null) {
            return false;
        }
        for (ContainerIdentity container : app.containers()) {
            if (container == null
                    || blank(container.name())
                    || !"owned".equals(container.ownershipState())
                    || !app.appInstanceId().equals(container.appInstanceId())
                    || !app.ownerInstanceId().equals(container.ownerInstanceId())
                    || !snapshot.runtimeRootHash().equals(container.runtimeRootHash())
                    || !app.composeProject().equals(container.composeProject())) {
                return false;
            }
        }
        return true;
    }

    private String sha256(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return "";
        }
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
        } catch (IOException | NoSuchAlgorithmException exception) {
            return "";
        }
    }

    private String instant(Instant value) {
        return value == null ? "" : value.toString();
    }

    private String value(String value) {
        return value == null ? "" : value.trim();
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
