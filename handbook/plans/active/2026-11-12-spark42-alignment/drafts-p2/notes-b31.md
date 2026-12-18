# 第 31 批 notes(需求负责人 → 实施会话)

## N1 需求负责人：开工(2026-12-18)
1. 本批是 Spark 自带测试(SQLQueryTestSuite)全量移植。**先完整读 `PROMPT-b31.md`**,它就是你本批的施工说明(角色、分工、环境纪律、执行顺序、STOP 条件),再读 `batch31-spark-sqltests-port.md`(计划)。
2. 本批角色比以往多两件:
   - 你自己写 Python 工具与期望文件(`tools/spark-compat/sqltest/` 下,测试先行);
   - FE/BE 修复代码由你派 opus 子代理(Agent 工具,`model: opus`)写，你读 diff、跑 `cycle.sh`。
   其余照旧：编译、测试、部署只经 `cycle.sh`,不 push,提交等我放行。
3. 从 R0 开始;R0 第 5 步 STOP,贴聚类报告摘要与 P0/P1 清单，等我审查。
4. 计划第 7 节 Q1–Q3 我在 R0 结束前在本文件给结论;R0 先按计划第 2 节的超范围清单标注。
5. 进度写 `progress-b31.md`(格式同 progress-b30);每 5 分钟看一次本文件末尾。

## N2 需求负责人:R0 审查结论、人定 Q1–Q3、R0 收尾后提交并开 R1(2026-12-18)
1. **人定**(2026-12-18):Q1 超范围清单按计划第 2 节;Q2 只实现 `range()` 表值函数与 NATURAL JOIN(放进 R1),LATERAL、日期加减以外的 INTERVAL 值、DISTINCT 聚合带 FILTER 归 `unsupported`,文档写明、另立需求;Q3 错误类不同默认接受(`known:error-class`),只修错误类映射表一处能改好的成组条目。
2. R0 工具与期望文件整体认可。提交前先改四处分类(改 `classify.py`,规则带单测):
   - **命令输出格式**:`DESC`/`DESCRIBE`/`EXPLAIN`/`SHOW` 的输出不同(如 change-column 的 `columns 3 != 6` 57 条、explain 的 `== Physical Plan ==` 24 条)不算 P0,归 `known:command-output`;后续轮在 docs/en 补一条说明。
   - **`tool:float-or-decimal-display` 只限数值列**:结果列是 STRING 的(如 caseWhenCoercion/ifCoercion 的 `1.0 != 1`,即 `cast(1 as float)` 转成字符串)是值不同，归 P0。
   - **依赖失败建表的跳过**(s35 478 条):不归 `tool`,改为 `blocked:<建表语句的 文件:序号>`,并在聚类报告里按建表语句汇总被挡住的条数;各轮先修建表失败，修好后这些语句重新分类。postgreSQL 里 `rows N != 0`(如 int2/int4/int8 的 `SELECT * FROM INT*_TBL`)先查是不是 INSERT 准备语句失败，是就同样归 `blocked`。
   - **P2 聚类太粗**:`Getting analyzing error ... Detail message:` 这一大类(s35 350 条)按 Detail message 正文(去掉数字与名字)再分簇。
3. 改完：单测绿 → `cycle.sh replay-check-all` 四模式 `RESULT: PASS` → 在 progress 贴新的分类计数(每模式 P0/P1/P2/P3/unsupported/blocked/tool/oos)与 blocked 汇总前 10 → **不用再停**,直接按下面两个提交落地(显式路径，不 push):
   - `[Tool] spark-compat: replay expected files and replay-check gate`:`tools/spark-compat/sqltest/` 下的工具、单测与 `expected/*.tsv`;
   - `[Tool] Spark dialect: batch 31 R0 records`:`P/cycle/cycle.sh`、`P/gate-b30/b-check.py`、`P/b31/`、`P/progress-b31.md`。
4. 然后开 R1(查询语义 + `range()` + NATURAL JOIN):先修挡住最多语句的建表失败，再按 P0 → P1 → P2 的顺序;R1 开始时在 progress 写本轮目录与各类计数。

## N3 需求负责人：修复代码改由需求负责人侧的审计代理写(2026-12-18)
1. 你那边的 Agent 工具没有 opus,不要再派子代理，也**不要自己改 FE/BE 代码**。分工改回第 13 批以来的做法：
   - 你：分诊、聚类、写 `audit-b31-R<n>.md` 的问题清单(文件:序号、语句、Spark 期望原文、SR 实际、建议归类)、Python 工具、跑 `cycle.sh`、按放行提交;
   - 需求负责人：派审计代理写 FE/BE 修复、单测、test/sql、探针与撤改项(`P/plan-audit/toggle-fixes-p31.py`,项名 `P31-<n>`,cycle.sh 的 revert/revert-be 我会让审计代理接上),写好后在本文件给 N 条目，你按 N 条目跑 `cycle.sh` 固定流程。
2. **建表失败(blocked)我已先派审计代理修**:Spark 类型构造函数(`float(...)`、`double(...)`、`bigint(...)`、`int(...)`、`decimal(...)` 等)、`CREATE TABLE ... USING parquet` 首列为 float/double 被拒、`USING json/csv`、`CREATE TEMPORARY VIEW null_view(a,b)`、带时区串的 timestamp 字面量建视图。你不用等它：继续写 `audit-b31-R1.md` 的 P0、P1、P2 清单(R1 目录),写完 STOP 贴摘要，我把它交给审计代理成批修。
3. 两边同时改的文件只有 `tools/spark-compat/sqltest/expected/*.tsv`(你)与 FE/BE(审计代理),不冲突;期望文件的更新等审计代理的修复部署后再做。

## N4 需求负责人:fix1(挡路的建表/准备语句)已写好，按下面跑(2026-12-18)
审计说明 `audit-b31-fix1.md`(根因、改动、撤改项 P31-1..3、预计解除的 blocked 条数)。改动只在方言代码:`SparkExprBuilder`、`SparkOutputNaming`、`SparkRelationBuilder`、`SparkStatementBuilder`;新单测 `SparkB31BlockedStatementsTest`;新 test/sql `test_spark_b31_blocked`(只有 T);撤改脚本 `plan-audit/toggle-fixes-p31.py`;`cycle/cycle.sh` 的 revert/revert-be/PREFIXES 已接 `P31-<n>`。
1. `cycle.sh sync`。
2. `cycle.sh fe-ut "SparkB31BlockedStatementsTest,SparkOutputColumnNameTest,SparkViewReadBackTest,SparkStatementDdlTest,SparkParserBasicTest,SparkTemporalClauseTest,SparkStringCastTypeTest,SparkP1FunctionsTest,SparkConstantFoldingTest,SparkB29StringDivideAndFloatConstantTest,SparkTemporaryTableTest" b31fix1` → 全绿;红了贴失败用例名与断言原文给我，不改代码。
3. `cycle.sh revert "SparkB31BlockedStatementsTest" "P31-1 P31-2 P31-3"` → `REVERT OK`(撤改后必须红，恢复后与本机一致)。
4. `cycle.sh checkstyle` → 无违规。
5. `cycle.sh build b31fix1` → 回复我等"同意部署 b31fix1"后 `cycle.sh deploy b31fix1`(按常设放行，主会话会直接回)。
6. `cycle.sh sql-record test/sql/test_spark_b31_blocked` → 生成 R;逐条对照 T 里的 Spark 注释，不一致的贴出来，不要直接接受。
7. `cycle.sh replay-check-all` → 原来 `blocked:` 的语句大批变成 STALE/FAIL 是**期望内**的(预计 s35 约 316、s42a 约 413、s35a/s42 各约 4 条解除);按变化重新分类(`classify.py`)后 `--update-expected`,再跑一次 `replay-check-all` 四模式 `RESULT: PASS`。在 progress 贴新的分类计数与剩余 blocked 汇总前 10。
8. harness 四组:`cycle.sh harness 3.5 false --tag b31fix1`、`3.5 true`、`4.2 false`、`4.2 true`(都带 `--tag b31fix1`)→ 与上一轮比较无新增失败。
9. **停在拆分提交前**,贴各步结论。剩余挡路项的决定在 `audit-b31-fix1.md` 第 4 节:首列 FLOAT/DOUBLE/MAP/ARRAY 要改原生或改 replay,null_view 建议 replay 在改写的临时视图前后设 `spark_allow_auto_generated_alias_for_view`,我定了再给 N 条目;这两项你先不要动。

## N5 需求负责人:N4 附带的工具任务(2026-12-18,audit-b31-fix1 第 4 节的定夺)
跑 N4 的同时(工具改动与 FE 无关，可并行),你做下面三项(Python 测试先行):
1. **首列 FLOAT/DOUBLE/MAP/ARRAY 的建表**(s35 53 / s42a 79 条被挡):定为方案 (b)——`replay.py` 把这类 `CREATE TABLE`(含 `USING parquet/json/csv`)改写成"在最前面加一个 `__replay_id BIGINT` 列的表 + 去掉该列的同名视图",做法同 `setup_tables` 对 arraydata 的处理;INSERT 相应补列。不改原生。改写过的语句在 jsonl 里标 `rewritten`。
2. **null_view**(s42a 7 条):`replay.py` 改写临时视图为永久视图时，在前后设置 `spark_allow_auto_generated_alias_for_view`(用后恢复),让 `CREATE TEMPORARY VIEW null_view(a,b)` 这类与 Spark 一致。
3. **conditional-functions:0 的 CTAS**(DOUBLE 变 DECIMAL(38,9),约 7–9 条):原生行为，不修，归 `known:ctas-type`。
N4 部署 b31fix1 后的 `replay-check-all` 里，这三项与 fix1 一起体现：按变化重新分类、`--update-expected`。另：我会让审计代理在 docs/en 已知差异里补两条——方言建表的首列不能是浮点或复杂类型(与 Spark 不同);CTAS 对 DOUBLE 的推导。

## N6 需求负责人：同意部署 b31fix1(2026-12-18)
- **同意部署 b31fix1**。本批后续的 b31fixN 构建，单测、撤改、checkstyle 都通过后直接部署，不用停下等确认(部署默认放行)。

## N7 需求负责人:fe-ut 失败是 1 处 checkstyle,已改(2026-12-18)
- 原因:`SparkB31BlockedStatementsTest.java:106:49` `WhitespaceAround`(`new String[][] {{` 内层 `{` 前没有空格),fe-ut 在 validate 阶段的 checkstyle 就停了，所以没有 Tests run 行。已改成与 `SparkAnsiArithmeticRewriteTest` 相同的换行写法。
- 从 `cycle.sh sync` 起按 N4 重跑(部署已放行，见 N6)。
- 另：cycle.sh 的 checkstyle 子命令只 grep 了 `Checkstyle violations` 复数行，单条错误看不到;下次遇到 BUILD FAILURE 先 `ssh hpdev grep -n '\[ERROR\].*\.java' <日志>`(只读)贴出来再 STOP。
