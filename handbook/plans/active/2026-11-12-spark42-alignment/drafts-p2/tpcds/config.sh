#!/bin/bash
# ALL parameters of the TPC-DS comparison live here (README.md). To compare another candidate with the final version
# or to change the data size, edit this file only (single values can also be overridden through the environment,
# e.g. SCALE=10 RUN_NAME=run2). Sourced by lib.sh on hpdev and by run-all.sh / 00-ship.sh on dev03.

# ---- hosts and directories
HPDEV_SSH=hpdev                         # ssh name of hpdev as seen from dev03
HPDEV_HOSTNAME=gpu-a10-node01           # run-all.sh runs a stage locally when `hostname` is this, else through ssh
REPO=/home/app/workspaces/starrocks/sr-worktrees/port41       # dev03: the StarRocks git checkout (ship stage only)
HP=200.100.152.126                      # StarRocks FE address (mysql 9030, http 8030)
MYSQL_BIN=/usr/local/devstack/bin/mysql
W=/usr/local/devstack/tpcds-ab          # everything of the run (NOT /tmp: it is tmpfs = RAM on hpdev)
RUN_NAME=${RUN_NAME:-run11}              # results of one run: $W/$RUN_NAME (a new name keeps the old results). 第 31 批门禁 D = run10(v3=b31rc1);批 31 后半原生修复后的 TPC-DS 对照 = run11(v3=b31reg);
                                        # run8 只有 cycle.sh deploy 的 swaps.log(12-04 起),没有计时结果，不复用
SRC=/usr/local/devstack/workspaces/starrocks/port41/output    # what hpdev-fe / hpdev-be mount
HPDEV_TREE=/usr/local/devstack/workspaces/starrocks/port41    # hpdev source tree (checked out at the COMMIT of the base version of a build)
IMG=starrocks/dev-env-ubuntu:4.1.7      # image for the throw-away root containers (copy files, FE build)
CLUSTER_CONTAINERS="hpdev-be hpdev-fe"  # restarted (docker restart) on every version switch; never removed
SHIP_LIMIT_MB=50                        # dev03 -> hpdev: nothing larger is sent automatically, the script stops instead

# ---- data
SCALE=${SCALE:-100}                     # dsdgen scale; DB name follows. bin/expected-rows-sf<SCALE>.tsv must exist (SF100 is shipped)
DB=tpcds_sf${SCALE}
GEN_PARALLEL=64                         # dsdgen children for the fact tables (file names <table>_<k>_<GEN_PARALLEL>.dat)
GEN_JOBS=48                             # children / transform processes at once
LOAD_JOBS=6                             # concurrent stream loads
KIT=/usr/local/devstack/workspaces/benchmark/spark_benchmark
DSDGEN_DIR=$KIT/tpcds-kit/tools                         # cwd of dsdgen (tpcds.idx); tpcds.sql there = schema source
SQLQ=$KIT/spark-sql-perf/src/main/resources/tpcds_2_4   # Spark SQL TPC-DS queries q*.sql (103; ss_max* excluded)
NATIVE_QUERY_DIR=fe/fe-core/src/test/resources/sql/tpcds    # in the repo: query01..99 (14 23 24 39 have -1/-2)
CREATE_SQL=test/common/sql/tpcds/create.sql             # in the repo
QUERY_COMMIT_FROM=v3                    # the native queries and create.sql are taken at this version's commit; ship checks they
                                        # are identical at every other version's commit

# ---- versions (BASELINE is the version the cluster is restored to at the end; its stage MANIFEST is the reference)
# 第 30 批发布前门禁(batch30-release-gate.md 门禁 D):v0 上游原版、merge1 上一个发布版(Spark 方言模式的对照)、v3 本次发布候选。
# 只测 v0 与 v3 时 Spark 方言模式没有对照版本,07-report.py 判"未判定"(GATE: INCOMPLETE);要那样跑，把 merge1 从 VERSIONS、
# SPARK_DIALECT_VERSIONS 和 ORDER 里去掉(ORDER 改回 v0 v3 v3 v0 v0 v3 v3 v0)。
VERSIONS=(v0 merge1 v3)                # 2026-11-18 人定:只测原版和最终版，搬家版 v1 不再测(run2 为最后一次)
BASELINE=v3
declare -A COMMIT=([v0]=19dcb0cfb24 [v1]=86116f0b415 [v2]=9c0ebc018b0 [merge1]=9c0ebc018b0 [v3]=17cf8ca6d4d)
declare -A NAME=([v0]="初版 19dcb0cfb24" [v1]="搬家版 86116f0b415" [v2]="发布版 9c0ebc018b0(od-4.1-spark-internal-20261204)"
                 [merge1]="上一发布版 9c0ebc018b0(od-4.1-spark-internal-20261204,stage/merge1)"
                 [v3]="第 31 批发布候选之后(原生修复 P31-89..97,HEAD 17cf8ca6d4d,stage/b31reg)")
# artifact source of every version (all on hpdev):
#   dirs|<fe lib dir>|<be binary>        copy as is
#   cluster|<fe-core sha16>|<be sha16>   what the cluster runs now (must match, else STOP)
#   build|<base version>|<be version>    FE built from HPDEV_TREE (= the COMMIT of <base version>, verified file by file) plus the
#                                        git diff COMMIT[base]..COMMIT[this]; BE = the BE of <be version> (ship checks be/ and
#                                        gensrc/ are identical between the commits, else STOP: a BE build is needed)
# v0:stage/v0 已有(MANIFEST 与 .commit 齐全,01-stage.sh 直接复用);下面的 /tmp 来源已被 hpdev 的 tmpfs 清理清空，不能再拷
declare -A ART=([v0]="dirs|/tmp/r5b-upstream-hp/output/fe/lib|/tmp/r5b-upstream-be"
                [merge1]="cluster|a925a70fde97a513|86d5e54f5a897416"     # stage/merge1 已有;01-stage.sh 只核对它的 fe-core 与 BE sha
                [v3]="dirs|/usr/local/devstack/tpcds-ab/stage/b31reg/fe-lib|/usr/local/devstack/tpcds-ab/stage/b31reg/starrocks_be"   # 门禁第 0 步的构建
                [v1]="dirs|/usr/local/devstack/tpcds-ab/keep/v1/fe-lib|/usr/local/devstack/tpcds-ab/keep/v1/starrocks_be"   # run 1 build of 86116f0b415 (BE of 0d00fd86370), kept
                [v2]="cluster|a925a70fde97a513|86d5e54f5a897416")   # 发布版(stage/merge1);run7 的结果是 dgfix 376c553a535
TREE_PATHS="fe gensrc java-extensions build-support bin conf build.sh env.sh"   # verified file by file, then patched
EXTRA_BUILD_PATHS="webroot LICENSE.txt licenses licenses-binary"                # copied as is (packaging only)
BUILD_J=32

# ---- Spark dialect modes of StarRocks and the real Spark that serves as result reference
SPARK_MODES=(legacy ansi)
declare -A MODE_SPARK_VERSION=([legacy]=3.5 [ansi]=4.2)       # set spark_version
declare -A MODE_ANSI=([legacy]=false [ansi]=true)             # set spark_ansi_enabled
declare -A MODE_REF=([legacy]=35 [ansi]=42)                   # key of the reference Spark below
SPARK_DIALECT_VERSIONS=(merge1 v3)   # versions that have the Spark dialect (v0 = upstream has none)
declare -A SPARK_HOME=([35]=$KIT/oss-3.5.2 [42]=/opt/cluster/spark/oss-4.2.0)
declare -A SPARK_JDK=([35]=/usr/java/jdk-17.0.17 [42]=/usr/java/jdk-21.0.9)
declare -A SPARK_ANSI_CONF=([35]=false [42]=true)             # spark.sql.ansi.enabled of the reference runs
declare -A SPARK_LABEL=([35]="Spark 3.5.2 (spark.sql.ansi.enabled=false)" [42]="Spark 4.2.0 (spark.sql.ansi.enabled=true)")
PQ_SPARK=35                             # the Spark that writes the Parquet copy
SPARK_LOCAL_CORES=64; SPARK_MEM=100g; SPARK_SHUF=256; QTIMEOUT=3600      # reference runs (local mode, empty SPARK_CONF_DIR)
PQ_CORES=48; PQ_MEM=64g; PQ_SHUF=192                                     # Parquet conversion

# ---- timing blocks
ORDER=(v0 merge1 v3 v3 merge1 v0 v0 merge1 v3 v3 merge1 v0)   # native-ab: every entry is a block, each version gets 4 (ABBA)
COMBINE_AB=1        # 1: v1/v2 blocks of ORDER also run the Spark-dialect modes after the native pass (blocks 2-5 and 8-11 are exactly
                    #    the v1 v2 v2 v1 v1 v2 v2 v1 schedule asked for); 0: native-ab runs native only, spark-ab the Spark modes
IDLE_MIN=90         # CPU idle % required before every measured pass
QUERY_TIMEOUT=3600  # StarRocks query_timeout

# ---- gates and report rules
GATE_RATIO=1.02     # native: total-time ratio BASELINE / every other version must be <= this; Spark modes: BASELINE / first dialect version
FLAG_RATIO=1.05; FLAG_GAP_S=0.2     # a statement is flagged slow when ratio > FLAG_RATIO, median gap > FLAG_GAP_S and passes do not overlap
NUM_TOL=1e-9        # relative tolerance when comparing numbers

# ---- plan variants (stage variants, accuracy option A, accuracy/plan-options.md section 1; 2026-11-19 人定"按推荐")
# Every variant runs the 103 statements once per mode on BASELINE with its set statements added; the results must equal the
# measured passes of BASELINE (11-variant-report.py). enable_constant_execute_in_fe does not reach the Spark dialect folding.
VARIANTS=(nodict nojoinreorder norf nofefold noaggpush)
declare -A VARIANT_SET=([nodict]="set cbo_enable_low_cardinality_optimize=false; "
                        [nojoinreorder]="set disable_join_reorder=true; "
                        [norf]="set enable_global_runtime_filter=false; "
                        [nofefold]="set enable_constant_execute_in_fe=false; "
                        [noaggpush]="set cbo_push_down_aggregate_mode=-1; ")
