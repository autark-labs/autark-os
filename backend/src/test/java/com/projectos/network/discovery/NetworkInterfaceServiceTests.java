package com.projectos.network.discovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.projectos.network.discovery.model.InterfaceAddressSnapshot;
import com.projectos.network.discovery.model.InterfaceSnapshot;
import com.projectos.network.discovery.service.NetworkInterfaceService;

class NetworkInterfaceServiceTests {

    @Test
    void classifiesLanDockerAndTailscaleInterfacesWithoutRecommendingInfrastructureAdapters() {
        NetworkInterfaceService service = new NetworkInterfaceService(() -> List.of(
                snapshot("lo", "Loopback", true, true, List.of(address("127.0.0.1", 8))),
                snapshot("docker0", "docker0", true, false, List.of(address("172.17.0.1", 16))),
                snapshot("tailscale0", "tailscale0", true, false, List.of(address("100.64.0.5", 10))),
                snapshot("wlan0", "wlan0", true, false, List.of(address("192.168.1.42", 24))),
                snapshot("eth0", "eth0", false, false, List.of(address("192.168.2.12", 24)))));

        var candidates = service.candidates();

        assertThat(candidates).extracting("name").containsExactly("wlan0", "docker0", "tailscale0");
        assertThat(candidates).filteredOn(candidate -> candidate.name().equals("docker0"))
                .singleElement()
                .satisfies(candidate -> {
                    assertThat(candidate.type()).isEqualTo("DOCKER");
                    assertThat(candidate.recommended()).isFalse();
                });
        assertThat(candidates).filteredOn(candidate -> candidate.name().equals("tailscale0"))
                .singleElement()
                .satisfies(candidate -> {
                    assertThat(candidate.type()).isEqualTo("TAILSCALE");
                    assertThat(candidate.recommended()).isFalse();
                });
        assertThat(candidates).filteredOn(candidate -> candidate.name().equals("wlan0"))
                .singleElement()
                .satisfies(candidate -> {
                    assertThat(candidate.type()).isEqualTo("LAN");
                    assertThat(candidate.cidr()).isEqualTo("192.168.1.0/24");
                    assertThat(candidate.recommended()).isTrue();
                });
    }

    private InterfaceSnapshot snapshot(String name, String displayName, boolean up, boolean loopback, List<InterfaceAddressSnapshot> addresses) {
        return new InterfaceSnapshot(name, displayName, up, loopback, false, addresses);
    }

    private InterfaceAddressSnapshot address(String address, int prefixLength) {
        return new InterfaceAddressSnapshot(address, prefixLength);
    }
}
