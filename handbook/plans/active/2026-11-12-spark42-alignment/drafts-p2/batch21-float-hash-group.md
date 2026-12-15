# 第 21 批施工说明：浮点值在哈希、分组、连接、排序里的处理(先调查，再定方案)

需求负责人 2026-12-15 写。人原话:"按你的建议排"(第 21 批)、"继续推进"。

## 1 待处理的现象(都已在集群或审计里出现过)

1. 等值连接 0.0 与 -0.0 不匹配(连接哈希按位;audit-b19 附带发现;Spark 与 IEEE 都认为相等)。
2. 多键连接按原始字节比较,NaN 会匹配 NaN(实测出现 3-3),是否出现随计划变化(audit-b19)。
3. GROUP BY 把 0 和 -0 分成两组,count distinct 却算作一个值(audit-b19)。
4. 第 18 批待确认 3:GROUP BY、DISTINCT、JOIN、ORDER BY、max/min、sort_array、array_max/array_min 里 NaN 与 -0.0 的处理
   (b18_nan_group/distinct/join/order_*/minmax/sort_array/array_max,allowlist 理由里写着"scheduled as batch 21")。
5. 第 20 批附带:整列 NaN 时普通 max/min 返回初值 ∓1.797e308(应为 NaN 或按语义);`ColumnExprPredicate` 用 min/max
   端点求值时 NaN 仍可能误跳页。

## 2 三种语义

- **IEEE**:-0.0 = 0.0;NaN 不等于任何值(包括自己),比较全为 false。
- **Spark**(`NormalizeFloatingNumbers`):连接键、分组键、窗口分区键、去重前把 -0.0 规范成 0.0、所有 NaN 规范成同一个
  NaN;NaN 等于 NaN,且排序与比较时大于一切值;max 遇 NaN 得 NaN。
- **现状(SR)**:各路径不一致(按位哈希、原始字节比较、std::less 等混用)。

## 3 本阶段：只读调查(不改代码)

逐条路径查清现状与改动点(文件、函数、行号)和代价:
- 哈希连接(单键、多键、各种 JoinHashMap 变体、序列化键)、shuffle 分区哈希、runtime filter 的 bloom/IN 哈希;
- 聚合(GROUP BY 哈希表、count distinct、多列 distinct、bitmap/hll 不涉及浮点可略)、去重、集合操作(UNION DISTINCT、
  INTERSECT、EXCEPT);
- 排序(ORDER BY、TopN、窗口 ORDER BY、sort_array、array_sort)与窗口分区;
- max/min 聚合(含整列 NaN 的初值问题)、array_max/array_min、greatest/least(第 18 批已在 Spark 方言改走新函数);
- 物化视图、低基数字典、CBO 统计会不会受影响。

对每条路径给出三种落地方式的代价与风险:
- 方案 1:只在 Spark 方言下规范化(例如 FE 在键表达式外包一层规范化函数，BE 不改);
- 方案 2:原生统一为 IEEE(-0.0 归 0.0,NaN 互不相等;默认方言行为变化);
- 方案 3:原生统一为 Spark 规则(NaN 相等且最大，默认方言行为变化);
并估计性能影响(规范化的额外开销、是否影响向量化与 SIMD 哈希)、与上游的分叉程度、上游现状(是否已有相关 issue 或修复)。

产出 `audit-b21-survey.md`:现状矩阵(路径 × 0/-0 × NaN × 当前行为 × Spark 期望)、三方案对比表、推荐。
可只读查询集群(默认方言与 Spark 方言,`set sql_dialect`、`cycle.sh query` 用的同一集群),不建表、不改配置;可在本机
Spark 3.5.2 与 4.2.0 上跑探针。不改工作树里任何已有文件。
