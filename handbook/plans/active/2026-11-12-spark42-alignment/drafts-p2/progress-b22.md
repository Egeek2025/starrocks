# 第 22 批进度(只在末尾追加)

## 2026-12-16 21:37 开始
- 状态:进行中
- 进度百分比:5%
- 当前步骤:第 1 步 同步(cycle.sh sync)
- 做了:读 notes-b22 N1、N2,audit-b22 第 10、11 节;范围:新增 BE `spark_array_*`(仅 FLOAT/DOUBLE,按 Spark 3.5/4.2 版本分别对齐),array_except/arrays_overlap 只对浮点元素放开,原生不动;撤改项 V1–V6(后端 V1–V3、前端 V4–V6)
- 下一步:sync → be-ut ArrayFunctionsTest(绿)→ revert-be V1–V3(红)→ fe-ut → revert V4–V6 → checkstyle → 构建部署 b22fix → sql-record/回放 → harness
- 需要决定:无(部署默认放行)
- 已读 notes 到:N2

## 2026-12-16 21:57 第 2 步 BE 单测绿
- 状态:进行中
- 进度百分比:15%,当前步骤:第 3 步 revert-be V1–V3
- 做了:sync + sync --check(141 文件 sha256 一致);`be-ut "ArrayFunctionsTest.*" b22-be-green`:rc=0,[ PASSED ] 151 tests,0 FAILED(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-b22-be-green.log)
- 下一步:revert-be V1、V2、V3,逐项要求 RED 且 REVERTED 为空
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-16 22:10 第 3 步 revert-be V1–V3 全部变红
- 状态:进行中
- 进度百分比:25%,当前步骤:第 4 步 FE 单测(绿)
- 做了:revert-be 逐项结果:
  - V1(ArrayFunctionsTest.spark_array*):4 个用例 FAILED,REVERT-BE OK
  - V2(distinct/intersect_except by_version):2 个 FAILED,REVERT-BE OK
  - V3(arrays_overlap by_version):1 个 FAILED,REVERT-BE OK
  - 三轮恢复后均 SYNC OK(141 文件 sha256 一致)
- 下一步:fe-ut 10 个类(含 SparkFunctionSemanticsTest、SparkFunctionDispositionTest);之后 revert V4–V6
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-16 22:13 第 4 步 FE 单测绿
- 状态:进行中
- 进度百分比:40%,当前步骤:第 5 步 revert V4–V6
- 做了:fe-ut 10 个类 rc=0,共 134 例全过(BUILD SUCCESS):SparkB22ArraySetsTest 5、SparkFunctionSemanticsTest 12、SparkFunctionDispositionTest 3、SparkFunctionAlignmentTest 34、SparkFunctionAlignmentGuardTest 6、SparkVersionAlignmentTest 34、SparkFunctionTest 6、SparkB21FloatKeysTest 5、SparkB16LeftoversTest 13、SparkP0FunctionsTest 16
- 下一步:revert V4/V5/V6(各需 RED)→ checkstyle → build b22fix → deploy b22fix → status
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-16 22:29 第 5–7 步通过,已部署 b22fix
- 状态:进行中
- 进度百分比:55%,当前步骤:第 8 步 test/sql(sql-record + 回放)
- 做了:
  1. revert V4:SparkB22ArraySetsTest 2 Errors → RED,REVERT OK;V5:1 Failure → RED;V6:1 Failure → RED;三轮恢复后 SYNC OK
  2. checkstyle:0 violations,BUILD SUCCESS
  3. build b22fix 成功;deploy b22fix:FE_CORE **09c4fac2a6584e63**,BE **ca86d22dd06352ec**(两者都变);status 集群与之一致,进程启动时间 22:28:09/22:28:19
- 下一步:sql-record test_spark_b22_array_sets → 回放 b22/b21/b16/b15/b18 → 核对 R 与 T 注释(K1、K2、原生对照)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-16 22:31 暂停(STOP):末尾原生对照与 T 注释不一致
- 状态:暂停(STOP),等需求负责人
- 进度百分比:65%,当前步骤:第 8 步 test/sql 核对 R 与 T 注释
- 做了:
  1. sql-record sql/test_spark_b22_array_sets:rc=0,`1 OK`,R 已生成;随后回放 5 组全部 `1 OK`(test_spark_b22_array_sets、b21_float_keys、b16_leftovers、b15_leftovers、b18_semantics)
  2. K1 嵌套元素:录到 `[[0.0], [-0.0]]` 与 `[{0.0}, {-0.0}]`,与期望一致(已知差异)
  3. K2:两条都是 `[UNRESOLVED_ROUTINE]`,消息含 `FLOAT and DOUBLE`(arrays_overlap、array_except),与期望一致
  4. **末尾原生对照不一致**,原文如下:
```
T 注释(末尾):
-- The default dialect keeps the native functions (batch 22 does not change them, audit-b22.md 4.1): array_distinct keeps
-- the first of -0.0 and 0.0 and every NaN, array_contains does not find a NaN. Expect [-0, nan, nan] 0
set sql_dialect = 'starrocks';
select array_distinct([cast(nz as double), cast(z as double), cast(n as double), cast(n as double)]), array_contains([cast(n as double)], cast(n as double)) from t22;

R 录到:
-- result:
[-0,null]	1
```
  - 期望 `[-0, nan, nan]` 与 `0`;实际 `[-0,null]` 与 `1`(array_distinct 只留下一个 NaN,array_contains 找到了 NaN)
  - 其余 K3、4.2 各条、F1/F2/C1/C4/P1/R1/M1/F3 与 T 注释一致;原生对照之外的 R 未发现差异
- 下一步:等 notes-b22 决定(是 T 注释/审计 4.1 的预期有误,还是原生行为与预期不符);harness 未跑
- 需要决定:上述原生对照的两处差异如何处理;我没有改 T/R
- 已读 notes 到:N2

## 2026-12-16 22:44 读 N3:原生对照是测试写法问题,重录并继续
- 状态:进行中
- 进度百分比:70%,当前步骤:重录 test_spark_b22_array_sets 并核对末尾
- 做了:读 N3:原生把字符串 'NaN' 转 DOUBLE 得 NULL,末尾对照实际比的是 NULL,不是代码缺陷;负责人已改 T(新建 t22d,用 Spark 方言 INSERT ... SELECT 写入 DOUBLE,再在原生方言读),本机实测原生得到 [-0,nan,nan] 与 0。按指示重录;入口不允许覆盖已有 R,我把刚录的 R 备份到 job tmp(b22-R-before-rerecord)后移走再录
- 下一步:sql-record → 核对末尾一行是否为 [-0,nan,nan]\t0、其余不变 → 回放 5 组 → harness(N2 的 4 个组)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 22:45 重录通过,开始回放与 harness
- 状态:进行中
- 进度百分比:78%,当前步骤:回放 5 组 → harness
- 做了:重录 test_spark_b22_array_sets rc=0 `1 OK`;末尾为 `[-0,nan,nan]\t0`,`diff` 与旧 R 只差新增的 t22d 段(CREATE/INSERT/原生读/drop),其余未变;旧 R 备份在 job tmp
- 下一步:回放 b22/b21/b16/b15/b18 → harness `--only b22_array_sets,collect,p0_functions,p1_functions` 3.5/4.2
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 22:50 第 8 步完成,停在拆分提交前
- 状态:等待需求负责人(allowlist 的 b22_nested 行由负责人加;停在拆分提交前)
- 进度百分比:95%,当前步骤:第 8 步完成
- 做了:
  1. 回放 5 组全部 `1 OK`:test_spark_b22_array_sets、b21_float_keys、b16_leftovers、b15_leftovers、b18_semantics
  2. harness `--only b22_array_sets,collect,p0_functions,p1_functions`:
     - 3.5:b22_array_sets FAIL p16 a0 e0;collect PASS p8; p0_functions PASS p50 a2 e9;p1_functions PASS p24 a8 e11
     - 4.2:b22_array_sets FAIL p16 a0 e0;collect PASS p8; p0_functions PASS p47 a1 e13;p1_functions PASS p25 a8 e10
     - 两版唯一的非 allowlist 差异都是已知的 `b22_nested`(LEGACY/CORRECTED 各一条,共 4 行待加 allowlist):
```
[FAIL] b22_nested  group=b22_array_sets side=sr
  {"row": 0, "column": "CAST(array_distinct(array(array(z), array(nz))) AS STRING)", "type": "string",
   "spark": "'[[0.0]]'", "starrocks": "'[[0.0], [-0.0]]'"}
```
     - 其余 b22_* 探针全部一致
- 下一步:等需求负责人审查;allowlist 的 4 行由负责人加;之后按 §10.9 的 5 个提交建议拆分
- 需要决定:allowlist 与提交放行
- 已读 notes 到:N3

## 2026-12-16 23:51 读 N4:补 allowlist 并拆 5 个提交
- 状态:进行中
- 进度百分比:98%,当前步骤:拆分提交
- 做了:按 N4 补 allowlist:3.5/4.2 各跑一次 `--update-allowlist`,只新增 4 行 b22_nested(两版 × LEGACY/CORRECTED);reason 统一改为指定文本;补后两版再跑 `--only b22_array_sets` 均 PASS(p16 a1 e0)。按 §10.9 拆 5 个提交
- 下一步:逐个提交并贴哈希与文件数
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-16 23:51 按 §10.9 拆成 5 个提交(未 push)
- 状态:等待需求负责人审查提交
- 进度百分比:99%,当前步骤:提交完成
- 做了:
  1. `6c1fa03f287` [Enhancement] Add Spark array set and search functions for FLOAT/DOUBLE (BE) — **4 文件**:array_functions.h、array_functions.tpp、array_functions_test.cpp、gensrc/script/spark_functions.py
  2. `d88f61eebc1` [BugFix] Spark dialect: array set functions and searches of FLOAT/DOUBLE follow Spark (FE) — **8 文件**:FunctionSet、SparkFunctionRewriter、SparkCollectionFunctions、SparkFunctionAlignment、SparkFunctionCatalog、gen_function_catalog.py、function_status.csv、SparkB22ArraySetsTest
  3. `6fe36b3aad7` [UT] SQL test and harness probes for Spark array set functions — **4 文件**:test_spark_b22_array_sets 的 T/R、b22_array_sets.sql、allowlist.csv(4 行 b22_nested)
  4. `04487f7e1f3` [Doc] Spark dialect: array set functions of FLOAT/DOUBLE — **1 文件**
  5. 〔本提交〕[Doc] Record the batch 22 audit material — toggle-fixes-v.py、cycle.sh、audit-b22.md、progress-b22.md
  - 每个提交说明末尾都有 `Co-Authored-By: Claude Code <noreply@anthropic.com>`
  - 未 push;根目录的 `BE/`、`partitioned_db/` 等无关未跟踪文件未带
- 下一步:等需求负责人审查这五个提交
- 需要决定:无
- 已读 notes 到:N4
