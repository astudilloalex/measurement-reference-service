#!/usr/bin/env bash
# Exercise pgAdmin SQL and the original V1 history on a private, disposable cluster.
set -euo pipefail
cd "$(dirname "$0")/.."
version=${POSTGRES_VERSION:-19}
[[ $version =~ ^(18|19)([.][0-9]+)?$ ]] || exit 2
tmp=$(mktemp -d)
db=
app=
cleanup() {
    if [[ -n $app ]]; then kill "$app" 2>/dev/null || true; fi
    if [[ -n $db ]]; then docker rm -f "$db" >/dev/null; fi
    rm -rf "$tmp"
}
trap cleanup EXIT
db=$(docker run --rm -d -p 127.0.0.1::5432 -e POSTGRES_PASSWORD="$(openssl rand -hex 16)" "postgres:$version")
for i in {1..60}; do
    if docker exec "$db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
    sleep 1
done
port=$(docker port "$db" 5432/tcp | sed -n 's/^127[.]0[.]0[.]1://p')
[[ $port =~ ^[0-9]+$ ]] || exit 2
catalog=measurement_reference_service
FLYWAY_DB_PASSWORD=$(openssl rand -hex 16)
DB_PASSWORD=$(openssl rand -hex 16)
export FLYWAY_DB_PASSWORD DB_PASSWORD
unset MIGRATION_TARGET MIGRATION_DIR FLYWAY_DB_USERNAME DB_USERNAME
sql() { docker exec -i "$db" psql -XqAt -v ON_ERROR_STOP=1 -U postgres -d "$1" "${@:2}"; }
migrate() {
    DB_JDBC_URL="jdbc:postgresql://127.0.0.1:$port/$1" ./gradlew migrateFixture
}
snapshot() {
    sql "$1" <<'SQL'
SELECT * FROM flyway_schema_history ORDER BY installed_rank;
SELECT * FROM quantity_kinds ORDER BY id;
SELECT * FROM measurement_units ORDER BY id;
SELECT * FROM unit_codes ORDER BY id;
SELECT * FROM unit_conversion_rules ORDER BY id;
SQL
}

sql postgres <deploy/pgadmin/01_roles.sql
sql postgres <deploy/pgadmin/02_database.sql
if sql postgres <deploy/pgadmin/03_permissions.sql >"$tmp/wrong-db" 2>&1; then exit 1; fi
grep -q 'Wrong database' "$tmp/wrong-db"
sql "$catalog" <deploy/pgadmin/03_permissions.sql
preflight() {
    docker exec -i "$db" psql -XqAt -v ON_ERROR_STOP=1 -U measurement_reference_migration \
        -d "$catalog" <deploy/vps/preflight.sql
}
[[ $(preflight) == t ]]
sql "$catalog" -c 'GRANT CREATE ON SCHEMA public TO measurement_reference_runtime'
[[ $(preflight) == f ]]
sql "$catalog" -c 'REVOKE CREATE ON SCHEMA public FROM measurement_reference_runtime'
docker exec -i -e FLYWAY_DB_PASSWORD -e DB_PASSWORD "$db" psql -Xq -v ON_ERROR_STOP=1 -U postgres <<'SQL'
\getenv password FLYWAY_DB_PASSWORD
\getenv reader DB_PASSWORD
SET password_encryption='scram-sha-256';
ALTER ROLE measurement_reference_migration PASSWORD :'password';
ALTER ROLE measurement_reference_runtime PASSWORD :'reader';
SQL
migrate "$catalog"
sql "$catalog" <tests/roles.sql

# Reproduce the old release in a separate database using just the same two roles.
sql postgres <<'SQL'
ALTER DATABASE measurement_reference_service RENAME TO pgadmin_install;
ALTER ROLE measurement_reference_migration RENAME TO measurement_owner;
ALTER ROLE measurement_reference_runtime RENAME TO measurement_reader;
CREATE DATABASE measurement OWNER measurement_owner;
REVOKE ALL ON DATABASE measurement FROM PUBLIC;
GRANT CONNECT ON DATABASE measurement TO measurement_reader;
SQL
sql measurement <<'SQL'
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO measurement_reader;
SQL
mkdir "$tmp/original"
cp src/main/resources/db/migration/V[123]__*.sql "$tmp/original/"
MIGRATION_DIR="$tmp/original" FLYWAY_DB_USERNAME=measurement_owner migrate measurement
snapshot measurement >"$tmp/before"

sql postgres <<'SQL'
BEGIN;
ALTER ROLE measurement_owner RENAME TO measurement_reference_migration;
ALTER ROLE measurement_reader RENAME TO measurement_reference_runtime;
ALTER DATABASE measurement RENAME TO measurement_reference_service;
COMMIT;
SQL
# Exercise today's packaged Quarkus against the Flyway history of the old release.
./scripts/verify.sh quarkusBuild
export DB_REACTIVE_URL="postgresql://127.0.0.1:$port/$catalog"
export DB_JDBC_URL="jdbc:$DB_REACTIVE_URL"
QUARKUS_HTTP_HOST=127.0.0.1 QUARKUS_MANAGEMENT_HOST=127.0.0.1 QUARKUS_HTTP_PORT=0 QUARKUS_MANAGEMENT_PORT=0 \
    java -jar build/quarkus-app/quarkus-run.jar >"$tmp/startup" 2>&1 &
app=$!
for i in {1..40}; do
    kill -0 "$app" 2>/dev/null || break
    health=$(sed -n 's/.*Management interface listening on http:\/\/127[.]0[.]0[.]1:\([0-9]*\).*/\1/p' "$tmp/startup")
    if [[ -n $health ]] && curl -fs "http://127.0.0.1:$health/q/health/ready" >/dev/null; then break; fi
    sleep 1
done
if [[ -z ${health:-} ]] || ! curl -fs "http://127.0.0.1:$health/q/health/ready" >/dev/null; then
    cat "$tmp/startup" >&2
    exit 1
fi
kill "$app"
wait "$app" || [[ $? == 143 ]]
app=
snapshot "$catalog" >"$tmp/after"
cmp "$tmp/before" "$tmp/after"
[[ $(preflight) == t ]]
sql "$catalog" <tests/roles.sql

# V1 stays validated even though new databases use B1.
cp src/main/resources/db/migration/B1__*.sql "$tmp/original/"
echo '-- changed' >>"$tmp"/original/V1__*.sql
if MIGRATION_DIR="$tmp/original" migrate "$catalog" >"$tmp/tampered" 2>&1; then exit 1; fi
grep -i 'checksum mismatch' "$tmp/tampered"
echo "pgAdmin setup, legacy history, role privileges and checksum enforcement passed"
