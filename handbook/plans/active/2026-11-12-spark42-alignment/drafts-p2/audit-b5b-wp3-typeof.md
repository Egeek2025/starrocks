# 审计交付 5b WP3:LEGACY 下折叠的字符串 CAST 丢类型(`typeof` = void)

审计代理,2026-11-17。起点 HEAD `86116f0b415`,工作区里已有 R6 的未提交改动(`ScalarOperatorsReuse.java`、`SparkDialectHooks.java`、`SparkRaisingFunctions.java`、`SparkAnsiReuseAcrossSessionsTest.java`),本交付未碰它们。未跑 mvn,只用 javac 把改动文件编到 scratch 目录自检通过。

## 1 根因

`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkExprBuilder.java` 的 `castOf`(改前 881–901 行):

- 字符串字面量 CAST/TRY_CAST 到 `tinyint/smallint/int/bigint` 时,解析期调用 `foldStringCast`(940 行起);非法值或越界在 970 行、997 行返回 `new NullLiteral(pos)`,类型是 `NullType.NULL`。
- 892 行 `if (!(folded instanceof NullLiteral) || !ansiEnabled || tryCast) return folded;`:LEGACY 的 CAST、两种模式的 TRY_CAST 都把这个无类型 NULL 直接当结果返回,`typeof` 于是打印 `void`。子查询列、视图列从它推类型,也是 void。
- ANSI 的非法 CAST 不折叠,保留 `CAST(spark_cast_int_source('abc') AS INT)`,分析期改写成 `spark_string_to_int_ansi`,执行期报 `CAST_INVALID_INPUT`,类型一直是 int,所以 ANSI 没有这个问题。

实施者 04:35 与 05:36 两条的定位属实。补充两点:
- try_cast 走同一个分支(`tryCast=true`),ANSI 和 LEGACY 下都会丢类型(实施者只测了 LEGACY)。
- 只有四种整型目标会在解析期折叠。`double/float/decimal/date/timestamp/boolean` 不经过 `foldStringCast`,保留 CastExpr,类型正确(实施者实测 `cast('abc' as double)` = double、`cast('x' as date)` = date)。

## 2 同类点扫描

| 位置 | 做法 | 结论 |
|---|---|---|
| `SparkExprBuilder.castOf` / `foldStringCast` 970、997 行 | 无类型 `NullLiteral` 被当作结果返回 | **缺陷,已修** |
| `SparkConstantFolding.fold`(127 行) | `ConstantOperator.createNull(call.getType())` | 带类型,没问题 |
| `SparkFunctionRewriter` 335、1508 行,`SparkDateTimeFunctions` 336/376/391 行 | `cast(type, nul())` | 带类型,本修复沿用这个写法 |
| `SparkFunctionRewriter` 2167 行,`SparkStringFunctions`、`SparkCollectionFunctions`、`SparkMathAggFunctions` 的 `iff/caseWhen(..., nul(), ...)` | NULL 放在条件分支里,类型取另一分支 | 没问题 |
| `SparkRelationBuilder` 640 行(`stack` 补位) | 无类型 NULL 作数组元素,类型取同列其他元素 | 只有整列都是补位 NULL 时才可能是 void,与本缺陷无关;不改,记在这里 |
| `SparkStatementBuilder.columnDef` 1142 行 | 靠 `instanceof NullLiteral` 识别 `DEFAULT NULL` | **受本修复波及**:`DEFAULT cast('abc' as int)` 现在是 CastExpr,会掉进 "is not a literal" 报错。已同步改,见 §3 |
| `FoldConstantsRule.visitCastOperator`、`ConstantOperator.castTo` | 保留 `operator.getType()` | 没问题(实施者已核) |

## 3 改动

1. `SparkExprBuilder.java` 892–900 行(`castOf`):`foldStringCast` 返回非 NULL(合法值,`IntLiteral` 已带目标类型)时照旧直接返回;返回 NULL 且是 LEGACY 或 TRY_CAST 时,返回 `new CastExpr(new TypeDef(targetType), (Expr) folded, pos(ctx))`,即 `CAST(NULL AS <target>)`。这与 `cast(null as int)` 原来就走的形式相同(918 行),实施者实测它的 typeof 是 int。ANSI 下非法值仍走后面的 marker 分支,行为不变。
2. `SparkStatementBuilder.java` 67 行加 `import ...CastExpr`;1143–1145 行 `columnDef` 里 `expr instanceof NullLiteral || (expr instanceof CastExpr && expr.getChild(0) instanceof NullLiteral)` 视为 NULL 默认值。附带结果:`DEFAULT cast(null as int)` 原来报 unsupported,现在也按 NULL 默认值处理。
3. 测试(见 §5):新增 `SparkStringCastTypeTest.java`;改 `SparkParserTest.java`(`assertCastNull` 与 `testTryCastOfStringConstant` 原来断言 `instanceof NullLiteral`,改为断言带类型的 NULL,新增 `assertTypedNull` 辅助方法,加 `import java.util.Locale`);改 `SparkAnsiArithmeticRewriteTest.java` 780 行附近(原来断言 LEGACY `cast('a' as int)` 是 NullLiteral,改为类型 INT、剥掉 CastExpr 后是 NullLiteral)。

为什么用 `CAST(NULL AS T)`,不用 `NullLiteral.create(T)`:视图定义按 SQL 文本保存再重新解析,带类型的 NullLiteral 渲染出来是 `NULL`,类型会丢,视图列又变回 void(§6 第 4 行 `typeof(e)`)。CastExpr 渲染为 `CAST(NULL AS INT)`,重新解析后类型还在。仓库里 `cast(type, nul())` 也一直是带类型 NULL 的惯用写法。

对分区裁剪和常量折叠的影响:优化器里 `CAST(NULL AS INT)` 被 `FoldConstantsRule` 折成 INT 类型的 NULL 常量。`k = cast('abc' as int)` 原来是 `k = NULL`(分析期补隐式 cast),现在是 `k = CAST(NULL AS INT)`,折叠后一样,谓词仍是常量 NULL,裁剪结论不变。合法值(`cast(' 12 ' as int)`、LEGACY `cast('1.5' as int)`)仍在解析期折成 `IntLiteral`,第 3 批 N9 的收益不受影响。

## 4 Spark 实测(2026-11-17)

命令(各在 scratch 下单独的空目录运行):`JAVA_HOME=/usr/java/jdk-17.0.17 /opt/cluster/spark/oss-3.5.2/bin/spark-sql --master local[1] --conf spark.sql.ansi.enabled=<false|true> --conf spark.ui.enabled=false -f q.sql`,4.2.0 换成 `JAVA_HOME=/usr/java/jdk-21.0.9 /opt/cluster/spark/oss-4.2.0`。两版结果**逐行一致**。

LEGACY(`spark.sql.ansi.enabled=false`),列为:typeof(cast) | cast 值 | typeof(try_cast) | try_cast 值

| 输入 | typeof(cast) | cast 值 | typeof(try_cast) | try_cast 值 |
|---|---|---|---|---|
| `'abc'`/`'x'` as int | int | NULL | int | NULL |
| as bigint | bigint | NULL | bigint | NULL |
| as smallint | smallint | NULL | smallint | NULL |
| as tinyint | tinyint | NULL | tinyint | NULL |
| `'99999999999'` as int | int | NULL | int | NULL |
| `'300'` as tinyint | tinyint | NULL | tinyint | NULL |
| `'1.5'` as int | int | 1 | int | NULL |
| `' 12 '` / `'12'` as int | int | 12 | int | 12 |
| as double | double | NULL | double | NULL |
| as float | float | NULL | float | NULL |
| as decimal(10,2) | decimal(10,2) | NULL | decimal(10,2) | NULL |
| as date | date | NULL | date | NULL |
| as timestamp | timestamp | NULL | timestamp | NULL |
| as boolean | boolean | NULL | boolean | NULL |
| `null` as int | int | NULL | int | NULL |
| `typeof(e) from (select cast('abc' as int) e)` | int | NULL | — | — |
| `coalesce(cast('abc' as int), 7)` | int | 7 | — | — |

ANSI(`true`):

| 查询 | 结果 |
|---|---|
| `typeof(try_cast('x' as int/bigint/smallint/tinyint))`、值 | int/bigint/smallint/tinyint,NULL |
| `try_cast('99999999999' as int)`、`try_cast('1.5' as int)` | int,NULL;int,NULL |
| `typeof(cast('12' as int))`、值 | int,12 |
| `typeof(cast(null as int))` | int |
| `typeof(e) from (select try_cast('abc' as int) e)` | int,NULL |
| `typeof(cast('abc' as int))` | int(不求值,不报错) |
| `select cast('abc' as int)` | 报 `[CAST_INVALID_INPUT] The value 'abc' of the type "STRING" cannot be cast to "INT" because it is malformed...`(两版,退出码 1) |

## 5 测试(实施者跑)

新增 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkStringCastTypeTest.java`(继承 `SparkTestBase`,只做分析,不需要 BE):

| 用例 | 断言 |
|---|---|
| `testLegacyInvalidIntegralCastKeepsTheTargetType` | LEGACY 下 4 种整型的 cast/try_cast 非法值、越界、`try_cast('1.5' as int)` 的 typeof 等于 §4 的值;`assertTypedNull`:分析后类型是目标类型,剥掉 CastExpr 后是 NullLiteral;合法值与宽松形式 typeof 仍是 int |
| `testAnsiTryCastKeepsTheTargetType` | ANSI 下 try_cast 各整型的 typeof 和带类型的 NULL |
| `testAnsiInvalidCastStillRaisesAtEvaluation` | ANSI `cast('abc' as int)` 分析后仍含 `spark_string_to_int_ansi`,类型 INT;`cast('300' as tinyint)` 仍含 `spark_string_to_tinyint_ansi`;`typeof(cast('abc' as int))` = int |
| `testOtherTargetTypesOfAnInvalidString` | double/float/decimal(10,2)/date/timestamp/boolean 的 cast/try_cast 与 `cast(null as int)`、`try_cast(null as int)` 的 typeof(防回归,改前就应通过) |
| `testSubqueryColumnAndCoalesceKeepTheType` | 子查询列 `typeof(e)` LEGACY cast、ANSI try_cast 都是 int;`coalesce(cast('abc' as int), 7)` 是 int |
| `testDefaultOfAFoldedCastIsTheNullDefault` | `create table ... (a int default cast('abc' as int), b int default null) using parquet` 两列都是 `NULL_DEFAULT_VALUE` |

已改的原有测试:`SparkParserTest`(`testConstantStringCastWithoutAnsi` 中的 `assertCastNull` 各行、`testTryCastOfStringConstant`)、`SparkAnsiArithmeticRewriteTest.testAnsiInvalidStringConstantCastIsDeferredToTheBackend`。

**撤改即失败**:
1. 只撤 `SparkExprBuilder` 的改动(恢复成 `if (!(folded instanceof NullLiteral) || !ansiEnabled || tryCast) return folded;`):`testLegacyInvalidIntegralCastKeepsTheTargetType`(expected `int` but was `void`)、`testAnsiTryCastKeepsTheTargetType`、`testSubqueryColumnAndCoalesceKeepTheType` 的子查询断言变红,改过的 `SparkParserTest` 两个用例、`SparkAnsiArithmeticRewriteTest` 那一条也变红(NullLiteral 不是 CastExpr / 类型是 NULL_TYPE)。`testAnsiInvalidCastStillRaisesAtEvaluation`、`testOtherTargetTypesOfAnInvalidString` 保持绿(对照)。
2. 保留 1 的修复、只撤 `SparkStatementBuilder` 的改动:`testDefaultOfAFoldedCastIsTheNullDefault` 变红(`DEFAULT cast('abc' AS INT) is not a literal`)。

注意:`typeOf` 辅助方法沿用 `SparkAnsiArithmeticRewriteTest.analyzedTypeof` 的写法(StringLiteral,或 typeof_internal 的 StringLiteral 子节点)。`coalesce(...)` 与子查询列如果分析成别的形状,辅助方法会报形状错误;这是测试写法问题,回报审计,不要放宽成"不检查"。

实施者命令(在 `fe/` 下):

```
mvn -o -pl fe-core test -DfailIfNoTests=false \
  -Dtest='SparkStringCastTypeTest,SparkParserTest,SparkAnsiArithmeticRewriteTest,SparkVersion42ParserTest,SparkFunctionAlignmentTest,SparkStatementDdlTest'
```

(与 progress-b5b 04:52 之后统一使用的 `mvn -o -pl fe-core test` 一致。)之后再跑整个 `com.starrocks.connector.parser.spark` 包,外加 `PartitionPruneTest`,确认原生方言计划不变(本改动只在 Spark 包)。

端到端:已部署 SR、Spark 方言下核对 §4 两张表的 typeof 与值,外加 §6 第 4 行视图 `v5b3` 的 `typeof(e)` = int,harness `typeof` 探针按施工说明 §3 补。

## 6 风险

- **解析结果形状变了**:LEGACY/TRY 的非法整型字符串 CAST 从 `NullLiteral` 变成 `CastExpr(NullLiteral)`。Spark 包内主代码里只有 `SparkStatementBuilder.columnDef` 靠 `instanceof NullLiteral` 识别,已同步改。原生代码在分析后做常量折叠,不受影响。
- 执行计划文本从 `NULL` 变成 `CAST(NULL AS INT)`,或在优化器折叠后显示为带类型的 `NULL`。断言计划文本的测试我在 Spark 测试目录里没找到,全包回归时留意。
- 视图:新建的 Spark 方言视图保存 `CAST(NULL AS INT)`,类型正确。修复前建的视图存的是 `NULL`,仍是 void,只能重建(在完成汇报里写一句)。
- `DEFAULT cast(null as int)` 从报 unsupported 变为接受(Spark 本来就接受),是放宽方向。

## 7 建议提交说明

```
[BugFix] Keep the target type of a folded Spark string cast

In the Spark dialect a constant CAST of an invalid string to TINYINT/SMALLINT/INT/BIGINT (non ANSI) and a
TRY_CAST of one (both modes) were folded at parse time into an untyped NULL literal, so typeof() printed void
and a subquery or view column over it had the NULL type. Spark 3.5.2 and 4.2.0 keep the target type (int).
Fold into CAST(NULL AS <target>) instead; an ANSI CAST of an invalid string still keeps the backend parser and
raises CAST_INVALID_INPUT at evaluation. A column DEFAULT of such a fold stays the NULL default.
```
