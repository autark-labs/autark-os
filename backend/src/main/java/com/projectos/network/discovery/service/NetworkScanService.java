package com.projectos.network.discovery.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.projectos.network.discovery.classifier.DeviceClassifier;
import com.projectos.network.discovery.dto.NetworkScanRequest;
import com.projectos.network.discovery.model.DeviceObservation;
import com.projectos.network.discovery.model.NetworkScanRun;
import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.model.NetworkScanContext;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.repository.NetworkScanRunRepository;
import com.projectos.network.discovery.scanner.NetworkDiscoveryScanner;

@Service
public class NetworkScanService {

    private static final int MIN_PREFIX_LENGTH = 22;

    private final NetworkScanRunRepository repository;
    private final NetworkDeviceRepository deviceRepository;
    private final Map<String, NetworkDiscoveryScanner> scannersByMode;
    private final DeviceClassifier classifier;

    public NetworkScanService(NetworkScanRunRepository repository, NetworkDeviceRepository deviceRepository, List<NetworkDiscoveryScanner> scanners) {
        this(repository, deviceRepository, scanners, observations -> List.of());
    }

    @Autowired
    public NetworkScanService(NetworkScanRunRepository repository, NetworkDeviceRepository deviceRepository, List<NetworkDiscoveryScanner> scanners, DeviceClassifier classifier) {
        this.repository = repository;
        this.deviceRepository = deviceRepository;
        this.scannersByMode = scannerMap(scanners);
        this.classifier = classifier;
    }

    public NetworkScanRun start(NetworkScanRequest request) {
        String subnet = clean(request == null ? null : request.subnet(), "192.168.0.0/24");
        String interfaceName = clean(request == null ? null : request.interfaceName(), "unknown");
        String scanMode = clean(request == null ? null : request.scanMode(), "FULL_SAFE_DISCOVERY").toUpperCase(Locale.ROOT);
        validateSubnet(subnet);
        NetworkScanRun created = repository.create(
                "scan_" + UUID.randomUUID().toString().replace("-", ""),
                Instant.now(),
                scanMode,
                subnet,
                interfaceName,
                "local-user");
        try {
            List<NetworkObservationFinding> findings = scan(scanMode, new NetworkScanContext(interfaceName, subnet, deviceRepository.knownIpsInSubnet(subnet)));
            List<NetworkObservationFinding> persisted = new ArrayList<>();
            for (NetworkObservationFinding finding : findings) {
                String deviceId = deviceRepository.upsertDevice(finding, created.id());
                persisted.add(finding.withDeviceId(deviceId));
            }
            deviceRepository.addObservations(created.id(), persisted);
            classifyDevices(persisted);
            repository.complete(created.id(), Instant.now(), summaryJson(persisted));
        } catch (RuntimeException exception) {
            repository.fail(created.id(), Instant.now(), exception.getMessage());
        }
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

    private List<NetworkObservationFinding> scan(String scanMode, NetworkScanContext context) {
        if ("FULL_SAFE_DISCOVERY".equals(scanMode)) {
            List<NetworkObservationFinding> findings = new ArrayList<>();
            findings.addAll(scanner("PASSIVE_NEIGHBOR").scan(context));
            findings.addAll(scanner("NMAP_HOST_DISCOVERY").scan(context));
            findings.addAll(optionalScan("MDNS_DISCOVERY", context));
            findings.addAll(optionalScan("SSDP_DISCOVERY", context));
            return findings;
        }
        return scanner(scanMode).scan(context);
    }

    private List<NetworkObservationFinding> optionalScan(String scanMode, NetworkScanContext context) {
        NetworkDiscoveryScanner scanner = scannersByMode.get(scanMode);
        if (scanner == null) {
            return List.of();
        }
        try {
            return scanner.scan(context);
        } catch (RuntimeException exception) {
            return List.of();
        }
    }

    private NetworkDiscoveryScanner scanner(String scanMode) {
        NetworkDiscoveryScanner scanner = scannersByMode.get(scanMode);
        if (scanner == null) {
            throw new IllegalArgumentException("Network scan mode is not available: " + scanMode);
        }
        return scanner;
    }

    private void classifyDevices(List<NetworkObservationFinding> findings) {
        findings.stream()
                .map(NetworkObservationFinding::deviceId)
                .filter(deviceId -> deviceId != null && !deviceId.isBlank())
                .distinct()
                .forEach(deviceId -> {
                    if (deviceRepository.findById(deviceId).map(device -> !device.claimed()).orElse(false)) {
                        List<DeviceObservation> observations = deviceRepository.observationsForDevice(deviceId);
                        deviceRepository.replaceIdentityHints(deviceId, classifier.classify(observations).stream()
                                .map(hint -> new com.projectos.network.discovery.model.DeviceIdentityHint(
                                        hint.id(),
                                        deviceId,
                                        hint.brand(),
                                        hint.deviceType(),
                                        hint.modelHint(),
                                        hint.confidence(),
                                        hint.reason(),
                                        hint.createdAt()))
                                .toList());
                    }
                });
    }

    private Map<String, NetworkDiscoveryScanner> scannerMap(List<NetworkDiscoveryScanner> scanners) {
        Map<String, NetworkDiscoveryScanner> map = new LinkedHashMap<>();
        for (NetworkDiscoveryScanner scanner : scanners) {
            map.put(scanner.mode().toUpperCase(Locale.ROOT), scanner);
        }
        return map;
    }

    private String summaryJson(List<NetworkObservationFinding> findings) {
        long deviceCount = findings.stream().map(NetworkObservationFinding::deviceId).distinct().count();
        return "{\"devicesFound\":" + deviceCount + ",\"observationsFound\":" + findings.size() + "}";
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
