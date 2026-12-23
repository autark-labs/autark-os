package com.autarkos.network.tailscale;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.autarkos.system.SystemCommandRunner;
import com.autarkos.system.SystemCommandRunner.CommandExecutionResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TailscaleSetupServiceTests {
    private final SystemCommandRunner commands = mock(SystemCommandRunner.class);
    private final TailscaleService tailscale = mock(TailscaleService.class);
    private final TailscaleSetupService setup = new TailscaleSetupService(null, tailscale, commands);
    private final TailscaleStatus signedOut = TailscaleStatus.notConnected("Sign in");
    private final TailscaleStatus connected = new TailscaleStatus(true, true, "connected", "", "", "", List.of(), "", "");

    @Test
    void signedInServerIsNeverReconfigured() {
        when(tailscale.status()).thenReturn(connected);
        assertThat(setup.prepare().status()).isEqualTo("succeeded");
        verifyNoInteractions(commands);
    }

    @Test
    void installFailureDoesNotStartSignInOrExposeCommandOutput() {
        when(tailscale.status()).thenReturn(TailscaleStatus.notInstalled());
        when(commands.run(anyList(), any(), anyString(), anyString())).thenReturn(new CommandExecutionResult(1, "sensitive output"));
        var result = setup.prepare();
        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.toString()).doesNotContain("sensitive output");
        verify(commands, never()).run(any(String[].class));
    }

    @Test
    void newInstallRequiresLiveSignInLinkAndDoesNotSaveIt() {
        when(tailscale.status()).thenReturn(TailscaleStatus.notInstalled(), signedOut);
        when(commands.run(anyList(), any(), anyString(), anyString())).thenReturn(new CommandExecutionResult(0, ""));
        when(commands.run("systemctl", "enable", "--now", "tailscaled.service")).thenReturn(new CommandExecutionResult(0, ""));
        when(commands.run("tailscale", "up", "--timeout=8s")).thenReturn(new CommandExecutionResult(1, "private output"));
        when(tailscale.connectGuide()).thenReturn(TailscaleConnectGuide.defaults(),
                new TailscaleConnectGuide("", "", List.of(), "https://login.tailscale.com/a/secret"));
        var result = setup.prepare();
        assertThat(result.status()).isEqualTo("succeeded");
        assertThat(result.toString()).doesNotContain("secret", "private output");
        verify(commands).run("tailscale", "up", "--timeout=8s");
    }

    @Test
    void successfulCommandWithoutConnectionOrLinkCannotReportSuccess() {
        when(tailscale.status()).thenReturn(signedOut);
        when(tailscale.connectGuide()).thenReturn(TailscaleConnectGuide.defaults());
        when(commands.run(any(String[].class))).thenReturn(new CommandExecutionResult(0, ""));
        assertThat(setup.prepare().status()).isEqualTo("failed");
        verify(commands, never()).run(anyList(), any(), anyString(), anyString());
    }

    @Test
    void approvalAndStoppedDaemonAreDistinctFromMissingSoftware() {
        var pending = new TailscaleService(command -> new TailscaleService.CommandResult(1,
                List.of("{\"BackendState\":\"NeedsMachineAuth\"}"), false));
        assertThat(pending.status().state()).isEqualTo("needs_approval");
        var stopped = new TailscaleService(command -> new TailscaleService.CommandResult(1,
                List.of("failed to connect to local tailscaled"), false));
        assertThat(stopped.status().installed()).isTrue();
        assertThat(stopped.connectGuide().enrollmentUrl()).isNull();
        assertThat(stopped.devices()).isEmpty();
    }
}
