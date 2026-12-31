# App backups and recovery

## Save a copy

Open **Backups → New backup**, choose an app and select **Back up now**. You can also use **My Apps → Manage → Backups**. Running services stop while Autark copies their files and restart automatically. An app that was already stopped stays stopped. Large copies can take longer.

Each successful run adds a dated copy to the app’s folder. Keep as many as storage allows. Autark checks the saved data before listing a copy. Check **Activity** for the result and **My Apps** if a service fails to restart.

## Restore a version

Open the app’s folder in **Backups**. Select a copy by date and size.

- **Restore app** replaces the current settings, generated keys and data after confirmation. Autark saves the current version first, keeps the app’s current network access, and resumes services that were running. If the web service or storage layout has changed, use a separate app.
- **Restore as new app** creates a separate, stopped app with server-only access. The original stays untouched. Check the settings in **My Apps**, then start the restored app. Review access before sharing it. This option also works after deleting the original app.

Check a known item and sign in with an existing account before relying on a restore. If a restore fails, check Activity and the app’s status before retrying.

**Delete backup** removes only the selected copy after confirmation. Deleting an app leaves its backups in place. Purging the entire Autark runtime also deletes backups stored inside it.

## What gets saved

Autark copies the project’s Compose settings, generated secrets, and files and directories in its local Docker named volumes. It preserves file ownership and permissions. Links, special files, custom storage drivers and volumes in use by another container can block copying. Files stored only in a container, external databases and image layers are outside this backup. Starting a restored project needs the images locally or access to their registry.

The default destination is the server’s private runtime folder under `backups/projects/`. Local backups are unencrypted and contain secrets. Restrict access to the drive. A copy on the same drive cannot recover from failure of that drive. Leave space for the saved data, a working copy during restore and a safety copy before replacement.

This development build supports manual application backups. There is no import of earlier backup formats. Scheduled runs, complete Autark recovery and a clean-server recovery rehearsal are separate [roadmap milestones](roadmap.md#ce-recovery-milestones).
