#!/bin/bash
# Shared settings of the test/sql scripts. They run on dev03 (the sql-tester venv of batch 3 is here) against
# the hpdev cluster (hpdev-fe / hpdev-be, host network, one BE). The cases come from this working tree.
REPO=/home/app/workspaces/starrocks/sr-worktrees/merge41
PY=/home/app/workspaces/starrocks/sqltest-venv/bin/python3   # 2026-11-28:/tmp 下的旧环境被清理残缺,改到持久目录
HP=200.100.152.126
SQ=/tmp/r5b-merge-sql
CONF=$SQ/sr-sqltest-hpdev.conf
MY=(mysql -h "$HP" -P 9030 -uroot -N)
# batch 3's 17 native directories (the exclusions are by directory: no shared-data, external catalog,
# external load source or data cache directory is in the list), plus the two Spark directories of 5a/5b.
DIRS=(test_analyzer test_cast test_array test_array_fn test_agg test_agg_function test_datetime test_function
      test_join test_json test_cte test_complex_type_prune test_grouping_sets test_limit test_push_down_predicate
      test_olap_partition_scan_limit test_extract_range_predicate_from_scalar_apply
      test_spark_ansi_scan_pushdown test_spark_ansi_view_freeze test_spark_b11_temp_table test_spark_b7_fixes
      test_spark_b8_closure test_spark_b9_agg_pushdown test_spark_b9_rounding test_spark_collect
      test_spark_decimal_sum_avg test_spark_split_part)
# the branch artifacts the hpdev cluster must run (the 5b candidate of the 14-cell gate, progress 11-17 11:00)
BRANCH_FE_CORE=a925a70fde97a513   # merge1 (9c0ebc018b0)
BRANCH_BE=86d5e54f5a897416
BRANCH_STAGE=merge1
# run one case file or directory: sqlrun <-d target> <concurrency> <log>
sqlrun() { (cd "$REPO/test" && timeout -k 30 3600 "$PY" run.py -d "$1" --config "$CONF" -c "$2") > "$3" 2>&1; }
# FAIL/ERROR lines of a run.py log -> 'sql/<dir>/R/<file>:<case>' one per line
sqlfails() { grep -E '^(FAIL|ERROR): ' "$1" | sed -E 's/^(FAIL|ERROR): [0-9]+ *: //' | sort -u; }
sqlsum() { local ran st; ran=$(grep -oE '^Ran [0-9]+' "$1" | tail -1 | cut -d' ' -f2)
           st=$(grep -E '^(OK|FAILED)' "$1" | tail -1); echo "${ran:-0}	${st:-no-summary}"; }
