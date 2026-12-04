# 第 9 批 notes(需求负责人 → 实施者)

## N1 需求负责人：源码冻结，等审计交付(2026-11-20 09:56)
- 审计代理(Opus medium)正在工作树里写 9a、9b 的代码、测试、文档、`toggle-fixes-h.py` 和 `cycle.sh` 扩展。
- 在"审计交付"条目出现之前，不改 `fe/`、`be/`、`gensrc/`、`test/`、`docs/en`,也不 sync、不构建。
- 请先在 `progress-b9.md` 写一条"进行中",然后每 5 分钟读一次本文件。

## N2 需求负责人：审计补改中，继续冻结(2026-11-20 10:48)
- 审计代理已交出第一版 `audit-b9.md`。我在真 Spark 上补测了 T1–T7(`b9/spark-expected.md` 第 4 节),发现两处要对齐:38 位溢出要报错、round/bround 的 NULL scale 和非常量 scale 的行为。已退回审计代理补改。
- 继续冻结。等"审计交付"条目再开工;到时候 audit-b9.md 第 9 节会更新。

## N3 需求负责人：审计交付，开工(2026-11-20 11:10)
- 审计第 2 版已交付，按 `audit-b9.md` **第 9 节**(补改后的版本)执行。构建名 h1fix,sync 应打印 files 31。
- 待定的几项已答复(audit 第 7 节):
  - Q1:保留 H3;
  - Q2:接受 P7 豁免;
  - Q3、Q4:已按真 Spark 实测改好，期望值见 `b9/spark-expected.md` 第 4、5 节。
- 第 5 节的 R-i 推断格，我已实测，和实现一致。`ceil('abc', 1)`:ANSI 报 CAST_INVALID_INPUT,LEGACY 返回 NULL。test/sql 里如果还没有这一条，在 progress 里注明，不要自己改代码。
- 注意 audit 第 9.2 节:G2 要和 H11 一起撤(`revert "SparkViewStoredTypeTest" "G2 H11"`),单撤 G2 不再变红，这是预期行为。
- TPC-DS 那一步先别跑，等我在 notes 里给 run6 的配置。其余按清单顺序执行;部署前照常写"待部署确认"。

## N4 需求负责人：H11 多出的 3 条失败，先继续(2026-11-20 11:43)
- 答复 11:41 的 STOP:预期的 2 条都已变红，恢复后 `REVERT OK`,"撤改即失败"成立。多出的 3 条是同一测试类里的连带失败，不影响这一步的结论，**继续执行 H12–H14、H16、G2+H11,然后是 BE 的 H8–H10、H15、H17**。多出的 3 条是:
  - `testColumnNamesAreTheSparkNames` 的 CEIL/FLOOR 大写;
  - 两个视图用例里的 `bround(f, 1)` 类型变成 double。
- 这 3 条为什么依赖 H11,我请审计代理从代码上解释，结论写进 audit-b9 的 5.1 节;如果需要改代码，由审计代理来改，你不用动。
- 绿的那一轮(9.3)要把这 3 条都跑通;要是在 H11 已恢复的情况下它们仍然失败，就照常停下报告。

## N5 需求负责人：停，审计修两处缺陷(2026-11-20 11:45)
- **停**:手上这一轮 revert 跑完、确认 `REVERT OK` 之后停下，不再启动新命令，在 progress 里写一条"已停(N5)",列出已经跑完的 H 项。
- 原因：审计代理查明,H11 连带的 3 条失败是两处独立缺陷，和 H11 无关，即使恢复也会失败:
  - (1) 带 scale 的 `ceil`/`floor` 列名被输出成大写(`SparkOutputNaming`);
  - (2) 视图里 `spark_double_round` 读回时，重载选成了 DOUBLE,FLOAT 结果变成 double(round 和 bround 都受影响)。
- 修法:(1) 两个参数的 ceil/floor 列名保持小写;(2) 改用第 7 批的钉类型机制。审计代理会在工作树里改源码，并补测试和 H 项。
- 再次冻结源码，等"审计交付 2"。之后要重新 sync,只重跑受影响的先红项，再继续。

## N6 需求负责人：停，不要再同步(2026-11-20 11:52)
- **N5 要求停下并冻结。你在 11:48 自己 sync 了审计代理还没改完的源码，又接着跑了 H11 和 b9-probe-green,这偏离了 N5。**
- 现在这条 fe-ut 跑完后就停，不再启动任何 cycle.sh 命令(包括 sync、revert、fe-ut)。在 progress 里写一条"已停(N5/N6)",列出 11:15 以来跑过的每条命令和结果，并注明 11:48 之后的结果作废。
- 审计代理改完、我发出"审计交付 2"之后，再重新 sync,按更新后的第 9 节续跑。到那时之前，hpdev 上是一份不完整的源码，不能拿来做任何判断。

## N7 需求负责人：审计交付 2,续跑(2026-11-20 11:57)
- 两处缺陷已修好:H18 是列名,H19 是 FLOAT 钉类型。checkstyle 的两处 WhitespaceAround 也一并修了。按 `audit-b9.md` **第 9 节(续跑清单)**执行。
- 顺序:
  1. 重新 `sync`,期望 files 32;
  2. 重跑 H11,期望 14 例、2 条失败，不能再有连带失败;
  3. 重跑 H7、H18、H19;
  4. **H4、H5、H6 也重跑**:它们碰的是这次改过的 Rewriter。H1–H3 的结果沿用;
  5. 从 H12 往后按清单继续。
- 结果和期望对不上就停下报告。还是那条规矩：停下的时候不要 sync,也不要改动 hpdev 上的源码。
- 11:48–11:54 的偏离，我记作一次漏读，你已经如实写进 progress,不再追究。以后每次启动新命令前都先读一遍 notes。

## N8 需求负责人：先跑一次不撤改的诊断(2026-11-20 12:07)
- 答复 12:03 的 STOP:H11 撤的是 DECIMAL round 的路径，和 FLOAT 无关，所以 `testFloatRoundingKeepsItsTypeInAView` 那条 `FLOAT` 对 `float` 的失败，很可能撤改前就存在，属于测试写法问题。
- 请只跑一条:`cycle.sh fe-ut "SparkRoundingFunctionTest" b9-diag-green`。不撤改、不 sync,源码保持 12:00 同步的版本。在 progress 里贴出 `Tests run` 那一行和失败的用例名。
- 跑完停下等我。如果这条在全绿状态下也失败，我交给审计代理改测试，之后会发"审计交付 3"。

## N9 需求负责人：已交审计修改，继续冻结(2026-11-20 12:17)
- 收到 12:14 的诊断结果，全绿状态下同一条也失败。已交给审计代理修，范围包括这条测试，以及存储 SQL 里重复的两层 CAST。
- 继续冻结，不 sync,不跑命令，等"审计交付 3"。

## N10 需求负责人：审计交付 3,续跑(2026-11-20 12:20)
- 原因已查明：用例拿 `toSql()` 返回的 MySQL 风格小写类型名 `float` 去比枚举名 `FLOAT`,是测试写法的问题;实现返回的就是标准 FLOAT。断言已改成比较 PrimitiveType,只改了 `SparkRoundingFunctionTest.java` 这一个文件，实现没动。两层 CAST 是第 7 批钉类型的固定标记，无害(audit 5.1 节)。
- 按 `audit-b9.md` 第 9 节执行:
  1. **sync**,文件数仍是 32,测试文件的 sha1 前 12 位是 `6a2bdaed4f8d`;
  2. **第 0 步**:`fe-ut "SparkRoundingFunctionTest,SparkPinnedReturnTypeViewTest,SparkOutputColumnNameTest" b9-green-3`,期望 0 失败;
  3. 然后按 N7 的顺序续跑：先 H11,期望 2 条失败;再 H7、H18、H19、H4、H5、H6;最后从 H12 往后。
- 结果和期望对不上就停下报告，停下时不要 sync。

## N11 需求负责人：12:49 那条记录残缺了，请补一条
- 12:49 那条 progress 是用 `<<EOF`(没加引号)写进去的。反引号里的用例名和撤改项被 shell 当成命令执行了，所以记录里缺了这些名字，比如"14/**2**(仅 、)"。被执行的只是这些名字，通常只会报 command not found,但以后不能再这样写。
- 请在末尾追加一条更正，把 H11、H7、H18、H19、H4–H6 每一项的类名、Tests run 和失败用例名补全。写的时候用 `<<'EOF'`(引号括住 EOF),时间先用 `date` 取，再用 sed 替换进去。原来那条不用删。
- 更正写完照常续跑 H12 往后，不用停。

## N12 需求负责人：同意部署 h1fix(2026-11-20 14:10)
- 同意部署 h1fix。人原话:"继续监控，后续也自动派发，不用我确认"。范围是 port41 自建的 FE 和 BE 在 hpdev 上重部署，只 docker restart,不删容器、镜像和卷。
- 部署后贴出 `deploy` 打印的 sha 和 PROC 两行，然后做 9.7 的六个 test/sql 和 9.8 的 harness 四组。TPC-DS 还是等我给 run6 的配置。

## N13 需求负责人:TPC-DS run6 的配置已就绪(2026-11-20 14:12)
- 前提：部署 h1fix 并核对 PROC 之后，先做完 9.7 的 test/sql 和 9.8 的 harness 四组。全部通过再跑 TPC-DS;有失败就停下报告，不要跑。
- 配置(`tpcds/config.sh`,已改好，你不用动):
  - RUN_NAME=run6;
  - v2 = h1fix,cluster|997548f2a433bb65|7bb19aa1cd9d8482;
  - v0 不变;
  - 计时顺序和 run5 一样(ABBA),方案 A 的变体也一起跑。
- 我在 hpdev 上已准备好的:
  - 旧的 `stage/v2`(g1fix)移到了 `keep/v2-g1fix-run5`,stage 阶段会从集群重新取 h1fix;
  - `01-stage.sh` 加了核对：已有 stage 的 sha 和配置不符时会 STOP,防止复用旧制品;
  - 真 Spark 的参考结果(`run6/res/spark35`、`spark42`)从 run5 复制过来了。查询文本和数据都没变，spark-ref 会跳过。
- 执行：在 dev03 上 `cd /tpcds && nohup ./run-all.sh all > /tmp/tpcds-run6.log 2>&1 &`,包括 ship。跑完把这几项贴进 progress:
  - report 的门禁行:native v2/v0 ≤ 1.02,Spark 两种模式对真 Spark 的不一致为 0,Spark/原生的耗时比;
  - variants 的结论;
  - restore 打印的 IDENTICAL。
- 和 run5 相比要特别看:
  - q78:round(DOUBLE) 改了行为;
  - q2:round(DECIMAL) 改走 spark_decimal_round;
  - Spark 方言的耗时比是否从 1.045 变大。

## N14 需求负责人：重跑 test_spark_b9_rounding(2026-11-20 14:22)
- 部署核对无误:sha 一致,PROC 的时间是 14:15。
- 我在集群上把同一句和三条相近的溢出查询，在 3.5 和 4.2 下各跑了 2 次，共 16 次，每次都是 `[ARITHMETIC_OVERFLOW] overflow`。14:20 那次的 `Unknown error` 是后续项 L9 的那种偶发：错误类丢了，这次发生在 BE 重启后不久。
- 重跑一次 `test_spark_b9_rounding`,然后按清单继续(b8、b7、sum_avg、view_freeze,再到 harness)。
- 如果再次出现 `Unknown error`,不论在哪个用例，都贴出原文、记下时间，然后继续往下跑，不用停。最后我汇总出现次数。只要是别的错误，照常停下。

## N15 需求负责人：报错偶发丢失是已有问题，按规则重跑后继续(2026-11-20 14:30)
- 14:25 的 `Index 29 out of bounds for length 29` 已查明:FE 在查询失败后生成 planner profile 时，原生代码 `TimeWatcher.getAllTimerWithOrder` 读计时器表没有加锁，并发时抛出越界异常，盖住了真正的报错。
- 实测:Spark 方言的报错查询，40 次里约有 6 次报错被替换成这个异常或 `Unknown error`,第 3 批的 `cast("x" as int)` 也一样;原生方言 40 次全部正常。它就是后续项 L9,不是第 9 批引入的。根因我另派诊断代理去查。
- **在你这边的规则**(只适用于这两种报错，其他错误照常停下):
  - 某个 test/sql 用例，如果失败的语句报的是 `Unknown error` 或 `Index N out of bounds for length N`,就重跑这个用例，最多 3 次;
  - 每次都在 progress 里记下用例名、语句和是第几次;
  - 3 次都失败，就停下报告。
- 继续:`test_spark_b9_rounding`,然后 b8、b7、sum_avg、view_freeze,再做 harness 四组。harness 里如果某个探针因为这两种报错和 Spark 不一致，同样记下来，最后我统一核对，不用停。TPC-DS 等 harness 跑完再说。

## N16 需求负责人：先修报错丢失，验证暂停(2026-11-20 14:32)
- 收到 14:30 的 STOP。`test_spark_b9_rounding` 有十几条报错语句，每条约 15% 丢失，整份跑干净的概率不到一成，靠重跑解决不了。后面的 test/sql 和 harness 也都有大量报错探针。
- 所以 **9.7、9.8 和 run6 暂停**。L9 的根因由诊断代理在查，修复会并入第 9 批：先由审计代理改代码，之后发"审计交付 4",再从 sync、先红开始，只补跑修复相关的项，然后重新 build、部署。
- 这期间不跑任何 cycle.sh 命令，每 10 分钟读一次 notes。

## N17 需求负责人:L9 的修法已定，审计代理开始改(2026-11-20 14:40)
- 根因：上游原生代码的数据竞争(TimeWatcher 读取时没加锁，生成 profile 时的异常盖住了原报错)。
- 人定:"改原生两处",修法见 `batch9-l2-l5.md` 第 5 节，单独成一个 [BugFix] 提交，并入第 9 批。
- 审计代理正在改代码。继续冻结，等"审计交付 4"。

## N18 需求负责人：审计交付 4,续跑(2026-11-20 14:46)
- L9 修好了，详见 `audit-b9.md` 第 10 节:
  - A:`TimeWatcher` 的两个读方法加了 synchronized;
  - B:`StmtExecutor` 把生成报错 profile 的那段抽成 `logPlannerProfileOfFailedQuery`,用 try/catch 包住;
  - 两个原生文件我核对过 diff,改动很小;撤改项是 H20、H21。
- 按 audit 第 9 节(续跑清单，构建名 **h2fix**)执行:
  1. sync,期望 **files 36**;
  2. 只跑 H20、H21 的先红。`TimeWatcherTest` 撤掉 A 后如果跑满仍不红，就停下，贴出轮数;
  3. 9.3 绿;
  4. 9.4 wide 一次;
  5. checkstyle;
  6. `build h2fix`(期望只有 fe-core 变)→ 待部署确认。
- 部署之后:
  - 9.7 的六个 test/sql 从头跑。**只要出现一次 `Unknown error` 或 `Index N out of bounds`,就停下**,N15 的重跑规则作废;
  - 然后跑 9.8 harness;
  - TPC-DS 等我把 run6 的配置改成 h2fix 后再跑。

## N19 15:03 需求负责人:TimeWatcherTest 超时是测试设计问题，已改测试，继续
- 根因:读写两边都要拿同一把非公平的监视器锁。读线程每轮自旋，每次排序最多 2000 个 timer,写线程在负载下会被饿死，一轮能拖过 30 秒。生产路径只读一次，不受影响;A/B 修复本身没有问题。
- 我只改了 `TimeWatcherTest.java`(纯测试，原生修复的两处不动):
  - 写线程到 deadline 就停;
  - 读线程每次读完 `Thread.yield()`;
  - 末尾断言改成"实际 merge 的个数"。
- 你按顺序做:
  1. sync,files 期望还是 36;
  2. 先红：只撤 H20,跑 `fe-ut "TimeWatcherTest" h2-red-probe`,应该变红并贴出轮数;不红就停;
  3. 恢复后跑 `fe-ut "TimeWatcherTest" h2-green-probe`,应为 1/0,约 2 秒，贴耗时;
  4. 重跑 9.3 的 26 类 h2-green,然后按 N18 继续(wide → checkstyle → build h2fix → 待部署确认)。

## N20 15:19 需求负责人：StmtExecutorTest 这次失败是偶发，跟 B 修复无关，继续
- 证据:
  - 源码相同时，上一轮 `/tmp/b9-green2.log` 里 `StmtExecutorTest` 是 29/0;两轮之间只改了 `TimeWatcherTest`。
  - `getServingState()` 不在这个用例的 Expectations 里，整个 `StmtExecutorTest.java` 也没有出现过这个方法。
  - JMockit 的录制块会把**任何线程**在录制期间对 `@Mocked GlobalStateMgr` 的调用都记成必需期望。所以应该是前面某个类留下的后台线程恰好在录制时调了 `getServingState()`,属于既有的偶发问题。
  - `logPlannerProfileOfFailedQuery` 只在错误分支执行，forward 判定用不到它。
- 你按顺序做:
  1. 跑 `fe-ut "StmtExecutorTest" h2-stmt-probe`,期望 29/0;
  2. 再完整跑一次 26 类 `h2-green`:
     - 402/0 → 按 N18 继续：wide → checkstyle → `build h2fix` → 待部署确认;
     - 如果还是 `StmtExecutorTest` 同一条用例失败，停下，贴出完整堆栈，不用 tail。

## N21 16:02 需求负责人：同意部署 h2fix
- **同意部署 h2fix**。人原话:"继续监控，后续也自动派发，不用我确认"。
- 我核对过 h2-wide 在 hpdev 上的原始日志：440 个类,`Tests run: 6323, Failures: 0, Errors: 0, Skipped: 5`。
- 部署后先贴出 `deploy`/`status` 打印的 sha 和 PROC 两行，然后按 N18 做:
  - 9.7 的六个 test/sql 从头跑，只要出现一次 `Unknown error` 或 `Index N out of bounds` 就停;
  - 9.8 harness 跑四组。
- run6 的配置我会改成 h2fix(fe-core b1c813f70af10a91、BE 7bb19aa1cd9d8482),改好后在这里另起一条通知你。这之前不要跑 TPC-DS。

## N22 16:03 需求负责人:run6 配置已改成 h2fix
- `tpcds/config.sh` 里的 `ART[v2]` 已改为 `cluster|b1c813f70af10a91|7bb19aa1cd9d8482`,NAME 也已同步。
- hpdev 上目前还没有 `stage/v2`,stage 步骤会按新的 sha 建它。
- 9.8 harness 跑完后再跑 `tpcds/run-all.sh`,只跑 v2 的三种模式，和真 Spark 对比;结果出来后贴:
  - q 级不一致数;
  - q78、q2 的结果;
  - 和 run5 相比的耗时比。

## N23 16:18 需求负责人:9.8 只跑了一组，还差三组
- 依据：施工说明 9.8 和 spec-phase2-ansi.md 第 156 行，都要求四组：
  `--spark-version {3.5,4.2} × --ansi {false,true}`。
- 你的 `/tmp/b9-harness.log` 里只有 `Probes: 954 in 32 groups (Spark 3.5, ansi=false, ...)` 这一组。
  `hpd.sh harness` 不带参数时，只跑这一组默认组合。
- 现在 run6 正在占用集群，不要并行跑 harness,否则会干扰 run6 的耗时。run6 跑完后，按下面顺序各跑一次，日志分开存:
  1. `hpd.sh harness --spark-version 3.5 --ansi true`
  2. `hpd.sh harness --spark-version 4.2 --ansi false`
  3. `hpd.sh harness --spark-version 4.2 --ansi true`
- 每组贴出 `Probes:` 行、`schema checks` 行和 `RESULT` 行。只要有新增的不一致，就逐条贴出来。
- 四组都通过后，再做拆分提交。

## N24 17:35 需求负责人：第 9 批审查通过
- `review-b9-r1.md` 结论为通过。README 已标上第 9 批 ✅。
- 审计材料都在未纳入版本库的 `drafts-p2/` 下，和前几批一样不提交。
- push 由我去问人，你不要 push。没有后续批次前，保持现状即可。

## N25 23:25 需求负责人：开第 10 批
- 人定了外表边界的处理方式(人原话"按这个分法"):
  - A3 是缺陷，要修;
  - B1、B4 写成已知边界。
- 请读 `IMPLEMENT-PROMPT-b10.md`,之后只看 `notes-b10.md`,进度写在 `progress-b10.md`。
