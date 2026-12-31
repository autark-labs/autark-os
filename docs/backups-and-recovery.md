# App backups and recovery

## Save a copy

Open **Backups → New backup**, choose an app and select **Back up now**. You can also use **My Apps → Manage → Backups**. Running services stop while Autark copies their files and restart automatically. An app that was already stopped stays stopped. Large copies can take longer.

Each successful run adds a dated copy to the app’s folder. Keep as many as storage allows. Autark checks the saved data before listing a copy. Check **Activity** for the result and **My Apps** if a service fails to restart.

## Schedule backups

Open **Backups → Schedule**. Choose **Selected apps** to pick individual apps. **Select all** checks every app installed now. Choose **Complete Autark-OS** to include preferences, the schedule and every app present at each run, including future installations.

Choose hourly, daily or weekly. Set the minute for hourly runs, or a time and, for weekly runs, a weekday. The schedule uses the time zone shown in the form. Select **Save schedule**. The next run appears on Backups in your browser’s local time.

Autark processes one app at a time. After downtime it runs one missed round and returns to the normal schedule. Open **Schedule** for recent results or check Activity for an individual job. Turning off **Automatic backups** stops future runs and keeps existing copies.

**Keep all** is the default. You can instead keep the latest number of copies per app or choose how many days to keep them. Only a successful scheduled backup triggers cleanup. App schedules clean up older scheduled copies for each selected app. Complete schedules clean up older scheduled sets and their app copies together. The two limits operate independently. Manual backups and safety copies made before restoring stay until you delete them.

### Change the backup drive

The drive selector in **Schedule** applies to all app backups, including manual ones. Choose this server or a writable data drive mounted separately from the system and app drives. Changing drives leaves existing backups where they are. Select the original drive again to browse those copies.

If a drive is missing or full, Autark reports the problem and won’t silently save to another drive. Reconnect the selected drive or free space. Make a manual backup if you need a copy before the next run.

## Back up all of Autark-OS

Open **Backups → Complete backups → Run complete backup**. Autark saves the server preferences, schedule, app inventory, access choices, ports and running state. It copies one app at a time. Each entry links to the same copy shown in that app’s folder, so data is stored once.

Open a dated set to see the results. **Incomplete** means the set cannot restore the whole installation. Check the app messages, fix the problem and run another complete backup. You can still open an available copy to restore just that app. Deleting an individual member makes the set incomplete. **Delete set** removes its inventory and app copies together after confirmation.

## Restore on a clean installation

1. Set up Autark-OS and sign in on the new server. Leave My Apps empty. Mount the backup drive and choose it under **Backups → Schedule**. You can leave automatic backups off when selecting a drive.
2. Make sure the original app ports are free. Connect the local network for LAN apps and set up Tailscale with HTTPS for private apps. The server needs access to the image registries to start apps.
3. Open **Complete backups**, select a complete set, then choose **Restore Autark-OS**. Review which apps will start and where they will be reachable. Only confirm if you trust the backup drive and its contents.
4. Autark checks archives and access before restoring files. It restores preferences, the schedule and apps, then starts the apps that were running. Server-only apps stay local. LAN apps use the current server address. Private links use the new server’s Tailscale name.
5. Check **My Apps** and **Access**, sign in to a restored app and verify a known item. Check the next run in **Backups**. If startup fails, inspect the app in My Apps before retrying.

Your new administrator login, server identity, drive selection and Tailscale account stay in place. A complete backup covers Autark-managed apps and preferences. It does not image Debian, copy Docker images or migrate host credentials. Keep the entire backup directory together.

## Restore a version

Open the app’s folder in **Backups**. Select a copy by date and size.

- **Restore app** replaces the current settings, generated keys and data after confirmation. Autark saves the current version first, keeps the app’s current network access, and resumes services that were running. If the web service or storage layout has changed, use a separate app.
- **Restore as new app** creates a separate, stopped app with server-only access. The original stays untouched. Check the settings in **My Apps**, then start the restored app. Review access before sharing it. This option also works after deleting the original app.

Check a known item and sign in with an existing account before relying on a restore. If a restore fails, check Activity and the app’s status before retrying.

**Delete backup** removes only the selected copy after confirmation. Deleting an app leaves its backups in place. Purging the entire Autark runtime also deletes backups stored inside it.

## What gets saved

Autark copies the project’s Compose settings, generated secrets, and files and directories in its local Docker named volumes. It preserves file ownership and permissions. Links, special files, custom storage drivers and volumes in use by another container can block copying. Files stored only in a container, external databases and image layers are outside this backup. Starting a restored project needs the images locally or access to their registry.

The default destination is the server’s private runtime folder under `backups/projects/`. Local backups are unencrypted and contain secrets. Restrict access to the drive. A copy on the same drive cannot recover from failure of that drive. Leave space for the saved data, a working copy during restore and a safety copy before replacement.

The next [recovery milestone](roadmap.md#ce-recovery-milestones) is a full recovery rehearsal on clean Debian. Older export formats cannot be imported.
