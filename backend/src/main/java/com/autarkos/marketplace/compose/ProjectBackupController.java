package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import com.autarkos.api.AutarkOsStates.JobType;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.backups.RecoveryOperationCoordinator.Operation;
import com.autarkos.jobs.*;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import static com.autarkos.marketplace.compose.ComposePlan.require;

@RestController
@RequestMapping("/api/discover/projects")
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

    record BackupInfo(Instant created, long bytes) {}

    @GetMapping("/{id}/export")
    ResponseEntity<String> export(@PathVariable String id) throws IOException {
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=compose.yaml")
                .contentType(org.springframework.http.MediaType.TEXT_PLAIN).body(backups.export(id));
    }

    @GetMapping("/{id}/backup")
    BackupInfo info(@PathVariable String id) throws IOException {
        Path file = backups.latest(id);
        return file == null ? new BackupInfo(null, 0) : new BackupInfo(Files.getLastModifiedTime(file).toInstant(), Files.size(file));
    }

    @GetMapping("/{id}/backup/download")
    ResponseEntity<FileSystemResource> download(@PathVariable String id) throws IOException {
        Path file = backups.latest(id);
        require(file != null, "Create a backup first.");
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=" + id + ".autark")
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM).body(new FileSystemResource(file));
    }

    @PostMapping(value = "/{id}/backup", consumes = "application/json")
    AutarkOsJob backup(@PathVariable String id, @RequestBody Map<String, String> request) {
        char[] password = password(request.get("password"));
        var snapshot = state.snapshot();
        require(!snapshot.stale(), "Refresh My Apps first.");
        var app = snapshot.projects().stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> new ComposePlan.Invalid("Refresh My Apps first."));
        require(Set.of("Stopped", "Not started").contains(app.status()), "Stop the app before backing up.");
        return jobs.startWithJob(JobType.BACKUP, id, List.of(AutarkOsJobStep.pending("backup", "Back up " + app.name())),
                UUID.randomUUID().toString(), job -> execute(id, password, null));
    }

    @PostMapping(value = "/restore", consumes = "multipart/form-data", headers = "X-Autark-Restore=copy")
    AutarkOsJob restore(@RequestPart("backup") MultipartFile file, @RequestParam("password") String passphrase) throws IOException {
        char[] password = password(passphrase);
        require(!file.isEmpty() && file.getSize() <= ProjectArchive.LIMIT, "Select an encrypted backup up to 4 GiB.");
        String id = "project-" + UUID.randomUUID().toString().replace("-", "");
        Path upload = Files.createTempFile("autark-restore-", ".autark");
        try {
            file.transferTo(upload.toFile());
            return jobs.start(JobType.BACKUP_RESTORE, id,
                    List.of(AutarkOsJobStep.pending("restore", "Restore a separate, stopped app")),
                    () -> execute(id, password, upload));
        } catch (IOException | RuntimeException failed) {
            Files.deleteIfExists(upload);
            throw failed;
        }
    }

    private char[] password(String value) {
        require(value != null && value.strip().length() >= 12 && value.length() <= 256,
                "Use a backup password of 12 to 256 characters.");
        return value.toCharArray();
    }

    private AutarkOsJobOutcome execute(String id, char[] password, Path upload) {
        boolean restore = upload != null;
        try {
            return recovery.runExclusive(restore ? Operation.RESTORE : Operation.APP_BACKUP, () -> {
                String step = restore ? "restore" : "backup";
                String label = restore ? "Restore app" : "Back up app";
                String message;
                try {
                    if (restore) {
                        backups.restore(id, upload, password, () -> compose.allocate(0));
                        message = "Review the stopped app in My Apps, then start it and verify your data.";
                    } else {
                        backups.backup(id, password);
                        message = "Download the encrypted copy from My Apps and keep it off this server.";
                    }
                    return AutarkOsJobOutcome.succeeded(message, List.of(AutarkOsJobStep.succeeded(step, label, message)));
                } catch (ComposePlan.Invalid invalid) {
                    message = invalid.getMessage();
                } catch (Exception failure) {
                    message = restore ? "Restore failed. Check the password, backup file and free space."
                            : "Backup failed. Check the saved folders and free space.";
                }
                return AutarkOsJobOutcome.failed(message, List.of(AutarkOsJobStep.failed(step, label, message)));
            });
        } finally {
            Arrays.fill(password, '\0');
            if (restore) {
                try { Files.deleteIfExists(upload); } catch (IOException ignored) { /* encrypted temporary file */ }
                state.refreshNowExclusively();
            }
        }
    }

    @ExceptionHandler(ComposePlan.Invalid.class)
    ResponseEntity<?> invalid(ComposePlan.Invalid e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
    }
}
