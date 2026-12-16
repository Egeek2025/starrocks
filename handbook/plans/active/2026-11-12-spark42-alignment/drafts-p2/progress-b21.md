# 第 21 批实施进度

## 2026-12-15 23:27 进行中
- 进度:2%,当前步骤:10.1 sync
- 做了:读完 notes-b21 N1、audit-b21(298 行)、batch21-float-hash-group.md、b21/README.md;工作树 HEAD 76ea16d4fdc,审计代码未提交:be/src 7、be/test 3、fe main 13+2 新(SparkFloatingKeys、SparkB21FloatKeysTest)、test/sql 两个新目录、b18 的 T/R 改动、gensrc 1、toggle-fixes-t.py、function_status.csv、docs、b21/
- 下一步:cycle.sh sync、sync --check
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-15 23:27 进行中
- 进度:5%,当前步骤:10.1 sync 完成,10.2 be-ut 在跑
- 做了:`sync` + `--check`:110 文件两边一致
- 下一步:等 b21-be-green;之后 T1–T5 撤改、fe-ut、T6–T12、checkstyle、build,再做部署前性能基线(等编译与构建都结束再量,避免干扰)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-15 23:38 绿
- 进度:12%,当前步骤:10.2 be-ut 绿,T1–T5 撤改在跑
- 做了:`be-ut ...(9 个过滤器) b21-be-green`:rc=0、`[  PASSED  ] 321 tests`,0 FAILED;新增用例都跑到:ChunksSorterTest.floating_* 3、ArrayFunctionsTest.array_sort_floating 1、SparkFloatKeyTest 1、SparkMaxMinTest 2、ArrayFunctionsTest.spark_array_max 1
- 下一步:等 T1–T5 撤改;然后 fe-ut b21-fe-green
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-15 23:59 红(进行中)
- 进度:22%,当前步骤:10.3 revert-be T1–T4 完成,T5 在跑
- 做了:T1 红 3 条(floating_compare_nan_is_the_greatest、floating_sort_puts_nan_last_ascending_first_descending、floating_sort_with_many_nan_is_ordered);T2 红(略);T3 SparkFloatKeyTest.zeroNanAndNull;T4 SparkMaxMinTest.nanIsTheGreatest、windowFrameWithNan;各自 REVERT-BE OK
- 下一步:等 T5,再 fe-ut、T6–T12
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-16 00:03 绿
- 进度:30%,当前步骤:10.3 T1–T5 全部变红完成,10.4 fe-ut 在跑
- 做了:T5 ArrayFunctionsTest.spark_array_max_min_floating 红,REVERT-BE OK;T1–T5 各自恢复后与本机一致
- 下一步:等 b21-fe-green(10 个类,缺失的 SparkStatisticsEquivalentsTest 会按审计要求剔除)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-16 00:06 失败
- 进度:38%,当前步骤:10.4 fe-ut 2 个失败(都在 SparkB21FloatKeysTest),STOP
- 做了:`fe-ut ...(10 类) b21-fe-green`:Tests run 134, Failures 1, Errors 1;Log:
  `SparkB21FloatKeysTest.testJoinKeysAreNormalized:73->assertContains:59 spark_float_key( missing in PLAN FRAGMENT 0 ...`(查询 `select a.tc from tall a join tall b on a.tf = b.tf`)
  `SparkB21FloatKeysTest.testMaxMinAndArrayMaxMin:160->nativePlan ... SemanticException: 'array_max([\`test\`.\`tall\`.\`tf\`,1.0])' must be an aggregate expression or appear in GROUP BY clause.`(查询 `select max(tf), min(te), array_max([tf, 1.0]) from tall`)
- 分析:①同一张表的 self-join(a/b 两个别名)两侧列的 TableName 都是 `tall`,按 4.1"只看 TableName"判成同一关系,连接键保持原生;测试期望改写。需要定:判据是否应看别名(Relation 级)而不是 TableName,或测试改用两张表;②第 160 行的原生查询把聚合与 array_max 混在一起,SR 本身非法(与 b18 那次同类),需要拆语句
- 下一步:等需求负责人裁定;其余 132 例通过(含 DistinctAggGuardTest、SparkB18SemanticsTest、SparkFunctionSemanticsTest)
- 需要决定:上面两条(我不改代码/测试)
- 已读 notes 到:N1

## 2026-12-16 05:24 待决定(N2:停下等审计修代码与测试)
- 进度:38%,当前步骤:收到 N2,停止施工等 N3
- 做了:读 N2:①自连接键未改写是代码问题,审计查根因后修,不改测试;②聚合与 array_max 同语句是测试写错,拆两条;两处修好后 N3 写明重跑步骤;在此之前不要 sync
- 下一步:停着等 N3
- 需要决定:无(等 N3)
- 已读 notes 到:N2

## 2026-12-16 05:29 进行中
- 进度:38%,当前步骤:N3 已修,从 fe-ut 重跑
- 做了:读 N3 与 audit 10.13(根因是 QueryAnalyzer.visitJoin 丢弃 analyzeExpression 返回值;已改接住并写回 setOnPredicate,新增 T13;b18 的 ON 单比较/单 IN 问题一并修好;测试已拆两条);sync 与 fe-ut 在跑
- 下一步:fe-ut b21-fe-green2;revert T6、T13;再 T7–T12;然后 10.6 起
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 05:34 绿
- 进度:45%,当前步骤:10.13 fe-ut 绿,T6/T13/T7–T12 撤改在跑
- 做了:`sync` + `--check`:111 文件一致;`fe-ut ...(11 类) b21-fe-green2`:Tests run 135, Failures 0, Errors 0, BUILD SUCCESS(SparkB21FloatKeysTest 5、SparkB18SemanticsTest 18、DistinctAggGuardTest 6、AnalyzeJoinTest 10);QueryAnalyzerTest 类不存在,按审计要求剔除、不替换
- 下一步:等 8 项撤改结果,再 checkstyle、build、性能基线、部署
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 05:52 红
- 进度:55%,当前步骤:10.5 前端撤改全部完成,转 checkstyle/build
- 做了:T6、T13、T7、T8、T9、T10、T11、T12 八项全部 `RED SparkB21FloatKeysTest` + `REVERT OK`;t13 取自 N3 新增项
- 下一步:checkstyle、build b21fix;构建结束后量部署前性能基线(三个文件各 6 次),再 deploy
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 06:06 进行中
- 进度:60%,当前步骤:10.6/10.7 完成,部署前性能基线在跑
- 做了:`checkstyle`:rc=0、0 violations;`build b21fix`:fe-core a13aa121640fca27、fe-grammar-spark 807649df07fc4b9d、starrocks_be 8835c085760cd053(FE 与 BE 都有变化,符合期望)
- 下一步:基线(三个文件各 6 次,去掉第 1 次取中位数)完成后 deploy b21fix + status
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 06:07 已部署
- 进度:65%,当前步骤:10.8 基线完成 + 10.9 部署完成
- 做了:部署前基线(b20fix,后 5 次):perf-float-join 4.350/0.471/0.452/0.451/0.447/0.473 → 中位数 0.452 秒;perf-float-agg 4.558/3.353/3.037/3.133/3.134/3.102 → 中位数 3.133 秒;perf-sort-nan 3.454/0.652/0.671/0.618/0.667/0.657 → 中位数 0.657 秒;`deploy b21fix` 与 status 在跑
- 下一步:test/sql 两个新用例(录 R)、四个回归;harness;部署后性能复测
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 06:17 绿
- 进度:75%,当前步骤:10.10 test/sql 完成,harness 在跑
- 做了:部署 b21fix 后 status 一致(FE a13aa121640fca27、BE 8835c085760cd053;BE 06:08:10、FE 06:08:20);`sql-record` 两个新用例(b21_float_keys 15285、sort_nan 3963 字节);六个 test/sql 全 `1 OK`(两个新用例 + b18/b16/runtime_filter_nan/zonemap_nan)
  - 核对:b21_float_keys 数据检查 CAST 输出 `0.0`/`NaN`/`Infinity`;J/E/I/G/D/S/W/O/M/A 各组值与 T 注释一致(含 1-2/2-1、3-10 NaN 匹配、NOT IN 子查询的 -0 规则、GROUP BY 归一、max/min NaN、array_sort 顺序、默认方言 `-0 1`/`0 1`);display-only 差异:未 CAST 的查询里 nan/-inf 小写、array 打印 `[-1,1,2,nan]`(Spark 文本是 `NaN`/`[-1.0,1.0,2.0,NaN]`),值与注释一致
  - sort_nan:5 条注释(ASC/DESC、排序算子、TopN、FLOAT、rank、窗口 DOP、array_sort、万行归并、IEEE 对照)逐条一致
- 下一步:harness 8 组;之后部署后性能复测与 EXPLAIN 核对
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 06:23 红(harness 差异,按预期)
- 进度:82%,当前步骤:10.10 harness 完成,部署后性能复测在跑
- 做了:`hpd.sh sync` 后 8 组:
  - b21_float_keys 3.5/3.5+ansi/4.2/4.2+ansi 全部 `PASS p39 a0 e0`
  - b18_semantics 3.5:`FAIL p71 a13 e26`(26 条 drifted/stale);4.2:`FAIL p73 a13 e26`(22 条)。内容:11 个 probe 的 `scheduled as batch 21` 条目全部 stale(两边现已相等,即本批修好);另有 `b18_cast_ts_dbl`、`b18_cast_ts_frac` 两条 allowlist 漂移(SR 的 FLOAT 显示从 `2.5340227e+11`/`1.7672942e+09` 变成 `253402270000`/`1767294200`,值相同)
  - b18_semantics ansi=true:3.5 `FAIL p63 a0 e34`、4.2 `FAIL p65 a0 e34`,非 allowlist 差异与第 18 批的已知家族相同(const 比较、between、gl_zero、cast_ts/fl 文本、extract(dow)/datepart 不支持、CSE),ansi 下没有对应 allowlist 行;batch-21 家族的差异在 ansi 下已消失
- 下一步:性能复测中位数与基线比较(>10% STOP),再 EXPLAIN 核对
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 06:24 绿(停在拆分前)
- 进度:92%,当前步骤:10.11 性能复测完成,停在 10.12 拆分提交前
- 做了:部署后性能(后 5 次中位数 vs 部署前基线):
  - perf-float-join:0.418/0.413/0.420/0.414/0.414 → 中位 0.414 秒(基线 0.452,快 8.4%)
  - perf-float-agg:3.326/3.217/3.074/3.180/3.287 → 中位 3.217 秒(基线 3.133,慢 2.7%)
  - perf-sort-nan:0.610/0.591/0.602/0.644/0.613 → 中位 0.610 秒(基线 0.657,快 7.1%)
  三项都在 10% 阈值内,无需 STOP
  - EXPLAIN 核对:join 计划 `HASH JOIN` + `equal join conjunct: spark_float_key = spark_float_key`(子查询侧含 `spark_normalize_floating`);GROUP BY 的槽位是 `spark_normalize_floating(CAST(...))`;count(DISTINCT) 的 hash 分区与聚合参数都是 `spark_float_key`;原生计划里 `spark_` 出现 0 次
- 下一步:等需求负责人审查放行后按 10.12 拆提交
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-16 07:33 完成
- 进度:100%,当前步骤:按 N4 拆成六个提交(未 push)
- 做了:
  1. `254af5c8f2a` [BugFix] Order floating point values totally with NaN last in sorting and array_sort (BE) — **6 个文件**:sort_helper.h、array_functions.tpp 的 T2 两处、chunks_sorter_test.cpp、array_functions_test.cpp 的 T2 部分、test/sql/test_sort_nan/{T,R}
  2. `ee30e9dc293` [Enhancement] Add Spark floating key normalization, max/min and array_max/min functions (BE) — **9 个文件**:spark_math_functions.{h,cpp}、agg/maxmin.h、spark_aggregate_resolver.cpp、array_functions.{h,tpp} 的 T5 部分、array_functions_test.cpp 的 T5 部分、spark_ansi_functions_test.cpp、gensrc/script/spark_functions.py
  3. `dd2921ed190` [BugFix] Keep the analyzed root of a join ON predicate (FE analyzer) — **1 个文件**:QueryAnalyzer.java
  4. `5d8d868d089` [BugFix] Normalize floating keys of joins, grouping, set operations and windows in the Spark dialect (FE) — **23 个文件**:FE main 14(含新 SparkFloatingKeys)、FE test 2(含新 SparkB21FloatKeysTest)、test/sql 的 b21 T/R 与 b18 T/R、function_status.csv、probes/b21_float_keys.sql、allowlist.csv
  5. `70b5cc083ef` [Doc] Document the batch 21 floating keys of the Spark dialect — **1 个文件**
  6. `e1405b0a2a1` [Doc] Record the batch 21 audit material — **9 个文件**:toggle-fixes-t.py、cycle.sh、b21/ 四个、audit-b21.md、notes-b21.md、progress-b21.md
  - T2/T5 同文件的分块:用 `git apply --cached` 把 array_functions.tpp 的前两个 hunk(T2)和 array_functions_test.cpp 的 T2 测试段单独入索引,提交 1 后再整文件入库到提交 2,没有合并两个提交
  - 提交后 `git status --short | grep -v '^??'` 无输出;`audit-b21-survey.md` 不在 N4 清单里,留在未跟踪;与此无关的未跟踪文件照旧未带
- 下一步:等需求负责人审查这六个提交
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-16 08:24 完成
- 进度:100%,当前步骤:第 21 批通过(N5),无后续动作
- 做了:读 N5:N4 的"7 个"是笔误,以列出的 6 个为准;`audit-b21-survey.md` 已在 83d1d893fad 提交;6 个提交已审,批结束
- 下一步:无;按惯例继续读 notes,等整改或新批次
- 需要决定:无
- 已读 notes 到:N5
