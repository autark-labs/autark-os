#!/usr/bin/env bash
set -Eeuo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
workflow="${repo_root}/.github/workflows/release.yml"
contract_suite="${repo_root}/scripts/tests/release-contract-suite.sh"
[[ -r "${workflow}" ]]
[[ -r "${contract_suite}" ]]

grep -q '^  workflow_dispatch:' "${workflow}"
if grep -Eq '^  push:|browser-regression|playwright|test:e2e|pro-simulator' "${workflow}"; then
  printf 'Release builds must be manual and independent of browser and simulator tests.\n' >&2
  exit 1
fi
grep -q 'check-pro-public-boundary.sh' "${workflow}"
grep -q 'public-boundary-test.py' "${workflow}"
grep -q 'release-contract-suite.sh shared' "${workflow}"
grep -q 'release-contract-suite.sh native' "${workflow}"
grep -q 'release-runtime-smoke-test.sh' "${contract_suite}"
grep -q 'ubuntu-24.04-arm' "${workflow}"
grep -q 'architecture: amd64' "${workflow}"
grep -q 'architecture: arm64' "${workflow}"
grep -q 'actions/upload-artifact@b7c566a772e6b6bfb58ed0dc250532a479d7789f # v6' "${workflow}"
grep -q 'actions/download-artifact@3e5f45b2cfb9172054b4087a40e8e0b5a5461e7c # v8' "${workflow}"
grep -q 'compose-release-manifest.py compose' "${workflow}"
grep -q 'compose-release-manifest.py validate' "${workflow}"
grep -q 'release-contract-suite.sh' "${workflow}"
grep -q 'release-runner-portability-test.sh' "${contract_suite}"
grep -q 'release-workflow-contract-test.sh' "${contract_suite}"
grep -q 'autark-os-cli-admin-session-test.sh' "${contract_suite}"
grep -q 'autark-os-admin-recovery-test.sh' "${contract_suite}"
grep -q 'autark-os-installer-support-bundle-test.sh' "${contract_suite}"
grep -q 'service-hardening-contract-test.sh' "${contract_suite}"
grep -q 'service-hardening-drift-test.sh' "${contract_suite}"
grep -q 'contents: write' "${workflow}"
grep -q "needs.prepare.outputs.mode == 'draft'" "${workflow}"
grep -q 'environment:.*installer-stable.*installer-beta' "${workflow}"
grep -q 'environment:.*core-release-production.*core-release-staging' "${workflow}"
grep -q 'AUTARK_OS_RELEASE_SIGNATURE_MODE: signed' "${workflow}"
grep -q 'AUTARK_OS_RELEASE_SIGNING_PRIVATE_KEY_B64' "${workflow}"
grep -q 'AUTARK_OS_RELEASE_SIGNING_PUBLIC_KEY_B64' "${workflow}"
grep -q 'AUTARK_OS_RELEASE_TRUST_ROOT_SHA256' "${workflow}"
grep -q 'AUTARK_OS_RELEASE_ORIGIN' "${workflow}"
grep -q 'base64 --decode' "${workflow}"
grep -q 'AUTARK_OS_PRIVATE_SOURCEMAPS: "1"' "${workflow}"
grep -q 'autark-os-private-source-maps-' "${workflow}"
grep -q 'frontend/dist/\*\*/\*.map' "${workflow}"
grep -q 'Release backend jar must not ship frontend source maps' "${workflow}"
grep -q 'gh release view' "${workflow}"
grep -q 'gh release create' "${workflow}"
grep -q -- '--draft' "${workflow}"
grep -q 'Published versions are immutable' "${workflow}"
grep -q 'AUTARK_OS_BUILD_VERSION: \${{ needs.prepare.outputs.version }}' "${workflow}"
grep -q 'AUTARK_OS_BUILD_SHA: \${{ github.sha }}' "${workflow}"
grep -q 'AUTARK_OS_BUILD_DATE: \${{ needs.prepare.outputs.published_at }}' "${workflow}"
grep -q 'expected_build_sha = sys.argv\[3\]' "${workflow}"
grep -q 'expected_build_date = sys.argv\[4\]' "${workflow}"
grep -q 'docs/GETTING_STARTED.md' "${workflow}"
grep -q '/usr/share/doc/autark-os/GETTING_STARTED.md' "${workflow}"
grep -Fq 'dpkg-deb -c "${artifact_dir}/autark-os_${VERSION}_${ARCHITECTURE}.deb" >"${deb_contents}"' "${workflow}"
grep -Fq "grep -Fq './usr/share/doc/autark-os/GETTING_STARTED.md' \"\${deb_contents}\"" "${workflow}"

if grep -q -- '--clobber' "${workflow}"; then
  printf 'Release workflow must never overwrite existing release assets.\n' >&2
  exit 1
fi

if grep -REq 'uses: [^ ]+@(main|master|v[0-9]+)([[:space:]#]|$)' "${repo_root}/.github/workflows"; then
  printf 'GitHub Actions must use immutable commit SHAs.\n' >&2
  exit 1
fi

if grep -Eq 'dpkg-deb[[:space:]]+-c.*[|][[:space:]]*grep[[:space:]]+-[^[:space:]]*q' "${workflow}"; then
  printf 'Release workflow must not stop dpkg-deb early with grep -q under pipefail.\n' >&2
  exit 1
fi

python3 - "${workflow}" <<'PY'
import json
import pathlib
import subprocess
import sys
import tempfile
import textwrap

workflow_text = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
assert workflow_text.count("contents: write") == 1
assert "mode:\n        description: Rehearse only or create a draft GitHub Release" in workflow_text
assert "- rehearsal\n          - draft" in workflow_text
assert "release-ready/*" in workflow_text
assert "SHA256SUMS" in workflow_text
assert '"${GITHUB_SHA}" \\\n            "${{ needs.prepare.outputs.published_at }}"' in workflow_text

verification_marker = '"${{ needs.prepare.outputs.published_at }}" <<\'PY\'\n'
verification_start = workflow_text.index(verification_marker) + len(verification_marker)
verification_end = workflow_text.index("\n          PY", verification_start)
verification_script = textwrap.dedent(workflow_text[verification_start:verification_end])

with tempfile.TemporaryDirectory() as temporary_directory:
    manifest_path = pathlib.Path(temporary_directory) / "autark-os-artifacts.json"
    manifest_path.write_text(json.dumps({
        "schemaVersion": 2,
        "artifactArchitecture": "amd64",
        "runtimeArchitecture": "amd64",
        "buildSha": "contract-build-sha",
        "buildDate": "2026-07-19T18:00:00Z",
    }), encoding="utf-8")
    command = [
        sys.executable,
        "-",
        str(manifest_path),
        "amd64",
        "contract-build-sha",
        "2026-07-19T18:00:00Z",
    ]
    verified = subprocess.run(command, input=verification_script, text=True, capture_output=True)
    assert verified.returncode == 0, verified.stderr

    wrong_sha = command.copy()
    wrong_sha[4] = "different-build-sha"
    rejected = subprocess.run(wrong_sha, input=verification_script, text=True, capture_output=True)
    assert rejected.returncode != 0
PY
