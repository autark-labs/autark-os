package com.autarkos.system;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.install.InstallationException;

@RestController
@RequestMapping("/api/system/app-drive")
public class AppDriveController {
    private final AppDriveService drives;
    private final AutarkOsJobService jobs;

    AppDriveController(AppDriveService drives, AutarkOsJobService jobs) {
        this.drives = drives;
        this.jobs = jobs;
    }

    record Selection(String id) {}
    record Confirmation(UUID token) {}

    @GetMapping
    AppDriveService.Status status() { return drives.status(); }

    @PostMapping("/setup")
    AppDriveService.Status setup(@RequestBody Selection request) {
        drives.setup(request.id());
        return status();
    }

    @PostMapping("/reconnect")
    AppDriveService.Status reconnect() {
        drives.reconnect();
        return status();
    }

    @PostMapping("/review")
    AppDriveService.Review review(@RequestBody Selection request) { return drives.review(request.id()); }

    @PostMapping("/move")
    AutarkOsJob move(@RequestBody Confirmation request) {
        if (request.token() == null) throw new InstallationException("Review the move first.");
        var steps = new ArrayList<>(List.of(AutarkOsJobStep.pending("pause", "Pause running apps"),
                AutarkOsJobStep.pending("copy", "Copy app data"), AutarkOsJobStep.pending("verify", "Verify the copy"),
                AutarkOsJobStep.pending("start", "Restart and check apps")));
        return jobs.startReviewedWithJob("drive-" + request.token(), "app_drive", "storage", List.copyOf(steps), job -> {
            try {
                drives.move(request.token(), index -> {
                    for (int i = 0; i < index; i++) {
                        var step = steps.get(i);
                        steps.set(i, AutarkOsJobStep.succeeded(step.id(), step.label(), ""));
                    }
                    var step = steps.get(index);
                    steps.set(index, AutarkOsJobStep.running(step.id(), step.label(), ""));
                    jobs.recordProgress(job.jobId(), List.copyOf(steps));
                });
                return AutarkOsJobOutcome.succeeded("The new app drive is active. The original copy was kept.",
                        steps.stream().map(s -> AutarkOsJobStep.succeeded(s.id(), s.label(), "")).toList());
            } catch (InstallationException failure) {
                return AutarkOsJobOutcome.failed(failure.getMessage(), steps.stream().map(s -> "running".equals(s.status())
                        ? AutarkOsJobStep.failed(s.id(), s.label(), failure.getMessage()) : s).toList());
            }
        });
    }
}
