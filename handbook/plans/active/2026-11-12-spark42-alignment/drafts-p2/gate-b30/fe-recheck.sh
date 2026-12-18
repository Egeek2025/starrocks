#!/bin/bash
# 门禁 A,FE 第 4 步,hpdev(来源 wp7-fe/16-recheck.sh;改动:离线 -o,路径换成 $GATE/fe)。
# Every class in $GATE/fe/recheck-classes.txt, alone, on one side
# (run-fe-ut.sh --test <class>, -j 1, offline, same fork timeout). The two sides may run at the same time.
# Restartable: a class already in recheck.tsv is skipped. Writes <side>/recheck.tsv: class rc xml log.
. "$(dirname "$0")/lib-hp.sh"
side_conf "$1"; assert_no_tpcds
OUT=$GATE/fe/$SIDE
L=$GATE/fe/recheck-classes.txt
[ -d "$OUT/reports-main" ] || { echo "STOP: run fe-report.py first (it saves the full-run reports)"; exit 4; }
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
    in_fe 1800 "mvn -B -o -s $SETTINGS -Dmaven.test.failure.ignore=true -DforkedProcessTimeoutInSeconds=$FE_FORK_TIMEOUT" -j 1 --test "$cls" > "$log" 2>&1
    rc=$?
    x=$(find "$HTREE/fe" -path '*/surefire-reports/*' -name "TEST-$cls.xml" | head -1)
    if [ -n "$x" ]; then cp "$x" "$OUT/recheck/"; x=$OUT/recheck/$(basename "$x"); else x=-; fi
    printf '%s\t%s\t%s\t%s\n' "$cls" "$rc" "$x" "$log" >> "$OUT/recheck.tsv"
    echo "[$n/$total] rc=$rc $cls $(grep -E "Tests run: .* -- in $cls\$" "$log" | tail -1 | sed 's/.*Tests run/Tests run/')"
done < "$L"
echo "recheck $SIDE done: $(wc -l < "$OUT/recheck.tsv") lines"
