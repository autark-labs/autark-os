package com.autarkos.marketplace.install;

import java.util.List;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.marketplace.install.models.InstallModels;

public final class InstallJob {
    private InstallJob() {}

    public static List<AutarkOsJobStep> installJobSteps(String appName) {
        return List.of(
                AutarkOsJobStep.pending("validate_setup", "Checking setup choices"),
                AutarkOsJobStep.pending("prepare_storage", "Preparing storage"),
                AutarkOsJobStep.pending("start_app", "Starting " + appName),
                AutarkOsJobStep.pending("check_app", "Checking that it opens"),
                AutarkOsJobStep.pending("finish", "Finishing install"));
    }

    public static AutarkOsJobOutcome installOutcome(InstallModels.InstallResult result) {
        List<AutarkOsJobStep> steps = result.steps().stream()
                .map(InstallJob::installStep)
                .toList();
        if ("failed".equals(result.status())) {
            return AutarkOsJobOutcome.failed(result.message(), steps);
        }
        return AutarkOsJobOutcome.succeeded(result.message(), steps);
    }

    public static void recordStep(List<AutarkOsJobStep> steps, InstallModels.InstallStep step) {
        if (!steps.isEmpty() && "running".equals(steps.getLast().status())) {
            steps.removeLast();
        }
        steps.add(installStep(step));
    }

    private static AutarkOsJobStep installStep(InstallModels.InstallStep step) {
        String id = step.label().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        if ("running".equals(step.status())) {
            return AutarkOsJobStep.running(id, step.label(), step.detail());
        }
        String status = "failed".equals(step.status()) ? "failed" : "completed".equals(step.status()) ? "succeeded" : step.status();
        return new AutarkOsJobStep(id.isBlank() ? "install_step" : id, step.label(), status, step.detail(), null, step.timestamp());
    }
}
