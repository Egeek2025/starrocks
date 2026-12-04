# 二期第 5a 批：隔离重构(方案 2)+ 解法 A 覆盖所有扫描

需求负责人 2026-11-15 起草，按 HEAD `cfdbe59aff5` 逐处核对(上游基线 `19dcb0cfb24`)。`$PLAN = handbook/plans/active/2026-11-12-spark42-alignment/`。

依据:
- `README.md`"第 5 批拆分"一节和人的决定(5a/5b 拆分、一期一起收、数组下标用钩子、外表用 Iceberg hadoop catalog);
- `../research/be-isolation-discussion.md`(方案 2、解法 A);
- `batch4-T4.md` 第 1、21 条和 §3.4;
- `review-b3-r1.md` 已知边界第 1 条(WHERE 短路只在 OLAP 扫描上成立)。

本批**不改任何语义**(解法 A 除外)。原生方言下的执行路径必须和基线逐字节一致或可证明等价。

## 0. 结论摘要

- 清单(§1):`git diff 19dcb0cfb24..HEAD` 里非 Spark 命名的原生文件，按处归类:
  - (a) 整段搬进 Spark 包:18 处;
  - (b) 改成钩子调用:40 处，其中 11 处已经是一行钩子，只需收进总入口;
  - (c) 必须留在原生文件:53 处，多数是 AST/算子字段的透传、会话变量、注册行;
  - (d) 和 Spark 无关:9 处，其中 5 处是 glbk 业务 UDF,4 处是原生行为修正。
- 估算原生文件新增行数:BE 从约 2,100 行降到约 350 行;FE(fe-core 主代码加 fe-parser)从约 3,000 行降到约 900 行。以 WP 收尾时的实际 diffstat 为准(§5.1 门禁第 5 条)。
- **测试一条不改**的落法：凡是现有测试引用的符号都保留原名和原头文件，只搬实现。具体是 `MathFunctions::spark_*`、`StringFunctions::spark_*`、`FunctionSet.SPARK_*`、`CollectionElementExpr.SPARK_ARRAY_ACCESS_*`、`selective_eval.h` 的接口和计数器、`SparkRaisingFunctions.*`。C++ 的类成员函数可以定义在另一个 .cpp 里，所以 `MathFunctions::spark_pmod` 的定义可以搬进 Spark 文件，声明、`functions.py` 里的符号名和测试都不用动。
- 解法 A(§3)的通用位置:`PlanFragmentBuilder.createPhysicalPlan` 在翻译之后、`finalizeFragments` 之前加一行钩子，对整棵 PlanNode 树做一次合取项重组。覆盖每个节点的 `conjuncts`,以及 HDFS 系扫描的 `nonPartitionConjuncts`。原来 OLAP 专用的 `extractConjunctsForOlapScan` 删掉，第 1108 行恢复成基线原样。
- 提交(§4):纯搬家、BE 钩子、FE 钩子、解法 A,共 4 个提交;可选再加 1 个 Tool 提交。

## 1. 清单(HEAD `cfdbe59aff5` 的文件:行)

记号:
- 行号都是 HEAD 上的新增行范围(`git diff -U0` 的 `+` 侧);
- "去向"写搬到哪里，以及原生文件里留下什么;
- "派给"一栏:**实**=实施者,**审**=审计代理(Opus)写代码，实施者只编译和测试。
- 新文件和新类名是建议名，审计代理可以改，改了要在交付文件里写明。

### 1.1 BE(`be/src`)

| # | 位置 | 内容 | 类 | 去向、留下什么 | 派给 |
|---|---|---|---|---|---|
| B1 | `exec/aggregator.cpp:46-51` | `ALWAYS_NULLABLE_RESULT_AGG_FUNCS` 加 `spark_avg/spark_sum/spark_percentile_approx` | c | 静态集合在原生 TU 里，只在聚合初始化时查，不在热路径上。三个名字压成一行，注释只留一句"见 spark_aggregate_resolver.cpp" | 实 |
| B2a | `exprs/CMakeLists.txt:41-42` | `glbk_date_core.cpp`、`glbk_functions.cpp` | d | glbk 业务 UDF,与 Spark 无关，见 §7 D1 | — |
| B2b | `exprs/CMakeLists.txt:94-97` | 4 个 `spark_*.cpp` | c | 构建注册行。本批新增的 Spark 文件(§2.2)也加在这里 | 实 |
| B3a | `exprs/agg/array_agg.h:17-18,28,307-318,386-411,533-542,585-594,628-644,746-752` | `ArrayAggAggregateFunctionV2` 的 `SkipNull/IsSet` 模板参数、`keep_value_column_only`、各处 `if constexpr` 分支、`get_name` | c | 这个类是 `final`,状态布局和 `array_agg2` 共用。拆成独立类要复制约 400 行;`if constexpr` 在编译期就消掉了，原生实例化(`SkipNull=false`)的代码和基线相同 | — |
| B3b | `exprs/agg/array_agg.h:657-665` | 窗口函数结果列可空、目标列不可空时取数据列 | b | 目前对原生实例也生效。外面包一层 `if constexpr (SkipNull)`:原生实例的 `is_result_non_nullable()` 恒为 false,这个分支本来就不会进，包上之后原生实例化的代码和基线相同 | 审 |
| B3c | `exprs/agg/array_agg.h:680-744` | collect_set 的浮点去重：`FloatingSetMode`、`mark_floating_set_duplicates`、`normalize_floating_elements` | a | 改成自由模板，搬进 `spark_dialect_kernels.h` 的 `spark_kernels::collect_set_*`;类里只留调用 | 实 |
| B4 | `exprs/agg/factory/aggregate_factory.hpp:53-57,128-157,190-193,402-408` | 5 个 `MakeSpark*` 工厂和 `MakeSparkNullableAggregateFunctionVariadic` | a | 新文件 `exprs/agg/factory/spark_aggregate_factory.hpp`(`struct SparkAggregateFactory`)。原生头里删掉;测试没有引用这些工厂(已 grep 确认) | 实 |
| B5 | `exprs/agg/factory/aggregate_resolver.hpp:194-213` | 成员模板 `add_aggregate_mapping_spark_variadic` | b | 类里只留声明，再加一行 `void register_spark();`。定义搬到 `spark_aggregate_resolver.cpp`:它只在那个 TU 里实例化，可以定义在那里 | 实 |
| B6 | `exprs/agg/factory/aggregate_resolver_others.cpp:37-93,114-120,184-213` | 4 个 Spark Dispatcher;`spark_percentile_approx`、collect_list/collect_set、spark_avg/sum 的注册 | a | 新文件 `exprs/agg/factory/spark_aggregate_resolver.cpp`,里面定义 `AggregateFuncResolver::register_spark()`;`register_others()` 末尾只留一行 `register_spark();`。`_infos_mapping` 的键各不相同，注册顺序不影响结果 | 实 |
| B7a | `exprs/array_element_expr.cpp:29-30,260,269-273` | 构造参数、字段 `_spark_array_access`、从 thrift 读字段 | c | 人定：原生节点上的标志保留 | — |
| B7b | `exprs/array_element_expr.cpp:35-49` | 重写 `may_raise_error()` | b | 改成一行 `return spark_hooks::array_access_may_raise(_spark_array_access) \|\| Expr::may_raise_error();` | 审 |
| B7c | `exprs/array_element_expr.cpp:71-230` | 原生路径被重排进 `if (_spark_array_access == 0)`,新增 Spark 越界逻辑 | b | **原生正文恢复成基线原样**(连缩进和 `DCHECK_EQ` 都恢复)。在基线的 `if (_check_is_out_of_bounds)` 之前插 3 行：`if (_spark_array_access != 0) { return spark_hooks::evaluate_array_element(_spark_array_access, arg0, arg1, num_rows); }`。Spark 的越界检查、null 标记、selection 和结果拼装(基线末尾约 20 行的拼装逻辑复制一份)放进 `exprs/spark_array_access.{h,cpp}` | 审 |
| B8 | `exprs/case_expr.cpp:29,42-64,308-322,326-508` | `evaluate_case_branch`、先急后惰、`_assemble_lazy`、`evaluate_case_lazy`、`evaluate_no_case_lazy` | b | 惰性算法搬进 `exprs/spark_lazy_eval.cpp`,改成自由函数，用 `node->children()`、`node->type()` 访问节点，不需要 friend。原生 `evaluate_checked` 写法见 §2.2 | 审 |
| B9 | `exprs/compound_predicate.cpp:17-18,22,32-122,147-154,168-190,257-264,278-299` | AND/OR 的 `collect_*_rows`、`combine_*`、`_evaluate_lazy`,以及把基线正文提成 `_evaluate_eager` | b | 同 B8 | 审 |
| B10 | `exprs/condition_expr.cpp:17-18,28,38-58,109-117,138-180,306-314,376-444,538-552,595-664` | IFNULL/IF/COALESCE,同上 | b | 同 B8 | 审 |
| B11 | `exprs/expr.h:38,139-150,389-392,405-408` | 虚函数 `may_raise_error()`、`subtree_is_nondeterministic()`、`once_flag` 缓存、`compute_may_raise_error` 声明 | c | 讨论稿已定：这一属性和基类钩子绕不开。必须是虚函数，因为 `ArrayElementExpr` 要重写 | — |
| B12a | `exprs/expr.cpp:537-538,665-668,931-933` | prepare 末尾预热缓存;`may_raise_error()` 本体(`call_once`);JIT 判定加 `\|\| may_raise_error()` | c | 原样保留 | — |
| B12b | `exprs/expr.cpp:43,76,670-717` | `subtree_is_nondeterministic`、`compute_may_raise_error` 的函数体 | b | 函数体搬进 `spark_dialect_hooks.cpp`(§2.2),原生只留 `return spark_hooks::compute_may_raise_error(*this);`。`_is_nondeterministic` 是 protected,没有公开访问器，所以 `subtree_is_nondeterministic` 要么留在 expr.cpp(13 行),要么在 expr.h 加一行访问器;倾向前者，少改一处原生 | 审 |
| B13 | `exprs/function_context.cpp:23,151-156` | `set_error` 里的抑制钩子 | b | 已经是一行钩子，保留;改为调用 `spark_hooks::` 命名空间下的同名函数(可选) | 实 |
| B14 | `exprs/math_functions.cpp:24,32-34,76-170,194-197,466-899,1486-1493` | 一期和 N-B1 加的全部 `MathFunctions::spark_*` 定义(三角、对数、ceil/floor、pmod、shift、decimal_to_integral)和 `LessThanMinusOneCheck` | a | 新文件 `exprs/spark_native_math_functions.cpp`,在里面定义 `MathFunctions::spark_*` 这些成员;`math_functions.cpp` 里的文件内宏(`DEFINE_MATH_UNARY_FN` 等，第 200、258、278 行)复制一份到新文件。声明和 `functions.py` 的符号都不变，测试也不用改 | 实 |
| B15 | `exprs/math_functions.h:205-306` | 上述函数的声明 | c | 测试(`math_functions_test.cpp` 27 处、`spark_ceil_floor_test.cpp` 16 处等)和 `functions.py` 都按 `MathFunctions::` 引用这些声明;改名留到以后，见 §7 D5 | — |
| B16 | `exprs/regexp_split.cpp:70-74`、`regexp_split.h:31-32` | `_pos` 为空指针时的死循环修复 | d | 原生 bug 修复:`regexp_split('abcd','',2)` 原来会一直增长直到内存耗尽。见 §7 D1 | — |
| B17 | `exprs/split_part.cpp:17,192-286` | `split_part_count`、`StringFunctions::spark_split_part` | a | 搬进 `spark_string_functions.cpp`(作为 `StringFunctions` 成员在那里定义)。它用到的 `split_index` 是 split_part.cpp 里的 static 函数，复制一份 `spark_split_index`,不改原生 | 实 |
| B18a | `exprs/string_functions.cpp:2152-2162` | `spark_upper/spark_lower` | c | 依赖本文件内的 `UTF8StringCaseToggleFunction`(第 2056 行),搬走就得把原生模板挪进头文件。只有 11 行，留下 | — |
| B18b | `exprs/string_functions.cpp:52,4291-4358` | `StringFunctions::spark_split` | a | 搬进 `spark_string_functions.cpp`;依赖的 `StringFunctionsState`(头文件)、`RegexpSplit`、`spark_kernels` 都可以 include 到 | 实 |
| B19 | `exprs/string_functions.h:254-256,428-435,482-495` | 三个声明 | c | 理由同 B15 | — |
| B20 | `util/CMakeLists.txt:48` | `java_double_to_string.cpp` | c | 构建注册行 | — |

另有两个新增文件不带 spark 前缀,`exprs/selective_eval.h` 和 `util/java_double_to_string.{h,cpp}`。它们不是原生文件，不会和上游冲突。测试按原名 include 它们，所以**不改名**。

### 1.2 gensrc 与构建

| # | 位置 | 内容 | 类 | 去向、留下什么 | 派给 |
|---|---|---|---|---|---|
| G1a | `gensrc/script/Makefile:50` | `GlbkFunctions.inc` | d | glbk | — |
| G1b | `gensrc/script/Makefile:51-53` | 3 个 Spark `.inc` | c | 注册行;G2b 新增的 `spark_functions.py` 要加进第 55 行的依赖 | 实 |
| G2a | `gensrc/script/functions.py:1521-1542` | glbk 函数段 | d | glbk | — |
| G2b | `gensrc/script/functions.py:1543-1851` | Spark 函数段(156 条) | a | 搬进新文件 `gensrc/script/spark_functions.py`,内容是 `vectorized_functions = [...]`;`functions.py` 末尾留两行 `import spark_functions` 和 `vectorized_functions += spark_functions.vectorized_functions`。fn_id 和符号都不变;要比对 `gen_cpp/opcode/*.inc` 和 `VectorizedBuiltinFunctions.java` 生成前后逐字节相同 | 实 |
| G3 | `gensrc/script/gen_functions.py:236-241,265-267` | 模块名(含 `GlbkFunctions`,以及顺序注释) | c | 注册行 | — |
| G4 | `gensrc/thrift/Exprs.thrift:266-275` | `61: optional i8 spark_array_access` | c | 人定保留原生节点上的标志 | — |
| G5 | `fe/pom.xml`、`fe/settings.gradle.kts`、`fe/fe-core/pom.xml`、`fe/fe-core/build.gradle.kts` | `fe-grammar-spark` 模块 | c | 构建注册 | — |

### 1.3 FE(`fe/fe-core/src/main/java/com/starrocks/` 下省略前缀)

| # | 位置 | 内容 | 类 | 去向、留下什么 | 派给 |
|---|---|---|---|---|---|
| F1 | 内部 SQL 的解析调用，共 22 处，分布在 18 个文件:`alter/AlterJobMgr:419`、`backup/mv/MVRestoreUpdater:87-88`、`catalog/DictionaryMgr:663`、`connector/iceberg/IcebergRewriteDataJob:173,175`、`http/rest/TableQueryPlanAction:230`、`load/DeleteMgr:336`、`qe/ConnectContext:1622`、`qe/SimpleExecutor:251`、`qe/StmtExecutor:3032`、`scheduler/mv/MVRefreshProcessor:493`、`scheduler/mv/MVRefreshSchemaChecker:147`、`sql/analyzer/MaterializedViewAnalyzer:452-453`、`sql/analyzer/mv/IvmRefreshDefinition:48,93-94`、`sql/ast/CreateRoutineLoadStmt:477`、`sql/common/SqlWithIdUtils:110`、`sql/spm/SPMAutoCapturer:114-115`、`sql/spm/SPMPlanner:135,143`、`sql/optimizer/rule/transformation/materialization/MvUtils:554,1469`;另有 `sql/parser/SqlParser:171`(private 改 public) | `SqlParser.parse` 改为 `parseWithStarRocksDialect` 或 `parseOneWithStarRocksDialect` | c(待定) | 内部 SQL 和存储的 SQL 文本都是 StarRocks 语法，不能交给会话方言解析。**副作用**:Trino 会话里这些内部 SQL 也改为直接用 StarRocks 解析(基线是先试 Trino,失败再回退)。见 §7 D2 | — |
| F2 | `catalog/ConnectorView:17,65-76,80` | `parseDefinition`:Spark 会话里把视图文本按 StarRocks 解析 | b | 方法本身保留;判定改成 `SparkDialectHooks.parseViewDefinition(inlineViewDef, sv)`,非 Spark 会话返回 null,null 时走原逻辑 | 实 |
| F3 | `catalog/HiveView:52-60,64` | Trino 视图覆盖 `parseDefinition`;`rollback` 不再改写会话的 `sql_dialect` | d | 原生行为修正。基线的 `rollback` 会 `setSqlDialect("starrocks")`,改的是会话变量本身。见 §7 D1 | — |
| F4a | `catalog/FunctionSet:403-486,713-714,1003` | `SPARK_*` 常量、`SPARK_CURRENT_USER` 及其非确定函数登记 | c | 测试引用 `FunctionSet.SPARK_*` 40 多处;这是一段连续代码块，升级冲突很小。`SPARK_CURRENT_USER` 还要给原生 `AstBuilder` 用(F43) | — |
| F4b | `catalog/FunctionSet:833-834` | 不折叠 NULL 参数名单里的 `SPARK_DECIMAL_CHECK/DIV_CHECK` | b | 改为 `.addAll(SparkFunctionNames.NULL_ARG_NO_FOLD)`(新常量放在 Spark 包里) | 实 |
| F4c | `catalog/FunctionSet:824-832` | 同一名单里的 glbk 函数(`gl_*`、`decode`) | d | glbk | — |
| F4d | `catalog/FunctionSet:1403-1455` | collect_list/collect_set、spark_avg/sum、percentile_approx 的 builtin 注册 | a | 新类 `connector/parser/spark/function/SparkAggregateBuiltins.register(Consumer<Function> addBuiltin)`;原生只留一行 `SparkAggregateBuiltins.register(this::addBuiltin);`,`addBuiltin` 的可见性不用改 | 实 |
| F5 | `planner/expression/ExprToThrift:353-355` | 序列化 `spark_array_access` | c | 字段透传 | — |
| F6 | `qe/ConnectContext:245-248,1320-1327` | `metadataNameCaseInsensitive` 字段 | c | 语句级的会话状态，只能放在 ConnectContext | — |
| F7 | `qe/SessionVariable:923-943,2942-2970,5485-5564` | 9 个 `spark_*` 会话变量 | c | `@VarAttr` 字段必须在 SessionVariable 里 | — |
| F8 | `qe/SetExecutor:40,93-96` | `SparkSetStmt.beforeExecute` | b(已就位) | 保留 | — |
| F9 | `server/MetadataMgr:70,265-280,543-559` | 库名、表名不区分大小写的回退查找 | b | `getDbExact/getTableExact` 的拆分保留(只是把基线方法体挪了位置);回退逻辑搬进 `SparkCaseInsensitiveNames.resolveDb/resolveTable(context, catalog, name, lookup)`,lookup 用 lambda 传入。原生每处只留 3 行 | 实 |
| F10 | `sql/StatementPlanner:40,142-143` | `SparkCaseInsensitiveNames.bind` | b(已就位) | 保留 | — |
| F11 | `sql/analyzer/Analyzer:17,114,202-217` | 绑定 Spark 语句的别名不区分大小写，并在结束时恢复 | b | 别名的保存和恢复也收进 `SparkCaseInsensitiveNames.bind(context, statement)` 返回的 Scope;原生改回成基线那一行，外面包一个 try-with-resources | 实 |
| F12a | `sql/analyzer/DecimalV3FunctionAnalyzer:73-74` | 集合里加 collect_list/collect_set | c | 原生集合里的两项 | — |
| F12b | `sql/analyzer/DecimalV3FunctionAnalyzer:109-120` | 两个 Spark 函数名集合 | a | 搬进 `SparkDecimalFunctions` | 实 |
| F12c | `sql/analyzer/DecimalV3FunctionAnalyzer:130-153,316-329,428-433,528-531,610-724` | to_char、avg/sum 返回类型、ceil/floor、decimal_check、pmod、remainder、cast_integral、decimal_to_integral 的分支 | b | 三个钩子:`SparkDecimalFunctions.normalizeArgTypes(fnName, argTypes)`(返回 null 表示不处理)、`rectifyAggReturnType(fn, argType)`、`rectifyFunction(fn, fnName, argumentTypes)`。每个钩子先判 `fnName.startsWith("spark_")`,原生函数名一次字符串前缀比较就直接返回。else-if 链的骨架见 §2.3 | 实(审复核) |
| F13a | `sql/analyzer/ExpressionAnalyzer:160-186,432-447,2935-2957` | `analyze*`/`bottomUpAnalyze`/`analyzeExpression` 改为返回 `Expr` | c | 结构性契约："分析可能替换根节点"。原生方言下返回的就是传入的节点，等价 | — |
| F13b | `ExpressionAnalyzer:457-489` | `bottomUpAnalyze` 里的 Spark 分支:SlotRef 回退、日期算术、Spark CAST、IN 改写、`rewriteAfterAnalyze` | b | 两个钩子:`SparkDialectHooks.beforeVisit(expr, scope, bridge)`、`afterVisit(expr, scope, bridge)`,返回替换后的节点，不替换时返回 null 或原节点。门控是 `expr.getDialectContext() == null` 且不是带 fallback 的 SlotRef,满足就直接返回。子节点替换的循环(450-456 行)属于 F13a | 审 |
| F13c | `ExpressionAnalyzer:492-542` | `sparkFallback`、`rewriteAfterAnalyze`、`rewriteSparkStructSubscript` | a | 搬进 `SparkExpressionAnalysis`(新类，放在 `connector/parser/spark`) | 实 |
| F13d | `ExpressionAnalyzer:628-631,660-663,1301-1303,1339-1341,1363-1365,1401-1404,2242-2245` | `visitArrayExpr/MapExpr/CompoundPredicate/BinaryPredicate/ArithmeticExpr/InPredicate/CaseWhen` 开头的 `if (SparkSemantics.of(node) != null) analyzeSparkX(node);` | b(已就位) | 目标改成 `SparkExpressionAnalysis.analyzeX(node)` | 实 |
| F13e | `ExpressionAnalyzer:725-803,808,816` | `visitCollectionElementExpr` 里的从 0 起下标、element_at、elt、struct['field'] | b | `SparkDialectHooks.analyzeCollectionElement(node, scope, arithmetic -> visitArithmeticExpr(arithmetic, scope))`,返回 true 表示 Spark 已经处理完(比如 struct 按名访问)。原生的数组、map、struct 三个分支恢复成基线原样;808、816 两行的 `structType` 局部变量也恢复 | 审 |
| F13f | `ExpressionAnalyzer:887-1298` | Spark 类型推导整块(`analyzeSparkArithmetic` … `sparkDataDiffTypes`) | a | 整块搬进 `SparkExpressionAnalysis`,都是 static 方法。已核对：这一块不访问 Visitor 的状态(没有 `session`、`visit(`) | 实 |
| F13g | `ExpressionAnalyzer:1533-1542` | LIKE 操作数隐式转成 STRING | b | `SparkDialectHooks.analyzeLike(node, bridge)` 一行 | 实 |
| F13h | `ExpressionAnalyzer:1610-1614` | `visitCastExpr` 加 `\|\| cast.getTargetTypeDef() == null` | c(待定) | 这一条对原生无条件生效。改成只对 Spark 生效之前，先要确认 `SparkTypeCoercion#castTo` 插进来的 CastExpr 都带 dialectContext。见 §7 D8 | 审(只评估) |
| F13i | `ExpressionAnalyzer:1639-1644` | `BusinessUdfAliasRewriter.rewriteInPlace` | d | glbk,不分方言 | — |
| F13j | `ExpressionAnalyzer:1717-1771` | Spark 函数参数分析、`rewriteInPlace` 后重访、`checkAligned`、按钉住的返回类型解析、`[UNRESOLVED_ROUTINE]` | b | `SparkDialectHooks.rewriteFunctionCall(node, bridge)`(返回 true 时重访)、`resolvePinned(node, fnName, argumentTypes)`(没钉住时返回 null)、`unresolvedMessage(node, msg)` | 审 |
| F13k | `ExpressionAnalyzer:1781-1826` | `isCollectSetWithDedupNan`、`sparkRewriteContext`、`analyzeTree` | b | Visitor 里只留一个工厂方法，构造 `SparkAnalysisBridge`(包装 `visit`、`analyzeTree` 和 session);`SparkFunctionRewriter.Context` 由 bridge 实现;`isCollectSetWithDedupNan` 搬到 Spark 包 | 审 |
| F13l | `ExpressionAnalyzer:2032-2034,2048-2051,2055-2061` | 聚合检查里 collect_list/collect_set 的 case、ORDER BY 限制 | b | case 标签留在原生(c 性质，2 行);两段条件改成 `SparkAggregateAnalysis.checkCollect(fnName, node, start)` | 实 |
| F13m | `ExpressionAnalyzer:2088-2095` | named_struct 重名字段的提示 | b | `SparkDialectHooks.decorateMessage(node, message)` | 实 |
| F13n | `ExpressionAnalyzer:2303-2312` | `AnalyticExpr.syncWithChildren` | b | 改成一行 `SparkDialectHooks.beforeAnalytic(node);` | 实 |
| F13o | `ExpressionAnalyzer:2348-2353` | `SPARK_CURRENT_USER` 信息函数 | c | 信息函数要在分析期折叠，而 Spark 视图存下来的文本由原生解析器读回(F43)。6 行 | — |
| F14 | `sql/analyzer/Field:219-222` | `relationAlias == null` 时 `matchesPrefix` 返回 false | d | 原生空指针防护(DUAL 的匿名字段)。见 §7 D1 | — |
| F15a | `sql/analyzer/FunctionAnalyzer:1017-1018` | `typeof` 的类型名 | c | 一行三元表达式 | — |
| F15b | `FunctionAnalyzer:1303-1307,1343-1344` | collect_set 的状态布局只收值列;ARRAY_AGG 分支加两个名字 | c | 原生分支里的条件，拆出去反而要多一层调用 | — |
| F15c | `FunctionAnalyzer:1375-1388,1399-1416` | collect 的返回类型、collect_set 必去重、percentile_approx 的签名 | b | `SparkAggregateAnalysis.rectifyCollect(...)`、`rectifyPercentileApprox(...)` | 实 |
| F15d | `FunctionAnalyzer:39,42,1470-1533` | `getPinnedSparkFunction`、`bindPinnedSparkDecimalArgs` | a | 搬进 `SparkFunctionResolution`(static) | 实 |
| F16a | `sql/analyzer/InsertAnalyzer:848-861` | `canonicalTargetRef` | a | 搬进 `SparkCaseInsensitiveNames` | 实 |
| F16b | `InsertAnalyzer:898-901` | 调用处 | b | 一行 | 实 |
| F17 | `sql/analyzer/PlannerMetaLocker:27,130-134` | bind | b(已就位) | 保留 | — |
| F18a | `sql/analyzer/QueryAnalyzer:656-668,714,802,815` | CTE、View、ConnectorView 上带时间旅行子句时报错 | d | 对原生方言也生效:基线里这些关系上的 `FOR VERSION AS OF` 不检查。见 §7 D1 | — |
| F18b | `QueryAnalyzer:830` | 表上的检查改用 `hasTemporalClause` | c | 多认 Spark 解析器直接放进来的 period 对象。审计代理要确认原生 AstBuilder 在这一行之前不会设置 `queryPeriod` 对象，否则原生行为会变 | 审(只核对) |
| F18c | `QueryAnalyzer:47-49,790-792,2631-2636` | `SparkCaseInsensitiveNames.writeBack` | b(已就位) | 保留 | — |
| F18d | `QueryAnalyzer:1698-1710,2651-2665` | VALUES 行保存分析后的节点;`analyzeExpression` 返回节点 | c | 同 F13a 的契约 | — |
| F18e | `QueryAnalyzer:1812-1824` | PIVOT 重写时保留 Spark 的额外参数 | b | `SparkDialectHooks.pivotArguments(originalCall, caseWhen)` | 实 |
| F18f | `QueryAnalyzer:1858-1865` | explode/posexplode | b(已就位) | 保留 | — |
| F19a | `sql/analyzer/SelectAnalyzer:301-304` | 优先用解析器算好的 `outputName` | c | 1 个分支,AST 字段的消费方 | — |
| F19b | `SelectAnalyzer:35,311-329` | 日期算术和 fallback 的列名 | b | `SparkOutputNaming.selectItemName(item, originalExpr, fallbackSlot, name)`(这个类已经存在) | 实 |
| F19c | `SelectAnalyzer:516,527,574-575,647,770,1005-1006` | 用上分析返回的节点 | c | 同 F13a | — |
| F20 | `sql/analyzer/SetStmtAnalyzer:33,78,288-321` | 规范化 spark_version、spark_ansi_enabled、spark_time_parser_policy 的取值 | b | `SparkConfMapper.normalizeSetValue(variable, resolvedExpression)`,返回新表达式或原表达式 | 实 |
| F22 | `sql/ast/SelectListItem:38-44,54-57,62,73,87-88,122-133` | `outputName`、`outputNameOperands` | c | AST 字段 | — |
| F23 | `sql/ast/TableFunctionRelation:46-56,84-91` | `SparkGenerator` 标记 | c | AST 字段 | — |
| F24 | `sql/ast/expression/AnalyticExpr:251-258` | `syncWithChildren` 改成 public | c | 可见性 | — |
| F25 | `sql/ast/expression/FunctionCallExpr:43,49,69-80,89-125,237-239,249-250,295-298` | `sparkPinnedReturnType`、`sparkTryForm`、`isSparkDialect/getSparkSemantics` | c | AST 字段和拷贝构造。`isSparkDialect` 等 3 个访问器可以改成 `SparkSemantics.of(call)`,从而去掉 AST 对 Spark 包的 import;但测试有引用,5a 不动 | — |
| F26 | `sql/ast/expression/SlotRef:69-77,169-170,229-243` | `sparkFallback` | c | AST 字段 | — |
| F27 | `sql/optimizer/operator/scalar/CallOperator:58-62,95-108,260` | `sparkDialect` 标记 | c | 算子字段 | — |
| F28 | `sql/optimizer/operator/scalar/CollectionElementOperator` 全部 7 处 | `sparkArrayAccess` | c | 人定保留标志;hash 对 kind 0 不变(有测试固定) | — |
| F29 | `sql/optimizer/rewrite/BaseScalarOperatorShuttle:70-71,77` | 透传两个字段 | c | 透传 | — |
| F30 | `sql/optimizer/rewrite/ScalarOperatorEvaluator:27,181-187` | `SparkConstantFolding.fold` | b(已就位) | 保留 | — |
| F31 | `sql/optimizer/rewrite/ScalarOperatorFunctions:96,1565-1583` | `@ConstantFunction` spark_lower/upper/bool_to_string | a | 新类 `SparkConstantFunctions`;`ScalarOperatorEvaluator` 第 80-84 行扫描的类列表加上它(1 行，属于注册) | 实 |
| F32a | `sql/optimizer/rule/transformation/MultiDistinctByCTERewriter:28-29,245-249` | 分派到 Spark 去重 | b | 保留分支，调用 Spark 类 | 实 |
| F32b | `MultiDistinctByCTERewriter:313-408` | `buildSparkDistinctAggCTEConsume` | a | 搬进 `SparkDistinctAggRewriter.build(...)`。它用到的私有方法 `buildCteConsume` 通过 `BiFunction` 参数传入，不改可见性 | 实 |
| F33a | `RewriteMultiDistinctRule:110-122` | `isSparkDistinctAggregate` 等 | a | 搬进 `SparkAggregates`(测试没有引用) | 实 |
| F33b | `RewriteMultiDistinctRule:71-78,161-171` | 两处分派 | b | 保留分支，调用 Spark 类 | 实 |
| F34 | `SplitAggregateRule:181-190` | 不能两阶段的 distinct 名单加 3 个 Spark 名 | b | `\|\| SparkAggregates.isTwoStageUnsafeDistinct(fnName)` | 实 |
| F35 | `SplitTwoPhaseAggRule:145-149` | avg 分支加 spark_avg,构造时用原函数名 | c | 对 AVG 等价(`fnCall.getFnName()` 就是 avg) | — |
| F36 | `rule/tree/PushDownNonGroupedAggregateBelowUnion:87` | 集合里加两个名字 | c | 1 行 | — |
| F37a | `rule/tree/exprreuse/ScalarOperatorsReuse:25,118-126` | `allowThrowException` 加 Spark ANSI | b(已就位) | 保留 | — |
| F37b | `ScalarOperatorsReuse:215` | 透传 `sparkArrayAccess` | c | 透传 | — |
| F38 | `rule/tree/lowcardinality/DecodeContext:337-338` | 透传 | c | 透传(低基数改写不能丢标志) | — |
| F39 | `sql/optimizer/transformer/SqlToScalarOperatorTranslator:408,756` | 透传两个字段 | c | 透传 | — |
| F40 | `sql/optimizer/validate/DistinctAggChecker`(新文件，在原生包里,1-133 行) | Spark DISTINCT 防护 | a | 搬到 `connector/parser/spark/plan/SparkDistinctAggChecker`。测试 `DistinctAggGuardTest` 不按类名引用它 | 实 |
| F41 | `sql/optimizer/validate/PlanValidator:63-64` | 注册检查器 | c | 注册行 | — |
| F42a | `sql/optimizer/validate/TypeChecker:34,64,407-493` | Spark percentile_approx 的参数检查 | a | 搬进 `SparkPercentileApproxChecks`(static) | 实 |
| F42b | `TypeChecker:545-552` | switch 里的 case | b | case 留在原生，只调 Spark 类 | 实 |
| F43 | `sql/parser/AstBuilder:8195-8199` | 原生解析器读回 `SPARK_CURRENT_USER()` | c | Spark 视图存的文本由原生解析器解析 | — |
| F44 | `sql/parser/SqlParser:22,85-86` | 方言分派到 `SparkDialect.INSTANCE` | c | 注册行 | — |
| F45 | `sql/plan/PlanFragmentBuilder:60,1108,1147-1186` | `extractConjunctsForOlapScan` | b | 由解法 A 取代:第 1108 行恢复成 `Utils.extractConjuncts(node.getPredicate())`,1147-1186 行删掉，新增一行钩子(§3) | 审 |
| F46 | `sql/plan/ScalarOperatorToExpr:243` | 透传 `sparkArrayAccess` | c | 透传 | — |

`connector/parser/udf/BusinessUdfAliasRewriter.java`、`OracleDateFormat.java`(glbk),以及 `sql/parser/dialect/SqlDialect.java`、`DialectDowngradePolicy.java`(方言框架)是新增文件，不是原生文件，不计入上表。

### 1.4 fe-parser(`fe/fe-parser/src/main/java/com/starrocks/sql/ast/`)

| # | 位置 | 内容 | 类 | 理由 |
|---|---|---|---|---|
| P1 | `ParsedDialect.java`(新) | 枚举 | c | 语句要记住是哪个解析器产生的，原生 `Analyzer` 读它 |
| P2 | `StatementBase:62-65,121-128` | `parsedDialect` | c | AST 字段 |
| P3 | `expression/ArithmeticExpr:55-64,93-123` | 4 个方言标记 | c | AST 字段(合并进 dialectContext 是可选项，见 §7 D7) |
| P4 | `expression/CastExpr:35-37,80,108-115` | `tryCast` | c | AST 字段 |
| P5 | `expression/CollectionElementExpr:26-54,77-81,107-146` | 下标从 0 起、element_at、elt、`sparkArrayAccess` 常量 | c | AST 字段;测试引用常量 |
| P6 | `expression/Expr:69-74,104-112` | `dialectContext` | c | 所有 Spark 节点信息都挂在这个唯一的通用槽位上 |
| P7 | `expression/IntLiteral:41-49,150-160` | `foldedConstant` | c | AST 字段 |

### 1.5 规模

| 类 | BE | gensrc/构建 | FE + fe-parser | 合计 |
|---|---|---|---|---|
| (a) 整段搬家 | 6 | 1 | 11 | **18** |
| (b) 钩子(含已就位 11 处) | 9 | 0 | 31 | **40** |
| (c) 必须留下 | 10 | 4 | 39 | **53** |
| (d) 与 Spark 无关 | 2 | 2 | 5 | **9** |

几个看起来很大的项，其实主要是 (a):
- `ExpressionAnalyzer` +799:412 行是 F13f 整块搬走，55 行是 F13c;剩下约 330 行里，F13a 的返回值契约约 40 行，其余改成 13 个钩子调用;
- `DecimalV3FunctionAnalyzer` +178:约 160 行进 Spark 类;
- `MultiDistinctByCTERewriter` +104:96 行搬走;
- `DistinctAggChecker` +133:整个文件搬走;
- `TypeChecker` +97:87 行搬走。

## 2. 钩子设计

### 2.1 原则

- 原生文件里每处钩子最多 3 行:`if (门控) { return/调用 Spark 总入口; }`。门控必须是一次字段读或一次字符串前缀比较，原生方言下不进 Spark 代码。
- FE 钩子都是 `static` 方法，编译成 invokestatic,会被 JIT 内联，没有虚调用。它们只在分析期或规划期执行，不在每行数据上执行。
- BE 钩子要么只在每个 chunk 上判断一次(条件表达式、数组下标)，要么只在冷路径上执行(`set_error` 只在出错时走到，聚合注册只在启动时做)。逐行循环里不加任何判断。
- 原生正文尽量恢复成基线原文，这样 `--color-moved` 能把它们标成"移动"或"未改"。

### 2.2 BE 总入口:`be/src/exprs/spark_dialect_hooks.{h,cpp}`

```cpp
namespace starrocks::spark_hooks {
// expr.cpp(B12b)
bool compute_may_raise_error(const Expr& expr);   // 原 Expr::compute_may_raise_error 的函数体,只用公开访问器
// array_element_expr.cpp(B7b/B7c),实现放在 spark_array_access.cpp
inline bool array_access_may_raise(int8_t kind) { return kind == 1 || kind == 3 || kind == 4 || kind == 5; }
StatusOr<ColumnPtr> evaluate_array_element(int8_t kind, const ColumnPtr& arg0, const ColumnPtr& arg1, size_t num_rows);
// 条件表达式(B8–B10)。模板只放在头文件里，惰性算法本体是非模板函数，放在 spark_lazy_eval.cpp
template <class Eager> StatusOr<ColumnPtr> evaluate_and(const Expr* node, ExprContext*, Chunk*, Eager&& eager);
template <class Eager> StatusOr<ColumnPtr> evaluate_or(const Expr* node, ExprContext*, Chunk*, Eager&& eager);
template <class Eager> StatusOr<ColumnPtr> evaluate_ifnull(const Expr* node, ExprContext*, Chunk*, Eager&& eager);
template <class Eager> StatusOr<ColumnPtr> evaluate_if(const Expr* node, ExprContext*, Chunk*, Eager&& eager);
template <class Eager> StatusOr<ColumnPtr> evaluate_coalesce(const Expr* node, ExprContext*, Chunk*, Eager&& eager);
template <class Eager> StatusOr<ColumnPtr> evaluate_case(const Expr* node, ExprContext*, Chunk*, bool has_case_expr,
                                                         bool has_else_expr, Eager&& eager);
// function_context.cpp(B13):沿用 spark_error_suppression.h 里的 spark_suppress_function_context_error
} // namespace starrocks::spark_hooks
```

每个 `evaluate_*` 模板的实现就是现在的 `evaluate_eager_or_lazy(node, true, eager, [&]{ return lazy_xxx(node, ctx, chunk); })`。`evaluate_eager_or_lazy` 和计数器留在 `selective_eval.h`,测试照旧引用。

原生条件表达式改成这样(以 AND 为例):

```cpp
StatusOr<ColumnPtr> evaluate_checked(ExprContext* context, Chunk* ptr) override {
    if (ptr != nullptr && _children[1]->may_raise_error()) {   // Spark ANSI, see exprs/spark_dialect_hooks.h
        return spark_hooks::evaluate_and(this, context, ptr, [&] { return _evaluate_eager(context, ptr); });
    }
    return _evaluate_eager(context, ptr);
}
// _evaluate_eager:基线 evaluate_checked 的正文原样搬过来
```

各节点的门控条件：判断哪些子节点 `may_raise_error()`,沿用现在代码里的写法:
- AND/OR/IFNULL 看 `_children[1]`;
- IF 看 `_children[1] || _children[2]`;
- COALESCE 看 `i > 0` 的子节点;
- CASE 看全部子节点。

**原生方言零开销**:
- `may_raise_error()` 是虚调用，但每个 chunk 只调一次(4096 行一次)。返回的是缓存值：缓存在 prepare 末尾就算好了，`std::call_once` 的快路径只是一次 acquire load。
- 原生方言下不会有 eval_mode 函数，`compute_may_raise_error` 恒为 false,门控分支总是不进，CPU 很容易预测。
- 逐行循环和基线完全相同。
- 数组下标只多一次 int8 比较，也是每个 chunk 一次。
- `set_error` 的钩子只在报错时执行，读的是一个 thread_local 计数。

### 2.3 FE 总入口:`connector/parser/spark/SparkDialectHooks.java`

```java
public final class SparkDialectHooks {
    // ExpressionAnalyzer(F13b/e/g/j/k/m/n)
    public static Expr beforeVisit(Expr expr, Scope scope, SparkAnalysisBridge bridge);   // null = 不替换
    public static Expr afterVisit(Expr expr, Scope scope, SparkAnalysisBridge bridge);    // 返回 expr = 不替换
    public static boolean analyzeCollectionElement(CollectionElementExpr node, Scope scope,
                                                   Consumer<ArithmeticExpr> analyzeArithmetic); // true = 已处理完
    public static void analyzeLike(LikePredicate node, SparkAnalysisBridge bridge);
    public static boolean rewriteFunctionCall(FunctionCallExpr node, SparkAnalysisBridge bridge); // true = 重访
    public static Function resolvePinned(FunctionCallExpr node, String fnName, Type[] argumentTypes); // null = 未钉住
    public static String unresolvedMessage(FunctionCallExpr node, String msg);
    public static String decorateMessage(FunctionCallExpr node, String msg);
    public static void beforeAnalytic(AnalyticExpr node);
    // 其他分析器(F2、F18e)
    public static ParseNode parseViewDefinition(String text, SessionVariable sv);         // null = 非 Spark
    public static List<Expr> pivotArguments(FunctionCallExpr original, Expr measure);
    // 规划(解法 A,F45)
    public static void groupRaisingConjuncts(ExecPlan plan);
}
public interface SparkAnalysisBridge extends SparkFunctionRewriter.Context { /* 由 Visitor 用 lambda 构造 */ }
```

- 门控:
  - 表达式级钩子先判 `expr.getDialectContext() == null`(SlotRef 另判 `getSparkFallback() == null`);
  - 函数级钩子先判 `node.isSparkDialect()`;
  - DecimalV3 钩子(F12c)先判 `fnName.startsWith("spark_")`;
  - 解法 A 先判 `skipConditionalReuse(sessionVariable)`,也就是一次字符串比较加一次快照读取。
- 已有的扩展点照常使用:`SqlDialect`/`SparkDialect.INSTANCE`(解析)、`ScalarOperatorEvaluator` 里的 `SparkConstantFolding.fold`(常量折叠)、`SparkCaseInsensitiveNames.bind`(名称解析)、`SparkSetStmt.beforeExecute`(SET),都不再另包一层。新钩子集中放在 `SparkDialectHooks`,不另建接口，也不用 SPI。
- DecimalV3 的 else-if 链(F12c)按下面的骨架改，实施者照着改即可:

```java
} else if (SparkDecimalFunctions.handles(fnName, argumentTypes)) {   // 只对 spark_* 返回 true
    newFn = SparkDecimalFunctions.rectifyFunction(fn, fnName, argumentTypes);
} else if (FunctionSet.ARRAY_DECIMAL_FUNCTIONS.contains(fnName)) {   // 原生分支,原样不动
```

  要保证 Spark 分支在链中的位置和现在一样，都在 `getFunctionOfRound` 之后、`ARRAY_DECIMAL_FUNCTIONS` 之前。`SPARK_TO_CHAR` 那一支在链尾，也收进 `handles`。

### 2.4 数组下标(人定)

- 原生节点上的标志全部保留：thrift 字段 61、`CollectionElementExpr`/`CollectionElementOperator` 的字段，以及 5 处透传(F5、F28、F29、F37b、F38、F39、F46)。
- BE 越界逻辑外置到 `spark_array_access.cpp`。原生节点里只留 B7c 的 3 行和 B7b 的 1 行。
- 不改写成新函数。这样复杂类型的子字段裁剪、低基数解码(DecodeContext 透传)都能保留。

## 3. 解法 A:覆盖所有扫描

### 3.1 现状为什么报错(已读代码并实测确认)

- **VALUES**:`EXPLAIN select x from values (0),(5) t(x) where x <> 0 and 10 div x > 1` 在本机 SR(Spark ANSI)上的计划是 `1:SELECT predicates: 1: x != 0, spark_int_divide(10, CAST(1: x AS BIGINT), 1) > 1`,上面是 `0:UNION`。实际执行报 `[DIVIDE_BY_ZERO]`。原因：`visitPhysicalFilter`(PlanFragmentBuilder:3766)用 `Utils.extractConjuncts` 把谓词拆成两个独立的合取项。BE 的 `ExecNode::eval_conjuncts`(exec_node.cpp:693)对每个合取项都在整个 chunk 上求值：非 eager 路径是先逐项求值、最后合并 filter;eager 路径只在能剪掉 80% 以上的行、且剩余不少于 1024 行时才中途剪 chunk。所以 `10 div x` 会算到 x=0 的那一行。
- **OLAP**:只有 OLAP 走 `extractConjunctsForOlapScan`(1160 行),把 `[max(0,first-1)..last]` 合成一个 AND。实测 `spark_t3_perf.big` 的计划是 `PREDICATES: (1: a != 0) AND (spark_int_divide(...) > 1), 2: b > 3`。
- **外表**:
  - Iceberg(1700-1705 行)、DeltaLake、Paimon、ODPS、Kudu、Mysql、ES、JDBC、TableFunctionTableScan、SchemaScan 都是直接 `Utils.extractConjuncts`;
  - Hive、Hudi、File、DeltaLake、Kudu 发给 BE 的合取项是 `HDFSScanNodePredicates.nonPartitionConjuncts`(`HdfsScanNode.setNonPartitionConjunctsToThrift`,HdfsScanNode.java:276),同样是拆开的列表;
  - BE 的 parquet 读取器在 `group_reader.cpp:280` 用 `eval_conjuncts_into_filter` 对整个 chunk 逐项求值;
  - 所以第 1 条在外表上会报错。
- **min/max 合取项不受影响**:`OptExternalPartitionPruner.addMinMaxConjuncts`(577 行)只收"列 op 常量"形式的谓词，不会含报错函数。
- **JDBC/MySQL/ODPS**:`ExternalTablePredicateExtractor.CanFullyPushDownVisitor` 不接受 `CallOperator`,所以 `spark_*` 不会推到远端;它们留在扫描上方的 Filter(SELECT 节点)里，由本解法覆盖。守卫 `x <> 0` 会推到远端执行。
- **第 21 条**(`where case when x = 0 then false else 10 div x > 1 end`):VALUES 上实测返回 `[5]`,计划是一个 `if(1: x = 0, FALSE, ...)` 合取项，本来就是一项，BE 惰性求值正确。`SimplifyCaseWhenPredicateRule` 只反演分支是常量的 CASE(`InvertedCaseWhen`),这一条的 ELSE 不是常量，不会被拆。外表上的现状要在 WP4 里实测;它作为回归用例，保证解法 A 不会把它拆开。

### 3.2 通用位置

- 在 `PlanFragmentBuilder.createPhysicalPlan`(282-292 行)里，`createOutputFragment(...)` 之后、`finalizeFragments(...)` 之前加一行：`SparkDialectHooks.groupRaisingConjuncts(execPlan);`。
- 实现放在新类 `connector/parser/spark/plan/SparkConjunctGrouping`,遍历 `execPlan.getFragments()` 的整棵 PlanNode 树：
  1. 对每个 `PlanNode.getConjuncts()`(`List<Expr>`,就地替换)重组。包括各种扫描、SelectNode、聚合的 HAVING、Repeat、TableFunction 等;
  2. 对 `HdfsScanNode`、`HudiScanNode`、`DeltaLakeScanNode`、`FileTableScanNode`、`KuduScanNode` 的 `getScanNodePredicates().getNonPartitionConjuncts()` 也重组。审计代理要列出全部用 `setNonPartitionConjunctsToThrift` 的节点;
  3. JDBC/MySQL 在 visit 阶段已经把合取项转成远端 filter 字符串并清空(`JDBCScanNode.createJDBCTableFilters`),这里遍历到时是空列表，什么也不做。
- 为什么选这个位置：在 ScalarOperator 层重组没用，后面各个 `Utils.extractConjuncts` 会把嵌套的 AND 再拍平;而合取项转成 Expr 的地方分散在 16 个 visit 方法和 `prepareCommonExpr` 里。在 Expr 层做一次后处理，原生只加 1 行，并且覆盖全部节点类型。
- 门控：先判 `SparkRaisingFunctions.skipConditionalReuse(execPlan.getConnectContext().getSessionVariable())`,不满足就直接返回。原生方言和 Spark LEGACY 下，计划和基线逐字节相同。
- 判定"报错项"用 Expr 层的 `SparkRaisingFunctions.containsRaisingFunction(Expr)` 和 `isRaisingArrayAccess`(都已存在，测试有引用)。审计代理要用单测确认，它在 `ScalarOperatorToExpr` 生成的执行期 Expr 上判定正确，比如 eval_mode 字面量的类型是 TINYINT。
- MV 维护计划(`createPhysicalPlanForMV`)不走这条路径，登记为边界。

### 3.3 重组规则

设合取项列表为 `c[0..n-1]`,按优化器给出的顺序。`first` 是第一个报错项的位置,`last` 是最后一个报错项的位置。

1. 没有报错项：不变。
2. 合并：用 `c[0..last]` 构造一个 `CompoundPredicate(AND)` 链，左结合，保持原顺序，类型设为 BOOLEAN。
3. 守卫复制:`c[0..first-1]` 里的每一项(都不含报错函数)各复制一份(`clone()`),作为独立合取项放在列表最前面。
4. `c[last+1..]` 保持独立，放在合并项后面。
5. 结果是 `[c0', …, c(first-1)', AND(c0..c_last), c(last+1), …]`。

- **为什么只复制 `first` 之前的项**:复制出来的守卫 g 会在存储层或扫描早期先执行，提前去掉 g 为 FALSE 或 NULL 的行。如果 g 排在某个报错项 r 后面，这一行在合并的 AND 里本来会先算 r 并报错;提前去掉之后就不报了，等于把 Spark 的报错吞掉。所以只有排在所有报错项之前的守卫能复制。报错项之间夹着的非报错项不复制，只留在合并项里;它们失去下推，登记为边界。讨论稿原来写的是"段内的守卫都复制",这里收窄了，见 §7 D3。
- 合并范围从第 0 项开始，而不是 `first-1`:优化器排出来的顺序里，守卫不一定紧挨着报错项，从第 0 项开始就把所有前缀守卫都放进了 AND。有了复制，前缀守卫照样能下推，不损失分区裁剪和 zone map。

### 3.4 内表的守卫怎样照常下推

- 守卫的副本是 `OlapScanNode.conjuncts` 里的独立合取项。BE 的 `OlapScanConjunctsManager` 照常把"列 op 常量"形式的副本规范化成存储层的 ColumnPredicate,用于 zone map、bitmap、bloom filter 和短键。
- 合并项是含函数的复合谓词，不能下推，进 `not_push_down_conjuncts`(olap_chunk_source.cpp:839),读出数据后由惰性 AND 求值。
- 分区裁剪和 tablet 裁剪在优化器里用 ScalarOperator 做，早于本后处理，不受影响。现有测试 `testPartitionPredicateStillPushedDownWithRaisingConjunct` 断言 `partitions=1/2`,并断言有一个不属于"守卫加除法"组合的合取项含 `dt = 5`。按新规则 `dt = 5` 有副本，这个测试照常通过，不用改。
- 运行期证据：同一条 SQL 的 profile 里，`OLAP_SCAN` 的 `PushdownPredicates` 不少于 1,`RawRowsRead` 小于全表行数(在 `spark_t3_perf.big` 上用一个能被 zone map 过滤的守卫，例如 `a > 99999990`)。

### 3.5 外表上第 1、21 条为什么不再报错

- 第 1 条：重组后 Iceberg 扫描节点的合取项是 `[x != 0, (x != 0) AND (spark_int_divide(...) > 1)]`。
  - parquet 读取器求值的 `scanner_ctxs` 里，合并项是一个整体。BE 的 `CompoundAndPredicate` 先急后惰：急切那次报错后，退回惰性路径，右边只在左边为 TRUE 或 NULL 的行上求值，x=0 那一行不会算到除法。
  - 合并项只用到 x 一列。延迟物化时它可能被提前在 x 列上单独求值，但求值的仍然是整个复合谓词，结论不变。
  - 守卫副本是否先执行，不影响正确性。
- 第 21 条：本来就是一个 `if(...)` 合取项，重组不碰它;BE 的 IF 惰性求值保证不报错。WP4 的用例把它固定下来，保证以后没有规则把它拆开。

### 3.6 已知边界(写进完成汇报和 docs/en)

1. **NULL 守卫**:前缀守卫 g 的值为 NULL 时，这一行在 Spark 里还会继续算后面的报错项。如果报错项依赖的是别的列，并且在这一行上报错,Spark 会报错。SR 这边，凡是复制出来的 g 被先执行的地方(OLAP 存储层、远端下推),这一行被提前去掉，不报错;SELECT 节点仍然报错。这是宽松方向的偏差。严格的做法是只复制不可空的守卫(`!g.isNullable()`),代价是可空列的守卫失去下推。见 §7 D3。
2. **合取项的顺序**由优化器决定(规格 §6 不承诺跨算子的求值顺序)。用户把报错项写在守卫前面时，不复制守卫，各种扫描都一致地报错。
3. **公共子表达式提取**:谓词的公共子表达式(`getPredicateCommonOperators` → `commonSlotMap`)会在合取项之前算好。审计代理要确认，在 Spark ANSI 下，含报错函数的子表达式不会被提成公共项(`ScalarOperatorsReuse.allowThrowException` 已返回 true,要核对谓词这一路是否也受它约束)。
4. **范围外**:Join 的 other conjuncts(`HashJoinNode.otherJoinConjuncts`)、MV 维护计划不处理，登记 phase2-later。

## 4. 提交拆分

| 序 | 提交说明 | 内容 | 审查方法 |
|---|---|---|---|
| 1 | `[Refactor] Move the Spark dialect code out of the native backend and frontend files` | 全部 (a) 项：B3c、B4、B6(+B5 的声明)、B14、B17、B18b、G2b、F4d、F12b、F13c、F13f、F15d、F16a、F31、F32b、F33a、F40、F42a,加上调用处的改名(如 `analyzeSparkArithmetic(node)` 改为 `SparkExpressionAnalysis.analyzeArithmetic(node)`)和 CMake 注册 | `git diff --color-moved=zebra --color-moved-ws=allow-indentation-change cfdbe59aff5 <1>`:除注册行、import、调用处改名之外，不能有未着"移动"色的 `+`/`-` 行。另外用 G2b 比对生成文件 |
| 2 | `[Refactor] Route the Spark conditional evaluation and array access through backend hooks` | B3b、B7b、B7c、B8、B9、B10、B12b、B13,加 `spark_dialect_hooks.{h,cpp}`、`spark_lazy_eval.cpp`、`spark_array_access.{h,cpp}` | 同上;另外 `git diff 19dcb0cfb24 <2> -- be/src/exprs/{case_expr,compound_predicate,condition_expr,array_element_expr}.cpp` 只剩钩子行和 `_evaluate_eager` 的提取 |
| 3 | `[Refactor] Route the Spark analysis through SparkDialectHooks in the frontend` | 其余 FE 的 (b) 项(F45 除外),加 `SparkDialectHooks`、`SparkAnalysisBridge` | 同上 |
| 4 | `[Enhancement] Keep the raising Spark conjuncts with their guards on every scan` | F45、`SparkConjunctGrouping`、解法 A 的测试 | 普通 diff |
| 5(可选) | `[Tool] Cover the Spark ANSI short circuit on VALUES in the diff harness` | 按 §7 D6,给 `ansi_short_circuit.sql` 加上 T4 第 1、21 条的 VALUES 写法 | — |

- 每个提交都要能单独编译，并通过 §5.1 的测试(第 4 个提交另加它自己的新用例)。
- (d) 类在人确认之前一律不动;人确认"保留"后也不另起提交。
- `docs/en` 的边界说明放进 5b。

## 5. 门禁和测试

### 5.1 门禁

1. **现有测试一条不改，全部通过**:
   - BE:全部 `Spark*`、`spark_*` gtest,加上 `MathFunctions*`、`StringFunctions*`、`ArrayElementExprTest`、`CaseExprTest`、`CompoundPredicateTest`、`ConditionExprTest`、`AggregateTest`、`RegexpSplit*`;
   - FE:`connector/parser/spark/**` 全部，加上 README"收尾流程"第 5 步定的受影响子集(`sql/analyzer`、`sql/optimizer`、`planner`、`sql/plan`、`connector/parser`、`qe` 里 SET/会话变量相关的类、`catalog` 里的 `FunctionSet*`);
   - checkstyle 0。
   - 每个提交都要跑一次。证据是"测试文件 diff 为空"(`git diff cfdbe59aff5 -- be/test fe/fe-core/src/test` 输出为空)加上通过的输出。
2. **harness 四组逐条相同**:3.5/4.2 × ansi false/true。前三个提交之后各跑一次，和 WP0 存下的 `results/*.json` 逐条比较(探针 ID、结果、错误类)，必须完全一致，不用 `--update-allowlist`。第 4 个提交之后也必须一致;如果做了 D6,新加的探针单独列出。
3. **性能退化不超过 2%**:
   - 在 c6-wn0 上用 `deploy-c6wn0.sh`,先 `--dry-run` 核对远端删除清单为空(N54 的教训);
   - 按 N44 的方法测(普通 SELECT,`enable_profile`,`analyze profile` 取 `ExecutionTime`,干净窗口按 N41/N50 用 `vmstat` 判断，21 轮交替);
   - 测 14 格，先在 `cfdbe59aff5` 的制品上测一轮作为对照(WP0),第 4 个提交之后再测一轮;
   - 每格比两个量：Spark/原生的比值，以及原生那一侧的绝对中位数。两个量的变化都不能超过 2%。原生那一侧覆盖了 CASE 和 AND 不含报错函数时的原生路径，是本批最主要的回归风险;
   - 任一格超过 2% 时，在同一窗口里重测这一格 21 轮，仍超过就停下回报;
   - `ansi:gsum` 的 1.099 是已知边界，只要不比对照差 2% 以上就行;
   - 测量脚本 `b3-gate21b.py` 现在在 `/home/app/.claude/jobs/07b0d41c/tmp/` 下，WP0 先复制到 `$PLAN/drafts-p2/perf/`,以免丢失。
4. **解法 A 的专门用例**(§5.2)全部先红后绿。
5. **原生文件瘦身证据**:贴出 `git diff --stat 19dcb0cfb24 HEAD -- <§1 的原生文件>` 在 5a 前后的对照，以及剩下的每一行都能对上 §1 的 (b)/(c)/(d) 编号。

### 5.2 解法 A 的用例

**FE 单测**(放在新类 `SparkAnsiConjunctGroupingTest`,基类用 `ConnectorPlanTestBase` 并初始化 Spark ANSI 会话):

| 用例 | 断言 |
|---|---|
| OLAP `t0`:`v1 <> 0 and 10 div v1 > 1 and v2 > 3` | 扫描节点的合取项依次是：副本 `v1 != 0`、合并项(含守卫和除法)、`v2 > 3` |
| OLAP 分区表:`dt = 5 and v1 <> 0 and 10 div v1 > 1` | `partitions=1/2`;`dt = 5` 和 `v1 != 0` 都有独立副本 |
| 报错项在前:`10 div v1 > 1 and v1 <> 0` | 不复制，只有一个合并项(规则 3) |
| 中间夹着非报错项:`v1 <> 0 and 10 div v1 > 1 and v2 <> 0 and 10 div v2 > 1` | 只复制 `v1 != 0`;`v2 != 0` 只在合并项里 |
| VALUES/SELECT 节点:T4 第 1 条 | `SELECT` 节点的合取项是 `[x != 0, (x != 0) AND (...)]` |
| Hive(`hive0`,mock):第 1 条的写法 | `nonPartitionConjuncts` 被重组 |
| Iceberg(`iceberg0`,mock) | `IcebergScanNode.conjuncts` 被重组 |
| JDBC(`jdbc0`,mock) | `spark_int_divide` 不出现在远端 filter 字符串里;上方 SELECT 节点的合取项被重组;守卫在远端 filter 里 |
| ES(参照 `planner/EsScanNodeTest` 建 ES 外表) | `EsScanNode.conjuncts` 被重组 |
| 原生方言，以及 Spark LEGACY | 计划文本和不加钩子时逐字相同(用同一条 SQL 和 `getExplainString(TExplainLevel.VERBOSE)` 比较) |
| 第 21 条 | 合取项仍然只有一个 `if(...)` |

**E2E**(本机集群，人确认部署之后跑)。造数用默认方言执行，查询切到 Spark ANSI。warehouse 目录要求 FE 和 BE 进程都能读写;本机 FE、BE 在同一台主机上，用本地路径即可;否则要用共享路径。

```sql
-- 默认方言
CREATE EXTERNAL CATALOG spark5a_ice PROPERTIES (
    "type" = "iceberg",
    "iceberg.catalog.type" = "hadoop",
    "iceberg.catalog.warehouse" = "file:///home/app/workspaces/starrocks/sr-data/iceberg5a"
);
CREATE DATABASE spark5a_ice.t4;
CREATE TABLE spark5a_ice.t4.v (x INT, s STRING);
INSERT INTO spark5a_ice.t4.v VALUES (0, '12'), (5, 'abc');
SELECT * FROM spark5a_ice.t4.v ORDER BY x;          -- 核对 2 行

-- Spark ANSI
SET sql_dialect = 'spark';
SET spark_ansi_enabled = true;
SELECT x FROM spark5a_ice.t4.v WHERE x <> 0 AND 10 div x > 1;                                    -- 第 1 条:[5]
SELECT x FROM spark5a_ice.t4.v WHERE CASE WHEN x = 0 THEN false ELSE 10 div x > 1 END;           -- 第 21 条:[5]
SELECT x FROM spark5a_ice.t4.v WHERE x = 0 AND 10 div x > 1;                                     -- 反例(第 9 条的 WHERE 写法):[DIVIDE_BY_ZERO]
EXPLAIN SELECT x FROM spark5a_ice.t4.v WHERE x <> 0 AND 10 div x > 1;                            -- 贴出 PREDICATES
SELECT x FROM values (0), (5) AS t(x) WHERE x <> 0 AND 10 div x > 1;                             -- VALUES:[5]
```

- 如果 SR 往 hadoop catalog 写入失败，改用本机 Spark 3.5.2 造数(`/opt/cluster/spark/oss-3.5.2/jars` 里有 `iceberg-spark-runtime-3.5_2.12-1.11.0.jar`):

```bash
/opt/cluster/spark/oss-3.5.2/bin/spark-sql \
  --conf spark.sql.catalog.ice=org.apache.iceberg.spark.SparkCatalog \
  --conf spark.sql.catalog.ice.type=hadoop \
  --conf spark.sql.catalog.ice.warehouse=file:///home/app/workspaces/starrocks/sr-data/iceberg5a \
  -e "CREATE NAMESPACE IF NOT EXISTS ice.t4; CREATE TABLE ice.t4.v (x INT, s STRING) USING iceberg; INSERT INTO ice.t4.v VALUES (0,'12'),(5,'abc');"
```

- 内表的 EXPLAIN 和 profile 证据按 §3.4,在本机 `spark_t3_perf.big` 上取。
- 跑完以后 `DROP CATALOG spark5a_ice`,删掉 warehouse 目录，在进度里记录。

### 5.3 各工作包怎样先红后绿

| WP | 内容 | 红 | 绿 |
|---|---|---|---|
| WP0 | 基线采集(先于一切改动) | — | 存下 `cfdbe59aff5` 上的 harness 四组 `results/*.json`、FE/BE 受影响测试的通过清单(用例名列表)、c6-wn0 上的 14 格对照、原生文件的 diffstat |
| WP1 | 纯搬家(提交 1) | 无红。证据是：测试文件 diff 为空;用例名列表和 WP0 相同，且全部通过;harness 逐条相同;`--color-moved` 的截图或输出摘要 | 同左 |
| WP2 | BE 钩子(提交 2) | 行为不变，也没有红。改用**撤改即失败**:临时让 `spark_hooks::evaluate_and` 直接 `return eager();`,跑 `SparkSelectiveEvalTest*`,必须有用例变红;临时让 `array_access_may_raise` 恒返回 false,跑数组越界的短路用例，必须变红。贴出输出后恢复 | 恢复后全绿 |
| WP3 | FE 钩子(提交 3) | 同 WP2:临时让 `SparkDialectHooks.rewriteFunctionCall` 恒返回 false,`connector/parser/spark` 的测试必须变红;临时让 `beforeVisit` 恒返回 null,`SparkAnsiArithmeticRewriteTest` 必须变红。贴出后恢复 | 恢复后全绿 |
| WP4 | 解法 A(提交 4) | 先写 §5.2 的 FE 单测。钩子先放一个空实现(什么都不做),完整编译一次，跑出全部红。失败原因必须是"合取项没有重组":VALUES、Hive、Iceberg、JDBC、ES 的断言失败;OLAP 的断言失败在"副本不存在"。另外在**当前已部署的集群**上先跑一次 §5.2 的 E2E,第 1 条报 `[DIVIDE_BY_ZERO]`,这就是真实系统上的红 | 实现之后全绿;部署后 E2E 全部符合期望 |
| WP5 | 部署与收尾 | — | 先写"待部署确认"，等人回复后再部署(FE 和 BE 都要换);核对制品 sha256 和进程启动时间;跑 harness 四组、E2E;在 c6-wn0 上测 14 格 |

测试节奏照 README 的共同门禁:WP1、WP2、WP3 之间没有依赖的部分，可以放在一次完整编译里一起跑。但三个提交必须分开，每个提交都单独编译验证一次(增量编译即可)。

## 6. 分工

规则：机械搬家交给实施者;钩子设计里的疑难部分和解法 A 交给审计代理(Opus)。审计代理在工作树里直接改代码，不编译;交付文件是 `audit-b5a-hooks.md`(钩子)和 `audit-b5a-conjuncts.md`(解法 A)。实施者负责编译、测试、提交，不改审计代理写的源码，有问题回报。

| 交给 | 项 |
|---|---|
| 审计代理 | B3b、B7b、B7c、B8、B9、B10、B12b(BE 钩子的全部，以及 `spark_dialect_hooks.h` 的签名);F13b、F13e、F13j、F13k(ExpressionAnalyzer 的四个疑难钩子，以及 `SparkAnalysisBridge`);F45 和 `SparkConjunctGrouping`(解法 A 的全部，含 §5.2 FE 单测的设计和代码);只核对不改:F13h(cast 门控是否可行)、F18b(原生等价)、§3.6 第 3 条(公共子表达式);复核实施者做的 F12c |
| 实施者 | §1 里所有标"实"的项，也就是全部 (a) 项和其余 (b) 项;CMake、`functions.py` 拆分和生成文件比对;WP0 采集;全部编译、测试、harness、E2E 和性能测量;提交 |

顺序:
1. 审计代理先交 `spark_dialect_hooks.h` 和 `SparkDialectHooks.java` 的签名(契约先行);
2. 同时实施者做 WP0 和 WP1;
3. WP1 提交后，审计代理在其上改 WP2、WP3;实施者做 F 类的简单钩子(WP3 中标"实"的项);
4. 然后做 WP4;
5. 最后部署一次。

## 7. 风险和待人决定的事

**待人决定**(附推荐):

- **D1 (d) 类的去留**(推荐：全部保留，不在 5a 里动):
  - 原生修正 4 处:
    - B16 `regexp_split` 空指针死循环修复。推荐保留，另外可以单独向上游提 PR;
    - F14 `Field.matchesPrefix` 的空指针防护。推荐保留;
    - F18a CTE、View 上带时间旅行子句时报错。这会改变原生行为，推荐保留，或者改成只对 Spark 生效，请人选;
    - F3 `HiveView.rollback` 不再改写会话方言。推荐保留。
  - glbk 5 处(B2a、G1a、G2a、F4c、F13i)及其新增文件：属于另一个模块(业务 UDF),不在 5a 范围内。推荐保持现状;要收进 glbk 自己的包，另起一项。
- **D2 F1 的 22 处内部解析调用**:推荐保留现状(c)。内部 SQL 一律是 StarRocks 文本，用 StarRocks 解析是正确的。代价是 Trino 会话的内部 SQL 不再先试 Trino 解析，5b 原生回归里要单列这一条。另一个办法是加一个辅助方法，只在 Spark 会话下切到 StarRocks 解析，Trino 会话保持基线行为;这样调用点照样要改，原生改动不会更少。
- **D3 解法 A 的复制规则**:推荐只复制首个报错项之前的守卫(§3.3),NULL 守卫按宽松处理，登记为边界(§3.6 第 1 条)。可选的严格做法是只复制不可空的守卫，代价是外表、可空列的守卫失去下推。
- **D4 "现有测试一条不改"的解释**:按本说明，测试引用的符号全部保留在原生头文件里(B15、B19、F4a、P5),所以测试确实一条不改。代价是这些声明留在原生文件里，约 230 行。推荐接受;以后如果要彻底改名，需要人允许"只改测试里的类名和 include,不改断言"。
- **D5 `MathFunctions::spark_*` 是否改名为 `SparkMathFunctions::`**:推荐 5a 不改(见 D4)。
- **D6 harness 是否加上 VALUES 写法的探针**(T4 第 1、21 条):推荐加，单独一个 Tool 提交。现有探针用 `union all` 子查询，测不到 VALUES 的边界。
- **D7 AST 字段是否收进 `dialectContext`**(P3、P4、P5 和 F25 的字段):推荐不在 5a 做。字段的拷贝语义要逐个核对，风险大于收益。
- **D8 F13h `visitCastExpr` 的条件**:推荐由审计代理评估。如果 Spark 插入的 CastExpr 都带 dialectContext,就加门控，变成只对 Spark 生效;否则保持现状，并登记理由。

**风险**:

1. `--color-moved` 能不能看清：惰性算法从类成员改成自由函数后,`_children` 变成 `node->children()`,这些行会显示为修改而不是移动。审查时要接受这一点，交付文件里列出这类机械替换(R-规则)。
2. BE 钩子改变了先急后惰的嵌套语义(`spark_error_suppression_depth`)、计数器和 JIT 排除。现有的 `spark_selective_eval_test` 覆盖了这些，WP2 的撤改即失败要证明覆盖确实存在。
3. 解法 A 的 Expr 层后处理，会在各节点读取 conjuncts 之后才改它们。审计代理要列出从 visit 到 `toThrift` 之间读取 `getConjuncts()` 的地方(例如 ScanNode 在 visit 期的 `finalizeStats`、运行时过滤器、EXPLAIN),确认没有哪里缓存了旧列表。
4. 守卫复制让每行多算一次守卫，只发生在 Spark ANSI 且含报错函数的查询上;14 格里没有这类格，只记录数字，不设门槛。
5. 和 5b 的关系:5a 部署前，原生回归已经放行(`review-b3-r1.md` 补记)。5a 改动了原生文件，5b 的原生全量回归要在 5a 之后的最终代码上跑。
6. `spark_split_part` 的注释(说 part 0 会报错)和代码(返回 NULL)不一致。纯搬家时原样搬，不改;登记 phase2-later。
7. 部署脚本以前出过 `--delete` 删掉远端数据的事故。每次部署前先跑 `--dry-run`,核对远端删除清单为空。

## 8. 可选项

### 8.1 用 lld 链接

- **收益**:BE 的测试二进制 `ut_build_Release/test/starrocks_test` 约 611 MB。现在用的是系统 `/bin/ld`(bfd,见两个构建目录的 `CMakeCache.txt` 里的 `CMAKE_LINKER`),每次改一行都要重新链接整个二进制。对这么大的二进制,lld 的链接一般比 bfd 快几倍，而且多线程。WP1、WP2 要反复增量编译，收益最明显。Release 制品(部署用)可以不换，避免引入制品差异。
- **做法**:
  - `be/CMakeLists.txt:669-681` 已经支持环境变量 `STARROCKS_LINKER`,对应 `-fuse-ld=${STARROCKS_LINKER}`,不用改代码;
  - 先在构建环境里确认 `ld.lld --version` 可用(宿主机的 PATH 里没有，要在实际编 BE 的环境里查);
  - 然后只对 UT 构建设置 `STARROCKS_LINKER=lld`,删掉 `ut_build_Release/CMakeCache.txt` 里的链接器缓存，重新 cmake;
  - 记录一次链接耗时的前后对比;
  - 如果出现符号或调试信息差异，退回 bfd,不追查。

### 8.2 只编 Spark 的测试目标

- **收益**:`starrocks_test` 把 `be/test/CMakeLists.txt` 里的全部测试源码放进一个 OBJECT 库再链接(547 行)。新加一个只含 Spark 测试的可执行目标，链接时目标文件少很多，配合 lld 效果更明显;也避免每次运行时加载整个 611 MB 的二进制。
- **做法**:
  - 仿照第 762-768 行 `starrocks_dw_test` 的写法，加 `starrocks_spark_test`。源码包括全部 `spark_*_test.cpp`、`agg/spark_*_test.cpp`、`math_functions_test.cpp`、`regexp_split_test.cpp`、`java_double_to_string_test.cpp`,以及条件表达式相关的原生测试;
  - 这些源码同时保留在 `starrocks_test` 里，全量回归不受影响;
  - 运行：`make starrocks_spark_test`,然后用 `--gtest_filter` 跑;
  - 这是测试构建文件的改动，不是测试本身的改动，不违反"测试一条不改"。但它会进提交，要单独作为一个 `[Tool]` 提交，或者只留在本地不提交，请人定。推荐只留在本地。

## 9. 已定(人 2026-11-15 17:58 答复"按推荐,D1 保留,D2 只在 Spark 切换,D3 宽松";D4–D8 与 §8 由需求负责人按推荐定)

- **D1**:(d) 类全部保留，不在 5a 里动，包括 F18a(时间旅行子句报错，原生同样生效)、F3、B16、F14。glbk 5 处保持现状。
- **D2**:F1 由 (c) 改为 (b)。新增辅助方法(签名由审计代理在契约里给出，比如 `SqlParser.parseInternal(sql, sessionVariable)`):Spark 会话下用 StarRocks 解析，其他会话(含 Trino)保持基线行为，即按会话方言解析，失败时回退。22 处调用点改调这个辅助方法，由实施者完成。要补 FE 单测:Trino 会话的内部解析路径和基线一致，Spark 会话走 StarRocks。
- **D3**:宽松。只复制首个报错项之前的守卫，可空守卫也复制;§3.6 第 1 条登记为边界。
- **D4、D5**:接受，测试引用的符号保留原名;`MathFunctions::spark_*` 不改名。
- **D6**:加 VALUES 探针，作为第 5 个提交([Tool])。
- **D7**:不在 5a 做。
- **D8**:审计代理评估后定，评估结论写进 `audit-b5a-hooks.md`。
- **§8.1 lld**:只用于 UT 构建，在本地启用;Release 制品仍用 bfd。
- **§8.2 Spark 测试目标**:只留在本地，不提交。
- **F18b**(人 18:14:"F18b 只对 Spark"):`QueryAnalyzer:830` 由 (c) 改为 (b)。`hasTemporalClause` 识别 period 对象这一扩展只在 Spark 会话下生效;Trino 和默认方言恢复基线判定，即 Trino 会话里对非 temporal 表写时间旅行子句，行为和基线一致。归入流水线 S4。补一条 FE 单测锁住 Trino 会话的基线行为，先红后绿。
