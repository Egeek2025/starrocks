# 第 6 批施工说明:DECIMAL sum/avg 按精度回到原生聚合(方案③)

需求负责人 2026-11-19。基线 HEAD `d13e8b7f9be`(hpdev 集群上部署的 c5fix 就是它)。

## 0 已定事项
- 人原话:"选3，相同情况的也同批做"(2026-11-18)。方案对比见 `sum-pushdown/options.md`;实测差距见同文件第 0 节。
- "相同情况"指：被 `spark_*` 挡住原生优化、并且可以证明在精度条件下与 Spark 逐位相同的聚合。本批覆盖:
  - DECIMAL `sum`;
  - DECIMAL `avg`;
  - 它们的 `try_` 形式、`DISTINCT` 形式和窗口形式。

  其他 `spark_*` 聚合不在本批:`collect_list`/`collect_set` 的语义不同;`percentile_approx` 的算法不同;整数 ANSI sum 少量行就可能溢出。
- 不改原生方言的行为。
- 原生优化器文件尽量 0 行改动;确有必要时只加钩子，并在审计报告里写明理由。

## 1 规则

### R1 DECIMAL sum,p ≤ 28
- **范围**:LEGACY、ANSI 两种模式，以及 `try_sum`、`sum(DISTINCT)`、窗口 `sum(...) over (...)`。
- **改写**:原生 `sum`,结果转成 Spark 类型 `DECIMAL(p+10, s)`。
- **末尾检查**:|结果| ≥ 10^(p+10−s) 时,LEGACY 和 TRY 返回 NULL,ANSI 报 `[NUMERIC_VALUE_OUT_OF_RANGE]`(错误类与现在的 DECIMAL `spark_sum` 溢出一致;文本可不同，见 audit-b6-sum P1)。
- **安全性**:单个分组少于 10^10 行时，两边都不会溢出，结果逐位相同。论证见 `sum-pushdown/options.md` 第 2 节③。
- **`typeof`**:不变，仍是 `decimal(p+10,s)`。

### R2 DECIMAL avg,p ≤ 28
- **范围**:同 R1,包括 `try_avg`、`avg(DISTINCT)` 和窗口形式。
- **要求**:由原生 `sum` 和 `count` 组合出与 Spark 完全相同的结果。结果类型是 `DECIMAL(min(p+4,38), min(s+4,38))`,舍入与现在的 `spark_avg` 逐位一致(它已经和两版 Spark 实测对齐过)。
- **空组或全是 NULL**:返回 NULL。
- **实现选择**:由审计代理决定，但必须证明和 `spark_avg` 逐位相同，单组少于 10^10 行这一前提除外。
- **舍入方式**:不得用"round 再 cast"这种两次舍入的写法(`rewriteAvg` 注释里写的坑)。
- **TRY / ANSI**:在 sum 越界时的行为同 R1。

### R3 不变的部分
- p > 28 的 DECIMAL sum/avg;
- ANSI/TRY 下的整数 sum;
- 浮点数的 sum/avg;
- 字符串参数的 sum/avg(`ansiStringAggregateArgument`)。

以上全部保持现状(仍走 `spark_sum`/`spark_avg` 或原生)。

### R4 视图与物化视图
- 已建视图存的是 `spark_sum`/`spark_avg`,保持原样;新建视图存新形式。两条路径结果相同，不需要迁移(audit-b6-sum P5)。
- 已建的物化视图保持原定义。
- 新建的物化视图可以用上原生的 rollup 改写，因为原生规则只认 `sum`。
- 在 test/sql 里各加一个用例：视图一个，物化视图建完后的查询一个。

### R5 文档
docs/en 的 Spark 方言一节写明以下几点:
- DECIMAL(p ≤ 28) 的 sum/avg 使用原生聚合，并只检查最终结果;
- 只有单个分组超过 10^10 行、正负数混合、中途溢出时，结果才可能和 Spark 不同;Spark 自己在这种情况下也会随分区方式变化;
- p > 28 的列行为不变。

## 2 期望值
见 `sum-pushdown/spark-expected.md`。
- Spark 4.2.0 已实测;Spark 3.5.2 和 avg 进位的例子正在补测。
- 测试断言里写的值都要来自这份文件，或来自新的实测(附命令和原始输出)。

## 3 测试(先写，撤改后必须变红)
- **FE 计划**:
  - q4、q11、q59(spark-sql-perf 文本)的 Spark 方言计划里，聚合下推到 join 之下，与原生同形，加进 `SparkTPCDSPlanTest`;
  - q24a、q24b 的断言保持;
  - 一个 rollup 物化视图被 Spark 方言查询命中的计划测试。
- **FE 类型**:
  - p = 28 走原生、p = 29 仍走 `spark_sum`/`spark_avg`;
  - `typeof` 与第 2 节一致;
  - `try_`、`DISTINCT`、窗口三种形式。
- **test/sql**:新建 `test_spark_decimal_sum_avg`,把第 2 节的表在两种模式下跑一遍，加上视图、物化视图、空组、全 NULL 组。
- **harness**:用 `hpdev-scripts/hpd.sh harness` 跑四组全量(和 5b 一样),和 5b 的基线比，新增的不一致为 0。
- **撤改脚本**:`plan-audit/toggle-fixes-e.py`(格式同 `toggle-fixes-c.py`);`cycle.sh revert` 要加调用它。

## 4 分工与顺序
1. **审计代理**:写 R1–R5 的代码和第 3 节的全部测试，再写 `toggle-fixes-e.py`,并交付 `audit-b6-sum.md`(第 7 节是实施者清单)。审计代理不编译、不跑测试。
2. **实施者**(只能用固定入口，见 N71):
   1. `cycle.sh sync`;
   2. `cycle.sh revert "<类>"`,确认先红;
   3. `cycle.sh fe-ut` 跑绿，先跑本批的类，再跑大范围;
   4. `cycle.sh checkstyle`;
   5. `cycle.sh build e1fix`;
   6. 写"待部署确认";
   7. 部署后执行 `cycle.sh deploy e1fix`;
   8. `cycle.sh query` 单独跑 q4、q11、q59 的三种模式(SQL 在 `cycle/sql/sum/`,已关 advisor);
   9. `cycle.sh sql sql/test_spark_decimal_sum_avg`;
   10. `hpd.sh harness`;
   11. 需求负责人改 `tpcds/config.sh` 之后，执行 `run-all.sh all`(run4,只测 v0 和 v2);
   12. 拆分提交，不 push。
3. **需求负责人**:按 CHANNEL 审查，写 `review-b6-r<k>.md`。

## 5 验收
- 第 3 节的测试全部先红后绿;
- harness 新增的不一致为 0;
- test/sql 通过;
- run4 中 Spark 两种模式对真 Spark 的不一致为 0;
- q4、q11、q59 的 Spark 方言耗时与原生同一量级(都用同一份 spark-sql-perf 文本、关 advisor,目标是 ≤ 原生的 1.3 倍);
- 原生门禁 v2/v0 ≤ 1.02。

## 6 执行期决定(2026-11-19,审计报告 audit-b6-sum 第 7 节)
- P1 接受;R1 原文的 `[ARITHMETIC_OVERFLOW]` 是笔误，已更正。
- P2:`DISTINCT` 形式保留 `spark_sum`/`spark_avg`(否则 `SparkDistinctAggChecker` 会漏检，可能返回重复值)。
- P3:Spark 视图里钉住返回类型的函数重新分析时会丢类型，这是既有缺陷，登记到 phase2-later。
- P4:ANSI/TRY 下，参数含可能报错的 Spark 函数时不改写(否则下推后会先于 join 过滤求值，多报错);LEGACY 不受影响。min/max 的同类既有问题记入 backlog。
- P5:R4 已更正。
- P6:`cycle/sql/sum/q{4,11,59}-explain.sql` 已补。
- P7(第 2 版):在 P4 守卫里豁免"可以证明不会报错"的形状。`+ - *` 要求结果类型不需要截断(没有精度损失调整);`/` 还要求除数是非零常量。需要截断的形状照旧守卫。`SparkRaisingFunctions` 的全局判定不改。
- P8:任何模式都会报错的函数，在 LEGACY 下也照旧守卫(N 条答复里"LEGACY 不用守卫"那句不准确，以此为准)。
- P9(8.6 发现，2026-11-19):Spark 方言里 `typeof(<聚合>)` 不带 GROUP BY 时，每个输入行输出一行(Spark 只输出 1 行),`typeof(count(*))` 也这样，是第 1 批 typeof 留下的既有缺陷。本批只改用例的写法(子查询),缺陷登记到 phase2-later,交人决定什么时候修。
- P10(8.6 发现，2026-11-19):Spark 语法不支持 `CREATE MATERIALIZED VIEW`,Spark 会话里的这条语句会整条降级给 StarRocks 解析，建出来的是原生 MV。这一点和 docs/en 第 88 行"物化视图冻结 ANSI 设置"的说法、以及 5b 验收清单 B7 的结论都不符，是既有缺陷(audit-b6-sum R-11)。本批只把用例的现状钉住，交人决定。
