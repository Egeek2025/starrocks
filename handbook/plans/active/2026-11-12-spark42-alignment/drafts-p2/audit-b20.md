# 第 20 批审计:zonemap 遇 NaN 算错页/段的最大最小值

审计代理 2026-12-15 写。树:`sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `4808a96fd46`。施工说明见 `batch20-zonemap-nan.md`。
本次只读代码，并在本机用 g++ 14 写了一个模拟程序(复刻 `add_values`/`flush`、字符串往返和谓词比较，不链接 BE);没有编译 BE，也没有跑 gtest。
集群上只跑了两条只读 SELECT,没有建表。

## 1 结论

**按代码推导与模拟已证实，待 gtest 在 hpdev 上跑红后定案。** 浮点列中有 NaN 时，页级和段级 zonemap 的 min/max 会算错，或者直接记成 NaN。
普通谓词 `>`、`<`、`=`、`>=`、`BETWEEN` 会因此把含有匹配行的页或整个段跳过，**静默少行**。默认方言和 Spark 方言都受影响。
另外，`select max(d)` / `min(d)` 走 meta scan 时(DUP 表，默认开启)读的是段 zonemap,会**直接返回错值**(例如 1 或 NaN,正确值是 5)。

## 2 根因

### 2.1 写入:`be/src/storage/rowset/zone_map_index.cpp`

- `ZoneMapIndexWriterImpl<type>::add_values`(256–283 行),259 行 `auto [pmin, pmax] = std::minmax_element(vals, vals + count);`:
  与 NaN 的 `<` 比较都为 false,结果取决于 NaN 所在的位置。libstdc++ 的成对算法实测结果(模拟程序，本机 g++ 14):

  | 一批值 | 记录的 [min, max] | 被错误跳过的谓词 |
  |---|---|---|
  | `{5, NaN, 1, 0}` | `[0, 1]` | `>2`、`=5`、`>=4`、`BETWEEN 4 AND 6` |
  | `{NaN, 1, 5}`、`{NaN, 5, 1, 0}` | `[NaN, 5]` | `<2` |
  | `{1, 5, NaN}`、`{0, 1, 5, NaN}` | `[1, NaN]` / `[0, NaN]` | `>2` |
  | `{1, NaN, 5}`、`{0, 5, NaN, 1}` | `[1, 5]` / `[0, 5]` | 无(碰巧正确) |
  | `{NaN, NaN, NaN}` | `[NaN, NaN]` | 无(默认语义下 NaN 不满足任何比较) |
  | 同一页先 `{NaN}` 再 `{1, 5}`(多次 add_values) | `[NaN, NaN]` | `>2`、`<2` |

- 同一函数 263、268 行，跨批合并用 `pmin < min`、`pmax > max`:一旦页的 min/max 被记成 NaN,后面的值都比不过它，NaN 就一直留着。
- `flush()`(286–330 行)把页并入段时，290、295 行同样用 `<`、`>`:**第一个有值的页**如果是 NaN,段的 min/max 会一直是 NaN(模拟结果:先写 `{NaN, NaN}` 页、再写 `{1, 5}` 页，段为 `[NaN, NaN]`)。
  页的 max 是 NaN 时也不会抬高段的 max(`{1, 5, NaN}` 页加 `{7, 8}` 页，段为 `[1, NaN]`)。
- 序列化：`ScalarTypeInfoImpl<TYPE_DOUBLE/FLOAT>::to_string`(`be/src/storage/types.cpp` 634/659 行)走 `DoubleToBuffer`/`FloatToBuffer` 的 `%g`,结果是 `"nan"` 或 `"-nan"`。
  `from_string` 用 `atof` 解析，读回来仍是 NaN,不报错。所以写错的值会原样进入读取路径。

### 2.2 读取与裁剪

- `ColumnReader::_parse_zone_map`(`column_reader.cpp` 508 行)用 `datum_from_string` 解析出 min/max;
  `_zone_map_filter`(773 行起)按页裁剪,`segment_zone_map_filter`(828 行)按段裁剪。
- 比较函数是 `ScalarTypeInfoImplBase::datum_cmp`(`types.cpp` 215 行):`(v1 < v2) ? -1 : (v2 < v1) ? 1 : 0`,与 NaN 比较时返回 0。
- `column_predicate_cmp.cpp` 中的谓词:
  - `ColumnGtPredicate::zone_map_filter`(339 行):`cmp(value, max) < 0`。max 为 NaN 或偏小时返回 false,页被跳过。
  - `ColumnLtPredicate`(440 行):`cmp(value, min) > 0`。min 为 NaN 时页被跳过。
  - `ColumnEqPredicate`(491 行)、`ColumnGePredicate`(289 行):max 偏小时跳过;是 NaN 时碰巧放行。
  - 第 722 行以后的同类谓词逻辑相同。
- 读取侧对 NaN **没有任何特殊处理**(在 `be/src/storage` 下 grep `isnan` 没有与 zonemap 相关的结果)。
  表达式谓词 `ColumnExprPredicate::zone_map_filter`(`column_expr_predicate.cpp` 174 行)用 min/max 构造列再求值,`NaN > 2` 为 false,同样会跳过。

### 2.3 集群核对(只读)

- 默认方言:`select x>2, x<2, x=x` 中 x 为 NaN 时结果是 `0, 0, 0`。也就是说默认语义下 NaN 不满足任何比较，所以全 NaN 页被跳过是对的，问题只在"有数值的行被连带跳过"。
- `select max(v), min(v)` 对 `{5, NaN, 1, 0}` 返回 `5, 0`:普通聚合是对的，与 meta scan 的结果会不一致。
- Spark 方言下 `x=x` 为 1(NaN=NaN),`x>2` 为 0。Spark 原生语义里 NaN 大于一切，所以这里与 Spark 不一致，属于另一个问题，见第 6 节。

## 3 影响面

- **哪些列有 zonemap**:`segment_writer.cpp` 174–179 行。DUP 表的所有数值列都有(`enable_dup_zone_map`);PK 表的值列在 `enable_pk_value_column_zonemap=true`(默认)时也有。
  浮点列不能作 key(`ColumnDefAnalyzer` 132 行),所以 AGG/UNIQUE 表的浮点值列没有 zonemap,不受影响。共享存储(lake)用同一个 segment writer,同样受影响。
- **查询少行**:`WHERE d > c`、`d < c`、`d = c`、`d >= c`、`BETWEEN`、`IN`(IN 也按 min/max 裁剪)可能跳过整页，段的 min/max 被污染时会跳过整个段。不报错，结果直接少行。
- **meta scan 返回错值**:`RewriteSimpleAggToMetaScanRule` 对 DUP 表、无过滤条件的 `min/max(数值列)` 改写成读段 zonemap(`meta_reader.cpp` 557–590 行)。
  `enable_rewrite_simple_agg_to_meta_scan` 默认为 true(`SessionVariable.java` 2208 行)。经由 `IMinMaxStatsMgr`,FE 还可能把错值常量折叠进查询(规则 395–418 行)。
- **持久化**:错误的 zonemap 已经写进 segment 文件，修复代码只影响新写入的数据。旧数据要等 compaction 重写才会变对，或者靠读取侧兜底(见第 5 节)。
- **NaN 的来源**:Parquet/ORC/JSON 导入，Spark/Flink connector 写入，`inf - inf` 这类表达式写入，Spark 方言 `cast('NaN' as double)`。
- **不受影响**:
  - bloom filter:FE 禁止在浮点列上建(`Type.supportBloomFilter` 排除 `isFloatingPointType`)。
  - 短键/前缀索引与排序键：浮点列不能作 key 或排序键。
  - bitmap 索引按值字典查找，不依赖 min/max,本次没有深看。
  - `ZoneMapIndexQualityJudger` 只给字符串前缀 zonemap 做重叠判断，不影响结果正确性。

## 4 上游现状

- 本地 refs(origin/main 2026-12-03,origin/branch-4.1、origin/branch-4.2 2026-12-13)中，`zone_map_index.cpp` 第 259/260 行仍是 `std::minmax_element`,没有任何 `isnan` 处理。
  按 zonemap 搜索近半年的提交(#85370 cast 产生的 NULL、#86551 zone map tree 等)，都与 NaN 无关。
- GitHub issue 搜索 "zonemap NaN" 没有相关结果(最接近的是 #74869"FLOAT/DOUBLE 的 ColumnExprPredicate 下推",与本问题无关)。
- 第 19 批的上游修复 #86274(运行时过滤器 min/max 排除 NaN)没有改 zonemap 写入，只是让运行时过滤器"对 zonemap 的使用"在探测端放行 NaN。
- **结论：上游未修，也没有人报告过。**

## 5 推荐修法(交人确认)

推荐**方案 A(写入侧把 NaN 排除在 min/max 之外)+ 方案 C(读取侧兜底旧文件)**。

- **方案 A 写入侧**:在 `add_values` 中对 `std::is_floating_point_v<CppType>` 的类型改为逐个扫描并跳过 NaN(或使用 `std::min(bound, v)`、`std::max(bound, v)` 且把界放在前面，与 #86274 的写法一致)，只用非 NaN 的值维护 min/max。
  - 一批全是 NaN 时：页的 `has_not_null` 照常置 true(这些行不是 NULL),min/max 怎样记录有两种选择：
    - A1:记 `[+inf, -inf]` 这种空区间，或不更新(保持 reset 时的值)。默认语义下比较谓词跳过这页是对的。但 `NE`、`NOT IN`、`IS NOT NULL` 等谓词不能因此误判，需要逐个核对。
    - A2(更保守):全 NaN 页记 `[-inf, +inf]`,不裁剪，代价只是这类页少了一点裁剪。**推荐 A2。**
  - `flush` 中页并入段的逻辑不用改：页的 min/max 已经不含 NaN。
  - 不新增 protobuf 字段，线格式不变，旧版 BE 也能读新文件。
- **方案 B**(不推荐):增加 `ZoneMapPB.has_nan` 字段。读取侧要逐个谓词处理，改动面大，而且旧文件没有这个字段，仍要靠方案 C 兜底。
- **方案 C 读取侧兜底(处理已有的错误文件)**:在 `_parse_zone_map`(页与段共用)解析出的 min 或 max 为 NaN 时，把这页当作不可裁剪(min=-inf、max=+inf)，meta scan(`__collect_max_or_min`)遇到 NaN 时返回 NotFound,让查询回退到正常扫描。
  - 这个兜底只能覆盖"界被记成 NaN"的文件。像 `{5, NaN, 1, 0}` → `[0, 1]` 这种界是正常数字、只是偏窄的旧文件，读取侧无法识别，只能靠 compaction 或重新导入来重写。这一点要写进发布说明。
- **Spark 方言**:如果以后让 `x > c` 在 Spark 方言下对 NaN 返回 true(Spark 语义),方案 A 还需要让 GT/GE 对"含 NaN 的页"放行，也就是必须记一个"含 NaN"标记，那就要走方案 B。
  建议本批先按默认语义修(A+C),Spark 的 NaN 比较语义另立问题(见第 6 节)。
- 不建议自己去改 `std::minmax_element` 之外的比较函数(`datum_cmp` 等)，影响面太大。

## 6 测试设计

### 6.1 BE gtest(已写，未编译)

文件:`be/test/storage/rowset/zone_map_index_test.cpp`,在文件末尾追加了约 300 行。它已经在 `be/test/CMakeLists.txt` 第 728 行登记，归属 `starrocks_test`,所以不用改 CMake。新增内容:

- `ColumnZoneMapNaNTest`(继承 `ColumnZoneMapTest`)的 4 个用例:`DoubleNaNPositions`、`FloatNaNPositions`、`DoubleNaNAcrossBatchesAndPages`、`FloatNaNAcrossBatchesAndPages`。
- 路径与生产代码一致：`ZoneMapIndexWriter::add_values/flush/finish` → 内存文件 → `ZoneMapIndexReader::load` → 与 `ColumnReader::_parse_zone_map` 相同的 `datum_from_string` 解析 → 用 `new_column_{gt,lt,eq,ge,le}_predicate` 构造的真实谓词调 `zone_map_filter`(BETWEEN 用 GE 加 LE)。
- 断言 1(安全性，与修法无关):页或段里只要有一行按默认语义满足谓词(NaN 不满足任何比较)，`zone_map_filter` 就必须返回 true。
- 断言 2(界):只要页或段有非 NaN 值,min/max 就必须是非 NaN 的数，并且包住所有非 NaN 值。全 NaN 的页不检查界。如果人选了不同的全 NaN 记法，只需调整这里。
- 覆盖的场景:
  - NaN 在开头、中间、结尾，负 NaN,全 NaN,无 NaN 对照。
  - 同一页分多批 add_values,先 NaN 后数值、数值中间夹 NaN。
  - 段级：第一页全 NaN 再接正常页;NaN 结尾的页之后接 max 更大的页。
  - FLOAT 和 DOUBLE 各一遍。
- 场景归类：属于"复杂场景/外部形态"类，没有表面测试。

**修复前应红的推算依据**(libstdc++ 成对 `minmax_element`,本机模拟程序已逐条核对 min/max):

- `*NaNPositions`:
  - middle、negative_nan 记成 `[0, 1]`:页和段都会在 `>2`、`=5`、`>=4`、`BETWEEN 4 AND 6` 上报"skips it",`EXPECT_GE(max, 5)` 失败。
  - start、start2 记成 `[NaN, 5]`:`<2` 被跳过,`EXPECT_FALSE(isnan(min))` 失败。
  - end、end2 记成 `[x, NaN]`:`>2` 被跳过,max 为 NaN。
  - all_nan 和 no_nan 修复前后都应通过。
- `*NaNAcrossBatchesAndPages`:
  - `first_page_nan` 的段记成 `[NaN, NaN]`:`>2`、`<2` 被跳过，界的检查失败。
  - `nan_ends_page0` 的段记成 `[1, NaN]`:`>2` 被跳过。
  - `batches` 的第 0 页记成 `[NaN, NaN]`,段也是 `[NaN, NaN]`,都会失败;第 1 页(`{1},{NaN},{5}`)记成 `[1, 5]`,应通过。
- 所以 4 个用例在修复前都应为 FAILED,修复后(A2)应全部通过。原有的 `ColumnZoneMapTest.*` 不受影响。
- 如果 BE 改用 libc++,具体错值可能不同，但 NaN 在开头或结尾时，任何实现都会把 NaN 带进界(初始化取首个元素)，所以至少 start 或 end 用例仍会红。

**实施者在 hpdev 上验证**:

```
P/cycle/cycle.sh be-ut "ColumnZoneMapNaNTest.*" b20red        # 修复前:应 4 个 FAILED
P/cycle/cycle.sh be-ut "ColumnZoneMapTest.*:ColumnZoneMapNaNTest.*:ZoneMapIndexQualityJudgerTest.*" b20fix   # 修复后:全绿
```

第一次编译如果失败(本机没有编译过)，大概率是小问题(头文件、模板实参推导)，修正测试代码即可，不涉及被测逻辑。

### 6.2 端到端复现思路(交需求负责人在集群上跑，本批没有建表)

```sql
-- NaN:默认方言下的造法见 audit-b19 §8.2
create table zm_nan (id int, d double, f float) duplicate key(id) distributed by hash(id) buckets 1
  properties("replication_num"="1");
insert into zm_nan values
  (1, 5, 5), (2, cast(1e308 as double)*10 - cast(1e308 as double)*10, cast(cast(1e308 as double)*10 - cast(1e308 as double)*10 as float)),
  (3, 1, 1), (4, 0, 0);                         -- 按 id 排序后一页一批:{5, NaN, 1, 0}
select count(*) from zm_nan where d > 2;        -- 期望 1;有缺陷时 0
select sum(if(d > 2, 1, 0)) from zm_nan;        -- 对照:不下推,应为 1
select count(*) from zm_nan where d between 4 and 6;  -- 期望 1
select max(d), min(d) from zm_nan;              -- meta scan:期望 5、0;有缺陷时 max 为 1
set enable_rewrite_simple_agg_to_meta_scan = false; select max(d) from zm_nan;  -- 对照:5
-- NaN 在开头:另建表，行顺序为 (1,NaN),(2,1),(3,5),查 where d < 2,期望 1 行
-- 段级污染：另建表，第一页全 NaN 需要超过一页的行数，端到端不易构造，交给 gtest 覆盖
```

`f` 列同样可以照查。`explain analyze` 或 profile 中的 `ZoneMapIndexFilterRows`/`SegmentZoneMapFilterRows` 可以作为被跳过的直接证据。

## 7 风险与没把握的地方

1. 测试没有编译过:`CppTypeTraits`、`logical_type_to_string`、`Datum::get_float/get_double`、`new_column_*_predicate(TypeInfoPtr, ColumnId, Slice)` 的签名都已核对过，但模板 brace 初始化等细节仍可能要小改。
2. "应红"的具体错值依赖 libstdc++ 的算法(BE 用 GCC 工具链，应为 libstdc++)，结论是在本机 g++ 14 上模拟得到的，不是在 BE 里实跑的结果。
3. 运行时过滤器、TopN 过滤器经过 zonemap 的路径(第 19 批 #86274 已在探测端放行 NaN)与本批是叠加关系，没有重新核对。
4. `IN`、`NOT IN`、`NE` 与 `ColumnExprPredicate` 的 zonemap 路径没有写进 gtest,只按代码推断受影响。修复时如果采用 A1,要逐个核对。
5. Spark 方言下的 NaN 比较语义(NaN 大于一切、NaN = NaN)与本问题是两回事。现状是 `x=x` 为 1、`x>2` 为 0,建议另立问题；如果要对齐 Spark,zonemap 需要记"含 NaN"标记。
6. 旧文件中"界是正常数字但偏窄"的错误 zonemap 无法在读取侧识别，修复后仍需要 compaction 或重新导入，这要由人决定怎样告知或处理。
