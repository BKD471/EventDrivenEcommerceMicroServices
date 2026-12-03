#!/bin/sh
set -eu
: "${MIGRATION_SERVICE:?Set MIGRATION_SERVICE to order, payment or product}"
: "${DB_HOST:?DB_HOST is required}"
: "${DB_NAME:?DB_NAME is required}"
: "${DB_USERNAME:?DB_USERNAME is required}"
: "${DB_PASSWORD:?DB_PASSWORD is required}"
case "$MIGRATION_SERVICE" in order|payment|product) ;; *) echo 'Invalid migration service' >&2; exit 2 ;; esac
export FLYWAY_URL="jdbc:postgresql://${DB_HOST}:${DB_PORT:-5432}/${DB_NAME}?sslmode=${DB_SSL_MODE:-require}"
export FLYWAY_USER="$DB_USERNAME"
export FLYWAY_PASSWORD="$DB_PASSWORD"
export FLYWAY_LOCATIONS="filesystem:/flyway/sql/$MIGRATION_SERVICE,filesystem:/flyway/sql/shared"
export FLYWAY_TABLE=ecommerce_k8s_schema_history
export FLYWAY_BASELINE_ON_MIGRATE=false
export FLYWAY_CLEAN_DISABLED=true
export FLYWAY_CONNECT_RETRIES=20
export FLYWAY_VALIDATE_MIGRATION_NAMING=true
# Automatic baseline and repair are deliberately absent. Adoption of existing databases is manual.
exec /flyway/flyway migrate
