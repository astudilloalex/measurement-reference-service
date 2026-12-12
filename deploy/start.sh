#!/bin/sh
set -eu

# Fail before changing the database if the two logins are not configured.
export DB_PASSWORD="${DB_PASSWORD:-${DATABASE_PASSWORD:-}}"
export FLYWAY_DB_PASSWORD="${FLYWAY_DB_PASSWORD:-${MIGRATION_PASSWORD:-}}"
: "${DB_PASSWORD:?Missing runtime password}" "${FLYWAY_DB_PASSWORD:?Missing migration password}"
if [ "$DB_PASSWORD" = "$FLYWAY_DB_PASSWORD" ]; then
    echo 'Database passwords must be distinct' >&2
    exit 1
fi

# Run the reviewed migration set to completion before opening either HTTP port.
(
    unset DB_PASSWORD DB_USERNAME DB_REACTIVE_URL DATABASE_PASSWORD DATABASE_URL MIGRATION_TARGET
    export MIGRATION_DIR=/migration/sql
    exec java -cp '/migration:/migration/lib/*' Migrate
)

unset DB_JDBC_URL FLYWAY_DB_USERNAME FLYWAY_DB_PASSWORD MIGRATION_URL MIGRATION_PASSWORD
unset MIGRATION_DIR MIGRATION_TARGET DB_MIGRATION_USERNAME DB_MIGRATION_PASSWORD
exec "$@"
