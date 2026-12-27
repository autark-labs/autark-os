#!/usr/bin/env python3
"""Compare checkout, public review, starter consumers, docs and optional packaged bytes (PyYAML)."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import sys
from zipfile import ZipFile

import yaml

ROOT = Path(__file__).resolve().parents[2]


def audit(root, jar=None):
    resources = root / "backend/src/main/resources"
    scope = json.loads((resources / "beta-scope.json").read_bytes())
    review = json.loads((resources / "catalog/reviewed-definitions.json").read_bytes())
    hashes = review["definitions"]
    files = {p.parent.name: p for p in (resources / "catalog/apps").glob("*/manifest.yaml")}
    ids = [app["id"] for app in scope["apps"]]
    approved = {key for key, file in files.items() if key in ids
                and hashlib.sha256(file.read_bytes()).hexdigest() == hashes.get(key)}
    starters = {app["id"] for app in scope["apps"] if app["starter"] is True}
    excluded = files.keys() - approved
    errors = []

    def check(ok, message):
        if not ok:
            errors.append(message)

    check(len(files) == 49 and len(excluded) == 14 and len(approved) == 35, "inventory counts")
    check(len(ids) == len(set(ids)), "duplicate scope IDs")
    check(set(ids) == approved, f"scope without matching review {sorted(set(ids) - approved)}")
    check(hashes.keys() == approved, f"unmatched review {sorted(hashes.keys() - approved)}")
    check(starters == {"homepage", "freshrss", "syncthing"} <= approved, f"starters {sorted(starters)}")
    check(scope["guidedApps"] == [] and scope["proInstallationAvailable"] is False
          and scope["automaticRepairDefault"] is False, "public defaults")
    check(review["evidence"]["lastQualification"] is None, "qualification record changed")

    for guide, expected_ids in (("catalog-recovery", approved), ("catalog-trials", approved),
                                ("catalog-exclusions", excluded)):
        guide_text = (root / f"docs/{guide}.md").read_text()
        linked = re.findall(r"catalog/apps/([^/]+)/manifest.yaml", guide_text)
        check(Counter(linked) == Counter(expected_ids), f"{guide} missing, duplicate or unexpected manifest links")

    names = {}
    lan = set()
    for key, path in sorted(files.items()):
        app = yaml.load(path.read_bytes(), Loader=yaml.BaseLoader)
        check(app["id"] == key, f"{key} directory mismatch")
        if key in approved:
            names[key] = app["metadata"]["name"]
            if app["access"]["defaultMode"] != "private":
                lan.add(names[key])
            check(app["runtime"]["backupStrategy"] == "cold_file", f"{key} backup strategy")
        print(key, "eligible" if key in approved else "excluded", "starter" if key in starters else "-",
              path.relative_to(root), sep="\t")

    doc = (root / "docs/beta-scope.md").read_text()
    table = doc.split("| Group | Apps |")[-1].split("\n\n")[0]
    documented = [name for line in table.splitlines()[2:] for name in line.split("|")[2].strip().split(", ")]
    check(Counter(documented) == Counter(names.values()), f"docs roster {set(documented) ^ set(names.values())}")
    for token in ("35 candidates among 49", "other 14", "FreshRSS, Homepage and Syncthing",
                  "Twenty-seven catalog dashboards", "Eight apps explicitly"):
        check(token in doc, "docs missing " + token)
    choices = re.search(r"Eight apps explicitly default to home network plus private access: ([^.]+)", doc)
    check(choices and len(lan) == 8 and lan == set(choices[1].replace(" and ", ", ").split(", ")),
          "LAN defaults disagree with docs")
    pages = root / "frontend/src/pages"
    for source in (pages / "OnboardingPage/OnboardingWizard.tsx",
                   pages / "MarketplacePage/extensions/MarketplacePage.logic.ts"):
        text = source.read_text()
        check("from '@beta-scope'" in text and "betaScope.apps.filter((app) => app.starter)" in text,
              f"review starter selector in {source.name}")
    check("'@beta-scope': path.resolve(dirname, '../backend/src/main/resources/beta-scope.json')"
          in (root / "frontend/vite.config.js").read_text(), "browser scope alias")
    bundle = (root / "scripts/build-release-bundle.sh").read_text()
    check("jar.namelist().count(scope) != 1 or jar.read(scope) != Path(sys.argv[2]).read_bytes()" in bundle
          and "verify-release-contents.py" in bundle, "review packaging guards")
    if jar:
        with ZipFile(jar) as archive:
            prefix = "BOOT-INF/classes/"
            actual = Counter(n for n in archive.namelist() if (n.startswith(prefix + "catalog/")
                             and not n.endswith("/")) or n == prefix + "beta-scope.json")
            expected = {prefix + str(p.relative_to(resources)): p for p in
                        [resources / "beta-scope.json", *(resources / "catalog").rglob("*")] if p.is_file()}
            for name in sorted(actual.keys() | expected.keys()):
                check(actual[name] == 1 and name in expected and archive.read(name) == expected[name].read_bytes(),
                      f"packaging drift {name}")
    print(f"{len(files)} manifests / {len(approved)} eligible / {len(excluded)} excluded / "
          f"{len(starters)} starters / JAR {'compared' if jar else 'not supplied'}")
    for error in errors:
        print("DRIFT", error, file=sys.stderr)
    return bool(errors)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path)
    sys.exit(audit(ROOT, parser.parse_args().jar))
