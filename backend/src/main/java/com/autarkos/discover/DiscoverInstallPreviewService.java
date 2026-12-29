package com.autarkos.discover;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.autarkos.marketplace.api.InstallOptionsRequest;
import com.autarkos.marketplace.catalog.CatalogPolicy;
import com.autarkos.marketplace.install.models.InstallModels;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.autarkos.marketplace.plan.InstallPlan;
import com.autarkos.marketplace.plan.InstallPlanService;

@Service
public class DiscoverInstallPreviewService {

    private final InstallPlanService installPlanService;
    private final DiscoverSetupService setupService;

    public DiscoverInstallPreviewService(InstallPlanService installPlanService, DiscoverSetupService setupService) {
        this.installPlanService = installPlanService;
        this.setupService = setupService;
    }

    public DiscoverInstallModels.DiscoverInstallPreview preview(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswersRequest request, CatalogPolicy policy) {
        installPlanService.requireAppDrive();
        DiscoverSetupModels.DiscoverSetupAnswers answers = setupService.mergedAnswers(manifest, request, policy);
        List<DiscoverInstallModels.DiscoverInstallIssue> issues = validate(manifest, answers);
        List<DiscoverInstallModels.DiscoverInstallIssue> blockingIssues = issues.stream().filter(issue -> "error".equals(issue.severity())).toList();
        List<DiscoverInstallModels.DiscoverInstallIssue> warnings = new ArrayList<>(issues.stream().filter(issue -> !"error".equals(issue.severity())).toList());
        if (policy.externalRecipe()) {
            if (!"local_only".equals(answers.stringValue("accessMode")) || !"disabled".equals(answers.stringValue("backupPolicy"))) {
                throw new IllegalArgumentException("Recipe installs require server-only access and independent backups.");
            }
            warnings.add(new DiscoverInstallModels.DiscoverInstallIssue("app", "warning", manifest.supportSummary()));
            if (manifest.usesManagedIdentity()) {
                String storage = manifest.runtime().volumes().isEmpty() ? ""
                        : " New app folders use user ID 1000 and group ID 1000. Access from the server also depends on parent folder permissions.";
                warnings.add(new DiscoverInstallModels.DiscoverInstallIssue("app", "warning",
                        "Autark-OS sets " + String.join(", ", manifest.runtime().environment()) + "." + storage));
            }
            if (!manifest.runtime().generatedSecrets().isEmpty()) {
                warnings.add(new DiscoverInstallModels.DiscoverInstallIssue("app", "warning",
                        "Autark-OS generates and keeps these app secrets on removal. Back them up with the app data. "
                                + String.join(", ", manifest.runtime().generatedSecrets())));
            }
        } else if ("disabled".equals(answers.stringValue("backupPolicy"))) {
            warnings.add(new DiscoverInstallModels.DiscoverInstallIssue("backupPolicy", "warning", manifest.name() + " will be excluded from routine backups. Manual backups remain available."));
        }
        InstallOptionsRequest options = installOptions(manifest, answers);
        InstallPlan technicalPlan = installPlanService.generatePlan(manifest, blockingIssues.isEmpty() ? options
                : policy.externalRecipe() ? installOptions(manifest, setupService.mergedAnswers(manifest, null, policy))
                : InstallOptionsRequest.defaults());
        policy.requirePlan(manifest, technicalPlan);
        return new DiscoverInstallModels.DiscoverInstallPreview(
                blockingIssues.isEmpty(),
                blockingIssues,
                warnings,
                sections(manifest, answers, policy),
                technicalPlan,
                options,
                blockingIssues.isEmpty() ? InstallRevision.issue(manifest, answers, technicalPlan, policy) : null, policy);
    }

    public InstallOptionsRequest installOptions(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        Integer hostPort = hostPort(answers.value("localBrowserPort"));
        String mode = switch (answers.stringValue("accessMode")) {
            case "local_only" -> "local";
            case "private_only" -> "private";
            case "private_lan" -> "local-and-private";
            case "lan_only" -> "network";
            default -> throw new com.autarkos.marketplace.install.InstallationException("Choose a supported app access mode.");
        };
        boolean tailscale = mode.equals("private") || mode.equals("local-and-private");
        boolean backupEnabled = !"disabled".equals(answers.stringValue("backupPolicy"));
        return new InstallOptionsRequest(
                new InstallOptionsRequest.PortOptions(hostPort),
                new InstallOptionsRequest.AccessOptions(tailscale, mode),
                new InstallOptionsRequest.StorageOptions(storageSubfolders(manifest, answers), Map.of()),
                new InstallOptionsRequest.BackupOptions(backupEnabled, setupService.settings().backupFrequency(), setupService.settings().backupRetentionDays()));
    }

    public List<DiscoverInstallModels.DiscoverInstallIssue> validate(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        List<DiscoverInstallModels.DiscoverInstallIssue> issues = new ArrayList<>();
        if (answers.stringValue("displayName").isBlank()) {
            issues.add(error("displayName", "Give this app a name before installing it."));
        }
        Object port = answers.value("localBrowserPort");
        if (port != null && !"".equals(String.valueOf(port).trim()) && !"auto".equals(String.valueOf(port).trim())) {
            Integer numericPort = hostPort(port);
            if (numericPort == null || numericPort < 1 || numericPort > 65535) {
                issues.add(error("localBrowserPort", "Use Auto or a port from 1 to 65535."));
            }
        }
        if (manifest.usage().privateHttpsRequired() && !"private_only".equals(answers.stringValue("accessMode"))) {
            issues.add(error("accessMode", manifest.name() + " requires private HTTPS access. Choose Private HTTPS."));
        }
        if (!"autark_os_default".equals(answers.stringValue("storageMode"))) {
            issues.add(error("storageMode", "This installation uses Autark-OS managed storage. Existing folders cannot be connected here."));
        }
        if ("jellyfin".equals(manifest.id()) && ("existing_folder".equals(answers.stringValue("jellyfinMediaFolder"))
                || !answers.stringValue("jellyfinExistingMediaPath").isBlank())) {
            issues.add(error("jellyfinMediaFolder", "Choose a managed media folder. Existing folders cannot be connected by this installation."));
        }
        if ("pi-hole".equals(manifest.id()) && "custom".equals(answers.stringValue("piholeDnsProvider")) && !validDnsList(answers.stringValue("piholeCustomDns"))) {
            issues.add(error("piholeCustomDns", "Enter one or more DNS server IP addresses, separated by commas."));
        }
        return issues;
    }

    private List<DiscoverInstallModels.DiscoverInstallPreviewSection> sections(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers, CatalogPolicy policy) {
        return List.of(
                new DiscoverInstallModels.DiscoverInstallPreviewSection("create", "Create", policy.externalRecipe()
                        ? List.of(item("Install " + manifest.name() + " on this server.", manifest.runtime().volumes().isEmpty()
                                ? "No persistent data folders declared. Export any data you need before removal."
                                : "Managed folders kept on removal: " + String.join(", ", manifest.runtime().backupPaths()), "default"))
                        : createItems(manifest, answers)),
                new DiscoverInstallModels.DiscoverInstallPreviewSection("connect", "Connect", connectItems(answers)),
                new DiscoverInstallModels.DiscoverInstallPreviewSection("protect", "Protect", policy.externalRecipe()
                        ? List.of(item("Keep independent backups.", "Backup and restore are untested. Removal discards data stored only inside the container.", "warning"))
                        : protectItems(manifest, answers)),
                new DiscoverInstallModels.DiscoverInstallPreviewSection("check", "Check", checkItems(manifest, answers)),
                new DiscoverInstallModels.DiscoverInstallPreviewSection("afterInstall", "After install", policy.externalRecipe()
                        ? List.of(item("Follow the upstream setup guide.", manifest.documentationUrl(), "default"))
                        : afterInstallItems(manifest, answers)));
    }

    private List<DiscoverInstallModels.DiscoverInstallPreviewItem> createItems(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        List<DiscoverInstallModels.DiscoverInstallPreviewItem> items = new ArrayList<>();
        items.add(item("Create " + answers.stringValue("displayName") + " as a managed Autark-OS app.", null, "default"));
        items.add(item("Create managed folders for app data.", "Autark-OS uses predictable app folders for recovery and cleanup.", "default"));
        if ("jellyfin".equals(manifest.id())) {
            if ("create_new".equals(answers.stringValue("jellyfinMediaFolder"))) {
                items.add(item("Create an empty media folder for Jellyfin.", null, "default"));
            }
        }
        return items;
    }

    private List<DiscoverInstallModels.DiscoverInstallPreviewItem> connectItems(DiscoverSetupModels.DiscoverSetupAnswers answers) {
        return switch (answers.stringValue("accessMode")) {
            case "private_only" -> List.of(item("Keep the dashboard on this server and request a private Tailscale link.", "Only apps with declared peer ports also provide peer access on the home network.", "default"));
            case "private_lan" -> List.of(item("Create a home network link and request private Tailscale access.", null, "default"));
            case "local_only" -> List.of(item("Keep the dashboard limited to this server.", "Other devices cannot open this dashboard without private access. App peer ports, where declared, remain on the home network.", "warning"));
            default -> List.of(item("Create a home network link for devices on your LAN.", null, "default"));
        };
    }

    private List<DiscoverInstallModels.DiscoverInstallPreviewItem> protectItems(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        if ("disabled".equals(answers.stringValue("backupPolicy"))) {
            return List.of(item("Exclude " + manifest.name() + " from routine backups.", "Manual backups and required safety checkpoints remain available.", "warning"));
        }
        var settings = setupService.settings();
        String schedule = settings.automaticBackupsEnabled()
                ? "Use the shared " + settings.backupFrequency() + " schedule. Running apps temporarily stop while data is copied, then resume."
                : "Routine automation is off in Settings. Participation is saved; manual backups remain available.";
        return List.of(item("Include " + manifest.name() + " in routine backups.", schedule, "default"));
    }

    private List<DiscoverInstallModels.DiscoverInstallPreviewItem> checkItems(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        List<DiscoverInstallModels.DiscoverInstallPreviewItem> items = new ArrayList<>();
        items.add(item("Start the app and wait for: " + manifest.health().successLabel(), manifest.health().description(), "default"));
        Integer port = hostPort(answers.value("localBrowserPort"));
        if (port != null) {
            items.add(item("Use local port " + port + ".", null, "default"));
        }
        if ("grafana".equals(manifest.id()) && "prometheus_if_installed".equals(answers.stringValue("grafanaDataSource"))) {
            items.add(item("Look for Prometheus before suggesting a first data source.", null, "default"));
        }
        if ("pi-hole".equals(manifest.id())) {
            items.add(item("Use " + dnsProviderLabel(answers) + " as upstream DNS.", null, "default"));
        }
        return items;
    }

    private List<DiscoverInstallModels.DiscoverInstallPreviewItem> afterInstallItems(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        List<DiscoverInstallModels.DiscoverInstallPreviewItem> items = new ArrayList<>();
        items.add(item("Open " + manifest.name() + " from My Apps.", null, "default"));
        if ("enabled_first_checkpoint".equals(answers.stringValue("backupPolicy"))) {
            items.add(item("Create a first restore point before making major changes.", null, "success"));
        }
        if ("grafana".equals(manifest.id()) && "start_empty".equals(answers.stringValue("grafanaDataSource"))) {
            items.add(item("Open Grafana and add a data source before dashboards show metrics.", null, "default"));
        }
        return items;
    }

    private Map<String, String> storageSubfolders(ApplicationManifest manifest, DiscoverSetupModels.DiscoverSetupAnswers answers) {
        java.util.LinkedHashMap<String, String> subfolders = new java.util.LinkedHashMap<>();
        if ("jellyfin".equals(manifest.id()) && "create_new".equals(answers.stringValue("jellyfinMediaFolder"))) {
            subfolders.put("media", "media");
        }
        return subfolders;
    }

    private DiscoverInstallModels.DiscoverInstallPreviewItem item(String label, String description, String tone) {
        return new DiscoverInstallModels.DiscoverInstallPreviewItem(label, description, tone);
    }

    private DiscoverInstallModels.DiscoverInstallIssue error(String fieldId, String message) {
        return new DiscoverInstallModels.DiscoverInstallIssue(fieldId, "error", message);
    }

    private Integer hostPort(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        if (text.isBlank() || "auto".equalsIgnoreCase(text)) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private boolean validDnsList(String value) {
        List<String> servers = java.util.Arrays.stream(value.split(",")).map(String::trim).filter(server -> !server.isBlank()).toList();
        return !servers.isEmpty() && servers.stream().allMatch(this::validIpAddress);
    }

    private boolean validIpAddress(String value) {
        String[] parts = value.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            try {
                int number = Integer.parseInt(part);
                if (number < 0 || number > 255) {
                    return false;
                }
            } catch (NumberFormatException exception) {
                return false;
            }
        }
        return true;
    }

    private String dnsProviderLabel(DiscoverSetupModels.DiscoverSetupAnswers answers) {
        return switch (answers.stringValue("piholeDnsProvider")) {
            case "quad9" -> "Quad9";
            case "google" -> "Google";
            case "custom" -> answers.stringValue("piholeCustomDns");
            default -> "Cloudflare";
        };
    }
}
