# 第 28 批进度(只在末尾追加)

## 2026-12-17 17:55 开始
- 状态:进行中
- 进度百分比:5%
- 当前步骤:第 1 步 同步(cycle.sh sync)
- 做了:读 notes-b28 N1 与 audit-b28 第 5 节(4、6、7 节);范围:B0(Spark 方言 percentile 非字面量百分比在 FE 折叠或拒绝,不再交 BE)、B1–B7(bool_or 等全 NULL 组、整数转 BINARY、contains 等参数、split、mod、count()、窗口 any_value);已知差异文档(en/zh)与探针 known_diffs.sql;撤改项 B0a–B0d、B1–B7
- 安全:percentile_cont(pi() / 2) 只在 b28fix 部署并核对制品之后才跑一行,其他非字面量百分比写法与原生方言一律不跑
- 下一步:sync → fe-ut 18 个类(绿)→ revert B0a–B0d、B1–B7(红且方法吻合)→ checkstyle → build/deploy b28fix → 部署后核对 → sql 录制/回放 → 回放子集 → harness 与 allowlist
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 18:07 暂停(STOP):FE 单测 2 个失败(SparkB28ReplayDefectsTest)
- 状态:暂停(STOP),等需求负责人
- 进度百分比:15%,当前步骤:第 2 步 FE 单测(17 个类;SparkB15LeftoversTest 不存在,已从列表去掉)
- 做了:sync + sync --check(157 文件 sha256 一致);fe-ut 17 个类 rc=1,238 例中 1 Failure + 1 Error,其余 16 个类全过。原文:
```
fe-ut b28-fe-green 开始 2026-12-17 17:55:24,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b28-fe-green.log
rc=1
Tests run: 11, Failures: 1, Errors: 1, Skipped: 0, Time elapsed: 3.477 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkB28ReplayDefectsTest
Failures: 
  SparkB28ReplayDefectsTest.testNativePercentileAggregatesTakeLiteralParameters:102->SparkTestBase.analyzeFail:129 Spark SQL syntax is not supported yet: data type largeint ==> expected: <true> but was: <false>
Errors: 
  SparkB28ReplayDefectsTest.testAnyValueOverAWindowIsFirstValue:195->SparkTestBase.analyzeSuccess:118->SparkTestBase.parseOne:114 » SparkUnsupported Spark SQL syntax is not supported yet: Any_value [any_value(v1)]
Tests run: 238, Failures: 1, Errors: 1, Skipped: 0
BUILD FAILURE
```
- 定位(只读):
  1. `testNativePercentileAggregatesTakeLiteralParameters:102` 用 `select percentile_approx(cast(v1 as largeint), pi() / 4) from t0`;Spark 方言不接受 `cast(... as largeint)`(`SparkExprBuilder` 第 1895 行 `unsupported("data type " + type.getText())`),在到达 percentile 参数检查前就报 `data type largeint`。另一类同问题:`SparkPercentileApproxAlignmentTest` 用原生方言建 `tspark_pct` 表的 LARGEINT 列
  2. `testAnyValueOverAWindowIsFirstValue:195` 的 `analyzeSuccess("select any_value(v1) from t0")` 报 `SparkUnsupported ... Any_value [any_value(v1)]`:grammar 里聚合形式(无 OVER)走 `#any_value` 备选,`SparkExprBuilder` 没有 `visitAny_value`(只有 `over (...)` 走 functionCall 被 rewriteAnyValue 处理),于是 `SparkAstBuilder.visitChildren` 抛 unsupported
  - 两处看起来是测试/实现遗漏,与 audit §2.9 "聚合形式保持原生 any_value" 不一致
- 下一步:等 notes-b28 决定;revert B0a–B0d、B1–B7、checkstyle、构建都未跑
- 需要决定:上面两处是测试写法问题还是代码缺口
- 已读 notes 到:N1

## 2026-12-17 18:11 读 N2:两处已改并加 B8,从 sync 重跑
- 状态:进行中
- 进度百分比:17%,当前步骤:第 1 步同步(重跑)→ 第 2 步 FE 单测(17 个类)
- 做了:读 N2:B0d 测试改用本类 `@BeforeAll` 建的 `tb28_wide`(LARGEINT、DECIMAL(50,10) 列);新增 B8 `visitAny_value`(聚合用原生 any_value)、新测试 `testAnyValueAggregateIsParsed`;`IGNORE NULLS` 聚合形式仍报 window only,列已知差异;撤改项为 B0a–B0d、B1–B8
- 下一步:sync → fe-ut → revert B0a–B0d、B1–B8 → checkstyle → build/deploy b28fix → 部署后核对 → sql 录制/回放 → 回放子集 → harness
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 18:16 第 2 步 FE 单测绿
- 状态:进行中
- 进度百分比:25%,当前步骤:第 3 步 revert B0a–B0d、B1–B8
- 做了:sync + sync --check(157 文件一致);fe-ut 17 个类 rc=0,239 例全过(BUILD SUCCESS),SparkB28ReplayDefectsTest 12 例
- 下一步:revert B0a B0b B0c B0d B1 B2 B3 B4 B5 B6 B7 B8 → checkstyle → build b28fix → deploy → status
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 18:42 第 3 步 revert B0a–B0d、B1–B8 全部变红(方法吻合)
- 状态:进行中
- 进度百分比:40%,当前步骤:checkstyle → build b28fix → deploy → status
- 做了:12 项逐项 RED 且失败方法吻合:B0a testUnfoldablePercentageIsRejected(+testPercentileFunctionFoldsThePercentage);B0b testPercentileFunctionFoldsThePercentage;B0c testPiAndEAreFolded(+同);B0d testNativePercentileAggregatesTakeLiteralParameters;B1 testBooleanAggregatesAreMaxAndMinOfBoolean;B2 testIntegralCastToBinaryIsBigEndian;B3 testStringPredicateOperandsAreSparkStrings;B4 testSplitOfTheEmptyString;B5 testModIsTheRemainder;B6 testCountWithoutArgumentsIsAnError;B7 testAnyValueOverAWindowIsFirstValue;B8 testAnyValueAggregateIsParsed;每轮 REVERT OK、SYNC OK(157 文件一致)
- 下一步:checkstyle → build b28fix → deploy b28fix(默认放行)→ status → 部署后安全探针 percentile_cont(pi()/2) → sql 录制/回放 → 回放子集 → harness 与 allowlist
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 18:50 暂停(STOP):sql-record 失败(T 末尾未切回 starrocks 方言)
- 状态:暂停(STOP),等需求负责人
- 进度百分比:55%,当前步骤:第 5 步 sql-record(部署后核对与安全探针已通过)
- 做了:
  1. checkstyle:0 violations;build b28fix + deploy b28fix:FE_CORE **90ddc5f65d4dfbf1**,BE **ca86d22dd06352ec**(未变),status 一致,FE 进程 18:47:32
  2. 部署核对后跑安全探针(唯一一条,legacy 3.5):`select percentile_cont(pi() / 2) within group (order by id) from spark_diff.diff_edges;` → `[DATATYPE_MISMATCH.VALUE_OUT_OF_RANGE] Cannot resolve "percentile_cont(id, (pi() / 2))" ... current value = 1.5707963267948966D`(符合预期,未跑其他写法)
  3. sql-record test_spark_b28_replay_defects 失败,原文:
```
rc=1
1	FAILED (errors=1)
sql/test_spark_b28_replay_defects/T/test_spark_b28_replay_defects:test_spark_b28_replay_defects
STOP: 没有生成 R
```
  - 日志 /tmp/r5b-final-sql/cycle-record-test_spark_b28_replay_defects.log:SQL 全部执行完(含 `select percentile(id, pi() / 2) from t28;`)后,tearDown 的 `save_r_into_db` 报 `Failed to create DB/Table to save the results, please check the env!`,随后 `Unknown table 't_r_db.t_r_table'`
  - 定位(只读):T 文件末尾停在 `set spark_version = '4.2'; set spark_ansi_enabled = true;`,没有像 b24/b26 的 T 那样以 `set sql_dialect = 'starrocks';` 结束;sql-tester 的 `save_r_into_db` 在同一个会话里执行 `create table if not exists t_r_table (... STRING ... DISTRIBUTED BY HASH(file) BUCKETS 3 ...)`(测试框架的 R 表 DDL),Spark 方言解析不了,于是建表失败。测试库已被 tearDown 清理(show databases 里没有本轮 test_db_a04a…)
- 下一步:等 notes-b28 处理(疑为在 T 末尾补一行 `set sql_dialect = 'starrocks';`);之后重跑 sql-record → 对照 T 注释 → 回放子集 → harness/allowlist
- 需要决定:T 末尾是否补切回 starrocks 方言
- 已读 notes 到:N2

## 2026-12-17 18:54 读 N3:T 末尾已补,重跑 sql-record
- 状态:进行中
- 进度百分比:57%,当前步骤:重跑 sql-record test_spark_b28_replay_defects
- 做了:读 N3:T 末尾已补 `set sql_dialect = 'starrocks';` 与 `drop table t28;`;重跑 sql-record
- 下一步:sql-record → 对照 T 注释 → 回放子集 b28/replay → harness(known_diffs,b28_replay_defects,3.5/4.2 × ansi 关/开)+ allowlist
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 18:55 sql-record 通过,开始回放子集
- 状态:进行中
- 进度百分比:70%,当前步骤:回放子集(b28/replay)
- 做了:sql-record test_spark_b28_replay_defects rc=0 `1 OK`;R 与 T 注释逐条一致(含 B0 pi()/2 VALUE_OUT_OF_RANGE、pi()/4=8.068583470577035、percentile(id,1.5) VALUE_OUT_OF_RANGE、sqrt(0.25) not supported;B1–B7 各条;4.2 ANSI 段)
- 下一步:回放子集 s35/s42a 存 b28/replay → 与 b27fix 基线比较(3.5 不得低于 1040,4.2 不得低于 1205;逐条核对 §5 指定条目)→ harness 与 allowlist
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 18:59 回放子集通过,开始 harness
- 状态:进行中
- 进度百分比:82%,当前步骤:harness `--only known_diffs,b28_replay_defects`(3.5/4.2 × ansi 关/开)
- 做了:回放子集结果存 `b28/replay/s35-b28fix.*`、`s42a-b28fix.*`;总数 3.5 **1065**(b27 基线 1040)、4.2 **1233**(基线 1205),均上升;无文件一致条数下降;§5 指定条目全部 mismatch→match(group-by 39/41/53/54/56 与 s42a 35/37/49/50/52、cast 29–36 两版、string-functions 16/119 与 s42a 21–23/161、count 16 两版、operators 56 s42a)
- 下一步:harness → `--update-allowlist` 补 `nz_nan_mul_zero`(指定 reason)→ 重跑全 PASS → 停在拆分提交前
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 19:04 harness 通过,停在拆分提交前
- 状态:等待需求负责人审查(停在拆分提交前)
- 进度百分比:97%,当前步骤:第 5 节全部完成
- 做了:
  1. harness 初次:`b28_replay_defects` 4 组全 PASS;`known_diffs` 仅 `nz_nan_mul_zero` 一条非 allowlist 差异(4 组各 LEGACY/CORRECTED 各 1)
  2. `--update-allowlist` 4 组各一次:allowlist 只新增 8 行 `nz_nan_mul_zero`(3.5/4.2 × ansi false/true × LEGACY/CORRECTED),reason 统一改为指定文本
  3. 补后不带 `--update-allowlist` 复跑 4 组全部 `RESULT: PASS`(3.5 ansi=false/true:p6 a0 e4 与 p4 a0 e6,known_diffs p0 a1 e0;4.2 同)
- 下一步:等需求负责人审查;按 audit-b28 §6 拆分(含新增的 `[Doc] Spark dialect: known differences and the Chinese page`)
- 需要决定:拆分提交放行
- 已读 notes 到:N3

## 2026-12-17 19:09 按 N4 拆成 4 个提交(未 push)
- 状态:等待下一批 notes(保持巡检)
- 进度百分比:99%,当前步骤:提交完成
- 做了:
  1. `fe0a7596205` [BugFix] Spark dialect: percentile percentages, boolean aggregates, binary casts, string predicates, split, mod, count() and any_value as Spark does — **7 文件**:SparkExprBuilder、SparkConstantDouble、SparkFunctionAlignment、SparkFunctionRewriter、SparkMathAggFunctions、SparkStringFunctions、SparkB28ReplayDefectsTest(新);说明里列全 B0a–B0d、B1–B8 各一句,并写明 B0 修的是曾致 BE 段错误的路径
  2. `1693b46cd26` [UT] SQL test and harness probes for batch 28 — **3 文件**:test/sql/test_spark_b28_replay_defects 的 T/R、probes/b28_replay_defects.sql
  3. `36e3e3c5857` [Doc] Spark dialect: known differences and the Chinese page — **4 文件**:docs/en 与 docs/zh 的 Spark_sql_dialect.md、probes/known_diffs.sql、diff/allowlist.csv(8 行 nz_nan_mul_zero)
  4. 〔本提交〕[Tool] Spark dialect: batch 28 revert items and replay results — **7 文件**:plan-audit/toggle-fixes-b.py、b28/ 整个目录(4)、audit-b28.md、progress-b28.md
  - 每个提交说明末尾都有 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`;未 push;用显式路径 `git add`,提交前核对 `git diff --cached --stat`
- 下一步:无;保持巡检等第 29 批 notes
- 需要决定:无
- 已读 notes 到:N4
