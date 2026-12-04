#!/bin/bash
# Re-runnable: EXPLAIN COSTS of the spark-sql-perf TPC-DS queries (no ss_max*) on the local SF1 tpcds_t in three
# sessions: native, Spark 3.5 LEGACY (ansi off), Spark 4.2 ANSI (ansi on). EXPLAIN only, nothing is executed.
# Usage: run-sf1-explain.sh <out-subdir, default sf1>
set -uo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=$HERE/${1:-sf1}
SQLDIR=/home/app/workspaces/benchmark/spark_benchmark/spark-sql-perf/src/main/resources/tpcds_2_4
MYSQL="mysql -h127.0.0.1 -P9030 -uroot tpcds_t --batch --raw --skip-column-names"
declare -A PRE=(
  [native]="set sql_dialect='StarRocks';"
  [legacy]="set sql_dialect='spark'; set spark_version='3.5'; set spark_ansi_enabled='false';"
  [ansi]="set sql_dialect='spark'; set spark_version='4.2'; set spark_ansi_enabled='true';"
)
for m in native legacy ansi; do mkdir -p "$OUT/$m"; done
for f in "$SQLDIR"/q*.sql; do
  q=$(basename "$f" .sql)
  sql=$(grep -v '^--' "$f" | sed -e 's/;[[:space:]]*$//')
  for m in native legacy ansi; do
    # the Spark grammar spells it EXPLAIN COST; EXPLAIN COSTS is not Spark syntax and falls back to the native
    # parser (a native plan), see audit-plan-impact.md
    kw=$([ "$m" = native ] && echo costs || echo cost)
    printf '%s\nexplain %s %s;\n' "${PRE[$m]}" "$kw" "$sql" | $MYSQL > "$OUT/$m/$q.txt" 2>&1
  done
done
echo done "$OUT"
