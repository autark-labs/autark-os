# Autark-OS Architecture

This page describes the released beta. For CE development, see the [Compose project plan](roadmap.md) and [packaged templates](../backend/src/main/resources/projects).

The beta dashboard asks one local backend to manage self-hosted applications. The product uses Docker,
SQLite, systemd, and Tailscale directly instead of recreating their jobs in
another control plane.

## Main Parts

```text
Browser UI (React, TanStack Query, shadcn/Radix)
                  |
             /api | local session
                  v
Spring Boot backend
  |- canonical application state and action results
  |- durable jobs, backup/restore, activity, diagnostics
  |- SQLite + Flyway migrations
  |- catalog manifests and install plans
  `- Docker Compose, filesystem, system, and Tailscale adapters
                  |
                  v
Linux host: systemd + Docker Engine/Compose v2 + app data
```

The installed service is `autark-os.service`. Its runtime directory is
`/var/lib/autark-os` by default and is configurable during installation. The
service uses systemd's mount dependency for that directory so it does not start
against an absent data mount. The development default is
`../runtime/autark-os`; it is not an installation layout.

## Application Lifecycle

1. **Discover** renders catalog applications and host observations from the
   backend's reconciled application view.
2. **Install** validates the manifest, produces a user-facing plan, and runs a
   durable job. The backend allocates resources, writes runtime configuration,
   invokes Docker Compose, and observes the resulting containers.
3. **Operate** actions such as pause, resume, restart, backup, restore, and
   uninstall return canonical action results and refresh the reconciled view.
4. **Recover** compares stored ownership and manifest intent with observed
   Docker/runtime state. Foreign and legacy resources remain *found* or
   *recoverable*; they are never silently adopted.

Docker/runtime observation is the source for whether an app is actually ready.
SQLite stores Autark-OS ownership, jobs, plans, activity, and recovery metadata;
it must not be used to claim that an absent container is running.

## Who owns each app fact

`ApplicationStateService` builds one inventory from a usable Docker observation,
runtime views and durable jobs. `ApplicationInventoryService` reconciles these
with registrations, attestation, recovery plans and the catalog. The browser
reads `ApplicationView` through the shared `/api/application-state` query. A
refresh failure preserves the last successful snapshot with a warning. Without
a successful snapshot, app information is unavailable.

| What the user sees | Decision in Core | Consumer rule |
| --- | --- | --- |
| Installed | Current registration passes `ManagedAppAttestationService` and has a runtime | `managed` with runtime. A stopped app stays managed. Use `ApplicationViews.managedRuntimes` or the browser's `isManagedApplication` for controls and telemetry. |
| Found on this server | `ObservedServiceService` admits Docker and installation observations. Evidence describes the resource and its owner. | Found is evidence, independent of install eligibility. A matching foreign app can block install. An inferred hint alone does not. |
| Blocked | Conflict, failed registration or matched existing resource without applicable recovery | `blocked`. Explain the evidence and offer only actions supplied by Core, including any second-copy exception. |
| Recoverable | An applicable preflight plan exists | `recovery_required`. Review the plan. A completed job triggers refresh. Previous evidence cannot supply current controls. |
| Linked service | Legacy manual URL records remain dormant in this beta | No inventory row or controls from a shortcut. A catalog match still needs independent evidence to block installation. |
| Available or installing | No current ownership. Catalog eligibility, operation and actions determine the next step. | `available` alone grants no install action. An in-flight install may already have containers. |

### Shared services and Home shortcuts

A managed installation owns the runtime, data, permissions and backup history.
Trusted install flows can attach named Home shortcuts with stable IDs through
`AppLifecycleService`. Each row in `app_launchers` binds to the catalog ID,
installation ID and appliance ID. Inventory loads these bindings in one query
and exposes them only on the matching managed `ApplicationView`. A replacement
installation never inherits a shortcut by name. Shortcuts use the same open
action and management page as their service.

Detaching a shortcut removes only its binding. With no bindings Home shows
the standard app card. Both uninstall planning and execution check remaining
dependencies before stopping anything. The browser has no registration API.

### Reader map

| Fact and authority | Backend readers and checks | Browser readers |
| --- | --- | --- |
| Ownership and availability from the inventory | Application state and installed-app controllers, Discover, system summary, Access status, guardian, private access reconciliation, network diagnostics and the normalized host snapshot. Setup status checks observed resources for review. Install, recovery, settings, lifecycle, repair, update and uninstall recheck ownership or conflicts at execution. | Home shortcuts, My Apps grid/list and management, Discover list/detail, Access matrix, Settings access and backup counts, Activity telemetry, Diagnostics ownership and repair. Discover joins metadata by ID and withholds actions for an incomplete join. Setup uses server readiness and progress. |
| Launch from an enabled external `open` action | Inventory checks runtime readiness, operation and route. The installed-app and Discover views project the same decision. | Home, My Apps including Guide and Links, Discover and Access use `applicationOpenUrl`. `AppBrowserLink` also guards remote loopback. Other addresses are copyable diagnostics. |
| Progress from `AutarkOsJobService` | Job controller, application state operation projection, lifecycle, recovery, install, backup scheduler/report, restore planner, system operations and extension jobs | Header Activity and job details, app operations and recovery, Discover install, Access changes, Backups, Storage cleanup and Pro module operations. Activity history records past outcomes. |
| Capacity and usage from `StorageService` | System controller, support and normalized snapshot. Install and backup plans check target safety again. | Storage and cleanup review, Discover readiness, Home system summary, Settings and Backups destination information. Historical and orphaned data can outlive ownership. |
| Protection from `BackupProtectionPolicy` | Lifecycle runtime, backup report and contract, Storage and system summary use restore-point evidence. Archive, verification, simulation and restore paths check compatibility. | My Apps, Discover and Settings read runtime protection. Home reads summary, Storage reads per-app report state, Backups reads report and historical points. A schedule alone provides no protection. |

Storage and Backups join inventory images by ID for presentation. Their reports
have separate measurement times. Page aliases reuse the same readers. The Pro
module page uses module status and jobs. Extensions receive a normalized snapshot.
Neither the extension nor a companion client can grant ownership or actions.

Regression coverage lives in `ApplicationInventoryServiceTests`,
`ApplicationStateServiceTests` and the browser suites `application-state-freshness`,
`home-app-state` and `discover-action-contract`. When adding a reader, exercise
it with the same managed and foreign fixtures and with Open withheld.

## Action Feedback

The header **Activity** control has two views: **Now** renders canonical
recommendations and active jobs; **History** combines completed jobs with saved
action results. One compact bottom-right popup reports the latest result without
moving page content. Closing it does not delete the history entry. Details and job
steps expand inside the fixed-size popover; the full Activity log remains available.
History is one newest-first list, sorted by timestamp instants rather than strings
or date groups. Expanded entries include the year and browser-local timezone.
Recommendations can be dismissed without changing their underlying system state.
The unchanged notice stays hidden in that browser across reloads, and its text is
saved through the same History path as action results. Changed recommendations
appear again. Browser storage holds only dismissal preferences, not History.
Dismissed recommendations retain their action in the existing activity record;
expanded History entries reuse the live notice's action handler and confirmation
checks. Persisted actions are limited to internal pages and API operations.

The single popup viewport follows the active dialog/sheet's focus scope. A stable
portal target uses the browser's manual-popover top layer to avoid modal clipping
without covering its confirmation buttons. Opening Activity pauses the underlying
modal through Radix and returns focus without discarding form edits. Do not mount
separate Toasters in individual dialogs.

Ordinary action results are redacted and saved through the authenticated
`POST /api/activity/notifications` endpoint into the existing activity table.
Client receipt IDs make retries idempotent. Job notifications reuse durable job
records rather than creating a second history entry. Saving notification feedback
does not trigger another application refresh or mutation event. Logout feedback
is transient because the administrator session has already ended.

The popover shows up to 100 recent results, not an unlimited archive. Saved
receipts follow existing activity retention (30 days for routine results, 180 for
warnings/errors). If saving fails, the result stays in the current session with a
retry action; unsaved results cannot survive closing or reloading the browser.
Current page conditions use bounded context-chip popovers, not result banners.
First-load failures replace unavailable content; refresh failures preserve the
last confirmed content and explain its age. Field errors and destructive
consequences remain beside the relevant controls.

## Navigation And Local Detail

My Apps, Access, Backups, Storage, Activity Log and Diagnostics share one compact
operational header. Pages retain ownership of their actions and metrics; the
header only lays them out. Home, Discover and focused setup/Settings/Pro flows
keep their distinct compositions.

Storage, Activity Log and Diagnostics are always reachable in System navigation.
There is no global Basic/Advanced mode or server setting for disclosure. My Apps
Grid/List remains an independent layout preference. Access troubleshooting,
Storage technical details, Activity metrics and restore diagnostics use local
tabs or collapsed details. Required warnings and safety confirmations never
depend on opening technical detail.

Discover defaults to Starter apps, with local Ready apps / All apps and category
filters. Ready describes catalog support, not the current host's readiness to
install. Existing install previews, ownership checks and support warnings still
apply. Changing these filters does not change navigation or another page.

Install review uses the existing preview query keyed by app and setup answers.
Only a successful, valid preview for those choices enables confirmation; loading,
failed rechecks (including cached previews), and invalid choices cannot authorize
an install. The wizard renders the backend's plain-language plan sections, offers
retry on preview failures, and clears confirmation when the choices or plan change.
Discover sends the preview’s `planId` with the confirmed answers. The revision
covers the manifest, resolved plan, setup answers, storage location and saved
ownership marker. The host checks it at submission and under the installation
lock alongside fresh inventory. Managed apps use My Apps for changes.

An identical submission returns its original durable job, even after restart.
A new review creates a new attempt. The host never automatically replays a
partially applied install. Check My Apps for recovery before retrying.
A matching saved runtime can retain its installation ID. A foreign or
unreadable marker blocks replacement. Generated files are published individually
using same-directory staging. Registration, ownership, settings, setup answers
and job completion share one SQLite transaction. Docker and the filesystem
remain outside that transaction, so interrupted resources are preserved for
inspection and recovery.

## Guided installations

`GuidedInstallV1` is a package-private Java contract for a trusted adapter
compiled into a release. It adds no HTTP route, plugin loader or client-supplied
Compose input. The public beta has no guided apps. A compatible host must
explicitly allow the app on the guided list and exclude it from ordinary installs.

The adapter checks authorization again under the operation lock. The installer
requires a matching running job, local access and managed storage. It checks
inventory before reservation and the running installation identity before
adapter verification. Only then can the shared registration transaction commit.
An ordinary install cannot replace a reserved guided directory.

## Boundaries

- **Core is local-first.** It works without a cloud service, native mobile app,
  or Pro control plane.
- **Tailscale is optional private access.** It is preferred for remote access,
  but a local appliance remains useful when signed out.
- **Docker Compose is the runtime.** Autark-OS owns only resources it creates
  and labels; it does not become a general Docker dashboard.
- **SQLite is appliance state.** Flyway owns schema changes. Runtime code does
  not create or repair schema ad hoc.
- **Catalog manifests are declarative input.** They describe approved apps;
  they are not user-supplied arbitrary Compose execution.

## Security Model

The backend is privileged software because it can manage containers and data.
State-changing API routes require the local administrator session. Initial
claim and local recovery use intentionally narrow local-only flows. Docker
group access remains host-level authority, so it is an installation concern,
not a capability exposed to ordinary UI users.

Support reports redact sensitive values. Checksums detect accidental corruption
but do not, by themselves, prove who produced a release artifact. See
[Signed release artifacts](./security/release-signing.md) for the operator
procedure and current authenticity limitation.

## Beta Boundary

The architecture supports more than the controlled beta ships. The release
boundary is the single authoritative [controlled beta scope](./beta-scope.md):
Debian 12 amd64, the portable installer, local storage, and the approved app
roster. Other host combinations or retained compatibility APIs are not beta
certification.
