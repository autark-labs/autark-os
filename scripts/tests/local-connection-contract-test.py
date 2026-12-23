"""Validate the standalone, credential-free Companion wire format without a running server."""
import json
import unittest
from pathlib import Path

from jsonschema import Draft202012Validator

CONTRACTS = Path(__file__).resolve().parents[2] / "docs" / "contracts"
SCHEMA = json.loads((CONTRACTS / "local-connection-v1.schema.json").read_text())
EXAMPLE = json.loads((CONTRACTS / "local-connection-v1.json").read_text())


class LocalConnectionContractTest(unittest.TestCase):
    def test_all_binding_and_lifetime_fields_are_required(self):
        Draft202012Validator.check_schema(SCHEMA)
        validator = Draft202012Validator(SCHEMA)
        validator.validate(EXAMPLE)
        for key in EXAMPLE:
            with self.subTest(missing=key):
                self.assertFalse(validator.is_valid({k: v for k, v in EXAMPLE.items() if k != key}))

    def test_rejects_privilege_changes_and_private_data(self):
        validator = Draft202012Validator(SCHEMA)
        for change in [
            {"version": 2}, {"revision": 0}, {"serverKeyId": "host.local"},
            {"token": "example"}, {"serverUrl": "https://example.invalid"},
            {"scopes": ["admin"]}, {"scopes": []}, {"scopes": EXAMPLE["scopes"] * 2},
            {"state": "expired"}, {"state": "revoked"}, {"state": "unknown"},
        ]:
            with self.subTest(change=change):
                self.assertFalse(validator.is_valid(EXAMPLE | change))

    def test_terminal_responses_have_no_scopes(self):
        validator = Draft202012Validator(SCHEMA)
        for state in ["expired", "revoked"]:
            validator.validate(EXAMPLE | {"state": state, "scopes": [], "checkedAt": EXAMPLE["expiresAt"]})


if __name__ == "__main__":
    unittest.main()
