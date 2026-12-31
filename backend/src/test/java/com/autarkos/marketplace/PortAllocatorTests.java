package com.autarkos.marketplace;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;

import org.junit.jupiter.api.Test;

import com.autarkos.marketplace.install.PortAllocator;

class PortAllocatorTests {
    @Test
    void composeCannotClaimAnOccupiedHostPort() throws Exception {
        var ports = new PortAllocator();
        try (var socket = new ServerSocket(0)) {
            assertThat(ports.isAvailable(socket.getLocalPort(), "tcp")).isFalse();
        }
    }
}
