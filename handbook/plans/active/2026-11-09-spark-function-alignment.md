# Spark 方言函数对齐设计

- Status: active（设计已评审，未施工）
- Last Updated: 2026-11-09
- 分支：`feature/spark-sql-dialect-4.1`（先 4.1，main 暂不做）

## 1. 背景与目标

Spark 方言的目标是让 Spark SQL 在 StarRocks 上"无需修改即可运行，且结果一致"。函数层此前只按设计库的 `func_mapping.csv`
（A/B/C/D/E 五类）做了"有没有结论"，但没有对**所有热点函数**做逐条实测。本设计把这件事收口：

- 用 `/tmp/function_usage.csv`（132 行，131 个函数，2025-12 至 2026-08 的真实调用统计）作为**优先级来源**；
- 用本机 Spark 3.5.2（`/opt/cluster/spark/oss-3.5.2`）与 StarRocks 4.1 的 Spark 方言做**差分实测**；
- 对每个差异给出唯一归宿：改写、显式拒绝、接受并记录（不接受"静默不同"）。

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

约束：**top 20 热点函数不允许"接受并记录"**，必须对齐或显式拒绝（`cast`、`collect_*` 属于此列）。

## 4. 实现层规则（硬规则）

| 差异所在 | 实现层 | 理由 |
|---|---|---|
| 表达式结构、参数形态、类型推导、字符串边界包装 | **FE（Spark 方言作用域内）** | 只影响 `sql_dialect='spark'`，默认方言零变化；FE 升级即生效 |
| 值的表示层（NaN/Infinity、JSON 紧凑文本、字符串→整数的严格语义、DECIMAL 运算） | **BE，且必须按 `sql_dialect` 门控** | FE 无法表达；但全局修改会改变默认方言行为 |
| 底层能力/硬件加速/热点性能 | **C++ 内置函数** | 名字与业务名必须分离，避免内置静默屏蔽 UDF |

**BE 门控的既有基础**：`be/src/runtime/runtime_state.h:557` 已有 `get_sql_dialect()`，`be/src/exprs/time_functions.cpp:2554`
已有 `trino` 分支先例。因此"BE 按方言分支"是既定模式，不是新能力。

**修改 BE 现有函数语义 = 破坏性变更**：`array_agg_if`、`abs`、`sqrt` 等都是公开函数，默认方言用户会受影响；
优先新增函数或按方言门控，而不是直接改语义。

## 5. 覆盖与验收

| 层级 | 内容 | 验收线 |
|---|---|---|
| 第一批 | `/tmp/function_usage.csv` 的 **131 个热点函数** | 100% 有结论（对齐 / 拒绝 / 接受并记录）；**top 20 不允许"接受"** |
| 长期 | `func_mapping.csv` 的 **479 行** | ≥90% 有结论 |
| 非函数条目 | CSV 中 22 个 `kind=udf`（`gl_*`、`ifnull`、`to_json`、`table_changes` 等） | 不判语义（无 Spark 参考实现），只记部署契约（名字不冲突、优先 GLOBAL） |

## 6. 审计方法与证据

1. 静态：131 个函数逐个对照方言的四个适配层（别名 / 解析期改写 / 分析期改写 / 显式拒绝 / 直通内置）。
   结果：43 改写、50 直通、22 UDF、8 拒绝、5 分析期改写、3 别名。
2. 实测：同一批 SQL 在 Spark 3.5.2（local，in-memory catalog，`timeZone=Asia/Shanghai`）与 StarRocks 4.1
   （`SET sql_dialect='spark'`）执行，比较值、NULL、错误；必要时同时跑默认方言，判断差异来自方言层还是引擎。
3. 计数：207 次执行/引擎（6 批，覆盖直通函数与聚合/窗口/生成器）。
4. 结论：**没有一处差异由方言翻译层引入**——同一 SQL 两种方言可执行时结果一致；差异全部来自
   BE 内置语义或方言新覆盖的功能路径。

## 7. 差异处置清单（含实测证据）

| # | 函数 / 场景 | Spark 3.5.2 | StarRocks（spark 方言） | 处置 | 批次 |
|---|---|---|---|---|---|
| 1 | `collect_list(x)` / `collect_set(x)` | `[1,2]`（丢弃 NULL） | `[1,null,2]` / `[2,1,null]` | FE 改写 `array_remove(array_agg(x), NULL)`；distinct 用 `array_agg_distinct`；FILTER 变体用 `array_remove(array_agg_if(x,cond), NULL)` | 1 |
| 2 | `cast('1.5' as int)`（常量） | `1`（向零截断） | `NULL` | 解析期常量折叠为 Spark 语义（`'1.5'→1`、`'1e3'→NULL`、INT 溢出→NULL、BIGINT 溢出→值） | 1 |
| 3 | `cast(str_col as int)`（列数据） | 截断小数串 | `NULL` | 文档化残留；**BE 按方言门控实现 `StringToInt`**（trim、拒绝科学计数法、向零截断、溢出 NULL），需评估混部门控 | 2 |
| 4 | `named_struct(...)['a']` | `1` | 报错 `struct subscript must have integer pos` | FE 支持：struct + 字符串字面量下标走已有 `SubfieldExpr` 路径（`ExpressionAnalyzer.java:658-660` + per-node 标记）；`expr.field` 本来已可用 | 1 |
| 5 | `substring_index(s,d,0)` / 空分隔符 | `''` | `NULL` | FE 包装 `if(d = '' or n = 0, '', substring_index(s,d,n))` | 1 |
| 6 | `locate('', haystack, pos>=1)` | `1` | `pos` 或 `0` | FE 包装 `if(sub = '' and pos >= 1, 1, locate(...))` | 1 |
| 7 | `lag/lead` offset `0` / 负数 | 允许（0=当前行，负=反向） | 分析报错（要求常量正数） | FE 在 offset 为字面量时改写：0→当前行，负→反向函数 | 1 |
| 8 | `if(1,'a','b')` / `if('true',...)` | 分析报错（要求 BOOLEAN） | 隐式转换后执行 | Spark 方言下显式拒绝，消息说明需要 BOOLEAN | 1 |
| 9 | `nullif('1',1.0)` | `NULL`（统一为 DOUBLE） | `'1'`（统一为 STRING） | FE 类型感知改写：两侧统一到公共数值类型；无法确定时拒绝 | 1 |
| 10 | `named_struct('a',1,'a',2)` | 接受，保留第一个 | 报错重复字段 | FE 解析期去重（保留第一个） | 1 |
| 11 | `avg(DECIMAL)` | `p,s+4`（`1.333333`） | `s+6`（`1.33333333`） | FE 在 Spark 方言下按 Spark 规则推导 scale（默认方言不变） | 1 |
| 12 | `explode(array())` / `explode(array(NULL))` | 0 行 / 1 行 NULL | 内部错误 `can't find table function unnest backend` | **bug 修复**（FE 补确定数组类型或走 `posexplode` 两参路径），非语义决策 | 1 |
| 13 | `sqrt(-1)` / `asin(2)` / `pow` 非法域 | `NaN` / `Infinity` | `NULL` | 接受并记录（调用量 472/472/944）；BE 门控修复列为可选项 | 1 记录 / 2 可选 |
| 14 | `json_tuple` 嵌套对象/数组 | 原始紧凑文本 `{"b":1}` | 重新序列化 `{"b": 1}` | 接受并记录（1,139 次）；若业务用字符串比较 JSON，升为 Batch 2 必做 | 1 记录 / 2 可选 |
| 15 | `abs(INT_MIN)` / `abs(BIGINT_MIN)` | 溢出回绕（负数） | 返回真实绝对值（BIGINT/LARGEINT） | 接受并记录（极值输入）；常量可 FE 折叠 | 1 记录 |
| 16 | DECIMAL 算术（`sum`、算术、溢出） | Spark 精度/溢出规则 | StarRocks 规则 | **明确排除**，维持原设计"接受并文档化" | — |
| 17 | `months_between` | `1.0`（31 天月规则） | 显式拒绝 | 保持拒绝（需要 BE 新函数） | — |
| 18 | `version()` | Spark 版本 | `8.0.33` | 已记录的接受差异 | — |
| 19 | `regexp_*` 非常量 pattern | Java 正则 | RE2 | 已记录限制（常量 pattern 编译期检查，非常量放行） | — |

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

**验收**：`run_alignment.py` 对 top 20 输出零差异（或零"未预期差异"）；131 全部有状态；默认方言回归为零。

## 9. 分批与 PR

| 批次 | 内容 | 交付 |
|---|---|---|
| **Batch 1（FE-only）** | 第 7 节 #1–#12 的改写/拒绝/bug 修复 + #13–#15 的文档记录 | PR① `[BugFix]/[Feature]` 修复与改写 + 单测；PR② `[Tool]` 差分套件 + 本文档 |
| **Batch 2（BE，方言门控）** | #3 列数据 cast、#13 NaN/Infinity、#14 json_tuple 紧凑文本（按需）、#15 abs 极值（按需） | 单独立项；每项必须有默认方言回归 + 混部门控评估 |

PR① 在 4.1 分支上独立可回滚；main 暂不做，之后按同一套适配器代码 cherry-pick。

## 10. 风险与未决

1. **`json_tuple` 嵌套 JSON 的字符串比较**：若业务方对 JSON 文本做等值比较，Batch 1 的"记录"不够，需要把 Batch 2 的紧凑 JSON 提前。
2. **`cast` 列数据**：Batch 1 之后仍存在残留差异（Spark 截断、SR NULL），必须在文档中醒目提示；Batch 2 之前不要对外宣称"cast 已完全对齐"。
3. **BE 混部门控**：Batch 2 的方言门控行为依赖 BE 版本；旧 BE 没有该行为时，同一 SQL 在不同 BE 上结果不同，需要版本门控或要求全量升级。
4. **FE 改写带来的性能代价**：`collect_*` 的 `array_remove` 多一次数组遍历；`substring_index`/`locate` 包装多一两次比较。均在高频路径上，需在 Batch 1 的验收里做一次基准确认。
5. **`avg` scale 的 spark-only 推导**：会改变 Spark 会话里的 DECIMAL 结果类型，属于有意的对齐；需在文档中说明。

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
