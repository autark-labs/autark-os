package com.autarkos.host;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

@Service
public class ObservedServiceService {

    private final ObservedServiceRepository repository;
    private final ObservedServiceScanner scanner;

    public ObservedServiceService(
            ObservedServiceRepository repository,
            ObservedServiceScanner scanner) {
        this.repository = repository;
        this.scanner = scanner;
    }

    public void refresh(DockerInventorySnapshot inventory) {
        Instant now = inventory.capturedAt();
        List<ObservedService> scannedServices = scanner.scan(inventory, now);
        for (ObservedService scanned : scannedServices) {
            ObservedService merged = repository.findServiceBySourceAndFingerprint(scanned.source(), scanned.fingerprint())
                    .map(existing -> merge(existing, scanned))
                    .orElse(scanned);
            repository.upsert(merged);
        }
        List<String> dockerFingerprints = scannedServices.stream()
                .filter(service -> HostModels.ObservedServiceSource.DOCKER.equals(service.source()))
                .map(ObservedService::fingerprint)
                .filter(fingerprint -> fingerprint != null && !fingerprint.isBlank())
                .distinct()
                .toList();
        repository.deleteDockerServicesNotIn(dockerFingerprints);
    }

    public List<ObservedService> observedServices() {
        return repository.findAllServices().stream()
                .filter(this::activeEvidence)
                .toList();
    }

    public List<ObservedService> servicesForCatalogApp(String appId) {
        return observedServices().stream()
                .filter(service -> appId.equals(service.catalogAppId()))
                .filter(ObservedService::catalogIdentityExplicit)
                .toList();
    }

    private ObservedService merge(ObservedService existing, ObservedService scanned) {
        return new ObservedService(
                existing.id(),
                existing.source(),
                existing.fingerprint(),
                scanned.displayName(),
                scanned.url(),
                scanned.accessScope(),
                scanned.catalogAppId(),
                scanned.catalogMatchConfidence(),
                scanned.ownershipState(),
                scanned.runtimeState(),
                scanned.autarkOsInstanceId(),
                existing.firstSeenAt(),
                scanned.lastSeenAt(),
                scanned.metadataJson());
    }

    private boolean activeEvidence(ObservedService service) {
        return HostModels.ObservedServiceSource.DOCKER.equals(service.source())
                || HostModels.ObservedServiceSource.AUTARK_OS_INSTALL.equals(service.source());
    }
}
