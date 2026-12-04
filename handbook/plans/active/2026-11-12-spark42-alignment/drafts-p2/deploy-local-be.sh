#!/bin/bash
# Restart the port41 BE on this machine with the storage root the data lives in.
#
# `build.sh --be` regenerates output/be/conf/be.conf from the repo template, which has no
# storage_root_path; the BE then falls back to ${STARROCKS_HOME}/storage and starts with an
# empty storage (see progress-b5a.md 02:47: the 2026-11-16 09:50 restart loaded 44 tablets
# instead of 13187 and every older table went BAD). Run this after every BE rebuild:
#
#   sudo drafts-p2/deploy-local-be.sh
#
# BIN keeps the previous binary around so a rollback is a one-liner.
set -euo pipefail

PORT41=/home/app/workspaces/starrocks/sr-worktrees/port41
OUT=$PORT41/output/be
STORAGE=/tmp/sr41-be-storage
BIN=$OUT/lib/starrocks_be
export JAVA_HOME=${JAVA_HOME:-/usr/java/jdk-17.0.17}

[ -x "$BIN" ] || { echo "missing $BIN; run build.sh --be first" >&2; exit 1; }
[ -d "$STORAGE" ] || { echo "missing storage root $STORAGE" >&2; exit 1; }

cat > "$OUT/conf/be.conf" <<EOF
sys_log_level = INFO
be_port = 9060
be_http_port = 8040
heartbeat_service_port = 9050
brpc_port = 8060
starlet_port = 9070
storage_root_path = $STORAGE
EOF
echo "wrote $OUT/conf/be.conf (storage_root_path=$STORAGE)"

if pgrep -f "$BIN" > /dev/null; then
    echo "stopping the running BE"
    "$OUT/bin/stop_be.sh" || pkill -f "$BIN" || true
    for _ in $(seq 1 30); do pgrep -f "$BIN" > /dev/null || break; sleep 1; done
    pgrep -f "$BIN" > /dev/null && { echo "BE did not stop" >&2; exit 1; }
fi

"$OUT/bin/start_be.sh" --daemon
sleep 3
for _ in $(seq 1 90); do
    if mysql -h 127.0.0.1 -P 9030 -uroot -N -e 'select count(*) from information_schema.backends' > /dev/null 2>&1; then
        break
    fi
    sleep 2
done

echo "loaded tablets:"
grep "load tablet from meta finished" "$OUT/log/be.INFO" | tail -1
mysql -h 127.0.0.1 -P 9030 -uroot -N -e "show backends" | awk -F'\t' '{print "backend", $1, "alive", $9}'
