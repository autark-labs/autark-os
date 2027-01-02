"""Failure boundaries for stopped-service checkpoints. Everything lives under a temporary root."""
import importlib.util
import os
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("checkpoint", Path(__file__).resolve().parents[1] / "update-snapshot.py")
checkpoint = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checkpoint)


class CheckpointTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.runtime = root / "runtime"
        self.snapshot = self.runtime / "updates/pre-update-test"
        self.snapshot.parent.mkdir(parents=True)
        self.database = self.runtime / "autark-os.db"
        self.jar = root / "install/backend/autark-os-backend.jar"
        self.inventory = root / "inventory"
        for path in (self.jar, root / "install/bin/autark-os", root / "config/autark-os.env", root / "service",
                     self.runtime / "config/identity.json", self.inventory):
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("old")
        (self.runtime / "config/identity.json").write_text('{"instanceId":"test"}')
        self.inventory.write_text('{"ownerInstanceId":"test","managedApps":[]}')
        db = sqlite3.connect(self.database)
        db.executescript("""
            create table flyway_schema_history(version, success);
            insert into flyway_schema_history values (38, 1);
            create table installed_apps(compose_source, revision, app_id, app_name, app_instance_id,
                autark_os_instance_id, compose_project, compose_checksum, ownership_status, installed_at);
            create table autark_os_jobs(status);
            create table records(value);
        """)
        db.close()
        self.paths = (self.snapshot, self.runtime, root / "install", root / "config", root / "service", root / "cli")

    def create(self):
        checkpoint.main("create", *self.paths, self.inventory, "1", "test")

    def changed(self):
        self.create()
        self.jar.write_text("new")
        db = sqlite3.connect(self.database)
        db.execute("insert into records values (42)")
        db.commit()
        db.close()
        self.live = self.database.read_bytes()

    def assert_unchanged(self):
        self.assertEqual(self.live, self.database.read_bytes())
        self.assertEqual("new", self.jar.read_text())

    def test_legacy_folders_and_pre_registration_databases_block_updates(self):
        folder = self.runtime / "projects/project-legacy"
        folder.mkdir(parents=True)
        legacy = folder / "project.json"
        legacy.write_text("preserve")
        with self.assertRaisesRegex(ValueError, "beta.39"):
            self.create()
        self.assertEqual(legacy.read_text(), "preserve")
        legacy.unlink()
        db = sqlite3.connect(self.database)
        db.execute("update flyway_schema_history set version=35")
        db.commit()
        db.close()
        with self.assertRaisesRegex(ValueError, "previous release"):
            self.create()
        self.assertFalse(self.snapshot.exists())

    def test_manual_rollback_rechecks_both_registrations_and_jobs(self):
        db = sqlite3.connect(self.database)
        self.addCleanup(db.close)
        db.execute("insert into installed_apps values ('yaml','r1','a','Homebox','a','owner','project','sum','owned','today')")
        db.commit()
        self.create()
        checkpoint.main("compare", *self.paths)
        for change in ("update installed_apps set revision='r2'", "update installed_apps set autark_os_instance_id='other'",
                       "delete from installed_apps", "insert into installed_apps(app_id) values ('added')",
                       "insert into autark_os_jobs values ('running')", "insert into autark_os_jobs values ('queued')"):
            with self.subTest(change=change):
                db.execute(change)
                db.commit()
                with self.assertRaisesRegex(ValueError, "changed|unfinished"):
                    checkpoint.main("compare", *self.paths)
                db.executescript("delete from autark_os_jobs; delete from installed_apps;"
                                 "insert into installed_apps values ('yaml','r1','a','Homebox','a','owner','project','sum','owned','today');")
        checkpoint.main("compare", *self.paths)

    def test_missing_database_or_unflushed_writes_cannot_publish(self):
        wal = self.database.with_suffix(".db-wal")
        wal.write_bytes(b"pending")
        with self.assertRaisesRegex(ValueError, "pending writes"):
            self.create()
        wal.unlink()
        self.database.unlink()
        with self.assertRaisesRegex(ValueError, "no database"):
            self.create()
        self.assertFalse(self.snapshot.exists())

    def test_successful_but_short_copy_never_publishes(self):
        original = checkpoint.copy

        def short_copy(source, target):
            original(source, target)
            if target.name == "install":
                (target / "backend/autark-os-backend.jar").write_text("o")

        with patch.object(checkpoint, "copy", short_copy), self.assertRaisesRegex(ValueError, "Incomplete checkpoint"):
            self.create()
        self.assertFalse(self.snapshot.exists())
        self.assertEqual("old", self.jar.read_text())

    def test_overlapping_runtime_is_never_copied_into_itself(self):
        alias = self.runtime.parent / "alias"
        alias.symlink_to(self.runtime)
        with self.assertRaisesRegex(ValueError, "separate"):
            checkpoint.main("create", self.snapshot, self.runtime, alias, *self.paths[3:], self.inventory, "1", "test")
        self.assertFalse(self.snapshot.exists())

    def test_damaged_checkpoint_cannot_replace_live_files(self):
        self.changed()
        (self.snapshot / "database/autark-os.db").write_bytes(b"")
        with self.assertRaisesRegex(ValueError, "incomplete"):
            checkpoint.main("restore", *self.paths)
        self.assert_unchanged()

    def test_last_copy_or_exchange_can_fail_safely(self):
        self.changed()
        for step in ("copy", "exchange"):
            original = getattr(checkpoint, step)

            def fail_database(source, target):
                if source.name == "autark-os.db":
                    raise OSError("disk full")
                original(source, target)

            with patch.object(checkpoint, step, fail_database), self.assertRaisesRegex(OSError, "disk full"):
                checkpoint.main("restore", *self.paths)
            self.assert_unchanged()

    def test_retry_after_process_exit_during_replacement(self):
        self.changed()
        child = os.fork()
        if child == 0:
            real = checkpoint.exchange

            def interrupt(source, target):
                real(source, target)
                if target.name == "install":
                    os._exit(42)

            checkpoint.exchange = interrupt
            checkpoint.main("restore", *self.paths)
            os._exit(1)
        self.assertEqual(os.waitstatus_to_exitcode(os.waitpid(child, 0)[1]), 42)
        self.assertEqual(self.live, self.database.read_bytes())
        checkpoint.main("restore", *self.paths)
        self.assertEqual("old", self.jar.read_text())
        self.assertEqual((self.snapshot / "database/autark-os.db").read_bytes(), self.database.read_bytes())


if __name__ == "__main__":
    unittest.main()
