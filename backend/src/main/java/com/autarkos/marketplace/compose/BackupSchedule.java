package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.BackupDestinationService.DriveChoice;
import com.autarkos.backups.RecoveryOperationCoordinator.Operation;
import com.autarkos.jobs.JobConflictException;
import com.autarkos.system.ProjectSettingsRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import static com.autarkos.marketplace.compose.ComposePlan.require;

@Service
public class BackupSchedule {
    private static final String KEY = "appBackupSchedule";
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private final ProjectSettingsRepository settings;
    private final ProjectBackups backups;
    private final BackupDestinationService destination;
    private final ProjectBackupJobs jobs;
    private final CompleteBackups complete;

    BackupSchedule(ProjectSettingsRepository settings, ProjectBackups backups,
                   BackupDestinationService destination, ProjectBackupJobs jobs, CompleteBackups complete) {
        this.settings = settings;
        this.backups = backups;
        this.destination = destination;
        this.jobs = jobs;
        this.complete = complete;
    }

    enum Frequency { hourly, daily, weekly }
    enum Retention { all, count, days }

    record Plan(boolean enabled, List<String> projectIds, Frequency frequency, String time, int weekday,
                String zone, Retention retention, int limit, boolean complete) {
        Instant next(Instant now) {
            if (!enabled) return null;
            var clock = now.atZone(ZoneId.of(zone));
            var at = LocalTime.parse(time);
            if (frequency == Frequency.hourly) {
                var slot = clock.withMinute(at.getMinute()).withSecond(0).withNano(0);
                return (slot.isAfter(clock) ? slot : slot.plusHours(1)).toInstant();
            }
            var day = clock.toLocalDate();
            boolean weekly = frequency == Frequency.weekly;
            if (weekly) day = day.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(weekday)));
            var slot = day.atTime(at).atZone(clock.getZone());
            if (!slot.isAfter(clock)) slot = day.plusDays(weekly ? 7 : 1).atTime(at).atZone(clock.getZone());
            return slot.toInstant();
        }

        void validate() {
            require(projectIds != null && projectIds.stream().noneMatch(Objects::isNull) && new HashSet<>(projectIds).size() == projectIds.size()
                    && (complete ? projectIds.isEmpty() : !enabled || !projectIds.isEmpty()), "Choose at least one app to back up.");
            require(frequency != null && weekday >= 1 && weekday <= 7 && time != null
                    && time.matches("([01][0-9]|2[0-3]):[0-5][0-9]") && zone != null && ZoneId.getAvailableZoneIds().contains(zone),
                    "Choose a valid schedule time and time zone.");
            require(retention != null && (retention == Retention.all || limit >= 1 && limit <= 9999),
                    "Keep between 1 and 9,999 copies or days.");
        }
    }

    record Update(Plan plan, String changeDriveTo) {}
    record View(Plan plan, Instant nextRun, String drive, String location, String warning, List<DriveChoice> drives) {}
    private record Saved(Plan plan, Instant nextRun, int cursor) {}

    private Saved read() throws IOException {
        String value = settings.readAll().get(KEY);
        return value == null ? new Saved(null, null, 0) : JSON.readValue(value, Saved.class);
    }

    private void save(Saved saved) throws IOException {
        settings.saveValues(Map.of(KEY, JSON.writeValueAsString(saved)));
    }

    synchronized void restore(Plan plan, Instant now) throws IOException {
        save(new Saved(plan, plan == null ? null : plan.next(now), 0));
    }

    Plan current() throws IOException {
        return read().plan();
    }

    public boolean enabled() {
        try {
            return read().nextRun() != null;
        } catch (IOException failed) {
            throw new java.io.UncheckedIOException(failed);
        }
    }

    synchronized void forget(String id, Instant now) throws IOException {
        var saved = read();
        var plan = saved.plan();
        if (plan == null || !plan.projectIds().contains(id)) return;
        var ids = new ArrayList<>(plan.projectIds());
        int cursor = saved.cursor();
        if (ids.indexOf(id) < cursor) cursor--;
        ids.remove(id);
        var remaining = new Plan(plan.enabled() && !ids.isEmpty(), ids, plan.frequency(), plan.time(),
                plan.weekday(), plan.zone(), plan.retention(), plan.limit(), false);
        save(cursor == ids.size() ? new Saved(remaining, remaining.next(now), 0)
                : new Saved(remaining, saved.nextRun(), cursor));
    }

    View view() throws IOException {
        var saved = read();
        var drive = destination.current();
        boolean local = "internal".equals(drive.kind());
        return new View(saved.plan(), saved.nextRun(), local ? "internal" : drive.configuredPath(),
                local ? "This server" : drive.mountPoint().isBlank() || "/".equals(drive.mountPoint()) ? "Backup drive" : drive.mountPoint(),
                drive.ready() ? null : drive.message(), destination.mountedDrives());
    }

    synchronized View configure(Update update, Instant now) throws IOException {
        var plan = update.plan();
        require(plan != null, "Choose a backup schedule.");
        plan.validate();
        if (plan.enabled()) {
            var snapshot = jobs.state().snapshot();
            var installed = snapshot.projects().stream().map(ComposeProjects.View::id).toList();
            require(!snapshot.stale() && installed.containsAll(plan.projectIds()), "Refresh Backups and select installed apps.");
        }
        if (update.changeDriveTo() != null) {
            jobs.recovery().runExclusive(Operation.BACKUP_RETENTION, () -> {
                destination.selectDrive(update.changeDriveTo());
                return null;
            });
        }
        save(new Saved(plan, plan.next(now), 0));
        return view();
    }

    @Scheduled(initialDelay = 15000, fixedDelay = 10000)
    void poll() throws IOException {
        dispatch(Instant.now());
    }

    // Persist the cursor only after durable job acceptance. A replay of that slot returns the same job.
    synchronized void dispatch(Instant now) throws IOException {
        var saved = read();
        if (saved.nextRun() == null || now.isBefore(saved.nextRun()) || jobs.recovery().activeOperation().isPresent()) return;
        var plan = saved.plan();
        if (plan.complete()) {
            try {
                complete.submit(plan, saved.nextRun());
            } catch (JobConflictException busy) {
                return;
            }
            save(new Saved(plan, plan.next(now), 0));
            return;
        }
        var id = plan.projectIds().get(saved.cursor());
        if (jobs.jobs().activeJobs().stream().anyMatch(j -> j.type().equals("backup") || id.equals(j.subjectId()))) return;
        var name = jobs.state().snapshot().projects().stream().filter(p -> p.id().equals(id))
                .map(ComposeProjects.View::name).findFirst().orElse("removed app");
        try {
            jobs.submit(id, "scheduled-backup", "Scheduled backup · " + name, Operation.APP_BACKUP, () -> {
                backups.scheduledBackup(id, plan.retention(), plan.limit());
                return name + " backed up and verified.";
            }, "scheduled-backup:" + id + ":" + saved.nextRun());
        } catch (JobConflictException busy) {
            return;
        }
        int next = saved.cursor() + 1;
        save(next < plan.projectIds().size() ? new Saved(plan, saved.nextRun(), next) : new Saved(plan, plan.next(now), 0));
    }
}
