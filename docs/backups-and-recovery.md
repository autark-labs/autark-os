# Backups and recovery

## Compose apps in My Apps

Use **My Apps** for Compose projects. The **Backups** page and routine restore points below cover the older managed-app format. They exclude Compose apps.

1. Open **My Apps → Manage → Stop**. Wait for the app to stop. This avoids copying a database while it is being written.
2. Open **Backup & export**, choose a unique password of at least 12 characters and select **Create encrypted backup**. Use a trusted HTTPS connection or the local server. The password cannot be reset.
3. Wait for Activity to report success. Download the encrypted `.autark` file from the same panel, save it off the server and keep its password separately. The next successful backup replaces the server copy. Start the app when ready.
4. On the replacement server, open **My Apps → Restore app**, select your trusted backup, enter its password and choose **Restore as a separate app**. Autark checks the file, key references and volumes. Existing apps are left alone. Check Activity if the restore fails.
5. The new app is stopped and uses the Compose editor. Check its settings and image references, then start it. A web app gets a free server-only port. Review access before enabling LAN or private access. Sign in, find a known item and check an existing key before relying on this copy.

The encrypted file includes the saved Compose settings, generated keys and regular files and directories in local Docker named volumes. The limit is 4 GiB per uncompressed backup. Keep space for the upload and restored data. Links, special files and storage drivers with custom options are unsupported. Container-only files, external services, image layers and access links are excluded. The destination needs the images locally or registry access. Some apps require their own database export.

**Export redacted Compose** gives you a YAML reference with environment values hidden and generated key placeholders intact. Review image references and paths before sharing. This file cannot restore data or keys.

**Remove containers** keeps settings, keys and named volumes. Container-only changes disappear. Permanent deletion of the volumes destroys the saved files. Deleting project keys can invalidate credentials or make those files unusable. Keep an independent backup before deleting either.

## Earlier managed apps

Use **Backups** before making a major app change. **Verified copy** refers to a saved version. Files added or changed later need another backup. Open **Details** to check the saved folders, exclusions and verification time.

Autark checks the selected drive, archive and manifest before counting a verified copy. A disconnected or different drive, changed file or unknown original scope can prevent confirmation. Older restore points remain in history. Reconnect the original drive or create a new backup to establish coverage. Only verification and restore perform the full integrity check. Dashboard refreshes do not scan your current files or compare every byte.

These earlier restore points are unencrypted. The separate portable copy workflow below does not change the dashboard status or confirm that a drive is stored offsite.

## Choose where backups are stored

By default, Autark-OS stores restore points on the same drive as the appliance. This is useful for recovering from an app mistake, but it cannot protect against failure of that drive.

For drive-failure protection, connect and mount an external drive first, then open **Settings → Backups** and enter a dedicated folder such as `/mnt/backup-drive/autark-os-backups`. Autark-OS checks that the folder is absolute, writable, has enough free space, is not a symbolic link or system folder, and is on a different mounted filesystem from Autark-OS.

Keep the drive connected while backups run. If it is disconnected, Autark-OS marks the destination as needing attention and pauses new backups. It never silently falls back to internal storage. Reconnect the same drive at the same mount location, then open **Backups** or **Settings → Backups** to confirm it is ready again.

Before safely removing an external drive, wait for any active backup or restore job to finish. Use the operating system’s normal unmount/eject action; do not unplug it while the drive is being written.

## Create a backup

1. Open **Backups**.
2. Under **Create a manual backup**, choose the smallest scope that covers the change you are about to make.
3. Wait for the job to finish, then confirm that the new restore point is verified.

For apps using the supported stopped-app file contract, Autark-OS pauses the app before making the archive and starts it again afterward. Apps that need a database dump, SQLite-aware hook, or another app-specific process are shown as **needs review** until that contract is implemented; they are not called protected.

Autark-OS treats the two retention settings differently: an app’s **Backup retention** is the number of routine restore points to keep, while the appliance-level automatic backup setting is measured in days. Manual backups and pre-restore or pre-uninstall safety checkpoints are kept for review; Autark-OS does not silently remove them as ordinary routine cleanup. It never removes the newest verified restore point for an app merely because retention cleanup is running.

Autark-OS periodically removes old routine history and completed job records to keep the appliance responsive. Recent warnings and failed jobs remain available longer for support. A restore record is never silently removed just because an external drive is disconnected. If the expected archive folder is present but its archive is missing, the record stays visible and is marked as needing attention instead of being presented as a usable restore point.

New backups pause when the selected destination has less than 512 MB free. Free space or reconnect the approved backup drive, then try again.

New managed-app updates are deferred during the controlled beta. Existing
restore and recovery operations still create a fresh verified safety checkpoint
before data is replaced; an older restore point by itself does not bypass that
requirement.

## Restore safely

1. Open **Backups** and find the restore point.
2. Choose **Details** and review what will be restored.
3. Choose **Restore app** or **Restore all**, review the plan, then choose **Restore now**.

Restoring stops affected apps and creates a verified safety checkpoint before data is replaced. Autark-OS checks the archive and its creation-time checksum again, extracts into a temporary staging folder, and only then replaces the live data. If the restored app cannot start, Autark-OS attempts to put the verified safety checkpoint back. If any archive or checkpoint check fails, the restore action is blocked before live app data is changed.

Restore points created by older Autark-OS versions are marked **Legacy · verify with a new backup** because they do not have an immutable creation-time checksum. Keep them for reference if needed, but create a new backup before relying on one for recovery.

## If a backup or restore fails

Open **Diagnostics**, choose **Generate support report**, and keep the redacted report for support. Do not delete the restore point or app data while investigating.

## Portable encrypted copies (operator preview)

The repository helper requires Python 3.11+, `age` and a local Linux filesystem
with hard links. It runs separately from the dashboard. **Keep the original ZIP
on trusted storage.** Stage the encrypted copy locally before transferring it. Putting the plaintext ZIP
beside the encrypted copy defeats the protection.

1. On a trusted recovery computer, run `age-keygen -o recovery.key` once.
   Use `age-keygen -y recovery.key` to display the public recipient. Copy only
   that public value to the server. Keep the private key separately from both
   server and drive, with a second secure offline copy. Losing all copies of
   the key makes recovery impossible. Anyone with the key can read the backup.
2. On the server, select a completed, verified restore point by its database ID.
   Use a new filename on trusted local storage. For example, with point 1
   and the public recipient in `$RECIPIENT`, run from the checkout

   ```sh
   python3 scripts/portable-snapshot.py export /var/lib/autark-os/autark-os.db 1 "$RECIPIENT" ./001.tar.age
   ```

3. Transfer that file using the USB steps below. Before relying on it,
   test the USB copy on the recovery computer with networking off.
   Keep the helper and tools available offline. Choose a new directory on
   trusted storage with enough space for the unencrypted archive. Set
   `USB_COPY` to the full path of the encrypted file on the reconnected drive.

   ```sh
   python3 scripts/portable-snapshot.py recover recovery.key "$USB_COPY" ./recovered
   ```

   Compare the ZIP and manifest against the originals and check a familiar
   file. The helper waits for full decryption and checks the ZIP checksum
   before publishing the directory. A wrong key or damaged copy fails.
   Keep the original until recovery has been tested.

The format is a standard age-encrypted tar containing the original schema 2
manifest followed by its ZIP. No separate repository or online service is
required. Export checks the recorded checksum and backup metadata read-only.
It never converts legacy backups. Each export is a full copy of that point.
It inherits the original capture boundary, including service shutdown for
stopped-app backups. It does not read live app directories or capture later
changes, the host OS, dashboard database, unlisted volumes or a recovery key.

Recovery returns files for review. It does not register a restore point,
replace live data or prove the sender's identity. Use trusted copies and keep
the normal ownership, release compatibility and safety checks for app restore.
Replacement-server setup remains separate.

### Transfer an encrypted copy to USB (operator preview)

Use a dedicated USB disk with a single ext4 filesystem, mounted read-write
under `/mnt/`, `/media/` or `/run/media/`. Use a root-owned filesystem root
without group or public write access. Start with an empty drive. The helper
allows `lost+found` and its own copies. It never formats or prepares a disk.
Leave at least 512 MiB free after copying. Install `rsync` and `udisks2` and
run on a Linux host with UDisks available.

On first use, check the drive's size and serial with
`lsblk -o NAME,SIZE,TRAN,SERIAL,UUID,MOUNTPOINTS`. Save its **filesystem UUID**
away from the drive. Reuse that recorded value even if its mount path changes.
Do not substitute the UUID of whichever drive happens to be plugged in.
Cloned filesystems can share a UUID. Use only trusted drives with distinct IDs.

From outside the USB mount, set `BACKUP_UUID` to that recorded UUID and run

```sh
sudo python3 scripts/portable-snapshot.py drive ./001.tar.age "$BACKUP_UUID"
```

This copies the staged ciphertext, verifies the USB bytes against its SHA-256
digest, syncs, unmounts and powers off the selected drive. The final filename
is `autark-<digest>.tar.age`. Wait for **Safe to unplug**. This verifies the
transfer only. Use the recovery test above to confirm the key and contents.

If interrupted, reconnect and mount the same drive and repeat the command
with the **same staged file**. A fresh export produces different encrypted
bytes. A retry reuses matching blocks of the hidden partial file or checks
the completed copy without replacing it. If the drive is busy, close files
and terminals using it. If power-off fails after unmount, use the operating
system's safe removal action. Keep the source on any failure.

### Recover a file without the server (operator preview)

**Prepare ahead of time.** On a trusted Debian 12 machine with `age` installed,
run `bash scripts/build-recovery-kit.sh ./autark-recovery` from the checkout.
Keep this kit somewhere you can reach if the server fails. Match the kit to
the recovery computer's architecture, which may differ from the server's.
Keep the recovery key separately. Rehearse with a test file while you can
still compare the result to the original.

On a fresh matching Linux computer with Python 3.11 or newer, copy the trusted
kit to a private writable folder. Attach the backup drive and key, preferably
read-only. Leave enough local space for a decrypted ZIP and the selected file.
Temporary plaintext is staged locally, so use trusted storage. No Autark
installation, account, database or internet connection is required.

From the kit folder, replace the example paths below with the real ones.

```sh
# List one snapshot and its backup date. Repeat for another snapshot to compare.
sh recover /key/recovery.key /backup/autark-EXAMPLE.tar.age

# Copy the full name from the listing. Choose a new folder each time.
sh recover /key/recovery.key /backup/autark-EXAMPLE.tar.age 'data/Trip notes.txt' current
sh recover /key/recovery.key /backup/autark-OLDER.tar.age 'data/Trip notes.txt' earlier
```

The tool checks the encrypted copy and archive checksum before listing or
saving files. Each new folder contains only the requested file under its
original name. It skips links. For new backups, the ZIP entry comment
`mtime-ns=` records the original modification time in Unix nanoseconds.
The listing shows UTC to the second. When an older backup lacks this marker,
the tool reports that the original date is unavailable and saves the bytes
with a new date. An earlier version requires a snapshot containing that version.

This recovers ordinary files as stored. It does not interpret database records,
decrypt an app's own encrypted content, recover permissions or rebuild a server.
