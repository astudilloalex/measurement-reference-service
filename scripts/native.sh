#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
builder=quay.io/quarkus/ubi9-quarkus-mandrel-builder-image:jdk-25@sha256:46e5525873892ed20ac0793cfec299aff76b0f6e26bad4232ce22133025babf8
./gradlew --no-daemon --max-workers=2 migrationDist quarkusBuild \
    -Dquarkus.native.enabled=true -Dquarkus.package.jar.enabled=false \
    -Dquarkus.native.container-build=true -Dquarkus.native.builder-image="$builder" \
    -Dquarkus.native.native-image-xmx="${NATIVE_XMX:-5g}" \
    -Dquarkus.native.additional-build-args=--parallelism=2
test -x build/*-runner
NATIVE_SMOKE=true ./scripts/verify.sh postgres
./scripts/rollback.sh native
