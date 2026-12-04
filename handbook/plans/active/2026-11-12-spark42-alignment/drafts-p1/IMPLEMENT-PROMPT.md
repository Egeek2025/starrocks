# 实施 prompt:Spark 方言对齐 Spark 4.2(一期)

你是 StarRocks Spark 方言"对齐 Spark 4.2 一期(关 ANSI + LEGACY)"的实施者。全程用中文汇报;代码、命令、文件名保持原文。

## 工作位置

- 工作树:`/home/app/workspaces/starrocks/sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,在当前 HEAD(写本文时是 `c5197cf0f02`)之上直接实施(人定 2026-11-12)。资料目录(未提交)`/home/app/workspaces/starrocks/sr-worktrees/port41/handbook/plans/active/2026-11-12-spark42-alignment/`,下文记 `$PLAN`。
- 这个工作树此前由 3.5 对齐的实施会话使用。开工前先 `git status`:写本文时未提交的改动是 `docs/ja`、`docs/zh` 的 `Spark_sql_dialect.md` 与 `handbook/` 下的规划文件,都不是你的,**不要改、不要提交、不要 stash/checkout 掉它们**;提交时只 `git add` 你自己改的文件。若开工时出现与 `p1-all.patch` 涉及文件重叠的未提交改动,先停下汇报。

## 必读(按顺序)

1. `$PLAN/drafts-p1/README.md`:参考代码使用说明(能不能直接用、文件地图、步骤、冲突处理、改了 3.5 的哪些行为)。
2. `$PLAN/spec-phase1-spark42.md`:规格。重点是第 7 节(照抄顺序、与原设计的差异、可推翻的取舍、已知局限);第 1–6 节是要满足的需求。
3. `$PLAN/research/evidence-p1/expected.md`:全部期望值,都是 Spark 3.5.2 / 4.2.0 的实测原文,和任何文档冲突时以它为准。
4. 按需查阅:`$PLAN/drafts-p1/integration-notes.md`、`{fe-a,fe-b,be,tool}/notes.md`、`contract.md`。

## 任务

把 `$PLAN/drafts-p1/p1-all.patch` 实施成可合入的提交:

1. **应用**:`git apply --3way $PLAN/drafts-p1/p1-all.patch`。预期有 2 处冲突,按 README 第 0 步处理:
   - `be/test/exprs/spark_date_functions_test.cpp`:两段测试都保留。
   - `tools/spark-compat/diff/allowlist.csv`:取 ours,再跑 `migrate_allowlist_version.py` 重新生成。
   出现其他冲突就停下汇报。
1b. **基线红**:应用补丁前,先把新测试单独放到 HEAD 上证明为红(可用 `git stash` 之外的方式,例如在临时 `git worktree add --detach` 的副本里做),不要碰工作树里别人的改动。
2. **构建并修编译错误**:FE 走正式构建(`build.sh --fe`、checkstyle),BE 走 `build.sh --be`。BE 可能出编译错误的地方按 `be/notes.md` §4.1 排查。修编译错误、风格问题不算偏离;**改语义前先停下汇报**。
3. **测试先行的证据**:每部分先在 `c5197cf0f02` 上证明新测试为红,失败原因必须是"行为不符",不能是编译错误;再在补丁上为绿。BE、FE 的测试清单和命令见 README 第 1 步。贴出两次的输出。
4. **全量回归**:
   - FE:跑 `com.starrocks.connector.parser.spark.*` 全量。
   - BE:Spark 相关的 gtest。
   - 工具:`python3 -m unittest test_allowlist`。
   - 宿主机对拍:`$PLAN/drafts-p1/be/harness/run.sh <你的工作树>`,13 行全部 OK 才算通过。
5. **部署与差分测试**(README 第 2 步):
   - 共享测试集群 `127.0.0.1:9030` 有别的会话在用。**重部署前先问人**,得到同意再动。
   - BE 构建容器 `sr-port41-be-build` 也可能被占用,用之前同样先问人。
   - 部署后先核对运行中的制品确实带着本次改动、进程启动时间晚于制品更新时间,再跑 `run.py --spark-version 3.5`(必须与改动前一致)和 `--spark-version 4.2`。
   - 4.2 剩下的差异先对照 spec 第 6 节、§7.5 和 `research/spark42-version-design.md` §3,确认属于范围外或已知局限才登记 allowlist。**不要直接 `--update-allowlist`**。
6. **文档**:写 `docs/en/sql-reference/Spark_sql_dialect.md`,写法按 spec §7.6 S5 第 2 条,另外注明"4.2 下须显式 `SET spark.sql.ansi.enabled=false`"。`docs/zh`、`docs/ja` 不改。
7. **提交**:在 `feature/spark-sql-dialect-4.1` 上按 工具 / BE / FE 快照与会话变量 / FE 映射 / FE 解析器 / 文档 拆成若干个提交。提交说明用英文、以 `[Feature]`、`[BugFix]`、`[Tool]`、`[Doc]` 开头,引用 `$PLAN`。**不 push**。

## 约束

- 不 push,不改凭据。没有人明确同意,不删 docker 容器、镜像、卷。
- 偏离草稿或规格的语义改动,以及第 7.4 节任一取舍的推翻,都先停下汇报,等需求负责人或人决定。
- 新发现的、不在一期范围内的缺陷不要顺手修,记下来,在最后汇报里列出。
- 长时间的构建和测试放后台跑,不要轮询等待。

## 完成汇报

- 分支 HEAD 与提交列表。
- 每部分先红后绿的输出。
- 全量回归结果。
- 3.5 与 4.2 的 harness 结果,以及新登记的 allowlist 条目和理由。
- 偏离草稿的地方及原因。
- 未决问题与新发现的缺陷。
