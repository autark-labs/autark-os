package com.projectos.network.discovery.scanner;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import com.projectos.network.discovery.model.NetworkObservationFinding;

@Component
public class SsdpDiscoveryScanner implements NetworkDiscoveryScanner {

    private static final int MAX_DESCRIPTION_BYTES = 64 * 1024;

    @Override
    public String mode() {
        return "SSDP_DISCOVERY";
    }

    @Override
    public List<NetworkObservationFinding> scan(String interfaceName, String subnet) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(2500);
            byte[] request = """
                    M-SEARCH * HTTP/1.1\r
                    HOST: 239.255.255.250:1900\r
                    MAN: "ssdp:discover"\r
                    MX: 2\r
                    ST: ssdp:all\r
                    \r
                    """.getBytes(StandardCharsets.UTF_8);
            socket.send(new DatagramPacket(request, request.length, InetAddress.getByName("239.255.255.250"), 1900));
            java.util.ArrayList<NetworkObservationFinding> findings = new java.util.ArrayList<>();
            long deadline = System.currentTimeMillis() + 2500;
            while (System.currentTimeMillis() < deadline) {
                byte[] buffer = new byte[8192];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                    String response = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                    parse(response, fetchDescription(location(response)), interfaceName).ifPresent(findings::add);
                } catch (java.net.SocketTimeoutException timeout) {
                    break;
                }
            }
            return findings;
        } catch (Exception exception) {
            throw new IllegalStateException("SSDP discovery failed: " + exception.getMessage(), exception);
        }
    }

    public static Optional<NetworkObservationFinding> parse(String response, String descriptionXml, String interfaceName) {
        Map<String, String> headers = headers(response);
        String location = headers.get("location");
        String ip = ipFromLocation(location);
        if (ip == null) {
            return Optional.empty();
        }
        Description description = parseDescription(descriptionXml);
        String server = headers.get("server");
        String st = headers.get("st");
        String raw = "{\"location\":\"" + escape(location) + "\",\"server\":\"" + escape(server) + "\",\"deviceType\":\"" + escape(description.deviceType()) + "\"}";
        return Optional.of(new NetworkObservationFinding(
                null,
                "SSDP",
                ip,
                null,
                description.manufacturer(),
                description.friendlyName(),
                interfaceName,
                "advertised",
                portFromLocation(location),
                "udp",
                st,
                description.modelName(),
                null,
                raw,
                Instant.now(),
                description.manufacturer() == null ? 0.45 : 0.65));
    }

    private static Map<String, String> headers(String response) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (response == null) {
            return headers;
        }
        response.lines().forEach(line -> {
            int separator = line.indexOf(':');
            if (separator > 0) {
                headers.put(line.substring(0, separator).trim().toLowerCase(Locale.ROOT), line.substring(separator + 1).trim());
            }
        });
        return headers;
    }

    private static String location(String response) {
        return headers(response).get("location");
    }

    private static String ipFromLocation(String location) {
        if (location == null || location.isBlank()) {
            return null;
        }
        try {
            return URI.create(location).getHost();
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static Integer portFromLocation(String location) {
        if (location == null || location.isBlank()) {
            return null;
        }
        try {
            int port = URI.create(location).getPort();
            return port < 0 ? null : port;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private String fetchDescription(String location) {
        if (location == null || location.isBlank()) {
            return "";
        }
        try {
            URL url = URI.create(location).toURL();
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(1200);
            connection.setReadTimeout(1200);
            connection.setInstanceFollowRedirects(false);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int total = 0;
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    total += read;
                    if (total > MAX_DESCRIPTION_BYTES) {
                        break;
                    }
                    output.write(buffer, 0, read);
                }
                return output.toString(StandardCharsets.UTF_8);
            }
        } catch (Exception exception) {
            return "";
        }
    }

    private static Description parseDescription(String xml) {
        if (xml == null || xml.isBlank()) {
            return new Description(null, null, null, null);
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            Element device = (Element) factory.newDocumentBuilder()
                    .parse(new InputSource(new StringReader(xml)))
                    .getElementsByTagName("device")
                    .item(0);
            if (device == null) {
                return new Description(null, null, null, null);
            }
            return new Description(text(device, "friendlyName"), text(device, "manufacturer"), text(device, "modelName"), text(device, "deviceType"));
        } catch (Exception exception) {
            return new Description(null, null, null, null);
        }
    }

    private static String text(Element parent, String name) {
        var nodes = parent.getElementsByTagName(name);
        if (nodes.getLength() == 0 || nodes.item(0).getTextContent() == null) {
            return null;
        }
        String value = nodes.item(0).getTextContent().trim();
        return value.isBlank() ? null : value;
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private record Description(String friendlyName, String manufacturer, String modelName, String deviceType) {
    }
}
