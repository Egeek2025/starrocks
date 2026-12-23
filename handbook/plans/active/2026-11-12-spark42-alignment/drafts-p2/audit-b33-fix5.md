# 第 33 批 fix5:ON 只含子查询时外/半/反连接被建成 CROSS JOIN(P31-141,原生缺陷)

实施与验证:需求负责人,2026-12-24。

## 1 现象(两种方言都有,b33g 实测)

ON 的全部条件都是针对"不保留行"一侧的 IN / NOT IN / EXISTS / NOT EXISTS 子查询时:

| 连接 | 结果 |
|---|---|
| LEFT / RIGHT OUTER | 该侧过滤后为空时,保留侧的行全部丢失 |
| LEFT / RIGHT SEMI | 行按另一侧的行数重复;有时报 `Index 4 out of bounds` |
| LEFT / RIGHT ANTI | 结果相反:该空的全返回,该返回的为空 |

`SELECT i, j FROM t LEFT JOIN b ON b.x IN (SELECT w FROM u)`。ON 里还有别的条件时不受影响;FULL OUTER 两侧都保留,不走这条路径,不受影响。

## 2 根因

`RelationTransformer#visitJoin`:子查询改写成该侧的半/反连接后从 ON 里去掉,`onPredicate` 变成 null;null 一律建 `CROSS_JOIN`,不看连接种类。这是上游代码,不是本分支引入。

## 3 修改

null 且不是内连接、交叉连接时,`onPredicate = TRUE`,保留原来的连接种类。这些连接写 `ON true` 时两种方言的结果都已正确。内连接仍是 CROSS JOIN,计划不变。

## 4 验证

- 单测 `SubqueryInSemiAntiJoinOnTest#subqueryThatIsTheWholeOnCondition`(8 种连接与侧 × 6 种条件)。
- 集群用例 `test_spark_b33_native_join_on_subquery`:124 条,期望值由脚本按连接的定义算出,录制结果逐条相符。

- 版本 b33i:FE 单测 4613 条 0 失败;撤改 P31-141 变红,恢复后与本机一致;集群用例、harness、回放同 audit-b33-fix4.md 第 6 节。
- 没有向上游提 issue 或 PR。
