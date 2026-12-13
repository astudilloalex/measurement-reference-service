#!/usr/bin/env bash
# Exercise single-container startup and rollback on an isolated database.
set -Eeuo pipefail
cd "$(dirname "$0")/.."
mode=${1:-jvm}
case "$mode" in
    jvm) ./scripts/verify.sh verifyArtifact ;;
    native) test -x build/*-runner; ./scripts/verify.sh migrationDist ;;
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
echo 'CREATE INDEX smoke_kind_name ON quantity_kinds(name);' > "$tmp/V999__compatible_index.sql"
docker build -q -t "$name:candidate" -f - "$tmp" <<BUILD
FROM $name:$mode
COPY --chown=1001:1001 V999__compatible_index.sql /migration/sql/
BUILD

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
    local tag=$1
    shift
    docker run -d --name "$name" --network "$name" -p 127.0.0.1::8080 -p 127.0.0.1::9000 \
        --read-only --tmpfs /tmp --cap-drop=ALL --security-opt=no-new-privileges \
        --env-file deploy/measurement-reference-service.env.example -e DB_PASSWORD -e FLYWAY_DB_PASSWORD \
        -e QUARKUS_MANAGEMENT_HOST=0.0.0.0 "$@" "$name:$tag" >/dev/null
}

reject_tampering() {
    local baseline=B1__create_measurement_reference.sql
    echo '-- altered' > "$tmp/$baseline"
    chmod a+r "$tmp/$baseline"
    start "$mode" --mount "type=bind,source=$tmp/$baseline,target=/migration/sql/$baseline,readonly"
    local status
    status=$(timeout 45 docker wait "$name")
    test "$status" -ne 0
    docker logs "$name" 2>&1 | grep -F 'Baseline checksum mismatch'
    docker rm "$name" >/dev/null
}

smoke() {
    start "$1"
    local api health
    api=$(docker port "$name" 8080/tcp)
    health=$(docker port "$name" 9000/tcp)
    curl --retry 25 --retry-delay 1 --retry-connrefused --retry-all-errors -fs "http://$health/q/health/ready" >/dev/null
    docker exec "$name" /bin/bash /app/ready.sh
    docker exec "$name" cat /proc/1/environ | tr '\0' '\n' | cut -d= -f1 >"$tmp/names"
    grep -Fx DB_PASSWORD "$tmp/names"
    if grep -E '^(FLYWAY_|MIGRATION_|DB_JDBC_URL|DB_MIGRATION_)' "$tmp/names"; then exit 1; fi
    curl -fs "http://$api/api/v1/measurement-units/resolve?system=CORE&code=KG" \
        -H 'Process-Id: 12345678-1234-4abc-8def-123456789abc' -H 'User-Id: rollback-test' |
        grep -F '"preferredCoreCode":"KGM"'
    docker rm -f "$name" >/dev/null
}

trap 'docker logs "$name" 2>&1 | tail -30' ERR
reject_tampering
smoke "$mode"
smoke candidate
smoke "$mode"
docker exec "$name-db" psql -XAt -U postgres measurement_reference_service -c "SELECT to_regclass('smoke_kind_name')" |
    grep -Fx smoke_kind_name
