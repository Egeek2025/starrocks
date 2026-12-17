# 第 25 批审计:ColumnExprPredicate 的 zonemap 过滤遇 NaN

审计代理 2026-12-17 写。树:`sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `e87e01eda58`。施工说明见 `batch25-expr-predicate-nan.md`。
本次只读代码，并在测试集群 200.100.152.126:9030 的临时库 `tmp_b25_audit` 实测(建表、查询、用完 `drop database ... force` 并复查为空);
没有编译、没有改代码、没有提交。

## 1 结论

**证实不存在问题，不改代码。** 原生存储(存算一体与 lake 共用同一个 `ChunkPredicateBuilder`)里，FLOAT/DOUBLE 列上的条件
**根本不会被做成 `ColumnExprPredicate`**,所以 `ColumnExprPredicate::zone_map_filter` 永远看不到浮点页的 min/max,
不存在"表达式对 NaN 为真、对两端点为假而误跳页"的路径。默认方言和 Spark 方言实测结果一致，过滤行数与不下推对照逐条相等。

因此本批没有 X 撤改项，没有 `toggle-fixes-x.py`,`cycle.sh` 不改，不新增 test/sql 与 gtest(理由见第 5 节)。

## 2 代码证据

1. 表达式谓词的唯一来源是 `ChunkPredicateBuilder::build_column_expr_predicates`(`be/src/exec/olap_scan_prepare.cpp` 1361 行起):
   - `slot_ids.size() != 1` 时跳过(1376 行)。`Expr::get_slot_ids`(`exprs/expr.cpp` 714 行)按引用次数累加、不去重，
     所以 `d - d = 0`、`i * i < 1` 这类同一列出现两次的表达式也不会下推(实测 `NonPushdownPredicates: 1`,见第 3 节)。
   - `support_column_expr_predicate(ltype)` 为假时跳过(1387 行)。该函数(`be/src/types/logical_type.h` 256 行)的白名单里
     **没有 `TYPE_FLOAT`、`TYPE_DOUBLE`**。上游 origin/main(2026-12-03)、origin/branch-4.1/4.2(2026-12-13)相同，未变。
   - `OlapPredicateParser::parse_expr_ctx`(`storage/predicate_parser.cpp` 163 行)只由 `slot_index_to_expr_ctxs` 驱动
     (`olap_scan_prepare.cpp` 1289 行),而这个表只在上面的函数里填写。
2. 普通谓词同样不下推：`ColumnRangeBuilder`(`olap_scan_prepare.cpp` 1107–1109 行)对 `lt_is_float<ltype>` 直接返回，
   FLOAT/DOUBLE 上的 `d > 2` 也不会变成 `ColumnGtPredicate`(上游 main 的 `scan_conjuncts_manager.cpp` 1137 行相同)。
3. 其他可能构造 `ColumnExprPredicate` 的地方都与浮点原生列无关:
   - `ColumnExprPredicate::convert_to`(段内存储格式转换，只用于 DATE_V1/DECIMAL 等旧格式);
   - `column_predicate_rewriter.cpp` 502 行(字符串字典码);
   - STRUCT 列:类型在白名单里，会下推成表达式谓词，但原生 STRUCT 列及其子列不写 zonemap(`struct_column_writer.cpp` 71 行
     `need_zone_map = false`),实测 `ZoneMapIndexFilterRows: 0`;
   - flat JSON:路径改写出的列是 DOUBLE 时同样被白名单挡住(实测见第 3 节)。
4. 即使将来浮点进了白名单(上游 issue #74869 讨论过),在 StarRocks 比较语义下也安全：被标为单调的表达式只能是
   比较(`< <= > >=`,`=` 改写为 `>=` 与 `<=`)套加减乘、常量除数的算术，NaN 参与后结果为 NaN,比较为假，NaN 行本来就不满足;
   第 20 批 A2/S2 之后浮点页界不含 NaN,全 NaN 页与旧 NaN 界记为 `[-inf, +inf]`,端点算术得 `±inf`,不会把含数值的页误跳。
   (StarRocks 的浮点乘法遇 0 直接返回 0,`inf * 0` 不产生 NaN,见第 6 节第 2 条。)
   唯一的前提是：比较仍按 StarRocks 语义。若以后 Spark 方言让"列表达式 vs 非 NaN 常量"的比较按 Spark 语义(NaN 最大)
   并以单调的 `BinaryPredicate` 下推，就必须同时让含 NaN 的页放行，届时需要 zonemap 记"含 NaN"(同 `audit-b20.md` 11 节第 7 条)。

## 3 集群实测(临时库，已删)

数据:DUP 单桶表，一次 INSERT 写一段。

- `tz`:20 万行,`i = id`,`d`/`f` 为 id,`id % 20000 = 10000` 的 10 行为 NaN(用 `1e308*10 - 1e308*10` 造，已核对 `d != d` 计数为 10)。
- `tinf`:20 万行,`i`/`d`/`f` 为 `id % 7`,`id % 20000` 为 1、2 的行分别是 `-inf`、`+inf`(各 10 行)。
- `ts`:`struct<a double, b bigint>`,数据取自 `tz`。`tj`:`json_object('a', i, 'b', i)`。
- `tq`:10 万行,`i = id % 3 - 1`(值 -1、0、1 混在每一页)。

**怎样确认 zonemap 真能跳页(正对照)**:同一份数据、同样的表达式形状放在 BIGINT 列上,profile 里
`PushdownPredicates: 1`、`ZoneMapIndexFilterRows: 188416`、`RawRowsRead: 11584`,说明页足够多(约 1024 行一页)、
表达式谓词确实按页 zonemap 跳过了数据。浮点列上的同形状查询 `PushdownPredicates: 0`、`NonPushdownPredicates: 1`、
`ZoneMapIndexFilterRows: 0`、`RawRowsRead: 200000`,即条件留在扫描之后逐行求值，没有经过 zonemap。
行数对照用不下推的 `sum(if(...))`。(`enable_column_expr_predicate` 默认 true,浮点列上它不起作用，故不另作对照。)

`+ 0` 会被 FE 化简成 `d > 190000.0`(EXPLAIN 核对),所以表达式用 `* 2`。profile 取法:`set enable_profile=true; ...; select get_query_profile(last_query_id())`。

| 方言 | 查询 | 结果 | 对照 `sum(if())` | PushdownPredicates | ZoneMapIndexFilterRows | RawRowsRead |
|---|---|---|---|---|---|---|
| 默认 | `tz where i * 2 > 380000`(正对照) | 10000 | 10000 | 1 | 188416 | 11584 |
| 默认 | `tz where d * 2 > 380000` | 10000 | 10000 | 0(Non 1) | 0 | 200000 |
| 默认 | `tz where f * 2 > 380000` | 10000 | 10000 | 0(Non 1) | 0 | 200000 |
| 默认 | `tz where d > 190000`(普通谓词) | 10000 | 10000 | 0(Non 1) | 0 | 200000 |
| 默认 | `tz where f > 190000` | 10000 | 10000 | 0(Non 1) | 0 | 200000 |
| 默认 | `tinf where d - d = 0` | 199980 | 199980 | 0(Non 1) | 0 | 200000 |
| 默认 | `tinf where f - f = 0` | 199980 | 199980 | 0(Non 1) | 0 | 200000 |
| 默认 | `tinf where i - i = 0` | 200000 | 200000 | 0(Non 1) | 0 | 200000 |
| 默认 | `tinf where d * 0 = 0` | 200000 | 200000 | 0(Non 1) | 0 | 200000 |
| 默认 | `tq where i * i < 1` | 33334 | 33334 | 0(Non 1) | 0 | 100000 |
| 默认 | `ts where s.a * 2 > 380000` | 10000 | 10000 | 1 | 0 | 200000 |
| 默认 | `ts where s.b * 2 > 380000` | 10000 | 10000 | 1 | 0 | 200000 |
| 默认 | `tj where get_json_double(j,'$.a') * 2 > 380000` | 10000 | — | 0(Non 1) | 0 | 200000 |
| 默认 | `tj where get_json_int(j,'$.b') * 2 > 380000`(正对照) | 10000 | — | 1 | 188416 | 11584 |
| Spark | `tz where d * 2 > 380000` | 10000 | 10000 | 0(Non 1) | 0 | 200000 |
| Spark | `tz where d > 190000` | 10000 | 10000 | 0(Non 1) | 0 | 200000 |
| Spark | `tz where d - d = 0` | 199990 | 199990 | 0(Non 1) | 0 | 200000 |
| Spark | `tz where d * 2 >= 400000` | 1 | 1 | 0(Non 1) | 0 | 200000 |
| Spark | `tinf where d - d = 0` | 199980 | 199980 | — | — | — |

说明:
- Spark 方言下 `d * 2 > 380000` 不计 NaN 行(Spark 原生会计入，NaN 最大)。这是文档已登记的已知差异
  (`Spark_sql_dialect.md` 253 行:与非 NaN 常量的比较保留 StarRocks 谓词),与 zonemap 无关:过滤与不下推的结果相同。
- `ts` 的两条下推成了表达式谓词，但 STRUCT 列没有 zonemap,`ZoneMapIndexFilterRows` 为 0,结果正确。

## 4 与第 20 批的关系(顺带发现)

第 2 节第 2 条意味着：**原生 OLAP 扫描中,WHERE 里的 FLOAT/DOUBLE 条件(包括 `d > 2` 这类普通谓词)都不经 zonemap 裁剪。**
`audit-b20.md` 第 3 节"查询少行:`WHERE d > c` … 可能跳过整页"的前提在 WHERE 路径上不成立;实测 `d > 190000` 为
`NonPushdownPredicates: 1`。所以 `test/sql/test_zonemap_nan` 里的 `filter` 行与 `scan` 行在修复前后都会相等，
这组 SQL 证明不了 zonemap(第 20 批的"红"来自 gtest,不受影响)。第 20 批的修复仍然有效的路径:meta scan 的
`min/max`(实测出过错值)、删除谓词(`_delete_partial_satisfied_pages`)、运行时过滤器与 TopN 过滤器经 zonemap 的路径、
flat JSON 的浮点子列 zonemap,以及 gtest 覆盖的 `zone_map_filter` 本身。`indexes.md` 的 note 写的是"could then miss rows",
措辞不算错，但读者可能误以为普通 WHERE 会少行。是否修订交人定(第 7 节)。

## 5 为什么不写 gtest

施工说明第 2 步第 3 条要求写 gtest 证实或排除。排除的依据在扫描层的类型白名单(第 2 节第 1 条),问题路径从未接通;
能写的只有"DOUBLE 槽位上的单调表达式不会变成 ColumnExprPredicate"这样的守卫用例，它从一开始就是绿的，没有先红，
也接近"把实现再写一遍"的表面测试。第 3 节的 profile 对照(同数据 BIGINT 列跳 188416 行、DOUBLE 列 0 行且不下推)是更直接的证据。
若人希望留一道"上游把浮点加进白名单就报警"的绊线，可以在 `be/test/exec/spark_scan_pushdown_test.cpp` 旁照现有夹具加一条
(DOUBLE 槽位 `d * 2 > c` 不产生表达式谓词，BIGINT 对照产生),交人定(第 7 节)。

## 6 风险与没把握的地方

1. **外部表 Parquet 的 STRUCT 子字段**:`formats/parquet/complex_column_reader.cpp` 575–643 行会把 `s.x OP 常量` 改写成
   子字段上的 `ColumnExprPredicate`,用 Parquet 统计信息的 min/max 调 `zone_map_filter`;`scalar_column_reader.cpp` 221 行
   解码统计值时对 NaN 没有任何处理。若写文件的一方把 NaN 写进 max(例如按 `Double.compare` 取最大),含数值行的行组可能被跳过。
   这是外部格式的统计信息问题，不是原生 zonemap,本批没有实测(要建外部 catalog,超出"只在临时库建表")。
   顶层 DOUBLE 列的 Parquet 行组过滤走另一条 min/max 谓词路径，同样没看。建议另立问题时一起查。
2. **乘以 0**:BE 的浮点乘法遇到 0 直接返回 0(`exprs/arithmetic_operation.h` 135–139 行),所以 `NaN * 0`、`±inf * 0`
   都是 `0.0`;Spark 方言实测 `cast('Infinity' as double) * 0` 也是 `0.0`,Spark 原生是 `NaN`。文档与 allowlist 只登记了
   符号零(`b16_nz_mul`、`Spark_sql_dialect.md` 207 行),这个取值差异没有登记。与本批无关，交人定是否补登记。
3. 第 2 节第 4 条"即使放开也安全"是按代码推导，没有构造放开后的 BE 实跑。

## 7 需要人定的事项

1. `audit-b20.md` 第 3 节、`docs/en/table_design/indexes/indexes.md` 的 note 是否补一句"普通 WHERE 条件对 FLOAT/DOUBLE 列不经
   zonemap 裁剪，受影响的是 meta scan、删除条件、运行时过滤器等路径"(推荐：只改 audit 文字,docs 不动)。
2. 是否加第 5 节的守卫 gtest(推荐：不加)。
3. 第 6 节第 1 条(外部 Parquet 统计含 NaN)是否另立问题(推荐：列入发布里程碑之后的待办，不在本批做)。
4. 第 6 节第 2 条(`NaN * 0`、`inf * 0` 为 0.0)是否补进已知差异(推荐：补一条 allowlist 与文档说明，与 `b16_nz_mul` 同理由)。

## 8 实施者清单

无。本批没有代码改动，不需要构建 b25fix,不需要 sync、be-ut、revert-be、部署与 test/sql。
本报告随下一次文档提交入库即可(建议说明:`[Doc] Spark dialect batch 25 audit: expression predicates and NaN`)。

## 需求负责人处理(2026-12-17)

人已定发布里程碑"其余遗留接受为已知差异"。本报告第 4、6 节的四项按推荐处理:
1. 只在 `audit-b20.md` 补一句说明(本次已补),docs 不动。
2. 不加守卫 gtest(从头就是绿的，接近表面测试)。
3. 外部表 Parquet STRUCT 子字段统计值含 NaN:发布里程碑之后的待办。
4. `NaN * 0`、`inf * 0` 结果为 `0.0`:并入发布里程碑第 3 条的已知差异文档(与 `b16_nz_mul` 同因),探针与 allowlist 在那时一起补。
