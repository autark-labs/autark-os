# Autark-OS

<div align="center">
  <h3>A calm control center for self-hosted apps.</h3>
  <p>
    Install apps, open them from one place, keep access private, back up data, and recover when something breaks.
  </p>
  <p>
    <strong>Guided app installs</strong> · <strong>Docker Compose runtime</strong> · <strong>Tailscale private links</strong> · <strong>Backups and restore</strong>
  </p>
</div>

Autark-OS is a local homelab management app for people who want the value of self-hosting without turning every app into a terminal project. It runs on a Linux host, manages apps with Docker Compose, stores state locally in SQLite, and uses Tailscale for private access when available.

Autark-OS should help users answer four questions quickly:

- What is installed?
- What is ready to use?
- What needs attention?
- What should I do next?

## Where Community Edition is headed

The [CE roadmap](docs/roadmap.md) focuses on Docker Compose projects. Contributors describe services in Compose and owner questions in optional YAML. Discover accepts [catalog templates](backend/src/main/resources/projects), images and editable Compose YAML. My Apps manages all three through the same project controls. Pro focuses on curated household workflows.

## Current Status

Autark-OS is preparing for a narrow controlled beta; release qualification is still pending. See the [beta scope and release boundary](docs/beta-scope.md) before choosing a test environment or application.

The primary beta qualification target is Debian 12 amd64 with systemd, Docker Engine, Compose v2 and local Linux filesystem storage. The installer accepts additional Linux/ARM64 combinations, but acceptance is not beta certification. Linux must report at least 2,048 MiB of RAM. Allow 3 GiB or more for a VM, 10 GiB free on the Autark-OS drive, additional space for Docker data and backups, and an unused dashboard port (8082 by default). Run `./scripts/autark-os install --doctor --json` before installing.

The primary beta path is the portable `.run` installer. Other packaging paths remain available for development and advanced recovery. After installation, open the printed local address to complete setup in your browser.

## What Autark-OS Does

- Discovers apps and services already running on the host.
- Installs eligible catalog apps with guided install plans.
- Shows app readiness, access links, backup status, and recovery actions.
- Starts, pauses, restarts, repairs, backs up, restores, and uninstalls managed apps.
- Defers new managed-app updates during beta; existing recovery records and rollback paths are retained. Core updates use `autark-os update`.
- Keeps local app data under an Autark-OS runtime directory.
- Uses Tailscale for private links when the host is signed in and configured.
- Preserves data by default around risky actions.

## Install Paths

### Recommended For First-Time Users

Start with the [non-technical install guide](docs/non-technical-install-guide.md). It explains the intended user flow and the current beta limitations without requiring Autark-OS internals.

### Beta Testers

Use the [Autark-OS GitHub Releases page](https://github.com/autark-labs/autark-os/releases) for beta builds.

Recommended guided install on a supported host:

```bash
chmod +x Autark-OS-Installer-<version>-amd64.run
./Autark-OS-Installer-<version>-amd64.run
```

Use the `arm64.run` artifact on a 64-bit Raspberry Pi or ARM server. Release artifacts are architecture-specific and the installer refuses an artifact whose bundled runtime does not match the host. The portable installer verifies the release, requests administrator approval once, installs a coherent Docker package family on clean supported hosts, starts Autark-OS, and prints local and LAN URLs.

Advanced package alternative when Docker Engine and Docker Compose v2 are already managed on the host:

```bash
sudo apt install ./autark-os_<version>_amd64.deb
```

On Linux desktops, the `.run` installer can show a graphical confirmation before opening a terminal for install progress. On servers and SSH sessions, it uses the same guided terminal installer. Tailscale remains optional and is configured later from **Access** rather than during base installation.

After installation, claim the appliance with the code shown by the interactive installer or retrieved with `sudo autark-os admin setup-code`. The code is available only through local administrator access and is never exposed by the unclaimed web API. See [Administrator access and recovery](docs/security-and-admin-access.md).

General tarball install:

```bash
tar -xzf autark-os-<version>-<arch>.tar.gz
cd autark-os-<version>-<arch>
./scripts/autark-os install
```

Verify downloaded artifacts:

```bash
sha256sum -c SHA256SUMS --ignore-missing
```

Open Autark-OS after install:

```text
http://localhost:8082
```

From another device on the same network:

```text
http://<host-ip>:8082
```

## Requirements

Tested beta target:

- Linux host with `systemd`
- `sudo`
- Docker Engine and Docker Compose v2
- Tailscale for private links and remote access workflows (optional for local-only use)

Docker is required for Discover app installs. Tailscale is optional for local-only usage, but strongly recommended because private access is a core Autark-OS workflow.

## Common Commands

Check the installed service:

```bash
autark-os doctor
autark-os status
autark-os where
autark-os url
```

Follow logs:

```bash
autark-os logs
```

Create a redacted support bundle:

```bash
autark-os support-bundle --output ./autark-os-support.tar.gz
```

In **Diagnostics**, choose **Generate support report** to prepare a redacted plain-text report. Use **Download report** to save a `.txt` file, **Copy report** to place it on the clipboard, or **View technical logs** to expand recent redacted logs.

## Project Shape

```text
backend/       Spring Boot API, runtime services, jobs, SQLite persistence
frontend/      React user interface
backend/src/main/resources/catalog/  Bundled app definitions and review records
scripts/       Installer, service helper, and release bundle tools
docs/          Installation, operation, recovery, and technical-admin guides
```

## License

Autark-OS CE is **source-available**, not OSI-approved open source. The
[Autark Community License (ACL) v2.0](LICENSE.md) combines Apache License 2.0,
Commons Clause 1.0 and Autark-specific terms. Personal and internal business
use, internal modifications, free community forks and independent paid
installation/support are permitted. Businesses do not need Pro simply to use
CE. Product resale, paid derivatives, OEM bundles and paid hosted Autark management
offerings require a [separate agreement](COMMERCIAL-LICENSE.md).

Third-party software retains its own licenses. Pro features and services have
separate terms; purchasing Pro does not itself grant redistribution rights.

## Documentation

- [Docs index](docs/README.md)
- [Contributing](CONTRIBUTING.md)
- [Non-technical install guide](docs/non-technical-install-guide.md)
- [First run](docs/first-run.md)
- [Portable and offline installation](docs/offline-install.md)
- [Backups and recovery](docs/backups-and-recovery.md)
- [Maintenance](docs/maintenance.md)
- [Troubleshooting](docs/troubleshooting.md)
- [Technical installation](docs/technical-installation.md)
- [Architecture](docs/architecture.md)
- [Development](docs/development.md)
- [Service and storage reference](docs/runtime-and-storage.md)
- [Support policy](SUPPORT.md)
- [Security reporting](SECURITY.md)
- [License](LICENSE.md) and [commercial licensing](COMMERCIAL-LICENSE.md)

## Known Beta Gaps

- Public download hosting is through GitHub Releases for beta builds.
- The Linux `.run` installer is guided and executable, but it is not a polished native desktop wizard yet.
- Checksum verification is available; authenticated release-signature verification awaits a distributed, pinned trust root.
- Dependency automation is focused on Debian, Ubuntu, and Raspberry Pi OS.
- App catalog coverage is still early and should be tested app by app.
- New managed-app updates are deferred during beta. Existing rollback records remain available for recovery; Core updates use `autark-os update`.
- Core update verification is conservative during beta. A release is rolled back if the backend is unhealthy or a previously managed app becomes unavailable, blocked, disappears, or changes durable identity.
- Public network exposure should remain an intentional advanced workflow.

Autark-OS is being built as a guided runtime, not a generic infrastructure dashboard. The product should stay calm, clear, and honest about app ownership, readiness, safety, and recovery.
