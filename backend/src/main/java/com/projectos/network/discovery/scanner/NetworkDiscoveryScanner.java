package com.projectos.network.discovery.scanner;

import java.util.List;

import com.projectos.network.discovery.model.NetworkScanContext;
import com.projectos.network.discovery.model.NetworkObservationFinding;

public interface NetworkDiscoveryScanner {
    String mode();

    List<NetworkObservationFinding> scan(String interfaceName, String subnet);

    default List<NetworkObservationFinding> scan(NetworkScanContext context) {
        return scan(context.interfaceName(), context.subnet());
    }
}
