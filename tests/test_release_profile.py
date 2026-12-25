"""Only synthetic settings. Neither real signing material nor network access is required."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("release_check", ROOT / "scripts/release-check.py")
checks = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(checks)
CONFIG = {"versionName": "test.1", "publisher": {
    "name": "Test Publisher", "supportEmail": "support@publisher.test",
    "privacyPolicyUrl": "https://publisher.test/privacy",
    "reportingUrl": "https://api.publisher.test/report", "catalogUrl": ""}}
EVIDENCE = {"release": CONFIG["versionName"], "approved": True, "devices": [{"model": "fixture"}]}


class ReleaseProfile(unittest.TestCase):
    def test_acceptance_cannot_be_inherited(self):
        self.assertTrue(checks.accepted(CONFIG, EVIDENCE))
        for changed in ({"approved": 1}, {"approved": "yes"}, {"release": "test.0"},
                        {"devices": []}, {"devices": [{}]}, {"devices": [{"model": " "}]},
                        {"devices": None}, {"devices": "test"}):
            self.assertFalse(checks.accepted(CONFIG, EVIDENCE | changed))
        self.assertFalse(checks.accepted(CONFIG, None))

    def test_publisher_endpoint_parse(self):
        for url in ("https://publisher.test", "https://publisher.test:8443/api/report?channel=play"):
            self.assertTrue(checks.endpoint_url(url))
        for url in ("", None, "https://", "https://localhost:443", "http://publisher.test",
                    "https://localhost./", "https://127.0.0.1/a", "https://[::1]/",
                    "https://example.com/privacy", "https://www.example.com/", "https://host:0/name",
                    "https://name:token@publisher.test", "https://publisher.test:99999/",
                    "https://publisher.test/path with space", "https://publisher.test/#fragment",
                    "https://[", "https://<publisher>/report", "https://host.test\\path"):
            self.assertFalse(checks.endpoint_url(url), url)

    def test_signing_configuration_and_optional_catalog(self):
        with tempfile.TemporaryDirectory() as directory:
            folder = Path(directory)
            key = folder / "dummy"
            key.write_text("fixture only")
            env = dict(POCKET_KEYSTORE=str(key), POCKET_KEY_ALIAS="publisher",
                       POCKET_STORE_PASSWORD="test-password", POCKET_KEY_PASSWORD="test-password")
            with patch.object(checks, "ROOT", folder / "repository"):
                self.assertEqual(checks.production(CONFIG, EVIDENCE, env), [])
                for override in ({"POCKET_KEY_ALIAS": ""}, {"POCKET_KEY_ALIAS": "AndroidDebugKey"},
                                 {"POCKET_KEYSTORE": ""}, {"POCKET_KEY_PASSWORD": ""},
                                 {"POCKET_STORE_PASSWORD": ""}):
                    result = checks.production(CONFIG, EVIDENCE, env | override)
                    self.assertTrue(result)
                    self.assertNotIn("test-password", str(result))
                bad = CONFIG | {"publisher": CONFIG["publisher"] | {"catalogUrl": "http://publisher.test"}}
                self.assertTrue(checks.production(bad, EVIDENCE, env))
            with patch.object(checks, "ROOT", folder.resolve()):
                self.assertTrue(checks.production(CONFIG, EVIDENCE, env))


if __name__ == "__main__":
    unittest.main()
