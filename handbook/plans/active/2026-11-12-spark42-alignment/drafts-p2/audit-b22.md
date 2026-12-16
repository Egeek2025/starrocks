# 第 22 批调查：数组集合函数遇 NaN 与 -0.0 的处理

审计代理 2026-12-16 写。施工说明 `batch22-array-sets.md` 第 2 节(只读调查)。
树 `sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `2a77556d099`。没有改任何已有文件，没有编译，没有提交，没有碰 hpdev。

证据来源:
- 本机 Spark 3.5.2(JDK 17)与 4.2.0(JDK 21,默认 ANSI 开)`spark-sql --master local[2] -S -f`。每条探针跑两种形态:
  常量(`array(0.0D, -0.0D, double('NaN'))`,会被常量折叠)和非常量(`from (select cast(id as double) z from range(1))`,
  元素写成 `z`、`-z`、`z+double('NaN')`,走代码生成)。两种形态结果相同，除非另注。
- 集群 200.100.152.126:9030 只读：库 `spark_diff` 表 `diff_edges` 的 `c_double`/`c_float`,id 1、2、3 分别是 0、-0、NaN,
  元素从这三行取(列值，不会被 FE 折叠)。原生、Spark 方言 3.5(ansi 关)、Spark 方言 4.2(ansi 开)各跑一遍;4.2 ansi 关抽查几条，结果相同。
  集群已带第 21 批(`spark_float_key` 可调用)。
- Spark 源码：两个版本 jar 用 `javap` 对比;上游提交只看 GitHub 公开页面。
- 探针 SQL 在会话 scratchpad,不入库(附录 A 列出要点)。
- 标 **[实测]** 是跑出来的,**[代码]** 是读代码,**[推断]** 没有直接证据。

## 1 结论摘要

1. 本批的函数分三类，规则各不相同 [实测]:
   - **哈希集合类**(array_distinct、array_union、array_intersect、array_except、arrays_overlap):两版本不同。
     - Spark 3.5:`-0.0 ≠ 0.0`;所有 NaN 是同一个元素(不同位型也合并);输出保留原值。
     - Spark 4.2:`-0.0 = 0.0`,NaN 同上;**输出元素被规范化**(-0.0 写成 0.0,NaN 写成规范 NaN)。
   - **逐个比较类**(array_contains、array_position、array_remove、map_contains_key、element_at(map, k)):两版本相同,
     `-0.0 = 0.0`、`NaN = NaN`。
   - **嵌套元素**(数组的数组、结构体数组)的集合类：两版本都把 -0.0 与 0.0 当同一个元素(3.5 走排序比较,4.2 走规范化),NaN 也合并。
2. SR 现状(两种方言一样，Spark 方言只是把 `array_union` 改写成 `array_distinct(array_concat(..))`):
   - 哈希集合类用 `std::hash` + `==`:`-0.0 = 0.0`(合并后保留先出现的值),**NaN 永不相等**(不去重、不相交、不重叠)。
     与 3.5 在 -0 上不符，与 4.2 在 NaN 和输出规范化上不符，与两版都不符的是 NaN。
   - array_contains / array_position / array_remove 的标量快路径用 `==`:-0 对,**NaN 找不到**。
   - element_at(map, k) 已经对(走 `Column::equals` → 第 21 批的全序比较器)。map_contains_key 不对(改写成 array_contains(map_keys))。
   - 嵌套元素的 array_distinct 走 fnv 字节哈希:-0 与 0 分开(两版 Spark 都合并)。
   - Spark 方言里 `array_except`、`arrays_overlap` 目前直接报不支持(`SparkFunctionCatalog`)。
   - 另发现 FE 常量折叠的 array_contains/position/remove 用 `Double.equals`(按位):`array_contains(array(0.0D), -0.0D)` 折叠成 false,
     列值走 BE 是 true,原生方言同样(第 5.3 节)。
3. 版本差异的来源：上游 **SPARK-54918**(2026-05,提交 `a4aa4adf4fd`)把 `NormalizeFloatingNumbers` 扩到这五个集合函数，给输入包一层
   `transform(x -> normalize(x))`;4.2.0 带它,3.5 没有。之后 **SPARK-59602**(2026-09,`16c3272d893`)把实现挪进表达式内部，语义不变，
   回合到 4.0–4.2 各分支，不在 4.2.0 发行版里。NaN 的合并两版一样，来自 3.x 起就有的 `SQLOpenHashSet.withNaNCheck`。
4. 推荐：Spark 方言下浮点元素的这些函数改走一组新的 BE 函数(`spark_array_*`,按版本取键:3.5 只规范化 NaN 的位,4.2 用
   `spark_float_key` 的位并输出规范化值),复用第 21 批 `spark_dialect_kernels.h` 的 `normalize_floating`/`floating_bits`/`FloatingBitsHash`。
   原生不动。只用现有函数在 FE 拼(第 6 节方案 A)只对逐个比较类可行，集合类做不到或是平方复杂度。

## 2 Spark 两版本实测

元素记号:`0` = 0.0,`-0` = -0.0,`N` = NaN,`N'` = 另一种位型的 NaN(`inf - inf`),`n` = NULL。

| # | 查询 | Spark 3.5.2 | Spark 4.2.0 |
|---|---|---|---|
| D1 | array_distinct([0,-0,N,N,n,1,0]) | `[0.0,-0.0,NaN,null,1.0]` | `[0.0,NaN,null,1.0]` |
| D2 | array_distinct([-0,0,-0]) | `[-0.0,0.0]` | `[0.0]` |
| D4 | array_distinct([-0]) | `[-0.0]` | `[0.0]`(输出规范化) |
| D5 | array_distinct([N,-N,N']) | `[NaN]` | `[NaN]` |
| U1 | array_union([0,N],[-0,N,1]) | `[0.0,NaN,-0.0,1.0]` | `[0.0,NaN,1.0]` |
| U2 | array_union([-0],[0]) | `[-0.0,0.0]` | `[0.0]` |
| U4 | array_union([-0],[1]) | `[-0.0,1.0]` | `[0.0,1.0]` |
| U3 | array_union([N,N],[n,n]) | `[NaN,null]` | 同左 |
| I1 | array_intersect([0,N,1],[-0,N]) | `[NaN]` | `[0.0,NaN]` |
| I2 | array_intersect([-0,N,N],[0,N]) | `[NaN]` | `[0.0,NaN]` |
| I3 | array_intersect([-0,1],[0]) | `[]` | `[0.0]` |
| I6 | array_intersect([-0,0,N,n],[0,n,N]) | `[0.0,NaN,null]` | `[0.0,NaN,null]` |
| E1 | array_except([0,-0,N,1],[-0]) | `[0.0,NaN,1.0]` | `[NaN,1.0]` |
| E2 | array_except([N,0,N],[N]) | `[0.0]` | `[0.0]` |
| E3 | array_except([-0,0,N,N],[1]) | `[-0.0,0.0,NaN]` | `[0.0,NaN]` |
| E4 | array_except([-0,1],[1]) | `[-0.0]` | `[0.0]` |
| E5 | array_except([0,-0,0,N,N,n,n],[5]) | `[0.0,-0.0,NaN,null]` | `[0.0,NaN,null]` |
| O1 | arrays_overlap([N],[N]) | true | true |
| O2 | arrays_overlap([0],[-0]) | **false** | true |
| O3 | arrays_overlap([-0,n],[0]) | NULL | true |
| O4 | arrays_overlap([N,n],[1]) | NULL | NULL |
| C1 | array_contains([N],N) / ([-0],0) / ([0],-0) | true / true / true | 同左 |
| C4 | array_contains([1,n],N) | NULL | NULL |
| P1 | array_position([1,N],N) / ([-0],0) / ([0],-0) | 2 / 1 / 1 | 同左 |
| P3 | array_position([-0,0],0) / ([0,-0],-0) | 1 / 1 | 同左 |
| R1 | array_remove([N,0,-0,1], N) / 0 / -0 | `[0.0,-0.0,1.0]` / `[NaN,1.0]` / `[NaN,1.0]` | 同左 |
| M1 | map_contains_key(map(N,1),N) / (map(0,1),-0) / (map(-0,1),0) | true / true / true | 同左 |
| M2 | element_at(map(N,1),N) / (map(0,1),-0) / (map(-0,1),0) | 1 / 1 / 1 | 同左 |
| N1 | array_distinct([[0],[-0]]) | `[[0.0]]` | `[[0.0]]` |
| N2 | array_distinct([{a:0},{a:-0}]) / array_union([{a:-0}],[{a:0}]) | `[{a:0.0}]` / `[{a:-0.0}]` | `[{a:0.0}]` / `[{a:0.0}]` |
| N3 | array_distinct([[N],[N]]) | `[[NaN]]` | `[[NaN]]` |
| F | FLOAT 元素(非常量形态):distinct([0,-0,N,N]) / union([-0],[0,N]) / except([N,0],[-0]) / contains([N],N) | `[0.0,-0.0,NaN]` / `[-0.0,0.0,NaN]` / `[NaN,0.0]` / true | `[0.0,NaN]` / `[0.0,NaN]` / `[NaN]` / true |

要点:
- 输出顺序两版都是"先出现的保留"(union 先左后右，intersect/except 按左边顺序)。
- 4.2 的输出规范化只发生在集合类;array_remove 不规范化(R1 两版都保留 -0.0)。
- 4.2 ANSI 开与关结果相同(规则不看配置)。
- 常量形态里 `float(-0.0)` 是十进制 -0.0 先转浮点，得到 +0.0,不是真的 -0.0;FLOAT 结论只取非常量形态。
- spark-sql 命令行显示 map 时把 0.0 与 -0.0 两个键并成一个(`map_from_arrays(array(0.0,-0.0), array(1,2))` 3.5 显示 `{0.0:2}`),
  这是显示问题，与第 15 批 allowlist 的说明一致，不是语义。

## 3 两版本差异的源码原因

1. **哈希集合本身两版相同** [代码]:`javap` 对比 3.5.2 与 4.2.0 的 jar,
   - `org.apache.spark.util.collection.OpenHashSet$DoubleHasher.hash` 都是 `Double.doubleToLongBits` 后高低位异或;`FloatHasher` 都是
     `Float.floatToIntBits`;键比较都是 `Object.equals`(装箱 `Double.equals`,按位)。所以 -0.0 与 0.0 哈希不同、比较也不等;
     `doubleToLongBits` 会把所有 NaN 折成规范位型，NaN 本来就会合并。
   - `SQLOpenHashSet$.withNaNCheckFunc/withNaNCheckCode` 两版签名相同:NaN 单独用一个标志记"已出现",不进哈希表。
   - `ArrayDistinct` 的字节码两版只差 Scala 2.12/2.13 的集合调用。
2. **差别在优化器** [实测 + 代码]:4.2 的 `EXPLAIN EXTENDED` 显示 `array_distinct(array(knownfloatingpointnormalized(normalizenanandzero(-z)), ...))`,
   `arrays_overlap` 同样;3.5 原样。`NormalizeFloatingNumbers` 的类在 4.2 引用 `ArrayDistinct`、`ArrayUnion`、`ArrayIntersect`、`ArrayExcept`、
   `ArraysOverlap`,3.5 只引用 `Join`、`Window`、`CreateArray`、`ArrayTransform`(用于嵌套数组的规范化)。规则没有配置开关。
3. **上游提交** [公开页面]:
   - SPARK-54918 `a4aa4adf4fd`(2026-05-27)"Normalize floating numbers in array set operations":扩 `NormalizeFloatingNumbers`,还在
     `FinishAnalysis` 多调一次(所以常量形态在折叠前也被规范化,4.2 的 `array_distinct(array(-0.0D, 0.0D))` 折叠成 `[0.0]`)。
     PR 说明"treat -0.0/0.0 and different NaN representations as equal, consistent with ... joins, window partitions and aggregates"。
   - SPARK-59602 `16c3272d893`(2026-09-20)"Handle floating-point normalization in array set operations":把上面的逻辑计划改写换成表达式内部
     在哈希/比较/输出处规范化,`arrays_overlap` 本地处理;目标分支 master、4.x、4.3、4.2、4.1、4.0,"Each contains the SPARK-54918
     implementation"。本机 4.2.0 仍是改写形态(EXPLAIN 可见),即 4.2.0 发行版不含 59602。两者对外语义相同 [推断,依据 59602 的说明]。
4. **逐个比较类两版相同的原因** [代码,推断]:array_contains/position/remove 用 `ordering.equiv` / `SQLOrderingUtil.compareDoubles`
   (NaN 等于 NaN,-0.0 等于 0.0),不经过哈希集合;map 查找同理。
5. **嵌套元素** [实测 + 推断]:3.5 对非原生元素类型走 `ordering.equiv`,所以 -0 与 0 合并、输出保留先出现的值(N2 union 得 `{a:-0.0}`);
   4.2 由规范化把嵌套里的浮点也改写(规则里的 `ArrayTransform`/`CreateNamedStruct` 递归),输出 0.0。

## 4 SR 现状

### 4.1 实测

列：原生 / Spark 方言 3.5 / Spark 方言 4.2。打勾表示与该版本 Spark 一致。SR 显示 `-0`、`nan`。

| # | SR 原生 | SR Spark 3.5 | SR Spark 4.2 | 对 3.5 | 对 4.2 |
|---|---|---|---|---|---|
| D1 | `[0,nan,nan,null,1]` | 同左 | 同左 | ✗(-0、NaN) | ✗(NaN) |
| D2 | `[-0]` | 同左 | 同左 | ✗ | ✗(应输出 0.0) |
| D4 | `[-0]` | 同左 | 同左 | ✓ | ✗ |
| D5 | `[nan,nan]` | 同左 | 同左 | ✗ | ✗ |
| U1 | 无 array_union | `[0,nan,nan,1]` | 同左 | ✗ | ✗ |
| U2 | 无 | `[-0]` | 同左 | ✗ | ✗ |
| U4 | 无 | `[-0,1]` | 同左 | ✓ | ✗ |
| I1 | `[0]` | 同左 | 同左 | ✗ | ✗ |
| I2 | `[-0]` | 同左 | 同左 | ✗ | ✗ |
| I3 | `[-0]` | 同左 | 同左 | ✗ | ✗ |
| I6 | `[-0,null]` | 同左 | 同左 | ✗ | ✗ |
| E1–E3 | 无 array_except | 报不支持 | 报不支持 | — | — |
| O1 | 0 | 报不支持 | 报不支持 | — | — |
| O2 | 1 | 报不支持 | 报不支持 | — | — |
| O3 | 1 | 报不支持 | 报不支持 | — | — |
| C1 | 0 / 1 / 1 | 同左 | 同左 | ✗(NaN) | ✗(NaN) |
| C4 | 0(原生) | NULL | NULL | ✓ | ✓ |
| P1 | 0 / 1 / 1 | 同左 | 同左 | ✗(NaN) | ✗(NaN) |
| P3 | 1 / 1 | 同左 | 同左 | ✓ | ✓ |
| R1 | `[nan,0,-0,1]` / `[nan,1]` / `[nan,1]` | 同左 | 同左 | ✗(NaN) | ✗(NaN) |
| M1 | 原生无 map_contains_key | 0 / 1 / 1 | 同左 | ✗(NaN) | ✗(NaN) |
| M2 | 1 / 1 / 1 | 同左 | 同左 | ✓ | ✓ |
| N1 | `[[0],[-0]]` | 同左 | 同左 | ✗ | ✗ |
| N2 | `[{0},{-0}]` | 同左 | 同左 | ✗ | ✗ |
| F | `[0,nan,nan]`;union(Spark 方言)`[-0,nan]`;contains 0 | 同左 | 同左 | ✗ | ✗ |

map 构造与 map_from_arrays 的重复键(第 15、16 批已处理)抽查：两版本的 -0/NaN 重复报错与 Spark 一致，不在本批。

### 4.2 代码

| 函数 | SR 实现 | 相等/哈希 | 证据 |
|---|---|---|---|
| array_distinct(标量元素) | `ArrayDistinct<LT>`,`phmap::flat_hash_set<CppType, PhmapDefaultHashFunc>`,逐行 `column.get(index)` 取 Datum | `std::hash<double>`(libstdc++ 对 ±0 同值)+ `==` → -0=0,NaN≠NaN | `be/src/exprs/array_functions.tpp` 37–128;`be/src/column/column_hash.h` 170–190 |
| array_distinct(嵌套元素) | `array_distinct_any_type` | `fnv_hash` 按字节分桶，再 `Column::equals` → -0≠0,同位 NaN 相等 | `be/src/exprs/array_functions.cpp` 1357–1410 |
| array_intersect | `ArrayIntersect<LT>`,哈希同上，比较 `x.value == y.value` | 同 array_distinct | `array_functions.tpp` 524–670 |
| arrays_overlap | `ArrayOverlap<LT>`,`PhmapDefaultHashFunc` 集合;常量参数时 prepare 建一次 | 同上 | `array_functions.tpp` 265–520 |
| array_contains / array_position(标量) | `array_contains_specific<LT>`:`flat_hash_map<CppType,size_t,PhmapDefaultHashFunc>`;`_generic` 的原生快路径 `elements_ptr[j] == target` | `==` | `array_functions.tpp` 2210–2260、2470–2500;`array_functions.cpp` 507–700 |
| array_remove | `_array_remove` 原生快路径 `==`,其他类型 `elements.equals` | `==` | `array_functions.cpp` 190–380 |
| element_at(map, k) | `MapElementExpr` 逐键 `map_keys->equals(j, key)` | `Column::equals` → `compare_at` → 第 21 批 `SorterComparator`(NaN=NaN,-0=0) | `be/src/exprs/map_element_expr.cpp` 97;`column/column.h` 381;`exec/sorting/sort_helper.h` 90–110 |
| Spark 方言 array_union | `fn("array_distinct", fn("array_concat", a, b))` | 同 array_distinct | `fe/.../spark/function/SparkCollectionFunctions.java` 166 |
| Spark 方言 array_contains | 包 NULL 语义的 CASE,内层仍是原生 array_contains | 同上 | 同文件 169–177 |
| Spark 方言 map_contains_key | `array_contains(map_keys(m), k)` | 同上 | 同文件 185–186 |
| Spark 方言 array_except / arrays_overlap | 不支持 | — | `SparkFunctionCatalog.java` 66–72 |
| Spark 方言 array_distinct / array_intersect / array_remove | 直接用原生(列在 `PROVEN_EQUIVALENT`) | — | `SparkFunctionAlignment.java` 74–75 |

### 4.3 FE 常量折叠的不一致(原生也有)

`FoldConstantsRule.constArrayContains/constArrayRemove/constArrayPosition` 用 `constantEqual` → `ConstantOperator.equals` →
`Objects.equals(Double, Double)`(按位):-0.0 ≠ 0.0,NaN = NaN,与 BE 的 `==` 恰好相反 [代码:`FoldConstantsRule.java` 117–148、313–316;
`ConstantOperator.java` 424–440]。实测:
- Spark 方言 `array_contains(array(0.0D), -0.0D)` → 0,`array_position(...)` → 0,`array_remove(array(0.0D,1.0D), -0.0D)` → `[0,1]`;Spark 是 true、1、`[1.0]`。
- 原生 `array_contains([cast(0 as double)], -cast(0 as double))` → 0,同样的值放在列里(C3)→ 1。

这是原生方言里"常量与列结果不同"的缺陷。Spark 方言改走新函数后不再经过这三个折叠(新函数名不在 handlers 表里),原生是否顺手修见第 8 节。

## 5 Spark 语义归纳(实现要照的规则)

记 `k35(x)`:NaN 换成规范 NaN 后取位，-0.0 保留自己的位(即第 21 批的 `spark_float_naaj_key`);`k42(x)`:`normalize_floating` 后取位
(即 `spark_float_key`)。

| 函数 | Spark 3.5 | Spark 4.2 | NULL |
|---|---|---|---|
| array_distinct | 按 `k35` 去重，输出原值，保留先出现的 | 按 `k42` 去重，输出 `normalize(x)` | 只留一个 NULL,位置在第一个 NULL 处 |
| array_union(a,b) | = array_distinct(concat(a,b)) | 同左(4.2 规则) | 同上 |
| array_intersect(a,b) | 左边按 `k35` 去重、右边含该键的元素，按左边顺序，输出原值 | 用 `k42`,输出规范化值 | 两边都有 NULL 时输出一个 NULL |
| array_except(a,b) | 左边按 `k35` 去重、右边不含该键的元素 | 用 `k42`,输出规范化值 | 左边有 NULL 且右边没有时输出一个 NULL |
| arrays_overlap(a,b) | 有共同非空键 → true;否则任一边含 NULL 且两边都非空 → NULL;否则 false;键 `k35` | 键 `k42` | 见左(O3、O4) |
| array_contains / array_position / array_remove / map_contains_key | 键 `k42`(两版相同) | 同左 | 现有 NULL 语义不变(C4 为 NULL;array_position 查 NULL 得 NULL;array_remove 保留数组里的 NULL) |
| 嵌套元素的集合类 | 浮点按 `compare` 相等(-0=0、NaN=NaN),输出原值 | 同左，输出规范化 | — |

## 6 修法比较

### 方案 A:只在 FE 用现有函数拼

- 逐个比较类可行：`array_contains(a, x)` → `array_contains(array_map(e -> spark_float_key(e), a), spark_float_key(x))`;
  array_position 同理(位置不变);array_remove(a, x) → `array_filter(a, e -> e is null or spark_float_key(e) != spark_float_key(x))`,
  外层保留现有的 NULL 处理;map_contains_key 走 array_contains 的改写即可。
  - 代价：每行多一次 array_map(分配一个 BIGINT 数组);常量数组走 `array_contains_specific` 的 prepare 哈希表的快路径失效 [推断];
    视图里存下 `spark_float_key` 调用(第 18 批约定，可读回)。
- 集合类做不到:
  - 先 `array_map(spark_normalize_floating)` 再调原生只能修 4.2 的 -0,NaN 仍不去重(原生 `==`)。
  - 用键数组去重要按下标过滤(`array_position(keys, k) = i`),每行平方复杂度，表达式嵌套 3 层 lambda,且 3.5 要保留原值、4.2 要规范化，两套拼法。
  - 没有"位 → 浮点"的函数，不能在 BIGINT 键上去重后再还原。

### 方案 B:新 BE 函数族(推荐)

- BE:在 `array_functions.tpp` 加 `SparkFloatArraySet<LT, Op>`(只 FLOAT/DOUBLE),Op = DISTINCT / INTERSECT / EXCEPT / OVERLAP /
  CONTAINS / POSITION / REMOVE;第二个参数是版本常量(与 `spark_map_from_arrays` 的 `versionMode` 同一约定)。
  - 键:`flat_hash_set<uint64_t, FloatingBitsHash>` 存 `floating_bits(v35 ? canon_nan(x) : normalize_floating(x))`,
    复用 `spark_dialect_kernels.h` 的 `normalize_floating`、`floating_bits`、`FloatingBitsHash`(第 13、21 批)。
  - 输出:3.5 写原值,4.2 写 `normalize_floating(x)`;NULL 规则按第 5 节。
  - 直接读 `FixedLengthColumn<T>` 的数据与偏移，不走 `column.get(index)` 的 Datum(原生 `ArrayDistinct` 的 TODO 写了这里慢)。
  - CONTAINS/POSITION/REMOVE 不看版本，键恒为 `k42`;也可以只做这三个的 FE 改写(方案 A 的一半)以少写 BE。
- FE(`SparkFunctionRewriter`,分析后知道元素类型，与第 21 批 array_max/min 同一处):
  - Spark 方言里元素是 FLOAT/DOUBLE 的 array_distinct、array_intersect(两个参数)、array_union(改写结果里的 array_distinct)、
    array_contains、array_position、array_remove → `spark_array_*`;
  - `array_except`、`arrays_overlap` 在浮点元素时放行到新函数(目前在 `SparkFunctionCatalog` 里整体报不支持，要改成按类型判断，见第 8 节第 1 条);
  - map_contains_key 不用单独处理(改写成 array_contains 后被上面一条覆盖);element_at(map) 已对。
  - 从 `SparkFunctionAlignment.PROVEN_EQUIVALENT` 去掉 array_distinct、array_intersect、array_remove,或在注释里写明"非浮点元素才等价"。
- 函数 id:spark_functions.py 现最大 400198,新函数 ×2(FLOAT、DOUBLE)约 14 个，从 400199 起。
- 代价估计:BE 约 300–400 行 + gtest;FE 约 80–120 行 + FE 计划测试;test/sql 一个用例目录;harness 探针一组(两版本)。
  性能上新函数比原生 `ArrayDistinct`(逐元素 Datum)快或持平 [推断,未做基准]。

### 方案 C:改原生

与第 21 批"稳定优先、原生不动"的取舍冲突，而且 3.5 与 4.2 的集合语义本身相反，原生只能选一边。不推荐。

## 7 测试建议

- BE gtest:每个 Op × {3.5, 4.2} × {DOUBLE, FLOAT},样本至少含 0、-0、规范 NaN、`0xfff8000000000000` 型 NaN、NULL、重复与顺序;
  overlap 的三值结果;空数组与 NULL 数组。
- FE:Spark 方言浮点元素改写成 `spark_array_*`,整型/字符串元素不改写;常量参数不被 `FoldConstantsRule` 按位折叠。
- test/sql(Spark 方言，用 diff_edges 式的列值，避免常量折叠):第 2 节表里每行一条，期望值取 3.5/4.2 实测，分版本两段。
- harness 探针:`b22_*`,两种形态(常量、`range(1)` 非常量)都放，常量形态里的 FLOAT 用 `cast(-z as float)` 而不是 `float(-0.0)`。

## 8 待人确认

1. **array_except、arrays_overlap 的开放范围**:目前 Spark 方言整体报不支持(arrays_overlap 是因为 NULL 三值语义，array_except 是没有对应函数)。
   新 BE 函数只覆盖浮点元素时，可以只对浮点放行，整型/字符串仍报不支持;或者让新函数对所有标量类型都实现(非浮点键就是值本身),一次放开。
   推荐：本批只放行浮点元素(范围小，与本批主题一致),"非浮点放开"另列一项;理由是非浮点要单独核对 Spark 的 NULL、DECIMAL、字符串排序规则等，本批未调查。
2. **嵌套元素**(数组的数组、结构体数组里的浮点):两版 Spark 都把 -0 与 0 合并，SR 不合并。推荐本批不做，记已知差异
   (使用面小;修要改 `array_distinct_any_type` 的 fnv 字节哈希或在 Spark 方言里递归规范化，代价大)。
3. **3.5 的 `-0.0 ≠ 0.0` 是否跟随**:SPARK-54918 把它当缺陷修了。推荐按版本跟随(与第 13 批 collect_set、第 15 批 map 键按版本分的做法一致),
   `spark_version='3.5'` 保留 -0 与 0 分开。
4. **原生 FE 常量折叠的不一致**(4.3 节):`array_contains/position/remove` 常量与列结果不同，是原生缺陷。推荐不在本批改(原生不动),
   另记一个已知问题。若以后要修，最小改法是浮点元素的这三个函数不做常量折叠，交给 BE(与 BE 的 `==` 一致);
   改成与 BE 相同的比较规则也可以，但要先定原生里 NaN 是否等于 NaN。

## 9 没把握的地方

- SPARK-59602 与 54918 语义相同是依据提交说明推断，未在含 59602 的构建上实测;本机 4.2.0 是 54918 形态。
- 3.5 逐个比较类走 `ordering.equiv`、嵌套元素走排序比较，是由实测结果反推的，没有反编译这几处代码核对。
- arrays_overlap 在 4.2 一边为空数组、另一边含 NULL 的组合没测;3.5/4.2 的 array_intersect 对右边重复 NULL 的计数行为只测了 I6 一种。
- 方案 A 里"常量数组的快路径失效"、方案 B 的性能都是推断，没做基准。
- 嵌套元素里不同位型 NaN 在 SR 的行为(fnv 按字节应分开)未实测。
- 附带观察(与本批无关，没深挖):Spark 3.5 的 `size(map(z+NaN,1,z+NaN,2))` 报 DUPLICATED_MAP_KEY,而 `size(map(z,1,z,2))` 得 2;SR 两者都得 2。
  第 16 批记的"size(map(...)) 按构造器元素个数、不建 map"在 NaN 键上似乎不成立，建议第 16 批的负责人复核。

## 10 实施者清单(第 22 批，构建名 b22fix)

基线 HEAD `3c2fe4a0335`,改动见第 11 节,`size(map(...))` 的复核见第 12 节。下面的命令都在 dev03 上执行，目录为 `$PLAN`,只用固定入口。任何一步与期望不符，贴出原文并 STOP。

### 10.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。同步前缀内变化的文件:be/src 2 个(array_functions.h、array_functions.tpp)、be/test 1 个、
# fe/ 6 个(main 5 个:FunctionSet、SparkCollectionFunctions、SparkFunctionAlignment、SparkFunctionCatalog、
# SparkFunctionRewriter;新测试 SparkB22ArraySetsTest)、gensrc 1 个、toggle-fixes-v.py 1 个
```

### 10.2 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "ArrayFunctionsTest.*" b22-be-green
# 期望:0 FAILED,新增 4 条都跑到
# STOP:编译失败(贴前 30 行，不要自己改代码);任何 FAILED
```

### 10.3 revert-be(先红)

```bash
./cycle/cycle.sh revert-be "ArrayFunctionsTest.spark_array*" V1
./cycle/cycle.sh revert-be "ArrayFunctionsTest.spark_array_distinct_floating_by_version:ArrayFunctionsTest.spark_array_intersect_except_floating_by_version" V2
./cycle/cycle.sh revert-be "ArrayFunctionsTest.spark_arrays_overlap_floating_by_version" V3
# 期望：每条都有 FAILED
# STOP:NOT RED;REVERTED 残留;toggle 失败
```

### 10.4 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkB22ArraySetsTest,SparkFunctionSemanticsTest,SparkFunctionDispositionTest,SparkFunctionAlignmentTest,SparkFunctionAlignmentGuardTest,SparkVersionAlignmentTest,SparkFunctionTest,SparkB21FloatKeysTest,SparkB16LeftoversTest,SparkP0FunctionsTest" b22-fe-green
# 期望：全部通过。不存在的类名从列表里去掉，不要替换
```

### 10.5 revert(先红，前端)

```bash
./cycle/cycle.sh revert SparkB22ArraySetsTest V4
./cycle/cycle.sh revert SparkB22ArraySetsTest V5
./cycle/cycle.sh revert SparkB22ArraySetsTest V6
# 期望：每条都是 RED
```

### 10.6 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 10.7 构建与部署

```bash
./cycle/cycle.sh build b22fix
# 期望：三个 sha 前缀;starrocks_be 和 fe-core 都有变化
./cycle/cycle.sh deploy b22fix
./cycle/cycle.sh status
# 期望：集群 sha 与 stage/b22fix 一致，进程启动时间晚于制品时间
```

### 10.8 test/sql 与 harness

```bash
./cycle/cycle.sh sql-record sql/test_spark_b22_array_sets
./cycle/cycle.sh sql sql/test_spark_b22_array_sets
./cycle/cycle.sh sql sql/test_spark_b21_float_keys
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b18_semantics
```

核对要求:
- 新用例：逐条把 R 和 T 注释里的期望值对照(SR 的布尔显示 1/0,Spark 的 true/false 视为相同)。不一致的条目不要改 T,也不要改 R,贴出来 STOP。
  - K1(嵌套元素)的 R 应是 `[[0.0], [-0.0]]` 和 `[{0.0}, {-0.0}]`(已知差异)。
  - K2 两条应报 `[UNRESOLVED_ROUTINE]`,原因含 `FLOAT and DOUBLE`。
  - 末尾原生对照应为 `[-0,nan,nan]` 与 `0`。
- 其余用例应通过。
- harness:按第 21 批的做法跑 `b22_array_sets.sql` 与 `strings.sql`,两个版本、legacy/ansi 都要跑。`b22_nested` 预期不一致(已知差异),
  按 allowlist 规范加一行;其余 `b22_*` 应全部一致。

### 10.9 停在拆分提交之前

写 `progress-b22.md`,等需求负责人审查放行。拆分提交建议:

1. `[Enhancement] Add Spark array set and search functions for FLOAT/DOUBLE (BE)`:`array_functions.tpp/.h`、gensrc、gtest。
2. `[BugFix] Spark dialect: array set functions and searches of FLOAT/DOUBLE follow Spark (FE)`:FunctionSet、SparkFunctionRewriter、
   SparkCollectionFunctions、SparkFunctionAlignment、SparkFunctionCatalog、`gen_function_catalog.py`、`function_status.csv`、SparkB22ArraySetsTest。
3. `[UT] SQL test and harness probes for Spark array set functions`:`test/sql/test_spark_b22_array_sets`、`b22_array_sets.sql`、allowlist 行。
4. `[Doc] Spark dialect: array set functions of FLOAT/DOUBLE`。
5. 审计材料:`toggle-fixes-v.py`、`cycle.sh`、本报告。

## 11 第 2 步：实现(2026-12-16,人定见 batch22-array-sets.md 第 4 节)

审计代理按方案 B 改了工作树，基线 HEAD `3c2fe4a0335`。没有编译，没有提交，没有碰 hpdev,集群只读查询。

### 11.1 改动清单

| 文件 | 项 | 内容 |
|---|---|---|
| `be/src/exprs/array_functions.tpp` | V1–V3 | 新类 `SparkFloatArraySet<LT>`(只 FLOAT/DOUBLE):`key()` 取位,NaN 一律取规范 NaN 的位,`normalize_zero` 时 -0.0 取 0.0 的位(V1);`output()` 在 4.2 写 `normalize_floating`(V2);`distinct`、`intersect_or_except<bool>`、`overlap`(Spark 的三值规则,V3)、`search<bool>`(contains/position)、`remove`。集合用 `phmap::flat_hash_set<uint64_t, FloatingBitsHash>`,直接读列数据与偏移，不走 Datum。加 `#include "exprs/spark_dialect_kernels.h"`,复用 `floating_bits`、`normalize_floating`、`FloatingBitsHash` |
| `be/src/exprs/array_functions.h` | — | `ArrayFunctions::spark_array_distinct/intersect/except/arrays_overlap/contains/position/remove<type>` 包装 |
| `be/test/exprs/array_functions_test.cpp` | — | 4 条 gtest(见 11.2) |
| `gensrc/script/spark_functions.py` | — | fn id 400199–400212(各 FLOAT、DOUBLE 两个,14 个)。核对过：本分支 `functions.py` 合并后 1176 个 id 无重复;所有本地分支的 `spark_functions.py` 最大 id 是 400198 |
| `FunctionSet.java` | — | 7 个常量 `SPARK_ARRAY_DISTINCT` 等 |
| `SparkFunctionRewriter.java` | V4、V5 | `REWRITTEN_NAMES` 加 7 个名字;`rewriteFloatingArraySet`(array_distinct、array_intersect 两参数、array_except、arrays_overlap,末尾参数 `BoolLiteral(isV42)`;非浮点时前两个回原生，后两个抛 `[UNRESOLVED_ROUTINE]`,原因文本保留 NULL 语义说明);`rewriteFloatingArraySearch`(array_contains、array_position、array_remove);`floatingElementType`(公共元素类型：有 DOUBLE/DECIMAL/LARGEINT 取 DOUBLE,否则 FLOAT;不是数字数组则不改写)。参数按需 CAST 到 `ARRAY<FLOAT/DOUBLE>` |
| `SparkCollectionFunctions.java` | V6 | array_union 里的 array_distinct、array_contains 的 NULL 规则里那一层、array_position、map_contains_key 的 array_contains 改为 `sparkFn`(带 Spark 标记),分析期改写才能看到它们 |
| `SparkFunctionCatalog.java` | — | 删掉 array_except、arrays_overlap 两条(生成器看到改写器里的 `case "array_except"`/`case "arrays_overlap"` 也会去掉，与重新生成的结果一致) |
| `tools/spark-compat/gen_function_catalog.py` | — | EXTRA 里删掉 arrays_overlap,留注释 |
| `SparkFunctionAlignment.java` | — | `PROVEN_EQUIVALENT` 去掉 array_distinct、array_intersect、array_remove(改为"改写"一类，分类测试要求每个名字只属一类) |
| `tools/spark-compat/golden/function_status.csv` | — | array_contains 行改为 fe+be、22(保留 CRLF)。其余几个函数不在该表 |
| `fe/.../SparkB22ArraySetsTest.java`(新) | — | 5 条(见 11.2) |
| `test/sql/test_spark_b22_array_sets/T`(新) | — | 3.5、4.2 两段各 23 条，另有已知差异、非浮点、原生对照;R 由实施者录 |
| `tools/spark-compat/diff/probes/b22_array_sets.sql`(新) | — | 19 条 `b22_*`,数组都 `CAST AS STRING` 比较 |
| `docs/en/sql-reference/Spark_sql_dialect.md` | — | 拒绝清单改为"非 FLOAT/DOUBLE 的 arrays_overlap、array_except";"NaN, signed zero, and result types"加两条(集合函数按版本、查找类两版相同;嵌套元素与原生常量折叠写成已知差异) |
| `plan-audit/toggle-fixes-v.py`(新)、`cycle/cycle.sh` | — | V1–V6;`revert` 认 V(只能按项撤，全量撤改不含 -v.py),`revert-be` 认 V,同步前缀加 `v` |

本机核对:
- `toggle-fixes-v.py off` 再 `on` 全量往返一次、每项各往返一次，前后 `git diff` 的 sha256 相同;重复 off/on 跳过，无 REVERTED 残留。
- `bash -n cycle.sh` 通过。
- T 文件与探针里的每条 Spark 查询，在本机 Spark 3.5.2 与 4.2.0(t22、diff_edges 用临时视图造同样的值)上跑过，输出与 T 注释、第 2 节一致。

### 11.2 测试

| 层 | 用例 | 覆盖 |
|---|---|---|
| BE gtest | `ArrayFunctionsTest.spark_array_distinct_floating_by_version` | 3.5/4.2、另一种位型的 NaN(3.5 输出保留原位、4.2 输出规范 NaN)、NULL 行、空数组、FLOAT 常量数组 |
| BE gtest | `ArrayFunctionsTest.spark_array_intersect_except_floating_by_version` | 第 2 节 I1、I6、E1、E3、E5、I3/E4,常量右数组 |
| BE gtest | `ArrayFunctionsTest.spark_arrays_overlap_floating_by_version` | O1–O4、空数组为 false、NULL 行 |
| BE gtest | `ArrayFunctionsTest.spark_array_contains_position_remove_floating` | C1、C4、P1、R1,NULL 查找值、NULL 行,FLOAT 常量查找值 |
| FE | `SparkB22ArraySetsTest` 5 条 | 两版本的版本常量、混合类型、非浮点回原生或拒绝、查找类与 map_contains_key、原生方言不变 |
| test/sql | `test_spark_b22_array_sets` | 端到端，期望值是本机 Spark 实测 |
| harness | `b22_array_sets.sql` | 两版本 |

已有测试受影响的地方(读代码判断，未跑):
- `SparkFunctionSemanticsTest.testFunctionsRejectedForASilentDifference`:`arrays_overlap(c2, c2)`(`ARRAY<INT>`)现在在分析期被拒，消息仍含 `NULL`,应通过。
- `SparkFunctionDispositionTest`:arrays_overlap 从"拒绝"移到"改写",array_distinct/array_intersect/array_remove 从"等价"移到"改写",每个名字仍只属一类，应通过。
- `SparkVersionAlignmentTest`(`size(array_distinct(array(1)))`)、`strings.sql` 的 `size_contains`:整型/字符串，不改写。

### 11.3 已知差异(人定不做)

1. 嵌套元素：数组套数组、结构体数组里的浮点不规范化。`array_distinct(array(array(0.0), array(-0.0)))` Spark 两版都是 `[[0.0]]`,SR 是 `[[0.0], [-0.0]]`(`array_distinct_any_type` 按 fnv 字节哈希)。T 的 K1、探针 `b22_nested` 记录现状，文档已写。
2. 原生方言的 FE 常量折叠:`FoldConstantsRule` 对常量数组的 array_contains/array_position/array_remove 用 `Double.equals` 按位比较，`array_contains([0.0], -0.0)` 常量折叠为 false,列值走 BE 是 true。Spark 方言改走 `spark_array_*` 后不经过这三个折叠。文档已写。
3. 非浮点元素的 array_except、arrays_overlap 仍报不支持(另列)。

## 12 第 16 批 `size(map(...))` 复核(本机 Spark 3.5.2、4.2.0,ansi 关)

结论：第 16 批的说法只对了一部分。Spark 不是"对构造器一律取元素个数",而是 `ConstantFolding` 里的一条规则(3.5.2 与 4.2.0
源码相同,`optimizer/expressions.scala`):

```scala
case Size(c: CreateMap, _) if c.children.forall(hasNoSideEffect) => Literal(c.children.length / 2)
// hasNoSideEffect:Attribute、Literal、非 ANSI 下的 Cast(子节点也满足)、确定性的 NoThrow 表达式(子节点也满足)
```

`size(array(...))` 同理。键或值里只要有一个是会抛错的计算表达式(如 `d + 0`,`Add` 不是 `NoThrow`),就不折叠，照常建 map,
重复键报 `DUPLICATED_MAP_KEY`。实测(两版结果相同;`pq` 是 parquet 表,d 为 0.0、-0.0、NaN 三行):

| 查询 | Spark 3.5.2 | Spark 4.2.0 | SR Spark 方言 |
|---|---|---|---|
| `size(map(d, 1, d, 2))`(d = 0.0) | 2(计划里已是常量 `2`) | 2 | 2 |
| `size(map(d, 1, d, 2))`(d = NaN) | 2 | 2 | 2 |
| `size(map(s, 1, s, 2))`(字符串列) | 2 | 2 | — |
| `size(map(d, 1, 0.0D, 2))` | 2 | 2 | — |
| `size(map(d + 0, 1, d + 0, 2))`(d = 0.0) | **DUPLICATED_MAP_KEY 0.0**(计划里仍是 `size(map(...))`) | 同左 | 2 |
| `size(map(z + double('NaN'), 1, z + double('NaN'), 2))` | **DUPLICATED_MAP_KEY NaN** | 同左 | 2(`n + 0` 形式实测) |

另:对 `VALUES` 临时视图(LocalRelation)查询时，`ConvertToLocalRelation` 在优化期按解释执行求值,`size(map(d,1,d,2))` 也会报错;
真实表(harness 的 diff_t、上表的 parquet)不会。本报告第 9 节最后一条把它归因到 NaN,不对;与键是否 NaN 无关，看键值是不是
"无副作用"表达式。

与第 16 批的差别:SR 的 `SparkCollectionFunctions.constructorSize` 对任何构造器都返回元素个数，键值是计算表达式时 Spark 报错、
SR 返回个数。第 16 批的探针 `b16_size_constructor` 只用了列(`f`、`g`)和常量，所以没测到。本批按人定不改代码，报需求负责人。
可选修法(未做):`constructorSize` 只在每个键值都是列引用、常量或非 ANSI 的 CAST 时折叠，其余走 `spark_map_from_arrays` 后取 size。

## 附录 A 探针要点

Spark 非常量形态模板:`select <expr> from (select cast(id as double) z from range(1))`,其中 0 = `z`,-0 = `-z`,NaN = `z+double('NaN')`,
1 = `z+1.0D`,FLOAT 用 `cast(-z as float)`。命令:
`JAVA_HOME=/usr/java/jdk-17.0.17 /opt/cluster/spark/oss-3.5.2/bin/spark-sql --master 'local[2]' --conf spark.ui.enabled=false --hiveconf hive.cli.errors.ignore=true -S -f <文件>`
(4.2 用 `jdk-21.0.9` 与 `oss-4.2.0`)。

SR 模板:`select <expr> from (select c_double z from spark_diff.diff_edges where id=1) a, (select c_double nz from ... where id=2) b,
(select c_double n from ... where id=3) c`,前置 `set sql_dialect='spark'; set spark_version='3.5'|'4.2'; set spark_ansi_enabled=...`;
原生把 `array(...)` 写成 `[...]`、`map(k, v)` 写成 `map{k:v}`。
