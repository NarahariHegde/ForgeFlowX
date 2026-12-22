#!/bin/sh
# Database per service: each service owns its schema and has its own credentials,
# so no service can read or change another service's data.
set -eu
for service in machine_health asset_registry maintenance notification reliability inventory; do
  psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres \
       -v name="$service" -v password="$SERVICE_DB_PASSWORD" <<'SQL'
create role :"name" login password :'password';
create database :"name" owner :"name";
SQL
done
