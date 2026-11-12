# Spark 方言函数对齐设计

- Status: active（2026-11-09 评审修订，决策已由人确认，待施工；修订与确认记录见 §12）
- Last Updated: 2026-11-09
- 分支：`feature/spark-sql-dialect-4.1`（先 4.1，main 暂不做）

## 1. 背景与目标

Spark 方言的目标是让 Spark SQL 在 StarRocks 上"无需修改即可运行，且结果一致"。函数层此前只按设计库的 `func_mapping.csv`
（A/B/C/D/E 五类）做了"有没有结论"，但没有对**所有热点函数**做逐条实测。本设计把这件事收口：

- 用 `/tmp/function_usage.csv`（132 行，131 个函数，2025-12 至 2026-08 的真实调用统计）作为**优先级来源**；
- 用本机 Spark 3.5.2（`/opt/cluster/spark/oss-3.5.2`）与 StarRocks 4.1 的 Spark 方言做**差分实测**；
- 对每个差异给出唯一归宿：改写、显式拒绝、接受并记录（不接受"静默不同"）。

**证据标注**：下文标 `[实测]` 的来自 2026-11-09 在本机 Spark 3.5.2 / 4.2.0（local）与本分支测试实例（`127.0.0.1:9030`，4.1.8-internal）上的运行结果；评审读源码得出的判断原标 `[评审·核对]`，要求实现前核对——**2026-11-09 实现会话已逐条核对**（结果见 §13.1），下文统一改标 `[已核对 2026-11-09]`；今后新增的评审判断仍须先核对再当作事实使用。

**基线前提**：Spark 3.5.2 + `spark.sql.ansi.enabled=false`（3.5 默认）；同时补 Spark 4.2.0 + ANSI=true（4.x 默认，`/opt/cluster/spark/oss-4.2.0`）。两侧时区必须同时写明：Spark `spark.sql.session.timeZone`，StarRocks 会话 `time_zone` 与 BE JVM `-Duser.timezone`（测试实例现状：FE 会话 `Asia/Taipei`，BE JVM `Asia/Shanghai`，两者不一致，golden 运行前统一设置）。

## 2. 判定标准（四维全部满足才算"对齐"）

| 维度 | 含义 | 为什么必须 |
|---|---|---|
| 值 | 相同输入产生相同结果 | 基本要求 |
| NULL | NULL 输入/输出语义一致 | `collect_*` 就是反例：值对但 NULL 处理错 |
| 返回类型 | 类型、精度、小数位一致 | 类型决定下游表达式推导、写入表、`CAST` 行为 |
| 错误行为 | 非法输入是报错、NULL 还是截断，一致 | `if(1,...)`、`cast('1e3')` 属于这一类 |

只对"值"不对其它三项不算对齐。

## 3. 处置优先级

**改写 > 显式拒绝 > 接受并记录**。

- 改写：能用 FE 表达式/等价内置函数精确表达了（含 NULL、类型、错误行为）；
- 拒绝：无法精确改写，且静默执行会产生不同结果 → 报错并给出原因（`unsupported("...")`）；
- 接受并记录：差异只在罕见输入上出现，且拒绝会误伤大量合法 Spark SQL；必须写进文档并**固定测试**。

约束：**top 20 热点函数不允许"接受并记录"**，必须对齐或显式拒绝。top 20 的口径是 CSV 的 `occurrences` 降序，名单为：`coalesce, sum, substr, count, unix_timestamp, from_unixtime, cast, max, concat, trim, row_number, nvl, length, round, regexp_replace, gl_date_delta, split, if, concat_ws, min`。`collect_set`（第 25）与 `collect_list`（第 31）**不在** top 20，但仍按四维对齐。

**例外（2026-11-09 人已确认批准）**：本清单里有三项落在 top 20 却写成"接受"——`cast` 列数据（#3，第 7）、DECIMAL `sum`（#16，第 2）、`regexp_*` 非常量 pattern（#19，`regexp_replace` 第 15）。三项均已在 §12 登记为"例外，人确认"；`gl_date_delta`（第 16）见 §5 的 UDF 一行。

## 4. 实现层规则（硬规则）

| 差异所在 | 实现层 | 理由 |
|---|---|---|
| 表达式结构、参数形态、类型推导、字符串边界包装 | **FE（Spark 方言作用域内）** | 只影响 `sql_dialect='spark'`，默认方言零变化；FE 升级即生效 |
| 值的表示层（NaN/Infinity、JSON 紧凑文本、字符串→整数的严格语义、DECIMAL 运算） | **BE，且必须按 `sql_dialect` 门控** | FE 无法表达；但全局修改会改变默认方言行为 |
| 底层能力/硬件加速/热点性能 | **C++ 内置函数** | 名字与业务名必须分离，避免内置静默屏蔽 UDF |

**既有例外**：本分支已有与 Java UDF 同名的 C++ 内置 `gl_date_delta/diff/format/how_many_day/first/last`（fn_id 400001–400006，`gensrc/script/functions.py:1523-1535`，注释写明"同名 Java UDF 被内置遮蔽"；`gl_date_delta` 排热点第 16）。这是已知的有意例外，不违反上表，但新增内置不得再扩大这一类。

**BE 门控的既有基础**：`be/src/runtime/runtime_state.h:557` 已有 `get_sql_dialect()`，`be/src/exprs/time_functions.cpp:2554`
已有 `trino` 分支先例。因此"BE 按方言分支"是既定模式，不是新能力。

**按会话门控的局限 [评审·核对]**：`get_sql_dialect()` 取自查询会话（`SessionVariable.java:6358` 下发），不随对象持久化。因此在 Spark 会话里创建的视图、物化视图，被默认方言会话查询或刷新时会得到另一种结果；内部 SQL 也走 StarRocks 方言。`time_functions.cpp:2554` 的 trino 先例只用在一个报错分支上，不能作为"语义门控"的先例。FE 分析期改写同理：必须落成显式的 StarRocks AST（显式 `CAST`、`SubfieldExpr` 等），不得依赖会话状态或节点标记在重新分析时仍然存在。因此 **Batch 2 的首选做法是 FE 改写为独立命名的 BE 函数**（如 `spark_string_to_int(col)`），随视图定义持久化；按会话门控只作备选，且必须补视图与物化视图场景的结论。

**修改 BE 现有函数语义 = 破坏性变更**：`array_agg_if`、`abs`、`sqrt` 等都是公开函数，默认方言用户会受影响；
优先新增函数或按方言门控，而不是直接改语义。

## 5. 覆盖与验收

| 层级 | 内容 | 验收线 |
|---|---|---|
| 第一批 | `/tmp/function_usage.csv` 的 **131 个热点函数** | 100% 有结论（对齐 / 拒绝 / 接受并记录）；**top 20 不允许"接受"** |
| 长期 | `func_mapping.csv` 的 **479 行** | ≥90% 有结论 |
| `kind=udf` 条目 | CSV 实际为 99 行 builtin + 32 行 udf（共 131）。32 行须重新分类：①Spark 或 StarRocks 内置名、方言已处理的名字（`to_json`、`get`、`now`、`percentile_cont`、`slice`、`regexp_like`、`to_timestamp`、`map_from_entries`、`median`、`date_diff`、`date_trunc`、`schema_of_json`、`ifnull`、`user`）**按函数审计**并进 §7，不得归为"不判语义"；②表函数（`files`、`snapshots`、`table_changes`、`iceberg_version`）单列；③真正的业务 UDF（`gl_*`、`fuzzy_match`、`rec_model_v2023_result`、`generate_uid` 等）不判语义，只记部署契约 | 部署契约：UDF 名字**不得**与 StarRocks 内置、Spark 内置或方言改写/拒绝名单同名。依据：函数解析顺序为 特殊改写→聚合→SPM→内置→库 UDF→GLOBAL→元函数（`FunctionAnalyzer.java:952-985`），GLOBAL 永远排在内置之后，所以"优先 GLOBAL"并不保证命中；方言下不带库名的调用还会先经 `SparkFunctionCallTranslator.translate`，同名会被改写或拒绝。**处理方式（人已确认，选项 A）**：乙类 14 个并入逐函数审计——`to_json`(24,681)、`get`(7,800)、`now`(7,435)、`percentile_cont`(3,236)、`slice`(2,916)、`regexp_like`(2,074) 这 6 个必须各跑差分探针并进 golden；其余 8 个（`to_timestamp`、`map_from_entries`、`median`、`date_diff`、`date_trunc`、`schema_of_json`、`ifnull`、`user`）先按代码记现状分类（直通/改写/拒绝，附代码位置），探针列长期；丙类 4 个表函数逐个定"拒绝并说明"或"直通"；甲类 `gl_date_delta`（top 20 第 16）不写"不判语义"，记证据指向 `contrib/glbk-hive-udf-compat`（含与旧 Hive UDF 的对账记录，需实现会话核对其来源与样本数） |

## 6. 审计方法与证据

1. 静态：131 个函数逐个对照方言的四个适配层（别名 / 解析期改写 / 分析期改写 / 显式拒绝 / 直通内置）。
   结果（旧口径，需重新生成）：43 改写、50 直通、22 UDF、8 拒绝、5 分析期改写、3 别名——合计 131 但 UDF 数与 CSV 的 32 行不符，**按 §5 重新分类后重新统计**，并随 `tools/spark-compat/golden/function_status.csv`（逐函数一行：函数、kind、处置、依据）入库，否则"131 个 100% 有结论"无法核对。
2. 实测：同一批 SQL 在 Spark 3.5.2（local，in-memory catalog，`timeZone=Asia/Shanghai`）与 StarRocks 4.1
   （`SET sql_dialect='spark'`）执行，比较值、NULL、错误；必要时同时跑默认方言，判断差异来自方言层还是引擎。
3. 计数：207 次执行/引擎（6 批，覆盖直通函数与聚合/窗口/生成器）。**优先级来源 `/tmp/function_usage.csv` 与 207 次执行的原始输出必须入库**（建议 `tools/spark-compat/data/`），否则结论不可复现。
4. 结论：**没有一处差异由方言翻译层引入**——同一 SQL 两种方言可执行时结果一致；差异全部来自
   BE 内置语义或方言新覆盖的功能路径。

## 7. 差异处置清单（含实测证据）

| # | 函数 / 场景 | Spark 3.5.2 | StarRocks（spark 方言） | 处置 | 批次 |
|---|---|---|---|---|---|
| 1 | `collect_list(x)` / `collect_set(x)` | `[1,2]`（丢弃 NULL）；空输入、全 NULL 组返回 `[]` `[实测]` | `[1,null,2,2]` / `[2,1,null]` `[实测]` | **根因已查明 `[实测]`**：`_if` 组合器对条件为假的行不是跳过，而是把输入置 NULL（`array_agg_if(x, x>1)` 返回 `[null,null,2]`），所以现有翻译器（`SparkMathAggFunctions.java:256-263`）的 `array_agg_if(x, x IS NOT NULL)` 注定无效；单测 `SparkFunctionTest:93` 断言了这个错误形状，须同步改。不改 `array_agg_if`。**两阶段（人已确认）**：Batch 1 过渡，FE 改写为 `coalesce(array_remove(array_agg(x), NULL), [])`，distinct 用 `array_agg_distinct`，FILTER 变体 `array_remove(array_agg(CASE WHEN cond THEN x END), NULL)`（`array_remove(arr, NULL)` 在 BE 为 null-safe 删除，`array_functions.cpp:339-366` `[已核对 2026-11-09]`）；Batch 2 在 BE 新增独立命名的聚合函数（如 `spark_collect_list` / `spark_collect_set`，名字由实现会话定，不得与现有函数同名），FE 改写切换到它，一次遍历、丢弃 NULL、空输入返回 `[]`。须实测：全局聚合 0 行、全 NULL 组、作为窗口函数使用；`collect_set` 元素顺序无保证，差分比较前先排序 | 1 过渡 / 2 |
| 2 | `cast('1.5' as int)`（常量） | ANSI=false：`1`；`'abc'`→`NULL`；`cast(2147483648 as int)`→`-2147483648`（数值溢出回绕）。**ANSI=true：非法串与溢出报错 `CAST_INVALID_INPUT` / `CAST_OVERFLOW`** `[实测]` | `NULL` | 解析期常量折叠，**按 `spark_ansi_enabled` 分支**：false 时折叠为上述 Spark 语义（字符串→整数的溢出与 `'1e3'` 行为须先实测，原写法"INT 溢出→NULL、BIGINT 溢出→值"含义不清，不得照抄）；true 时报错或显式拒绝折叠。另须覆盖隐式转换（`'1.5' = 1`：ANSI=false 为 `true`，ANSI=true 报错 `[实测]`）。注意：常量折叠后列数据仍 NULL（#3），同一 SQL 内前后不一致，如 `cast(col as int) = cast('1.5' as int)`，须在文档醒目提示 | 1 |
| 3 | `cast(str_col as int)`（列数据） | 截断小数串 | `NULL` | 文档化残留；Batch 2 **改为 FE 改写成独立命名 BE 函数**（如 `spark_string_to_int`，随视图定义持久化，见 §4），不按会话门控；语义含 trim、拒绝科学计数法、向零截断，并随 ANSI 分支。此项落在 top 20（`cast` 第 7），属 §3 已确认例外 | 2 |
| 4 | `named_struct(...)['a']` | `1` | 报错 `struct subscript must have integer pos` | FE 支持：struct + 字符串字面量下标改写为显式 `SubfieldExpr`（落成 AST，不依赖节点标记）；`expr.field` 本来已可用。`ExpressionAnalyzer.java:658-660` 是上述报错位置，不是 `SubfieldExpr` 路径，实现时另找入口。补充 `[已核对 2026-11-09]`：Spark 不允许 struct 用整数下标，而当前方言下 `s[1]` 可能静默返回第 1 个字段（`zeroBased` 只在数组分支生效，约 `:616-638`），方言下应拒绝；字段名大小写按 `spark_case_sensitive` | 1 |
| 5 | `substring_index(s,d,0)` / 空分隔符 | `''`；**任一参数为 NULL 返回 NULL** `[实测]` | `NULL` | FE 包装必须先判 NULL：`if(s is null or d is null or n is null, NULL, if(d = '' or n = 0, '', substring_index(s,d,n)))`。原写法在 s 为 NULL 且 d 为空串时会返回 `''`，违反 NULL 维度。参照 `2026-11-05-spark-sql-function-reconciliation.md` 的 `split_part` 写法 | 1 |
| 6 | `locate('', haystack, pos>=1)` | `locate('','abc',1)`=`1`；`locate('',NULL,1)`=`NULL` `[实测]` | `pos` 或 `0` | FE 包装先判 `sub/str/pos` 为 NULL → NULL，再 `if(sub = '' and pos >= 1, 1, locate(...))`。原写法会让 `locate('', NULL, 1)` 返回 1 | 1 |
| 7 | `lag/lead` offset `0` / 负数 | 允许（0=当前行，负=反向） | 分析报错（要求常量正数；`AnalyticAnalyzer.java:100` `[已核对 2026-11-09]`） | FE 在 offset 为字面量时改写：0→当前行，负→反向函数。须覆盖：`-1` 解析成取负表达式而非 `IntLiteral`、`IGNORE NULLS` | 1 |
| 8 | `if(1,'a','b')` / `if('true',...)` | 分析报错（要求 BOOLEAN） | 隐式转换后执行 | Spark 方言下显式拒绝，消息说明需要 BOOLEAN；**放行 `NULL` 字面量**（`if(NULL,…)`） | 1 |
| 9 | `nullif('1',1.0)` | 比较时统一类型得 `NULL`；`nullif('1',2.0)` 返回 `'1'`，类型 `string`（返回左参数类型，3.5.2/4.2.0、两种 ANSI 一致）`[实测]` | `'1'`（统一为 STRING） | FE 类型感知改写：**只在比较表达式里统一类型，返回值保持左参数及其类型**（即 `if(l = r, NULL, l)` 的语义）；原写法"两侧统一到公共数值类型"会改掉返回类型，违反维度。无法确定类型时拒绝，并写明具体哪些类型组合拒绝 | 1 |
| 10 | `named_struct('a',1,'a',2)` | **可以创建**，类型 `struct<a:int,a:int>`，值 `(1,2)`；按名访问 `.a`、`['a']` 报 `AMBIGUOUS_REFERENCE_TO_FIELDS`；`s.*` 正常 `[实测]`（原写"保留第一个"与实测不符） | 报错重复字段 | 方言下**显式拒绝**重名字段，消息说明 Spark 虽允许创建但按名访问有歧义（取代原"去重保留第一个"，见 §12） | 1 |
| 11 | `avg(DECIMAL)` | `p,s+4`（`1.333333`） | `s+6`（`1.33333333`） | FE 在 Spark 方言下按 Spark 规则推导 scale（默认方言不变）。结果类型由除法推导（`DecimalV3FunctionAnalyzer.java:262-277` `[已核对 2026-11-09]`），只改类型不够，须写明实现（如外层 `CAST`）、舍入方式（Spark 为 HALF_UP）、38 位精度上限，并覆盖 `avg(distinct)` 被改写为 sum/count 的路径（约 `:343`）与窗口 avg | 1 |
| 12 | `explode(array())` / `explode(array(NULL))` | 0 行 / 1 行 NULL | 内部错误 `can't find table function unnest backend` | **bug 修复**（FE 补确定数组类型或走 `posexplode` 两参路径），非语义决策。若改动在 `QueryAnalyzer` / `TableFunction` 公共代码，须说明默认方言 `unnest([])` 是否受影响，并补默认方言回归测试 | 1 |
| 13 | `sqrt(-1)` / `asin(2)` / `pow` 非法域 | `NaN` / `Infinity` | `NULL` | 接受并记录（调用量 472/472/944）；BE 门控修复列为可选项 | 1 记录 / 2 可选 |
| 14 | `json_tuple` 嵌套对象/数组 | 原始紧凑文本 `{"b":1}` | 重新序列化 `{"b": 1}` | 接受并记录（1,139 次，第 88）；若业务用字符串比较 JSON，升为 Batch 2 必做。**口径已定**：与 #20 一致，放行并记录，Batch 2 可选补紧凑输出 | 1 记录 / 2 可选 |
| 15 | `abs(INT_MIN)` / `abs(BIGINT_MIN)` | 溢出回绕（负数） | 返回真实绝对值（BIGINT/LARGEINT） | 接受并记录（极值输入）；常量可 FE 折叠 | 1 记录 |
| 16 | DECIMAL 算术（`sum`、算术、溢出） | Spark 精度/溢出规则 | StarRocks 规则 | **明确排除**，维持原设计"接受并文档化"。`sum` 排第 2，属 §3 已确认例外 | — |
| 17 | `months_between` | `1.0`（31 天月规则） | 显式拒绝 | **已实现（2026-11-10）**：BE `spark_months_between` + FE 解析期改写，2/3 参，`roundOff` 默认 true，第三参必须 BOOLEAN（整数/字符串按 Spark 报错），拒绝名单移除；见执行计划 §12 | 3 |
| 18 | `version()` | Spark 版本 | `8.0.33` | 已记录的接受差异 | — |
| 19 | `regexp_*` 非常量 pattern | Java 正则 | RE2 | 已记录限制（常量 pattern 编译期检查，非常量放行）。`regexp_replace` 排第 15，属 §3 已确认例外 | — |
| 20 | `get_json_object` | 原始紧凑文本 | 重新序列化（11-05 文档 `reconciliation.md:50` 因此拒绝） | **口径已定（人已确认）**：调用 162,458 次、排第 21，整体拒绝会让大量热点 SQL 无法运行；与 #14 统一为放行并记录差异，Batch 2 可选补紧凑输出。这推翻 11-05 文档对 `get_json_object` 的拒绝，须回写 handover Decision Log | 1 |
| 21 | `months_between` | `1.0`（31 天月规则） | 显式拒绝 | 同 #17，调用量 28,040 次（第 39）；2026-11-10 改为实现，不再拒绝 | 3 |
| 22 | `db.f` 限定调用 | `d1.f` 库内无 f → `UNRESOLVED_ROUTINE`，**不回落内置**（3.5.2/4.2.0）`[实测]` | 方言对 `db.f` 原样放行（`SparkFunctionCallTranslator.java:44-48`），随后 FunctionAnalyzer 按裸名命中内置：库不存在的 `nodb.upper('a')` 返回内置结果 `A` `[实测]`；库内同名 UDF 也被内置压住 `[实测]` | **本方案不改 `db.f` 的解析行为**，记录为已知限制（`db.substr(...)` 会静默走 StarRocks 语义），并加一条测试固定当前行为，防止之后被无意改变 | 1 记录 |

**实测一致、无需处理**（同一批探针逐条通过）：
`coalesce`、`sum(INT)`、`max`、`min`、`row_number`/`rank`/`dense_rank`、`concat`、`concat_ws`、`trim`、`length`、
`round`、`nvl`（别名→`ifnull`）、`translate`、`md5`、`instr`、`repeat`、`crc32`、`reverse`、`pi`、`abs`（常规值）、
`atan`/`cos`/`sin`/`tan`/`sqrt`/`asin`/`pow`/`ln`（合法域）、`year`/`month`/`dayofweek`/`dayofmonth`/`quarter`/`hour`/
`weekofyear`（含 ISO 周年边界）/`last_day`/`current_date`、`struct` 字段访问（`expr.field`）、`json_tuple` 标量、
`explode`/`posexplode`（正常数组）、`lag`/`lead`（带默认值）、`sum`/`stddev_samp`（INT/DECIMAL）、`grouping()` +
`ROLLUP`/`GROUPING SETS`、`unix_timestamp`、`from_unixtime`、`add_months`、`lpad`、`regexp_replace`（常量 pattern）、
`date_format`、`to_date`、`split`、`sort_array`、`isnotnull`/`isnull`。

## 8. 验证

**双层**：

1. **FE 单测**（进 CI）：每条改写断言"改写后的计划/AST 形状 + 关键值"，例如
   `collect_list` → `array_remove(array_agg(...), NULL)`、`nullif('1',1.0)` → NULL、`lag(x,0,d)` → `x`；
   同时更新已有的形状断言（`SparkFunctionTest:93` 断言 `array_agg_if`，需同步改）。
2. **差分套件**（夜间/发布前，手动触发）：
   - golden：`tools/spark-compat/golden/spark_functions.csv`（列：`function, sql, spark_result, notes`，覆盖 131 热点）；
   - runner：`tools/spark-compat/run_alignment.py`（读 golden → 本机 Spark 3.5.2 与 StarRocks 集群各跑一遍 → 输出 diff 报告）；
   - 不进普通 CI（依赖 Spark 运行环境）。

补充要求：
- FE 单测除形状断言外必须有**值断言**，并证明撤掉改动后会失败；
- golden 增加列 `spark_version, ansi, time_zone`，至少覆盖 3.5.2/ANSI=false 与 4.2.0/ANSI=true 两组；
- "预期差异"登记在白名单文件 `tools/spark-compat/golden/expected_diffs.csv`（函数、场景、原因、处置）；
- 性能基准写明数据集规模与通过阈值（已确认：≥1000 万行、相对基线退化不超过 5%）。

**验收**：`run_alignment.py` 对 top 20 输出**零未列入白名单的差异**；131 全部在 `function_status.csv` 有状态（逐函数核对）；"默认方言回归为零"指默认方言下既有 FE 单测与 sql-tests 子集全部通过（具体命令由实现会话写入本节）。

## 9. 分批与 PR

| 批次 | 内容 | 交付 |
|---|---|---|
| **Batch 1（FE-only）** | 第 7 节 #1（过渡改写）–#12 的改写/拒绝/bug 修复 + #13–#15、#20–#22 的文档记录 + §5 乙类 14 个函数的审计 | PR① `[BugFix]/[Feature]` 修复与改写 + 单测；PR② `[Tool]` 差分套件 + 本文档 |
| **Batch 2（BE）** | #1 `spark_collect_*` 聚合函数、#3 列数据 cast、#13 NaN/Infinity、#14/#20 JSON 紧凑文本（按需）、#15 abs 极值（按需）。首选 FE 改写为独立命名 BE 函数；按会话门控仅作备选并须说明视图与物化视图场景 | 单独立项；每项必须有默认方言回归 + 混部门控评估 |

PR① 在 4.1 分支上独立可回滚；main 暂不做，之后按同一套适配器代码 cherry-pick。

## 10. 风险与未决

1. **`json_tuple` 嵌套 JSON 的字符串比较**：若业务方对 JSON 文本做等值比较，Batch 1 的"记录"不够，需要把 Batch 2 的紧凑 JSON 提前。
2. **`cast` 列数据**：Batch 1 之后仍存在残留差异（Spark 截断、SR NULL），必须在文档中醒目提示；Batch 2 之前不要对外宣称"cast 已完全对齐"。[2026-11-10 已做 Batch 2：INT/BIGINT 列数据改写为 `spark_string_to_int`；`TINYINT`/`SMALLINT` 与隐式转换仍是残留，见 §17.1]
3. **BE 混部门控**：Batch 2 的方言门控行为依赖 BE 版本；旧 BE 没有该行为时，同一 SQL 在不同 BE 上结果不同，需要版本门控或要求全量升级。
4. **FE 改写带来的性能代价**：`collect_*` 的 `array_remove` 多一次数组遍历；`substring_index`/`locate` 包装多一两次比较。均在高频路径上，需在 Batch 1 的验收里做一次基准确认。
5. **`avg` scale 的 spark-only 推导**：会改变 Spark 会话里的 DECIMAL 结果类型，属于有意的对齐；需在文档中说明。
6. **视图与物化视图**：见 §4，按会话门控的做法不随对象持久化，Batch 2 不得依赖。
7. **ANSI 与版本**：函数改写层目前没有引用 `isSparkAnsiEnabled`（`SessionVariable.java:5485` 只有定义），`spark_version` 默认 `3.5`；Spark 4.x 默认 ANSI=true，#2、#15 以及整数溢出、除零的行为随之改变，改写须按 ANSI 分支或显式拒绝 `[已核对 2026-11-09]`。
8. **`bug` 与 BE 缺陷的归属**：#1 的根因若在 `array_agg_if`，属于默认方言缺陷，不应并入方言工作。

## 11. 决策记录（本次拷问）

| # | 决策 |
|---|---|
| Q1 | 对齐 = 值、NULL、返回类型、错误行为四维全部一致 |
| Q2 | 131 热点 100% 有结论，top 20 必须对齐或拒绝；479 长期 ≥90% |
| Q3 | 改写 > 拒绝 > 接受；top 20 不允许接受 |
| Q4 | FE 改写优先；BE 只做 FE 表达不了的；改 BE 语义属破坏性变更；C++ 内置仅用于能力/性能且名字分离 |
| Q5 | FE 单测 + Spark↔SR 差分套件（夜间/发布前） |
| Q6 | 先 4.1，main 暂不做 |
| Q7 | 新建独立设计文档 + handover 索引 |
| Q8 | UDF 类条目不判语义，只记部署契约 |
| Q9 | Batch 1 不动 BE；必须依赖 BE 的差异先显式拒绝或记录 |
| Q13 | BE 修改按 `sql_dialect` 门控，默认方言零变化；Batch 2 只含 FE 无法表达的项 |
| Q14 | `named_struct(...)['name']` FE 支持 |
| Q15 | `substring_index` / `locate` 用 FE 包装 |
| Q16 | `lag/lead` 的 0/负 offset 用 FE 改写 |
| Q17 | `if` 非 BOOLEAN 显式拒绝；`nullif` 混合类型做数值统一改写 |
| Q18 | `named_struct` 重名字段 FE 去重（保留第一个） |
| Q19 | `avg(DECIMAL)` 在 Spark 方言下按 Spark scale 推导 |
| Q20 | `explode(array())` 按 bug 修复 |
| Q21 | `cast`：常量折叠（Batch 1）+ 列数据 BE 方言门控（Batch 2）+ 文档记录残留 |
| Q22 | `collect_*` 用 FE 改写，不改 BE 的 `array_agg_if` |
| Q23 | NaN/Infinity、`json_tuple` 紧凑文本、`abs` 极值：Batch 1 记录，Batch 2 可选（json_tuple 视业务用法） |
| Q24 | DECIMAL 算术明确排除 |
| Q25 | Batch 1 拆两个 PR（修复 / 工具与文档） |
| Q26 | golden 放 `tools/spark-compat/golden/`，runner 放 `tools/spark-compat/run_alignment.py` |
| Q27（评审修订 2026-11-09） | `collect_*`：Batch 1 FE 过渡改写，Batch 2 BE 新增独立命名聚合函数；不改 `array_agg_if`（Q9 对 `collect_*` 的例外：Batch 1 允许 FE 过渡） |
| Q28 | Batch 2 的 BE 改动统一用 FE 改写到独立命名函数，不按会话门控（取代 Q13 的门控做法） |
| Q29 | `named_struct` 重名字段：方言下显式拒绝（取代 Q18） |
| Q30 | 允许 `cast` 常量折叠、新增 Spark 专有 BE 函数（Batch 2，独立命名）、`avg(DECIMAL)` 改 scale；推翻 11-05 文档与 handover 的对应约束 |
| Q31 | top 20 例外：`cast` 列数据、DECIMAL `sum`、`regexp_*` 非常量 pattern |
| Q32 | `kind=udf` 32 行：选项 A（见 §5），取代 Q8 |
| Q33 | `get_json_object` 与 `json_tuple` 统一为放行并记录，Batch 2 可选补紧凑输出 |
| Q34 | 性能基准：≥1000 万行、退化不超过 5% |

## 12. 评审修订记录（2026-11-09）

评审依据：评审者读 port41 源码与本方案；修订者在本机 Spark 3.5.2 / 4.2.0 与测试实例上做了只读实测（`[实测]`）。**2026-11-09 人已对以下修订逐项确认（Q27–Q34），标"推翻"的已取代第 11 节对应的旧决策。**

| 修订 | 内容 | 与既有决策的关系 |
|---|---|---|
| top 20 约束 | 补名单与口径；`collect_*` 不在 top 20；`cast` 列数据、DECIMAL `sum`、`regexp_*` 非常量 pattern 三项为例外，人已确认（Q31） | 修正 Q2/Q3 的表述，不推翻 |
| #1 collect_* | 先定位 `array_agg_if` 根因；方言改写不再依赖 `array_agg_if`；补空输入等边界 | **推翻 Q22 的前提**（"不改 BE 的 `array_agg_if`"）：若根因在 BE，则该缺陷在 BE 修复 |
| #5 #6 #9 | 补 NULL 语义；`nullif` 返回类型保持左参数 | 修正 Q15、Q17 的实现细节，不推翻 |
| #10 named_struct | 原"Spark 保留第一个"与实测不符；改为显式拒绝重名字段 | **推翻 Q18** |
| #2 cast | 常量折叠按 ANSI 分支；补隐式转换 | 修正 Q21，不推翻 |
| Batch 2 门控方式 | 首选 FE 改写为独立命名 BE 函数；按会话门控只作备选 | **推翻 Q13 的"按 `sql_dialect` 门控"作为唯一做法** |
| UDF 行 | 32 行重新分类，内置名按函数审计；部署契约改为"不得与内置或方言名单同名" | **推翻 Q8**（"UDF 类条目不判语义"）的适用范围 |
| 新增 #20 #21 #22 | `get_json_object`、`months_between` 评估，`db.f` 限定调用记录 | 补充 |

**与旧文档冲突，人已确认推翻，实现会话须在 handover 的 Decision Log 回写**：`2026-11-05-spark-sql-function-reconciliation.md:29,138-139` 写"项目规则禁止改变算术与 cast 行为"，`2026-11-05-spark-sql-dialect-handover.md:115,229` 写"不为 Spark 专有语义新增 BE 函数"。本方案的 #2 cast 折叠、#11 avg scale、Batch 2 新增 BE 函数与之相反，人已确认推翻（Q30）；`get_json_object` 改为放行也推翻 11-05 的拒绝（Q33）。

**实现会话开工前的必做项**：①把 §1 的证据标注项里 `[评审·核对]` 逐条核对（**已完成，见 §13.1**）；②定位 #1 根因（**已完成，见 §13.1**）；③重新生成 `function_status.csv`（**已完成，见 §13.3**）；④把 `/tmp/function_usage.csv` 与原始输出入库（**已完成，见 §13.4**）。

**实现顺序建议**：先做"开工前必做项"，再做 Batch 1（PR① 修复与改写 + 单测，PR② 差分套件与本文档），Batch 2 单独立项。未在本文件明确的细节（BE 函数命名、`function_status.csv` 列定义）由实现会话决定并回写本文件。

## 13. 实现会话补充定义（2026-11-09）

### 13.1 开工前必做项完成情况

| 项 | 结果 |
|---|---|
| ① `[评审·核对]` 逐条核对 | 7 条全部核对通过，见下表 |
| ② #1 根因定位 | 已确认：`_if` 组合器用 `NOT predicate` 做 fake-null 掩码（`be/src/exprs/agg/combinator/agg_state_if.h:92-190`），而 `array_agg` 以 `IgnoreNull=false` 注册，假行被 `append_null`；实测 `array_agg_if(x, x>1)` = `[null,null,2]` |
| ③ 重新生成 `function_status.csv` | 已生成，131 行，列定义与统计见 13.3 |
| ④ 数据入库 | 已入库，见 13.4 |

核对明细：

| 断言 | 核对结果 |
|---|---|
| `get_sql_dialect()` 取自会话、不随对象持久化（`SessionVariable.java:6358`） | ✅ `toThrift()` 里 `tResult.setSql_dialect(sqlDialect.toLowerCase())`，随查询下发 |
| `time_functions.cpp:2554` 的 trino 分支只是报错分支 | ✅ 位于 `formatter->parse` 失败后的 `Invalid format` 报错路径 |
| `array_remove(arr, NULL)` 为 null-safe 删除（`array_functions.cpp:339-366`） | ✅ `targets->only_null()` 分支 + `_array_remove` 模板；实测 `array_remove(array_agg(x),NULL)` = `[1,2]` |
| `ExpressionAnalyzer.java:658-660` 是 struct 整数下标检查，`zeroBased` 只作用于数组（约 `:616-638`） | ✅ 结构分支只接受 `IntLiteral`；数组分支才做 0/1-based 平移。推论：方言下 struct 的 `s[1]` 会按位置取字段，Spark 不允许 → 需在方言下拒绝 |
| `AnalyticAnalyzer.java:97-101` 要求常量正整数 offset | ✅ `isPositiveConstantInteger(offset)`，否则报 `constant positive integer` |
| `DecimalV3FunctionAnalyzer.java:262-277` avg 用除法推导；`avg(distinct)` 走 sum/count（约 `:343`） | ✅ `getReturnTypeOfDecimal(DIVIDE, argType, DECIMAL128P38S0)`；`rectifySumDistinct` 注释明确 sum(distinct)/count(distinct) 路径 |
| `isSparkAnsiEnabled` 只有定义、无引用（`SessionVariable.java:5485`） | ✅ 全仓 grep 只有定义处 |

未标 marker、但本会话另核的：`functions.py:1523-1535`（glbk 内置注册）✅；`FunctionAnalyzer.java:952-985`（解析顺序）✅；
`SparkFunctionCallTranslator.java:44-48`（`db.f` 原样放行）✅。

### 13.2 BE 函数命名规范（本会话定）

- 统一前缀 `spark_`，语义化后缀，**不得与现有内置/UDF 同名**；注册在 `gensrc/script/functions.py` 的独立注释块。
- fn_id 段：**`410000–419999`**（`400000–409999` 已被 glbk 的 `400001–400006` 实际占用，二者必须分开；新增前先跑生成器确认无重复 id）。
- Batch 2 命名清单：

| 函数 | 签名 | 语义 |
|---|---|---|
| `spark_collect_list` | `(T) -> ARRAY<T>` | 丢弃 NULL、空输入/全 NULL 组返回 `[]`、一次遍历 |
| `spark_collect_set` | `(T) -> ARRAY<T>` | 同上 + 去重（元素顺序不保证） |
| `spark_string_to_int` | `(VARCHAR) -> INT` | trim、拒绝科学计数法、向零截断、溢出按 ANSI 分支 |
| `spark_string_to_bigint` | `(VARCHAR) -> BIGINT` | 同上 |
| `spark_json_compact` | `(VARCHAR) -> VARCHAR` | 紧凑 JSON 文本（`json_tuple`/`get_json_object` 需要时） |
| `spark_sqrt` / `spark_pow` / `spark_asin` | `(DOUBLE[,DOUBLE]) -> DOUBLE` | 返回 IEEE NaN/Infinity（按需，替代现有 NULL 语义） |

- 约束：FE 改写必须落成对这些函数的**显式调用**（随视图/物化视图定义持久化），不依赖会话状态或节点标记；
  默认方言不调用这些函数，行为零变化。

### 13.3 `function_status.csv` 列定义（本会话定）

文件：`tools/spark-compat/golden/function_status.csv`。逐函数一行，131 行（与 `data/function_usage.csv` 一一对应）。

| 列 | 取值 | 含义 |
|---|---|---|
| `function` | 名称 | Spark 函数名（小写） |
| `kind` | `builtin` / `udf` / `table_function` | 按 §5 重新分类后的类别 |
| `occurrences` | 整数 | 调用量（来自 usage CSV） |
| `top20` | `yes` / `no` | 是否在 §5 的 top 20 名单 |
| `disposition` | `aligned` / `rewrite` / `reject` / `accept_documented` / `external_contract` / `pending_audit` | 最终处置 |
| `layer` | `fe` / `be_batch2` / `fe+be_batch2` / `none` | 实现层 |
| `batch` | `1` / `2` / `1+2` / `-` | 计划批次 |
| `evidence` | `measured` / `code` / `none` | 证据：实测 / 读码 / 尚无 |
| `notes` | 文本 | 一句话说明或指向 §7 的条目 |

统计（2026-11-09）：`aligned` 81、`rewrite` 11、`accept_documented` 8、`external_contract` 14、`reject` 7、`pending_audit` 10；
证据 `measured` 70、`code` 51、`none` 10；`kind`：builtin 113、udf 14、table_function 4。
top 20 中不在 `aligned`/`reject` 的仅三项，均为 §3 已确认例外：`sum`（DECIMAL 算术）、`cast`（列数据 Batch 2）、`gl_date_delta`（业务 UDF/内置，见 §5）。
（2026-11-10 更新：`sum` 与 `cast` 在 CSV 中已改为 `aligned`，top 20 仅剩 `gl_date_delta` 不在 `aligned`/`reject`。）
`pending_audit` 的 10 项：6 个 UDF-kind 内置名（`to_json`/`get`/`now`/`percentile_cont`/`slice`/`regexp_like`，须补差分探针）+ 4 个表函数
（`files`/`snapshots`/`table_changes`/`iceberg_version`，须逐个定"拒绝并说明"或"直通"）。

### 13.4 数据入库位置

| 路径 | 内容 |
|---|---|
| `tools/spark-compat/data/function_usage.csv` | 原样保存的 `/tmp/function_usage.csv`（131 个函数） |
| `tools/spark-compat/data/batch1/` | `align_probe.sql`（52 条探针）、`align_spark.txt`、`align_sr.txt`（首批对拍原始输出） |
| `tools/spark-compat/data/batch2/` | `queries*.json`、`spark_results*.json`、`compare*.py`、`spark_stderr*.log`（207 次/引擎的第二批原始输出与脚本） |
| `tools/spark-compat/golden/function_status.csv` | 13.3 定义的逐函数状态表（生成物） |

### 13.5 `gl_date_delta` 对账证据来源（核对结果）

证据在 `contrib/glbk-hive-udf-compat/IMPLEMENTATION-LOG.md`，核对如下：

| 证据 | 位置 | 数量 |
|---|---|---|
| Java 对账版（`gl_*_hive`）vs 原始 Hive 源码 | `IMPLEMENTATION-LOG.md:16` | 约 **85 万次**差分 |
| Java 正式版 vs Hive 的"预期差异"差分 | `:20` | 约 **270 万次**（每处差异须归入已同意的修复类别） |
| C++ 核心 vs Java 正式版（oracle 差分） | `:107` | **255.7 万条 0 差异**；本会话 QUICK 复跑 **227,588 条 0 差异** |
| 端到端样本 | `:21` + `samples/samples.csv` | **214 条/套**；4.0.17 全过；本会话在 4.1.7 与自建 4.1 包上 smoke 16/16、samples 214/214 |

结论：`gl_date_delta` 的"对齐"是**业务 UDF 级别**的对账（Hive 原实现 ↔ Java 复刻 ↔ Java 正式版 ↔ C++ 内置），
不是 Spark 内置函数级别的差分——Spark 侧没有对应的内置函数，因此 §5 把它单列为 `external_contract`。

## 14. Batch 1 完成状态与端到端验证（2026-11-09）

Batch 1（FE-only）已实现并合并到 `feature/spark-sql-dialect-4.1`：

- `[BugFix] Align Spark adapter functions with Spark semantics`（适配层：`collect_*`、`substring_index`、`locate`、`lag/lead`、`if`、`nullif`、`get_json_object`）
- `[BugFix] Align Spark cast, struct access and avg semantics`（解析/分析层：`cast` 常量折叠、`struct['field']`、`struct[int]` 拒绝、`named_struct` 重名、`avg` scale、`explode` 空数组）

合并后回归：`Spark*Test,Trino*Test,ParserTest` **550 个用例，0 失败 / 0 错误 / 0 跳过**。

端到端复核（重编 FE + 自建 4.1 集群，Spark 方言与默认方言对照）：

| 用例 | 结果 |
|---|---|
| `collect_list`（1,NULL,2） | `[1,2]` ✅ |
| `collect_set`（1,NULL,2） | `[2,1]`（顺序无保证）✅ |
| `collect_list ... FILTER (x>1)` | `[2,3]` ✅ |
| `substring_index('.',0)` / NULL / 空分隔符 | `''` / `NULL` / `''` ✅ |
| `locate('','abc',1)` / `locate('',NULL,1)` | `1` / `NULL` ✅ |
| `lag(x,0,'d') OVER` | 报"offset 必须是常量正整数"（**已知限制**，见下） |
| `lag(x,-1,'d') OVER` | 报第三参数类型不可转换（该默认值在 Spark 同样非法） |
| `if(1,'a','b')` / `if(NULL,'a','b')` | 报错（要求 BOOLEAN）/ `'b'` ✅ |
| `nullif('1',1.0)` / `nullif('1',2.0)` | `NULL` / `'1'` ✅ |
| `cast('1.5'/'1.9'/'1e3'/'2147483648' as int)` | `1` / `1` / `NULL` / `NULL` ✅ |
| `named_struct(...)['a']` / `[1]` / 重名字段 | `1` / 报错（Spark 不支持结构体整数下标）/ 报错（含 Spark 说明）✅ |
| `avg(DECIMAL(10,2))` | `1.333333` ✅（默认方言仍 `1.33333333`） |
| `explode(array())` / `explode(array(NULL))` | 0 行 / 1 行 NULL ✅ |
| `get_json_object` 嵌套对象 | 放行，返回 `{"b": 1}`（与 Spark `{"b":1}` 为已记录差异）✅ |
| 默认方言对照：`cast('1.5' as int)`、`avg`、`struct[1]`、`struct['a']`、重名 `named_struct` | 全部保持原行为 ✅ |

**已知限制（写入 §10 风险）**：带 `OVER` 的 `lag(x,0)` / `lead(x,0)` 仍落入"offset 必须是常量正整数"的分析错误——改写需要保持 `FunctionCallExpr` 才能带窗口，当前实现只能覆盖非窗口形式。后续小修应给出明确的方言错误信息（而不是让用户以为语法错误），或在 FE 侧用等价窗口函数表达。

`function_status.csv` 已同步：`aligned` 92、`accept_documented` 8、`rewrite` 1（仅 `cast` 列数据）、`external_contract` 14、`reject` 6、`pending_audit` 10。

## 15. 业务 UDF 别名实施结果（2026-11-09）

用户决定：`decode/nvl/to_char/to_date/date_delta` 保持短名并映射到 `gl_` 实现（全方言可用）；`gl_now` 保持 Java UDF，短名 `now` 不提供。

| 短名 | gl_ 实现 | 实现方式 | 提交 |
|---|---|---|---|
| `decode` | `gl_decode` | 新增 C++ 变参 `(VARCHAR,...)`（fn_id 400007），短名为别名条目 400008 | `88dc97ed209` |
| `date_delta` | `gl_date_delta` | BE 别名条目 400009，指向 `gl_date_delta` 同一组符号 | `88dc97ed209` |
| `nvl` | `gl_nvl`（映射到 `ifnull`） | FE 全方言别名，保持返回类型 | `6e1c4ca3815` |
| `to_char` | `gl_to_char`（→ `date_format`） | FE 别名 + Oracle 掩码→MySQL 掩码翻译；默认掩码按 Oracle `DD-MON-YY` | `6e1c4ca3815` |
| `to_date` | `gl_to_date`（2 参 → `str_to_date`） | FE 别名 + Oracle 掩码翻译；1 参沿用现有 `to_date` | `6e1c4ca3815` |
| `now` | `gl_now` | 保持 Java UDF（BE JVM 时区），短名不提供 | — |

**Spark 方言的特殊处理**（`a8c3f6ae4ed` 修正）：普通 `to_date(s,'yyyy-MM-dd')` 继续走 Spark 的 Java 模式规则，普通 `to_char` 继续拒绝；只有 `gl_to_date`/`gl_to_char`/`gl_nvl`/`nvl` 走 Oracle/别名路径。

**必要的 FE 配套**（`b504e91ef24`）：把 `gl_decode`/`decode`/`date_delta` 加入 `FunctionSet.notAlwaysNullResultWithNullParamFunctions`，否则常量 NULL 会被提前折叠成 NULL（`decode(NULL,NULL,'x')` 会返回 NULL）或吞掉 `date_delta` 的参数错误。

**验证**（重编 FE/BE + 自建 4.1 集群）：

| 用例 | 结果 |
|---|---|
| `decode('a','a','x','b','y')` / `('c','a','x','y')` / `('c','a','x')` | `x` / `y` / NULL ✅ |
| `decode(NULL,NULL,'x')` | `x`（NULL 与 NULL 视为相等）✅ |
| `gl_decode(...)` | 与 `decode` 相同 ✅ |
| `date_delta('20190417','d=+1')` | `20190418`，与 `gl_date_delta` 相同 ✅ |
| `date_delta('20190417','+1',NULL)` | 报参数错误（未被折叠吞掉）✅ |
| `nvl(NULL,1)` / `nvl(1,2)` | `1` / `1`（保持数值类型）✅ |
| `to_char('2019-04-17')` / `('...','YYYY-MM-DD')` | `17-Apr-19` / `2019-04-17` ✅ |
| `to_date('2019-04-17','YYYY-MM-DD')` | `2019-04-17` ✅ |
| `gl_to_date` / `gl_to_char` | 同上 ✅ |
| `to_date('2019-04-17')`（1 参） | 行为不变 ✅ |
| `to_char(...,'FMYYYY')` | 显式拒绝（不支持的 Oracle 元素）✅ |
| Spark：`to_date('2019-04-17','yyyy-MM-dd')` | Spark Java 模式路径，`2019-04-17` ✅ |
| Spark：`to_char('2019-04-17')` | 仍然拒绝（Spark 语义）✅ |
| Spark：`gl_to_date('2019-04-17','YYYY-MM-DD')` | Oracle 别名路径，`2019-04-17` ✅ |
| Spark：`nvl(NULL,1)` | `1` ✅ |

合并回归：`Spark*Test,Trino*Test,ParserTest,BusinessUdfAliasTest,OracleDateFormatTest` **566 个用例全绿**。

## 16. Batch 2：原生 `collect_list`/`collect_set` 与 `regexp_*`/`slice`（2026-11-09）

用户决定：Batch 2 只做 `collect_list`/`collect_set`（BE 原生聚合）与从待审清单中挑出的 `regexp_*`、`slice`；
其余 `pending_audit` 函数（`to_json`、`get`、`now`、`percentile_cont`、`files`、`snapshots`、`table_changes`、
`iceberg_version`）按"不用处理"留在清单中。

### 16.1 `collect_list` / `collect_set`

| 层 | 实现 |
|---|---|
| BE | `ArrayAggAggregateFunctionV2<AggState, SkipNull, IsSet>`（`be/src/exprs/agg/array_agg.h`）：`SkipNull=true` 时 NULL 值不进入累加器，空组/全 NULL 组返回 `[]`；`IsSet=true` 时在 finalize 中去重 |
| BE 注册 | `aggregate_resolver_others.cpp` 为 `spark_collect_list`（`IsSet=false`）与 `spark_collect_set`（`IsSet=true`）注册 general + window 映射，状态 `ArrayAggAggregateStateV2`/`ArrayAggWindowStateV2` |
| FE | `FunctionSet` 新增 `spark_collect_list`/`spark_collect_set`（`ANY_ELEMENT → ANY_ARRAY`，中间类型 `ANY_STRUCT`，`ignoresDistinct=true`、analytic、空输入返回非 NULL） |
| FE 分析 | `FunctionAnalyzer` 设置返回类型 `ArrayType(arg)`、非空、并置 distinct 标记；`FILTER (WHERE ...)` 由适配层改写为 `CASE`；`ORDER BY` 显式拒绝；`DecimalV3FunctionAnalyzer`、`PushDownNonGroupedAggregateBelowUnion` 同步加入名单 |

端到端才暴露、单元测试未覆盖的三个缺陷（本次已修）：

1. **`collect_set` 不去重**：BE 去重只看 `ctx->get_is_distinct()`，FE 的函数级 distinct 标记传不到 BE。改为
   `if (IsSet || ctx->get_is_distinct())`，聚合函数自身承担 `collect_set` 的隐式去重。
2. **窗口形式返回乱值/空数组**：`is_result_non_nullable()` 让 analytor 构建非空结果列，而 `get_values()` 把可空
   `result_column` 当数组列追加，NULL 掩码被读成数组数据。修正为在 `dst` 非空而 `result_column` 可空时追加其 data 列。
3. **SQL 用例建表失败**：`CREATE TABLE t_arr (a ARRAY<INT>)` 被 `CreateTableAnalyzer` 拒绝（首列不能是 ARRAY），
   用例改为 `(id INT, a ARRAY<INT>)`。

### 16.2 `regexp_*` 与 `slice`（对照本地 Spark 3.5.2 源码）

| 函数 | Spark 3.5.2 语义 | 适配实现 |
|---|---|---|
| `slice(arr, start, length)` | `start==0` 报错；`start<0` 从尾部计数；越界返回 `[]`；`length<0` 报错 | 常量 `start>0` 直接 `array_slice`；`start==0` 拒绝；负/未知 start 用 `array_length+start+1` 并加下界保护；常量负 length 拒绝 |
| `regexp_extract(str, pat[, idx])` | 默认 `idx=1`；`idx=0` 返回整个匹配；无匹配返回 `""`；组号越界抛 `REGEX_GROUP_INDEX` | 默认组改写；常量组号校验 `0..groupCount`，越界显式拒绝并说明 Spark 行为 |
| `regexp_extract_all(str, pat[, idx])` | 默认 `idx=1`；无匹配返回空数组 | 显式补默认组号 1 后调用同名函数，常量组号同样校验 |
| `regexp_substr(str, pat)` | 等价于 `NullIf(regexp_extract(idx=0), "")` | 改写为 `nullif(regexp_extract(...,0), '')` |
| `regexp_replace(str, pat, rep[, pos])` | `$n` 引用组；可选正数起始位置 | `$n → \n`；带位置时改写为前缀 `\|\|` 后缀替换 |
| `regexp_like` / `rlike` | Java 正则 | 常量模式做 RE2 兼容性校验，Java 专有构造（look-ahead 等）显式拒绝 |

### 16.3 验证

| 范围 | 结果 |
|---|---|
| FE UT | 新增 `SparkRegexpSliceAlignmentTest`（10 个用例）；`SparkFunctionAlignmentTest`、`SparkFunctionTest` 更新；合并回归 `Spark*Test,Trino*Test,ParserTest` **313 个用例 0 失败** |
| BE UT | `AggregateTest.test_spark_collect_list_and_set`（含"隐式去重"与窗口 `get_values` 两个回归点）、`test_array_agg*` 通过 |
| 集群 e2e（自建 4.1 FE+BE，Spark 方言） | `collect_list(NULL,1,2)` → `[1,2]`；`collect_set` → `[1,2,3]`（先去重）；`FILTER` → `[2,2,3]`/`[2,3]`；空组/全 NULL → `[]`；`GROUP BY`、窗口、DECIMAL、`ARRAY<INT>` 元素全部符合 R 文件；`slice` 正/负/越界/0/-1 全部符合；`regexp_extract`（组 1/0/无匹配/越界拒绝）、`regexp_extract_all`、`regexp_substr`、`regexp_replace`（含起始位置）、`regexp_like`/`rlike` 的 Java 构造拒绝全部符合 |
| SQL 用例 | 新增 `test/sql/test_spark_collect`（T/R 各 96 行） |

**e2e 发现（已记录为使用约束）**：`[1,2,3]` 这种数组字面量不是 Spark 语法，Spark 方言解析失败后会按既有降级策略交给
StarRocks 解析器，此时该语句不经过 Spark 改写规则——`slice([1,2,3],1,1)` 会得到 "No matching function" 而不是 Spark
语义。Spark 方言内请使用 `array(1,2,3)`；SQL 用例已全部改为 `array(...)`。

`function_status.csv` 计数：`aligned` 95、`accept_documented` 8、`external_contract` 13、`pending_audit` 8、`reject` 6、
`rewrite` 1（`cast` 列数据）。`regexp_extract` 证据级别由 `code` 提升为 `measured`。

## 17. Batch 2 续：`cast` 列数据与运行期保险（2026-11-10）

### 17.1 `cast` 列数据

- 解析期 `SparkExprBuilder.visitCast` 对非常量、非 `TRY_CAST` 的 `CAST(x AS INT/BIGINT)` 打标记
  （`spark_cast_int_source` / `spark_cast_bigint_source`），分析期 `SparkFunctionRewriter.rewriteCastSource`
  按源类型改写：字符串源 → `spark_string_to_int` / `spark_string_to_bigint`（ANSI 开启时 `_ansi` 变体，
  fn_id 400048-400051），其他源 → 单参 `coalesce(source)` 恒等包装以保留外层 CAST 语义且只求值一次。
  改写结果是显式函数调用，随视图定义持久化；ANSI 选择在分析期固化，不按会话门控。
- BE 解析器（`be/src/exprs/spark_string_functions.{h,cpp}`）按 Spark `UTF8String.toInt/toLong` 实现：
  trim 0x00-0x20/0x7F、可选正负号、单个小数点向零截断、拒绝科学计数法、负累积 + 宽类型检测溢出；
  ANSI 严格形式拒绝小数并置错误。
- Spark 3.5.2 实测：`'1.5'`=1、`'.5'`=0、`'1.'`=1、`'1e3'`=NULL、`'2147483648'`(INT)=NULL、
  `'9223372036854775808'`(BIGINT)=NULL、`'  -12.75 '`=-12、`'abc'`=NULL；ANSI 开时非法值报错。
- 验证：BE `SparkStringFunctionsTest` 5/5；FE 联合回归 111/111；e2e 三组列数据查询与 Spark 3.5.2 逐项一致，
  `EXPLAIN` 含 `spark_string_to_int`，Spark 方言建的视图在默认方言查询仍走该函数，默认方言行为不变。
- 已记录残留：`TINYINT`/`SMALLINT` 目标（Spark `cast('1.5' as tinyint)`=1、SR=NULL）与分析器插入的隐式转换；
  `TRY_CAST` 实测两边一致。`function_status.csv` 的 `cast` 行由 `rewrite` 改为 `aligned` 并写明残留。

### 17.2 运行期保险（§5.2）

- 新增生产类 `SparkFunctionAlignment`：证明等价白名单 88、接受项 9、Spark 3.5.2 函数名单 424 条
  （从测试资源迁到 `fe/fe-core/src/main/resources/spark/`），`isAligned` 由改写注册表、拒绝目录、
  等价白名单与接受项求并集。
- `ExpressionAnalyzer.visitFunctionCall` 在 Spark 改写之后对 `isSparkDialect()` 节点检查：名字在 Spark 名单、
  StarRocks 有同名内置、且没有任何处置时抛 `SemanticException`（带 catalog 原因）；`spark_*` 目标、
  StarRocks 不存在的名字、窗口/聚合直通名短路；只看解析期标记，不看会话变量。
- 验证：`SparkFunctionAlignmentGuardTest` 6/6（含合成未分类名、catalog 原因拼装、默认方言视图在 Spark 会话
  可用且计划无 `spark_*`）；FE 联合回归 111/111；e2e 验证 catalog 拒绝仍带原因、`json_object_keys` 仍报
  "No matching function"、默认方言 `ceil` 视图在 Spark 会话返回 2。
- 分类分区仍为 192 = `spark_*` 29 + 改写 57 + 拒绝 9 + 等价 88 + 接受 9（测试打印并断言分区和等于 192）。

## 18. 性能基线（2026-11-10）

### 18.1 方法

- 数据：`perf_t` 3,276,800 行、100 个分组；`s2` 有 196,608 个 NULL；`dt` 覆盖 2020-01-01..2021-11-18；
  `fmt` 为常量 `yyyy-MM-dd HH:mm:ss.SSS`。规模低于 Q34 约定的 ≥1000 万行，本轮只作同机同数据的相对对比，
  不作为 Q34 的验收结论。
- 同一段 SQL 文本分别在默认方言与会话内 `SET sql_dialect='spark'` 执行；先 `SET enable_profile=false`；
  每个探针 1 次预热 + 3 次计时取中位数。客户端每次调用含约 473-518 ms 的 docker/客户端固定开销，
  因此另做 N=20/会话的按查询计时（total/N，不与空跑相减）作为判读依据。"整句比"是含固定开销的比值，
  会稀释真实差异。
- 探针：`locate3`、`substr_idx`、`split_part`、`date_format`（常量格式与列格式）、`to_date`、`to_char`、
  `regexp_replace`、`regexp_extract`、`slice`、`cast_col`、`ceil_double`、`sqrt`、`avg_dec`、`sum_dec`、
  `collect_set` / `collect_list`。每句都聚合 3.27M 行，扫描占大头。

### 18.2 结果

| 探针 | 默认 ms | Spark ms | 整句比 | 按查询 默认→Spark ms | 按查询比 |
|---|---:|---:|---:|---|---:|
| locate3 | 532.0 | 583.5 | 1.10 | 25.2 → 44.3 | 1.76 |
| substr_idx | 577.0 | 610.1 | 1.06 | 24.1 → 65.2 | 2.70 |
| split_part | 521.6 | 507.8 | 0.97 | 21.4 → 22.0 | 1.03 |
| date_format（常量格式） | 554.3 | 946.8 | 1.71 | 82.9 → 454.8 | **5.49** |
| date_format（列格式） | 781.1 | 944.4 | 1.21 | 327.8 → 484.8 | **1.48** |
| to_date | 629.2 | 673.7 | 1.07 | 165.5 → 163.7 | 0.99 |
| to_char | 无对照 | 889.0 | - | - | - |
| regexp_replace | 509.8 | 516.4 | 1.01 | - | 1.14 |
| regexp_extract | 501.0 | 543.7 | 1.09 | - | 1.16 |
| slice | 无对照 | 495.7 | - | - | - |
| cast_col | 520.4 | 578.1 | 1.11 | - | 0.98 |
| ceil_double | 500.3 | 496.6 | 0.99 | 13.4 → 17.3 | 1.29 |
| sqrt | 536.9 | 513.3 | 0.96 | - | 0.97 |
| avg_dec | 534.2 | 540.1 | 1.01 | - | 1.11 |
| sum_dec | 497.0 | 530.9 | 1.07 | 13.1 → 33.1 | **2.52** |
| collect_set / collect_list | 无对照 | 535.3 / 508.6 | - | - | - |

`EXPLAIN` 证据（Spark 会话）：`spark_split_part`、`spark_date_format`（常量与列两式）、`spark_to_char`、
`spark_string_to_int`、`spark_ceil_double`、`spark_sqrt`、`spark_avg`、`spark_sum`；`to_date` 改写为
`str_to_date(CAST(dt AS VARCHAR), '%Y-%m-%d')`（本节数据测量于 2026-11-10；评审 I2 之后两参 `to_date` 一律改写为
`spark_to_date`，故 `to_date` 一列是旧形状的基线，不是当前改写）；`slice` 改写为
`ifnull(array_length(array_slice(regexp_split(s,'-'),2,2)),-1)`；`locate` / `substring_index` 只多了
`if(s IS NULL, NULL, ...)` 空值保护；`regexp_replace` / `regexp_extract` 保持原生函数。

### 18.3 结论与后续

- 只做 FE 改写的函数没有可见退化：`split_part` 0.97-1.03、`cast_col` 0.98、`sqrt` 0.97、`to_date` 0.99、
  `regexp_*` 1.01-1.16，都在噪声范围；`spark_split_part` 与 `spark_string_to_int` 略快于原生。
- 真实退化集中在 `date_format`：常量格式按查询 82.9 → 454.8 ms（5.49x）。格式串不是每行解析
  （`compile_constant_pattern` 每次调用只编译一次），慢在每行无条件计算星期、一年中的第几天、周序号等
  派生字段，无条件做一次 `cctz::convert` + `timezone.lookup`（格式里并没有 `z/Z/X`），以及每行新建一个
  `std::string`；原生 `date_format` 有常量格式快路径。`yyyy-MM-dd HH:mm:ss.SSS` 含 `S`，没有精确等价的
  MySQL 格式，所以不能保留原生函数。列格式 327.8 → 484.8 ms（1.48x）同源。
- 次一级：`sum_dec` 按查询 13.1 → 33.1 ms（2.52x，整句 1.07x）。这个差距**不是**聚合函数实现慢，而是两个
  方言执行了两个不同的计划：默认方言的 `MergeTwoAggRule` 把 `sum(sum(d) GROUP BY g)` 合并成对 `d` 的一次
  无分组 `sum`，Spark 侧保留了内层分组聚合。详见 §18.5。
- 后续：按 §18.4 已实现"只算模式用到的字段 + 无时区字母跳过时区查找 + 复用输出缓冲"，常量格式退化从 5.49x
  降到 3.10x；剩余差距是逐字段格式化本身没有原生常量格式快路径。随后仍需按 Q34 的 ≥1000 万行数据重跑，
  确认退化不超过 5%。在此之前不对外宣称"函数对齐没有性能代价"。
- 默认方言没有 `to_char(DECIMAL)`、`slice`、`collect_*`，这三类缺少默认方言对照，Spark 侧数值只作参考。

### 18.4 `spark_date_format` 优化（2026-11-10）

改动（`be/src/exprs/spark_date_functions.cpp`）：

- `CompiledPattern` 增加 `required_fields` 位掩码，`compile_pattern` / `compile_constant_pattern`
  在编译模式时一次性算出模式真正用到的派生字段（年、ISO 周年、年内周、月内周、年内日、星期、月内第几个星期几、
  以及是否用到时区）。
- `format_datetime` 只为置位的字段调用 `DateTimeValue` 的派生计算；`z/Z/X` 都不在模式里时整段
  `cctz::convert` + `timezone.lookup` 跳过。
- 输出缓冲由调用方持有：`date_format` 在行循环外声明一个 `std::string`，`format_datetime` 先 `clear()`
  再 `reserve()` 复用，不再每行新建字符串。

单测：`SparkDateFunctionsTest` 17/17 通过，新增 `constantZoneFreePatternFormatsColumnRows`（常量无时区模式、
连续三行复用缓冲）与 `derivedCalendarFieldsAtBoundaries`（`Y/w/W/D/F/u/E/k/K/h/a` 在年、月边界的手算值，
周序号用 Locale.US 模型交叉核对）。`EXPLAIN` 仍为 `spark_date_format`；`min/max` 抽查格式结果与优化前一致。

重测（同一 `perf_t`、同一 N=20 方法，启动基线 501.2 ms）：

| 探针 | 优化前 Spark 按查询 ms | 优化后 Spark 按查询 ms | 变化 | 优化后 默认→Spark 比 |
|---|---:|---:|---:|---:|
| date_format（常量格式） | 454.8 | 252.4 | -44.5% | 81.5 → 252.4（3.10x，原 5.49x） |
| date_format（列格式） | 484.8 | 288.2 | -40.6% | 326.6 → 288.2（0.88x，原 1.48x） |

对照组稳定，说明差异不是环境漂移：`to_date` Spark 侧 163.7 → 163.6 ms，`date_format` 默认方言
常量格式 82.9 → 81.5 ms、列格式 327.8 → 326.6 ms。

结论：

- 常量格式仍比原生慢 3.10x，但绝对代价从 +372 ms 降到 +171 ms。剩下的开销是逐字段格式化本身
  （每个 `PatternItem` 取一个字段值再写缓冲），原生函数对常量格式走的是按类型特化的写路径，两者不在同一量级。
  要再往下压只能为常见格式做常量快路径，属于另一轮工作，本轮不做。
- 列格式 Spark 侧已略快于原生（0.88x）：Spark 侧对"上次用过的模式"有 thread-local 缓存，
  原生 `date_format` 遇到非常量格式每行都要编译。
- `sum_dec` 2.52x 的原因见 §18.5；`locate` / `substring_index` 的空值保护开销未变，见 §18.3。

### 18.5 复核：`sum_dec` 的 2.52x 是计划形态，不是聚合函数慢（2026-11-10）

§18.2 的 `sum_dec` 探针是 `SELECT sum(x) FROM (SELECT sum(d) x FROM perf_t GROUP BY g) t`。
把这一句拆成三种形态，两个方言交替测量（N=20、5 轮交错、各自启动基线相减）：

| 形态 | 默认 ms | Spark ms | 比 |
|---|---:|---:|---:|
| `sum(d)` 无分组 | 10.54 | 13.35 | 1.27 |
| `sum(d) ... GROUP BY g`（100 组） | 30.86 | 30.69 | 0.99 |
| 两级 `sum(sum(d) GROUP BY g)` | 13.99 | 32.09 | 2.29 |

`EXPLAIN` 对比给出了原因：

- 默认方言被 `MergeTwoAggRule` 改写，内层 `GROUP BY g` 的聚合整个消失，计划里只有一次
  `AGGREGATE (update serialize) output: sum(3: d)` 的无分组扫描；Spark 侧保留了
  `AGGREGATE (update finalize) GROUP BY g` → `Project` → `AGGREGATE (update serialize)` 的两级结构。
- `MergeTwoAggRule` 的白名单是 `{sum, max, min, bitmap_union, hll_union, percentile_union, any_value}`，
  不含 `spark_sum`，所以改写不触发。这个不改写是**必要的**：Spark 语义下内层 `sum` 的结果类型是
  `DECIMAL(28,4)`（p+10），外层是 `DECIMAL(38,4)`，而且内层某一组溢出会变 NULL、外层会把它当 NULL 跳过，
  直接合并成对 `d` 的 `sum` 会同时改变返回类型和溢出行为。

因此 `sum_dec` 的 2.52x 是两个计划之间的差，不是同一计划下两个实现之间的差。同计划对比：

- 无分组：10.54 → 13.35 ms，每行多约 0.9 ns。来源是 `spark_sum` 每行要做
  `count++`、带溢出检查的加法、与 `10^min(p+10,38)` 比较、粘性溢出标记，而且状态是 40 字节
  （两个 int128 + int64 + bool）而不是原生 `sum` 的单个 int128；另外原生 `sum` 重写了
  `update_batch_single_state` 的紧凑循环，`spark_sum` 走基类的逐行 `update()`。
- 分组：30.69 vs 30.86 ms，哈希/探测开销占主导，上述差异被掩盖。
- 累加器宽度不是原因：`d` 是 `DECIMAL(18,4)`，原生 `sum` 返回 `DECIMAL(38,4)`（int128），
  `spark_sum` 返回 `DECIMAL(28,4)`（也是 int128）。只有输入是 `DECIMAL32` 时原生会退到 8 字节
  `DECIMAL64`，Spark 侧仍一律 int128。

可选优化（未做）：给 `spark_sum` / `spark_avg` 补一个 `update_batch_single_state` 紧凑循环，
无分组聚合可以少掉逐行虚调用和每行的元数据分支；分组聚合不受影响。收益上限约 3 ms/查询（无分组形态），
优先级低于数据规模更大的 Q34 复测。

### 18.6 能否直接用原生 `sum`（2026-11-10）

不可以完全等价。与 Spark 只有两处差异，都实测过：

1. 返回类型。`sum(DECIMAL(p,s))`：Spark = `DECIMAL(min(p+10,38), s)`，原生 = `DECIMAL(38, s)`。
   实测（`sql_dialect='spark'` 下建视图后 `DESC`）：`DECIMAL(18,4)` 输入 → 视图列 `decimal(28,4)`；
   默认方言同句 → `decimal(38,4)`。CTAS 建表同样按各自方言落类型（`CREATE TABLE ... AS`
   在 Spark 下为 `decimal(28,4)`）。下游按列类型做 CAST、建表、读元数据时可见。
2. 溢出。Spark 累加超过 `10^min(p+10,38)` 时结果变 NULL 且保持；原生 `sum` 不做检查，int128 直接环绕。
   实测 `sum(x)`，x 为两行 `DECIMAL(38,0) = 9e37`：Spark 返回 `NULL`，原生返回
   `-160282366920938463463374607431768211456`。输入是 `DECIMAL(38,s)` 时两边类型相同，溢出差异依然存在，
   这是最容易被漏掉的一处。

相同的部分：空输入与全 NULL 分组两边都返回 NULL；非 DECIMAL 输入（int → BIGINT、double → DOUBLE）
Spark 与原生一致，`SparkFunctionRewriter` 也不改写它们。两级聚合也不构成"不齐"：Spark 的
`RemoveRedundantAggregates` 只删"仅为了去重"的下层聚合，而 `sum` 对重复值敏感，Spark 同样保留两级聚合。

结论：若接受"返回精度由 38 变 28、极端溢出由 NULL 变错误值"，可以直接用原生 `sum`，顺带拿回
§18.5 的 1.27x / 2.29x；否则保留 `spark_sum`，只做 batch 循环优化。倾向保留。

### 18.7 差分对比工具、年位数修复与 pmod/concat_ws 对齐（2026-11-11）

#### 工具位置与方法

差分工具已落在仓库内：`tools/spark-compat/diff/`（README、`pom.xml`、`src/SparkDiff.java`、
`gen_data.py`、`probes/`、`run.py`、`allowlist.csv`）。

- `gen_data.py` 生成固定种子（20261110）的数据集：`diff_t` 1028 行、`diff_d38` 11 行；数据集写成 JSON，
  避免 Spark CSV 读取把 `""` 变成 NULL。StarRocks 侧用 stream load 装载同一份数据。
- `src/SparkDiff.java` 用本机离线 maven 的 Spark 3.5.2，`local[2]`、`Asia/Shanghai`、`ansi=false`，
  逐条执行 probe，把每列按 token 输出；`DIFF_POLICY` 选择 `LEGACY` 或 `CORRECTED`。
- `run.py` 先跑 StarRocks（127.0.0.1:9030，库 `spark_diff`），再并行跑两个 policy 的 Spark，
  比较规则：DECIMAL 精确比较、浮点 1e-9 容差（聚合/窗口组 1e-7）、NULL 对齐、NaN/Infinity 独立 token。
- `allowlist.csv` 的键是 `(probe, policy, side)`，支持 shell glob，但每条都必须写原因；工具拒绝
  空原因和 `TODO`，存在任何未豁免差异时退出码非 0。`--update-allowlist` 只写 `TODO` 条目，必须人工复核。
- 另有 `--only`、`--skip-load`、`--sequential-spark`、`--work-dir`、`--results-dir` 等开关；
  `work/`、`results/`、`__pycache__/`、`*.class` 已在 `.gitignore` 中。

#### 覆盖与结果

- 535 条 probe、17 个组：`accept_documented`、`aggregates`、`cast`、`collect`、`complex`、
  `conditional`、`date_format_matrix`、`date_parse_matrix`、`datetime`、`errors`、`json`、`math`、
  `regexp`、`reject`、`sr_only`、`strings`、`window`。
- 两个 policy（`LEGACY`、`CORRECTED`）全部 PASS：未豁免差异 0，schema 检查 7/7（`sum`/`avg` 的
  `DECIMAL(28,4)`、`DECIMAL(22,8)`，`ceil`/`floor` 的 `DECIMAL(15,0)`，`sign`/`sum(double)`/`avg(double)` 的 DOUBLE）。
- allowlist 309 行，全部带具体原因。日期/时间矩阵在 `LEGACY` 下几乎全部直接相等（109/110 条 format、
  110 条 parse），`CORRECTED` 下的差异行全部由 policy 解释；聚合组 18 条中 17 条直接相等，
  1 条为已记录的 `sum(d)/count(d)` 小数位差异。
- 本轮新增的 probe：`math_pmod_dec`（DECIMAL 余数类型 + DECIMAL256 求和路径）、`math_pmod_nulls`
  （NULL 侧与除数为 0）、`concat_ws_matrix`（NULL separator / NULL array / 全 NULL 元素）。当时放在
  `accept_documented` 组的 `doc_concat_ws_multi_array`、`doc_pmod_boolean`、`doc_pmod_string` 在 §18.8
  移到对应组（`concat_ws_multi_*`、`err_pmod_*`、`math_pmod_string`）。

#### 已修复

1. **年位数（`y` run）bug**。FE 常量格式快路径（`JavaDateTimePatternTranslator.letter`）原来把除 `yy`
   之外的任意 `y` 连续段都映射为 `%Y`，于是 1/3/5/6/7 个字母输出错误（`yyyyy` 输出 `2024` 而非 `02024`），
   5 个及以上解析为 NULL。现在只有 2 和 4 保持原生，其它长度回退到后端 `spark_date_format` /
   `spark_to_timestamp`，与 Spark 的 `SimpleDateFormat` 语义一致（999 的 `yyy` 为 `999`、`yyyy` 为 `0999`）。
   新增 FE 测试 `testDateFormatNonStandardYearRunUsesSparkFunction`、
   `testToTimestampNonStandardYearRunUsesSparkFunction`（`SparkDateTimeFormatAlignmentTest` 11/11），
   BE 测试 `SparkDateFunctionsTest.yearRunDigitsFollowSpark`（18/18）。线上 FE 实测 9 个取值与 Spark `LEGACY` 一致。
2. **`pmod`**。原来在 `PROVEN_EQUIVALENT` 里，实际语义不同（Spark 对负数取模后回绕到同号，
   StarRocks 原生直接返回 `%` 的符号）。现在 `SparkFunctionRewriter.rewritePmod` 在分析期改写成
   `if(a IS NULL OR b IS NULL OR b = 0, CAST(NULL AS T), if(r < 0 AND b > 0, r + b, r))`，其中 `r = a MOD b`；
   结果类型按 Spark 的 widening 规则（INT/FLOAT/DOUBLE/SMALLINT/TINYINT/BIGINT，裸整数字面量为 INT、
   超出 INT 为 BIGINT），DECIMAL 按 Spark `Remainder` 的
   `resultScale = max(s1,s2)`、`resultPrecision = min(p1-s1,p2-s2) + resultScale` 推导，
   当 38 位 DECIMAL 的加法不能证明精确时用 `DECIMAL(76, maxScale)` 临时值再 CAST 回来，
   避免在 128 位加法里溢出。单测覆盖改写形状、NULL 侧类型、完整类型矩阵（含 `pmod(5, tb)`→INT、
   `pmod(5000000000,3)`→BIGINT、FLOAT/DOUBLE 提升）、原生 pmod 对照。差分：整数与 DECIMAL 全部相等，
   另有 34 条定向 + 54 条随机 DECIMAL 用例与 Spark 对齐；`decimal(3,1)`、`decimal(5,2)`、`decimal(38,20)`
   的 pmod 视图可正常建/读。
3. **`concat_ws(sep, NULL array)`**。Spark 返回 `''`，原实现走原生函数返回 NULL。现在改写为
   `if(sep IS NULL, NULL, if(array IS NULL, '', array_join(array, sep)))`：先判分隔符（NULL 分隔符仍为 NULL），
   NULL 元素仍被 `array_join` 跳过。带数组且参数个数不为 2 的形式（如 `concat_ws(',', a1, a2)`）
   在分析期显式报错，而不是静默用 StarRocks 语义执行。（§18.8 已把该限制放开为任意位置的多数组。）

#### 本轮新确认并已写入文档的差异

- `unix_timestamp` 的**单参形式**早于 1970 的瞬时被钳到 0（Spark 返回负秒数），`from_unixtime` 的负值同理；
  带格式串的 `unix_timestamp(str, fmt)` 已与 Spark 一致（2026-11-11 评审 I3，见 18.2 的 `to_date` 改写说明）。
- 列参数的 `upper`/`lower` 只做 ASCII 映射（常量表达式在 FE 折叠，与 Spark 一致）。
- `abs(INT_MIN)` / `abs(BIGINT_MIN)` 返回正幅值而非回绕。
- `explode(NULL array)` 报错（Spark 返回 0 行）。
- `get_json_object` 的嵌套数组/对象重新序列化后带空格。
- `cast` 边界：`'NaN'`/`'Infinity'` 字符串转 DOUBLE 为 NULL、超范围或非有限 DOUBLE/FLOAT 转 INT/BIGINT
  为 NULL、超精度字符串转 DECIMAL 不为 NULL、纯年份字符串转 DATE 为 NULL。
- 1582-10-15 之前的星期字母（儒略历 vs 前推格里历）与时区首次切换前的 `z`/`Z`（`LMT`/`+0805` vs `CST`/`+0800`）。
- `pmod` 仍走原生的参数族：LARGEINT、字符串（`pmod(5,'3')` 为 BIGINT `2`，Spark 为 DOUBLE `2.0`）、
  两个参数都为 NULL、以及 BOOLEAN/DATE/BINARY（StarRocks 返回值，Spark 报 `DATATYPE_MISMATCH`）。
  （§18.8 已收窄为只剩 LARGEINT：字符串改走 DOUBLE，BOOLEAN/DATE/DATETIME/BINARY 改为分析期报错。）
- `concat_ws` 多数组形式被显式拒绝。（§18.8 已放开。）

#### 复现与验证

```bash
cd tools/spark-compat/diff && python3 run.py            # 差分：两 policy 全 PASS 才返回 0
cd tools/spark-compat/diff && python3 run.py --only math  # 单组
```

FE 回归（本轮）：`Spark*Test,Trino*Test,ParserTest` 共 609 条、0 失败；FE 重新打包部署后
（`fe-core-4.1.jar` sha256 `91ce7cdb…af9d1ae`）线上差分全部通过。BE：`SparkDateFunctionsTest` 18/18。

未提交：本轮所有改动仍在工作区（本计划不涉及 push）。

### 18.8 覆盖补齐、user 家族与 pmod/concat_ws 收口（2026-11-11）

#### 覆盖补齐：97 个已对齐函数每个都有 probe

- 审计 `tools/spark-compat/golden/function_status.csv`：81/97 个已对齐函数至少有 1 条 probe。本轮补齐
  其余函数，并修正 `sort_array` probe（原 SQL 实际调用的是 `array_sort`；两者现在各有独立 probe）。
- 新增 `environment` 组：`user()`/`current_user()` 解析为非空、`current_database()` 非空、
  `current_date()` 等于 `current_timestamp()` 的日期、`rand()` 落在 `[0,1)`、`schema_rand` 为 DOUBLE。
  登录身份（`env_user_value`）不比较值，只在 allowlist 里说明。
- 聚合组补 `variance`/`var_samp`/`var_pop`/`stddev_samp`/`stddev_pop`（INT、DECIMAL、分组、空组、
  全 NULL）、`median`/`percentile`（精确）、`percentile_approx`（INT/DECIMAL/三参数/截断用例）、
  `GROUPING SETS` + `grouping()`；时间组补 `trunc`（date/timestamp/短单位）、`date_trunc`、`date_diff`
  及三个 schema probe；字符串组补 `crc32`、`str_to_map`、`sort_array`/`array_sort`、`concat_ws` 多数组矩阵。
- 现状：582 条 probe、18 个组、allowlist 315 行（含表头）。

#### 修复

1. **`user()` / `current_user()`**。Spark 语法把括号形式解析成普通函数调用，之前 `SELECT user()` 在
   Spark 方言下报 `No matching function`。`SparkMathAggFunctions` 增加零参数规则，映射到
   `InformationFunction(USER/CURRENT_USER)`，与裸关键字 `visitCurrentLike` 得到同一节点；带参数调用
   仍报错。`session_user()` 不注册：Spark 3.5.2 没有这个函数（实测 `UNRESOLVED_ROUTINE`），
   Spark 方言保持报错，默认方言不变。新增 `SparkInformationFunctionAlignmentTest`（5 条）。
2. **`pmod` 参数族收口**。字符串按 Spark 数值提升转 DOUBLE（`pmod(5,'3')` = `2.0`，非数字字符串 =
   NULL，字符串遇 DECIMAL 也是 DOUBLE）；BOOLEAN/DATE/DATETIME/BINARY 改为分析期报错（对应 Spark 的
   `DATATYPE_MISMATCH`）；只剩 LARGEINT 走原生（Spark 无此类型）。`SparkFunctionAlignmentTest` 新增 2 条。
3. **`concat_ws` 多数组与全空参数**。不再拒绝非两参数的数组形式：每个数组先 `array_remove(..., NULL)` +
   `array_length` 判空，再 `array_join` 成单值；NULL/空/全 NULL 数组贡献空串（不占分隔符槽位），
   空字符串元素保留槽位，NULL 分隔符优先；标量参数原样传给原生 `concat_ws`。实测又发现运行时差异：
   StarRocks 原生 `concat_ws` 在“所有非分隔符参数都为 NULL/空数组”时返回 NULL，Spark 返回 `''`
   （字面量 NULL 在 FE 被折叠，之前的 probe 没暴露）；`concat_ws(sep)` 单独一个参数在 StarRocks 直接报错，
   Spark 返回 `''`。现在改写对所有 `concat_ws` 生效：单参数改写为 `if(sep IS NULL, NULL, '')`，
   多参数把原生调用包一层 `coalesce(..., '')`，根节点仍是 `if(sep IS NULL, NULL, ...)`。
   新增单测 `testConcatWsAllNullArgumentsReturnEmptyString`，差分新增 4 条运行时 probe
   （`concat_ws_all_null_scalar`、`concat_ws_null_array_runtime`、`concat_ws_empty_array_runtime`、`concat_ws_only_sep`）。
4. **`percentile_approx` 记录为 accepted difference，不改代码**。Spark 返回参数类型并截断非整数结果
   （值 `1,2` 上 0.5：Spark `1`，StarRocks `1.5`；DECIMAL 参数 Spark 返回 DECIMAL、StarRocks 返回
   DOUBLE），两者近似 sketch 不同，第三参数（accuracy）在 StarRocks 被忽略。分析期改写无法设置返回
   类型（`ExpressionAnalyzer` 在改写后按解析到的函数重设类型，见 `ExpressionAnalyzer.java:1194-1221`），
   即使套 CAST 也只能对齐类型、对不上值，因此写入文档和 `function_status.csv`（`accept_documented`）。

#### 差分

- 旧 FE（修复前，577 条基线）：9 个值差异 + 3 个 schema 差异，全部对应上面 1-3 项：
  `concat_ws_multi_*` ×5、`env_user_not_null`、`err_pmod_boolean`、`err_pmod_date`、
  `agg_approx_percentile_dec`；schema 为 `schema_pmod_string`、`schema_percentile_approx`、
  `schema_percentile_approx_dec`。
- `percentile_approx` 保留差异并 allowlist：`agg_approx_percentile_dec`、`agg_approx_percentile_truncation`
  （值 1/2 上 0.5）、`schema_percentile_approx`、`schema_percentile_approx_dec`，每项 `LEGACY`/`CORRECTED`
  各一行。`env_session_user_not_null` 因两端都报错改为 `errors` 组的 `err_session_user`（error parity），
  删除原 allowlist 行。
- 部署后结果见本节末的验证记录。

#### 文档

- `docs/en/sql-reference/Spark_sql_dialect.md`：删除 `concat_ws` 多数组的 Unsupported 条目；新增
  `session_user()` 拒绝说明；`pmod` 差异收窄为只剩 LARGEINT；新增 `percentile_approx` 差异。
- `tools/spark-compat/golden/function_status.csv`：`concat_ws`、`pmod`、`user` 的说明更新；
  `percentile_approx` 改为 `accept_documented`。
- `docs/zh`、`docs/ja` 未改（按 docs 规则由人工触发刷新）。

#### 验证

- FE 回归：`Spark*Test,Trino*Test,ParserTest` 617 条 0 失败（fe-core；另 spark-dpp 模块 6 条），含新增
  `SparkInformationFunctionAlignmentTest` 5/5、`SparkFunctionAlignmentTest` 25/25、
  `SparkDateTimeFormatAlignmentTest` 11/11。
- 打包部署：`fe-core-4.1.jar` sha256 `1f2587a1…cffed7c1`，FE 重启后线上实测：
  `user()`/`current_user()` 返回登录身份、`session_user()` 报错；`pmod(5,'3')` = 2（DOUBLE、
  视图类型 `double`），BOOLEAN/DATE/DATETIME/BINARY 报错；`concat_ws` 多数组、单参数、全 NULL/空数组
  运行时都返回 `''`，NULL 分隔符仍为 NULL；`percentile_approx(1,2; 0.5)` = 1.5；`sort_array` 正常。
- 差分重跑（582 条、18 组、两个 policy）：全部 PASS，schema 14 pass / 2 allowlisted / 0 fail。
  allowlist 命中 78 项/policy，其中本轮新增的只有 `agg_approx_percentile_dec`、
  `agg_approx_percentile_truncation`、`schema_percentile_approx`、`schema_percentile_approx_dec`
  （后两项为 schema 检查）和 `env_user_value`；`math`、`strings`、`environment`、`errors` 组的
  pmod/concat_ws/user 修复项全部直接通过。

### 18.9 `percentile_approx` 与 TINYINT/SMALLINT 字符串 cast 对齐（2026-11-11）

#### 决策

- §18.8 把 `percentile_approx` 记为 accepted difference 的原因是 FE 分析期改写无法设置返回类型；本轮改为
  **BE 原生 `spark_percentile_approx`**，1:1 移植 Spark 3.5.2 `QuantileSummaries`，这样返回类型、截断和
  sketch 都对齐，不再是文档差异。
- 输入类型按讨论收口为 Spark 的 Numeric + DATE/DATETIME；`LARGEINT`（Spark 无此类型）与 `DECIMAL256`
  继续走原生 `percentile_approx`（返回 DOUBLE）。
- `percentage` 支持标量与 `ARRAY<DOUBLE>`（数组返回 `ARRAY<参数类型>`）；三参数 accuracy 是真参数，
  相对误差 `1/accuracy`（默认 10000）。
- cast 范围只做**显式** string→TINYINT/SMALLINT：`TRY_CAST` 与分析器隐式转换保持 StarRocks 规则
  （`TRY_CAST('1.5' AS TINYINT)` 实测两端都为 NULL）；非 ANSI 复用宽松 INT 解析器再由外层窄化，
  ANSI 走严格解析 + 目标范围检查。

#### 实现

- BE：`be/src/util/spark_percentile_digest.h`（GK 摘要逐操作移植：head buffer 50000、压缩阈值 10000、
  `compressImmut` 的 `i>=1` 边界与回插最小样本、merge 的 `additionalSelfDelta`/`additionalOtherDelta`
  规则、`targetError` 的 int64 除法、Java `Double.compare` 全序、稳定排序 percentile、未命中返回
  `(last,0,last.value)`）；`be/src/exprs/agg/spark_percentile_approx.h`（状态/序列化/merge/finalize，
  INT 截断、`DECIMAL(double)` 模拟、`toByte/toShort/toInt/toLong/toFloat/toDouble`、DATE/DATETIME 还原）；
  `aggregate_resolver_others.cpp` 注册 11 种输入类型 × {标量, ARRAY} 两种形式。
- BE cast：`spark_string_functions.{h,cpp}` 新增 `string_to_tinyint_ansi`/`string_to_smallint_ansi`
  （严格解析后做目标范围检查并报错）。
- gensrc：`spark_string_to_tinyint_ansi`/`spark_string_to_smallint_ansi`（400052/400053）。
- FE：`SparkFunctionRewriter.rewritePercentileApprox`（LARGEINT/DECIMAL256 留原生；字符串/NULL 子节点
  cast 成 DOUBLE；percentage/accuracy 定型）、`SparkExprBuilder.visitCast` 的窄整型标记与常量折叠、
  `FunctionAnalyzer` 设置 `spark_percentile_approx` 的参数/返回类型、`TypeChecker` 的
  `checkSparkPercentileApprox`（percentage 常量且非 NULL、在 [0,1]、数组可空但元素非 NULL；
  accuracy 常量整数且在 (0, 2147483647]）、`FunctionSet` 注册 4 个重载。

#### 验证

- FE 单测：`SparkPercentileApproxAlignmentTest` 14/14、`SparkFunctionAlignmentTest` 25/25、
  `SparkParserTest` 12/12、`SparkInformationFunctionAlignmentTest` 5/5（合计 56/56）；加宽批次
  `Spark*Test,Trino*Test,ParserTest` 632/632，0 失败。
- BE 单测：`starrocks_test --gtest_filter='*SparkPercentile*:*SparkStringFunctions*'` 20/20
  （`SparkPercentileApproxTest` 14：INT/DECIMAL/DATE 结果类型、默认 accuracy、accuracy=1、INT 截断、
  `ARRAY<DOUBLE>` percentage、空数组、空组、BIGINT>2^53、serialize/merge、
  `convert_to_serialize_format`、digest 边界、Java `Double` 全序；`SparkStringFunctionsTest` 6，
  含 TINYINT/SMALLINT ANSI 目标范围检查）。
- 线上（`SET sql_dialect='spark'`）：`percentile_approx(x,0.5)` 对 1,2 返回 **1**（截断）；
  DECIMAL(10,2) 返回 `1.00`；DATE/TIMESTAMP 保持原类型；`array(0.25,0.5,0.75)` 返回 `[1,2,3]`；
  accuracy=1/10 生效；字符串子节点 cast 成 DOUBLE；空数组 → NULL；NULL 子节点 → NULL；
  `DISTINCT`、分组、`approx_percentile` 别名正常；NULL percentage、accuracy=0、BOOLEAN/BINARY 子节点
  分别报错；LARGEINT/DECIMAL256 仍返回 DOUBLE。
- cast：`cast('1.5' as tinyint)`=1、`cast('128' as tinyint)`=NULL、`cast('  -12.75  ' as tinyint)`=-12、
  `cast('1e3' as tinyint)`=NULL；`spark_ansi_enabled=true` 时常量与列路径分别对分数/越界报错
  （常量在 FE 折叠期报，列值在 BE 运行期报，错误文本为 StarRocks 风格）。
- 评审 I4 补充（2026-11-11 实机，`SET sql_dialect='spark'`）：DECIMAL 越界转 NULL 只有**可空输入**会生效。
  `NOT NULL` 列或十进制常量输入时，BE 走非空快路径跳过 `SparkPercentileApproxNullPred`，`append_result`
  落回 0。修复：把 `spark_percentile_approx` 加入 `ALWAYS_NULLABLE_RESULT_AGG_FUNCS`（`be/src/exec/aggregator.cpp`，
  与 `spark_avg`/`spark_sum` 同一处理）。【实测】`percentile_approx(x,0.5)`，x 为 `DECIMAL(17,0) NOT NULL`
  且值 99999999999999999：修复前 0，修复后 NULL；可空列、常量形式同样为 NULL；`array(0.5,0.9)` 为 `[null,null]`；
  `DECIMAL(38,0)` 同值可容纳，返回 `100000000000000000`。
- 评审 B1 补充（2026-11-11 实机）：只有**一个** Spark DISTINCT 聚合且带 `GROUP BY` 时，CTE 改写后的外层投影
  仍引用原分组键 id，优化器报 `only found column statistics ..., but missing statistic of col`。修复：
  `MultiDistinctByCTERewriter.buildSparkDistinctAggCTEConsume` 显式把原分组键映射到 CTE consume 的输出键
  （多聚合的 join 路径原本在 join 循环里补这个映射，单聚合走不到）。【实测】`select g, sum(distinct cast(g as
  decimal(10,2))) from diff_t group by g` 修复前报统计错误，修复后返回每组的去重和；`group by id % 3` 同样通过。
  新增 `SparkDistinctAggregationTest` 两个用例（单 DISTINCT + GROUP BY、GROUP BY 表达式）。
- 差分（611 条、18 组、两个 policy）：全部 PASS；schema 20 pass / 0 allowlisted / 0 fail；
  `aggregates` 51 pass / 1 allow（只剩与本次无关的 `agg_decimal_div`），`cast` 17 pass / 6 allow
  （均为原有 native 缺口），`errors` 组 17 条双端报错。删除了 allowlist 中 8 条 `percentile_approx`
  条目（值 + schema × 两个 policy），allowlist 从 315 行降到 307 行（含表头）。
- 评审 I7 复核（2026-11-11，真实 Spark 3.5.2 对照）：评审认为“SR 已能解析 `Y/W/w/F`、24 条条目应删除”，
  该结论只对**格式化**成立（`date_format` 矩阵一致）。**解析**方向当时仍返回 NULL：`resolve_civil_fields`
  把“显式日”和 `w/W/F/Y/DDD` 当成冲突，而 Spark 的 `SimpleDateFormat` 先用显式年-月-日定值、其余字段只做
  校验。实测 LEGACY：`to_timestamp('2024-02-29 13:45:56 09','yyyy-MM-dd HH:mm:ss w')` = `2024-02-29 13:45:56`、
  `to_date('2024-02-29 200','yyyy-MM-dd DDD')` = NULL（冲突）、`to_date('2023-12-31','Y-MM-dd')` = `2023-01-01`
  （只有 `Y` 时按月周字段取周首日，忽略月日）。修复（`be/src/exprs/spark_date_functions.cpp`）：有 `y` 且解析到
  日时，以年-月-日为准并逐项校验 `DDD/w/W/F/u`；只有 `Y` 时跳过月日校验。新增 BE 用例
  `explicitDayOfMonthWinsOverWeekAndDayOfYearFields`。修复后 24 个 LEGACY 解析探针全部通过；CORRECTED
  仍不同（Spark 直接拒绝这些字母），按真实差异保留 allowlist 条目并在 `docs/en` 的解析段落写明优先级规则。
- 差分 harness 重跑（638 条、19 组、两个 policy，新增 `distinct` 组与 I2/I3 复核探针）另暴露两条真实差异：
  `dist_double`（`sum/avg(DISTINCT f)`，f 含 `1e308` 与 `DBL_MAX`）在两种 policy 下 SR 得
  `1.7976931348623157e+308`、Spark 溢出为 `Infinity`——这是累加顺序决定的溢出边界，不是 DISTINCT 问题；
  `i2_review_date_year_zero`（`to_date('0000-01-05','yyyy-MM-dd')`）在 CORRECTED 下 Spark 得 `0001-01-05`、
  SR（LEGACY 语义）得 NULL。两者都按真实差异写入 allowlist 并在 `docs/en` 补充说明。
- 差分 harness 收口（2026-11-11，最终一次）：638 条探针、19 组、LEGACY 与 CORRECTED 两个 policy 全部
  **PASS**（`RESULT: PASS`，退出码 0），schema 检查 20 pass / 0 fail；allowlist 292 条数据行。
  LEGACY 侧 `date_parse_matrix` 135 pass / 0 allow / 33 双端报错、`distinct` 10 pass / 1 allow
  （`dist_double`）；CORRECTED 侧 `date_parse_matrix` 42 pass / 97 allow / 29 双端报错、
  `datetime` 47 pass / 10 allow（`i2_review_date_year_zero` 等真实差异）。

### 18.10 第二轮代码评审整改（2026-11-11/12）

评审单 `2026-11-11-spark-alignment-code-review-r2.md`，实现草稿 `2026-11-11-review-r2-drafts/`。BE 改动 15 个文件
（+1043/−64）+ `gensrc/script/functions.py`，FE 改动 26 个文件（+831/−330）；全部未提交。

#### BE 原语（fn_id 400054–400076）

- `spark_pmod`（400054–400062，TINYINT/SMALLINT/INT/BIGINT/FLOAT/DOUBLE/DECIMAL32/64/128）：Java 算术语义，
  `r = a % b`；整数 `MIN % -1` 特判 0；浮点 `fmod`；r<0 时整数/浮点取 `(r + b) % b`，DECIMAL 在 b>0 时取 `r + b`
  （中间值 int256，溢出 NULL）；任一参数 NULL 或 b=0 → NULL。
- `spark_unix_timestamp`（400063–400065，DATETIME/DATE/VARCHAR）与 `spark_from_unixtime`（400066/400067）：
  cctz `lookup().pre`/`convert` 换算，保留 1970 前负 epoch；VARCHAR 形复用两参数默认格式。
- `spark_upper`/`spark_lower`（400068/400069）：无条件走 ICU，不读 `lower_upper_support_utf8`。
- `spark_bool_to_string`（400070）：`true`/`false`。
- `spark_double_to_string`/`spark_float_to_string`（400071/400072，带 `TINYINT digit_mode`）：
  `be/src/util/java_double_to_string.{h,cpp}` 两层结构（位数层 `DigitMode::JDK17` 移植 JDK 17
  `FloatingDecimal`，`SHORTEST` 复用 Ryu 位数输出；格式层共用）。L0 对拍 52 万 double + 40 万 float 与
  Java 17 逐字节一致；SHORTEST 与真 Ryu 一致。
- `spark_decimal_to_{tinyint,smallint,int,bigint}`（400073–400076，DECIMAL128）：向零截断后取低若干位（Spark
  ansi=false 回绕），ANSI 开启时保持 StarRocks cast（NULL）。
- `spark_percentile_approx` 新增第 4 个常量参数 `digit_mode`（FE 解析期固化），DECIMAL 回转改用同一 Java 17
  格式化（N-S6），`percentile_approx(DECIMAL(38,25) 1826743936415.3446…)` 得 `…3447…`、`DECIMAL(20,2)` 得
  `832158770456299520.00`，与 Spark 逐位一致（此前为 `…3445…` / `…299400.00`，两次舍入）。
- 流式预聚合（N-S2）：单值状态改为轻量格式（digest 段长度 −2 + 1 个 double），merge 遇到该格式走 `insert`；
  逐行 merge 与直接 update 的序列化字节相同。

#### FE 改写

- `rewritePmod` 只保留类型规划，两参数各 cast 一次 → `spark_pmod`；DECIMAL 结果类型在
  `DecimalV3FunctionAnalyzer` 计算，两个操作数归一化到 DECIMAL128（与 `spark_ceil` 同一先例）。
- 1 参 `unix_timestamp`/`to_unix_timestamp`、1/2 参 `from_unixtime` → `spark_*`；旧 `%` 翻译路径删除。
- `SPARK_CURRENT_USER` 信息函数：`user()`、`current_user()`、`CURRENT_USER` 关键字折叠为裸用户名。
- `upper/ucase/lower/lcase` → `spark_upper/lower`，常量折叠 `Locale.ROOT`（与 BE ICU 逐字一致，折叠保留）。
- `spark_cast_string_source` marker：BOOLEAN/DOUBLE/FLOAT 转字符串 → `spark_bool_to_string` /
  `spark_double_to_string(…, 0)` / `spark_float_to_string(…, 0)`；`concat`/`concat_ws` 参数级包裹；DOUBLE/FLOAT
  形式禁止 FE 折叠（`digit_mode` 解析期固化，视图持久化）。
- DECIMAL→整数 → `spark_decimal_to_*`（DECIMAL32/64 先加宽到 DECIMAL128）。
- `spark_percentile_approx` 进入 `isSparkDistinctAggregate`，CTE consume 只按第 0 个参数去重、常量参数原样
  带入，并追加第 4 个常量 `digit_mode`；`DISTINCT` 不带 GROUP BY 与带 GROUP BY 均与 Spark 一致。
- N-I6 护栏 `DistinctAggChecker`（`PlanValidator`）：只对 `isDistinct() && isSparkDialect()` 的物理聚合调用
  生效；白名单为 BE 自身去重的 `array_agg`/`group_concat`/`spark_collect_list`/`spark_collect_set`。首版谓词过宽，
  把单 tablet 上合法的单个 `count(DISTINCT)` 也拦下（`select count(distinct g) from diff_t` 报错，此前返回 11）；
  复审后收窄为“既不全是后端去重函数、也不恰好是一个 `count`/`sum`/`array_agg` 调用”才报错——单 tablet 计划里
  的单个 `count/sum` DISTINCT 由 `PlanFragmentBuilder.rewriteAggDistinctFirstStageFunction` 在执行计划构建时
  转成 `multi_distinct_*`。常量 UNION ALL 的 `count(distinct x), sum(distinct x)` 仍被拒绝。
- `rewriteConcatWs` 每个参数只求值一次（N-S3）；`rewriteCeilFloor` 对 LARGEINT 直通（N-S5）。

#### 验证

- BE UT：重建后过滤运行 76/76 PASSED（`SparkPmodTest` 5/5、`SparkDateFunctionsTest` 新增 5 例、
  `JavaDoubleToStringTest` 8/8、`SparkStringFunctionsTest`、`SparkPercentileApproxTest` 等）。
- FE：`mvn -pl fe-core -am package -Dtest='Spark*Test,DistinctAgg*'` → 393/393，0 失败；jar 部署后 FE 重启。
- 实机（Spark 方言，`time_zone='Asia/Shanghai'`）：pmod 随机整数 `min≥0`/`max<7`；`unix_timestamp` 四个值
  `-302472000/-315648000/-28860/-28860`；`from_unixtime(-28860)`=`1969-12-31 23:59:00`；`user()`/`current_user()`
  = `root`（`current_user()='root'` 为 1）；`cast(true as string)`=`true`、`concat('a',true)`=`atrue`、
  `concat_ws(',',true,false)`=`true,false`；`cast(1.0D as string)`=`1.0`、`cast(1.0E23D as string)`=
  `9.999999999999999E22`；DECIMAL→int = `-539222987`；`percentile_approx(DISTINCT g,0.5)`=`2`、
  数组百分比 `[1,2,3]`。
- 差分 harness：**660 探针 / 21 组**（新增 `cast_bool_str`、`cast_num_str` 两组，`distinct` 组加 percentile/
  guard 探针，`datetime` 加 pre-1970、`from_unixtime` 负数与 3 条 DST 探针，`math` 加 2 条 pmod 随机区间，
  `strings` 加 Unicode 大小写与 2 条 split_part，`environment` 用 `env_user_bare`），LEGACY 与 CORRECTED
  两个 policy 全部 **PASS**（`RESULT: PASS`，退出码 0）。allowlist 291 条数据行（LEGACY/sr 58、
  CORRECTED/sr 38、CORRECTED/spark 195）；本轮删除 `cast_d_to_int`×2、`trim_upper`×2、`env_user_value`×2
  过期条目，新增 6 条 DST、2 条 `err_distinct_unrewritten`、2 条 `dt_unix_timestamp_1`（Spark/SR 历史 LMT
  偏移的一秒差）；`dist_double` 不再登记：CTE 去重重写后 SR 的累加顺序会变化，溢出结果在跨运行间不稳定
  （时而 `Inf`、时而下溢到最大有限值），因此探针改为在精确二进制值上比较（含重复值），溢出边界语义保留在
  `docs/en`。
- 本轮新发现并按人定（2026-11-12）**登记为接受项**（不改 BE 去重语义）：`DISTINCT` 对 `DOUBLE` 的
  `+0.0`/`-0.0`——SR 按位精确哈希，把两个零视为不同值，Spark 视为同一值；`count(DISTINCT x)` over
  `(0.0,-0.0,1.0)` 为 3 vs 2，`avg(DISTINCT x)` 分母随之不同（1/3 vs 1/2）。探针 `dist_double_signed_zero`
  （字面量 `-0.0` 会被 FE 折叠，故用 `cast(-1.0 as double) * 0` 生成），两个 policy 各一条 allowlist 行，
  原因写明按位哈希；实机与真实 Spark 3.5.2 两侧值：SR `3 / 1 / 0.3333…`，Spark `2 / 1.0 / 0.5`。
- **D1/D3 收口（2026-11-12，第二轮的最后一个范围外条目）**：两参 `to_timestamp`/`to_date`/`unix_timestamp`
  在 LEGACY 下改用 `SimpleDateFormat` 的 DST 规则——缺口（`1986-05-04 02:30:00`、`1940-06-01 00:30:00`）
  返回 NULL，重叠（`1986-09-14 01:30:00`）取标准 +0800 偏移（`527016600`）；`z`/`Z` 对重叠的墙上时间打印
  `CST`/`+0800`。实现在 `be/src/exprs/spark_date_functions.cpp`：`parse_datetime` 用
  `cctz::time_zone::lookup(civil)`，`SKIPPED` 直接失败（含显式时区名分支），否则用 `post`；`format_datetime`
  的偏移/缩写也取 `lookup(civil).post`。`cast(string as timestamp)` 走 java.time 语义（`ZonedDateTime`，
  重叠取较早偏移、缺口顺延），保持不变；因此该路径上缺口值仍保留原墙上时间（Spark 显示前移一小时后
  的时刻），这一残留写入 `docs/en`。BE 新增用例
  `legacyParsingRejectsGapsAndUsesTheStandardOffsetOnOverlap`（红：6 条缺口断言返回非 NULL、重叠
  `527013000`、格式 `+0900/CDT`；绿：26/26 `SparkDateFunctionsTest` 全过），并同步更正
  `fromUnixtimeNegative` 中 `from_unixtime(527013000)` 的 `Z` 期望为 `+0800`。差分：`datetime` 组 LEGACY
  57 pass / 7 allow / 1 双端报错、CORRECTED 50 / 14 / 1；LEGACY 的 3 条 D1 条目删除，CORRECTED 更新 2 条、
  新增 `dt_dst_fall_back` 与 `dt_dst_fall_back_format` 2 条（`spark` 侧：CORRECTED 缺口前移、重叠取较早
  偏移、格式打早偏移）。全量 harness **662 探针 / 21 组两 policy PASS**，allowlist 292 行
  （LEGACY/sr 56、CORRECTED/sr 39、CORRECTED/spark 197）。
