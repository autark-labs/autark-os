package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.projectos.network.discovery.scanner.NmapHostDiscoveryScanner;

class NmapHostDiscoveryScannerTests {

    @Test
    void parsesNmapHostDiscoveryXml() {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <nmaprun>
                  <host>
                    <status state="up"/>
                    <address addr="192.168.1.1" addrtype="ipv4"/>
                    <address addr="AA:BB:CC:DD:EE:FF" addrtype="mac" vendor="Ubiquiti Inc."/>
                    <hostnames><hostname name="gateway.local" type="PTR"/></hostnames>
                  </host>
                  <host>
                    <status state="down"/>
                    <address addr="192.168.1.2" addrtype="ipv4"/>
                  </host>
                  <host>
                    <status state="up"/>
                    <address addr="192.168.1.42" addrtype="ipv4"/>
                    <hostnames><hostname name="laptop" type="user"/></hostnames>
                  </host>
                </nmaprun>
                """;

        List<?> findings = NmapHostDiscoveryScanner.parse(xml, "wlan0");

        assertThat(findings).extracting("ip").containsExactly("192.168.1.1", "192.168.1.42");
        assertThat(findings).extracting("macVendor").containsExactly("Ubiquiti Inc.", null);
        assertThat(findings).extracting("hostname").containsExactly("gateway.local", "laptop");
        assertThat(findings).extracting("source").containsOnly("NMAP_HOST");
    }
}
