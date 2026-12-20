# 第 31 批 fix6:R2 余下的 P1(P1-04..13)与全部 P2(审计代理,2026-12-20)

依据:
- `audit-b31-R2.md` 第 2 节 P1-04..13、第 3 节 P2-01..20;明细在 port41 的 `b31/R2-p0p1.tsv`(未跟踪，只在 port41)。
- 协调者对 fix5(N19)的审查意见(N20):fix6 在单独 worktree 做，不搬回，不写 N 条目。

工作方式:
- worktree `port41-b31fix6`,分支 `feature/spark-sql-dialect-4.1-b31fix6`,起点 HEAD `cfe66de0da1`(N20)。
- 起点上叠了 port41 中 fix5 的未提交改动(只拷本批文件，不含 notes-b31.md 与 progress)。所以 `git diff cfe66de0da1` 里同时有 fix5(P31-25..37)和 fix6(P31-38..51)。
- 没有编译，没有提交。port41 没有动(期间它的 HEAD 已变为 `39adbb6afcc`,合并时再对)。
- 构建名 b31fix6。
- 每一簇都在本机 Spark 3.5.2 / 4.2.0 实测，开关 ANSI 各跑一次。
- 集群:
  - 只读对照为主。
  - 写操作只建过 `b31tmp_f6`、`b31tmp_f6m` 两个临时库(复现 P2-09/P2-18),都已 `drop ... force`,复查 `show databases like 'b31%'` 为空。
  - 没有跑非字面量百分比的 percentile。

## 1. 结论一览

| 簇 | 条数 | 处理 | 项 |
|---|---|---|---|
| P1-04 INCOMPATIBLE_COLUMN_TYPE | 56 | 已由 fix5 P31-29 覆盖(样本都是 num-bool、num-date/ts、str-bin、非 ANSI str-bool 等无公共类型的组合),本批不改 | — |
| P1-05 CONVERSION_INVALID_INPUT | 36 | 修 | P31-47 |
| P1-06 CAST_INVALID_INPUT | 22 | 修 21 条;集合运算 5 条已由 P31-29 覆盖;concat:13 未修(见第 4 节) | P31-40、P31-42 |
| P1-07 / P1-12 DECIMAL 精度 | 6+2 | 修 | P31-39 |
| P1-08 INVALID_NUMERIC_LITERAL_RANGE | 4 | 修 | P31-39 |
| P1-09 / P1-11 long overflow / Rounding necessary | 4+2 | 修 | P31-41 |
| P1-10 CAST_WITHOUT_SUGGESTION | 2 | 修 | P31-48 |
| P1-13 BINARY_OP_WRONG_TYPE | 1 | 修 | P31-49 |
| P2-01 常量 PARTITION BY | 40 | 修 | P31-45 |
| P2-02 / P2-13 / P2-14 MAP 键为 ARRAY | 27+2+2 | 原生限制，写入已知差异 | 文档 |
| P2-03 VectorizedInPredicate value not const | 11 | 修 | P31-43 |
| P2-04 timediff | 4 | 修(连带 timestampdiff/datediff 带单位) | P31-46 |
| P2-05 IF 的 BINARY | 4 | 修 | P31-44 |
| P2-06 / P2-07 encode 的 legacy 配置 | 4+4 | 配置项不支持，写入已知差异 | 文档 |
| P2-08 / P2-15 / P2-16 timestamp − string | 4+2+2 | 结果是 INTERVAL,已在文档(4.2 差异一节 "Spark interval result is not supported yet") | — |
| P2-09 ALTER TABLE ADD COLUMNS 的 NPE | 2 | 修 | P31-38 |
| P2-10 / P2-11 / P2-12 1..9999 年以外 | 2+2+2 | 原生类型范围，写入已知差异 | 文档 |
| P2-17 from_unixtime(NULL 时间, 'aa' 列) | 1 | 修 | P31-50 |
| P2-18 / P2-19 MSCK REPAIR TABLE | 1+1 | 已知差异(协调者已定，不改原生) | 文档 |
| P2-20 MEAN(timestamp) | 1 | 修 | P31-51 |

## 2. 改动

| 项 | 内容 | 位置 |
|---|---|---|
| P31-38 | `ALTER TABLE ADD COLUMNS` 传空 properties。原先传 null,执行时 schema change 读 size 抛 NPE。集群复现过：建表后 `add columns (d char(5))` 和 `(e string)` 都报 `Map.size() because "m" is null` | `SparkStatementBuilder#visitAddTableColumns` |
| P31-39 | 十进制字面量的精度为 `max(precision, scale)`,超过 38 报 DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION(原先退成 DOUBLE)。3.5 的 BD 后缀包成 `_LEGACY_ERROR_TEMP_0061`。FLOAT/DOUBLE 字面量超出类型范围报 INVALID_NUMERIC_LITERAL_RANGE,4.2 带 SQLSTATE(原先读成无穷) | `SparkExprBuilder#decimal`、`#checkedFloating` |
| P31-40 | 数值、BOOLEAN 转 TIMESTAMP 按纪元秒(复用 P31-36 的拆分)。DOUBLE/FLOAT 的 NaN/无穷：非 ANSI 和 TRY_CAST 为 NULL,ANSI 为 CAST_INVALID_INPUT。ANSI 下 BOOLEAN 报 CAST_WITH_CONF_SUGGESTION。挂在 beforeVisit,因为原生 visit 会先拒绝 DECIMAL 源 | `SparkFunctionRewriter#numberCastToTimestamp`、`SparkDialectHooks#beforeVisit` |
| P31-41 | timestamp_seconds 的报错：整数超出 ±9223372036854 报 `long overflow`;DECIMAL 有微秒以下的小数报 `Rounding necessary`,超出 long 报 `Overflow`;浮点的 NaN/无穷为 NULL。用 `raise_error`(参数在不报错的行上为 NULL) | `SparkFunctionRewriter#timestampSeconds`、`#raiseUnless` |
| P31-42 | Spark 对 STRING 参数的隐式转换(ANSI 严格)，用于 from_unixtime 的时间、next_day/trunc 的日期、left/right/lpad/rpad 的长度、sha2 的位数。前三个用解析期标记 `spark_implicit_cast`,在 beforeVisit 换成值本身或 Spark 转换，非字符串参数保持原样;后两类在 `analyzeFunctionArguments` | `SparkFunctionRewriter#implicitCast`、`#implicitCastValue`、`SparkExpressionAnalysis` |
| P31-43 | IN 列表里有含 `spark_*` 函数的常量项(如 `CAST(1 AS DECIMAL(10,0))` 变成 spark_cast_decimal)时，在任意 ANSI 设置下改写为 OR 形式。原生 IN 在 BE 报 value not const | `SparkFunctionRewriter#rewriteInPredicate` |
| P31-44 | 分支有 BINARY 的 `if` 改成带 Spark 语义的 CASE。原生 if 没有 VARBINARY 签名，会落到 DECIMAL。非 ANSI 下 string 与 binary 仍报 DATA_DIFF_TYPES(Spark 同) | `SparkDialectHooks#beforeVisit`、`#isBinaryIf` |
| P31-45 | 窗口的常量 PARTITION BY 键直接去掉。常量 ORDER BY 键：聚合函数、默认框或包含当前行的 RANGE 框时，去掉 ORDER BY 与框(所有行互为同级行，结果是整个分区)。排名/偏移类函数和 ROWS 框保留原生报错 | `SparkExprBuilder#buildOver`、`#holdsEveryPeer`、`#isConstantWindowKey` |
| P31-46 | `timestampdiff`/`datediff`/`date_diff(unit, a, b)` 的语法规则原先是 unsupported,4.2 的 `timediff` 原先未实现。MICROSECOND..WEEK 用 `spark_timestamp_to_micros` 之差整除;MONTH/QUARTER/YEAR 用 `months_diff`(集群核对:18/-18/0/1/-2,与 Spark 一致)整除 3/12。带引号的单位报 INVALID_PARAMETER_VALUE.DATETIME_UNIT | `SparkExprBuilder#visitTimestampdiff`、`SparkExprs#timestampDiff`、`SparkDateTimeFunctions` |
| P31-47 | to_binary 对非法 hex/base64 在四种模式下都报 CONVERSION_INVALID_INPUT,4.2 带 SQLSTATE。base64 合法性用 UnBase64.isValidBase64 的等价正则(集群逐条核对 15 个样本)。一参 to_binary 默认 hex | `SparkStringFunctions#checkedBinary`、`SPARK_BASE64` |
| P31-48 | 标量 CAST 成 ARRAY/MAP/STRUCT 报 CAST_WITHOUT_SUGGESTION,CAST 与 TRY_CAST、开关 ANSI 都一样;NULL 可以转。在 beforeVisit 检查，避免原生先报别的错 | `SparkFunctionRewriter#checkScalarToComplex` |
| P31-49 | ANSI 下 `pmod` 两个操作数都是 STRING 时报 BINARY_OP_WRONG_TYPE。非 ANSI 仍转 DOUBLE(0.0) | `SparkFunctionRewriter#rewritePmod` |
| P31-50 | `from_unixtime(t, 列)`:时间为 NULL 的行换一个合法格式，避免 BE 先校验格式报错。只在格式不是字面量、或时间是 NULL 字面量时包;常量格式不变(Spark 的常量格式器只建一次) | `SparkDateTimeFunctions` |
| P31-51 | `avg`/`mean` 的 TIMESTAMP 参数改为纪元秒(含小数)的 DOUBLE 平均。DATE 照旧报错(Spark 同) | `SparkFunctionRewriter#rewriteAvg` |

附带:
- P31-34 的 to_binary 两行随 P31-47 改写，撤改脚本里 P31-34 的 on/off 串同步更新，逐项开关已核对。
- `Accepted semantic differences` 里旧的 timestamp_seconds 条目已过时(fix5 P31-36 之后)，改成只剩 `timestamp_millis`/`timestamp_micros` 不可用，并写明 DECIMAL 小数超过 9 位先舍入。

## 3. 实测要点(3.5.2 / 4.2.0,开关 ANSI)

- **类型规则**:与版本无关，只随 ANSI 变。差异只在报错文本:4.2 带 SQLSTATE;3.5 对 BD 字面量用 `_LEGACY_ERROR_TEMP_0061` 包一层。
- **CAST(数值 AS TIMESTAMP)**:结果是纪元秒(`1.5D` 为 00:00:01.5)，两种 ANSI 设置相同。
  - inf/nan:非 ANSI 为 NULL,ANSI 为 CAST_INVALID_INPUT。
  - boolean:非 ANSI 为 1 微秒;ANSI 为 CAST_WITH_CONF_SUGGESTION。
  - 1e20d:Spark 饱和到 +294247 年，方言为 NULL(见第 4 节)。
- **timestamp_seconds**,四种模式都报错:
  - `1230219000123123` 和 `9223372036855` 报 long overflow;
  - `0.1234567` 报 Rounding necessary;
  - DECIMAL `9223372036855` 报 Overflow;
  - `9223372036854.775807` 可以算出。
- **from_unixtime/next_day/trunc/sha2/left/lpad**:ANSI 下 STRING 参数非法时报 CAST_INVALID_INPUT,非 ANSI 为 NULL。
- **timestampdiff**:
  - MONTH 依次为 18、-18、0、1、-2;
  - QUARTER 为 -6;
  - HOUR(12:30→11:00)为 -1;
  - SECOND(date 对 23:59:59)为 -1;
  - DAY 为 365;
  - MILLISECOND(0.0015→0)为 -1。
  - 4.2 golden 里 timediff 的四条也一致。
- **mean(ts)**:1.5 与 3 秒(Asia/Taipei)为 -28797.75;DATE 报 UNEXPECTED_INPUT_TYPE。
- **T 文件**:3.5.2 和 4.2.0 上逐条跑过非 ANSI 段，期望一致。4.2 的 `long overflow`/`Rounding necessary` 也报错，以 QueryExecutionException 包装。

## 4. 未修或部分修

1. **concat:13(4.2 ANSI)**:
   - 现象：`string_array || int_array` 在 ANSI 下，Spark 按 `array<bigint>` 严格转换元素并报 CAST_INVALID_INPUT。
   - 方言做法：当前按 array_concat 原生合并。
   - 修法：要做元素级的严格转换，需要 array_map 加 Spark 转换。改动面较大，单条样本，建议留 R3。
   - 同文件 3.5 的另一条(行 90)是 DOUBLE 元素的结果集文本，已在 fix5 的已知差异("Text of an ARRAY, MAP, or STRUCT column")里。
2. **常量窗口 ORDER BY 的其余形态**:排名/偏移类函数、ROWS 框，仍是原生报错，已写入已知差异。R2 的 40 条样本都是 `COUNT(*) ... PARTITION BY 1 ORDER BY cast(...)`,带或不带 `RANGE BETWEEN CURRENT ROW AND 1 FOLLOWING`,都属于已修的形态。
3. **数值转 TIMESTAMP 超出 long 微秒**:Spark 饱和到 +294247 年，方言为 NULL(DATETIME 本来也表示不了)。未写文档，已被 "1..9999 年以外" 一条涵盖。
4. **timestamp_seconds 的 DECIMAL 小数超过 9 位**:先转 DECIMAL(27,9) 再判断，所以 `Rounding necessary` 按舍入后的值判断。已写入文档。
5. **报错文本**:CAST_WITHOUT_SUGGESTION 的目标类型按 StarRocks 写法输出(ARRAY<VARCHAR(65533)>)。已写入文档。sqlExpr 用 `CAST(x AS T)` 形式。本机 spark-sql 对字面量源只显示值本身，错误类一致。

## 5. MSCK REPAIR TABLE(已定)

P2-18/19 按协调者定夺归已知差异，不改原生(文档条目见第 6 节)。

## 6. 已知差异(en/zh/ja 同步)

改写的条目:
- `timestamp_seconds and numeric to_timestamp` 改为 `timestamp_millis and timestamp_micros`。

新增于 Known differences 末尾，共 6 条:
- 方言保留的常量窗口排序键;
- StarRocks 表的 MSCK REPAIR TABLE / RECOVER PARTITIONS;
- 1..9999 年以外的日期与时间戳;
- MAP 键为 ARRAY/MAP/STRUCT(规避办法 `map(to_json(array(1)), 1)` 已在集群核对;STRUCT 键同样不支持，已从规避办法里去掉);
- 4.2 的 `spark.sql.legacy.javaCharsets` / `codingErrorAction` 下的 encode;
- CAST 到复杂类型报错中的类型名。

fix5 已写的条目(CHAR 不补空格、一元正号、复杂类型文本、TIMESTAMP_NTZ)未重复。

## 7. 撤改项与测试

`P/plan-audit/toggle-fixes-p31.py`:
- 新增 P31-38..51(新增文件常量 `DATETIMES`);
- 更新 P31-34 的两组字符串。

红用例都在 `SparkB31Fix6Test`:

| 项 | off 的效果 | 红用例 |
|---|---|---|
| P31-38 | properties 为 null | `addColumnsHasProperties` |
| P31-39 | 不检查精度/范围 | `decimalLiteralAboveThePrecisionIsRejected`、`floatingLiteralOutsideItsRangeIsRejected` |
| P31-40 | 原生转换 | `numberCastToTimestampIsSecondsSinceTheEpoch` |
| P31-41 | 不报错 | `timestampSecondsRaisesOnOverflowAndRounding` |
| P31-42 | 不做 Spark 隐式转换 | `stringArgumentTakesSparksImplicitCast` |
| P31-43 | 原生 IN | `inListWithASparkFunctionConstantIsAnOrForm` |
| P31-44 | 原生 if | `ifOfBinaryValuesIsACase` |
| P31-45 | 常量键保留(原生报错) | `constantWindowKeysAreDropped` |
| P31-46 | unsupported / 未实现 | `timestampdiffCountsTheUnits` |
| P31-47 | 不报错 | `toBinaryRaisesForMalformedInput` |
| P31-48 | 不检查 | `scalarCastToAComplexTypeIsRejected` |
| P31-49 | 不检查 | `pmodOfTwoStringsIsRejectedWithAnsi` |
| P31-50 | 不包格式 | `fromUnixtimeOfANullTimeSkipsThePattern` |
| P31-51 | 原生 avg 报错 | `averageOfATimestampIsTheEpochSeconds` |

`test/sql/test_spark_b31_fix6/T/test_spark_b31_fix6`:
- 覆盖 P31-38..51,两种 ANSI 设置，再加 4.2 的 timediff;
- 注释里的期望，在本机 3.5.2 和 4.2.0 上逐条核对过;
- P31-38 建一张 `replication_num=1` 的表，用完删掉;其余用持久视图，末尾删掉;
- 最后一行切回 `starrocks`。

本机检查:
- P31-1..51 整体 off→on、逐项 off→on 之后，`git diff cfe66de0da1 -- fe` 的 sha 都不变;每项 off 都会改变 sha;
- 所有 off 串唯一，互不为子串，也不是任何 on 串的子串;没有残留 REVERTED;
- 新增和改动的 Java 行不超过 120 列，没有 `{{`。

撤改脚本健康检查顺带发现几处旧项的 on 串在当前树中已不存在(fix6 之前就如此，与本批无关):
- `toggle-fixes-d.py` D1;
- `toggle-fixes-e.py` E5(出现 2 次);
- `toggle-fixes-p.py` P7;
- `toggle-fixes-q.py` Q6(fix5 改了 `checkNumericOperand` 后失效，port41 现状同样如此)。

本批原先碰到的两处已经避开(DT10 的 exponent 行、Z9 的 `if (precision > MAX_DECIMAL_PRECISION)`)。

## 8. 合并说明

- 本批改到的文件与 fix5 重叠:SparkDialectHooks、SparkExprBuilder、SparkExpressionAnalysis、SparkFunctionRewriter、SparkStringFunctions、SparkDateTimeFunctions、三份文档、toggle 脚本。
- 新增：只在本批改的 SparkStatementBuilder、SparkExprs,以及 SparkB31Fix6Test、T 文件、本文件。
- 三方合并的基为 `cfe66de0da1` + fix5 拷贝。以 port41 版本为准的文件，按协调者指定处理。

## 9. 合并进 port41(2026-12-20)

port41 HEAD 为 `67d5b4435ea`(fix5 的 5 个提交)。合并方式是逐文件三方合并。

**取 fix6 版本的文件**:
- 判据:port41 上 fix5 之后没再改过，与 fix6 的差异只含 fix6 自己的改动(逐文件 diff 核对过);
- 文件:SparkDialectHooks、SparkExprBuilder、SparkExpressionAnalysis、SparkStatementBuilder、SparkDateTimeFunctions、SparkExprs、SparkFunctionRewriter、docs en/zh/ja;
- 新增文件:SparkB31Fix6Test、`test/sql/test_spark_b31_fix6/T`、本文件。

**以 port41 为准的文件**(不覆盖):
- SparkSetOperations(N21 的 ordinal、N22 的 castColumn);
- SparkB31Fix5Test、SparkFunctionAlignmentTest;
- audit-b31-fix5.md;
- classify.py、expected/*.tsv、notes、progress。

**手工合并的文件**:
- SparkStringFunctions:
  - 在 port41 版本(N22:unhex 为 `CASE ... hex_decode_binary`,base64 为 CASE)上重放 P31-47;
  - `checkedBinary` 的外层也改用 CASE,因为结果是 VARBINARY,原生 if 没有 VARBINARY 签名，不再依赖 P31-44 的钩子。
- toggle-fixes-p31.py:
  - 以 fix6 版本为底(fix5 部分与 port41 只差 P31-34);
  - P31-34 的 base64 串、P31-47 的 on 串按合并后的代码更新。

**其他**:
- SparkB31Fix6Test:88 的数组初始化续行缩进改为 16 列。
- 合并后，fix6 worktree 中所有改动的文件都与 port41 逐一对比过，差异只有上面列出的几处。

**检查**:
- checkstyle:用仓库 `fe/checkstyle.xml` 加 checkstyle 10.21.1,对 cfe66de0da1 以来全部改动和新增的 Java 文件(15 个)跑了一遍，无违规。
- 撤改:P31-1..51 整体 off→on、逐项 off→on 之后，`git diff HEAD -- fe` 的 sha 都不变;每项 off 都会改变 sha。

## 10. timestampNTZ 的 `to_timestamp(1)`(N23 第 2 条，已知差异)

本机实测(3.5.2 与 4.2.0 一致):
- **默认设置**:
  - `to_timestamp(1)`、`try_to_timestamp(1)`、`timestamp_seconds(1)`、`CAST(1 AS TIMESTAMP)` 都是纪元秒(Asia/Shanghai 下为 `1970-01-01 08:00:01`),`to_timestamp(1.5)` 带小数;
  - 两种 ANSI 设置相同;
  - 方言(P31-36、P31-40)与此一致。
- **`spark.sql.timestampType=TIMESTAMP_NTZ`**:
  - `to_timestamp(1)`、`to_timestamp(1.5)` 非 ANSI 为 NULL,ANSI 为 CAST_INVALID_INPUT;
  - `try_to_timestamp(1)` 为 NULL;
  - `CAST(1 AS TIMESTAMP)` 报 DATATYPE_MISMATCH.CAST_WITHOUT_SUGGESTION;
  - `timestamp_seconds(1)` 仍是纪元秒，类型为 timestamp;
  - `typeof(to_timestamp(1))` 为 timestamp_ntz。

结论:
- 回归只出现在 TIMESTAMP_NTZ 会话类型下。fix5 之前方言恰好返回 NULL,与 NTZ 下的 Spark 巧合一致，与默认设置下的 Spark 不一致。
- 方言没有 TIMESTAMP_NTZ 会话类型:`spark.sql.timestampType` 不进 SparkSemantics,`TIMESTAMP` 是会话本地类型。这已经是 fix5 的已知差异条目。
- 要按 NTZ 区分，需要新增会话变量，并把它带进语义快照，不属于本批范围。
- 所以这 4 行归入已有的 "TIMESTAMP_NTZ session type" 条目(en/zh/ja 已补充数值的情况，包括 `CAST(1 AS TIMESTAMP)` 在 NTZ 下被拒绝),不加撤改项。
- 重放分类时，这 4 行按该已知差异归类。

## 11. fe-ut 修复(N25,2026-12-20)

依据:b31fix6 的 fe-ut 共 470 个，结果 5 Failures、2 Errors(progress-b31.md 第 649 行起)。全部直接在 port41 改，未编译。三条旧用例都没有改，改的是实现。

**新用例 SparkB31Fix6Test**
1. **`decimalLiteralAboveThePrecisionIsRejected`**:
   - 原因：用例本身写错了。`12345678901234567890123456789012345678.0` 是 38 位整数加 1 位小数，精度为 39。本机 3.5.2 和 4.2.0 都报 `Decimal precision 39 exceeds max precision 38.`,方言在解析期报同样的错。
   - 修法：这一条改用 `analyzeFail` 断言;合法样本换成 `1234567890123456789012345678901234567.0`,Spark 两个版本都是 `decimal(38,1)`。
2. **`ifOfBinaryValuesIsACase`**:
   - 原因:`SparkTypeCoercion` 认为 `VARBINARY(1048576)`(列)与 `VARBINARY`(字面量 X'01')没有公共类型。Spark 的 BINARY 本来没有长度。
   - 新撤改项 **P31-52**:在 `tightestCommonType` 里，两个 BINARY 的公共类型为不定长的 VARBINARY。
   - 集群核对：原生 CASE 中 `cast(... as varbinary(10))` 与 `X'01'` 混用正常,hex 为 61/01。
3. **`toBinaryRaisesForMalformedInput`**:
   - 原因：断言片段与实际渲染不符。消息是字符串字面量，渲染时单引号写成 `\'`,所以要找 `HEX\') cannot be converted`。已改断言。
   - hex 校验语义核对：校验用的是原生 `unhex`,返回 VARCHAR,`length` 是字节数;只有结果值用 `hex_decode_binary`(VARBINARY)。集群实测:
     - `length(unhex(p))*2 = length(p)` 对 `0abc`、`ff`、`e4b8ad`、`FF00`、空串为 1;
     - 对 `GG`、`0g` 为 0;
     - 合法与非法两类都对。

**旧用例**
4. **`testFormattingTakesThePolicy`、`testFromUnixtimeWithPatternUsesSparkFunction`**:
   - `td` 是 BIGINT 列。这两个用例检查的是解析树，解析期不知道参数类型，所以 P31-42 的标记出现在了解析树里。判定为实现问题。
   - 修法:from_unixtime 的时间参数、next_day 的起始日期不再在解析期包标记，改到 `SparkExpressionAnalysis#analyzeFunctionArguments` 里处理(`spark_from_unixtime`、`next_day` 两个 case):只有 STRING 参数才做 Spark 转换，其他类型不动。
   - 解析树恢复为 `spark_from_unixtime(td, ...)`,旧用例不改。
   - 撤改项 P31-42 增加对应的一组 on/off 串。
   - trunc 外层是 CAST,不是 Spark 调用，所以仍用解析期标记，分析时去掉;P31-50 的 NULL 判断也保留标记。
5. **`testAListOfValidStringConstantsKeepsTheInPredicateInAnsi`**:
   - 原因:P31-43 的条件太宽，把会被前端折叠的 `spark_string_to_*` 常量也算了进去。
   - 修法：只在常量项含 `spark_cast_decimal` 时改成 OR。这是 P2-03 实际出现的、前端不折叠的形态，样本 `CAST(1 AS DECIMAL(10, 0))` 走的就是它。
   - 字符串常量列表恢复为 IN,旧用例不改。
6. **`testInBetweenAndSimpleCaseOfNaN`**:
   - 原因：同第 5 条。`cast('NaN' as double)` 是 `spark_string_to_double`,被 P31-43 改成了 OR,结构变成 `(tf != tf) OR (tf = 1.0)`。NaN 的比较语义本身没变(仍用 `tf != tf` 判断 NaN)，变的只是形态。
   - 第 5 条修好后恢复为原来的一个 IN 加 NaN 判断，旧用例不改，断言没有放宽。

**检查**:
- checkstyle:用仓库 `fe/checkstyle.xml` 加 checkstyle 10.21.1,对 cfe66de0da1 以来全部改动和新增的 16 个 Java 文件跑了一遍，无违规。
- 撤改:P31-1..52 整体 off→on、逐项 off→on 之后 sha 都不变;每项 off 都会改变 sha;所有 off 串唯一，互不为子串。

## 12. P31-50 改到分析期(N26,2026-12-20)

**问题**:fe-ut 重跑后只剩一个失败,`SparkDateTimeFormatAlignmentTest.testFromUnixtimeWithPatternUsesSparkFunction:280`。
- 用例检查的是解析树。格式是列时，旧写法在解析期就包上了 `if(spark_implicit_cast(td,'bigint') IS NULL, ...)`,而且留下了标记。

**结论：按 Spark 语义，可空列也需要包装**。本机 3.5.2、4.2.0 实测，ANSI 开关结果相同:
- `from_unixtime(n, a)`,n 为 NULL 的 BIGINT 列、a 为 `'aa'`:两行都是 NULL,不报错;
- 同一视图中 n = 1 的行:报 `INCONSISTENT_BEHAVIOR_CROSS_VERSION.DATETIME_PATTERN_RECOGNITION`;
- R2 样本 `from_unixtime('2018-01-01', a)`:字符串转不成 BIGINT,Spark 为 NULL。

所以只在 NULL 字面量时包装是不够的。

**修法**:改到分析期做，解析树不再变。
- 新增 `SparkFunctionRewriter#guardPatternOfNullTime`,由 `SparkDialectHooks#beforeVisit` 调用，作用于 Spark 标记的 `spark_from_unixtime`。
- 包装条件:
  - 格式不是常量，或时间是 NULL 字面量;
  - 并且时间不是数字字面量(数字字面量不会是 NULL)。字符串字面量仍要包装，例如 `'2018-01-01'`。
- 包装形态:`if(t IS NULL, 'yyyy-MM-dd HH:mm:ss', a)`。t 是 STRING 时先按 Spark 规则转成 BIGINT,不再用标记。
- 效果：解析树恢复为 `spark_from_unixtime(td, ta)`,旧用例不改，也不留标记。
- 代价：只在格式是列时，每行多一次 IS NULL 判断和一次 if;格式是常量(常见情形)时不变。
- 解析期的旧包装和 `SparkDateTimeFunctions` 中不再用的 import 已删除。
- 撤改脚本 P31-50 的 on 串改到 `guardPatternOfNullTime`。

**检查**:
- checkstyle 无违规;
- P31-1..52 整体与逐项 off→on 之后 sha 都不变;
- off 串唯一，互不为子串。
