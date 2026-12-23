package com.autarkos.network.tailscale;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import com.autarkos.jobs.AutarkOsJob;
import com.autarkos.jobs.AutarkOsJobOutcome;
import com.autarkos.jobs.AutarkOsJobService;
import com.autarkos.jobs.AutarkOsJobStep;
import com.autarkos.system.SystemCommandRunner;

@Service
public class TailscaleSetupService {
    private final AutarkOsJobService jobs;
    private final TailscaleService tailscale;
    private final SystemCommandRunner commands;

    public TailscaleSetupService(AutarkOsJobService jobs, TailscaleService tailscale, SystemCommandRunner commands) {
        this.jobs = jobs;
        this.tailscale = tailscale;
        this.commands = commands;
    }

    public AutarkOsJob enable() {
        return jobs.start("prepare_private_access", "tailscale",
                List.of(AutarkOsJobStep.pending("prepare", "Prepare Tailscale on this server")), this::prepare);
    }

    AutarkOsJobOutcome prepare() {
        try {
            TailscaleStatus status = tailscale.status();
            if (status.connected()) return AutarkOsJobOutcome.succeeded("This server is already signed in.");
            if (!status.installed()) {
                // ProtectSystem stays enabled on the dashboard. Only this bundled, fixed
                // installer runs in a separate unit. No client values enter the command.
                String installer = new ClassPathResource("install-tailscale.sh").getContentAsString(StandardCharsets.UTF_8);
                var result = commands.run(List.of("systemd-run", "--wait", "--pipe", "--collect",
                        "--description=Install Tailscale for Autark-OS",
                        "--unit=autark-tailscale-install", "/bin/sh", "-ec", installer),
                        Duration.ofMinutes(10), "Installation timed out.", "Installation interrupted.");
                if (result.exitCode() == 42) return failure("Automatic installation is unavailable on this operating system.");
                if (!result.successful()) return failure("Tailscale could not be installed. Check internet access and retry when system updates finish.");
            }
            if (!commands.run("systemctl", "enable", "--now", "tailscaled.service").successful()) {
                return failure("Tailscale could not start. Check the server in Diagnostics and try again.");
            }
            status = tailscale.status();
            if (!status.connected() && !"needs_approval".equals(status.state()) && tailscale.connectGuide().enrollmentUrl() == null) {
                // A sign-in timeout is normal. Never persist command output or the
                // invitation. Only fresh daemon status confirms what happened.
                commands.run("tailscale", "up", "--timeout=8s");
                status = tailscale.status();
            }
            if (status.connected()) return AutarkOsJobOutcome.succeeded("This server is signed in.");
            if ("needs_approval".equals(status.state())) return AutarkOsJobOutcome.succeeded("Approve this server in Tailscale.");
            if (tailscale.connectGuide().enrollmentUrl() != null) return AutarkOsJobOutcome.succeeded("Return to Access to sign in to Tailscale.");
            return failure("No sign-in link is available yet. Check internet access and try again.");
        } catch (IOException | RuntimeException error) {
            return failure("Autark-OS could not confirm Tailscale setup. Check Access and try again.");
        }
    }

    private AutarkOsJobOutcome failure(String message) {
        return AutarkOsJobOutcome.failed(message, List.of(AutarkOsJobStep.failed("prepare", "Prepare Tailscale on this server", message)));
    }
}
