package com.autarkos.system;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Wire example only. CE12 supplies verified transport, M03 supplies actual grants. */
class LocalConnectionContractTests {
    private record Snapshot(int version, String serverId, String serverKeyId, String memberId,
            String deviceId, String grantId, long revision, String state, List<String> scopes,
            long checkedAt, long expiresAt) {}

    @Test
    void bothEditionsSerializeOnlyTheLocalBindingAndDecision(@TempDir Path root) throws Exception {
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(root.toString());
        var layout = new RuntimeLayout(properties);
        var original = new InstanceIdentityService(layout, () -> "first-name",
                () -> "pos_0123456789abcdef0123456789abcdef", () -> Instant.ofEpochSecond(1700000000));
        var identity = original.current();
        var restarted = new InstanceIdentityService(layout, () -> "different-name",
                () -> "unexpected", Instant::now);
        assertThat(restarted.current().instanceId()).isEqualTo(identity.instanceId());

        var snapshot = new Snapshot(1, restarted.current().instanceId(), "0123456789abcdef".repeat(4),
                "member_a", "phone_a", "grant_a", 7, "active", List.of("photos.submit.own"),
                1800000000L, 1800000120L);
        var mapper = new ObjectMapper();
        var example = mapper.readTree(Path.of("../docs/contracts/local-connection-v1.json").toFile());
        assertThat(mapper.readTree(mapper.writeValueAsBytes(snapshot))).isEqualTo(example);
    }
}
