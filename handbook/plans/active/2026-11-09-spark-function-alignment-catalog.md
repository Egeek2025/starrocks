# Spark 方言函数全量对齐方案（catalog）

- Status: draft（2026-11-09，供评审；与本目录 `2026-11-09-spark-function-alignment.md` 配套）
- 范围：Spark 3.5.2 的 **413** 个函数名，逐名给出唯一归宿
- 治理口径（2026-11-09 人确认，取代旧口径）：**同名函数一律按 Spark 语义覆盖**；Spark 独有的能力
  不新增（平台特有功能留在各自引擎）；StarRocks 独有的函数不受影响。同一份 SQL 在两侧应给出相同结果；
  做不到的必须**显式拒绝**，不允许静默不同。
- 旧文档 `2026-11-09-spark-function-alignment.md` §3 的"top 20 允许接受"三项（`sum(DECIMAL)`、`cast` 列数据、
  `regexp_*` 非常量 pattern）在新口径下需要重新处置，见 §5 的 D2/D3。
- 记号（唯一处置码）：

| 码 | 含义 |
|---|---|
| `-` | 同名同义，直通，无需动作（名单级；golden 抽样覆盖） |
| `R1` | 解析期改写，已完成（`Spark2SRFunctionCallTransformer`） |
| `R2` | 分析期改写，已完成（`SparkFunctionRewriter` / `BusinessUdfAliasRewriter`） |
| `R3` | **待实现** FE 改写（可行性已核对） |
| `N` | 需要新的 BE 实现（仅当人点名该函数组时才做） |
| `X` | 显式拒绝，附原因（`SparkFunctionCatalog` 或 `unsupported()`） |
| `P` | 平台语义，接受并记录（版本、用户、元数据、时区模型、近似算法） |
| `S` | 语法结构，由 parser 处理，不是函数 |

## 1. 总览

| 分组 | 数量 | 处置 |
|---|---|---|
| 同名函数 | 207 | 103 直通 + 6 R2 + 1 已映射（`power`）+ 59 R1 + 28 待办 + 10 拒绝（2026-11-09 评审：`date_format`/`from_unixtime`/`unix_timestamp`/`to_date` 从 R1 移入待办） |
| Spark 独有 | 206 | 19 语法 + 84 已映射 + 103 见 §3（8 已覆盖 / 12 候选 / 2 转 N / 81 拒绝；转 N 的是 `to_char`/`to_varchar`） |
| StarRocks 独有 | 361 | 不动作（平台能力，方言下照常可用） |

**同名待办是 §2.4 的 24 项 + §2.4a 的 4 项（`date_format`/`from_unixtime`/`unix_timestamp`/`to_date`）**，
其中真正改变取值的是 8 项（`locate`/`position`、`split_part`、`now` 族精度、`avg(DECIMAL)`、
`ceil/floor(DECIMAL)`、`date_format` 族、`to_char` 族）；`sum(DECIMAL)`/`abs(整数)` 等只差声明类型（§2.6），
其余 59 个同名函数已经改写完成。`to_char`/`to_varchar` 属 Spark 独有（§3.3），处置由拒绝改为 **N**，
不计入 207。跨函数策略见 §5（D1/D2/D3/D6 已定，D4/D5 待拍板）。以下是同名函数的优先级清单：

| 优先级 | 项 | 处置 |
|---|---|---|
| P0-1 | `locate` 3 参 NULL start | R3（缺陷） |
| P0-2 | `position` 3 参 | R3（缺陷） |
| P0-3 | `split_part` 空分隔符/负 part/报错文案 | N（`spark_split_part`） |
| P0-4 | `now` / `current_timestamp` / `localtimestamp` 精度 | R3 |
| P0-5 | `avg(DECIMAL)` 返回类型（scale 不同，**值不同**） | N（`spark_avg` BE 聚合 + FE 改名） |
| P0-6 | `ceil/floor(DECIMAL)`（SR 经 DOUBLE 中转，**值不同**） | N（`spark_ceil`/`spark_floor` + FE 改名） |
| P0-7 | `date_format` 族 / 日期解析族（SimpleDateFormat + LEGACY） | N + R1 |
| P0-8 | `to_char` 族（数字格式化；3.5.2 只收 DECIMAL） | N |
| P1-0 | `sum(DECIMAL)` 返回类型（**只差类型**，值在 Spark 范围内完全一致） | R3 可选 / P |
| P1-0b | `abs(整数)` 返回类型（**只差类型**；Spark 在最小值回绕，SR 是真值） | R3 可选 / P |
| P1-0c | `array_position` / `grouping` / `percentile_approx` / `unhex` 返回类型 | R3 可选 |
| P1-1 | `percentile_cont` / `percentile_disc` 的 `WITHIN GROUP` 语法 | R3（parser） |
| P1-2 | `get_json_object` / `json_tuple` 原始文本与空白 | R3（先探针）或 N |
| P1-3 | `ceil/floor(expr, scale)`、`decode(binary, charset)`、`arrays_overlap` | R3 候选 |
| P1-4 | `date_part`/`datepart`/`json_object_keys`/`inline_outer`/`sql_keywords` 未定义 | R3 或 X |
| D1 | NaN/Infinity 数值模型（约 15 个函数） | 已定：第一级做（约 15 个 `spark_*`），第二级按业务 |

## 2. 同名函数 207（逐名）

### 2.1 直通：103（`-`）

名单级同名同义、无改写。风险最高的是浮点/排序/集合边界，已在下表后单列探针项。

```
array_append, array_distinct, array_intersect, array_join, array_max, array_min,
array_remove, array_repeat, ascii, assert_true, atan, atan2, bin, bool_or, cbrt,
char_length, character_length, coalesce, conv, corr, cos, cosh, count_if,
covar_pop, covar_samp, crc32, cume_dist, curdate, current_date, current_timezone,
current_user, day, dayofmonth, dayofweek, dayofyear, degrees, dense_rank, e,
find_in_set, grouping, grouping_id, hex, hour, ifnull, ilike, instr, last_day,
lcase, left, like, lower, map_concat, map_filter, map_from_arrays, map_keys,
map_values, max, md5, min, minute, mod, month, named_struct, negative, ntile,
percent_rank, pi, pmod, positive, quarter, radians, raise_error, rank,
regexp_count, repeat, reverse, right, row_number, second, session_user, sha2,
sin, sinh, space, stddev_pop, stddev_samp, tan, tanh, transform_keys,
transform_values, translate, ucase, unhex, upper, url_decode, url_encode, user,
uuid, var_pop, var_samp, weekday, weekofyear, year
```

已验证的边界（防止回归）：`left/right` 负长度两侧都是空串（Spark `Left` = `Substring(str,1,len)`，
`len<=0` → `''`；SR `substr_const_not_null` 在 `len<=0` 时返回空串，`string_functions.cpp:430-433`）；
`sinh/cosh` 溢出两侧都是 `Inf`（SR 只做 NaN 检查，`math_functions.cpp:318/321`）；`log2(0)` 两侧都是
`-Inf`（`math_functions.cpp:242`）。

上表中的 `grouping`、`unhex`、`negative`/`positive` 是**同名同义但返回类型不同**（§2.6），
本表按"直通"记账，不代表类型逐位相同。

仍需一次 golden 探针（不影响处置，只补证据）：`max_by/min_by` 的并列与 NULL、`any_value` 的
ignoreNulls、`map_entries` 的 struct 字段名（见 2.4）、`percentile_disc` 的调用形态（见 2.4）、
`map_concat/map_filter` 的键序、`array_join` 的 NULL 元素。

### 2.2 分析期改写（`R2`；同名 6 个，另列 3 个 Spark 独有名）

| 函数 | Spark | SR 改写 | 证据 |
|---|---|---|---|
| `concat` | 任一 NULL → NULL；数组取并集后拼接 | 按参数类型分支 | `SparkFunctionRewriter.java:86` |
| `concat_ws` | 跳过 NULL；数组先展开 | 按类型分支 | `:88` |
| `length` | 字符数（binary 为字节数） | `char_length` / `length` | `:90` |
| `if` | 条件必须 BOOLEAN | 类型检查 + NULL 字面量放行 | `:92` |
| `nullif` | 只统一比较类型，返回左参数类型 | `if(l=r, NULL, l)` | `:94` |
| `round` | `round(double)` 返回 DOUBLE，HALF_UP | 类型感知 | `:96` |
| `first`/`last`/`first_value`/`last_value` | 聚合/窗口 + ignoreNulls | `any_value`/窗口改写 | `:98-101` |
| `size`（Spark 独有，见 §3） | array/map 元素数 | `array_length`/`map_size` | `:84` |
| `sequence`（Spark 独有，见 §3） | 生成数组 | `array_generate` | `:103` |

### 2.3 解析期已改写：59（`R1`）

全部已实现，按域列出；实现位置 `SparkStringFunctions.java` / `SparkDateTimeFunctions.java` /
`SparkMathAggFunctions.java` / `SparkCollectionFunctions.java`。

**字符串/正则/JSON/URL（23）**
`char`, `locate`, `lpad`, `rpad`, `ltrim`, `rtrim`, `trim`, `substr`, `substring`, `replace`,
`split`, `split_part`, `substring_index`, `regexp`, `regexp_extract`, `regexp_extract_all`,
`regexp_replace`, `regexp_substr`, `str_to_map`, `to_binary`, `parse_url`, `struct`, `map`

- 边界规则：`substring(s,0,n)` → 从 1 开始；两参 `trim/ltrim/rtrim` 参数顺序反转；`lpad/rpad` 负长度 → `''`；
  `split` 是正则且 limit 计最大段数；`regexp_replace` `$1`→`\1`、第 4 参起始位置；`regexp_extract` 组号
  范围检查；`struct`→`row`；`map()`→`MapExpr`；`str_to_map` 分隔符必须是常量普通字符串；
  `parse_url` 3 参仅支持 `QUERY`。
- 残差（D4/D5，见 §5）：非常量 pattern 走 RE2（Java 正则特性拒绝）；`parse_url` 返回值不解码；
  `str_to_map` 的分隔符若不是普通字符串则拒绝。

**日期时间（10）**
`add_months`, `date_add`, `date_sub`, `datediff`, `date_diff`, `next_day`, `date_trunc`, `trunc`,
`timestampadd`, `timestampdiff`

- `date_trunc` 未知单位 → NULL；`trunc` 只接受日期单位；`timestampdiff` 无 `MICROSECOND`；
  `date_add/date_sub/add_months` 外层 CAST DATE。
- `date_format`/`from_unixtime`/`unix_timestamp`/`to_date` 的 4 个位置已移入 §2.4a（常量格式串的
  Java→`%` 翻译继续保留，见该节）。

**集合/窗口（8）**
`array_contains`, `array_position`, `array_sort`, `cardinality`, `element_at`, `transform`,
`first_value`, `last_value`

- `array_contains`：未命中且数组含 NULL → NULL；`element_at`/`try_element_at` 负下标由分析期处理；
  `get(arr,i)` 0 基；`array_position` 的返回类型问题见 2.4。

**聚合/数学（18）**
`ceil`, `ceiling`, `floor`, `sign`, `std`, `stddev`, `variance`, `greatest`, `least`, `decode`,
`count`, `approx_count_distinct`, `percentile_approx`, `array_agg`, `isnull`, `isnotnull`,
`lag`, `lead`, `rand`, `random`

- `sign`→DOUBLE；`std/stddev`→`stddev_samp`；`variance`→`var_samp`；`greatest/least`→`array_max/min`
  （跳过 NULL，全 NULL 才 NULL）；`count(a,b,…)` 用 `iff(allNotNull,1,NULL)`；`approx_count_distinct`
  丢弃 rsd；`percentile_approx` 丢弃 accuracy；`lag/lead` 允许 0 与负 offset。

### 2.4 待办：24（`R3` / `N` / `P`）+ §2.4a 的 4（同名日期族）

| # | 函数 | Spark 3.5.2 | StarRocks | 处置 | 工作量 | 证据 |
|---|---|---|---|---|---|---|
| 1 | `locate(sub,str,pos)` | NULL start 按“先判 start”返回 **0**（即使 needle/str 为 NULL）；空 needle **不是差异**：pos≥1 恒为 1，pos≤0 为 0 | NULL start → NULL；空 needle 结果相同 | **R3 缺陷**：`if(pos IS NULL, 0, locate(sub,str,pos))`；`pos` 非常量时求值两次 | 0.5d | Spark `stringExpressions.scala:1869-1892`；SR `locate.cpp:100-263`；现实现 `SparkStringFunctions.java:165-174` |
| 2 | `position(sub IN str[, pos])` | 同 `locate` 3 参 | 未改写，静默走 SR 语义 | **R3**：复用 #1 的包装 | 0.2d | `SparkStringFunctions.java:180` |
| 3 | `split_part(str,delim,part)` | 空 delim **不切分**：part ±1 = 整串，其余 = ''；part 0 运行期报错；负 part 从尾部数；任一参数 NULL → NULL | 负 part 已支持（`split_part.cpp:84-119`）；空 delim 文案错误；非常量 part=0 静默返回 '' | **N**：BE `spark_split_part` + FE 解析期改名。FE 的 `if`+`raise_error` 不可用——`VectorizedIfExpr` 总求值 then 分支（`condition_expr.cpp:230-240`），`raise_error` 对任何非 NULL 行都抛（`string_functions.cpp:5050-5063`）；且 `if(abs(part)=1,str,'')` 在 part 为 NULL 时返回 ''。常量 part=0 仍在解析期报错 | 1d | Spark `UTF8String.java:1029-1041`、`ElementAt`；`SparkStringFunctions.java:135-150` |
| 4 | `now()` / `current_timestamp()` / `localtimestamp()` | 微秒精度（TIMESTAMP） | 秒精度 | **R3**：`now`/`current_timestamp` 改写为 6 精度重载（`functions.py:544-545`；`TimeFunctions::now` 支持 0..6，`time_functions.cpp:419-460`）；`localtimestamp` 同改，另见 D3 时区模型 | 0.5d | `2026-11-05-...-reconciliation.md:103` |
| 5 | `sum(DECIMAL(p,s))` | `DECIMAL(min(p+10,38),s)`；**累加溢出该类型时结果为 NULL**（Spark 的 `UnsafeRowWriter` 溢出置 NULL，`UnsafeRowWriter.java:184-220`） | `DECIMAL128(38,s)`；38 位内返回真实值（累加用 `+=`，`sum.h:59-65`） | **P1 可选 R3**：值没有精度损失（scale 相同），只是**声明类型更窄**。若要求 schema/下游类型推导完全一致，外层 `CAST(... AS DECIMAL(min(p+10,38),s))`（SR cast 溢出默认 NULL，`cast_expr.cpp:1179-1221`）；否则记录为"StarRocks 类型更宽、取值是真值的超集"，不视为错误 | 1d | Spark `Sum.scala:74-81`、`decimalExpressions.scala:215-244`；SR `aggregate_resolver_sumcount.cpp:24-35` |
| 6 | `avg(DECIMAL(p,s))` | `DECIMAL(bounded(p+4,s+4))`，中间按大 scale 除、最终 HALF_UP | `s+6`（s≤6）/ `12`（s=7..12）/ `s`（s>12），BE 在 `decimal_div_integer` 里已按该 scale 做过一次 `div_round`（`arithmetic_operation.h:430-441`） | **P0 N**：BE 聚合 `spark_avg`（仅 DECIMAL32/64/128）+ FE 改名；复用 sum/count 状态，finalize 按 `min(s+4,38)` 位 **只除一次**，`agg/distinct.h:835` 的 `DISTINCT` 路径同步。外层 round+CAST 会**两次舍入**（实测 SR `0.004951` vs Spark `0.004950`）。**注意**：FE 需在 `DecimalV3FunctionAnalyzer` 加 `spark_avg` 专门分支，现有 avg 逻辑按名字匹配 `AVG`，不会覆盖新名 | 1.5-2d | Spark `Average.scala:85`；SR `DecimalV3FunctionAnalyzer.java:756-770`、`avg.h:242`；旧文档 §7 #11 |
| 7 | `abs(TINYINT/SMALLINT/INT/BIGINT)` | 返回入参类型；最小值 `abs` 溢出回绕（如 `abs(INT_MIN)=INT_MIN`） | 整数逐级加宽：`abs(INT)`→BIGINT、`abs(BIGINT)`→LARGEINT、`abs(SMALLINT)`→INT、`abs(TINYINT)`→SMALLINT（`functions.py:38-44`）；最小值返回真实绝对值 | **P1 可选 R3**：与 `sum` 同类——**只差类型**，且是 Spark 在最小值回绕/变错，SR 返回真值。若要求类型一致：`CASE WHEN x = <min> THEN <min> ELSE CAST(abs(x) AS <type>) END`（四种整型） | 0.5d | Spark `arithmetic.scala:165`；`math_functions.cpp:275-288`；`functions.py:38-44` |
| 8 | `array_position(arr,v)` | 返回 **BIGINT**；未找到 0；NULL 查找值 → NULL | 返回 INT | **P1 可选 R3**：外层 `CAST(... AS BIGINT)`（只差类型，值相同） | 0.2d | Spark `collectionOperations.scala:2159-2240`；`SparkCollectionFunctions.java:152-153` |
| 9 | `percentile_cont(p)` / `percentile_disc(p)` | `WITHIN GROUP (ORDER BY x)` 有序集聚合 | 2 参普通聚合 / FE 函数 | **R3（parser）**：支持 `WITHIN GROUP` 语法并映射到 SR 同名聚合；线性插值/离散取值的边界按 3.5.2 固定测试 | 2d | `FunctionSet.java:331-333` |
| 10 | `get_json_object` | 路径方言（`[*]`、`$..`）＋ Jackson RawStyle **原始紧凑文本** | 重新序列化（`{"b": 1}`）；路径子集 | **R3 先探针**：若 `get_json_string` 对非标量返回原始切片 → FE 改写；否则 **N**（新 BE 函数，需点名） | 1-3d | Spark `jsonExpressions.scala:127-180`；旧文档 §7 #20 |
| 11 | `json_tuple` | 同上（原始文本） | 生成器可用但空白不同 | 与 #10 同根因，一并处置 | — | 旧文档 §7 #14 |
| 12 | `sqrt(x<0)` | `NaN` | `NULL` | **D1** | 见 §5 | `math_functions.cpp:333` |
| 13 | `asin` / `acos` / `pow` | 非法域/溢出 → `NaN` / `Inf` | `NULL` | **D1** | 见 §5 | `math_functions.cpp:317/320/356` |
| 14 | `ln` / `log` / `log10` | `0`→`-Inf`，负数→`NaN` | `NULL`（非正检查） | **D1** | 见 §5 | `math_functions.cpp:330-332` |
| 15 | `log2` | 负数→`NaN`（0 已对齐） | `NULL` | **D1** | 见 §5 | `math_functions.cpp:242` |
| 16 | `exp` | 溢出→`Inf` | `NULL`（InfNan 检查） | **D1** | 见 §5 | `math_functions.cpp:328` |
| 17 | `cot` / `csc` | `cot(0)`/`csc(0)` → `Inf` | `NULL`（零检查/除法零检查） | **D1** | 见 §5 | `math_functions.cpp:310-314`；`SparkMathAggFunctions.java:137` |
| 18 | `expm1` / `log1p` / `acosh` / `atanh` | 溢出/非法域 → `Inf`/`NaN` | **已实现（2026-11-10）**：组合式改写由 BE 直接执行 Spark 3.5.2 公式（fn_id 400038-400045），不再返回 NULL | **D1（已实现）** | 见 §5 | `SparkMathAggFunctions.java:141-146`；`be/src/exprs/math_functions.cpp` |
| 19 | `version()` | Spark 版本 | SR 版本（`8.0.33` 等） | **P** 接受并记录（引擎身份） | — | 旧文档 §7 #18 |
| 20 | `spark_partition_id()` / `input_file_*` | 真实分区/文件元数据 | `0` / `''` / `-1` | **P** 接受并记录（平台元数据；文档需提示不可用于分区裁剪/分组） | — | `SparkMathAggFunctions.java:318-321` |
| 21 | `ceil/floor(expr[, scale])` | 1 参：`ceil(DECIMAL(p,s))` → `DECIMAL(p-s+1,0)`，精确；2 参：按 scale 舍入 | 1 参：**只有 DOUBLE 重载**（`functions.py:66-75`），DECIMAL 走隐式 CAST 到 DOUBLE（`PrimitiveType.java:177-181`）再 `DOUBLE→BIGINT`，**大数丢精度/溢出**；2 参：未实现，显式拒绝 | **P0 N（1 参 DECIMAL 值不同）**：BE 新增 `spark_ceil`/`spark_floor`（DECIMAL32/64/128 → `DECIMAL(p-s+1,0)`，复用 `decimal_round` 的 `ROUND_CEILING`/`ROUND_FLOOR`）+ FE 分析期改名（`ExpressionAnalyzer.java:1241` 的 R2 钩子在隐式 CAST 之前，能看到 DECIMAL 实参）；整数/浮点保持原名。**2026-11-09 核实**：FE 的 `CAST` 是 HALF_EVEN 不是截断（`decimal_cast_expr.h:104-109`），`truncate`+CASE 又要求值 2-3 次，均不可用。**P1（2 参）**：BE 可顺带提供 2 参重载（scale 须常量），本批可选 | 1.5d | `SparkMathAggFunctions.java:122-124`；`functions.py:66-75`；`PrimitiveType.java:177-181` |
| 22 | `decode(binary, charset)` | binary→string（默认 UTF-8） | 2 参形式拒绝；≥3 参是业务 Oracle `decode` | **R3 候选**：2 参且 charset=UTF-8 时 `CAST(binary AS VARCHAR)`；其他 charset 拒绝。业务短名冲突见 D6 | 1d | `SparkMathAggFunctions.java:99-116` |
| 23 | `arrays_overlap(a,b)` | 无交集且任一含 NULL → NULL；否则 false | 返回 false | **R3 候选**：用 `array_intersect` + `array_contains(..., NULL)` 精确改写 | 0.5d | `SparkFunctionCatalog.java:70-72` |
| 24 | `max_by/min_by` / `any_value` / `map_entries` | 并列取首个；struct 字段名 `key/value` | 待探针 | **探针 → 必要时 R3**（`map_entries` 字段名不同则外层 `CAST`/`named_struct` 重命名） | 0.5d | — |

### 2.4a 评审新增：`date_format` 族与 `to_char` 族（2026-11-09）

基线：Spark 3.5.2 + `timeParserPolicy=LEGACY` + ansi=false（格式化/解析走 `java.text.SimpleDateFormat`）。
施工细节见 `2026-11-09-spark-function-alignment-execution.md` §2.6 / §2.7。

| 组 | 现状（SR Spark 方言） | 实测差异 | 处置 | 工作量 |
|---|---|---|---|---|
| `date_format` / `from_unixtime` / `unix_timestamp` / `to_date`（+ §3.2 的 `to_timestamp`/`to_unix_timestamp`/`try_to_timestamp`） | Java→`%` 翻译（`SparkDateTimeFunctions.java:118-152`）；格式串必须是常量 | `Y/w/u/D/F/W/a/h/k/K/z/Z/X` 被拒绝；`S` **静默不同**（Spark `.000123` vs SR `.123456`）；`to_date('2026-03-05','yyyy-mm-dd')` Spark `2026-01-05` vs SR NULL；`to_timestamp(...SSSSSS)` Spark NULL vs SR 能解析；列/表达式格式串被拒绝 | **N + R1**：BE `spark_date_format` + 解析族（`spark_to_date`/`spark_to_timestamp`/`spark_unix_timestamp`）；只含可精确等价字母的常量格式串**保留** `%` 翻译，以维持 `SimplifiedDateColumnPredicateRule` 的分区裁剪 | 3-4d |
| `to_char` / `to_varchar`（Spark 独有，§3.3 原为拒绝）；`to_number` / `try_to_number` 同族 | Spark 方言下一律拒绝（与默认方言的 Oracle `to_char` 冲突，见 D6） | `to_char(1234.5,'9,999.99')`=`1,234.50`；`'000'`=`012`；`'999.99MI'`=` 12.30-`；`'$99,999.9'`=`$ 1,234.5`；位数不够 `##`；非常量格式串报 NON_FOLDABLE_INPUT；3.5.2 只收 DECIMAL | **N**：`to_char`/`to_varchar` 解析期改名到 BE `spark_to_char(DECIMAL, VARCHAR)`（§3.3 拒绝数 83→81）；`to_number`/`try_to_number` 共用同一个格式解析器（本批可选，未做前仍拒绝） | 1.5-2d |

### 2.5 同名但显式拒绝：10（`X`）

| 函数 | 原因（已写入 `SparkFunctionCatalog`） | 结论 |
|---|---|---|
| `aes_encrypt` / `aes_decrypt` | Spark 默认 AES-GCM，SR 默认 AES-128-ECB | 保持拒绝；如需支持必须显式传 mode/padding 且 BE 有对应实现 |
| `arrays_overlap` | 见 2.4 #23 | 可升级为 R3（建议） |
| `arrays_zip` | struct 字段名 Spark `0,1,…` vs SR `col1,col2,…` | 保持拒绝（可 `named_struct` 重命名但成本高、收益低） |
| `bitmap_count` | Spark 的 bitmap 是定长 bit 数组，不是 SR BITMAP | 保持拒绝（格式不兼容） |
| `current_time` | SR 无 TIME 类型 | 保持拒绝（平台能力） |
| `hll_union` / `hll_union_agg` | Spark HLL sketch 二进制格式不同 | 保持拒绝（格式不兼容） |
| `initcap` | Spark 只在空白后大写，SR 还在 `-`/`_` 后大写 | 保持拒绝（可用 `regexp_replace` 手工表达） |
| `to_json` | JSON 文本格式不同（字段序/空白/类型） | 保持拒绝；调用量 24,681，若业务要求再评估 **N**（沿 D2 统一 JSON 模型） |

### 2.6 只差返回类型（值正确，P1 可选）

这一类与 `sum` 同性：**StarRocks 算的是数学真值，Spark 的声明类型更窄**（或在边界上溢出变 NULL/回绕）。
它们不是 StarRocks 的错误；只有"下游按 schema 推导类型"或"结果写回 DECIMAL 列"时才会观察到差异。
按 D2 的决定，可以统一在外层 `CAST` 到 Spark 的声明类型（`CAST` 溢出默认 NULL，与 Spark 行为一致），
也可以记录为"StarRocks 类型更宽、取值是真值的超集"。

| 函数 | Spark 返回 | StarRocks 返回 | 值的差异 | 证据 |
|---|---|---|---|---|
| `sum(DECIMAL(p,s))` | `DECIMAL(min(p+10,38),s)`，溢出→NULL | `DECIMAL128(38,s)`，真值 | 仅 Spark 溢出那一档 | `Sum.scala:74-81`；`aggregate_resolver_sumcount.cpp:24-35`；`UnsafeRowWriter.java:184-220` |
| `abs(TINYINT/SMALLINT/INT/BIGINT)` | 入参类型，最小值回绕 | 逐级加宽，真值 | 仅 `abs(<min>)` 一个点 | `arithmetic.scala:165`；`functions.py:38-44` |
| `array_position(arr,v)` | BIGINT | INT | 无（数组长度不可能超 INT） | `collectionOperations.scala:2159-2240` |
| `grouping(col)` | **TINYINT**（`ByteType`） | BIGINT | 无（取值 0/1） | Spark `grouping.scala:213`；`functions.py:999` |
| `percentile_approx(x,p[,c])` | 入参数值类型 | DOUBLE | 无（结果本来就近似，算法也不同） | Spark `Percentile`；`SparkMathAggFunctions.java` |
| `unhex(s)` | BINARY | VARCHAR（二进制安全） | 无（字节相同） | `functions.py:190` |
| `negative` / `positive` | 入参类型 | 只有 BIGINT/DOUBLE/DECIMAL 重载，INT 输入按 BIGINT | 无 | `functions.py:134-146` |
| `sign` / `signum` | DOUBLE | FLOAT | 无 | 已由 R1 外层 CAST 修复 |

`grouping_id` 两侧都是 BIGINT（Spark 在 `integerGroupingIdEnabled` 时才是 INT，默认关），不用处理。

## 3. Spark 独有 206

### 3.1 语法 19（`S`）

`and`, `any`, `array`（构造器）, `between`, `case`, `cast`, `class`, `div`, `exists`, `extract`,
`filter`, `in`, `inline`, `not`, `or`, `some`, `try_cast`, `when`, `window`

解析器已支持；`try_cast` 走 Spark 的 TRY 语义（失败→NULL）。

### 3.2 已有别名/映射 84（`R1`/`R2`）

`acosh approx_percentile array_compact array_prepend array_size array_union asinh atanh base64 bit_get
bit_length bool_and btrim chr collect_list collect_set contains convert_timezone csc current_catalog
current_database current_schema date_from_unix_date dateadd elt endswith equal_null every expm1 first
flatten forall from_utc_timestamp get getbit hypot input_file_block_length input_file_block_start
input_file_name isnan json_array_length last len log1p make_date map_contains_key mean median nanvl nvl
nvl2 octet_length percentile position randn regexp_like regexp_substr regr_avgx regr_avgy regr_count rlike
sec shiftleft shiftright shiftrightunsigned signum slice sort_array spark_partition_id startswith
timestamp_seconds to_timestamp to_timestamp_ltz to_timestamp_ntz to_unix_timestamp to_utc_timestamp trunc
try_avg try_divide try_element_at try_to_timestamp unbase64 unix_date unix_seconds`

其中 `spark_partition_id` / `input_file_*` 是**占位实现**（P，见 2.4 #20）；`csc` 参与 D1；
`expm1/log1p/acosh/asinh/atanh/sec` 是组合式改写，2026-11-10 起由 BE 直接执行 Spark 公式，边界与 Spark 一致（`hypot` 同）。

带格式串的 `to_timestamp` / `to_unix_timestamp` / `try_to_timestamp` 与 §2.4a 的解析族同根因
（SimpleDateFormat、LEGACY），改造时一并映射到 `spark_to_timestamp` / `spark_unix_timestamp`。
不进 207 的计数（它们本就是 Spark 独有映射项）。

### 3.3 其余 103

**已由适配层覆盖（8）**：`explode`, `explode_outer`, `posexplode`, `posexplode_outer`,
`json_tuple`, `stack`（`SparkRelationBuilder`/`SparkGenerators` 生成器），`size`, `sequence`（R2）。

**建议补齐（12，R3 候选，按收益排序）**：

| 函数 | 可行方案 | 备注 |
|---|---|---|
| `json_object_keys` | `json_keys(json)` | 需探针确认键序与非法 JSON 的 NULL |
| `date_part` / `datepart` | 单位映射到 `year/month/day/hour/...`；`SECOND` 的分数需 DECIMAL | Spark 支持 Y/ MON/ DOW/ DOY/ W/ Q/ MS/ US/ EPOCH，逐个映射并补测试 |
| `inline_outer` | 生成器：`unnest` 展开 struct 字段（同 `inline`） | `inline` 已在语法层，`inline_outer` 当前未定义 |
| `try_add` / `try_subtract` / `try_multiply` | `a+b` / `a-b` / `a*b`（SR 非 ANSI 溢出→NULL） | 需先实测 SR 整数溢出行为；DECIMAL 溢出路径同 D2 |
| `encode(str, charset)` | UTF-8 → `to_binary(str,'utf8')`；其他 charset 拒绝 | `SparkFunctionCatalog.java:105-106` 已注明 |
| `overlay(src,repl,pos[,len])` | `concat(substr(...), repl, substr(...))`，负 pos 从尾部 | 需 3.5.2 边界测试 |
| `typeof(x)` | 分析期把类型名翻译成 Spark 拼写并落成字符串字面量 | 类型名映射表（`int`/`array<int>`/`decimal(10,2)`/`struct<a:int>`） |
| `map_from_entries(a)` | `map_from_arrays(transform(a,x->x.k), transform(a,x->x.v))` | 依赖 lambda 与 struct 字段；空数组需返回空 map |
| `sha` / `sha1` | 若 SR 的 `sha2` 支持 160 位 → `sha2(x,160)`；否则拒绝 | 需查 BE `sha2` 支持的位数 |
| `sql_keywords()` | — | 建议 **X**（Spark 版本相关的关键字表，属平台身份） |
| `array_insert` | 可用 `array_slice` + `array_concat` 组合 | 负下标语义需探针 |
| `bround` / `rint` | SR 无 HALF_EVEN 实现 | 建议 **X**（若只支持字面量可 FE 折叠，但列数据无法对齐） |

**显式拒绝（81，`X`）**，按原因分组；`SparkFunctionCatalog` 已写入消息：

- **反射/外部运行时**：`java_method`, `reflect`, `shuffle`
- **XML/CSV/JSON schema**：`xpath*`（9 个）, `from_csv`, `to_csv`, `schema_of_csv`, `from_json`, `schema_of_json`
- **Spark 专有二进制/位图/sketch**：`bitmap_bit_position`, `bitmap_bucket_number`, `bitmap_construct_agg`,
  `bitmap_or_agg`, `bit_count`, `bit_and`, `bit_or`, `bit_xor`, `count_min_sketch`, `hll_sketch_agg`,
  `hll_sketch_estimate`, `hash`, `xxhash64`
- **区间/时间构造**：`make_interval`, `make_dt_interval`, `make_ym_interval`, `make_timestamp`,
  `make_timestamp_ltz`, `make_timestamp_ntz`, `timestamp_micros`, `timestamp_millis`, `unix_micros`,
  `unix_millis`, `window_time`, `session_window`
- **统计/回归**：`kurtosis`, `skewness`, `mode`, `histogram_numeric`, `regr_intercept`, `regr_r2`,
  `regr_slope`, `regr_sxx`, `regr_sxy`, `regr_syy`
- **高阶函数**：`aggregate`, `reduce`, `zip_with`, `map_zip_with`
- **字符串/格式/安全**：`factorial`, `width_bucket`, `levenshtein`, `luhn_check`, `mask`, `sentences`,
  `soundex`, `regexp_instr`, `nth_value`, `try_sum`, `try_to_binary`, `try_to_number`,
  `try_aes_decrypt`, `to_number`, `format_number`, `format_string`, `printf`,
  `monotonically_increasing_id`

说明：`to_char`/`to_varchar` 原在此拒绝，2026-11-09 评审改为 **N**——业务短名 `to_char` 在默认方言映射到
Oracle format model（`BusinessUdfAliasRewriter`），Spark 的 format model 不同、不能静默复用，所以在 Spark
方言下改用独立的 BE `spark_to_char`（§2.4a、§2.7），默认方言的 `to_char` 不变；业务可移植 SQL 写 `gl_to_char`
（见 D6）。`to_number`/`try_to_number` 与 `spark_to_char` 共用格式解析器，本批可选，未做前仍拒绝。
`months_between` 原在此拒绝，2026-11-10 改为实现：BE 标量 `spark_months_between` 按 Spark 3.5.2
`DateTimeUtils.monthsBetween`（31 天月、月末规则、`roundOff` 默认 true）执行，FE 解析期改写，调用量 28,040 次（第 39）。

## 4. StarRocks 独有 361

不动作。它们在 Spark 方言下仍按 StarRocks 语义可用（这是"平台特有功能留在引擎内"的边界）；
唯一约束是不得与 Spark 同名函数冲突（已由 207 的处置覆盖）。

## 5. 跨函数策略（D1/D2/D3/D6 已定，D4/D5 待拍板）

### D1 NaN/Infinity 数值模型（约 15 个函数）

| 场景 | Spark | StarRocks | 证据 |
|---|---|---|---|
| `sqrt(-1)` | `NaN` | `NULL` | `math_functions.cpp:333`（负检查） |
| `asin(2)` / `acos(2)` | `NaN` | `NULL` | `:317/:320`（输出 NaN 检查） |
| `ln(0)` / `log10(0)` | `-Inf` | `NULL` | `:330-331`（非正检查） |
| `ln(-1)` / `log2(-1)` | `NaN` | `NULL` | 同上 / `:242` |
| `exp(1000)` | `Inf` | `NULL` | `:328`（InfNan 检查） |
| `pow(0,-1)` | `Inf` | `NULL` | `:356`（InfNan 检查） |
| `cot(0)` / `csc(0)` | `Inf` | `Inf`（2026-11-10 实现） | `:310-314`；`SparkMathAggFunctions.java:137-146` |
| `expm1/log1p/acosh/atanh` 边界 | `Inf`/`NaN` | `Inf`/`NaN`（2026-11-10 实现） | 组合式改写由 BE 执行 Spark 公式 |
| NaN/Inf **输入** 到 `sin/cos/tan/...` | 传播 | `NULL` | NanCheck |
| `sinh/cosh` 溢出 | `Inf` | `Inf` | **已对齐** |

**已定（2026-11-09 评审）：两级处理，不做运行期会话门控。**

- **第一级（做）**：为上述函数注册不带 `*_NAN_CHECK_*` / `*_INF_NAN_CHECK_*` 的 `spark_*` 实现
  （`gensrc/script/functions.py` 新增条目，C++ 复用同一份实现），FE 在分析期只对 DOUBLE 版本做名字映射。
  约 15 个函数、2-3 天（不含回归），不影响默认方言。为什么必须是新函数名而不是现函数内读会话：
  视图/MV/生成列存的是已分析文本，运行期按会话方言切换会让同一份存储对象在不同会话里算出不同结果。
- **第二级（默认不做，按业务决定）**：即使函数返回 NaN，Spark 里 `NaN = NaN` 为真、NaN 大于所有数、
  分组时 NaN 归一，而 SR 的比较用 `<`，没有这套语义。要做需在计划期加标志、改排序的
  `nulls_first/nan_first`、比较与分组键归一化：5-8 天 + 公共路径全量回归。业务不产生 NaN/Inf 时不做，
  记为接受项。

### D2 DECIMAL 运算模型

`avg(DECIMAL)` 是**值差异**（P0-5），已定**外层 CAST 不可用**：FE 的 `round`+`CAST` 是两次舍入
（实测 SR `0.004951` vs Spark `0.004950`），且 R2 只能原地改名/换参数、不能外层加壳；BE 现有 avg
在 SR 声明的 scale 上做除法（`agg/avg.h:242`）。因此改用 **BE 聚合 `spark_avg`**，求和与计数复用，
在 finalize 里按 `min(s+4,38)` 只除一次，FE 在 `DecimalV3FunctionAnalyzer` 补专门分支（现有尺度逻辑
按函数名匹配 `AVG`，`spark_avg` 不会命中）。`sum(DECIMAL)` 与 `abs(整数)` 是**纯类型差异**（§2.6），
外层 CAST 可选；DECIMAL **运算中间精度与溢出**（加减乘除、`sum` 溢出）维持 StarRocks 规则并文档化。
原因：中间精度需要 FE 逐表达式推导，成本高且 Spark 与 SR 的 38/76 位上限不同。
旧文档 §3 的 `sum` 例外在新口径下改为 §2.6 处理（类型对齐、运算规则记录）。

### D3 时区模型

Spark 3.5：`TIMESTAMP` 是 TIMESTAMP_LTZ，`TIMESTAMP_NTZ` 才是墙上时间；
StarRocks 只有 `DATETIME`（`PrimitiveType.java:57`），不区分 LTZ/NTZ、按会话 `time_zone` 解释。
这是**类型系统差异**，不通过函数改写解决；`now()` 已按会话时区取墙上时间
（`time_functions.cpp:419-460`）。**已定（2026-11-09 评审）：不改代码，用部署约定**：

1. SR 的 `time_zone` 与 Spark 的 `spark.sql.session.timeZone` 设为同一值；
2. 时区相同且无 DST 时，LTZ 与 DATETIME 的显示值相同。**不要求 Spark 侧改用 `TIMESTAMP_NTZ`**
   （存量 Hive 表按 LTZ 读，不现实）；
3. Asia/Shanghai 在 1986–1991 年有夏令时，"DST 缺口/重叠为零"只对 1992 年以后的值成立。

`from_utc_timestamp`/`to_utc_timestamp`/`convert_timezone` 已按显式时区改写（`R1`）；`localtimestamp`
的精度按 §1 的 P0-4（`now` 族精度）对齐，其余记为接受项。

### D4 正则引擎

常量 pattern 在解析期检查 Java 专有特性（反向引用、lookaround、原子组、占有量词、`\G\Z\R\X\h\H`）
并拒绝；非常量 pattern 只能运行 RE2。新口径下建议：**非常量 pattern 也显式拒绝**（除非能证明运行时
等价），避免同一 SQL 因数据不同而语义漂移。代价：`regexp_replace` 是热点（第 15），需人确认是否保留
"非常量放行 + 文档"的旧例外。

### D5 JSON 文本

`get_json_object`/`json_tuple`/`to_json` 共享 Spark 的 Jackson RawStyle 紧凑文本语义。要么统一实现
（N，需点名），要么统一记录（P）。**不能只对齐其中一个**，否则同一 JSON 在三个函数里三种写法。

### D6 业务短名冲突

`decode`（Oracle 风格，3,377 次）、`to_char`（Oracle mask）、`to_date`（Oracle mask）、`nvl` 是业务别名，
与 Spark 同名函数冲突。**已定（2026-11-09 评审）：默认方言保留 Oracle/业务语义不动，Spark 方言内
Spark 语义优先**；业务可移植 SQL 写既有的 `gl_*` 短名（已实现，不在本计划范围）。

- `to_char`：默认方言 Oracle mask 不变；Spark 方言下解析期改名为 BE `spark_to_char(DECIMAL, VARCHAR)`，
  按 Spark `ToNumberParser` 实现（§2.7），`to_varchar` 同义映射；3.5.2 中日期/二进制输入继续拒绝。
- `to_date`：2 参形式在 Spark 方言下走解析族 `spark_to_date`（§2.4a）；1 参形式属字符串→日期 CAST，归 Batch 2。
- `decode`：2 参 Spark 形式按 2.4 #22 补齐，≥3 参保持业务语义。
- `nvl`：两侧语义相同，不动作。

因为绑定发生在分析期并写进改写后的文本，同一份业务视图在两个方言会话里各走各的语义，不存在运行期漂移。

## 6. 施工顺序与验收

顺序与估时同执行方案 `2026-11-09-spark-function-alignment-execution.md` §8。

| 顺序 | 内容 | 层 | 处置码 | 估时 |
|---|---|---|---|---|
| 0 | 覆盖测试骨架 + 运行期保险（按节点） | FE | — | 1d |
| 1 | `locate`/`position` 3 参（含 `locate(NULL,NULL,NULL)=0`、`locate('',NULL,1)=NULL`） | FE | R2 | 0.5d |
| 2 | `now`/`current_timestamp`/`localtimestamp` → 精度 6 | FE | R1 | 0.5d |
| 3 | `ceil`/`floor(DECIMAL)`（BE 管线样板，当前经 DOUBLE 中转） | FE+BE | N `spark_ceil`/`spark_floor` | 1.5d |
| 4 | `split_part` | FE+BE | N `spark_split_part` | 1d |
| 5 | `avg(DECIMAL)`（含窗口、distinct） | FE+BE 聚合 | N `spark_avg` | 1.5-2d |
| 6 | `date_format` 族 + 解析族（LEGACY / SimpleDateFormat） | FE+BE | N + R1 | 3-4d |
| 7 | `to_char` 族（+ `to_number`/`try_to_number` 可选） | FE+BE | N `spark_to_char` | 1.5-2d |
| 8 | D1 NaN/Inf 第一级（约 15 个 `spark_*`） | FE+BE | N | 2-3d |
| 9 | 类型类 6 项 | FE | R2 | 0.2-0.5d/项 |

核心链路（第 0-7 项）约 11-13 人日；第 8 项单独排；第 9 项按 D2 决定。
第 3-7 项都要新增 BE 函数，测试要求：BE UT（常量/列、NULL、边界）+ e2e；FE 断言改写后的 AST 形状。

类型类（`sum(DECIMAL)`、`abs(整数)`、`array_position`、`grouping`、`percentile_approx`、`unhex`）
统一按 §2.6 处理：`sum`/`abs` 的 CAST 可选，取决于 §5 D2；`array_position`/`grouping` 的 CAST 成本极低，可一并做。

每条：FE 单测断言改写后的 AST 形状 + golden SQL 断言值/NULL/返回类型；golden 进
`tools/spark-compat/golden/`，用现有 6 批探针跑 Spark 3.5.2 与 `sql_dialect='spark'` 两侧对照。

**P1（3-5 天）**

10. `WITHIN GROUP` 语法（`percentile_cont`/`percentile_disc`），parser + analyzer + 两种窗口边界；
11. JSON 三函数探针 → 决定 R3 或 N（D5）；
12. `ceil/floor(scale)`、`decode(binary,charset)`、`arrays_overlap`；
13. 补齐 3.3 的 5 个未定义名（`date_part`/`datepart`/`json_object_keys`/`inline_outer`/`sql_keywords`）：
    能改写就 R3，`sql_keywords` 直接 X；
14. 2.1 的探针清单一次跑完，把结果写回本表。

**P2（按需）**

15. `typeof`/`overlay`/`encode`/`map_from_entries`/`try_*` 算术/`sha1`；
16. D1 第二级（NaN 比较/排序/分组，仅当人选）。

**验收线**：413 个名字 100% 有处置码；同名 207 个每个至少一条 golden 用例；P0 项同时覆盖
常量与列两种输入；所有 `X` 有可读原因；`-` 不出现"静默不同"（由 D1-D6 的接受项显式覆盖）。

**两条跨项约束**：

1. Spark 语义只按**分析期节点标志**绑定并写进改写后的文本，任何一处都不按会话 `sql_dialect` 在
   运行期切换同名函数——视图/MV/生成列存的是已分析文本，会被任意方言的会话查询。
2. 新增 `spark_*` 是全局内置函数，会出现在**所有方言**的 `SHOW FUNCTIONS` 里
   （`ShowExecutor.java:1223-1270` 不按 `isUserVisible` 过滤，该标志只参与函数复制）；文档标注为内部函数，
   并纳入 CLAUDE.md 要求的可观测影响声明。

## 7. 与既有文档的关系

- `2026-11-09-spark-function-alignment.md`：131 个热点函数的差分实测与 §7 差异清单，本文件不重复其
  实测结论，只在其上补全量名单与处置码。
- `2026-11-05-spark-sql-function-reconciliation.md`：提供 `locate`/`split_part`/`substring_index`/
  `lag/lead`/`cast` 等早期结论；其中 `split_part` 空分隔符文案、`locate` 的 SR 行为描述需按本文件修正。
- 旧的"top 20 可接受例外"：`sum(DECIMAL)` → P1-0（数值同类但只差类型；P0-5 现在指 `avg(DECIMAL)`）；
  `cast` 列数据已按旧文档 Batch 2 的 BE 方案落地（2026-11-10：`CAST(string AS INT/BIGINT)` 非常量实参
  在分析期改名为 `spark_string_to_int`/`spark_string_to_bigint`，Spark 解析器行为；`TINYINT`/`SMALLINT`
  与分析器隐式转换仍保留 StarRocks 规则，见主方案 §17.1）；`regexp_*` 非常量 pattern → D4 待拍板。
