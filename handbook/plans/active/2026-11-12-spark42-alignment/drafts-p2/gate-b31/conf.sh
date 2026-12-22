#!/bin/bash
# 第 31 批发布前门禁:全部参数(dev03 与 hpdev 两边都 source 本文件)。脚本里不写死这些值;要改只改这里,并记进 audit-b31.md。
# 门禁步骤与顺序见 ../batch31-release-gate.md。

# ---- 版本
UPSTREAM_COMMIT=19dcb0cfb24                  # 上游原版(与第 30 批 A 的基线相同,b30-upstream)
UPSTREAM_HTREE=/home/app/b30-upstream        # 上游源码树(第 30 批 a1 建的;本门禁只核对未变,不重跑)
BASE_COMMIT=2e1405bac53                      # 基线 b30rc1(第 30 批发布候选的提交)
BASE_COMMIT_ALT=95facafd82e                  # b30rc1 的 stage/.commit 实际写的是 "uncommitted on 95facafd82e";与 BASE_COMMIT 之间只差 handbook/ 文档(fe be test gensrc thirdparty 无差异，需求负责人 2026-12-20 核对)
BRANCH_STAGE=${BRANCH_STAGE:-b31rc1}                          # 本批最终制品(tpcds-ab stage 名);与 gate-b30 的 b30rc1 区分
BASE_STAGE=b30rc1                            # 基线制品(tpcds-ab stage 名,.commit = BASE_COMMIT;第 30 批已有)
                                             # fe-core/BE 的 sha 一律从 stage/<名>/MANIFEST 读，不写在这里

# ---- dev03
REPO=/home/app/workspaces/starrocks/sr-worktrees/port41
PLAN=$REPO/handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2
GB=$PLAN/gate-b31                            # 本目录
NOTES=$PLAN/notes-b31.md                     # 需求负责人写的"同意 ..."回复只认这里
GS=/home/app/workspaces/starrocks/b31-gate   # dev03 上的结果目录(test/sql、门禁 C、B 的核对);不用 /tmp

# ---- hpdev
HPDEV=hpdev
GATE=${GATE:-/home/app/b31-gate}                      # hpdev 上的结果目录与脚本(bin/)。不用 /tmp:hpdev 的 /tmp 是 tmpfs,
BR_C=r5b-ut-branch                           # 分支 UT 容器(5b 起常驻),树挂成 /workspace
BR_TREE=/workspace
BR_HTREE=/usr/local/devstack/workspaces/starrocks/port41
BASE_C=r31-ut-base                           # 基线 UT 容器(第 31 批新建,a2-base-container.sh;需 notes-b31 里"同意建容器 r31-ut-base")
BASE_TREE=/up                                # 与 5b 的 r5b-ut-base 相同的容器内路径
BASE_HTREE=/home/app/b31-base                # 基线源码树(b30rc1 = 2e1405bac53;/home:1.3T 可用,/tmp 很小)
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

# ---- 门禁 C:35 个 Spark 目录 + 4 个原生的 NaN/常量目录(录 R 时用过 cycle.sh sql-record 的那 4 个)
C_EXTRA=(test_runtime_filter_nan test_zonemap_nan test_sort_nan test_multi_distinct_const)
C_SPARK_COUNT=35                             # test/sql 下 test_spark_* 目录数(第 31 批新增 11 个,含 fix11);多了少了都 STOP

# ---- 门禁 B:四模式 replay-check 的 TOTAL 计数参考(第 31 批 R0 基线 b30rc1,见 P/b31-assess/full-*.summary.tsv)
B_REPLAY_REF_DIR=$PLAN/b31-assess
B_TAG=b31
