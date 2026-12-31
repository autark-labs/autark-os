# Community Edition · Docker Compose projects and YAML forms

CE helps an owner run a homelab. A contributor describes a project once. An owner can answer a few questions, review the effects and deploy without writing YAML. Experienced owners can start with an image or bring a Compose project. The same project model drives all three paths.

Each approved install gets a unique SQLite registration. Compose deploys that registration. All pages share the resulting [application state](architecture.md#who-owns-each-app-fact), including its verified links and repair choices.

This is the CE development plan. [The beta manual](first-run.md) describes the released product. Its catalog formats, counts and limits are release facts only. Discover reads [packaged templates](../backend/src/main/resources/projects) and accepts images and pasted YAML through one review. My Apps and Home use the projects in the shared application snapshot. Community projects ship as a bundled snapshot. An operator can also supply a reviewed snapshot independently of the Core build.

The development build supports up to eight services, one optional HTTP endpoint, named volumes and generated credentials. Removing containers retains project files, named volumes and secrets. For each directory that must survive removal, declare a named volume. Docker can replace anonymous volumes when the app starts again. Use [Backups](backups-and-recovery.md) for local copies of app settings, keys and named volumes. Server-only access is the default. Only enable LAN access on a trusted network after reviewing upstream authentication needs.

## Community publishing

The [Community development channel](https://github.com/autark-labs/community-catalog/tree/development/projects) uses one folder per project. Contributors supply `compose.yaml` and optional `autark.yaml`. Discover infers the web service from the single published port when omitted. Omit ports for a background service.

For the test channel, review the exact catalog commit and run `git archive --format=zip -o community.zip <commit> projects/` in that checkout. Set `AUTARK_COMMUNITY_ARCHIVE` to the absolute path of this trusted local ZIP for the backend process and restart Autark. Check the startup log for the Community count and look up the new listing in Discover. This is a manual, unsigned channel. There is no automatic download or update.

The ZIP replaces the complete Community selection. It cannot override other bundled projects. Core checks the form and renders every project without running Docker. If any project is incompatible, the startup log reports the rejected IDs and Core uses its packaged catalog. Unset the variable and restart to restore the packaged selection. Changing the catalog never redeploys installed apps or changes their saved Compose, access or data. Removing a listing only affects new installs.

## Installing an image

In **Discover → Add your own → Use an image**, enter an app name and image reference. Use the image’s documentation for its HTTP port, folders and environment values. Leave the port blank for a background service. Put each container folder on its own line. Autark gives each one a named volume. Use one `NAME=value` per line and `TOKEN=${APP_TOKEN}` for a generated secret.

**Advanced settings** lets you choose the server port for a web app, change when it restarts and limit CPU or memory. Defaults are an automatic port, restart unless stopped and no resource limits. You can inspect or edit the generated Compose file before approval.

Review checks the local image first and may ask the registry for its supported platforms. It does not pull layers or run the image. Missing metadata, including a single manifest with no platform list, leaves compatibility unknown. A mismatch needs your acknowledgement. No check guarantees that the app will start.

## App access

Choose who can open the app during install or in **My Apps → Manage → Edit settings → Review** (use **Edit Compose** for owner-managed projects). Access changes require approval and redeploy.

- **Only on this server** keeps the web port on loopback. A browser on another device must change access first.
- **On my home network** publishes HTTP on the server’s LAN address. Anyone who can reach it may see the setup screen. When the dashboard uses a different address, Manage shows a link to try from the home network. A VM or reverse proxy may have a different route.
- **Privately with Tailscale** keeps HTTP on loopback and requests a Tailscale Serve HTTPS link on the same port. Connect the server in Access and enable MagicDNS and HTTPS first. Devices allowed by the tailnet policy can reach the setup screen. Stopping the app withdraws its managed link when possible. If Tailscale is offline, the app still stops and you can back it up. The port stays reserved. Reconnect Tailscale and use **Retry link removal** in Manage. Removal requires verified link cleanup. Starting the app requests the link again.
- **Home network and Tailscale** publishes the app on its LAN address and on loopback for Tailscale Serve. **Open** uses the verified private link. The home network link is available separately. Switching to Tailscale alone removes the LAN binding.

Autark checks Docker port bindings and private links. A working route still depends on the client network, permissions and app readiness. Apps without a web port show internal ports reported by Docker. These are hints for services in the same project, not public endpoints.

## Editing installed apps

Open **My Apps → Manage**. Choose **Edit settings** to change the name, server port or available form fields. Choose **Edit Compose** for direct changes to the installed configuration. Both paths start from the saved project. Opening the editor and cancelling leaves the form available. Approving a Compose install or a switch to YAML makes you responsible for future edits once the configuration is saved. Autark stops generating a settings form for that app. It still manages access, lifecycle, named volumes and generated keys. Review network access and storage, expand **Technical details** to inspect the proposed Compose file, then choose **Redeploy**.

Redeploy starts the app, even if it was stopped. It keeps the same project, named volumes and generated secrets. Service names, volume bindings and generated key references must stay in place. Back up first. Container-only files can disappear, and switching images may change data formats. If Compose cannot apply the change, Autark restores the previous configuration and attempts to restart the previous services. This cannot undo a database migration.

## Storage and removal

**Storage** shows the capacity of the drive that holds Docker volumes. Other files and images can also occupy this drive. Each app’s saved folder total covers its named volumes. An unavailable measurement means Autark could not verify the folders or read their contents. Create manual backups from **Backups** or **My Apps**. Set up automatic copies for selected apps or the entire installation in **Backups → Schedule**. **Complete backups** groups the same app copies with Autark preferences and the schedule for recovery on a clean installation.

**Remove containers** keeps the app in My Apps with its saved folders, keys and port reserved. **Delete app permanently** also removes its saved folders, settings, and generated keys. Deleting an app removes it from the schedule and keeps its backups. After deletion you can install a fresh copy from Discover. This action is available even if the initial download failed.

## Troubleshooting a project

Check **Activity** for deployment failures such as an unavailable image, an occupied port or insufficient storage. If a container was created, open **My Apps → Manage → Service logs** and select the affected service. The viewer fetches up to 80 recent lines on demand. Use **Refresh logs** to read the latest output. Removing containers also removes access to their logs.

Logs come from the app. Autark filters common credential patterns and generated keys, but the output can contain personal data. Review it before sharing. Removing containers is not a recovery procedure.

## Product boundary

- **Compose** defines images, services, networks, dependencies, ports and volumes. A multi-service project is one app with per-service logs.
- **Contributors** supply standard `compose.yaml` plus optional `autark.yaml` and an optional icon. Metadata describes labels, types, defaults, required and advanced fields, generated secrets, the main endpoint and upstream guidance. No code in Core should name a contributed app.
- **CE** owns input validation, protected settings, port and storage allocation, access choices, review, queued deployment, status, logs, lifecycle, backup and recovery. Use a single generic form. Skip empty forms. Running, reachable and usable are distinct claims.
- **Owners** choose who can reach the project and handle accounts and workflows inside the upstream app. Advanced control includes environment, volumes, ports, restart behavior and resource limits. Show changes and preserve data across edits.
- **Pro** owns curated application combinations, household identity, bespoke onboarding, coordinated maintenance and guided recovery.

## Three ways in

1. **Catalog.** Resolve a contributed Compose project. Collect missing inputs with a small typed form. Autark manages the generated configuration. Let the owner inspect it with secrets redacted.
2. **Image.** Accept compatible image references without a catalog or provider allowlist. Treat registry hints as suggestions. Ask for missing ports, folders and environment values. HTTP is optional.
3. **Compose.** Validate pasted or edited YAML. Explain unsupported directives before applying anything. Explicitly hand control to the owner when switching from guided mode. Stop guided rewrites at handoff. Do not build round-trip conversion.

An image reference never grants host permissions. Review storage and access before deployment. Deny unsupported features, privileged execution, Docker socket access, arbitrary host mounts, host networking, embedded installer scripts and silent public exposure. Keep owner data, private values and foreign resources safe. Catalog refresh never executes a project.

## Delivery order

| Story | Outcome | Acceptance |
| --- | --- | --- |
| CE-A | Compose and YAML contract | One validator renders all five projects. Reject invalid bindings and unsafe directives before Docker. Check output with Compose. |
| CE-B | Generated form | Skip empty forms, collect owner values, hide advanced defaults, keep generated secrets stable and show a redacted review. |
| CE-C | Reachable endpoints | Offer server-only, LAN and configured private access. Verify a browser link from another device, report headless endpoints and explain unreachable routes. No routine SSH. |
| CE-D | Image entry | Create an editable project from an image reference, including a headless service. |
| CE-E | Advanced Compose and lifecycle | Review a diff, validate, approve and manage a stack as one app. Keep per-service logs and retained data. |
| CE-F | Community publishing | Prove one independent contribution through a test channel without a Core change. Migrate compatible projects and report exceptions. |
| CE-H | Backup and recovery | Historical portable export experiment. Superseded by CE-R1. |
| CE-G | Pilot decision | [Five-project results](ce-pilot.md) are ready for owner review. Stop expanding the generic workflow unless a shared blocker or safety issue emerges. |
| CE-I | Release stabilization | Show manual backup guidance and Docker storage. Block unsafe server removal, allow confirmed permanent app deletion, and let private apps stop offline. |

## CE recovery milestones

Use one native copy operation for every backup. The development reset drops old backup records and formats. There is no compatibility layer. A new backup always adds a restore point. Removing an app leaves its backups available.

| Story | Outcome | Acceptance |
| --- | --- | --- |
| [CE-R1](https://app.notion.com/p/447c8a020daf81548a04d59e7b856a25) | Native application backups | Each manual backup creates a new local copy of settings, generated secrets and named volumes outside the app. Use one engine from My Apps and the Backups explorer. Retire both old systems without backward compatibility. Save Vaultwarden 30 times, restore an older copy in place and as a separate app, then delete a single copy. Keep history after app deletion. No local password or manual stop. Resume only running apps even on failure. Verify desktop and mobile flows. |
| [CE-R2](https://app.notion.com/p/447c8a020daf81cda22ac7cdca884cd3) | Scheduled backups | Use the native engine on an hourly, daily or weekly schedule for selected apps. Support a configured backup destination, show the next run and record each result. Test due windows across a restart. Keep manual copies until explicitly deleted. Apply user-selected age, count or unlimited retention only to scheduled copies. Report unavailable storage. |
| [CE-R3](https://app.notion.com/p/447c8a020daf81c7acd9fb2092d0cd15) | Complete Autark-OS backup and restore | Run complete backup manually or on a schedule. Save Autark configuration and the app inventory with one group of individually restorable copies. Process apps sequentially. Restore one member or the whole set on a clean Autark installation. Reuse the exact copies in each app folder. Flag incomplete sets and keep successes when any app fails. Check restored access and settings. |
| [CE-R4](https://app.notion.com/p/447c8a020daf819881bcf0af6c7f38ad) | Prove complete recovery on clean Debian | Recover a real multi-app Autark installation from a complete backup on clean Debian. Document the recovery steps and any external prerequisites. Verify settings, running state, app records, existing secrets, usable endpoints, schedules and persisted data after a reboot. [Verified on clean Debian](backups-and-recovery.md#recovery-rehearsal) with three apps on 2026-12-31 UTC. |

## Five-project stopping rule

| Project | Question |
| --- | --- |
| IT-Tools | Can an owner go straight to review without configuration? |
| Homebox | Can a generated secret and data survive recreation together? |
| Gogs | Can owner inputs change service configuration through an ordinary form? |
| PostgreSQL-backed web app | Can multiple services share settings and persist data with only the web endpoint exposed? |
| Mosquitto | Can CE manage a broker without inventing a browser link? |

Record rendering, Compose validation, deployment, actual use, restart, data retention where relevant and safe removal separately. Five examples test different shapes. They cannot establish an 80–90% catalog success rate.

Use the five shapes as regression cases when changing the renderer. No per-app installer code, certification backlog, provider generators, universal gateway, catalog quota, executable configuration language or mandatory bespoke workflow tests. Add platform capability for a demonstrated shared gap or safety issue. Leave individual setup to the project and its upstream guide.
