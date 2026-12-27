#!/usr/bin/env python3
"""Export, transfer or recover an encrypted copy of a verified Autark restore point."""
import argparse
from contextlib import chdir
from datetime import datetime, timezone
import fcntl
import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import tarfile
import tempfile
import zipfile


def check_manifest(raw):
    info = json.loads(raw)
    name = info["archiveFileName"]
    if (len(raw) > 1024 * 1024 or info["schemaVersion"] != 2 or info["archiveFormat"] != "zip"
            or Path(name).name != name or not name.endswith(".zip")):
        raise ValueError("Unsupported restore point. Create a new verified backup.")
    return info


def checksum(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def export(args):
    with sqlite3.connect(args.database.absolute().as_uri() + "?mode=ro", uri=True) as db:
        db.row_factory = sqlite3.Row
        row = db.execute("""
            SELECT * FROM app_backups
            WHERE id=? AND status='completed' AND verification_status='verified'
        """, (args.id,)).fetchone()
    if not row or not row["integrity_baseline_sha256"]:
        raise ValueError("Choose a verified restore point with an original checksum.")
    record = dict(row)
    archive = Path(record["backup_path"])
    manifest = archive.with_name(archive.name + ".manifest.json")
    for path in (manifest, archive):
        if path.is_symlink() or not path.is_file():
            raise ValueError("Expected regular backup files.")
    raw = manifest.read_bytes()
    info = check_manifest(raw)
    if (archive.name != info["archiveFileName"]
            or record["integrity_baseline_sha256"] != info["archiveSha256"]
            or record["app_id"] != info["appId"]
            or record["backup_scope"] != info["scope"]
            or record["included_app_ids"] != info["includedAppIds"]
            or record["backup_contract_strategy"] != info["backupContractStrategy"]
            or record["backup_contract_version"] != info["backupContractVersion"]
            or record.get("service_releases", "") != info.get("serviceReleases", "")):
        raise ValueError("The backup no longer matches its record.")
    with tempfile.NamedTemporaryFile(dir=args.output.parent) as encrypted:
        with subprocess.Popen(["age", "-r", args.recipient], stdin=subprocess.PIPE,
                              stdout=encrypted) as age:
            with tarfile.open(fileobj=age.stdin, mode="w|") as bundle:
                metadata = tarfile.TarInfo(manifest.name)
                metadata.size = len(raw)
                bundle.addfile(metadata, io.BytesIO(raw))
                with archive.open("rb") as source:
                    if hashlib.file_digest(source, "sha256").hexdigest() != info["archiveSha256"]:
                        raise ValueError("The archive has changed since verification.")
                    source.seek(0)
                    data = tarfile.TarInfo(archive.name)
                    data.size = os.fstat(source.fileno()).st_size
                    bundle.addfile(data, source)
        if age.returncode:
            raise ValueError("Encryption failed.")
        os.fsync(encrypted.fileno())
        os.link(encrypted.name, args.output)  # Never replace an earlier copy.
    print("Encrypted copy created. Test recovery with the separate key before relying on it.")


def usb_target(uuid):
    inventory = json.loads(subprocess.check_output([
        "lsblk", "--json", "--paths", "--output",
        "NAME,TYPE,TRAN,UUID,FSTYPE,MOUNTPOINTS,MAJ:MIN,RO",
    ]))
    matches = []
    for disk in inventory["blockdevices"]:
        volumes = disk.get("children", [disk])
        for volume in volumes:
            if volume["uuid"] == uuid:
                matches.append((disk, volume))
    if len(matches) != 1:
        raise ValueError("Connect only the selected backup drive.")
    disk, volume = matches[0]
    if (disk["type"] != "disk" or disk["tran"] != "usb"
            or len(disk.get("children", [])) > 1 or "children" in volume
            or volume["type"] not in ("part", "disk") or volume["fstype"] != "ext4"
            or volume["ro"] or len(volume["mountpoints"]) != 1):
        raise ValueError("Use a dedicated USB drive with one writable ext4 filesystem.")
    return disk["name"], volume["maj:min"], volume["mountpoints"][0]


def copy_snapshot(source, digest):
    final = Path(f"autark-{digest}.tar.age")
    partial = Path(f".{final}.partial")
    for entry in Path(".").iterdir():
        if entry.name == "lost+found":
            continue
        if (entry.is_symlink() or not entry.is_file() or entry.stat().st_nlink != 1
                or not (entry.match("autark-*.tar.age") or entry.match(".autark-*.tar.age.partial"))):
            raise ValueError("This drive contains other files. Use a dedicated backup drive.")
    if not final.exists():
        offset = partial.stat().st_size if partial.exists() else 0
        remaining = source.stat().st_size - offset
        if remaining < 0 or shutil.disk_usage(".").free < remaining + 512 * 1024**2:
            raise ValueError("Check the partial copy and leave 512 MiB free after transfer.")
        # Reuse matching blocks even if the interrupted file reached its full size.
        subprocess.run(["rsync", "--inplace", "--no-whole-file", "--checksum",
                        "--fsync", "--", source, partial], check=True)
    candidate = final if final.exists() else partial
    with candidate.open("rb") as stream:
        os.fsync(stream.fileno())
        os.posix_fadvise(stream.fileno(), 0, 0, os.POSIX_FADV_DONTNEED)
    if checksum(candidate) != digest:
        raise ValueError("The USB copy failed verification. Keep the original.")
    if candidate == partial:
        partial.rename(final)
    subprocess.run(["sync", "-f", "."], check=True)
    return final.name


def drive(args):
    source = args.snapshot.resolve(strict=True)
    with source.open("rb") as stream:
        if stream.readline(32) != b"age-encryption.org/v1\n":
            raise ValueError("Select an encrypted export, never the original ZIP.")
    if not shutil.which("udisksctl"):
        raise ValueError("Install udisks2 for safe removal before transferring.")
    target = usb_target(args.uuid)
    disk, device, mount = target
    if not mount or not mount.startswith(("/mnt/", "/media/", "/run/media/")):
        raise ValueError("Mount the selected drive under /mnt or /media first.")
    # Pin the mount during the transfer. Never fall back to the underlying directory.
    with chdir(mount):
        root = Path(".").stat()
        if (root.st_dev != os.makedev(*map(int, device.split(":")))
                or root.st_dev == source.stat().st_dev or root.st_mode & 0o022
                or root.st_uid != os.geteuid() or os.statvfs(".").f_flag & os.ST_RDONLY):
            raise ValueError("Use an independent, writable, owner-controlled backup drive.")
        lock = os.open(".", os.O_DIRECTORY)
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            name = copy_snapshot(source, checksum(source))
        finally:
            os.close(lock)
    if usb_target(args.uuid) != target:
        raise ValueError("Drive changed before ejection. Check the connection.")
    subprocess.run(["umount", "--", mount], check=True)
    if usb_target(args.uuid) != (disk, device, None):
        raise ValueError("Could not confirm the drive was unmounted.")
    subprocess.run(["udisksctl", "power-off", "--no-user-interaction", "-b", disk], check=True)
    print(f"Verified USB copy {name}. Safe to unplug this drive.")


def unpack_snapshot(key, snapshot, output):
    # age can emit bytes before detecting a damaged final chunk. Keep them private.
    with tempfile.TemporaryDirectory(dir=output.parent) as work:
        with subprocess.Popen(["age", "-d", "-i", key, "--", snapshot],
                              stdout=subprocess.PIPE) as age:
            with tarfile.open(fileobj=age.stdout, mode="r|") as bundle:
                first = bundle.next()
                if not first or not first.isfile() or first.size > 1024 * 1024:
                    raise ValueError("Missing or invalid backup manifest.")
                raw = bundle.extractfile(first).read()
                info = check_manifest(raw)
                name = info["archiveFileName"]
                second = bundle.next()
                if (first.name != name + ".manifest.json" or not second
                        or not second.isfile() or second.name != name):
                    raise ValueError("Unexpected snapshot contents.")
                archive = Path(work) / name
                with archive.open("xb") as target:
                    shutil.copyfileobj(bundle.extractfile(second), target)
                if bundle.next():
                    raise ValueError("Unexpected additional file.")
            while age.stdout.read(65536):
                pass  # Require authenticated EOF, including tar padding.
        if age.returncode or checksum(archive) != info["archiveSha256"]:
            raise ValueError("Recovery failed. Check the key and the encrypted copy.")
        (Path(work) / first.name).write_bytes(raw)
        Path(work).rename(output)
    return output / name, info


def recover(args):
    unpack_snapshot(args.key, args.snapshot, args.output)
    print("Recovered the archive and manifest for review. No app data was replaced.")


def files(args):
    if bool(args.name) != bool(args.output):
        raise ValueError("Supply both a file name and a new recovery folder, or neither to list files.")
    parent = args.output.parent if args.output else Path.cwd()
    with tempfile.TemporaryDirectory(dir=parent) as work:
        archive, info = unpack_snapshot(args.key, args.snapshot, Path(work) / "point")
        created = datetime.fromtimestamp(float(info["createdAt"]), timezone.utc)
        print(f"{info['appName']} · Backup from {created.isoformat()}")
        with zipfile.ZipFile(archive) as bundle:
            metadata = json.loads(bundle.read(".autark-os-filesystem.json"))
            if metadata["schemaVersion"] not in (1, 2):
                raise ValueError("Unsupported file metadata.")
            for item in metadata["entries"]:
                name = item["path"]
                if item["type"] != "file" or (args.name and name != args.name):
                    continue
                entry = bundle.getinfo(name)
                stamp = None
                date = "Original date unavailable"
                if entry.comment.startswith(b"mtime-ns="):
                    stamp = int(entry.comment.split(b"=", 1)[1])
                    date = datetime.fromtimestamp(stamp // 10**9, timezone.utc).isoformat()
                if not args.name:
                    print(f"{date}  {name}")
                    continue
                # Write only the selected regular file. Never unpack archive paths or links.
                leaf = Path(name).name
                if not leaf or leaf == ".." or entry.is_dir():
                    raise ValueError("Invalid file name.")
                folder = Path(work) / "saved"
                folder.mkdir()
                target = folder / leaf
                with bundle.open(entry) as source, target.open("xb") as saved:
                    shutil.copyfileobj(source, saved)
                if stamp is not None:
                    os.utime(target, ns=(stamp, stamp))
                    if target.stat().st_mtime_ns != stamp:
                        raise ValueError("Choose storage that preserves the original file date.")
                folder.rename(args.output)
                print(f"Recovered {args.output / leaf}. {date}")
                return
            if args.name:
                raise ValueError("File not found. List files and copy the complete name.")


if __name__ == "__main__":
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(required=True)
    create = commands.add_parser("export")
    create.add_argument("database", type=Path)
    create.add_argument("id", type=int)
    create.add_argument("recipient")
    create.set_defaults(run=export)
    unpack = commands.add_parser("recover")
    unpack.add_argument("key", type=Path)
    unpack.add_argument("snapshot", type=Path)
    unpack.set_defaults(run=recover)
    for command in (create, unpack):
        command.add_argument("output", type=Path)
    browse = commands.add_parser("files", help="List a backup or recover one file into a new folder")
    browse.add_argument("key", type=Path)
    browse.add_argument("snapshot", type=Path)
    browse.add_argument("name", nargs="?")
    browse.add_argument("output", nargs="?", type=Path)
    browse.set_defaults(run=files)
    transfer = commands.add_parser("drive", help="Copy a staged export, verify and eject the USB drive")
    transfer.add_argument("snapshot", type=Path)
    transfer.add_argument("uuid", help="Previously recorded filesystem UUID")
    transfer.set_defaults(run=drive)
    args = parser.parse_args()
    try:
        if getattr(args, "output", None) and os.path.lexists(args.output):
            raise ValueError("Choose a new output path.")
        args.run(args)
    except (OSError, subprocess.CalledProcessError, sqlite3.Error, tarfile.TarError,
            zipfile.BadZipFile, KeyError, TypeError, ValueError, OverflowError) as error:
        parser.exit(1, f"Snapshot unavailable. {error}\n")
