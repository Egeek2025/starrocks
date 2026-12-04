# 第 5a 批独立审计(提交 `cfdbe59aff5..dff61bc2e80` 加未提交的 §4 修复)

审计代理 2026-11-16,只读代码、不编译、不跑测试、不提交。基线 `19dcb0cfb24`,5a 之前 `cfdbe59aff5`。

**总结**:5 个重点都**没有发现代码缺陷**,不需要改实现。改动只有一处测试补强:在新测试 `SparkConditionalGateTest` 里加了一条用例，把"哪些子节点能打开门控"锁住(§1.4)。另有 4 条边界需要人知道(§6),都不是本批引入的问题。

## 1. 未提交的 §4 修复(门控在 prepare 时算一次):没问题

### 1.1 各种情况下门控是否正确

门控 G 只读子节点的 `may_raise_error()`。这个值用 `call_once` 缓存(`expr.cpp:665-667`),一旦算出就不再变。所以只要子节点指针在 `set()` 之后不再换，结果就和原来每个 chunk 现算一样。逐项核对:

| 情况 | 代码证据 | 结论 |
|---|---|---|
| JIT 建树时替换 | `create_tree_from_thrift_with_jit`(expr.cpp:265-289)在 prepare 之前 | 不影响 |
| JIT 在 prepare 之后替换 | `ExprContext::rewrite_jit_expr`(expr_context.cpp:218-236,只有 `olap_scan_context.cpp:32` 调用)用 `replace_compilable_exprs` 把子节点换成 `JITExpr` | 被换掉的子树满足 `should_compile()`,其中有 `!may_raise_error()`(expr.cpp:902)。`compute_may_raise_error` 向下递归，所以子树里全是 false,换上的 `JITExpr` 也是 false。G 前后都是 false,不变 |
| JIT 编译失败回退 | `JITExpr::prepare`(jit_expr.cpp:51-62)把 `_expr` 放回子节点并重新 prepare;`rewrite_jit_expr` 路径上的失败会走 `_expr->evaluate_checked`,原子树里的节点之前已经 prepare 过 | 门控已写入，或者第二次 `set()` 写入同一个值 |
| lambda 抽取 | `lambda_function.cpp:103` 把子节点换成 `ColumnRef`;`ArrayMapExpr::prepare`(array_map_expr.cpp:44-74)和 `ArraySortLambdaExpr` 都是先抽取、再 `lambda_expr->prepare()` | lambda 体里的条件节点 prepare 时看到的已经是换过的子节点 |
| 表达式克隆 | `Expr::copy`(expr.cpp:739-746)先 `clone()`,再追加新的子节点;`ConditionalGate` 的拷贝构造回到未知 | 复制品 prepare 时写入;没走 prepare 的在第一个 chunk 用 `resolve()` 现算 |
| prepare 调用多次 | 每次都是 `set(G)`,G 只读缓存 | 写入同一个值 |
| 没走 prepare 就 evaluate | 未知时 `maybe_open()` 为 true,进 `_evaluate_spark`,`chunk != nullptr` 时 `resolve()` 现算并保存 | 和原来 `chunk != nullptr && G` 逐项相同;`chunk == nullptr` 时不 resolve,状态保持未知，下次再判 |
| 子节点 prepare 失败 | `RETURN_IF_ERROR(Expr::prepare)` 提前返回，没有执行 `set()` | 保持未知，由 `resolve()` 兜底 |
| `ExprContext::clone` 共用 `_root`、多线程 | 状态是 `std::atomic<int8_t>`,用 relaxed 访问;并发 `resolve()` 写入的是同一个值 | 没有数据竞争 |
| 其他运行期换子节点的地方 | `grep` 了 be/src 里所有对 `_children[i] =`、`clear_children`、`_children.clear()` 的写入：只有 lambda 抽取和 `JITExpr` 自己的子节点;`DictOptimizeParser::rewrite_expr`(global_dict/parser.cpp:406)改的是 `DictMappingExpr` 的内部，父节点的子节点指针不变 | 不影响 |

### 1.2 Spark ANSI 下选择惰性的条件没变

和 5a 之前(`cfdbe59aff5`)的每个 chunk 现算的门控逐个对照:

- CASE:`children_may_raise(*this, 0)`,和原来的 `for (child : _children) might_raise |= …` 相同;
- COALESCE:`children_may_raise(*this, 1)`,和原来从 `i = 1` 开始的循环相同;
- AND、OR、IFNULL:`right_child_may_raise`,就是原来的 `_children[1]->may_raise_error()`,只多了 `size() > 1` 的检查;
- IF:`if_branches_may_raise`,就是原来的 `[1] || [2]`,只多了 `size() > 2` 的检查。

门控成立以后,`spark_hooks::evaluate_*` 的实参和原来逐字相同。`evaluate_eager_or_lazy` 收到 `may_raise = true`,`selective_eval.h` 没有改。

### 1.3 `ALWAYS_NOINLINE _evaluate_spark` 与嵌套深度、计数器

- `ALWAYS_NOINLINE` 在 `common/compiler_util.h:62`,`spark_dialect_hooks.h` 已 include。
- `_evaluate_spark` 只有门控判断和钩子调用，不碰 `spark_error_suppression_depth`。嵌套时，外层在急切尝试里打开 `FunctionContextErrorSuppression`;内层节点各有自己的门控，门控和 chunk 无关，所以在子 chunk 上取到的值不变;深度大于 0 时内层只做一次 eager(selective_eval.h:111-119),这些都和原来相同。
- 计数器只在 `evaluate_eager_or_lazy` 里加，原生节点门控关闭时不进钩子，计数为 0,和原来相同。

### 1.4 新测试能不能锁住这些行为

原有 4 条用例能锁住"原生节点每个 chunk 不再询问子节点"和"Spark 侧仍然先急后惰"。用 audit-b5a-hooks.md §4.5 的 5 种撤改方法都能让它们变红，方法有效。

**缺口**:没有一条用例检查"哪些子节点能打开门控"。如果有人把 AND 的门控改成 `children_may_raise(*this, 0)`(左子节点报错也走惰性),4 条用例都还是绿的。

**补的用例**(已写进工作树):

- `be/test/exprs/spark_conditional_gate_test.cpp`:`GateCase` 加字段 `non_gate_child`。AND、OR、IFNULL、IF、COALESCE 填 0,两种 CASE 填 -1(CASE 的任一子节点都打开门控)。IF 的条件探针从固定的 `false` 改成 `raising == 0`;其他用例传入的 `raising` 是 -1、1、2,所以行为不变。
- 新用例 `SparkConditionalGateTest.preparedNodeOpensOnTheFormerGateChildrenOnly`:让 `non_gate_child`(CASE 用 0)报错，prepare 之后求值 3 个 chunk。期望的 eager 计数:AND、OR、IFNULL、IF、COALESCE 为 0,两种 CASE 为 3;lazy fallback 计数一律为 0。

这条用例在现有代码上是绿的，属于特征用例。取红方法(每项单独做，贴出红的输出后恢复，再用 `git diff` 确认没有残留):

1. `compound_predicate.cpp` 里 AND 的 `prepare()` 改成 `_spark_gate.set(spark_hooks::children_may_raise(*this, 0));`。预期 AND 的 eager 计数为 3,不是 0。
2. `condition_expr.cpp` 里 COALESCE 的 `prepare()` 改成 `children_may_raise(*this, 0)`。预期 COALESCE 的 eager 计数为 3。
3. `case_expr.cpp` 里 CASE 的 `prepare()` 改成 `children_may_raise(*this, 1)`。预期两种 CASE 的 eager 计数为 0,不是 3。

做第 1、2 项时，要把同一节点 `_evaluate_spark` 里 `resolve()` 的 lambda 也一起改，否则不 prepare 的路径不一致;不过这条用例只走 prepare 路径，只改 `set()` 也会变红。

## 2. 提交 `3e2e180e8ee`(BE 钩子):没问题

- **原生方言和基线逐行等价**:`git diff 19dcb0cfb24 -- be/src/exprs/{case_expr,compound_predicate,condition_expr}.cpp`(含工作树)只有三类改动：一行 include、`evaluate_checked` 改名成 `_evaluate_eager`(函数体不动)、新增的 `prepare`/`evaluate_checked`/`_evaluate_spark`/`_spark_gate`。原生方言下门控在 prepare 时就关闭，走的是 `_evaluate_eager`,也就是基线的函数体。
- **原生方言下门控不会打开**:`may_raise_error()` 只会因为以下几种情况为真：函数名在 `kSparkEvalModeRaisingFunctions` 或 `kSparkAlwaysRaisingFunctions` 里(spark_errors.h:165-210,全部以 `spark_` 开头);`ArrayElementExpr` 的 kind 是 1、3、4、5(原生 kind 为 0)。`may_raise_error` 只有 `array_element_expr.cpp:39` 一处覆写，原生不会碰到。
- **先急后惰的嵌套语义不变**:5a 之前写的是 `evaluate_eager_or_lazy(this, gate, eager, lazy)`,现在门控成立时写的是 `evaluate_eager_or_lazy(node, true, eager, lazy)`,不成立时直接走 eager,和 `may_raise == false` 的第一行相同。惰性函数体的搬家抽查了 AND(`lazy_and`)、COALESCE(`lazy_coalesce`,`diff -w` 只有 `_children` 改成 `children`、`this` 改成 `node` 这类机械替换)和 CASE 的分派(`lazy_case` 按 `has_case_expr` 选择)。
- **B3b(array_agg)**:`array_agg.h` 的 `if constexpr (SkipNull)` 已经包上。原生实例(`SkipNull = false`、`IsSet = false`)和基线相比还剩这些差异：一个只在 debug 生效的 `DCHECK`(`==` 放宽为 `>=`);`num_state_columns = min(...)`,原生下就等于参数个数;`Buffer<bool>` 改成 `Buffer<uint8_t>`,取值相同;`floating_set_mode<false>` 编译期返回 `applies = false`。这几处都不是 5a 引入的，结果和基线相同。原生 SQL 核对已经做过(progress-b5a.md 09:58,新旧 BE 逐行一致)。

## 3. 提交 `8b5669f230f`(解法 A):没问题

- **重组规则和 D3 宽松一致**:`SparkConjunctGrouping.regroup`(SparkConjunctGrouping.java:144-171)只 `clone()` 第一个报错项之前的项，不看是否可空;AND 链从 `c0` 一直合到 `c_last`,左结合;`c_last` 之后的项保持独立。`last <= 0` 时原样返回同一个列表。和 batch5a-isolation.md §3.3 的规则 1-5 以及 §9 D3 逐条相同。
- **不会把守卫复制到报错项之后**:复制循环是 `i < first`,报错项之间的非报错项只放在 AND 里。前置副本只会提前去掉守卫为 FALSE 或 NULL 的行。FALSE 的行，在 AND 里本来也不会算到报错项;NULL 的行就是 D3 接受的宽松偏差。尾部项另说，见 §6 第 1 条。
- **共享节点和共享列表的去重**:`visitedNodes` 按对象身份去重，处理 `ExchangeNode` 把输入片段的根当作子节点、从而被走到两次的情况;`visitedLists` 处理同一个列表对象被两次就地重写的情况(就地 `clear()`+`addAll()` 不改变列表身份)。两个列表里放的是同一批 Expr 对象也没关系：两个 AND 引用同一批原对象，`toThrift` 只读。测试 `testSharedFragmentNodeKeepsASingleGuardCopy` 锁住了这一点。
- **HDFS 系 `nonPartitionConjuncts` 的覆盖**:用 `grep setNonPartitionConjunctsToThrift` 查，实际调用它的只有 Hdfs、Hudi、File、Kudu、Paimon 五种节点，实现里列的正好是这五种。`DeltaLakeScanNode`、`OdpsScanNode`、`IcebergScanNode`、`IcebergMetadataScanNode` 虽然有 `getScanNodePredicates()`,但 `toThrift` 发给 BE 的是节点合取项，已经重组。小瑕疵:DeltaLake 的 EXPLAIN(DeltaLakeScanNode.java:164-166)打印的 `NON-PARTITION PREDICATES` 是没重组的列表，只影响显示，不影响执行。
- **原生方言和 LEGACY 下计划不变**:`containsRaisingFunction(Expr)` 只对两类表达式为真：`spark_*` 函数(并且是 ANSI 模式或总会报错的那组);`sparkArrayAccess` 为 1、3、4、5 的数组访问。原生解析器不会生成这些，`regroup` 返回原列表，不写入;`neverRaises` 遇到不以 `spark_` 开头的名字第一步就返回。例外:Spark LEGACY 下的 `element_at`(kind 4,下标为 0 时报 INVALID_INDEX_OF_ZERO)会被重组。这是有意的，因为它在 LEGACY 下也会报错;测试 13 用的是除法，不涉及它。FE 的 kind 常量(CollectionElementExpr.java:45-51)和 BE 的 `array_access_may_raise`(1、3、4、5)一致。
- **钩子位置**:`PlanFragmentBuilder` 相对基线只多了 import 和 `createPhysicalPlan` 里的一行，位置在 `setPlanCount` 之后、`finalizeFragments` 之前;OLAP 专用的拆分已经删掉。

## 4. 提交 `104656babc1`、`2507953ccfb`(FE):没问题

- **`parseInternal`**:`git diff -U0 19dcb0cfb24 HEAD` 查了 23 个调用点(22 处，加上 `SimpleExecutor.java:251`)所在的全部文件，改动行都只是把 `parse(` 换成 `parseInternal(`,实参不变，多行调用的后续行也没变。这些文件里唯一的其他改动是 `ConnectContext` 的 `metadataNameCaseInsensitive` 字段，它是之前批次的 Spark 改动，和本项无关。`parseInternal`(SqlParser.java:102-107)只在 Spark 会话下改走 `parseWithStarRocksDialect`,其他会话(包括 Trino)直接调用 `parse`,和基线相同;`sessionVariable` 为 null 时和基线一样在 `parse` 里出 NPE。
- **F18b 只对 Spark 生效**:QueryAnalyzer.java:831-832 是 `getQueryPeriodString() != null || SparkTemporalClause.isSparkPeriod(...)`;`isSparkPeriod`(SparkTemporalClause.java:96-99)要求会话方言是 spark。Trino 和默认方言回到基线判定。注意:F18a 的 `checkNoTemporalClauseOnNonTableRelation` 仍然对所有方言生效(CTE、View、ConnectorView 上的 period 对象)。这是 §9 D1 定下的保留，不是缺陷。
- **HiveView 的 F3 修正保留**:`rollback` 调用 `parseOneWithStarRocksDialect`,不再 `setSqlDialect("starrocks")`(HiveView.java:52-58)。`ConnectorView.doGetQueryStatement` 用 `parseInternal`:Trino 视图先由 `HiveView.doGetQueryStatement` 把方言设成 trino,所以走的仍是 `parse`;Spark 会话里的视图文本按 StarRocks 解析，和 5a 之前的 F2 行为相同。
- **`beforeVisit`/`afterVisit` 的门控**:唯一入口在 ExpressionAnalyzer.java:455,条件是 `isSparkExpr`,三个条件分别是 `dialectContext`、`SlotRef.sparkFallback`、`zeroBasedSubscript`。用 `grep` 查了 `setDialectContext`、`setSparkSemantics`、`setSparkFallback`、`setZeroBasedSubscript` 在 spark 包外面的调用：只有 `FunctionCallExpr` 拷贝构造里的 `setDialectContext(e.getDialectContext())`,也就是照原样复制，没有其他赋值。原生和 Trino 解析器不会设置这些标记，所以永远进不了钩子体。

## 5. `run.py` 改动：合理，建议单独作为 `[Tool]` 提交

- **作用范围**:`normalize_error` 只用在白名单漂移比较里(`parse_expected`,run.py:1093;`side_outcome`,run.py:1188),记录下来的期望值和本次结果两边都会归一化。差异判定 `compare_probe`(run.py:1002-1026)比较的是 `error_class`,不读归一化后的文本，所以这个改动不影响哪些探针算作差异。
- **会不会掩盖差异**:`BE:\d+` 只替换数字部分，周围的消息文字原样保留;`\([^()]*? executor driver\)` 只替换括号里的主机名，而且不跨括号。两边错误类相同、BE 侧消息不同时，归一化之后文本仍然不同，白名单照样报漂移。不会掩盖。
- **样本是真实的**:`allowlist.csv:49-53` 里有 `... Illegal pattern character 'O': BE:10128`;`results/` 里的 Spark 输出有 `Lost task 0.0 in stage 33.0 (TID 41) (<主机> executor driver): ...`,一共 56 处。
- **建议**:
  - 和隔离重构无关，应单独作为一个 `[Tool]` 提交，比如 `[Tool] Normalize the backend id and the executor host in the diff harness errors`;
  - 同时在 `test_allowlist.py` 里补一条 `normalize_error` 用例，用上面两段抓到的原文做样本，断言两种 id 或主机不同的文本归一化后相等、消息正文不同的文本归一化后仍然不等;
  - 本次没有改 `run.py` 和它的测试，这条测试由实施者在 Tool 提交里补。

## 6. 需要人决定或知道的事

1. **尾部合取项可能吞掉报错**(规则 4,不是本批引入的):`c_last` 之后的非报错项保持独立，也能下推到存储层或远端。如果优化器把它排在报错项后面，它可能在 AND 求值之前就去掉某一行，而按优化器顺序这一行本来会先报错。这和 §3.3 里"守卫不能排在报错项之后复制"的理由属于同一类，只是按规则 4 没有处理。规格 §6 不承诺跨算子的求值顺序，§3.6 第 2 条也已经记了"顺序由优化器决定"。推荐：照现状，在 5b 的 docs/en 边界里和 §3.6 第 1 条写在一起。
2. **Hive 分区列上的报错项**(范围外):`classifyConjuncts`(OptExternalPartitionPruner.java:415-426)把只引用分区列的报错项归为分区合取项。剪不掉的进 `noEvalPartitionConjuncts`,作为 `partition_conjuncts` 发给 BE,这条路径不重组。例如 `where x <> 0 and 10 div p > 1`(p 是分区列)会在 p = 0 的分区上报错，即使 `x <> 0` 会去掉这个分区的所有行。Spark 的分区裁剪本身也会在分区值上求值这类谓词，所以和 Spark 是否一致需要实测。推荐：登记为 phase2-later,不在 5a 处理。
3. **DeltaLake 的 EXPLAIN 显示**(§3):`NON-PARTITION PREDICATES` 显示的是没重组的列表。推荐不改。如果 harness 或用户要看 EXPLAIN,可以在 `nonPartitionPredicates()` 里加上 DeltaLake 分支，只影响显示。
4. **`run.py` 的提交方式**(§5):推荐单独一个 `[Tool]` 提交并补测试。

## 7. 给实施者的命令

在 hpdev 同步之后执行(新测试文件改过，记得照 N17 用 `--no-times` 同步，或者 `touch` 一下)。

BE 单测(`SparkConditionalGateTest` 现在是 **5/5**):

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
BUILD_TYPE=Release ./run-be-ut.sh -j 32 \
  --gtest_filter="Spark*:SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:NgramBloomFilterNotPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*:MathFunctions*:StringFunctions*:AggregateTest*:RegexpSplit*" \
  2>&1 | tee /tmp/b5a-review-be.log
cd be/ut_build_Release/test
./starrocks_test --gtest_filter="SparkConditionalGateTest*" 2>&1 | tee /tmp/b5a-review-gate.log
./starrocks_test --gtest_filter="SparkConditionalGateTest*:SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*" \
  --gtest_repeat=20 --gtest_shuffle 2>&1 | tee /tmp/b5a-review-repeat.log
```

取红：按 §1.4 的 3 项各做一次，只跑 `--gtest_filter="SparkConditionalGateTest.preparedNodeOpensOnTheFormerGateChildrenOnly"`,贴出红的输出后恢复;audit-b5a-hooks.md §4.5 的 5 项照旧做。

本批的 FE 和 harness 没有改，不用重跑。`run.py` 单独提交前跑:

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/tools/spark-compat/diff
python3 -m unittest test_allowlist -v
```

核对改动范围:

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
git diff dff61bc2e80 -- be/src     # 只有 case_expr.cpp、compound_predicate.cpp、condition_expr.cpp、spark_dialect_hooks.h
git status --short be/test         # CMakeLists.txt 加 1 行，新文件 spark_conditional_gate_test.cpp
```
