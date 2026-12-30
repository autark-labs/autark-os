package com.autarkos.marketplace.compose;

import java.time.Duration;
import java.util.List;

import com.autarkos.system.SystemCommandRunner;
import com.autarkos.system.SystemCommandRunner.CommandExecutionResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ImagePlatformTests {
    private final SystemCommandRunner commands = mock(SystemCommandRunner.class);

    @Test
    void localImageIsAuthoritativeWhenPullingOnlyMissingImages() {
        when(commands.run(anyList(), any(Duration.class), anyString(), anyString()))
                .thenReturn(new CommandExecutionResult(0, "linux/" + ImagePlatform.hostArchitecture()));
        assertThat(ImagePlatform.check(commands, "tool:1").status()).isEqualTo("match");
        verify(commands).run(eq(List.of("docker", "image", "inspect", "--format", "{{.Os}}/{{.Architecture}}", "tool:1")),
                any(Duration.class), anyString(), anyString());
        verifyNoMoreInteractions(commands);
    }

    @Test
    void missingLocalImageUsesOnlyManifestMetadataAndTreatsInconclusiveEvidenceAsUnknown() {
        var missing = new CommandExecutionResult(1, "missing");
        var index = new CommandExecutionResult(0, """
                {"manifests":[{"platform":{"os":"unknown","architecture":"unknown"}},
                {"platform":{"os":"linux","architecture":"amd64"}},{"platform":{"os":"linux","architecture":"arm64"}}]}
                """);
        var mismatch = new CommandExecutionResult(0, """
                {"manifests":[{"platform":{"os":"windows","architecture":"amd64"}}]}
                """);
        when(commands.run(anyList(), any(Duration.class), anyString(), anyString())).thenReturn(
                missing, index, missing, mismatch, missing, new CommandExecutionResult(0, "{}"),
                missing, new CommandExecutionResult(0, "truncated"), missing, new CommandExecutionResult(1, "private details"));
        for (String status : List.of("match", "mismatch", "unknown", "unknown", "unknown")) {
            assertThat(ImagePlatform.check(commands, "tool:1").status()).isEqualTo(status);
        }
        verify(commands, times(5)).run(eq(List.of("docker", "manifest", "inspect", "tool:1")), any(Duration.class),
                anyString(), anyString());
    }
}
