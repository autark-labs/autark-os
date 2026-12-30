package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.autarkos.marketplace.install.DockerOwnershipService;
import com.autarkos.marketplace.install.DockerResourceOwnership;
import com.autarkos.system.SupportDataRedactor;
import com.autarkos.system.SystemCommandRunner;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import static com.autarkos.marketplace.compose.ComposePlan.require;

final class ProjectLogs {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SupportDataRedactor REDACTOR = new SupportDataRedactor();
    private static final String CHANGED = "The container changed. Refresh My Apps before reading logs.";
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)pass(word|wd|phrase)|secret|token|cookie|authorization|bearer |credential|private[ _-]?key|api[ _-]?key"
            + "|setup[ _-]?code|://[^ /]+@|[a-z0-9_+/=-]{40,}|\\[line truncated\\]");
    private static final Pattern ANSI = Pattern.compile("\\x1b\\[[0-9;]*[a-zA-Z]");

    private ProjectLogs() {}

    static List<String> read(SystemCommandRunner commands, DockerOwnershipService owner,
                             String id, String service, String name) throws IOException {
        // A name can be reused during deployment. Pin the log read to the same ID whose labels we inspect.
        var inspect = commands.run("docker", "inspect", "--type=container", "--format",
                "{{.Id}}\t{{json .Config.Labels}}", "--", name);
        require(inspect.successful() && inspect.outputLines().size() == 1, CHANGED);
        String[] row = inspect.output().split("\t", 2);
        require(row.length == 2 && row[0].matches("[a-f0-9]{64}"), CHANGED);
        Map<String, String> labels = JSON.readValue(row[1], new TypeReference<>() {});
        var identity = owner.classify(name, labels);
        String project = owner.composeProject(id);
        require(identity.ownership() == DockerResourceOwnership.OWNED && id.equals(identity.appId())
                && id.equals(identity.appInstanceId()) && project.equals(identity.composeProject())
                && project.equals(labels.get("com.docker.compose.project"))
                && service.equals(labels.get("com.docker.compose.service")), CHANGED);

        var result = commands.run("docker", "logs", "--tail", "80", "--", row[0]);
        require(result.successful(), "Docker could not read these logs. Check the service and its logging settings.");
        return result.outputLines().stream().map(ProjectLogs::sanitize).toList();
    }

    private static String sanitize(String line) {
        if (line.length() > 1024) return "[long line hidden]";
        String text = ANSI.matcher(line).replaceAll("").replaceAll("[\\p{Cc}\\p{Cf}]", "");
        // Suppress entire credential lines, including unlabeled Autark-generated keys and truncated output.
        return SENSITIVE.matcher(text).find() ? "[sensitive line hidden]" : REDACTOR.redact(text);
    }
}
