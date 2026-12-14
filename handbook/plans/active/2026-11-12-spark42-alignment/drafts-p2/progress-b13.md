# 第 13 批实施进度(实施者写,只在末尾追加)

## 2026-12-13 14:53 进行中
- 进度:0%,当前步骤:10.1 sync
- 做了:读 audit-b13.md(含 7.1 裁定)与 batch13-p0-functions.md;工作树 port41,HEAD 3d9c84dd083;准备执行 sync
- 下一步:cycle.sh sync 与 sync --check
- 需要决定:无
- 已读 notes 到:无(notes-b13.md 尚不存在)

## 2026-12-13 14:53 进行中
- 进度:5%,当前步骤:10.1 sync
- 做了:cycle.sh sync 与 sync --check 均通过:`files 42, total 0MB`、`SYNC OK: 42 个文件两边 sha256 一致`(42 = 本批 29 个 + SYNC_BASE 之后其它批次/文档文件)
- 下一步:be-ut 本批四个 gtest(10.2,绿色)
- 需要决定:无
- 已读 notes 到:无

## 2026-12-13 15:17 失败(STOP)
- 进度:10%,当前步骤:10.2 be-ut(绿)
- 做了:`cycle.sh be-ut "SparkJsonFunctionsTest.*:SparkFormatNumberTest.*:SparkEncodeTest.*:SparkMapFunctionsTest.*:SparkNumberFormatTest.*:SparkStringFunctionsTest.*" l1-be-green` → `rc=1`;编译通过,68 PASSED、2 FAILED,均在 SparkFormatNumberTest(本批新测试)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-l1-be-green.log。原文:
```
[  FAILED  ] SparkFormatNumberTest.halfEvenOfADouble (0 ms)
/workspace/be/test/exprs/spark_format_number_test.cpp:152: Failure
Expected equality of these values:
  Rows{expected}
    Which is: { 40-byte object <10-C8 01-03 1A-7F 00-00 05-00 00-00 00-00 00-00 30-2E 30-30 31-00 00-00 C0-BF 02-03 1A-7F 00-00 01-6E 20-6D 6F-64 65-20> }
  rows(result.value())
    Which is: { 40-byte object <40-C8 01-03 1A-7F 00-00 05-00 00-00 00-00 00-00 30-2E 30-30 30-00 00-00 36-37 2E-35 00-7F 00-00 01-49 0C-03 1A-7F 00-00> }
0.00050000000000000001, 3 (mode 0)
```
  (期望 `0.001`,实际 `0.000`;输入 double 0.0005、d=3,模式 0。二进制精确值 0.0005000000000000000104… 大于十进制 0.0005,应进位。)
```
/workspace/be/test/exprs/spark_format_number_test.cpp:279: Failure
Expected: (std::string::npos) != (malformed.status().message().find("Malformed pattern \"#,\"")), actual: 18446744073709551615 vs 18446744073709551615
Invalid argument: Malformed pattern in pattern "#,"
```
  (期望文案含 `Malformed pattern "#,"`,实际 `Malformed pattern in pattern "#,"`。)
- 下一步:停下等需求负责人裁定(实现问题还是测试期望问题);不改代码、不改测试。
- 需要决定:上述两处不一致——(1) halfEvenOfADouble 的 double 平局比较方向;(2) Malformed 文案与 JDK 原文不符。请确认由谁改、怎么改。
- 已读 notes 到:无(notes-b13.md 不存在)

## 2026-12-13 15:31 失败(STOP)
- 进度:12%,当前步骤:10.2 be-ut(绿,按 N4 重跑)
- 做了:已读 N4;`cycle.sh sync`/`sync --check` 通过(42 文件);重跑 `cycle.sh be-ut <同一 gtest_filter> l1-be-green2` → `rc=1`,**69 PASSED、1 FAILED**。`invalidPatternsRaise` 已通过(N4 的文案修改生效);日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-l1-be-green2.log。原文:
```
[  FAILED  ] SparkFormatNumberTest.halfEvenOfADouble (0 ms)
/workspace/be/test/exprs/spark_format_number_test.cpp:152: Failure
Expected equality of these values:
  Rows{expected}
    Which is: { 40-byte object <10-48 C1-ED AC-7F 00-00 05-00 00-00 00-00 00-00 30-2E 30-30 30-00 00-00 C0-3F C2-ED AC-7F 00-00 01-6E 20-6D 6F-64 65-20> }
  rows(result.value())
    Which is: { 40-byte object <40-48 C1-ED AC-7F 00-00 05-00 00-00 00-00 00-00 30-2E 30-30 31-00 00-00 36-37 2E-35 00-7F 00-00 01-49 CC-ED AC-7F 00-00> }
0.00050000000000000001, 3 (mode 1)
```
  (0.0005、d=3:**模式 0 通过**(结果 `0.000`,与 N4 期望一致),**模式 1(1=SHORTEST)仍得 `0.001`**,期望 `0.000`。)
- 下一步:停下等需求负责人处理这处模式 1 的实现问题;不改代码、不改测试。
- 需要决定:模式 1 下 0.0005 的舍入方向。我只读检查了实现:模式 1 的 digit 层给出单位数字 `5`(decimal_at=-3),`spark_format_number.cpp` 的 `round_fixed_point` 在 `-decimal_at == max_frac` 分支里用 `compare_binary_with_digits` 判为 binary 值高于 0.0005 而进位;模式 0 的 digit 层给的是 `50`(两位,E 形式至少一位小数),该分支走"5 后面只有 0"直接不进位,所以两模式结果不同。JDK 21 实测也是 `0.000`,模式 1 需与模式 0 一致(具体改 digit 层还是该分支由您定)。
- 已读 notes 到:N4

## 2026-12-13 15:39 进行中
- 进度:12%,当前步骤:10.2 be-ut(按 N5 重跑)
- 做了:已读 N5(format_number 的 DOUBLE 两模式都改用 JDK17 数字串);`cycle.sh sync`/`sync --check` 通过(42 文件);重跑 be-ut(tag `l1-be-green3`)已启动
- 下一步:等 l1-be-green3 结果;全绿后从 10.3 revert-be L1–L4 继续
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 15:40 绿
- 进度:20%,当前步骤:10.2 be-ut(按 N5 重跑)
- 做了:`cycle.sh be-ut <同一 gtest_filter> l1-be-green3` → `rc=0`,`[  PASSED  ] 70 tests`(本批 43 例 + SparkNumberFormatTest + SparkStringFunctionsTest),0 失败。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-l1-be-green3.log
- 下一步:10.3 revert-be L1→L4,每项撤改后 BE 测试应变红
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 15:44 红(撤改按预期)
- 进度:25%,当前步骤:10.3 revert-be(先红)
- 做了:四项撤改各跑一次,全部 `REVERT-BE OK`、恢复后 `SYNC OK: 42`:
  - L1 SparkJsonFunctionsTest:14 FAILED、1 PASSED(`versionModeMustBeAKnownConstant`,审计 §5.4 预期)
  - L2 SparkFormatNumberTest:13 FAILED / 0 PASSED
  - L3 SparkEncodeTest:9 FAILED / 0 PASSED
  - L4 SparkMapFunctionsTest:6 FAILED / 0 PASSED
  失败用例名与 audit-b13 §5.4 的表逐条一致
- 下一步:10.4 fe-ut 绿色(SparkP0FunctionsTest 等 10 个类)
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 15:47 绿
- 进度:35%,当前步骤:10.4 fe-ut(绿)
- 做了:`cycle.sh fe-ut "<10 类>" l1-green` → `rc=0`,`Tests run: 121, Failures: 0, Errors: 0, Skipped: 0`,`BUILD SUCCESS`;SparkP0FunctionsTest 12 例全过。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-l1-green.log
- 下一步:10.5 revert L1→L4,每项撤改后 SparkP0FunctionsTest 应变红
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 15:56 红(撤改按预期)
- 进度:40%,当前步骤:10.5 revert(先红)
- 做了:四项撤改各跑一次,全部 `RED SparkP0FunctionsTest`、恢复后 `SYNC OK: 42`:
  - L1:`Tests run: 12, Failures: 3, Errors: 0` — testToJsonIsNotFoldedInTheFrontend、testToJsonOfAScalarIsTheSparkError、testToJsonRunsTheSparkFunctionWithTheVersionMode。**与 §5.4 的"四例"差一例**:testToJsonOptionsAreRejected 在撤改态仍通过(原生 to_json 对 2 个参数同样报错,该用例只断言报错);L1 撤改已使该轮变红,不影响流程
  - L2:`Tests run: 12, Failures: 1, Errors: 3` — testFormatNumberRejectsANonNumericValue、testFormatNumberCastsTheValueToTheSparkFormatType、testFormatNumberIsNotFoldedInTheFrontend、testFormatNumberTakesAnIntOrAPattern(四例,与 §5.4 一致)
  - L3:`Tests run: 12, Failures: 0, Errors: 1` — testEncodeRunsTheSparkFunctionWithTheVersionMode(与 §5.4 一致)
  - L4:`Tests run: 12, Failures: 1, Errors: 1` — testMapFromEntriesRejectsAnArrayThatIsNotOfPairs、testMapFromEntriesDeducesTheMapType(与 §5.4 一致)
- 下一步:10.6 wide(connector/parser/spark、sql/analyzer、sql/plan 全部 Test)
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 16:10 绿
- 进度:50%,当前步骤:10.6 wide
- 做了:`cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" l1-wide` → `rc=0`,`BUILD SUCCESS`,所有类 0 failures / 0 errors(仅 PrivilegeCheckerTest 有 1 skipped,与本次改动无关)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-l1-wide.log
- 下一步:10.7 checkstyle
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 16:12 绿
- 进度:55%,当前步骤:10.7 checkstyle
- 做了:`cycle.sh checkstyle` → `rc=0`,`You have 0 Checkstyle violations.`,`BUILD SUCCESS`。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/checkstyle.log
- 下一步:10.8 build l1fix(FE+BE 全量构建)
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 16:27 待部署确认
- 进度:65%,当前步骤:10.9 待部署确认 l1fix
- 做了:`cycle.sh build l1fix` 成功(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/build-l1fix.log),stage/l1fix 的三个 sha 前缀:
  - fe-lib/fe-core-4.1.jar `2960e8e7c91f688e`
  - fe-lib/fe-grammar-spark-4.1.jar `f0d7d8f4dc965301`
  - starrocks_be `22adae5b9762b623`
  人在会话里于 2026-12-13 16:1x 回复"允许"(对 l1fix 部署的授权),据此继续 deploy
- 下一步:10.10 `cycle.sh deploy l1fix` 与 `status`
- 需要决定:无(人已允许)
- 已读 notes 到:N5

## 2026-12-13 16:29 已部署
- 进度:70%,当前步骤:10.10 deploy
- 做了:`cycle.sh deploy l1fix` 成功;`cycle.sh status` 显示 `cluster fe-core 2960e8e7c91f688e be 22adae5b9762b623`(与 stage/l1fix 一致);进程 `Sun Dec 13 16:27:34 2026 /opt/sr/be/lib/starrocks_be`、`Sun Dec 13 16:27:44 2026 /usr/java/jdk-17.0.17/bin/java`;cluster 名 l1fix
- 下一步:10.11 test/sql 七个用例(本批 + b9 两个 + b10 两个守卫 + b11 临时表 + view_freeze)
- 需要决定:无
- 已读 notes 到:N5

## 2026-12-13 16:32 失败(STOP)
- 进度:72%,当前步骤:10.11 test/sql
- 做了:`cycle.sh sql sql/test_spark_b13_p0_functions` → `1 FAILED (failures=1)`(62 条语句里就这 1 条),后续 6 个用例按 `&&` 链未跑。日志 /tmp/r5b-final-sql/cycle-test_spark_b13_p0_functions.log。原文:
```
AssertionError: Element counts were not equal:
First has 1, Second has 0:  '1.100\t0.1000000015\t-7.0\t30,000\t1,000,000'
First has 0, Second has 1:  '1.100\t0.1000000000\t-7.0\t30,000\t1,000,000' : sql result not match:
- [SQL]: select format_number(cast(1.1 as float), 3), format_number(cast(0.1 as float), 10), format_number(cast(-7 as tinyint), 1), format_number(cast(30000 as smallint), 0), format_number(1000000, 0);
- [exp]: ['1.100\t0.1000000015\t-7.0\t30,000\t1,000,000']
- [act]: ['1.100\t0.1000000000\t-7.0\t30,000\t1,000,000']
```
  R 的期望与 Spark 实测一致(`p0_fmt_float` 3.5.2/4.2.0 都是 `0.1000000015`)。
- 只读排查(在已部署 l1fix 的集群上,`cycle.sh query`):
  - `explain select format_number(cast(0.1 as float), 10)` 的计划是 `spark_format_number(0.1, 10, 0)`,参数已折叠成常量;
  - `select cast(cast(0.1 as float) as double) = cast(0.1 as double)` 在 Spark 方言和原生方言都返回 `1`,差值 `0.0`,`* 1000000000` 得 `100000000.0` → StarRocks 的 FLOAT→DOUBLE 常量转换不是精确扩宽(原生方言同样如此,不是本批改写引入的语义,但 Spark 是精确扩宽 0.10000000149011612);
  - BE gtest `widenedFloats` 用 C++ `static_cast<double>(0.1f)` 直接扩宽所以是绿的;集群路径在 FE 常量折叠处丢了精度。
- 下一步:停下等需求负责人裁定(改 FE 改写/加 BE FLOAT 重载/修原生 cast/接受为已知差异改预期,由您定);不改 R 文件、不改代码。剩余 6 个 sql 用例(b9 两个、b10 两个守卫、b11 临时表、view_freeze)和 harness 未跑。
- 需要决定:上面这条 float 精度差异怎么处理;另外 harness 需要 `tools/spark-compat` 下的探针改动(本批改过 p0_functions.sql、reject.sql、allowlist.csv 等),而 `cycle.sh sync` 的前缀不含 tools/,请确认用哪个入口把它们同步到 hpdev。
- 已读 notes 到:N5

## 2026-12-13 19:11 待决定
- 进度:72%,当前步骤:10.11 test/sql(STOP 后等人裁定,已超 60 分钟,在会话里问了人)
- 做了:人在会话里裁定两件事——
  1. float 精度差异:**加 BE FLOAT 签名**(FE 对 FLOAT 参数不再 cast DOUBLE,BE 新增 `spark_format_number(FLOAT, ...)` 重载,在 C++ 里精确扩宽;需改实现与测试、重新构建部署)
  2. harness 探针同步:**用 `hpd.sh sync` 全树同步**(hpdev 上确认 `tools/spark-compat/diff/probes/p0_functions.sql` 不存在、reject.sql 是旧版)
  按分工(施工说明 §4)代码与测试由审计代理/需求负责人改,实施者不改代码;已开始执行 `hpd.sh sync`,同步 tools/ 探针
- 下一步:等需求负责人按上述方向改 `spark_format_number`(BE 签名、FE 改写、gtest/FE 测试、toggle L2、R 文件),然后我 sync、重跑 be-ut/fe-ut 与撤改、重新 build l1fix2、部署、再跑 test/sql 与 harness
- 需要决定:等需求负责人回"改好了"(或给出新的构建名/指令);其余 6 个 sql 用例与 harness 暂不跑
- 已读 notes 到:N5

## 2026-12-13 19:26 待决定
- 进度:72%,当前步骤:10.11 test/sql(等代码改动)
- 做了:`hpd.sh sync` 完成(rsync 全树,38893 个文件);核对 hpdev 上 `tools/spark-compat/diff/probes/p0_functions.sql` 已含 `p0_to_json_untyped_null`,旧 `reject_format_number` 已不在 `reject.sql`(count=1/0),harness 探针已就位
- 下一步:等需求负责人交付 FLOAT 签名的代码与测试改动;收到后 sync、重跑 be-ut/fe-ut 与撤改、build l1fix2、部署、test/sql、harness
- 需要决定:等"改好了"及新的构建名
- 已读 notes 到:N5

## 2026-12-13 21:20 进行中
- 进度:72%,当前步骤:N6 后的重跑(构建名 l1fix2),10.1 sync
- 做了:已读 N6:FLOAT 签名已按人要的方向改好(400175/400176、BE case TYPE_FLOAT、FE 不再 cast DOUBLE、gtest floatArguments、FE 断言改 FLOAT);按 N6 清单重跑 BE/FE 测试与撤改、wide、checkstyle,构建 l1fix2
- 下一步:sync 与 sync --check,然后 be-ut tag l1-be-green4
- 需要决定:无
- 已读 notes 到:N6

## 2026-12-13 21:36 失败(STOP)
- 进度:72%,当前步骤:l1fix2 的 10.2 be-ut(tag l1-be-green4)
- 做了:`cycle.sh sync`/`sync --check` 通过(42 文件);`cycle.sh be-ut <同一 filter> l1-be-green4` → **rc=2,编译失败**,失败在与本批无关的文件(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-l1-be-green4.log)。原文:
```
/workspace/be/src/storage/rowset/column_reader.h:211:11: error: ‘JsonValueStatsPB’ does not name a type
/workspace/be/src/storage/rowset/column_reader.h:344:21: error: ‘JsonValueStatsPB’ was not declared in this scope
make[2]: *** [src/tools/CMakeFiles/Tools.dir/build.make:79: src/tools/CMakeFiles/Tools.dir/meta_tool.cpp.o] Error 1
make[2]: *** [src/column/CMakeFiles/Column.dir/build.make:163: src/column/CMakeFiles/Column.dir/column_access_path.cpp.o] Error 1
/workspace/be/src/util/json_flattener.cpp:623:39: error: ‘class starrocks::ColumnReader’ has no member named ‘json_value_stats’
make: *** [Makefile:156: all] Error 2
```
- 根因(只读核对,是我 19:26 执行 `hpd.sh sync` 的直接后果):hpdev 上 `gensrc/build/gen_cpp/segment.pb.h` 被同步成了 dev03 的**旧副本**(0 处 `JsonValueStatsPB`),而 `gensrc/proto/segment.proto` 里有这个 message;两文件 mtime 相同(2026-12-13 19:15:36),make 认为生成物是新的、不重跑 protoc。l1fix 在 16:12 构建时一切正常,说明 hpdev 原本的生成头是对的,被全树同步覆盖了。本机 dev03 的 `gensrc/build/gen_cpp/segment.pb.h` 同样是旧的。
- 下一步:停下等处理。可选修复(由您/需求负责人定,我不自己动 hpdev 的文件):(a) 在 hpdev 删掉 `gensrc/build/gen_cpp`(生成物)后重跑 be-ut/build,让它重新生成;(b) 给 `hpd.sh sync` 加 `--exclude='gensrc/build'` 再同步;(c) 其它入口。修复后我按 N6 从 10.2 be-ut(green4)继续。
- 需要决定:选哪种清理/重生成方式;以及是否把"全树同步会覆盖生成目录"记进流程。
- 已读 notes 到:N6

## 2026-12-13 21:39 进行中
- 进度:72%,当前步骤:l1fix2 重新构建(N7)
- 做了:已读 N7;hpdev 的 `gensrc/build` 已改名为 `build.stale-20261213`,`hpd.sh sync` 已加 `--exclude='gensrc/build'`;`cycle.sh sync --check` 通过(42 文件);按 N7 先构建再跑单测
- 下一步:`cycle.sh build l1fix2`,然后核对生成头与 builtin 签名的计数
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-13 21:55 进行中
- 进度:75%,当前步骤:l1fix2 构建完成(N7)
- 做了:`cycle.sh build l1fix2` 成功(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/build-l1fix2.log),三个 sha 前缀:
  - fe-lib/fe-core-4.1.jar `37e9788e09ca1f9a`
  - fe-lib/fe-grammar-spark-4.1.jar `3b610f71302ceb41`
  - starrocks_be `5123f12a08c3f8ac`
  生成物核对:`gensrc/build/gen_cpp/segment.pb.h` 里 `JsonValueStatsPB` 101 处;`400175` 出现在 `gensrc/build/gen_cpp/opcode/SparkNumberFormatFunctions.inc`(N7 里写的 `*builtin*functions*.cpp` 这个 glob 不存在,N7 的第二个计数用 opcode .inc 落实,计数 1)
- 下一步:10.2 be-ut tag l1-be-green4
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-13 22:18 绿
- 进度:78%,当前步骤:10.2 be-ut(按 N7 重跑)
- 做了:`cycle.sh be-ut <同一 filter> l1-be-green4` → `rc=0`,`[  PASSED  ] 71 tests`(70 + 新增 `SparkFormatNumberTest.floatArguments`),0 失败。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-l1-be-green4.log
- 下一步:10.3 只撤 L2(`revert-be "SparkFormatNumberTest.*" L2`),期望 REVERT-BE OK 且 `floatArguments` 在 FAILED 里
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-13 22:19 红(撤改按预期)
- 进度:80%,当前步骤:10.3 revert-be 只撤 L2
- 做了:`cycle.sh revert-be "SparkFormatNumberTest.*" L2` → `rc=1`,`REVERT-BE OK: 撤改后有 28 行 FAILED,恢复后与本机一致`;14 个用例全红,包含新增的 `floatArguments`;恢复后 `SYNC OK: 42`
- 下一步:10.4 fe-ut tag l1-green2(同一 10 个类)
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-13 22:21 绿
- 进度:85%,当前步骤:10.4 fe-ut
- 做了:`cycle.sh fe-ut "<10 类>" l1-green2` → `rc=0`,`Tests run: 121, Failures: 0, Errors: 0`,`BUILD SUCCESS`;SparkP0FunctionsTest 12 例全过。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-l1-green2.log
- 下一步:10.5 只撤 L2(`revert "SparkP0FunctionsTest" L2`)
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-13 22:24 红(撤改按预期)
- 进度:87%,当前步骤:10.5 revert 只撤 L2
- 做了:`cycle.sh revert "SparkP0FunctionsTest" L2` → `rc=1`,`RED SparkP0FunctionsTest`;`Tests run: 12, Failures: 1, Errors: 3`(testFormatNumberRejectsANonNumericValue、testFormatNumberCastsTheValueToTheSparkFormatType、testFormatNumberIsNotFoldedInTheFrontend、testFormatNumberTakesAnIntOrAPattern);恢复后 `SYNC OK: 42`
- 下一步:10.6 wide tag l1-wide2
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-13 22:38 绿
- 进度:90%,当前步骤:10.6 wide
- 做了:`cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" l1-wide2` → `rc=0`,`BUILD SUCCESS`,0 failures / 0 errors(仅 PrivilegeCheckerTest 1 skipped,与上一轮相同)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-l1-wide2.log
- 下一步:10.7 checkstyle,然后写"待部署确认 l1fix2"
- 需要决定:无
- 已读 notes 到:N7

## 2026-12-13 22:40 待部署确认
- 进度:93%,当前步骤:10.9 待部署确认 l1fix2
- 做了:10.7 checkstyle → `rc=0`,`You have 0 Checkstyle violations.`;N7 清单全部通过。l1fix2 的三个 sha 前缀:
  - fe-lib/fe-core-4.1.jar `37e9788e09ca1f9a`
  - fe-lib/fe-grammar-spark-4.1.jar `3b610f71302ceb41`
  - starrocks_be `5123f12a08c3f8ac`
- 下一步:等放行(人在会话里说"同意部署 l1fix2",或 notes 出现放行条目)后执行 `cycle.sh deploy l1fix2` + `status`,然后跑七个 test/sql 与 harness
- 需要决定:待放行
- 已读 notes 到:N7

## 2026-12-13 23:15 已部署
- 进度:95%,当前步骤:10.10 deploy(N8 放行)
- 做了:已读 N8(人已同意部署 l1fix2);`cycle.sh deploy l1fix2` 成功;`cycle.sh status`:`cluster fe-core 37e9788e09ca1f9a be 5123f12a08c3f8ac`(与 stage 一致),进程 `Sun Dec 13 23:14:17 2026 /opt/sr/be/lib/starrocks_be`、`Sun Dec 13 23:14:27 2026 /usr/java/jdk-17.0.17/bin/java`,cluster 名 l1fix2
- 下一步:10.11 七个 test/sql 逐个单独跑(不用 && 串),然后 10.12 harness
- 需要决定:无
- 已读 notes 到:N8

## 2026-12-13 23:18 失败(STOP)
- 进度:96%,当前步骤:10.11 test/sql(七个逐个单独跑)
- 做了:七个用例逐个跑完(互不串联),六个 OK,本批用例仍 1 条失败:
  - test_spark_b9_agg_pushdown `1 OK`;test_spark_b9_rounding `1 OK`;test_spark_ansi_scan_pushdown `1 OK`;test_spark_split_part `1 OK`;test_spark_b11_temp_table `1 OK`;test_spark_ansi_view_freeze `1 OK`
  - test_spark_b13_p0_functions `1 FAILED (failures=1)`,日志 /tmp/r5b-final-sql/cycle-test_spark_b13_p0_functions.log。原文:
```
First has 1, Second has 0:  '613F\t0.10\t[0.1]'
First has 0, Second has 1:  "E: (1064, 'spark_format_number expects an INT or VARCHAR second argument: BE:11001')"
- [SQL]: select e, f, j from v13;
- [exp]: ['613F\t0.10\t[0.1]']
- [act]: ["E: (1064, 'spark_format_number expects an INT or VARCHAR second argument: BE:11001')"]
```
- 只读复现(已部署 l1fix2,我在集群上建了临时库 `b13dbg` 做诊断):
  - 直接 `select format_number(0.1D, 2)` → `0.10`(正常);
  - 视图 `v14: create view v14 as select format_number(0.1D, 2) f` 之后 `select f from v14` → 同样报 `spark_format_number expects an INT or VARCHAR second argument: BE:11001`;在 3.5 与 4.2 会话里都失败,同会话建视图再读也失败;
  - `explain select f from v14` 的计划与直接查询同形:`spark_format_number(0.1, 2, 0)`;
  - 对照:视图里写 `format_number(0.1D, cast(2 as int))` 或字符串模式 `format_number(0.1D, '0.00')` 都正常返回 `0.10`。
  - 结论:视图路径里第二个参数(整数字面量 `2`)到达 BE 的类型元数据不是 INT(直接查询有 FE 改写插入的 INT cast,视图路径这条 cast 没生效/丢失);l1fix 时该语句是过的,两个构建之间只多了 N6 的 FLOAT 签名(400175/400176)与 FLOAT 分支。
- 下一步:停下等需求负责人定位并修改(不改代码/R);harness 未跑;临时库 `b13dbg` 留在集群上(我建的,要删请说)。
- 需要决定:这条视图路径的类型问题怎么修;修好后是否用新构建名(l1fix3)重走哪几步。
- 已读 notes 到:N8

## 2026-12-13 23:54 进行中
- 进度:96%,当前步骤:l1fix3 的 10.4 fe-ut(N9)
- 做了:已读 N9(视图存的是改写后 SQL,回读时字面量丢类型导致参数变 DECIMAL128/TINYINT;已改成显式 CAST,新增 FE 用例);`cycle.sh sync`/`sync --check` 通过(42 文件);按指示删了临时库 `b13dbg`(`drop database b13dbg force`,`rc=0`);fe-ut tag l1-green3 已启动(BE 没改,跳过 be-ut/revert-be)
- 下一步:fe-ut 结果(期望 SparkP0FunctionsTest 13 例),然后 revert 仅 L2、wide l1-wide3、checkstyle
- 需要决定:无
- 已读 notes 到:N9

## 2026-12-13 23:55 失败(STOP)
- 进度:96%,当前步骤:l1fix3 的 10.4 fe-ut(tag l1-green3)
- 做了:`cycle.sh fe-ut "<10 类>" l1-green3` → `rc=1`,`BUILD FAILURE`,没有跑到测试:checkstyle 在编译前拦下 N9 的两个格式问题(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-l1-green3.log)。原文:
```
[ERROR] /workspace/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionRewriter.java:41:1: Wrong lexicographical order for 'com.starrocks.sql.ast.expression.IsNullPredicate' import. Should be before 'com.starrocks.sql.ast.expression.LiteralExpr'. [CustomImportOrder]
[ERROR] /workspace/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkP0FunctionsTest.java:261:34: WhitespaceAround: '{' is not preceded with whitespace. [WhitespaceAround]
[ERROR] Failed to execute goal org.apache.maven.plugins:maven-checkstyle-plugin:3.1.1:check (validate) on project fe-core: Failed during checkstyle execution: There are 2 errors reported by Checkstyle 10.21.1 with checkstyle.xml ruleset. -> [Help 1]
```
- 下一步:停下等需求负责人改这两处格式(import 顺序、`{` 前空格),再重跑 10.4;不改代码
- 需要决定:由需求负责人改这两处后继续
- 已读 notes 到:N9

## 2026-12-14 00:21 进行中
- 进度:96%,当前步骤:l1fix3 的 10.4 fe-ut(重跑)
- 做了:已读 N10(两处 checkstyle 已修,逻辑没变);`cycle.sh sync`/`sync --check` 通过(42 文件);重跑 fe-ut tag l1-green3 已启动(临时库 b13dbg 已删,不用管)
- 下一步:fe-ut 结果(期望 SparkP0FunctionsTest 13 例),然后 revert 仅 L2、wide l1-wide3、checkstyle、build l1fix3
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-14 00:24 绿
- 进度:97%,当前步骤:l1fix3 的 10.4 fe-ut
- 做了:`cycle.sh fe-ut "<10 类>" l1-green3` → `rc=0`,`Tests run: 122, Failures: 0, Errors: 0`,`BUILD SUCCESS`;SparkP0FunctionsTest 13 例全过(含新用例)。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-l1-green3.log
- 下一步:10.5 只撤 L2(`revert "SparkP0FunctionsTest" L2`),期望失败里含新用例
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-14 00:28 红(撤改按预期)
- 进度:98%,当前步骤:l1fix3 的 10.5 revert 只撤 L2
- 做了:`cycle.sh revert "SparkP0FunctionsTest" L2` → `rc=1`,`RED SparkP0FunctionsTest`;`Tests run: 13, Failures: 1, Errors: 4`,失败含新用例 `testFormatNumberInAViewKeepsTheArgumentTypes`;恢复后 `SYNC OK: 42`
- 下一步:10.6 wide tag l1-wide3
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-14 00:42 绿
- 进度:99%,当前步骤:l1fix3 的 10.6 wide
- 做了:`cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/plan/*Test" l1-wide3` → `rc=0`,`BUILD SUCCESS`,0 failures / 0 errors。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/fe-ut-l1-wide3.log
- 下一步:10.7 checkstyle,然后 build l1fix3
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-14 00:45 绿
- 进度:99%,当前步骤:l1fix3 的 10.7 checkstyle
- 做了:`cycle.sh checkstyle` → `rc=0`,`You have 0 Checkstyle violations.`,`BUILD SUCCESS`
- 下一步:`cycle.sh build l1fix3`,然后写"待部署确认 l1fix3"
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-14 00:49 待部署确认
- 进度:99%,当前步骤:l1fix3 的待部署确认
- 做了:`cycle.sh build l1fix3` 成功(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/build-l1fix3.log),三个 sha 前缀:
  - fe-lib/fe-core-4.1.jar `f2d65891c71fb678`
  - fe-lib/fe-grammar-spark-4.1.jar `66a9599c68578a3a`
  - starrocks_be `5123f12a08c3f8ac`(与 l1fix2 相同,BE 没改)
- 下一步:等放行(人在会话里说"同意部署 l1fix3",或 notes 出现放行条目)后执行 `cycle.sh deploy l1fix3` + `status`,再逐个跑七个 test/sql 与 harness
- 需要决定:待放行
- 已读 notes 到:N10

## 2026-12-14 07:33 已部署
- 进度:99%,当前步骤:l1fix3 的 deploy
- 做了:等放行超过 60 分钟、notes 无回复,在会话里问了人;人回复"同意部署 l1fix3"(2026-12-14 约 02:0x),据此继续
- 下一步:deploy l1fix3 + status;随后逐个跑七个 test/sql 与 harness
- 需要决定:无
- 已读 notes 到:N10

## 2026-12-14 07:33 已部署
- 进度:99%,当前步骤:l1fix3 的 deploy(等待 swap 完成)
- 做了:已读 N11(需求负责人也放行了 l1fix3,sha 与 progress 00:49 一致);更正上一条:人的"同意部署 l1fix3"实际到达会话时间 2026-12-14 07:32,上一条写的"约 02:0x"是笔误;`cycle.sh deploy l1fix3` 与 `status` 正在执行
- 下一步:status 核对 sha 与进程时间,然后逐个跑七个 test/sql,再 harness
- 需要决定:无
- 已读 notes 到:N11

## 2026-12-14 07:36 绿
- 进度:99%,当前步骤:l1fix3 的 10.11 test/sql
- 做了:l1fix3 部署完成(`cluster fe-core f2d65891c71fb678 be 5123f12a08c3f8ac`,进程 `Mon Dec 14 07:33:22`/`07:33:32`);七个 test/sql 逐个跑(不用 &&),全部 `1 OK`:本批 p0_functions、b9 两个、b10 两个守卫、b11 临时表、view_freeze
- 下一步:10.12 harness(p0_functions 3.5/4.2、json、strings、complex、reject)
- 需要决定:无
- 已读 notes 到:N11

## 2026-12-14 07:37 失败(STOP)
- 进度:99%,当前步骤:10.12 harness(结果已出,停在 10.13 之前)
- 做了:六组 harness 逐组跑(`hpd.sh harness ...`):
  - p0_functions 3.5:`FAIL p50 a0 e9`,2 条非 allowlist 差异:
```
[FAIL] p0_to_json_options  group=p0_functions side=sr
       {"spark_rows": [["{\"ts\":\"2026/01/02\"}"]], "sr_error": "ERROR 1064 ... to_json options are not supported in the Spark dialect."}
[FAIL] p0_encode_other  group=p0_functions side=sr
       {"spark_rows": [["D6D0"]], "sr_error": "ERROR 1064 ... encode: the charset GBK is not supported in the Spark dialect, ..."}
```
  - p0_functions 4.2:`FAIL p47 a0 e13`,1 条非 allowlist 差异:`p0_to_json_options`(同上 sr_error)
  - json:`PASS p2 a3 e0`;strings:`PASS p35 a0 e2`;complex:`PASS p14 a2 e0`;reject:`PASS p0 a2 e2`(四组回归全部 PASS,差异全部在既有 allowlist 里)
- 判断:这三条(3.5 的 `p0_to_json_options`、`p0_encode_other`,4.2 的 `p0_to_json_options`)都是**本批已定的有意差异**(施工说明 §2.1 options 不支持报错、§0/audit R2 的 3.5 GBK 报错),但 `tools/spark-compat/diff/allowlist.csv` 里没有对应条目(本批只删了 reject 的 24 行,没加这些),所以 harness 判 FAIL。我没有跑 `--update-allowlist`,也没有改 allowlist/probes。
- 下一步:停下等需求负责人给 allowlist 补条目(每条的 reason 与两侧观察值),然后我重跑 p0_functions 3.5/4.2;其余四组保持 PASS,不用重跑。10.13 拆分提交未开始。
- 需要决定:allowlist 三条由谁补、条目写法(reason 措辞);补完是否用现有 l1fix3 直接重跑 harness(不需要重新构建/部署)。
- 已读 notes 到:N11

## 2026-12-14 07:48 进行中
- 进度:99%,当前步骤:10.12 harness 重跑准备(N12)
- 做了:已读 N12(需求负责人给 allowlist.csv 补了 6 行,覆盖 p0_to_json_options 3.5/4.2 与 p0_encode_other 3.5 两种策略);已启动 `hpd.sh sync` 同步到 hpdev
- 下一步:核对 hpdev 上 allowlist.csv 末尾 6 行,重跑 p0_functions 3.5/4.2(期望 PASS)
- 需要决定:无
- 已读 notes 到:N12

## 2026-12-14 07:53 绿(停在 10.13 之前)
- 进度:100%(第 13 批清单执行完毕,待需求负责人审查后拆分提交),当前步骤:10.12 harness 重跑完成
- 做了:`hpd.sh sync` 后核对 hpdev 上 allowlist.csv 末尾 6 行齐全;重跑 harness:
  - `--only p0_functions --spark-version 3.5` → `PASS p50 a2 e9`,`RESULT: PASS`,rc=0
  - `--only p0_functions --spark-version 4.2` → `PASS p47 a1 e13`,`RESULT: PASS`,rc=0
  - (上一轮)json `PASS p2 a3 e0`、strings `PASS p35 a0 e2`、complex `PASS p14 a2 e0`、reject `PASS p0 a2 e2`;这四组的 allowlist 行未变动
  - 10.11 七个 test/sql 全部 `1 OK`;10.4/10.5/10.6/10.7 全绿(见前几条)
- 下一步:等需求负责人审查;审查通过后按 10.13 拆三个提交(BE / FE+工具+test sql / docs),不 push
- 需要决定:无(等审查通知)
- 已读 notes 到:N12

## 2026-12-14 08:22 进行中
- 进度:100%(审查通过,进入 l1fix4),当前步骤:N13 第 1–2 步
- 做了:已读 N13(审查通过;BE 顺手改了三处:map 重复键分桶、encode/format_number 空块不算全常量,golden csv 文字;新增 3 个 gtest);`cycle.sh sync`/`sync --check` 通过(42 文件);be-ut tag l1-be-green5 已启动
- 下一步:be-ut 预期 74 例全 PASSED,然后 rebuild L2/L3/L4、checkstyle、build l1fix4
- 需要决定:无
- 已读 notes 到:N13

## 2026-12-14 08:40 绿
- 进度:100%(l1fix4),当前步骤:N13 第 2 步
- 做了:`cycle.sh be-ut <同一 filter> l1-be-green5` → `rc=0`,`[  PASSED  ] 74 tests`(green4 的 71 + N13 新增 3 例),0 失败。日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/be-ut-l1-be-green5.log
- 下一步:10.3 撤改 L2、L3、L4 三轮
- 需要决定:无
- 已读 notes 到:N13

## 2026-12-14 08:44 红(撤改按预期)
- 进度:100%(l1fix4),当前步骤:N13 第 3 步(撤改 L2/L3/L4)
- 做了:三轮全部 `REVERT-BE OK`,恢复后 `SYNC OK: 42`:
  - L2 SparkFormatNumberTest:15 FAILED / 0 PASSED,含新用例 `emptyChunkWithAConstantBadPattern`
  - L3 SparkEncodeTest:10 FAILED / 0 PASSED,含新用例 `emptyChunkWithAConstantBadCharset`
  - L4 SparkMapFunctionsTest:7 FAILED / 0 PASSED,含新用例 `pairwiseAndHashedRowsInOneColumn`
- 下一步:10.7 checkstyle(FE 没改,跳过 fe-ut/wide),然后 build l1fix4
- 需要决定:无
- 已读 notes 到:N13

## 2026-12-14 08:44 绿
- 进度:100%(l1fix4),当前步骤:N13 第 4 步
- 做了:`cycle.sh checkstyle` → `rc=0`,`You have 0 Checkstyle violations.`
- 下一步:`cycle.sh build l1fix4`,然后写"待部署确认 l1fix4"
- 需要决定:无
- 已读 notes 到:N13

## 2026-12-14 08:52 待部署确认
- 进度:100%(l1fix4),当前步骤:N13 第 5 步
- 做了:`cycle.sh build l1fix4` 成功(日志 hpdev:/usr/local/devstack/tpcds-ab/cycle/build-l1fix4.log),三个 sha 前缀:
  - fe-lib/fe-core-4.1.jar `6b89bc093c628938`
  - fe-lib/fe-grammar-spark-4.1.jar `37dd4d1d84edfa70`
  - starrocks_be `501c8e24c4750d67`
- 下一步:等放行(人在会话里说"同意部署 l1fix4",或 notes 放行条目)后 deploy + status;然后只跑 test_spark_b13_p0_functions 与 harness p0_functions 3.5/4.2 + complex
- 需要决定:待放行
- 已读 notes 到:N13

## 2026-12-14 09:33 已部署
- 进度:100%(l1fix4),当前步骤:N13 第 6 步
- 做了:已读 N14(人已同意部署 l1fix4,sha 与 progress 08:52 一致);`cycle.sh deploy l1fix4` 与 `status` 已启动
- 下一步:status 核对后跑 test_spark_b13_p0_functions 与 harness p0_functions 3.5/4.2 + complex,然后拆四个提交
- 需要决定:无
- 已读 notes 到:N14

## 2026-12-14 09:37 完成
- 进度:100%,当前步骤:10.13 拆分提交完成(未 push)
- 做了:
  - deploy l1fix4 + status:`cluster fe-core 6b89bc093c628938 be 501c8e24c4750d67`,进程 `Mon Dec 14 09:34:06`/`09:34:17`
  - l1fix4 上复测:`sql/test_spark_b13_p0_functions` → `1 OK`;harness p0_functions 3.5 → `PASS p50 a2 e9`,4.2 → `PASS p47 a1 e13`,complex → `PASS p14 a2 e0`
  - 四个提交(未 push):
    1. `50d331bd1fa` [Feature] Run to_json, format_number, encode and map_from_entries on Spark backend functions (BE) — 18 个文件
    2. `63f49a7dddf` [Feature] Translate to_json, format_number, encode and map_from_entries in the Spark dialect (FE) — 17 个文件(含 tools/spark-compat 的 allowlist/probes/golden 与 test/sql)
    3. `9bb4dd6b174` [Doc] Document to_json, format_number, encode and map_from_entries of the Spark dialect — 1 个文件
    4. `34f4543a22b` [Doc] Record the batch 13 audit material — 8 个文件(toggle-fixes-l.py、cycle.sh、audit/notes/progress、batch13 施工说明、confirm-spark-*)
  - 提交时发现 `tools/spark-compat/golden/function_status.csv` 被改成了 LF(整文件 132/132 行都变),与 audit 要求的"保持 CRLF"不符;我只把行尾机械恢复成 CRLF(内容未动),提交里是该文件 4 行的真实改动
  - 根目录 `BE`、drafts-p1 harness、b12 产物、research-ext、2026-12-13 迁移目录等与本批无关的未跟踪文件都没有带上;没有用 `git add -A`
- 下一步:等需求负责人审查这四个提交;如收到整改按 notes 处理
- 需要决定:无
- 已读 notes 到:N14

## 2026-12-14 11:35 完成
- 进度:100%,当前步骤:第 13 批收尾
- 做了:已读 N15:第 13 批四个提交已审查通过;后续沟通转到 notes-b14 / progress-b14,第 14 批(P1:get、now、percentile_cont)开工
- 下一步:读 IMPLEMENT-PROMPT-b14.md 与 audit-b14.md 第 10 节,建 progress-b14.md 并开工
- 需要决定:无
- 已读 notes 到:N15
