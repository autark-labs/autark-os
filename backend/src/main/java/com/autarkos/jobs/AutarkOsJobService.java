package com.autarkos.jobs;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.autarkos.api.AutarkOsStates;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

@Service
public class AutarkOsJobService {

    private final AutarkOsJobRepository repository;
    private final Executor executor;
    // Install, update, and rollback all mutate a Compose project; keep them in one lane.
    private final Executor installationExecutor;
    private final boolean autoRun;
    private final boolean reconcileOnStartup;
    private final Supplier<Instant> clock;
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final ConcurrentHashMap<String, Runnable> queuedTasks = new ConcurrentHashMap<>();
    // In-memory requests use exact signatures. Reviewed installs also have
    // a durable ID so a lost response can be retried across restarts.
    private final ConcurrentHashMap<String, RequestSignature> activeRequests = new ConcurrentHashMap<>();
    private final Object jobStartTransition = new Object();
    private final ThreadLocal<String> executingJob = new ThreadLocal<>();

    @Autowired
    public AutarkOsJobService(AutarkOsJobRepository repository, @Value("${autark-os.jobs.reconcile-on-startup:true}") boolean reconcileOnStartup) {
        this(repository, command -> Thread.ofVirtual().name("autark-os-job-", 0).start(command), true, Instant::now, reconcileOnStartup);
    }

    public AutarkOsJobService(AutarkOsJobRepository repository, Executor executor, boolean autoRun) {
        this(repository, executor, autoRun, Instant::now, true);
    }

    AutarkOsJobService(AutarkOsJobRepository repository, Executor executor, boolean autoRun, Supplier<Instant> clock) {
        this(repository, executor, autoRun, clock, true);
    }

    AutarkOsJobService(AutarkOsJobRepository repository, Executor executor, boolean autoRun, Supplier<Instant> clock, boolean reconcileOnStartup) {
        this.repository = repository;
        this.executor = executor;
        this.installationExecutor = new SerialExecutor(executor);
        this.autoRun = autoRun;
        this.clock = clock;
        this.reconcileOnStartup = reconcileOnStartup;
    }

    public AutarkOsJob start(String type, String subjectId, List<AutarkOsJobStep> steps, Supplier<AutarkOsJobOutcome> operation) {
        return startWithJob(type, subjectId, steps, ignored -> operation.get());
    }

    public AutarkOsJob startWithJob(String type, String subjectId, List<AutarkOsJobStep> steps, Function<AutarkOsJob, AutarkOsJobOutcome> operation) {
        return startWithJob(type, subjectId, steps, Map.of(), operation);
    }

    public AutarkOsJob startWithJob(String type, String subjectId, List<AutarkOsJobStep> steps, Object parameters, Function<AutarkOsJob, AutarkOsJobOutcome> operation) {
        return startWithId(null, type, subjectId, steps, parameters, operation, null);
    }

    /** Replay a reviewed request without repeating an already accepted destructive operation. */
    public AutarkOsJob startReviewedOnce(String key, String type, String subjectId, List<AutarkOsJobStep> steps, Supplier<AutarkOsJobOutcome> operation) {
        return startReviewedWithJob(key, type, subjectId, steps, ignored -> operation.get());
    }

    public AutarkOsJob startReviewedWithJob(String key, String type, String subjectId, List<AutarkOsJobStep> steps,
            Function<AutarkOsJob, AutarkOsJobOutcome> operation) {
        return startWithId(onceJobId("review:" + key), type, subjectId, steps, key, operation, null);
    }

    public AutarkOsJob queueReviewedInstall(String key, String appId, List<AutarkOsJobStep> steps,
            String reviewedInputs, Function<AutarkOsJob, AutarkOsJobOutcome> operation) {
        return startWithId(onceJobId("review:" + key), AutarkOsStates.JobType.INSTALL_APP,
                appId, steps, key, operation, reviewedInputs);
    }

    private AutarkOsJob startWithId(String jobId, String type, String subjectId, List<AutarkOsJobStep> steps, Object parameters, Function<AutarkOsJob, AutarkOsJobOutcome> operation, String reviewedInputs) {
        RequestSignature request = signature(steps, parameters);
        AutarkOsJob job;
        synchronized (jobStartTransition) {
            if (jobId != null) {
                var accepted = findById(jobId);
                if (accepted.isPresent()) return accepted.get();
            }
            Optional<AutarkOsJob> active = existingForRequest(type, subjectId, steps, parameters);
            if (active.isPresent()) {
                return active.get();
            }
            job = create(jobId, type, subjectId, steps, reviewedInputs);
            activeRequests.put(job.jobId(), request);
            Runnable task = () -> run(job, operation);
            queuedTasks.put(job.jobId(), task);
            // Submit to the serial lane in the same order in which approvals were saved.
            if (autoRun && usesInstallationLane(type)) schedule(job);
        }
        if (autoRun && !usesInstallationLane(type)) schedule(job);
        return job;
    }

    /** One persisted attempt per calendar window, including failed and interrupted attempts. */
    public AutarkOsJob startOnce(String key, String type, String subjectId, List<AutarkOsJobStep> steps, Supplier<AutarkOsJobOutcome> operation) {
        return startScheduledId(onceJobId(key), type, subjectId, steps, operation);
    }

    public static String onceJobId(String key) {
        return "job_once_" + UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-", "");
    }

    /** Queued or coordinator-waiting work has not touched app data and can safely resume. */
    public void resumeInterruptedScheduledJobs(String type, String subjectId, List<AutarkOsJobStep> steps, Supplier<AutarkOsJobOutcome> operation) {
        for (var entity : repository.interruptedScheduledJobs(type, subjectId)) {
            var job = toDomain(entity);
            if (interruptedBeforeExecution(job)) startScheduledId(job.jobId(), type, subjectId, steps, operation);
        }
    }

    private AutarkOsJob startScheduledId(String jobId, String type, String subjectId, List<AutarkOsJobStep> steps, Supplier<AutarkOsJobOutcome> operation) {
        AutarkOsJob job;
        synchronized (jobStartTransition) {
            var existing = findById(jobId);
            if (existing.isPresent() && !interruptedBeforeExecution(existing.get())) return existing.get();
            // Scheduled work persists while another mutation is busy. Its worker must
            // acquire the recovery coordinator before touching any app or archive.
            if (existing.isPresent()) {
                var entity = repository.findById(jobId).orElseThrow();
                entity.update("queued", steps.getFirst().id(), AutarkOsJobs.stepsJson(steps, objectMapper), null, null, "{}", clock.get().toString());
                job = toDomain(repository.save(entity));
            } else {
                job = create(jobId, type, subjectId, steps, null);
            }
            queuedTasks.put(jobId, () -> run(job, ignored -> operation.get()));
        }
        if (autoRun) schedule(job);
        return job;
    }

    private boolean interruptedBeforeExecution(AutarkOsJob job) {
        if (job.error() == null || !"job_interrupted".equals(job.error().code())) return false;
        String previousStatus = job.error().advancedDetails().get("previousStatus");
        return "queued".equals(previousStatus) || ("running".equals(previousStatus)
                && job.steps().size() == 1 && "wait_for_recovery".equals(job.steps().getFirst().id())
                && "failed".equals(job.steps().getFirst().status())
                && job.steps().getFirst().recovery() == null);
    }

    /** Preflight before validation/persistence; startWithJob checks again atomically. */
    public Optional<AutarkOsJob> existingForRequest(String type, String subjectId, List<AutarkOsJobStep> steps, Object parameters) {
        synchronized (jobStartTransition) {
            Optional<AutarkOsJob> active = activeFor(type, subjectId).or(() -> activeForResource(type, subjectId));
            if (active.isEmpty()) return Optional.empty();
            AutarkOsJob job = active.get();
            if (job.type().equals(AutarkOsJobs.clean(type, "job"))
                    && java.util.Objects.equals(job.subjectId(), AutarkOsJobs.blankToNull(subjectId))
                    && signature(steps, parameters).equals(activeRequests.get(job.jobId()))) {
                return active;
            }
            throw new JobConflictException(job);
        }
    }

    private RequestSignature signature(List<AutarkOsJobStep> steps, Object parameters) {
        return new RequestSignature(steps == null ? List.of() : steps.stream().map(AutarkOsJobStep::id).toList(),
                objectMapper.valueToTree(parameters == null ? Map.of() : parameters));
    }

    private record RequestSignature(List<String> stepIds, com.fasterxml.jackson.databind.JsonNode parameters) { }

    public List<AutarkOsJob> list() {
        return repository.recent(100).stream()
                .map(this::toDomain)
                .toList();
    }

    public Optional<AutarkOsJob> findById(String jobId) {
        return repository.findById(jobId).map(this::toDomain);
    }

    public Optional<AutarkOsJob> latestScheduledJob(String type, String subjectId) {
        return repository.latestScheduledJob(type, subjectId).map(this::toDomain);
    }

    public String executingJobId() {
        return executingJob.get();
    }

    /** Called inside the installation transaction, after the final progress step. */
    public void completeExecutingInstall(String appId) {
        String id = executingJobId();
        if (id == null) return;
        var job = findById(id).orElseThrow();
        if (!AutarkOsStates.JobType.INSTALL_APP.equals(job.type()) || !appId.equals(job.subjectId())) {
            throw new IllegalStateException("The active job does not match this installation.");
        }
        succeed(id, "Installation completed.", job.steps());
    }

    public List<AutarkOsJob> activeJobs() {
        return repository.activeJobs().stream().map(this::toDomain).toList();
    }

    /** Keep the recovery obligation in the same durable job, before touching a container. */
    public void recordAppRecovery(String jobId, String appName, AutarkOsJobStep.Recovery recovery, String status, String message) {
        if (jobId == null) return; // Synchronous internal/test invocation has no job wrapper.
        var job = findById(jobId).orElseThrow();
        var steps = new ArrayList<>(job.steps());
        String id = "resume_app:" + recovery.appId();
        var previous = steps.stream().filter(step -> id.equals(step.id())).findFirst();
        var step = new AutarkOsJobStep(id, "Restore availability for " + appName, status, message,
                previous.map(AutarkOsJobStep::startedAt).orElse(clock.get()),
                "succeeded".equals(status) || "failed".equals(status) ? clock.get() : null, recovery);
        int index = previous.map(steps::indexOf).orElse(steps.size());
        if (index == steps.size()) steps.add(step); else steps.set(index, step);
        recordProgress(jobId, steps);
    }

    public AutarkOsJob recordProgress(String jobId, List<AutarkOsJobStep> steps) {
        AutarkOsJob existing = findById(jobId).orElseThrow();
        if (terminalStatus(existing.status())) {
            return existing;
        }
        List<AutarkOsJobStep> safeSteps =
                steps == null ? List.of() : steps;
        return update(
                jobId,
                "running",
                progressStep(jobId, safeSteps),
                safeSteps,
                null,
                null,
                Map.of());
    }

    public Optional<AutarkOsJob> cancel(String jobId) {
        synchronized (jobStartTransition) {
            Optional<AutarkOsJob> existing = findById(jobId);
            if (existing.isEmpty()) {
                return Optional.empty();
            }
            AutarkOsJob job = existing.get();
            if (terminalStatus(job.status())) {
                return Optional.of(job);
            }
            if (!AutarkOsStates.JobStatus.QUEUED.equals(job.status())) {
                throw new JobCancellationConflictException(job.status());
            }
            Runnable cancelledTask = queuedTasks.remove(jobId);
            if (cancelledTask == null) {
                throw new JobCancellationConflictException("starting");
            }
            return Optional.of(cancelJob(jobId));
        }
    }

    /**
     * Reconciles a bounded external worker after this JVM was restarted. Only
     * callers that own the named job type may use it; it never executes a
     * command or requeues work.
     */
    public Optional<AutarkOsJob> reconcileExternalOutcome(
            String jobId,
            String expectedType,
            AutarkOsJobOutcome outcome) {
        Optional<AutarkOsJob> existing = findById(jobId);
        if (existing.isEmpty() || !expectedType.equals(existing.get().type())) {
            return Optional.empty();
        }
        if (terminalStatus(existing.get().status())) {
            return existing;
        }
        AutarkOsJobOutcome safe = outcome == null
                ? AutarkOsJobOutcome.failed("The external worker did not report an outcome.", List.of())
                : outcome;
        if ("failed".equals(safe.status())) {
            return Optional.of(fail(
                    jobId,
                    "external_worker_failed",
                    safe.message(),
                    Map.of(),
                    safe.steps()));
        }
        return Optional.of(succeed(jobId, safe.message(), safe.steps()));
    }

    @EventListener(ApplicationReadyEvent.class)
    @org.springframework.core.annotation.Order(100)
    public void reconcileInterruptedJobs() {
        if (!reconcileOnStartup) {
            return;
        }
        for (var entity : repository.activeJobs()) {
            // Only Discover can rebuild the operation, and only before its first claim.
            if (waitingInstall(entity) || queuedTasks.containsKey(entity.jobId())) continue;
            var job = toDomain(entity);
            fail(job.jobId(), "job_interrupted", interruptedMessage(job), Map.of("previousStatus", job.status()));
        }
    }

    private boolean waitingInstall(AutarkOsJobEntity entity) {
        return AutarkOsStates.JobType.INSTALL_APP.equals(entity.type())
                && "queued".equals(entity.status()) && entity.queuedInstallJson() != null;
    }

    public void resumeQueuedInstalls(BiFunction<AutarkOsJob, String, AutarkOsJobOutcome> execute) {
        if (!reconcileOnStartup) return;
        synchronized (jobStartTransition) {
            for (var entity : repository.activeJobs()) {
                if (!waitingInstall(entity)) continue;
                var job = toDomain(entity);
                String inputs = entity.queuedInstallJson();
                if (queuedTasks.putIfAbsent(job.jobId(), () -> run(job, active -> execute.apply(active, inputs))) == null
                        && autoRun) schedule(job);
            }
        }
    }

    public void runQueuedJobsNow() {
        activeJobs().stream().filter(job -> queuedTasks.containsKey(job.jobId())).forEach(this::schedule);
    }

    private void schedule(AutarkOsJob job) {
        Executor jobExecutor = usesInstallationLane(job.type())
                ? installationExecutor
                : executor;
        jobExecutor.execute(() -> {
            Runnable queued = claimQueuedTask(job);
            if (queued != null) {
                queued.run();
            }
        });
    }

    private Runnable claimQueuedTask(AutarkOsJob job) {
        synchronized (jobStartTransition) {
            Runnable queued = queuedTasks.remove(job.jobId());
            if (queued == null) {
                return null;
            }
            try {
                String firstStepId = job.steps().isEmpty() ? "" : job.steps().getFirst().id();
                markRunning(job.jobId(), firstStepId);
                return queued;
            } catch (RuntimeException exception) {
                fail(job.jobId(), "job_failed", safeMessage(exception), Map.of("exception", exception.getClass().getSimpleName()));
                return null;
            }
        }
    }

    private void run(AutarkOsJob job, Function<AutarkOsJob, AutarkOsJobOutcome> operation) {
        executingJob.set(job.jobId());
        try {
            AutarkOsJobOutcome outcome = operation.apply(job);
            if ("failed".equals(outcome.status())) {
                fail(job.jobId(), "job_failed", outcome.message(), Map.of(), outcome.steps());
            } else {
                succeed(job.jobId(), outcome.message(), outcome.steps());
            }
        } catch (RuntimeException exception) {
            fail(job.jobId(), "job_failed", safeMessage(exception), Map.of("exception", exception.getClass().getSimpleName()));
        } finally {
            executingJob.remove();
        }
    }

    private Optional<AutarkOsJob> activeFor(String type, String subjectId) {
        return repository.activeFor(AutarkOsJobs.clean(type, "job"), AutarkOsJobs.blankToNull(subjectId))
                .map(this::toDomain);
    }

    /**
     * CE has one source of truth for host mutations. Different actions against the same app
     * (for example backup and uninstall) must conflict, not impersonate the active job.
     * A full backup or restore holds the shared app lane.
     */
    private Optional<AutarkOsJob> activeForResource(String type, String subjectId) {
        String requestedResource = resourceKey(type, subjectId);
        if (requestedResource.isBlank()) {
            return Optional.empty();
        }
        return repository.activeJobs().stream()
                .map(this::toDomain)
                .filter(job -> resourcesConflict(requestedResource, resourceKey(job.type(), job.subjectId())))
                .findFirst();
    }

    private String resourceKey(String type, String subjectId) {
        String subject = AutarkOsJobs.blankToNull(subjectId);
        if (subject == null) {
            return "";
        }
        if (AutarkOsStates.JobType.BACKUP_RESTORE.equals(type)) {
            int separator = subject.indexOf(':');
            String target = separator < 0 ? subject : subject.substring(separator + 1);
            return "all".equals(target) ? "app:*" : "app:" + target;
        }
        if (AutarkOsStates.JobType.BACKUP.equals(type)
                && ("__full__".equals(subject) || "__routine__".equals(subject))) {
            return "app:*";
        }
        if (List.of(
                AutarkOsStates.JobType.INSTALL_APP,
                AutarkOsStates.JobType.RECOVER_APP,
                AutarkOsStates.JobType.START_APP,
                AutarkOsStates.JobType.STOP_APP,
                AutarkOsStates.JobType.RESTART_APP,
                AutarkOsStates.JobType.REPAIR_APP,
                AutarkOsStates.JobType.SAVE_APP_SETTINGS,
                AutarkOsStates.JobType.BACKUP,
                AutarkOsStates.JobType.STORAGE_CLEANUP,
                AutarkOsStates.JobType.UNINSTALL_APP).contains(type)) {
            return "app:" + subject;
        }
        if ("pro_module_change".equals(type)) {
            return "pro:" + subject;
        }
        return "";
    }

    private boolean resourcesConflict(String requested, String active) {
        if (requested.isBlank() || active.isBlank()) {
            return false;
        }
        if (requested.equals(active)) {
            return true;
        }
        return ("app:*".equals(requested) && active.startsWith("app:"))
                || ("app:*".equals(active) && requested.startsWith("app:"));
    }

    private String progressStep(
            String jobId,
            List<AutarkOsJobStep> steps) {
        if (steps.isEmpty()) {
            return currentStep(jobId);
        }
        return steps.stream()
                .filter(step -> AutarkOsStates.JobStatus.RUNNING.equals(
                        step.status()))
                .findFirst()
                .or(() -> steps.stream()
                        .filter(step ->
                                AutarkOsStates.JobStatus.FAILED.equals(
                                        step.status()))
                        .findFirst())
                .or(() -> steps.stream()
                        .filter(step ->
                                AutarkOsStates.JobStatus.PENDING.equals(
                                        step.status()))
                        .findFirst())
                .orElse(steps.getLast())
                .id();
    }

    private AutarkOsJob create(String jobId, String type, String subjectId, List<AutarkOsJobStep> steps, String reviewedInputs) {
        if (jobId == null) jobId = "job_" + UUID.randomUUID().toString().replace("-", "");
        Instant now = clock.get();
        List<AutarkOsJobStep> safeSteps = steps == null ? List.of() : steps;
        String currentStep = safeSteps.isEmpty() ? "" : safeSteps.getFirst().id();
        var entity = new AutarkOsJobEntity(
                jobId,
                AutarkOsJobs.clean(type, "job"),
                AutarkOsJobs.blankToNull(subjectId),
                "queued",
                currentStep,
                AutarkOsJobs.stepsJson(safeSteps, objectMapper),
                now.toString(),
                now.toString());
        entity.queueInstall(reviewedInputs);
        return toDomain(repository.save(entity));
    }

    private AutarkOsJob markRunning(String jobId, String stepId) {
        return update(jobId, "running", stepId, markStep(jobId, stepId, "running", "Started.", true), null, null, Map.of());
    }

    private AutarkOsJob succeed(String jobId, String message, List<AutarkOsJobStep> steps) {
        List<AutarkOsJobStep> nextSteps = preserveRecovery(jobId, steps == null || steps.isEmpty() ? markAllPending(jobId, "succeeded", message) : steps);
        if (nextSteps.stream().anyMatch(step -> step.recovery() != null && !"succeeded".equals(step.status()))) {
            return fail(jobId, "app_recovery_required", message + " App availability needs attention. Open My Apps to review recovery.", Map.of(), nextSteps);
        }
        String currentStep = nextSteps.isEmpty() ? "" : nextSteps.getLast().id();
        return update(jobId, "succeeded", currentStep, nextSteps, null, null, Map.of());
    }

    private AutarkOsJob fail(String jobId, String code, String message, Map<String, String> details) {
        var steps = markRunningStepFailed(jobId, message);
        return update(jobId, "failed", failedStepId(steps), steps, AutarkOsJobs.clean(code, "job_failed"), AutarkOsJobs.clean(message, "Job failed."), details == null ? Map.of() : details);
    }

    private AutarkOsJob fail(String jobId, String code, String message, Map<String, String> details, List<AutarkOsJobStep> steps) {
        if (steps == null || steps.isEmpty()) {
            return fail(jobId, code, message, details);
        }
        var retained = preserveRecovery(jobId, steps);
        return update(jobId, "failed", failedStepId(retained), retained, AutarkOsJobs.clean(code, "job_failed"), AutarkOsJobs.clean(message, "Job failed."), details == null ? Map.of() : details);
    }

    private List<AutarkOsJobStep> preserveRecovery(String jobId, List<AutarkOsJobStep> proposed) {
        var result = new ArrayList<>(proposed.stream().filter(step -> step.recovery() == null).toList());
        findById(jobId).orElseThrow().steps().stream().filter(step -> step.recovery() != null).forEach(result::add);
        return result;
    }

    private AutarkOsJob cancelJob(String jobId) {
        return update(jobId, "cancelled", currentStep(jobId), findById(jobId).orElseThrow().steps(), null, null, Map.of());
    }

    private AutarkOsJob update(String jobId, String status, String currentStep, List<AutarkOsJobStep> steps, String errorCode, String errorMessage, Map<String, String> errorDetails) {
        AutarkOsJobEntity entity = repository.findById(jobId).orElseThrow();
        if (terminalStatus(entity.status())) {
            return toDomain(entity);
        }
        entity.update(
                status,
                currentStep,
                AutarkOsJobs.stepsJson(steps, objectMapper),
                errorCode,
                errorMessage,
                AutarkOsJobs.errorDetailsJson(errorDetails, objectMapper),
                clock.get().toString());
        AutarkOsJob saved = toDomain(repository.save(entity));
        if (terminalStatus(saved.status())) activeRequests.remove(jobId);
        return saved;
    }

    private List<AutarkOsJobStep> markStep(String jobId, String stepId, String status, String message, boolean started) {
        Instant now = clock.get();
        return findById(jobId).orElseThrow().steps().stream()
                .map(step -> step.id().equals(stepId) ? step.withStatus(status, message, started ? now : null, "succeeded".equals(status) || "failed".equals(status) ? now : null) : step)
                .toList();
    }

    private List<AutarkOsJobStep> markAllPending(String jobId, String status, String message) {
        Instant now = clock.get();
        return findById(jobId).orElseThrow().steps().stream()
                .map(step -> "pending".equals(step.status()) ? step.withStatus(status, message, null, now) : step)
                .toList();
    }

    private List<AutarkOsJobStep> markRunningStepFailed(String jobId, String message) {
        Instant now = clock.get();
        return findById(jobId).orElseThrow().steps().stream()
                .map(step -> "running".equals(step.status()) ? step.withStatus("failed", message, null, now) : step)
                .toList();
    }

    private String failedStepId(List<AutarkOsJobStep> steps) {
        return steps.stream()
                .filter(step -> "failed".equals(step.status()))
                .map(AutarkOsJobStep::id)
                .findFirst()
                .orElseGet(() -> steps.isEmpty() ? "" : steps.getLast().id());
    }

    private String currentStep(String jobId) {
        return findById(jobId).map(AutarkOsJob::currentStep).orElse("");
    }

    private AutarkOsJob toDomain(AutarkOsJobEntity entity) {
        return AutarkOsJobs.toDomain(entity, objectMapper);
    }

    private String interruptedMessage(AutarkOsJob job) {
        var unresolved = job.steps().stream().filter(step -> step.recovery() != null && !"succeeded".equals(step.status())).toList();
        if (!unresolved.isEmpty()) {
            return unresolved.stream().anyMatch(step -> !step.recovery().resumeAllowed())
                    ? "This operation was interrupted. Keep the affected app stopped and review its verified safety checkpoint in Backups before starting it."
                    : "This operation was interrupted and app availability could not be restored. Open My Apps to review the app and retry starting it.";
        }
        return switch (job.type()) {
            case "app_drive" -> "The app drive change was interrupted. Check the active drive and app status in Storage before retrying.";
            case AutarkOsStates.JobType.STORAGE_CLEANUP -> "Storage cleanup was interrupted. Review the folder in Storage and any manual recovery archive in the backup destination's storage-cleanup folder before retrying. Cleanup was not automatically resumed.";
            case AutarkOsStates.JobType.INSTALL_APP -> "This app install was interrupted when Autark-OS stopped. Review My Apps, then retry the install if needed.";
            case AutarkOsStates.JobType.RECOVER_APP -> "This app recovery was interrupted when Autark-OS stopped. Autark-OS kept the safety checkpoint; review the app before starting recovery again.";
            case AutarkOsStates.JobType.SAVE_APP_SETTINGS -> "This settings change was interrupted. Autark-OS will try the saved recovery. If attention is still needed, use Repair in My Apps.";
            case "pro_module_change" -> "This Autark Pro module operation was interrupted. Its persisted state will be recovered safely.";
            case AutarkOsStates.JobType.BACKUP_RESTORE -> "Restore was interrupted. Check your files before retrying. If needed, look for the safety checkpoint in Backups.";
            case "backup" -> "This backup was interrupted when Autark-OS stopped. Rerun the backup to create a fresh restore point.";
            default -> "This job was interrupted when Autark-OS stopped. Start it again if it is still needed.";
        };
    }

    private boolean usesInstallationLane(String type) {
        return List.of(
                AutarkOsStates.JobType.SAVE_APP_SETTINGS,
                AutarkOsStates.JobType.INSTALL_APP,
                AutarkOsStates.JobType.RECOVER_APP,
                "pro_module_change").contains(type);
    }

    private String safeMessage(RuntimeException exception) {
        return exception.getMessage() == null || exception.getMessage().isBlank()
                ? "Autark-OS could not finish this job."
                : exception.getMessage();
    }

    private boolean terminalStatus(String status) {
        return AutarkOsStates.JobStatus.SUCCEEDED.equals(status)
                || AutarkOsStates.JobStatus.FAILED.equals(status)
                || AutarkOsStates.JobStatus.CANCELLED.equals(status)
                || AutarkOsStates.JobStatus.CANCELED.equals(status);
    }

    private static final class SerialExecutor implements Executor {

        private final Executor delegate;
        private final Queue<Runnable> tasks = new ArrayDeque<>();
        private Runnable activeTask;

        private SerialExecutor(Executor delegate) {
            this.delegate = delegate;
        }

        @Override
        public synchronized void execute(Runnable command) {
            tasks.add(() -> {
                try {
                    command.run();
                } finally {
                    scheduleNext();
                }
            });
            if (activeTask == null) {
                scheduleNext();
            }
        }

        private synchronized void scheduleNext() {
            activeTask = tasks.poll();
            if (activeTask != null) {
                delegate.execute(activeTask);
            }
        }
    }
}
