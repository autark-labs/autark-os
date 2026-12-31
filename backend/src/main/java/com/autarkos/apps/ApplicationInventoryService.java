package com.autarkos.apps;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.autarkos.api.AppOperationView;
import com.autarkos.api.AutarkOsAction;
import com.autarkos.api.AutarkOsIssue;
import com.autarkos.api.AutarkOsIssueFactory;
import com.autarkos.api.AutarkOsStates;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.host.ObservedService;
import com.autarkos.marketplace.install.AppRuntimeView;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.marketplace.install.DockerOwnershipService;

@Service
public class ApplicationInventoryService {
    private final InstalledAppRepository repository;
    private final DockerOwnershipService owner;

    public ApplicationInventoryService(InstalledAppRepository repository, DockerOwnershipService owner) {
        this.repository = repository;
        this.owner = owner;
    }

    public List<ApplicationView> apps(DockerInventorySnapshot inventory, List<ObservedService> evidence,
            List<AppRuntimeView> runtimes, Map<String, AppOperationView> operations) {
        var result = new java.util.LinkedHashMap<String, ApplicationView>();
        var launchers = repository.activeLaunchers().stream()
                .collect(Collectors.groupingBy(InstalledAppRepository.LauncherRow::getAppId));
        for (var runtime : runtimes) {
            var id = runtime.appId();
            var operation = operations.getOrDefault(id, AppOperationView.idle());
            var shortcuts = launchers.getOrDefault(id, List.of()).stream()
                    .filter(row -> id.equals(row.getAppInstanceId()))
                    .map(row -> new ApplicationView.Launcher(row.getLauncherId(), row.getName())).toList();
            var manage = new ApplicationAction("manage", "Manage", "route", myAppsFocusHref("managed", id), null, false, "");
            var issues = issues(runtime, operation);
            String tone = issues.isEmpty() ? "success" : "warning";
            result.put(id, new ApplicationView(id, runtime.appName(), runtime.category(), runtime.image(),
                    runtime.description(), runtime.description(), ApplicationRelationship.MANAGED,
                    runtime.project() == null ? null : runtime.project().template(), id,
                    operation, issues, "Installed", "Managed by this Autark-OS installation.", tone, tone,
                    manage, managedActions(runtime, operation, manage), runtime, null, shortcuts, shortcuts.isEmpty()));
        }
        for (var registration : repository.findAllApps()) {
            String id = registration.appId();
            if (result.containsKey(id)) continue;
            var review = new ApplicationAction("review_existing", "Review in Diagnostics", "route",
                    "/diagnostics", null, false, "");
            // Even when the deployment cannot be trusted, its SQLite registration reserves the template.
            String template = repository.ownershipFor(id).map(row -> row.catalogAppId())
                    .filter(value -> !id.equals(value) && !value.isBlank()).orElse(null);
            result.put(id, new ApplicationView(id, registration.appName(), "Apps", "", "", "",
                    ApplicationRelationship.BLOCKED, template, "", AppOperationView.idle(), List.of(),
                    "Ownership unverified", "Check registration and storage in Diagnostics.", "warning", "warning",
                    review, List.of(review), null, null, List.of(), false));
        }
        // Discovery can block a conflicting install, but never grants ownership or invents an installed app.
        for (var service : evidence) {
            String id = service.catalogAppId();
            if (id == null || id.isBlank() || !service.catalogIdentityExplicit() || result.containsKey(id)) continue;
            var metadata = metadata(service.metadataJson());
            var details = new ApplicationEvidence(service.id(), service.source(), service.url(), service.accessScope(),
                    service.ownershipState(), service.runtimeState(), evidenceLabel(service), evidenceSummary(service),
                    metadata.getOrDefault("appInstanceId", ""), firstPresent(service.autarkOsInstanceId(), metadata.get("autarkOsInstanceId")),
                    metadata.getOrDefault("runtimePath", ""), metadata.getOrDefault("composeProject", ""));
            var review = new ApplicationAction("review_existing", "Review existing service", "route",
                    "/apps?review=" + encode(id), null, false, "");
            result.put(id, new ApplicationView(id, service.displayName(), "Apps", metadata.getOrDefault("image", ""),
                    details.summary(), details.summary(), ApplicationRelationship.BLOCKED, id, "",
                    AppOperationView.idle(), List.of(), details.statusLabel(), details.summary(), "warning", "warning",
                    review, List.of(review), null, details, List.of(), false));
        }
        return result.values().stream().sorted(Comparator.comparing(ApplicationView::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    public void setHomeVisibility(String id, String instanceId, boolean visible) {
        var identity = owner.currentIdentity().instanceId();
        var current = repository.ownershipFor(id).filter(o -> id.equals(instanceId) && instanceId.equals(o.appInstanceId())
                && identity.equals(o.autarkOsInstanceId()) && "owned".equals(o.ownershipStatus()));
        if (current.isEmpty()) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "This app changed. Refresh My Apps and try again.");
        if (visible) repository.insertLauncher(id, id, id, repository.findAppById(id).orElseThrow().appName());
        else repository.deleteLauncher(id, id, identity, id);
    }

    private List<ApplicationAction> managedActions(AppRuntimeView runtime, AppOperationView op, ApplicationAction manage) {
        if (!AutarkOsStates.OperationKind.IDLE.equals(op.kind()) && !AutarkOsStates.OperationKind.FAILED.equals(op.kind()))
            return List.of();
        var actions = new java.util.ArrayList<ApplicationAction>();
        var route = runtime.accessRoute();
        if (route != null && route.primaryOpenUrl() != null) {
            actions.add(new ApplicationAction("open", "Open", "external", route.primaryOpenUrl(), null, false, ""));
        }
        actions.add(manage);
        boolean stopped = runtime.state() == ApplicationRuntimeState.STOPPED;
        String base = "/api/discover/projects/" + runtime.appId() + "/";
        String action = stopped ? "start" : "stop";
        actions.add(new ApplicationAction(action, stopped ? "Start" : "Stop", "action", base + action, "POST", false, ""));
        if (!stopped) actions.add(new ApplicationAction("restart", "Restart", "action", base + "restart", "POST", false, ""));
        if (runtime.healthSnapshot() != null && ("Unhealthy".equals(runtime.healthSnapshot().dockerStatus())
                || "missing".equals(runtime.healthSnapshot().privateAccessStatus()))) {
            actions.add(new ApplicationAction("repair", "Repair", "action", base + "repair", "POST", false, ""));
        }
        return List.copyOf(actions);
    }

    private List<AutarkOsIssue> issues(AppRuntimeView runtime, AppOperationView operation) {
        if (runtime == null) {
            return List.of();
        }
        List<AutarkOsIssue> issues = new java.util.ArrayList<>();
        if (AutarkOsStates.OperationKind.FAILED.equals(operation.kind())
                && AutarkOsStates.JobType.BACKUP_RESTORE.equals(operation.jobType())) {
            issues.add(AutarkOsIssueFactory.backupIssue(
                    "restore-incomplete-" + runtime.appId(), runtime.appId(), "warning", "restore_incomplete",
                    runtime.appName() + " restore needs review",
                    "The restore job did not finish successfully. Check the app data and safety checkpoint before retrying.",
                    AutarkOsAction.route("review-restore-" + runtime.appId(), "Review backups", "/backups?app=" + runtime.appId())));
        }
        var health = runtime.healthSnapshot();
        if (health != null && ("missing".equals(health.privateAccessStatus())
                || "mismatched".equals(health.privateAccessStatus()) || "waiting".equals(health.privateAccessStatus()))) {
            String status = health.privateAccessStatus();
            issues.add(AutarkOsIssueFactory.accessIssue("private-access-" + runtime.appId(), runtime.appId(),
                    "warning", "private_access_" + status, runtime.appName() + " private link needs setup",
                    health.detail(), AutarkOsAction.route("review-private-" + runtime.appId(), "Review private links", "/access")));
        } else if (runtime.state() == ApplicationRuntimeState.DEGRADED || runtime.state() == ApplicationRuntimeState.MISSING) {
            issues.add(AutarkOsIssueFactory.appIssue(
                    "app-needs-attention-" + runtime.appId(), runtime.appId(), "warning", "app_needs_attention",
                    runtime.appName() + " needs attention", healthDetail(runtime),
                    AutarkOsAction.route("review-" + runtime.appId(), "Review in My Apps", myAppsFocusHref("managed", runtime.appId()))));
        }
        return List.copyOf(issues);
    }

    private String healthDetail(AppRuntimeView runtime) {
        if (runtime.healthSnapshot() != null) {
            return firstPresent(runtime.healthSnapshot().detail(), runtime.healthSnapshot().message());
        }
        return "Review Diagnostics for the latest runtime evidence.";
    }

    private String evidenceLabel(ObservedService service) {
        return switch (service.ownershipState()) {
            case AutarkOsStates.OwnershipState.OWNED_MANAGED -> "Registration missing";
            case AutarkOsStates.OwnershipState.LEGACY_AUTARK_OS -> "Previous installation";
            case AutarkOsStates.OwnershipState.FOREIGN_AUTARK_OS -> "Owned elsewhere";
            case AutarkOsStates.OwnershipState.FAILED_INSTALL -> "Install failed";
            default -> "Conflict";
        };
    }

    private String evidenceSummary(ObservedService service) {
        return switch (service.ownershipState()) {
            case AutarkOsStates.OwnershipState.OWNED_MANAGED -> "Autark-OS found this app's current runtime, but its managed registration is missing.";
            case AutarkOsStates.OwnershipState.LEGACY_AUTARK_OS -> "Autark-OS found resources from an earlier installation. They will remain unchanged during beta.";
            case AutarkOsStates.OwnershipState.FOREIGN_AUTARK_OS -> "This app belongs to another Autark-OS installation and will remain unchanged during beta.";
            case AutarkOsStates.OwnershipState.FAILED_INSTALL -> "A previous installation did not finish. Existing resources have not been deleted.";
            default -> "A service already on this server may conflict with a managed installation.";
        };
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> metadata(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> values = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
            return values.entrySet().stream()
                    .filter(entry -> entry.getValue() != null)
                    .collect(Collectors.toMap(Map.Entry::getKey, entry -> String.valueOf(entry.getValue())));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            return Map.of();
        }
    }

    private String firstPresent(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private String myAppsFocusHref(String kind, String id) {
        return "/apps?focus=" + encode(kind + ":" + id) + "&panel=manage";
    }

}
