# 第 24 批进度(只在末尾追加)

## 2026-12-17 09:44 开始
- 状态:进行中
- 进度百分比:5%
- 当前步骤:第 1 步 同步(cycle.sh sync)
- 做了:读 notes-b24 N1 与 audit-b24 第 13 节(只按第 13 节执行);范围:Spark 方言 `size`/`cardinality` 对 `array(...)`/`map(...)` 构造器,分析期按列的真实类型判断是否折叠,只在 Spark 也会折叠时返回个数,否则照常构造(重复键按 Spark 报 DUPLICATED_MAP_KEY);只改 fe-core;撤改项 W1–W8
- 下一步:sync → fe-ut 8 个类(绿)→ revert W1–W8(红)→ checkstyle → build b24fix → deploy b24fix(默认放行)→ status → sql-record/回放 → harness(b24_size_constructor,b16_leftovers;3.5/4.2 × ansi 关/开)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-17 09:46 暂停(STOP):FE 单测 1 个 Error
- 状态:暂停(STOP),等需求负责人
- 进度百分比:15%,当前步骤:第 2 步 FE 单测(直接跑 8 个类,未先跑 be-ut——本批只改 fe-core,audit 13.9 也没有 be-ut 步)
- 做了:sync + sync --check(144 文件 sha256 一致);fe-ut 8 个类 rc=1,92 例中 1 Error,其余 7 个类全过。原文:
```
fe-ut b24-fe-green 开始 2026-12-17 09:44:24,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b24-fe-green.log
rc=1
Tests run: 5, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 3.087 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkB24SizeConstructorTest
Errors: 
  SparkB24SizeConstructorTest.testSideEffectFreeElementsFold:102->assertFolded:68->output:63->SparkTestBase.analyzeSuccess:119 » Semantic Getting analyzing error from line 1, column 12 to line 1, column 66. Detail message: Map key doesn't support type: struct<`a` double>.
Tests run: 92, Failures: 0, Errors: 1, Skipped: 0
BUILD FAILURE
```
- 定位(只读):失败行 `select size(map(named_struct('a', tf), 1, named_struct('a', tf), 2)) from tall`(第 102 行;下一行 `struct(tf)` 同类)。SR 的 map 分析本身不接受 struct 键(`Map key doesn't support type`),在 size 钩子折叠之前就报错;Spark 支持 struct 键。与折叠判定无关,属类型支持差异
- 下一步:等 notes-b24 决定(删掉/改这两个用例,或按已知不支持的类型处理);W1–W8 撤改、checkstyle、构建都未跑
- 需要决定:上面两个 struct 键用例如何处理;13.9 未预料到 SR 不支持 struct 键
- 已读 notes 到:N1

## 2026-12-17 09:57 读 N2:回归已修,从 sync 重跑
- 状态:进行中
- 进度百分比:18%,当前步骤:第 1 步同步(重跑)
- 做了:读 N2/audit 13.13:键是 array/map/struct 构造器的 map 改回解析期判定(`foldsAsWritten`);第 102、103 行断言保留;新增 `testConstructorKeysAreDecidedAtParseTime`、撤改项 W9、T 新增 3 条、探针新增 b24_nested_arr_key;按人定"剩余差异都接受"处理
- 下一步:sync → fe-ut 8 个类 → revert W1–W9 → checkstyle → build b24fix → deploy → status → sql-record 与回放 → harness
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 10:02 第 2 步 FE 单测绿
- 状态:进行中
- 进度百分比:30%,当前步骤:第 3 步 revert W1–W9
- 做了:sync + sync --check(144 文件一致);fe-ut 8 个类 rc=0,93 例全过(BUILD SUCCESS):SparkB24SizeConstructorTest 6、SparkB16LeftoversTest 13、SparkVersionAlignmentTest 34、SparkOutputColumnNameTest 14、SparkFunctionDispositionTest 3、SparkB22ArraySetsTest 5、SparkFunctionSemanticsTest 12、SparkFunctionTest 6
- 下一步:revert W1–W9(各需 RED)→ checkstyle → build b24fix → deploy b24fix → status
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 10:27 第 3–5 步通过,已部署 b24fix
- 状态:进行中
- 进度百分比:55%,当前步骤:第 6 步 test/sql(sql-record + 回放)
- 做了:
  1. revert W1–W9:每条 RED,REVERT OK(每轮恢复后 SYNC OK 144 文件一致);W9 撤掉时 SparkB24SizeConstructorTest 2 Errors
  2. checkstyle:0 violations,BUILD SUCCESS
  3. build b24fix 成功;deploy b24fix:FE_CORE **4fa989551439dd4d**,BE **ca86d22dd06352ec**(BE 未变,本批只改 fe-core);status 集群一致
- 下一步:sql-record test_spark_b24_size_constructor → 回放 b24/b16/b15/b18/b22 → 核对 R 与 T(b24_subq_add 应为 2,原生末行 1 1)-> harness
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-17 10:32 暂停(STOP):R 与 T 注释在 ANSI 段两条不一致
- 状态:暂停(STOP),等需求负责人
- 进度百分比:65%,当前步骤:第 6 步 test/sql 核对 R 与 T
- 做了:
  1. sql-record test_spark_b24_size_constructor:rc=0 `1 OK`;回放 5 组全部 `1 OK`(b24、b16、b15、b18、b22)
  2. 已核对:`b24_subq_add` 四段都是 2(与已知差异一致);原生末行 `1 1`;各 DUPLICATED_MAP_KEY/ARITHMETIC_OVERFLOW/两条 Map key doesn't support type 与注释一致
  3. **两条不一致**(3.5 与 4.2 的 ANSI 段各一组,共 4 处):
```
T(3.5 ANSI,第 145、147 行;4.2 ANSI 同):
-- b24_arr_cast_str: the array is built and the CAST raises: error CAST_INVALID_INPUT
select size(array(cast(s as int))) from t24;
-- b24_arr_div: the array is built and the division raises: error DIVIDE_BY_ZERO
select size(array(i / 0)) from t24;

R(第 274、278 行,4.2 段第 558、562 行):
select size(array(cast(s as int))) from t24;
-- result:
1
select size(array(i / 0)) from t24;
-- result:
1
```
  - 即 ANSI 下两条都返回 1,没有报 CAST_INVALID_INPUT / DIVIDE_BY_ZERO;与 audit 13.2(ANSI 的 CAST 不算无副作用、应构造并求值报错)和 T 注释不符
  - 非 ANSI 段同两条是 1、1,与 T 一致
- 下一步:等 notes-b24 判断(是实现的折叠/求值问题,还是 T/audit 预期问题);harness 未跑,未改 T/R
- 需要决定:上述两处 ANSI 行为如何处理
- 已读 notes 到:N2

## 2026-12-17 10:40 读 N3:构造数组被原生优化器折叠的问题已修,从 sync 重跑
- 状态:进行中
- 进度百分比:68%,当前步骤:第 1 步同步(重跑)
- 做了:读 N3/audit 13.14:分析期判定正确,但 `FoldConstantsRule.constArrayLength` 把 `array_length(数组构造器)` 直接折成元素个数;改为 Spark 方言"构造"的数组用 `cardinality`(同一个 BE 函数,优化器不折),`array_size(array(...))` 一并修,原生未动;新增 `testBuiltArraysAreEvaluated`、W10,T 新增 4 条、探针新增 b24_array_size
- 下一步:sync → fe-ut 8 个类 → revert W1–W10 → checkstyle → build/deploy b24fix → 备份并移走旧 R 后 sql-record → 核对 → 回放 → harness
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-17 10:43 暂停(STOP):FE 单测 2 个 Failure(assertBuilt 未认 cardinality)
- 状态:暂停(STOP),等需求负责人
- 进度百分比:70%,当前步骤:第 2 步 FE 单测(第三次重跑)
- 做了:sync + sync --check(145 文件一致);fe-ut 8 个类 rc=1,94 例中 2 Failures,其余全过。原文:
```
fe-ut b24-fe-green3 开始 2026-12-17 10:40:42,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-b24-fe-green3.log
rc=1
Tests run: 7, Failures: 2, Errors: 0, Skipped: 0, Time elapsed: 3.850 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.SparkB24SizeConstructorTest
Failures: 
  SparkB24SizeConstructorTest.testCastsFoldOutsideAnsiOnly:152->assertBuilt:78 select size(array(cast(ta as int))) from tall: cardinality([cast(spark_string_to_int_ansi(`test`.`tall`.`ta`) as int)]) ==> expected: <true> but was: <false>
  SparkB24SizeConstructorTest.testComputedElementsBuildTheConstructor:127->assertBuilt:78 select size(array(map(tf + 0, 1, tf + 0, 2))) from tall: ifnull(cardinality([spark_map_from_arrays([`test`.`tall`.`tf` + 0,`test`.`tall`.`tf` + 0], [1,2], 0, false)]), cast(-1 as int)) ==> expected: <true> but was: <false>
Tests run: 94, Failures: 2, Errors: 0, Skipped: 0
BUILD FAILURE
```
- 定位(只读):两处都是 `assertBuilt` 只接受文本里出现 `array_length(` 或 `map_size(spark_map_from_arrays(`,而 N3 之后"构造"的数组改用 `cardinality(`(13.14);辅助方法没跟着改
- 下一步:等 notes-b24 改测试辅助(或确认是否应保留 array_length);W1–W10、checkstyle、构建都未跑
- 需要决定:`assertBuilt` 如何接受 `cardinality(`(测试侧)
- 已读 notes 到:N3

## 2026-12-17 10:50 读 N4:assertBuilt 已改,从 sync 重跑
- 状态:进行中
- 进度百分比:70%,当前步骤:第 1 步同步(重跑)
- 做了:读 N4:定性为测试辅助没跟上(`assertBuilt` 只认 `array_length(`);负责人已改为认 `cardinality(` 或 `map_size(spark_map_from_arrays(`
- 下一步:sync → fe-ut → W1–W10 → checkstyle → build/deploy b24fix → 备份并移走旧 R 后 sql-record → 核对 → 回放 → harness
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-17 10:55 第 2 步 FE 单测绿(第四次)
- 状态:进行中
- 进度百分比:75%,当前步骤:第 3 步 revert W1–W10
- 做了:sync(145 文件)+ fe-ut 8 个类 rc=0,94 例全过(BUILD SUCCESS);SparkB24SizeConstructorTest 7 例
- 下一步:revert W1–W10 → checkstyle → build b24fix → deploy → status → 重录/回放 → harness
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-17 11:18 暂停(STOP):build b24fix 因 stage 已存在被拒
- 状态:暂停(STOP),等需求负责人
- 进度百分比:80%,当前步骤:第 4 步 构建(被入口拒绝)
- 做了:
  1. revert W1–W10:全部 RED,每轮 REVERT OK;W9 2 Errors、W10 3 Failures
  2. checkstyle:0 violations,BUILD SUCCESS
  3. `build b24fix` 被拒,原文:
```
== build b24fix ==
STOP: stage/b24fix 已存在,换个名字
STOP: build
```
  - 原因:上一轮(N3 之前)已经用 b24fix 这个名字构建过,stage 不能覆盖;当前集群还跑着那次构建(FE 4fa989551439dd4d / BE ca86d22dd06352ec)
- 下一步:等 notes-b24 定新的构建名(按惯例可 b24fix2),以及 deploy 是否也用新名字;不允许覆盖时我不删 stage
- 需要决定:构建/部署用哪个名字;是否清理旧的 stage/b24fix
- 已读 notes 到:N4

## 2026-12-17 11:20 读 N5:构建名改为 b24fix2
- 状态:进行中
- 进度百分比:82%,当前步骤:第 4 步 build b24fix2 → deploy b24fix2 → status
- 做了:读 N5:用新名字 b24fix2 构建并部署,旧 stage/b24fix 保留;W1–W10 与 checkstyle 已通过,不重跑
- 下一步:build/dispatch(部署默认放行)→ 备份并移走旧 R 后 sql-record → 核对 → 回放 → harness
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-17 11:27 b24fix2 已部署,重录通过
- 状态:进行中
- 进度百分比:85%,当前步骤:第 6 步 test/sql 回放与 harness
- 做了:build b24fix2 + deploy b24fix2:FE_CORE **36e7ebd2653efb45**,BE **ca86d22dd06352ec**(BE 未变);status 一致。旧 R 备份到 job tmp 后移走,重录 test_spark_b24_size_constructor rc=0 `1 OK`;核对:
  - ANSI 段 `size(array(cast(s as int)))` → `[CAST_INVALID_INPUT]`,`size(array(i / 0))` → `[DIVIDE_BY_ZERO]`(两版本,共 4 处)
  - 新增 `b24_array_size` 非 ANSI `2 1`;ANSI `array_size(array(i / 0))`、`cardinality(array(i / 0))`、`size(map(1, array(i / 0)))` 都报 `[DIVIDE_BY_ZERO]`
  - 原生末行 `1 1`
- 下一步:回放 5 组 → harness `--only b24_size_constructor,b16_leftovers` 3.5/4.2 × ansi 关/开
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-17 11:32 暂停(STOP):harness 在 ANSI 开时 b16_leftovers 有 6 条差异
- 状态:暂停(STOP),等需求负责人
- 进度百分比:92%,当前步骤:第 6 步 harness(3.5/4.2 × ansi 关/开各一次)
- 做了:
  1. 回放 5 组全部 `1 OK`:test_spark_b24_size_constructor、b16_leftovers、b15_leftovers、b18_semantics、b22_array_sets
  2. harness ansi=false:3.5 与 4.2 都 `RESULT: PASS`(b16_leftovers PASS p43 a5 e15 / p40 a5 e18;b24_size_constructor PASS p25 a0 e7)
  3. harness ansi=true:b24_size_constructor 两版都 PASS(p17 a0 e15),但 **b16_leftovers FAIL**,两版各 6 条非 allowlist 差异(LEGACY/CORRECTED 相同):
```
[FAIL] b16_nz_mul            spark '-0.0'  vs sr '0.0'    (CAST((f * -1) AS STRING))
[FAIL] b16_nz_mul_pos        spark '-0.0'  vs sr '0.0'    (CAST(((f * 0.0) * -1) AS STRING))
[FAIL] b16_nz_float          spark '-0.0'  vs sr '0.0'    (CAST((CAST(f AS FLOAT) * -1) AS STRING))
[FAIL] b16_cs_decimal_text   spark '[0.00000000]' vs sr '[0E-8]'
[FAIL] b16_cs_interval       spark "[INTERVAL '1' DAY]" vs sr_error "Spark SQL syntax is not supported yet: INTERVAL value outside of date +/- interval"
[FAIL] b16_mget_subquery     spark [["a"]] vs sr_error "[DUPLICATED_MAP_KEY] Duplicate map key 0 ... BE:11001"
```
  - `b16_size_constructor`、`b16_map_column_key`(audit 明确要求 ANSI 下也一致的两条)两版都通过
  - 其余 6 条看起来与 size 折叠无关(负零乘法、DECIMAL 文本、INTERVAL、mget 子查询),但按 N1"任何不一致贴出来 STOP",未加 allowlist、未继续
- 下一步:等 notes-b24 判断这 6 条是既有 ANSI 差异(是否需要 allowlist)还是本批回归;停在拆分提交前
- 需要决定:上述 6 条怎么处理
- 已读 notes 到:N5

## 2026-12-17 11:37 读 N6:补 allowlist(24 行),harness 全过,停在拆分提交前
- 状态:等待需求负责人审查(停在拆分提交前)
- 进度百分比:97%,当前步骤:第 6 步完成
- 做了:
  1. 按 N6 补 allowlist:3.5、4.2 各跑一次 `--only b16_leftovers --ansi true --update-allowlist`,只新增 24 行(6 探针 × 两版 × LEGACY/CORRECTED),`git diff` 24 insertions / 0 deletions
  2. reason:前 5 个探针照抄各自 ansi=false 行的 reason;b16_cs_decimal_text 用 N6 指定文本
  3. 补后 3.5、4.2 各再跑 `--only b24_size_constructor,b16_leftovers --ansi true`:`RESULT: PASS`(b16_leftovers p41 a6 e16 / p37 a6 e20;b24_size_constructor p17 a0 e15)
  4. 此前 ANSI 关两版也已 PASS
- 下一步:等需求负责人审查;allowlist 进拆分提交的第 2 个提交,然后按 §10.9 拆 4 个提交
- 需要决定:拆分提交放行
- 已读 notes 到:N6

## 2026-12-17 11:52 按 N7 拆成 4 个提交(未 push)
- 状态:等待需求负责人审查提交
- 进度百分比:99%,当前步骤:提交完成
- 做了:
  1. `4744b7ec7c9` [BugFix] Spark dialect: size of an array/map constructor folds only when Spark folds it (FE) — **7 文件**:SparkConstructorSize(新)、SparkCollectionFunctions、SparkDialectHooks、SparkFunctionRewriter、SparkMathAggFunctions、SparkB24SizeConstructorTest(新)、golden/function_status.csv
  2. `c71d01411a9` [UT] SQL test and harness probes for the size of a Spark constructor — **4 文件**:test/sql/test_spark_b24_size_constructor 的 T/R、probes/b24_size_constructor.sql、diff/allowlist.csv(24 行,ansi=true)
  3. `00a7190465d` [Doc] Spark dialect: when the size of a constructor is folded — **1 文件**
  4. 〔本提交〕[Doc] Record the batch 24 audit material — toggle-fixes-w.py、cycle.sh、audit-b24.md、progress-b24.md
  - 每个提交说明末尾都有 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`;未 push
  - 按 N7 用显式路径 `git add`,每个提交前核对 `git diff --cached --stat`;cycle.sh 只有 W 项、docs 只有 size/cardinality/array_size 一段,未见第 25 批的 X 项或无关内容;根目录无关未跟踪文件未带
- 下一步:等需求负责人审查这四个提交
- 需要决定:无
- 已读 notes 到:N7
