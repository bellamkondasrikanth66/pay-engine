#!/bin/sh
# Creates the databases and unprivileged logins that each service needs.
#
# PostgreSQL runs this automatically when the data volume is empty. It never drops
# or replaces anything, so it is also safe to run on an existing volume:
#   ./scripts/provision-databases.sh
set -eu

run_sql() {
    psql --quiet --set ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres
}

# create_login <user> <password>
create_login() {
    DB_USER="$1" DB_PASSWORD="$2" run_sql <<'SQL'
\getenv db_user DB_USER
\getenv db_password DB_PASSWORD

SELECT format('CREATE ROLE %I', :'db_user')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'db_user') \gexec

ALTER ROLE :"db_user" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'db_password';
SQL
}

# create_database <name> <owner>
create_database() {
    DB_NAME="$1" DB_OWNER="$2" run_sql <<'SQL'
\getenv db_name DB_NAME
\getenv db_owner DB_OWNER

SELECT format('CREATE DATABASE %I OWNER %I', :'db_name', :'db_owner')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = :'db_name') \gexec

-- By default every login may connect to every database.
REVOKE ALL ON DATABASE :"db_name" FROM PUBLIC;
SQL
    echo "Database '$1' is ready"
}

# allow_connection <database> <user>
allow_connection() {
    DB_NAME="$1" DB_USER="$2" run_sql <<'SQL'
\getenv db_name DB_NAME
\getenv db_user DB_USER

GRANT CONNECT ON DATABASE :"db_name" TO :"db_user";
SQL
}

create_login "$ACCOUNT_DB_USER" "$ACCOUNT_DB_PASSWORD"
create_database "$ACCOUNT_DB_NAME" "$ACCOUNT_DB_USER"

# The ledger owner runs migrations. The service itself uses a second login that owns
# nothing and receives only the table privileges granted by the ledger's migrations.
create_login "$LEDGER_DB_OWNER_USER" "$LEDGER_DB_OWNER_PASSWORD"
create_login "$LEDGER_DB_USER" "$LEDGER_DB_PASSWORD"
create_database "$LEDGER_DB_NAME" "$LEDGER_DB_OWNER_USER"
allow_connection "$LEDGER_DB_NAME" "$LEDGER_DB_USER"

# The payment, notification, fraud and reconciliation services follow the same pattern.
create_login "$PAYMENT_DB_OWNER_USER" "$PAYMENT_DB_OWNER_PASSWORD"
create_login "$PAYMENT_DB_USER" "$PAYMENT_DB_PASSWORD"
create_database "$PAYMENT_DB_NAME" "$PAYMENT_DB_OWNER_USER"
allow_connection "$PAYMENT_DB_NAME" "$PAYMENT_DB_USER"

create_login "$NOTIFICATION_DB_OWNER_USER" "$NOTIFICATION_DB_OWNER_PASSWORD"
create_login "$NOTIFICATION_DB_USER" "$NOTIFICATION_DB_PASSWORD"
create_database "$NOTIFICATION_DB_NAME" "$NOTIFICATION_DB_OWNER_USER"
allow_connection "$NOTIFICATION_DB_NAME" "$NOTIFICATION_DB_USER"

create_login "$FRAUD_DB_OWNER_USER" "$FRAUD_DB_OWNER_PASSWORD"
create_login "$FRAUD_DB_USER" "$FRAUD_DB_PASSWORD"
create_database "$FRAUD_DB_NAME" "$FRAUD_DB_OWNER_USER"
allow_connection "$FRAUD_DB_NAME" "$FRAUD_DB_USER"

create_login "$RECONCILIATION_DB_OWNER_USER" "$RECONCILIATION_DB_OWNER_PASSWORD"
create_login "$RECONCILIATION_DB_USER" "$RECONCILIATION_DB_PASSWORD"
create_database "$RECONCILIATION_DB_NAME" "$RECONCILIATION_DB_OWNER_USER"
allow_connection "$RECONCILIATION_DB_NAME" "$RECONCILIATION_DB_USER"
