# Spark 对齐改动对执行计划的影响:D 轮,q59(2026-11-18)

接 `notes-b5b.md` N76/N77:run2 中 q59 的 Spark 方言 v1 2.50s → v2 5.01s(LEGACY),2.55s → 4.99s(ANSI),原生 1.5s。

基线:工作树 `port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `d13e8b7f9be`(v2,已部署在 hpdev)。本轮改动留在工作树，未提交;本机没有编译，也没有运行测试(规定都在 hpdev 上由实施者做)。

## 结论先行

- **v2 并没有比 v1 退化。** q59 在 v1 和 v2 上基础计划的重活部分完全相同，不带 plan advisor 时 v2 每次都要 5.2–5.5s。run2 里两版的差别来自 FE 的 plan advisor(`enable_plan_advisor=true`,集群当前值):一次执行超过 `slow_query_analyze_threshold`=5000ms,FE 就记下一条 `StreamingAggTuningGuide`,此后同一条 SQL 的本地聚合强制预聚合，只要 2.3s。v1 越过了阈值，之后几轮被调优;v2 的耗时正好卡在阈值下方(run2 中位数 5.01/4.99s,还是客户端计时),没被调优。第 1 节给证据。
- **和原生的真正差距是 B6**:Spark 的 DECIMAL `sum` 是 `spark_sum`,中间状态是 VARBINARY,而且不在聚合下推的白名单里。原生把 `sum(ss_sales_price)` 下推到 `store_sales ⋈ date_dim` 之下(1.6s);Spark 方言在 2.75 亿行上做本地聚合，`auto` 模式下大部分行直接透传，交换 1.83 亿行 × 7 个 VARBINARY 状态(约 5s)。
- **A1 不是原因。** 需求负责人抓到的 `cycle/out/q59-legacy.plan` 里所有列统计都是 UNKNOWN,那是 FE 重启后统计缓存还没加载时的计划。缓存加载后,Spark 方言的 join 顺序和原生同形(`cycle/out/q59-legacy-warm.plan`),只有 `d_week_seq - 52` 的键是 INT 的 `spark_subtract`,原生是 BIGINT,这一点上一轮已经判为良性(`audit-plan-impact.md` 3.1 表格 109 行)。
- **修复 D1**(不改结果，不改 Spark 结果类型):对 `spark_sum`/`spark_avg` 的本地聚合，如果估算的归约倍数大于 25(行数 / 组数，取 plan advisor 的同一阈值),而且 group by 列有统计，就强制预聚合。这等于在计划阶段就做 advisor 事后才做的那件事。实测(会话变量模拟):q59 LEGACY 5.3s → 2.3s,q24a 不受影响(两边归约倍数都是 1,不会触发)。
- **待决定 2 项**(第 5 节):D-Q1 要做到"和原生同形"(1.6s),需要让 `spark_sum` 参与聚合下推，这是 C3 的语义取舍，人已定 C3 不做;D-Q2 run2/run3 的计时被 plan advisor 污染(q59 一个方向,q23a/q23b/q22 可能是反方向),建议全量复跑时关掉 advisor,这要改 `tpcds/config.sh` 或 `05-run.py`,归需求负责人。

## 1. 根因与证据

### 1.1 不带 advisor 时 v2 每次都慢,advisor 调优后快

证据都是 hpdev 集群 v2 上用 `cycle.sh query` 跑出来的，库 `tpcds_sf100`,每次单独一条(SQL 在 `cycle/sql/`):

| 模式 | SQL | 耗时(s) | 说明 |
|---|---|---|---|
| legacy | `q59.sql` | 5.63, 2.63, 2.88, 2.83, 2.22, 2.33, 2.34, 2.30 | 第一次之后被 advisor 调优 |
| ansi | `q59.sql` | 5.27, 2.30, 2.45, 2.53, 2.53 | 同上;ANSI 的 SQL 文本相同，但计划骨架不同，单独记一条 |
| native | `q59.sql` | 1.74, 1.70, 1.67, 1.64 | |
| legacy | `q59-noadv.sql`(`set enable_plan_advisor=false`) | 5.53, 5.17 | 基础计划 |
| ansi | `q59-noadv.sql` | 5.35 | |
| native | `q59-noadv.sql` | 1.62 | |
| legacy | `q59-noadv-forcepre.sql`(再加 `streaming_preaggregation_mode='force_preaggregation'`) | 2.34, 2.30 | 相当于 D1 |
| native | `q59-noadv-nopush.sql`(`cbo_push_down_aggregate_mode=-1`,关掉聚合下推) | 3.67, 3.70 | 原生不下推时的代价 |
| native | `q59-noadv-forcepre.sql` | 1.01 | |

`show plan advisor`(`cycle/sql/d-show-advisor.sql`,输出在 `cycle/out/q59-plan-advisor.txt`):

```
... | query_time=5073ms | [PlanNode 5] (StreamingAggTuningGuide) | avg_tuned=2252ms | optimized=4 | useful=true
... | query_time=5429ms | [PlanNode 5] (StreamingAggTuningGuide) | avg_tuned=2325ms | optimized=8 | useful=true
```

PlanNode 5 就是 wss 的本地聚合 `5:AGGREGATE (update serialize)`。机制(代码):

- `qe/StmtExecutor.java:2154-2172`:没有用过调优的查询，如果 `elapseMs > Config.slow_query_analyze_threshold`,就分析执行统计，生成调优并 `putTuningGuides`(按原 SQL 文本记);
- `common/Config.java:4565`:`slow_query_analyze_threshold = 5000`;
- `qe/feedback/analyzer/StreamingAggTuningAnalyzer.java:55-56, 80-92`:本地聚合的实际归约倍数小于 2.5,而最终聚合的归约倍数大于 25 时，给出 `StreamingAggTuningGuide`;
- `qe/feedback/guide/StreamingAggTuningGuide.java` 的 `applyImpl`:会话是 `auto` 时 `setForcePreAggregation(true)`;
- advisor 只在 FE 内存里，重启就清空。

### 1.2 run2 为什么显示 v1 快、v2 慢

`tpcds/06-ab.sh`:每次切换版本(`02-swap.sh`,docker restart,advisor 清空)后，先跑一轮 warm(不计时),再跑计时轮;相邻两个同版本的块之间不重启。

- v1:基础计划超过 5000ms → warm 轮生成调优 → 计时轮约 2.5s(和现在调优后的 2.25–2.33s 一致)。
- v2:run2 中位数 5.01s/4.99s 是客户端计时(含连接和结果传输),FE 的 `elapseMs` 还要再少一点，落在 5000ms 以下 → 不生成调优 → 每轮约 5s。今天我在 v2 上测到的 FE 耗时是 5.07–5.43s,刚好越过阈值，所以被调优了。

**没有核实的部分**:v1 的基础计划为什么比 v2 慢一点、越过了阈值。v1 已经不在集群上，我没法测。能确定的是 q59 的重活在两版完全相同：
- `spark_sum` 的定义两版相同(`git show 86116f0b415:.../SparkAggregateBuiltins.java` 与 HEAD 的 83-88 行相同，中间类型都是 VARBINARY);
- v1..v2 没有改 `PushDownAggregateCollector`、聚合拆分和 BE 聚合;BE 只改了 split_part 和 `spark_dialect_hooks.cpp`;
- 上层 join(A1 影响的那部分)每边实际只有 7.3 万行(profile),join 顺序怎么排都只差毫秒级。

需求负责人可以在 hpdev 的 run2 结果 `times.tsv` 里看 q59 在 v1 的 warm 轮和计时轮的耗时来确认:如果 warm 轮约 5s 以上、计时轮约 2.5s,就是这个机制。run2 里 q23a(5.67→4.64)、q23b(5.70→4.65)、q22(4.72→3.56)是 v2 比 v1 快，很可能是同一机制的反方向(v2 越过阈值被调优)。这一点也没有核实。

### 1.3 慢在哪里:profile

`cycle/out/q59-legacy-noadv.profile` 和 `q59-native-noadv.profile`(`analyze profile`,都不带 advisor):

| | Spark LEGACY(5.27s) | 原生(1.49s) |
|---|---|---|
| wss 的形状 | `store_sales ⋈ date_dim`(BROADCAST,2.75 亿行)→ 本地聚合 `spark_sum×7` → 交换 → 合并 | 先按 `(ss_sold_date_sk, ss_store_sk)` 对 `sum(ss_sales_price)` 预聚合(聚合下推)→ 交换 → 合并(36.8 万行)→ join date_dim → 两阶段聚合 |
| 本地聚合 | 输入 2.75 亿行，输出 **1.83 亿行**(auto 模式大多透传),2.99s | 输入 2.75 亿行，输出 2.75 亿行(也透传，但只有 1 个 DECIMAL 状态),0.18s |
| 交换 | 1.83 亿行 × 7 个 VARBINARY 状态,EXCHANGE id=6 累计 14.9s(NetworkTime 10.4s) | 2.75 亿行 × 1 个状态，累计 8.1s |
| 上层 | 每边 7.3 万行,join 都在毫秒级 | 相同 |

透传的原因:BE 的 `auto` 模式(`be/src/exec/pipeline/aggregate/aggregate_streaming_sink_operator.cpp:224-240`,`be/src/exec/aggregator.cpp:820-850` 的 `should_expand_preagg_hash_tables`)按哈希表占用的内存选所需的归约倍数，表越大，要求越高;VARBINARY 状态更占内存，所以更早放弃聚合、开始透传。强制预聚合后，每个实例的哈希表只有约 5.3 万组。

原生能下推、Spark 不能:`sql/optimizer/rule/tree/pdagg/PushDownAggregateCollector.java:85-86` 的 `WHITE_FNS` 只有原生的 `MAX/MIN/SUM/HLL_UNION/BITMAP_UNION/PERCENTILE_UNION`。`spark_sum` 不在里面，这是 `audit-plan-impact.md` B6 记录的有意代价。

### 1.4 需求负责人抓到的计划为什么不一样

`cycle/out/q59-legacy.plan` 里所有扫描列都是 `[-Infinity, Infinity, 0.0, 1.0, 1.0] UNKNOWN`,`avgRowSize=2.0`。`CachedStatisticStorage.getColumnStatistics`(`sql/optimizer/statistics/CachedStatisticStorage.java:404-441`)在异步加载还没完成时返回默认的 unknown,这只发生在 FE 重启后第一次用到这些列的时候。缓存加载后再 EXPLAIN(`cycle/out/q59-legacy-warm.plan`,UNKNOWN 0 处),join 顺序就是原生的形状：每边 wss ⋈ date_dim(BROADCAST)⋈ store(BROADCAST),最后 PARTITIONED join `s_store_id`、`spark_subtract = d_week_seq`。所以那份计划不代表计时轮的计划,A1 的 INT/BIGINT 差别也不是原因。

## 2. 修复 D1:Spark sum/avg 的本地聚合在估算归约倍数高时强制预聚合

### 2.1 规则

`connector/parser/spark/plan/SparkPreAggregation.java`(新):`streamingPreaggregationMode(optExpr, neededMode)` 只在下面条件全部成立时返回 `force_preaggregation`,否则原样返回 `neededMode`:

1. `neededMode` 是 `auto`(`PhysicalHashAggregateOperator.getNeededPreaggregationMode()` 的结果)。用户显式设了 `streaming_preaggregation_mode` 就不动，这和 advisor 的 guide 一样;
2. 是本地阶段，并且能用流式预聚合(`getType().isLocal() && canUseStreamingPreAgg()`,即拆分出来的、有 group by 的本地聚合);
3. 至少一个聚合函数是 `spark_sum` 或 `spark_avg`(中间状态是 VARBINARY 的那两个，见 `SparkAggregateBuiltins`);
4. 输入里每个 group by 列的统计都已知(不是 UNKNOWN)。没有统计时不猜，冷缓存下的行为和今天一样;
5. 输入行数 / 估算组数 > 25(`MIN_ESTIMATED_REDUCTION`,和 `StreamingAggTuningAnalyzer.AGGREGATION_THRESHOLD` 相同)。

q59 在 hpdev 上的估算:输入 276,964,283 行，组数 1,187,154,比值 233,触发。q24a 的三个本地 `spark_sum` 聚合比值都是 1(6,109,186,923/6,109,186,923、66,233,638/66,233,638),不触发;`spark_avg` 那个没有 group by,也不触发(`cycle.sh query legacy q24a-explain-cost.sql`)。

为什么不改结果：预聚合模式只决定本地阶段在交换之前合并多少，合并与否结果都一样(BE 的透传路径和聚合路径产生同样的中间状态)。不改 Spark 结果类型，不改函数。

### 2.2 改动清单

| 文件 | 归属 | 内容 |
|---|---|---|
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/plan/SparkPreAggregation.java` | 新(Spark) | 规则本身,104 行 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDialectHooks.java` | Spark | 新钩子 `streamingPreaggregationMode(OptExpression, String)`(:564),两个 import |
| `fe/fe-core/src/main/java/com/starrocks/sql/plan/PlanFragmentBuilder.java` | 原生(只加钩子) | `visitPhysicalHashAggregate` 里 `setStreamingPreaggregationMode(node.getNeededPreaggregationMode())` 改为经过钩子(:2550-2551),1 行变 2 行;文件原本已经 import `SparkDialectHooks` |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkPreAggregationTest.java` | 新测试 | 6 个用例，见第 3 节 |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkTPCDSPlanTest.java` | 测试 | 加 `testQ24bJoinOrderIsTheNativeOne`(原来只有 q24a 的断言，见 3.2) |
| `$PLAN/plan-audit/toggle-fixes-d.py` | 新 | 撤改脚本 |
| `$PLAN/cycle/cycle.sh` | 改 | `revert` 的 off/on 同时调用 `toggle-fixes-d.py`;`PREFIXES` 改为 `toggle-fixes(-[cd])?\.py`,同步时带上 d 脚本;头部注释同步 |
| `$PLAN/cycle/sql/` | 新 SQL | `q59.sql`、`q59-noadv.sql`、`q59-explain-costs.sql`、`q59-explain-verbose.sql`、`q59-noadv-forcepre.sql`、`q59-noadv-nopush.sql`、`q59-profile.sql`、`q24a-noadv.sql`、`d-show-advisor.sql`、`d-vars.sql`、`d-profilelist.sql` |
| `$PLAN/cycle/out/` | 新证据 | `q59-legacy-warm.plan`、`q59-legacy-verbose-before.plan`、`q59-{legacy,native}-noadv.profile`、`q59-plan-advisor.txt` |

为什么要动原生文件:预聚合模式是在 `PlanFragmentBuilder` 把物理算子翻成 `AggregationNode` 时决定的，那里同时拿得到本地聚合和它输入的估算(`optExpr`、`optExpr.inputAt(0)`)。Spark 包里没有别的入口能改这个值;改成优化器规则需要在原生规则列表里注册，动得更多。钩子没有会话门槛：它按聚合函数名判断,StarRocks 方言不会产生 `spark_sum`/`spark_avg`,所以原生计划不变，代价是每个聚合节点在计划阶段看一次聚合函数名(与 `SparkDialectHooks` 其他钩子的约定一致)。

## 3. 测试

### 3.1 `SparkPreAggregationTest`(新,TPCDS1TTestBase + MockTPCDSStatisticStorage,1T)

| 用例 | 断言 | 撤改(D1 off)后 |
|---|---|---|
| `testQ59LocalSparkSumIsForcedToPreAggregate` | LEGACY、ANSI 的 VERBOSE 计划里，每个 `AGGREGATE (update serialize)` 都含 `spark_sum` 和 `streaming preaggregation mode: force_preaggregation`,该行出现次数等于本地聚合个数(合并阶段没有) | **红** |
| `testNativeQ59IsUnchanged` | 原生 q59 的 VERBOSE 计划没有 `force_preaggregation` | 绿(守卫) |
| `testHighEstimatedReductionIsForced` | `select ss_store_sk, sum(ss_sales_price) ... group by ss_store_sk`(28.8 亿行 / 500 组):两种 Spark 模式各 1 处 force;原生没有 | **红** |
| `testLowEstimatedReductionStaysAuto` | `group by ss_ticket_number`(28.8 亿 / 2.4 亿,比值 12):不 force | 绿(守卫) |
| `testNativeAggregateInTheSparkDialectStaysAuto` | Spark 方言里只有 `count(*)`:不 force | 绿(守卫) |
| `testExplicitSessionModeIsKept` | `neededMode` 是 `force_streaming`/`force_preaggregation` 时原样返回 | 绿(守卫) |

撤改脚本 off 后，类里 2 个用例失败，类算红。`cycle.sh revert` 同时撤 A、C、D,`SparkPreAggregationTest` 不依赖 A、C(只看原生列的统计和聚合函数名),所以它的红只来自 D1。

### 3.2 q24a、q24b

- `SparkTPCDSPlanTest.testQ24aJoinOrderIsTheNativeOne` 还在，没有改。
- 原来**没有** q24b 的断言(`audit-plan-impact.md` 说 q24a/q24b 都修了，但测试只写了 q24a)。本轮补了 `testQ24bJoinOrderIsTheNativeOne`,文本取 q24a 换颜色(spark-sql-perf 两个文件只差 `i_color` 和空白)。它在 A1 已修的树上是绿，在 `toggle-fixes.py off` 时应该和 q24a 一起变红(没有在本机验证)。
- D1 不影响 join 顺序:`SparkTPCDSPlanTest` 用 `getFragmentPlan`(非 VERBOSE),预聚合模式只在 VERBOSE 里打印，所以这些断言的输入不变。

### 3.3 没有覆盖的

- 统计未知时不触发：这个分支在 1T mock 里构造不出来(mock 的每列都有统计);逻辑见 `SparkPreAggregation.java:94-99`。
- BE 行为：没有改 BE。

## 4. 风险

- R1(性能，主要风险):D1 对所有满足条件的 Spark sum/avg 都生效。如果估算的组数大大低估了实际组数，强制预聚合会建一个大哈希表、耗内存而又没有归约。我在 v2 上用会话变量对整条查询所有聚合强制预聚合(比 D1 宽),测了耗时最长的几条(LEGACY,不带 advisor,各 1 次):q67 6.60→6.29、q4 6.60→5.02、q23a 5.06→**5.79**、q22 4.92→2.32、q11 3.49→2.73、q78 2.99→3.12、q24a 1.35→1.36。q23a 变慢，有可能是 D1 也会命中的聚合，也可能不是(全局强制还覆盖了非 Spark 的聚合)。部署后必须复跑全量，逐条看 q23a、q78。
- R2:阈值 25 是照搬 advisor 的，没有在别的数据规模上调过。
- R3:统计缓存是冷的时候(FE 重启后第一次查询)D1 不生效，行为和今天一样。
- R4:原生方言零影响：钩子按 `spark_sum`/`spark_avg` 名字判断。Spark ANSI 视图在原生会话里查询时，也会带 `spark_sum`,同样生效，这与 `SparkDialectHooks` 其他钩子"不看会话"的约定一致。
- R5:我在 hpdev 集群上取证时，不带 `enable_plan_advisor=false` 的 q59 运行在 FE 内存里留下了 3 条 advisor 记录(`q59-plan-advisor.txt`)。它们只影响同一条 SQL 文本，部署 d1fix 重启 FE 后就清空;我没有执行 `truncate plan advisor`(写操作)。
- R6:没有本机编译。新代码用了 `instanceof` 模式变量(同包 `SparkDialectHooks` 已经这样用);`PlanFragmentBuilder` 在撤改状态下仍然 import 并使用 `SparkDialectHooks`(:292),不会出现未使用的 import。

## 5. 待决定

- **D-Q1 要不要让 Spark 方言 q59 和原生同形(1.6s)。** 需要让 `spark_sum` 参与聚合下推(`PushDownAggregateCollector.WHITE_FNS`),这是 C3 的语义问题：下推后外层 `spark_sum` 的结果类型会再升 10 位，外层还会忽略内层溢出产生的 NULL,要单独设计合并函数，或者把 DECIMAL `sum` 改写成"原生 `sum` + 结果检查"(混合正负数时，中间溢出的判定会和 Spark 不同;不过 Spark 自己的部分聚合也随分区而变)。人此前定了 C3 不做。**推荐：维持不做**,D1 已经把 q59 拉回 v1 的测量水平(2.3s,原生 1.6s);如果以后要追平原生，再作为单独的需求拷问。
- **D-Q2 TPC-DS 计时要不要关掉 plan advisor。** 不关的话，接近 5s 的语句会随机地被调优或不被调优，版本对比跟着翻转(q59 一个方向;q23a/q23b/q22 可能是反方向)。**推荐：关掉**,对两种 Spark 模式和原生都在会话里 `set enable_plan_advisor=false`(或者 FE 配置关掉)。这要改 `tpcds/05-run.py` 或 `config.sh`,我没有改，归需求负责人。如果不关，复跑全量时 q59 的耗时仍可能因为 advisor 而好看，第 7 节的单独确认都用 `*-noadv.sql`。

## 6. 剩余问题

- 1.2 节"v1 的基础计划为什么越过阈值"没有核实，看 run2 的 `times.tsv` 可以确认，不影响修复。
- `cycle/out/q59-legacy.plan`(冷缓存)不代表计时轮，建议在 N76 里注明。

## 7. 给实施者的清单(D 轮)

所有命令在 dev03 上、工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41` 的 `$PLAN` 目录下执行(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`),只用 `cycle.sh` 的固定入口。`cycle.sh` 本身在 dev03 上跑，不同步。

### 7.0 改动范围

见 2.2 节。同步列表应当是：`SparkPreAggregation.java`、`SparkDialectHooks.java`、`PlanFragmentBuilder.java`、`SparkPreAggregationTest.java`、`SparkTPCDSPlanTest.java`,加上 `plan-audit/toggle-fixes.py`、`toggle-fixes-c.py`、`toggle-fixes-d.py`(未跟踪的审计脚本)。不涉及 BE,不需要 `be-ut`。

### 7.1 同步

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 8(或与上面列表一致),SYNC OK;不超过 50MB
```

### 7.2 先红(撤改即失败)

```bash
./cycle/cycle.sh revert "SparkPreAggregationTest"
# 期望:RED  SparkPreAggregationTest(2 个失败:testQ59LocalSparkSumIsForcedToPreAggregate、testHighEstimatedReductionIsForced,
#       消息里能看到本地聚合块里没有 "streaming preaggregation mode: force_preaggregation");
#       随后 REVERT OK:REVERTED 为空，与本机一致
```

可选，复核 q24b 的新断言确实依赖 A1(会同时撤 A、C、D):

```bash
./cycle/cycle.sh revert "SparkTPCDSPlanTest,SparkPreAggregationTest"
# 期望:两个类都 RED;SparkTPCDSPlanTest 里 testQ24aJoinOrderIsTheNativeOne 和 testQ24bJoinOrderIsTheNativeOne 都失败
```

### 7.3 绿与回归

```bash
./cycle/cycle.sh fe-ut "SparkPreAggregationTest,SparkTPCDSPlanTest,SparkStatisticsEquivalentsTest,SparkDecimalCheckNullFoldTest,SparkWideningCastPruningTest,SparkLowCardinalityTest" d1-green
# 期望:全部 0 失败;SparkPreAggregationTest 6/0,SparkTPCDSPlanTest 4/0
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/plan/*Test,**/sql/optimizer/statistics/**/*Test,**/sql/optimizer/rule/**/*Test" d1-wide
# 期望:0 失败(PlanFragmentBuilder 对原生计划不变;sql/plan 里的 AggregateTest、TPCDS1TTest、TPCDSPushAggTest 等原生用例不受影响)
./cycle/cycle.sh checkstyle
# 期望:0 violations,BUILD SUCCESS
```

如果 `testQ59LocalSparkSumIsForcedToPreAggregate` 在绿的树上失败，先看失败消息里的计划:1T mock 下 wss 的本地聚合如果不是两阶段拆分(没有 `AGGREGATE (update serialize)`),或者 group by 列被判为 UNKNOWN,就停下报给需求负责人，不要放宽断言。

### 7.4 构建与部署

```bash
./cycle/cycle.sh build d1fix
# 期望:打印 fe-core-4.1.jar、fe-grammar-spark-4.1.jar、starrocks_be 的 sha 前缀;只有 fe-core 变了(没有改语法和 BE)
# 写"待部署确认 d1fix",需求负责人回复"同意部署 d1fix"之后:
./cycle/cycle.sh deploy d1fix
./cycle/cycle.sh status        # 集群 fe-core 的 sha 与 stage/d1fix 一致
```

### 7.5 部署后单独确认(每次只跑一条)

部署后 FE 重启，统计缓存是冷的。先各跑一次 EXPLAIN 预热(第一次可能看到 UNKNOWN,忽略),再计时。计时一律用不带 advisor 的版本。

```bash
# (1) EXPLAIN:q59 的本地聚合被强制预聚合，原生不变
./cycle/cycle.sh query native cycle/sql/q59-explain-costs.sql > /dev/null    # 预热统计缓存
./cycle/cycle.sh query legacy cycle/sql/q59-explain-verbose.sql | grep -c 'streaming preaggregation mode: force_preaggregation'
./cycle/cycle.sh query ansi   cycle/sql/q59-explain-verbose.sql | grep -c 'streaming preaggregation mode: force_preaggregation'
./cycle/cycle.sh query native cycle/sql/q59-explain-verbose.sql | grep -c 'streaming preaggregation mode'
#   期望:legacy 1,ansi 1(wss 的本地聚合;修复前是 0,见 cycle/out/q59-legacy-verbose-before.plan),native 0
./cycle/cycle.sh query legacy cycle/sql/q59-explain-costs.sql | grep -E 'join op|equal join conjunct|UNKNOWN' | head -20
./cycle/cycle.sh query native cycle/sql/q59-explain-costs.sql | grep -E 'join op|equal join conjunct' | head -20
#   期望：两边都是先 BROADCAST(store、date_dim)、最后一个 PARTITIONED join;Spark 的键是 spark_subtract(INT),原生是 subtract(BIGINT);
#         没有 UNKNOWN。Spark 没有原生那组"先按 ss_sold_date_sk, ss_store_sk 聚合"的下推聚合(B6/D-Q1,预期如此)
# (2) q59 计时，三种模式各 2 次，不带 advisor
for m in native native legacy legacy ansi ansi; do echo -n "$m "; ./cycle/cycle.sh query $m cycle/sql/q59-noadv.sql | tail -1; done
./cycle/cycle.sh query legacy cycle/sql/q59-noadv.sql | wc -l
#   期望:native 约 1.6s;legacy、ansi 约 2.3s(修复前 5.2-5.5s,v1 在 run2 里是 2.50/2.55);行数 102(100 行数据 + 表头 + rc 行)
# (3) q24a,两种 Spark 模式
for m in legacy ansi; do echo -n "$m "; ./cycle/cycle.sh query $m cycle/sql/q24a-noadv.sql | tail -1; done
./cycle/cycle.sh query legacy cycle/sql/q24a-noadv.sql | wc -l
#   期望：不内存超限，约 1.4-1.6s;行数 189(187 行 + 表头 + rc 行)
```

任何一项不符，停下报给需求负责人，附输出。

### 7.6 全量复跑(单独确认通过后)

由需求负责人改 `tpcds/config.sh`(新候选 d1fix;建议同时按 D-Q2 关掉 plan advisor)后执行:

```bash
./tpcds/run-all.sh all
```

报告里重点看:q59(两种 Spark 模式应约 2.3s);q23a、q78、q67、q4、q22、q11(R1);q24a/q24b 两种模式都不内存超限;结果 DIFF = 0。

### 7.7 建议的提交(不 push)

1. `[Enhancement] Force the pre-aggregation of a Spark sum or avg with a high estimated reduction`:`SparkPreAggregation.java`、`SparkDialectHooks.java`、`PlanFragmentBuilder.java`、`SparkPreAggregationTest.java`。
2. `[UT] Cover the native join order of spark-sql-perf q24b in the Spark dialect`:`SparkTPCDSPlanTest.java`(也可以并入 1)。
3. 审计材料(`audit-plan-fixes-d.md`、`plan-audit/toggle-fixes-d.py`、`cycle/cycle.sh`、`cycle/sql/`、`cycle/out/`)按项目惯例单独提交，或留在草稿目录，由需求负责人定。
