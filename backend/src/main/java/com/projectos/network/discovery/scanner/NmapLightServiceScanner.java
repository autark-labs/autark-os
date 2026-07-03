package com.projectos.network.discovery.scanner;

import java.io.StringReader;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import com.projectos.network.discovery.model.NetworkObservationFinding;
import com.projectos.network.discovery.model.NetworkScanContext;
import com.projectos.system.SystemCommandRunner;
import com.projectos.system.SystemCommandRunner.CommandExecutionResult;

@Component
public class NmapLightServiceScanner implements NetworkDiscoveryScanner {

    private static final String PORTS = "22,53,80,443,445,554,631,1883,3000,3001,32400,5000,5353,8000,8080,8123,8384,8443,8554,9000,9091,2283";

    private final CommandExecutor commandExecutor;

    @Autowired
    public NmapLightServiceScanner(SystemCommandRunner commandRunner) {
        this(command -> commandRunner.run(command, Duration.ofSeconds(45), "Network service discovery timed out.", "Network service discovery was interrupted."));
    }

    public NmapLightServiceScanner(CommandExecutor commandExecutor) {
        this.commandExecutor = commandExecutor;
    }

    @Override
    public String mode() {
        return "NMAP_LIGHT_SERVICE";
    }

    @Override
    public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
        return List.of();
    }

    @Override
    public List<NetworkObservationFinding> scan(NetworkScanContext context) {
        if (context.knownIps() == null || context.knownIps().isEmpty()) {
            return List.of();
        }
        List<String> command = new ArrayList<>(List.of("nmap", "-sV", "--version-light", "-oX", "-", "-p", PORTS));
        command.addAll(context.knownIps());
        CommandExecutionResult result = commandExecutor.run(command);
        if (result.exitCode() != 0) {
            throw new IllegalStateException(safeError(result.output()));
        }
        return parse(result.output(), context.interfaceName());
    }

    public static List<NetworkObservationFinding> parse(String xml, String interfaceName) {
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        try {
            DocumentBuilderFactory factory = secureFactory();
            var document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            NodeList hosts = document.getElementsByTagName("host");
            List<NetworkObservationFinding> findings = new ArrayList<>();
            Instant observedAt = Instant.now();
            for (int hostIndex = 0; hostIndex < hosts.getLength(); hostIndex++) {
                Element host = (Element) hosts.item(hostIndex);
                String ip = address(host);
                if (ip == null) {
                    continue;
                }
                NodeList ports = host.getElementsByTagName("port");
                for (int portIndex = 0; portIndex < ports.getLength(); portIndex++) {
                    Element port = (Element) ports.item(portIndex);
                    if (!open(port)) {
                        continue;
                    }
                    Element service = firstElement(port, "service");
                    findings.add(new NetworkObservationFinding(
                            null,
                            "NMAP_SERVICE",
                            ip,
                            null,
                            null,
                            null,
                            interfaceName,
                            "open",
                            intAttribute(port, "portid"),
                            value(port, "protocol"),
                            service == null ? null : value(service, "name"),
                            service == null ? null : value(service, "product"),
                            service == null ? null : value(service, "version"),
                            "{}",
                            observedAt,
                            0.45));
                }
            }
            return findings;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Unable to parse nmap service discovery output.", exception);
        }
    }

    private static DocumentBuilderFactory secureFactory() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        return factory;
    }

    private static String address(Element host) {
        NodeList addresses = host.getElementsByTagName("address");
        for (int index = 0; index < addresses.getLength(); index++) {
            Element address = (Element) addresses.item(index);
            if ("ipv4".equals(address.getAttribute("addrtype"))) {
                return value(address, "addr");
            }
        }
        return null;
    }

    private static boolean open(Element port) {
        Element state = firstElement(port, "state");
        return state != null && "open".equals(state.getAttribute("state"));
    }

    private static Element firstElement(Element parent, String name) {
        NodeList nodes = parent.getElementsByTagName(name);
        return nodes.getLength() == 0 ? null : (Element) nodes.item(0);
    }

    private static Integer intAttribute(Element element, String attribute) {
        try {
            return Integer.parseInt(element.getAttribute(attribute));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static String value(Element element, String attribute) {
        String value = element.getAttribute(attribute);
        return value == null || value.isBlank() ? null : value;
    }

    private String safeError(String output) {
        if (output == null || output.isBlank()) {
            return "Network service discovery failed.";
        }
        String cleaned = output.replaceAll("\\s+", " ").trim();
        return cleaned.length() > 300 ? cleaned.substring(0, 300) : cleaned;
    }

    public interface CommandExecutor {
        CommandExecutionResult run(List<String> command);
    }
}
