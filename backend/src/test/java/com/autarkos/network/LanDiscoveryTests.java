package com.autarkos.network;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LanDiscoveryTests {
    @Test
    void persistsAnIndependentPrivateKeyAndRefusesToReplaceIncompleteIdentity(@TempDir Path config)
            throws Exception {
        var identity = LanIdentity.load(config);
        assertThat(identity.keyId()).matches("[0-9a-f]{64}");
        assertThat(LanIdentity.load(config).keyId()).isEqualTo(identity.keyId());
        Path directory = config.resolve("lan-identity");
        for (String file : new String[]{"password", "identity.p12"}) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(directory.resolve(file))))
                    .isEqualTo("rw-------");
        }
        Files.delete(directory.resolve("identity.p12"));
        assertThatThrownBy(() -> LanIdentity.load(config)).isInstanceOf(IOException.class);
        assertThat(directory.resolve("identity.p12")).doesNotExist();
    }

    @Test
    void renewsAShortLivedCertificateWithoutChangingThePin(@TempDir Path config) throws Exception {
        var original = LanIdentity.load(config);
        var root = config.resolve("lan-identity");
        var store = root.resolve("identity.p12");
        var renewal = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-selfcert", "-keystore", store.toString(), "-alias", "lan", "-validity", "1",
                "-storepass:file", root.resolve("password").toString()).start();
        assertThat(renewal.waitFor()).isZero();
        var shortLived = Files.readAllBytes(store);
        assertThat(LanIdentity.load(config).keyId()).isEqualTo(original.keyId());
        assertThat(Files.readAllBytes(store)).isNotEqualTo(shortLived);
    }

    @Test
    void refusesLinksAndDoesNotPrintInvitationDetails(@TempDir Path config) throws Exception {
        Path other = Files.createDirectory(config.resolve("other"));
        Files.createSymbolicLink(config.resolve("lan-identity"), other);
        assertThatThrownBy(() -> LanIdentity.load(config)).isInstanceOf(IOException.class);
        assertThat(other).isEmptyDirectory();
        assertThat(new LanDiscovery.Invitation("local", "pin", UUID.randomUUID(), UUID.randomUUID(), 10)
                .toString()).isEqualTo("Local identity invitation");
    }

    @Test
    void limitsDiscoveryToPrivatePeersOnTheSameSubnet() throws Exception {
        var network = mock(InterfaceAddress.class);
        when(network.getAddress()).thenReturn(InetAddress.getByName("192.168.24.34"));
        when(network.getNetworkPrefixLength()).thenReturn((short) 24);
        assertThat(LanDiscovery.onLink(network, InetAddress.getByName("192.168.24.40"))).isTrue();
        for (String address : new String[]{"192.168.24.0", "192.168.24.255", "192.168.25.40", "10.0.0.1",
                "100.100.1.2", "127.0.0.1", "0.0.0.0", "203.0.113.1", "::1"}) {
            assertThat(LanDiscovery.onLink(network, InetAddress.getByName(address))).as(address).isFalse();
        }
        when(network.getNetworkPrefixLength()).thenReturn((short) 0);
        assertThat(LanDiscovery.onLink(network, InetAddress.getByName("192.168.24.40"))).isFalse();
    }
}
