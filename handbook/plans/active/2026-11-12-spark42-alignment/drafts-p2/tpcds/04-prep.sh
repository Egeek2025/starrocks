#!/bin/bash
# Stage prep, on hpdev: ANALYZE FULL on the 24 tables (once per data set) and the Spark SQL query set $W/squeries (103 files).
. "$(dirname "$0")/lib.sh"
set -uo pipefail
mkdir -p "$W/squeries"
for f in "$SQLQ"/q*.sql; do cp "$f" "$W/squeries/"; done        # q*.sql only: ss_max*.sql are not TPC-DS queries
echo "spark queries: $(ls $W/squeries | wc -l) (expected 103), native: $(ls $B/queries | wc -l)"
[ "$(ls $W/squeries | wc -l)" = 103 ] || exit 4
if [ ! -f "$DATA/analyze.done" ]; then
    for t in $(cut -f1 "$B/expected-rows-sf$SCALE.tsv"); do
        "${M[@]}" -D $DB -e "analyze full table $t with sync mode" > /dev/null || { echo "STOP: analyze $t"; exit 5; }
        echo "analyzed $t"
    done
    touch "$DATA/analyze.done"
fi
echo done
