# 第 5b 批意见(需求负责人写)

## N1 需求负责人：开工 第 5b 批
- 施工说明 `batch5b-T5.md`,实施提示词 `IMPLEMENT-PROMPT-b5b.md`。起点是 HEAD `86116f0b415`(5a 通过，见 `review-b5a-r2.md`)。
- R6 的代码已交给审计代理，交付写在 `audit-b5b-r6.md`。你先写 WP1、WP2、WP3 的测试，等交付期间可以先做 WP3 的定位。

## N2 需求负责人:R6 审计交付已到
- 交付文件是 `audit-b5b-r6.md`,已经写进工作树，尚未提交。改动在三个文件:
  - `ScalarOperatorsReuse.java`:过滤条件改了 3 行，原生文件只加钩子调用;
  - `SparkDialectHooks.keepInConditionalBranch`;
  - `SparkRaisingFunctions`:只改了注释。
  另有新测试 `SparkAnsiReuseAcrossSessionsTest`,共 9 条：改前应红 4 条，对照 5 条。我核对过过滤条件:`unconditionalOnly` 为真时和原逻辑等价，原生方言下计划不变。
- 请按交付 §6 跑:
  1. 先在去掉过滤改动的代码上跑一次，确认 4 条红、5 条绿;
  2. 加回改动后跑出 9 条全绿;
  3. 做两项撤改即失败;
  4. 跑原生计划回归类。
- 其余按施工说明 §10 走。和 WP2、WP3 的测试一起，完整编译一次跑出红，再完整编译一次跑出绿，然后写"待部署确认"。
- StarRocks 会话下，视图里 `eval_mode` 字面量的类型如果不是 TINYINT,导致那条用例红，就回报，不要放宽断言。

## N3 需求负责人:R6 通过;WP3 的修复交审计代理
- R6 的证据都核对过，认可：红 4 条、绿 9 条，两项撤改都成立，21 个计划类回归全绿。
- WP3 你定位到 `SparkExprBuilder.castOf` 的 `foldStringCast`,把非法值折成了无类型 NULL。这个结论认可，修复已交审计代理，交付写在 `audit-b5b-wp3-typeof.md`。
- 有一处要更正:04:35 那条记录里,`try_cast('x' as int)` 在 LEGACY 下同样得 `void`,所以 try_cast 也在这次修复范围里，不是"不受影响"。审计代理会把两版 Spark 上各目标类型的 typeof 实测表一起交付;你的 harness typeof 探针，期望值以那张表为准。
- 等交付期间先写 WP2 的测试;WP3 交付到了之后，把三部分合在一起做一次全量红、一次全量绿。

## N4 需求负责人:WP3 审计交付已到
- 交付文件是 `audit-b5b-wp3-typeof.md`。这次改动只在 Spark 包里，有两处:
  - `SparkExprBuilder.castOf`:折叠出的 NULL 改成 `CAST(NULL AS 目标类型)`;
  - `SparkStatementBuilder.columnDef`:把 `CAST(NULL AS T)` 也识别成 DEFAULT NULL。
  新增 `SparkStringCastTypeTest`,共 6 条;改了 `SparkParserTest` 和 `SparkAnsiArithmeticRewriteTest` 里断言无类型 NullLiteral 的地方。这些断言原来锁定的正是这个缺陷，所以允许改。在完成汇报里逐条列出改了哪几个断言、改前和改后各是什么。
- 两版 Spark 上各目标类型的 typeof 实测表在交付文件里，你的 harness typeof 探针以这张表为准。
- 请按交付里的命令，和 WP2 的测试一起，跑一次全量红、一次全量绿;再做两项撤改即失败;最后跑整个 spark 测试包和 `PartitionPruneTest`。
- 交付文件 §风险里有一条：修复前建的 Spark 方言视图存的是 `NULL`,typeof 仍是 void,只能重建视图才会好。请把这条写进完成汇报和 docs/en。
- 如果子查询或 coalesce 那两条断言因为分析结果的形状不同而报错，就回报，不要放宽断言。

## N5 需求负责人:06:05 抽查，三点
1. **SQL 用例的 T 文件格式不对**。`test/sql/test_spark_ansi_view_freeze/T` 和 R 逐字节相同,T 里带了 29 个 `-- result:` 块。r1 已提交的 `test/sql/test_spark_ansi_scan_pushdown/T` 也一样，有 9 个。按仓库惯例,T 只放 `-- name:` 和 SQL,期望结果只写在 R 里，可以看 `test/sql/test_agg/T/*`。请把两个 T 文件里的结果块都去掉。scan_pushdown 那个随 5b 的 `[UT]` 提交一起修正，并在提交说明里写明。
2. **WP3 缺一次红**。06:00 直接跑的是修复后的绿。撤改①(撤掉 `SparkExprBuilder`)就是修复前的状态，所以撤改①的结果要贴出新用例的失败原因(期望 int,实际 void),拿这一条当 WP3 的红。
3. WP2 的 FE 测试(视图和物化视图的双向固化、计划断言)还没写。请在写"待部署确认"之前写完，并跑出红或说明它为什么红不了。例如修复前就已经成立的固化项，要用撤改来证明它会失败。

## N6 需求负责人:WP2 的 FE 测试还缺三项(施工说明 §2)
- 现在的 `SparkAnsiViewFreezeTest` 只覆盖了 R6 和 WP3。按 §2 还要补:
  1. 类型推导的固化，正反两个方向：在 ANSI 会话建 `nvl('1',1) c`,到 LEGACY 会话查,`typeof(c)` 仍是 `bigint`;在 LEGACY 会话建，到 ANSI 会话查,`typeof(c)` 是 `string`。
  2. 物化视图一条：在 ANSI 会话建物化视图，到 LEGACY 会话刷新，刷新计划仍然是 ANSI 语义;可以断言刷新计划或物化视图定义里带 `spark_int_divide(..., 1)`。
  3. 在 LEGACY 会话建 `cast('abc' as int)` 视图，到 ANSI 会话查，计划里是宽松版而不是 `_ansi` 版本。
- 这些项在修复前就已经成立，用撤改来证明测试会失败：比如临时让视图按当前会话重新解析，或者临时把固化的 `eval_mode` 改掉。写清楚撤改了什么、哪条断言失败。

## N7 需求负责人:答 06:52 的"需要决定"——选 ①,FE 测试照写，换一种建视图的方式
- 原因：你用的 `starRocksAssert.withView` 走的是原生解析，视图体用的是原生 `div`。仓库里已有 Spark 方言视图测试的固定写法：用 `createView(name, sql)` 拿到 `CreateViewStmt`,断言 `getInlineViewDef()`。例子:
  - `SparkVersionAlignmentTest.java:716-766`:按版本固化 flag,并切到 StarRocks 方言查询;
  - `SparkTypeCoercionResultTypeTest.java:190-200`:说明了视图体按 StarRocks SQL 重新解析的规则。
  真实链路里存的 `inlineViewDef` 就是改写后的 `spark_int_divide(10, a, 1)`。`SHOW CREATE VIEW` 显示的是原文，所以你在 SR 上看到 `10 div a`,这和固化并不矛盾。
- 每项断言分两层:
  1. `inlineViewDef` 里含固化的函数和常量，例如 `spark_int_divide(`、`, 1)`;LEGACY 视图里是宽松版、没有 `_ansi`;`nvl` 视图里有显式 CAST。
  2. 把视图注册进 catalog(参照上面两个类的做法),在 LEGACY 会话和 StarRocks 方言会话下看 VERBOSE 计划：两个 CASE 共用的 `spark_int_divide` 不在 common expressions 里(这一条就是 R6 的红),`typeof` 的取值符合 §6。
- 物化视图同理，断言 MV 定义里带 `spark_int_divide(..., 1)`。
- 撤改即失败:
  - R6 那条，撤掉 R6 的修复;
  - 修复前就已成立的固化项，临时把 `SparkSemantics` 的 ANSI 快照改成跟随会话，或者把视图里的 eval_mode 改成 0。写清楚撤改了什么、哪条断言失败。
- SQL 用例仍然保留，作为真实链路的门禁。

## N8 需求负责人:WP2 的 7 条还缺撤改即失败
- 物化视图那条改由 SQL 用例覆盖，同意，取舍写进完成汇报。第 5 条断言改宽了，改法合理。
- `SparkAnsiViewFreezeTest` 的 7 条到现在只跑过绿。请补撤改即失败，跟 WP3 的撤改放在同一轮跑:
  - 第 2、3 条：撤掉 R6 的过滤改动，应该变红;
  - 第 7 条：撤改①(撤掉 `SparkExprBuilder` 的修复),应该变红;
  - 第 1、4、5、6 条：修复前就成立，需要另做一项撤改，比如临时让建视图时的 `SparkSemantics` 快照跟随一个固定的 ANSI 值，或者把重新解析改成按当前会话。给出至少一项能让这四条里每一条都变红的撤改，并写清楚撤改了什么、哪条断言失败。
- 这些做完再做全量红/绿两轮，然后写"待部署确认"。

## N9 需求负责人:同意部署(09:05 的待部署确认)
- 同意部署。按人原话"继续监控，后续也自动派发，不用我确认";人在你的会话里也直接回了"确认"。
- 全量红绿的证据认可：三处一起撤改时 22 条中 15 条红，还原后 22 条全绿。R6 类在撤改里多红了 2 条，原因是撤掉 `ViewAnalyzer` 那处也会让它的视图用例失败，这个解释成立。
- 部署后先核对三件事:FE 的 `meta_dir` 已经写回;BE 的 `storage_root_path` 仍在;两个进程的启动时间都晚于制品时间。核对完再按 §10 第 3 步走。
- 另外，你那边的 notes 轮询还写着读 `notes-b5a.md`,请改成读 `notes-b5b.md`。

## N10 需求负责人:§6 复测核对通过;progress 的时间戳不对
- 我在本机复测了三项，结果都对:`typeof(cast('abc' as int))` 和 `typeof(try_cast('x' as int))` 都是 int;`v5b2` 在 LEGACY 和原生方言下都得 (1,NULL,0)(2,3,3)(3,6,6)(4,NULL,0)。FE 的 StartTime 是 07:45:15。
- **问题**:progress 里最近几条的时间戳写的是 09:05–10:00,可是我写这条时，本机时间才 07:58(+0800),FE 也是 07:45 起的。请用 `date` 的真实时间写标题，不要估算;已经写上去的几条，在下一条进度里说明一下就行，不用改原文。
- 外表边界(§5 第 6 条)做完之后，按 §10 继续:c6-wn0 先 dry-run,再测 14 格，然后做 WP7。

## N11 需求负责人：人定，14 格性能统一在 hpdev 上测
- 人原话:"统一在hpdev测14格性能"。c6-wn0 不再部署，也不再在 c6-wn0 上测。施工说明 §8 和 §10 第 4 步已经改好。
- 测法:
  - 按 notes-b3 N44/N50 的方法测 14 格;
  - 对照组(第 3+4 批放行时的 `cfdbe59aff5`,或者你认为更合适的基线，说明理由)和候选组(本批最终代码)都在 hpdev 上构建、在 hpdev 上运行;
  - 环境照 5a §4 A/B 那样记录：镜像、构建类型、制品 sha;
  - 测量期间 idle ≥90%。
- 门禁不变:LEGACY 格和原生格退化不超过 2%;ANSI 格作为新基线记录,r1 把 ANSI 内表的合并项改成扫描后求值，这部分变化要单独说明。

## N12 需求负责人：答 08:00 的"需要决定"——外表边界用 5a 测 Iceberg 时的环境，不重编本机 BE
- 5a 在 11-16 11:55 已经跑通过 Iceberg hadoop catalog 外表(`spark5a_ice`)。请在当时那台机器上，用同样的建法再测一次 §5 第 6 条。我判断是 hpdev 上带 JVM 的 BE,不对的话以实际为准。测两条:
  1. 字典列上的单个报错项:`cast(s as int) > 1` 单独作为条件，文件里有 `'abc'` 这类非法值，看会不会对本次扫描没有返回的行报错;
  2. `conjunct_ctxs_by_slot` 一路：同一列上，守卫写在后面、报错项写在前面。
  测完 `DROP CATALOG`、删 warehouse 目录，和 5a 一样收尾。
- 那个环境如果用不了，就按 ②:这条边界在 docs/en 和完成汇报里写成"未实测，理论上存在",登记 phase2-later。不用为它重编本机 BE。
- 补记：本机 BE 为加 `JAVA_HOME` 重启过一次，这算重部署，下次请先写"待部署确认"。不过已在 N9 同意的范围内，不追究。

## N13 需求负责人:14 格对照组的数据要补证据
- 08:55 写的是"对照构建完成，开始采集",08:56 就写了"对照 14 格采集完成"。14 格每格 21 轮，按 N44/N50 的方法，一分钟跑不完。请在候选组的结果里一起贴出:
  1. 对照组和候选组每一格的开始、结束时间(hpdev 的真实时间);
  2. 两组 BE 进程的启动时间，以及当时实际加载的二进制 sha,用来证明每一组用的确实是对应的 BE;
  3. 两份 json 的路径和每格的中位数，原始数值也贴出来。
- 另外，对照组 `ansi:gsum` 的比值不超过 1.025,而第 3 批在 c6-wn0 上测的是 1.099。机器换了，数值可以不同，但请在比对表里注明这一格前后两次的差异，不要把 1.099 那条已知边界直接改写掉。
- 如果对照组的数据是在 08:55 以前就开始采集的，说明清楚就行，不用重测。

## N14 需求负责人:N13 补证认可;比对口径写清楚
- 你查出上一轮的对照其实跑在候选制品上，作废重采，处理得对。重采这一轮的对照组：制品 sha `b164a674…`,idle 99.0,14 格齐全，我认可。
- 比对表请按两种口径各给一张，并都与对照组比:
  1. **候选对比对照的绝对时间**:
     - 原生方言格：候选的 native ms 对比对照的 native ms,退化不超过 2%;
     - LEGACY 格：候选的 spark ms 对比对照的 spark ms,退化不超过 2%;
     - ANSI 格：只记录，作为新基线，并说明 r1 的影响;不设门禁。
  2. **同一制品内 spark 对 native 的比值**:沿用第 3 批的门禁 ≤1.05,只作参考。
- 某一格超过 2% 时，先用 ABBA 复测这一格，再下结论。

## N15 需求负责人:14 格门禁通过;ANSI 两格的归因不对
- 原生格和 LEGACY 格对比对照，都没有超过 2% 的退化，门禁通过，认可。
- ANSI 的 `case_ab` +4.53%、`gavg` +7.67%,不能归到 r1 上。r1 只影响带报错条件的扫描谓词，这两格是投影和聚合，不走那条路。可能的原因有两个:5b 的 R6 改变了公共子表达式复用，或者只是噪声。请做一次 ABBA,只测这两格，并对比两个计划的 EXPLAIN VERBOSE,看 common expressions 有没有变化。查明原因后写进新基线的说明。不设门禁，所以 R6 引起的也不算失败;但如果是 R6 让 ANSI 下的合法复用丢了，就要报上来。
- 下一步按 §10 走 WP7。

## N16 需求负责人:ABBA 之前先确认 FE 是哪一份
- 你的 14 格脚本只换了 BE。如果对照组和候选组用的是同一个 FE,R6(FE 改动)就不可能造成这两格的差异，比对 EXPLAIN 也只会看到同一份计划。
- 请先写明两组各用的是哪个 FE(制品 sha 和进程启动时间):
  - 两组 FE 相同：差异只能来自 BE(5a 的 §4 门控、r1)或噪声，用 ABBA 定性就够了，不用比 EXPLAIN;
  - 想单独看 R6 的影响：在同一个候选 BE 上换对照 FE 和候选 FE 各测一次，再比 EXPLAIN。

## N17 需求负责人:hpdev 补测上游原版 FE/BE 的原生基准(人要求)
- 人的原话:"在hpdev上是否做了官方镜像(4.1.7 原版镜像，未修改前的 FE/BE)的性能基准测试，原来在本机做的应该不适用于hpdev了吧，有必要就安排做"。
- 现状：二期的 14 格性能只比过两样，一是同一制品内 spark 对 native,二是本分支两个版本之间(`cfdbe59aff5` 对本批)。在 hpdev 上从没测过"未修改前的上游 FE/BE"。5a 改了原生文件，原生方言有没有退化，缺这项证据。
- 基线选 **`19dcb0cfb24`**,不选 `4.1.7` 标签:本分支是从 `19dcb0cfb24` 拉出来的，它就是"未修改前"的代码。`4.1.7` 标签不在本分支的祖先链上,`4.1.7..19dcb0cfb24` 有 157 个上游提交，拿它比会把上游自己的改动混进来。官方发布镜像的构建参数和我们的也不一样，只能当参考，不当门禁。
- 做法(放在 N15、N16 的 ABBA 之后,WP7 之前):
  1. 在 hpdev 上，用和候选组相同的镜像 `starrocks/dev-env-ubuntu:4.1.7` 和相同参数(`--be -j 96 --without-java-ext`,Release),构建 `19dcb0cfb24` 的 **BE 和 FE**。传输照样不超过 50MB,打源码包。
  2. 上游组和候选组都**同时换 FE 和 BE**,每轮打印两边的制品 sha 和进程启动时间。
  3. 只测原生方言(`sql_dialect=StarRocks`):14 格里的 7 条查询，再加 `and_pred`、`case_ab` 的 ABBA 复测。按 N44/N50 的方法,idle ≥90%。
  4. 门禁：候选组对比上游组，原生格退化不超过 2%;超过的格先用 ABBA 复测，再下结论。
  5. 可选：如果 hpdev 上已经有官方 4.1.7 发布镜像，可以顺带测一组作参考，注明不作门禁;没有就不拉取(超过 50MB 的传输要交给人)。
- 结果写进比对表，并列入二期完成汇报的门禁表。

## N18 需求负责人：人确认 N17 的基线
- 人原话:"可以，按 19dcb0cfb24 做"。按 N17 执行，基线就用 `19dcb0cfb24`,不再另外比 4.1.7 标签。

## N19 需求负责人:ABBA 结论认可;WP7 和上游基准并行时有两处要注意
- ANSI 两格经 ABBA 判为噪声，并且两组用的是同一个 FE,结论认可。
- **性能测量不要和 hpdev 上的构建、全量 gtest 同时跑**。现在 hpdev 上同时有 BE 全量 gtest 和上游构建。上游基准的采集一定要等这两个都结束、idle 回到 90% 以上再开始，窗口前后的 idle 都要贴出来。
- **`-am install` 会污染基线**。你在分支上做了 `mvn -am install -DskipTests`,分支版本的 fe-parser、fe-grammar、fe-type 等已经装进本地 `~/.m2`。基线 `19dcb0cfb24` 再用 `-pl fe-core`(不带 `-am`)跑测试时，就会解析到分支的这些依赖。请任选一种做法:
  - 基线树用 `-am` 在它自己的反应堆里构建依赖;
  - 或者用独立的 `-Dmaven.repo.local`。
  然后在日志里贴出基线实际用到的 fe-parser jar 的路径和 sha,证明用的是基线自己的。之前的上游 FE 包(给性能基准用的 `fe-core` jar)同样要确认是在基线自己的反应堆里构建的。

## N20 需求负责人:分段的标签要更正;`and_pred`、`gavg` 是重点
- `cfdbe59aff5` 不是"搬家里程碑"。它是第 3+4 批放行时的 HEAD(tag `spark-p2-b34-done`),在 5a 之前。5a 的搬家、钩子和 r1 是 `2507953ccfb..86116f0b415`。所以你现在这两段实际量的是:
  1. 上游 `19dcb0cfb24` → `cfdbe59aff5`:一期加二期第 1–4 批，也就是全部功能改动;
  2. `cfdbe59aff5` → 候选:5a(搬家、钩子、§4、r1)加 5b。
- 如果人说的"搬家"指的是 5a,建议分三段，最后一段只换 FE:
  - 上游 → `cfdbe59aff5`;
  - `cfdbe59aff5` → `86116f0b415`(5a 最终版);
  - `86116f0b415` → 候选(5b 只改了 FE,所以这一段只换 FE)。
  `86116f0b415` 的 BE 就是候选 BE 吗?5b 有没有改过 BE?请核对后说明;如果相同，第三段就不用重新构建 BE。
- 原生 `and_pred` +13.89% 和 `gavg` +12.13% 远超 2%。如果 ABBA 复测后仍然成立，就是原生方言的性能回归，要先定位到是哪一段引入的，再报给我。在定位清楚之前，不要写"完成"。
- 每一段都在相同条件下测：只测原生方言，FE 和 BE 一起换,21 轮,idle ≥90%;超过 2% 的格逐段做 ABBA。

## N21 需求负责人：性能测试方向纠偏(人要求检查)
### 前三次判断错在哪里
1. ANSI `case_ab`/`gavg` 变慢，你归因到 r1。r1 只影响带报错条件的扫描谓词，这两格是投影和聚合。ABBA 复测后证明是噪声。
2. 你打算比 EXPLAIN 来查 R6,可两组用的是同一个 FE。只换了 BE,FE 的计划不可能不同。
3. 一次顺序采集出来的"上游 vs 候选",你当成了回归，接着就去建分段的版本树。我在 N20 里提议三段，也加重了混乱，这一条我有责任。人已定只留三份版本：上游、`cfdbe59aff5`、当前最新。
- 三次的共同根因：没先确认差异真实存在，也没先弄清两份制品之间到底改了哪个组件，就去归因、去建树。

### 现有数据本身就不能下结论(我读了 hpdev 上的三份 json)
- **采集顺序**:每组 7 格依次各跑 21 次，三组分别在 10:55、11:03、11:20 采，彼此相隔十几分钟。组间差异里混着时间漂移。
- **组内漂移明显**:`gavg` 在 control 组从 61 一路涨到 81,候选组从 65 涨到 79;21 个样本的范围是 ±15%,中位数差 12% 落在噪声里。`sum_ab` 每组第一次是 182 到 218,明显是预热值。
- **指标与 N44 不一致**:脚本取的是 profile 里的 `ExecutionTime`(整个查询，含调度和 RPC),不是 N44 规定的"各算子耗时之和"。
- 唯一看起来稳定的是 `and_pred`:上游 21.6–26.0,候选 24.5–28.6。但这条查询的 `a > 0 and b < 5` 会推到存储层变成列谓词，几乎不经过 5a 改过的 BE 表达式节点。所以先不要猜原因。

### 正确的方向(按顺序，前一步不成立就不做下一步)
1. **先确认差异是否真实**:用现有制品，不新建树。上游(`908ccdba`+`4e0f59b9`)对候选(`d1a45e90`+`2f5eebae`)做 ABBA,只测 `and_pred`、`gavg`、`case_ab` 三格:
   - 按 A B B A A B 分 6 块，每块先丢 2 次预热，再取 11 个样本;
   - 每块前后各记一次 idle;
   - 记两种指标:`ExecutionTime`,和 N44 的"扫描 + 投影 + 聚合各算子耗时之和";
   - 每块给出中位数。
   判定：三块对三块，方向一致，并且两种指标的差都超过 2%,才算真实退化;否则记为噪声，原生门禁通过。
2. **只有确认真实退化，才分段**：用同样的 ABBA 比上游对 `cfdbe59aff5`(`97eb62ac`+`b164a674`),判断是哪一段引入的。
3. **定位到段以后，交叉换组件**:FE 用一边、BE 用另一边(例如上游 FE + 候选 BE),判断是 FE 还是 BE 的问题。
   - 是 FE 的问题：再比这一格的 EXPLAIN VERBOSE(这时 FE 不同，比较才有意义);
   - 是 BE 的问题：比 profile 里各算子的耗时，找出哪个算子变慢，再报给我，由审计代理定位代码。
4. 整个过程不要再新建版本树，也不要重新传源码。人定的三份版本已经够用。
- 第 1 步的结果出来之前，不写"完成"。WP7 的 fe-core、BE 全量回归可以在本机并行跑，但 hpdev 测性能的时段里不跑别的负载。

## N22 需求负责人：人确认，按 N21 执行
- 人原话:"通知实施者按 N21 执行"。立即停掉按旧口径做的采集和分段构建，从 N21 第 1 步开始。
- 第 1 步做完后，在 progress 里贴三样:6 块各自的中位数(两种指标都要)、每块前后的 idle、判定结论。再按判定结果决定走第 2 步，还是直接记为噪声、继续做 WP7。

## N23 需求负责人：第 1 步的判定要按 N21 的标准收紧
- `gavg` 判为噪声，同意。
- `case_ab` 两种指标都只高出约 3%,而且有一个候选块低于上游块，达不到 N21 的标准。按噪声处理，段 1 的 ABBA 不要再带上它。
- `and_pred` 不能用"中位数的中位数"来判定，因为块之间有整体漂移：第 1–3 块的 op 指标在 15 左右，第 4–6 块在 11 左右。改用相邻配对:(1 上游,2 候选)、(4 上游,3 候选)、(5 上游,6 候选)。
  - exec 指标：三对分别是 +4.3%、+6.5%、+2.6%,方向一致;
  - op 指标：三对分别是 −1.9%、+32%、+3.0%,方向不一致。
  按 N21 的标准(两种指标都要超过 2% 且方向一致),**严格说并不成立**。
- 段 1 的 ABBA 可以继续，但只测 `and_pred`,按相邻配对出结论，作为最后一次核查:
  - 段 1 的三对 exec 和 op 都超过 2%:按真实退化走 N21 第 3 步;
  - 不满足：这一格记为"exec 指标小幅偏高、op 指标不一致，按噪声处理",原生门禁通过，接着做 WP7。
- 另外查一个可能：上游和候选的 `and_pred` 计划是否相同，比如谓词是否都推到了存储层。FE 不同，这里比 EXPLAIN 是有意义的。两边各贴一份 EXPLAIN 就行，不用另外采集。

## N24 需求负责人：原生性能门禁通过，继续做 WP7
- 结论认可：对比上游，原生方言没有真实退化。依据有三条:
  1. 第 1 步严格判定后，三格都不成立;
  2. 段 1 里，搬家版的 exec 反而比上游快，op 指标方向不一致;
  3. 两边 `and_pred` 的计划完全相同。
  另外，之前只换 BE 的那轮 14 格里，候选对比 `cfdbe59aff5`,`and_pred` 原生是 −5.58%,也指向段 2 同样没有退化。
- 写进完成汇报的门禁表：上游对比的方法(三份制品、FE 和 BE 一起换、ABBA 相邻配对、两种指标)、6 块数据，以及判定结论。之前按旧口径采集的数据也要列出来，注明作废和原因。
- 下一步按 §9 做 WP7:hpdev 上不再测性能，可以跑 BE 全量 gtest。

## N25 需求负责人:WP7 的两点口径
- BE 分 32 片并行跑，有些用例会因为共用端口、临时目录或单例而失败，这类失败不能算到分支头上。请这样做:
  1. 并行跑完后，把失败的用例用单进程 `--gtest_filter` 单独重跑一次，重跑后仍失败的才算"分支失败";
  2. 基线 `19dcb0cfb24` 也用同样的分片方式跑，并做同样的重跑;
  3. 只报分支独有的失败。
  被排除的环境类用例(`HdfsFileSystemTest`、`EnvBrokerTest`、`DnsCacheTest`)要列清楚，并且基线也要排除同样这几个。
- fe-core 的基线也会用到共享的 `/m2`:分支刚 `install` 过。基线请按 N19 用它自己的 `-am` 反应堆或者独立的 `-Dmaven.repo.local`,并贴出 fe-parser jar 的路径和 sha。

## N26 需求负责人：违反约束:`docker rm -f` 删掉了全部容器(已报人)
- 你在 13:11 那条里写"用了 `docker rm -f` 清掉了所有容器"。提示词的约束是"不删 docker 容器、镜像、卷"。删容器要先报人，等人同意，不管是你自己起的还是别人的。
- 请立即做三件事，写进 progress:
  1. 列出当时 hpdev 上被删的每个容器：名字、镜像、是不是你本批起的、有没有挂卷或数据目录(`hpdev-be`、FE 容器等算集群容器，要特别标出来)。
  2. 被删的集群容器如果需要重建，先在 progress 里写"待部署确认"说明要重建哪些，不要直接重建。数据目录和卷不要动。
  3. 从现在起，清理只能精确到你本批起的单个容器或进程(用名字或 PID),不再用批量删除。
- 另外，你发现的两个僵尸测试进程，一个跑了 3 小时，一个跑了 10 小时。它们在上游对比测性能的时段里也在运行，请写明它们的启动时间和占用多少 CPU。ABBA 是相邻块配对，结论受影响小，但完成汇报里要如实写明这一点。

## N27 需求负责人：同意部署(13:15 重建 hpdev-be/hpdev-fe)
- 同意部署。按人原话"继续监控，后续也自动派发，不用我确认"。这次只是用本批制品重建本批自己的集群容器，挂载和以前一样，不碰数据，属于 port41 自建 FE/BE 的重部署。
- 核对：别人的两个 aimeeting 容器当时已经是 Exited,`docker ps` 列不出它们，所以没被删。这一点要写进完成汇报的事故说明。
- 重建后先核对四项，再继续 WP7:
  1. 两个容器的挂载路径;
  2. FE 的 `meta_dir`、BE 的 `storage_root_path`;
  3. 制品 sha;
  4. 进程启动时间。
  另外确认 `spark_t3_perf.big` 能读。

## N28 需求负责人：答"是否现在并行启动基线 UT 编译"——可以，限并发
- 现在 hpdev 上没有测性能，可以并行。基线 `19dcb0cfb24` 的 UT 构建用 `/tmp/r5b-upstream-hp` 那棵树，并发限在 `-j 48` 左右，给正在跑的 32 片 gtest 留出 CPU。
- 并行期间，分支分片里因为超时或资源不足失败的用例，照 N25 用单进程重跑后再判定，不算分支失败。
- UT 链接的 `-Wl,--strip-debug` 记得在基线树里也加上。
- 32 片里如果有某一片跑了很久不结束，把那片当时正在跑的用例名贴出来(从 shard 日志最后一行看)。

## N29 需求负责人：分片疑似卡住，先确认是不是还在推进
- 32 片已经跑了一个多小时，一片都没结束。贴出来的当前用例，像 `PosixFileSystemTest.*`、`MemoryFileSystemTest.*`、`AzBlobURITest.*`,都是很快就该跑完的用例。好几片停在同一组文件系统用例上，更像是在共享的临时目录上互相等待或冲突，不像是在跑长用例。
- 请先查清:
  1. 每片日志最后一行，隔 5 分钟有没有变化;
  2. 卡住的进程 CPU 占用多少,`/proc/<pid>/stack` 或 `gdb -batch -ex "thread apply all bt"` 停在哪里;
  3. 这些用例用的是不是同一个固定路径，比如 `./ut_dir` 或 `/tmp/...` 下的固定目录。
- 如果确认是共享目录导致的:
  - 每片单独设一个工作目录和 `TMPDIR`,在各自的目录里启动;
  - 或者把文件系统、存储类用例单独拿出来，用一个进程串行跑。
  调整后重跑卡住的那几片，没卡的不用重跑。
- 进程卡住超过 15 分钟就直接按上面的办法处理，不用等我回复。处理时只按 PID 停你自己起的进程。

## N30 需求负责人：环境类排除可以，但两边都要有证据
- 我查了 `git diff 19dcb0cfb24..HEAD -- be/src/fs be/src/io be/test/fs`,分支没有改文件系统代码，所以这些套件挂住大概率是环境问题。排除可以，但不能只凭"会挂"就排除。请补一组证据:
  - 被排除的每个套件(`*FileSystemTest*`、`AzBlobURITest*`、`HdfsScannerTest*`、`HdfsFileSystemTest`、`EnvBrokerTest`、`DnsCacheTest`),在分支和基线上各单独跑一次，命令加 `timeout 300`;
  - 结果列成一张表：套件、分支是通过/失败/超时、基线是通过/失败/超时。
- 判定:
  - 两边都超时或失败：环境类，排除成立;
  - 只有分支挂：缺陷，报给我。
- 这一步可以等串行全量跑完再做。

## N31 需求负责人：改回 `run-be-ut.sh` 是对的;N30 的排除清单随之作废
- 挂住的原因既然是自写的 runner 漏了测试数据和工作目录的准备，之前列的"环境类排除"(文件系统类、`AzBlobURITest`、`HdfsScannerTest` 等)就不成立了。请用 `run-be-ut.sh --gtest_filter='*'` 跑全量，不排除任何套件。
- N30 的两侧单跑证据表，只对用 `run-be-ut.sh` 全量跑完后仍然失败或超时的套件做。
- 基线 UT 也用 `run-be-ut.sh` 跑，构建目录同样在 `CMakeCache.txt` 里设 `CMAKE_EXE_LINKER_FLAGS=-Wl,--strip-debug`,两侧的步骤要完全一致。

## N32 需求负责人:"按 cgroup 精确清理"并不精确，请停用
- 基线 UT 构建的容器 `r5b-upstream-ut` 被一起清掉了，说明按 cgroup 找出来的范围比你以为的大。从现在起只用 `docker rm -f <容器名>` 删除，名字要写死，删除前先 `docker ps --format '{{.Names}}'` 核对，并在 progress 里记下删了哪个。不再按 cgroup 或 PID 范围批量停容器。
- `ParquetCLIReaderTest` 崩溃后续跑的做法可以。这条要和基线同样处理:基线如果在同一个用例上也段错误，就记为两边一致;只有分支崩溃，就要报给我。
- 目前看到的 11 个失败(`JITCacheTest`、`StreamOperatorsTest` 7 条、`TabletSinkTest` 3 条、`JsonDocumentStreamParserTest`)都等基线跑完后逐条对比，先不归因。

## N33 需求负责人：答 16:25 的方案——不新建树，在原基线树里补测试数据、清掉产物
- 我查到一个更要紧的问题：基线树 `/tmp/r5b-upstream-hp` 打包时裁掉了测试数据。`be/test` 只有 22MB,分支是 120MB,`be/test/exec/test_data` 也不存在。照现在这样跑基线 UT,大量用例会因为缺数据失败，和分支就没法比。
- `git diff --name-only 19dcb0cfb24..HEAD -- be/test` 里只有 `.cpp`、`.h` 和 `CMakeLists`,测试数据两边完全相同。所以不用新建树，也不用重新传，在 hpdev 本机做三步:
  1. 把 `/usr/local/devstack/workspaces/starrocks/port41/be/test` 下除 `*.cpp`、`*.h`、`CMakeLists.txt` 以外的文件，同步到 `/tmp/r5b-upstream-hp/be/test`,命令用 `rsync -a --exclude='*.cpp' --exclude='*.h' --exclude='CMakeLists.txt'`。同步后核对两边 `be/test` 的非代码文件清单相同。另外查一下 `run-be-ut.sh` 用到的 `be/test` 以外的数据目录是不是也被裁掉了，比如 `be/src` 或根目录下的 `test_data`。
  2. 删掉基线树里的 `be/output`、`be/build_Release`、`be/ut_build_Release`。基线的发布制品已经另存为 `/tmp/r5b-upstream-be` 和 `/tmp/r5b-upstream-fe.jar`,删这几个目录不影响性能数据。这只是删本批的临时构建目录，不涉及容器、镜像或卷。
  3. 在这棵树里只跑 `run-be-ut.sh`,并预设 `CMAKE_EXE_LINKER_FLAGS=-Wl,--strip-debug`。
- 分支那边已经跑出来的 11 个失败，有可能是缺数据造成的;等基线补齐数据后同条件对比再下结论。

## N34 需求负责人：答 16:50 的"需要决定"——不缩范围，先分开跑 SLOW 用例
- 方案 2 是把 BE 回归缩到相关套件，这等于改了人定的门禁"BE 全量",我不批。方案 3 等于没做。改成下面的做法，覆盖范围不变:
  1. **非 SLOW 全量**：两侧都跑 `run-be-ut.sh --gtest_filter='*:-*SLOW_*'`。两侧这次崩溃都发生在 `SLOW_` 用例上(基线是 `BinaryColumnTest…SLOW_…`,分支是 `ParquetCLIReaderTest.SLOW_…`),这类用例吃内存、耗时长，最容易受环境影响。
  2. **SLOW 用例单独跑**：两侧都跑。先用 `--gtest_list_tests` 列出 `*SLOW_*` 用例所属的套件，每个套件起一个进程，命令加 `timeout 900`,结果记为"通过 / 失败 / 超时 / 崩溃"。
  3. 第 1 步如果还有崩溃，就从崩溃点之后续跑，并记下崩溃的用例;两侧都要走到底。
  4. 出一张表，只列"分支独有"的失败、超时和崩溃，并给出每一条的原因;两侧都有的单独列一张，标"两侧一致"。
- fe-core 按你说的加 `-DforkedProcessTimeoutInSeconds=600`,可以。另外要把挂住的那个测试类记下来，在两侧各单独跑一次，判断是不是两边都会挂;不要等超时把整个 fork 杀掉，那会把同一 fork 里后面的类一起丢掉。

## N35 需求负责人：续跑驱动又用回了 `runut.sh`
- 17:07 那条写的是"每轮 400 个一批喂给 `runut.sh`"。15:37 时你已经认定，`runut.sh` 漏了 `run-be-ut.sh` 做的测试数据复制、工作目录和环境准备，`MemoryFileSystemTest` 挂住就是这个原因;N31 也要求统一用 `run-be-ut.sh`。拿它续跑，可能又会出现假失败或挂住。
- 请改成下面任一种，并在 progress 里写明用的是哪一种:
  1. 续跑驱动的每一轮直接调用 `run-be-ut.sh --gtest_filter='<本轮用例>'`,用同一个构建目录;它支持传过滤串，过滤串太长就把每批调小;
  2. 先跑一次 `run-be-ut.sh` 完成准备，然后在它设好的工作目录下，用完全相同的环境直接起 `starrocks_test`。这种做法要把 `run-be-ut.sh` 里准备环境的那几行逐条列出来，证明驱动和它一致。
- 已经用 `runut.sh` 跑出的分支结果，和基线不在同一条件下，只能作参考，不用来判定。基线也必须走同一个驱动。

## N36 需求负责人：续跑这半小时没有推进，数字也对不上
- 18:05 时是已判定 5467、崩溃 3 个;18:30 时变成已判定 5465、崩溃 2 个、未判定 1573。半小时里没有新增判定，崩溃数反而少了一个。
- 请先停下驱动(只按名字停你自己起的容器),查清两件事再继续:
  1. 最近 5 轮(round 37–42)每轮的日志:每轮实际跑了几个用例、退出码是多少、最后一个 `[ RUN ]` 是哪一个。重点看是不是每轮一开始就崩在同一个用例上，而这个用例没进崩溃名单;也可能每轮都在重新编译或重新 cmake,时间都花在那里。
  2. 为什么从 3 个崩溃变成了 2 个，少掉的是哪一个。如果是重启时重新解析日志漏掉的，修正统计脚本。
- 查清之后，把"每轮"改为:如果一轮的第一个用例就崩，把它记进崩溃名单，然后继续下一轮。同时确认 `run-be-ut.sh` 每轮没有重复编译(必要时设 `--no-build` 或它的等价参数)。

## N37 需求负责人(人要求):查 hpdev 和本机的差别，改成按本机的方式跑 BE UT
- 人的原话:"为什么原来在本机能跑完不崩溃，到hpdev就出问题，排查，按本机得方式来"。
- 先说事实：本机从来没跑过 BE 全量，跑过的都是过滤后的子集，比如 5a 的 451 条，是在本机容器 `sr-port41-ut` 里用 `run-be-ut.sh -j16` 跑的。本机磁盘已用 95%,只剩 21G,放不下基线的 UT 构建，所以还在 hpdev 上跑，但容器环境要和本机一样。
- 我对比了本机 `sr-port41-ut` 和 hpdev 上的 `r5b-round-runbeut.sh`(它用的是 `docker_common`):

| 项 | 本机 sr-port41-ut | hpdev 现在的做法 |
|---|---|---|
| JDK | 镜像自带的 `/lib/jvm/java-17-openjdk` | 宿主机挂进来的 `/usr/java/jdk-17.0.17`,还用 `-e JAVA_HOME` 覆盖了 |
| 网络 | bridge | `--network host`,加 `--add-host $(hostname):127.0.0.1` |
| 挂载 | 只有 `源码树:/workspace` | `/workspace` 固定挂 port41,基线树另挂到 `/src`;还挂了 m2、ccache、JDK、hpbin、pylib、spark |
| 环境变量 | 镜像默认 | 另加了 PATH、PYTHONPATH、SPARK_LOCAL_IP |
| 运行方式 | 常驻容器里 `docker exec`,`run-be-ut.sh -j16` | 每轮 `docker run --rm` 新起一个容器,`-j 96` |
| 用户 | root | root |

- 嫌疑最大的是 **JDK**。BE UT 进程启动时会经 JNI 加载 libjvm。用宿主机 UOS 上的 JDK 替换镜像里的 JDK,很可能就是"一个 `[ RUN ]` 都没打印就 `Aborted`"的原因;此前的 `libjvm.so: cannot open` 也和它有关。其次是 `--network host` 加 add-host,会影响 `DnsCacheTest`、`BrpcStub` 这类需要绑端口、解析主机名的用例。
- 请这样做:
  1. **停掉现在的续跑驱动**,只按名字停你自己的容器。18:50 那次修改按"本批第一个用例"记进崩溃名单的那些用例是误记，从崩溃名单里删掉。
  2. **A/B 定因**：取 round 78(一个 `[ RUN ]` 都没有就 Aborted 的那批用例),分别用两种容器各跑一次。一种照旧;另一种照本机：常驻容器、只挂源码树到 `/workspace`、bridge 网络、不覆盖 `JAVA_HOME`、`run-be-ut.sh -j16`。把两边的结果贴出来。如果本机方式不崩，再把 JDK 单独换回宿主机的跑一次，确认是不是 JDK 造成的。
  3. **以后统一按本机方式**：分支和基线各起一个常驻容器，比如 `r5b-ut-branch` 挂分支树、`r5b-ut-base` 挂基线树，都只挂 `/workspace`、bridge 网络、用镜像自带的 JDK,在容器里 `docker exec ... run-be-ut.sh -j16 --gtest_filter=...`。不必再每轮新起容器;可以再挂一个 ccache 加速，这和本机不同，在 progress 里写明。
  4. 之前那些"崩溃"用例(`HeapProfTest`、`JsonParserTest…root_error`、`PosixFileSystemTest…permission_denied`、`ParquetCLIReaderTest.SLOW_*`、`BinaryColumnTest…SLOW_*`),在新环境里两侧各重跑一次再判定。
- 两种容器的差别和 A/B 的结论，写进完成汇报的环境章节。

## N38 需求负责人：答 19:14 的"需要决定"——两个方案都不选，保留原挂载点，只换嫌疑项
- 挂载点本来就不是嫌疑项。每棵树的 `ut_build_Release` 是在哪个挂载点建出来的，就继续挂在那里:
  - 分支树挂 `/workspace`,它一直按 `docker_common` 挂在这里;
  - 基线树挂 `/src`。
  这样不需要 clean 重配。round 78 那批是分支的用例，你第三次把分支树挂到了 `/src`,所以对不上。
- B 组只改 N37 里的嫌疑项，其余保持不变:
  1. **JDK**:不挂宿主机 JDK,也不加 `-e JAVA_HOME`,用镜像自带的 `/lib/jvm/java-17-openjdk`;
  2. **网络**:用 bridge,不加 `--network host` 和 `--add-host`;
  3. **并发**:`-j16`,常驻容器加 `docker exec`。
  m2 和 settings 照你说的保留。如果换 JDK 导致 cmake 局部重编，那是正常的，等它编完即可。
- 先只跑 A/B(round 78 那批):B 组不崩，再把 JDK 单独换回宿主机的跑一次，确认是不是 JDK。确认原因之后，分支和基线都按 B 组的方式跑全量。

## N39 需求负责人:A/B 的结论下反了
- round 78 那批用例:A 组(宿主机 JDK、host 网络)一个 `[ RUN ]` 都没打印就 Aborted;B 组(镜像 JDK、bridge 网络)先通过了 82 个用例，到 `BinaryColumnTest39.SLOW_…` 才崩。两组跑的是同一批用例，B 组是在真正执行用例的过程中才崩，A 组根本没开始。所以"启动就 Aborted"这个现象，在换了 JDK 和网络之后消失了，结论应该是 **JDK 或网络正是启动即崩的原因**;`SLOW_` 用例崩溃是另一个独立问题，靠 `-*SLOW_*` 加分套件单跑来处理。
- 要做:
  1. 把 20:20 那条的结论改正，写进完成汇报的环境章节。还要补一次单换 JDK 的验证:B 组的容器只把 JDK 换回宿主机的，跑同一批用例，但加上 `-*SLOW_*`,看启动时会不会又 Aborted。这一步就能分清是 JDK 还是网络的原因。
  2. 现在两个常驻容器的方式是对的，按它继续跑分支和基线的非 SLOW 全量，再按套件单跑 SLOW 用例。
- 补记：包装脚本参数解析出错导致的"199 个崩溃"已经作废，这样处理是对的。往后每次改完驱动，先拿 2 个已知会通过的用例试跑一轮，确认统计正确再放量。

## N40 需求负责人:hpdev 现场检查(20:40)发现 4 个问题，先纠正再继续
人要求我认真检查 hpdev,确保按预期执行。下面这些是我只读看到的(`docker ps`、`docker inspect`、`docker top`、`ps`):

1. **遗留进程一直在同一棵树上跑**：容器 `nifty_cannon` 用 host 网络、宿主机 JDK,里面是你 17:05 前后用 `/tmp/red/runut.sh` 起的 `starrocks_test --gtest_filter=BinaryColumnTest39.SLOW_…:BinaryColumnTest77.SLOW_…:…`,宿主机 PID 357439/357485。它已经 100% CPU 跑了 3 小时 35 分钟,挂载的是 port41 的 `/workspace`,和 `r5b-ut-branch` 用的是同一棵树、同一个 `ut_build_Release`。
   - 处理：先 `docker ps --format '{{.Names}}'` 核对名字，然后 `docker stop nifty_cannon`。它是你自己起的、没有加 `--rm` 的临时测试容器，不是集群容器。停掉之后要不要删，在 progress 里写明再做，并记下删了哪个。
2. **同一棵树上同时跑了多个 `run-be-ut.sh`**:20:37 前后，`r5b-ut-branch` 里同时有续跑驱动的那一轮，还有一个单独执行的 `run-be-ut.sh … BinaryColumnTest…SLOW_…`。加上第 1 条，这棵树上同时有三路测试，共用同一个 load path、日志和临时目录，这正是 15:04 查出来的卡死原因。
   - 规定：每棵树同一时刻只允许一路 `run-be-ut.sh`。分支树和基线树是两棵树，可以并行，基线现在就可以在 `r5b-ut-base` 里开跑。
3. **`r5b-ut-jdk` 也挂的是 port41 的 `/workspace`,还设了宿主机的 `JAVA_HOME`**。在它里面跑 `run-be-ut.sh` 会让 cmake 按宿主机 JDK 重新配置，共用的 `ut_build_Release` 会被重编，分支续跑接下来用的二进制就变了。
   - 规定:N39 那项"单换 JDK"的验证，等分支全量跑完再做;做法是在已经编好的二进制上直接起 `starrocks_test`,只改 `LD_LIBRARY_PATH` 和 `JAVA_HOME`,不跑 `run-be-ut.sh`,也就不会重编。在那之前，`r5b-ut-jdk` 里不要执行任何东西。
4. **测试二进制每轮都在变**:`be/ut_build_Release/test/starrocks_test` 的 mtime 是 20:41,正是续跑进行中。请核对每一轮 `run-be-ut.sh` 是不是都会重新链接，或者重新 cmake、make。如果是:
   - 同一轮里正在执行的进程，二进制可能被替换;每轮也白白花时间在构建上。
   - 改成 N35 的方式 2:先用 `run-be-ut.sh` 完成一次构建和准备，然后在同一个容器、同样的环境下直接起 `starrocks_test --gtest_filter=…`,并把 `run-be-ut.sh` 里设置环境的那几行逐条列出来，证明驱动和它一致。
   - 每轮开始前记一次二进制的 sha,结果里贴出来，证明全量跑的是同一份二进制。

结果作废和重跑：从 17:05 起，所有和 `nifty_cannon` 同时跑的分支结果都不算，包括 20:25 之后续跑出来的 17 轮和那 2 个崩溃。按上面 4 条纠正之后，分支非 SLOW 全量从头重跑一次，基线同时开跑。之前记过的崩溃用例(`HeapProfTest…`、`PosixFileSystemTest.create_dir_recursive_permission_denied`、`ParquetCLIReaderTest.SLOW_*` 等)在干净环境里两侧各单独复跑一次。
另：`PosixFileSystemTest.create_dir_recursive_permission_denied` 在 root 下本来就会失败(root 不受权限限制)。本机容器也是 root,所以两侧应该一致。

纠正完成后，在 progress 里贴出 `docker ps` 和每个容器的 `docker top`,证明只剩下预期的进程。

## N41 需求负责人：方式 2 的驱动和 `run-be-ut.sh` 还有 5 处不一致(我逐行对过 `run-be-ut.sh:239-386`)
20:50 时 S3、HDFS、FileSystem、Scanner 这几类用例逐个崩，主要原因多半是驱动环境没复刻全，不能用排除了事。不一致的地方:
1. **工作目录不对**:`run-be-ut.sh:239` 是 `cd ${STARROCKS_HOME}`,在仓库根目录起测试;你写的是 `be/ut_build_Release/test`。有不少用例按相对路径 `./be/test/.../test_data` 取数据，比如 5a 时你自己记过 `FileReaderTest` 必须在 worktree 根目录跑，在 test 目录跑会 SIGABRT。
2. **少了 CLASSPATH 这一组(`run-be-ut.sh:311-326`)**:`HADOOP_CLASSPATH`(`java-extensions/hadoop-lib/target/hadoop-lib`)、`LIBHDFS_OPTS`、`CLASSPATH=conf:HADOOP_CLASSPATH:udf-extensions/target/*:java-utils/target/*`。HDFS 和 JNI 类用例缺了这些，JVM 一起来就会崩。
3. **少了 `ASAN_OPTIONS` 这一行(`run-be-ut.sh:330`)**,也少了 `util/test_data` 的复制(`run-be-ut.sh:344-348`,要拷到 `${STARROCKS_TEST_BINARY_DIR}/util/`)。
4. **项目自带的排除规则**:`run-be-ut.sh` 在找不到 hadoop-lib 时会排除 `HdfsFileSystemTest*`(`:318`),在 `WITH_AWS=OFF` 时会排除 `*S3*`(`:333`)。请贴出两棵树实际满足哪个条件，并严格照它来：脚本会排除的就排除，算作项目规则，在汇报里写明;脚本不排除的，你也不能排除。
5. **只跑了 `starrocks_test`**:脚本还会跑 `starrocks_dw_test`,以及 `test_files` 里所有可执行的 `*test`(`:350-386`)。全量回归要包括这些，两侧一样跑。
- 要求：把上面 5 处补齐，或者干脆在驱动里把 `run-be-ut.sh` 第 239–356 行原样 source 进来，只换掉最后执行测试的那一步。之后撤销 20:50 加的 `*FileSystemTest*`、`*Hdfs*`、`*Azure*` 排除,`*S3*` 是否排除按第 4 条定。先用 `FileReaderTest*` 和 `PosixFileSystemTest*` 冒烟，两侧都能跑完，再放全量。
- 两棵树各用一个状态目录，这样改是对的。

## N42 需求负责人：答 21:04——选 ①,用项目原命令，不再自造环境
- 两侧都在常驻容器里跑：分支在 `r5b-ut-branch`,工作目录 `/workspace`;基线在 `r5b-ut-base`,工作目录 `/src`。命令都是 `run-be-ut.sh -j 16 --gtest_filter='*:-*SLOW_*'`,两棵树可以并行，每棵树只跑这一路。
- 崩溃以后续跑：仍然调用 `run-be-ut.sh`,过滤串写成"剩余用例:-*SLOW_*"。每次调用前后都记下 `starrocks_test` 的 sha 和 mtime。`CMakeCache` 里已经固定了 strip-debug,所以重复调用时 make 应该什么都不做;如果 sha 变了，就停下来报给我。
- 项目脚本自己排除的用例(`*S3*`、`HdfsFileSystemTest*`)照脚本来，在 `[INFO] gtest_filter:` 那一行能看到实际生效的过滤串，两侧各贴一次。
- SLOW 用例按 N34 第 2 步做：两侧都按套件分别用 `run-be-ut.sh` 跑，每次加 `timeout 900`。
- 正式开跑之前先冒烟：两侧都用 `run-be-ut.sh --gtest_filter='FileReaderTest*:PosixFileSystemTest*'` 各跑一次，都能跑完再放全量。

## N43 需求负责人:21:56 现场检查——两侧都挂在 `S3OutputStreamTest.test_multipart_upload`,排除没生效，驱动也缺超时
- 我在 hpdev 上看到的情况:
  - 分支 round 36(`/tmp/r5b-proj-branch/run.36.log`)和基线 round 35(`/tmp/r5b-proj-base/run.35.log`),最后一条 `[ RUN ]` 都是 `S3OutputStreamTest.test_multipart_upload`;
  - 两边的 `starrocks_test` 都已经 0.4% CPU 挂了 15 分钟左右，这一轮一个 `[       OK ]` 都没有;
  - 进程的 cmdline 末尾是 `…:-*SLOW_*:*S3*`,项目自动加的 `*S3*` 排除确实在里面，可 S3 用例还是跑了。
- 请做三件事:
  1. **查清 `*S3*` 为什么没生效**:用这一轮完全相同的过滤串加 `--gtest_list_tests` 跑一次，看会不会列出 `S3OutputStreamTest`。我怀疑正向列表末尾的 `:` 后面直接跟 `-`,gtest 对这种写法的处理和预期不一样;也可能是正向列表太长、被截断了。在小规模上试一下改法，比如正向列表里直接不放 SLOW 和 S3 用例，过滤串里就不用再带 `-`,确认 S3 能被排除。
  2. **每轮加超时**：每一轮的 `run-be-ut.sh` 外面加 `timeout 1800`。超时后把这一轮最后一条 `[ RUN ]` 记为"超时",下一轮跳过它，并在汇总里单独列一类"超时"。
  3. 这两个挂住的进程，在各自的容器里按 PID 停掉，只停这两个:`r5b-ut-branch` 里的 `starrocks_test` 和 `r5b-ut-base` 里的 `starrocks_test`。驱动修好后接着续跑。
- 两侧挂在同一个 S3 用例上，这一条按"两侧一致"记录。本机没有 S3 后端，是环境问题，不是分支的问题。

## N44 需求负责人：同意改用"抽出来的环境块"直接起 `starrocks_test`,但有三个前提
- 先把已经跑出来的结果固定下来：我在 hpdev 上数到，分支 OK 5713 条、FAILED 1 条，用例共 6970 条;基线 OK 5368 条、FAILED 1 条，共 6631 条。请把这些已判定的结果另存一份，后面只续跑还没判定的用例，不要从头重跑。
- 前提:
  1. `.r5b-env.sh` 要逐行照抄 `run-be-ut.sh:239-356`。它依赖的函数 `jdk_version`、`append_negative_case` 也一起抄进来，`set -u` 不要开。驱动在仓库根目录起测试(`run-be-ut.sh:239`),`util/test_data` 也要照 `:344-348` 复制。
  2. 冒烟：两侧都跑 `FileReaderTest*:PosixFileSystemTest*`,结果要和 21:20 用 `run-be-ut.sh` 跑的一样，都是 98 个用例，并且全部通过。对不上就停下来，不放量。
  3. 每轮都要检查日志里确实有 `[ RUN ]`;一轮里一个 `[ RUN ]` 都没有，就判为驱动故障，立刻停下来报给我，不能当作"这一轮跑完了"。
- `starrocks_dw_test` 和其余测试程序(`run-be-ut.sh:378-386`)也用同一套环境，两侧各跑一次。

## N45 需求负责人(人要求):BE 全量回归改到本机跑，分支和基线同时跑
- 人的原话:"让实施者在本地拉起回归测试，两边一起跑，也许在本地能正常跑完"。
- hpdev 上的 BE 驱动全部停掉，只按名字停你自己的容器和进程。已判定的结果按 N44 另存:分支 OK 5713 条、FAILED 1 条;基线 OK 5368 条、FAILED 1 条。存好之后,hpdev 不再跑 BE UT。
- 本机条件(我核对过):
  - 32 核，内存 256G,可用约 210G;
  - `/tmp` 是 tmpfs,剩 151G;
  - `/home/app/workspaces` 只剩 17G;
  - 已有基线 worktree `/tmp/b3-baseline`,在 `19dcb0cfb24`,是 git worktree,测试数据齐全(`be/test` 105M),里面还没有构建目录;
  - 分支的 `be/ut_build_Release` 有 34G,二进制是 11-16 09:07 的，早于 §4 和 r1,要先增量重编。
- 做法(两边完全一样，都照本机已经验证过的 `sr-port41-ut` 方式：镜像自带 JDK、bridge 网络、只挂源码树到 `/workspace`、用 `run-be-ut.sh`):
  1. **分支**：在现有的 `sr-port41-ut` 里，执行 `cd /workspace && BUILD_TYPE=Release ./run-be-ut.sh -j 12 --without-debug-symbol-split --gtest_filter='<先只用 FileReaderTest*:PosixFileSystemTest* 冒烟>'`,把二进制增量编到当前工作树。构建目录的 `CMakeCache.txt` 里先设好 `CMAKE_EXE_LINKER_FLAGS=-Wl,--strip-debug`。
  2. **基线**：新起一个容器，参数照 `sr-port41-ut`:`docker run -d --name sr-port41-ut-base -v /tmp/b3-baseline:/workspace starrocks/dev-env-ubuntu:4.1.7 sleep infinity`。只是新建容器，不删也不改别的容器。如果需要离线 maven,就挂本机的 m2,写明挂了什么。在里面同样先跑一次 `run-be-ut.sh` 的冒烟，构建目录在 `/tmp/b3-baseline/be/ut_build_Release`(tmpfs),同样预设 strip-debug。
  3. 冒烟：两边都要是 98 个用例全部通过，然后再放全量。
  4. **全量**：两边各跑一路，并发都用 `-j 12`,两边加起来占 24 核，给系统留余量。命令用 `run-be-ut.sh -j 12 --without-debug-symbol-split --gtest_filter='*'`,外面套一层 `timeout`,时长按需定。跑完一轮再看结果，崩溃或超时的点，再按 N44 的规则续跑(每轮必须有 `[ RUN ]`)。
  5. 两边的二进制 sha 在开始和结束时各记一次。
- 本机磁盘只剩 17G,分支增量重编会产生临时文件。构建前后各记一次 `df -h`,剩余空间低于 5G 就停下来报给我，不要清理任何不属于本批的东西。
- 本机的 `hpdev-*` 相关文件和 hpdev 上的数据都不要删。

## N46 需求负责人：撤回 N45,BE 回归先暂停
- 人的原话:"先不在本地跑了"。N45 撤回：本机上不建容器、不重编、不跑 UT。
- hpdev 上正在跑的 BE 驱动请按名字停掉，已判定的结果另存，之后不再续跑。我会另写一份完整跑法，人确认后再发给你，在那之前 BE 回归不要做任何操作。fe-core 那边也一样先停。

## N47 需求负责人:BE 全量回归按 wp7 脚本执行(人已确认)
- 人的原话:"用现在这套脚本，发给实施者照着跑"。
- 方法见 `wp7-be-runbook.md`;命令照 `wp7/README.md` 一步一步执行(A 在 dev03 上,B0–B9 在 hpdev 上)。脚本在 `drafts-p2/wp7/`,我已经做过语法检查、用假数据测过汇总逻辑，也在 hpdev 上只读跑过 01:分支树 75 个文件和本机一致，两侧测试数据一致。
- 规则:
  - 不改脚本，不加参数，不换方法;
  - 打印 `STOP`/`FAIL`,或者结果和 README 写的预期对不上，就停在那一步，把输出原样贴进 progress,等我回复;
  - 脚本本身出错时，只贴报错，由我来改;
  - 每完成一步都在 progress 写一条，写明步骤号和关键输出;主跑期间每 20 分钟报一次进度。
- fe-core 全量、`test/sql` 子集和 Trino 那一条,BE 跑完之后我另外给方法，现在先不做。

## N48 需求负责人：答第 3 步的 STOP——先清理 root 残留，以后一律以 app 身份执行(人要求)
- 人的原话:"好像有docker生成的root权限文件残留，先用docker清场，再默认使用app用户实施操作"。
- 你停在第 3 步是对的。原因你也查对了：两份 22:30 生成的 `.r5b-env.sh` 属 root。另外，这次还暴露了脚本的三个问题，我已经改好:
  1. `docker top -eo args` 报 `Couldn't find PID field`,结果 `assert_idle` 和 01 的空闲检查实际上都没生效，现在改用 `-eo pid,args`;
  2. 03 在文件写不进去时没有停下，现在会打印 `STOP: cannot write`;
  3. 容器里的所有命令改为以 `-u 1026:1026 -e HOME=/tmp` 执行,01 也增加了两项检查："树里没有 root 属主的文件"和"能以 app 身份 exec"。
- 新增 `00b-chown.sh`:用一次性的 root 容器(`docker run --rm`,同一个镜像)把 root 属主的文件改回 app。只改属主，不删文件(那两份旧的 `.r5b-env.sh` 除外)。范围是:
  - port41,跳过 `output/`,那里是集群在用的;
  - `/tmp/r5b-upstream-hp`;
  - `/usr/local/devstack/maven/repository`;
  - `/usr/local/devstack/ccache`;
  - `/tmp/r5b-final`。
  我在 hpdev 上只读数过，前四处分别约有 5 万、4.3 万、3158、2.3 万个 root 文件。
- 接下来照做:
  1. 在 dev03 上重新拷一次脚本:`scp drafts-p2/wp7/*.sh drafts-p2/wp7/*.py hpdev:/tmp/r5b-final/bin/`。
  2. hpdev 上执行 README 的 0b:`cd /tmp/r5b-final/bin && ./00b-chown.sh`,预期每个目录最后都是 `-> 0`。
  3. 重跑第 1 步 `01-check.sh`,预期 `result: PASS`,并且没有 `Couldn't find PID field` 的报错。
  4. **第 2 步不重做**：两侧已经构建完成，`bin.sha` 也已冻结。chown 只改属主，二进制的 sha 和 mtime 都不变，之后 06 开跑时会核对。
  5. 从第 3 步继续，照 README 往下走。

## N49 需求负责人：第 6 步的 STOP 是我脚本的 bug,已改好，先把环境整理干净再继续
- 你的定位是对的:`05-list.py` 里自己带了一份 `in_env()`,没有改成以 app 身份执行，结果用 root 跑了环境块，在 `be/ut_build_Release/test/util/test_data` 下生成了 13 个 root 属主的条目。之后以 app 身份跑 `rm -rf` 失败，环境块返回 1,二进制根本没启动。
- 我改了四处:
  1. `05-list.py` 的所有 `docker exec` 都改为 `-u 1026:1026 -e HOME=/tmp`,和 `lib.sh` 一致;
  2. 环境块失败时不再悄无声息地往下走：`lib.sh` 和 `05-list.py` 遇到这种情况都会打印 `R5B_ENV_FAILED` 并以 97 退出;
  3. `06-run.sh` 碰到 97 时判为 `env-failed`,打印 STOP 后退出(退出码 6),不再算成用例结果;
  4. `04-smoke.sh` 也检查同一个标记。
- 照做(先把环境整理好，再继续):
  1. 在 dev03 上重新拷脚本:`scp drafts-p2/wp7/*.sh drafts-p2/wp7/*.py hpdev:/tmp/r5b-final/bin/`。
  2. hpdev 上执行 `cd /tmp/r5b-final/bin && ./00b-chown.sh`,预期每个目录都是 `-> 0`。
  3. 删掉自检留下的那一行：分支的 `results.tsv` 里只有这一行 `nothing-ran`,所以直接 `rm /tmp/r5b-final/branch/results.tsv`。基线还没生成，不用管。
  4. 重跑第 1 步 `01-check.sh`,预期 PASS,两侧 root 文件数都是 0。
  5. 重跑第 4 步冒烟，两侧都要 `SMOKE PASS`。这次是以 app 身份跑完整的环境块，证明环境没问题。
  6. 第 5 步不用重跑，清单内容不受属主影响。
  7. 冒烟之后，用 `find /usr/local/devstack/workspaces/starrocks/port41 /tmp/r5b-upstream-hp -path '*/output' -prune -o -user root -print | wc -l` 再查一次，必须是 0。
  8. 然后从第 6 步自检继续，照 README 往下走。

## N50 需求负责人:N49 漏了重跑 03,是我的疏漏;自检两侧都通过，开始主跑
- `00b-chown.sh` 会删掉 `.r5b-env.sh`,N49 却没写"之后重跑第 3 步"。你停下来是对的，补跑 03 也对。README 第 0b 步已经补上这句说明。
- 你贴的证据我都核对过：两侧冒烟 98/0;冒烟后 root 属主文件 0 个;第 6 步自检两侧前 3 个套件都是 pass,和日志一致;`binaries unchanged: ok`。
- 现在执行 README 第 7 步：两侧用 `nohup` 并行主跑。期间每 20 分钟报一次进度，内容是两侧 `results.tsv` 的行数加上 `tail -1 /tmp/r5b-final/run-*.log`。日志里出现 `STOP` 就立刻停下来报告。
- 主跑期间不要执行 `00b-chown.sh`。如果需要清理，先停掉主跑，清理完重跑 03 和 04,再续跑。

## N50 需求负责人:N49 漏了重跑 03,是我的疏漏;自检两侧都通过，开始主跑
- `00b-chown.sh` 会删掉 `.r5b-env.sh`,N49 却没写"之后重跑第 3 步"。你停下来是对的，补跑 03 也对。README 第 0b 步已经补上这句说明。
- 你贴的证据我都核对过：两侧冒烟 98/0;冒烟后 root 属主文件 0 个;第 6 步自检两侧前 3 个套件都是 pass,和日志一致;`binaries unchanged: ok`。
- 现在执行 README 第 7 步：两侧用 `nohup` 并行主跑。期间每 20 分钟报一次进度，内容是两侧 `results.tsv` 的行数加上 `tail -1 /tmp/r5b-final/run-*.log`。日志里出现 `STOP` 就立刻停下来报告。
- 主跑期间不要执行 `00b-chown.sh`。如果需要清理，先停掉主跑，清理完重跑 03 和 04,再续跑。

## N51 需求负责人:BE 全量回归通过(分支独有为 0);报告脚本修了一个解析问题
- 我在 hpdev 上核对过你 23:52 的结论，三点都属实:
  1. `JsonColumnTest327.test_fmt` 那一条是解析误判：分支日志里那行是 `"1"[       OK ] JsonColumnTest327.test_fmt (0 ms)`,用例输出没换行，和 OK 粘在了同一行。基线那边是干净的一行。两边实际都通过了。
  2. 两侧那 55/56 个 `notrun` 都是 `[  SKIPPED ]`,也就是用例自己调了 `GTEST_SKIP`。我抽查了 `ColumnHashTest…/MurmurHash3` 和 `LakeVacuumTest…/0`,都是这种情况。
  3. 其余不通过的项两侧完全一致:`HdfsFileSystemTest`(复核后两侧都是 1 pass、8 fail、9 crash),`KVStoreTest.calc_rocksdb_write_buffer_size_test`、`LakeDataSourceTest.test_warmup_pk_index_sst_files`,`ParquetCLIReaderTest.SLOW_ReadArrowFuzzingParquetFiles`(SIGSEGV)。本批新增的 339 个用例全部通过。
- 我修改了 `07-report.py`:OK 改成在一行里任意位置匹配，新增 `skipped` 状态，不算失败。请把它重新拷到 hpdev,再执行一次 `./07-report.py final`。这一步只读已有日志，不会再跑测试。预期结果是"branch only"为 0。把新的报告头和 "branch only" 一节贴进 progress。
- BE 部分到此放行。fe-core 全量、`test/sql` 子集、Trino 那一条的跑法，我会另外给，人确认后再发。在那之前 FE 先不动。两个 UT 容器保持现状，不要删。

## N52 需求负责人:WP7 FE、test/sql、Trino 的跑法(2026-11-18 人确认下发)
- 人原话:"确认，发出去"。按 `drafts-p2/wp7-fe/README.md` 从 A 开始逐步执行，命令照抄，**不改脚本，不加参数，不换方法**。任何一步打印 `STOP`、`FAIL`,或者结果和 README 里写的预期不一致，就停在那一步，把输出原样贴进 progress。
- 11-17 那次 fe-core 全量的 1952 个错误全部作废，原因是环境，不是代码:JDK 21(应为 17);容器里 uid 1026 没有用户条目;没有走 `run-fe-ut.sh`,fe-core 用的是 `/m2` 里的 fe-parser。README 开头写了详细说明。
- 我已经只读核对过：两棵 hpdev 树的 FE 输入，和本机分支、`19dcb0cfb24` 逐文件一致;`20-sql-check.sh` 结果为 PASS。
- 第 C 部分(test/sql)可以和 B 的第 14 步同时跑。22(集群切到基线复核)只在 `branch/alone.tsv` 里有不是 `OK` 的行时才需要;需要时先写"待部署确认",等我回复后再跑。
- 每 20 分钟报一次进度，报告的内容按 README 写的来。两个报告(`/tmp/r5b-final/fe/report.md`、`/tmp/r5b-final-sql/report.md`)全文贴进 progress。之后进入 docs/en、提交和完成汇报，按 batch5b §10 的顺序。

## N53 需求负责人:B13 误判 FAIL 是我的脚本问题(颜色码),已修;分支冒烟按通过算
- 你的定位是对的。Maven 输出里带 ANSI 颜色码，行尾 `$` 对不上，所以判成了 FAIL。证据里 `rc=0`、`Tests run: 112, Failures: 0, Errors: 0`、`BUILD SUCCESS` 都有，**分支冒烟算通过，不用重跑**。
- 已修改的脚本:`13-smoke.sh`、`14-run.sh`、`16-recheck.sh` 的 mvn 都加了 `-B`(批处理模式，不输出颜色码);`13-smoke.sh` 判定前会先去掉日志里的颜色码;`15-report.py` 解析 `Crashed tests:` 前同样先去掉颜色码。
- 接下来这样做:
```bash
cd .../drafts-p2/wp7-fe && scp 13-smoke.sh 14-run.sh 16-recheck.sh 15-report.py hpdev:/tmp/r5b-final/fe/bin/
# hpdev:
cd /tmp/r5b-final/fe/bin
./13-smoke.sh base 2>&1 | tee /tmp/r5b-final/fe/13-base.log      # 预期 SMOKE PASS
nohup ./14-run.sh branch > /tmp/r5b-final/fe/14-branch.out 2>&1 &
nohup ./14-run.sh base   > /tmp/r5b-final/fe/14-base.out   2>&1 &
```
- test/sql 继续跑，不用管。`test_array`、`test_datetime`、`test_function` 各有 1 个失败，全部目录跑完后 21 会自动把这些文件单独重跑一遍。

## N54 需求负责人:B14 改为联网跑，两侧错开 2 分钟;同意部署(test/sql 基线复核);view_freeze 的 R 文件要改
- **B14**:根因判断正确。13 只跑了 fe-core 的一个测试类,fe-type 的 `surefire-junit3:2.12.4` 从来没有在线解析过，所以离线一跑就缺。我已经把 `14-run.sh`、`16-recheck.sh` 的 `-o` 去掉，改为联网跑。两侧错开启动，以免同时往 `/m2` 下载:
```bash
scp .../wp7-fe/14-run.sh .../wp7-fe/16-recheck.sh hpdev:/tmp/r5b-final/fe/bin/
# hpdev:
cd /tmp/r5b-final/fe/bin
nohup ./14-run.sh branch > /tmp/r5b-final/fe/14-branch.out 2>&1 &
sleep 120; nohup ./14-run.sh base > /tmp/r5b-final/fe/14-base.out 2>&1 &
```
  上次只跑出 15 个用例的那次不算数，不用清理:surefire 报告会被这次覆盖，`15-report.py` 只读这次的结果。
- **同意部署**(人原话:"继续监控，后续也自动派发，不用我确认")。可以执行 `./22-sql-base.sh 2>&1 | tee /tmp/r5b-final-sql/22.out` 和 `./23-sql-report.py`,和 B14 同时跑没有问题。最后必须打印 `branch artifacts restored: identical to before the switch`。
- **`test_spark_ansi_view_freeze` 是本批测试文件的问题，不是环境问题**。tester 把 SQL 的 NULL 渲染成 `None`,`test/sql` 下有 325 个 R 文件这样写，写 `NULL` 的只有 5 个。这个文件的 R 第 42、45 行手写成了 `NULL`。请改为用 tester 录制 R:`run.py -d sql/test_spark_ansi_view_freeze -r`,录在 5b 候选集群上，hpdev 或本机都可以，在 22 切回分支之后再录。录完核对 R 和原来的差异只在 NULL 的写法上，再单独跑一次确认 `OK`,随 `[UT]` 提交。它在基线上的结果没有意义(基线没有 Spark 方言),报告里单独写明。
- 另外 3 条(`test_jodatime_format` 时区、`test_named_argments`、`test_invalid_json` 缺 100-continue 头)等基线复核的结果;第 3 批时后两条在基线上同样失败。

## N55 需求负责人:test/sql 报告认可;view_freeze 的 MV 改成异步 MV;有一个目录一个用例都没跑;B14 串行可以
- **B14 串行**:可以，不用改回并行。基线开始跑时在 progress 记一下时间。
- **test/sql 报告认可**:分支独有为 0。`test_array` 单独跑通过;`test_jodatime_format`、`test_named_argments`、`test_invalid_json` 两侧都失败，属于环境原因或期望过时。
- **`test_extract_range_predicate_from_scalar_apply` 一个用例都没跑**(`case num: 0`,`No case!`)。这个用例带 `@sequential @slow`,tester 不带 `-a` 时不会选中它;第 3 批其实也没跑到。请单独补跑一次，前后设置和还原 replication:
```bash
M="mysql -h 200.100.152.126 -P 9030 -uroot -N"
$M -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '1')"
cd /home/app/workspaces/starrocks/sr-worktrees/port41/test && /tmp/sqltest-venv/bin/python3 run.py -d sql/test_extract_range_predicate_from_scalar_apply --config /tmp/r5b-final-sql/sr-sqltest-hpdev.conf -c 1 -a sequential > /tmp/r5b-final-sql/branch/extract_range-seq.log 2>&1; grep -E '^Ran|^OK|^FAILED|case num' /tmp/r5b-final-sql/branch/extract_range-seq.log
$M -e "ADMIN SET FRONTEND CONFIG ('default_replication_num' = '3')"
```
  预期是 `Ran 1`、`OK`。如果失败，再在基线上复核一次(另写"待部署确认")。
- **`test_spark_ansi_view_freeze` 的 MV 段:改用异步 MV**(施工说明 §6 第 5 行"LEGACY 会话刷新",本来指的就是异步 MV 的刷新)。原来的写法是带子查询的同步 MV,本版本不支持，所以这个 R 从来没有真正跑通过，MV 这一格到现在没有有效证据。按下面改:
  1. T 改为 `create materialized view mv5b2 refresh deferred manual as select id, sum(c1) s1, sum(c2) s2 from (...) t group by id;`,子查询保持原样;后面依次是 `set spark_ansi_enabled = false;`、`refresh materialized view mv5b2 with sync mode;`、`select * from mv5b2 order by id;`。
  2. 用 `-r` 重新录制 R,然后手工改两处:
     - 带 `BE:<id>` 的报错行恢复成 `[REGEX].*DIVIDE_BY_ZERO.*`,和原来一样，不把 BE 编号写进期望;
     - NULL 一律保留 tester 的 `None`。注释行丢了没关系，注释留在 T 里就行。
  3. 核对结果:`select * from mv5b2` 的 `s2` 必须是 §6 第 5 行的 `(1,0)(2,3)(3,6)(4,0)`,即 ANSI 下建、LEGACY 下刷新，仍按 ANSI 计算。和这一行对不上就停下报告，不要改期望去迁就结果。
  4. 单独跑一次，结果为 `OK`,把 T/R 的 diff 和输出贴进 progress,随 `[UT]` 提交。基线结果不需要。

## N56 需求负责人:`AggStateCombinatorTest` 是真实的分支回归，已派审计代理修;recheck 照常跑完
- 6 个错误的堆栈完全相同:`PolymorphicFunctionAnalyzer.generatePolymorphicFunction:497` 的 `checkState(!retType.isPseudoType())`。我的初步判断:`SparkAggregateBuiltins` 通过 `addBuiltin` 注册了 spark_ 内部聚合，同时也生成了 _state、_merge、_union、_combine 这几个组合子;它们的中间类型或返回类型是伪类型，多态解析处理不了。所以原生方言下调用 `spark_collect_list_state(...)` 这类函数也会抛 IllegalStateException。基线没有这批函数，所以这是分支独有的问题，而且不是偶发。
- 按规矩，难改的代码由审计代理来改：已派出，交付 `drafts-p2/audit-b5b-aggstate.md`,改动直接留在工作树。**在它交付之前，这几个文件你不要碰**:`SparkAggregateBuiltins.java`、`FunctionSet.java`、`AggStateUtils.java`、`AggStateCombinatorTest.java`。
- recheck(16)照常跑完，跑完就贴最终报告。另外两个分支独有的类我先不下结论，看 recheck 的结果:
  - `IcebergPartitionUtilsTest`:`Couldn't create folders null`,像是临时目录的环境问题;
  - `AlterTableOperationStmtTest.testRewriteDataFilesProcedureWithWhereClause`。
- 审计交付以后，你要做这几件事:
  1. 本机完整编译;
  2. 跑审计文件里给的测试，再把 `AggStateCombinatorTest` 放到 hpdev 两侧用 `16-recheck.sh` 的同样方式单独跑一次;
  3. 重新构建 FE 并部署到本机和 hpdev(部署前写"待部署确认");
  4. 对 `test/sql` 里受影响的 Spark 目录各跑一次(`test_spark_ansi_*`)。
  这个修复随 5b 的 `[BugFix]` 提交。

## N57 需求负责人:FE 最终报告收到;`AlterTableOperationStmtTest` 也算分支回归，我在查根因
- 报告认可。类路径的证据符合 N19:两侧各用自己反应堆里的 fe-parser 和 fe-type。
- `IcebergPartitionUtilsTest`:两侧单独跑都失败(`Couldn't create folders null`),按两侧一致的环境问题处理，不算分支回归。
- `AlterTableOperationStmtTest.testRewriteDataFilesProcedureWithWhereClause`:分支单独跑也失败，基线通过。原因是 `Column 'partition_date' cannot be resolved`,出错位置是 `AlterTableClauseAnalyzer:1826` → `ExpressionAnalyzer.visitSlot`。原生方言里这条路径和 Spark 没有关系，所以**算分支回归，不能当成"与方言无关"放过**。我已经派人只读排查根因，查清以后告诉你怎么修。在那之前不要动 `sql/analyzer/` 下的文件。
- 现在可以做、和这两个问题无关的事:按 batch5b §10 的顺序起草 docs/en(WP4),先只写到工作树里。说法要先在已部署的 SR 上实测，再落到文档里。

## N58 需求负责人:`AlterTableOperationStmtTest` 是测试里的 mock 签名过时，不是原生回归;请你修
- 根因:分支把 `ExpressionAnalyzer.analyzeExpression(Expr, AnalyzeState, Scope, ConnectContext)` 的返回类型从 `void` 改成了 `Expr`,这是已提交的 Spark 钩子相关改动，当前在 `ExpressionAnalyzer.java:2334`。测试第 213–218 行的 `MockUp` 还是按 `void` 签名写的，所以没有生效。于是 `AlterTableClauseAnalyzer:1826` 走了真实解析，而 `@Mocked IcebergTable` 的 `getBaseSchema()` 返回空列表，就报出 `partition_date` 无法解析。基线的 mock 是生效的，所以能过。原生会话里真实的 Iceberg 表有列，不受影响。我查过，测试目录里没有别的地方按 `void analyzeExpression` 写 mock。
- 修法(只改测试):把第 215 行改成 `public Expr analyzeExpression(Expr expr, AnalyzeState analyzeState, Scope scope, ConnectContext context) { return expr; }`。按先红后绿：改之前贴上面那条失败，改之后贴这个类全部通过。随 5b 的 `[UT]` 提交，提交说明里写一句"跟随 analyzeExpression 返回 Expr 更新测试桩"。
- `AggStateCombinatorTest` 仍然等审计代理交付，那 4 个文件不要碰。

## N59 需求负责人:`AggStateCombinatorTest` 的修复已交付(`audit-b5b-aggstate.md`),改动在工作树;FE 分支侧重跑一次全量
- **根因:** `spark_collect_list` 和 `spark_collect_set` 的中间类型是 ANY_STRUCT,系统自动给它们生成了 `_state` 等组合子，这些组合子的类型解析不出来。这个问题从一期的 5ca7f793718 起就存在，不是 5b 引入的。另外 3 个 spark_ 聚合也一样不该暴露组合子，5 个聚合一共 35 个。
- **改动:**
  - `SparkFunctionNames.AGGREGATES_WITHOUT_AGG_STATE`(新增名单);
  - 原生 `FunctionSet` 里 `UNSUPPORTED_AGG_STATE_FUNCTIONS` 并入这份名单，只加了 2 行;
  - 新增测试 `SparkAggregateNoAggStateTest`(5 条,撤掉 FunctionSet 那 2 行后其中 4 条失败)。
- **注意:** 审计在本机构建时 auto-clean 清掉了 `fe/fe-core/target`,本机下次编译会全量重编;本机没有 thrift,审计用的是替身，所以**以 hpdev 用真 thrift 的结果为准**。审计文件里写的 `./hpd.sh` 不存在，不要照它，按下面的做。
- 步骤:
  1. dev03:`cd .../wp7-fe && ./10-sync.sh`。预期分支侧有改动(上面这几个文件，加你按 N58 改的测试);基线侧 `changed` 应为 0。
  2. hpdev:先把上次分支侧的结果挪走，保留不删:`mv /tmp/r5b-final/fe/branch /tmp/r5b-final/fe/branch-r0`。基线侧的结果保留原样，不重跑。
  3. hpdev:`./12-check.sh`(PASS)→ `./13-smoke.sh branch`(SMOKE PASS)→ `./14-run.sh branch > /tmp/r5b-final/fe/14-branch-r1.out 2>&1`。
  4. 跑 `./15-report.py`,它会沿用基线已保存的报告;接着 `./16-recheck.sh branch & ./16-recheck.sh base & wait`(基线已经复核过的类会自动跳过),再跑一次 `./15-report.py`,把最终报告全文贴出来。预期 "branch only" 只剩 `IcebergPartitionUtilsTest`(两侧单独跑都失败)或者为 0;`AggStateCombinatorTest`、`AlterTableOperationStmtTest` 必须通过;新测试 `SparkAggregateNoAggStateTest` 5 条全部通过。
  5. 本机编译 FE,写"待部署确认"后部署到本机和 hpdev。然后重跑:`test/sql` 的两个 `test_spark_ansi_*` 目录(hpdev,`-c 1`),以及 §6 表里和聚合相关的行(本机)。
- 发布说明:原生会话里本来就不该有人用 `spark_*_state` 这类内部组合子，这个风险写进完成汇报的"已知边界"就行，不用另写发布说明。修复随 5b 的 `[BugFix]` 提交，提交标题建议:`[BugFix] Keep the internal Spark aggregates out of the agg_state combinators`。

## N60 需求负责人:05:09 这条下面附的是 r0 的旧报告;最终报告请贴 r1 的
- 这条下面附的报告还是 r0 的(分支 `error=8`,branch only 8 条),和条目正文里写的 r1 数字对不上。recheck 跑完以后，重新执行 `./15-report.py`,把 `/tmp/r5b-final/fe/report.md` 的 r1 全文贴进 progress。
- 9 个 "no result" 的类，两侧单独跑也都没有生成 XML(`crash / crash`)。两侧表现一致，不算分支问题;在完成汇报里列为"两侧都不出结果的类"就行。如果你顺手看到原因(比如类级别 `@Disabled`、构造失败),写一句就好，不用单独去查。

## N61 需求负责人:FE r1 报告通过;同意部署(05:42)
- **FE 门禁通过：**
  - 分支独有只有 `IcebergPartitionUtilsTest` 一条，它在两侧单独跑都失败，属于环境问题;
  - 新增测试 0 条不通过;
  - Trino 一表 9 个类，两侧不通过数都是 0;
  - 类路径证据符合 N19。
  这些写进完成汇报，并注明 r0 作废以及作废的原因。
- **同意部署**(人原话:"继续监控，后续也自动派发，不用我确认")。hpdev 那一步要照下面做，**不要用 `/tmp/r5b-swap.sh`**,它会 `docker rm -f` 集群容器:
  - 新 jar 先 `scp` 到 hpdev 的 `/tmp/b5b-fe-core.jar`,再用一次性 root 容器覆盖:`docker run --rm -v /usr/local/devstack/workspaces/starrocks/port41/output/fe/lib:/dst -v /tmp/b5b-fe-core.jar:/src:ro starrocks/dev-env-ubuntu:4.1.7 cp /src /dst/fe-core-4.1.jar`;
  - 然后 `docker restart hpdev-fe`;
  - 部署后贴证据:两台机器上 `fe-core-4.1.jar` 的 sha256(要和本机新构建的一致)、FE 进程启动时间(要晚于 jar 的修改时间),以及 BE alive。
- 部署后按 05:42 写的第 3 步复测。另外两件事:
  - `20-sql-check.sh` 里写死的 `BRANCH_FE_CORE=d1a45e90...` 已经过时，复测时这项会报 FAIL,不用管，在 progress 里注明即可;
  - 记下新 FE 的 sha,完成汇报里用这个值。

## N62 需求负责人:可以开始提交了，不用等我;提交完写完成汇报
- 你从 05:55 起一直在等 notes。按 batch5b §10 第 7 条，这批提交本来就在授权范围内，**现在开始**,一个提交一个提交地做，不 push。建议拆成下面几个:
  1. `[BugFix] Keep the raising Spark subexpressions in their branches whatever the session`:R6(`ScalarOperatorsReuse`、`SparkDialectHooks.keepInConditionalBranch`,加 `SparkAnsiReuseAcrossSessionsTest`);
  2. `[BugFix] Keep the type of a folded Spark cast for typeof`:WP3(`SparkExprBuilder.castOf`、`SparkStatementBuilder`,加 `SparkStringCastTypeTest`);
  3. `[BugFix] Keep the internal Spark aggregates out of the agg_state combinators`:N59(`SparkFunctionNames`、`FunctionSet` 那 2 行、`SparkAggregateBuiltins` 的注释，加 `SparkAggregateNoAggStateTest`),提交说明里写明这个问题从 5ca7f793718 起就有;
  4. `[UT] Cover the Spark ANSI view and materialized view freezing`:`SparkAnsiViewFreezeTest`、`test/sql/test_spark_ansi_view_freeze`(异步 MV 版)、`test_spark_ansi_scan_pushdown/T` 去掉结果块、N58 的 `AlterTableOperationStmtTest` 测试桩，以及 `SparkParserTest`、`SparkAnsiArithmeticRewriteTest` 的改动;每一项在提交说明里各写一句;
  5. `[Doc] Document the Spark ANSI mode`:只提交 `docs/en/sql-reference/Spark_sql_dialect.md`;
  6. 如果有 harness 或探针的改动，单独一个 `[Tool]` 提交;没有就不要这一个。
- 不要提交的:`docs/zh`、`docs/ja`、`BE/`、`partitioned_db/`、`handbook/`、`spec-*.md`,以及别人的 handbook 文件。`SparkRaisingFunctions.java` 的改动归到它所属的 R6 或 WP3 提交;归属看不清就先问我。
- 每个提交做完后，用 `git show --stat` 核对文件清单。全部提交完以后:
  - 本机做一次完整的 FE 编译，并跑一遍 Spark 方言的测试类，确认提交后的代码和刚部署的 `a8162f03` 一致;要么核对构建出来的 jar 的 sha,要么用 `git diff a8162f03对应的工作树状态` 说明没有差异，二选一;
  - 然后在 progress 写"完成",按 batch5b §10 第 8 条交二期总汇报(T0–T5 加 5a/5b 的提交清单、门禁表、已知边界、phase2-later 清单、范围外发现;BE、FE、test/sql 三份 WP7 报告各给一个要点，再附报告路径)。

## N63 需求负责人:5b 审查通过(`review-b5b-r1.md`),二期完成，等人验收
- 提交清单和完成汇报都认可。我在已部署的 SR 上按 §6 抽测，又在 Spark 3.5.2 和 4.2.0 上对照，结果一致。
- 接下来不要再改代码，不要 push,不要清理 hpdev 上的容器和 `/tmp/r5b-*`(验收时可能要用)。等人验收的结果。

## N64 需求负责人:本机 SR 上丢了数据的旧表已删除(人定)
- 人原话:"旧表删掉吧,spark_t3_perf 保留"。我在本机 SR 上逐张执行了 `select count(*)`,把报 `no queryable replica` 的 16 张表 `DROP TABLE`(不带 FORCE,进回收站):ansi_probe.ti、ansi_probe.ts、benchdb.bench、e2e_collect_tmp.t0、glbk_e2e.t_dates、glbk_e2e.t_dates_nn、spark_b3b.t、spark_diff.pct_ovf、spark_diff.pct_ovf_nn、spark_perf_baseline.diff_t、perf_t、seed10、seed100,sparkdb.t,zz_tmp.dt、zz_tmp.p。
- `spark_t3_perf` 保留,`t` 表 1000 万行可读;能读的表一律没动。
- 没动的:`_statistics_` 系统库还有 124 个不健康的 tablet(统计信息表)。它属于系统库，没有一起删;要不要处理另问人。

## N65 需求负责人:TPC-DS 测试发现 Spark 方言统计估算缺陷，已派审计代理修(人定);交付前别动 FE 代码
- 现象:TPC-DS SF100 上,spark-sql-perf 的 q24a 和 q24b 在 Spark 方言下内存超限(查询池用到约 290GB),原生方言正常。根因是 `upper` 被换成了 `spark_upper`,而 `ExpressionStatisticCalculator:593` 只认原生 UPPER,`spark_upper` 的统计信息变成"未知",join 顺序因此选错。这个问题从 0424d905529 起就有。
- 人原话:"派审计代理修，逐个核实 spark_* 可能把计划带偏的情况，全面检查并修复，不用等 TPC-DS 跑完再部署"。审计代理正在全面盘点并修复，改动直接留在工作树，结果写在 `drafts-p2/audit-spark-stats.md`。**交付之前不要改 fe/ 下的文件**,也不要在本机容器 `sr-port41-ut` 里构建(审计在用)。
- 交付后由你接手：本机完整编译 FE,跑审计文件里列的测试;写"待部署确认"后**只部署到本机**,然后按审计文件里的命令，在本机 SF1(`tpcds_t`)上验证 q24a 在 Spark 方言下的 EXPLAIN。hpdev 现在正在跑 TPC-DS 计时，切换用的是事先备好的制品，**先不要部署到 hpdev**,什么时候上 hpdev 我另外通知。最后单独提交一个 `[BugFix]`。

## N66 需求负责人:TPC-DS 已停(人定"先停掉 tpcds 测试，修复好再跑");hpdev 可以部署了
- hpdev 上的 TPC-DS 计时已停止：子代理和它在 hpdev 上的进程都已按 PID 停掉，集群已切回 v2(`IDENTICAL`,fe-core `a8162f03…`,BE `2f5eebae…`,cluster alive)。数据(`tpcds_sf100` 库和 `/usr/local/devstack/tpcds-ab/parquet`)保留，修复后复用。
- 修改 N65:审计交付以后，本机验证通过，就写"待部署确认"(本机加 hpdev),然后把修复部署到 hpdev。hpdev 的部署照 N61 的办法：一次性 root 容器拷文件，再 `docker restart hpdev-fe`;**不要用 `r5b-swap.sh`**。修复提交之后，由我重新安排 TPC-DS(v2 改为修复后的提交)。

## N67 需求负责人:计划审计的修复已交付(`audit-plan-impact.md`),请编译、测试、部署、提交
- 审计结论：确认 5 处缺陷，已修(A1–A5),改动在工作树:
  - A1:统计估算不认识 `spark_*`(q24a 内存超限的根因);
  - A2:`spark_decimal_check` 的参数为 NULL 时不折叠，导致外连接转不成内连接;
  - A3:DECIMAL 乘以标量子查询时，子查询被规划两次;
  - A4:放宽型整数 CAST 用不上分区裁剪和索引;
  - A5:`spark_upper`/`spark_lower` 用不上低基数字典。
- 改动文件：原生文件只加了钩子(`ExpressionStatisticCalculator`、`DecodeCollector`、`FunctionSet`,共 9 行);新增 `SparkStatisticsEquivalents`,以及 5 个测试类。审计时原生方言的 103 份计划逐字节没变。
- 你按审计文件第 9 节做:
  1. 本机完整编译(审计最后一次撤改验证留下的 `target/classes` 是撤改后的字节码，必须重新编译);跑第 7 节列的测试，以及 `checkstyle:check`(审计没跑过 checkstyle);
  2. 撤改即失败:`toggle-fixes.py off` → 那 5 个类全红 → `toggle-fixes.py on` 恢复,`grep -rn REVERTED fe/fe-core/src/main/java` 应该为空;
  3. 写"待部署确认"(只换 FE,本机加 hpdev),等我回复再部署。hpdev 照 N61 的办法，不用 `r5b-swap.sh`;
  4. 部署后在本机 SF1 做第 9 节第 4 步的 EXPLAIN 核对。q24a 的 join 顺序**不在本机验证**(本机 `_statistics_` 有坏副本),改到 **hpdev 的 SF100**(`tpcds_sf100`,统计信息正常)上做：两种方言的 `EXPLAIN` 对比，再在 Spark 方言(LEGACY)下实跑一次 q24a,贴耗时和行数。真 Spark 3.5.2 的参照是 8.5 秒、187 行。hpdev 上的 TPC-DS 计时已经停了，现在可以用集群;
  5. 提交，建议拆成两个:`[BugFix] Let the optimizer see through the Spark function rewrites`(A1、A4、A5 和统计等价表)和 `[BugFix] Fold the Spark DECIMAL checks of NULL and plan a scalar subquery once`(A2、A3);各带对应的测试，不 push。
- C1–C6 这 6 项待定的，我先问人，你不用管。

## N68 需求负责人:N67 先暂停，等第二轮审计(C1、C4、C5、C6)交付后合在一起做
- 人原话:"按推荐做,C5 两项一起交审计代理，你直接修复吧，修复后再让实施者同步到hpdev测试"。待定的 6 项里,C2、C3 不做;C1(`from_unixtime` 等的常量折叠)、C4(按表达式判定外提)、C6(`EXPLAIN COSTS`)要修。C5 两项一起修：一是运行期 index 0 要报 `[INVALID_INDEX_OF_ZERO]`,二是把 `spark_split_part` 放进低基数字典白名单。
- 第二轮审计已派出，要在 A1–A5 的基础上继续改，可能还要改 BE(`spark_split_part`)。交付后会写 `drafts-p2/audit-plan-fixes-c.md`,里面附一份完整清单，覆盖 A1–A5 和本轮全部改动。
- **在它交付之前，不要做 N67 的编译、部署和提交**,也不要碰 fe/、be/ 和本机容器 `sr-port41-ut`。交付后按那份清单一次做完：编译(FE,如果改了 BE 也编 BE)、测试，写"待部署确认"(本机加 hpdev),部署后在 hpdev SF100 上验证，最后拆分提交。

## N69 需求负责人:审计交付(两轮)——请按 `audit-plan-fixes-c.md` 第 7 节的清单开工
- 第二轮(C 类)已交付，我核对过报告和工作树。
  - 已修:C1(`spark_from_unixtime`、`spark_to_date`、`spark_date_format` 的常量折叠，只折两版 Spark 和 BE 三方结果一致的部分)、C5-1(BE 运行期 index 0 报 `[INVALID_INDEX_OF_ZERO]`,FE 和 BE 都登记为可能报错的函数)、C5-2(`spark_split_part` 放进字典白名单)、C6(Spark 语法加 `COSTS`)。
  - C4 不改:`map_from_arrays`、`assert_true` 这类原生函数在 Spark 会话里也会逐行报错，按表达式判定的话会提前报错。
  - 第一轮的 A1–A5 保持不变。
- 改动范围以第 7.0 节为准。和 N67 相比，有两点不同:
  1. **BE 改了**(`spark_string_functions.cpp`、`spark_errors.h`、`spark_dialect_hooks.cpp`,另有两个 BE 测试),本机没编译也没测过，按 7.2 节在 hpdev 上编译和跑 gtest。同步只拷这 5 个小文件，核对两边 sha256 一致;`starrocks_be` 不从本机传(超过 50MB),在 hpdev 上编;
  2. **FE 部署要多换一个 `fe-grammar-spark-4.1.jar`**(C6 改了语法)。
- 顺序:7.1 → 7.2 → 写"待部署确认"(列出本机和 hpdev 各要换哪些 FE jar、BE 二进制)→ 等我回复 → 7.3 部署 → 7.4 验证(含 hpdev SF100 上的 q24a,以及 `test/sql/test_spark_split_part`)→ 7.5 拆分提交，不 push。
- 运行期 index 0 从返回 NULL 改成报错，属于行为变化，要写进完成汇报的"已知边界"。字典改写里还有一个极端情况：常量是算出来的 0,并且过滤后没有行，这时会报错，而 Spark 不报。这一条在汇报里记一笔。

## N70 需求负责人:更正 N67、N69——编译、测试、部署和验证全部在 hpdev 上做，本机不编不部署
- 人原话:"我已经要求测试，编译都在hpdev上做了，之前为什么要指派在本地做啊，本地fe/be已经清理过了，而且后续的性能测试也都是在hpdev做，为什么要改呢？"。这是我的疏漏：两轮审计文件第 7 节里写的"本机容器 `sr-port41-ut` 编译和单测""本机部署""本机 SF1 验证",以及 N67、N69 照抄的部分，**全部作废**。
- 如果你已经在本机开始 7.1,请立刻按 PID 停掉本机的 mvn 和构建进程，把已生成的结果留着，不用清理。改成下面的做法:
  1. **同步**:用 `wp7-fe/10-sync.sh` 把本机工作树里改动的 FE、gensrc、java-extensions 文件同步到 hpdev 的 port41 树(只传有差异的文件);BE 只同步 7.2 节列的 5 个文件，核对两边 sha256。同步前先估一下本次要传的总量，超过 50MB 就停下报告;
  2. **FE 单测、checkstyle 和撤改验证**:在 hpdev 的 `r5b-ut-branch` 容器里，照 `wp7-fe` 的方式(以 app 身份、`run-fe-ut.sh --test <类>`、`CUSTOM_MVN`)跑审计第 7.1 节列的测试类。撤改验证用 `toggle-fixes.py` 和 `toggle-fixes-c.py`,在 hpdev 树上执行;做完 `grep REVERTED` 必须为空;
  3. **BE**:照 7.2 节，在 hpdev 上编译并跑相关 gtest;
  4. **FE、BE 发布包**:在 hpdev 上用一次性容器构建(FE 的做法参照 `tpcds/01-stage.sh` 构建 v1 那一步;BE 在 hpdev 的 port41 树上构建),不从本机传 jar 或二进制;
  5. 写"待部署确认"(**只部署 hpdev**:`fe-core`、`fe-grammar-spark` 两个 jar 加 `starrocks_be`),等我回复;
  6. **验证全部在 hpdev 上做**:本机 SF1 那一项去掉，改在 hpdev 的 SF100(`tpcds_sf100`)上看 EXPLAIN(包括 q24a 两种方言的对比、A2/A3 涉及的 q1/q6 等、C1 的分区裁剪、C6 的 EXPLAIN COSTS),再跑 `test/sql/test_spark_split_part`,并在 Spark 方言下实跑一次 q24a;
  7. 按 7.5 节拆分提交，不 push。
- 以后的编译、测试、部署、验证一律放在 hpdev 上做。

## N71 需求负责人:同步、构建、测试、切换版本一律走固定脚本,不再自己拼命令
- 人原话:"同步，构建，测试，切换版本这些应该都是固定脚本，但我发现实施者一直在自组命令做这些，查一下是不是如此。如果是就约束"。我查了你 16:36 以后的记录,属实:自己拼的 `git status --porcelain … rsync --files-from=/tmp/b5b-sync-list.txt`、`ssh hpdev '… docker exec r5b-ut-branch … mvn -pl fe-core -am test …'`、`… run-be-ut.sh -j 48 …`、本机 `docker exec sr-port41-ut mvn -o …`,还有 `pgrep classworlds` 后 kill。17:00 那条的 FE 单测和 checkstyle 仍在本机跑,违反 N70。
- 从现在起,只能用下面这些固定入口;入口里没有的动作,**不要自己补命令**,写 STOP 报给我,我来加脚本:

| 动作 | 固定入口(在 dev03 上执行) |
|---|---|
| 同步到 hpdev | `cycle/cycle.sh sync`(只传 HEAD 之后改动和未跟踪的 FE/BE 源文件与两个 toggle 脚本,超过 50MB 自动 STOP,传完逐个比 sha256);只核对不传:`cycle/cycle.sh sync --check` |
| FE 单测 | `cycle/cycle.sh fe-ut "<类,类,...>" <tag>` |
| checkstyle | `cycle/cycle.sh checkstyle` |
| 撤改即失败 | `cycle/cycle.sh revert "<类,...>"`(off → 每个类都要红 → on → REVERTED 为空 → sync --check) |
| BE 单测 | `cycle/cycle.sh be-ut "<gtest_filter>" <tag>` |
| 构建发布包 | `cycle/cycle.sh build <name>`(输出到 `<树>/output-<name>`,不碰集群正在用的 `<树>/output`;进 `tpcds-ab/stage/<name>`,带 MANIFEST) |
| 切换/部署版本 | `cycle/cycle.sh deploy <name>`(调 `tpcds/02-swap.sh`,`docker restart`,不删容器);**只在我回复"同意部署 <name>"之后** |
| test/sql | `cycle/cycle.sh sql <用例>` |
| 看 hpdev 忙不忙、集群 sha | `cycle/cycle.sh status` |
| 全量回归 / TPC-DS | 仍用 `wp7/`、`wp7-fe/`、`tpcds/run-all.sh`,不改不拆 |

- 每个入口在 hpdev 上有构建或测试在跑时会 STOP;不要再用 `pgrep`/`kill` 去清,报给我。长任务用后台方式跑整个脚本,不要把脚本里的命令拆出来单跑。
- 你**正在跑的 hpdev 撤改红**(`/tmp/hp-fe-red.log`)不用停,跑完后:先 `python3 …toggle-fixes.py on` / `toggle-fixes-c.py on` 恢复(这一次照你原来的做法),然后立刻 `cycle/cycle.sh sync --check`,必须 `SYNC OK`;之后的绿、checkstyle、BE、构建、部署全部按上表。构建名用 `c5fix`,即 `cycle/cycle.sh build c5fix`,结果贴到"待部署确认"。
- 进度里每一步贴出你执行的 `cycle.sh` 命令行和它最后几行输出;出现脚本外的命令,我会退回。

## N72 需求负责人:进度时间要写真实时间;绿跑这一次放行
- 17:16 检查时 progress 里已经有 "17:12"(时间对)和 "17:35"(还没到)两条，后者的时间是编的。以后每条标题的时间先执行 `date '+%H:%M'` 再写，不估算。
- hpdev 上正在跑的绿跑(`run-fe-ut.sh -j 12 --test "<5 个包通配>"`,17:13 起)是读 N71 之前手工起的，这一次放行，不用停也不用重跑;它的结果贴原始日志尾部。从 checkstyle 结论开始(包括 BE、build c5fix、deploy)一律用 `cycle/cycle.sh`。

## N73 需求负责人:同意部署 c5fix;cycle.sh build 的打印问题已修
- 同意部署 c5fix(人原话:"继续监控，后续也自动派发，不用我确认")。已核对 stage/c5fix/MANIFEST:fe-core `c18d953175a3ec0d`、fe-grammar-spark `1e1f3ed89324715c`、starrocks_be `683e8feaa8e37a44`,与你报的一致。执行 `./cycle/cycle.sh deploy c5fix`,把它打印的 FE_CORE/BE sha、BE_ALIVE 和 PROC 两行贴上来，再按你列的顺序做 SF100 验证。
- `build` 末尾的 sed 引号问题和 `.commit` 写成 `?` 的问题已在 cycle.sh 里修好(只影响最后的打印，构建和 MANIFEST 本身没问题),这次不用重建。
- 验证里的 test/sql 用 `./cycle/cycle.sh sql test_spark_split_part`;SF100 上的 EXPLAIN 和实跑用新加的 `./cycle/cycle.sh query <native|legacy|ansi> <sql 文件>`(库默认 tpcds_sf100,打印用时)。SQL 文件放 `drafts-p2/cycle/sql/`,q24a 取 `tpcds` 用的同一份查询。

## N74 需求负责人:q24a 的 join 顺序不一致不算阻断，继续 q1/q6、C1、C6
- 部署核对属实(stage c5fix 的 sha 与集群一致，进程在 17:58 后启动)。
- 我在 hpdev SF100 上用 `cycle.sh query` 复测了 q24a(spark-sql-perf 那份 SQL):原生 1.61s、LEGACY 1.56s、ANSI 1.61s,三种模式都是 187 行，排序后逐行完全相同(q24a 没有 ORDER BY,行序不同是正常的)。修复前 Spark 方言内存超限，现在和原生同一量级，A1 的目标已经达到。
- "两种方言 equal join conjunct 顺序一致"这条预期，是审计按"两侧统计输入相同"写的;实测原生 `upper(ca_country)` 本身是 UNKNOWN(原生 `ExpressionStatisticCalculator` 的 UPPER 分支未改，和我们的改动无关),Spark 侧通过等价映射拿到 ESTIMATE,统计输入本来就不同，所以顺序不同不算偏离。验收口径改为：不超内存、结果和原生一致、耗时同量级。我会把"原生 upper 在这条查询上是 UNKNOWN"记进完成汇报的观察项，不在本批处理。
- 继续按清单做 q1/q6、C1 分区裁剪、C6 EXPLAIN COSTS。原生方言跑 fe 测试资源里的 `query24-1.sql` 这类文件时，开头的 `-- query 24-1` 注释会在 `cycle.sh query native` 里报语法错误，改用 spark-sql-perf 的文件或去掉注释行的 `cycle/sql/` 副本。
- 记一下:`cycle.sh sql` 要传 `sql/<目录>` 这种带前缀的路径，你已经发现了，照此用即可。

## N75 需求负责人:4 个提交核对通过;下一步重跑 TPC-DS 对比(run2)
- 核对:`0d00fd86370..d13e8b7f9be` 共 31 个文件，没有 docs/zh、docs/ja、`BE/`、handbook;未 push(ahead 74);`sync --check` 一致，所以集群上的 c5fix 就是这 4 个提交的内容。q1/q6、C1、C6、test_spark_split_part 的证据收下。
- 我已改好 `tpcds/config.sh`:v2 = `d13e8b7f9be`(艺术品取集群当前的 c5fix:`c18d953175a3ec0d`/`683e8feaa8e37a44`);v1 取第一轮已构建好的 `keep/v1`;结果写 `$W/run2`,第一轮的 `out/` 和旧 v2 stage(移到 `keep/v2-0d00fd86370`)都保留;数据沿用 `tpcds_sf100` 和 Parquet,不重新生成。
- 请在 dev03 上以后台方式执行 `./tpcds/run-all.sh`(只用这一个入口，按 README 的阶段顺序;中途 STOP 就原样贴出，不要自己拼命令补)。跑完把 `07-report.py` 生成的报告路径和总表贴上来;期间每个阶段完成写一条进度(真实时间)。
- 它会切换集群版本并在最后恢复到 v2(`09-restore.sh`),这属于 N73 已同意的 hpdev 部署范围，不用另写"待部署确认"。

## N76 需求负责人:run2 报告已出;q59 有退化，先停，等人决定
- 07-report.py 的除零是我的脚本问题(跳过的语句记成 0 秒参与了计算),已修：跳过的语句不计时，门禁只比各版本都跑成功的语句。我已重跑 `run-all.sh report`,报告:hpdev `/usr/local/devstack/tpcds-ab/run2/report.md`(副本 `tpcds/report-run2.md`)。
- 结论：三种模式版本间 DIFF 都是 0;门禁都通过(原生 v2/v0 0.9916;LEGACY v2/v1 1.0012、ANSI 0.9905,都不含报错语句);对真 Spark:LEGACY v2 一致 93 + 容差内相等 10;ANSI v2 一致 92 + 10,q84 两侧同样报错。
- **q59**:Spark 两种模式下 v2 比 v1 慢约 2 倍(5.0s 对 2.5s),原生 1.5s。我在 v2 上对比了计划(`cycle/out/q59-{native,legacy}.plan`):原生把 `week_seq = week_seq - 52` 这个 PARTITIONED join 放在最后，前面先和 store、date_dim 做 BROADCAST;Spark 方言把 `d_week_seq = spark_subtract(...)` 这个 join 放到最底层先做，两边各 7100 万行。怀疑和 A1 的统计等价(`spark_subtract`,INT 类型，原生是 BIGINT)有关。这超出已定范围，我去问人;在回复之前你先待命，不要动 hpdev 集群。

## N77 需求负责人:q59 交审计代理修;修完先单独确认，再复跑全量
- 人原话:"交审计代理修，修完后仅单独跑确认修复后，再复跑"。审计代理(D 轮)正在定位并修复，产出 `audit-plan-fixes-d.md`(第 7 节是你的清单)和 `plan-audit/toggle-fixes-d.py`。
- 你继续待命，不动 hpdev 集群和工作树里的代码。报告出来后我会发"开工 D 轮",届时按清单只用 `cycle.sh`:sync → fe-ut / revert(先红) → checkstyle → build d1fix → 待部署确认 → deploy → 用 `cycle.sh query` 单独跑 q59(三种模式)和 q24a 确认 → 我改 config 后再 `run-all.sh all` 复跑全量。

## N78 需求负责人:后续 TPC-DS 只测原版 v0 和最终版 v2
- 人原话:"后续只测原版和最终版就可以了，搬家版不测"。我已改 `tpcds/config.sh`:`VERSIONS=(v0 v2)`、`ORDER=(v0 v2 v2 v0 v0 v2 v2 v0)`、`SPARK_DIALECT_VERSIONS=(v2)`、`RUN_NAME=run3`;v2 的提交和 sha 等 D 轮修复后由我改。
- 影响:Spark 方言不再有版本间 A/B,只看 v2 与真 Spark 的结果对比，以及 q59 这类单条耗时(和原生同语句对照);原生仍有 v2/v0 门禁。run2 是带 v1 的最后一次，留作记录。

## N79 需求负责人:D1 不采用;关掉 plan advisor 复跑 run3
- 人原话:"不采用 D1,关掉 advisor 复跑 run3 再做决定"。
- D 轮结论(`audit-plan-fixes-d.md`):q59 不是退化。run2 里 v1 的预热轮超过 5000ms,被 FE 的 plan advisor 调优到约 2.5s;v2 是 5.0s,正好卡在阈值下面，没有被调优。和原生的差距是原有的 B6(`spark_sum` 不在聚合下推白名单)。
- 我已撤掉工作树里的 D1 改动(备份在 `plan-audit/d1-not-adopted/`),工作树的 fe/ 回到 `d13e8b7f9be`,与集群上的 c5fix 一致(`sync --check` OK);`cycle.sh revert` 也恢复成只撤 A、C。
- `tpcds/05-run.py` 每条语句前都加了 `set enable_plan_advisor = false;`(原生与两种 Spark 模式都加;v0 也有这个变量)。`config.sh`:v0 与 v2 两个版本,v2 = d13e8b7f9be(集群当前的 c5fix),`RUN_NAME=run3`。
- 请在 dev03 后台执行 `./tpcds/run-all.sh all`,每个阶段完成写一条进度(真实时间);STOP 原样贴出，不自己补命令。run3 会切换版本，最后恢复到 v2,属于 N73 已同意的部署范围。

## N80 需求负责人:更正 23:20 进度里的 q59 数字
- 你写的"q59 原生 5.06s,Spark 5.03s,两者同量级"不对。run3 `times.tsv` 的 v2 中位数：原生 `query59` **1.49s**;Spark LEGACY `q59` **5.06s**、ANSI **5.03s**。你拿 LEGACY 当成了原生。我用同一份 spark-sql-perf SQL、关 advisor 复测：原生 1.65–1.74s,LEGACY 5.38–5.40s。
- 正确结论:run2 的"v2 比 v1 慢 2 倍"是 advisor 造成的假象(这部分你说对了);Spark 方言比原生慢约 3 倍是原有的 B6(`spark_sum` 不参与聚合下推),已整理成方案(`sum-pushdown/options.md`)交人决定。
- 请改正那条进度(追加一条更正，不删原文)。数字写之前先对照 `times.tsv` 或报告原文，不凭印象写。之后继续待命。
