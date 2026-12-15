# 第 21 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目)

## N1 需求负责人：第 21 批开工(2026-12-15,构建名 b21fix)
- 方案由人定:"稳定优先"、"先做1,2"。第 1 层只改 Spark 方言(浮点键先规范化,max/min 和数组函数按 NaN 最大);第 2 层是原生排序比较器(全序,NaN 最大)和 array_sort。原生的哈希、序列化、exchange 不动。施工说明见 `batch21-float-hash-group.md` 第 4、5 节，审计报告见 `audit-b21.md`。审计代理已经交了代码，还没编译过。
- 请按 `audit-b21.md` 第 10 节执行，写 `progress-b21.md`,格式同前，全部用中文。要点:
  1. 撤改项共 12 项(T1–T12),按 10.3 和 10.5 逐项撤改，每项都要变红，贴出失败用例。哪项撤改后仍是绿的，写出来，不要跳过。
  2. 10.8 的性能基线必须在部署 b21fix 之前量(集群上现在是 b20fix),10.11 部署后再复测一次。阈值 10%,超过就 STOP,贴出两次的中位数。
  3. FE wide 跑 `**/connector/parser/spark/*Test`、`**/sql/plan/*Test`、`**/sql/optimizer/*Test`;重点看 DistinctAggGuardTest,以及相关 IN 子查询去相关的用例。失败的逐条贴出，不要改。
  4. b18 的 R 已由审计手工改了两处(max 改为 NaN、array_max 第 3 行改为 NaN),直接回放，不要重录。
  5. harness 跑 b21_float_keys、b18_semantics、matrix_edges(3.5、4.2),差异贴出来，allowlist 由我来改。
- 停在拆分提交前。部署默认放行，照旧;删容器/镜像/卷、改 compose 或集群配置、push、凭据相关仍要停下来问。
