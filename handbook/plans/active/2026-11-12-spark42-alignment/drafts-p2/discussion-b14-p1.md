# 第 14 批(P1:get / now / percentile_cont)差分结果与方案讨论

2026-12-14。探针 `tools/spark-compat/diff/probes/p1_functions.sql`(36 条)。Spark 3.5.2、4.2.0(LEGACY,ansi=false)的输出与
l1fix4 集群上 SR 的输出在 `../research/evidence-p1fn/`。

## 已对齐(不用改)

- `get`:0 基取值、越界和负下标返回 NULL、NULL 数组/NULL 下标、嵌套、TINYINT/SMALLINT/BIGINT 下标、列下标、`typeof` 结果类型。
- `now`:`typeof(now())`/`current_timestamp()`、与 `current_timestamp()` 相等、语句内为常量、时间运算与 `date_trunc`。
- `percentile`/`median` 普通聚合(已有探针 `agg_percentile*` 覆盖)。

## 差异

| # | 探针 | Spark | SR 现状 |
|---|---|---|---|
| G1 | `get(arr, '1')` | 3.5 报 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE ... "INTEGRAL"`;4.2 隐式转 INT,返回 20 | 两版都报原生错误 `array subscript must have type integer` |
| G2 | `get(map('a',1), 'a')` | 两版都报错(3.5 要求 INTEGRAL 下标;4.2 "The first parameter requires the ARRAY type") | 返回 1(按 map 取值) |
| N1 | `typeof(localtimestamp())` | `timestamp_ntz` | `timestamp`(SR 没有 NTZ 类型) |
| N2 | `now(1)` | `WRONG_NUM_ARGS`(两版) | 原生 `now(1)`,返回带 1 位小数的时间 |
| P1 | `percentile_cont(p) WITHIN GROUP (ORDER BY x)` | 支持;结果 DOUBLE,线性插值;`DESC` 等价于 `1-p`;`NULLS FIRST/LAST` 不影响结果;支持 `FILTER` | **整个语法不支持**:`Spark SQL syntax is not supported yet: Percentile` |
| P2 | 带 `OVER (PARTITION BY ...)` | 支持,帧固定为整个分区 | 不支持;`median(g) OVER (...)`、`percentile(g, p) OVER (...)` 现在也报 `not supported with OVER clause` |
| P3 | 输入是 DATE/TIMESTAMP | 报 `UNEXPECTED_INPUT_TYPE`,只收数值和区间 | (语法不支持;SR 原生有 DATE/DATETIME 重载,做通后要拦) |
| P4 | 输入是 STRING(3.5 LEGACY) | 隐式转 DOUBLE | — |
| P5 | 百分比越界 `1.5` / 非常量 `id/100` | `VALUE_OUT_OF_RANGE` / `NON_FOLDABLE_INPUT` | — |
| P6 | 两个排序列 | 3.5 语法错误;4.2 `INVALID_WITHIN_GROUP_EXPRESSION.WRONG_NUM_ORDERINGS` | 两版都是语法错误 |
| P7 | 函数形式 `percentile_cont(g, 0.5)` | 3.5 `UNRESOLVED_ROUTINE`;4.2 `WRONG_NUM_ARGS` | 3.5 透传原生函数,返回 6;4.2 报 "Spark 4.2 function is not supported yet" |
| P8 | `percentile_disc(p) WITHIN GROUP` | 支持,结果 DOUBLE | 语法不支持(同 P1 的语法节点) |

## 待定方案

1. **窗口(P2)**:SR 原生 `percentile_cont` 不是分析函数。Spark 的分位数窗口帧固定为整个分区,所以结果等于"按分区聚合后回填"。
   - A. 本批不支持,报清楚的错误(推荐先这样);
   - B. FE 改写成按分区聚合再连接回原行(只在帧是整个分区时成立,Spark 正是如此),工作量中等,`median`/`percentile` 的窗口也一起受益;
   - C. BE 把 `percentile_cont` 做成分析函数,工作量大。
2. **percentile_disc(P8)**:同一个语法节点,顺带做成本很低(SR 有原生 `percentile_disc`,需按 Spark 返回 DOUBLE、核对离散取值规则)。
3. 其余按 Spark 对齐(G1、G2、N2、P3–P7 报 Spark 的错误类或照做);N1 记为已知差异(SR 没有 NTZ 类型)。
