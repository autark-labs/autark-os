package com.autarkos.marketplace.compose;

import java.util.*;
import java.util.function.IntUnaryOperator;
import java.util.regex.Pattern;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/** Only serialize fields we understand. Never give Docker the submitted document. */
record ComposePlan(String name, String yaml, List<String> images, Set<String> volumes,
                   Set<String> secrets, String address, int port, String web, String privateUrl, boolean ownerManaged) {
    ComposePlan ownerYaml() {
        return new ComposePlan(name, yaml, images, volumes, secrets, address, port, web, privateUrl, true);
    }

    ComposePlan withPrivateUrl(String url) {
        return new ComposePlan(name, yaml, images, volumes, secrets, address, port, web, url, ownerManaged);
    }

    static class Invalid extends IllegalArgumentException {
        Invalid(String message) { super(message); }
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new Invalid(message);
    }

    private static final Pattern IMAGE = Pattern.compile(
            "(?:[a-z0-9.-]+:[0-9]{1,5}/)?[a-z0-9]+(?:[._/-]+[a-z0-9]+)*"
            + "(?::[\\w][\\w.-]{0,127})?(?:@sha256:[a-f0-9]{64})?");
    private static final Pattern PORT = Pattern.compile(
            "(?:(?:127[.]0[.]0[.]1:)?(\\$\\{HOST_PORT}|[0-9]{1,5}):)?([0-9]{1,5})(?:/tcp)?");
    private static final Pattern BINDING = Pattern.compile("\\$\\{([A-Z_][A-Z0-9_]{0,63})}");
    private static final String NAME = "[a-zA-Z0-9][a-zA-Z0-9_-]{0,62}";

    static Map<String, Object> parse(String text) {
        require(text != null && text.length() <= 32768, "Provide a Compose document up to 32 KB.");
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(12);
        try {
            Object document = new Yaml(new SafeConstructor(options)).load(text);
            return mapping(document);
        } catch (YAMLException | ClassCastException e) {
            throw new Invalid("Check YAML indentation, duplicate keys and aliases. Quote port mappings.");
        }
    }

    static String dump(Object document) {
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setSplitLines(false);
        return new Yaml(options).dump(document);
    }

    static ComposePlan build(String name, String text, Map<String, String> fields, Set<String> secretFields,
                             String address, IntUnaryOperator allocate) {
        require(name != null && name.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} ._()+-]{0,69}"), "Give the project a short name.");
        var root = parse(text);
        only(root, "services", "volumes");
        var services = mapping(root.get("services"));
        require(!services.isEmpty() && services.size() <= 8, "Define one to eight services.");
        var volumes = mapping(root.getOrDefault("volumes", Map.of()));
        volumes.forEach((key, value) -> require(key.matches(NAME) && (value == null || mapping(value).isEmpty()),
                "Use project volumes without external names, drivers or options."));
        List<String> images = new ArrayList<>();
        Set<String> secrets = new LinkedHashSet<>();
        Set<String> used = new HashSet<>();
        Set<String> mounted = new HashSet<>();
        var dependencies = new HashMap<String, Set<String>>();
        int port = 0;
        String web = "";
        for (var entry : services.entrySet()) {
            String key = entry.getKey();
            require(key.matches(NAME), "Use letters, numbers, underscores and hyphens for service names.");
            var service = mapping(entry.getValue());
            only(service, "image", "restart", "depends_on", "ports", "volumes", "environment", "cpus", "mem_limit");
            if (service.containsKey("cpus")) {
                String cpus = String.valueOf(service.get("cpus"));
                require(cpus.matches("[0-9]{1,4}([.][0-9]{1,3})?") && Double.parseDouble(cpus) >= 0.01,
                        "Use a CPU limit of at least 0.01 cores, or leave it blank.");
                service.put("cpus", cpus);
            }
            if (service.containsKey("mem_limit")) {
                String limit = string(service.get("mem_limit"));
                require(limit.matches("[1-9][0-9]{0,8}m") && Integer.parseInt(limit.substring(0, limit.length() - 1)) >= 6,
                        "Use a memory limit of at least 6 MiB, such as 256m, or leave it blank.");
            }
            String image = string(service.get("image"));
            require(image.length() <= 320 && !image.startsWith("-") && IMAGE.matcher(image).matches() && !image.contains("//"),
                    "Enter a valid image reference with an optional tag or SHA-256 digest.");
            images.add(image);
            String restart = string(service.getOrDefault("restart", "unless-stopped"));
            require(Set.of("no", "always", "on-failure", "unless-stopped").contains(restart), "Check the restart policy.");
            service.put("restart", restart);
            var deps = new HashSet<String>();
            for (Object dependency : list(service, "depends_on")) {
                require(services.containsKey(string(dependency)) && deps.add(string(dependency)), "Check the service dependencies.");
            }
            dependencies.put(key, deps);
            var targets = new HashSet<String>();
            for (Object mount : list(service, "volumes")) {
                String[] parts = string(mount).split(":", -1);
                require(parts.length == 2 && volumes.containsKey(parts[0]) && validTarget(parts[1]),
                        "Use a declared named volume and an absolute container folder, such as data:/data. Host mounts are blocked.");
                require(targets.add(parts[1]), "Each saved folder needs a different path inside the container.");
                mounted.add(parts[0]);
            }
            for (Object item : list(service, "ports")) {
                var match = PORT.matcher(scalar(item));
                require(port == 0 && match.matches(), "Publish one HTTP port. Use a quoted host:container pair or a container port.");
                int target = Integer.parseInt(match.group(2));
                int requested = match.group(1) == null || match.group(1).startsWith("$") ? 0 : Integer.parseInt(match.group(1));
                require(target >= 1 && target <= 65535 && (requested == 0 || requested >= 1024 && requested <= 65535),
                        "Use container ports 1–65535 and host ports 1024–65535.");
                port = allocate.applyAsInt(requested);
                web = key;
                service.put("ports", List.of(address + ":" + port + ":" + target));
            }
            if (service.containsKey("environment")) {
                var env = environment(service.get("environment"));
                env.replaceAll((variable, value) -> {
                    require(variable.matches("[A-Za-z_][A-Za-z0-9_]{0,127}"), "Check environment variable names.");
                    var match = BINDING.matcher(scalar(value));
                    if (match.matches()) {
                        String field = match.group(1);
                        used.add(field);
                        if (secretFields == null || secretFields.contains(field)) {
                            secrets.add(field);
                            return "${" + field + "}";
                        }
                        require(fields.containsKey(field), "A form field is missing for this project.");
                        value = fields.get(field);
                    }
                    String literal = scalar(value);
                    require(!variable.toUpperCase(Locale.ROOT).matches(".*(PASSWORD|PASSWD|TOKEN|SECRET|PRIVATE_KEY|API_KEY).*"),
                            "Use ${KEY_NAME} to generate a private value instead of entering a password, token or key.");
                    require(!literal.contains("$") && literal.length() <= 2048 && literal.chars().noneMatch(Character::isISOControl),
                            "Use single-line values without shell substitutions. A complete ${KEY_NAME} generates a private value.");
                    return literal;
                });
                service.put("environment", env);
            }
        }
        while (!dependencies.isEmpty()) {
            require(dependencies.values().removeIf(Collection::isEmpty), "Service dependencies contain a cycle.");
            dependencies.values().forEach(deps -> deps.retainAll(dependencies.keySet()));
        }
        require(mounted.equals(volumes.keySet()), "Remove unused volumes or attach them to a service.");
        require(used.containsAll(fields.keySet()) && (secretFields == null || secrets.equals(secretFields)),
                "A project setting has no matching environment variable.");
        return new ComposePlan(name, dump(root), images, volumes.keySet(), secrets, port == 0 ? "" : address, port, web, null, false);
    }

    String dockerBinding() {
        var service = mapping(mapping(parse(yaml).get("services")).get(web));
        String binding = string(list(service, "ports").getFirst());
        return address + ":" + port + "->" + binding.substring(binding.lastIndexOf(':') + 1) + "/tcp";
    }

    String audience() {
        if (port == 0) return "none";
        if ("127.0.0.1".equals(address)) return privateUrl == null ? "server" : "private";
        return privateUrl == null ? "lan" : "both";
    }

    String mode() {
        return switch (audience()) {
            case "both" -> "local-and-private";
            case "lan" -> "network";
            case "server" -> "local";
            default -> audience();
        };
    }

    String localUrl() {
        return port == 0 ? null : "http://" + address + ":" + port;
    }

    Set<String> bindings() {
        if (port == 0) return Set.of();
        String binding = dockerBinding();
        return "both".equals(audience()) ? Set.of(binding, "127.0.0.1" + binding.substring(address.length())) : Set.of(binding);
    }

    // Only the managed web binding changes, including for user-authored projects.
    ComposePlan withAddress(String host) {
        require(port > 0, "This project has no web port. Edit Compose in My Apps to add one.");
        var root = parse(yaml);
        var service = mapping(mapping(root.get("services")).get(web));
        String binding = string(list(service, "ports").getFirst());
        service.put("ports", List.of(host + binding.substring(binding.indexOf(':'))));
        return new ComposePlan(name, dump(root), images, volumes, secrets, host, port, web, null, ownerManaged);
    }

    String editableYaml() {
        if (port == 0) return yaml;
        var root = parse(yaml);
        var service = mapping(mapping(root.get("services")).get(web));
        String binding = string(list(service, "ports").getFirst());
        service.put("ports", List.of(binding.substring(binding.indexOf(':') + 1)));
        return dump(root);
    }

    // Keep generated credentials out of reviews, job data and the editable source.
    String runtimeYaml(Map<String, String> labels) {
        var root = parse(yaml);
        // Tailscale Serve targets loopback. Never bind to all interfaces for combined access.
        if ("both".equals(audience())) {
            var service = mapping(mapping(root.get("services")).get(web));
            String binding = string(list(service, "ports").getFirst());
            service.put("ports", List.of(binding, "127.0.0.1" + binding.substring(address.length())));
        }
        mapping(root.get("services")).values().forEach(value -> {
            var service = mapping(value);
            service.put("labels", new LinkedHashMap<>(labels));
            if (service.containsKey("environment")) mapping(service.get("environment")).replaceAll((key, raw) -> {
                var match = BINDING.matcher(string(raw));
                return match.matches() ? "${AUTARK_GENERATED_" + match.group(1) + ":?Missing project secret}" : raw;
            });
        });
        return dump(root);
    }

    private static boolean validTarget(String path) {
        return path.matches("(/[A-Za-z0-9_.-]+)+") && Arrays.stream(path.split("/")).noneMatch(p -> p.equals(".") || p.equals(".."));
    }

    static Map<String, Object> environment(Object input) {
        if (!(input instanceof List<?> lines)) return mapping(input);
        var env = new LinkedHashMap<String, Object>();
        for (Object line : lines) {
            String[] pair = string(line).split("=", 2);
            require(pair.length == 2 && env.putIfAbsent(pair[0], pair[1]) == null, "Use one KEY=value per environment setting.");
        }
        return env;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> mapping(Object value) {
        require(value instanceof Map<?, ?> map && map.keySet().stream().allMatch(String.class::isInstance),
                "Expected a YAML mapping with text keys. Quote names such as 'on' or 'no'.");
        return (Map<String, Object>) value;
    }

    static List<?> list(Map<String, Object> service, String key) {
        Object value = service.getOrDefault(key, List.of());
        require(value instanceof List<?>, "Use a list for " + key + ".");
        return (List<?>) value;
    }

    private static String string(Object value) {
        require(value instanceof String, "Expected text. Quote image names, paths, restart policies and port mappings.");
        return (String) value;
    }

    private static String scalar(Object value) {
        return value instanceof Integer || value instanceof Boolean ? value.toString() : string(value);
    }

    private static void only(Map<String, Object> map, String... allowed) {
        for (String key : map.keySet()) {
            if (!List.of(allowed).contains(key)) throw new Invalid("Unsupported Compose option"
                    + (key.matches(NAME) ? " “" + key + "”" : "") + ". Allowed here: " + String.join(", ", allowed) + ".");
        }
    }
}
