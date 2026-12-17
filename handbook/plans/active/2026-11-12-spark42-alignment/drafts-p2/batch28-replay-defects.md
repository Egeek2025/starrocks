# 第 28 批施工说明：回放抓到的缺陷与函数参数检查

需求负责人 2026-12-17 写。人定"门禁前另立一批"(第 27 批审计回报后)。

## 1 范围(依据 `audit-b27.md` 2.5 节)

第 27 批已覆盖 R1、R2(Z8)、R7(Z12)、R11 的 SET 键部分(Z13)。本批做其余:
- R3 `some/any/bool_or`(含窗口形式)在全 NULL 组或空输入上应为 NULL(静默错值)。
- R4 整数 `CAST(... AS BINARY)`:3.5 按大端字节;4.2 ANSI 报错(静默错值/应报错却执行)。
- R5 BINARY 的 `lpad/rpad` 用 0x00 填充(静默错值)。
- R6 `contains(true, 'ru')`、`split('', '')`(静默错值)。
- R8 4.2 ANSI:`mod(7, 0)`、DECIMAL `div 0` 报错;UNION ALL 里 map/array 与字符串的隐式转换报 CAST_INVALID_INPUT。
- R9 `GROUPING SETS (())` 选非聚合列、`GROUPING SETS ((), ())` 的 HAVING/ORDER BY grouping 函数应报错。
- R10 `nt1.*, nt2.*` 配 `JOIN ... USING (k)` 的星号展开少了 USING 列(结果列数不同)。
- R11 的窗口部分:`first_value/last_value ... OVER w` 被改写成 any_value 后报 not supported。
- 约 60 条函数参数类型检查("应报错却执行",`audit-b27.md` 330 行起的清单，以回放 jsonl 为准逐条列全)。
- 日期时间函数缺口(`to_timestamp` 模式、`TIMESTAMP_SECONDS` 负值等):先列清单与分级，静默错值的修，其余列已知差异。

## 2 做法

按严重程度：静默错值 > 应报错却执行 > 报错类不同。每项先在本机 Spark 3.5.2/4.2.0 与集群实测，再修;只改 Spark 方言专属代码，
原生代码若必须动先报需求负责人。每个修复配先红的 FE 单测(BE 改动配 gtest)与撤改项(`toggle-fixes-b.py`,项名 B1…;cycle.sh
在合入时由需求负责人接)。test/sql 新用例 `test_spark_b28_replay_defects`,harness 探针 `b28_replay_defects.sql`。

## 3 工作方式(与第 27 批并行)

在独立 worktree `sr-worktrees/port41-b28`(分支 `feature/spark-sql-dialect-4.1-b28`)里改。该 worktree 的 HEAD 是一个
"第 27 批工作树快照"临时提交;本批改动保持未提交，需求负责人在第 27 批提交后把本批的 diff 移到 port41。不编译、不提交、
不碰 hpdev;集群只读(临时库除外，用完删);命令加 timeout;Spark 两版串行(driver.host/bindAddress=127.0.0.1);不用 run.py。

## 4 产出

`audit-b28.md`(写在 port41-b28 的计划目录):逐项实测、定性、修法、改动明细、实施者清单(构建名 b28fix,部署默认放行)、
拆分提交建议、需人定事项。报告与回报一律用中文。

## 5 追加 B0(2026-12-17,最高优先级)

文档代理在集群上跑 Spark 方言 `percentile_cont(pi() / 2) within group (order by id)`,BE 段错误退出(be.out:SIGSEGV in
`PercentileContDiscAggregateFunction::update`;需求负责人已重启 BE 恢复)。原生 FE 只要求百分比参数是常量，非字面量交给 BE 检查，
原生方言很可能也能触发。人定"只修 Spark 方言侧":Spark 方言 FE 先求值或折叠，越界按 Spark 报错，不把这类参数交给 BE;
原生 BE 不改，原生仍可触发的情形写进已知风险(文档也要写)。共享集群上不再跑可能触发崩溃的查询。

## 6 人定(2026-12-17,审计回报后)

- H0 原生方言 percentile 非字面量常量致 BE 崩溃：发布后另立原生修复(BE 防御 + 向上游提 issue);发布前写进已知风险。
- H1 USING 连接 `t.*` 少 USING 列、H2 4.2 ANSI 下 UNION 中 map/array 与字符串隐式转换不报错、H4 Spark 方言折叠不了的常量百分比报
  not supported:都写进已知差异。
- H3 日期模式按 LEGACY 解析(静默错值):进发布里程碑，单独一批(第 29 批);同时复核以往各批用本机 spark-sql 3.5 实测的日期相关期望
  (本机 3.5 的 spark-defaults.conf 设了 timeParserPolicy=LEGACY 与 storeAssignmentPolicy=LEGACY,audit-b28 已指出)。
- 全量门禁顺延为第 30 批。
