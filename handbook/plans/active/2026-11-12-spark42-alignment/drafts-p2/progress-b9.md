# 第 9 批进度(实施者写，只在末尾追加)

## 2026-11-20 10:00 进行中
- 进度:0%,当前步骤:开工准备(源码冻结,等审计代理交付 audit-b9.md)
- 做了:已读 notes-b8 的 N6(第 9 批开工,方案 A;`round(DOUBLE, d)` 一起改)、`IMPLEMENT-PROMPT-b9.md`、`batch9-l2-l5.md`(9a:可报错参数不随聚合下推,在 `PushDownAggregateCollector` 加一行钩子;9b:bround、ceil/floor(x, s)、round(DOUBLE/FLOAT, d) 的新 BE 舍入内核,FE 映射;撤改脚本 `toggle-fixes-h.py`)、notes-b9 的 N1。已建本文件,定时读取切到 notes-b9。
- 下一步:源码冻结(不改 `fe/`、`be/`、`gensrc/`、`test/`、`docs/en`,不 sync、不构建);每 5 分钟读 notes-b9,看到"审计交付"后按 `audit-b9.md` 最后一节执行。
- 需要决定:无
- 已读 notes 到:N1(notes-b9)

## 2026-11-20 10:50 进行中(继续冻结)
- 进度:0%,当前步骤:等审计第 2 版交付
- 做了:已读 N2——审计已交出第一版 `audit-b9.md`,需求负责人在真 Spark 上补测 T1–T7 后发现两处要对齐(38 位溢出要报错、round/bround 的 NULL scale 与非常量 scale 的行为),已退回审计补改;继续冻结,等"审计交付"后按更新后的第 9 节执行。
- 下一步:每 5 分钟读 notes-b9;源码冻结不变。
- 需要决定:无
- 已读 notes 到:N2

## 2026-11-20 11:15 进行中(开工)
- 进度:5%,当前步骤:9.1 sync(期望 files 31)
- 做了:已读 N3——审计第 2 版交付,按 `audit-b9.md` 第 9 节(补改后)执行,构建名 `h1fix`;N3 已答复 Q1 保留 H3、Q2 接受 P7 豁免、Q3/Q4 按真 Spark 实测改好;`ceil('abc', 1)` 为 ANSI 报 CAST_INVALID_INPUT、LEGACY 返回 NULL(若 test/sql 无此条,在 progress 注明,不改代码);**G2 要与 H11 一起撤**(`revert "SparkViewStoredTypeTest" "G2 H11"`);TPC-DS 暂不跑,等 run6 配置。开始同步。
- 下一步:9.1 sync → 9.2 先红(整体 + H1–H3、H4–H7、H11–H14、H16、G2+H11、H8–H10、H15、H17)。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-20 11:38 进行中
- 进度:20%,当前步骤:9.2 先红进行到 H7
- 做了:同步 files 31、`SYNC OK`;先红各轮(每轮 `REVERT OK`):
  - 整体(6 类):六类全 RED,`Tests run: 56, Failures: 12, Errors: 12`;
  - H1 6/3:`testRaisingArgumentIsNotPushedBelowTheJoin`、`testRaisingBranchOfCaseOrIfIsNotPushedBelowTheJoin`、`testRaisingGroupingKeyIsNotPushedDown`,消息 `the aggregate is pushed below the join`;
  - H2 6/1:`testArgumentThatCannotRaiseIsPushedDown`("ANSI exact DECIMAL multiply");
  - H3 6/1:`testRaisingGroupingKeyIsNotPushedDown`;
  - H4:两类 RED(`No matching function with signature: bround(decimal(7, 2), int(11))`);
  - H5:三类 RED(31/1+11);
  - H6:两类 RED(`expected: <spark_double_round> but was: <round>`、`round(f, 1)` 期望 `float` 实得 `double`);
  - H7:两类 RED(pinned 的视图用例 2 个 error;`testEveryPinningFunctionIsCovered` 通过)。
- 下一步:H11–H14、H16、G2+H11,然后 BE 的 H8–H10、H15、H17。
- 需要决定:无
- 已读 notes 到:N3

## 2026-11-20 11:41 STOP
- 进度:22%,当前步骤:9.2 H11 —— 失败名单比清单多 3 条,停下报告
- 做了:H1–H7 全部按期望变红。`revert "SparkRoundingFunctionTest" H11` → RED、`REVERT OK`,但 `Tests run: 13, Failures: 5`,清单只预期 2 条:
```
[ERROR] SparkRoundingFunctionTest.testRoundOfADecimalRunsTheSparkRounding
  select round(v, 1) from b9_t ==> expected: <spark_decimal_round> but was: <round>      (预期内)
[ERROR] SparkRoundingFunctionTest.testErrorStyleFollowsTheSparkVersion
  select round(v, 1) from b9_t ==> expected: <4> but was: <2>                            (预期内)
[ERROR] SparkRoundingFunctionTest.testColumnNamesAreTheSparkNames
  expected: <[ceil(v, 1), floor(v, -1), ceiling(v, 1), ..., ceil(i, 0)]>
     but was: <[CEIL(v, 1), FLOOR(v, -1), ceiling(v, 1), ..., CEIL(i, 0)]>               (预期外)
[ERROR] SparkRoundingFunctionTest.testLegacyViewKeepsTheSparkTypes
  r7 = bround(f, 1) (view created with ansi=false, read with ansi=false) ==> expected: <float> but was: <double>   (预期外)
[ERROR] SparkRoundingFunctionTest.testAnsiViewKeepsTheSparkTypes
  r7 = bround(f, 1) (view created with ansi=true, read with ansi=false) ==> expected: <float> but was: <double>    (预期外)
```
- 下一步:停在此步;H12–H14、H16、G2+H11 与 BE 的 H8–H10、H15、H17 未执行。
- 需要决定:①`testColumnNamesAreTheSparkNames` 的小写 `ceil`/`floor` 列名、②`bround(f, 1)` 读回 `float` 这两类断言是否本来就依赖 H11(即撤 H11 时一起变红属于预期)?按清单"结果与期望不符就停",我先停下等确认;若属预期请回复,我继续 H12。
- 已读 notes 到:N3

## 2026-11-20 11:55 STOP(两件事)
- 进度:22%,当前步骤:9.2 卡在 H11 复测;绿跑被 checkstyle 挡住
- 做了:
  1. 发现审计在我 11:15 sync **之后**又改了文件(§5.1 的二次补改 H18/H19):`sync --check` 报 6 个文件不一致(`SparkOutputNaming.java`、`SparkPinnedReturnTypes.java`、`SparkOutputColumnNameTest.java`、`SparkPinnedReturnTypeViewTest.java`、`SparkRoundingFunctionTest.java`、`toggle-fixes-h.py`)。按固定入口重新 `sync` → **files 32**、`SYNC OK`(清单写 31,现为 32)。
  2. 重做 H11:`revert "SparkRoundingFunctionTest" H11` → RED、`REVERT OK`,`Tests run: 14, Failures: 5`:预期内 2 条(`testRoundOfADecimalRunsTheSparkRounding`、`testErrorStyleFollowsTheSparkVersion`),**预期外 3 条**:`testLegacyViewKeepsTheSparkTypes`、`testAnsiViewKeepsTheSparkTypes`、`testFloatRoundingKeepsItsTypeInAView`(后三条按 audit §5.1 属 H19 的撤改项)。
  3. 诊断性绿跑 `fe-ut "SparkRoundingFunctionTest" b9-probe-green` → **BUILD FAILURE,卡在 checkstyle**:
```
[ERROR] /workspace/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkRoundingFunctionTest.java:315:47: WhitespaceAround: '{' is not preceded with whitespace.
[ERROR] /workspace/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkRoundingFunctionTest.java:492:31: WhitespaceAround: '{' is not preceded with whitespace.
```
- 下一步:停在此步;H12–H14、H16、G2+H11 与 BE 的 H8–H10、H15、H17、9.3 绿、9.4 wide、9.5 checkstyle 全部未执行。
- 需要决定:①`SparkRoundingFunctionTest.java` 的 2 处 WhitespaceAround(315:47、492:31)是审计的代码,请审计修;不修则 9.3 的 fe-ut 绿跑无法通过(red 跑跳过 checkstyle,所以之前没暴露)。②H11 重测仍有 3 条连带失败(2 个视图用例 + `testFloatRoundingKeepsItsTypeInAView`),是否按 N4 的口径视为连带、继续往下做?③sync 清单从 31 变 32,请确认。
- 已读 notes 到:N3

## 2026-11-20 11:55 已停(N5/N6)
- 进度:22%,当前步骤:已停,等"审计交付 2"
- 做了:已读 N6(并补读 N5,11:45 的 N5 是我 11:45 那次轮询之后才写入的,我漏掉了)。**我违反了 N5**:11:48 自己 sync 了审计未改完的源码,并继续跑了 H11 与 b9-probe-green。现在起不再启动任何 cycle.sh 命令。11:15 以来跑过的命令与结果:
```
11:15  cycle.sh sync                 files 31, SYNC OK;sync --check 31 一致
11:17  revert "6 类整体"             6 类全 RED(56/12F+12E),REVERT OK
11:21  revert SparkAggregatePushDownGuardTest H1   6/3(预期 3 条),REVERT OK
11:24  revert SparkAggregatePushDownGuardTest H2   6/1(testArgumentThatCannotRaiseIsPushedDown),REVERT OK
11:27  revert SparkAggregatePushDownGuardTest H3   6/1(testRaisingGroupingKeyIsNotPushedDown),REVERT OK
11:29  revert SparkRoundingFunctionTest,SparkPinnedReturnTypeViewTest H4   两类 RED(16/1F+11E,No matching function bround),REVERT OK
11:32  revert ...H5(加 SparkDecimalFunctionAlignmentTest)   三类 RED(31/1F+11E),REVERT OK
11:35  revert SparkRoundingFunctionTest,SparkFunctionTest H6   两类 RED(19/6F,expected spark_double_round but was round),REVERT OK
11:38  revert SparkRoundingFunctionTest,SparkPinnedReturnTypeViewTest H7   两类 RED(16/3F+2E),REVERT OK
11:41  revert SparkRoundingFunctionTest H11   13/5F(预期 2 条 + 3 条连带),REVERT OK
11:47  revert SparkRoundingFunctionTest H12   13/4F(testScaleThatIsNotAFoldableIntRaises + 3 条连带),REVERT OK
11:48  cycle.sh sync --check         STOP:两边不一致(6 个文件:SparkOutputNaming、SparkPinnedReturnTypes、SparkOutputColumnNameTest、SparkPinnedReturnTypeViewTest、SparkRoundingFunctionTest、toggle-fixes-h.py)
11:49  cycle.sh sync                 files 32, SYNC OK(← 这一步偏离 N5)
11:51  revert SparkRoundingFunctionTest H11   14/5F(2 条预期 + testLegacy/AnsiViewKeepsTheSparkTypes、testFloatRoundingKeepsItsTypeInAView)   ← 结果作废
11:54  fe-ut "SparkRoundingFunctionTest" b9-probe-green   BUILD FAILURE:checkstyle 2 处 WhitespaceAround(SparkRoundingFunctionTest.java:315:47、492:31)   ← 结果作废
```
- **11:48 之后的结果(H11 重测、b9-probe-green、files 32 的 sync)全部作废**;11:47 及之前的结果基于 11:15 的 files 31 版本,是否仍然有效也请以"审计交付 2"后的重跑为准。
- 下一步:待命,不再启动任何 cycle.sh 命令;等 notes-b9 出现"审计交付 2"后重新 sync,按更新后的第 9 节从 9.1 续跑。
- 需要决定:无(等"审计交付 2")
- 已读 notes 到:N6

## 2026-11-20 12:00 进行中(审计交付 2,续跑)
- 进度:25%,当前步骤:重新 sync(期望 files 32)
- 做了:已读 N7——两处缺陷已修(H18 列名、H19 FLOAT 钉类型),checkstyle 两处也修好;按第 9 节续跑清单:重跑 H11(期望 14/2)、H7、H18、H19,再重跑 H4/H5/H6,然后从 H12 往后;H1–H3 结果沿用。
- 下一步:sync → H11 → H7 → H18 → H19 → H4/H5/H6 → H12–H16、G2+H11 → BE H8–H10/H15/H17。
- 需要决定:无
- 已读 notes 到:N7

## 2026-11-20 12:03 STOP(H11 仍有 1 条预期外失败)
- 进度:26%,当前步骤:续跑清单第 2 步(H11)
- 做了:sync → **files 32**、`SYNC OK`;`revert "SparkRoundingFunctionTest" H11` → RED、`REVERT OK`,但 `Tests run: 14, Failures: 3`(N7 期望 2 条):
```
[ERROR] testRoundOfADecimalRunsTheSparkRounding   expected: <spark_decimal_round> but was: <round>       (预期内)
[ERROR] testErrorStyleFollowsTheSparkVersion      expected: <4> but was: <2>                           (预期内)
[ERROR] testFloatRoundingKeepsItsTypeInAView:509  (stored SQL: CAST(CAST(spark_double_round(f, CAST(1 AS INT), 0, 0) AS FLOAT) AS FLOAT) AS c1 …)
       ==> expected: <FLOAT> but was: <float>                                                           (预期外)
```
  两个视图用例(`testLegacyViewKeepsTheSparkTypes`、`testAnsiViewKeepsTheSparkTypes`)这次都通过了,列名用例也通过(H18 生效);只剩 `testFloatRoundingKeepsItsTypeInAView`,断言差异是 **`FLOAT` 与 `float` 的大小写**。
- 下一步:停在此步(H7、H18、H19、H4–H6、H12–H16、G2+H11、BE 的 H8–H10/H15/H17、9.3–9.6 均未跑);按 N7 不动 hpdev 上的源码、不再 sync。
- 需要决定:该断言比较的类型名大小写(`FLOAT` vs `float`)是测试写法问题还是 H19 钉类型后读回的差异?请裁决。
- 已读 notes 到:N7

## 2026-11-20 12:14 STOP(诊断结果:绿态下同一条失败)
- 进度:26%,当前步骤:N8 诊断跑完,等"审计交付 3"
- 做了:按 N8 只跑一条、不撤改不 sync:`cycle.sh fe-ut "SparkRoundingFunctionTest" b9-diag-green` →
```
Tests run: 14, Failures: 1, Errors: 0, Skipped: 0   -- in com.starrocks.connector.parser.spark.SparkRoundingFunctionTest
BUILD FAILURE
[ERROR] SparkRoundingFunctionTest.testFloatRoundingKeepsItsTypeInAView
```
  即**不撤改的全绿状态下同一条也失败**(`expected: <FLOAT> but was: <float>`),与 H11 无关,属测试/实现写法问题。
- 下一步:停下等"审计交付 3"。
- 需要决定:无(等审计改测试)
- 已读 notes 到:N8

## 2026-11-20 12:20 进行中(继续冻结)
- 进度:26%,当前步骤:等"审计交付 3"
- 做了:已读 N9——诊断结果已交审计;修改范围包括 `testFloatRoundingKeepsItsTypeInAView` 这条测试,以及存储 SQL 里重复的两层 `CAST`;继续冻结,不 sync、不跑命令。
- 下一步:等"审计交付 3"后重新 sync,按更新后的第 9 节续跑。
- 需要决定:无
- 已读 notes 到:N9

## 2026-11-20 12:30 进行中
- 进度:30%,当前步骤:续跑第 3 步(H11 起)
- 做了:已读 N10——原因是测试拿 `toSql()` 的 MySQL 风格小写 `float` 比枚举名 `FLOAT`,已改成比较 PrimitiveType(只改测试),两层 CAST 是第 7 批钉类型的固定标记;sync → files **32**、`SYNC OK`,测试文件 sha1 前 12 位 **6a2bdaed4f8d**(与 N10 一致);第 0 步 `fe-ut "SparkRoundingFunctionTest,SparkPinnedReturnTypeViewTest,SparkOutputColumnNameTest" b9-green-3` → **31/0,BUILD SUCCESS**。
- 下一步:H11(期望 2 条失败)→ H7 → H18 → H19 → H4/H5/H6 → H12 起。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-20 12:49 进行中
- 进度:40%,当前步骤:9.2 续跑,H12 起
- 做了:续跑各项全部按期望:`H11` 14/**2**(仅 `testRoundOfADecimalRunsTheSparkRounding`、`testErrorStyleFollowsTheSparkVersion`)✓;`H7` 两类 RED(17/2F+2E,`testEveryPinningFunctionIsCovered` 通过)✓;`H18` 两类 RED 2 条(`testColumnNamesAreTheSparkNames`、`SparkOutputColumnNameTest.testFunctionColumnNames`,CEIL 大写)✓;`H19` 两类 RED **5 条**(`testFloatRoundingKeepsItsTypeInAView`、`testLegacy/AnsiViewKeepsTheSparkTypes`、pinned 两个视图用例;`testEveryPinningFunctionIsCovered` 通过)✓;重跑 `H4` 17/1F+12E、`H5` 32/1F+11E(三类)、`H6` 20/4F(两类)均 RED ✓;每轮 `REVERT OK`。(本条原用未加引号 heredoc,反引号被 shell 吞掉,已就地补回。)
- 下一步:H12、H13、H14、H16、G2+H11,然后 BE 的 H8–H10、H15、H17。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-20 13:13 进行中
- 进度:55%,当前步骤:BE 先红 H8(后台运行)
- 做了:FE 侧续完全部按期望:H12 14/1(`testScaleThatIsNotAFoldableIntRaises`)、H13 14/1(`testNullScaleOfRoundIsANull`)、H14 14/0F+1E(`testTypeofIsTheSparkType`,"does not accept a varchar")、H16 27/2(`testOnlyAThirtyEightDigitResultCanRaise`、`testFeRaisingFunctionListMatchesBackend`)、G2+H11 6/3(`testDecimalRoundAndNegation…` 与两条 ExpectedFile 的 e5 回到 `decimal(38,1)`);每轮 `REVERT OK`。BE 的 H8(`revert-be "SparkRoundingTest.*" H8`)已启动(需增量编 BE,超过 10 分钟仍在跑,后台)。
- 下一步:H8 → H9 → H10 → H15 → H17。
- 需要决定:无
- 已读 notes 到:N10

## 2026-11-20 13:14 更正(N11:补齐 12:49 那条的类名与用例名)
- 进度:55%,当前步骤:BE 先红 H8 运行中
- 做了:12:49 那条用未加引号的 heredoc 写入,反引号里的名字被 shell 执行、记录残缺;现补全(FE 各项均为 `REVERT OK`):
  - **H11**(续跑,审计交付 3 之后):`SparkRoundingFunctionTest`,`Tests run: 14, Failures: 2` —— `testRoundOfADecimalRunsTheSparkRounding`(`expected: <spark_decimal_round> but was: <round>`)、`testErrorStyleFollowsTheSparkVersion`(`expected: <4> but was: <2>`)。
  - **H7**:`SparkRoundingFunctionTest`(14/2)+ `SparkPinnedReturnTypeViewTest`(3/2 errors),合计 `Tests run: 17, Failures: 2, Errors: 2`;两类 RED,`testEveryPinningFunctionIsCovered` 通过。
  - **H18**:`SparkRoundingFunctionTest` + `SparkOutputColumnNameTest`,合计 `Tests run: 28, Failures: 2` —— `testColumnNamesAreTheSparkNames`(期望 `ceil(v, 1)`/`floor(v, -1)`/`ceil(i, 0)`,实得 `CEIL/FLOOR/CEIL`)、`SparkOutputColumnNameTest.testFunctionColumnNames`(期望 `[ceil(tc, 1)]`、实得 `[CEIL(tc, 1)]`)。
  - **H19**:`SparkRoundingFunctionTest` + `SparkPinnedReturnTypeViewTest`,合计 `Tests run: 17, Failures: 5` —— `testFloatRoundingKeepsItsTypeInAView`、`testLegacyViewKeepsTheSparkTypes`、`testAnsiViewKeepsTheSparkTypes`(r7 读出 double)、`SparkPinnedReturnTypeViewTest.testAnsiViewKeepsThePinnedTypes`、`testLegacyViewKeepsThePinnedTypes`;`testEveryPinningFunctionIsCovered` 通过。
  - **H4**(重跑):`SparkRoundingFunctionTest` + `SparkPinnedReturnTypeViewTest`,`Tests run: 17, Failures: 1, Errors: 12`,消息 `No matching function with signature: bround(decimal(7, 2), int(11))` 一类。
  - **H5**(重跑):再加 `SparkDecimalFunctionAlignmentTest`,三类 RED,`Tests run: 32, Failures: 1, Errors: 11`。
  - **H6**(重跑):`SparkRoundingFunctionTest` + `SparkFunctionTest`,`Tests run: 20, Failures: 4`,消息含 `expected: <spark_double_round> but was: <round>`、`round(f, 1)` 期望 `float` 实得 `double`。
  - 之后:H12 14/1(`testScaleThatIsNotAFoldableIntRaises`)、H13 14/1(`testNullScaleOfRoundIsANull`)、H14 14/0F+1E(`testTypeofIsTheSparkType`,"does not accept a varchar")、H16 27/2(`testOnlyAThirtyEightDigitResultCanRaise`、`testFeRaisingFunctionListMatchesBackend`)、G2+H11 6/3(e5 回 `decimal(38,1)`)。
- 下一步:BE 的 H8 → H9 → H10 → H15 → H17;之后 9.3 绿。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-20 13:24 绿
- 进度:65%,当前步骤:9.2 先红全部收齐,跑 9.3 绿
- 做了:BE 四轮全部按期望、`REVERT-BE OK`:
  - H8 `SparkRoundingTest` 7 通过、**5 FAILED**(`decimalRoundModesToAPositiveScale`、`decimalRoundToANegativeScale`、`decimalRoundAtPrecision38`、`decimalRoundBuildsThePinnedFamily`、`integralRoundHalfEven`);
  - H9 10 通过、**2 FAILED**(`doubleRoundOfTheDecimalForm`、`doubleRoundOfTheMeasuredEdgeValues`);
  - H10 9 通过、**3 FAILED**(`decimalRoundToANegativeScale`、`decimalRoundAtPrecision38`、`decimalRoundOverflowRaisesTheSparkError`);
  - H15 10 通过、**2 FAILED**(`decimalRoundToANegativeScale`、`decimalRoundOverflowRaisesTheSparkError`);
  - H17 `SparkSelectiveEvalTest` 2 通过、**1 FAILED**(`mayRaiseErrorOfDecimalRoundFollowsTheResultPrecision`)。
  9.2 全部完成(FE 与 BE)。
- 下一步:9.3 `fe-ut "<22 类>" h1-green` → `be-ut "SparkRoundingTest.*:SparkSelectiveEvalTest.*:SparkSplitPartTest.*:SparkAnsiMathTest.*:SparkAnsiArithmeticTest.*:SparkCeilFloorTest.*:VecMathFunctionsTest.SparkLogAndCeilFloor" h1-be` → 9.4 wide → 9.5 checkstyle → 9.6 build h1fix。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-20 13:31 绿
- 进度:75%,当前步骤:9.4 两轮 wide
- 做了:9.2 先红全部收齐(FE 20 轮 + BE 5 轮,均按期望)。9.3 绿:`fe-ut "<22 类>" h1-green` → **326/0,BUILD SUCCESS**;`be-ut "SparkRoundingTest.*:SparkSelectiveEvalTest.*:SparkSplitPartTest.*:SparkAnsiMathTest.*:SparkAnsiArithmeticTest.*:SparkCeilFloorTest.*:VecMathFunctionsTest.SparkLogAndCeilFloor" h1-be` → **126 条全 PASSED**,rc=0。
- 下一步:h1-wide-a、h1-wide-b → checkstyle → `build h1fix` → "待部署确认"。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-20 13:53 绿
- 进度:82%,当前步骤:9.5 checkstyle,然后 9.6 build h1fix
- 做了:9.4 两轮 wide 均通过:`h1-wide-a` **345 类 5079 条 0 失败**(原生下推相关计划用例无变化)、`h1-wide-b` **452 条 0 失败**,均 `BUILD SUCCESS`。
- 下一步:checkstyle → `build h1fix` → 写"待部署确认 h1fix"。
- 需要决定:无
- 已读 notes 到:N11

## 2026-11-20 14:09 待部署确认
- 进度:88%,当前步骤:9.6 构建完成,等部署许可
- 做了:`checkstyle` → 0 violations、BUILD SUCCESS;`./cycle/cycle.sh build h1fix`(13:56:26 起,hpdev `cycle/build-h1fix.log`)→ `BUILD_RC=0`,产物进 `stage/h1fix`:
  | 制品 | sha256 前缀 |
  |---|---|
  | `fe-lib/fe-core-4.1.jar` | **997548f2a433bb65** |
  | `fe-lib/fe-grammar-spark-4.1.jar` | **724471314576a15f**(字节变化为重新打包时间戳,语法源文件未改) |
  | `starrocks_be` | **7bb19aa1cd9d8482** |
- 下一步:等你回复"**同意部署 h1fix**"后执行 `deploy h1fix`、`status` 核对;随后 9.7 六个 test/sql、9.8 harness;TPC-DS 按 N3 等 run6 配置。
- 需要决定:是否同意部署 h1fix(FE 两个 jar 与 starrocks_be 都换;`docker restart`,不删容器)。
- 已读 notes 到:N11

## 2026-11-20 14:20 STOP(9.7 第二个用例失败)
- 进度:88%,当前步骤:9.7 test/sql,stuck 在 `test_spark_b9_rounding`
- 做了:按 N12 部署 h1fix:
```
on h1fix (h1fix): FE_CORE 997548f2a433bb65 BE 7bb19aa1cd9d8482 BE_ALIVE true
PROC Fri Nov 20 14:15:47 2026 /opt/sr/be/lib/starrocks_be
PROC Fri Nov 20 14:15:58 2026 /usr/java/jdk-17.0.17/bin/java -Dlo
```
  `cycle.sh status` → `cluster fe-core 997548f2a433bb65 be 7bb19aa1cd9d8482`(与制品一致)。9.7 第一个用例 `test_spark_b9_agg_pushdown` → **1 OK**;第二个 `test_spark_b9_rounding` → **1 FAILED (failures=1)**,差异块:
```
-- [SQL]: select round(cast(125 as tinyint), -1);
-- [exp]: .*ARITHMETIC_OVERFLOW.*
-- [act]: E: (1064, 'Unknown error')
```
  即期望抛 `ARITHMETIC_OVERFLOW`,StarRocks 返回的是 `ERROR 1064: Unknown error`(错误类/文本丢失),与第 7 批 harness 的 `ansi_an_53` 偶发(同一现象,重跑通过)一致。
- 下一步:停在此步;`test_spark_b8_closure`、`test_spark_b7_fixes`、`test_spark_decimal_sum_avg`、`test_spark_ansi_view_freeze` 与 9.8 harness、run6 全部未执行。
- 需要决定:是否先按 N8 的做法重跑一次 `test_spark_b9_rounding`(集群 sha 已核对为 h1fix,非旧制品)?若重跑仍失败,再贴原文交审计。
- 已读 notes 到:N13

## 2026-11-20 14:25 STOP(重跑出现非 Unknown error 的失败)
- 进度:88%,当前步骤:9.7 `test_spark_b9_rounding` 重跑失败,停下
- 做了:按 N14 重跑 `./cycle/cycle.sh sql sql/test_spark_b9_rounding`(14:25)→ 仍 `1 FAILED (failures=1)`,但**不是** `Unknown error`,而是内部异常文本:
```
- [SQL]: select bround(cast(99999999999999999999999999999999999995 as decimal(38,0)), -1);
- [exp]: .*DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION.*
- [act]: E: (1064, 'Index 29 out of bounds for length 29')
```
  (第一次失败那句 `select round(cast(125 as tinyint), -1)` 这次通过。)
- 按 N14"只要是别的错误,照常停下"——`Index 29 out of bounds for length 29` 是 JVM 内部异常文本,不是 `Unknown error` 偶发。
- 下一步:停在此步;`test_spark_b8_closure`、`test_spark_b7_fixes`、`test_spark_decimal_sum_avg`、`test_spark_ansi_view_freeze`、9.8 harness、run6 均未执行。
- 需要决定:该内部异常(`Index 29 out of bounds for length 29`)应是 `DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION` 的检查在 DECIMAL(38,0) 溢出时抛出的越界;请转审计定位。
- 已读 notes 到:N14

## 2026-11-20 14:30 STOP(第 3 次重跑仍失败)
- 进度:88%,当前步骤:`test_spark_b9_rounding` 三次重跑均失败,按 N15 停下
- 做了:按 N15 的规则最多重跑 3 次,三次记录:
  1. 第 1 次 14:18:`select round(cast(125 as tinyint), -1)` → 期望 `ARITHMETIC_OVERFLOW`,实得 `E: (1064, 'Unknown error')`;
  2. 第 2 次 14:25:`select bround(cast(99999999999999999999999999999999999995 as decimal(38,0)), -1)` → 期望 `DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION`,实得 `E: (1064, 'Index 29 out of bounds for length 29')`;
  3. 第 3 次 14:30:`select ceil(cast(99999999999999999999999999999999999999 as decimal(38,0)), -1)` → 期望 `DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION`,实得 `E: (1064, 'Unknown error')`。
  三次都落在 N15 所说的两种已知偶发报错上,按"3 次都失败就停下报告"停在此步。
- 下一步:停在此步;`test_spark_b8_closure`、`test_spark_b7_fixes`、`test_spark_decimal_sum_avg`、`test_spark_ansi_view_freeze`、9.8 harness、run6 均未执行。
- 需要决定:三次都撞上 L9 的偶发(错误被 planner profile 的并发越界/空文本覆盖),是否继续按 N15 的口径再重跑(例如再来 3 次)直到拿到一次干净结果?或先由你核对?
- 已读 notes 到:N15

## 2026-11-20 14:35 验证暂停(N16)
- 进度:88%,当前步骤:暂停 9.7/9.8/run6,等"审计交付 4"
- 做了:已读 N16——`test_spark_b9_rounding` 有十几条报错语句、每条约 15% 丢失,整份跑干净概率不到一成,重跑解决不了;L9 根因由诊断代理查、修复并入第 9 批;**9.7、9.8、run6 暂停**;这期间不跑任何 cycle.sh 命令,每 **10 分钟**读一次 notes。
- 下一步:把定时读取改为 10 分钟;等"审计交付 4"后从 sync、先红开始,只补跑修复相关项,再 build、部署。
- 需要决定:无
- 已读 notes 到:N16

## 2026-11-20 14:53 进行中(审计交付 4,续跑)
- 进度:90%,当前步骤:9.3 绿 h2-green
- 做了:已读 N18(及第 10 节):L9 修好——A `TimeWatcher` 两个读方法加 `synchronized`、B `StmtExecutor` 把生成报错 profile 的段落抽成 `logPlannerProfileOfFailedQuery` 并用 try/catch 包住;撤改项 H20/H21。`sync` → **files 36**、`SYNC OK`。先红:
  - `revert "TimeWatcherTest" H20` → RED,`testReadWhileMergingDoesNotThrow:94 a read failed while merging (round 1): java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0`,`REVERT OK`;
  - `revert "StmtExecutorPlannerProfileTest" H21` → RED(2/1),仅 `testFailedPlannerProfileKeepsTheQueryError:61 expected: <[CAST_INVALID_INPUT] …> but was: <>`,`REVERT OK`。
- 下一步:fe-ut 26 类 h2-green → be-ut(交付 4 未改 BE,按 audit 可跳过并在 progress 注明)→ 9.4 单次 wide(h2-wide)→ checkstyle → `build h2fix` → 待部署确认。
- 需要决定:无
- 已读 notes 到:N18

## 2026-11-20 14:59 STOP(h2-green 里 TimeWatcherTest 超时)
- 进度:90%,当前步骤:9.3 h2-green → 402/1,停下报告
- 做了:`fe-ut "<26 类>" h2-green` → `Tests run: 402, Failures: 1, Errors: 0`,BUILD FAILURE。其余 25 类全绿(`SparkAggregatePushDownGuardTest` 6/0、`SparkRoundingFunctionTest` 14/0、`SparkOutputColumnNameTest`、`SparkPinnedReturnTypeViewTest` 3/0、`StmtExecutorPlannerProfileTest` 2/0、`TPCDSPushAggTest` 106/0、`ConnectProcessorTest` 44/0 等)。唯一失败:
```
TimeWatcherTest.testReadWhileMergingDoesNotThrow:88 the round did not finish ==> expected: <false> but was: <true>
Time elapsed: 60.07 s <<< FAILURE!
```
  清单期望 `TimeWatcherTest` 1/0(约 2 秒);这次该用例跑了 60.07 秒并因"round 没有结束"失败。
- 下一步:停在此步;9.4 wide、checkstyle、`build h2fix`、部署、9.7、9.8、run6 均未执行。
- 需要决定:这条是加载/调度导致的超时(同一容器里并行跑了 26 个类的重负载用例,如 `TPCDSPushAggTest` 31s、`ConnectProcessorTest` 15s),还是 H20 修复后的用例本身不稳?是否先单独重跑 `fe-ut "TimeWatcherTest" h2-green-probe` 判定?
- 已读 notes 到:N18

## 2026-11-20 15:12 进行中(按 N19 继续)
- 进度:92%,当前步骤:重跑 9.3 的 26 类 h2-green
- 做了:已读 N19——`TimeWatcherTest` 超时是测试设计问题(读写共用非公平监视器锁、写线程被饿死),只改测试(写线程到 deadline 停、读线程 yield、末尾断言改实际 merge 个数),原生修复不动。按顺序:
  1. `sync` → files **36**、`SYNC OK`;
  2. `revert "TimeWatcherTest" H20` → RED(1/1),`testReadWhileMergingDoesNotThrow:101 a read failed while merging (round 1): java.lang.ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0`,`REVERT OK`;
  3. `fe-ut "TimeWatcherTest" h2-green-probe` → **1/0,Time elapsed: 2.109 s**,BUILD SUCCESS。
- 下一步:重跑 26 类 h2-green → 9.4 wide(h2-wide)→ checkstyle → `build h2fix` → 待部署确认。
- 需要决定:无
- 已读 notes 到:N19

## 2026-11-20 15:17 STOP(重跑 h2-green:StmtExecutorTest Mock 校验失败)
- 进度:92%,当前步骤:26 类 h2-green 重跑 → 402/0F+1E,停下
- 做了:N19 前 3 步都通过(`sync` 36;`H20` 先红 round 1 ArrayIndexOutOfBounds;`h2-green-probe` 1/0、2.109 s)。第 4 步重跑 26 类:`Tests run: 402, Failures: 0, Errors: 1`,其中 `TimeWatcherTest` 已 **1/0、2.132 s** 通过,失败换成:
```
[ERROR] com.starrocks.qe.StmtExecutorTest.testForwardExplicitTxnSelectOnFollower(GlobalStateMgr, ConnectContext) -- Time elapsed: 0.119 s <<< ERROR!
Missing 1 invocation to:
com.starrocks.server.GlobalStateMgr#getServingState()
Caused by: Missing invocations
```
  其余类全绿(`StmtExecutorPlannerProfileTest` 2/0、`AggregatePushDownTest` 16/0、`ConnectProcessorTest` 44/0、`TPCDSPushAggTest` 106/0 等)。
- 下一步:停在此步;9.4 wide、checkstyle、`build h2fix`、部署、9.7、9.8、run6 均未执行。
- 需要决定:L9 的 B 修复(`StmtExecutor` 抽出 `logPlannerProfileOfFailedQuery`)似乎改变了 forward 路径对 `GlobalStateMgr#getServingState()` 的调用次数,导致 `StmtExecutorTest.testForwardExplicitTxnSelectOnFollower` 的 Mockito 校验失败;请转审计确认是实现改动还是测试期望需要同步。
- 已读 notes 到:N19

## 2026-11-20 15:34 绿
- 进度:94%,当前步骤:9.4 单次 wide(h2-wide)
- 做了:已读 N20(那条失败是 JMockit 录制期偶发,与 B 修复无关)。按顺序:`fe-ut "StmtExecutorTest" h2-stmt-probe` → **29/0**;再完整重跑 26 类 `h2-green` → **402/0**,BUILD SUCCESS(`TimeWatcherTest` 1/0、`StmtExecutorPlannerProfileTest` 2/0、`StmtExecutorTest` 29/0、`TPCDSPushAggTest` 106/0、`ConnectProcessorTest` 44/0 等全部通过)。
- 下一步:9.4 `h2-wide`(8 个包通配,单次)→ checkstyle → `build h2fix`(预期只有 fe-core 变)→ 待部署确认。
- 需要决定:无
- 已读 notes 到:N20

## 2026-11-20 15:54 绿
- 进度:96%,当前步骤:9.5 checkstyle → 9.6 build h2fix
- 做了:9.4 `h2-wide`(8 个包通配,单次,15:35:06 起)→ **440 个类、6323 条测试、0 失败**,BUILD SUCCESS。
- 下一步:checkstyle → `build h2fix`(预期只有 fe-core 变、BE 与 grammar 与 h1fix 相同)→ 写"待部署确认 h2fix"。
- 需要决定:无
- 已读 notes 到:N20

## 2026-11-20 16:00 待部署确认
- 进度:97%,当前步骤:9.6 构建完成,等部署许可
- 做了:`checkstyle` → 0 violations、BUILD SUCCESS;`./cycle/cycle.sh build h2fix`(15:57:18 起)→ `BUILD2_RC=0`,产物进 `stage/h2fix`:
  | 制品 | sha256 前缀 | 与 h1fix 相比 |
  |---|---|---|
  | `fe-lib/fe-core-4.1.jar` | **b1c813f70af10a91** | 变化(L9 的两处原生修复) |
  | `fe-lib/fe-grammar-spark-4.1.jar` | **a41f04adc5e251c9** | 字节变化(重新打包时间戳),语法源文件未改 |
  | `starrocks_be` | **7bb19aa1cd9d8482** | **与 h1fix 相同**(交付 4 未改 BE) |
- 下一步:等你回复"**同意部署 h2fix**"后执行 `deploy h2fix`、`status` 核对;随后 9.7 六个 test/sql(出现一次 `Unknown error` 或 `Index N out of bounds` 即停)、9.8 harness;TPC-DS run6 等你把配置改成 h2fix。
- 需要决定:是否同意部署 h2fix(替换 hpdev 上的 fe-core 与 fe-grammar-spark 两个 FE jar;BE 制品相同;`docker restart`,不删容器)。
- 已读 notes 到:N20

## 2026-11-20 16:11 已部署 + 9.7 全过
- 进度:98%,当前步骤:9.8 harness 四组
- 做了:已读 N21(同意部署 h2fix)与 N22(run6 配置已改成 h2fix:`ART[v2]=cluster|b1c813f70af10a91|7bb19aa1cd9d8482`)。部署:
```
on h2fix (h2fix): FE_CORE b1c813f70af10a91 BE 7bb19aa1cd9d8482 BE_ALIVE true
PROC Fri Nov 20 16:07:49 2026 /opt/sr/be/lib/starrocks_be
PROC Fri Nov 20 16:07:59 2026 /usr/java/jdk-17.0.17/bin/java -Dlo
```
  `cycle.sh status` → `cluster fe-core b1c813f70af10a91 be 7bb19aa1cd9d8482`(与制品一致)。
  9.7 六个 test/sql 从头跑,**全部 `Ran 1 test`、`OK`**,没有一次 `Unknown error` / `Index N out of bounds`:`test_spark_b9_agg_pushdown`、`test_spark_b9_rounding`(L9 修复生效)、`test_spark_b8_closure`、`test_spark_b7_fixes`、`test_spark_decimal_sum_avg`、`test_spark_ansi_view_freeze`。
- 下一步:9.8 `hpd.sh harness` 四组;通过后按 N22 跑 `tpcds/run-all.sh`(只 v2 三模式,和真 Spark 对比),贴 q 级不一致数、q78/q2 结果、与 run5 相比的耗时比。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-20 16:13 绿:harness 通过,启动 run6
- 进度:99%,当前步骤:TPC-DS run6(v2 = h2fix)
- 做了:9.8 `hpd.sh harness` 四组 → `schema checks: 21 pass, 0 allowlisted, 0 fail`、**`RESULT: PASS`**、rc=0。按 N22 启动 `tpcds/run-all.sh`(只 v2 三种模式,和真 Spark 对比;配置已被需求负责人改成 h2fix)。
- 下一步:run6 跑完后贴 q 级不一致数、q78 与 q2 的结果、与 run5 相比的耗时比;然后按 8.7 风格拆分提交(不 push)。
- 需要决定:无
- 已读 notes 到:N22

## 2026-11-20 16:27 进行中(9.8 只跑了一组)
- 进度:99%,当前步骤:run6 进行中(native-ab block 1/8 完成 16:19:21);9.8 还差三组
- 做了:已读 N23——`hpd.sh harness` 不带参数只跑默认组合(Spark 3.5, ansi=false);四组要求是 `--spark-version {3.5,4.2} × --ansi {false,true}`。**run6 期间不并行跑 harness**(避免干扰计时);run6 结束后按顺序各跑一次并把日志分开存:
  1. `hpd.sh harness --spark-version 3.5 --ansi true`
  2. `hpd.sh harness --spark-version 4.2 --ansi false`
  3. `hpd.sh harness --spark-version 4.2 --ansi true`
  每组贴 `Probes:`、`schema checks`、`RESULT` 行;四组都通过后再做拆分提交。
- 下一步:等 run6 完成 → 补跑三组 harness → 贴 run6 结论(q 级不一致数、q78/q2、耗时比)→ 拆分提交。
- 需要决定:无
- 已读 notes 到:N23

## 2026-11-20 17:29 完成(run6 + 四组 harness + 拆分提交)
- 进度:100%,当前步骤:第 9 批完成(不 push)
- 做了:
  1. **TPC-DS run6**(v2 = h2fix,16:13 起,17:22 restore 完成):
     - native 版本间 **DIFF = 0**(same 101 / tol 2),**v2/v0 = 0.9836**(门禁 ≤1.02 通过);中位数之和 v0 68.3 s、v2 67.1 s;
     - legacy 对真 Spark 3.5.2:**一致 93、容差内 10、不一致 0**;
     - ansi 对真 Spark 4.2.0:**一致 92、容差内 10、不一致 0**,两侧都报错 1(q84);
     - `variants`(方案 A 5 个变体,三模式各跑):**DIFF 0**(`run6/variants.md`);
     - restore:`IDENTICAL … v2 (第 9 批 h2fix …)`、`cluster alive`,集群 `b1c813f70af10a91 / 7bb19aa1cd9d8482`;
     - q2 legacy **0.35 s**(run5 0.34);q78 legacy **2.06 s**(run5 2.06)、ansi **2.36 s**(run5 2.33);Spark 方言之于原生:legacy 70.6/67.1 = **1.052**,ansi 71.0/67.1 = **1.058**(run5 为 1.045,略升 0.7pp)。
  2. **harness 四组**(run6 之后依次跑,日志分开存):
```
3.5 ansi=false: Probes: 954 in 32 groups …;schema checks: 21 pass, 0 allowlisted, 0 fail;RESULT: PASS
3.5 ansi=true : Probes: 954 in 32 groups …;schema checks: 20 pass, 1 allowlisted, 0 fail;RESULT: PASS
4.2 ansi=false: Probes: 954 in 32 groups …;schema checks: 21 pass, 0 allowlisted, 0 fail;RESULT: PASS
4.2 ansi=true : Probes: 954 in 32 groups …;schema checks: 20 pass, 1 allowlisted, 0 fail;RESULT: PASS
```
  3. **拆分提交**(不 push,按 audit 9.10 的推荐顺序):
```
257bb1d2b19 [Feature] Support bround and ceil/floor with a scale, and round a Spark DOUBLE by its decimal form   (24 files, +2312/−72)
c0435ef4c05 [BugFix] Keep a Spark aggregate whose argument can raise above the join in the aggregate push down      (6 files, +558/−2)
488af68e769 [Doc] Document bround, ceil/floor with a scale and the decimal rounding of round in the Spark dialect  (docs/en)
ed0583bc69c [BugFix] Fix the TimeWatcher race that hides the error of a failed query                               (4 files)
```
- 门禁回顾:先红 H1–H21 全部按期望;h1fix 阶段 9.3 326/0、be-ut 126 PASSED、wide 5079/0 与 452/0、checkstyle 0、部署;L9 修复后 H20 round 1 先红、H21 只一条红、单类探针 1/0(2.1 s)与 29/0、26 类 h2-green **402/0**、h2-wide **440 类 6323 条 0 失败**、checkstyle 0、部署 h2fix、9.7 六个 test/sql 全 OK、四组 harness 全 PASS、run6 全部门禁通过。
- 下一步:按 CHANNEL 自动派发,继续每 10 分钟读 notes-b9,等"整改"或后续批次。
- 需要决定:审计材料(`toggle-fixes-h.py`、`cycle.sh`、`b9/gen_b9.py`、`audit-b9.md`)未提交,由需求负责人定。
- 已读 notes 到:N23

## 2026-11-20 17:39 完成(审查通过)
- 进度:100%,当前步骤:第 9 批审查通过,保持现状待命
- 做了:已读 N24——`review-b9-r1.md` 结论通过,README 已标第 9 批 ✅;审计材料继续留在 `drafts-p2/` 不提交;push 由需求负责人去问人,**我不 push**;没有后续批次前保持现状。
- 下一步:待命,继续每 10 分钟读 notes-b9,等"整改"或后续批次。
- 需要决定:无
- 已读 notes 到:N24

## 2026-11-20 23:27 已停(转入第 10 批)
- 进度:100%,当前步骤:第 9 批审查通过;按 N25 转入第 10 批
- 做了:已读 N25——第 10 批开工,人定"按这个分法":A3(外表惰性重试读不到懒读列)是缺陷要修,B1/B4 写已知边界,并把 `FILES()` 退回原生解析写进文档;施工说明 `batch10-ext.md`,实施 prompt `IMPLEMENT-PROMPT-b10.md`,基线 `ed0583bc69c`(标签 `spark-p2-b9-done`)。已新建 `progress-b10.md` 并写入首条"进行中",定时读取切到 notes-b10(5 分钟)。审计交付前源码冻结。
- 下一步:等 notes-b10 的"审计交付"。
- 需要决定:无
- 已读 notes 到:N25(notes-b9)
