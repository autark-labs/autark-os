package com.autarkos.marketplace.install;

import java.time.Instant;

import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.install.models.RuntimeModels;

final class InstalledApps {

    private InstalledApps() {
    }

    static InstalledApp app(InstalledAppEntity entity) {
        return new InstalledApp(
                entity.appId(),
                entity.appName(),
                entity.status(),
                entity.runtimePath(),
                entity.composeProject(),
                Instant.parse(entity.installedAt()));
    }

    static RuntimeModels.InstalledAppOwnershipMetadata ownership(InstalledAppEntity entity) {
        return new RuntimeModels.InstalledAppOwnershipMetadata(
                entity.appId(),
                valueOr(entity.appInstanceId(), ""),
                valueOr(entity.catalogAppId(), entity.appId()),
                valueOr(entity.autarkOsInstanceId(), ""),
                valueOr(entity.runtimePathOrHash(), entity.runtimePath()),
                valueOr(entity.installState(), entity.status()),
                valueOr(entity.ownershipStatus(), "ownership_uncertain"),
                instant(valueOr(entity.createdAt(), entity.installedAt())),
                instant(valueOr(entity.updatedAt(), entity.installedAt())));
    }

    static InstallModels.InstallSettings settings(InstallSettingsRow row) {
        return new InstallModels.InstallSettings(
                row.getAccessUrl(),
                row.getPrivateAccessUrl(),
                row.getTailscaleEnabled() == 1,
                row.getDesiredAccessMode(),
                row.getPrivateAccessRequirement(),
                row.getExpectedLocalPort(),
                row.getExpectedProtocol(),
                instant(row.getLastAccessCheckAt()),
                instant(row.getLastSuccessfulAccessAt()),
                instant(row.getLastRepairAttemptAt()),
                row.getLastRepairStatus(),
                row.getAutoRepairEnabled() == 1);
    }

    static AppEvent event(AppEventRow row) {
        return new AppEvent(
                row.getId(),
                row.getAppId(),
                row.getEventType(),
                row.getMessage(),
                Instant.parse(row.getCreatedAt()));
    }

    static AppHealthSnapshot healthSnapshot(AppHealthRow row) {
        return new AppHealthSnapshot(
                row.getAppId(),
                row.getStatus(),
                valueOr(row.getMessage(), row.getStatus()),
                valueOr(row.getDetail(), ""),
                valueOr(row.getDockerStatus(), row.getStatus()),
                valueOr(row.getLocalAccessStatus(), "not_checked"),
                valueOr(row.getPrivateAccessStatus(), "not_checked"),
                row.getStartupGrace() == 1,
                Instant.parse(row.getCheckedAt()));
    }

    private static Instant instant(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return Instant.parse(value);
    }

    private static String valueOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    interface InstallSettingsRow {
        String getAccessUrl();

        String getPrivateAccessUrl();

        int getTailscaleEnabled();

        String getDesiredAccessMode();

        String getPrivateAccessRequirement();

        Integer getExpectedLocalPort();

        String getExpectedProtocol();

        String getLastAccessCheckAt();

        String getLastSuccessfulAccessAt();

        String getLastRepairAttemptAt();

        String getLastRepairStatus();

        int getAutoRepairEnabled();
    }

    interface AppEventRow {
        long getId();

        String getAppId();

        String getEventType();

        String getMessage();

        String getCreatedAt();
    }

    interface AppHealthRow {
        String getAppId();

        String getStatus();

        String getMessage();

        String getDetail();

        String getDockerStatus();

        String getLocalAccessStatus();

        String getPrivateAccessStatus();

        int getStartupGrace();

        String getCheckedAt();
    }
}
