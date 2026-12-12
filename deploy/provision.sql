-- Run with psql -X -d postgres as administrator. Existing credentials are never rotated.
\set ON_ERROR_STOP on
\getenv writer FLYWAY_DB_PASSWORD
\getenv reader DB_PASSWORD
\if :{?writer}
\else
    \getenv writer MIGRATION_PASSWORD
\endif
\if :{?reader}
\else
    \getenv reader DATABASE_PASSWORD
\endif
SELECT btrim(:'writer') <> '' AND btrim(:'reader') <> '' AND :'writer' <> :'reader' AS distinct_secrets \gset
\if :distinct_secrets
\else
    DO $$ BEGIN RAISE EXCEPTION 'Provide two distinct nonempty database passwords'; END $$;
\endif

BEGIN;
SET LOCAL password_encryption = 'scram-sha-256';
SELECT format('CREATE ROLE measurement_reference_migration LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD %L', :'writer')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='measurement_reference_migration') \gexec
SELECT format('CREATE ROLE measurement_reference_runtime LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD %L', :'reader')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='measurement_reference_runtime') \gexec
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles r
               WHERE rolname IN ('measurement_reference_migration','measurement_reference_runtime')
                 AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
                      OR NOT rolcanlogin OR EXISTS (SELECT FROM pg_auth_members WHERE member = r.oid))) THEN
        RAISE EXCEPTION 'Unexpected role privileges or memberships';
    END IF;
END $$;
COMMIT;

SELECT 'CREATE DATABASE measurement_reference_service OWNER measurement_reference_migration ENCODING ''UTF8'' TEMPLATE template0'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='measurement_reference_service') \gexec
\connect measurement_reference_service
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'measurement_reference_service' THEN
        RAISE EXCEPTION 'Wrong database';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_database WHERE datname = current_database()
                   AND datdba = 'measurement_reference_migration'::regrole) THEN
        RAISE EXCEPTION 'Unexpected database owner';
    END IF;
END $$;

REVOKE ALL ON DATABASE measurement_reference_service FROM PUBLIC;
GRANT CONNECT ON DATABASE measurement_reference_service TO measurement_reference_runtime;
ALTER SCHEMA public OWNER TO measurement_reference_migration;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO measurement_reference_runtime;
COMMIT;
