package com.projectos.network.discovery.dto;

public record NetworkInterfaceCandidate(
        String name,
        String displayName,
        String ipv4Address,
        String cidr,
        String type,
        boolean recommended) {
}
