# 第 33 批 fix3 简报:浮点键归一化补全、相关 EXISTS 的 HAVING(需求负责人,2026-12-23)

基线:HEAD `7efda762fe2`,集群运行 b33c。撤改项从 P31-116 起。探针 `fix3-probes.txt`(名字|语句),
**真 Spark 实测** `fix3-spark-3.5.2.txt`(ANSI 关)、`fix3-spark-4.2.0.txt`(ANSI 开);方括号内是一行。

## A. 浮点键(3.5 与 4.2 结果相同)

| 写法 | 我方 b33c | Spark |
|---|---|---|
| ARRAY/STRUCT/嵌套含浮点:GROUP BY、DISTINCT、count(DISTINCT)、UNION/INTERSECT/EXCEPT、窗口 PARTITION BY、IN 子查询、USING/NATURAL | -0.0 与 0.0 是两个值 | 一个值;GROUP BY 输出规范化后的 [0.0] |
| **普通 DOUBLE/FLOAT** 的 USING/NATURAL(LEFT、FULL 也是) | -0.0 不配 0.0,NaN 不配 NaN,漏行 | 都匹配 |
| **普通 DOUBLE/FLOAT** 的 ROLLUP/CUBE/GROUPING SETS | -0 与 0 两组 | 一组,输出 0.0 |
| 复杂类型的 `=`/ON 连接、NOT IN 子查询 | 已对(NOT IN:0.0 与 -0.0 不等,NaN 相等),不要改变 | 同 |

- 后两行普通浮点的问题在三语文档里登记为已知差异("keep the StarRocks keys"),修好后改文档。
- LEFT USING 输出原值(`[2,1,[-0.0]]`);FULL USING 见 a_full_using。
- 接入点(都只认标量 `isFloating`):`SparkFloatingKeys`;`RelationTransformer#normalizeFloatingSetKeys`、`#buildJoinUsingPredicate`;
  `QueryTransformer#normalizeFloatingKeys`(601 行起对 grouping sets 跳过,repeat 直接读原列);`SqlToScalarOperatorTranslator` 760 行;
  `SparkDialectHooks#normalizeFloatingPartitions`;`SparkFunctionRewriter#rewriteCountDistinctFloating`。
- BE 已有 `spark_complex_key`(字节键)、标量 `spark_normalize_floating`;需要输出值的地方要一个能归一化嵌套值的函数。
- 不含 FLOAT/DOUBLE 的 ARRAY/STRUCT 计划必须不变;含 MAP 的类型不动。USING 两侧类型不同(FLOAT 与 DOUBLE)先转公共类型。
- 核对 PIVOT 的隐式分组键;视图回读后是否一致,做不到就写进文档。

## B. 相关 EXISTS / NOT EXISTS 的 HAVING(只改 4.2)

没有 GROUP BY 的聚合块总有一行,是否保留由 HAVING 决定;内表没有匹配时 HAVING 按空输入算。我方走 semi/anti join,漏行或多行。
b_true、b_not、b_count_ge0、b_count_eq0、b_not_count_eq0、b_sum_null、c_or、c_select、c_nullkey、c_mixed、c_gs2、c_limit 都错或报错。
3.5.2 是旧行为,b_*/c_* 我方已一致,**不能变**(例外见下)。

已在 b33c 上手写验证可行的等价形式,与真 Spark 4.2 全部一致:
`EXISTS (SELECT … FROM i WHERE 相关 HAVING h)` → `coalesce((SELECT h FROM i WHERE 相关), false)`,NOT EXISTS 取反
(WHERE、OR、SELECT 列表、空连接键、重复匹配都试过)。

- 只改写相关的、没有真实分组键的聚合块;不相关的保持原样(已对)。LIMIT 0/OFFSET 沿用 `existsOfOneRow` 的规则,LIMIT ≥1 可去掉。
- 非等值相关条件、HAVING 引用外层列现在就报错,保持报错。
- P31-115 之后 NOT 会被推进谓词,确认两种形态都覆盖。
- 3.5 下 b_grpset、c_gs2 我方报 `Not support the subquery!`,Spark 返回空:低成本就顺手修,否则写明。

## 交付

先写测试(`SparkB33Fix3Test`、需要时 BE gtest、`test/sql/test_spark_b33_fix3` 只写 T,预期以上面的实测为准),再写实现;撤改项进 toggle-fixes-p31.py;
三语文档;`audit-b33-fix3.md`(根因、改法、对性能与计划的影响、撤改预计变红、没验证的)。
改 port41 工作树即可:不提交、不 push、不 sync、不编译、不动集群配置。集群只读查询可用 `cycle.sh query`。
可在自己的 scratch 目录跑本机 Spark(只读使用 /opt/cluster/spark,命令见 audit-b22.md 附录 A;4.2 用 JDK 21)。
慢命令拆开并行。遇到简报没覆盖的取舍,停在该步写进交回说明。
