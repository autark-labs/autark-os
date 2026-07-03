package com.projectos.network.discovery.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.projectos.network.discovery.dto.NetworkDeviceDetail;
import com.projectos.network.discovery.model.NetworkDevice;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;

@RestController
@RequestMapping("/api/network/discovery/devices")
public class NetworkDiscoveryDeviceController {

    private final NetworkDeviceRepository repository;

    public NetworkDiscoveryDeviceController(NetworkDeviceRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<NetworkDevice> devices() {
        return repository.findAll();
    }

    @GetMapping("/{deviceId}")
    public NetworkDeviceDetail device(@PathVariable String deviceId) {
        NetworkDevice device = repository.findById(deviceId)
                .orElseThrow(() -> new IllegalArgumentException("Network device was not found."));
        return new NetworkDeviceDetail(device, repository.identityHintsForDevice(deviceId), repository.observationsForDevice(deviceId));
    }
}
