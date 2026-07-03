package com.projectos.network.discovery.dto;

public record NetworkScanRequest(
        String interfaceName,
        String subnet,
        String scanMode) {
}
