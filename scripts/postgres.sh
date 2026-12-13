#!/usr/bin/env bash
set -euo pipefail
tmp=$(mktemp -d)
owned_db=
app=
unset MIGRATION_DIR MIGRATION_TARGET DB_USERNAME DB_PASSWORD DB_REACTIVE_URL
unset FLYWAY_DB_USERNAME FLYWAY_DB_PASSWORD DB_JDBC_URL QUARKUS_DATASOURCE_USERNAME
version=${POSTGRES_VERSION:-19}
[[ $version =~ ^(18|19)([.][0-9]+)?$ ]] || exit 2
catalog=measurement_reference_service
runtime=measurement_reference_runtime
writer=measurement_reference_migration

cleanup() {
    if [[ -n ${app:-} ]]; then kill "$app" 2>/dev/null || true; fi
    if [[ -n $owned_db ]]; then docker rm -f "$owned_db" >/dev/null; fi
    rm -rf "$tmp"
}
trap cleanup EXIT
DATABASE_PASSWORD=$(openssl rand -hex 16)
MIGRATION_PASSWORD=$(openssl rand -hex 16)
export DATABASE_PASSWORD MIGRATION_PASSWORD
if [[ -n ${CI_POSTGRES_CONTAINER:-} ]]; then
    # Only use a CI-owned, labelled, disposable service. The runner removes it after this job.
    [[ ${CI:-} == true && $CI_POSTGRES_CONTAINER =~ ^[a-f0-9]{12,64}$ ]] || exit 2
    db=$CI_POSTGRES_CONTAINER
    label=$(docker inspect --format '{{ index .Config.Labels "measurement.disposable" }}' "$db")
    [[ $label == yes ]] || exit 2
else
    owned_db=$(docker run --rm -d --label measurement.disposable=yes \
        -e POSTGRES_PASSWORD="$(openssl rand -hex 16)" -p 127.0.0.1::5432 \
        "postgres:$version" -c shared_preload_libraries=pg_stat_statements)
    db=$owned_db
fi
port=$(docker port "$db" 5432/tcp | sed -n 's/^127[.]0[.]0[.]1://p')
[[ $port =~ ^[0-9]+$ ]] || exit 2
export MIGRATION_URL=jdbc:postgresql://127.0.0.1:$port/$catalog DATABASE_URL=postgresql://127.0.0.1:$port/$catalog
for i in {1..60}; do
    if docker exec "$db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
    sleep 1
done
# Reject reused databases, uninstrumented instances and incompatible server versions.
[[ $(docker exec "$db" psql -U postgres -XqAt -c "
    SELECT current_setting('server_version_num')::integer / 10000 = ${version%%.*}
        AND current_setting('shared_preload_libraries') LIKE '%pg_stat_statements%'
        AND NOT EXISTS (SELECT FROM pg_database WHERE NOT datistemplate AND datname <> 'postgres')
        AND NOT EXISTS (SELECT FROM pg_roles WHERE rolname LIKE 'measurement%')") == t ]]
if DATABASE_PASSWORD="$MIGRATION_PASSWORD" docker exec -i -e MIGRATION_PASSWORD -e DATABASE_PASSWORD "$db" \
    psql -U postgres <deploy/provision.sql >"$tmp/same" 2>&1; then exit 1; fi
grep -q 'distinct nonempty database passwords' "$tmp/same"
for i in 1 2; do
    docker exec -i -e MIGRATION_PASSWORD -e DATABASE_PASSWORD "$db" psql -U postgres <deploy/provision.sql
done
sql() { docker exec -i "$db" psql -XqAt -v ON_ERROR_STOP=1 -U "$1" "$catalog" "${@:2}"; }
snapshot() {
    docker exec -i "$db" psql -XqAt -v ON_ERROR_STOP=1 -U "$runtime" "$1" <<'SQL'
SELECT * FROM quantity_kinds ORDER BY id;
SELECT * FROM measurement_units ORDER BY id;
SELECT * FROM unit_codes ORDER BY id;
SELECT * FROM unit_conversion_rules ORDER BY id;
SQL
}

# Exercise both the upgrade and a clean install with the complete history.
MIGRATION_TARGET=1 ./gradlew migrateFixture
[[ $(sql "$runtime" -c 'SELECT count(*) FROM quantity_kinds') == 0 ]]
[[ $(sql "$writer" -c "SELECT script FROM flyway_schema_history WHERE version='1'") == B1__create_measurement_reference.sql ]]
MIGRATION_TARGET=2 ./gradlew migrateFixture
snapshot "$catalog" >"$tmp/v2"
MIGRATION_TARGET=3 ./gradlew migrateFixture
snapshot "$catalog" >"$tmp/base"
cmp "$tmp/v2" "$tmp/base"
./gradlew migrateFixture
./gradlew migrateFixture
snapshot "$catalog" >"$tmp/base"
sql postgres <tests/roles.sql
docker exec "$db" createdb -U postgres -O "$writer" fresh
MIGRATION_URL="${MIGRATION_URL%/*}/fresh" ./gradlew migrateFixture
snapshot fresh >"$tmp/fresh"
cmp "$tmp/base" "$tmp/fresh"

# Restore into a new empty logical database on our disposable PostgreSQL server.
docker exec "$db" pg_dump -U "$writer" -Fc "$catalog" >"$tmp/backup"
docker exec "$db" createdb -U postgres -O "$writer" restored
docker exec -i "$db" pg_restore -U postgres --exit-on-error -d restored <"$tmp/backup"
snapshot restored >"$tmp/restored"
cmp "$tmp/base" "$tmp/restored"
docker exec "$db" psql -XqAt -v ON_ERROR_STOP=1 -U "$writer" restored -c 'SELECT validate_catalog()'

# A future migration first makes a legitimate change, then tries to publish
# an invalid revision without check_coefficient(). Both writes must roll back.
reject_revision() {
    local name=$1 factors=$2 expected=$3
    cat > "$tmp/future/V999999__invalid_revision.sql" <<SQL
UPDATE measurement_units SET name='rollback sentinel' WHERE NOT is_reference;
INSERT INTO unit_conversion_rules (unit_id,valid_from,multiplier_numerator,
    offset_numerator,denominator,source_reference,created_at,created_by)
SELECT unit_id,now()+interval '1 day',$factors,'fixture',now(),'test'
FROM unit_codes WHERE code_system='CORE' AND code='FAH';
SQL
    if MIGRATION_DIR="$tmp/future" ./gradlew migrateFixture > "$tmp/rejection" 2>&1; then
        echo "Unexpectedly committed invalid future revision: $name" >&2
        return 1
    fi
    grep -Fq "$expected" "$tmp/rejection" || { cat "$tmp/rejection" >&2; return 1; }
    snapshot "$catalog" >"$tmp/actual"
    cmp "$tmp/base" "$tmp/actual"
    sql "$writer" -c 'SELECT * FROM flyway_schema_history ORDER BY installed_rank' >"$tmp/history-after"
    cmp "$tmp/history" "$tmp/history-after"
    echo "Rejected $name and verified rollback"
}

cp -r src/main/resources/db/migration "$tmp/future"
sql "$writer" -c 'SELECT * FROM flyway_schema_history ORDER BY installed_rank' >"$tmp/history"
reject_revision fractional_multiplier '1.5, 0, 1' exact_multiplier
reject_revision fractional_offset '1, -0.25, 1' exact_offset
reject_revision fractional_denominator '1, 0, 1.1' exact_denominator
reject_revision oversized_multiplier '1e60, 0, 1' exact_multiplier
reject_revision oversized_offset '1, -1e60, 1' exact_offset
reject_revision oversized_denominator '1, 0, 1e60' exact_denominator
reject_revision bypass_expression '1, 1 / 8::numeric, 1' exact_offset
reject_revision invalid_future_revision '1, 0, 0' unit_conversion_rules_denominator_check

cp -r src/main/resources/db/migration "$tmp/sql"
mv "$tmp"/sql/B1* "$tmp/"
if MIGRATION_DIR="$tmp/sql" ./gradlew migrateFixture > "$tmp/missing" 2>&1; then exit 1; fi
grep -F 'B1__create_measurement_reference.sql' "$tmp/missing"
mv "$tmp"/B1* "$tmp/sql/"
echo '-- changed' >> "$tmp"/sql/B1*
if MIGRATION_DIR="$tmp/sql" ./gradlew migrateFixture > "$tmp/validation" 2>&1; then exit 1; fi
grep -i 'checksum mismatch' "$tmp/validation"
sql "$writer" <tests/database.sql
sql "$runtime" -c 'SELECT count(*) FROM measurement_units'
for query in 'UPDATE measurement_units SET name=name' 'CREATE TABLE public.denied(id int)' \
             'SELECT * FROM external_fixture.protected' 'SELECT * FROM flyway_schema_history' \
             'CREATE TEMP TABLE denied(id int)'; do
    if sql "$runtime" -c "$query" 2>"$tmp/err"; then exit 1; fi
    grep 'permission denied' "$tmp/err"
done
sql postgres -c "CREATE EXTENSION pg_stat_statements"
export FLYWAY_DB_PASSWORD="$MIGRATION_PASSWORD" DB_JDBC_URL="$MIGRATION_URL"
export DB_PASSWORD="$DATABASE_PASSWORD" DB_REACTIVE_URL="$DATABASE_URL"
unset MIGRATION_PASSWORD MIGRATION_URL DATABASE_PASSWORD DATABASE_URL
export SERVICE_PORT=${SMOKE_PORT:-18083} MANAGEMENT_PORT=${SMOKE_MANAGEMENT_PORT:-19083}
export QUARKUS_HTTP_PORT=$SERVICE_PORT QUARKUS_MANAGEMENT_PORT=$MANAGEMENT_PORT
export QUARKUS_HTTP_HOST=127.0.0.1 QUARKUS_MANAGEMENT_HOST=127.0.0.1
if [[ ${NATIVE_SMOKE:-false} = true ]]; then
    build/*-runner >"$tmp/app.log" 2>&1 &
else
    ./gradlew quarkusBuild
    java -jar build/quarkus-app/quarkus-run.jar >"$tmp/app.log" 2>&1 &
fi
app=$!
trap 'cat "$tmp/app.log" >&2' ERR
for i in {1..50}; do
    kill -0 "$app"
    if curl -fs "http://127.0.0.1:$MANAGEMENT_PORT/q/health/live" >/dev/null; then break; fi
    sleep 1
done
curl -f "http://127.0.0.1:$MANAGEMENT_PORT/q/health/ready"
./gradlew integrationTest
snapshot "$catalog" >"$tmp/after"
cmp "$tmp/base" "$tmp/after"
python3 tests/packaged.py "$db"
grep -q 'HTTP cancelled method=GET durationMs=' "$tmp/app.log"
