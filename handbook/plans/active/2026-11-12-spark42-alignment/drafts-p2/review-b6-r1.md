# 第 6 批正式审查 r1(需求负责人，2026-11-19)

**结论：通过。**

- 提交：`c8d9b00a6cc`([Enhancement])和 `6f1bbe86a86`([Doc]),都在 `d13e8b7f9be` 之后，未 push(ahead 76)。
- 部署：集群上是 e1fix,fe-core `808a50e86e1de2f4`、BE `683e8feaa8e37a44`。

## 1 范围
- `git diff --name-only d13e8b7f9be..HEAD` 只出现三类文件：
  - `connector/parser/spark/` 下的代码与测试;
  - `test/sql/test_spark_decimal_sum_avg`;
  - `docs/en/sql-reference/Spark_sql_dialect.md`。
- 原生优化器文件 0 行改动,BE 0 行改动。
- 没有夹带 docs/zh、docs/ja、`BE/`、handbook。工作树里 fe/ 和 test/ 已提交干净。
- 已提交的内容和部署的制品一致：部署前做过 `sync --check`,18 个文件一致，之后 fe/ 没有改动。

## 2 门禁证据(都由我核对过 hpdev 原始日志)
| 项 | 结果 |
|---|---|
| 先红(8.2 共六步) | 每一步变红的用例都和撤掉的项对得上(N5、N6/N7 更正、N11、N13 到 10:44 一条);撤改后恢复，sha 一致，REVERTED 为空 |
| 本批 12 个类 | 145 条，0 失败(`fe-ut-e1-green.log`) |
| 大范围 5 个包 | 5145 条，0 失败(`fe-ut-e1-wide.log`) |
| checkstyle | 0 violations |
| test/sql | `test_spark_decimal_sum_avg` 通过 |
| harness 四组 | `RESULT: PASS`,schema 检查 21 项通过、0 项失败 |
| 8.5 单独确认 | q4/q11/q59 的 AGGREGATE 个数与原生相同,`spark_sum` 为 0;耗时是原生的 0.98–1.29 倍 |
| TPC-DS run4 | DIFF 0;原生 v2/v0 = 0.9901;对真 Spark 不一致为 0(LEGACY 一致 93、容差内相等 10;ANSI 一致 92、容差内相等 10、q84 两边同样报错);Spark 方言总耗时是原生的 1.05 倍(run3 是 1.26 倍) |

## 3 我的抽测(hpdev e1fix,`cycle.sh query`,LEGACY 和 ANSI 两种模式)
- 第 2 节的分组表(sum、typeof、avg、try_sum、try_avg):两种模式逐值都和 `sum-pushdown/spark-expected.md` 一致(Spark 3.5.2 与 4.2.0 实测)。
- 舍入：avg(DECIMAL(1,0)) 的 (2,0,0) = 0.6667,(-2,0,0) = -0.6667,和 Spark 相同(HALF_UP)。
- 窗口 sum 的累加值正确。
- P4 守卫:`sum(ss_net_paid / ss_quantity)` 跨 join 聚合时，LEGACY 计划里是原生 sum,没有 `spark_sum`;ANSI 计划里保留 3 处 `spark_sum`,没有原生 sum。
- `sum(v / 0)`:LEGACY 返回 NULL;ANSI 报 `[DIVIDE_BY_ZERO]`,和 Spark 一致。

## 4 遗留(不阻断，交人决定)
- **P9**:`typeof(<聚合>)` 不带 GROUP BY 时，每个输入行输出一行，是第 1 批留下的既有缺陷。
- **P10 / R-11**:Spark 会话里的 `CREATE MATERIALIZED VIEW` 会整条降级给原生解析器。这与 docs/en 第 88 行的说法、5b 验收 B7 的结论都不符，是既有缺陷。
- **P3**:Spark 视图里钉住返回类型的函数，重新分析时会丢类型，是既有缺陷。
- **backlog**:
  - avg 被除数的统计估算与原生 avg 不完全相同(R-8);
  - ANSI 下 min/max 下推后，会提前对被 join 过滤掉的行求值(R-1)。
