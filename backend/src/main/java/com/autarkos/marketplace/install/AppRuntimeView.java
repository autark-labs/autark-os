package com.autarkos.marketplace.install;

import java.time.Instant;
import java.util.List;

import com.autarkos.apps.ApplicationRuntimeState;
import com.autarkos.marketplace.install.models.AccessModels;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.ReliabilityModels;

/** Runtime facts for an app owned by this Autark-OS instance. */
public record AppRuntimeView(
        String appId,
        String appName,
        String category,
        String description,
        String version,
        String image,
        ApplicationRuntimeState state,
        String runtimePath,
        String composeProject,
        String accessUrl,
        AccessModels.AppAccessRoute accessRoute,
        AccessModels.AccessDesiredState desiredAccess,
        AccessModels.AccessObservedState observedAccess,
        Instant installedAt,
        String lastBackup,
        String backupProtection,
        InstallModels.InstallSettings settings,
        AppHealthSnapshot healthSnapshot,
        ReliabilityModels.AppRemediationView remediation,
        List<AppEvent> recentEvents,
        @com.fasterxml.jackson.annotation.JsonIgnore com.autarkos.marketplace.compose.ComposeProjects.View project) {
}
