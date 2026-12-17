# 第 27 批进度(只在末尾追加)

## 2026-12-17 15:48 开始
- 状态:进行中
- 进度百分比:5%
- 当前步骤:第 1 步 同步(cycle.sh sync)
- 做了:读 notes-b27 N1 与 audit-b27 第 4 节(第 3、5、7 节);范围:子句参数非法值检查 Z1–Z9、分析期补检查与语义 SET 键 Z10–Z13、Spark 自带测试回放工具与语法覆盖度工具、文档(en/zh);原生 QueryAnalyzer.visitSelect 加一行钩子(只对 Spark 方言生效);fe-ut 加原生回归 AnalyzeSingleTest、AnalyzeAggregateTest
- 下一步:sync → fe-ut(28 个类 + AnalyzeSingleTest,AnalyzeAggregateTest)→ revert Z1–Z13(变红且对应方法)→ checkstyle → build b27fix → deploy b27fix(默认放行)→ 探针复核 → 回放子集 → sql 回放 b26/b24/b23
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 15:56 暂停(STOP):FE 单测 1 个 Failure(SparkParserBasicTest.testCaseAndCast:108)
- 状态:暂停(STOP),等需求负责人
- 进度百分比:15%,当前步骤:第 2 步 FE 单测
- 做了:sync + sync --check(153 文件 sha256 一致);fe-ut 30 个类(28 个 Spark 类 + AnalyzeSingleTest、AnalyzeAggregateTest),rc=1,483 例中 1 Failure,其余 29 个类全过(含 SparkB27ClauseParamsTest 13、SparkDecimalFunctionAlignmentTest 15、SparkAnsiArithmeticRewriteTest 28、AnalyzeSingleTest 31、AnalyzeAggregateTest 19)。原文:
```
fe-ut b27-fe-green 开始 2026-12-17 15:49:14,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b27-fe-green.log
rc=1
Tests run: 27, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 5.018 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkParserBasicTest
Failures: 
  SparkParserBasicTest.testCaseAndCast:108->SparkTestBase.assertPlanContains:151 expected is: CAST but plan is 
Tests run: 483, Failures: 1, Errors: 0, Skipped: 0
BUILD FAILURE
```
- 定位(只读):失败行 `assertPlanContains("select cast(ta as varchar(10)), cast(ta as char(3)) from tall", "CAST")`(第 108 行)。Z5 把 CAST 目标 CHAR/VARCHAR 换成 STRING,该查询两列变为 cast 到 STRING(计划里可能不出现 `CAST` 文本),与旧断言冲突。audit §1.5 只核对了 `SparkB16LeftoversTest`,没提 SparkParserBasicTest 这一处
- 下一步:等 notes-b27 决定(改断言或实现);revert Z1–Z13、checkstyle、构建都未跑
- 需要决定:SparkParserBasicTest 第 108 行断言如何随 Z5 处理
- 已读 notes 到:N1

## 2026-12-17 16:10 读 N2:断言已改,从 sync 重跑 fe-ut
- 状态:进行中
- 进度百分比:17%,当前步骤:第 1 步同步(重跑)→ 第 2 步 FE 单测 30 个类
- 做了:读 N2:定性为旧断言没跟上 Z5(字符串列转 STRING 不再产生 CAST);负责人已改 `SparkParserBasicTest` 第 108 行断言,并加 `cast(v1 as char(3))` 计划含 VARCHAR(65533)
- 下一步:sync → fe-ut(同 30 个类)→ revert Z1–Z13 → checkstyle → build/deploy → 探针 → 回放
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 16:15 第 2 步 FE 单测绿
- 状态:进行中
- 进度百分比:25%,当前步骤:第 3 步 revert Z1–Z13
- 做了:sync + sync --check;fe-ut 30 个类 rc=0,483 例全过(BUILD SUCCESS),含 SparkParserBasicTest 27、AnalyzeSingleTest 31、AnalyzeAggregateTest 19
- 下一步:revert Z1–Z13(逐项,需 RED 且失败方法为第 1.5/7.1 节表所列)→ checkstyle → build b27fix → deploy
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 16:42 第 3 步 revert Z1–Z13 全部变红(方法吻合)
- 状态:进行中
- 进度百分比:40%,当前步骤:checkstyle → build b27fix → deploy → status
- 做了:revert Z1–Z13 逐项 RED 且失败方法正是 §1.5/7.1 表所列:
  - Z1 testTableSampleRowsIsCheckedLikeALimit;Z2 testIntegerLiteralOfAnotherTypeIsNotAPosition(Error);Z3 testRowsFrameOffsetMustBeAnInt;Z4 testUnitToUnitIntervalFieldsHaveSparkRanges;Z5 testCastToCharOrVarcharIsACastToString;Z6 testDecimalOfPrecisionZeroIsUnsupported;Z7 testBucketCountIsCheckedAsSparkDoes;Z8 testPositionsInGroupingAnalyticsAreSelectItems;Z9 testDecimalPrecisionAboveThirtyEightIsSparkError;Z10 testDroppedOrganizationIsResolved;Z11 testRepartitionHintParametersAreChecked;Z12 testWindowFunctionsNeedAnOrderedWindow;Z13 testSemanticConfigurationKeysOutsideTheDefaultAreUnsupported
  - 每轮 REVERT OK、SYNC OK(154 文件一致);其余 12 个方法照常通过
- 下一步:checkstyle → build b27fix → deploy b27fix(默认放行)→ status → 探针复核(b27tmp)→ 回放子集(基线)→ sql 回放 b26/b24/b23
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 16:55 checkstyle/构建部署通过,探针复核通过,开始回放子集
- 状态:进行中
- 进度百分比:65%,当前步骤:回放子集(第 2.2 节命令)
- 做了:
  1. checkstyle:0 violations,BUILD SUCCESS
  2. build b27fix + deploy b27fix:FE_CORE **87f42ff4a2aab081**,BE **ca86d22dd06352ec**(BE 未变);status 一致,FE 进程 16:48:02
  3. 探针复核(b27tmp,legacy=3.5 非 ANSI 与 ansi=4.2 ANSI 各一遍)全部与期望一致:
     - TS1 `[INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE]`;ORD4 5 4 3 2 1;GRP3 5
     - WF3/WF11 `[DATATYPE_MISMATCH.SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE]`
     - IV3 `month 13 outside range [0, 11]`(ansi `[INVALID_INTERVAL_FORMAT.INTERVAL_PARSING]`),IV4 `hour 25 outside range [0, 23]`
     - CH1 `abcdef`;TY1 `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION]`;TY3 `DECIMAL with precision 0` not supported
     - BK1/BK2 `Number of buckets should be greater than 0 but less than or equal to ... Got \`0\`/\`100001\``(ansi 带 `[INVALID_BUCKET_COUNT]`)
     - G1/G2 正常返回(G2:NULL 5 / 0 2 / 1 3),G3 `[GROUP_BY_POS_OUT_OF_RANGE] GROUP BY position 3 is not in select list (valid range is [1, 2])`
     - W1–W9 均报窗口须有序(3.5 为 `requires window to be ordered...`,4.2 为 `[WINDOW_FUNCTION_FRAME_NOT_ORDERED]`)
     - D7/H1/H6/H7 `Column 'nosuch' cannot be resolved`;H3 `COALESCE Hint expects a partition number as a parameter.`;H8/H12 `Number of partitions (0)/(-1) must be positive.`
     - S1/S2/S3 not supported,带"always runs with the default ..."文本;S4 成功
  4. 用完 drop database b27tmp force,show databases like 'b27%' 为空
- 下一步:回放子集 → 与 before 比较(3.5≥1035、4.2≥1198;limit 第 6 条、window 第 5/28/29 条、group-by-ordinal 第 18–26 条)→ sql 回放 b26/b24/b23 → 停在拆分提交前
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 17:04 暂停(STOP):回放子集有 5 个文件一致条数下降
- 状态:暂停(STOP),等需求负责人(未跑 b26/b24/b23 回放,未拆分)
- 进度百分比:75%,当前步骤:回放子集与 before 比较
- 做了:
  1. 按第 2.2 节运行 s35、s42a 子集回放,结果存到 `b27/replay-baseline/s35-b27fix.*`、`s42a-b27fix.*`(jsonl 已 gzip)
  2. 总数:3.5 一致 **1040**(before 1035,≥1035 ✓),4.2 一致 **1205**(before 1198,≥1198 ✓);mismatch 3.5 327→315,4.2 465→451
  3. 指定条目:`limit#6`、`window#5`、`group-by-ordinal#18–26` 在两版都 mismatch→match;`window#29` 两版 match(3.5 本来也 match);`window#28`:4.2 mismatch→match,但 **3.5 仍是 mismatch** —— before 是 `runs where Spark raises`,after 变成 `error class differs`(Spark `ERROR _LEGACY_ERROR_TEMP_1037`,方言回复 `Window function row_number() requires window to be ordered...` 无类标签;3.5 的 golden 只有类名,对比未通过)
  4. **但有 5 个文件一致条数下降**(两版各 5 个),原文如下:
```
s35:  count 13→12; decimalArithmeticOperations 45→44; group-by 37→35;
      intersect-all 7→6; order-by-ordinal 7→6
s42a: count 13→12; decimalArithmeticOperations 45→44; group-by 45→43;
      intersect-all 7→6; order-by-ordinal 9→8
```
     原因:两版各 7 条原本 `match`(SET 被接受)的 SET 语句因 Z13 改报 not supported(`match -> unsupported`),对应上述 7 条:
```
s35:  count#13 set spark.sql.legacy.allowParameterlessCount=true
      decimalArithmeticOperations#29 set spark.sql.decimalOperations.allowPrecisionLoss=false
      group-by#22 set spark.sql.groupByAliases=false
      group-by#32 SET spark.sql.legacy.parser.havingWithoutGroupByAsWhere=true
      group-by-ordinal#31 set spark.sql.groupByOrdinal=false
      intersect-all#16 SET spark.sql.legacy.setopsPrecedence.enabled= true
      order-by-ordinal#9 set spark.sql.orderByOrdinal=false
s42a:  count#13, decimalArithmeticOperations#29, group-by#19(groupByAliases), group-by#28(havingWithoutGroupByAsWhere),
      group-by-ordinal#33(groupByOrdinal), intersect-all#16(setopsPrecedence), order-by-ordinal#25(orderByOrdinal)
```
     例:`before sr: []`, `after sr: ERROR Spark SQL syntax is not supported yet: spark.sql.groupByOrdinal=false, the Spark dialect always runs with the default true`
  5. 另一类变化 `mismatch -> match`(3.5 12 条、4.2 14 条)是本次修复带来的:group-by-ordinal#18–26、#29;limit#6;window#5(4.2 还有 window#28/#29)
- 下一步:等 notes-b27 判断(文件一致条数下降的 7 条 SET 是否接受为预期;3.5 window#28 的 error class differs)——未继续 sql 回放 b26/b24/b23,未拆分
- 需要决定:上述一致条数下降与 3.5 window#28 如何处理
- 已读 notes 到:N2

## 2026-12-17 17:35 读 N3:回放差异属预期,继续 sql 回放
- 状态:进行中
- 进度百分比:80%,当前步骤:第 4 节剩余步骤:sql 回放 b26、b24、b23
- 做了:读 N3:5 个文件少 1–2 条一致全是 Z13 人定行为(`7 条 SET 由 match 变 unsupported,人定预期`,原来"接受但不生效"算一致),总一致数两版都上升不算回退;3.5 `window#28` 从"Spark 报错、方言执行"变为"两边都报错、错误类不同"属改善,接受为报错类不同;回放结果按现在的文件作为第 30 批门禁对照基线
- 下一步:回放 test_spark_b26_paging、test_spark_b24_size_constructor、test_spark_b23_views → 停在拆分提交前
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 17:35 sql 回放三组全部 OK,停在拆分提交前
- 状态:等待需求负责人审查(停在拆分提交前)
- 进度百分比:97%,当前步骤:第 4 节全部完成
- 做了:回放三组全部 `1 OK`:test_spark_b26_paging、test_spark_b24_size_constructor、test_spark_b23_views;回放子集结果已作基线存 `b27/replay-baseline/`(s35-b27fix、s42a-b27fix)
- 下一步:等需求负责人审查;按 §5 拆分提交
- 需要决定:拆分提交放行
- 已读 notes 到:N3

## 2026-12-17 17:40 按 N4 拆成 3 个提交(未 push)
- 状态:等待下一批 notes(保持巡检)
- 进度百分比:99%,当前步骤:提交完成
- 做了:
  1. `6a04c6aead4` [BugFix] Spark dialect: check clause constants, dropped clauses and semantic SET keys as Spark does — **11 文件**:SparkRelationBuilder、SparkExprBuilder、SparkStatementBuilder、SparkDroppedClauses(新)、SparkDialectHooks、QueryAnalyzer(一行钩子)、SparkConfMapper、SparkB27ClauseParamsTest(新)、SparkDecimalFunctionAlignmentTest、SparkAnsiArithmeticRewriteTest、SparkParserBasicTest;说明里列全 Z1–Z13 各一句
  2. `22e00b149c3` [Doc] Spark dialect: positions, CHAR/VARCHAR casts, dropped clauses and semantic SET keys — **2 文件**:docs/en 与 docs/zh 的 Spark_sql_dialect.md
  3. 〔本提交〕[Tool] Spark dialect: replay of SQLQueryTestSuite golden files and grammar coverage (batch 27) — **16 文件**:tools/spark-compat/sqltest/ 整个目录(4)、toggle-fixes-z.py、cycle.sh、b27/ 整个目录(8)、audit-b27.md、progress-b27.md
  - 每个提交说明末尾都有 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`;未 push;用显式路径 `git add`,提交前核对 `git diff --cached --stat`
- 下一步:无;保持巡检等第 28 批 notes
- 需要决定:无
- 已读 notes 到:N4
