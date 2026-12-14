# 第 15 批实施进度(实施者写,只在末尾追加)

## 2026-12-14 17:20 进行中
- 进度:0%,当前步骤:10.1 sync
- 做了:读 notes-b15 N1、audit-b15(§1–§3、§5、§7、§10)与 batch15-leftovers.md;工作树 HEAD e4e712720b1;本批 FE+BE 都改,构建名 n1fix;部署按默认放行直接做;新增入口 `cycle.sh sql-record`
- 下一步:cycle.sh sync 与 sync --check(期望 21 个前缀内文件)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-14 17:37 绿
- 进度:10%,当前步骤:10.2 be-ut
- 做了:已读 notes-b15 N1(第 15 批开工,构建名 n1fix,部署默认放行);`cycle.sh sync`/`sync --check` 通过:`files 55, total 1MB`,`SYNC OK: 55 个文件两边 sha256 一致`;`ALLOW_BUSY=1 cycle.sh be-ut "SparkMapFunctionsTest.*:AggregateTest.*percentile*:TDigestTest.*" n1-be-green` → `rc=0`,`[  PASSED  ] 27 tests`,0 FAILED。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-n1-be-green.log
- 下一步:10.3 fe-ut tag n1-green(16 类;SparkP1FunctionsTest 18 例、SparkP0FunctionsTest 15 例)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-14 17:41 失败(STOP)
- 进度:15%,当前步骤:10.3 fe-ut(tag n1-green)
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "<16 类>" n1-green` → `rc=1`;223 tests,**1 error**,在 SparkP1FunctionsTest(本批新用例),其余 15 个类全绿(SparkP0FunctionsTest 15 例、SparkQueryExtTest 37、SparkOutputColumnNameTest 14 等都过)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-n1-green.log。原文:
```
Errors: 
  SparkP1FunctionsTest.testWithinGroupOutputNames:314->names:285->SparkTestBase.analyzeSuccess:119 » NullPointer Cannot invoke "com.starrocks.sql.ast.expression.TypeDef.getType()" because the return value of "com.starrocks.sql.ast.expression.CastExpr.getTargetTypeDef()" is null
Tests run: 223, Failures: 0, Errors: 1, Skipped: 0
BUILD FAILURE
```
- 只读定位:失败的是第 314 行的 `names("select percentile_cont(1 / 4) ... , percentile_cont(0.5) ... cast(tc as double) ...")`(用例 296 行起,前面 4 组断言都过了)。异常发生在 `analyzeSuccess`→分析期的列名渲染(SparkOutputNaming 渲染 CastExpr)里:`CastExpr.getTargetTypeDef()` 为 null(应是改写阶段程序化构造的 CAST,没带 TypeDef);不是编译错误
- 下一步:停下等需求负责人修 `SparkOutputNaming` 对无 targetTypeDef 的 CastExpr 的处理(或用别的方式取类型);不改代码/测试
- 需要决定:该 NPE 的修法
- 已读 notes 到:N1

## 2026-12-14 18:14 进行中
- 进度:15%,当前步骤:10.3 fe-ut(按 N2 重跑)
- 做了:已读 N2(根因是原生 `CastExpr.equalsWithoutChild` 的 NPE:改写生成的 CAST 无 TypeDef,与用户写的 `cast(...)` 去重比较时崩溃;已修 `fe-parser` 的 CastExpr、新增 N9 撤改与 `testCastsWithAndWithoutATypeDefAreComparable`);`cycle.sh sync`/`sync --check` 通过:`files 56`(新增 CastExpr.java);ALLOW_BUSY=1 重跑 fe-ut tag n1-green2 已启动(SparkP1FunctionsTest 期望 19 例)
- 下一步:全绿后 10.4 逐项撤改(N1–N8 + N9 + F2/J5 + 全量链);10.5 wide 注意 fe-parser 改动
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-14 18:19 绿
- 进度:25%,当前步骤:10.3 fe-ut
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "<16 类>" n1-green2` → `rc=0`,`Tests run: 224, Failures: 0, Errors: 0`,`BUILD SUCCESS`;SparkP1FunctionsTest 19 例、SparkP0FunctionsTest 15 例全过。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-n1-green2.log
- 下一步:10.4 逐项撤改(N1–N4 on P1、N5–N6 on P0、N9、N7/N8 revert-be、F2、J5,最后全量链)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-14 18:57 红(撤改按预期)
- 进度:40%,当前步骤:10.4 revert 逐项 + 全量链
- 做了:全部轮次 `REVERT OK` / `REVERT-BE OK`,恢复后 `SYNC OK: 56`:
  - N1:1F;N2:6F;N3:1F;N4:3E;N5(P0):2F;N6(P0):1F;N9:2E(均在 SparkP1FunctionsTest / SparkP0FunctionsTest,恢复后一致)
  - N7 revert-be:`AggregateTest.test_percentile_nan_rate_is_out_of_range` FAILED(2 行)
  - N8 revert-be:`SparkMapFunctionsTest.negativeZeroDoubleKeysByVersion`、`negativeZeroFloatKeysByVersion`、`negativeZeroKeysOfAColumn` FAILED(6 行)
  - F2:`SparkMaterializedViewDialectTest` 3F;J5:`SparkTemporaryTableTest` 1F+1E
  - 全量链(不给项):`SparkP1FunctionsTest` 8F+8E、`SparkP0FunctionsTest` 6F+7E(34 tests,14F+15E),两 RED,恢复后一致
- 下一步:10.5 wide(tag n1-wide,留意 fe-parser 改动)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-14 19:12 绿
- 进度:55%,当前步骤:10.5 wide
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" n1-wide` → `rc=0`,`BUILD SUCCESS`,0 failures / 0 errors(fe-parser 的 CastExpr 改动没有新增失败)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-n1-wide.log
- 下一步:10.6 checkstyle,然后 build n1fix
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-14 19:14 绿
- 进度:65%,当前步骤:10.6 checkstyle
- 做了:`ALLOW_BUSY=1 cycle.sh checkstyle` → `rc=0`,`You have 0 Checkstyle violations.`
- 下一步:`cycle.sh build n1fix`(FE、BE 都改,两个 sha 都应变)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-14 19:28 已部署
- 进度:75%,当前步骤:10.7 build 完成,10.8 deploy(N1 默认放行)
- 做了:`cycle.sh build n1fix` 成功(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/build-n1fix.log),fe-core 与 starrocks_be 都变了:
  - fe-lib/fe-core-4.1.jar `e2b41f3621127279`
  - fe-lib/fe-grammar-spark-4.1.jar `22f0b245119ef948`
  - starrocks_be `64197ed2e07642f9`
  按 N1"部署默认允许"直接 `cycle.sh deploy n1fix` + `status`
- 下一步:status 核对后跑 10.9(sql-record b15 → sql b15/b14/b13/b9 两个)与 10.10 harness
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-14 19:30 失败(STOP)
- 进度:80%,当前步骤:10.9 test/sql
- 做了:n1fix 部署完成(`cluster fe-core e2b41f3621127279 be 64197ed2e07642f9`,进程 19:28:23/19:28:34);`sql-record sql/test_spark_b15_leftovers` 成功生成 R(12614 字节);`sql test_spark_b15_leftovers` → `1 OK`(R 生成后自洽)。**但把生成的 R 与 T 文件注释逐条对照,有 4 条不一致**(T/R 都没改):
  1. 3.5 `b15_mfe_float_neg_zero`(T:`two keys (the harness shows them merged); the size is 2 (derived from b15_mfe_zero_size)`):R 是报错
```
E: [DUPLICATED_MAP_KEY] Duplicate map key 0.0 was found ... backend [id=11001]
```
  2. 3.5 `b15_mfe_column_zero`(T:`-0.0`):R 是 `3	0.0`
  3. 4.2 `b15_mfe_float_neg_zero`(T:`[DUPLICATED_MAP_KEY] Duplicate map key -0.0 was found`):R 的键文本是 **`0.0`**
```
E: [DUPLICATED_MAP_KEY] Duplicate map key 0.0 was found ...
```
  4. 4.2 会话读 3.5 建的视图 `v15m35`(T:`-0.0`):R 是 `0.0`
  其余全部一致(1.2 的越界/NULL/NaN/Non-foldable 文案与值、B1 原句与 GROUP BY、v15p、to_json 与 struct 视图、4.2 的 -0.0 规范化与 v15m42、原生 percentile_cont 收尾)。R 全文已生成在 `test/sql/test_spark_b15_leftovers/R/test_spark_b15_leftovers`,关键行如上
- 下一步:停下等需求负责人裁定这 4 条(实现问题还是 T 注释/推导问题);不改 T、不手改 R。其余 4 个 sql 用例的结果见下一条
- 需要决定:4 条不一致的处理;BE 对 float -0.0 判重(3.5 应两个键)与 key_text 打印、视图回读 -0.0 的符号丢失
- 已读 notes 到:N2

## 2026-12-14 19:30 待决定
- 进度:80%,当前步骤:10.9 结果汇总(仍停在 R/T 四条不一致的 STOP)
- 做了:五个 sql 用例逐个跑完,全部 `1 OK`:test_spark_b15_leftovers、test_spark_b14_p1_functions、test_spark_b13_p0_functions、test_spark_b9_agg_pushdown、test_spark_b9_rounding;测试本身没有失败,4 条不一致只在"生成的 R 与 T 注释"之间
- 下一步:等需求负责人裁定上一条的 4 条;harness 未跑
- 需要决定:同前一条
- 已读 notes 到:N2

## 2026-12-14 19:44 待决定
- 进度:80%,当前步骤:停住等审计代理修复(N3)
- 做了:已读 N3:第 1、3 条(FLOAT 负零)是实现问题,由审计代理修;第 2 条(`f * 0.0D * -1` 得 +0.0)是 SR 算术层面的负零遗留,本批不修、T 改成不经算术的列负零;第 4 条(视图顶层 `-0.0D` 回读按 DECIMAL)是 R5 的通用遗留,T 改成列来源。需求负责人要求"先别动",等追加 N 条写明重跑步骤(会重建 n1fix2、删已生成的 R 再 sql-record)
- 下一步:等后续 notes;期间不动集群、不改 T/R、不跑 harness
- 需要决定:无(等指令)
- 已读 notes 到:N3

## 2026-12-14 20:14 进行中
- 进度:80%,当前步骤:按 N4/§11.5 重跑(n1fix2)
- 做了:已读 N4(FLOAT 负零根因在 FE 常量折叠的 `ConstantOperator.castTo` 文本路径;已修并加 N10 用例;T 已改);开始 `cycle.sh sync`/`sync --check`
- 下一步:be-ut n2-be-green → fe-ut n2-green(加 ConstantOperatorTest、ConstantExpressionTest)→ revert N10 与全量链 → wide(加 optimizer)→ checkstyle → build n1fix2 → 默认放行部署 → 删 R 重录 → 五个 sql → harness
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 20:26 绿
- 进度:82%,当前步骤:n1fix2 的 be-ut
- 做了:`ALLOW_BUSY=1 cycle.sh be-ut "..." n2-be-green` → `rc=0`,`[  PASSED  ] 27 tests`,0 FAILED。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-n2-be-green.log
- 下一步:fe-ut tag n2-green(16 类 + ConstantOperatorTest、ConstantExpressionTest;SparkP0FunctionsTest 期望 16 例)
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 20:29 绿
- 进度:84%,当前步骤:n1fix2 的 fe-ut
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "<16 类>,ConstantOperatorTest,ConstantExpressionTest" n2-green` → `rc=0`,`Tests run: 265, Failures: 0, Errors: 0`,`BUILD SUCCESS`;SparkP0FunctionsTest 16 例、SparkP1FunctionsTest 19 例、ConstantOperatorTest 17、ConstantExpressionTest 23。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-n2-green.log
- 下一步:revert N10(期望只有 testFoldedFloatingCastKeepsTheNegativeZero 失败),再跑全量链
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 20:34 红(撤改按预期)
- 进度:86%,当前步骤:n1fix2 的撤改
- 做了:N10 `REVERT OK`,只有 `SparkP0FunctionsTest.testFoldedFloatingCastKeepsTheNegativeZero` 失败(`DOUBLE -0.0 to FLOAT (explicit) expected: <-9223372036854775808> but was: <0>`);全量链(含 N9、N10)`REVERT OK`,`SparkP1FunctionsTest` 8F+8E、`SparkP0FunctionsTest` 7F+7E,两 RED,恢复后 `SYNC OK: 57`
- 下一步:10.5 wide(tag n2-wide,范围加 `**/sql/optimizer/**/*Test`)
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 20:55 绿
- 进度:88%,当前步骤:n1fix2 的 wide
- 做了:`ALLOW_BUSY=1 cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/**/*Test" n2-wide` → `rc=0`,`BUILD SUCCESS`,0 failures / 0 errors(优化器范围没有失败,ConstantOperator 的 -0.0 改动没有计划文本断言受影响)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-n2-wide.log
- 下一步:checkstyle,然后 build n1fix2(期望 fe-core 变、starrocks_be 与 n1fix 的 `64197ed2e07642f9` 相同)
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 20:57 绿
- 进度:90%,当前步骤:n1fix2 的 checkstyle
- 做了:`ALLOW_BUSY=1 cycle.sh checkstyle` → `rc=0`,`You have 0 Checkstyle violations.`
- 下一步:`cycle.sh build n1fix2`
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 21:01 已部署
- 进度:92%,当前步骤:n1fix2 的 build 完成,deploy(默认放行)
- 做了:`cycle.sh build n1fix2` 成功(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/build-n1fix2.log):
  - fe-lib/fe-core-4.1.jar `3ca041a500c6c506`
  - fe-lib/fe-grammar-spark-4.1.jar `8407cda2d231b543`
  - starrocks_be `64197ed2e07642f9`(与 n1fix 相同,本轮没改 BE,符合预期)
  正在 `cycle.sh deploy n1fix2` + `status`
- 下一步:status 核对后删掉已生成的 b15 R → `sql-record` → 五个 sql → harness
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-14 21:04 待决定
- 进度:95%,当前步骤:n1fix2 的 10.9 test/sql 完成(停在 R/T 对照)
- 做了:n1fix2 部署完成(`cluster fe-core 3ca041a500c6c506 be 64197ed2e07642f9`,进程 21:01:31/21:01:42);删掉旧 R 后 `sql-record` 重新生成(13832 字节);五个 sql 逐个跑完,全部 `1 OK`(b15、b14、b13、b9 两个)
- R/T 对照(新 R):**所有实测期望都一致**,包括
  - 3.5:`b15_mfe_float_neg_zero_size` = 2;`b15_float_neg_zero_string` = `-0.0	-0.0`;列负零 = `2	-0.0	-0.0`;列负零与 0.0D 同在 size = 2;4.2 读 `v15m35` = `-0.0`
  - 4.2:`b15_mfe_float_neg_zero`/`_size` 报 `Duplicate map key -0.0`;`b15_float_neg_zero_string` = `-0.0	0.0`;列负零 = `2	0.0	0.0`;3.5 会话读 `v15m42` = `0.0`
  - **只有一条 derived 期望不一致**:4.2"列负零与 0.0D 同在"那条,T 注释写 `Duplicate map key -0.0 (derived, as b15_mfe_zero_size)`,新 R 实际是
```
select size(map_from_entries(array(struct(cast(s as double), 1), struct(0.0D, 2)))) from t15f where id = 2;
E: [DUPLICATED_MAP_KEY] Duplicate map key 0.0 was found ...
```
  我的只读推断:这条的两个键依次是 `-0.0`(列)和 `0.0D`,4.2 规范化后第二个键重复,报的是后出现的 `0.0`,所以 R 的 `0.0` 可能是对的;T 的 `-0.0` 是从 b15_mfe_zero_size(那里第二个键才是 -0.0)推的,可能推错
- 下一步:停下等需求负责人裁定这条 derived 期望(改 T 注释还是实现);harness 还没跑
- 需要决定:4.2"列负零与 0.0D 同在"的报错键文本;裁定后我再跑 harness b15_leftovers 3.5/4.2 + p1/p0/complex/json
- 已读 notes 到:N4

## 2026-12-14 21:15 进行中
- 进度:96%,当前步骤:n1fix2 的 10.10 harness 准备
- 做了:已读 N5(derived 那条 R 的 `0.0` 是对的,T 注释已改成 `0.0`,实现不改);检查发现 hpdev 上还没有本批的 `tools/spark-compat/diff/probes/b15_leftovers.sql`(本机 44 条探针),已启动 `hpd.sh sync`(沿用第 13/14 批的探针同步方式)
- 下一步:重跑 harness b15_leftovers 3.5/4.2,再跑 p1_functions、p0_functions、complex、json;差异贴原文后停在拆分提交前
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-14 21:20 失败(STOP,等补 allowlist;停在 10.11 之前)
- 进度:98%,当前步骤:10.10 harness 完成
- 做了:`hpd.sh sync` 后 hpdev 上有 b15_leftovers.sql(44 条探针);六个 harness 组逐组跑:
  - 回归组全部 PASS:p1_functions `p24 a8 e11`、p0_functions `p50 a2 e9`、complex `p14 a2 e0`、json `p2 a3 e0`
  - b15_leftovers 3.5:`FAIL p26 a0 e10`(两策略各 8 条);4.2:`FAIL p25 a0 e14`(两策略各 5 条)
- 差异原文(3.5 八条,4.2 五条;两策略内容相同):
```
3.5 b15_mfe_zero_dup     spark {'0.0': '2'}            starrocks '{0:1,-0:2}'
3.5 b15_mfe_neg_zero_key spark {'-0.0': '1','1.0':'2'} starrocks '{-0:1,1:2}'
3.5 b15_mfe_float_neg_zero spark {'0.0': '2'}          starrocks '{0:1,-0:2}'
3.5 b15_mfe_zero_size    spark_rows [["2","[0.0, -0.0]"]]  sr_error: Invalid type cast from array<double> to varchar(65533) ... map_keys(spark_map_from_entries(...))
3.5 b15_mfe_neg_zero_string spark_rows [["[-0.0, 1.0]","{-0.0 -> 1}"]]  sr_error: Invalid type cast from array<double> to varchar(65533)
3.5 b15_map_neg_zero     spark_rows [["{-0.0 -> 1}","{-0.0 -> 1}"]]  sr_error: Invalid type cast from map<double,int(11)> to varchar(65533) ... `map{-0.0:1}`
3.5 b15_map_zero_dup     size(map(0.0,1,-0.0,2)): spark '2', starrocks '1'
3.5 b15_mfe_column_zero  spark_rows [["{-0.0 -> 1}"]]  sr_error: Invalid type cast from map<double,int(11)> to varchar(65533)
4.2 b15_mfe_neg_zero_key spark {'0.0':'1','1.0':'2'}   starrocks '{0:1,1:2}'
4.2 b15_mfe_neg_zero_string spark_rows [["[0.0, 1.0]","{0.0 -> 1}"]]  sr_error: Invalid type cast from array<double> to varchar(65533)
4.2 b15_map_neg_zero     spark_rows [["{0.0 -> 1}","{-0.0 -> 1}"]]  sr_error: Invalid type cast from map<double,int(11)> to varchar(65533)
4.2 b15_map_zero_dup     spark '2', starrocks '1'
4.2 b15_mfe_column_zero  spark_rows [["{0.0 -> 1}"]]  sr_error: Invalid type cast from map<double,int(11)> to varchar(65533)
```
- 归类:①`b15_mfe_zero_dup`/`b15_mfe_float_neg_zero` 是 3.5 下 Spark 把 ±0.0 合并成一个键、SR 两个键(R2 预告);②`b15_mfe_neg_zero_key` 是 SR map 打印格式(`-0`/`1`,无小数);③`b15_mfe_zero_size`/`mfe_neg_zero_string`/`mfe_column_zero`/`b15_map_neg_zero` 是 SR 不能把 array/map CAST 成 varchar(65533),探针比较时整行报错;④`b15_map_zero_dup` 是 SR 的 `map(0.0,1,-0.0,2)` 只留一个键(§7.9 的 map 系列,非 map_from_entries)。都没有超出 audit 10.10/R2 的预期范围
- 下一步:按 10.10"差异贴原文、由我来补",停在 10.11 拆分提交之前,等需求负责人补 allowlist 后我重跑 b15_leftovers 3.5/4.2
- 需要决定:allowlist 的 SR 值写法(上面原文可直接用);是否要另开项处理 SR 的 array/map→varchar CAST 限制
- 已读 notes 到:N5

## 2026-12-14 21:43 进行中
- 进度:98%,当前步骤:按 N6 重跑 harness 前同步
- 做了:已读 N6(allowlist 26 行已补一并写了理由、代码审查通过、放行拆分提交);已启动 `hpd.sh sync` 把 allowlist 同步到 hpdev
- 下一步:重跑 harness b15_leftovers 3.5/4.2(期望 PASS),然后按 §10.11 拆四个提交
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 21:44 绿
- 进度:99%,当前步骤:10.10 harness(N6 allowlist 补完后重跑)
- 做了:核对 hpdev allowlist 的 `b15_` 行 26 条;重跑:
  - `--only b15_leftovers --spark-version 3.5` → `PASS p26 a8 e10`,`RESULT: PASS`
  - `--only b15_leftovers --spark-version 4.2` → `PASS p25 a5 e14`,`RESULT: PASS`
- 下一步:按 §10.11/N6 拆四个提交
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 21:45 完成
- 进度:100%,当前步骤:10.11 拆分提交完成(未 push)
- 做了:
  - harness b15_leftovers 补 allowlist 后:3.5 `PASS p26 a8 e10`、4.2 `PASS p25 a5 e14`(rc=0);回归组此前已全 PASS(p1/p0/complex/json)
  - 四个提交(Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com,未 push):
    1. `afae9c8e354` [BugFix] Reject a NaN percentile rate and normalize -0.0 map keys of Spark 4.2 in the backend (BE) — **7 个文件**:be/src/exprs/agg/percentile_cont.h、be/src/exprs/spark_map_functions.{cpp,h}、be/src/util/tdigest.cpp、be/test/exprs/agg/aggregate_test.cpp、be/test/exprs/spark_map_functions_test.cpp、gensrc/script/spark_functions.py
    2. `c3bb3700be9` [BugFix] Align the percentage, the output name of percentile_cont WITHIN GROUP, map_from_entries and struct literals in views with Spark (FE) — **16 个文件**:fe main 8(SparkConstantFolding、SparkExprBuilder、SparkOutputNaming、SparkFunctionRewriter、SparkMapFromEntriesDeduce、SparkP0Functions、SparkP1Functions、新 SparkConstantDouble)、ConstantOperator.java、CastExpr.java、fe test 2、test/sql/test_spark_b15_leftovers/{T,R}、function_status.csv(CRLF)、allowlist.csv
    3. `ba889b3a968` [Doc] Document the batch 15 alignment of percentile_cont and map_from_entries in the Spark dialect — **1 个文件**(docs/en)
    4. `56902b51aee` [Doc] Record the batch 15 audit material — **13 个文件**:audit-b15.md、notes-b15.md、progress-b15.md、toggle-fixes-{f,j,l,n}.py、cycle/cycle.sh、probes/b15_leftovers.sql、research/evidence-b15 两个、progress-b14.md、**notes-b14.md**(N6 清单没点名;里面的 N9 是第 15 批分派记录,一并带上,特此说明)
  - 按 N6 第 4 条未带:`BE`、`partitioned_db/`、`drafts-p2/b12/...`、`2026-12-13-sr42-migration/`、`plan-audit/logs/*.gz`(后两个 c-*.log.gz 仍留在未跟踪)
- 下一步:等需求负责人审查这四个提交
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-14 22:13 完成
- 进度:100%,当前步骤:第 15 批收尾
- 做了:已读 N7:四个提交文件数(7、16、1、13)核对通过,未 push;notes-b14 一并带上没问题;本批结束,实施者无后续动作
- 下一步:等下一批派发或整改通知
- 需要决定:无
- 已读 notes 到:N7
