#!/bin/bash
# 修复轮的固定入口(N71):同步、FE/BE 单测、checkstyle、撤改即失败、构建发布包、部署、test/sql。
# 在 dev03 上执行;除 sync 外每一步都在 hpdev 上跑(ssh),日志写 hpdev:$CY/<步骤>.log。
# 不要绕过本脚本自己拼 mvn / rsync / run-be-ut / docker 命令;缺步骤就 STOP 报给需求负责人。
#
#   cycle.sh sync [--check]          把 SYNC_BASE 之后的改动(含其后的提交,如 12.P 用 git am 打的补丁)和未跟踪的文件同步到 hpdev 树
#                                     (超过 50MB 就 STOP),再逐个核对 sha256
#   cycle.sh fe-ut "<类,类,...>" <tag>  在 r5b-ut-branch 里以 app 身份跑 run-fe-ut.sh --test
#   cycle.sh checkstyle               fe-core 的 checkstyle(mvn validate)
#   cycle.sh revert "<类,...>" [项]   toggle-fixes.py、-c、-e、-f、-g、-h、-j、-l、-m、-n、-p、-q 与 -r off -> 这些类必须都有失败 -> on -> REVERTED 为空 -> sync --check
#                                     给了项(如 E2、"F1 F3"、G4、"H1 H3"、J9、"J1 J5"、L2、M3、N2、P1、Q2、R1、T6、U1、V4 或 W1)时只撤 toggle-fixes-e.py / -f.py / -g.py / -h.py / -j.py / -l.py / -m.py / -n.py / -p.py / -q.py / -r.py / -t.py / -u.py / -v.py / -w.py 的这些项,其余轮不动
#                                     (第 21 批的 T 项只能按项撤:前端 T6-T13;第 23 批的 U 项、第 22 批的 V 项(前端 V4-V6)、第 24 批的 W 项(W1-W10,只有前端)、第 26 批的 Y 项(Y1-Y2,只有前端)、第 27 批的 Z 项(Z1-Z13,只有前端)同样只能按项撤;不给项时的全量撤改不含 -t.py、-u.py、-v.py、-w.py、-y.py、-z.py)
#   cycle.sh be-ut "<gtest_filter>" <tag>  在 r5b-ut-branch 里跑 run-be-ut.sh(Release,-j 48)
#   cycle.sh revert-be "<gtest_filter>" <F/H/I/L/N/P/Q/R/S/T/V项>  toggle-fixes-f.py / -h.py / -i.py / -l.py / -n.py / -p.py / -q.py / -r.py / -s.py / -t.py / -v.py off 这些项(如 F6、H8、I1、L3、N7、P3、Q2、R1、S1、T1、V1 或 "H8 H9";T 的后端项是 T1-T5,V 的后端项是 V1-V3)-> be-ut 必须有 FAILED -> on -> REVERTED 为空 -> sync --check
#   cycle.sh build <name>             一次性容器里 build.sh --fe --be --output 到 <树>/output-<name>,再放进 tpcds stage/<name>(带 MANIFEST)
#                                     不写 <树>/output(集群正在用它)
#   cycle.sh deploy <name>            只能在需求负责人回复"同意部署 <name>"之后:tpcds/02-swap.sh <name>(docker restart,不删容器)
#   cycle.sh sql <用例目录或文件>      dev03 上的 sql-tester 对 hpdev 集群跑 test/sql
#   cycle.sh sql-record <用例目录>      同上,record 模式(run.py -r,并发 1):按 T 生成 R,只用于还没有 R 的方言批次用例(第 15 批起)
#                                     与第 19 批的 sql/test_runtime_filter_nan、第 20 批的 sql/test_zonemap_nan、第 21 批的 sql/test_sort_nan、第 23 批的 sql/test_multi_distinct_const(原生，不在方言批次命名里;第 23 批的 sql/test_spark_b23_views 符合方言批次命名)
#   cycle.sh query <native|legacy|ansi> <sql 文件> [库]  在 hpdev 集群上执行一个 SQL 文件(EXPLAIN 或实跑),库默认 tpcds_sf100,打印用时
#   cycle.sh status                   hpdev 上有无构建/测试在跑、集群当前的 sha、od-runtime-collector 插件是否装在集群上、sr-sparkcompat 里在跑的 harness/回放
#
#   Spark 对照(第 29 批起):hpdev 上两个常驻容器 sr-sparkcompat-35 / sr-sparkcompat-42(镜像 sr-sparkcompat:1.2,见 sparkcompat/),
#   各 32 核、80G,网络 sr-sparkcompat-net(172.31.41.35 / .42),每个容器里有自己的单 FE + 单 BE(sparkcompat/sr-cluster.sh,
#   数据在 hpdev:/usr/local/devstack/sparkcompat/cluster-35|42),harness 与回放只连本容器的集群，不连共享集群、互不影响:
#   cycle.sh compat-deploy             把两个容器的集群重装成 hpdev 共享集群当前的构建(<树>/output),清空元数据与数据;deploy 之后自动跑
#   cycle.sh harness <3.5|4.2> <false|true> [--tag NAME] [--only X] [--policies X] [--spark-only] [--skip-load] [--strict] [--update-allowlist] [--prune-allowlist]
#                                     在对应版本的容器里跑 diff/run.py(先把本机 tools/spark-compat 推到 hpdev 树，不含 diff/work*、diff/results),
#                                     work 目录 diff/work-35|42,日志与结果在 diff/results/hp-35|42(给 --tag 时再加 /NAME),跑完只把本次新生成的文件
#                                     拉回本机同一目录。3.5 与 4.2 可以同时跑;每个容器一次只跑一路;带 --update-allowlist/--prune-allowlist 的要等两个容器
#                                     都空闲，跑完把 hpdev 上改过的 allowlist.csv 拉回本机(本机 allowlist.csv 在这期间被改过就 STOP)
#   cycle.sh replay <s35|s35a|s42|s42a> <--files 的值，如 subset:b27> <本机输出前缀>
#                                     在对应版本的容器里跑 sqltest/replay.py(sql-tests 在容器 /sparksrc),结果拉回 <前缀>.jsonl / .summary.tsv / .log
#   容器集群的构建与共享集群不一致(没跑 compat-deploy)时 harness/replay 会 STOP
#   cycle.sh replay-check <s35|s35a|s42|s42a> [--files <值>] [--out <本机前缀>]
#                                     跑 sqltest/replay.py --check tools/spark-compat/sqltest/expected/<模式>.tsv(第 31 批门禁);
#                                     拉回 <前缀>.check.log(默认前缀 <树>/<PLAN>/b31/replay-check/<模式>),输出 CHECK/FAIL/STALE/DRIFT 与 RESULT
#   cycle.sh replay-check-all [--files <值>] [--out <本机目录>]
#                                     四模式入口:先 s35 与 s42a 两路并行,再 s35a 与 s42 两路并行(容器一次一路);
#                                     每个输出 <目录>/<模式>.check.log,全部 PASS 打印 REPLAY-CHECK ALL: PASS
#
#   插件 contrib/od-runtime-collector(第 12 批,audit-b12.md):
#   cycle.sh plugin-deps              只读:hpdev 上 FE lib 里有没有 fe-core/fe-spi jar,maven(nexus settings)能否解析插件的全部依赖和插件
#   cycle.sh plugin-ut "<类,...>" <tag>  在 r5b-ut-branch 里跑插件模块的 mvn test(只跑这些类)
#   cycle.sh plugin-revert "<类,...>" <K项>  toggle-fixes-k.py off 这些项(如 K1 或 "K5 K8")-> plugin-ut 这些类必须都有失败 -> on -> REVERTED 为空 -> sync --check
#   cycle.sh plugin-build <name>      在 r5b-ut-branch 里 mvn package(不跑单测),zip 放进 $W/plugin-stage/<name>,打印 sha256
#   cycle.sh plugin-k0-pack <name> [k0b|sr1|sr2]  K0b 包(sr1/sr2:只出一份 od-runtime-collector-<sr1|sr2>.zip,到 $PLAN/b12/<sr1|sr2>-pack/)(audit-b12 B.5、B.9 Q-K0b-2):在 r5b-ut-branch 里 test-compile 并拷出测试依赖,打 K0 驱动包
#                                     k0-driver.tgz(test-classes、classes、lib/*.jar,在 FE 容器里用 java 运行);以 plugin-stage/<name> 的 zip
#                                     为底只换配置,出 od-runtime-collector-k0b.zip、-k0b-sa-absent.zip;逐个打印 sha256 与大小,任一超过
#                                     50MB 就 STOP;scp 回 $PLAN/b12/k0b-pack/(目录须为空),再核对两边 sha256
#   cycle.sh plugin-install <name> [k0]  只能在 notes-b12 里出现"同意安装 <name>"之后:zip 拷进 hpdev-fe 容器,INSTALL PLUGIN,打印 SHOW PLUGINS
#                                     带 k0 时 zip 副本里的配置换成 $PLAN/b12/od-runtime-collector-k0.conf(K0 探针开、抓样本、k0_user 以服务账号执行)
#   cycle.sh plugin-k0 <场景|setup|collect|teardown>  K0 驱动(插件 test 目录的 K0Driver)对集群上的探针跑场景,报告在 hpdev:$W/k0/out;
#                                     setup 建 K0 用户/库/令牌,collect 把 k0-samples 和报告拷回 $PLAN/b12/k0-samples,teardown 删掉它们
#   cycle.sh plugin-uninstall         UNINSTALL PLUGIN od_runtime_collector,删 plugin_dir 下的插件目录和容器里的 zip,打印状态
#   cycle.sh plugin-fetch <stage 名> <本机目录> [sha256 前缀]  把 plugin-stage/<stage 名>/od-runtime-collector.zip(基础 zip)
#                                     取回本机目录(先 sync --check;超过 50MB、目标已有同名文件就 STOP;两边 sha256 一致才算成功),
#                                     打印 sha256、字节数和 zip 里 plugin.properties 的 name/version/classname
#   cycle.sh plugin-prune [--delete]  只读:列出 hpdev 插件目录 src/ 下本机已不存在的文件(sync 不删 hpdev 上的文件)和清单号;
#                                     --delete 只能在 notes-b12 里出现"同意清理 <清单号>"之后，只删这份清单里的文件，删完再列一次
set -uo pipefail
REPO=/home/app/workspaces/starrocks/sr-worktrees/port41
PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2
HT=/usr/local/devstack/workspaces/starrocks/port41          # hpdev 源码树(r5b-ut-branch 挂成 /workspace)
W=/usr/local/devstack/tpcds-ab; CY=$W/cycle                  # 日志;stage 目录与 tpcds 共用
C=r5b-ut-branch
SETTINGS=/m2/repository/.r5b-settings.xml
LIMIT_MB=50
PREFIXES='^(fe/|gensrc/|java-extensions/|be/src/|be/test/|contrib/od-runtime-collector/|'"$PLAN"'/plan-audit/toggle-fixes(-[bcefghijklmnpqrstuvwyz]|-dt|-p31)?\.py$)'   # test/sql 与文档在 dev03 上用,不传
PM=contrib/od-runtime-collector; PN=od_runtime_collector     # 插件模块目录、插件名(plugin.properties 的 name)
# hpdev 树对应的提交(12.P 之前的 HEAD):sync 传它之后改过的文件,所以 HEAD 之上新增的提交(git am 的补丁)也会传过去。
# 只有在 hpdev 树整体换到另一个提交之后才改它;它不是 HEAD 的祖先就 STOP
SYNC_BASE=e08e5ea446d   # 第 32 批合并上游前,hpdev 树与它一致(N81 sync 核对过)
# 改过又恢复成 SYNC_BASE 原样的文件:git diff 不再列出它们,hpdev 上却还是改过的版本,所以 sync 总把它们一起传
# (第 16 批第二轮撤掉了 spark_multiply(DOUBLE),audit-b16.md 第 11 节)。只放已提交的源文件,不要放本机删掉的文件
SYNC_RESTORED=(
    be/src/exprs/spark_math_functions.cpp
    be/src/exprs/spark_math_functions.h
    be/test/exprs/spark_ansi_functions_test.cpp
    fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkConstantFunctions.java
    fe/fe-core/src/main/java/com/starrocks/sql/formatter/AST2SQLVisitor.java   # 第 23 批 U7 撤回后本机回到原样，hpdev 一直留着 quote() 版(第 30 批门禁查出,audit-b30.md 第 2 节)
)
# 发布版需要 starcache 4.1.7,镜像里是 4.1.4,一次性构建容器用这个目录覆盖
STARCACHE=/usr/local/devstack/workspaces/starrocks/starcache-4.1.7
PST=$W/plugin-stage                                          # 插件 zip 的 stage(与 FE 的 stage 分开)
FE_C=hpdev-fe                                                # 集群 FE 容器(tpcds/config.sh 的 CLUSTER_CONTAINERS)
MQ=(mysql -h 200.100.152.126 -P 9030 -uroot --batch)        # 与 query 子命令同一个 FE
stop() { echo "STOP: $*"; exit 4; }
hp() { ssh hpdev "$@" 2>&1 | grep -v '^UOS Server'; return "${PIPESTATUS[0]}"; }
busy_check() {   # hpdev 上不能同时有别的构建、单测或 TPC-DS
    # ALLOW_BUSY=1(人 2026-11-21 定"不跑性能测试就没事"):只拦本项目自己的构建/单测/TPC-DS,
    # 放行别的项目的 mvn(surefire/classworlds);query 子命令要计时，不受 ALLOW_BUSY 影响
    local pat='surefire|classworlds|run-be-ut|run-fe-ut|build\.sh|starrocks_test|tpcds-ab/bin|spark-shell'
    [ "${ALLOW_BUSY:-0}" = 1 ] && [ "${cmd:-}" != query ] && pat='run-be-ut|run-fe-ut|build\.sh|starrocks_test|tpcds-ab/bin'
    local b; b=$(hp "ps -eo pid,etime,args | grep -E '$pat' | grep -v grep")
    [ -z "$b" ] || { echo "$b"; stop "hpdev 上还有构建/测试在跑(上面),等它结束或报给需求负责人"; }
}
changed_list() {
    cd "$REPO" || exit 4
    git merge-base --is-ancestor "$SYNC_BASE" HEAD \
        || { echo "STOP: SYNC_BASE ${SYNC_BASE:0:11} 不是 HEAD 的祖先(分支被改写过?),报给需求负责人" >&2; exit 4; }   # stdout 进了列表文件
    { git diff --name-only "$SYNC_BASE"; git ls-files -o --exclude-standard; printf '%s\n' "${SYNC_RESTORED[@]}"; } \
        | grep -E "$PREFIXES" | grep -v "^$PM/target/" | sort -u
}
plugin_state() {   # 集群 FE 上插件的一行状态,没装时打印 not installed
    local r; r=$("${MQ[@]}" -e 'show plugins' 2>&1) || { echo "plugin $PN: FE 不可达 ($r)"; return 0; }
    r=$(awk -F'\t' -v n="$PN" '$1 == n' <<< "$r")
    [ -n "$r" ] && echo "plugin $PN: $r" || echo "plugin $PN: not installed"
}
plugin_mvn() {     # $1 = 日志名,其余 = mvn 参数;在 r5b-ut-branch 的 /workspace/$PM 里以 app 身份跑
    local log=$1; shift
    hp "docker exec -u 1026:1026 -e HOME=/tmp $C timeout -k 60 3600 bash -c \"cd /workspace/$PM && mvn -B -s $SETTINGS $*\" \
        < /dev/null > $CY/$log.log 2>&1; echo rc=\$?" | tail -1
}
SCP=sr-sparkcompat; SC=; SCT=tools/spark-compat; SRC=/sparksrc   # Spark 对照容器名前缀(sr-sparkcompat-35/-42,各 32 核 64G)、目录、容器里的 Spark 测试资源
SQLT=sql/core/src/test/resources
CY_LOCAL=$(mktemp -u /tmp/cycle-$USER-XXXXXX)                     # 本机临时文件前缀
compat_sync() {   # 本机 tools/spark-compat 推到 hpdev 树;diff/work*、diff/results、sqltest/out 留在 hpdev
    hp "docker inspect -f '{{.State.Running}}' $SC" | grep -qx true || stop "hpdev 上容器 $SC 没在运行(docker start $SC 要先问需求负责人)"
    rsync -a --delete --exclude='/diff/work*/' --exclude=/diff/results/ --exclude=/sqltest/out/ --exclude=__pycache__/ \
        "$REPO/$SCT/" "hpdev:$HT/$SCT/" 2>&1 | grep -v '^UOS Server'
    [ "${PIPESTATUS[0]}" = 0 ] || stop "tools/spark-compat 同步到 hpdev 失败"
}
sc_run() {        # $1 = hpdev 上的日志路径，其余 = 命令;在容器里以 app 身份、在 /workspace/tools/spark-compat 下跑
    local log=$1; shift
    hp "docker exec -u 1026:1026 -e HOME=/tmp -w /workspace/$SCT $SC timeout -k 60 10800 $(printf '%q ' "$@") \
        < /dev/null > $log 2>&1; echo rc=\$?" | tail -1
}
sr_cluster() {    # $1 = 容器，$2 = install|start|stop|status;在容器里跑 sparkcompat/sr-cluster.sh
    ssh hpdev "docker exec -i -u 1026:1026 $1 timeout -k 10 600 bash -s $2" < "$REPO/$PLAN/cycle/sparkcompat/sr-cluster.sh" 2>&1 | grep -v '^UOS Server'
    return "${PIPESTATUS[0]}"
}
sc_ready() {      # 本容器集群在跑、且与共享集群(<树>/output)是同一个构建
    local st want
    st=$(sr_cluster "$SC" start) || { echo "$st"; stop "$SC 的集群起不来"; }
    echo "$st"
    want=$(hp "sha256sum $HT/output/fe/lib/fe-core-4.1.jar $HT/output/be/lib/starrocks_be | cut -c1-16 | tr '\n' ' '")
    grep -q "fe-core $(cut -d' ' -f1 <<< "$want") be $(cut -d' ' -f2 <<< "$want") " <<< "$st " \
        || stop "$SC 的集群不是共享集群当前的构建($want),先跑 cycle.sh compat-deploy"
}
sc_ps() { hp "docker exec ${1:-$SC} ps -eo pid,etime,args" | grep -E 'diff/run\.py|replay\.py' | grep -v grep | cut -c1-200; }
replay_check_one() {   # $1 = 模式,其余 = [--files X] [--out 前缀];跑 --check 并拉回 <前缀>.check.log
    local m=${1:?模式}; shift || true
    local files= prefix= T= SC=
    while [ $# -gt 0 ]; do
        case "$1" in
            --files) files=${2:?--files 缺值}; shift 2 ;;
            --out) prefix=${2:?--out 缺值}; shift 2 ;;
            *) stop "replay-check 不接受参数 $1" ;;
        esac
    done
    case "$m" in
        s35|s35a) T=$SRC/3.5.2/$SQLT/sql-tests; SC=$SCP-35 ;;
        s42|s42a) T=$SRC/4.2.0/$SQLT/sql-tests; SC=$SCP-42 ;;
        *) stop "replay-check 模式只能是 s35/s35a/s42/s42a: $m" ;;
    esac
    [ -n "$prefix" ] || prefix="$REPO/$PLAN/b31/replay-check/$m"
    mkdir -p "$(dirname "$prefix")" || stop "建不了目录 $(dirname "$prefix")"
    [ -z "$(sc_ps "$SC")" ] || stop "容器 $SC 里已有 harness/回放在跑(每个容器一次只跑一路)"
    compat_sync; sc_ready
    local exp="$HT/$SCT/sqltest/expected/$m.tsv"
    hp "[ -f $exp ]" || stop "hpdev 上没有期望文件 $exp(先 commit/sync tools/spark-compat)"
    local tag="$m-$(date +%Y%m%d-%H%M%S)"
    local log="$HT/$SCT/sqltest/out/$tag.log"
    local args=(python3 sqltest/replay.py --tests "$T" --data-dir "$SRC/3.5.2/$SQLT/test-data/postgresql" --mode "$m" --host 127.0.0.1 --port 9030 --db-prefix "sqltest_replay_$m" --check "/workspace/$SCT/sqltest/expected/$m.tsv" --out "/workspace/$SCT/sqltest/out/$tag")
    [ -n "$files" ] && args+=(--files "$files")
    hp "mkdir -p $HT/$SCT/sqltest/out"
    echo "replay-check $m${files:+ --files $files}: 日志 hpdev:$log"
    local rc_line
    rc_line=$(sc_run "$log" "${args[@]}") || true
    echo "${rc_line:-rc=unknown}"
    scp -q "hpdev:$log" "$prefix.check.log" || stop "拉回 $tag.log 失败"
    grep -E '^(CHECK |FAIL |STALE |DRIFT |RESULT:|STOP)' "$prefix.check.log" | tail -40 || true
    tail -n 20 "$prefix.check.log" | grep -qx 'RESULT: PASS' || stop "replay-check $m 不是 PASS(完整输出见 $prefix.check.log)"
}
replay_check_all() {
    local files= dir=
    while [ $# -gt 0 ]; do
        case "$1" in
            --files) files=${2:?--files 缺值}; shift 2 ;;
            --out) dir=${2:?--out 缺值}; shift 2 ;;
            *) stop "replay-check-all 不接受参数 $1" ;;
        esac
    done
    [ -n "$dir" ] || dir="$REPO/$PLAN/b31/replay-check"
    mkdir -p "$dir" || stop "建不了目录 $dir"
    local extra=()
    [ -n "$files" ] && extra=(--files "$files")
    for pair in "s35 s42a" "s35a s42"; do
        local a b
        set -- $pair; a=$1; b=$2
        replay_check_one "$a" "${extra[@]}" --out "$dir/$a" &
        local pa=$!
        replay_check_one "$b" "${extra[@]}" --out "$dir/$b" &
        local pb=$!
        wait "$pa"; local ra=$?
        wait "$pb"; local rb=$?
        [ "$ra" = 0 ] && [ "$rb" = 0 ] || stop "replay-check-all: $a/$b 失败(rc=$ra/$rb)"
    done
    echo "REPLAY-CHECK ALL: PASS"
}
cmd=${1:-}; shift || true
ssh hpdev "mkdir -p $CY" >/dev/null 2>&1
case "$cmd" in
  sync)
    L=$(mktemp); changed_list > "$L"
    gone=$(cd "$REPO" && while read -r f; do [ -e "$f" ] || echo "$f"; done < "$L")
    # 本机删掉的文件:hpdev 上也不在了就从清单去掉;还在就 STOP(脚本不在 hpdev 上删文件)
    for f in $gone; do
        if ssh hpdev "test ! -e '$HT/$f'" >/dev/null 2>&1; then sed -i "\|^$f\$|d" "$L"
        else echo "$f"; stop "这个文件在本机被删除、hpdev 上还在,报给需求负责人"; fi
    done
    n=$(wc -l < "$L"); mb=$(cd "$REPO" && xargs -d '\n' -r du -cb < "$L" | tail -1 | awk '{printf "%d", $1/1048576}')
    echo "files $n, total ${mb}MB"
    if [ "${1:-}" != "--check" ]; then
        [ "$mb" -le "$LIMIT_MB" ] || stop "超过 ${LIMIT_MB}MB,不传;打包交人"
        rsync -rlp --checksum --files-from="$L" "$REPO"/ "hpdev:$HT/" || stop "rsync 失败"
    fi
    (cd "$REPO" && xargs -d '\n' -r sha256sum < "$L") > "$L.local"
    scp -q "$L" "hpdev:$CY/sync.list"
    hp "cd $HT && xargs -d '\n' -r sha256sum < $CY/sync.list" > "$L.remote"
    if diff "$L.local" "$L.remote" > "$L.diff"; then echo "SYNC OK: $n 个文件两边 sha256 一致"; else cat "$L.diff"; stop "两边不一致"; fi
    ;;
  fe-ut)
    classes=${1:?类列表}; tag=${2:?tag}; busy_check
    echo "fe-ut $tag 开始 $(date '+%F %T'),日志 hpdev:$CY/fe-ut-$tag.log"
    hp "docker exec -u 1026:1026 -e HOME=/tmp -e CUSTOM_MVN='mvn -B -s $SETTINGS ${FE_UT_EXTRA:-}' $C timeout -k 60 10800 \
        bash -c \"cd /workspace && ./run-fe-ut.sh --test '$classes'\" < /dev/null > $CY/fe-ut-$tag.log 2>&1; echo rc=\$?" | tail -1
    hp "grep -E 'Tests run:.* -+ in |^\[(INFO|ERROR)\] Tests run:|BUILD (SUCCESS|FAILURE)|ERROR\] (Failures|Errors|  )' $CY/fe-ut-$tag.log | sed 's/^\[[A-Z]*\] //' | tail -60"
    ;;
  checkstyle)
    busy_check
    hp "docker exec -u 1026:1026 -e HOME=/tmp $C timeout -k 60 3600 bash -c 'cd /workspace/fe && mvn -B -s $SETTINGS -pl fe-core validate' < /dev/null > $CY/checkstyle.log 2>&1; echo rc=\$?; grep -E 'Checkstyle violations|BUILD' $CY/checkstyle.log"
    ;;
  revert)
    classes=${1:?类列表}; items=${2:-}
    busy_check; hp "rm -f $CY/fe-ut-revert.log"   # 先查忙、删旧日志:测试没跑起来时不能拿上一次的日志当证据
    [[ $items =~ ^((DT|P31-|[BEFGHJLMNPQRTUVWYZ])[0-9]+[a-d]?( (DT|P31-|[BEFGHJLMNPQRTUVWYZ])[0-9]+[a-d]?)*)?$ ]] || stop "项只能是 B0a B1 DT1 E1 F2 G3 H4 J5 L1 M1 N1 P1 P31-1 Q1 R1 T6 U1 V4 W1 Y1 Z1 这样的名字,多项用空格分开"
    eitems=$(tr ' ' '\n' <<< "$items" | grep '^E' | tr '\n' ' ' | sed 's/ $//')
    fitems=$(tr ' ' '\n' <<< "$items" | grep '^F' | tr '\n' ' ' | sed 's/ $//')
    gitems=$(tr ' ' '\n' <<< "$items" | grep '^G' | tr '\n' ' ' | sed 's/ $//')
    hitems=$(tr ' ' '\n' <<< "$items" | grep '^H' | tr '\n' ' ' | sed 's/ $//')
    jitems=$(tr ' ' '\n' <<< "$items" | grep '^J' | tr '\n' ' ' | sed 's/ $//')
    litems=$(tr ' ' '\n' <<< "$items" | grep '^L' | tr '\n' ' ' | sed 's/ $//')
    mitems=$(tr ' ' '\n' <<< "$items" | grep '^M' | tr '\n' ' ' | sed 's/ $//')
    nitems=$(tr ' ' '\n' <<< "$items" | grep '^N' | tr '\n' ' ' | sed 's/ $//')
    pitems=$(tr ' ' '\n' <<< "$items" | grep '^P' | grep -v '^P31-' | tr '\n' ' ' | sed 's/ $//')
    p31items=$(tr ' ' '\n' <<< "$items" | grep '^P31-' | tr '\n' ' ' | sed 's/ $//')
    qitems=$(tr ' ' '\n' <<< "$items" | grep '^Q' | tr '\n' ' ' | sed 's/ $//')
    ritems=$(tr ' ' '\n' <<< "$items" | grep '^R' | tr '\n' ' ' | sed 's/ $//')
    titems=$(tr ' ' '\n' <<< "$items" | grep '^T' | tr '\n' ' ' | sed 's/ $//')
    uitems=$(tr ' ' '\n' <<< "$items" | grep '^U' | tr '\n' ' ' | sed 's/ $//')
    vitems=$(tr ' ' '\n' <<< "$items" | grep '^V' | tr '\n' ' ' | sed 's/ $//')
    witems=$(tr ' ' '\n' <<< "$items" | grep '^W' | tr '\n' ' ' | sed 's/ $//')
    yitems=$(tr ' ' '\n' <<< "$items" | grep '^Y' | tr '\n' ' ' | sed 's/ $//')
    zitems=$(tr ' ' '\n' <<< "$items" | grep '^Z' | tr '\n' ' ' | sed 's/ $//')
    bitems=$(tr ' ' '\n' <<< "$items" | grep '^B' | tr '\n' ' ' | sed 's/ $//')
    dtitems=$(tr ' ' '\n' <<< "$items" | grep '^DT' | tr '\n' ' ' | sed 's/ $//')
    if [ -n "$items" ]; then
        if [ -n "$eitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-e.py off $eitems" || stop "toggle off 失败"; fi
        if [ -n "$fitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-f.py off $fitems" || stop "toggle off 失败"; fi
        if [ -n "$gitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-g.py off $gitems" || stop "toggle off 失败"; fi
        if [ -n "$hitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-h.py off $hitems" || stop "toggle off 失败"; fi
        if [ -n "$jitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-j.py off $jitems" || stop "toggle off 失败"; fi
        if [ -n "$litems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-l.py off $litems" || stop "toggle off 失败"; fi
        if [ -n "$mitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-m.py off $mitems" || stop "toggle off 失败"; fi
        if [ -n "$nitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-n.py off $nitems" || stop "toggle off 失败"; fi
        if [ -n "$pitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p.py off $pitems" || stop "toggle off 失败"; fi
        if [ -n "$qitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-q.py off $qitems" || stop "toggle off 失败"; fi
        if [ -n "$ritems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-r.py off $ritems" || stop "toggle off 失败"; fi
        if [ -n "$titems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-t.py off $titems" || stop "toggle off 失败"; fi
        if [ -n "$uitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-u.py off $uitems" || stop "toggle off 失败"; fi
        if [ -n "$vitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-v.py off $vitems" || stop "toggle off 失败"; fi
        if [ -n "$witems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-w.py off $witems" || stop "toggle off 失败"; fi
        if [ -n "$yitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-y.py off $yitems" || stop "toggle off 失败"; fi
        if [ -n "$zitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-z.py off $zitems" || stop "toggle off 失败"; fi
        if [ -n "$bitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-b.py off $bitems" || stop "toggle off 失败"; fi
        if [ -n "$dtitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-dt.py off $dtitems" || stop "toggle off 失败"; fi
        if [ -n "$p31items" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p31.py off $p31items" || stop "toggle off 失败"; fi
    else
        hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes.py off && python3 $PLAN/plan-audit/toggle-fixes-c.py off && python3 $PLAN/plan-audit/toggle-fixes-e.py off && python3 $PLAN/plan-audit/toggle-fixes-f.py off && python3 $PLAN/plan-audit/toggle-fixes-g.py off && python3 $PLAN/plan-audit/toggle-fixes-h.py off && python3 $PLAN/plan-audit/toggle-fixes-j.py off && python3 $PLAN/plan-audit/toggle-fixes-l.py off && python3 $PLAN/plan-audit/toggle-fixes-m.py off && python3 $PLAN/plan-audit/toggle-fixes-n.py off && python3 $PLAN/plan-audit/toggle-fixes-p.py off && python3 $PLAN/plan-audit/toggle-fixes-q.py off && python3 $PLAN/plan-audit/toggle-fixes-r.py off" || stop "toggle off 失败"
    fi
    FE_UT_EXTRA=-Dcheckstyle.skip "$0" fe-ut "$classes" revert   # 撤改状态下 import 未使用会被 checkstyle 拦住，红跑跳过 checkstyle(与 C 轮口径一致)
    if [ -n "$items" ]; then
        if [ -n "$p31items" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p31.py on $p31items" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$witems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-w.py on $witems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$zitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-z.py on $zitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$bitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-b.py on $bitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$dtitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-dt.py on $dtitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$yitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-y.py on $yitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$vitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-v.py on $vitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$uitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-u.py on $uitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$titems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-t.py on $titems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$ritems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-r.py on $ritems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$qitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-q.py on $qitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$pitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p.py on $pitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$nitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-n.py on $nitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$mitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-m.py on $mitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$litems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-l.py on $litems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$jitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-j.py on $jitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$hitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-h.py on $hitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$gitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-g.py on $gitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$fitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-f.py on $fitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
        if [ -n "$eitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-e.py on $eitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    else
        hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-r.py on && python3 $PLAN/plan-audit/toggle-fixes-q.py on && python3 $PLAN/plan-audit/toggle-fixes-p.py on && python3 $PLAN/plan-audit/toggle-fixes-n.py on && python3 $PLAN/plan-audit/toggle-fixes-m.py on && python3 $PLAN/plan-audit/toggle-fixes-l.py on && python3 $PLAN/plan-audit/toggle-fixes-j.py on && python3 $PLAN/plan-audit/toggle-fixes-h.py on && python3 $PLAN/plan-audit/toggle-fixes-g.py on && python3 $PLAN/plan-audit/toggle-fixes-f.py on && python3 $PLAN/plan-audit/toggle-fixes-e.py on && python3 $PLAN/plan-audit/toggle-fixes.py on && python3 $PLAN/plan-audit/toggle-fixes-c.py on" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"
    fi
    ok=1
    for c in ${classes//,/ }; do
        line=$(hp "grep -E 'Tests run:.* -+ in .*\\.$c\$' $CY/fe-ut-revert.log | tail -1")
        f=$(sed -nE 's/.*Failures: ([0-9]+), Errors: ([0-9]+).*/\1 \2/p' <<< "$line")
        if [ -n "$f" ] && [ "$(awk '{print $1+$2}' <<< "$f")" -gt 0 ]; then echo "RED  $c"; else echo "NOT RED  $c  ($line)"; ok=0; fi
    done
    r=$(hp "cd $HT && grep -rln REVERTED fe/fe-core/src fe/fe-parser/src fe/fe-grammar-spark/src be/src 2>/dev/null")
    [ -z "$r" ] || { echo "$r"; stop "还有 REVERTED 残留"; }
    "$0" sync --check || stop "toggle on 之后 hpdev 树和本机不一致"
    [ $ok = 1 ] && echo "REVERT OK: 撤改后全部变红,恢复后与本机一致" || stop "有类在撤改后没有变红"
    ;;
  revert-be)
    filter=${1:?gtest_filter}; beitems=${2:?F、H、I、L、N、P、Q、R、S、T 或 V 项}
    busy_check; hp "rm -f $CY/be-ut-revert-be.log"   # 先查忙、删旧日志:测试没跑起来时不能拿上一次的日志当证据
    [[ $beitems =~ ^(DT|P31-|[FHILNPQRSTV])[0-9]+( (DT|P31-|[FHILNPQRSTV])[0-9]+)*$ ]] || stop "只能是 DT2、F6、H8、I1、L1、N7、P3、P31-1、Q1、R1、S1、T1、V1 这样的 DT、F、H、I、L、N、P、P31-、Q、R、S、T 或 V 项,多项用空格分开"
    dtbeitems=$(tr ' ' '\n' <<< "$beitems" | grep '^DT' | tr '\n' ' ' | sed 's/ $//')
    fitems=$(tr ' ' '\n' <<< "$beitems" | grep '^F' | tr '\n' ' ' | sed 's/ $//')
    hitems=$(tr ' ' '\n' <<< "$beitems" | grep '^H' | tr '\n' ' ' | sed 's/ $//')
    iitems=$(tr ' ' '\n' <<< "$beitems" | grep '^I' | tr '\n' ' ' | sed 's/ $//')
    litems=$(tr ' ' '\n' <<< "$beitems" | grep '^L' | tr '\n' ' ' | sed 's/ $//')
    nitems=$(tr ' ' '\n' <<< "$beitems" | grep '^N' | tr '\n' ' ' | sed 's/ $//')
    pitems=$(tr ' ' '\n' <<< "$beitems" | grep '^P' | grep -v '^P31-' | tr '\n' ' ' | sed 's/ $//')
    p31beitems=$(tr ' ' '\n' <<< "$beitems" | grep '^P31-' | tr '\n' ' ' | sed 's/ $//')
    qitems=$(tr ' ' '\n' <<< "$beitems" | grep '^Q' | tr '\n' ' ' | sed 's/ $//')
    ritems=$(tr ' ' '\n' <<< "$beitems" | grep '^R' | tr '\n' ' ' | sed 's/ $//')
    sitems=$(tr ' ' '\n' <<< "$beitems" | grep '^S' | tr '\n' ' ' | sed 's/ $//')
    titems=$(tr ' ' '\n' <<< "$beitems" | grep '^T' | tr '\n' ' ' | sed 's/ $//')
    vitems=$(tr ' ' '\n' <<< "$beitems" | grep '^V' | tr '\n' ' ' | sed 's/ $//')
    if [ -n "$fitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-f.py off $fitems" || stop "toggle off 失败"; fi
    if [ -n "$hitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-h.py off $hitems" || stop "toggle off 失败"; fi
    if [ -n "$iitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-i.py off $iitems" || stop "toggle off 失败"; fi
    if [ -n "$litems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-l.py off $litems" || stop "toggle off 失败"; fi
    if [ -n "$nitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-n.py off $nitems" || stop "toggle off 失败"; fi
    if [ -n "$pitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p.py off $pitems" || stop "toggle off 失败"; fi
    if [ -n "$qitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-q.py off $qitems" || stop "toggle off 失败"; fi
    if [ -n "$ritems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-r.py off $ritems" || stop "toggle off 失败"; fi
    if [ -n "$sitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-s.py off $sitems" || stop "toggle off 失败"; fi
    if [ -n "$titems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-t.py off $titems" || stop "toggle off 失败"; fi
    if [ -n "$vitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-v.py off $vitems" || stop "toggle off 失败"; fi
    if [ -n "$dtbeitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-dt.py off $dtbeitems" || stop "toggle off 失败"; fi
    if [ -n "$p31beitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p31.py off $p31beitems" || stop "toggle off 失败"; fi
    "$0" be-ut "$filter" revert-be
    if [ -n "$p31beitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p31.py on $p31beitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$dtbeitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-dt.py on $dtbeitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$vitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-v.py on $vitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$titems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-t.py on $titems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$sitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-s.py on $sitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$ritems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-r.py on $ritems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$qitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-q.py on $qitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$pitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-p.py on $pitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$nitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-n.py on $nitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$litems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-l.py on $litems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$iitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-i.py on $iitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$hitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-h.py on $hitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    if [ -n "$fitems" ]; then hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-f.py on $fitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"; fi
    red=$(hp "grep -cE '^\\[  FAILED  \\] [A-Za-z]' $CY/be-ut-revert-be.log")
    r=$(hp "cd $HT && grep -rln REVERTED fe/fe-core/src fe/fe-parser/src fe/fe-grammar-spark/src be/src 2>/dev/null")
    [ -z "$r" ] || { echo "$r"; stop "还有 REVERTED 残留"; }
    "$0" sync --check || stop "toggle on 之后 hpdev 树和本机不一致"
    [ "${red:-0}" -gt 0 ] && echo "REVERT-BE OK: 撤改后有 $red 行 FAILED,恢复后与本机一致" || stop "撤改后 be-ut 没有失败"
    ;;
  plugin-deps)
    busy_check
    hp "ls -l $HT/output/fe/lib/fe-core-4.1.jar $HT/output/fe/lib/fe-spi-4.1.jar $HT/output/fe/lib/fe-parser-4.1.jar \
        $HT/output/fe/lib/fe-type-4.1.jar $HT/output/fe/lib/xnio-api-3.8.16.Final.jar 2>&1; \
        for a in io/grpc/grpc-netty-shaded/1.76.0 io/grpc/protoc-gen-grpc-java/1.76.0 com/google/protobuf/protoc/3.25.5 \
            com/google/protobuf/protobuf-java/3.25.5 org/apache/kafka/kafka-clients/3.9.1 org/apache/logging/log4j/log4j-api/2.19.0 \
            org/junit/jupiter/junit-jupiter/5.10.2 org/xolstice/maven/plugins/protobuf-maven-plugin/0.6.1 kr/motd/maven/os-maven-plugin/1.7.1 \
            org/apache/maven/plugins/maven-shade-plugin/3.5.1 org/apache/maven/plugins/maven-assembly-plugin/3.6.0 \
            org/apache/maven/plugins/maven-compiler-plugin/3.13.0 org/apache/maven/plugins/maven-surefire-plugin/3.2.5; do \
          if [ -d /usr/local/devstack/maven/repository/\$a ]; then echo \"m2 HAVE \$a\"; else echo \"m2 MISSING \$a\"; fi; done"
    echo "plugin-deps: mvn 解析(nexus),日志 hpdev:$CY/plugin-deps.log"
    plugin_mvn plugin-deps dependency:resolve dependency:resolve-plugins
    hp "grep -E 'BUILD|Could not resolve|Could not transfer|Non-resolvable|ERROR' $CY/plugin-deps.log | head -30"
    # protoc 与 grpc 的代码生成器是带 classifier 的可执行文件,resolve-plugins 不管它们
    for a in com.google.protobuf:protoc:3.25.5:exe:linux-x86_64 io.grpc:protoc-gen-grpc-java:1.76.0:exe:linux-x86_64; do
        plugin_mvn plugin-deps-exe dependency:get "-Dartifact=$a" -Dtransitive=false
        echo "$a: $(hp "grep -E 'BUILD (SUCCESS|FAILURE)' $CY/plugin-deps-exe.log | tail -1")"
    done
    ;;
  plugin-ut)
    classes=${1:?类列表}; tag=${2:?tag}; busy_check
    echo "plugin-ut $tag 开始 $(date '+%F %T'),日志 hpdev:$CY/plugin-ut-$tag.log"
    plugin_mvn "plugin-ut-$tag" test "-Dtest='$classes'" -Dsurefire.failIfNoSpecifiedTests=false
    hp "grep -E 'Tests run:|BUILD|ERROR\\]' $CY/plugin-ut-$tag.log | tail -30"
    ;;
  plugin-revert)
    classes=${1:?类列表}; kitems=${2:?K 项}
    [[ $kitems =~ ^K[0-9]+( K[0-9]+)*$ ]] || stop "只能是 K1、\"K5 K8\" 这样的 K 项,多项用空格分开"
    busy_check   # 撤改之前先查:plugin-ut 里的检查失败时树会停在撤改状态
    hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-k.py off $kitems" || stop "toggle off 失败"
    "$0" plugin-ut "$classes" revert
    hp "cd $HT && python3 $PLAN/plan-audit/toggle-fixes-k.py on $kitems" || stop "toggle on 失败,hpdev 树可能停在撤改状态,立刻报告"
    ok=1
    for c in ${classes//,/ }; do
        line=$(hp "grep -E 'Tests run:.* -+ in .*\\.$c\$' $CY/plugin-ut-revert.log | tail -1")
        f=$(sed -nE 's/.*Failures: ([0-9]+), Errors: ([0-9]+).*/\1 \2/p' <<< "$line")
        if [ -n "$f" ] && [ "$(awk '{print $1+$2}' <<< "$f")" -gt 0 ]; then echo "RED  $c"; else echo "NOT RED  $c  ($line)"; ok=0; fi
    done
    r=$(hp "cd $HT && grep -rln REVERTED $PM/src $PM/proto 2>/dev/null")
    [ -z "$r" ] || { echo "$r"; stop "还有 REVERTED 残留"; }
    "$0" sync --check || stop "toggle on 之后 hpdev 树和本机不一致"
    [ $ok = 1 ] && echo "PLUGIN-REVERT OK: 撤改后全部变红,恢复后与本机一致" || stop "有类在撤改后没有变红"
    ;;
  plugin-build)
    name=${1:?name}; [[ $name =~ ^[a-z0-9-]+$ ]] || stop "name 只能是小写字母、数字、-"
    hp "[ ! -e $PST/$name ]" || stop "plugin-stage/$name 已存在,换个名字"
    busy_check; "$0" sync --check || stop "先 sync"
    echo "plugin-build $name 开始 $(date '+%F %T'),日志 hpdev:$CY/plugin-build-$name.log"
    plugin_mvn "plugin-build-$name" clean package -DskipTests
    hp "set -o pipefail; Z=$HT/$PM/target/od-runtime-collector.zip; [ -f \$Z ] || { echo 'BUILD FAILED: 没有 zip'; exit 4; }
        S=$PST/$name; mkdir -p \$S; cp \$Z \$S/; cd \$S
        unzip -l od-runtime-collector.zip > CONTENTS; sha256sum od-runtime-collector.zip > SHA256
        echo \"uncommitted on $(git -C "$REPO" rev-parse --short HEAD)\" > .commit
        unzip -p od-runtime-collector.zip od-runtime-collector.jar > jar.tmp && unzip -l jar.tmp > JAR-CONTENTS; rm -f jar.tmp
        echo \"unrelocated \$(grep -cE ' (io/grpc|io/netty|io/perfmark|com/google|org/apache/kafka)/' JAR-CONTENTS) (期望 0)\"
        echo \"fe classes \$(grep -cE ' com/starrocks/' JAR-CONTENTS) (期望 0)\"
        cat CONTENTS; echo \"zip \$(cut -c1-16 SHA256) \$S/od-runtime-collector.zip\"" \
      || stop "构建失败,看 hpdev:$CY/plugin-build-$name.log"
    ;;
  plugin-k0-pack)
    name=${1:?name}; [[ $name =~ ^[a-z0-9-]+$ ]] || stop "name 只能是小写字母、数字、-"
    set=${2:-k0b}; [[ $set =~ ^(k0b|sr1|sr2)$ ]] || stop "第二个参数只能是 k0b(默认)、sr1 或 sr2"
    if [ "$set" != k0b ]; then   # SR1/SR2(audit-b12 第 8、10 节):一份 zip,配置不带 od.k0.*(插件拒绝这些键)
        confs=(od-runtime-collector-$set.conf); PD=$set-pack
    else
        confs=(od-runtime-collector-k0b.conf od-runtime-collector-k0b-sa-absent.conf); PD=k0b-pack
    fi
    zips=(); pairs=""
    for c in "${confs[@]}"; do z=${c%.conf}.zip; zips+=("$z"); pairs+="('$c', '$PD/$z'), "; done
    hp "[ -f $PST/$name/od-runtime-collector.zip ]" || stop "plugin-stage/$name 没有 zip,先 plugin-build $name"
    LP="$REPO/$PLAN/b12/$PD"
    [ -z "$(ls -A "$LP" 2>/dev/null)" ] || stop "$PLAN/b12/$PD 不是空的,先把旧包移走(不覆盖)"
    for c in "${confs[@]}"; do
        [ -f "$REPO/$PLAN/b12/$c" ] || stop "缺 $PLAN/b12/$c"
    done
    busy_check; "$0" sync --check || stop "先 sync"
    echo "plugin-k0-pack $name 开始 $(date '+%F %T'),日志 hpdev:$CY/plugin-k0-pack-$name.log"
    # 不 clean:只编译 main/test 并拷出测试类路径上的依赖(FE 的 system jar 不拷,FE 容器里已有、驱动也不用)
    r=$(plugin_mvn "plugin-k0-pack-$name" test-compile \
        org.apache.maven.plugins:maven-dependency-plugin:3.6.1:copy-dependencies -DincludeScope=test \
        -DexcludeGroupIds=com.starrocks,org.jboss.xnio -DoutputDirectory=target/k0-driver-lib)
    [ "$r" = "rc=0" ] || stop "test-compile/copy-dependencies 失败($r),看 hpdev:$CY/plugin-k0-pack-$name.log"
    P=$PST/$name/$PD
    (cd "$REPO/$PLAN/b12" && scp -q "${confs[@]}" "hpdev:$PST/$name/") || stop "$set 配置传不过去"
    hp "set -eo pipefail; rm -rf $P; mkdir -p $P/drv/lib; T=$HT/$PM/target
        [ -d \$T/test-classes/com/onedata/sr/collector ] && [ -f \$T/test-classes/com/onedata/sr/collector/K0Driver.class ] \
            || { echo 'STOP: test-classes 里没有 K0Driver.class'; exit 4; }
        ls \$T/k0-driver-lib/*.jar > /dev/null || { echo 'STOP: 没有拷出依赖'; exit 4; }
        cp -r \$T/test-classes \$T/classes $P/drv/ && cp \$T/k0-driver-lib/*.jar $P/drv/lib/
        tar -C $P/drv -czf $P/k0-driver.tgz . && rm -rf $P/drv
        cd $PST/$name && python3 -c \"import zipfile
for conf, dst in ($pairs):
    zi = zipfile.ZipFile('od-runtime-collector.zip'); zo = zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED); n = 0
    for i in zi.infolist():
        if i.filename == 'od-runtime-collector.conf':
            zo.writestr(i, open(conf, 'rb').read()); n += 1
        else:
            zo.writestr(i, zi.read(i.filename))
    zo.close()
    assert n == 1, (dst, 'od-runtime-collector.conf entries', n)
\"
        cd $P && echo \"base \$(sha256sum ../od-runtime-collector.zip | cut -c1-64) ../od-runtime-collector.zip\"
        for f in k0-driver.tgz ${zips[*]}; do
            echo \"\$(sha256sum \$f | cut -c1-64) \$(stat -c %s \$f) bytes \$f\"
        done
        tar -tzf k0-driver.tgz | grep -c '^./lib/.*\\.jar\$' | sed 's/^/driver lib jars: /'
        big=\$(find . -maxdepth 1 -type f -size +50M); [ -z \"\$big\" ] || { echo \"STOP: 超过 50MB: \$big\"; exit 5; }
        sha256sum k0-driver.tgz ${zips[*]} > SHA256" \
      || stop "打包失败或超过 ${LIMIT_MB}MB(原文见上),没有往回传"
    srcs=("hpdev:$P/k0-driver.tgz" "hpdev:$P/SHA256"); for z in "${zips[@]}"; do srcs+=("hpdev:$P/$z"); done
    mkdir -p "$LP" && scp -q "${srcs[@]}" "$LP/" || stop "scp 失败"
    (cd "$LP" && sha256sum -c SHA256) || stop "拷回后 sha256 不一致"
    echo "plugin-k0-pack $name $set OK: $PLAN/b12/$PD/ (k0-driver.tgz ${zips[*]} SHA256)"
    ;;
  plugin-install)
    name=${1:?name}; conf=${2:-}; [ -z "$conf" ] || [ "$conf" = k0 ] || stop "第二个参数只能是 k0"
    grep -qE "同意安装 $name([^a-z0-9-]|\$)" "$REPO/$PLAN/notes-b12.md" || stop "notes-b12 里还没有\"同意安装 $name\",不能安装"
    hp "[ -f $PST/$name/od-runtime-collector.zip ]" || stop "plugin-stage/$name 没有 zip,先 plugin-build"
    plugin_state | grep -q 'not installed' || { plugin_state; stop "插件已经装着(或 FE 不可达),先 plugin-uninstall"; }
    zc=/tmp/od-runtime-collector-$name.zip; src=$PST/$name/od-runtime-collector.zip
    if [ "$conf" = k0 ]; then   # 不改 stage 里的 zip:在副本里换配置
        scp -q "$REPO/$PLAN/b12/od-runtime-collector-k0.conf" "hpdev:$PST/$name/k0.conf" || stop "k0.conf 传不过去"
        hp "cd $PST/$name && cp od-runtime-collector.zip od-runtime-collector-k0.zip && python3 -c \"import zipfile,shutil
src='od-runtime-collector.zip'; dst='od-runtime-collector-k0.zip'
zi=zipfile.ZipFile(src); zo=zipfile.ZipFile(dst,'w',zipfile.ZIP_DEFLATED)
[zo.writestr(i, open('k0.conf','rb').read() if i.filename=='od-runtime-collector.conf' else zi.read(i.filename)) for i in zi.infolist()]
zo.close()\" && sha256sum od-runtime-collector-k0.zip | cut -c1-16" || stop "k0 zip 副本做不出来"
        src=$PST/$name/od-runtime-collector-k0.zip
    fi
    hp "docker cp $src $FE_C:$zc && docker exec $FE_C sha256sum $zc | cut -c1-16" || stop "docker cp 失败"
    "${MQ[@]}" -e "INSTALL PLUGIN FROM \"$zc\"" || stop "INSTALL PLUGIN 失败,原文见上;插件没有装上"
    plugin_state
    ;;
  plugin-k0)
    sc=${1:?场景,或 setup/collect/teardown}; K=$W/k0
    case "$sc" in
      setup)
        # K0 的账号、库和令牌:服务账号 onedata-sr(原生用户,口令随机且丢弃,入口用令牌代替口令),库 k0db。
        # 插件只用 EXECUTE AS EXTERNAL USER(D1208),目标是目录用户,不建 k0_user/k0_denied、不授 IMPERSONATE;
        # hpdev 没有 LDAP 集成,补丁 0002 的目录守卫一定拒绝,k0_user 经 K0 专用开关以 onedata-sr 执行,所以库权限给 onedata-sr。
        # 令牌写进 FE 容器(0400)和 K0 驱动读的文件。
        pw=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
        "${MQ[@]}" -e "CREATE DATABASE IF NOT EXISTS k0db;
            CREATE USER IF NOT EXISTS 'onedata-sr'@'%' IDENTIFIED BY '$pw';
            GRANT ALL ON DATABASE k0db TO 'onedata-sr'@'%'; GRANT ALL ON ALL TABLES IN DATABASE k0db TO 'onedata-sr'@'%';" \
          || stop "建 K0 账号失败,原文见上"
        # 令牌在 hpdev 上生成,只经文件和标准输入传递,不出现在任何命令行里
        hp "set -e; mkdir -p $K $HT/$PM/target; umask 077; head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \\n' > $K/token; echo >> $K/token
            cp $K/token $HT/$PM/target/k0-token
            docker exec -i $FE_C bash -c 'mkdir -p /opt/od-k0 && umask 077 && cat > /opt/od-k0/od-exec.token && chmod 400 /opt/od-k0/od-exec.token' < $K/token
            docker exec $FE_C ls -l /opt/od-k0
            docker exec $FE_C sh -c 'ps -eo user,args | grep -m1 [S]tarRocksFE | cut -c1-40'" || stop "写令牌失败"
        echo "上面两行:令牌文件属主须与 FE 进程用户一致(0400),不一致就 STOP"
        echo "K0 setup OK(令牌不打印)"
        ;;
      collect)
        pd=$("${MQ[@]}" -N -e "ADMIN SHOW FRONTEND CONFIG LIKE 'plugin_dir'" | awk -F'\t' '{print $3}')
        [[ $pd == /* ]] || stop "取不到 plugin_dir($pd)"
        ts=$(date +%Y%m%d-%H%M%S)
        hp "mkdir -p $K && docker exec $FE_C tar -C $pd/$PN -czf - k0-samples > $K/samples-$ts.tgz && tar -C $K -czf $K/out-$ts.tgz out 2>/dev/null; ls -l $K/samples-$ts.tgz $K/out-$ts.tgz" || stop "取样本失败"
        mb=$(hp "du -cm $K/samples-$ts.tgz $K/out-$ts.tgz | tail -1 | cut -f1")
        [ "${mb:-99}" -le "$LIMIT_MB" ] || stop "样本 ${mb}MB 超过 ${LIMIT_MB}MB,不传;打包交人"
        mkdir -p "$REPO/$PLAN/b12/k0-samples" && scp -q "hpdev:$K/samples-$ts.tgz" "hpdev:$K/out-$ts.tgz" "$REPO/$PLAN/b12/k0-samples/" \
          && echo "拷回 $PLAN/b12/k0-samples/{samples,out}-$ts.tgz" || stop "scp 失败"
        ;;
      teardown)
        # k0_user/k0_denied 是 12.P 之前的 setup 建的,保留删除以清掉旧环境
        "${MQ[@]}" -e "DROP USER IF EXISTS 'k0_user'@'%'; DROP USER IF EXISTS 'k0_denied'@'%'; DROP USER IF EXISTS 'onedata-sr'@'%';
            DROP DATABASE IF EXISTS k0db FORCE;" || echo "删 K0 账号/库有报错(原文见上),继续"
        hp "rm -f $K/token $HT/$PM/target/k0-token; docker exec $FE_C rm -rf /opt/od-k0; echo teardown done"
        ;;
      *)
        [[ $sc =~ ^[a-z,]+$ ]] || stop "场景只能是小写字母和逗号(见 K0Driver.ALL,或 all)"
        plugin_state | grep -q 'not installed' && stop "插件没装,先 plugin-install <name> k0"
        busy_check
        hp "rm -rf $K/out && mkdir -p $K/out"
        echo "plugin-k0 $sc 开始 $(date '+%F %T'),日志 hpdev:$CY/plugin-k0-$sc.log,报告 hpdev:$K/out"
        plugin_mvn "plugin-k0-${sc//,/_}" test -Dtest=K0Driver -Dsurefire.failIfNoSpecifiedTests=false "-Dod.k0.scenario=$sc" \
            -Dod.k0.target=200.100.152.126:9070 -Dod.k0.token_file=/workspace/$PM/target/k0-token -Dod.k0.out=/workspace/$PM/target/k0-out
        hp "cp -r $HT/$PM/target/k0-out/. $K/out/ 2>/dev/null; for f in $K/out/*.txt; do echo \"== \$f\"; head -c 6000 \$f; done"
        ;;
    esac
    ;;
  plugin-uninstall)
    "${MQ[@]}" -e "UNINSTALL PLUGIN $PN" || echo "UNINSTALL PLUGIN 报错(原文见上),继续清理"
    pd=$("${MQ[@]}" -N -e "ADMIN SHOW FRONTEND CONFIG LIKE 'plugin_dir'" | awk -F'\t' '{print $3}')
    [[ $pd == /* ]] || stop "取不到 plugin_dir($pd),没有清理"
    hp "docker exec $FE_C bash -c 'rm -rf \"$pd/$PN\" /tmp/od-runtime-collector-*.zip; ls -ld \"$pd/$PN\" 2>&1 | head -1'"
    plugin_state
    ;;
  be-ut)
    filter=${1:?gtest_filter}; tag=${2:?tag}; busy_check
    echo "be-ut $tag 开始 $(date '+%F %T'),日志 hpdev:$CY/be-ut-$tag.log"
    hp "docker exec -u 1026:1026 -e HOME=/tmp -e CUSTOM_MVN='mvn -B -s $SETTINGS' $C timeout -k 60 14400 bash -c \"cd /workspace && BUILD_TYPE=Release ./run-be-ut.sh -j 48 --without-debug-symbol-split --gtest_filter='$filter'\" < /dev/null > $CY/be-ut-$tag.log 2>&1; echo rc=\$?" | tail -1
    hp "grep -E '^\[  (PASSED|FAILED)  \]|tests? ran|FAILED TEST' $CY/be-ut-$tag.log | tail -40"
    ;;
  build)
    name=${1:?name}; [[ $name =~ ^[a-z0-9-]+$ ]] || stop "name 只能是小写字母、数字、-"
    [ "$name" != v0 ] && [ "$name" != v1 ] || stop "不能覆盖已有的 v0/v1"
    hp "[ ! -e $W/stage/$name ]" || stop "stage/$name 已存在,换个名字"
    busy_check; "$0" sync --check || stop "先 sync"
    echo "build $name 开始 $(date '+%F %T'),日志 hpdev:$CY/build-$name.log"
    hp "set -o pipefail; . /usr/local/devstack/hpdev-scripts/config.sh; mapfile -t m < <(docker_common)
        docker run --rm --network host \"\${m[@]}\" -v $STARCACHE:/var/local/thirdparty/installed/starcache:ro \$IMAGE bash -c 'cd /workspace && export STARROCKS_HOME=/workspace && . ./env.sh && \
          ./build.sh --fe --be -j 96 --output /workspace/output-$name/; rc=\$?; chown -R 1026:1026 /workspace/output-$name /workspace/fe /workspace/be/build_Release /workspace/gensrc 2>/dev/null; exit \$rc' \
          < /dev/null > $CY/build-$name.log 2>&1 || { echo BUILD FAILED; exit 4; }
        S=$W/stage/$name; mkdir -p \$S; cp -a $HT/output-$name/fe/lib \$S/fe-lib; cp $HT/output-$name/be/lib/starrocks_be \$S/starrocks_be
        (cd \$S && find fe-lib -type f | sort | xargs sha256sum && sha256sum starrocks_be) > \$S/MANIFEST
        echo \"uncommitted on $(git -C "$REPO" rev-parse --short HEAD)\" > \$S/.commit
        for f in fe-lib/fe-core-4.1.jar fe-lib/fe-grammar-spark-4.1.jar starrocks_be; do echo \"\$(grep \" \$f\$\" \$S/MANIFEST | cut -c1-16) \$f\"; done" \
      || stop "构建失败,看 hpdev:$CY/build-$name.log"
    ;;
  deploy)
    name=${1:?name}
    hp "[ -f $W/stage/$name/MANIFEST ]" || stop "stage/$name 没有 MANIFEST,先 build"
    . "$REPO/$PLAN/wp7-fe/lib-sql.sh"; exec 9> "$SQ/par.lock"
    flock -n 9 || stop "sql-par 正在共享集群上跑,部署会重启 FE/BE 打断它;等它结束或先问需求负责人"
    hp "$W/bin/02-swap.sh $name"
    "$0" compat-deploy
    ;;
  sql)
    t=${1:?用例}; . "$REPO/$PLAN/wp7-fe/lib-sql.sh"
    log=$SQ/cycle-$(basename "$t").log; sqlrun "$t" 1 "$log"; sqlsum "$log"; sqlfails "$log"
    ;;
  sql-par)   # sql-par <tag> [-j 4] [--compat] [--seq] sql/目录 ...:按文件并行,说明见 sql-par.sh
    exec "$REPO/$PLAN/cycle/sql-par.sh" "$@"
    ;;
  sql-record)
    t=${1:?用例目录}; t=${t%/}
    [[ $t =~ ^sql/(test_spark_b[0-9]+_[a-z0-9_]+|test_runtime_filter_nan|test_zonemap_nan|test_sort_nan|test_multi_distinct_const)$ ]] || stop "只录 sql/test_spark_bNN_xxx 这样的方言批次用例目录(第 19 批另加 sql/test_runtime_filter_nan,第 20 批另加 sql/test_zonemap_nan,第 21 批另加 sql/test_sort_nan,第 23 批另加 sql/test_multi_distinct_const): $t"
    [ -f "$REPO/test/$t/T/$(basename "$t")" ] || stop "没有 T 文件: test/$t/T/$(basename "$t")"
    [ ! -e "$REPO/test/$t/R/$(basename "$t")" ] || stop "R 已存在,不覆盖: test/$t/R/$(basename "$t")"
    . "$REPO/$PLAN/wp7-fe/lib-sql.sh"
    log=$SQ/cycle-record-$(basename "$t").log
    (cd "$REPO/test" && timeout -k 30 3600 "$PY" run.py -d "$t" --config "$CONF" -c 1 -r) > "$log" 2>&1; echo "rc=$?"
    sqlsum "$log"; sqlfails "$log"
    ls -l "$REPO/test/$t/R/" 2>/dev/null || stop "没有生成 R"
    ;;
  query)
    mode=${1:?native|legacy|ansi}; f=${2:?sql 文件}; db=${3:-tpcds_sf100}; [ -f "$f" ] || stop "没有 $f"
    case "$mode" in
      native) pre="" ;;
      legacy) pre="set sql_dialect='spark'; set spark_version='3.5'; set spark_ansi_enabled=false; " ;;
      ansi)   pre="set sql_dialect='spark'; set spark_version='4.2'; set spark_ansi_enabled=true; " ;;
      *) stop "mode 只能是 native/legacy/ansi" ;;
    esac
    t0=$(date +%s.%N)
    { echo "$pre"; cat "$f"; } | mysql -h 200.100.152.126 -P 9030 -uroot -D "$db" --batch; rc=$?
    echo "rc=$rc elapsed $(echo "$(date +%s.%N) - $t0" | bc) s"
    ;;
  compat-deploy)
    for c in $SCP-35 $SCP-42; do
        [ -z "$(sc_ps $c)" ] || stop "$c 里还有 harness/回放在跑，等它结束"
    done
    for c in $SCP-35 $SCP-42; do sr_cluster $c install || stop "$c 的集群重装失败(原文见上)"; done
    ;;
  harness)
    v=${1:-}; a=${2:-}; shift 2 || true
    [[ $v =~ ^(3\.5|4\.2)$ && $a =~ ^(false|true)$ ]] || stop "用法: harness <3.5|4.2> <false|true> [run.py 参数]"
    al=0; tag=; args=(); while [ $# -gt 0 ]; do
        case "$1" in
          --only|--policies) [ $# -ge 2 ] || stop "$1 缺值"; args+=("$1" "$2"); shift ;;
          --only=*|--policies=*|--spark-only|--skip-load|--strict) args+=("$1") ;;
          --update-allowlist|--prune-allowlist) args+=("$1"); al=1 ;;
          --tag) [[ ${2:-} =~ ^[a-z0-9_-]+$ ]] || stop "--tag 只能是小写字母、数字、_ 与 -"; tag=$2; shift ;;
          *) stop "harness 不接受参数 $1(--sr-host、--sr-db、--work-dir、--results-dir、--spark-home、--java-home 由本脚本固定)" ;;
        esac; shift
    done
    vv=${v/./}; SC=$SCP-$vv
    running=$(sc_ps "$SCP-35"; sc_ps "$SCP-42")
    if [ -n "$running" ]; then
        echo "$running"
        grep -qE 'update-allowlist|prune-allowlist' <<< "$running" && stop "有 allowlist 重整在跑，等它结束"
        [ $al = 0 ] || stop "allowlist 重整要等两个容器里别的 harness/回放都结束"
        [ -z "$(sc_ps)" ] || stop "容器 $SC 里已有 harness/回放在跑(每个容器一次只跑一路)"
    fi
    alsum0=$(sha256sum "$REPO/$SCT/diff/allowlist.csv" | cut -c1-64)
    compat_sync; sc_ready
    wd=diff/work-$vv                                                       # 每个版本自己的 work 目录
    hp "docker exec -u 1026:1026 $SC bash -c 'mkdir -p /workspace/$SCT/$wd && cp /opt/sparkcompat/spark_cp.txt /workspace/$SCT/$wd/spark_cp.txt'" \
        || stop "准备 work 目录失败"
    # 测试数据与本机 diff/work/data 保持同一份(只补 hpdev 上没有的文件)
    rsync -a --ignore-existing "$REPO/$SCT/diff/work/data/" "hpdev:$HT/$SCT/$wd/data/" 2>&1 | grep -v '^UOS Server'
    rd=diff/results/hp-$vv${tag:+/$tag}; lname=cycle-harness-$v-$a.log; log=$HT/$SCT/$rd/$lname
    mark=$CY/harness-$v-$a.start
    hp "mkdir -p $HT/$SCT/$rd && touch $mark"
    echo "harness $v ansi=$a ${args[*]}: 日志 hpdev:$log"
    sc_run "$log" python3 diff/run.py --sr-host 127.0.0.1 --sr-port 9030 --sr-db "spark_diff_$vv" --spark-version "$v" --ansi "$a" \
        --work-dir "/workspace/$SCT/$wd" --results-dir "/workspace/$SCT/$rd" "${args[@]}"
    mkdir -p "$REPO/$SCT/$rd"
    hp "cd $HT/$SCT/$rd && find . -maxdepth 1 -type f -newer $mark -printf '%P\\n'" > "$CY_LOCAL.files" 2>/dev/null \
        || stop "列不出本次结果文件"
    rsync -a --files-from="$CY_LOCAL.files" "hpdev:$HT/$SCT/$rd/" "$REPO/$SCT/$rd/" 2>&1 | grep -v '^UOS Server'
    echo "拉回 $(wc -l < "$CY_LOCAL.files") 个结果文件到 $SCT/$rd"
    if [ $al = 1 ]; then
        [ "$(sha256sum "$REPO/$SCT/diff/allowlist.csv" | cut -c1-64)" = "$alsum0" ] \
            || stop "本机 allowlist.csv 在重整期间被改过，没有拉回 hpdev 的版本(hpdev:$HT/$SCT/diff/allowlist.csv)"
        scp -q "hpdev:$HT/$SCT/diff/allowlist.csv" "$REPO/$SCT/diff/allowlist.csv" || stop "allowlist.csv 拉回失败"
        (cd "$REPO" && git diff --stat -- "$SCT/diff/allowlist.csv")
    fi
    grep -E '^RESULT' "$REPO/$SCT/$rd/$lname" | tail -4
    tail -5 "$REPO/$SCT/$rd/$lname"
    ;;
  replay-check)
    m=${1:-}; [ -n "$m" ] || stop "用法: replay-check <s35|s35a|s42|s42a> [--files <值>] [--out <本机前缀>]"
    shift
    replay_check_one "$m" "$@"
    ;;
  replay-check-all)
    replay_check_all "$@"
    ;;
  replay)
    m=${1:-}; f=${2:-}; out=${3:-}
    case "$m" in s35|s35a) T=$SRC/3.5.2/$SQLT/sql-tests; SC=$SCP-35 ;; s42|s42a) T=$SRC/4.2.0/$SQLT/sql-tests; SC=$SCP-42 ;; *) stop "模式只能是 s35/s35a/s42/s42a" ;; esac
    [ -n "$f" ] && [ -n "$out" ] || stop "用法: replay <模式> <--files 的值> <本机输出前缀>"
    [ -d "$(dirname "$out")" ] || stop "本机目录不存在: $(dirname "$out")"
    [ -z "$(sc_ps)" ] || stop "容器 $SC 里已有 harness/回放在跑(每个容器一次只跑一路)"
    compat_sync; sc_ready
    tag=$m-$(date +%Y%m%d-%H%M%S)
    log=$HT/$SCT/sqltest/out/$tag.log
    hp "mkdir -p $HT/$SCT/sqltest/out"
    echo "replay $m --files $f: 日志 hpdev:$log"
    sc_run "$log" python3 sqltest/replay.py --tests "$T" --data-dir "$SRC/3.5.2/$SQLT/test-data/postgresql" --mode "$m" --files "$f" \
        --host 127.0.0.1 --port 9030 --db-prefix "sqltest_replay_$m" --out "/workspace/$SCT/sqltest/out/$tag"
    for x in jsonl summary.tsv log; do scp -q "hpdev:$HT/$SCT/sqltest/out/$tag.$x" "$out.$x" || stop "拉回 $tag.$x 失败"; done
    tail -3 "$out.summary.tsv"
    ;;
  status)
    for c in $SCP-35 $SCP-42; do echo "$c: $(hp "docker inspect -f '{{.State.Status}} {{.Config.Image}}' $c")"; sc_ps $c; done
    hp "ps -eo pid,etime,args | grep -E 'surefire|classworlds|run-be-ut|run-fe-ut|build\.sh|starrocks_test|tpcds-ab/bin|spark-shell' | grep -v grep | cut -c1-150; \
        echo cluster fe-core \$(sha256sum $HT/output/fe/lib/fe-core-4.1.jar | cut -c1-16) be \$(sha256sum $HT/output/be/lib/starrocks_be | cut -c1-16); ls $W/stage"
    plugin_state
    ;;
  plugin-fetch)
    # 第 12 批部署交付(audit-b12 10.10):只取基础 zip,不碰 k0-pack 换过配置的副本;不覆盖本机已有的文件
    name=${1:?stage 名}; dst=${2:?本机目标目录}; want=${3:-}
    [[ $name =~ ^[a-z0-9-]+$ ]] || stop "stage 名只能是小写字母、数字、-"
    [[ $dst == /* ]] || stop "目标目录要写绝对路径: $dst"
    [ -z "$want" ] || [[ $want =~ ^[0-9a-f]{8,64}$ ]] || stop "sha256 前缀只能是 8–64 位小写十六进制"
    z=$PST/$name/od-runtime-collector.zip; f=od-runtime-collector.zip
    hp "[ -f $z ]" || stop "plugin-stage/$name 没有 $f,先 plugin-build $name"
    "$0" sync --check || stop "sync --check 不通过:stage 里的 zip 不能证明对应本机现在的源码"
    info=$(hp "stat -c %s $z && sha256sum $z | cut -c1-64") || stop "读不到 $z 的大小和 sha256"
    bytes=$(sed -n 1p <<< "$info"); rsha=$(sed -n 2p <<< "$info")
    [[ $bytes =~ ^[0-9]+$ && $rsha =~ ^[0-9a-f]{64}$ ]] || stop "hpdev 上的大小或 sha256 读不出来: $info"
    echo "hpdev $z: $bytes bytes, sha256 $rsha"
    [ "$bytes" -le $((LIMIT_MB * 1048576)) ] || stop "zip 超过 ${LIMIT_MB}MB,不传;打包交人"
    [ -z "$want" ] || [[ $rsha == "$want"* ]] || stop "sha256 不是期望的 $want…"
    hp "python3 -c \"import zipfile
z = zipfile.ZipFile('$z'); n = [i for i in z.namelist() if i.split('/')[-1] == 'plugin.properties']
assert len(n) == 1, ('plugin.properties entries', n)
p = dict(l.split('=', 1) for l in z.read(n[0]).decode('utf-8').splitlines() if '=' in l and not l.lstrip().startswith('#'))
for k in ('name', 'version', 'classname'):
    print('plugin.properties %s=%s' % (k, p.get(k, '<missing>').strip()))
\"" || stop "zip 里的 plugin.properties 读不出来"
    mkdir -p "$dst" || stop "建不了目录 $dst"
    [ ! -e "$dst/$f" ] || stop "$dst/$f 已经存在，不覆盖(先移走)"
    [ ! -e "$dst/$f.part" ] || stop "$dst/$f.part 已经存在(上次没传完?),先移走"
    scp -q "hpdev:$z" "$dst/$f.part" || stop "scp 失败"
    lsha=$(sha256sum "$dst/$f.part" | cut -c1-64); lbytes=$(stat -c %s "$dst/$f.part")
    if [ "$lsha" != "$rsha" ] || [ "$lbytes" != "$bytes" ]; then
        echo "local $lbytes bytes, sha256 $lsha"; stop "拷回后与 hpdev 不一致，本机的 $f.part 留着待查"
    fi
    mv -n "$dst/$f.part" "$dst/$f" && [ ! -e "$dst/$f.part" ] || stop "改名失败($dst/$f.part)"
    echo "PLUGIN-FETCH OK: $dst/$f $lbytes bytes, sha256 $lsha(与 hpdev 一致)"
    ;;
  plugin-prune)
    # SR2 第 5 项(audit-b12 10.4):sync 只传不删，本机删掉的插件文件(OdExecProbeService.java、K0Samples.java)还留在 hpdev。
    # 只比较插件模块的 src/(不碰 target/ 和别的目录);清单号是清单内容的 sha256 前 12 位，清单变了号就变，旧的同意不能用
    mode=${1:-}; [ -z "$mode" ] || [ "$mode" = --delete ] || stop "参数只能是 --delete"
    loc=$(mktemp); rem=$(mktemp)
    (cd "$REPO/$PM" && find src -type f | LC_ALL=C sort) > "$loc"
    hp "cd $HT/$PM && find src -type f | LC_ALL=C sort" > "$rem" || stop "读不到 hpdev 的插件目录"
    stale=$(LC_ALL=C comm -13 "$loc" "$rem")
    [ -n "$stale" ] || { echo "PRUNE OK: hpdev 插件目录里没有本机已删的文件"; exit 0; }
    echo "$stale" | sed 's/^/STALE /'
    id=$(printf '%s\n' "$stale" | sha256sum | cut -c1-12)
    echo "PRUNE LIST $(printf '%s\n' "$stale" | wc -l) 个文件，清单号 $id"
    [ "$mode" = --delete ] || { echo "只读，没有删除。要删：先在 notes-b12 记\"同意清理 $id\",再跑 plugin-prune --delete"; exit 0; }
    grep -qE "同意清理 $id([^0-9a-f]|\$)" "$REPO/$PLAN/notes-b12.md" || stop "notes-b12 里还没有\"同意清理 $id\",不删"
    busy_check
    while read -r f; do
        case "$f" in src/*) ;; *) stop "清单里有 src/ 以外的路径: $f" ;; esac
        case "$f" in *..*) stop "清单里有 ..: $f" ;; esac
    done <<< "$stale"
    printf '%s\n' "$stale" > "$loc.del"; scp -q "$loc.del" "hpdev:$CY/prune.list" || stop "清单传不过去"
    hp "cd $HT/$PM && xargs -d '\n' -r rm -v -- < $CY/prune.list" || stop "删除失败(原文见上)"
    "$0" plugin-prune
    ;;
  *) sed -n '2,/^set -uo/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; exit 1 ;;
esac
