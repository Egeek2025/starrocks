# 第 19 批审计:DOUBLE/FLOAT 等值连接含 NaN 时 runtime filter 丢行

审计代理 2026-12-15 写。范围：施工说明 `batch19-rf-nan.md` 第 3 节第 1 步(调查与设计)。本阶段未改工作树任何已有文件，未编译，未提交。
集群:200.100.152.126:9030,库 `spark_diff`,默认方言，单 BE(BackendId 11001)。工作树 HEAD `a5f020b4c4b`(合并基 `origin/branch-4.1` 的 `bd19a0424e1`,2026-12-03)。

## 1 结论摘要

| 项 | 结论 |
|---|---|
| 根因 | `MinMaxRuntimeFilter::insert` 用 `std::min(value, _min)` / `std::max(value, _max)`,NaN 进来时两边都变成 NaN,下一个值又把两边覆盖;最终范围只覆盖"最后一个 NaN 之后"插入的键,NaN 在最后时范围为 `[NaN, NaN]`,探测端全部被滤掉。全局合并时 `create_empty()` 后逐个 `concat`,含 NaN 的分片被整个忽略 |
| 哪种 filter | 只有 min/max 部分(所有 join RF 都是 `ComposedRuntimeFilter` = membership + min/max);bloom、bitset、IN filter 本身没问题 |
| 本地/全局 | 都错。本地(broadcast、colocate)取决于单个构建 driver 的插入顺序;全局(shuffle)取决于每个分片的插入顺序与合并 |
| 类型 | 只有 FLOAT、DOUBLE。整型、DECIMAL、日期、字符串不受影响(BIGINT 已核对正常) |
| NaN 只在探测端 | 单键连接不出错(NaN 行本来不匹配) |
| 0.0 与 -0.0 | **不是同一根因**。连接哈希表与 shuffle 按位哈希;另立项,不并入本批 |
| 上游 | 已修:PR #86274(main,合入提交 `13e62bc6eaa`,2026-12-08),backport 到 branch-4.1 为 `2c59f045914`(#86289),branch-4.2 为 `1a98f2577a8`(#86290)。均不在本分支 HEAD 中。`git show 2c59f045914 \| git apply --check` 在当前工作树上通过 |
| 推荐 | cherry-pick `2c59f045914`(带上游 gtest),再补本仓库 gtest 两条与 test/sql `test_runtime_filter_nan` |

## 2 现象复现(SQL 与结果)

`diff_edges.c_double` 按 id 1..10:`0, -0, NaN, inf, -inf, NULL, DBL_MAX, -DBL_MAX, NULL, 5e-324`;`c_float` 同构(FLT_MAX 等)。
表 `DUPLICATE KEY(id) DISTRIBUTED BY HASH(id) BUCKETS 1`。下文 `J` = `select group_concat(concat(a.id,'-',b.id) order by a.id,b.id) from diff_edges a join`。

| # | 会话变量 | SQL 尾部 | 结果 | 正确结果(IEEE,不计 0/-0 交叉) |
|---|---|---|---|---|
| 1 | global RF on(默认) | `diff_edges b on a.c_double = b.c_double`(计划:shuffle,`remote = true`) | `5-5,8-8`(重复 3 次稳定) | `1-1,2-2,4-4,5-5,7-7,8-8,10-10` |
| 2 | global RF off | 同上 | 7 行正确 | 同上 |
| 3 | `runtime_filter_on_exchange_node=true` | 同上 | `5-5` | 同上 |
| 4 | global on,`pipeline_dop=1` | `[shuffle]` 同上 | 7 行正确(只有一个分片,NaN 不在最后) | 同上 |
| 5 | global on/off | `[broadcast] diff_edges b ...` | 7 行正确(构建顺序 1..10,NaN 后面还有 ±inf) | 同上 |
| 6 | global **off** | `[broadcast] (select * from diff_edges order by id=3, id limit 100) b on a.c_double=b.c_double` | **空**(NaN 最后插入 → `[NaN,NaN]`) | 7 行 |
| 7 | global off | `[broadcast] (select * from diff_edges order by id desc limit 100) b ...` | `1-1,2-2`(NaN 之后只剩 -0、0) | 7 行 |
| 8 | global on | `diff_edges b on a.c_float = b.c_float` | `7-7` | 7 行 |
| 9 | global on/off | 构建端 `[broadcast]` NaN 最后,探测端 `where id<>3`,DOUBLE 与 FLOAT | 都为空 | 7 行 |
| 10 | global on/off | 探测端含 NaN,构建端 `where id<>3`(broadcast 与 shuffle) | 7 行正确 | 7 行 |
| 11 | global off | `left semi join [broadcast]`(构建端 NaN 最后) | 空 | `1,2,4,5,7,8,10` |
| 12 | global off | `left anti join [broadcast]`(构建端 NaN 最后) | 3 行(3、6、9),正确 | 3 行 |

第 6 行说明本地 RF 同样出错，施工说明里"关掉全局就对"只是因为默认计划是 shuffle,关掉全局后根本没有 RF。

## 3 根因(文件、函数、行号均指当前 HEAD)

### 3.1 构建:`be/src/exprs/runtime_filter.h`

- `MinMaxRuntimeFilter::insert`(707–710 行):
  ```cpp
  _min = std::min(value, _min);
  _max = std::max(value, _max);
  ```
  `std::min(a,b)` 是 `(b < a) ? b : a`,`std::max(a,b)` 是 `(a < b) ? b : a`。a = NaN 时比较为 false,返回 NaN,两个界都成 NaN;
  下一个值 v 进来时 `std::min(v, NaN)` 比较仍为 false,返回 v,于是界被 v 覆盖。范围只覆盖最后一个 NaN 之后的键。
- 调用方:`RuntimeFilterHelper::fill_runtime_filter` → `FilterIniter`(`runtime_filter_bank.cpp` 393–433 行)逐行 `filter->insert(...)`;
  `ComposedRuntimeFilter::insert`(1888–1891 行)同时插 membership 与 min/max。构建入口 `hash_joiner.cpp:651`(pipeline)与 `hash_join_node.cpp:1099`。
- 探测:`RF_EVAL_MINMAX`(869–875 行)、标量 `evaluate_min_max`(902–908 行)都是 `>= _min & <= _max`,界为 NaN 时全 false。

### 3.2 全局合并:`be/src/runtime/runtime_filter_worker.cpp`

- `RuntimeFilterMerger::_send_total_runtime_filter`(597–613 行):`out = first->create_empty(pool)`(min/max 初值为空范围 `[DBL_MAX, -DBL_MAX]`),再对每个分片 `out->concat(it.second)`。
- `MinMaxRuntimeFilter::_merge_min_max`(`runtime_filter.h` 1152–1156 行)是 `std::min(_min, rf->_min)`:分片的界为 NaN 时比较为 false,保留 `_min`,**该分片整个被忽略**,它的非 NaN 键也一起丢了。第 1 例的 `5-5,8-8` 就是只剩"不含 NaN 的分片 + 含 NaN 分片里 NaN 之后的键"。
- 本机 colocate 路径走 `hash_join_build_operator.cpp` 160 行 `set_or_concat`,同一 `concat` 语义。

### 3.3 同类小缺陷(上游同一 PR 一并修)

- `_init_full_range`(1124 行起)与 `is_full_range`(689–693 行):浮点"全范围"是 `[lowest, max]`,不含 ±inf。TopN RF 由 `create_with_range`(640 行起)生成,另一侧界取全范围，于是降序 TopN 的 RF 会滤掉 `+inf`、升序滤掉 `-inf`(上游 PR 描述的现象;本表 10 行太小，集群上 TopN RF 未生效，未复现)。
- `create_with_range` 收到 NaN 阈值时界变 NaN(上游改为 always-true)。
- `min_max_predicate.h` 65、82 行:`MinMaxPredicate`(由 `runtime_filter_bank.cpp:1156` 从 RF 生成，下推为扫描谓词)同样 `>= min & <= max`。

## 4 影响面

| 维度 | 情况 |
|---|---|
| 类型 | FLOAT、DOUBLE。DECIMAL、整型、日期、字符串无 NaN,不受影响 |
| filter | 所有 join RF 的 min/max 部分(`ComposedRuntimeBloomFilter`、`ComposedRuntimeBitsetFilter`、`ComposedRuntimeEmptyFilter`);IN filter(小构建端)与 bloom 本身正确 |
| 本地 | broadcast、colocate、bucket shuffle 的本地 RF:取决于该构建 driver 的插入顺序 |
| 全局 | shuffle 的全局 RF:每个分片同上，再加 3.2 的合并丢分片;`runtime_filter_on_exchange_node` 也受影响 |
| 单机/分布式 | 同一机制。单 BE 多 driver 已复现;多 BE 时分片更多，概率更高 |
| join 类型 | RF 下推到探测端的类型:inner、left semi、right semi、right outer 等;left anti、left outer 不下推 RF,不受影响(第 12 例) |
| 消费 RF 界的其它路径 | 扫描层 `MinMaxPredicate`(`runtime_filter_bank.cpp:1156`);OLAP 存储层下推 `olap_scan_prepare.cpp` 的 `normalized_rf_with_null`(768 行起)与 `build_minmax_range`(929 行);段/页 zonemap 过滤 `filter_zonemap_with_min_max`(`runtime_filter.h` 965 行);ORC SARG(`orc_chunk_reader.cpp` 1078 行);外表分区/行组裁剪。这些都直接吃错误的 `_min/_max`,修好构建端就一并修好 |
| 物化视图 | 上游指出：浮点键连接的增量 MV 刷新会因此漏行 |
| 方言 | 原生缺陷，默认方言与 Spark 方言都受影响;修在 BE,两种方言同时生效 |

修复后对其它运行时过滤的影响：界不再含 NaN,±inf 进入全范围;存储层下推的 `>= min AND <= max` 仍会在存储层排除 NaN 行(内存里的 RF 求值放行 NaN,存储层谓词不放行)。单键 IEEE 语义下 NaN 本来就不匹配，不影响结果;只在 5.3 的多键按位比较路径上有差别，归入 0/-0 那一项处理。

## 5 0.0 与 -0.0(以及多键 NaN):不同根因，另立项

现象(默认方言):

| SQL | 结果 | IEEE 期望 |
|---|---|---|
| 单键 `a.c_double = b.c_double`,global off | 缺 `1-2`、`2-1` | 应有 |
| `[broadcast] ... on a.c_double = b.c_double + 0` | `1-1,1-2,...`(`-0+0=+0`,于是 1-2 匹配;2-1、2-2 不匹配) | 应有 1-1,1-2,2-1,2-2 |
| 多键 `[shuffle] on a.c_double=b.c_double and a.id=b.id`,global off | **`3-3` 出现**(NaN 匹配 NaN) | 不应有 |
| 同上但 colocate(默认计划) | 无 `3-3`(本地 min/max RF 把探测端 NaN 滤掉了) | — |
| `select c_double, count(*) group by c_double` | `0` 与 `-0` 分成两组 | 一组 |
| `select count(distinct c_double)` | 7(0 与 -0 合并) | 与 group by 不一致 |
| `where c_double in (cast('-0' as double))`、`= -0` | `1,2`(正确) | — |

根因:

- 单键哈希:`be/src/exec/join/join_hash_map_helper.h` 46–54 行 `JoinKeyHash<T, 8>`(4 字节版 35–43 行)把浮点按位 `reinterpret` 成整数做乘法哈希;`join_hash_map_method.hpp` 168、348 行比较指纹与 `==`。0 与 -0 位不同 → 桶和指纹都不同 → 匹配不上;NaN 用 `==` 比较，不匹配。
- 多键:`join_hash_table.cpp` 194–222 行 `_determine_key_constructor` 选 `SERIALIZED_FIXED_SIZE_*`,把原始字节拼成整数比较，于是 0 ≠ -0 而 NaN == NaN(同一位模式)。
- shuffle:`runtime_filter.h` 475 行起 `WithModuloArg` 与 exchange 分区都对原始字节做 FNV/XXH3/CRC32,0 与 -0 可能进不同分区;只改哈希表不够。
- 聚合:group by 的哈希表也是按位(两组);count distinct 走另一套 `std::hash`(libstdc++ 对 ±0 返回同一哈希),所以两者不一致。

与本批的关系:RF 的 bloom 用 `std::hash<double>`(±0 同哈希)、min/max 用 `<`/`>`,0 与 -0 在 RF 里处理正确;丢 1-2/2-1 是连接哈希表与 shuffle 的问题，与 NaN 污染 min/max 无关。**不并入第 19 批**。建议主会话登记为单独问题，属于需要拍板的语义决策:

- IEEE(默认方言):键规范化 -0.0 → +0.0(哈希表与 exchange 同时改),多键路径对含 NaN 的键不参与匹配。
- Spark 方言:Spark 的 `NormalizeFloatingNumbers` 把 -0.0 规范为 0.0、所有 NaN 规范为同一个 NaN,并且连接与分组里 NaN = NaN。Spark 方言下本例的期望结果应含 `1-2`、`2-1`、`3-3`。
- 风险:exchange 哈希一变，新旧 BE 混跑时分区不一致(滚动升级期间结果错),需要版本开关或随 `exchange_hash_function_version` 一起演进。

另外两个顺带发现，均与本批无关，供登记:
- 默认方言排序把 NaN 排在 -0 与 -DBL_MAX 之间(`order by c_double desc`:`4 7 10 1 2 3 8 5 9 6`),Spark 把 NaN 排为最大;属于第 18 批的语义范围，看是否已覆盖。
- **段/页 zonemap 写入同样会被 NaN 污染**(未在集群验证，不能建表):`be/src/storage/rowset/zone_map_index.cpp` 259 行 `std::minmax_element`,NaN 比较为 false,例如一批值 `[5, NaN, 1, 0]` 按 libstdc++ 算法得到 `max = 1`,真实最大值 5 被漏掉;之后普通谓词 `c > 3` 会按 zonemap 错误跳过该页(结果错，且已写入磁盘的 zonemap 需重写数据才能修)。上游 branch-4.2 该处未改。建议另立问题，先写 gtest 证实。

## 6 上游修复

- 主线 PR:[StarRocks/starrocks#86274](https://github.com/StarRocks/starrocks/pull/86274) "Keep NaN out of the min/max runtime filter bounds",2026-12-08 合入，提交 `13e62bc6eaa009e95c7f1a55ca4ca05c09caba62`。
- backport:branch-4.1 `2c59f0459144c33133a68860f91316390094ec07`(#86289),branch-4.2 `1a98f2577a8`(#86290)。本分支(4.1 系)对应 `2c59f045914`,`git merge-base --is-ancestor` 确认不在 HEAD;`git apply --check` 四个文件全部通过。
- 改动(4 个文件,+279/−14):
  - `runtime_filter.h`:浮点 `insert` 改为 `std::min(_min, value)` / `std::max(_max, value)`(界在前,NaN 被跳过，合并自然也不含 NaN);`RF_EVAL_MINMAX` 与标量 `evaluate_min_max` 对 NaN 探测值一律放行;`deserialize_minmax` 收到 NaN 界(旧版 BE 发来)时视为 `[-inf, +inf]`;浮点全范围改为 `[-inf, +inf]`,`is_full_range` 同步;`create_with_range` 收到 NaN 阈值返回 always-true。
  - `min_max_predicate.h`:`_in_range` 对 NaN 放行。
  - gtest:`runtime_filter_test.cpp` 的 `MinMaxFilterNaNTest`(FLOAT/DOUBLE:NaN 在每个插入位置、构建端只有 NaN、探测端 NaN、两方向合并、±inf、序列化往返、旧版 NaN 界、zonemap、TopN)与 `MinMaxFilterNaNSerdeTest`;`min_max_predicate_test.cpp` 的 `float_nan_build_and_probe`、`double_nan_build_and_probe`。
  - 线格式不变;新 BE 发给旧 BE 的界正确，旧 BE 已经算窄的界无法恢复。上游 PR 没有加 SQL-Tester 用例。
- 放行探测端 NaN 的理由(上游原文大意):放行对过滤器总是安全的;多键按位比较会让 NaN 匹配 NaN,排序把 NaN 当 0,这些消费者需要保留该行。

## 7 推荐修法

1. `git cherry-pick -x 2c59f045914`,提交说明保留上游来源(`(cherry picked from commit 2c59f045914, upstream #86274/#86289)`)。不自写等价改动，减少与上游分叉。
2. 不另改 `_merge_min_max`:分片界在修复后不再含 NaN,跨版本由 `deserialize_minmax` 兜底。
3. 0/-0、多键 NaN、zonemap 三项不在本批改(见第 5 节),另立问题。
4. 施工第 2 步再做 toggle(`toggle-fixes-r.py`)与实施者清单(构建名 b19fix);本次未动。

## 8 测试设计

### 8.1 BE gtest

- 随 cherry-pick 带入上游四组用例(见第 6 节),先在未打补丁的树上跑一次证明失败(红),再打补丁转绿。上游称修复前 36 处检查失败。
- 本仓库补两条(上游没覆盖的入口),放 `be/test/exprs/runtime_filter_test.cpp`:
  1. **全局合并路径**:按 `RuntimeFilterMerger::_send_total_runtime_filter` 的方式，对 `ComposedRuntimeBloomFilter<TYPE_DOUBLE>` 先 `create_empty`,再 `concat` 三个分片 `{1.0, NaN}`、`{NaN, 7.0}`、`{-inf}`;断言合并后 `[min,max] = [-inf, 7.0]`,探测 `{1.0, 7.0, -inf, NaN, 8.0}` 的结果为 `{1,1,1,1,0}`。修复前分片一整个被忽略，应失败。
  2. **构建入口路径**:用 `RuntimeFilterHelper::fill_runtime_filter` 灌一个 nullable DOUBLE 列 `{0, -0, NaN, inf, -inf, NULL, DBL_MAX, -DBL_MAX, NULL, 5e-324}`(与 diff_edges 同序)和它的 NaN 移到最后的版本,`eq_null=false`;断言两种顺序得到同样的 `[-inf, +inf]`,且不含 null。FLOAT 同测一遍。
- 场景归类(AGENTS.md「测试精简」):都属"复杂场景/外部形态"类，不加表面测试。

### 8.2 test/sql:新建 `test/sql/test_runtime_filter_nan/{T,R}/test_runtime_filter_nan`

造数(默认方言下字符串转不出 NaN,`cast('nan' as double)` 为 NULL;已在集群核对下列表达式):
- NaN:`cast(1e308 as double)*10 - cast(1e308 as double)*10`;FLOAT NaN 再 `cast(... as float)`。
- `+inf`:`cast(1e308 as double)*10`,`-inf` 取负。FLOAT 的 inf 用 cast 会得 NULL,FLOAT 只放 NaN 与有限值。
- 为不把第 5 节的已知缺陷固化进 R 文件，数据里**不同时放 0 与 -0**。

表(都 `DUPLICATE KEY(id) DISTRIBUTED BY HASH(id) BUCKETS 1`,每张表一条 `insert` 写入，扫描按 id 有序;会话加 `set enable_tablet_internal_parallel=false` 固定构建顺序):
- `b_nan_last`(id 1..5:`-1, 2.5, +inf, -inf, NaN`)、`b_nan_mid`(`-1, NaN, 5, +inf`)、`b_no_nan`(`-1, 2.5, 5`)、`b_only_nan`(`NaN`);
- `p_plain`(探测端，不含 NaN:`-1, 2.5, 5, +inf, -inf, 9`)、`p_nan`(加一行 NaN);每张表 `d double, f float` 两列同构。

用例(每条都在三种设置下跑并要求结果相同:A 默认;B `set enable_global_runtime_filter=false`;C `/*+SET_VAR(runtime_join_filter_push_down_limit=0, enable_global_runtime_filter=false)*/` 作无 RF 基线):
1. 构建端 NaN 最后,`join [broadcast]`,DOUBLE 与 FLOAT 各一条(修复前为空)。
2. 构建端 NaN 在中间,`join [broadcast]`(修复前缺 -1)。
3. 构建端只有 NaN:结果为空，且不报错。
4. 探测端有 NaN、构建端没有(`p_nan` join `b_no_nan`)。
5. 两端都有 NaN(`p_nan` join `b_nan_mid`):NaN 行不匹配。
6. shuffle 全局 RF:`join [shuffle]`,`set pipeline_dop=4`,对 `p_plain` × `b_nan_last` 与自连接各一条;另加 `set runtime_filter_on_exchange_node=true` 一条。
7. `left semi join [broadcast]`(受影响)与 `left anti join [broadcast]`(对照)。
8. ±inf 键:`p_plain` 中 `+inf`、`-inf` 两行必须匹配(验证全范围改为 ±inf)。
9. 降序 TopN:`select d from p_plain order by d desc limit 2` 结果含 `inf`(`enable_topn_runtime_filter` 开与关一致)。

T 文件只写 SQL,R 文件在 b19fix 构建上录制;录制前先在未修复构建上跑一遍，确认 1、2、6、7 至少各有一条与基线不同(证明能失败)。

## 9 风险

- 性能：浮点探测多一次比较与 OR,无分支、仍可向量化;非浮点类型生成的代码不变(上游说明)。
- 兼容：线格式不变。混跑期间旧 BE 生成的 NaN 界在新 BE 上被放宽为全范围(只少过滤，不错);旧 BE 收到新 BE 的界是正确的。
- 存储层下推仍会排除 NaN 行(第 4 节末);单键结果不受影响，多键按位比较路径的 NaN=NaN 结果仍随计划与 RF 到达时机变化，归入第 5 节另一个问题。
- cherry-pick 冲突：当前 `git apply --check` 通过;第 18 批若改了 `runtime_filter.h` 或两个测试文件，提交后需重新检查(第 18 批未提交改动列表里没有这几个文件)。
- test/sql 稳定性：依赖单 tablet 扫描顺序固定构建端插入顺序;若 CI 环境多 BE、多副本，第 1、2 例可能因顺序不同而在修复前"碰巧正确",但修复后各种顺序都正确，R 文件不会抖动。
- zonemap 问题若属实，会让普通谓词在含 NaN 的数据上错误跳页，比本批更严重，建议尽快另立问题验证。

## 10 实施者清单(第 19 批，构建名 b19fix)

基线 HEAD `d7eea1580ed`(第 18 批已提交)。审计代理已在工作树里放好下列改动(未编译、未提交):

| 文件 | 内容 |
|---|---|
| `be/src/exprs/runtime_filter.h`、`be/src/exprs/min_max_predicate.h` | 上游 `2c59f045914` 原样(`git show 2c59f045914 \| git apply`),与该提交的文件内容逐字节相同 |
| `be/test/exprs/min_max_predicate_test.cpp` | 上游原样 |
| `be/test/exprs/runtime_filter_test.cpp` | 上游原样，加本批两条 `TYPED_TEST(MinMaxFilterNaNTest, ...)`:`global_merge_keeps_keys_of_partials_with_nan`(merger:`create_empty` 后 `concat` 多个分片，四种分片顺序)、`fill_from_nullable_column_ignores_nan_position`(`fill_runtime_filter` 灌 nullable 列,NaN 在中间与最后两种顺序,`eq_null=false`)。FLOAT、DOUBLE 各一份 |
| `test/sql/test_runtime_filter_nan/T/test_runtime_filter_nan` | 新用例,9 类 × A/B/C 三种设置，期望值写在 A 段注释里;R 由实施者录 |
| `$PLAN/plan-audit/toggle-fixes-r.py` | 撤改项 R1 = 上游修复本身(两个 src 文件的全部 9 处改动) |
| `$PLAN/cycle/cycle.sh` | `revert`、`revert-be` 识别 R 项;同步前缀加 `-r`;全量 revert 链含 `-r.py`;`sql-record` 放行 `sql/test_runtime_filter_nan` |
| `$PLAN/b19/repro.sql` | 集群上的手工复现(10.2、10.9) |

本机已做:`toggle-fixes-r.py off` → 去掉 REVERTED 注释后与 `HEAD` 版逻辑一致(只多出保留的 `<cmath>/<limits>` 与未使用的
`MinMaxPredicate::_in_range`)→ `on` → 两个文件 md5 与改前相同、无 REVERTED 残留;重复 off/on 被跳过。无 FE 改动。

命令都在 dev03 上执行，目录 `$PLAN`(`handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`),只用固定入口。
任何一步与期望不符，贴原文并 STOP。

### 10.1 sync

```bash
cd $PLAN
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。本批在同步前缀内变化的文件:be/src 2、be/test 2、plan-audit 的 toggle-fixes-r.py 1(cycle.sh 与 test/sql 不传)
# STOP:超过 50MB、sha256 不一致
```

### 10.2 修复前在现集群上留证据(只读)

`b19/repro.sql` 已备好(施工说明第 1 节的自连接：全局开、关、排除 id 3;exchange 节点上的 RF;broadcast 且 NaN 最后插入;
FLOAT)。审计代理 2026-12-15 在 b18fix 上已跑过一次，输出:

```
self join, global on	5-5,8-8
self join, global off	1-1,2-2,4-4,5-5,7-7,8-8,10-10
self join, global on, without id 3	1-1,2-2,4-4,5-5,7-7,8-8,10-10
self join, filter on the exchange node	5-5
broadcast, NaN built last, global off	NULL
FLOAT self join, global on	7-7
```

部署前再跑一次并贴出(`./cycle/cycle.sh query native b19/repro.sql spark_diff`),期望与上面相同。

### 10.3 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "MinMaxFilterNaN*:MinMaxPredicateTest.*:RuntimeFilterTest*:RuntimeMembershipFilterTest*" b19-be-green
# 期望:0 FAILED;MinMaxFilterNaNTest 两个类型实例各 10 条(上游 8 + 本批 2)、MinMaxFilterNaNSerdeTest 1 条、
#   MinMaxPredicateTest 含 float_nan_build_and_probe、double_nan_build_and_probe
# STOP:编译失败(贴前 30 行，不要自己改代码);任何 FAILED
```

### 10.4 revert-be(先红)

```bash
./cycle/cycle.sh revert-be "MinMaxFilterNaN*:MinMaxPredicateTest.*nan*" R1
# 期望:REVERT-BE OK。贴出 FAILED 列表;至少含 MinMaxFilterNaNTest/0 与 /1 的 insert_skips_nan_in_any_position、
#   nan_probe_passes、merge_partial_filters_with_nan、global_merge_keeps_keys_of_partials_with_nan、
#   fill_from_nullable_column_ignores_nan_position,MinMaxFilterNaNSerdeTest.nan_bounds_from_older_peer_filter_nothing,
#   MinMaxPredicateTest 的两条 nan 用例。finite_bounds_from_a_peer_are_kept 撤改后仍通过属正常
# STOP:NOT RED;REVERTED 残留;toggle off/on 失败(hpdev 树可能停在撤改状态，立刻报告)
```

### 10.5 fe-ut

本批没有 FE 改动，跳过。

### 10.6 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations(FE 未变，作为基线核对)
```

### 10.7 构建 b19fix

```bash
./cycle/cycle.sh build b19fix
# 期望：三个 sha 前缀;starrocks_be 变了,fe-core 与 b18fix 相同
```

### 10.8 deploy

只在需求负责人回复"同意部署 b19fix"之后:

```bash
./cycle/cycle.sh deploy b19fix
./cycle/cycle.sh status
# 期望：集群 sha 与 stage/b19fix 一致;BE 进程启动时间晚于制品
```

### 10.9 集群上手工复现第 1 节

```bash
./cycle/cycle.sh query native b19/repro.sql spark_diff
# 期望：六行都是 1-1,2-2,4-4,5-5,7-7,8-8,10-10(仍没有 1-2、2-1,属第 5 节的已知问题)
# STOP:任何一行不同;尤其全局 RF 开、关两行不一致
```

### 10.10 test/sql

```bash
./cycle/cycle.sh sql-record sql/test_runtime_filter_nan
./cycle/cycle.sh sql sql/test_runtime_filter_nan
./cycle/cycle.sh sql sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
# test_runtime_filter_nan:先录 R,再跑一遍 Ran 1,OK。对照 T 里 A 段的注释逐条核对 R;B、C 段每条必须与 A 段对应条相同。
#   开头四条数据检查必须看到 nan / inf(若 NaN 存成了 NULL,说明 INSERT 时把表达式折叠掉了，STOP,不要改 T)。
#   不要改 T、不要手改 R
# b18、b16:Ran 1,OK
# STOP:BE 进程退出;R 与注释不符;b18/b16 失败
```

### 10.11 停在拆分提交之前

写 `progress-b19.md`,等需求负责人审查放行。拆分提交建议(上游部分用 `cherry-pick -x` 保留来源):

1. 上游修复，原提交信息与作者:
   ```bash
   cp be/test/exprs/runtime_filter_test.cpp "$(mktemp -d)/runtime_filter_test.cpp.b19"   # 记下路径
   git checkout HEAD -- be/src/exprs/runtime_filter.h be/src/exprs/min_max_predicate.h \
       be/test/exprs/min_max_predicate_test.cpp be/test/exprs/runtime_filter_test.cpp
   git cherry-pick -x 2c59f045914
   cp <上面记下的路径> be/test/exprs/runtime_filter_test.cpp
   git diff --stat    # 只应剩 be/test/exprs/runtime_filter_test.cpp 一个文件(本批两条 gtest)
   ```
   不能用 `git stash` 再 `pop`:本批两条用例紧挨上游新增的用例，三方合并会冲突(已用 `git merge-file` 核对)。
   提交信息即上游的 `[BugFix] Keep NaN out of the min/max runtime filter bounds (backport #86274) (#86289)` 加
   `(cherry picked from commit 2c59f0459144c33133a68860f91316390094ec07)`。
2. `[UT] Cover the global merge and the build entry of the min/max runtime filter with NaN keys`:
   `be/test/exprs/runtime_filter_test.cpp`、`test/sql/test_runtime_filter_nan/{T,R}`。
3. 审计材料:`toggle-fixes-r.py`、`cycle.sh`、`b19/repro.sql`、本报告(`progress-b19.md` 由实施者另提)。
