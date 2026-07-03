package com.projectos.network.discovery.scanner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.system.SystemCommandRunner;

@Component
public class PassiveNeighborScanner implements NetworkDiscoveryScanner {

    private static final Pattern SAFE_INTERFACE = Pattern.compile("[A-Za-z0-9_.:-]+");

    private final SystemCommandRunner commandRunner;
    private final Path arpTablePath;

    @Autowired
    public PassiveNeighborScanner(SystemCommandRunner commandRunner) {
        this(commandRunner, Path.of("/proc/net/arp"));
    }

    PassiveNeighborScanner(SystemCommandRunner commandRunner, Path arpTablePath) {
        this.commandRunner = commandRunner;
        this.arpTablePath = arpTablePath;
    }

    @Override
    public String mode() {
        return "PASSIVE_NEIGHBOR";
    }

    @Override
    public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
        String safeInterface = safeInterface(interfaceName);
        SystemCommandRunner.CommandExecutionResult ipNeighbor = commandRunner.run(List.of("ip", "neigh", "show", "dev", safeInterface));
        String procArp = readArpTable();
        return parse(ipNeighbor.output(), procArp, safeInterface);
    }

    public static List<NetworkObservationFinding> parse(String ipNeighborOutput, String procArpOutput, String interfaceName) {
        Map<String, NetworkObservationFinding> findingsByKey = new LinkedHashMap<>();
        Instant observedAt = Instant.now();
        for (String line : lines(ipNeighborOutput)) {
            NetworkObservationFinding finding = parseIpNeighborLine(line, interfaceName, observedAt);
            if (finding != null) {
                findingsByKey.put(key(finding), finding);
            }
        }
        for (String line : lines(procArpOutput)) {
            NetworkObservationFinding finding = parseProcArpLine(line, interfaceName, observedAt);
            if (finding != null) {
                findingsByKey.putIfAbsent(key(finding), finding);
            }
        }
        return new ArrayList<>(findingsByKey.values());
    }

    private static NetworkObservationFinding parseIpNeighborLine(String line, String interfaceName, Instant observedAt) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 6 || !ipv4(parts[0])) {
            return null;
        }
        String lineInterface = tokenAfter(parts, "dev");
        if (!interfaceName.equals(lineInterface)) {
            return null;
        }
        String macAddress = tokenAfter(parts, "lladdr");
        if (!mac(macAddress)) {
            return null;
        }
        String state = parts[parts.length - 1];
        return finding(parts[0], macAddress, null, null, interfaceName, state, observedAt, 0.7);
    }

    private static NetworkObservationFinding parseProcArpLine(String line, String interfaceName, Instant observedAt) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 6 || !ipv4(parts[0]) || "IP".equalsIgnoreCase(parts[0])) {
            return null;
        }
        if (!interfaceName.equals(parts[5]) || !mac(parts[3])) {
            return null;
        }
        return finding(parts[0], parts[3], null, null, parts[5], "ARP", observedAt, 0.65);
    }

    private static NetworkObservationFinding finding(String ip, String macAddress, String vendor, String hostname, String interfaceName, String state, Instant observedAt, double confidence) {
        String rawEvidence = "{\"state\":\"" + state + "\"}";
        return new NetworkObservationFinding(null, "IP_NEIGHBOR", ip, macAddress.toLowerCase(java.util.Locale.ROOT), vendor, hostname, interfaceName, state, rawEvidence, observedAt, confidence);
    }

    private static List<String> lines(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return value.lines().filter(line -> !line.isBlank()).toList();
    }

    private static String tokenAfter(String[] parts, String token) {
        for (int index = 0; index < parts.length - 1; index++) {
            if (token.equals(parts[index])) {
                return parts[index + 1];
            }
        }
        return "";
    }

    private static String key(NetworkObservationFinding finding) {
        return finding.macAddress() == null ? finding.ip() : finding.macAddress();
    }

    private static boolean ipv4(String value) {
        return value != null && value.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    private static boolean mac(String value) {
        return value != null && value.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}") && !"00:00:00:00:00:00".equals(value);
    }

    private String safeInterface(String interfaceName) {
        if (interfaceName == null || !SAFE_INTERFACE.matcher(interfaceName).matches()) {
            throw new IllegalArgumentException("Network interface name is invalid.");
        }
        return interfaceName;
    }

    private String readArpTable() {
        try {
            return Files.exists(arpTablePath) ? Files.readString(arpTablePath) : "";
        } catch (IOException exception) {
            return "";
        }
    }
}
