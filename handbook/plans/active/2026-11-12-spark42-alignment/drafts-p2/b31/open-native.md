# 第 31 批 R1 归到原生的开放项(实施会话,2026-12-18)

以下问题在原生分析器/规划器/优化器里复现，本轮只做方言侧的拒绝或改写，保留原生行为，登记为后续原生需求；`classify.py` 中已归入 `open:native-column-statistics` 的错误也在此记录。

| 编号 | 现象/复现 | 原状 | 本批处理 | 备注 |
|---|---|---|---|---|
| Q-B | 外连接、半连接、反连接 `ON` 里的 `IN`/`NOT IN`/`EXISTS` 子查询引用保留侧，如 `x LEFT JOIN y ON x1 = y1 AND x1 IN (SELECT z1 FROM z)` 只返回 2 行（应 5 行） | 原生优化器把 ON 谓词里的子查询提前成对输入侧的 semi join，保留侧被过滤；原生方言同样错值 | P31-8 在方言分析期明确拒绝（`Spark SQL syntax is not supported yet: a subquery in the ON condition of ... that refers to the rows the join keeps`），写进 docs/en、zh、ja 已知差异与 Unsupported | 需另立原生需求修 `SubqueryTransformer` 对 ON 谓词的处理；规避写法见 docs |
| Q-C（后半） | 标量子查询 `count` 带 `HAVING`：`SELECT *, (SELECT count(*) FROM r WHERE l.a = r.c HAVING count(*) >= 2) FROM l` 在 HAVING 过滤掉组时返回 0，Spark 返回 NULL/0 区别 | 原生解相关填充缺失组时先给 `count` 一个值；原生方言同样 | 方言只把 4.2 的 `EXISTS` 无条件聚合子查询按 Spark 4.2 改写（P31-9）；标量 `count`+`HAVING` 归 `known:` 写进 docs 已知差异 | 需另立原生解相关需求；规避写法 `CASE WHEN c >= 2 THEN c END` 见 docs |
| Q-D | `USING` / `NATURAL JOIN` 后的限定名：`nt1.k`、`nt2.k` 解析不到，`nt1.*`/`nt2.*` 不含连接列 | 原生分析器 `createJoinRelationFields` 只保留合并列，两侧限定名丢失 | 归 `known:` 写进 docs 已知差异；方言不改 | 需原生改 USING 作用域或方言大改；规避写法用 `ON nt1.k = nt2.k` |
| `open:native-column-statistics` | `EXISTS` 里对 `UNION` 且带关联的查询（exists-joins-and-set-ops 等 5 条 s42a）：报 `ERROR only found column statistics: {...}, but missing ...` | 原生优化器内部错误 | `classify.py` 归 `open:native-column-statistics`，不进 P2；记录在案 | 需另立原生需求；期望值来自 Spark golden |
| `open:native-varbinary-const-compare` | 两个 VARBINARY 常量比较：`select X'31' = X'31'` 在默认方言的集群上结果为 0(应为 1)，`ConstantOperator#compareTo` 对任意一对 VARBINARY 常量都返回 -1 | 原生常量比较缺陷；原生方言同样 | P31-26 在方言里把两侧常量包 `hex()` 绕过；列上的比较不改 | 需另立原生需求修 `ConstantOperator#compareTo`；方言绕过可在原生修好后撤掉 |
| `open:native-lambda-body-root` | 方言改写替换了 lambda 体的根节点(如整数 `y + 1` 换成 spark_add)后,`transform(ys, y -> y + 1)` 报 "Vectorized engine does not support the operator";计划中是 `array_map[... result: ARRAY<INVALID_TYPE>]`(higher-order-functions:4,5,32,33,四模式共 16 条) | 原生 `ExpressionAnalyzer.Visitor#visitLambdaFunctionExpr` 调用 `ExpressionAnalyzer.analyzeExpression(node.getChild(0), ...)` 时丢掉了返回值;根节点被替换后，替换出的新节点丢失，原体未被分析 | P31-72(fix9):方言解析时把 lambda 体包一层恒等的 `coalesce(body)`,根上的改写落在子节点上就能保留(集群上 `coalesce(y + 1)` 已验证);需求负责人定为不改原生 | 原生一行修法:`node.setChild(0, ExpressionAnalyzer.analyzeExpression(node.getChild(0), this.analyzeState, lambdaScope, this.session));`。修好后可撤掉 P31-72;等人定 |
