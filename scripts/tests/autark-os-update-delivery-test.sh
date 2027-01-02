#!/usr/bin/env bash
set -Eeuo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tmp_dir="$(mktemp -d)"
trap 'rm -rf "${tmp_dir}"' EXIT

install_dir="${tmp_dir}/install"
runtime_dir="${tmp_dir}/runtime"
config_dir="${tmp_dir}/config"
log_dir="${tmp_dir}/logs"
bundle_dir="${tmp_dir}/bundle"
config_file="${config_dir}/autark-os.env"
current_jar="${install_dir}/backend/autark-os-backend.jar"
cli_link="${tmp_dir}/bin/autark-os"
fake_bin="${tmp_dir}/fake-bin"

mkdir -p "${install_dir}/backend" "${install_dir}/bin" "${runtime_dir}/config" "${config_dir}" "${log_dir}" "${bundle_dir}/backend" "${bundle_dir}/runtime/bin" "${bundle_dir}/scripts" "${fake_bin}"
printf 'old backend jar\n' >"${current_jar}"
printf 'old autark-os helper\n' >"${install_dir}/bin/autark-os"
printf 'old bootstrap\n' >"${install_dir}/bin/bootstrap-autark-os.sh"
python3 - "${runtime_dir}/autark-os.db" <<'PYTHON'
import sqlite3, sys
sqlite3.connect(sys.argv[1]).executescript("""
    create table flyway_schema_history(version, success);
    insert into flyway_schema_history values (38, 1);
    create table installed_apps(compose_source, revision, app_id, app_name, app_instance_id,
                autark_os_instance_id, compose_project, compose_checksum, ownership_status, installed_at);
    create table autark_os_jobs(status);
    create table fixture_old(data);
""")
PYTHON
printf '{"instanceId":"pos_current"}\n' >"${runtime_dir}/config/identity.json"
printf 'local-update-secret\n' >"${runtime_dir}/config/admin-local-secret"
cat >"${fake_bin}/systemctl" <<'SH'
#!/usr/bin/env bash
case "${1:-}" in
  show) [[ -f "${TEST_RUNTIME_DIR}/stopped" ]] && echo inactive ;;
  is-active) [[ ! -f "${TEST_RUNTIME_DIR}/stopped" ]] ;;
  stop) touch "${TEST_RUNTIME_DIR}/stopped" ;;
  is-enabled) exit 0 ;;
  *) exit 0 ;;
esac
SH
cat >"${fake_bin}/curl" <<'SH'
#!/usr/bin/env bash
printf '{"schemaVersion":2,"ownerInstanceId":"pos_current","runtimeRoot":"%s","runtimeRootHash":"sha256:runtime","identityFileSha256":"sha256:identity","managedApps":[]}\n' "${TEST_RUNTIME_DIR}"
SH
chmod +x "${fake_bin}/systemctl" "${fake_bin}/curl"
cat >"${config_file}" <<ENV
AUTARK_OS_INSTALL_DIR=${install_dir}
AUTARK_OS_RUNTIME_ROOT=${runtime_dir}
AUTARK_OS_CONFIG_DIR=${config_dir}
AUTARK_OS_LOG_DIR=${log_dir}
AUTARK_OS_BACKEND_JAR=${current_jar}
AUTARK_OS_VERSION=1.0.0
AUTARK_OS_BUILD_SHA=old-sha
AUTARK_OS_BUILD_DATE=2026-01-01T00:00:00Z
AUTARK_OS_UPDATE_CHANNEL=stable
ENV

printf 'new backend jar\n' >"${bundle_dir}/backend/autark-os-backend.jar"
printf 'new autark-os helper\n' >"${bundle_dir}/scripts/autark-os"
printf 'new bootstrap\n' >"${bundle_dir}/scripts/bootstrap-autark-os.sh"
cp "${repo_root}/scripts/install-requirements.sh" "${bundle_dir}/scripts/install-requirements.sh"
cp "${repo_root}/scripts/install-autark-os-service.sh" "${bundle_dir}/scripts/install-autark-os-service.sh"
cp "${repo_root}/scripts/validate-install-layout.py" "${bundle_dir}/scripts/validate-install-layout.py"
cp "${repo_root}/scripts/update-snapshot.py" "${bundle_dir}/scripts/update-snapshot.py"
cp "$(command -v java)" "${bundle_dir}/runtime/bin/java"
architecture="$(dpkg --print-architecture 2>/dev/null || uname -m)"
[[ "${architecture}" != "x86_64" ]] || architecture=amd64
[[ "${architecture}" != "aarch64" ]] || architecture=arm64
cat >"${bundle_dir}/autark-os-release.json" <<JSON
{
  "schemaVersion": 2,
  "name": "autark-os",
  "version": "1.1.0",
  "channel": "stable",
  "buildSha": "new-sha",
  "buildDate": "2026-06-19T12:00:00Z",
  "artifactArchitecture": "${architecture}",
  "releaseNotesUrl": "https://example.invalid/autark-os/1.1.0",
  "bundleUrl": "file://${bundle_dir}"
}
JSON
(cd "${bundle_dir}" && sha256sum backend/autark-os-backend.jar runtime/bin/java scripts/autark-os scripts/bootstrap-autark-os.sh scripts/install-requirements.sh scripts/install-autark-os-service.sh scripts/validate-install-layout.py scripts/update-snapshot.py autark-os-release.json > SHA256SUMS)

check_json="$(AUTARK_OS_CONFIG_FILE="${config_file}" "${repo_root}/scripts/autark-os" update --check --metadata-url "file://${bundle_dir}/autark-os-release.json" --json)"
AUTARK_OS_UPDATE_JSON="${check_json}" BUNDLE_DIR="${bundle_dir}" python3 - <<'PY'
import json
import os

check = json.loads(os.environ["AUTARK_OS_UPDATE_JSON"])
assert check["schemaVersion"] == 1
assert check["currentVersion"] == "1.0.0"
assert check["availableVersion"] == "1.1.0"
assert check["updateAvailable"] is True
assert check["releaseBundleUrl"] == f"file://{os.environ['BUNDLE_DIR']}"
assert check["requiresSourceCheckout"] is False
assert check["requiresNodeYarnOrGit"] is False
PY

echo service >"${tmp_dir}/service"
AUTARK_OS_SERVICE_FILE="${tmp_dir}/service" \
PATH="${fake_bin}:${PATH}" \
TEST_RUNTIME_DIR="${runtime_dir}" \
AUTARK_OS_CONFIG_FILE="${config_file}" \
AUTARK_OS_CLI_LINK="${cli_link}" \
  "${repo_root}/scripts/autark-os" update \
  --release-bundle "${bundle_dir}" \
  --yes \
  --skip-service-restart >/tmp/autark-os-update-output.txt

grep -q 'Update check' /tmp/autark-os-update-output.txt
grep -q 'Update plan for Autark-OS 1.1.0' /tmp/autark-os-update-output.txt
grep -q 'service restart and managed-app verification were skipped' /tmp/autark-os-update-output.txt

grep -q 'new backend jar' "${current_jar}"
grep -q 'new autark-os helper' "${install_dir}/bin/autark-os"
grep -q 'new bootstrap' "${install_dir}/bin/bootstrap-autark-os.sh"
[[ -x "${cli_link}" ]]
grep -q 'AUTARK_OS_VERSION=1.1.0' "${config_file}"
grep -q 'AUTARK_OS_BUILD_SHA=new-sha' "${config_file}"
grep -q 'AUTARK_OS_PREVIOUS_VERSION=1.0.0' "${config_file}"
grep -q 'AUTARK_OS_PREVIOUS_BUILD_SHA=old-sha' "${config_file}"
grep -q '"status":"awaiting_restart"' "${runtime_dir}/updates/update-state.json"

previous_jar="$(awk -F= '$1 == "AUTARK_OS_PREVIOUS_BACKEND_JAR" {print $2; exit}' "${config_file}")"
[[ -n "${previous_jar}" && -f "${previous_jar}" ]]
grep -q 'old backend jar' "${previous_jar}"

snapshot_dir="$(awk -F= '$1 == "AUTARK_OS_PRE_UPDATE_SNAPSHOT_DIR" {print $2; exit}' "${config_file}")"
[[ -n "${snapshot_dir}" && -f "${snapshot_dir}/config/autark-os.env" && -f "${snapshot_dir}/autark-os-release.json" ]]

version_output="$(AUTARK_OS_CONFIG_FILE="${config_file}" AUTARK_OS_BASE_URL="http://127.0.0.1:1" "${repo_root}/scripts/autark-os" version)"
grep -q 'Version:         1.1.0' <<<"${version_output}"
grep -q 'Previous version: 1.0.0' <<<"${version_output}"
grep -q "Previous jar:    ${previous_jar}" <<<"${version_output}"
