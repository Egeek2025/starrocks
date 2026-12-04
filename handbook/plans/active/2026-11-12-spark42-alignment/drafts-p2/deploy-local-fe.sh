#!/bin/bash
# Restart the port41 FE on this machine. `build.sh --fe` regenerates output/fe/conf/fe.conf from the repo
# template and drops meta_dir, so the metadata directory is written back before the FE starts (see
# progress-b5a.md 11:47: the FE came up with an empty meta once).
set -euo pipefail

OUT=/home/app/workspaces/starrocks/sr-worktrees/port41/output/fe
CONF=$OUT/conf/fe.conf
JDK=${JAVA_HOME:-/usr/java/jdk-17.0.17}

[ -x "$OUT/bin/start_fe.sh" ] || { echo "missing $OUT/bin/start_fe.sh" >&2; exit 1; }

if ! grep -q '^meta_dir' "$CONF"; then
    echo 'meta_dir = /tmp/sr41/meta' >> "$CONF"
    echo "wrote meta_dir into $CONF"
fi
grep -E '^meta_dir|^query_port' "$CONF"

sudo -n env JAVA_HOME="$JDK" "$OUT/bin/stop_fe.sh" || true
for _ in $(seq 1 30); do
    ss -ltn 2>/dev/null | grep -q ':9030 ' || break
    sleep 1
done

sudo -n env JAVA_HOME="$JDK" "$OUT/bin/start_fe.sh" --daemon
for _ in $(seq 1 120); do
    if mysql -h 127.0.0.1 -P 9030 -uroot -N -e 'select 1' > /dev/null 2>&1; then
        echo "FE_UP"
        exit 0
    fi
    sleep 2
done
echo "FE did not come up" >&2
exit 1
