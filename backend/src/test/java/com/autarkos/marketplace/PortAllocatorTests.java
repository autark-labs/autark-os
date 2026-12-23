package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.DatagramSocket;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.install.PortAllocator;
import com.autarkos.network.HostAddress;
import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.model.AccessManifest;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.model.CatalogSmokeTest;
import com.autarkos.marketplace.model.HealthManifest;
import com.autarkos.marketplace.model.RuntimeManifest;
import com.autarkos.marketplace.model.SetupManifest;
import com.autarkos.marketplace.model.UsageManifest;

class PortAllocatorTests {

    @Test
    void customDashboardPortPreservesPeerMappings() {
        int webPort = availablePort();
        int peerPort = availableUdpPortWithFreeNeighbor();
        ApplicationManifest manifest = manifest("http://localhost:8384",
                List.of("8384:8384", peerPort + ":22000/tcp", peerPort + ":22000/udp", (peerPort + 1) + ":21027/udp"));
        assertThat(new PortAllocator().resolvePorts(manifest, new InstallOptionsRequest.PortOptions(webPort)))
                .containsExactly(webPort + ":8384", peerPort + ":22000/tcp", peerPort + ":22000/udp", (peerPort + 1) + ":21027/udp");
    }

    @Test
    void keepsPreferredPortWhenAvailable() {
        int port = availablePort();
        ApplicationManifest manifest = manifest(port + ":80");

        RuntimeModels.ResolvedRuntimeConfiguration configuration = new PortAllocator().resolve(manifest);

        assertThat(configuration.ports()).containsExactly(port + ":80");
        assertThat(configuration.accessUrl()).isEqualTo("http://" + HostAddress.lanAddress() + ":" + port);
    }

    @Test
    void movesToNextPortWhenPreferredPortIsBusy() throws Exception {
        int port = availablePortWithFreeNeighbor();
        try (ServerSocket ignored = new ServerSocket(port)) {
            ApplicationManifest manifest = manifest(port + ":80");

            RuntimeModels.ResolvedRuntimeConfiguration configuration = new PortAllocator().resolve(manifest);

            assertThat(configuration.ports()).containsExactly((port + 1) + ":80");
            assertThat(configuration.accessUrl()).isEqualTo("http://" + HostAddress.lanAddress() + ":" + (port + 1));
        }
    }

    @Test
    void explicitBusyPortFailsInsteadOfMoving() throws Exception {
        int port = availablePortWithFreeNeighbor();
        try (ServerSocket ignored = new ServerSocket(port)) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> new PortAllocator().resolvePorts(manifest(port + ":80"), new InstallOptionsRequest.PortOptions(port)))
                    .hasMessageContaining("already in use");
        }
    }

    @Test
    void multiPortAppsUseManifestWebPortForAccessUrl() {
        int webPort = availablePort();
        int sshPort = availablePort();
        ApplicationManifest manifest = manifest("http://localhost:" + webPort, List.of(sshPort + ":22", webPort + ":3000"));

        RuntimeModels.ResolvedRuntimeConfiguration configuration = new PortAllocator().resolve(manifest);

        assertThat(configuration.accessUrl()).isEqualTo("http://" + HostAddress.lanAddress() + ":" + webPort);
    }

    @Test
    void tcpCollisionDoesNotMoveAnAvailableUdpPort() throws Exception {
        int port = availableUdpPortWithFreeNeighbor();
        try (ServerSocket ignored = new ServerSocket(port)) {
            ApplicationManifest manifest = manifest(port + ":5353/udp");

            RuntimeModels.ResolvedRuntimeConfiguration configuration = new PortAllocator().resolve(manifest);

            assertThat(configuration.ports()).containsExactly(port + ":5353/udp");
        }
    }

    @Test
    void movesUdpPortWhenTheUdpPortIsBusy() throws Exception {
        int port = availableUdpPortWithFreeNeighbor();
        try (DatagramSocket ignored = new DatagramSocket(port)) {
            ApplicationManifest manifest = manifest(port + ":5353/udp");

            RuntimeModels.ResolvedRuntimeConfiguration configuration = new PortAllocator().resolve(manifest);

            assertThat(configuration.ports()).containsExactly((port + 1) + ":5353/udp");
        }
    }

    private int availablePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Unable to allocate test port.", exception);
        }
    }

    private int availablePortWithFreeNeighbor() {
        for (int port = 20000; port < 65000; port++) {
            if (canBind(port) && canBind(port + 1)) {
                return port;
            }
        }
        throw new IllegalStateException("Unable to find adjacent available test ports.");
    }

    private boolean canBind(int port) {
        try (ServerSocket ignored = new ServerSocket(port)) {
            return true;
        } catch (java.io.IOException exception) {
            return false;
        }
    }

    private int availableUdpPortWithFreeNeighbor() {
        for (int port = 20000; port < 65000; port++) {
            if (canBindUdp(port) && canBindUdp(port + 1)) {
                return port;
            }
        }
        throw new IllegalStateException("Unable to find adjacent available UDP ports.");
    }

    private boolean canBindUdp(int port) {
        try (DatagramSocket ignored = new DatagramSocket(port)) {
            return true;
        } catch (java.io.IOException exception) {
            return false;
        }
    }

    private ApplicationManifest manifest(String port) {
        return manifest("http://localhost:9999", List.of(port));
    }

    private ApplicationManifest manifest(String accessUrl, List<String> ports) {
        return new ApplicationManifest(
                "test-app",
                "Test App",
                "Utilities",
                "Test app",
                "Test app",
                "Official",
                "0",
                "0",
                "",
                "1.0.0",
                "Today",
                "1 MB",
                "Autark-OS",
                "Local",
                "https://example.com/autark-os/test-app",
                "https://example.com/autark-os/test-app/docs",
                "1 minute",
                "Easy",
                "Needs testing",
                "Test manifest is ready for automated validation.",
                accessUrl,
                List.of(),
                List.of(),
                List.of(),
                "Test app",
                "Test app",
                List.of(),
                List.of(),
                List.of(),
                AccessManifest.defaults(),
                UsageManifest.defaults(),
                SetupManifest.defaults(),
                HealthManifest.defaults(AccessManifest.defaults(), UsageManifest.defaults()),
                null,
                List.of(new CatalogSmokeTest("Install plan", "Passed", "Validation test manifest has a generated install plan.")),
                new RuntimeManifest(
                        "test-app",
                        "autark-os-test-app",
                        "test:latest",
                        "autark-os-apps",
                        "/var/lib/autark-os/apps/test-app",
                        ports,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        false));
    }
}
