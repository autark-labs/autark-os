#!/usr/bin/env bash
# Prepare ahead of time on Debian matching the recovery machine.
set -euo pipefail
kit=${1:?Choose a new directory for the offline kit}
mkdir -- "$kit"
cp -- "$(dirname "$0")/portable-snapshot.py" /usr/bin/age /usr/share/doc/age/copyright "$kit/"
cat > "$kit/recover" <<'RUN'
#!/bin/sh
set -eu
kit=$(CDPATH='' cd -- "$(dirname "$0")" && pwd)
export PATH="$kit:/usr/bin:/bin"
exec python3 -I "$kit/portable-snapshot.py" files "$@"
RUN
chmod +x "$kit/recover"
cat > "$kit/README.txt" <<'GUIDE'
Autark offline file recovery
Copy this trusted kit to a private writable folder on a matching Linux
computer with Python 3.11 or newer. Use a local disk with free space for
the decrypted backup plus the file. No Autark sign-in or network is needed.

Open a terminal in this folder. Replace the example paths with your own.
Keep your recovery key separate from the backup drive. Use read-only media
where possible. Never run tools from an untrusted drive.

1. List the files and dates in one backup.
   sh recover /key/recovery.key /backup/autark-EXAMPLE.tar.age

2. Copy the complete file name shown, including its folders.
   sh recover /key/recovery.key /backup/autark-EXAMPLE.tar.age 'data/Trip notes.txt' current

3. For an earlier version, repeat with an older backup and a new folder.
   sh recover /key/recovery.key /backup/autark-OLDER.tar.age 'data/Trip notes.txt' earlier

Each folder contains just the selected file. Dates are shown in UTC.
Old backups may lack original dates. Links and deleted files absent from
the chosen backup cannot be restored. This recovers stored files only.
It does not reconstruct an app, account or database.
GUIDE
echo "Offline kit prepared for $(uname -m). Test it before storing it separately."
