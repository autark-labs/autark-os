package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.autarkos.api.AutarkOsStates.JobType;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.backups.RecoveryOperationCoordinator.Operation;
import com.autarkos.jobs.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.autarkos.marketplace.compose.ComposePlan.require;

@RestController
@RequestMapping("/api/backups")
class ProjectBackupController {
    private final ProjectBackups backups;
    private final RecoveryOperationCoordinator recovery;
    private final AutarkOsJobService jobs;
    private final ApplicationStateService state;
    private final ComposeController compose;

    ProjectBackupController(ProjectBackups backups, RecoveryOperationCoordinator recovery, AutarkOsJobService jobs,
                            ApplicationStateService state, ComposeController compose) {
        this.backups = backups;
        this.recovery = recovery;
        this.jobs = jobs;
        this.state = state;
        this.compose = compose;
    }

    @GetMapping
    List<ProjectBackups.Copy> list() throws IOException {
        return backups.list();
    }

    @PostMapping(value = "/projects/{projectId}", consumes = "application/json")
    AutarkOsJob backup(@PathVariable String projectId) {
        var snapshot = state.snapshot();
        require(!snapshot.stale(), "Refresh My Apps first.");
        var app = snapshot.projects().stream().filter(p -> p.id().equals(projectId)).findFirst()
                .orElseThrow(() -> new ComposePlan.Invalid("Refresh My Apps first."));
        return submit(projectId, "backup", "Back up " + app.name(), Operation.APP_BACKUP, () -> {
            backups.backup(projectId);
            return app.name() + " backed up and verified.";
        });
    }

    record Restore(boolean replace, boolean confirmed) {}

    @PostMapping(value = "/{id}/restore", consumes = "application/json")
    AutarkOsJob restore(@PathVariable String id, @RequestBody Restore request) throws IOException {
        var copy = backups.info(id);
        require(!request.replace() || request.confirmed(), "Confirm replacement of the app’s data and settings.");
        String target = request.replace() ? copy.projectId() : "project-" + UUID.randomUUID().toString().replace("-", "");
        return submit(target, "restore", "Restore " + copy.name(), Operation.RESTORE, () -> {
            backups.restore(id, target, request.replace(), () -> compose.allocate(0));
            return request.replace() ? "App restored. The previous version is saved in Backups."
                    : "Restored as a stopped app. Review it in My Apps before starting it.";
        });
    }

    @DeleteMapping("/{id}")
    AutarkOsJob delete(@PathVariable String id, @RequestParam boolean confirmed) throws IOException {
        require(confirmed, "Confirm deletion of this backup.");
        var copy = backups.info(id);
        return submit(copy.projectId(), "delete-backup", "Delete backup for " + copy.name(), Operation.BACKUP_RETENTION, () -> {
            backups.delete(id);
            return "Backup deleted.";
        });
    }

    private interface Action {
        String run() throws IOException;
    }

    private AutarkOsJob submit(String project, String step, String label, Operation operation, Action action) {
        String type = operation == Operation.RESTORE ? JobType.BACKUP_RESTORE : JobType.BACKUP;
        return jobs.startWithJob(type, project, List.of(AutarkOsJobStep.pending(step, label)), UUID.randomUUID().toString(),
                job -> recovery.runExclusive(operation, () -> {
                    if (operation != Operation.BACKUP_RETENTION) recovery.expectCheckpointDowntime(project);
                    try {
                        String result = action.run();
                        return AutarkOsJobOutcome.succeeded(result, List.of(AutarkOsJobStep.succeeded(step, label, result)));
                    } catch (IOException | RuntimeException failure) {
                        String message = failure instanceof ComposePlan.Invalid ? failure.getMessage()
                                : "Could not finish this operation. Check storage and app status before retrying.";
                        if (failure.getSuppressed().length > 0) message += " Check the app in My Apps before resuming use.";
                        return AutarkOsJobOutcome.failed(message, List.of(AutarkOsJobStep.failed(step, label, message)));
                    } finally {
                        if (operation != Operation.BACKUP_RETENTION) state.refreshNowExclusively();
                    }
                }));
    }

    @ExceptionHandler(ComposePlan.Invalid.class)
    ResponseEntity<?> invalid(ComposePlan.Invalid e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}
