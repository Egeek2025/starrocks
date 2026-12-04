#!/bin/bash
# usage: 02-swap.sh <version>  -- put that version on the hpdev cluster (FE lib directory and BE binary together) and restart
# the cluster containers with docker restart: nothing is removed or created. The output files are root-owned, so the copy
# runs in a throw-away root container (docker run --rm); the BE binary is copied to a new name and renamed over the old one,
# because the running BE keeps the old file open ("Text file busy"). Checks the copied files against the stage MANIFEST, waits until the
# FE answers and the BE is alive, prints loaded shas and process start times.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
v=$1; S=$STAGE/$v
[ -f "$S/MANIFEST" ] || stop "no $S/MANIFEST (stage stage)"
docker run --rm -v "$SRC:/o" -v "$S:/s:ro" "$IMG" bash -c \
    'rm -rf /o/fe/lib && cp -a /s/fe-lib /o/fe/lib && cp /s/starrocks_be /o/be/lib/starrocks_be.new && chmod 755 /o/be/lib/starrocks_be.new && mv -f /o/be/lib/starrocks_be.new /o/be/lib/starrocks_be' \
    || stop "copy failed"
diff <(cluster_manifest) "$S/MANIFEST" >/dev/null || stop "the cluster files differ from $S/MANIFEST"
docker restart $CLUSTER_CONTAINERS >/dev/null
for i in $(seq 1 150); do "${M[@]}" -e 'select 1' >/dev/null 2>&1 && break; sleep 2; done
for i in $(seq 1 150); do [ "$("${M[@]}" -e 'show backends' 2>/dev/null | awk -F'\t' '{print $9}')" = true ] && break; sleep 2; done
echo "on $v (${NAME[$v]:-$v}): FE_CORE $(sha256sum $SRC/fe/lib/fe-core-4.1.jar | cut -c1-16) BE $(sha256sum $SRC/be/lib/starrocks_be | cut -c1-16) BE_ALIVE $("${M[@]}" -e 'show backends' | awk -F'\t' '{print $9}')"
ps -eo lstart,args | grep -E '[s]tarrocks_be$|[S]tarRocksFE' | cut -c1-60 | sed 's/^/PROC /'
echo "$(date '+%F %T') $v" >> "$OUT/swaps.log"
