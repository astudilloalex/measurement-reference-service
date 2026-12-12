#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/library.sh
if [[ ${1:-} == native ]]; then exec scripts/native.sh; fi
if [[ ${1:-} == postgres ]]; then exec scripts/postgres.sh; fi
if (( !$# )); then set -- check quarkusBuild; fi
exec ./gradlew "$@"
