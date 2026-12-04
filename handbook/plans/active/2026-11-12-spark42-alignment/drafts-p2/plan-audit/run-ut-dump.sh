#!/bin/bash
# Re-runnable: dumps the three-session COSTS explain of the spark-sql-perf TPC-DS queries with the 1T mock
# statistics, inside the sr-port41-ut container. Usage: run-ut-dump.sh <out-subdir, e.g. ut-before>
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
WT=$(cd "$HERE/../../../../../.." && pwd)
REL=${HERE#$WT/}
OUT=${1:-ut}
SQLHOST=/home/app/workspaces/benchmark/spark_benchmark/spark-sql-perf/src/main/resources/tpcds_2_4
mkdir -p "$HERE/sql"
for f in "$SQLHOST"/q*.sql; do cp "$f" "$HERE/sql/"; done
DST=$WT/fe/fe-core/src/test/java/com/starrocks/sql/plan/SparkPlanAuditDump.java
cp "$HERE/SparkPlanAuditDump.java" "$DST"
trap 'rm -f "$DST"' EXIT
docker exec sr-port41-ut bash -c "cd /workspace/fe && mvn -o -q -pl fe-core -am test -Dcheckstyle.skip -Djacoco.skip=true \
  -Dtest=SparkPlanAuditDump -Dsurefire.failIfNoSpecifiedTests=false \
  -Dplan.audit.sql=/workspace/$REL/sql -Dplan.audit.out=/workspace/$REL/$OUT > /tmp/plan-audit-$OUT.log 2>&1; echo rc=\$?; \
  chown -R 1026:1026 /workspace/$REL /workspace/fe/fe-core/target 2>/dev/null || true"
