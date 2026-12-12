# Reference database

The [logical model](catalog.dbml) covers the four business tables. Flyway also manages its own history table. PostgreSQL 19 supplies UUIDv7. The unit ID represents a physical unit. Code rows identify that same unit in different namespaces and can be retired independently. Only the service reads its database.

## Provision and migrate

An administrator runs `psql -X -d postgres -f deploy/provision.sql` on the chosen PostgreSQL 19 instance with distinct `DATABASE_PASSWORD` and `MIGRATION_PASSWORD` values from the secret store. The script creates missing roles and the `measurement` database. Rerunning it does not rotate credentials. Rotate each role and its secret together.

Run the migration process with `MIGRATION_URL=jdbc:postgresql://HOST:5432/measurement` and `MIGRATION_PASSWORD` for `measurement_owner`. Use `./scripts/verify.sh migrate` from the checkout or the migration image. Check its exit code before starting the runtime process. The runtime receives only `DATABASE_URL=postgresql://HOST:5432/measurement` and `DATABASE_PASSWORD` for `measurement_reader`. The role can connect, use the schema and read the four business tables. It cannot create tables or inspect Flyway history.

## Publish revisions

Keep applied migrations immutable. Add a numbered migration for new definitions. Preserve unit IDs, code assignments and reference units. Use permanent UUIDv7 values, explicit UTC timestamps, audit identities and edition-specific source references. Use an explicit effective instant for initial history, then append revisions in increasing order with a present or future effective time. End every catalog migration with `SELECT validate_catalog();` so an invalid reference or preference aborts the transaction.

## Coefficient integrity

V3 removes the fixed precision and scale from all three PostgreSQL `numeric` columns. A fixed scale of zero rounded fractional input before constraints could inspect it. Each named constraint now requires a whole number with absolute value strictly below 10⁶⁰. This admits the full 60-digit range and rejects fractional, oversized and nonfinite values. The original positive multiplier and denominator rules, temperature offset policy and reference identity checks still apply. The migration validates existing rows without changing their numeric values, identifiers or effective dates.

Submit exact source values directly or use `check_coefficient(text)` for raw integer tokens as V2 does. Direct inserts, including later Flyway migrations that omit the helper, still encounter the table constraints. Avoid casts to fixed-scale types and explicit rounding before insertion. The database can validate only the value received after an expression has been evaluated.

## Disposable verification and recovery

Run `./scripts/verify.sh postgres` with Docker available. The harness creates an isolated PostgreSQL 19 container, publishes only a random loopback port and generates temporary role passwords. It compares the populated V2 catalog before and after V3, checks the full upgrade against a fresh installation, checks a custom-format backup restored into a separate empty database, and compares all four tables through the reader role. Temporary future migrations first update a name, then attempt an invalid revision. The harness verifies the specific constraint failure and compares the catalog and Flyway history with their pre-migration snapshots after every failure. The subsequent service checks use `pg_stat_statements` only in the disposable database. The script tests lock contention, cancellation, outage and recovery, then discards its own fixtures. Use `SMOKE_PORT` and `SMOKE_MANAGEMENT_PORT` to change the local service ports.

CI can alternatively supply a newly created job-scoped PostgreSQL 19 Docker service with `CI=true` and `CI_POSTGRES_CONTAINER` set to its container ID. Configure the label `measurement.disposable=yes`, loopback port mapping `127.0.0.1::5432` and startup option `-c shared_preload_libraries=pg_stat_statements`. The job owns teardown. Reused instances are rejected. Never label a persistent database for this test.

For recovery, restore an access-controlled, verified backup into a new isolated database with the required roles. Validate the catalog, grants, Flyway history and representative conversions before switching traffic. Keep the original database available until verification finishes. Roll back only to a compatible application image on the current schema. For incompatible changes, restore the matching schema and image together. The disposable image exercise is `./scripts/rollback.sh`.
