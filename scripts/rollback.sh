#!/usr/bin/env bash
# Exercise an application rollback while retaining a compatible schema upgrade.
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/verify.sh verifyArtifact
version=${POSTGRES_VERSION:-19}
[[ $version =~ ^(18|19)([.][0-9]+)?$ ]] || exit 2
name="measurement-$(openssl rand -hex 8)"
tmp=$(mktemp -d)
cleanup() {
    docker rm -f "$name-app" "$name-migrate" "$name-db" > /dev/null 2>&1 || true
    docker network rm "$name" >/dev/null 2>&1 || true
    docker image rm "$name:candidate" "$name:jvm" "$name:migrate" > /dev/null 2>&1 || true
    rm -rf "$tmp"
}
trap cleanup EXIT

docker build -q -t "$name:jvm" -f deploy/Containerfile.jvm .
docker build -q -t "$name:migrate" -f deploy/Containerfile.migrate .
# The first release has no older binary. Simulate an image upgrade with a JVM configuration change.
printf 'FROM %s:jvm\nENV JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=60\n' "$name" |
    docker build -q -t "$name:candidate" -
docker network create "$name" >/dev/null
docker run -d --name "$name-db" --network "$name" --network-alias measurement-db \
    -e POSTGRES_PASSWORD="$(openssl rand -hex 20)" "postgres:$version" >/dev/null
for i in {1..60}; do
    if docker exec "$name-db" pg_isready -h 127.0.0.1 -U postgres >/dev/null; then break; fi
    sleep 1
done
DB_PASSWORD=$(openssl rand -hex 16)
FLYWAY_DB_PASSWORD=$(openssl rand -hex 16)
export DB_PASSWORD FLYWAY_DB_PASSWORD
docker exec -i -e FLYWAY_DB_PASSWORD -e DB_PASSWORD "$name-db" psql -U postgres <deploy/provision.sql

migrate() {
    docker run --rm --name "$name-migrate" --network "$name" -e FLYWAY_DB_PASSWORD \
        -e DB_JDBC_URL=jdbc:postgresql://measurement-db:5432/measurement_reference_service "$@" "$name:migrate"
}

smoke() {
    docker run -d --name "$name-app" --network "$name" -p 127.0.0.1::8080 -p 127.0.0.1::9000 \
        -e DB_PASSWORD -e DB_REACTIVE_URL=postgresql://measurement-db:5432/measurement_reference_service \
        -e QUARKUS_MANAGEMENT_HOST=0.0.0.0 "$name:$1" >/dev/null
    local api health
    api=$(docker port "$name-app" 8080/tcp)
    health=$(docker port "$name-app" 9000/tcp)
    curl --retry 15 --retry-delay 1 --retry-connrefused --retry-all-errors -fs "http://$health/q/health/ready" >/dev/null
    curl -fs "http://$api/api/v1/measurement-units/resolve?system=CORE&code=KG" \
        -H 'Process-Id: 12345678-1234-4abc-8def-123456789abc' -H 'User-Id: rollback-test' |
        grep -F '"preferredCoreCode":"KGM"'
    docker rm -f "$name-app" >/dev/null
}

migrate
smoke jvm
cp -r build/migration/sql "$tmp/"
echo 'CREATE INDEX smoke_kind_name ON quantity_kinds(name);' > "$tmp/sql/V999__compatible_index.sql"
chmod -R a+rX "$tmp/sql"
migrate --mount "type=bind,source=$tmp/sql,target=/migration/sql,readonly"
unset FLYWAY_DB_PASSWORD
smoke candidate
smoke jvm
docker exec "$name-db" psql -XAt -U postgres measurement_reference_service -c "SELECT to_regclass('smoke_kind_name')" |
    grep -Fx smoke_kind_name
