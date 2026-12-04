# 二期之后的待办(需求负责人汇总,2026-11-19)

人原话:"按推荐，不push"(2026-11-19)。下面这些登记为后续项，二期不做。

| # | 项 | 来源 | 现状 |
|---|---|---|---|
| L1 | `timestamp_seconds` 遇到负数秒返回 NULL(Spark 返回实际时间) | 第 8 批 D6 | docs/en 已写进已知差异(`816c3ff363c`);test/sql 里过滤了 k=2 那一格 |
| L2 | 不支持 `bround`、带 scale 的 `ceil`/`floor`(报 UNRESOLVED_ROUTINE) | 第 8 批 D1 | 属于新增函数支持 |
| L3 | 原生 `visitCaseWhenExpr` 用转换前的 ELSE 类型求返回类型 | 第 8 批审计第 9 节 | 只影响 DECIMAL 存储宽度，没找到会改变类型族的例子 |
| L4 | `select distinct typeof(count(*))` 报错 | 第 7 批 D5 | docs/en 已写进已知差异 |
| L5 | ANSI 下 min/max 下推后，会对被 join 过滤掉的行提前求值 | 第 6 批 R-1 | backlog |
| L6 | avg 被除数的统计估算与原生 avg 不完全相同 | 第 6 批 R-8 | backlog |
| L7 | 准确性方案 B(TPC-DS 官方 SF1 答案集比对) | accuracy/plan-options.md | 方案 A 已在 run5 做完，DIFF 0 |
| L8 | 准确性方案 C(变形测试) | 同上 | 单独立项 |
| L9 | harness `ansi_an_53` 偶发 `Unknown error`;fe-ut wide-b 偶发 fork VM 退出 | 第 7、8 批 | 各只出现过一次，重跑通过 |
| L11 | FE 全量里不稳定的 `ProcProfileCollectorTest`、`StmtExecutorTest.testForwardExplicitTxnSelectOnFollower`(上游用例) | 全量回归(`regression-upgrade-b8.md`) | 单独跑通过 |
| L12 | 多节点滚动升级、FE checkpoint 后的镜像加载、多 BE 分布式执行 | 同上 | hpdev 单机覆盖不到，需要多节点环境 |
| L10 | docs/zh、docs/ja 没有同步 docs/en 的二期内容 | — | 工作树里另有他人未提交的 zh/ja 改动，我们没有动 |
