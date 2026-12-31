package com.autarkos.marketplace.install;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;

import org.springframework.stereotype.Component;

@Component
public class PortAllocator {
    public boolean isAvailable(int port, String protocol) {
        if ("udp".equals(protocol)) {
            return udpAvailable(port);
        }
        return tcpAvailable(port);
    }

    private boolean tcpAvailable(int port) {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress("0.0.0.0", port));
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    private boolean udpAvailable(int port) {
        try (DatagramSocket socket = new DatagramSocket(null)) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress("0.0.0.0", port));
            return true;
        } catch (IOException exception) {
            return false;
        }
    }
}
