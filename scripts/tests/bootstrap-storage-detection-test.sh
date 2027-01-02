#!/usr/bin/env bash
set -Eeuo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tmp_dir="$(mktemp -d)"
trap 'rm -rf "${tmp_dir}"' EXIT

fake_jar="${tmp_dir}/autark-os-backend.jar"
lsblk_fixture="${tmp_dir}/lsblk.txt"
printf 'fake jar for storage detection test\n' >"${fake_jar}"
cat >"${lsblk_fixture}" <<'LSBLK'
NAME="sda1" TYPE="part" RM="0" SIZE="125000000000" MOUNTPOINT="/" FSTYPE="ext4" TRAN="sata" UUID="ROOT-UUID"
NAME="sdc1" TYPE="part" RM="0" SIZE="1000000000000" MOUNTPOINT="/mnt/full" FSTYPE="ext4" TRAN="usb" UUID="FULL" FSAVAIL="10737418239"
NAME="sdb1" TYPE="part" RM="0" SIZE="1000000000000" MOUNTPOINT="/mnt/autark-os-ssd" FSTYPE="ext4" TRAN="usb" UUID="SSD-UUID" FSAVAIL="10737418240"
LSBLK

output="$(AUTARK_OS_LSBLK_FIXTURE="${lsblk_fixture}" "${repo_root}/scripts/bootstrap-autark-os.sh" \
  --plan \
  --json \
  --release-jar "${fake_jar}")"

PLAN_JSON="${output}" python3 - <<'PY'
import json
import os

plan = json.loads(os.environ["PLAN_JSON"])
storage = plan["storage"]

assert storage["runtimePath"] == "/var/lib/autark-os"
assert storage["recommendation"]["path"] == "/mnt/autark-os-ssd/autark-os"
assert storage["recommendation"]["classification"] == "usb-ssd"
assert storage["recommendation"]["risk"] == "low"
assert storage["recommendation"]["mountPoint"] == "/mnt/autark-os-ssd"
drives = {c["mountPoint"]: c for c in storage["candidates"]}
assert drives["/mnt/autark-os-ssd"]["hasRequiredSpace"]
assert not drives["/mnt/full"]["hasRequiredSpace"]
assert drives["/mnt/full"]["freeSpaceBytes"] == 10 * 1024**3 - 1
assert not drives["/"]["hasRequiredSpace"]
PY
