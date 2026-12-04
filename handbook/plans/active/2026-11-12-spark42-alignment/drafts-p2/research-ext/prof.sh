#!/bin/bash
# on hpdev: prof.sh "<where>" ; prints lazy/dict counters
M="/usr/local/devstack/bin/mysql -h $(hostname -I | awk '{print $1}') -P 9030 -uroot -N"
QID=$($M -e "set sql_dialect='spark'; set spark_version='4.2'; set spark_ansi_enabled=true; set enable_profile=true; set pipeline_profile_level=1; select count(*) from extb_ice.db1.$2 where $1; select last_query_id();" 2>&1 | tail -1)
sleep 4
$M -e "select get_query_profile('$QID')" 2>&1 | grep -E "ParquetLazy|Dict|dict|RawRowsRead|RowsRead|ScanRanges|GroupFilter|RowGroups|PredFilter|ExprFilter" | sed 's/^ *//' | head -14
