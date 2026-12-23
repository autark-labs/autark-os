package com.autarkos.system;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.autarkos.apps.ApplicationRelationship;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.discover.DiscoverInstallModels.DiscoverInstallPreview;
import com.autarkos.discover.DiscoverInstallModels.DiscoverInstallRequest;
import com.autarkos.discover.DiscoverService;
import com.autarkos.discover.DiscoverSetupModels.DiscoverSetupAnswersRequest;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/** One owner shortlist. Individual installs keep their normal plan checks, jobs and history. */
@RestController
@RequestMapping("/api/discover/starters")
public class StarterInstalls {
    private static final String KEY = "onboardingStarterQueue";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ProjectSettingsRepository settings;
    private final DiscoverService discover;
    private final ApplicationStateService inventory;
    private final AutarkOsJobService jobs;
    private final RuntimeLayout layout;
    private volatile boolean running;

    public StarterInstalls(ProjectSettingsRepository settings, DiscoverService discover,
            ApplicationStateService inventory, AutarkOsJobService jobs, RuntimeLayout layout) {
        this.settings = settings;
        this.discover = discover;
        this.inventory = inventory;
        this.jobs = jobs;
        this.layout = layout;
    }

    public record Choice(String appId, String planId) {}
    public record Approval(String revision, List<Choice> choices) {}
    public record Installed(String appId, String instanceId) {}
    public record Status(String revision, String phase, List<String> pending, List<Installed> installed, String jobId) {}

    private record Batch(String revision, String phase, List<Choice> remaining, List<Installed> installed, String jobId) {
        Status status() {
            return new Status(revision, phase, remaining.stream().map(Choice::appId).toList(), installed, jobId);
        }
    }

    @GetMapping
    public synchronized Status status() {
        return read(settings.readAll()).status();
    }

    @PostMapping("/{appId}/preview")
    public DiscoverInstallPreview preview(@PathVariable String appId) {
        var defaults = answers(appId);
        // InstallRevision binds the closest existing directory. Prepare only the shared
        // parent so the first install cannot invalidate the other reviewed plans.
        layout.drives().requireConnected();
        try {
            Files.createDirectories(layout.drives().apps());
        } catch (IOException failure) {
            throw new InstallationException("Check the app drive and try again.");
        }
        return discover.installPreview(appId, new DiscoverSetupAnswersRequest(defaults));
    }

    private Map<String, Object> answers(String appId) {
        if (!starter(appId)) throw changed();
        BetaScope.requireInstall(appId);
        var values = settings.readAll();
        var answers = new HashMap<String, Object>();
        if ("local-only".equals(values.getOrDefault("privateAccessChoice", "local-only"))) {
            // Syncthing's control panel must never be exposed to the LAN.
            answers.put("accessMode", "syncthing".equals(appId) ? "local_only" : "lan_only");
        }
        if (!Boolean.parseBoolean(values.get("automaticBackupsEnabled"))) answers.put("backupPolicy", "disabled");
        return answers;
    }

    @PostMapping
    public synchronized Status approve(@RequestBody Approval request) {
        var values = settings.readAll();
        Batch current = read(values);
        if (!SetupCompletionState.isComplete(values) || !current.revision().equals(request.revision())
                || "running".equals(current.phase()) || "empty".equals(current.phase())) {
            throw changed();
        }
        var choices = request.choices();
        if (choices == null || choices.size() > current.remaining().size()
                || choices.stream().anyMatch(choice -> choice == null || !starter(choice.appId())
                    || choice.planId() == null || !choice.planId().matches("[a-f0-9]{64}\\.[a-f0-9-]{36}"))
                || choices.stream().map(Choice::appId).distinct().count() != choices.size()
                || !current.status().pending().containsAll(choices.stream().map(Choice::appId).toList())) {
            throw changed();
        }
        if (choices.isEmpty()) {
            return save("empty", List.of(), List.of(), null).status();
        }
        // Commit consent before dispatch. A lost POST response can be reconciled with GET.
        var accepted = save("running", choices, current.installed(), null);
        return dispatch(accepted).status();
    }

    private Batch dispatch(Batch batch) {
        Choice next = batch.remaining().getFirst();
        String jobId;
        try {
            if (!starter(next.appId())) throw changed();
            var snapshot = inventory.refreshNowExclusively();
            if (snapshot.stale() || snapshot.applications().stream().noneMatch(app ->
                    next.appId().equals(app.id()) && app.relationship() == ApplicationRelationship.AVAILABLE
                    && "review_setup".equals(app.primaryAction().id()) && !app.primaryAction().disabled())) {
                throw changed();
            }
            jobId = discover.install(next.appId(), new DiscoverInstallRequest(answers(next.appId()), false, false, next.planId())).jobId();
        } catch (RuntimeException unavailable) {
            return save("paused", batch.remaining(), batch.installed(), null);
        }
        return save("running", batch.remaining(), batch.installed(), jobId);
    }

    // Job reconciliation runs at order 100. Never replay uncertain work after a restart.
    @EventListener(ApplicationReadyEvent.class)
    @Order(110)
    public synchronized void recover() {
        var batch = read(settings.readAll());
        if ("running".equals(batch.phase())) {
            if (batch.jobId() == null) save("paused", batch.remaining(), batch.installed(), null);
            else running = true;
        }
    }

    @Scheduled(fixedDelay = 1500)
    public synchronized void advance() {
        if (!running) return;
        Batch batch = read(settings.readAll());
        if (!"running".equals(batch.phase())) {
            running = false;
            return;
        }
        if (batch.jobId() == null) {
            save("paused", batch.remaining(), batch.installed(), null);
            return;
        }
        var job = jobs.findById(batch.jobId()).orElse(null);
        if (job != null && ("queued".equals(job.status()) || "running".equals(job.status()))) return;
        String appId = batch.remaining().getFirst().appId();
        if (job == null || !"succeeded".equals(job.status()) || !appId.equals(job.subjectId())) {
            save("paused", batch.remaining(), batch.installed(), batch.jobId());
            return;
        }
        var snapshot = inventory.refreshNowExclusively();
        var installed = snapshot.applications().stream().filter(app -> appId.equals(app.id()) && app.managed()).findFirst();
        if (snapshot.stale() || installed.isEmpty()) {
            save("paused", batch.remaining(), batch.installed(), batch.jobId());
            return;
        }
        var completed = new ArrayList<>(batch.installed());
        completed.add(new Installed(appId, installed.get().appInstanceId()));
        var rest = batch.remaining().subList(1, batch.remaining().size());
        if (rest.isEmpty()) save("complete", rest, completed, null);
        else dispatch(save("running", rest, completed, null));
    }

    private static boolean starter(String id) {
        return BetaScope.CURRENT.apps().stream().anyMatch(app -> app.starter() && app.id().equals(id));
    }

    private Batch read(Map<String, String> values) {
        String data = values.get(KEY);
        if (data == null) {
            var saved = OnboardingService.savedStarters(values).stream().distinct().map(id -> new Choice(id, null)).toList();
            return new Batch("initial", saved.isEmpty() ? "empty" : "saved", saved, List.of(), null);
        }
        try {
            return JSON.readValue(data, Batch.class);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot read the starter list.");
        }
    }

    private Batch save(String phase, List<Choice> choices, List<Installed> installed, String jobId) {
        var batch = new Batch(UUID.randomUUID().toString(), phase, choices, installed, jobId);
        try {
            settings.saveValues(Map.of(KEY, JSON.writeValueAsString(batch)));
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Cannot save the starter list.");
        }
        running = "running".equals(phase);
        return batch;
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Refresh your starter apps and review the current choices.");
    }
}
