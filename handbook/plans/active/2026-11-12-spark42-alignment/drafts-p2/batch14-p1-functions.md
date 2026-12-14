# 第 14 批施工说明:Spark 方言对齐 P1 函数(get、now、percentile_cont)

需求负责人 2026-12-14 写。基线是 HEAD `34f4543a22b`(第 13 批的四个提交之后),集群当前部署 l1fix4。构建名用 `m1fix`。

## 0 已定事项

- 人原话:"开始做 P1 , 做get/now/percentile_cont";业务实际写法是
  `PERCENTILE_CONT(0.2) WITHIN GROUP (ORDER BY visit_cnt) AS week_visit_cnt_p20`。人问"直接在BE上对齐是否更直接",
  需求负责人核对后答:语句在解析阶段就被拒,BE 改不到;原生 `percentile_cont` 的数值已与 Spark 一致(见第 1 节)。
  人定:"按这个方案写，先派审计"。即:
  - **只改 FE**,不新增 BE 函数,不改 BE;
  - `WITHIN GROUP` 带 `OVER` 的窗口写法本批报清楚的错误(不实现);
  - `percentile_disc` 本来打算顺带做，但实测离散取值规则与 SR 原生不同(第 1 节 D8),本批**不做**,`WITHIN GROUP`
    形式报清楚的错误。
- 期望值以本机 Spark 3.5.2 / 4.2.0 实测为准(LEGACY、ansi=false、Asia/Shanghai):探针
  `tools/spark-compat/diff/probes/p1_functions.sql`,输出 `../research/evidence-p1fn/spark-{3.5.2,4.2.0}-LEGACY.txt`;
  l1fix4 上 SR 的现状 `../research/evidence-p1fn/sr-l1fix4-{3.5,4.2}.txt`。差异汇总见 `discussion-b14-p1.md`。

## 1 实测结论

已对齐，不改:`get` 的 0 基取值、越界与负下标返回 NULL、NULL、嵌套、TINYINT/SMALLINT/BIGINT/列下标、结果类型;
`now()`/`current_timestamp()` 的类型、相等、语句内常量、时间运算。

原生 `percentile_cont(x, p)`(集群上实测，与 Spark `WITHIN GROUP` 结果逐项相同):p=0.5/0.25 得 6/3,p=0.75 得 9(等于
`ORDER BY g DESC` 的 0.25),p=0/1 得 0/10,DECIMAL 列 0.9999,按 `id % 3` 分组 7/6/5.5,`CASE WHEN` 形式的 FILTER 得 6。

| # | 探针 | Spark | SR 现状 | 本批 |
|---|---|---|---|---|
| G1 | `get(arr, '1')` | 3.5 报 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`(要求 INTEGRAL);4.2 转 INT,得 20 | 两版报原生 `array subscript must have type integer` | 对齐 |
| G2 | `get(map('a',1),'a')` | 两版报错,文案不同 | 返回 1 | 对齐 |
| N1 | `typeof(localtimestamp())` | `timestamp_ntz` | `timestamp` | 已知差异(SR 无 NTZ),写文档、进 allowlist |
| N2 | `now(1)`、`current_timestamp(1)`、`localtimestamp(1)` | `WRONG_NUM_ARGS`(探针 `p1_now_args*`、`p1_localtimestamp_args`) | 透传原生，返回值 | 对齐 |
| P1 | `percentile_cont(p) WITHIN GROUP (ORDER BY x)` | 结果 DOUBLE、线性插值;`DESC` 等于 `1-p`;NULLS FIRST/LAST 不影响;`FILTER` 生效 | 语法不支持 | **实现** |
| P2 | 带 `OVER` | 支持(帧固定为整个分区) | 不支持 | 报清楚的错误 |
| P3 | x 为 DATE/TIMESTAMP(及其他非数值，ANSI 区间类型 SR 没有) | `UNEXPECTED_INPUT_TYPE`,要求 NUMERIC 或区间 | — | 对齐 |
| P4 | x 为 STRING(LEGACY) | 隐式转 DOUBLE(`p1_pc_bad_type` 得 0.0) | — | 对齐(转 DOUBLE) |
| P5 | p 越界 `1.5`;p 非常量 `id/100` | `VALUE_OUT_OF_RANGE`;`NON_FOLDABLE_INPUT` | — | 对齐 |
| P6 | `ORDER BY g, id` | 3.5 语法错误;4.2 `INVALID_WITHIN_GROUP_EXPRESSION.WRONG_NUM_ORDERINGS` | 两版语法错误 | 3.5 已一致;4.2 已知差异进 allowlist(语法只收一个排序项) |
| P7 | 函数形式 `percentile_cont(g, 0.5)`、`percentile_disc(g, 0.5)` | 3.5 `UNRESOLVED_ROUTINE`;4.2 `WRONG_NUM_ARGS` | 3.5 透传原生、返回 6;4.2 报 "Spark 4.2 function is not supported yet" | 对齐(两版) |
| D8 | `percentile_disc(p) WITHIN GROUP` | 结果 DOUBLE;`values (1),(2),(3),(4)` 上 p=0.5 得 **2** | 语法不支持;原生 `percentile_disc(x, 0.5)` 在同一数据上得 **3** | 报清楚的错误 |

## 2 要求

### 2.1 percentile_cont WITHIN GROUP

- 语法节点:`SparkSqlBaseParser.g4` 的 `#percentile`(第 1000 行左右,`name=(PERCENTILE_CONT | PERCENTILE_DISC)`),
  现在没有 visitor,落到默认处理报 "syntax is not supported yet"。在 Spark 的表达式构建器(`SparkExprBuilder` 一侧)加
  `visitPercentile`。
- `PERCENTILE_CONT`:
  - 解析期只记下 x、p、是否 DESC,产出一个带 Spark 标记的调用(参照第 13 批 `sparkFn` 的做法),类型检查放到分析期
    `SparkFunctionRewriter`:那时才知道 x 的类型和 p 是否常量。
  - 分析期改写成原生 `percentile_cont(CAST(x AS DOUBLE), p')`,`p'` 是 DOUBLE 常量:ASC 为 p,DESC 为 1 - p。
    视图里要能原样回读(第 13 批 N9 的教训：字面量带上显式 CAST,见 `storedTypedCastTo`)。
  - x 的类型:数值(含 DECIMAL、LARGEINT)转 DOUBLE;STRING 转 DOUBLE(与 Spark LEGACY 相同;ANSI 下 Spark 的行为
    由审计代理用 4.2 ansi 探针核对，没有实测就写进风险);DATE、DATETIME、BOOLEAN、复杂类型报
    `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] ... requires the ("NUMERIC" or "INTERVAL DAY TO SECOND" or "INTERVAL YEAR TO MONTH") type ...`,
    3.5/4.2 文案按证据文件("Parameter 1" / "The first parameter",4.2 带 SQLSTATE 的部分按项目惯例处理)。
  - p:必须是可折叠的常量，否则 `NON_FOLDABLE_INPUT`;不在 [0, 1] 报 `VALUE_OUT_OF_RANGE`(文案按证据,含 `1.5D`)。
  - `NULLS FIRST/LAST` 忽略(Spark 结果不受影响)。
  - `FILTER (WHERE ...)`:沿用 `SparkExprBuilder.visitFunctionCall` 里聚合 FILTER 的做法(把 x 包成 `CASE WHEN cond THEN x END`)。
  - `OVER (...)`:报错，文案写清楚"percentile_cont ... WITHIN GROUP with OVER is not supported in the Spark dialect"。
- `PERCENTILE_DISC ... WITHIN GROUP`:报错，文案写清楚不支持(原因：离散取值规则与原生 `percentile_disc` 不同)。
- 结果类型 DOUBLE,`typeof` 得 `double`。

### 2.2 函数形式的 percentile_cont / percentile_disc

- 用户直接写 `percentile_cont(g, 0.5)`、`percentile_disc(g, 0.5)`:3.5 报 `[UNRESOLVED_ROUTINE] Cannot resolve function ...`,
  4.2 报 `[WRONG_NUM_ARGS.WITHOUT_SUGGESTION] The ... requires 1 parameters but the actual number is 2...`(文案按证据)。
- 注意：已有的 `percentile(x, p)`、`median(x)` 在解析期改写成原生 `percentile_cont`(`SparkMathAggFunctions.java` 第 235–241 行),
  本批的拦截只能作用于用户写的名字，不能拦掉这些改写产物;用测试证明 `percentile`/`median` 不受影响。
- `Spark42NewFunctions` 名单里的 `percentile_cont`/`percentile_disc`:4.2 下改为本批的处理，不再报 "Spark 4.2 function is not supported yet"。

### 2.3 get

- G1:下标是字符串时,3.5 报 Spark 的 `UNEXPECTED_INPUT_TYPE`(要求 INTEGRAL,文案按证据),4.2 转成 INT 后取值。
- G2:第一个参数不是数组(map 等)时，两版各报 Spark 的错误(文案按证据)。
- 现有实现是解析期直接生成 `CollectionElementExpr`(`SparkCollectionFunctions.java` 第 205 行),拿不到类型。审计代理决定
  在哪里检查(分析期钩子或改成带标记的调用再在 `SparkFunctionRewriter` 改写),要求不改变已对齐的行为和计划形状
  (下标表达式的子字段裁剪等)。

### 2.4 now

- N2:`now`、`current_timestamp`、`localtimestamp` 带参数时报 `WRONG_NUM_ARGS`(文案按证据,3.5/4.2 各自),不再透传原生。
- N1 写进 docs/en 已知差异。

### 2.5 公共

- 所有报错按 3.5/4.2 分别对齐证据文件里的错误类与文案;项目里 4.2 文案带不带 SQLSTATE、末尾 `; line 1 pos 7` 等的
  处理沿用往批惯例(参照第 13 批 format_number 的报错)。
- 只在 Spark 方言生效;原生方言的 `percentile_cont`、`now(1)`、数组下标行为不变。
- 文档:docs/en `Spark_sql_dialect.md` 增加 `percentile_cont ... WITHIN GROUP`,写明窗口与 `percentile_disc` 不支持、
  `localtimestamp` 的类型差异。zh/ja 不在本批。
- `tools/spark-compat/golden/function_status.csv`:`get`、`now`、`percentile_cont` 三行改为 aligned 并写明证据。
  **该文件是 CRLF 行尾，保持 CRLF**(第 13 批曾被工具改成 LF)。

## 3 测试(先写，撤改后必须变红)

- **FE 单测** `SparkP1FunctionsTest`(3.5 与 4.2 各跑一遍):`WITHIN GROUP` 的改写(ASC/DESC、FILTER、各输入类型的 CAST、
  结果 DOUBLE)、各类报错、函数形式报错且 `percentile`/`median` 不受影响、视图存储后回读类型不变、`get` 的 G1/G2、
  `now` 的 N2、原生方言不受影响。
- **test/sql `test_spark_b14_p1_functions`**:期望值取自证据文件;含 `diff_t` 风格的表列输入、分组、FILTER、视图。
- **harness**:部署后对集群跑 `p1_functions` 组，3.5 与 4.2 各一次。只允许进 allowlist 并写理由的差异:N1、P2(窗口报错)、
  P6(4.2)、D8(percentile_disc 报错),以及 DOUBLE 列的 `-0.0` 若 SR 显示为 `0`(探针 `p1_pc_double`;若出现，审计
  代理先判断能否在改写里修，修不了再进 allowlist 并写理由)。
- **撤改脚本**:新增 `plan-audit/toggle-fixes-m.py`(M1 percentile_cont WITHIN GROUP、M2 函数形式拦截、M3 get、M4 now),
  `cycle.sh` 的 `PREFIXES` 与 `revert` 支持 m。

## 4 分工与顺序

1. **审计代理**:写代码、测试、文档、toggle 与 cycle 扩展、allowlist 条目(两侧观察值取证据文件;SR 侧只能部署后取的，
   列为实施者在 harness 后补的待办),交付 `audit-b14.md`,最后一节是实施者清单。不编译，不提交。
2. **实施者**(按 `audit-b14.md` 清单):sync → `fe-ut` 本批与受影响的现有类 → `revert` M1–M4 → wide → checkstyle →
   `build m1fix` → 写"待部署确认 m1fix",等放行 → deploy → test/sql 本批 + b13、b9 回归 → harness `p1_functions` 两版
   加 `aggregates`、`datetime`、`complex` 回归组 → 停在拆分提交之前。BE 没改，跳过 be-ut。
3. **需求负责人**:审查，在集群上抽测，放行后实施者拆分提交(FE、工具与 test/sql、文档、审计材料),不 push。
