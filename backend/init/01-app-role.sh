#!/bin/sh
# The bootstrap POSTGRES_USER stays as the container admin; the application uses
# a dedicated least-privilege role that owns the database and schema so it can
# run migrations without being superuser or able to create databases/roles.
set -eu
: "${NEOLIST_APP_PASSWORD:?NEOLIST_APP_PASSWORD is required}"
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
CREATE ROLE neolist_app LOGIN PASSWORD '${NEOLIST_APP_PASSWORD}' NOSUPERUSER NOCREATEDB NOCREATEROLE;
ALTER DATABASE "${POSTGRES_DB}" OWNER TO neolist_app;
ALTER SCHEMA public OWNER TO neolist_app;
SQL
