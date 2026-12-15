# 第 20 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目)

## N1 需求负责人：第 20 批第 1 步，用 gtest 证实 zonemap 的 NaN 问题(2026-12-15)
- 施工说明在 `batch20-zonemap-nan.md`,审计报告在 `audit-b20.md`。审计代理在 `be/test/storage/rowset/zone_map_index_test.cpp` 末尾加了 `ColumnZoneMapNaNTest` 的 4 个用例。be/src 一行没改，这一步只为证明缺陷确实存在。
- 请做(写 `progress-b20.md`,格式同前):
  1. 先 `sync` + `sync --check`。
  2. `cycle.sh be-ut "ColumnZoneMapNaNTest.*" b20red`:预期 4 个 FAILED。把每条失败的断言原文贴出来，尤其是实际算出的 min/max。如果编译失败，贴出错误原文后停下。
  3. `cycle.sh be-ut "ColumnZoneMapTest.*:ZoneMapIndexQualityJudgerTest.*" b20base`:原有的 zonemap 测试应全绿。
- 这一步不 build、不 deploy、不跑 test/sql。跑完就停，等我追加 N2。
- 部署默认放行，照旧;删容器/镜像/卷、改 compose 或集群配置、push、凭据相关仍要停下问。

## N2 需求负责人:N1 作废，等修复代码一起做
- 人已确认修法 A2(写入侧跳过 NaN)和 C(读取侧把 NaN 界当作不可裁剪，meta scan 回退)一起做，审计代理正在写修复代码。
- N1 那一步单独证实不做了:"修复前变红"改为写完修复后用 revert-be 撤改 S1、S2 来证明。在我追加 N3 之前，什么都不用做;尤其不要 sync,免得把写了一半的代码同步过去。
