package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.projectos.network.discovery.scanner.SsdpDiscoveryScanner;

class SsdpDiscoveryScannerTests {

    @Test
    void parsesSsdpResponsesAndDescriptionXml() {
        String response = """
                HTTP/1.1 200 OK\r
                LOCATION: http://192.168.1.50:8008/setup.xml\r
                SERVER: Linux/5.10 UPnP/1.0 GoogleCast/1.0\r
                ST: upnp:rootdevice\r
                USN: uuid:device-1::upnp:rootdevice\r
                \r
                """;
        String description = """
                <root>
                  <device>
                    <friendlyName>Kitchen Display</friendlyName>
                    <manufacturer>Google</manufacturer>
                    <modelName>Nest Hub</modelName>
                    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                  </device>
                </root>
                """;

        var finding = SsdpDiscoveryScanner.parse(response, description, "wlan0").orElseThrow();

        assertThat(finding.source()).isEqualTo("SSDP");
        assertThat(finding.ip()).isEqualTo("192.168.1.50");
        assertThat(finding.hostname()).isEqualTo("Kitchen Display");
        assertThat(finding.macVendor()).isEqualTo("Google");
        assertThat(finding.serviceName()).isEqualTo("upnp:rootdevice");
        assertThat(finding.serviceProduct()).isEqualTo("Nest Hub");
        assertThat(finding.rawEvidenceJson()).contains("GoogleCast");
    }
}
