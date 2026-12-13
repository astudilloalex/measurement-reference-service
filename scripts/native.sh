#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
builder=quay.io/quarkus/ubi9-quarkus-mandrel-builder-image:jdk-25@sha256:46e5525873892ed20ac0793cfec299aff76b0f6e26bad4232ce22133025babf8
./gradlew --no-daemon --max-workers=2 migrationDist quarkusBuild \
    -Dquarkus.native.enabled=true -Dquarkus.package.jar.enabled=false \
    -Dquarkus.native.march=compatibility \
    -Dquarkus.native.container-build=true -Dquarkus.native.builder-image="$builder" \
    -Dquarkus.native.native-image-xmx="${NATIVE_XMX:-5g}" \
    -Dquarkus.native.additional-build-args=--parallelism=2
test -x build/*-runner
NATIVE_SMOKE=true ./scripts/verify.sh postgres
if [[ ${NATIVE_RELEASE:-false} == true ]]; then
    image=measurement-reference-service:ci
    docker build --platform linux/amd64 -f deploy/Containerfile.native -t "$image" \
        --label "org.opencontainers.image.source=https://github.com/astudilloalex/measurement-reference-service" \
        --label "org.opencontainers.image.revision=${GITHUB_SHA:?}" .
    for version in 18 19; do
        POSTGRES_VERSION=$version ./scripts/rollback.sh native "$image"
    done
else
    ./scripts/rollback.sh native
fi
