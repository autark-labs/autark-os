#!/usr/bin/env bash
set -Eeuo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
source_file="${repo_root}/frontend/src/pages/OnboardingPage/OnboardingWizard.tsx"

grep -q "backupPosture: 'later'" "${source_file}"
grep -q "save copies manually or set a schedule" "${source_file}"
grep -q "Manual on this server" "${source_file}"
grep -q "Open Backups to save and restore" "${source_file}"
