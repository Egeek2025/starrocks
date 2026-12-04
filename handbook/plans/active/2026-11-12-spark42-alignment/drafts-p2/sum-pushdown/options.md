# spark_sum 与原生聚合优化：方案对比(讨论稿)

需求负责人 2026-11-18。状态：人已选方案③(原话"选3",2026-11-18),剩余决策见 decisions.md。

## 0 实测(hpdev SF100,v2 = d13e8b7f9be,同一份 spark-sql-perf SQL,关 plan advisor,各 2 次)
SQL 在 `cycle/sql/sum/`。

| 语句 | 原生 | 原生 + 关聚合下推(`cbo_push_down_aggregate_mode=-1`) | Spark LEGACY |
|---|---|---|---|
| q4 | 2.39s(首次 6.8s 冷) | 5.64 / 5.91s | 6.18 / 6.56s |
| q11 | 1.93s | 2.96 / 2.95s | 3.56 / 3.38s |
| q59 | 1.74 / 1.65s | 3.83 / 3.88s | 5.38 / 5.40s |

结论:Spark 与原生的差距大部分来自聚合下推(q4 约 3.5s/4.0s、q59 约 2.2s/3.7s、q11 约 1.0s/1.5s),其余来自 `spark_sum` 本身较重(VARBINARY 中间状态、逐行检查，以及物化视图 rollup、`RewriteSumByAssociativeRule` 等原生规则都不认它)。

## 1 现状
`SparkFunctionRewriter.rewriteSum`:DECIMAL 的 sum 在所有模式都改写为 `spark_sum`(结果 `DECIMAL(min(p+10,38), s)`,每行检查是否装得下，溢出后 LEGACY 为 NULL、ANSI 报 `ARITHMETIC_OVERFLOW`);整数 sum 只在 ANSI/TRY 下改写。原生优化器的 sum 相关规则都只认 `FunctionSet.SUM`。

## 2 方案

### ① 状态合并下推(语义完全一致)
- 让聚合下推规则认 `spark_sum`:下层输出它的中间状态，上层合并状态，溢出标志一路带上，结果类型不变。
- 改动：原生的 `PushDownAggregateCollector`/`PushDownAggregateRewriter` 给 `spark_sum` 开特例;恢复内部的 state/merge 组合子(E8 去掉了);BE 侧确认通用的 agg_state 合并对 `spark_sum` 可用。
- 收益：只覆盖聚合下推这一项(预计 q59 约 2.5–3s,仍高于原生);rollup、结合律改写等其他规则仍要逐个接。
- 代价：改原生优化器规则，中等工作量，评审面大。

### ② 一律改回原生 sum + 末尾检查(原 C3)
- DECIMAL sum 改写成原生 `sum`,外面按 `p+10` 位检查一次(LEGACY 置 NULL、ANSI 报错),再转成 Spark 的结果类型。
- 收益：所有原生规则自动生效，聚合本身也变轻;预计接近原生(q59 约 1.7s)。
- 语义差异：正负混合、中途溢出但最终装得下时,Spark 为 NULL 或报错，这里返回数值;p+10 > 38(p > 28)时，原生的 38 位上限和 Spark 的检查点不同，少量行就可能出现差异。

### ③ 按精度分流(推荐)
- **p ≤ 28**(p+10 ≤ 38):用②;**p > 28**:保留 `spark_sum`。
- 为什么 p ≤ 28 时安全：每个值 |x| < 10^(p−s),N 行的任意部分和都 < N·10^(p−s);要超过 `p+10` 位必须 N > 10^10。所以单个分组不超过 100 亿行时，两边都不会溢出，结果逐位相同;只有单组超过 100 亿行、正负混合、中途溢出时才可能不同，而 Spark 自己在这种情况下的结果也随分区方式变化(部分聚合按分区各自检查)。
- 收益：同②,覆盖常见的金额列(TPC-DS 全是 DECIMAL(7,2));p > 28 的列行为不变。
- 改动：只改 Spark 方言的 `rewriteSum`(以及配套的结果类型转换与末尾检查),不改原生优化器;测试覆盖 p = 28/29 的边界、空组 NULL、ANSI 溢出报错、DISTINCT、物化视图固化后的类型。
- 整数 ANSI sum 不适用(BIGINT 少量行即可溢出，原生会回绕),保持 `spark_sum`。
- `spark_avg` 可以用同样的思路(sum/count 后按 Spark 的 `DECIMAL(p+4, s+4)` 舍入)，但舍入规则要另外对齐，建议先只做 sum,avg 作为第二步。

## 3 倾向
③。语义差异只在单组超过 100 亿行时出现，收益覆盖所有原生 sum 规则，改动只在 Spark 方言文件里。①语义最严格，但只拿回一部分收益，还要改原生规则。

## 4 要你定
- 选哪个方案;
- 如果选③:是否接受"单组超过 100 亿行、正负混合、中途溢出"这一条边界写进文档;avg 是否同批做;
- 是否作为单独的需求立项(建议立项，编号段、验收和 TPC-DS 复跑都按需求流程走)。
