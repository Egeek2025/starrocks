# 第 5a 批审计:解法 A(WP4,提交 4)

审计代理 2026-11-16 在 HEAD `104656babc1`(提交 3 之后)的工作树上改，对应提交 4 `[Enhancement] Keep the raising Spark conjuncts with their guards on every scan`。依据:`batch5a-isolation.md` §3、§5.2、§9(D3 宽松);`audit-b5a-hooks.md` §1.3(F45 签名)、§1.8 第 3 条、§3.3 第 4 条。

只改了 FE(`fe/fe-core/src/main/**` 和一个新测试文件),没有编译、没有跑测试、没有提交。工作树里 BE 的未提交改动(WP2 的编译)不是本次的，没有碰。`git diff HEAD -- fe/fe-core/src/test` 只有新增的一个文件，现有测试一条没改。

## 1. 改动

| 文件 | 行(工作树) | 改法 |
|---|---|---|
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/plan/SparkConjunctGrouping.java` | 新文件,1-172 | 解法 A 的全部实现，见 1.1 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDialectHooks.java` | 23 | 加 import `plan.SparkConjunctGrouping` |
| 同上 | 60-63 | 类注释"原生不进钩子体"一条补上例外:`groupRaisingConjuncts` 按表达式判定，每个计划读一遍合取项，原生计划不改 |
| 同上 | 478-493 | `groupRaisingConjuncts` 去掉会话门控(原来是 `skipConditionalReuse`),函数体改为 `SparkConjunctGrouping.apply(plan);`。理由见 1.2 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkRaisingFunctions.java` | 42-45 | 只改类注释:Expr 版 `containsRaisingFunction` 现在由 `SparkConjunctGrouping` 使用，不再写"OLAP 扫描谓词拆分" |
| `fe/fe-core/src/main/java/com/starrocks/sql/plan/PlanFragmentBuilder.java` | 60 | import `SparkRaisingFunctions` 换成 `SparkDialectHooks` |
| 同上 | 292 | `execPlan.setPlanCount(...)` 之后、`return finalizeFragments(...)` 之前加一行 `SparkDialectHooks.groupRaisingConjuncts(execPlan);` |
| 同上 | 1109 | `extractConjunctsForOlapScan(node.getPredicate(), context)` 恢复成基线的 `Utils.extractConjuncts(node.getPredicate())` |
| 同上 | 原 1147-1185 | 删掉 `extractConjunctsForOlapScan` 及其注释 |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiConjunctGroupingTest.java` | 新文件 | §3 的 FE 单测 |

`git diff 19dcb0cfb24 -- fe/fe-core/src/main/java/com/starrocks/sql/plan/PlanFragmentBuilder.java` 现在只剩两处：一行 import、一行钩子(已核对)。

### 1.1 规则的实现(`SparkConjunctGrouping`)

- `apply(ExecPlan)`:遍历 `plan.getFragments()` 每个片段的 `getPlanRoot()`,沿 `getChildren()` 递归。
  - `ExchangeNode` 把输入片段的根节点当作子节点(`ExchangeNode.java:100-103`),同一个节点会从两个片段各走到一次。对同一个列表重组两次会把守卫再复制一遍、AND 再套一层，所以用两个按对象身份的集合去重：一个记节点，一个记列表。
  - 每个节点重组 `getConjuncts()`。
  - `HdfsScanNode`、`HudiScanNode`、`FileTableScanNode`、`KuduScanNode`、`PaimonScanNode` 另外重组 `getScanNodePredicates().getNonPartitionConjuncts()`。这 5 个是 fe-core 主代码里全部调用 `HdfsScanNode.setNonPartitionConjunctsToThrift` 的节点(`grep` 结果:HdfsScanNode:199、HudiScanNode:153、FileTableScanNode:191、KuduScanNode:234、PaimonScanNode:423)。它们的 `toThrift` 清掉节点合取项，改发 `nonPartitionConjuncts`。施工说明 §3.2 列的是 Hive、Hudi、File、DeltaLake、Kudu,实际核对结果是：要加 Paimon,去掉 DeltaLake(DeltaLake、ODPS、Iceberg 发的是节点合取项，已经覆盖)。
  - `HDFSScanNodePredicates` 的列表是 `final` 字段，所以就地 `clear()` 后 `addAll()`。
- `regroup(List<Expr>)`(public static,测试直接调用):
  - 用 `SparkRaisingFunctions.containsRaisingFunction(Expr)` 找第一个报错项 `first` 和最后一个报错项 `last`;
  - `last <= 0` 时(没有报错项，或者只有 `c0` 报错)原样返回同一个列表对象，调用方不做任何写入;
  - 否则返回 `[c0.clone(), …, c(first-1).clone(), ((c0 AND c1) AND …) AND c_last, c(last+1), …]`。AND 用 `new CompoundPredicate(AND, l, r)` 加 `setType(BOOLEAN)`,写法和 `ScalarOperatorToExpr.visitCompoundPredicate` 相同。
  - 副本是 `clone()` 出来的新对象，合并项里放的是原对象。
- 和 §3.3 的对应:规则 1 对应 `last < 0`;规则 2 对应从 `c0` 起的左结合 AND 链;规则 3 对应 `i < first` 才复制;规则 4 对应 `subList(last + 1, n)`。`last == 0` 的情形(只有 `c0` 报错，后面都不报错)按规则得到的结果和输入相同，所以直接返回原列表。
- **WP3 提醒(`audit-b5a-hooks.md` §3.3 第 4 条)已落实**:规则不改变任何顺序。AND 链以 `c0` 开头，副本也按原顺序放在最前面，所以无论 `c0` 是不是报错项，后端最先求值的都是 `c0`(或它的副本)。公共子表达式只会从最左合取项里无条件出现的子表达式中提取，这个前提保持不变。
- **NLJ 例外**:`NestLoopJoinNode` 在翻译阶段用 `otherJoinConjuncts ++ conjuncts` 的**下标**建运行时过滤器(`NestLoopJoinNode.java:66-81` 的 `rf.setExprOrder(i)`)。BE 的 `CrossJoinNode::rewrite_runtime_filter`(cross_join_node.cpp:541-552)按这个下标取 `_join_conjuncts ++ _conjunct_ctxs` 里的表达式。重组会挪动下标，所以 `getBuildRuntimeFilters()` 非空的 NLJ 不重组它的 `conjuncts`(登记为边界，见 §5)。

### 1.2 门控：按表达式，不按会话(任务第 6 条，5b R6 的前置)

- `review-b3-r1-independent.md` R6 指出：报错与否由节点上固化的 `eval_mode=1` 决定。ANSI 会话里建的视图，在 LEGACY 会话或默认方言会话里查询时，报错函数照样报错，按会话判断的保护却关着。所以 WP4 不再用 `skipConditionalReuse(sv)` 当门控，只看 `containsRaisingFunction(Expr)`:
  - `EVAL_MODE_FUNCTIONS`:最后一个参数是 `IntLiteral` 且值为 1(ANSI);
  - `ALWAYS_RAISING_FUNCTIONS`:`spark_string_to_*_ansi`,只在 ANSI 下生成;
  - `isRaisingArrayAccess`:ANSI 的 `arr[i]`、`element_at`、`elt`,以及各模式下的 `element_at`(INVALID_INDEX_OF_ZERO)。
- **在执行期 Expr 上判定正确**(施工说明 §3.2 要求单测确认):`ScalarOperatorToExpr.visitCall` 的 default 分支生成 `FunctionCallExpr(call.getFnName(), ...)`,函数名保持小写;`visitConstant` 把 TINYINT 常量生成 `new IntLiteral(literal.getTinyInt(), TINYINT)`(ScalarOperatorToExpr.java:272-273);`visitCollectionElement` 带上了 `setSparkArrayAccess`(243 行)。`isAnsiEvalMode(FunctionCallExpr)` 读的是 `IntLiteral.getLongValue()`,对 TINYINT 字面量成立。单测 `testRaisingCheckReadsTheExecutionEvalMode` 锁住这一点。
- **原生方言恒为假**:StarRocks 解析器不会生成 `spark_*` 调用(`10 div x` 生成 `ArithmeticExpr INT_DIVIDE`),也不会设置 Spark 数组访问的 kind(`SparkAnsiLazyEvaluationTest` 已锁住 kind 0 和 Trino 的越界检查都不算报错)。例外是用户在 StarRocks 方言里**显式写出** `spark_int_divide(a, b, 1)` 这种调用(没有核对到 FE 阻止原生方言调用 `spark_*` 内置函数的代码),这时会被重组。重组只会让结果更接近 Spark,行的结果不变，登记为边界。
- **D2 的风险(`audit-b5a-hooks.md` §1.8 第 3 条)随之消解**:Spark ANSI 会话里的内部 SQL 用 StarRocks 解析，没有带 ANSI `eval_mode` 的节点，不会被重组。Spark 视图或 MV 存下来的文本如果显式含有 `spark_*(…, 1)`,会被重组，结果正确(重组前后合取的真值相同，只是报错变成惰性)。
- **原生的代价**:每个计划把所有节点的合取项遍历一遍，每个 `FunctionCallExpr` 做一次 `toLowerCase` 和一次 `SparkConstantFolding.neverRaises` 判定(非 `spark_` 前缀第一步就返回)。只在计划期发生，和行数无关;比 `finalizeFragments` 里的 thrift 序列化便宜得多。结果上原生计划逐字不变：没有报错项时 `regroup` 返回原列表，不写入。

## 2. 风险 3:从 visit 到 `toThrift` 之间读合取项的地方

核对方法:`grep -rn 'getConjuncts()\|\bconjuncts\b\|NonPartitionConjuncts'` 覆盖 `planner/**`、`sql/plan/**`、`common/util/ProfilingExecPlan.java`,再逐个看调用时机。"早于"指在 `createPhysicalPlan` 的翻译阶段(本钩子之前)读，"晚于"指在本钩子之后读。

| 位置 | 读什么 | 时机 | 缓存了旧列表或派生物吗 | 结论 |
|---|---|---|---|---|
| `NestLoopJoinNode.buildRuntimeFilters`(NestLoopJoinNode.java:66-81) | `otherJoinConjuncts ++ getConjuncts()`,按下标记 `exprOrder` | 早于(翻译 NLJ 时) | **是**:下标 | 有运行时过滤器的 NLJ 跳过重组(1.1 末条) |
| `OlapScanNode.computePointScanRangeLocations`(OlapScanNode.java:1845-1860) | `conjuncts` 加 `prunedPartitionPredicates`,提取点查主键字面量 | 早于(只在短路点查) | 缓存的是 `rowStoreKeyLiterals` | 安全：重组前后合取集合逻辑等价，点查键不变;重组只增加副本和 AND,不删掉等值谓词 |
| `PlanFragmentBuilder.setUnUsedOutputColumns`(677-738) | ScalarOperator 层的 `predicates`(1109 行恢复成拍平的列表) | 早于 | 缓存了"只在谓词里用到的列"集合 | 安全：BE 会把非下推谓词用到的列从 unused 集合里移出(`olap_chunk_source.cpp:328-344`、`lake_connector.cpp:353-371`)。合并项含函数，不能下推，所以它用到的列(包括守卫列)会照常输出。这和 HEAD 的 OLAP 分组同理 |
| `JDBCScanNode.computeColumnsAndFilters` / `MysqlScanNode.computeColumnsAndFilters`(PlanFragmentBuilder:2120、2209) | `conjuncts` → 远端 filter 字符串，然后 `conjuncts.clear()` | 早于 | 远端字符串 | 安全：本钩子遍历到时是空列表。报错项按 `CanFullyPushDownVisitor` 留在上方 SELECT 节点(见 §3 JDBC 用例) |
| `JDBCScanNode.finalizeStats` / `MysqlScanNode.finalizeStats` | 再调一次 `createJDBCTableFilters` | 只在 `PlanNode.finalizeStats` 链里，查询计划不走 | — | 安全：列表已空，第一行就返回 |
| `IcebergScanNode.preProcessIcebergPredicate`、`setupScanRangeLocations` | ScalarOperator 谓词 | 早于 | 不读 Expr 合取项 | 无关 |
| `EsScanNode.assignNodes`、`computeShardLocations` | 不读合取项 | 早于 | — | 无关;ES 的 DSL 在 `getNodeExplainString`(EXPLAIN)和 BE 端由合取项生成，都晚于 |
| `JoinNode.buildRuntimeFilters` / `pushDownRuntimeFilters`(HashJoin) | 等值连接条件，按 `eqJoinConjuncts` 下标 | 早于 | 下标指向 `eqJoinConjuncts`,不是 `conjuncts` | 安全 |
| `PlanNode.canEliminateNull(SlotDescriptor)`(PlanNode.java:860) | `conjuncts` | 主代码里没有调用方(`grep` 只有定义和 OlapScanNode 的覆写) | — | 无关 |
| `PlanNode(PlanNode)` 拷贝构造(PlanNode.java:178) | `cloneList(conjuncts)` | 早于(复制节点时) | 复制出另一个独立列表 | 安全：两个节点都在树里，各重组一次，列表去重按对象身份 |
| `finalizeFragments`:`removeRfOnRightOffspringsOfBroadcastJoin`、`computeLocalRfWaitingSet`、`collectBuild/ProbeRuntimeFilters`、`removeDictMappingProbeRuntimeFilters` | 运行时过滤器描述 | 晚于 | 不读合取项 | 无关 |
| `FragmentNormalizer`(查询缓存，`finalizeFragments` 450-454) | `getConjuncts()`、`flatAndPredicate`、`filterOutPartColRangePredicates` | 晚于 | 读到的是重组后的列表 | 安全:digest 稳定(同一条 SQL 每次重组结果相同);`getPartitionRangePredicates` 会拍平 AND,守卫副本和 AND 里的守卫可能各出现一次，只影响缓存键，不影响执行 |
| `OlapScanNode.getNodeExplainString` / `toThrift` 的 `setSql_predicates`(1021-1033、1234、1291) | `conjuncts` | 晚于 | — | 读到的是重组后的列表 |
| `HdfsScanNode.setNonPartitionConjunctsToThrift`(HdfsScanNode.java:276-289) | `nonPartitionConjuncts` | 晚于(`toThrift`) | — | 读到的是重组后的列表;`sql_predicates` 同时生成 |
| 5 个 HDFS 系节点的 EXPLAIN(`NON-PARTITION PREDICATES`) | `nonPartitionConjuncts` | 晚于 | — | 同上 |
| `IcebergScanNode`(363)、`SelectNode`(101)、`AggregationNode`(388)、`RepeatNode`(136)、`HashJoinNode`(157)、`JoinNode`(571)、`MergeJoinNode`(91)、`StreamAggNode`(70)的 EXPLAIN | `conjuncts` | 晚于 | — | 读到的是重组后的列表 |
| `PlanNode.treeToThrift`(PlanNode.java:546) | `conjuncts` → `msg.conjuncts` | 晚于 | — | 同上 |
| `ProfilingExecPlan`(387-388) | `SelectNode.getConjuncts()` | 晚于(建 profile 时) | — | 同上 |

结论：只有 NLJ 的运行时过滤器下标是在 visit 阶段缓存、又会被重组破坏的派生物，已经排除。其余要么早于且不依赖列表结构，要么晚于并读到重组后的列表。

## 3. 测试设计与取红方法

新测试 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiConjunctGroupingTest.java`:
- 基类 `ConnectorPlanTestBase`(带 `hive0`、`iceberg0`、`jdbc0` 等 mock catalog,以及 `PlanTestBase` 的 `t0`);
- `@BeforeAll` 按 `IcebergTopNRuntimeFilterTest` 的写法遮蔽并调用 `ConnectorPlanTestBase.beforeClass()`,另建分区表 `spark_group_part`;
- 每个用例结束后恢复 `sql_dialect`、`spark_ansi_enabled`、`enable_dialect_downgrade`、`enable_global_late_materialization`(后两项照 `SparkTestBase` 的设置)。

合取项列表写成一串记号，按优化器给出的顺序断言:
- `R`:报错项;
- `AND[...]`:合并项，成员已拍平;
- 其他合取项是规范化后的 SQL(去掉 `N: ` 槽号前缀和反引号，转小写)。

| # | 用例 | 断言 | 取红 |
|---|---|---|---|
| 1 | `testOlapGuardIsCopiedAndGroupedWithRaisingConjunct`(§5.2 第 1 行) | `t0` 扫描:`[v1 != 0, AND[v1 != 0, R], v2 > 3]` | 空钩子(见下)。去掉 `extractConjunctsForOlapScan` 后得到 `[v1 != 0, R, v2 > 3]`,断言失败 |
| 2 | `testOlapPartitionPredicateAndGuardKeepTheirCopies`(第 2 行) | `partitions=1/2`;`dt = 5`、`v1 != 0` 各有独立合取项;恰好一个 AND,里面有 `v1 != 0`,并以 `R` 结尾 | 空钩子：没有 AND,失败在"恰好一个 AND" |
| 3 | `testRaisingConjunctFirstCopiesNothing`(第 3 行，规则 3) | `[R, v1 != 0]`:不复制，不合并(`last == 0`,原样) | 空钩子下是绿的(反例)。取红：临时把 `regroup` 里的 `containsRaisingFunction(...)` 换成 `true`(视每项都报错),结果变成 `[AND[R, v1 != 0]]` |
| 4 | `testConjunctBetweenRaisingOnesIsNotCopied`(第 4 行) | `[v1 != 0, AND[v1 != 0, R, v2 != 0, R]]` | 空钩子：失败。规则取红：临时把复制循环改成 `i <= last` 并跳过报错项，会多出 `v2 != 0` 的副本 |
| 5 | `testValuesFilterIsGrouped`(第 5 行,T4 第 1 条) | VALUES 上方的 `SelectNode`:`[x != 0, AND[x != 0, R]]` | 空钩子：得到 `[x != 0, R]`,失败 |
| 6 | `testValuesCaseWhenStaysOneConjunct`(第 11 行,T4 第 21 条) | `SelectNode`:`[R]`,只有一个合取项，不是 AND | 特征用例，空钩子下是绿的。取红：临时把 SQL 换成拆开的写法 `x <> 0 and 10 div x > 1` 并用空钩子，得到 `[x != 0, R]`,证明断言能发现拆分 |
| 7 | `testRaisingCheckReadsTheExecutionEvalMode`(§3.2 的单测要求) | 计划里的 `spark_int_divide` 最后一个参数是 TINYINT 的 `IntLiteral`,`containsRaisingFunction` 为真 | 临时让 `SparkRaisingFunctions.isAnsiEvalMode(FunctionCallExpr)` 返回 false(用例 1、2、4、5、8、9 同时变红) |
| 8 | `testHiveNonPartitionConjunctsAreGrouped`(第 6 行) | `hive0.tpch.region` 的 `HdfsScanNode.nonPartitionConjuncts`:`[r_regionkey != 0, AND[r_regionkey != 0, R]]` | 空钩子：失败。另一种取红：临时删掉 `nonPartitionPredicates` 里的 `HdfsScanNode` 分支 |
| 9 | `testIcebergConjunctsAreGrouped`(第 7 行) | `iceberg0.unpartitioned_db.t0` 的 `IcebergScanNode.conjuncts`:`[id != 0, AND[id != 0, R]]` | 空钩子：失败 |
| 10 | `testIcebergCaseWhenStaysOneConjunct` | `[R]` | 同 6 |
| 11 | `testJdbcPushesTheGuardOnly`(第 8 行，按核对结果修订) | JDBC 的 `QUERY:` 行有 `WHERE`,没有 `spark_`;上方 `SelectNode` 是 `[R]` | 特征用例。取红：临时把 SQL 改成守卫推不下去的写法(如 `abs(c) <> 0 and 10 div c > 1`,`abs` 是 CallOperator 不下推)并用空钩子，得到 `[abs(c) != 0, R]` |
| 12 | `testStarRocksDialectPlanIsUnchanged`(第 10 行) | StarRocks 方言:`t0` 的同一条 SQL 和 VALUES 写法，全部节点的合取项都不含报错项、都不是 AND,`regroup` 返回同一个列表对象;`t0` 扫描加 SELECT 节点共 3 个合取项 | 临时把 `regroup` 里的判定换成 `true`:`t0` 的 3 项变成一个 AND,失败 |
| 13 | `testSparkLegacyPlanIsUnchanged`(第 10 行) | Spark LEGACY:同 12,3 个合取项 | 同 12 |
| 14 | `testRuleOnExpressionsWithoutSession`(规则单测，也是 R6 前置) | StarRocks 会话下手工构造的 Expr:`[g, r, legacy, tail]` → `[g 的副本, AND(g, r), legacy, tail]`;副本是新对象，AND 里是原对象，类型是 BOOLEAN;LEGACY(`eval_mode=0`)不算报错;`[g, r, b, r2]` → 左结合 `((g AND r) AND b) AND r2`,只复制 `g`;没有报错项、只有首项报错时返回同一个列表 | 临时在 `regroup` 开头加回会话门控(`skipConditionalReuse(ConnectContext.get().getSessionVariable())` 为假就返回原列表):`assertNotSame(guard, result.get(0))` 失败 |

**空钩子**(施工说明 §5.3 WP4 的红):把 `SparkDialectHooks.groupRaisingConjuncts` 的函数体注释掉，完整编译，跑本类和 `SparkAnsiLazyEvaluationTest`。预期变红的有：本类 1、2、4、5、8、9,以及现有的 `testRaisingConjunctsStayInOneAndExpression`、`testPartitionPredicateStillPushedDownWithRaisingConjunct`(OLAP 专用拆分已删)。失败原因必须都是"合取项没有重组"(没有 AND,或者缺副本);如果是编译错误或 mock catalog 加载失败，不算红。贴出输出后恢复。其余用例是反例或特征用例，在空钩子下是绿的，各自的取红见上表。

**§5.2 和本表的差异**:
- JDBC:核对 `PushDownPredicateToExternalTableScanRule` 后，守卫推到远端，报错项单独留在 SELECT 节点，SELECT 节点只有 `[R]`,不会出现施工说明写的"SELECT 节点被重组"。行为是对的：远端已经去掉了 `c = 0` 的行(NULL 守卫的偏差见 §5 第 1 条)。
- ES:没有写。ES 节点发给 BE 的就是 `PlanNode.conjuncts`,和 Iceberg 走同一段代码(`regroupInPlace(node.getConjuncts())`)。造 ES 外表要另建 mock,收益低。是否补，见 §6 第 3 条。
- Paimon、Hudi、Kudu、File:没有单独写用例，和 Hive 共用 `nonPartitionPredicates` 的分支;用例 8 的取红方法(删分支)对它们同样适用。

**措辞容错**:记号里的列名取自 `ExprToSql.toSql`(SlotRef 的 `colName` 来自 SlotDescriptor 的 label)。如果实际渲染不同(比如 VALUES 的列显示成 `column_0`),只允许改期望字符串里的列名，不允许改记号的结构或顺序，并在进度里记一笔。顺序不同(优化器重排了合取项)时停下回报，不要改断言。

## 4. 给实施者的命令

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/fe
# 编译和 checkstyle
mvn -o -pl fe-core compile -Dcheckstyle.skip
mvn -o -pl fe-core checkstyle:check
# 红：空钩子(见 §3),完整编译后
mvn -o -pl fe-core test -Dcheckstyle.skip -Dtest='SparkAnsiConjunctGroupingTest,SparkAnsiLazyEvaluationTest'
# 绿：恢复钩子后同一条命令全绿;再跑受影响子集(施工说明 §5.1)
mvn -o -pl fe-core test -Dcheckstyle.skip -Dtest='**/connector/parser/**/*Test,**/sql/analyzer/**/*Test,**/sql/optimizer/**/*Test,**/planner/**/*Test,**/sql/plan/**/*Test,FunctionSet*Test,SetExecutorTest,SessionVariableTest' -Dsurefire.failIfNoSpecifiedTests=false
# 现有测试没改：只应列出新文件
cd .. && git status --short fe/fe-core/src/test && git diff HEAD -- fe/fe-core/src/test   # diff 为空
# 原生文件瘦身证据
git diff 19dcb0cfb24 -- fe/fe-core/src/main/java/com/starrocks/sql/plan/PlanFragmentBuilder.java   # 只剩 import 和钩子两行
```

撤改即失败(每项贴出输出后恢复):
1. `regroup` 的判定换成 `true` → 用例 3、12、13 变红;
2. `regroup` 开头加回会话门控 → 用例 14 变红;
3. `isAnsiEvalMode(FunctionCallExpr)` 返回 false → 用例 7 及 1、2、4、5、8、9 变红;
4. 删掉 `nonPartitionPredicates` 的 `HdfsScanNode` 分支 → 用例 8 变红;
5. 去掉 `apply` 里的节点去重集合 → 用例 1 变成 `[v1 != 0, v1 != 0, AND[...], ...]`(`t0` 有 3 个分桶，扫描节点在 exchange 下面，会被走到两次)。如果没有变红，说明这条查询没经过 exchange,在进度里如实记录，不要改测试。

harness(门禁 2):提交 4 之后，凡是 WHERE 里守卫在前、报错项在后、跑在 `union all` 子查询或外表上的探针，结果可能从报错变成和 Spark 一致。这是解法 A 的目标，不是回归。把这些探针单独列出，并逐条核对新结果和 Spark 的参考结果相同;其余探针必须逐条相同。

### 4.1 运行期验证(实施者执行，部署要先得到人的确认)

先在**当前已部署的集群**上跑一次作为真实系统上的红(第 1 条应报 `[DIVIDE_BY_ZERO]`),部署提交 4 之后再跑一次作为绿。

```sql
-- 默认方言：造数(warehouse 要求 FE、BE 进程都能读写;本机同一台主机，用本地路径)
CREATE EXTERNAL CATALOG spark5a_ice PROPERTIES (
    "type" = "iceberg",
    "iceberg.catalog.type" = "hadoop",
    "iceberg.catalog.warehouse" = "file:///home/app/workspaces/starrocks/sr-data/iceberg5a"
);
CREATE DATABASE spark5a_ice.t4;
CREATE TABLE spark5a_ice.t4.v (x INT, s STRING);
INSERT INTO spark5a_ice.t4.v VALUES (0, '12'), (5, 'abc'), (NULL, 'n');
SELECT * FROM spark5a_ice.t4.v ORDER BY x;                                                       -- 3 行

-- Spark ANSI
SET sql_dialect = 'spark';
SET spark_ansi_enabled = true;
SELECT x FROM spark5a_ice.t4.v WHERE x <> 0 AND 10 div x > 1;                                    -- 第 1 条:[5]
SELECT x FROM spark5a_ice.t4.v WHERE CASE WHEN x = 0 THEN false ELSE 10 div x > 1 END;           -- 第 21 条:[5]
SELECT x FROM spark5a_ice.t4.v WHERE x = 0 AND 10 div x > 1;                                     -- 反例(第 9 条):[DIVIDE_BY_ZERO]
SELECT x FROM spark5a_ice.t4.v WHERE 10 div x > 1 AND x <> 0;                                    -- 报错项在前:[DIVIDE_BY_ZERO]
EXPLAIN SELECT x FROM spark5a_ice.t4.v WHERE x <> 0 AND 10 div x > 1;                            -- 贴出 PREDICATES:x != 0, (x != 0) AND (...)
SELECT x FROM values (0), (5) AS t(x) WHERE x <> 0 AND 10 div x > 1;                             -- VALUES:[5]
EXPLAIN SELECT x FROM values (0), (5) AS t(x) WHERE x <> 0 AND 10 div x > 1;                     -- 贴出 SELECT 节点的 predicates

-- LEGACY 和默认方言不变(对照，贴出 EXPLAIN)
SET spark_ansi_enabled = false;
EXPLAIN SELECT x FROM spark5a_ice.t4.v WHERE x <> 0 AND 10 div x > 1;                            -- 两个独立合取项，无 AND
SET sql_dialect = 'starrocks';
EXPLAIN SELECT x FROM spark5a_ice.t4.v WHERE x <> 0 AND 10 div x > 1;                            -- 两个独立合取项，无 AND
```

- `NULL` 那一行是给 §5 第 1 条留的观察点:`x` 为 NULL 时守卫为 NULL,`10 div NULL` 是 NULL,不报错，所以三条正例的结果仍然只有 `[5]`。
- 如果 SR 往 hadoop catalog 写入失败，用施工说明 §5.2 的 Spark 3.5.2 命令造数(把第三行改成 `(NULL,'n')` 一起插入)。
- 内表：在 `spark_t3_perf.big` 上跑 `EXPLAIN` 和 profile,按施工说明 §3.4 取 `PushdownPredicates >= 1`、`RawRowsRead` 小于全表行数，用能被 zone map 过滤的守卫，例如 `a > 99999990 and 10 div a > 1`。
- 收尾:`SET sql_dialect = 'starrocks'; DROP CATALOG spark5a_ice;`,删掉 `/home/app/workspaces/starrocks/sr-data/iceberg5a`,在进度里记录。

## 5. 已知边界(写进 5b 的 docs/en)

1. **NULL 守卫(D3 宽松)**:被复制的守卫 g 在某行为 NULL 时，副本在存储层、远端或扫描早期就把这一行去掉了;Spark 还会接着算后面的报错项，如果报错项依赖别的列并且在这一行报错,Spark 会报错，SR 不报。SELECT 节点上副本和 AND 都在 BE 求值，同样会先去掉这一行，所以各种节点上的方向一致(宽松)。OLAP 上的变化：比 HEAD 多复制了紧挨报错项的那个守卫，HEAD 在这种情形下会报错，现在不报。这是人定的 D3。
2. **顺序**:合取项顺序由优化器决定，规格 §6 不承诺跨算子的求值顺序。报错项写在前面时不复制、不合并，各种扫描一致地报错。
3. **分区列表**:HDFS 系扫描的 `partitionConjuncts`、`noEvalPartitionConjuncts` 不重组;守卫和报错项分属分区列表、非分区列表时，两边各自求值，不合并。
4. **NLJ**:有运行时过滤器的 `NestLoopJoinNode` 不重组它的 `conjuncts`(1.1 末条)。
5. **范围外**(和施工说明 §3.6 第 4 条相同):Join 的 `otherJoinConjuncts`、MV 维护计划(`createPhysicalPlanForMV` 不经过 `createPhysicalPlan`),登记 phase2-later。
6. **门控按表达式**:Spark LEGACY 会话里，`element_at` 的 LEGACY 形式(`SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY`,下标为 0 时报 INVALID_INDEX_OF_ZERO)也算报错项，会被重组。施工说明 §3.2 写的"Spark LEGACY 下计划和基线逐字节相同"只在不含这类节点时成立。StarRocks 方言里显式调用 `spark_*(…, 1)` 也会被重组(1.2)。两者都只让报错变成惰性，行的结果不变。
7. **R6 的另一半没做**:`ScalarOperatorsReuse.allowThrowException`(公共子表达式不外提)仍按会话判断，留给 5b R6。在那之前，ANSI 视图在 LEGACY 或默认方言会话里查询时，WHERE 的合取项受本解法保护，但 CASE/IF 里的报错子表达式仍可能被外提。

## 6. 需要决定的事

1. **门控按表达式(任务第 6 条)和契约 §1.3 F45 行"原生直接返回"的冲突**。按本次任务做了：原生方言每个计划多遍历一次合取项，计划结果逐字不变。推荐接受;把契约 §1.3 的 F45 行改成"按表达式判定，原生不改计划"。另一个办法是保留会话门控当快路径，但这样 ANSI 视图在 LEGACY 或默认会话里不受保护，和 R6 矛盾，不推荐。
2. **Spark LEGACY 下 `element_at` 被重组(§5 第 6 条)**。推荐接受，把施工说明 §3.2 的"LEGACY 逐字节相同"收窄为"不含报错节点时逐字节相同"。harness 的 LEGACY 组如果有 `where i <> 0 and element_at(arr, i) …` 这类探针，结果可能从报错变成和 Spark 一致，按 §4 的办法单独列出。
3. **ES 用例是否补**(§3 差异第 2 条)。推荐不补，理由见 §3;如果要补，参照 `planner/EsScanNodeTest` 建外表，断言 `EsScanNode.conjuncts` 被重组，放进本类。
4. **JDBC 用例的期望按核对结果修订**(SELECT 节点是 `[R]`,不是重组后的样子)。推荐按本文件。
