# 查询准确性补充评估：方案对比(讨论稿)

需求负责人 2026-11-18。状态：方案讨论，等人选方向;执行排在 TPC-DS run2 对比之后(hpdev 一次只跑一件)。

## 0 现状
已有三层：真 Spark 3.5.2/4.2.0 差分(TPC-DS SF100 103 条，两种 ANSI 模式)、`test/sql` 黄金结果、FE/BE 单测。
缺口:
- 结果正确性只有一个标准(Spark),SR 和 Spark 一起错时看不出来;
- 这两轮改的都是优化规则(统计等价、字典、常量折叠、split_part 报错),只靠 EXPLAIN 和单测验证，没有验证"规则开关前后结果不变";
- ANSI 报错的边界(验收清单 E1、E2)靠手写用例，覆盖面有限。

## 1 方案 A:改执行计划做差分(推荐先做)
- **做法**:对同一批 TPC-DS 查询，在 v2 上按"全开(基线)"和若干个"关掉一条规则"的变体各跑一遍，结果规范化后必须和基线一致(复用 `tpcds/05-run.py` 存结果、`07-report.py` 的比对和数值容差)。每个变体只在会话里 `set` 变量，不改 SR 代码。
- **变体(都是现有会话变量)**:

| 变体 | 会话变量 | 盯住的改动 |
|---|---|---|
| 无字典 | `cbo_enable_low_cardinality_optimize=false` | A5、C5-2(字典改写) |
| 不重排 join | `disable_join_reorder=true` | A1 影响的 join 顺序 |
| 无全局 runtime filter | `enable_global_runtime_filter=false` | join 改写后的过滤 |
| FE 不算常量 | `enable_constant_execute_in_fe=false` | 原生常量折叠;**Spark 侧的 `SparkConstantFolding`/`SparkDateTimeFolding` 不读这个变量**,关不掉 |
| 不下推聚合 | `cbo_push_down_aggregate_mode=-1` | 聚合下推(和 A3 标量子查询相邻) |

- **规模**:103 条 × 3 种模式(原生、LEGACY、ANSI)× 5 个变体 ≈ 1545 次;用时等 run2 出来按实际单条耗时估，预计数小时。可以先只跑 Spark 两种模式，或先挑 run2 里耗时短的查询。
- **能抓到**:优化规则把结果改错(本轮最担心的一类)。**抓不到**:所有计划下都错的语义问题。
- **成本**:一个变体循环脚本加报告的一张表，约半天;不改 SR。
- **要你定**:变体清单;FE 常量折叠这一格是否要给 Spark 折叠加一个开关(要改代码，属于范围外)。

## 2 方案 B:TPC-DS 官方 SF1 答案集比对
- **做法**:hpdev 的 tpcds-kit 里有官方答案集(`answer_sets/`,132 个 `.ans`,含 NULLS_FIRST/LAST 两种排序变体)。生成 SF1 数据(`03-data.sh` 支持 `SCALE=1`),用资格认证参数的查询跑原生和两种 Spark 模式，按 TPC 规则比(行序、舍入到答案集的精度)。
- **先要核对**:spark-sql-perf 的 `tpcds_2_4` 查询参数是否就是资格认证参数;不是的话用 `dsqgen -qualify` 重新生成，Spark 方言下的写法再核一遍。
- **能抓到**:和 Spark 一起错的情况;也给原生方言一个绝对基线。
- **成本**:约 1 天(生成 SF1、答案解析器、口径对齐)。答案集是固定宽度文本，解析要用真样本写测试。

## 3 方案 C:变形测试(TLP / NoREC)
- **做法**:随机生成以 Spark 方言改动过的函数为主的查询，用不需要标准答案的判据比:
  - TLP:`Q` = `Q WHERE p` ∪ `Q WHERE NOT p` ∪ `Q WHERE p IS NULL`;
  - NoREC:`SELECT count(*) WHERE p` = `SELECT sum(CASE WHEN p THEN 1 ELSE 0 END)`;
  - ANSI 专用：同一查询 ANSI 要么报错，要么结果等于 LEGACY(在不溢出的数据上)。
- **工具现状**:SQLancer 没有 StarRocks 实现，Doris 只是初步实现，项目已标为不再维护。可选：改它的 Doris 实现，或自己写一个小生成器只覆盖 `spark_*` 函数。倾向后者，范围可控。
- **难点**:E1、E2 这类已接受的边界会产生假阳性，判据里要排除;发现的问题要逐个分诊。
- **成本**:数天，适合单独立项，不放在二期收尾里。

## 4 倾向
先 A,再 B,C 单独立项。A 直接对准本轮改的规则，成本最低，复用现有脚本;B 补一个和 Spark 无关的绝对基线;C 收益最大但投入也最大，适合作为 phase2-later 的一个需求。
