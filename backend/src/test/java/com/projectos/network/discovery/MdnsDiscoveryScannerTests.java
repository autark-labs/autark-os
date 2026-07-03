package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.projectos.network.discovery.scanner.MdnsDiscoveryScanner;

class MdnsDiscoveryScannerTests {

    @Test
    void parsesAvahiBrowsePayloadsIntoMdnsFindings() {
        String output = """
                =;wlan0;IPv4;Living Room TV;_googlecast._tcp;local;living-room.local;192.168.1.30;8009;"id=abc" "md=Chromecast"
                =;wlan0;IPv4;Office Printer;_ipp._tcp;local;printer.local;192.168.1.40;631;"rp=ipp/print"
                +;wlan0;IPv6;Ignored;_googlecast._tcp;local
                """;

        var findings = MdnsDiscoveryScanner.parse(output, "wlan0");

        assertThat(findings).extracting("source").containsOnly("MDNS");
        assertThat(findings).extracting("ip").containsExactly("192.168.1.30", "192.168.1.40");
        assertThat(findings).extracting("hostname").containsExactly("living-room.local", "printer.local");
        assertThat(findings).extracting("serviceName").containsExactly("_googlecast._tcp", "_ipp._tcp");
        assertThat(findings).first().satisfies(finding -> assertThat(finding.rawEvidenceJson()).contains("Chromecast"));
    }
}
