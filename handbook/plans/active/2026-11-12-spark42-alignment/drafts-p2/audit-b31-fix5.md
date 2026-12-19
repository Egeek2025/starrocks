# 第 31 批 fix5:R2 的 P0 全部簇、K、P1 前三簇(审计代理,2026-12-20)

依据:
- `audit-b31-R2.md`:第 1 节 P0(48 簇/195 条)、第 2 节 P1-01..03、第 4 节 K;明细 `b31/R2-p0p1.tsv`。
- N18:R2 的范围与 K 必含。

工作方式:
- 直接在 port41 工作树改，起点 HEAD `2e587360c69`(N18)。没有编译，没有提交。
- 撤改项 P31-25..37,见第 5 节。
- 每一簇都在本机 Spark 3.5.2 / 4.2.0 实测，开关 ANSI 各跑一次。用的是 `spark-sql -f`,加 `hive.cli.errors.ignore=true`,一条报错不影响后面。
- 本批所有类型规则在两个版本上一致，只随 ANSI 变。T 文件的 Spark 期望在 3.5.2 和 4.2.0 上输出完全相同(md5 一致)。
- 集群只做只读对照，没有建库。

## 1. 共同根因

R2 的 P0 大头不是逐条的问题。按根因归并后是下面 9 个:

1. **VARBINARY 常量比较的原生折叠是错的(P0-01/03 的主体)。**
   - `ConstantOperator#compareTo` 对 VARBINARY 不认识，任意两个 VARBINARY 常量都返回 -1。
   - 后果:`X'31' = X'31'` 在 FE 折成 FALSE,`' ' > X'001F'` 折成 FALSE。
   - 列上比较是对的。集群实测：同一对值放进子查询的列里比较，结果正确。
   - 方言的规避见 P31-26。原生缺陷见第 6 节，请定夺。
2. **隐式转成字符串时，没有按 Spark 的写法。**
   - BOOLEAN/DOUBLE/FLOAT 走的是 StarRocks 的写法，影响 CASE、IF、coalesce、IN、集合运算、array_join(P0-01/03/06/15/30/47)。
   - TIMESTAMP 保留 6 位小数(P0-22/34)。
3. **unhex 和 to_binary(hex):**
   - 奇数位前面要补 0,原先返回空串(P0-02/09/10/11/21)。
   - 非十六进制字符要返回 NULL,原先返回空串(P0-38)。
   - `lpad(unhex('123'), 2)` 的 0123/2020 就是这一条：先 unhex 出了空串，再补空格。
4. **BINARY 的 lpad/rpad 默认补 0x00**,原先补空格(P0-02/04/13/18)。
5. **DATE ± 天/周/月/年 的结果仍是 DATE**,原先变成 DATETIME(P0-16/31)。
6. **hour/minute/second 的字符串参数先按 TIMESTAMP 转换**(P0-23..25)。
7. **数值按纪元秒解释:**timestamp_seconds 和一参 to_timestamp/try_to_timestamp(P0-14/27..29)。
8. **ascii 返回码点**(P0-26)。
9. **CHAR(n) 读出时不补空格**(charvarchar 14 簇)：归已知差异，见第 4 节。

## 2. 改动

| 项 | 内容 | 位置 |
|---|---|---|
| **P31-25** 无公共类型的比较与 IN(P1-01 BINARY_OP_DIFF_TYPES 272、P1-02 DATA_DIFF_TYPES 179) | 本机实测：两版各开关 ANSI,15 组比较探针、9 组 IN 探针。没有公共类型的组合:<br>• 数值/布尔 与 DATE/TIMESTAMP/BINARY;<br>• DATE/TIMESTAMP 与 BINARY;<br>• 数值与布尔：比较中无 ANSI 时只有 `=`、`<=>`、`<>` 可以(BooleanEquality),其余报错;IN 中两种模式都报错;<br>• IN 中无 ANSI 时还有 STRING 与 BOOLEAN、STRING 与 BINARY。<br>这些组合报 `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]` / `[DATATYPE_MISMATCH.DATA_DIFF_TYPES]`(IN 用 Spark 的原文 "Input to \`in\` should all be the same type, but it's [...]")。原先由原生转换其中一侧后执行。<br>其余组合仍按原规则 | `SparkExpressionAnalysis#analyzeComparison` 末尾、`#analyzeInPredicate`(`family`、`incompatible`) |
| **P31-26** BINARY 常量按字节比较 | 公共类型是 BINARY、且两侧都是常量时，比较两侧的 `hex()`:大写十六进制文本的字典序就是字节序，前缀更短的更小。<br>列不包，保留谓词下推与裁剪。<br>实测 `CAST('1' AS BINARY) = '1'` 为 true,`' ' > X'001F'` 为 true | 同上 |
| **P31-27** Spark 的字符串写法 | 隐式转成 STRING 时,BOOLEAN/DOUBLE/FLOAT 用 `spark_bool_to_string` / `spark_double_to_string` / `spark_float_to_string`。<br>覆盖 CASE、IF、coalesce、IN、array、map 和集合运算。<br>无 ANSI 时 `CAST(1 AS FLOAT) IN ('1')` 为 false(按 '1.0' 与 '1' 比较);ANSI 时为 true | `SparkExpressionAnalysis#sparkCast(Expr, Type, SparkSemantics)` |
| **P31-28** hour/minute/second 的字符串参数 | 先做 Spark 的 CAST AS TIMESTAMP(`spark_string_to_timestamp`):<br>• `hour('10:11:12')` 是 10(时刻按当天);<br>• ANSI 下 `hour('abc')` 报 CAST_INVALID_INPUT | `SparkExpressionAnalysis#analyzeFunctionArguments` |
| **P31-29** 集合运算与 IN 子查询的类型(**K**) | **集合运算(WidenSetOperationTypes):**每列按 `findWiderTypeForTwo` 从左到右折叠。操作数列的类型不同、且 Spark 的转换与原生不同时，给该操作数的输出表达式包 Spark 的 CAST。"不同"指两种情况：字符串转非字符串;BOOLEAN/FLOAT/DOUBLE 转字符串。<br>• ANSI:`'str' UNION ALL 1` 是 BIGINT,运行时报 CAST_INVALID_INPUT。原先由规划器插入的原生 CAST 转成 NULL。<br>• 非 ANSI:`1.0` 写成 `1.0`。<br>没有 wider 类型时报 `[INCOMPATIBLE_COLUMN_TYPE]`,4.2 带 SQLSTATE。原生找不到公共类型时也先给 Spark 的这条错误。<br>能改写的操作数只有查询块和 VALUES。其他操作数(如嵌套的集合运算)仍按原生转换。改写后给该操作数换一个新 Scope:`SELECT *` 与源关系共用 Field 对象，不能原地改类型。<br>**IN 子查询(InSubquery):**按 `findWiderCommonType` 给子查询列包 Spark CAST,左侧同样转换。ANSI 下 `1 IN (SELECT '1.0')` 报 CAST_INVALID_INPUT,本机 4.2 实测 | 新类 `SparkSetOperations`;`QueryAnalyzer#analyzeSetOperation` 两行钩子(`coerce`、`checkWider`);`SparkExpressionAnalysis#analyzeInSubquery` |
| **P31-30** `值 ± INTERVAL` | **第一个操作数检查:**数值/布尔/BINARY/复杂类型报 `[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] ... requires the "(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)" type`(P1-03 的 28 条)。原先转换成 DATETIME 得 NULL。<br>**DATE 的结果类型:**DATE 加减 YEAR/QUARTER/MONTH/WEEK/DAY 单位时，结果包成显式 `CAST(... AS DATE)`,时间部分始终是零点。显式 CAST 保证视图定义能保留这个类型。<br>链式单位逐个判断：`DATE + INTERVAL '1 2' DAY TO HOUR` 是 TIMESTAMP,与 Spark 一致。<br>解析器给链上每个节点都打快照 | `SparkDialectHooks#beforeVisit`(DATE 的类型在原生访问把它转成 DATETIME 之前读取：日期字面量在那里会变成 DATETIME 字面量);`SparkExprBuilder#buildIntervalArithmetic` |
| **P31-31** 一元正号(P1-03 的 20 条) | `+DATE/TIMESTAMP 字面量`、`+true`、`+X'..'`、`+map(...)`、`+array(...)`、`+named_struct/struct(...)` 不再丢掉正号，改成 Spark 调用 `positive(x)`,在分析期的操作数检查里报 UNEXPECTED_INPUT_TYPE。<br>`checkNumericOperand` 同时拒绝 BINARY 和复杂类型，对 `negative`、`-x`、`abs` 也生效(Spark 同样拒绝)。<br>列上的 `+c` 仍丢掉正号，已写进已知差异 | `SparkExprBuilder#unaryPlus`、`SparkFunctionRewriter#checkNumericOperand` |
| **P31-32** TIMESTAMP 的字符串 | 去掉小数部分末尾的零:`regexp_replace(CAST(ts AS STRING), '(\.[0-9]*[1-9])0+$\|\.0+$', '\1')`。集群核对了四种形态。<br>用于显式 `CAST(ts AS STRING)`、隐式转换(concat/`\|\|`/CASE/IN 等)、`length(ts)`、`concat_ws`/`instr` 等走 `sparkString` 的位置 | `SparkExpressionAnalysis#timestampString`;`SparkFunctionRewriter#rewriteCastStringSource`、`#sparkString`、`#rewriteLength` |
| **P31-33** lpad/rpad 的默认补位 | 两参形式改为 Spark 调用，在分析期按类型补第三参:BINARY 补 `unhex('00')`,其余补 `' '` | `SparkStringFunctions`(lpad/rpad);`SparkFunctionRewriter#rewriteDefaultPad`(`REWRITTEN_NAMES` 加 lpad、rpad) |
| **P31-34** unhex 与 to_binary | **unhex(x):**`if(length(unhex(p)) * 2 = length(p), unhex(p), NULL)`,其中 p 是补齐成偶数位的 x。原生遇非法字符返回空串，返回的字节数会变少，以此识别非法字符。实测 `unhex('-123')`、`unhex(' 12')` 为 NULL,`unhex('')` 为空串，`unhex(123)` 为 0x0123。<br>**to_binary(x, 'hex'):**补齐成偶数位。<br>**to_binary('', 'base64'):**空 BINARY,原生返回 NULL。<br>to_binary 遇非法输入时的 CONVERSION_INVALID_INPUT 留给 fix6(P1)。<br>unhex 移出 `PROVEN_EQUIVALENT` | `SparkStringFunctions#sparkUnhex`、`#evenHexDigits`、to_binary |
| **P31-35** ascii | 首字符的码点：把首字符的 UTF-8 字节用 `conv(hex(c), 16, 10)` 读成整数，按 2/3/4 字节解码；单字节和空串保留原生 ascii。结果 INT。<br>实测 `ascii('§')`=167、`ascii('÷')`=247、`ascii('×10')`=215。<br>ascii 移出 `PROVEN_EQUIVALENT` | `SparkStringFunctions#sparkAscii` |
| **P31-36** 纪元秒 | 新标记 `spark_seconds_to_timestamp`。数值参数的处理:<br>• 微秒数 `m = CAST(CAST(x AS DECIMAL(27,9)) * 1000000 AS BIGINT)`,截断同 Spark 的 `(x * 1e6).toLong`;<br>• 原生 days_add/seconds_add/microseconds_add 只收 INT,to_datetime 和 from_unixtime 在 1970 年以前为 NULL,所以把 m 拆成天、当天的秒、秒内微秒，从 UTC 纪元逐级加上;<br>• 最后 `convert_tz(..., '+00:00', current_timezone())` 换到会话时区，包括夏令时。<br>集群核对了 ±1230219000、1.23、0.1234567、-1.5,与 Spark 一致。年份超出 0000–9999 时为 NULL。<br>一参 to_timestamp/try_to_timestamp 的非数值参数仍走 `spark_string_to_timestamp(x, mode)`。<br>timestamp_seconds 的非数值参数报 UNEXPECTED_INPUT_TYPE,字符串和 NULL 例外。<br>原先用原生 from_unixtime:丢小数,1970 年以前为 NULL,一参 to_timestamp(数值)为 NULL | `SparkDateTimeFunctions`;`SparkFunctionRewriter#rewriteSecondsMarker` |
| **P31-37** array_join 的元素 | `array_join(array_map(x -> spark_cast_string_source(CAST(x AS STRING)), arr), sep[, nullRep])`。每个元素走方言的 CAST AS STRING 标记，字符串元素是恒等。<br>array_join 移出 `PROVEN_EQUIVALENT` | `SparkCollectionFunctions#sparkStringElements` |

**原生文件**只改了 `QueryAnalyzer#analyzeSetOperation`,加两行方言钩子，写法与已认可的钩子相同。只对带 `SparkSemantics` 的集合运算生效:
- `SparkSetOperations.coerce(node, outputTypes)`:在全部操作数分析完、建输出 Scope 之前调用;
- `SparkSetOperations.checkWider(...)`:在原生 "Incompatible return types" 之前调用。

## 3. P0 逐簇定性

| 簇 | 条数 | 定性 | 处理 |
|---|---:|---|---|
| P0-01 true != 0 | 24 | 主体是 BINARY 常量比较和 IN(promoteStrings、binaryComparison、inConversion 的 binary 行);另有 float/double IN string(非 ANSI)、array_join(bool) | P31-26、P31-27、P31-37 |
| P0-02 0123 != 2020 | 16 | 奇数位 unhex 返回空串后被补空格 | P31-34(+P31-33) |
| P0-03 false != 1 | 16 | 同 P0-01 | P31-26、P31-27 |
| P0-04 0000000000 != 2020202020 | 8 | BINARY 默认补位 | P31-33 |
| P0-05 rows 0 != 1 | 8 | `to_binary('', 'base64')` 4 条:空 BINARY | P31-34 |
| | | `to_binary('  ', 'utf8')` 4 条：值只有空白，工具读 Spark 输出时把这行当成空行;两侧的值相同(实测 Spark 为 2020) | 工具，不改 |
| P0-06 1.0 != 1 | 6 | CASE/IF 把 float/double 与 string 合并成 string | P31-27 |
| P0-07/08/12/17/19/35/36/37/39/40/43/44/45/46 | 42 | charvarchar:CHAR(n) 读出时补空格，加上没有 ORDER BY 时的行序 | 已知差异(第 4 节) |
| P0-09/10/11/21 | 16 | to_binary(hex) 奇数位;`'abc'` 补成 0x0ABC,含换行，所以 Spark 侧是 2 行 | P31-34 |
| P0-13/18 | 8 | BINARY 默认补位 | P31-33 |
| P0-14 | 4 | `try_to_timestamp(1)` | P31-36 |
| P0-15/47 | 6 | array_join 的 double/bool 元素 | P31-37 |
| P0-16/31 | 6 | DATE ± INTERVAL | P31-30 |
| P0-20 columns 3 != 4 | 4 | `'\n'`、`'\t'` 的值里带换行和制表符。方言转义正确，集群核对 `hex('\n')`=0A。是工具按行和列切分造成的 | 工具 |
| P0-22/34 | 4 | TIMESTAMP 的字符串 | P31-32 |
| P0-23..25 | 6 | hour/minute/second 的字符串参数 | P31-28 |
| P0-26 | 2 | ascii 码点 | P31-35 |
| P0-27..29 | 6 | timestamp_seconds 的负数和小数 | P31-36 |
| P0-30 | 2 | 集合运算里 double 转 string | P31-29 |
| P0-32/33 | 4 | timestampNTZ 文件设了 `spark.sql.timestampType=TIMESTAMP_NTZ`,带时区的 to_timestamp 要丢弃时区 | 已知差异,R3 |
| P0-38 | 2 | `unhex('-123')` | P31-34 |
| P0-41/42 | 4 | 4.2 文件先 `SET spark.sql.legacy.consecutiveStringLiterals.enabled=true`,再连写引号。方言拒绝这条 SET,随后的语句按默认处理(默认行为已对齐，同文件 791/799 行 match) | known:after-unsupported-conf |
| P0-48 | 1 | 结果集里 ARRAY<DOUBLE> 的写法(`e+18`) | 已知差异 |

合计 195 条：本批修 136 条；已知差异 47 条(charvarchar 42、结果集写法 1、NTZ 4);工具 8 条(P0-05 的 4 条、P0-20 的 4 条);after-unsupported-conf 4 条。

## 4. 已知差异(en/zh/ja 同步)

**Functions with Spark values 节，CAST AS STRING 一条补充:**
- 其他隐式字符串转换(CASE/IF/coalesce/IN/集合运算列/array_join 元素)用同样的文本;
- TIMESTAMP 转成字符串时去掉末尾的零。

**Known differences 节新增 4 条:**
1. `CHAR(n)` 值不补空格，包括 length、base64、比较，规避办法是 `rpad`;
2. 列上的一元正号;
3. 结果集里复杂类型的 DOUBLE 元素写法，规避办法是 `CAST(c AS STRING)`;
4. `TIMESTAMP_NTZ` 会话类型与 to_timestamp 中的时区。

## 5. 撤改项与测试

`P/plan-audit/toggle-fixes-p31.py` 新增 P31-25..37,每项的红用例在 `SparkB31Fix5Test`:

| 项 | off 的效果 | 红用例 |
|---|---|---|
| P31-25 | 不报错 | `comparisonWithoutACommonTypeIsBinaryOpDiffTypes`、`inWithoutACommonTypeIsDataDiffTypes` |
| P31-26 | 不包 hex | `binaryConstantsCompareTheirBytes` |
| P31-27 | 原生转换 | `implicitStringConversionWritesTheSparkString` |
| P31-28 | 原生函数 | `hourMinuteSecondOfAStringReadATimestamp` |
| P31-29 | 不调用 `coerce` / `checkWider` / `analyzeInSubquery` | `setOperationColumnsTakeTheSparkWiderType`、`setOperationOfASelectStarKeepsTheSourceTypes`、`inSubqueryComparesAtTheWiderType` |
| P31-30 | 不检查操作数，不转 DATE | `intervalArithmeticTakesADateOrATimestamp`、`dateKeepsItsTypeWithAnIntervalOfDays` |
| P31-31 | 正号照旧丢掉 | `unaryPlusOfANonNumericLiteralIsRejected` |
| P31-32 | 四处判断关闭 | `timestampStringDropsTheTrailingZerosOfTheFraction` |
| P31-33 | 补空格 | `defaultPadOfABinaryIsAZeroByte` |
| P31-34 | 原生 unhex/to_binary | `unhexAndToBinaryReadAnOddNumberOfDigits` |
| P31-35 | 原生 ascii | `asciiIsTheCodePointOfTheFirstCharacter` |
| P31-36 | 数值参数报错 | `numberIsSecondsSinceTheEpoch` |
| P31-37 | 原生元素写法 | `arrayJoinWritesTheSparkStringOfTheElements` |

`test/sql/test_spark_b31_fix5/T`:
- 覆盖 P31-25..37,两种 ANSI 设置，加上 4.2 的两条;
- 注释里的期望在本机 3.5.2、4.2.0 上逐条核对过;
- 用一个持久视图代替表，末尾删掉;
- 最后一行切回 `starrocks`。

本机检查:
- P31-1..37 整体与逐项 off→on 之后,sha 都不变，没有残留 REVERTED;
- 新增和改动的 Java 行不超过 120 列，没有 `{{`;
- 没有未使用的 import。

## 6. 请定夺

1. **原生缺陷**:`ConstantOperator#compareTo` 对 VARBINARY 一律返回 -1,所以 VARBINARY 常量的 `=`/`<`/IN 在 FE 折叠错误。默认方言也受影响：集群上 `select X'31' = X'31'` 为 0。方言只在常量两侧包 hex 规避。是否改原生(在 compareTo 里按无符号字节比较)，请定。
2. **集合运算的覆盖面**:只改写查询块和 VALUES 操作数。嵌套集合运算、带 ORDER BY 的子查询等其他操作数仍按原生转换。fix6 的 INCOMPATIBLE_COLUMN_TYPE 簇(56)回放后如果还剩，再看。

## 7. 留给 fix6

- P1 的其余簇:INCOMPATIBLE_COLUMN_TYPE 中 P31-29 没覆盖的部分、CONVERSION_INVALID_INPUT(含 to_binary 的非法输入)、CAST_INVALID_INPUT 等;
- P2 全部。

## 8. fe-ut 修复(N22,2026-12-20)

依据:b31fix5 的 fe-ut 共 455 个，结果 2 Failures、3 Errors(progress-b31.md 第 576 行起)。三处都直接在 port41 改，未编译。

1. **UnsupportedOperationException(3 个 Error,同一根因)**:
   - 根因:`SparkSetOperations.castColumn` 对 SELECT 的输出列表原地 `set`,而分析后的列表是 ImmutableList。
   - 修法：复制成 ArrayList 后再改，用 `SelectRelation#setOutputExpr` 换回去。VALUES 的每一行同样复制，再 `rows.set(i, ...)`;行的外层列表是 ValuesRelation 自己的 ArrayList。
   - 调用方核对过，没有谁依赖原列表对象被原地修改:
     - `coerce` 之后，`QueryAnalyzer#analyzeSetOperation` 只从 `leftChildScope` 取列名，类型取自 `outputTypes`;
     - `analyzeInSubquery` 之后，计划读的是 `SelectRelation#getOutputExpression`;
     - `SelectRelation` 的输出列表只在 `fillFromAnalyzeState` 时从 AnalyzeState 取一次，之后不再回读 AnalyzeState。
2. **`defaultPadOfABinaryIsAZeroByte`(`rpad(unhex('aabb'), 5)`)**:
   - 根因一:fix5 的 `sparkUnhex` 用的是原生 `unhex`,它返回 VARCHAR(functions.py 10314),不是 Spark 的 BINARY,所以补的是空格。
   - 根因二:它外层是 Spark 标记的 `if`。原生 if 没有 VARBINARY 签名，集群实测会落到 DECIMALV2(`select hex(if(true, cast('1' as binary), cast('2' as binary)))` 报 `Not support cast VARBINARY(-1) to DECIMALV2(9, 0)`)。
   - 修法:`sparkUnhex` 改为 `CASE WHEN 合法 THEN hex_decode_binary(p) END`。`hex_decode_binary` 是原生 unhex 的 VARBINARY 版，同一个 BE 实现(functions.py 10316)。集群核对过，原生 CASE 对 VARBINARY 正常:`hex(case when x > 0 then unhex(s) else null end)` 为 CC/NULL。
   - P31-34 中 to_binary(base64) 的 `iff` 也有同样问题，一并改成 CASE。撤改脚本 P31-34 的 on 串已同步更新，P31-1..37 整体和逐项 off→on 后 sha 都不变。
   - 用户写的 `if(c, binary, binary)` 是 fix6 的 P31-44(改成 CASE),合并时带入。
3. **`SparkFunctionAlignmentTest.testCastToStringOfOtherTypesKeepsTheStarRocksCast`(`cast(th as string)`)**:
   - 打破它的是 P31-32(显式 CAST 的 TIMESTAMP 字符串去掉末尾的零)，不是 P31-27。
   - 本机实测:`CAST(TIMESTAMP '1996-09-09 10:11:12.4' AS STRING)` 在 3.5.2、4.2.0 上，开关 ANSI 都是 `1996-09-09 10:11:12.4`。整秒值为 `10:11:12`,`.123450` 为 `.12345`。`cast(1.0d as string)` 为 `1.0`。
   - 集群上 StarRocks 原生 CAST 为 `1996-09-09 10:11:12.400000`。
   - 所以按实测保留 P31-32 的实现，改旧用例：从"保留原生 CAST"的列表里去掉 TIMESTAMP 来源，并在注释写明实测。TIMESTAMP 的 Spark 写法由 `SparkB31Fix5Test#timestampStringDropsTheTrailingZerosOfTheFraction` 覆盖。
   - 旧用例当年期望原生转换，是因为那时 TIMESTAMP 转字符串尚未对齐 Spark(fix5 之前只对齐了 BOOLEAN/DOUBLE/FLOAT)。

**checkstyle 预检**:
- 用仓库的 `fe/checkstyle.xml` 和 checkstyle 10.21.1(与 `puppycrawl.version` 相同)在本机直接跑，范围是 port41 全部改动和新增的 Java 文件(含两个测试),结果 "Audit done." 无违规。
- 跑法:`java -cp <checkstyle-10.21.1 及依赖> com.puppycrawl.tools.checkstyle.Main -c fe/checkstyle.xml <files>`。
