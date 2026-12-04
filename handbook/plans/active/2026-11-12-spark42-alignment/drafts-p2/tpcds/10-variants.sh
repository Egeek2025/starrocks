#!/bin/bash
# Stage variants, on hpdev (accuracy option A): the 103 statements of every mode of BASELINE once per plan variant (VARIANTS,
# VARIANT_SET in config.sh), results in out/res/<mode>/<BASELINE>/var-<variant>/. No timing: assert_quiet is not needed, but
# the cluster must be on BASELINE (swapped when it is not). Restartable: $OUT/done/<mode>.<BASELINE>.var-<variant> is skipped.
. "$(dirname "$0")/lib.sh"
set -uo pipefail
mkdir -p "$OUT/done"
cur=""; [ -f "$OUT/.on" ] && cur=$(cat "$OUT/.on")
if [ "$cur" != "$BASELINE" ]; then "$B/02-swap.sh" "$BASELINE" || stop "swap to $BASELINE failed"; echo "$BASELINE" > "$OUT/.on"; fi
for var in "${VARIANTS[@]}"; do
    for m in $(modes_of "$BASELINE"); do
        d="$OUT/done/$m.$BASELINE.var-$var"; [ -f "$d" ] && continue
        if [ -n "${DRY:-}" ]; then echo "DRY: $m var-$var: ${VARIANT_SET[$var]}"; continue; fi
        EXTRA_SET="${VARIANT_SET[$var]}" python3 "$B/05-run.py" "$BASELINE" "var-$var" "$m" || exit 5
        touch "$d"
    done
    echo "variant $var done $(date '+%F %T')"
done
python3 "$B/11-variant-report.py"
