"""Check public source (including the index) or the exact JAR to be packaged."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile

SCOPE = "beta-scope.json"
# Ordinary catalog manifests, icons and prose about third-party apps are public.
PRIVATE_PATH = re.compile(
    r"(?:^|/)(?:household(?:[./_-]|$)|nextcloud/guided\.ya?ml$|"
    r"design/option-c/|wireframes/|^frontend/development/|core-integration\.patch$|build-private-pi\.sh$|pi-profile/|"
    r"activation-code\.txt$|privateScopeTests\.|autark-pro-agent/)", re.I)
PRIVATE_CONTENT = re.compile(
    rb"wireframes[/]option-c/|nextcloud(?:install|invitation|owner|profile)|household(?:setup|view|plan|store)|"
    rb"household/(?:join|preview)|installations[/]nextcloud|wireframe\.household|"
    rb"(?:installation|member)\.authorize|pro[_]setup|review setup in autark [p]ro|"
    rb"nextcloud[/]web-secrets|household (?:invitation|setup) .{1,3} autark pro|join your [h]ousehold|"
    rb"name your [h]ousehold|verified the owner.{1,3}s private folder",
    re.I)


def check(origin, name, data):
    if origin != "JAR" and name != "backend/gradle/wrapper/gradle-wrapper.jar" and (
            name.lower().endswith((".jar", ".zip", ".tar", ".tar.gz", ".tgz", ".tar.zst"))
            or data.startswith(b"PK\x03\x04")):
        raise SystemExit(f"Unexpected archive in {origin} at {name!r}")
    if name.lower().endswith(".html") and b"wireframes/" in data.lower():
        raise SystemExit(f"Local wireframe launcher in {origin} at {name!r}")
    if PRIVATE_PATH.search(name) or PRIVATE_CONTENT.search(os.fsencode(name)) or PRIVATE_CONTENT.search(data):
        raise SystemExit(f"Private feature material in {origin} at {name!r}")
    if name in ("BOOT-INF/classes/" + SCOPE, "backend/src/main/resources/" + SCOPE):
        scope = json.loads(data)
        if (scope.get("proInstallationAvailable") is not False or scope.get("guidedApps") != []
                or scope.get("automaticRepairDefault") is not False
                or any(app["id"] == "nextcloud" for app in scope["apps"])):
            raise SystemExit(f"Invalid public beta scope in {origin}")


def check_source():
    # Read staged blobs independently. A clean worktree file can hide staged changes.
    entries = subprocess.check_output(["git", "ls-files", "--stage", "-z"]).split(b"\0")
    with subprocess.Popen(["git", "cat-file", "--batch"], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE) as blobs:
        for entry in filter(None, entries):
            meta, path = entry.split(b"\t", 1)
            blobs.stdin.write(meta.split()[1] + b"\n")
            blobs.stdin.flush()
            _, kind, size = blobs.stdout.readline().split()
            if kind != b"blob":
                raise SystemExit("Unexpected object in public index")
            check("index", os.fsdecode(path), blobs.stdout.read(int(size)))
            blobs.stdout.read(1)
    paths = subprocess.check_output(["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"])
    for path in filter(None, paths.split(b"\0")):
        file = Path(os.fsdecode(path))
        if file.is_file() and not file.is_symlink():
            check("working tree", str(file), file.read_bytes())


def check_jar(path):
    with ZipFile(path) as jar:
        if jar.namelist().count("BOOT-INF/classes/" + SCOPE) != 1:
            raise SystemExit("Missing or duplicate public beta scope")
        for item in jar.infolist():
            # Inspect compiled classes, resources and generated browser chunks.
            if item.filename.startswith("BOOT-INF/classes/"):
                check("JAR", item.filename, jar.read(item))
            else:
                check("JAR", item.filename, b"")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument("--source", action="store_true")
    target.add_argument("jar", nargs="?")
    args = parser.parse_args()
    if args.source:
        check_source()
    else:
        check_jar(args.jar)
