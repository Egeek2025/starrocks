# 第 27 批审计：子句参数盘点、Spark 自带测试的回放与语法覆盖度

审计代理 2026-12-17 写。施工说明 `batch27-clause-params-coverage.md`。树 `sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,
基线 HEAD `72586ed8d89`。没有编译，没有提交，没有碰 hpdev,没有 push;根目录未跟踪的 `BE/`、`partitioned_db/` 未动。

证据来源:
- 集群 200.100.152.126:9030(部署的是带第 26 批 Y1 的版本:`select 1 limit -1` 已报 IS_NEGATIVE)。只在临时库 `b27tmp` 和回放工具的
  `sqltest_replay_<文件>` 库里建表;回放工具每个文件结束都 `drop database ... force`,`b27tmp` 用完已删,
  `show databases like 'b27%'`、`like 'sqltest%'` 均为空。
- 本机 Spark 3.5.2(JDK 17)与 4.2.0(JDK 21)`spark-sql --master local[2] -S -f`,加
  `--conf spark.driver.host=127.0.0.1 --conf spark.driver.bindAddress=127.0.0.1`、`timeout 600`,两版串行;数据是本地 parquet 表。
  3.5 跑 `ansi=false`,4.2 跑 `ansi=true`(与 SR 的 s35、s42a 两种会话对应)。没有用 run.py。
- Spark 源码:3.5.2 `onedata-worktrees/spark-src-3.5.2`;4.2.0 `spark-oss-base` 的 tag `v4.2.0`(`git archive` 到会话 scratchpad)。
- 探针脚本与原始输出在会话 scratchpad(`b27/p1.sql`…`p6.sql`、`sr_*.txt`、`sp_*.txt`、`rp/*.jsonl`),不入库。
- 标 **[实测]** 是跑出来的,**[代码]** 是读代码,**未实测** 是依赖本批新代码、本机测不了的期望(FE 单测全部未实测，见第 4 节)。

## 0 结论摘要

1. 子句参数共盘点 24 处(第 1.1 节)。与 Spark 不一致的 19 类，其中**静默错值 4 类**、**应报错却执行 9 类**、报错类不同或 Spark
   执行而方言报错若干。本批在 Spark 方言里修了 7 项(Z1–Z7,第 1.5 节),原生代码未改;其余列为已知差异或需人定(第 1.6、6 节)。
2. Spark 自带 SQLQueryTestSuite:3.5.2 有 263 个黄金文件、12 460 条语句(非 ANSI 241 个/11 180 条，ANSI 22 个/1 280 条);4.2.0 有
   349 个、19 284 条(ANSI 328 个/17 761 条，非 ANSI 21 个/1 523 条)。做了回放工具 `tools/spark-compat/sqltest/replay.py`,选 48 个与方言
   范围相关的文件(3.5:2 079 条;4.2:2 554 条)回放:**3.5 一致 1 035 条(发出语句的 51.0%),4.2 ANSI 一致 1 198 条(48.2%)**。
   回放直接抓到了本批的 TABLESAMPLE(-1 ROWS)、ROWS 帧 BIGINT 偏移，另有 11 类新的真实缺陷(第 2.5 节)。
3. 语法覆盖度(只解析):Spark 方言语法 188 条规则、172 个带标签分支。全部输入合计到达 166 条规则(88.3%)、153 个分支(89.0%);
   **只算我们自己的测试(FE 单测 + test/sql + harness 探针),到达 144 条规则、116 个分支**:44 条规则、56 个分支没有任何自有测试走到，
   其中 22 条规则、37 个分支只有 Spark 自带测试走到(第 2.4 节)。

4. **追加(2026-12-17 人定，第 7 节)**:Z8 GROUPING SETS/ROLLUP/CUBE 的位置、Z9 DECIMAL(p > 38) 报错、Z10 DISTRIBUTE BY 与子查询
   SORT BY/CLUSTER BY 的列检查、Z11 重分区提示参数检查、Z12 窗口函数须有 ORDER BY、Z13 语义 SET 键只接受默认值;文档 en/zh 已写。
   原生代码只在 `QueryAnalyzer` 加一行钩子(第 7.3 节)。第 1.4、1.6、2.5 节里标"未修""需人定"的这几项以第 7 节为准。

## 1 第 1 部分：子句参数

### 1.1 静态盘点(以 `SparkSqlBaseParser.g4` 为准)

| # | 语法位置 | 方言读取方式 | 方言检查(现状) | Spark 检查位置 |
|---|---|---|---|---|
| C1 | `LIMIT n` / `OFFSET n`(queryOrganization) | `limitLikeValue`(第 26 批) | INT、非负、和 ≤ INT_MAX;非字面量 not supported | CheckAnalysis.checkLimitLikeClause、SUM_OF_LIMIT_AND_OFFSET |
| C2 | `TABLESAMPLE (n ROWS)`(sampleByRows) | `constantLong` | **无**(-1 即"不限") | AstBuilder 生成 `Limit`,同 C1 |
| C3 | `TABLESAMPLE (x PERCENT)` / `BUCKET x OUT OF y` / `(bytes)` / `REPEATABLE(seed)` | — | not supported(seed 在 ROWS 下忽略) | AstBuilder.withSample |
| C4 | `ORDER BY` / `SORT BY` / `CLUSTER BY` 的整数字面量(位置) | 原生分析器 `instanceof IntLiteral` | **任何整数类型都当位置** | SubstituteUnresolvedOrdinals 只认 IntegerLiteral(INT) |
| C5 | `GROUP BY` 的整数字面量 | 同上(SelectAnalyzer 第 622 行) | **同上** | 同上;GROUP_BY_POS_OUT_OF_RANGE / _AGGREGATE |
| C6 | `GROUPING SETS / ROLLUP / CUBE` 里的整数字面量 | 原样交原生 | **不当位置(常量)** | Spark 当位置 |
| C7 | 窗口帧 `ROWS/RANGE ... n PRECEDING/FOLLOWING`(frameBound) | `expr()` 交原生 AnalyticAnalyzer | 原生规则:ROWS 须正整数常量,RANGE 只支持 UNBOUNDED/CURRENT ROW | SpecifiedWindowFrame.checkInputDataTypes(ROWS 须 INT)、WindowFrameCoercion |
| C8 | 窗口函数必须有 ORDER BY(row_number、lead/lag 等) | 原生 | **不检查** | WINDOW_FUNCTION_FRAME_NOT_ORDERED(_LEGACY_ERROR_TEMP_1037) |
| C9 | `DISTRIBUTE BY e`、子查询里的 `SORT BY e`/`CLUSTER BY e` | 丢弃，不建表达式 | **不分析(列不存在也执行)** | 分析期 UNRESOLVED_COLUMN |
| C10 | 提示 `REPARTITION(n, cols)`、`COALESCE(n)`、`REBALANCE`、`REPARTITION_BY_RANGE` | 忽略 | **不检查** | ResolveHints:n > 0、参数是整数或列 |
| C11 | `CLUSTERED BY ... INTO n BUCKETS`(bucketSpec) | `Integer.parseInt` | **无**(0 当自动分桶) | BucketSpec:0 < n ≤ bucketing.maxBuckets(100000) |
| C12 | `SORTED BY`、`SKEWED BY ... ON (常量)` | not supported / 无对应 | — | — |
| C13 | 类型参数 `DECIMAL(p,s)` | `Integer.parseInt` + `createUnifiedDecimalType` | **p > 38 照常(DECIMAL256)**;p = 0 被放宽成 1;s > p 原生报错 | DecimalType:p ≤ 38、s ≤ p |
| C14 | 类型参数 `CHAR(n)`/`VARCHAR(n)`(CAST 里) | `createCharType(n)` | **按 n 截断**;CHAR(0) 得空串 | AstBuilder.visitCast 把 CHAR/VARCHAR 换成 STRING |
| C15 | 类型参数 `CHAR(n)`/`VARCHAR(n)`(DDL) | 同上 | CHAR > 255 原生报错;VARCHAR(0) 照建 | 3.5/4.2 Hive 目录:CHAR 1–255、VARCHAR 1–65535 |
| C16 | 多单位 `INTERVAL n unit ...` | `intervalNumber` + `intervalPart`(INT 范围) | 越界、小数 not supported | IntervalUtils(报错) |
| C17 | `INTERVAL 'x' a TO b` 的各字段 | 正则 `\d+` | **非首字段不检查范围**(月 13、时 25 照算) | toYMInterval / castDayTimeStringToInterval:月 0–11,时 0–23,分秒 0–59 |
| C18 | `VERSION AS OF n` / `TIMESTAMP AS OF e`(temporalClause) | `SparkTemporalClause` | 超 BIGINT、非常量 not supported | 目录各自检查 |
| C19 | `SET key = value` | `SparkConfMapper` | 映射的键校验取值;**被吸收或忽略的键不校验**(shuffle.partitions=-1、autoBroadcastJoinThreshold=abc 照收) | SQLConf.checkValue(INVALID_CONF_VALUE) |
| C20 | `SET TIME ZONE 'x' / INTERVAL ...` | `time_zone` 变量 | 原生校验时区;INTERVAL 形式 not supported | 同 C19 |
| C21 | `CACHE [LAZY] TABLE t OPTIONS(...)`、`UNCACHE TABLE t` | 空操作 | **表不存在、storageLevel 非法都照常** | TABLE_OR_VIEW_NOT_FOUND、Invalid StorageLevel |
| C22 | `ANALYZE TABLE ... [FOR COLUMNS]` | 原生分析 | 列/表不存在报错 | COLUMN_NOT_FOUND 等 |
| C23 | DDL 属性 `TBLPROPERTIES`/`OPTIONS`/`DBPROPERTIES` | 原样交原生属性 | 原生属性规则 | Spark 不检查大多数键 |
| C24 | `PIVOT ... IN (常量)`、`VALUES`、`PARTITION (p = 常量)` | 交原生分析与类型转换 | 原生 | 分析期 |

函数参数里的常量(nth_value 的 n、lag 的偏移、percentile 的 p 等)属第 17 批盘点范围，不在本表。

### 1.2 读取常量的公共方法与调用点 [代码]

| 方法 | 调用点 | 结论 |
|---|---|---|
| `SparkRelationBuilder#constantLong` | 只有 `sampleLimit`(C2) | Z1 后删除，改调 `limitLikeValue` |
| `SparkRelationBuilder#limitLikeValue` | `buildLimit` 两处、`sampleLimit`(Z1) | 已覆盖 |
| `Integer.parseInt(INTEGER_VALUE)` | `SparkStatementBuilder#distribution`(C11)、`SparkExprBuilder#toType`(C13–C15)、`SparkOutputNaming` 第 946 行(只用于列名) | C11 由 Z7 检查;超过 int 的文本两边都是 `NumberFormatException: For input string`,文本相同 |
| `Long.parseLong` | `SparkExprBuilder#unitToUnitParts`(C17)、`SparkOutputNaming` 第 834 行(列名) | C17 由 Z4 检查 |
| `BigInteger`(INTEGER_VALUE) | `SparkTemporalClause#versionValue`(C18) | 已有范围检查 |
| `IntLiteral#getLongValue` | `SparkDialectHooks` 第 441 行(下标)、`SparkRaisingFunctions`、`function/*`(函数内部常量) | 函数与下标的语义，第 17、22 批已盘点 |

### 1.3 实测(两种 Spark 方言 × Spark 两版)

表 t:5 行(id 1–5,d 1.5/2.5/NULL/4.5/5.5,s 'a','b','c',NULL,'e')。SR 列是集群现状，s35 与 s42a 相同处只写一次;Spark 列 3.5(非 ANSI)与
4.2(ANSI)相同处只写一次 [实测]。

| # | 语句 | Spark | SR 现状 | 分级 |
|---|---|---|---|---|
| TS1 | `count(*) from t tablesample(-1 rows)` | INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE | **5** | 静默错值 → Z1 |
| TS3/TS4/TS10 | `tablesample(2147483648 / 1L / 3S rows)` | IS DATA_TYPE "BIGINT"/"BIGINT"/"SMALLINT" | 5 / 1 / 3 | 应报错却执行 → Z1 |
| TS5/TS7 | `tablesample(null rows)`、`(1.5 rows)` | DATA_TYPE "VOID"/"DECIMAL(2,1)" | not supported | 报错类不同(已知) |
| TS6 | `tablesample(1 + 1 rows)` | 2 | not supported | Spark 执行、方言报错(同第 26 批 OFFSET 2 + 3) |
| ORD4 | `select id, s from t order by 1L, id desc` | 5 4 3 2 1(1L 是常量) | **1 2 3 4 5**(1L 当位置) | 静默错值 → Z2 |
| ORD5 | `order by 2147483648` | 执行(常量) | ORDER BY position 2147483648 is not in select list | Spark 执行、方言报错 → Z2 |
| GRP3/GRP6 | `count(*) from t group by 1L` / `1Y` | 5 | GROUP BY clause cannot contain aggregations | 同上 → Z2 |
| ORD1–3、GRP1/2/4 | `order by 0/-1/2`、`group by 0/2/-1` | ORDER_BY_POS_OUT_OF_RANGE 等 | ORDER BY position ... | 报错类不同(已知) |
| WF3/WF11 | `rows between 2147483648 preceding` / `1L preceding` | SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE "BIGINT" | 执行 | 应报错却执行 → Z3 |
| WF1/WF12 | `rows between -1 preceding and current row` / `current row and -1 following` | 全 NULL(空帧) | For ROWS window ... constant positive integer | Spark 执行、方言报错 |
| WF14 | `rows between 0 preceding and 0 following` | 1 2 3 4 5 | 同上 | Spark 执行、方言报错 |
| WF8 | `rows between 1 + 1 preceding` | 1 3 6 9 12 | Couldn't evaluate PRECEDING/FOLLOWING expression | Spark 执行、方言报错 |
| WF5/WF13 | `range between -1 preceding` / `1.5 preceding` | 执行 | RANGE is only supported with ... UNBOUNDED | 原生 RANGE 能力缺口(已知) |
| WF2/WF4/WF6/WF7/WF9/WF10 | 上界小于下界、1.5/NULL/列偏移、字符串排序键、无 ORDER BY 的 RANGE | 各种 DATATYPE_MISMATCH | 原生报错 | 报错类不同(已知) |
| HN1/HN2/HN7 | `/*+ REPARTITION(-1) */`、`COALESCE(0)`、`REBALANCE(-1)` | requirement failed: Number of partitions (-1) must be positive | 执行 | 应报错却执行(C10,未修) |
| HN3/HN4/HN6 | `REPARTITION(1.5)`、`REPARTITION(nosuch)`、`REPARTITION_BY_RANGE(3, nosuch)` | 参数错 / UNRESOLVED_COLUMN | 执行 | 应报错却执行(C10,未修) |
| DB1–DB4 | `distribute by nosuch`、子查询 `sort by nosuch`、`cluster by nosuch` | UNRESOLVED_COLUMN | 执行 | 应报错却执行(C9,未修) |
| TY1 | `cast(1 as decimal(39,0))` | DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION | 1,typeof decimal(39,0) | 应报错却执行(C13,需人定) |
| TY3 | `cast(1 as decimal(0,0))` | 3.5 NULL;4.2 NUMERIC_VALUE_OUT_OF_RANGE | 1(放宽成 decimal(1,0)) | 静默错值 → Z6 |
| CH1/CH5 | `cast('abcdef' as char(3))`、`length(cast('abcdef' as char(0)))` | abcdef、6 | **abc、0** | 静默错值 → Z5 |
| IV3 | `date'2024-01-01' + interval '1-13' year to month` | 3.5 Error parsing interval year-month string: requirement failed: month 13 outside range [0, 11];4.2 INVALID_INTERVAL_FORMAT.INTERVAL_PARSING | 2026-02-01 | 应报错却执行 → Z4 |
| IV4/IV5/IV7 | `'1 25:00:00' day to second`、`'25:61' hour to minute`、`'10:70' minute to second` | requirement failed: hour 25 / minute 61 / second 70 outside range | 照算 | 应报错却执行 → Z4 |
| IV1/IV2/IV8/IV10 | 超 INT、小数单位 | INVALID_INTERVAL_FORMAT.* | not supported | 报错类不同(已知) |
| BK1/BK2 | `clustered by (a) into 0 / 100001 buckets` | 3.5 无类名;4.2 INVALID_BUCKET_COUNT | **建表成功**(0 成了自动分桶) | 应报错却执行 → Z7 |
| BK3 | `into 2147483648 buckets` | NumberFormatException: For input string | 同文本 | 一致 |
| DT1 | `create table ... (a decimal(39,0))` | DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION | 建成 decimal(39,0) | 应报错却执行(C13,需人定) |
| DT2/DT3 | `char(0)`、`varchar(0)` 列 | Hive 目录报长度越界 | 建表成功 | 应报错却执行(C15,低) |
| CT1/CT4 | `cache table nosuch_tbl`、`uncache table nosuch_tbl` | TABLE_OR_VIEW_NOT_FOUND | 空操作成功 | 应报错却执行(C21,低) |
| CT2 | `cache table t options('storageLevel' 'NO_SUCH_LEVEL')` | Invalid StorageLevel | 成功 | 应报错却执行(C21,低) |
| ST4/ST7/ST10 | `set spark.sql.shuffle.partitions=-1`、`autoBroadcastJoinThreshold=abc`、`storeAssignmentPolicy=WRONG` | INVALID_CONF_VALUE.* | 成功(吸收或忽略) | 应报错却执行(C19,低) |
| ST1–ST3、ST8、ST11–ST14 | 映射的键给错值 | INVALID_CONF_VALUE.* | not supported: invalid value ... | 报错类不同(已知) |
| N1–N4(原生方言) | `order by cast(1 as bigint), id desc`、`group by cast(1 as bigint)` | — | 5 4 3 2 1、5 | Z2 修法的依据:包一层 CAST 后原生分析器不当位置 |

`explain select id, s from t order by 1L, s desc`(Spark 方言):`order by: <slot 1> 1: id ASC, <slot 4> 4: s DESC`;
`order by cast(1 as bigint), s desc`:`order by: <slot 4> 4: cast ASC, <slot 5> 5: s DESC` [实测]。

### 1.4 分诊

| 严重程度 | 项 | 处理 |
|---|---|---|
| 静默错值 | TABLESAMPLE(-1 ROWS)、ORDER BY 1L、CAST 到 CHAR(n)、DECIMAL(0,s) | Z1、Z2、Z5、Z6 |
| 静默错值 | **GROUPING SETS/ROLLUP/CUBE 里的整数位置**(C6,回放 group-by-ordinal 第 25、26 条) | 未修，列为 b27 追加项 Z8(第 6 节 1) |
| 应报错却执行 | TABLESAMPLE BIGINT、ROWS 帧 BIGINT、INTERVAL 字段越界、INTO 0/100001 BUCKETS | Z1、Z3、Z4、Z7 |
| 应报错却执行 | DECIMAL(p > 38) | 需人定(第 6 节 2):现有 FE 单测依赖 `cast(x as decimal(50, 10))` |
| 应报错却执行 | DISTRIBUTE BY / 子查询 SORT BY 的未知列、提示参数、窗口函数缺 ORDER BY | 需人定(第 6 节 3、4):要把丢弃的表达式交分析器 |
| 应报错却执行(低) | CACHE/UNCACHE 不存在的表、storageLevel、被吸收 SET 键的取值、CHAR(0)/VARCHAR(0) 列 | 已知差异，建议不修 |
| Spark 执行、方言报错 | `tablesample(1 + 1 rows)`、ROWS 帧 -1/0/表达式偏移、RANGE 非 UNBOUNDED | 已知差异(0 PRECEDING 可映射为 CURRENT ROW,收益小) |
| 报错类不同 | 位置越界、NULL/小数偏移、INTERVAL 小数等 | 已知差异 |

### 1.5 修复(只改 Spark 方言专属代码)

| 项 | 文件#方法 | 修法 | Spark 文本 |
|---|---|---|---|
| Z1 | `SparkRelationBuilder#sampleLimit`、`#limitLikeValue` | TABLESAMPLE(n ROWS) 改走 `limitLikeValue`(新增参数 name,报错名为 limit);删 `constantLong` | 同第 26 批 Y1 |
| Z2 | `SparkRelationBuilder#notAnOrdinal`(新)用于 `visitSortItem`、CLUSTER BY、普通 GROUP BY | 非 INT 的整数字面量包一层同类型 CAST,原生不再当位置 | — |
| Z3 | `SparkExprBuilder#buildFrame`、`#checkRowsBound`、`#boundSql`(新) | ROWS 帧偏移是非 INT 的整数字面量时报错 | `[DATATYPE_MISMATCH.SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE] Cannot resolve "ROWS BETWEEN 2147483648 PRECEDING AND CURRENT ROW" due to data type mismatch: The data type of the lower bound "BIGINT" does not match the expected data type "INT".` |
| Z4 | `SparkExprBuilder#unitToUnitParts`、`#checkIntervalFields`(新) | 非首字段按月 0–11、时 0–23、分秒 0–59 检查,`ParsingException` | 日时:`requirement failed: hour 25 outside range [0, 23].`;年月 3.5:`Error parsing interval year-month string: requirement failed: month 13 outside range [0, 11].`,4.2:`[INVALID_INTERVAL_FORMAT.INTERVAL_PARSING] Error parsing '1-13' to interval. ...` |
| Z5 | `SparkExprBuilder#castTargetType`、`#charVarcharAsString`(新),`visitCast`、`visitCastByColon` | CAST/TRY_CAST/`::` 的目标 CHAR/VARCHAR(含 ARRAY/MAP/STRUCT 内部)换成 STRING;DDL 不变 | — |
| Z6 | `SparkExprBuilder#decimalType`(新) | DECIMAL 精度 0 → not supported(`DECIMAL with precision 0`) | — |
| Z7 | `SparkStatementBuilder#bucketCount`(新)、常量 `MAX_BUCKETS` | 0 < n ≤ 100000,否则 `SemanticException` | 3.5:`Number of buckets should be greater than 0 but less than or equal to bucketing.maxBuckets (\`100000\`). Got \`0\`.`;4.2 前加 `[INVALID_BUCKET_COUNT] ` |

影响面 [代码]:只有 Spark 方言解析的语句。Z5 让 CAST 到 VARCHAR(n) 的结果类型从 VARCHAR(n) 变成 VARCHAR(65533)(与 `CAST(x AS STRING)` 同一路径);
已有单测里 `cast(ta as varchar(10))` 的列名本来就渲染成 `CAST(tc AS STRING)`,`SparkB16LeftoversTest` 断言的也是字符串类型，不受影响。
Z4/Z6 是 `ParsingException`/`SparkUnsupportedException`,查询不降级(SparkDowngradeScope 只放行管理语句与只读变量查询)。
Z3、Z7 是 `SemanticException`,不进入降级。

撤改脚本 `plan-audit/toggle-fixes-z.py`(本机 off→on 往返后三个 Java 文件 sha256 不变;与 `toggle-fixes-y.py` 叠加往返同样不变)。
红测试全部在新类 `SparkB27ClauseParamsTest`:

| 项 | 撤改后应红的方法 |
|---|---|
| Z1 | `#testTableSampleRowsIsCheckedLikeALimit` |
| Z2 | `#testIntegerLiteralOfAnotherTypeIsNotAPosition` |
| Z3 | `#testRowsFrameOffsetMustBeAnInt` |
| Z4 | `#testUnitToUnitIntervalFieldsHaveSparkRanges` |
| Z5 | `#testCastToCharOrVarcharIsACastToString` |
| Z6 | `#testDecimalOfPrecisionZeroIsUnsupported` |
| Z7 | `#testBucketCountIsCheckedAsSparkDoes` |

`cycle.sh` 已按 Y 的写法加 Z:项名正则、`zitems`、off/on 两段、`PREFIXES` 的 `[...wyz]`、注释第 12 行(全量撤改不含 -z.py)。`bash -n` 通过。

Java 自查:新 import(`CastExpr`、`TypeDef`;测试类的 import)都有使用、按字母序;行长 ≤ 130;无 tab、无尾随空格;常量放在类首。
未编译，不保证零 checkstyle;`SparkErrorText.sql(IntLiteral)` 的渲染(Z3 文本里的偏移)未实测。

### 1.6 未修、已知差异

- C9/C10/C8(DISTRIBUTE BY、子查询 SORT BY、提示参数、窗口函数缺 ORDER BY):方言把这些表达式丢掉，要报 Spark 的错就得把表达式交分析器
  (例如挂成不输出的投影或加分析钩子),属设计选择，见第 6 节 3、4。
- C13 DECIMAL(p > 38):见第 6 节 2。
- C19 被吸收、被忽略的 SET 键不校验取值;其中 `spark.sql.groupByOrdinal/orderByOrdinal=false`、`spark.sql.groupByAliases=false`、
  `spark.sql.legacy.setopsPrecedence.enabled`、`spark.sql.decimalOperations.allowPrecisionLoss=false` 会**改变结果**而方言只给
  "ignored"提示(回放 group-by-ordinal 31/32、group-by 22/23、intersect-all 16/18、decimalArithmeticOperations 29–53 都因此不一致)。
  建议把这类会改语义的键改为报 not supported,见第 6 节 5。
- C21 CACHE/UNCACHE 空操作不查表:建议不修。

## 2 第 2 部分:Spark 自带测试

### 2.1 评估数字 [实测，`replay.py --stats`]

| | 3.5.2 非 ANSI | 3.5.2 ANSI | 4.2.0 ANSI(results/) | 4.2.0 非 ANSI |
|---|---|---|---|---|
| 黄金文件 | 241 | 22 | 328 | 21 |
| 语句 | 11 180 | 1 280 | 17 761 | 1 523 |
| 其中期望报错 | 1 990 | 416 | 3 614 | 307 |
| 临时视图(工具改写为视图) | 424 | 16 | 569 | 14 |
| 静态跳过 | 691(测试 UDF 568、DDL/DML 带库名 45、切库 36、提库名 35、临时函数 7) | 8 | 1 050(测试 UDF 568、临时函数 217、提库名 123、带库名 85、切库 57) | 4 |

依赖:SQLQueryTestSuite 的固定表 `testdata`、`arraydata`、`mapdata`(工具自建)、`aggtest`、`onek`、`tenk1`(从 Spark 源码的
`test-data/postgresql/*.data` 导入，只在文件用到时导入);会话时区 America/Los_Angeles(SparkFunSuite 固定);文件头 `--SET`;
`udf/`、`udaf/`、`udtf/` 目录与 `udf(...)` 需要 Scala 测试类，不可移植。4.2 新增的 `pipe-operators`、`sql-udf`、`scripting`、
`execute-immediate`、`collations-*`、`variant` 等不在方言范围。

工作量估计:工具本身 1 天(已完成可用版本);全量 241/328 个文件回放一次各约 10 分钟;**分诊才是主要工作量**:子集 48 个文件的不一致与
不支持合计约 1 000 条(每版),按每天分诊 150–200 条计，子集约 5–6 天;全量另需 2–3 周，建议按目录分批(第 6 节 6)。

### 2.2 回放工具用法(dev03,树根目录)

```bash
T35=/home/app/workspaces/onedata-worktrees/spark-src-3.5.2/sql/core/src/test/resources/sql-tests
# 4.2 的 sql-tests 从 spark-oss-base 导出(只读):
mkdir -p /tmp/spark42src && git -C /home/app/workspaces/spark-oss-base archive v4.2.0 sql/core/src/test/resources \
  | tar -x -C /tmp/spark42src
T42=/tmp/spark42src/sql/core/src/test/resources/sql-tests
D35=/home/app/workspaces/onedata-worktrees/spark-src-3.5.2/sql/core/src/test/resources/test-data/postgresql

python3 tools/spark-compat/sqltest/replay.py --tests $T35 --stats                          # 只统计
python3 tools/spark-compat/sqltest/replay.py --tests $T35 --mode s35 --files subset:b27 \
  --host 200.100.152.126 --out /tmp/replay-s35                                             # 约 2 分钟
python3 tools/spark-compat/sqltest/replay.py --tests $T42 --data-dir $D35 --mode s42a --files subset:b27 \
  --host 200.100.152.126 --out /tmp/replay-s42a                                            # 约 2 分钟
```

- `--mode`:s35 = 3.5 `results/` + spark_version 3.5、ANSI 关;s35a = `results/ansi/`;s42a = 4.2 `results/`(4.2 默认 ANSI);
  s42 = `results/nonansi/`。`--files` 可写文件名、通配(`window*`)、`subquery/in-subquery/in-basic`、`subset:b27`。
- 输出 `<out>.jsonl`(每条语句一行:file、idx、query、category、kind、spark、sr)与 `<out>.summary.tsv`(每个文件四类计数 + 总计)。
- 分类：一致(行按列类型比较：布尔 1/0 对 true/false、浮点按数值、DECIMAL 按数值、时间戳去尾零、复杂类型去空白;顶层有 ORDER BY 时按顺序
  比较，否则按多重集;报错时比较错误类)/ 不一致(kind:rows differ、row order、error class differs、raises where Spark returns rows、
  runs where Spark raises)/ SR 不支持(报错含 not supported)/ 跳过(静态跳过或依赖的建表失败)。SET 语句只要 SR 接受就记一致
  (kind=SET accepted),后续语句暴露语义差异。
- 安全:只写 `<prefix>_<文件>` 库，结束(含超时)都 `drop database ... force`;切库、提库名、带库名的 DDL/DML 不发送;
  `--query-timeout` 默认 60 秒。不比较 schema(列名、类型),类型由 harness 的 typeof 探针负责。
- 局限：浮点/DECIMAL 按数值比较，不暴露显示精度差异;Spark 输出里的换行字符串会拆行(少见);4.2 黄金文件以 ANSI 为准。

### 2.3 子集回放结果 [实测，集群现状]

| | 一致 | 不一致 | SR 不支持 | 跳过 | 一致/已发送 | 一致/全部 |
|---|---|---|---|---|---|---|
| 3.5.2 非 ANSI(48 个文件、2 079 条) | 1 035 | 327 | 669 | 48 | **51.0%** | 49.8% |
| 4.2.0 ANSI(49 个文件、2 554 条) | 1 198 | 465 | 823 | 68 | **48.2%** | 46.9% |

不一致的构成(3.5 / 4.2):方言报错而 Spark 返回行 113 / 201,错误类不同 86 / 135,**方言执行而 Spark 报错 56 / 85**,结果不同 70 / 41,
仅行序 2 / 3。SR 不支持里最多的是 INTERVAL 字面量不在日期加减里(227 / 233)、`INTERVAL '...'` 类型构造(31)、NATURAL JOIN(27 / 30)、
GROUP BY 混用普通表达式与 ROLLUP(18)、以及若干未实现函数(bit_count、luhn_check、histogram_numeric、array_insert、width_bucket、
nth_value、make_timestamp 等)。

按文件(一致/不一致/不支持/跳过):

| 文件 | 3.5 | 4.2 ANSI | 文件 | 3.5 | 4.2 ANSI |
|---|---|---|---|---|---|
| array | 47/8/21/4 | 52/11/21/4 | literals | 35/18/2/0 | 40/20/2/0 |
| bitwise | 4/2/26/0 | 18/2/26/0 | map | 8/2/0/0 | 8/2/0/0 |
| cast | 56/8/40/0 | 71/11/82/0 | math | 62/0/0/0 | 72/1/0/0 |
| comparator | 10/0/0/0 | 10/0/0/0 | natural-join | 4/0/27/0 | 4/0/30/0 |
| conditional-functions | - | 6/1/4/7 | null-handling | 29/0/0/0 | 31/0/0/0 |
| count | 13/2/6/0 | 13/2/6/0 | null-propagation | 4/0/0/0 | 4/0/0/0 |
| cross-join | 13/0/0/0 | 13/0/0/0 | operators | 65/0/12/0 | 63/2/12/0 |
| cte | 21/16/1/0 | 35/19/1/0 | order-by-nulls-ordering | 15/2/0/0 | 15/2/0/0 |
| date | 56/15/31/0 | 55/15/32/0 | order-by-ordinal | 7/5/0/0 | 9/19/0/0 |
| decimalArithmeticOperations | 45/10/0/0 | 45/10/0/0 | outer-join | 6/0/0/0 | 6/0/0/0 |
| except | 12/1/0/2 | 12/1/0/2 | percentiles | 9/0/26/6 | 11/10/26/6 |
| except-all | 8/19/0/0 | 8/19/0/0 | pivot | 15/8/9/0 | 15/10/9/0 |
| group-analytics | 15/15/22/0 | 15/15/22/0 | predicate-functions | 53/0/0/0 | 88/5/2/0 |
| group-by | 37/23/28/0 | 45/25/33/0 | string-functions | 122/26/48/0 | 138/36/79/0 |
| group-by-ordinal | 12/20/1/0 | 14/20/1/0 | struct | 5/0/4/0 | 7/3/4/0 |
| grouping_set | 13/7/0/0 | 31/15/0/0 | subquery/exists-basic | 10/3/0/0 | 10/3/0/0 |
| having | 13/1/0/0 | 31/18/1/0 | subquery/in-basic | 3/0/4/0 | 3/0/4/0 |
| higher-order-functions | 15/7/13/0 | 15/31/37/0 | subquery/scalar-subquery-predicate | 6/5/1/29 | 7/10/2/41 |
| inline-table | 19/4/1/0 | 22/4/1/0 | tablesample-negative | 1/0/2/3 | 1/0/2/3 |
| inner-join | 7/0/0/0 | 7/0/0/0 | timestamp | 34/34/34/0 | 28/46/67/0 |
| intersect-all | 7/17/0/2 | 7/17/0/2 | try_cast | 27/0/2/0 | 27/0/2/0 |
| interval | 10/7/268/0 | 6/11/269/0 | union | 17/1/0/2 | 15/4/1/3 |
| like-all / like-any | 13/0/1/0 | 13/0/1/0 | using-join | 18/23/0/0 | 18/24/0/0 |
| limit | 5/1/8/0 | 5/1/8/0 | window | 16/17/30/0 | 16/20/35/0 |

### 2.4 语法覆盖度 [实测，只解析]

工具 `tools/spark-compat/sqltest/grammar-coverage/`:`run.sh` 用本地 Maven 仓库的 ANTLR(fe/pom.xml 的 antlr.version,4.9.3)从树里的
`.g4` 生成解析器到工作目录并 javac 编译(不构建树),`extract_sql.py` 静态抽取语句,`GrammarCoverage.java` 用 ParseTreeListener 统计
每条规则、每个带标签分支被走到的次数;解析失败的语句不计入(避免错误恢复误记)。

```bash
tools/spark-compat/sqltest/grammar-coverage/run.sh /tmp/gc $T35 $T42            # 默认 Spark 输入只取 subset:b27
SPARK_FILES=all tools/spark-compat/sqltest/grammar-coverage/run.sh /tmp/gc $T35 $T42   # 约 20 秒
# 输出 /tmp/gc/out/coverage.tsv(kind、name、rule、total、各来源次数)、parse-failures.tsv
```

输入(SPARK_FILES=all):FE 单测字符串 3 272 条(解析成功 2 927;失败的多是拼接片段与 StarRocks 语法)、test/sql 1 170 条(1 113)、
harness 探针 3 066 条(3 057)、Spark 3.5 12 460 条(12 385)、Spark 4.2 19 284 条(17 665;失败集中在 4.2 新语法 pipe、SQL UDF、
会话变量、脚本、EXECUTE IMMEDIATE、递归 CTE、collation)。语法谓词按默认值(legacy_setops_precedence 等为 false,
SQL_standard_keyword_behavior 为 false)。

| | 总数 | 全部输入到达 | 自有测试到达(FE 单测 + test/sql + 探针) |
|---|---|---|---|
| 规则 | 188 | 166(88.3%) | 144(76.6%) |
| 带标签分支 | 172 | 153(89.0%) | 116(67.4%) |

**没有任何输入走到的规则(22)**:singleExpression、singleTableIdentifier、singleMultipartIdentifier、singleFunctionIdentifier、
singleDataType、singleTableSchema(这 6 条是 Spark 的独立入口，方言不用)、configKey、skewSpec、constantList、nestedConstantList、
createFileFormat、fileFormat、storageHandler、notMatchedBySourceClause、notMatchedBySourceAction、multipartIdentifierPropertyList、
multipartIdentifierProperty、functionIdentifier、arithmeticOperator、predicateOperator、qualifiedNameList、ansiNonReserved。

**没有任何输入走到的分支(19)**:createIndex、dropIndex、dropTableColumns、dropTablePartitions、errorIdent、genericFileFormat、
hiveChangeColumn、hiveReplaceColumns、insertIntoReplaceWhere、insertOverwriteDir、insertOverwriteHiveDir、legacyDecimalLiteral、
loadData、namedParameterLiteral、resetQuotedConfiguration、rowFormatSerde、sampleByBytes、showCatalogs、tableFileFormat。

**只有 Spark 自带测试走到、自有测试没走到**(最该补的缺口):
- 规则 22:partitionSpecLocation、describeFuncName、multiInsertQueryBody、fromStatement、fromStatementBody、unpivot 四条
  (unpivotNullClause、unpivotMultiValueColumnClause、unpivotColumnSet、unpivotAlias)、orderedIdentifierList、orderedIdentifier、
  functionTable 五条(表值函数的 TABLE 参数、命名参数)、rowFormat、namedArgumentExpression、datetimeUnit、colTypeList、
  alterColumnAction、comment。
- 分支 37,其中与查询语义相关、最要紧的:`tableValuedFunction`(range() 等，回放里大量 not supported)、`aliasedRelation`、`fromStmt`、
  `multiInsertQuery`、`table`(TABLE t)、primaryExpression 的特殊语法 `first`/`last`/`any_value`(带 IGNORE NULLS)、`timestampadd`/
  `timestampdiff`、`overlay`、`dayTimeIntervalDataType`/`yearMonthIntervalDataType`;其余是 DDL/SHOW/DESCRIBE(addTablePartition、
  alterTableAlterColumn、setTableProperties、showViews、describeQuery 等)与 `createTempViewUsing`。

结论：自有测试的语法缺口主要不在本批的子句参数(C1–C24 涉及的规则除 skewSpec 外都被 FE 单测走到，例如 sample 14 次、frameBound 24 次、
unitToUnitInterval 14 次、bucketSpec 5 次;但"走到"只说明写法被解析过，不说明取值边界被测过——本批的 Z1–Z7 正是这种情况，所以语法覆盖度
不能代替第 1 部分的取值盘点),而在上面这些语句形态;它们多数在方言里是 not supported,
但"not supported 的路径有没有误执行"本身没有测试。建议在第 28 批门禁前用 `replay.py` 的结果补探针(第 6 节 6)。

### 2.5 回放结果分诊(真实缺陷，均为现状集群 [实测])

| # | 现象(文件:序号) | 分级 | 归属 |
|---|---|---|---|
| R1 | `group by grouping sets((1), (b), (a, 2))`、`group by a, 2 grouping sets(...)`:SR 把 1、2 当常量，行全错(group-by-ordinal 25、26) | **静默错值** | Spark 方言(C6),建议 Z8 |
| R2 | `cube(1, 2)`、`rollup(1, 2)`、`grouping sets((1), (2), (1, 2))`、`1, 2 with cube`:SR 报错(group-by-ordinal 18–24) | Spark 执行、方言报错 | 同 R1 |
| R3 | `some/any/bool_or(v)` 在全 NULL 组或空输入上返回 false(0),Spark 是 NULL(group-by 39、41;窗口形式 53、54、56) | **静默错值** | Spark 方言函数映射 |
| R4 | `CAST(123 AS BINARY)`(整数转二进制):Spark 3.5 按大端字节(0000007B),SR 按十进制文本(313233);4.2 ANSI 下 Spark 报错(cast 29–36、125) | **静默错值** / 应报错却执行 | 函数(CAST) |
| R5 | `lpad/rpad` 对 BINARY 用 0x00 填充，SR 用空格(string-functions 57–75) | **静默错值** | 函数 |
| R6 | `contains(true, 'ru')` Spark true,SR false;`split('', '')` Spark `[""]`,SR `[]` | **静默错值** | 函数 |
| R7 | `row_number()/lead() OVER (PARTITION BY ...)` 无 ORDER BY:Spark 报 WINDOW_FUNCTION_FRAME_NOT_ORDERED,SR 执行(window 28、29) | 应报错却执行 | 子句(C8) |
| R8 | 4.2 ANSI:`mod(7, 0)`、`decimal div 0` 不报 REMAINDER_BY_ZERO / DIVIDE_BY_ZERO;`UNION ALL` 里 map/array 与字符串的隐式转换不报 CAST_INVALID_INPUT(operators 24、56,union 4、10、11) | 应报错却执行 | ANSI(第 3 批范围) |
| R9 | `GROUP BY GROUPING SETS (())` 选非聚合列(grouping_set 14/16),`GROUPING SETS ((), ())` 的 HAVING/ORDER BY grouping 函数(33、34) | 应报错却执行 | 分组 |
| R10 | `SELECT nt1.*, nt2.* FROM nt1 JOIN nt2 USING (k)`:SR 少了 USING 列(using-join 4、18、26、34 等 23 条) | 结果不同(列数) | 子句(USING 星号展开) |
| R11 | 被忽略的会改语义的 SET 键(第 1.6 节),以及 `first_value/last_value ... OVER w` 被改写成 any_value 后报 "not supported with OVER clause"(window 26、30、33–43) | 静默错值(用户设了键时)/ 报错 | SparkConfMapper / 函数映射 |

另有约 60 条函数参数类型检查(every(1)、date_add(…, 1L)、map_contains_key 类型不同、getbit 越界、`+date`、`+array` 等)属于"应报错却执行",
是第 17 批盘点的同类，量大，建议另批。时间模式 `to_timestamp(..., '...[zzz]')`、`TIMESTAMP_SECONDS` 负值、`to_timestamp(1)` 返回 NULL 等
是日期时间函数缺口(timestamp 文件 34/46 条不一致)。

## 3 改动明细

| 文件 | 改动 |
|---|---|
| `fe/fe-core/.../connector/parser/spark/SparkRelationBuilder.java` | Z1:`limitLikeValue` 加参数 name,`sampleLimit` 改调它，删 `constantLong`;Z2:`notAnOrdinal`;Z8:`groupingPosition`,`buildGroupBy`/`buildGroupingAnalytics`/`groupingSetExprs` 带上选择项;Z10:`droppedOrganization`;Z11:`repartitionHintColumns`、常量 `REPARTITION_HINTS`、`GROUP_BY_POS_OUT_OF_RANGE` |
| `fe/fe-core/.../connector/parser/spark/SparkExprBuilder.java` | Z3:`buildFrame`、`checkRowsBound`、`boundSql`;Z4:`checkIntervalFields`;Z5:`castTargetType`、`charVarcharAsString`;Z6/Z9:`decimalType`;Z12:`checkWindowOrdered`、`ORDERED_WINDOW_FUNCTIONS`、`UPPER_CASE_WINDOW_FUNCTIONS` |
| `fe/fe-core/.../connector/parser/spark/SparkStatementBuilder.java` | Z7:`MAX_BUCKETS`、`bucketCount` |
| `fe/fe-core/.../connector/parser/spark/SparkDroppedClauses.java` | 新(Z10/Z11):按查询块保存被丢弃子句的表达式，分析期分析副本后丢弃 |
| `fe/fe-core/.../connector/parser/spark/SparkDialectHooks.java` | 新钩子方法 `analyzeDroppedClauses`(只对 Spark 查询块生效) |
| `fe/fe-core/.../sql/analyzer/QueryAnalyzer.java` | **原生一行钩子**(第 7.3 节) |
| `fe/fe-core/.../qe/SparkConfMapper.java` | Z13:`SEMANTIC_DEFAULTS`,`set` 与 `reset` |
| `fe/fe-core/src/test/.../spark/SparkB27ClauseParamsTest.java` | 新测试类，13 个方法(未编译、未运行) |
| `fe/fe-core/src/test/.../spark/SparkDecimalFunctionAlignmentTest.java` | Z9 同步：用 StarRocks 方言建的 DECIMAL256 列 `tspark_dec256` 代替 `cast(v1 as decimal(50, 10))`(3 处) |
| `fe/fe-core/src/test/.../spark/SparkAnsiArithmeticRewriteTest.java` | Z9 同步：删去 `cast(tc as decimal(50,10))` 一处断言，注释指向新测试(第 7.2 节) |
| `docs/en/sql-reference/Spark_sql_dialect.md`、`docs/zh/sql-reference/Spark_sql_dialect.md` | 新小节"位置、CAST 到 CHAR/VARCHAR、只影响分区的子句";`SET` 键列表加"语义键"一条。日文未动 |
| `$PLAN/plan-audit/toggle-fixes-z.py` | 撤改脚本 Z1–Z13 |
| `$PLAN/cycle/cycle.sh` | 支持 Z 项(按 Y 的写法;注释改为 Z1-Z13) |
| `$PLAN/b27/replay-baseline/` | 回放子集的修复前结果(s35、s42a 的 summary.tsv 与 jsonl.gz) |
| `tools/spark-compat/sqltest/replay.py` | 新：回放 SQLQueryTestSuite 黄金文件 |
| `tools/spark-compat/sqltest/grammar-coverage/{run.sh,extract_sql.py,GrammarCoverage.java}` | 新：语法覆盖度 |
| `$PLAN/audit-b27.md` | 本文件 |

## 4 实施者清单(构建名 b27fix)

**前置:** `cycle.sh` 已支持 Z 项(Z1–Z13,随 sync 走,`PREFIXES` 已含 `-z.py`)。

命令都在 dev03 上执行，目录为 `$PLAN`,只用固定入口。任何一步与期望不符，贴出原文并 STOP。

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。变化的文件:fe/ 10 个(SparkRelationBuilder、SparkExprBuilder、SparkStatementBuilder、SparkDroppedClauses(新)、
#   SparkDialectHooks、QueryAnalyzer、SparkConfMapper、SparkB27ClauseParamsTest(新)、SparkDecimalFunctionAlignmentTest、
#   SparkAnsiArithmeticRewriteTest)、toggle-fixes-z.py 1 个

./cycle/cycle.sh fe-ut "SparkB27ClauseParamsTest,SparkOffsetTest,SparkQueryExtTest,SparkStatementDdlTest,SparkOutputColumnNameTest,SparkB16LeftoversTest,SparkFunctionAlignmentTest,SparkParserBasicTest,SparkDateArithmeticTest,SparkStringCastTypeTest,SparkTemporalClauseTest,SparkDowngradeScopeTest,SparkParserTest,SparkVersion42ParserTest,SparkVersion42PlanTest,SparkDecimalFunctionAlignmentTest,SparkAnsiArithmeticRewriteTest,SparkPercentileApproxAlignmentTest,SparkCommandSetTest,SparkTPCDSPlanTest,SparkB18SemanticsTest,SparkSetOperationOrderByTest,SparkB21FloatKeysTest,SparkP1FunctionsTest,SparkDistinctAggregationTest,SparkFunctionSemanticsTest,SparkDialectHooksGateTest,SparkNativeDecimalAggregateTest" b27-fe-green
# 期望：全部通过。不存在的类名从列表里去掉，不要替换
# STOP:编译失败(贴前 30 行，不要自己改代码);任何失败(尤其 Z2/Z8 的计划文本断言、Z3/Z12 的报错文本)

for z in Z1 Z2 Z3 Z4 Z5 Z6 Z7 Z8 Z9 Z10 Z11 Z12 Z13; do ./cycle/cycle.sh revert SparkB27ClauseParamsTest $z; done
# 期望：每条都是 RED,且失败的正是第 1.5 节和第 7.1 节表里该项的方法(其余方法照常通过)

./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations

./cycle/cycle.sh build b27fix
# 期望：只有 fe-core 有变化
```

**构建完直接部署(人定：部署默认放行)**:`./cycle/cycle.sh deploy b27fix`、`./cycle/cycle.sh status`(集群 sha 与 stage/b27fix 一致，进程启动
时间晚于制品时间)。部署后:

```bash
# 1 第 1.3、7.4 节的探针复核(在 b27tmp 临时库，用完 drop database b27tmp force,并 show databases like 'b27%' 为空):
#   TS1 报 IS_NEGATIVE;ORD4 得 5 4 3 2 1;GRP3 得 5;WF3/WF11 报 SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE;IV3/IV4 报 outside range;
#   CH1 得 abcdef;TY1 报 DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION;TY3 报 not supported;BK1/BK2 报 Number of buckets ...;
#   G1/G2 与第 7.4 节 Spark 结果相同、G3 报 GROUP_BY_POS_OUT_OF_RANGE;W1-W9 报窗口须有序;D7、H1、H6、H7 报列不存在;
#   H3、H8、H12 报分区数/COALESCE 错;S1-S3 报 not supported,S4 成功
# 2 回放子集(第 2.2 节命令),结果另存为第 29 批门禁的对照基线:
python3 tools/spark-compat/sqltest/replay.py --tests $T35 --mode s35 --files subset:b27 --host 200.100.152.126 \
  --out $PLAN/b27/replay-baseline/s35-b27fix
python3 tools/spark-compat/sqltest/replay.py --tests $T42 --data-dir $D35 --mode s42a --files subset:b27 \
  --host 200.100.152.126 --out $PLAN/b27/replay-baseline/s42a-b27fix
gzip $PLAN/b27/replay-baseline/s35-b27fix.jsonl $PLAN/b27/replay-baseline/s42a-b27fix.jsonl
#   与同目录 *-before-b27fix 比较：一致条数不少于 3.5:1 035、4.2:1 198;limit 第 6 条、window 第 5/28/29 条、group-by-ordinal
#   第 18-26 条应变为一致或报错类一致。若有文件一致条数下降，贴出该文件前后 jsonl 的差异并 STOP
./cycle/cycle.sh sql sql/test_spark_b26_paging
./cycle/cycle.sh sql sql/test_spark_b24_size_constructor
./cycle/cycle.sh sql sql/test_spark_b23_views
```

harness 全量随门禁批跑，本批不单独跑;不加 allowlist 行。停在拆分提交之前，写 `progress-b27.md`,等需求负责人审查放行。

## 5 拆分提交建议

1. `[BugFix] Spark dialect: check constants in TABLESAMPLE, ORDER/GROUP BY positions, window frames, intervals, casts and buckets as Spark does`:
   Z1–Z9 涉及的 `SparkRelationBuilder.java`、`SparkExprBuilder.java`、`SparkStatementBuilder.java`、`SparkB27ClauseParamsTest.java`、
   `SparkDecimalFunctionAlignmentTest.java`、`SparkAnsiArithmeticRewriteTest.java`(引用本文件第 1.5、7.1 节)。
2. `[BugFix] Spark dialect: resolve DISTRIBUTE BY, subquery SORT BY and repartition hints, require ordered windows, reject non-default semantic SET keys`:
   Z10–Z13 的 `SparkDroppedClauses.java`、`SparkDialectHooks.java`、`QueryAnalyzer.java`(一行钩子)、`SparkConfMapper.java` 及上面两个
   Builder 里的对应部分(与提交 1 同文件，用 `git add -p` 拆;拆不开就并入提交 1,说明里列全 Z1–Z13)。
3. `[Doc] Spark dialect: positions, CHAR/VARCHAR casts, dropped clauses and semantic SET keys`:en、zh 两个文档。
4. `[Tool] Spark dialect: replay of SQLQueryTestSuite golden files and grammar coverage (batch 27)`:`tools/spark-compat/sqltest/` 4 个
   文件、`toggle-fixes-z.py`、`cycle.sh` 的 Z 支持、`b27/replay-baseline/`、本文件。

## 6 需要人定(第一轮，已于 2026-12-17 定，见施工说明第 6 节)

1. Z8 追加 —— 已做(第 7 节)。
2. DECIMAL(p > 38) 报错并改写单测 —— 已做(Z9)。
3. DISTRIBUTE BY / 子查询 SORT BY / 提示参数的未知列 —— 已做(Z10、Z11)。
4. 窗口函数缺 ORDER BY —— 已做(Z12)。
5. 会改语义的 SET 键 —— 已做(Z13)。
6. 回放与分诊后续 —— R1–R11 与约 60 条函数参数检查另立第 28 批;全量门禁为第 29 批;子集回放结果作门禁对照基线。
7. Z2、Z5 写进文档 —— 已做，连同 Z9–Z13 的行为。

## 7 本批追加(2026-12-17,按施工说明第 6 节人定)

### 7.1 修复与撤改项

| 项 | 修法 | Spark 文本(实测) | 撤改后应红的方法 |
|---|---|---|---|
| Z8 | `SparkRelationBuilder#groupingPosition`:ROLLUP/CUBE/GROUPING SETS 与 `GROUP BY ... WITH ROLLUP/CUBE` 里的 INT 字面量换成第 n 个选择项的副本(别名去掉);选择项本身是 INT 字面量时保持常量(同 Spark 的 HACK);选择列表有 `*` 时 not supported;越界报错。普通 GROUP BY 仍走原生位置处理 | `[GROUP_BY_POS_OUT_OF_RANGE] GROUP BY position 3 is not in select list (valid range is [1, 2]).`(不带 4.2 的 SQLSTATE) | `#testPositionsInGroupingAnalyticsAreSelectItems` |
| Z9 | `SparkExprBuilder#decimalType`:精度 > 38 → `ParsingException` | `[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision 39 exceeds max precision 38.` | `#testDecimalPrecisionAboveThirtyEightIsSparkError` |
| Z10 | `SparkRelationBuilder#droppedOrganization` + `SparkDroppedClauses`:DISTRIBUTE BY,以及子查询的 SORT BY / CLUSTER BY 的表达式在分析期按 ORDER BY 的作用域(选择列表再 FROM)分析后丢弃;集合运算上的这些子句不检查 | 未知列：方言沿用原生的列错误(`Column 'nosuch' cannot be resolved`),Spark 是 `[UNRESOLVED_COLUMN.WITH_SUGGESTION]`,报错类不同(与方言其他未知列一致) | `#testDroppedOrganizationIsResolved` |
| Z11 | `SparkRelationBuilder#repartitionHintColumns`:REPARTITION/COALESCE/REPARTITION_BY_RANGE/REBALANCE 的参数按 ResolveCoalesceHints 检查;列参数交 `SparkDroppedClauses` 分析 | `requirement failed: Number of partitions (0) must be positive.`;`COALESCE Hint expects a partition number as a parameter.`;3.5 `REPARTITION Hint parameter should include columns, but 1.5 found.`;4.2 `REPARTITION Hint parameters should include an optional integral partitionNum and/or columns, but "1.5" can not be recognized as either partitionNum or columns.`(4.2 把字符串参数当列名) | `#testRepartitionHintParametersAreChecked` |
| Z12 | `SparkExprBuilder#checkWindowOrdered`:row_number、rank、dense_rank、percent_rank、cume_dist、ntile、lead、lag、nth_value 的窗口(含命名窗口)没有 ORDER BY 时报错 | 3.5:`Window function row_number() requires window to be ordered, please add ORDER BY clause. For example SELECT row_number()(value_expr) OVER (PARTITION BY window_partition ORDER BY window_ordering) from table.`;4.2:`[WINDOW_FUNCTION_FRAME_NOT_ORDERED] Window function rank requires the window to be ordered. You need to add an ORDER BY clause. For example: SELECT RANK() OVER (PARTITION BY window_partition ORDER BY window_ordering) FROM table.` | `#testWindowFunctionsNeedAnOrderedWindow` |
| Z13 | `SparkConfMapper#set`:10 个语义键(见文档)设为 Spark 默认值时照常忽略，其他值报 not supported;`reset` 把它们当已知键 | `Spark SQL syntax is not supported yet: spark.sql.groupByOrdinal=false, the Spark dialect always runs with the default true` | `#testSemanticConfigurationKeysOutsideTheDefaultAreUnsupported` |

Z12 的文本对不带列参数的函数(row_number、rank、dense_rank、percent_rank、cume_dist、ntile(n))与 Spark 逐字相同;lead、lag、nth_value
的示例里 Spark 打印的是表达式 ID(3.5 `lead(id#44, 1, null)`)或带库表的列名(4.2 `lead(spark_catalog.default.t.id, 1, NULL)`),方言按
原文打印列(`lead(id, 1, null)`),只有这部分不同。Z9 同步改写的单测：`SparkDecimalFunctionAlignmentTest` 三处改用在 StarRocks 方言下建的
DECIMAL256 列(原意"DECIMAL256 保持 StarRocks 函数名"不变，Spark 文本里不再出现超过 38 的精度);`SparkAnsiArithmeticRewriteTest` 那一处
的原意"超过 38 位的目标没有 Spark 转换"在 Z9 之后不再可能出现，删去断言并注释指向新测试。

撤改脚本 `toggle-fixes-z.py` 增加 Z8–Z13;13 项逐项 off→on、全量 off→on、再叠加 `toggle-fixes-y.py` 往返后，四个 Java 文件 sha256 不变 [实测]。
off 状态都能编译(Z8 是 `if (true)`,Z10、Z11 让被调用的方法闲置)。

### 7.2 降级

Z13 走 `SparkUnsupportedException`,`SparkDialect.parse` 会尝试降级；但 StarRocks 解析器读不了 `set spark.xxx = ...`(集群上
`sql_dialect='starrocks'` 时 `set spark.sql.groupByOrdinal=false` 报 `No viable statement for input 'set spark.'`),所以按
`DialectDowngradePolicy` 抛回 Spark 的错误。已有的同类路径 `set spark.sql.caseSensitive=true` 在 `enable_dialect_downgrade=1` 的集群上
也报 Spark 文本 [实测]。新单测在降级开着时再断言一次报错(Z13 方法内)。Z8、Z10、Z11、Z12 是 `SemanticException`,Z9 是查询或定义里的
`ParsingException`,都不降级。

### 7.3 原生钩子

`fe/fe-core/src/main/java/com/starrocks/sql/analyzer/QueryAnalyzer.java`,`visitSelect` 里 `selectAnalyzer.analyze(...)` 之后、
`selectRelation.fillResolvedAST(analyzeState)` 之前一行:

```java
SparkDialectHooks.analyzeDroppedClauses(selectRelation, analyzeState.getOrderScope(), session); // Spark
```

理由：被丢弃的子句不进计划，不能挂成 ORDER BY(最外层 DISTRIBUTE BY 会多一次全排序),也不能在解析期检查(列要按作用域解析);
这里 ORDER BY 的作用域(选择列表再 FROM)已经算好，正是 Spark 解析这些表达式的范围(实测 `distribute by` 未选的列、别名、表达式都可以)。
原生行为不变：钩子先看查询块的 `getDialectContext() instanceof SparkSemantics`,StarRocks 解析器建的块没有方言上下文，直接返回;
Spark 块也只有带这些子句时才有表达式要分析，分析用新的 `AnalyzeState` 和表达式副本，不改原块的分析结果。表达式按查询块保存在
`SparkDroppedClauses` 的弱引用表里(键是块本身),语句的 AST 被回收时条目随之消失;分析规则复制出的新块查不到条目，只是跳过检查。

窗口 ORDER BY(Z12)与提示参数(Z11)是解析期检查，不需要钩子。

### 7.4 实测(集群现状 = 修复前,s35 与 s42a 相同;Spark 3.5 非 ANSI 与 4.2 ANSI)

| # | 语句 | Spark | SR 现状 |
|---|---|---|---|
| W1–W3、W6–W8、W11、W13 | `row_number() over (partition by s)`、`rank() over ()`、`ntile(2) over ()`、`lead(id) over ()`、`lag(id, 2, 0) over (...)`、命名窗口 | 窗口须有序(文本见 7.1) | 执行 |
| W4/W5 | `percent_rank() over ()`、`cume_dist() over ()` | 同上 | 原生 `Range window frame requires order by columns` |
| W9 | `nth_value(id, 2) over ()` | 同上 | UNRESOLVED_ROUTINE(方言不支持 nth_value) |
| W12 | `row_number() over (partition by s rows between ...)` | 窗口须有序 | 原生 `Windowing clause not allowed` |
| W10 | `first_value/last_value/count/sum over ()` | 执行 | 执行 |
| D1/D2/D5 | `distribute by s`(未选)、`distribute by k`(别名)、`distribute by id + 1` | 执行 | 执行 |
| D3/D4 | 子查询 `sort by s` / `cluster by s`(未选) | 执行 | 执行 |
| D7 | 子查询 `distribute by nosuch sort by id` | UNRESOLVED_COLUMN | 执行 |
| H1/H6/H7 | `REPARTITION(3, nosuch)`、`REPARTITION_BY_RANGE(nosuch)`、`REBALANCE(nosuch)` | UNRESOLVED_COLUMN | 执行 |
| H2/H9/H11 | `REPARTITION(s)`(未选)、`REPARTITION(t.id)`、`REPARTITION(id), BROADCAST(nosuch)` | 执行 | 执行 |
| H3/H10 | `COALESCE(id)`、`COALESCE(2, 3)` | COALESCE Hint expects a partition number as a parameter. | 执行 |
| H4 | `REPARTITION('a')` | 3.5 参数错;4.2 列 `a` 不存在 | 执行 |
| H5 | `REPARTITION(id + 1)` | PARSE_SYNTAX_ERROR | 同 |
| H8/H12 | `REPARTITION(0, id)`、`REPARTITION_BY_RANGE(-1, id)` | Number of partitions (n) must be positive. | 执行 |
| G1 | `select id % 2 a, s, count(*) from t group by grouping sets((1), (s), (1, 2))` | 按 a、s、(a, s) 分组 | 报 `must be an aggregate expression or appear in GROUP BY` |
| G2 | `group by cube(1)` | NULL 5 / 0 2 / 1 3 | 同上报错 |
| G3 | `group by rollup(1, 3)`(两列) | GROUP_BY_POS_OUT_OF_RANGE | 同上报错 |
| S1–S3 | `set spark.sql.groupByOrdinal = false`、`setopsPrecedence.enabled = true`、`allowPrecisionLoss = false` | 生效 | 只给 ignored 提示 |
| S4 | `set spark.sql.groupByOrdinal = true` | 生效 | 忽略 |

临时库 `b27tmp`、`b27tmp2`(查 SR 是否去掉子查询 ORDER BY 时建的)用完已删，复查为空。另确认:SR 会去掉子查询里不带 LIMIT 的
ORDER BY(`explain select count(*) from (select * from t order by s) x` 没有排序节点)[实测],所以子查询 SORT BY 原来的丢弃与现在的只分析
在结果上等价。

### 7.5 剩余差异(不修，写进已知差异或第 28 批)

- Z10、Z11 的未知列报原生列错误，不是 `UNRESOLVED_COLUMN.WITH_SUGGESTION`(方言所有未知列都如此)。
- 集合运算上的 DISTRIBUTE BY / SORT BY 不检查;分析规则复制过的查询块跳过检查。
- GROUPING SETS 里指向聚合的位置(Spark `GROUP_BY_POS_AGGREGATE`)报原生的聚合错误。
- Z12 的 lead/lag/nth_value 示例文本里列名打印方式不同(7.1)。

### 7.6 需要人定

无。
