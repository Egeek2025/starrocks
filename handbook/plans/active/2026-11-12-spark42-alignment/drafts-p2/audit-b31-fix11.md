# 第 31 批 fix11:R5 的低成本 R6 项与 listagg 两处残余(审计代理,2026-12-20)

**工作环境**
- 独立 worktree `port41-b31fix11`,分支 `feature/spark-sql-dialect-4.1-b31fix11`。
- 从 port41 开出(HEAD `40c9354e308`),并拷入 fix10 合并后的未提交状态。
- 未编译、未提交;构建名 b31fix11,撤改项 P31-84..87。
- 只含 fix11 的补丁(以合并 fix10 后的 port41 为底)存在审计代理的 scratch 里。

**实测与核对**
- 本机 Spark 3.5.2/4.2.0 实测,ANSI 开/关;listagg 只在 4.2.0 上测(3.5 没有这个函数)。
- 在集群上先用原生等价写法验证了以下两项:
  - `group_concat(distinct cast(col as string) order by col)` 得 `1,2,10,20`,DESC 时得 `20,10,2,1`;
  - `insert into test with test as (select 42) select * from test` 写入 42。
- 临时库 `b31tmp_f11` 已用 force 删掉，复查为空。

## 1. 结论一览

| 项 | 来源 | 处理 |
|---|---|---|
| P31-84 | N41 `listagg:31`:`listagg(DISTINCT cast(col as string)) WITHIN GROUP (ORDER BY col)` | 已修 |
| P31-85 | N41 `listagg:39`:ARRAY 输入应报 UNEXPECTED_INPUT_TYPE | 已修(MAP、STRUCT 同样处理) |
| P31-86 | R5 `with:42,43`:`WITH ... INSERT` | 已修 |
| P31-87 | R5 `strings:122`:`btrim(binary(...), binary(''))` | 已修(trim、ltrim、rtrim 同样处理) |
| P31-88(fix11b,BE,DT11) | R5 `float8:44`:`power(1, NaN)`、`pow(-1, ±Infinity)` | 人批准后已修：方言的 `spark_pow` 按 Java 的 `Math.pow` 处理，见第 2 节末尾 |
| 不做 | R6 其余项 | 见第 3 节 |

## 2. 修复

**P31-84 DISTINCT 与转成字符串的排序键**
- Spark 4.2 的规则(`ListAgg#checkOrderValueDeterminism`,`spark.sql.listagg.allowDistinctCastWithOrder.enabled` 默认 true):
  - 参数是排序键的 `Cast(key, STRING|BINARY)` 时允许，隐式转换也算，所以 `listagg(DISTINCT intCol) ... ORDER BY intCol` 本来就允许;
  - 键为 FLOAT/DOUBLE 时报 MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST;TIMESTAMP 也算不安全,TIMESTAMP_NTZ 不算;
  - 转成其他类型(`CAST(col AS INT)`)仍报 MISMATCH_WITH_DISTINCT_INPUT。
- 实测(ANSI 开关下相同):
  - `1,2,10,20`;`1021`(DESC,无分隔符);
  - DOUBLE 键:`cast(col as string)` 与隐式转换两种写法都报 UNSAFE_CAST;
  - `cast(col as int)` 报 MISMATCH。
- 实现:
  - 解析期按原文比较:`SparkExprBuilder#isStringCastOf`,匹配 `CAST(<key> AS STRING|BINARY)`;
  - FLOAT/DOUBLE 键在分析期检查，由 P31-85 的标记带上排序键。
- 残余:
  - TIMESTAMP 键:方言只有一种 DATETIME,区分不了 LTZ 和 NTZ,所以接受;
  - `cast(col as binary)` 配字符串分隔符时,Spark 报 DATA_DIFF_TYPES,方言接受;
  - 这两点都写进了文档。

**P31-85 listagg 的输入类型**
- Spark 规则:ListAgg 的输入类型是 (STRING 或 BINARY),ARRAY/MAP/STRUCT 报 UNEXPECTED_INPUT_TYPE。
- 实测原文:`Cannot resolve "listagg(c1, NULL)" ... The first parameter requires the ("STRING" or "BINARY") type, however "c1" has the type "ARRAY<STRING>".`
  - 分隔符按原值写出，例如 `listagg(c1, |)`;没有分隔符时写 `NULL`;
  - string_agg 的报错里用的是 `string_agg` 这个名字。
- 实现(`SparkFunctionRewriter#listaggValue`):
  - 复用 `spark_implicit_cast` 标记，类型名写成 `listagg:<调用原文>`,带 DISTINCT 时第三个参数是排序键;
  - 分析期检查类型，通过后标记换回原值。
- 原来的行为:输入一律转成 STRING,所以得到 `[a, b]`。

**P31-86 INSERT 前面的 WITH**
- Spark 行为:`with test as (select 42) insert into test select * from test` 往表 test 写入 42;`with c(v) as (select 43) insert ... select v from c` 写入 43。四种组合下都一样。
- 实现:
  - `SparkStatementBuilder#visitDmlStatement` 把 WITH 交给 INSERT 的最外层查询(`SparkAstBuilder#takeOuterCtes`);
  - `SparkRelationBuilder#visitQuery` 把它当作查询自己的 WITH,`checkCteNames` 也照常检查。
- 仍拒绝:其他 DML 语句;查询自己也带 WITH 的 INSERT。

**P31-87 空的去除字符集**
- 实测(四种组合相同):
  - `btrim('xx', '')`、`ltrim('', 'xx')`、`trim('', 'ab')` 返回原值;
  - `hex(btrim(binary('ab'), binary('')))` 是 6162。
- 原来的行为:StarRocks 的 trim 报 "The second parameter should not be empty string"。
- 实现(`SparkStringFunctions#isEmptyLiteral`):字面量空串，或空串的 CAST(包括 `binary('')`),直接返回原值。
- 残余:字符集在运行时才为空的情况仍报 StarRocks 的错。

**P31-88 spark_pow 按 Java 的 Math.pow(fix11b,BE)**
- 规则(JDK 17 的 jshell 和 Spark 3.5.2/4.2.0 power 实测，四种组合一样):
  - `pow(1, NaN)`、`pow(-1, Infinity)`、`pow(-1, -Infinity)`、`pow(1, -Infinity)`、`pow(2, NaN)` 都是 NaN;
  - `pow(NaN, 0)` = 1.0,`pow(2, 3)` = 8.0,`pow(4, -1)` = 0.25,`pow(3, 2)` = 9.0,`pow(5, 1)` = 5.0,`pow(1, 2.5)` = 1.0。
- C 的 `pow` 只在前两类上不同。
- 实现:`be/src/exprs/spark_native_math_functions.cpp` 方言自己的 `powImpl` 开头加一行判断，后面的快速路径不变。快速路径只匹配有限的指数，因此 `pow(NaN, 0)` 仍为 1。原生 `math_functions.cpp` 没有改。
- 测试:gtest `SparkPowTest.followsJavaMathPow`(`be/test/exprs/spark_math_functions_test.cpp`),T 末尾加了一行;已有的 `VecMathFunctionsTest.SparkBinaryMathKeepsNanAndInfinity` 不受影响。
- 撤改:`toggle-fixes-dt.py` 的 DT11,经 `cycle.sh revert-be` 调用。

## 3. 留给后续(第 31 批最后一轮代码修复之后不再处理;这里列出每项不做的原因)

| 项 | 原因 |
|---|---|
| INSERT 的存储赋值转换 | 按指示不做 |
| ORDER BY 里用序号引用 grouping()(10 条) | 集群上 `order by 2` 报 "Unsupported expr grouping(...)",用别名排序则可以。要在解析期给选择项补上 Spark 的输出名再按别名排序，会动到输出列名，或者要改原生的 SelectAnalyzer;成本不低 |
| 没有 GROUP BY 的 HAVING(3 条) | 需要在解析期识别聚合函数，或在原生分析里加钩子 |
| 窗口 ORDER BY 里的常量函数键(2 条) | rank 等依赖行序的函数不能简单丢掉常量键;要改成常量 1 并区分确定性函数，风险大于收益 |
| WITH RECURSIVE | 原生报 "Recursive CTE is not supported"(集群实测),归 unsupported |
| 写入 10 万字符的 STRING(strings:72) | STRING 映射为 VARCHAR(65533),而且这一列做了 DUPLICATE KEY;改映射长度影响面大，需要定夺 |
| RANGE 值偏移窗口框、没有 ORDER BY 的 ROWS 框、join:95、var_pop | 原生限制，见 fix10 |
| `postgreSQL/create_view:193` `DROP VIEW temp_table`(N44 保持 open:P2) | `temp_table` 是 `CREATE TEMPORARY VIEW`,回放工具把它转成了临时库里的永久视图，并在 T8 之后取消了跳过;方言的 DROP VIEW 本身没有问题，原因在回放工具 |
| TIMESTAMP 排序键的 UNSAFE_CAST、`cast(col as binary)` 配字符串分隔符的 DATA_DIFF_TYPES | 方言只有一种 DATETIME,区分不了 LTZ 和 NTZ;分隔符类型的检查要放到分析期，涉及面大于这次的收益;两者都写进了文档 |
| 字符集在运行时才为空的 trim | 要改 BE 的 trim,或把每一行的结果包进一层条件判断，属于原生行为 |

## 4. 测试与检查

**测试**
- UT `SparkB31Fix11Test`(新):listaggDistinctOfAStringCast、listaggOfAnArray、withInFrontOfAnInsert、emptyTrimCharacters。
- T 文件 `test/sql/test_spark_b31_fix11`(新):每条注释都是 Spark 实测值，末尾 `set sql_dialect = 'starrocks';`。

**本机检查**
- checkstyle 无违规;新增行都不超过 120 字符。
- P31-1..87 整体和逐项 off→on 后 sha 都不变;117 个 off 串唯一，且不是其他 off/on 串的子串。

**受影响的旧 UT 类**(grep 改动面得到)
- SparkB31Fix9Test、SparkVersionAlignmentTest(listagg);
- SparkStatementDdlTest、SparkB31Fix10Test(WITH 与 DML、括号查询);
- SparkParserBasicTest、SparkFunctionAlignmentTest(trim);
- 旧用例里没有断言 "WITH clause in front of a DML statement" 的，也没有空字符集 trim 的用例。
