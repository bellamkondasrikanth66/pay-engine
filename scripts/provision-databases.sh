#!/bin/sh
# Starts PostgreSQL and creates any service database or login that is missing.
# Works for a new installation and for an existing volume, and keeps existing data.
set -eu
cd "$(dirname "$0")/.."

./scripts/init-env.sh
docker compose up -d --wait postgres
docker compose exec -T postgres /docker-entrypoint-initdb.d/01-create-service-databases.sh
