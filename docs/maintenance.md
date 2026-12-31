# Maintain, repair, update Autark-OS, and uninstall

## Repair an app

Open **My Apps**, select the app, then choose **Manage app**. If Autark-OS shows a recovery action, review it before choosing **Repair**. Repair preserves data when possible; create a backup first when one is available.

## Update Autark-OS

Run the unified updater for a normal update:

```bash
autark-os update
```

It checks the installed stable or beta channel, shows the update plan, asks for
confirmation, downloads the correct build for this device, verifies it, records
the canonical managed-app inventory, and creates a recovery snapshot while the
service is stopped. After installation, Autark-OS must be healthy and every app
that was managed before the update must still be managed or explicitly marked
for recovery. If either check fails, Autark-OS restores the previous program,
configuration, service, and local database automatically and verifies the
restored app inventory.

You can run each part separately when troubleshooting or automating a host:

```bash
autark-os update check
autark-os update plan
autark-os update apply
autark-os update status
```

`autark-os update --check` remains available as an older spelling of
`autark-os update check`.

To apply an installer or release bundle supplied by Autark Labs, extract it and
use the same update engine:

```bash
./Autark-OS-Installer-<version>-arm64.run --extract-only "$HOME/autark-os-update"
autark-os update --release-bundle "$HOME/autark-os-update"
```

Use `amd64` instead of `arm64` on an Intel or AMD server. You can also run a
new portable installer normally. If it finds Autark-OS, it starts this update
flow instead of performing an unrelated second installation.

The most recent recovery snapshot can be restored manually when support asks
you to do so:

```bash
autark-os update rollback
```

Application updates are separate. Updating Autark-OS does not silently update
Vaultwarden, Jellyfin, or other managed applications.

## Managed app changes during beta

New managed-app updates are deferred for this controlled beta. Autark-OS does
not silently update managed apps, and it does not offer a new update action or
create an update job.

Existing release snapshots and rollback records remain available as recovery
evidence. If an app already has such a record, review the recovery plan in
**My Apps** or **Diagnostics** with support before acting. A recovery record is
not a promise that a new catalog release can be installed.

For normal app maintenance, use the app's recommended action: back up, repair,
pause, resume, restart, or uninstall. Keep using the current app release until
an explicitly qualified managed-update workflow is available.

## Uninstall without deleting app data

First review the plan:

```bash
autark-os uninstall --plan
```

Then remove the service and helper files while keeping apps, backups, and the local database:

```bash
autark-os uninstall
```

This also removes the Autark-OS systemd unit, command link, privileged file
helper rule, and installed program files. Docker and Tailscale are preserved
because other software on the server may use them. Managed app containers are
not silently deleted; remove an app from **My Apps** first when you also want
its containers stopped and removed.

To purge runtime data, first save any data you need on a separate drive. For each
Compose app, choose **My Apps → Manage → Delete app permanently**. Removing
containers alone keeps the app registered and blocks the purge. This guard also
applies to `uninstall --plan --remove-data`.

Only run this command when you intend to delete the remaining runtime data and local backups.

```bash
autark-os uninstall --remove-data --confirm-delete-data DELETE-AUTARK-OS-DATA
```

Even this command does not guess that unrelated Docker volumes belong to
Autark-OS. Review Docker resources separately if app data was stored in a named
volume outside the Autark-OS runtime folder.
