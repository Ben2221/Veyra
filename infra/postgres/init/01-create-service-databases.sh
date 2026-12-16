#!/usr/bin/env bash
# Creates one database and one login role per service. Runs once, when the data
# volume is empty. No role can connect to another service's database, so
# database-per-service is enforced by PostgreSQL rather than by convention.
set -euo pipefail

create_service_database() {
  local service="$1" password="$2"

  if [[ -z "$password" ]]; then
    echo "Missing password for service database '$service'" >&2
    return 1
  fi

  # :"name" and :'name' make psql quote identifiers and literals safely.
  psql --username postgres --dbname postgres -v ON_ERROR_STOP=1 --quiet \
    -v role="veyra_${service}" -v db="veyra_${service}" -v password="$password" <<'SQL'
CREATE ROLE :"role" LOGIN PASSWORD :'password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE :"db" OWNER :"role";
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
SQL
  echo "Created database veyra_${service}"
}

create_service_database identity     "${IDENTITY_DB_PASSWORD:-}"
create_service_database catalog      "${CATALOG_DB_PASSWORD:-}"
create_service_database inventory    "${INVENTORY_DB_PASSWORD:-}"
create_service_database order        "${ORDER_DB_PASSWORD:-}"
create_service_database payment      "${PAYMENT_DB_PASSWORD:-}"
create_service_database fulfillment  "${FULFILLMENT_DB_PASSWORD:-}"
create_service_database notification "${NOTIFICATION_DB_PASSWORD:-}"
create_service_database analytics    "${ANALYTICS_DB_PASSWORD:-}"
