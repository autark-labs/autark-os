package com.autarkos.backups;

import java.nio.file.Path;
import java.time.Instant;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.springframework.util.function.SingletonSupplier;

import com.autarkos.api.AutarkOsStates;
import com.autarkos.host.DockerInventorySnapshot;
import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.install.AppRuntimeFiles;
import com.autarkos.marketplace.install.ManagedAppAttestationService;
import com.autarkos.marketplace.install.InstalledApp;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.system.ProjectSettings;
import com.autarkos.system.ProjectSettingsService;
import com.autarkos.system.RuntimeFileOperations;

class BackupReportService {

    private final InstalledAppRepository installedAppRepository;
    private final BackupRepository backupRepository;
    private final ProjectSettingsService projectSettingsService;
    private final RuntimeFileOperations fileOperations;
    private final BackupContractService backupContractService;
    private final ManagedAppAttestationService managedApps;
    private final BackupDestinationService destinationService;
    private final AutarkOsJobService jobs;

    BackupReportService(
            InstalledAppRepository installedAppRepository,
            BackupRepository backupRepository,
            ProjectSettingsService projectSettingsService,
            RuntimeFileOperations fileOperations,
            BackupContractService backupContractService,
            ManagedAppAttestationService managedApps,
            BackupDestinationService destinationService,
            AutarkOsJobService jobs) {
        this.installedAppRepository = installedAppRepository;
        this.backupRepository = backupRepository;
        this.projectSettingsService = projectSettingsService;
        this.fileOperations = fileOperations;
        this.backupContractService = backupContractService;
        this.managedApps = managedApps;
        this.destinationService = destinationService;
        this.jobs = jobs;
    }

    Function<ManagedAppAttestationService.Result, String> inventoryBackupCheck(DockerInventorySnapshot inventory) {
        var destination = SingletonSupplier.of(destinationService::current);
        return registration -> backupUnavailableReason(registration.app(),
                () -> backupContractService.backupContract(registration.app()), destination,
                () -> managedApps.verifyInventoryStorage(registration, inventory));
    }

    String backupUnavailableReason(InstalledApp app) {
        return backupUnavailableReason(app, () -> backupContractService.backupContract(app),
                destinationService::current, () -> managedApps.durableStorage(app, true));
    }

    private String backupUnavailableReason(InstalledApp app, Supplier<BackupModels.BackupContract> contractSource,
            Supplier<BackupModels.BackupDestination> destinationSource, Runnable checkStorage) {
        if (!AppRuntimeFiles.hasComposeFile(app.runtimePath())) {
            return "The original Compose file is missing. Review recovery in My Apps before backing up this app.";
        }
        var contract = contractSource.get();
        if (contract.reviewRequired()) return contract.summary();
        if (installedAppRepository.settingsRecoveryFor(app.appId()).isPresent()) {
            return "This app has an unfinished settings change. Use Repair in My Apps first.";
        }
        var destination = destinationSource.get();
        if (!destination.ready()) return destination.message();
        try {
            checkStorage.run();
        } catch (RuntimeException failure) {
            return "The managed data for this app could not be confirmed. Review it in My Apps before backing it up.";
        }
        return "";
    }

    private record Protection(InstalledApp app, ApplicationManifest manifest, InstallModels.BackupPolicy policy,
            List<RestorePoint> points, BackupModels.ProtectionFacts facts) { }

    private Protection protection(InstalledApp app, BackupModels.BackupDestination destination) {
        var manifest = backupContractService.profile(app);
        var policy = installedAppRepository.settingsFor(app.appId())
                .map(InstallModels.InstallSettings::backup).orElse(InstallModels.BackupPolicy.defaults());
        var points = backupRepository.containingApp(app.appId()).stream().map(RestorePoints::toDomain).toList();
        var facts = BackupProtectionPolicy.facts(app, policy.enabled(), manifest, points, destination);
        return new Protection(app, manifest, policy, points, facts);
    }

    BackupModels.ProtectionSummary protectionSummary(List<InstalledApp> installedApps) {
        var destination = destinationService.current();
        return summarize(installedApps.stream().map(app -> protection(app, destination)).toList(), destination);
    }

    private BackupModels.ProtectionSummary summarize(List<Protection> apps, BackupModels.BackupDestination destination) {
        List<RestorePoint> recent = backupRepository.recent(20).stream()
                .map(RestorePoints::toDomain)
                .toList();
        int protectedApps = (int) apps.stream().filter(app -> app.facts().hasVerifiedCopy()).count();
        int failedBackups = (int) recent.stream()
                .filter(point -> AutarkOsStates.RestorePointStatus.FAILED.equals(point.status())
                        || AutarkOsStates.RestorePointStatus.FAILED.equals(point.verificationStatus()))
                .count();
        String status = !destination.ready() || failedBackups > 0 ? "warning"
                : protectedApps < apps.size() ? "attention" : "protected";
        return new BackupModels.ProtectionSummary(status, headline(status, destination), apps.size(),
                protectedApps, failedBackups, recent, destination);
    }

    BackupModels.BackupReport report(List<InstalledApp> installedApps) {
        var destination = destinationService.current();
        var protection = installedApps.stream().map(app -> protection(app, destination)).toList();
        var summary = summarize(protection, destination);
        var settings = projectSettingsService.current();
        var checkStorage = managedApps.storageCheckForReport();
        List<BackupModels.AppBackupStatus> apps = protection.stream()
                .map(app -> appStatus(app, settings, destination, checkStorage))
                .sorted(Comparator.comparing(BackupModels.AppBackupStatus::appName))
                .toList();
        long backupStorage = destination.ready() ? fileOperations.measuredDirectorySize(Path.of(destination.configuredPath())) : -1;
        RestorePoint lastRoutine = backupRepository.latestRoutine(false).map(RestorePoints::toDomain).orElse(null);
        RestorePoint lastSuccessfulRoutine = backupRepository.latestRoutine(true).map(RestorePoints::toDomain).orElse(null);
        RestorePoint lastSuccessfulVerification = backupRepository.latestSuccessfulVerification().map(RestorePoints::toDomain).orElse(null);

        AutarkOsJob lastScheduledJob = jobs.latestScheduledJob(AutarkOsStates.JobType.BACKUP, "__routine__").orElse(null);

        return new BackupModels.BackupReport(
                summary.status(),
                summary.headline(),
                summary(summary.totalApps(), summary.protectedApps(), summary.failedBackups(), destination),
                new BackupModels.BackupSettingsSummary(
                        settings.automaticBackupsEnabled(),
                        settings.backupFrequency(),
                        settings.backupRetentionDays(),
                        settings.backupTime(),
                        settings.timeZone(),
                        nextRunLabel(settings),
                        schedulerHealth(settings, lastScheduledJob, destination),
                        schedulerMessage(settings, lastScheduledJob, destination),
                        lastRoutine,
                        lastSuccessfulRoutine,
                        lastSuccessfulVerification,
                        nextRoutineRun(settings, Instant.now())),
                summary.totalApps(),
                summary.protectedApps(),
                summary.totalApps() - summary.protectedApps(),
                summary.failedBackups(),
                backupStorage,
                destination.configuredPath(),
                apps,
                summary.recentRestorePoints(),
                destination,
                Instant.now());
    }

    String nextRoutineRun(ProjectSettings settings, Instant now) {
        if (!settings.automaticBackupsEnabled()) return "";
        Instant candidate = calendarWindow(settings, now);
        if (!candidate.isAfter(now)) {
            var job = jobs.findById(AutarkOsJobService.onceJobId(windowKey(settings, candidate)));
            if (job.isPresent() && List.of("succeeded", "failed", "cancelled").contains(job.get().status())) {
                candidate = nextWindow(settings, candidate);
            }
        }
        return candidate.toString();
    }

    record RoutineWindow(Instant startsAt, String key) { }

    static Optional<RoutineWindow> routineWindow(ProjectSettings settings, Instant now) {
        if (!settings.automaticBackupsEnabled()) return Optional.empty();
        Instant candidate = calendarWindow(settings, now);
        return candidate.isAfter(now) ? Optional.empty()
                : Optional.of(new RoutineWindow(candidate, windowKey(settings, candidate)));
    }

    private static String windowKey(ProjectSettings settings, Instant candidate) {
        return "routine:" + settings.backupFrequency() + ":" + settings.timeZone() + ":" + settings.backupTime() + ":" + candidate;
    }

    // No historical catch-up on first enable. Daily/weekly windows use local calendar
    // time; DST gaps move forward, overlaps use the earlier offset exactly once.
    // Hourly windows follow elapsed hours and therefore include both repeated hours.
    private static Instant calendarWindow(ProjectSettings settings, Instant now) {
        ZoneId zone = ZoneId.of(settings.timeZone());
        ZonedDateTime local = now.atZone(zone);
        LocalTime time = parseBackupTime(settings.backupTime());
        if ("hourly".equals(settings.backupFrequency())) {
            ZonedDateTime candidate = local.withMinute(time.getMinute()).withSecond(0).withNano(0);
            return (candidate.toInstant().isAfter(now) ? candidate.minusHours(1) : candidate).toInstant();
        }
        LocalDate date = "weekly".equals(settings.backupFrequency())
                ? local.toLocalDate().with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                : local.toLocalDate();
        return ZonedDateTime.of(date, time, zone).toInstant();
    }

    private static Instant nextWindow(ProjectSettings settings, Instant candidate) {
        ZoneId zone = ZoneId.of(settings.timeZone());
        ZonedDateTime local = candidate.atZone(zone);
        if ("hourly".equals(settings.backupFrequency())) return local.plusHours(1).toInstant();
        LocalDate date = "weekly".equals(settings.backupFrequency())
                ? local.toLocalDate().plusWeeks(1) : local.toLocalDate().plusDays(1);
        return ZonedDateTime.of(date, parseBackupTime(settings.backupTime()), zone).toInstant();
    }

    private BackupModels.AppBackupStatus appStatus(Protection protection, ProjectSettings settings,
            BackupModels.BackupDestination destination, Consumer<InstalledApp> checkStorage) {
        var app = protection.app();
        var policy = protection.policy();
        var restorePoints = protection.points();
        var latest = restorePoints.stream().findFirst().orElse(null);
        long dataSize = fileOperations.directorySize(Path.of(app.runtimePath()));
        var contract = backupContractService.backupContract(app, protection.manifest());
        String backupUnavailableReason = backupUnavailableReason(app, () -> contract, () -> destination, () -> checkStorage.accept(app));
        boolean backupAvailable = backupUnavailableReason.isBlank();
        boolean protectedByBackups = protection.facts().hasVerifiedCopy();
        boolean unknown = AutarkOsStates.BackupState.UNKNOWN.equals(protection.facts().state());
        String status = unknown ? "unknown" : protectedByBackups ? "protected" : appBackupStatus(policy, latest, contract, backupAvailable);
        return new BackupModels.AppBackupStatus(
                app.appId(),
                app.appName(),
                status,
                protectedByBackups,
                protection.facts(),
                settings.backupFrequency(),
                policy.retention(),
                Math.toIntExact(Math.min(
                        Integer.MAX_VALUE,
                        restorePoints.size())),
                contract,
                app.runtimePath(),
                dataSize,
                latest,
                restorePoints,
                unknown ? "A previous backup was verified, but its coverage or availability cannot be confirmed."
                        : protectedByBackups ? "A verified copy is available. Later changes need another backup."
                        : statusMessage(policy, latest, contract, backupAvailable, backupUnavailableReason),
                backupAvailable,
                backupUnavailableReason,
                policy.enabled() ? nextRunLabel(settings) : "Not scheduled",
                Instant.now());
    }

    private String appBackupStatus(InstallModels.BackupPolicy policy, RestorePoint latest, BackupModels.BackupContract contract, boolean backupAvailable) {
        if (contract.reviewRequired()) return "needs_backup_review";
        if (!backupAvailable) {
            return "recovery_limited";
        }
        if (!policy.enabled()) {
            return "unprotected";
        }
        if (latest == null) {
            return "not_backed_up";
        }
        if (AutarkOsStates.RestorePointStatus.FAILED.equals(latest.status())) {
            return AutarkOsStates.RestorePointStatus.FAILED;
        }
        return "not_backed_up";
    }

    private String statusMessage(InstallModels.BackupPolicy policy, RestorePoint latest, BackupModels.BackupContract contract, boolean backupAvailable, String backupUnavailableReason) {
        if (!backupAvailable) {
            return backupUnavailableReason;
        }
        if (!policy.enabled()) {
            return "Excluded from the routine. You can still create a manual backup.";
        }
        if (contract.reviewRequired()) {
            return "Needs backup review: " + contract.summary();
        }
        if (latest == null) {
            return "No restore point yet.";
        }
        if (AutarkOsStates.RestorePointStatus.FAILED.equals(latest.status())) {
            return latest.message();
        }
        if (AutarkOsStates.RestorePointStatus.COMPLETED.equals(latest.status())
                && AutarkOsStates.RestorePointStatus.VERIFIED.equals(latest.verificationStatus())
                && !contract.reviewRequired()) {
            return "This restore point is not compatible with the current app backup contract. Create a new backup.";
        }
        if ("legacy_unverified".equals(latest.verificationStatus())) {
            return "This is a legacy restore point without an immutable integrity baseline. Create a new backup before relying on it.";
        }
        if (AutarkOsStates.RestorePointStatus.COMPLETED.equals(latest.status())) {
            return "A restore point exists, but it is not verified yet.";
        }
        return "No completed restore point yet.";
    }

    private String nextRunLabel(ProjectSettings settings) {
        if (!settings.automaticBackupsEnabled()) {
            return "Automatic backups are off";
        }
        return switch (settings.backupFrequency()) {
            case "hourly" -> "Hourly at minute " + parseBackupTime(settings.backupTime()).getMinute() + " · " + settings.timeZone();
            case "weekly" -> "Mondays at " + settings.backupTime() + " " + settings.timeZone();
            default -> "Daily at " + settings.backupTime() + " " + settings.timeZone();
        };
    }

    private String schedulerHealth(ProjectSettings settings, AutarkOsJob lastScheduledJob, BackupModels.BackupDestination destination) {
        if (!settings.automaticBackupsEnabled()) {
            return "off";
        }
        if (!destination.ready()) {
            return "warning";
        }
        if (lastScheduledJob != null && "failed".equals(lastScheduledJob.status())) {
            return "warning";
        }
        return "healthy";
    }

    private String schedulerMessage(ProjectSettings settings, AutarkOsJob lastScheduledJob, BackupModels.BackupDestination destination) {
        if (!settings.automaticBackupsEnabled()) {
            return "Automatic backups are turned off in Settings.";
        }
        if (!destination.ready()) {
            return destination.message();
        }
        if (lastScheduledJob != null && "failed".equals(lastScheduledJob.status())) {
            return "The latest scheduled backup failed or was interrupted. Review its saved progress in Activity. You can run a routine backup now; the next scheduled window is unchanged.";
        }
        return "Routine windows run once. Busy windows wait; failed or interrupted attempts remain in Activity and the next window runs normally. Manual backups do not change this schedule.";
    }

    private static LocalTime parseBackupTime(String value) {
        if (value == null || value.isBlank()) {
            return LocalTime.of(2, 0);
        }
        try {
            return LocalTime.parse(value);
        } catch (RuntimeException exception) {
            return LocalTime.of(2, 0);
        }
    }

    private String headline(String status, BackupModels.BackupDestination destination) {
        if (!destination.ready()) {
            return "Backup destination needs attention";
        }
        return switch (status) {
            case "protected" -> "Backups look ready";
            case "warning" -> "A backup needs attention";
            default -> "Some apps need a backup";
        };
    }

    private String summary(int totalApps, int protectedApps, int failedBackups, BackupModels.BackupDestination destination) {
        if (!destination.ready()) {
            return destination.message() + " Reconnect or update the destination before creating another backup.";
        }
        if (totalApps == 0) {
            return "Install apps to begin backup protection.";
        }
        if (failedBackups > 0) {
            return failedBackups + " recent backup failure" + (failedBackups == 1 ? "" : "s") + " recorded.";
        }
        return protectedApps + " of " + totalApps + " apps have a verified copy. Later changes need another backup.";
    }
}
