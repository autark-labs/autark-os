package com.autarkos.network;

import com.autarkos.marketplace.runtime.RuntimeLayout;
import com.autarkos.system.InstanceIdentityService;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/** One owner-initiated identity check. No member credentials, HTTP routes or startup listener. */
public final class LanDiscovery implements AutoCloseable {
    public record Invitation(String serverId, String serverKeyId, UUID tag, UUID proof, long expiresAt) {
        @Override public String toString() { return "Local identity invitation"; }
    }

    private final Invitation invitation;
    private final InterfaceAddress lan;
    private final SSLServerSocket listener;
    private final MulticastSocket announcements;
    private final long deadline;
    private SSLSocket current;
    private boolean closed;

    public static LanDiscovery open(InstanceIdentityService instances, RuntimeLayout layout, Instant expiresAt)
            throws IOException, GeneralSecurityException {
        if (!expiresAt.isAfter(Instant.now())) throw new IOException("Invitation expired.");
        var lan = HostAddress.lanInterface();
        if (lan == null) throw new IOException("Connect the server to a home network first.");
        var id = instances.current().instanceId();
        return new LanDiscovery(lan, id, LanIdentity.load(layout.configRoot()), expiresAt);
    }

    private LanDiscovery(InterfaceAddress lan, String serverId, LanIdentity identity, Instant expiresAt)
            throws IOException {
        this.lan = lan;
        Duration remaining = Duration.between(Instant.now(), Instant.ofEpochSecond(expiresAt.getEpochSecond()));
        if (!remaining.isPositive() || remaining.compareTo(Duration.ofMinutes(10)) > 0 || !onLink(lan, lan.getAddress())) {
            throw new IOException("A current invitation and private home network are required.");
        }
        deadline = System.nanoTime() + remaining.toNanos();
        invitation = new Invitation(serverId, identity.keyId(), UUID.randomUUID(), UUID.randomUUID(),
                expiresAt.getEpochSecond());
        var network = NetworkInterface.getByInetAddress(lan.getAddress());
        if (network == null || !network.supportsMulticast() || !HostAddress.eligibleInterface(network.getName())) {
            throw new IOException("Home network discovery is unavailable.");
        }
        listener = (SSLServerSocket) identity.tls().getServerSocketFactory().createServerSocket();
        try {
            listener.bind(new InetSocketAddress(lan.getAddress(), 0), 4);
            announcements = new MulticastSocket(new InetSocketAddress(lan.getAddress(), 0));
        } catch (IOException failure) {
            listener.close();
            throw failure;
        }
        try {
            announcements.setNetworkInterface(network);
            announcements.setTimeToLive(1);
            Thread.startVirtualThread(this::announce);
            Thread.startVirtualThread(this::serve);
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    public Invitation invitation() { return invitation; }

    static boolean onLink(InterfaceAddress network, InetAddress peer) {
        int prefix = network.getNetworkPrefixLength();
        var local = network.getAddress();
        if (!(local instanceof Inet4Address) || !(peer instanceof Inet4Address) ||
                !local.isSiteLocalAddress() || !peer.isSiteLocalAddress() || prefix < 8 || prefix > 30) return false;
        int mask = -1 << (32 - prefix);
        int address = java.nio.ByteBuffer.wrap(peer.getAddress()).getInt();
        return (address & mask) == (java.nio.ByteBuffer.wrap(local.getAddress()).getInt() & mask)
                && (address & ~mask) != 0 && (address & ~mask) != ~mask;
    }

    // Keep the deadline independent of a peer stalled in the TLS handshake.
    private void announce() {
        try (this) {
            byte[] hint = ("autark/1 " + invitation.tag() + " " + listener.getLocalPort())
                    .getBytes(StandardCharsets.US_ASCII);
            var packet = new DatagramPacket(hint, hint.length, InetAddress.getByName("239.255.42.99"), 47823);
            while (active()) {
                if (NetworkInterface.getByInetAddress(lan.getAddress()) == null) return;
                announcements.send(packet);
                long remaining = deadline - System.nanoTime();
                if (remaining > 0) Thread.sleep(Duration.ofNanos(Math.min(remaining, 1_000_000_000L)));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // Interface lost or window closed. Never switch interfaces automatically.
        }
    }

    private void serve() {
        try (this) {
            while (active()) {
                try (var socket = (SSLSocket) listener.accept()) {
                    if (!onLink(lan, socket.getInetAddress())) continue;
                    synchronized (this) {
                        if (!active()) return;
                        current = socket;
                    }
                    try {
                        verify(socket);
                    } catch (IOException ignored) {
                        // A failed peer never consumes the owner's invitation.
                    } finally {
                        synchronized (this) { current = null; }
                    }
                }
            }
        } catch (IOException ignored) {
            // The owner or the deadline closed the listener.
        }
    }

    private void verify(SSLSocket socket) throws IOException {
        socket.setSoTimeout(2000);
        socket.startHandshake();
        var input = new DataInputStream(socket.getInputStream());
        var output = new DataOutputStream(socket.getOutputStream());
        if (!invitation.serverId().equals(input.readUTF())) return;
        var proof = new UUID(input.readLong(), input.readLong());
        synchronized (this) {
            if (!active() || !invitation.proof().equals(proof)) return;
            current = null;
            close();
            output.writeBoolean(true);
            output.flush();
        }
    }

    public synchronized boolean active() {
        return !closed && Instant.now().getEpochSecond() < invitation.expiresAt()
                && System.nanoTime() - deadline < 0;
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        announcements.close();
        listener.close();
        if (current != null) current.close();
    }
}
