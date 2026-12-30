package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
    record ImageOptions(Integer hostPort, String restart, String cpus, Integer memoryMiB) {}
    record Draft(String template, Map<String, String> values, String name, String image, Integer webPort,
                 String folder, String environment, String yaml, boolean lan, boolean privateAccess, ImageOptions options) {}

    private static final ObjectMapper JSON = new ObjectMapper();
    private final List<Template> catalog;

    ProjectTemplates() throws IOException {
        this("");
    }

    @Autowired
    ProjectTemplates(@Value("${autark.community.archive:}") String archive) throws IOException {
        var downloads = JSON.readTree(new ClassPathResource("project-downloads.json").getContentAsByteArray());
        var entries = new ArrayList<Template>();
        for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath:/projects/*/compose.yaml")) {
            String[] parts = resource.getURL().getPath().split("/");
            String id = parts[parts.length - 2];
            var file = resource.createRelative("autark.yaml");
            entries.add(read(id, resource.getContentAsString(StandardCharsets.UTF_8),
                    file.exists() ? file.getContentAsString(StandardCharsets.UTF_8) : null, downloads, false));
        }
        if (!archive.isBlank()) CommunityArchive.apply(archive, entries, downloads);
        entries.sort(Comparator.comparing(Template::name));
        catalog = List.copyOf(entries);
    }

    static Template read(String id, String yaml, String metadata, JsonNode downloads, boolean community) {
        var services = ComposePlan.mapping(ComposePlan.parse(yaml).get("services"));
        var info = metadata == null ? new Metadata(null, null, null, null, null, null, null, null)
                : JSON.convertValue(ComposePlan.parse(metadata), Metadata.class);
        require(info.configuration() == null || info.configuration().stream().noneMatch(Objects::isNull),
                "Remove empty configuration entries.");
        String name = info.name() == null ? id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1) : info.name();
        String web = info.web() == null ? services.entrySet().stream()
                .filter(e -> !ComposePlan.list(ComposePlan.mapping(e.getValue()), "ports").isEmpty())
                .map(Map.Entry::getKey).findFirst().orElse("") : info.web();
        // Match exact image references. A recipe change drops the estimate until it is remeasured.
        String images = services.values().stream().map(service -> String.valueOf(ComposePlan.mapping(service).get("image")))
                .distinct().sorted().collect(Collectors.joining(" "));
        var size = downloads.path(images).path(ImagePlatform.hostArchitecture());
        return new Template(id, name, Objects.toString(info.description(), ""), web,
                Objects.toString(info.category(), "Other"), community ? null : info.icon(), info.guide(),
                community ? "Community" : info.source(), info.configuration() == null ? List.of() : List.copyOf(info.configuration()),
                size.isNumber() ? size.longValue() : null, yaml);
    }

    List<Template> list() {
        return catalog;
    }

    private String single(Draft draft) {
        require(draft.image() != null, "Enter an image reference.");
        var service = new LinkedHashMap<String, Object>();
        service.put("image", draft.image().strip());
        var options = draft.options();
        Integer host = options == null ? null : options.hostPort();
        require(host == null || (draft.webPort() != null && host >= 1024 && host <= 65535),
                "A server port needs an HTTP port. Use a server port from 1024 to 65535.");
        if (draft.webPort() != null) {
            require(draft.webPort() >= 1 && draft.webPort() <= 65535, "Use an HTTP port from 1 to 65535.");
            service.put("ports", List.of((host == null ? "${HOST_PORT}" : host) + ":" + draft.webPort()));
        }
        if (options != null) {
            if (options.restart() != null) service.put("restart", options.restart());
            if (options.cpus() != null) service.put("cpus", options.cpus());
            if (options.memoryMiB() != null) service.put("mem_limit", options.memoryMiB() + "m");
        }
        if (draft.environment() != null && !draft.environment().isBlank()) {
            var env = draft.environment().lines().filter(line -> !line.isBlank()).toList();
            require(env.stream().allMatch(line -> line.indexOf('=') > 0 && !line.substring(line.indexOf('=') + 1).isBlank()),
                    "Give each environment setting a value, one NAME=value per line. Remove any unused lines.");
            service.put("environment", env);
        }
        var root = new LinkedHashMap<String, Object>();
        root.put("services", Map.of("app", service));
        if (draft.folder() != null && !draft.folder().isBlank()) {
            var volumes = new LinkedHashMap<String, Object>();
            var mounts = new ArrayList<String>();
            for (String path : draft.folder().lines().map(String::strip).filter(line -> !line.isEmpty()).toList()) {
                String name = mounts.isEmpty() ? "data" : "data" + (mounts.size() + 1);
                volumes.put(name, new LinkedHashMap<>());
                mounts.add(name + ":" + path);
            }
            service.put("volumes", mounts);
            root.put("volumes", volumes);
        }
        return ComposePlan.dump(root);
    }

    ComposePlan resolve(Draft draft, String address, IntUnaryOperator ports) {
        if (draft.template() == null) {
            require(draft.yaml() == null || draft.image() == null, "Choose either an image or Compose YAML.");
            String text = draft.yaml() == null ? single(draft) : draft.yaml();
            var plan = ComposePlan.build(draft.name(), text, Map.of(), null, address, ports);
            return draft.yaml() == null ? plan : plan.ownerYaml();
        }
        require(draft.yaml() == null && draft.image() == null, "Switch to the editor before changing the source.");
        Template template = list().stream().filter(t -> t.id().equals(draft.template())).findFirst()
                .orElseThrow(() -> new ComposePlan.Invalid("Reopen Discover to select an available project."));
        return render(template, draft.values() == null ? Map.of() : draft.values(), address, ports);
    }

    static ComposePlan render(Template template, Map<String, String> answers, String address, IntUnaryOperator ports) {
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
