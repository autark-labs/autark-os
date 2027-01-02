# App backups and recovery

## Save a copy

Open **Backups → New backup**, choose an app and select **Back up now**. You can also use **My Apps → Manage → Backups**. Running services stop while Autark copies their files and restart automatically. An app that was already stopped stays stopped. Large copies can take longer.

Each successful run adds a dated copy to the app’s folder. Keep as many as storage allows. Autark verifies the data when saving a copy and again before restoring it. Check **Activity** for the result and **My Apps** if a service fails to restart.

### If a backup stops unexpectedly

When Autark-OS starts again, it checks which services were running before the copy. It restarts only those it can still identify and leaves stopped services off. Check **Activity → History** for the result. If Autark-OS could not confirm a safe restart, review the app in **My Apps**. Choose **Start** only if all its services should run.

An interrupted job stays marked as failed, even if the app is running again. Check **Backups** for a saved copy before trying again. Autark-OS removes temporary files only when it can verify they belong to the interrupted copy.

### If copies or sets are unavailable

**Backups** counts a copy only when its record is readable and the archive exists at the expected size. Open the unavailable count to see what to check. Autark-OS leaves the affected files on the drive. Check the drive and make a new backup for any app under **No backup**. You can still open the other copies.

A missing member makes a complete backup **Incomplete**. If the set’s inventory is unreadable, look for individual copies in each app’s folder. A file can also change without changing size. If the full check fails during restore, choose another copy.

## Schedule backups

Open **Backups → Schedule**. Choose **Selected apps** to pick individual apps. **Select all** checks every app installed now. Choose **Complete Autark-OS** to include preferences, the schedule and every app present at each run, including future installations.

Choose hourly, daily or weekly. Set the minute for hourly runs, or a time and, for weekly runs, a weekday. The schedule uses the time zone shown in the form. Select **Save schedule**. The next run appears on Backups in your browser’s local time.

Autark processes one app at a time. After downtime it runs one missed round and returns to the normal schedule. Open **Schedule** for recent results or check Activity for an individual job. Turning off **Automatic backups** stops future runs and keeps existing copies.

**Keep all** is the default. You can instead keep the latest number of copies per app or choose how many days to keep them. Only a successful scheduled backup triggers cleanup. App schedules clean up older scheduled copies for each selected app. Complete schedules clean up older scheduled sets and their app copies together. The two limits operate independently. Automatic cleanup skips unavailable copies and incomplete sets, so they can still use space on the drive. Manual backups and safety copies made before restoring stay until you delete them.

### Change the backup drive

The drive selector in **Schedule** applies to all app backups, including manual ones. Choose this server or a writable data drive mounted separately from the system and app drives. Changing drives leaves existing backups where they are. Select the original drive again to browse those copies.

If a drive is missing or full, Autark reports the problem and won’t silently save to another drive. Reconnect the selected drive or free space. Make a manual backup if you need a copy before the next run.

**Recovery only** means Autark found the backup folder on a mounted drive with less than 512 MiB free. Select it to browse copies, restore a complete set or restore an app as new. Free space before making new backups or replacing an existing app, which needs a safety copy. This also applies to scheduled backups.

## Back up all of Autark-OS

Open **Backups → Complete backups → Run complete backup**. Autark saves the server preferences, schedule, app inventory, access choices, ports and running state. It copies one app at a time. Each entry links to the same copy shown in that app’s folder, so data is stored once.

Open a dated set to see the results. **Incomplete** means the set cannot restore the whole installation. Check the app messages, fix the problem and run another complete backup. You can still open an available copy to restore just that app. Deleting an individual member makes the set incomplete. **Delete set** removes its inventory and available app copies together after confirmation.

## Restore on a clean installation

1. Install Autark-OS on clean Debian, set a new administrator password and finish setup. Leave My Apps empty.
2. Mount the original backup drive read-write under `/mnt`, `/media` or `/run/media`. Keep the `autark-os-backups` folder at the root of that drive. Make sure the drive will mount again after a reboot. In **Backups → Schedule**, select the drive and save. You can leave automatic backups off for this step.
3. Make sure the original app ports are free. Connect the local network for LAN apps and set up Tailscale with HTTPS for private apps. The server needs access to the image registries to start apps.
4. Open **Complete backups**, select a complete set, then choose **Restore Autark-OS**. Review which apps will start and where they will be reachable. Only confirm if you trust the backup drive and its contents.
5. Autark checks archives, access and space for the whole set before copying files. Leave room for the saved data and a 512 MiB reserve on each destination drive. Autark saves the apps, preferences and schedule together, then starts the apps that were running. Server-only apps stay local. LAN apps use the current server address. Private links use the new server’s Tailscale name.
6. Check **My Apps** and **Access**, sign in to a restored app and verify a known item. Check the destination, next run and retention in **Backups**. Repeat these checks after rebooting the new server. If startup fails, inspect the app in My Apps before retrying.

Your new administrator login, server identity, drive selection and Tailscale account stay in place. A complete backup covers Autark-managed apps and preferences. It does not image Debian, copy Docker images or migrate host credentials. Keep the entire backup directory together.

If a complete restore stops, check **Activity** and **My Apps**. If My Apps is empty, resolve the reported problem and retry the **same set**. Autark can remove its own unfinished copies and start again. Keep the backup drive connected. If the apps are already listed, the set was saved. Check startup, access and the schedule before using the apps. Keep any folders or volumes Autark could not verify and seek help before deleting them.

## Restore a version

Open the app’s folder in **Backups**. Select a copy by date and size.

- **Restore app** replaces the current settings, generated keys and data after confirmation. Autark saves the current version first, keeps the app’s current network access, and resumes services that were running. Use a separate app if the web service or storage layout changed, or if the app uses Docker’s `restart: always` policy. That policy can start the app during recovery.
- **Restore as new app** creates a separate, stopped app with server-only access. The original stays untouched. Check the settings in **My Apps**, then start the restored app. Review access before sharing it. This option also works after deleting the original app.

After an interrupted replacement, Autark-OS checks the saved folders and project settings together at startup. It keeps the version recorded in the database. If a folder is missing, in use or cannot be verified, the app stays blocked. Keep both copies. Check the drives and Docker, then restart Autark-OS. Check My Apps before starting a stopped app. If the app remains blocked, seek help before moving or deleting any files.

Check a known item and sign in with an existing account before relying on a restore. If a restore fails, check Activity and the app’s status before retrying.

**Delete backup** removes only the selected copy after confirmation. Deleting an app leaves its backups in place. Purging the entire Autark runtime also deletes backups stored inside it.

## What gets saved

Autark copies the project’s Compose settings, generated secrets, and files and directories in its local Docker named volumes. It preserves file ownership and permissions. Links, special files, custom storage drivers and volumes in use by another container can block copying. Files stored only in a container, external databases and image layers are outside this backup. Starting a restored project needs the images locally or access to their registry.

The default destination is the server’s private runtime folder under `backups/projects/`. Local backups are unencrypted and contain secrets. Restrict access to the drive. A copy on the same drive cannot recover from failure of that drive. Leave space for the saved data, a working copy during restore and a safety copy before replacement.

## Recovery rehearsal

[CE-R4](roadmap.md#ce-recovery-milestones) passed on 2026-12-31 UTC with build `0.9.1-beta.39-local.6` (`bb04c4da`). Two separate Debian 12.15 AMD64 VMs used the same installer. Only the ext4 backup drive moved between them. The second VM had a fresh administrator account and an empty library. The complete set restored through the Backups page.

After rebooting the second VM, we verified the following.

- **Homebox** started on LAN port 18080. The original login and API key both retrieved the saved inventory item. The generated secret file matched the original and retained owner-only access.
- **Workshop** served its saved file on server-only port 18081. **Archive** stayed stopped until started manually, then served its own file on server-only port 18082.
- All three app IDs were preserved. The new server owned the restored projects and kept its new administrator login. The device name, time zone, units and clock format matched the source.
- The backup drive mounted at boot. The daily complete schedule, 02:15 UTC next run and three-set retention limit matched the source. We then switched to an hourly schedule. The next automatic run saved all three apps and kept the original manual set.

This test covered LAN and server-only access on the same Autark build. Private Tailscale links and upgrades between versions were outside the rehearsal. Older export formats cannot be imported.
