# Spark 对齐改动对执行计划的影响:审计与修复(2026-11-18)

范围:`19dcb0cfb24..0d00fd86370`(一期 + 二期,70 个提交)的 FE 改动,以及 BE 中影响谓词下推的部分。原任务"spark_* 统计估算"(原定写入 `audit-spark-stats.md`)并入本文第 2、3 节。

结论先行:

- 确认 5 处缺陷，均已修复，改动留在工作树、未提交(第 5 节)。q24a/q24b 的根因是统计估算不认识 `spark_*`(F1);另外 4 处是：关联子查询的左外连接没有转成内连接(F2)、DECIMAL 乘以标量子查询时子查询被规划两次(F3)、放宽型整数 CAST 挡住了分区裁剪和索引(F4)、`spark_upper`/`spark_lower` 用不上低基数字典(F5,V1/V2 两条路径)。
- 有意付出的代价有 7 项，没有修改，已记录并估算(第 4 节 B 类)。
- 待人决定 6 项(第 4 节 C 类)。
- 原生方言零影响：钩子逐个列出了判定条件(第 6 节)，回放测试 `TPCDSPlanTest`、`TPCHPlanTest` 等在修复后全部通过(第 7 节)。

## 1. 方法与系统性检测

### 1.1 两套检测，一次比较

| 检测 | 环境 | 统计 | 用途 | 产物 |
|---|---|---|---|---|
| UT 回放 | 容器 `sr-port41-ut`,`TPCDS1TTestBase` + `MockTPCDSStatisticStorage`(1T 行数与列统计) | 完整 mock | 看统计驱动的差异(join 顺序、基数、分发、聚合阶段) | `plan-audit/ut-before/`、`plan-audit/ut-after/` |
| SF1 实例 | 本机 FE `127.0.0.1:9030`,库 `tpcds_t`,只做 EXPLAIN | **列统计缺失**(见 1.3) | 看结构差异(下推谓词、外连接、子查询、聚合阶段、runtime filter) | `plan-audit/sf1/` |

每条 SQL(spark-sql-perf `tpcds_2_4/q*.sql`,103 条，不含 `ss_max*`)用同一份文本 EXPLAIN 三次：原生方言;Spark LEGACY(`spark_version=3.5`、`spark_ansi_enabled=false`);Spark ANSI(`spark_version=4.2`、`spark_ansi_enabled=true`)。

可以重跑的脚本放在 `drafts-p2/plan-audit/`:

- `run-sf1-explain.sh <输出目录>`:SF1 实例上的三次 EXPLAIN。
- `run-ut-dump.sh <输出目录>`:把 `SparkPlanAuditDump.java` 临时拷进 `fe-core/src/test/.../sql/plan/`,在容器里跑完再删掉。
- `compare.py <目录> [--detail qN]`:逐条比较 join 顺序(按节点归并的等值条件，列号去掉，两侧排序，`spark_` 前缀去掉)、分发方式、join 其他谓词、扫描谓词、`partitionsRatio/tabletsRatio`、聚合阶段、runtime filter 的 build/probe 数、低基数 Decode、join 和扫描的基数(相差 10% 以上算不同)。
- `run-ut.sh <日志名> <-Dtest 模式>`:跑 FE 单测。
- `toggle-fixes.py on|off`:撤掉或恢复本次的修复，用来做"撤改即失败"。

### 1.2 一个检测时发现的陷阱:EXPLAIN COSTS

Spark 语法只认 `EXPLAIN COST`(`SparkAstBuilder.java:219`)。在 Spark 会话里输入 StarRocks 写法 `EXPLAIN COSTS ...`,解析失败后会经 `DialectDowngradePolicy` 静默降级给 StarRocks 解析器，得到的是**原生计划**。第一版脚本就因此在 Spark 会话下拿到 0 个 `spark_` 函数。脚本现在对 Spark 会话改用 `explain cost`(`run-sf1-explain.sh:20-23`)。这和第 3 批 r6 的 `EXPLAIN VERBOSE` 是同一类问题，处理方式列为待人决定 C6。

### 1.3 SF1 实例没有列统计

`ANALYZE FULL TABLE tpcds_t.store WITH SYNC MODE` 报 `Tablet lost replicas ... tablet_id: 10177 ... BAD`,`_statistics_` 表有一个副本是坏的。所有表的 `show stats meta` 都显示 `Healthy 0%`,`ColumnStats` 为空;EXPLAIN COSTS 中每一列都是 `UNKNOWN`。修复 `_statistics_` 属于改环境，我没有动。所以：

- SF1 的对比只反映结构差异，统计驱动的差异看 UT 回放;
- 在 SF1 上验证 q24a 的 join 顺序，**要先由人修好 `_statistics_` 的副本，再收统计**(第 9 节)。修好之前，两种方言下 q24a 在 SF1 上的计划本来就一样(没有列统计，`upper` 和 `spark_upper` 同样是 UNKNOWN)。

## 2. 盘点:spark_* 替换原生的位置与失去的"特殊对待"

替换的入口:`SparkStringFunctions`(别名 `alias(...)`)、`SparkMathAggFunctions`、`SparkDateTimeFunctions`、`SparkNumberFormatFunctions`,还有 `SparkFunctionRewriter`(算术 `:953-1070`、DECIMAL `:1103-1199`、cast `:295-345/468/1596`、聚合 `:2247-2399`)和 `SparkTypeCoercion:187-226`(字符串 cast)。BE 签名见 `gensrc/script/spark_functions.py`。

"原生特殊对待"的检索方法:`rg -n 'FunctionSet\.(UPPER|LOWER|ABS|ADD|...)' sql/optimizer sql/plan`。下表逐项写出结论;"带偏"一列只写有代码或 EXPLAIN 证据的情况。

| spark_* 函数(替换点) | 替换的原生 | 原生在优化器里的特殊对待 | spark 版失去的 | 带偏计划? 证据 | 处理 |
|---|---|---|---|---|---|
| `spark_upper`/`spark_lower`(`SparkStringFunctions.java:83-86`,0424d905529) | `upper/ucase`、`lower/lcase` | 统计:`UPPER` 沿用输入的统计(`ExpressionStatisticCalculator.java:593`),`LOWER` 没有特判;低基数字典:V2 `DecodeCollector.LOW_CARD_STRING_FUNCTIONS:127-133`,V1 `FunctionSet.couldApplyDictOptimizationFunctions:835`;常量折叠已由 `SparkConstantFunctions:37-42` 覆盖 | 统计(upper)、字典(两者，V1、V2 两条路径) | **是**。UT q24a/q24b 的 join 顺序与原生不同(3.1);生产 SF100 上内存超限 | 已修 F1、F5 |
| `spark_add/subtract/multiply`(`:953-966`)、`spark_divide`(`:985`)、`spark_remainder`(`:1070`)、`spark_pmod`(`:1927`)、`spark_negate`(`:1342`)、`spark_abs`(`:2327`)(769a1bf0b80) | `+ - * / % pmod`、一元负号、`abs` | 统计：值域推导(`ExpressionStatisticCalculator:633-706,506-566`);`ArithmeticCommutativeRule:38-51`(`col + c op k` 改写成 `col op k - c`);`OperatorFunctionChecker:155-171`(单调性);`EquationRewriter:303`(物化视图);`RewriteSumByAssociativeRule:182` | 全部 | **是**(统计)。UT 中 q34/q73 `hd_dep_count/hd_vehicle_count > 1.2` 的基数翻倍，q47/q4 CTE 分支的顺序不同。其余几项见 B4 | 统计已修 F1;交换律改写见 B4 |
| `spark_int_divide`(`:1015`) | `div` | 原生 `int_divide` 在统计里也没有特判 | 无 | 否 | 不改(保持一致) |
| `spark_round`(`:2247`) | `round(整数[, s])` | `ROUND` 一元形式沿用输入的统计(`:590`) | 统计 | 是(同上一类) | 已修 F1 |
| `spark_decimal_add/subtract/multiply/divide`(`:1151-1160`) | DECIMAL `+ - * /` | 统计：值域 | 统计 | 是 | 已修 F1 |
| `spark_decimal_check`/`div_check`(`:1131`,769a1bf0b80;`NULL_ARG_NO_FOLD`,`SparkFunctionNames.java:31`) | 包在原生 DECIMAL `+ - *` 外面 | (1)统计;(2)NULL 实参折叠(`ScalarOperatorEvaluator:158-181`),`Utils.canEliminateNull:681` 靠它判断谓词能否拒绝 NULL,外连接转内连接(`JoinPredicatePushdown:647`)也靠它;(3)这种写法把操作数**复制**一份给 check | (1)统计;(2)`x > avg(y)*1.2` 不再被判为拒绝 NULL;(3)标量子查询被复制 | **是**。(2)SF1/UT 的 q1、q30、q32、q81、q92、q6 出现 `LEFT OUTER JOIN`,原生是 INNER,还少了 `IS NOT NULL` 下推和 runtime filter;(3)q6、q23a、q23b、q44 多出子查询的扫描和聚合(q6 的 item 扫描是 3 次，原生 2 次) | 已修 F1、F2、F3 |
| `spark_cast_integral`(`:345`)、`spark_cast_decimal`(`:468`)、`spark_decimal_to_*`、`spark_timestamp_to_*`、`spark_string_to_*[_ansi]`(`SparkTypeCoercion:187-226`)、`spark_bool/double/float_to_string`(`:1596-1602`) | `CAST` | 统计:`visitCastOperator:219`;谓词化简时去掉列上的 cast(`cast(int_col as bigint)=5` 变成 `int_col=5`);分区裁剪(`ColumnFilterConverter.checkColumnRefCanPartition`);字典(`DecodeCollector.visitCastOperator`) | 统计;放宽型整数 cast 去不掉，分区裁剪、zonemap、前缀索引都用不上;窄化型同样用不上(语义要求如此) | **是**。SF1 上 `cast(d_date_sk as bigint)=5` 原生得到 `d_date_sk = 5`,Spark 得到 `spark_cast_integral(CAST(d_date_sk AS BIGINT),0)=5` | 统计已修 F1;放宽型已修 F4;窄化型见 B5 |
| `spark_sqrt/asin/acos/atan/sin/cos/sign`、`spark_ceil/floor[_double]`(`SparkMathAggFunctions:143-180`、`:2440`) | 同名原生函数 | 统计：值域(`:518-592`) | 统计 | 是(值域) | 已修 F1 |
| 其余数学函数(`spark_exp/pow/log/tan/sinh/...`)、`spark_atan2/hypot` | 同名 | 原生在统计里没有特判(二元的 `atan2` 走二元分支，那里也没有特判) | 无 | 否 | 不改 |
| `ceil/floor(整数)` → `coalesce(cast(x as bigint))`(`:2451`) | `ceil/floor` | `CEIL/FLOOR` 沿用输入的统计 | 统计(`coalesce` 在统计里没有特判) | 轻微 | 剩余风险 R3 |
| `spark_from_unixtime`/`spark_unix_timestamp`(`SparkDateTimeFunctions:183-196`、`:2341`) | `from_unixtime`、`unix_timestamp(x)` | FE 常量折叠(`ScalarOperatorEvaluator:280`);分区裁剪(`ColumnFilterConverter:142,524`);`RewriteMinMaxByMonotonicFunctionRule:71`;`SimplifiedPredicateRule:620` | 常量折叠、分区裁剪 | **是**(TPC-DS 用不到)。SF1 上 `d_date = to_date(from_unixtime(946684800))`:原生得到 `d_date = '2000-01-01'`,Spark 得到 `spark_string_to_date(spark_from_unixtime(946684800), 0)`,谓词不是"列 = 字面量",分区裁剪和 zonemap 都用不上 | 待人决定 C1 |
| `spark_date_format`、`spark_to_date/to_timestamp(s, fmt)`、`spark_months_between` | `date_format`、`str_to_date`、`months_between` | `SimplifiedDateColumnPredicateRule:107`(`date_format(col)=k` 改写成值域);常量折叠;单调性(`OperatorFunctionChecker:189-190`) | 同左 | 是(TPC-DS 用不到;对常量的 `date_format` 在 SF1 上实测会被折叠，见 3.3) | 待人决定 C1 |
| `spark_split_part`(`SparkStringFunctions:165`) | `split_part` | 在字典白名单里 | 字典 | 轻微 | 待人决定 C5 |
| `spark_split`/`parse_url`/`conv`/`shift_*`/`to_char`/`make_date` | 同名或运算符 | 原生没有特判 | 无 | 否 | 不改 |
| `spark_sum`/`spark_avg`(`:2268,2315`;所有 DECIMAL 的 sum 和 avg,以及 ANSI/TRY 下的整数 sum) | `sum`/`avg` | 统计(`:374-384`);`PushDownAggregateGroupingSetsRule:70`;`PushDownAggregateCollector:85`(聚合下推到 join 之下);物化视图 rollup(`AggregateFunctionRollupUtils:61-72`);`RewriteSumByAssociativeRule:169`;`EliminateAggRule:82`。`SplitTwoPhaseAggRule:145` 已经认 `spark_avg` | 统计已修;其余几项都失去 | 是。SF1 的 q67、q14a 少了 rollup 之前的预聚合(原生 4 个聚合节点,Spark 2 个) | 统计已修 F1;其余见 B6、C3 |
| `spark_collect_list/set` | `array_agg[distinct]`/`collect_*` | `AggregateFunctionRollupUtils:86`(DISTINCT 的 rollup);`PushDownNonGroupedAggregateBelowUnion:87` 已经包含这两个 | 物化视图 DISTINCT 的 rollup | 否(TPC-DS 用不到) | B6 |
| `spark_percentile_approx`(`:2399`) | `percentile_approx` | `PercentileRewriteEquivalent`(物化视图) | 物化视图改写 | 否 | B6(算法不同，不能互换) |
| `spark_current_user`(InformationFunction) | `current_user` | 无 | 无 | 否 | 不改 |
| `isDeterministic`:`FunctionSet.nonDeterministicFunctions` 不含任何 `spark_*`,Spark 函数都按确定性函数处理 | — | — | — | 否 | 不改 |

## 3. 103 条语句的差异汇总

### 3.1 UT 回放(1T mock 统计)

修复前(`ut-before`)和修复后(`ut-after`),按类别统计，一条语句可以同时属于几类:

| 类别 | LEGACY 修复前 | LEGACY 修复后 | ANSI 修复前 | ANSI 修复后 | 修复前涉及的语句 → 修复后剩下的 |
|---|---|---|---|---|---|
| JOIN(join 顺序或连接条件不同) | 12 | 2 | 12 | 2 | q2 q23a q23b q24a q24b q30 q4 q44 q47 q59 q6 q81 → q2 q59 |
| CARD(join 或扫描的基数差 10% 以上) | 8 | 2 | 8 | 2 | q19 q34 q46 q54 q64 q73 q74 q8 → q19 q8 |
| AGG(聚合阶段不同) | 6 | 1 | 7 | 2 | q23a q23b q44 q46 q6 q8 (+q97 ANSI) → q8 (+q97 ANSI) |
| DIST(join 分发方式不同) | 4 | 0 | 4 | 0 | q1 q32 q46 q92 → 无 |
| PART(扫描次数和分片比例不同) | 4 | 0 | 4 | 0 | q23a q23b q44 q6 → 无 |
| SCANPRED(扫描谓词不同，函数名已归一) | 9 | 2 | 9 | 2 | q1 q2 q23a q23b q32 q44 q59 q6 q92 → q2 q59 |
| RF(runtime filter 数量不同) | 9 | 2 | 9 | 2 | q2 q23a q23b q24a q24b q54 q59 q6 q81 → q2 q54 |
| JOINPRED / FN(只有函数名或文本不同) | 20 / 3 | 20 / 3 | 21 / 3 | 21 / 3 | 抽查 q11、q15、q19、q45,都是名称差异(`decimal_divide` 和 `/`,`substring` 和 `substr`) |
| ERR | 0 | 0 | 1 | 1 | q84(符合 ANSI 语义，见 3.2) |

按原因归类(修复前 → 修复后):

| 原因 | 修复前影响的语句 | 修复后 |
|---|---|---|
| F1 统计不认识 `spark_*`(upper、算术、cast、sum) | q24a q24b(join 顺序),q34 q73 q46 q64 q74 q54(基数、分发、聚合阶段),q4 q47(CTE 分支顺序) | 全部和原生一致 |
| F2 check 的 NULL 不折叠 → 左外连接 | q1 q30 q32 q81 q92 q6 | 和原生一致 |
| F3 子查询被复制 | q6 q23a q23b q44 | 和原生一致 |
| Spark 的 INT 减法不升宽(良性，键两侧同为 INT) | q2 q59 | 保留 |
| Spark 把 `substr` 映射成 `substring`,而统计只认 `SUBSTRING`(`ExpressionStatisticCalculator:957`),原生的 `substr` 反而是 unknown,所以 Spark 这边的估算更准 | q8 q19 | 保留(良性;原生的 `substr` 是原生自己的统计缺口，不属于 Spark 改动) |
| ANSI 下整数 sum 变成 `spark_sum`,标量聚合选了两阶段 | q97(ANSI) | 保留(B6,代价可以忽略:只多一次单行 exchange) |
| q54 的 runtime filter 比原生多 2 个 | q54 | 保留(良性) |

原生方言的 103 份计划，修复前(`ut-before/native`)和修复后(`ut-after/native`)逐字节相同(`cmp` 没有发现任何差异)。完整输出:`plan-audit/ut-before-compare.txt`、`plan-audit/ut-after-compare.txt`。

### 3.2 SF1 实例(没有列统计，部署的是修复前的 FE)

| 类别 | LEGACY | ANSI | 语句 | 归因 |
|---|---|---|---|---|
| 外连接没有转成内连接(DIST/JOIN/RF) | 6 | 6 | q1 q30 q32 q81 q92 q6 | F2(`NULL_ARG_NO_FOLD`,769a1bf0b80 / 2507953ccfb) |
| 子查询重复(扫描和聚合变多,PART/AGG) | 4 | 4 | q6 q23a q23b q44 | F3(`SparkFunctionRewriter:1131` 复制了操作数,769a1bf0b80) |
| rollup 之前少了预聚合(AGG) | 2 | 2 | q67 q14a | B6/C3(`PushDownAggregateGroupingSetsRule:70` 不认 `spark_sum`) |
| `d_week_seq - 53` 的 join 键:原生是 `cast(INT as BIGINT) - 53`,Spark 是 INT 的 `spark_subtract`(JOIN/SCANPRED/RF) | 2 | 2 | q2 q59 | 不算缺陷:Spark 的 INT 运算本来就不升宽，键两侧同为 INT,runtime filter 反而多 2 个 |
| ANSI 扫描谓词里守卫被复制(SCANPRED) | 0 | 1 | q59 | B2(`SparkConjunctGrouping`) |
| 只有函数名不同(FN/JOINPRED) | 20 | 21 | — | 不影响计划 |
| ANSI 报错(ERR) | 0 | 1 | q84 | 符合语义:`coalesce(c_last_name,'') + ', '` 在 ANSI 下是 `DATATYPE_MISMATCH`,真 Spark 也这样报 |

`compare.py sf1` 的完整输出:`plan-audit/sf1-compare.txt`。

### 3.3 定向探针(SF1 实例,EXPLAIN)

| SQL(谓词部分) | 原生 | LEGACY | ANSI | 结论 |
|---|---|---|---|---|
| `s_store_sk = '5'` | `= 5` | `= 5` | `= 5` | 隐式 cast 已折叠成常量，没有损失 |
| `d_date = '2000-01-01'`、`between` | 字面量 | 字面量 | 字面量 | 没有损失 |
| `d_date_sk + 1 = 2451000` | `d_date_sk = 2450999` | `spark_add(d_date_sk,1,0) = 2451000` | `spark_add(...,1)` | B4 |
| `cast(d_date_id as int) = 5` | `CAST(... AS INT) = 5` | `spark_string_to_int(...) = 5` | `spark_string_to_int_ansi(...)` | 两边都不能裁剪，统计已修 |
| `cast(d_date_sk as bigint) = 5` | `d_date_sk = 5` | `spark_cast_integral(CAST(..)) = 5` | 同左 | F4 |
| `d_date = to_date(from_unixtime(946684800))` | `= '2000-01-01'` | `spark_string_to_date(spark_from_unixtime(..),0)` | — | C1 |
| `date_format(cast('2000-01-01' as date),'yyyyMMdd')` | `'20000101'` | `'20000101'` | — | 已折叠 |

## 4. 总表：改动点 × 影响的优化

A 类是已修的缺陷,B 类是有意付出的代价,C 类待人决定。

| # | 改动点(file:line,提交) | 影响的优化 | 方言/会话 | 带偏计划? | 证据 | 处理 |
|---|---|---|---|---|---|---|
| A1 = F1 | 各 `spark_*` 替换点(第 2 节);`ExpressionStatisticCalculator.visitCall:275` 按原生函数名分支 | 统计估算，以及依赖统计的 join 重排、基数、分发方式、聚合阶段 | Spark,LEGACY 与 ANSI | 是 | UT 中 q24a 的 join 顺序和原生不同(5.3 红);q34/q73/q19/q8/q64 的基数不同 | 已修 |
| A2 = F2 | `SparkFunctionNames.NULL_ARG_NO_FOLD:31` 把 `spark_decimal_check` 整个排除在 NULL 折叠之外 | `canEliminateNull`,外连接转内连接,以及因此带来的谓词下推和 runtime filter | Spark,两种模式(LEGACY 同样包了 check) | 是 | SF1:q1、q30、q32、q81、q92、q6 | 已修 |
| A3 = F3 | `SparkFunctionRewriter:1127-1133` 把操作数 `ctx.copyOf` 给 check | 子查询被规划两次 | Spark,两种模式 | 是 | SF1:q6、q23a、q23b、q44 多出扫描和聚合;UT q6 的 item 是 3 次,原生 2 次 | 已修 |
| A4 = F4 | `SparkFunctionRewriter:307-311`:整数源一律走 `spark_cast_integral` | 去掉列上的 cast、分区裁剪、zonemap、前缀索引 | Spark,两种模式 | 是(这几项全部失效) | 3.3;UT `SparkWideningCastPruningTest` 红 | 已修(只改放宽型) |
| A5 = F5 | `spark_upper/lower` 不在字典白名单里(V2 的 `DecodeCollector:127`,V1 的 `FunctionSet:835`) | 低基数字典改写 | Spark | 性能(计划形状不变) | UT `SparkLowCardinalityTest` 红 | 已修 |
| B1 | R6 `keepInConditionalBranch`(`SparkDialectHooks:513`、`ScalarOperatorsReuse:166-170`)与 `skipConditionalReuse`(`SparkRaisingFunctions:148`,769a1bf0b80) | 条件分支里的公共子表达式外提 | Spark ANSI(会话级);ANSI 视图(表达式级) | 不改形状，有少量重复计算 | UT:在 103 条里，只有 q40、q93 的 ANSI 比 LEGACY 少一组 common expressions。丢的都是 check 复制出来的 cast 和 `spark_subtract`,每行多算 1-4 个轻量表达式 | 有意代价。会话级规则也挡住了不会报错的候选，可以收窄，见 C4 |
| B2 | `SparkConjunctGrouping`(`PlanFragmentBuilder:292`,第 3、4 批与 5a) | 谓词顺序：守卫复制一份，再和会报错的合取项连成一个 AND | Spark ANSI,而且只在有会报错合取项的节点 | 否 | 103 条里只有 q59 ANSI 的 date_dim 扫描出现 `(d_month_seq >= 1224 AND d_month_seq <= 1235) AND spark_subtract(...,1) IS NOT NULL`;守卫的副本仍然下推，只在 7.3 万行的维表上多算一次比较 | 有意代价。join 的 ON 谓词(`otherJoinConjuncts`)不重组，见剩余风险 R4 |
| B3 | BE `keep_out_of_storage_pushdown`(`be/src/exprs/spark_dialect_hooks.h:233`,`olap_scan_prepare.cpp:276`,86116f0b415) | 会报错的合取项不进存储层下推(zonemap、bitmap、字典过滤、延迟物化) | Spark ANSI,而且只对 `may_raise_error()` 为真的合取项 | 只影响扫描期过滤 | SF1 ANSI 的 103 条里，扫描谓词带会报错函数的只有 q2、q59(优化器推导出来的 `spark_subtract(d_week_seq,..,1) IS NOT NULL`,都在 date_dim 上);TPC-DS 的其余过滤都是"列 op 常量",不受影响 | 有意代价。对 TPC-DS 几乎没有影响;用户写 `a + 1 > 10`、`cast(s as int) = 5` 这类 ANSI 列上表达式时，会失去 zonemap |
| B4 | `spark_add/subtract`(769a1bf0b80) | `ArithmeticCommutativeRule`、单调性改写、物化视图的 `EquationRewriter` | Spark | 是(谓词不再是"列 op 常量") | 3.3 | 有意代价:Spark 的整数运算会回绕(LEGACY)或报错(ANSI),对范围比较做移项会改变溢出边界上的结果,ANSI 下还会少报错。LEGACY 的等值比较在补码下移项等价，可以作为可选优化(C2) |
| B5 | 窄化型整数 cast 用 `spark_cast_integral` | 分区裁剪 | Spark | 是 | `SparkFunctionAlignmentTest:411-450`(已有说明:回绕没有单一的区间原像) | 有意代价 |
| B6 | `spark_sum/avg/collect_*/percentile_approx` | 物化视图 rollup、聚合下推、`RewriteSumByAssociativeRule`、`EliminateAggRule`、低基数聚合 | Spark(DECIMAL 的 sum/avg 在所有模式下都换) | q67、q14a 少了预聚合;能否命中原生定义的物化视图 | SF1 的 q67、q14a;代码 `AggregateFunctionRollupUtils:61-72` | 有意代价:`spark_sum` 的结果类型是 p+10,溢出后整组为 NULL;分组求和再求和，类型会升到 p+20,而外层 `spark_sum` 会忽略内层的 NULL(溢出)。直接沿用原生 rollup 不安全，见 C3 |
| B7 | 视图和物化视图固化 | 物化视图改写能否命中 | 任意会话 | — | 固化后的定义是带 `spark_*` 的 StarRocks SQL(`parseInternal`,`SqlParser.java` 中用 StarRocks 解析的路径)。Spark 会话发出的同形查询，函数相同，可以按等价匹配命中;原生会话的 `sum`,或原生定义的物化视图，和 `spark_sum` 不等价，不会命中 | 有意代价(语义不同)。本次的统计和字典修复按函数名生效，不看会话，固化下来的视图也能受益 |
| C1 | `spark_from_unixtime`、`spark_date_format`、`spark_to_date(s, fmt)` | 常量折叠、分区裁剪、日期谓词化简 | Spark | 是(常见的按天分区 ETL 写法) | 3.3 | 待人决定：是否在 FE 移植常量折叠(和 BE 一样用 java.time,时区取会话时区，先只做一参和默认格式)。不改的话，`dt = from_unixtime(...)` 这类分区过滤会全表扫描 |
| C2 | LEGACY 的 `spark_add/subtract` 等值比较移项 | 等值谓词能用上索引 | Spark LEGACY | 是 | 3.3 | 待人决定(只放开 EQ/NE 和 LEGACY,补码下等价) |
| C3 | `spark_sum` 的 grouping sets 下推和物化视图 rollup | q67、q14a 的预聚合 | Spark | 是 | 3.2 | 待人决定：要不要实现一个 Spark 感知的合并(内层输出中间状态，外层 merge,溢出状态要传下去)。真 Spark 自己也不做这个预聚合 |
| C4 | `skipConditionalReuse` 是会话级的 | 不报错的候选在条件分支里也不外提 | Spark ANSI | 轻微 | B1 | 待人决定：改成只看表达式的 `keepInConditionalBranch`。要先确认原生函数在 Spark ANSI 会话下都不会报错 |
| C5 | `spark_split_part` 不在字典白名单里 | 低基数字典 | Spark | 轻微 | 代码 | 待人决定：要先确认 Spark `split_part` 的报错语义(index 0 会报错的话就不能放进白名单) |
| C6 | `EXPLAIN COSTS` 在 Spark 会话下静默降级成原生计划 | EXPLAIN 的可信度 | Spark | 输出误导 | 1.2 | 待人决定：在 Spark 语法里加 `COSTS` 作为别名，或者让 EXPLAIN 在降级时报错。需要改 `fe-grammar-spark`,本次没改 |

## 5. 修复

### 5.1 改动文件

| 文件 | 类型 | 内容 |
|---|---|---|
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/plan/SparkStatisticsEquivalents.java` | 新增(Spark) | 统计等价表，每一类都写了放开的理由 |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDialectHooks.java` | Spark | 新增钩子 `statisticsEquivalent(CallOperator)`、`isLowCardinalityStringFunction(String)` |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkConstantFolding.java` | Spark | `foldDecimalCheck`:check 的左或右操作数是 NULL 常量时折叠成 NULL |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionRewriter.java` | Spark | 操作数含子查询时改走 `spark_decimal_<op>`;放宽型整数 cast 保留原生 CAST |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionNames.java` | Spark | 新增 `DICT_OPTIMIZE` |
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/statistics/ExpressionStatisticCalculator.java` | 原生，加 4 行钩子 | `visitCall` 开头查 Spark 等价表 |
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/tree/lowcardinality/DecodeCollector.java` | 原生，改 1 处条件 | V2 白名单加上钩子 |
| `fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java` | 原生，改 1 处条件 | V1 的 `couldApplyDictOptimize` 加上 `SparkFunctionNames.DICT_OPTIMIZE` |
| `fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/ScalarOperatorEvaluator.java` | 原生，只改注释 | 补上已有钩子的说明 |
| 测试(新增 5 个类，都在 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/`) | 新增 | `SparkStatisticsEquivalentsTest`(8 个用例)、`SparkTPCDSPlanTest`(q24a/q1/q6)、`SparkDecimalCheckNullFoldTest`(2)、`SparkWideningCastPruningTest`(3)、`SparkLowCardinalityTest`(V1/V2) |

已有的测试一个都没改。原生文件一共增加 9 行代码(不含注释和 import),逻辑都在 Spark 包里，符合 5a 的隔离原则。

### 5.2 每一条放开的理由

- **F1 统计等价**(`SparkStatisticsEquivalents`):只用来估算，不用来求值。upper/lower 是值到值的确定性映射，输出 NDV 不超过输入，行数和 NULL 比例不变;`spark_lower` 映射到原生 `lower`,原生本来就没有特判，所以结果仍是 unknown,和原生一致。算术、DECIMAL、round、abs、负号：不溢出的行和原生值相同;eval_mode 只决定溢出的行怎么处理，估算的值域是边界，溢出行在两种方言下都落在边界之外。check:值就是第一个参数。各种 Spark cast:等价于对第一个参数做 CAST(原生方言对同一个转换就是这样估算的)。数学函数：只有 NaN/Inf 的处理不同，不影响值域。`spark_sum/avg`:不溢出的组就是原生的 sum/avg。没有列入表的函数保持 unknown,而它们的原生版本在统计里大多也没有特判。
- **F2 check 的 NULL 折叠**:BE 遇到操作数为 NULL 的行直接跳过，任何模式都不报错，结果是 NULL(`be/src/exprs/spark_math_functions.cpp:1803-1806,1844-1847`)。只有"值为 NULL、两个操作数都非 NULL"(溢出或除数为 0)这种情况才需要保留调用，这个限制仍然保留(`SparkDecimalCheckNullFoldTest.testNullValueWithOperandsStaysACall`)。
- **F3 含子查询时改用 spark_decimal_<op>**:不需要调整的 `+ - *`,精确结果正好就是 Spark 的结果类型，HALF_UP 舍入不改变数值，超出范围时同样得到 NULL 或报错;操作数只求值一次。
- **F4 放宽型整数 cast**:源宽度不超过目标宽度时，任何模式下都不会溢出，和原生 CAST 完全等价;窄化型不变。
- **F5 字典**:BE 用同一个 `spark_upper/lower` 对字典值逐个求值，函数确定、不报错，所以结果和逐行计算一样。会报错的转换(ANSI cast)不放进白名单：字典里可能有任何留下来的行都不含的值，对它求值会报出 Spark 本来不会报的错。

### 5.3 先红、后绿、撤改即失败(原文摘录)

红(修复前，有测试、没有实现;摘要在 `plan-audit/logs/red1.txt`、`red2.txt`(容器内完整日志 `/tmp/red1.log` 等)):

```
SparkTPCDSPlanTest.testQ24aJoinOrderIsTheNativeOne:154 legacy join order ==> expected:
 <[c_birth_country = upper AND ca_zip = s_zip, sr_item_sk = ss_item_sk AND sr_ticket_number = ss_ticket_number,
   i_item_sk = ss_item_sk, c_customer_sk = ss_customer_sk, s_store_sk = ss_store_sk]>
 but was: <[i_item_sk = ss_item_sk, sr_item_sk = ss_item_sk AND sr_ticket_number = ss_ticket_number,
   c_customer_sk = ss_customer_sk AND ca_zip = s_zip, s_store_sk = ss_store_sk, c_birth_country = upper]>
SparkTPCDSPlanTest.testQ1CorrelatedDecimalComparisonBecomesInnerJoin:167 legacy   (plan 含 LEFT OUTER JOIN)
SparkTPCDSPlanTest.testQ6DecimalMultiplyBySubqueryPlansTheSubqueryOnce:182 legacy ==> expected: <2> but was: <3>
SparkStatisticsEquivalentsTest.testUpperLower:88 spark_upper(1: s) must not be unknown ==> expected: <false> but was: <true>
SparkStatisticsEquivalentsTest.testIntegralArithmeticWithEvalMode:104 spark_add(2: b, 3: o, 0) must not be unknown
SparkStatisticsEquivalentsTest.testRound / testDecimalArithmeticAndCheck / testCasts / testMath / testAggregates 同上
SparkDecimalCheckNullFoldTest.testNullOperandFoldsToNull:53 spark_decimal_check ==> expected: not <null>
SparkWideningCastPruningTest.testWideningCastKeepsPruningLegacy/Ansi:55
     PREDICATES: spark_cast_integral(CAST(1: p AS BIGINT), 0) = 5      (ANSI 为 ..., 1) = 5)
SparkLowCardinalityTest.testUpperLowerUseTheDictionary:71   (Spark 计划里没有 DictDefine/Decode)
Tests run: 13, Failures: 11 (red1/revert1);Tests run: 4, Failures: 3 (red2)
```

q24a 失败的计划(修复前):Spark 方言把 `c_birth_country = spark_upper(ca_country)` 放到最后，和其余所有表一起 join;原生方言在第一层就和 `ca_zip = s_zip` 一起 join。这就是生产 SF100 上 60-90 亿行多对多 join 的那个形状。

绿(修复后):

```
# green1(F1-F3 的 3 个类):Tests run: 12, Failures: 0  (SparkTPCDSPlanTest 2、SparkStatisticsEquivalentsTest 8、SparkDecimalCheckNullFoldTest 2)
# green-full(F1-F4,连同大范围回归)
Tests run: 5109, Failures: 1, Errors: 0, Skipped: 3
  唯一的失败是 SparkLowCardinalityTest(当时 F5 只做了 V2 的 DecodeCollector,单测走的是 V1 路径,
  PlanTestNoneDBBase:92 设了 low_cardinality_optimize_v2=false),于是补上 V1 的 FunctionSet.couldApplyDictOptimize
  其中:TPCDS1TTest 106/0、TPCDSPlanTest 105/0、TPCHPlanTest 34/0、HiveTPCHPlanTest 22/0、DistributedEnvTPCDSPlanTest 1/0、
        ExpressionStatisticsCalculatorTest 43/0、SparkTPCDSPlanTest 3/0、SparkStatisticsEquivalentsTest 8/0
# green2(加上 F5 的 V1;Spark 全部测试 + LowCardinality* + FunctionSet* + 计划导出)
Tests run: 760, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

撤改即失败(`toggle-fixes.py off`,修复撤掉、测试保留):

```
# revert2:toggle-fixes.py off(F1-F5 全部撤掉,FunctionSet 的 V1 字典也撤掉),跑 5 个新增类
SparkTPCDSPlanTest                 Tests run: 3, Failures: 3   (q24a join 顺序、q1 LEFT OUTER JOIN、q6 item 扫描 3 次)
SparkStatisticsEquivalentsTest     Tests run: 8, Failures: 7   (只有 testUnlistedSparkFunctionStaysUnknown 通过，它本来就是守卫)
SparkLowCardinalityTest            Tests run: 2, Failures: 2   (V1、V2)
SparkWideningCastPruningTest       Tests run: 3, Failures: 2   (testNarrowingCastKeepsTheSparkCast 通过，它是守卫)
SparkDecimalCheckNullFoldTest      Tests run: 2, Failures: 1   (testNullValueWithOperandsStaysACall 通过，它是守卫)
Tests run: 18, Failures: 15
# 随后 toggle-fixes.py on 恢复;grep -rn REVERTED fe/fe-core/src/main/java 为空
```

每个修复各自撤掉时对应的失败(revert1 撤 F1-F3,red2 撤 F4、F5 的 V2):F1 → `SparkStatisticsEquivalentsTest` 7 个用例和 q24a;F2 → `SparkDecimalCheckNullFoldTest.testNullOperandFoldsToNull` 和 q1;F3 → q6(`expected: <2> but was: <3>`);F4 → `SparkWideningCastPruningTest` 的 LEGACY 和 ANSI 用例;F5 → `SparkLowCardinalityTest`。

## 6. 原生方言零影响

### 6.1 本次新增的钩子

| 钩子 | 判定 | 原生为什么不进入 |
|---|---|---|
| `SparkDialectHooks.statisticsEquivalent`(`ExpressionStatisticCalculator.visitCall`) | 函数名有 `spark_` 前缀(忽略大小写)，并且在等价表里 | 原生解析器、原生改写和原生内置函数都不会产生 `spark_` 开头的名字;代价是每次估算多做一次前缀比较(只在计划阶段) |
| `SparkConstantFolding.foldDecimalCheck` | 函数名是 `spark_decimal_check/div_check` | 同上 |
| `SparkDialectHooks.isLowCardinalityStringFunction`、`SparkFunctionNames.DICT_OPTIMIZE` | 函数名是 `spark_upper/lower` | 同上 |
| `SparkFunctionRewriter` 中的两处 | 只在 Spark 分析器的改写里执行 | 原生分析器不调用它 |

例外:`spark_*` 是全局注册的内置函数，原生会话里也可以显式调用，比如 `select spark_upper(x)`。这种情况下也会用上等价统计和字典，结果更准，语义不变。

### 6.2 已有钩子逐个核对判定条件(19dcb0cfb24..HEAD,非 Spark 包里的调用点)

| 调用点 | 判定 | 只看 `sql_dialect`? | 视图、物化视图刷新、session 变量的路径 |
|---|---|---|---|
| `SqlParser.parse:` `sql_dialect == spark` → `SparkDialect` | 会话 | 是 | 引擎自己写的 SQL(物化视图定义、内部 INSERT、SPM、`ConnectorView`、`DictionaryMgr`、`MVRefreshProcessor` 等)都改成了 `parseInternal`,Spark 会话下也用 StarRocks 解析器解析(`SqlParser.parseInternal`),原生和 Trino 会话的行为和基线完全一样。`HiveView.rollback` 以前会把会话的 `sql_dialect` 改成 `starrocks`,现在改用 `parseOneWithStarRocksDialect`,不再修改会话(原来的写法会把方言永久改掉，这次是顺带修好的) |
| `ExpressionAnalyzer`:`isSparkExpr`、`isSparkCollectionElement`、`getDialectContext() != null`、`node.isSparkDialect()`、`SparkSemantics.of(node) != null` | 表达式上的 dialect context | 否(看表达式) | 原生解析器从不设置 dialect context;Spark 视图在原生会话里展开时，节点带着当初的 Spark 语义快照，这是设计如此(review R6)。`SparkDialectHooksGateTest` 已经覆盖 |
| `ScalarOperatorsReuse.allowThrowException` → `skipConditionalReuse` | 会话：方言是 spark **并且** ANSI | 还看 ANSI | Spark ANSI 会话里，内部 StarRocks SQL(比如物化视图刷新)的条件 CSE 也会被关掉。语义没问题，但有少量代价，见 C4 |
| `keepInConditionalBranch`、`groupRaisingConjuncts`(`SparkRaisingFunctions.containsRaisingFunction`) | 表达式：有会报错的 `spark_*` 函数，或 ANSI eval_mode,或 `sparkArrayAccess != 0` | 否 | 原生表达式永远不满足;原生计划每个节点要走一遍合取项(5a 已经量过) |
| `ScalarOperatorEvaluator` → `SparkConstantFolding.fold`、`SparkConstantFunctions` | 函数名 | 否 | 同 6.1 |
| `FunctionSet.isNotAlwaysNullResultWithNullParamFunctions` → `NULL_ARG_NO_FOLD` | 函数名 | 否 | 同上 |
| `DecimalV3FunctionAnalyzer` → `SparkDecimalFunctions.*` | `fnName.startsWith("spark_")` 等函数名判断(`audit-b5a-hooks.md` 3.3 已经核对) | 否 | 同上 |
| `FunctionAnalyzer` → `SparkFunctionResolution.isCollect/rectify*`、`SparkTypeNames`(`node.isSparkDialect()`) | 函数名 / dialect context | 否 | 同上 |
| `SplitTwoPhaseAggRule:145`、`SplitAggregateRule`、`RewriteMultiDistinctRule`、`MultiDistinctByCTERewriter` → `SparkAggregates` | 函数名 `spark_sum/avg/percentile_approx` | 否 | 同上 |
| `PlanValidator` → `SparkDistinctAggChecker`、`TypeChecker` → `SparkPercentileApproxChecks` | 函数名 | 否 | 同上 |
| `MetadataMgr`/`Analyzer`/`InsertAnalyzer`/`PlannerMetaLocker` → `SparkCaseInsensitiveNames` | `statement.getParsedDialect() == SPARK` 并且大小写不敏感(`SparkCaseInsensitiveNames.bind:97`) | 否(看语句) | 内部 SQL 是 StarRocks 解析的，不进入 |
| `QueryAnalyzer` → `SparkTemporalClause.isSparkPeriod` | 会话方言 + 关系上有 query period | 是 | 只在 Spark 会话、而且有时间旅行子句时进入 |
| `SelectAnalyzer` → `SparkOutputNaming.selectItemName` | `ArithmeticExpr.getDialectRewrite() != null` / `SlotRef.getSparkFallback() != null` | 否 | 原生不设置这两个属性 |
| `SetExecutor`/`SetStmtAnalyzer` → `SparkSetStmt`、`SparkConfMapper.normalizeSetValue` | 语句类型 / 变量名以 `spark_` 开头 | 否 | 原生 `SET` 不进入 |
| `ExprToThrift`/`ScalarOperatorToExpr`/`CollectionElementOperator` | `sparkArrayAccess != 0` | 否 | 原生永远是 0 |
| BE `keep_out_of_storage_pushdown`、`ConditionalGate` | `may_raise_error()`(只认 Spark 函数名和 ANSI 字面量) | 否 | 原生永远为假(`spark_dialect_hooks.h` 的注释和 5a 的 451 条 BE UT) |

### 6.3 回放证据

- 本次修复：原生会话下 103 条 TPC-DS(spark-sql-perf 文本，1T mock 统计)的计划，修复前后逐字节相同(3.1)。原生的计划回放和断言测试在修复后全部通过:`TPCDS1TTest`、`TPCDSPlanTest`、`TPCHPlanTest`、`HiveTPCHPlanTest`、`DistributedEnvTPCDSPlanTest`,以及 `sql/plan`、`sql/optimizer/rule`、`sql/optimizer/rewrite`、`sql/optimizer/statistics` 下的全部测试(第 7 节，共 5109 个用例;唯一的失败是本次新增、后来补齐的 Spark 字典用例)。
- 整个对齐改动(相对 `19dcb0cfb24`):WP7 FE 全量两侧对比，分支独有的失败只有 1 个(`IcebergPartitionUtilsTest`,两侧单跑都失败，属于环境问题);test/sql 分支独有的失败为 0(`progress-b5b.md:2334-2336`)。我也试过在 `sr-port41-ut-base`(`/tmp/b3-baseline`,`19dcb0cfb24`)上导出基线的原生计划，但那个容器的 m2 缺 `netty-bom` 等 import POM,离线解析失败(`/tmp/baseline-dump.log`,容器内)。临时文件已经清掉，基线树保持干净(`git status` 为空)。

## 7. 测试命令与结果

在容器 `sr-port41-ut` 里跑(容器自己的 `~/.m2` 没有 `fe-*` 4.1 的制品，所以用 `-am` 让反应堆构建上游模块，不 install,也不污染共享的 m2):

```bash
docker exec sr-port41-ut bash -c "cd /workspace/fe && mvn -o -pl fe-core -am test -Dcheckstyle.skip -Djacoco.skip=true \
  -Dfe_ut_parallel=12 -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='**/connector/parser/spark/**/*Test,**/sql/optimizer/statistics/**/*Test,**/sql/plan/*Test,**/sql/optimizer/rule/**/*Test,**/sql/optimizer/rewrite/**/*Test'"
docker exec sr-port41-ut chown -R 1026:1026 /workspace/fe /workspace/handbook
```

修复后的结果见 5.3 的"绿"。大范围回归(第一条命令)在 F5 补齐 V1 之前跑过一次:5109 个用例只失败 1 个，就是当时还没补齐的 `SparkLowCardinalityTest`;补齐后，Spark 相关的子集(760 个)全部通过。F5 的 V1 改动只给 `FunctionSet` 的 `couldApplyDictOptimize` 加了 `spark_upper/lower` 两个名字，原生函数不受影响。

注意：最后一次"撤改即失败"是在撤掉修复的状态下编译的，所以容器里 `target/classes` 现在是撤改后的字节码。源码已经恢复(`toggle-fixes.py on`,`grep -rn REVERTED fe/` 为空),实施者编译时会重新编译这些类。

## 8. 剩余风险

- R1:统计等价只覆盖第 2 节列出的函数。新增的 `spark_*` 替换要同步更新 `SparkStatisticsEquivalents`,否则又会回到 unknown。建议把"新增 spark_* 时检查等价表"写进施工清单。
- R2:`spark_upper` 和原生 `upper` 的大小写映射有个别字符不同(ICU 和 `lower_upper_support_utf8`),统计估算看不出这个差别;字典改写用的是同一个 BE 函数，没有差别。
- R3:`ceil/floor(整数)` 改写成 `coalesce(cast(x as bigint))` 后，统计是 unknown(`coalesce` 在统计里没有特判，原生也一样);目前只是 ceil/floor 用在 join 键上时会受影响，没有处理。
- R4:`SparkConjunctGrouping` 不重组 join 的 ON 谓词(`otherJoinConjuncts`),也不重组带 runtime filter 的 nested loop join(`SparkConjunctGrouping.hasRuntimeFilterOnConjuncts`)。这是 5a 已经知道的语义缺口，和计划质量无关，这里只记一笔。
- R5:F3 让"含子查询的 DECIMAL `+ - *`"改走 256 位的 `spark_decimal_<op>`,每行比原生加 check 慢，但每个子查询只算一次，总体是赚的。
- R6:SF1 的 `_statistics_` 副本坏了(1.3),部署后没法在 SF1 上直接证明 join 顺序，只能依靠 UT 的 1T mock。
- R7:C1-C6 没有改。尤其 C1(`from_unixtime` 不折叠)在按天分区的 ETL 里很常见，建议优先拍板。

## 9. 给实施者：编译、测试、部署后验证

1. 编译和测试:第 7 节的命令。另外跑 `mvn -o -pl fe-core checkstyle:check`(本次只用 `-Dcheckstyle.skip` 跑过单测，import 顺序是照现有风格手工排的，没有跑过 checkstyle)。
2. 撤改即失败:`python3 drafts-p2/plan-audit/toggle-fixes.py off`,跑 `SparkStatisticsEquivalentsTest,SparkDecimalCheckNullFoldTest,SparkTPCDSPlanTest,SparkWideningCastPruningTest,SparkLowCardinalityTest`,应该全部变红;然后 `toggle-fixes.py on` 恢复。
3. 部署:只换 FE(本次 BE 没有改)。部署后先核对 FE jar 的 sha256,并确认进程启动时间晚于 jar 的修改时间。
4. 部署后在本机 SF1 上验证(只做 EXPLAIN):
   ```bash
   cd drafts-p2/plan-audit
   ./run-sf1-explain.sh sf1-after && python3 compare.py sf1-after | tail -25
   # 预期:q1 q30 q32 q81 q92 q6 不再有 LEFT OUTER JOIN;q6 q23a q23b q44 的扫描次数和原生一样
   M="mysql -h127.0.0.1 -P9030 -uroot tpcds_t"
   $M -e "set sql_dialect='spark'; explain select d_date_sk from date_dim where cast(d_date_sk as bigint) = 5" | grep PREDICATES
   # 预期:PREDICATES: 1: d_date_sk = 5
   ```
   q24a 的 join 顺序：先由人修好 `_statistics_` 的坏副本(tablet 10177),再对 24 张表执行 `ANALYZE FULL TABLE ... WITH SYNC MODE`,然后：
   ```bash
   Q=$(grep -v '^--' /home/app/workspaces/benchmark/spark_benchmark/spark-sql-perf/src/main/resources/tpcds_2_4/q24a.sql)
   for d in "set sql_dialect='StarRocks'; explain costs" "set sql_dialect='spark'; explain cost"; do
     $M -e "${d%%;*}; ${d#*; } $Q" | grep -E 'equal join conjunct|spark_upper-->'; done
   # 预期：两种方言的 equal join conjunct 顺序一致;spark_upper 的列统计不再是 UNKNOWN
   ```
5. 生产复测(由 TPC-DS 计时那条线负责):SF100 上 Spark 方言的 q24a/q24b 不再内存超限，耗时和原生同一量级。
