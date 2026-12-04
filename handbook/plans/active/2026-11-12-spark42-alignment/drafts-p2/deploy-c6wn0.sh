#!/bin/bash
# Deploy the current port41 build to the isolated performance host c6-wn0 and restart StarRocks.
#
#   usage: deploy-c6wn0.sh [--no-start]
#
# c6-wn0 has no build environment: it only receives the FE/BE distribution under
# /opt/cluster/starrocks and runs it with the JDK at /usr/java/jdk17.0.17.
# The FE meta dir and the BE storage dir are preserved across deployments.
set -euo pipefail

WT=${WT:-/home/app/workspaces/starrocks/sr-worktrees/port41}
REMOTE=${REMOTE:-c6-wn0}
DEST=${DEST:-/opt/cluster/starrocks}
BUNDLE=${BUNDLE:-/tmp/c6wn0-bundle}
JAVA_HOME_REMOTE=/usr/java/jdk17.0.17
START=1
[ "${1:-}" = "--no-start" ] && START=0

echo "== [$(date +%T)] 1/4 bundle the local build from $WT =="
rm -rf "$BUNDLE"
mkdir -p "$BUNDLE/fe" "$BUNDLE/be"
rsync -a --delete \
  --exclude 'log/' --exclude 'meta/' --exclude 'temp_dir/' --exclude 'bin/fe.pid' \
  "$WT/output/fe/" "$BUNDLE/fe/"
rsync -a --delete \
  --exclude 'log/' --exclude 'storage/' --exclude 'spill/' --exclude 'bin/be.pid' \
  --exclude 'lib/starrocks_be' --exclude 'lib/starrocks_be.debuginfo' \
  "$WT/output/be/" "$BUNDLE/be/"
strip -o "$BUNDLE/be/lib/starrocks_be.real" "$WT/output/be/lib/starrocks_be"
chmod +x "$BUNDLE/be/lib/starrocks_be.real" "$BUNDLE"/fe/bin/*.sh "$BUNDLE"/be/bin/*.sh

# glibc compatibility: the BE is linked on Ubuntu 22.04 (glibc 2.35) and the
# performance host runs Rocky Linux 9 (glibc 2.34), which lacks hypot@GLIBC_2.35.
# Ship the matching glibc runtime through the shared devstack (/usr/local/devstack
# is NFS-shared at the same path) and start the real binary through that loader.
GLIBC_DIR=/usr/local/devstack/sr-glibc235/lib
[ -x "$GLIBC_DIR/ld-linux-x86-64.so.2" ] || { echo "missing $GLIBC_DIR/ld-linux-x86-64.so.2"; exit 5; }
cat > "$BUNDLE/be/lib/starrocks_be" <<WRAP
#!/bin/sh
# Start the Ubuntu 22.04-linked backend with the glibc it was built against.
# \$LD_LIBRARY_PATH carries the path entries start_backend.sh exported (JAVA_HOME/lib/server etc.).
exec $GLIBC_DIR/ld-linux-x86-64.so.2 --library-path $GLIBC_DIR:$DEST/be/lib:$DEST/be/lib/jemalloc:\${LD_LIBRARY_PATH:-} \
    $DEST/be/lib/starrocks_be.real "\$@"
WRAP
chmod 755 "$BUNDLE/be/lib/starrocks_be"

# FE/BE config for the isolated host: loopback-free (the perf client connects from
# dev03 over the 192.168.168.0/24 network), meta and storage under DEST, and the
# BE webserver on 18040 because 8040 is taken by an unrelated service there.
cat > "$BUNDLE/fe/conf/fe.conf" <<EOF
LOG_DIR = \${STARROCKS_HOME}/log
DATE = "\$(date +%Y%m%d-%H%M%S)"
JAVA_OPTS="-Dlog4j2.formatMsgNoLookups=true -Xmx8192m -XX:+UseG1GC -Xlog:gc*:\${LOG_DIR}/fe.gc.log.\$DATE:time -XX:ErrorFile=\${LOG_DIR}/hs_err_pid%p.log -Djava.security.policy=\${STARROCKS_HOME}/conf/udf_security.policy"
sys_log_level = INFO
meta_dir = $DEST/fe/meta
http_port = 8030
rpc_port = 9020
query_port = 9030
edit_log_port = 9010
priority_networks = 192.168.168.0/24
EOF

cat > "$BUNDLE/be/conf/be.conf" <<EOF
sys_log_level = INFO
be_port = 9060
be_http_port = 18040
heartbeat_service_port = 9050
brpc_port = 8060
starlet_port = 9070
storage_root_path = $DEST/be/storage
priority_networks = 192.168.168.0/24
EOF

if [ "${1:-}" = "--dry-run" ]; then
  echo "== [$(date +%T)] DRY RUN: files rsync would delete on $REMOTE (data dirs must not appear) =="
  echo "-- fe --"
  rsync -a --dry-run --delete --exclude 'meta/' --exclude 'log/' --exclude 'temp_dir/' "$BUNDLE/fe/" "$REMOTE:$DEST/fe/" | grep '^deleting' || echo "(nothing)"
  echo "-- be --"
  rsync -a --dry-run --delete --exclude 'storage/' --exclude 'log/' --exclude 'spill/' "$BUNDLE/be/" "$REMOTE:$DEST/be/" | grep '^deleting' || echo "(nothing)"
  exit 0
fi

echo "== [$(date +%T)] 2/4 ship to $REMOTE:$DEST =="
ssh "$REMOTE" "mkdir -p $DEST/fe/meta $DEST/be/storage"
rsync -a --delete --exclude 'meta/' --exclude 'log/' --exclude 'temp_dir/' --info=progress2 "$BUNDLE/fe/" "$REMOTE:$DEST/fe/"
rsync -a --delete --exclude 'storage/' --exclude 'log/' --exclude 'spill/' --info=progress2 "$BUNDLE/be/" "$REMOTE:$DEST/be/"

echo "== [$(date +%T)] 3/4 restart StarRocks on $REMOTE =="
ssh "$REMOTE" "set -x
  cd $DEST
  # Stop by process identity rather than by pid file: a stale pid file made an earlier
  # deployment start a second FE that failed to bind 9030 while the old one kept serving.
  for p in \$(ps -eo pid,comm,args | awk '\$2==\"java\" && /com.starrocks.StarRocksFE/ {print \$1}'); do kill -9 \$p 2>/dev/null || true; done
  for p in \$(ps -eo pid,comm,args | awk '\$2==\"ld-linux-x86-64\" && /starrocks_be\\.real/ {print \$1}'); do kill -9 \$p 2>/dev/null || true; done
  for i in \$(seq 1 60); do
    n=\$(ps -eo pid,comm,args | awk '\$2==\"java\" && /com.starrocks.StarRocksFE/' | wc -l)
    m=\$(ps -eo pid,comm,args | awk '\$2==\"ld-linux-x86-64\" && /starrocks_be\\.real/' | wc -l)
    [ \$n -eq 0 ] && [ \$m -eq 0 ] && break
    sleep 2
  done
  n=\$(ps -eo pid,comm,args | awk '\$2==\"java\" && /com.starrocks.StarRocksFE/' | wc -l)
  m=\$(ps -eo pid,comm,args | awk '\$2==\"ld-linux-x86-64\" && /starrocks_be\\.real/' | wc -l)
  [ \$n -ne 0 ] || [ \$m -ne 0 ] && { echo STILL_RUNNING n=\$n m=\$m; exit 3; }
  rm -f fe/bin/fe.pid be/bin/be.pid
  JAVA_HOME=$JAVA_HOME_REMOTE be/bin/start_be.sh --daemon
  JAVA_HOME=$JAVA_HOME_REMOTE fe/bin/start_fe.sh --daemon
  sleep 2
  ls -la --time-style=+%F_%T fe/lib/fe-core-4.1.jar fe/lib/fe-grammar-spark-4.1.jar be/lib/starrocks_be.real
  sha256sum fe/lib/fe-core-4.1.jar fe/lib/fe-grammar-spark-4.1.jar be/lib/starrocks_be.real
"

echo "== [$(date +%T)] 4/4 wait for FE/BE from here =="
FE_UP=0
for i in $(seq 1 150); do
  mysql -h "$REMOTE" -P 9030 -uroot -N -e 'select 1' >/dev/null 2>&1 && { echo FE_UP; FE_UP=1; break; }
  sleep 2
done
if [ "$FE_UP" = 0 ]; then
  echo "FE DID NOT START; last log lines:"
  ssh "$REMOTE" "tail -30 $DEST/fe/log/fe.log 2>/dev/null; tail -20 $DEST/fe/log/fe.out 2>/dev/null"
  exit 4
fi
mysql -h "$REMOTE" -P 9030 -uroot -N -e "ALTER SYSTEM ADD BACKEND '192.168.168.157:9050'" 2>/dev/null || true
for i in $(seq 1 90); do
  alive=$(mysql -h "$REMOTE" -P 9030 -uroot -N -e 'show backends' 2>/dev/null | awk -F'\t' '{print $9}' | head -1)
  [ "$alive" = true ] && { echo BE_ALIVE; break; }
  sleep 2
done
mysql -h "$REMOTE" -P 9030 -uroot -e 'show backends' 2>/dev/null | cut -f1,2,7,9,20 | head -3
ssh "$REMOTE" "ps -eo pid,lstart,cmd | grep -E '[S]tarRocksFE|[s]tarrocks_be' | cut -c1-110"
echo "== done. query with: mysql -h $REMOTE -P 9030 -uroot =="
