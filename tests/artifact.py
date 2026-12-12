"""Inspect built outputs after Quarkus packaging, without a container engine."""
import re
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

    def test_packed_application(self):
        root = Path("build/quarkus-app")
        self.assertTrue((root / "quarkus-run.jar").is_file())
        app, = (root / "app").glob("*.jar")
        with zipfile.ZipFile(app) as jar:
            verify_runtime(jar.namelist(), jar.read("application.properties").decode())
            self.assertIn("META-INF/openapi.yaml", jar.namelist())
            self.assertTrue(any(p.endswith("/Resources.class") for p in jar.namelist()))
        libs = list((root / "lib/main").glob("*.jar"))
        self.assertFalse(any(re.search("flyway|rabbitmq|postgresql.postgresql-", p.name) for p in libs))
        adapter, = [p for p in libs if "api-response-quarkus-" in p.name]
        with zipfile.ZipFile(adapter) as jar:
            self.assertTrue(any(p.endswith("/ApiResponseReflectionConfiguration.class") for p in jar.namelist()))

    def test_migration_distribution(self):
        root = Path("build/migration")
        self.assertTrue((root / "Migrate.class").is_file())
        self.assertTrue(any((root / "lib").glob("flyway-database-postgresql-*.jar")))
        self.assertTrue(any((root / "lib").glob("postgresql-*.jar")))
        for source in Path("src/main/resources/db/migration").glob("*.sql"):
            self.assertEqual(source.read_bytes(), (root / "sql" / source.name).read_bytes())


if __name__ == "__main__":
    unittest.main()
