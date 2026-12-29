package com.autarkos.marketplace.install;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.autarkos.marketplace.install.models.RuntimeModels;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.model.RuntimeServiceManifest;
import com.autarkos.marketplace.runtime.RuntimeLayout;

@Component
public class ComposeRenderer {

    private final RuntimeLayout runtimeLayout;
    private final DockerOwnershipService dockerOwnershipService;

    @Autowired
    public ComposeRenderer(RuntimeLayout runtimeLayout, DockerOwnershipService dockerOwnershipService) {
        this.runtimeLayout = runtimeLayout;
        this.dockerOwnershipService = dockerOwnershipService;
    }

    public ComposeRenderer(RuntimeLayout runtimeLayout) {
        this.runtimeLayout = runtimeLayout;
        this.dockerOwnershipService = null;
    }

    public Path render(ApplicationManifest manifest, Path appRoot) {
        String mode = InstallCustomizationResolver.accessMode(manifest, null);
        var configuration = new RuntimeModels.ResolvedRuntimeConfiguration(manifest.runtime().ports(), Map.of(),
                manifest.accessUrl(), null, Map.of(), Map.of(), mode.contains("private"),
                com.autarkos.marketplace.install.models.InstallModels.BackupPolicy.defaults(), mode);
        return render(manifest, appRoot, configuration);
    }

    /** A port edit must not regenerate ownership, storage or other app settings. */
    public void updatePorts(Path composePath, ApplicationManifest manifest, RuntimeModels.ResolvedRuntimeConfiguration configuration) {
        var yaml = new org.yaml.snakeyaml.Yaml(new org.yaml.snakeyaml.constructor.SafeConstructor(new org.yaml.snakeyaml.LoaderOptions()));
        try {
            Object document = yaml.load(Files.readString(composePath));
            if (!(document instanceof Map<?, ?> root) || !(root.get("services") instanceof Map<?, ?> services)) {
                throw new InstallationException("The existing app configuration cannot be read safely.");
            }
            Map<Object, Object> updatedServices = new LinkedHashMap<>(services);
            for (var entry : configuration.servicePorts().entrySet()) {
                if (!(services.get(entry.getKey()) instanceof Map<?, ?> service)) {
                    throw new InstallationException("The app service is missing from its existing Compose configuration.");
                }
                Map<Object, Object> updatedService = new LinkedHashMap<>(service);
                updatedService.put("ports", scopedPorts(manifest, entry.getValue(), configuration.accessMode()));
                if ("homepage".equals(manifest.id())) {
                    Object environment = service.get("environment");
                    if (environment instanceof Map<?, ?> values) {
                        var updatedValues = new LinkedHashMap<Object, Object>(values);
                        updatedValues.put("HOMEPAGE_ALLOWED_HOSTS", homepageHosts(configuration));
                        updatedService.put("environment", updatedValues);
                    } else if (environment == null || environment instanceof List<?>) {
                        var entries = environment instanceof List<?> list ? list : List.of();
                        updatedService.put("environment", homepageEnvironment(entries, configuration));
                    } else {
                        throw new InstallationException("Cannot safely update Homepage's existing settings.");
                    }
                }
                updatedServices.put(entry.getKey(), updatedService);
            }
            Map<Object, Object> updated = new LinkedHashMap<>(root);
            updated.put("services", updatedServices);
            Files.writeString(composePath, yaml.dump(updated));
        } catch (IOException exception) {
            throw new InstallationException("Unable to update the app's port configuration.", exception);
        }
    }

    public Path render(ApplicationManifest manifest, Path appRoot, RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration) {
        return render(manifest, appRoot, runtimeConfiguration, "", "");
    }

    public Path render(ApplicationManifest manifest, Path appRoot, RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration, String appInstanceId, String composeProject) {
        String compose = composeYaml(manifest, runtimeConfiguration, appInstanceId, composeProject);
        Path composePath = appRoot.resolve("compose.yaml");
        try {
            Files.createDirectories(composePath.getParent());
            InstallFile.publish(composePath, true, temp -> Files.writeString(temp, compose));
            return composePath;
        } catch (IOException exception) {
            throw new InstallationException("Unable to render Compose file for " + manifest.name(), exception);
        }
    }

    private String composeYaml(ApplicationManifest manifest, RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration, String appInstanceId, String composeProject) {
        StringBuilder yaml = new StringBuilder();
        yaml.append("services:\n");
        if (manifest.runtime().multiService()) {
            List<RuntimeServiceManifest> services = manifest.runtime().services();
            for (int index = 0; index < services.size(); index++) {
                RuntimeServiceManifest service = services.get(index);
                List<String> servicePorts = servicePorts(runtimeConfiguration, service, index);
                appendService(yaml, manifest, service, servicePorts, runtimeConfiguration, appInstanceId, composeProject);
            }
        } else {
            appendLegacyService(yaml, manifest, runtimeConfiguration, appInstanceId, composeProject);
        }
        if (!manifest.runtime().network().equalsIgnoreCase("host")) {
            yaml.append("networks:\n");
            yaml.append("  ").append(manifest.runtime().network()).append(":\n");
            yaml.append("    name: ").append(manifest.runtime().network()).append("\n");
        }
        return yaml.toString();
    }

    private void appendLegacyService(StringBuilder yaml, ApplicationManifest manifest, RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration, String appInstanceId, String composeProject) {
        yaml.append("  ").append(manifest.runtime().containerName()).append(":\n");
        yaml.append("    image: ").append(manifest.runtime().image()).append("\n");
        yaml.append("    container_name: ").append(containerName(manifest, composeProject)).append("\n");
        yaml.append("    restart: unless-stopped\n");
        appendNetwork(yaml, manifest);
        appendPorts(yaml, manifest, runtimeConfiguration.ports(), runtimeConfiguration.accessMode());
        appendVolumes(yaml, manifest, manifest.runtime().volumes(), runtimeConfiguration);
        if (manifest.externalRecipe() && !manifest.runtime().generatedSecrets().isEmpty()) {
            yaml.append("    env_file: ./").append(GeneratedAppSecrets.FILE).append("\n");
        }
        var environment = manifest.runtime().environment();
        appendEnvironment(yaml, "homepage".equals(manifest.id())
                ? homepageEnvironment(environment, runtimeConfiguration) : environment);
        appendLabels(yaml, labels(manifest, manifest.runtime().labels(), appInstanceId, composeProject));
    }

    private void appendService(StringBuilder yaml, ApplicationManifest manifest, RuntimeServiceManifest service, List<String> servicePorts, RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration, String appInstanceId, String composeProject) {
        yaml.append("  ").append(service.name()).append(":\n");
        yaml.append("    image: ").append(service.image()).append("\n");
        yaml.append("    container_name: ").append(containerName(service, composeProject)).append("\n");
        yaml.append("    restart: unless-stopped\n");
        appendNetwork(yaml, manifest);
        if (!service.dependsOn().isEmpty()) {
            yaml.append("    depends_on:\n");
            for (String dependency : service.dependsOn()) {
                yaml.append("      - ").append(dependency).append("\n");
            }
        }
        appendPorts(yaml, manifest, servicePorts, runtimeConfiguration.accessMode());
        appendVolumes(yaml, manifest, service.volumes(), runtimeConfiguration);
        appendEnvironment(yaml, service.environment());
        appendLabels(yaml, labels(manifest, serviceLabels(manifest, service), appInstanceId, composeProject));
    }

    private List<String> servicePorts(RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration, RuntimeServiceManifest service, int serviceIndex) {
        List<String> ports = runtimeConfiguration.portsFor(service.name());
        if (!ports.isEmpty() || !runtimeConfiguration.servicePorts().isEmpty()) {
            return ports;
        }
        return serviceIndex == 0 ? runtimeConfiguration.ports() : List.of();
    }

    private void appendNetwork(StringBuilder yaml, ApplicationManifest manifest) {
        if (!manifest.runtime().network().equalsIgnoreCase("host")) {
            yaml.append("    networks:\n");
            yaml.append("      - ").append(manifest.runtime().network()).append("\n");
        } else {
            yaml.append("    network_mode: host\n");
        }
    }

    private void appendPorts(StringBuilder yaml, ApplicationManifest manifest, List<String> ports, String accessMode) {
        if (!ports.isEmpty() && !manifest.runtime().network().equalsIgnoreCase("host")) {
            yaml.append("    ports:\n");
            for (String port : scopedPorts(manifest, ports, accessMode)) {
                yaml.append("      - \"").append(port).append("\"\n");
            }
        }
    }

    private void appendVolumes(StringBuilder yaml, ApplicationManifest manifest, List<String> volumes, RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration) {
        if (!volumes.isEmpty()) {
            yaml.append("    volumes:\n");
            for (String volume : volumes) {
                yaml.append("      - \"").append(rewriteVolume(manifest, volume, runtimeConfiguration)).append("\"\n");
            }
        }
    }

    // Homepage serves its shell even when it rejects the Host on every data request.
    // Allow only the resolved dashboard and the local addresses used by host checks.
    private static String homepageHosts(RuntimeModels.ResolvedRuntimeConfiguration configuration) {
        URI url = URI.create(configuration.accessUrl());
        if (url.getHost() == null || url.getPort() < 1) {
            throw new InstallationException("Check the address and port for Homepage.");
        }
        String port = ":" + url.getPort();
        var hosts = new java.util.LinkedHashSet<>(List.of("localhost" + port, "127.0.0.1" + port));
        if ("network".equals(configuration.accessMode()) || "local-and-private".equals(configuration.accessMode())) {
            hosts.add(url.getHost() + port);
        }
        return String.join(",", hosts);
    }

    private static List<String> homepageEnvironment(List<?> previous, RuntimeModels.ResolvedRuntimeConfiguration configuration) {
        var result = new ArrayList<String>();
        for (Object entry : previous) {
            if (!(entry instanceof String value)) throw new InstallationException("Check Homepage's environment settings.");
            if (!value.startsWith("HOMEPAGE_ALLOWED_HOSTS=")) result.add(value);
        }
        result.add("HOMEPAGE_ALLOWED_HOSTS=" + homepageHosts(configuration));
        return result;
    }

    private void appendEnvironment(StringBuilder yaml, List<String> environmentEntries) {
        if (!environmentEntries.isEmpty()) {
            yaml.append("    environment:\n");
            for (String environment : environmentEntries) {
                yaml.append("      - \"").append(escape(environment)).append("\"\n");
            }
        }
    }

    private void appendLabels(StringBuilder yaml, List<String> labels) {
        if (!labels.isEmpty()) {
            yaml.append("    labels:\n");
            for (String label : labels) {
                yaml.append("      - \"").append(escape(label)).append("\"\n");
            }
        }
    }

    private List<String> serviceLabels(ApplicationManifest manifest, RuntimeServiceManifest service) {
        List<String> labels = new ArrayList<>(manifest.runtime().labels());
        labels.addAll(service.labels());
        return labels.stream().distinct().toList();
    }

    private List<String> labels(ApplicationManifest manifest, List<String> manifestLabels, String appInstanceId, String composeProject) {
        if (dockerOwnershipService == null || appInstanceId == null || appInstanceId.isBlank() || composeProject == null || composeProject.isBlank()) {
            return manifestLabels.stream().distinct().toList();
        }
        Map<String, String> merged = new LinkedHashMap<>();
        List<String> passthrough = new ArrayList<>();
        for (String label : manifestLabels) {
            int separator = label.indexOf('=');
            if (separator <= 0) {
                passthrough.add(label);
                continue;
            }
            String key = label.substring(0, separator);
            String value = label.substring(separator + 1);
            if (!key.startsWith("autark-os.")) {
                merged.put(key, value);
            }
        }
        merged.putAll(dockerOwnershipService.labels(manifest.id(), appInstanceId, composeProject));
        List<String> rendered = new ArrayList<>(passthrough);
        rendered.addAll(merged.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).toList());
        return rendered.stream().distinct().toList();
    }

    private String containerName(ApplicationManifest manifest, String composeProject) {
        if (dockerOwnershipService == null || composeProject == null || composeProject.isBlank()) {
            return "autark-os-" + manifest.id();
        }
        return composeProject;
    }

    private String containerName(RuntimeServiceManifest service, String composeProject) {
        if (dockerOwnershipService == null || composeProject == null || composeProject.isBlank()) {
            return service.containerName();
        }
        return composeProject + "_" + service.name();
    }

    private String rewriteVolume(ApplicationManifest manifest, String volume, RuntimeModels.ResolvedRuntimeConfiguration runtimeConfiguration) {
        String[] parts = volume.split(":", 2);
        if (parts.length != 2) {
            return volume;
        }
        String hostPath = parts[0];
        String containerPath = parts[1];
        if (!hostPath.startsWith(manifest.runtime().runtimeRoot())) {
            return volume;
        }
        String relative = hostPath.replace(manifest.runtime().runtimeRoot(), "");
        while (relative.startsWith("/")) {
            relative = relative.substring(1);
        }
        if (runtimeConfiguration.storageHostPaths().containsKey(relative)) {
            return runtimeConfiguration.storageHostPaths().get(relative) + ":" + containerPath;
        }
        relative = runtimeConfiguration.storageSubfolders().getOrDefault(relative, relative);
        return runtimeLayout.appPath(manifest.id(), relative) + ":" + containerPath;
    }

    public static List<String> scopedPorts(ApplicationManifest manifest, List<String> ports, String mode) {
        return ports.stream().map(port -> rewritePort(manifest, port, mode)).toList();
    }

    private static String rewritePort(ApplicationManifest manifest, String port, String mode) {
        boolean restricted = manifest.access().privateDashboard() || manifest.usage().privateHttpsRequired()
                || "local".equals(mode) || "private".equals(mode);
        if (!restricted || port == null || port.isBlank() || port.startsWith("127.0.0.1:")) {
            return port;
        }
        String containerPort = port.substring(port.lastIndexOf(':') + 1);
        String dashboard = PortAllocator.dashboardTarget(manifest);
        return containerPort.equals(dashboard) ? "127.0.0.1:" + port : port;
    }

    private String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
