# 第 5b 批 R6 审计交付:可能报错的公共子表达式按表达式判定(审计代理,2026-11-17)

起点 HEAD `86116f0b415`(分支 `feature/spark-sql-dialect-4.1`,工作树 port41)。任务:`batch5b-T5.md` §1、§6 第 1、2 行;复现 `review-b5a-r2.md` 遗留 1;来源 `review-b3-r1-independent.md` R6。
审计代理只改工作树,不编译工程、不跑测试、不提交。自检只做了一项:用 `javac -proc:none` 把改过的 2 个 main 文件和新测试类编译到 scratch 目录,classpath 用现有的 `fe-core/target/classes`、`target/test-classes`、`output/fe/lib/*`。0 错误,构建目录未写入。

## 1 根因

- `ScalarOperatorsReuse.collectCommonSubScalarOperators` 的过滤(改前第 165–166 行)只在 `unconditionalOnly` 为真时,才对"所有出现都在条件分支里"的候选不复用:
  `!unconditionalOnly || unconditionalOperators.contains(id) || hasNonDeterministicFunc(id.key())`
- `unconditionalOnly` 来自 `allowThrowException(SessionVariable)`(第 118–128 行),只看会话:原生 `MODE_ALLOW_THROW_EXCEPTION`,或者 `SparkRaisingFunctions.skipConditionalReuse`(Spark 方言 + 会话 ANSI)。
- 报错与否由节点上固化的 `eval_mode` 决定。ANSI 会话建的视图,其定义文本里是 `spark_int_divide(CAST(10 AS BIGINT), v2, 1)`。在 LEGACY 会话或 StarRocks 方言下展开这个视图时,`unconditionalOnly=false`。于是 c1、c2 两个 CASE 分支里相同的 `spark_add(spark_int_divide(10,a,1),1,..)` 被提到 ProjectNode 的 common map。BE 对每一行先求 common map,在 a=0 的行上报 `DIVIDE_BY_ZERO`。
- BE 侧的惰性求值(`may_raise_error`,`spark_dialect_hooks.h`)本来就按表达式判定;只要表达式留在分支里,结果就正确。所以只需要在 FE 修。

## 2 按会话门控点清单(HEAD 行号,改后行号在括号里)

| # | 位置 | 判定依据 | 结论 |
|---|---|---|---|
| 1 | `sql/optimizer/rule/tree/exprreuse/ScalarOperatorsReuse.java:117–127` `allowThrowException(SessionVariable)`(改后 118–128) | 会话:原生 MODE_ALLOW_THROW_EXCEPTION 或 `skipConditionalReuse` | 保留不动。缺口在它的唯一用途,即第 3 行的过滤;改为在过滤处另加按表达式判定 |
| 2 | `connector/parser/spark/SparkRaisingFunctions.java:146` `skipConditionalReuse` | 会话(spark + `SparkSemantics.of(sv).ansi()`) | 只被 #1 调用;保留,只改注释 |
| 3 | `ScalarOperatorsReuse.java:165–166` 过滤(改后 169–171) | 由 #1 门控 | **R6 缺陷点,已修** |
| 4 | `ScalarOperatorsReuseRule.java:138` `unconditionalOnly(context)` | #1 | 结果传给 `rewriteProject`(101)、`rewritePredicate`(132,Filter/Join 谓词的公共表达式)、`rewriteLambdaFunction`(147,lambda 体)。三者都经过 #3,一并修好 |
| 5 | `PushDownNonGroupedAggregateBelowUnion.java:103` | #1 | 结果传给第 394 行 `rewriteProjectionOrLambdaExpr`,经过 #3,一并修好 |
| 6 | `ScalarOperatorsReuse.rewriteOperators`(75,固定传 false) | 无会话 | 经过 #3,同样受保护 |
| 7 | `sql/optimizer/rewrite/ScalarOperatorFunctions.java:536`(`str_to_date`)、`:568`(`str2date`) | 会话的原生 MODE_ALLOW_THROW_EXCEPTION | 与 Spark 无关:只决定 FE 常量折叠失败时报 USER_ERROR 还是抛原异常。不是 Spark ANSI 保护,不改 |
| 8 | `PlanFragmentBuilder.java:292` → `SparkDialectHooks.groupRaisingConjuncts` → `plan/SparkConjunctGrouping.java:148` | 表达式(`containsRaisingFunction(Expr)`) | 5a 已改为按表达式判定,无会话门控(见 §4)。R6 原文说的 `extractConjunctsForOlapScan` 门控,在 5a `8b5669f230f` 已经删除 |
| 9 | `SparkConstantFolding`、`SparkConstantFunctions`(FE 常量折叠) | 表达式(调用名、`eval_mode` 常量) | 没有会话判断 |
| 10 | 分析期的 `SparkSemantics.of(node).ansi()`(`SparkExpressionAnalysis`、`SparkTypeCoercion`、`SparkExprBuilder:763/889` 等) | 节点快照(视图固化正是靠它),不是会话 | 正确,不改 |
| 11 | `SparkCaseInsensitiveNames.java:98/118` `SparkSemantics.of(sessionVariable)` | 会话 | 只管名字大小写,与报错保护无关 |
| 12 | BE `spark_dialect_hooks.h`(`may_raise_error`、`children_may_raise`、scan 侧 `root.may_raise_error()`) | 表达式 | 没有会话判断 |

`rg` 复核:在 `sql/optimizer`、`sql/plan`、`planner` 下,`skipConditionalReuse`、`getSqlDialect`、`SparkSemantics.of(` 和 Spark 相关的会话读取,只有 #1 一处(`StmtExecutor:458` 是写 profile)。#1 之外没有别的"按会话、实际应按表达式"的门控点。

## 3 改动

| 文件 | 行(改后) | 内容 |
|---|---|---|
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/tree/exprreuse/ScalarOperatorsReuse.java`(原生文件) | 25 | `import ...SparkDialectHooks;` |
| 同上 | 132–136 | `@param unconditionalOnly` 注释补一句 |
| 同上 | 169–171 | 过滤改为 `unconditionalOperators.contains(id) \|\| (!unconditionalOnly && !SparkDialectHooks.keepInConditionalBranch(id.key())) \|\| Utils.hasNonDeterministicFunc(id.key())` |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDialectHooks.java` | 41 | import `ScalarOperator` |
| 同上 | 63–65 | 类注释"规则"一条:新钩子和 `groupRaisingConjuncts` 一样,是无会话门控的例外 |
| 同上 | 497–515 | 新钩子 `keepInConditionalBranch(ScalarOperator)`,委托 `SparkRaisingFunctions.containsRaisingFunction(ScalarOperator)` |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkRaisingFunctions.java` | 143–146 | 只改 `skipConditionalReuse` 的注释 |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiReuseAcrossSessionsTest.java` | 新文件 | 见 §5 |

语义:
- `unconditionalOnly=true`(Spark ANSI 会话、MODE_ALLOW_THROW_EXCEPTION)时,新表达式等价于 `A || B`,和原来一样。
- `unconditionalOnly=false` 时,只有"全部出现都在条件分支里、确定性、且子树含报错函数"的候选不复用,其余照旧。

**粒度**:按候选子表达式判定,不对整个投影一刀切。
- `containsRaisingFunction` 遍历子树,含报错调用的候选的所有祖先也都含它,所以祖先同样不会被外提,不会出现"外层被外提、内层留在分支"的不一致。
- 不含报错函数的候选,比如同一分支里的 `abs(a+b)`、守卫 `v2 <> 0`,照常复用(有用例锁住)。代价可以接受,所以没有退回到整投影的方案。

**原生方言计划不变**:
- `containsRaisingFunction(ScalarOperator)` 只对三类节点为真:`EVAL_MODE_FUNCTIONS` 带 tinyint 常量 1、`ALWAYS_RAISING_FUNCTIONS`(都是 `spark_*` 名字)、`sparkArrayAccess` 为报错种类的 `CollectionElementOperator`(原生恒为 0)。
- 原生 SQL 不会产生这三类节点,除非用户直接写 `spark_*(..., 1)`;这时留在分支里正是对的。
- 因此对原生语句,新增的项恒为真,结果等于改前的 `!unconditionalOnly`。

**判断入口**:原生文件只增加了一个 import 和过滤里的一次钩子调用;判断本身在 `SparkDialectHooks`/`SparkRaisingFunctions`(5a 隔离规则)。`allowThrowException` 里原有的 `SparkRaisingFunctions.skipConditionalReuse` 调用,是 5a 明确保留的既有扩展点(`SparkDialectHooks` 类注释),没有动。

## 4 5a 解法 A 与扫描分组的核对(只读)

- `PlanFragmentBuilder.createPhysicalPlan`(第 292 行)对每个计划无条件调用 `SparkDialectHooks.groupRaisingConjuncts`。`SparkConjunctGrouping.regroup`(第 148 行)用 `containsRaisingFunction(Expr)` 判定,读的是节点上的 `eval_mode` 字面量,不读会话。所以默认方言会话和 LEGACY 会话对固化的 ANSI 视图同样生效。
- BE 扫描侧(R1-1 `olap_scan_prepare.cpp` 的钩子)用 `may_raise_error()`,也与会话无关。
- 结论:**没有会话缺口**。补了用例 `testAnsiViewConjunctsStayGroupedInLegacyAndStarRocksSessions`:ANSI 建 `where v2 <> 0 and 10 div v2 > 1` 视图,在 ANSI、LEGACY、StarRocks 三种会话下断言计划里有"守卫 AND 除法"的合并合取项。它是覆盖用例,改前改后都应是绿。
- 已知的非会话类缺口不在本次范围,早已登记:
  - 带运行时过滤器的 NestLoopJoin 不重组(`hasRuntimeFilterOnConjuncts`,audit-b5a-conjuncts §5);
  - `createPhysicalPlanForMV`(第 305 行,IVM 维护计划)不经过 `createPhysicalPlan`,所以没有分组,属 phase2-later 的"MV 维护计划"。
  - 普通物化视图刷新走 INSERT 计划,有分组;r2 实测刷新结果正确。

## 5 测试(`SparkAnsiReuseAcrossSessionsTest`,继承 `SparkTestBase`)

| 用例 | 内容 | 改前 | 改后 |
|---|---|---|---|
| `testAnsiIntDivideStaysInBranchWhateverTheSession` | 算子级:`case when b<>0 then spark_int_divide(a,b,1) [else 0] end` ×2,分别在 StarRocks 方言 `SessionVariable` 和 Spark LEGACY `SessionVariable` 下取 `allowThrowException`(断言为 false),跑 `rewriteProjectionOrLambdaExpr`;断言 common map 不含 `spark_int_divide`,输出仍含 | 红 | 绿 |
| `testAnsiIntDivideNestedInAnAdditionStaysInBranchWhateverTheSession` | 同上,`spark_add(spark_int_divide(a,b,1),1,0)`(即 `10 div a + 1`) | 红 | 绿 |
| `testOnlyTheRaisingSubexpressionStaysInBranch` | 粒度:同一投影里条件出现的 `abs(add(a,b))` 仍被复用,报错的不复用 | 红 | 绿 |
| `testAnsiIntDivideWithAnUnconditionalOccurrenceIsStillHoisted` | 有一次无条件出现时仍复用 | 绿 | 绿 |
| `testLegacyEvalModeIsStillHoisted` | 对照:`eval_mode=0` 仍外提 | 绿 | 绿 |
| `testAnsiViewDivisionStaysInBranchInLegacyAndStarRocksSessions` | 视图:ANSI 建 `v1 as id, case when v2<>0 then 10 div v2 + 1 end c1, ... else 0 end c2 from t0`;在 ANSI、LEGACY、StarRocks 会话下规划 `select id,c1,c2 from v`;遍历全部 fragment 的 ProjectNode,断言 common map 的 SQL 不含 `spark_int_divide`,输出含 | 红(LEGACY 那一步) | 绿 |
| `testLegacyViewDivisionIsStillHoisted` | 对照:LEGACY 建的视图在 spark、StarRocks 会话下仍外提 | 绿 | 绿 |
| `testNativeDialectDivisionIsStillHoisted` | 对照:原生方言同形 SQL 仍有 `common expressions`,且计划里没有 `spark_` | 绿 | 绿 |
| `testAnsiViewConjunctsStayGroupedInLegacyAndStarRocksSessions` | §4 的覆盖用例 | 绿 | 绿 |

**撤改即失败**(实施者执行一次并贴输出,之后恢复):
- 把 `ScalarOperatorsReuse.java` 第 169–171 行恢复为 `!unconditionalOnly || operatorCollector.unconditionalOperators.contains(id) || Utils.hasNonDeterministicFunc(id.key())`;或者让 `SparkDialectHooks.keepInConditionalBranch` 恒 `return false;`。
- 预期上表"改前=红"的 4 个用例失败(断言信息里打出 common map 或 EXPLAIN),其余 5 个仍绿。
- 先红证据也是同一组:在改动前的 HEAD 上跑(或先 stash 这 3 个 main 文件)。

**实施者核对点**:
- 视图用例依赖"StarRocks 会话可以解析视图里的 `spark_int_divide(..., 1)`",和 `SparkVersionAlignmentTest.assertViewKeepsTheVersion` 走的是同一条路径。
- 如果 StarRocks 会话下 `eval_mode` 字面量的类型不是 TINYINT(`isAnsiEvalMode(CallOperator)` 要求 tinyint),那一步会红。这时要回报审计代理,不能放宽断言。
- r2 的实机复现(原生方言报 DIVIDE_BY_ZERO)说明 `eval_mode` 确实固化了;5a 的 `testRaisingCheckReadsTheExecutionEvalMode` 也确认执行计划里是 tinyint `IntLiteral`。

## 6 实施者要跑的命令

```bash
cd fe
# 先红(改动前 HEAD,或 git stash 三个 main 文件)与后绿,同一命令
mvn -o -pl fe-core test -Dcheckstyle.skip \
  -Dtest='SparkAnsiReuseAcrossSessionsTest' 2>&1 | tee /tmp/r6-b5b.log
# 回归:T4/5a 的 Spark 保护与原生公共子表达式复用
mvn -o -pl fe-core test -Dcheckstyle.skip \
  -Dtest='SparkAnsiReuseAcrossSessionsTest,SparkAnsiLazyEvaluationTest,SparkAnsiConjunctGroupingTest,SparkDialectHooksGateTest,SparkVersionAlignmentTest,ScalarOperatorsReuseTest,ScalarOperatorsReuseRuleTest,ExprReuseThrowModeTest,PushDownNonGroupedAggregateBelowUnionTest,SelectStmtWithCaseWhenTest,ScanPredicateExprReuseTest,ExpressionTest,LowCardinalityTest,LowCardinalityTest2,LowCardinalityArrayTest,ArrayTypeTest,AggregateTest,JoinTest,ScanTest,GroupingSetTest,TrinoQueryTest' \
  -Dsurefire.failIfNoSpecifiedTests=false 2>&1 | tee /tmp/r6-b5b-reg.log
# checkstyle(不带 -Dcheckstyle.skip 的一次编译或 checkstyle:check)
mvn -o -pl fe-core checkstyle:check
```

上面列的原生类,是全部在断言里检查 `common expressions` 的计划测试(`rg -l "common expressions" fe/fe-core/src/test/java`)。最终门禁仍是 5b WP7 的 fe-core 全量对比基线。

部署后实机复测 §6 第 1、2 行:`zz_tmp.v5b2` 在 LEGACY 会话和 `sql_dialect=StarRocks` 下应得 (1,NULL,0)(2,3,3)(3,6,6)(4,NULL,0)。再用 EXPLAIN 确认 `common expressions` 里没有 `spark_int_divide`。

## 7 风险

- **性能(仅规划期,不在执行期)**:
  - 原生会话(`unconditionalOnly=false`)下,每个"只在条件分支里重复出现"的公共候选多一次子树遍历(按名字查 Set),无条件出现的候选先命中 `unconditionalOperators`,不走遍历。
  - 候选数受 `max_scalar_operator_optimize_depth` 限制;嵌套候选各自遍历,最坏 O(候选数 × 子树大小)。和改前已有的 `hasNonDeterministicFunc` 同一量级。
  - BE 执行代价不变,原生计划也不变。
- **原生计划不变的取证**:
  - (1) §6 回归命令里的原生计划类,其 `common expressions` 断言全部通过;
  - (2) WP7 fe-core 全量分支对比基线,分支独有失败为 0;
  - (3) 用例 `testNativeDialectDivisionIsStillHoisted` 与 `testOtherDialectStillReusesEvenWithSparkAnsiEnabled`(已有);
  - (4) 代码论证见 §3:原生不产生报错节点,新增项恒真。
  - 如需更强的证据,可以在 WP7 前后各对 `sql/tpchcost`、`sql/tpcds` 的计划回放测试(`TPCHPlanTest`、`TPCDSPlanTest` 等)跑一次,对比计划文本。
- **行为变化的正确方向**:LEGACY 或原生会话下查 ANSI 视图时,报错的公共子表达式不再共享,可能各分支各算一次(多算一点)。这是 Spark 语义要求的代价,和 ANSI 会话里的现状相同。
- **非确定性函数**:含 `rand()` 的报错候选仍然复用,和 ANSI 会话的既有规则一致(注释第 166–168 行写明了理由)。

## 8 建议提交说明

```
[BugFix] Keep the raising Spark subexpressions in their branches whatever the session

ScalarOperatorsReuse only kept a conditionally referenced common subexpression in its
branch when the session allowed a function to raise (MODE_ALLOW_THROW_EXCEPTION, or the
Spark dialect with ANSI on). Whether a Spark function raises is fixed on the node by its
eval_mode constant, so a view created under Spark ANSI and queried from a Spark LEGACY or
StarRocks session hoisted spark_int_divide(..., 1) out of `case when a <> 0 then ...` and
raised DIVIDE_BY_ZERO on the rows the CASE does not select.

The session rule is unchanged. In addition, a candidate that contains a raising Spark call
(SparkRaisingFunctions.containsRaisingFunction, reached through the new
SparkDialectHooks.keepInConditionalBranch) is only reused when one of its occurrences is
evaluated unconditionally, per subexpression, whatever the session. The StarRocks dialect
never builds such a call, so its plans are unchanged.
```
