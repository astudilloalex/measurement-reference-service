-- Run only against an isolated database after migration.
DO $$
DECLARE
    runtime regrole := 'measurement_reference_runtime'::regrole;
    writer regrole := 'measurement_reference_migration'::regrole;
    relation regclass;
BEGIN
    ASSERT current_database() = 'measurement_reference_service';
    ASSERT (SELECT datdba = writer FROM pg_database WHERE datname = current_database());
    ASSERT (SELECT count(*) = 2 FROM pg_roles WHERE rolname LIKE 'measurement%');
    ASSERT NOT EXISTS (
        SELECT FROM pg_roles r WHERE oid IN (runtime, writer) AND
            (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
             OR NOT rolcanlogin OR EXISTS (SELECT FROM pg_auth_members WHERE member = r.oid))
    );
    ASSERT has_schema_privilege(writer, 'public', 'CREATE');
    ASSERT has_schema_privilege(runtime, 'public', 'USAGE');
    ASSERT NOT has_schema_privilege(runtime, 'public', 'CREATE');
    ASSERT NOT has_database_privilege(runtime, current_database(), 'CREATE,TEMP');
    ASSERT NOT has_table_privilege(runtime, 'public.flyway_schema_history', 'SELECT,INSERT,UPDATE,DELETE');
    FOREACH relation IN ARRAY ARRAY['quantity_kinds','measurement_units','unit_codes','unit_conversion_rules']::regclass[]
    LOOP
        ASSERT has_table_privilege(runtime, relation, 'SELECT');
        ASSERT NOT has_table_privilege(runtime, relation, 'INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER');
    END LOOP;
END $$;
