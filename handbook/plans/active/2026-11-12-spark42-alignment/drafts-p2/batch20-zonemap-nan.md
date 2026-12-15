# 第 20 批施工说明:zonemap 遇 NaN 算错页的最大/最小值(原生疑点，先证实)

需求负责人 2026-12-15 写。人原话:"按你的建议排"(第 20 批：先用 gtest 证实，再修)、"开始"。

## 1 疑点(第 19 批审计 audit-b19.md 附带发现，未验证)

`be/src/storage/rowset/zone_map_index.cpp` 约 259 行用 `std::minmax_element` 计算一页的 min/max。浮点列里有 NaN 时，
与 NaN 的比较全为 false,结果依赖 NaN 的位置，例如 [5, NaN, 1, 0] 可能得到 max=1。若页级、段级 zonemap 的 max 偏小，
普通谓词 `WHERE x > 2` 会把这页整页跳过，静默丢行(默认方言同样受影响)。上游未修。

## 2 本阶段(第 1 步：证实)

1. 读代码：页、段、tablet 三级 zonemap 的写入路径(min/max 怎样维护、merge、持久化),读取时谓词怎样用 zonemap 裁剪
   (`ZoneMapIndexReader`、`ColumnReader::zone_map_filter`、各谓词的 `zone_map_filter`/`zone_map_filter_impl`),
   以及有无对 NaN 的特殊处理。也看一下 bloom filter 索引、排序键前缀索引、短键索引对 NaN 是否有类似问题。
2. 写 gtest 证实或证伪:直接驱动 zonemap 的写入(ZoneMapIndexWriter 或页级 builder)灌入含 NaN 的 FLOAT/DOUBLE 列，
   覆盖 NaN 在开头、中间、结尾、全是 NaN,断言得到的 min/max,再用 zonemap 对 `>`、`<`、`=`、`BETWEEN` 谓词判定，看是否
   错误跳过含满足条件行的页。gtest 放到 `be/test/storage/rowset/` 下现有 zonemap 测试旁边。
3. 如可能，写一个端到端复现思路(建表、插入、查询)交需求负责人在集群上跑;本阶段不要自己建表。
4. 写 `audit-b20.md`:证实与否、根因(文件、函数、行号)、影响面、上游现状(查 upstream 有无相关 issue 或提交)、推荐修法
   (例如写入时跳过 NaN 并单独记"含 NaN"、或遇 NaN 把该页 zonemap 置为不可用;考虑已有数据文件的兼容)、测试设计、风险。

## 3 约束

- 只新建 gtest 文件(或在现有测试文件末尾追加)和 `audit-b20.md`,不改 be/src。不编译、不提交、不碰 hpdev。
- 证实后由需求负责人交人确认修法，再写修复代码。
