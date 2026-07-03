package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.projectos.network.discovery.model.NetworkScanContext;
import com.projectos.network.discovery.scanner.NmapLightServiceScanner;

class NmapLightServiceScannerTests {

    @Test
    void parsesNmapServiceXmlForKnownHosts() {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <nmaprun>
                  <host>
                    <status state="up"/>
                    <address addr="192.168.1.10" addrtype="ipv4"/>
                    <ports>
                      <port protocol="tcp" portid="80">
                        <state state="open"/>
                        <service name="http" product="nginx" version="1.25"/>
                      </port>
                      <port protocol="tcp" portid="22">
                        <state state="closed"/>
                        <service name="ssh"/>
                      </port>
                    </ports>
                  </host>
                </nmaprun>
                """;

        var findings = NmapLightServiceScanner.parse(xml, "wlan0");

        assertThat(findings).singleElement().satisfies(finding -> {
            assertThat(finding.source()).isEqualTo("NMAP_SERVICE");
            assertThat(finding.ip()).isEqualTo("192.168.1.10");
            assertThat(finding.port()).isEqualTo(80);
            assertThat(finding.protocol()).isEqualTo("tcp");
            assertThat(finding.serviceName()).isEqualTo("http");
            assertThat(finding.serviceProduct()).isEqualTo("nginx");
            assertThat(finding.serviceVersion()).isEqualTo("1.25");
        });
    }

    @Test
    void refusesToRunWithoutKnownHosts() {
        NmapLightServiceScanner scanner = new NmapLightServiceScanner(command -> {
            throw new AssertionError("nmap should not be called without known hosts");
        });

        var findings = scanner.scan(new NetworkScanContext("wlan0", "192.168.1.0/24", List.of()));

        assertThat(findings).isEmpty();
    }
}
