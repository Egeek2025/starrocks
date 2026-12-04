#!/bin/bash
# Step 3, on hpdev: read-only checks. Expected last line: "result: PASS".
. "$(dirname "$0")/lib.sh"
BIN=$(cd "$(dirname "$0")" && pwd)
bad=0; ok() { echo "ok   $*"; }; no() { echo "FAIL $*"; bad=1; }
for s in branch base; do
    side_conf $s; echo "== $s ($C, $HTREE)"
    fe_busy && no "$C runs maven or surefire" || ok "$C idle"
    m=/tmp/r5b-final/fe/$s.manifest
    python3 "$BIN/manifest.py" "$HTREE" /tmp/r5b-final/fe/$s.list > "$OUT/manifest.now"
    n=$(diff "$m" "$OUT/manifest.now" | grep -c '^>' || true)
    [ "$n" = 0 ] && ok "tree = manifest ($(wc -l < "$m") paths)" || { no "tree differs from manifest in $n paths:"; diff "$m" "$OUT/manifest.now" | grep '^>' | head -10; }
    # a source file that is not in the manifest would still be compiled or run
    (cd "$HTREE" && find fe gensrc java-extensions -path '*/target' -prune -o -path '*/src/*' \( -type f -o -type l \) -print | sort) > "$OUT/src.now"
    extra=$(comm -13 /tmp/r5b-final/fe/$s.list "$OUT/src.now")
    [ -z "$extra" ] && ok "no extra source file" || { no "extra source files: $(echo "$extra" | wc -l)"; echo "$extra" | head -10; }
    r=$(find "$HTREE/fe" "$HTREE/gensrc" -user root 2>/dev/null | wc -l)
    [ "$r" = 0 ] && ok "no root-owned file under fe/ gensrc/" || no "$r root-owned files under fe/ gensrc/ (run ../wp7/00b-chown.sh)"
    out=$(docker exec "${AS_APP[@]}" "$C" bash -c "whoami; java -version 2>&1 | head -1; mvn -s $SETTINGS -v 2>&1 | grep 'Java version'; test -r $SETTINGS && echo settings-readable; \$STARROCKS_THIRDPARTY/installed/bin/thrift -version" 2>&1)
    echo "$out" | sed 's/^/     /'
    echo "$out" | grep -qx r5bapp && ok "1026 has a user entry" || no "1026 has no user entry (11-prep.sh)"
    echo "$out" | grep -q 'version "17\.' && ok "java 17" || no "java is not 17"
    echo "$out" | grep -q 'Java version: 17\.' && ok "maven runs on java 17" || no "maven is not on java 17"
    echo "$out" | grep -q settings-readable && ok "settings readable" || no "settings not readable (11-prep.sh)"
    echo "$out" | grep -q 'Thrift version' && ok "thrift" || no "no thrift in \$STARROCKS_THIRDPARTY"
done
avail=$(free -g | awk '/^Mem:/{print $7}')
[ "$avail" -ge 150 ] && ok "memory available ${avail}G (2 x 16 forks x 4G = 128G)" || no "memory available ${avail}G < 150G"
echo "load: $(uptime | sed 's/.*load average/load average/')"
[ $bad = 0 ] && echo "result: PASS" || echo "result: FAIL"
