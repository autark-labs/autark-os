package com.projectos.network.discovery.scanner;

import java.io.StringReader;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.system.SystemCommandRunner;

@Component
public class NmapHostDiscoveryScanner implements NetworkDiscoveryScanner {

    private static final Pattern SAFE_CIDR = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}/\\d{1,2}");

    private final SystemCommandRunner commandRunner;

    @Autowired
    public NmapHostDiscoveryScanner(SystemCommandRunner commandRunner) {
        this.commandRunner = commandRunner;
    }

    @Override
    public String mode() {
        return "NMAP_HOST_DISCOVERY";
    }

    @Override
    public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
        if (subnet == null || !SAFE_CIDR.matcher(subnet).matches()) {
            throw new IllegalArgumentException("Scan subnet must use CIDR notation.");
        }
        SystemCommandRunner.CommandExecutionResult result = commandRunner.run(
                List.of("nmap", "-sn", "-oX", "-", subnet),
                Duration.ofSeconds(30),
                "Network discovery timed out.",
                "Network discovery was interrupted.");
        if (result.exitCode() != 0) {
            throw new IllegalStateException(safeError(result.output()));
        }
        return parse(result.output(), interfaceName);
    }

    public static List<NetworkObservationFinding> parse(String xml, String interfaceName) {
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            NodeList hosts = document.getElementsByTagName("host");
            List<NetworkObservationFinding> findings = new ArrayList<>();
            Instant observedAt = Instant.now();
            for (int index = 0; index < hosts.getLength(); index++) {
                Element host = (Element) hosts.item(index);
                if (!hostUp(host)) {
                    continue;
                }
                String ipv4 = address(host, "ipv4", "addr");
                if (ipv4 == null) {
                    continue;
                }
                String mac = address(host, "mac", "addr");
                String vendor = address(host, "mac", "vendor");
                String hostname = hostname(host);
                findings.add(new NetworkObservationFinding(
                        null,
                        "NMAP_HOST",
                        ipv4,
                        mac == null ? null : mac.toLowerCase(Locale.ROOT),
                        vendor,
                        hostname,
                        interfaceName,
                        "up",
                        "{}",
                        observedAt,
                        mac == null ? 0.55 : 0.75));
            }
            return findings;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unable to parse nmap host discovery output.", exception);
        }
    }

    private static boolean hostUp(Element host) {
        NodeList statuses = host.getElementsByTagName("status");
        if (statuses.getLength() == 0) {
            return true;
        }
        Node node = statuses.item(0);
        return node instanceof Element status && "up".equals(status.getAttribute("state"));
    }

    private static String address(Element host, String type, String attribute) {
        NodeList addresses = host.getElementsByTagName("address");
        for (int index = 0; index < addresses.getLength(); index++) {
            Element address = (Element) addresses.item(index);
            if (type.equals(address.getAttribute("addrtype"))) {
                String value = address.getAttribute(attribute);
                return value == null || value.isBlank() ? null : value;
            }
        }
        return null;
    }

    private static String hostname(Element host) {
        NodeList hostnames = host.getElementsByTagName("hostname");
        if (hostnames.getLength() == 0) {
            return null;
        }
        Element hostname = (Element) hostnames.item(0);
        String name = hostname.getAttribute("name");
        return name == null || name.isBlank() ? null : name;
    }

    private String safeError(String output) {
        if (output == null || output.isBlank()) {
            return "Network discovery failed.";
        }
        String cleaned = output.replaceAll("\\s+", " ").trim();
        return cleaned.length() > 300 ? cleaned.substring(0, 300) : cleaned;
    }
}
