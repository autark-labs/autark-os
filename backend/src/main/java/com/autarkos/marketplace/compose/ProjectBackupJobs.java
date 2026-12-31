package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import com.autarkos.api.AutarkOsStates.JobType;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.backups.RecoveryOperationCoordinator.Operation;
import com.autarkos.jobs.*;
import com.autarkos.marketplace.install.InstallationException;
import org.springframework.stereotype.Service;

@Service
record ProjectBackupJobs(RecoveryOperationCoordinator recovery, AutarkOsJobService jobs, ApplicationStateService state) {
    interface Action {
        String run() throws IOException;
    }

    AutarkOsJob submit(String project, String step, String label, Operation operation, Action action) {
        return submit(project, step, label, operation, action, null);
    }

    AutarkOsJob submit(String project, String step, String label, Operation operation, Action action, String onceKey) {
        String type = operation == Operation.RESTORE ? JobType.BACKUP_RESTORE : JobType.BACKUP;
        var steps = List.of(AutarkOsJobStep.pending(step, label));
        Supplier<AutarkOsJobOutcome> run = () -> recovery.runExclusive(operation, () -> {
            if (operation != Operation.BACKUP_RETENTION) recovery.expectCheckpointDowntime(project);
            try {
                String result = action.run();
                return AutarkOsJobOutcome.succeeded(result, List.of(AutarkOsJobStep.succeeded(step, label, result)));
            } catch (IOException | RuntimeException failure) {
                String message = failure instanceof ComposePlan.Invalid || failure instanceof InstallationException
                        ? failure.getMessage()
                        : "Could not finish this operation. Check storage and app status before retrying.";
                if (failure.getSuppressed().length > 0) message += " Check the app in My Apps before resuming use.";
                return AutarkOsJobOutcome.failed(message, List.of(AutarkOsJobStep.failed(step, label, message)));
            } finally {
                if (operation != Operation.BACKUP_RETENTION) state.refreshNowExclusively();
            }
        });
        return onceKey == null
                ? jobs.startWithJob(type, project, steps, UUID.randomUUID().toString(), job -> run.get())
                : jobs.startReviewedOnce(onceKey, type, project, steps, run);
    }
}
