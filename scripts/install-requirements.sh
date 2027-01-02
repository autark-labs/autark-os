# Shared by the pre-install doctor, plan, bootstrap, service setup and Debian preinst.
# Only use tools available before dependency installation, including on minimal Debian.
path_probe() {
  local probe="$1"
  while [[ ! -e "$probe" && "$probe" != / ]]; do
    probe="$(dirname "$probe")"
  done
  printf '%s\n' "$probe"
}

disk_available_kb() {
  df -Pk -- "$(path_probe "$1")" 2>/dev/null | awk 'NR == 2 {print $4}'
}

memory_total_kb() {
  awk '$1 == "MemTotal:" {print $2; exit}' /proc/meminfo 2>/dev/null
}

has_install_space() {
  [[ "$1" =~ ^[0-9]+$ ]] && (( $1 >= AUTARK_OS_MIN_DISK_KB ))
}

# Linux exposes listening TCP sockets even on hosts without ss. During a retry
# only the installed service's own socket may occupy the port.
port_status() {
  local port="$1" pid="${2:-}" sockets owned="" inode
  local tables=(/proc/net/tcp)
  [[ ! -e /proc/net/tcp6 ]] || tables+=(/proc/net/tcp6)
  if ! sockets="$(awk -v port="$(printf ':%04X' "$port")" '
    $4 == "0A" && $2 ~ (port "$") {print $10}
  ' "${tables[@]}" 2>/dev/null)"; then
    printf 'unknown'
    return
  fi
  if [[ -z "$sockets" ]]; then
    printf 'available'
    return
  fi
  if [[ "$pid" =~ ^[1-9][0-9]*$ ]]; then
    owned="$(readlink /proc/"$pid"/fd/* 2>/dev/null || true)"
  fi
  for inode in $sockets; do
    if ! grep -Fxq "socket:[$inode]" <<<"$owned"; then
      printf 'busy'
      return
    fi
  done
  printf 'owned'
}

# Capture one set of measurements for both the decision and its explanation.
inspect_install_requirements() {
  local runtime="$1" port="$2" pid="${3:-}"
  local memory_kb memory="an unknown amount" disk="unknown free space" status action
  memory_kb="$(memory_total_kb)" || memory_kb=""
  INSTALL_DISK_KB="$(disk_available_kb "$runtime")" || INSTALL_DISK_KB=""
  status=blocked
  action="Add RAM or assign at least 3 GiB to the VM so Linux can use the required memory."
  if [[ "$memory_kb" =~ ^[0-9]+$ ]]; then
    memory="$((memory_kb / 1024)) MiB"
    if (( memory_kb >= AUTARK_OS_MIN_MEMORY_MB * 1024 )); then status=ok; action=""; fi
  else
    action="Check that Linux can report total memory in /proc/meminfo."
  fi
  MEMORY_CHECK=(memory "Memory" "$status" "Linux reports $memory of RAM. Autark-OS needs at least $AUTARK_OS_MIN_MEMORY_MB MiB." "$action")

  status=blocked
  action="Free space or select a larger, permanently mounted drive with --runtime-dir."
  if [[ "$INSTALL_DISK_KB" =~ ^[0-9]+$ ]]; then
    disk="$((INSTALL_DISK_KB / 1024)) MiB free"
    if has_install_space "$INSTALL_DISK_KB"; then status=ok; action=""; fi
  else
    INSTALL_DISK_KB=0
    action="Check the selected drive is mounted and its free space can be read."
  fi
  DISK_CHECK=(runtime-storage "Autark-OS storage" "$status" "$runtime has $disk. Installation needs at least $((AUTARK_OS_MIN_DISK_KB / 1024 / 1024)) GiB free." "$action")

  inspect_dashboard_port "$port" "$pid"
}

inspect_dashboard_port() {
  local port="$1" pid="${2:-}"
  case "$(port_status "$port" "$pid")" in
    available) PORT_CHECK=(port "Dashboard port" ok "TCP port $port is available." "") ;;
    owned) PORT_CHECK=(port "Dashboard port" ok "Autark-OS is already listening on TCP port $port." "") ;;
    busy) PORT_CHECK=(port "Dashboard port" blocked "TCP port $port is already in use." "Leave the existing service running and choose an unused port with --port.") ;;
    *) PORT_CHECK=(port "Dashboard port" blocked "Could not check TCP port $port." "Check access to the Linux TCP socket tables and retry.") ;;
  esac
}

install_requirements_blocked() {
  [[ "${MEMORY_CHECK[2]}" == blocked || "${DISK_CHECK[2]}" == blocked || "${PORT_CHECK[2]}" == blocked ]]
}

report_install_requirements() {
  "$1" "${MEMORY_CHECK[@]}"
  "$1" "${DISK_CHECK[@]}"
  "$1" "${PORT_CHECK[@]}"
}

print_install_check() {
  printf '%s [%s] %s%s\n' "$2" "$3" "$4" "${5:+ $5}"
}

require_install_resources() {
  if install_requirements_blocked; then
    report_install_requirements print_install_check >&2
    return 1
  fi
}
