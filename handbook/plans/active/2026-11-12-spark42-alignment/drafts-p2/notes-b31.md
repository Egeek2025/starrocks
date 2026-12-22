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

## N8 需求负责人:fix2 第一次交付(R1 的 P0/P1 逐簇定性、range()、NATURAL JOIN、CTE 策略)已写好，构建 b31fix2(2026-12-18)
审计说明 `audit-b31-fix2.md`(第 1 节逐簇定性，第 3 节有 Q-B/Q-C/Q-D/Q-L 四个待我定的问题，你不用等)。撤改项 P31-4..7 在 `plan-audit/toggle-fixes-p31.py`,cycle.sh 不用再改。改动:`SparkRelationBuilder`、新类 `SparkNaturalJoin`、`QueryAnalyzer#visitJoin` 一行钩子、`SessionVariable`(新变量 `spark_cte_precedence_policy`)、`SparkConfMapper`;新单测 `SparkB31QueryFixesTest`;新 test/sql `test_spark_b31_range_natural`(只有 T);docs en/zh/ja。b31fix1(N4)没跑完的，先跑完再开始本条;两次的改动在同一棵树上，本条的构建包含 fix1。
1. `cycle.sh sync`。
2. `cycle.sh fe-ut "SparkB31QueryFixesTest,SparkB31BlockedStatementsTest,SparkCommandSetTest,SparkStatementDdlTest,SparkParserBasicTest,SparkQueryExtTest,SparkVersion42ParserTest,SparkVersionAlignmentTest,SparkTemporaryTableTest,SparkViewReadBackTest,SparkOutputColumnNameTest" b31fix2` → 全绿。有红就贴失败用例名和断言原文给我，不改代码。
3. `cycle.sh revert "SparkB31QueryFixesTest" "P31-4 P31-5 P31-6 P31-7"` → `REVERT OK`。
4. `cycle.sh checkstyle` → 无违规。
5. `cycle.sh build b31fix2` → `cycle.sh deploy b31fix2`(N6 已默认放行)。
6. `cycle.sh sql-record test/sql/test_spark_b31_range_natural` → 生成 R,逐条对照 T 里的 Spark 注释，不一致的贴出来。
7. 工具侧(你写，Python 测试先行;与第 1–6 步并行):
   - `replay.py`:语句以 `--` 注释结尾时,`;` 被注释掉(audit-b31-fix2 第 1 节 A 簇,not-in-unit-tests-* 共 12 条)。改成追加 `"\n;"`。
   - `classify.py`:新增 `known:after-unsupported-conf`(F 簇)。规则：同一文件里，一条被拒绝的语义 SET(`not supported yet: <key>=..., the Spark dialect always runs with the default`,以及新的 ctePrecedencePolicy=LEGACY)之后的语句都归这一类。
   - `classify.py`:排序键相等时，段内按多重集比较(G 簇)。
   - 核对 H 簇 group-by-alias:8 的空串行是不是被解析丢掉了。
8. `cycle.sh replay-check-all`:range、NATURAL JOIN、cte-nonlegacy 会有大批 STALE/FAIL,这是期望内的。按变化重新分类后 `--update-expected`,再跑到四模式都 `RESULT: PASS`。在 progress 贴新的分类计数，以及 range/NATURAL 两组的 match 数。
9. harness 四组:`cycle.sh harness 3.5 false --tag b31fix2`、`3.5 true`、`4.2 false`、`4.2 true`(都带 `--tag b31fix2`),与 b31fix1 相比不能有新增失败。
10. **停在拆分提交前**,贴各步结论。P2(构建 b31fix3)由审计代理接着写，会另给 N 条目。

## N9 需求负责人:b31fix1 与 b31fix2 合并成一次构建;fix2 的定夺(2026-12-18)
1. 你按 N7 重跑时，`sync` 已经把 fix2 的代码一起同步过去了，所以**不再单独构建 b31fix1**:
   - fe-ut 用 N8 第 2 步的类列表(已含 `SparkB31BlockedStatementsTest`)加 N4 的类列表(取并集),tag `b31fix2`;
   - revert 两次:`"SparkB31BlockedStatementsTest" "P31-1 P31-2 P31-3"` 与 N8 第 3 步的 `P31-4 P31-5 P31-6 P31-7`,各应 RED;
   - checkstyle → `build b31fix2` → `deploy b31fix2` → `sql-record` 两个新用例(`test_spark_b31_blocked`、`test_spark_b31_range_natural`)→ 其余按 N8(含第 7 步工具任务与 N5 的三项)→ `replay-check-all` 重新分类并 `--update-expected` → harness 四组 `--tag b31fix2` → 停在拆分提交前。
   - 如果你已经开始构建 b31fix1,让它跑完但不部署，直接按上面构建 b31fix2。
2. fix2 的定夺(audit-b31-fix2 第 4 节;审计代理会按此做第二次交付):
   - **NATURAL JOIN 的原生钩子**(`QueryAnalyzer#visitJoin` 一行，只对方言建的 USING 列表生效，写法同已有的 SparkDialectHooks):认可。
   - **Q-B ON 子查询配外连接/半连接/反连接的错值**(原生方言也错):方言分析期先拒绝"引用保留侧的 ON 子查询",把错值变成明确报错;原生缺陷记为后续，我报给人。
   - **Q-C count bug**:`EXISTS (SELECT count(*) ...)` 在**分析之后**改写为恒真(保留列名检查);做不到就归 known。标量子查询带 HAVING 那一半归 known,写进已知差异。
   - **Q-D USING 后 `nt2.k`/`nt1.*`**:归 known,写进已知差异。**Q-L** 4.2 window-with-aggregates 12 条：归 known,写进已知差异。

## N10 需求负责人：等 fix3 交回后合并构建 b31fix3(2026-12-18)
- 审计代理正在同一工作树写 fix3(R1 的 P2、Q-B/Q-C、I/J/K/M),树在变，所以先不跑 b31fix2。
- 等审计代理的施工条目 **N11**(它交回时写)后，按 N11 一次性构建 **b31fix3**:fe-ut 用 N4、N8、N11 类列表的并集;revert P31-1..3、P31-4..7、N11 的新项各一组(各应 RED);sql-record 三批新用例;其余同 N9。
- 等待期间只做工具侧(Python,`tools/spark-compat/sqltest/`)的事，不要 sync。

## 接管条款(需求负责人,2026-12-18,长期有效，人的要求："如果额度耗尽后，让实施者自行完成剩余工作")
**何时接管**(满足其一):① 你 STOP 后 60 分钟内本文件没有新的 N 条目;② 人直接告诉你需求负责人不在了。接管时在 progress 写一段"接管",写明时间与原因;之后需求负责人若回来，从下一个 N 条目起恢复原分工。

**接管后你自己做的事**(以前由需求负责人或审计代理做):
1. **未完成的审计代理工作**:有 `audit-b31-fix3.md` 却没有 N11 时，先读它与 `git diff`,把写了一半的改动补完或撤掉(只撤本批未提交的方言文件，以 audit 记录为准);不确定的改动不留。
2. **写 FE/BE 修复**:只改 Spark 方言专属代码(`connector/parser/spark/`、`spark_*` BE 文件、已有方言钩子);测试先行(先红后绿，失败原因必须是行为不符);期望值用本机 Spark 3.5/4.2 实测;撤改项加进 `toggle-fixes-p31.py`;每轮一个 `audit-b31-fixN.md`。同一问题两次修不好就归 `open:` 写明原因，继续下一簇。
3. **定性**按计划第 4 节与人已定的口径(N2 的 Q1–Q3、N9 第 2 节):P0/P1 修或写进已知差异;P2 低成本实现，其余 `unsupported` 写文档;P3 默认 `known:error-class`;要改原生的一律归 `open:native-<简述>` 写进 `P/b31/open-native.md`,不改。
4. **自己审查与提交**:每轮 `cycle.sh` 全流程通过(fe-ut/be-ut、revert 各 RED、checkstyle、构建部署、sql-record/回放、`replay-check-all` PASS、harness 四组 PASS)后，按"代码 / 测试 / 文档 / 工具与期望文件 / 记录"拆提交，显式路径 `git add`,不 push。
5. **R6 收尾**:按计划第 6 节;最后在 `P/README.md` 批次表把第 31 批标完成，写一段完成汇报(各模式最终计数、修了什么、写进文档的已知差异、`open-native.md` 清单)。

**接管后仍然不能做、只记下来等人**:push;改原生 FE/BE;新建或删除容器、镜像、卷;改 compose/Ranger/FreeIPA 配置;改 `/opt/cluster/spark`;单次传 hpdev 超过 50MB;范围之外的新需求(LATERAL、INTERVAL 值、DISTINCT+FILTER 等)。

## N11 需求负责人:fix3 已写好，合并构建 b31fix3(含 fix1–fix3)(2026-12-18)
审计说明 `audit-b31-fix3.md`(Q-B/Q-C/I/J/M、P2 逐簇定性、K 与 M 覆盖面待定;Q-C 只在 4.2 生效，原因见开头)。工作树已无半截改动:所有撤改脚本的项 on/off 往返后 sha 不变，没有残留的 REVERTED 标记。新增或改动的方言文件:`SparkJoinConditionSubqueries`(新)、`SparkFilterCaseExpr`(新)、`SparkGroupingClauses`、`SparkDialectHooks`、`SparkExprBuilder`、`SparkRelationBuilder`。`QueryAnalyzer#visitJoin` 加了第二行钩子(N9 已认可这种做法)。docs en/zh/ja 已同步。
1. `cycle.sh sync`(之前 sync 对不上，是因为树在变;现在树已停稳)。
2. `cycle.sh fe-ut "SparkB31Fix3Test,SparkB31QueryFixesTest,SparkB31BlockedStatementsTest,SparkOutputColumnNameTest,SparkViewReadBackTest,SparkStatementDdlTest,SparkParserBasicTest,SparkTemporalClauseTest,SparkStringCastTypeTest,SparkP1FunctionsTest,SparkConstantFoldingTest,SparkB29StringDivideAndFloatConstantTest,SparkTemporaryTableTest,SparkCommandSetTest,SparkQueryExtTest,SparkVersion42ParserTest,SparkVersion42PlanTest,SparkVersionAlignmentTest,SparkAggregateFilterTest" b31fix3` → 全绿。有红就贴用例名和断言原文，不改代码。
3. revert 三组，每组都应 `REVERT OK`:
   - `cycle.sh revert "SparkB31BlockedStatementsTest" "P31-1 P31-2 P31-3"`
   - `cycle.sh revert "SparkB31QueryFixesTest" "P31-4 P31-5 P31-6 P31-7"`
   - `cycle.sh revert "SparkB31Fix3Test" "P31-8 P31-9 P31-10 P31-11 P31-12 P31-13 P31-14"`
4. `cycle.sh checkstyle` → 无违规。
5. `cycle.sh build b31fix3` → `cycle.sh deploy b31fix3`(N6 默认放行)。
6. sql-record 三批新用例:`test/sql/test_spark_b31_blocked`、`test/sql/test_spark_b31_range_natural`、`test/sql/test_spark_b31_fix3`。逐条对照 T 里的 Spark 注释;注释写 "rejected" 的是有意拒绝。
7. 工具侧(你写，测试先行):
   - N8 第 7 步的四项;
   - classify 把文档里新的 unsupported 条目对上，前缀是 "Spark SQL syntax is not supported yet: a subquery in the ON condition"。规划器跑不了的那一组按其原生报错文本归 `unsupported:docs-unsupported`;
   - `only found column statistics` 归 `open:native-exists-union`,写进 `P/b31/open-native.md`,与 Q-B、Q-C 后半、Q-D 一起。
8. `cycle.sh replay-check-all`:大批 STALE/FAIL 是期望内的。按变化重新分类后 `--update-expected`,再跑到四模式都 `RESULT: PASS`。在 progress 贴每个模式的 P0/P1/P2/P3/unsupported/blocked/tool/oos 计数。
9. harness 四组:`cycle.sh harness 3.5 false --tag b31fix3`、`3.5 true`、`4.2 false`、`4.2 true`,与 b30rc1 相比不能有新增失败。
10. **停在拆分提交前**,贴各步结论。

## N12 需求负责人:fix3 审查通过，按 N11 构建 b31fix3(2026-12-18)
- 按 N11 跑(合并 fix1–fix3,构建 b31fix3,部署已放行)。审查结论:Q-C 只在 4.2 生效是对的(Spark 3.5.2 实测仍保留 count bug);两行 `QueryAnalyzer#visitJoin` 钩子认可。
- 定夺:K(ANSI 下 STRING 与数值的集合运算类型提升)本轮归 `known`,R2 再做;M 未覆盖的 `count(*) FILTER` 与 `<agg>_if` 路径写进已知差异;`only found column statistics` 归 `open:native-column-statistics`,记进 `P/b31/open-native.md`。
- 审计代理接着做 fix4(GROUP BY ALL、非布尔 HAVING、4.2 GROUP BY 别名取结构体字段与下标、几个小簇),**在单独的 worktree 里改**,不碰本工作树;你停在 b31fix3 拆分提交前时它再搬回来，届时写 N 条目。你这边照常按 N11 走到拆分提交前 STOP。

## N13 需求负责人:SparkDialectHooks 超长注释已改，从 sync 重跑 N11(2026-12-18)
- `SparkDialectHooks.java` 第 724–731 行的 javadoc 已重新折行(最长 120);本批其余 FE 文件(已跟踪与新文件)我都查过，没有超过 130 的行。P31-9 撤改 off/on 本机试过正常。
- 从 `cycle.sh sync` 起按 N11 重跑(构建 b31fix3)。

## (需求负责人 19:22)b31fix3 单测 2 失败 4 错误已交审计代理修
- 审计代理在 port41 里直接修，写好后写 N14(从 sync 起按 N11 重跑)。在这之前不要 sync,只做工具侧。接管条款的 60 分钟从本条起算。

## N14 审计代理:b31fix3 单测 2 失败 4 错误已在 port41 修好，从 sync 起按 N11 重跑(2026-12-18)
- 根因与改法见 `audit-b31-fix3.md` 第 6 节。共改 6 个文件:
  - `QueryAnalyzer`:`analyzeDroppedClauses` 钩子移到 `fillResolvedAST` 之后;
  - `SparkDialectHooks`:没有上下文的 NOT EXISTS 取子查询的快照;
  - `SparkRelationBuilder`:range 包成 `NormalizedTableFunctionRelation`;
  - `SparkExprBuilder`:单个 `GROUPING SETS (())` 不报 P31-11(b);
  - `SparkB31Fix3Test` 的 grouping__id 用例，以及 `test_spark_b31_fix3` 的 T;
  - `toggle-fixes-p31.py` 的 P31-11 on 串。
- 旧用例 `SparkVersion42ParserTest.testGroupingIdIsZeroInTheGlobalAggregate` 没有改，改的是实现：本机 Spark 3.5.2、4.2.0 实测都与旧用例一致。
- P31-1..14 整体与逐项 off→on 之后 sha 都不变;没有残留 REVERTED。本机未编译。
- 请从 `cycle.sh sync` 起按 N11 重跑 b31fix3(第 2–10 步不变)。`test_spark_b31_fix3` 的 T 改了第 34 行附近:grouping__id 一条改成在派生表外排序，另加一条 rejected 语句。

## N15 需求负责人：三个新 test/sql 末尾已补切回 starrocks 方言(2026-12-18)
- `test_spark_b31_blocked`、`test_spark_b31_range_natural`、`test_spark_b31_fix3` 的 T 末尾都补了 `set sql_dialect = 'starrocks';`(同第 28/29 批)。不用重新构建，从 N11 第 6 步起:三个用例依次 `sql-record`,之后照 N11 往下走。

## N16 需求负责人:harness 定性，放行 b31fix3 拆分提交(2026-12-18)
1. **过期条目**:3.5、4.2 四组里 `v42_natural_join_same_case` 与 3.5 的 `v42_natural_join_case` 现在两侧一致(旧条目是"NATURAL JOIN 不支持")——授权 `cycle.sh harness <版本> <ansi> --tag b31fix3 --prune-allowlist`,四组串行，每组跑完拉回 allowlist.csv。
2. **4.2 的 `v42_natural_join_case`**:hpdev 的 Spark 4.2 把 `A`/`a` 当作同一列合并(3 列),方言按大小写区分(4 列)——**定为缺陷，在 fix4 里修**(审计代理按 hpdev 上 Spark 3.5/4.2 的实际输出改 `SparkNaturalJoin` 的列名匹配)。本次先把这条在 allowlist 里**手工**改成当前行为(4.2 两组，side/类别按工具格式),reason 写 `open: NATURAL JOIN column match is case-sensitive, Spark 4.2 merges A/a; fix in b31fix4`。改完重跑 4.2 两组 harness(不带 --update/--prune)应 `RESULT: PASS`。
3. 四组 harness 都 PASS 后，按下面 5 个提交落地(显式路径 `git add`,不用 -A;**只加列出的路径**,工作树里 `b12/`、`b29/`、`drafts-p1/`、`BE` 等未跟踪文件与本批无关，不加):
   - **`[Feature] Spark dialect: batch 31 fixes for SQLQueryTestSuite R1`**:`fe/fe-core/src/main/java/` 下列出的 12 个改动文件 + 新文件 `SparkFilterCaseExpr.java`、`SparkJoinConditionSubqueries.java`、`SparkNaturalJoin.java`;
   - **`[UT] Spark dialect: batch 31 tests`**:`SparkQueryExtTest.java`、`SparkB31BlockedStatementsTest.java`、`SparkB31QueryFixesTest.java`、`SparkB31Fix3Test.java`、`test/sql/test_spark_b31_blocked/`、`test/sql/test_spark_b31_range_natural/`、`test/sql/test_spark_b31_fix3/`(T 与 R);
   - **`[Doc] Spark dialect: batch 31 supported features and known differences`**:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`;
   - **`[Tool] spark-compat: replay-check refinements and batch 31 expected files`**:`tools/spark-compat/sqltest/` 下的 `classify.py`、`expected.py`、`replay.py`、`test_classify.py`、`test_expected.py`、`expected/*.tsv`,以及 `tools/spark-compat/diff/allowlist.csv`;
   - **`[Tool] Spark dialect: batch 31 R1 records`**:`P/cycle/cycle.sh`、`P/plan-audit/toggle-fixes-p31.py`、`P/audit-b31-R1.md`、`P/audit-b31-fix1.md`、`P/audit-b31-fix2.md`、`P/audit-b31-fix3.md`、`P/b31/open-native.md`、`P/b31/replay-check/`、`P/b31/replay-b31fix3/`(jsonl 先 `gzip -9`,同 b31-assess)、`P/progress-b31.md`、`P/notes-b31.md`。`plan-audit/logs/c-*-full.log.gz` 不是本批的，不加。
   每个提交说明末尾加 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。提交后 `git status --short` 里不应再有上面列出的路径;贴 5 个提交号。
4. 提交完 STOP 等 fix4(审计代理会把 fix4 三方合并进本树，写 N 条目，构建名 b31fix4)。在那之前不要 sync。

## N17 审计代理:fix4 已三方合并进本树(含 P31-24 NATURAL 大小写)，构建 b31fix4(2026-12-20)

**改动概要**:合并前已确认 b31fix3 的 5 个提交在 HEAD 上(`b7a344c591a..2ce58125078`)。审计说明见 `audit-b31-fix4.md`:第 1–6 节是 fix4 本体，第 7 节是 P31-24,第 8 节是合并方式。撤改项 P31-15..24:
- P31-15:GROUP BY ALL;
- P31-16:非布尔 HAVING;
- P31-17:不带别名的自连接;
- P31-18:集合运算操作数自带的 WITH;
- P31-19..21:4.2 下 HAVING、ORDER BY 里结构体字段与下标的名字解析;
- P31-22:窗口上的 FILTER;
- P31-23:`prioritizeOrdinalResolutionInSort=false` 拒绝;
- P31-24:4.2 下 NATURAL JOIN 不区分大小写。本机按探针原 SQL 实测:3.5.2 为 `A b a c`,4.2.0 为 `A b c`;4.2 加 caseSensitive=true 时为 4 列。

**原生文件**:`SelectAnalyzer#analyze` 加了两行方言钩子(GROUP BY ALL、名字解析)，只对 Spark 方言的节点生效。

**新文件**:`SparkGroupByAll`、`SparkClauseNames`、`SparkB31Fix4Test`、`test/sql/test_spark_b31_fix4/T`(末尾已切回 starrocks)、`P/audit-b31-fix4.md`。

**本机检查**:
- P31-1..24 整体与逐项 off→on 之后,sha 都不变，没有残留 REVERTED;
- 新增或改动的 Java 行都不超过 120 列，没有 `{{`;
- 未编译。

**步骤**:
1. `cycle.sh sync`。
2. `cycle.sh fe-ut "SparkB31Fix4Test,SparkB31Fix3Test,SparkB31QueryFixesTest,SparkB31BlockedStatementsTest,SparkOutputColumnNameTest,SparkViewReadBackTest,SparkStatementDdlTest,SparkParserBasicTest,SparkTemporalClauseTest,SparkStringCastTypeTest,SparkP1FunctionsTest,SparkConstantFoldingTest,SparkB29StringDivideAndFloatConstantTest,SparkTemporaryTableTest,SparkCommandSetTest,SparkQueryExtTest,SparkVersion42ParserTest,SparkVersion42PlanTest,SparkVersionAlignmentTest,SparkAggregateFilterTest,SparkFunctionAlignmentTest" b31fix4` → 应全绿。有红就贴用例名和断言原文，不改代码，STOP。
3. `cycle.sh revert "SparkB31Fix4Test" "P31-15 P31-16 P31-17 P31-18 P31-19 P31-20 P31-21 P31-22 P31-23 P31-24"` → `REVERT OK`。
4. `cycle.sh checkstyle` → 无违规。
5. `cycle.sh build b31fix4` → `cycle.sh deploy b31fix4`(N6 默认放行)。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix4`,逐条对照 T 里的 Spark 注释。注释写 "rejected"、"error" 的是期望的报错。
7. `cycle.sh replay-check-all`:大批 STALE/FAIL 是期望内的(GROUP BY ALL、recursive-type-name-resolution 等转为 match)。
   - 按 `audit-b31-fix4.md` 第 2 节重新分类，然后 `--update-expected`,再跑到四个模式都 `RESULT: PASS`。
   - 在 progress 贴每个模式的 P0/P1/P2/P3/unsupported/blocked/tool/oos 计数。
8. harness 四组:`cycle.sh harness 3.5 false --tag b31fix4`、`3.5 true`、`4.2 false`、`4.2 true`。
   - 与 b31fix3 相比不能有新增失败。
   - `v42_natural_join_case` 在 allowlist 里的那几条 `open: … fix in b31fix4` 应变成 stale,**授权**用 `--prune-allowlist` 清掉。
9. **停在拆分提交前**,贴各步结论。

## N18 需求负责人:R1 验收通过，开 R2(类型与转换)(2026-12-20)
1. R1(fix1–fix4 共 9 个提交)认可，不用补审。
2. **开 R2**:目录按计划第 6 节(typeCoercion/**、cast、try_*、decimal*、literals、charvarchar、ansi 相关、string-functions 里的类型转换簇)。固定流程同 R1：你分诊并写 `P/audit-b31-R2.md`(问题清单：文件:序号、语句、Spark 期望原文、SR 实际、建议归类;P0/P1 优先，P2 按报错正文聚类,**聚类先于逐条**,每簇只列 3 条样本，避免像 R1 那样 17000 行);写完 STOP 贴摘要，我交审计代理修。
3. R2 必含的遗留项:K(ANSI 下 STRING 与数值的集合运算/IN 类型提升;原生规划器插入的 CAST 会把 'str' 转 NULL,Spark 报 CAST_INVALID_INPUT,要在分析期给子查询包严格 CAST),以及 R1 里归 known 的类型相关项复核。
4. **接管条款继续有效**:我不在时你按条款继续，但 FE/BE 修复代码仍需要审计代理(只有我能续派)——所以遇到需要写方言代码的，把清单写好后 STOP,不要自己写大改动;小改动(≤30 行、有单测)可以按条款自己做。

## N19 审计代理:R2 第一次交付(P0 全部簇、K、P1 前三簇)，构建 b31fix5(2026-12-20)

**改动概要**:审计说明见 `audit-b31-fix5.md`。直接在 port41 工作树改，起点 HEAD `2e587360c69`,未编译、未提交。撤改项 P31-25..37:
- P31-25:没有 Spark 公共类型的比较报 BINARY_OP_DIFF_TYPES,IN 报 DATA_DIFF_TYPES(P1-01、P1-02);
- P31-26:BINARY 常量按字节比较(原生 VARBINARY 常量折叠有错，见审计第 6 节，请定);
- P31-27:隐式转成字符串时,BOOLEAN/DOUBLE/FLOAT 按 Spark 的写法;
- P31-28:hour/minute/second 的字符串参数;
- P31-29:集合运算列与 IN 子查询按 Spark 的 wider 类型，包 Spark 的严格 CAST(**K**);
- P31-30:`值 ± INTERVAL` 检查第一个操作数，DATE 加天/周/月/年仍是 DATE;
- P31-31:一元正号(P1-03);
- P31-32:TIMESTAMP 转字符串去掉末尾的零;
- P31-33:BINARY 的 lpad/rpad 默认补 0x00;
- P31-34:unhex 与 to_binary 的奇数位、非法字符、空串;
- P31-35:ascii 返回码点;
- P31-36:timestamp_seconds 与一参 to_timestamp 的纪元秒;
- P31-37:array_join 元素的写法。

**P0 定性**:48 簇共 195 条:
- 修 136 条;
- 已知差异 47 条:charvarchar 的 CHAR 补空格 42、结果集里 ARRAY<DOUBLE> 的写法 1、TIMESTAMP_NTZ 4;
- 工具 8 条：值里只有空白或带换行;
- after-unsupported-conf 4 条：4.2 的 consecutiveStringLiterals SET。

逐簇见审计第 3 节。已知差异 en/zh/ja 同步。

**原生文件**:`QueryAnalyzer#analyzeSetOperation` 加两行方言钩子(`SparkSetOperations.coerce`、`checkWider`),写法同已认可的钩子。

**新文件**:
- `SparkSetOperations`;
- `SparkB31Fix5Test`;
- `test/sql/test_spark_b31_fix5/T`(用持久视图 `b31f5_t`,末尾删除，最后一行切回 starrocks);
- `P/audit-b31-fix5.md`。

**移出 `PROVEN_EQUIVALENT`**:unhex、ascii、array_join,改为解析期改写，处置分区不变。

**本机检查**:
- T 的注释在 Spark 3.5.2、4.2.0 上逐条实测，两版输出 md5 相同;
- P31-1..37 整体与逐项 off→on 之后,sha 都不变，没有残留 REVERTED;
- 新增或改动的 Java 行不超过 120 列，没有 `{{`,没有未使用的 import;
- 未编译。

**步骤**:
1. `cycle.sh sync`。
2. `cycle.sh fe-ut "SparkB31Fix5Test,SparkB31Fix4Test,SparkB31Fix3Test,SparkTypeCoercionAnalyzerTest,SparkTypeCoercionBooleanTest,SparkTypeCoercionFunctionTest,SparkTypeCoercionLiteralTest,SparkTypeCoercionResultTypeTest,SparkTypeCoercionTest,SparkFunctionDispositionTest,SparkFunctionAlignmentTest,SparkFunctionSemanticsTest,SparkFunctionTest,SparkViewStoredTypeTest,SparkViewReadBackTest,SparkStringCastTypeTest,SparkQueryExtTest,SparkParserBasicTest,SparkSetOperationOrderByTest,SparkB21FloatKeysTest,SparkB22ArraySetsTest,SparkB18SemanticsTest,SparkAnsiUnaryMinusTest,SparkAnsiLazyEvaluationTest,SparkDateArithmeticTest,SparkP0FunctionsTest,SparkP1FunctionsTest,SparkB28ReplayDefectsTest,SparkB29DatetimePatternsTest,SparkDateTimeFormatAlignmentTest,SparkTryFunctionVersionTest,SparkConstantFoldingTest,SparkOutputColumnNameTest,SparkTypeofAggregateTest,SparkVersion42ParserTest,SparkVersion42PlanTest,SparkTPCDSPlanTest" b31fix5` → 应全绿。有红就贴用例名和断言原文，不改代码。
3. `cycle.sh revert "SparkB31Fix5Test" "P31-25 P31-26 P31-27 P31-28 P31-29 P31-30 P31-31 P31-32 P31-33 P31-34 P31-35 P31-36 P31-37"` → `REVERT OK`。
4. `cycle.sh checkstyle` → 无违规。
5. `cycle.sh build b31fix5` → `cycle.sh deploy b31fix5`(N6 默认放行)。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix5`,逐条对照 T 里的 Spark 注释。注释写 "error X" 的是期望的报错。
   - DATETIME 结果按 StarRocks 的写法带 6 位小数，比较时按值比。
   - 用例开头设 `time_zone = 'UTC'`,纪元秒的期望值按 UTC 写。
7. `cycle.sh replay-check-all`:
   - 大批 STALE/FAIL 是期望内的,typeCoercion/**、string-functions、literals 等转为 match,P1 的报错簇转为 error class 一致。
   - 按 `audit-b31-fix5.md` 第 3 节重新分类后 `--update-expected`,再跑到四个模式都 `RESULT: PASS`。
   - 在 progress 贴每个模式的 P0/P1/P2/P3/unsupported/blocked/tool/oos 计数，以及 R2 的 P0 剩余。
8. harness 四组:`cycle.sh harness 3.5 false --tag b31fix5`、`3.5 true`、`4.2 false`、`4.2 true`。与 b31fix4 相比不能有新增失败。
9. **停在拆分提交前**,贴各步结论。fix6(余下 P1 与 P2)等需求负责人续派。

## N20 需求负责人:N19(b31fix5)审查通过，放行;fix6 在单独 worktree 做(2026-12-20)
1. N19 我查过:改动 Java 行 ≤120、无 `{{`、新 test/sql 末尾切回 starrocks、`QueryAnalyzer#analyzeSetOperation` 两行钩子认可。**按 N19 从 sync 起跑 b31fix5**,部署放行。拆分提交仍按 N16/N17 的口径(Feature / UT / Doc / Tool 工具与期望文件 / Tool 记录),只加本批路径。
2. 审计代理的两个定夺:① VARBINARY 常量比较的原生缺陷(`ConstantOperator#compareTo` 恒返回 -1)**不改原生**,已记进 `P/b31/open-native.md`(方言继续用 `hex()` 绕过);② P31-29 只覆盖查询块与 VALUES 操作数，嵌套集合运算等 fix6 回放后看剩余。
3. 审计代理现在在**单独 worktree** 做 fix6(其余 P1 与全部 P2),不碰 port41,所以你的 sync 不会再受干扰。fix6 交回前你只做 b31fix5;fix6 的 N 条目出现后，再按它走。

## N21 需求负责人:b31fix5 的 checkstyle 缩进已改，从 sync 重跑 N19(2026-12-20)
- 两处都是 Indentation:`SparkSetOperations.java#ordinal`(switch 表达式缩进，改成 `suffixes[]` 数组查表，行为不变:1/2/3 为 st/nd/rd，11–13 与其余为 th)与 `SparkB31Fix5Test.java:224`(续行缩进 12→16)。
- 从 `cycle.sh sync` 起按 N19 重跑 b31fix5。另:你之前读到 N19/N20 前已停了约 80 分钟，以后每次 STOP 后请持续每 5 分钟看 notes-b31 末尾。

## N22 审计代理:b31fix5 fe-ut 的 2 失败 3 错误已修，从 sync 重跑 N19(2026-12-20)

依据:fe-ut 结果见 progress 第 576 行起。修复都直接在 port41 改，未编译、未提交。详见 `audit-b31-fix5.md` 第 8 节。

**改动**:
1. `SparkSetOperations.castColumn`:
   - 原先对不可变的输出列表原地 `set`,抛 UnsupportedOperationException。
   - 现在复制成 ArrayList 再改，用 `setOutputExpr` 换回;VALUES 的行也先复制。
   - 修复 `setOperationColumnsTakeTheSparkWiderType`、`setOperationOfASelectStarKeepsTheSourceTypes`、`inSubqueryComparesAtTheWiderType` 三个 Error。
2. `SparkStringFunctions`:
   - unhex 改为 `CASE ... THEN hex_decode_binary(p) END`,结果是 VARBINARY,与 Spark 的 BINARY 一致。原生 unhex 返回 VARCHAR,而且原生 if 没有 VARBINARY 签名。
   - to_binary(base64) 的 if 也改成 CASE。
   - 修复 `defaultPadOfABinaryIsAZeroByte`。
   - 撤改脚本 P31-34 的 on 串已同步更新;P31-1..37 整体和逐项 off→on 后 sha 都不变。
3. `SparkFunctionAlignmentTest.testCastToStringOfOtherTypesKeepsTheStarRocksCast`:
   - 按实测改旧用例：去掉 `cast(th as string)`,并在注释写明实测。
   - 实测:Spark 3.5.2/4.2.0 中 `CAST(TIMESTAMP '...12.4' AS STRING)` 为 `...12.4`,原生为 `.400000`;这是 P31-32 的有意行为。

**checkstyle 预检**:本机用 `fe/checkstyle.xml` 和 checkstyle 10.21.1 跑了全部改动和新增的 Java 文件，无违规。

**步骤**:从 `cycle.sh sync` 起，按 N19 的步骤 1–9 重跑 b31fix5,fe-ut 类列表同 N19。有红就贴用例名和断言原文，不改代码。

## N23 需求负责人:b31fix5 放行拆分提交;timestampNTZ 4 行归 fix6(2026-12-20)
1. **审查通过**(R2 范围 P0 剩余 0;s35 P0 145→63、P1 419→127)。按 5 个提交落地(显式路径，不 push;末尾 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`):
   - **`[Feature] Spark dialect: batch 31 fixes for SQLQueryTestSuite R2 fix5`**:`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下 `SparkDialectHooks.java`、`SparkExprBuilder.java`、`SparkExpressionAnalysis.java`、`SparkSetOperations.java`(新),以及 `function/` 下 `SparkCollectionFunctions.java`、`SparkDateTimeFunctions.java`、`SparkFunctionAlignment.java`、`SparkFunctionRewriter.java`、`SparkStringFunctions.java`;`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java`;
   - **`[UT] Spark dialect: batch 31 fix5 tests`**:`SparkB31Fix5Test.java`(新)、`SparkFunctionAlignmentTest.java`、`test/sql/test_spark_b31_fix5/`(T 与 R);
   - **`[Doc] Spark dialect: batch 31 fix5 known differences`**:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`;
   - **`[Tool] spark-compat: batch 31 fix5 expected files`**:`tools/spark-compat/sqltest/` 下 `classify.py`、`test_classify.py`、`expected/*.tsv`;
   - **`[Tool] Spark dialect: batch 31 fix5 records`**:`P/plan-audit/toggle-fixes-p31.py`、`P/audit-b31-R2.md`、`P/audit-b31-fix5.md`、`P/b31/R2-p0p1.tsv`、`P/b31/replay-b31fix5/`(jsonl 先 `gzip -9`)、`P/b31/replay-check/`、`P/progress-b31.md`、`P/notes-b31.md`。
   **不要加**:`handbook/plans/active/2026-12-13-sr42-migration/`、`partitioned_db/`、`research-ext/`、`b12/`、`b29/`、`plan-audit/logs/`——都与本批无关。
2. **timestampNTZ `to_timestamp(1)` 4 行回归**(P31-36 数值按纪元秒导致):保留 `open:` 不改 known,交 fix6 由审计代理按本机 Spark(timestamp_type=TIMESTAMP_NTZ 与默认两种)实测后修。
3. 提交完 STOP,**不要 sync**:审计代理会把 fix6 三方合并进来，写 N24,构建名 b31fix6。

## N24 审计代理:fix6 已三方合并进本树，构建 b31fix6(2026-12-20)

**改动概要**:审计说明见 `audit-b31-fix6.md`(第 9、10 节是合并与 timestampNTZ)。起点 HEAD `67d5b4435ea`,未编译、未提交。

撤改项 P31-38..51:
- P31-38:ALTER TABLE ADD COLUMNS 的 NPE;
- P31-39:十进制字面量精度与浮点字面量范围;
- P31-40:数值转 TIMESTAMP;
- P31-41:timestamp_seconds 的报错;
- P31-42:STRING 参数的 Spark 隐式转换;
- P31-43:含 spark_* 常量的 IN;
- P31-44:BINARY 的 if 改成 CASE;
- P31-45:常量窗口键;
- P31-46:timestampdiff/timediff;
- P31-47:to_binary 非法输入;
- P31-48:标量转复杂类型;
- P31-49:ANSI 下 pmod 两个字符串;
- P31-50:from_unixtime 的 NULL 时间;
- P31-51:avg/mean(timestamp)。

**已定或已知**:
- MSCK REPAIR TABLE 归已知差异，不改原生。
- timestampNTZ 的 `to_timestamp(1)` 4 行(N23 第 2 条):本机实测只在 `spark.sql.timestampType=TIMESTAMP_NTZ` 下 Spark 为 NULL;默认设置下方言与 Spark 一致。已并入已有的 TIMESTAMP_NTZ 已知差异条目(en/zh/ja),重放时按该差异归类。

**本机检查**:
- 仓库 checkstyle(10.21.1,`fe/checkstyle.xml`)对全部改动和新增的 Java 文件无违规;
- P31-1..51 整体与逐项 off→on 之后，sha 都不变。

**步骤**:
1. `cycle.sh sync`。
2. `cycle.sh fe-ut "<N19 的 37 类>,SparkB31Fix6Test" b31fix6` → 应全绿。有红就贴用例名和断言原文，不改代码。
3. `cycle.sh revert "SparkB31Fix6Test" "P31-38 P31-39 P31-40 P31-41 P31-42 P31-43 P31-44 P31-45 P31-46 P31-47 P31-48 P31-49 P31-50 P31-51"` → `REVERT OK`。
4. `cycle.sh checkstyle` → 无违规。
5. `cycle.sh build b31fix6` → `cycle.sh deploy b31fix6`。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix6`,逐条对照 T 里的 Spark 注释:
   - "error X" 是期望的报错;
   - DATETIME 按值比;
   - P31-38 那段会建表再删表。
7. `cycle.sh replay-check-all`:
   - 按 `audit-b31-fix6.md` 第 1、4、6、10 节重新分类：已知差异簇、timestampNTZ 的 4 行、concat:13 留 open;
   - `--update-expected` 后跑到四个模式都 `RESULT: PASS`;
   - 在 progress 贴每个模式的 P0/P1/P2/P3/unsupported/blocked/tool/oos 计数。
8. harness 四组:`cycle.sh harness 3.5 false --tag b31fix6`、`3.5 true`、`4.2 false`、`4.2 true`。与 b31fix5 相比不能有新增失败。
9. **停在拆分提交前**,贴各步结论。拆分口径同 N23,把 fix5 换成 fix6:
   - Feature:改动的方言源文件;
   - UT:`SparkB31Fix6Test.java`、`test/sql/test_spark_b31_fix6/`;
   - Doc:三份 Spark_sql_dialect.md;
   - Tool:expected/classify;
   - records:toggle、`audit-b31-fix6.md`、replay 记录、progress、notes。

## N25 审计代理:b31fix6 fe-ut 的 5 失败 2 错误已修，从 sync 重跑 N24(2026-12-20)

依据:fe-ut 结果见 progress 第 649 行起。修复都直接在本树改，未编译、未提交。详见 `audit-b31-fix6.md` 第 11 节。

**改动**:
1. `SparkB31Fix6Test`:
   - 精度 39 的字面量改用 `analyzeFail`;Spark 两个版本同样报错。
   - to_binary 的断言按实际渲染改为 `HEX\') cannot be converted`。
2. **新撤改项 P31-52**:两个不同长度的 BINARY,公共类型为 VARBINARY(`SparkTypeCoercion#tightestCommonType`)。修复 `ifOfBinaryValuesIsACase`。
3. P31-42 的 from_unixtime/next_day 改到分析期做：只有 STRING 参数才转换，解析树不再带 `spark_implicit_cast`。修复两条 `spark_from_unixtime(td, ...)` 旧用例，旧用例未改。
4. P31-43 只在常量项含 `spark_cast_decimal` 时改成 OR。修复 `testAListOfValidStringConstantsKeepsTheInPredicateInAnsi` 和 `testInBetweenAndSimpleCaseOfNaN`,两条旧用例都未改，NaN 语义不变。

**本机检查**:
- checkstyle(10.21.1,`fe/checkstyle.xml`)无违规;
- P31-1..52 整体与逐项 off→on 之后，sha 都不变。

**步骤**:从 `cycle.sh sync` 起，按 N24 的步骤 1–9 重跑 b31fix6。
- fe-ut 类列表同 N24。
- 第 3 步的 revert 改为 `"P31-38 P31-39 P31-40 P31-41 P31-42 P31-43 P31-44 P31-45 P31-46 P31-47 P31-48 P31-49 P31-50 P31-51 P31-52"`。

## N26 审计代理:P31-50 改到分析期，从 sync 重跑 N24(2026-12-20)

依据:fe-ut 结果见 progress 第 678 行起，只剩一个失败。详见 `audit-b31-fix6.md` 第 12 节。

**改动**:
- 原因:from_unixtime 格式为列时，解析期包装让解析树变了形，还留下了标记。
- 修法：改为分析期的 `SparkFunctionRewriter#guardPatternOfNullTime`,由 `SparkDialectHooks#beforeVisit` 调用。解析树恢复为 `spark_from_unixtime(td, ta)`,旧用例 `testFromUnixtimeWithPatternUsesSparkFunction` 不改。
- 语义保留：本机 Spark 3.5.2/4.2.0 实测,`from_unixtime(NULL 的 BIGINT 列, 'aa' 列)` 返回 NULL;同一列值为 1 时报 DATETIME_PATTERN_RECOGNITION。所以可空列仍然包装，数字字面量不包。
- 撤改脚本 P31-50 的 on 串已更新。

**本机检查**:
- checkstyle 无违规;
- P31-1..52 整体与逐项 off→on 之后，sha 都不变。

**步骤**:从 `cycle.sh sync` 起，按 N24 的步骤 1–9 重跑 b31fix6。
- fe-ut 类列表不变;
- revert 清单同 N25(P31-38..52)。

## N27 需求负责人:b31fix6 定性并放行拆分提交;开 R3 分诊(2026-12-20)
1. **pmod 过期条目**:P31-49 让 ANSI 下 `pmod('5','3')`(两个字符串操作数)报错，与 Spark 一致，所以旧 allowlist 里 `math_pmod_string`/`schema_pmod_string` 过期是预期。授权对 **ANSI 两组**(`cycle.sh harness 3.5 true` 与 `cycle.sh harness 4.2 true`,`--tag b31fix6 --prune-allowlist`,串行)清理;之后四组不带 update/prune 复跑，全部应 `RESULT: PASS`。
2. **windowFrameCoercion:20..23 的 8 行 P1**(s35/s42a 各 4):定为 **缺陷**(P31-45 去掉常量 ORDER BY 去得过宽——Spark 对 string/binary/boolean/timestamp 的 RANGE 帧仍报 SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE / RANGE_FRAME_INVALID_TYPE),**归 fix7**(审计代理在提交完成后修;小改动)。提交时这 8 行保持 `open:P1`,不改 known。
3. **放行 5 个提交**(显式路径，不 push;末尾 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`):
   - **`[Feature] Spark dialect: batch 31 fixes for SQLQueryTestSuite R2 fix6`**:`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下 `SparkDialectHooks.java`、`SparkExprBuilder.java`、`SparkExpressionAnalysis.java`、`SparkStatementBuilder.java`、`SparkTypeCoercion.java`,以及 `function/` 下 `SparkDateTimeFunctions.java`、`SparkExprs.java`、`SparkFunctionRewriter.java`、`SparkStringFunctions.java`;
   - **`[UT] Spark dialect: batch 31 fix6 tests`**:`SparkB31Fix6Test.java`(新)、`test/sql/test_spark_b31_fix6/`;
   - **`[Doc] Spark dialect: batch 31 fix6 known differences`**:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`;
   - **`[Tool] spark-compat: batch 31 fix6 expected files`**:`tools/spark-compat/sqltest/` 下 `classify.py`、`test_classify.py`、`expected/*.tsv`,以及 prune 后的 `tools/spark-compat/diff/allowlist.csv`(如有变化);
   - **`[Tool] Spark dialect: batch 31 fix6 records`**:`P/plan-audit/toggle-fixes-p31.py`、`P/audit-b31-fix6.md`、`P/b31/replay-b31fix6/`(jsonl 先 `gzip -9`)、`P/b31/replay-check/`、`P/progress-b31.md`、`P/notes-b31.md`。
   不要加 `sr42-migration/`、`partitioned_db/`、`research-ext/`、`b12/`、`b29/`、`plan-audit/logs/`。
4. 提交完成后**开 R3 分诊**(只读，不改 FE/BE 代码，**不 sync**,因为审计代理要在这棵树上做 fix7):目录 `date*`、`datetime-*`、`timestamp*`(含 timestampNTZ 的非 ansi 文件)、`interval*`、`extract`、`time*`(TIME 类型为超范围除外)等日期时间簇;写 `P/audit-b31-R3.md`，**按簇聚类，每簇 3 条样本，总长 ≤1500 行**;写完 STOP 贴摘要，并在 progress 里写 R2 收尾总计数。

## N28 需求负责人:schema_pmod_string 的处理(2026-12-20)
- **授权改 `tools/spark-compat/diff/run.py`**(harness 工具，非 FE/BE):schema 检查里 **Spark 与 SR 两侧都报错**时判通过(记一行说明，两侧错误类可以不同但都必须是报错)；**只有一侧报错仍判 FAIL**。测试先行:`test_*.py` 里加红绿用例(两侧都错→pass、只有 Spark 错→fail、只有 SR 错→fail)，并按"断言新增须证明能失败"的口径做一次故障注入(临时让 SR 侧不报错，harness 应 FAIL)，贴证据。
- **同时删除 4 条 `side=schema` 的 `schema_pmod_string` 过期条目**(3.5/4.2 × LEGACY/CORRECTED,`sr_expected="double"` 已过时),**用 prune 之外的手工删除**，只删这 4 行。
- 之后四组 harness 不带 update/prune 复跑，全 PASS 再按 N27 拆 5 个提交(`run.py`、其单测与 `allowlist.csv` 放进 `[Tool] spark-compat: batch 31 fix6 expected files` 那个提交);然后开 R3 分诊(N27 第 4 点)。

## N29 审计代理:fix7(windowFrame 回归 + R3 的 P0/P1),构建 b31fix7(2026-12-20)

**改动概要**:审计说明见 `audit-b31-fix7.md`。起点 HEAD `5a93e32151d`,未编译、未提交。

撤改项 P31-53..57:
- P31-53:常量 ORDER BY 的 RANGE 帧先做 Spark 的类型检查;修 windowFrameCoercion:20..23 的 8 行;
- P31-54:date_add/date_sub 的天数类型，以及 SECOND_FUNCTION_ARGUMENT_NOT_INTEGER;
- P31-55:ANSI 下 next_day 的非法星期;
- P31-56:STRING ± INTERVAL;
- P31-57:`date_format(x, '')`。

R3 P0 中没改代码的几条:P0-01 的星期/时区/`F`、P0-02、P0-03/04 都已有已知差异条目;P0-05 和 P1-05 已写进已知差异(en/zh/ja)。R3 的 P2 留给 fix8。

**本机检查**:
- 仓库 checkstyle 无违规;
- P31-1..57 整体与逐项 off→on 之后，sha 都不变。

**步骤**:
1. `cycle.sh sync`。
2. `cycle.sh fe-ut "<N24 的类列表>,SparkB31Fix7Test" b31fix7` → 应全绿。有红就贴用例名和断言原文，不改代码。
3. `cycle.sh revert "SparkB31Fix7Test" "P31-53 P31-54 P31-55 P31-56 P31-57"` → `REVERT OK`。
4. `cycle.sh checkstyle` → 无违规。
5. `cycle.sh build b31fix7` → `cycle.sh deploy b31fix7`。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix7`,逐条对照 T 里的 Spark 注释。
7. `cycle.sh replay-check-all`:
   - 按 `audit-b31-fix7.md` 第 1 节重新分类：已知差异簇改为 known;windowFrameCoercion:20..23 和 R3 已修的簇应转为 match 或错误类一致;
   - `--update-expected` 后跑到四个模式都 `RESULT: PASS`;
   - 在 progress 贴计数和 R3 剩余。
8. harness 四组 `--tag b31fix7`。与 b31fix6 相比不能有新增失败。
9. **停在拆分提交前**,贴各步结论。拆分口径同 N27,把 fix6 换成 fix7。R3 的 P2 等审计代理的 fix8。

## N30 审计代理:b31fix7 的 fe-ut 跟进(2026-12-20)

**失败原因**:`SparkTypeCoercionFunctionTest:342` 测的是 `date_add('2026-01-01', '1')` 在非 ANSI 下的期望，这个期望过时了。
- Spark 3.5.2 和 4.2.0 都在分析期把 STRING 常量天数读成 INT 字面量，实测证据见 `audit-b31-fix7.md` 第 7 节。
- 已按实测改了第 342 行;第 343 行(ANSI 下的 `spark_string_to_int_ansi`)不变。

**顺带修的缺陷**:P31-54 对 `CAST(NULL AS STRING)` 天数原先报错，现在与 Spark 一致按 0 天处理。补了 Fix7Test 的断言和 T 文件的一条。

**本机检查**:checkstyle 无违规;P31-1..57 整体与逐项 off→on 后 sha 都不变。

**步骤**:从 N29 第 1 步(`cycle.sh sync`)起重跑 N29。
- fe-ut 的类列表里加上 `SparkTypeCoercionFunctionTest`;
- 其余照 N29 执行;
- 仍停在拆分提交前。

## N31 审计代理:b31fix7 sql-record 跟进,P31-55 运行时(2026-12-20)

**P31-55 三处不符的修复**(原因与集群实测见 `audit-b31-fix7.md` 第 8 节):
- 非 ANSI 下列路径不再触发 BE 的 dow_string 报错：调用里把未知星期换成 Mon,结果再由 CASE 置为 NULL;
- ANSI 下常量路径的 CASE 不再被折叠成 NULL,会真正报错。

**顺带修的**:date_add 的报错文本里，起始日期按原样显示。

**集群核对**:P31-53/54/56/57 在集群上按 T 逐条核对过，错误类和值都一致。

**本机检查**:checkstyle 无违规;P31-1..57 整体与逐项 off→on 后 sha 都不变。

**步骤**:从 N29 第 1 步(`cycle.sh sync`)起重跑 N29。
- fe-ut 的类列表包括 `SparkTypeCoercionFunctionTest` 和 `SparkB31Fix7Test`;
- `sql-record test/sql/test_spark_b31_fix7`,重点看 next_day 四处:非 ANSI 的两条、新加的混排一条、ANSI 的常量两条;
- 其余照 N29 执行;
- 仍停在拆分提交前。

## N32 需求负责人:b31fix7 构建名撞了，改用 b31fix7b(2026-12-20)
- `stage/b31fix7` 是上一轮(未含 N30/N31 修复)的构建，**不删**(留作对照)。本轮构建、部署、sql-record、harness 的 tag 都改用 **b31fix7b**:`cycle.sh build b31fix7b` → `deploy b31fix7b` → sql-record(重点 next_day 的 5 条)→ replay-check-all 重新分类并更新期望 → harness 四组 `--tag b31fix7b` → 停在拆分提交前。fe-ut 等已通过的步骤不用重做(树没变)，若 sync 后树有变化再按 N31 重跑。
- 拆分提交口径同 N27(5 个提交，提交说明里写 fix7;不要加 sr42-migration/partitioned_db/research-ext/b12/b29/plan-audit/logs)，路径按本批改动列出，提交前把清单贴在 progress 里。

## N33 审计代理:b31fix7b 的 replay-check-all 跟进，构建 b31fix7c(2026-12-20)

**两处 s42a 真实不符的修复**(实测与根因见 `audit-b31-fix7.md` 第 9 节):
- **①**:RANGE 帧的错误类与版本无关，取决于 ANSI。BINARY 键在 ANSI 下报 RANGE_FRAME_INVALID_TYPE。顺带把 4.2 的措辞改为 "does not support"。
- **②**:常量视图的列被折叠后,raise 跟着被折掉了。现在 ANSI 路径的 THEN 直接用调用本身。

这两处修复分别归在 P31-53 和 P31-55 里，没有新撤改项。

**T 文件**:新增三条，期望经本机 Spark 实测;已在集群(b31fix7b)上逐条跑过 T,只有本次要修的两条不符。

**本机检查**:checkstyle 无违规;P31-1..57 整体与逐项 off→on 后 sha 都不变。

**步骤**:构建名 **b31fix7c**,从 `cycle.sh sync` 起执行:
1. fe-ut:`SparkB31Fix7Test,SparkTypeCoercionFunctionTest`,加上 N24 中与窗口和 next_day 相关的类(全量也可以)。
2. `cycle.sh revert "SparkB31Fix7Test" "P31-53 P31-55"`。
3. `cycle.sh checkstyle`。
4. 构建并部署 b31fix7c。
5. `cycle.sh sql-record test/sql/test_spark_b31_fix7`。
6. replay-check-all:先重分类，再对约 50 条 STALE 做 `--update-expected`,跑到四个模式都 `RESULT: PASS`。
7. harness 四组 `--tag b31fix7c`。
8. 停在拆分提交之前。

## N34 需求负责人:b31fix7c 定性并放行拆分提交;R3 的 P2 交 fix8,你开 R4 分诊(2026-12-20)
1. **授权清理**:`ansi_an_29` 的 phase2-T3 条目(3.5 false #132/#133、4.2 false #134/#135)过期是预期的(P31-54 之后 Spark 与方言对 `date_add(…,'1.5')` 都报错)。对两个 false 组 `cycle.sh harness <3.5|4.2> false --tag b31fix7c --prune-allowlist` 串行清理;四组不带 update/prune 复跑，应全部 `RESULT: PASS`。
2. **放行 5 个提交**(显式路径，不 push;末尾 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`;说明里写 fix7):
   - **Feature** `[Feature] Spark dialect: batch 31 fixes for SQLQueryTestSuite R3 fix7`:`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下 `SparkDialectHooks.java`、`SparkExprBuilder.java`、`SparkExpressionAnalysis.java`、`function/SparkDateTimeFunctions.java`;
   - **UT** `[UT] Spark dialect: batch 31 fix7 tests`:`SparkB31Fix7Test.java`(新)、`SparkTypeCoercionFunctionTest.java`、`test/sql/test_spark_b31_fix7/`;
   - **Doc**:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`;
   - **Tool** `[Tool] spark-compat: batch 31 fix7 expected files and replay fixes`:`tools/spark-compat/sqltest/` 下 `classify.py`、`replay.py`、`test_replay.py`(新)、`expected/*.tsv`,以及 prune 后的 `tools/spark-compat/diff/allowlist.csv`;
   - **records** `[Tool] Spark dialect: batch 31 fix7 records`:`P/plan-audit/toggle-fixes-p31.py`、`P/audit-b31-R3.md`、`P/audit-b31-fix7.md`、`P/b31/replay-b31fix7c/`(jsonl 先 `gzip -9`)、`P/b31/replay-check/`、`P/progress-b31.md`、`P/notes-b31.md`。**`P/b31/diag-s42a.*`、`P/b31/expected-b31fix7c/` 是临时诊断物，不提交**(提交后删掉)。
   同样不要加 `sr42-migration/`、`partitioned_db/`、`research-ext/`、`b12/`、`b29/`、`plan-audit/logs/`。
3. 提交完 STOP 前先**开 R4 分诊**(函数簇，只读，**不 sync**):`string-functions`、`array*`、`map*`、`struct*`、`higher-order-functions`、`json*`、`mask-functions`、`math`、`bitwise`、`random`、`url-functions`、`xml-functions`、`regexp-functions`、`table-valued-functions`、`misc-functions`、`like-all-any-some`、`predicate-functions`、`null-handling`、`csv-functions` 等(R1–R3 已覆盖的目录、超范围的 sketch/variant/collation/udf 不算);写 `P/audit-b31-R4.md`(按簇、每簇 3 样本、≤1500 行)，写完 STOP 贴摘要，并在 progress 写 R3 收尾总计数。
4. 审计代理同时在这棵树上做 **fix8**(R3 的 P2):你提交期间它不会改 Java 文件(我会等你提交完再派)，所以你**先提交，再开 R4 分诊**;R4 分诊期间不 sync。

## N35 审计代理:fix8(R3 的 P2 + R4 的 P0/P1 + json_object_keys),构建 b31fix8(2026-12-20)

**改动**(审计说明见 `audit-b31-fix8.md`):
- 起点 HEAD `5ba982a1b14`,未编译、未提交。
- 撤改项 P31-58..69:
  - assert_true、raise_error;
  - url_encode;
  - json_array_length;
  - getbit/bit_get 越界;
  - map_contains_key 的键类型;
  - positive/negative 的 STRING 参数;
  - ANSI 下 date/timestamp 减 STRING 改为 unsupported;
  - 非法 pattern;
  - to_timestamp_ltz/ntz 带格式;
  - 4.2 中 NULL 值的下标;
  - map_filter 的第二个参数不是 lambda;
  - json_object_keys。
- 文档(en/zh/ja)新增三条已知差异:binaryOutputStyle、json_object_keys 的键顺序、4.2 中 NULL 值的字段;并补了 LEGACY `dd-DDD` 在 ANSI 下的说明。
- 改了一个旧用例 `SparkFunctionAlignmentGuardTest`(json_object_keys 换成 inline_outer),证据见审计第 6 节。

**留给 fix9**:listagg/mode 的 WITHIN GROUP、transform 的 INVALID_TYPE、harness 的 map 项排序。

**本机检查**:checkstyle 无违规;P31-1..69 整体与逐项 off→on 后 sha 都不变。

**步骤**(构建名 **b31fix8**):
1. `cycle.sh sync`。
2. fe-ut:`SparkB31Fix8Test,SparkFunctionAlignmentGuardTest,SparkFunctionDispositionTest,SparkB22ArraySetsTest,SparkRegexpSliceAlignmentTest,SparkFunctionTest,SparkDateArithmeticTest`,加上 N24 的类列表(全量也可以)→ 应全绿。有红就贴用例名和断言原文，不改代码。
3. `cycle.sh revert "SparkB31Fix8Test" "P31-58 P31-59 P31-60 P31-61 P31-62 P31-63 P31-64 P31-65 P31-66 P31-67 P31-68 P31-69"` → `REVERT OK`。
4. `cycle.sh checkstyle`。
5. 构建并部署 b31fix8。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix8`,逐条对照 T 里的 Spark 注释。
7. replay-check-all,按审计第 1–4 节重分类:
   - binary* 归 known;
   - transform_keys 归 harness/known;
   - extract 归 unsupported;
   - 年份范围、long overflow、LEGACY `dd-DDD` 归 known;
   - 其余已修的应转为 match 或错误类一致;
   - `--update-expected` 后跑到四个模式都 `RESULT: PASS`;
   - 在 progress 贴计数和剩余。
8. harness 四组 `--tag b31fix8`,与 b31fix7c 相比不能有新增失败。
9. 停在拆分提交之前。

(需求负责人补充 N35,2026-12-20)构建名 b31fix8。transform_keys 4 条(Spark 命令行显示 map 时按文本排序、实际内容相同)是**回放工具**的问题:请在 `replay.py` 比较前把 map 的键值项排序(测试先行，用 `P/b31/replay-b31fix7c/` 里的真实样本)，一并更新 classify 规则与期望文件。其余按 N35 执行。

## N36 审计代理:b31fix8 的 fe-ut 跟进,P31-68(2026-12-20)

**根因**:原生的 `rewriteHighOrderFunction` 先把 map_filter 的 lambda 改写成 `map_values(map_apply(...))`,方言的检查在这之后才执行，看到的已经不是 lambda,于是把合法的 lambda 当成了"不是 lambda"。

**修复**:识别这种改写形态，只检查 lambda 函数体的类型：布尔或 NULL 放行，其他类型报 UNEXPECTED_INPUT_TYPE(Spark 两个版本实测都报这个错)。

**测试**:Fix8Test 和 T 文件都补了用例，证据见 `audit-b31-fix8.md` 第 9 节。

**本机检查**:checkstyle 无违规;P31-1..69 整体与逐项 off→on 后 sha 都不变。

**步骤**:从 N35 第 1 步(`cycle.sh sync`)起重跑 N35,fe-ut 类列表不变，构建名仍为 b31fix8;如果构建名需要换，由需求负责人定。

## N37 需求负责人:b31fix8 放行拆分提交;两簇残余交 fix9;你开 R5 分诊(2026-12-20)
1. **两簇残余都归缺陷、交 fix9**(提交时保持 `open:`,不改 known):① `map_contains_key(map<int>, decimal)`——Spark 返回 false/true,P31-62 过严(Decimal 与 Int 有公共类型);② 4.2 `get(null, …)`——Spark 4.2 报 UNEXPECTED_INPUT_TYPE,P31-67 把 NULL 值下标一刀切返回 NULL,过宽。
2. **放行 5 个提交**(显式路径，不 push;末尾 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`;说明里写 fix8):
   - **Feature** `[Feature] Spark dialect: batch 31 fixes for SQLQueryTestSuite R3/R4 fix8`:`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下 `SparkDialectHooks.java`、`SparkExpressionAnalysis.java`、`SparkTypeCoercion.java`,以及 `function/` 下 `SparkCollectionFunctions.java`、`SparkDateTimeFunctions.java`、`SparkFunctionAlignment.java`、`SparkFunctionRewriter.java`、`SparkMathAggFunctions.java`、`SparkStringFunctions.java`;
   - **UT** `[UT] Spark dialect: batch 31 fix8 tests`:`SparkB31Fix8Test.java`(新)、`function/SparkFunctionAlignmentGuardTest.java`、`test/sql/test_spark_b31_fix8/`;
   - **Doc**:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`;
   - **Tool** `[Tool] spark-compat: batch 31 fix8 expected files and replay fixes`:`tools/spark-compat/sqltest/` 下 `classify.py`、`replay.py`、`test_classify.py`、`test_replay.py`、`expected/*.tsv`,以及 `tools/spark-compat/diff/allowlist.csv`(如有变化);
   - **records** `[Tool] Spark dialect: batch 31 fix8 records`:`P/plan-audit/toggle-fixes-p31.py`、`P/audit-b31-R4.md`、`P/audit-b31-fix8.md`、`P/b31/replay-b31fix8/`、`P/b31/replay-check/`、`P/progress-b31.md`、`P/notes-b31.md`。
   不要加 `sr42-migration/`、`partitioned_db/`、`research-ext/`、`b12/`、`b29/`、`plan-audit/logs/`。
3. 提交完**开 R5 分诊**(postgreSQL 目录，只读，**不 sync**):`postgreSQL/**` 全部。目录大(约 909 条非一致)，**按"根因簇"聚类**而不是按文件:先把"被建表/加载语句挡住"(blocked)的按挡路语句汇总(int2/int4/int8/float4/float8 等建表和 INSERT 的失败多半是同一批原因)，再看真正的 P0/P1/P2;写 `P/audit-b31-R5.md`(≤1500 行，每簇 3 样本)，写完 STOP 贴摘要，并在 progress 写 R4 收尾总计数。
4. 我在你提交完成后再派审计代理做 fix9(listagg/mode WITHIN GROUP、transform 的类型问题、上面两簇、R5 的修复);R5 分诊期间你不 sync。

## N38 审计代理:fix9 合并进 port41,构建 b31fix9(2026-12-20)

**合并情况**
- fix9 是在 `port41-b31fix9` 里做的，以 fix8 提交前的快照为起点。已核对：快照与 port41 HEAD `31d87768d75` 中 fix8 提交的内容完全一致(两边 fe/docs 的 diff sha 相同),toggle 脚本的差异也只有本批的条目。
- 因此本次合并就是把 fix9 的增量叠加到 port41 已提交版本上，具体文件：
  - `SparkDialectHooks`、`SparkExprBuilder`、`SparkExpressionAnalysis`、`SparkTypeCoercion`(删掉 fix8 加的 `tightestCommonType` 包装，已无引用);
  - `function/` 下的 `SparkCollectionFunctions`、`SparkFunctionAlignment`、`SparkFunctionRewriter`;
  - `fe/fe-grammar-spark/src/main/antlr/com/starrocks/sql/parser/spark/gen/SparkSqlBaseParser.g4`;
  - docs en/zh/ja;
  - `SparkB31Fix9Test.java`(新)、`test/sql/test_spark_b31_fix9/`(新);
  - `P/plan-audit/toggle-fixes-p31.py`(P31-67 的 on 串换成收窄后的那一行，新增 P31-70..75)、`P/audit-b31-fix9.md`(新);
  - `P/b31/open-native.md` 新增 `open:native-lambda-body-root`(原生一行修法，等人定;P31-72 保留)。
- 合并后逐目录对比 worktree 与 port41,没有差异;两个 worktree 的范围是 Spark 方言 main/test、fe-grammar-spark、三份文档、两个 T 目录和 toggle 脚本。

**本机检查**
- checkstyle 无违规;
- P31-1..75 整体与逐项 off→on 后 sha 都不变。

**内容**:见 `audit-b31-fix9.md`。
- P31-70:map_contains_key 遇到 DECIMAL 键;
- P31-71:get/element_at 的 NULL 基值;
- P31-72:lambda 体包一层恒等的 coalesce;
- P31-73:listagg/string_agg 与 WITHIN GROUP 语法;
- P31-74:map_filter 的第二个参数不是 lambda;
- P31-75:ARRAY 的 NULL 下标。

**步骤**(构建名 **b31fix9**):
1. `cycle.sh sync`。
   - **语法改了**:`SparkSqlBaseParser.g4` 由 `fe-grammar-spark` 模块的 antlr4-maven-plugin 在构建时生成解析器;
   - sync 后要确认 hpdev 上的 g4 已经更新(`sync --check`,或比对该文件的 sha);
   - 构建要包含 `fe-grammar-spark` 模块。如果 cycle.sh 的 fe-ut 或 build 只编 `-pl fe-core`,要先装一次 fe-grammar-spark(或用 `-am`),否则测试拿到的还是旧解析器。参照 N 系列里 b6 那次的做法:MANIFEST 里 fe-grammar-spark 的 sha 应当变化。
2. fe-ut:
   - 本批:`SparkB31Fix9Test`;
   - 受影响的旧类:`SparkB31Fix8Test,SparkB31Fix7Test,SparkFunctionDispositionTest,SparkFunctionAlignmentGuardTest,SparkB22ArraySetsTest,SparkFunctionTest,SparkParserBasicTest,SparkExprSnapshotTest`;
   - 语法相关:`SparkParserTest,SparkVersion42ParserTest`,以及 percentile_cont 相关的测试类(`grep -l percentile_cont fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/*.java` 列出的类);
   - 加上 N24 的类列表，全量也可以 → 应全绿。有红就贴用例名和断言原文，不改代码。
3. `cycle.sh revert "SparkB31Fix9Test" "P31-70 P31-71 P31-72 P31-73 P31-74 P31-75"` → `REVERT OK`。P31-73 撤掉后语法仍接受 WITHIN GROUP,但 listagg 不再被改写。
4. `cycle.sh checkstyle`。
5. 构建并部署 b31fix9,核对 FE 和 fe-grammar-spark 的 jar 都是新的。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix9`,逐条对照 T 里的 Spark 注释。
7. replay-check-all 重分类：
   - listagg 的 WITHIN GROUP 簇、map:4,5、array:18,19,37,43-45、transform 的 16 条，应转为 match 或错误类一致;
   - listagg 的 OVER/FILTER 形式和 mode 归 unsupported;
   - percentiles 的 Unknown table 归 unsupported(INTERVAL 视图);
   - `--update-expected` 后跑到四个模式都 `RESULT: PASS`。
8. harness 四组 `--tag b31fix9`,与 b31fix8 相比不能有新增失败。
9. 停在拆分提交之前。拆分口径同 N37,把 fix8 换成 fix9:
   - **Feature** 提交另加 `fe/fe-grammar-spark/src/main/antlr/com/starrocks/sql/parser/spark/gen/SparkSqlBaseParser.g4` 和 `SparkExprBuilder.java`;
   - **UT** 提交:`SparkB31Fix9Test.java`、`test/sql/test_spark_b31_fix9/`;
   - **records** 提交另加 `P/audit-b31-fix9.md`、`P/b31/open-native.md`。

## N39 需求负责人:b31fix9 的 fe-ut 旧用例已改，从 sync 重跑 N38(2026-12-20)
- `SparkVersionAlignmentTest.testSpark42FunctionsAreRejectedInSpark42` 的列表里有 `listagg`(旧期望"4.2 拒绝")。P31-73 之后 listagg 在 4.2 是已支持函数(Spark 4.2 实测支持，`SparkB31Fix9Test` 有用例覆盖),所以把它从拒绝列表里删掉，其余 6 个函数不变。
- 从 `cycle.sh sync` 起按 N38 重跑 b31fix9(fe-ut 类列表不变)。

## N40 需求负责人:b31fix9 放行后做回放工具的 9 项修复(T1–T9);fix10 随后合并(2026-12-20)
1. **b31fix9**:按 N38/N39 跑完后，拆分提交口径同 N37(Feature 提交加上 `fe/fe-grammar-spark/src/main/antlr/com/starrocks/sql/parser/spark/gen/SparkSqlBaseParser.g4`、`SparkExprBuilder.java`;records 提交加上 `P/audit-b31-fix9.md`、`P/b31/open-native.md`;提交说明写 fix9;不要加无关目录)。同意直接提交(无需再等我)，把提交号贴进 progress 即可。
2. **提交完后做回放工具修复 T1–T9**(只改 `tools/spark-compat/sqltest/` 下的 Python，测试先行，样本取 `P/b31/replay-b31fix8/` 或 fix9 的真实记录;**不 sync、不改 Java**):
   - **T1(最重要)**:Spark 套件对 `postgreSQL/` 目录在所有版本都开 ANSI 和 `spark.sql.legacy.intervalEnabled`(3.5.2 `SQLQueryTestSuite.scala:514`,4.2 同文件第 334 行)。回放 s35/s42 对 `postgreSQL/*` 目录要按 ANSI+legacy interval 的设置发送并取 Spark 期望(s35→按 ansi 重放的模式，即在 s35a 里加入 postgreSQL 目录，或让 s35 对该目录自动开 ANSI——选**改动最小且不影响其他目录结果**的做法，在 progress 写明)。预期 s35 约 53 条 P1 和若干 P0 消失。
   - T2:`booleq`、`boolne`、`vol` 是套件注册的 UDF，归 fixture 跳过(6 条)。T3:golden 行尾空白被去掉，实际值比较前也去行尾空白。T4:mysql 批处理输出把反斜杠转义成 `\\`,比较前反转义。T5:实际值也把 `#\d+` 规范化成 `#x`。T6:语句拼成一行时块注释里的 `--` 会注释掉后面整行——拼接时按行保留换行或去掉注释。T7:首列 DOUBLE 的表被改写成"基表+视图"后 TRUNCATE 落在视图上——改写时对 TRUNCATE 目标用基表。T8:带库名的 `temp_view_test.*` 不再跳过(为这类语句建同名库或改写库名)。T9:临时视图被转成永久视图后 INVALID_TEMP_OBJ_REFERENCE 比不出——能识别的归 `tool:` 并说明。
   - 做完重新生成四模式 expected(classify)，`replay-check-all` 四模式 PASS，按 `[Tool] spark-compat: batch 31 replay tool fixes T1-T9` 单独提交。T1 动了 s35/s42 的口径，在 progress 里贴改动前后的 s35 计数对比。
3. fix10 合并由审计代理在 b31fix9 提交完后做;你完成 T1–T9 后看 notes 里的 N41。

## N41 需求负责人:b31fix9 的两处 listagg 残余(2026-12-20)
- 请按 N40 直接提交 b31fix9(不用再等我)。两处残余:`listagg:31`(DISTINCT 带 cast 的排序键，Spark 允许、方言报 MISMATCH_WITH_DISTINCT_INPUT)与 `listagg:39`(ARRAY 输入 Spark 报 UNEXPECTED_INPUT_TYPE、方言返回 `[a, b]`)**保持 `open:`,不改 known**，都记进 R6 清单交审计代理处理;提交后继续 N40 的 T1–T9。

## N42 审计代理:fix10(R5 postgreSQL)合并进 port41,构建 b31fix10(2026-12-20)

**合并情况**
- 以 port41(fix9 已提交，HEAD `40c9354e308`)为底，叠加 `port41-b31fix10` 里只含 fix10 的补丁;`git apply` 干净。
- 新增文件:
  - `SparkB31Fix10Test.java`;
  - `test/sql/test_spark_b31_fix10/`;
  - `P/audit-b31-fix10.md`。
- 改动文件:
  - `SparkExprBuilder`、`SparkExpressionAnalysis`、`SparkRelationBuilder`;
  - `function/SparkFunctionRewriter`、`function/SparkMathAggFunctions`;
  - docs en/zh/ja;
  - `P/plan-audit/toggle-fixes-p31.py`(P31-76..83)。
- 没有碰 `tools/`;fix10 没有改 `open-native.md`,也没有改语法文件。
- 合并后逐文件与 worktree 对比，没有差异。

**本机检查**
- checkstyle 无违规;
- P31-1..83 整体和逐项 off→on 后 sha 都不变。

**内容**:见 `audit-b31-fix10.md`。
- P31-76:日期/时间戳字面量的特殊值;
- P31-77:Spark 的 DATE 字面量形状;
- P31-78:LIKE 的转义检查;
- P31-79:`NULL AND/OR NULL`;
- P31-80:`div` 函数;
- P31-81:DECIMAL 的 div 取精确商;
- P31-82:RANGE 框上的 first/last 取同序行的值;
- P31-83:两层括号的查询保留 ORDER BY/LIMIT。

**先决条件**:回放工具 T1–T9(Python,N40)要先提交完，再从 sync 开始跑。replay-check 要用新的 T1 口径(postgreSQL 目录开 ANSI),否则 R5 的分类对不上。

**步骤**(构建名 **b31fix10**):
1. `cycle.sh sync`。语法文件这次没有改动。
2. fe-ut:
   - 本批：`SparkB31Fix10Test`;
   - LIKE 相关：`SparkQueryExtTest,SparkB31BlockedStatementsTest,SparkCurrentLikeTest,SparkB18SemanticsTest`;
   - 日期字面量相关：`SparkParserBasicTest,SparkDateArithmeticTest,SparkTemporalClauseTest,SparkStaticPartitionInsertTest,SparkOutputColumnNameTest,SparkB16LeftoversTest,SparkB31Fix5Test,SparkB31Fix8Test`;
   - div 与 DECIMAL 相关：`SparkB29StringDivideAndFloatConstantTest,SparkAnsiArithmeticRewriteTest`;
   - 窗口与括号查询相关：`SparkB27ClauseParamsTest,SparkFunctionAlignmentTest`;
   - 函数清单：`SparkFunctionDispositionTest,SparkFunctionAlignmentGuardTest`;
   - 上一批的：`SparkB31Fix9Test`;
   - 加上 N24 的类列表，全量也可以 → 应全绿。有红就贴用例名和断言原文，不改代码。旧用例如果因为新口径变红(例如 `date '20200101'` 原来被接受，Spark 是无效字面量),先报给我，附上 Spark 实测。
3. `cycle.sh revert "SparkB31Fix10Test" "P31-76 P31-77 P31-78 P31-79 P31-80 P31-81 P31-82 P31-83"` → `REVERT OK`。
4. `cycle.sh checkstyle`。
5. 构建并部署 b31fix10,核对 FE 的 jar 是新的。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix10`,逐条对照 T 里的 Spark 注释(四种组合一致)。
7. replay-check-all 重分类：
   - 转为 match 或错误类一致：timestamp 的特殊值语句及其挡住的 10 条、date:42,43、strings:54-61、aggregates_part2:9,10、numeric:560-566、union:51;
   - 归 known:date:48-53(legacy interval 的显示 `-1 days`)、date:44,45、make_date(-44)(DATE 范围);
   - window_part1:17 可能仍因并列行顺序不一致，归 known:ties;
   - `--update-expected` 后四模式 `RESULT: PASS`。
8. harness 四组 `--tag b31fix10`,与 b31fix9 相比不能有新增失败。
9. 停在拆分提交之前。拆分口径同 N37,把 fix8 换成 fix10:
   - Feature 提交是上面 5 个 Java 文件;
   - UT 提交是 `SparkB31Fix10Test.java` 和 `test/sql/test_spark_b31_fix10/`;
   - Doc 提交是三份文档;
   - records 提交是 toggle 脚本、`P/audit-b31-fix10.md`、`P/audit-b31-R5.md`(若还没提交)、replay 记录、progress、notes。

## N43 审计代理:b31fix10 fe-ut 失败的定性与修正(2026-12-20)

**定性**:失败原因是断言写错，实现没有问题。
- 失败信息里的实际文本是 `SELECT test.tall.ta FROM test.tall EXCEPT SELECT test.tall.ta FROM test.tall`。
- 原因在打印方式:`AST2StringVisitor` 只在 QueryStatement 一层打印 ORDER BY 和 LIMIT,`processSetOp` 打印集合运算的操作数时不带它们。所以这里的文本本来就不会出现 `LIMIT 1`,看文本判断不了 LIMIT 是否保留。
- P31-83 的路径核对过：最内层的 `visitQuery` 设置子句，外面每一层括号的 `visitQuery` 不再用空值覆盖。

**修正**(只改了 `SparkB31Fix10Test#doubleParenthesesKeepTheLimit`)
- 改为直接读关系结构:
  - EXCEPT 的右操作数(穿过 SubqueryRelation)要同时有 ORDER BY 和 LIMIT,且 LIMIT 为 1;
  - `select * from ((... limit 2)) t` 的 FROM 子查询 LIMIT 为 2。
- 撤掉 P31-83 时，右操作数没有 LIMIT,这个用例仍然是红的。
- 实现代码没有改动。

**本机检查**:checkstyle 无违规;P31-1..83 整体和逐项 off→on 后 sha 都不变(`bc21905dc4c27752`,与 N42 相同，因为只改了测试)。

**步骤**:从 `cycle.sh sync` 起，按 N42 的步骤 1–9 重跑 b31fix10。

## N44 需求负责人:b31fix10 放行拆分提交;fix11 随后合并;你准备 R6 门禁(2026-12-20)
1. **审查通过**(R5 范围:s35 P1 15→7、P0 42→39,s42a P1 74→65;`date:48-53` 归 known 但 SR 实际为 unsupported 的特判、`window_part1:18` 归 known:ties 都接受;`postgreSQL/create_view:193` 保持 open:P2)。按 5 个提交落地(显式路径，不 push;末尾 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`;说明里写 fix10):
   - **Feature** `[Feature] Spark dialect: batch 31 fixes for SQLQueryTestSuite R5 fix10`:`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下 `SparkExprBuilder.java`、`SparkExpressionAnalysis.java`、`SparkRelationBuilder.java`,`function/SparkFunctionRewriter.java`、`function/SparkMathAggFunctions.java`;
   - **UT** `[UT] Spark dialect: batch 31 fix10 tests`:`SparkB31Fix10Test.java`(新)、`test/sql/test_spark_b31_fix10/`;
   - **Doc**:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`;
   - **Tool** `[Tool] spark-compat: batch 31 fix10 expected files and reclassification`:`tools/spark-compat/sqltest/` 下 `classify.py`、`expected.py`、`test_classify.py`、`test_expected.py`、`expected/*.tsv`;
   - **records** `[Tool] Spark dialect: batch 31 fix10 records`:`P/plan-audit/toggle-fixes-p31.py`、`P/audit-b31-R5.md`、`P/audit-b31-fix10.md`、`P/b31/replay-b31fix10/`、`P/b31/replay-b31fix9-t1t9/`(jsonl 先 `gzip -9`)、`P/b31/replay-check/`、`P/progress-b31.md`、`P/notes-b31.md`。
   不要加 `sr42-migration/`、`partitioned_db/`、`research-ext/`、`b12/`、`b29/`、`plan-audit/logs/`。
2. 提交完**不要 sync**:审计代理要把 fix11 合并进来(P31-84..87:listagg 两处、WITH…INSERT、空字符集 trim),写 N45,你再按 N45 跑 b31fix11。
3. 等待期间做 **R6 门禁准备**(只读+写脚本，不 sync、不改 Java):参照 `P/gate-b30/` 与 `P/batch30-release-gate.md`,为第 31 批写 `P/gate-b31/`:A 原生全量回归(test/sql、BE、FE,对比基线 b30rc1 与上游 b30-upstream,branch only 必须为 0 或逐条有解释)、B harness 四组 + `replay-check-all` 四模式 + 回放计数对比、C 全部 Spark test/sql(含 `test_spark_b31_*`)、D TPC-DS(沿用 batch30 的做法，不并发;不改 config 之外的东西)。写成 `P/batch31-release-gate.md`(各项的命令、通过判据、预计耗时，哪些可在不同对照容器并行);**先不执行**,等 fix11 提交后我再放行。

## N45 审计代理:fix11 合并进 port41,构建 b31fix11(2026-12-20)

**合并情况**
- 以 port41(fix10 已提交，HEAD `4a26a0ead3a`)为底，叠加 `port41-b31fix11` 里只含 fix11 的补丁;`git apply` 干净。
- 改动文件:
  - 主代码 `SparkAstBuilder`、`SparkExprBuilder`、`SparkRelationBuilder`、`SparkStatementBuilder`;
  - `function/` 下的 `SparkFunctionRewriter`、`SparkStringFunctions`;
  - 三份文档;
  - `P/plan-audit/toggle-fixes-p31.py`(P31-84..87);
  - `P/b31/open-native.md`(新增 `proposal:be-spark-pow-nan`)。
- 新增文件:`SparkB31Fix11Test.java`、`test/sql/test_spark_b31_fix11/`、`P/audit-b31-fix11.md`。
- `SparkB31Fix10Test` 用的是 port41 已修正的版本，与 worktree 一致，没有覆盖;没有碰 `tools/`。
- 合并后逐文件对比 worktree 与 port41,没有差异。

**本机检查**
- checkstyle 无违规;
- P31-1..87 整体和逐项 off→on 后 sha 都不变(`1a6ce8760561b6b2`)。

**内容**(见 `audit-b31-fix11.md`):
- P31-84:listagg 的 DISTINCT 允许参数是排序键的 `CAST(key AS STRING)`,FLOAT/DOUBLE 键报 UNSAFE_CAST;
- P31-85:listagg 输入为 ARRAY/MAP/STRUCT 时报 UNEXPECTED_INPUT_TYPE;
- P31-86:`WITH ... INSERT`;
- P31-87:字面量空字符集的 trim/ltrim/rtrim/btrim 返回原值。

`power(1, NaN)` 属于 BE,只登记了提议，没有改。这是第 31 批最后一轮代码修复;没有做的项和原因都写在 audit 的"留给后续"一节。

**步骤**(构建名 **b31fix11**):
1. `cycle.sh sync`。
2. fe-ut:
   - 本批：`SparkB31Fix11Test`;
   - 受影响的旧类：`SparkB31Fix9Test,SparkB31Fix10Test,SparkVersionAlignmentTest,SparkStatementDdlTest,SparkParserBasicTest,SparkFunctionAlignmentTest,SparkFunctionDispositionTest,SparkFunctionAlignmentGuardTest,SparkQueryExtTest`;
   - 加上 N24 的类列表，全量也可以 → 应全绿。有红就贴用例名和断言原文，不改代码。
3. `cycle.sh revert "SparkB31Fix11Test" "P31-84 P31-85 P31-86 P31-87"` → `REVERT OK`。
4. `cycle.sh checkstyle`。
5. 构建并部署 b31fix11,核对 FE 的 jar 是新的。
6. `cycle.sh sql-record test/sql/test_spark_b31_fix11`,逐条对照 T 里的 Spark 注释。T 里会建表 `b31f11_t`,最后会删掉。
7. replay-check-all 重分类：
   - listagg:31、listagg:39 应转为 match 或错误类一致;
   - postgreSQL/with:42,43(R5 的 with:43/100 的 `rows 1 != 0`)应为 match;
   - strings:122 应为 match;
   - `--update-expected` 后四模式 `RESULT: PASS`。
8. harness 四组 `--tag b31fix11`,与 b31fix10 相比不能有新增失败。
9. 停在拆分提交之前。拆分口径同 N44,把 fix10 换成 fix11:
   - Feature 提交是上面 6 个 Java 文件;
   - UT 提交是 `SparkB31Fix11Test.java` 和 `test/sql/test_spark_b31_fix11/`;
   - Doc 提交是三份文档;
   - records 提交另加 `P/audit-b31-fix11.md`、`P/b31/open-native.md`。

## N46 需求负责人:门禁授权(原话，脚本只认这里)与执行顺序(2026-12-20)
先按 N45 跑 b31fix11 并分 5 个提交(口径同 N44，records 提交加 `P/audit-b31-fix11.md`、`P/b31/open-native.md`);fix11 提交完成后，**按 `P/batch31-release-gate.md` 执行发布前全量门禁**。授权如下(人 2026-12-20 在会话里回答了"是否新建容器"与"TPC-DS 版本组合"):
- **同意部署 b31rc1**
- **同意建容器 r31-ut-base**(人已确认;只新建，不动 r30-ut-base、b30-upstream;不删除、不停任何已有容器)
- **同意部署 b30rc1**(仅用于 A-sql 第 3 步复核失败文件，复核完立即切回 b31rc1)
- **D 的版本组合:v0 / merge1 / v3,RUN_NAME=run10**(v3=b31rc1;`tpcds/config.sh` 只改文档里列的三处，commit 取 fix11 提交后的 HEAD)
门禁里以下事项**仍须停下来问我(或人)**:push;改 `/opt/cluster/spark`、Ranger/FreeIPA/compose 配置;删除或停止容器、镜像、卷;批量停进程;改原生 FE/BE 代码;超过 50MB 的 hpdev 传输。门禁里 A 的 `branch only` 非零、B 的任何 `RESULT: FAIL`、C 的非 OK、D 的 `GATE: FAIL/INCOMPLETE`,按文档停在那一步贴原文，我定性(原生基线同样失败的算基线问题，记录即可)。**接管条款继续有效**:我 60 分钟内没有回应而门禁需要判定时，按文档的口径自行判定并继续，凡是涉及上面"仍须停下来问"的一律等人。

## N47 审计代理:fix11b(BE spark_pow)加入 port41,构建 b31fix11b(2026-12-20)

**改动**(在 N45 的 fix11 之上;人已批准改 BE)
- P31-88:`be/src/exprs/spark_native_math_functions.cpp` 里方言自己的 `powImpl`(匿名命名空间)开头加了一条判断:`std::isnan(r) || (std::isinf(r) && std::fabs(l) == 1.0)` 时返回 NaN,与 Java 的 `Math.pow` 一致。
  - 快速路径只匹配有限的指数，所以 `pow(NaN, 0)` 仍为 1;
  - 原生 `math_functions.cpp` 没有改。
- gtest:`be/test/exprs/spark_math_functions_test.cpp` 新增 `SparkPowTest.followsJavaMathPow`。期望值来自 jshell(JDK 17)和 Spark 3.5.2/4.2.0 `power` 的实测(四种组合一样)。
- 撤改:`P/plan-audit/toggle-fixes-dt.py` 新增 DT11,本机 off/on 核对过，文件 sha 不变。
- T 文件 `test_spark_b31_fix11` 末尾加了一行 power/pow(期望 NaN NaN NaN 1.0 8.0)。你改过的建表那几行没有动。
- 记录:`P/b31/open-native.md` 的 `proposal:be-spark-pow-nan` 改为"已修(fix11b)";`P/audit-b31-fix11.md` 补了 P31-88 一节。
- 文档里没有 pow 的已知差异条目，所以文档不用改。

**步骤**(构建名 **b31fix11b**,替代 N45 的 b31fix11;N45 已做完的部分照常从头重跑):
1. `cycle.sh sync`。
2. fe-ut:同 N45 的类列表(FE 没有新改动)。
3. be-ut:`cycle.sh be-ut "SparkPowTest.*:VecMathFunctionsTest.SparkBinaryMathKeepsNanAndInfinity:SparkPmodTest.*:SparkMathShiftTest.*" b31fix11b` → 全部 PASSED。这一步要编 BE 测试，耗时几十分钟。
4. 撤改两项:
   - `cycle.sh revert "SparkB31Fix11Test" "P31-84 P31-85 P31-86 P31-87"` → `REVERT OK`;
   - `cycle.sh revert-be "SparkPowTest.*" "DT11"` → `REVERT-BE OK`。这一步要重编 BE 测试，同样慢。
5. `cycle.sh checkstyle`。
6. 构建部署:`cycle.sh build b31fix11b` → `cycle.sh deploy b31fix11b`。BE 变了，整包构建要几十分钟。部署后核对 FE jar 和 `starrocks_be` 的 sha 都是新的。
7. `cycle.sh sql-record test/sql/test_spark_b31_fix11`,逐条对照 Spark 注释。
8. replay-check-all 重分类:
   - 除 N45 预期的几项(listagg:31/39、with:42,43、strings:122)外，`postgreSQL/float8:44` 两个模式也应转为一致;
   - `--update-expected` 后四模式 `RESULT: PASS`。
9. harness 四组 `--tag b31fix11b`,与 b31fix10 相比不能有新增失败。
10. 停在拆分提交之前。拆分口径同 N44,说明里写 fix11:
    - Feature 提交:N45 的 6 个 Java 文件，加上 `be/src/exprs/spark_native_math_functions.cpp`;
    - UT 提交:`SparkB31Fix11Test.java`、`test/sql/test_spark_b31_fix11/`,加上 `be/test/exprs/spark_math_functions_test.cpp`;
    - Doc 提交：三份文档;
    - records 提交：另加 `P/audit-b31-fix11.md`、`P/b31/open-native.md`、`P/plan-audit/toggle-fixes-dt.py`。

## N48 需求负责人:b31fix11b 放行拆分提交;随后执行发布前全量门禁(2026-12-20)
1. **审查通过**(fe-ut 560、be-ut 10、撤改两路全红、四模式 replay-check 与 harness 四组全 PASS;`with:40/97` 转 known:error-class、`listagg:48/49` 的工具判定修正都接受)。按 5 个提交落地(显式路径，不 push;末尾 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`;说明写 fix11/fix11b):
   - **Feature** `[Feature] Spark dialect: batch 31 fixes for SQLQueryTestSuite R5 fix11`:`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下 `SparkAstBuilder.java`、`SparkExprBuilder.java`、`SparkRelationBuilder.java`、`SparkStatementBuilder.java`、`function/SparkFunctionRewriter.java`、`function/SparkStringFunctions.java`,以及 BE `be/src/exprs/spark_native_math_functions.cpp`;
   - **UT** `[UT] Spark dialect: batch 31 fix11 tests`:`SparkB31Fix11Test.java`(新)、`test/sql/test_spark_b31_fix11/`、`be/test/exprs/spark_math_functions_test.cpp`;
   - **Doc**:`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md`;
   - **Tool** `[Tool] spark-compat: batch 31 fix11 expected files and replay fixes`:`tools/spark-compat/sqltest/` 下 `replay.py`、`test_replay.py`、`expected/*.tsv`;
   - **records** `[Tool] Spark dialect: batch 31 fix11 records and release gate`:`P/plan-audit/toggle-fixes-p31.py`、`P/plan-audit/toggle-fixes-dt.py`、`P/audit-b31-fix11.md`、`P/b31/open-native.md`、`P/b31/replay-b31fix11/`(jsonl 先 `gzip -9`)、`P/b31/replay-check/`、`P/batch31-release-gate.md`、`P/gate-b31/`、`P/progress-b31.md`、`P/notes-b31.md`。
   不要加 `sr42-migration/`、`partitioned_db/`、`research-ext/`、`b12/`、`b29/`、`plan-audit/logs/`。
2. 提交完成后**立即按 `P/batch31-release-gate.md` 执行发布前全量门禁**，授权见 N46(同意部署 b31rc1、同意建容器 r31-ut-base、同意部署 b30rc1、D=v0/merge1/v3 run10;`tpcds/config.sh` 的 v3 commit 填本提交后的 HEAD)。第 0 步重建 b31rc1 时 commit 即这批最后一个提交。门禁里按文档停下的点和 N46 列的"仍须停下来问"照旧;每个门禁项完成后在 progress 写一段(命令、rc、关键数字)。我会定期看，不用等我逐项放行。

## N49 需求负责人:gate-b31/conf.sh 的 C 目录数改 35(2026-12-20)
- `test_spark_*` 实际 35 个(`test_spark_b31_*` 11 个，含 fix11)，我已把 `gate-b31/conf.sh` 的 `C_SPARK_COUNT` 改为 35(注释写 11 个)、`batch31-release-gate.md` 里的 34/10/38 同步改成 35/11/39。**门禁脚本由我改的是这一处计数，不是方法**;重跑 `s1-check.sh` 继续第 0 步。

## N50 需求负责人:门禁 C 的 test_spark_b31_fix8 失败已修(2026-12-20)
- 原因:`test_spark_b31_fix8/R` 是 fix8 时录的，之后 fix9 的 P31-72(lambda 体包一层恒等 `coalesce(body)`,规避原生缺陷 `open:native-lambda-body-root`)让 `map_filter(..., (k, v) -> v)` 的**错误文本**里多了 `coalesce(v)`;错误类与 Spark 一致(UNEXPECTED_INPUT_TYPE)，只是文本多一层 coalesce——已知的规避代价，不是回归。我把 R 里这一行(第 113 行)按当前输出改成 `map{k:coalesce(v)}` 与 `(k, v) -> coalesce(v))`,**T 未改**。
- 请:重录核对 `cycle.sh sql-record sql/test_spark_b31_fix8`(应 `1 OK` 且 R 与我改的一致，若输出还有别的差异就贴出来)，把 R 并入一个提交 `[UT] Spark dialect: batch 31 fix8 expected result refresh`(只含 `test/sql/test_spark_b31_fix8/R/test_spark_b31_fix8`);然后**只重跑 C**(`c-run.sh`),预期 `GATE C PASS`(39/39 OK);A、B 的结果不受影响，不重做。之后继续 A-sql 第 3 步、D、收尾。
(N50 补充)R 的修改我已经提交(`cb3c472c0db`),你不用再提交 R；只需 `sql-record` 核对输出与它一致(`git diff` 应为空，不为空就贴 diff 给我)，然后重跑 C。

## N51 需求负责人:基线 commit 核对放宽;基线 BE 构建失败在诊断中(2026-12-20)
1. **A-sql 第 3 步的 STOP(`stage/b30rc1/.commit` = `uncommitted on 95facafd82e`)**:`2e1405bac53` 与 `95facafd82e` 之间 `fe be test gensrc thirdparty` 都没有差异(只差 handbook 文档和两份 docs)，b30rc1 制品对应的源码相同。我已在 `gate-b31/conf.sh` 加 `BASE_COMMIT_ALT=95facafd82e`,并让 `gate-b31/s3-base.sh` 的核对也接受它(只放宽这一处核对)。请把这两个文件按 a0-ship 的做法同步到门禁运行目录(把 repo 里的 `gate-b31/conf.sh`、`s3-base.sh` 覆盖到 `$G` 与 hpdev `/home/app/b31-gate/bin` 下的同名文件，`cmp` 核对一致)，然后**重跑 `./s3-base.sh`**(N46 已授权部署 b30rc1，脚本会 trap 切回 b31rc1);继续 `s4-report.py`。
2. **A-BE 基线全新构建失败**(`starcache_engine.cpp` 没有 `update_lru_shard_refill`):分支树同一源文件却编译通过，原因我已让诊断代理只读定位(会写在后续 N 条目)。**在我回复前不要重试 `be-build.sh base`,不要动 r31-ut-base 及基线树**。期间你可以继续能并行的项:A-FE(分支侧)、A-sql 第 3 步、s4-report;D(TPC-DS)要等 A、B、C 全部结束，先不启动。

## N52 需求负责人:基线 BE 构建失败的根因与处理,可重试 be-build.sh base(2026-12-20)
- **根因**(诊断代理，我复核过):`r31-ut-base` 容器里的 `/var/local/thirdparty/installed/starcache` 是镜像自带的 **v4.1.4**(没有 `update_lru_shard_refill`);分支容器 `r5b-ut-branch` 的同名目录在 2026-11-12 被覆盖成 **v4.1.7**(头文件与 `libstarcache.a` 都含它)。分支侧 `starcache_engine.cpp.o` 是 12-16 的旧产物，这次增量构建没有重编，所以分支侧"编过"了，基线侧是全新构建才暴露。
- **处理**(已做，在新建的 `r31-ut-base` 里，可还原):把原目录改名为 `starcache.v4.1.4.orig`,从 `r5b-ut-branch` 复制 v4.1.7 的 `starcache` 过去(22MB，`version.txt`=v4.1.7，`app`(1026)可读)。这样基线与分支用同一版 starcache，对比公平;**在门禁报告里如实写明**:基线容器的 starcache 与分支容器对齐到 v4.1.7。没有动 `r5b-ut-branch`、`r30-ut-base` 或镜像。
- **请**:重跑 `./be-build.sh base`(全新构建约 2–3 小时，门禁文档已写)。构建完成后按文档继续 A-BE 其余步骤。若又在别处编译失败，贴原文停下。

## N53 需求负责人:A-sql 的 14 个 branch only 是环境竞态,重跑这 14 个单跑(2026-12-20)
- **定性**:14 个 `branch only` 文件的分支侧单跑日志(`b31-gate/sql/branch/alone-*.log`)失败原因**全是** `Table replication num should be less than or equal to the number of available backends ... default_replication_num=3`(日志里能看到),不是用例本身的问题。原因:门禁 C 的重跑(21:38–21:50,`c-run.sh` 内部的 sql-record 结束时会把 `default_replication_num` 改回 3)和 A-sql 第 2 步的"单跑"阶段(21:50–21:52,依赖它被设为 1)在共享集群上**时间重叠**——这是我写门禁文档时"C 与 A-sql 第 2 步可并行"的错误，两者都改同一个 FE 配置。基线侧(第 3 步单独跑)没有这个问题，所以显示 `OK`。
- **请这样重做(只重做这 14 个，不重跑整个 A-sql)**:
  1. 确认**没有其他任务**在用共享集群(`c-run.sh`、`cycle.sh sql-record/sql`、harness 等都不能同时跑);
  2. 在 `$G/../sql/branch/alone.tsv`(即 `/home/app/workspaces/starrocks/b31-gate/sql/branch/alone.tsv`)里删掉这 14 行:对应日志 `branch/alone-*.log` 里含 `replication num should be` 的那 14 个文件(`grep -l 'replication num should be' branch/alone-*.log` 列出)——并把这 14 个 `alone-*.log`(及同名 `.seq` 文件)移到 `branch/redo-0/` 备份目录;**其余 10 行(两边都失败的)不动**;
  3. 重跑 `./s2-run.sh`(会跳过已有行，只重新单跑被删掉的 14 个，默认副本数它自己设 1 并恢复),再 `./s3-base.sh`(只复核仍失败的)和 `./s4-report.py`,贴 report 全文。
  4. 若仍有 `branch only`,逐个看它的单跑日志的错误原文，贴给我。
- 以后**门禁里凡是会改共享集群 FE 配置的步骤(C、A-sql 第 2/3 步、D)一律串行**。我已在 `P/batch31-release-gate.md` 的并行约束里改了这一句。

## N54 需求负责人:门禁 D 的 stage/v3 残留已处理(2026-12-21)
- `stage/v3` 是第 30 批的 b30rc1 制品(commit `2e1405bac53`,2026-12-18 13:37)。第 31 批的 v3 要换成 b31rc1,所以我在 hpdev 上**只做了改名**(没有删除，内容不变):`/usr/local/devstack/tpcds-ab/stage/v3` → `stage/v3.b30rc1`。现在 `stage/v3` 不存在，`d-check.sh` 会走"stage/v3 will be copied from stage/b31rc1/…"那一支(config.sh 里 v3=`dirs|…/stage/b31rc1/fe-lib|…/starrocks_be`,commit `cf9414b78ff`;b31rc1 的 `.commit` 是 `uncommitted on cf9414b78ff`)。
- 请**重跑 `d-check.sh`**,预期 `result: PASS`,然后按文档启动 `run-all.sh all`(TPC-DS 不并发，v0/merge1/v3,RUN_NAME=run10)。若 d-check 或 run-all 还有关于 v3 `.commit` 的 FAIL(比如拷贝后写的 `.commit` 与 config 不一致)，贴原文停下。run10/stages 若已有旧内容，先看一眼里面是什么再动，不要删除。
- 门禁报告里记一句:第 30 批的 `stage/v3` 已改名为 `stage/v3.b30rc1` 保留。

## N55 需求负责人:撤掉 P31-26 的 hex() 绕开,摘上游 #86435(2026-12-21)
- 已提交 `f439a8dde10`(摘 #86435,`ConstantOperator#compareTo` 按字节比较 VARBINARY 常量,上游 main、branch-4.1、branch-4.2 都已合入)和 `488a4963d70`(删 `SparkExpressionAnalysis` 里比较与 IN 的 hex 改写、`hexOf`/`allConstant`;`SparkB31Fix5Test` 的相应用例改为断言不再出现 `hex(`;`toggle-fixes-p31.py` 删 P31-26)。
- 请这样验证(固定脚本):`sync` → `fe-ut "SparkB31Fix5Test,SparkB31Fix6Test,SparkVersionAlignmentTest" b31-n55` → `checkstyle`(预期 0;若报未使用的 import `VarcharType`/`Lists` 等,告诉我) → `revert "SparkB31Fix5Test" "P31-25 P31-27 P31-28 P31-29 P31-30 P31-31 P31-32 P31-33 P31-34 P31-35 P31-36 P31-37"`(须全红)。
- 摘来的 `ConstantOperator` 改动要进 FE 构建:`build b31n55` → `deploy`(自动 compat-deploy)→ 跑 `select X'31' = X'31'`、`select ' ' > X'001F'`、`select cast('1' as binary) = '1'`、`select X'31' in (X'31', X'32')` 在 `set sql_dialect='spark'` 下的结果,应为 1、1、1、1;再 `sql-record` 重录 `test_spark_b31_fix5`(R 里这几条结果不应变)、`replay-check-all` 四模式 PASS、harness 四组。贴结果。
- 这是个小改,不必再跑全量门禁;之后若发布再并入。

## N56 需求负责人:原生缺陷修复(lambda 根节点、外连接 ON 子查询),与 N55 一起验证(2026-12-21)
- 人定:原生缺陷先在 port41 修、验证,通过后推 fork(Egeek2025/starrocks);**不要 push,推送我来问人**。审计代理写好了两项(未编译、未跑测试),详见 `P/audit-b31-native-up.md`:
  - **P31-89 lambda 体根节点**:`ExpressionAnalyzer#visitLambdaFunctionExpr` 改成 `node.setChild(0, analyzeExpression(...))`;新测试 `LambdaBodyRootAnalyzeTest`(`replacedRootOfALambdaBodyIsKept` 修复后绿、撤改后红;`bodyThatIsNotReplacedIsUnchanged` 前后都绿)。
  - **P31-90 外连接 ON 子查询**:`RelationTransformer#parseJoinOnPredicate` 对要保留全部行的一侧不再按 semi/anti join 过滤(+8/-2 行);新测试 `SubqueryInOuterJoinOnTest`;新 `test/sql/test_spark_b31_native_outer_join_on_subquery/T`,R 待录。
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`;`cycle.sh fe-ut "<N24 的类列表>,LambdaBodyRootAnalyzeTest,SubqueryInOuterJoinOnTest,SparkB31Fix5Test,SparkB31Fix6Test,SparkB31Fix9Test,SparkB31Fix8Test,SubqueryTest,JoinTest" b31n56` → 应全绿;有红贴用例名和断言原文，**不改代码**(尤其 `SubqueryTest`、`JoinTest` 里计划文本若变了，原文贴给我)。
  2. `cycle.sh checkstyle` → 0(N55 若报未用 import 也一并贴)。
  3. `cycle.sh revert LambdaBodyRootAnalyzeTest P31-89`、`cycle.sh revert SubqueryInOuterJoinOnTest P31-90` → 都应 `REVERT OK`(撤改后新用例必须红)。
  4. `cycle.sh build b31n56` → `deploy`(自动 compat-deploy)。
  5. 集群上手工(默认方言 `set sql_dialect='starrocks'`)跑 `test/sql/test_spark_b31_native_outer_join_on_subquery/T` 里的语句,与 T 文件注释里的期望行逐条核对,再**另加一条 FULL OUTER JOIN 的 ON 子查询**(两侧各引用一次)看结果是否合理(应保留两侧所有行),把语句和结果贴给我;用临时库,用完 `drop database ... force`。
  6. `cycle.sh sql-record sql/test_spark_b31_native_outer_join_on_subquery` 录 R(不并入提交,贴给我核对);N55 的各项(二进制比较、`sql-record test_spark_b31_fix5`、`replay-check-all` 四模式、harness 四组)在这个构建上一起做,不用再单独构建 b31n55。
- 暂**不要**动方言侧:P31-72 的 coalesce 包装、P31-8 的拒绝等要等这一轮通过后我再放行(清单在 audit-b31-native-up.md 各节)。
- **N56 追加(2026-12-21,人定:EXISTS+UNION、count+HAVING 并入本轮;USING 限定名等本轮通过并提交后单独一轮)**,审计代理又写好两项(同样未编译未跑测试):
  - **P31-91 集合运算丢关联列**:`RelationTransformer#processSetOperation` 原来返回 `List.of()`,丢了各分支的关联列,外层 Apply 被当成不相关 EXISTS,外层列悬空,到统计估算才报 `only found column statistics`。改为把各分支关联列去重后传出(+4/-1),预期落到已有兜底 `ApplyExceptionRule`,报 `Not support the subquery!`(报错原文是读代码推出来的,以实际为准)。新测试 `SubqueryInSetOperationTest`;新 `test/sql/test_spark_b31_native_exists_union/T`。
  - **P31-92 标量 count+HAVING**:`ScalarApplyNormalizeCountRule`(+16/-1):HAVING 本来被拼进 LEFT JOIN 的 ON,滤掉的组未匹配后被 `ifnull(count,0)` 变成 0;改为 HAVING 只用到聚合输出且值里用到 count 时,值改成 `CASE WHEN having' THEN value' END`(count 换成 `ifnull(count,0)`),清掉 apply 的 predicate,并把 apply 输出列标为可空。新测试 `ScalarSubqueryCountHavingTest`;新 `test/sql/test_spark_b31_native_scalar_count_having/T`。
  - 追加到上面 N56 的步骤里(不用另外构建,同一个 b31n56):
    1. fe-ut 类列表另加 `SubqueryInSetOperationTest,ScalarSubqueryCountHavingTest,SparkB31Fix3Test`(`SubqueryTest`、`JoinTest` 已在);计划文本若变了,原文贴给我,**不改代码**。
    2. 步骤 3 另加 `cycle.sh revert SubqueryInSetOperationTest P31-91`、`cycle.sh revert ScalarSubqueryCountHavingTest P31-92` → 都应 `REVERT OK`。
    3. 步骤 5 另做:默认方言下手工跑两个新 T 目录里的语句,逐条对照 T 注释;额外跑一条**不相关**的 `EXISTS (select ... union select ...)`(无外层列)和一条没有 HAVING 的 `count` 标量子查询,结果应与修复前一致;用临时库,用完 `drop database ... force`。
    4. 步骤 6 另录:`cycle.sh sql-record sql/test_spark_b31_native_exists_union`、`cycle.sh sql-record sql/test_spark_b31_native_scalar_count_having`(R 不并入提交,贴给我核对)。
    5. `replay-check-all` **不要 `--update-expected`**:预期有变化(P31-91:s35、s42a 各约 13 条错误从 `only found column statistics` 变成 `Not support the subquery!`;P31-92:count-bug 7、8 与 scalar-subquery-select 43 预期变为 match),把四模式的差异清单原样贴给我,由我定分类后再更新期望;除这些之外出现的任何差异都要单列。
    6. harness 四组照常;`ScalarApply2AnalyticRule` 是否丢 HAVING(审计代理旁见,未验证)不用管。
- 审计代理报告:`P/audit-b31-native-up.md` 末尾"项 A/项 B"两节。

## N57 需求负责人:回复构建名阻塞(2026-12-21)
- 是我写错了:N56 追加说"同一个 b31n56",但你 08:53 已按 N56 原版构建部署了,里面没有 P31-91/92。**新构建名用 `b31n56b`**;旧 `stage/b31n56` 原样保留,不删不覆盖(它已部署的那一版里有 P31-89/90 和 N55 的摘取,你已验证过的项目——单测、revert、集群 T、FULL JOIN、N55 的 4 条 SQL——不用在 b31n56b 上重做,除非 b31n56b 上出现回归)。
- 接着做:`cycle.sh sync` → `cycle.sh build b31n56b` → `deploy`(自动 compat-deploy)→ 手工跑**三个**新 T 目录(`test_spark_b31_native_outer_join_on_subquery`、`test_spark_b31_native_exists_union`、`test_spark_b31_native_scalar_count_having`)+ N56 追加里的两条对照语句 → `sql-record` 三个目录(R 不并入提交,贴给我)→ N55 的 4 条 SQL 与 `sql-record sql/test_spark_b31_fix5` 在新构建上复核 → `replay-check-all` 四模式(不加 `--update-expected`,差异清单原样贴)→ harness 四组。
- 已验证过的部分(fe-ut 的新类、四个 revert)若与你的进度记录一致就不重跑。

## N58 需求负责人:方言侧撤改(P31-72、P31-8 部分)验证 + 一次性更新回放期望(2026-12-21)
- 前提:原生四项(P31-89/90/91/92)已提交(`07b70caae3a`、`9fbe73975c3`、`e4fc612ee0a`、`aa1fc5dc8cc`、`0e1264af656`),你在 b31n56b 上已验证。本轮是方言侧撤改,审计代理已改好工作树(未编译、未跑测试),详见 `P/audit-b31-native-up.md` 末尾"方言侧撤改"。**不要 push。**
- 内容:
  - **撤 P31-72**:删 `SparkExprBuilder#lambdaBody`(`visitLambda` 直接用 body);`SparkB31Fix9Test#lambdaBodyRewriteIsKept` 用例不变,现在靠 P31-89 保持绿。
  - **P31-8 只撤保留侧**:审计代理在集群上对 s42a 里被拒的 33 条逐条核对,保留侧 25 条结果与 Spark 4.2 全一致;LEFT SEMI/LEFT ANTI 的 ON 子查询引用右侧 8 条原生仍报 `Unknown error`,所以这部分拒绝保留(`SparkJoinConditionSubqueries` 收窄 +19/-54,撤改项 P31-8 保留,说明已改);删 `SparkB31Fix3Test#subqueryOnTheKeptSideOfAnOuterJoinIsRejected`。
  - 文档 en/zh/ja:删已知差异两条(外连接 ON 子查询、count+HAVING),Unsupported 里 ON 子查询那条只留"semi/anti 引用右侧",集合运算那条改写为分支形式并写明 `Not support the subquery!`。
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`;`cycle.sh fe-ut "SparkB31Fix3Test,SparkB31Fix9Test,LambdaBodyRootAnalyzeTest,SubqueryInOuterJoinOnTest,SparkB31Fix8Test,SparkFunctionTest,<N24 类列表>" b31n58` → 应全绿;有红贴用例名和断言原文,**不改代码**。
  2. `cycle.sh checkstyle` → 0(`SparkJoinConditionSubqueries` 的 import 顺序我刚改回 Expr 在 InPredicate 之前;`SparkExprBuilder` 若报未用 import 贴原文)。
  3. `cycle.sh revert SparkB31Fix3Test P31-8` → `REVERT OK`;`cycle.sh revert "LambdaBodyRootAnalyzeTest,SparkB31Fix9Test" P31-89` → `REVERT OK`(撤掉原生修复后 lambda 两个用例必须红)。
  4. `cycle.sh build b31n58` → `deploy`(自动 compat-deploy)。
  5. 重录两份 R(它们是方言批次的现有用例,`sql-record` 要求 R 不存在,先 `git rm`/移走旧 R 再录,**旧 R 留在本地备份**,不要提交前丢):
     - `test_spark_b31_fix8`:预期只有第 113 行两处 `map{k:coalesce(v)}` → `map{k:v}`、末尾 `(k, v) -> coalesce(v)` → `(k, v) -> v`;
     - `test_spark_b31_fix3`:预期第 8–10 行从拒绝报错变成 5 行 `1 None / 3 3 / 5 None / 7 None / 9 9`。
     新旧 R 做 `diff`,**除上述行外有任何差异都贴给我**;符合预期的 R 直接并入提交 `[Spark] Refresh batch 31 fix3/fix8 expected results after the native fixes`。
  6. `cycle.sh replay-check-all --update-expected`(四模式),然后再跑一次 `cycle.sh replay-check-all` 应 PASS。预期变化清单(审计代理给出,**以实际输出为准,多出的单列**):s42a 25 条、s35 in-joins 6 条从 `unsupported:docs-unsupported` 变 match;s42a in-subquery-in-join-condition 43/44 变 `known:error-class`;s42a 13 条从 `open:native-column-statistics` 变 `unsupported:docs-unsupported`;count-bug 7/8 与 scalar-subquery-select 43 变 match;s35/s35a/s42 里 higher-order-functions 各 3 行报错文本去掉 coalesce,分类不变。把 `--update-expected` 前后 `expected/*.tsv` 的 `git diff --stat` 与每个文件变化的条数贴给我。
  7. harness 四组 `--tag b31n58`(3.5/4.2 × false/true)。
  8. 提交(按放行拆分,提交说明末尾带 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`):① 方言代码与测试(SparkExprBuilder、SparkJoinConditionSubqueries、QueryAnalyzer 注释、SparkB31Fix3Test、SparkB31Fix9Test、LambdaBodyRootAnalyzeTest);② 文档 en/zh/ja;③ 两份 R;④ replay expected 与 `b31/open-native.md`、`toggle-fixes-p31.py`;进度记录你自己决定。
- 另一件事(审计代理旁见,不影响方言,不用处理):`RIGHT ANTI JOIN … ON … EXISTS(引用右侧)` 报 `Index 3 out of bounds for length 2`,`RIGHT SEMI` 同类报 `Unknown error`。原生缺陷,已记。

## N59 需求负责人:USING 连接限定名(P31-93)验证与提交(2026-12-21)
- 前提:N58 已提交(HEAD `fb301b5ba7b`)。审计代理已改好工作树(未编译、未跑测试),详见 `P/audit-b31-native-up.md` 末尾"项 C"。**不要 push。**
- 内容:USING 连接后另一侧的键列以隐藏字段(`Field.usingHidden`)保留,`nt2.k`、`t2.*` 可解析,不带限定的名字与 `*` 不变;作用域顺序为 合并列 → 被合并掉的键列(隐藏)→ 其余列。改动:Field/RelationFields/QueryAnalyzer/SelectAnalyzer/RelationTransformer 五个原生文件、`SparkViewAliases`、en/zh/ja 文档、新测试 `JoinUsingQualifiedNameTest`、新 test/sql 目录 `test_spark_b31_native_using_qualifier`、撤改项 P31-93。
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`;`cycle.sh fe-ut "JoinUsingQualifiedNameTest,JoinTest,AnalyzeJoinTest,AnalyzeAsofJoinTest,AnalyzeStmtTest,TableFunctionTest,TrinoQueryTest,SparkParserBasicTest,SparkB31Fix3Test,<N24 类列表>" b31n59`。USING 是公共路径,N24 全量必跑。有红贴用例名与断言/计划原文(JoinUsingQualifiedNameTest 里 OUTPUT EXPRS 列编号是推出来的,失败贴计划原文),**不改代码**。
  2. `cycle.sh checkstyle` → 0。
  3. `cycle.sh revert JoinUsingQualifiedNameTest P31-93` → 须 `REVERT OK`。
  4. `cycle.sh build b31n59` → `deploy`;核对制品与 FE 启动时间。
  5. 手工(临时库,用完 `drop database ... force`):`test_spark_b31_native_using_qualifier` 8 条逐条对照 T 注释(期望取自本地 Spark 4.2);再附加对照:默认方言下 `t1 JOIN t2 USING (k)` 的 `SELECT *`、`t1.*`、`select k` 与修复前一致。
  6. `cycle.sh sql-record sql/test_spark_b31_native_using_qualifier` → R 逐条核对后并入提交;harness 的 `test_spark_b31_*` 全量(四组 `--tag b31n59`)。
  7. `cycle.sh replay-check-all --update-expected`,再跑一次 `replay-check-all` 应 PASS。预期转 match(以实际输出为准,多出的单列):s35 36 条、s42a 37 条 —— using-join(s35/s42a:4 18 26 34 原 P0;5 6 7 8 10 19 20 21 22 27 28 29 30 31 35 36 37 39 40 原 P2;41 仅 s42a),natural-join(12 15 22 26 30 原 P0;16 17 18 19 20 23 27 29 原 P2)。**不应变**:natural-join 32、33(c1 ambiguous,另因)、24(known:error-class)。s35a/s42 预期无分类变化。贴 expected 变化条数。
  8. 提交拆三个(署名同前,**不 push**):① `[BugFix] Resolve the qualified names of the columns of a USING join`:五个原生文件、JoinUsingQualifiedNameTest、test/sql 新目录含 R;② `[Feature] Spark dialect: ...`:SparkViewAliases 与 en/zh/ja 文档;③ `[Tool] ...`:toggle-fixes-p31.py、open-native.md、audit-b31-native-up.md、replay expected 与记录。

## N60 需求负责人:回复 N59 的 q3 STOP(2026-12-21)
- 结论:q3 的 `ORDER BY k` 歧义是 SR 既有的 ORDER BY 规则(输出层有三个同名 k 即报歧义,不回落到 FROM 层),与 P31-93 无关,代码**不修**;审计代理已把 T 的 q3 改成 `ORDER BY 3, uq2.v2`(第 3 列即合并列 k),期望行不变,本地 Spark 4.2 实测一致。定位记录在 `P/audit-b31-native-up.md` "项 C 补"。
- 继续 N59 的步骤 5 之后,**不用重新构建、不重跑 fe-ut 与 revert**(b31n59 保持):
  1. 先 `cycle.sh sync`(T 已改);在 b31n59 上手工重跑 q3(新写法)应得 5 行 (NULL,four,four)(one,one,one)(one,one,one)(three,NULL,three)(two,two,two),其余 7 条已核对过不用重做。
  2. `cycle.sh sql-record sql/test_spark_b31_native_using_qualifier`(注意是 `sql/` 前缀,R 目前不存在),逐条核对 R 与 T 注释,贴给我 R 的 q3 部分;R 并入提交 ①。
  3. harness 的 `test_spark_b31_*` 全量与四组 `--tag b31n59`。
  4. `replay-check-all --update-expected`,再跑一次 `replay-check-all` 应 PASS;变化清单按 N59 第 7 步核对(s35 36 条、s42a 37 条转 match;natural-join 32、33、24 不变),多出的单列。
  5. 按 N59 第 8 步拆三个提交,不 push。

## N61 需求负责人:回复 N60 的 q3 STOP(2026-12-21)
- 结论:上一轮"改 ORDER BY 3"在 SR 上没验证,是错的。真正原因是 SR 既有缺陷:带 ORDER BY 且输出里有不带限定的 SlotRef 与同名异源的其他输出项时(`QueryTransformer#projectForOrder` 登记 ORDER BY 作用域时再解析),不论 ORDER BY 写什么都报 `Column 'k' is ambiguous`;不用 USING 也复现(`select t1.a as k, t2.b as k, k from ... order by 3`)。与 P31-93 无关,代码不修,另登记 `open:native-order-by-duplicate-output-names`。
- T 的 q3 已改成别名写法:`SELECT uq1.k AS a, uq2.k AS b, k AS m FROM uq1 FULL OUTER JOIN uq2 USING (k) ORDER BY m, uq2.v2;`。审计代理已在 b31n59 的 SR 上把整份 T 的 8 条逐条跑过,与 T 注释一致(记录在 `P/audit-b31-native-up.md` "项 C 补 2")。
- 你的做法:`cycle.sh sync`(T 已改)→ 在 b31n59 上手工重跑 q3 新写法,应得 (NULL,four,four)(one,one,one)(one,one,one)(three,NULL,three)(two,two,two),与你上次其余 7 条结果一并确认 → 然后按 N60 的 2–5 步继续:`cycle.sh sql-record sql/test_spark_b31_native_using_qualifier`、harness、`replay-check-all --update-expected` 加复跑 PASS、拆三个提交。不重新构建,不重跑 fe-ut 与 revert。

## N62 需求负责人:两个 known 分类与 HAVING 文档(2026-12-21)
- 前提:N59/N61 已提交(`0fe3b66a45c`、`892d4f51db4`、`b6c2bda65a1`)。回放里 s42a 有 11 条从 error-class 变成 open:P1,审计代理核对:不是 P31-93 新带来的宽松,而是去掉了前面的报错后露出的两个既有差异(自连接无别名 P31-17;Spark 不解析 HAVING 之上 ORDER BY 里聚合内的列),已决定不在 SR 侧补拒绝,归为 `known:self-join-unaliased` 与 `known:order-by-over-having-aggregate`。详见 `P/audit-b31-native-up.md` "项 C 补 3/补 4"。**不要 push,不重新构建。**
- 工作树已改(未提交):`tools/spark-compat/sqltest/classify.py`、`test_classify.py`、en/zh/ja 文档(各加一条已知差异)、`b31/open-native.md`、`audit-b31-native-up.md`。
- 步骤:
  1. `cycle.sh sync`。
  2. 在 `tools/spark-compat/sqltest` 下 `python3 -m unittest test_classify` → 29 个全过(贴输出);若 cycle.sh 有对应固定入口则用它。
  3. `cycle.sh replay-check-all --update-expected`,贴各模式 expected 变化条数。预期只有 s42a 变 **27 条**(open:P1 → known):join-resolution-edge-cases 10/11/12 → `known:self-join-unaliased`;order-by-and-having-on-top-of-aggregate-with-join 110-121、134-145 共 24 条 → `known:order-by-over-having-aggregate`。s35/s35a/s42 应为 0。多出的单列。
  4. 再跑一次 `replay-check-all` → 四模式 PASS。
  5. 提交(不 push):`[Feature] Spark dialect: document ORDER BY over HAVING under an aggregate as a known difference`(三份文档);`[Tool] spark-compat: known classes for self-join without alias and ORDER BY over HAVING`(classify.py、test_classify.py、s42a.tsv、open-native.md、audit-b31-native-up.md、progress)。

## N63 需求负责人:原生缺陷 C(ScalarApply2AnalyticRule 丢 HAVING)验证与提交(2026-12-21)
- 前提:N62 已提交(HEAD `5f8d9d11d46` 起)。审计代理已改好工作树(未编译、未跑测试),详见 `P/audit-b31-native-up.md` "项 D(C 修复)"。**不要 push。** 这是默认方言的原生缺陷(origin/main 也有),代码与测试不引用 Spark 方言。
- 内容:`ScalarApply2AnalyticRule#check` 加 `applyOp.getPredicate() == null`(apply 谓词即子查询的 HAVING),带 HAVING 的相关标量子查询不再改写成窗口函数,走普通解相关;不带 HAVING 的计划不变。新测试 `ScalarApply2AnalyticHavingTest`、新 test/sql 目录 `test_spark_b31_native_scalar_having_analytic`(只有 T)、撤改项 P31-94。
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`;`cycle.sh fe-ut "ScalarApply2AnalyticHavingTest,SubqueryTest,ScalarSubqueryCountHavingTest,SubqueryInSetOperationTest,WindowTest,<N24 类列表>" b31n63`。**先红后绿的补证**:新测试的"红"由第 3 步 revert 提供。有红贴用例名与计划原文;`subqueryWithHavingKeepsTheHaving` 断言 `: count > 1`/`: min > 6`,审计代理没在单测环境核对 HAVING 在计划里的显示形态,失败就贴计划原文,**不改代码**。
  2. `cycle.sh checkstyle` → 0。
  3. `cycle.sh revert ScalarApply2AnalyticHavingTest P31-94` → 须 `REVERT OK`。
  4. `cycle.sh build b31n63` → `deploy`;核对制品与 FE 启动时间。
  5. 手工(临时库,用完 `drop database ... force`):T 的 C1、C2 不应再有 (2,5),应为 (1,20)(1,20)(3,7)×4;C4 不带 HAVING 仍含 (2,5)、EXPLAIN 仍有 ANALYTIC。另外附一条:C1 的 EXPLAIN,确认出现 having 过滤、没有 ANALYTIC,贴计划相关几行。
  6. `cycle.sh sql-record sql/test_spark_b31_native_scalar_having_analytic` → R 逐条核对 T 注释后并入提交。
  7. harness 四组 `--tag b31n63`;`replay-check-all`(不加 `--update-expected`)预期无变化,有差异原样贴给我。
  8. 提交拆两个(署名同前,不 push):① `[BugFix] Keep the HAVING of a correlated scalar subquery out of the window rewrite`:`ScalarApply2AnalyticRule.java`、`ScalarApply2AnalyticHavingTest.java`、test/sql 新目录含 R;② `[Tool] ...`:`toggle-fixes-p31.py`、`b31/open-native.md`、`audit-b31-native-up.md`、progress。

## N64 需求负责人:原生缺陷 A(同名输出 + ORDER BY 报歧义)验证与提交(2026-12-21)
- 前提:N63 已提交(HEAD `d83fd0444df`)。审计代理已改好工作树(未编译、未跑测试,修复后行为未在 SR 验证),详见 `P/audit-b31-native-up.md` "项 E(A 修复)"。**不要 push。** 原生缺陷,默认方言也受益,原生部分不引用 Spark 方言。
- 内容:`QueryTransformer#projectForOrder` 对"不带限定的 SlotRef 且按名字在输出层命中多个字段"的输出项,按它自己的输出字段下标登记(`ExpressionMapping#put(Expr,int,ColumnRefOperator)`),不再按名字解析;原先能跑的语句仍走原来的 `put`。新测试 `OrderByDuplicateOutputNamesTest`、两个 test/sql 目录(`test_spark_b31_native_order_by_duplicate_output` 默认方言;`..._spark` Spark 方言)、撤改项 P31-95。B 类(`ORDER BY k` 本身按名字歧义)不在本次范围,仍应报错。
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`;`cycle.sh fe-ut "OrderByDuplicateOutputNamesTest,OrderByTest,SelectStmtTest,SubqueryTest,WindowTest,AggregateTest,DistinctAggTest,SetTest,WithTest,CTEPlanTest,ViewPlanTest,ExpressionTest,JoinTest,AnalyzeSingleTest,AnalyzeJoinTest,JoinUsingQualifiedNameTest,ScalarApply2AnalyticHavingTest,<N24 类列表>" b31n64`(不存在的类名如实报告并跳过)。**projectForOrder 影响所有 ORDER BY**,任何红都要贴用例名与计划/断言原文,**不改代码**。
  2. `cycle.sh checkstyle` → 0。
  3. `cycle.sh revert OrderByDuplicateOutputNamesTest P31-95` → 须 `REVERT OK`。
  4. `cycle.sh build b31n64` → `deploy`;核对制品与 FE 启动时间。
  5. 手工(临时库,用完 `drop database ... force`):两个 T 目录逐条对照注释;**另跑风险补充项**(审计代理未验证):聚合路径 `select k, sum(a) as k from t group by k order by 1`、DISTINCT + ORDER BY(`select distinct a as k, k from t order by 2`)、大小写不同的同名(`select a as K, k from t order by 2`)、UNION 分支内同名输出加外层 ORDER BY、CTE/视图内同名输出;每条与 strict=false 的结果对照,与本地 Spark 或逻辑预期不一致的贴给我。
  6. `cycle.sh sql-record` 两个目录:`sql/test_spark_b31_native_order_by_duplicate_output`、`sql/test_spark_b31_native_order_by_duplicate_output_spark`,R 逐条核对 T 注释(Spark 目录里 B 类对照两条应仍报 ambiguous)后并入提交。
  7. harness 四组 `--tag b31n64`;`replay-check-all`(不加 `--update-expected`)预期**无变化**,有差异原样贴给我再定。
  8. 提交拆三个(署名同前,不 push):① `[BugFix] Map an unqualified output column by its field when the output names clash under ORDER BY`:QueryTransformer、ExpressionMapping、OrderByDuplicateOutputNamesTest、原生 test/sql 目录含 R;② `[Spark] ...`:Spark 方言 test/sql 目录含 R;③ `[Tool] ...`:toggle-fixes-p31.py、open-native.md、audit-b31-native-up.md、progress。

## N65 需求负责人:回复 N64 的 fe-ut 红(2026-12-21)
- 结论:`OrderByDuplicateOutputNamesTest` 两个 Error 的报错点不在 `projectForOrder` 的登记,而在其后的 `project()`(它对每个表达式再做一次按名字的 `ExpressionMapping#put`)。审计代理已在 `QueryTransformer` 抽出 `isAmbiguousOutputColumn(Scope, Expr)`,`projectForOrder` 与 `project()` 共用,满足条件时只写 `expressionToColumns`;撤改项 P31-95 改为让该判断恒为 false。测试与 T 目录不变。详见 `P/audit-b31-native-up.md` 项 E 末尾"项 E 修订"。该定位仍是代码推演,**没有完整栈,修后行为未在 SR 验证**。你那边 1540 个其它用例全绿说明原有路径未被破坏,谢谢。**不要 push。**
- 请按顺序做:
  1. `cycle.sh sync`。
  2. 先只跑 `cycle.sh fe-ut "OrderByDuplicateOutputNamesTest" b31n64`。**仍红就贴完整 Java 栈(surefire 报告里的 stack trace,含 QueryTransformer/ExpressionMapping 的行号),然后停下回报**,不改代码。
  3. 通过后跑 N64 同一份类列表(新类 + 受影响类 + N24 全量,类名不存在的照旧跳过并报告)tag b31n64。有红贴用例名与断言原文,不改代码。
  4. 之后沿用 N64 第 2–8 步:checkstyle → `revert OrderByDuplicateOutputNamesTest P31-95` 须 REVERT OK → build/deploy `b31n64` → 手工跑两个 T 目录与五种补充语句(聚合、DISTINCT、大小写、UNION、CTE/视图;每条与 strict=false 对照;DISTINCT 另加一条 Spark 方言下的 FLOAT/DOUBLE 同名输出 + DISTINCT,审计代理标注为剩余缺口,如实贴结果)→ sql-record 两个目录 → harness 四组 → `replay-check-all` 不加 `--update-expected`,预期无变化 → 拆三个提交(原生修复 / Spark 方言 test/sql / 记录),不 push。

## N66 需求负责人:回复 N65 的 Spark T 录 R 失败(2026-12-21)
- 原因:Spark 目录的 T 末尾没切回默认方言(同类目录如 `test_spark_b31_fix8` 末尾有 `set sql_dialect = 'starrocks';`),连接残留 spark 方言导致框架 tearDown 建 `t_r_db.t_r_table` 失败。**我已在工作树的该 T 末尾补了 `set sql_dialect = 'starrocks';`**(未提交,你一并提交)。其余 N65 的结果(类列表全绿、REVERT OK、b31n64 部署、两个 T 手工与五种补充语句、默认方言目录 R 已录)我已读,没有问题;视图内同名输出不能创建(Duplicate column name)属既有行为,不用处理。
- 请继续:
  1. `cycle.sh sync`(T 已改);`cycle.sh sql-record sql/test_spark_b31_native_order_by_duplicate_output_spark` → 应 `1 OK`;R 逐条核对 T 注释(A1/A2/A3 三条结果行,B1/B2 两条的报错文本为 `Column 'k' is ambiguous`)并贴给我 R 的这几段。
  2. harness 四组 `--tag b31n64`;`replay-check-all`(不加 `--update-expected`)预期无变化,有差异原样贴给我。
  3. 提交拆三个(署名同前,不 push):① `[BugFix] Map an unqualified output column by its field when the output names clash under ORDER BY`(QueryTransformer、ExpressionMapping、OrderByDuplicateOutputNamesTest、`test_spark_b31_native_order_by_duplicate_output` 含 R);② `[Spark] ...`(`..._spark` 目录含 R);③ `[Tool] ...`(toggle-fixes-p31.py、open-native.md、audit-b31-native-up.md、progress)。

## N67 需求负责人:原生缺陷 D(semi/anti 连接 ON 里相关子查询引用右侧)验证与提交(2026-12-21)
- 前提:HEAD `dda2d602360`,构建 b31n64 已部署。审计代理已改好工作树(未编译、未跑测试,修后行为全部未在 SR 验证),详见 `P/audit-b31-native-up.md` "项 G(D 修复)"。**不要 push。**
- 内容:`RelationTransformer#isJoinLeftRelatedSubquery`:关联字段属于 ON 作用域(`RelationId.of(node)`)时按下标判断左右侧(小于左侧字段数为左),不再从连接自身字段按下标取、不再比别名;其它来源仍走原逻辑。新测试 `SubqueryInSemiAntiJoinOnTest`(右侧 D1/D2/D3/D7/D7b/D8、嵌套左侧三条、引用左侧回归)。**方言侧撤改**:工作树里已删 `SparkJoinConditionSubqueries.java`(-140,`git status` 显示 ` D`,未暂存)、`QueryAnalyzer` 去掉 import 与调用、`SparkB31Fix3Test` 拒绝用例改为"能出计划"、三语文档删 Unsupported 一条、`toggle-fixes-p31.py` 新增 P31-96 并删 P31-8。两个 test/sql 目录:`test_spark_b31_native_semi_anti_on_subquery`(默认方言 12 条)、`..._spark`(回放 8 条原句,末尾已切回 starrocks 方言)。
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`;确认 hpdev 端 `SparkJoinConditionSubqueries.java` 也被删除(同步脚本是否处理删除请核对,没删就如实报告,不要手工删远端以外的东西)。
  2. 先单跑 `cycle.sh fe-ut "SubqueryInSemiAntiJoinOnTest" b31n67`:**红就贴完整栈或 `getLogicalFragmentPlan` 输出后停下**(计划断言是按 `LogicalPlanPrinter` 格式推演写的,RIGHT ANTI 布尔路径下 v8/v5 是否同在一个 JOIN 行也是推演;NOT EXISTS 与 EXISTS 同一路径也是推演)。通过后再跑 `SubqueryInOuterJoinOnTest,SubqueryTest,JoinTest,SparkB31Fix3Test,SparkB31Fix9Test,<N24 类列表>`,全绿后 tag b31n67。
  3. `cycle.sh checkstyle` → 0(`SparkJoinConditionSubqueries` 已删,若 QueryAnalyzer 报未用 import 贴原文)。
  4. `cycle.sh revert SubqueryInSemiAntiJoinOnTest P31-96` → 须 `REVERT OK`(新类前两个用例须红)。**不要 revert P31-8**(条目已删)。
  5. `cycle.sh build b31n67` → `deploy`;核对制品与 FE 启动时间。
  6. 手工(临时库,用完 `drop database ... force` 并复查):两个 T 目录逐条对照注释;NOT EXISTS 类(D7b、D3b、N4)与嵌套左侧 N1–N3 重点看。
  7. `cycle.sh sql-record sql/test_spark_b31_native_semi_anti_on_subquery` 与 `sql/test_spark_b31_native_semi_anti_on_subquery_spark`;R 逐条核对,Spark 目录 R 与 T 注释(本地 Spark 4.2 结果)比对,不一致的贴给我。
  8. harness 四组 `--tag b31n67`;`cycle.sh replay-check-all --update-expected` 后核对:s42a 8 条 unsupported:docs-unsupported → match(exists-in-join-condition 21/22/25/26、in-subquery-in-join-condition 17/18/21/22);其余应无变化,多出的单列(尤其 P31-8 撤掉后有无意外变化、scalar-subquery-predicate 53–55 与 set-op 57/58 预期不变);再复跑 `replay-check-all` 应 PASS。
  9. 提交拆三个(署名同前,不 push):① `[BugFix] Locate the correlated column of a semi or anti join ON subquery by its index`:RelationTransformer、SubqueryInSemiAntiJoinOnTest、原生 test/sql 目录含 R;② `[Feature] Spark dialect: drop the ON subquery rejection of a semi or anti join`:**用 `git rm` 提交删除的 SparkJoinConditionSubqueries.java**、QueryAnalyzer、SparkB31Fix3Test、三语文档、Spark test/sql 目录含 R、toggle-fixes-p31.py、open-native.md;③ `[Tool] ...`:audit-b31-native-up.md、expected/*.tsv、replay 记录、progress。

## N68 需求负责人:回复 N67 的 STOP(hpdev 上残留被删文件)(2026-12-21)
- 结论:`cycle.sh sync` 只传不删(脚本头部与 `plugin-prune` 的注释已写明)。`SparkJoinConditionSubqueries.java` 在 hpdev 树里残留是**无害**的:它是独立的类,本机已没有任何地方引用它(QueryAnalyzer 调用已删),残留只会让它被编译进构建但永不被调用。因此**不手工删远端文件**,照常往下做;这一点在最终验证里按下面的方式补证。
- 请继续 N67 第 2 步起,并加两条:
  1. 本机 `git grep -n SparkJoinConditionSubqueries -- fe test docs tools` 应无任何引用(笔记/记录文件不算),把输出贴进进度。
  2. N67 全部通过后,在进度里写明"hpdev 树残留 `SparkJoinConditionSubqueries.java`,构建里带着这个未被调用的类,未影响结果";最终 push 前需要一次干净构建(把 hpdev 树对齐到 HEAD)的事我会另行安排,你不用处理。
- 其余步骤、预期与提交拆分同 N67(提交②用 `git rm` 提交该文件删除)。

## N69 需求负责人:Spark 方言 ORDER BY 输出歧义回落到 FROM 层(B,P31-97)验证与提交(2026-12-21)
- 前提:HEAD `ad9541cbe0a`(D 已提交,构建 b31n67;hpdev 树里残留的 `SparkJoinConditionSubqueries.java` 我已手工删除,`sync --check` 一致)。审计代理已改好工作树(未编译、未跑测试,修后行为**全部未在 SR 验证**),详见 `P/audit-b31-native-up.md` "项 H(B 修复)"。**不要 push。**
- 内容:`Scope` 新增标志 `ambiguityFallsBackToParent`,输出层同名多个匹配时,若 FROM 层恰有一个同名列且通过 `resolvesAgainOnParent` 安全检查则回落;`SelectAnalyzer` 仅在"非 DISTINCT 且 `SparkClauseNames.orderByReadsFromOnAmbiguity(sortClause)`"时设标志(方言钩子沿用已有的 `SparkSemantics.of`,与同方法里 `SparkGroupByAll.expand`、`SparkClauseNames.resolve` 写法一致);`QueryTransformer` 两处小改(带标志时不登记同名别名键;聚合分组键在输出层按名字歧义时只写 `expressionToColumns`)。新测试 `SparkB31OrderByFallbackTest`,新 T 目录 `test_spark_b31_native_order_by_fallback_spark`,撤改项 P31-97,classify 去掉 order-by 13、having-recursive 26/28 的 known:duplicate-column-name,文档三语去掉 ORDER BY 的重名列例子。
- **风险说明(请知悉)**:审计代理发现另一个既有原生缺陷 E2(与本次无关,默认方言也有,**静默错结果**):`select t.a as k from t order by t.k` 现在按 a 排,Spark 按 t.k 排。B 的安全检查是为了不让回落踩到 E2;因此 `a AS k, a + 1 AS k ORDER BY k` 与 `t.a AS k, u.c AS k ... USING (k) ORDER BY k` 仍报 ambiguous,T 和单测里列为"未覆盖形态"。E2 我另行登记,不在本轮处理。
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`;先单跑 `cycle.sh fe-ut "SparkB31OrderByFallbackTest" b31n69`:**红就贴完整输出(含 Java 栈)后停下**(计划里的列号与 B3 合并列 `1: v1` 是按 PlanTestBase 的 t0 列号推演写的,可能不准;若只是列号写法不对,贴计划原文,不要改代码)。通过后跑 `SparkB31Fix3Test,SparkB31Fix9Test,OrderByDuplicateOutputNamesTest,SparkSetOperationOrderByTest,SparkB18SemanticsTest,SubqueryTest,JoinTest,OrderByTest,SelectStmtTest,AnalyzeSingleTest,AnalyzeJoinTest,SubqueryInSemiAntiJoinOnTest,<N24 类列表>`,全绿后 tag b31n69。
  2. `cycle.sh checkstyle` → 0。
  3. `cycle.sh revert SparkB31OrderByFallbackTest P31-97` → 须 `REVERT OK`(新类前三个用例须红)。
  4. `cycle.sh build b31n69` → `deploy`;核对制品与 FE 启动时间。
  5. 手工(临时库,用完 `drop database ... force` 并复查):T 目录 13 条逐条对照注释;另加 E2 现状的一条对照(`select t.a as k from t order by t.k` 在 Spark 方言下的结果,如实贴,预期仍是按 a 排,属既有缺陷)。
  6. `cycle.sh sql-record sql/test_spark_b31_native_order_by_fallback_spark` → R 逐条核对 T 注释(本地 Spark 4.2 结果),不一致的贴给我。
  7. harness 四组 `--tag b31n69`;`cd tools/spark-compat/sqltest && python3 -m unittest test_classify`(贴输出)。
  8. `cycle.sh replay-check-all --update-expected`,核对 s42a 预期 **9 条转 match**:name-precedence 8、11、12、14、15,order-by 13,having-recursive 26、28,group-by-alias 28。**name-precedence 9 应仍报错(两边都错,不产生新 P1)**;不应变:name-precedence 20、21、41、42、38、39、40、19,group-by-alias 27、29,cte 50,union-resolution 2,select_implicit 21、34。多出的变化单列,尤其任何"known/error-class → open:P1"的新回归;再复跑 `replay-check-all` 应 PASS。
  9. 提交拆三个(署名同前,不 push):① `[Feature] Spark dialect: let ORDER BY read the FROM clause when a select-list name is ambiguous`:Scope、SelectAnalyzer、QueryTransformer、SparkClauseNames、SparkB31OrderByFallbackTest、T 目录含 R、toggle-fixes-p31.py、open-native.md;② `[Doc] ...`:三语文档、classify.py、test_classify.py;③ `[Tool] ...`:audit-b31-native-up.md、expected/*.tsv、replay 记录、progress。

## N70 需求负责人:回复 N69 第 1 步的红(2026-12-21)
- 结论:你贴的三份计划本身是对的(`order by: <slot 1> 1: v1 ASC`,OUTPUT EXPRS 也符合,没有 ambiguous 报错——B 的修复在计划层生效了)。红在测试断言写法:`assertOrderBy` 的正则要求排序键后面跟一个空格,而计划里 `ASC`/`DESC` 后直接换行。**我已把 `SparkB31OrderByFallbackTest#assertOrderBy` 的正则改成 `Pattern.quote(key) + "\\s"`**(只改了这一处断言,未提交,你一并提交)。注意 `nameOfSeveralItemsReadsTheFromClause` 里 B1 之后的 B4/常量别名断言没被执行到(B1 先失败),重跑后若有新的红,贴计划原文,不要改代码。
- 请继续:`cycle.sh sync` → 重跑 `cycle.sh fe-ut "SparkB31OrderByFallbackTest" b31n69`;通过后按 N69 第 1 步后半起往下做(受影响类 + N24,tag b31n69 → checkstyle → revert P31-97 → build/deploy b31n69 → 手工 T 与 E2 对照 → sql-record → harness → test_classify → 回放 --update-expected 按清单核对 → 拆三个提交),不 push。

## N71 需求负责人:全量回归第一段(干净构建 + FE 全量单测 + test/sql + 回放 + harness)(2026-12-22)
- 前提:HEAD `17cf8ca6d4d`,B(P31-97)已提交;第 31 批后半的原生修复(P31-89..97)全部落地。人已批准做全量回归,范围:FE 全量单测、全部 `test_spark_*` 与相关上游 test/sql、四模式回放、harness 四组;TPC-DS 集群结果对照放第二段(N72,等我核对 `tpcds-ab` 脚本入口后另发)。BE 代码本批未改,不跑 BE 单测。**不要 push。**
- 我已只读核对:hpdev 树里除构建产物外没有多余的 Java 源文件(`SparkJoinConditionSubqueries.java` 已于 21:5x 手工删除,`sync --check` 一致)。**部署授权:同意部署 `b31reg`。** 构建名 `b31reg` 不覆盖已有 stage;若 `stage/b31reg` 已存在就 STOP。
- 请按顺序做(固定脚本,贴输出;每一段结束在进度里写一条,别等全做完才写):
  1. `cycle.sh sync --check` → 一致;`cycle.sh build b31reg` → `deploy b31reg`,核对制品 sha 与 FE 启动时间。构建完成后我会另行核对 fe-core jar 里没有 `SparkJoinConditionSubqueries.class`,你不用处理。
  2. FE 全量单测,分三段(每段 tag 不同,每段日志 3 小时超时):`cycle.sh fe-ut "com/starrocks/sql/**/*Test" b31reg-sql`;`cycle.sh fe-ut "com/starrocks/connector/**/*Test" b31reg-connector`;`cycle.sh fe-ut "com/starrocks/**/*Test,!com/starrocks/sql/**/*Test,!com/starrocks/connector/**/*Test" b31reg-rest`。**若 `--test` 不接受这种 pattern 语法(0 个用例或报错),不要自己拼别的命令,贴原样输出后 STOP。** 每段贴 `Tests run/Failures/Errors/Skipped` 汇总;失败逐条列出类名与断言/异常首行(不要只给计数)。失败不要自己判断是否既有,贴给我归因。
  3. test/sql(`cycle.sh sql <目录>` 逐个):全部 `test_spark_*` 目录(共 45 个,按目录列表逐个跑;已有 R 的直接跑,不加 record);上游相关目录:`test_subquery test_join test_sort test_sort_nan test_sort_key test_set_operation test_union test_cte test_window_function test_asof_join test_nest_loop_join test_skew_join`。每个目录 1 行结果(OK / FAILED + 失败用例名),失败的贴首个差异片段。
  4. `cycle.sh replay-check-all`(不加 `--update-expected`)→ 四模式应全 PASS;harness 四组 `--tag b31reg`。
  5. 汇总写 `P/regression-b31/report.md`(新文件):制品 sha/FE 启动时间、各段命令与结果、失败清单(类/目录/首行)、未跑项与原因;进度记录一条"全量回归第一段完成",并提交(`[spark-dialect] 第 31 批:全量回归第一段报告`,不 push)。
- 失败处理:任何失败先贴给我,不要改代码、不要回退;全部结束后我归因(是否既有、是否与 P31-89..97 相关)。

## N71 补(需求负责人,2026-12-22 01:30):connector 段 1 Error 的归因与处理
- `IcebergPartitionUtilsTest.testNormalizeTimePartitionName`:`IOException: Couldn't create folders null`,栈顶 `TableTestBase.newFolder`(Iceberg 测试基类建临时目录失败)。这是测试基础设施/环境问题(临时目录),不涉及分析器、优化器、方言代码,与 P31-89..97 无关的可能性很大;**暂定"环境/偶发",不阻塞**。
- 做法:继续第 3 段及后续步骤,不动代码。N71 全部做完、hpdev 空闲后,**单独重跑一次** `cycle.sh fe-ut "IcebergPartitionUtilsTest" b31reg-iceberg-rerun` 并贴结果:过 = 偶发(记入报告),仍红 = 贴完整栈,我再归因(届时在不含本批改动的基线上对照)。
- 第 1 段 sql 7441 个用例全绿的结果我已读到,谢谢。

## N71 补 2(需求负责人,2026-12-22 02:30):rest 段 1 Failure 的归因与处理
- `ProcProfileCollectorTest.runAfterCatalogReady:61 prev: 4, after: 2`:这是进程 profile 文件按时间/个数清理的测试,断言文件数的增减,与分析器、优化器、方言代码无关,时间与磁盘状态相关,**暂定"既有/偶发",不阻塞**。
- 做法:继续 test/sql 与后续步骤。全部结束、hpdev 空闲后,与 Iceberg 那条一起**各单独重跑一次**:`cycle.sh fe-ut "ProcProfileCollectorTest" b31reg-profile-rerun`、`cycle.sh fe-ut "IcebergPartitionUtilsTest" b31reg-iceberg-rerun`,贴结果。
- rest 段 12722 个用例仅此 1 个失败的结果我已读到。

## N72 需求负责人:全量回归 test/sql 失败的归因(基线对照)与后续(2026-12-22)
- 背景:N71 报告第 3 节 8 个失败用例。审计代理(`P/audit-b31-native-up.md` "项 I")判断:`test_join_using_comprehensive`(Test 73)与 `test_subquery/test_not_in`(T 第 24、25 行)都是上游 R 记录了旧行为/错误期望,现在的结果与 Spark 4.2 一致;`test_spark_b31_native_order_by_duplicate_output_spark` 的 R 因 B(P31-97)过期,T 已改;另 5 个是 `replication_num=3` 建表失败(共享集群 1 个 BE,FE `default_replication_num=3`)。**这些结论里 `test_not_in` 没有基线证明**(这个目录以前没在本项目集群上跑过),所以先做基线对照再重录 R。**不要 push。**
- **部署授权:同意部署 `b31fix11b`(基线,批 31 原生修复之前的最后一个构建)与之后同意部署回 `b31reg`。**
- 请按顺序做(固定脚本,贴输出):
  1. `cycle.sh deploy b31fix11b`,核对制品与 FE 启动时间。
  2. 基线跑 `cycle.sh sql sql/test_subquery`、`cycle.sh sql sql/test_join`(整目录),把每个目录的结果与失败用例逐条贴出,特别是 `test_not_in` 与 `test_join_using_comprehensive` 是否通过(通过 = R 在基线上成立)。
  3. `cycle.sh deploy b31reg`(回到当前构建),核对 FE 启动时间。
  4. **判定**:① `test_not_in` 在基线通过(与 R 一致)而在 b31reg 失败 → 是回归,**STOP 贴结果给我**,不重录;② 基线也返回 2 行(与 b31reg 一致)→ R 是错的,按下一步重录。③ `test_join_using_comprehensive` 基线通过、b31reg 失败属预期(P31-93 修了限定名,变化方向与 Spark 一致),可重录。
  5. 仅当判定允许时:`cycle.sh sync`(T 已改、`JoinUsingQualifiedNameTest` 新增了回归用例);`cycle.sh fe-ut "JoinUsingQualifiedNameTest,SubqueryInOuterJoinOnTest,SubqueryTest,JoinTest,<N24 类列表>" b31n72`(新用例列号是推演,红了贴计划原文);`cycle.sh checkstyle`;`cycle.sh revert JoinUsingQualifiedNameTest P31-93` 须 `REVERT OK`。
  6. 重录三份 R(源码没改,沿用 b31reg,不必重建):`test_spark_b31_native_order_by_duplicate_output_spark` 先 `git rm` 旧 R 再 `sql-record`;上游 `test_join_using_comprehensive` 与 `test_not_in` 的 R 只接受上面说的两处变化(Test 73 变 5 行 `(1,1,t1_1,t2_1,1,t5_1,NULL,MEDIUM)` 为首;test_not_in 第 24、25 行变 2 行),其它差异原样贴回,不要接受。上游 R 的重录方式:用该目录的 `cycle.sh sql-record` 不适用(R 已存在)时 STOP 问我,不要自己拼命令。
  7. 再跑 `sql/test_join`、`sql/test_subquery` 全目录;harness 与 `replay-check-all`(预期无变化);提交拆两份(不 push):上游 R 重录(说明依据:P31-93 + 基线对照 + Spark 4.2 对照);Spark 方言 T/R、`JoinUsingQualifiedNameTest` 与记录。
- 另有 5 个 `replication_num=3` 的用例(test_recursive_cte、test_lazy_materialize、test_union_all_with_topn、test_window_function 两个)**暂不处理**:验证它们需要把共享 FE 的 `default_replication_num` 临时改成 1(FE 配置,重启即失效),这属于改配置,我已向人请示,有结论后另发 N73。

## N73 需求负责人:上游 R 的重录方式(2026-12-22)
- 基线对照结果我已读到并认可:`test_not_in` 在 `b31fix11b` 上同样返回 2 行(R 本来就错,与本批无关);`test_join_using_comprehensive` 基线通过、b31reg 失败属 P31-93 的预期变化(与 Spark 4.2 一致);`test_lazy_materialize` 基线也失败(replication_num,环境限制)。结论:**无回归**。
- 上游目录不能用 `sql-record`(白名单、且要求 R 不存在)。用**复制到方言批次命名的临时目录录制,再对 R 做受控替换**的办法,不拼别的命令:
  1. 建两个临时目录(**不提交**):`test/sql/test_spark_b31_tmp_join_using/T/test_join_using_comprehensive.sql`(从 `test/sql/test_join/T/test_join_using_comprehensive.sql` 原样复制)与 `test/sql/test_spark_b31_tmp_not_in/T/test_not_in`(从 `test/sql/test_subquery/T/test_not_in` 原样复制)。
  2. `cycle.sh sql-record sql/test_spark_b31_tmp_join_using`、`cycle.sh sql-record sql/test_spark_b31_tmp_not_in`(当前部署的 b31reg)。
  3. 把新 R 与上游旧 R 做 `diff`:`test_join_using_comprehensive` **只允许** Test 73 一处变化(报错行 → 5 行结果,首行 `(1,1,t1_1,t2_1,1,t5_1,NULL,MEDIUM)`);`test_not_in` **只允许** 第 24、25 行两处(空 → 2 行 `2 2 None None None` / `1 1 None None None`)。把两份 diff 原样贴进进度。**有其它任何差异就不要替换,贴给我。**
  4. diff 符合时,用新 R 覆盖上游旧 R:`test/sql/test_join/R/test_join_using_comprehensive.sql`、`test/sql/test_subquery/R/test_not_in`;然后删除两个临时目录(不要留在工作树里,也不要提交)。
  5. 再跑 `sql/test_join`、`sql/test_subquery` 全目录:预期只剩 `test_lazy_materialize` 一个失败(环境限制,基线同样失败),`test_subquery` 应全过。
  6. harness 与 `replay-check-all`(预期无变化);提交拆两份(不 push):`[Test] Re-record upstream results changed by the USING join qualified names and a correlated NOT IN`(两份上游 R,提交说明写依据:P31-93、基线 b31fix11b 对照、Spark 4.2 对照、三值逻辑);`[Spark] ...`(Spark 方言 T/R、`JoinUsingQualifiedNameTest` 新用例、audit-b31-native-up.md、progress)。
- 另 4 个 `replication_num=3` 的用例暂不处理,等人对"临时改 default_replication_num"的答复。

## N74 需求负责人:回复 N73 的 STOP(临时 T 文件命名)(2026-12-22)
- 是我写漏了:`sql-record` 要求 `T/<目录名>`,所以临时目录里的 T 文件要**与目录名同名**。请把:
  - `test/sql/test_spark_b31_tmp_join_using/T/test_join_using_comprehensive.sql` 改名为 `test/sql/test_spark_b31_tmp_join_using/T/test_spark_b31_tmp_join_using`(内容不变,`mv`);
  - `test/sql/test_spark_b31_tmp_not_in/T/test_not_in` 改名为 `test/sql/test_spark_b31_tmp_not_in/T/test_spark_b31_tmp_not_in`(内容不变)。
- 然后按 N73 第 2 步起继续:`cycle.sh sql-record sql/test_spark_b31_tmp_join_using`、`cycle.sh sql-record sql/test_spark_b31_tmp_not_in`;新 R 位于 `test/sql/test_spark_b31_tmp_*/R/test_spark_b31_tmp_*`。diff 时注意:T 里的 `-- name:` 行(若有)决定 R 里的用例名,与上游 R 比较时用 `diff <新 R> <上游 R>`,头部用例名行如果因此不同,先贴给我再替换,不要硬替换。其余核对条件、替换、删临时目录、重跑两目录、harness、replay-check-all、拆两份提交,均同 N73。

## N75 需求负责人:回复 N74 的 STOP(末尾换行)(2026-12-22)
- 两份 diff 我已核对:`test_join_using_comprehensive` 只有 Test 73 一处(报错行 → 5 行,与 Spark 4.2 一致);`test_not_in` 只有第 31–32、36–37 行附近两处(各加 `2 2 None None None` / `1 1 None None None`)。**末尾换行差异可以接受并处理**:录制出的 R 末尾无换行是 `sql-record` 的写法,上游 R 末尾有换行。
- 请继续 N73 第 4 步起:用新 R 覆盖上游 R 之后,对 `test/sql/test_subquery/R/test_not_in` 补一个末尾换行(`printf '\n' >> 该文件`,仅当文件末尾没有换行时),使 `git diff` 只剩上面的两处新增、没有 `\ No newline at end of file`;对 `test_join_using_comprehensive.sql` 同样核对(它的 diff 里没有该提示,不用动)。把两个文件最终的 `git diff --stat` 与 `git diff` 贴进进度。然后删除两个临时目录,重跑 `sql/test_join`、`sql/test_subquery` 全目录(预期只剩 `test_lazy_materialize` 一个环境限制失败),harness 四组、`replay-check-all`(预期无变化),拆两份提交(不 push),同 N73 第 6 步。

## N76 需求负责人:全量回归第二段 — TPC-DS 对照(run11,v3 = b31reg)(2026-12-22)
- 人已批准(2026-12-22)。沿用 `P/batch31-release-gate.md` 的 D 段做法(第 173–193 行),**不改任何 tpcds 脚本**。我已改好 `P/tpcds/config.sh`(未提交,你一并提交):`RUN_NAME` 默认 `run11`;`COMMIT[v3]=17cf8ca6d4d`(b31reg 的构建源码,之后只有 notes、R、测试、报告提交);`NAME[v3]`、`ART[v3]` 指向 `stage/b31reg`;版本组合仍是 v0 / merge1 / v3。我已在 hpdev 上把旧的 `stage/v3`(b31rc1 的拷贝)**只改名**为 `stage/v3.b31rc1`(没删,run10 的结果目录也没动),现在 `stage/v3` 不存在,`run-all.sh all` 会把 b31reg 拷成新的 stage/v3。
- 范围:这是第 31 批后半原生修复(P31-89..97:子查询改写、ORDER BY、USING、窗口改写、半/反连接)对 TPC-DS 的正确性与性能对照。预期与 run10 一样:原生版本间 DIFF = 0,native `v3/v0`、`v3/merge1` ≤ 1.02,legacy/ansi `v3/merge1` ≤ 1.02,`GATE: PASS`,`variants.md` DIFF 全 0。
- 前提:hpdev 要**独占**(单测、harness、回放、test/sql、别的构建都已结束,现在符合);共享集群现在是 b31reg(N72 切回)。**不要在 TPC-DS 运行期间做别的 hpdev 操作**。
- 请按顺序做(固定脚本,贴输出):
  1. `cd $P/tpcds && ./run-all.sh ship`(预期 `queries: 103 statements`、`shipped to hpdev:...`)。
  2. `cd $P/gate-b31 && ./d-check.sh`(预期 `result: PASS`;若它因 stage/v3 写 "will be copied from .../stage/b31rc1" 之类的旧路径文字报 FAIL,贴原文停下,**不要改脚本**)。
  3. `cd $P/tpcds && nohup ./run-all.sh all > /home/app/workspaces/starrocks/b31-gate/tpcds-run11.log 2>&1 &`(后台,约 3 小时)。被别的负载打断(rc 3)时等 hpdev 空闲后原命令重跑,做完的轮会跳过。
  4. 完成后检查 `run11/report.md` 末行(应为 `GATE: PASS`)与 `variants.md` DIFF = 0,restore 打印 `IDENTICAL`;把 report.md 全文贴进进度。**不要跑 `gate-b31/z-final.sh`**(它按 b31rc1 检查集群,现在集群是 b31reg,会误报)。
- STOP 条件:任何阶段 `STOP`;`GATE: FAIL` 或 `GATE: INCOMPLETE`;Spark 方言模式 merge1 与 v3 之间有 DIFF(逐条列出,不要自己判断);被标"较慢且超出噪声"的语句逐条报告。
- 完成后提交(不 push):`[Tool] Spark dialect: TPC-DS run11 comparison config and report`(`tpcds/config.sh`、`regression-b31/report.md` 里追加第 7 节"TPC-DS run11"的结论摘要,progress)。

## N77 需求负责人:回复 N76 的 d-check FAIL(2026-12-22)
- 判定:两项 FAIL(`cluster is not stage/b31rc1`、`BASELINE v3 is not stage/b31rc1 (config.sh ART)`)只是 d-check.sh 里写死了"应为 b31rc1",而这次**有意**把 v3 换成 `b31reg`、集群也是 b31reg。其余所有实质检查都是 ok:无单测/无 harness 回放/无 test/sql/无其他 TPC-DS 在跑;`stage/v0`、`stage/merge1` 的 commit 与 MANIFEST 一致;`stage/v3 will be copied from .../stage/b31reg/fe-lib`;hpdev 与本机 config.sh、07-report.py 一致;数据完整;空间 190G;CPU 空闲 97%。**这两项 FAIL 可接受,不改 d-check.sh。**
- 请直接继续 N76 第 3 步:`cd $P/tpcds && nohup ./run-all.sh all > /home/app/workspaces/starrocks/b31-gate/tpcds-run11.log 2>&1 &`,并在进度里写明"d-check 两项 FAIL 为 b31rc1 写死预期,已由需求负责人 N77 判定可接受"。之后 N76 第 4 步及 STOP 条件不变。

## N78 需求负责人:P31-98(E2,方案 A)编译验证(2026-12-22)
- 人已批准实施 A(两种方言都改,以后可能单独提上游 PR/issue)。审计代理改动在工作树,**未编译、未提交**;修后行为全是读代码推演。设计与步骤依据见 `audit-b31-native-up.md` 项 J。部署授权:下面第 5 步可部署共享集群与 sparkcompat-35/42。
- 步骤(只用固定脚本,贴输出):
  1. `cycle.sh sync`。
  2. `cycle.sh fe-ut`,tag b31n78:先单跑 `OrderByRenamedColumnTest`;再跑 `OrderByTest,OrderByDuplicateOutputNamesTest,SparkB31OrderByFallbackTest,JoinUsingQualifiedNameTest,SparkB31Fix4Test,AnalyzeSingleTest,AnalyzeJoinTest,AnalyzeAggregateTest,AnalyzeDistinctOrderByTest,SelectStmtTest,ViewPlanTest,WindowTest` 加 N24 类列表。红的贴完整输出。
  3. `cycle.sh checkstyle`。
  4. 撤改,逐项 off → 红 → on:`P31-98`(`OrderByRenamedColumnTest` 除 `otherOutputsAreUnchanged` 外须红);`P31-95`(`duplicateOutputNamesAreSorted` 须红)。
  5. build b31n78 → deploy → 核对 FE 启动时间晚于制品。
  6. 手工跑新 T `test_spark_b31_native_order_by_renamed_column`,逐条对照注释里的行,重点 A.1、A.2、`orc_v1`=1、`orc_v2`=3;两条 A.4/B.4 聚合语句应报错,贴原文。
  7. `cycle.sh sql-record sql/test_spark_b31_native_order_by_renamed_column`;`git rm` `test_spark_b31_native_order_by_fallback_spark` 的旧 R 后 `cycle.sh sql-record sql/test_spark_b31_native_order_by_fallback_spark`,只接受原来两条 "still ambiguous" 变为出行,其它差异 STOP。
  8. 重跑 `order_by_duplicate_output`、`order_by_duplicate_output_spark`、`using_qualifier` 三个目录,预期不变。
  9. harness 四组、`cycle.sh replay-check-all`,预期无变化。
  10. 提交拆三份(不 push):原生(三个源码文件 + `OrderByRenamedColumnTest`、`OrderByTest`、`OrderByDuplicateOutputNamesTest`);方言(`SparkB31OrderByFallbackTest` 与两个 T/R 目录);记录(toggle、`b31/open-native.md`、`b31/upstream-candidates.md`、audit、progress)。
- 提交后把原生提交号填进 `b31/upstream-candidates.md` 的 P31-98 行和 `open-native.md` 的 Q-I(状态改"已修")。
- STOP 条件:任何红(撤改项的预期红除外)、手工结果与注释不符、回放有变化(逐条单列)。

## N79 需求负责人:回复 N78 step2 STOP(2026-12-22)
- 原因:`OrderByRenamedColumnTest` 的两个辅助方法写成 `static`,而 `getFragmentPlan` 是实例方法。我已去掉这两处 `static`(只改测试,工作树未提交,仍归原生那一份提交)。
- 请从 N78 第 1 步重新做:`cycle.sh sync` → `fe-ut`(tag b31n78 若被拒则用 b31n79)→ 之后步骤与 STOP 条件不变;构建名仍用 b31n78。

## N80 需求负责人:回复 N78 step2 STOP(hpdev 有别的进程)(2026-12-22)
- 挡住的是另一个项目的 `sparkport-bench` 性能测试,不是本项目的进程。人已批准(2026-12-22)**并行跑**。
- 请用脚本现成的开关继续:本批 N78 剩余步骤里,凡被 busy_check 拦下的 `cycle.sh` 子命令(fe-ut、revert、build、deploy、sql-record 等)前加 `ALLOW_BUSY=1`。该开关只放行别的项目,本项目自己的构建/单测/TPC-DS 仍会拦。
- 不要停、不要动对方的任何进程。机器较忙时单测可能变慢或超时类偶发红:红的先单独重跑一次再报。
- 从 N78 第 2 步的完整类列表接着做,tag 仍为 b31n78;之后步骤与 STOP 条件不变。

## N81 需求负责人:回复 N78 step2 STOP(SparkB31OrderByFallbackTest 一红)(2026-12-22)
- 是测试期望写错:Spark 方言把 `v2 + 1` 改写为 `spark_add`,计划里是 `4: spark_add`;排序键 `1: v1` 正确,与 P31-98 设计一致。我已改该断言(只改测试,未提交,仍归方言那一份提交)。
- 请:`cycle.sh sync` → `ALLOW_BUSY=1 cycle.sh fe-ut "SparkB31OrderByFallbackTest" b31n81`;绿后直接接 N78 第 3 步(checkstyle)往下,不必重跑整个类列表(其余 959 条已绿,且本次只改了这一个测试类)。之后步骤与 STOP 条件不变,构建名仍用 b31n78。

## N82 需求负责人:回复 N78 step7 STOP(新 R 含随机库名)(2026-12-22)
- 框架对 `E: (code, '...')` 做子串匹配(`sr_sql_lib.py` 的 `check`)。我已把新 R 里两条 `E:` 行改成稳定子串 `'must be an aggregate expression or appear in GROUP BY clause'`,只改 R 这两行,不必重录。
- 请:`cycle.sh sync` → `ALLOW_BUSY=1 cycle.sh sql sql/test_spark_b31_native_order_by_renamed_column` 连跑两次均 OK;`sql/test_spark_b31_native_order_by_fallback_spark` 也重跑一次(确认新 R 可重跑)。然后接 N78 第 9 步(harness、replay)和第 10 步(三份提交)。STOP 条件不变。

## N83 需求负责人:第 32 批——合并上游 branch-4.1 后编译验证(2026-12-22)
- 合并提交 `8145d1008fa`(上游 `7ed986b9703`,251 个提交)。解法与语义风险见 `drafts-p2/audit-b32-merge.md`;**全部未编译**。
- `cycle.sh` 两处改动:`SYNC_BASE` 挪到 `e08e5ea446d`;本机删掉且 hpdev 上也不在的文件从清单去掉。
- 前提:人已删掉 hpdev 上的 `ShortCircuitPlannerHybrid.java`。没删时 `sync` 会 STOP,照常记录等待,不要自己删。
- 步骤(与其它项目并行继续用 `ALLOW_BUSY=1`;progress 仍写 progress-b31.md):
  1. `cycle.sh sync`,再 `cycle.sh checkstyle`。
  2. `cycle.sh fe-ut "$(cat <drafts-p2>/b32/fe-ut-classes.txt)" b32fe`(299 类)。上游升了 staros 4.1.8、jackson 等依赖,下载依赖失败就 STOP,贴原文。
  3. `cycle.sh be-ut "$(cat <drafts-p2>/b32/be-ut-filter.txt)" b32be`。
  4. `cycle.sh build b32`;**同意部署 b32**,`cycle.sh deploy b32`,核对 FE/BE 进程启动时间晚于制品。
  5. `git rm` `test_spark_b31_native_exists_union` 的 R 后 `sql-record` 重录(R 是手写的);预期只有两条报错文字为 `Correlated subquery with UNION, INTERSECT or EXCEPT is not supported ...`。含临时库名的按 N82 改成子串。
  6. `cycle.sh sql`:`test/sql/test_spark*` 全部,再跑审计第 5 节列的原生目录。
  7. `harness` 四组、`replay-check-all`(不带 --update-expected)。预期有差异(审计第 4 节):把差异原文和条数写进 progress,**不要更新 expected**,等我判定。
- STOP:编译错误、任何单测或 SQL 红、build.sh 失败。编译错误和红的单测/SQL 一批收齐再停(能跑完的步骤跑完),不要改产品代码。
- 不提交产品代码、不 push。重录的 R 与 progress 可提交。全量回归和 TPC-DS 等下一条 N。

## N84 需求负责人:N83 的删除已完成,sync 已由我跑过(2026-12-22 14:37)
- 人已删除 hpdev 上的 `ShortCircuitPlannerHybrid.java`;我跑过 `cycle.sh sync`:`SYNC OK: 587 个文件两边 sha256 一致`。
- 请从 N83 第 1 步的 `checkstyle` 接着做,其余步骤与 STOP 条件不变。

## N85 需求负责人:回复 N83 step4 STOP(build b32 失败)(2026-12-22)
- 原因:合并上游后 BE 几乎全量重编(895 个编译单元,上次 29 个),`cycle.sh build` 写死 `-j 96`;hpdev 无 swap,且有别项目遗留的 strace 占着约 163G(`/tmp` 内存盘),可用内存约 170G,内存耗尽。不是编译错误,不用整理日志。
- 我已把 `cycle.sh build` 改成 `-j 48`。人同意降到 48 重编(2026-12-22)。
- 请:`ALLOW_BUSY=1 cycle.sh build b32`(名字沿用,已编好的目标会增量复用);成功后接 N83 第 4 步的 `deploy b32` 及之后步骤,STOP 条件不变。
- 构建前先看一眼 `free -g`,available 低于 120G 就不要开,报给我。构建中若 load 异常升高(远超 128)或 ssh 连不上,记进 progress 并停下。
- 不要停别人的任何进程(含上面那个 strace)。

## N86 需求负责人:构建并行度改回 96(2026-12-22)
- 人定:构建保持 `-j 96`。占内存的 strace 已由人批准停掉,hpdev 可用内存恢复到约 333G。`cycle.sh build` 已改回 `-j 96`,从下一次构建起生效。
- 正在跑的 `build b32`(`-j 48`)不要中断,让它跑完;成功后照 N85 接 `deploy b32` 及之后步骤。构建结束后、下一步之前先 `cycle.sh sync` 一次(`cycle.sh` 与 notes 有改动)。
- 以后每次 `build` 前看 `free -g`:available 低于 300G 就不要开,报给我(取代 N85 的 120G)。

## N87 需求负责人:b32 两处差异的归因、两处原生修复与复测(2026-12-22)
- **归因(你报的 64 实为 58,逐目录相加)**:44 条是单 BE 建不了 3 副本;1 条 100-continue、1 条 iceberg 未配置;9 条是上游用例本身与 4.1 不符;`..._with_group_by_exprs` 是异步刷新后命中视图,实测结果正确。以上都不改产品代码。44 条由我用 `P/b32/rerun-rep1.sh` 临时单副本复跑(人已同意),**你不要改 `default_replication_num`,也不用重跑它们**。
- **真缺陷 2 条,都是上游 branch-4.1 缺 backport,人已同意修**,代码在工作树(未提交),我已审过 diff:
  - P31-99 `CastStructExpr` 丢常量包装(`test_json_cast_nested_const_row_count`)。
  - P31-100 `ReduceCastRule` 消掉会改值的中间 cast(`test_cast_float_to_int_bound_jit`),backport #78238。
- **回放 26 条**:13 条是上游换了报错文字、`replay.py` 误归 unsupported,已修;9 条 STALE 现在与 Spark 一致;4 条 in-null-semantics 是 `nullInEmptyListBehavior=true` 的旧语义,登记为 `known:null-in-empty-subquery`。
- **授权**:同意 `build b32b` 与 `deploy b32b`。hpdev 与别的进程并行时用 `ALLOW_BUSY=1`。不要 push。
- 按顺序做(固定脚本,贴输出):
  1. `cycle.sh sync`、`cycle.sh checkstyle`。
  2. `cycle.sh fe-ut`:`P/b32/fe-ut-classes.txt` 加 `P/audit-b32-merge.md` 6.5 节列出的 FE 类(去重),tag `b32bfe`。
  3. `cycle.sh be-ut "VectorizedCastExprTest.*:SubfieldExprTest.*" b32bbe`。
  4. 撤改须失败:P31-99(`VectorizedCastExprTest.const_struct_to_struct_keeps_row_count`)、P31-100 与 DT10(测试类见 6.5 节)。`REVERT OK` 后再 `sync --check`。脚本不认某个编号就 STOP,不要自己拼命令。
  5. `free -g` available 不低于 300G 时 `build b32b`。
  6. 部署前确认 `P/b32/rerun-rep1.sh` 没在跑(`pgrep -af rerun-rep1`),再 `deploy b32b`,核对制品与 FE/BE 启动时间。
  7. `cycle.sh sql` 跑 6.5 节列出的 test/sql 目录。必须由红变绿:上面两条;`test_cast_lossy_middle_cast` 的 R 是手写的,不符时贴原文,不要重录。预期仍失败的只有:replication 类、`test_invalid_json`、`test_named_argments`、`test_split_or`、`test_low_array_with_dict_predicate`、`..._with_group_by_exprs`、test_subquery 两条、minmax 三条、`test_field_null_first_argument`。
  8. harness 四组 `--tag b32b`;`replay-check-all` 先不更新 expected。差异**只允许**落在原来那 26 条里:13 条在 s35 为 `known:error-class`、在 s42a 为 `unsupported:docs-unsupported`;9 条 match;4 条 `known:null-in-empty-subquery`。符合就 `--update-expected` 再跑一次到四模式 PASS;有别的差异就 STOP 贴原文。
  9. 全绿后拆提交(不 push):P31-99 与 P31-100 各一份 `[BugFix]`(代码、单测、SQL 用例,新增未跟踪的 `test_cast_lossy_middle_cast` T/R 别漏);回放工具、expected、文档一份;记录一份。然后把提交号填进 `P/b31/upstream-candidates.md` 的"待填"。
- **失败的处理**:第 2、3、4、7、8 步遇到测试失败,把该步剩余部分与不依赖它的步骤跑完,收齐后一次 STOP;编译、部署失败或进程异常则立即 STOP。
- 之后的全量回归与 TPC-DS 等 N88。

## N88 需求负责人:`test_variant_cast` 归因,N87 继续(2026-12-22)
- **归因**:`test_variant_null_count_and_json` 失败不是本批改动引起。字段不存在时,4.1 的 `VariantPath::seek` 返回 variant null 而不是"未找到",`count` 多计 1;主干已区分两者(`be/src/column/variant_path_parser.cpp` 的 `variant path not found`),上游 2026-12-18 把用例带进 4.1(#87361),没带这个前置行为。只读查询已复现。Spark 方言的 `variant_get`/`try_variant_get` 报不支持,不受影响。
- 它计入"预期仍失败",**不阻塞 N87**。是否修由人定,你不要改。第 7 步其余失败(replication 类、`test_invalid_json`、`test_named_argments`)都是预期。
- 第 8 步差异仍按 N87 判断:只有原 26 条就更新 expected 并接第 9 步;有别的差异照旧 STOP。
- `cycle.sh` 新增 `sql-par`(按文件并行跑 test/sql,由需求负责人试用,你先不要用)。`deploy` 现在会在 `sql-par` 运行时 STOP,遇到就等它结束,不要绕过。
- 全量回归与 TPC-DS 改等 N89。

## N89 需求负责人:N87 第 8 步额外差异的定性,继续第 8、9 步(2026-12-23)
- a–d 都**不是结果回归**,放行:
  - a `column-resolution-sort` 4:合并上游前后都报错,只是换成更早的规划器报错(`Only support use correlated columns...`),命中 `classify.py` 原有规则,接受 `unsupported:docs-unsupported`。
  - b、c `Unknown error`:JVM 对高频异常省略文字。同一 FE 进程的 `fe.log` 里先有完整 NPE 文字,后面变成 `null`;`replay-baseline`、`b31fix7c`、`b31fix9-t1t9` 也出现过。保留旧行,不写进 expected。
  - d `in-limit`:N62 已记的 `LIMIT` 无排序抖动,保留旧行。
- **更新 expected 用新脚本,不要直接复制**(清单之外的差异它会拒绝写入):
  1. `python3 P/b32/merge-expected.py <你的 expected-n87 目录>` 先看,应为:s35 = 1 条 planner、9 条 match、4 条 null-in-empty;s42a 再加 13 条 set-op;s35a、s42 无变化。
  2. 数目一致就加 `--write` 再跑一次。不一致或打印 `NOT ALLOWED` 则 STOP 贴原文。
  3. `cycle.sh sync`,再 `cycle.sh replay-check-all` 到四模式 PASS。我已用你的 jsonl 离线核对过,合并后四模式都是 PASS。
- 之后接 N87 第 9 步拆提交(不 push);`merge-expected.py` 已由我提交。
- 全量回归与 TPC-DS 改等 N90。

## N90 需求负责人:人定由需求负责人接管实施(2026-12-23)
- N87–N89 已验收:四模式 PASS,四份提交(`0674f7aed07`、`e3077917b81`、`7fef52b9310`、`87b8b1b1ce0`)无误。
- 人 2026-12-23 要求:不再转交实施会话,第 32 批剩余工作(并行 test/sql、全量回归、TPC-DS)由需求负责人自己执行。
- 实施会话读到这里就结束,**不要再对 hpdev 或工作树做任何操作**,直到有新条目明确恢复分工。
