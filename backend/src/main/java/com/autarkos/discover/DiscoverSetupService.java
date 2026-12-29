package com.autarkos.discover;

import com.autarkos.marketplace.install.InstallCustomizationResolver;
import com.autarkos.system.ProjectSettings;
import com.autarkos.system.ProjectSettingsService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.catalog.CatalogPolicy;

import org.springframework.stereotype.Service;

@Service
public class DiscoverSetupService {

    private final DiscoverSetupRepository setupRepository;
    private final ProjectSettingsService projectSettings;

    public DiscoverSetupService(DiscoverSetupRepository setupRepository, ProjectSettingsService projectSettings) {
        this.setupRepository = setupRepository;
        this.projectSettings = projectSettings;
    }

    public DiscoverSetupModels.DiscoverSetupSchema schema(ApplicationManifest manifest, CatalogPolicy policy) {
        var schema = schema(manifest);
        if (!policy.externalRecipe()) return schema;
        return new DiscoverSetupModels.DiscoverSetupSchema(manifest.id(), schema.version(), schema.inputs().stream()
                .map(input -> switch (input.id()) {
                    case "accessMode" -> fixedChoice(input, "local_only", "This server only", "The dashboard stays on this server.");
                    case "storageMode" -> fixedChoice(input, "autark_os_default", "Managed storage", "Only declared app folders persist after removal.");
                    case "backupPolicy" -> fixedChoice(input, "disabled", "Independent backups required", "Backup and restore are untested.");
                    default -> input;
                }).toList());
    }

    private DiscoverSetupModels.DiscoverSetupInput fixedChoice(DiscoverSetupModels.DiscoverSetupInput input,
            String value, String label, String description) {
        return new DiscoverSetupModels.DiscoverSetupInput(input.id(), input.label(), input.type(), input.tier(),
                true, value, description, List.of(option(value, label, description, true, false)), Map.of());
    }

    public DiscoverSetupModels.DiscoverSetupSchema schema(ApplicationManifest manifest) {
        List<DiscoverSetupModels.DiscoverSetupInput> inputs = new ArrayList<>();
        inputs.add(new DiscoverSetupModels.DiscoverSetupInput(
                "displayName",
                "App name",
                "text",
                "required",
                true,
                manifest.name(),
                "This is the friendly name Autark-OS shows in My Apps and Home.",
                List.of(),
                Map.of()));
        inputs.add(new DiscoverSetupModels.DiscoverSetupInput(
                "accessMode",
                "Access",
                "choice",
                "recommended",
                true,
                defaultAccessChoice(manifest),
                "Choose where the app can be opened from. Private access means trusted Tailscale devices can open the app away from home.",
                accessOptions(manifest),
                Map.of()));
        inputs.add(new DiscoverSetupModels.DiscoverSetupInput(
                "storageMode",
                "Storage",
                "choice",
                "recommended",
                true,
                "autark_os_default",
                "Autark-OS managed storage keeps app files in a predictable folder so backups, restores, and cleanup work safely.",
                storageOptions(),
                Map.of()));
        inputs.add(new DiscoverSetupModels.DiscoverSetupInput(
                "backupPolicy",
                "Backups",
                "choice",
                "recommended",
                true,
                settings().automaticBackupsEnabled() ? "enabled_first_checkpoint" : "disabled",
                "Routine backups use the appliance-wide " + settings().backupFrequency() + " schedule. Manual backups remain available when routine participation is off.",
                backupOptions(),
                Map.of()));
        inputs.addAll(appSpecificInputs(manifest));
        inputs.add(new DiscoverSetupModels.DiscoverSetupInput(
                "localBrowserPort",
                "Local browser port",
                "number-or-auto",
                "advanced",
                false,
                "auto",
                "Leave this on Auto unless another service already uses the suggested port.",
                List.of(),
                Map.of()));
        return new DiscoverSetupModels.DiscoverSetupSchema(manifest.id(), 1, inputs);
    }

    public DiscoverSetupModels.DiscoverSetupAnswers defaults(ApplicationManifest manifest) {
        return defaults(schema(manifest));
    }

    private DiscoverSetupModels.DiscoverSetupAnswers defaults(DiscoverSetupModels.DiscoverSetupSchema schema) {
        return new DiscoverSetupModels.DiscoverSetupAnswers(schema.inputs().stream()
                .collect(java.util.stream.Collectors.toMap(
                        DiscoverSetupModels.DiscoverSetupInput::id,
                        input -> input.defaultValue() == null ? "" : input.defaultValue(),
                        (left, right) -> right,
                        java.util.LinkedHashMap::new)));
    }

    public DiscoverSetupModels.DiscoverSetupAnswers mergedAnswers(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswersRequest request, CatalogPolicy policy) {
        java.util.LinkedHashMap<String, Object> values = new java.util.LinkedHashMap<>(defaults(schema(manifest, policy)).values());
        var submitted = request == null ? Map.<String, Object>of() : request.setupAnswers().values();
        if (policy.externalRecipe() && !values.keySet().containsAll(submitted.keySet())) {
            throw new IllegalArgumentException("Unsupported recipe settings.");
        }
        values.putAll(submitted);
        return new DiscoverSetupModels.DiscoverSetupAnswers(values);
    }

    public void persist(String appId, String catalogAppId, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        setupRepository.save(appId, catalogAppId, answers);
    }

    ProjectSettings settings() {
        return projectSettings.current();
    }

    private List<DiscoverSetupModels.DiscoverSetupInput> appSpecificInputs(ApplicationManifest manifest) {
        return switch (manifest.id()) {
            case "grafana" -> List.of(new DiscoverSetupModels.DiscoverSetupInput(
                    "grafanaDataSource",
                    "Dashboard source",
                    "choice",
                    "app_specific",
                    true,
                    "start_empty",
                    "Grafana needs a data source before dashboards show useful information. You can start empty and add one later.",
                    List.of(
                            option("start_empty", "Start empty", "Open Grafana with no preselected data source.", true, false),
                            option("prometheus_if_installed", "Connect Prometheus if installed", "Prepare a Prometheus data-source suggestion when Prometheus is installed.", false, false),
                            option("later", "Add data source later", "Install Grafana now and connect a data source from inside Grafana.", false, false)),
                    Map.of()));
            case "jellyfin" -> List.of(
                    new DiscoverSetupModels.DiscoverSetupInput(
                            "jellyfinMediaFolder",
                            "Media folder",
                            "choice",
                            "app_specific",
                            true,
                            "create_new",
                            "Jellyfin needs a folder where your movies, shows, music, or home videos live.",
                            List.of(
                                    option("create_new", "Create a new media folder", "Autark-OS prepares an empty folder for Jellyfin.", true, false),
                                    option("later", "Choose later", "Install Jellyfin first and add libraries later.", false, false)),
                            Map.of()));
            case "pi-hole" -> List.of(
                    new DiscoverSetupModels.DiscoverSetupInput(
                            "piholeDnsProvider",
                            "Upstream DNS provider",
                            "choice",
                            "app_specific",
                            true,
                            "cloudflare",
                            "Upstream DNS is where Pi-hole sends requests after filtering ads and trackers.",
                            List.of(
                                    option("cloudflare", "Cloudflare", "Use 1.1.1.1 and 1.0.0.1.", true, false),
                                    option("quad9", "Quad9", "Use 9.9.9.9 and 149.112.112.112.", false, false),
                                    option("google", "Google", "Use 8.8.8.8 and 8.8.4.4.", false, false),
                                    option("custom", "Custom provider", "Enter your own upstream DNS servers.", false, false)),
                            Map.of()),
                    new DiscoverSetupModels.DiscoverSetupInput(
                            "piholeCustomDns",
                            "Custom DNS servers",
                            "text",
                            "app_specific",
                            true,
                            "",
                            "Separate multiple DNS server IP addresses with commas.",
                            List.of(),
                            Map.of("piholeDnsProvider", "custom")));
            default -> List.of();
        };
    }

    private List<DiscoverSetupModels.DiscoverSetupOption> accessOptions(ApplicationManifest manifest) {
        if (manifest.usage().privateHttpsRequired()) {
            return List.of(option("private_only", "Private HTTPS", "This app requires a private HTTPS link through Tailscale.", true, false));
        }
        if (manifest.access().privateDashboard()) {
            return List.of(
                    option("private_only", "Private devices", "Open the dashboard through Tailscale or on this server.", true, false),
                    option("local_only", "This server only", "Open the dashboard only on this server.", false, false));
        }
        String recommended = defaultAccessChoice(manifest);
        List<DiscoverSetupModels.DiscoverSetupOption> choices = new ArrayList<>();
        if (!manifest.runtime().network().equalsIgnoreCase("host")) {
            choices.add(option("private_only", "Private devices", "Open the dashboard through Tailscale or on this server. The home network dashboard port stays closed.", recommended.equals("private_only"), false));
        }
        choices.add(option("private_lan", "Private + home network", "Available on your home network and to trusted Tailscale devices.", recommended.equals("private_lan"), false));
        choices.add(option("lan_only", "Home network only", "Available only to devices on your home network.", recommended.equals("lan_only"), false));
        if (!manifest.runtime().network().equalsIgnoreCase("host")) {
            choices.add(option("local_only", "This server only", "Useful for internal tools that should not be exposed.", recommended.equals("local_only"), false));
        }
        return List.copyOf(choices);
    }

    private String defaultAccessChoice(ApplicationManifest manifest) {
        return switch (InstallCustomizationResolver.accessMode(manifest, null)) {
            case "private" -> "private_only";
            case "local-and-private" -> "private_lan";
            case "network" -> "lan_only";
            default -> "local_only";
        };
    }

    private List<DiscoverSetupModels.DiscoverSetupOption> storageOptions() {
        return List.of(
                option("autark_os_default", "Autark-OS managed storage", "Use the default managed app folders.", true, false));
    }

    private List<DiscoverSetupModels.DiscoverSetupOption> backupOptions() {
        return List.of(
                option("enabled_first_checkpoint", "Include in routine backups and recommend a first restore point", "Temporarily stop the app during routine backups, then resume it if it was running.", true, false),
                option("enabled_no_checkpoint", "Include in routine backups", "Use the shared schedule. A manual restore point can also be created after install.", false, false),
                option("disabled", "Exclude from routine backups", "Manual backups and required safety checkpoints remain available.", false, true));
    }

    private DiscoverSetupModels.DiscoverSetupOption option(String value, String label, String description, boolean recommended, boolean advanced) {
        return new DiscoverSetupModels.DiscoverSetupOption(value, label, description, recommended, advanced);
    }
}
