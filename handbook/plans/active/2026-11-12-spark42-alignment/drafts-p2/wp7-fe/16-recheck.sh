#!/bin/bash
# Step 7, on hpdev: every class in /tmp/r5b-final/fe/recheck-classes.txt, alone, on one side
# (run-fe-ut.sh --test <class>, -j 1, offline, same fork timeout). The two sides may run at the same time.
# Restartable: a class already in recheck.tsv is skipped. Writes <side>/recheck.tsv: class rc xml log.
. "$(dirname "$0")/lib.sh"
side_conf "$1"
L=/tmp/r5b-final/fe/recheck-classes.txt
[ -d "$OUT/reports-main" ] || { echo "STOP: run 15-report.py first (it saves the full-run reports)"; exit 4; }
[ -f "$L" ] || { echo "STOP: no $L"; exit 4; }
mkdir -p "$OUT/recheck"; touch "$OUT/recheck.tsv"
n=0; total=$(wc -l < "$L")
while read -r cls; do
    n=$((n+1)); [ -n "$cls" ] || continue
    grep -q "^$cls	" "$OUT/recheck.tsv" && continue
    src=$(find "$HTREE/fe" -path "*/src/test/java/$(echo "$cls" | tr . /).java" | head -1)
    if [ -z "$src" ]; then printf '%s\t-\t-\t-\n' "$cls" >> "$OUT/recheck.tsv"; echo "[$n/$total] absent on $SIDE: $cls"; continue; fi
    assert_idle
    log=$OUT/recheck/$cls.log
    find "$HTREE/fe" -path '*/surefire-reports/*' -name "TEST-$cls.xml" -delete
    in_fe 1800 "mvn -B -s $SETTINGS -Dmaven.test.failure.ignore=true -DforkedProcessTimeoutInSeconds=900" -j 1 --test "$cls" > "$log" 2>&1
    rc=$?
    x=$(find "$HTREE/fe" -path '*/surefire-reports/*' -name "TEST-$cls.xml" | head -1)
    if [ -n "$x" ]; then cp "$x" "$OUT/recheck/"; x=$OUT/recheck/$(basename "$x"); else x=-; fi
    printf '%s\t%s\t%s\t%s\n' "$cls" "$rc" "$x" "$log" >> "$OUT/recheck.tsv"
    echo "[$n/$total] rc=$rc $cls $(grep -E "Tests run: .* -- in $cls\$" "$log" | tail -1 | sed 's/.*Tests run/Tests run/')"
done < "$L"
echo "recheck $SIDE done: $(wc -l < "$OUT/recheck.tsv") lines"
