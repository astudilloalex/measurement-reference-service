\set ON_ERROR_STOP on
\getenv writer MIGRATION_PASSWORD
\getenv reader DATABASE_PASSWORD
SELECT format('CREATE ROLE measurement_owner LOGIN PASSWORD %L', :'writer')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='measurement_owner') \gexec
SELECT format('CREATE ROLE measurement_reader LOGIN PASSWORD %L', :'reader')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='measurement_reader') \gexec
SELECT 'CREATE DATABASE measurement OWNER measurement_owner'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='measurement') \gexec
\connect measurement
REVOKE ALL ON DATABASE measurement FROM PUBLIC;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE measurement TO measurement_reader;
GRANT USAGE ON SCHEMA public TO measurement_reader;
