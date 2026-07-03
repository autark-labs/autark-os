package com.projectos.network.discovery.scanner;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.system.SystemCommandRunner;
import com.projectos.system.SystemCommandRunner.CommandExecutionResult;

@Component
public class MdnsDiscoveryScanner implements NetworkDiscoveryScanner {

    private final CommandExecutor commandExecutor;

    @Autowired
    public MdnsDiscoveryScanner(SystemCommandRunner commandRunner) {
        this(command -> commandRunner.run(command, Duration.ofSeconds(12), "mDNS discovery timed out.", "mDNS discovery was interrupted."));
    }

    public MdnsDiscoveryScanner(CommandExecutor commandExecutor) {
        this.commandExecutor = commandExecutor;
    }

    @Override
    public String mode() {
        return "MDNS_DISCOVERY";
    }

    @Override
    public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
        CommandExecutionResult result = commandExecutor.run(List.of("avahi-browse", "-rtp", "-a"));
        if (result.exitCode() != 0) {
            throw new IllegalStateException(safeError(result.output()));
        }
        return parse(result.output(), interfaceName);
    }

    public static List<NetworkObservationFinding> parse(String output, String interfaceName) {
        if (output == null || output.isBlank()) {
            return List.of();
        }
        Instant observedAt = Instant.now();
        List<NetworkObservationFinding> findings = new ArrayList<>();
        for (String line : output.lines().filter(line -> !line.isBlank()).toList()) {
            String[] parts = line.split(";", -1);
            if (parts.length < 9 || !"=".equals(parts[0]) || !"IPv4".equals(parts[2]) || !interfaceName.equals(parts[1])) {
                continue;
            }
            String instance = clean(parts[3]);
            String serviceType = clean(parts[4]);
            String target = clean(parts[6]);
            String ip = clean(parts[7]);
            Integer port = intValue(parts[8]);
            String txt = parts.length > 9 ? parts[9] : "";
            findings.add(new NetworkObservationFinding(
                    null,
                    "MDNS",
                    ip,
                    null,
                    null,
                    target == null ? instance : target,
                    interfaceName,
                    "advertised",
                    port,
                    serviceType != null && serviceType.endsWith("._udp") ? "udp" : "tcp",
                    serviceType,
                    instance,
                    null,
                    "{\"instance\":\"" + escape(instance) + "\",\"txt\":\"" + escape(txt) + "\"}",
                    observedAt,
                    confidence(serviceType)));
        }
        return findings;
    }

    private static double confidence(String serviceType) {
        if ("_googlecast._tcp".equals(serviceType) || "_ipp._tcp".equals(serviceType) || "_home-assistant._tcp".equals(serviceType)) {
            return 0.7;
        }
        if (serviceType != null && serviceType.startsWith("_matter")) {
            return 0.5;
        }
        return 0.4;
    }

    private static Integer intValue(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private String safeError(String output) {
        if (output == null || output.isBlank()) {
            return "mDNS discovery failed. Install avahi-utils to enable mDNS discovery.";
        }
        String cleaned = output.replaceAll("\\s+", " ").trim();
        return cleaned.length() > 300 ? cleaned.substring(0, 300) : cleaned;
    }

    public interface CommandExecutor {
        CommandExecutionResult run(List<String> command);
    }
}
