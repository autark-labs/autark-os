package com.autarkos.apps;

import java.time.Instant;
import java.util.List;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.marketplace.compose.ComposeProjects;

public record ApplicationState(
        List<ApplicationView> applications,
        Instant updatedAt,
        String refreshStatus,
        Instant refreshStartedAt,
        Instant refreshCompletedAt,
        boolean stale,
        String lastError,
        Instant nextRefreshAt,
        List<ComposeProjects.View> projects) {

    public ApplicationState(List<ApplicationView> applications, Instant updatedAt, String refreshStatus,
            Instant refreshStartedAt, Instant refreshCompletedAt, boolean stale, String lastError, Instant nextRefreshAt) {
        this(applications, updatedAt, refreshStatus, refreshStartedAt, refreshCompletedAt, stale, lastError, nextRefreshAt, List.of());
    }

    public ApplicationState(
            List<ApplicationView> applications,
            Instant updatedAt) {
        this(
                applications,
                updatedAt,
                AutarkOsStates.SnapshotState.IDLE,
                updatedAt,
                updatedAt,
                false,
                "",
                null);
    }
}
