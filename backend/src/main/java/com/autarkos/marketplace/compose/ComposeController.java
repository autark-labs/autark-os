package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.time.Instant;
import java.util.*;

import com.autarkos.api.AutarkOsStates.JobType;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.install.PortAllocator;
import com.autarkos.marketplace.install.AppTelemetryService;
import com.autarkos.network.HostAddress;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.autarkos.marketplace.compose.ComposePlan.require;

@RestController
@RequestMapping("/api/discover/projects")
class ComposeController {
    record Review(String id, String template, ComposePlan plan, String editableYaml, Instant expires,
                  String projectId, String revision, List<String> changes, Boolean keepStopped) {}
    record Approval(String reviewId, boolean approved, boolean manageYaml) {}
    private final Map<String, Review> pending = new LinkedHashMap<>();
    private final Map<String, Review> installing = new HashMap<>();
    private final ProjectTemplates templates;
    private final PortAllocator ports;
    private final AutarkOsJobService jobs;
    private final ComposeProjects projects;
    private final ApplicationStateService state;
    private final BackupSchedule schedule;
    private final AppTelemetryService samples;

    ComposeController(ProjectTemplates templates, PortAllocator ports, AutarkOsJobService jobs,
                      ComposeProjects projects, ApplicationStateService state, BackupSchedule schedule, AppTelemetryService samples) {
        this.samples = samples;
        this.templates = templates;
        this.ports = ports;
        this.jobs = jobs;
        this.projects = projects;
        this.state = state;
        this.schedule = schedule;
    }

    @GetMapping
    List<ProjectTemplates.Template> templates() {
        return templates.list();
    }

    @GetMapping("/usage")
    Map<String, ProjectUsage> usage() {
        return samples.sample(state.snapshot()).usage();
    }

    private <T> T body(HttpServletRequest request, Class<T> type) {
        try {
            byte[] bytes = request.getInputStream().readNBytes(65537);
            require(bytes.length <= 65536, "Reduce the size of the project.");
            var draft = new ObjectMapper().readValue(bytes, type);
            require(draft != null, "Enter project settings.");
            return draft;
        } catch (IOException e) {
            throw new ComposePlan.Invalid("Check the project settings and port number.");
        }
    }

    private String address(boolean lan) {
        String address = lan ? HostAddress.lanAddress() : "127.0.0.1";
        require(!address.equals("localhost"), "No LAN address is available. Select server only.");
        return address;
    }

    @PostMapping(value = "/preview", consumes = "application/json")
    synchronized Review preview(HttpServletRequest request) {
        var draft = body(request, ProjectTemplates.Draft.class);
        checkInventory(draft.template());
        var plan = templates.resolve(draft, address(draft.lan()), this::allocate);
        return remember(draft.template(), draft.privateAccess() ? projects.access.preview(plan, null) : plan, null);
    }

    private ComposeProjects.Registration editable(String id, String revision) {
        checkInventory(null);
        require(state.snapshot().projects().stream().anyMatch(p -> p.id().equals(id)) && !installing.containsKey(id),
                "Refresh My Apps and wait for any deployment to finish.");
        try {
            return projects.current(id, revision);
        } catch (IOException e) {
            throw new ComposePlan.Invalid("Could not read the installed settings. Check the project files.");
        }
    }

    @GetMapping("/{reviewId}/platform")
    ImagePlatform platform(@PathVariable String reviewId) {
        Review review;
        synchronized (this) {
            review = pending.get(reviewId);
        }
        require(review != null && review.expires().isAfter(Instant.now()) && review.template() == null
                && review.projectId() == null && !review.plan().ownerManaged(), "Review this image again.");
        return projects.platform(review.plan().images().getFirst());
    }

    @GetMapping("/{id}/logs")
    List<String> logs(@PathVariable String id, @RequestParam String service) {
        var snapshot = state.snapshot();
        require(!snapshot.stale() && snapshot.projects().stream().anyMatch(project -> project.id().equals(id)),
                "Refresh My Apps to check this project before reading its logs.");
        return projects.logs(id, service);
    }

    record AutomaticRepair(Boolean enabled) {}

    @PutMapping("/{id}/auto-repair")
    synchronized ResponseEntity<Void> automaticRepair(@PathVariable String id, @RequestBody AutomaticRepair request) {
        require(request.enabled() != null, "Choose whether Autark may restart this app.");
        projects.automaticRepair(editable(id, null), request.enabled());
        state.refreshNowExclusively();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/settings")
    synchronized ProjectEdit.Settings settings(@PathVariable String id) {
        return ProjectEdit.settings(editable(id, null), templates);
    }

    @PostMapping(value = "/{id}/preview", consumes = "application/json")
    synchronized Review previewEdit(@PathVariable String id, HttpServletRequest request) {
        var edit = body(request, ProjectEdit.class);
        require(edit.revision() != null, "Reopen this app to load its current settings.");
        var saved = editable(id, edit.revision());
        int existing = saved.plan().port();
        var plan = edit.resolve(saved, templates, address(edit.lan()),
                port -> existing != 0 && (port == existing || port == 0) ? existing : allocate(port));
        return remember(saved.template(), edit.privateAccess() && plan.port() != 0
                ? projects.access.preview(plan, saved.plan()) : plan, saved);
    }

    record AccessChange(String from, String to, boolean stopped) {}
    record AccessReview(String id, String address, int port, boolean manageYaml) {}

    @PostMapping("/{id}/access-preview")
    synchronized AccessReview previewAccess(@PathVariable String id, @RequestBody AccessChange change) {
        var saved = editable(id, null);
        var previous = saved.plan();
        require(previous.audience().equals(change.from()), "Access changed. Refresh the page and try again.");
        require(Set.of("server", "lan", "private", "both").contains(Objects.toString(change.to(), "")),
                "Choose this server, home network or Tailscale.");
        var plan = previous.withAddress(address(Set.of("lan", "both").contains(change.to())));
        if (Set.of("private", "both").contains(change.to())) plan = projects.access.preview(plan, previous);
        require(!previous.address().equals(plan.address()) || !Objects.equals(previous.privateUrl(), plan.privateUrl()),
                "This app already has that access.");
        var review = remember(saved.template(), plan, saved, change.stopped());
        return new AccessReview(review.id(), plan.privateUrl() == null ? "http://" + plan.address() + ":" + plan.port()
                : plan.privateUrl(), plan.port(), plan.ownerManaged());
    }

    private Review remember(String template, ComposePlan plan, ComposeProjects.Registration saved) {
        return remember(template, plan, saved, null);
    }

    private Review remember(String template, ComposePlan plan, ComposeProjects.Registration saved, Boolean keepStopped) {
        var changes = saved == null ? List.<String>of() : ProjectEdit.changes(saved.plan(), plan);
        pending.values().removeIf(r -> r.expires().isBefore(Instant.now()));
        if (pending.size() >= 32) pending.remove(pending.keySet().iterator().next());
        String id = "project-" + UUID.randomUUID().toString().replace("-", "");
        var review = new Review(id, template, plan, plan.editableYaml(), Instant.now().plusSeconds(900),
                saved == null ? null : saved.id(), saved == null ? null : saved.revision(), changes, keepStopped);
        pending.put(id, review);
        return review;
    }

    private void checkInventory(String template) {
        var inventory = state.snapshot();
        require(inventory.updatedAt() != null && !inventory.stale(), "Refresh app information before continuing.");
        if (!installing.isEmpty()) {
            var active = jobs.activeJobs().stream().map(AutarkOsJob::subjectId).toList();
            installing.keySet().retainAll(active);
        }
        if (template == null) return;
        require(installing.values().stream().noneMatch(r -> template.equals(r.template()))
                && inventory.projects().stream().noneMatch(p -> template.equals(p.template()))
                && inventory.applications().stream().noneMatch(a -> template.equals(a.id())),
                "This app is already queued or present. Check My Apps.");
    }

    synchronized int allocate(int preferred) {
        var reserved = new HashSet<Integer>();
        installing.values().forEach(review -> reserved.add(review.plan().port()));
        // A stopped or blocked installation still owns its reviewed port.
        reserved.addAll(projects.reservedPorts());
        int start = preferred == 0 ? 18080 : preferred;
        for (int port = start; port < start + (preferred == 0 ? 1024 : 1); port++) {
            if (!reserved.contains(port) && ports.isAvailable(port, "tcp")) return port;
        }
        throw new ComposePlan.Invalid(preferred == 0 ? "No free app port was found. Free a port and try again."
                : "Port " + preferred + " is in use. Choose another server port in Advanced settings or the Compose editor.");
    }

    @PostMapping("/install")
    synchronized AutarkOsJob install(@RequestBody Approval approval) {
        return approve(null, approval);
    }

    @PostMapping("/{id}/redeploy")
    synchronized AutarkOsJob redeploy(@PathVariable String id, @RequestBody Approval approval) {
        return approve(id, approval);
    }

    private AutarkOsJob approve(String target, Approval approval) {
        var review = pending.get(approval.reviewId());
        require(approval.approved() && review != null && review.expires().isAfter(Instant.now()),
                "Review this project again before continuing.");
        require(Objects.equals(target, review.projectId()), "Review this action again.");
        boolean edit = target != null;
        int existing = 0;
        if (edit) existing = editable(target, review.revision()).plan().port();
        else checkInventory(review.template());
        var plan = review.plan();
        require(approval.manageYaml() == plan.ownerManaged(), "Review who will manage the Compose file before continuing.");
        if (plan.port() != 0 && plan.port() != existing) allocate(plan.port());
        String id = edit ? target : review.id();
        // The job's subject stays the unique project. Preserve its catalog identity across reloads.
        String stepId = !edit && review.template() != null ? "compose:" + review.template() : "compose";
        var job = jobs.startReviewedOnce(review.id(), edit ? JobType.SAVE_APP_SETTINGS : JobType.INSTALL_APP, id,
                List.of(AutarkOsJobStep.pending(stepId, (review.keepStopped() != null ? "Change access for " : edit ? "Redeploy " : "Install ") + plan.name())),
                () -> execute(id, edit ? "redeploy" : "install", review));
        pending.remove(review.id());
        installing.put(id, review);
        return job;
    }

    record Deletion(boolean confirmed, String name) {}

    @PostMapping(value = "/{id}/delete", consumes = "application/json")
    synchronized AutarkOsJob delete(@PathVariable String id, @RequestBody Deletion request) {
        var saved = editable(id, null);
        require(request.confirmed() && saved.plan().name().equals(request.name()), "Review permanent deletion of this app.");
        return jobs.start(JobType.UNINSTALL_APP, id,
                List.of(AutarkOsJobStep.pending("compose", "Delete " + saved.plan().name())), () -> {
            try {
                projects.delete(id, saved.revision());
                schedule.forget(id, Instant.now());
                return AutarkOsJobOutcome.succeeded("App and local data deleted. You can install it again from Discover.");
            } catch (ComposePlan.Invalid invalid) {
                return AutarkOsJobOutcome.failed(invalid.getMessage(), List.of());
            } catch (IOException | RuntimeException failure) {
                return AutarkOsJobOutcome.failed("Deletion did not finish. Check Docker and storage before retrying.", List.of());
            } finally {
                state.refreshNowExclusively();
            }
        });
    }

    @PostMapping("/{id}/{action}")
    AutarkOsJob action(@PathVariable String id, @PathVariable String action) {
        var snapshot = state.snapshot();
        require(!snapshot.stale() && snapshot.updatedAt() != null, "Refresh My Apps before changing this app.");
        var project = snapshot.projects().stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> new ComposePlan.Invalid("Refresh My Apps to check this project."));
        String type = switch (action) {
            case "start" -> JobType.START_APP;
            case "stop" -> JobType.STOP_APP;
            case "restart" -> JobType.RESTART_APP;
            case "repair" -> JobType.REPAIR_APP;
            case "remove" -> JobType.UNINSTALL_APP;
            default -> throw new ComposePlan.Invalid("Unsupported project action.");
        };
        return jobs.start(type, id, List.of(AutarkOsJobStep.pending("compose", action + " " + project.name())), () -> execute(id, action, null));
    }

    private AutarkOsJobOutcome execute(String id, String action, Review review) {
        String failure = "Could not " + action + " this project. Check Docker and storage in Diagnostics, then refresh My Apps.";
        try {
            if ("install".equals(action)) projects.create(id, review.plan(), review.template());
            if ("redeploy".equals(action)) {
                projects.redeploy(id, review.revision(), review.plan(), review.keepStopped());
                if (review.keepStopped() != null) return AutarkOsJobOutcome.succeeded(review.keepStopped()
                        ? "Access saved. The app will use it next time it starts." : "App access updated.");
            }
            else return AutarkOsJobOutcome.succeeded(projects.apply(id, action));
            return AutarkOsJobOutcome.succeeded("Compose finished. Check service status in My Apps.");
        } catch (ComposePlan.Invalid invalid) {
            failure = invalid.getMessage();
        } catch (IOException | RuntimeException e) {
            // Docker diagnostics may include environment values. Keep them out of Activity.
        } finally {
            state.refreshNowExclusively();
            synchronized (this) { installing.remove(id); }
        }
        return AutarkOsJobOutcome.failed(failure, List.of(AutarkOsJobStep.failed("compose", "Compose", failure)));
    }

    @ExceptionHandler(ComposePlan.Invalid.class)
    ResponseEntity<?> invalid(ComposePlan.Invalid e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}
