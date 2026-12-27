package com.autarkos.backups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.apps.ApplicationStateService;
import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobRepository;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.testsupport.JpaTestRepositories;

class BackupControllerTests {

    @TempDir
    Path runtimeRoot;

    @Test
    void appBackupReturnsQueuedJobAndInvalidatesApplicationState() {
        BackupService backupService = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AutarkOsJobService jobService = jobService();
        BackupController controller = new BackupController(backupService, jobService, applicationStateService, plans);
        BackupModels.BackupRunResult result = new BackupModels.BackupRunResult(
                "vaultwarden",
                "Vaultwarden",
                "completed",
                "Backup completed for Vaultwarden.",
                null,
                Instant.parse("2026-06-21T12:00:00Z"));
        when(plans.runReviewed("app", "vaultwarden", reviewed())).thenReturn(result);

        AutarkOsJob job = controller.run("vaultwarden", reviewed());

        assertThat(job.type()).isEqualTo("backup");
        assertThat(job.subjectId()).isEqualTo("vaultwarden");
        assertThat(job.status()).isEqualTo("queued");
        assertThat(job.steps()).extracting(AutarkOsJobStep::id)
                .containsExactly("prepare_backup");
        verify(backupService, never()).run("vaultwarden");
        verify(applicationStateService, times(1)).invalidate();

        jobService.runQueuedJobsNow();

        AutarkOsJob completed = jobService.findById(job.jobId()).orElseThrow();
        assertThat(completed.status()).isEqualTo("succeeded");
        verify(plans).runReviewed("app", "vaultwarden", reviewed());
        verify(applicationStateService, times(2)).invalidate();
    }

    @Test
    void appBackupKeepsItsVerifiedRestorePointButFailsTheJobWhenTheAppCannotRestart() {
        BackupService backupService = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AutarkOsJobService jobService = jobService();
        BackupController controller = new BackupController(backupService, jobService, applicationStateService, plans);
        BackupModels.BackupRunResult result = new BackupModels.BackupRunResult(
                "vaultwarden",
                "Vaultwarden",
                "warning",
                "Backup completed. Vaultwarden could not restart. Open My Apps to retry starting it.",
                new RestorePoint(
                        42L, "vaultwarden", "Vaultwarden", "app", "manual", "vaultwarden", "completed", "/backups/vaultwarden.zip", 1024L,
                        "Backup completed.", "verified", "Archive checksum matched.", "checksum", "baseline", "archive", 1, "", "high",
                        Instant.parse("2026-06-21T12:00:00Z"), Instant.parse("2026-06-21T12:00:00Z"), null),
                Instant.parse("2026-06-21T12:00:00Z"));
        when(plans.runReviewed("app", "vaultwarden", reviewed())).thenReturn(result);

        AutarkOsJob job = controller.run("vaultwarden", reviewed());
        jobService.runQueuedJobsNow();

        AutarkOsJob completed = jobService.findById(job.jobId()).orElseThrow();
        assertThat(completed.status()).isEqualTo("failed");
        assertThat(completed.error().message()).contains("Vaultwarden could not restart");
        assertThat(completed.steps()).extracting(AutarkOsJobStep::status)
                .containsExactly("failed");
        assertThat(completed.steps()).noneMatch(step -> step.id().equals("verify_backup"));
    }

    @Test
    void scopeChangingAfterAdmissionFailsQueuedJobBeforeBackupExecution() {
        BackupService backups = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService state = mock(ApplicationStateService.class);
        AutarkOsJobService jobs = jobService();
        BackupController controller = new BackupController(backups, jobs, state, plans);
        AutarkOsJob queued = controller.runFull(reviewed());
        verify(plans).requireReviewed("full", null, reviewed());
        when(plans.runReviewed("full", null, reviewed())).thenThrow(
                new com.autarkos.marketplace.install.InstallationException("The backup scope changed. Review the affected apps again."));

        jobs.runQueuedJobsNow();

        AutarkOsJob failed = jobs.findById(queued.jobId()).orElseThrow();
        assertThat(failed.status()).isEqualTo("failed");
        assertThat(failed.error().message()).contains("Review the affected apps again");
        verify(backups, never()).runFullBackup("manual");
        verify(state, times(2)).invalidate();
    }

    @Test
    void configuresBackupDestinationAndRefreshesCanonicalApplicationState() {
        BackupService backupService = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        BackupController controller = new BackupController(backupService, jobService(), applicationStateService, plans);
        BackupModels.BackupDestination destination = new BackupModels.BackupDestination(
                "external", "ready", "/mnt/backups/autark-os", "/mnt/backups", "uuid:backup", "ext4", true, true,
                Long.MAX_VALUE, true, "External backup drive is connected and ready.", "Open Backups", Instant.now());
        when(backupService.configureDestination("/mnt/backups/autark-os")).thenReturn(destination);

        BackupModels.BackupDestination result = controller.configureDestination(new BackupModels.BackupDestinationRequest("/mnt/backups/autark-os"));

        assertThat(result).isEqualTo(destination);
        verify(backupService).configureDestination("/mnt/backups/autark-os");
        verify(applicationStateService).invalidate();
    }

    @Test
    void verifyRestorePointReturnsQueuedJobWithoutRunningVerificationInline() {
        BackupService backupService = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AutarkOsJobService jobService = jobService();
        BackupController controller = new BackupController(backupService, jobService, applicationStateService, plans);
        BackupModels.BackupVerificationResult result = new BackupModels.BackupVerificationResult(
                42L,
                "verified",
                "Archive checksum matched.",
                "abc123",
                "high",
                Instant.parse("2026-06-21T12:00:00Z"));
        when(backupService.verify(42L)).thenReturn(result);

        AutarkOsJob job = controller.verify(42L);

        assertThat(job.type()).isEqualTo("backup_verify");
        assertThat(job.subjectId()).isEqualTo("42");
        assertThat(job.status()).isEqualTo("queued");
        assertThat(job.steps()).extracting(AutarkOsJobStep::id)
                .containsExactly("load_restore_point");
        verify(backupService, never()).verify(42L);

        jobService.runQueuedJobsNow();

        AutarkOsJob completed = jobService.findById(job.jobId()).orElseThrow();
        assertThat(completed.status()).isEqualTo("succeeded");
        assertThat(completed.steps()).extracting(AutarkOsJobStep::status)
                .containsExactly("succeeded");
        verify(backupService).verify(42L);
    }

    @Test
    void conflictingVerificationFailsItsJobWithTheActiveOperationMessage() {
        BackupService backupService = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AutarkOsJobService jobService = jobService();
        BackupController controller = new BackupController(backupService, jobService, applicationStateService, plans);
        when(backupService.verify(42L)).thenThrow(new RecoveryOperationConflictException(
                RecoveryOperationCoordinator.Operation.APP_BACKUP,
                RecoveryOperationCoordinator.Operation.RESTORE_VERIFICATION));

        AutarkOsJob job = controller.verify(42L);
        jobService.runQueuedJobsNow();

        AutarkOsJob failed = jobService.findById(job.jobId()).orElseThrow();
        assertThat(failed.status()).isEqualTo("failed");
        assertThat(failed.error().message())
                .isEqualTo("Autark-OS is already creating an app backup. Wait for it to finish before starting restore-point verification.");
        verify(backupService).verify(42L);
    }

    @Test
    void restorePointReturnsQueuedJobWithoutRunningRestoreInline() {
        BackupService backupService = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AutarkOsJobService jobService = jobService();
        BackupController controller = new BackupController(backupService, jobService, applicationStateService, plans);
        RestoreModels.RestoreResult result = new RestoreModels.RestoreResult(
                42L,
                "completed",
                "Restore completed for Vaultwarden.",
                List.of("vaultwarden"), List.of(), List.of(),
                List.of("Restored managed files."),
                Instant.parse("2026-06-21T12:00:00Z"));
        when(backupService.restore(42L, "vaultwarden", restoreReview())).thenReturn(result);

        AutarkOsJob job = controller.restore(42L, new RestoreModels.RestoreRequest("vaultwarden", restoreReview()));

        assertThat(job.type()).isEqualTo("backup_restore");
        assertThat(job.subjectId()).isEqualTo("42:vaultwarden");
        assertThat(job.jobId()).isEqualTo(AutarkOsJobService.onceJobId(
                "review:" + RestorePlanner.reviewKey(42L, "vaultwarden", restoreReview())));
        assertThat(job.status()).isEqualTo("queued");
        assertThat(job.steps()).extracting(AutarkOsJobStep::id)
                .containsExactly("validate_restore_point");
        verify(backupService, never()).restore(42L, "vaultwarden", restoreReview());
        verify(applicationStateService, times(1)).invalidate();

        jobService.runQueuedJobsNow();

        AutarkOsJob completed = jobService.findById(job.jobId()).orElseThrow();
        assertThat(completed.status()).isEqualTo("succeeded");
        assertThat(completed.steps()).extracting(AutarkOsJobStep::status)
                .containsExactly("succeeded");
        verify(backupService).restore(42L, "vaultwarden", restoreReview());
        verify(applicationStateService, times(2)).invalidate();
    }

    @Test
    void restorePointFailsJobWhenAffectedAppsCannotRestart() {
        BackupService backupService = mock(BackupService.class);
        BackupPlanService plans = mock(BackupPlanService.class);
        ApplicationStateService applicationStateService = mock(ApplicationStateService.class);
        AutarkOsJobService jobService = jobService();
        BackupController controller = new BackupController(backupService, jobService, applicationStateService, plans);
        RestoreModels.RestoreResult result = new RestoreModels.RestoreResult(
                42L,
                "warning",
                "Data was restored for Vaultwarden, but Autark-OS could not restart it.",
                List.of("vaultwarden"), List.of(), List.of(),
                List.of("Restored managed files.", "Autark-OS could not start Vaultwarden: port 8080 is already in use."),
                Instant.parse("2026-06-21T12:00:00Z"));
        when(backupService.restore(42L, "vaultwarden", restoreReview())).thenReturn(result);

        AutarkOsJob job = controller.restore(42L, new RestoreModels.RestoreRequest("vaultwarden", restoreReview()));

        jobService.runQueuedJobsNow();

        AutarkOsJob completed = jobService.findById(job.jobId()).orElseThrow();
        assertThat(completed.status()).isEqualTo("failed");
        assertThat(completed.error().message()).contains("could not restart");
        assertThat(completed.steps()).extracting(AutarkOsJobStep::status)
                .containsExactly("failed");
        assertThat(completed.steps().getFirst().message()).contains("could not restart");
    }

    @Test
    void replayingAnAcceptedRestoreReturnsTheSameJobEvenAfterCompletion() {
        var backups = mock(BackupService.class);
        var jobs = jobService();
        var controller = new BackupController(backups, jobs, mock(ApplicationStateService.class), mock(BackupPlanService.class));
        var request = new RestoreModels.RestoreRequest("homepage", restoreReview());
        when(backups.restore(42L, "homepage", restoreReview())).thenReturn(new RestoreModels.RestoreResult(42L,
                "completed", "Restored Homepage from archive #42", List.of("homepage"), List.of(), List.of(), List.of(), Instant.now()));
        var first = controller.restore(42L, request);
        assertThat(controller.restore(42L, request).jobId()).isEqualTo(first.jobId());
        jobs.runQueuedJobsNow();
        var replay = controller.restore(42L, request);
        assertThat(replay.jobId()).isEqualTo(first.jobId());
        assertThat(replay.status()).isEqualTo("succeeded");
        verify(backups, times(1)).restore(42L, "homepage", restoreReview());
    }

    @Test
    void archiveDetailsAreMetadataOnlyAndDoNotRunVerificationOrRestorePlanning() {
        var backups = mock(BackupService.class);
        var controller = new BackupController(backups, jobService(), mock(ApplicationStateService.class), mock(BackupPlanService.class));
        controller.restorePoint(42L);
        verify(backups).restorePoint(42L);
        verify(backups, never()).verify(42L);
        verify(backups, never()).restorePlan(42L, null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.restore(42L, new RestoreModels.RestoreRequest(null, null)))
                .hasMessageContaining("Review the restore plan");
    }

    private String restoreReview() { return "a".repeat(64) + "." + "12345678-1234-1234-1234-123456789012"; }

    private BackupModels.BackupRunRequest reviewed() {
        return new BackupModels.BackupRunRequest("reviewed-plan");
    }

    private AutarkOsJobService jobService() {
        AutarkOsRuntimeProperties properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(runtimeRoot.toString());
        AutarkOsJobRepository repository = JpaTestRepositories.jobRepository(new RuntimeLayout(properties));
        return new AutarkOsJobService(repository, Runnable::run, false);
    }
}
