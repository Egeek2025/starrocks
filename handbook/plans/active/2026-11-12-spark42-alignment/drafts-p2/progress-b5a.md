# 第 5a 批进度(实施者写)

## 20:16 起 N4:BusinessUdfAliasTest 定性(5a 之前既有问题)
- 已读 notes-b5a 到:N4。
- 现象:主树 FE 受影响子集里 `BusinessUdfAliasTest` 3 条失败:
  - `testSparkPlainToCharIsRejected`(期望 SemanticException,未抛);
  - `testAliasesAreDialectIndependent`(`nvl(1,2)` 方言间类型 tinyint(4) vs int(11));
  - `testSparkPlainToDateKeepsTheSparkPattern`(期望 Spark cast,实际 FunctionCallExpr{DATE})。
- **对照树**:`git worktree add /tmp/b5a-head spark-p2-b34-done` → 解析到 `cfdbe59aff5`(5a 之前最后一个提交);把 `fe`/`gensrc`/`java-extensions`/`build-support`(不含 target,101MB)复制到容器 `/tmp/b5ahead`,单跑 `-Dtest=BusinessUdfAliasTest -DforkCount=1`:**`Tests run: 12, Failures: 3`**,失败用例与主树完全相同(日志 `/tmp/b5a-head-alias.log`)。
- 判定(按 N4):**5a 之前就有的问题,不是本批回归**,单独登记;主树子集跑完后会再单跑一次确认(预期同样 3 条),并核对其余子集结果。
- 对照树使用完毕,待主树子集结束后 `git worktree remove /tmp/b5a-head` 与删除容器 `/tmp/b5ahead`。

## 21:45 FE 子集完成;发现并修复 1 个 5a 回归(parseInternal 空 dialect NPE)
- 已读 notes-b5a 到:N4。
- FE 受影响子集(561 类):`Tests run: 8486, Failures: 4, Errors: 1, Skipped: 28`,失败类 3 个:
  1. `BusinessUdfAliasTest` 3 条 —— 对照树(`/tmp/b5a-head` = `cfdbe59aff5`,单跑 `forkCount=1`)同样 `12/3` 失败,**5a 之前既有**;
  2. `DictionaryCacheSinkTest` 1 条 —— 已知 DNS 环境问题;
  3. `IcebergScanNodeTest.executeShouldRunNormallyWhenPreparedStateAndTasksExist` NPE —— 对照树单跑 37/37 通过,主树单跑仍 NPE ⇒ **5a 回归**。
- **根因**:该测试用 `Mockito.mock(SessionVariable.class)`,`getSqlDialect()` 返回 **null**;S5/F1 新增的 `SqlParser.parseInternal` 直接 `sessionVariable.getSqlDialect().equalsIgnoreCase(...)` → NPE。5a 之前此处走 `parseOneWithStarRocksDialect`,不读 dialect。
- **修复**:`SqlParser.parseInternal` 增加空值防护:`sessionVariable != null && SparkDialect.NAME.equalsIgnoreCase(sessionVariable.getSqlDialect())`(常量在前,null dialect 返回 false,回落 `parse`)。
- 正在重编 FE 并重跑 `IcebergScanNodeTest`、`BusinessUdfAliasTest`、`SqlParserInternalTest` 定向确认;若冰山用例转绿,则子集只剩 2 个已登记的非 5a 失败。

## 21:58 **待审查 WP1**(搬家完成,统一编译与测试通过;发现并修复 1 个回归)
- 已读 notes-b5a 到:N4。未提交、未部署。
- **执行方式**:第一波 5 个 general-purpose 子代理因环境默认模型 404 全部未启动;改用继承会话模型的 fork 子代理:S1/S3 并发完成,S2/S4/S5 因 TPM 429 后按 S5→S2→S4 单路补跑完成。全部只改清单内文件、未编译。
- **编译**:
  - FE:`mvn -o -pl fe-core -am test-compile` **BUILD SUCCESS**(4615 主源码 + 2072 测试类,0 错误,15:58);
  - BE:`run-be-ut.sh -j16`(Release UT)构建成功,`SparkAnsi*` 等扩充过滤器 **451/451 通过,0 失败**(397+54)。
- **FE 定向测试**(S4/S5 清单):`SqlParserInternalTest`、`SparkStatementDialectGuardTest`、`DistinctAggGuardTest`、`SparkPercentileApproxAlignmentTest`、`SparkFunctionAlignmentTest`、`TrinoDialectDowngradeTest`、`HiveViewTest`、`TrinoTemporalClauseBaselineTest`、`SparkTemporalClauseTest`、`TrinoTimeTravelTest`:**100/100 通过**。
- **FE 受影响子集**(同一 561 类清单):`Tests run: 8486, Failures: 4, Errors: 1, Skipped: 28`。失败定性:
  1. `BusinessUdfAliasTest` 3 条 —— **5a 之前既有**:对照树 `/tmp/b5a-head`(`spark-p2-b34-done`=`cfdbe59aff5`,5a 前)单跑 `forkCount=1` 同为 `12/3` 失败;主树单跑同样失败,失败用例完全一致;
  2. `DictionaryCacheSinkTest` 1 条 —— 已知 DNS 环境(`no-such-host.invalid` 被本机解析);
  3. `IcebergScanNodeTest.executeShouldRunNormallyWhenPreparedStateAndTasksExist` NPE —— **本批回归,已修**:测试用 Mockito mock 的 `SessionVariable`,`getSqlDialect()` 为 null,F1 新增的 `SqlParser.parseInternal` 直接解引用;改为 `sessionVariable != null && SparkDialect.NAME.equalsIgnoreCase(...)` 后,带 reactor 复跑 `IcebergScanNodeTest` **37/37 通过**,`SqlParserInternalTest` 5/5、`BusinessUdfAliasTest` 仍为上述 3 条既有失败(54 tests / 3 failures)。
- **现有测试未改**:`git status` 中 `be/test`、`fe/fe-core/src/test` 的既存测试文件 **0 修改**;仅新增 `SqlParserInternalTest`、`TrinoTemporalClauseBaselineTest`(均为清单要求的守卫/基线测试)。
- **`git diff --stat`(相对 cfdbe59aff5,含 4 个新 BE/FE 文件与 2 个新测试)**:76 files changed, **+4225 / −2438**。
- **zebra 统计**(`-M --color-moved=zebra --color-moved-ws=allow-indentation-change`):移动色 **+2197 / −2194**;未着色 **+1989 / −301**。未着色来源与原因:
  - 新文件 license 头、类骨架、`#pragma once`/include 块、命名空间(如 `spark_native_math_functions.cpp`、`SparkExpressionAnalysis.java`、`SparkDialectHooks` 相关新类);
  - 各流水线简单钩子的调用行与 import(如 F1 的 24 处 `parseInternal` 调用、F13d 8 处 `SparkExpressionAnalysis.analyzeX`、F15d/F19b/F20 调用行);
  - 结构性删除:被删段落的 `private:`/`public:`/空行、`{` 行、改名前调用行(S1 报告 +163/−29;S2 math 组 +104/−1、string 组 +103/−3;S3 +140/−55;S4/S5 新类与调用行占其余)。
- **待审查/需确认**:
  1. README 第 36 行要求 F31 扫描守卫测试在 5a 补,但 `move-5a-S5.md` §1041 明确"测试一条不改、只在新类 javadoc 注明,是否补断言由人定";S5 按后者执行,守卫断言留 5b;
  2. S5 的 F1 在清单表格之外补了 `SimpleExecutor.java:101/226` 两处 `parseInternal`(清单要求"无残留"),请审查确认;
  3. `clang-format` 在本机与容器都不可用,新文件与改动行按 ≤120/≤130 人工核对;
  4. `IcebergScanNodeTest` 的修复是对 S5/F1 新增方法的空值防护(1 行),请纳入审查。
- 对照树已清理:`git worktree remove /tmp/b5a-head`,容器 `/tmp/b5ahead` 已删除。

## 22:35 N6 整改完成,提交 1 已建;N5 二分继续
- 已读 notes-b5a 到:N6。
- **整改 1**:
  - `SimpleExecutor.java` 101/226 两处恢复基线 `SqlParser.parseOneWithStarRocksDialect(...)`;仅 251 行(基线 `parse`)保留 `parseInternal`;
  - `ConnectorView.java` 把 S5 新增的 `parseDefinition` 辅助方法内联,只剩 `parse→parseInternal` 一行;
  - `HiveView.java` 整文件恢复到与基线 `19dcb0cfb24` **逐字相同**(`git diff` 为空):删除配合辅助方法的 override,`rollback()` 恢复 `setSqlDialect("starrocks"); parse(...)`。
  - 机械核对(20 个文件/23 处调用点):每处 `-` 行均为基线 `SqlParser.parse(...)`、`+` 行均为 `parseInternal(...)`,无其他差异。表(文件:处数):AlterJobMgr 1、MVRestoreUpdater 1、ConnectorView 1、DictionaryMgr 1、IcebergRewriteDataJob 2、TableQueryPlanAction 1、DeleteMgr 1、ConnectContext 1、SimpleExecutor 1、StmtExecutor 1、MVRefreshProcessor 1、MVRefreshSchemaChecker 1、MaterializedViewAnalyzer 1、IvmRefreshDefinition 2、CreateRoutineLoadStmt 1、SqlWithIdUtils 1、MvUtils 2、SPMAutoCapturer 1、SPMPlanner 2 ⇒ **23 处全部 OK**。唯一非调用点差异是 `ConnectContext` 的 F9 大小写不敏感字段/方法(清单内改动)。
- **整改 2**:新增 `SparkConstantFunctionsGuardTest`,断言 `SparkConstantFunctions` 的 `@ConstantFunction` 方法里不含 `spark_double_to_string`/`spark_float_to_string`(写法与 `SparkFunctionAlignmentTest#testDoubleToStringIsNotFoldedInTheFrontend` 一致);现有测试未改。
- **验证**:FE 定向 11 类 **101/101 通过**(含新守卫类 1、`SqlParserInternalTest` 5、`HiveViewTest` 11、`SparkFunctionAlignmentTest` 34 等),BUILD SUCCESS。
- **提交 1**:`00e817f46f0 [Refactor] Move the Spark dialect code out of the native backend and frontend files`(74 文件,+4176/−2437;仅 `be/src/exprs`、`fe/fe-core/src/{main,test}/java`、`gensrc/script`,不含 docs/handbook/`BE/`、不含他人文件)。
- **N5 二分进展**(单跑 `BusinessUdfAliasTest`,`forkCount=1`):`6e1c4ca3815` PASS(12/0)→ `3e81995c7c7` FAIL(2)→ `216ff3f5205` FAIL(3)→ `17c4f17b0e3` FAIL(1F+1E)→ `645972f45b1` FAIL(1F+1E)→ `5ca7f793718` PASS(12/0)。当前区间:**`5ca7f793718` PASS … `645972f45b1` FAIL**,两点之间只剩 `072002f2ca9`、`54820ae5ebe`、`ef82fceb0e9` 三个提交,下一步测 `ef82fceb0e9`。

## 22:46 N5 二分结果:BusinessUdfAliasTest 首个失败提交 = `ef82fceb0e9`
- 已读 notes-b5a 到:N7。
- 方法:对照 worktree 逐提交 `BusinessUdfAliasTest` 单跑(`forkCount=1`,FE 完整构建);测试自 `6e1c4ca3815` 引入后文件未再修改。
- 结果链:`6e1c4ca3815` PASS → `5ca7f793718` PASS → `072002f2ca9` PASS → **`ef82fceb0e9` FAIL(1 failure + 1 error)** → `645972f45b1` FAIL → `17c4f17b0e3` FAIL → `3e81995c7c7` FAIL(2) → `216ff3f5205` FAIL(3)。中间 `54820ae5ebe` 是纯文档/工具提交(改 docs/tools/golden,无运行时代码),不单测。
- **首个失败提交**:`ef82fceb0e9 [Feature] Align Spark date, string and number format functions`(新增 `JavaDateTimePatternTranslator`、改 `SparkDateTimeFunctions`/`SparkStringFunctions` 等,1477+ 行)。
- **3 条失败原因(HEAD 上隔离运行)**:
  1. `testSparkPlainToCharIsRejected`:`select to_char('2017-08-11','YYYY-MM-DD')` 在 Spark 方言下不再抛 `SemanticException`(“not supported in the Spark dialect”),说明 Spark 方言之下的 `to_char` 拒绝逻辑没有生效;
  2. `testSparkPlainToDateKeepsTheSparkPattern`:`select to_date('2017-08-11','yyyy-MM-dd')` 顶层不再是 `CastExpr`,而是 `FunctionCallExpr{type=DATE}`(在 `ef82` 上是 `ClassCastException`,之后演变为该断言失败),说明 Java 模式翻译后的 cast 形状改变;
  3. `testAliasesAreDialectIndependent`:`select nvl(1,2)` 在 Spark 与默认方言下类型不同(期望 `ifnull|tinyint(4)|tinyint(4)`,实际 `ifnull|int(11)|int(11)`),该条在 `3e81995c7c7`(2 条失败)时尚未出现,到 `216ff3f5205`(3 条)才出现,即**第三个失败是更晚的提交引入**(介于 `3e81995c7c7` 与 `216ff3f5205` 之间,候选 `2f8ffb9e6b2`/`f51d5a1e88e`)。
- 按 N5:**只定位、不修**;修复另行安排。

## 22:50 N7 完成:F3 已恢复,提交 1 已 amend
- 已读 notes-b5a 到:N7。
- `HiveView.rollback()` 的 Trino 分支恢复为 HEAD(`cfdbe59aff5`)写法 `parseOneWithStarRocksDialect(inlineViewDef, sessionVariable)`,保留 D1/F3“rollback 不改写会话 sql_dialect”的修正;`parseDefinition` override 的删除保留。
- 视图测试:`CreateViewTest` 5、`HiveViewTest`(catalog)1、`IcebergViewTest` 4、`PaimonViewTest` 5、`HiveViewTest`(connector.hive)11 等合计 **30/30 通过**,BUILD SUCCESS。
- `git diff cfdbe59aff5 HEAD -- HiveView.java` 只剩删除 override 的 9 行,符合 N7。
- 提交 1 已 `git commit --amend`:**`2507953ccfb`**(内容同前 74 文件 + F3 恢复,`be/src/exprs`、`fe/fe-core/src/{main,test}/java`、`gensrc/script`;未含 docs/handbook/`BE/`)。

## 01:16 N8/N9/N10 已读;WP3 完成并提交;WP2 BE 编译中
- 已读 notes-b5a 到:N10。
- **WP3(FE 钩子)**:
  - 按 §3.4 新增 `SparkDialectHooksGateTest`(原生 + Trino 会话、10 条语句、递归遍历表达式断言门控全关);
  - 编译 + checkstyle **0 violations**;定向 20 类 **285/285 通过**;
  - 撤改验证:4 条钩子一次编译(非常量条件写法,避开 Java 不可达代码错误)`rewriteFunctionCall→false`、`beforeVisit→null`、`isSparkCollectionElement→false`、`resolvePinned→null`:135 tests / **60 failures + 11 errors**,变红类 `SparkAnsiArithmeticRewriteTest`、`SparkDateArithmeticTest`、`SparkCurrentLikeTest`、`SparkAnsiArrayIndexTest`、`SparkDecimalFunctionAlignmentTest`、`SparkTypeCoercion*`(4 个);`isSparkExpr→true` 时 `SparkDialectHooksGateTest` **1 failure**;全部恢复后 `cmp` 核对;
  - FE 受影响子集(§3.4 的广泛过滤器):**8493 tests / 4 failures + 28 skipped**,失败仅 `BusinessUdfAliasTest`(3,5a 前既有)与 `DictionaryCacheSinkTest`(DNS);
  - **提交 FE:`104656babc1 [Refactor] Route the remaining Spark analysis through SparkDialectHooks in the frontend`**(3 文件:+198/−233;只含 `ExpressionAnalyzer.java`、`SparkDialectHooks.java`、新 GateTest)。
- **WP2(BE 钩子)**:已按 §2.7 第 1 条新增 `be/test/exprs/spark_array_access_test.cpp`(kind 1–6 的越界/0 下标/负下标/空数组/NULL 行,错误类与结果断言;B3b 窗口 `spark_collect_set` 非空结果列用例),并在 `be/test/CMakeLists.txt` 注册;正在按 §2.5 编译 BE UT 并跑指定过滤器。
- **N10**:`BusinessUdfAliasTest` 按方案 A 改测试(不改代码),等 5a 五个提交全部完成后再做,单独提交 `[UT] Align the business UDF alias tests with the Spark dialect`,完成后主树单跑 12/12。

## 2026-11-16 07:31 进行中(新会话接手)
- 进度:5a 第 1/2/3 项中 WP2 收尾约 60%;当前步骤:N11 第 1 条(WP2 BE 钩子编译/测试/撤改验证/提交)
- 做了:按 `IMPLEMENT-PROMPT-b5a-handover.md` 接手,已读 handover、`notes-b5a.md`(N1–N11,执行顺序以 N11 为准)、`move-5a-README.md`、`audit-b5a-hooks.md` §2、`audit-b5a-conjuncts.md` §4/§6、`CHANNEL.md`。
  - `git log -3`:`104656babc1`(提交 3 FE 钩子)/`2507953ccfb`(提交 1 搬家)/`cfdbe59aff5`(5a 基点);
  - 未提交两组:`git status` 显示 WP2 的 8 个改动文件 + 3 个新 BE 源文件 + `be/test/exprs/spark_array_access_test.cpp`,WP4 的 `SparkDialectHooks.java`/`SparkRaisingFunctions.java`/`PlanFragmentBuilder.java` + 新类 `SparkConjunctGrouping.java` + 新测试 `SparkAnsiConjunctGroupingTest.java`;`be/src/exprs/spark_array_access.cpp`、`spark_dialect_hooks.cpp`、`spark_lazy_eval.cpp` 未跟踪;不改 `docs/zh`、`docs/ja`、`handbook/` 下他人改动与未跟踪 `BE/`;
  - BE UT 制品核对:`be/ut_build_Release/test/starrocks_test`(11-16 01:59)、`CMakeFiles/starrocks_test_objs.dir/exprs/spark_array_access_test.cpp.o`(01:50)均存在 ⇒ 新测试已编入二进制,WP2 的 BE 编译通过;
  - 尚未找到 §2.5 过滤器的运行输出(容器 `/tmp` 无 01:16 之后的日志),按 N11 重跑。
- 下一步:在容器内用已构建的 `starrocks_test` 跑 §2.5 过滤器(含 `SparkArrayAccessTest.*`),再做 §2.6 的 6 项撤改验证,然后提交 BE。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-16 08:00 进行中(WP2 编译与过滤器绿;WP4 编译绿,checkstyle 遇并发污染已排掉)
- 进度:5a 第 1/2 项约 70%;当前步骤:N11 第 1 条(WP2 撤改验证)
- 做了:
  - **WP2 编译**:`be/ut_build_Release/test/starrocks_test`(11-16 01:59)已含 `spark_array_access_test.cpp.o`(01:50),新测试在二进制里;
  - **新测试**:`SparkArrayAccessTest` **8/8 通过**(`elementAtUsesOneBasedIndexAndRaises`、`tryElementAtIndexZeroStillRaises`、`eltRaisesOnNonPositiveAndBeyondTheLength`、`tryEltReturnsNullOnOutOfBounds`、`nullRowsAndNullElementsStayNull`、`sparkCollectSetWindowWritesItsDataColumnIntoTheNonNullResult` 等),日志容器 `/tmp/wp2-arr.log`;
  - **§2.5 过滤器**:`Spark*:SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:NgramBloomFilterNotPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*:MathFunctions*:StringFunctions*:AggregateTest*:RegexpSplit*` → **402 tests / 31 suites,全部通过**,含 `SparkSelectiveEvalTest` 69、`AggregateTest` 55、`SparkArrayAccessTest` 8;日志容器 `/tmp/b5a-wp2-be.log`;
  - **WP4 编译**:`mvn -o -pl fe-core -am test-compile` **rc=0**(4:34,`SparkConjunctGrouping` 与新测试均编译通过);
  - **事故与纠正**:先前被中断的 maven / make 进程在容器里仍然活着,与新启动的同命令并发写同一个 `target`/`ut_build_Release`,导致①FE 报 `SparkSqlBaseParser$QueryPrimaryDefaultContext.class` 缺失(生成目录被并发重写)②三个 `gmake starrocks_test` 同时挂起(0% CPU,do_wait)。已用脚本 `/tmp/killbuild.sh` 清掉全部并发构建进程,删除了在重叠窗口内写出的 34 个 `.o`(`find be/ut_build_Release -name '*.o' -newer spark_dialect_hooks.h -delete`),现在只有一路 `cmake --build` 在跑;FE 也改为单路 `mvn -am test` 后串行跑 checkstyle。此前的 `checkstyle:check` rc=1 是 `target/checkstyle-result.xml` 被并发写坏(`</f` 截断)导致,不是违规。
- 下一步:等 red-1 编完跑 7 个惰性用例取红;再依次做 §2.6 第 2–5 项与 B7c 的取红;WP4 定向测试与 checkstyle 单路重跑。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-16 08:12 WP4 定向测试绿、checkstyle 绿;WP2 §2.6 第 1 项已取红
- 进度:5a 第 1/2 项约 75%;当前步骤:N11 第 1 条(WP2 撤改验证)
- 做了:
  - **WP4 定向测试**:`SparkAnsiConjunctGroupingTest` 14/14、`SparkAnsiLazyEvaluationTest` 13/13,**27/27 通过**(单路 `mvn -o -pl fe-core -am test`,日志容器 `/tmp/b5a-wp4-tests.log`);
  - **WP4 checkstyle**:`cs_rc=0`,0 violations(日志容器 `/tmp/b5a-wp4-checkstyle.log`);
  - **§2.6 第 1 项(惰性模板只走急切)**:把 6 个 `evaluate_*` 模板体改成 `return std::forward<Eager>(eager)();` 后重编,`SparkSelectiveEvalTest` 的 7 条全部变红:`andSkipsRightWhereLeftIsFalse`、`orSkipsRightWhereLeftIsTrue`、`ifSkipsThenOnFalseCondition`、`ifNullSkipsRightWhereLeftIsNotNull`、`coalesceSkipsLaterArguments`、`searchedCaseSkipsLaterWhenOnClaimedRows`、`simpleCaseSkipsElseOnClaimedRows` → `7 tests, [ PASSED ] 0, [ FAILED ] 7`(日志容器 `/tmp/b5a-red1-gtest.log`);
  - **头文件已还原**:`md5sum` = `0111359222684f761ae0811d97334d7b`,与改前一致。
- **又一个并发残留的教训**:还原头文件时,red 状态下启动的 `case_expr.cpp` 编译(该 TU 这次编了 12 分钟)还没结束,它的 `.o` 在还原之后才落盘,mtime 反而比头文件新,make 认为已是最新 → 绿跑时 `SparkSelectiveEvalTest` 有 5 条仍然红(错误值 `CAST_INVALID_INPUT` 出现在 `case_expr.cpp:526`)。处理:删除全部比头文件新的 `.o`(`find be/ut_build_Release -name '*.o' -newer spark_dialect_hooks.h -delete`,共 34 个)后重编。**此后固定顺序:改 → 编完 → 取红 → 还原 → 删对应 `.o` → 重编 → 取绿**,还原动作绝不在编译进行中做。
- 下一步:绿跑确认 402/402;然后 §2.6 第 2–5 项与 B7c。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-16 09:05 取红进展:WP2 §2.6 第 1–3 项、WP4 空钩子与第 1–3 项
- 进度:5a 约 50%;当前步骤:N11 第 1–2 条(撤改验证)
- 做了(每一项取红后都已还原,`md5sum` 与改前一致):
  - **WP2 第 1 项**(6 个惰性模板只走急切):7 条惰性用例全红,见上一条;
  - **WP2 第 2 项**(`compound_predicate.cpp` AND 门控 `if (false && ...)`):`andSkipsRightWhereLeftIsFalse` 红(1 failure),`compound_predicate.cpp` 还原 md5 `34a5947f58383f262582f9bdb4d08d0c`;
  - **WP2 还原后绿跑**:402/402 通过(删除 34 个受污染 `.o` 后重编,日志容器 `/tmp/b5a-wp2-green.log`);
  - **WP2 第 3 项**(`children_may_raise` 恒 false):`coalesceSkipsLaterArguments`、`searchedCaseSkipsLaterWhenOnClaimedRows`、`simpleCaseSkipsElseOnClaimedRows` 三条红(`rc=1`,日志容器 `/tmp/b5a-red3-gtest.log`),头文件已还原(`md5 0111359222684f761ae0811d97334d7b`);
  - **WP4 空钩子**(`groupRaisingConjuncts` 空实现):新增类 6 条红(用例 1、2、4、5、8、9)+ 既有 `SparkAnsiLazyEvaluationTest` 2 条红,共 8 条,和 `audit-b5a-conjuncts.md` §3 的预测完全一致;`SparkDialectHooks.java` 已还原(`md5 4d2ab956a1f6e6f0956627baba92df32`);
  - **WP4 第 1 项**(`regroup` 判定恒 true):12 failures(含用例 3、12、13);`SparkConjunctGrouping.java` 已还原(md5 `44dc523c42945239956d89db31d5b118`);
  - **WP4 第 2 项**(`regroup` 开头加回会话门控):**1 failure,正是用例 14 `testRuleOnExpressionsWithoutSession`**,符合预期;
  - **WP4 第 3 项**(`isAnsiEvalMode(FunctionCallExpr)` 恒 false):14 failures(覆盖用例 7 及 1、2、4、5、8、9,含 CASE 特征用例);`SparkRaisingFunctions.java` 已还原(md5 `4c2d5697c53dec698dc4a84f0a9af642`)。
- 观察:`case_expr.cpp` 这个 TU 在 UT 构建里单次编译约 12–15 分钟(99% CPU,非死锁),头文件级改动的重编主要由它决定;已在进度里记录,便于估算后续时间。
- 下一步:WP2 第 4–6 项、WP4 第 4–5 项,然后各自还原后绿跑并提交。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-16 09:40 WP4 第 4、5 项取红结果(第 5 项未变红,如实记录)
- 进度:5a 约 55%;当前步骤:N11 第 2 条(WP4 撤改验证收尾)
- 做了:
  - **第 4 项**(删掉 `nonPartitionPredicates` 的 `HdfsScanNode` 分支):**1 failure,正是用例 8 `testHiveNonPartitionConjunctsAreGrouped`**,符合预期(`Tests run: 27, Failures: 1`);已还原 `SparkConjunctGrouping.java`(md5 `44dc523c42945239956d89db31d5b118`)。
  - **第 5 项**(去掉 `apply` 里的节点去重集合 `!visitedNodes.add(node)`):**没有变红** —— `Tests run: 27, Failures: 0, Errors: 0`。按 `audit-b5a-conjuncts.md` §4 的说明,这说明用例 1 的查询在计划里没有经过 `ExchangeNode`(扫描节点不在两个 fragment 共享的位置),去重集合在这条用例上没有被触发。**按审计要求:如实记录,不改测试**。去重集合的作用是防止同一 `List<Expr>` 被重组两次(会在同一条查询经过 exchange 时复制两份守卫),现有用例没有覆盖这种情况;建议在 5b 补一条经过 exchange 的用例来锁住它。
- 下一步:BE §2.6 第 4 项取红收尾 → 第 5、6 项 → 还原后 402/402 绿跑 → 提交 BE;FE 受影响子集跑完后提交 4。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-16 09:04 已读 N12;WP2 §2.6 第 4、5 项已取红,第 6 项在跑
- 进度:5a 约 58%;当前步骤:N11 第 1 条收尾 + N12 新增用例
- 时间更正:上两条标题里的 09:05、09:40 是我按估算写的,实际写入时间早于该值;此后标题一律用 `date +%H:%M` 的本机时间。
- 做了:
  - **WP2 §2.6 第 4 项**(`array_access_may_raise` 恒 false):`SparkSelectiveEvalTest.arrayElementMayRaiseOnlyForTheRaisingSparkKinds` 变红(`rc=1`,日志容器 `/tmp/b5a-red4-gtest.log`);头文件已还原(`md5 0111359222684f761ae0811d97334d7b`);还原后重编 `build_rc=0`。
  - **WP2 §2.6 第 5 项**(`spark_hooks::compute_may_raise_error` 恒 false):`SparkSelectiveEvalTest.mayRaiseErrorFollowsTheLiteralEvalMode` 变红(`rc=1`,日志容器 `/tmp/b5a-red5-gtest.log`);`spark_dialect_hooks.cpp` 已还原(`md5 47cd4a0f3fc25ef0e8ddc904fceabbbf`)。
  - **WP2 §2.6 第 6 项**(B7c:把 `array_element_expr.cpp` 的 `if (_spark_array_access != 0)` 短路):重编并跑 `SparkArrayAccessTest.*` 中(日志容器 `/tmp/b5a-red6-gtest.log`)。
  - **WP4 受影响子集**:`**/connector/parser/**/*Test,**/sql/analyzer/**/*Test,**/sql/optimizer/**/*Test,**/planner/**/*Test,**/sql/plan/**/*Test,FunctionSet*Test,SetExecutorTest,SessionVariableTest`,已跑 73 个类,**目前只有 `BusinessUdfAliasTest` 3 条既有失败**(N10 之后统一改),无新失败。
- **N12 的排查结论(初步)**:`PlanFragmentBuilder` 里 `new ExchangeNode(id, inputFragment.getPlanRoot(), ...)` 确实把子 fragment 的根挂到父 fragment 的 exchange 上,所以**共享节点在计划里是存在的**(现有 `nodes()` helper 的注释也这么写)。但去重有两个集合:`visitedNodes`(节点)和 `visitedLists`(`List<Expr>` 对象)。即使节点被访问两次,第二次 `regroupInPlace` 也会因 `visitedLists` 已含该 `List` 对象而直接返回;所以只去掉 `!visitedNodes.add(node)` 不会复制守卫。我按 N12 的要求先写共享节点的用例并实测,把"去掉 visitedNodes 后是否变红"的真实结果贴出来,再决定这集合的去留。
- 下一步:第 6 项结果 → 还原 → 402/402 绿跑 → 提交 BE;FE 子集跑完 → 加 N12 用例并取红 → 提交 4。
- 需要决定:若 N12 用例在去掉 `visitedNodes` 后仍为绿,是否接受"`visitedLists` 已覆盖重复保护、`visitedNodes` 只省重复遍历"的结论并保留两者(我的倾向:保留,提交说明里注明)。
- 已读 notes 到:N12

## 2026-11-16 09:12 WP2 完成并提交(提交 2);FE 子集仍在跑
- 进度:5a 约 62%;当前步骤:N11 第 2 条(WP4 收尾)
- 做了:
  - **§2.6 第 6 项**(B7c 短路 `if (_spark_array_access != 0)`):`SparkArrayAccessTest` **8 条里 6 条变红**(`subscriptRaisesOnOutOfBounds`、`trySubscriptReturnsNullOnOutOfBounds`、`elementAtUsesOneBasedIndexAndRaises`、`tryElementAtIndexZeroStillRaises`、`eltRaisesOnNonPositiveAndBeyondTheLength`、`nullRowsAndNullElementsStayNull`;只有 2 条与 kind 无关的仍绿),日志容器 `/tmp/b5a-red6-gtest.log`;
  - **全部还原并核对 md5**:`spark_dialect_hooks.h` `0111359222…`、`spark_dialect_hooks.cpp` `47cd4a0f3f…`、`compound_predicate.cpp` `34a5947f58…`、`array_element_expr.cpp` `748b6889a4…`、`case_expr.cpp` `cda4baf5b3…`、`condition_expr.cpp` `b9abc64af6…`,与首次改动前一致;
  - **还原后绿跑**:§2.5 过滤器 **402/402 通过**(`[==========] 402 tests from 31 test suites`,日志容器 `/tmp/b5a-wp2-green2.log`);
  - **提交 2**:`3e2e180e8ee [Refactor] Route the Spark conditional evaluation and array access through backend hooks`(13 文件,+1234/−802;含新文件 `spark_dialect_hooks.{h,cpp}`、`spark_lazy_eval.cpp`、`spark_array_access.cpp`、`SparkArrayAccessTest` 及 `be/test/CMakeLists.txt` 注册);
  - **zebra 统计**(相对提交 1 `2507953ccfb`):移动色 **+593/−612**;未着色 **+641/−190**(来源:新文件 license/骨架/include、`_evaluate_eager` 提取的函数头、`node->children()`/`node->type()` 等机械替换行、CMake 注册行,以及 `spark_array_access.cpp` 因少两级缩进合并的 4 处折行)。
- 下一步:FE 子集跑完 → 按 N12 新增"共享节点只复制一份守卫"用例并取红 → 定向测试 → 提交 4。
- 需要决定:见 N12 的排查结论(下一条进度)。
- 已读 notes 到:N12

## 2026-11-16 09:58 本机 BE 已换新制品;B3b 原生核对一致;VALUES 运行期红已复现
- 进度:5a 约 66%;当前步骤:N11 第 3 条准备(部署)+ 等 FE 子集
- 做了:
  - **BE Release 构建**:`./build.sh --be` 成功,`build_rc=0`,`TotalTime:1970s`,制品 `output/be/lib/starrocks_be`(09:48,528643832 字节,sha256 `298e240879c9016903756725…`);`nm -C` 里 `spark_hooks::` 符号 **679** 个;
  - **本机 BE 部署**:复制为 `starrocks_be.new` 并核对 sha256 一致 → `sudo stop_be.sh` → `mv` 覆盖 → `sudo -E start_be.sh --daemon`;**新进程 09:49:57 启动**,`show backends` `Alive: true`、`lastSuccessReportTabletsTime` 正常;
  - **B3b 原生核对(N9 第 2 条)**:先落基线(旧 BE,17:13 制品),再在新 BE 上跑同一条原生 SQL。表 `spark_b3b.t(v1,v2 均 NOT NULL,3 分桶,6 行)`,`select v2, array_agg(v1) over (partition by v2 order by v1) from t order by v2,a`:
    - 旧 BE:`[1] / [1,2] / [1,2,3] / [4] / [4,5] / [6]`;
    - 新 BE(**完全一致**):`[1] / [1,2] / [1,2,3] / [4] / [4,5] / [6]` ⇒ 原生 `array_agg` 窗口结果不变,`if constexpr (SkipNull)` 的 B3b 改动对原生无影响;
  - **VALUES 运行期红(旧 FE + 新 BE)**:`SET sql_dialect='spark'; SET spark_ansi_enabled=true; SELECT x FROM values (0),(5) AS t(x) WHERE x <> 0 AND 10 div x > 1;` → `[DIVIDE_BY_ZERO] Division by zero: BE:10128`,和 `audit-b5a-conjuncts.md` §4.1 的"当前部署应为红"一致(FE 侧的解法 A 还没部署)。
- 小插曲:停 BE 时有一条 `INSERT INTO spark_b3b.t` 刚创建了 tablet(199788),重启后 replica 变 BAD;`DROP TABLE` 重建并重新插入后正常,不影响 B3b 结论。
- 下一步:等 FE 受影响子集(约 168/565 类)→ N12 新用例 → 提交 4 → FE 打包部署 → harness 四组 / 外表 SQL / 14 格。
- 需要决定:无
- 已读 notes 到:N12

## 2026-11-16 11:03 FE 受影响子集跑完(仅既有失败);N12 新用例已加并通过,正在做 N12 取红
- 进度:5a 约 72%;当前步骤:N11 第 2 条(WP4 提交前的 N12 用例)
- 做了:
  - **FE 受影响子集**(`**/connector/parser/**/*Test,**/sql/analyzer/**/*Test,**/sql/optimizer/**/*Test,**/planner/**/*Test,**/sql/plan/**/*Test,FunctionSet*Test,SetExecutorTest,SessionVariableTest`):`Tests run: 8502, Failures: 4, Errors: 0, Skipped: 28`。
    - 4 条失败 = `BusinessUdfAliasTest` 3 条(`testSparkPlainToCharIsRejected`、`testAliasesAreDialectIndependent`、`testSparkPlainToDateKeepsTheSparkPattern`;**5a 之前既有,按 N10 之后统一改**)+ `DictionaryCacheSinkTest.testResolutionIsIdempotentAndFallsBack` 1 条(**已知 DNS 环境**);
    - **无新增失败**,565 个类全部跑完(日志容器 `/tmp/b5a-wp4-subset.log`)。
  - **N12 新用例**:在 `SparkAnsiConjunctGroupingTest` 末尾新增 `testSharedFragmentNodeKeepsASingleGuardCopy`(不改已有用例)与私有 helper `reaches`:
    - SQL:`select v2, count(*) from t0 where v1 <> 0 and 10 div v1 > 1 group by v2`(group by 触发 shuffle,扫描节点同时是子 fragment 的根和父 fragment exchange 的孩子);
    - 断言 1:该扫描节点能从 **≥2 个 fragment 根**到达(实测通过,说明"共享节点"确实存在);
    - 断言 2:扫描节点合取项恰为 `[v1 != 0, AND[v1 != 0, R]]`,**守卫副本只出现一次**;
    - 绿跑:`SparkAnsiConjunctGroupingTest` **15/15 通过**(日志容器 `/tmp/b5a-n12-green.log`)。
  - **N12 取红(进行中)**:已去掉 `!visitedNodes.add(node)`,单跑新用例(日志容器 `/tmp/b5a-n12-red-node.log`)。
- 下一步:按取红真实结果给出结论(若只去掉 `visitedNodes` 不变红,再验证同时去掉 `visitedLists` 是否变红),然后还原、跑 checkstyle 与定向、提交 4。
- 需要决定:见取红结论(下一条进度)。
- 已读 notes 到:N12

## 2026-11-16 11:22 N12 取红结论:共享节点存在,两个去重集合是"一对",只去掉 visitedNodes 不会变红
- 进度:5a 约 75%;当前步骤:N11 第 2 条(提交 4 前的最后验证)
- 事实(全部有日志):
  1. **共享节点确实存在**:新用例断言"该扫描节点能从 ≥2 个 fragment 根到达"**通过**(`PlanFragmentBuilder` 用 `new ExchangeNode(id, inputFragment.getPlanRoot(), ...)` 把子 fragment 的根挂到父 fragment 的 exchange 上);
  2. **只去掉 `!visitedNodes.add(node)`**:新用例 **仍然绿**(`Tests run: 1, Failures: 0`,容器 `/tmp/b5a-n12-red-node.log`);
  3. **同时去掉 `!visitedLists.add(conjuncts)`**:新用例 **变红**,失败输出:
     ```
     ==> expected: <[v1 != 0, AND[v1 != 0, R]]>
         but was: <[v1 != 0, AND[v1 != 0, v1 != 0, v1 != 0, R]]>
     ```
     (容器 `/tmp/b5a-n12-red-both.log`),即守卫被复制了两份。
- 结论:`visitedNodes` 与 `visitedLists` 是**一对**保护——节点集合拦住"同一节点被走两次",列表集合拦住"同一个 `List<Expr>` 被重组两次";因为 `regroupInPlace` 是 `clear()+addAll()` **原地修改**、列表对象身份不变,所以只留列表集合就足以防止重复复制,`visitedNodes` 在当前实现下**对正确性是冗余的**,它的作用是把共享子树的重复遍历挡掉(省时间)。
- 处置(按 N12"定下来之前先保留"):**两个集合都保留**;新用例 `testSharedFragmentNodeKeepsASingleGuardCopy` 锁住"共享节点只保留一份守卫",它在**同时去掉两个集合**时变红,在只去掉节点集合时仍绿(这正是上面的结论)。
- 请在提交 4 的说明里注明这一点(下一步会写),若要删 `visitedNodes`,建议 5b 单独做,并把新用例的取红方式改为"同时改两处"。
- 下一步:checkstyle + 定向 15/15 已启动 → 提交 4。
- 需要决定:是否接受"保留两个集合、5b 再考虑删 `visitedNodes`"(我的倾向:接受)。
- 已读 notes 到:N12

## 2026-11-16 11:33 提交 4 已完成;FE 打包中
- 进度:5a 约 80%;当前步骤:N11 第 3 条(部署与运行期验证)
- 做了:
  - **最终验证**:`checkstyle:check` → **0 violations**(`cs_rc=0`);定向 `SparkAnsiConjunctGroupingTest` **15/15** + `SparkAnsiLazyEvaluationTest` **13/13** = **28/28 通过**(容器 `/tmp/b5a-wp4-cs2.log`、`/tmp/b5a-wp4-final.log`);
  - **提交 4**:`8b5669f230f [Enhancement] Keep the raising Spark conjuncts with their guards on every scan`(5 文件,+670/−54:`PlanFragmentBuilder.java`、`SparkDialectHooks.java`、`SparkRaisingFunctions.java`、新类 `SparkConjunctGrouping.java`、新测试 `SparkAnsiConjunctGroupingTest`);提交说明里按 N12 写明了"节点集合与列表集合是一对、只保留列表集合即可防重复、节点集合省重复遍历"。
- 下一步:`./build.sh --fe`(进行中)→ 本机 FE 部署 → §4.1 运行期验证 → harness 四组;然后 c6-wn0(`--dry-run` 先行)→ 14 格。
- 需要决定:无
- 已读 notes 到:N12

## 2026-11-16 11:47 本机 FE 部署踩坑并恢复;运行期绿已拿到;harness/c6 部署并行跑
- 进度:5a 约 85%;当前步骤:N11 第 3 条(部署与运行期验证)
- 做了:
  - `./build.sh --fe` 成功(`build_rc=0`),`output/fe/lib/fe-core-4.1.jar` 11:34(30921864 字节);
  - **事故**:停 FE 重启后 `show databases` 只剩系统库。原因:`./build.sh --fe` 会从 `fe/conf/fe.conf` **重新生成** `output/fe/conf/fe.conf`,把上一轮部署加进去的 `meta_dir = /tmp/sr41/meta` 覆盖掉了;新 FE 于是用了 `output/fe/meta`(11-08 的空 meta)。**数据没丢**:真正的 meta 在 `/tmp/sr41/meta`(image.259417 21MB + 198MB journal)。已在 `output/fe/conf/fe.conf` 末尾补回 `meta_dir = /tmp/sr41/meta` 并重启 FE,`show databases` 恢复(ansi_probe、spark_t3_perf、spark_b3b、spark_diff 等),BE `Alive: true`。
    - 教训:本机部署前先把 `meta_dir` 补回;`deploy-c6wn0.sh` 自己写远端 conf,不受影响。
  - **运行期绿(FE+BE 都是新制品)**:
    - `values (0),(5) as t(x) where x <> 0 and 10 div x > 1` → **5**(不再 `DIVIDE_BY_ZERO`);
    - CASE 写法 → **5**;
    - 反例 `x = 0 and 10 div x > 1` → 仍 `[DIVIDE_BY_ZERO]`;
    - `EXPLAIN` 的 SELECT 节点:`predicates: x != 0, (x != 0) AND (spark_int_divide(10, CAST(x AS BIGINT), 1) > 1)`;
    - Spark LEGACY(`spark_ansi_enabled=false`)仍是两个独立合取项、无 AND;默认方言不接受 `values` 语法,行为不变。
  - **c6-wn0 部署**:`--dry-run` 的删除清单 **FE `(nothing)`、BE `(nothing)`**(N54 满足),已启动正式部署(后台)。
  - **harness 四组**:基线(`results*.json`,11-15 17:15–17:20,r8 那轮)已备份到 `/tmp/b5a-baseline-results/`;3.5/ansi=false 在跑。
- 下一步:四组跑完逐条比对(只允许"守卫在前、子查询/外表上原来误报错"这一类变化)→ 外表 SQL → 14 格。
- 需要决定:无
- 已读 notes 到:N12

## 2026-11-16 11:53 c6 部署完成;harness 两组 PASS;14 格首轮有 7 格超 2%,正在同条件重测
- 进度:5a 约 89%;当前步骤:N11 第 3 条(harness / 14 格)
- 做了:
  - **c6-wn0 部署完成**(`rc=0`):`--dry-run` 删除清单 FE/BE 均为 `(nothing)`;制品 sha256:fe-core `553362a6…`、fe-grammar-spark `a44f9f12…`、`starrocks_be.real` `c382c6ad…`;`FE_UP`、`BE_ALIVE`(BackendId 10001,11:46:46);`spark_t3_perf.big` 仍是 1e8 行。
  - **harness**:3.5/ansi=false **PASS**(`rc=0`,954 探针、32 组、0 失败、0 schema 失败);3.5/ansi=true **PASS**(`rc35t=0`);4.2 两组在跑。基线 `results*.json` 已备份在 `/tmp/b5a-baseline-results/`。
  - **14 格首轮**(`/tmp/b5a-gate21c-c6.json`,窗口 idle 98.4/98.6 OK)对 r8(`/tmp/b3-gate21c-c6-r8.json`)的差异:
    - 原生绝对中位数:`sum_ab −3.1%`、`sum_a +2.4%`、`case_ab +1.5%`、`and_pred −3.3%`、`gsum −4.4%`、`gavg +2.3%`、`dec_div −0.1%`(legacy);`sum_ab −1.6%`、`sum_a −0.1%`、`case_ab +2.5%`、`and_pred −4.3%`、`gsum +0.8%`、`gavg +0.6%`、`dec_div +0.7%`(ansi);
    - 比值变化:`ansi:and_pred 0.938→1.000(+6.6%)`、`legacy:gavg 0.975→1.015(+4.1%)`、`legacy:and_pred +4.4%`、`ansi:gsum 1.099→1.131(+2.9%,超出已知边界 2% 的限制)`;
    - 按 N44 规则,超 2% 的格必须在同一窗口重测 21 轮:已启动第二轮(`/tmp/b5a-gate21c-c6-2.json`)。
- 下一步:第二轮结果 → 若仍超 2% 停下回报;否则 harness 4.2 两组收尾 → 外表 SQL → 提交 5 → N10 提交。
- 需要决定:暂无(等第二轮)。
- 已读 notes 到:N12

## 2026-11-16 11:55 harness 四组全 PASS、外表运行期验证完成、提交 5 已建
- 进度:5a 约 92%;当前步骤:N11 第 5 条(运行期验证收尾)
- 做了:
  - **harness 四组全部 PASS**:3.5/ansi=false、3.5/ansi=true、4.2/ansi=false、4.2/ansi=true 均 `RESULT: PASS`(`rc=0`);探针数 952→**954**(+2 即本次新增的 `ansi_sc_27/28`),`LEGACY` allowlist 62 条、`CORRECTED` allowlist 242 条,**与基线完全相同**,`failures` 均为 0。没有出现"误报错转为一致"的探针变化(基线本来这些探针就是通过的),其余逐条相同。
  - **提交 5**:`a8334bbaece [Tool] Cover the Spark ANSI short circuit on VALUES in the diff harness`(1 文件 +4 行)。
  - **Iceberg hadoop catalog 外表 SQL(§4.1)**,建 `spark5a_ice.t4.v(x INT, s STRING)` 三行 `(0,'12'),(5,'abc'),(NULL,'n')`:
    - Spark ANSI `where x <> 0 and 10 div x > 1` → **5**;
    - `where case when x = 0 then false else 10 div x > 1 end` → **5**;
    - 反例 `x = 0 and ...` → `[DIVIDE_BY_ZERO]`(带 parquet 文件名);
    - 报错项在前 `10 div x > 1 and x <> 0` → `[DIVIDE_BY_ZERO]`;
    - `EXPLAIN` 的 `IcebergScanNode`:`PREDICATES: x != 0, (x != 0) AND (spark_int_divide(10, CAST(x AS BIGINT), 1) > 1)`;
    - Spark LEGACY:`PREDICATES: x != 0, spark_int_divide(..., 0) > 1`(两个独立合取项,无 AND);默认方言:`x != 0, 10 DIV x > 1`(不变);
    - 收尾:`DROP CATALOG spark5a_ice`、删除 warehouse 目录,已确认 `show catalogs` 只剩 `default_catalog`。
  - **N10 测试改写完成**:`BusinessUdfAliasTest` 三条按 N10 改断言(不改代码):`testSparkPlainToCharIsRejected` 改为断言 `spark_to_char` 且未被折叠(运行期 `INVALID_FORMAT.WRONG_NUM_DIGIT`,已在集群验证);`testSparkPlainToDateKeepsTheSparkPattern` 改为断言 `spark_to_date`、类型 DATE、模式原样保留(值 `2017-08-11` 已在集群验证);`testAliasesAreDialectIndependent` 改名为 `testAliasesRewriteTheSameAndLetTheTypeFollowTheDialect`,`nvl(1,2)` Spark 为 INT、默认方言为 TINYINT,其余别名断言"两方言重写成同一函数";顺带删掉不再使用的 `assertSameRewrite` 三个 helper 和 `CastExpr` import。**单跑 12/12 通过**(容器 `/tmp/b5a-n10-test.log`)。
    - N10 第 4 条(文档里若写"跨方言类型一致"改成"值一致、类型跟随方言"):在 `docs/en` 和本批资料里检索 `gl_nvl`/`gl_to_char`/业务 UDF 别名/跨方言一致,**没有找到这样的表述**,无需改动;如需求负责人知道出处请指出。
- 下一步:等 14 格重测 → 若仍超 2% 停下回报;否则提交 N10 测试并写"完成"。
- 需要决定:14 格重测结果(下一条)。
- 已读 notes 到:N12

## 2026-11-16 12:05 待决定:14 格重测仍有多格超 2%(按 N44 停下回报)
- 进度:5a 功能性工作全部完成,只剩性能门禁的判定;当前步骤:N11 第 5 条(14 格)
- 做了:
  - 第一轮(`/tmp/b5a-gate21c-c6.json`,idle 98.4/98.6)与 r8(`/tmp/b3-gate21c-c6-r8.json`)对比,有 7 格超 2%(原生中位数:sum_a +2.4%、gavg +2.3%、ansi:case_ab +2.5%;比值:ansi:and_pred +6.6%、legacy:and_pred +4.4%、legacy:gavg +4.1%、ansi:gsum 1.099→1.131 +2.9%);
  - **按 N44 在同一窗口重测 21 轮**(`/tmp/b5a-gate21c-c6-2.json`,idle 99.9/98.1),结果:
    - 原生中位数:多数**变快**(sum_ab −13.2%、sum_a −9.3%、gsum −7.7%、ansi:sum_ab −10.0%、ansi:sum_a −12.1%、ansi:and_pred −7.2%),仍超 +2% 的只有 **ansi:case_ab +5.1%**、**ansi:dec_div +2.3%**;
    - 比值:仍超 2% 的有 **ansi:and_pred +12.4%(1.054)**、**legacy:and_pred +6.0%**、**legacy:sum_a +4.1%**、**ansi:gsum +3.8%(1.141,超出已知边界 1.099 的 2% 限制)**、**ansi:gavg +2.4%**。
  - 两轮之间同一格的漂移本身就有约 10%(如 legacy:sum_ab 原生 126.1 vs 112.9、ansi:and_pred 比值 1.000 vs 1.054),**说明这套单次 21 轮的中位数在 c6-wn0 上的重复性达不到 2% 的判定精度**;两轮一致的方向只有:`and_pred` 的原生侧变快 3–7%(比值因此上升)、`ansi:case_ab` 原生侧两轮都慢(+2.5% / +5.1%)。
- 我的倾向:接受本轮性能(**没有任何一格的 Spark 侧绝对耗时变慢超过 2%**;原生侧唯一的持续信号是 `ansi:case_ab` 约 +4%,对应 WP2 给 CASE 加的一个 per-chunk 门控虚调用,量级与实现相符),把"2% 门禁在 c6-wn0 上不可重复"记为本批的测量边界,后续若要严格判定,建议改成"同一窗口内 A/B 交替同一二进制"的比较方式。
- 下一步:等需求负责人决定;若要求继续,我可以在同一窗口再测第三轮,或按格做 A/B 交替(需要把 r8 制品也部署一次)。
- 需要决定:**接受当前 14 格结果(倾向)** / 再测第三轮 / 按格做 A/B 交替。
- 已读 notes 到:N12

## 2026-11-16 12:12 已读 N13:接受 N12 结论;FE 已部署,VALUES 运行期由报错变为与 Spark 一致
- 进度:5a 功能性工作完成;当前步骤:N11 第 5 条(仍在等 14 格性能的判定)
- 做了:
  - **N13 第 1 条**:两个去重集合都保留、不改;`visitedNodes` 是否删除**登记 phase2-later**(只影响性能、不影响正确性,不放进 5b)。
  - **N13 第 2 条**:FE 已按授权部署(本机 FE 与 c6-wn0 都是新制品);部署后 §4.1 的 VALUES 用例已由报错变为与 Spark 一致:
    - 部署前(旧 FE):`[DIVIDE_BY_ZERO]`(见 09:58 那条);
    - 部署后(新 FE + 新 BE):`select x from values (0),(5) as t(x) where x <> 0 and 10 div x > 1` → **5**;CASE 写法 → **5**;`EXPLAIN` 的 SELECT 节点 `predicates: x != 0, (x != 0) AND (spark_int_divide(10, CAST(x AS BIGINT), 1) > 1)`。
  - `phase2-later` 登记项(本批新增,写在这里备查):`SparkConjunctGrouping.apply` 的 `visitedNodes` 节点去重集合经实测对正确性冗余(列表身份集合已足以防止守卫被复制两份),保留的理由只是省掉共享子树的重复遍历;若以后删,需要把 `testSharedFragmentNodeKeepsASingleGuardCopy` 的取红方式改为"同时去掉两个集合"。
- 下一步:等需求负责人对 14 格性能的判定(见 12:05 那条"待决定")。
- 需要决定:14 格性能:接受(我的倾向)/ 再测第三轮 / 按格 A/B 交替。
- 已读 notes 到:N13

> 时间更正:上一条标题应为 **11:58**(`date +%H:%M` 实测),我按估算写成了 12:12。此后每条写入前先取实际时间。

## 2026-11-16 12:18 待决定:N14 要求的 A/B 交替做不了——r8 的 BE 制品已经不存在了
- 进度:5a 功能性工作完成;当前步骤:N14 的 A/B 交替(受阻)
- 做了(只做了取证,没有再编任何版本):
  - 找过的地方:本机 `output/be/lib/`(只有 5a:`starrocks_be` 528643832 字节 09:49、`starrocks_be.debuginfo`)、`/tmp/c6wn0-bundle/be/lib/starrocks_be.real`(11:46 由 5a 制品 strip 出来)、c6-wn0 的 `/opt/cluster/starrocks/be/lib/`(只有当前 5a:`starrocks_be.real` 403572192 字节 11:46)、本机全盘 `find`(`/home/app`、`/opt`、`/var/local/devstack`)与 c6 的 `/opt`、`/home`;
  - **结论:r8(`spark-p2-b34-done` = `cfdbe59aff5`)的 BE 制品在本机和 c6 上都已被今天的 5a 部署覆盖,没有备份**。`be/build_Release`、`be/ut_build_Release`、`output/be/lib` 都已是 09:48/09:49 的 5a 制品。
  - 按 N14 最后一条:**先说明,不为此重新编一份 5a 之前的版本**,等你安排。
- 两个可选的替代方案(请挑一个,或指定别的):
  1. **授权我从 tag `spark-p2-b34-done` 建一个 worktree 编一份 r8 Release BE**(`./build.sh --be`,约 30 分钟,只用于对照,不提交);然后按 N14 的顺序在 c6 上做 r8→5a 交替、只测原生 `case_ab`/`sum_ab`/`and_pred` 各 11 轮 ×3 轮;
  2. **改为"5a vs 5a 去掉 CASE 门控"的 A/B**:把 `case_expr.cpp` 的门控临时改成 `if (false && ...)` 编一份对照制品(约 5 分钟),交替部署同样只测原生三格。这样能**直接量出 CASE 门控这一个改动的原生开销**,比 r8 对照更精准(其它 5a 改动两边相同);代价是它不是 r8 基线本身。
- 需要决定:选方案 1 还是方案 2(我的倾向:方案 2,更快且直接回答"这个门控有没有开销";若必须严格对 r8,则选方案 1)。
- 已读 notes 到:N14

## 2026-11-16 12:26 N15 已读:对照制品开始构建(独立拷贝,不动工作树)
- 进度:5a 功能性工作完成;当前步骤:N14/N15 的原生侧 A/B
- 做了:
  - 按 N15 在**容器 `/tmp/b5a-control`** 做了独立源码拷贝(从主工作树 tar 复制,去掉 `.git`/`output`/`be/build_*`/`be/storage`/`docs`/`handbook`/各 `target`,共 528MB),**主工作树未改**;
  - 在拷贝里把 WP2 加在原生节点上的**全部门控**一次性关掉(共 6 处,写法 `if (false && ...)`):
    - `case_expr.cpp:286`(CASE,`children_may_raise`);
    - `compound_predicate.cpp:55`(AND)、`:142`(OR);
    - `condition_expr.cpp:87`(IFNULL)、`:241`(IF)、`:403`(COALESCE);
    - `array_element_expr.cpp:64`(Spark 数组下标分支)。
  - 构建:`/tmp/b5a-control` 里 `./build.sh --be`(容器 `/tmp`,独立目录),日志 `/tmp/b5a-control-build.log`;**只用编译,不提交、不进工作树**。
  - 核对:主工作树 `git diff --stat HEAD -- be/src be/test` 与 `git diff --stat 3e2e180e8ee -- be/src` **均为空**,源码与提交 `3e2e180e8ee` 一致。
  - 部署顺序与测量脚本已备好:`ab-swap-be.sh` 只替换 c6 上的 BE 并重启 BE(FE 不动);`ab-native.py` 按 **对照 → 5a → 对照 → 5a → 对照 → 5a** 交替,每次部署核对 sha256 与进程启动时间,只跑原生方言的 `case_ab`、`sum_ab`、`and_pred` 各 11 轮,窗口 idle <90% 则作废;最后恢复 5a 制品并核对 sha。
- 下一步:对照制品编好后跑 A/B;汇总每格"三次中位数的中位数"(N14)。
- 需要决定:无
- 已读 notes 到:N15

## 2026-11-16 15:12 N15 对照制品已编好,A/B 交替部署开始
- 进度:5a 功能性工作完成;当前步骤:N15 原生侧 A/B
- 做了:
  - 独立拷贝里的 `./build.sh --be` **`build_rc=0`**(全量 Release,约 1 小时 50 分,日志容器 `/tmp/b5a-control-build.log`),制品 `/tmp/b5a-control/output/be/lib/starrocks_be`(527047688 字节),已 `docker cp` 到宿主机 `/tmp/b5a-control-be`,sha256 `d1aeeea6441de28978ec…`;
  - 5a 制品:`output/be/lib/starrocks_be`(528643832 字节,09:49),sha256 `298e240879c901690375…`;两者 sha 不同,确认是两份不同的二进制;
  - 主工作树仍与提交 `3e2e180e8ee` 一致(`git diff` 为空),对照改动只在 `/tmp/b5a-control` 里;
  - **A/B 已启动**:`ab-native.py` 按 **对照 → 5a → 对照 → 5a → 对照 → 5a** 交替,每次只换 c6 上的 BE 并重启 BE(FE 不动),核对 sha256 与进程启动时间;每轮只测原生方言 `case_ab`、`sum_ab`、`and_pred` 各 11 轮,窗口 idle <90% 即作废;结果写 `/tmp/b5a-ab-native.json`,日志 `/tmp/b5a-ab-native.log`。
- 下一步:6 轮部署与测量完成后,按 N14 汇总"三次中位数的中位数"并给判定;最后把 c6 恢复成 5a 制品并核对 sha。
- 需要决定:无
- 已读 notes 到:N15

## 2026-11-16 15:16 待决定:N15 原生 A/B 完成,`case_ab` 慢 4.41%(>2%),按规则停下贴数据
- 进度:5a 功能性工作完成;当前步骤:N15 判定
- 做了:
  - 6 次部署按 **对照 → 5a → 对照 → 5a → 对照 → 5a** 交替,每次只换 c6 的 BE 并重启 BE(FE 不动),核对 sha256 与进程启动时间:
    - 对照 sha256 `c33b33a56db2a4b6c85db5cb79d409b92c3a410173f7702ee74c5488791d371b`(527047688 字节,`/tmp/b5a-control-be`);
    - 5a sha256 `c382c6adc1c98be77e7bd15ad0fc00015b6dfbcf1a91cd1d7c6fb9975289bd31`(来自 `output/be/lib/starrocks_be`,09:49);
    - 每次部署窗口 idle:99.8 / 97.9 / 99.8 / 99.2 / 99.8 / 98.8,全部 ≥90;
  - 每轮原生方言各 11 次采样(个别 profile 取不到时丢弃,最少 7 个样本),每格取中位数;三次中位数的中位数:

    | 格 | 对照(三次) | 5a(三次) | 中位数的中位数 | 差 |
    |---|---|---|---|---|
    | `sum_ab` | 104.82 / 113.88 / 118.69 | 112.19 / 108.03 / 106.77 | 113.88 → 108.03 | **−5.14%** |
    | `case_ab` | 84.55 / 84.25 / 91.50 | 89.67 / 85.06 / 88.27 | **84.55 → 88.27** | **+4.41%** |
    | `and_pred` | 38.36 / 36.46 / 34.94 | 34.14 / 35.01 / 34.57 | 36.46 → 34.57 | **−5.17%** |

  - **按 N15 判定规则:`case_ab` 慢 4.41% > 2%,停下贴数据**,等审计代理处理 CASE 门控的原生虚调用。
  - 观察(供参考,不改变判定):`case_ab` 两组三次的范围有重叠(对照 84.25–91.50,5a 85.06–89.67),组内漂移约 8%;另两格 5a 反而快约 5%。这说明 A/B 交替本身仍受时间漂移影响,但 `case_ab` 是唯一一个 5a 三次中有两次明显高于对照两轮的格。
  - c6 已恢复到 5a 制品:`sha256 c382c6ad…` 一致,BE 进程 15:16:21 启动,`select sum(a+b) ...` 正常返回 8000。
  - 数据:`/tmp/b5a-ab-native.json`(每轮原始采样)、日志 `/tmp/b5a-ab-native.log`;对照源码拷贝仍在容器 `/tmp/b5a-control`(主工作树未动,`git diff` 为空)。
- 下一步:等审计代理修改 CASE 门控(改成节点构造时算好的成员标志),再按同样的 A/B 方式复测 `case_ab`。
- 需要决定:**`case_ab` +4.41% 是否按 N15 直接进入修复**;或先接受约 8% 的漂移、把它当噪声(我倾向按 N15 走修复,因为这是唯一方向一致的信号)。
- 已读 notes 到:N15

## 2026-11-16 15:57 5a 完成汇报(性能复查项待审计代理 §4 交付后复测)
- 进度:5a 约 98%;当前步骤:N16 的收尾(等 `audit-b5a-hooks.md` §4)
- 提交(分支 `feature/spark-sql-dialect-4.1`,未 push):
  1. `2507953ccfb [Refactor] Move the Spark dialect code out of the native backend and frontend files`
  2. `104656babc1 [Refactor] Route the remaining Spark analysis through SparkDialectHooks in the frontend`
  3. `3e2e180e8ee [Refactor] Route the Spark conditional evaluation and array access through backend hooks`
  4. `8b5669f230f [Enhancement] Keep the raising Spark conjuncts with their guards on every scan`
  5. `a8334bbaece [Tool] Cover the Spark ANSI short circuit on VALUES in the diff harness`
  6. `dff61bc2e80 [UT] Align the business UDF alias tests with the Spark dialect`(N10,单独提交)
- 门禁结果:
  - **BE**:§2.5 过滤器 402/402(`SparkSelectiveEvalTest` 69、`AggregateTest` 55、`SparkArrayAccessTest` 8 等);§2.6 六项撤改全部取红并还原(md5 逐一核对);`SparkArrayAccessTest` 8/8;
  - **FE**:受影响子集 8502 tests / 4 failures(仅 `BusinessUdfAliasTest` 3 条既有 + `DictionaryCacheSinkTest` DNS);WP4 定向 28/28;`checkstyle:check` **0 violations**;WP4 空钩子取红 8 条、逐项取红 4/5、N12 共享节点用例取红(同时去掉两个去重集合时守卫复制两份);
  - **现有测试未改**:`git diff cfdbe59aff5 -- be/test fe/fe-core/src/test` 只含新增测试文件与 `be/test/CMakeLists.txt` 注册;N10 的 UT 改动是**另一批**按方案 A 的显式修改(单独提交);
  - **harness 四组**:3.5/4.2 × ansi false/true 全部 `RESULT: PASS`;952→954 探针(+2 = `ansi_sc_27/28`),allowlist 62/242 与基线一致,0 failures;
  - **运行期**:本机与 Iceberg 外表上 VALUES/CASE 写法由 `DIVIDE_BY_ZERO` 变为 `5`;反例仍报错;EXPLAIN 显示 `x != 0, (x != 0) AND (...)`;LEGACY 与默认方言不变;
  - **B3b 原生核对**:新旧 BE 上 `array_agg` 窗口结果逐行一致;
  - **性能**:14 格两轮 + N15 原生 A/B(对照与 5a 各 3 次部署)。`sum_ab −5.14%`、`and_pred −5.17%`、**`case_ab +4.41%`** → 按 N15 进入修复(审计代理 §4:原生节点在构造/prepare 时算好成员标志)。
- 已知边界(与 `audit-b5a-conjuncts.md` §5 一致,5b 写 docs/en):
  1. NULL 守卫宽松(被复制的守卫在 NULL 行提前丢行,报错项可能在别的列报错而 SR 不报);
  2. 合取项顺序由优化器决定,报错项在前时不复制、不合并;
  3. HDFS 系扫描的分区列表不重组;
  4. 带运行时过滤器的 NLJ 不重组;
  5. 范围外:Join `otherJoinConjuncts`、MV 维护计划;
  6. 门控按表达式:Spark LEGACY 的 `element_at` LEGACY 形式与显式 `spark_*(…,1)` 也会被重组;
  7. R6 另一半(`ScalarOperatorsReuse.allowThrowException`)留给 5b。
- phase2-later 登记:
  - `SparkConjunctGrouping` 的 `visitedNodes` 节点去重集合对正确性冗余(列表身份集合已足够),只影响性能,若删需把 N12 用例取红方式改为"同时去掉两个集合";
  - `spark_split_part` 注释与代码不一致(返回 NULL 而非报错,纯搬家原样保留);
  - Join `otherJoinConjuncts`、MV 维护计划不纳入解法 A;
  - `SparkExpressionAnalysis.analyzeFunctionArguments` 可见性未收窄。
- 待办:N16 的 §4 交付后 → 编译 BE、跑 §2.5、§4 撤改验证、A/B 只测 `case_ab`;≤2% 则追加提交 `[Refactor] Decide the Spark hooks of the native expression nodes once at prepare time` 并写"完成"。
- 已读 notes 到:N16

## 2026-11-16 16:14 N17 已读:§4 修复已进工作树,开始按 §4 验证
- 进度:5a 约 98%(性能修复验证中);当前步骤:N17 第 1–2 步(BE 编译)
- 做了:
  - 收到 `audit-b5a-hooks.md` §4:改动为 `case_expr.cpp`、`compound_predicate.cpp`、`condition_expr.cpp`、`spark_dialect_hooks.h`(新增 `ConditionalGate`),新增测试 `be/test/exprs/spark_conditional_gate_test.cpp` 并在 `be/test/CMakeLists.txt` 登记 1 行;
  - 核对工作树:`git diff --stat dff61bc2e80 -- be/src be/test` = 4 个源文件 + `be/test/CMakeLists.txt`(+1) ,新增测试为未跟踪文件,**与 §4.2 一致**;
  - UT 构建第一次失败:`be/test/CMakeLists.txt` 变更触发 cmake 重新配置,而 `cmake --build` 没带 `STARROCKS_HOME`/`STARROCKS_GCC_HOME` → `CMake Error ... STARROCKS_GCC_HOME is not set`;改为 `export STARROCKS_HOME=/workspace && . ./env.sh && cmake --build ...` 后正常编译(日志容器 `/tmp/b5a-s4-ut-build.log`)。
- 下一步:UT 编完跑 §2.5 过滤器 + `SparkConditionalGateTest`;§4.5 五项撤改;Release 构建后按 §4.6 反汇编自查;c6 A/B 只测 `case_ab`;本机部署 + harness 四组与 11:55 那次逐条对比。
- 需要决定:无
- 已读 notes 到:N17

## 2026-11-16 22:10 已读 N18;恢复 N17 验证,§4 修复在 hpdev 重建中
- 进度:5a 约 98%;当前步骤:N17 第 1–2 步(BE 编译/反汇编)
- 做了:
  - **N18 第 1 条**:打包/压缩已结束(离线包在 `/tmp/sr-seed`、`/tmp/sr-pack`、`/tmp/sr-delta`,不再有打包进程)。后续 **c6 的 A/B 复测和 harness 都只在两边空闲窗口做**:`ab-native.py` 本身检查 c6 的 `vmstat`;harness 运行前我会再加一次本机/hpdev 的 idle 检查(≥90%),打包与测量不并行。
  - **N18 第 2 条**:离线包里的工作树快照**包含未提交的 §4 修复**。`/tmp/sr-pack/README.txt` 与 `MANIFEST.txt` 已写明"HEAD=dff61bc2e80 + 未提交 §4 改动,不是已提交版本",交付时会再口头强调一次。
  - **N17 验证已恢复**(按"1+4"执行):本地 §4 改动已同步到 hpdev 的 port41 工作树(`class ConditionalGate` 与新测试文件都在);发现并修掉一个**时区导致的跳过编译**问题——dev03 用 CST、hpdev 用 UTC,`rsync -a` 保留 mtime 会让同步来的文件比构建产物"更旧",`make/ninja` 直接判定 up-to-date;`hpd.sh sync` 已改成 `--no-times`,并已 `touch` 这 6 个文件重编。
  - notes 轮询已恢复(cron `dbf23732`,5 分钟一次,24 小时后自删)。
- 下一步:§4 Release 构建完成 → 反汇编自查 → §2.5 过滤器 + `SparkConditionalGateTest` → §4.5 五项撤改 → c6 `--dry-run` 部署 + 仅 `case_ab` 的 A/B → ≤2% 则追加提交。
- 需要决定:无
- 已读 notes 到:N18

## 2026-11-16 22:21 已读 N19;A/B 公平性选方案 2(对照版在 hpdev 重建)
- 进度:5a 约 93%;当前步骤:N17 §4 验证(UT 构建中)+ N19 的 A/B 公平性准备
- 做了:
  - **选 N19 方案 2**:两份制品都在 hpdev 上构建,消除构建环境差异。做法:以 `dff61bc2e80`(=5a 不含 §4)的文件为准,把 4 个源文件(`case_expr.cpp`、`compound_predicate.cpp`、`condition_expr.cpp`、`spark_dialect_hooks.h`)+ `be/test/CMakeLists.txt` 从 git HEAD 取出,按 N15 的方式把 6 处原生门控写成 `if (false && ...)`,已发送到 hpdev `/tmp/control-files`,稍后在 hpdev 的独立拷贝 `/tmp/b5a-control-hp` 里构建(与 §4 版同一镜像、同一 `build.sh --be -j 96 --without-base-ext`? 参数完全一致:`--be -j 96 --without-java-ext`,CMAKE_BUILD_TYPE=Release)。
  - 环境记录(提交前会连同两份制品 sha 一起贴出):
    - 构建主机:**hpdev(gpu-a10-node01)**,两份都是;
    - 镜像:`starrocks/dev-env-ubuntu:4.1.7`,本地加载后 image id `b81a24e68c3d`(docker save 源自本地 `e19937054657`);
    - `CMAKE_BUILD_TYPE=Release`,`PARALLEL=96`,`BUILD_JAVA_EXT=OFF`;
    - §4 版制品:`output/be/lib/starrocks_be`(529452808 字节,hpdev 22:14 构建);对照版待建。
  - c6 部署时会使用与 A/B **同一份**候选制品(sha 一致),源码仍以 port41 工作树为准,hpdev 只做构建,不改源码。
- 下一步:等 BE UT 构建/过滤器跑完 → 在 hpdev 构建对照版 → c6 A/B 仅 `case_ab` → 14 格复核。
- 需要决定:无
- 已读 notes 到:N19

## 2026-11-16 23:02 §4 A/B 在 hpdev 完成(ABBA 顺序):candidate −1.98%,通过
- 进度:5a 约 96%;当前步骤:N17 的 A/B 判定(已通过),剩 UT/撤改与提交
- 做了:
  - 按人的要求:**不再使用 c6、不从 hpdev 复制大文件**,A/B 全部在 hpdev 本机(`ab-native-local.py`,直接替换 `output/be/lib/starrocks_be` 并重启 `hpdev-be` 容器)。
  - **第一次(固定对照→候选顺序)**:control 39.06 / 38.74 / 40.21, candidate 39.74 / 42.04 / 43.32 → 中位数的中位数 39.056 vs 42.042(+7.65%)。但候选三轮单调上升,判定为**顺序+时间漂移**造成的系统偏差。
  - **第二次(ABBA 顺序:control,candidate,candidate,control,control,candidate)**:
    | 部署 | 标签 | case_ab 中位数(ms) |
    |---|---|---|
    | 1 | control | 40.17 |
    | 2 | candidate | 39.16 |
    | 3 | candidate | 40.24 |
    | 4 | control | 40.70 |
    | 5 | control | 38.71 |
    | 6 | candidate | 39.38 |
    → 三次中位数的中位数:**control 40.175,candidate 39.378,−1.98%**,满足 N15/N17 的"≤2%"判据。
  - 期间窗口 idle:100.0 / 99.9 / 100.0 / 100.0 / 100.0 / 100.0。
  - 环境:两份制品都在 hpdev 构建,同一镜像 `4.1.7`(id `b81a24e68c3d`)、同 `build.sh --be --without-java-ext`、`CMAKE_BUILD_TYPE=Release`;对照 sha `ab4cf2c1…`(527,047,688 字节),候选 sha `7529195973…`(529,452,808 字节)。
- 下一步:hpdev 上(无 ccache)重建 UT → 跑 §2.5 过滤器 + `SparkConditionalGateTest` → §4.5 五项撤改 → 追加提交。
- 需要决定:无
- 已读 notes 到:N19

## 2026-11-16 23:45 已读 N20/N21/N22;按审计报告 §7 继续
- 进度:5a 约 97%;当前步骤:N22 §7 第 1 步(hpdev 编 UT)
- 做了:
  - 读 N20(提交前 5 项都不能少;c6 确认已按人的新指示取消)、N21(审计中不要提交)、N22(审计结论:5 个重点无代码缺陷,§4 实现未动,A/B −1.98% 仍有效;只加了 1 条特征用例,`SparkConditionalGateTest` 现 5 条)。
  - 发现上一轮 UT 构建在链接 `compaction_task_test` 时失败:`aggregate_resolver_sumcount.cpp.o: not an ELF file`。查明原因是**构建目录里有 3 个 0 字节的 .o**(之前被中断的编译残留,mtime 比源文件新,make 认为已是最新):`aggregate_resolver_sumcount.cpp.o`、`local_tablets_channel.cpp.o`、`starrocks_metrics.cpp.o`。不是 ccache 污染。
  - 已 `--no-times` 同步(含审计改过的 `spark_conditional_gate_test.cpp`),只构建主测试目标 `starrocks_test`(不编 `compaction_task_test` 这类无关目标),`CCACHE_DISABLE=1`,`-j 96`,日志 hpdev `/tmp/b5a-ut2.log`。
- 下一步:跑 §2.5 过滤器 + `SparkConditionalGateTest` 5/5 + 20 轮乱序 → 撤改(报告 §1.4 三项 + hooks §4.5 五项)→ 反汇编自查 → 提交 §4 → 提交 run.py(补 normalize_error 测试)→ 写"完成"。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-17 00:06 harness 四组在 hpdev 全 PASS(§4 候选 BE);UT 链接遇到 lld 解压问题
- 进度:5a 约 97%;当前步骤:N22 §7 第 1-2 步(UT 构建受阻,harness 已完成)
- 做了:
  - **harness 四组 PASS**(N20 的"本机部署后的 harness 四组"):hpdev-be 正在跑 §4 候选 BE(sha `7529195973…`),3.5/ansi=false、3.5/ansi=true、4.2/ansi=false、4.2/ansi=true 依次 `RESULT: PASS`(23:51:56–23:58 完成,每组约 90 秒)。
  - **UT 构建仍在收尾**:上一轮删除 3 个 0 字节 .o 后重新编译完成,但链接报 `ld.lld: error: CMakeFiles/starrocks_test_objs.dir/agent/agent_task_test.cpp.o:(.debug_loc): uncompress failed: zlib error: Z_DATA_ERROR`,make rc=2。
  - 排查结论:**对象文件本身没有损坏**。该 .o 的 7 个 SHF_COMPRESSED 段(`.debug_info/.debug_abbrev/.debug_loc/.debug_aranges/.debug_ranges/.debug_line/.debug_str`)用 Python zlib 全部解压成功且长度与 Chdr 的 `ch_size` 完全一致(.debug_loc 47090→919517),`objcopy --decompress-debug-sections` 也成功。单目标链接(`ld.lld -o ... --compress-debug-sections=zlib 该.o`)成功;`-Wl,--threads=1` 重跑整个链接仍失败 → 不是并发竞态,而是该 lld(Ubuntu LLD 14.0.0)在整链接时对这个输入段的解压失败。
  - 采取的绕行:对被 lld 点名的 .o 就地执行 `objcopy --decompress-debug-sections`(只影响调试信息,不影响代码/符号),然后重链;循环直到链接通过。脚本 hpdev `/tmp/red/fixlink.sh`,日志 `/tmp/red/fixlink.log`。
  - 影响面:只涉及 UT 构建树;BE 发布构建(`output/be/lib/starrocks_be`)链接成功,说明其上没有这类坏段(错误是硬失败,链接通过即说明输入段可解压)。
- 下一步:链接通过 → 跑绿测(§2.5 过滤 + gate 5/5 + 20 轮乱序)→ 8 项撤改 → 提交。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-17 00:14 UT 链接问题定位并绕过(不是 ccache 损坏);SparkConditionalGateTest 5/5 绿
- 进度:5a 约 98%;当前步骤:N22 §7 第 2 步(green 三组在跑)
- 做了:
  - **纠正 00:06 的判断**:对象文件确实没有损坏,但也不是 lld 的 zlib 解压 bug。真正的错误是**测试二进制的调试信息超过 4GB 地址范围**:把输出调试压缩关掉(`-gz=none`)重链,llvm 报的是真实错误 `relocation R_X86_64_32 out of range: 4794358841 is not in [0, 4294967295]`,`(.debug_info+…)` 在 `libabsl_statusor.a`、`libgmock.a`、`librdkafka.a` 上都有。lld 14 在有 `-gz=zlib` 输出压缩时,先把重定位写进压缩段、再解压失败,于是报成 `uncompress failed: zlib error: Z_DATA_ERROR`,误导了排查方向。这也解释了为什么同一个 thirdparty 库在 BE 发布构建里链接正常(没有 `--whole-archive`,不展开这些成员)。
  - 绕过:**UT 二进制链接加 `-Wl,--strip-debug`**(只去掉调试信息,不影响功能),链接一次通过,`starrocks_test` 609,034,208 字节。已把该选项写进 `be/ut_build_Release/test/CMakeFiles/starrocks_test.dir/link.txt`(构建目录,不入库),后续 `make starrocks_test` 直接可用。
  - 之前那轮 bulk `objcopy --decompress-debug-sections`(全树 2108 个 .o)保留着,无副作用;删掉的 3 个 0 字节 .o 已重编。
  - 运行方式:`/tmp/red/runut.sh`(容器内,复刻 run-be-ut.sh 的环境:`be_test.conf` 的 export、`UDF_RUNTIME_DIR`/`LOG_DIR`、`LD_LIBRARY_PATH` 含 jemalloc/lib64/llvm/各 .so 目录、JDK lib/server)。
  - **`SparkConditionalGateTest*`:5/5 PASSED**(00:08,含审计新加的 `preparedNodeOpensOnTheFormerGateChildrenOnly`)。
  - green 三组正在跑:§2.5 过滤器(12 组通配)、gate 5 条、7 个套件 ×20 轮乱序。
- 下一步:green 结果 → 8 项撤改(报告 §1.4 三项 + hooks §4.5 五项)→ 提交 §4 → 提交 run.py → 写"完成"。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-17 00:40 撤改取证进行中:item2 已红;驱动的补丁/还原逻辑修正后重跑
- 进度:5a 约 98%;当前步骤:N22 §7 第 3 步(8 项撤改)
- 做了:
  - **item2(hooks §4.5 第 2 项:CASE 的 prepare 不写门控)已取红**:`preparedNativeNodeDoesNotQueryItsChildrenPerChunk` FAILED,`spark_conditional_gate_test.cpp:286` 断言 `after_prepare=5 != total_calls=8`(两种 CASE 每个 chunk 又去问子节点)。
  - 第一版 exe 驱动有两个问题:①item1 的补丁把 `condition_expr.cpp` 当成只有 2 个门控点,实际有 3 个(IFNULL/IF/COALESCE),断言失败;②变体之间的还原没有生效,item3 读到 item2 改过的文件(`_spark_gate.set(...)` 找不到)。第二版驱动重写了每一步:还原后 `cmp` 断言四份文件与快照逐字节相同、打过补丁后断言目标文件确实变了、跑完再断言还原干净;不一致就直接 ABORT,不再带着不确定状态编译。
  - 重跑前先做一次清理:停掉驱动与被杀构建留下的容器、还原源码、删除比 `.red-marker` 新的 .o(被杀构建的残留),再全量重编三个受影响的 TU。
  - 说明:UT 构建里 "触碰即重编" 是按 mtime 判断的,所以驱动只 `touch` 上一次和这一次真正改过的文件,避免每次都重编 `case_expr.cpp`(单次约 10-15 分钟)。
- 下一步:剩余 6 项(item3/item4/item5/a1/a2/a3)加补跑的 item1 → 全部红 → 提交。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-17 00:42 找到"还原不生效"的真正原因:`config.sh` 覆盖了 `$SRC`
- 进度:5a 约 98%;当前步骤:撤改驱动修好后重跑
- 做了什么:
  - 驱动脚本里我先设 `SRC=<worktree>/be/src/exprs`,再 `source hpdev-scripts/config.sh`,而 config.sh 第一行就是 `SRC=${HPD_SRC:-…/port41}`——**把 SRC 覆盖成 worktree 根目录**。于是 `cp -a base/<f> $SRC/<f>` 实际是把四份源码拷到了 port41 根目录(留下 4 个垃圾文件),`cmp` 比较的也是根目录里的副本,所以"还原成功"和"补丁没有变化"都是假的;真正的 `be/src/exprs` 一直留着上一个变体的补丁。
  - 已把驱动里的变量改名为 `EXPRS`,并在每步之后断言(还原后逐字节等于快照、打补丁后目标文件确实变化、跑完再还原并断言)。
  - 清理:删掉 port41 根目录下 4 个误拷贝文件,把 `be/src/exprs` 四份源码还原并 `touch`,重编三个 TU 后再跑剩余变体。
  - 影响评估:**item2 的取红结果仍然有效**——补丁走的是 `apply.py` 里写死的 exprs 路径,item2 的构建确实编译了打过补丁的 `case_expr.cpp`,失败点 `spark_conditional_gate_test.cpp:286`(`after_prepare=5 != total_calls=8`)符合预期。其余变体在修好之前没有产出证据。
- 下一步:重编完成后 item3/item4/item5/a1/a2/a3/item1 依次取红。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-17 01:00 已读 N23:补证两项,green 三组时间点已确认在驱动接手之前
- 进度:5a 约 98%;当前步骤:撤改取证(item3 起)
- 补证 1(green 三组的通过数 + 日志路径,hpdev 上):
  - §2.5 过滤器:**407 tests / 32 suites PASSED**,`/tmp/red/logs/green-sec25.log`;
  - `SparkConditionalGateTest`:5/5 PASSED,`/tmp/red/logs/green-gate.log`;
  - 7 套件 ×20 轮乱序:**121 tests PASSED × 20 轮**,`/tmp/red/logs/green-repeat.log`。
  - 时间点(hpdev UTC):sec25 16:08:34、gate 16:08:35、repeat 16:08:36–16:08:41;撤改驱动第一次打补丁是 16:09:49 → **green 三组跑在驱动接触源码之前**,按 N23 不用重跑 20 轮乱序。
- 补证 2(撤改全部做完后执行,顺序照 N23):
  1. `sha256sum` 比对四份源码与审计交付快照(`/tmp/red/base`,建立于 23:44,内容 = 审计交付的工作树);
  2. 还原后重编,再跑 gate 5/5 和 §2.5 过滤器;
  3. 两者都过了才提交 §4。
- 下一步:等 item3…item1 取红完 → 补证 2 → 提交。
- 需要决定:无
- 已读 notes 到:N23

## 2026-11-17 01:30 撤改已取红 4 项(item2/item3/item4/item5),剩 a1/a2/a3/item1
- 进度:5a 约 99%;当前步骤:N22 §7 第 3 步收尾
- 取红记录(全部 `--gtest_filter` 单条,源码改一处、跑完还原并断言四份文件逐字节等于快照):
  | 变体 | 改了什么 | 结果 |
  |---|---|---|
  | item2(hooks §4.5-2) | CASE 的 `prepare()` 删掉 `_spark_gate.set(...)` | `preparedNativeNodeDoesNotQueryItsChildrenPerChunk` FAILED,`…test.cpp:286` `after_prepare=5 != total_calls=8` |
  | item3(hooks §4.5-3) | CASE 的 `prepare()` 写成 `_spark_gate.set(false)` | `preparedRaisingNodeKeepsTheEagerFirstPath` FAILED,`…:317` eager 计数 `0 != 3`(两种 CASE) |
  | item4(hooks §4.5-4) | `ConditionalGate::resolve()` 不保存 `set(open)` | `unpreparedNativeNodeDecidesItsGateOnTheFirstChunk` FAILED,`…:301` 首个 chunk 后调用数继续 `1→3` 增长 |
  | item5(hooks §4.5-5) | 拷贝构造复制状态 | `gateStartsUnknownAndKeepsTheDecidedValue` FAILED,`…:270` |
- a1(hooks §4.5-1)第一次因我 `replace_nth` 的断言写错(`split` 后两处应为 3 段)ABORT,已修正为按出现位置替换;a1/a2/a3/item1 正在依次跑。
- 下一步:a1/a2/a3/item1 取红 → N23 补证 2(sha256 比对 + 还原后重编 + 重跑 gate/§2.5)→ 提交 §4 → 提交 run.py → 写"完成"。
- 需要决定:无
- 已读 notes 到:N23

## 2026-11-17 02:22 完成
- 进度:**5a 100%**;§4 修复已提交,run.py 已单独作为 Tool 提交;没有 push。
- 提交(N22 §7 第 5 步的顺序:先 §4,再 run.py):
  - `d5ca6741aeb [Refactor] Decide the Spark hooks of the native expression nodes once at prepare time` —— 4 个源文件 + `be/test/CMakeLists.txt` + 新文件 `be/test/exprs/spark_conditional_gate_test.cpp`(340 行,5 条用例);
  - `1a7470c1fb9 [Tool] Normalize the backend id and executor host in the diff harness errors` —— `run.py`(+7)+ `test_allowlist.py`(+33,用抓到的真实原文 `BE:10128` 与 `dev03.ws.com executor driver` 做样本),`python3 -m unittest test_allowlist` 38/38 OK。
  - 5a 全部提交:2507953ccfb、104656babc1、3e2e180e8ee、8b5669f230f、a8334bbaece、dff61bc2e80、d5ca6741aeb、1a7470c1fb9。

### N23 补证 2(顺序照要求)
1. **四份源码 sha256 与审计交付快照逐一比对,全部 MATCH**(也与本机 worktree 相同):
   | 文件 | sha256 |
   |---|---|
   | case_expr.cpp | `838f687c8cb236d27bff161957bdcb985b61399e8bacad2bfa0eef14179bb515` |
   | compound_predicate.cpp | `82092edaeaabc9c719520b19f4d8956457c32f44b945b58c416b10e94933c56e` |
   | condition_expr.cpp | `e78ce6ef08a4134a9fd90c8f055c4ec760259ab068e18b3d71efd38f2215a5b1` |
   | spark_dialect_hooks.h | `64c32416fcbfd5db339c09db444cf5d34608bf83b5061c27128b64456c1d9562` |
2. **在还原后的源码上重编**(`make starrocks_test -j 96`,CCACHE_DISABLE=1)rc=0;再跑:`SparkConditionalGateTest*` **5/5 PASSED**、§2.5 过滤器 **407 tests PASSED**(hpdev `/tmp/red/verify.log`、`/tmp/red/logs/verify-{build,gate,sec25}.log`)。
3. 两项都过之后才提交 §4。

### green 三组(补证 1,撤改驱动第一次改源码之前跑的,hpdev UTC 16:08:34–16:08:41)
- §2.5 过滤器:**407 tests / 32 suites PASSED** —— `/tmp/red/logs/green-sec25.log`;
- `SparkConditionalGateTest`:**5/5 PASSED** —— `/tmp/red/logs/green-gate.log`;
- 7 套件 ×20 轮 `--gtest_repeat=20 --gtest_shuffle`:**121 tests PASSED ×20** —— `/tmp/red/logs/green-repeat.log`。

### §4.5 + 报告 §1.4 的 8 项撤改(逐项改一处、跑单条 gtest、还原后断言四份源码逐字节回快照)
| 变体 | 改动 | 结果 |
|---|---|---|
| item1(hooks §4.5-1) | 6 个节点的 `evaluate_checked` 恢复成每 chunk 现算门控 | `preparedNative…` + `unprepared…` FAILED,`…test.cpp:286` |
| item2(hooks §4.5-2) | CASE `prepare()` 不写门控 | `preparedNative…` FAILED,`:286` `after_prepare=5 != total_calls=8` |
| item3(hooks §4.5-3) | CASE `prepare()` 写 `set(false)` | `preparedRaising…` FAILED,`:317` eager `0 != 3` |
| item4(hooks §4.5-4) | `resolve()` 不保存结果 | `unprepared…` FAILED,`:301` 调用数 `1→3` |
| item5(hooks §4.5-5) | 拷贝构造复制状态 | `gateStarts…` FAILED,`:270` |
| a1(报告 §1.4-1) | AND 门控换成 `children_may_raise(*this, 0)` | `preparedNodeOpens…` FAILED,`:335` |
| a2(报告 §1.4-2) | COALESCE 门控换成第一个子节点 | 同上,`:335` |
| a3(报告 §1.4-3) | CASE 门控换成 `children_may_raise(*this, 1)` | 同上,`:335`,两处断言 |

### 反汇编自查(hpdev §4 候选二进制 sha `7529195973…`)
- `nm -S -C`:`_evaluate_spark` 是独立符号(0x1a9),`evaluate_checked` **0x4e 字节**(对照 0x36);
- `evaluate_checked` 里只有 `movzbl 0x577(%rsi)` + `test/jne` 跳到 `_evaluate_spark`,以及原有的 `has_case_expr` 分支;没有遍历子节点、没有 `may_raise_error()` 调用、没有间接调用。

### A/B(N15/N17,hpdev 本机,ABBA 顺序,只测 `case_ab`)
- control 三次中位数的中位数 **40.175 ms**,candidate **39.378 ms**,**−1.98%**,窗口 idle 100.0/99.9/100.0/100.0/100.0/100.0 → 通过(≤2%)。数据 `/tmp/hpdev-ab-s4-abba.json`。
- 环境:两份制品都在 hpdev 构建,镜像 `starrocks/dev-env-ubuntu:4.1.7`(image id `b81a24e68c3d`),`CMAKE_BUILD_TYPE=Release`,`PARALLEL=96`,`--without-java-ext`;对照 sha `ab4cf2c1…`(527,047,688 B),候选 sha `7529195973…`(529,452,808 B)。

### harness 四组(N20,N22 后按要求在 hpdev 本机跑,§4 候选 BE 在跑)
- 3.5/ansi=false、3.5/ansi=true、4.2/ansi=false、4.2/ansi=true 全部 `RESULT: PASS`,954 探针,与 5a 基线一致;`results/summary*.md`(hpdev,23:48–23:53)。

### 本批遗留/后续(照 N22 §6 的决定)
1. 尾部合取项可能吞掉报错(规则 4):照现状,写进 5b 的 `docs/en` 边界,和 NULL 守卫那条放一起;
2. Hive 分区列上的报错项:登记 phase2-later;
3. DeltaLake 的 EXPLAIN 显示不改;
4. 共享节点/列表去重(`visitedNodes`/`visitedLists`)已达预期,N13 的 `visitedNodes` 移除登记到 phase2-later(不变)。

### 环境踩坑(留给后续批次)
- UT 二进制链接:调试信息超 4GB 时 `R_X86_64_32` 重定位溢出,lld 14 把它报成 `uncompress failed: zlib error: Z_DATA_ERROR`;UT 链接用 `-Wl,--strip-debug`(已写进 `be/ut_build_Release/test/CMakeFiles/starrocks_test.dir/link.txt`,构建目录不入库)。
- hpdev 侧脚本:先设自己的 `SRC=`,再 `source hpdev-scripts/config.sh`,会被 config.sh 的 `SRC=` 覆盖(已改用 `EXPRS=`)。
- 构建目录里 0 字节的 .o 会让 make 以为是最新(已删除重编)。

- 需要决定:无
- 已读 notes 到:N23

## 2026-11-17 02:47 已读 N24:R1-1 待审计代理交付;本机表 BAD 的原因已查明(只读排查,未改动)
- 进度:5a 100% + 整改 r1 待开工(0%);当前步骤:N24 第 1 项之前的等待期
- 状态:**BE 源码一行未动**,等 `audit-b5a-r1-pushdown.md` 交付后按 N24 的 8 步做。
- 环境排查结论(只读,未删除/未重启):
  - 现象:本机 `spark_t3_perf.big`/`.t` 的所有副本 `BAD`,查询报 `no queryable replica found in tablet: 120590`;BE 的 `/api/meta/header/120590` 返回 `no tablet exist`;FE `show tablets` 里这些 tablet 仍是 `NORMAL`、`DataSize 0B`、`VersionCount -1`。
  - 根因:**BE 的存储根目录被换掉了**。`be/log/be.INFO` 显示:
    - 11-15 17:13 启动:`loaded tablet: 13187, path: /tmp/sr41-be-storage`;
    - **11-16 09:49:57 启动:`loaded tablet: 44, path: /home/app/workspaces/starrocks/sr-worktrees/port41/output/be/storage`** —— 只有 44 个,是 11-16 09:50 之后新建的表(如 `spark_diff.schema_*` 11:52、`zz_tmp.r5a` 11-17 02:38)。
  - 原因:`output/be/conf/be.conf` 里**没有 `storage_root_path` 这一行**(只有 sys_log_level/端口),BE 于是用了默认的 `${STARROCKS_HOME}/storage`。和历史 13,187 个 tablet 所在的 `/tmp/sr41-be-storage`(`data/` 下 1024 个分片目录,数据完好)分家了。这和之前 `build.sh --fe` 覆盖 `output/fe/conf/fe.conf` 丢掉 `meta_dir` 是同一类事故。
  - 数据没丢:`/tmp/sr41-be-storage` 完好;新老两套存储各有各的 tablet(FE 元数据一致,只是 BE 只报告了其中一套)。
  - 修复方案(待批准,未执行):在 `output/be/conf/be.conf` 里加回 `storage_root_path`,两种选法:
    1. **单路径** `/tmp/sr41-be-storage` → 老表全部恢复,`spark_diff.schema_*` 与 `zz_tmp.r5a` 需要重建(harness 自己会建表,r5a 一条建表语句);
    2. **双路径** `/tmp/sr41-be-storage;/home/.../output/be/storage` → 两套 tablet 都能加载,无重建,但新表会随机落到其中一个路径。
    我建议方案 1(简单、符合原来布局),需要你点头后再改 conf 并重启 BE。
  - 影响面:`zz_tmp.r5a` 在当前存储里,读得到,所以 R1-1 的 4 条复现 SQL 不受影响;受影响的是 5b 的内表性能/回归(需要用 `spark_t3_perf`)。
- 下一步:等 `audit-b5a-r1-pushdown.md` → 编译 BE → 新增 UT + §2.5 → 撤改 → "待部署确认" → 本机重部署 → 复现 4 条 SQL → harness 四组 → 提交 `[BugFix] Keep the raising Spark conjuncts out of the storage predicate pushdown` → 写"完成"。
- 需要决定:存储根目录修复选方案 1 还是 2(我建议 1)。
- 已读 notes 到:N24

## 2026-11-17 03:06 已读 N25/N26:整改 r1 开工;Spark 侧期望值已实测(与 R 文件一致)
- 进度:5a 100% + 整改 r1 约 10%;当前步骤:N24 第 1 步(编译)
- 已读 N25/N26 并照办:
  - 存储根目录用方案 1(`storage_root_path=/tmp/sr41-be-storage`),**与 R1-1 的重部署同一次做**,不单独重启 BE;`output/be/storage` 只保留不删;部署后核对 `loaded tablet` ≈13187 且 `spark_t3_perf.big` 可读。
  - 审计交付 `audit-b5a-r1-pushdown.md` 已读:`olap_scan_prepare.cpp`(+4)、`spark_dialect_hooks.h`(+73,`keep_out_of_storage_pushdown` + `StoragePushdownKeepOut`)、新 UT `be/test/exec/spark_scan_pushdown_test.cpp`(15 条)、`be/test/CMakeLists.txt` 1 行、SQL 用例 `test/sql/test_spark_ansi_scan_pushdown/`。
  - 改动范围核对:`git diff 1a7470c1fb9 -- be/src` 只有 `exprs/spark_dialect_hooks.h` 与 `exec/olap_scan_prepare.cpp`(后者 4 行),`be/test` 只有新 UT + CMakeLists 1 行,与交付一致。
- **N26 第 2 条:先在 Spark 3.5.2(JDK17)和 4.2.0(JDK21)上实测 5 条 SQL 的期望值**(临时视图 `(id,a,s)` = (1,0,'x')(2,5,'7')(3,2,'abc')(4,NULL,'9'),`spark.sql.ansi.enabled=true`):
  | SQL | Spark 3.5.2 | Spark 4.2.0 | R 文件期望 |
  |---|---|---|---|
  | `a <> 0 and 10 div a > 1` | 2,3 | 2,3 | 2、3 ✓ |
  | `id <= 3 and a <> 0 and 10 div a > 1` | 2,3 | 2,3 | 2、3 ✓ |
  | `a = 0 or 10 div a > 1` | 1,2,3 | 1,2,3 | 1、2、3 ✓ |
  | `case when a = 0 then false else 10 div a > 1 end` | 2,3 | 2,3 | 2、3 ✓ |
  | `a = 0 and 10 div a > 1` | `DIVIDE_BY_ZERO` | `DIVIDE_BY_ZERO` | 报错 ✓ |
  - N26 第 3 条的低基数字典探针 `s <> 'abc' and cast(s as int) > 1`:两版 Spark 都 **报 `CAST_INVALID_INPUT`**(ANSI 下 `cast('x' as int)` 直接报错),部署后在 SR 上对照,不一致另立缺陷。
- 并行构建:hpdev UT(`make starrocks_test -j 96`,CCACHE_DISABLE=1)已到 94%;本机 Release BE(`sr-port41-be-build`,`build.sh --be -j 28 --without-java-ext`,日志 `/tmp/b5a-r1-be-build.log`)仍在编。
- 下一步:UT 链接完 → 先跑 LEGACY 对照与 ANSI 用例(修复前红/绿由 §3.2 第 1 项同时给出)→ §2.5 + FileReaderTest → 4 项撤改 → 写"待部署确认"。
- 需要决定:无
- 已读 notes 到:N26

## 2026-11-17 03:18 R1-1 修复:UT/§2.5/外表用例全绿;撤改 4 项在跑
- 进度:5a 100% + 整改 r1 约 35%;当前步骤:N24 第 3 步(撤改即失败)
- 编译与测试(hpdev,`make starrocks_test -j 96`,CCACHE_DISABLE=1):
  - 注意:`be/test/CMakeLists.txt` 改动触发 cmake 重配,**把 `link.txt` 里的 `-Wl,--strip-debug` 冲掉了**,链接又报 4GB 调试信息的假 zlib 错误;重新加回后链接通过(已记为已知陷阱)。
  - **新 UT `SparkScanPushdownTest`:13/13 PASSED**(交付文档写"15 条",但正文表格与源码都是 13 条 `TEST_F`,以此为准);
  - **§2.5 过滤器(加 `ChunkPredicateBuilderTest*:ConjunctiveTestFixture*`)441 tests PASSED**(原 407,新增 34);
  - **外表回归 `FileReaderTest`:90/90 PASSED**(必须在 worktree 根目录运行,它按 `./be/test/exec/test_data/...` 取数据;在 test 目录跑会 SIGABRT)。
  - LEGACY 对照 6 条在这轮全绿(N26 第 1 条的"未改代码上对照是绿的")。
- 本机 Release BE 仍在编(`build.sh --be -j 28 --without-java-ext`,头文件改动导致 expr/agg 一系列 TU 重编)。
- 下一步:撤改 4 项(no_hook / always_false / no_early_restore / dtor_empty)→ 写"待部署确认" → 与存储根目录修复一并部署。
- 需要决定:无
- 已读 notes 到:N26

## 2026-11-17 03:40 已读 N27:补 no_hook 的双向证据;完成汇报补 link.txt 踩坑
- 进度:5a 100% + 整改 r1 约 55%;当前步骤:撤改第 3、4 项
- 补证(N27 第 2 条:LEGACY 对照要在"未改的代码"上绿;撤改 `no_hook` 就是未改代码):
  - 该变体把 `olap_scan_prepare.cpp` 的两行钩子注释掉(等价修复前),`SparkScanPushdownTest` 结果 **6 红 / 7 绿**:
    - **红(ANSI 6 条)**:`guardIsPushedDownAndTheMergedRaisingAndIsKeptOut`、`mergedRaisingAndIsInTheNotPushDownConjuncts`、`nestedMergedRaisingAndIsKeptOut`、`singleRaisingItemIsNotAColumnExprPredicate`、`raisingOrIsKeptOut`、`childBuilderWithAKeptOutChildIsNotFullyNormalized`;
    - **绿(LEGACY 6 条对照 + 1 条特征用例)**:`controlTheLegacyMergedAndIsStillPushedDown`、`controlTheLegacyNestedMergedAndIsStillPushedDown`、`controlTheLegacySingleItemIsAColumnExprPredicate`、`controlTheLegacyOrIsStillPushedDown`、`controlTheLegacyChildBuilderIsFullyNormalized`、`keepOutMarksOnlyRaisingConjunctsAndRestoresThem`、`keptOutWithoutColumnExprPredicatesToo`。
  - 即:未改代码上 LEGACY 对照全绿、ANSI 全红,N26 第 1 条与交付 §3.2 第 1 项同时满足。日志 hpdev `/tmp/red/r1logs/no_hook-test.log`。
  - `always_false` 也符合预期:7 红(上述 6 条 + `keepOutMarks…`)、6 绿,`/tmp/red/r1logs/always_false-test.log`。
- N27 第 3 条已记:`be/test/CMakeLists.txt` 变更 → cmake 重配 → `link.txt` 里的 `-Wl,--strip-debug` 被冲掉,链接重新报 4GB 调试信息的假 zlib 错误;这条会写进 5a 完成汇报的"环境踩坑"。
- 下一步:`no_early_restore`、`dtor_empty` 跑完 → 写"待部署确认" → 部署(含存储根目录)。
- 需要决定:无
- 已读 notes 到:N27

## 2026-11-17 04:00 待部署确认
- 进度:5a 100% + 整改 r1 约 70%;当前步骤:N24 第 4 步完成,准备第 5 步(本机重部署)
- 已完成的验证(hpdev,`SparkScanPushdownTest` 13 条):
  | 撤改 | 改动 | 预期 | 实测 |
  |---|---|---|---|
  | `no_hook`(= 修复前) | 注释掉 `olap_scan_prepare.cpp` 的两行钩子 | ANSI 6 红 / LEGACY 6 对照 + 特征用例绿 | **6 红 / 7 绿** ✓ |
  | `always_false` | `keep_out_of_storage_pushdown` 恒 false | 上述 6 红 + `keepOutMarks…` | **7 红 / 6 绿** ✓ |
  | `no_early_restore` | 删 `spark_keep_out.restore();` | `childBuilderWithAKeptOutChild…` 红 | **1 红 / 12 绿** ✓ |
  | `dtor_empty` | 析构不清标记 | `keepOutMarks…` 红 | **1 红 / 12 绿** ✓ |
  - 每项跑完都还原并用 `cmp` 断言源码逐字节回快照;结束时 `be/src/exec/olap_scan_prepare.cpp`、`be/src/exprs/spark_dialect_hooks.h` 的 sha256 与本机 worktree 一致(`103a6d54…`、`5f17dc0c…`)。
  - 正向验证(上一轮):`SparkScanPushdownTest` 13/13、§2.5 过滤器 441、`FileReaderTest` 90/90 全绿。
- 本机 Release BE:已用审计版本源码编译成功(03:25,`output/be/lib/starrocks_be` 529,469,600 字节,`build.sh --be -j 28 --without-java-ext`)。
- 待部署内容(N24 第 5 步 + N25):
  1. 重部署本机 BE(R1-1 修复);
  2. 同一次里写回 `storage_root_path = /tmp/sr41-be-storage`(方案 1),脚本 `drafts-p2/deploy-local-be.sh`(重写 be.conf → 停 BE → 启 BE → 打印 loaded tablet 与后端状态),防止 `build.sh` 再次覆盖;
  3. `output/be/storage` 保留不删;
  4. 部署后核对 `loaded tablet` ≈ 13187、`spark_t3_perf.big` 可读,重建 `zz_tmp.r5a` 并复现 4 条 SQL。
- 需要决定:无
- 已读 notes 到:N27

## 2026-11-17 04:12 已在本机重部署(R1-1 + 存储根目录);4 条复现 SQL 全部与 Spark 一致
- 进度:5a 100% + 整改 r1 约 85%;当前步骤:N24 第 6 步(复现 4 条 SQL)已完成,harness 四组在跑
- 部署(N24 第 5 步 + N25 同一次做):
  - 脚本 `drafts-p2/deploy-local-be.sh`(重写 `output/be/conf/be.conf`,写入 `storage_root_path = /tmp/sr41-be-storage`,停旧 BE → 启新 BE → 打印 loaded tablet/后端状态),`sudo` 执行;
  - 部署的二进制是本机 03:25 编译的 R1-1 版本(529,469,600 字节);
  - `output/be/storage` 保留未删;
  - **loaded tablet 是 58,不是 13187**:11-16 09:50 起 BE 跑在错误存储根上,FE 在这段时间把读不到副本的旧表副本按副本回收删掉了,`/tmp/sr41-be-storage` 现在只剩 58 个 tablet。这 58 个覆盖了 `spark_t3_perf.big`(32 个 tablet,全部 `NORMAL`)和 `.t`:部署后 `select count(*) from spark_t3_perf.big` = **100,000,000**,可读。也就是说数据可用了,但"13187"这个数字按现状对不上(N25 写的预期值,实际以可读性为准)。
- 复现(review 的 4 条 + 2 条补充,Spark 方言 + ANSI,表 `zz_tmp.r5a` 已按 review 的 DDL 重建并重灌 4 行):
  | SQL | 结果 | Spark 3.5.2 / 4.2.0 |
  |---|---|---|
  | `a <> 0 and 10 div a > 1` | **2,3**(修复前 `DIVIDE_BY_ZERO`) | 2,3 ✓ |
  | `id <= 3 and a <> 0 and 10 div a > 1` | 2,3 | 2,3 ✓ |
  | `a = 0 or 10 div a > 1` | 1,2,3 | 1,2,3 ✓ |
  | `case when a = 0 then false else 10 div a > 1 end` | 2,3 | 2,3 ✓ |
  | `a = 0 and 10 div a > 1` | `DIVIDE_BY_ZERO` | `DIVIDE_BY_ZERO` ✓ |
  | 第 1 条 + `enable_column_expr_predicate=false` | 2,3 | 2,3 ✓ |
  | 字典探针 `s <> 'abc' and cast(s as int) > 1` | `CAST_INVALID_INPUT` | `CAST_INVALID_INPUT` ✓ |
- 两点需要人知道:
  1. **profile 里没有 `PushdownPredicates`/`NonPushdownPredicates`**:`ANALYZE PROFILE`(含 `pipeline_profile_level=2`)全文 grep 这两个计数器 0 命中(代码里只有 `olap_chunk_source.cpp`/`olap_scan_node.cpp`/`lake_connector.cpp` 加,但没进这次 FE 合并出来的 profile),N24 第 6 条第 3 项要求的运行期计数拿不到。替代证据:EXPLAIN 里两条合取项分开(`a != 0` 与合并项),行为上只有合并项被留出——修复前的 `DIVIDE_BY_ZERO` 与修复后的 2,3 就是这条路径的差别。
  2. **预先存在的差异(与本修复无关)**:把 q5 写成 `select 'x', group_concat(cast(id as string)) ... where a = 0 and 10 div a > 1` 时 SR 返回空集而不报错;设 `enable_column_expr_predicate=false`(不走本修复的钩子)同样返回空集,说明是"扫描后求值 + 聚合"的既有行为,建议另立缺陷。
  - 另:`test/sql` 的 sql-tester 在本机跑不起来(缺 `nose` 模块),这 5 条 SQL 是我用 mysql 逐条按 T/R 期望手工核对的。
- 下一步:harness 四组(本机 FE/BE)结果 → 提交 `[BugFix] Keep the raising Spark conjuncts out of the storage predicate pushdown` → 写"完成"。
- 需要决定:无
- 已读 notes 到:N27

## 2026-11-17 04:14 完成(整改 r1)
- 进度:**整改 r1 100%**;提交 `86116f0b415 [BugFix] Keep the raising Spark conjuncts out of the storage predicate pushdown`(6 文件 +568):
  - `be/src/exec/olap_scan_prepare.cpp`(+4)、`be/src/exprs/spark_dialect_hooks.h`(+73: `keep_out_of_storage_pushdown` + `StoragePushdownKeepOut`);
  - 新 UT `be/test/exec/spark_scan_pushdown_test.cpp`(378 行,13 条);
  - `be/test/CMakeLists.txt`(+1)、SQL 用例 `test/sql/test_spark_ansi_scan_pushdown/{T,R}`。
- N24 的 8 步逐条结果:
  1. 编译:本机 `build.sh --be -j 28 --without-java-ext` 成功(529,469,600 字节);hpdev `make starrocks_test -j 96` 成功;
  2. 新增 UT **13/13 PASSED**;§2.5 过滤器 **441 tests PASSED**;外表 `FileReaderTest` **90/90 PASSED**;LEGACY 对照 6 条在未改代码上全绿(见 03:40 的双向证据);
  3. 撤改 4 项全部按交付 §3.2 断言失败:`no_hook` 6 红/7 绿、`always_false` 7 红/6 绿、`no_early_restore` 1 红、`dtor_empty` 1 红;每项跑完 `cmp` 断言源码逐字节回快照,结束时两个源文件 sha256 与本机一致;
  4. "待部署确认"已写(04:00);
  5. 本机重部署完成,并与 N25 的存储根目录修复同一次做(`storage_root_path = /tmp/sr41-be-storage`,脚本 `drafts-p2/deploy-local-be.sh`);
  6. 复现 review 的 4 条 SQL + 2 条补充,全部与 Spark 3.5.2/4.2.0 一致(见 04:12);
  7. harness 四组(本机 FE/BE):3.5/false、3.5/true、4.2/false、4.2/true 全部 `RESULT: PASS`,**954 探针**,与 5a 基线一致;
  8. 提交完成。
- 交付文档与实际的三处出入(都已核实):
  1. UT 条数:文档写"15 条",源码与表格是 **13 条**(N27 已确认以 13 为准);
  2. N25 预期 `loaded tablet ≈13187`,实际 **58**:11-16 09:50 起 BE 跑在错误存储根,FE 期间把读不到副本的旧表副本回收了;现存的 58 个覆盖 `spark_t3_perf.big`(32 个 `NORMAL`)和 `.t`,`count(*) from big` = 100,000,000,可用;
  3. N24 第 6 条第 3 项要求的 `PushdownPredicates`/`NonPushdownPredicates` 在 `ANALYZE PROFILE`(含 `pipeline_profile_level=2`)里 **0 命中**,拿不到;替代证据是 EXPLAIN 结构 + 修复前后行为差异。
- 另记两条(与本修复无关):
  - q5 换成 `group_concat(...)` 聚合形式时 SR 返回空集而不报错;`enable_column_expr_predicate=false` 时同样,属既有行为,建议另立缺陷;
  - `test/sql` 的 sql-tester 本机缺 `nose` 跑不起来,5 条 SQL 按 T/R 期望用 mysql 手工核对。
- **5a "环境踩坑"补充(N27 第 3 条)**:`be/test/CMakeLists.txt` 变更会让 cmake 重配并重写 `test/CMakeFiles/starrocks_test.dir/link.txt`,把手工加进去的 `-Wl,--strip-debug` 冲掉,链接随即又报 4GB 调试信息的假 `uncompress failed: zlib error: Z_DATA_ERROR`。改测试列表后要重新补这一项(或用 `deploy-local-be.sh` 同类的脚本固化)。
- 需要决定:无
- 已读 notes 到:N27
