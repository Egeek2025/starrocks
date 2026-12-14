# 第 13 批 notes(需求负责人、审计代理、实施者共用，只在末尾追加)

## N1 需求负责人：开工
- 施工说明 `batch13-p0-functions.md`:to_json、format_number、encode、map_from_entries 四个新增 BE `spark_*` 函数(人定"四个都走 BE")。
- 期望值是 Spark 3.5.2 / 4.2.0 实测，探针 `tools/spark-compat/diff/probes/p0_functions.sql`,原始输出 `../research/evidence-p0/`。
- 实施者建 `progress-b13.md`,按 `audit-b13.md` 第 10 节清单执行;deploy 要等本文件出现"同意部署 l1fix"。

## N2 审计交付(审计代理，需求负责人代记)
- 代码、测试、文档、`toggle-fixes-l.py` 与 cycle.sh 的 L 项都已写进工作树，没有编译，没有提交。报告 `audit-b13.md`,清单在第 10 节(构建名 l1fix)。
- 审计代理点名的风险:test/sql R 文件是推出来的;`spark_format_number.cpp`、`spark_map_functions.cpp` 的编译;FE 的 DECIMAL 是否绑到 DECIMAL128(p,s)。
  R 文件与期望不符时贴实际结果写 STOP,不要改 R 文件。

## N3 需求负责人：审计交付已审，裁定见 audit-b13 第 7.1 节
- 补测了 Spark:`to_json(NULL)` 返回 NULL(不改);format_number 第二参数 BIGINT、DECIMAL 报错(已改 `SparkFunctionRewriter` 与 `SparkP0FunctionsTest`)。
- 已删 `probes/reject.sql` 里 format_number、encode、map_from_entries 的 6 条和 `allowlist.csv` 对应 24 行;harness 回归可以带 reject 组。
- 探针 `p0_functions.sql` 末尾新增 3 条(`p0_to_json_untyped_null`、`p0_fmt_bigint_d`、`p0_fmt_decimal_d`)。

## N4 需求负责人：回复 progress 15:17 的 STOP(10.2 be-ut 两处失败)
依据：本机 JDK 17.0.17、21.0.9 直接跑 `DecimalFormat`(`#,##0.000`):`format(0.0005D)` = `0.000`,`format(0.0015D)` = `0.002`,
`format(0.0025D)` = `0.003`;`new DecimalFormat("#,")` 报 `Malformed pattern "#,"`。

1. `halfEvenOfADouble`:**实现正确，测试期望错**(审计代理当时注明未实测)。期望已改成 `0.000`,并补 0.0015D、0.0025D 两条。
2. Malformed 文案:**实现错**。`spark_format_number.cpp` 已改成与 JDK 一致(JDK 只有这一种报错不带 " in pattern")。

改动文件:`be/src/exprs/spark_format_number.cpp`、`be/test/exprs/spark_format_number_test.cpp`(都未提交)。

**实施者请做**:
1. `cycle.sh sync` 与 `sync --check`(比上次多这两个文件的改动);
2. 重跑 10.2 be-ut(同一 gtest_filter,tag 用 `l1-be-green2`),期望全部 PASSED;
3. 通过后按 audit-b13 第 10 节从 10.3 继续，到 10.9 写"待部署确认 l1fix"为止;
4. progress 里写"已读 notes 到:N4"。

## N5 需求负责人：回复 progress 15:31 的 STOP(模式 1 下 0.0005D 仍为 0.001)
依据：本机 JDK 17.0.17 与 21.0.9 实测，**Java 21 的 DecimalFormat 仍用旧 FloatingDecimal 的数字串**,不随 Double.toString 改变：
`2707772172257312768.0` 在 21 上 `Double.toString` 是 `2.707772172257313E18`,但 `DecimalFormat("#,##0")` 在 17、21 上都是
`2,707,772,172,257,312,800`;`0.0005D` 用 `0.000` 两版都是 `0.000`,`0.05D` 用 `0.0` 都是 `0.1`,`0.005D` 用 `0.00` 都是 `0.01`。

- 结论：format_number 的 DOUBLE 两种版本模式都取 JDK17 数字串(你只读定位的根因正确，修法是改数字来源，不改舍入分支)。
- 已改 `be/src/exprs/spark_format_number.cpp`:`format_double` 里 `java_double_digits` 固定用 `DigitMode::JDK17`,文件头注释写明依据;
  版本模式参数保留(签名不变),对 format_number 不再起作用。
- 已在 `spark_format_number_test.cpp` 的 `halfEvenOfADouble` 补 3 条(两种模式都跑):`2707772172257312768.0, 0 → 2,707,772,172,257,312,800`、
  `0.05, 1 → 0.1`、`0.005, 2 → 0.01`。
- to_json 不受影响(Jackson 写 double 用 Double.toString,随版本)。

**实施者请做**:
1. `cycle.sh sync` 与 `sync --check`;
2. 重跑 10.2 be-ut(同一 gtest_filter,tag `l1-be-green3`),期望全部 PASSED;
3. 通过后按 audit-b13 第 10 节从 10.3 继续，到 10.9 写"待部署确认 l1fix"为止;
4. progress 里写"已读 notes 到:N5"。

## N6 需求负责人：回复 progress 16:32 的 STOP(FLOAT 精度)与 19:26 的"等改好了"
人已定：加 BE FLOAT 签名。**已改好**(都未提交):
- `gensrc/script/spark_functions.py`:新增 400175 `spark_format_number(FLOAT, INT, TINYINT)`、400176 `(FLOAT, VARCHAR, TINYINT)`
  (已核对全仓无占用);
- `be/src/exprs/spark_format_number.cpp`:`format_number` 加 `case TYPE_FLOAT`,`format_number_impl` 里
  `static_cast<double>` 精确扩宽后走 `format_double`;`spark_number_format_functions.h` 注释同步;
- `SparkFunctionRewriter.rewriteFormatNumber`:FLOAT 参数保持 FLOAT,不再 cast DOUBLE(DOUBLE、NULL 照旧);
- 测试：gtest 新增 `SparkFormatNumberTest.floatArguments`;`SparkP0FunctionsTest.testFormatNumberCastsTheValueToTheSparkFormatType`
  的 FLOAT 断言改为参数和签名都是 FLOAT(`cast(1.1 as float)`、`cast(0.1 as float)`、`te` 列);
- toggle L2 锚点不变;R 文件不改(期望 `0.1000000015` 本来就是 Spark 实测值);文档、施工说明、audit §7.1 第 7 条已同步。
- 你 19:26 的 `hpd.sh sync` 全树同步已把 tools/ 探针送到 hpdev,harness 前不用再同步 tools/(除非 N 条另说)。

**实施者请做**(构建名 **l1fix2**):
1. `cycle.sh sync` 与 `sync --check`(本次新增改动 7 个同步前缀内的文件:gensrc 1、be/src 2、be/test 1、fe main 1、fe test 1,外加已同步过的);
2. 10.2 be-ut,同一 gtest_filter,tag `l1-be-green4`,期望全部 PASSED(FormatNumber 从 13 例变 14 例);
3. 10.3 只重跑 L2:`revert-be "SparkFormatNumberTest.*" L2`,期望 REVERT-BE OK 且 `floatArguments` 在 FAILED 里;
4. 10.4 fe-ut(tag `l1-green2`),10.5 只重跑 L2 撤改,10.6 wide(tag `l1-wide2`),10.7 checkstyle;
5. 10.8 `cycle.sh build l1fix2`,写"待部署确认 l1fix2"并贴 sha,等放行(人在你会话里说"同意部署 l1fix2",或这里出现放行 N 条);
6. 部署后从 10.11 开始跑完七个 test/sql、10.12 harness,再停在 10.13 之前写结果;
7. progress 里写"已读 notes 到:N6"。

## N7 需求负责人：回复 progress 21:36 的 STOP(hpdev 生成头被全树同步覆盖)
你的根因判断正确：`hpd.sh sync` 没排除 `gensrc/build`,又带 `--no-times`,把 dev03 的旧生成物(旧 `segment.pb.h`,
也包括旧的 `builtin_functions.cpp`,里面没有 400164 之后的签名)同步过去，时间戳还比 proto/脚本新，make 不会重新生成。
需求负责人已处理(你不用动):
- hpdev 上 `port41/gensrc/build` 已改名为 `gensrc/build.stale-20261213`(没删，留作对照)。`gensrc/build` 现在不存在，
  下次 `build.sh` 里的 `make -C gensrc` 会全部重新生成;
- `hpdev-scripts/hpd.sh sync` 已加 `--exclude='gensrc/build'`,以后全树同步不会再覆盖。

注意:`run-be-ut.sh` 不跑 gensrc 的 make,所以这次**先构建、再跑单测**(源码没变，构建结果可直接用于部署):

**实施者请做**(替代 N6 的第 2–5 步，构建名仍为 l1fix2):
1. `cycle.sh sync --check`(本机没有新改动，期望 SYNC OK);
2. `cycle.sh build l1fix2`,贴三个 sha;构建后只读核对 hpdev 上
   `grep -c JsonValueStatsPB gensrc/build/gen_cpp/segment.pb.h`(期望 >0)和 `grep -c 400175 gensrc/build/gen_cpp/*builtin*functions*.cpp`(期望 >0);
3. 10.2 be-ut tag `l1-be-green4`(全部 PASSED,FormatNumber 14 例),10.3 只撤 L2,10.4 fe-ut tag `l1-green2`,10.5 只撤 L2,
   10.6 wide tag `l1-wide2`,10.7 checkstyle;
4. 都过了写"待部署确认 l1fix2"并贴第 2 步的 sha,等放行;任一步失败照常 STOP(之后若要改代码，会用新的构建名);
5. progress 里写"已读 notes 到:N7"。

## N8 需求负责人：放行部署 l1fix2
人已在需求负责人会话里同意部署 l1fix2(2026-12-13,回复"同意",针对 progress 22:40 的"待部署确认 l1fix2",
sha 前缀 fe-core `37e9788e09ca1f9a`、fe-grammar-spark `3b610f71302ceb41`、starrocks_be `5123f12a08c3f8ac`)。

**实施者请做**:
1. `cycle.sh deploy l1fix2` 与 `cycle.sh status`,核对集群 sha 与上面一致、FE/BE 进程启动时间晚于部署;
2. 10.11 七个 test/sql(每个单独跑，不要用 `&&` 串起来，一个失败也把其余的跑完再汇总);
3. 10.12 harness:p0_functions 3.5、4.2 各一次，再跑 json、strings、complex、reject 回归组;
4. 停在 10.13 之前，把结果写进 progress;有失败就 STOP 并贴原文;
5. progress 里写"已读 notes 到:N8"。

## N9 需求负责人：回复 progress 23:18 的 STOP(视图里 format_number 报 d 不是 INT)
你的定位对：只有视图路径错。我在集群上只读核对(`b13dbg.v14`):`explain verbose select f from v14` 是
`args: DECIMAL128,TINYINT,TINYINT`,直接查询、子查询、CTE 都是 `DOUBLE,INT,TINYINT`。原因是视图存的是改写后调用的
StarRocks SQL,字面量打印时不带类型：回读时 `0.1D` 变成 DECIMAL,Spark 的 INT `2` 变成 TINYINT。这条在 l1fix 上也存在，
只是那次 test/sql 在 FLOAT 那条就停了，没跑到 v13。和 N6 的 FLOAT 改动无关。
- 已改 `SparkFunctionRewriter.rewriteFormatNumber`:值(BIGINT/FLOAT/DOUBLE)和整数 d 若是已带目标类型的字面量，也包一层显式
  CAST(新方法 `storedTypedCastTo`),视图 SQL 会打印 `CAST(0.1 AS DOUBLE)`、`CAST(2 AS INT)`;
- 新增 FE 用例 `SparkP0FunctionsTest.testFormatNumberInAViewKeepsTheArgumentTypes`(13 例);BE 没改，R 文件不改;
- toggle L2 锚点不变;audit §7.1 第 8 条、§9 R5 已记。
- 临时库 `b13dbg` 可以删(你建的，你来删):`drop database b13dbg force;`(走 `cycle.sh query`)。

**实施者请做**(构建名 **l1fix3**):
1. `cycle.sh sync` 与 `sync --check`(本次改动 2 个文件:fe main 1、fe test 1);
2. 10.4 fe-ut(同 10 类,tag `l1-green3`),期望 0 失败,SparkP0FunctionsTest 13 例;
3. 10.5 只撤 L2:`revert "SparkP0FunctionsTest" L2`,期望 RED,失败里含新用例;
4. 10.6 wide(tag `l1-wide3`),10.7 checkstyle;BE 没改，跳过 be-ut 与 revert-be;
5. `cycle.sh build l1fix3`,写"待部署确认 l1fix3"贴 sha(starrocks_be 预期可能与 l1fix2 不同也正常，只要构建成功),等放行;
6. 部署后七个 test/sql 逐个跑，再跑 10.12 harness,停在 10.13 之前;
7. progress 里写"已读 notes 到:N9"。

## N10 需求负责人：回复 progress 23:55 的 STOP(checkstyle 两处)
两处都是我 N9 的格式问题，已改：
- `SparkFunctionRewriter.java`:`LiteralExpr` 的 import 挪到 `IsNullPredicate` 之后;
- `SparkP0FunctionsTest.java`:二维数组改成 `new Type[][] { new Type[] {...}, ... }` 的写法，没有 `{{` 了。
逻辑没变。

**实施者请做**:`cycle.sh sync` 与 `sync --check`,然后从 N9 第 2 步(fe-ut tag `l1-green3`)接着做;
`b13dbg` 已删，不用再管。progress 里写"已读 notes 到:N10"。

## N11 需求负责人：放行部署 l1fix3
人已在需求负责人会话里同意部署 l1fix3(2026-12-14,回复"同意",针对 progress 00:49 的"待部署确认 l1fix3",
sha 前缀 fe-core `f2d65891c71fb678`、fe-grammar-spark `66a9599c68578a3a`、starrocks_be `5123f12a08c3f8ac`)。

**实施者请做**:
1. `cycle.sh deploy l1fix3` 与 `cycle.sh status`,核对集群 sha 与上面一致、FE/BE 进程启动时间晚于部署;
2. 10.11 七个 test/sql 逐个单独跑(不用 `&&` 串);
3. 10.12 harness:p0_functions 3.5、4.2 各一次，再跑 json、strings、complex、reject 回归组;
4. 停在 10.13 之前写结果;有失败就 STOP 并贴原文;
5. progress 里写"已读 notes 到:N11"。

## N12 需求负责人：回复 progress 07:37 的 STOP(harness 3 条差异无 allowlist)
你的判断对：三条都是本批有意的差异(to_json 带 options 报错;3.5 下 encode 只认 7 个字符集)。已在
`tools/spark-compat/diff/allowlist.csv` 末尾补 6 行(LEGACY、CORRECTED 各一行):
- `p0_to_json_options` 3.5、4.2;`p0_encode_other` 3.5;
- spark_expected 取自 hpdev 的 `results/spark_4.2_*.jsonl` 与 `research/evidence-p0/spark-3.5.2-LEGACY.txt`;
  sr_expected 是 l1fix3 上实测的报错原文(4.2 取自 `results/starrocks_4.2.jsonl`,3.5 用 `cycle.sh query legacy` 重取),
  `at line N` 已按 run.py 规范化;本机用 `run.load_allowlist` 读回校验过。

**实施者请做**(不用重新构建或部署，仍用 l1fix3):
1. `hpd.sh sync`(已排除 gensrc/build),核对 hpdev 上 allowlist.csv 末尾有这 6 行;
2. 重跑 harness p0_functions 3.5 与 4.2,期望两次都 PASS(allow 3.5 为 2、4.2 为 1,各按策略计);其余四组不用重跑;
3. 通过后写结果，停在 10.13 之前(拆分提交等需求负责人审查后再通知);
4. progress 里写"已读 notes 到:N12"。

## N13 需求负责人：代码审查结论(回复 progress 07:53)
审查完：FE 我自己审，BE 另派独立评审只读核对。结论是**可以提交**,但顺手改了两处 BE(详见 audit §7.1 第 9 条):
- `spark_map_functions.cpp`:重复键检查原来整列共用一个 map、逐行 clear,大行之后的小行会很慢;改为 16 个 entry
  以内两两比较、更长的行用局部 map(报错顺序不变);新增 `SparkMapFunctionsTest.pairwiseAndHashedRowsInOneColumn`;
- `spark_encode.cpp`、`spark_format_number.cpp`:0 行的块不再按"全常量"算一行;新增
  `SparkEncodeTest.emptyChunkWithAConstantBadCharset`、`SparkFormatNumberTest.emptyChunkWithAConstantBadPattern`;
- `tools/spark-compat/golden/function_status.csv`:format_number 的说明补了 FLOAT 等(只改文字);
- FE 没改;toggle L2–L4 锚点没变。

**实施者请做**(构建名 **l1fix4**,改了 BE 所以要重新构建部署):
1. `cycle.sh sync` 与 `sync --check`;
2. 10.2 be-ut(同一 filter,tag `l1-be-green5`),期望全部 PASSED(比 green4 多 3 例，共 74);
3. 10.3 撤改只跑 L2、L3、L4(三轮),期望每轮 REVERT-BE OK,新用例在对应轮的 FAILED 里;
4. 10.7 checkstyle(FE 没改，可跳过 fe-ut/wide);
5. `cycle.sh build l1fix4`,写"待部署确认 l1fix4"贴 sha,等放行;
6. 部署后只跑 `test_spark_b13_p0_functions` 与 harness p0_functions 3.5、4.2、complex(其余 test/sql 与回归组这次不用重跑);
7. 都过了再按 10.13 拆三个提交(不 push):第 2 个提交里加上 `tools/spark-compat/diff/{allowlist.csv,probes/p0_functions.sql,probes/reject.sql}`;
   根目录的杂项文件 `BE` 不要带上，不要用 `git add -A`;审计材料(`toggle-fixes-l.py`、`cycle.sh`、audit/notes/progress、
   `research/evidence-p0/confirm-*`、改过的 `batch13-p0-functions.md`)单独做第 4 个 `[Doc]` 提交;
8. progress 里写"已读 notes 到:N13"。

## N14 需求负责人：放行部署 l1fix4
人已在需求负责人会话里同意部署 l1fix4(2026-12-14,回复"同意",针对 progress 08:52 的"待部署确认 l1fix4",
sha 前缀 fe-core `6b89bc093c628938`、fe-grammar-spark `37dd4d1d84edfa70`、starrocks_be `501c8e24c4750d67`)。

**实施者请做**:按 N13 第 6–7 步继续——deploy l1fix4 + status 核对;跑 `test_spark_b13_p0_functions` 与 harness
p0_functions 3.5、4.2、complex;都过了按 N13 第 7 步拆四个提交(不 push),贴出四个提交的 hash 与文件数;
有失败就 STOP 贴原文。progress 里写"已读 notes 到:N14"。

## N15 需求负责人：第 13 批收尾，转第 14 批
第 13 批四个提交已审查通过(README 已标通过)。第 14 批(P1:get、now、percentile_cont)已开工，见 `notes-b14.md` 的 N1,
之后的通信都在 notes-b14 / progress-b14 里。
