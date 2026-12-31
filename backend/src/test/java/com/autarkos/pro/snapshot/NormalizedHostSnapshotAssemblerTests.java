package com.autarkos.pro.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.autarkos.apps.ApplicationState;
import com.autarkos.testsupport.ProjectFixtures;
import com.autarkos.marketplace.compose.ProjectBackups;
import com.autarkos.pro.model.NormalizedHostSnapshot;
import com.autarkos.system.ProjectSettings;
import com.autarkos.system.ProjectVersionInfo;
import com.fasterxml.jackson.databind.ObjectMapper;

class NormalizedHostSnapshotAssemblerTests {

    private static final Instant NOW =
            Instant.parse("2026-07-20T12:00:00Z");

    @Test
    void producesDeterministicBoundedSnapshotWithoutPrivateHistory() {
        NormalizedHostSnapshotSource source = source();
        NormalizedHostSnapshotAssembler assembler = assembler(source);

        NormalizedHostSnapshot first = assembler.assemble();
        NormalizedHostSnapshot second = assembler.assemble();

        assertThat(first).isEqualTo(second);
        assertThat(first.snapshotId())
                .matches("^[0-9a-f-]{36}$");
        assertThat(first.storage().apps()).isEmpty();
        assertThat(first.recentMutations()).isEmpty();
    }

    @Test
    void countsOnlyTheProjectsOwnCopiesWithoutSharingNamesOrFileLocations() throws Exception {
        var source = source();
        var project = ProjectFixtures.project("project-sample", "Private title", "Running", "127.0.0.1", 18080,
                List.of(), null, List.of(), java.util.Set.of("data"), false, null, null, List.of(), false, List.of());
        when(source.applications()).thenReturn(new ApplicationState(List.of(ProjectFixtures.managedProject(project)), NOW));
        when(source.backups()).thenReturn(List.of(
                new ProjectBackups.Copy("private-one", project.id(), project.name(), NOW.minusSeconds(5), 10, false, null),
                new ProjectBackups.Copy("private-two", project.id(), project.name(), NOW, 12, false, null),
                new ProjectBackups.Copy("private-three", "project-old", project.name(), NOW, 12, false, null)));

        var snapshot = assembler(source).assemble();
        assertThat(snapshot.apps()).singleElement().satisfies(app -> {
            assertThat(app.lifecycleState()).isEqualTo("running");
            assertThat(app.readiness()).isEqualTo("available");
        });
        assertThat(snapshot.access()).singleElement().satisfies(access -> {
            assertThat(access.intent()).isEqualTo("server-only");
            assertThat(access.mappingState()).isEqualTo("not-applicable");
        });
        assertThat(snapshot.backups().apps()).singleElement().satisfies(app -> {
            assertThat(app.retainedRestorePointCount()).isEqualTo(2);
            assertThat(app.lastRestorePointAt()).isEqualTo(NOW);
            assertThat(app.scheduleState()).isEqualTo("disabled");
        });
        assertThat(mapper().writeValueAsString(snapshot)).doesNotContain("private-one", project.id(), project.name());
    }

    @Test
    void exportsOnlyAllowlistedRawConfigurationValues() throws Exception {
        NormalizedHostSnapshotSource source = source();
        when(source.version()).thenReturn(new ProjectVersionInfo(
                "1.2.3",
                "secret-build-sha",
                "secret-build-date",
                "/secret/install/path",
                "/secret/runtime/path",
                "secret-installation-id",
                "secret-slug",
                "secret-runtime-root",
                "secret-backend-jar",
                NOW));
        when(source.agentVersion()).thenReturn("2.3.4");
        when(source.settings()).thenReturn(ProjectSettings.defaults(
                "secret-device-name"));

        NormalizedHostSnapshot snapshot = assembler(source).assemble();
        String serialized = mapper().writeValueAsString(snapshot);

        assertThat(snapshot.configuration())
                .extracting(
                        NormalizedHostSnapshot.ConfigurationSnapshot
                                ::fieldId)
                .contains(
                        "core.version",
                        "agent.version",
                        "defaults.access")
                .doesNotContain("device.name");
        assertThat(serialized)
                .contains("\"applicationExceptions\":", "\"conflictCategories\":")
                .doesNotContain("\"foundServices\":",
                        "secret-build-sha",
                        "/secret/",
                        "secret-installation-id",
                        "secret-device-name");
    }

    @Test
    void acceptsOnlyRecentStructuredApiMutations() {
        NormalizedHostSnapshot snapshot = assembler(source()).assemble(
                List.of(
                        new ProSnapshotMutation(
                                "PATCH",
                                "/api/system/settings",
                                "event_settings_01",
                                NOW.minusSeconds(10)),
                        new ProSnapshotMutation(
                                "GET",
                                "/api/system/settings",
                                "event_read_01",
                                NOW.minusSeconds(5)),
                        new ProSnapshotMutation(
                                "POST",
                                "/not-api",
                                "event_invalid_01",
                                NOW.minusSeconds(5)),
                        new ProSnapshotMutation(
                                "DELETE",
                                "/api/apps/example",
                                "event_old_01",
                                NOW.minusSeconds(31L * 24 * 60 * 60))));

        assertThat(snapshot.recentMutations())
                .containsExactly(new NormalizedHostSnapshot.MutationSnapshot(
                        "PATCH",
                        "/api/system/settings",
                        NOW.minusSeconds(10),
                        "event_settings_01"));
        assertThat(snapshot.partial()).isTrue();
    }

    @Test
    void capsMutationContextAtContractLimit() {
        List<ProSnapshotMutation> mutations =
                java.util.stream.IntStream.range(0, 64)
                        .mapToObj(index -> new ProSnapshotMutation(
                                "POST",
                                "/api/apps/example/restart",
                                "event_" + index,
                                NOW.minusSeconds(index)))
                        .toList();

        NormalizedHostSnapshot snapshot =
                assembler(source()).assemble(mutations);

        assertThat(snapshot.recentMutations())
                .hasSize(NormalizedHostSnapshotAssembler.MAX_MUTATIONS);
        assertThat(snapshot.partial()).isTrue();
    }

    private static NormalizedHostSnapshotAssembler assembler(
            NormalizedHostSnapshotSource source) {
        return new NormalizedHostSnapshotAssembler(
                source,
                () -> NOW,
                mapper());
    }

    private static NormalizedHostSnapshotSource source() {
        return mock(NormalizedHostSnapshotSource.class);
    }

    private static ObjectMapper mapper() {
        return new ObjectMapper().findAndRegisterModules();
    }
}
