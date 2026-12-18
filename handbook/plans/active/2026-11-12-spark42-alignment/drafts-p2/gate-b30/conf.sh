#!/bin/bash
# 第 30 批发布前门禁:全部参数(dev03 与 hpdev 两边都 source 本文件)。脚本里不写死这些值;要改只改这里,并记进 audit-b30.md。
# 门禁步骤与顺序见 ../batch30-release-gate.md。

# ---- 版本
BASE_COMMIT=19dcb0cfb24                      # 基线:上游(与 5b 相同)
BRANCH_STAGE=b30rc1                          # 门禁用的最终制品(tpcds-ab stage 名)。不是 b29fix4:b29fix4 的 FE 带着第 23 批已撤回的
                                             # AST2SQLVisitor.quote()(audit-b30.md 第 2 节),要按 batch30-release-gate.md 第 0 步重建并部署。
                                             # fe-core/BE 的 sha 一律从 stage/<名>/MANIFEST 读，不写在这里
BASE_STAGE=v0                                # 基线制品(tpcds-ab stage 名,.commit = BASE_COMMIT)

# ---- dev03
REPO=/home/app/workspaces/starrocks/sr-worktrees/port41
PLAN=$REPO/handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2
GB=$PLAN/gate-b30                            # 本目录
NOTES=$PLAN/notes-b30.md                     # 需求负责人写的"同意 ..."回复只认这里
GS=/home/app/workspaces/starrocks/b30-gate   # dev03 上的结果目录(test/sql、门禁 C、B 的核对);不用 /tmp

# ---- hpdev
HPDEV=hpdev
GATE=/home/app/b30-gate                      # hpdev 上的结果目录与脚本(bin/)。不用 /tmp:hpdev 的 /tmp 是 tmpfs,
                                             # 5b 的 /tmp/r5b-final、/tmp/r5b-upstream-hp 里的文件已全部被清掉(只剩空目录)
BR_C=r5b-ut-branch                           # 分支 UT 容器(5b 起常驻),树挂成 /workspace
BR_TREE=/workspace
BR_HTREE=/usr/local/devstack/workspaces/starrocks/port41
BASE_C=r30-ut-base                           # 基线 UT 容器(第 30 批新建,a2-base-container.sh;需 notes-b30 里"同意建容器 r30-ut-base")
BASE_TREE=/up                                # 与 5b 的 r5b-ut-base 相同的容器内路径
BASE_HTREE=/home/app/b30-upstream            # 基线源码树(/home:1.3T 可用;/usr/local/devstack 只剩 67G,/tmp 只剩 20G)
IMG=starrocks/dev-env-ubuntu:4.1.7
M2_HOST=/usr/local/devstack/maven/repository
MVN_SETTINGS_HOST=/usr/local/devstack/workspaces/starrocks/maven-settings.xml   # 容器里挂成 /root/.m2/settings.xml
SETTINGS=/m2/repository/.r5b-settings.xml    # app 能读的副本(5b 11-prep.sh 建的,2026-12-03 还在)
W=/usr/local/devstack/tpcds-ab               # tpcds-ab:stage/、bin/02-swap.sh
CYCLE=$PLAN/cycle/cycle.sh

# ---- 门禁 A 的单测参数(与 5b 相同)
BE_BUILD_J=48                                # run-be-ut.sh -j(构建);两侧串行构建
FE_J=16                                      # run-fe-ut.sh -j(每侧 16 个 fork)
FE_FORK_TIMEOUT=900                          # surefire forkedProcessTimeoutInSeconds
SLOW_TIMEOUT=900                             # SLOW 用例每个一个进程

# ---- 门禁 A 的 test/sql(原生 17 个目录,与 wp7-fe/lib-sql.sh 的前 17 个相同;Spark 目录归门禁 C)
SQL_DIRS=(test_analyzer test_cast test_array test_array_fn test_agg test_agg_function test_datetime test_function
          test_join test_json test_cte test_complex_type_prune test_grouping_sets test_limit test_push_down_predicate
          test_olap_partition_scan_limit test_extract_range_predicate_from_scalar_apply)
SQL_SEQUENTIAL=(test_extract_range_predicate_from_scalar_apply)   # 5b N55:只能 -a sequential 跑(目录里 0 个用例被选中)

# ---- 门禁 C:24 个 Spark 目录 + 4 个原生的 NaN/常量目录(录 R 时用过 cycle.sh sql-record 的那 4 个)
C_EXTRA=(test_runtime_filter_nan test_zonemap_nan test_sort_nan test_multi_distinct_const)
C_SPARK_COUNT=24                             # test/sql 下 test_spark_* 目录数;多了少了都 STOP(有人加删了目录要先改这里)

# ---- 门禁 B:回放下限(第 29 批 b29fix 的回放总数,progress-b29 2026-12-17 21:03)
B_REPLAY_MIN_35=1087
B_REPLAY_MIN_42=1255
B_REPLAY_REF_35=$PLAN/b29/replay/s35-b29fix.summary.tsv
B_REPLAY_REF_42=$PLAN/b29/replay/s42a-b29fix.summary.tsv
B_TAG=b30
