#!/bin/bash
# Stage ddl, on hpdev: database $DB and the 24 tables of create.sql with SF100 bucket counts (ddl.py).
# Does nothing if the database already has 24 tables. Only this database is touched.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
n=$("${M[@]}" -e "select count(*) from information_schema.tables where table_schema='$DB'")
if [ "$n" = 24 ]; then echo "$DB already has 24 tables"; exit 0; fi
[ "$n" = 0 ] || { echo "STOP: $DB has $n tables (neither 0 nor 24)"; exit 4; }
"${M[@]}" -e "create database if not exists $DB"
python3 "$B/ddl.py" "$B/create.sql" > "$OUT/create-sf100.sql" || exit 4
"${M[@]}" -D $DB < "$OUT/create-sf100.sql" || { echo "STOP: create failed"; exit 4; }
echo "$DB: $("${M[@]}" -e "select count(*) from information_schema.tables where table_schema='$DB'") tables"
