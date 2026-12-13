-- Run as the migration login, before touching the current deployment.
SELECT current_database() = 'measurement_reference_service'
   AND current_user = 'measurement_reference_migration'
   AND current_setting('server_version_num')::integer >= 180000
   AND to_regprocedure('pg_catalog.uuidv7()') IS NOT NULL
   AND (SELECT datdba = current_user::regrole FROM pg_database WHERE datname = current_database())
   AND has_schema_privilege(current_user, 'public', 'CREATE')
   AND has_schema_privilege('measurement_reference_runtime', 'public', 'USAGE')
   AND NOT has_schema_privilege('measurement_reference_runtime', 'public', 'CREATE')
   AND NOT has_database_privilege('measurement_reference_runtime', current_database(), 'CREATE,TEMP')
   AND NOT EXISTS (
       SELECT FROM pg_roles r
       WHERE rolname IN ('measurement_reference_migration', 'measurement_reference_runtime')
         AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
              OR NOT rolcanlogin OR EXISTS (SELECT FROM pg_auth_members WHERE member = r.oid))
   );
