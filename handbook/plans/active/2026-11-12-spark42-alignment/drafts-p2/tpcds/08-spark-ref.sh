#!/bin/bash
# Stage spark-ref (one reference), on hpdev: one pass of the Spark SQL TPC-DS queries in real Spark on the Parquet copy of
# the same data.  usage: 08-spark-ref.sh <key>   (key = a SPARK_HOME key of config.sh, e.g. 35 or 42; its spark.sql.ansi.enabled
# is SPARK_ANSI_CONF[key]).  Spark never runs while StarRocks is timed (assert_quiet). Skipped when status.tsv already has all
# 103 queries (remove $OUT/res/spark<key> to redo). Writes $OUT/res/spark<key>/{q*.tsv,status.tsv,spark.log}.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
k=$1; R=$OUT/res/spark$k
if [ -f "$R/status.tsv" ] && [ "$(wc -l < "$R/status.tsv")" = "$(ls "$W/squeries" | wc -l)" ]; then echo "spark$k: already done ($(grep -c $'\tok\t' "$R/status.tsv") ok)"; exit 0; fi
assert_quiet || exit 3
rm -rf "$R"; mkdir -p "$R"
PQDIR=$PQ QDIR=$W/squeries OUTDIR=$R ANSI=${SPARK_ANSI_CONF[$k]} QTIMEOUT=$QTIMEOUT spark_shell $k "$B/spark-ref.scala" "$R/spark.log"
grep -q ALL_DONE "$R/spark.log" || stop "spark run did not finish, see $R/spark.log"
echo "spark$k: $(grep -c $'\tok\t' $R/status.tsv) ok, $(grep -vc $'\tok\t' $R/status.tsv) errors of $(wc -l < $R/status.tsv)"
