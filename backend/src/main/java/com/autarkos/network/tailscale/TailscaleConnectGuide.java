package com.autarkos.network.tailscale;

import java.util.List;

public record TailscaleConnectGuide(String headline, String summary, List<String> steps, String enrollmentUrl) {
    public static TailscaleConnectGuide defaults() {
        return new TailscaleConnectGuide(
                "Connect Autark-OS to Tailscale",
                "Use your own devices to reach this server away from home.",
                List.of("Autark-OS installs Tailscale if needed and starts it on this server.",
                        "Sign in with your Tailscale account and approve this server.",
                        "Choose which apps use private links in Access."),
                null);
    }
}
