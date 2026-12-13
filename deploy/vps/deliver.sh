#!/usr/bin/env bash
# Only the production job supplies these credentials. Nothing is sourced from the env file.
set -euo pipefail
umask 077
: "${VPS_SSH_PRIVATE_KEY:?Missing SSH key}" "${VPS_SSH_KNOWN_HOSTS:?Missing verified host keys}"
[[ $VPS_USER =~ ^[a-zA-Z_][a-zA-Z0-9_.-]*$ && $VPS_HOST =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]*$ ]]
[[ $IMAGE_REFERENCE =~ ^ghcr\.io/astudilloalex/measurement-reference-service@sha256:[a-f0-9]{64}$ ]]
database=${POSTGRES_CONTAINER:-postgresql}
[[ $database =~ ^[a-zA-Z0-9][a-zA-Z0-9_.-]*$ ]]

tmp=$(mktemp -d "${RUNNER_TEMP:?}/measurement.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
printf '%s\n' "$VPS_SSH_PRIVATE_KEY" > "$tmp/id"
printf '%s\n' "$VPS_SSH_KNOWN_HOSTS" > "$tmp/known_hosts"
unset VPS_SSH_PRIVATE_KEY VPS_SSH_KNOWN_HOSTS
python3 -B deploy/vps/config.py "$tmp/measurement-reference-service.env"
unset DB_PASSWORD FLYWAY_DB_PASSWORD

# SSH stdin carries only the reviewed files. The two remote arguments are restricted above.
tar -cf - -C "$PWD/deploy" measurement-reference-service.container vps/{config.py,rollout.py,preflight.sql} \
    -C "$tmp" measurement-reference-service.env |
    ssh -T -F /dev/null -i "$tmp/id" -o BatchMode=yes -o IdentitiesOnly=yes -o ConnectTimeout=15 \
        -o StrictHostKeyChecking=yes -o GlobalKnownHostsFile=/dev/null -o "UserKnownHostsFile=$tmp/known_hosts" \
        "$VPS_USER@$VPS_HOST" "
            set -eu
            umask 077
            stage=\$(mktemp -d)
            trap 'rm -rf -- \"\$stage\"' EXIT
            cd \"\$stage\"
            tar -xf -
            python3 -B vps/rollout.py '$IMAGE_REFERENCE' '$database'
        "
