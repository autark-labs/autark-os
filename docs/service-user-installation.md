# Project OS Service User Installation

Project OS should run as a stable system service user on homelab hosts. The bootstrap script creates that user, prepares durable host directories, grants Docker/Tailscale access when available, and installs a systemd unit.

## Script

```bash
sudo /path/to/project-os-v2/scripts/install-project-os-service.sh
```

The script is idempotent and safe to rerun. It preserves `/var/lib/project-os`.
After the first successful run, the setup script is also installed at `/opt/project-os/bin/install-project-os-service.sh`, so Project OS can show a stable repair command later:

```bash
sudo /opt/project-os/bin/install-project-os-service.sh
```

The installer also installs a helper command:

```bash
project-os doctor
project-os status
project-os logs
project-os version
```

Useful modes:

```bash
sudo /path/to/project-os-v2/scripts/install-project-os-service.sh --dry-run
sudo /path/to/project-os-v2/scripts/install-project-os-service.sh --check
sudo /path/to/project-os-v2/scripts/install-project-os-service.sh --no-start
```

Install runtime data on a specific disk or mount:

```bash
sudo /path/to/project-os-v2/scripts/install-project-os-service.sh \
  --runtime-dir /mnt/project-os-ssd/project-os
```

The runtime directory contains the SQLite database, app runtime files, generated Docker Compose projects, backups, and service state. Use an absolute path on a stable mount. For Raspberry Pi installs, prefer an SSD mounted by UUID in `/etc/fstab` rather than a removable desktop auto-mount path.

Additional path overrides:

```bash
sudo /path/to/project-os-v2/scripts/install-project-os-service.sh \
  --runtime-dir /mnt/project-os-ssd/project-os \
  --install-dir /mnt/project-os-ssd/project-os-bin \
  --log-dir /mnt/project-os-ssd/project-os-logs
```

## What It Creates

- System user/group: `projectos`
- Runtime directory: `/var/lib/project-os`
- Config directory: `/etc/project-os`
- Log directory: `/var/log/project-os`
- Install directory: `/opt/project-os`
- Systemd unit: `/etc/systemd/system/project-os.service`
- Helper command: `/opt/project-os/bin/project-os`

These defaults can be changed with `--runtime-dir`, `--install-dir`, `--config-dir`, and `--log-dir`. Rerunning the installer with the same flags updates the systemd unit and environment file in place.

The installer writes version/build metadata to `/etc/project-os/project-os.env`. `project-os version` reads the live backend when it is reachable and falls back to that env file when the service is stopped.

## Tailscale

When Tailscale is installed, the script runs:

```bash
tailscale set --operator=projectos
```

That one-time grant lets Project OS create Tailscale Serve HTTPS links without running the whole backend as root.

If Tailscale is missing or not connected, the script prints a warning and continues. Install/connect Tailscale, then rerun the script.

## Backend Artifact

The script looks for a built backend jar in:

```bash
backend/build/libs/*.jar
```

You can also pass one explicitly:

```bash
sudo PROJECT_OS_BACKEND_JAR=/path/to/project-os.jar /path/to/project-os-v2/scripts/install-project-os-service.sh
```

If no jar exists, the service unit is installed but not started.
