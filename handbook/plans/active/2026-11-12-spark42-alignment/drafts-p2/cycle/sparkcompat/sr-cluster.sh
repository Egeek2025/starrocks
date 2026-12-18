#!/bin/bash
# 对照容器(sr-sparkcompat-35/-42)里的单 FE + 单 BE。由 cycle.sh 经 docker exec -i ... bash -s 送进容器执行,以 app(1026)身份。
#   sr-cluster.sh install   停掉本容器集群，从 /workspace/output(hpdev 共享集群当前的构建)拷 FE/BE(不含 meta、log、storage、spill),
#                           写配置，清空元数据与数据，启动并加 BE,等到可用
#   sr-cluster.sh start|stop|status
# 与共享集群一致的设置：时区 Etc/UTC(共享 FE 的 system_time_zone)、FE -Xmx8192m;单 BE,所以 default_replication_num=1。
set -uo pipefail
SR=/sr; OUT=/workspace/output; JH=/usr/java/jdk-17.0.17
BE_MEM=${BE_MEM:-32G}
M=(mysql -h 127.0.0.1 -P 9030 -uroot -N --batch)
die() { echo "SR-CLUSTER STOP: $*"; exit 4; }
ip4() { hostname -I | awk '{print $1}'; }
run() { env TZ=Etc/UTC JAVA_HOME=$JH PATH=$JH/bin:$PATH "$@"; }

stop_all() {
    [ -x $SR/be/bin/stop_be.sh ] && run $SR/be/bin/stop_be.sh >/dev/null 2>&1
    [ -x $SR/fe/bin/stop_fe.sh ] && run $SR/fe/bin/stop_fe.sh >/dev/null 2>&1
    for i in $(seq 1 30); do pgrep -f 'starrocks_be|StarRocksFE' >/dev/null || return 0; sleep 1; done
    pkill -9 -f 'starrocks_be|StarRocksFE'; sleep 2
}
wait_ready() {
    local i
    for i in $(seq 1 120); do "${M[@]}" -e 'select 1' >/dev/null 2>&1 && break; sleep 2; done
    "${M[@]}" -e 'select 1' >/dev/null 2>&1 || die "FE 4 分钟内没起来(看 $SR/fe/log/fe.log)"
    for i in $(seq 1 120); do
        [ "$("${M[@]}" -e 'show backends' 2>/dev/null | awk -F'\t' '{print $9}')" = true ] && return 0; sleep 2
    done
    die "BE 4 分钟内没 alive(看 $SR/be/log/be.INFO)"
}
start_all() {
    pgrep -f StarRocksFE >/dev/null || run $SR/fe/bin/start_fe.sh --daemon >/dev/null 2>&1
    pgrep -f starrocks_be >/dev/null || run $SR/be/bin/start_be.sh --daemon >/dev/null 2>&1
    wait_ready
}
status() {
    echo "SR-CLUSTER $(hostname) ip $(ip4) fe-core $(sha256sum $SR/fe/lib/fe-core-4.1.jar 2>/dev/null | cut -c1-16)" \
         "be $(sha256sum $SR/be/lib/starrocks_be 2>/dev/null | cut -c1-16)" \
         "alive $("${M[@]}" -e 'show backends' 2>/dev/null | awk -F'\t' '{print $9}')" \
         "tz $("${M[@]}" -e 'select @@system_time_zone' 2>/dev/null)"
}

case "${1:-}" in
  install)
    [ -f $OUT/fe/lib/fe-core-4.1.jar ] && [ -f $OUT/be/lib/starrocks_be ] || die "没有 $OUT 的 FE/BE"
    stop_all
    rm -rf $SR/fe $SR/be; mkdir -p $SR/fe $SR/be || die "建 $SR 失败"
    for d in bin conf lib webroot spark-dpp hive-udf plugins; do
        [ -e $OUT/fe/$d ] && { rsync -a --exclude='*.pid' $OUT/fe/$d $SR/fe/ || die "拷 fe/$d 失败"; }
    done
    for d in bin conf lib www; do rsync -a --exclude='*.pid' $OUT/be/$d $SR/be/ || die "拷 be/$d 失败"; done
    mkdir -p $SR/fe/meta $SR/fe/log $SR/fe/temp_dir $SR/be/storage $SR/be/log $SR/be/spill
    net="$(ip4)/32"
    cat > $SR/fe/conf/fe.conf <<EOF
LOG_DIR = $SR/fe/log
meta_dir = $SR/fe/meta
JAVA_OPTS = "-Xmx8192m -XX:+UseG1GC -Duser.timezone=Etc/UTC"
query_port = 9030
http_port = 8030
rpc_port = 9020
edit_log_port = 9010
sys_log_level = INFO
priority_networks = $net
default_replication_num = 1
EOF
    cat > $SR/be/conf/be.conf <<EOF
sys_log_level = INFO
be_port = 9060
be_http_port = 8040
heartbeat_service_port = 9050
brpc_port = 8060
starlet_port = 9070
priority_networks = $net
storage_root_path = $SR/be/storage
spill_local_storage_dir = $SR/be/spill
mem_limit = $BE_MEM
JAVA_OPTS="--add-opens=java.base/java.util=ALL-UNNAMED --add-opens=java.base/java.nio=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
EOF
    run $SR/fe/bin/start_fe.sh --daemon >/dev/null 2>&1
    for i in $(seq 1 120); do "${M[@]}" -e 'select 1' >/dev/null 2>&1 && break; sleep 2; done
    "${M[@]}" -e "alter system add backend '$(ip4):9050'" || die "加 BE 失败"
    run $SR/be/bin/start_be.sh --daemon >/dev/null 2>&1
    wait_ready
    # harness 连接时就带库名(run.py --sr-db),库要先有
    "${M[@]}" -e 'create database if not exists spark_diff; create database if not exists spark_diff_35; create database if not exists spark_diff_42' \
        || die "建 harness 库失败"
    status
    ;;
  start) start_all; status ;;
  stop) stop_all; echo "SR-CLUSTER stopped" ;;
  status) status ;;
  *) die "用法: install|start|stop|status" ;;
esac
