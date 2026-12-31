package com.autarkos.apps;

import java.util.List;

import com.autarkos.api.AppOperationView;
import com.autarkos.api.AutarkOsIssue;
import com.autarkos.marketplace.install.AppRuntimeView;

public record ApplicationView(
        String id,
        String name,
        String category,
        String image,
        String summary,
        String description,
        ApplicationRelationship relationship,
        String catalogAvailability,
        String appInstanceId,
        AppOperationView operation,
        List<AutarkOsIssue> issues,
        String relationshipLabel,
        String relationshipDescription,
        String statusTone,
        String cardTone,
        ApplicationAction primaryAction,
        List<ApplicationAction> availableActions,
        AppRuntimeView runtime,
        ApplicationEvidence evidence,
        List<Launcher> launchers,
        boolean hiddenFromHome) {

    public record Launcher(String id, String name) { }

    @com.fasterxml.jackson.annotation.JsonProperty("project")
    public com.autarkos.marketplace.compose.ComposeProjects.View project() {
        return runtime == null ? null : runtime.project();
    }

    public boolean managed() {
        return relationship == ApplicationRelationship.MANAGED;
    }
}
