"""Private, stopped-service checkpoints for both the portable and Debian installers."""
import ctypes
import hashlib
import json
import os
import sqlite3
import stat
import subprocess
import sys
import tempfile
from contextlib import ExitStack, closing
from pathlib import Path


def require(condition, message):
    if not condition:
        raise ValueError(message)


def copy(source, destination):
    subprocess.run(["cp", "-a", "--", source, destination], check=True)


def sync(path):
    subprocess.run(["sync", "-f", path], check=True)


def digest(path):
    info = path.lstat()
    metadata = f"{info.st_mode}:{info.st_uid}:{info.st_gid}:"
    if stat.S_ISLNK(info.st_mode):
        return metadata + os.readlink(path)
    if stat.S_ISDIR(info.st_mode):
        return {name: digest(path / name) for name in os.listdir(path)} | {"": metadata}
    require(stat.S_ISREG(info.st_mode), "Unexpected file in checkpoint.")
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return metadata + value.hexdigest()


def manifest(root):
    return {name: digest(root / name) for name in os.listdir(root) if name != "manifest.json"}


def check_database(database):
    # Never let SQLite create an empty replacement or sidecars inside a sealed checkpoint.
    require(database.stat().st_size > 0, "Empty database.")
    with closing(sqlite3.connect(database.as_uri() + "?mode=ro&immutable=1", uri=True)) as db:
        require(db.execute("PRAGMA quick_check").fetchall() == [("ok",)]
                and db.execute("SELECT 1 FROM sqlite_master LIMIT 1").fetchone(),
                "Database verification failed.")


def compatible(runtime):
    guidance = ("This release requires a beta.39 or newer SQLite installation. "
                "Keep the previous release and its backups. Export your app data there before setting up a separate installation.")
    projects = runtime / "projects"
    require(not projects.is_symlink(), "Cannot verify the projects folder.")
    if projects.is_dir():
        for project in projects.iterdir():
            require(not project.is_symlink() and not os.path.lexists(project / "project.json"), guidance)
    database = runtime / "autark-os.db"
    if not os.path.lexists(database):
        require(not (runtime / "config/identity.json").exists(), "Existing installation has no database. Recover it first.")
        return
    require(database.is_file() and not database.is_symlink(), "Cannot verify the installation database.")
    with closing(sqlite3.connect(database.as_uri() + "?mode=ro", uri=True)) as db:
        version = db.execute("SELECT max(cast(version AS integer)) FROM flyway_schema_history WHERE success=1").fetchone()[0]
        require(version and version >= 38, guidance)
        require_idle(db)
        require(not db.execute("SELECT 1 FROM installed_apps WHERE compose_source IS NULL OR revision IS NULL LIMIT 1").fetchone(),
                guidance)


def require_idle(db):
    require(not db.execute("SELECT 1 FROM autark_os_jobs WHERE status IS NULL OR "
                           "status NOT IN ('succeeded','failed','cancelled','canceled') LIMIT 1").fetchone(),
            "An operation is unfinished. Review Activity and wait for it to finish before retrying.")


def compare_registrations(root, runtime):
    # Repeat after stopping. A job may have finished between the API check and shutdown.
    def registrations(path, sealed=False):
        uri = path.as_uri() + "?mode=ro" + ("&immutable=1" if sealed else "")
        with closing(sqlite3.connect(uri, uri=True)) as db:
            require_idle(db)
            rows = db.execute("SELECT app_id, app_name, revision, app_instance_id, autark_os_instance_id, "
                              "compose_project, compose_checksum, ownership_status, installed_at FROM installed_apps")
            return {row[0]: row[1:] for row in rows}

    require(digest(runtime / "config/identity.json") == digest(root / "identity.json"),
            "The installation identity changed. Keep this release and check ownership in My Apps.")
    current = registrations(runtime / "autark-os.db")
    saved = registrations(root / "database/autark-os.db", True)
    changed = [key for key in sorted(current.keys() | saved.keys()) if current.get(key) != saved.get(key)]
    if changed:
        # Use the display name even for a deleted app. Keep terminal control characters out of output.
        names = []
        for key in changed[:5]:
            name = (current.get(key) or saved[key])[0] or key
            names.append("".join(c for c in name if c.isprintable())[:80])
        if len(changed) > 5:
            names.append(f"{len(changed) - 5} more")
        raise ValueError("Apps or ownership changed since the update (" + ", ".join(names)
                         + "). Keep this release and back up your current apps.")


def check_sidecars(runtime):
    for suffix in ("-wal", "-journal"):
        path = runtime / ("autark-os.db" + suffix)
        require(not path.exists() or not path.stat().st_size,
                "Database still has pending writes. Start Autark-OS and stop it cleanly before retrying.")


def validate(root):
    for name in ("install/backend/autark-os-backend.jar", "install/bin/autark-os",
                 "config/autark-os.env", "service-file", "identity.json",
                 "database/autark-os.db", "managed-app-inventory.json"):
        path = root / name
        require(path.is_file() and not path.is_symlink() and path.stat().st_size, "Missing or invalid " + name)
    identity = json.loads((root / "identity.json").read_text())
    inventory = json.loads((root / "managed-app-inventory.json").read_text())
    require(identity.get("instanceId") and identity["instanceId"] == inventory.get("ownerInstanceId")
            and isinstance(inventory.get("managedApps"), list), "Installation identity or inventory mismatch.")
    check_database(root / "database/autark-os.db")


def create(root, files, inventory, enabled, version, release=None):
    stage = root.with_name(root.name + ".incomplete")
    stage.mkdir(mode=0o700)
    (stage / "database").mkdir()
    sources = {name: path for name, path in files.items() if name != "cli-link" or os.path.lexists(path)}
    sources["managed-app-inventory.json"] = Path(inventory)
    if release:
        sources["autark-os-release.json"] = Path(release)
    for name, source in sources.items():
        copy(source, stage / name)
        require(digest(source) == digest(stage / name), "Incomplete checkpoint copy of " + name)
    (stage / "target-version").write_text(version + "\n")
    (stage / "service-was-active").touch()
    if enabled == "1":
        (stage / "service-was-enabled").touch()
    validate(stage)
    (stage / "manifest.json").write_text(json.dumps(manifest(stage)))
    sync(stage)
    stage.rename(root)
    sync(root.parent)


def verify(root):
    require(not root.is_symlink() and root.is_dir() and (root / "manifest.json").is_file(),
            "No verified checkpoint. Keep the current installation and use a verified backup.")
    require(json.loads((root / "manifest.json").read_text()) == manifest(root),
            "Checkpoint has changed or is incomplete. Keep the current installation.")
    validate(root)


def exchange(source, target):
    # Linux renameat2 swaps even nonempty directories, with no missing-file window.
    if not os.path.lexists(target):
        source.rename(target)
        return
    libc = ctypes.CDLL(None, use_errno=True)
    if libc.renameat2(-100, os.fsencode(source), -100, os.fsencode(target), 2) != 0:
        error = ctypes.get_errno()
        raise OSError(error, os.strerror(error), target)


def restore(root, files):
    with ExitStack() as stack:
        replacements = []
        for name, target in files.items():
            source = root / name
            if name == "cli-link" and not os.path.lexists(source):
                continue
            # Stage on each destination filesystem. A full disk must leave all originals intact.
            temp = stack.enter_context(tempfile.TemporaryDirectory(prefix=".autark-", dir=target.parent))
            stage = Path(temp) / target.name
            copy(source, stage)
            require(digest(stage) == digest(source), "Staged replacement failed verification.")
            sync(temp)
            replacements.append((stage, target))
        applied = []
        try:
            for stage, target in replacements:
                exchange(stage, target)
                applied.append((stage, target))
                sync(target.parent)
        except BaseException:
            for stage, target in reversed(applied):
                if os.path.lexists(stage):
                    exchange(stage, target)
                else:
                    target.rename(stage)
                sync(target.parent)
            raise


def main(action, snapshot, runtime, install, config, service, cli, *args):
    root, runtime = Path(snapshot), Path(runtime)
    require(root.parent.resolve() in (runtime.resolve() / "updates", runtime.resolve() / "backups/package-upgrades")
            and root.name.startswith(("pre-update-", "pre-upgrade-")) and not root.name.endswith(".incomplete"),
            "Select a completed checkpoint from this installation.")
    paths = [Path(path).resolve() for path in (runtime, install, config)]
    for index, path in enumerate(paths):
        for other in paths[:index]:
            require(not path.is_relative_to(other) and not other.is_relative_to(path),
                    "Installation, configuration and runtime directories must be separate.")
    files = {"install": Path(install), "config": Path(config), "service-file": Path(service),
             "cli-link": Path(cli), "identity.json": runtime / "config/identity.json",
             "database/autark-os.db": runtime / "autark-os.db"}
    if action == "create":
        compatible(runtime)
        check_sidecars(runtime)
        create(root, files, *args)
    else:
        verify(root)
        if action == "compare":
            compare_registrations(root, runtime)
        elif action == "restore":
            check_sidecars(runtime)
            restore(root, files)
        else:
            require(action == "verify", "Unknown checkpoint operation.")


if __name__ == "__main__":
    try:
        if sys.argv[1] == "compatible":
            compatible(Path(sys.argv[2]))
        else:
            main(*sys.argv[1:])
    except (OSError, ValueError, AttributeError, sqlite3.Error, subprocess.CalledProcessError) as error:
        sys.exit(f"Autark-OS checkpoint failed: {error}")
