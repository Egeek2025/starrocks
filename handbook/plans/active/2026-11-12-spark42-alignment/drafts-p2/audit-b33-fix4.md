# 第 33 批 fix4:IN / NOT IN 子查询按位置取 Spark 的规则(P31-132 至 P31-140、P31-142、P31-143)

实施与验证:需求负责人,2026-12-23 至 24。探针 `b33/fix4-probes.txt`(名字|语句),真 Spark 结果 `b33/fix4-spark-3.5.2.txt`、`b33/fix4-spark-4.2.0.txt`(3.5 非 ANSI、4.2 ANSI)。

## 1 起因

audit-b33-fix3.md 第 7 节第 1 条:NOT IN 写在 SELECT 列表或 OR 里,`-0.0` 与 `0.0` 的判断和 Spark 不同。fix3 的简报只测过 WHERE 里不相关的 NOT IN,就写了"NOT IN 已对"。实测后范围更大:相关的 NOT IN、左边是常量的 NOT IN 写在 WHERE 里也错;整数子查询、ARRAY、STRUCT 同样;另外 NULL 的结果也不同。

## 2 Spark 的规则(两版实测)

| 位置 | 0.0 与 -0.0 | 结果为 NULL 时 |
|---|---|---|
| WHERE/HAVING/ON 的顶层合取项,NOT IN,不相关,左边引用列(null aware anti join) | 不等 | 行被过滤 |
| 同上,但相关,或左边是常量 | 相等 | 行被过滤 |
| 其他位置(SELECT 列表、OR、CASE、IS NULL ...),existence join | 相等 | IN 与 NOT IN 都是 false |
| 留在连接里的 ON 条件(读两侧,或读外连接/反连接保留行的那一侧),3.5 | 相等 | 保留 NULL |
| 同上,4.2 | 相等 | IN 为 false,NOT IN 为 true |
| 外连接、反连接的 ON 里左边是常量,两版 | 相等 | IN 保留 NULL,NOT IN 为 true |
| 左边是 NULL 字面量 | — | NULL(先折叠) |

`NOT (x IN ...)`、`= true/false`、`<> true/false` 以及 AND/OR 上的 NOT 先化简到子查询(BooleanSimplification),再取上面的值;CASE、IF 里的不下推。

## 3 修改

| 项 | 位置 | 内容 |
|---|---|---|
| P31-132 | `SqlToScalarOperatorTranslator#visitInPredicate` | 只有顶层合取项用 `spark_float_naaj_key`,其余用 `spark_float_key` / `spark_complex_key` |
| P31-133 | 同上 | 相关子查询不是 null aware anti join |
| P31-134 | 同上 | 左边是常量时不是 null aware anti join |
| P31-135 | 同上,`SparkInSubqueries#value` | 不是半/反连接的 IN、NOT IN 套 `coalesce(.., false)` |
| P31-136 | `SparkInSubqueries#simplify` | NOT 与布尔字面量比较先化简 |
| P31-137 | `visitInPredicate` | NULL 字面量例外 |
| P31-138 | `SparkInSubqueries#value` | 3.5 留在连接里的 ON 条件保留 NULL |
| P31-139 | 同上 | 4.2 留在连接里的 NOT IN 取 `coalesce(.., true)` |
| P31-140 | `RelationTransformer#staysInJoin` | 按整个合取项读了哪一侧判断;读两侧也算留在连接里 |
| P31-142 | `SparkInSubqueries#isConstantInJoin` | 外/反连接里不读任何列的合取项也留在连接里 |
| P31-143 | `visitInPredicate`、`SparkInSubqueries#value` | 左边是常量:IN 保留 NULL,NOT IN 为 true |

默认方言的计划不变(单测 `viewsAndTheDefaultDialect`)。

## 4 过程中的返工

- b33f:NULL 字面量被一并改成 false。重跑探针时发现,补 P31-137。
- b33g:回放 `in-nullability:7`(LEFT JOIN ON 里的 `IN ... <=> true` 与 IS NULL)由一致变为不一致。原因是没测 ON 条件;补测 210 条后加 P31-138 至 140。
- b33h:同一条在 4.2 ANSI 下仍不一致,左边折叠成了常量。补测 148 条后加 P31-142、143。
- b33i 首轮单测:`LEFT JOIN ... ON t.i = 1 OR 'a' IN (..)` 按子查询所在侧误判,改为按整个合取项。

## 5 仍与 Spark 不同(没有修)

1. `GROUP BY v HAVING v NOT IN (子查询)`:Spark 把反连接下推到聚合之下,用的是归一化之前的 -0.0,因此少一行;我方在归一化后的组上判断。
2. `-0.0 * 1`:Spark 得 -0.0,我方得 0.0(3.5.2 单独核实过)。与子查询无关,只影响零的符号。
3. 3.5 的 ON 条件里,子查询为空且左值为 NULL:Spark 为 NULL,我方为 false。属于文档已登记的 `spark.sql.legacy.nullInEmptyListBehavior`。
4. 3.5 的 ON 条件里,左值不可为空、子查询含 NULL 的 NOT IN:Spark 3.5.2 得 true,可为空时得 NULL;我方都是 NULL。4.2 一致。
5. 外/反连接的 ON 里 `(常量 NOT IN (含 NULL 的子查询)) IS NULL`:Spark 把 `NOT IN` 当条件时为 true,对它取 IS NULL 也为 true,两者矛盾;我方按条件取值,IS NULL 为 false。
6. `t.v + b.x NOT IN (子查询)` 这类读两侧的左值:我方报错(原生限制);4.2 同样报错。
7. SELECT 列表之外,多列 `(a, b) IN` 仍按 fix3 第 7 节第 8 条。

## 6 验证

- 版本 b33i(fe-core `6a793c84ebfa1e86`,be `1f45561da5759fa3` 未变)。
- FE 单测 4613 条,0 失败,4 跳过;checkstyle 0;撤改 P31-132 至 P31-140、P31-142、P31-143 逐项变红,恢复后与本机一致。
- 新用例 `test_spark_b33_fix4` 576 条,期望值取自真 Spark,只有第 5 节第 1、2 条两种写法不同。
- 集群用例 136 个文件(方言、NaN、子查询、连接、半连接、分析器目录):6 个失败与本次无关。`test_flat_json_consistency`、`test_flat_json_consistency2`、`test_lazy_materialize` 要 3 副本;`test_flat_json_config` 配置检查不符;`test_correlated_subquery_with_set_operation`、`test_constant_in_subquery_as_value` 在 b32 全量时已失败(后者用了 `GROUP BY ALL`,本分支语法不支持)。
- harness 四组 PASS;回放四模式 PASS,`in-group-by:24`(4.2 ANSI)由 open:P0 变为一致,已更新 expected。
- TPC-DS SF100 run14(2026-12-24 03:05–04:51,v3 = 0332c81e195,stage/b33i,含 fix5;真 Spark 结果复用 run13 的):GATE: PASS。版本间 DIFF 0,与真 Spark 不一致 0(q84 在 4.2 两侧都报错,与以前相同),5 种计划变体 × 3 种模式 DIFF 0。总耗时比:native v3/v0 0.9882、v3/merge1 0.9922,legacy v3/merge1 1.0003,ansi v3/merge1 0.9915(不含 q84)。
- run14 把默认方言的 query95 标为较慢(1.01 s 对 0.75 s,各 4 次)。轮换 v3、merge1 各两轮重测,每版 80 次:中位数 869 ms 对 849 ms,比值的 95% 区间 0.97–1.08,没有可靠的变慢;同一版本单次在 640–1410 ms 之间。脚本 hpdev:/usr/local/devstack/tpcds-ab/cycle/q95.sh。
- 没有验证:clang-format(没有 BE 改动)。
