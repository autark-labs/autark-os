package com.autarkos.backups;

import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

/**
 * Owns the single backend-wide slot for operations that read or replace live
 * app data or mutate recovery archives.
 *
 * Autark-OS runs one backend process per appliance. Jobs, scheduled work, and
 * direct API mutations all share this singleton, so frontend state cannot be
 * used as a safety boundary.
 */
@Service
public class RecoveryOperationCoordinator {

    @org.springframework.beans.factory.annotation.Autowired
    private com.autarkos.marketplace.runtime.RuntimeLayout layout;

    private final java.util.Set<String> checkpointApps = new java.util.HashSet<>();

    public synchronized void expectCheckpointDowntime(String appId) {
        if (activeOperation != null && activeOperation.ownerThread() == Thread.currentThread()) {
            checkpointApps.add(appId);
        }
    }

    public synchronized boolean plannedDowntime(String appId) {
        return activeOperation != null && (activeOperation.operation() == Operation.APP_DRIVE || checkpointApps.contains(appId));
    }

    public boolean appDriveReady() {
        return layout == null || layout.drives().connected();
    }

    private ActiveOperation activeOperation;
    private long nextLeaseId;

    public <T> T runExclusive(Operation operation, Supplier<T> action) {
        try (Lease ignored = acquire(operation)) {
            return action.get();
        }
    }

    /** Durable scheduled jobs wait here instead of consuming a due window while busy. */
    public <T> T runExclusiveWaiting(Operation operation, Supplier<T> action) {
        Lease lease;
        synchronized (this) {
            while (activeOperation != null && activeOperation.ownerThread() != Thread.currentThread()) {
                try {
                    wait();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Scheduled backup was interrupted while waiting for another recovery operation.", exception);
                }
            }
            lease = acquire(operation);
        }
        try (lease) {
            return action.get();
        }
    }

    public <T> Optional<T> tryRunExclusive(Operation operation, Supplier<T> action) {
        Optional<Lease> lease = tryAcquire(operation);
        if (lease.isEmpty()) {
            return Optional.empty();
        }
        try (Lease ignored = lease.get()) {
            return Optional.ofNullable(action.get());
        }
    }

    public synchronized Optional<Operation> activeOperation() {
        return Optional.ofNullable(activeOperation).map(ActiveOperation::operation);
    }

    private synchronized Lease acquire(Operation operation) {
        if (activeOperation != null) {
            if (activeOperation.ownerThread() == Thread.currentThread()) {
                return Lease.nested();
            }
            throw new RecoveryOperationConflictException(activeOperation.operation(), operation);
        }
        return reserve(operation);
    }

    private synchronized Optional<Lease> tryAcquire(Operation operation) {
        if (activeOperation != null) {
            return Optional.empty();
        }
        return Optional.of(reserve(operation));
    }

    private Lease reserve(Operation operation) {
        if (layout != null && operation != Operation.APP_DRIVE && operation != Operation.BACKUP_DESTINATION_CHANGE
                && operation != Operation.RESTORE_VERIFICATION && operation != Operation.BACKUP_RETENTION) {
            layout.drives().requireConnected();
        }
        long leaseId = ++nextLeaseId;
        activeOperation = new ActiveOperation(leaseId, operation, Thread.currentThread());
        return new Lease(this, leaseId);
    }

    private synchronized void release(long leaseId) {
        if (activeOperation != null && activeOperation.leaseId() == leaseId) {
            checkpointApps.clear();
            activeOperation = null;
            notifyAll();
        }
    }

    public enum Operation {
        APP_DRIVE("an app drive change", "changing the app drive"),
        APP_BACKUP("an app backup", "creating an app backup"),
        FULL_BACKUP("a full backup", "creating a full backup"),
        ROUTINE_BACKUP("a routine backup", "creating a routine backup"),
        RESTORE_PLAN("restore review", "preparing a restore plan"),
        RESTORE_VERIFICATION("restore-point verification", "verifying a restore point"),
        RESTORE("a restore", "restoring app data"),
        BACKUP_RETENTION("backup cleanup", "cleaning up older restore points"),
        STORAGE_CLEANUP("storage cleanup", "cleaning up unused app data"),
        BACKUP_DESTINATION_CHANGE("a backup destination change", "changing the backup destination"),
        APP_LIFECYCLE("an app lifecycle action", "changing an app's running state"),
        APP_INSTALL("an app install", "installing an app"),
        APP_RECOVERY("an app recovery", "recovering an app"),
        UNINSTALL_CHECKPOINT("an app uninstall", "creating an uninstall safety checkpoint");

        private final String actionLabel;
        private final String inProgressLabel;

        Operation(String actionLabel, String inProgressLabel) {
            this.actionLabel = actionLabel;
            this.inProgressLabel = inProgressLabel;
        }

        public String actionLabel() {
            return actionLabel;
        }

        public String inProgressLabel() {
            return inProgressLabel;
        }
    }

    private record ActiveOperation(long leaseId, Operation operation, Thread ownerThread) {
    }

    private static final class Lease implements AutoCloseable {

        private final RecoveryOperationCoordinator coordinator;
        private final long leaseId;
        private boolean closed;

        private Lease(RecoveryOperationCoordinator coordinator, long leaseId) {
            this.coordinator = coordinator;
            this.leaseId = leaseId;
        }

        private static Lease nested() {
            return new Lease(null, 0);
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                if (coordinator != null) {
                    coordinator.release(leaseId);
                }
            }
        }
    }
}
