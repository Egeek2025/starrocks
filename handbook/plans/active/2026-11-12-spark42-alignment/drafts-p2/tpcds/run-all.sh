#!/bin/bash
# Entry point of the TPC-DS comparison. usage: run-all.sh <stage>      (README.md)
#   stages in order: ship stage ddl data prep spark-ref native-ab spark-ab variants report restore;  all = every stage in order
# Run it on dev03 (ship runs there, every other stage is forwarded to hpdev through ssh) or on hpdev itself (not ship).
# Every stage can be rerun: finished work is skipped; an error prints STOP and exits non-zero. Parameters: config.sh only.
# Long stages (data, spark-ref, native-ab, spark-ab) take hours: on dev03 run the script with nohup, or start it on hpdev.
#   ship       dev03: queries, DDL, patches, manifests, scripts -> hpdev (refuses files > SHIP_LIMIT_MB)
#   stage      artifacts of every version in stage/<v>/ (FE build of source-built versions)
#   ddl        database and 24 tables (skipped when they exist)
#   data       generate -> transform -> load -> Parquet -> counts; skipped entirely when 03a-check-data.sh passes
#   prep       ANALYZE FULL (once per data set), query sets
#   spark-ref  real Spark runs for the results of every Spark dialect mode (one pass each)
#   native-ab  timing blocks (native; Spark modes too when COMBINE_AB=1)
#   spark-ab   Spark dialect timing blocks not covered by native-ab
#   variants   plan variants on BASELINE (accuracy option A): results vs the measured passes, gate DIFF = 0 in $OUT/variants.md
#   report     $OUT/report.md (always regenerated)
#   restore    cluster back on BASELINE, sha256 of every file checked against the manifest taken before the run
BIN=$(cd "$(dirname "$0")" && pwd)
. "$BIN/config.sh"
STAGES=(ship stage ddl data prep spark-ref native-ab spark-ab variants report restore)
st=${1:-}
[ -n "$st" ] || { sed -n '2,20p' "$0" | sed 's/^# \?//'; exit 2; }
if [ "$(hostname)" != "$HPDEV_HOSTNAME" ]; then          # dev03
    if [ "$st" = ship ]; then exec "$BIN/00-ship.sh"; fi
    if [ "$st" = all ]; then "$BIN/00-ship.sh" || exit $?; fi
    exec ssh "$HPDEV_SSH" "cd $W/bin && RUN_NAME=$RUN_NAME SCALE=$SCALE ./run-all.sh $st"
fi
. "$BIN/lib.sh"
set -uo pipefail
run() {   # run <stage>: the work of one stage; returns the exit code
    case $1 in
      ship) echo "ship runs on dev03 only"; return 0 ;;
      stage) "$B/01-stage.sh" ;;
      ddl) "$B/02-ddl.sh" ;;
      data) if "$B/03a-check-data.sh"; then echo "data: reused"; else
                for g in dims ss cs ws inv; do "$B/03-data.sh" $g || return $?; done; fi ;;
      prep) "$B/04-prep.sh" ;;
      spark-ref) local k; for k in $(for m in "${SPARK_MODES[@]}"; do echo "${MODE_REF[$m]}"; done | sort -u); do "$B/08-spark-ref.sh" $k || return $?; done ;;
      native-ab) "$B/06-ab.sh" native ;;
      spark-ab) "$B/06-ab.sh" spark ;;
      variants) "$B/10-variants.sh" ;;
      report) python3 "$B/07-report.py" ;;
      restore) "$B/09-restore.sh" ;;
      *) echo "unknown stage $1"; return 2 ;;
    esac
}
if [ "$st" = all ]; then
    for s in "${STAGES[@]}"; do
        [ "$s" = ship ] && continue
        [ "$s" = restore ] && continue
        echo "===== stage $s $(date '+%F %T')"
        run $s || { rc=$?; echo "STOP: stage $s failed (rc $rc); restoring the cluster to $BASELINE"; "$B/09-restore.sh"; exit $rc; }
    done
    echo "===== stage restore $(date '+%F %T')"; run restore; exit $?
fi
echo "===== stage $st $(date '+%F %T')"
run "$st" 2>&1 | tee -a "$OUT/stage-$st.log"
exit "${PIPESTATUS[0]}"
