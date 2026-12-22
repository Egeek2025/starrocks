# 第 32 批:合并上游 branch-4.1(7ed986b9703)的冲突与语义审计

范围:ours = e08e5ea446d,theirs = 7ed986b9703,基点 bd19a0424e1,251 个上游提交,14 个冲突文件。
**只改了文件内容:没有编译,没有跑 Java/C++ 单测和集群用例,没有 git add/commit。** 除"已验证"一节外,本文结论都来自读代码(推演)。

## 已验证

- 14 个冲突文件里没有残留冲突标记。
- checkstyle 10.21.1(离线命令行,用 `fe/checkstyle.xml` 去掉 `SuppressionXpathSingleFilter` 的副本)查 381 个改动的 Java 文件,无告警。它不检查类型和签名。
- `test_classify.py` 30 条通过。
- `functions.py` 自身无重复 id;`spark_functions.py` 里的 5–6 位数字与 `functions.py` 的 id 无交集。
- `plan-audit/toggle-fixes*.py` 里指向上游改动文件或 `SparkDialectHooks` 的 75 个锚点,与 HEAD 比较命中次数,只有 P31-91、Q20 失效,已改。静态解析,没有实际执行 on/off。

## 1. 冲突怎么解

| 文件 | 解法 |
|---|---|
| `be/src/exprs/math_functions.h` | 两边都留(上游 `round_decimal256`,本分支 spark_ceil 等声明) |
| `be/test/exprs/agg/aggregate_test.cpp` | include 取并集 |
| `be/test/exprs/math_functions_test.cpp` | 两边用例都留 |
| `be/test/exprs/runtime_filter_test.cpp` | 留本分支一侧(上游侧为空);`runtime_filter.h`、`min_max_predicate.h` 与上游逐字节相同 |
| `SetExecutor.java` | import 取并集 |
| `DecimalV3FunctionAnalyzer.java` | 上游 `getFunctionOfRound(params, roundFn, argTypes)`,加本分支 `SparkDecimalFunctions.handles` 分支 |
| `QueryAnalyzer.java`(PIVOT) | 以上游为底,加两个 Spark 钩子,见第 2 节 |
| `ConstantOperator.java` | 字符串用上游 `compareCodePoints`;BINARY 分支只留一份 |
| `RewriteMultiDistinctRule.java` | `check()` 两边检查都留;`useCteToRewrite` 先 Spark 块,后上游 `hasMultiColumns`(含多参数条件) |
| `RelationTransformer.java` | 用上游的直接拒绝;P31-91 的 `setCorrelation` 去掉 |
| `DateLiteral.java` | 同一问题只留上游写法 |
| `DateLiteralTest`、`ConstantOperatorTest`、`ExpressionTest` | 第一个两边用例都留,后两个取上游块 |

`RelationTransformer`:与上游剩余的差异是浮点键归一、USING 隐藏键、`keepsLeftRows`/`keepsRightRows`、ON 作用域下标。没看出 07b70caae3a、30e251b049a、0fe3b66a45c 与上游 e8f0c9bce1e、d6a54fe61bd 冲突。

## 2. 重点语义(推演)

### PIVOT

原生方言完全按上游:保留 DISTINCT 与常量参数,后续参数读列时报错。Spark 方言改了 `SparkDialectHooks`:

- `pivotArguments` 换成 `pivotArgument`:读列的后续参数也包成 `CASE WHEN <pivot 值> THEN arg END`,常量不变。
- 新增 `keepPivotDistinctMarker`:重建的 DISTINCT 调用保留 Spark 标记,`SparkDistinctAggChecker` 仍能检查。

| Spark 方言写法 | 合并前 | 合并后 |
|---|---|---|
| `count(DISTINCT x)` | DISTINCT 丢失,静默错值 | 去重 |
| `sum/avg(DISTINCT x)` | 同上 | 去重(走多 DISTINCT 改写) |
| `max_by(x, y)`、`corr`、`covar_*` | y 看到所有 pivot 值的行,静默错值 | 两个参数都只看本 pivot 值的行 |
| percentile 类的比例、`eval_mode` 等常量参数 | 保留 | 不变 |

**这一处不是"保持现状"**:Spark 方言的结果会从错变对。已知缺口(上游就有):measure 里含子查询时 `visitPivotRelation` 只投影第一个参数。

### 其它

- **ConstantOperator 码点比较**:码点序等于 UTF-8 字节序,与 Spark 一致;只影响常量折叠与范围推导。
- **round 与 DECIMAL256**:Spark 没有 DECIMAL256,只影响 Spark 方言查询 StarRocks 的 DECIMAL256 列。
- **RewriteMultiDistinctRule**:Spark 的 `collect_set/collect_list(DISTINCT)` 已改成不带 distinct 的 `spark_collect_set`,碰不到上游新规则。

## 3. 自动合并文件里的语义变化(推演)

| 上游改动 | 对 Spark 方言的影响 |
|---|---|
| eb71cc56f4e 派生表 ORDER BY 先分析再丢弃 | 未知列、`SELECT DISTINCT a ... ORDER BY b` 现在报错,与 Spark 一致。**风险**:派生表(无 LIMIT)的 ORDER BY 含子查询,以前被静默丢弃能跑,现在报"ORDER BY 不支持子查询";Spark 允许不相关标量子查询。docs 的 Unsupported 已有"`ORDER BY` 中的子查询" |
| 30119c17bb1 集合运算的 ORDER BY 拒绝聚合/窗口/子查询 | 同一检查也作用于 Spark 方言,看回放 |
| 656ccfbb65c ORDER BY ALL | Spark 解析器不产生该节点,无影响 |
| 5f7b916fa24 QueryTransformer 外层作用域 | 与 P31-95/97/98 的 `projectForOrder` 改动文本上兼容 |
| trim/ltrim/rtrim 第二参数须为常量 | 报错由 BE 移到 FE,文字变为 `The second parameter of trim must be a constant string`;expected 与 test_spark R 里没搜到旧文字 |
| `url_decode` 接受小写十六进制 | 更接近 Spark |
| 新内建 `try_url_decode`(30423) | 不在 Spark 3.5.2 名单,`SHARED_FUNCTION_COUNT`(192)预计不变;`SparkFunctionCatalog` 仍按未支持拒绝,后续可映射 |
| 73033d4adfc DECIMAL256 DIV | Spark 走 spark_divide,不受影响 |
| ReduceCastRule 不再消去经 BOOLEAN 的 cast | 对 Spark 也正确 |
| FULL OUTER USING 按等值兼容类型合并 | 字符串/数值混用的 USING 需靠 P31-93 的用例确认 |

- thrift:上游只加 `TQueryOptions` 228 `enable_sleep_function`;本分支用 `Exprs.thrift` 的 1000 `spark_array_access`,不撞号。
- 签名:没发现本分支新代码仍按旧签名调用。最终以编译为准。
- 依赖:上游升了 jackson 2.21.8、zookeeper 3.9.7、staros 4.1.8、netty-tcnative 2.0.84、compress-lzf 1.2.0、postgresql 42.7.15,**离线构建要先备好**。
- 没有细读(本分支改动少,只看过合并文本或未看):`AstBuilder`、`InsertOverwriteJobRunner`、`MVRefreshProcessor`、`LocalMetastore`、`FrontendServiceImpl`、`ColumnPrivilege`、`MvUtils`、`DecodeCollector`。

## 4. 期望与文档

已改(期望都未跑过):

- `SubqueryInSetOperationTest`:新报错 `Correlated subquery with UNION, INTERSECT or EXCEPT is not supported`。
- `SparkQueryExtTest`:`testDefaultDialectPivotKeepsOnlyTheMeasure` 改为 `testDefaultDialectPivotTakesConstantLaterArgumentsOnly`(分隔符保留,`max_by` 读列报错);新增 `testSparkPivotLimitsEveryArgumentToThePivotValue`、`testSparkPivotKeepsDistinct`。
- `test/sql/test_spark_b31_native_exists_union` 的 T 注释与 R 两处报错。R 按上游同类用例的格式手写,**需重录确认**。
- `classify.py` 加新报错的归类,`test_classify.py` 加一条;`docs/{en,zh,ja}/sql-reference/Spark_sql_dialect.md` 的报错文字。
- `toggle-fixes-p31.py` 的 P31-91 撤项,`toggle-fixes-q.py` 的 Q20 锚点,`b31/open-native.md`。

需实施会话重新生成:

- `expected/s42a.tsv`、`s35.tsv`:exists-joins-and-set-ops 17/18/20/22/24 与 in-set-operations 16/17/19/21/22/23/25/27,每个文件 13 条,预计只变报错文字、类别不变。
- 可能变化:pivot 类(含 DISTINCT、max_by)与派生表带 ORDER BY 的条目。

建议补:Spark 方言 PIVOT 的 test/sql 真实结果用例(`count(DISTINCT)`、`max_by`);目前 test_spark* 里没有 PIVOT 用例,单测只看计划。

## 5. 建议跑的测试

FE 先跑:

- 冲突直接相关:`SubqueryInSetOperationTest`、`JoinOnSetOperationSubqueryTest`、`SubqueryTest`、`PivotTest`、`PivotNonAggregateMeasureTest`、`AnalyzePivotTest`、`DistinctAggTest`、`ConstantOperatorTest`、`StringConstantCodePointOrderTest`、`DateLiteralTest`、`ExpressionTest`、`RoundDecimal256AnalyzeTest`、`DecimalFunctionNoMatchMessageTest`、`SetExecutorTest`。
- 自动合并相关:`DerivedTableOrderByValidationTest`、`OrderByAllExpansionTest`、`OrderByAggregateOnSetOperationTest`、`StructSubqueryOuterFilterTest`、`FullOuterJoinUsingComplexTypeTest`、`JoinUsingQualifiedNameTest`、`TrimRemoveCharsConstantTest`、`ReduceCastRuleTest`、`ValuesColumnAliasCountTest`、`DecimalIntDivideTest`、`ScalarSubqueryCountHavingTest`、`ScalarApply2AnalyticHavingTest`、`AnalyzeSingleTest`、`AnalyzeAggregateTest`、`AnalyzeStmtTest`、`WindowTest`、`JoinTest`。
- `com.starrocks.connector.parser.spark` 整包,重点 `SparkQueryExtTest`、`SparkDistinctAggregationTest`、`SparkSetOperationOrderByTest`、`SparkB31*`、`SparkFunctionDispositionTest`、`SparkFunctionAlignmentGuardTest`、`SparkDialectHooksGateTest`、`SparkB29StringDivideAndFloatConstantTest`、`SparkTPCDSPlanTest`。
- 然后是上游改过的全部测试:`git diff --name-only bd19a0424e1 origin/branch-4.1 -- 'fe/**/*Test.java'`(187 个)。

BE:`aggregate_test`、`math_functions_test`、`runtime_filter_test`、`min_max_predicate_test`、`array_functions_test`、`case_expr_test`、`cast_expr_test`、`null_if_expr_test`、`string_fn_url_decode_test`、`json_functions_test`、`subfield_expr_test`、`utility_functions_test`、`column_reader_writer_test`、`variant_converter_test`,加全部 Spark gtest。

test/sql:

- 先跑 `test_spark_*` 全部(重录 `test_spark_b31_native_exists_union`)、`test_pivot`、`test_subquery`、`test_set_operation`、`test_order_by`、`test_binary_type`(`test_varbinary_constant_compare` 两边都改过)。
- 再跑 `test_agg`、`test_agg_function`、`test_array_fn`、`test_cast`、`test_decimal`、`test_function`、`test_grouping_sets`、`test_join`、`test_json`、`test_limit`、`test_low_cardinality`、`test_nullif`、`test_string_functions`、`test_trino_dialect`、`test_window_function`、`test_materialized_view`。

最后跑 sqltest 四模式回放,对照第 4 节的预期变化。
