package com.autarkos.system;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import com.autarkos.apps.ApplicationAction;
import com.autarkos.apps.ApplicationRelationship;
import com.autarkos.apps.ApplicationState;
import com.autarkos.apps.ApplicationStateService;
import com.autarkos.apps.ApplicationView;
import com.autarkos.discover.DiscoverService;
import com.autarkos.discover.DiscoverSetupModels.DiscoverSetupAnswersRequest;
import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.StarterInstalls.Approval;
import com.autarkos.system.StarterInstalls.Choice;

class StarterInstallsTests {
    private final ProjectSettingsRepository settings = mock(ProjectSettingsRepository.class);
    private final DiscoverService discover = mock(DiscoverService.class);
    private final ApplicationStateService inventory = mock(ApplicationStateService.class);
    private final AutarkOsJobService jobs = mock(AutarkOsJobService.class);
    private final Map<String, String> values = new HashMap<>();
    private final Choice first = choice("freshrss");
    private final Choice second = choice("homepage");
    @TempDir Path root;

    StarterInstallsTests() {
        values.put("onboardingStatus", "complete");
        values.put("onboardingRecommendedApps", "freshrss,homepage");
        when(settings.readAll()).thenReturn(values);
        doAnswer(call -> {
            values.putAll(call.getArgument(0));
            return null;
        }).when(settings).saveValues(anyMap());
    }

    private StarterInstalls queue() {
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        return new StarterInstalls(settings, discover, inventory, jobs, new RuntimeLayout(properties));
    }

    private Choice choice(String id) {
        return new Choice(id, "a".repeat(64) + "." + UUID.randomUUID());
    }

    private ApplicationView available(Choice choice) {
        var app = mock(ApplicationView.class);
        when(app.id()).thenReturn(choice.appId());
        when(app.relationship()).thenReturn(ApplicationRelationship.AVAILABLE);
        when(app.primaryAction()).thenReturn(new ApplicationAction("review_setup", "Review", "route", null, null, false, ""));
        return app;
    }

    private AutarkOsJob install(Choice choice) {
        var job = mock(AutarkOsJob.class);
        when(job.jobId()).thenReturn(choice.appId());
        when(job.subjectId()).thenReturn(choice.appId());
        when(job.status()).thenReturn("running");
        when(discover.install(eq(choice.appId()), any())).thenReturn(job);
        when(jobs.findById(choice.appId())).thenReturn(Optional.of(job));
        return job;
    }

    @Test void reviewUsesSavedPreferencesAndPreparesOnlySharedParent() {
        var queue = queue();
        queue.preview("freshrss");
        queue.preview("syncthing");
        assertTrue(Files.isDirectory(root.resolve("apps")));
        assertFalse(Files.exists(root.resolve("apps/freshrss")));
        verify(discover).installPreview("freshrss", new DiscoverSetupAnswersRequest(Map.of("accessMode","lan_only","backupPolicy","disabled")));
        verify(discover).installPreview("syncthing", new DiscoverSetupAnswersRequest(Map.of("accessMode","local_only","backupPolicy","disabled")));
        assertThrows(ResponseStatusException.class, () -> queue.preview("nextcloud"));
        verifyNoMoreInteractions(discover);
    }

    @Test void onlyReviewedSelectedAppsAfterSetup() {
        var queue = queue();
        assertEquals("saved", queue.status().phase());
        for (var invalid : List.of(first, choice("nextcloud"), choice("syncthing"), new Choice("homepage", ""))) {
            assertThrows(ResponseStatusException.class, () -> queue.approve(new Approval("initial", List.of(first, invalid))));
        }
        values.put("onboardingStatus", "in_progress");
        assertThrows(ResponseStatusException.class, () -> queue.approve(new Approval("initial", List.of(first))));
        verifyNoInteractions(discover);
    }

    @Test void restartWaitsForSuccessfulJobAndOwnershipThenPausesOnFailure() {
        var app = available(first);
        when(app.appInstanceId()).thenReturn("one");
        var other = available(second);
        when(inventory.refreshNowExclusively()).thenReturn(new ApplicationState(List.of(app, other), Instant.now()));
        var job = install(first);
        var next = install(second);
        var approval = new Approval("initial", List.of(first, second));
        assertEquals("running", queue().approve(approval).phase());
        var resumed = queue();
        resumed.recover();
        resumed.advance();
        verify(discover, never()).install(eq("homepage"), any());
        assertThrows(ResponseStatusException.class, () -> resumed.approve(approval));
        when(job.status()).thenReturn("succeeded");
        when(app.managed()).thenReturn(true);
        resumed.advance();
        assertEquals(List.of("homepage"), resumed.status().pending());
        assertEquals("one", resumed.status().installed().getFirst().instanceId());
        when(next.status()).thenReturn("failed");
        resumed.advance();
        assertEquals("paused", resumed.status().phase());
        resumed.advance();
        verify(discover, times(1)).install(eq("homepage"), any());
        assertEquals("empty", resumed.approve(new Approval(resumed.status().revision(), List.of())).phase());
    }

    @Test void changedPlanPausesAndNeverAdvancesWithoutConsent() {
        var queue = queue();
        var app = available(first);
        when(inventory.refreshNowExclusively()).thenReturn(new ApplicationState(List.of(app), Instant.now()));
        when(discover.install(eq(first.appId()), any())).thenThrow(new IllegalArgumentException("Plan changed"));
        var paused = queue.approve(new Approval("initial", List.of(first, second)));
        assertEquals("paused", paused.phase());
        assertEquals(List.of("freshrss", "homepage"), paused.pending());
        queue.advance();
        verify(discover, times(1)).install(eq("freshrss"), any());
        verify(discover, never()).install(eq("homepage"), any());
    }

    @Test void unavailableAppNeverAdoptedAndSkipRequiresNewApproval() {
        var queue = queue();
        var app = available(second);
        when(inventory.refreshNowExclusively()).thenReturn(new ApplicationState(List.of(app), Instant.now()));
        var paused = queue.approve(new Approval("initial", List.of(first, second)));
        assertEquals("paused", paused.phase());
        verifyNoInteractions(discover);
        var job = install(second);
        queue.approve(new Approval(paused.revision(), List.of(second)));
        when(app.managed()).thenReturn(true);
        when(job.status()).thenReturn("succeeded");
        queue.advance();
        assertEquals("complete", queue.status().phase());
    }
}
