#!/bin/sh
# Creates one database and one unprivileged login per service.
#
# PostgreSQL runs this automatically when the data volume is empty. It is safe to
# run again, which is how a database is added to an existing volume:
#   docker compose up -d --wait
#   docker compose exec postgres /docker-entrypoint-initdb.d/01-create-service-databases.sh
set -eu

create_service_database() {
    DB_NAME="$1" DB_USER="$2" DB_PASSWORD="$3" \
        psql --quiet --set ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<'SQL'
\getenv db_name DB_NAME
\getenv db_user DB_USER
\getenv db_password DB_PASSWORD

SELECT format('CREATE ROLE %I', :'db_user')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'db_user') \gexec

ALTER ROLE :"db_user" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'db_password';

SELECT format('CREATE DATABASE %I OWNER %I', :'db_name', :'db_user')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = :'db_name') \gexec

-- By default every login may connect to every database.
REVOKE ALL ON DATABASE :"db_name" FROM PUBLIC;
SQL
    echo "Database '$1' is ready for '$2'"
}

create_service_database "$ACCOUNT_DB_NAME" "$ACCOUNT_DB_USER" "$ACCOUNT_DB_PASSWORD"
