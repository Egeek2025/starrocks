# 第 5a 批审计:钩子(审计代理)

审计代理 2026-11-15 按 HEAD `cfdbe59aff5` 写(上游基线 `19dcb0cfb24`)。施工说明见 `batch5a-isolation.md`,本文件是它 §6 顺序第 1 条"契约先行"的交付，写完以后 WP2、WP3 照此落地。行号都是 HEAD 上的行号。

本次在工作树里只新建或修改了下面三处，没有动其他文件，没有编译:

| 文件 | 状态 |
|---|---|
| `be/src/exprs/spark_dialect_hooks.h` | 新建。签名定稿;模板体已写好(转调 `evaluate_eager_or_lazy`);非模板函数只有声明，定义在 WP2 放进 `spark_dialect_hooks.cpp`、`spark_lazy_eval.cpp`、`spark_array_access.cpp`。目前没有任何文件 include 它 |
| `fe/fe-core/.../connector/parser/spark/SparkDialectHooks.java` | 新建。签名定稿;`rewriteFunctionCall`、`resolvePinned` 依赖 WP1 搬出的代码，先抛 `UnsupportedOperationException`(WP3 补);`groupRaisingConjuncts` 只有门控(WP4 补);其余方法体已按 HEAD 逻辑写完。没有任何调用点 |
| `fe/fe-core/.../sql/parser/SqlParser.java` | 只加了 `parseInternal` 一个方法(D2) |

## 1. 契约

### 1.1 和施工说明不同的地方(审计代理改名或改法，实施者照这里做)

| # | 施工说明 | 本契约 | 理由 |
|---|---|---|---|
| R1 | `SparkAnalysisBridge` 单独一个接口,`extends SparkFunctionRewriter.Context` | 嵌套接口 `SparkDialectHooks.Bridge`,不继承 `Context`,用默认方法 `rewriteContext(SparkSemantics)` 造 `Context` | 这一步只许新建两个文件;`Context.semantics()` 是被改写节点自己的快照，一个 bridge 要服务多个节点，不能把 semantics 绑在 bridge 上 |
| R2 | F13c(`sparkFallback`、`rewriteAfterAnalyze`、`rewriteSparkStructSubscript`)在 WP1 由实施者搬进 `SparkExpressionAnalysis` | **WP1 不搬 F13c**。它们已经写进 `SparkDialectHooks.beforeVisit/afterVisit/rewriteStructSubscript`;WP3 接线时由审计代理从 `ExpressionAnalyzer` 删掉 | 这三段正是 F13b 两个钩子的函数体，分两处放会重复，而且 `sparkFallback` 要回调实例方法 `bottomUpAnalyze`,搬成 static 需要先有 bridge |
| R3 | F2 用 `SparkDialectHooks.parseViewDefinition(text, sv)` | F2 改为 `SqlParser.parseInternal(inlineViewDef, sessionVariable).get(0)`,`parseViewDefinition` 取消 | HEAD 的 `ConnectorView.parseDefinition`(65-76 行)就是"Spark 用 StarRocks,其余 `parse`",和 D2 的语义逐字相同;方法体恢复成基线那一行，只把 `parse` 换成 `parseInternal` |
| R4 | `analyzeCollectionElement(node, scope, Consumer<ArithmeticExpr>)`,返回 boolean | 门控 `isSparkCollectionElement(node)` 放在调用点;`analyzeCollectionElement(node, bridge)` 返回 void | 带捕获的 lambda 每调用一次就分配一个对象;门控放在调用点，原生节点既不分配 lambda,也不分配 bridge |
| R5 | `beforeVisit/afterVisit` 内部自己判门控 | 门控 `isSparkExpr(expr)` 放在调用点，钩子只在门控成立时调用 | 同 R4,bridge 只在 Spark 节点上构造 |
| R6 | `rewriteFunctionCall(node, bridge)` | `rewriteFunctionCall(node, fnName, bridge)`,`checkAligned` 也收进去 | `checkAligned` 用的是 `visitFunctionCall` 第 1637 行的局部变量 `fnName`;HEAD 里 1724-1735 之间没有别的语句，收进去顺序不变 |

WP1 里实施者要用下面这些名字(WP3 的钩子体按这些名字转调，改名请回报):
- F13f:`analyzeSparkFunctionArguments` 搬成 `SparkExpressionAnalysis.analyzeFunctionArguments(FunctionCallExpr)`;
- F15d:`FunctionAnalyzer.getPinnedSparkFunction`、`bindPinnedSparkDecimalArgs` 搬成 `SparkFunctionResolution.getPinnedFunction(String, Type[], Type)`、`bindPinnedDecimalArgs(Function, Type[])`。

### 1.2 BE 总入口 `be/src/exprs/spark_dialect_hooks.h`

命名空间 `starrocks::spark_hooks`。

| 项 | 签名 | 调用点(HEAD 文件:行) | 输入 → 输出 | 原生零开销 |
|---|---|---|---|---|
| B12b | `bool compute_may_raise_error(const Expr& expr)` | `expr.cpp:685-718`,`Expr::compute_may_raise_error()` 函数体改成 `return spark_hooks::compute_may_raise_error(*this);` | 节点 → 子树里有没有可能报错的 Spark 函数。只用 `children()`、`fn()`、`type()`、`is_literal()` 这些公开访问器 | 每个节点只在 prepare 时由 `call_once` 算一次(`expr.cpp:538、665-668`,c 类，保留)。原生函数名不在 Spark 名单里，结果恒为 false。`subtree_is_nondeterministic` 留在 expr.cpp(按施工说明的倾向) |
| B7b | `inline bool array_access_may_raise(int8_t kind)` | `array_element_expr.cpp:42-48` 改成一行 `return spark_hooks::array_access_may_raise(_spark_array_access) \|\| Expr::may_raise_error();` | kind → 是否是会报错的 Spark 访问(1/3/4/5) | inline,一次 int8 比较;原生 kind 为 0,接着就是基类的缓存值，和 HEAD 相同 |
| B7c | `StatusOr<ColumnPtr> evaluate_array_element(int8_t kind, const ColumnPtr& arg0, const ColumnPtr& arg1, size_t num_rows)` | `array_element_expr.cpp:50-231`:正文恢复成基线(`19dcb0cfb24` 的 36-131 行)原样，在基线的 `if (_check_is_out_of_bounds) {` 之前插 3 行 `if (_spark_array_access != 0) { return spark_hooks::evaluate_array_element(_spark_array_access, arg0, arg1, num_rows); }` | 已展开常量的数组列和下标列 → 可空的元素列，或 Spark 错误。HEAD 72-75 行的 `null_flags`/`selection` 分配和 162-231 行的 Spark 分支，以及基线末尾的拼装(null 合并、`append_selective`)复制一份到 `spark_array_access.cpp` | 每个 chunk 一次 int8 比较，不进逐行循环;原生 kind 为 0,之后的代码和基线逐字相同 |
| B9 AND | `template <class Eager> StatusOr<ColumnPtr> evaluate_and(const Expr* node, ExprContext*, Chunk*, Eager&& eager)` | `compound_predicate.cpp:146-151` | 节点、上下文、chunk、急切求值的 lambda → 先急后惰的结果 | 见下面的通用写法 |
| B9 OR | `evaluate_or(...)`,签名同上 | `compound_predicate.cpp:256-261` | 同上 | 同上 |
| B10 IFNULL | `evaluate_ifnull(...)` | `condition_expr.cpp:108-114` | 同上 | 同上 |
| B10 IF | `evaluate_if(...)` | `condition_expr.cpp:305-311` | 同上 | 同上 |
| B10 COALESCE | `evaluate_coalesce(...)` | `condition_expr.cpp:537-549` | 同上 | 同上 |
| B8 CASE | `template <class Eager> evaluate_case(const Expr*, ExprContext*, Chunk*, bool has_case_expr, bool has_else_expr, Eager&&)` | `case_expr.cpp:307-323` | 另带 `_has_case_expr/_has_else_expr`;eager 按 `_has_case_expr` 传 `evaluate_case` 或 `evaluate_no_case` | 同上 |
| B8-B10 惰性体 | `lazy_and/lazy_or/lazy_ifnull/lazy_if/lazy_coalesce(const Expr*, ExprContext*, Chunk*)`、`lazy_case(..., bool has_case_expr, bool has_else_expr)`,非模板 | 由上面的模板调用，定义在 `spark_lazy_eval.cpp` | HEAD 各类的 `_evaluate_lazy*`(IFNULL、IF 连同 `_evaluate_lazy_from_context`)、`evaluate_case_lazy`、`evaluate_no_case_lazy`、`_assemble_lazy`,以及文件内的 `collect_*_rows`、`combine_*`、`evaluate_condition_branch`、`evaluate_case_branch` | 原生不调用。已核对：这些惰性体都不依赖 `LogicalType` 模板参数(结果列都用 `ColumnHelper::create_column(this->type(), ...)` 建)，所以一份非模板定义就能服务所有实例化 |
| B13 | 不新增，沿用 `spark_suppress_function_context_error()`(`spark_error_suppression.h:40`) | `function_context.cpp:154` | — | 只在 `set_error` 时执行，读一个 thread_local 深度 |
| B3b | 不新增钩子 | `agg/array_agg.h:656-664` 外面包一层 `if constexpr (SkipNull)` | — | 编译期消掉;原生实例化(`SkipNull=false`)的 `get_values` 和基线相同 |
| B5 | 不是钩子 | `aggregate_resolver.hpp:194-213` 只留声明，加 `void register_spark();` | — | 只在启动注册时执行 |

条件表达式的通用写法(以 AND 为例，其余五个同形，门控沿用 HEAD 各自的写法):

```cpp
StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* ptr) override {
    if (ptr != nullptr && _children[1]->may_raise_error()) {   // Spark ANSI, see exprs/spark_dialect_hooks.h
        return spark_hooks::evaluate_and(this, context, ptr, [&] { return _evaluate_eager(context, ptr); });
    }
    return _evaluate_eager(context, ptr);
}
```

- 门控：AND、OR、IFNULL 看 `_children[1]`;IF 看 `_children[1] || _children[2]`;COALESCE 看 `i >= 1` 的子节点(循环);CASE 看全部子节点(循环)。都要求 `ptr`/`chunk` 不为空。
- 等价论证：模板体就是 HEAD 的 `evaluate_eager_or_lazy(node, true, eager, lazy)`。HEAD 在门控不成立时走 `evaluate_eager_or_lazy(node, false, ...)` 的第一行 `return eager();`,所以把门控提到调用点以后，两个分支的执行结果都和 HEAD 相同。嵌套深度、`spark_conditional_*` 计数器、非确定和无 slot 的提前退出都在 `evaluate_eager_or_lazy` 里，没有变化。
- 原生零开销：每个 chunk 一次虚调用 `may_raise_error()`。它返回的是 prepare 时缓存的值,`call_once` 的快路径是一次 acquire load;原生恒为 false。门控不成立时执行的 `_evaluate_eager` 就是基线 `evaluate_checked` 的正文。逐行循环一行没改。
- `_evaluate_eager` 留在原生类里(c 性质),是从基线正文原样抽出来的。

### 1.3 FE 总入口 `connector/parser/spark/SparkDialectHooks.java`

全部是 `public static`。下表的"调用点"是 WP3 接线后原生文件里留下的写法。

| 项 | 签名 | 调用点(HEAD 文件:行) | 输入 → 输出 | 原生零开销 |
|---|---|---|---|---|
| F13k | `interface Bridge { ConnectContext session(); Scope scope(); void analyze(Expr); void analyzeTree(Expr); Expr analyzeBottomUp(Expr); default SparkFunctionRewriter.Context rewriteContext(SparkSemantics) }` | Visitor 里 `sparkRewriteContext`(`ExpressionAnalyzer:1790-1813`)换成工厂 `SparkDialectHooks.Bridge sparkBridge(Scope scope, UnaryOperator<Expr> bottomUp)`;`analyzeTree`(1817-1825)留在 Visitor,由 bridge 转调 | `rewriteContext` 逐字等价于 HEAD 的 `sparkRewriteContext`(`copyOf` = clone + analyzeTree) | 只在下面各门控成立后构造 |
| F13b 门控 | `boolean isSparkExpr(Expr)` | `ExpressionAnalyzer:457-492` 整段改为下面的写法 | `dialectContext != null`,或 SlotRef 带 fallback,或 CollectionElementExpr 带 zeroBased | 一次字段读加两次 instanceof,只在分析期 |
| F13b 前 | `Expr beforeVisit(Expr, Scope, Bridge)`,null 表示照常 visit | 同上 | SlotRef fallback(HEAD 457-460)、日期算术(461-470)、Spark CAST(471-479) → 已分析的替换节点 | 门控不成立时不调用 |
| F13b 后 | `Expr afterVisit(Expr, Scope, Bridge)`,返回 expr 表示不替换 | 同上 | IN 改写(480-491)、`rewriteAfterAnalyze`(492、516-527)、struct['field'](534-545) → 替换节点或原节点 | 同上 |
| F13e 门控 | `boolean isSparkCollectionElement(CollectionElementExpr)` | `ExpressionAnalyzer:721-816` 开头 3 行 | zeroBased、elementAt、elementAtTry、elt 任一为真，或 kind != 0 | 5 次字段读 |
| F13e | `void analyzeCollectionElement(CollectionElementExpr, Bridge)` | 同上;门控成立时调用后 `return null;`,否则走恢复成基线(`19dcb0cfb24` 612-658 行)的原生正文 | HEAD 的整段 Spark 版正文;`visitArithmeticExpr(subscript, scope)` 换成 `bridge.analyze(subscript)`,经 `accept` 分派到同一个虚方法 | 原生不构造 bridge |
| F13g | `void analyzeLike(LikePredicate, Bridge)` | `ExpressionAnalyzer:1536-1542`,改为 `if (node.getDialectContext() != null) { SparkDialectHooks.analyzeLike(node, sparkBridge(scope, null)); }` | 两个操作数隐式转 STRING | 一次字段读 |
| F13j 改写 | `boolean rewriteFunctionCall(FunctionCallExpr, String fnName, Bridge)`,true 表示调用方要 `return visitFunctionCall(node, scope);` | `ExpressionAnalyzer:1717-1735` 改为 `if (node.isSparkDialect() && SparkDialectHooks.rewriteFunctionCall(node, fnName, sparkBridge(scope, null))) { return visitFunctionCall(node, scope); }` | 参数分析 → `rewriteInPlace` → `checkAligned` | 一次字段读(`isSparkDialect` 就是 `dialectContext instanceof SparkSemantics`) |
| F13j 钉住 | `Function resolvePinned(FunctionCallExpr, String fnName, Type[] argumentTypes)`,前提是已钉住返回类型;返回 null 时由调用方照常报 "No matching function" | `ExpressionAnalyzer:1743-1757` 改为 `Function fn = node.getSparkPinnedReturnType() != null ? SparkDialectHooks.resolvePinned(node, fnName, argumentTypes) : FunctionAnalyzer.getAnalyzedFunction(session, node, argumentTypes);` | — | 一次字段读。**不能**写成"resolvePinned 返回 null 就退回普通解析":钉住但没解析到时 HEAD 报错，退回会改变语义 |
| F13j 报错 | `String unresolvedMessage(FunctionCallExpr, String)` | `ExpressionAnalyzer:1763-1768` 改为一行 `msg = SparkDialectHooks.unresolvedMessage(node, msg);` | 加 `[UNRESOLVED_ROUTINE] ` 前缀 | 只在报错路径上执行 |
| F13k | `boolean isCollectSetWithDedupNan(String, int, FunctionCallExpr)` | 原 Visitor 1783-1786 删掉;2051 行改调它(F13l 的 `SparkAggregateAnalysis.checkCollect` 内部也调它，不要再复制一份) | — | 第一个比较 `fnName.equals(SPARK_COLLECT_SET)` 对原生函数名就是 false |
| F13m | `String decorateMessage(FunctionCallExpr, String)` | `ExpressionAnalyzer:2088-2095` 改为 `throw new SemanticException(SparkDialectHooks.decorateMessage(node, "named_struct ... input"), node.getPos());` | 追加 AMBIGUOUS_REFERENCE_TO_FIELDS 说明 | 只在报错路径上执行 |
| F13n | `void beforeAnalytic(AnalyticExpr)` | `ExpressionAnalyzer:2303-2312` 改为一行 | `fn == null` 并且是 Spark 节点时 `syncWithChildren()` | 一次字段读加 `dialectContext` 判断，不调用 `syncWithChildren`,所以原生的 visit 顺序和基线(1583-1585 行)相同 |
| F18e | `List<Expr> pivotArguments(FunctionCallExpr original, Expr measure)` | `QueryAnalyzer:1815-1823` 改为 `new FunctionCallExpr(originalCall.getFnName().toString(), SparkDialectHooks.pivotArguments(originalCall, caseWhen))` | 原生返回 `[caseWhen]`,和基线(1784-1785 行)的 `Lists.newArrayList(caseWhen)` 相同 | 分析期,PIVOT 每个聚合一次 |
| F45 | `void groupRaisingConjuncts(ExecPlan)` | `PlanFragmentBuilder:289-292`,在 `execPlan.setPlanCount(...)` 之后、`return finalizeFragments(...)` 之前插一行 | 就地重组各节点的合取项(WP4) | 先判 `context != null && SparkRaisingFunctions.skipConditionalReuse(sv)`(一次字符串比较),原生直接返回 |

`bottomUpAnalyze`(F13b)接线后的写法:

```java
for (... 子节点替换循环，F13a,保留 ...)
if (SparkDialectHooks.isSparkExpr(expression)) {   // Spark dialect, see connector/parser/spark/SparkDialectHooks
    SparkDialectHooks.Bridge spark = visitor.sparkBridge(scope, e -> bottomUpAnalyze(visitor, e, scope));
    Expr replaced = SparkDialectHooks.beforeVisit(expression, scope, spark);
    if (replaced != null) {
        return replaced;
    }
    visitor.visit(expression, scope);
    return SparkDialectHooks.afterVisit(expression, scope, spark);
}
visitor.visit(expression, scope);
return expression;
```

等价论证(F13b):
- `isSparkExpr` 为 false 时,HEAD 457-492 的每个条件都不成立：日期算术要求 `dialectContext != null`;CAST、IN、Spark 函数要求 `dialectContext instanceof SparkSemantics`;fallback 要求 `getSparkFallback() != null`;`rewriteSparkStructSubscript` 第一句要求 `isZeroBasedSubscript()`。所以 HEAD 实际执行的就是 `visitor.visit` 加 `return expression`,和上面的 else 路径相同。
- 已核对：原生和 Trino 都不会设置这三个字段。`setDialectContext` 在 fe-core 主代码里只出现在 `connector/parser/spark/**` 和 `FunctionCallExpr` 的 `setSparkSemantics` 及拷贝构造里;`setZeroBasedSubscript(true)` 只出现在 `SparkExprBuilder:762` 和 `SparkCollectionFunctions:210`。
- 门控成立时，钩子体和 HEAD 的语句逐条对应，顺序不变:IN 改写成功就返回，否则落到 `rewriteAfterAnalyze`;IN 既不是 CollectionElementExpr 也不是 FunctionCallExpr,所以 `afterVisit` 对 IN 直接返回 expr。
- 子节点替换循环(450-456,F13a)对原生没有作用，因为原生的 `bottomUpAnalyze` 恒返回传入的节点。

F13e 等价论证:
- 门控为 false,即全部 Spark 标志为假、kind 为 0 时，逐行看 HEAD 的正文:`setSparkElementAt(false)`、`setZeroBasedSubscript(false)`、`setSparkArrayAccess(NONE)` 都是把已经为假或 0 的字段再写一遍;`zeroBased` 为假，所以 +1 改写和"Spark 不支持 struct 整数下标"都不会执行;`structType` 局部变量取的值和基线内联写法相同。因此 HEAD 和基线逐行等价，恢复基线正文不改变原生行为。
- 重分析的情形也核对过。第一次分析以后,`get()` 的标志已被清零，再分析时走原生路径，和 HEAD 相同(HEAD 在全假标志下就是基线);`struct['field']` 保留 zeroBased,`element_at`/`elt`/`arr[i]` 保留 kind != 0,再分析时仍然进钩子，和 HEAD 相同。

### 1.4 由实施者落地的 (b) 项(签名照施工说明，入口是各自的 Spark 类)

这些钩子在原生文件里只占一两行，实现类由 WP1/WP3 的实施者新建，不进 `SparkDialectHooks`。原因是避免实施者去改审计代理写的文件(§6)。列在这里是为了让 (b) 项全部有着落。

| 项 | 入口 | 调用点(HEAD) | 原生零开销 |
|---|---|---|---|
| F1(D2) | `SqlParser.parseInternal(String, SessionVariable)`,见 1.5 | 22 处，见 1.5 | 一次字符串比较 |
| F2 | `SqlParser.parseInternal(...).get(0)`(R3) | `ConnectorView:70-75` | 同上 |
| F4b | `.addAll(SparkFunctionNames.NULL_ARG_NO_FOLD)` | `FunctionSet:833-834` | 类初始化时执行一次 |
| F8、F10、F17、F18c、F18f、F30、F37a | 已就位，保留 | 施工说明 §1.3 | — |
| F9 | `SparkCaseInsensitiveNames.resolveDb/resolveTable(context, catalog, name, lookup)` | `MetadataMgr:265-280、543-559` | 只在精确查找未命中之后执行 |
| F11 | `SparkCaseInsensitiveNames.bind(context, statement)` 返回的 Scope 收进别名的保存和恢复 | `Analyzer:202-217` | 原生返回空 Scope |
| F12c | `SparkDecimalFunctions.handles/normalizeArgTypes/rectifyAggReturnType/rectifyFunction` | `DecimalV3FunctionAnalyzer:130-153、316-329、428-433、528-531、610-724` | `fnName.startsWith("spark_")`;骨架见施工说明 §2.3,审计代理复核 |
| F13d | `SparkExpressionAnalysis.analyzeX(node)` | `ExpressionAnalyzer:628-631、660-663、1301-1303、1339-1341、1363-1365、1401-1404、2242-2245` | `SparkSemantics.of(node) != null` |
| F13l | `SparkAggregateAnalysis.checkCollect(fnName, node, start)`,内部调 `SparkDialectHooks.isCollectSetWithDedupNan` | `ExpressionAnalyzer:2048-2061` | 名字比较 |
| F15c | `SparkFunctionResolution.isCollect/rectifyCollect/rectifyCollectDistinct/rectifyPercentileApprox`(S4 的 A2,WP3 修订) | `FunctionAnalyzer:1375-1388、1399-1416` | 名字比较 |
| F16b | `SparkCaseInsensitiveNames.canonicalTargetRef(...)` | `InsertAnalyzer:898-901` | — |
| F19b | `SparkOutputNaming.selectItemName(item, originalExpr, fallbackSlot, name)` | `SelectAnalyzer:311-329` | — |
| F20 | `SparkConfMapper.normalizeSetValue(variable, resolvedExpression)` | `SetStmtAnalyzer:288-321` | 变量名比较，只在 SET 时执行 |
| F32a、F33b、F34、F42b | 保留分支，调用各自的 Spark 类 | 施工说明 §1.3 | 名字比较 |

### 1.5 D2:内部 SQL 的解析辅助方法

签名(已写进 `SqlParser.java`,位于 `parse(String, SessionVariable)` 之后，只加了这一个方法):

```java
public static List<StatementBase> parseInternal(String sql, SessionVariable sessionVariable) {
    if (sessionVariable.getSqlDialect().equalsIgnoreCase(SparkDialect.NAME)) {
        return parseWithStarRocksDialect(sql, sessionVariable);
    }
    return parse(sql, sessionVariable);
}
```

- 只给一个返回 List 的方法，不另加 `parseOneInternal`。取单条语句的调用点写 `parseInternal(...).get(0)`,和基线的 `parse(...).get(0)` 只差方法名，审查时一眼能对上。
- 调用点改法(实施者):HEAD 的 `parseWithStarRocksDialect(x, sv)` 改为 `parseInternal(x, sv)`;`parseOneWithStarRocksDialect(x, sv)` 改为 `parseInternal(x, sv).get(0)`。

基线 `19dcb0cfb24` 中 22 处原来的调用，全部是 `SqlParser.parse(sql, sv)` 或 `SqlParser.parse(sql, sv).get(0)`(用 `git diff -U0 19dcb0cfb24 HEAD` 逐处核对):

| 文件:行(HEAD) | 基线调用 | HEAD 调用 | 改为 |
|---|---|---|---|
| `alter/AlterJobMgr:419` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `backup/mv/MVRestoreUpdater:87-88` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `catalog/DictionaryMgr:663` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `connector/iceberg/IcebergRewriteDataJob:173` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `connector/iceberg/IcebergRewriteDataJob:175` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `http/rest/TableQueryPlanAction:230` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `load/DeleteMgr:336` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `qe/ConnectContext:1622` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `qe/SimpleExecutor:251` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `qe/StmtExecutor:3032` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `scheduler/mv/MVRefreshProcessor:493` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `scheduler/mv/MVRefreshSchemaChecker:147` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `sql/analyzer/MaterializedViewAnalyzer:452-453` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `sql/analyzer/mv/IvmRefreshDefinition:48` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `sql/analyzer/mv/IvmRefreshDefinition:93-94` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `sql/ast/CreateRoutineLoadStmt:477` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `sql/common/SqlWithIdUtils:110` | `parse(...).get(0)` | `parseOneWithStarRocksDialect` | `parseInternal(...).get(0)` |
| `sql/spm/SPMAutoCapturer:114-115` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `sql/spm/SPMPlanner:135` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `sql/spm/SPMPlanner:143` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `sql/optimizer/rule/transformation/materialization/MvUtils:554` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |
| `sql/optimizer/rule/transformation/materialization/MvUtils:1469` | `parse` | `parseWithStarRocksDialect` | `parseInternal` |

等价论证:
- **Trino 和默认方言**:`parseInternal` 的条件不成立，直接返回 `parse(sql, sv)`,也就是基线那一次调用本身。分派、Trino 失败后按 `enable_dialect_downgrade` 回退 StarRocks、`setRelationAliasCaseInSensitive` 的副作用、OOM 日志，都由同一个方法执行，所以逐行等价。多出来的只有一次 `equalsIgnoreCase`。
- **Spark 方言**:和 HEAD 相同，直接调 `parseWithStarRocksDialect`。另外，基线的 `parse` 没有 spark 分支，`sql_dialect=spark` 会落到 else,用的也是 StarRocks 解析，所以 Spark 会话这一路和基线同样一致。
- `parseWithStarRocksDialect` 仍须保持 public:`sql/parser/dialect/DialectDowngradePolicy`(新文件，跨包)调用它(c)。`parseOneWithStarRocksDialect` 在基线里本来就是 public,HiveView(F3,d)继续用它。

FE 单测设计(实施者写，放在 `SqlParserInternalTest`):

| 会话 | SQL | 断言 |
|---|---|---|
| Trino | `select 1` | 两者解析后 `ConnectContext.isRelationAliasCaseInsensitive()` 都为 true(只有 Trino 解析成功才置 true)。**WP3 修订**:原写的"`getParsedDialect()` 都是 TRINO"不成立，Trino 解析出的语句是默认值 STARROCKS,只有 `SparkDialect` 会调 `setParsedDialect`(见 §3.3 第 3 条) |
| Trino,开 `enable_dialect_downgrade` | 只有 StarRocks 语法能解析的语句(落地用 `select date_add('2010-11-30 23:59:59', INTERVAL 3 DAY)`,`TrinoDialectDowngradeTest` 已证 Trino 拒绝它) | 两者都回退：解析成功，且 `isRelationAliasCaseInsensitive()` 为 false(`rollbackStarRocksDialect` 置 false) |
| Trino,关 downgrade | 同上 | 两者抛出同一类异常 |
| Spark | `select 1` | `parseInternal` 得到 STARROCKS,`parse` 得到 SPARK |
| 默认方言 | `select 1` | 都是 STARROCKS |

### 1.6 D8:F13h `visitCastExpr` 能否加门控

结论：**不加门控**,保持现状。F13h 按 (c) 登记，理由如下。

1. 门控需要的前提不成立。施工说明的前提是"Spark 插入的 CastExpr 都带 dialectContext",但 `SparkTypeCoercion.explicitCast`(632-637 行)写的是 `cast.setDialectContext(SparkSemantics.of(e))`,取的是被转换子节点 `e` 的上下文。`e` 可以是分析期新建、没有上下文的节点，此时插进来的 CAST 的 dialectContext 是 null。例子:`SparkFunctionRewriter.rewriteIntDivide`(1007-1008 行)对左右操作数调用 `castTo`,操作数可能是前面改写建出来的节点。所以 `dialectContext != null` 这个门控会漏掉一部分 Spark 的 CAST,这些 CAST 在第二次分析时会抛 NPE。
2. 不加门控，原生方言也不会有成功路径被改变。新增条件只对"非 implicit 且 `targetTypeDef == null`"的 CAST 起作用。这样的 CAST 在基线里会走到 `cast.getTargetTypeDef().getType()`(基线 1013 行),直接抛 NPE。原生代码能产生这种 CAST 的地方只有 `ScalarOperatorToExpr.visitCastOperator`(573-575 行),它用 `CastExpr(Type, Expr)` 构造，再 `setImplicit(operator.isImplicit())`;另外，带 TypeDef 的构造函数要求 TypeDef 非空。所以对原生来说，这处改动只是把一次 NPE 变成正常分析，没有任何基线下成功的语句会改变结果。

### 1.7 F18b:`QueryAnalyzer:830` 的 `hasTemporalClause`

结论:**StarRocks 方言等价;Trino 方言不等价，需要人决定。**

- StarRocks 方言：原生 `AstBuilder:6510-6515` 只在 `context.queryPeriod() != null` 时设置 period 对象，并且在同一个 if 里先设置 `queryPeriodString`。也就是说，有对象就一定有字符串,`hasTemporalClause` 和基线的 `getQueryPeriodString() != null`(基线 808 行)结果相同。`setQueryPeriod` 在 fe-core 主代码里的调用方只有三个：原生 AstBuilder、Spark 的 `SparkRelationBuilder:1003`、Trino 的 `trino/AstBuilder:551`。
- Trino 方言:`trino/AstBuilder:551` 在基线里就有，它**只设置对象，不设置字符串**。基线 808 行只看字符串，所以 Trino 会话里，对非 temporal 表(OLAP、Hive 等)写 `FOR VERSION/TIMESTAMP AS OF`,分析器不拦截;HEAD 在这里会报 `Unsupported table type for temporal clauses`。这是原生方言(Trino)的行为变化，方向是变严，和人已经定为保留的 F18a(CTE、View 上的时间旅行子句报错)同一类。
- 推荐：作为原生行为修正保留，把 F18b 从 (c) 改记为 (d),和 F18a 一起写进 D1,5b 的原生回归里单列一条 Trino 用例。另一种做法是只对 Spark 生效：只有 Spark 和 Trino 两个解析器会单独设置对象，判定要依据语句的 `ParsedDialect`,而 `resolveTableRef` 这里拿不到语句，需要把它传进来，原生改动会更多，不推荐。**这一项请需求负责人转给人确认。**

### 1.8 留给 WP2–WP4 的事项

- WP1 落地后，审计代理补写 `rewriteFunctionCall`、`resolvePinned` 的函数体(TODO 里已经写好目标代码)，并接上 F13b/e/g/j/k/m/n 的调用点;同时删掉 `ExpressionAnalyzer` 里的 `sparkFallback`、`rewriteAfterAnalyze`、`rewriteSparkStructSubscript`、`sparkRewriteContext`、`isCollectSetWithDedupNan`(R2)。
- WP2 要新建 `spark_dialect_hooks.cpp`、`spark_lazy_eval.cpp`、`spark_array_access.{h,cpp}`,并登记到 `be/src/exprs/CMakeLists.txt`(B2b)。登记由实施者做。
- WP4 有一个风险要在 `audit-b5a-conjuncts.md` 里处理。`groupRaisingConjuncts` 的门控看的是会话变量，而 D2 之后 Spark ANSI 会话里的内部 SQL(MV 刷新的 INSERT 等)是用 StarRocks 解析的，也会进入重组。只有含报错函数的合取项才会被改动，所以对 StarRocks 文本通常不起作用;但 Spark 视图或 MV 存下来的文本里可能有 `spark_*` 调用，要确认这种情况下重组的结果正确。

## §3 WP3 FE 钩子(审计代理)

审计代理 2026-11-15 在 HEAD `00e817f46f0`(提交 1)之上改，对应提交 3。只改了下面两个 FE 主代码文件，没有碰 `HiveView.java`、BE、测试文件;没有编译，没有提交。`git diff 00e817f46f0 -- fe/fe-core/src/test` 为空。

### 3.1 改动位置(工作树行号)

`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java`:

| 项 | 行 | 改法 |
|---|---|---|
| import | 42-45、142 | 删 `SparkFunctionResolution`、`SparkFunctionAlignment`、`SparkFunctionRewriter` 三个 import(已无引用);加 `java.util.function.UnaryOperator`。其余 import 仍有引用(`SparkSemantics` 给 F13d,`BoolLiteral`、`StructField` 等给原生代码) |
| F13b | 455-464 | `bottomUpAnalyze` 的 Spark 段换成契约 §1.3 的写法(门控 `isSparkExpr` → `beforeVisit` → visit → `afterVisit`);门控不成立时 `visit` 加 `return expression` |
| F13c(R2) | 原 494-544 | 删掉 `sparkFallback`、`rewriteAfterAnalyze`、`rewriteSparkStructSubscript`;javadoc 并入 `SparkDialectHooks.beforeVisit/afterVisit` |
| F13e | 645-686 | 开头 4 行门控:`isSparkCollectionElement` 成立时 `analyzeCollectionElement(node, sparkBridge(scope, null)); return null;`。其后的正文用 `19dcb0cfb24` 的 612-658 行原样替换(已用 diff 核对：除这 4 行外和基线逐字相同，含 808、816 两处内联的 `((StructType) expr.getType())`) |
| F13g | 992-994 | `if (node.getDialectContext() != null) { SparkDialectHooks.analyzeLike(node, sparkBridge(scope, null)); }` |
| F13j 改写 | 1170-1174 | 原 1307-1324 的三段换成一个 `if (node.isSparkDialect() && SparkDialectHooks.rewriteFunctionCall(node, fnName, sparkBridge(scope, null))) { return visitFunctionCall(node, scope); }`;前面那行空行恢复成基线的 `" "`(基线本来带一个空格),这样基线行不出现在 diff 里 |
| F13j 钉住 | 1182-1185 | 基线注释行保留，`Function fn = node.getSparkPinnedReturnType() != null ? resolvePinned(...) : FunctionAnalyzer.getAnalyzedFunction(...)` |
| F13j 报错 | 1191 | `msg = SparkDialectHooks.unresolvedMessage(node, msg);` |
| F13k | 1201-1233 | 删 `isCollectSetWithDedupNan`(F13l 之后已无调用)和 `sparkRewriteContext`;换成工厂 `private SparkDialectHooks.Bridge sparkBridge(Scope scope, UnaryOperator<Expr> bottomUp)`。`analyze` 转调 `visit(node, scope)`,`analyzeTree` 转调 `Visitor.this.analyzeTree(node, scope)`(必须带 `Visitor.this`:匿名类里有同名的单参方法，不限定会解析到它而编译失败),`analyzeBottomUp` 在 `bottomUp == null` 时抛 `IllegalStateException` |
| F13k | 1235-1243 | `analyzeTree` 留在 Visitor,不变 |

`ExpressionAnalyzer` 里剩下的 Spark 引用(`grep -n 'Spark\|spark'`):F13a 的返回值契约和注释、F13b/e/g/j/k 的钩子行和工厂、F13d 的 7 处、F13l 的 `checkCollect` 和两个 case 标签、F13m、F13n、F13o。都在 §1 的编号里。

`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDialectHooks.java`:

| 项 | 行 | 改法 |
|---|---|---|
| import | 21 | 加 `SparkFunctionAlignment` |
| `beforeVisit` javadoc | 144-152(方法在 155) | 并入原 `sparkFallback` 的说明 |
| `afterVisit` javadoc | 181-185(方法在 189) | 并入原 `rewriteAfterAnalyze` 的说明 |
| `analyzeLike` javadoc | 352-356 | 补回 ansi_an_74 的出处 |
| `rewriteFunctionCall` | 376-390 | 去掉 `UnsupportedOperationException`,函数体是 HEAD `ExpressionAnalyzer:1307-1324` 的三段，按原顺序:`SparkExpressionAnalysis.analyzeFunctionArguments(node)` → `rewriteInPlace(node, bridge.rewriteContext(node.getSparkSemantics()))` 为真返回 true → `SparkFunctionAlignment.checkAligned(fnName)` 返回 false。注释原样带过来 |
| `resolvePinned` | 399-413 | 去掉 `UnsupportedOperationException`,函数体是 HEAD 1336-1345 逐句搬入(调 S4 搬好的 `SparkFunctionResolution.getPinnedFunction/bindPinnedDecimalArgs`),注释原样带过来 |
| `unresolvedMessage` javadoc | 416-419 | 补回 spark_LEGACY.jsonl 的出处 |
| `groupRaisingConjuncts` | 不变 | 只有门控，留给 WP4 |

### 3.2 等价论证

总前提(已用 `grep` 核对 fe-core 与 fe-parser 主代码):`setDialectContext` 只在 `connector/parser/spark/**`、`FunctionCallExpr.setSparkSemantics` 和拷贝构造里出现，没有任何地方把它置成 null;`setSparkSemantics` 的调用方全在 `connector/parser/spark/**`;`setZeroBasedSubscript(true)`、`setSparkFallback` 也只在 Spark 包里。`CollectionElementExpr` 的 5 个 setter 都是纯字段写。

- **F13b**:
  - 原生(门控为 false):契约 §1.3 已论证 HEAD 457-492 的每个条件都不成立。另补一点：门控是在 visit **之前**算的，而 HEAD 的 IN 改写和 `rewriteAfterAnalyze` 是在 visit **之后**判的。前后结果相同，因为 visit 不会把一个没有 dialectContext 的节点变成有：Visitor 里每个 Spark 分支都先判节点**自己**的上下文或标志(F13d/e/g/j),上面也核对过没有别处会写这个字段;visit 只会把 zeroBased 清成 false,不会置 true。所以 HEAD 在 visit 之后看到的条件，门控为 false 时同样为 false。
  - Spark(门控为 true):`beforeVisit` 的三段和 HEAD 457-479 逐句对应，顺序不变;`sparkFallback` 的 `bottomUpAnalyze(visitor, clone, scope)` 就是 bridge 的 `analyzeBottomUp`(同一个 visitor、同一个 scope 的 lambda);`visitor.sparkRewriteContext(semantics, scope)` 就是 `bridge.rewriteContext(semantics)`,`copyOf` 都是 clone 后 `analyzeTree`。`afterVisit` 对 IN 先改写，改写为 null 时返回 expr,和 HEAD 落到 `rewriteAfterAnalyze`(IN 既不是 CollectionElementExpr 也不是 FunctionCallExpr,返回原节点)相同。
  - lambda 分支(`hasLambdaFunc`)没有动，和 HEAD 一样不过 Spark 钩子。
- **F13e**:契约 §1.3 已逐行论证(全假标志下 HEAD 正文就是基线正文)。钩子体和 HEAD 正文逐字相同，只有一处 `visitArithmeticExpr((ArithmeticExpr) subscript, scope)` 换成 `bridge.analyze(subscript)`;后者是 `visit(subscript, scope)` → `ArithmeticExpr.accept` → `visitor.visitArithmeticExpr(this, scope)`(`ArithmeticExpr.java:165-167`),是同一个虚方法、同一个 visitor 实例。
- **F13g**:HEAD 的门控是 `SparkSemantics.of(node) != null`;新门控 `getDialectContext() != null` 更宽，多出来的情形(上下文不是 SparkSemantics)在钩子第一句 `SparkSemantics.of(node) == null` 就返回，结果相同。原生 LIKE 的上下文恒为 null,不构造 bridge。
- **F13j 改写**:HEAD 是三个 `if (node.isSparkDialect())`,中间的 `analyzeFunctionArguments`、`rewriteInPlace` 可能改节点，但不会让 `isSparkDialect()` 变化(上下文不会被置 null,也不会被换成非 SparkSemantics 的对象),所以三次判定结果相同，合成一次判定加钩子内顺序执行，和 HEAD 等价。`node.getSparkSemantics()` 仍在 `analyzeFunctionArguments` 之后读，和 HEAD 一致。bridge 在 `analyzeFunctionArguments` 之前构造，构造没有副作用。原生节点只多一次字段读，和 HEAD 一样不构造任何对象。
- **F13j 钉住**:没钉住时走 `FunctionAnalyzer.getAnalyzedFunction`,和基线那一行相同;钉住时 `resolvePinned` 的语句和 HEAD 1336-1345 逐句相同;返回 null 时由调用方照常报错，没有"退回普通解析"(契约 §1.3 的要求)。
- **F13j 报错**:`unresolvedMessage` 就是 HEAD 1355-1360 的 if,只在报错路径执行。
- **F13k**:Visitor 的两个 private 方法删掉后，主代码和测试代码里都没有引用(`grep -rn 'sparkRewriteContext\|rewriteAfterAnalyze\|rewriteSparkStructSubscript\|isCollectSetWithDedupNan' fe/fe-core/src` 只剩 `SparkDialectHooks` 和 `SparkAggregateAnalysis`)。测试里对 `ExpressionAnalyzer` 的 MockUp 只有 `AlterTableOperationStmtTest:213` 的 `analyzeExpression`(F13a 已有的签名问题，和本次无关)。
- **原生开销**:`bottomUpAnalyze` 每个原生节点从 HEAD 的 5 次 instanceof(457、461、471、481、`rewriteAfterAnalyze` 的 518/521)降为一次字段读加两次 instanceof;`visitCollectionElementExpr` 多 5 次字段读，少了 HEAD 原生路径上的 3 次无效 setter;其余调用点都是一次字段读。原生方言不构造 bridge,也不分配 lambda。

### 3.3 复核结论

1. **S4 的 A3(F12c 的 `handles` 只比较 `spark_` 前缀)**:够用，不改。
   - `rectifyFunction` 里 7 个分支的条件用到的函数名全部以 `spark_` 开头:`spark_ceil/spark_floor`、`spark_decimal_check/spark_decimal_div_check`、`spark_pmod`、`spark_remainder`、`spark_cast_integral`、`spark_decimal_to_{tinyint,smallint,int,bigint}`、`spark_to_char`(`FunctionSet:415-472`)。所以前缀门控不会漏掉 HEAD 会进入的分支。
   - 链里 Spark 分支后面只有 `ARRAY_DECIMAL_FUNCTIONS` 一支(`DecimalV3FunctionAnalyzer:566-569`),它的 17 个名字(`FunctionSet:971-989`)没有一个以 `spark_` 开头。所以前缀命中、内部 7 个分支都不命中时(例如 `spark_ceil` 的参数不是 DECIMAL,或名为 `spark_*` 的 UDF),HEAD 也会穿过 `ARRAY_DECIMAL_FUNCTIONS` 落空，`newFn` 保持初值 `fn`;钩子返回传入的 `fn`,结果相同。
   - 大小写:HEAD 的条件和 `startsWith` 都区分大小写，大写名在两边都不命中，结果相同。
   - 位置：仍在 `getFunctionOfRound` 之后、`ARRAY_DECIMAL_FUNCTIONS` 之前，和施工说明 §2.3 一致。
2. **S3 在 F13f 新增的 7 个入口名**:同意，不改。`analyzeArithmetic`、`analyzeComparison`、`analyzeInPredicate`、`analyzeCompoundPredicate`、`analyzeArray`、`analyzeMap`、`analyzeCaseWhenResult` 都是 HEAD 的 `analyzeSpark*` 去掉 `Spark` 前缀，和契约固定的 `analyzeFunctionArguments` 同一规则;都是 `public static`。WP3 只依赖 `analyzeFunctionArguments`(在 `rewriteFunctionCall` 里调),其余 7 个只在 F13d 的调用点用到，WP3 不依赖。`analyzeFunctionArguments` 现在只被同包的 `SparkDialectHooks` 调用，可以收窄成包内可见;这是 S3 的文件，本次不动。
3. **F1-T 改用 `isRelationAliasCaseInsensitive()` 区分**:同意，契约 §1.5 的单测表已就地修订。核对结果:`setParsedDialect` 在 fe-core 主代码里只有 `SparkDialect.java:91` 一处，Trino 解析出的语句保持默认值 `STARROCKS`(`fe-parser/.../StatementBase.java:64`);`setRelationAliasCaseInSensitive(true)` 只在 `SqlParser.parseWithTrinoDialect` 成功时执行(`SqlParser.java:126-128`),回退时 `rollbackStarRocksDialect` 置 false(157-160)。两处都要求 `ConnectContext.get() != null`,`SqlParserInternalTest.setUp` 调了 `setThreadLocalInfo()`,满足。已落地的 `SqlParserInternalTest` 5 个用例和修订后的表一致。另外 `parseInternal` 比契约多一个 `sessionVariable != null` 判定，为 null 时落到 `parse`,和基线的 `parse(sql, null)` 一样，不影响等价。
4. **§3.6 第 3 条(谓词的公共子表达式是否也受 `allowThrowException` 约束)**:受约束。`ScalarOperatorsReuseRule.rewritePredicate`(126-134 行)调用 `rewriteProjectionOrLambdaExpr(..., unconditionalOnly(context))`,`unconditionalOnly` 就是 `ScalarOperatorsReuse.allowThrowException(sv)`(136-138),Spark ANSI 下为 true。收集器把 AND/OR 的右侧、IF/CASE 等的后续分支、lambda 体记为条件求值(`ScalarOperatorsReuse:526-545`),只在某个出现位置是无条件求值时才提成公共项(165 行)。所以 Spark ANSI 下，只出现在守卫之后的报错子表达式不会进 `commonSlotMap`。补充两点：谓词复用只作用于 `PHYSICAL_FILTER`、`PHYSICAL_HASH_JOIN`、`PHYSICAL_NESTLOOP_JOIN`(`shouldRewritePredicate`,114-123),扫描节点的谓词不经过这一路;能被提出来的子表达式一定在 AND 链最左的合取项里无条件出现，而那一项本来就对所有行求值。WP4 重组合取项时要保持这个前提：不要把最左合取项挪到守卫之后，否则它的公共项仍会在所有合取项之前算(这条写进 `audit-b5a-conjuncts.md`)。

### 3.4 给实施者的编译和测试命令

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41/fe
# 编译(增量即可)和 checkstyle
mvn -o -pl fe-core compile -Dcheckstyle.skip
mvn -o -pl fe-core checkstyle:check
# 定向:钩子直接覆盖的类
mvn -o -pl fe-core test -Dcheckstyle.skip -Dtest='SparkAnsiArithmeticRewriteTest,SparkAnsiArrayIndexTest,SparkAnsiLazyEvaluationTest,SparkCurrentLikeTest,SparkDateArithmeticTest,SparkFunctionAlignmentTest,SparkFunctionDispositionTest,SparkTypeCoercion*Test,SparkDecimalFunctionAlignmentTest,SparkPercentileApproxAlignmentTest,SparkExprSnapshotTest,SparkOutputColumnNameTest,SqlParserInternalTest,ExpressionAnalyzerTest,AnalyzeExprTest,AnalyzeFunctionTest,AnalyzeArrayTest,AnalyzeStructTest,DecimalV3FunctionAnalyzerTest'
# FE 受影响子集(施工说明 §5.1):connector/parser/spark 全部，加 sql/analyzer、sql/optimizer、planner、sql/plan、connector/parser、qe 里 SET/会话变量相关的类、catalog 的 FunctionSet*
mvn -o -pl fe-core test -Dcheckstyle.skip -Dtest='**/connector/parser/**/*Test,**/sql/analyzer/**/*Test,**/sql/optimizer/**/*Test,**/planner/**/*Test,**/sql/plan/**/*Test,FunctionSet*Test,SetExecutorTest,SessionVariableTest' -Dsurefire.failIfNoSpecifiedTests=false
# 测试文件没改
cd .. && git diff 00e817f46f0 -- fe/fe-core/src/test   # 期望为空
```

撤改即失败(施工说明 §5.3 WP3,贴出输出后恢复):
- 临时让 `SparkDialectHooks.rewriteFunctionCall` 第一句改成 `return false;`,跑 `connector/parser/spark` 的测试，必须有用例变红(例如 `SparkFunctionDispositionTest`、`SparkDecimalFunctionAlignmentTest`);
- 临时让 `beforeVisit` 第一句改成 `return null;`,跑 `SparkAnsiArithmeticRewriteTest`、`SparkDateArithmeticTest`、`SparkCurrentLikeTest`,必须变红;
- 再加两条(本次新钩子):临时让 `isSparkCollectionElement` 恒返回 false,`SparkAnsiArrayIndexTest` 必须变红;临时让 `resolvePinned` 返回 null,`SparkDecimalFunctionAlignmentTest` 或 `SparkTypeCoercionTest` 里钉住返回类型的用例必须变红(报 `No matching function`)。

可选的新测试(设计，交实施者;现有测试不改，只新增):`SparkDialectHooksGateTest`,放在 `connector/parser/spark`。用原生和 Trino 会话各解析并分析一组语句(含 `arr[1]`、`m['k']`、`s.f`、`element_at`、`like`、`cast`、`in`、`date_add`、聚合和窗口函数),遍历分析后的所有 `Expr`,断言 `isSparkExpr`、`isSparkCollectionElement` 都为 false,`getDialectContext()` 都为 null。它锁住"原生不进钩子"这个等价论证的前提，先红的证明：临时让 `isSparkExpr` 恒返回 true,断言失败。

### 3.5 需要决定的事

1. **是否加 `SparkDialectHooksGateTest`**(§3.4 末尾)。推荐加，放进提交 3。它不改变行为，只锁住门控前提;不加也不影响本次等价。
2. **`SparkExpressionAnalysis.analyzeFunctionArguments` 是否收窄为包内可见**。推荐不在 5a 做，避免改 S3 的文件、多一行 diff。
3. **§3.3 第 4 条的 WP4 前提**(重组时最左合取项不挪到守卫之后)由 WP4 的审计在 `audit-b5a-conjuncts.md` 里落实，本次只登记。

契约修订：§1.4 的 F15c 一行已按 S4 的 A2 改成 `SparkFunctionResolution.*`;§1.5 的单测表已按 F1-T 修订。

## 2. WP2 BE 钩子(审计代理,2026-11-15,基于提交 1 `00e817f46f0`)

只改了 `be/src/**`,没有动 FE 和测试文件，没有编译。新文件 3 个，改动文件 8 个(相对 `00e817f46f0`:+132/−802,不含新文件)。B13(`function_context.cpp`)按 §4 是可选项，本次不动，仍调用 `spark_suppress_function_context_error()`。

### 2.1 改动文件:行(行号是改完后的工作树)

| 项 | 文件:行 | 内容 |
|---|---|---|
| 契约补充 | `exprs/spark_dialect_hooks.h:34,75-77,86-99,152-154` | 加 `#include <vector>`;R1 注释改成实际的替换写法;新增 `inline bool children_may_raise(const Expr&, size_t first)`(R7);B3b 注释补一句 |
| B12b | `exprs/spark_dialect_hooks.cpp`(新,64 行) | `spark_hooks::compute_may_raise_error` |
| B12b | `exprs/expr.cpp:75`、`685-687` | include 换成 `spark_dialect_hooks.h`(去掉只有它用的 `column/column_helper.h`);函数体一行转调 |
| B7b | `exprs/array_element_expr.cpp:36-41` | `may_raise_error()` 一行转调 `array_access_may_raise` |
| B7c | `exprs/array_element_expr.cpp:23`、`43-150`、`64-66` | 正文恢复成基线 36-140 行原样;基线 `if (_check_is_out_of_bounds)` 之前插 3 行钩子 |
| B7c | `exprs/spark_array_access.cpp`(新,170 行) | `spark_hooks::evaluate_array_element` |
| B9 | `exprs/compound_predicate.cpp:20`、`53-61`、`140-148` | AND、OR 各一段门控 + `_evaluate_eager` 提取;删掉文件内匿名命名空间和两个 `_evaluate_lazy`,去掉只有它们用的两个 include |
| B10 | `exprs/condition_expr.cpp:26`、`85-93`、`239-247`、`401-409` | IFNULL、IF、COALESCE 同上;删掉 `evaluate_condition_branch`、5 个惰性成员和 `<vector>` |
| B8 | `exprs/case_expr.cpp:29`、`284-299` | 门控 + `_evaluate_eager`(就是基线 `evaluate_checked` 的正文);删掉 `evaluate_case_branch`、`LazyBranch`、`_assemble_lazy` 和两个惰性成员 |
| B8-B10 | `exprs/spark_lazy_eval.cpp`(新,622 行) | 6 个 `lazy_*` 和它们的文件内辅助函数 |
| B3b | `exprs/agg/array_agg.h:657-667` | `if constexpr (SkipNull) { if (...) { ...; return; } }`,后面是基线原来那一行 `dst->append_value_multiple_times(*result_column, ...)`,缩进和基线一致 |
| B2b | `exprs/CMakeLists.txt:95,97-98` | 按字母序登记 `spark_array_access.cpp`、`spark_dialect_hooks.cpp`、`spark_lazy_eval.cpp` |

核对结果:`git diff 19dcb0cfb24 -- be/src/exprs/{case_expr,compound_predicate,condition_expr}.cpp` 只剩下面这些 `+` 行，没有 `-` 行:每个文件 1 行 include;每个算子 1 行注释、3 行门控和调用(CASE 是 4 行，调用折了一行)、`return _evaluate_eager(...)`、`}`、空行、`_evaluate_eager` 的函数头。`array_element_expr.cpp` 相对基线只剩 B7a(构造、字段、thrift 读取，c 类)、B7b 6 行(含 3 行注释)、B7c 3 行和 1 行 include。

### 2.2 和 §1 不同的地方

| # | §1 | 实际 | 理由 |
|---|---|---|---|
| R7 | COALESCE、CASE 的门控是调用点里的循环 | 新增 `spark_hooks::children_may_raise(node, first)`,调用点只写 `ptr != nullptr && spark_hooks::children_may_raise(*this, 1)`(CASE 是 `chunk`、`0`) | 循环在原生文件里要 5 行，超出 §2.1"每处钩子最多 3 行"。HEAD 的写法 `might_raise = might_raise \|\| child->may_raise_error()` 在遇到第一个 true 之后也不再调用 `may_raise_error()`,新函数在同一处 `return true`,所以结果和调用次数都相同 |
| R8 | 新建 `spark_array_access.{h,cpp}` | 只建 `.cpp`,声明留在 `spark_dialect_hooks.h` | 契约已经把 `evaluate_array_element` 声明在总入口里，单独一个 `.h` 没有内容可放 |
| R9 | 惰性函数的替换写法 R1:`_children[i]` → `node->get_child(i)` | 每个函数第一行是 `const std::vector<Expr*>& children = node->children();`,之后 `_children` → `children` | 替换只改一个标识符，审查时最容易逐行对照(见 2.3) |
| R10 | 钩子注释写在门控行末尾 | 写在门控前一行 | IF 的门控加上注释超过 120 列;为统一，6 个条件表达式都写在前一行。expr.cpp、array_element_expr.cpp、array_agg.h 的注释写在行末 |

### 2.3 机械替换清单(审查时对照 `--color-moved=zebra --color-moved-ws=allow-indentation-change`)

下面这些行在 `--color-moved` 里不会标成"移动"，其余搬走的行都应该是移动色(缩进少一级不影响)。

`spark_lazy_eval.cpp`(成员函数变成自由函数):

| 来源(HEAD `00e817f46f0`) | 去向 | 替换 |
|---|---|---|
| `compound_predicate.cpp:32-121` 匿名命名空间(`collect_and_rows`、`collect_or_rows`、`combine_and`、`combine_or`) | 匿名命名空间 | 无，原样搬 |
| `compound_predicate.cpp:128-140、239-251`(`AndNullImpl`、`AndImpl`、`OrNullImpl`、`OrImpl`) | 匿名命名空间 | **复制**,原生保留。惰性路径在右支不读 slot 时要用它们;放在匿名命名空间里，不会和原生 TU 的同名 struct 冲突(这 4 个名字没有出现在任何头文件里,已 grep) |
| `condition_expr.cpp:40-55` `evaluate_condition_branch`、`case_expr.cpp:44-61` `evaluate_case_branch` | 匿名命名空间 | 无。两个函数体相同，按"纯搬家"各自保留，见 2.6 第 4 条 |
| `case_expr.cpp` `struct LazyBranch` | 匿名命名空间 | 从嵌套类型变成命名空间内的类型，正文不变 |
| `case_expr.cpp` `_assemble_lazy(...) const` | `assemble_case_lazy(const Expr* node, ...)` | 函数头 2 行;`this->type()` → `node->type()` 1 行 |
| `case_expr.cpp` `evaluate_case_lazy`、`evaluate_no_case_lazy` | 同名，匿名命名空间，参数加 `const Expr* node` 和 `bool has_else_expr` | 函数头各 1 行;各加 1 行别名;`_children` → `children` 共 9 行;`_has_else_expr` → `has_else_expr` 4 行;`_assemble_lazy(branches,` → `assemble_case_lazy(node, branches,` 2 行 |
| `condition_expr.cpp` IFNULL `_evaluate_lazy_from_context` | `lazy_ifnull` | 函数头 1 行;别名 1 行;`_evaluate_lazy(context, ptr, lhs)` → `evaluate_ifnull_lazy(node, context, ptr, lhs)` 1 行 |
| IFNULL `_evaluate_lazy(context, chunk, lhs)` | 匿名命名空间 `evaluate_ifnull_lazy` | 函数头 1 行;别名 1 行;IFNULL 两个函数合计 `_children` → `children` 3 行、`this->type()` → `node->type()` 1 行 |
| IF `_evaluate_lazy_from_context`、`_evaluate_lazy` | `lazy_if`、匿名命名空间 `evaluate_if_lazy` | 同上;合计 `_children` 5 行、`this->type()` 1 行 |
| COALESCE `_evaluate_lazy` | `lazy_coalesce` | 函数头 1 行;别名 1 行;`_children` 4 行;`this->type()` 1 行 |
| AND、OR `_evaluate_lazy` | `lazy_and`、`lazy_or` | 各：函数头 1 行;别名 1 行;`_children` 3 行 |
| `case_expr.cpp` 原 `evaluate_checked` 里选择惰性 lambda 的 `if (_has_case_expr)` | `lazy_case`(新写 7 行) | 新代码，见 2.4 |

`spark_array_access.cpp`:
- `array_element_expr.cpp:133-230`(HEAD 的 `else` 分支)搬进函数体，少两级缩进;`_spark_array_access` → `kind` 5 行;
- 为了适配少两级缩进，合并了 4 处折行:`array_nulls`、`index_nulls` 两个赋值，以及两处 `return out_of_bounds_error("INVALID_ARRAY_INDEX_IN_ELEMENT_AT", ...)`;
- **复制**(原生仍保留同样的代码):HEAD 60-65 行(取数组列、元素列、3 个 DCHECK)、67-69 行(subscripts、offsets)、71-74 行(`null_flags`/`selection` 分配)、233-253 行(元素 null 合并、结果拼装)。

`spark_dialect_hooks.cpp`:`expr.cpp` HEAD 686-717 行的函数体，`_children` → `expr.children()` 5 处(5 行),`_fn.name.function_name` → `expr.fn().name.function_name` 1 行。

本机和容器都没有 clang-format。新文件按 ≤120 列人工核对过。实施者如果跑 `build-support/clang-format.sh`,`spark_array_access.cpp` 里 `out_of_bounds_error` 的 lambda 可能会因为缩进变少被重新折行，这几行在 `--color-moved` 里会变成未着色，按格式化处理即可。

### 2.4 等价论证

通用(B8-B10):
- 门控不成立时，调用点执行 `return _evaluate_eager(context, ptr);`。HEAD 在同样的门控值下走 `evaluate_eager_or_lazy(this, false, ...)`,它的第一行就是 `return eager();`,而 eager 就是 `_evaluate_eager`。两边结果相同。`_evaluate_eager` 和基线 `evaluate_checked` 的正文逐字相同(2.1 的 diff 里没有 `-` 行)。所以原生方言下，执行的语句序列和基线相同，只多了门控里的缓存读取。
- 门控成立时，模板体是 `evaluate_eager_or_lazy(node, true, eager, [&]{ return lazy_xxx(node, context, chunk); })`,和 HEAD 的调用逐项相同。嵌套深度(`spark_error_suppression_depth`)、`spark_conditional_*` 计数器、非确定和无 slot 的提前退出、`FunctionContextErrorSuppression` 都在 `evaluate_eager_or_lazy` 里，这个函数没有改，所以"先急后惰"的嵌套语义不变。惰性函数体和 HEAD 的成员逐行对应，替换只把成员访问换成等价的公开访问器:`children()` 返回的就是 `_children` 的引用，`type()` 返回 `_type`。
- 门控表达式:AND、OR、IFNULL 和 HEAD 逐字相同;IF 相同;COALESCE、CASE 见 R7。
- CASE:HEAD 先按 `_has_case_expr` 分支，再分别调用 `evaluate_eager_or_lazy`。现在 `_evaluate_eager` 按 `_has_case_expr` 选 `evaluate_case`/`evaluate_no_case`,`lazy_case` 按传进来的 `has_case_expr` 选 `evaluate_case_lazy`/`evaluate_no_case_lazy`,两个值都来自同一个 const 成员，所以组合和 HEAD 一一对应。
- 惰性函数不依赖 `LogicalType` 模板参数(§1.2 已核对，搬的时候又核对了一遍：正文里没有 `Type`、`WhenType`、`ResultType`),所以非模板定义能服务所有实例化。

B12b:函数体只做了 2.3 的替换。`Expr::may_raise_error()` 的 `call_once` 缓存、prepare 末尾的预热、`should_compile` 里的 `|| may_raise_error()`(JIT 排除)都留在 expr.cpp,没有改。`subtree_is_nondeterministic` 留在 expr.cpp。

B7b:`array_access_may_raise(k)` 就是 `k == 1 || k == 3 || k == 4 || k == 5`,和 HEAD 42-48 行逐项相同。成立时返回 true,否则返回 `Expr::may_raise_error()`。

B7c:
- 原生(kind = 0):执行的是基线正文。和 HEAD 的区别只有两处,HEAD 先给 `null_flags`、`selection` 分配内存，然后才做 `_check_is_out_of_bounds` 检查;另外 `selection` 的分配位置不同。这两处都不影响结果和报错文本。
- Spark(kind ≠ 0):进钩子时的状态就是 HEAD 进 `else` 分支时的状态:`arg0`、`arg1` 已经展开成 `num_rows` 行，`num_rows` 是同一个值。钩子里重新取的数组列、subscripts、offsets 和 HEAD 是同一套表达式;`else` 分支逐行相同(kind 是值传进来的 int8);末尾拼装复制自 HEAD 233-253 行。HEAD 在 Spark 下本来也不看 `_check_is_out_of_bounds`,现在钩子在这个检查之前就返回了，行为一致。

B3b:`SkipNull = true`(只有 spark_collect_list、spark_collect_set)时，先判断条件，成立就追加数据列并 `return`,否则落到最后一行，和 HEAD 的 if/else 相同。`SkipNull = false`(原生 `array_agg2`)时 `if constexpr` 整块被丢弃，剩下的就是基线那一行。这一项会让原生回到基线行为，见 2.6 第 2 条。

原生零开销:每个 chunk 一次门控(一次虚调用读缓存，或者一次 int8 比较)，逐行循环里没有新增任何判断;`children_may_raise` 是 inline 的，原生下对每个子节点读一次缓存，全部为 false。

### 2.5 给实施者的编译和测试命令

编译(容器 `sr-port41-be-build`,沿用 b3/5a 的增量 UT 目录;CMake 新登记了 3 个文件，`run-be-ut.sh` 会重新运行 cmake):

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
BUILD_TYPE=Release ./run-be-ut.sh -j 32 \
  --gtest_filter="Spark*:SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:NgramBloomFilterNotPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*:MathFunctions*:StringFunctions*:AggregateTest*:RegexpSplit*" \
  2>&1 | tee /tmp/b5a-wp2-be.log
```

重复和乱序(查顺序依赖和 thread_local 计数器的残留;二进制路径以 b3 进度里实际用过的为准):

```bash
cd be/ut_build_Release/test   # starrocks_test 所在目录
./starrocks_test --gtest_filter="SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*" \
  --gtest_repeat=20 --gtest_shuffle 2>&1 | tee /tmp/b5a-wp2-repeat.log
grep -c "PASSED" /tmp/b5a-wp2-repeat.log; grep -E "FAILED|Failure" /tmp/b5a-wp2-repeat.log | head
```

必须同时贴出:
- `git diff 00e817f46f0 -- be/test fe/fe-core/src/test` 的输出为空;
- `git diff 19dcb0cfb24 -- be/src/exprs/{case_expr,compound_predicate,condition_expr,array_element_expr}.cpp`,只能剩 2.1 列出的行;
- `git diff -M --color-moved=zebra --color-moved-ws=allow-indentation-change 00e817f46f0 -- be/src` 的未着色行，要能对上 2.3 的清单;
- §5.1 第 2 条:harness 四组和 WP0 逐条比较，结果必须相同。数组下标(B7c)和窗口 collect(B3b)在 BE 单测里没有覆盖，只能靠这一步验证。

### 2.6 撤改即失败(证明钩子确实接上了)

每项临时改一处，跑括号里的用例，贴出红的输出以后恢复(恢复后用 `git diff` 确认没有残留),最后全绿:

1. 模板不走惰性：在 `spark_dialect_hooks.h` 里把 6 个 `evaluate_*` 模板体改成 `return std::forward<Eager>(eager)();`。必须变红:`SparkSelectiveEvalTest.andSkipsRightWhereLeftIsFalse`、`orSkipsRightWhereLeftIsTrue`、`ifSkipsThenOnFalseCondition`、`ifNullSkipsRightWhereLeftIsNotNull`、`coalesceSkipsLaterArguments`、`searchedCaseSkipsLaterWhenOnClaimedRows`、`simpleCaseSkipsElseOnClaimedRows`。这一步证明惰性路径只能经过钩子进入。
2. 调用点没接上：把 `compound_predicate.cpp` AND 的门控改成 `if (false && ...)`。`andSkipsRightWhereLeftIsFalse` 必须变红。这一步证明原生文件里的那一行确实在起作用。如果时间允许，对 IFNULL、IF、COALESCE、CASE 各做一次。
3. `children_may_raise` 恒返回 false:`coalesce*`、`searchedCase*`、`simpleCase*` 必须变红。
4. `array_access_may_raise` 恒返回 false:`arrayElementMayRaiseOnlyForTheRaisingSparkKinds` 必须变红。
5. `spark_hooks::compute_may_raise_error` 恒返回 false:`mayRaiseErrorFollowsTheLiteralEvalMode` 必须变红。
6. B7c:BE 单测里没有用例对 kind ≠ 0 调用 `evaluate_checked`(`spark_selective_eval_test.cpp` 里的 `make_array_element` 只用来测 `may_raise_error`)。临时把钩子改成 `if (false && _spark_array_access != 0)`,部署后跑 harness 4.2 × ansi true 组，数组下标类的探针(`INVALID_ARRAY_INDEX*`、`INVALID_INDEX_OF_ZERO`)必须出现差异。代价是要单独部署一次，见 2.7 第 1 条。

### 2.7 需要决定的事

1. **B7c、B3b 没有 BE 单测**。推荐在 5a 补一个**新**测试文件 `be/test/exprs/spark_array_access_test.cpp`(现有测试不改):覆盖 kind 1-6 的越界、0 下标、负下标、空数组和 null 行，断言错误类和结果列;再加一条 B3b 的窗口用例(非空目标列上的 `spark_collect_set`)。这样 2.6 第 6 条在单测里就能证明，不用单独部署。写测试归测试先行的执行者，不归本审计。另一种做法是只靠 harness,也就是 2.6 第 6 条，不推荐。
2. **B3b 让原生回到基线**。HEAD 的"非空目标列取数据列"对原生 `array_agg2` 的窗口实例也生效;5a 包上 `if constexpr (SkipNull)` 以后，原生回到基线写法。原生要走到这个分支，需要 analytor 建出非空的结果列，也就是 `!has_nullable_child && !is_nullable`(`analytor.h:45`),同时 `result_column` 恒为可空(`array_agg.h:373`)。施工说明的说法是"原生 `is_result_non_nullable()` 恒为 false,所以不会进这个分支",这个推理不严谨:不进分支还取决于 FE 给 `array_agg` 窗口标的 `is_nullable`。推荐由实施者用一条原生 SQL 确认，例如 `select array_agg(v1) over (partition by v2) from t0`,`v1`、`v2` 都是 NOT NULL 列，比较基线和 5a 的结果是否相同。结果相同就按施工说明处理;结果不同就说明 HEAD 修掉了一个原生 bug,应当像 D1 那样改记为 (d) 保留，这需要人决定。
3. `evaluate_condition_branch` 和 `evaluate_case_branch` 的函数体相同，现在在同一个 TU 里各留一份，只是为了让搬家在 diff 里显示为移动。推荐 5b 合成一个;5a 不动。
4. B13 不动。是否把它改到 `spark_hooks::` 命名空间(§1.1 写的是可选)，推荐不改：它已经是一行钩子，改了只会多一处原生 diff。

## §4 原生门控开销(审计代理,2026-11-16,基于 HEAD `dff61bc2e80`)

只改了 `be/src/exprs/` 下 4 个文件,新增 1 个测试文件,并在 `be/test/CMakeLists.txt` 里登记了 1 行。没有编译,没有跑测试,现有测试一条没改。

### 4.1 根因(读代码 + 反汇编现成制品)

证据来自两份现成制品,都没有重新编译:5a 用 `output/be/lib/starrocks_be`(09:49),对照用 `/tmp/b5a-control-be`,也就是 N15 里把门控全写成 `if (false && ...)` 的那份。

1. **每个 chunk 都要遍历子节点,而且每个子节点都是一次虚调用加一次 `std::call_once`**。`case_ab` 是 searched CASE `case when a > 0 then a + 1 else a - 1 end`,共 3 个子节点。`VectorizedCaseExpr<BOOLEAN, BIGINT>::evaluate_checked` 在两份制品里的反汇编如下:
   - 对照:0x36 字节。只读一次 `_has_case_expr`(`cmpb $0x0,0x575(%rsi)`),然后尾调 `evaluate_case` 或 `evaluate_no_case`。
   - 5a:0x183 字节。先判断 `chunk != nullptr`,然后对 `_children` 做循环。每轮都要重新取 `begin` 和 `end`(`0x98(%r13)`、`0xa0(%r13)`),执行一次 `call *0x40(%rax)`,也就是虚函数 `may_raise_error()`。3 个子节点全部返回 false,循环才结束,然后才落到原来的分派。函数序言也变重了:多压两个寄存器,栈按 32 字节对齐(`and $-32,%rsp`),帧大小 0xa0。原因是 `evaluate_eager_or_lazy` 调用的参数包(lambda 闭包)在同一个函数里构造。
   - 每次 `Expr::may_raise_error()`(0x7e 字节,不能内联)执行的是 libstdc++ 的 `std::call_once`:先写两个 TLS 变量 `__once_callable` 和 `__once_call`(`mov %rax,%fs:(%r12)`、`movq $…,%fs:0x0(%r13)`),再走 PLT 调用 `pthread_once@plt`,返回后把这两个 TLS 变量清零,最后才读 `_may_raise_error`。缓存已经命中时,这些步骤一步也省不掉。
   - 所以原生 `case_ab` 每个 chunk 多出:3 次间接调用、3 次 PLT 调用 `pthread_once`、12 次 TLS 写入,外加一个更重的序言。
   - AND、OR、IFNULL 每个 chunk 多 1 套,IF 多 1–2 套,COALESCE 多 n−1 套,写法相同(`_children[k]->may_raise_error()`)。`and_pred` 的 A/B 差异在噪声里,和"AND 只多 1 次调用"相符。
2. **模板实例化把钩子拉进了每个原生 `evaluate_checked`**。CASE 有 594 个 `<WhenType, ResultType>` 实例。用 `nm -S` 统计这些实例的总大小:
   - `evaluate_checked`:对照 32,076 字节,5a 229,878 字节(平均从 54 字节涨到 387 字节);
   - 5a 另外多出 594 个独立的 `evaluate_eager_or_lazy<…evaluate_checked…::{lambda}, spark_hooks::evaluate_case<…>::{lambda}>`,共 453,816 字节;
   - `evaluate_case` 共 2,168,613 → 2,417,992 字节(+11.5%,`<BOOLEAN,BIGINT>` 这个实例从 0xd33 涨到 0xf5d)。它的源码没有改,变化来自编译器对它和它被调用处的内联取舍。它在 5a 里多了一个调用点,就是钩子里的 eager lambda;
   - `evaluate_no_case`(`case_ab` 走的就是它)两边都是 0x1850 字节,没有变化。所以 `case_ab` 的开销集中在第 1 条里那个每个 chunk 都要过一遍的 `evaluate_checked`。
3. 有两项不在原生路径上:`subtree_is_nondeterministic()` 和 `conditional_has_slot_free_raising_branch()` 只在 `evaluate_eager_or_lazy` 的 `may_raise == true` 分支里调用,原生方言不会执行到。`ArrayElementExpr` 的门控是构造时就定下的 `int8 _spark_array_access`,每个 chunk 只比较一个字节,已经是本节要的写法,所以这次不改。它的 `may_raise_error()` 覆盖只会被父节点调用,改完以后父节点只在 prepare 时调用它。
4. 量级说明:每个 chunk 多出几十纳秒,换算成每行的开销很小。N15 里 `case_ab` 组内的漂移约 8%,所以 +4.41% 不能全部算在这里。不过第 1、2 条都是确定存在、并且方向一致的开销,原生方言的"零开销"承诺要求把它们去掉。

### 4.2 改动位置(工作树行号)

| 文件:行 | 内容 |
|---|---|
| `exprs/spark_dialect_hooks.h:24-26` | 总则注释改为"由 prepare 时定下的 ConditionalGate 字节决定" |
| `exprs/spark_dialect_hooks.h:31,38` | `#include <atomic>`、`#include "common/compiler_util.h"`(`UNLIKELY`、`ALWAYS_NOINLINE`) |
| `exprs/spark_dialect_hooks.h:92` | `children_may_raise` 的 Native 注释改为"每个节点在 prepare 时算一次" |
| `exprs/spark_dialect_hooks.h:103-114` | 新增 `right_child_may_raise(node)`(AND、OR、IFNULL)和 `if_branches_may_raise(node)`(IF),把原来的门控表达式各收进一个函数 |
| `exprs/spark_dialect_hooks.h:116-164` | 新增 `class ConditionalGate`:状态是 `std::atomic<int8_t>`,取值为 未知(−1)、关(0)、开(1);接口有 `set()`、`maybe_open()`(relaxed 读一个字节)、`resolve(compute)`(状态未知时现算一次并存下);复制后回到未知,复制赋值删除 |
| `exprs/spark_dialect_hooks.h:172-174` | `evaluate_and` 等模板的 Native 注释同步修改 |
| `exprs/case_expr.cpp:284-289` | 新增 `prepare()`:先 `Expr::prepare`,再 `_spark_gate.set(children_may_raise(*this, 0))` |
| `exprs/case_expr.cpp:291-297` | `evaluate_checked` 只剩 `if (UNLIKELY(_spark_gate.maybe_open())) return _evaluate_spark(...); return _evaluate_eager(...);` |
| `exprs/case_expr.cpp:307-314` | 新增 `ALWAYS_NOINLINE _evaluate_spark()`:原来的门控 `chunk != nullptr && <gate>` 换成 `resolve()`,钩子调用逐字照搬原来的写法 |
| `exprs/case_expr.cpp:841` | 成员 `spark_hooks::ConditionalGate _spark_gate;` |
| `exprs/compound_predicate.cpp:53-64、127-137` | AND:同上,门控函数是 `right_child_may_raise` |
| `exprs/compound_predicate.cpp:158-169、233-243` | OR:同上 |
| `exprs/condition_expr.cpp:85-96、162-171` | IFNULL:`right_child_may_raise` |
| `exprs/condition_expr.cpp:255-266、416-425` | IF:`if_branches_may_raise` |
| `exprs/condition_expr.cpp:433-444、552-561` | COALESCE:`children_may_raise(*this, 1)` |
| `be/test/exprs/spark_conditional_gate_test.cpp`(新,321 行) | `SparkConditionalGateTest` 4 条用例,见 4.5 |
| `be/test/CMakeLists.txt:229` | 按字母序登记新测试 |

`array_element_expr.cpp`、`expr.cpp`、`expr.h`、`selective_eval.h`、`spark_lazy_eval.cpp` 都没有改。

改完以后,原生方言下每个 chunk 的路径是:relaxed 读一个字节(x86 上就是一条普通的 `movzbl`/`cmpb`),不调用钩子,不调用 `may_raise_error()`,也不遍历子树。钩子的模板实例化只出现在不内联的 `_evaluate_spark` 里,`evaluate_checked` 的帧应该回到对照那种很薄的分派形状(验证方法见 4.6 第 3 条)。

### 4.3 等价论证

令 G 表示原来每个 chunk 现算的门控值(CASE 是 `children_may_raise(*this, 0)`,COALESCE 是 `(…, 1)`,AND、OR、IFNULL 是 `_children[1]->may_raise_error()`,IF 是 `[1] || [2]`)。

1. **G 在 prepare 之后不再变化**。G 只读子节点的 `may_raise_error()`,而这个值由 `call_once` 缓存,一个节点第一次算出来以后就固定了。子节点列表在 prepare 之后只有 JIT 会改:`ExprContext::rewrite_jit_expr` 发生在 prepare 之后,会把某个子节点换成 `JITExpr`。被换掉的子树根一定满足 `should_compile()`,也就是 `!may_raise_error()`(`expr.cpp:902`,JIT 排除没有改)。`compute_may_raise_error` 会向下递归,所以这棵子树里每个后代的 `may_raise_error()` 都是 false;而 `JITExpr` 的子节点要么是这些后代里不能编译的叶子,要么在回退时是原来的根,它的 `may_raise_error()` 因此也是 false。换句话说,换之前和换之后,这个位置的值都是 false,G 不变。lambda 抽取公共表达式(`lambda_function.cpp:103` 把子节点换成 `ColumnRef`)发生在 `ArrayMapExpr::prepare` 里,时间在 `lambda_expr->prepare()` 之前,所以 lambda 体里的条件节点在 prepare 时看到的已经是换过的子节点。新标志过期的情形和节点自身缓存的 `may_raise_error()`(`expr.cpp:538` 在 prepare 末尾预热)完全相同,没有带来新的过期情形。
2. **标志取值和 G 一致**。prepare 写入的是 `set(G)`;没走 prepare 的节点,状态停在"未知",`maybe_open()` 返回 true,于是进入 `_evaluate_spark`,由 `resolve()` 现算 G 并存下。所以任何时候,"`maybe_open()` 为 false"就意味着 G 已经确定为 false;`maybe_open()` 为 true 时,`_evaluate_spark` 里先判断 `chunk != nullptr`,再用 `resolve()` 取 G,和原来的 `chunk != nullptr && G` 逐项相同。G 的计算没有副作用,`call_once` 只是缓存,所以先读标志再判断 `chunk` 这个顺序变化不影响结果。
3. **ANSI 下选择惰性的条件不变**。门控成立时,调用的仍然是 `spark_hooks::evaluate_*(this, context, chunk, …, [&]{ return _evaluate_eager(context, chunk); })`,实参和原来逐字相同。`evaluate_eager_or_lazy`、`selective_eval.h`、`spark_lazy_eval.cpp` 都没有改,所以"先急后惰"的嵌套语义(`spark_error_suppression_depth`)、计数器、非确定子树和无 slot 子树的提前退出都不变。嵌套的条件节点各自持有一个门控,门控和 chunk 无关,所以在子 chunk 上求值时取到的值和原来相同。
4. **G 不依赖任何运行期信息**。`eval_mode` 来自字面量子节点,`compute_may_raise_error` 只认 `is_literal()` 的 TINYINT。所以不存在需要留在 evaluate 里的那部分判断;只有 `chunk != nullptr` 是每次调用的参数,它留在了 `_evaluate_spark` 里,也就是标志为真的分支之内。
5. **JIT 排除不变**。`should_compile` 仍然调用 `may_raise_error()`,新标志不参与这个判断。
6. **复制和并发**。`Expr::copy` 先 `clone()`,再追加新的子节点,复制出来的门控回到未知:复制品走了 prepare,就由 prepare 写入;没走 prepare,就在第一次求值时现算。`ExprContext::clone` 和原上下文共用 `_root`,所以同一棵树可能同时在多个线程里求值。状态用 atomic(relaxed)保存:prepare 时的写入发生在求值线程启动之前;没走 prepare 的节点可能被两个线程同时 `resolve()`,但两边写入的是同一个值,没有数据竞争。
7. **边界上的差别**。`right_child_may_raise` 和 `if_branches_may_raise` 多了子节点个数检查。这只影响子节点数不对的畸形节点,原来的写法在这种节点上会越界读。门控现在在 prepare 时就计算,即使这个节点之后只以 `chunk == nullptr` 的方式求值,也会算一次。计算只读缓存,没有副作用。

### 4.4 给实施者的编译和测试命令

单测(沿用 §2.5 的命令和过滤器。`Spark*` 已经包含新用例 `SparkConditionalGateTest*`;新文件已在 CMake 登记,`run-be-ut.sh` 会重新运行 cmake):

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
BUILD_TYPE=Release ./run-be-ut.sh -j 32 \
  --gtest_filter="Spark*:SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:NgramBloomFilterNotPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*:MathFunctions*:StringFunctions*:AggregateTest*:RegexpSplit*" \
  2>&1 | tee /tmp/b5a-s4-be.log
```

重复和乱序(把 §2.5 的过滤器加上新用例):

```bash
cd be/ut_build_Release/test
./starrocks_test --gtest_filter="SparkConditionalGateTest*:SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*" \
  --gtest_repeat=20 --gtest_shuffle 2>&1 | tee /tmp/b5a-s4-repeat.log
```

A/B 用的 Release BE 和 5a 制品同一种做法:在容器 `sr-port41-be-build` 的工作树里执行 `./build.sh --be`,产出 `output/be/lib/starrocks_be`。

以下几项必须同时贴出:
- `git diff dff61bc2e80 -- be/test` 只包含新增的 `spark_conditional_gate_test.cpp` 和 `CMakeLists.txt` 的 1 行;
- `git diff dff61bc2e80 -- be/src` 只包含 4.2 列出的 4 个文件;
- 单测过滤器全部通过,其中 `SparkConditionalGateTest` 4/4。

### 4.5 新增 gtest

文件 `be/test/exprs/spark_conditional_gate_test.cpp`,用探针子节点 `GateProbeExpr` 统计 `may_raise_error()` 被调用的次数。探针会报一个 slot,所以不会被当成"无 slot 的报错分支"。每条用例都依次跑 AND、OR、IFNULL、IF、COALESCE、searched CASE、simple CASE 共 7 种节点:

| 用例 | 锁住什么 |
|---|---|
| `gateStartsUnknownAndKeepsTheDecidedValue` | `ConditionalGate` 的状态机:初始为未知,只算一次,`set()` 可以覆盖,复制后回到未知 |
| `preparedNativeNodeDoesNotQueryItsChildrenPerChunk` | 原生节点 `prepare()` 之后连续求值 3 个 chunk,子节点 `may_raise_error()` 的调用次数不增加,eager 计数为 0。这就是"原生节点的标志为 false,不再遍历子树" |
| `unpreparedNativeNodeDecidesItsGateOnTheFirstChunk` | 没有 prepare 的节点在第 1 个 chunk 算一次,第 2、3 个 chunk 不再算 |
| `preparedRaisingNodeKeepsTheEagerFirstPath` | Spark 侧:门控子节点会报错的节点 prepare 之后,每个 chunk 仍然先走急切求值(eager 计数为 3,lazy fallback 为 0) |

取红方法:都在新代码上临时改一处,跑 `--gtest_filter="SparkConditionalGateTest*"`,贴出红的输出,恢复后用 `git diff` 确认没有残留。失败原因都是断言里的计数或结果不符,没有一条是编译错误:

1. **恢复 HEAD 的门控写法**:把 6 个 `evaluate_checked` 的门控行改回原来那种每个 chunk 都判断的写法,例如 CASE 改成 `if (chunk != nullptr && spark_hooks::children_may_raise(*this, 0)) { return _evaluate_spark(context, chunk); }`,其余 5 个按各自的门控函数类推。`preparedNative…` 和 `unprepared…` 的 7 种节点都会红,报出调用次数增长。这一项证明新测试抓得住第 4.1 节说的每个 chunk 都要遍历子节点的开销。
2. 删掉任意一个节点 `prepare()` 里的 `_spark_gate.set(...)`,例如 CASE 的:`preparedNative…` 的两种 CASE 会红,因为第一个 chunk 才现算,调用次数会增加。
3. 把任意一个节点 `prepare()` 里的写入改成 `_spark_gate.set(false)`:`preparedRaising…` 里对应的节点会红(eager 计数为 0)。
4. 让 `ConditionalGate::resolve()` 不调用 `set(open)`:`unprepared…` 全红。
5. 把 `ConditionalGate(const ConditionalGate&)` 改成复制原状态:`gateStarts…` 的最后两条断言会红。

§2.6 原有的撤改项仍然适用,不用改写法:
- 第 2 项把门控改成 `if (false && …)`,现在对应的门控是 `UNLIKELY(_spark_gate.maybe_open())`,写成 `if (false && UNLIKELY(...))`,`andSkipsRightWhereLeftIsFalse` 等用例照样会红;
- 第 3 项让 `children_may_raise` 恒返回 false,`coalesce*`、`searchedCase*`、`simpleCase*` 照样会红。现有的 `SparkSelectiveEvalTest` 都不调用 prepare,走的是 `resolve()` 路径,所以它们覆盖的是"没 prepare 时第一个 chunk 现算"这一支。

### 4.6 复测方法(N15 的 A/B 方式,只测 `case_ab`)

1. 先做一次反汇编,不用部署:对新编出来的 `output/be/lib/starrocks_be` 执行
   ```bash
   nm -S -C --defined-only output/be/lib/starrocks_be | grep 'VectorizedCaseExpr<(starrocks::LogicalType)24, (starrocks::LogicalType)7>::\(evaluate_checked\|_evaluate_spark\)'
   objdump -d --no-show-raw-insn -C --start-address=0x<evaluate_checked 地址> --stop-address=0x<地址+大小> output/be/lib/starrocks_be
   ```
   期望结果:
   - `evaluate_checked` 里没有 `call *0x40(%rax)` 这样的循环,也不调用 `Expr::may_raise_error`;
   - 只多一条字节比较,以及一个跳往 `_evaluate_spark` 的冷分支;
   - 大小接近对照的 0x36(允许多出十几个字节);
   - `_evaluate_spark` 是独立的符号。
   
   如果 `evaluate_checked` 仍然很大,先贴出反汇编,不要直接进 A/B。
2. 部署和测量都照 N15:用 `ab-swap-be.sh` 只替换 c6 上的 BE,重启 BE,FE 不动。顺序是 **对照 → 新 5a → 对照 → 新 5a → 对照 → 新 5a**,对照用 `/tmp/b5a-control-be`(源码在容器 `/tmp/b5a-control`,sha256 `c33b33a5…`)。每次部署都核对 sha256 和进程启动时间,部署前先 `--dry-run`;窗口 idle 低于 90% 的作废。
3. 每轮只在原生方言下跑 `case_ab`(`SELECT sum(case when a > 0 then a + 1 else a - 1 end) FROM spark_t3_perf.big`)11 次,样本不足 7 个的作废重跑。按 N14 计算"三次中位数的中位数",慢 2% 以内就通过。
4. 最后把 c6 恢复成新 5a 制品,并核对 sha256。通过之后,按 N16 追加提交:`[Refactor] Decide the Spark hooks of the native expression nodes once at prepare time`。
