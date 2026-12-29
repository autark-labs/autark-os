package com.autarkos.marketplace.model;

import java.util.List;

public record RuntimeManifest(
        String containerName,
        String composeProject,
        String image,
        String network,
        String runtimeRoot,
        List<String> ports,
        List<String> volumes,
        List<String> environment,
        List<String> labels,
        List<String> backupPaths,
        String backupStrategy,
        int backupContractVersion,
        boolean privileged,
        List<RuntimeProvisionedFile> provisionedFiles,
        List<RuntimeServiceManifest> services,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        List<String> generatedSecrets) {

    public RuntimeManifest(String containerName, String composeProject, String image, String network,
            String runtimeRoot, List<String> ports, List<String> volumes, List<String> environment,
            List<String> labels, List<String> backupPaths, String backupStrategy, int backupContractVersion,
            boolean privileged, List<RuntimeProvisionedFile> provisionedFiles, List<RuntimeServiceManifest> services) {
        this(containerName, composeProject, image, network, runtimeRoot, ports, volumes, environment, labels,
                backupPaths, backupStrategy, backupContractVersion, privileged, provisionedFiles, services, List.of());
    }

    public RuntimeManifest(
            String containerName,
            String composeProject,
            String image,
            String network,
            String runtimeRoot,
            List<String> ports,
            List<String> volumes,
            List<String> environment,
            List<String> labels,
            List<String> backupPaths,
            boolean privileged) {
        this(containerName, composeProject, image, network, runtimeRoot, ports, volumes, environment, labels, backupPaths, "cold_file", 1, privileged, List.of(), List.of());
    }

    public boolean multiService() {
        return services != null && !services.isEmpty();
    }
}
