#!/bin/sh
# Runs once, on first initialisation of the PostgreSQL data directory.
# Also reused verbatim by the backend's Testcontainers integration tests.
#
# Role model:
#   payroll_owner  owns the `payroll` database + schema; used ONLY by Flyway migrations.
#   payroll_app    runtime API user; not an owner, so Row-Level Security applies to it.
#                  NOBYPASSRLS; DML grants are issued by the Flyway migrations.
#   keycloak       owns the separate `keycloak` database.
set -eu

: "${PAYROLL_OWNER_DB_USER:=payroll_owner}"
: "${PAYROLL_APP_DB_USER:=payroll_app}"
: "${PAYROLL_OWNER_DB_PASSWORD:?PAYROLL_OWNER_DB_PASSWORD is required}"
: "${PAYROLL_APP_DB_PASSWORD:?PAYROLL_APP_DB_PASSWORD is required}"
: "${KEYCLOAK_DB_PASSWORD:=}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  -v owner_user="$PAYROLL_OWNER_DB_USER" -v owner_pw="$PAYROLL_OWNER_DB_PASSWORD" \
  -v app_user="$PAYROLL_APP_DB_USER" -v app_pw="$PAYROLL_APP_DB_PASSWORD" <<'EOSQL'
CREATE ROLE :"owner_user" LOGIN PASSWORD :'owner_pw'
  NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
CREATE ROLE :"app_user" LOGIN PASSWORD :'app_pw'
  NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
  CONNECTION LIMIT 50;

CREATE DATABASE payroll OWNER :"owner_user" ENCODING 'UTF8' TEMPLATE template0;
REVOKE ALL ON DATABASE payroll FROM PUBLIC;
GRANT CONNECT ON DATABASE payroll TO :"app_user";
EOSQL

# The PUBLIC schema in the payroll database must not be writable/usable by the app user.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname payroll <<'EOSQL'
REVOKE ALL ON SCHEMA public FROM PUBLIC;
EOSQL

if [ -n "$KEYCLOAK_DB_PASSWORD" ]; then
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    -v kc_pw="$KEYCLOAK_DB_PASSWORD" <<'EOSQL'
CREATE ROLE keycloak LOGIN PASSWORD :'kc_pw' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE keycloak OWNER keycloak ENCODING 'UTF8' TEMPLATE template0;
REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
EOSQL
fi

echo "payroll + keycloak roles/databases initialised"
