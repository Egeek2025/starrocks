第 21 批浮点键与排序的性能对比(施工说明第 5 节"阈值 10%",audit-b21.md 第 6 节)。数据：tpcds_sf100 的 store_sales(约 2.88 亿行),
`ss_*` 的 DECIMAL 列 CAST 成 DOUBLE 当浮点键(库里没有大的浮点列;CAST 在改前改后都一样)。

| 文件 | 模式 | 量什么 | 改动点 |
|---|---|---|---|
| perf-float-join.sql | legacy(Spark 方言) | 2.88 亿行探测端 DOUBLE 键 broadcast 连接 item 的去重价格 | 两侧键变成 `spark_float_key(...)`(S1) |
| perf-float-agg.sql | legacy(Spark 方言) | 三条：单 DOUBLE 键 GROUP BY、DOUBLE+INT 两键 GROUP BY、count(DISTINCT DOUBLE) | 分组键多一层 `spark_normalize_floating`(S2),count distinct 改成 `spark_float_key`(S3) |
| perf-sort-nan.sql | native(默认方言) | DOUBLE 键 TopN 100,和约 2800 万行按 DOUBLE 排序的窗口 | 排序比较器多两次 isnan(T1) |

测法(与 b16/perf-float-mul.README 相同):每个文件用 `cycle.sh query <模式> b21/<文件>` 连跑 6 次，去掉第 1 次(冷缓存),
取后 5 次的中位数;一个文件里有多条语句时看 `rc= elapsed` 的总时间。**基线必须在部署 b21fix 之前在当前集群(b20fix)上量**,部署后再量一次。

- perf-float-join.sql、perf-float-agg.sql:`cycle.sh query legacy b21/perf-float-join.sql tpcds_sf100`,`... legacy b21/perf-float-agg.sql ...`
- perf-sort-nan.sql:`cycle.sh query native b21/perf-sort-nan.sql tpcds_sf100`

判定：任一文件部署后的中位数比基线慢 10% 以上，记下两组 5 个数，STOP 报需求负责人(可能的处理见 audit-b21.md 第 6 节)。
EXPLAIN 核对(部署后):join 的 `equal join conjunct` 两侧应是 `spark_float_key(...)`,agg 的 group by 列来自 `spark_normalize_floating(...)`
的投影,count distinct 的参数是 `spark_float_key(...)`;native 的计划不应出现任何 `spark_` 函数。

基线(需求负责人或实施者填):
- perf-float-join.sql:
- perf-float-agg.sql:
- perf-sort-nan.sql:
