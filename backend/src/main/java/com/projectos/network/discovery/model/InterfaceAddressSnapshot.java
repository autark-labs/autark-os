package com.projectos.network.discovery.model;

public record InterfaceAddressSnapshot(
        String ipv4Address,
        int prefixLength) {
}
