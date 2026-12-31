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
        Instant nextRefreshAt) {

    /** Convenience projection only. The API has exactly one inventory. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public List<ComposeProjects.View> projects() {
        return applications.stream().filter(ApplicationView::managed).map(ApplicationView::project)
                .filter(java.util.Objects::nonNull).toList();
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
