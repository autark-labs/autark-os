# Controlled beta scope

Discover loads Compose templates from the packaged `projects/` directory. Direct images and owner YAML use the same preview and approval workflow. The [release settings](../backend/src/main/resources/beta-scope.json) control starter suggestions, the automatic repair default and Pro availability. Onboarding checks starter IDs against packaged Compose templates.

The public record keeps `proInstallationAvailable` false and `guidedApps` empty. Guided installation never adds an ordinary Discover or starter entry. The release packager checks that the JAR contains exactly one copy of the checkout’s eligibility record, including when reusing a prebuilt JAR. It also inspects compiled classes, resources and browser assets for private feature material.

Run `bash scripts/check-pro-public-boundary.sh` before committing. It checks the Git index separately from files on disk, including non-ignored new files. Run `python3 scripts/tests/public-boundary-test.py` to exercise the guard. Review the staged diff as well. Pattern checks only catch known paths and content.

This is a release reference for the existing beta. It makes no promise of complete app qualification. Use the [CE plan](roadmap.md) for new development.

## Release inventory

The installer checks [host compatibility](../scripts/supported-host-matrix.env) separately from release qualification.

| Target | Available in the build | Deferred or outside scope | Evidence still required |
| --- | --- | --- | --- |
| Debian 12 amd64 | Portable installer, local setup, Core lifecycle, optional private access and recovery below | Public beta deferrals below | Clean install, interruption, reboot, update and rollback on one recorded host. App workflows and populated restores still need qualification. |
| Raspberry Pi 5 arm64 | Same Core policy on accepted Debian or Raspberry Pi OS hosts. ARM64 image variants exist. | Separate smoke testing only. No Pi-specific eligibility expansion. | Repeat on healthy storage with recorded power, disk, Docker and browser conditions. Verify responsiveness, restart and data integrity. |
| Other accepted combinations | Debian 13, Ubuntu 24.04/26.04 on amd64 or arm64, Raspberry Pi OS 11–13 on arm64, and other Debian 12 arm64 systems use the same Core policy. | No additional release targets promised. | Independent installer, runtime and recovery evidence per combination. |
| Outside the installer matrix | No supported installation path claimed | Unsupported hosts and alternate installers | Require a separate qualification decision. |

## Primary qualification target

- Debian 12 amd64, systemd, Docker Engine with Compose v2, local Linux filesystem storage.
- Portable `.run` installer; browser-based local administrator setup.
- Core updates through `autark-os update`, with the existing release verification and recovery path.
- Fresh installation requires 2,048 MiB of Linux-reported RAM, 10 GiB free on the runtime filesystem and an unused dashboard port. Budget separately for Docker data and backups. Record actual Docker/Compose versions, filesystem, memory, disk and artifact digest in qualification evidence.

The broader installer host matrix remains a compatibility check, not a claim that every accepted host has passed beta qualification. Raspberry Pi/ARM64, other distributions and alternate installation paths are not part of this primary release gate.

## Application and backup boundary

SQLite holds reviewed app definitions and access choices. Docker Compose deploys them. A catalog entry describes a starting configuration. It does not guarantee that upstream first-run setup or upgrades have been tested. The [state ownership rules](architecture.md#who-owns-each-app-fact) describe how to verify changes.

Native backup copies and the optional schedule are managed in Backups. Complete backups include appliance settings, the schedule and individual app copies. Verify both an individual app restore and a complete restore to a clean installation before release.

## What remains in Core

- Local administrator authentication, Home, My Apps, Compose-based Discover, install/open/start/stop/restart and data-preserving uninstall.
- Managed apps, found resources and reviewed recovery. Legacy linked shortcuts remain dormant. See the [app state contract](architecture.md#who-owns-each-app-fact).
- Existing backup/restore capability checks, basic monitoring, action history and support diagnostics; their safety fixes remain release gates.
- Optional Tailscale private access using Tailscale itself. Local operation does not require Tailscale, Pro, a hosted control plane or a native mobile client.
- Advanced storage, diagnostics and activity remain behind the existing Advanced navigation. No new navigation system is introduced.

## Deferred work and compatibility

| Boundary | Behavior |
| --- | --- |
| Pro activation and private-extension installation/update | Removed from primary navigation and activation controls; direct activation/check/install requests return 409. Existing `/pro` status, license checks, module rendering, confirmed removal and deactivation remain available for compatibility/support. |
| Native mobile | No Core release dependency or beta distribution requirement. Mobile-browser core flows remain in scope. |
| Automatic repair | Off for new settings defaults. Existing owner settings are not overwritten. Docker restart policies remain unchanged; Guardian correctness is a separate story. |
| Public exposure, Docker-admin apps, host DNS takeover | Outside the Core qualification target. Existing owner networking is not reconfigured. |
| Arbitrary storage and foreign resources | No automatic adoption, migration or deletion is introduced. Existing advanced review/confirmation paths remain; they are not a promise to support every layout. |

## Qualification and maintenance

Keep the existing Java/Spring, SQLite, Docker Compose, Tailscale, systemd, TanStack Query and Radix/shadcn stack.

Core CI retains local Pro contract/CE-isolation tests; those are not a requirement to deploy Pro services. Do not remove isolation tests merely because new activation is deferred.

Before release:

- Rehearse fresh install, interrupted install, reboot and Core update/recovery on the recorded primary host.
- Exercise the supported Compose project shapes through installation, open, lifecycle, redeploy, removal and restore with realistic data and permissions.
- Check that blocked registrations and foreign services cannot be taken over or installed again through Discover.
- Prove Core works with Pro absent/unavailable and Tailscale signed out; verify desktop and narrow-screen navigation.
- Resolve remaining P0 findings. Record evidence before describing the release as ready.
