package com.autarkos.marketplace.compose;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.backups.BackupDestinationService;
import com.autarkos.backups.BackupModels.BackupDestination;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.compose.BackupSchedule.*;
import com.autarkos.marketplace.install.InstallationException;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.testsupport.JpaTestRepositories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BackupScheduleTests {
    private static final Instant START = Instant.parse("2026-06-01T01:00:00Z");

    private Plan plan(Frequency frequency) {
        return new Plan(true, List.of("first", "second"), frequency, "02:15", 3, "UTC", Retention.count, 5, false);
    }

    @Test
    void nextWindowIsStrictlyInTheFutureAndKeepsLocalTimeAcrossDaylightSaving() {
        assertThat(plan(Frequency.hourly).next(START)).isEqualTo("2026-06-01T01:15:00Z");
        assertThat(plan(Frequency.daily).next(START)).isEqualTo("2026-06-01T02:15:00Z");
        var weekly = plan(Frequency.weekly);
        assertThat(weekly.next(START)).isEqualTo("2026-06-03T02:15:00Z");
        assertThat(weekly.next(weekly.next(START))).isEqualTo("2026-06-10T02:15:00Z");
        var daily = new Plan(true, List.of("app"), Frequency.daily, "02:15", 1, "America/New_York", Retention.all, 1, false);
        var gap = daily.next(Instant.parse("2026-03-08T05:00:00Z"));
        assertThat(gap).isEqualTo("2026-03-08T07:15:00Z");
        assertThat(daily.next(gap)).isEqualTo("2026-03-09T06:15:00Z");
        var unsafe = new Plan(true, List.of("app"), Frequency.daily, "02:15", 1, "UTC", Retention.count, 0, false);
        assertThatThrownBy(unsafe::validate).isInstanceOf(ComposePlan.Invalid.class);
    }

    @Test
    void persistedWindowContinuesAfterRestartWithoutDuplicatesOrCatchUpStorm(@TempDir Path root) throws Exception {
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(properties);
        var settings = JpaTestRepositories.projectSettingsRepository(layout);
        var repo = JpaTestRepositories.jobRepository(layout);
        var destination = mock(BackupDestinationService.class);
        var copies = mock(ProjectBackups.class);
        var state = mock(ApplicationStateService.class);
        var apps = List.of("first", "second", "unselected").stream().map(id -> {
            var app = mock(ComposeProjects.View.class);
            when(app.id()).thenReturn(id);
            when(app.name()).thenReturn(id);
            return app;
        }).toList();
        var snapshot = new ApplicationState(apps.stream().map(com.autarkos.testsupport.ProjectFixtures::managedProject).toList(), START);
        when(state.snapshot()).thenReturn(snapshot);
        when(destination.current()).thenReturn(new BackupDestination("external", "missing", "/mnt/save", "", "", "", false,
                false, 0, false, "Reconnect drive", "", START));
        doThrow(new InstallationException("Reconnect drive")).when(copies).scheduledBackup("first", Retention.count, 5);
        var jobs = new AutarkOsJobService(repo, Runnable::run, true);
        var scheduler = new BackupSchedule(settings, copies, destination,
                new ProjectBackupJobs(new RecoveryOperationCoordinator(), jobs, state), mock(CompleteBackups.class));
        assertThat(scheduler.view().nextRun()).isNull();
        var view = scheduler.configure(new Update(plan(Frequency.hourly), null), START);
        assertThat(view.warning()).isEqualTo("Reconnect drive");
        scheduler.dispatch(view.nextRun().minusSeconds(1));
        assertThat(jobs.list()).isEmpty();
        var before = settings.readAll();
        var late = START.plusSeconds(4 * 3600);
        scheduler.dispatch(late);
        assertThat(jobs.list().getFirst().error().message()).contains("Reconnect drive");
        // Simulate losing the cursor write after accepting the first job.
        settings.saveValues(before);
        var freshJobs = new AutarkOsJobService(repo, Runnable::run, true);
        var restart = new BackupSchedule(settings, copies, destination,
                new ProjectBackupJobs(new RecoveryOperationCoordinator(), freshJobs, state), mock(CompleteBackups.class));
        restart.dispatch(late);
        restart.dispatch(late);
        restart.dispatch(late);
        verify(copies).scheduledBackup("first", Retention.count, 5);
        verify(copies).scheduledBackup("second", Retention.count, 5);
        verifyNoMoreInteractions(copies);
        assertThat(freshJobs.list()).hasSize(2);
        assertThat(restart.view().nextRun()).isEqualTo("2026-06-01T05:15:00Z");
        restart.forget("first", late);
        assertThat(restart.view().plan().projectIds()).containsExactly("second");
        restart.forget("second", late);
        assertThat(restart.enabled()).isFalse();
        var off = new Plan(false, List.of(), Frequency.daily, "02:00", 1, "UTC", Retention.all, 1, false);
        assertThat(restart.configure(new Update(off, "internal"), late).nextRun()).isNull();
        verify(destination).selectDrive("internal");
        restart.dispatch(late.plusSeconds(3600));
        assertThat(freshJobs.list()).hasSize(2);
    }
}
