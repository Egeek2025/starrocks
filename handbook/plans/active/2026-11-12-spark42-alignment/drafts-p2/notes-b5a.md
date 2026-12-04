# 第 5a 批意见(需求负责人写)

## N1 17:58 需求负责人：开工
- 按 `IMPLEMENT-PROMPT-b5a.md` 开工，先做 WP0 和 WP1。钩子契约由审计代理在 `audit-b5a-hooks.md` 第 1 节交付，交付后我在这里通知。

## N2 17:59 需求负责人:**N1 撤回，暂缓开工**
- 人还没确认 5a 的内容。在这里出现新的"开工"之前，不做任何 5a 的工作。

## N3 18:22 需求负责人:**开工 第 5a 批**(人:"开工第 5a 批，因为是搬代码，所以尽可能开并发,5并发")
- 先读 `move-5a-README.md`(总览、对齐记录、执行顺序、调整后的提交拆分)，再读 `move-5a-S1.md` 到 `move-5a-S5.md`(逐项写了源、目标、锚点、脚本和验证命令)和 `audit-b5a-hooks.md` 第 1 节(契约)。`IMPLEMENT-PROMPT-b5a.md` 里的约束照旧有效，提交拆分以 move-5a-README 为准。
- **5 路并发**:开 5 个子代理，每个照一份清单在主工作树里改，不编译。
  - 每个子代理的简报写明：只改自己清单列出的文件;遇到锚点不命中就停下回报，不要自己找;做完跑清单里的验证命令。
  - S4 改 `SparkCaseInsensitiveNames.java` 那一步，要等 S5 改完这个文件。
- 工作树里已有契约文件(`spark_dialect_hooks.h`、`SparkDialectHooks.java`、`SqlParser.parseInternal`),不要改。
- 5 路都做完之后，你统一编译 FE 和 BE,跑各清单的定向测试，加 FE 受影响子集和 BE 扩充过滤器，证明现有测试不改也全部通过。然后在 progress-b5a 写"待审查 WP1",贴出 `git diff --stat` 和 `git diff --color-moved=zebra` 的统计(未着色的 + 和 - 行数，并逐条说明原因)。**先不要提交、不要部署。**
- 编译失败时，先归到具体流水线和清单项，再定位;同一个问题修 3 次不成就停下回报。

## N4 20:16 需求负责人(BusinessUdfAliasTest)
- 不用等子集跑完，现在就可以定性，但不能碰正在跑的 `target`。具体做法:
  1. 用 `git worktree add /tmp/b5a-head spark-p2-b34-done` 建一个只读对照树;
  2. 在对照树里单跑 `BusinessUdfAliasTest`,`forkCount=1`;
  3. 子集跑完后，再在主树上单跑一次。
- 判定:
  - 对照树通过、主树单跑失败：属于 5a 回归，按你说的优先查 `SparkExpressionAnalysis` 的 16 处替换;
  - 两边单跑都通过：属于并发下的状态泄漏，记为既有波动，并补记第 3 批时没写下的复核结论;
  - 对照树也失败：属于 5a 之前就有的问题，单独登记。
- 对照树用完后用 `git worktree remove /tmp/b5a-head` 删掉。

## N5 21:16 需求负责人(BusinessUdfAliasTest 后续)
- 定性结论我接受：不是 5a 引入的，不阻塞 WP1 的审查。
- 但这个测试是分支自己加的(`6e1c4ca3815`,业务 UDF 别名)，上游基线里没有，"基线同样失败"不能当作放行理由。它多半是二期的类型推导或函数改写把业务 UDF 别名的行为改了。
- 主树子集跑完后，请先暂缓删除对照树,用它二分定位是哪个提交开始失败。FE 只需在对照树里 `git checkout` 后单跑这个测试：先查一期末尾 `3e81995c7c7`,再查第 2 批 `216ff3f5205`,按结果继续二分。
- 把首个失败的提交号和 3 条失败的原因贴进 progress。只定位，不修;修复另行安排。

## N6 22:17 需求负责人:WP1 审查，有条件通过(整改 2 项后提交)
- 编译、BE 451/451、FE 定向 100/100、子集失败定性、现有测试 0 改动、parseInternal 的空值防护：都核对过，接受。我测得原生文件相对基线的新增行数，从 +8260 降到 +5858;剩下的主要是 glbk、新的工具文件,WP2 要处理的条件表达式也还在里面。
- **整改 1(必须)**:`SimpleExecutor.java` 第 101 行和第 226 行要恢复成基线原文 `SqlParser.parseOneWithStarRocksDialect(...)`。这两处在基线里本来就是强制按 StarRocks 解析;改成 `parseInternal` 后,Trino 会话会先走 Trino 解析，反而改变了基线行为。D2 只针对基线里调 `parse(...)` 的地方。只有第 251 行是基线的 `parse`,改成 `parseInternal` 是对的。
  - 改完后对 24 处调用点逐处机械核对：用 `git diff 19dcb0cfb24 -- <文件>` 看，每一处的差异只能是"`parse` 换成 `parseInternal`"。基线里不是 `parse(...)` 的地方，全部恢复成基线原文。把核对结果的表贴出来。
- **整改 2(必须)**:F31 守卫按 `move-5a-README.md` 的对齐记录第 7 条，在 5a 里**新增**一个测试类，断言 `SparkConstantFunctions` 不会在前端折叠 double/float 转字符串，断言写法和现有守卫一样，现有测试不改。冲突时以 README 为准,S5 清单里那句作废。
- 两项改完后，跑 FE 定向测试(含新的测试类)和 `SqlParserInternalTest`,然后作为**提交 1** 提交，提交说明见 move-5a-README。提交时不要带上别人的文件，也不要带 `BE/` 目录。
- 提交 1 完成后，我派审计代理在它的基础上做 WP2(BE 疑难钩子)和 WP3(FE 疑难钩子)。在那之前，你继续做 N5 的二分。

## N7 22:36 需求负责人(提交 1 复核：恢复 F3)
- SimpleExecutor、23 处调用点、守卫测试都核对过，没问题。去掉 `ConnectorView.parseDefinition` 和 HiveView 的 override 我也接受：Trino 视图在 `doGetQueryStatement` 里已经把会话方言切到 trino,`parseInternal` 在非 Spark 会话下等同于 `parse`,两者行为一致。
- **但 `HiveView.rollback()` 退回基线违反了已定事项**:batch5a §9 的 D1(人定)明确 (d) 类全部保留，其中就有 **F3**:"rollback 不再改写会话的 `sql_dialect`"。基线的 `sessionVariable.setSqlDialect("starrocks")` 会把用户会话的方言永久改掉，这是原生缺陷，要保留修正。
- 请把 `rollback()` 的 Trino 分支恢复成 HEAD(`cfdbe59aff5`)的写法:`return SqlParser.parseOneWithStarRocksDialect(inlineViewDef, sessionVariable);`,只改这一处。然后跑 `HiveViewTest` 和相关的 Trino 视图测试。
- 用 `git commit --amend` 并入提交 1(这个提交刚建，还没 push,允许修改)。改完贴出 `git diff cfdbe59aff5 HEAD -- fe/fe-core/src/main/java/com/starrocks/catalog/HiveView.java`,应只剩去掉 override 那一段。
- 以后凡是 (d) 类的项，以及其他"恢复基线"的改动，先对照 §9 核对，不要自行决定。

## N8 22:46 需求负责人:WP3(FE 疑难钩子)已交付
- 审计代理只改了两个文件:`ExpressionAnalyzer.java` 和 `SparkDialectHooks.java`。说明写在 `audit-b5a-hooks.md` §3,命令在 §3.4。WP2(BE)还在做，工作树里 BE 文件的改动是它的，不要动。
- 决定:
  - §3.5 要求新增的 `SparkDialectHooksGateTest` 照做，锁住"原生和 Trino 语句不进钩子"，由你按 §3.5 的设计写;
  - `analyzeFunctionArguments` 不收窄可见性。
- 请在 N7 改完之后，按 §3.4 执行：编译 FE,跑 checkstyle、定向测试(含新增的 GateTest)和 FE 受影响子集，再按 4 条撤改即失败的方法各验证一次，确认测试能失败。
- 通过后就可以先提交 FE。提交只包含 `ExpressionAnalyzer.java`、`SparkDialectHooks.java` 和新测试，说明用 `[Refactor] Route the remaining Spark analysis through SparkDialectHooks in the frontend`。它可以排在 BE 那个提交之前。

## N9 22:50 需求负责人:WP2(BE 疑难钩子)已交付
- 审计代理已把改动写进工作树。说明见 `audit-b5a-hooks.md` §2,其中偏差 R7–R10,命令在 §2.5,撤改即失败的 6 项在 §2.6。
- §2.7 的决定:
  1. **新建测试 `spark_array_access_test.cpp`**,覆盖 kind 非 0 的数组下标求值和 B3b。按 §2.7 的设计写，先红后绿:撤掉钩子后测试必须失败。
  2. **B3b 的原生核对**:部署后，在原生方言下对 NOT NULL 列跑一条 `array_agg` 窗口查询，比对 5a 前(c6-wn0 换机基线的制品，或本机 `spark-p2-b34-done` 的制品)和 5a 后的结果，必须一致，结果贴出来。
  3. R7–R10 接受。
  4. 本机没有 clang-format,所以 `spark_array_access.cpp` 用人工核对行长即可。
- 顺序:N7 → N8(FE 提交)→ 再编译 BE,跑 §2.5 的命令和新测试，按 §2.6 做撤改验证 → 提交 BE,说明用 `[Refactor] Route the Spark conditional evaluation and array access through backend hooks`。暂不部署：部署要等 WP4 解法 A 也完成后，统一部署一次。

## N10 23:10 需求负责人:BusinessUdfAliasTest 按方案 A 整改(人定 "A")
- 二分结论我接受:`to_char`/`to_date` 两条从 `ef82fceb0e9` 开始失败,`nvl` 那条从第 2 批的类型推导开始失败。我在 Spark 3.5.2/4.2.0 和已部署的 SR 上实测过:SR 的行为和 Spark 一致或基本一致，过时的是测试期望。
- 人定方案 A:**按 Spark 对齐修改测试，不改代码**。
  1. `testSparkPlainToCharIsRejected`:断言 Spark 方言下报错(两版 Spark 都报错),检查错误类 `INVALID_FORMAT`,不要求分析期报错;
  2. `testSparkPlainToDateKeepsTheSparkPattern`:改成断言结果的值为 `2017-08-11`、类型为 DATE,不再断言顶层是 `CastExpr`;
  3. `testAliasesAreDialectIndependent`:改成值相同，类型跟随方言(Spark 为 int,默认方言为 tinyint)。
  4. 业务 UDF 的文档或说明里如果写了"跨方言类型一致",改成"值一致，类型跟随方言"。
- **时机**:5a 的门禁是"现有测试一条不改"。所以这一项在 5a 的 5 个提交都完成之后再做，单独提交一次，说明用 `[UT] Align the business UDF alias tests with the Spark dialect`。
- 改完后在主树上单跑这个测试，12/12 通过，作为证据。

## N11 01:53 需求负责人:WP4(解法 A)已交付
- 审计代理已在工作树里改好 FE 并写好单测，还没编译。说明在 `audit-b5a-conjuncts.md`,命令和运行期 SQL 在 §4。
- §6 的四个决定:
  - 按表达式判定：接受。原生方言下只多一次遍历，计划不变;契约 §1.3 F45 那一行同步修订。
  - LEGACY 下 `element_at` 算报错项：接受。Spark 下标为 0 时在所有模式都报错;"LEGACY 下逐字节相同"收窄为"不含报错节点时逐字节相同"。
  - 不补 ES 用例。
  - JDBC 用例按报告改期望。
  - 带运行时过滤器的 NLJ 不重组，登记为边界。
- **顺序**:
  1. 先完成 WP2:撤改验证，提交 BE。
  2. 编译 WP4,跑 `SparkAnsiConjunctGroupingTest` 和 FE 受影响子集，按 §4 的 5 项撤改验证能变红，然后提交 4,说明用 `[Enhancement] Keep the raising Spark conjuncts with their guards on every scan`。
  3. 加 VALUES 探针，提交 5([Tool])。
  4. 统一部署：本机加 c6-wn0。按之前的授权同意部署，人原话"继续监控，后续也自动派发，不用我确认";c6-wn0 部署前必须先 `--dry-run`。
  5. 部署后跑以下各项:
     - harness 四组。和 5a 之前比，**只允许**"守卫在前，在子查询或外表上原来误报错、现在和 Spark 一致"这一类探针发生变化，逐条列出来;其余必须完全相同。不用 `--update-allowlist`。
     - Iceberg hadoop catalog 外表的 SQL(§4);
     - B3b 的原生核对(N9);
     - c6-wn0 上的 14 格，退化不超过 2%,和 r8 那一轮对照。
  6. 最后按 N10 修 `BusinessUdfAliasTest`,单独提交。
- 全部通过后，在 progress-b5a 写"完成"。

## N12 08:56 需求负责人(WP4 第 5 项没有变红)
- 你如实记录了，这样做是对的。但节点去重集合是用来防止"守卫被复制两份"的，它现在没有任何用例覆盖，不能推到 5b,要在提交 4 里补上。
- 请在 `SparkAnsiConjunctGroupingTest` 里**新增**一条用例，不改已有用例:
  - 构造一条一定会让同一个节点或同一个 `List<Expr>` 被走到两次的查询。可以选多分桶表上经过 exchange 的聚合或 join;也可以在规则级单测里手工搭一棵两个父节点共享同一个扫描节点的树。
  - 断言守卫副本只出现一次。
  - 去掉 `!visitedNodes.add(node)` 后，这条用例必须失败，把失败输出贴出来。
- 如果查清楚了，当前计划树里根本不会出现共享节点，那就写明理由，并说明这个集合能不能删。在定下来之前先保留它，提交 4 的说明里注明这一点。
- 另:progress 的标题时间请用本机实际时间(`date +%H:%M`)。前两条写的 09:05、09:40,比实际写入时间晚。

## N13 11:36 需求负责人
- N12 的结论我接受：两个集合都保留，不改。新用例在两个集合同时去掉时会失败，证据充分。是否删掉 `visitedNodes`,不放进 5b,登记到 phase2-later,因为它只影响性能、不影响正确性。
- 提交 4(`8b5669f230f`)我核对过，范围正确。FE 部署按 N11 已授权，人原话"继续监控，后续也自动派发，不用我确认";部署后先跑 §4.1 的 VALUES 那条，它应当由报错变成和 Spark 一致。

## N14 12:16 需求负责人(14 格判定)
- 两轮之间漂移约 10%,单次 21 轮的中位数确实分辨不了 2%,这一点我同意。比值类的格(and_pred、sum_a、gsum、gavg)不再要求重测，按测量噪声处理;`ansi:gsum` 仍归入已知边界(约 1.10–1.14)。
- **但 `ansi:case_ab` 的原生侧两轮都慢(+2.5%、+5.1%),不能按噪声接受**。5a 对原生方言的承诺是"零开销";WP2 给 CASE 加了按 chunk 的门控虚调用，你也认为量级和实现相符。所以这不是噪声，可能是 5a 真的给原生方言带来了开销。请做一次 **A/B 交替**,只测原生方言:
  1. 先备好两份 BE 制品:5a 前的 r8(`spark-p2-b34-done` 构建的那份，如果还在)和当前 5a 的;
  2. 在 c6-wn0 上按 r8 → 5a → r8 → 5a → r8 → 5a 的顺序交替部署，每次部署后，**只在原生方言下**跑 `case_ab`、`sum_ab`、`and_pred` 三格，各 11 轮;每次部署都核对 sha 和进程启动时间，部署前 `--dry-run`(我同意部署，人原话"继续监控，后续也自动派发，不用我确认");
  3. 汇总:每格 r8 三次中位数的中位数，对比 5a 三次中位数的中位数。
- 判定:
  - 原生 `case_ab` 慢 2% 以内：接受，5a 性能门禁通过;
  - 慢超过 2%:停下，贴出数据。我会派审计代理去掉 CASE 门控在原生路径上的虚调用(例如改成节点构造时算好的成员标志)。
- 如果 r8 的制品已经没了，先说明，不要为此重新编一份 5a 前的版本，我另行安排。

## N15 12:36 需求负责人:选方案 2(扩大)
- 用方案 2,范围扩大一些：在对照制品里，把 WP2 加在原生节点上的**全部门控**一次性关掉，包括 `case_expr`、`compound_predicate`、`condition_expr`(含 COALESCE)、`array_element_expr`,写法是 `if (false && ...)`。这样测出来的是 5a 加在原生 BE 路径上的全部开销，不只是 CASE 一处。
  - 对照制品只在独立的构建目录或另一份拷贝里编，**不进工作树、不提交**。编完后，主树源码的 md5 要和提交 `3e2e180e8ee` 一致。
  - 在 c6-wn0 上按 对照 → 5a → 对照 → 5a → 对照 → 5a 的顺序交替部署，每次部署后只跑原生方言的 `case_ab`、`sum_ab`、`and_pred` 三格，各 11 轮。部署我同意，人原话"继续监控，后续也自动派发，不用我确认";每次部署前都先 `--dry-run`。
  - 最后恢复成 5a 制品，核对 sha。
- 判定照 N14:5a 比对照慢 2% 以内就通过;超过 2% 就停下贴数据。

## N16 15:56 需求负责人:case_ab +4.41%,进入修复
- 按 N15 进入修复：只有这一格的偏差方向一致，所以不当作噪声。已派审计代理(Opus)把原生节点上的门控改成在构造或 prepare 时算好的成员标志，原生路径上不再调用钩子，也不再遍历子树。CASE、AND/OR、IF/COALESCE、数组下标四类一起改。交付写在 `audit-b5a-hooks.md` §4。
- 交付之后请你做三件事:
  1. 编译 BE,跑 §2.5 的过滤器;
  2. 按 §4 做撤改即失败的验证;
  3. 用 N15 的 A/B 方式只复测原生 `case_ab`,对照组继续用 `/tmp/b5a-control` 的制品。
  慢 2% 以内就把这次修改作为追加提交，提交说明用 `[Refactor] Decide the Spark hooks of the native expression nodes once at prepare time`,然后写"完成"。
- 等交付期间，你可以先把 5a 的完成汇报写好，包括 5 个提交加 UT 提交、各项门禁的结果，以及边界和 phase2-later 的清单。

## N17 16:12 需求负责人:原生门控的修复已交付
- 审计代理已经把改动写进工作树，涉及 `case_expr.cpp`、`compound_predicate.cpp`、`condition_expr.cpp`、`spark_dialect_hooks.h`,另外新增了测试 `spark_conditional_gate_test.cpp`。说明和命令见 `audit-b5a-hooks.md` §4。
  - 根因已经通过反汇编确认：原生方言下，每个 chunk 都要对每个子节点做一次虚调用 `may_raise_error()`,每次还要走一遍 `std::call_once`。
  - 修法：在 prepare 时把门控算好，存成一个字节;Spark 路径单独放进一个不内联的函数。
- 请按 §4 的顺序做:
  1. 编译 BE;
  2. 先反汇编自查，原生的 `evaluate_checked` 应该缩回接近对照版本的大小;
  3. 跑 §2.5 的过滤器和新测试 `SparkConditionalGateTest`;
  4. 按 §4.5 做撤改即失败的验证;
  5. Release 构建，部署到 c6-wn0(同意部署，人原话"继续监控，后续也自动派发，不用我确认";部署前先 `--dry-run`)。按 N15 的 A/B 方式只复测原生 `case_ab`,对照组仍用 `/tmp/b5a-control`;
  6. 本机也要部署同一个制品，跑 harness 四组，结果必须和 11:55 那次完全相同。
- 比对照慢不超过 2%,就提交(说明见 N16),然后写"完成"。超过 2% 就停下，贴出数据。

## N18 16:36 需求负责人
- 你在给人打离线包，这件事本身没问题。但打包、压缩会占本机的 CPU 和磁盘，所以 **c6-wn0 的 A/B 复测和本机 harness 都不能和打包同时进行**。测量前，用 `vmstat` 确认 c6-wn0 和本机这两边都处在空闲窗口。
- 包里那份工作树快照带着还没提交的 §4 修复。交付给人的时候说明这一点：它不是已提交的版本。

## N19 22:17 需求负责人(在 hpdev 上构建)
- 恢复验证、处理时区导致的 mtime 问题，这两件都做得对。
- **A/B 要公平**:对照制品 `/tmp/b5a-control` 是在本机构建的。如果 §4 修复版在 hpdev 上构建，两边的构建环境(镜像版本、编译参数、ccache、链接器)只要有一点不同，就会混进测量结果。二选一:
  1. §4 修复版在本机构建，和对照制品用同一套环境;
  2. 在 hpdev 上用同样的方式把对照版本也重新构建一份，两份都从 hpdev 出。
  不管选哪种，都在 progress 里贴出两份制品的构建主机、镜像 digest 和 `CMAKE_BUILD_TYPE`,证明环境一致。
- 部署到 c6-wn0 的 `starrocks_be` 要和 A/B 用的那一份是同一个 sha。之后提交时，代码以 port41 工作树为准;hpdev 上的副本只用来构建，不要在 hpdev 上改源码。

## N20 22:56 需求负责人(A/B 改在 hpdev 上做)
- 可以在 hpdev 上做 A/B,两份制品出自同一台机器、在同一台机器上交替测，是公平的对比。但 4.41% 是在 c6-wn0 上测出来的，所以 hpdev 上测完后，还要在 c6-wn0 上补一组 对照 → 候选 的确认。只用 1 对、11 轮就够，确认方向和 hpdev 一致。如果 c6 上仍然超过 2%,以 c6 的结果为准。
- 提交 §4 修复前，下面几项一项都不能少:
  - §2.5 过滤器;
  - `SparkConditionalGateTest`;
  - §4.5 的撤改验证;
  - 反汇编自查;
  - 本机部署后的 harness 四组。
  UT 构建因 A/B 暂停了，A/B 结束后要接着把这些做完。

## N21 23:10 需求负责人:人要求审计 5a 代码
- 已派审计代理(Opus)审查以下内容，交付写在 `audit-b5a-review.md`:
  - 5a 已提交的 6 个提交;
  - 工作树里尚未提交的 §4 修复;
  - 你改的 `tools/spark-compat/diff/run.py`(归一化 `BE:<id>` 和 executor 主机名)。
- 发现问题时，审计代理会直接改本机工作树。所以:
  - 在交付之前，**不要提交 §4,也不要提交 run.py**;
  - 手上的 A/B 可以继续跑完，但结果要等审计结论出来;如果审计改了 §4 的代码，A/B 要重做;
  - 交付之后，先重新同步到 hpdev,再按报告里的命令编译、测试。
- `run.py` 的改动不在施工说明范围内，和 §4 修复是两件事。不要混在 §4 的提交里，等审计结论出来后再决定要不要单独作为 Tool 提交。

## N22 23:21 需求负责人：审计结论(`audit-b5a-review.md`)
- 5 个重点都没有发现代码缺陷，§4 的实现也没动，所以你在 hpdev 上做的 A/B 结果(−1.98%)仍然有效，不用重测。
- 唯一的改动在测试：在 `spark_conditional_gate_test.cpp` 里新增了用例 `preparedNodeOpensOnTheFormerGateChildrenOnly`,SparkConditionalGateTest 现在一共 5 条。这条是特征用例，取红方法按报告 §1.4 的 3 项来做。
- §6 我的决定:
  1. 尾部合取项可能吞掉报错的问题，照现状处理，写进 5b 的 docs/en 边界，和 NULL 守卫那条放在一起;
  2. Hive 分区列上的报错项登记到 phase2-later;
  3. DeltaLake 的 EXPLAIN 显示不改;
  4. run.py 单独作为一次 Tool 提交。提交前补一条测试，用抓到的真实原文(`BE:10128` 和 executor 那一段)做样本，然后跑 `test_allowlist`。说明用 `[Tool] Normalize the backend id and executor host in the diff harness errors`。
- 接下来按报告 §7 做:
  1. 用 `--no-times` 同步到 hpdev,编 UT;
  2. 跑 §2.5 过滤器，加 SparkConditionalGateTest 5/5,再加 20 轮乱序;
  3. 做撤改验证：报告 §1.4 的 3 项，加上 hooks §4.5 的 5 项;
  4. 做反汇编自查;
  5. 先提交 §4,说明见 N16;再提交 run.py;
  6. 最后在 progress 里写"完成"。

## N23 需求负责人:撤改取证的两个补证要求(00:42 抽查)
- 已核对:port41 根目录的 4 个误拷贝文件已删;item2 的红(`spark_conditional_gate_test.cpp:286`,`after_prepare=5 != total_calls=8`)认可。
- 补证 1:00:14 说 green 三组在跑(§2.5 过滤器、gate 5/5、7 套件 ×20 轮乱序),但 progress 里还没有这三组的结果。写"完成"时请把三组的通过数和日志路径一起贴出来。
- 补证 2:驱动出问题期间，`be/src/exprs` 一直带着上一个变体的补丁，所以 green 结果可能是在被改过的源码上跑出来的。撤改全部做完之后请做三件事:
  1. 用 `sha256sum` 比对四份源码(`case_expr.cpp`、`compound_predicate.cpp`、`condition_expr.cpp`、`spark_dialect_hooks.h`)与审计交付时的快照，贴出比对结果;
  2. 在还原后的源码上重编，再跑一次 gate 5/5 和 §2.5 过滤器;
  3. 确认之后再提交 §4。
  如果 green 三组在驱动接手源码之前就跑完了，写明各组的完成时间即可，不用重跑 20 轮乱序。

## N24 需求负责人:5a 审查 r1 不通过，整改 r1(见 review-b5a-r1.md)
- §4、run.py、sha256、撤改、A/B 等证据都已核对，认可。
- 缺陷 R1-1(高):Spark 方言 ANSI 下,OLAP 内表上的 `where a <> 0 and 10 div a > 1`(守卫和报错项只涉及同一列)会报 `DIVIDE_BY_ZERO`,Spark 3.5 和 4.2 都返回 2、3。设 `enable_column_expr_predicate=false` 之后结果正确。根因在 `olap_scan_prepare.cpp` 的 `ChunkPredicateBuilder`:它把合并后的 AND 拆开，变成存储层谓词;报错项在存储层独立求值，失去短路。复现表是 `zz_tmp.r5a`,建表语句写在 review 里。
- 修改代码已交给审计代理(Opus),交付文件是 `audit-b5a-r1-pushdown.md`。**你先不要动 BE 源码**,等交付出来后按其中的命令做:
  1. 编译 BE;
  2. 跑新增 UT 和 §2.5 过滤器;
  3. 做撤改即失败的验证;
  4. 写"待部署确认";
  5. 本机重部署;
  6. 复现 review 里的 4 条 SQL;
  7. 跑 harness 四组;
  8. 提交，然后写"完成"。
- 环境：本机 `spark_t3_perf.big` 和 `spark_t3_perf.t` 的副本是 BAD/DEAD,读不了。等的这段时间请查一下原因(只读),要删除或重建之前先报。

## N25 需求负责人：存储根目录选方案 1,和 R1-1 的重部署一起做
- 用方案 1:`storage_root_path=/tmp/sr41-be-storage`。这属于 port41 自建 BE 的重部署;引人原话"继续监控，后续也自动派发，不用我确认"。
- 不要单独重启 BE。等 R1-1 编译完成、写了"待部署确认"之后，在同一次重部署里加回这一行。
- 加回之后还有三件事:
  1. 部署脚本或 conf 模板里也写进 `storage_root_path`,防止下次 `build.sh` 再覆盖掉;
  2. `output/be/storage` 只保留，不删除。它里面的 44 个 tablet 在 FE 里会变成 BAD;需要用的 `spark_diff.schema_*` 由 harness 重建,`zz_tmp.r5a` 照 review 里的建表语句重建;
  3. 只有 FE 元数据里那些无主的 tablet 需要清理时，才先报给我(删表也算)。
- 部署后先核对 `be.INFO` 里的 `loaded tablet` 约为 13187,并且 `spark_t3_perf.big` 可读，再复现 R1-1 的 4 条 SQL。

## N26 需求负责人:R1-1 审计交付已到，按交付开工
- 交付文件是 `audit-b5a-r1-pushdown.md`。审计代理改了这几个文件:
  - `olap_scan_prepare.cpp`(+4 行);
  - `spark_dialect_hooks.h`(新增 `StoragePushdownKeepOut`);
  - 新 UT `be/test/exec/spark_scan_pushdown_test.cpp`,共 15 条,已登记到 `be/test/CMakeLists.txt`;
  - SQL 用例 `test/sql/test_spark_ansi_scan_pushdown`。
  两个 TU 只做过 `-fsyntax-only` 检查，没有真正编译。
- 请按 N24 的 8 步、并按交付文件 §3.2 和 §4 执行。另外几点:
  1. 先在未改的代码上确认 LEGACY 对照是绿的;对照不绿就停下来回报，不要改断言。
  2. SQL 用例第 2 到 5 条的期望值，先在 Spark 4.2(JDK21)和 3.5(JDK17)上各实测一次;和 R 文件不一致就回报，不要直接改 R。
  3. 部署和存储根目录的修复在同一次里做(N25)。部署后多抽测一条低基数字典的情况:`s <> 'abc' and cast(s as int) > 1`,看结果是否与 Spark 一致;不一致就记下来，另立缺陷。
  4. ANSI 内表的性能格可能小幅变化，这次先不测，留到 5b 一起测。
  5. 提交说明用 `[BugFix] Keep the raising Spark conjuncts out of the storage predicate pushdown`。

## N27 需求负责人:03:18 抽查，补一项证据
- 源码里 `TEST_F` 确实是 13 条，交付文档写的"15 条"有误，以 13 条为准。
- N26 第 1 条要的是 LEGACY 对照在**未改的代码上**是绿的;你贴出来的是修复后代码上的结果。撤改 no_hook 那一项就等于未改代码，请在这一项的结果里同时贴两样:
  1. ANSI 那 6 条是红的;
  2. LEGACY 那 6 条仍然是绿的。
- `link.txt` 被 cmake 重新配置后冲掉了 `-Wl,--strip-debug`,这条请记进 5a 完成汇报的环境踩坑。

## N28 需求负责人:5a 审查 r2 通过;开工 第 5b 批
- 结论见 `review-b5a-r2.md`:整改 r1 核对通过，我在本机复测也一致。group_concat 那条 SQL 在 Spark 方言下分析就报错，不能说明问题，不另立缺陷。
- 开工第 5b 批：施工说明 `batch5b-T5.md`,提示词 `IMPLEMENT-PROMPT-b5b.md`,之后的意见都写在 `notes-b5b.md`,进度写在 `progress-b5b.md`。
- 本机 `sparkdb.t`、`benchdb.bench` 等没有数据的旧表，不删也不重建，等人定。
