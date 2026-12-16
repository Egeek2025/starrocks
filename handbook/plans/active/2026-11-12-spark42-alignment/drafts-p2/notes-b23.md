# 第 23 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 23 批开工(2026-12-16,构建名 b23fix)
- 人定方案 B:视图保存 Spark 原文，回读时按 Spark 方言分析;另外并入报错列名、ROLLUP 丢改写、原生多 DISTINCT 缺陷、集合运算 ORDER BY(U1)。施工说明见 `batch23-views.md` 第 4、5 节，审计报告见 `audit-b23.md` 第 9 节。代码还没编译。
- 请按 `audit-b23.md` 第 10 节执行，写 `progress-b23.md`,格式同前，全部用中文。要点:
  1. 撤改项 U1–U8 逐项撤改，每项都要变红，贴出失败的用例;哪项撤改后仍是绿的，写出来。
  2. 本批会改变 Spark 视图的回读结果。现有 FE 测试或 test/sql 的 R(例如 `test_spark_b16_leftovers` 的 v16o)如果有变化，贴出差异后 STOP,不要自己重录或改断言。
  3. "重启 FE 后 Spark 视图仍按 Spark 方言读"的核对，用 `b23/restart-*.sql`。重启 FE 是常设放行的;删容器、改配置等仍要问。
  4. harness:`--view-check` 全组 3.5/4.2,以及 b18_semantics、errors 组，差异贴出来，allowlist 由我改。
- 停在拆分提交前。部署默认放行。

## N2 需求负责人：会话变量已确认
- 人已确认保留会话变量 `spark_allow_auto_generated_alias_for_view`(默认关),harness 建视图前打开它。照 N1 继续，不用改什么。
- 你记的基线 `acc7e6385fa` 比实际 HEAD `303a4c7de15` 早两个提交，差的只是 notes 文档，不影响代码;拆分提交时以实际 HEAD 为准。
