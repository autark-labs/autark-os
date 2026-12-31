# Autark-OS Architecture

This page describes CE on the development branch. See the [Compose project plan](roadmap.md) and [packaged templates](../backend/src/main/resources/projects).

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
  |- Compose templates, guided fields and reviewed deployment plans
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

1. **Discover** prepares a Compose plan from a template, an image or the owner’s
   YAML. Confirmation refers to a short-lived review. The queued job uses a
   unique installation ID. A template ID identifies only the catalog entry.
2. **Install** stages the labeled Compose document and generated values, then
   registers the installation in SQLite. The job runs Docker Compose under
   that identity. Failed image pulls leave a registered, stopped app that can
   be retried or removed.
3. **Operate** checks the saved revision, directory, file fingerprint and fresh
   Docker ownership before changing a deployment. An edit keeps its ID, keys
   and volumes. A failed file or database update restores the previous
   configuration. Docker and the filesystem are outside SQLite transactions.
4. **Recover** uses native app copies. A restore in place retains the existing
   identity. A separate copy gets a new identity and server-only access.
   Complete restore re-registers apps on a clean appliance and reapplies their
   access choices, Home visibility, restart preferences and running state.

## Who owns each app fact

| Fact | Authority | Rule for readers |
| --- | --- | --- |
| Installation and reviewed intent | SQLite `installed_apps` and `installed_app_settings`, written together by `ProjectRegistry` | The app ID joins settings, jobs, events, health, metrics, launchers and backups. Generated credentials stay in the restricted `.env` file. |
| Deployment | `ComposeProjects` renders `compose.yaml` for Docker Compose. | Files and containers alone cannot register an app. Mismatched ownership or changed files block controls. There is no directory import. |
| Readiness | Docker service and port observations plus the local HTTP check | A stopped app stays installed. A failed refresh marks the last usable snapshot stale. No successful snapshot means app information is unavailable. |
| Links | A shared `AppAccessRoute` built from the reviewed binding, live Docker ports and owned Tailscale Serve mapping | Use the server’s primary URL. For combined access, offer LAN separately. Withhold the private link until verified. Browsers on other machines cannot use server loopback. |
| Activity and repair | Durable jobs, observed health and app preferences | Refresh after the terminal job status commits. Complete backups and restores block changes across apps. Failed backups stay in Activity and leave repair available. |
| Recovery | `ProjectBackups` and the complete backup inventory | Native copies outlive the registered app. A complete backup cannot silently skip a blocked registration. The native scheduler owns the SQLite setting `appBackupSchedule`. |

`ApplicationStateService` joins these observations through `AppLifecycleService`
and `ApplicationInventoryService`. All screens consume `applications[]` from
`/api/application-state`. A blocked registration retains its `catalogAppId`
and reserves the template without exposing deployment controls. My Apps and
Activity share samples from `/api/discover/projects/usage`.
Each managed row includes its runtime and Compose
project. The Java `projects()` and browser `managedProjects()` helpers derive
their lists from those rows. Other services can be shown for review without
receiving management controls.

Home shortcuts in `app_launchers` belong to one installation and appliance.
Hiding a shortcut leaves the app in My Apps and keeps its services running.
Deleting an app removes its settings, health, metrics and launcher only after
Docker cleanup succeeds. A later install gets a fresh ID.

### Reader map

| Surface | Shared behavior |
| --- | --- |
| Home, My Apps, Discover and Access | Use the same IDs, operation state and verified links via `projectLinks`. Access changes use the normal Compose review and redeploy path. |
| Diagnostics, Settings, Activity and Pro | Read managed runtimes, access, health and jobs from application state. Telemetry samples are collected on demand from owned containers. |
| Storage, Backups and updates | Join by installation ID. Volume measurements and backup copies have their own observation times. |
| Guardian | Recheck ownership and app settings before repair. Never restart a stopped app or treat planned backup downtime as failure. |

When changing registration or a consumer, run `ApplicationRegistrationTests`
against real SQLite, the Compose edit and backup tests, and the affected browser
flows. Check a managed, stopped and blocked app, including cases where Open is
withheld. Keep the single-inventory serialization assertion.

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

Discover and My Apps share guided form and Compose editing controls.
The review shows the proposed deployment, changes and access before approval.
A changed revision requires a new review. Jobs report progress through Activity
and the app card.

## Boundaries

- **Core is local-first.** It works without a cloud service, native mobile app,
  or Pro control plane.
- **Tailscale is optional private access.** It is preferred for remote access,
  but a local appliance remains useful when signed out.
- **Docker Compose is the runtime.** Autark-OS owns only resources it creates
  and labels; it does not become a general Docker dashboard.
- **SQLite is appliance state.** Flyway owns schema changes. Runtime code does
  not create or repair schema ad hoc.
- **Discover uses Compose templates.** Bundled and community templates, direct
  images and owner YAML use the same review and deployment path. Storage reads
  saved manifests only to verify old folders before orphan cleanup.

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
