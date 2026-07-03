package com.projectos.network.discovery.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.projectos.host.ActionResult;
import com.projectos.network.discovery.dto.DeviceClaimRequest;
import com.projectos.network.discovery.dto.NetworkDeviceDetail;
import com.projectos.network.discovery.dto.DeviceRenameRequest;
import com.projectos.network.discovery.model.NetworkDevice;
import com.projectos.network.discovery.repository.NetworkDeviceRepository;
import com.projectos.network.discovery.service.NetworkDeviceActionService;

@RestController
@RequestMapping("/api/network/discovery/devices")
public class NetworkDiscoveryDeviceController {

    private final NetworkDeviceRepository repository;
    private final NetworkDeviceActionService actionService;

    public NetworkDiscoveryDeviceController(NetworkDeviceRepository repository, NetworkDeviceActionService actionService) {
        this.repository = repository;
        this.actionService = actionService;
    }

    @GetMapping
    public List<NetworkDevice> devices(@RequestParam(defaultValue = "false") boolean includeIgnored) {
        return includeIgnored ? repository.findAllIncludingIgnored() : repository.findAll();
    }

    @GetMapping("/{deviceId}")
    public NetworkDeviceDetail device(@PathVariable String deviceId) {
        NetworkDevice device = repository.findById(deviceId)
                .orElseThrow(() -> new IllegalArgumentException("Network device was not found."));
        return new NetworkDeviceDetail(device, repository.identityHintsForDevice(deviceId), repository.observationsForDevice(deviceId));
    }

    @PostMapping("/{deviceId}/claim")
    public ActionResult claim(@PathVariable String deviceId, @RequestBody DeviceClaimRequest request) {
        return actionService.claim(deviceId, request);
    }

    @PostMapping("/{deviceId}/rename")
    public ActionResult rename(@PathVariable String deviceId, @RequestBody DeviceRenameRequest request) {
        return actionService.rename(deviceId, request);
    }

    @PostMapping("/{deviceId}/ignore")
    public ActionResult ignore(@PathVariable String deviceId) {
        return actionService.ignore(deviceId);
    }

    @PostMapping("/{deviceId}/unignore")
    public ActionResult unignore(@PathVariable String deviceId) {
        return actionService.unignore(deviceId);
    }
}
