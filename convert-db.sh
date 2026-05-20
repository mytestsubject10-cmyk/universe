#!/usr/bin/env bash
# ====================================================================
#  convert-db.sh  --  turns project.sql (PG18 binary dump) into
#  railway_schema.sql (plain SQL that Railway can load).
#  Run with:  bash convert-db.sh
# ====================================================================
set -euo pipefail
cd "$(dirname "$0")"

echo
echo "=== UniVerse database converter ==="
echo "Looking for PostgreSQL 18's pg_restore..."

PGR=""
if command -v pg_restore >/dev/null 2>&1; then
  PGR="pg_restore"
else
  # Common install locations (Postgres.app on Mac, Homebrew, Linux pkgs)
  for c in \
    /Applications/Postgres.app/Contents/Versions/18/bin/pg_restore \
    /opt/homebrew/opt/postgresql@18/bin/pg_restore \
    /usr/local/opt/postgresql@18/bin/pg_restore \
    /usr/lib/postgresql/18/bin/pg_restore ; do
    if [ -x "$c" ]; then PGR="$c"; break; fi
  done
fi

if [ -z "$PGR" ]; then
  echo
  echo "ERROR: Could not find pg_restore. Install PostgreSQL 18, then add its"
  echo "       bin folder to PATH or edit this script with the full path."
  exit 1
fi

echo "Found: $PGR"
echo "Converting project.sql -> railway_schema.sql ..."
"$PGR" --no-owner --no-privileges --no-acl -f railway_schema.sql project.sql

echo
echo "SUCCESS. Created railway_schema.sql"
echo "Quick check:"
grep -q "CREATE SCHEMA uni_sys" railway_schema.sql \
  && echo "  [ok] schema present" \
  || echo "  [warn] CREATE SCHEMA uni_sys not found - inspect the file"
if grep -q "CREATE DATABASE" railway_schema.sql; then
  echo "  [warn] CREATE DATABASE found - delete that line before loading"
else
  echo "  [ok] no CREATE DATABASE line"
fi
echo
echo "Now load railway_schema.sql into Railway (Step 4 in DEPLOYMENT_GUIDE.md)."
