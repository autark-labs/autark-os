# Develop Autark-OS

This guide is for contributors working from a source checkout. It is separate
from the appliance installer: do not use a development checkout as beta
qualification evidence.

## Test environment

Use a disposable Debian 12 amd64 VM with systemd, Docker and Compose for routine development. Keep the dashboard on loopback and use synthetic accounts and data. Save a powered-off checkpoint before each destructive rehearsal. Reset only the test guest. Never attach a household disk, copy production credentials or target an everyday appliance.

Repeat release installation on ARM64 before hardware qualification. Emulation checks architecture and packaging. Use dedicated hardware for real browser latency, power, thermal, removable-drive and reboot evidence. See [current scope and release gates](beta-scope.md).

## Prerequisites

- Java 21 (the backend Gradle toolchain)
- Node.js with Yarn 1.22.22
- Docker Engine and Docker Compose v2 for realistic application lifecycle work
- Linux is recommended for installer, systemd, Docker, and filesystem changes

Tailscale is optional for routine frontend/backend development. Do not test
private-access claims with a mock when a change affects that workflow.

## First Run

Install frontend dependencies, then run the backend and browser client in
separate terminals:

```bash
cd frontend
yarn install --frozen-lockfile
cd ..
./scripts/dev-backend.sh --auto-port
```

The launcher builds the runnable JAR as your login user, then asks sudo to run
only Java as root, bound to loopback. It uses the `local` profile, real Docker
and Tailscale, and normal administrator authentication. Runtime data lives in
`.autark-os-dev/runtime` (override with an absolute `AUTARK_OS_RUNTIME_ROOT`).
Do not run Gradle or VSCode as root. Ctrl+C stops the backend; rerun the launcher
after backend changes. Use this launcher instead of `./gradlew bootRun` / `bR`;
the application now rejects an unprivileged startup. It chooses an available port
when requested. In a second terminal, point Vite at the port printed by the
backend script:

```bash
cd frontend
AUTARK_OS_BACKEND_URL=http://localhost:8092 yarn dev
```

Replace `8092` with the reported port. If an installed service already owns
8082, either keep it running and use `--auto-port`, or stop it deliberately.
The stop option recognizes both `autark-os.service` and the legacy
`project-os.service` left by pre-rename installations:

```bash
./scripts/dev-backend.sh --stop-service
```

Claim the fresh installation through the normal browser flow. Read the setup code
in another terminal (do not paste it into logs or support reports):

```bash
sudo cat .autark-os-dev/runtime/config/admin-setup-code
```

For a local lifecycle smoke test: install FreshRSS and Syncthing, open them,
pause/resume, create a restore point, restore it, then uninstall. Confirm each job
completes and containers are gone; uninstall deliberately preserves app data.
Use Storage cleanup to review and delete the leftover data. Test private
links only with a connected real Tailscale client. Keep existing unrelated Docker
projects untouched. Installer/systemd and Pi qualification are separate checks.

For the install queue smoke test, start FreshRSS and use **Add to queue**
for Homepage and Syncthing while the first job runs. Check Discover, My Apps
and Activity in a second browser. Refresh and confirm one running job and two
waiting jobs. Cancel the last one, then review it again and add it back.
Check that each app runs once in approval order. During a slow install, the
same app must remain unavailable for another install or recovery.

On a disposable development host, restart Core during the first install.
Only unstarted jobs should resume. Review the interrupted app in My Apps.
Repeat with a conflicting port for the middle app. It should require a new
review while the last safe install proceeds. Check Activity history for
**Review and retry** and confirm it opens a fresh plan without submitting it.
Record resource use and verify first-run setup and data independently.

Also install Homepage: installation must verify its local web link before
announcing readiness. Startup uses the same Docker-status and HTTP/TCP checks as
ongoing monitoring, within the catalog app's startup window. Local HTTP probes
use HTTP/1.1, without cleartext HTTP/2 upgrades. Pause and resume an installed app
and confirm its tile stays on Home as well as My Apps, with its current status.
While paused, its Home launch control should open management rather than the
stopped service. On desktop and mobile, check Discover's management and recovery
links; second-copy installation must only appear when the canonical app actions
allow it. After install, the first-backup action should target that same app.

For a deterministic manual backup test, turn off automatic backups in Settings
before installing the test apps, then enable backups in each install plan. This
allows explicit backup/restore without a routine cold backup stopping the app
during a lifecycle action. An operation-in-progress refusal is not a permissions
failure: wait for the active backup to finish before retrying.

## Validate A Change

Run the smallest relevant checks first:

```bash
cd frontend
yarn typecheck
yarn test
yarn build

cd ../backend
./gradlew test
./gradlew bootJar
```

For installer or packaging changes, also run the targeted contract test under
`scripts/tests/`; use the release contract suite only when the changed behavior
needs its broader coverage. Finish every change with:

```bash
git diff --check
```

## Smoke-test a real Debian VM

Run `tools/smoke-vm` locally on a Linux AMD64 KVM host. It creates a new
guest from a read-only backing image. Use only trusted images, checkouts and
installers. The guest has outbound network access. Never give untrusted pull
requests a way to start this command on the lab host.

1. Prepare a Debian 12 genericcloud AMD64 qcow2 image and its trusted
   `SHA512SUMS` in the same directory. The default image is
   `~/.local/share/autark-lab/debian-12-genericcloud-amd64.qcow2`.
   Pass `--base /absolute/path/to/image.qcow2` to use a separate lab directory.
2. Use a regular account with KVM access, user systemd, Python 3.11+, QEMU,
   qemu-img, cloud-localds, OpenSSH, Node 22+ and Yarn 1. Install the frontend
   dependencies and Chromium once. The live scenario uses the browser library
   directly without starting Vite or the simulated browser suite.
3. Download and extract the **autark-os-release-amd64** artifact from a
   trusted rehearsal. Alternatively use a local native build or the combined
   release directory. Supply the directory containing the AMD64 `.run` and
   its `autark-os-artifacts.json` or `release-manifest.json`. Verify provenance
   separately. The tool checks the installer digest against this manifest and
   checks the running build SHA against the expected commit.

```bash
(cd frontend && yarn install --frozen-lockfile && yarn playwright install chromium)
tools/smoke-vm /path/to/extracted-release
# For the guided Custom flow, leave the Community channel disabled.
tools/smoke-vm --custom /path/to/extracted-release
```

The command runs one guest per user with two virtual CPUs and 4 GiB of
memory. It checks for 16 GiB of available RAM and 48 GiB of free disk before
creating a sparse 40 GiB overlay. The test and guest share a systemd scope
limited to two CPUs, 6 GiB and 20 minutes. SSH and both dashboards use
temporary loopback ports. No host Docker, Tailscale, or root access is needed.

The test installs Core, claims the appliance and finishes setup with backups
deferred. It checks that Community starts disabled, enables the live signed
catalog through Discover, filters the results and approves Homebox. It registers an account and saves a unique inventory item.
After restart, removal with data retained, reinstall and a cold guest boot,
it checks the database identity and private secret file. Fresh logins and the
original API key must retrieve the same item. The test revokes that key and
checks rejection. This covers retained data. Restore from backup, remote
access and other host architectures require separate evidence.

The command exits nonzero on failure. After preflight, a timestamped JSON
report in `smoke-reports/` beside the base image records the build, current
phase, job times and outcome. Normal exit and handled failures remove the
temporary guest, credentials and overlay. Check the lab directory for leftover
`smoke-*` directories after a forced termination.

## Rehearse a Community release

Record the exact bundle hashes, guest OS, architecture and any test overrides.
Keep [installer eligibility](technical-installation.md#supported-hosts) separate
from [release qualification](beta-scope.md). For each candidate, report which
checks ran on each host and leave untested combinations unqualified.

Start **Build Autark-OS release** manually in GitHub Actions. Select
**rehearsal** (the default) for a downloadable test build. Only **draft**
creates a GitHub release for review. Use the version without the leading
`v`. Tag pushes never trigger a build.

The workflow checks the public boundary and shared installer, update and
recovery contracts before starting the native builds. AMD64 runs the frontend
checks and backend tests once. Both AMD64 and ARM64 build their own JAR,
exercise the bundled runtime, sign and verify their packages. The combined
manifest requires both builds to pass. Browser tests use simulated APIs and
are available locally with `cd frontend && yarn test:e2e` when useful.

1. To reproduce the contracts locally, run `bash scripts/tests/release-contract-suite.sh shared`
   on a disposable runner. The `native` group also needs a release-identified
   boot JAR and passwordless sudo. Omitting the group runs both.
   Check each extracted bundle with `sha256sum -c SHA256SUMS` and run
   `python3 scripts/verify-release-contents.py` against its backend JAR.
2. Test a clean install and restart. On a second guest with a managed app and
   verified backup, record identity, settings and file hashes. Reject a damaged
   bundle before service shutdown. Force a startup failure on a disposable copy,
   verify automatic rollback, then retry with the intact bundle. Compare the
   original data after each transition and explain any schema changes.
3. Interrupt a backup copy, swap drives, resume on the original drive and
   recover a known file offline. Compare its bytes with the original. Test
   whole-app restore separately. A matching archive alone cannot prove it.
4. Seed a synthetic credential alongside a unique harmless marker. Confirm
   the downloaded support report keeps the marker and removes the credential.
   Stop distribution on a leak, identity mismatch or failed recovery. Retain
   the source and last verified backup. Check `autark-os update status` before
   any [manual rollback](maintenance.md). Review [diagnostics](troubleshooting.md)
   locally before sharing.

For navigation, time five fresh Firefox contexts and five in-dashboard returns
per page for Home, Discover and Backups, idle and during a 1 MiB/s upload.
Stop timing when usable content appears. Report cold and warm medians separately,
the slowest return and any errors. Use 200 ms for warm returns and 500 ms for
Backups as initial investigation thresholds. Repeat a miss without concurrent
builds and compare with the same host and workload. Record guest CPU, memory
and disk writes over 30 seconds. Emulation timings cannot qualify Pi hardware.

## Change Safely

- Start from the [controlled beta scope](./beta-scope.md). Do not add a cloud,
  mobile, Pro, update, or broad-host dependency to a Core beta slice.
- Treat the backend reconciled application view as the source for ownership,
  readiness, recovery, and available actions. Do not recreate those rules in a
  page.
- Model install, recovery, cleanup, backup, restore, and update work as durable
  jobs when it can outlive an HTTP request.
- Keep Docker, filesystem, and Tailscale details behind
  backend boundaries. User-facing UI should state the next safe action.
- Add a regression test when a state can disagree across surfaces or after a
  failed operation.

For contribution and review expectations, see [CONTRIBUTING.md](../CONTRIBUTING.md).

### Catalog changes

The [roadmap](roadmap.md) separates Community submissions from qualification.
For bundled apps, keep the release roster and checksum checks.
Before changing a manifest, verify that its friendly identity and first-run copy
are understandable, its image and Compose project are unique, its runtime and
backup paths stay under `/var/lib/autark-os/apps/<app-id>`, its port mappings
do not collide, and its required services, durable data, health check, access
mode, and initial setup are represented. Do not introduce privileged containers
or arbitrary host mounts for a catalog change.

Run the catalog-plan and manifest-validation tests that cover the changed
contract, then run `cd backend && ./gradlew test`. Bundled beta qualification
requires real-image install, first use, restart, backup/restore, reboot and
uninstall checks.

### Community install policy

The controlled beta loads bundled apps by default. The [catalog toolchain](https://github.com/autark-labs/community-catalog/blob/main/OPERATIONS.md)
produces signed releases and private recipes independently of Core.
The hosted channel uses a public Ed25519 key pinned in Core. No private
signing material or external recipes ship in the application.

The dashboard stores owner opt-in as an empty file at
`config/community-catalog.enabled` under the runtime root. An explicit
service setting takes precedence and makes the dashboard control read-only.
For a managed deployment, configure these variables before startup.
Keep the files outside app data and writable only by a trusted administrator.

| Source | Required settings |
| --- | --- |
| Hosted Community | Use Discover or set `AUTARK_CATALOG_COMMUNITY_ENABLED` to `true` or `false` to enforce a server policy. Leave the Community file unset. When enabled Core checks the [latest GitHub release asset](https://github.com/autark-labs/community-catalog/releases/latest/download/community.snapshot) on startup and hourly. |
| Manual Community | Takes precedence over hosted refresh. AUTARK_CATALOG_COMMUNITY_FILE points to an absolute snapshot file. AUTARK_CATALOG_COMMUNITY_KEY is the independently trusted Ed25519 public key in base64 DER form. AUTARK_CATALOG_COMMUNITY_REVISION is the exact positive revision approved by the operator. |
| Custom | AUTARK_CATALOG_CUSTOM_FILE points to the owner's absolute snapshot path. AUTARK_CATALOG_CUSTOM_SHA256 is the exact lowercase hexadecimal SHA-256 digest of that reviewed file. All IDs must start with custom-. |

Community and Custom use independent trust settings. In Discover select
**All apps** and filter by source. The header reports hosted catalog status.
The app review shows source and changes in image, port and mounted folders
relative to the previous signed release. A new recipe requires fresh consent.
Background checks replace metadata only. They never install an update.

Hosted releases are kept under `config/community-catalog` in the runtime
root. A bounded HTTPS request downloads the release. Core verifies its
signature, expiry and revision before atomic replacement. A lower revision
or changed bytes at the same revision are rejected. The previous signed
snapshot supplies change information only. If the publisher is unavailable
or an update cannot be trusted, the last accepted snapshot stays usable
until expiry. New installs stop when that release expires. A withdrawal
takes effect on the next successful refresh. The installed definition is
retained separately for My Apps. Never reuse a revision. Renew before expiry
with the same publisher key or arrange an independent key rotation in Core.

For manually selected files, update the approval settings and restart the
backend to reload. A missing or changed file blocks review and queued execution.

### Dashboard Custom approvals

[Guided Custom creation](first-run.md#create-a-private-custom-app) uses
the same restricted definition and install plan as the snapshot path.
Setting either Custom environment variable reserves the private catalog for
the server administrator. Otherwise the owner can approve recipes in Discover.

Preview accepts structured fields only. Core validates them before contacting
the fixed Docker Hub or GHCR endpoints, checks Linux architecture and resolves
the immutable digest. The server retains up to 32 pending reviews for 15 minutes.
Approval references a one-use preview ID. It grants access to a single
definition. It never trusts a publisher's other tags, starts a container,
adopts an observed service or attaches an existing data folder.

Owner files live in `config/custom-recipes` under the runtime root and must
be writable only by the service administrator. Each file is named with its
definition digest and approval state. Revocation atomically renames it and
withdraws it from new install plans. Reapproval restores the exact bytes.
The cap of 200 includes revoked entries. Preserve this directory with server
configuration. A changed file blocks execution. Installed recipes have their
own saved copy so withdrawal leaves My Apps and recovery available.

The optional `--custom` smoke test creates a private Homebox app, checks
approval and export, revokes and restores it while running, and repeats the
persistence and cold boot checks with the hosted catalog disabled.

For a local check, open Discover, inspect source and permissions, and accept
the current plan. Change the selected port before confirming and check that
consent resets. A Custom recipe should show the owner maintenance message.
The release file is never used as a recovery dependency for installed apps.

Core accepts a narrow subset of the contributor format here. Each entry
needs a digest-pinned image for the host architecture, one HTTP dashboard
bound to server loopback, managed folders only and HTTPS project and setup
links. Core rejects user-supplied settings and secret values. Review shows the
source, requested access and storage, independent backup requirement and
upstream handoff. A changed definition, permissions or port requires a new
review before queued execution.

### Provider requirements

Recipes default to Docker Hub. Only an explicit `image.registry` of
`ghcr.io` selects the GitHub Container Registry. Both use digest pins.
Older readers skip unsupported entries independently.

The only nonempty `settings` lists are `["PUID","PGID"]` and
`["PUID","PGID","TZ"]`. They request user and group 1000, optionally with
`Etc/UTC`, matching bundled LinuxServer defaults. These are hints to the
image. The image controls how its processes run. Core gives new managed
folders to 1000 with mode 0700. Retained folders with a different owner
block installation. No recursive ownership changes are performed by Core.
As with any writable mount, an app can modify files inside its folders.
The additional exact container destinations are `/music`, `/books`,
`/comics`, `/tv`, `/downloads` and `/attachments`. Each app has its own
storage. Host paths and arbitrary environment values remain unsupported.

### Generated recipe secrets

For an app that needs a stable random value, declare environment variable names
in `generatedSecrets`, for example `["HBOX_AUTH_API_KEY_PEPPER"]`. The list is
optional. Use at most eight distinct uppercase names, each up to 64 characters
and ending in `_KEY`, `_SECRET`, `_PASSWORD`, `_TOKEN` or `_PEPPER`. Never
submit the values. The owner sees the names and retention warning in Discover.
The approved recipe and names are bound to the queued plan.

On first install Core generates 48 random bytes per name and writes each as
96 hex characters to `.autark-secrets.env` beside the app's Compose file.
This private file stays outside the mounted data folders. Docker supplies the
values to the app through its environment. The app and Docker administrators
can read them. Do not share Docker inspection output or expanded Compose files.

Removal retains this file. Back it up privately with the corresponding data
and restore it with the app directory's owner and mode 0600 on the file.
Core refuses missing secrets alongside retained data, changed sets of names,
mismatched projects or image repositories, linked files and unexpected file
permissions. Recover the original file before retrying. Earlier hand-configured
installs need separate migration. Generating a replacement could invalidate
existing keys. This feature does not qualify a backup or restore.

Discover reports qualification separately for each definition digest, version
and host architecture. A startup response gives no assurance of first use,
access or recovery. A Verified record needs a named owner, dated first use,
restart, access, data-preserving removal, backup and populated restore results.
Update support and Home integration remain separate.

After removal, managed folders stay on disk. Community apps have no automatic
checkpoint. Export container-only data before removing the app. Removing a
listing leaves the attested installation in My Apps. Bundled checkpoint
requirements still apply.

Run the local policy checks from the Core checkout.

```sh
(cd backend && ./gradlew --max-workers=3 test --tests '*CommunityCatalogTests' --tests '*HostedCatalogTests' --tests '*CommunityRemovalTests' --tests '*GeneratedAppSecretsTests')
(cd frontend && yarn test:e2e --workers=2 e2e/discover-action-contract.spec.ts e2e/discover-dense-rail.spec.ts)
```

The browser tests use mocked HTTP responses. The backend exercises admission,
preview, queue review and Compose rendering with temporary storage. Before
release, rehearse on a disposable host with a real image. Verify the port
binding, first use, restart, listing withdrawal and removal with a populated
managed folder. Keep the beta roster unchanged during that rehearsal.

### SQLite and Flyway changes

Flyway owns schema creation and evolution. Add each schema change as a small,
versioned `V#__description.sql` file under
`backend/src/main/resources/db/migration/`; never create or repair tables from
runtime code. Applied migrations are immutable: correct a shipped migration
with a later forward-only migration. New non-null fields need explicit
defaults, and data-risky changes need a backup/recovery note and a test against
both clean and previously migrated databases.

### Product language

Use **Discover** for the catalog; call an app **installed** only when the
current instance manages it. Recoverable Autark resources are **Recovery
required**, while unrelated services are only surfaced when they **Block** an install. Use **Pause** and
**Resume** for routine lifecycle controls. Say **Protected by a restore point**
only after a successful restore point exists. User-facing support output is a
**Support report**; technical names belong in Diagnostics or advanced detail.

## Build Local Release Artifacts

Build the ready-to-install AMD64 and ARM64 artifacts on this workstation before
publishing a release or smoke-testing a Raspberry Pi. The target device never
compiles source code. This command builds the application and runs the release
job's unit and frontend checks once on the local host, then validates and
packages that application for both architectures. It does not start containers,
contact a target device, or call `systemctl`.

```bash
tools/build-local-release.sh --version 0.9.1-beta.24
```

The command refuses uncommitted source by default, matching a GitHub release.
For an intentional development smoke build, add `--allow-dirty`; the bundle
still records the current base commit as its provenance.

Artifacts are written to:

```text
build/releases/<version>/
  amd64/
  arm64/
```

Each architecture directory has the same artifact layout as GitHub: a Debian
package, tarball, self-extracting installer, extracted bundle, checksum file,
and artifact manifest. Local candidates are unsigned (`unsigned-reserved`), so
they are for local smoke testing only; GitHub remains responsible for signed
published releases.

The AMD64 and ARM64 bundles use pinned, checksum-verified Temurin 21 JREs
cached under `build/cache/`; the workstation JDK is used only to compile and
test the application. This avoids accidentally bundling Ubuntu's system
OpenJDK when it requires a newer glibc than Debian 12. The release builder
still verifies every bundled runtime ELF file against the declared host
baseline before packaging.

The bundler checks every runtime ELF file's glibc requirements using `readelf`
(from binutils), including imported runtimes. Requirements must fit the oldest
declared host for that architecture: glibc 2.36 on AMD64 and 2.31 on ARM64.
This check does not replace running the finished artifact on the target host.

The builder packages the ARM64 runtime without executing it. Boot the bundle in an ARM64 guest for a packaging check.

## Hardware qualification

Reserve [the Pi helper](../tools/dev-pi.sh) for a dedicated test device. Leave the default target unset. When hardware testing is needed, specify a private target file with `AUTARK_PI_CONFIG` for that command and verify the host before deployment. Run `tools/dev-pi.sh --help` for configuration and operations. Keep collected logs and support bundles private.
