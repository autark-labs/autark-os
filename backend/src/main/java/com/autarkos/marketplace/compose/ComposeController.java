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
import com.autarkos.network.HostAddress;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.autarkos.marketplace.compose.ComposePlan.require;

@RestController
@RequestMapping("/api/discover/projects")
class ComposeController {
    record Review(String id, String template, ComposePlan plan, String editableYaml, Instant expires) {}
    record Approval(String reviewId, boolean approved) {}
    private final Map<String, Review> pending = new LinkedHashMap<>();
    private final Map<String, Review> installing = new HashMap<>();
    private final ProjectTemplates templates;
    private final PortAllocator ports;
    private final AutarkOsJobService jobs;
    private final ComposeProjects projects;
    private final ApplicationStateService state;

    ComposeController(ProjectTemplates templates, PortAllocator ports, AutarkOsJobService jobs,
                      ComposeProjects projects, ApplicationStateService state) {
        this.templates = templates;
        this.ports = ports;
        this.jobs = jobs;
        this.projects = projects;
        this.state = state;
    }

    @GetMapping
    List<ProjectTemplates.Template> templates() {
        return templates.list();
    }

    @PostMapping(value = "/preview", consumes = "application/json")
    synchronized Review preview(HttpServletRequest request) {
        ProjectTemplates.Draft draft;
        try {
            byte[] bytes = request.getInputStream().readNBytes(65537);
            require(bytes.length <= 65536, "Reduce the size of the project.");
            draft = new ObjectMapper().readValue(bytes, ProjectTemplates.Draft.class);
        } catch (IOException e) {
            throw new ComposePlan.Invalid("Check the project settings and port number.");
        }
        require(draft != null, "Enter project settings.");
        checkInventory(draft.template());
        String address = draft.lan() ? HostAddress.lanAddress() : "127.0.0.1";
        require(!address.equals("localhost"), "No LAN address is available. Select server only.");
        var plan = templates.resolve(draft, address, this::allocate);
        pending.values().removeIf(r -> r.expires().isBefore(Instant.now()));
        if (pending.size() >= 32) pending.remove(pending.keySet().iterator().next());
        String id = "project-" + UUID.randomUUID().toString().replace("-", "");
        var review = new Review(id, draft.template(), plan, plan.editableYaml(), Instant.now().plusSeconds(900));
        pending.put(id, review);
        return review;
    }

    private void checkInventory(String template) {
        var inventory = state.snapshot();
        require(inventory.updatedAt() != null && !inventory.stale(), "Refresh app information before installing.");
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

    private int allocate(int preferred) {
        var reserved = new HashSet<Integer>();
        installing.values().forEach(review -> reserved.add(review.plan().port()));
        state.snapshot().projects().forEach(project -> reserved.add(project.port()));
        int start = preferred == 0 ? 18080 : preferred;
        for (int port = start; port < start + (preferred == 0 ? 1024 : 1); port++) {
            if (!reserved.contains(port) && ports.isAvailable(port, "tcp")) return port;
        }
        throw new ComposePlan.Invalid("Port unavailable. Review again with another port.");
    }

    @PostMapping("/install")
    synchronized AutarkOsJob install(@RequestBody Approval approval) {
        var review = pending.get(approval.reviewId());
        require(approval.approved() && review != null && review.expires().isAfter(Instant.now()),
                "Review this project again before installing.");
        checkInventory(review.template());
        var plan = review.plan();
        if (plan.port() != 0) allocate(plan.port());
        String id = review.id();
        var job = jobs.startReviewedOnce(id, JobType.INSTALL_APP, id, List.of(AutarkOsJobStep.pending("compose", "Install " + plan.name())),
                () -> execute(id, "install", review));
        pending.remove(id);
        installing.put(id, review);
        return job;
    }

    @PostMapping("/{id}/{action}")
    AutarkOsJob action(@PathVariable String id, @PathVariable String action) {
        var project = state.snapshot().projects().stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> new ComposePlan.Invalid("Refresh My Apps to check this project."));
        String type = switch (action) {
            case "start" -> JobType.START_APP;
            case "stop" -> JobType.STOP_APP;
            case "restart" -> JobType.RESTART_APP;
            case "remove" -> JobType.UNINSTALL_APP;
            default -> throw new ComposePlan.Invalid("Unsupported project action.");
        };
        return jobs.start(type, id, List.of(AutarkOsJobStep.pending("compose", action + " " + project.name())), () -> execute(id, action, null));
    }

    private AutarkOsJobOutcome execute(String id, String action, Review review) {
        String failure = "Compose could not " + action + " this project. Check the image, settings, storage and port.";
        try {
            if (review != null) projects.create(id, review.plan(), review.template());
            if (projects.apply(id, action)) {
                return AutarkOsJobOutcome.succeeded("Compose finished. Check service status in My Apps.");
            }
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
