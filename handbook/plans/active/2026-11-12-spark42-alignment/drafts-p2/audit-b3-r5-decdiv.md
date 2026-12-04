# audit-b3-r5:dec_div 在 Spark 方言下外层 3.4× 的根因

分支 `feature/spark-sql-dialect-4.1`,HEAD `a9551f66dc6`。只读:只跑了 EXPLAIN 和不扫表的常量 SELECT,读了 FE audit 日志和 FE 保留的 profile;没有编译，也没有改源码。

查询(`/tmp/b3-gate21.py` 的 `dec_div`):

```sql
SELECT sum(cast(a as decimal(18,4)) / cast(nullif(b,0) as decimal(18,4))) FROM spark_t3_perf.big
```

## 结论(推翻了"FE 规划慢"这个前提)

1. **FE 规划不慢。** 用 Spark 语法的 `EXPLAIN EXTENDED` 规划出真正的 Spark 计划(含 `spark_decimal_divide`),3 次 wall 分别是 36/33/37 ms;默认方言 `EXPLAIN` 是 28 ms。两边是同一个量级，所以分析器改写、常量折叠和优化器都不是瓶颈。
2. **多出来的约 2.2 s 花在 BE 执行上。** 08:04 门禁那几轮的 audit 日志(`output/fe/log/fe.audit.log`)里，同一条语句交替出现两组值:

   | 方言 | Time | CpuCostNs | QueryFEAllocatedMemory |
   |---|---|---|---|
   | StarRocks(StmtId 64853/64860/64867) | 901 / 904 / 912 ms | 13.2e9 / 13.5e9 / 13.4e9 | 0.68 MB |
   | spark(StmtId 64857/64864/64871) | 3221 / 3208 / 3175 ms | 47.8e9 / 48.5e9 / 46.5e9 | 5.36 MB |

   CpuCostNs 是 BE 的 CPU 累计，比值 3.6×,和 wall 的 3.4× 吻合。按 1e8 行算，每行多了约 346 ns 的 BE CPU。
3. **"profile ExecutionTime 1.00"这个数是无效的。** 门禁脚本的 `profile()` 用的是 `EXPLAIN ANALYZE ...`。Spark 语法只认 `EXPLAIN (LOGICAL|FORMATTED|EXTENDED|CODEGEN|COST)?`(`fe/fe-grammar-spark/src/main/antlr/com/starrocks/sql/parser/spark/gen/SparkSqlBaseParser.g4:179`),不认 `ANALYZE`,所以解析失败后经 `SparkDialect.parse` 的 `DialectDowngradePolicy.rollback`(`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDialect.java:66-72`)降级给 StarRocks 解析器，跑的是**原生计划**。证据:profile `01a1dc86-127e-71d6-a4aa-37aff4d52223`(08:05:36,`sql_dialect: StarRocks -> spark`,`spark_ansi_enabled -> true`)里 `spark_decimal_divide` 出现 0 次,TotalTime 946 ms,和原生执行时间相同。`EXPLAIN VERBOSE` 也一样会降级:在 spark 会话里它给出的是原生的 `/`、结果类型 `DECIMAL128(38,10)`,而 `EXPLAIN EXTENDED` 给出的是 `spark_decimal_divide`、结果类型 `DECIMAL128(38,20)`。
   **影响面:N33 口径下 14 格的 profile 比值，实际都是原生对原生，全部无效，不只 dec_div。** 只有外层 wall 比值是真的 Spark 对原生:LEGACY 的 and_pred 1.18、ANSI 的 CASE 1.45、gsum 1.27 等，都应当重新看。

## 两个计划的差别(`EXPLAIN EXTENDED` 与原生 `EXPLAIN VERBOSE`)

- 原生:`sum[ cast(cast(a AS DECIMAL64(18,4)) AS DECIMAL128(38,4)) / cast(cast(nullif(b,0) AS DECIMAL64(18,4)) AS DECIMAL128(38,4)) ]`,结果 `DECIMAL128(38,10)`。除法、cast 和 sum 都是原生的向量化实现。
- Spark:
  - `3 <-> spark_decimal_divide(cast(spark_cast_decimal(cast(a AS BIGINT),18,4,0) AS DECIMAL128(18,4)), cast(spark_cast_decimal(cast(if(b=0,NULL,b) AS BIGINT),18,4,0) AS DECIMAL128(18,4)), 0)`,结果 `DECIMAL128(38,20)`;
  - 聚合是 `spark_sum(3, 0)`,中间状态 VARBINARY,结果 `DECIMAL128(38,20)`。

  整个表达式树只有 3 个 Spark 函数节点，没有重复嵌套，也没有膨胀，问题不在树的形状。

## BE 侧的嫌疑点(静态阅读，未实测，按每行代价由大到小估计)

1. `spark_sum` 遇到含 NULL 的输入列时，走的是逐行虚调用。`nullif(b,0)` 会产出 NULL,于是 `SparkNullableAggregateFunctionVariadic::update_batch_single_state`(`be/src/exprs/agg/spark_nullable_aggregate.h:165-181`)里的 `build_data_columns` 返回 false,该 chunk 的每一行都走 `update()`(`:80-104`)。这一行里要做逐列 is_null 判断、虚调用 `nested_function->update`,还要再进 `do_update`(`be/src/exprs/agg/spark_sum.h:110-126`),每行都会调 `spark_sum_init_metadata` 并检查 mode。原生的 nullable sum 有按 null 掩码批处理的路径。
2. `spark_decimal_divide` 的结果 scale 是 20(R1 的语义),被除数要乘 10^20(`be/src/exprs/spark_math_functions.cpp:1086-1108`,fast path)。被除数因此远大于 2^64,`__divti3` 和 `__modti3` 各要做两次 128/64 长除，两个都调。原生只乘 10^10,高 64 位通常小于除数，各一次长除。这一项是 R1 语义带来的固有成本，只能把 `/` 与 `%` 合成一次 divmod 来减半，不能去掉。
3. `spark_cast_decimal<BIGINT>` 逐行调 `rescale_spark_decimal_int128`(`be/src/exprs/spark_math_functions.cpp:910-927`)。shift>0 时，每行都做 `numeric_limits<int128_t>::max() / factor`,这是一次 128 位除法。factor 在一个批次里是常量，可以提到循环外。两列各一次。
4. 多了一层 `cast(INT AS BIGINT)` 的列物化，还有 `ColumnBuilder` 逐行 `append` 和 switch(`be/src/exprs/spark_decimal_cast.h:238-253`)。

以上 4 项加起来是否到得了每行 346 ns,没有实测，无法分摊;估计第 1、2 项是大头。

## 改法

**这次没有改源码。** 原因有两条:

- 简报的修复范围是 FE(分析器改写、常量折叠、优化器钩子),而 FE 已被证据排除。
- BE 热循环的改动要靠 profile 分摊才能定，我这边不能执行扫大表的查询(已被拦截),也不能编译。

可选改法(需要先定，见文末):

- A(BE,`spark_nullable_aggregate.h:165`):`update_batch_single_state` 输入有 NULL 时，不再逐行调 `update`。改成一次取出 null 掩码，再交给 nested 的批量入口，例如给 `SparkSumAggregateFunction` 加一个带 null 掩码的 `update_batch_single_state_nullable`,在一个紧凑循环里跳过 NULL、累加、计数。语义不变。
- B(BE,`spark_math_functions.cpp:1092-1093`):`dividend / right` 与 `dividend % right` 改成先求商，再用 `dividend - quotient * right` 得余数，省掉一次 `__modti3`;结果逐位相同。
- C(BE,`spark_math_functions.cpp:921-922`):`rescale_spark_decimal_int128` 的溢出上下界按 shift 查预计算表，或者由调用方在循环外算好传进来，去掉每行一次的 128 位除法。
- D(FE,门禁工具，不是产品代码):profile 改用 Spark 方言能解析的方式采集。办法是 `set enable_profile=true` 后执行真实语句，再用 `analyze profile from '<query_id>'` 取 profile。另一个办法是让 Spark 方言支持 `EXPLAIN ANALYZE`,这是产品决策。

## 测试与取红方法

不依赖墙钟时间。

- 对 A:在 BE 单测 `be/test/exprs/agg/` 里，仿照现有的 `spark_grouped_state_batch_path_count()` 计数器(`spark_nullable_aggregate.h:128-130`,BE_TEST 下自增),给 single_state 路径加一个计数器 `spark_single_state_per_row_update_count()`,在逐行 `update` 的回退分支里自增。用例构造一个 4096 行、含 NULL 的 nullable DECIMAL128 列，调 `update_batch_single_state`,断言计数器为 0,并断言 sum 与 count 等于逐行参考值。
  **改前为什么红**:改前含 NULL 的 chunk 必然走 `:172-175` 的逐行回退，计数器等于 4096。
- 对 B 和 C:这两项是等价变换，不新增计数器。现有 `spark_decimal_divide` 与 `spark_cast_decimal` 的 BE 单测(含 HALF_UP、负数、边界溢出)保持全绿，就证明结果逐位相同。
- 对 D:在 FE 加一条单测，断言 Spark 方言下 `EXPLAIN ANALYZE SELECT ...` 的 `getParsedDialect()` 是 `STARROCKS`(锁住"它会降级"这个事实，并在门禁说明里引用)。或者，如果决定支持它，断言是 `SPARK`。
  **改前为什么红**:若决定支持，现状是降级，断言 `SPARK` 必红。

## 给实施者的测试指令

先实测分摊，再决定 A/B/C 做哪几项。下面这几条在容器空闲时跑，每条 3 次取中位数，各自都会真扫 `big`:

```sql
set sql_dialect='spark'; set enable_profile=true;
-- V0 全量
SELECT sum(cast(a as decimal(18,4)) / cast(nullif(b,0) as decimal(18,4))) FROM spark_t3_perf.big;
-- V1 去掉除法:只剩 spark_cast_decimal + spark_sum
SELECT sum(cast(a as decimal(18,4))) FROM spark_t3_perf.big;
-- V2 除法但无 NULL 输入：区分 A 的逐行回退(b+1 是否恒非零，先按表结构确认)
SELECT sum(cast(a as decimal(18,4)) / cast(b + 1 as decimal(18,4))) FROM spark_t3_perf.big;
-- V3 除法但换原生聚合:max 不是 spark_sum 时，单看 spark_decimal_divide 的成本
SELECT max(cast(a as decimal(18,4)) / cast(nullif(b,0) as decimal(18,4))) FROM spark_t3_perf.big;
```

每条跑完后执行 `show profilelist limit 1`,再执行 `analyze profile from '<id>'`,对比 PROJECT 与 AGGREGATION 两个算子的时间，并和 `sql_dialect='StarRocks'` 下的同一条比。若 V2 明显快于 V0,就做 A;若 V3 的 PROJECT 仍是原生的 2× 以上，就做 B/C。改完 L0 跑 BE 的 `spark_sum`、`spark_nullable_aggregate`、`spark_math_functions` 相关单测，再按上面的方法复测 V0。

## 需要决定的事

1. **N33 性能门禁的 profile 数据作废，是否重测**:14 格的 profile 比值，实际是原生对原生。建议门禁脚本改用 D 的采集方式后重测;外层 wall 比值中，and_pred、CASE、gsum 那几格高于 1.05 的，也要重新看。
2. **dec_div 是否优化，做哪几项**:A/B/C 都是 BE 改动，超出了本次简报的 FE 范围。A 收益可能最大，而且对所有"含 NULL 的 Spark DECIMAL sum"都有效;B/C 收益小但零风险。R1 带来的 scale 20 固有成本无法消除，所以即使全做，也可能回不到 1.0×。建议先按上面的指令实测，再定。
3. **`EXPLAIN ANALYZE`/`EXPLAIN VERBOSE` 在 Spark 方言下静默降级为原生计划**:这会误导用户和门禁。是在 Spark 方言里支持它们，还是拒绝并提示用 `EXPLAIN EXTENDED`/`COST`,还是保持降级并写进文档，属于产品决策。
