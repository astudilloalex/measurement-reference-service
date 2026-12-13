-- Run in postgres as administrator. Set two distinct passwords in pgAdmin
-- under Login/Group Roles > Properties > Definition before running Flyway.
BEGIN;

DO $$
BEGIN
    IF current_database() <> 'postgres' OR EXISTS (
        SELECT FROM pg_database WHERE datname = 'measurement_reference_service'
    ) THEN
        RAISE EXCEPTION 'Run on postgres for a new database only';
    END IF;
END $$;

CREATE ROLE measurement_reference_migration LOGIN
    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
CREATE ROLE measurement_reference_runtime LOGIN
    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;

COMMIT;
