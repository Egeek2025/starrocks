#!/bin/bash
# Is the data set already complete? Exit 0 only if, for every table of bin/expected-rows-sf<SCALE>.tsv, the StarRocks row count
# in $DB, the Parquet row count recorded when it was written (state $DATA/pq-counts.tsv) and the expected count are equal and the
# Parquet directory has its _SUCCESS file. Used by run-all.sh data to reuse the data of an earlier run.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
ef=$B/expected-rows-sf$SCALE.tsv; [ -f "$ef" ] || { echo "no $ef"; exit 1; }
bad=0
while IFS=$'\t' read -r t exp; do
    sr=$("${M[@]}" -e "select count(*) from $DB.$t" 2>/dev/null || echo -)
    pq=$(awk -F'\t' -v t=$t '$1==t{n=$2} END{print n}' "$DATA/pq-counts.tsv" 2>/dev/null)
    [ -f "$PQ/$t/_SUCCESS" ] || pq="$pq(no _SUCCESS)"
    if [ "$sr" = "$exp" ] && [ "$pq" = "$exp" ]; then :; else echo "$t: expected $exp, starrocks $sr, parquet $pq"; bad=1; fi
done < "$ef"
[ $bad = 0 ] && echo "data complete: all $(wc -l < "$ef") tables of scale $SCALE match in StarRocks and Parquet"
exit $bad
