package com.autarkos.apps;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Comparator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.function.Function;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.api.AppOperationView;
import com.autarkos.host.DockerInventoryService;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.host.ObservedService;
import com.autarkos.host.ObservedServiceService;
import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.install.AppLifecycleService;
import com.autarkos.marketplace.install.AppRuntimeView;

@Service
public class ApplicationStateService {

    private static final Duration SNAPSHOT_REFRESH_INTERVAL = Duration.ofSeconds(10);

    private final Function<DockerInventorySnapshot, List<AppRuntimeView>> runtimeAppViews;
    private Function<DockerInventorySnapshot, List<ComposeProjects.View>> projectViews = inventory -> List.of();
    private final Supplier<DockerInventorySnapshot> dockerInventory;
    private final ObservedServiceService observedServiceService;
    private final ApplicationInventoryService applicationInventoryService;
    private final Supplier<Instant> clock;
    private final Supplier<List<AutarkOsJob>> jobs;
    private final Executor backgroundRefreshExecutor;
    private final ThreadPoolExecutor ownedBackgroundRefreshExecutor;
    private final AtomicReference<ApplicationState> cached;
    private final ReentrantLock refreshLock = new ReentrantLock();
    private final AtomicBoolean backgroundRefreshQueued = new AtomicBoolean(false);

    @Autowired
    public ApplicationStateService(
            AppLifecycleService appLifecycleService,
            DockerInventoryService dockerInventoryService,
            ObservedServiceService observedServiceService,
            ApplicationInventoryService applicationInventoryService,
            AutarkOsJobService jobService, ComposeProjects projects) {
        this(
                appLifecycleService::listApps,
                dockerInventoryService::requireFresh,
                observedServiceService,
                applicationInventoryService,
                Instant::now,
                jobService::list,
                defaultBackgroundRefreshExecutor(),
                true);
        projectViews = projects::views;
    }

    ApplicationStateService(
            Function<DockerInventorySnapshot, List<AppRuntimeView>> runtimeAppViews,
            Supplier<DockerInventorySnapshot> dockerInventory,
            ObservedServiceService observedServiceService,
            ApplicationInventoryService applicationInventoryService,
            Supplier<Instant> clock,
            Supplier<List<AutarkOsJob>> jobs,
            Executor backgroundRefreshExecutor,
            boolean ownsBackgroundRefreshExecutor) {
        this.runtimeAppViews = runtimeAppViews;
        this.dockerInventory = dockerInventory;
        this.observedServiceService = observedServiceService;
        this.applicationInventoryService = applicationInventoryService;
        this.clock = clock;
        this.jobs = jobs == null ? List::of : jobs;
        this.backgroundRefreshExecutor = backgroundRefreshExecutor;
        this.ownedBackgroundRefreshExecutor = ownsBackgroundRefreshExecutor && backgroundRefreshExecutor instanceof ThreadPoolExecutor executor ? executor : null;
        Instant now = clock.get();
        this.cached = new AtomicReference<>(new ApplicationState(
                List.of(),
                null,
                AutarkOsStates.SnapshotState.STALE,
                null,
                null,
                true,
                "",
                now));
    }

    public ApplicationState snapshot() {
        return cached.get();
    }

    public ApplicationState refreshNow() {
        if (!refreshLock.tryLock()) {
            return cached.get();
        }
        return refreshLocked();
    }

    public ApplicationState refreshNowExclusively() {
        refreshLock.lock();
        return refreshLocked();
    }

    private ApplicationState refreshLocked() {
        Instant now = clock.get();
        try {
            ApplicationState refreshed = buildSnapshot(now);
            cached.set(refreshed);
            return refreshed;
        } catch (RuntimeException exception) {
            ApplicationState failed = markFailed(cached.get(), now, exception);
            cached.set(failed);
            return failed;
        } finally {
            refreshLock.unlock();
        }
    }

    public void invalidate() {
        refreshNow();
    }

    public void refreshInBackground() {
        if (!backgroundRefreshQueued.compareAndSet(false, true)) {
            return;
        }
        Instant startedAt = clock.get();
        cached.set(markRunning(cached.get(), startedAt));
        try {
            backgroundRefreshExecutor.execute(() -> {
                try {
                    refreshNow();
                } finally {
                    backgroundRefreshQueued.set(false);
                }
            });
        } catch (RuntimeException exception) {
            try {
                cached.set(markFailed(cached.get(), startedAt, exception));
            } finally {
                backgroundRefreshQueued.set(false);
            }
            throw exception;
        }
    }

    @PreDestroy
    public void shutdownBackgroundRefreshExecutor() {
        if (ownedBackgroundRefreshExecutor != null) {
            ownedBackgroundRefreshExecutor.shutdownNow();
        }
    }

    @Scheduled(
            initialDelayString = "${autark-os.application-state.initial-delay-ms:1000}",
            fixedDelayString = "${autark-os.application-state.refresh-interval-ms:10000}")
    public void refreshOnSchedule() {
        refreshNow();
    }

    private ApplicationState buildSnapshot(Instant startedAt) {
        DockerInventorySnapshot inventory = dockerInventory.get();
        inventory.requireUsable();
        observedServiceService.refresh(inventory);
        List<AppRuntimeView> runtime = runtimeAppViews.apply(inventory).stream()
                .sorted(Comparator.comparing(this::managedSortName).thenComparing(AppRuntimeView::appId))
                .toList();
        List<AutarkOsJob> recentJobs = jobs.get();
        List<AutarkOsJob> lifecycleJobs = recentJobs.stream()
                .filter(this::isLifecycleOperationJob)
                .sorted(Comparator.comparing(AutarkOsJob::updatedAt).reversed())
                .toList();
        Map<String, AppOperationView> operations = runtime.stream().collect(java.util.stream.Collectors.toMap(
                AppRuntimeView::appId, app -> operationFor(app, lifecycleJobs)));
        recentJobs.stream()
                .filter(job -> AutarkOsStates.JobType.INSTALL_APP.equals(job.type()))
                .filter(job -> AutarkOsStates.JobStatus.QUEUED.equals(job.status()) || AutarkOsStates.JobStatus.RUNNING.equals(job.status()))
                .forEach(job -> {
                    boolean queued = AutarkOsStates.JobStatus.QUEUED.equals(job.status());
                    String step = queued ? "Waiting to install" : currentStepText(job);
                    operations.put(job.subjectId(), AppOperationView.running(AutarkOsStates.OperationKind.INSTALLING,
                            queued ? "Queued" : "Installing", job.jobId(), step, step));
                });
        List<ObservedService> observed = observedServiceService.observedServices();
        // Older registrations and conflicts are evidence for recovery, never a second install catalog.
        List<ApplicationView> applications = applicationInventoryService.apps(inventory, observed, runtime, operations).stream()
                .filter(app -> app.relationship() != ApplicationRelationship.AVAILABLE).toList();
        Instant completedAt = clock.get();
        return new ApplicationState(
                applications,
                completedAt,
                AutarkOsStates.SnapshotState.IDLE,
                startedAt,
                completedAt,
                false,
                "",
                completedAt.plus(SNAPSHOT_REFRESH_INTERVAL), projectViews.apply(inventory));
    }

    private AppOperationView operationFor(AppRuntimeView app, List<AutarkOsJob> lifecycleJobs) {
        List<AutarkOsJob> matchingJobs = lifecycleJobs.stream()
                .filter(candidate -> jobTargetsApp(candidate, app.appId()))
                .toList();
        AutarkOsJob job = matchingJobs.stream().filter(candidate ->
                AutarkOsStates.JobStatus.QUEUED.equals(candidate.status()) || AutarkOsStates.JobStatus.RUNNING.equals(candidate.status()))
                .findFirst().orElseGet(() -> matchingJobs.stream()
                        .filter(candidate -> AutarkOsStates.JobStatus.FAILED.equals(candidate.status()))
                        .filter(candidate -> failedLifecycleJobStillRelevant(candidate, app))
                        .filter(candidate -> matchingJobs.stream().noneMatch(later ->
                                later.type().equals(candidate.type())
                                        && later.updatedAt().isAfter(candidate.updatedAt())
                                        && succeededFor(later, app.appId())))
                        .findFirst().orElse(null));
        return operationState(job, app);
    }

    private boolean succeededFor(AutarkOsJob job, String appId) {
        if (AutarkOsStates.JobType.BACKUP_RESTORE.equals(job.type()) && "all".equals(restoreTarget(job.subjectId()))) {
            // The archive may contain only a subset, and a later member can fail.
            return job.steps().stream().anyMatch(step -> ("record_result:" + appId).equals(step.id())
                    && AutarkOsStates.JobStatus.SUCCEEDED.equals(step.status()));
        }
        return AutarkOsStates.JobStatus.SUCCEEDED.equals(job.status());
    }

    private boolean isLifecycleOperationJob(AutarkOsJob job) {
        if (job == null || !List.of(
                AutarkOsStates.JobStatus.QUEUED,
                AutarkOsStates.JobStatus.RUNNING,
                AutarkOsStates.JobStatus.FAILED,
                AutarkOsStates.JobStatus.SUCCEEDED,
                AutarkOsStates.JobStatus.CANCELLED,
                AutarkOsStates.JobStatus.CANCELED).contains(job.status())) {
            return false;
        }
        return List.of(
                AutarkOsStates.JobType.START_APP,
                AutarkOsStates.JobType.STOP_APP,
                AutarkOsStates.JobType.RESTART_APP,
                AutarkOsStates.JobType.REPAIR_APP,
                AutarkOsStates.JobType.SAVE_APP_SETTINGS,
                AutarkOsStates.JobType.BACKUP,
                AutarkOsStates.JobType.BACKUP_VERIFY,
                AutarkOsStates.JobType.BACKUP_RESTORE,
                AutarkOsStates.JobType.UNINSTALL_APP).contains(job.type());
    }

    private boolean jobTargetsApp(AutarkOsJob job, String appId) {
        if (job == null || appId == null || appId.isBlank()) {
            return false;
        }
        if (unresolvedRecoveryTargets(job, appId)) return true;
        if (appId.equals(job.subjectId())) {
            return true;
        }
        if (!AutarkOsStates.JobType.BACKUP_RESTORE.equals(job.type())) {
            return false;
        }
        String restoreTarget = restoreTarget(job.subjectId());
        return "all".equals(restoreTarget) || appId.equals(restoreTarget);
    }

    private boolean unresolvedRecoveryTargets(AutarkOsJob job, String appId) {
        return job != null && job.steps().stream().anyMatch(step -> step.recovery() != null
                && appId.equals(step.recovery().appId()) && !"succeeded".equals(step.status()));
    }

    private String restoreTarget(String subjectId) {
        if (subjectId == null || subjectId.isBlank()) {
            return "";
        }
        int separator = subjectId.indexOf(':');
        return separator < 0 ? subjectId : subjectId.substring(separator + 1);
    }

    private AppOperationView operationState(AutarkOsJob job, AppRuntimeView app) {
        if (job == null) {
            return AppOperationView.idle();
        }
        if (AutarkOsStates.JobStatus.FAILED.equals(job.status())) {
            if (!failedLifecycleJobStillRelevant(job, app)) {
                return AppOperationView.idle();
            }
            return AppOperationView.failed(failedOperationLabel(job.type()), job.jobId(), job.error() == null ? "" : job.error().message(), job.type());
        }
        if (!AutarkOsStates.JobStatus.QUEUED.equals(job.status()) && !AutarkOsStates.JobStatus.RUNNING.equals(job.status())) {
            return AppOperationView.idle();
        }
        return AppOperationView.running(operationKind(job.type()), operationLabel(job.type()), job.jobId(), currentStepText(job), currentStepText(job));
    }

    private boolean failedLifecycleJobStillRelevant(AutarkOsJob job, AppRuntimeView app) {
        if (isFailedFullRestore(job)) {
            // A successful rollback resolves availability, not the owner's restore request.
            return unresolvedRecoveryTargets(job, app.appId()) || job.steps().stream().anyMatch(step ->
                    AutarkOsStates.JobStatus.FAILED.equals(step.status()) && step.id().endsWith(":" + app.appId()));
        }
        if (job != null && !List.of(AutarkOsStates.JobType.START_APP, AutarkOsStates.JobType.STOP_APP,
                AutarkOsStates.JobType.RESTART_APP, AutarkOsStates.JobType.REPAIR_APP).contains(job.type())) {
            return true;
        }
        return !List.of(ApplicationRuntimeState.READY, ApplicationRuntimeState.STARTING, ApplicationRuntimeState.STOPPED).contains(app.state());
    }

    private boolean isFailedFullRestore(AutarkOsJob job) {
        return job != null
                && AutarkOsStates.JobType.BACKUP_RESTORE.equals(job.type())
                && AutarkOsStates.JobStatus.FAILED.equals(job.status())
                && "all".equals(restoreTarget(job.subjectId()));
    }

    private String operationKind(String type) {
        return switch (type) {
            case AutarkOsStates.JobType.START_APP -> AutarkOsStates.OperationKind.STARTING;
            case AutarkOsStates.JobType.STOP_APP -> AutarkOsStates.OperationKind.STOPPING;
            case AutarkOsStates.JobType.RESTART_APP -> AutarkOsStates.OperationKind.RESTARTING;
            case AutarkOsStates.JobType.REPAIR_APP -> AutarkOsStates.OperationKind.REPAIRING;
            case AutarkOsStates.JobType.SAVE_APP_SETTINGS -> "saving_settings";
            case AutarkOsStates.JobType.BACKUP, AutarkOsStates.JobType.BACKUP_VERIFY -> AutarkOsStates.OperationKind.BACKING_UP;
            case AutarkOsStates.JobType.BACKUP_RESTORE -> AutarkOsStates.OperationKind.RESTORING;
            case AutarkOsStates.JobType.UNINSTALL_APP -> AutarkOsStates.OperationKind.UNINSTALLING;
            default -> AutarkOsStates.OperationKind.IDLE;
        };
    }

    private String operationLabel(String type) {
        return switch (type) {
            case AutarkOsStates.JobType.START_APP -> "Starting";
            case AutarkOsStates.JobType.STOP_APP -> "Pausing";
            case AutarkOsStates.JobType.RESTART_APP -> "Restarting";
            case AutarkOsStates.JobType.REPAIR_APP -> "Repairing";
            case AutarkOsStates.JobType.SAVE_APP_SETTINGS -> "Saving settings";
            case AutarkOsStates.JobType.BACKUP, AutarkOsStates.JobType.BACKUP_VERIFY -> "Creating backup";
            case AutarkOsStates.JobType.BACKUP_RESTORE -> "Restoring";
            case AutarkOsStates.JobType.UNINSTALL_APP -> "Uninstalling safely";
            default -> "Working";
        };
    }

    private String failedOperationLabel(String type) {
        return switch (type) {
            case AutarkOsStates.JobType.START_APP -> "Start failed";
            case AutarkOsStates.JobType.STOP_APP -> "Pause failed";
            case AutarkOsStates.JobType.RESTART_APP -> "Restart failed";
            case AutarkOsStates.JobType.REPAIR_APP -> "Repair failed";
            case AutarkOsStates.JobType.SAVE_APP_SETTINGS -> "Settings change failed";
            case AutarkOsStates.JobType.BACKUP -> "Backup failed";
            case AutarkOsStates.JobType.BACKUP_VERIFY -> "Backup verification failed";
            case AutarkOsStates.JobType.BACKUP_RESTORE -> "Restore failed";
            case AutarkOsStates.JobType.UNINSTALL_APP -> "Uninstall failed";
            default -> "Action failed";
        };
    }

    private String currentStepText(AutarkOsJob job) {
        AutarkOsJobStep step = job.steps().stream()
                .filter(candidate -> candidate.id().equals(job.currentStep()))
                .findFirst()
                .orElseGet(() -> job.steps().stream()
                        .filter(candidate -> AutarkOsStates.JobStatus.RUNNING.equals(candidate.status()))
                        .findFirst()
                        .orElseGet(() -> job.steps().stream()
                                .filter(candidate -> AutarkOsStates.JobStatus.PENDING.equals(candidate.status()))
                                .findFirst()
                                .orElse(null)));
        if (step == null) {
            return "";
        }
        return step.message() == null || step.message().isBlank() ? step.label() : step.message();
    }

    private String managedSortName(AppRuntimeView app) {
        return app.appName() == null ? "" : app.appName().toLowerCase(java.util.Locale.ROOT);
    }

    private ApplicationState markFailed(ApplicationState previous, Instant startedAt, RuntimeException exception) {
        Instant completedAt = clock.get();
        return new ApplicationState(
                previous.applications(),
                previous.updatedAt(),
                AutarkOsStates.SnapshotState.ERROR,
                startedAt,
                completedAt,
                true,
                exception.getMessage() == null || exception.getMessage().isBlank() ? exception.getClass().getSimpleName() : exception.getMessage(),
                completedAt.plus(SNAPSHOT_REFRESH_INTERVAL), previous.projects());
    }

    private ApplicationState markRunning(ApplicationState previous, Instant startedAt) {
        return new ApplicationState(
                previous.applications(),
                previous.updatedAt(),
                AutarkOsStates.JobStatus.RUNNING,
                startedAt,
                previous.refreshCompletedAt(),
                true,
                "",
                previous.nextRefreshAt(), previous.projects());
    }

    private static ThreadPoolExecutor defaultBackgroundRefreshExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1),
                runnable -> {
                    Thread thread = new Thread(runnable, "autark-os-app-state-refresh");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
        executor.prestartAllCoreThreads();
        return executor;
    }
}
