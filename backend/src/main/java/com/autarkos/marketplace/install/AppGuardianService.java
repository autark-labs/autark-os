package com.autarkos.marketplace.install;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.api.AutarkOsStates;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationView;
import com.autarkos.apps.ApplicationViews;
import com.autarkos.automation.AutomationService;
import com.autarkos.backups.RecoveryOperationConflictException;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.jobs.JobConflictException;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.install.models.InstallModels;

@Service
public class AppGuardianService {

    private static final Duration REPAIR_RATE_LIMIT = Duration.ofMinutes(5);

    private final InstalledAppRepository repository;
    private final ComposeProjects projects;
    private final boolean enabled;
    private final ActivityLogService activity;
    private final AutomationService automation;
    private final ApplicationStateService state;
    private final AutarkOsJobService jobs;
    private final RecoveryOperationCoordinator recovery;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public AppGuardianService(InstalledAppRepository repository, ComposeProjects projects,
            @Value("${autark-os.guardian.enabled:true}") boolean enabled,
            ActivityLogService activity, AutomationService automation, ApplicationStateService state,
            AutarkOsJobService jobs, RecoveryOperationCoordinator recovery) {
        this.repository = repository;
        this.projects = projects;
        this.enabled = enabled;
        this.activity = activity;
        this.automation = automation;
        this.state = state;
        this.jobs = jobs;
        this.recovery = recovery;
    }

    @Scheduled(
            initialDelayString = "${autark-os.guardian.initial-delay-ms:10000}",
            fixedDelayString = "${autark-os.guardian.interval-ms:15000}")
    public void inspectAndRepair() {
        if (!enabled || !running.compareAndSet(false, true)) return;
        try {
            var snapshot = state.snapshot();
            if (snapshot.stale() || snapshot.updatedAt() == null || recovery.activeOperation().isPresent()) return;
            for (var app : ApplicationViews.managed(snapshot)) inspectApp(app);
        } finally {
            running.set(false);
        }
    }

    private void inspectApp(ApplicationView app) {
        var project = app.project();
        var runtime = app.runtime();
        var operation = app.operation();
        if (project == null || runtime == null || runtime.healthSnapshot() == null
                || runtime.healthSnapshot().startupGrace() || operation == null) return;
        boolean retry = AutarkOsStates.OperationKind.FAILED.equals(operation.kind())
                && AutarkOsStates.JobType.REPAIR_APP.equals(operation.jobType());
        if (!AutarkOsStates.OperationKind.IDLE.equals(operation.kind()) && !retry) return;

        // A missing approved mapping after sign-in never opts the app into a restart.
        boolean linkOnly = "Running".equals(project.status()) && project.privateAccess()
                && "reachable".equals(runtime.healthSnapshot().localAccessStatus())
                && runtime.accessRoute() != null && "missing".equals(runtime.accessRoute().privateLinkStatus());
        // "Check services" can also mean file drift or a missing container. Only a running
        // service that Docker positively identified as unhealthy is eligible for restart.
        boolean unhealthy = "Check services".equals(project.status())
                && "Unhealthy".equals(runtime.healthSnapshot().dockerStatus());
        if (!linkOnly && !unhealthy) return;
        if (!allowed(runtime.settings(), linkOnly)) return;

        String step = linkOnly ? "restore_private_link" : "restart_unhealthy";
        String label = linkOnly ? "Restore private link for " + app.name() : "Repair " + app.name();
        try {
            jobs.start(AutarkOsStates.JobType.REPAIR_APP, app.id(), List.of(AutarkOsJobStep.pending(step, label)),
                    () -> repair(app.id(), linkOnly, step, label));
        } catch (JobConflictException busy) {
            // A user action, schedule or complete backup has priority. Inspect the next fresh snapshot.
        }
    }

    private boolean allowed(InstallModels.InstallSettings settings, boolean linkOnly) {
        if (settings == null || settings.lastRepairAttemptAt() != null
                && settings.lastRepairAttemptAt().plus(REPAIR_RATE_LIMIT).isAfter(Instant.now())) return false;
        return linkOnly ? settings.tailscaleEnabled()
                : settings.autoRepairEnabled() && automation.recipeEnabled(AutomationService.RESTART_UNHEALTHY_APP);
    }

    private AutarkOsJobOutcome repair(String id, boolean linkOnly, String step, String label) {
        try {
            return recovery.runExclusive(RecoveryOperationCoordinator.Operation.APP_LIFECYCLE, () -> {
                // The job may have waited while preferences or ownership changed. Compose checks
                // the live containers and registration again before touching either resource.
                if (!allowed(repository.settingsFor(id).orElse(null), linkOnly)) {
                    return AutarkOsJobOutcome.succeeded("Automatic repair is no longer requested.");
                }
                String attempted = Instant.now().toString();
                String started = linkOnly ? "private_link_check" : "guardian_repair_started";
                repository.updateRepairStatus(id, attempted, started);
                repository.recordEvent(id, started, label);
                try {
                    projects.repair(id, linkOnly);
                } catch (IOException | RuntimeException failure) {
                    String reason = linkOnly ? "Check Tailscale in Access. Autark will retry later."
                            : "Check app health and logs in My Apps. Autark will retry later.";
                    // A delayed link must never suggest that app data needs restoring.
                    String failed = linkOnly ? "private_link_deferred" : "guardian_repair_failed";
                    repository.updateRepairStatus(id, attempted, failed);
                    repository.recordEvent(id, failed, reason);
                    // Raw output can contain private URLs or environment values.
                    activity.error("stability", failed, label, reason, id, null);
                    return AutarkOsJobOutcome.failed(reason, List.of(AutarkOsJobStep.failed(step, label, reason)));
                }
                String result = linkOnly ? "Private link restored." : "Restart requested. Check the app in My Apps.";
                String completed = linkOnly ? "private_link_restored" : "guardian_repair_completed";
                repository.updateRepairStatus(id, attempted, completed);
                repository.recordEvent(id, completed, result);
                activity.success("stability", completed, label, result, id);
                return AutarkOsJobOutcome.succeeded(result, List.of(AutarkOsJobStep.succeeded(step, label, result)));
            });
        } catch (RecoveryOperationConflictException busy) {
            repository.recordEvent(id, "guardian_repair_deferred", "Another operation is active. Autark will retry later.");
            return AutarkOsJobOutcome.succeeded("Repair deferred while another operation finishes.");
        } finally {
            state.refreshInBackground();
        }
    }
}
