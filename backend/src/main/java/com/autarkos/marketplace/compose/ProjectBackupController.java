package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.RecoveryOperationCoordinator.Operation;
import com.autarkos.jobs.AutarkOsJob;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.autarkos.jobs.AutarkOsJobService.ALL_PROJECTS;
import static com.autarkos.marketplace.compose.ComposePlan.require;

@RestController
@RequestMapping("/api/backups")
class ProjectBackupController {
    private final ProjectBackups backups;
    private final CompleteBackups complete;
    private final BackupSchedule schedule;
    private final ProjectBackupJobs jobs;
    private final ApplicationStateService state;
    private final ComposeController compose;

    ProjectBackupController(ProjectBackups backups, BackupSchedule schedule, ProjectBackupJobs jobs,
                            ApplicationStateService state, ComposeController compose, CompleteBackups complete) {
        this.backups = backups;
        this.complete = complete;
        this.schedule = schedule;
        this.jobs = jobs;
        this.state = state;
        this.compose = compose;
    }

    // Preserve the array response for existing clients, including when every entry is unavailable.
    private static <T> ResponseEntity<List<T>> listing(ProjectBackups.Listing<T> result) {
        return ResponseEntity.ok().header("X-Autark-Unavailable", Integer.toString(result.unavailable()))
                .body(result.entries());
    }

    @GetMapping("/sets")
    ResponseEntity<List<CompleteBackups.View>> sets() throws IOException {
        return listing(complete.scanSets());
    }

    @PostMapping(value = "/sets", consumes = "application/json")
    AutarkOsJob completeBackup() throws IOException {
        return complete.submit(schedule.current(), null);
    }

    record Confirmation(boolean confirmed) {}

    @PostMapping(value = "/sets/{id}/restore", consumes = "application/json")
    AutarkOsJob restoreSet(@PathVariable String id, @RequestBody Confirmation request) {
        require(request.confirmed(), "Confirm restoring Autark-OS on this clean installation.");
        return jobs.submit(ALL_PROJECTS, "complete-restore", "Restore Autark-OS", Operation.RESTORE,
                () -> complete.restore(id, schedule, compose::allocate));
    }

    @DeleteMapping("/sets/{id}")
    AutarkOsJob deleteSet(@PathVariable String id, @RequestParam boolean confirmed) {
        require(confirmed, "Confirm deletion of this set and its app copies.");
        return jobs.submit(ALL_PROJECTS, "delete-backup", "Delete backup for Autark-OS", Operation.BACKUP_RETENTION, () -> {
            complete.delete(id);
            return "Complete backup deleted.";
        });
    }

    @GetMapping("/schedule")
    BackupSchedule.View schedule() throws IOException {
        return schedule.view();
    }

    @PutMapping(value = "/schedule", consumes = "application/json")
    BackupSchedule.View configure(@RequestBody BackupSchedule.Update update) throws IOException {
        return schedule.configure(update, java.time.Instant.now());
    }

    @GetMapping
    ResponseEntity<List<ProjectBackups.Copy>> list() throws IOException {
        return listing(backups.scanCopies(backups.folder(false)));
    }

    @PostMapping(value = "/projects/{projectId}", consumes = "application/json")
    AutarkOsJob backup(@PathVariable String projectId) {
        var snapshot = state.snapshot();
        require(!snapshot.stale(), "Refresh My Apps first.");
        var app = snapshot.projects().stream().filter(p -> p.id().equals(projectId)).findFirst()
                .orElseThrow(() -> new ComposePlan.Invalid("Refresh My Apps first."));
        return jobs.submit(projectId, "backup", "Back up " + app.name(), Operation.APP_BACKUP, () -> {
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
        return jobs.submit(target, "restore", "Restore " + copy.name(), Operation.RESTORE, () -> {
            backups.restore(id, target, request.replace(), () -> compose.allocate(0));
            return request.replace() ? "App restored. The previous version is saved in Backups."
                    : "Restored as a stopped app. Review it in My Apps before starting it.";
        });
    }

    @DeleteMapping("/{id}")
    AutarkOsJob delete(@PathVariable String id, @RequestParam boolean confirmed) throws IOException {
        require(confirmed, "Confirm deletion of this backup.");
        var copy = backups.info(id);
        return jobs.submit(copy.projectId(), "delete-backup", "Delete backup for " + copy.name(), Operation.BACKUP_RETENTION, () -> {
            backups.delete(id);
            return "Backup deleted.";
        });
    }

    @ExceptionHandler(ComposePlan.Invalid.class)
    ResponseEntity<?> invalid(ComposePlan.Invalid e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}
