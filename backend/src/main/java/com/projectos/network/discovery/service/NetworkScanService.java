package com.projectos.network.discovery.service;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.projectos.network.discovery.dto.NetworkScanRequest;
import com.projectos.network.discovery.model.NetworkScanRun;
import com.projectos.network.discovery.repository.NetworkScanRunRepository;

@Service
public class NetworkScanService {

    private static final int MIN_PREFIX_LENGTH = 22;

    private final NetworkScanRunRepository repository;

    public NetworkScanService(NetworkScanRunRepository repository) {
        this.repository = repository;
    }

    public NetworkScanRun start(NetworkScanRequest request) {
        String subnet = clean(request == null ? null : request.subnet(), "192.168.0.0/24");
        String interfaceName = clean(request == null ? null : request.interfaceName(), "unknown");
        String scanMode = clean(request == null ? null : request.scanMode(), "PASSIVE_NEIGHBOR").toUpperCase(Locale.ROOT);
        validateSubnet(subnet);
        NetworkScanRun created = repository.create(
                "scan_" + UUID.randomUUID().toString().replace("-", ""),
                Instant.now(),
                scanMode,
                subnet,
                interfaceName,
                "local-user");
        repository.complete(created.id(), Instant.now(), "{\"devicesFound\":0,\"observationsFound\":0}");
        return repository.findById(created.id()).orElse(created);
    }

    public java.util.List<NetworkScanRun> list() {
        return repository.findAll();
    }

    public NetworkScanRun get(String id) {
        return repository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Network scan run was not found."));
    }

    private void validateSubnet(String subnet) {
        String[] parts = subnet.split("/");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Scan subnet must use CIDR notation.");
        }
        int prefixLength;
        try {
            prefixLength = Integer.parseInt(parts[1]);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Scan subnet prefix is invalid.", exception);
        }
        if (prefixLength < MIN_PREFIX_LENGTH) {
            throw new IllegalArgumentException("Network discovery is limited to /22 or smaller subnets.");
        }
        if (!isPrivateLocalIpv4(parts[0])) {
            throw new IllegalArgumentException("Network discovery requires a private local subnet.");
        }
    }

    private boolean isPrivateLocalIpv4(String address) {
        String[] parts = address.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        int first = parseOctet(parts[0]);
        int second = parseOctet(parts[1]);
        if (first == 10) {
            return true;
        }
        if (first == 172 && second >= 16 && second <= 31) {
            return true;
        }
        if (first == 192 && second == 168) {
            return true;
        }
        return first == 169 && second == 254;
    }

    private int parseOctet(String value) {
        try {
            int octet = Integer.parseInt(value);
            return octet >= 0 && octet <= 255 ? octet : -1;
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private String clean(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
