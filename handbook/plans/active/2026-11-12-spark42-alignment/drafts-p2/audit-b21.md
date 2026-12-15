# 第 21 批审计报告：浮点键、NaN 排序与 max/min(实现部分)

调查见 `audit-b21-survey.md`,人定方案见 `batch21-float-hash-group.md` 第 4、5 节。本文件记录实现、NOT IN 规则、测试、旧顺序断言、allowlist 删除项和实施者清单。审计代理只改了工作树：没有编译，没有提交，没有碰 hpdev,集群只读查询。

## 1 结论

- 第 1 层(只在 Spark 方言生效):
  - 连接键、`EXISTS`/`NOT EXISTS`、左反连接、窗口分区键:在 AST 上改写，视图里也保留。
  - `GROUP BY`、`SELECT DISTINCT`、`UNION`/`INTERSECT`/`EXCEPT`、`IN` 子查询：在规划器里改写，视图里不保留(第 7 节 1)。
  - 以上键先规范化:-0.0 归 0.0,所有 NaN 归成一个值,NaN 等于 NaN。
  - `count(DISTINCT 浮点)` 按规范化后的值计数。
  - `max`/`min` 改走 `spark_max`/`spark_min`,`array_max`/`array_min` 改走 `spark_array_max`/`spark_array_min`,NaN 最大。函数名变了，所以 meta scan 改写不再匹配。
  - `NOT IN` 子查询按 Spark 的 NAAJ 规则(第 3 节)。
- 第 2 层(原生):
  - `SorterComparator<float/double>` 改成全序,NaN 最大，所有 NaN 相等,-0.0 等于 0.0。排序、TopN、归并、窗口边界、ASOF 都经过它。
  - `array_sort` 的浮点比较器改用同一个全序，满足严格弱序。
  - 哈希、序列化、exchange 都没动。
- 第 3 层不做(人定):原生哈希、序列化与 exchange 的浮点键;原生 `max`/`min` 的初值(全 NaN 时返回 ∓DBL_MAX,`max({-inf})` 返回 -DBL_MAX)。都记为已知问题。
- 数组集合函数、ColumnExprPredicate:不做。

## 2 设计与改动清单

### 2.1 后端

| 文件 | 项 | 内容 |
|---|---|---|
| `be/src/exec/sorting/sort_helper.h` | T1 | 浮点 `SorterComparator::compare`:先判 isnan,两边都是 NaN 返回 0,一边是 NaN 时它更大;其余按 `==`/`<`(-0.0 与 0.0 相等) |
| `be/src/exprs/array_functions.tpp` | T2 | `ArraySort::_sort_column` 在 `lt_is_float<LT>` 时用 `SorterComparator::compare(...) < 0`;加 `#include "exec/sorting/sort_helper.h"` |
| 同上 | T5 | 新类 `SparkArrayMinMax<isMin>` 与 `ArrayArithmetic::spark_array_max/min`:跳过 NULL,以第一个元素为种子，用 T1 的严格比较(相等时保留先出现的),空数组返回 NULL |
| `be/src/exprs/array_functions.h` | T5 | `ArrayFunctions::spark_array_max<type>` / `spark_array_min<type>` 包装 |
| `be/src/exprs/spark_math_functions.{h,cpp}` | T3 | `spark_normalize_floating`(FLOAT→FLOAT,DOUBLE→DOUBLE),`spark_float_key`、`spark_float_naaj_key`(→BIGINT:加宽成 double 后取位;前者 -0→0 且 NaN 规范化，后者只规范化 NaN)。常量与全 NULL 输入单独处理 |
| `be/src/exprs/agg/maxmin.h` | T4 | `SparkMax/MinAggregateData`(初值 -inf / NaN)与 `SparkMax/MinElement`:max 遇 NaN 即 NaN;min 跳过 NaN,除非全是 NaN;`equals` 认 NaN |
| `be/src/exprs/agg/factory/spark_aggregate_resolver.cpp` | T4 | 注册 `spark_max`/`spark_min`(FLOAT、DOUBLE,可开窗) |
| `gensrc/script/spark_functions.py` | — | fn id 400189–400198:`spark_normalize_floating`×2、`spark_float_key`×2、`spark_float_naaj_key`×2、`spark_array_max`×2、`spark_array_min`×2(188 个 id 无重复) |

### 2.2 前端

| 文件 | 项 | 内容 |
|---|---|---|
| `SparkFloatingComparisons.java` | T6 | 跨关系的 `=`/`<=>` 改成 `spark_float_key(a) op spark_float_key(b)`,仍是 BIGINT 等值，所以还是哈希连接(原来是原生等值,NaN 不匹配) |
| `sql/analyzer/QueryAnalyzer.java`(第 2 轮) | T13 | `visitJoin` 保留分析后的 ON 谓词并写回 `join.setOnPredicate`。原来丢弃 `analyzeExpression` 的返回值，ON 谓词的根被 Spark 改写替换时(单个等值 `a.tf = b.tf`)改写丢失，只有 AND 等复合谓词里的子节点改写因 `setChild` 而保留(见 10.13) |
| `SparkDialectHooks.java` | T9 | 窗口 `PARTITION BY` 的浮点表达式包成 `spark_normalize_floating(p)`(常量和已包过的跳过) |
| `sql/ast/Relation.java`、`SparkAstBuilder.java` | — | `Relation` 新增 `dialectContext` 标记,SparkAstBuilder 给它造出的每个 Relation 打上 `SparkSemantics.current()` |
| `plan/SparkFloatingKeys.java`(新) | — | `isSpark(Relation)`、`anySpark(List<Expr>)`、`isFloating`、`normalize(ScalarOperator)`、`key(value, naaj)` |
| `QueryTransformer.java` | T7 | Spark 查询块:`aggregate()` 在投影上加规范化列作分组键(聚合参数仍读原值);`distinct()` 把规范化列放进表达式映射;grouping sets 不做 |
| `RelationTransformer.java` | T8 | Spark 的 `UNION DISTINCT`、`INTERSECT`、`EXCEPT`:每个子节点上加规范化投影;`UNION ALL` 不动 |
| `SqlToScalarOperatorTranslator.java` | T10 | Spark 的 `IN`/`NOT IN` 子查询，两边都是浮点时:左边 `key(left, notIn)`,子查询根上加投影算右边的 key,`SubqueryOperator` 用这个新根 |
| `SparkFunctionRewriter.java` | T11、T12 | `count(DISTINCT 浮点)` 的参数包成 `spark_float_key`;浮点 `max`/`min` → `spark_max`/`spark_min`;浮点数组 `array_max`/`array_min` → `spark_array_*` |
| `SparkAggregateBuiltins.java`、`SparkFunctionNames.java`、`FunctionSet.java` | — | 注册与常量;`spark_max`/`spark_min` 进 `AGGREGATES_WITHOUT_AGG_STATE` |
| `SparkStatisticsEquivalents.java` | — | `spark_max`/`spark_min` 的统计按 `max`/`min` 算;三个 key 函数取第一个参数的统计 |
| `SparkFunctionAlignment.java`、`tools/spark-compat/golden/function_status.csv` | — | 去掉 `max`、`min`、`array_max`、`array_min` 的 ACCEPT_DOCUMENTED;csv 的 max/min 行改为 aligned、fe+be、21(保留 CRLF) |

`sort_array`/`array_sort` 不需要方言改写，由 T2 修好。`greatest`/`least` 第 18 批已经改写过。

### 2.3 其他产出

- 文档:`docs/en/sql-reference/Spark_sql_dialect.md`
  - 新增 Keys、max/min、Sort order of NaN 三条。
  - 改写原来"Ordering and grouping"一条为视图等限制。
  - 改写 `DISTINCT` 一条和 join 一句。
- harness 探针:`tools/spark-compat/diff/probes/b21_float_keys.sql`,约 40 条 `b21_*`。
- test/sql:
  - `test/sql/test_spark_b21_float_keys/T`:Spark 方言,56 条查询加 1 条原生对照。
  - `test/sql/test_sort_nan/T`:原生，排序、TopN、rank、窗口、array_sort,以及 1 万行的归并。
  - 两个 R 由实施者录。
- 性能:`$PLAN/b21/`,包括 `perf-float-join.sql`、`perf-float-agg.sql`、`perf-sort-nan.sql` 和 `README.md`。
- 撤改:`$PLAN/plan-audit/toggle-fixes-t.py`,T1–T5 为后端项,T6–T13 为前端项(T13 第 2 轮加)。
  - 本机做过一次 off→on 全量往返，前后 `git diff` 的 sha256 相同。
  - 重复 off 或 on 都会跳过，没有 REVERTED 残留。
- `cycle.sh`:
  - `revert` 认 T 项，只能按项撤。
  - `revert-be` 认 T 项。
  - 同步前缀加 `-t`。
  - `sql-record` 放行 `sql/test_sort_nan`。

## 3 IN / NOT IN 的 Spark 规则(本机 Spark 3.5.2、4.2.0 实测，两版一致，除标注处)

| 形式 | 计划 | -0.0 与 0.0 | NaN 与 NaN |
|---|---|---|---|
| `x IN (v, ...)`、`x NOT IN (v, ...)`(列表) | `In` 表达式，用 Spark 的等值 | 相等(`0.0 IN (-0.0)` 为真;`NOT IN (-0.0, NaN)` 排除 0.0 和 NaN) | 相等 |
| `x IN (SELECT ...)` | 左半连接,NormalizeFloatingNumbers | 相等 | 相等 |
| `EXISTS`、`NOT EXISTS`、`LEFT ANTI JOIN`(相关等值) | 半/反连接，规范化 | 相等 | 相等 |
| 单列 `x NOT IN (SELECT ...)` | 默认 NAAJ(`BroadcastHashJoin` null aware),比较 UnsafeRow 的字节 | **不相等**:`0.0 NOT IN (SELECT -0.0)` 为真，`-0.0 NOT IN (SELECT 0.0)` 为真 | 相等(NaN 写进 UnsafeRow 时已规范化) |
| 单列 NOT IN,`spark.sql.optimizeNullAwareAntiJoin=false` | BNLJ,用 Spark 等值 | 相等 | 相等 |
| 单列 NOT IN,`autoBroadcastJoinThreshold=-1` | 4.2 走 BNLJ(相等);3.5 仍走 NAAJ(不相等) | 版本相关 | 相等 |
| 多列 `(x, y) NOT IN (SELECT ...)` | 3.5 BNLJ,4.2 BHJ 加残余条件 | 相等 | 相等 |

本批按默认配置对齐：单列 NOT IN 子查询用 `spark_float_naaj_key`(只规范化 NaN,保留 -0 的位),其余子查询形式用 `spark_float_key`。列表形式第 18 批已经按 Spark 等值实现。期望值见 T 文件 I1–I5。

**没有核实**:键为常量对 `(c, 1)` 的 NOT IN 子查询会被折叠成单列的 null aware 路径。它的结果与单列路径一致(第 1 行 0.0 留下),但没有打出这条查询自己的计划;当时运行的 EXPLAIN 用的是另一条查询。本批没有为多列 NOT IN 做特殊处理(多列子查询在 StarRocks 里本来就不支持 NOT IN 多列)。

## 4 测试

| 层 | 用例 | 覆盖 |
|---|---|---|
| BE gtest | `ChunksSorterTest.floating_compare_nan_is_the_greatest`、`floating_sort_puts_nan_last_ascending_first_descending`、`floating_sort_with_many_nan_is_ordered` | T1 |
| BE gtest | `ArrayFunctionsTest.array_sort_floating_nan_is_the_greatest` | T2 |
| BE gtest | `ArrayFunctionsTest.spark_array_max_min_floating` | T5 |
| BE gtest | `SparkFloatKeyTest.zeroNanAndNull`(含另一种 NaN 位型 0xfff8000000000001、FLOAT、常量、全 NULL) | T3 |
| BE gtest | `SparkMaxMinTest.nanIsTheGreatest`(update、serialize、merge、finalize)、`SparkMaxMinTest.windowFrameWithNan`(可移除窗口) | T4 |
| FE | `SparkB21FloatKeysTest` 五条:连接、分组/去重/分区、集合运算、子查询与 count distinct、max/min 与 array_max/min,比较 Spark 与原生计划 | T6–T12 |
| test/sql | `test_spark_b21_float_keys`:期望值都是 Spark 3.5.2 实测(4.2.0 相同),4.2+ANSI 抽查 8 条 | 第 1 层端到端 |
| test/sql | `test_sort_nan`:原生 ORDER BY 升降序、TopN、FLOAT、rank、DOP 1 与 4 的窗口分区、array_sort、1 万行多桶归并 | 第 2 层 |
| harness | `b21_float_keys.sql` | 两版本、legacy/ansi |

## 5 第 2 层对原生旧顺序的影响(逐条)

T1 改变了默认方言里 NaN 的排序位置(原来按 0 排)。检查结果如下。

| 位置 | 结论 |
|---|---|
| `test/sql/*/R` 中含 nan/NaN 输出的 10 个文件 | 只有 test_percentile_approx_weighted、test_runtime_filter_nan、test_zonemap_nan、b18 的结果里出现 NaN,而且都是 `ORDER BY id` 或聚合结果，不按浮点值排序，所以不受 T1 影响 |
| `test_spark_b18_semantics` | 受第 1 层影响(不是 T1):`select cast(max(x) as string)` 由 `Infinity` 变为 `NaN`;`array_max(array(x, 1.0D))` 第 3 行由 `1.0` 变为 `NaN`。**已改 R 的这两处和 T 的注释**(R 已存在,sql-record 不覆盖) |
| `test_spark_b16_leftovers` | `min(f)`/`max(f)` 只有一行 -0.0,spark_max/min 仍返回 -0.0,R 不变。视图 `v16o` 的 `group by round(d, 1)` 在视图里，规范化不生效，R 不变 |
| `test_zonemap_nan` | 原生 max/min 不受影响(第 1 层只在 Spark 方言生效)。原生 meta scan 仍在 |
| BE `ChunksSorterTest.test_nan` | 只断言不崩，不断言顺序，不受影响 |
| BE `MinMaxFilterNaNTest.topn_filter_keeps_infinities_and_nan` | TopN 运行时过滤：浮点列的 range pruner 不可达(`lt_is_float`),`evaluate_min_max` 放行 NaN(第 19 批)。改成 NaN 最大后，降序 TopN 的堆顶可能是 NaN,第 19 批的用例已覆盖 NaN 堆顶，不受影响 |
| BE `aggregate_test` 的 `spark_collect_set` | 去重走 `mark_floating_set_duplicates`,不经过 compare_at,不受影响 |
| `ArrayFunctionsTest` 已有的 array_sort 用例 | 没有 NaN,不受影响 |
| FE 测试 | Spark 方言里断言 max/min 计划的只有 `SparkAggregatePushDownGuardTest`(INT 参数，不改写)和 `DistinctAggGuardTest`(INT),都不受影响。`SparkB18SemanticsTest.testAJoinKeyStaysNative` 只改了注释，断言(连接仍为哈希连接)应仍成立，需实跑确认 |

其他经过 `compare_at` 的地方随 T1 一起改变:
- 原生 `sorted_streaming_aggregator` 的分组边界：NaN 不再和 0 合成一组。
- `analytor` 的分区边界。
- `local_exchange` 的有序归并。
- `array_functions.cpp` 第 1842 行 `array_top_n` 一类的降序比较。
- `array_sort_lambda_expr` 的去重(`ElemEqual`)。

`tablet_info`、`range_router` 的分区路由不接受浮点列。

## 6 性能

见 `$PLAN/b21/README.md`。新增开销：
- 连接、分组、count distinct 每行多一次标量函数。
- 排序比较多两次 isnan。

阈值 10%。基线要在部署 b21fix 之前，在当前集群上量。超阈时可以考虑的处理:
- 连接键：只对可能含 -0/NaN 的列做规范化。无法静态判定，所以不推荐。
- 把 `spark_float_key` 改成 JIT 友好的表达式，例如 `if(x != x, 常量, x + 0.0)` 后 bitcast。
- 排序：比较器改成先比位型的快路径。

结果由需求负责人判断。

## 7 风险与没把握的地方

1. **视图**:Spark 视图的主体以原生 SQL 保存、重新解析。规划器层的规范化(GROUP BY、DISTINCT、集合运算、IN 子查询)在视图里会丢失。AST 层的改写(连接、窗口分区、count distinct、max/min 函数名)随视图文本保存，不会丢失。已写进文档。
2. 以下情况没有规范化:
   - `GROUPING SETS`、`ROLLUP`、`CUBE`、`PIVOT`、`JOIN USING`。
   - 聚合参数本身是分组键时，仍读原值。例如 `collect_list(x) group by x` 保留 -0.0,Spark 里是 0.0。
3. `Relation.dialectContext` 标记依赖 SparkAstBuilder.visit 经过每一个 Relation。如果某些 Relation 由分析器另造(如 CTE 展开、子查询改写后新建的 SelectRelation),就拿不到标记。`QueryTransformer` 另外用 `anySpark(groupBy)` 兜底，但 DISTINCT 和集合运算没有兜底。test/sql 的用例全部用 CTE,可以借此验证。
4. 相关 `IN` 子查询：子查询根上加了投影，可能影响相关列的解析或 apply 改写(去相关、半连接改写)。FE 测试只覆盖了非相关的情况。
5. `count(DISTINCT x), sum(DISTINCT x)` 同一浮点列出现时:
   - count 的参数变成 `spark_float_key(x)`,sum 仍是 `x`。两个 distinct 列不同，计划会从单列 multi distinct 变成多列 distinct(可能走 CTE 拆分)。
   - 结果正确，但 `DistinctAggGuardTest` 的守卫是否会在某种单阶段形状下误报，需要实跑核对。
6. **全部未编译**。最可能出问题的几处:
   - `spark_math_functions.cpp` 里 `ColumnPtr(...)` 包装与 `NullableColumn::create(result, NullColumn::create(*null_column))`。
   - `maxmin.h` 新模板在 `MaxMinAggregateFunction` 里能否实例化，取决于 State/Element 接口与现有 Max 的一致程度。
   - `SparkArrayMinMax` 的模板签名。
   - FE 的 `ExprUtils.getBuiltinFunction` 参数。
   - `normalizeFloatingKeys` 里 `columnRefFactory.create(Expr, ...)` 的重载。
7. `spark_max`/`spark_min` 不走 meta scan,也不走聚合下推中按名字匹配的优化。按 `SparkStatisticsEquivalents` 的统计，估算不变，但部分物化视图改写按函数名匹配 max/min,可能失效。
8. T1 下 `-0.0` 与 `0.0` 比较相等，但原生哈希仍区分二者。原生窗口 `PARTITION BY` 在多实例下：哈希分发把 -0/0 分开，单实例的 compare_at 又会把它们合并。NaN 也有同样的问题，前提是 NaN 位型不同。这是第 3 层，已知不修。
9. 原生 `max({-inf})` 返回 -DBL_MAX,全 NaN 时返回 ∓DBL_MAX(第 3 层，已知问题，未修)。
10. harness 里 `dist_double_signed_zero`(8 条)的 count 已对齐，但 `avg(DISTINCT)` 仍不同，这一条应保留，理由改写。

## 8 第 18 批 allowlist 中本批修好后应删除的条目

理由写着 "scheduled as batch 21" 的共 44 行，即 11 个探针 × (3.5、4.2) × (LEGACY、CORRECTED):

`b18_nan_order_asc`、`b18_nan_order_desc`、`b18_nan_group`、`b18_nan_distinct`、`b18_nan_join`、`b18_nan_minmax`、`b18_nan_minmax_small`、`b18_nan_sort_array`、`b18_nan_array_max`、`b18_nan_join_and`、`b18_nan_exists`

这些行都应删除，前提是部署后 harness 实跑这些探针与 Spark 一致。如果仍有不一致，保留该行并写明原因。`b18_nan_cmp_*` 等比较类条目不属于本批，保留。`dist_double_signed_zero` 改理由，不删(第 7 节 10)。

## 9 未做

- 数组集合函数(另一批)。
- ColumnExprPredicate。
- 第 3 层。

## 10 实施者清单(第 21 批，构建名 b21fix)

基线 HEAD `7324a4fed58`。审计代理放在工作树里的改动见第 2 节，都未编译、未提交。本机已做 `toggle-fixes-t.py off` 再 `on` 的全量往返，`git diff` 前后一致;`bash -n cycle.sh` 通过。

下面的命令都在 dev03 上执行，目录为 `$PLAN`,只用固定入口。任何一步与期望不符，贴出原文并 STOP。

### 10.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。同步前缀内变化的文件:be/src 7 个、be/test 3 个、fe/ 16 个(main 改 13 个、新文件 SparkFloatingKeys.java、SparkB18SemanticsTest、
# SparkB21FloatKeysTest.java)、gensrc 1 个、toggle-fixes-t.py 1 个
```

### 10.2 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "ChunksSorterTest.*:ArrayFunctionsTest.*:SparkFloatKeyTest.*:SparkMaxMinTest.*:SparkAnsi*:AggregateTest.*:MinMaxFilterNaNTest/*.*:SortHelper*:MergeSort*" b21-be-green
# 期望:0 FAILED。新增 9 条
# STOP:编译失败(贴前 30 行，不要自己改代码);任何 FAILED
```

如果 `SortHelper*`、`MergeSort*` 匹配不到测试，去掉这两项即可，不要换成别的测试。

### 10.3 revert-be(先红)

```bash
./cycle/cycle.sh revert-be "ChunksSorterTest.floating_*" T1
./cycle/cycle.sh revert-be "ArrayFunctionsTest.array_sort_floating_nan_is_the_greatest" T2
./cycle/cycle.sh revert-be "SparkFloatKeyTest.*" T3
./cycle/cycle.sh revert-be "SparkMaxMinTest.*" T4
./cycle/cycle.sh revert-be "ArrayFunctionsTest.spark_array_max_min_floating" T5
# 期望：每条都有 FAILED
# STOP:NOT RED;REVERTED 残留;toggle 失败
```

### 10.4 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkB21FloatKeysTest,SparkB18SemanticsTest,SparkFunctionSemanticsTest,DistinctAggGuardTest,SparkAggregatePushDownGuardTest,SparkFunctionAlignmentTest,SparkStatisticsEquivalentsTest,SparkDowngradeScopeTest,SparkOutputColumnNameTest,SparkTypeofAggregateTest" b21-fe-green
# 期望：全部通过。不存在的类名(如 SparkStatisticsEquivalentsTest)从列表里去掉，不要替换
```

### 10.5 revert(先红，前端)

```bash
./cycle/cycle.sh revert SparkB21FloatKeysTest T6
./cycle/cycle.sh revert SparkB21FloatKeysTest T7
./cycle/cycle.sh revert SparkB21FloatKeysTest T8
./cycle/cycle.sh revert SparkB21FloatKeysTest T9
./cycle/cycle.sh revert SparkB21FloatKeysTest T10
./cycle/cycle.sh revert SparkB21FloatKeysTest T11
./cycle/cycle.sh revert SparkB21FloatKeysTest T12
# 期望：每条都是 RED。T7 与 T9 共用一个测试方法：撤 T9 时，窗口那一行的断言应先失败
```

### 10.6 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 10.7 构建 b21fix

```bash
./cycle/cycle.sh build b21fix
# 期望：三个 sha 前缀;starrocks_be 和 fe-core 都有变化
```

### 10.8 性能基线(部署前)

按 `$PLAN/b21/README.md`,在当前集群上把三个文件各跑 6 次，记下后 5 次。

### 10.9 deploy

```bash
./cycle/cycle.sh deploy b21fix
./cycle/cycle.sh status
# 期望：集群 sha 与 stage/b21fix 一致，进程启动时间晚于制品时间
```

### 10.10 test/sql 与 harness

```bash
./cycle/cycle.sh sql-record sql/test_spark_b21_float_keys
./cycle/cycle.sh sql sql/test_spark_b21_float_keys
./cycle/cycle.sh sql-record sql/test_sort_nan
./cycle/cycle.sh sql sql/test_sort_nan
./cycle/cycle.sh sql sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_runtime_filter_nan
./cycle/cycle.sh sql sql/test_zonemap_nan
```

核对要求:
- 两个新用例：逐条把 R 和 T 注释里的期望值对照。不一致的条目不要改 T,也不要改 R,贴出来 STOP。
  - Spark 用例里 `CAST(x AS STRING)` 的输出应为 `0.0`、`NaN`、`Infinity`。
  - 原生用例里 NaN 显示为 `nan`。
- b18 的 R 已由审计代理改了两处(第 5 节),应通过。
- 其余用例应通过。
- harness:按第 18 批的做法跑 `b21_float_keys.sql` 和 b18 的 nan 探针，两个版本、legacy/ansi 都要跑。然后按第 8 节删除 allowlist 行。

### 10.11 性能复测

按 README 复测三个文件，与 10.8 的基线比较。慢 10% 以上就 STOP。

### 10.12 停在拆分提交之前

写 `progress-b21.md`,等需求负责人审查放行。拆分提交建议:

1. `[BugFix] Order NaN after every FLOAT/DOUBLE value in sorts and array_sort`:T1、T2,ChunksSorterTest 与 array_sort 用例，`test/sql/test_sort_nan`。
2. `[Feature] Spark dialect: normalize FLOAT/DOUBLE keys`:T3、T6–T11 与 FE 的 Relation 标记,`SparkFloatingKeys`,gensrc,FE 测试中对应的部分。
3. `[Feature] Spark dialect: max/min and array_max/array_min with NaN the greatest`:T4、T5、T12,function_status.csv,SparkFunctionAlignment。
4. `[UT] SQL test for Spark float keys`:`test/sql/test_spark_b21_float_keys`、b18 的 R/T 修改、harness 探针、allowlist 删除行。
5. `[Doc] Spark dialect: float keys, max/min, NaN order`。
6. 审计材料:`toggle-fixes-t.py`、`cycle.sh`、`b21/`、本报告。

`SparkB21FloatKeysTest` 和 `spark_ansi_functions_test.cpp` 同时含 2、3 两组内容。如果嫌拆文件麻烦，可以把 2、3 两个提交合成一个。

### 10.13 第 2 轮(2026-12-16,progress-b21.md 00:06 的两个 fe-ut 失败)

**① `testJoinKeysAreNormalized:73` 的根因**:不是别名判断的问题。`differentRelations` 被调用时 slot 已经分析过(改写在 `ExpressionAnalyzer.bottomUpAnalyze` 的 `afterVisit` 里，子节点先分析),`SlotRef.tblName` 已由 `visitSlot` 设为 `Field.getRelationAlias()`,即 `a`、`b`,`TableName.equals` 比较 catalog/db/tbl,两者不同,`compare(..., joinKeyCheck=true)` 返回 `spark_float_key(a.tf) = spark_float_key(b.tf)`。问题出在调用方:
- `afterVisit` 的替换要靠调用方使用 `bottomUpAnalyze` 的返回值。非根节点由父节点 `setChild` 写回;根节点只能由调用方写回。
- `SelectAnalyzer.analyzeWhere` 用了返回值(所以 WHERE 里的连接键、相关 EXISTS 能改写)。
- `QueryAnalyzer.visitJoin` 调 `analyzeExpression(joinEqual, ...)` 时丢弃了返回值，所以 ON 子句只有一个等值时，整条改写被丢掉;`on a.tf = b.tf and a.tc = b.tc` 这种 AND 里的键不受影响。
- 第 18 批 ON 子句里的单个浮点比较(如 `on a.x < b.y`)、单个 `IN` 也有同样的问题，本次一起修好。
- 测试方法在第 73 行失败后就停了，同一方法里后面的 ON 用例(mixed、`<=>`)其实没跑到，不说明它们通过。

修法(T13):`visitJoin` 用返回值;返回的节点与原节点不同时，写回 `join.setOnPredicate`。另补了两条断言：不带别名的自连接 `from tall join tall t2 on tall.tf = t2.tf`,以及 AND 中的键。

**② `testMaxMinAndArrayMaxMin:160`**:测试写错。原生查询把聚合和 `array_max([tf, 1.0])` 放在同一条 SELECT 里,SR 本身非法。拆成两条，实现不动。

本轮改动文件:`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java`、`SparkB21FloatKeysTest.java`、`toggle-fixes-t.py`(加 T13)、本报告。本机做了一次全量 off→on 往返，含 T13,`git diff` 前后一致。

本轮重跑(dev03,`$PLAN`):

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK,本轮变化 3 个文件:QueryAnalyzer.java、SparkB21FloatKeysTest.java、toggle-fixes-t.py
./cycle/cycle.sh fe-ut "SparkB21FloatKeysTest,SparkB18SemanticsTest,SparkFunctionSemanticsTest,DistinctAggGuardTest,SparkAggregatePushDownGuardTest,SparkFunctionAlignmentTest,SparkDowngradeScopeTest,SparkOutputColumnNameTest,SparkTypeofAggregateTest,QueryAnalyzerTest,AnalyzeJoinTest" b21-fe-green2
# 期望：全部通过。QueryAnalyzerTest、AnalyzeJoinTest 是原生 ON 分析的抽查:原生方言不做根替换，返回值就是原节点，结果不应变化;类名不存在就去掉，不要替换
./cycle/cycle.sh revert SparkB21FloatKeysTest T6
./cycle/cycle.sh revert SparkB21FloatKeysTest T13
# 期望：两条都是 RED。T13 撤掉后,testJoinKeysAreNormalized 在第一个单等值 ON 处失败
```

之后接着做 10.5 中还没跑的 T7–T12,再做 10.6 及以后各步。BE 部分(10.1 之后的 be-ut、10.3)本轮没有改动，不用重跑。

