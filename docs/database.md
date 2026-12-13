# Reference database

The [logical model](catalog.dbml) covers the four business tables. Flyway also manages its own history table. PostgreSQL 18 and 19 supply native UUIDv7. The unit ID represents a physical unit. Code rows identify that same unit in different namespaces and can be retired independently. Only the service reads its database.

## Provision and migrate

Use the dedicated database `measurement_reference_service`. Select one provisioning path for a new installation. Both use two independent logins without role memberships. Keep PostgreSQL private and restrict each login to this database in the server's access policy. In particular, other databases may still allow connections through PUBLIC.

### pgAdmin Query Tool

1. Connect as administrator to `postgres` and run [01_roles.sql](../deploy/pgadmin/01_roles.sql). Under **Login/Group Roles → Properties → Definition**, set a different SCRAM password for each login. Keep passwords out of SQL history.
2. In `postgres`, enable auto-commit and run [02_database.sql](../deploy/pgadmin/02_database.sql) on its own.
3. Open a new Query Tool connected to `measurement_reference_service`. Run [03_permissions.sql](../deploy/pgadmin/03_permissions.sql). It checks the target and owner before changing permissions.

If these roles and the database already exist, check their owner and privileges first. Skip the creation steps. Never add a temporary reader role or grant access to all future tables.

### psql automation

Provide distinct `DB_PASSWORD` and `FLYWAY_DB_PASSWORD` values from a secret manager to the provisioning administrator. Run `psql -X -d postgres -f deploy/provision.sql`. Repeating this command preserves existing passwords. Rotate each login and secret together.

### Process configuration

| Process | Variable | Value |
| --- | --- | --- |
| Flyway | `FLYWAY_DB_USERNAME` | `measurement_reference_migration` (default, database and schema owner) |
| Flyway | `FLYWAY_DB_PASSWORD` | Migration secret |
| Flyway | `DB_JDBC_URL` | `jdbc:postgresql://postgresql:5432/measurement_reference_service` |
| API | `DB_USERNAME` | `measurement_reference_runtime` (default, read only) |
| API | `DB_PASSWORD` | Runtime secret |
| API | `DB_REACTIVE_URL` | `postgresql://postgresql:5432/measurement_reference_service` |

Use the private database alias of your network in both URLs. Supply these six settings in the [service environment file](../deploy/measurement-reference-service.env.example). The [single Quadlet](../deploy/README.md#rootless-quadlet) starts Quarkus directly. The same startup path runs for local JVM builds. Quarkus receives both credentials, runs Flyway using the migration login before serving traffic and performs business queries with the read-only login. The previous `MIGRATION_URL`, `MIGRATION_PASSWORD`, `DATABASE_URL` and `DATABASE_PASSWORD` names remain available as fallbacks.

For a new schema Flyway runs B1, V2 and V3. B1 reproduces the original schema with a SELECT grant to the runtime login on exactly four tables. No manual table grants are needed. The runtime login has no schema creation, write, temporary table or Flyway history privileges. Flyway validates versioned migrations. The startup customizer also checks the SHA-256 digest of B1 before migration. Quarkus uses the Flyway version managed by its platform. The test-only `migrateFixture` task uses the previous release's Flyway 13.14.0 to reproduce existing histories on disposable loopback databases. It is excluded from both service images. Keep all published scripts immutable.

## Upgrade the original database

For an existing V1, V2 or V3 installation, back up the database and verify a restore. Stop the service and close connections to the old database. Check that the original roles belong exclusively to this service and the target names are unused. Role renames affect the entire PostgreSQL cluster. If the database or the logins have already been renamed, omit the corresponding statements.

Run as administrator in `postgres` only for this upgrade.

```sql
BEGIN;
ALTER ROLE measurement_owner RENAME TO measurement_reference_migration;
ALTER ROLE measurement_reader RENAME TO measurement_reference_runtime;
ALTER DATABASE measurement RENAME TO measurement_reference_service;
COMMIT;
```

PostgreSQL preserves ownership and grants by object ID. SCRAM passwords survive renaming. Reset any MD5 password as SCRAM because a rename clears it. Update database access policies, backup jobs and connection settings, then start the service image with the new names. Flyway keeps the original V1 checksum, skips B1 and applies only pending versions. Verify readiness and a lookup before restoring traffic. An older binary with fixed login names requires coordinated restoration of those names or a compatible configuration.

## Publish revisions

Keep applied migrations immutable. Add a numbered migration for new definitions. Preserve unit IDs, code assignments and reference units. Use permanent UUIDv7 values, explicit UTC timestamps, audit identities and edition-specific source references. Use an explicit effective instant for initial history, then append revisions in increasing order with a present or future effective time. End every catalog migration with `SELECT validate_catalog();` so an invalid reference or preference aborts the transaction.

## Coefficient integrity

V3 removes the fixed precision and scale from all three PostgreSQL `numeric` columns. A fixed scale of zero rounded fractional input before constraints could inspect it. Each named constraint now requires a whole number with absolute value strictly below 10⁶⁰. This admits the full 60-digit range and rejects fractional, oversized and nonfinite values. The original positive multiplier and denominator rules, temperature offset policy and reference identity checks still apply. The migration validates existing rows without changing their numeric values, identifiers or effective dates.

Submit exact source values directly or use `check_coefficient(text)` for raw integer tokens as V2 does. Direct inserts, including later Flyway migrations that omit the helper, still encounter the table constraints. Avoid casts to fixed-scale types and explicit rounding before insertion. The database can validate only the value received after an expression has been evaluated.

## Disposable verification and recovery

Run `./scripts/verify.sh postgres` with Docker available. The harness creates an isolated PostgreSQL 18 or 19 container, publishes only a random loopback port and generates temporary role passwords. It compares the populated V2 catalog before and after V3, checks the full upgrade against a fresh installation, checks a custom-format backup restored into a separate empty database, and compares all four tables through the reader role. Temporary future migrations first update a name, then attempt an invalid revision. The harness verifies the specific constraint failure and compares the catalog and Flyway history with their pre-migration snapshots after every failure. The subsequent service checks use `pg_stat_statements` only in the disposable database. The script tests lock contention, cancellation, outage and recovery, then discards its own fixtures. Use `SMOKE_PORT` and `SMOKE_MANAGEMENT_PORT` to change the local service ports.

CI can alternatively supply a newly created job-scoped PostgreSQL 18 or 19 Docker service matching `POSTGRES_VERSION` with `CI=true` and `CI_POSTGRES_CONTAINER` set to its container ID. Configure the label `measurement.disposable=yes`, loopback port mapping `127.0.0.1::5432` and startup option `-c shared_preload_libraries=pg_stat_statements`. The job owns teardown. Reused instances are rejected. Never label a persistent database for this test.

For recovery, restore an access-controlled, verified backup into a new isolated database with the required roles. Validate the catalog, grants, Flyway history and representative conversions before switching traffic. Keep the original database available until verification finishes. Roll back only to a compatible application image on the current schema. For incompatible changes, restore the matching schema and image together. The disposable image exercise is `./scripts/rollback.sh`.
