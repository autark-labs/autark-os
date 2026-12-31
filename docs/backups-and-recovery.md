# App backups and recovery

## Save a copy

Open **Backups → New backup**, choose an app and select **Back up now**. You can also use **My Apps → Manage → Backups**. Running services stop while Autark copies their files and restart automatically. An app that was already stopped stays stopped. Large copies can take longer.

Each successful run adds a dated copy to the app’s folder. Keep as many as storage allows. Autark checks the saved data before listing a copy. Check **Activity** for the result and **My Apps** if a service fails to restart.

## Schedule backups

Open **Backups → Schedule**, select the apps and choose hourly, daily or weekly. Set the minute for hourly runs, or a time and, for weekly runs, a weekday. The schedule uses the time zone shown in the form. Select **Save schedule**. The next run appears on Backups in your browser’s local time.

Autark processes one app at a time. After downtime it runs one missed round and returns to the normal schedule. Open **Schedule** for recent results or check Activity for an individual job. Turning off **Automatic backups** stops future runs and keeps existing copies.

**Keep all** is the default. You can instead keep the latest number of copies per app or choose how many days to keep them. Only a successful scheduled backup triggers cleanup of older scheduled copies for that app. Manual backups and safety copies made before restoring stay until you delete them.

### Change the backup drive

The drive selector in **Schedule** applies to all app backups, including manual ones. Choose this server or a writable data drive mounted separately from the system and app drives. Changing drives leaves existing backups where they are. Select the original drive again to browse those copies.

If a drive is missing or full, Autark reports the problem and won’t silently save to another drive. Reconnect the selected drive or free space. Make a manual backup if you need a copy before the next run.

## Restore a version

Open the app’s folder in **Backups**. Select a copy by date and size.

- **Restore app** replaces the current settings, generated keys and data after confirmation. Autark saves the current version first, keeps the app’s current network access, and resumes services that were running. If the web service or storage layout has changed, use a separate app.
- **Restore as new app** creates a separate, stopped app with server-only access. The original stays untouched. Check the settings in **My Apps**, then start the restored app. Review access before sharing it. This option also works after deleting the original app.

Check a known item and sign in with an existing account before relying on a restore. If a restore fails, check Activity and the app’s status before retrying.

**Delete backup** removes only the selected copy after confirmation. Deleting an app leaves its backups in place. Purging the entire Autark runtime also deletes backups stored inside it.

## What gets saved

Autark copies the project’s Compose settings, generated secrets, and files and directories in its local Docker named volumes. It preserves file ownership and permissions. Links, special files, custom storage drivers and volumes in use by another container can block copying. Files stored only in a container, external databases and image layers are outside this backup. Starting a restored project needs the images locally or access to their registry.

The default destination is the server’s private runtime folder under `backups/projects/`. Local backups are unencrypted and contain secrets. Restrict access to the drive. A copy on the same drive cannot recover from failure of that drive. Leave space for the saved data, a working copy during restore and a safety copy before replacement.

This development build supports manual and scheduled application backups. There is no import of earlier backup formats. Complete Autark recovery and a clean-server recovery rehearsal are separate [roadmap milestones](roadmap.md#ce-recovery-milestones).
