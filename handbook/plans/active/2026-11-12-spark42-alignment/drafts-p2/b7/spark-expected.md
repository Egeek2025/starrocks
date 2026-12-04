# 第 7 批期望值(两版 Spark 实测)

- SQL:hpdev `/usr/local/devstack/tpcds-ab/cycle/b7-spark.sql`
- 原始输出:hpdev `b7-{35,42}-{false,true}.out`
- 2026-11-19 实测。Spark 3.5.2(JDK 17)和 4.2.0(JDK 21)、ANSI 关和开，共 4 份输出逐行相同。

表 `t7(k, v DECIMAL(7,2), w DECIMAL(5,0), i INT)` 有 3 行:(1, 1.00, 3, 7)、(2, 2.00, 7, 8)、(3, NULL, 1, 9)。

## typeof 套聚合，不带 GROUP BY(P9):都只返回 1 行
| SQL | 结果 |
|---|---|
| `select typeof(count(*)) from t7` | `bigint`(1 行) |
| `select typeof(sum(v)), typeof(avg(v)), typeof(max(v)) from t7` | `decimal(17,2)	decimal(11,6)	decimal(7,2)`(1 行) |
| `select typeof(count(*)), count(*) from t7` | `bigint	3`(1 行) |
| `select typeof(sum(v)) from t7 where k > 100`(输入为空) | `decimal(17,2)`(1 行) |

## 视图里钉住的返回类型(P3)
`create temporary view v7 as select k, v / w as q, cast(i as tinyint) as c, v * w as m from t7`

| SQL | 结果 |
|---|---|
| `select typeof(q), typeof(c), typeof(m) from v7 limit 1` | `decimal(13,8)	tinyint	decimal(13,2)` |
| `select k, q, c, m from v7 order by k` | `1 0.33333333 7 3.00` / `2 0.28571429 8 14.00` / `3 NULL 9 NULL` |

## 物化视图(P10)
Spark 没有物化视图，所以期望是:Spark 方言建的物化视图，查询结果和类型与同一条 SELECT 在 Spark 方言下直接执行的结果相同(例如第 6 批 `mv_b6` 的 avg 是 6 位小数)。
