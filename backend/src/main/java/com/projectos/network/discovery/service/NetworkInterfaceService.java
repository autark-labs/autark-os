package com.projectos.network.discovery.service;

import java.net.Inet4Address;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import com.projectos.network.discovery.dto.NetworkInterfaceCandidate;
import com.projectos.network.discovery.model.InterfaceAddressSnapshot;
import com.projectos.network.discovery.model.InterfaceSnapshot;

@Service
public class NetworkInterfaceService {

    private final Supplier<List<InterfaceSnapshot>> interfaceSupplier;

    public NetworkInterfaceService() {
        this(NetworkInterfaceService::systemInterfaces);
    }

    public NetworkInterfaceService(Supplier<List<InterfaceSnapshot>> interfaceSupplier) {
        this.interfaceSupplier = interfaceSupplier;
    }

    public List<NetworkInterfaceCandidate> candidates() {
        List<NetworkInterfaceCandidate> candidates = interfaceSupplier.get().stream()
                .filter(snapshot -> snapshot.up() && !snapshot.loopback())
                .flatMap(snapshot -> snapshot.addresses().stream()
                        .filter(address -> address.ipv4Address() != null && !address.ipv4Address().isBlank())
                        .map(address -> candidate(snapshot, address)))
                .sorted(candidateComparator())
                .toList();
        String recommendedName = candidates.stream()
                .filter(candidate -> "LAN".equals(candidate.type()))
                .map(NetworkInterfaceCandidate::name)
                .findFirst()
                .orElse("");
        return candidates.stream()
                .map(candidate -> new NetworkInterfaceCandidate(
                        candidate.name(),
                        candidate.displayName(),
                        candidate.ipv4Address(),
                        candidate.cidr(),
                        candidate.type(),
                        candidate.name().equals(recommendedName)))
                .toList();
    }

    private NetworkInterfaceCandidate candidate(InterfaceSnapshot snapshot, InterfaceAddressSnapshot address) {
        String type = type(snapshot);
        return new NetworkInterfaceCandidate(
                snapshot.name(),
                snapshot.displayName() == null || snapshot.displayName().isBlank() ? snapshot.name() : snapshot.displayName(),
                address.ipv4Address(),
                cidr(address.ipv4Address(), address.prefixLength()),
                type,
                false);
    }

    private String type(InterfaceSnapshot snapshot) {
        String name = snapshot.name() == null ? "" : snapshot.name().toLowerCase(Locale.ROOT);
        if (name.startsWith("docker") || name.startsWith("br-") || name.startsWith("veth") || name.startsWith("virbr")) {
            return "DOCKER";
        }
        if (name.startsWith("tailscale") || name.startsWith("ts")) {
            return "TAILSCALE";
        }
        if (snapshot.virtual()) {
            return "VIRTUAL";
        }
        return "LAN";
    }

    private Comparator<NetworkInterfaceCandidate> candidateComparator() {
        return Comparator
                .comparingInt((NetworkInterfaceCandidate candidate) -> switch (candidate.type()) {
                    case "LAN" -> 0;
                    case "DOCKER" -> 1;
                    case "TAILSCALE" -> 2;
                    default -> 3;
                })
                .thenComparing(NetworkInterfaceCandidate::name);
    }

    private String cidr(String address, int prefixLength) {
        int ipv4 = ipv4ToInt(address);
        int mask = prefixLength == 0 ? 0 : (int) (0xffffffffL << (32 - prefixLength));
        return intToIpv4(ipv4 & mask) + "/" + prefixLength;
    }

    private int ipv4ToInt(String address) {
        String[] parts = address.split("\\.");
        if (parts.length != 4) {
            throw new IllegalArgumentException("Invalid IPv4 address.");
        }
        int value = 0;
        for (String part : parts) {
            value = (value << 8) | Integer.parseInt(part);
        }
        return value;
    }

    private String intToIpv4(int value) {
        return String.format(
                Locale.ROOT,
                "%d.%d.%d.%d",
                (value >>> 24) & 0xff,
                (value >>> 16) & 0xff,
                (value >>> 8) & 0xff,
                value & 0xff);
    }

    private static List<InterfaceSnapshot> systemInterfaces() {
        List<InterfaceSnapshot> snapshots = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                snapshots.add(snapshot(networkInterface));
            }
            return snapshots;
        } catch (SocketException exception) {
            return List.of();
        }
    }

    private static InterfaceSnapshot snapshot(NetworkInterface networkInterface) throws SocketException {
        List<InterfaceAddressSnapshot> addresses = networkInterface.getInterfaceAddresses().stream()
                .filter(address -> address.getAddress() instanceof Inet4Address)
                .map(NetworkInterfaceService::addressSnapshot)
                .toList();
        return new InterfaceSnapshot(
                networkInterface.getName(),
                networkInterface.getDisplayName(),
                networkInterface.isUp(),
                networkInterface.isLoopback(),
                networkInterface.isVirtual(),
                addresses);
    }

    private static InterfaceAddressSnapshot addressSnapshot(InterfaceAddress address) {
        return new InterfaceAddressSnapshot(address.getAddress().getHostAddress(), address.getNetworkPrefixLength());
    }
}
