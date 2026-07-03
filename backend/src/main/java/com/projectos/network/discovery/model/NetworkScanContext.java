package com.projectos.network.discovery.model;

import java.util.List;

public record NetworkScanContext(
        String interfaceName,
        String subnet,
        List<String> knownIps) {
}
