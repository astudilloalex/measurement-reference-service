-- Open a new Query Tool connected to measurement_reference_service.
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
