# 第 21 批调查：浮点值在哈希、分组、连接、排序里的处理

调查代理 2026-12-15 写。施工说明 `batch21-float-hash-group.md` 第 3 节(只读调查)。
树 `sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `3afe7a91117`(简报写的 `347b61f892f` 之上只多一个文档提交，即本批施工说明)。
本次没有改任何已有文件，没有编译，没有提交，没有碰 hpdev。

证据来源:
- 集群 200.100.152.126:9030 库 `spark_diff` 只读查询,`diff_edges` 的 `c_double` 按 id 1..10 为
  `0, -0, NaN, inf, -inf, NULL, DBL_MAX, -DBL_MAX, NULL, 5e-324`(`c_float` 同构)。默认方言与 Spark 方言
  (`sql_dialect='spark'`、3.5、ansi 关)各跑一遍。集群已带第 19 批修复(J1 shuffle 连接结果正确)。
- 本机 Spark 3.5.2(`/opt/cluster/spark/oss-3.5.2`,JDK 17)与 4.2.0(`oss-4.2.0`,JDK 21)`spark-sql --master local[4]`,
  同一组值用 `VALUES` 建临时视图。探针 SQL 只放在会话 scratchpad,不入库。
- 代码行号均指当前 HEAD。表里标 **[实测]** 的是集群或 Spark 跑出来的，**[代码]** 是读代码得出,**[推断]** 是没有直接证据。

## 1 结论摘要

1. 现状不是"一种错误语义"，而是**同一个值在不同路径上用了四套相等/顺序规则**,而且有几处随计划、DOP 变化:
   - 按字节(序列化键、交换哈希、聚合哈希表、连接多键):`0 ≠ -0`,同位模式的 NaN 相等，不同位模式的 NaN 不等;
   - 按 `std::hash` + `==`(multi_distinct_count、array_distinct、IN 运行时过滤器、array_contains):`0 = -0`,**NaN 永不相等**;
   - 连接单键(按位哈希 + `==`):`0 ≠ -0`,NaN 不匹配;
   - 排序比较器(`SorterComparator`):`0 = -0`,**NaN 当作 0**。
2. 新发现的、比施工说明第 1 节更严重的现象:
   - **窗口分区随 DOP 变**:`count(*) over (partition by c_double)` 默认 DOP 下 0、-0、NaN 各自一组;`pipeline_dop=1` 时三者并成一组
     (`1=3,2=3,3=3`)。分区先按字节哈希做本地 shuffle,再用把 NaN 当 0 的比较器找分区边界。[实测]
   - **count(DISTINCT) 三种答案**:单独 `count(distinct c_double)` 或与 `count(*)` 同列走 `multi_distinct_count`,得 7(0/-0 合并);
     与另外两个 count distinct 同列被改写成 group by 得 8;两行同位 NaN 走 multi_distinct_count 得 2、走 group by 得 1。[实测]
   - **不同位模式的 NaN 分成两组**:`inf - inf` 产生的 NaN 与存储里的 NaN 位不同,`GROUP BY` 得两组,count distinct 得 2。Spark 得一组。[实测]
   - **array_sort / sort_array 遇 NaN 根本不排序**:`array_sort([1, NaN, -1, -0, 0])` 返回 `[1,nan,-1,-0,0]`。比较器 `<` 不满足严格弱序,
     pdqsort 的结果未定义;上游 2023 年在全排序里遇到过同类越界(#30759,于是有了"NaN 当 0")。[实测 + 代码]
   - TopN 与全排序对 NaN 的位置不一致(TopN asc 前 6 行把 NaN 排在 -0 前)。[实测]
3. 三个方案里，纯方案 1(只在 FE 包一层规范化，BE 不改)**做不到**:规范化后 NaN 仍是 NaN,单键连接、multi_distinct_count、
   IN 过滤器、排序比较器都还按 IEEE 或"NaN=0"处理。方案 1 至少要加几个 BE 函数(见第 4 节)。
4. **推荐**:分两层。A 层在原生 BE 统一"键语义"(-0 归 0、所有 NaN 归同一值、分组/去重/集合运算 NaN 一组、排序全序且 NaN 最大、
   max/min 整列 NaN 返回 NaN、连接 NaN 一律不匹配),这些修的是内部不一致与随计划变化的结果，按上游提交;B 层只把 Spark 独有的
   "连接 NaN=NaN、max 遇 NaN 得 NaN、array_max/array_min NaN 最大"放在 Spark 方言(FE 改写 + spark_ 前缀函数)。理由见第 5 节。
   A 层改变默认方言行为(-0 并组、NaN 排到最后、整列 NaN 的 max 改为 NaN),需要人确认。

## 2 现状矩阵

列说明:"SR 现状"同时适用于默认方言与 Spark 方言(两种方言跑出来完全相同，除非另注);"IEEE 期望"指方案 2 的目标，
分组类路径 IEEE 本身没有规定，取"NaN 一组"(见 3.2)。

### 2.1 连接与过滤

| # | 路径 | SR 现状 0/-0 | SR 现状 NaN | Spark 期望 | 证据 | 改动点 |
|---|---|---|---|---|---|---|
| 1 | 单键哈希连接(BUCKET_CHAINED、LINEAR_CHAINED、LINEAR_CHAINED_SET 及 ASOF 变体;broadcast 与 shuffle) | 不匹配(缺 1-2、2-1) | 不匹配 | 0/-0 匹配,NaN 匹配 NaN(`1-1,1-2,2-1,2-2,3-3,...`) | [实测] J1/J2/J6 两种方言都是 `1-1,2-2,4-4,...`;Spark 3.5/4.2 J1 含 1-2、2-1、3-3。[代码] `be/src/exec/join/join_hash_map_helper.h` 34–54 `JoinKeyHash<T,4/8>` 把浮点按位 reinterpret 后乘法哈希;`join_hash_map_method.hpp` 168、348、449、519 行指纹相同后用 `==` 比较 | 哈希与比较都要改;`join_key_constructor.hpp` 29 行 `BuildKeyConstructorForOneKey::get_key_data` 直接用列数据(零拷贝),若在键构造时规范化要多一份缓冲 |
| 2 | 多键连接(`SERIALIZED_FIXED_SIZE_*`,原始字节拼成 INT/BIGINT/LARGEINT) | 不匹配 | **同位 NaN 匹配**(3-3),但 broadcast 计划下被 IN 运行时过滤器滤掉 → 随计划变 | 同 1 | [实测] 默认方言 J3 shuffle 有 3-3、J4 broadcast 没有;Spark 方言 J4 有(计划不同)。[代码] `join_hash_table.cpp` 159–223 `_determine_key_constructor`;`join_hash_map_helper.h` 104–110 `get_hash_key` / `serialize_fixed_size_key_column` | 序列化前规范化 |
| 3 | 多键变长序列化键(`SERIALIZED_VARCHAR`,含字符串列时) | 不匹配 | 同位 NaN 匹配 | 同 1 | [代码] 同上,`Column::serialize` → `fixed_length_column_base.cpp` 196 行 memcpy。[推断] 未单独实测 | `FixedLengthColumnBase<float/double>::serialize*`(196、210 行) |
| 4 | shuffle / exchange 分区哈希(FNV、XXH3;bucket shuffle 用 CRC32) | 0 与 -0 可能进不同分区 | 不同位 NaN 可能进不同分区 | 规范化后再哈希(Spark 在 `NormalizeFloatingNumbers` 后才建 shuffle) | [代码] `exchange_sink_operator.cpp` 737–755 调 `xxh3_hash`/`fnv_hash`/`crc32_hash`;`column/column_hash/column_hash.cpp` 152–187 对浮点走 `HashFunction::hash(&value, sizeof(T))`(原始字节)。本地 exchange 同函数(`local_exchange.cpp` 107、416) | `column_hash.cpp` 的 `do_visit(FixedLengthColumnBase<T>)` 加浮点分支 |
| 5 | 运行时过滤器：bloom | 正确(`std::hash<double>` 对 ±0 返回同值) | 同位 NaN 可能通过 | — | [代码] `runtime_filter.h` 1330–1336 `compute_hash` 用 `std::hash`;全局 RF 按 exchange 哈希把值路由到分片(`runtime_filter.h` 475 起、497–530),**路由用的是 4 号路径的字节哈希** | 只要 4 号路径改，路由跟着一起改;`std::hash` 部分不用改 |
| 6 | 运行时过滤器：IN(小构建端,`VectorizedInConstPredicate`) | 0 = -0 | **NaN 永远查不到**,探测端 NaN 行被滤掉 | NaN 应放行 | [实测] J4 broadcast 多键无 3-3。[代码] `exprs/in_const_predicate.hpp` 41–51 `HashSet<T>` = `phmap::flat_hash_set<T, StdHash<T>>`(`column/hash_set.h` 28),比较用 `==` | Spark/IEEE 都要让"构建端含 NaN 时 NaN 探测值放行"或在集合里用规范化位比较 |
| 7 | 运行时过滤器 min/max | 第 19 批已修(cherry-pick #86274,探测端 NaN 放行) | 同左 | — | audit-b19 | 无 |
| 8 | IN 子查询(半连接) | 不匹配 | 不匹配 | 匹配 | [实测] J7 `c in (select ... id in (2,3))`:SR `2`,Spark `1,2,3` | 同 1 |
| 9 | NOT IN 子查询(null-aware anti) | 0 不被 -0 排除 | NaN 不被排除 | Spark 实测 `1,4,5,7,8,10`:NaN 被排除，但 **0 也不被 -0 排除**(Spark 自身在 NAAJ 路径没有规范化 -0) | [实测] SR `1,3,4,5,7,8,10` | 同 1;Spark 的 -0 例外不建议复刻 |
| 10 | `x = y` 同关系谓词、`x = 常量` | 第 18 批已处理(SparkFloatingComparisons,`0 = -0` 本来就真) | Spark 方言下 NaN=NaN | — | audit-b18 4.1 | 无 |

### 2.2 聚合、去重、集合运算

| # | 路径 | SR 现状 0/-0 | SR 现状 NaN | Spark 期望 | 证据 | 改动点 |
|---|---|---|---|---|---|---|
| 11 | GROUP BY 单个浮点键 | **两组** | 同位 NaN 一组;不同位 NaN 两组 | 一组(输出 0.0);所有 NaN 一组 | [实测] Q1、Q1n(3 行同位 NaN 一组)、Q9(`inf-inf` 的 NaN 与存储 NaN 两组);Spark Q1 `0.0 x2`、Q9 一组。[代码] `exec/aggregate/agg_hash_variant.cpp` 467–482 `HashVariantResolver` 没有 FLOAT/DOUBLE,单键落到 `phase1_slice`/`phase2_slice`(按 `Column::serialize` 的字节) | `FixedLengthColumnBase<浮点>::serialize*` 规范化，或聚合前对浮点键列就地规范化 |
| 12 | GROUP BY 多键 | 同上 | 同上 | 同上 | [实测] Q1b、Q1c;[代码] `aggregator.cpp` 1454–1518 `is_group_columns_fixed_size` → `phase*_slice_fx4/8/16`,1525–1562 压缩键(只有带范围统计的整型类走得到，浮点不会)[推断] | 同 11 |
| 13 | SELECT DISTINCT / UNION DISTINCT | 两行 | 同位 NaN 一行 | 一行 | [实测] Q3 9 行、Q4 9 行;Spark Q4 8 行 | 同 11(走同一聚合哈希表) |
| 14 | INTERSECT / EXCEPT | 0 与 -0 不相交 | 同位 NaN 相交 | `{0,NaN} ∩ {-0,NaN}` = `{0.0, NaN}`,EXCEPT 为空 | [实测] Q5 SR 只有 NaN、Q6 SR 剩 0;Spark Q5 两行、Q6 空。[代码] `exec/intersect_hash_set.cpp` 84、145 行、`except_hash_set.cpp` 44 行起，按序列化字节 | 同 11 |
| 15 | count(DISTINCT x) 走 `multi_distinct_count`(单个 distinct 或与普通聚合同列) | **合并** | **每个 NaN 各算一个** | 合并;NaN 一个 | [实测] D1 = 7、E2 两行同位 NaN = 2;EXPLAIN 为 `multi_distinct_count`。[代码] `exprs/agg/distinct.h` 54、292 行 `HashSetWithAggStateAllocator<T>`(`StdHash` = `std::hash` + `==`,`util/hash.h` 205–213) | 浮点特化：按规范化后的位存集合 |
| 16 | count(DISTINCT) 被改写成 group by(多个 distinct、CTE 改写) | 两个 | 同位 NaN 一个 | 同上 | [实测] Q2 = 8、E1 = 3(NaN,NaN,0,-0);EXPLAIN 为两层 `group by c_double` | 同 11 |
| 17 | count(DISTINCT a, b) 多列 | 两个 | 同位 NaN 一个 | 同上 | [实测] E5 | 同 11 |
| 18 | sum/avg(DISTINCT) | 合并(std::hash) | NaN 求和结果本来就是 NaN,无影响 | — | [实测] D5、E4 | 只要 15 号改了，同一个集合即可 |
| 19 | array_agg(DISTINCT) / `array_agg_distinct` | 合并 | 同位 NaN 一个 | Spark 方言已改走 `spark_collect_set`(3.5 NaN 不去重、4.2 去重,已按版本实现) | [实测] D11 `[0,nan]`、E3 `[nan]`;[代码] `spark_dialect_kernels.h` 148–206、`exprs/agg/array_agg.h` 601 | 默认方言随 15 号一起看;Spark 方言已对齐 |
| 20 | approx_count_distinct / ndv / HLL | 不合并(按字节) | — | 近似值，不追求 | [实测] D12 `ndv` 对 {0,-0} 得 2;Q2 `approx_count_distinct` 得 8 | 不建议改(近似统计) |
| 21 | 低基数字典 | 不涉及 | 不涉及 | — | [代码] `lowcardinality/DecodeCollector.java` 1235–1236 只支持 VARCHAR 及其数组 | 无 |

### 2.3 排序与窗口

| # | 路径 | SR 现状 0/-0 | SR 现状 NaN | Spark 期望 | 证据 | 改动点 |
|---|---|---|---|---|---|---|
| 22 | ORDER BY(全排序) | 相等(按次键) | **当作 0**:asc `...,8,1,2,3,10,...` | NaN 最大:asc 最后、desc 最前;0 与 -0 相等 | [实测] Q10;Spark asc `6,9,5,8,1,2,10,7,4,3`。[代码] `exec/sorting/sort_helper.h` 93–105 浮点 `SorterComparator`(`isnan ? 0`,上游 #30759 为修越界加的) | 比较器一处 |
| 23 | TopN / 分区 TopN / 合并排序 / ASOF 连接的时间键 | 同上 | 同上，且与全排序的 tie 顺序不同 | 同上 | [实测] Q10t asc 前 6 `6,9,5,8,3,2`。[代码] 同一比较器:`sort_column.cpp` 214、350、368,`merge_column.cpp` 143,`compare_column.cpp` 214,`join_hash_table_descriptor.cpp` 73–129 | 同 22 |
| 24 | 窗口 PARTITION BY | 默认 DOP:各自一组;DOP=1:**0、-0、NaN 并成一组** | 同左 | 0/-0 一组,NaN 单独一组(`1=2,2=2,3=1`) | [实测] W、W2、W3 两种 DOP。[代码] 本地 shuffle 用 4 号字节哈希;分区边界 `exec/analytor.cpp` 1171–1176、1243–1294 走 `compare_at` → `fixed_length_column_base.cpp` 185–192 → 22 号比较器 | 4 号与 22 号都要改，否则仍随 DOP 变 |
| 25 | 窗口 ORDER BY / rank | NaN 与 0 同名次(rank 0,-0,NaN 都是 5) | 同左 | NaN 名次最大(3=10) | [实测] Q11 rank | 同 22 |
| 26 | array_sort / sort_array | — | **不排序**(`[1,nan,-1,-0,0]`) | `[-1.0,-0.0,0.0,1.0,NaN]` | [实测] D7 两种方言相同(Spark 方言 sort_array 直接映射原生)。[代码] `exprs/array_functions.tpp` 716–720 `less_fn = data[l] < data[r]` + pdqsort | 比较器改为 22 号的全序;`ArraySortBy`(1248 行)同样 |

### 2.4 max/min 与数组极值

| # | 路径 | SR 现状 | Spark 期望 | 证据 | 改动点 |
|---|---|---|---|---|---|
| 27 | max/min 聚合，有数值也有 NaN | NaN 被忽略:{0,NaN} → max 0 | max = NaN,min 忽略 NaN | [实测] Q12;Spark `NaN, 0.0`。[代码] `exprs/agg/aggregate_traits.h` 43–45 `std::max(current, input)`,NaN 在右边时比较为假 | 浮点特化 update |
| 28 | max/min 整列 NaN | 返回初值 max `-1.797e308`、min `1.797e308` | NaN、NaN | [实测] Q12 {nan}、分组版 Q12g;[代码] `maxmin.h` 34、36 行初值 `RunTimeTypeLimits::min_value()` = `numeric_limits::lowest()`(`column/type_traits.h` 465) | 浮点改初值(见 3.3) |
| 29 | max/min 窗口(含可撤销帧) | 同 27、28 | 同上 | [实测] E7 累计 max 在 NaN 行仍为 0。[代码] `maxmin.h` 99–121 `is_sync` 用 `<=`/`>=` | 改 27 时同步 `is_sync` |
| 30 | meta scan / zonemap 直接回答 max/min | 第 20 批后段界排除 NaN | Spark 方言下若 max 要返回 NaN,meta scan 答不出(段界不记 NaN) | audit-b20 8.2、8.4;`RewriteSimpleAggToMetaScanRule` 与 `IMinMaxStatsMgr` | Spark 方言(或方案 3)要关掉浮点 max 的 meta scan 改写，或 zonemap 加"含 NaN"标记(audit-b20 方案 B) |
| 31 | AGG 表 MAX/MIN 值列、物化视图里的 max/min 状态 | 与 27、28 同一个聚合函数 | — | [代码] `storage/column_aggregate_func.cpp` 254 起 `AggFuncBasedValueAggregator` 复用 `AggregateFunction`。[推断] 存储层 MAX 列与 27 同语义 | 原生改 27/28 会让新旧数据的预聚合结果不同(见 3.3 风险) |
| 32 | array_max / array_min | 原生 `<`:NaN 只在首位时赢 | NaN 最大 | [实测] D8 两种方言都是 `1,1,nan,1`;Spark `NaN, 1.0`。[代码] `array_functions.tpp` 1407–1448 | Spark 方言改走新函数，或原生改全序 |
| 33 | greatest / least | 默认方言：位置相关;Spark 方言第 18 批已改走 `spark_greatest/least` | — | [实测] D9 Spark 方言 `nan,nan,1,1` 正确 | 无 |
| 34 | array_distinct / array_union / array_contains / arrays_overlap | array_distinct `[0,nan,nan]`(0/-0 合并,NaN 不去重);array_contains(NaN 数组, NaN) = 0 | Spark 3.5 array_distinct `[0.0,-0.0,NaN]`、4.2 `[0.0,NaN]`(**版本不同**);array_contains NaN 为 true,-0 与 0 为 true;array_union/except 同样分版本 | [实测] D6、D10、D13;Spark 方言 arrays_overlap、array_except 未开放。[代码] `array_functions.tpp` 37–100(`ArrayDistinct`)、274(`ArrayOverlap`)、2133–2140(`ArrayContains`,`PhmapDefaultHashFunc` + `==`,2378 行) | 不在施工说明范围内，建议另列一项;Spark 方言要按版本分 |

### 2.5 优化器与统计

| # | 项 | 情况 | 证据 |
|---|---|---|---|
| 35 | 常量折叠 | 上游 #82545(backport `71113df5f4c`,已在 HEAD)让 FE 比较 `-0.0 = 0.0` 为真;`ConstantOperator.compareTo` 对 NaN 用 `Double.compare`(NaN 最大) | [代码] `git show 71113df5f4c` |
| 36 | CBO 统计 | 浮点 NDV、MCV 按值收集;改哈希不影响统计正确性，只影响估算(0 与 -0 合并后 NDV 少 1)。上游 #71241(NaN 直方图行数)已在 4.1 | [推断] |
| 37 | 物化视图改写 | 原生修改(方案 2/3)对改写匹配无影响;方案 1 在 Spark 方言里把键包成函数后，按原始列建的 MV 不再命中(group by `norm(c)` ≠ `c`) | [推断] |
| 38 | Spark 方言视图 | 第 18 批的约定：改写结果是原生节点，视图存原生 SQL。方案 1 的包装函数会写进视图定义，别的方言读回仍有效(函数名带 spark_ 前缀，原生可调用) | [代码] audit-b18 4.1 |

## 3 三种语义下各路径要做的事

### 3.1 规范化本身的代价

- -0 → +0:`v + 0.0`(IEEE 舍入到最近时 `-0 + +0 = +0`)或 `v == 0 ? 0 : v`,都能向量化。
- NaN → 规范 NaN:`isnan(v) ? qNaN : v`,向量化为比较 + blend。两步合计每值约 1–2 条 SIMD 指令，对哈希、序列化(每值几十周期)可忽略。[推断,
  未做基准]
- 已有实现：`be/src/exprs/spark_dialect_kernels.h` 148–158 `normalize_floating`、`floating_bits`,第 13 批的 spark_collect_set 在用。
- 单键连接零拷贝:`BuildKeyConstructorForOneKey::get_key_data` 直接返回列数据。若在键构造时规范化，浮点键要多一份 `n × 8` 字节缓冲;
  也可以只改哈希函数与比较(哈希规范化后的值、比较 `bits(norm(a)) == bits(norm(b))`),不拷贝，乘法哈希仍可向量化。

### 3.2 IEEE 对分组没有定义

IEEE 只规定比较，不规定"两个值算不算同一组"。若 GROUP BY 严格按 IEEE `==`,每个 NaN 自成一组，没有引擎这样做(PostgreSQL 把 NaN 视为
相等且最大，Impala IMPALA-6660 把 -0 规范为 +0)。所以下文"方案 2"在分组、去重、集合运算、窗口分区上取"NaN 一组",只在**连接**上保持
IEEE 的"NaN 不匹配"。这本身是一个要人确认的点。

### 3.3 max/min 不用额外标志也能改

- Spark 语义(NaN 最大):max 初值 `-inf`,更新 `cur = (isnan(in) || in > cur) ? in : cur`,NaN 一旦进入就保持;min 初值 NaN,
  更新 `cur = (isnan(cur) || in < cur) ? in : cur`(in 为 NaN 时比较为假、cur 若已是数就保持)。整列 NaN:max NaN、min NaN。
  部分状态合并用同一规则即可。
- "忽略 NaN、整列 NaN 才得 NaN"(方案 2 的一种取法):max、min 初值都取 NaN,更新 `cur = (isnan(cur) || in OP cur) ? in : cur`。
- 两种都要同步改 `is_sync`(可撤销窗口帧)与 `update_batch` 的向量化循环;存储层 AGG 表与 MV 用同一函数(第 31 行)。

## 4 三方案对比

| 维度 | 方案 1:只在 Spark 方言处理 | 方案 2:原生统一为 IEEE(-0=0;连接 NaN 不匹配;分组 NaN 一组) | 方案 3:原生统一为 Spark 规则 |
|---|---|---|---|
| FE 改动 | 大。Spark 方言的分析/改写层要处理：跨表等值键(含 IN 子查询)改成 `spark_float_key(a)=spark_float_key(b)`(BIGINT 位，见下);浮点 GROUP BY / DISTINCT / 集合运算的各子查询输出包 `spark_normalize_floating`;count(DISTINCT 浮点) 改成按位;窗口 PARTITION BY 用位;ORDER BY / 窗口 ORDER BY 改成 `(x != x), x`;max/min → `spark_max/spark_min`;sort_array、array_sort、array_max、array_min → spark_ 函数;meta scan 改写对 spark_max/min 关闭 | 很小(只有 meta scan 与统计相关的核对) | 小(同方案 2,另加 Spark 方言里不再需要的改写可删) |
| BE 改动 | 新函数 5–7 个:`spark_normalize_floating`、`spark_float_key`(返回规范化后的位)、`spark_max/min`(浮点)、`spark_sort_array`/`spark_array_max/min`。原生算子不动 | 中:序列化(`fixed_length_column_base.cpp` 196/210)、交换哈希(`column_hash.cpp` 152 起)、单键连接哈希与比较(`join_hash_map_helper.h`、`join_hash_map_method.hpp` 4 处)、多键连接对 NaN 键不匹配(按 NULL 处理)、distinct 集合(`distinct.h`)、IN 集合(`in_const_predicate.hpp`)、排序比较器(`sort_helper.h` 93–105,NaN 放在哪里需要定)、array_sort 比较器、max/min 初值与更新 | 中，同方案 2 的位置;连接与 IN 改为 NaN 相等;max/min、array_max/min 改为 NaN 最大;meta scan 需 zonemap 记"含 NaN"(第 20 批方案 B,改格式)或关掉浮点 max 改写 |
| 能修好的原生内部不一致(第 1 节第 1、2 条) | **不修**:窗口分区随 DOP 变、count distinct 两条路径不一致、array_sort 不排序、整列 NaN 的 max 返回 ∓DBL_MAX、多键连接 NaN 随计划匹配，在默认方言里全部保留 | 全修 | 全修 |
| 性能 | 键多一层函数投影;连接键变成 BIGINT 表达式后不能用列的零拷贝;ORDER BY 多一个布尔键(TopN 运行时过滤器只按第一键，浮点排序的 TopN 过滤失效);窗口 RANGE 帧的数值偏移只允许单个排序键，改写成两个键后不可用 | 每值 1–2 条 SIMD;单键连接若改哈希而不拷贝，基本无损 [推断] | 同方案 2 |
| 默认方言行为变化 | 无 | 有:-0 与 0 在分组、连接、集合运算里合并;不同位的 NaN 合并;连接多键不再匹配 NaN;排序里 NaN 的位置(若定为最大);整列 NaN 的 max/min 返回 NaN | 有，比方案 2 多:等值连接 NaN 匹配 NaN(与默认方言 `NaN = NaN` 为假的谓词语义矛盾);max 遇 NaN 得 NaN;AGG 表与 MV 预聚合语义变化 |
| 与上游分叉 | 只增加方言代码，原生不分叉;但 Spark 方言代码量大 | 原生分叉，但方向与上游一致(#82545 让 FE 的 -0 = 0;#30759 曾为越界改排序比较器;Impala 同类修法),可以拆成几个独立 PR 提上游 | 原生分叉大，上游不太可能接受(把 Spark 语义带进默认方言) |
| 滚动升级 | 无 | 交换哈希只对 -0/NaN 的值变化，新旧 BE 混跑时这些行分区可能不一致——即现在的错误，不会让其他值变错 [推断] | 同方案 2 |
| 已持久化数据 | 无 | 无(哈希表、排序都是运行时;第 20 批的 zonemap 已独立处理) | AGG 表 MAX 值列与 MV 中旧数据按旧语义预聚合，新语义下结果混合 |

`spark_float_key` 的理由:规范化后 NaN 仍是 NaN,原生单键连接、IN 集合、distinct 集合都用 `==`,NaN 匹配不上;转成 BIGINT 位后，所有这些路径
自然按整数相等处理，无需改原生算子。代价是键类型变了，只能用在不输出的键上(连接键、count distinct、窗口分区)。

## 5 推荐

推荐**方案 2 为底(原生统一键语义)+ 方案 1 补 Spark 独有部分**,分两层做:

- **A 层(原生，默认方言也生效，按上游 PR 粒度拆分)**:
  1. -0 → +0、所有 NaN → 规范 NaN,在序列化键、交换哈希(含全局 RF 的分片路由)、单键连接哈希与比较、distinct/IN 集合四处统一。
     分组、去重、集合运算由此得到"0/-0 一组、NaN 一组",与 count distinct 两条路径一致。
  2. 排序比较器给出全序：NaN 大于一切(与 Java `Double.compare`、上游 FE `ConstantOperator`、PostgreSQL、Spark 一致),同时用于 array_sort。
     修掉窗口分区随 DOP 变、TopN 与全排序不一致、array_sort 不排序。
  3. max/min 整列 NaN 返回 NaN(不再返回 ∓DBL_MAX);有数值时是否忽略 NaN 见待确认 2。
  4. 连接：NaN 一律不匹配(IEEE,与默认方言的 `NaN = NaN` 为假一致),多键路径对 NaN 键按 NULL 处理，消除"随计划变"。
- **B 层(Spark 方言)**:连接与 IN 子查询的 NaN=NaN(`spark_float_key`)、max/min NaN 最大(`spark_max/spark_min`,同时关掉对它们的 meta scan
  改写)、array_max/array_min NaN 最大。ORDER BY 在 A 层之后已与 Spark 一致，不再需要 FE 改写。

理由:
1. 现状的主要问题是**同一查询随计划、DOP 得到不同结果**,这在任何方言里都是缺陷;只做方案 1 会把这些缺陷留在默认方言，且 Spark 方言改写面
   (几乎所有用浮点作键的算子)大，并引入 TopN 过滤、RANGE 帧、MV 改写的性能与功能损失。
2. A 层的每一项都有 IEEE 或主流引擎的依据，方向与上游 #82545 一致，可以拆成独立 PR 提上游，长期分叉小。
3. 方案 3 让默认方言的等值连接 NaN=NaN,与默认方言谓词 `NaN = NaN` 为假冲突，并改变 AGG 表/MV 的预聚合语义，不推荐。
4. B 层剩下的差异只集中在连接与 max/min 两处，FE 改写点少，且都是已有模式(第 18 批的 spark_greatest)。

建议实施顺序:A1(键规范化)→ A2(排序全序)→ A3(max/min 初值)→ A4(连接 NaN)→ B 层。A1 与 A2 各自先在 test/sql 录现状再改。

## 6 待人确认

1. **默认方言行为变化**是否接受(A 层):-0 与 0 合并、NaN 排到最后、整列 NaN 的 max/min 得 NaN、多键连接不再匹配 NaN。
2. A 层 max/min 有数值也有 NaN 时:保持"忽略 NaN"(现状，仅修整列 NaN),还是按 NaN 最大(max 得 NaN,与 A2 的排序一致)。推荐前者
   (改动小，不碰 meta scan 与存储层预聚合),Spark 方言由 B 层的 spark_max 处理。
3. 不同位模式的 NaN 在默认方言合并成一组(A1 的副作用)。推荐接受。
4. Spark 的 NOT IN(null-aware anti join)不规范化 -0(Spark 自身的不一致):推荐不复刻，按规范化处理，记已知差异。
5. 2.4 第 34 行的数组集合函数(array_distinct、array_union、array_contains 等)NaN/-0 处理，且 Spark 3.5 与 4.2 结果不同:不在第 21 批施工说明
   的范围内，是否并入本批或另列。
6. 第 20 批附带的 `ColumnExprPredicate` 用 min/max 端点求值仍可能误跳含 NaN 的页(audit-b20 11 节第 4 条):与本批键语义无关，建议另列。

## 7 没把握的地方

- 3.1 的性能估计没有做基准;单键连接"只改哈希与比较、不拷贝"能否保持现有自动向量化，需要实现后看汇编或跑 TPC-DS 浮点连接用例。
- 2.1 第 3 行(变长序列化多键)、2.2 第 12 行的压缩键路径、2.4 第 31 行(存储层 MAX 列)是读代码推断，没有实测。
- 交换哈希改动在滚动升级时"只影响 -0/NaN 行"是推断;若 FE 对浮点键有特殊的分桶裁剪或 colocate 判断(浮点不能作分桶键，应该没有),需再核对。
- pdqsort 在比较器不满足严格弱序时是否可能越界：上游 #30759 在全排序遇到过，array_sort 用的是另一份 pdqsort,没有构造出崩溃样本。
- Spark 4.2 与 3.5 在本调查范围内(连接、分组、排序、max/min)结果相同;只有数组集合函数分版本(第 34 行)。
- 上游 GitHub 搜索没有找到 StarRocks 关于 -0 分组/连接或 NaN 分组的 issue;同类问题见 Impala IMPALA-6660、Spark SPARK-26021、MySQL Bug #67978。
