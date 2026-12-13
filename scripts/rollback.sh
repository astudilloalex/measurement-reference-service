#!/usr/bin/env bash
# Exercise single-container startup and rollback on an isolated database.
set -Eeuo pipefail
cd "$(dirname "$0")/.."
mode=${1:-jvm}
case "$mode" in
    jvm) ./scripts/verify.sh verifyArtifact ;;
    native) test -x build/*-runner; ./scripts/library.sh ;;
    *) exit 2 ;;
esac
version=${POSTGRES_VERSION:-19}
[[ $version =~ ^(18|19)([.][0-9]+)?$ ]] || exit 2
name="measurement-reference-service-$(openssl rand -hex 8)"
tmp=$(mktemp -d)
cleanup() {
    docker rm -f "$name" "$name-db" > /dev/null 2>&1 || true
    docker network rm "$name" >/dev/null 2>&1 || true
    docker image rm "$name:candidate" "$name:$mode" > /dev/null 2>&1 || true
    rm -rf "$tmp"
}
trap cleanup EXIT

if [[ $mode == native && -n ${2:-} ]]; then
    docker tag "$2" "$name:$mode"
else
    docker build -q -t "$name:$mode" -f "deploy/Containerfile.$mode" .
fi
# Build a disposable future release with V999 embedded at Quarkus build time.
# Use the JVM for the candidate to avoid a second native compilation.
mkdir -p "$tmp/src" "$tmp/deploy"
cp -r src/main "$tmp/src/"
cp build.gradle.kts settings.gradle.kts gradle.properties "$tmp/"
cp -P .containerignore .dockerignore "$tmp/"
cp deploy/Containerfile.jvm deploy/ready.sh "$tmp/deploy/"
echo 'CREATE INDEX smoke_kind_name ON quantity_kinds(name);' > "$tmp/src/main/resources/db/migration/V999__compatible_index.sql"
if [[ -z ${API_RESPONSE_CHECKOUT:-} ]]; then cp -R .deps "$tmp/"; fi
./gradlew -p "$tmp" quarkusBuild
docker build -q -t "$name:candidate" -f "$tmp/deploy/Containerfile.jvm" "$tmp"

docker network create "$name" >/dev/null
docker run --rm -d --name "$name-db" --network "$name" --network-alias postgresql \
    -e POSTGRES_PASSWORD="$(openssl rand -hex 20)" "postgres:$version" >/dev/null
for i in {1..60}; do
    if docker exec "$name-db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
    sleep 1
done
DB_PASSWORD=$(openssl rand -hex 16)
FLYWAY_DB_PASSWORD=$(openssl rand -hex 16)
export DB_PASSWORD FLYWAY_DB_PASSWORD
docker exec -i -e FLYWAY_DB_PASSWORD -e DB_PASSWORD "$name-db" psql -U postgres <deploy/provision.sql

start() {
    docker run -d --name "$name" --network "$name" -p 127.0.0.1::8080 -p 127.0.0.1::9000 \
        --user 1001:1001 --read-only --tmpfs /tmp --cap-drop=ALL --security-opt=no-new-privileges \
        --env-file deploy/measurement-reference-service.env.example -e DB_PASSWORD -e FLYWAY_DB_PASSWORD \
        -e QUARKUS_MANAGEMENT_HOST=0.0.0.0 "$name:$1" >/dev/null
}

sql() {
    docker exec -i "$name-db" psql -XqAt -v ON_ERROR_STOP=1 -U postgres measurement_reference_service "$@"
}

reject_startup() {
    local reason=$1 status
    start "$mode"
    status=$(timeout 45 docker wait "$name")
    test "$status" -ne 0
    docker logs "$name" >"$tmp/failed" 2>&1
    grep -iF "$reason" "$tmp/failed"
    if grep -qF 'Listening on:' "$tmp/failed"; then exit 1; fi
    docker rm "$name" >/dev/null
}

reject_tampering() {
    local checksum
    checksum=$(sql -c "SELECT checksum FROM flyway_schema_history WHERE version='2'")
    [[ $checksum =~ ^-?[0-9]+$ ]]
    sql -c "UPDATE flyway_schema_history SET checksum = checksum + 1 WHERE version='2'"
    reject_startup 'checksum mismatch'
    sql -c "UPDATE flyway_schema_history SET checksum = $checksum WHERE version='2'"
}

smoke() {
    start "$1"
    local api health
    api=$(docker port "$name" 8080/tcp)
    health=$(docker port "$name" 9000/tcp)
    curl --retry 25 --retry-delay 1 --retry-connrefused --retry-all-errors -fs "http://$health/q/health/ready" >/dev/null
    if [[ $1 == native ]]; then
        [[ $(docker inspect --format '{{.Path}}' "$name") == /work/application ]]
        docker exec "$name" /bin/sh -ec 'test ! -e /migration && ! command -v java'
        docker exec "$name" /bin/sh -ec "$(sed -n 's/^HealthCmd=//p' deploy/measurement-reference-service.container)"
    else
        [[ $(docker inspect --format '{{.Path}}' "$name") == java ]]
        docker exec "$name" /bin/bash /deployments/ready.sh
    fi
    curl -fs "http://$api/api/v1/measurement-units/resolve?system=CORE&code=KG" \
        -H 'Process-Id: 12345678-1234-4abc-8def-123456789abc' -H 'User-Id: rollback-test' |
        grep -F '"preferredCoreCode":"KGM"'
    sql <tests/roles.sql
    [[ $(sql -c "SELECT DISTINCT installed_by FROM flyway_schema_history") == measurement_reference_migration ]]
    [[ $(sql -c "SELECT DISTINCT usename FROM pg_stat_activity WHERE datname=current_database()
        AND usename LIKE 'measurement%'") == measurement_reference_runtime ]]
    docker rm -f "$name" >/dev/null
}

trap 'docker logs "$name" 2>&1 | tail -30' ERR
FLYWAY_DB_PASSWORD="$DB_PASSWORD" reject_startup 'Distinct database logins and passwords required'
[[ $(sql -c "SELECT to_regclass('flyway_schema_history')") == "" ]]
smoke "$mode"
[[ $(sql -c "SELECT script FROM flyway_schema_history WHERE version='1'") == db/migration/B1__create_measurement_reference.sql ]]
reject_tampering
smoke candidate
sql -c 'SELECT * FROM flyway_schema_history ORDER BY installed_rank' >"$tmp/upgraded"
smoke "$mode"
sql -c 'SELECT * FROM flyway_schema_history ORDER BY installed_rank' >"$tmp/rollback"
cmp "$tmp/upgraded" "$tmp/rollback"
sql -c "SELECT to_regclass('smoke_kind_name')" | grep -Fx smoke_kind_name
