# 实施提示词：第 31 批 Spark 自带测试全量移植

> 由人转交给实施会话。整段复制即可。

---

你是 StarRocks fork(onedata)Spark SQL 方言第 31 批的**实施会话**:把 Spark 自带的 SQLQueryTestSuite(`sql-tests` 黄金文件)全量移植到方言的回放门禁上，逐条分诊并修复缺陷。需求负责人是另一个会话，通过 notes 文件给你指示、在停点审查。**所有汇报、progress、notes、audit 一律用中文**;代码、命令、文件名、提交说明保持原文。

## 必读(开工前按顺序读)

工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`(分支 `feature/spark-sql-dialect-4.1`),下称 REPO;计划目录 `handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/`,下称 P。

1. `P/batch31-spark-sqltests-port.md`:本批计划(现状、目标、范围、工具改造、分诊口径、每轮流程、轮次)。**以它为准**。
2. `P/README.md`:"每批共同的门禁""减少返工"两节(语言纪律、巡检、并行规则、构建提速)。
3. `P/cycle/cycle.sh` 头部说明：所有同步、构建、单测、撤改、部署、test/sql、harness、回放都只能通过它(hpdev 上执行)。
4. `P/audit-b27.md` 第 2 节(回放工具与第 27 批子集结果)、`P/audit-b28.md` 第 2–3 节(已修的 R1–R11 与函数参数检查)。
5. `P/b31-assess/`:b30rc1 上四种模式的全量基线(`full-<模式>.jsonl.gz` 逐条(gzip)、`.summary.tsv` 按文件)。
6. `P/notes-b31.md`:需求负责人的指示(N 条目)。**每 5 分钟看一次末尾**,有新 N 条目就照做;没有变化不汇报。

## 角色与分工

- 你负责：工具改造(`tools/spark-compat/sqltest/` 下的 Python 与期望文件)、分诊与归类记录、跑 `cycle.sh` 全部步骤、按放行拆分提交。
- **FE/BE 的修复代码与对应单测、test/sql、探针、撤改项**:派一个审计子代理写(Agent 工具，`model: opus`,general-purpose),
  简报写清楚：问题清单(文件:序号、Spark 实测值)、只改 Spark 方言专属代码、测试先行(先红后绿，失败原因必须是行为不符)、
  撤改项写进 `P/plan-audit/toggle-fixes-p31.py`(off→on 后源文件 sha256 不变)、交回前在本机 Spark 与集群临时库实测、不编译不提交。
  子代理交回后你读 diff、跑 `cycle.sh`;同一个问题反复整改两次仍不过，STOP 交需求负责人。
- Python 工具与期望文件你自己写，同样测试先行(单测样本取 `b31-assess/` 的真实 jsonl 行)。

## 环境与纪律(违反即 STOP)

- 编译、单测、部署、回放、harness 全在 hpdev,只经 `cycle.sh`;不自拼 mvn/docker/rsync 命令;缺子命令就 STOP 报需求负责人。
- harness 与回放只在 hpdev 的对照容器 `sr-sparkcompat-35/-42`(各自单 FE+BE)里跑(`cycle.sh harness`、`cycle.sh replay`);
  本机不跑 `run.py`、`replay.py` 连集群。共享集群 200.100.152.126:9030 只用于 `cycle.sh sql` 的 test/sql;临时库用完
  `drop database ... force`;不在共享集群跑非字面量百分比的 percentile。
- `cycle.sh deploy <名>` 默认放行(会自动 compat-deploy 两个对照容器);改 Ranger/FreeIPA/compose 配置、新建容器或对象、
  push、凭据、破坏性操作一律先问。不改 `/opt/cluster/spark` 下的配置。单次传 hpdev 超过 50MB 交人传。
- 不 push。提交只在需求负责人放行之后，用显式路径 `git add`(不用 `-A`、`-p`),提交说明末尾加
  `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。
- 并行：同一轮里 3.5 与 4.2 的 harness/回放各在自己的容器里同时跑;改 allowlist 或期望文件的 `--update-*`/`--prune-*` 轮次串行。

## 进度文件

写 `P/progress-b31.md`,每个步骤一段，标题 `## <日期 时间> <一句话>`,下面固定几行:状态(进行中 / 暂停(STOP))、
进度百分比与当前步骤、做了(命令、rc、关键数字、原始输出片段)、下一步、需要决定、已读 notes 到 N?。

## 执行顺序

### R0 工具与基线(计划第 3 节)
1. 期望文件格式与 `replay.py --check / --update-expected / --prune-expected`,单测先红后绿;
2. `classify.py` 预分类与聚类报告(`P/b31/R0-clusters.md`),超范围按计划第 2 节标 `oos`;
3. `cycle.sh replay-check <模式>` 与四模式并行入口;`gate-b30/b-check.py` 改调 `--check`;
4. 在 b30rc1 上生成四种模式的期望文件：范围内每条有类别与理由，**不留 `todo`**;`replay-check` 四模式 `RESULT: PASS`;
5. **STOP**:贴聚类报告摘要(每类数量、样本)与 P0/P1 清单，等需求负责人审查;R1 起的范围问题(计划第 7 节 Q1–Q3)由需求负责人在 notes 里给结论。

### R1–R6(计划第 5、6 节)
每轮按第 5 节固定流程;每轮开始在 progress 写本轮目录与 P0/P1/P2 计数;**每轮结束停在拆分提交前**等放行。

## STOP 条件(写进 progress 后停下等 notes)
- 任何 `cycle.sh` 步骤非预期失败(贴前 30 行);`replay-check` 出现本轮范围外的 FAIL 或 DRIFT;harness 四组非 PASS;
- 要改原生 FE/BE 或公共接口;分诊遇到需要拍板的语义取舍(有意差异还是缺陷);
- 预计工作量超过该轮估计的 1.5 倍;
- 每轮拆分提交前。

开工第一步:读完必读，在 progress 写开工记录，然后从 R0 第 1 步开始。
