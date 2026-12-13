"""Exercise release safeguards without network access or a VPS."""
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
from pathlib import Path


class ReleaseImage(unittest.TestCase):
    def test_native_release_builds_one_compatible_image_for_both_versions(self):
        script = Path("scripts/native.sh").read_text()
        self.assertIn("-Dquarkus.native.march=compatibility", script)
        self.assertIn("org.opencontainers.image.revision=", script)
        self.assertIn("for version in 18 19", script)
        self.assertIn('POSTGRES_VERSION=$version ./scripts/rollback.sh native "$image"', script)
        self.assertIn('docker tag "$2" "$name:$mode"', Path("scripts/rollback.sh").read_text())


APP = "measurement-reference-service"
VPS = Path("deploy/vps").resolve()
IMAGE = "ghcr.io/astudilloalex/" + APP + "@sha256:" + "a" * 64
SECRETS = dict(DB_PASSWORD="test#$=runtime", FLYWAY_DB_PASSWORD="test-$migration;")


class ProductionConfig(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.file = Path(folder.name) / (APP + ".env")

    def render(self, **overrides):
        self.assertTrue((VPS / "config.py").exists(), "Missing production settings renderer")
        values = {**SECRETS, "UNRELATED_KEY": "omit-me", **overrides}
        result = subprocess.run([sys.executable, "-B", VPS / "config.py", self.file],
                                env=values, text=True, capture_output=True)
        for value in SECRETS.values():
            self.assertNotIn(value, result.stdout + result.stderr)
        return result

    def test_six_values_and_private_mode(self):
        result = self.render()
        self.assertEqual(0, result.returncode, result.stderr)
        expected = Path("deploy", self.file.name + ".example").read_text()
        for key, value in SECRETS.items():
            expected = expected.replace("\n" + key + "=\n", "\n" + key + "=" + value + "\n")
        self.assertEqual(expected, self.file.read_text())
        self.assertEqual(0o600, self.file.stat().st_mode & 0o777)
        self.assertNotEqual(0, self.render().returncode)

    def test_pair_custom_private_urls(self):
        url = "postgresql://db-prod:5432/measurement_reference_service"
        result = self.render(DB_REACTIVE_URL=url, DB_JDBC_URL="jdbc:" + url)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("DB_JDBC_URL=jdbc:" + url + "\n", self.file.read_text())

    def test_reject_unsafe_configuration_before_writing(self):
        for overrides in (dict(DB_USERNAME="postgres"), dict(FLYWAY_DB_USERNAME="other"),
                          dict(DB_PASSWORD=""), dict(FLYWAY_DB_PASSWORD="   "),
                          dict(DB_PASSWORD=SECRETS["FLYWAY_DB_PASSWORD"]),
                          dict(DB_PASSWORD="innocent\nINJECTED=true"),
                          dict(DB_JDBC_URL="jdbc:postgresql://other:5432/measurement_reference_service")):
            with self.subTest(keys=list(overrides)):
                self.assertNotEqual(0, self.render(**overrides).returncode)
                self.assertFalse(self.file.exists())
        for url in ("postgresql://other:5432/other_database", "postgresql://host.example:5432/measurement_reference_service",
                    "postgresql://user@host:5432/measurement_reference_service"):
            self.assertNotEqual(0, self.render(DB_REACTIVE_URL=url, DB_JDBC_URL="jdbc:" + url).returncode)
            self.assertFalse(self.file.exists())


if __name__ == "__main__":
    unittest.main()
