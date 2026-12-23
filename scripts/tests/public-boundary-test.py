"""Exercise the real scanner against an isolated index and synthetic release."""
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

SCANNER = Path(__file__).resolve().parents[1] / "verify-release-contents.py"
SCOPE = dict(apps=[], proInstallationAvailable=False, guidedApps=[], automaticRepairDefault=False)


class BoundaryTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        # Never use the caller's index, including when invoked by a Git hook.
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        self.git("init", "-q")

    def git(self, *args):
        subprocess.run(["git", *args], cwd=self.root, env=self.env, check=True)

    def scan(self, target="--source", error=None):
        result = subprocess.run([sys.executable, SCANNER, target], cwd=self.root, env=self.env,
                                capture_output=True, text=True)
        if error:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(error, result.stderr)
        else:
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_index_is_checked_even_after_worktree_cleanup(self):
        file = self.root / "Example.java"
        file.write_text("Nextcloud" + "Profile")
        self.git("add", file.name)
        file.write_text("Example")
        self.scan(error="Private feature material in index")
        self.git("add", file.name)
        self.scan()

    def test_public_catalog_and_untracked_feature_files(self):
        folder = self.root / "catalog/apps/nextcloud"
        folder.mkdir(parents=True)
        (folder / "manifest.yaml").write_text("name: Nextcloud")
        self.scan()
        for path, content in [
            ("catalog/apps/nextcloud/guided.yaml", ""),
            ("frontend/src/wireframes/household/main.tsx", ""),
            ("test/renamed.spec.ts", "member." + "authorize"),
            ("design/option-c/frontend/index.html", ""),
            ("notes.patch", "wireframe." + "household.v1"),
        ]:
            with self.subTest(path=path):
                file = self.root / path
                file.parent.mkdir(exist_ok=True, parents=True)
                file.write_text(content)
                self.scan(error="Private feature material in working tree")
                file.unlink()

    def test_local_wireframes_stay_out_of_the_index(self):
        (self.root / ".gitignore").write_bytes((SCANNER.parents[1] / ".gitignore").read_bytes())
        for path, body, error in [
            ("frontend/wireframes/example/index.html", "", "Private feature material"),
            ("frontend/src/wireframes/example/main.tsx", "", "Private feature material"),
            ("frontend/development/prototype.tsx", "", "Private feature material"),
            ("frontend/example.html", '<script src="/src/wireframes/example/main.tsx"></script>', "Local wireframe launcher"),
        ]:
            with self.subTest(path=path):
                file = self.root / path
                file.parent.mkdir(exist_ok=True, parents=True)
                file.write_text(body)
                self.scan()
                self.git("add", "--force", path)
                self.scan(error=error + " in index")
                self.git("rm", "--cached", "-q", path)

    def test_release_scope_classes_and_resources(self):
        prefix = "BOOT-INF/classes/"
        for path, content, scope, error in [
            ("catalog/apps/nextcloud/manifest.yaml", "Nextcloud", SCOPE, None),
            ("static/wireframes/example/index.html", "", SCOPE, "Private feature material"),
            ("a.class", "Nextcloud" + "Owner", SCOPE, "Private feature material"),
            ("household/" + "join.html", "", SCOPE, "Private feature material"),
            ("static/assets/x.js", "household" + "View", SCOPE, "Private feature material"),
            ("a.class", "", dict(SCOPE, proInstallationAvailable=True), "Invalid public beta scope"),
        ]:
            with self.subTest(path=path):
                with ZipFile(self.root / "test.jar", "w") as jar:
                    jar.writestr(prefix + "beta-scope.json", json.dumps(scope))
                    jar.writestr(prefix + path, content)
                self.scan("test.jar", error)


if __name__ == "__main__":
    unittest.main()
