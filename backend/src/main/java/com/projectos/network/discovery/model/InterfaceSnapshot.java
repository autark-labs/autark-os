package com.projectos.network.discovery.model;

import java.util.List;

public record InterfaceSnapshot(
        String name,
        String displayName,
        boolean up,
        boolean loopback,
        boolean virtual,
        List<InterfaceAddressSnapshot> addresses) {
}
