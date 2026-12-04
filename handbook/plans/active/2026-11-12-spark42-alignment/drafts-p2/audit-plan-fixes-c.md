# Spark 对齐改动对执行计划的影响:C 类修复(2026-11-18)

接 `audit-plan-impact.md` 第 4 节的 C 类。人的原话:"按推荐做,C5 两项一起交审计代理，你直接修复吧，修复后再让实施者同步到hpdev测试"。C2、C3 人定不做。

基线：工作树 `port41`,分支 `feature/spark-sql-dialect-4.1`,HEAD `0d00fd86370`,在上一轮未提交的 A1–A5 之上继续改。改动都留在工作树，没有提交。

| 项 | 结论 | FE | BE |
|---|---|---|---|
| C1 `from_unixtime`/`to_date`/`spark_date_format` 常量折叠 | 已修 | 改 | 不改 |
| C4 条件 CSE 改成只看表达式 | **不改**(证据：有原生函数按行报错，见 3 节) | — | — |
| C5-1 `split_part` 运行期 index 0 报错，登记为会报错的函数 | 已修 | 改 | **改，未在本机编译和运行，留给 hpdev** |
| C5-2 `spark_split_part` 进低基数字典白名单 | 已修 | 改 | — |
| C6 Spark 会话的 `EXPLAIN COSTS` | 已修 | 改(语法 + AstBuilder) | — |

## 1. C1:常量折叠

### 1.1 根因

`spark_from_unixtime`、`spark_to_date(s, fmt, mode)`、`spark_date_format` 在 `ScalarOperatorEvaluator` 里没有求值器(`SparkConstantFunctions` 只有 upper/lower/bool_to_string,`SparkConstantFolding` 只管 `spark_string_to_*` 和 DECIMAL check),所以 `dt = from_unixtime(c, 'yyyyMMdd')` 到了扫描节点还是函数调用，分区裁剪、zonemap、前缀索引都用不上。

本机 SF1 现状(部署的 FE 不含 A1–A5,也不含本轮):

```
set sql_dialect='spark'; explain select d_date_sk from date_dim where d_date = to_date(from_unixtime(946684800));
     PREDICATES: 3: d_date = spark_string_to_date(spark_from_unixtime(946684800), 0)
explain select d_date_sk from date_dim where d_date = to_date('20000101', 'yyyyMMdd');
     PREDICATES: 3: d_date = spark_to_date('20000101', 'yyyyMMdd', 0)
```

`date_format(x, 'yyyyMMdd')` 这类常量格式已经翻译成原生 `date_format`(`SparkDateTimeFunctions.registerFormatting`),原生能折叠，不受影响。`spark_date_format` 只在格式没有 MySQL 等价写法时出现，本轮只是顺带支持。

### 1.2 折叠范围(只折三方一致的部分)

新类 `SparkDateTimeFolding`(Spark 包),由 `SparkConstantFolding.fold` 调用。返回 null 就是不折，留给 BE。

- 格式只能由定宽字段 `yyyy MM dd HH mm ss` 和分隔符 `- / : . _ 空格` 组成。其他字母、引号、别的宽度(`yy`、`M`、`SSS`、`EEE`)都不折。
- 年份限定在 1900–9999。1582 年以前 LEGACY 用儒略历;9999 年以后 BE 返回 NULL,Spark 3.5.2 打印 `10000-…`,4.2.0 打印 `+10000-…`。
- 解析(`spark_to_date`):输入必须**恰好**是该格式的定宽写法(位数齐、没有符号、没有尾随文本)，日期和时间合法，格式里年月日各出现一次。宽松位数、尾随文本、非法日期正是 LEGACY 与 CORRECTED、LEGACY 与 ANSI 结果不同的地方，所以都不折。会话时区里不是唯一时刻的墙钟(夏令时缺口或重叠)也不折。eval_mode 必须是常量;合法输入下它不影响结果。
- 时区:`TimeUtils.getTimeZone()`,即会话 `time_zone`。BE 从 query options 取同一个值;`SparkConstantFolding` 折 timestamp 字符串时也用它。

### 1.3 三方实测(两版 Spark 和本机 BE)

Spark:`--master local[1] -S`,空 warehouse 和 derby 目录(scratchpad 下),`--conf spark.sql.session.timeZone=…`;脚本和原始输出在 `plan-audit/logs/c-spark/`(`c1.sql`、`out.txt`、`out2.txt`,BE 的是 `sr-be.txt`)。BE:本机 9030,`set time_zone=…; set sql_dialect='spark'`(当前 FE 不折这些调用，所以值由 BE 算出)。

Asia/Shanghai(Spark 3.5.2 LEGACY、3.5.2 默认策略、4.2.0 LEGACY、4.2.0 默认策略加 ANSI,四组对应位置的值全部相同;BE 也相同，只有 `from_unixtime(253402300799)` 一项不同，见下):

```
352-sh-legacy  f1  1970-01-01 08:00:00  2023-11-15 06:13:20  2000-01-01 08:00:00  1969-12-31 23:59:00  20231115  2023-11-15  2023-11-15 06:13:20  202311  2023/11/15 06  20231115061320
352-sh-legacy  f2  1900-01-01 08:05:43  10000-01-01 07:59:59  2024-03-31 09:00:00  2023_11_15.06:13:19
420-sh-default-ansi f2  1900-01-01 08:05:43  +10000-01-01 07:59:59  2024-03-31 09:00:00  2023_11_15.06:13:19
352-sh-legacy  d1  2000-01-01  2026-01-05  2026-01-05  2026-01-05  2026-01-05  1988-04-10
352-sh-legacy  d2  2026-01-05  NULL  2026-01-05
420-sh-default-ansi [CANNOT_PARSE_TIMESTAMP] Text '2026-1-5' could not be parsed at index 5. ...
SR-Asia/Shanghai f1  1970-01-01 08:00:00  2023-11-15 06:13:20  2000-01-01 08:00:00  1969-12-31 23:59:00  20231115  2023-11-15  2023-11-15 06:13:20  202311  2023/11/15 06  20231115061320
SR-Asia/Shanghai f2  1900-01-01 08:05:43  NULL  2024-03-31 09:00:00  2023_11_15.06:13:19
SR-Asia/Shanghai d1  2000-01-01  2026-01-05  2026-01-05  2026-01-05  2026-01-05  1988-04-10
SR-Asia/Shanghai d2  2026-01-05  NULL  2026-01-05
```

America/New_York(3.5.2 LEGACY、4.2.0 LEGACY 和 BE 全部相同):

```
f1  1969-12-31 19:00:00  2023-11-14 17:13:20  1999-12-31 19:00:00  1969-12-31 10:59:00  20231114  2023-11-14  2023-11-14 17:13:20  202311  2023/11/14 17  20231114171320
f2  1899-12-31 19:00:00  9999-12-31 18:59:59  2024-03-30 21:00:00  2023_11_14.17:13:19
d1  1999-12-31  2026-01-05  2026-01-05  2026-01-05  2026-01-05  1988-04-10
```

`d2`(`to_date('2026-1-5','yyyy-MM-dd')`、`'2026-02-29'`、`'20260105xyz'`)说明了为什么只折定宽写法:LEGACY 接受宽松和尾随文本，4.2.0 默认策略加 ANSI 直接报错。`SparkDateTimeFoldingTest` 的期望值全部取自上面这些行。上海 1900 年的 `08:05:43` 是 LMT 偏移,java.time、cctz 和 Spark 三方一致，所以折;纽约的 `1899-12-31` 低于 1900,不折。

### 1.4 改动

| 文件 | 改动 |
|---|---|
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkDateTimeFolding.java` | 新增，323 行:模式编译、格式化、精确解析、时区缺口检查 |
| `.../connector/parser/spark/SparkConstantFolding.java` | `fold()` 里在 `spark_string_to_*` 前面加 4 行，调用 `SparkDateTimeFolding.fold(name, call)` |
| `docs/en/sql-reference/Spark_sql_dialect.md` | 补一句：哪些常量调用会被折叠，以及对分区裁剪的影响 |

原生文件没有改:`ScalarOperatorEvaluator` 已经无条件调用 `SparkConstantFolding.fold`,判定只看函数名。

## 2. C5:split_part

### 2.1 语义(两版 Spark 实测)

用 `values (1,'a,b,c',2),(2,'a,b,c',-1),(3,'a,b,c',5),(4,'a,b,c',0),(5,null,1),(6,'x',null)` 建临时视图，在 3.5.2 和 4.2.0 上各跑 ANSI 关和开(原始输出:`plan-audit/logs/c-spark/` 的 `qs.txt` 与 `outT.txt`,以及早一轮的 `out5.txt`、`out8.txt`)。四组结果完全相同：

```
Q1 id<>4:          1 <b> | 2 <c> | 3 <> | 5 NULL | 6 NULL
Q2 n<>0 and ...='c':  2
Q3 if(n=0,'z',...):   1 <b> | 2 <c> | 3 <> | 4 z | 5 NULL | 6 NULL
Q6 常量:           <a,b,c>  <>  a  <>  NULL  NULL     (分隔符 ''、-3、-4、NULL 参数)
Q7 split_part(s, ',', n)            [INVALID_INDEX_OF_ZERO] The index 0 is invalid. An index shall be either < 0 or > 0 (the first element has index 1).
Q8 split_part(s, ',', id - id)      同上(4.2.0 后缀 SQLSTATE: 22003)
Q9 where split_part(s, ',', n)='b'  同上
Q10 split_part('a,b,c', ',', 0)     同上
```

SR 修复前(本机部署的 BE):`split_part(s, ',', n)` 第 4 行是 NULL,`split_part(s, ',', id - id)` 全是 NULL,`where split_part(s, ',', n) = 'b'` 返回 1。和 Spark 不一致。

### 2.2 C5-1 改动

| 文件 | 改动 |
|---|---|
| `be/src/exprs/spark_string_functions.cpp` | 运行期 index 为 0 时返回 `[INVALID_INDEX_OF_ZERO] The index 0 is invalid. An index shall be either < 0 or > 0 (the first element has index 1).`(和 FE 分析期、Spark 文本相同),并 `set_error` 到 context,和其他 Spark 行错误一样。NULL 参数仍先返回 NULL |
| `be/src/exprs/spark_errors.h` | `kSparkAlwaysRaisingFunctions` 加 `spark_split_part` |
| `be/src/exprs/spark_dialect_hooks.cpp` | `compute_may_raise_error`:`spark_split_part` 的第三个参数是 INT 字面量，并且是 NULL 或非 0 时，算作不会报错 |
| `fe/.../spark/SparkRaisingFunctions.java` | `ALWAYS_RAISING_FUNCTIONS` 加 `spark_split_part`;`containsRaisingFunction` 的 Expr 和 ScalarOperator 两条路径都加上同样的例外(`splitPartCannotRaise`) |
| `fe/.../spark/function/SparkStringFunctions.java` | 只改注释 |
| `docs/en/sql-reference/Spark_sql_dialect.md` | split_part 一条改成"运行期 0 报错，守卫仍然有效" |

常量下标例外的理由：常量 0 在分析期就报错了，所以能到达优化器和 BE 的常量下标只可能是非 0 或 NULL(`1 - 1` 这类算出来的 0 不在例外里，照常按会报错处理)。没有这个例外的话，最常见的 `split_part(col, ',', 2) = 'x'` 也会被当成会报错：要分组、不进存储层下推、不做条件 CSE,LEGACY 会话也一样。FE 和 BE 的规则一一对应，名单本身仍由 `SparkAnsiLazyEvaluationTest#testFeRaisingFunctionListMatchesBackend` 做对比。

受哪些规则约束(都按表达式判定，不看会话，所以 LEGACY 也生效):`SparkConjunctGrouping`(合取项分组)、`SparkDialectHooks.keepInConditionalBranch`(条件 CSE)、BE `keep_out_of_storage_pushdown`(存储层下推)、BE 条件表达式的先急后惰求值(`may_raise_error()`)。

### 2.3 C5-2 改动

`SparkFunctionNames.DICT_OPTIMIZE` 加 `spark_split_part`。V1(`FunctionSet.addVectorizedBuiltin`)和 V2(`SparkDialectHooks.isLowCardinalityStringFunction`)都读这一份，所以只改这一行，没有改原生文件。理由：字典改写要求其他参数是常量;常量 0 在分析期已经报错，非 0 常量不会报错。

### 2.4 测试

- FE `SparkSplitPartRaisingTest`(新增,4 个):LEGACY/ANSI 下 VALUES 上的 `n <> 0 and split_part(s, ',', n) = 'a'` 被分组成 `(n != 0) AND (spark_split_part(...))`;`if(tc = 0, 'z', concat(split_part(ta,',',tc), split_part(ta,',',tc)))` 不出现 common expressions;守卫：常量下标(2 或 NULL)不分组，仍然做 CSE;常量 0 在分析期报错。
- FE `SparkLowCardinalityTest`:新增 `testSplitPartUsesTheDictionaryV1/V2`(原生 `split_part(<place-holder>, ',', 2)` 是守卫;Spark 计划里有 `spark_split_part(<place-holder>, ',', 2)` 和 `:Decode`)。
- BE `be/test/exprs/spark_split_part_test.cpp`:`partZeroFromColumnReturnsNull`、`constantPartZeroReturnsNull` 改成 `partZeroFromColumnRaises`、`constantPartZeroRaises`(旧用例断言的是 N37/D1 的旧语义 NULL,本轮按人的决定改成报错，所以这两条必须改;NULL 下标、NULL 字符串和 NULL 分隔符仍断言为 NULL 且不报错)。
- BE `be/test/exprs/spark_selective_eval_test.cpp`:新增 `mayRaiseErrorOfSplitPartFollowsThePartNumber`(列下标为真;字面量 2、-1、NULL 为假;字面量 0 为真;`spark_string_to_int_ansi` 守卫)。
- `test/sql/test_spark_split_part/`(新建，T 只放 SQL;R 是 2.1 的实测值，报错行用 `[REGEX].*INVALID_INDEX_OF_ZERO.*`):LEGACY 下 10 条，ANSI 下 4 条。

## 3. C4:不改

`skipConditionalReuse` 在 Spark ANSI 会话里关掉所有条件 CSE;`keepInConditionalBranch` 只拦 Spark 会报错的表达式。改成只看表达式，前提是 Spark ANSI 会话里出现的原生函数都不会按行报错。核对结果是：有会报错的。

- `map_from_arrays`:Spark 会话里映射到原生函数(`SparkFunctionAlignment.java:80` 的直通名单)。原生 BE 在逐行循环里遇到键、值数组长度不一致时返回 `Status::InvalidArgument("Key and value arrays must be the same length")`(`be/src/exprs/map_functions.cpp:95`,行相关)。Spark 对这种情况也报错，并且在 CASE/IF 里是惰性求值的。
- `assert_true`:同在直通名单里(`SparkFunctionAlignment.java:75`),按行抛异常;`SparkRaisingFunctions` 的注释已经说明它故意不进报错名单。
- 原生 `regexp_*` 的模式来自列时，每行编译，非法模式按行报错(`string_functions.cpp:3388` 一带)。

所以如果改成只看表达式，ANSI 会话里 `if(c, map_from_arrays(a, b), null)` 这类表达式出现两次时会被外提，在 Spark 不会求值的行上报错。现在的会话级规则恰好挡住了这些情况(LEGACY 会话本来就挡不住，这是另一个已知缺口，不在本轮范围)。要放开，得先给这些原生函数建一份"会按行报错"的名单，而且只能在 Spark 会话里生效，否则会改变原生方言。B1 量出来的代价只有 q40、q93 各少一组 common expressions,每行多算 1–4 个轻量表达式。代价小、证据不足，所以不改。

## 4. C6:EXPLAIN COSTS

### 4.1 根因

Spark 语法只认 `EXPLAIN COST`。`EXPLAIN COSTS` 解析失败后，经 `DialectDowngradePolicy` 降级给 StarRocks 解析器，得到原生计划。本机现状:`explain costs select upper(i_brand) from item` 在 Spark 会话下有 0 个 `spark_upper`,`explain cost` 有 4 个。

### 4.2 改动(照 r6 的做法)

| 文件 | 改动 |
|---|---|
| `fe/fe-grammar-spark/.../SparkSqlBaseLexer.g4` | 新增 `COSTS: 'COSTS';`(紧跟 COST) |
| `.../SparkSqlBaseParser.g4` | `#explain` 的可选块加 `COSTS`;`ansiNonReserved` 和 `nonReserved` 都加 `COSTS`(和 COST 一样，不进 strictNonReserved);注释改写 |
| `fe/.../spark/SparkAstBuilder.java` | `COST() != null \|\| COSTS() != null` → `ExplainLevel.COSTS` |
| `docs/en/sql-reference/Spark_sql_dialect.md` | Commands 一行补上 `COSTS` |

改语法后要重新生成 parser:`mvn -o -pl fe-core -am ...` 会带上 `fe-grammar-spark`,antlr4 插件在 generate-sources 阶段重新生成。部署时 `fe-grammar-spark-4.1.jar` 也要一起换(不只是 `fe-core-4.1.jar`)。

### 4.3 测试

`SparkExplainCostsTest`(新增,3 个):`explain costs select split(...)` 是 SPARK 方言、等级 COSTS,计划里有 `spark_split`;大小写混写;`explain costs insert` 是 SPARK;守卫:`costs` 在默认和 ANSI 关键字模式下都还能当标识符，`explain cost` 不变。

## 5. 先红、后绿、撤改即失败

开关脚本:`plan-audit/toggle-fixes-c.py on|off [C1|C5|C5-dict|C6]`(A 轮仍用 `toggle-fixes.py`)。C5 一项同时撤 FE 名单、BE 名单和 BE 报错，这样 FE 的名单对比测试在撤改状态下照样通过;BE 那部分只有在 hpdev 上编 BE 才看得到效果。

日志都在 `plan-audit/logs/`:`c-red.txt`(+`c-red-full.log.gz`)、`c-green-full.log.gz`、`c-green2.txt`、`c-checkstyle.txt`、`c-revert.txt`、`c-revert2.txt`、`c-final.txt`。容器内完整日志 `/tmp/c-*.log`。

**红**(`toggle-fixes-c.py off`,A1–A5 保持打开;测试已写好、实现撤掉。全部失败都是行为不符，不是编译或环境问题):

```
SparkDateTimeFoldingTest.testFromUnixtimeFoldsLikeTheBackend   from_unixtime(0) must fold:  OUTPUT EXPRS:2: spark_from_unixtime ...
SparkDateTimeFoldingTest.testToDateFoldsLikeTheBackend         to_date('20260105', 'yyyyMMdd') must fold: ... spark_to_date
SparkDateTimeFoldingTest.testDateFormatFoldsLikeTheBackend     spark_date_format(cast('2026-01-05 12:34:56' as datetime), 'yyyyMMdd') must fold
SparkDateTimeFoldingTest.testDayPartitionsArePruned            select * from tpart_dt where dt = from_unixtime(1700000000, 'yyyyMMdd')  (计划里还是 spark_ 调用)
SparkSplitPartRaisingTest.testRuntimePartNumberIsGroupedWithItsGuard   (未分组)
SparkSplitPartRaisingTest.testRuntimePartNumberStaysInItsBranch        ansi=false select if(tc = 0, 'z', concat(split_part(...), split_part(...))) 出现 common expressions
SparkLowCardinalityTest.testSplitPartUsesTheDictionaryV1/V2           Spark 计划没有 spark_split_part(<place-holder>, ',', 2)
SparkExplainCostsTest.testExplainCostsIsParsedBySpark                 explain costs select split(ta, ',', 2) from tall ==> expected: <SPARK> but was: <STARROCKS>
SparkExplainCostsTest.testExplainCostsOfInsertIsParsedBySpark         expected: <SPARK> but was: <STARROCKS>
Tests run: 16, Failures: 10   (守卫 testUnsupportedInputStaysACall、testConstantPartNumberKeepsThePlan、testConstantZeroIsRejected、testCostsIsNotReserved 通过)
```

红之后改了两处测试本身(没有放宽断言，只是改准):
- `SparkDateTimeFoldingTest` 原来用 `plan.contains("spark_from_unixtime")` 判断有没有调用，但输出列名里也带函数名(`OUTPUT EXPRS:2: spark_from_unixtime`),绿的时候误报。改成匹配调用形式 `spark_xxx(`。
- `SparkSplitPartRaisingTest` 的分组用例原来查 `tall` 表。这个形状下 split_part 谓词本来就放在扫描上面的 SELECT 节点里，守卫在扫描里先过滤(修复前后都一样),测不出分组。改成和 `SparkAnsiConjunctGroupingTest#testValuesFilterIsGrouped` 一样用 VALUES,让守卫和会报错的合取项落在同一个 SELECT 节点。撤改时它变红(下面 revert2:`predicates: 2: n != 0, spark_split_part(1: s, ',', 2: n) = 'a'`,没有分组)。

**绿**(全部修复打开，大范围回归，和 `audit-plan-impact.md` 第 7 节同一条命令):

```
Tests run: 5124, Failures: 4, Errors: 0, Skipped: 3
  4 个失败就是上面两处测试本身的问题(SparkDateTimeFoldingTest 3 个、SparkSplitPartRaisingTest 1 个),改正后单独重跑:
  TPCDS1TTest 106/0、TPCDSPlanTest 105/0、TPCHPlanTest 34/0、ExpressionStatisticsCalculatorTest 43/0、
  SparkParserBasicTest 27/0、SparkAnsiLazyEvaluationTest 13/0(含 FE/BE 名单对比)、SparkTPCDSPlanTest 3/0、
  SparkStatisticsEquivalentsTest 8/0、SparkWideningCastPruningTest 3/0、SparkDecimalCheckNullFoldTest 2/0
# green2(测试改正后):SparkDateTimeFoldingTest 5/0、SparkSplitPartRaisingTest 4/0、SparkLowCardinalityTest 4/0、
#   SparkExplainCostsTest 3/0、SparkAnsiLazyEvaluationTest 13/0、SparkFunctionSemanticsTest 12/0;Tests run: 41, Failures: 0
# checkstyle(mvn -o -pl fe-core validate,含测试源码):You have 0 Checkstyle violations. BUILD SUCCESS
# antlr 重新生成 SparkSqlBaseParser.g4,没有 warning
```

**撤改即失败**(`toggle-fixes.py off` 加 `toggle-fixes-c.py off`,A、C 全撤，测试保留):

```
SparkDateTimeFoldingTest        5/4   (testUnsupportedInputStaysACall 是守卫，通过)
SparkSplitPartRaisingTest       4/2   (分组、条件 CSE;常量下标与常量 0 是守卫)
SparkLowCardinalityTest         4/4   (A5 的 upper/lower 两个,C5-2 的 split_part 两个)
SparkExplainCostsTest           3/2   (testCostsIsNotReserved 是守卫)
SparkTPCDSPlanTest 3/3、SparkStatisticsEquivalentsTest 8/7、SparkWideningCastPruningTest 3/2、SparkDecimalCheckNullFoldTest 2/1   (A 轮，和上一轮一致)
SparkAnsiLazyEvaluationTest     13/1  ← 开关脚本的问题:BE 名单那行撤成了 // REVERTED "spark_split_part",
                                        对比测试的正则把注释里带引号的名字也读进来了。脚本改成不带引号后单独重跑(revert2):
                                        SparkAnsiLazyEvaluationTest 13/0,SparkSplitPartRaisingTest 4/2
Tests run: 45, Failures: 26
```

随后 `toggle-fixes-c.py on`、`toggle-fixes.py on`,`grep -rn REVERTED fe/fe-core/src/main fe/fe-grammar-spark/src be/src` 为空;最后在全开状态下再编译、再跑一遍(`c-final.txt`):

```
SparkDateTimeFoldingTest 5/0、SparkSplitPartRaisingTest 4/0、SparkLowCardinalityTest 4/0、SparkExplainCostsTest 3/0、
SparkTPCDSPlanTest 3/0、SparkStatisticsEquivalentsTest 8/0、SparkWideningCastPruningTest 3/0、SparkDecimalCheckNullFoldTest 2/0、
SparkParserBasicTest 27/0、SparkAnsiLazyEvaluationTest 13/0、SparkFunctionSemanticsTest 12/0
Tests run: 84, Failures: 0, Errors: 0   rc=0
```
所以容器里的 `fe/fe-core/target/classes` 现在是全部修复打开时的字节码。

BE 的红绿：本机没有跑(见 R-C5c)。BE 改动的红就是旧用例 `partZeroFromColumnReturnsNull` 断言的 NULL 语义;7.2 给了 hpdev 上的取红、取绿命令。

## 6. 剩余风险

- R-C1a:时区数据。FE JDK、BE cctz 和 Spark JVM 各自带 tzdata。规则改动(比如某地取消夏令时)以后，如果三方版本不同，折叠值可能和 BE 不一样。现有的 `spark_string_to_timestamp` 折叠也有同样的依赖。
- R-C1b:`time_zone` 写成缩写(如 `CST`)时,FE 和 BE 各自做别名映射。和现有折叠的风险相同，没有另做处理。
- R-C1c:只折了定宽格式。`yyyy-MM-dd'T'HH`、`EEE` 等格式仍然由 BE 计算，分区过滤里用到它们时还是全扫。
- R-C5a:运行期 0 现在会报错。这是行为变化：以前返回 NULL 的查询，现在会和 Spark 一样失败，需要在发布说明里写明。
- R-C5b:字典改写遇到"算出来的常量 0"(如 `split_part(col, ',', 1 - 1)`)时，会在字典值上求值并报错，即使过滤后没有行(Spark 在没有行时不报错)。逐行求值本来就会对每个非 NULL 行报错，只有"没有行到达"这种边界情况不同。
- R-C5c:BE 改动没有在本机编译和运行(本机 `be/build_Release` 已被清理，重建 BE UT 需要几十 GB 和一个多小时)。命令见第 7 节，由实施者在 hpdev 上跑。
- R-C4:见第 3 节。LEGACY 会话里，原生按行报错函数的条件外提问题仍然存在(和本轮无关)。

## 7. 给实施者的清单(覆盖 A1–A5 和本轮)

所有路径相对工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41`;`DP=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`。

### 7.0 改动范围(A1–A5 + 本轮)

| 区 | 文件 | 归属 |
|---|---|---|
| FE 主代码(Spark 包) | `connector/parser/spark/plan/SparkStatisticsEquivalents.java`(新) | A1 |
| | `connector/parser/spark/SparkDialectHooks.java` | A1、A5 |
| | `connector/parser/spark/SparkConstantFolding.java` | A2(`foldDecimalCheck`)、C1(`SparkDateTimeFolding` 调用) |
| | `connector/parser/spark/function/SparkFunctionRewriter.java` | A3(含子查询)、A4(放宽型 cast) |
| | `connector/parser/spark/function/SparkFunctionNames.java` | A5(`DICT_OPTIMIZE`)、C5-2(加 `spark_split_part`) |
| | `connector/parser/spark/SparkDateTimeFolding.java`(新) | C1 |
| | `connector/parser/spark/SparkRaisingFunctions.java` | C5-1 |
| | `connector/parser/spark/function/SparkStringFunctions.java`(注释) | C5-1 |
| | `connector/parser/spark/SparkAstBuilder.java` | C6 |
| FE 原生文件(只加钩子) | `sql/optimizer/statistics/ExpressionStatisticCalculator.java` | A1 |
| | `sql/optimizer/rule/tree/lowcardinality/DecodeCollector.java` | A5 |
| | `catalog/FunctionSet.java` | A5 |
| | `sql/optimizer/rewrite/ScalarOperatorEvaluator.java`(注释) | A2 |
| FE 语法 | `fe/fe-grammar-spark/.../SparkSqlBaseLexer.g4`、`SparkSqlBaseParser.g4` | C6 |
| FE 测试(都在 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/`) | `SparkStatisticsEquivalentsTest`、`SparkTPCDSPlanTest`、`SparkDecimalCheckNullFoldTest`、`SparkWideningCastPruningTest`、`SparkLowCardinalityTest`(新,A;C5-2 加 2 个用例) | A1–A5 |
| | `SparkDateTimeFoldingTest`、`SparkSplitPartRaisingTest`、`SparkExplainCostsTest`(新) | C1、C5、C6 |
| BE | `be/src/exprs/spark_string_functions.cpp`、`spark_errors.h`、`spark_dialect_hooks.cpp` | C5-1 |
| BE 测试 | `be/test/exprs/spark_split_part_test.cpp`、`spark_selective_eval_test.cpp` | C5-1 |
| test/sql | `test/sql/test_spark_split_part/{T,R}/test_spark_split_part`(新) | C5-1 |
| 文档 | `docs/en/sql-reference/Spark_sql_dialect.md`(docs/zh、docs/ja 没动) | C1、C5、C6 |
| 审计材料 | `$DP/audit-plan-impact.md`、`$DP/audit-plan-fixes-c.md`、`$DP/plan-audit/`(含 `toggle-fixes.py`、`toggle-fixes-c.py`、`logs/`) | — |

### 7.1 本机编译与 FE 单测

本机 `fe/fe-core/target/classes` 现在是全部修复打开时编出来的(本轮最后一次编译在 `toggle-fixes*.py on` 之后,`c-final.txt`)。发布包仍请照常整体编译。

```bash
# FE 单测(容器 sr-port41-ut,和 audit-plan-impact.md 第 7 节同一条，范围包括 Spark 全部、统计、sql/plan、rule、rewrite)
docker exec sr-port41-ut bash -c "cd /workspace/fe && mvn -o -pl fe-core -am test -Dcheckstyle.skip -Djacoco.skip=true \
  -Dfe_ut_parallel=12 -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='**/connector/parser/spark/**/*Test,**/sql/optimizer/statistics/**/*Test,**/sql/plan/*Test,**/sql/optimizer/rule/**/*Test,**/sql/optimizer/rewrite/**/*Test' \
  > /tmp/impl-fe-ut.log 2>&1; echo rc=\$?"
# checkstyle 绑在 fe-core 的 validate 阶段(含测试源码);`checkstyle:check` 前缀在离线 m2 里解析不到插件，用 validate
docker exec sr-port41-ut bash -c "cd /workspace/fe && mvn -o -pl fe-core validate > /tmp/impl-cs.log 2>&1; echo rc=\$?; grep -E 'violation|BUILD' /tmp/impl-cs.log"
docker exec sr-port41-ut chown -R 1026:1026 /workspace/fe /workspace/handbook
# 期望：0 失败;checkstyle 0 violations。antlr 生成 SparkSqlBaseParser 时没有新 warning。
```

撤改即失败(可选，复核用):

```bash
python3 $DP/plan-audit/toggle-fixes.py off && python3 $DP/plan-audit/toggle-fixes-c.py off
# 跑 9 个类:SparkStatisticsEquivalentsTest,SparkDecimalCheckNullFoldTest,SparkTPCDSPlanTest,SparkWideningCastPruningTest,
#           SparkLowCardinalityTest,SparkDateTimeFoldingTest,SparkSplitPartRaisingTest,SparkExplainCostsTest,SparkAnsiLazyEvaluationTest
# 期望：见第 5 节"撤改"的失败数;SparkAnsiLazyEvaluationTest 全绿(FE、BE 名单一起撤)
python3 $DP/plan-audit/toggle-fixes-c.py on && python3 $DP/plan-audit/toggle-fixes.py on
grep -rn REVERTED fe/fe-core/src/main fe/fe-grammar-spark/src be/src     # 必须为空
```

FE 发布包(本机，沿用以前的做法):`docker exec sr-port41-be-build bash -c 'cd /workspace && ./build.sh --fe'`。这次 `fe-grammar-spark-4.1.jar` 也变了。

### 7.2 BE 编译与单测(本轮改了 BE,本机没有验证)

本机发布包:`docker exec sr-port41-be-build bash -c 'cd /workspace && ./build.sh --be'`(约 33 分钟)。

BE 单测在 hpdev 上跑，沿用 `wp7-be-runbook.md` 的容器和环境块(`r5b-ut-branch`,树挂在 `/workspace`):

```bash
# 先同步本轮 BE 的 5 个文件(都是小文本文件)到 hpdev 的 port41 树，两边 sha256 一致再编
#   be/src/exprs/spark_string_functions.cpp be/src/exprs/spark_errors.h be/src/exprs/spark_dialect_hooks.cpp
#   be/test/exprs/spark_split_part_test.cpp be/test/exprs/spark_selective_eval_test.cpp
docker exec r5b-ut-branch bash -c 'cd /workspace && BUILD_TYPE=Release ./run-be-ut.sh -j 48 --without-debug-symbol-split \
  --gtest_filter="SparkSplitPartTest.*:SparkSelectiveEvalTest.*:*SparkConditionalGate*"' 2>&1 | tee /tmp/c5-be-green.log
# 期望：SparkSplitPartTest.partZeroFromColumnRaises、constantPartZeroRaises,
#       SparkSelectiveEvalTest.mayRaiseErrorOfSplitPartFollowsThePartNumber 和其余用例全部通过;编译无新 warning
```

BE 取红(撤改即失败):`python3 $DP/plan-audit/toggle-fixes-c.py off C5`,同步那 3 个 BE 源文件后再编再跑同一个过滤串，期望上面 3 个用例失败(报错断言不成立，或 `may_raise_error` 为假);然后 `toggle-fixes-c.py on C5`,再同步、再编。

### 7.3 部署(写"待部署确认"后再做)

- **本机**:FE 和 BE 都换。`$DP/deploy-local-fe.sh`;BE 用 `sudo $DP/deploy-local-be.sh`。
- **hpdev**:
  - FE 换两个 jar:`fe-core-4.1.jar` 和 `fe-grammar-spark-4.1.jar`。照 `notes-b5b.md` N61 的方式:`scp` 到 hpdev 的 `/tmp/`,用一次性 root 容器 `cp` 到 `/usr/local/devstack/workspaces/starrocks/port41/output/fe/lib/`,然后 `docker restart hpdev-fe`。**不要用 `/tmp/r5b-swap.sh`**。
  - BE:`starrocks_be` 远超 50MB,不从本机传。在 hpdev 的 port41 树上(源文件已在 7.2 同步)编 BE 发布包，再按 N27 的方式重启 `hpdev-be`(挂载不变，不删容器)。
- 部署后的证据：两台机器上两个 FE jar 和 `starrocks_be` 的 sha256(和各自的新构建一致);FE、BE 进程启动时间晚于制品修改时间;BE alive。

### 7.4 部署后验证

```bash
M="mysql -h127.0.0.1 -P9030 -uroot"
# (1) A1–A5:本机 SF1,只做 EXPLAIN(audit-plan-impact.md 第 9 节)
cd $DP/plan-audit && ./run-sf1-explain.sh sf1-after && python3 compare.py sf1-after | tail -25
#     期望:q1 q30 q32 q81 q92 q6 没有 LEFT OUTER JOIN;q6 q23a q23b q44 扫描次数和原生一样
$M tpcds_t -e "set sql_dialect='spark'; explain select d_date_sk from date_dim where cast(d_date_sk as bigint) = 5" | grep PREDICATES
#     期望:PREDICATES: 1: d_date_sk = 5
# (2) C1 常量折叠
$M tpcds_t -e "set time_zone='Asia/Shanghai'; set sql_dialect='spark';
  explain select d_date_sk from date_dim where d_date = to_date(from_unixtime(946684800));
  explain select d_date_sk from date_dim where d_date = to_date('20000101', 'yyyyMMdd')" | grep PREDICATES
#     期望:两条都是 PREDICATES: 3: d_date = '2000-01-01'(修复前是 spark_string_to_date(spark_from_unixtime(...)) 和 spark_to_date(...))
# (3) C1 分区裁剪(临时库，验证完删掉)
$M -e "create database c1_probe; use c1_probe;
  create table tdt (dt varchar(8) not null, v int) duplicate key(dt)
    partition by list(dt) (partition p1 values in ('20231114'), partition p2 values in ('20231115'), partition p3 values in ('20231116'))
    distributed by hash(dt) buckets 1 properties('replication_num'='1');
  set time_zone='Asia/Shanghai'; set sql_dialect='spark';
  explain select * from tdt where dt = from_unixtime(1700000000, 'yyyyMMdd');" | grep -E 'partitions=|PREDICATES'
$M -e "drop database c1_probe force"
#     期望:partitions=1/3
# (4) C5 运行期 index 0
cd test && /tmp/sqltest-venv/bin/python3 run.py -d sql/test_spark_split_part --config /tmp/r5b-final-sql/sr-sqltest-hpdev.conf -c 1   # hpdev 集群，和 notes-b5b.md:535 同一种跑法
#     期望：全部通过(含 4 个 [REGEX].*INVALID_INDEX_OF_ZERO.* 和 2 个"有守卫不报错")
# (5) C6
$M tpcds_t -e "set sql_dialect='spark'; explain costs select upper(i_brand) from item limit 1" | grep -c spark_upper
#     期望:> 0(修复前是 0;`explain cost` 是 4)
```

hpdev SF100(由 TPC-DS 计时那条线配合):

```bash
Q=$(grep -v '^--' <spark-sql-perf>/src/main/resources/tpcds_2_4/q24a.sql)
for d in "set sql_dialect='StarRocks'; explain costs" "set sql_dialect='spark'; explain costs"; do
  $M <sf100库> -e "${d%%;*}; ${d#*; } $Q" | grep -E 'equal join conjunct|spark_upper-->'; done
#   期望：两种方言 equal join conjunct 的顺序一致;spark_upper 的列统计不是 UNKNOWN(要先有列统计)
#   本轮起 Spark 会话可以直接用 explain costs(C6),不必再写 explain cost
$M <sf100库> -e "set sql_dialect='spark'; $Q" | wc -l   # 计时
#   期望：不再内存超限，耗时和真 Spark 3.5.2(8.5 秒,187 行)同一量级，行数 187
```

### 7.5 建议的提交拆分(不 push)

同一个文件里有几项修复的(`SparkConstantFolding`:A2 + C1;`SparkFunctionRewriter`:A3 + A4;`SparkFunctionNames`:A5 + C5-2;`SparkDialectHooks`:A1 + A5),要用 `git add -p` 按块拆。拆起来成本高的话，可以把 A1–A5 合成一个提交。

1. `[BugFix] Estimate the statistics of the Spark dialect functions like their native counterparts`(A1:`SparkStatisticsEquivalents`、`SparkDialectHooks.statisticsEquivalent`、`ExpressionStatisticCalculator` 钩子、`SparkStatisticsEquivalentsTest`、`SparkTPCDSPlanTest` 的 q24a)
2. `[BugFix] Fold a Spark DECIMAL check with a NULL operand to NULL`(A2:`foldDecimalCheck`、`ScalarOperatorEvaluator` 注释、`SparkDecimalCheckNullFoldTest`、`SparkTPCDSPlanTest` 的 q1)
3. `[BugFix] Plan the scalar subquery of a Spark DECIMAL arithmetic once`(A3:`SparkFunctionRewriter` 的 `containsSubquery`、q6)
4. `[BugFix] Keep the native CAST for a widening integral cast in the Spark dialect`(A4:`SparkWideningCastPruningTest`)
5. `[Enhancement] Let the Spark upper, lower and split_part use the low cardinality dictionary`(A5 + C5-2:`DICT_OPTIMIZE`、`DecodeCollector`、`FunctionSet`、`SparkDialectHooks.isLowCardinalityStringFunction`、`SparkLowCardinalityTest`)
6. `[Enhancement] Fold the Spark from_unixtime, to_date and date_format of constants in the frontend`(C1)
7. `[BugFix] Raise INVALID_INDEX_OF_ZERO for a part number of 0 computed per row in the Spark split_part`(C5-1:BE 3 个文件、BE 2 个测试、`SparkRaisingFunctions`、`SparkStringFunctions` 注释、`SparkSplitPartRaisingTest`、`test/sql/test_spark_split_part`;提交前要先拿到 7.2 的 BE 绿)
8. `[BugFix] Parse EXPLAIN COSTS with the Spark grammar`(C6:两个 g4、`SparkAstBuilder`、`SparkExplainCostsTest`)
9. `[Doc] Document the Spark dialect constant folding, split_part and EXPLAIN COSTS`(`docs/en/...`;也可以拆进 6、7、8)
10. 审计材料(handbook)按项目惯例单独提交，或者留在草稿目录不提交，由需求负责人定。
