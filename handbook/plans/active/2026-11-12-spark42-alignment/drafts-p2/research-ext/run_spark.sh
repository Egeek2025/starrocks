#!/bin/bash
# usage: run_spark.sh <4.2|3.5> <true|false>
S=/tmp/claude-1026/-home-app-workspaces-onedata-platform/399cdc9b-651c-4f6a-8791-b0725adefe5e/scratchpad
if [ "$1" = 4.2 ]; then export JAVA_HOME=/usr/java/jdk-21.0.9; H=/opt/cluster/spark/oss-4.2.0; else export JAVA_HOME=/usr/java/jdk-17.0.17; H=/opt/cluster/spark/oss-3.5.2; fi
OUT=$S/res_$1_$2.txt; : > $OUT
while IFS='|' read -r id tbl pred; do
  sql="create temporary view t using parquet options (path 'file://$S/extb_data/t'); create temporary view tg using parquet options (path 'file://$S/extb_data/tg'); create temporary view tp using parquet options (path 'file://$S/extb_data/tp'); select count(*) from $tbl where $pred;"
  r=$($H/bin/spark-sql --master 'local[1]' --conf spark.sql.catalogImplementation=in-memory --conf spark.sql.ansi.enabled=$2 --conf spark.ui.enabled=false -e "$sql" 2>&1 | grep -v -E "^(Spark Web UI|Spark master|Time taken|WARNING|SLF4J)" | grep -E "^[0-9]+$|ERROR Executor" | head -2 | tr '\n' ' ' | cut -c1-200)
  echo "$id|$r" >> $OUT
done < $S/cases.txt
