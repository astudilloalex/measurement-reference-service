import re
import subprocess
import tempfile
import unittest
from pathlib import Path

migrations = Path("src/main/resources/db/migration")


def schema(sql):
    assert re.findall(r"CREATE TABLE (\w+)", sql) == [
        "quantity_kinds", "measurement_units", "unit_codes", "unit_conversion_rules"]
    assert sql.count("PRIMARY KEY DEFAULT uuidv7()") == 4
    assert sql.count("ON UPDATE RESTRICT ON DELETE RESTRICT") == 3
    assert sql.count("numeric(60,0)") == 3
    assert "validate_catalog()" in sql and "BEFORE UPDATE OR DELETE" in sql
    assert "check_coefficient" in sql and "GRANT SELECT ON" in sql


class Contracts(unittest.TestCase):
    def test_fresh_install_keeps_the_original_ddl_and_uses_only_the_runtime_login(self):
        original = (migrations / "V1__create_measurement_reference.sql").read_text()
        baseline = migrations / "B1__create_measurement_reference.sql"
        self.assertTrue(baseline.exists(), "Fresh installations still require the old reader role")
        self.assertEqual(original.replace("TO measurement_reader;", "TO measurement_reference_runtime;"),
                         baseline.read_text())

    def test_provisioning_uses_two_service_logins(self):
        provision = Path("deploy/provision.sql").read_text()
        self.assertEqual(["measurement_reference_migration", "measurement_reference_runtime"],
                         re.findall(r"CREATE ROLE (\w+) LOGIN", provision))
        self.assertIn("CREATE DATABASE measurement_reference_service OWNER measurement_reference_migration", provision)
        self.assertIn("GRANT USAGE ON SCHEMA public TO measurement_reference_runtime", provision)
        self.assertNotIn("measurement_reader", provision)
        self.assertNotIn("measurement_owner", provision)

    def test_both_production_postgres_versions_are_exercised(self):
        workflow = Path(".github/workflows/verify.yml").read_text()
        self.assertIn("postgres: ['18', '19']", workflow)
        self.assertIn("POSTGRES_VERSION: ${{ matrix.postgres }}", workflow)
        for script in ("postgres.sh", "rollback.sh"):
            self.assertIn("POSTGRES_VERSION", Path("scripts", script).read_text())

    def test_catalog_environment_names(self):
        runtime = Path("src/main/resources/application.properties").read_text()
        flyway = Path("src/migration/java/Migrate.java").read_text()
        for key in ("DB_USERNAME", "DB_REACTIVE_URL", "DB_PASSWORD"):
            with self.subTest(key=key):
                self.assertIn("${" + key + ":", runtime)
        for key in ("FLYWAY_DB_USERNAME", "DB_JDBC_URL", "FLYWAY_DB_PASSWORD"):
            with self.subTest(key=key):
                self.assertIn('"' + key + '"', flyway)
                self.assertNotIn(key, runtime)

    def test_pgadmin_scripts(self):
        path = Path("deploy/pgadmin")
        login = (path / "01_roles.sql").read_text()
        self.assertEqual(["measurement_reference_migration", "measurement_reference_runtime"],
                         re.findall(r"CREATE ROLE (\w+) LOGIN", login))
        database = (path / "02_database.sql").read_text()
        self.assertEqual(1, database.count(";"))
        self.assertIn("CREATE DATABASE measurement_reference_service", database)
        grants = (path / "03_permissions.sql").read_text()
        self.assertIn("current_database() <> 'measurement_reference_service'", grants)
        self.assertIn("REVOKE ALL ON SCHEMA public FROM PUBLIC", grants)
        self.assertNotIn("measurement_reader", login + database + grants)

    def test_coefficient_migration(self):
        from hashlib import sha256
        pinned = {
            "V1__create_measurement_reference.sql": "123163c7fcfc9def7959271d00f50c59cd3292a91d29f970ad69787160eab965",
            "V2__publish_catalog.sql": "ecc92d7e5d3d4dadf30d58f48399434ecc8b479605ed153039c984b2cbd260bc",
            "V3__protect_exact_coefficients.sql": "42d1b7374793a627718a6ae876baaf900cdc704af824710a383c403babeb4ace",
        }
        for filename, digest in pinned.items():
            self.assertEqual(digest, sha256((migrations / filename).read_bytes()).hexdigest())
        upgrade = migrations / "V3__protect_exact_coefficients.sql"
        self.assertTrue(upgrade.exists(), "Cannot enforce exact future revisions on V2")
        sql = upgrade.read_text()
        self.assertNotIn("numeric(60,0)", sql)
        for column in ("multiplier_numerator", "offset_numerator", "denominator"):
            self.assertIn(f"ALTER COLUMN {column} TYPE numeric", sql)
            self.assertIn(f"{column} = trunc({column}) AND abs({column}) < 1e60", sql)

    def test_exact_coefficient_model(self):
        model = Path("docs/catalog.dbml").read_text()
        for column in ("multiplier_numerator", "offset_numerator", "denominator"):
            self.assertIn(f"  {column} numeric [not null", model)
            self.assertIn(f"{column} = trunc({column}) AND abs({column}) < 1e60", model)

    def test_upgrade_checks(self):
        script = Path("scripts/postgres.sh").read_text()
        self.assertIn("MIGRATION_TARGET=2 ./gradlew migrate", script)
        self.assertIn('cmp "$tmp/v2" "$tmp/base"', script)
        self.assertIn('cmp "$tmp/history" "$tmp/history-after"', script)
        for field in ("multiplier", "offset", "denominator"):
            self.assertIn(f"reject_revision fractional_{field}", script)
            self.assertIn(f"reject_revision oversized_{field}", script)

    def test_schema(self):
        path = migrations / "V1__create_measurement_reference.sql"
        self.assertTrue(path.exists(), "Missing reference schema")
        sql = path.read_text()
        schema(sql)
        for clause in ("ON DELETE RESTRICT", "BEFORE UPDATE OR DELETE", "check_coefficient"):
            with self.assertRaises(AssertionError):
                schema(sql.replace(clause, ""))
        self.assertNotIn("MIGRATION_PASSWORD", Path("src/main/resources/application.properties").read_text())


    def test_dbml(self):
        path = Path("docs/catalog.dbml")
        self.assertTrue(path.exists(), "Missing database model")
        model = path.read_text()
        sql = (migrations / "V1__create_measurement_reference.sql").read_text()
        # Resolve the original column declarations through the V3 type changes.
        changes = (migrations / "V3__protect_exact_coefficients.sql").read_text()
        for name in re.findall(r"ALTER COLUMN (\w+) TYPE numeric,", changes):
            original = f"{name} numeric(60,0)"
            self.assertEqual(1, sql.count(original))
            sql = sql.replace(original, f"{name} numeric")
        tables = re.findall(r'CREATE TABLE (\w+) \((.*?)\n\);', sql, re.S)
        self.assertEqual(len(tables), model.count("Table "))
        for table, body in tables:
            block = model.split("Table " + table + " {")[1].split("\n}")[0]
            for name, kind in re.findall(r'(\w+) (uuid|boolean|text|timestamptz|varchar\(\d+\)|numeric(?:\(60,0\))?)(?= )', body):
                self.assertIn(f"  {name} {kind}", block)
        self.assertEqual(3, model.count("[update: restrict, delete: restrict]"))

    def test_database_verification(self):
        script = Path("scripts/postgres.sh").read_text()
        for command in ("pg_dump", "pg_restore", "cmp", "tests/packaged.py", "pg_stat_statements"):
            self.assertIn(command, script)
        self.assertIn("unset MIGRATION_PASSWORD MIGRATION_URL", script)
        self.assertLess(script.index("unset MIGRATION_PASSWORD"), script.index("java -jar"))
        self.assertIn("trap cleanup EXIT", script)
        self.assertIn("CI_POSTGRES_CONTAINER", script)
        self.assertIn("measurement.disposable", script)
        self.assertIn("owned_db=", script)
        self.assertIn("SELECT * FROM external_fixture.protected", script)
        self.assertIn("flyway_schema_history", script)

    def test_seed(self):
        path = migrations / "V2__publish_catalog.sql"
        self.assertTrue(path.exists(), "Missing catalog")
        sql = path.read_text()
        rows = re.findall(r"^\s*\((\d+), '(\w+)', '(\w+)', (true|false), (.*)\)[,;]", sql, re.M)
        self.assertEqual(21, len(rows))
        self.assertEqual(set("EA KGM GRM LBR LTR MLT MTR KMT SMI SEC MIN HUR KEL CEL FAH MTS KMH WTT KWT JOU KWH".split()),
                         {row[2] for row in rows})
        self.assertEqual(set("EA KGM LTR MTR SEC KEL MTS WTT JOU".split()), {r[2] for r in rows if r[3]=='true'})
        for *_, fields in rows:
            for token in fields.split(", ")[-3:]:
                self.assertRegex(token, r"^'-?[0-9]{1,60}'$")
        self.assertIn("'[lb_av]', '45359237', '0', '100000000'", sql)
        self.assertIn("'[degF]', '100', '45967', '180'", sql)
        self.assertIn("'CORE', 'KG', false", sql)

    def test_rollback_removes_its_anonymous_postgres_volume(self):
        script = Path("scripts/rollback.sh").read_text()
        self.assertIn('docker run --rm -d --name "$name-db"', script)
        self.assertIn('docker rm -f "$name" "$name-db"', script)

    def test_deployment(self):
        binding = "127.0.0.1:8085:8080/tcp"

        def check(unit, ci):
            self.assertEqual([binding], re.findall(r"^\s*PublishPort\s*=(.*)$", unit, re.M))
            self.assertNotIn("PASSWORD=", unit)
            self.assertNotIn("measurement-migrate", unit)
            self.assertIn("ContainerName=measurement-reference-service\n", unit)
            self.assertIn("NetworkAlias=measurement-reference-service\n", unit)
            self.assertEqual(["internal-services.network", "postgresql.network"],
                             re.findall(r"^Network=(.+)$", unit, re.M))
            self.assertIn("./scripts/verify.sh postgres", ci)
            self.assertIn("contents: read", ci)
            self.assertNotIn("write", ci)
            for action in re.findall("uses: (.+)", ci):
                self.assertRegex(action, r"@\w{40}$")

        deploy = Path("deploy")
        self.assertEqual([], list(deploy.glob("*.network")), "Reuse the existing private networks")
        runtime = deploy / "measurement-reference-service.container"
        self.assertEqual([runtime], list(deploy.rglob("*.container")))
        unit = runtime.read_text()
        workflow = Path(".github/workflows/verify.yml").read_text()
        check(unit, workflow)
        for replacement in ["0.0.0.0:8085:8080/tcp", "127.0.0.1:8085:9000/tcp", "8085:8080/tcp"]:
            with self.subTest(binding=replacement), self.assertRaises(AssertionError):
                check(unit.replace(binding, replacement), workflow)
        for defect in ["PublishPort=8080:8080", "PublishPort=127.0.0.1:9000:9000/tcp", "MIGRATION_PASSWORD=password",
                       "Requires=measurement-migrate.service", "Network=host"]:
            with self.assertRaises(AssertionError):
                check(unit + "\n" + defect, workflow)
        with self.assertRaises(AssertionError):
            check(unit, workflow.replace("postgres", "other"))

    def start_container(self, status, **overrides):
        entrypoint = Path("deploy/start.sh")
        self.assertTrue(entrypoint.is_file(), "Missing automatic Flyway startup")
        with tempfile.TemporaryDirectory() as folder:
            java = Path(folder) / "java"
            java.write_text("""#!/bin/sh
set -eu
test "$3" = Migrate
test "$FLYWAY_DB_PASSWORD" = migration
test "$DB_JDBC_URL" = jdbc:postgresql://postgresql:5432/measurement_reference_service
test -z "${DB_PASSWORD+x}${DATABASE_PASSWORD+x}${DB_REACTIVE_URL+x}${DB_USERNAME+x}"
test -z "${MIGRATION_TARGET+x}"
echo migrating
exit "$STATUS"
""")
            java.chmod(0o700)
            env = dict(PATH=folder + ":/usr/bin:/bin", STATUS=str(status), MIGRATION_TARGET="2",
                       DB_USERNAME="measurement_reference_runtime", DB_PASSWORD="runtime",
                       DB_REACTIVE_URL="postgresql://postgresql:5432/measurement_reference_service",
                       DB_JDBC_URL="jdbc:postgresql://postgresql:5432/measurement_reference_service",
                       FLYWAY_DB_USERNAME="measurement_reference_migration", FLYWAY_DB_PASSWORD="migration",
                       MIGRATION_PASSWORD="legacy", MIGRATION_URL="legacy", DATABASE_PASSWORD="legacy")
            env.update(overrides)
            return subprocess.run(["/bin/sh", str(entrypoint), "/usr/bin/env"], env=env,
                                  capture_output=True, text=True)

    def test_startup_requires_two_distinct_secrets(self):
        for password in ("", "runtime"):
            with self.subTest(password=password):
                result = self.start_container(0, FLYWAY_DB_PASSWORD=password, MIGRATION_PASSWORD="")
                self.assertNotEqual(0, result.returncode)
                self.assertEqual("", result.stdout)

    def test_flyway_failure_blocks_http_startup(self):
        result = self.start_container(23)
        self.assertEqual(23, result.returncode, result.stderr)
        self.assertEqual("migrating\n", result.stdout)

    def test_http_starts_after_flyway_without_migration_credentials(self):
        result = self.start_container(0)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(result.stdout.startswith("migrating\n"))
        self.assertIn("DB_PASSWORD=runtime\n", result.stdout)
        self.assertIn("DB_USERNAME=measurement_reference_runtime\n", result.stdout)
        self.assertNotRegex(result.stdout, "FLYWAY|MIGRATION|DB_JDBC_URL|=migration")

if __name__ == "__main__": unittest.main()
