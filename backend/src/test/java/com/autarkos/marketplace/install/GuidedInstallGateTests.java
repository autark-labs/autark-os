package com.autarkos.marketplace.install;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.system.BetaScope;

class GuidedInstallGateTests {
    @Test void closedReleaseRejectsEveryAdapterBeforeResolution() {
        var installer = mock(MarketplaceInstallService.class, CALLS_REAL_METHODS);
        var adapter = mock(GuidedInstallV1.class);
        var manifest = mock(ApplicationManifest.class);
        when(adapter.manifest()).thenReturn(manifest);
        for (String app : new String[]{BetaScope.CURRENT.apps().getFirst().id(), "unlisted"}) {
            when(manifest.id()).thenReturn(app);
            for (int version : new int[]{0, 1, 2}) {
                assertThatThrownBy(() -> installer.installGuided(version, adapter, ignored -> {}))
                        .isInstanceOf(BetaScope.UnavailableException.class);
            }
        }
        verify(adapter, times(6)).manifest();
        verifyNoMoreInteractions(adapter);
    }
}
