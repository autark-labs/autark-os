package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntUnaryOperator;

import com.autarkos.marketplace.catalog.MarketplaceCatalogService;
import com.autarkos.marketplace.model.ApplicationManifest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import static com.autarkos.marketplace.compose.ComposePlan.require;

@Component
class ProjectTemplates {
    record Field(String key, String label, String type, List<String> options, boolean required, boolean advanced,
                 @com.fasterxml.jackson.annotation.JsonProperty("default") String initial) {}
    record Metadata(String name, String description, String web, List<Field> configuration) {}
    record Template(String id, String name, String description, String web, List<Field> fields, String yaml) {}
    record Draft(String template, Map<String, String> values, String name, String image, Integer webPort,
                 String folder, String environment, String yaml, boolean lan) {}

    private final MarketplaceCatalogService catalog;
    private final List<Template> packaged = new ArrayList<>();

    ProjectTemplates(MarketplaceCatalogService catalog) throws IOException {
        this.catalog = catalog;
        var json = new ObjectMapper();
        for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath:/projects/*/compose.yaml")) {
            String[] parts = resource.getURL().getPath().split("/");
            String id = parts[parts.length - 2];
            var file = resource.createRelative("autark.yaml");
            var info = file.exists() ? json.convertValue(ComposePlan.parse(file.getContentAsString(StandardCharsets.UTF_8)), Metadata.class)
                    : new Metadata(id.substring(0, 1).toUpperCase(Locale.ROOT) + id.substring(1), "No published port.", "", null);
            packaged.add(new Template(id, info.name(), info.description(), info.web(),
                    info.configuration() == null ? List.of() : info.configuration(), resource.getContentAsString(StandardCharsets.UTF_8)));
        }
        packaged.sort(Comparator.comparing(Template::name));
    }

    List<Template> list() {
        var templates = new ArrayList<>(packaged);
        catalog.findAll().stream().filter(ApplicationManifest::externalRecipe)
                .filter(app -> catalog.allowsInstall(app.id()))
                .filter(app -> packaged.stream().noneMatch(t -> t.id().equals(app.id())))
                .map(this::fromRecipe).forEach(templates::add);
        return templates;
    }

    // Import only image, environment, named folders and HTTP target. No host paths or installer hooks.
    private Template fromRecipe(ApplicationManifest app) {
        var runtime = app.runtime();
        List<String> mounts = runtime.volumes().stream().map(v -> v.substring(runtime.runtimeRoot().length() + 1)).toList();
        var environment = new ArrayList<>(runtime.environment());
        var fields = new ArrayList<Field>();
        for (String key : runtime.generatedSecrets()) {
            environment.add(key + "=${" + key + "}");
            fields.add(new Field(key, key, "secret", null, false, false, null));
        }
        var yaml = single(runtime.image(), Integer.valueOf(runtime.ports().getFirst().split(":")[1]), mounts, environment);
        return new Template("recipe-" + app.id(), app.name(), app.description(), "app", fields, yaml);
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
            String text = draft.yaml();
            if (text == null) {
                require(draft.image() != null, "Enter an image reference.");
                var folders = draft.folder() == null || draft.folder().isBlank() ? List.<String>of() : List.of("data:" + draft.folder());
                List<String> env = draft.environment() == null ? List.of() : draft.environment().lines().filter(s -> !s.isBlank()).toList();
                text = single(draft.image(), draft.webPort(), folders, env);
            }
            return ComposePlan.build(draft.name(), text, Map.of(), null, address, ports);
        }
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
            require(value != null && !(field.required() && value.isBlank()) && switch (field.type()) {
                case "select" -> field.options().contains(value);
                case "number" -> value.matches("[0-9]{1,9}");
                case "text" -> true;
                default -> false;
            }, "Check “" + field.label() + "”.");
            fields.put(field.key(), value);
        }
        require(fields.keySet().containsAll(answers.keySet()), "Unknown or protected setting.");
        var plan = ComposePlan.build(template.name(), template.yaml(), fields, secrets, address, ports);
        require(Objects.equals(template.web(), plan.web()), "The project's web service does not match its published port.");
        return plan;
    }
}
