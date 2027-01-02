#!/usr/bin/env bash
set -Eeuo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tmp_dir="$(mktemp -d)"
trap 'rm -rf "${tmp_dir}"' EXIT

fake_jar="${tmp_dir}/autark-os-backend.jar"
printf 'fake jar for doctor test\n' >"${fake_jar}"

output="$("${repo_root}/scripts/bootstrap-autark-os.sh" \
  --doctor \
  --json \
  --release-jar "${fake_jar}" \
  --runtime-dir "${tmp_dir}/runtime" \
  --port 9091)"

DOCTOR_JSON="${output}" python3 - <<'PY'
import json
import os

doctor = json.loads(os.environ["DOCTOR_JSON"])

assert doctor["schemaVersion"] == 1
assert doctor["status"] in {"ready", "ready_with_notes", "blocked"}
assert doctor["host"]["architecture"]
assert doctor["runtime"]["path"].endswith("/runtime")
assert doctor["service"]["port"] == 9091
assert any(check["id"] == "os" for check in doctor["checks"])
assert any(check["id"] == "systemd" for check in doctor["checks"])
assert any(check["id"] == "sudo" for check in doctor["checks"])
assert any(check["id"] == "internet" for check in doctor["checks"])
assert any(check["id"] == "memory" for check in doctor["checks"])
assert any(check["id"] == "runtime-storage" for check in doctor["checks"])
assert any(check["id"] == "port" for check in doctor["checks"])
assert "recommendedNextAction" in doctor
PY

# Supply measurements in this test shell only. Run every entry point with the same choices.
source "$repo_root/scripts/bootstrap-autark-os.sh"
trap 'rm -rf "$tmp_dir"' EXIT
memory_total_kb() { echo "$ram"; }
disk_available_kb() { echo "$space"; }
port_status() { echo "$listener"; }
internet_status() { echo ok; }
host_support_status() { echo supported; }
args=(--release-jar "$fake_jar" --runtime-dir "$tmp_dir/runtime" --state-dir "$tmp_dir/state" --port 19082)
ram=$((2048 * 1024))
space=$((10 * 1024 * 1024))
listener=available
inspect_install_requirements "$tmp_dir/runtime" 19082
require_install_resources

check_blocked() {
  local expected="$1"
  (main "${args[@]}" --doctor --json) >"$tmp_dir/doctor"
  (main "${args[@]}" --plan --json) >"$tmp_dir/plan"
  (main "${args[@]}" --doctor) >"$tmp_dir/text"
  if (main "${args[@]}" --dry-run) >"$tmp_dir/install" 2>&1; then
    echo "Expected $expected to block installation" >&2
    exit 1
  fi
  [[ ! -e "$tmp_dir/state" && ! -e "$tmp_dir/runtime" ]]
  python3 - "$tmp_dir" "$expected" <<'PY'
import json, sys
from pathlib import Path
root, expected = Path(sys.argv[1]), sys.argv[2]
doctor = json.loads((root / "doctor").read_text())
plan = json.loads((root / "plan").read_text())
assert doctor["status"] == "blocked"
assert [c["id"] for c in plan["blockers"]] == [expected], plan["blockers"]
check = plan["blockers"][0]
assert check in doctor["checks"] and check in plan["checks"]
assert check["status"] == "blocked" and check["nextAction"]
for file in ("text", "install"):
    text = (root / file).read_text()
    assert check["message"] in text and check["nextAction"] in text
PY
}

ram=$((ram - 1)) check_blocked memory
space=$((space - 1)) check_blocked runtime-storage
listener=busy check_blocked port
listener=unknown check_blocked port
ram=unknown check_blocked memory
space=unknown check_blocked runtime-storage

# Use real loopback listeners. A verified retry may only reuse its own socket.
python3 - "$repo_root/scripts/install-requirements.sh" <<'PY'
import os, socket, subprocess, sys

def probe(port, pid=""):
    return subprocess.check_output(
        ["bash", "-c", 'source "$1"; port_status "$2" "$3"', "probe", sys.argv[1], str(port), str(pid)],
        text=True)

for family, address in [(socket.AF_INET, "127.0.0.1"), (socket.AF_INET6, "::1")]:
    if family == socket.AF_INET6 and not socket.has_ipv6:
        continue
    with socket.socket(family) as listener:
        try:
            listener.bind((address, 0))
        except OSError:
            if family == socket.AF_INET6:
                continue
            raise
        port = listener.getsockname()[1]
        listener.listen()
        assert probe(port) == "busy"
        assert probe(port, os.getppid()) == "busy"
        assert probe(port, os.getpid()) == "owned"
    assert probe(port) == "available"
PY
