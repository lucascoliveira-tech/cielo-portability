#!/bin/sh
# Creates isolated databases and owners for the portability API and the Central mock.
# Runs only when the PostgreSQL data volume is first initialized.
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v portability_password="$PORTABILITY_DB_PASSWORD" \
  -v central_password="$CENTRAL_DB_PASSWORD" <<'SQL'
CREATE ROLE portability LOGIN PASSWORD :'portability_password';
CREATE DATABASE portability OWNER portability;
REVOKE ALL ON DATABASE portability FROM PUBLIC;

CREATE ROLE central LOGIN PASSWORD :'central_password';
CREATE DATABASE central OWNER central;
REVOKE ALL ON DATABASE central FROM PUBLIC;
SQL
