#!/bin/bash
# Shared helpers of the TPC-DS comparison (README.md). Parameters are in config.sh, nothing is hard-coded here.
_here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$_here/config.sh"
B=$_here                                         # the scripts (hpdev: $W/bin)
M=("$MYSQL_BIN" -h "$HP" -P 9030 -uroot -N --batch)
OUT=$W/$RUN_NAME; mkdir -p "$OUT"                # results of this run
STAGE=$W/stage                                   # artifacts of the versions
RAW=$W/raw; PQ=$W/parquet                        # transient dsdgen text; Parquet copy of the data
DATA=$W/out/data; mkdir -p "$DATA"               # data state (markers, counts): independent of RUN_NAME
SCONF=$W/sparkconf; mkdir -p "$SCONF"            # empty SPARK_CONF_DIR: no Ranger, no hive-site
STG=$OUT/stages; mkdir -p "$STG"                 # run-all.sh stage markers
# environment for the python helpers
export W OUT DB HP MYSQL_BIN RUN_NAME QUERY_TIMEOUT NUM_TOL GATE_RATIO FLAG_RATIO FLAG_GAP_S SCALE B
export VERSIONS_STR="${VERSIONS[*]}" BASELINE ORDER_STR="${ORDER[*]}" MODES_STR="${SPARK_MODES[*]}" SPARK_DIALECT_STR="${SPARK_DIALECT_VERSIONS[*]}"
for v in "${VERSIONS[@]}"; do export "NAME_$v=${NAME[$v]}" "COMMIT_$v=${COMMIT[$v]}"; done
export VARIANTS_STR="${VARIANTS[*]}"; for v in "${VARIANTS[@]}"; do export "VSET_$v=${VARIANT_SET[$v]}"; done
for m in "${SPARK_MODES[@]}"; do
    export "PRE_$m=set sql_dialect='spark'; set spark_version='${MODE_SPARK_VERSION[$m]}'; set spark_ansi_enabled=${MODE_ANSI[$m]}; "
    export "REF_$m=${MODE_REF[$m]}" "REFLABEL_$m=${SPARK_LABEL[${MODE_REF[$m]}]}"
done
stop() { echo "STOP: $*"; exit "${STOP_RC:-4}"; }
# modes run on a version: native, plus the Spark dialect modes when the version has the dialect
modes_of() {
    local v=$1 m d; echo -n "native"
    for d in "${SPARK_DIALECT_VERSIONS[@]}"; do [ "$d" = "$v" ] && for m in "${SPARK_MODES[@]}"; do echo -n " $m"; done; done
    echo
}
# spark_shell <35|42> <script.scala> <log> [cores mem shuffle]: local-mode spark-shell, empty conf dir, no input.
spark_shell() {
    local k=$1 scala=$2 log=$3 cores=${4:-$SPARK_LOCAL_CORES} mem=${5:-$SPARK_MEM} shuf=${6:-$SPARK_SHUF}
    mkdir -p "$W/sparkwork/$k"
    (cd "$W/sparkwork/$k" && JAVA_HOME=${SPARK_JDK[$k]} SPARK_CONF_DIR=$SCONF SPARK_LOCAL_DIRS=$W/sparkwork/$k/tmp \
        "${SPARK_HOME[$k]}/bin/spark-shell" --master "local[$cores]" --driver-memory "$mem" \
        --conf spark.ui.enabled=false --conf spark.sql.shuffle.partitions=$shuf --conf spark.driver.maxResultSize=8g \
        -i "$scala" < /dev/null) > "$log" 2>&1
}
# idle check: the comparison must not share hpdev with builds, tests or Spark
assert_quiet() {
    local busy; busy=$(ps -eo pid,etime,args | grep -E 'starrocks_test|surefire|classworlds|run-be-ut|run-fe-ut|build\.sh|spark-shell|SparkSubmit' | grep -v grep)
    [ -z "$busy" ] || { echo "STOP: other load on hpdev:"; echo "$busy"; exit 3; }
    local idle; idle=$(vmstat 5 2 | tail -1 | awk '{print $15}')
    [ "$idle" -ge "$IDLE_MIN" ] || { echo "STOP: cpu idle $idle% < $IDLE_MIN%"; exit 3; }
    echo "idle $idle%"
}
# fingerprint of what the cluster runs: sha256 of every file in output/fe/lib and of starrocks_be, same format as a stage MANIFEST
cluster_manifest() {
    (cd "$SRC" && find fe/lib -type f | sort | sed 's#^fe/lib#fe-lib#' | while read -r f; do echo "$(sha256sum "$SRC/fe/lib/${f#fe-lib/}" | cut -d' ' -f1)  $f"; done
     echo "$(sha256sum "$SRC/be/lib/starrocks_be" | cut -d' ' -f1)  starrocks_be")
}
