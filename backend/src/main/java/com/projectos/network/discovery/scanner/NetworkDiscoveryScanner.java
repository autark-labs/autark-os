package com.projectos.network.discovery.scanner;

import java.util.List;

import com.projectos.network.discovery.model.DeviceObservation;

public interface NetworkDiscoveryScanner {
    String mode();

    List<DeviceObservation> scan(String interfaceName, String subnet);
}
