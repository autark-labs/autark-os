#!/usr/bin/env bash
set -Eeuo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
script="${repo_root}/scripts/bootstrap-autark-os.sh"

grep -q 'verify_service_health' "${script}"
grep -q '/api/health' "${script}"
grep -q 'begin_install_stage "service-health"' "${script}"
grep -q 'complete_install_stage "service-health"' "${script}"
grep -Fq 'write_installer_state "completed" "${LAST_COMPLETED_STAGE}"' "${script}"
grep -q 'report_install_failure' "${script}"
grep -q 'open_browser_when_available' "${script}"
grep -q 'xdg-open' "${script}"
grep -q 'autark-os support-bundle' "${script}"
grep -q 'print_service_startup_diagnostics' "${script}"
grep -q 'journalctl -u' "${script}"
grep -q 'INSTALLER_LOGGER_PID' "${script}"

# Exercise the real handoff with a dummy code on an isolated pseudo-terminal.
# Never depend on a real machine's setup code or require sudo to run this test.
if command -v script >/dev/null && unshare -Ur true 2>/dev/null; then
  work=$(mktemp -d)
  trap 'rm -rf -- "$work"' EXIT
  sed -n '/^show_owner_code() {/,/^}/p; /^finish_installer_logging() {/,/^}/p; /^runtime_dir() {/,/^}/p' "$script" >"$work/check"
  cat >>"$work/check" <<'CHECK'
set -eu
RUNTIME_DIR_OVERRIDE=$PWD
NO_START=0 DRY_RUN=0 JSON_OUTPUT=0
mkdir config
echo test-proof >config/admin-setup-code
exec 7>&1 8>&2
exec > >(tee -a installer.log >&7) 2>&1
INSTALLER_LOGGER_PID=$!
echo logged
show_owner_code
finish_installer_logging
show_owner_code >redirected
DRY_RUN=1 show_owner_code
NO_START=1 show_owner_code
JSON_OUTPUT=1 show_owner_code
show_owner_code
mv config/admin-setup-code config/other
ln -s other config/admin-setup-code
show_owner_code
CHECK
  (cd "$work" && unshare -Ur script -qefc 'bash check' /dev/null >terminal)
  [[ $(grep -c test-proof "$work/terminal") == 1 ]]
  [[ $(cat "$work/installer.log") == logged && ! -s "$work/redirected" ]]
fi
