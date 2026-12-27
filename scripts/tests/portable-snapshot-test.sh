#!/usr/bin/env bash
# Run inside a disposable lab guest against one verified restore point.
set -euo pipefail
umask 077
snapshot=$(realpath "$(dirname "$0")/../portable-snapshot.py")
database=$(realpath "${1:?database}")
id=${2:?verified restore point ID}
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
cd "$work"
age-keygen -o key 2>/dev/null
age-keygen -o wrong 2>/dev/null
recipient=$(age-keygen -y key)
run() { python3 "$snapshot" "$@"; }
reject() {
    if run "$@"; then echo "Unexpected success" >&2; exit 1; fi
    test ! -e rejected
}
run export "$database" "$id" "$recipient" copy.age
sha256sum copy.age > original
reject export "$database" "$id" "$recipient" copy.age
sha256sum -c original
reject recover wrong copy.age rejected
head -c -1 copy.age > truncated.age
reject recover key truncated.age rejected
python3 - <<'PY'
from pathlib import Path
data = bytearray(Path("copy.age").read_bytes())
data[len(data)//2] ^= 1
Path("damaged.age").write_bytes(data)
PY
reject recover key damaged.age rejected
reject files wrong copy.age data/missing rejected
reject files key damaged.age data/missing rejected
reject files key copy.age ../missing rejected
run recover key copy.age recovered
reject recover key copy.age recovered
python3 - "$database" "$id" "$snapshot" <<'PY'
import filecmp, json, sqlite3, subprocess, sys, zipfile
from pathlib import Path
db = sqlite3.connect(Path(sys.argv[1]).as_uri()+"?mode=ro", uri=True)
archive = Path(db.execute("SELECT backup_path FROM app_backups WHERE id=?", (sys.argv[2],)).fetchone()[0])
for source in (archive, Path(str(archive)+".manifest.json")):
    assert filecmp.cmp(source, Path("recovered")/source.name, shallow=False)
with zipfile.ZipFile(Path("recovered")/archive.name) as z:
    assert z.testzip() is None
    entries = json.loads(z.read(".autark-os-filesystem.json"))["entries"]
    name = next((e["path"] for e in entries if e["type"] == "file"), None)
    if name:
        cmd = [sys.executable, sys.argv[3], "files", "key", "copy.age"]
        assert name in subprocess.check_output(cmd, text=True)
        saved = Path("selected") / Path(name).name
        result = subprocess.check_output(cmd + [name, "selected"], text=True)
        assert subprocess.run(cmd + [name, "selected"]).returncode != 0
        assert list(saved.parent.iterdir()) == [saved]
        assert saved.read_bytes() == z.read(name)
        comment = z.getinfo(name).comment
        if comment.startswith(b"mtime-ns="):
            assert saved.stat().st_mtime_ns == int(comment.split(b"=")[1])
        else:
            assert "Original date unavailable" in result
# Exercise stale and legacy records without changing the appliance.
with sqlite3.connect("fixture.db", uri=True) as fixture:
    fixture.execute("ATTACH DATABASE ? AS source", (Path(sys.argv[1]).as_uri()+"?mode=ro",))
    fixture.execute("CREATE TABLE app_backups AS SELECT * FROM source.app_backups WHERE id=?", (sys.argv[2],))
    fixture.execute("UPDATE app_backups SET integrity_baseline_sha256=NULL")
PY
reject export fixture.db "$id" "$recipient" rejected
python3 - <<'PY'
import sqlite3
with sqlite3.connect("fixture.db") as db:
    db.execute("UPDATE app_backups SET integrity_baseline_sha256='changed'")
PY
reject export fixture.db "$id" "$recipient" rejected
echo "Portable snapshot checks passed."
