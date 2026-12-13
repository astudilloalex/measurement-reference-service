"""Inspect built outputs after Quarkus packaging, without a container engine."""
import os
import re
import shutil
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path


def verify_runtime(paths, properties):
    forbidden = r"MemoryStore|CorrelationProbe|RequestEvents|TestProbe|Fixture|Migrate\.class|\.env|\.(key|pem|p12)$|Test\.class"
    if any(re.search(forbidden, path) for path in paths):
        raise ValueError("Unexpected class or private asset in application")
    if re.search(r"(?mi)^(?:.*password|.*secret|.*token)=(?!\$\{[A-Z_]+(?::(?:\$\{[A-Z_]+:\})?)?\}$)", properties):
        raise ValueError("Embedded credential")


class ArtifactTest(unittest.TestCase):
    def test_reject_unsafe_members(self):
        for path in ["MemoryStore.class", "CorrelationProbe.class", "RequestEvents.class", "api/TestProbe.class", "Migrate.class", ".env", "server.key"]:
            with self.subTest(path=path), self.assertRaises(ValueError):
                verify_runtime([path], "")
        with self.assertRaises(ValueError):
            verify_runtime([], "quarkus.datasource.password=sample")

    def test_password_sources_are_environment_only(self):
        verify_runtime([], "quarkus.datasource.password=${DB_PASSWORD:${DATABASE_PASSWORD:}}")
        for unsafe in ("${DB_PASSWORD:sample}", "${DB_PASSWORD:${DATABASE_PASSWORD:sample}}"):
            with self.assertRaises(ValueError):
                verify_runtime([], "quarkus.datasource.password=" + unsafe)

    def reject_startup(self, root, expected, **overrides):
        env = dict(PATH=os.environ["PATH"], DB_PASSWORD="runtime-secret", FLYWAY_DB_PASSWORD="migration-secret",
                   DB_JDBC_URL="jdbc:postgresql://127.0.0.1:1/invalid", QUARKUS_HTTP_PORT="0",
                   DB_REACTIVE_URL="postgresql://127.0.0.1:1/invalid", QUARKUS_MANAGEMENT_PORT="0")
        result = subprocess.run(["java", "-jar", str(root / "quarkus-run.jar")], env={**env, **overrides},
                                capture_output=True, text=True, timeout=12)
        log = result.stdout + result.stderr
        self.assertNotIn("runtime-secret", log)
        self.assertNotIn("migration-secret", log)
        self.assertNotEqual(0, result.returncode)
        self.assertNotIn("Listening on:", log)
        self.assertIn(expected, log)

    def test_startup_requires_distinct_logins_and_secrets(self):
        for change in (dict(FLYWAY_DB_PASSWORD=""), dict(DB_PASSWORD=""), dict(FLYWAY_DB_PASSWORD="runtime-secret"),
                       dict(DB_USERNAME="measurement_reference_migration")):
            with self.subTest(change=change):
                self.reject_startup(Path("build/quarkus-app"), "Distinct database logins and passwords required", **change)

    def test_flyway_failure_blocks_http_startup(self):
        self.reject_startup(Path("build/quarkus-app"), "Connection to 127.0.0.1:1 refused")

    def test_baseline_tampering_blocks_startup(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "app"
            shutil.copytree("build/quarkus-app", root)
            app, = (root / "app").glob("*.jar")
            with zipfile.ZipFile(app) as original, zipfile.ZipFile(app.with_suffix(".tmp"), "w") as altered:
                for entry in original.infolist():
                    content = original.read(entry)
                    if entry.filename.startswith("db/migration/B1__"):
                        content += b"\n-- tampered"
                    altered.writestr(entry, content)
            app.with_suffix(".tmp").replace(app)
            self.reject_startup(root, "Baseline checksum mismatch")

    def test_packed_application(self):
        root = Path("build/quarkus-app")
        self.assertTrue((root / "quarkus-run.jar").is_file())
        app, = (root / "app").glob("*.jar")
        with zipfile.ZipFile(app) as jar:
            verify_runtime(jar.namelist(), jar.read("application.properties").decode())
            self.assertIn("META-INF/openapi.yaml", jar.namelist())
            self.assertTrue(any(p.endswith("/Resources.class") for p in jar.namelist()))
        libs = list((root / "lib/main").glob("*.jar"))
        self.assertFalse(any("rabbitmq" in p.name for p in libs))
        for library in ("quarkus-flyway", "flyway-core", "flyway-database-postgresql", "postgresql.postgresql"):
            self.assertEqual(1, sum(bool(re.search(re.escape(library) + r"-[0-9]", p.name)) for p in libs), library)
        adapter, = [p for p in libs if "api-response-quarkus-" in p.name]
        with zipfile.ZipFile(adapter) as jar:
            self.assertTrue(any(p.endswith("/ApiResponseReflectionConfiguration.class") for p in jar.namelist()))

    def test_migrations_are_embedded_in_quarkus(self):
        app, = Path("build/quarkus-app/app").glob("*.jar")
        with zipfile.ZipFile(app) as jar:
            for source in Path("src/main/resources/db/migration").glob("*.sql"):
                self.assertEqual(source.read_bytes(), jar.read("db/migration/" + source.name))
        self.assertNotIn("migrationDist", Path("build.gradle.kts").read_text())
        for context in (".dockerignore", ".containerignore"):
            self.assertNotIn("!build/migration", Path(context).read_text())


if __name__ == "__main__":
    unittest.main()
