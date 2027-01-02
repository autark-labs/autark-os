#!/usr/bin/env bash
set -Eeuo pipefail

SKIP_TESTS=0
NO_START=0
RESUME_STARTUP=0
INSTALL_ONLY=0
DRY_RUN=0
AUTO_INSTALL_DEPS=0
PLAN_ONLY=0
DOCTOR_ONLY=0
JSON_OUTPUT=0
RELEASE_BUNDLE_DIR=""
RELEASE_JAR=""
RELEASE_METADATA=""
RUNTIME_DIR_OVERRIDE=""
INSTALL_DIR_OVERRIDE=""
CONFIG_DIR_OVERRIDE=""
LOG_DIR_OVERRIDE=""
SERVER_PORT_OVERRIDE=""
STATE_DIR_OVERRIDE=""
INSTALL_SESSION_ACTIVE=0
INSTALL_FAILURE_REPORTED=0
CURRENT_INSTALL_STAGE="initialization"
LAST_COMPLETED_STAGE=""
INSTALLER_LOG_FILE=""
INSTALLER_LOGGER_PID=""

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
HOST_MATRIX_FILE="${AUTARK_OS_HOST_MATRIX_FILE:-${SCRIPT_DIR}/supported-host-matrix.env}"
[[ -r "${HOST_MATRIX_FILE}" ]] || { printf '[autark-os bootstrap] error: supported host policy is missing: %s\n' "${HOST_MATRIX_FILE}" >&2; exit 1; }
# shellcheck source=supported-host-matrix.env
source "${HOST_MATRIX_FILE}"
# shellcheck source=install-requirements.sh
source "${SCRIPT_DIR}/install-requirements.sh"
INSTALL_SCRIPT="${SCRIPT_DIR}/install-autark-os-service.sh"
STORAGE_GUIDANCE="The runtime directory holds Autark-OS settings, project files and default backups. Docker stores app data in its own volumes. Choose a separate backup drive in Backups after setup."

usage() {
  cat <<USAGE
Usage: $0 [options]

Build and install Autark-OS from this checkout, or install a packaged release.

Options:
  --skip-tests       Skip backend tests before packaging.
  --no-start         Install service files but do not enable/start autark-os.service.
  --resume-startup   Check an already installed release without reinstalling it.
  --install-only     Skip builds and install the existing backend jar.
  --dry-run          Show install actions without changing the host.
  --plan             Print the install plan without changing the host.
  --doctor           Check whether this host is ready before installing.
  --json             With --plan or --doctor, print JSON.
  --auto-install-deps Install supported host dependencies on Debian/Ubuntu/RPi OS.
  --release-bundle DIR Install from a packaged release bundle instead of building this checkout.
  --release-jar FILE   Install this packaged backend jar instead of building this checkout.
  --runtime-dir DIR  Store CE settings, project files and default backups in DIR. Docker volumes stay in Docker storage.
  --install-dir DIR  Install Autark-OS binaries into DIR. Default: /opt/autark-os.
  --config-dir DIR   Store Autark-OS host config in DIR. Default: /etc/autark-os.
  --log-dir DIR      Store Autark-OS logs in DIR. Default: /var/log/autark-os.
  --state-dir DIR    Store resumable installer state in DIR.
  --port PORT        Run the production backend on PORT. Default: 8082.
  -h, --help         Show this help.

Repo mode builds Autark-OS from this checkout. Release mode installs a
prebuilt backend jar and does not require Node.js or Yarn on the target host.
USAGE
}

log() {
  printf '[autark-os bootstrap] %s\n' "$*"
}

die() {
  local message="$*"
  printf '[autark-os bootstrap] error: %s\n' "${message}" >&2
  report_install_failure "${message}"
  exit 1
}

report_install_failure() {
  local message="$1"
  [[ "${INSTALL_SESSION_ACTIVE}" -eq 1 ]] || return 0
  [[ "${INSTALL_FAILURE_REPORTED}" -eq 0 ]] || return 0
  INSTALL_FAILURE_REPORTED=1
  if declare -F write_installer_state >/dev/null 2>&1; then
    write_installer_state "failed" "${LAST_COMPLETED_STAGE}" >/dev/null 2>&1 || true
  fi
  cat >&2 <<FAILURE

Autark-OS installation did not complete.

Failed stage: ${CURRENT_INSTALL_STAGE}
Reason: ${message}
Safe next action: fix the issue above, then rerun the same installer. Completed stages are safe to repeat.
Installer state: $(state_dir)/installer-state.json
Installer log: ${INSTALLER_LOG_FILE:-$(state_dir)/installer.log}

FAILURE
}

finish_installer_logging() {
  [[ -n "${INSTALLER_LOGGER_PID}" ]] || return 0
  local logger_pid="${INSTALLER_LOGGER_PID}"
  INSTALLER_LOGGER_PID=""
  exec 1>&7 2>&8
  exec 7>&- 8>&-
  wait "${logger_pid}" 2>/dev/null || true
}

handle_unexpected_install_error() {
  local status="$1"
  local line="$2"
  trap - ERR
  report_install_failure "An unexpected command failure occurred near installer line ${line} (exit ${status})."
  exit "${status}"
}

trap 'handle_unexpected_install_error "$?" "$LINENO"' ERR
trap finish_installer_logging EXIT

has_command() {
  command -v "$1" >/dev/null 2>&1
}

apt_package_installed() {
  dpkg-query -W -f='${Status}' "$1" 2>/dev/null | grep -q 'install ok installed'
}

os_field() {
  local key="$1"
  local os_release="${AUTARK_OS_OS_RELEASE_FIXTURE:-/etc/os-release}"
  [[ -r "${os_release}" ]] || return 0
  awk -F= -v key="${key}" '$1 == key {gsub(/"/, "", $2); print $2; exit}' "${os_release}"
}

is_apt_host() {
  has_command apt-get
}

supported_apt_host() {
  is_apt_host || return 1
  local os_id os_like
  os_id="$(os_field ID || true)"
  os_like="$(os_field ID_LIKE || true)"
  case "${os_id} ${os_like}" in
    *debian*|*ubuntu*|*raspbian*) return 0 ;;
    *) return 1 ;;
  esac
}

host_matrix_contains() { [[ " $1 " == *" $2 "* ]]; }

normalize_architecture() {
  case "$1" in
    x86_64|amd64) printf 'amd64\n' ;;
    aarch64|arm64) printf 'arm64\n' ;;
    *) printf '%s\n' "$1" ;;
  esac
}

host_architecture() {
  if [[ -n "${AUTARK_OS_ARCHITECTURE_FIXTURE:-}" && -n "${AUTARK_OS_OS_RELEASE_FIXTURE:-}" ]]; then
    normalize_architecture "${AUTARK_OS_ARCHITECTURE_FIXTURE}"
  elif has_command dpkg; then
    normalize_architecture "$(dpkg --print-architecture)"
  else
    normalize_architecture "$(uname -m)"
  fi
}

host_support_status() {
  local os_id version arch versions architectures
  os_id="$(os_field ID || true)"; version="$(os_field VERSION_ID || true)"; arch="$(host_architecture)"
  host_matrix_contains "${AUTARK_OS_SUPPORTED_ARCHITECTURES}" "${arch}" || { printf 'unsupported'; return; }
  case "${os_id}" in
    debian) versions="${AUTARK_OS_SUPPORTED_DEBIAN_VERSIONS}"; architectures="${AUTARK_OS_SUPPORTED_DEBIAN_ARCHITECTURES}" ;;
    ubuntu) versions="${AUTARK_OS_SUPPORTED_UBUNTU_VERSIONS}"; architectures="${AUTARK_OS_SUPPORTED_UBUNTU_ARCHITECTURES}" ;;
    raspbian) versions="${AUTARK_OS_SUPPORTED_RASPBIAN_VERSIONS}"; architectures="${AUTARK_OS_SUPPORTED_RASPBIAN_ARCHITECTURES}" ;;
    *) return 1 ;;
  esac
  host_matrix_contains "${architectures}" "${arch}" || { printf 'unsupported'; return; }
  host_matrix_contains "${versions}" "${version}" && printf 'supported' || printf 'untested'
}

enforce_supported_host() {
  [[ "$(host_support_status)" == 'supported' ]] || die "This host is not in the supported release matrix. See ${AUTARK_OS_SUPPORTED_HOST_GUIDE} for supported hosts and manual guidance."
  has_command systemctl || die "This host does not provide required ${AUTARK_OS_REQUIRED_INIT}. See ${AUTARK_OS_SUPPORTED_HOST_GUIDE}."
}

run_root() {
  if [[ "${DRY_RUN}" -eq 1 ]]; then
    printf '+'
    printf ' %q' "$@"
    printf '\n'
    return 0
  fi
  if [[ "$(id -u)" -eq 0 ]]; then
    "$@"
  else
    sudo "$@"
  fi
}

request_administrator_privileges() {
  [[ "${DRY_RUN}" -eq 0 && "${PLAN_ONLY}" -eq 0 && "${DOCTOR_ONLY}" -eq 0 ]] || return 0
  [[ "$(id -u)" -ne 0 ]] || return 0
  [[ "${AUTARK_OS_ADMIN_PHASE:-0}" != "1" ]] || die "Administrator privileges were requested, but the elevated installer is still not running as root."
  has_command sudo || die "Administrator privileges are required. Install sudo, or rerun this installer as root."
  if [[ "$RESUME_STARTUP" -eq 1 ]]; then
    log "Requesting administrator approval to check the installed service."
  else
    log "Requesting administrator approval once for dependency, service, and system-directory changes."
  fi
  local admin_env=(
    "AUTARK_OS_ADMIN_PHASE=1"
    "AUTARK_OS_RELEASE_VERIFIED=1"
    "AUTARK_OS_SOURCE_PREPARED=${AUTARK_OS_SOURCE_PREPARED:-0}"
    "AUTARK_OS_INVOKING_UID=$(id -u)"
    "AUTARK_OS_INVOKING_GID=$(id -g)"
    "AUTARK_OS_INVOKING_HOME=${HOME:-}"
  )
  local name
  for name in \
    AUTARK_OS_JAVA_BIN AUTARK_OS_RUNTIME_IMAGE \
    AUTARK_OS_SERVICE_NAME AUTARK_OS_SERVICE_FILE AUTARK_OS_CLI_LINK \
    AUTARK_OS_ALLOW_INSTALL_COLLISION \
    HTTP_PROXY HTTPS_PROXY NO_PROXY http_proxy https_proxy no_proxy; do
    [[ -z "${!name:-}" ]] || admin_env+=("${name}=${!name}")
  done
  exec sudo env "${admin_env[@]}" bash "${BASH_SOURCE[0]}" "$@"
}

require_absolute_path() {
  local label="$1"
  local value="$2"
  [[ "${value}" = /* ]] || die "${label} must be an absolute path: ${value}"
}

require_port() {
  local value="$1"
  [[ "${value}" =~ ^[0-9]+$ ]] || die "--port must be a number: ${value}"
  [[ "$value" =~ ^[1-9][0-9]{0,4}$ ]] && (( value <= 65535 )) || die "--port must be between 1 and 65535 without leading zeros: ${value}"
}

require_readable_file() {
  local label="$1"
  local value="$2"
  [[ -f "${value}" && -r "${value}" ]] || die "${label} must be a readable file: ${value}"
}

java_major_version() {
  local java_cmd="$1"
  local version
  version="$("${java_cmd}" -version 2>&1 | awk -F '"' '/version/ {print $2; exit}')"
  if [[ "${version}" == 1.* ]]; then
    printf '%s\n' "${version#1.}" | cut -d. -f1
  else
    printf '%s\n' "${version}" | cut -d. -f1
  fi
}

java_21_available() {
  has_command java || return 1
  local major
  major="$(java_major_version java)"
  [[ "${major}" =~ ^[0-9]+$ && "${major}" -ge 21 ]]
}

bundled_java_available() {
  [[ -n "${RELEASE_BUNDLE_DIR}" && -x "${RELEASE_BUNDLE_DIR}/runtime/bin/java" ]]
}

yarn_1_available() {
  has_command yarn || return 1
  local version
  version="$(yarn --version 2>/dev/null || true)"
  [[ "${version}" == 1.* ]]
}

parse_args() {
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --skip-tests)
        SKIP_TESTS=1
        ;;
      --no-start)
        NO_START=1
        ;;
      --resume-startup)
        RESUME_STARTUP=1
        ;;
      --install-only)
        INSTALL_ONLY=1
        ;;
      --dry-run)
        DRY_RUN=1
        ;;
      --plan)
        PLAN_ONLY=1
        ;;
      --doctor)
        DOCTOR_ONLY=1
        ;;
      --json)
        JSON_OUTPUT=1
        ;;
      --auto-install-deps)
        AUTO_INSTALL_DEPS=1
        ;;
      --release-bundle)
        shift
        [[ $# -gt 0 ]] || die "--release-bundle requires a directory."
        RELEASE_BUNDLE_DIR="$1"
        ;;
      --release-bundle=*)
        RELEASE_BUNDLE_DIR="${1#*=}"
        ;;
      --release-jar)
        shift
        [[ $# -gt 0 ]] || die "--release-jar requires a file."
        RELEASE_JAR="$1"
        ;;
      --release-jar=*)
        RELEASE_JAR="${1#*=}"
        ;;
      --runtime-dir)
        shift
        [[ $# -gt 0 ]] || die "--runtime-dir requires a path."
        RUNTIME_DIR_OVERRIDE="$1"
        require_absolute_path "--runtime-dir" "${RUNTIME_DIR_OVERRIDE}"
        ;;
      --runtime-dir=*)
        RUNTIME_DIR_OVERRIDE="${1#*=}"
        require_absolute_path "--runtime-dir" "${RUNTIME_DIR_OVERRIDE}"
        ;;
      --install-dir)
        shift
        [[ $# -gt 0 ]] || die "--install-dir requires a path."
        INSTALL_DIR_OVERRIDE="$1"
        require_absolute_path "--install-dir" "${INSTALL_DIR_OVERRIDE}"
        ;;
      --install-dir=*)
        INSTALL_DIR_OVERRIDE="${1#*=}"
        require_absolute_path "--install-dir" "${INSTALL_DIR_OVERRIDE}"
        ;;
      --config-dir)
        shift
        [[ $# -gt 0 ]] || die "--config-dir requires a path."
        CONFIG_DIR_OVERRIDE="$1"
        require_absolute_path "--config-dir" "${CONFIG_DIR_OVERRIDE}"
        ;;
      --config-dir=*)
        CONFIG_DIR_OVERRIDE="${1#*=}"
        require_absolute_path "--config-dir" "${CONFIG_DIR_OVERRIDE}"
        ;;
      --log-dir)
        shift
        [[ $# -gt 0 ]] || die "--log-dir requires a path."
        LOG_DIR_OVERRIDE="$1"
        require_absolute_path "--log-dir" "${LOG_DIR_OVERRIDE}"
        ;;
      --log-dir=*)
        LOG_DIR_OVERRIDE="${1#*=}"
        require_absolute_path "--log-dir" "${LOG_DIR_OVERRIDE}"
        ;;
      --state-dir)
        shift
        [[ $# -gt 0 ]] || die "--state-dir requires a path."
        STATE_DIR_OVERRIDE="$1"
        require_absolute_path "--state-dir" "${STATE_DIR_OVERRIDE}"
        ;;
      --state-dir=*)
        STATE_DIR_OVERRIDE="${1#*=}"
        require_absolute_path "--state-dir" "${STATE_DIR_OVERRIDE}"
        ;;
      --port)
        shift
        [[ $# -gt 0 ]] || die "--port requires a value."
        SERVER_PORT_OVERRIDE="$1"
        require_port "${SERVER_PORT_OVERRIDE}"
        ;;
      --port=*)
        SERVER_PORT_OVERRIDE="${1#*=}"
        require_port "${SERVER_PORT_OVERRIDE}"
        ;;
      -h|--help)
        usage
        exit 0
        ;;
      *)
        die "Unknown option: $1"
        ;;
    esac
    shift
  done
  resolve_release_bundle
  if [[ "${JSON_OUTPUT}" -eq 1 && "${PLAN_ONLY}" -eq 0 && "${DOCTOR_ONLY}" -eq 0 ]]; then
    die "--json is currently supported with --plan or --doctor."
  fi
}

resolve_release_bundle() {
  if [[ -n "${RELEASE_BUNDLE_DIR}" ]]; then
    [[ -d "${RELEASE_BUNDLE_DIR}" ]] || die "--release-bundle must be a directory: ${RELEASE_BUNDLE_DIR}"
    RELEASE_BUNDLE_DIR="$(cd "${RELEASE_BUNDLE_DIR}" && pwd)"
    RELEASE_METADATA="${RELEASE_BUNDLE_DIR}/autark-os-release.env"
    if [[ -z "${RELEASE_JAR}" ]]; then
      RELEASE_JAR="$(find "${RELEASE_BUNDLE_DIR}" -maxdepth 2 -type f -name 'autark-os-backend*.jar' ! -name '*plain*.jar' | sort | head -n 1)"
    fi
    [[ -n "${RELEASE_JAR}" ]] || die "No backend jar found in release bundle: ${RELEASE_BUNDLE_DIR}"
  fi
  if [[ -n "${RELEASE_JAR}" ]]; then
    require_readable_file "--release-jar" "${RELEASE_JAR}"
    RELEASE_JAR="$(cd "$(dirname "${RELEASE_JAR}")" && pwd)/$(basename "${RELEASE_JAR}")"
    INSTALL_ONLY=1
    SKIP_TESTS=1
  fi
}

release_metadata_value() {
  local key="$1"
  [[ -n "${RELEASE_METADATA}" && -r "${RELEASE_METADATA}" ]] || return 0
  awk -F= -v key="${key}" '$1 == key {print $2; exit}' "${RELEASE_METADATA}"
}

verify_release_architecture() {
  [[ -n "${RELEASE_BUNDLE_DIR}" ]] || return 0
  [[ -r "${RELEASE_METADATA}" ]] || die "Release bundle is missing architecture metadata: ${RELEASE_METADATA}"
  local artifact_architecture runtime_architecture detected_architecture bundled_java description binary_architecture
  artifact_architecture="$(release_metadata_value AUTARK_OS_ARTIFACT_ARCHITECTURE)"
  runtime_architecture="$(release_metadata_value AUTARK_OS_RUNTIME_ARCHITECTURE)"
  detected_architecture="$(host_architecture)"
  [[ -n "${artifact_architecture}" ]] || die "Release bundle does not declare AUTARK_OS_ARTIFACT_ARCHITECTURE."
  [[ -n "${runtime_architecture}" ]] || die "Release bundle does not declare AUTARK_OS_RUNTIME_ARCHITECTURE."
  artifact_architecture="$(normalize_architecture "${artifact_architecture}")"
  runtime_architecture="$(normalize_architecture "${runtime_architecture}")"
  [[ "${artifact_architecture}" == "${runtime_architecture}" ]] || die "Release metadata disagrees: artifact is ${artifact_architecture}, bundled runtime is ${runtime_architecture}."
  [[ "${artifact_architecture}" == "${detected_architecture}" ]] || die "This release is built for ${artifact_architecture}, but this host is ${detected_architecture}. Download the matching Autark-OS installer."
  bundled_java="${RELEASE_BUNDLE_DIR}/runtime/bin/java"
  [[ -x "${bundled_java}" ]] || die "Release bundle is missing its executable Java runtime: ${bundled_java}"
  if has_command file; then
    description="$(file -Lb "${bundled_java}")"
    case "${description}" in
      *x86-64*|*x86_64*) binary_architecture="amd64" ;;
      *aarch64*|*AArch64*|*ARM64*) binary_architecture="arm64" ;;
      *) die "The bundled Java runtime architecture could not be identified: ${description}" ;;
    esac
    [[ "${binary_architecture}" == "${runtime_architecture}" ]] || die "The bundled Java runtime is ${binary_architecture}, but release metadata declares ${runtime_architecture}."
  fi
}

verify_release_checksum() {
  [[ -n "${RELEASE_BUNDLE_DIR}" && -n "${RELEASE_JAR}" ]] || return 0
  [[ "${AUTARK_OS_RELEASE_VERIFIED:-0}" == "1" ]] && return 0
  local checksum_file="${RELEASE_BUNDLE_DIR}/SHA256SUMS"
  if [[ ! -r "${checksum_file}" ]]; then
    log "No SHA256SUMS file found in release bundle; skipping checksum verification."
    return 0
  fi
  has_command sha256sum || die "sha256sum is required to verify release bundle checksums."
  log "Verifying release bundle checksum."
  (cd "${RELEASE_BUNDLE_DIR}" && sha256sum -c "${checksum_file}" --ignore-missing)
}

dependency_state() {
  local name="$1"
  local check_command="$2"
  if eval "${check_command}" >/dev/null 2>&1; then
    printf 'present'
  else
    printf 'missing'
  fi
}

dependency_status() {
  local check_command="$1"
  if eval "${check_command}" >/dev/null 2>&1; then
    printf 'present'
  else
    printf 'missing'
  fi
}

package_manager_status() {
  if [[ "$(host_support_status)" == 'supported' ]]; then
    printf 'apt-supported'
  elif supported_apt_host; then
    printf 'apt-untested'
  elif is_apt_host; then
    printf 'apt-unsupported'
  else
    printf 'unsupported'
  fi
}

apt_support_label() {
  local os_id version_id
  os_id="$(os_field ID || true)"
  version_id="$(os_field VERSION_ID || true)"
  if [[ "${os_id}" == "ubuntu" ]]; then
    case "${version_id}" in
      24.04|26.04) printf 'apt (supported)' ;;
      *) printf 'apt (compatible, not fully tested on this OS release)' ;;
    esac
    return 0
  fi
  if supported_apt_host; then
    printf 'apt (supported)'
  elif is_apt_host; then
    printf 'apt (unsupported distro)'
  else
    printf 'unsupported'
  fi
}

install_mode() {
  if [[ -n "${RELEASE_BUNDLE_DIR}" ]]; then
    printf 'release-bundle'
  elif [[ -n "${RELEASE_JAR}" ]]; then
    printf 'release-jar'
  elif [[ "${INSTALL_ONLY}" -eq 1 ]]; then
    printf 'install-only'
  else
    printf 'source'
  fi
}

install_audience() {
  case "$(install_mode)" in
    release-bundle) printf 'one-command-cli' ;;
    release-jar|install-only|source) printf 'advanced-cli' ;;
  esac
}

json_escape() {
  printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g'
}

json_string() {
  printf '"%s"' "$(json_escape "$1")"
}

json_string_array() {
  local first=1
  printf '['
  for value in "$@"; do
    if [[ "${first}" -eq 0 ]]; then
      printf ','
    fi
    first=0
    json_string "${value}"
  done
  printf ']'
}

json_dependency() {
  local name="$1"
  local status="$2"
  local required="$3"
  local note="$4"
  printf '{"name":'
  json_string "${name}"
  printf ',"status":'
  json_string "${status}"
  printf ',"required":%s,"note":' "${required}"
  json_string "${note}"
  printf '}'
}

json_warning() {
  local id="$1"
  local message="$2"
  printf '{"id":'
  json_string "${id}"
  printf ',"message":'
  json_string "${message}"
  printf '}'
}

json_check() {
  local id="$1"
  local label="$2"
  local status="$3"
  local message="$4"
  local next_action="$5"
  printf '{"id":'
  json_string "${id}"
  printf ',"label":'
  json_string "${label}"
  printf ',"status":'
  json_string "${status}"
  printf ',"message":'
  json_string "${message}"
  printf ',"nextAction":'
  json_string "${next_action}"
  printf '}'
}

plan_dependencies() {
  local include_node="$1"
  local java_status docker_status compose_status tailscale_status node_status yarn_status sudo_status
  if bundled_java_available; then
    java_status="present"
  else
    java_status="$(dependency_status 'java -version')"
  fi
  if has_command docker; then
    docker_status="present"
  else
    docker_status="missing"
  fi
  compose_status="$(dependency_status 'docker compose version')"
  tailscale_status="$(dependency_status 'tailscale version')"
  sudo_status="$(dependency_status 'sudo --version')"
  json_dependency "Java" "${java_status}" true "Required to run the Autark-OS backend."
  printf ','
  json_dependency "sudo" "${sudo_status}" true "Required to install Autark-OS as a system service."
  printf ','
  json_dependency "Python 3" "$(dependency_status 'python3 --version')" true "Required for safe installation and removal path checks."
  printf ','
  json_dependency "Docker" "${docker_status}" true "Required for Discover app installs."
  printf ','
  json_dependency "Docker Compose" "${compose_status}" true "Required to run managed app stacks."
  printf ','
  json_dependency "Tailscale" "${tailscale_status}" false "Optional for local-only use, required for private HTTPS app links."
  if [[ "${include_node}" -eq 1 ]]; then
    node_status="$(dependency_status 'node --version')"
    yarn_status="$(dependency_status 'yarn --version')"
    printf ','
    json_dependency "Node.js" "${node_status}" true "Required only when building Autark-OS from source."
    printf ','
    json_dependency "Yarn" "${yarn_status}" true "Required only when building Autark-OS from source."
  fi
}

runtime_dir() {
  printf '%s\n' "${RUNTIME_DIR_OVERRIDE:-/var/lib/autark-os}"
}

install_dir() {
  printf '%s\n' "${INSTALL_DIR_OVERRIDE:-/opt/autark-os}"
}

config_dir() {
  printf '%s\n' "${CONFIG_DIR_OVERRIDE:-/etc/autark-os}"
}

log_dir() {
  printf '%s\n' "${LOG_DIR_OVERRIDE:-/var/log/autark-os}"
}

server_port() {
  printf '%s\n' "${SERVER_PORT_OVERRIDE:-8082}"
}

state_dir() {
  printf '%s\n' "${STATE_DIR_OVERRIDE:-$(runtime_dir)/installer}"
}

lsblk_output() {
  if [[ -n "${AUTARK_OS_LSBLK_FIXTURE:-}" ]]; then
    cat "${AUTARK_OS_LSBLK_FIXTURE}"
    return 0
  fi
  if has_command lsblk; then
    lsblk -P -b -o NAME,TYPE,RM,SIZE,MOUNTPOINT,FSTYPE,TRAN,UUID,FSAVAIL 2>/dev/null || true
  fi
}

lsblk_value() {
  local key="$1"
  local line="$2"
  if [[ " ${line}" =~ [[:space:]]${key}=\"([^\"]*)\" ]]; then
    printf '%s\n' "${BASH_REMATCH[1]}"
  fi
}

mount_stability() {
  local mount_point="$1"
  case "${mount_point}" in
    /media/*|/run/media/*) printf 'unstable' ;;
    "") printf 'unknown' ;;
    *) printf 'stable' ;;
  esac
}

storage_classification() {
  local mount_point="$1"
  local removable="$2"
  local transport="$3"
  local fstype="$4"
  if [[ "${mount_point}" == "/" ]]; then
    printf 'root-filesystem'
  elif [[ "${fstype}" =~ ^(nfs|nfs4|cifs|smb|sshfs)$ ]]; then
    printf 'network-mount'
  elif [[ "${transport}" == "usb" ]]; then
    printf 'usb-ssd'
  elif [[ "${removable}" == "1" ]]; then
    printf 'removable-drive'
  else
    printf 'local-disk'
  fi
}

storage_risk() {
  local classification="$1"
  local stability="$2"
  if [[ "${stability}" == "unstable" ]]; then
    printf 'high'
    return 0
  fi
  case "${classification}" in
    usb-ssd|local-disk|network-mount) printf 'low' ;;
    root-filesystem|removable-drive) printf 'medium' ;;
    *) printf 'unknown' ;;
  esac
}

runtime_mount_line() {
  local runtime_path="$1"
  local best_line=""
  local best_length=0
  local line mount_point length
  while IFS= read -r line; do
    mount_point="$(lsblk_value MOUNTPOINT "${line}")"
    [[ -n "${mount_point}" ]] || continue
    case "${runtime_path}" in
      "${mount_point}"|"${mount_point}"/*)
        length="${#mount_point}"
        if (( length > best_length )); then
          best_line="${line}"
          best_length="${length}"
        fi
        ;;
    esac
  done < <(lsblk_output)
  printf '%s\n' "${best_line}"
}

candidate_has_space() {
  local bytes
  bytes="$(lsblk_value FSAVAIL "$1")"
  [[ "$bytes" =~ ^[0-9]+$ ]] && has_install_space "$((bytes / 1024))"
}

json_storage_candidate_from_line() {
  local line="$1"
  local name type removable size mount_point fstype transport uuid stability classification risk
  name="$(lsblk_value NAME "${line}")"
  type="$(lsblk_value TYPE "${line}")"
  removable="$(lsblk_value RM "${line}")"
  size="$(lsblk_value SIZE "${line}")"
  mount_point="$(lsblk_value MOUNTPOINT "${line}")"
  fstype="$(lsblk_value FSTYPE "${line}")"
  transport="$(lsblk_value TRAN "${line}")"
  uuid="$(lsblk_value UUID "${line}")"
  stability="$(mount_stability "${mount_point}")"
  classification="$(storage_classification "${mount_point}" "${removable}" "${transport}" "${fstype}")"
  risk="$(storage_risk "${classification}" "${stability}")"
  printf '{"name":'
  json_string "${name}"
  printf ',"type":'
  json_string "${type}"
  printf ',"mountPoint":'
  json_string "${mount_point}"
  printf ',"filesystem":'
  json_string "${fstype}"
  printf ',"transport":'
  json_string "${transport}"
  printf ',"uuid":'
  json_string "${uuid}"
  printf ',"sizeBytes":%s' "${size:-0}"
  local available
  available="$(lsblk_value FSAVAIL "$line")"
  [[ "$available" =~ ^[0-9]+$ ]] || available=null
  printf ',"freeSpaceBytes":%s' "$available"
  printf ',"hasRequiredSpace":%s' "$(candidate_has_space "$line" && printf true || printf false)"
  printf ',"classification":'
  json_string "${classification}"
  printf ',"stability":'
  json_string "${stability}"
  printf ',"risk":'
  json_string "${risk}"
  printf '}'
}

storage_candidates_json() {
  local first=1 line mount_point type
  printf '['
  while IFS= read -r line; do
    mount_point="$(lsblk_value MOUNTPOINT "${line}")"
    type="$(lsblk_value TYPE "${line}")"
    [[ -n "${mount_point}" ]] || continue
    [[ "${type}" == "part" || "${type}" == "disk" ]] || continue
    if [[ "${first}" -eq 0 ]]; then
      printf ','
    fi
    first=0
    json_storage_candidate_from_line "${line}"
  done < <(lsblk_output)
  printf ']'
}

recommended_storage_line() {
  local line mount_point removable transport fstype stability classification best_line=""
  while IFS= read -r line; do
    mount_point="$(lsblk_value MOUNTPOINT "${line}")"
    [[ -n "${mount_point}" && "${mount_point}" != "/" ]] || continue
    candidate_has_space "$line" || continue
    removable="$(lsblk_value RM "${line}")"
    transport="$(lsblk_value TRAN "${line}")"
    fstype="$(lsblk_value FSTYPE "${line}")"
    stability="$(mount_stability "${mount_point}")"
    classification="$(storage_classification "${mount_point}" "${removable}" "${transport}" "${fstype}")"
    if [[ "${stability}" == "stable" && "${classification}" == "usb-ssd" ]]; then
      printf '%s\n' "${line}"
      return 0
    fi
    if [[ -z "${best_line}" && "${stability}" == "stable" && "${classification}" != "root-filesystem" ]]; then
      best_line="${line}"
    fi
  done < <(lsblk_output)
  printf '%s\n' "${best_line}"
}

storage_recommendation_json() {
  local line mount_point removable transport fstype classification stability risk
  line="$(recommended_storage_line)"
  if [[ -z "${line}" ]]; then
    printf '{"path":'
    if [[ "${DISK_CHECK[2]}" == ok ]]; then json_string "$(runtime_dir)"; else json_string ""; fi
    printf ',"mountPoint":"","classification":"default-runtime","stability":"unknown","risk":"unknown"}'
    return 0
  fi
  mount_point="$(lsblk_value MOUNTPOINT "${line}")"
  removable="$(lsblk_value RM "${line}")"
  transport="$(lsblk_value TRAN "${line}")"
  fstype="$(lsblk_value FSTYPE "${line}")"
  stability="$(mount_stability "${mount_point}")"
  classification="$(storage_classification "${mount_point}" "${removable}" "${transport}" "${fstype}")"
  risk="$(storage_risk "${classification}" "${stability}")"
  printf '{"path":'
  json_string "${mount_point}/autark-os"
  printf ',"mountPoint":'
  json_string "${mount_point}"
  printf ',"classification":'
  json_string "${classification}"
  printf ',"stability":'
  json_string "${stability}"
  printf ',"risk":'
  json_string "${risk}"
  printf '}'
}

runtime_mount_json() {
  local runtime_path line mount_point removable transport fstype uuid classification stability risk suggestion fstab_example
  runtime_path="$(runtime_dir)"
  line="$(runtime_mount_line "${runtime_path}")"
  if [[ -z "${line}" ]]; then
    printf '{"mountPoint":'
    json_string "$(path_probe "${runtime_path}")"
    printf ',"classification":"unknown","stability":"unknown","risk":"unknown","stableMountSuggestion":"","fstabExample":""}'
    return 0
  fi
  mount_point="$(lsblk_value MOUNTPOINT "${line}")"
  removable="$(lsblk_value RM "${line}")"
  transport="$(lsblk_value TRAN "${line}")"
  fstype="$(lsblk_value FSTYPE "${line}")"
  uuid="$(lsblk_value UUID "${line}")"
  classification="$(storage_classification "${mount_point}" "${removable}" "${transport}" "${fstype}")"
  stability="$(mount_stability "${mount_point}")"
  risk="$(storage_risk "${classification}" "${stability}")"
  suggestion="/mnt/autark-os-data"
  fstab_example=""
  if [[ -n "${uuid}" ]]; then
    fstab_example="UUID=${uuid} ${suggestion} ${fstype:-auto} defaults,nofail 0 2"
  fi
  printf '{"mountPoint":'
  json_string "${mount_point}"
  printf ',"classification":'
  json_string "${classification}"
  printf ',"stability":'
  json_string "${stability}"
  printf ',"risk":'
  json_string "${risk}"
  printf ',"stableMountSuggestion":'
  json_string "$([[ "${stability}" == "unstable" ]] && printf '%s' "${suggestion}")"
  printf ',"fstabExample":'
  json_string "$([[ "${stability}" == "unstable" ]] && printf '%s' "${fstab_example}")"
  printf '}'
}

storage_report_json() {
  printf '{"description":'
  json_string "$STORAGE_GUIDANCE"
  printf ',"runtimePath":'
  json_string "$(runtime_dir)"
  printf ',"runtimeMount":'
  runtime_mount_json
  printf ',"recommendation":'
  storage_recommendation_json
  printf ',"candidates":'
  storage_candidates_json
  printf '}'
}

storage_recommendation_summary() {
  local line mount_point removable transport fstype classification stability risk
  line="$(recommended_storage_line)"
  if [[ -z "${line}" ]]; then
    if [[ "${DISK_CHECK[2]}" == ok ]]; then
      printf 'Use the selected runtime directory %s.' "$(runtime_dir)"
    else
      printf 'Check free space on the selected drive before installing.'
    fi
    return 0
  fi
  mount_point="$(lsblk_value MOUNTPOINT "${line}")"
  removable="$(lsblk_value RM "${line}")"
  transport="$(lsblk_value TRAN "${line}")"
  fstype="$(lsblk_value FSTYPE "${line}")"
  classification="$(storage_classification "${mount_point}" "${removable}" "${transport}" "${fstype}")"
  stability="$(mount_stability "${mount_point}")"
  risk="$(storage_risk "${classification}" "${stability}")"
  printf '%s/autark-os (%s, %s risk)' "${mount_point}" "${classification}" "${risk}"
}

runtime_mount_summary() {
  local line mount_point removable transport fstype classification stability risk
  line="$(runtime_mount_line "$(runtime_dir)")"
  if [[ -z "${line}" ]]; then
    printf 'Unknown mount for %s' "$(runtime_dir)"
    return 0
  fi
  mount_point="$(lsblk_value MOUNTPOINT "${line}")"
  removable="$(lsblk_value RM "${line}")"
  transport="$(lsblk_value TRAN "${line}")"
  fstype="$(lsblk_value FSTYPE "${line}")"
  classification="$(storage_classification "${mount_point}" "${removable}" "${transport}" "${fstype}")"
  stability="$(mount_stability "${mount_point}")"
  risk="$(storage_risk "${classification}" "${stability}")"
  printf '%s (%s, %s, %s risk)' "${mount_point}" "${classification}" "${stability}" "${risk}"
}

runtime_mount_is_unstable() {
  [[ "$(runtime_mount_json)" == *'"stability":"unstable"'* ]]
}

internet_status() {
  if has_command timeout; then
    timeout 2 bash -c '</dev/tcp/download.docker.com/443' >/dev/null 2>&1 && {
      printf 'ok'
      return 0
    }
  fi
  printf 'warning'
}

doctor_checks_json() {
  local first=1 package_manager internet
  package_manager="$(package_manager_status)"
  internet="$(internet_status)"
  printf '['
  emit_check() {
    if [[ "${first}" -eq 0 ]]; then
      printf ','
    fi
    first=0
    json_check "$@"
  }
  case "$(host_support_status)" in
    supported) emit_check "host-matrix" "Supported host" "ok" "This OS version and architecture are supported for this release." "" ;;
    untested) emit_check "host-matrix" "Supported host" "warning" "This host is recognized but not tested for this release." "Use a listed release host: ${AUTARK_OS_SUPPORTED_HOST_GUIDE}" ;;
    *) emit_check "host-matrix" "Supported host" "blocked" "This OS version or architecture is unsupported for this release." "See ${AUTARK_OS_SUPPORTED_HOST_GUIDE}" ;;
  esac
  case "${package_manager}" in
    apt-supported) emit_check "os" "Operating system" "ok" "This host uses a supported apt-based Linux distribution." "" ;;
    apt-unsupported) emit_check "os" "Operating system" "warning" "This host uses apt, but the distribution is not in the fully supported list." "Use manual dependency setup or a supported Debian, Ubuntu, or Raspberry Pi OS host." ;;
    *) emit_check "os" "Operating system" "blocked" "This host does not expose a supported package manager for automatic setup." "Use Debian, Ubuntu, Raspberry Pi OS, or install dependencies manually." ;;
  esac
  if has_command systemctl; then
    emit_check "systemd" "System service" "ok" "systemd is available for autark-os.service." ""
  else
    emit_check "systemd" "System service" "blocked" "systemd is not available on this host." "Use a Linux host with systemd for the current installer."
  fi
  if has_command sudo || [[ "$(id -u)" -eq 0 ]]; then
    emit_check "sudo" "Administrator access" "ok" "Administrator privileges are available for service installation." ""
  else
    emit_check "sudo" "Administrator access" "blocked" "sudo is not available and this shell is not running as root." "Install sudo or rerun as root."
  fi
  if [[ "${internet}" == "ok" ]]; then
    emit_check "internet" "Internet" "ok" "Outbound HTTPS connectivity is available." ""
  else
    emit_check "internet" "Internet" "warning" "Internet connectivity could not be confirmed." "Check network access before downloading dependencies or releases."
  fi
  report_install_requirements emit_check
  if bundled_java_available; then
    emit_check "java" "Java" "ok" "A compatible Java runtime is included in this Autark-OS release." ""
  elif has_command java; then
    emit_check "java" "Java" "ok" "Java is installed." ""
  elif supported_apt_host; then
    emit_check "java" "Java" "warning" "Java is missing, but this host can install it through apt." "Run with --auto-install-deps or install Java 21."
  else
    emit_check "java" "Java" "blocked" "Java is missing and automatic dependency setup is not supported here." "Install Java 21 manually."
  fi
  if has_command docker; then
    emit_check "docker" "Docker" "ok" "Docker is installed." ""
  elif supported_apt_host; then
    emit_check "docker" "Docker" "warning" "Docker is missing, but this host can install it through the guided dependency path." "Run with --auto-install-deps or install Docker."
  else
    emit_check "docker" "Docker" "warning" "Install Docker before installing Discover apps."
  fi
  if docker compose version >/dev/null 2>&1; then
    emit_check "docker-compose" "Docker Compose" "ok" "Docker Compose v2 is available." ""
  else
    emit_check "docker-compose" "Docker Compose" "warning" "Docker Compose v2 was not found." "Install the Docker Compose v2 plugin before installing apps."
  fi
  if has_command tailscale; then
    emit_check "tailscale" "Tailscale" "ok" "Tailscale is installed." ""
  else
    emit_check "tailscale" "Tailscale" "warning" "Tailscale is not installed." "Skip private access for now or install Tailscale."
  fi
  printf ']'
}

doctor_status() {
  local checks
  checks="$(doctor_checks_json)"
  if printf '%s' "${checks}" | grep -q '"status":"blocked"'; then
    printf 'blocked'
  elif printf '%s' "${checks}" | grep -q '"status":"warning"'; then
    printf 'ready_with_notes'
  else
    printf 'ready'
  fi
}

print_doctor_json() {
  local status runtime_path available_kb port checks
  checks="$(doctor_checks_json)"
  if printf '%s' "${checks}" | grep -q '"status":"blocked"'; then
    status="blocked"
  elif printf '%s' "${checks}" | grep -q '"status":"warning"'; then
    status="ready_with_notes"
  else
    status="ready"
  fi
  runtime_path="$(runtime_dir)"
  available_kb="$INSTALL_DISK_KB"
  port="$(server_port)"
  printf '{'
  printf '"schemaVersion":1'
  printf ',"status":'
  json_string "${status}"
  printf ',"recommendedNextAction":'
  case "${status}" in
    ready) json_string "This host is ready for Autark-OS installation." ;;
    ready_with_notes) json_string "Review warnings, then continue or install missing optional dependencies." ;;
    *) json_string "Resolve blockers before installing Autark-OS." ;;
  esac
  printf ',"host":{"os":'
  json_string "$(os_field PRETTY_NAME || true)"
  printf ',"architecture":'
  json_string "$(host_architecture)"
  printf ',"supportedHostPolicyVersion":'
  json_string "${AUTARK_OS_SUPPORTED_HOST_POLICY_VERSION}"
  printf ',"supportStatus":'
  json_string "$(host_support_status)"
  printf ',"packageManager":'
  json_string "$(package_manager_status)"
  printf '}'
  printf ',"runtime":{"path":'
  json_string "${runtime_path}"
  printf ',"probe":'
  json_string "$(path_probe "${runtime_path}")"
  printf ',"availableKb":%s}' "${available_kb:-0}"
  printf ',"service":{"port":%s}' "${port}"
  printf ',"checks":%s' "${checks}"
  printf '}\n'
}

print_doctor_text() {
  local status
  status="$(doctor_status)"
  cat <<DOCTOR
Autark-OS pre-install doctor

Status: ${status}
Host: $(os_field PRETTY_NAME || true) ($(host_architecture))
Package manager: $(package_manager_status)
Runtime data: $(runtime_dir)
Service port: $(server_port)

$(report_install_requirements print_install_check)
$STORAGE_GUIDANCE

Next action: $(
    case "${status}" in
      ready) printf 'This host is ready for Autark-OS installation.' ;;
      ready_with_notes) printf 'Review warnings, then continue or install missing optional dependencies.' ;;
      *) printf 'Resolve blockers before installing Autark-OS.' ;;
    esac
  )
DOCTOR
}

print_preinstall_doctor() {
  if [[ "${JSON_OUTPUT}" -eq 1 ]]; then
    print_doctor_json
  else
    print_doctor_text
  fi
}

write_installer_state() {
  local status="$1"
  local stage="$2"
  local state_directory state_file
  state_directory="$(state_dir)"
  state_file="${state_directory}/installer-state.json"
  mkdir -p "${state_directory}"
  {
    printf '{'
    printf '"schemaVersion":1'
    printf ',"status":'
    json_string "${status}"
    printf ',"lastCompletedStage":'
    json_string "${stage}"
    printf ',"currentStage":'
    json_string "${CURRENT_INSTALL_STAGE}"
    printf ',"stateDir":'
    json_string "${state_directory}"
    printf ',"selectedOptions":{"runtimeDir":'
    json_string "$(runtime_dir)"
    printf ',"installDir":'
    json_string "$(install_dir)"
    printf ',"configDir":'
    json_string "$(config_dir)"
    printf ',"logDir":'
    json_string "$(log_dir)"
    printf ',"port":%s}' "$(server_port)"
    printf ',"artifact":{"releaseBundle":'
    json_string "${RELEASE_BUNDLE_DIR}"
    printf ',"backendJar":'
    json_string "${RELEASE_JAR}"
    printf '}'
    printf ',"recoveryCommand":'
    json_string "Rerun this installer with the same options to resume safely."
    printf '}\n'
  } >"${state_file}"
  chmod 0644 "${state_file}"
}

initialize_install_session() {
  if [[ "${DRY_RUN}" -eq 1 ]]; then
    log "Dry run: installer state and logs will be created only during a real installation."
    return 0
  fi
  INSTALL_SESSION_ACTIVE=1
  CURRENT_INSTALL_STAGE="preflight"
  local state_directory
  state_directory="$(state_dir)"
  mkdir -p "${state_directory}"
  INSTALLER_LOG_FILE="${state_directory}/installer.log"
  touch "${INSTALLER_LOG_FILE}"
  chmod 0644 "${INSTALLER_LOG_FILE}"
  exec 7>&1 8>&2
  exec > >(tee -a "${INSTALLER_LOG_FILE}" >&7) 2>&1
  INSTALLER_LOGGER_PID=$!
  write_installer_state "running" "${LAST_COMPLETED_STAGE}"
  log "Installer log: ${INSTALLER_LOG_FILE}"
}

begin_install_stage() {
  CURRENT_INSTALL_STAGE="$1"
  log "Starting stage: ${CURRENT_INSTALL_STAGE}."
  [[ "${INSTALL_SESSION_ACTIVE}" -eq 0 ]] || write_installer_state "running" "${LAST_COMPLETED_STAGE}"
}

complete_install_stage() {
  LAST_COMPLETED_STAGE="$1"
  log "Completed stage: ${LAST_COMPLETED_STAGE}."
  [[ "${INSTALL_SESSION_ACTIVE}" -eq 0 ]] || write_installer_state "running" "${LAST_COMPLETED_STAGE}"
}

plan_warnings_json() {
  local first=1
  printf '['
  for warning in \
    "confirm-host-mutation|Review and confirm the install plan before changing this host." \
    "docker-required-for-apps|Autark-OS can start without Docker, but Discover app installs need Docker." \
    "tailscale-optional|Tailscale can be skipped for local-only use and configured later."; do
    if [[ "${first}" -eq 0 ]]; then
      printf ','
    fi
    first=0
    json_warning "${warning%%|*}" "${warning#*|}"
  done
  if runtime_mount_is_unstable; then
    if [[ "${first}" -eq 0 ]]; then
      printf ','
    fi
    json_warning "unstable-runtime-mount" "The selected runtime path appears to be on a desktop auto-mount. Use a stable /mnt path mounted by UUID for Autark-OS settings and default backups."
  fi
  printf ']'
}

print_plan_json() {
  local mode audience os_name arch package_manager runtime_dir install_dir config_dir log_dir port include_node docker_family docker_codename
  mode="$(install_mode)"
  audience="$(install_audience)"
  os_name="$(os_field PRETTY_NAME || true)"
  arch="$(host_architecture)"
  package_manager="$(package_manager_status)"
  runtime_dir="$(runtime_dir)"
  install_dir="$(install_dir)"
  config_dir="$(config_dir)"
  log_dir="$(log_dir)"
  port="$(server_port)"
  docker_family="$(docker_repository_family 2>/dev/null || true)"
  docker_codename="$(docker_repository_codename 2>/dev/null || true)"
  include_node=1
  [[ -n "${RELEASE_JAR}" ]] && include_node=0
  printf '{'
  printf '"schemaVersion":1'
  printf ',"mode":'
  json_string "${mode}"
  printf ',"audience":'
  json_string "${audience}"
  printf ',"host":{"os":'
  json_string "${os_name:-unknown}"
  printf ',"architecture":'
  json_string "${arch}"
  printf ',"supportedHostPolicyVersion":'
  json_string "${AUTARK_OS_SUPPORTED_HOST_POLICY_VERSION}"
  printf ',"packageManager":'
  json_string "${package_manager}"
  printf '}'
  printf ',"paths":{"runtimeDir":'
  json_string "${runtime_dir}"
  printf ',"installDir":'
  json_string "${install_dir}"
  printf ',"configDir":'
  json_string "${config_dir}"
  printf ',"logDir":'
  json_string "${log_dir}"
  printf '}'
  printf ',"storage":'
  storage_report_json
  printf ',"service":{"name":"autark-os","port":%s,"startAfterInstall":%s}' "${port}" "$([[ "${NO_START}" -eq 1 ]] && printf false || printf true)"
  printf ',"artifact":{"releaseBundle":'
  json_string "${RELEASE_BUNDLE_DIR}"
  printf ',"backendJar":'
  json_string "${RELEASE_JAR}"
  printf ',"artifactArchitecture":'
  json_string "$(release_metadata_value AUTARK_OS_ARTIFACT_ARCHITECTURE)"
  printf ',"runtimeArchitecture":'
  json_string "$(release_metadata_value AUTARK_OS_RUNTIME_ARCHITECTURE)"
  printf '}'
  printf ',"dependencies":['
  plan_dependencies "${include_node}"
  printf ']'
  printf ',"dependencyPolicy":{"docker":{"preserveCompatibleExistingInstall":true,"removeConflictsAutomatically":false,"repositoryBaseUrl":"https://download.docker.com","repositoryFamily":'
  json_string "${docker_family}"
  printf ',"repositoryCodename":'
  json_string "${docker_codename}"
  printf '},"tailscale":{"optional":true,"configuredDuringBaseInstall":false}}'
  printf ',"actions":'
  json_string_array "prepare Autark-OS runtime, config, log, and install directories" "install Autark-OS system service" "install autark-os helper command" "configure Docker access when available" "leave optional private access for browser setup" "start autark-os service unless disabled"
  printf ',"warnings":'
  plan_warnings_json
  printf ',"checks":['
  json_check "${MEMORY_CHECK[@]}"
  printf ','
  json_check "${DISK_CHECK[@]}"
  printf ','
  json_check "${PORT_CHECK[@]}"
  printf '],"blockers":['
  local first=1
  emit_blocker() {
    [[ "$3" == blocked ]] || return 0
    if (( !first )); then printf ','; fi
    first=0
    json_check "$@"
  }
  report_install_requirements emit_blocker
  printf ']'
  printf '}\n'
}

print_plan_text() {
  local mode audience runtime_dir install_dir config_dir log_dir port
  mode="$(install_mode)"
  audience="$(install_audience)"
  runtime_dir="$(runtime_dir)"
  install_dir="$(install_dir)"
  config_dir="$(config_dir)"
  log_dir="$(log_dir)"
  port="$(server_port)"
  cat <<PLAN
Autark-OS install plan

Mode: ${mode}
Audience: ${audience}
Host: $(os_field PRETTY_NAME || true) ($(host_architecture))
Package manager: $(package_manager_status)

Paths:
  Runtime data: ${runtime_dir}
  Binaries: ${install_dir}
  Config: ${config_dir}
  Logs: ${log_dir}

$(report_install_requirements print_install_check)

Storage:
  $STORAGE_GUIDANCE
  Recommendation: $(storage_recommendation_summary)
  Runtime mount: $(runtime_mount_summary)

Service:
  Name: autark-os
  Port: ${port}
  Start after install: $([[ "${NO_START}" -eq 1 ]] && printf no || printf yes)

Actions:
  - prepare Autark-OS runtime, config, log, and install directories
  - install Autark-OS system service
  - install autark-os helper command
  - configure Docker access when available
  - leave optional private access for browser setup
  - start autark-os service unless disabled

Warnings:
  - Review and confirm the install plan before changing this host.
  - Autark-OS can start without Docker, but Discover app installs need Docker.
  - Tailscale can be skipped for local-only use and configured later.
PLAN
}

print_install_plan() {
  if [[ "${JSON_OUTPUT}" -eq 1 ]]; then
    print_plan_json
  else
    print_plan_text
  fi
}

print_dependency_plan() {
  log "Host: $(os_field PRETTY_NAME || true) ($(host_architecture))"
  log "Package manager: $(apt_support_label)"
  log "Python 3: $(dependency_state python3 'python3 --version')"
  log "App drive tools: rsync $(dependency_state rsync 'rsync --version'), chattr $(dependency_state chattr 'command -v chattr')"
  if bundled_java_available; then
    log "Java: bundled with this Autark-OS release"
  else
    log "Java: $(dependency_state java 'java -version')"
  fi
  if [[ -n "${RELEASE_JAR}" ]]; then
    log "Node.js: not required for release-bundle install"
    log "Yarn: not required for release-bundle install"
  else
    log "Node.js: $(dependency_state node 'node --version')"
    log "Yarn: $(dependency_state yarn 'yarn --version')"
  fi
  if has_command docker; then
    log "Docker: present"
  else
    log "Docker: missing"
  fi
  log "Docker Compose: $(dependency_state docker-compose 'docker compose version')"
  log "Tailscale: $(dependency_state tailscale 'tailscale version')"
}

docker_compose_v2_available() {
  has_command docker && docker compose version >/dev/null 2>&1
}

docker_daemon_reachable() {
  has_command docker || return 1
  if [[ "$(id -u)" -eq 0 ]]; then
    docker info >/dev/null 2>&1
  else
    sudo docker info >/dev/null 2>&1
  fi
}

docker_repository_family() {
  case "$(os_field ID || true)" in
    ubuntu) printf 'ubuntu\n' ;;
    debian|raspbian) printf 'debian\n' ;;
    *) return 1 ;;
  esac
}

docker_repository_codename() {
  local os_id version codename
  os_id="$(os_field ID || true)"
  version="$(os_field VERSION_ID || true)"
  codename="$(os_field UBUNTU_CODENAME || true)"
  [[ -n "${codename}" ]] || codename="$(os_field VERSION_CODENAME || true)"
  if [[ -n "${codename}" ]]; then
    printf '%s\n' "${codename}"
    return 0
  fi
  case "${os_id}:${version}" in
    debian:12|raspbian:12) printf 'bookworm\n' ;;
    debian:13|raspbian:13) printf 'trixie\n' ;;
    raspbian:11) printf 'bullseye\n' ;;
    ubuntu:24.04) printf 'noble\n' ;;
    ubuntu:26.04) printf 'resolute\n' ;;
    *) return 1 ;;
  esac
}

configure_official_docker_repository() {
  local family codename architecture key_url repository_url source_file key_file temp_key temp_source
  family="$(docker_repository_family)" || die "Could not map this host to Docker's Debian or Ubuntu package repository."
  codename="$(docker_repository_codename)" || die "Could not determine the Docker repository codename for this host."
  architecture="$(host_architecture)"
  key_url="https://download.docker.com/linux/${family}/gpg"
  repository_url="https://download.docker.com/linux/${family}"
  key_file="/etc/apt/keyrings/docker.asc"
  source_file="/etc/apt/sources.list.d/docker.sources"

  log "Configuring Docker's official ${family} apt repository (${codename}, ${architecture})."
  if [[ "${DRY_RUN}" -eq 1 ]]; then
    printf '+ install -m 0755 -d /etc/apt/keyrings\n'
    printf '+ curl -fsSL %q -o %q\n' "${key_url}" "${key_file}"
    printf '+ write %q for %s %s stable packages\n' "${source_file}" "${repository_url}" "${codename}"
    printf '+ apt-get update\n'
    return 0
  fi

  run_root install -m 0755 -d /etc/apt/keyrings
  temp_key="$(mktemp)"
  temp_source="$(mktemp)"
  if ! curl -fsSL "${key_url}" -o "${temp_key}"; then
    rm -f "${temp_key}" "${temp_source}"
    die "Docker's repository signing key could not be downloaded. Check internet access to download.docker.com, then retry."
  fi
  cat >"${temp_source}" <<SOURCE
Types: deb
URIs: ${repository_url}
Suites: ${codename}
Components: stable
Architectures: ${architecture}
Signed-By: ${key_file}
SOURCE
  run_root install -m 0644 "${temp_key}" "${key_file}"
  run_root install -m 0644 "${temp_source}" "${source_file}"
  rm -f "${temp_key}" "${temp_source}"
  run_root apt-get update
}

install_official_docker_engine() {
  local package
  local conflicts=()
  for package in docker.io docker-compose docker-compose-v2 docker-doc podman-docker containerd runc; do
    if apt_package_installed "${package}"; then
      conflicts+=("${package}")
    fi
  done
  if [[ "${#conflicts[@]}" -gt 0 ]]; then
    die "Docker is incomplete, but conflicting system packages are installed: ${conflicts[*]}. Autark-OS will not remove or replace an existing container runtime automatically. Remove the conflicts intentionally or restore a working 'docker compose' installation, then retry."
  fi
  configure_official_docker_repository
  log "Installing Docker Engine and Compose v2 from Docker's official apt repository."
  run_root env DEBIAN_FRONTEND=noninteractive apt-get install -y \
    docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  run_root systemctl enable --now docker
}

install_native_compose_for_existing_engine() {
  local os_id version package=""
  os_id="$(os_field ID || true)"
  version="$(os_field VERSION_ID || true)"
  case "${os_id}:${version}" in
    ubuntu:24.04|ubuntu:26.04) package="docker-compose-v2" ;;
    debian:13|raspbian:13) package="docker-compose" ;;
  esac
  [[ -n "${package}" ]] || die "Docker is installed, but Compose v2 is missing. This existing Docker package family cannot be upgraded safely by Autark-OS. Install Compose v2 for the existing engine, then retry."
  log "Installing ${package} for the existing distribution-managed Docker engine."
  run_root apt-get update
  run_root env DEBIAN_FRONTEND=noninteractive apt-get install -y "${package}"
  if [[ "${DRY_RUN}" -eq 1 ]]; then
    log "Dry run: Docker Compose v2 would be verified after package installation."
    return 0
  fi
  docker_compose_v2_available || die "${package} installed, but 'docker compose' is still unavailable. Repair the existing Docker installation, then retry."
}

ensure_docker_dependencies() {
  if ! has_command docker; then
    install_official_docker_engine
  elif ! docker_compose_v2_available; then
    install_native_compose_for_existing_engine
  else
    log "Existing Docker Engine and Compose v2 installation is compatible; preserving it."
  fi

  if ! docker_daemon_reachable; then
    log "Docker is installed, but its daemon is not reachable. Starting Docker."
    run_root systemctl enable --now docker
  fi
}

install_dependencies_apt() {
  supported_apt_host || die "--auto-install-deps currently supports Debian, Ubuntu, and Raspberry Pi OS hosts with apt-get. Install dependencies manually or use a supported host."
  has_command sudo || [[ "$(id -u)" -eq 0 ]] || die "sudo is required to install host dependencies."
  print_dependency_plan
  log "Installing missing supported host dependencies with apt."
  local packages=()
  local package
  for package in ca-certificates curl gnupg git python3 rsync e2fsprogs; do
    apt_package_installed "${package}" || packages+=("${package}")
  done
  if [[ ! -x "${RELEASE_BUNDLE_DIR:+${RELEASE_BUNDLE_DIR}/runtime/bin/java}" ]]; then
    java_21_available || packages+=(openjdk-21-jre-headless)
  fi
  if [[ -z "${RELEASE_JAR}" ]]; then
    has_command node || packages+=(nodejs)
    has_command npm || packages+=(npm)
  fi
  if [[ "${#packages[@]}" -gt 0 ]]; then
    run_root apt-get update
    run_root env DEBIAN_FRONTEND=noninteractive apt-get install -y "${packages[@]}"
  else
    log "Required apt packages are already installed."
  fi
  if [[ -z "${RELEASE_JAR}" ]]; then
    if ! yarn_1_available; then
      run_root npm install -g yarn@1.22.22
    fi
  fi
  ensure_docker_dependencies
  log "Tailscale is optional and is not installed or signed in during base installation. Configure private access later from Autark-OS Access."
}

verify_docker_runtime() {
  [[ "${DRY_RUN}" -eq 0 ]] || { log "Dry run: Docker daemon and disposable-container verification would run after package installation."; return 0; }
  docker_daemon_reachable || die "Docker is installed but its daemon is not reachable even with administrator privileges. Run 'sudo systemctl status docker', fix the reported service error, then retry."
  docker_compose_v2_available || die "Docker Compose v2 is required before Autark-OS can install apps. Repair the Docker installation so 'docker compose version' succeeds, then retry."
  if has_command timeout; then
    if [[ "$(id -u)" -eq 0 ]]; then
      timeout 90 docker run --rm --pull=missing hello-world >/dev/null 2>&1 || die "Docker could not download and run its hello-world verification container. Check Docker service and registry access, then retry."
    else
      timeout 90 sudo docker run --rm --pull=missing hello-world >/dev/null 2>&1 || die "Docker could not download and run its hello-world verification container. Check Docker service and registry access, then retry."
    fi
  fi
}

preflight() {
  log "Running preflight checks."
  report_install_requirements print_install_check
  log "$STORAGE_GUIDANCE"
  if [[ "${AUTO_INSTALL_DEPS}" -eq 0 ]]; then
    print_dependency_plan
  fi
  if [[ "${AUTO_INSTALL_DEPS}" -eq 1 ]]; then
    install_dependencies_apt
  fi
  if ! has_command python3 && [[ "${DRY_RUN}" -eq 0 || "${AUTO_INSTALL_DEPS}" -eq 0 ]]; then
    die "Python 3 is required for safe installation and removal. Install python3 or retry with --auto-install-deps."
  fi
  local bundled_java="${RELEASE_BUNDLE_DIR:+${RELEASE_BUNDLE_DIR}/runtime/bin/java}"
  if [[ -x "${bundled_java:-}" ]]; then
    log "Using bundled Java runtime at ${bundled_java}."
  elif ! has_command java; then
    if [[ "${DRY_RUN}" -eq 1 && "${AUTO_INSTALL_DEPS}" -eq 1 && "$(package_manager_status)" == "apt-supported" ]]; then
      log "Dry run: Java 21 would be installed before service setup."
    else
      die "Java 21 is required. Install Java, then rerun this script."
    fi
  else
    local java_major
    java_major="$(java_major_version java)" || java_major=""
    if [[ ! "${java_major}" =~ ^[0-9]+$ || "${java_major}" -lt 21 ]]; then
      if [[ "${DRY_RUN}" -eq 1 && "${AUTO_INSTALL_DEPS}" -eq 1 && "$(package_manager_status)" == "apt-supported" ]]; then
        log "Dry run: Java 21 would replace detected Java major version ${java_major:-unknown} before service setup."
      else
        die "Java 21 or newer is required. Detected Java major version: ${java_major:-unknown}"
      fi
    fi
  fi
  if [[ -z "${RELEASE_JAR}" ]]; then
    has_command node || die "Node.js is required to build the frontend. Use --release-bundle or --release-jar to install a packaged release without Node."
    has_command yarn || die "Yarn is required to build the frontend. Use --release-bundle or --release-jar to install a packaged release without Yarn."
    local yarn_version
    yarn_version="$(yarn --version 2>/dev/null || true)"
    [[ "${yarn_version}" == 1.* ]] || log "Yarn 1.x is expected for this repo. Detected: ${yarn_version:-unknown}."
  fi
  has_command sudo || [[ "$(id -u)" -eq 0 ]] || die "sudo is required to install Autark-OS as a system service."
  if has_command docker; then
    local docker_output=""
    if ! docker_output="$(docker version 2>&1 >/dev/null)"; then
      if grep -qiE 'permission denied|denied while trying to connect|Got permission denied' <<<"${docker_output}"; then
        log "Docker is installed, but this shell cannot access the Docker socket yet. The installed appliance runs as root."
      else
        log "Docker is installed, but the daemon is not reachable yet. Discover installs need Docker running."
      fi
    fi
    docker compose version >/dev/null 2>&1 || log "Docker Compose v2 was not found. Discover installs need the Docker Compose plugin."
  else
    log "Docker is not installed yet. The service installer will warn and continue, but app installs need Docker."
  fi
  verify_docker_runtime
  if has_command tailscale; then
    tailscale status >/dev/null 2>&1 || log "Tailscale is installed, but this host is not connected yet. Private app links can be enabled after Tailscale setup."
  else
    log "Tailscale is not installed yet. Private app links can be enabled after Tailscale setup."
  fi
  print_storage_targets
}

print_path_target() {
  local label="$1"
  local path="$2"
  [[ -n "${path}" ]] || return 0
  log "${label}: ${path}"
  local probe="${path}"
  while [[ ! -e "${probe}" && "${probe}" != "/" ]]; do
    probe="$(dirname "${probe}")"
  done
  if has_command findmnt; then
    findmnt -T "${probe}" -o TARGET,SOURCE,FSTYPE,OPTIONS -n 2>/dev/null | sed 's/^/[autark-os bootstrap]   mount: /' || true
  fi
  df -h "${probe}" 2>/dev/null | awk 'NR == 2 {printf "[autark-os bootstrap]   space: %s used of %s, %s available on %s\n", $3, $2, $4, $6}' || true
}

print_storage_targets() {
  print_path_target "Runtime data target" "${RUNTIME_DIR_OVERRIDE:-/var/lib/autark-os}"
  [[ -n "${INSTALL_DIR_OVERRIDE}" ]] && print_path_target "Binary install target" "${INSTALL_DIR_OVERRIDE}"
  [[ -n "${CONFIG_DIR_OVERRIDE}" ]] && print_path_target "Config target" "${CONFIG_DIR_OVERRIDE}"
  [[ -n "${LOG_DIR_OVERRIDE}" ]] && print_path_target "Log target" "${LOG_DIR_OVERRIDE}"
  return 0
}

install_frontend_dependencies() {
  log "Installing frontend dependencies."
  if [[ -f "${REPO_ROOT}/frontend/yarn.lock" ]]; then
    (cd "${REPO_ROOT}/frontend" && yarn install --frozen-lockfile)
  else
    (cd "${REPO_ROOT}/frontend" && yarn install)
  fi
}

build_project() {
  if [[ "${INSTALL_ONLY}" -eq 1 ]]; then
    log "Skipping build because --install-only was provided."
    return 0
  fi
  install_frontend_dependencies
  if [[ "${SKIP_TESTS}" -eq 0 ]]; then
    log "Running backend tests."
    "${REPO_ROOT}/backend/gradlew" -p "${REPO_ROOT}/backend" test
  fi
  log "Building production backend jar with embedded frontend."
  "${REPO_ROOT}/backend/gradlew" -p "${REPO_ROOT}/backend" bootJar
}

install_service() {
  local args=()
  local env_args=("AUTARK_OS_RUNTIME_DIR=$(runtime_dir)" "AUTARK_OS_SERVER_PORT=$(server_port)")
  local passthrough_name
  if [[ "${NO_START}" -eq 1 ]]; then
    args+=(--no-start)
  fi
  [[ -n "${RUNTIME_DIR_OVERRIDE}" ]] && args+=(--runtime-dir "${RUNTIME_DIR_OVERRIDE}")
  [[ -n "${INSTALL_DIR_OVERRIDE}" ]] && args+=(--install-dir "${INSTALL_DIR_OVERRIDE}") && env_args+=("AUTARK_OS_INSTALL_DIR=${INSTALL_DIR_OVERRIDE}")
  [[ -n "${CONFIG_DIR_OVERRIDE}" ]] && args+=(--config-dir "${CONFIG_DIR_OVERRIDE}") && env_args+=("AUTARK_OS_CONFIG_DIR=${CONFIG_DIR_OVERRIDE}")
  [[ -n "${LOG_DIR_OVERRIDE}" ]] && args+=(--log-dir "${LOG_DIR_OVERRIDE}") && env_args+=("AUTARK_OS_LOG_DIR=${LOG_DIR_OVERRIDE}")
  [[ -n "${SERVER_PORT_OVERRIDE}" ]] && args+=(--port "${SERVER_PORT_OVERRIDE}")
  for passthrough_name in \
    AUTARK_OS_SERVICE_NAME AUTARK_OS_SERVICE_FILE \
    AUTARK_OS_CLI_LINK AUTARK_OS_JAVA_BIN AUTARK_OS_RUNTIME_IMAGE \
    AUTARK_OS_ALLOW_INSTALL_COLLISION \
    AUTARK_OS_UPDATE_CHANNEL AUTARK_OS_INSTALL_METHOD AUTARK_OS_UPDATE_REPOSITORY \
    AUTARK_OS_ASSUME_DEPENDENCIES_INSTALLED; do
    if [[ -n "${!passthrough_name:-}" ]]; then
      env_args+=("${passthrough_name}=${!passthrough_name}")
    fi
  done
  if [[ -n "${RELEASE_JAR}" ]]; then
    env_args+=("AUTARK_OS_BACKEND_JAR=${RELEASE_JAR}")
    if [[ -n "${RELEASE_BUNDLE_DIR}" && -x "${RELEASE_BUNDLE_DIR}/runtime/bin/java" ]]; then
      env_args+=("AUTARK_OS_JAVA_BIN=${RELEASE_BUNDLE_DIR}/runtime/bin/java")
    fi
    local release_version release_sha release_date release_channel
    release_version="$(release_metadata_value AUTARK_OS_VERSION)"
    release_sha="$(release_metadata_value AUTARK_OS_BUILD_SHA)"
    release_date="$(release_metadata_value AUTARK_OS_BUILD_DATE)"
    release_channel="$(release_metadata_value AUTARK_OS_UPDATE_CHANNEL)"
    [[ -n "${release_version}" ]] && env_args+=("AUTARK_OS_VERSION=${release_version}")
    [[ -n "${release_sha}" ]] && env_args+=("AUTARK_OS_BUILD_SHA=${release_sha}")
    [[ -n "${release_date}" ]] && env_args+=("AUTARK_OS_BUILD_DATE=${release_date}")
    [[ -n "${release_channel}" ]] && env_args+=("AUTARK_OS_UPDATE_CHANNEL=${release_channel}")
  fi
  if [[ "${DRY_RUN}" -eq 1 ]]; then
    args+=(--dry-run)
    if [[ "${AUTO_INSTALL_DEPS}" -eq 1 && "$(package_manager_status)" == "apt-supported" ]]; then
      env_args+=("AUTARK_OS_ASSUME_DEPENDENCIES_INSTALLED=1")
    fi
    log "Previewing Autark-OS system service installation."
    env "${env_args[@]}" "${INSTALL_SCRIPT}" "${args[@]}"
    return 0
  fi
  log "Installing Autark-OS system service."
  if [[ "$(id -u)" -eq 0 ]]; then
    env "${env_args[@]}" "${INSTALL_SCRIPT}" "${args[@]}"
  else
    sudo env "${env_args[@]}" "${INSTALL_SCRIPT}" "${args[@]}"
  fi
}


# Show first-claim proof only to the administrator running a fresh install.
# The installer log is readable by other users. Never send this through tee.
show_owner_code() {
  [[ "$EUID" -eq 0 && -t 0 && -t 1 && -z "${INSTALLER_LOGGER_PID}" ]] || return 0
  [[ "${NO_START}" -eq 0 && "${DRY_RUN}" -eq 0 && "${JSON_OUTPUT}" -eq 0 ]] || return 0
  local proof
  proof="$(runtime_dir)/config/admin-setup-code"
  [[ -f "$proof" && ! -L "$proof" && -O "$proof" ]] || return 0
  printf '\nEnter this one-time setup code in your dashboard. Keep it private.\n'
  head -n 1 -- "$proof" || printf 'Use the local recovery command above to retrieve your code.\n'
}

print_next_steps() {
  local port="${SERVER_PORT_OVERRIDE:-8082}"
  local lan_ip=""
  if has_command hostname; then
    lan_ip="$(hostname -I 2>/dev/null | awk '{print $1}')"
  fi
  if [[ "${DRY_RUN}" -eq 1 ]]; then
    local install_command="./scripts/bootstrap-autark-os.sh"
    if [[ -n "${RELEASE_BUNDLE_DIR}" ]]; then
      install_command="${RELEASE_BUNDLE_DIR}/scripts/autark-os install --yes"
    elif [[ -n "${RELEASE_JAR}" ]]; then
      install_command="./scripts/bootstrap-autark-os.sh --release-jar ${RELEASE_JAR}"
    fi
    cat <<NEXT

Autark-OS installation preview completed.

Run without --dry-run to install:
  ${install_command}

To store runtime data on an SSD:
  ${install_command} --runtime-dir /mnt/autark-os-ssd/autark-os

After install, open from this device:
  http://localhost:${port}

LAN URL:
  $([[ -n "${lan_ip}" ]] && printf 'http://%s:%s' "${lan_ip}" "${port}" || printf 'Run "hostname -I" after install, then open http://<host-ip>:%s' "${port}")

NEXT
    return 0
  fi

  if [[ "${NO_START}" -eq 1 ]]; then
    cat <<NEXT

Autark-OS was installed but not started.

Start it when ready:
  autark-os start

Then open:
  http://localhost:${port}

LAN URL:
  $([[ -n "${lan_ip}" ]] && printf 'http://%s:%s' "${lan_ip}" "${port}" || printf 'Run "hostname -I", then open http://<host-ip>:%s' "${port}")

NEXT
    return 0
  fi

  cat <<NEXT

Autark-OS installation completed.

Open:
  http://localhost:${port}

LAN URL:
  $([[ -n "${lan_ip}" ]] && printf 'http://%s:%s' "${lan_ip}" "${port}" || printf 'Run "hostname -I", then open http://<host-ip>:%s' "${port}")

Useful commands:
  sudo autark-os admin setup-code
  autark-os doctor
  autark-os where
  autark-os setup --print-next-step
  autark-os status
  autark-os logs

If this is a headless or remote homelab host, use the LAN URL from another device on the same network.
If the installer does not show a setup code, use the local administrator command above.

NEXT
}

service_url() {
  printf 'http://localhost:%s' "${SERVER_PORT_OVERRIDE:-8082}"
}

print_service_startup_diagnostics() {
  local service_name="${AUTARK_OS_SERVICE_NAME:-autark-os}"
  log "Autark-OS service startup diagnostics follow. These details are also saved in ${INSTALLER_LOG_FILE}."
  if has_command systemctl; then
    systemctl show "${service_name}.service" \
      --property=ActiveState,SubState,Result,ExecMainCode,ExecMainStatus,NRestarts \
      --no-pager 2>&1 || true
    systemctl status "${service_name}.service" --no-pager --full 2>&1 || true
  else
    log "systemctl is unavailable, so service state could not be collected."
  fi
  if has_command journalctl; then
    printf '\nRecent %s.service logs:\n' "${service_name}"
    journalctl -u "${service_name}.service" --no-pager -n 120 2>&1 || true
  else
    log "journalctl is unavailable, so recent service logs could not be collected."
  fi
}

# The portable launcher extracts to a new directory on every run. Compare
# installed files and settings, never the temporary extraction path.
same_service_install() {
  local target config unit
  target="$(install_dir)"
  config="$(config_dir)/autark-os.env"
  unit="${AUTARK_OS_SERVICE_NAME:-autark-os}.service"
  [[ -n "$RELEASE_BUNDLE_DIR" && -f "$config" && -x "$target/runtime/bin/java" ]] || return 1
  cmp -s "$RELEASE_BUNDLE_DIR/autark-os-release.json" "$target/release-metadata/autark-os-release.json" || return 1
  cmp -s "$RELEASE_JAR" "$target/backend/autark-os-backend.jar" || return 1
  grep -Fxq "AUTARK_OS_RUNTIME_ROOT=$(runtime_dir)" "$config" &&
    grep -Fxq "AUTARK_OS_INSTALL_DIR=$target" "$config" &&
    grep -Fxq "AUTARK_OS_CONFIG_DIR=$(config_dir)" "$config" &&
    grep -Fxq "AUTARK_OS_LOG_DIR=$(log_dir)" "$config" &&
    grep -Fxq "SERVER_PORT=$(server_port)" "$config" &&
    systemctl is-enabled --quiet "$unit"
}

verify_service_health() {
  [[ "$DRY_RUN" -eq 0 ]] || return 0
  if [[ "$NO_START" -eq 1 ]]; then
    log "Service start was skipped, so readiness will be checked after 'autark-os start'."
    return 0
  fi
  local unit="${AUTARK_OS_SERVICE_NAME:-autark-os}.service" state response
  local deadline=$((SECONDS + 300)) notice=$((SECONDS + 30))
  while (( SECONDS < deadline )); do
    state="$(systemctl show "$unit" --property=SubState --value)" || state=unknown
    case "$state" in
      running)
        if response="$(curl -fsS --max-time 2 "$(service_url)/api/health" 2>/dev/null)" &&
          python3 -c 'import json, sys; sys.exit(json.load(sys.stdin).get("status") != "ok")' <<<"$response" 2>/dev/null; then
          return 0
        fi
        ;;
      failed|dead|auto-restart*|unknown)
        print_service_startup_diagnostics
        die "Autark-OS stopped during startup. Check 'autark-os logs' before trying again."
        ;;
    esac
    if (( SECONDS >= notice )); then
      log "Waiting for the dashboard to open. Leave this installer running."
      notice=$((SECONDS + 30))
    fi
    sleep 2
  done
  print_service_startup_diagnostics
  die "The dashboard has not responded yet. Check 'autark-os status' and 'autark-os logs'. For help, run 'autark-os support-bundle --output ./autark-os-support.tar.gz'."
}

open_browser_when_available() {
  [[ "${NO_START}" -eq 0 ]] || return 0
  [[ -n "${DISPLAY:-}${WAYLAND_DISPLAY:-}" ]] || return 0
  has_command xdg-open || return 0
  xdg-open "$(service_url)" >/dev/null 2>&1 || log "Browser could not be opened automatically. Use $(service_url)."
}

main() {
  parse_args "$@"
  verify_release_architecture
  local resume=0 owner_pid=""
  if [[ "$RESUME_STARTUP" -eq 1 && -z "$RELEASE_BUNDLE_DIR" ]]; then
    die "Resuming startup requires the original release bundle."
  fi
  # Matching a retry requires reading the installed private configuration.
  if [[ "$RESUME_STARTUP" -eq 1 ]]; then
    verify_release_checksum
    request_administrator_privileges "$@"
  fi
  if [[ "$NO_START" -eq 0 ]] && same_service_install; then
    resume=1
    owner_pid="$(systemctl show "${AUTARK_OS_SERVICE_NAME:-autark-os}.service" --property=MainPID --value 2>/dev/null || true)"
  elif [[ "$RESUME_STARTUP" -eq 1 ]]; then
    die "The installed release or settings differ. Use the original installer and storage and port choices."
  fi
  inspect_install_requirements "$(runtime_dir)" "$(server_port)" "$owner_pid"
  if [[ "${DOCTOR_ONLY}" -eq 1 ]]; then
    print_preinstall_doctor
    exit 0
  fi
  if [[ "${PLAN_ONLY}" -eq 1 ]]; then
    if [[ -n "${STATE_DIR_OVERRIDE}" ]] && ! install_requirements_blocked; then
      write_installer_state "planned" "plan"
    fi
    print_install_plan
    exit 0
  fi
  enforce_supported_host
  require_install_resources || die "Resolve the blocked checks and retry. No installation changes were made."
  [[ "$RESUME_STARTUP" -eq 1 ]] || verify_release_checksum
  if [[ -n "${RELEASE_JAR}" ]]; then
    request_administrator_privileges "$@"
    if [[ "$DRY_RUN" -eq 1 ]]; then resume=0; fi
    if [[ "$resume" -eq 1 ]]; then LAST_COMPLETED_STAGE=service-install; fi
    initialize_install_session
    if [[ "$resume" -eq 0 ]]; then
      begin_install_stage "preflight"
      preflight
      complete_install_stage "preflight"
      begin_install_stage "prepare-release"
      build_project
      complete_install_stage "prepare-release"
    fi
  elif [[ "${AUTARK_OS_SOURCE_PREPARED:-0}" != "1" ]]; then
    preflight
    build_project
    export AUTARK_OS_SOURCE_PREPARED=1
    request_administrator_privileges "$@"
    initialize_install_session
    LAST_COMPLETED_STAGE="build"
    [[ "${INSTALL_SESSION_ACTIVE}" -eq 0 ]] || write_installer_state "running" "${LAST_COMPLETED_STAGE}"
  else
    initialize_install_session
    LAST_COMPLETED_STAGE="build"
    [[ "${INSTALL_SESSION_ACTIVE}" -eq 0 ]] || write_installer_state "running" "${LAST_COMPLETED_STAGE}"
  fi

  local fresh_owner=0
  if [[ ! -e "$(runtime_dir)/autark-os.db" && ! -e "$(runtime_dir)/config/admin-setup-code" ]]; then
    fresh_owner=1
  fi
  if [[ "$resume" -eq 0 ]]; then
    begin_install_stage "service-install"
    install_service
    complete_install_stage "service-install"
  fi
  begin_install_stage "service-health"
  if [[ "$resume" -eq 1 ]]; then
    log "This release is already installed. Checking the existing dashboard."
    # start is idempotent for a running service, including a JVM still warming up.
    systemctl start "${AUTARK_OS_SERVICE_NAME:-autark-os}.service" || die "Autark-OS could not start. Check 'autark-os logs'."
  fi
  verify_service_health
  complete_install_stage "service-health"
  CURRENT_INSTALL_STAGE="completed"
  [[ "${INSTALL_SESSION_ACTIVE}" -eq 0 ]] || write_installer_state "completed" "${LAST_COMPLETED_STAGE}"
  print_next_steps
  finish_installer_logging
  if [[ "$fresh_owner" -eq 1 ]]; then show_owner_code; fi
  open_browser_when_available
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then main "$@"; fi
