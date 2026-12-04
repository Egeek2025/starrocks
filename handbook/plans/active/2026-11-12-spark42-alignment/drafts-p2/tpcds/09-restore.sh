#!/bin/bash
# Stage restore: put the BASELINE version back on the cluster (swap only if the files differ) and verify that every file under
# output/fe/lib and starrocks_be has the sha256 of the manifest taken from the cluster before anything was changed
# ($STAGE/$BASELINE/MANIFEST). Prints IDENTICAL, or STOP with exit 1.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
rm -f "$OUT"/.on
if ! diff <(cluster_manifest) "$STAGE/$BASELINE/MANIFEST" >/dev/null; then
    "$B/02-swap.sh" "$BASELINE" || stop "swap back to $BASELINE failed"
fi
diff <(cluster_manifest) "$STAGE/$BASELINE/MANIFEST" >/dev/null \
    && echo "IDENTICAL: all $(grep -c fe-lib $STAGE/$BASELINE/MANIFEST) fe/lib files and starrocks_be match the sha256 manifest of $BASELINE (${NAME[$BASELINE]}) taken before the run;" \
         "FE_CORE $(sha256sum $SRC/fe/lib/fe-core-4.1.jar | cut -c1-16) BE $(sha256sum $SRC/be/lib/starrocks_be | cut -c1-16)" \
    || { echo "STOP: the cluster files differ from $STAGE/$BASELINE/MANIFEST"; exit 1; }
"${M[@]}" -e 'select 1' >/dev/null 2>&1 && [ "$("${M[@]}" -e 'show backends' | awk -F'\t' '{print $9}')" = true ] && echo "cluster alive" || stop "cluster not answering"
