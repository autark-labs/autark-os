# Autark-OS Documentation

Autark-OS guides for people who use or administer a home server. Start with the guide that matches what you are trying to do; each guide uses the same names that appear in the app.

The repository README is the public overview. These guides focus on installing, using, maintaining, and recovering an Autark-OS server.

See the [beta scope](beta-scope.md) for what you can test now and the [Community Edition roadmap](roadmap.md) for the five-project Compose pilot and CE product boundary.

## Start Here

- [Install Autark-OS](./non-technical-install-guide.md): plain-language install guide for first-time users and support-assisted installs.
- [First run](./first-run.md): finish setup, install a first app, and understand app ownership labels.
- [Getting started and recovery](./getting-started.md): keep the essential appliance, Core update, recovery, and support actions close at hand.
- [Administrator access and recovery](./security-and-admin-access.md): claim the appliance, understand sessions, reset a lost password, and use safe remote access.

## Use And Recover

- [Backups and recovery](./backups-and-recovery.md): create, verify, and restore restore points.
- [Maintenance](./maintenance.md): repair apps, update Autark-OS, review managed-app releases and rollbacks, and uninstall safely.
- [Troubleshooting](./troubleshooting.md): solve common problems and collect a support report.

## Technical Administration

- [Architecture](./architecture.md): the local runtime, state ownership, and
  service boundaries.
- [Development](./development.md): source checkout prerequisites, run commands,
  and targeted validation.
- [Technical installation](./technical-installation.md): release artifacts, supported hosts, preflight checks, runtime storage, and installed paths.
- [Portable and offline installation](./offline-install.md): verify and install copied release artifacts without downloading during setup.
- [Service and storage reference](./runtime-and-storage.md): the installed service, durable data paths, systemd, Docker access, and direct Tailscale access.
- [Companion local connection v1](./contracts/local-connection-v1.md) defines identity, access and freshness for future phone pairing.
- [Autark Pro CE invariants](./pro/ce-invariants.md): release-blocking rules that keep Community Edition complete when Pro is absent or unhealthy.
- [Autark Pro device identity](./pro/device-identity.md): local Ed25519 identity storage, permissions, and root-only recovery commands.
- [Autark Pro repository inventory](./pro/repository-inventory.md): public/private ownership, current integration seams, and prototype boundaries.
- [Architecture decisions](./adr/ADR-001-autark-pro-module-model.md): the optional module model, privilege boundary, and service separation.
- [Support policy](../SUPPORT.md): what Autark Labs can help with and when to contact an upstream app project.
- [Security reporting](../SECURITY.md): how to report a security issue without exposing credentials publicly.
- [Third-party notices](./third-party-notices.md): where to find the included runtime and dependency inventories.
- The [Autark-OS brand kit](./branding/README.md) includes the logo, colors, typefaces and two animated transitions from Autark Labs to Autark-OS.

## Before You Change The Host

Create a backup before risky app or host changes. Use the plan shown by Autark-OS before applying a restore, cleanup, or uninstall. When something is unclear, generate a support report before deleting data or changing Docker resources manually.
