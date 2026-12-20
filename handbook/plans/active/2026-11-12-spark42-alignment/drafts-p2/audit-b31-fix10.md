# 第 31 批 fix10:R5(postgreSQL)的修复(审计代理,2026-12-20)

**工作环境**
- 独立 worktree `port41-b31fix10`,分支 `feature/spark-sql-dialect-4.1-b31fix10`,从 port41 HEAD `31d87768d75` 开出。
- 起点：合并了 fix9 之后的 port41 工作树状态，拷入的是 fix9 的文件。
- 未编译、未提交;构建名 b31fix10,撤改项 P31-76..83。
- 只含 fix10 自身改动的补丁(以合并 fix9 后的 port41 为底，9 个文件)存在审计代理的 scratch 里，合并时由我按逐文件对比的方式叠加。

**实测与核对**
- 期望值：本机 Spark 3.5.2/4.2.0 实测，ANSI 开/关四种组合;另外读了两个版本的 golden 文件和 `SQLQueryTestSuite.scala`。
- 集群(b31fix8):新改写形式先用原生等价写法跑过。临时库 `b31tmp_f10` 已用 force 删掉，复查 `show databases like 'b31tmp%'` 为空。

## 1. 结论一览

| 项 | 簇(R5 位置) | 处理 |
|---|---|---|
| P31-76 | 日期/时间戳字面量 `epoch/now/today/yesterday/tomorrow`(约 36 条 P2;另有 blocked 的 `timestamp:1`,挡住 10 条) | 已修 |
| P31-77 | `date '4714-11-24 BC'`(4 条)这类 DATE 字面量的形状 | 已修 |
| P31-78 | LIKE ... ESCAPE 的 INVALID_FORMAT.ESC_IN_THE_MIDDLE(strings:54-61,16 条) | 已修 |
| P31-79 | `(NULL AND NULL)`、`(NULL OR NULL)` 报 BINARY_OP_DIFF_TYPES(aggregates_part2:9,10,4 条) | 已修 |
| P31-80、P31-81 | `div(...)` 函数没有;DECIMAL 的 div 不精确(numeric:560-566,8 条) | 已修 |
| P31-82 | window `last` 的 P0(window_part1:17) | 已修语义(同一组同序行取同一个值);Spark 在并列行里取哪一行本身不确定，见第 3 节 |
| P31-83 | `EXCEPT (((SELECT ... ORDER BY ... LIMIT 1)))` 少了 LIMIT(union:51,2 条) | 已修 |
| 工具 | postgreSQL 目录的 ANSI 设置、测试 UDF、行尾空白、反斜杠转义、`#x` 规范化、块注释、TRUNCATE、限定名 | 交实施会话，见第 4 节 |
| R6 | INSERT 的存储赋值转换(60 条 P2 加若干 P0)、RANGE 值偏移窗口框、grouping() 用在 ORDER BY 里等 | 见第 5 节 |

## 2. blocked 的 12 条挡路语句

| 挡路语句 | 定性 | 处理 |
|---|---|---|
| `create_view:21` `CREATE TABLE temp_view_test.base_table ...` | 工具:qualified name 被跳过 | 第 4 节 T8 |
| `timestamp:1` `INSERT ... (timestamp'now')` | 方言：不支持特殊值 | P31-76 已修 |
| `create_view:118/120/145` 括号关系的别名(`(tt2 natural join tt3) j`) | 方言：已在文档里列为不支持("alias of a parenthesized relation") | R6(见第 5 节) |
| `strings:72` `insert ... repeat('1234567890',10000)` | 写入路径：长字符串被过滤 | R6(与 INSERT 存储赋值一起) |
| `create_view:25/37/41/43/45` | `base_table` 没建出来的连带 | 随 T8 |
| `with:33` `CREATE VIEW ... WITH RECURSIVE` | 方言不支持递归 CTE(4.2 语法) | R6 |

## 3. 修复

**P31-76 日期/时间戳字面量的特殊值**
- Spark 规则(两个版本的 `DateTimeUtils` 一样):
  - `epoch`、`now`、`today`、`yesterday`、`tomorrow`,不区分大小写，两端可以有空白;
  - 后面可以隔空白带一个时区：时区要能解析，但不使用;`now` 不能带时区。
- 实测结果:
  - 会话时区 Asia/Taipei;`timestamp 'tomorrow EST'` 是本地次日 0 点;
  - `timestamp 'epoch UTC'` 是 `1970-01-01 08:00:00`;
  - `date 'now EST'`、`timestamp 'epoch xyz'` 报 INVALID_TYPED_LITERAL。
- 实现(`SparkExprBuilder#specialDateTimeValue`):
  - 值取语句开始时刻(`ConnectContext#getStartTimeInstant`,截到微秒)在会话时区下的值，与 `current_date()`/`now(6)` 折叠用的是同一时刻;
  - TIMESTAMP 和 TIMESTAMP_LTZ 的 epoch 是 UTC 零点换到会话时区;TIMESTAMP_NTZ 的 epoch 是 `1970-01-01 00:00:00`。
- 残余:`date 'today' - date 'tomorrow'` 这类(date:48-53),Spark 的 postgreSQL 套件打开了 `LEGACY_INTERVAL_ENABLED`,显示为 `-1 days`;方言给的是 INTERVAL DAY,两边显示不同，归 known(只在这个套件里出现)。

**P31-77 DATE 字面量的形状**
- Spark 的 `stringToDate` 规则(两个版本一样):
  - 先去掉两端 ≤ 空格的字符;可选正负号;年 4 到 7 位;
  - 然后可选 `-[m]m`、`-[d]d`;日之后遇到空格或 `T` 就结束，后面的内容忽略;
  - `yyyy` 和 `yyyy-[m]m` 必须正好到串尾。
- 实测:
  - `date '2020'` 是 2020-01-01,`'2020-02'` 是 2020-02-01;
  - `'2020-01-01 garbage'` 是 2020-01-01,`'4714-11-24 BC'` 是 4714-11-24,`' +2020-1-1T99 '` 是 2020-01-01;
  - `'20200101'`、`'2020-01 x'`、`'2020-02-30'`、`'2020-01-01x'` 无效。
- 原来的实现:用 StarRocks 的 `parseStrictDateTime`,接受 `20200101` 和两位年份，拒绝 `2020`、`2020-02` 以及带尾巴的写法。
- 年份在 0000 至 9999 之外的(负年份，或像 `+5874897-12-31` 这样 Spark 接受的)仍报无效字面量，因为 StarRocks 的 DATE 存不下，归 known(date:44,45,4 条);`make_date(-44, 3, 15)` 同理。

**P31-78 LIKE 的转义检查**
- Spark 规则(`StringUtils.escapeLikeRegex`):
  - 字面量模式里，转义字符只能放在 `_`、`%` 或它自身之前，也不能在末尾;
  - 默认转义字符是反斜杠，同样要检查;
  - 两个版本、ANSI 开关下都在分析期报错;
  - format 用 toSQLValue 写出，反斜杠显示成两个(`'a\\b'`);4.2 带 ` SQLSTATE: 42601`。
- 实现(`SparkExprBuilder#checkLikePattern`):显式 ESCAPE、默认反斜杠、LIKE ANY/ALL 的每个字面量模式都检查;模式不是字面量时不检查(Spark 在运行时报错)。
- 已有测试:`SparkQueryExtTest#testLikeEscape` 里的 `'a\\b#%' escape '#'` 合法(反斜杠不是转义字符),不受影响;全仓 T 文件里没有反斜杠后跟其他字符的 LIKE 模式。

**P31-79 两个 NULL 的 AND/OR**
- Spark 行为:And/Or 的 ImplicitTypeCasts 把 NullType 转成 BOOLEAN。实测 `(null and null) is null` 和 `(null or null) is null` 为 true,类型是 boolean,四种组合一样。
- 修法：两侧都是 NULL 时转成 BOOLEAN;`null and 1` 仍报 BINARY_OP_DIFF_TYPES("VOID" 和 "INT"),与 Spark 一致。

**P31-80 div 函数 / P31-81 DECIMAL 的 div**
- Spark 的 FunctionRegistry 里有 `div`,即 IntegralDivide。
- 实测(四种组合都一样):
  - `div(999999999999999999999, 10^21)` = 0,`div(-9999999999999999999999, 10^21)` = -9;
  - `div(70.0, 70)` = 1,`div(-7.5, 2)` = -3,类型为 bigint;
  - `div(7.5, 0)`:ANSI 下报 DIVIDE_BY_ZERO,非 ANSI 下为 NULL;
  - 三个参数时报 WRONG_NUM_ARGS。
- 原来的问题:
  - `div(...)` 报 No matching function;
  - 运算符 `a div b` 遇到 DECIMAL 走原生运算，原生按 DOUBLE 计算，第一例得 1、第二例得 -10。
- 修法:
  - P31-80:`div(a, b)` 就是 `div` 运算符;
  - P31-81:`(a - a % if(b = 0, 1, b)) / b` 用 Spark 的 DECIMAL 余数、减法和除法求出精确商，再转成 BIGINT;
  - 除数为 0 时，除法按 Spark 规则在 ANSI 下报 DIVIDE_BY_ZERO,非 ANSI 下为 NULL。
- 集群验证(原生等价写法，方言下):
  - 上面四例结果都对;
  - `-7.5 div 2` = -3,ANSI 下除数为 0 报 `[DIVIDE_BY_ZERO]`;
  - 溢出的 `cast(99999999999999999999999 as decimal(38,0)) div 1` 在非 ANSI 下与 Spark 一样回绕成 200376420520689663。

**P31-82 RANGE 窗口框上的 first/last**
- 根因(原生):`WindowTransformer` 把 first_value/last_value 的 RANGE 框一律改成同界的 ROWS 框。`last(x) OVER (ORDER BY k)` 的默认框是 RANGE UNBOUNDED PRECEDING..CURRENT ROW,结果变成当前行，同序行(peer)得到不同的值。
- 修法(方言侧，原生不改):
  - last:RANGE 框的终点是当前行(默认框即是);first:RANGE 框的起点是当前行;
  - 这两种情况下，把 ORDER BY 的非常量键也加进 PARTITION BY,框改成 ROWS UNBOUNDED PRECEDING..UNBOUNDED FOLLOWING;
  - 带 IGNORE NULLS 的不改(取值可能来自同序行之前的行)。
- 集群验证:改写后的形式，同序行取到的值相同。
- 残余:
  - window_part1:17 仍可能不一致:Spark 在并列行里取的是排序后的最后一行，哪一行不确定(期望 1,而那组的值是 1、1、3);
  - window_part1:18 是无 ORDER BY 时整个分区取最后一行，同样依赖行序，归 known。

**P31-83 两层以上括号的查询保留 ORDER BY/LIMIT**
- 集群复现:
  - `SELECT q1 FROM i8 EXCEPT (((SELECT q2 FROM i8 ORDER BY q2 LIMIT 1)))` 返回空;
  - `((select ... limit 1))` 返回全部行，单层括号则正常;
  - explain 显示 LIMIT 丢了。
- 根因:`SparkRelationBuilder#visitQuery` 在外层没有子句时，仍用空的 ORDER BY 和 null 的 LIMIT 覆盖了内层查询的子句。
- 修法：外层没有子句、内层已有子句时不覆盖。

## 4. 交实施会话：回放工具的问题

| 编号 | 问题 | 影响 |
|---|---|---|
| T1 | Spark 的 `SQLQueryTestSuite`(3.5.2 第 514 行、4.2 第 334 行)对 `postgreSQL/` 设 `ANSI_ENABLED=true` 和 `LEGACY_INTERVAL_ENABLED=true`;回放的 s35 模式却用 `spark_ansi_enabled=false`。postgreSQL 目录在所有模式下都应开 ANSI | P1 中 s35 独有的 CAST_INVALID_INPUT 26 条、ARITHMETIC_OVERFLOW 10 条、CAST_OVERFLOW 8 条、DIVIDE_BY_ZERO 4 条、_LEGACY_ERROR_TEMP_2000 3 条、INVALID_INLINE_TABLE 2 条;P0 中 s35 独有的 float4 `-34.84` 3 条、boolean `false != 0` 3 条、`rows 0 != 1` 2 条、make_date(-44) 1 条(非 ANSI 下 `boolean('XXX')` 写入了 NULL 行，`'1004.3'` 与 FLOAT 的比较也不同) |
| T2 | `booleq`、`boolne`、`vol` 是套件自己注册的 UDF,应归 fixture 跳过 | boolean:47,58,case:32,共 6 条 |
| T3 | golden 的输出行去掉了行尾空白，回放的实际值没有去掉 | strings:107 `rpad('hi', 5)`、strings:3,共 4 条 |
| T4 | mysql 批处理输出把反斜杠转义成 `\\`(集群上 `hex(binary('\\x'))` 是 5C78,输出却是 `\\x`),需要反转义或用 `--raw` | strings:3,以及任何含反斜杠的字符串值 |
| T5 | Spark 套件把输出里的 `#\d+` 规范化成 `#x`,回放的实际值也要做同样替换 | text:13,2 条 |
| T6 | 回放把语句拼成一行，块注释里的 `-- inside block comment */` 把后面整行都注释掉了，需要保留换行 | comments:5,2 条 |
| T7 | 首列是 DOUBLE 的表被改写成"基表 + 视图",`TRUNCATE TABLE FLOAT8_TBL` 落到了视图上("Only support truncate OLAP table"),应改为清空基表 | float8:75 两条，以及它连带的 float8:81 两条(10 行对 5 行) |
| T8 | `temp_view_test.base_table` 这种带库名的表被跳过;可以把 `temp_view_test` 映射成第二个临时库 | blocked 10 条，加 create_view 的 Unknown table 和 `DESC TABLE EXTENDED temp_view_test.v2` 2 条 |
| T9 | 临时视图被转成永久视图，所以 INVALID_TEMP_OBJ_REFERENCE(6 条)比不出来 | 归 known:tool |

P2 里的 Unknown table(71 条)基本是连带：create_view 50 条来自 T8 和视图别名;join 8 条来自 `create temporary view zt3(f3 int) using parquet`;float8:49,50 来自 UPDATED_FLOAT8_TBL;window_part1:39,40 和 with 5 条来自递归视图。重分类时应按连带归类。

## 5. 留给 R6(成本高或属于原生)

| 项 | 条数 | 说明 |
|---|---:|---|
| INSERT 的存储赋值转换 | 60 条 P2,P0 numeric:558(2)、`rows 20 != 0`(6)、`2 != 6`(2) | Spark 按 ANSI 存储赋值转换：NaN/Infinity 转 DECIMAL 得 NULL,溢出报 CAST_OVERFLOW_IN_TABLE_INSERT(两个版本措辞不同)。StarRocks 的 INSERT 用原生隐式转换：在 BE 上把 DOUBLE 转 DECIMAL(38,18) 不精确(3245874 变成 3245873.999999999772983296;方言显式的 CAST 是对的),NaN 被过滤，整句失败。修法是在 InsertAnalyzer 里对类型不同的列套上方言的转换，要动原生文件里的 Spark 钩子，量大 |
| strings:72 写入 10 万字符 | 4 条加 4 条 blocked | 写入时被过滤;要核对 STRING 列的映射长度 |
| RANGE 值偏移窗口框 | window_part2 20 条 | 原生只支持 UNBOUNDED/CURRENT ROW 的 RANGE 框(集群:"RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW"),open-native |
| 没有 ORDER BY 的 ROWS 框 | window_part1:33-37,10 条 | 原生要求有 ORDER BY;Spark 的结果依赖扫描顺序，归 known |
| ORDER BY 里通过序号引用 grouping() | groupingsets 10 条 | 原生报 "Unsupported expr grouping(...) in ORDER BY";可以把查询包成子查询后再排序 |
| 没有 GROUP BY 的 HAVING 算全局聚合 | select_having:17,19,20,3 条 | 需要在解析期识别聚合，或在分析期加钩子 |
| 窗口 ORDER BY 的常量函数键(`length('abc')`) | window_part3:16,2 条 | 现在的常量键判定只认字面量 |
| `WITH ... INSERT` | with 2 条 | 现在拒绝为 "WITH clause in front of a DML statement";可以把 CTE 移进 INSERT 的查询里 |
| `WITH RECURSIVE`(4.2) | with 25 条加 blocked | 方言语法不支持;需核对原生递归 CTE 能否承接 |
| `create temporary view v(c int) using parquet` | join 6 条加连带 | 文档已列临时视图不支持 |
| 括号关系的别名 | create_view 的 blocked 18 条 | 文档已列不支持 |
| 相关子查询里引用外层聚合 | aggregates_part1:54、groupingsets:27,4 条 | "WHERE clause cannot contain aggregations" |
| `btrim(binary, binary(''))` | 2 条 | BE 报 "second parameter should not be empty";去除集合为空时返回原值即可 |
| `power(1, NaN)` | float8:44,2 条 | Java 的 Math.pow 得 NaN,C 的 pow 得 1。BE 的 spark_pow 改一行：底数为 ±1 且指数为 NaN,或底数为 -1 且指数为无穷时返回 NaN |
| var_pop 精度、var_pop(inf) | aggregates_part1:29,33,4 条 | BE 的方差算法(open-native) |
| join:95 | 2 条 | 原生报 "we do not support equal on predicate have multi columns",open-native |
| `SELECT DISTINCT` 加全局聚合 | 2 条 | 文档已列为 accepted difference |

## 6. 测试与检查

**测试**
- UT `SparkB31Fix10Test`(新):
  - specialDateTimeValues、dateLiteralShapes、likeEscapeInTheMiddle、andOfTwoNulls;
  - divFunction、divOfADecimal、lastOfThePeers、doubleParenthesesKeepTheLimit。
- 开关:类里关掉了 dialect downgrade,因为无效字面量是解析错误，开着会交给原生解析器;每个用例结束后恢复。
- T 文件 `test/sql/test_spark_b31_fix10`(新):每条注释都是 Spark 四种组合的实测值，末尾 `set sql_dialect = 'starrocks';`。

**本机检查**
- checkstyle 无违规;新增行都不超过 120 字符。
- 撤改开关:P31-1..83 整体和逐项 off→on 后 sha 都不变;off 串唯一，且不是其他 off/on 串的子串，共 112 个，已检查。

**fe-ut 受影响的旧类**(按改动面 grep 出来的)
- LIKE:SparkQueryExtTest、SparkB31BlockedStatementsTest、SparkCurrentLikeTest、SparkB18SemanticsTest;
- DATE/TIMESTAMP 字面量:SparkParserBasicTest、SparkDateArithmeticTest、SparkTemporalClauseTest、SparkStaticPartitionInsertTest、SparkOutputColumnNameTest、SparkB16LeftoversTest、SparkB31Fix5Test、SparkB31Fix8Test;
- div 与 DECIMAL:SparkDateArithmeticTest、SparkB29StringDivideAndFloatConstantTest、SparkAnsiArithmeticRewriteTest;
- 窗口与括号查询:SparkB27ClauseParamsTest、SparkParserBasicTest、SparkFunctionAlignmentTest;
- 函数清单:SparkFunctionDispositionTest、SparkFunctionAlignmentGuardTest(`div` 在 StarRocks 中没有同名函数，不在 shared 集合里)。

## 7. 预期重分类

| 预期结果 | 范围 |
|---|---|
| 转为 match | timestamp 的 10 条 blocked 与特殊值语句;date:42,43;strings:54-61;aggregates_part2:9,10;numeric:560-566;union:51 |
| 仍不一致，归 known | date:48-53(legacy interval 显示)、date:44,45(DATE 范围) |
| 可能仍不一致，归 known:ties | window_part1:17 |
| 等 T1 落地后整体重分类 | s35 的 ANSI 簇 |
