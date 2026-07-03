package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.projectos.network.discovery.scanner.PassiveNeighborScanner;

class PassiveNeighborScannerTests {

    @Test
    void parsesIpNeighborAndProcArpFindings() {
        String ipNeighbor = """
                192.168.1.1 dev wlan0 lladdr aa:bb:cc:dd:ee:ff REACHABLE
                192.168.1.24 dev wlan0 lladdr 11:22:33:44:55:66 STALE
                fe80::1 dev wlan0 lladdr aa:bb:cc:dd:ee:ff router STALE
                192.168.1.88 dev docker0 lladdr 02:42:ac:11:00:02 REACHABLE
                """;
        String procArp = """
                IP address       HW type     Flags       HW address            Mask     Device
                192.168.1.50     0x1         0x2         77:88:99:aa:bb:cc     *        wlan0
                192.168.1.88     0x1         0x2         02:42:ac:11:00:02     *        docker0
                """;

        List<?> findings = PassiveNeighborScanner.parse(ipNeighbor, procArp, "wlan0");

        assertThat(findings)
                .extracting("ip")
                .containsExactly("192.168.1.1", "192.168.1.24", "192.168.1.50");
        assertThat(findings)
                .extracting("macAddress")
                .containsExactly("aa:bb:cc:dd:ee:ff", "11:22:33:44:55:66", "77:88:99:aa:bb:cc");
        assertThat(findings)
                .extracting("source")
                .containsOnly("IP_NEIGHBOR");
    }
}
