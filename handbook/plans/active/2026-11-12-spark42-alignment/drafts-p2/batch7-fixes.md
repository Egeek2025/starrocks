# 第 7 批施工说明：修复第 6 批发现的三个既有缺陷

需求负责人，2026-11-19。基线 HEAD 为 `6f1bbe86a86`;hpdev 集群上部署的是 e1fix,内容与该 HEAD 相同。

## 0 已定
- 人原话:"开第 7 批修"(对象是 `review-b6-r1.md` 第 4 节的 P9、P10、P3)。
- 期望值见 `b7/spark-expected.md`(两版 Spark 实测)。
- 原生方言的行为不能变;原生优化器、解析器文件的改动要尽量少，必须改时只加钩子，并写明理由。

## 1 范围
### R1(P9)`typeof(<聚合>)`
- 不带 GROUP BY 时，Spark 方言要和 Spark 一样只返回 1 行;空输入也返回 1 行。
- 带 GROUP BY 时每组 1 行，这一点保持不变。
- 先查清根因：是 typeof 的常量折叠把聚合吞掉了，导致聚合节点消失。修复后聚合节点不能消失。

### R2(P10)Spark 会话里的 `CREATE MATERIALIZED VIEW`
- 在 Spark 会话里建的物化视图，AS 后面的查询要按 Spark 方言(以及建视图那一刻的 ANSI 设置)分析和固化，与普通视图(5b 的冻结机制)一致。
- 刷新和查询改写时，都按固化后的语义执行。
- 物化视图本身的 DDL 选项(分区、分桶、刷新方式、properties)仍使用 StarRocks 语法。
- 实现方案由审计代理比较后提出。候选:(a) 在 Spark 语法里支持 `CREATE MATERIALIZED VIEW <StarRocks 选项> AS <Spark 查询>`;(b) 降级时只把 AS 后面的查询交回 Spark 解析器。写明选哪个、为什么，以及与 5b 视图冻结的关系。
- 如果要改变已经建好的物化视图的行为，或者需要迁移，就停下来列为待决定。
- docs/en 第 88 行按修复后的实际行为改写。

### R3(P3)视图里钉住的返回类型
- Spark 方言视图里钉住返回类型的函数(DECIMAL 除法 `spark_decimal_divide`、`spark_cast_integral` 等),重新分析时要保持 Spark 的类型和值。
- 现在不钉类型时会报 `wildcard decimal as argument type`(复现步骤见 `audit-b6-sum.md` 7.1 节 P3)。
- 把所有钉住返回类型的 `spark_*` 函数列成清单，逐个确认。

## 2 测试(先写，撤掉修复后必须变红)
- **FE**:
  - R1:几种不带 GROUP BY 的形状，计划里要有聚合节点、只有 1 行;
  - R2:在 Spark 会话里建物化视图，定义按 Spark 分析，固化后在 LEGACY/ANSI 两个会话里刷新，结果一致;
  - R3:视图在原生方言和 Spark 方言下重新分析，类型都不变。
- **test/sql**:新建 `test_spark_b7_fixes`,覆盖 `b7/spark-expected.md` 的全部条目，再加 `mv_b6` 那种 sum/avg 物化视图(avg 为 6 位小数)。
- 把 `test_spark_decimal_sum_avg` 里第 6 批钉住的现状改回 Spark 值:`mv_b6` 的 avg 改为 6 位;两条 typeof 改回直接套聚合的写法。
- 撤改脚本 `plan-audit/toggle-fixes-f.py`;`cycle.sh revert` 增加对应调用。

## 3 分工与顺序
与第 6 批相同：审计代理写代码和测试，交付 `audit-b7-fixes.md`(最后一节是实施者清单，只用固定入口)。实施者按清单依次执行：同步 → 先红 → 绿(本批测试类，再跑大范围)→ checkstyle → `build f1fix` → 待部署确认 → 部署 → test/sql → harness → 拆分提交，不 push。本批不涉及性能，不跑 TPC-DS;如果改动碰到计划或统计，再由我决定是否跑一次 run5。

## 4 验收
第 2 节的测试先红后绿;test/sql 和 harness 通过;原生方言没有任何测试变化;b7 期望值在 hpdev 上两种模式逐条一致。

## 5 执行期决定
- 2026-11-19 人原话:"本批一并修 BE"。新增 R4:BE 遇到返回类型是通配 DECIMAL(`decimal128(-1,-1)`)的函数时，必须报错而不是退出(复现见 `audit-b7-fixes.md` D0)。补一条 BE 测试(先红),一条 test/sql 回归用例在修复部署后执行。旧视图和物化视图里的钉类型函数，在 docs/en 里写明需要重建。
- 2026-11-19 16:3x:审计代理在修 8.3 的 4 条失败时，Opus 周额度用完(11-22 00:00 重置),中途停下。工作树里 `SparkFunctionRewriter.java` 是它这一轮刚开始改的文件，可能只改了一半，后续接手的人要先核对。
