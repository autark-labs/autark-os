#!/usr/bin/env bash
# Exercise the actual startup checks without modifying a host service.
set -Eeuo pipefail
scripts="$(cd "$(dirname "$0")/.." && pwd)"
work=$(mktemp -d)
cd "$work"
export AUTARK_OS_HOST_MATRIX_FILE="$scripts/supported-host-matrix.env"
source <(sed '$d' "$scripts/bootstrap-autark-os.sh")
trap 'rm -rf "$work"' EXIT

INSTALL_DIR_OVERRIDE=$work/installed
CONFIG_DIR_OVERRIDE=$work/config
RELEASE_BUNDLE_DIR=$work/extracted
RELEASE_JAR=$RELEASE_BUNDLE_DIR/app.jar
mkdir -p installed/{runtime/bin,backend,release-metadata} config extracted
touch installed/runtime/bin/java
chmod +x installed/runtime/bin/java
echo release >extracted/autark-os-release.json
cp extracted/autark-os-release.json installed/release-metadata/
echo jar >"$RELEASE_JAR"
cp "$RELEASE_JAR" installed/backend/autark-os-backend.jar
cat >config/autark-os.env <<ENV
AUTARK_OS_INSTALL_DIR=$INSTALL_DIR_OVERRIDE
AUTARK_OS_RUNTIME_ROOT=/var/lib/autark-os
AUTARK_OS_CONFIG_DIR=$CONFIG_DIR_OVERRIDE
AUTARK_OS_LOG_DIR=/var/log/autark-os
SERVER_PORT=8082
ENV
systemctl() {
  case "$1" in
    is-enabled) return 0 ;;
    show) echo "$state_fixture" ;;
    *) return 1 ;;
  esac
}
same_service_install
if SERVER_PORT_OVERRIDE=9010 same_service_install; then exit 1; fi
if RUNTIME_DIR_OVERRIDE=/mnt/different same_service_install; then exit 1; fi
echo changed >>"$RELEASE_JAR"
if same_service_install; then exit 1; fi
cp installed/backend/autark-os-backend.jar "$RELEASE_JAR"
echo changed >>extracted/autark-os-release.json
if same_service_install; then exit 1; fi

# Advance the shell clock instead of sleeping for five minutes.
sleep() { SECONDS=$((SECONDS + 35)); }
print_service_startup_diagnostics() { echo diagnostics; }
state_fixture=running
curl() {
  if (( SECONDS < 70 )); then return 7; fi
  if (( SECONDS < 130 )); then echo '{"status":"starting"}'; return; fi
  echo '{"status":"ok"}'
}
SECONDS=0
verify_service_health >slow
(( SECONDS >= 130 ))
grep -q 'Waiting for the dashboard' slow
for state_fixture in failed dead auto-restart; do
  if (verify_service_health) >failed 2>&1; then exit 1; fi
  grep -q 'stopped during startup' failed
done
state_fixture=running
curl() { echo 'invalid "status":"ok"'; }
if (verify_service_health) >timeout 2>&1; then exit 1; fi
grep -q 'dashboard has not responded' timeout
echo 'Installer startup checks passed.'
