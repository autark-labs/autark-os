package com.autarkos.marketplace.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.activity.ActivityLogService;
import com.autarkos.api.AppOperationView;
import com.autarkos.api.AutarkOsStates;
import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationView;
import com.autarkos.automation.AutomationService;
import com.autarkos.backups.RecoveryOperationCoordinator;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.compose.ComposeProjects;
import com.autarkos.marketplace.install.models.AccessModels.AppAccessRoute;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.testsupport.JpaTestRepositories;

class AppGuardianServiceTests {

    static final String ID = "project-0123456789abcdef0123456789abcdef";
    static final String PRIVATE = "https://server.example.ts.net:18080";
    final ApplicationStateService state = mock(ApplicationStateService.class);
    final ApplicationView app = mock(ApplicationView.class);
    final ComposeProjects.View project = mock(ComposeProjects.View.class);
    final AppRuntimeView runtime = mock(AppRuntimeView.class);
    final ComposeProjects projects = mock(ComposeProjects.class);
    final AutomationService automation = mock(AutomationService.class);
    final RecoveryOperationCoordinator coordinator = new RecoveryOperationCoordinator();
    InstalledAppRepository repository;
    com.autarkos.testsupport.InstalledAppFixtures fixtures;
    AutarkOsJobService jobs;
    AppGuardianService guardian;

    @BeforeEach
    void setup(@TempDir Path root) {
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(properties);
        repository = JpaTestRepositories.installedAppRepository(layout);
        fixtures = JpaTestRepositories.appFixtures(layout);
        fixtures.insert(new InstalledApp(ID, "Vaultwarden", "Installed", root.resolve(ID).toString(), ID, Instant.now()));
        jobs = new AutarkOsJobService(JpaTestRepositories.jobRepository(layout), Runnable::run, true);
        guardian = new AppGuardianService(repository, projects, true, mock(ActivityLogService.class),
                automation, state, jobs, coordinator);
        when(app.id()).thenReturn(ID);
        when(app.name()).thenReturn("Vaultwarden");
        when(app.runtime()).thenReturn(runtime);
        when(app.project()).thenReturn(project);
        when(app.operation()).thenReturn(AppOperationView.idle());
        when(app.managed()).thenReturn(true);
        when(project.privateAccess()).thenReturn(true);
        when(project.status()).thenReturn("Running");
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(app), Instant.now()));
        when(automation.recipeEnabled(AutomationService.RESTART_UNHEALTHY_APP)).thenReturn(true);
        saveSettings(true);
        health("Ready", "verified");
    }

    @Test
    void missingApprovedRouteGetsOnlyLinkRepairWithoutOptingInToContainerRestarts() throws Exception {
        saveSettings(false);
        when(automation.recipeEnabled(AutomationService.RESTART_UNHEALTHY_APP)).thenReturn(false);
        for (String status : List.of("waiting", "unknown", "verified", "mismatched")) {
            health("Ready", status);
            guardian.inspectAndRepair();
        }
        verifyNoInteractions(projects);
        health("Ready", "missing");
        guardian.inspectAndRepair();
        verify(projects).repair(ID, true);
        verify(projects, never()).repair(ID, false);
        assertThat(jobs.list()).singleElement().satisfies(job -> {
            assertThat(job.type()).isEqualTo(AutarkOsStates.JobType.REPAIR_APP);
            assertThat(job.status()).isEqualTo("succeeded");
        });
    }

    @Test
    void failedLinkBacksOffAcrossChecksWithoutOverwritingUserPreferencesOrLoggingSecrets() throws Exception {
        health("Ready", "missing");
        doThrow(new IOException("private environment data")).when(projects).repair(ID, true);
        guardian.inspectAndRepair();
        guardian.inspectAndRepair(); // Even if the in-memory snapshot has not yet refreshed.
        verify(projects).repair(ID, true);
        var settings = repository.settingsFor(ID).orElseThrow();
        assertThat(settings.privateAccessUrl()).isEqualTo(PRIVATE);
        assertThat(settings.tailscaleEnabled()).isTrue();
        assertThat(settings.lastRepairAttemptAt()).isNotNull();
        assertThat(settings.lastRepairStatus()).isEqualTo("private_link_deferred");
        assertThat(jobs.list().toString()).doesNotContain("private environment data");
        assertThat(repository.eventsFor(ID, 5).toString()).doesNotContain("private environment data");
    }

    @Test
    void cachedUnhealthyStateSchedulesRepairOnceAndRecordsIt() throws Exception {
        when(project.status()).thenReturn("Check services");
        health("Needs attention", "verified");
        guardian.inspectAndRepair();
        verify(projects).repair(ID, false);
        assertThat(repository.settingsFor(ID).orElseThrow().lastRepairStatus()).isEqualTo("guardian_repair_completed");
        assertThat(repository.eventsFor(ID, 5)).extracting(AppEvent::type)
                .contains("guardian_repair_started", "guardian_repair_completed");
        when(runtime.settings()).thenReturn(repository.settingsFor(ID).orElseThrow());
        guardian.inspectAndRepair();
        assertThat(jobs.list()).hasSize(1);
    }

    @Test
    void driftOrStartupGraceCannotTriggerAContainerRestart() {
        when(project.status()).thenReturn("Check services");
        when(runtime.healthSnapshot()).thenReturn(new AppHealthSnapshot(ID, "Needs attention", "Drift", "",
                "Ready", "not_checked", "not_enabled", false, Instant.now()));
        guardian.inspectAndRepair();
        when(runtime.healthSnapshot()).thenReturn(new AppHealthSnapshot(ID, "Needs attention", "Starting", "",
                "Unhealthy", "not_checked", "not_enabled", true, Instant.now()));
        guardian.inspectAndRepair();
        verifyNoInteractions(projects);
        assertThat(jobs.list()).isEmpty();
    }

    @Test
    void automationAndPerAppConsentAreBothRequiredForRestarts() {
        when(project.status()).thenReturn("Check services");
        health("Needs attention", "verified");
        saveSettings(false);
        guardian.inspectAndRepair();
        saveSettings(true);
        when(automation.recipeEnabled(AutomationService.RESTART_UNHEALTHY_APP)).thenReturn(false);
        guardian.inspectAndRepair();
        verifyNoInteractions(projects);
        assertThat(jobs.list()).isEmpty();
    }

    @Test
    void staleForeignBusyStoppedAndDeliberatelyUnpublishedAppsStayUntouched() {
        health("Needs attention", "missing");
        for (String status : List.of("Stopped", "Not started", "Starting")) {
            when(project.status()).thenReturn(status);
            guardian.inspectAndRepair();
        }
        when(project.status()).thenReturn("Running");
        when(runtime.healthSnapshot()).thenReturn(new AppHealthSnapshot(ID, "Needs attention", "", "",
                "Ready", "unreachable", "missing", false, Instant.now()));
        guardian.inspectAndRepair();
        health("Needs attention", "missing");
        when(project.privateAccess()).thenReturn(false);
        guardian.inspectAndRepair();
        when(project.privateAccess()).thenReturn(true);
        when(app.managed()).thenReturn(false);
        guardian.inspectAndRepair();
        when(app.managed()).thenReturn(true);
        when(app.operation()).thenReturn(AppOperationView.running("stopping", "", "job", "", ""));
        guardian.inspectAndRepair();
        when(app.operation()).thenReturn(AppOperationView.idle());
        when(state.snapshot()).thenReturn(new ApplicationState(List.of(app), Instant.now(), "stale",
                null, null, true, "stale", null));
        guardian.inspectAndRepair();
        verifyNoInteractions(projects);
        assertThat(jobs.list()).isEmpty();
    }

    @Test
    void backupIncludingCompleteBackupOwnsTheJobSlot() {
        health("Ready", "missing");
        jobs.start(AutarkOsStates.JobType.BACKUP, AutarkOsJobService.ALL_PROJECTS, List.of(), () -> {
            guardian.inspectAndRepair();
            return AutarkOsJobOutcome.succeeded("Complete");
        });
        coordinator.runExclusive(RecoveryOperationCoordinator.Operation.APP_BACKUP, () -> {
            guardian.inspectAndRepair();
            return null;
        });
        verifyNoInteractions(projects);
        assertThat(jobs.list()).hasSize(1);
        assertThat(repository.settingsFor(ID).orElseThrow().lastRepairAttemptAt()).isNull();
    }

    private void saveSettings(boolean autoRepair) {
        var settings = new InstallModels.InstallSettings("http://127.0.0.1:18080", PRIVATE, true, "private", "required", 18080, "http",
                null, null, null, null, autoRepair);
        fixtures.settings(ID, settings);
        when(runtime.settings()).thenReturn(settings);
    }

    private void health(String status, String linkStatus) {
        when(runtime.healthSnapshot()).thenReturn(new AppHealthSnapshot(ID, status, "Cached health", "",
                "Needs attention".equals(status) ? "Unhealthy" : status, "reachable", linkStatus, false, Instant.now()));
        String verified = "verified".equals(linkStatus) ? PRIVATE : null;
        when(runtime.accessRoute()).thenReturn(new AppAccessRoute(verified, null, verified,
                "http://127.0.0.1:18080", "http", 18080, 18080, linkStatus));
    }
}
