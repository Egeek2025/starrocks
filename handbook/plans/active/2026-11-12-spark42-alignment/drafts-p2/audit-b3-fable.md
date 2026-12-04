# 二期第 3+4 批代码审计(Fable 5.2)

2026-11-14。工作树 `sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,基线 `216ff3f5205`,审计对象是基线之上全部未提交改动。
审计者只改了文件,**没有编译、没有跑任何测试**;下面每条"改前为何会红"都是读代码推出来的,需要实施者按第 5 节取证。

## 1. 审计范围

**逐行读过的**

- BE 惰性求值:`be/src/exprs/selective_eval.h`、`spark_error_suppression.h`、`spark_errors.h`,`case_expr.cpp`、`compound_predicate.cpp`、`condition_expr.cpp` 的全部 diff,`function_context.cpp` 的钩子,`expr.h/.cpp` 的 `may_raise_error`、`subtree_is_nondeterministic`、`should_compile`,`array_element_expr.cpp` 全文。
- BE 算术:`be/src/exprs/spark_math_functions.cpp` 全文(1670 行),`math_functions.cpp` 的 `spark_pmod` diff。
- BE 聚合:`agg/spark_nullable_aggregate.h`、`spark_integer_sum.h`、`spark_sum.h`、`spark_avg.h` 全文,聚合工厂与 resolver 的 diff;对照了原生 `nullable_aggregate.h` 的 `NullableAggregateFunctionBase` 与 `NullableAggregateFunctionVariadic`,以及 `aggregator.h/.cpp` 里中间态可空性的判定。
- FE:`SparkRaisingFunctions.java` 全文,`PlanFragmentBuilder.extractConjunctsForOlapScan`,`ScalarOperatorsReuse` diff,`QueryAnalyzer`(values、PIVOT)、`AnalyticExpr.syncWithChildren`、`ExpressionAnalyzer`(全部 diff)、`FunctionSet`、`FunctionAnalyzer` diff;`SparkFunctionRewriter` 里的 `rewriteSum`、`rewriteInPredicate`、`rewriteConv`、整数常量折叠(`foldConstantIntegralCast`、`foldIntegralArithmetic`、`foldUnaryIntegral`、`foldConstantUnaryFunction`)。
- 测试:`be/test/exprs/spark_selective_eval_test.cpp`、`spark_ansi_functions_test.cpp`、`agg/spark_sum_test.cpp`,FE `SparkAnsiLazyEvaluationTest.java`。

**没看完的**(不要当成已审)

- `be/src/exprs/spark_string_functions.cpp`(478 行 diff)、`spark_date_functions.cpp`、`spark_decimal_cast.h`:只在被别处调用时看了接口,没有逐行审。
- `SparkFunctionRewriter.java` 其余约 900 行 diff(DECIMAL 算术包装、CAST 改写、pmod、日期函数)、`SparkTypeCoercion`、`SparkExprBuilder`、`DecimalV3FunctionAnalyzer`、`SparkConfMapper/SparkSetStmt`(T1)。
- `gensrc/script/functions.py` 的注册与 BE 名单是否逐项一致:没有独立核对,只确认了 FE 侧有 `testFeRaisingFunctionListMatchesBackend` 对 BE 头文件做文本比对。
- CASE/AND/OR 的 JIT IR 生成本身(只核对了含报错子树不会进入 JIT)。
- harness 探针、allowlist、`run.py`:按要求没有动,也没有审。
- 进度文件里的性能数字没有复核。

## 2. 发现的问题

行号是本次修改后的行号。严重度:高 = 进程崩溃或挂死;中 = 结果错或违反已定约束;低 = 健壮性、未用到的代码、边界值。

| # | 文件:行 | 严重度 | 问题 | 改法 | 对应测试,以及改前为何会红 |
|---|---|---|---|---|---|
| F-5 | `be/src/exprs/spark_math_functions.cpp:1470` | **高** | `spark_conv` 只拒绝 `to_base == 0`,没有拒绝 `|to_base| == 1`。`conv('5', 10, 1)` 进入出数位循环后 `digits /= 1` 永不为 0,同时 `buffer[--pos]` 一直往 80 字节栈缓冲区下方写:BE 挂死并破坏栈。FE `rewriteConv` 只把基数转成 TINYINT,不拦 1。Spark `NumberConverter.convert` 要求 `fromBase` 与 `|toBase|` 都在 [2, 36],否则返回 NULL。 | 条件改为 `from < 2 || from > 36 || to < -36 || to > 36 || (to > -2 && to < 2)`,返回 NULL。 | 新增 `SparkAnsiMathTest.convRejectsARadixOfOne`。改前:第二组数据(`'5'` 配基数 1)不是断言失败,而是测试进程挂死或崩溃;第一组(`'0'` 配基数 1)返回 `"0"` 而期望 NULL。 |
| F-9 | `be/src/exprs/agg/spark_integer_sum.h:189-199,210-212`;`spark_sum.h:208-218,241-243`;`spark_avg.h:258-268,296-298` | 中 | 没见过任何行的状态把 `mode` 序列化成 LEGACY,`merge` 又取"第一个见到的状态"的 mode。输入列 NOT NULL 时中间列不可空,`NullableAggregateFunctionBase::serialize_to_column` 对空状态走嵌套函数的序列化(不是写 NULL),于是一个没读到行的 fragment 实例(空 tablet、全被过滤)先被合并时,最终状态被钉成 LEGACY:ANSI 下 `sum` 溢出静默回绕(整数)或变 NULL(DECIMAL),`try_sum` 不返回 NULL。结果取决于合并顺序。 | 序列化原样写 `mode`(未知为 -1);`merge` 只在 `other_mode >= 0` 时采用。三个头文件同改。 | 新增 `SparkAnsiAggregateTest.emptyPartialStateDoesNotPinTheEvalMode`(先合并空状态,再合并溢出的 ANSI/TRY 状态)。改前:整数 ANSI 得到 `-9223372036854775808` 而不是 `[ARITHMETIC_OVERFLOW]`,TRY 得到非 NULL;DECIMAL sum、avg 的 ANSI 得到 NULL 而不是 `[NUMERIC_VALUE_OUT_OF_RANGE]`。 |
| F-10 | `be/src/exprs/agg/spark_integer_sum.h:273-279`;`spark_sum.h:318-326`;`spark_avg.h:369-380` | 中 | 窗口路径不调 `finalize_to_column`,而是 `get_values`。三个函数的 `get_values` 在 ANSI 溢出时不报错:整数写回绕值,DECIMAL sum/avg 写 0(`*NullPred` 在 ANSI 下故意不置 NULL,等嵌套函数报错,但 `get_values` 没报)。`sum(x) over (...)` 在 ANSI 下溢出时返回错值。 | `get_values` 在 `count > 0` 且 ANSI 且溢出时调 `ctx->set_error`,文本与 `finalize_to_column` 相同(`Analytor::_check_has_error` 每批检查)。 | 新增 `SparkAnsiAggregateTest.windowFrameOverflowRaisesInAnsi`(`update_batch_single_state_with_frame` + `get_values`)。改前:ANSI 三种情况 `ctx->has_error()` 都为 false,`expect_error` 失败。 |
| F-6 | `be/src/exprs/spark_math_functions.cpp:1317-1322` | 中 | `spark_cast_integral` 浮点转 TINYINT/SMALLINT/INT 的溢出判定拿原值比上下界。Spark(`DoubleExactNumeric.toInt`、codegen `castFractionToIntegralTypeCode`)判的是截断后的值:`floor(x) <= MAX && ceil(x) >= MIN`。`cast(2147483647.5D as int)`、`cast(127.9D as tinyint)`、`cast(-128.9D as tinyint)` 在 ANSI 下被误报 `CAST_OVERFLOW`,TRY 下误返回 NULL。BIGINT 分支原本就对。 | 判定改为 `std::floor(input) > MAX || std::ceil(input) < MIN`。 | 新增 `SparkAnsiCastIntegralTest.fromDoubleAnsiChecksTheTruncatedValue`;并**改了现有** `SparkAnsiCastIntegralTest.fromDouble` 里 `neg_overflow` 的输入(`-2147483648.5` 改为 `-2147483649.0`,原期望与 Spark 不符)。改前:新用例里 4 个边界值报 `CAST_OVERFLOW`。期望值来自 Spark 源码,不是实测,见第 6 节 D6。 |
| F-4 | `be/src/exprs/array_element_expr.cpp:35-47` | 中 | `ArrayElementExpr::may_raise_error()` 两处不对:(a) 把 `_check_is_out_of_bounds` 算进去,这个标志只有 Trino 方言用(Spark 方言只设 `spark_array_access`),于是非 Spark 方言的条件表达式也走"先急切后惰性",含 rand 或无 slot 分支时直接走惰性(行为变了),父表达式还被排除出 JIT,违反约束 2;(b) 漏了 kind 4(`element_at` 的 LEGACY 形式,也是 `try_element_at`),它对下标 0 在任何模式都报 `INVALID_INDEX_OF_ZERO`,`if(i = 0, null, element_at(a, i))` 会在没选中的行上报错。 | 属性只对 kind 1、3、4、5 为真;去掉 `_check_is_out_of_bounds`。kind 4 这一半有语义取舍,见 D2。 | 新增 `SparkSelectiveEvalTest.arrayElementMayRaiseOnlyForTheRaisingSparkKinds`。改前:kind 4 返回 false,Trino 形式返回 true,两条断言都失败。 |
| F-7 | `fe/.../spark/SparkRaisingFunctions.java:109-123,165-168,215-218` | 中 | FE 的 `containsRaisingFunction` 只认 `CallOperator` / `FunctionCallExpr`。数组下标不是函数调用,所以 ANSI 下 `where size(a) > 1 and a[1] = 3` 在 `extractConjunctsForOlapScan` 里仍被拆成两个独立谓词,BE 在守卫排除的行上报 `INVALID_ARRAY_INDEX`;IN 列表里的 `arr[i]` 也不会触发惰性改写。BE 侧这些 kind 的 `may_raise_error()` 为真,两边不一致。 | 新增 `isRaisingArrayAccess(int)`(kind 1/3/4/5),两个 `containsRaisingFunction` 都识别 `CollectionElementOperator` / `CollectionElementExpr`。Trino 的越界检查不算。 | 新增 `SparkAnsiLazyEvaluationTest.testRaisingArrayAccessIsARaisingExpression`(直接构造算子)。改前:`isRaisingArrayAccess` 不存在(编译红);逻辑上 `containsRaisingFunction(CollectionElementOperator)` 恒为 false。 |
| F-1 | `be/src/exprs/selective_eval.h:111-119` | 中(性能) | 条件表达式嵌套时,每一层都在上一层的急切尝试里再做一遍"急切 + 回退"。一个 chunk 里只要有一行出错,最内层分支被求值 2^层数 次;而 `case when s rlike '^[0-9]+$' then cast(s as int) ...` 这种"脏数据被守卫挡住"的写法,每个 chunk 都会出错。 | 发现本线程已有急切尝试在进行(`spark_error_suppression_depth > 0`)时,内层只做一次急切求值,把重算留给最外层:外层回退到惰性路径后,内层在没有尝试打开的状态下自己决定。结果不变,代价从指数降到线性,同一线程上最多只有一个由它打开的抑制守卫。 | 新增 `SparkSelectiveEvalTest.nestedConditionalsRetryOnlyAtTheOutermostOperator`(三层 AND,计数最内层求值次数,并验证选中的非法行仍然报错)。改前:最内层求值 5 次,断言 `EXPECT_EQ(2, ...)` 失败。 |
| F-2 | `be/src/exprs/selective_eval.h:215-224` | 低 | `evaluate_on_rows` 把 chunk 里的常量 slot 列交给 `ColumnHelper::unpack_and_duplicate_const_column`,这个辅助函数会就地把传入 `ConstColumn` 的 data 列撑到 `num_rows` 行。被改的是调用者 chunk 里的列(可能与别处共享),而且先展开再挑行是白做。 | 常量 slot 直接 `clone()` 后 `resize(rows.size())`,保持常量;其余列对源列 `append_selective`。 | 新增 `SparkSelectiveEvalTest.evaluateOnRowsKeepsAConstantSlotOfTheChunkUntouched`。改前:chunk 里那列的 data 列变成 4 行(期望 1),返回列也不再是常量。 |
| F-3 | `be/src/exprs/selective_eval.h:234-249` | 低 | `scatter_into` 的常量分支把 `ConstColumn` 的 data 列(1 行,非常量)传给 unpack 辅助函数,原样返回 1 行,`update_rows` 只写了 `rows[0]`。这个函数目前生产代码没有调用(各构造自己用 `append` 组装),但它在施工说明的契约里。 | 对 `compact.clone()` 展开到 `rows.size()` 行再 `update_rows`;空 `rows` 直接返回。 | 新增 `SparkSelectiveEvalTest.scatterIntoMaterializesAConstantCompactColumn`。改前:第 3 行保持 13,断言失败。 |
| F-8 | `be/src/exprs/spark_math_functions.cpp:709-717,759-765` | 低 | `integral_remainder_batch`、`int_divide_batch` 用 `resize_uninitialized` 建结果列,对"操作数为 NULL 且除数数据为 0"的行直接 `continue`,没有写 `dst[i]`。NULL 行的除数数据通常正是 0,所以这种行很常见;NULL 位后面是未初始化内存(代码自己的注释说每行都写了)。 | 这两处 `continue` 之前写 `dst[i] = 0`。 | 新增 `SparkAnsiArithmeticTest.batchRemainderAndDivideWriteTheRowsBehindANullOperand`。改前:先灌 0x5A 再释放同样大小的缓冲,NULL 行读到非 0。**这条红证不保证稳定**(分配器给到全零新页就看不出来),以 MSAN/valgrind 或读代码为准。 |
| F-11 | `fe/.../sql/analyzer/ExpressionAnalyzer.java:2303-2313` | 低(约束) | `visitAnalyticExpr` 里新加的 `node.syncWithChildren()` 对所有方言生效。原生方言分析期不替换子节点,同步本应是恒等;但它按 `fnCall` 的子节点数去切 `children_`,一旦某条原生路径在 `fn == null` 时两边不一致就会错位。属于"能门控就门控"。 | 条件加上 `SparkSemantics.of(node) != null || node.getFnCall().isSparkDialect()`。 | 保持行为的门控,没有"改前会红"的用例。回归看 `SparkDecimalFunctionAlignmentTest`(窗口内 `sum/avg(cast(...))`,行 105、116、174、184)和 `SparkAnsiArithmeticRewriteTest.testWindowIntegerSumKeepsTheNativeAggregateInLegacy` 仍然通过;若它们变红,说明这两个节点上都没带方言上下文,请回报。 |

合计 11 条:高 1,中 6,低 4。

另补了两条只为覆盖、改前改后都应通过的用例(现有测试全部用 mock 覆盖 `may_raise_error()`,真实判定和守卫的异常路径没有测试):

- `SparkSelectiveEvalTest.mayRaiseErrorFollowsTheLiteralEvalMode`:`Expr::compute_may_raise_error()` 按字面量 `eval_mode` 判定、无 mode 参数的重载不误判、向父节点传播。
- `SparkSelectiveEvalTest.suppressionIsReleasedWhenTheEagerAttemptThrowsAnUnrelatedException`:急切路径抛出非 `RuntimeException` 时守卫靠析构恢复(深度归 0、记录清空、之后的 `set_error` 正常登记)。

## 3. 看过、确认没问题的要点

- `nullable_aggregate.h`、`function_context.h` 零 diff;`function_context.cpp` 只多一个 include 和 `set_error` 开头的钩子(3 行 `if` 加注释,见 D7)。
- 抑制守卫:构造加深度,`finish()` 或析构各减一次且只减一次;急切路径抛任何异常都由析构恢复;线程局部状态不跨查询残留。
- `RuntimeException` 只在急切尝试的 `try` 里捕获,捕获后必走惰性路径;惰性路径的错误和异常原样上抛。
- 急切结果只有"成功且没有记录到任何 `set_error`"才保留;非行级错误(不是 `InvalidArgument("[CLASS] ...")`)回放记录后原样返回,不重算。
- 含非确定性函数的子树、含无 slot 报错分支的构造,直接走惰性路径,不做第二次求值。
- AND/OR 的三值合并(`combine_and`、`combine_or`)与选行(`collect_*_rows`)一致,位置游标与选中行一一对应;左侧为常量、全真、全假、全 NULL 都正确。
- IF:条件为 NULL 的行归 ELSE;某分支没有选中行时不求值。IFNULL:右侧只在左侧为 NULL 的行上求值,左侧全 NULL 时整块求值。COALESCE:第 0 个参数整块求值,第 k 个只在剩余行上求值,全为 NULL 的行输出 NULL。
- 搜索式 CASE 与简单 CASE:WHEN 只在未命中的行上求值,THEN 只在命中的行上求值,ELSE 只在剩余行上求值;简单 CASE 的操作数整块求值(Spark 也总是求值),操作数为 NULL 不命中任何 WHEN;`owner/position` 的行映射在压缩与未压缩两种列上都正确;没有 ELSE 且有未命中行时结果可空。
- 空选择永不求值分支(包括无 slot 分支);非空选择下无 slot 分支退回整块求值。
- 被选中的行上的错误不会被吞:急切失败后惰性路径在选中行上重新报错(现有用例 `...RaisesWhen...` 覆盖)。
- `may_raise_error` 缓存用 `std::call_once`,第一次调用发生在表达式树建完之后(JIT 替换、`prepare`);`should_compile` 对含报错子树的根返回 false,子树里不含报错函数的部分仍可编译。
- 整数 `+ - *`:LEGACY 用无符号运算回绕(8/16 位先提升到 32 位无符号,无有符号溢出);ANSI/TRY 用 `__builtin_*_overflow` 加窄类型范围判定,第二阶段跳过操作数为 NULL 的行,ANSI 报第一行,TRY 逐行置 NULL。
- `spark_negate`/`spark_abs`:只有类型最小值溢出;LEGACY 回绕回最小值。
- `%`:常量非零除数走无分支循环,除数 -1 结果为 0(避开 `MIN % -1`),除数 0 在 LEGACY/TRY 为 NULL、ANSI 报 `REMAINDER_BY_ZERO`;`div`:`MIN div -1` 在 LEGACY 回绕、TRY 为 NULL、ANSI 报 `ARITHMETIC_OVERFLOW`;窄类型的 `%` 先提升到 int,不会陷入。
- 常量与列的四种组合、可空与不可空、`only_null` 常量:结果行数取 `columns[0]->size()`,TRY 与(非 ANSI 的)除法类一定带可写的 NULL 位图。
- `spark_round` 负 scale 的 int128 运算不溢出;`conv` 的 64 位无符号饱和与负基数处理;DECIMAL 取余、`decimal_check`、`cast_decimal` 的范围判定。
- Spark 可空包装器抄来的 `update`、`retract`、`convert_to_serialize_format` 与原生一致;批量入口在"本 chunk 无 NULL"时才交给嵌套批量函数,否则逐行,语义与逐行 `update` 相同;分组路径 256 行以内用栈、超过用每线程 scratch(只增长),不重入。
- `rewriteSum`:DECIMAL 一律 `spark_sum`;整数只有 ANSI 或 try 形式才改写,LEGACY 保留原生 `sum`。
- IN 惰性改写的形状 `CASE WHEN v IS NULL THEN NULL ELSE (v = i1 OR v = i2 ...) END`(NOT IN 取反)与 Spark `In.eval` 的 NULL 语义一致,只在 ANSI 且列表含报错转换时触发,值含非确定性函数或子查询时不改写。
- 整数常量折叠:ANSI 下只折叠不溢出的常量,溢出的保留调用交给 BE 报错;TRY 折叠成带类型的 NULL;LEGACY 按目标宽度回绕。
- `extractConjunctsForOlapScan`:非 Spark 方言或非 ANSI 时原样返回;只把"第一个含报错函数的合取项的前一项"到"最后一个含报错函数的合取项"并成一个 AND,其余保持独立。
- `QueryAnalyzer.visitValues`:`ValuesRelation.rows` 外层始终是可变的 `ArrayList`;原生方言下分析返回原节点,替换后的行与原行逐元素相同。PIVOT 改写只是保留度量之后的参数,原生聚合没有第二个参数时循环不执行。
- `FunctionSet` 的 NULL 参数折叠豁免名单只新增了两个 Spark 函数。

## 4. 本次修改的文件

BE 源码:

- `be/src/exprs/selective_eval.h`(F-1、F-2、F-3)
- `be/src/exprs/array_element_expr.cpp`(F-4)
- `be/src/exprs/spark_math_functions.cpp`(F-5、F-6、F-8)
- `be/src/exprs/agg/spark_integer_sum.h`、`be/src/exprs/agg/spark_sum.h`、`be/src/exprs/agg/spark_avg.h`(F-9、F-10)

BE 测试:

- `be/test/exprs/spark_selective_eval_test.cpp`(新增 7 条用例和 4 个 mock,新增 include)
- `be/test/exprs/spark_ansi_functions_test.cpp`(新增 5 条用例,改了 `fromDouble` 的一处输入)

FE:

- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkRaisingFunctions.java`(F-7)
- `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java`(F-11)
- `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkAnsiLazyEvaluationTest.java`(新增 1 条用例)

没有动:`nullable_aggregate.h`、`function_context.*`、`expr.*`、`gensrc/`、`tools/`(allowlist、探针)、`docs/`、`handbook/` 下别人的文件、根目录的 `BE`。

## 5. 给实施者的编译和测试指令

**先编译**:BE 增量编译(改了 3 个被聚合工厂包含的头文件,`aggregate_factory` 相关目标会重编),FE 编译加 checkstyle。我没有编译过,C++ 里我最不放心、请先看编译输出的地方:

- `selective_eval.h:245`:`ColumnHelper::unpack_and_duplicate_const_column(rows.size(), compact.clone())` 依赖 `(size_t, MutableColumnPtr&&)` 这个重载。
- `spark_selective_eval_test.cpp`:`node.__set_spark_array_access(...)`、`__set_check_is_out_of_bounds(...)`(thrift 生成的 setter),`VectorizedLiteral(ColumnPtr&&, const TypeDescriptor&)`。
- `spark_ansi_functions_test.cpp`:`run_window_frame` 和 `merge_after_empty_partial` 里从 `NullableColumn::MutablePtr` 到 `MutableColumnPtr` 的转换。

**BE gtest**

```
--gtest_filter='SparkSelectiveEvalTest.*:SparkAnsi*:SparkSumAggregateTest.*:SparkAvg*'
```

原有用例都应保持通过。`SparkAnsiCastIntegralTest.fromDouble` 的输入我改过一处,见 F-6。

**FE**:`SparkAnsiLazyEvaluationTest`、`SparkAnsiArithmeticRewriteTest`、`SparkDecimalFunctionAlignmentTest`、`SparkAnsiArrayIndexTest`、`SparkFunctionSemanticsTest`,然后 `connector/parser/spark` 整包;F-11 动了原生分析器,FE 全量也要跑一次。

**取红证据**(每条都是临时还原源码的一处,跑对应用例,贴输出后恢复)

| 修复 | 临时还原 | 跑哪条 | 预期的红 |
|---|---|---|---|
| F-5 | `spark_math_functions.cpp:1470` 的条件改回 `from < 2 \|\| from > 36 \|\| to == 0 \|\| to < -36 \|\| to > 36` | `SparkAnsiMathTest.convRejectsARadixOfOne` | **会挂死并写坏栈,务必加超时**(如 `timeout 20`)。只想要断言级的红证,可以临时把用例里第二个 `call`(`'5'` 那组)注释掉,只留 `'0'` 那组:期望 NULL,实际 `"0"`。 |
| F-9 | 任一头文件里 `merge` 的条件改回 `if (agg_state.mode < 0)`,序列化改回 `mode < 0 ? LEGACY : mode` | `SparkAnsiAggregateTest.emptyPartialStateDoesNotPinTheEvalMode` | ANSI 没有报错,TRY 不是 NULL |
| F-10 | 删掉三个 `get_values` 里新加的 `set_error` 分支 | `SparkAnsiAggregateTest.windowFrameOverflowRaisesInAnsi` | `expected [ARITHMETIC_OVERFLOW] but the call succeeded` 等 |
| F-6 | `spark_math_functions.cpp:1321` 改回 `input > MAX \|\| input < MIN` | `SparkAnsiCastIntegralTest.fromDoubleAnsiChecksTheTruncatedValue` | 4 个边界值报 `CAST_OVERFLOW` |
| F-4 | `array_element_expr.cpp:43` 改回原来的条件 | `SparkSelectiveEvalTest.arrayElementMayRaiseOnlyForTheRaisingSparkKinds` | kind 4 与 Trino 形式两条断言失败 |
| F-7 | 去掉 `containsRaisingFunction(ScalarOperator)` 里新加的 `CollectionElementOperator` 分支 | `SparkAnsiLazyEvaluationTest#testRaisingArrayAccessIsARaisingExpression` | `containsRaisingFunction(access)` 的 assertTrue 失败 |
| F-1 | 去掉 `selective_eval.h:111-119` 的 `if (spark_error_suppression_depth > 0)` 块 | `SparkSelectiveEvalTest.nestedConditionalsRetryOnlyAtTheOutermostOperator` | 求值次数 5,期望 2 |
| F-2 | `selective_eval.h:215-224` 的循环体改回原来 4 行 | `...evaluateOnRowsKeepsAConstantSlotOfTheChunkUntouched` | data 列 4 行,期望 1 |
| F-3 | 常量分支改回对 `data_column()` 调 unpack | `...scatterIntoMaterializesAConstantCompactColumn` | 第 3 行是 13,期望 7 |
| F-8 | 删掉两处 `dst[i] = 0` | `SparkAnsiArithmeticTest.batchRemainderAndDivideWriteTheRowsBehindANullOperand` | NULL 行数据非 0(不稳定,见 F-8) |

**之后**:重部署 FE、BE,harness 四组重跑(F-6、F-9、F-10、F-4、F-7 都可能改变探针结果,变化只应朝 Spark 靠拢),T4 的 22 条探针和故障注入重跑(F-1 改了回退逻辑),性能按 N25/N26 的方法重测。F-1 对无错误的 chunk 没有新增开销(只多一次线程局部读)。

## 6. 需要人或需求负责人决定的事

我没有改下面这些,只列出(D2 例外:改了,但请确认)。

- **D1 `assert_true` 在名单里但达不到 Spark 语义,且牵涉原生方言。** BE 的 `assert_true` 抛的是 `std::runtime_error`,不是 `RuntimeException`,急切尝试不会回退,所以 `if(c, x, assert_true(...))` 在没选中的行上照样报错;而它的 `may_raise_error()` 为真,在**原生方言**里也会让含它的条件表达式在"无 slot 分支"或"含 rand"时直接走惰性路径(行为变了),并把父表达式排除出 JIT。`raise_error` 在 BE 没有注册,名单里是空项。要么把 `assert_true` 从两边名单拿掉(原生方言零影响),要么把捕获范围放宽到 `std::runtime_error` 并接受原生方言也变成惰性。N27 第 2 点把捕获范围定成了 `RuntimeException`,所以没动。
- **D2 kind 4(`element_at` 的 LEGACY 形式、`try_element_at`)算"会报错"。** 我已经改成真(F-4、F-7),依据是下标 0 在任何模式都报错,符合约束 2 里"总会报错的函数"。代价:LEGACY 下含 `element_at` 的条件表达式会多一个守卫,父表达式不进 JIT;`if(i = 0, null, element_at(a, i))` 在 LEGACY 下从报错变成返回 NULL(与 Spark 一致)。不同意的话把 `array_element_expr.cpp:43` 和 `SparkRaisingFunctions.isRaisingArrayAccess` 里的 kind 4 各删一处,并改两条新用例。
- **D3 `spark_sum` 的溢出按精确总和判定。** 整数版用 int128 累加,只看最终值是否超出 BIGINT;Spark 是每加一行 `Math.addExact`,中间溢出就报错(结果依赖求和顺序)。"先溢出又抵消回来"的数据,Spark ANSI 可能报错而这里不报,`try_sum` 同理。我认为现在的做法更稳定,但它和 Spark 不是逐行等价。
- **D4 DECIMAL `spark_sum`/`spark_avg` 的溢出标志在滑动窗口里是粘住的。** `rows between ...` 的可回退窗口复用同一个状态,一旦某个 frame 溢出,同一分区后面的 frame 即使不再溢出也都是 NULL(LEGACY/TRY)。Spark 每个 frame 独立计算。这是一期就有的设计,不属于本批。
- **D5 谓词拆分只保留一个守卫。** `extractConjunctsForOlapScan` 只把报错合取项的前一项并进来;`where s rlike '^[0-9]+$' and y > 0 and cast(s as int) > 5` 的守卫隔了一项,仍会被拆开。非 OLAP 扫描、Filter、Join 的 other conjuncts 也不处理。这是 N5 定的边界,文档里要写清。
- **D6 F-6 的期望值来自 Spark 源码,不是实测。** 建议在 `ansi_errors` 探针里加 `cast(2147483647.5D as int)`、`cast(-128.9D as tinyint)`、`cast(128.0D as tinyint)`,两版 Spark、`ansi=true` 各跑一次。探针我没动。
- **D7 `function_context.cpp` 的钩子不是严格的一行**:1 个 include、3 行注释、3 行 `if (...) { return; }`。功能上只有这一个判断。要不要压成一行由你定。
- **D8 ANSI 下每个 chunk 都要走一遍 `subtree_is_nondeterministic()`(整棵子树、逐节点比 8 个函数名)和 `conditional_has_slot_free_raising_branch()`(每次分配一个 vector)。** 表达式树在 `prepare` 之后不变,这两个结果可以像 `may_raise_error` 一样缓存。我估计占比很小,而且缓存要在 `expr.h` 里加成员,所以没改。如果 N27 第 3 点的 1.05 达不到,先看这里。
- **D9 LEGACY 下保留的原生整数 `sum` 靠 C++ 有符号溢出实现回绕**(`sum.h` 里 int64 直接相加)。实际会回绕,但严格说是未定义行为,N26 第 3 点已定,这里只记一笔。视图固化(第 5 批)时还要注意:LEGACY 会话建的视图里是原生 `sum`,不带 `eval_mode`。
- **D10 `foldConstantIntegralCast` 对 LEGACY 下的 ±Infinity 折叠成 0**(Java 的窄化是饱和到 MAX/MIN)。`FloatLiteral` 构造时拒绝无穷大,这条分支目前到不了,没改。

## 7. 决定

需求负责人 2026-11-14 对第 6 节的决定,原文照录:

- D1:从"总会报错"的名单里去掉 `assert_true` 和 `raise_error`。BE `spark_errors.h`(或你说的对应位置)和 FE `SparkRaisingFunctions` 两边同步改，名单一致性单测随之更新。理由：原生方言的行为不能变(约束 2),而在 BE 的异常类型改好之前，惰性语义本来也达不到。在报告里登记为 phase2-later 缺口。要给出取红方法：临时把名字加回去，跑一致性单测和一条原生方言用例(你挑一条能证明原生行为不变的，没有就新写一条 gtest:原生方言下含 assert_true 的 IF,may_raise_error 为 false)。
- D2:同意。理由是 Spark 里 element_at 下标为 0 在任何模式下都报错。
- D3:保留按精确总和判定，在报告和完成汇报里写明"与 Spark 的逐行 addExact 不完全等价(中间溢出后又抵消回来的数据)"。
- D4:一期就有的设计，登记 phase2-later。
- D5:5a 的"解法 A 覆盖所有扫描"会解决，本批只记录边界。
- D6:让实施者加三条探针，在两版 Spark、ansi=true 下实测。
- D7:保持现状，不压成一行。
- D8:先不改;N27 的 1.05 那一格达不到时，再缓存这两项。
- D9:记下来，第 5 批的视图固化要注意。
- D10:分支到不了，不改。

### 按 D1 做的改动(只改文件,未编译、未跑测试)

- `be/src/exprs/spark_errors.h`:`kSparkAlwaysRaisingFunctions` 去掉 `assert_true`、`raise_error`,注释写明原因。
- `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkRaisingFunctions.java`:`ALWAYS_RAISING_FUNCTIONS` 同步去掉这两项。
- 名单一致性单测不用改断言:FE `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` 直接读 BE 头文件逐项比对,BE `SparkSelectiveEvalTest.raisingFunctionListsAreConsistent` 只比两张表的关系。
- 新增 gtest `SparkSelectiveEvalTest.assertTrueIsNotARaisingFunctionForTheDefaultDialect`(`be/test/exprs/spark_selective_eval_test.cpp`):含 `assert_true` 的函数节点和包住它的 IF,`may_raise_error()` 都为 false。
- 第 2 节以外登记一条 **phase2-later 缺口**:Spark 方言下 `if(c, x, assert_true(...))`、`raise_error(...)` 在条件分支里不短路(`assert_true` 抛 `std::runtime_error`,`raise_error` 在 BE 未注册);等 BE 的异常类型改好后再放回名单。D4(DECIMAL `spark_sum`/`spark_avg` 的溢出标志在滑动窗口里粘住)同样登记为 phase2-later。
- D3 的说明:`spark_sum` 的溢出按精确总和判定,与 Spark 的逐行 addExact 不完全等价(中间溢出后又抵消回来的数据);完成汇报里也要写。

### D1 的取红方法

1. 只在 BE `spark_errors.h` 把 `"assert_true"` 加回 `kSparkAlwaysRaisingFunctions`:
   - `SparkSelectiveEvalTest.assertTrueIsNotARaisingFunctionForTheDefaultDialect` 变红(`spark_function_always_raises("assert_true")` 为 true,函数节点和 IF 的 `may_raise_error()` 为 true);
   - FE `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` 变红(两边名单不一致;这条不需要重编 BE,它读的是头文件文本)。
2. 贴出输出后恢复。两边都加回去时一致性单测是绿的,只有新 gtest 红,所以取红要按第 1 步只改一边。

### 给实施者的补充(D6)

在 `ansi_errors` 探针里加三条,两版 Spark、`ansi=true` 实测后与 F-6 的期望对照:`cast(2147483647.5D as int)`(期望 2147483647)、`cast(-128.9D as tinyint)`(期望 -128)、`cast(128.0D as tinyint)`(期望 `CAST_OVERFLOW`)。实测与期望不符时回报,不要改 allowlist 迁就。
