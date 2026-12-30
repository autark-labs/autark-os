package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import static com.autarkos.marketplace.compose.ComposePlan.require;

@Component
class ProjectTemplates {
    record Field(String key, String label, String type, List<String> options, boolean required, boolean advanced,
                 @com.fasterxml.jackson.annotation.JsonProperty("default") String initial) {}
    record Metadata(String name, String description, String web, String category, String icon, String guide, String source, List<Field> configuration) {}
    record Template(String id, String name, String description, String web, String category, String icon, String guide, String source,
                    List<Field> fields, Long downloadBytes, @com.fasterxml.jackson.annotation.JsonIgnore String yaml) {}
    record Draft(String template, Map<String, String> values, String name, String image, Integer webPort,
                 String folder, String environment, String yaml, boolean lan, boolean privateAccess) {}

    private final List<Template> packaged = new ArrayList<>();

    ProjectTemplates() throws IOException {
        var json = new ObjectMapper();
        var downloads = json.readTree(new ClassPathResource("project-downloads.json").getContentAsByteArray());
        String arch = switch (System.getProperty("os.arch")) {
            case "aarch64", "arm64" -> "arm64";
            case "amd64", "x86_64" -> "amd64";
            default -> "";
        };
        for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath:/projects/*/compose.yaml")) {
            String[] parts = resource.getURL().getPath().split("/");
            String id = parts[parts.length - 2];
            var file = resource.createRelative("autark.yaml");
            var info = file.exists() ? json.convertValue(ComposePlan.parse(file.getContentAsString(StandardCharsets.UTF_8)), Metadata.class)
                    : new Metadata(id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1), "", "", null, null, null, null, null);
            String yaml = resource.getContentAsString(StandardCharsets.UTF_8);
            // Match exact image references. A recipe change drops the estimate until it is remeasured.
            String images = ComposePlan.mapping(ComposePlan.parse(yaml).get("services")).values().stream()
                    .map(service -> String.valueOf(ComposePlan.mapping(service).get("image")))
                    .distinct().sorted().collect(Collectors.joining(" "));
            var size = downloads.path(images).path(arch);
            packaged.add(new Template(id, info.name(), info.description(), Objects.toString(info.web(), ""),
                    Objects.toString(info.category(), "Other"), info.icon(), info.guide(), info.source(),
                    info.configuration() == null ? List.of() : info.configuration(), size.isNumber() ? size.longValue() : null, yaml));
        }
        packaged.sort(Comparator.comparing(Template::name));
    }

    List<Template> list() {
        return List.copyOf(packaged);
    }

    private String single(String image, Integer port, List<String> mounts, List<String> env) {
        var service = new LinkedHashMap<String, Object>();
        service.put("image", image);
        if (port != null) service.put("ports", List.of("${HOST_PORT}:" + port));
        if (!env.isEmpty()) service.put("environment", env);
        var root = new LinkedHashMap<String, Object>();
        root.put("services", Map.of("app", service));
        if (!mounts.isEmpty()) {
            service.put("volumes", mounts);
            var volumes = new LinkedHashMap<String, Object>();
            mounts.forEach(m -> volumes.put(m.split(":", 2)[0], new LinkedHashMap<>()));
            root.put("volumes", volumes);
        }
        return ComposePlan.dump(root);
    }

    ComposePlan resolve(Draft draft, String address, IntUnaryOperator ports) {
        if (draft.template() == null) {
            require(draft.yaml() == null || draft.image() == null, "Choose either an image or Compose YAML.");
            String text = draft.yaml();
            if (text == null) {
                require(draft.image() != null, "Enter an image reference.");
                var folders = draft.folder() == null || draft.folder().isBlank() ? List.<String>of() : List.of("data:" + draft.folder());
                List<String> env = draft.environment() == null ? List.of() : draft.environment().lines().filter(s -> !s.isBlank()).toList();
                text = single(draft.image(), draft.webPort(), folders, env);
            }
            var plan = ComposePlan.build(draft.name(), text, Map.of(), null, address, ports);
            return draft.yaml() == null ? plan : plan.ownerYaml();
        }
        require(draft.yaml() == null && draft.image() == null, "Switch to the editor before changing the source.");
        Template template = list().stream().filter(t -> t.id().equals(draft.template())).findFirst()
                .orElseThrow(() -> new ComposePlan.Invalid("Reopen Discover to select an available project."));
        var answers = draft.values() == null ? Map.<String, String>of() : draft.values();
        var fields = new HashMap<String, String>();
        var secrets = new HashSet<String>();
        for (var field : template.fields()) {
            if ("secret".equals(field.type())) {
                secrets.add(field.key());
                continue;
            }
            String value = answers.getOrDefault(field.key(), field.initial() == null ? "" : field.initial());
            validate(field, value);
            fields.put(field.key(), value);
        }
        require(fields.keySet().containsAll(answers.keySet()), "Unknown or protected setting.");
        var plan = ComposePlan.build(template.name(), template.yaml(), fields, secrets, address, ports);
        require(Objects.equals(template.web(), plan.web()), "The project's web service does not match its published port.");
        return plan;
    }

    static void validate(Field field, String value) {
        require(value != null && !(field.required() && value.isBlank()) && switch (field.type()) {
            case "select" -> field.options().contains(value);
            case "number" -> value.matches("[0-9]{1,9}");
            case "text" -> true;
            default -> false;
        }, "Check “" + field.label() + "”.");
    }
}
