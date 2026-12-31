package com.autarkos.apps;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import com.autarkos.api.AppOperationView;
import com.autarkos.host.ObservedService;
import com.autarkos.marketplace.install.InstalledAppRepository;
import com.autarkos.testsupport.ProjectFixtures;
import com.autarkos.testsupport.DockerInventoryTestData;

class ApplicationInventoryServiceTests {
    private final ApplicationInventoryService service = new ApplicationInventoryService(mock(InstalledAppRepository.class), null);

    private ObservedService discovered(String id, String origin) {
        return new ObservedService(id, "docker", "host", id, "", "", id, origin, "foreign_autark_os",
                "running", "another-instance", Instant.now(), Instant.now(), "{}");
    }

    @Test
    void onlyRegisteredRuntimesCanBeManaged() {
        var project = ProjectFixtures.project("project-1", "Custom", "Running", "127.0.0.1", 8080,
                List.of(), null, List.of("example"), Set.of(), true, "https://node.example:8080", null, List.of(), true, List.of());
        var runtime = ProjectFixtures.managedProject(project).runtime();
        var apps = service.apps(DockerInventoryTestData.empty(), List.of(discovered("foreign", "label"),
                discovered("inferred", "inferred"), discovered("foreign", "label")), List.of(runtime), Map.of());
        assertThat(apps).hasSize(2);
        assertThat(apps.getFirst().project()).isSameAs(project);
        assertThat(apps.getFirst().availableActions()).filteredOn(a -> "open".equals(a.id()))
                .extracting(ApplicationAction::href).containsExactly(project.privateUrl());
        assertThat(apps.getLast().relationship()).isEqualTo(ApplicationRelationship.BLOCKED);
        assertThat(apps.getLast().runtime()).isNull();
        assertThat(apps.getLast().project()).isNull();
        var operation = AppOperationView.running("installing", "Installing", "job", "wait", "wait");
        var busy = service.apps(DockerInventoryTestData.empty(), List.of(), List.of(runtime), Map.of(project.id(), operation));
        assertThat(busy.getFirst().availableActions()).isEmpty();
    }
}
