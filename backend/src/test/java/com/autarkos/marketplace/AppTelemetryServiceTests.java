package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import com.autarkos.apps.ApplicationState;
import com.autarkos.marketplace.compose.*;
import com.autarkos.marketplace.install.AppTelemetryService;
import com.autarkos.monitoring.MonitoringMetricsService;
import com.autarkos.system.*;

class AppTelemetryServiceTests {
    @Test void sameSampleFeedsAppCardsAndHistoryWithoutInventingStaleReadings() {
        var engine = mock(ComposeProjects.class);
        var monitoring = mock(MonitoringMetricsService.class);
        var system = mock(SystemMetricsService.class, RETURNS_DEEP_STUBS);
        var state = mock(ApplicationState.class);
        var views = List.of(mock(ComposeProjects.View.class));
        when(state.projects()).thenReturn(views);
        when(system.metrics().totalMemoryBytes()).thenReturn(4096L);
        when(engine.usage(views)).thenReturn(Map.of("project", new ProjectUsage(1.25, 2048)));
        var service = new AppTelemetryService(engine, monitoring, system);
        var result = service.sample(state);
        assertThat(result.telemetry().get("project").cpuPercent()).isEqualTo("1.25%");
        assertThat(result.telemetry().get("project").memoryPercent()).isEqualTo("50.0%");
        verify(monitoring).recordApps(result.telemetry());
        when(state.stale()).thenReturn(true);
        assertThat(service.sample(state).usage()).isEmpty();
        verify(engine, times(1)).usage(views);
        verifyNoMoreInteractions(monitoring);
    }
}
