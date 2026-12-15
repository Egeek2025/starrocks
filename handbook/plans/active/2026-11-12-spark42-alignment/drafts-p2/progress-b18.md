# 第 18 批实施进度

## 2026-12-15 09:10 进行中
- 进度:2%,当前步骤:10.1 sync
- 做了:读完 notes-b18 N1、audit-b18(434 行)、batch18-semantics-types.md;工作树 HEAD a5f020b4c4b,审计代码未提交:FE main 11(9 改+2 新)、test 2(1 改+1 新)、BE src 4、BE test 2、gensrc 1、tools 3+探针、test/sql/test_spark_b18_semantics(仅 T)、toggle-fixes-q.py
- 下一步:cycle.sh sync、sync --check,核对 files 数
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-15 09:10 进行中
- 进度:5%,当前步骤:10.1 sync 完成,10.2 be-ut 在跑
- 做了:`cycle.sh sync`:files 77, total 2MB;`sync --check`:SYNC OK 77 个文件两边 sha256 一致
- 下一步:等 be-ut b18-be-green(6 个套件)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-15 09:29 失败
- 进度:8%,当前步骤:10.2 be-ut 有 1 个失败,STOP
- 做了:`be-ut "SparkFloatingGreatestLeastTest.*:SparkDoubleToFloatTest.*:SparkDateFunctionsTest.*:SparkDateFunctionsNoStateTest.*:SparkAnsiArithmeticTest.*:SparkRoundingTest.*" b18-be-green`:rc=1,`[  PASSED  ] 67 tests`,`[  FAILED  ] 1 test`,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-b18-be-green.log。原文:
  `/workspace/be/test/exprs/spark_ansi_functions_test.cpp:3821: Failure`
  `Expected equality of these values:`
  `  std::numeric_limits<float>::max()`  `Which is: 3.40282e+38`
  `  f.value(7)`  `Which is: inf`
  第 3821 行断言 `3.4028235677973366E38` 转 FLOAT 得 FLT_MAX(注释写"below the rounding midpoint"),实际实现给 inf
- 下一步:等需求负责人裁定;本机上 Java 17 实测:`(float) 3.4028235677973366E38 = Infinity`,`Math.nextDown` 该值再转 = 3.4028235E38——即该值恰是 FLT_MAX 与 2^128 的中点,ties-to-even 取 2^128 → 溢出成 inf,实现与 Java 一致,测试期望疑似写错(应改用 nextDown 的值)
- 需要决定:请确认实现正确、改测试第 7 个值为 `Math.nextDown(3.4028235677973366E38)` 或直接期望 inf
- 已读 notes 到:N1

## 2026-12-15 09:39 进行中
- 进度:8%,当前步骤:N2 已改测试,重跑 10.2 be-ut
- 做了:读 N2(实现正确;测试第 7 个值换 nextafter 期望 FLT_MAX,新增中点本身期望 inf);`sync` + `sync --check`:77 文件两边 sha256 一致
- 下一步:重跑 be-ut(tag b18-be-green2)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-15 09:42 绿
- 进度:12%,当前步骤:10.2 be-ut 绿,转 10.3 fe-ut
- 做了:`be-ut ... b18-be-green2`:rc=0、`[  PASSED  ] 68 tests`、0 FAILED(含 SparkDoubleToFloatTest、SparkFloatingGreatestLeastTest、SparkDateFunctionsTest)
- 下一步:10.3 fe-ut 22 类(tag b18-green)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-15 09:53 失败
- 进度:15%,当前步骤:10.3 fe-ut 两次重跑后剩 2 个失败,STOP
- 做了:首跑 3 个失败:①SparkFunctionDispositionTest(CSV max/min 仍是旧值)是 `cycle.sh sync` 不含 tools/ 导致的同步缺口,按既有做法 `hpd.sh sync` 后消失;②③仍在。重跑 b18-green2:Tests run 366, Failures 2。原文:
  `SparkB18SemanticsTest.testComparisonsOfNaN:138 3.5 !=: (`test`.`tall`.`tf` != `test`.`tall`.`te`) AND ((`test`.`tall`.`tf` = `test`.`tall`.`tf`) OR (`test`.`tall`.`te` = `test`.`tall`.`te`)) ==> expected: <true> but was: <false>`
  `SparkVersionAlignmentTest.testOtherIntegerCastsAreUnchanged:182->SparkTestBase.assertPlanNotContains:159 unexpected is: spark_timestamp but plan is `
- 分析:①重写形状是 `x != y AND (x = x OR y = y)`(≠ 的 Spark 语义),但测试辅助 `nanTests()` 只统计 `x != x` 自比较,认不出 `= self`,故计数为 0——疑似测试辅助要同时认 `= self` 形式;②本批 4.4/10.9 明确 TRY_CAST(TIMESTAMP AS 整型)改走 spark_timestamp_* 的 null_on_overflow,第 182 行"TRY_CAST 不被本批改写"的断言已过时——疑似测试期望要更新
- 下一步:等需求负责人裁定这两个测试改动;其余 364 例通过
- 需要决定:①`nanTests()` 是否加 `= self` 形式(或改写改成 `NOT(x != x AND y != y)` 形状);②第 182 行改为断言含 spark_timestamp(或按其本意另选输入)
- 已读 notes 到:N2

## 2026-12-15 11:23 进行中
- 进度:15%,当前步骤:N3 已改两个测试,重跑 10.3
- 做了:读 N3(①新增 notNanTests,第 150 行改两者之和;②第 182 行改断言含 spark_timestamp);`cycle.sh sync` + `--check`:77 文件一致;`hpd.sh sync`:synced
- 下一步:重跑 fe-ut(tag b18-green3)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 11:27 绿
- 进度:20%,当前步骤:10.3 fe-ut 绿完成,转 10.4 撤改
- 做了:`fe-ut ...(22 类) b18-green3`:Tests run 366, Failures 0, Errors 0, BUILD SUCCESS(SparkB18SemanticsTest 17 例、SparkVersionAlignmentTest 34 例)
- 下一步:10.4 撤改 Q1–Q19、旧锚点 P2/P11、全量链
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 12:27 红
- 进度:32%,当前步骤:10.4 撤改完成,转 10.5 wide
- 做了:Q1–Q19、P2、P11、全量链全部 RED + REVERT/REVERT-BE OK,sync --check 恢复一致。逐项失败用例:Q1 testComparisonsOfNaN+testAJoinKeyStaysNative;Q2 testInBetweenAndSimpleCaseOfNaN;Q3 testNullifAndMapLookupOfNaN;Q4 testGreatestLeastOfFloatingValues+testViewsKeepTheSemantics;Q5 testBooleanArithmeticIsRejected;Q6 testUnaryOperandTypesAreChecked;Q7 testDateAndTimestampCasts;Q8 testDoubleToFloatCast;Q9 testUnaryMinusOfAStringKeepsTheSign;Q10 testFloatArithmeticKeepsFloat+testViewsKeepTheSemantics+SparkB16Leftovers;Q11 testFoldedStringCastKeepsItsIntegralType;Q12 testResultTypes+testExtractSecondHasTheFraction;Q13/Q14 testResultTypes;Q15 testExtractSecondHasTheFraction;Q19 testIntRankingColumnKeepsThePartitionTopN;Q16 nanZeroAndNull;Q17 javaNarrowing;Q18 timestampToMicros;P2/P11 如常;全量链 b16 5F2E + b18 15F
- 下一步:10.5 wide(b18-wide,对照 b16-2-wide 0 失败),10.6 checkstyle
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 12:52 绿
- 进度:40%,当前步骤:10.5 wide + 10.6 checkstyle 绿,转 10.7 build b18fix
- 做了:`fe-ut ...(4 globs) b18-wide`:rc=0、BUILD SUCCESS、0 failures/0 errors(与 b16-2-wide 比无新增;无排名窗口/Spark 类型断言失败);`checkstyle`:rc=0、0 violations
- 下一步:`build b18fix`,再 deploy b18fix + status
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 13:01 已部署
- 进度:45%,当前步骤:10.7/10.8 完成,转 10.9 test/sql
- 做了:`build b18fix`:fe-core 9af269beffeffe46、fe-grammar-spark 53dac024750e829a、starrocks_be 7099b0454517b3ce;`deploy b18fix` 后 status:cluster fe-core 9af269beffeffe46 be 7099b0454517b3ce(BE 12:59:35、FE 12:59:45 启动)
- 下一步:10.9 sql-record b18,再跑 b18/b16/b15/b14/b13/b9_agg/b9_rounding
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 13:03 失败
- 进度:55%,当前步骤:10.9 test/sql:b18 与 b16 各有 1 个语句不一致,STOP
- 做了:sql-record b18 生成 R(21149 字节);七个目录:b15/b14/b13/b9_agg/b9_rounding `1 OK`,b18、b16 `1 FAILED`。原文:
  - b16:`select map(f / 0.0D, 'a', cast('NaN' as double), 'b')[cast('NaN' as double)] ...` exp ['None'] act ['b']——即 M1 修好了 audit-b16 7.1(b) 的 NaN 查找,b16 的 R 旧值 None 已过期(T 注释写的就是 `b`)
  - b18:`AssertionError: "Getting analyzing error ... 'array_max([\`test_db_cdf8...\`.\`t18v\`.\`x\`,1.0])' must be an aggregate expression ..." not found in "...test_db_0e5f...";`——该语句 `select cast(max(x) as string), array_max(array(x, 1.0D)) from t18v;` 在 SR 里本身非法(聚合与非聚合混用),错误文本带随机库名,R 无法稳定复现;T 注释期望的是两列值
- R 对照 T 注释(除上述外)的不一致,逐条:
  1. `b18_nan_cmp_rows` 第 3 行 `x > 1.5D`:T 注释 true,R 0——`x > 非 NaN 常量`保持原生(audit 4.1 待确认 1 的已接受差异),注释没标 known difference
  2. `b18_nan_between` 第 1 列 `x between 0.0D and NaN`:T true,R 0——同上,`x >= 0` 走原生
  3. `b18_cast_ts_bool` 第 1 列 `cast(timestamp'1970-01-01 08:00:00' as boolean)`:T false(epoch 0),R 1;同一 R 里 `cast(timestamp'1970-01-01 08:00:00.5' as double)`=0.5 说明字面量时区路径正确,疑似常量折叠的 BOOLEAN 分支没走新换算
  4. 文本格式(值相同):`cast(ts as float)` R `1767294200.0` vs T `1.76729421E9`;`b18_cast_ts_dst` R `515529000.0` vs `5.15529E8`;`b18_fl_const` R `3.3` vs `3.3000002`;`b18_fl_max` R `3.4028235e+38` vs `3.4028235E38`——SR 原生 DOUBLE/FLOAT 文本
  5. `b18_fl_values` 注释本身与 IEEE/Spark 不符:R `1 1.0 -0.0 / 2 1.0 0.0 / 5 2.5 -1.5`,注释写 `1 ... 0.0 / 2 ... -0.0 / 5 ... 4.5`
  6. 视图 `t18w` 的 `ft`(`typeof(f + 1)`)读出 `varchar`、desc 为 varchar(1048576),T 注释期望 `float`(3.5/4.2/默认方言一致如此)
  7. `b18_nan_minmax` 那条见上面的非法语句问题
- 下一步:等需求负责人裁定:b16 R 重录;b18 T 的 array_max 语句拆分/改写、注释第 1/2/5 条、第 6 条是代码问题还是测试问题、第 3 条疑似常量折叠缺陷
- 需要决定:以上 7 条 + b16 R 过期;我不改 T/R
- 已读 notes 到:N3

## 2026-12-15 13:19 待决定(N4:停下等审计改代码与 T)
- 进度:55%,当前步骤:收到 N4,停止施工等 N5
- 做了:读 N4:第 3 条(带 FROM 的查询里 timestamp 字面量转 boolean 得 1、double 得 0,疑似 BE 时区路径)是实现缺陷,审计查根因;其余是测试问题(array_max 语句拆开、第 1/2 条注释标 known difference、第 4 条改 SR 显示文本、第 5 条注释更正、第 6 条是视图 typeof 的已知问题 V1 排到视图批);b16 R 在第二轮删掉重录;第二轮构建名 b18fix2
- 下一步:停着等 N5
- 需要决定:无(等 N5)
- 已读 notes 到:N4

## 2026-12-15 13:24 进行中
- 进度:56%,当前步骤:N5 第二轮开工,11.3 sync 完成
- 做了:读 N5 与 audit 11.1–11.3(根因是原生 FE `DateLiteral.compareLiteral` 用 DOUBLE(yyyyMMddHHmmss+微秒)比较、约 4ms 分辨率,已改为先比秒再比微秒;新增 DateLiteralTest 与 Q20;T 已按 N4 改;b16/b18 R 重录);`sync` + `--check`:79 文件两边一致
- 下一步:11.3 fe-ut(22 类 + DateLiteralTest,tag b18-2-green)
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-15 13:27 绿
- 进度:60%,当前步骤:11.3 fe-ut 绿,撤改/wide/checkstyle 在跑
- 做了:`fe-ut ...(23 类) b18-2-green`:Tests run 370, Failures 0, Errors 0, BUILD SUCCESS;SparkB18SemanticsTest 18 例、DateLiteralTest 3 例(含 testCompareKeepsMicroseconds)
- 下一步:等 revert Q20 + 全量链 + wide(b18-2-wide,含 analysis 包)+ checkstyle
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-15 13:55 红
- 进度:66%,当前步骤:11.3 撤改 + wide + checkstyle 完成,转 build b18fix2
- 做了:`revert "SparkB18SemanticsTest,DateLiteralTest" Q20`:两个 RED(DateLiteralTest.testCompareKeepsMicroseconds、SparkB18SemanticsTest.testTimestampLiteralsAMicrosecondApartStayApart)+ REVERT OK;全量链两个 RED + REVERT OK;`fe-ut ...(加 **/analysis/*Test) b18-2-wide`:rc=0、BUILD SUCCESS、0 failures;`checkstyle`:rc=0、0 violations
- 下一步:`build b18fix2`,deploy + status,再手工核对 A(期望 `0 1`)
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-15 14:01 失败
- 进度:70%,当前步骤:第二轮 deploy + 核对 A + test/sql:b18 仍 1 个失败,STOP
- 做了:`build b18fix2`:fe-core 6428f238a6661a1e、fe-grammar-spark 2e2c96f34f7b905d、starrocks_be 7099b0454517b3ce(BE 不变);`deploy b18fix2` 后 cluster 一致(BE 13:59:15、FE 13:59:26);手工核对 A:`0 1` ✓;删 b18/b16 R 重录(b18 20911、b16 23590 字节);七个目录:b16/b15/b14… 逐个 `1 OK`(在跑),b18 `1 FAILED`。原文:
  `AssertionError: 'Getting analyzing error. Detail message: [DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve "\`test_db_125110cfbf1f4170bed50fa63ba70645\`.\`t18v\`.\`b\` + 1" ...' not found in 'E: (1064, 'Getting analyzing error ... \`test_db_7f32d15a053640b9873dbd4073a85aa9\`.\`t18v\`.\`b\` + 1 ...')`
- 根因:sql-tester 对每个用例建随机库 `test_db_<uuid>`(test_sql_cases.py:244),M4 的错误文本里带完全限定的列名,R 记录时的库名与回放时不同,所以这类语句无法稳定比对;新 R 本身的值与 T 注释一致(cast_ts_bool `0 1 1`、b18_fl_values、array_max 拆分、b16 NaN 查找 `b` 都对)
- 下一步:等需求负责人裁定怎么让 M4 的错误文本稳定(例:T 里先 `CREATE DATABASE b18_test; USE b18_test;` 固定库名,或只断言错误类);其余测试无问题
- 需要决定:上面这条(我不改 T/R)
- 已读 notes 到:N5

## 2026-12-15 14:20 绿
- 进度:75%,当前步骤:N6 处理完,b18 回放 `1 OK`;转 10.10 harness
- 做了:读 N6(需求负责人把 b18 R 的 18 处 `test_db_<uuid>` 改为 `[REGEX]`,不再重录);`sql sql/test_spark_b18_semantics` → `1 OK`;七个 test/sql 全过
- 下一步:`hpd.sh sync` 后跑 harness:matrix_edges 3.5/4.2 普通与 --strict、--view-check 全组 3.5/4.2、b18_semantics 3.5/4.2、回归组(b16/b15/p1/p0/cast/math/datetime/window/aggregates/errors;没有 types 组)、10.10 第 5 步 EXPLAIN 对比
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-15 14:46 失败(harness 差异与 allowlist 待办,停在 10.11 前)
- 进度:95%,当前步骤:10.10 harness 全部完成,停在拆分提交前
- 做了:`hpd.sh sync` 后逐组跑(日志 tmp/harness-b18.log):
  - matrix_edges 3.5:`FAIL p1536 a0 e138`;4.2:`FAIL p1530 a0 e138`。非 allowlist 差异:3.5 共 6 条探针(两策略各一)= `me_{fl,dbl}_null_{least,greatest}_const`(Spark 0.0 / SR None;两参全常量含 NULL 的路径)+ `me_date_max_add_{const,col}`(M6 已知);4.2 再加 `me_d38_{max,min}_{neg,abs}_{const,col}` 6 条(M8 已知,Spark 报溢出 / SR 给值)
  - matrix_edges `--strict` 3.5/4.2:非 allowlist 集合与普通跑相同;`me_date_min_sub_*`(M7)与 void 列(S11)不再出现
  - `--view-check` 3.5/4.2:informational;看到的都是视图那批的已知问题(typeof/current_user/date_add 重复列名、shift 类型、to_char binary、colon cast、spark_remainder 视图),没有 DOUBLE 求和顺序条目(V10 已生效)
  - b18_semantics 3.5:`FAIL p60 a0 e26`;4.2:`FAIL p62 a0 e26`。26 条属已接受差异家族(const 左/右比较、between、where、join/order/group/distinct/minmax/sort_array/array_max 的 NaN 与 -0.0、CSE gl_zero_col3、`+b` Spark 报错)、文本显示(FLOAT/DOUBLE 的 SR 文本、b18_fl_neg_zero 乘积负零)、以及 SR 不支持的 `extract(dow)`/`datepart()`
  - 回归:b15_leftovers `PASS p30 a4 e10`、p1 `PASS p24 a8 e11`、p0 `PASS p50 a2 e9`、cast `PASS p23 a1 e0`、math `PASS p30 a0 e0`、window `PASS p5 a0 e0`、aggregates `PASS p52 a0 e0`、errors `PASS p0 a0 e17`;datetime 3.5 `PASS p57 a7 e1`、4.2 `FAIL p50 a13 e1`(1 条 allowlist 漂移 `i2_review_date_year_zero`:M7 后 Spark 期望从 0001-01-05 变 0000-01-05);b16_leftovers `FAIL p43 a5 e15`(2 条 stale,都是 `b16_mget_nan_col` 的 allowlist #1285/#1292,NaN 查找修好后两边相等)
  - EXPLAIN 第 5 步:临时分区表 b18_explain(spark_diff,2 分区,插 2 行后 EXPLAIN,已删):spark 方言与默认方言都是 `partitions=2/2`(year(dt) 本来就无法裁剪,CAST 未造成额外损失)
- 下一步:等需求负责人补/改 allowlist(matrix_edges 的 greatest/least 常量 NULL、b16 stale 2 条、datetime 漂移 1 条),审查 harness 结果后放行拆分提交
- 需要决定:①`least/greatest(CAST(NULL AS FLOAT/DOUBLE), 0.0)` 常量路径 SR 返回 NULL 而 Spark 返回 0.0(`*_col` 变体正确),疑似常量折叠没走新的 NULL 跳过逻辑——本批修还是记已知差异?②其余 allowlist 由需求负责人处理
- 已读 notes 到:N6

## 2026-12-15 14:52 进行中
- 进度:96%,当前步骤:N7 修复后:fe-ut 绿,checkstyle/build b18fix3 在跑
- 做了:读 N7(`SparkFunctionNames.NULL_ARG_NO_FOLD` 加入 spark_greatest/least;测试加计划断言);`sync` + `--check`:80 文件一致;`fe-ut "SparkB18SemanticsTest" b18-3-green`:18 例 0 失败、BUILD SUCCESS
- 下一步:等 checkstyle + build b18fix3,再 deploy、sql 回放、harness matrix_edges/b18_semantics
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-15 15:12 红(N7 重跑结果,停在拆分前)
- 进度:98%,当前步骤:N7 全部执行完,停在拆分提交前
- 做了:checkstyle rc=0;`build b18fix3`:fe-core 75371dcf58576d26、fe-grammar-spark 62c98306562d18da、starrocks_be 不变;`deploy b18fix3` + status 一致(BE 15:01:56、FE 15:02:07);`sql sql/test_spark_b18_semantics` 回放 `1 OK`;`hpd.sh sync` 后重跑:
  - matrix_edges 3.5:`FAIL p1540 a0 e138`,非 allowlist 只剩 `me_date_max_add_{const,col}`(M6 已知);4.2:`FAIL p1534 a0 e138`,剩 `me_date_max_add_{const,col}` + `me_d38_{max,min}_{neg,abs}_{const,col}` 6 条(M8 已知);greatest/least 常量 NULL 的 4 条已消失
  - b18_semantics 3.5:`FAIL p60 a0 e26`、4.2:`FAIL p62 a0 e26`,与上一轮相同(已接受的差异家族、文本显示、extract(dow)/datepart 不支持)
- 下一步:等需求负责人补 allowlist(M6、M8、b18_semantics 已接受差异;删 b16 两条 stale;更新 datetime 漂移)并放行拆分提交
- 需要决定:无(等 allowlist)
- 已读 notes 到:N7

## 2026-12-15 16:40 完成
- 进度:100%,当前步骤:按 N8 拆成 7 个提交(未 push)
- 做了:
  1. `914f8f07bdb` [Enhancement] Add Spark greatest/least, double to float and timestamp to micros functions (BE) — **7 个文件**:be/src/exprs/spark_math_functions.{cpp,h}、spark_date_functions.{cpp,h}、be/test/exprs/spark_ansi_functions_test.cpp、spark_date_functions_test.cpp、gensrc/script/spark_functions.py
  2. `d5a8bbe8a02` [BugFix] Let the ranking window predicate push down see through a cast to INT (FE optimizer) — **1 个文件**:PushDownPredicateRankingWindowRule.java
  3. `0d4a5ab44e4` [BugFix] Compare datetime literals with microseconds (FE parser) — **2 个文件**:DateLiteral.java、DateLiteralTest.java
  4. `56e87cfe113` [BugFix] Align NaN comparisons, FLOAT arithmetic, temporal casts and result types with Spark (FE) — **18 个文件**:FE main 9(FunctionSet、SparkDateTimeFunctions、SparkFunctionAlignment、SparkFunctionNames、SparkFunctionRewriter、SparkDialectHooks、SparkExprBuilder、新 SparkFloatingComparisons、新 SparkResultTypes)、FE test 3(SparkB16LeftoversTest、SparkVersionAlignmentTest、新 SparkB18SemanticsTest)、test/sql 的 b18 T/R 与 b16 R、function_status.csv、probes/b18_semantics.sql、allowlist.csv
  5. `5903cd05149` [Tool] Fix proleptic dates, void columns and DOUBLE view checks in the Spark diff harness — **3 个文件**:run.py、src/SparkDiff.java、tools README.md
  6. `ae36fafd329` [Doc] Document the batch 18 alignment of the Spark dialect — **1 个文件**(docs/en)
  7. `23deac2d07a` [Doc] Record the batch 18 audit material — **24 个文件**:toggle-fixes-q.py、cycle.sh、research/evidence-b18/(15)、audit-b18.md、notes-b18.md、progress-b18.md、notes-b16.md、drafts-p2/README.md、batch19-rf-nan.md、audit-b19.md
  - 提交后 `git status --short | grep -v '^??'` 无输出(已跟踪文件全部干净);未带与本批无关的未跟踪文件(BE、partitioned_db/、b12/、2026-12-13-sr42-migration/、plan-audit/logs/*.gz、research-ext/ 等)
- 下一步:等需求负责人审查这 7 个提交
- 需要决定:无
- 已读 notes 到:N8
