# Recovery map for the controlled catalog

Use this with the [scope](beta-scope.md) and [owner recovery steps](backups-and-recovery.md#restore-safely). Each heading links to the release definition. Entries describe defaults, never observed installations. A tag can move. Record the actual image ID, service UID/GID, file owners and modes before each trial. Environment IDs are requests, not proof of effective identity.

* [Setup](../backend/src/main/java/com/autarkos/discover/DiscoverSetupService.java) takes display name, access, managed storage, backup policy and browser port (auto by default). Only Jellyfin adds a candidate-specific input. The remaining setup below happens upstream. Treat initial logins as temporary and rotate before sharing.
* [Compose](../backend/src/main/java/com/autarkos/marketplace/install/ComposeRenderer.java) uses `unless-stopped` throughout. Each row gives default container / project, published ports and **all** cold-copy keys → container targets under that app’s runtime root. Check [saved mounts and fresh observations](../backend/src/main/java/com/autarkos/marketplace/install/ManagedStorageContractService.java) and current instance, app instance and project labels. Never infer ownership from the name. Paths can be customized.
* [Startup](../backend/src/main/java/com/autarkos/marketplace/install/InstallStartupChecker.java) needs ready containers and, when configured, [local HEAD](../backend/src/main/java/com/autarkos/marketplace/install/AppAccessChecker.java) at the probe URL (200–499, even 404). The declared path below is metadata. A private link, upstream login, integrity and write access each need separate proof.
* For every row choose Backups → Details, verify scope and time, review Restore app and its checkpoint, then confirm. Require the previous running or stopped state after backup and restore. Deliberately start a stopped app only after recording that result. Follow the row’s recovery check in a fresh client. On failure retain both generations and the checkpoint, stop external writers and use Diagnostics. No external service, client cache, unmanaged folder or whole machine is covered. The row names a particular limit or dependency. These are proposed checks, with no evidence of successful owner recovery.

## Single directory with account or database state

### [Actual Budget](../backend/src/main/resources/catalog/apps/actual-budget/manifest.yaml)

Require private HTTPS, initialize the server and sync a budget. After recovery open the synced budget with its original credentials. **Outside the copy** — unsynced browser edits and bank feeds.

- `actual-budget` / `autark-os-actual-budget` · private · 5006:5006 · http / · 180 s
- Tag `actualbudget/actual-server:26.6.0`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/actual-budget` · `data` → `/data`

### [Gitea](../backend/src/main/resources/catalog/apps/gitea/manifest.yaml)

Choose SQLite3 under /data and create the first admin. After recovery clone from the server and check issue history. **Outside the copy** — external DBs, developer clones and SSH clients.

- `gitea` / `autark-os-gitea` · local-and-private · 3002:3000, 2222:22 · http / · 240 s
- Tag `gitea/gitea:1.26.4`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/gitea` · `data` → `/data`

### [Gotify](../backend/src/main/resources/catalog/apps/gotify/manifest.yaml)

Rotate the administrator password, register sender and receiver. After recovery sign back in and read an old message before sending another. **Outside the copy** — client notification caches and Core activity.

- `gotify` / `autark-os-gotify` · private · 18007:80 · http / · 300 s
- Digest `gotify/server@sha256:44fc5bbd1c0618878e33073d38c2c13126b48f245c3fe12236b1da48eb203b86`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/gotify` · `data` → `/app/data`

### [Grocy](../backend/src/main/resources/catalog/apps/grocy/manifest.yaml)

Rotate the default admin login, define a pantry and units. After recovery check stock transactions and product photo. **Outside the copy** — receipts on a phone.

- `grocy` / `autark-os-grocy` · private · 18005:80 · http / · 300 s
- Digest `lscr.io/linuxserver/grocy@sha256:3c1ce96cb2d0f0c7ea0c2e0b89f5769be7f2f102204fbeef87aeef56afd6036e`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/grocy` · `config` → `/config`

### [Mealie](../backend/src/main/resources/catalog/apps/mealie/manifest.yaml)

Replace the default email and password, keep SQLite local and signup off. After recovery open the local recipe with the changed login. **Outside the copy** — email delivery, identity provider and remote recipe source.

- `mealie` / `autark-os-mealie` · private · 18011:9000 · http / · 300 s
- Digest `ghcr.io/mealie-recipes/mealie@sha256:8b02290f4d1806f02acac6f25f6d48a3c965612fda1f8e914d5af533276f8688`
- ALLOW_SIGNUP=false, PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/mealie` · `data` → `/app/data`

### [Memos](../backend/src/main/resources/catalog/apps/memos/manifest.yaml)

Create the first account, keep personal notes private. After recovery verify author, visibility and local attachment. **Outside the copy** — remote embeds.

- `memos` / `autark-os-memos` · private · 5230:5230 · http / · 180 s
- Tag `ghcr.io/usememos/memos:0.29.1`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/memos` · `data` → `/var/opt/memos`

### [Trilium Notes](../backend/src/main/resources/catalog/apps/trilium/manifest.yaml)

Initialize the database and set a password. After recovery unlock and follow a note link to its attachment. **Outside the copy** — desktop replicas.

- `trilium` / `autark-os-trilium` · private · 18008:8080 · http / · 300 s
- Digest `triliumnext/trilium@sha256:be93e82699b12950ac4e2e7b565ce092fe215b8dd6ddfc47921e37b49e6a0e8b`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/trilium` · `data` → `/home/node/trilium-data`

### [Uptime Kuma](../backend/src/main/resources/catalog/apps/uptime-kuma/manifest.yaml)

Create an admin and a monitor for an approved endpoint. After recovery open pre-backup history before accepting new probes. **Outside the copy** — endpoint and external DB.

- `uptime-kuma` / `autark-os-uptime-kuma` · local-and-private · 3001:3001 · http / · 180 s
- Tag `louislam/uptime-kuma:2.4.0`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/uptime-kuma` · `data` → `/app/data`

### [Vaultwarden](../backend/src/main/resources/catalog/apps/vaultwarden/manifest.yaml)

Use private HTTPS, register a disposable account and sync. After recovery unlock from a fresh client and decrypt a test item. **Outside the copy** — client vault caches, master password knowledge and external DB.

- `vaultwarden` / `autark-os-vaultwarden` · private · 8090:80 · http /alive · 180 s
- Tag `vaultwarden/server:1.36.0`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/vaultwarden` · `data` → `/data`

### [changedetection.io](../backend/src/main/resources/catalog/apps/changedetection-io/manifest.yaml)

Secure the dashboard and configure an HTTP watch. After recovery read earlier diffs before resuming polling. **Outside the copy** — source page, notification provider and optional browser worker.

- `changedetection-io` / `autark-os-changedetection-io` · private · 18004:5000 · http / · 300 s
- Digest `ghcr.io/dgtlmoon/changedetection.io@sha256:096dae27b5d677b89f0e810fff95a70403271aa3ff3b6437952d2db9be7e74c5`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/changedetection-io` · `data` → `/datastore`

## Configured sites, file spaces and launchers

### [DokuWiki](../backend/src/main/resources/catalog/apps/dokuwiki/manifest.yaml)

Finish the installer, set admin and ACLs. After recovery check page history, uploaded image and restricted access. **Outside the copy** — remote media.

- `dokuwiki` / `autark-os-dokuwiki` · private · 18006:80 · http / · 300 s
- Digest `lscr.io/linuxserver/dokuwiki@sha256:c2d3125e994e9d508f39af4ee04caf4ee07a47149305974d3275febd3b81a45d`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/dokuwiki` · `config` → `/config`

### [Flatnotes](../backend/src/main/resources/catalog/apps/flatnotes/manifest.yaml)

Restrict tailnet membership because there is no app login. After recovery read and edit Markdown from a second authorized client. **Outside the copy** — tailnet policy.

- `flatnotes` / `autark-os-flatnotes` · private · 18022:8080 · http / · 300 s
- Digest `dullage/flatnotes@sha256:ca4b40ee7491aabf6b52bbb20ab140145cb96981d4b3fe96ab1e797ac6cd93e5`
- FLATNOTES_AUTH_TYPE=none, PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/flatnotes` · `data` → `/data`

### [Grav](../backend/src/main/resources/catalog/apps/grav/manifest.yaml)

Create an administrator under /admin and edit a page. After recovery review source and rendered page. **Outside the copy** — public DNS and publication.

- `grav` / `autark-os-grav` · private · 18018:80 · http / · 300 s
- Digest `lscr.io/linuxserver/grav@sha256:317c5ad9897bd47349d99be49550020824fbfdbf5be63ef014b134fc00d56c0e`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/grav` · `config` → `/config`

### [Heimdall](../backend/src/main/resources/catalog/apps/heimdall/manifest.yaml)

Restrict access and add a tile without internal requests. After recovery inspect its title, URL and icon. **Outside the copy** — destination services.

- `heimdall` / `autark-os-heimdall` · private · 18010:80 · http / · 300 s
- Digest `lscr.io/linuxserver/heimdall@sha256:4c2b77d7e391ac794ee7504839ed699a7f98309f853670ee45a7712a14c41001`
- PUID=1000, PGID=1000, ALLOW_INTERNAL_REQUESTS=false
- `/var/lib/autark-os/apps/heimdall` · `config` → `/config`

### [Homepage](../backend/src/main/resources/catalog/apps/homepage/manifest.yaml)

Edit managed dashboard YAML on the host and check allowed hosts. After recovery check the saved group and bookmark against the YAML. **Outside the copy** — linked apps and generated Compose settings.

- `homepage` / `autark-os-homepage` · local-and-private · 3003:3000 · http / · 180 s
- Tag `ghcr.io/gethomepage/homepage:v1.13.2`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/homepage` · `config` → `/app/config`

### [SilverBullet](../backend/src/main/resources/catalog/apps/silverbullet/manifest.yaml)

Finish browser setup and link two pages. After recovery navigate between both pages after a fresh load. **Outside the copy** — unsynced offline edits.

- `silverbullet` / `autark-os-silverbullet` · private · 18012:3000 · http / · 300 s
- Digest `ghcr.io/silverbulletmd/silverbullet@sha256:e36808c27717e6c1d97e2421d6da263a16f273db91768bec2c227f28a9759086`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/silverbullet` · `data` → `/data`

## Multiple roots that must agree

### [FreshRSS](../backend/src/main/resources/catalog/apps/freshrss/manifest.yaml)

Complete web setup, create an account and subscribe. After recovery inspect saved article state and extensions before refresh. **Outside the copy** — feed publisher and mobile cache.

- `freshrss` / `autark-os-freshrss` · local-and-private · 8086:80 · http / · 240 s
- Tag `freshrss/freshrss:1.29.1`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/freshrss` · `data` → `/var/www/FreshRSS/data`, `extensions` → `/var/www/FreshRSS/extensions`

### [Gokapi](../backend/src/main/resources/catalog/apps/gokapi/manifest.yaml)

Use /setup with local storage, local login and the exact private URL. After recovery use an unexpired test link on the same network. **Outside the copy** — recipient copies, external storage and elapsed expiry time.

- `gokapi` / `autark-os-gokapi` · private · 18014:53842 · http / · 300 s
- Digest `f0rc3/gokapi@sha256:7303dc0e658b8442f00d8363937ac0ffca3b4690930801b47aac6c0631d0cbcf`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/gokapi` · `data` → `/app/data`, `config` → `/app/config`

### [Kanboard](../backend/src/main/resources/catalog/apps/kanboard/manifest.yaml)

Change the default password and create a project with plugin installation off. After recovery check the board and its file, then verify custom certificates separately. **Outside the copy** — mail relay and external plugins.

- `kanboard` / `autark-os-kanboard` · private · 18021:80 · http /healthcheck.php · 180 s
- Digest `kanboard/kanboard@sha256:8df6c4339134b6c196da9a262daa42ab8ce395f528a48d4a3dd7038c296f34c1`
- PLUGIN_INSTALLER=false, effective UID/GID unknown
- `/var/lib/autark-os/apps/kanboard` · `data` → `/var/www/app/data`, `plugins` → `/var/www/app/plugins`, `certs` → `/etc/nginx/ssl`

### [Stirling PDF](../backend/src/main/resources/catalog/apps/stirling-pdf/manifest.yaml)

Rotate the initial admin login before processing a harmless PDF. After recovery check saved settings and rerun the document operation. **Outside the copy** — client exports and any guarantee of temporary work retention.

- `stirling-pdf` / `autark-os-stirling-pdf` · private · 8095:8080 · http / · 240 s
- Tag `stirlingtools/stirling-pdf:2.14.0`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/stirling-pdf` · `config` → `/configs`, `work` → `/usr/share/tessdata`, `pipeline` → `/pipeline`, `custom-files` → `/customFiles`, `storage` → `/storage`

### [Wallos](../backend/src/main/resources/catalog/apps/wallos/manifest.yaml)

Initialize the account, add a subscription and upload a logo. After recovery check amount, recurrence and the original logo. **Outside the copy** — provider billing and email.

- `wallos` / `autark-os-wallos` · private · 18020:80 · http / · 300 s
- Digest `bellamy/wallos@sha256:0f049dbab45b9f8e8d43b84fd1b77ef9e55909bd1a384a0f4fe8597ab68a1d5d`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/wallos` · `db` → `/var/www/html/db`, `logos` → `/var/www/html/images/uploads/logos`

### [Wiki.js](../backend/src/main/resources/catalog/apps/wikijs/manifest.yaml)

Keep SQLite, set site URL, administrator and page permissions. After recovery check both content and ACLs, then review the site URL. **Outside the copy** — external identity and DNS.

- `wikijs` / `autark-os-wikijs` · private · 18009:3000 · http / · 300 s
- Digest `lscr.io/linuxserver/wikijs@sha256:1cbb7cd39f62b12025b6cb5fea4f95629833162c72bf0604c568090f343c8665`
- PUID=1000, PGID=1000, DB_TYPE=sqlite
- `/var/lib/autark-os/apps/wikijs` · `config` → `/config`, `data` → `/data`

## Library bytes plus catalog and reader state

### [Audiobookshelf](../backend/src/main/resources/catalog/apps/audiobookshelf/manifest.yaml)

Create admin, select /audiobooks and /podcasts and verify WebSocket access. After recovery play offline sample bytes and resume the original listener. **Outside the copy** — remote podcast feed and device downloads.

- `audiobookshelf` / `autark-os-audiobookshelf` · private · 18001:80 · http / · 300 s
- Digest `ghcr.io/advplyr/audiobookshelf@sha256:3528a93b6442ffe54bd46771bbbab7c97084e1101071586d9dc2254f30bb4358`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/audiobookshelf` · `config` → `/config`, `metadata` → `/metadata`, `audiobooks` → `/audiobooks`, `podcasts` → `/podcasts`

### [Jellyfin](../backend/src/main/resources/catalog/apps/jellyfin/manifest.yaml)

Choose create_new or later for jellyfinMediaFolder, create admin and select /media. After recovery verify playback and per-user progress, independent of cache. **Outside the copy** — other libraries and remote metadata providers.

- `jellyfin` / `autark-os-jellyfin` · local-and-private · 8096:8096 · http /health · 240 s
- Tag `jellyfin/jellyfin:10.11.11`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/jellyfin` · `config` → `/config`, `cache` → `/cache`, `media` → `/media`

### [Kavita](../backend/src/main/resources/catalog/apps/kavita/manifest.yaml)

Create admin, copy books to the managed books directory and select /data. After recovery open a book at the saved page. **Outside the copy** — existing host libraries elsewhere.

- `kavita` / `autark-os-kavita` · private · 18003:5000 · http / · 300 s
- Digest `lscr.io/linuxserver/kavita@sha256:2842f1c0882b9d0ce3103420eea0a90b27e4537ff29f87b1471cdd752e936837`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/kavita` · `config` → `/config`, `books` → `/data`

### [Komga](../backend/src/main/resources/catalog/apps/komga/manifest.yaml)

Create admin, copy a comic into managed data and select /data. After recovery check series order and reading position. **Outside the copy** — reader device downloads.

- `komga` / `autark-os-komga` · private · 18013:25600 · http / · 300 s
- Digest `gotson/komga@sha256:9cf102f5fb78e2e020700c53eca757e4f4d4e347121b0a16380822760337cca9`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/komga` · `config` → `/config`, `data` → `/data`

### [Navidrome](../backend/src/main/resources/catalog/apps/navidrome/manifest.yaml)

Create admin, populate /music and scan. After recovery play a playlist item and verify favorites. **Outside the copy** — remote streams and external libraries.

- `navidrome` / `autark-os-navidrome` · private · 18002:4533 · http / · 300 s
- Digest `deluan/navidrome@sha256:38dc2727bfcfd5ede290f8ada114fc90368146f265ae4701ddddbcbe2a44ee52`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/navidrome` · `data` → `/data`, `music` → `/music`

## Remote services, peers and queued work

### [Prowlarr](../backend/src/main/resources/catalog/apps/prowlarr/manifest.yaml)

Configure permitted indexers and manually add app connections. After recovery check saved mappings before testing connectivity. **Outside the copy** — indexer service, Sonarr and Radarr.

- `prowlarr` / `autark-os-prowlarr` · local-and-private · 9696:9696 · http / · 240 s
- Tag `lscr.io/linuxserver/prowlarr:version-2.4.0.5397`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/prowlarr` · `config` → `/config`

### [Tautulli](../backend/src/main/resources/catalog/apps/tautulli/manifest.yaml)

Sign into Plex and select an existing server. After recovery confirm history before reconnecting. **Outside the copy** — Plex server, account and media.

- `tautulli` / `autark-os-tautulli` · private · 18019:8181 · http / · 300 s
- Digest `lscr.io/linuxserver/tautulli@sha256:c66d3afa8f7a701a48dd1b1f57b22eca0483d895d670fe11ecff783f6a9bbd73`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/tautulli` · `config` → `/config`

### [Syncthing](../backend/src/main/resources/catalog/apps/syncthing/manifest.yaml)

Secure the GUI, approve a test peer and share only a subfolder of /var/syncthing. After recovery isolate peers, verify device ID and files, then test TCP and UDP sync. **Outside the copy** — peer copies, arbitrary external folders and remote deletions.

- `syncthing` / `autark-os-syncthing` · private · 8384:8384, 22000:22000/tcp, 22000:22000/udp, 21027:21027/udp · http / · 240 s
- Tag `syncthing/syncthing:2.1.1`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/syncthing` · `data` → `/var/syncthing`

### [Radarr](../backend/src/main/resources/catalog/apps/radarr/manifest.yaml)

Set authentication, /movies root and manual indexers. After recovery compare movie paths and downloads before enabling automation. **Outside the copy** — external clients and shared pipelines.

- `radarr` / `autark-os-radarr` · local-and-private · 7878:7878 · http / · 240 s
- Tag `lscr.io/linuxserver/radarr:version-6.2.1.10461`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/radarr` · `config` → `/config`, `movies` → `/movies`, `downloads` → `/downloads`

### [Sonarr](../backend/src/main/resources/catalog/apps/sonarr/manifest.yaml)

Set authentication, /tv root and series monitoring. After recovery verify episode mappings and queue before scanning. **Outside the copy** — indexer, downloader and other app folders.

- `sonarr` / `autark-os-sonarr` · local-and-private · 8989:8989 · http / · 240 s
- Tag `lscr.io/linuxserver/sonarr:version-4.0.19.2979`
- effective UID/GID unknown
- `/var/lib/autark-os/apps/sonarr` · `config` → `/config`, `tv` → `/tv`, `downloads` → `/downloads`

### [SABnzbd](../backend/src/main/resources/catalog/apps/sabnzbd/manifest.yaml)

Configure an authorized Usenet account and both download locations. After recovery check completed file and paused partial job before enabling network. **Outside the copy** — provider and downstream imports.

- `sabnzbd` / `autark-os-sabnzbd` · private · 18015:8080 · http / · 300 s
- Digest `lscr.io/linuxserver/sabnzbd@sha256:4f7ee6c53834bc336365bd0a7c35f4fc870156a72d33a334753010258aa077a4`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/sabnzbd` · `config` → `/config`, `downloads` → `/downloads`, `incomplete-downloads` → `/incomplete-downloads`

### [NZBGet](../backend/src/main/resources/catalog/apps/nzbget/manifest.yaml)

Secure the initial login, add a provider and use /downloads. After recovery verify paused queue and completed content. **Outside the copy** — Usenet service and files moved elsewhere.

- `nzbget` / `autark-os-nzbget` · private · 18017:6789 · http / · 300 s
- Digest `lscr.io/linuxserver/nzbget@sha256:ac88c1293bec960e287bdaaca174020fab4c0f179f739e26f500d3def8015ed7`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/nzbget` · `config` → `/config`, `downloads` → `/downloads`

### [Transmission](../backend/src/main/resources/catalog/apps/transmission/manifest.yaml)

Limit dashboard access because login is absent, use authorized local test content. After recovery recheck file integrity with transfers paused and inspect watch folder. **Outside the copy** — peers, VPN and inbound port routing.

- `transmission` / `autark-os-transmission` · private · 18016:9091 · http / · 300 s
- Digest `lscr.io/linuxserver/transmission@sha256:1a12fef3c89eca48b7be9e7d36b17b4eb4e1bcf5e1ee7fbf372e3a38b562939d`
- PUID=1000, PGID=1000
- `/var/lib/autark-os/apps/transmission` · `config` → `/config`, `downloads` → `/downloads`, `watch` → `/watch`
