# 第 17 批施工说明:harness 加强(视图回读、严格比较、边界值矩阵)

需求负责人 2026-12-15 写。基线 HEAD `fddfb951863`(第 16 批收尾之后),集群当前部署 b16fix2。本批只改测试工具，不改 FE/BE。

## 0 已定事项

- 人问"为什么这些问题之前没有暴露，是不是因为覆盖场景不够",需求负责人分析了原因并提议加强 harness,人定"好，第16批之后做"。
- 原因(详见第 16 批的讨论):
  1. harness 每个探针只比一条 SELECT 的直接结果，从不走"存定义再回读"(视图)的路径;
  2. 比较按值进行，±0.0 视为相等，也不比列类型;
  3. 探针按函数手写，边界值、常量与列的组合没有系统枚举。
- 本批只做工具和差异盘点，不修产品。新暴露的差异列成清单，由需求负责人分诊后排进后续批次。

## 1 要求

### 1.1 视图回读模式

`run.py` 新增选项(如 `--view-check`):对每个探针的 SR 侧，除了直接执行，再执行 `CREATE VIEW <临时名> AS <探针>`、
`SELECT * FROM <临时名>`、`DROP VIEW`,并与**直接执行的 SR 结果**比较值和列类型(列类型从 `DESCRIBE` 或 `typeof` 取，由
审计选)。不跑 Spark 侧(Spark 视图回读与直接查询一致，第 16 批已实测)。
- 不能建视图的探针(SET、DDL、非 SELECT、带 ORDER BY 的多行结果顺序等)要能识别并跳过，计数报告。
- 视图建在 harness 自己的库里，名字带前缀，结束时清理;中断后能自清理残留。
- 输出：一个按探针列出的差异清单(值不同、类型不同、建视图失败、回读失败四类),以及汇总。
- 版本：在 3.5、4.2 两个版本的会话里各跑一次;视图在一个版本建、在另一个版本读的组合本批不做。

### 1.2 严格比较

新增选项(如 `--strict`),在现有比较之上再加两项检查:
- DOUBLE/FLOAT 的 0.0 和 -0.0 视为不同(Spark 侧要能拿到符号：现有 Spark 结果是 Python 值还是文本，审计确认);
- 比较列类型：Spark 的 schema 与 SR 的列类型按映射表对照(int↔INT、bigint↔BIGINT、double↔DOUBLE、decimal(p,s)↔DECIMAL(p,s)、
  string↔VARCHAR/STRING、date↔DATE、timestamp↔DATETIME 等;映射表写进代码，差异列出)。
- 默认关闭;打开后的新差异不进 allowlist,单独出清单。

### 1.3 边界值矩阵探针

新增一个生成器(可参照 `probes/gen_matrix.py`),生成一组探针 `matrix_edges`:类型(TINYINT、SMALLINT、INT、BIGINT、
FLOAT、DOUBLE、DECIMAL(10,2)、DECIMAL(38,0)、STRING、DATE、TIMESTAMP、BOOLEAN)× 边界值(0、-0.0、NaN、±Infinity、
NULL、各类型最大最小值、空串)× 常量/列(列值来自 diff_t 或新加的小表;新加表要在 harness 的建表与装数里一起做)×
一组常用运算(一元负号、+、-、*、/、%、abs、cast 到 STRING、cast 到 DOUBLE、比较 =、<、least/greatest、coalesce)。
- 组合太多时按"每个类型 × 每个边界值 × 每种运算各一条，常量与列各一份"控制，总数控制在 2000 条以内，报告实际条数。
- 生成的探针写进 `probes/matrix_edges.sql`(生成器与结果都提交)。

## 2 运行与交付

- 审计代理写代码，**并在本机连集群直接运行**(本批没有 FE/BE 构建，不走 hpdev 的 cycle.sh):
  - 集群:`--sr-host 200.100.152.126 --sr-port 9030 --skip-load`(第 16 批需求负责人就是这样跑的;新加表时不能 skip-load,
    装数只动 harness 自己的库);
  - 1.1 对全部现有探针组跑 3.5、4.2;1.2 对全部组跑;1.3 生成后普通模式与 `--strict` 各跑一次。
  - 不改 allowlist;不改 FE/BE 代码;不改集群配置;只在 harness 自己的库里建删对象。
- 交付 `audit-b17.md`:改动说明、用法、三类运行的结果汇总，以及**新差异清单**(按根因归并，每类给代表探针、Spark 值、SR 值，
  并初判属于哪一类：真实缺陷 / 已知差异 / 工具误报)。
- 拆分提交建议：工具代码一个提交，生成的探针与运行证据一个提交。
