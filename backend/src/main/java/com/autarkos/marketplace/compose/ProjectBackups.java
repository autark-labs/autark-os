package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.function.IntSupplier;

import com.autarkos.marketplace.runtime.RuntimeLayout;
import org.springframework.stereotype.Service;

import static com.autarkos.marketplace.compose.ComposePlan.require;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

@Service
class ProjectBackups {
    private final ComposeProjects projects;
    private final ProjectVolumes volumes;
    private final Path root;

    ProjectBackups(ComposeProjects projects, ProjectVolumes volumes, RuntimeLayout layout) {
        this.projects = projects;
        this.volumes = volumes;
        root = layout.runtimeRoot().resolve("projects");
    }

    String export(String id) throws IOException {
        var plan = projects.current(id, null).plan();
        var document = ComposePlan.parse(plan.editableYaml());
        for (var service : ComposePlan.mapping(document.get("services")).values()) {
            var config = ComposePlan.mapping(service);
            if (config.containsKey("environment")) {
                ComposePlan.mapping(config.get("environment")).replaceAll((key, value) ->
                        value.toString().startsWith("${") ? value : "<redacted>");
            }
        }
        return ComposePlan.dump(document);
    }

    Path latest(String id) throws IOException {
        // A damaged live Compose file or missing .env must not strand the last backup.
        projects.read(id);
        Path file = root.resolve(id).resolve("backup.autark");
        return Files.isRegularFile(file, NOFOLLOW_LINKS) ? file : null;
    }

    void backup(String id, char[] password) throws IOException, GeneralSecurityException {
        var saved = projects.stopped(id);
        Path dir = root.resolve(id);
        var plan = saved.plan();
        var contents = new ProjectArchive.Contents(plan.name(), plan.editableYaml(), Files.readString(dir.resolve(".env")));
        contents.checkKeys(plan.secrets());
        var sources = volumes.open(id, plan.volumes(), null);
        Path staged = Files.createTempFile(dir, "backup-", ".part");
        try {
            ProjectArchive.write(staged, password, contents, sources);
            ProjectArchive.read(staged, password, null);
            require(saved.revision().equals(projects.stopped(id).revision()), "The app changed. Create a fresh backup.");
            Files.move(staged, dir.resolve("backup.autark"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    void restore(String id, Path file, char[] password, IntSupplier port) throws IOException, GeneralSecurityException {
        var contents = ProjectArchive.read(file, password, null);
        var plan = ComposePlan.build(contents.name(), contents.yaml(), Map.of(), null, "127.0.0.1", ignored -> port.getAsInt()).ownerYaml();
        String token = UUID.randomUUID().toString();
        boolean registered = false;
        try {
            var targets = volumes.open(id, plan.volumes(), token);
            if (!targets.isEmpty()) {
                var store = Files.getFileStore(targets.values().iterator().next());
                require(store.getUsableSpace() > Files.size(file) + (512L << 20), "Free space on the Docker drive before restoring.");
            }
            require(contents.equals(ProjectArchive.read(file, password, targets)), "The backup changed. Try again.");
            projects.register(id, plan, null, contents.env());
            registered = true;
        } finally {
            if (!registered) volumes.discardNew(id, plan.volumes(), token);
        }
    }
}
