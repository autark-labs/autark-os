package com.autarkos.marketplace.compose;

import java.util.*;
import java.util.function.IntUnaryOperator;

import com.autarkos.marketplace.compose.ProjectTemplates.Field;

import static com.autarkos.marketplace.compose.ComposePlan.*;

/** Edit the installed document in place. Catalog metadata supplies field hints only. */
record ProjectEdit(String revision, String name, Map<String, String> values, Integer hostPort, String yaml, boolean lan, boolean privateAccess) {
    record Settings(String revision, String name, List<Field> fields, int port, boolean lan, boolean privateAccess, String yaml, boolean ownerManaged) {}

    static Settings settings(ComposeProjects.Registration saved, ProjectTemplates templates) {
        var plan = saved.plan();
        return new Settings(saved.revision(), plan.name(), plan.ownerManaged() ? List.of() : guidedFields(saved, templates),
                plan.port(), plan.port() != 0 && !plan.address().equals("127.0.0.1"), plan.privateUrl() != null,
                plan.editableYaml(), plan.ownerManaged());
    }

    private static List<Field> guidedFields(ComposeProjects.Registration saved, ProjectTemplates templates) {
        var fields = new ArrayList<Field>();
        var hints = new HashMap<String, Field>();
        templates.list().stream().filter(t -> t.id().equals(saved.template())).findFirst().ifPresent(t ->
            services(t.yaml()).forEach((service, config) -> env(config).forEach((key, value) ->
                t.fields().stream().filter(f -> !"secret".equals(f.type()) && value.equals("${" + f.key() + "}"))
                        .findFirst().ifPresent(f -> hints.put(service + "." + key, f)))));
        services(saved.plan().yaml()).forEach((service, config) -> env(config).forEach((key, raw) -> {
            String value = raw.toString();
            if (value.startsWith("${")) return;
            String id = service + "." + key;
            Field field = hints.get(id);
            fields.add(field == null ? new Field(id, id, "text", null, false, true, value)
                    : new Field(id, field.label(), field.type(), field.options(), field.required(), field.advanced(), value));
        }));
        return fields;
    }

    ComposePlan resolve(ComposeProjects.Registration saved, ProjectTemplates templates, String address, IntUnaryOperator allocate) {
        String text = yaml;
        if (text == null) {
            require(!saved.plan().ownerManaged(), "This app uses your Compose file. Reopen it with Edit Compose.");
            var settings = settings(saved, templates);
            var root = parse(settings.yaml());
            var services = mapping(root.get("services"));
            var answers = new HashMap<>(values == null ? Map.<String, String>of() : values);
            for (var field : settings.fields()) {
                if (!answers.containsKey(field.key())) continue;
                String value = answers.remove(field.key());
                ProjectTemplates.validate(field, value);
                var parts = field.key().split("\\.", 2);
                env(services.get(parts[0])).put(parts[1], value);
            }
            require(answers.isEmpty(), "Unknown or protected setting.");
            if (hostPort != null) {
                require(settings.port() != 0 && hostPort >= 1024 && hostPort <= 65535, "Choose a host port from 1024 to 65535.");
                var service = mapping(services.get(saved.plan().web()));
                String binding = list(service, "ports").getFirst().toString();
                service.put("ports", List.of(hostPort + binding.substring(binding.indexOf(':'))));
            }
            text = dump(root);
        } else {
            require(hostPort == null && values == null, "Choose settings or Compose YAML.");
        }
        var plan = build(name, text, Map.of(), null, address, allocate);
        return yaml == null ? plan : plan.ownerYaml();
    }

    private static Map<String, Object> services(String yaml) {
        return mapping(parse(yaml).get("services"));
    }

    private static Map<String, Object> env(Object service) {
        return environment(mapping(service).getOrDefault("environment", Map.of()));
    }

    private static String portPair(Map<String, Object> service) {
        var ports = list(service, "ports");
        if (ports.isEmpty()) return "";
        String binding = ports.getFirst().toString();
        return binding.substring(binding.indexOf(':') + 1);
    }

    static List<String> changes(ComposePlan before, ComposePlan after) {
        var previous = services(before.yaml());
        var next = services(after.yaml());
        require(previous.keySet().equals(next.keySet()), "Keep the existing service names when redeploying.");
        require(!before.ownerManaged() || after.ownerManaged(), "Use Edit Compose to change this app.");
        var changes = new ArrayList<String>();
        if (!before.ownerManaged() && after.ownerManaged()) changes.add("Future edits will use your Compose file instead of the settings form.");
        if (!before.name().equals(after.name())) changes.add("App name → " + after.name());
        if (after.port() > 0 && (!Objects.equals(before.privateUrl(), after.privateUrl()) || !before.address().equals(after.address()))) {
            changes.add("Access → " + ("both".equals(after.audience()) ? "Home network and Tailscale HTTPS" : after.privateUrl() != null ? "Tailscale HTTPS" :
                    "127.0.0.1".equals(after.address()) ? "Server only" : "Home network"));
        }
        next.forEach((name, service) -> {
            var a = mapping(previous.get(name));
            var b = mapping(service);
            var mounts = list(a, "volumes");
            var updated = list(b, "volumes");
            require(updated.size() == mounts.size() && updated.containsAll(mounts) && mounts.containsAll(updated),
                    "Keep existing volumes and their folder paths unchanged to preserve data.");
            var oldEnv = env(a);
            var newEnv = env(b);
            var keys = new TreeSet<>(oldEnv.keySet());
            keys.addAll(newEnv.keySet());
            for (String key : keys) {
                Object from = oldEnv.get(key), to = newEnv.get(key);
                if (Objects.equals(from, to)) continue;
                require(!String.valueOf(from).startsWith("${") && !String.valueOf(to).startsWith("${"),
                        "Keep generated secret references in their original settings.");
                changes.add(name + " · " + key + (to == null ? " removed" : from == null ? " added" : " changed"));
            }
            if (!Objects.equals(a.get("image"), b.get("image"))) changes.add(name + " · image changed to " + b.get("image"));
            if (before.web().equals(name) && !after.web().equals(name)) changes.add(name + " · web access removed");
            if (after.web().equals(name) && !portPair(a).equals(portPair(b))) {
                changes.add(name + " · server and container ports → " + portPair(b));
            }
            if (!Objects.equals(a.get("cpus"), b.get("cpus"))) changes.add(name + " · CPU limit changed");
            if (!Objects.equals(a.get("mem_limit"), b.get("mem_limit"))) changes.add(name + " · memory limit changed");
            if (!Objects.equals(a.get("restart"), b.get("restart"))) changes.add(name + " · restart policy changed");
            if (!Objects.equals(a.get("depends_on"), b.get("depends_on"))) changes.add(name + " · dependencies changed");
        });
        return changes;
    }
}
