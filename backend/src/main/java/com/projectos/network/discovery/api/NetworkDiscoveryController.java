package com.projectos.network.discovery.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.projectos.network.discovery.dto.NetworkInterfaceCandidate;
import com.projectos.network.discovery.dto.NetworkScanRequest;
import com.projectos.network.discovery.model.NetworkScanRun;
import com.projectos.network.discovery.service.NetworkInterfaceService;
import com.projectos.network.discovery.service.NetworkScanService;

@RestController
@RequestMapping("/api/network/discovery")
public class NetworkDiscoveryController {

    private final NetworkInterfaceService interfaceService;
    private final NetworkScanService scanService;

    public NetworkDiscoveryController(NetworkInterfaceService interfaceService, NetworkScanService scanService) {
        this.interfaceService = interfaceService;
        this.scanService = scanService;
    }

    @GetMapping("/interfaces")
    public List<NetworkInterfaceCandidate> interfaces() {
        return interfaceService.candidates();
    }

    @PostMapping("/scans")
    public NetworkScanRun startScan(@RequestBody NetworkScanRequest request) {
        return scanService.start(request);
    }

    @GetMapping("/scans")
    public List<NetworkScanRun> scans() {
        return scanService.list();
    }

    @GetMapping("/scans/{scanRunId}")
    public NetworkScanRun scan(@PathVariable String scanRunId) {
        return scanService.get(scanRunId);
    }
}
