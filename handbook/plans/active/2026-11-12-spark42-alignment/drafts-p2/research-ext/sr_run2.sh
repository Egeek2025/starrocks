#!/bin/bash
# usage (on hpdev): sr_run2.sh <version> <ansi> <cases.txt> <mode: files|ice>
V=$1; A=$2; C=$3; MODE=$4
M="/usr/local/devstack/bin/mysql -h $(hostname -I | awk '{print $1}') -P 9030 -uroot -N"
while IFS='|' read -r id tbl pred; do
  if [ "$MODE" = files ]; then T="files('path'='file:///tmp/extb_data/$tbl/*.parquet','format'='parquet')"; else T="extb_ice.db1.$tbl"; fi
  r=$($M -e "set sql_dialect='spark'; set spark_version='$V'; set spark_ansi_enabled=$A; select count(*) from $T where $pred;" 2>&1 | grep -v UOS | cut -c1-170 | tr '\n' ' ')
  echo "$id|$r"
done < $C
