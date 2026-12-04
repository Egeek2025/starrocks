# 第 3+4 批"反复失败的测试"审查(审计交付 3)

范围:实施者会话 `07b0d41c-...jsonl`(33633 行)里第 3+4 批的全部 BE gtest 与 FE surefire 运行(会话时间 2026-11-13 03:00Z 起,对应 progress-b3 的 `11:02 第 3 批开工`),外加需求负责人点名的几条第 1 期/第 2 批用例。工作树 `sr-worktrees/port41`,基线 `216ff3f5205`。
改文件前已核对:工作树里没有 `TEMPORARY`/`RED EVIDENCE`/`MUTATION`/`FAULT INJECTION` 标记;会话最后一条(#33630)写明红补丁已全部按备份还原并逐文件 `cmp` 通过。progress-b3 里还没有"已恢复，暂停，等审计交付 3"这一条,但源码已是干净状态,所以本次只改了下面一处测试文件。

## 0. 结论

- 点名列表里的次数是**会话里出现这个名字的次数**,不是失败次数。名字反复出现，主要是因为红证据、撤改证明、故障注入、`-Dtest=` 列表、进度汇报和审计文档都会写到它。按每次运行的结果逐条核对后，在正常代码上(不是临时还原或注入期间)**同一条用例在连续两次运行里都失败的只有 3 条**,都已在当天修好，之后没有再失败:
  - FE `SparkAnsiArithmeticRewriteTest.testDecimalCastIsRoutedToSparkCastDecimal`:两次连续全量运行失败，两次原因不同;
  - BE `SparkAnsiCastIntegralTest.fromBigint`:一次绿跑加一次复跑，同一原因;
  - BE `SparkSelectiveEvalTest.simpleCaseNullOperandUsesElse`:同上。
- 最近一次正常运行：BE 159/159(审计 2,14:54Z);FE Spark 套件 567/567(审计 1,04:35Z)。审计 2 之后 FE 还没有跑过绿，点名的 FE 用例(`SparkConstantFoldingTest#*`、`#testDefaultDialectPivotKeepsOnlyTheMeasure`、`#testDefaultDialectArrayAccessKeepsItsHash`、`#testDecimalArithmeticResultTypeFollowsSparkPrecisionAdjustment`、`#testEmptyInPredicateClassIsOnlyForTheEmptyListItself`、`#testFeRaisingFunctionListMatchesBackend`)最近一次出现都是审计 2 的取红(15:14Z,10/10 按预期失败)。
- **真正的问题是覆盖缺口，不是不稳定**:第 3+4 批的 BE 门禁过滤器一直只有 `SparkAnsi*:SparkSelectiveEval*:SparkSumAggregateTest.*:SparkAvg*`(后来加了 `SparkSplitPartTest.*`)。点名的第 1 期用例所在的 suite(`SparkStringFunctionsTest`、`SparkSplitTest`、`SparkDateFunctionsTest`、`AggregateTest`、`SparkPmodTest`),以及本批改过的原生文件(`case_expr.cpp`、`condition_expr.cpp`、`compound_predicate.cpp`、`array_element_expr.cpp`、`expr.cpp`、`math_functions.cpp`)对应的原生 suite,**本批一次都没跑过**。其中 `spark_string_functions_test.cpp` 本批还改了断言(`expect_ansi_error` 改成找 `[CAST_INVALID_INPUT]`),改完没有运行过。这些 suite 是 N38 点名、却在本批"看不到结果"的那一组。第 3 节把它们加进过滤器。

## 1. 逐条核对

"次数"列:前一个数是会话里出现名字的次数(需求负责人的统计口径),括号里是正常代码上实际失败的运行次数。

### 1.1 本批正常代码上反复失败的(已修，本次再加一处防护)

| 用例 | 次数 | 上下文 | 根因 | 处理 |
|---|---|---|---|---|
| FE `SparkAnsiArithmeticRewriteTest.testDecimalCastIsRoutedToSparkCastDecimal` | 2(真实失败 2) | 12:29Z 全量 554 条，1 F + 2 E;13:06Z 全量 554 条，1 F。两次都是绿跑 | 第一次是**测试期望写错**:`123.45` 在 Spark 方言里是 DECIMAL(5,2) 字面量，测试期望源类型是 DOUBLE(progress-b3 20:35)。第二次是**测试内会话状态泄漏**:上面的 `for (mode : {ANSI, LEGACY})` 循环最后把会话设成 LEGACY,下面的 `assertPlanShowsEvalMode(..., ANSI)` 默认沿用了这个设置(progress-b3 21:07)。两次都已在测试里修掉 | 第二个原因不只出现在这一条用例:`assertPlanShowsEvalMode(sql, fn, mode)` 本身不设会话，结果对不对取决于调用方之前有没有设对模式。`testDecimalPlusIntegralPromotesTheIntegralSide`(541/545 行)、`testImplicitStringToDoubleConversionUsesTheSparkFunction` 现在也是靠前一句 `output(sql, ansi)` 的副作用碰巧设对。**本次改动**:helper 先断言 `mode` 只能是 ANSI 或 LEGACY,再按 `mode` 设置会话(`SparkAnsiArithmeticRewriteTest.java:142-152`)。期望值没有改，断言也没有放宽;所有调用方传的都是 ANSI/LEGACY(13 处，已逐一核对),结果不变 |
| BE `SparkAnsiCastIntegralTest.fromBigint` / `fromDecimal` | 9 / 6(真实失败 2 / 1) | 08:54Z 绿跑 85 条中 81 条通过，复跑只剩 `fromBigint` 失败 | **实现缺陷**:`cast_integral` 只在 ANSI 下计算 overflow,TRY 拿不到溢出标志，回绕成 44,而不是 NULL。修复是把溢出判定和模式解耦，并补了 DOUBLE/FLOAT 源的 TRY 断言(progress-b3 15:40 一节)。09:10Z 起 85/85,之后 143/159 次运行都绿 | 不用再改。复跑之所以仍红，是两个代理在同一时段改同一组测试，复跑用的二进制还没包含修复，属于流程原因 |
| BE `SparkSelectiveEvalTest.simpleCaseNullOperandUsesElse` / `simpleCaseResultNullability` | 12 / 9(真实失败 2 / 1) | 同上 | **测试替身不符合真实表达式的约定**:`MockConstVectorizedExpr` 无论 chunk 有多少行，都返回 1 行的 ConstColumn;真实的 `VectorizedLiteral::evaluate_checked` 会 `resize(chunk->num_rows())`(`literal.cpp:166-172`)。eager 简单 CASE 用 `when_columns[0]->size()` 当行数，所以结果只有 1 行。测试已把 WHEN 改成逐行列(`spark_selective_eval_test.cpp:1258-1260`、`1318-1320` 的注释写了原因)。改的是输入方式，期望值没有变 | 不用再改。同一文件里还有 4 条简单 CASE 用例的第一个 WHEN 也是这个 mock(`simpleCaseSkipsElseOnClaimedRows`、`simpleCaseRaisesWhenElseIsSelected`、`simpleCaseConstantOperandClaimsEveryRow`、`simpleCaseNoMatchUsesElse`)。它们现在能通过，是因为 eager 那一轮必然报错，转去走 lazy 路径，而 lazy 路径按 `chunk->num_rows()` 计行数。只要将来 eager 那一轮不报错，就会碰到同一个坑;`mock_vectorized_expr.h` 是上游共用文件，不在本次修改范围内，记入第 4 节 |

### 1.2 本批出现很多次，但每次都是预期的红(不是缺陷)

| 用例 | 次数 | 上下文 |
|---|---|---|
| FE `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` | 14(真实失败 0) | 每次出现都是"如果不同步名单就会红"的说明(#27473、#29047、#29260、#31565),或者是 R1/R15 名单一致性的取红(#33214、15:14Z)。会话里没有一次正常运行失败。现在两边名单逐项相同(FE `EVAL_MODE_FUNCTIONS` 32 个、BE `kSparkEvalModeRaisingFunctions` 32 个;`ALWAYS` 两边各 4 个，本次已核对) |
| FE `SparkConstantFoldingTest#testAListOfValidStringConstantsKeepsTheInPredicateInAnsi` 等 R2/R3 用例 | 11 | 全部来自审计 2 的取红(15:08Z 之后的 `-Dtest` 列表与结果)。R3 的两条在人喊停时还没取到红，也**还没跑过绿** |
| FE `SparkVersion42ParserTest#testEmptyInPredicate*`、`SparkQueryExtTest#testDefaultDialectPivotKeepsOnlyTheMeasure`、`SparkAnsiLazyEvaluationTest#testDefaultDialectArrayAccessKeepsItsHash`、`SparkAnsiArithmeticRewriteTest#testDecimalArithmeticResultTypeFollowsSparkPrecisionAdjustment`、`SparkConstantFoldingTest#testStringConstantOnAPartitionColumnFoldsAndPrunes` | 各 2–5 | 都是审计 2 的取红(15:14Z,10/10)。`testEmptyInPredicateUsesTheVersionErrorClass` 在 22:57 本地时间那次也是取红(`/tmp/red-42in.log`)。我静态核对了 `SparkParser.isEmptyInPredicateAt`:SLL 这一轮用 `BailErrorStrategy`,不会回调 listener;LL 这一轮回调时，传进来的 offending token 和 `segment` 里的 token 是同一批对象，所以按对象相同来判断位置是成立的 |
| BE `SparkAnsiDateTest.toDateAndToTimestamp` | 6 | 05:45Z 是第一段取红;14–15Z 是 N15 的取红(错误类从 `CAST_INVALID_INPUT` 改成 `CANNOT_PARSE_TIMESTAMP`,先取红，后转绿 89/89) |
| BE `SparkAnsiArithmeticTest.decimalAddSubtractMultiplyKeepTheIntegerDigitsAbove38` 等审计 2 的 8 条 | 6 | 15:07Z 审计 2 合并取红，8/8 按预期失败，已恢复 |
| BE `SparkAnsiAggregateTest.emptyPartialStateDoesNotPinTheEvalMode`、`windowFrameOverflowRaisesInAnsi`,`SparkSelectiveEvalTest.nestedConditionals*`、`mayRaiseErrorFollowsTheLiteralEvalMode`、`assertTrueIsNot*`、`evaluateOnRows*`、`scatterInto*`,`SparkAnsiArithmeticTest.batchRemainder*` | 1–4 | 都是审计 1 的 F-1/F-9/F-10 等取红(02:23Z–04:16Z),以及 10:17Z 的故障注入(`injected`)。第一次 F-10 还原改错了地方，用例仍然是绿的，后来重做(progress-b3 11:15 一节写明了),这不属于不稳定 |

### 1.3 点名的第 1 期/第 2 批用例(在本批之前)

| 用例 | 次数 | 上下文 | 结论 |
|---|---|---|---|
| BE `SparkDateFunctionsTest.timestampToIntegralNullsAndConstants` | 14(真实失败 1) | 11-12 07:51Z 第一次 Release 构建 gtest 16/20 时失败一次(常量结果长度应按输入行数);11:50Z 是撤改证明 #1(回退 `null_on_overflow`,预期的红) | 修好后已提交，不在本批 diff 里。**本批改了 `spark_date_functions.cpp`(+99 行，三个函数改成接受 2 或 3 个参数，新增 eval_mode),但这个 suite 本批没跑过** |
| BE `SparkSplitTest.nonEmptyRegexUsesTheLimitAsTheNumberOfTokens` / `nullsAndConstantInputs` | 12 / 11(真实失败 1 / 1) | 同一次 16/20;11:54Z 是撤改证明 #2 | 同上，已提交。本批 `spark_string_functions.cpp` 加了 1486 行，但 split 相关代码没有删改(diff 里只有一行 `-`,是错误文本),suite 本批没跑过 |
| BE `AggregateTest.test_spark_collect_set_floating_point` | 12(真实失败 1) | 同一次 16/20(合并路径和直接路径的期望顺序不一致) | 已提交(`072002f2ca9`)。期望顺序就是插入顺序，结果是确定的，不属于不稳定。本批改了 `aggregate_resolver_others.cpp`、`aggregate_factory.hpp`、`aggregate_resolver.hpp`,suite 本批没跑过 |
| BE `SparkStringFunctionsTest.ansiTinyintAndSmallintCheckTheTargetRange` | 4 | 11-11 09:53Z 失败一次(测试共用一张非法值表，误把 128/-129 也当成 SMALLINT 的非法值),09:54Z 改测试后转绿 | 本批把 `expect_ansi_error` 改成找 `[CAST_INVALID_INPUT]`。我核对了 `cast_string_to_narrow_integral_ansi` 和 `malformed_error`,两处都用 `ansi_cast_error` 生成这个前缀，静态看是一致的;**但这个文件改完没有运行过** |
| FE `SparkFunctionAlignmentTest#testPmod`、`SparkDateTimeFormatAlignmentTest#testOneArgUnixTimestampUsesSparkFunction`、`SparkInformationFunctionAlignmentTest#testUserReturnsBareName`、`SparkVersion42ParserTest#testV10StringEscapeMatrix` | 3–14 | 11-11/11-12 第 1 期:先写测试取红，再修实现(`testV10StringEscapeMatrix` 在 14:51Z、15:02Z、15:09Z 连续 3 轮失败，每轮是矩阵里不同的行，修的是 `visitStringLiteral` 的接缝条件),后面的出现都是汇报文字 | 不在本批。FE Spark 全量 567/567 已覆盖 |

### 1.4 FE 会话状态隔离的普查(没有发现需要改的)

`SparkTestBase` 的 `connectContext` 在每个测试类的 `@BeforeAll` 里新建，不同测试类之间不共享。同一个类内：凡是改了 `spark_ansi_enabled`、`spark_version`、`sql_dialect`、`sql_mode`、`enable_dialect_downgrade`、时区的类，要么有 `@AfterEach` 复位，要么用 `try/finally` 复位(31 个类逐一看过)。`spark_version` 默认是 3.5,`spark_ansi_enabled` 默认是 `default`(跟随版本，在 3.5 下等于 false);`SparkTryFunctionVersionTest` 的复位写的是 `false` 而不是 `default`,但它的 TRY 改写跟 ANSI 无关，不影响结果。所以除了 1.1 里那个 helper,没有找到跨用例的状态泄漏。

BE:`spark_conditional_disable_eager_for_test()` 等三个 thread_local 开关，凡是读计数器的用例都在开头复位(已逐一核对),所以 `--gtest_shuffle` 打乱顺序是安全的。`FunctionContextErrorSuppression` 用 RAII 恢复深度。

## 2. 改动文件

| 文件 | 改动 |
|---|---|
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiArithmeticRewriteTest.java` | `assertPlanShowsEvalMode` 先按 `mode` 设置会话，再生成计划，并断言 `mode` 只能是 ANSI 或 LEGACY(第 142-152 行，加注释说明原因)。sha256 改前 `8414a5d5…cce85`,改后 `d6cfec3a…cf44e` |

没有改生产代码。`nullable_aggregate.h`、`function_context.h` 零 diff。BE 文件没有改。

**改之前为什么会红**:helper 只用会话当前的模式生成计划。调用方如果在这之前跑过另一个模式的 `output(...)` 或循环，计划里的 eval_mode 就是上一次的模式，和传进来的期望不一致。13:06Z 那次全量就是这样失败的:`spark_cast_decimal(6: tf, 10, 2, 0)` 期望 1。

## 3. 给实施者的编译与测试指令

先在 progress 写"已恢复，暂停，等审计交付 3"(N38 要求)。本次只改了 FE 测试文件,BE 不用为本次改动重编;但 BE 过滤器要扩大(见下),需要用现在的二进制把新增的 suite 跑一遍。

### 3.1 本次改动的取红与转绿(FE,只跑一个方法)

1. 红:临时做两处还原。一是把 helper 里新加的三行(`Assertions.assertTrue(mode == ...)` 和 `setSparkAnsiEnabled(...)`)删掉;二是把 `testDecimalCastIsRoutedToSparkCastDecimal` 循环里那行 `connectContext.getSessionVariable().setSparkAnsiEnabled(mode == SparkEvalMode.ANSI.code());` 删掉。然后跑 `-Dtest='SparkAnsiArithmeticRewriteTest#testDecimalCastIsRoutedToSparkCastDecimal'`。预期失败:`eval_mode 1 is not visible in the plan line: ... spark_cast_decimal(6: tf, 10, 2, 0)`,也就是 13:06Z 那次的原文。
2. 绿:只把 helper 的三行加回来(循环里那行仍然删着),跑同一个方法，预期通过。这一步证明 helper 自己能顶住状态泄漏。
3. 两处都恢复，用 `sha256sum` 核对文件是 `d6cfec3a…cf44e`。

### 3.2 BE(用现有二进制，加上点名的 suite 和受影响的原生 suite)

```
./run-be-ut.sh -j 32 --gtest_filter='SparkAnsi*:SparkSplitPartTest.*:SparkSelectiveEvalTest.*:SparkSumAggregateTest.*:SparkAvg*:SparkStringFunctionsTest.*:SparkSplitTest.*:SparkDateFunctionsTest.*:SparkDateFunctionsNoStateTest.*:SparkPmodTest.*:SparkDecimalToIntegralTest.*:SparkMathShiftTest.*:SparkCeilFloorTest.*:SparkNumberFormatTest.*:AggregateTest.*:VectorizedCaseExprTest.*:VectorizedConditionExprTest.*:VectorizedCompoundPredicateTest.*:ArrayElementExprTest.*:VecMathFunctionsTest.*'
```

- 先跑一次，确认全绿。新增的这些 suite 本批是第一次跑，有失败就照 1.1 的办法定性(是实现缺陷、测试写错，还是测试替身问题)后回报，**不要放宽断言**。
- 稳定性:在 `starrocks_test` 上直接加 `--gtest_repeat=20 --gtest_shuffle`,同一个过滤器跑一轮(`SparkAnsi*` 这一组 159 条，一次 0.4 秒左右;`AggregateTest` 和原生 suite 更慢一些，20 轮应该在几分钟内跑完)。日志里要贴出 `--gtest_random_seed`,20 轮的失败数必须是 0。

### 3.3 FE

- 全套一次:`-Dtest='com.starrocks.connector.parser.spark.*Test,ExpressionAnalyzerTest,TypeTest'`(和 567 那次口径相同)。
- 稳定性:下面 5 个类，同一条命令重复跑 3 次，每次都加 `-Djunit.jupiter.testmethod.order.default='org.junit.jupiter.api.MethodOrderer$Random'`,打乱方法执行顺序，专门检查同一个类内用例之间的状态泄漏;surefire 会在日志里打印 random seed,贴出来:
  `SparkAnsiArithmeticRewriteTest,SparkConstantFoldingTest,SparkAnsiLazyEvaluationTest,SparkVersion42ParserTest,SparkQueryExtTest`
- R3 的两条还没取到红(`testAListOfValidStringConstantsKeepsTheInPredicateInAnsi`、`testAListWithARaisingItemIsRewrittenIntoABalancedOrTree`)。补取时外面套一层 `timeout 600`:R3a 修之前是分析阶段跑不完，不是断言失败(测试注释说"the first assertion fails",实际上会先超时)。"超时"本身就算红证据，日志里写清楚。
- N35 的受影响子集照原计划跑一次，不用重复。

## 4. 需要决定的事

1. **BE 门禁过滤器扩大(建议同意)**:本批后续的"绿"以 3.2 的过滤器为准，替换审计 2 第 3 节的过滤器。理由：本批改了 `spark_date_functions.cpp`、`spark_string_functions.cpp`、`aggregate_resolver_others.cpp`,还改了 6 个原生表达式文件，对应的 suite 本批一次都没跑过。
2. **eager 简单 CASE 的行数来源(建议登记 phase2-later,本批不改)**:`case_expr.cpp:568` 的 `size_t size = when_columns[0]->size();` 是上游原有的代码。真实字面量会扩到 chunk 的行数，正常 SQL 碰不到这个问题;但测试替身 `MockConstVectorizedExpr` 只给 1 行，第 1.1 节提到的 4 条用例之所以能通过，是因为 eager 那一轮必然报错。可选的做法有两种：其一，在 Spark 方言的 eager 路径里改用 `chunk->num_rows()`(这样要动原生 CASE 的 eager 路径，需要单独评估对原生方言的影响);其二，给这 4 条用例补一条"eager 不报错"的对照。我倾向第二种，放到第 5 批做。
3. **`cast('-2020-01-01' as date)`(已在 D8 范围内，提醒一句)**:实施者在 14:56Z 实测:3.5.2 显示 `2021-01-01`,4.2.0 显示 `-2020-01-01`。这两个其实是同一个公元前日期:3.5 按"纪元年"打印，不带纪元标记，所以 -2020 年显示成 2021 年(还需要核实);两个版本都不是 NULL。`SparkConstantFoldingTest#testDateConstantsFollowSparkStringToDate` 把它列为非法值(LEGACY/TRY 得 NULL),这和 Spark 不一致，原因是 SR 的 DATE 存不了公元前日期。照 D8 维持现状、不改断言;只是这条期望不是"Spark 实测值",需要在完成汇报的已知差异里写明。
