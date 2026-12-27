# Excluded definitions

All 14 lack both a [public roster entry](../backend/src/main/resources/beta-scope.json) and a [review digest](../backend/src/main/resources/catalog/reviewed-definitions.json). [Policy](../backend/src/main/java/com/autarkos/system/BetaScope.java) blocks new installs. Preserve existing management and recovery. The [scope](beta-scope.md) names categories and explicitly calls out Bazarr. Other rows record concrete review concerns inferred from the linked definitions. An individual maintainer rationale is unknown where undocumented.

Definition | Contract or dependency to resolve before reconsideration
---|---
[adguard-home](../backend/src/main/resources/catalog/apps/adguard-home/manifest.yaml) | Host DNS on TCP and UDP port 53, network-wide consequences
[bazarr](../backend/src/main/resources/catalog/apps/bazarr/manifest.yaml) | Useful subtitles require shared Sonarr and Radarr libraries absent here
[grafana](../backend/src/main/resources/catalog/apps/grafana/manifest.yaml) | sqlite_aware backup and separate metrics sources
[home-assistant](../backend/src/main/resources/catalog/apps/home-assistant/manifest.yaml) | sqlite_aware backup and device discovery beyond this profile
[immich](../backend/src/main/resources/catalog/apps/immich/manifest.yaml) | database_dump_required and consistency between uploads and PostgreSQL
[netdata](../backend/src/main/resources/catalog/apps/netdata/manifest.yaml) | Host monitoring visibility under restricted mounts unqualified despite cold_file
[nextcloud](../backend/src/main/resources/catalog/apps/nextcloud/manifest.yaml) | database_dump_required and nested data under web root
[nginx-proxy-manager](../backend/src/main/resources/catalog/apps/nginx-proxy-manager/manifest.yaml) | sqlite_aware plus reverse proxy and certificate lifecycle
[obsidian-livesync](../backend/src/main/resources/catalog/apps/obsidian-livesync/manifest.yaml) | database_dump_required for CouchDB and separate sync clients
[paperless-ngx](../backend/src/main/resources/catalog/apps/paperless-ngx/manifest.yaml) | database_dump_required and multi-service document ingestion
[pi-hole](../backend/src/main/resources/catalog/apps/pi-hole/manifest.yaml) | DNS routing beyond remapped port 5353 and network-wide filtering
[portainer](../backend/src/main/resources/catalog/apps/portainer/manifest.yaml) | Direct Docker socket control
[prometheus](../backend/src/main/resources/catalog/apps/prometheus/manifest.yaml) | Provisioned scrape configuration and time-series recovery unqualified despite cold_file
[qbittorrent](../backend/src/main/resources/catalog/apps/qbittorrent/manifest.yaml) | sqlite_aware and separate TCP/UDP transfer ports
