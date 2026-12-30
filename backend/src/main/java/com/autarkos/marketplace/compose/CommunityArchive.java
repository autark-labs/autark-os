package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import com.autarkos.marketplace.compose.ProjectTemplates.Template;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.autarkos.marketplace.compose.ComposePlan.require;

/** An operator-selected git archive. Read data only, never extract files or invoke Docker. */
final class CommunityArchive {
    private static final Logger LOG = LoggerFactory.getLogger(CommunityArchive.class);
    private static final Pattern FILE = Pattern.compile("projects/([a-z0-9][a-z0-9-]{0,62})/(compose|autark)[.]yaml");

    static void apply(String archive, List<Template> entries, JsonNode downloads) {
        try {
            var documents = read(Path.of(archive));
            var accepted = new ArrayList<Template>();
            for (var project : documents.entrySet()) {
                String id = project.getKey();
                try {
                    require(entries.stream().noneMatch(t -> t.id().equals(id) && !"Community".equals(t.source())),
                            "ID belongs to a bundled project.");
                    var files = project.getValue();
                    require(files.containsKey("compose"), "Missing compose.yaml.");
                    var template = ProjectTemplates.read(id, files.get("compose"), files.get("autark"), downloads, true);
                    check(template);
                    accepted.add(template);
                } catch (ComposePlan.Invalid e) {
                    LOG.warn("Incompatible Community project {}: {}", id, e.getMessage());
                } catch (IllegalArgumentException e) {
                    // Parser diagnostics can include submitted data.
                    LOG.warn("Incompatible Community project {}: check autark.yaml fields and links.", id);
                }
            }
            require(!accepted.isEmpty() && accepted.size() == documents.size(),
                    "Use a nonempty snapshot with no incompatible projects.");
            entries.removeIf(t -> "Community".equals(t.source()));
            entries.addAll(accepted);
            LOG.info("Loaded {} Community projects from the configured archive.", accepted.size());
        } catch (ComposePlan.Invalid e) {
            LOG.warn("Keeping the packaged Community catalog. {}", e.getMessage());
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Keeping the packaged Community catalog. Check the configured ZIP file and permissions.");
        }
    }

    private static Map<String, Map<String, String>> read(Path path) throws IOException {
        require(Files.isRegularFile(path), "Check the configured ZIP path.");
        require(Files.size(path) <= 4 * 1024 * 1024, "Use a ZIP up to 4 MiB.");
        var projects = new TreeMap<String, Map<String, String>>();
        try (var zip = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
            require(zip.size() <= 1024, "Too many archive entries.");
            for (var entry : Collections.list(zip.entries())) {
                if (entry.isDirectory()) continue;
                var match = FILE.matcher(entry.getName());
                require(match.matches(), "Publish only projects/<id>/compose.yaml and optional autark.yaml.");
                var files = projects.computeIfAbsent(match.group(1), ignored -> new HashMap<>());
                try (var input = zip.getInputStream(entry)) {
                    byte[] bytes = input.readNBytes(32769);
                    require(bytes.length <= 32768, "Oversized YAML in " + match.group(1) + ".");
                    require(files.putIfAbsent(match.group(2), StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()) == null,
                            "Duplicate file in " + match.group(1) + ".");
                }
            }
        }
        return projects;
    }

    private static void check(Template template) {
        if (template.guide() != null) {
            var guide = URI.create(template.guide());
            require("https".equals(guide.getScheme()) && guide.getHost() != null && guide.getUserInfo() == null,
                    "Use an HTTPS setup guide.");
        }
        var keys = new HashSet<String>();
        var answers = new HashMap<String, String>();
        for (var field : template.fields()) {
            require(field.key() != null && field.key().matches("[A-Z_][A-Z0-9_]{0,63}") && keys.add(field.key())
                    && field.label() != null && !field.label().isBlank() && field.label().length() <= 120
                    && field.label().chars().noneMatch(Character::isISOControl), "Check field keys and labels.");
            require(field.type() != null, "Specify the field type.");
            if ("secret".equals(field.type())) {
                require(field.initial() == null, "Generated secrets cannot have defaults.");
                continue;
            }
            if ("select".equals(field.type())) {
                require(field.options() != null && !field.options().isEmpty()
                        && field.options().stream().allMatch(o -> o != null && !o.isBlank()), "Provide choices for each select.");
            }
            if (field.initial() == null && field.required()) {
                answers.put(field.key(), "select".equals(field.type()) ? field.options().getFirst() : "1");
            }
        }
        ProjectTemplates.render(template, answers, "127.0.0.1", requested -> requested == 0 ? 18080 : requested);
    }
}
