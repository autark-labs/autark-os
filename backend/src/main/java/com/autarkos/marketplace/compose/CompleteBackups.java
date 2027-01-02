package com.autarkos.marketplace.compose;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.IntUnaryOperator;

import com.autarkos.apps.ApplicationView;
import com.autarkos.backups.RecoveryOperationCoordinator.Operation;
import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.network.HostAddress;
import com.autarkos.system.ProjectSettings;
import com.autarkos.system.ProjectSettingsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import static com.autarkos.jobs.AutarkOsJobService.ALL_PROJECTS;
import static com.autarkos.marketplace.compose.ComposePlan.require;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One small inventory alongside the ordinary app copies. No second archive or database. */
@Service
class CompleteBackups {
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private final ProjectBackups backups;
    private final ComposeProjects projects;
    private final ProjectSettingsService settings;
    private final ProjectBackupJobs jobs;

    CompleteBackups(ProjectBackups backups, ComposeProjects projects, ProjectSettingsService settings, ProjectBackupJobs jobs) {
        this.backups = backups;
        this.projects = projects;
        this.settings = settings;
        this.jobs = jobs;
    }

    enum Access { server, lan, privateLink, both, none }
    record App(String id, String name, String template, int port, Access access, boolean running,
               ProjectRegistry.Preferences preferences) {
        static App from(ApplicationView app) {
            var project = app.project();
            var settings = app.runtime().settings();
            var preferences = new ProjectRegistry.Preferences(app.hiddenFromHome(), settings != null && settings.autoRepairEnabled());
            Access access = switch (project.audience()) {
                case "private" -> Access.privateLink;
                case "server", "lan", "both", "none" -> Access.valueOf(project.audience());
                default -> throw new ComposePlan.Invalid("Review app access before backing up.");
            };
            return new App(app.id(), app.name(), project.template(), project.port(), access, false, preferences);
        }

        App withRunning(boolean running) {
            return new App(id, name, template, port, access, running, preferences);
        }
    }
    private record Manifest(String id, Instant created, boolean scheduled, ProjectSettings settings,
                            BackupSchedule.Plan schedule, List<App> apps, Map<String, String> problems, boolean finished) {}
    record Member(App app, String copyId, String problem) {}
    record View(String id, Instant created, boolean scheduled, boolean complete, List<Member> members) {}

    private Path file(String id, boolean writing) throws IOException {
        require(id != null && id.matches("[a-f0-9]{32}"), "Choose a complete backup.");
        return backups.folder(writing).resolve(id + ".set.json");
    }

    private void write(Manifest manifest) throws IOException {
        var target = file(manifest.id(), true);
        var staged = Files.createTempFile(target.getParent(), ".set-", ".tmp");
        try {
            JSON.writeValue(staged.toFile(), manifest);
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private Manifest read(Path path) {
        var id = path.getFileName().toString().substring(0, 32);
        var saved = ProjectBackups.readRecord(path, Manifest.class);
        require(id.equals(saved.id()) && saved.created() != null && saved.settings() != null
                && saved.apps() != null && saved.problems() != null
                && saved.apps().stream().allMatch(app -> app != null && app.id() != null
                        && app.id().matches("project-[a-f0-9]{32}") && app.name() != null && !app.name().isBlank()
                        && app.access() != null)
                && saved.apps().stream().map(App::id).distinct().count() == saved.apps().size(),
                "Check the complete backup inventory.");
        return saved;
    }

    private Map<String, ProjectBackups.Copy> availableCopies(Path folder) throws IOException {
        var result = new HashMap<String, ProjectBackups.Copy>();
        for (var copy : backups.scanCopies(folder).entries()) {
            if (copy.setId() != null) result.put(copy.setId() + ":" + copy.projectId(), copy);
        }
        return result;
    }

    private View view(Manifest saved, Map<String, ProjectBackups.Copy> copies) {
        var members = new ArrayList<Member>();
        for (var app : saved.apps()) {
            var copy = copies.get(saved.id() + ":" + app.id());
            String key = copy != null && copy.scheduled() == saved.scheduled() && copy.name().equals(app.name())
                    ? copy.id() : null;
            String problem = saved.problems().get(app.id());
            if (key == null && problem == null) problem = saved.finished() ? "Copy missing" : "Copy not finished";
            members.add(new Member(app, key, problem));
        }
        boolean complete = saved.finished() && members.stream().noneMatch(m -> m.problem() != null);
        return new View(saved.id(), saved.created(), saved.scheduled(), complete, members);
    }

    ProjectBackups.Listing<View> scanSets() throws IOException {
        Path folder = backups.folder(false);
        var copies = availableCopies(folder);
        return ProjectBackups.scan(folder, "[a-f0-9]{32}[.]set[.]json", file -> view(read(file), copies),
                Comparator.comparing(View::created).reversed());
    }

    List<View> list() throws IOException {
        return scanSets().entries();
    }

    AutarkOsJob submit(BackupSchedule.Plan plan, Instant due) {
        return jobs.submit(ALL_PROJECTS, due == null ? "complete-backup" : "scheduled-backup",
                due == null ? "Complete Autark-OS backup" : "Scheduled backup · Autark-OS", Operation.APP_BACKUP,
                () -> create(plan, due != null), due == null ? null : "complete-backup:" + due);
    }

    private void progress(String step, String label, int index, int total, String name) {
        String job = jobs.jobs().executingJobId();
        if (job != null) jobs.jobs().recordProgress(job, List.of(AutarkOsJobStep.running(step, label,
                "App " + index + " of " + total + " · " + name)));
    }

    String create(BackupSchedule.Plan plan, boolean scheduled) throws IOException {
        var state = jobs.state().refreshNowExclusively();
        require(!state.stale(), "Refresh My Apps before backing up.");
        var apps = new ArrayList<>(state.applications().stream().filter(ApplicationView::managed)
                .filter(app -> app.project() != null).map(App::from).toList());
        require(projects.registeredIds().equals(new HashSet<>(apps.stream().map(App::id).toList())),
                "Some apps could not be identified. Check My Apps and retry.");
        var id = UUID.randomUUID().toString().replace("-", "");
        var problems = new LinkedHashMap<String, String>();
        var now = Instant.now();
        var config = settings.current();
        write(new Manifest(id, now, scheduled, config, plan, apps, problems, false));
        int index = 0;
        for (var app : apps) {
            progress(scheduled ? "scheduled-backup" : "complete-backup", "Complete Autark-OS backup", ++index, apps.size(), app.name());
            jobs.recovery().expectCheckpointDowntime(app.id());
            try {
                boolean running = backups.backup(app.id(), scheduled, id);
                apps.set(index - 1, app.withRunning(running));
            } catch (IOException | RuntimeException failure) {
                problems.put(app.id(), failure instanceof ComposePlan.Invalid ? failure.getMessage()
                        : "Check app status and storage.");
            }
        }
        write(new Manifest(id, now, scheduled, config, plan, apps, problems, true));
        require(problems.isEmpty(), "Incomplete backup. " + problems.size()
                + " app(s) need attention. Saved copies are available in Complete backups.");
        if (scheduled && plan.retention() != BackupSchedule.Retention.all) {
            try {
                prune(plan, now);
            } catch (IOException | RuntimeException failure) {
                throw new ComposePlan.Invalid("Complete backup saved. Check the drive to clear older scheduled backups.");
            }
        }
        return "Autark settings and " + apps.size() + " apps backed up.";
    }

    private void prune(BackupSchedule.Plan plan, Instant now) throws IOException {
        int kept = 0;
        for (var set : list()) {
            if (!set.scheduled() || !set.complete()) continue;
            if (plan.retention() == BackupSchedule.Retention.count ? ++kept > plan.limit()
                    : set.created().isBefore(now.minus(Duration.ofDays(plan.limit())))) delete(set.id());
        }
    }

    void delete(String id) throws IOException {
        var saved = read(file(id, false));
        for (var copy : backups.list()) {
            if (id.equals(copy.setId()) && saved.scheduled() == copy.scheduled()) backups.delete(copy.id());
        }
        Files.delete(file(id, false));
    }

    private record Prepared(App app, ProjectBackups.Verified verified, ComposePlan plan) {}

    String restore(String id, BackupSchedule schedule, IntUnaryOperator allocate) throws IOException {
        var saved = read(file(id, false));
        var set = view(saved, availableCopies(backups.folder(false)));
        require(set.complete(), "This backup is incomplete. Restore the available apps individually.");
        var state = jobs.state().refreshNowExclusively();
        require(!state.stale() && state.projects().isEmpty() && projects.registeredIds().isEmpty(),
                "Restoring Autark-OS requires a clean installation with no apps.");
        if (saved.schedule() != null) {
            saved.schedule().validate();
            require(saved.apps().stream().map(App::id).toList().containsAll(saved.schedule().projectIds()),
                    "The saved schedule refers to an app outside this set.");
        }
        var prepared = new ArrayList<Prepared>();
        var plans = new LinkedHashMap<String, ComposePlan>();
        long projectBytes = 0;
        long volumeBytes = 0;
        var ports = new HashSet<Integer>();
        // Verify all archives, port reservations and private links before writing any app data.
        for (var member : set.members()) {
            var app = member.app();
            var verified = backups.verify(member.copyId());
            var contents = verified.contents();
            require(app.id().equals(contents.projectId()) && app.name().equals(contents.name()), "App inventory changed.");
            String address = app.access() == Access.lan || app.access() == Access.both ? HostAddress.lanAddress() : "127.0.0.1";
            require(!"localhost".equals(address), "Connect the server to the local network before restoring.");
            var plan = ComposePlan.build(app.name(), contents.yaml(), Map.of(), null, address, port -> {
                require(port > 0 && ports.add(port), "Check the saved app ports.");
                return allocate.applyAsInt(port);
            });
            require(plan.port() == app.port() && (plan.port() == 0) == (app.access() == Access.none), "App port changed.");
            if (app.access() == Access.privateLink || app.access() == Access.both) plan = projects.access.preview(plan, null);
            if (contents.ownerManaged()) plan = plan.ownerYaml();
            prepared.add(new Prepared(app, verified, plan));
            plans.put(app.id(), plan);
            projectBytes = Math.addExact(projectBytes, plan.yaml().getBytes(UTF_8).length + contents.env().getBytes(UTF_8).length);
            if (!plan.volumes().isEmpty()) volumeBytes = Math.addExact(volumeBytes, verified.bytes());
        }
        var restore = projects.new RestoreSet(id, plans);
        restore.begin(projectBytes, volumeBytes);
        try {
            int index = 0;
            for (var item : prepared) {
                var app = item.app();
                progress("complete-restore", "Restore Autark-OS", ++index, prepared.size(), app.name());
                backups.restoreVolumes(item.verified(), app.id(), item.plan(), restore.token());
                restore.prepare(app.id(), app.template(), item.verified().contents().env(), app.preferences());
            }
            restore.publish(() -> {
                settings.update(saved.settings());
                try {
                    schedule.restore(saved.schedule(), Instant.now());
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            });
        } catch (IOException | RuntimeException failure) {
            restore.rollback();
            throw failure;
        }
        var failed = new ArrayList<String>();
        for (var item : prepared) {
            if (!item.app().running()) continue;
            try {
                projects.apply(item.app().id(), "install");
            } catch (IOException | RuntimeException failure) {
                failed.add(item.app().name());
            }
        }
        require(failed.isEmpty(), "Data restored. Check startup and access in My Apps for " + String.join(", ", failed));
        return "Autark settings, schedule and apps restored. Check links in My Apps.";
    }
}
