# 第 16 批实施进度

## 2026-12-14 23:49 进行中
- 进度:2%,当前步骤:10.1 sync
- 做了:读完 notes-b16 N1、audit-b16 第 10 节、batch16-leftovers.md、b16/perf-float-mul.README;工作树 HEAD ded48e9e0fa,审计代码在工作树未提交(12 FE main 含 2 新文件、3 FE test、6 BE src、3 BE test、gensrc 1、toggle-fixes-p.py;test/sql/test_spark_b16_leftovers 只有 T)。v15s/v15m35 等与本批无关的既有未提交改动不动。
- 下一步:cycle.sh sync、sync --check,核对文件数
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-14 23:49 进行中
- 进度:5%,当前步骤:10.1 sync 完成,转 10.2 be-ut
- 做了:`cycle.sh sync`:files 69, total 1MB;`sync --check`:SYNC OK 69 个文件两边 sha256 一致
- 下一步:10.2 be-ut 绿(SparkMapFunctionsTest/SparkComplexToStringTest/SparkJsonFunctionsTest/SparkAnsiArithmeticTest,p1-be-green)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-15 00:09 绿
- 进度:12%,当前步骤:10.2 be-ut 绿完成,转 10.3 fe-ut
- 做了:busy_check 首跑撞上别的项目 spark-shell,按 2026-11-21 人定用 ALLOW_BUSY=1;`be-ut ... p1-be-green` rc=0,日志 hpdev:tcpds-ab/cycle/be-ut-p1-be-green.log:`[==========] Running 60 tests from 4 test suites`,`[  PASSED  ] 60 tests`,0 FAILED;分套件 RUN 数 Map 15(含 4 个 mapFromArrays)、ComplexToString 8、Json 15、Ansi 22(含 doubleMultiplyKeepsTheSignOfZero),其余 4 个二进制 0 例属正常
- 下一步:10.3 fe-ut 绿(17 个类,p1-green)
- 需要决定:无
- 已读 notes 到:N1

## 2026-12-15 00:11 失败
- 进度:15%,当前步骤:10.3 fe-ut 编译前 checkstyle 失败,STOP
- 做了:`fe-ut ...(17 类) p1-green` rc=1,日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-p1-green.log。原文:
  `[ERROR] /workspace/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkB16LeftoversTest.java:344:33: WhitespaceAround: '{' is not preceded with whitespace. [WhitespaceAround]`
  `[ERROR] Failed to execute goal org.apache.maven.plugins:maven-checkstyle-plugin:3.1.1:check (validate) on project fe-core: ... 1 error`
  第 344 行是 `String[][] cases = {{"select size(map(tf, 1, tf, 2)) from tall", "2"},`,内层 `{` 紧跟外层 `{`。其余模块 SUCCESS。
- 下一步:等需求负责人修 SparkB16LeftoversTest.java:344(或裁定),之后重跑 10.3
- 需要决定:审计测试文件 344 行 `{{` 需改为 `{ {`(或换写法);这属于审计代码,我不改,请裁定是否直接修掉后回复"继续"
- 已读 notes 到:N1

## 2026-12-15 00:20 进行中
- 进度:15%,当前步骤:N2 已修 checkstyle,10.3 重跑
- 做了:读 N2(需求负责人把第 344 行 `{{` 改为 `{ {`、第 347 行 `}}` 改为 `} }`);`sync` + `sync --check`:69 文件两边 sha256 一致
- 下一步:重跑 10.3 fe-ut(tag p1-green2)
- 需要决定:无
- 已读 notes 到:N2

## 2026-12-15 00:24 失败
- 进度:22%,当前步骤:10.3 fe-ut p1-green2,1 个失败,STOP
- 做了:`fe-ut ...(17 类) p1-green2`:Tests run 238, Failures 1, Errors 0;日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-p1-green2.log。原文:
  `[ERROR] com.starrocks.connector.parser.spark.SparkB16LeftoversTest.testOtherProductsKeepTheirPaths -- Time elapsed: 0.004 s <<< FAILURE!`
  `org.opentest4j.AssertionFailedError: expected: <true> but was: <false>`
  `    at ...SparkB16LeftoversTest.testOtherProductsKeepTheirPaths(SparkB16LeftoversTest.java:159)`
  第 159 行:`Assertions.assertTrue(output("select -0.0D") instanceof ArithmeticExpr);`(该断言没有消息,拿不到实际类型;同方法第 158 行的 `0.0D * -1` 断言通过,其余 237 例通过)
- 下一步:等需求负责人裁定:是测试期望要改(`-0.0D` 现在被折叠/改写成别的节点),还是代码要改
- 需要决定:第 159 行期望 `select -0.0D` 仍是 ArithmeticExpr,实际不是;请给出修法后回复"继续"
- 已读 notes 到:N2

## 2026-12-15 00:49 进行中
- 进度:22%,当前步骤:N3 已改测试,10.3 重跑(p1-green3)
- 做了:读 N3(定性:测试写死节点形状,实现不改;测试改为断言无 negative/spark_multiply 且类型 DOUBLE,失败打印 SQL);`sync` + `sync --check`:69 文件两边 sha256 一致
- 下一步:重跑 10.3 fe-ut(tag p1-green3)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 00:54 绿
- 进度:25%,当前步骤:10.3 fe-ut 绿完成,转 10.4 撤改
- 做了:`fe-ut ...(17 类) p1-green3`:Tests run 238, Failures 0, Errors 0, BUILD SUCCESS;SparkB16LeftoversTest 13 例全过;日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-p1-green3.log
- 下一步:10.4 撤改逐项(P1 P2 P4 P5 P6 P7 P11 P13 P14 前端、P3 P8 P9 P10 P12 后端、旧锚点 N8、L4,再全量链)
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 01:21 红
- 进度:32%,当前步骤:10.4 前端撤改 P1/P2/P5/P6/P7/P11/P13/P14 八项全红,P4 与后端项在跑
- 做了:八项均 `RED SparkB16LeftoversTest` + `REVERT OK`,sync --check 通过。失败用例对 6.4 表:P1 testFloatingProductAndNegation…、testBatchFunctionsInAView;P2 同两项;P5 testMapAndMapFromArraysRunTheSparkFunction、testBatchFunctionsInAView、testTheLookupOfAConstructorIsACase;P6 四项 errors(含 testMapAndMapFromArrays…、testSize…、testTheLookup…);P7 testSizeOfAConstructorIsTheElementCount;P11 testComplexCastToStringRunsTheSparkFunction、testBatchFunctionsInAView;P13 testConstantFloatingProductFoldsWithTheSign;P14 testTheLookupOfAConstructorIsACase
- 下一步:P4(两个类)、BE P3/P8/P9/P10/P12、旧锚点 N8/L4、全量链,脚本在后台按序跑
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 01:35 红
- 进度:40%,当前步骤:10.4 撤改全部完成,转 10.5 wide
- 做了:全部 RED + REVERT/REVERT-BE OK,恢复后 sync --check 一致。950 P4:SparkB16LeftoversTest.testViewLiteralsKeepTheirTypes、SparkP0FunctionsTest.testStructLiteralsKeepTheirTypesInAView;P3 doubleMultiplyKeepsTheSignOfZero;P8/P9 mapFromArraysNegativeZeroKeysByVersion;P10 mapFromArraysChecksTheKeys + NegativeZero…;P12 SparkComplexToStringTest 8 例;N8 negativeZero 3 例;L4 SparkMapFunctionsTest 10 例;全量链 b16 6F2E + P0 7F7E。逐项失败名与 6.4 表一致(部分项多出连带用例,仍是红)
- 下一步:10.5 wide(fe-ut 4 个 glob,tag p1-wide),对照上一批 n1fix2 wide 基线找新增失败
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 01:55 绿
- 进度:47%,当前步骤:10.5 wide 绿完成,转 10.6 checkstyle
- 做了:`fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test,**/sql/optimizer/**/*Test" p1-wide`:rc=0、BUILD SUCCESS、0 failures / 0 errors;与 n1fix2 基线(n2-wide 0/0)比无新增失败,无 spark_multiply/negative/spark_map_from_arrays 计划文本相关失败
- 下一步:10.6 checkstyle
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 01:57 绿
- 进度:52%,当前步骤:10.6 checkstyle 绿完成,转 10.7 构建 p1fix
- 做了:首跑 busy_check 撞上别的项目 spark-shell,`ALLOW_BUSY=1 cycle.sh checkstyle`:rc=0、`You have 0 Checkstyle violations.`、BUILD SUCCESS
- 下一步:10.7 `cycle.sh build p1fix`,等三个 sha
- 需要决定:无
- 已读 notes 到:N3

## 2026-12-15 01:58 失败
- 进度:52%,当前步骤:10.7 build p1fix 因 stage 重名被入口拒绝,STOP
- 做了:`ALLOW_BUSY=1 cycle.sh build p1fix` 原文:`STOP: stage/p1fix 已存在,换个名字`。只读核对:hpdev `tpcds-ab/stage/p1fix/` 是 2026-11-21 21:24 的旧包(.commit=accdd5c7…,starrocks_be 529MB),不是本批产物
- 下一步:等需求负责人定构建名(建议 p1fix2,与 l1fix2/n1fix2 的先例一致),之后重新 build 并照 10.8 部署
- 需要决定:旧 stage/p1fix 是否删由人定;本批构建名请裁定(我倾向 p1fix2,不动旧目录)
- 已读 notes 到:N3

## 2026-12-15 02:19 进行中
- 进度:52%,当前步骤:N4 改构建名 b16fix,10.7 重新构建
- 做了:读 N4(旧 stage/p1fix、p0fix 不动;本批名改 b16fix);`ALLOW_BUSY=1 cycle.sh build b16fix` 已在后台启动
- 下一步:等三个 sha;之后 deploy b16fix + status
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-15 02:29 已部署
- 进度:58%,当前步骤:10.7/10.8 完成(build b16fix + deploy),转 10.9 test/sql
- 做了:`build b16fix`:fe-core 967de543d264a934、fe-grammar-spark e6341d12a009a12b、starrocks_be 0602103163aa5b3e,日志 hpdev:tcpds-ab/cycle/build-b16fix.log;`deploy b16fix` 后 `status`:cluster fe-core 967de543d264a934 be 0602103163aa5b3e,BE 进程 02:27:51、FE 02:28:01 启动(晚于制品)
- 下一步:10.9 sql-record 生成 b16 的 R,再跑 b16/b15/b14/b13/b9_agg/b9_rounding
- 需要决定:无
- 已读 notes 到:N4

## 2026-12-15 02:30 进行中
- 进度:66%,当前步骤:10.9 test/sql(sql-record 已出 R,b16/b15 已跑,其余 4 个在跑)
- 做了:`sql-record sql/test_spark_b16_leftovers`:rc=0、`1 OK`,R 23610 字节/545 行;`sql sql/test_spark_b16_leftovers`、`sql sql/test_spark_b15_leftovers` 均输出 `1 OK`。逐条对照 R 与 T 注释:绝大多数一致;不一致处(见下条)待写全。“需要决定”一项留给需求负责人裁定 R 与注释的差异。
- 下一步:等 b14/b13/b9_agg/b9_rounding;汇总 R 对照结果写 progress
- 需要决定:待汇总后列出(R 与 T 注释的几处差异)
- 已读 notes 到:N4

## 2026-12-15 02:30 绿
- 进度:72%,当前步骤:10.9 test/sql 完成,转 10.10 harness
- 做了:六个目录全 `1 OK`(b16、b15、b14、b13、b9_agg_pushdown、b9_rounding);b15 的 R 无变化(通用打印器没有改变 b15 视图的输出)。R(545 行)逐条对照 T 注释,仅 4 处不一致:
  1. `b16_mget_nan_col`:T 注释 `b`,R `None`——audit 7.1(b) 已预告(NaN 的 EqualTo;方言 `=` 对 NaN 为假),属已知差异
  2. `coalesce(map(g,'a',0,'b')[0],'none'), map(g,'a',0,'b')[0] is null`:T 注释 `a false`,R `a 0`(SR 的 boolean 在 mysql 输出为 0/1,Spark 为 false)
  3. 默认方言 `cast(a as string), cast(c as string)`(v16 的 DOUBLE 1e20 / -0.0):T 注释写"derived:1e+20 和 -0",R 是 `100000000000000000000` 和 `0`(注释的推断不准)
  4. `b16_mget_subquery`:T 注释已写明 Spark `a`、SR 报 DUPLICATED_MAP_KEY 0(7.1(a) 已有意接受),R 报错,一致
  其余(1.1 负零、1.2 视图类型/值、1.3 全部 map 用例、1.4 复杂类型文本、4.2 全部)与注释一致
- 下一步:`hpd.sh sync` 同步 tools 探针,跑 b16_leftovers 3.5/4.2 与回归组 b15_leftovers、p1_functions、p0_functions、complex、json、cast、math
- 需要决定:第 2、3 条要不要改 T 注释(我不改 T),由需求负责人在审查时定
- 已读 notes 到:N4

## 2026-12-15 02:36 红(harness 差异,按预期)
- 进度:80%,当前步骤:10.10 harness 完成,转 N1 补充的性能对比
- 做了:`hpd.sh sync` 后逐组跑:
  - b16_leftovers 3.5:`FAIL p45 a0 e15`;4.2:`FAIL p42 a0 e18`。非 allowlist 差异两版各 3 条,正好是 audit 10.10 预定的:b16_cs_interval(INTERVAL 不支持)、b16_mget_nan_col(spark 'b' / sr None,7.1(b))、b16_mget_subquery(spark 'a' / sr DUPLICATED_MAP_KEY 0,7.1(a));数组 DECIMAL 类型那条本组未出现
  - b15_leftovers:`FAIL p31 a3 e10`——10 条全是 stale(两边现已相等),即本批修好的浮点负零、map() 重复键、复杂类型 CAST;无新增差异
  - p1_functions `PASS p24 a8 e11`,p0_functions `PASS p50 a2 e9`,complex `PASS p14 a2 e0`,json `PASS p2 a3 e0`,cast `PASS p23 a1 e0`,math `PASS p30 a0 e0`
- 下一步:按 N1 在 b16fix 上跑 perf-float-mul 6 次(去第 1 次取中位数),再 deploy n1fix2 跑 6 次,最后 deploy b16fix 换回;超过 10% 慢则 STOP
- 需要决定:allowlist 需要补 b16 的 3 条、删 b15 的 10 条 stale(我不改 allowlist),请需求负责人在审查时处理
- 已读 notes 到:N4

## 2026-12-15 02:40 失败(STOP:性能超 10%)
- 进度:84%,当前步骤:N1 性能对比完成,中位数慢 12.8%,按 N1 写 STOP
- 做了:同一 SQL(b16/perf-float-mul.sql,legacy 模式,tpcds_sf100)各 6 次,去第 1 次取后 5 次中位数:
  - b16fix(967de543d264a934/0602103163aa5b3e):12.388(第 1 次)、1.030、0.884、0.993、1.031、0.943 → 中位数 0.993 秒
  - n1fix2(3ca041a500c6c506/64197ed2e07642f9):2.199(第 1 次)、0.891、0.880、0.916、0.850、0.877 → 中位数 0.880 秒
  - 比值 0.9925/0.8798 = 1.128,即慢 12.8%(>10%);最后一次已在 02:39 换回 b16fix,status 核对 cluster fe-core 967de543d264a934 be 0602103163aa5b3e
- 下一步:等需求负责人按人定方案决定是否退回"只修一元负号";在裁定前不做 10.11 拆分提交
- 需要决定:是否退回只修一元负号(保留浮点乘法走原生 MulOp);若退回需要审计改代码与测试,我再重跑构建/部署/harness
- 已读 notes 到:N4

## 2026-12-15 03:19 待决定(N5:停下等审计改代码)
- 进度:84%,当前步骤:收到 N5,停止施工等 N6
- 做了:读 N5:b16fix 比 n1fix2 慢 12.8% 超 10%,按人定方案退回"只修一元负号"(浮点乘法回原生 MulOp、删 spark_multiply DOUBLE 实例、一元负号仍走 negative,其余不动);审计代理改代码/测试并改 T 注释两处(boolean 0/1、默认方言读 v16 的 100000000000000000000 和 0);第二轮构建名 b16fix2、不再测性能;allowlist 等信息
- 下一步:停着等 N6(审计交回后写明第二轮步骤)
- 需要决定:无(等 N6)
- 已读 notes 到:N5

## 2026-12-15 03:24 进行中
- 进度:85%,当前步骤:N6 第二轮开工,11.2 sync 完成
- 做了:读 N6 与 audit 11.1/11.2(浮点乘法回原生、删 spark_multiply DOUBLE 实例与函数 ID 400178、P1/P3/P13 退役、SYNC_RESTORED);`sync` + `sync --check`:files 69、sha256 两边一致;hpdev `grep -c SparkIeeeMultiplyImpl be/src/exprs/spark_math_functions.cpp` = 0(已回 HEAD 版本)
- 下一步:11.2 be-ut(b16-2-be-green)
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-15 03:42 绿
- 进度:88%,当前步骤:11.2 be-ut 绿完成,转 fe-ut
- 做了:`ALLOW_BUSY=1 be-ut "SparkAnsiArithmeticTest.*:SparkMapFunctionsTest.*:SparkComplexToStringTest.*:SparkJsonFunctionsTest.*" b16-2-be-green`:rc=0、`[  PASSED  ] 59 tests`、0 FAILED;分套件 Map 15、ComplexToString 8、Json 15、Ansi 21(日志里 doubleMultiplyKeepsTheSignOfZero 出现 0 次)
- 下一步:11.2 fe-ut 17 类(b16-2-green)
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-15 03:46 绿
- 进度:90%,当前步骤:11.2 fe-ut 绿完成,转撤改 P2 与全量链
- 做了:`ALLOW_BUSY=1 fe-ut ...(17 类) b16-2-green`:Tests run 238, Failures 0, Errors 0, BUILD SUCCESS(SparkB16LeftoversTest 13 例)
- 下一步:11.2 `revert SparkB16LeftoversTest P2`、全量链 revert,再 wide、checkstyle
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-15 04:12 红
- 进度:93%,当前步骤:11.2 撤改 + wide + checkstyle 完成,转 build b16fix2
- 做了:`revert "SparkB16LeftoversTest" P2`:`RED SparkB16LeftoversTest`,红的是 testFloatingNegationKeepsTheSignAndProductsStayNative、testBatchFunctionsInAView(与 11.2 期望一致),REVERT OK;全量链两个 RED + REVERT OK;`fe-ut ... b16-2-wide`:BUILD SUCCESS,0 failures(与 p1-wide 比无新增);`checkstyle`:rc=0、0 violations
- 下一步:`build b16fix2`,再 deploy b16fix2 + status
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-15 04:21 已部署
- 进度:94%,当前步骤:11.2 build/deploy b16fix2 完成,test/sql 进行中
- 做了:`build b16fix2`:fe-core 9dfefe7e5bebcc25、fe-grammar-spark 8c443ae6a7e7c71c、starrocks_be c93b96870cb00dd2;`deploy b16fix2` 后 status:cluster fe-core 9dfefe7e5bebcc25 be c93b96870cb00dd2(BE 04:19:51、FE 04:20:01 启动);删掉第一轮 R 后 `sql-record`:rc=0、`1 OK`、23593 字节;b16、b15 已 `1 OK`,其余四个目录在跑;新 R 的乘法列已是 SR 0.0、-f/negative(f)/b16_nz_div/b16_nz_const 仍 -0.0,v16f、默认方言、is null 与改后的 T 注释一致
- 下一步:等四个 sql 目录;然后 harness b16_leftovers 3.5/4.2 与 b15_leftovers
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-15 04:22 绿
- 进度:96%,当前步骤:11.2 test/sql 完成,harness 在跑
- 做了:六个目录全 `1 OK`(b16、b15、b14、b13、b9_agg_pushdown、b9_rounding);新 R 逐条对照改后的 T 注释:乘法与派生乘积列是 SR 0.0(known difference,注释已写)、-f/negative(f)/b16_nz_div/b16_nz_const 仍 -0.0、v16f 的 `f * -1` 列 SR 0.0(注释已写)、默认方言 `100000000000000000000`/`0`、is null 的 `a 0` 均与注释一致;仅 b16_mget_nan_col(None)与 b16_mget_subquery(报错)两处是 7.1 的已知差异
- 下一步:等 harness b16_leftovers 3.5/4.2 与 b15_leftovers,之后停在拆分提交前
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-15 04:23 红(harness 差异,按预期;停在 10.11 前)
- 进度:98%,当前步骤:11.2 harness 完成,停在拆分提交前等审查/allowlist
- 做了:
  - b16_leftovers 3.5:`FAIL p39 a0 e18`;4.2:`FAIL p39 a0 e18`。两版非 allowlist 差异各 6 条,正好是"上一轮 3 条 + 乘积负零 3 条":
    `b16_nz_mul` CAST((f * -1) AS STRING) spark '-0.0' / sr '0.0'
    `b16_nz_mul_pos` CAST(((f * 0.0) * -1) AS STRING) spark '-0.0' / sr '0.0'
    `b16_nz_float` CAST((CAST(f AS FLOAT) * -1) AS STRING) spark '-0.0' / sr '0.0'
    `b16_cs_interval`(INTERVAL 不支持)、`b16_mget_nan_col`(spark 'b'/sr None)、`b16_mget_subquery`(spark 'a'/sr DUPLICATED_MAP_KEY 0)——后三条同上一轮
  - b15_leftovers:`FAIL p30 a3 e10`——10 条:8 条 stale(`b15_mfe_zero_size`、`b15_mfe_neg_zero_string`、`b15_map_neg_zero`、`b15_map_zero_dup`,两策略各一,两边现已相等)+ 2 条 `b15_mfe_column_zero` allowlist 漂移(记录值是 CAST 报错,实际现在返回 `{0.0 -> 1}`,因复杂类型 CAST 已修;其中乘积键 SR 0.0/Spark -0.0 属已知差异)
- 下一步:等需求负责人审查、补/删 allowlist;放行后按 11.2 末尾拆四个提交(第 1 个 BE 不含 spark_math_functions 与 spark_ansi_functions_test;第 2 个 FE 14 个文件,不含 SparkConstantFunctions.java)
- 需要决定:allowlist 需补 b16 的 6 条(两版各 3 条乘积负零;原有 interval/nan/subquery 也待补)并处理 b15 的 8 条 stale + 2 条漂移(我不改 allowlist)
- 已读 notes 到:N6

## 2026-12-15 05:28 绿
- 进度:99%,当前步骤:N7 allowlist 后 harness 四组全 PASS,拆提交
- 做了:读 N7(allowlist 删 b15 18 行、加 26 行,本机复跑全 PASS;代码审查通过);`hpd.sh sync` 后重跑:b16_leftovers 3.5 `PASS p42 a6 e15`、4.2 `PASS p39 a6 e18`、b15_leftovers 3.5 `PASS p30 a4 e10`、4.2 `PASS p29 a1 e14`,四组 `RESULT: PASS` rc=0
- 下一步:按 audit 11 节末尾拆四个提交(BE 7 文件、FE 14+5、docs 1、审计材料 13),不 push
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-15 05:29 完成
- 进度:100%,当前步骤:11 节末尾四个提交完成(未 push)
- 做了:
  1. `e4219d1eb02` [BugFix] Check the keys of map() and map_from_arrays and cast complex values to Spark strings in the backend (BE) — **7 个文件**:be/src/exprs/spark_map_functions.{cpp,h}、spark_json_functions.{cpp,h}、be/test/exprs/spark_map_functions_test.cpp、spark_json_functions_test.cpp、gensrc/script/spark_functions.py
  2. `83ab7a630bb` [BugFix] Align the floating point unary minus, view literal types, map() and complex casts with Spark (FE) — **19 个文件**:fe-core 14(FunctionSet、SparkDialectHooks、SparkExprBuilder、新 SparkViewDefinitions、SparkCollectionFunctions、SparkFunctionAlignment、SparkFunctionRewriter、新 SparkMapFromArraysDeduce、SparkP0Functions、PolymorphicFunctionAnalyzer、ViewAnalyzer、新 SparkB16LeftoversTest、SparkFunctionDispositionTest、SparkVersionAlignmentTest)、test/sql/test_spark_b16_leftovers/{T,R}、tools 的 function_status.csv(CRLF,132 行)、probes/b16_leftovers.sql、allowlist.csv
  3. `05d9ff8f464` [Doc] Document the batch 16 alignment of the Spark dialect — **1 个文件**(docs/en/sql-reference/Spark_sql_dialect.md)
  4. `ae21182c160` [Doc] Record the batch 16 audit material — **13 个文件**:audit-b16.md、notes-b16.md、progress-b16.md、notes-b15.md(N8)、progress-b15.md、b16/perf-float-mul.{sql,README}、toggle-fixes-p.py、toggle-fixes-n.py、cycle/cycle.sh、research/evidence-b16/{spark-3.5-LEGACY,spark-4.2-LEGACY,spark-scratch-audit}
  - 修复过程:第一轮 b16fix 因浮点乘法改写慢 12.8% 超 10% 阈值,按人定方案退回"只修一元负号"(N5);第二轮 b16fix2 全部重跑通过(N7)
  - 按 N7 未带:`BE`、`partitioned_db/`、`drafts-p2/b12/...`、`2026-12-13-sr42-migration/`、`plan-audit/logs/*.gz`、`drafts-p2/README.md`(需求负责人自己提交);本条目写在提交之后,故 progress-b16.md 的这次修改不在提交 4 里
- 下一步:等需求负责人审查这四个提交
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-15 06:19 完成
- 进度:100%,当前步骤:第 16 批通过,无后续动作
- 做了:读 N8:四个提交文件数核对过(7、19、1、13),未 push,本批结束
- 下一步:无;按惯例每 5 分钟读 notes,等"整改"或新批次
- 需要决定:无
- 已读 notes 到:N8
