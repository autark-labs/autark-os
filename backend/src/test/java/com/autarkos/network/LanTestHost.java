package com.autarkos.network;

import com.autarkos.marketplace.runtime.AutarkOsRuntimeProperties;
import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.InstanceIdentityService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/** Test process for the isolated two-host LAN check. Never included in a release. */
public final class LanTestHost {
    public static void main(String[] args) throws Exception {
        Path work = Path.of(args[0]);
        var properties = new AutarkOsRuntimeProperties();
        properties.setRuntimeRoot(work.resolve("server").toString());
        var layout = new RuntimeLayout(properties);
        var instances = new InstanceIdentityService(layout);
        try (var window = LanDiscovery.open(instances, layout, Instant.now().plusSeconds(Long.parseLong(args[1])))) {
            var invite = window.invitation();
            Files.write(work.resolve("handoff"), java.util.List.of(invite.serverId(), invite.serverKeyId(),
                    invite.tag().toString(), invite.proof().toString(), Long.toString(invite.expiresAt())));
            Files.createFile(work.resolve("ready"));
            // Keep the process alive after expiry so the test checks the window's own cleanup.
            if (args.length > 2) {
                Thread.sleep(6500);
                if (window.active()) throw new AssertionError("Expired invitation still active");
                return;
            }
            while (window.active() && !Files.exists(work.resolve("cancel"))) Thread.sleep(50);
        }
    }
}
