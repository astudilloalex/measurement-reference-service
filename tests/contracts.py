import re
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
        tables = re.findall(r'CREATE TABLE (\w+) \((.*?)\n\);', sql, re.S)
        self.assertEqual(len(tables), model.count("Table "))
        for table, body in tables:
            block = model.split("Table " + table + " {")[1].split("\n}")[0]
            for name, kind in re.findall(r'(\w+) (uuid|boolean|text|timestamptz|varchar\(\d+\)|numeric\(60,0\))(?= )', body):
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

    def test_deployment(self):
        def check(runtime,ci):
            self.assertNotIn("PublishPort",runtime)
            self.assertNotIn("MIGRATION",runtime)
            self.assertIn("Requires=measurement-migrate.service",runtime)
            self.assertIn("After=measurement-migrate.service",runtime)
            self.assertIn("./scripts/verify.sh postgres",ci)
            self.assertIn("contents: read",ci)
            self.assertNotIn("write",ci)
            for action in re.findall("uses: (.+)",ci):
                self.assertRegex(action,r"@\w{40}$")
        runtime=Path("deploy/measurement.container")
        self.assertTrue(runtime.exists(),"Missing private runtime")
        unit=runtime.read_text()
        workflow=Path(".github/workflows/verify.yml").read_text()
        check(unit,workflow)
        for defect in ["PublishPort=8080:8080","MIGRATION_PASSWORD=password"]:
            with self.assertRaises(AssertionError): check(unit+defect,workflow)
        with self.assertRaises(AssertionError): check(unit,workflow.replace("postgres","other"))

if __name__ == "__main__": unittest.main()
