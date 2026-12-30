# Community Edition roadmap

Community Edition (CE) should make it easy to build your own homelab. Pick the
apps you want, see what each will change and keep using your server while they
install. App choice, advanced controls, local export and manual recovery stay
in CE. Pro will focus on making selected apps work together for a household,
including guided setup, shared access, maintenance and recovery.

**Current beta.** Discover allows 35 of 49 bundled definitions. FreshRSS,
Homepage and Syncthing are starter suggestions. Qualification is pending.
The [beta scope](beta-scope.md) remains authoritative. Beta.28 includes the install queue and dashboard opt-in. Discover defaults to bundled apps. Owners can
[enable the signed Community channel](first-run.md#try-community-apps)
or approve local snapshots. No new app has earned a Verified label.

## Available in beta.28

### Find and connect to Community apps

In Discover, choose **Community apps**. With
[revision 4](https://github.com/autark-labs/community-catalog/releases/tag/catalog-4)
on Debian 12 AMD64, beta.28 can read 62 listings including GHCR images
and recipes with managed user and folder settings. Beta.27 can read 50.
Filter by category, publisher or source. For a server-only app, **Connection
steps** explains private SSH access. These listings count supported plans.
Each app still needs individual testing for login, data and recovery.

### Queue installs and keep browsing

For example, approve FreshRSS, then add Homepage and Syncthing while FreshRSS
downloads. Check progress on each card or in Activity, even after leaving
Discover or refreshing. Cancel a waiting install or retry a failed one. If
Homepage fails, Syncthing can still proceed when safe.

The server runs one install at a time in approval order to limit load on
small hosts. It remembers waiting jobs across restarts and prevents duplicate
installs. An interrupted running job requires review. Each plan gets a fresh
check for conflicts, permissions, ports and storage before it runs. Changes
that affect consent require another review. An app may still need account
setup after the install finishes.

### Open a separate community catalog

Prefer an explicit recipe for each app. Provider data can help pin releases,
but a published port alone does not tell us how to set up the app. In a
50-image sample per provider, 26 LinuxServer.io and one Docker Official
Image yielded plausible browser plans under the pilot rules. These were
dry runs. A recipe author still checks prerequisites and persistence.

The [community catalog](https://github.com/autark-labs/community-catalog) has a recipe helper, validation,
review plans and a signed release tool. The initial recipes are IT-Tools,
Adminer, draw.io, Homebox and OpenSpeedTest. Owners can also maintain private recipes
with a separate approval hash. Both paths use Discover and the install queue.
The first scope is a single HTTP container. Recipes can request
[generated secrets](development.md#generated-recipe-secrets) by name. User-supplied
environment values remain out of scope. [Homebox PR #1](https://github.com/autark-labs/community-catalog/pull/1)
exercised the hosted contributor workflow with persistent storage. The first
live pilot exposed a missing Homebox API key pepper.
[Catalog revision 2](https://github.com/autark-labs/community-catalog/releases/tag/catalog-2)
requests it from Core. On Debian 12 AMD64, a clean Homebox 0.27.1 install
retained the inventory and an existing API key through restart, removal
with data retained, reinstall and a cold guest boot. Backup recovery
and a contribution from an independent author remain open.

## What the labels will mean

| Label | What to expect | Where to get help |
| --- | --- | --- |
| Community | A contributed definition passes basic checks. Use at your own risk. Login, remote access and recovery may be untested. | Report definition issues to the catalog contributors. Use the upstream project for app setup and behavior. |
| Autark Verified | Autark records meaningful first use, restart, removal with data retained and recovery with populated data for a specific version and host architecture. | Autark handles defects in the documented integration within its tested scope. |
| Custom | An owner supplies a definition and reviews its permissions. The owner maintains it. | Use the upstream project and the owner's own test results. |

All three belong in CE. Discover should show who supplied an app, whether
it can be installed here and which checks actually passed. Report access,
backup, restore and update support separately. Show **Unknown** where evidence
is missing. A successful start alone cannot establish that you can sign in
or restore your data. Pro integration is a separate choice.

For every source, preview network access, storage and permissions. Reject
privileged containers, Docker socket access, arbitrary host mounts, host
networking, install scripts and raw Compose submissions by default. Never
expose an app publicly without explicit approval. Keep app data on removal
unless the owner separately chooses deletion.

## How the catalog will grow

1. Keep testing the [Community install policy](development.md#community-install-policy).
   Discover shows permissions and unknowns, links upstream and asks for
   consent again when the plan changes. In the five-app pilot, a port conflict
   blocked one install. The queue continued and a fresh approval succeeded.
2. The [hosted release](https://github.com/autark-labs/community-catalog/releases/latest)
   is signed independently of Core. Opted-in hosts verify and cache it,
   refresh hourly, and show freshness and changed permissions in Discover.
   An expired index cannot authorize installs. Installed recipes remain
   pinned. Arrange long-term signing key custody and renew before expiry.
3. Revision 3 reached 50 Community listings. Track independent contributor
   effort separately while growing toward 100–150 useful apps. Only a subset
   will carry verification.
4. Expand through [shared provider requirements](development.md#provider-requirements)
   with explicit permission review. Prioritize supported storage and settings
   from rejected recipes. Keep additional network ports under separate review.
5. [Guided Custom recipes](first-run.md#create-a-private-custom-app) are in
   Core development after beta.28. Each new recipe has a separate approval,
   contribution export and reversible withdrawal. Test more self-hosted
   apps within the single-container policy before expanding permissions.
