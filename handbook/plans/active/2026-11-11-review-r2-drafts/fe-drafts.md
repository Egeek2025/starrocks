# FE 实现草稿(整改单 2026-11-11 第二轮,FE 部分)

- 基线:`sr-worktrees/port41` HEAD `37dc17ce0cf`。草稿只写在 scratchpad,没有改仓库,也没有构建。
- 整套改动是一个补丁:`/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/drafts/fe/fe-all.patch`(29 个文件)。在 HEAD 上 `git apply --check` 通过。改后的完整文件在 `.../drafts/fe/new/`,原文件在 `.../drafts/fe/orig/`,按文件拆开的 diff 在 `.../drafts/fe/parts/`。下文各条贴的是对应 hunk;`SparkFunctionRewriter.java` 和 `SparkFunctionAlignmentTest.java` 同时涉及好几条,完整 diff 放在附录 A、B。
- 实测原始输出:Spark `.../drafts/fe/probe_spark.out`,SR(9030,Spark 方言)`.../drafts/fe/probe_sr.out`,用例 `.../drafts/fe/probe.sql`。
- FE 和 BE 之间的契约(要跟 BE 起草者对齐;FE 的单测依赖 functions.py 注册,注册之前 FE 测试会报 `No matching function`,不算"红"):

| 函数 | FE 传给 BE 的参数 | FE 期望的返回 |
|---|---|---|
| `spark_pmod` | 整数/浮点:两个参数是同一类型 T(TINYINT/SMALLINT/INT/BIGINT/FLOAT/DOUBLE);DECIMAL:两个参数各自保留 (p,s),宽度取 FE 解析出的重载(只注册 DECIMAL128 时就是 DECIMAL128(p1,s1), DECIMAL128(p2,s2)),两个 scale 可以不同 | T;DECIMAL 时 FE 把返回类型设成 Remainder 规则的 (p,s),宽度同重载 |
| `spark_unix_timestamp` | 新增 1 参重载 `(DATETIME)`、`(DATE)`、`(VARCHAR)` | BIGINT |
| `spark_from_unixtime` | `(BIGINT)`、`(BIGINT, VARCHAR)`;实参是 INT/DOUBLE 时由 FE 隐式转成 BIGINT | VARCHAR |
| `spark_upper`/`spark_lower` | `(VARCHAR)` | VARCHAR |
| `spark_bool_to_string` | `(BOOLEAN)` | VARCHAR |
| `spark_double_to_string`/`spark_float_to_string` | `(DOUBLE, TINYINT digit_mode)` / `(FLOAT, TINYINT digit_mode)`,digit_mode 是常量,FE 固定写 0(JDK17),1 是 SHORTEST | VARCHAR |
| `spark_decimal_to_{tinyint,smallint,int,bigint}` | DECIMAL32/64/128 都可能出现(DECIMAL256 不改写);只注册 DECIMAL128 时 FE 会隐式加宽 | 目标整数类型本身(外层 CAST 成为恒等) |

---

### N-B1 FE 实现草稿

**修改位置**

- `SparkFunctionRewriter.java:316-385` `rewritePmod`:只保留类型检查和 `sparkPmodPlan`,两个参数各 cast 一次(不再 `ctx.copyOf`),然后 `replace(node, FunctionSet.SPARK_PMOD, [dividend, divisor])`。
- 删掉 `:387-391` 的 `PMOD_MAX_DECIMAL_PRECISION`/`PMOD_MINIMUM_ADJUSTED_SCALE`/`PMOD_EXACT_ADD_PRECISION`、`:503-519` 的 `pmodDecimalResultType`、`:541-562` 的 `pmodDecimalSum`、`:582-589` 的 `pmodArg`。`:525-539` 的 `pmodOperand` 改为直接用参数本身(不复制)。
- `sparkPmodPlan`(`:459`):DECIMAL 分支返回 `new PmodPlan(null, leftDecimal, rightDecimal)`,结果类型交给分析器算。
- `rewritePmod` 的类型循环(`:330-339`)加上 `type.isDecimal256()` 时保留原生函数:Spark 没有这个类型,而且 DECIMAL256 的操作数放不进 DECIMAL128 重载。
- `DecimalV3FunctionAnalyzer.java:603` 在 `SPARK_CEIL_FLOOR_FUNCTIONS` 分支之后、`SPARK_TO_CHAR` 分支之前,新增 `spark_pmod` 分支:返回类型用 Remainder 规则,两个操作数各自保留 (p,s),宽度沿用解析出的重载。
- `FunctionSet.java:413` 之后加常量(本条用 `SPARK_PMOD`;所有新常量都在同一个 hunk 里)。
- 不再用到的静态导入:`and`、`arith`、`or`、`isNull`、`str`(`isNull`/`or`/`str` 也随 N-S3 一起删掉)。

**代码**

`SparkFunctionRewriter.java` 的完整 diff 见附录 A(pmod 是前几个 hunk)。

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/analyzer/DecimalV3FunctionAnalyzer.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/analyzer/DecimalV3FunctionAnalyzer.java
@@ -620,6 +620,28 @@
             newFn = fn.copy();
             newFn.setRetType(returnType);
             newFn.setArgsType(argTypes.toArray(new Type[0]));
+        } else if (FunctionSet.SPARK_PMOD.equals(fnName) && argumentTypes.length == 2
+                && argumentTypes[0].isDecimalV3() && argumentTypes[1].isDecimalV3()) {
+            // Spark pmod of two DECIMALs: the Spark dialect casts each operand once to its Spark operand type
+            // (SparkFunctionRewriter.rewritePmod), and the result is Pmod.resultDecimalType, the Remainder rule:
+            // the scale is the wider scale and the precision the narrower integer width plus that scale. Both
+            // operands are Spark DECIMALs (at most 38 digits), so the precision never exceeds the wider operand.
+            // Each operand keeps its own precision and scale (the backend aligns the scales itself), in the width
+            // of the resolved overload: the implicit cast rule then only widens, and the result fits that width.
+            ScalarType left = (ScalarType) argumentTypes[0];
+            ScalarType right = (ScalarType) argumentTypes[1];
+            int scale = Math.max(left.getScalarScale(), right.getScalarScale());
+            int precision = Math.min(left.getScalarPrecision() - left.getScalarScale(),
+                    right.getScalarPrecision() - right.getScalarScale()) + scale;
+            Type[] fnArgs = fn.getArgs();
+            newFn = fn.copy();
+            newFn.setArgsType(new Type[] {
+                    TypeFactory.createDecimalV3Type(fnArgs[0].getPrimitiveType(), left.getScalarPrecision(),
+                            left.getScalarScale()),
+                    TypeFactory.createDecimalV3Type(fnArgs[1].getPrimitiveType(), right.getScalarPrecision(),
+                            right.getScalarScale())});
+            newFn.setRetType(TypeFactory.createDecimalV3Type(fn.getReturnType().getPrimitiveType(), precision,
+                    scale));
         } else if (FunctionSet.SPARK_TO_CHAR.equals(fnName)) {
             // The backend formats with the argument's own precision and scale, so the normalized
             // DECIMAL128(p, s) from normalizeDecimalArgTypes has to reach the function signature: with the
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java
+++ b/fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java
@@ -411,6 +411,25 @@
     public static final String SPARK_PERCENTILE_APPROX = "spark_percentile_approx";
     // Spark to_char/to_varchar on a number: formats with the DECIMAL's own precision and scale.
     public static final String SPARK_TO_CHAR = "spark_to_char";
+    // Spark dialect scalar functions of the second 2026-11-11 review (registered in gensrc/script/functions.py).
+    // pmod with the dividend's sign eliminated, each argument evaluated once (N-B1).
+    public static final String SPARK_PMOD = "spark_pmod";
+    // epoch conversions with an instant before 1970 (N-I1); spark_unix_timestamp also has the pattern form.
+    public static final String SPARK_UNIX_TIMESTAMP = "spark_unix_timestamp";
+    public static final String SPARK_FROM_UNIXTIME = "spark_from_unixtime";
+    // Unicode case mapping independent of lower_upper_support_utf8 (N-I3).
+    public static final String SPARK_UPPER = "spark_upper";
+    public static final String SPARK_LOWER = "spark_lower";
+    // Spark's string cast of BOOLEAN (true/false) and of DOUBLE/FLOAT (Java Double/Float.toString) (N-I7, N-I8);
+    // the DOUBLE/FLOAT functions take a constant TINYINT digit mode, see SparkFunctionRewriter.SPARK_DIGIT_MODE.
+    public static final String SPARK_BOOL_TO_STRING = "spark_bool_to_string";
+    public static final String SPARK_DOUBLE_TO_STRING = "spark_double_to_string";
+    public static final String SPARK_FLOAT_TO_STRING = "spark_float_to_string";
+    // Spark's non ANSI DECIMAL to integer cast: truncation toward zero, then the low bits of the integer (N-S4).
+    public static final String SPARK_DECIMAL_TO_TINYINT = "spark_decimal_to_tinyint";
+    public static final String SPARK_DECIMAL_TO_SMALLINT = "spark_decimal_to_smallint";
+    public static final String SPARK_DECIMAL_TO_INT = "spark_decimal_to_int";
+    public static final String SPARK_DECIMAL_TO_BIGINT = "spark_decimal_to_bigint";
     public static final String ARRAY_CONCAT = "array_concat";
     public static final String ARRAY_DIFFERENCE = "array_difference";
     public static final String ARRAY_INTERSECT = "array_intersect";
@@ -637,6 +656,8 @@
     public static final String SESSION_USER = "session_user";
 
     public static final String CURRENT_USER = "current_user";
+    // Spark's current_user()/user(): the bare user name, an information function folded at analysis (N-I2)
+    public static final String SPARK_CURRENT_USER = "spark_current_user";
     public static final String CURRENT_ROLE = "current_role";
     public static final String CURRENT_GROUP = "current_group";
     public static final String CURRENT_WAREHOUSE = "current_warehouse";
@@ -920,6 +941,7 @@
             .add(USER)
             .add(SESSION_USER)
             .add(CURRENT_USER)
+            .add(SPARK_CURRENT_USER)
             .add(CURRENT_ROLE)
             .add(CURRENT_GROUP)
             .add(CURRENT_WAREHOUSE)
```

**单测**(`SparkFunctionAlignmentTest`,完整 diff 见附录 B)

- 新增 `testPmodEvaluatesEachArgumentOnce`:INT、DOUBLE、DECIMAL 三种 rand 参数,断言计划含 `spark_pmod(`,而且 `StringUtils.countMatches(plan, "rand(") == 1`。现状下 9030 的 explain 里 `rand()` 出现 4 次,所以测试会失败。
- `testPmodIsRebuiltFromTheModOperator` 改名为 `testPmodRunsTheSparkFunction`(断言函数名是 `spark_pmod`、db 为 null、计划不含 `if(`/`%`)。`testPmodDecimalIsRebuiltFromTheModOperator` 改名为 `testPmodDecimalRunsTheSparkFunction`,并加一条 decimal(38,20)/decimal(38,0) 的结果类型断言(38,20)。`testPmodStringArgumentIsDouble` 里的 `"if"` 改成 `FunctionSet.SPARK_PMOD`。
- `testPmodDecimalResultTypesMatchSpark`:13 处 `assertEquals(TypeFactory.createDecimalV3NarrowestType(p, s), …)` 改为新 helper `assertDecimal(p, s, type)`,只比精度和 scale。原因是 `spark_pmod` 返回的是重载的宽度,只注册 DECIMAL128 时会是 DECIMAL128(3,1),不再是 DECIMAL32(3,1)。期望值和原测试一样,来自 Spark 3.5.2 实测。

**同步文本**

- csv 第 51 行(pmod):layer `fe` 改为 `fe+be`,notes 改为:`"N-B1 (2nd review 2026-11-11): analysis rewrite casts each argument once to its Spark operand type and runs spark_pmod (r = a % b, (r + b) % b when r < 0; DECIMAL r + b when r < 0 and b > 0; NULL for a NULL argument or b = 0), so a non-deterministic argument is evaluated once (pmod(cast(rand()*100 as int)-50, 7) stays in [0, 7)); type matrix follows Spark (...原文...); still native for LARGEINT and DECIMAL256"`。完整行见 `new/tools/spark-compat/golden/function_status.csv`。
- docs/en 第 61 行:`**\`pmod\` with \`LARGEINT\` arguments**: Spark has no \`LARGEINT\` type, so a \`LARGEINT\` argument runs the native StarRocks function.` 改为 `**\`pmod\` with \`LARGEINT\` or \`DECIMAL256\` arguments**: Spark has neither type, so such an argument runs the native StarRocks function.`。"Functions with Spark values" 新增一条 `pmod` (`spark_pmod`)(全文见 N-I7/文档 diff)。
- probes/math.sql 追加两行:
  ```
  # N-B1: every argument is evaluated once, so a random dividend stays in [0, 7)
  math_pmod_rand_int ||| SELECT min(p) >= 0 AND max(p) < 7 v FROM (SELECT pmod(cast(rand()*100 as int) - 50, 7) p FROM (SELECT explode(sequence(1, 200000)) g) t) t2
  math_pmod_rand_dbl ||| SELECT min(p) >= 0 AND max(p) < 7 v FROM (SELECT pmod(rand()*100 - 50, 7) p FROM (SELECT explode(sequence(1, 200000)) g) t) t2
  ```
  (值不能直接比较,只比布尔结果;实测 Spark 为 0/6 和 2.75e-05/6.99999,SR 现状为 -6/6 和 -6.99994/6.99996。)
- allowlist:没有 pmod 条目,不用改。

**风险与停下条件**

- 跟 BE 的契约:DECIMAL 两个操作数的 scale 不同,BE 要自己对齐(按整改单用 int256)。如果 BE 起草者把 DECIMAL 重载写成"两个参数同一类型",FE 就必须先把两边 cast 成公共类型,而公共类型可能超过 38 位(decimal(38,0) 配 decimal(38,37))。遇到这种情况停下回报,不能 FE 自己截断。
- 字符串和整数混用时,FE 会把 `cast(rand()*100 as int) - 50` 当成 BIGINT(SR 的 INT 减 TINYINT 得 BIGINT),而 Spark 是 INT。这是原来类型矩阵就有的问题,本条不处理。
- 如果 `assertDecimal` 显示宽度不是重载宽度(比如 FE 选中了 DECIMAL32 重载、结果却是 DECIMAL128),说明 `fn.getArgs()` 和实际宽度不一致,停下回报。

---

### N-I1 FE 实现草稿

**修改位置**

- `SparkDateTimeFunctions.java:172-187`:`from_unixtime` 的 1 参和 2 参形式一律改为 `fn(FunctionSet.SPARK_FROM_UNIXTIME, c.args())`,删掉原来的 `%` 翻译和 `date_format(from_unixtime)` 路径。
- `:188-195`:`unix_timestamp`/`to_unix_timestamp` 的 1 参和 2 参形式都改为 `spark_unix_timestamp`,0 参形式保持 `unix_timestamp()`。
- 删掉不再使用的 `DEFAULT_PATTERN`(`:59`),补 `import com.starrocks.catalog.FunctionSet`,并在类 Javadoc 里补一段说明。

**代码**

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkDateTimeFunctions.java
+++ b/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkDateTimeFunctions.java
@@ -15,6 +15,7 @@
 package com.starrocks.connector.parser.spark.function;
 
 import com.google.common.collect.ImmutableMap;
+import com.starrocks.catalog.FunctionSet;
 import com.starrocks.connector.parser.spark.function.JavaDateTimePatternTranslator.UnsupportedPatternException;
 import com.starrocks.sql.ast.expression.CastExpr;
 import com.starrocks.sql.ast.expression.Expr;
@@ -55,10 +56,15 @@
  * {@code to_unix_timestamp} call with a pattern therefore runs on {@code spark_to_date},
  * {@code spark_to_timestamp} or {@code spark_unix_timestamp}, which implement the Spark 3.5
  * {@code timeParserPolicy=LEGACY} rules.
+ *
+ * <p>The epoch conversions have no instant before 1970 in StarRocks: the one argument {@code unix_timestamp}
+ * clamps it to 0 and {@code from_unixtime} returns NULL for a negative value, while Spark returns the negative
+ * second count and the pre-1970 wall time. The one argument {@code unix_timestamp}/{@code to_unix_timestamp}
+ * therefore runs on {@code spark_unix_timestamp} as well (its DATETIME, DATE and VARCHAR overloads), and every
+ * {@code from_unixtime} call runs on {@code spark_from_unixtime}, which formats with the
+ * {@code spark_date_format} rules.
  */
 final class SparkDateTimeFunctions {
-    private static final String DEFAULT_PATTERN = "yyyy-MM-dd HH:mm:ss";
-
     // timestampadd units to the StarRocks function that adds them
     private static final Map<String, String> ADD_FUNCTIONS = ImmutableMap.<String, String>builder()
             .put("year", "years_add").put("quarter", "quarters_add").put("month", "months_add")
@@ -169,27 +175,17 @@
             }
             return fn("spark_date_format", asDatetime(c.arg(0)), c.arg(1));
         });
-        register("from_unixtime", c -> {
-            if (c.size() == 1) {
-                return fn("from_unixtime", c.arg(0));
-            }
-            if (c.size() != 2) {
-                return null;
-            }
-            String pattern = constStr(c.arg(1));
-            if (DEFAULT_PATTERN.equals(pattern)) {
-                return fn("from_unixtime", c.arg(0));
-            }
-            String mysql = pattern == null ? null : exactMysqlFormat(pattern);
-            if (mysql != null) {
-                return fn("date_format", cast(DateType.DATETIME, fn("from_unixtime", c.arg(0))), str(mysql));
-            }
-            return fn("spark_date_format", cast(DateType.DATETIME, fn("from_unixtime", c.arg(0))), c.arg(1));
-        });
+        // N-I1 of the second 2026-11-11 review: the native from_unixtime returns NULL for a negative epoch, and
+        // the old % translation formatted the native result, so it was wrong for the same values. Every form runs
+        // on the Spark backend function; the one argument form uses the default pattern yyyy-MM-dd HH:mm:ss.
+        register("from_unixtime", c -> c.size() == 1 || c.size() == 2
+                ? fn(FunctionSet.SPARK_FROM_UNIXTIME, c.args()) : null);
+        // the one and two argument forms are Spark conversions with a pre-1970 instant; the zero argument form is
+        // the current time, which the native function already returns
         for (String name : new String[] {"unix_timestamp", "to_unix_timestamp"}) {
             register(name, c -> {
-                if (c.size() == 2) {
-                    return fn("spark_unix_timestamp", c.arg(0), c.arg(1));
+                if (c.size() == 1 || c.size() == 2) {
+                    return fn(FunctionSet.SPARK_UNIX_TIMESTAMP, c.args());
                 }
                 return fn("unix_timestamp", c.args());
             });
```

**单测**

```diff
--- a/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkDateTimeFormatAlignmentTest.java
+++ b/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkDateTimeFormatAlignmentTest.java
@@ -233,4 +233,41 @@
                 "spark_to_char(CAST(12 AS DECIMAL128(38,18)), '000')",
                 rewritten("select to_varchar(12, '000') from tall"));
     }
+
+    @Test
+    public void testOneArgUnixTimestampUsesSparkFunction() throws Exception {
+        // N-I1 of the second 2026-11-11 review, measured with time_zone Asia/Shanghai: Spark 3.5.2 returns
+        // -302472000, -315648000, -28860 and -28860 for the four conversions below and '1969-12-31 23:59:00' for
+        // from_unixtime(-28860); the native one argument unix_timestamp clamps to 0 and from_unixtime is NULL.
+        Assertions.assertEquals(
+                "spark_unix_timestamp(CAST('1960-06-01 12:00:00' AS DATETIME))",
+                rewritten("select unix_timestamp(cast('1960-06-01 12:00:00' as timestamp)) from tall"));
+        Assertions.assertEquals(
+                "spark_unix_timestamp(CAST('1960-01-01' AS DATE))",
+                rewritten("select unix_timestamp(cast('1960-01-01' as date)) from tall"));
+        Assertions.assertEquals(
+                "spark_unix_timestamp('1969-12-31 23:59:00')",
+                rewritten("select unix_timestamp('1969-12-31 23:59:00') from tall"));
+        Assertions.assertEquals(
+                "spark_unix_timestamp(th)",
+                rewritten("select to_unix_timestamp(th) from tall"));
+        Assertions.assertEquals("spark_from_unixtime(-28860)", rewritten("select from_unixtime(-28860) from tall"));
+        // the DATETIME, DATE and VARCHAR overloads all resolve
+        assertPlanContains("select unix_timestamp(th), unix_timestamp(ti), unix_timestamp(ta) from tall",
+                "spark_unix_timestamp(");
+        assertPlanContains("select from_unixtime(td) from tall", "spark_from_unixtime(");
+        // the zero argument form is the current time and stays native
+        Assertions.assertEquals("unix_timestamp()", rewritten("select unix_timestamp() from tall"));
+    }
+
+    @Test
+    public void testFromUnixtimeWithPatternUsesSparkFunction() {
+        // the old % translation formatted the native from_unixtime, which is NULL for a negative epoch, so every
+        // pattern goes to the backend function (Spark: from_unixtime(-28860, 'yyyy-MM-dd') is '1969-12-31')
+        Assertions.assertEquals("spark_from_unixtime(td, 'yyyy-MM-dd')",
+                rewritten("select from_unixtime(td, 'yyyy-MM-dd') from tall"));
+        Assertions.assertEquals("spark_from_unixtime(td, 'yyyy-MM-dd HH:mm:ss')",
+                rewritten("select from_unixtime(td, 'yyyy-MM-dd HH:mm:ss') from tall"));
+        Assertions.assertEquals("spark_from_unixtime(td, ta)", rewritten("select from_unixtime(td, ta) from tall"));
+    }
 }
```

```diff
--- a/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkFunctionTest.java
+++ b/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkFunctionTest.java
@@ -71,7 +71,7 @@
         assertPlanContains("select to_date(ta, 'yyyy-MM-dd') from tall", "spark_to_date", "yyyy-MM-dd");
         assertPlanContains("select unix_timestamp(ta, 'yyyy-MM-dd') from tall", "spark_unix_timestamp",
                 "yyyy-MM-dd");
-        assertPlanContains("select from_unixtime(v1, 'yyyy') from t0", "%Y");
+        assertPlanContains("select from_unixtime(v1, 'yyyy') from t0", "spark_from_unixtime", "yyyy");
         // trap 17: trunc(date, format) is date_trunc(format, date)
         assertPlanContains("select trunc(ti, 'month') from tall", "date_trunc", "month");
         assertPlanContains("select date_trunc('day', th) from tall", "date_trunc");
```

- 现有测试会受影响:`SparkFunctionTest.testDateFunctions` 第 74 行原来断言 `from_unixtime(v1,'yyyy')` 含 `%Y`,已改为断言含 `spark_from_unixtime`;`SparkFunctionDispositionTest` 里 `from_unixtime` 的映射改为 `spark_from_unixtime`(见 N-I3 的 diff)。
- 测试里的值(-302472000、-315648000、-28860、-28860、`1969-12-31 23:59:00`、`from_unixtime(-28860,'yyyy-MM-dd')='1969-12-31'`、`from_unixtime(-1)='1970-01-01 07:59:59'`)都是本机 Spark 3.5.2 实测(LEGACY,Asia/Shanghai)。SR 现状分别是 0、0、0、0、NULL、NULL、NULL。

**同步文本**

- csv 第 6 行:`accept_documented` 改为 `aligned`,notes 写 N-I1 的说明(完整行见 new csv)。第 7 行(from_unixtime)notes 改为 1/2 参都走 `spark_from_unixtime`。
- docs/en 删除第 57 行整条 "**Unix timestamp conversion before 1970**",在 "Functions with Spark values" 新增一条 `unix_timestamp`/`to_unix_timestamp`/`from_unixtime`。第 78 行 "For formatting, a constant format that has an exact MySQL equivalent keeps the native function" 改为 "For `date_format`, …",因为 from_unixtime 已经不保留原生函数了。
- allowlist:删除 `dt_unix_timestamp_1` 的 CORRECTED、LEGACY 两行(原第 29、30 行)。先跑 harness,确认它报"过期"再删。
- probes/datetime.sql 追加:
  ```
  # N-I1: pre-1970 instants (Asia/Shanghai): Spark -302472000, -315648000, -28860, -28860
  dt_unix_ts_pre1970 ||| SELECT unix_timestamp(cast('1960-06-01 12:00:00' as timestamp)) a, unix_timestamp(cast('1960-01-01' as date)) b, unix_timestamp('1969-12-31 23:59:00') c, to_unix_timestamp(cast('1969-12-31 23:59:00' as timestamp)) d
  dt_from_unixtime_neg ||| SELECT from_unixtime(-28860) a, from_unixtime(-28860, 'yyyy-MM-dd') b, from_unixtime(-1) c, from_unixtime(cast(NULL as bigint)) d
  dt_unix_ts_bad ||| SELECT unix_timestamp('bad') a, unix_timestamp(cast(NULL as timestamp)) b, to_unix_timestamp(cast('1960-01-01' as date)) c
  ```

**风险与停下条件**

- 参数是 INT 时,`unix_timestamp(1)` 在 Spark 里是 DATATYPE_MISMATCH,SR 的重载解析可能会选到 VARCHAR 或 DATETIME 重载,静默得到一个值。如果 BE 只注册了这三个重载,这条要在报告里列为残留。
- `from_unixtime(x)` 原来在 x 很大时的"%"翻译会走分区裁剪规则吗?不会:`SimplifiedDateColumnPredicateRule` 只认 `date_format(col, …)`,from_unixtime 不受影响。
- 测试里 `rewritten("select from_unixtime(-28860) …")` 期望 `spark_from_unixtime(-28860)`;如果 Spark 解析把负号留成一元 ArithmeticExpr,打印可能是 `-28860` 或 `(-28860)`。按实际打印结果改期望,这不是逻辑问题。

---

### N-I2 FE 实现草稿(推荐方案:裸用户名)

**修改位置**

- `FunctionSet.java:639`:新增 `SPARK_CURRENT_USER = "spark_current_user"`,并加进 `INFORMATION_FUNCTIONS`(`:921`)。
- `SparkExprBuilder.visitCurrentLike`(`:659-672`):`CURRENT_USER` 和 `USER` 关键字都生成 `new InformationFunction("SPARK_CURRENT_USER")`。
- `SparkMathAggFunctions.java:336-339`:括号形式 `user()`/`current_user()` 也一样。`session_user` 继续不注册:现有测试 `testSessionUserIsNotASparkFunction` 断言 Spark 3.5.2 没有这个函数。整改单里写的"session_user() 也改"与此矛盾,按现有测试和 Spark 实际处理,不改。
- `ExpressionAnalyzer.visitInformationFunction`(`:1762` 之后):新分支 `node.setStrValue(session.getCurrentUserIdentity().getUser())`。取 currentUserIdentity,也就是 EXECUTE AS 之后实际执行的用户,而不是登录用户。
- `AstBuilder.visitSimpleFunctionCall`(`:8191`,`SESSION_USER` 之后):解析 `spark_current_user()`(无参数)时还原成 InformationFunction。原因是视图文本由 `ExprExplainVisitor.visitInformationFunction` 打印成 `SPARK_CURRENT_USER()`,再解析时默认语法不认识这个关键字。

**代码**

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkMathAggFunctions.java
+++ b/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkMathAggFunctions.java
@@ -333,9 +333,13 @@
         // that both spellings agree. A call with an argument is left as written, so the resolver reports it
         // instead of silently resolving it as the zero argument information function. session_user is not a
         // Spark 3.5.2 function (it fails as an unresolved routine), so it is deliberately not registered.
+        // Spark returns the bare user name ("app"), the StarRocks USER/CURRENT_USER the MySQL form
+        // 'user'@'host', which a row filter such as current_user() = 'alice' never matches (N-I2 of the second
+        // 2026-11-11 review): both names run SPARK_CURRENT_USER, folded at analysis to the user the statement
+        // runs as.
         register("user", c -> c.size() == 0
-                ? new InformationFunction(FunctionSet.USER.toUpperCase(), c.pos()) : null);
+                ? new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), c.pos()) : null);
         register("current_user", c -> c.size() == 0
-                ? new InformationFunction(FunctionSet.CURRENT_USER.toUpperCase(), c.pos()) : null);
+                ? new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), c.pos()) : null);
     }
 }
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkExprBuilder.java
+++ b/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/SparkExprBuilder.java
@@ -18,6 +18,7 @@
 import com.starrocks.catalog.FunctionSet;
 import com.starrocks.common.util.DateUtils;
 import com.starrocks.connector.parser.spark.function.SparkFunctionCallTranslator;
+import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
 import com.starrocks.sql.analyzer.SemanticException;
 import com.starrocks.sql.ast.OrderByElement;
 import com.starrocks.sql.ast.ParseNode;
@@ -665,9 +666,11 @@
                 return functionTranslator.translate(
                         new FunctionCallExpr("current_timestamp", new ArrayList<>(), pos));
             case SparkSqlBaseLexer.CURRENT_USER:
-                return new InformationFunction(FunctionSet.CURRENT_USER.toUpperCase(), pos);
             default:
-                return new InformationFunction("USER", pos);
+                // CURRENT_USER and USER: Spark returns the bare user name, while the StarRocks USER and
+                // CURRENT_USER information functions return the MySQL form 'user'@'host' (N-I2 of the second
+                // 2026-11-11 review), so both run the Spark variant
+                return new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), pos);
         }
     }
 
@@ -702,7 +705,9 @@
             return foldStringCast(((StringLiteral) value).getValue(), targetType, ansiEnabled || tryCast,
                     ansiEnabled && !tryCast, pos(ctx));
         }
-        if (!tryCast && !(value instanceof LiteralExpr) && isSparkStringParsedIntegral(targetType.getPrimitiveType())) {
+        // A DECIMAL literal is marked as well: CAST(12345678901.9 AS INT) wraps in Spark like a DECIMAL column (N-S4)
+        boolean markedSource = !(value instanceof LiteralExpr) || value instanceof DecimalLiteral;
+        if (!tryCast && markedSource && isSparkStringParsedIntegral(targetType.getPrimitiveType())) {
             // A non-constant source needs the Spark parser at runtime: the source type is not known until analysis,
             // so the call is only marked here and rewritten by SparkFunctionRewriter once the types are known.
             String marker = castSourceMarker(targetType.getPrimitiveType());
@@ -710,7 +715,17 @@
             source.setSparkDialect(true);
             return new CastExpr(new TypeDef(targetType), source, pos(ctx));
         }
-        return new CastExpr(new TypeDef(targetType), value, pos(ctx));
+        CastExpr cast = new CastExpr(new TypeDef(targetType), value, pos(ctx));
+        if (targetType.isStringType() && !(value instanceof StringLiteral) && !(value instanceof NullLiteral)) {
+            // Spark renders a BOOLEAN as true/false and a DOUBLE/FLOAT with Java's toString (N-I7, N-I8), for
+            // CAST and TRY_CAST alike. The source type is known at analysis time only, so the cast is wrapped in a
+            // marker that SparkFunctionRewriter turns into the Spark backend function or into an identity coalesce.
+            FunctionCallExpr marker = new FunctionCallExpr(SparkFunctionRewriter.CAST_STRING_SOURCE_MARKER,
+                    Lists.newArrayList(cast), pos(ctx));
+            marker.setSparkDialect(true);
+            return marker;
+        }
+        return cast;
     }
 
     /**
```

(上面这个 diff 也包含 N-I7/N-I8/N-S4 对 `visitCast` 的改动。)

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java
@@ -1762,6 +1762,12 @@
             } else if (funcType.equalsIgnoreCase(FunctionSet.CURRENT_USER)) {
                 node.setType(VarcharType.VARCHAR);
                 node.setStrValue(session.getCurrentUserIdentity().toString());
+            } else if (funcType.equalsIgnoreCase(FunctionSet.SPARK_CURRENT_USER)) {
+                // Spark's current_user()/user(): the bare name of the user the statement runs as, without the
+                // 'user'@'host' form of the MySQL functions above. A view stores SPARK_CURRENT_USER() and folds it
+                // again for the user who queries it, as Spark does.
+                node.setType(VarcharType.VARCHAR);
+                node.setStrValue(session.getCurrentUserIdentity().getUser());
             } else if (funcType.equalsIgnoreCase(FunctionSet.CURRENT_ROLE)) {
                 node.setType(VarcharType.VARCHAR);
                 AuthorizationMgr manager = GlobalStateMgr.getCurrentState().getAuthorizationMgr();
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/parser/AstBuilder.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/parser/AstBuilder.java
@@ -8192,6 +8192,11 @@
             return new InformationFunction(FunctionSet.SESSION_USER.toUpperCase());
         }
 
+        // the stored text of the Spark current_user()/user() (a view created in the Spark dialect)
+        if (functionName.equalsIgnoreCase(FunctionSet.SPARK_CURRENT_USER) && context.expression().isEmpty()) {
+            return new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), pos);
+        }
+
         if (functionName.equalsIgnoreCase(FunctionSet.SESSION_ID)) {
             return new InformationFunction(FunctionSet.SESSION_ID.toUpperCase());
         }
```

**单测**

```diff
--- a/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkInformationFunctionAlignmentTest.java
+++ b/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkInformationFunctionAlignmentTest.java
@@ -15,11 +15,15 @@
 package com.starrocks.connector.parser.spark;
 
 import com.starrocks.catalog.FunctionSet;
+import com.starrocks.server.GlobalStateMgr;
+import com.starrocks.sql.analyzer.Analyzer;
+import com.starrocks.sql.ast.CreateViewStmt;
 import com.starrocks.sql.ast.QueryStatement;
 import com.starrocks.sql.ast.SelectRelation;
 import com.starrocks.sql.ast.StatementBase;
 import com.starrocks.sql.ast.expression.Expr;
 import com.starrocks.sql.ast.expression.InformationFunction;
+import com.starrocks.sql.parser.SqlParser;
 import com.starrocks.type.VarcharType;
 import org.junit.jupiter.api.Assertions;
 import org.junit.jupiter.api.BeforeAll;
@@ -63,15 +67,46 @@
     @Test
     public void testParenthesizedNamesAreInformationFunctions() {
         InformationFunction user = informationFunction("select user()");
-        Assertions.assertEquals(FunctionSet.USER.toUpperCase(), user.getFuncType());
+        Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), user.getFuncType());
         Assertions.assertEquals(VarcharType.VARCHAR, user.getType());
 
         InformationFunction currentUser = informationFunction("select current_user()");
-        Assertions.assertEquals(FunctionSet.CURRENT_USER.toUpperCase(), currentUser.getFuncType());
+        Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), currentUser.getFuncType());
         Assertions.assertEquals(VarcharType.VARCHAR, currentUser.getType());
     }
 
     @Test
+    public void testUserReturnsBareName() throws Exception {
+        // N-I2 of the second 2026-11-11 review: Spark 3.5.2 returns the bare user name (app, app, and
+        // current_user() = 'app' is true); the StarRocks USER/CURRENT_USER return 'root'@'127.0.0.1' / 'root'@'%'
+        for (String sql : new String[] {"select user()", "select current_user()", "select current_user",
+                "select user"}) {
+            InformationFunction function = informationFunction(sql);
+            Assertions.assertEquals("root", function.getStrValue(), sql);
+        }
+        assertPlanContains("select current_user() = 'root', instr(current_user(), '@') = 0 from t0", "TRUE");
+        assertPlanNotContains("select current_user() from t0", "@");
+    }
+
+    @Test
+    public void testViewKeepsTheBareUserName() throws Exception {
+        // the view text stores SPARK_CURRENT_USER(), which the default grammar parses back into the information
+        // function and folds for the user who queries the view, as Spark evaluates current_user() at query time
+        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse(
+                "CREATE VIEW v_spark_user AS SELECT current_user() AS u, user() AS w FROM t0",
+                connectContext.getSessionVariable()).get(0);
+        Analyzer.analyze(createView, connectContext);
+        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
+        connectContext.getSessionVariable().setSqlDialect("");
+        try {
+            assertPlanContains("select u, w from v_spark_user", "'root'");
+            assertPlanNotContains("select u, w from v_spark_user", "@");
+        } finally {
+            connectContext.getSessionVariable().setSqlDialect("spark");
+        }
+    }
+
+    @Test
     public void testParenthesizedAndKeywordFormsAgree() {
         // visitCurrentLike handles the bare CURRENT_USER and USER keywords; the rule maps the parenthesized
         // spelling to the same information function so the two cannot drift apart.
@@ -79,6 +114,8 @@
                 informationFunction("select current_user()").getFuncType());
         Assertions.assertEquals(informationFunction("select user").getFuncType(),
                 informationFunction("select user()").getFuncType());
+        Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(),
+                informationFunction("select current_user").getFuncType());
     }
 
     @Test
```

- 期望值:Spark 3.5.2 实测 `user()`、`current_user()` 都是 `app`,`current_user() = 'app'` 为 true,`instr(current_user(),'@') = 0` 为 true;SR 现状是 `'root'@'127.0.0.1'`、`'root'@'%'`、0、0。单测环境的用户是 root,所以断言 `root`。

**同步文本**

- csv 第 132 行(user)改写 notes,disposition 仍是 aligned(内容见 new csv)。csv 里没有 current_user 行。
- docs/en 第 43 行:`… and return the login identity.` 改为 `… and return the bare user name, as Spark does (\`current_user()\` is \`alice\`, not \`'alice'@'%'\`), so a row filter such as \`WHERE owner = current_user()\` matches. A view stores the call and evaluates it for the user who queries the view.`
- allowlist:删除 `env_user_value` 的 LEGACY、CORRECTED 两行(原第 256、257 行)。
- probes/environment.sql:把 `env_user_value ||| SELECT user() v, current_user() w` 换成
  ```
  # N-I2: the bare user name (the two engines run as different users, so only the form is compared)
  env_user_bare ||| SELECT instr(user(), '@') = 0 a, instr(current_user(), '@') = 0 b, instr(current_user(), '''') = 0 c, user() = current_user() d
  ```

**风险与停下条件**

- 默认方言里也可以直接调用 `spark_current_user()`(经 AstBuilder 解析),这是为了能还原视图而带来的副作用,和其他 `spark_*` 内置函数的处境一样。
- 如果某个执行路径里 `getCurrentUserIdentity()` 为 null(例如内部任务),这个分支会抛 NPE。原有的 CURRENT_USER 分支有同样的问题,没有额外处理。

---

### N-I3 FE 实现草稿

**修改位置**

- `SparkStringFunctions.registerAliases`(`:63-70`):`alias("upper"/"ucase", SPARK_UPPER)`、`alias("lower"/"lcase", SPARK_LOWER)`。`alias` 内部的 `rename` 会设置 `sparkDialect=true`,分析期 `checkAligned("spark_upper")` 不是 Spark 函数名,直接放行。
- `SparkFunctionAlignment.java:115-122`:从 ACCEPT_DOCUMENTED 删除这 4 项,并修改类注释。
- `ScalarOperatorFunctions.java:1559` 之后:注册 `spark_lower`/`spark_upper` 的常量折叠,用 `toLowerCase/toUpperCase(Locale.ROOT)`。

**代码**

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkStringFunctions.java
+++ b/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkStringFunctions.java
@@ -14,6 +14,7 @@
 
 package com.starrocks.connector.parser.spark.function;
 
+import com.starrocks.catalog.FunctionSet;
 import com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.Call;
 import com.starrocks.sql.ast.expression.ArithmeticExpr;
 import com.starrocks.sql.ast.expression.ArrayExpr;
@@ -68,6 +69,14 @@
         alias("endswith", "ends_with");
         alias("base64", "to_base64");
         alias("unbase64", "from_base64");
+        // N-I3 of the second 2026-11-11 review: Spark maps the case with the Java Unicode mapping for every value
+        // (UTF8String.toUpperCase/toLowerCase), while the StarRocks column path maps ASCII only unless the session
+        // enables lower_upper_support_utf8. A session variable must not decide the semantics of a persisted call,
+        // so the Spark dialect runs the backend functions that always map Unicode.
+        alias("upper", FunctionSet.SPARK_UPPER);
+        alias("ucase", FunctionSet.SPARK_UPPER);
+        alias("lower", FunctionSet.SPARK_LOWER);
+        alias("lcase", FunctionSet.SPARK_LOWER);
         // regexp_like/rlike are the boolean regexp of Spark; the pattern runs on RE2, so a constant Java-only
         // construct has to be rejected here as well
         for (String name : new String[] {"regexp_like", "rlike", "regexp"}) {
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionAlignment.java
+++ b/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionAlignment.java
@@ -88,8 +88,9 @@
     /**
      * Measured differences that the plan accepts and records instead of rewriting: D1 (NaN and Infinity become
      * NULL in StarRocks, catalog 2.4 #12-#18), the narrower Spark types with the true value kept (catalog 2.6),
-     * the pending probes (2.4 #24), the re-serialized JSON text (2.4 #10), the ASCII-only case mapping of a
-     * column value (I6 of the 2026-11-11 review) and the engine identity (2.4 #19).
+     * the pending probes (2.4 #24), the re-serialized JSON text (2.4 #10) and the engine identity (2.4 #19).
+     * The case mapping of upper/lower/ucase/lcase is no longer accepted: it runs spark_upper/spark_lower (N-I3 of
+     * the second 2026-11-11 review).
      * A name here is a known difference, not a proof of equivalence, so it must not grow without a plan entry.
      */
     public static final Map<String, String> ACCEPT_DOCUMENTED;
@@ -111,15 +112,6 @@
         accepted.put("map_entries", "2.4 #24: the struct field names pending");
         // catalog 2.4 #10: the raw JSON text differs, the parsed values do not.
         accepted.put("get_json_object", "2.4 #10: the nested JSON text is re-serialized");
-        // I6 of the 2026-11-11 review: Spark maps the value with Java's Unicode case mapping (UTF8String falls
-        // back to String.toUpperCase/toLowerCase for a non ASCII string), while the StarRocks column path maps
-        // ASCII only unless the session enables lower_upper_support_utf8, which defaults to false. A constant is
-        // folded in the frontend with the Java mapping, so a column value and a constant of the same string can
-        // differ. Measured on the 4.1 build 2026-11-11: upper(concat(s, 'ß')) stays 'ß' and upper('ß') is 'SS'.
-        accepted.put("lower", "charset: a column value is mapped ASCII-only unless lower_upper_support_utf8 is on");
-        accepted.put("upper", "charset: a column value is mapped ASCII-only unless lower_upper_support_utf8 is on");
-        accepted.put("lcase", "charset: alias of lower, the same ASCII-only column mapping");
-        accepted.put("ucase", "charset: alias of upper, the same ASCII-only column mapping");
         // catalog 2.4 #19: the engine identity, accepted by the plan.
         accepted.put("version", "2.4 #19: engine identity");
         ACCEPT_DOCUMENTED = Collections.unmodifiableMap(accepted);
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/ScalarOperatorFunctions.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/ScalarOperatorFunctions.java
@@ -93,6 +93,7 @@
 import java.util.Arrays;
 import java.util.HashSet;
 import java.util.List;
+import java.util.Locale;
 import java.util.Map;
 import java.util.Set;
 import java.util.stream.Collectors;
@@ -1561,6 +1562,25 @@
         return ConstantOperator.createVarchar(StringUtils.upperCase(str.getVarchar()));
     }
 
+    // Spark's UTF8String.toLowerCase/toUpperCase: the Java Unicode case mapping (Locale.ROOT, the mapping of the
+    // en_US default of a Spark cluster), the same mapping the spark_lower/spark_upper backend functions use
+    @ConstantFunction(name = "spark_lower", argTypes = {VARCHAR}, returnType = VARCHAR)
+    public static ConstantOperator sparkLower(ConstantOperator str) {
+        return ConstantOperator.createVarchar(str.getVarchar().toLowerCase(Locale.ROOT));
+    }
+
+    @ConstantFunction(name = "spark_upper", argTypes = {VARCHAR}, returnType = VARCHAR)
+    public static ConstantOperator sparkUpper(ConstantOperator str) {
+        return ConstantOperator.createVarchar(str.getVarchar().toUpperCase(Locale.ROOT));
+    }
+
+    // Spark's CAST(BOOLEAN AS STRING). spark_double_to_string/spark_float_to_string are deliberately not folded:
+    // their digits follow the JVM of the Spark cluster (the digit mode argument), not the JVM of this frontend.
+    @ConstantFunction(name = "spark_bool_to_string", argTypes = {BOOLEAN}, returnType = VARCHAR)
+    public static ConstantOperator sparkBoolToString(ConstantOperator value) {
+        return ConstantOperator.createVarchar(value.getBoolean() ? "true" : "false");
+    }
+
     @ConstantFunction(name = "replace", argTypes = {VARCHAR, VARCHAR, VARCHAR}, returnType = VARCHAR)
     public static ConstantOperator replace(ConstantOperator value, ConstantOperator target,
                                            ConstantOperator replacement) {
```

(这个文件也包含 N-I7 的 `spark_bool_to_string` 折叠,以及"double/float 不折叠"的注释。)

**单测**

```diff
--- a/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkFunctionDispositionTest.java
+++ b/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkFunctionDispositionTest.java
@@ -76,8 +76,14 @@
         SPARK_MAPPED.put("floor", "spark_floor");
         SPARK_MAPPED.put("split_part", "spark_split_part");
         SPARK_MAPPED.put("date_format", "spark_date_format");
-        SPARK_MAPPED.put("from_unixtime", "spark_date_format");
+        SPARK_MAPPED.put("from_unixtime", "spark_from_unixtime");
         SPARK_MAPPED.put("unix_timestamp", "spark_unix_timestamp");
+        // N-B1 and N-I3 of the second 2026-11-11 review
+        SPARK_MAPPED.put("pmod", "spark_pmod");
+        SPARK_MAPPED.put("upper", "spark_upper");
+        SPARK_MAPPED.put("ucase", "spark_upper");
+        SPARK_MAPPED.put("lower", "spark_lower");
+        SPARK_MAPPED.put("lcase", "spark_lower");
         SPARK_MAPPED.put("to_date", "spark_to_date");
         // D1: the StarRocks functions turn NaN and +/-Infinity into NULL, Spark keeps them as values
         SPARK_MAPPED.put("sqrt", "spark_sqrt");
@@ -242,16 +248,29 @@
         Assertions.assertTrue(contradictions.isEmpty(),
                 "the function status csv and SparkFunctionAlignment disagree: " + contradictions);
 
-        // The case mapping is an accepted difference, not a proven equivalence: Spark maps the value with the Java
-        // (Unicode) case mapping, the StarRocks column path maps ASCII only unless the session enables
-        // lower_upper_support_utf8, which defaults to false. Measured on the 4.1 build 2026-11-11:
-        // upper(concat(s, 'ß')) stays 'ß' while the constant upper('ß') is folded to 'SS'.
+        // The case mapping is neither an accepted difference nor a proven equivalence any more: the Spark dialect
+        // runs spark_upper/spark_lower, which map Unicode whatever lower_upper_support_utf8 is (N-I3 of the second
+        // 2026-11-11 review; the StarRocks column path maps ASCII only by default, so upper(concat(s, 'ß')) stayed
+        // 'ß' while Spark returns 'SS').
         for (String name : Arrays.asList("upper", "lower", "lcase", "ucase")) {
             Assertions.assertFalse(PROVEN_EQUIVALENT.contains(name), name + " is not proven equivalent");
-            Assertions.assertTrue(ACCEPT_DOCUMENTED.containsKey(name), name + " is a recorded difference");
+            Assertions.assertFalse(ACCEPT_DOCUMENTED.containsKey(name), name + " is no longer an accepted difference");
+            Assertions.assertTrue(SPARK_MAPPED.containsKey(name), name + " runs the Spark backend function");
         }
     }
 
+    @Test
+    public void testCaseMappingRunsTheSparkFunctions() throws Exception {
+        // measured on Spark 3.5.2: upper(concat(k, 'ß')) / lower(concat(k, 'Ä')) / upper(concat(k, 'é')) /
+        // lower(concat(k, 'İ')) of 'b' are BSS / bä / BÉ / bi̇, which the backend matched only with
+        // lower_upper_support_utf8 = true; the names and the aliases run the Unicode backend functions
+        assertPlanContains("select upper(ta), ucase(ta) from tall", "spark_upper(");
+        assertPlanContains("select lower(ta), lcase(ta) from tall", "spark_lower(");
+        assertPlanNotContains("select upper(ta) from tall", " upper(");
+        // a constant is folded in the frontend with the Java mapping: Spark returns SS / STRASSE / àéî
+        assertPlanContains("select upper('ß'), ucase('straße'), lcase('ÀÉÎ') from t0", "'SS'", "'STRASSE'", "'àéî'");
+    }
+
     private static Path findRepoFile(String relative) {
         // surefire runs with the module directory as the working directory, so walk up to the checkout root
         for (Path dir = Paths.get("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
```

- `testTheFunctionStatusCsvAgreesWithTheCode` 末尾的循环原来断言这 4 个是 accepted,现在改为断言"不在 accepted 里,而在 SPARK_MAPPED 里"。新增的 `testCaseMappingRunsTheSparkFunctions` 断言列值形式的计划含 `spark_upper(`/`spark_lower(`,常量形式折叠为 `'SS'`/`'STRASSE'`/`'àéî'`。这几个值是 Spark 实测;SR 现状 `ucase('straße')` 得 `STRAßE`,`lcase('ÀÉÎ')` 得 `ÀÉÎ`,所以会红。
- 列值的期望(Spark):`upper(concat(k,'ß'))`=BSS、`lower(concat(k,'Ä'))`=bä、`upper(concat(k,'é'))`=BÉ、`lower(concat(k,'İ'))`=bi̇。SR 在 9030 上对 `diff_t.s`(值为 `a-b-c`)测得 `A-B-Cß`/`a-b-cÄ`,说明列值路径只映射 ASCII。注意 `(select 'b' k)` 这种写法会被 FE 常量折叠,在 SR 上测不出差异。

**同步文本**

- csv 第 70 行(upper)、第 74 行(lower):`accept_documented,none` 改为 `aligned,fe+be`,notes 写 N-I3 的说明(见 new csv)。
- docs/en 删除第 58 行整条 "**`upper` and `lower` of a column**",在 "Functions with Spark values" 新增一条 `upper`/`ucase`/`lower`/`lcase`。
- allowlist:删除 `trim_upper` 的 CORRECTED、LEGACY 两行(原第 252、253 行)。
- probes/strings.sql 追加:
  ```
  # N-I3: Unicode case mapping of a column value, independent of lower_upper_support_utf8
  str_case_unicode_col ||| SELECT id, upper(concat(s, 'ß')) a, lower(concat(s, 'Ä')) b, upper(concat(s, 'é')) c, ucase(concat(s, 'ß')) d, lcase(concat(s, 'ÀÉÎ')) e FROM diff_t WHERE id<=28 ORDER BY id
  ```

**风险与停下条件**

- Spark 的 `UTF8String.toUpperCaseSlow` 用的是 JVM 默认 locale。生产 Spark 如果跑在 tr/az/lt locale 下,结果会和 `Locale.ROOT` 不同,需要确认生产 JVM 的 locale。
- FE 常量折叠(Java)和 BE ICU 的结果可能不一致(例如 `ß`、`İ` 这类特殊映射)。BE 单测要覆盖同一组值;如果出现不一致,停下回报,由人决定是否取消 FE 折叠。
- `SparkOutputColumnNameTest` 里的 `upper(CAST(tc AS STRING))` 列名来自解析树,不受影响。

---

### N-I5 FE 实现草稿

**修改位置**

- `RewriteMultiDistinctRule.java:110-113` `isSparkDistinctAggregate`:加入 `SPARK_PERCENTILE_APPROX`。
- `MultiDistinctByCTERewriter.buildSparkDistinctAggCTEConsume`(`:355-357`):删掉"只能有 1 个参数"的 Preconditions,改为"第 0 个之后的参数都必须是常量",否则抛 `StarRocksPlannerException(USER_ERROR)`。按整改单原意本应抛 SemanticException,但这里在优化器里,同文件用的是 StarRocksPlannerException。`:381-383` 的 finalCall 把第 1、2 个参数原样带上。补两条 import。
- `SplitAggregateRule.canGenerateTwoStageAggregate`(`:187-190`):和 spark_sum/spark_avg 一样,禁止为它生成两阶段聚合(防止被改成 multi_distinct)。

**代码**

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/RewriteMultiDistinctRule.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/RewriteMultiDistinctRule.java
@@ -107,9 +107,12 @@
         }
     }
 
+    // spark_percentile_approx (N-I5 of the second 2026-11-11 review) is deduplicated the same way: its summary
+    // has no multi_distinct form, and the backend aggregate ignores the DISTINCT marker
     static boolean isSparkDistinctAggregate(CallOperator call) {
         return call.isDistinct() && (FunctionSet.SPARK_SUM.equalsIgnoreCase(call.getFnName())
-                || FunctionSet.SPARK_AVG.equalsIgnoreCase(call.getFnName()));
+                || FunctionSet.SPARK_AVG.equalsIgnoreCase(call.getFnName())
+                || FunctionSet.SPARK_PERCENTILE_APPROX.equalsIgnoreCase(call.getFnName()));
     }
 
     private static boolean containsSparkDistinctAggregate(LogicalAggregationOperator agg) {
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/MultiDistinctByCTERewriter.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/MultiDistinctByCTERewriter.java
@@ -25,6 +25,8 @@
 import com.starrocks.sql.ast.HintNode;
 import com.starrocks.sql.ast.JoinOperator;
 import com.starrocks.sql.ast.expression.BinaryType;
+import com.starrocks.sql.common.ErrorType;
+import com.starrocks.sql.common.StarRocksPlannerException;
 import com.starrocks.sql.optimizer.ExpressionContext;
 import com.starrocks.sql.optimizer.OptExpression;
 import com.starrocks.sql.optimizer.OptimizerContext;
@@ -351,9 +353,16 @@
         }
 
         // Deduplicate on the grouping keys and the distinct value. The aggregate has no aggregation functions,
-        // it only groups.
-        Preconditions.checkState(rewrittenCall.getChildren().size() == 1,
-                "spark distinct aggregate %s must have exactly one argument", aggDistinctCall.getFnName());
+        // it only groups. DISTINCT applies to the first argument only: the other arguments of
+        // spark_percentile_approx (the percentage and the accuracy) are constants that the analyzer has checked,
+        // and they are passed to the final call unchanged.
+        for (int i = 1; i < rewrittenCall.getChildren().size(); i++) {
+            if (!rewrittenCall.getChild(i).isConstant()) {
+                throw new StarRocksPlannerException(ErrorType.USER_ERROR,
+                        "%s(DISTINCT ...) requires constant arguments after the first one, got %s",
+                        aggDistinctCall.getFnName(), rewrittenCall.getChild(i));
+            }
+        }
         ScalarOperator distinctArgument = rewrittenCall.getChild(0);
         OptExpression dedupInput = OptExpression.create(cteConsume);
         ColumnRefOperator dedupValueRef;
@@ -381,8 +390,10 @@
                 setLimit(Operator.DEFAULT_LIMIT).build();
 
         // The Spark aggregate runs over the deduplicated values and no longer carries DISTINCT.
+        List<ScalarOperator> finalArguments = Lists.newArrayList(dedupValueRef);
+        finalArguments.addAll(rewrittenCall.getChildren().subList(1, rewrittenCall.getChildren().size()));
         CallOperator finalCall = new CallOperator(rewrittenCall.getFnName(), rewrittenCall.getType(),
-                Lists.newArrayList(dedupValueRef), rewrittenCall.getFunction(), false);
+                finalArguments, rewrittenCall.getFunction(), false);
         Map<ColumnRefOperator, CallOperator> aggregateFn = Maps.newHashMap();
         aggregateFn.put(aggDistinctRef, finalCall);
         LogicalAggregationOperator finalAggregate = new LogicalAggregationOperator.Builder().withOperator(aggregate).
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/SplitAggregateRule.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rule/transformation/SplitAggregateRule.java
@@ -186,7 +186,8 @@
         String fnName = distinctCall.getFnName();
         if (FunctionSet.GROUP_CONCAT.equalsIgnoreCase(fnName) || FunctionSet.AVG.equalsIgnoreCase(fnName)
                 || FunctionSet.SPARK_AVG.equalsIgnoreCase(fnName)
-                || FunctionSet.SPARK_SUM.equalsIgnoreCase(fnName)) {
+                || FunctionSet.SPARK_SUM.equalsIgnoreCase(fnName)
+                || FunctionSet.SPARK_PERCENTILE_APPROX.equalsIgnoreCase(fnName)) {
             return false;
         } else if (FunctionSet.ARRAY_AGG.equalsIgnoreCase(fnName)) {
             AggregateFunction aggregateFunction = (AggregateFunction) distinctCall.getFunction();
```

**单测**

```diff
--- a/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkDistinctAggregationTest.java
+++ b/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkDistinctAggregationTest.java
@@ -84,4 +84,23 @@
         String plan = getFragmentPlan("select sum(" + DECIMAL_COLUMN + ") from t0");
         Assertions.assertTrue(plan.contains("spark_sum"), plan);
     }
+
+    @Test
+    public void testPercentileApproxDistinctIsDeduplicated() throws Exception {
+        // N-I5 of the second 2026-11-11 review, measured on Spark 3.5.2: percentile_approx(DISTINCT x, 0.5) over
+        // (1,1,2,2,3,3,100,100,100,100) is 2, and with the percentage array (0.25, 0.5, 0.75) and accuracy 100 it is
+        // [1, 2, 3]; per group, k=1 over (1,1,5,5,5,9) is 5 and k=2 over (4,4,4,7) is 4. StarRocks rejected the
+        // grouped form ("unsupported distinct agg functions ... in two phase agg"). The dedup aggregation runs
+        // first and the percentage and accuracy are passed to the Spark aggregate unchanged.
+        assertDeduplicated("select percentile_approx(distinct tc, 0.5) from tall", "spark_percentile_approx");
+        assertDeduplicated("select td, percentile_approx(distinct tc, 0.5) from tall group by td",
+                "spark_percentile_approx");
+        assertDeduplicated("select percentile_approx(distinct tc, array(0.25, 0.5, 0.75), 100) from tall",
+                "spark_percentile_approx", "100");
+        assertDeduplicated("select td, percentile_approx(distinct tc, 0.5), sum(distinct " + DECIMAL_COLUMN
+                + ") from tall group by td", "spark_percentile_approx", "spark_sum");
+        // the deduplication groups by the value: a group-by on tc below the Spark aggregate
+        String plan = getFragmentPlan("select td, percentile_approx(distinct tc, 0.5) from tall group by td");
+        Assertions.assertTrue(plan.contains("group by: ") && plan.contains("tc"), plan);
+    }
 }
```

- FE 单测只能断言计划形状(SparkTestBase 没有 BE)。沿用 `assertDeduplicated`:计划里不能有 `DISTINCT`,要有 `spark_percentile_approx`。现状下带 GROUP BY 的形式会报 `unsupported distinct agg functions … in two phase agg`(9030 实测:`select id%2, percentile_approx(distinct g, 0.5) from diff_t group by id%2`),所以会红。
- 值的验证放到探针里做。Spark 实测:`percentile_approx(distinct x, 0.5)` 对 (1,1,2,2,3,3,100,100,100,100) 得 2;数组百分比 (0.25,0.5,0.75)、accuracy 100 得 [1,2,3];分组 k=1 (1,1,5,5,5,9) 得 5,k=2 (4,4,4,7) 得 4。整改单说的"数据每行重复两次"属于取值断言,FE 单测框架做不到,改由探针承担。
- `SparkPercentileApproxAlignmentTest.testDistinctIsKept` 只断言分析后保留 distinct 并能出计划,改完后仍然成立,不用改。

**同步文本**

- csv 第 60 行(percentile_approx)末尾追加 DISTINCT 的说明(见 new csv)。
- docs/en 第 75 行已经写了 "`DISTINCT` is supported",改完后这句才成立,不用改。
- probes/distinct.sql 追加:
  ```
  # N-I5: percentile_approx(DISTINCT) with and without GROUP BY, scalar and array percentage
  dist_pct ||| SELECT percentile_approx(DISTINCT g, 0.5) a, percentile_approx(DISTINCT g, array(0.25, 0.5, 0.75), 100) b FROM diff_t
  dist_pct_grouped ||| SELECT coalesce(g,-1) % 3 k, percentile_approx(DISTINCT d, 0.5) p FROM diff_t GROUP BY coalesce(g,-1) % 3 ORDER BY k
  dist_pct_dup ||| SELECT percentile_approx(DISTINCT x, 0.5) p FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 3 UNION ALL SELECT 100 UNION ALL SELECT 100 UNION ALL SELECT 100 UNION ALL SELECT 100) t
  ```
  (`dist_pct_dup` 的 Spark 期望值是 2。)

**风险与停下条件**

- `isConstant()`:percentage 在分析期被包成 `CAST(0.5 AS DOUBLE)`,到这个规则时可能还没折叠成常量。`CastOperator.isConstant()` 对常量子节点返回 true,所以检查能通过;如果实测报"requires constant arguments",说明这里拿到的是别的形状,停下回报。
- percentile 的类型检查(百分比必须在 [0,1] 之间等)在 finalCall 上仍会执行,因为参数是原样带过去的。

---

### N-I6 FE 实现草稿(人已定:仅 Spark 方言、报错、按节点判断)

**修改位置**

- `CallOperator.java`:新增字段 `sparkDialect`,配套 getter/setter 和 `withSparkDialectOf(source)`;`clone()` 显式复制(`Object.clone` 本来也会复制)。这个字段不参与 equals/hashCode。
- `SqlToScalarOperatorTranslator.visitFunctionCall`(`:749-756`):`callOperator.setSparkDialect(node.isSparkDialect())`。分析后的 `FunctionCallExpr.isSparkDialect()` 在这里就是"节点标记"。
- `BaseScalarOperatorShuttle.java:73-76`:各类改写重建 CallOperator 时最常走这个通用入口,这里带上标记。
- 新文件 `validate/DistinctAggChecker.java`,在 `PlanValidator.enableAllCheckers`(`:56-64`)里注册。
- 不读会话 `sql_dialect`。默认方言建的视图会用 StarRocks 语法重新解析(`View.java:113` 用 `SqlParser.parse(inlineViewDef, sqlMode)`),节点上没有标记,所以不会被拦。

**代码**

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/operator/scalar/CallOperator.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/operator/scalar/CallOperator.java
@@ -55,6 +55,11 @@
     // Ignore nulls.
     private boolean ignoreNulls = false;
 
+    // The call was written in the Spark dialect (FunctionCallExpr#isSparkDialect). DistinctAggChecker rejects such
+    // a DISTINCT aggregate when no rule removed the DISTINCT. Not part of equals/hashCode: two calls that differ
+    // only in the dialect compute the same value with the same function.
+    private boolean sparkDialect = false;
+
     public CallOperator(String fnName, Type returnType, List<ScalarOperator> arguments) {
         this(fnName, returnType, arguments, null);
     }
@@ -87,6 +92,20 @@
         return ignoreNulls;
     }
 
+    public boolean isSparkDialect() {
+        return sparkDialect;
+    }
+
+    public void setSparkDialect(boolean sparkDialect) {
+        this.sparkDialect = sparkDialect;
+    }
+
+    /** Takes over the dialect marker of the call this call replaces; returns this call. */
+    public CallOperator withSparkDialectOf(CallOperator source) {
+        this.sparkDialect = source.sparkDialect;
+        return this;
+    }
+
     public String getFnName() {
         return fnName;
     }
@@ -238,6 +257,7 @@
         operator.fnName = this.fnName;
         operator.isDistinct = this.isDistinct;
         operator.ignoreNulls = this.ignoreNulls;
+        operator.sparkDialect = this.sparkDialect;
         return operator;
     }
 
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/SqlToScalarOperatorTranslator.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/transformer/SqlToScalarOperatorTranslator.java
@@ -753,6 +753,7 @@
                     node.getFn(),
                     node.getParams().isDistinct());
             callOperator.setHints(node.getHints());
+            callOperator.setSparkDialect(node.isSparkDialect());
             return callOperator;
         }
 
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/BaseScalarOperatorShuttle.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/rewrite/BaseScalarOperatorShuttle.java
@@ -73,7 +73,7 @@
                 .put(CallOperator.class, (op, childOps) -> {
                     CallOperator call = (CallOperator) op;
                     return new CallOperator(call.getFnName(), call.getType(), childOps, call.getFunction(), call.isDistinct(),
-                            call.isRemovedDistinct()); })
+                            call.isRemovedDistinct()).withSparkDialectOf(call); })
                 .put(PredicateOperator.class, (op, childOps) -> op)
                 .put(BetweenPredicateOperator.class, (op, childOps) -> {
                     BetweenPredicateOperator between = (BetweenPredicateOperator) op;
```

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/validate/PlanValidator.java
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/validate/PlanValidator.java
@@ -60,7 +60,8 @@
                 ConstInPredicateChecker.getInstance(),
                 CTEUniqueChecker.getInstance(),
                 InputDependenciesChecker.getInstance(),
-                ColumnReuseChecker.getInstance());
+                ColumnReuseChecker.getInstance(),
+                DistinctAggChecker.getInstance());
     }
 
     public void validatePlan(OptExpression optExpression, TaskContext taskContext) {
```

```diff
--- /dev/null
+++ b/fe/fe-core/src/main/java/com/starrocks/sql/optimizer/validate/DistinctAggChecker.java
@@ -0,0 +1,88 @@
+// Copyright 2021-present StarRocks, Inc. All rights reserved.
+//
+// Licensed under the Apache License, Version 2.0 (the "License");
+// you may not use this file except in compliance with the License.
+// You may obtain a copy of the License at
+//
+//     https://www.apache.org/licenses/LICENSE-2.0
+//
+// Unless required by applicable law or agreed to in writing, software
+// distributed under the License is distributed on an "AS IS" BASIS,
+// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
+// See the License for the specific language governing permissions and
+// limitations under the License.
+
+package com.starrocks.sql.optimizer.validate;
+
+import com.google.common.collect.ImmutableSet;
+import com.starrocks.catalog.FunctionSet;
+import com.starrocks.sql.common.ErrorType;
+import com.starrocks.sql.common.StarRocksPlannerException;
+import com.starrocks.sql.optimizer.OptExpression;
+import com.starrocks.sql.optimizer.OptExpressionVisitor;
+import com.starrocks.sql.optimizer.operator.physical.PhysicalHashAggregateOperator;
+import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
+import com.starrocks.sql.optimizer.task.TaskContext;
+
+import java.util.Locale;
+import java.util.Set;
+
+/**
+ * Rejects a Spark dialect DISTINCT aggregate that reaches the physical plan with its DISTINCT marker (N-I6 of the
+ * second 2026-11-11 review). The backend of an ordinary aggregate (count, sum, avg, ...) ignores the marker, so
+ * such a plan silently aggregates the duplicates: over a constant UNION input, count(DISTINCT x), sum(DISTINCT x)
+ * is a single phase aggregate and returns 3/4 where Spark returns 2/3. The check is decided by the call, which
+ * carries the dialect it was written in ({@link CallOperator#isSparkDialect()}), never by the session: a view
+ * created in another dialect is re-parsed as StarRocks SQL and keeps running in a Spark session. A plan of the
+ * default dialect is never rejected.
+ */
+public class DistinctAggChecker implements PlanValidator.Checker {
+    /**
+     * The aggregates whose backend implementation deduplicates by itself when the DISTINCT marker reaches it
+     * (FunctionContext::get_is_distinct): ArrayAggAggregateFunctionV2 (array_agg2, spark_collect_list and
+     * spark_collect_set, be/src/exprs/agg/array_agg.h) and GroupConcatAggregateFunctionV2 (group_concat2,
+     * be/src/exprs/agg/group_concat.h). The frontend names array_agg and group_concat resolve to the V2 functions
+     * for the function version the frontend sends (aggregate_factory.cpp, func_version > 5 and > 6).
+     */
+    static final Set<String> BACKEND_DEDUPLICATES = ImmutableSet.of(
+            FunctionSet.ARRAY_AGG, FunctionSet.GROUP_CONCAT,
+            FunctionSet.SPARK_COLLECT_LIST, FunctionSet.SPARK_COLLECT_SET);
+
+    private static final DistinctAggChecker INSTANCE = new DistinctAggChecker();
+
+    private DistinctAggChecker() {
+    }
+
+    public static DistinctAggChecker getInstance() {
+        return INSTANCE;
+    }
+
+    @Override
+    public void validate(OptExpression physicalPlan, TaskContext taskContext) {
+        physicalPlan.getOp().accept(new Visitor(), physicalPlan, null);
+    }
+
+    private static final class Visitor extends OptExpressionVisitor<Void, Void> {
+        @Override
+        public Void visit(OptExpression optExpression, Void context) {
+            for (OptExpression input : optExpression.getInputs()) {
+                input.getOp().accept(this, input, null);
+            }
+            return null;
+        }
+
+        @Override
+        public Void visitPhysicalHashAggregate(OptExpression optExpression, Void context) {
+            PhysicalHashAggregateOperator aggregate = (PhysicalHashAggregateOperator) optExpression.getOp();
+            for (CallOperator call : aggregate.getAggregations().values()) {
+                if (call.isDistinct() && call.isSparkDialect()
+                        && !BACKEND_DEDUPLICATES.contains(call.getFnName().toLowerCase(Locale.ROOT))) {
+                    throw new StarRocksPlannerException(ErrorType.USER_ERROR,
+                            "Unsupported plan: DISTINCT aggregate %s was not rewritten, and the backend would "
+                                    + "aggregate the duplicate values", call);
+                }
+            }
+            return visit(optExpression, context);
+        }
+    }
+}
```

**白名单(BE 自己处理 DISTINCT)及证据**

逐个 grep 了 `be/src` 下的 `is_distinct`/`get_is_distinct`:

| BE 位置 | 作用 | 对应的 FE 函数名 |
|---|---|---|
| `be/src/exprs/agg/array_agg.h:518` `if (IsSet \|\| ctx->get_is_distinct())`,位于 `ArrayAggAggregateFunctionV2`(`:375`;`get_name` `:654` 返回 `array_agg2`/`spark_collect_list`/`spark_collect_set`) | finalize 时按标记去重 | `array_agg`(`aggregate_factory.cpp:148-151` 在 func_version>5 时映射到 `array_agg2`)、`spark_collect_list`、`spark_collect_set` |
| `be/src/exprs/agg/group_concat.h:641` `if (ctx->get_is_distinct())`,位于 `GroupConcatAggregateFunctionV2`(`:339`,`get_name` `:733` 返回 `group_concat2`) | finalize 时去重 | `group_concat`(`aggregate_factory.cpp:154-157` 在 func_version>6 时映射到 `group_concat2`) |
| `exec/aggregator.cpp:236-237,557`、`exprs/function_context.cpp:61` | 只是把 thrift 里的 is_distinct 传进 FunctionContext | — |
| `exec/analytor.cpp:233-243` | 窗口函数的 distinct,不是 PhysicalHashAggregate | 不在检查范围 |
| `array_agg.h`/`array_union_agg.h` 的模板参数 `is_distinct` | 函数名本身就是去重语义(`array_agg_distinct`、`array_unique_agg`),与 thrift 标记无关 | 不需要进白名单:FE 对这些函数不带 isDistinct |

FE 发送的 func_version 是 `TFunctionVersion.RUNTIME_FILTER_SERIALIZE_VERSION_3 = 8`(`TFragmentInstanceFactory.java:152`、`InternalService.thrift:54`),所以两个 V2 映射都会生效。确定的白名单是 `array_agg, group_concat, spark_collect_list, spark_collect_set`。

可选(需要人决定,本草稿没有加):`min`、`max`、`any_value`、`bool_or`/`bool_and`、`bit_*`、`approx_count_distinct`/`ndv`、`bitmap_union*`、`hll_union*` 不受重复值影响,理论上可以放行。不放行的话,`max(distinct x)` 在常量 UNION 这类形状下也会报错。推荐先不放行,按整改单"不要凭名字猜"处理。

**单测**(新文件 `fe/fe-core/src/test/java/com/starrocks/sql/plan/DistinctAggGuardTest.java`,继承 `SparkTestBase`)

```diff
--- /dev/null
+++ b/fe/fe-core/src/test/java/com/starrocks/sql/plan/DistinctAggGuardTest.java
@@ -0,0 +1,90 @@
+// Copyright 2021-present StarRocks, Inc. All rights reserved.
+//
+// Licensed under the Apache License, Version 2.0 (the "License");
+// you may not use this file except in compliance with the License.
+// You may obtain a copy of the License at
+//
+//     https://www.apache.org/licenses/LICENSE-2.0
+//
+// Unless required by applicable law or agreed to in writing, software
+// distributed under the License is distributed on an "AS IS" BASIS,
+// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
+// See the License for the specific language governing permissions and
+// limitations under the License.
+
+package com.starrocks.sql.plan;
+
+import com.starrocks.connector.parser.spark.SparkTestBase;
+import com.starrocks.sql.common.StarRocksPlannerException;
+import org.junit.jupiter.api.Assertions;
+import org.junit.jupiter.api.BeforeAll;
+import org.junit.jupiter.api.Test;
+
+/**
+ * N-I6 of the second 2026-11-11 review: a Spark dialect DISTINCT aggregate that reaches the physical plan with its
+ * DISTINCT marker is rejected (decided 2026-11-11: Spark dialect only, an error). Over a constant UNION input,
+ * count(DISTINCT x), sum(DISTINCT x) is a single phase aggregate whose backend ignores the marker: StarRocks
+ * returned 3 / 4 where Spark 3.5.2 returns 2 / 3. The check reads the dialect of the call, never the session.
+ */
+public class DistinctAggGuardTest extends SparkTestBase {
+    private static final String UNREWRITTEN = "select count(distinct x), sum(distinct x) "
+            + "from (select 1 x union all select 1 union all select 2) t";
+
+    @BeforeAll
+    public static void beforeClass() throws Exception {
+        SparkTestBase.beforeClass();
+    }
+
+    @Test
+    public void testSparkDialectRejectsAnUnrewrittenDistinctAggregate() {
+        StarRocksPlannerException e = Assertions.assertThrows(StarRocksPlannerException.class,
+                () -> getFragmentPlan(UNREWRITTEN));
+        Assertions.assertTrue(e.getMessage().contains("DISTINCT aggregate") && e.getMessage().contains(
+                "was not rewritten"), e.getMessage());
+    }
+
+    @Test
+    public void testDefaultDialectKeepsThePlan() throws Exception {
+        connectContext.getSessionVariable().setSqlDialect("StarRocks");
+        try {
+            String plan = getFragmentPlan(UNREWRITTEN);
+            Assertions.assertTrue(plan.contains("count"), plan);
+        } finally {
+            connectContext.getSessionVariable().setSqlDialect("spark");
+        }
+    }
+
+    @Test
+    public void testDefaultDialectViewIsNotRejectedInASparkSession() throws Exception {
+        // the view body is re-parsed with the StarRocks grammar, so its calls carry no Spark marker
+        connectContext.getSessionVariable().setSqlDialect("StarRocks");
+        try {
+            starRocksAssert.withView("create view v_distinct_guard as " + UNREWRITTEN.replace(
+                    "select count(distinct x), sum(distinct x)", "select count(distinct x) c, sum(distinct x) s"));
+        } finally {
+            connectContext.getSessionVariable().setSqlDialect("spark");
+        }
+        String plan = getFragmentPlan("select * from v_distinct_guard");
+        Assertions.assertTrue(plan.contains("count"), plan);
+    }
+
+    @Test
+    public void testRewrittenAndBackendDeduplicatedDistinctAggregatesPass() throws Exception {
+        // no false positive in the Spark dialect: the rewrites remove DISTINCT, and array_agg / spark_collect_*
+        // deduplicate in the backend (FunctionContext::get_is_distinct)
+        for (String sql : new String[] {
+                "select count(distinct v1) from t0",
+                "select v2, count(distinct v1), sum(distinct v1) from t0 group by v2",
+                "select count(distinct v1), count(distinct v2) from t0",
+                "select count(distinct v1, v2) from t0",
+                "select avg(distinct v1) from t0",
+                "select sum(distinct cast(v1 as decimal(10, 2))) from t0",
+                "select percentile_approx(distinct v1, 0.5) from t0",
+                "select array_agg(distinct v1) from t0",
+                "select v2, array_agg(distinct v1) from t0 group by v2",
+                "select collect_set(v1) from t0",
+                "select count(distinct v1) over (partition by v2) from t0"}) {
+            getFragmentPlan(sql);
+        }
+    }
+}
```

- 9030 实测(Spark 方言):`count(distinct x), sum(distinct x)` 对常量 UNION 得 3/4,Spark 得 2/3,explain 是单阶段 `count[(DISTINCT …)]`。单独 `count(distinct x)` 得 2、单独 `sum(distinct x)` 得 3,都会被改写。`(values (1),(1),(2)) t(x)` 也会被改写,得 2/3。`(select 1 x)` 和带 GROUP BY 的常量 UNION 也是未改写的单阶段计划(结果碰巧正确,改完后也会报错)。

**同步文本**

- csv:没有专门的行。count/sum 的 notes 可以不改;如果要改,在第 5 行(count)notes 末尾加 `; Spark dialect: a DISTINCT aggregate that no rule rewrote is rejected (N-I6)`。
- docs/en "Unsupported" 列表新增一条:`- A Spark \`DISTINCT\` aggregate that the planner cannot deduplicate, for example \`count(DISTINCT x), sum(DISTINCT x)\` over a \`UNION ALL\` of constants: the query is rejected with \`DISTINCT aggregate … was not rewritten\` instead of returning the aggregate of the duplicate values. The default dialect, and views created in it, are unchanged.`(补丁里没有这条,因为位置要人定;建议放在第 46 行之后。)
- probes/distinct.sql:原有的 `dist_duplicates`(5 行 UNION,sum/avg)在 9030 上会被改写,得 3/1.5,与 Spark 一致,改完后不会被拦。新增一个"期望报错"的探针要看 harness 是否支持错误比对;errors.sql 的写法是 `err_xxx ||| SQL`,可以加:
  ```
  err_distinct_unrewritten ||| SELECT count(DISTINCT x) c, sum(DISTINCT x) s FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2) t
  ```
  这一条两端结果不同(Spark 2/3,SR 报错),需要登记一条 allowlist,原因写 "N-I6 guard: rejected instead of a silently wrong 3/4"。
- 上一轮评审单"范围外"一节:写明"已按人定(2026-11-11)实现 Spark 方言护栏 DistinctAggChecker,报错;补改写另起"。

**风险与停下条件(重要)**

- **标记能不能传到物理计划,只能靠红测验证。** 有 12 处会用 `isDistinct` 重建 CallOperator,本草稿只改了 translator 和通用 shuttle:`RankingWindowUtils:110`、`SplitAggregateRule:77`、`PushDownNonGroupedAggregateBelowUnion:438`、`MergeTwoAggRule:133,136`、`RewriteCountIfFunction:94`、`ScalarApply2AnalyticRule:860`、`AddDecodeNodeForDictStringRule:677,727`、`DecodeContext:380-407`、`ScalarOperatorsReuse`、`MultiDistinctByCTERewriter:407`,以及 translator 的窗口分支 `:790` 都没加。如果 `testSparkDialectRejectsAnUnrewrittenDistinctAggregate` 改完后不报错,说明标记在某条改写里丢了:**停下回报**。补法是在丢失处加 `.withSparkDialectOf(old)`,不能退回到按会话判断。漏掉某处的后果是该形状不被拦(漏报),不会误杀。
- 单测环境下 `FeConstants.runningUnitTest=true`,会改变 `RewriteMultiDistinctRule.useCteToRewrite` 的分支。如果单测里这条 SQL 本来就被改写了(红测不红),也要停下回报;不要换成 `set new_planner_agg_stage` 之类的会话技巧硬造红。
- 漏网的形状:Spark 方言建的视图,因为视图文本用 StarRocks 语法重新解析,标记会丢,所以也不受护栏保护。这是"按节点判断"的直接结果,写进回报。
- `PlanValidator.validatePlan` 只在 `enable_plan_validation=true`(默认 true,INVISIBLE 变量)时抛错;设成 false 会绕过护栏。
- 误杀检查:`testRewrittenAndBackendDeduplicatedDistinctAggregatesPass` 里的 11 条 SQL 必须全部能出计划;另外要跑整改单要求的 `com.starrocks.sql.plan.*Distinct*`、`*AggregateTest*`,以及 Spark 包下的全部测试。`array_agg(distinct)` 在 Spark 方言里如果被目录拒绝,就把这一条换成 `collect_set`,不算失败。

---

### N-I7 + N-I8 FE 实现草稿(含协调员补充的 digit_mode 与禁止折叠)

**修改位置**

- `SparkExprBuilder.visitCast`(`:695-713`):目标是字符串类型(`targetType.isStringType()`,包括 STRING/VARCHAR(n)/CHAR(n))、源不是 StringLiteral 或 NullLiteral 时,返回 `spark_cast_string_source(CAST(x AS T))`。CAST 和 TRY_CAST 都这样处理。**marker 包的是 CAST 本身,不是源。** 整数 marker 的做法是 `CAST(marker(source))`,源走恒等 `coalesce(source)`;但 9030 实测 `coalesce(varbinary)` 报 `Not support cast VARBINARY(-1) to DECIMALV2(9, 0)`,而 Spark 里 `cast(binary as string)` 很常见,所以字符串 marker 改为包住 CAST,恒等分支变成 `coalesce(CAST(x AS VARCHAR))`。CAST 的结果总是字符串类型,coalesce 一定能解析,单参数 coalesce 还会被 `SimplifiedPredicateRule.simplifiedCoalesce` 消掉。
- `SparkFunctionRewriter`:新增 `CAST_STRING_SOURCE_MARKER` 常量,加进 `REWRITTEN_NAMES` 和 switch。新方法 `rewriteCastStringSource`:BOOLEAN/DOUBLE/FLOAT 源改名为 `spark_bool_to_string(src)` / `spark_double_to_string(src, 0)` / `spark_float_to_string(src, 0)`,丢掉 StarRocks 的 CAST;其余源用恒等 coalesce。辅助方法 `sparkToStringFunction`、`sparkToStringArgs`、`sparkString`。
- **digit_mode(协调员补充)**:`SparkFunctionRewriter` 定义 `public static final int DIGIT_MODE_JDK17 = 0`、`DIGIT_MODE_SHORTEST = 1`、`static final int SPARK_DIGIT_MODE = DIGIT_MODE_JDK17`。`sparkToStringArgs` 写入 `new IntLiteral(SPARK_DIGIT_MODE, IntegerType.TINYINT)`。这个常量在**分析期**作为实参写进节点,视图文本里就是 `spark_double_to_string(x, 0)`,不随会话或 FE 的 JVM 变化。marker 只能在分析期知道源类型,所以落点是分析期而不是解析期;两者都符合"解析/分析期固化"的规则。
- `rewriteConcat`(`:247-264`):非数组形式下,对 BOOLEAN/DOUBLE/FLOAT 参数包一层(参数级改写),再 `replace(node, "concat", …)`。第二次访问时参数都是字符串了,返回 false,所以不会循环。`||` 运算符在解析期也会变成 concat,同样覆盖。
- `rewriteConcatWs`:见 N-S3(标量参数和分隔符都经过 `sparkString`)。
- `FunctionSet`:新增 `SPARK_BOOL_TO_STRING`、`SPARK_DOUBLE_TO_STRING`、`SPARK_FLOAT_TO_STRING`。
- `ScalarOperatorFunctions`:**只注册** `spark_bool_to_string` 的折叠。

**禁止 FE 常量折叠的做法(协调员补充)**

1. 不给 `spark_double_to_string`/`spark_float_to_string` 注册 `@ConstantFunction`。`ScalarOperatorEvaluator.evaluation`(`:180-187`)按签名找 invoker,找不到就 `return root`,调用原样保留。FE 没有别的通用折叠路径会执行 BE 函数。
2. 在 `ScalarOperatorFunctions` 里 bool 折叠的上方写注释,说明这两个函数故意不折叠。
3. 唯一会"折叠"的情况:任一实参为 NULL 时,`ScalarOperatorEvaluator:155-171` 会在查 invoker 之前直接返回 NULL。这与 BE 的 NULL→NULL 语义一致,也和 JVM 无关,可以接受。
4. 单测 `testDoubleToStringIsNotFoldedInTheFrontend`:断言 `select cast(1.0D as string)` 的计划含 `spark_double_to_string(1.0, 0)`,float 同理;再用反射扫描 `ScalarOperatorFunctions` 所有方法上的 `@ConstantFunction`(包括包内可见的 `ConstantFunction.List` 容器,用反射调用 `list()`),断言名字里没有这两个函数,有 `upper` 作为哨兵。这样以后有人加折叠,测试会失败。

**代码**:`SparkExprBuilder` diff 见 N-I2;`SparkFunctionRewriter` diff 见附录 A;`ScalarOperatorFunctions` diff 见 N-I3。

**单测**(附录 B):`testBooleanToStringIsTrueFalse`、`testDoubleToStringUsesJavaFormat`、`testDoubleToStringIsNotFoldedInTheFrontend`、`testCastToStringOfOtherTypesKeepsTheStarRocksCast`、`testStringCastsKeepTheirMeaningInTheDefaultDialect`。

- Spark 3.5.2(Java 17.0.17)实测值:`cast(true as string)`=true、`concat('a',true)`=atrue、`concat_ws(',',true,false)`=true,false、`concat_ws(',',1,2.5,true)`=1,2.5,true、`cast(false as string)`=false、`true||'x'`=truex、`concat(true,false)`=truefalse;double:1.0 / 1.23456789E8 / 2.7077721722573128E18 / 9.999999999999999E22 / 4.35E-5 / 1.5;float `0.1f`=0.1、`1.0E10f`=1.0E10、`1.5f`=1.5、`concat('f', 3.0f)`=f3.0;`concat_ws('-',1.5D,2.5f,true)`=1.5-2.5-true;`1.0E7D`=1.0E7、`9999999.0D`=9999999.0、`0.001D`=0.001、`9.99E-4D`=9.99E-4、`-0.0D`=-0.0、NaN=NaN、Infinity=Infinity、`4.9E-324`、`1.7976931348623157E308`。
- SR 现状:1 / a1 / 1,0 / 1,2.5,1 / 0 / 1x / 10;1 / 123456789 / 2707772172257312800 / 99999999999999990000000 / 0.0000435 / 1.5;0.1 / 10000000000 / 1.5 / f3;1.5-2.5-1;10000000;9999999;0.001;0.000999;0;NULL;NULL;0.000…(长串)。
- 已有测试的影响:`SparkParserBasicTest:98`(`cast(v1 as string)` 计划含 `VARCHAR(65533)`)和 `:104`(含 `CAST`)在 coalesce 被消掉后仍然成立。分析后的 `cast(x as string)` 从 CastExpr 变成 FunctionCallExpr,全仓 Spark 测试里没有断言"字符串 CAST 是 CastExpr"的地方(已 grep)。

**同步文本**

- csv 第 8 行(cast)notes 末尾追加 N-S4/N-I7/N-I8 的说明;第 10 行(concat)改为 `fe+be,-,code+test` 并写包装规则;第 20 行(concat_ws)见 N-S3。具体文本见 new csv。
- docs/en "Functions with Spark values" 新增 `CAST(... AS STRING)` 一条(见文档 diff)。percentile 段里 "shortest decimal form" 那句属于 N-I8 第 7 条(BE 的 percentile 回转),由 BE 起草者在改完回转后修改,本草稿没有动。
- allowlist:没有现成条目。
- 新探针文件 `probes/cast_bool_str.sql`:
  ```
  # N-I7: Spark renders BOOLEAN as true/false in CAST, concat, || and concat_ws
  cast_bool_str ||| SELECT cast(true as string) a, cast(false as string) b, cast(cast(NULL as boolean) as string) c, concat('a', true) d, concat_ws(',', true, false) e, concat_ws(',', 1, 2.5, true) f, true || 'x' g
  cast_bool_str_col ||| SELECT id, cast(g > 5 as string) a, concat('k', g > 5) b FROM diff_t WHERE id<=28 ORDER BY id
  ```
  新探针文件 `probes/cast_num_str.sql`(1 万个随机 double 的部分需要改 gen_data.py,不属于 FE,这里只给固定值):
  ```
  # N-I8: Java 17 Double.toString / Float.toString
  cast_num_str ||| SELECT cast(cast(1.0 as double) as string) a, cast(cast(123456789.0 as double) as string) b, cast(2707772172257312768D as string) c, cast(1.0E23D as string) d, cast(cast(4.35E-5 as double) as string) e, concat('', 1.5D) f
  cast_num_str_edge ||| SELECT cast(1.0E7D as string) a, cast(9999999.0D as string) b, cast(0.001D as string) c, cast(9.99E-4D as string) d, cast(-0.0D as string) e, cast(4.9E-324D as string) f, cast(1.7976931348623157E308D as string) g
  cast_num_str_float ||| SELECT cast(cast(0.1 as float) as string) a, cast(cast(1.0E10 as float) as string) b, cast(cast(1.5 as float) as string) c, concat('f', cast(3.0 as float)) d
  cast_num_str_col ||| SELECT id, cast(f as string) a, concat('id_', f) b FROM diff_t WHERE id<=28 ORDER BY id
  ```

**其他隐式转字符串的入口(按整改单第 4 条只列出,本次不改)**

1. 比较:`bool_col = 'true'`、`double_col = '1.0'`,分析器加的隐式 CAST 走 StarRocks 规则。
2. 以字符串为参数的函数:`length(true)`、`upper(1.5D)`、`lpad(true, …)`、`instr`、`like`/`rlike` 的左操作数等。
3. `concat_ws` 的数组参数 `ARRAY<BOOLEAN/DOUBLE/FLOAT>`,元素按 StarRocks 规则转换。要对齐需要 `array_map(x -> spark_*_to_string(x), arr)`,但 lambda 和现有改写有冲突(`analyzeTree` 不支持 lambda)。
4. `CAST(array/map/struct AS STRING)`:Spark 输出 `[1, 2]`、`{a -> 1}` 格式,SR 是 JSON 风格。
5. `CASE`/`IF`/`COALESCE`/`UNION` 中字符串与 BOOLEAN/DOUBLE 混合时,公共类型推导出来的隐式 CAST。
6. INSERT 到 STRING 列时的赋值转换。

**风险与停下条件**

- digit_mode 的位置和类型(第 2 个参数、TINYINT 常量)要和 BE 签名完全一致;BE 如果改成 INT 或其他位置,FE 改 `sparkToStringArgs` 即可。
- `testDoubleToStringIsNotFoldedInTheFrontend` 里期望的 `spark_double_to_string(1.0, 0)` 依赖 explain 把 DOUBLE 常量打印成 `1.0`;如果实际打印成 `1`,把期望改成 `spark_double_to_string(` 加 `, 0)` 分开断言。
- `cast(x AS VARCHAR(n))`/`CHAR(n)` 的 BOOLEAN/DOUBLE 源会丢掉长度。Spark 3.5 的 CAST 把 char/varchar 当 string,不截断,所以与 Spark 一致;但如果后面有依赖 VARCHAR(n) 类型的逻辑(例如 INSERT 到 CHAR 列),要留意。
- `cast(true as string)` 的常量折叠依赖 `spark_bool_to_string` 的 ConstantFunction 签名 `(BOOLEAN)→VARCHAR` 和 BE 注册一致。

---

### N-S3 FE 实现草稿(推荐改法:纯 FE、每个参数只求值一次)

**推荐**:整改单的首选是新增 BE `spark_concat_ws`,但 BE 起草者的函数清单里没有它。这里给出一个不需要 BE 的 FE 改法,每个参数和分隔符都只出现一次:

```
concat_ws(sep, a1, s1, s2, a2) = array_join(array_concat(coalesce(a1', []), [s1', s2'], coalesce(a2', [])), sep')
```

其中 `a'` 是转成 ARRAY<VARCHAR> 的数组参数,`s'` 是经过 `sparkString` 的标量参数,`sep'` 是经过 `sparkString` 再转成 VARCHAR 的分隔符。只有标量时是 `array_join([s…], sep)`;只有分隔符时是 `array_join(CAST([] AS ARRAY<VARCHAR>), sep)`。这仍然是"原地改名+改参数",不在外面加壳,符合 R2 的限制。

**语义核对**(9030 用 SR 原生函数直接拼表达式,与 Spark 3.5.2 实测逐条对照,全部一致):

| 用例 | Spark | 等价 SR 表达式结果 |
|---|---|---|
| `concat_ws(',', 'a', '', 'b')` | `a,,b` | `a,,b` |
| `concat_ws(',', array('a',null,''), null, 'x')` | `a,,x` | `a,,x` |
| `concat_ws(null, 'a')` | NULL | NULL |
| `concat_ws(',')` | `''` | `''` |
| `concat_ws(',', cast(null as array<string>))` | `''` | `''` |
| `concat_ws('-', array(1,2), 3)` | `1-2-3` | `1-2-3` |
| `concat_ws(',', cast(null as string))` | `''` | `''` |
| `concat_ws('\|', 'a', array(), 'b')` | `a\|b` | `a\|b` |
| `concat_ws('', 'x', 'y')` | `xy` | `xy` |

**修改位置**:`SparkFunctionRewriter.java:266-314`。`rewriteConcatWs` 重写,新增 `addScalarPart`、`concatWsArray`、`concatWsSeparator`、`emptyStringArray`(见附录 A)。不再用到 `isNull`、`or`、`str` 的静态导入,需要删掉。

**单测**(附录 B):原来的 3 个测试 `testConcatWsNullArrayIsEmptyAndNullSeparatorWins`、`testConcatWsSeveralArraysAndScalars`、`testConcatWsAllNullArgumentsReturnEmptyString` 断言的是旧形状(`if`、`array_remove`、`coalesce`、`IsNullPredicate`),改为 `testConcatWsJoinsOneArrayOfAllArguments`(断言新形状,并且计划里没有 `array_remove`/`array_length`/`concat_ws`/`if(`)和 `testConcatWsEvaluatesEachArgumentOnce`(计划里 `split(` 恰好 1 次,`rand(` 恰好 2 次:分隔符一次、最后一个参数一次)。`testConcatWsDefaultDialectKeepsTheNullArray` 不变。

**同步文本**:csv 第 20 行 notes 改写(layer 改为 `fe+be`,因为用到 spark_*_to_string),见 new csv。docs/en 在 "Functions with Spark values" 加一条 "`concat_ws`: every argument and the separator are evaluated once."。

**风险**

- 性能:每行要构造数组再 join,纯标量的 concat_ws 也不再走原生 `concat_ws`。高频场景(csv 记 173,731 次)需要做一次压测;如果不能接受,改回 BE `spark_concat_ws` 方案,这需要人决定。
- 如果不采用 N-S3,N-I7/N-I8 的最小改法是在原 `rewriteConcatWs` 第 290 行写 `parts.add(sparkString(ctx.copyOf(args.get(i)), ctx));`,并把第 287 行的分隔符同样包一层。

---

### N-S4 FE 实现草稿

**修改位置**

- `SparkExprBuilder.visitCast`(`:705`):整数目标的 marker 条件从 `!(value instanceof LiteralExpr)` 改为 `!(value instanceof LiteralExpr) || value instanceof DecimalLiteral`,这样 `CAST(12345678901.9 AS INT)` 也会被标记(Spark 里这是 DECIMAL 字面量)。
- `SparkFunctionRewriter.rewriteCastSource`(`:187-206`):新增参数 `fromDecimal`。源是 DECIMAL32/64/128 且**非 ANSI** 时,`replace(node, fromDecimal, args)`;ANSI 或 DECIMAL256 时仍走恒等 coalesce。switch 的 4 个 case 传入 `FunctionSet.SPARK_DECIMAL_TO_TINYINT/SMALLINT/INT/BIGINT`。
- `FunctionSet`:新增 4 个常量。

**代码**:见附录 A(`rewriteCastSource`)和 N-I2 一节的 `SparkExprBuilder` diff。

**可选:FE 常量折叠**(补丁里没有加,因为签名取决于 BE 注册的 DECIMAL 宽度)。不加的话,`CAST(1.5 AS INT)` 这类字面量就不能在 FE 折叠,会影响 `WHERE k = CAST(12.0 AS INT)` 这类谓词的分区裁剪。如果 BE 只注册了 DECIMAL128 重载,可以这样加:

```java
    // Spark's non ANSI Decimal.toLong/toInt/toShort/toByte: truncate toward zero, keep the low bits
    @ConstantFunction(name = "spark_decimal_to_bigint", argTypes = {DECIMAL128}, returnType = BIGINT)
    public static ConstantOperator sparkDecimalToBigint(ConstantOperator value) {
        return ConstantOperator.createBigint(value.getDecimal().toBigInteger().longValue());
    }

    @ConstantFunction(name = "spark_decimal_to_int", argTypes = {DECIMAL128}, returnType = INT)
    public static ConstantOperator sparkDecimalToInt(ConstantOperator value) {
        return ConstantOperator.createInt((int) value.getDecimal().toBigInteger().longValue());
    }

    @ConstantFunction(name = "spark_decimal_to_smallint", argTypes = {DECIMAL128}, returnType = SMALLINT)
    public static ConstantOperator sparkDecimalToSmallint(ConstantOperator value) {
        return ConstantOperator.createSmallInt((short) value.getDecimal().toBigInteger().longValue());
    }

    @ConstantFunction(name = "spark_decimal_to_tinyint", argTypes = {DECIMAL128}, returnType = TINYINT)
    public static ConstantOperator sparkDecimalToTinyint(ConstantOperator value) {
        return ConstantOperator.createTinyInt((byte) value.getDecimal().toBigInteger().longValue());
    }
```

`BigDecimal.toBigInteger()` 向零截断,`longValue()` 取低 64 位,与 Spark 的 `Decimal.toLong` 一致;(int)/(short)/(byte) 再截到目标宽度,与 `toLong.toInt` 等一致。加之前先用 grep 确认 `createSmallInt`/`createTinyInt` 的方法名。

**单测**:附录 B 的 `testCastOfDecimalToIntegerWrapsLikeSpark`(列、CAST 表达式、DECIMAL 字面量;TRY_CAST、DOUBLE 源、ANSI 都不改写)。

- Spark 3.5.2(ansi=false)实测:`cast(cast('12345678901.9' as decimal(20,1)) as int)`=-539222987;负数形式=539222987;smallint=7221;tinyint=53;bigint=12345678901。`cast(cast('99999999999999999999.9' as decimal(21,1)) as bigint)`=7766279631452241919,负数形式=-7766279631452241919。`2.9`→2、`-2.9`→-2、`32768.5 as smallint`=-32768、`128 as tinyint`=-128。decimal(38,0) 的 99…9(38 位)→bigint 687399551400673279、→int -1。列形式 `(12345678901.9, -2.9)`→(-539222987, -2)。
- SR 现状:除了 bigint 12345678901、2、-2 之外全是 NULL。

**同步文本**

- csv 第 8 行(cast)追加说明(见 new csv)。
- docs/en 第 55 行,在 FLOAT 那句后面加上:`a \`DECIMAL\` outside the integer range follows Spark without \`spark_ansi_enabled\` (see …), and with \`spark_ansi_enabled\` it is \`NULL\` while Spark raises \`CAST_OVERFLOW\`;`。"Functions with Spark values" 新增一条 `CAST` of a `DECIMAL`(见文档 diff)。
- allowlist:删除 `cast_d_to_int` 的 CORRECTED、LEGACY 两行(原第 4、5 行)。原因:这条的差异全在 a 列(int):第 5/6/23/24 行 Spark 是 276447231 等回绕值,SR 是 NULL;b 列(bigint)两边已经一致。先跑 `--only cast` 确认报"过期"再删。
- probes/cast.sql 追加:
  ```
  # N-S4: Spark (ansi=false) truncates a DECIMAL and keeps the low bits
  cast_dec_to_int_wrap ||| SELECT cast(cast('12345678901.9' as decimal(20,1)) as int) a, cast(cast('-12345678901.9' as decimal(20,1)) as int) b, cast(cast('12345678901.9' as decimal(20,1)) as smallint) c, cast(cast('12345678901.9' as decimal(20,1)) as tinyint) d, cast(cast('99999999999999999999.9' as decimal(21,1)) as bigint) e, cast(12345678901.9 as int) f
  ```

**风险与停下条件**

- **整改单写的"ANSI 开时保持现状报错"与实测不符**:9030 上 `set spark_ansi_enabled=true` 之后,`cast(cast('12345678901.9' as decimal(20,1)) as int)` 返回的是 **NULL**,不是报错(常量和列两种形式都试过)。Spark ANSI 会报 CAST_OVERFLOW。草稿按"ANSI 时保持现状"处理,也就是返回 NULL,文档如实写成 NULL。这一点要回报给人,由人决定是否另外补 ANSI 报错。
- DECIMAL 字面量不再被 FE 折叠(见上面的可选折叠)。
- DECIMALV2(SR 特有)不改写。

---

### N-S5 FE 实现草稿

**修改位置**:`SparkFunctionRewriter.rewriteCeilFloor`(`:793-798`),在 `isIntegerType` 分支之后加 `if (type.isLargeint()) return replace(node, FunctionSet.COALESCE, args);`,类型保持 LARGEINT,也不经过 DOUBLE(见附录 A 最后一个 hunk)。

**单测**:附录 B 的 `testCeilFloorOfLargeintReturnsTheValue`。Spark 方言没法写 LARGEINT(`toType` 不认识,9030 上 `cast(... as largeint)` 会让整条语句降级到 StarRocks 解析器,所以整改单里那条 SQL 在 Spark 方言下测不到这个分支)。因此用默认方言建一张带 largeint 列的表 `tlargeint`,做法同 `SparkPercentileApproxAlignmentTest.beforeAll`;断言 ceil/ceiling/floor 的类型是 LARGEINT、表达式树里没有 DOUBLE、没有 ceil/floor 调用,用完删表。

- 实测:9030 上 `ceil(cast('170141183460469231731687303715884105727' as largeint))` 得 `-9223372036854775808`,explain 是 `ceil(1.7014118346046923E38)`。这条语句是降级后执行的,所以它只是证明原生路径会溢出,不能证明 Spark 方言的分支。Spark 没有 LARGEINT;参照 `ceil(decimal(38,0) 的 99…9)` 原值返回(实测)。

**同步文本**

- csv 第 29 行(floor)、第 64 行(ceil)、第 85 行(ceiling)末尾加上 `; a LARGEINT argument (no Spark type) -> the value itself as LARGEINT (N-S5)`。
- docs/en 第 74 行,在 integral 那句后面加 `A \`LARGEINT\` column, a type Spark does not have, is returned unchanged as \`LARGEINT\`.`。
- 探针:harness 的 Spark 侧没有 LARGEINT,不加。

---

## 附录 A:SparkFunctionRewriter.java 完整 diff

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionRewriter.java
+++ b/fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionRewriter.java
@@ -19,7 +19,9 @@
 import com.starrocks.qe.ConnectContext;
 import com.starrocks.sql.analyzer.SemanticException;
 import com.starrocks.sql.ast.expression.ArithmeticExpr;
+import com.starrocks.sql.ast.expression.ArrayExpr;
 import com.starrocks.sql.ast.expression.BinaryType;
+import com.starrocks.sql.ast.expression.CastExpr;
 import com.starrocks.sql.ast.expression.CollectionElementExpr;
 import com.starrocks.sql.ast.expression.Expr;
 import com.starrocks.sql.ast.expression.FunctionCallExpr;
@@ -31,6 +33,7 @@
 import com.starrocks.type.ScalarType;
 import com.starrocks.type.Type;
 import com.starrocks.type.TypeFactory;
+import com.starrocks.type.VarcharType;
 
 import java.math.BigInteger;
 import java.util.ArrayList;
@@ -41,18 +44,13 @@
 import java.util.Set;
 import java.util.TreeSet;
 
-import static com.starrocks.connector.parser.spark.function.SparkExprs.and;
-import static com.starrocks.connector.parser.spark.function.SparkExprs.arith;
 import static com.starrocks.connector.parser.spark.function.SparkExprs.cast;
 import static com.starrocks.connector.parser.spark.function.SparkExprs.cmp;
 import static com.starrocks.connector.parser.spark.function.SparkExprs.constInt;
 import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
 import static com.starrocks.connector.parser.spark.function.SparkExprs.iff;
-import static com.starrocks.connector.parser.spark.function.SparkExprs.isNull;
 import static com.starrocks.connector.parser.spark.function.SparkExprs.lit;
 import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;
-import static com.starrocks.connector.parser.spark.function.SparkExprs.or;
-import static com.starrocks.connector.parser.spark.function.SparkExprs.str;
 
 /**
  * The analysis time part of the Spark function adapter (L2b): rewrites that depend on the type of the arguments,
@@ -71,6 +69,25 @@
     public static final String UNSUPPORTED_MARKER = "spark_unsupported_function";
 
     /**
+     * The parse time marker of a Spark {@code CAST(x AS STRING/VARCHAR/CHAR)}: it wraps the StarRocks cast,
+     * {@code spark_cast_string_source(CAST(x AS STRING))}, because the source type is known at analysis time only.
+     * See {@link #rewriteCastStringSource}.
+     */
+    public static final String CAST_STRING_SOURCE_MARKER = "spark_cast_string_source";
+
+    /**
+     * The digit generation of {@code spark_double_to_string} / {@code spark_float_to_string}: the backend renders
+     * the value with the Java rules of Double.toString/Float.toString, and the digits come either from the
+     * FloatingDecimal algorithm of Java 8 through 17 (JDK-4511638, not always the shortest) or from the shortest
+     * round-trip algorithm of Java 19 and later. Spark 3.5.2 runs on Java 8/11/17 only, so the dialect writes
+     * {@link #DIGIT_MODE_JDK17}. The mode is a constant argument written at analysis time, so a persisted view keeps
+     * it whatever the session or the frontend JVM; Spark 4.2 on Java 21 will only change {@link #SPARK_DIGIT_MODE}.
+     */
+    public static final int DIGIT_MODE_JDK17 = 0;
+    public static final int DIGIT_MODE_SHORTEST = 1;
+    static final int SPARK_DIGIT_MODE = DIGIT_MODE_JDK17;
+
+    /**
      * The names handled by the switch of {@link #rewriteInPlace}, kept in sync with it. A rewrite is conditional:
      * a name in this set is not rewritten for every argument type, so most of these calls are left as StarRocks
      * calls for the types where the two engines already agree.
@@ -79,7 +96,7 @@
             "size", "concat", "concat_ws", "length", "if", "nullif", "round", "pmod", "avg", "sum", "ceil",
             "ceiling", "floor", "percentile_approx", "first", "last", "first_value", "last_value", "sequence",
             "spark_months_between", "spark_cast_tinyint_source", "spark_cast_smallint_source",
-            "spark_cast_int_source", "spark_cast_bigint_source")));
+            "spark_cast_int_source", "spark_cast_bigint_source", CAST_STRING_SOURCE_MARKER)));
 
     private SparkFunctionRewriter() {
     }
@@ -114,7 +131,7 @@
             case "size":
                 return rewriteSize(node, args, ctx);
             case "concat":
-                return rewriteConcat(node, args);
+                return rewriteConcat(node, args, ctx);
             case "concat_ws":
                 return rewriteConcatWs(node, args, ctx);
             case "length":
@@ -150,13 +167,19 @@
             case "spark_cast_tinyint_source":
                 // the non ANSI parser returns an INT and the enclosing TINYINT cast narrows it to NULL when the
                 // value is out of range; the ANSI variant has to check the TINYINT range itself and raise instead
-                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_tinyint");
+                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_tinyint",
+                        FunctionSet.SPARK_DECIMAL_TO_TINYINT);
             case "spark_cast_smallint_source":
-                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_smallint");
+                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_smallint",
+                        FunctionSet.SPARK_DECIMAL_TO_SMALLINT);
             case "spark_cast_int_source":
-                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_int");
+                return rewriteCastSource(node, args, ctx, "spark_string_to_int", "spark_string_to_int",
+                        FunctionSet.SPARK_DECIMAL_TO_INT);
             case "spark_cast_bigint_source":
-                return rewriteCastSource(node, args, ctx, "spark_string_to_bigint", "spark_string_to_bigint");
+                return rewriteCastSource(node, args, ctx, "spark_string_to_bigint", "spark_string_to_bigint",
+                        FunctionSet.SPARK_DECIMAL_TO_BIGINT);
+            case CAST_STRING_SOURCE_MARKER:
+                return rewriteCastStringSource(node, args);
             default:
                 return false;
         }
@@ -188,23 +211,99 @@
      * Rewrites the marker an unanalyzable {@code CAST(source AS TINYINT/SMALLINT/INT/BIGINT)} leaves at parse time
      * (see the Spark expression builder): the source type decides the target. A string source is parsed by Spark's
      * own integer parser in the backend: the lenient parser in non ANSI mode (whose INT result the enclosing cast
-     * narrows, giving NULL out of range) and the strict ANSI variant when the session has ANSI mode on. Any other
-     * source keeps the StarRocks cast semantics: the marker becomes an identity {@code coalesce(source)}, so the
-     * enclosing CAST still applies, and a single argument means the source is evaluated only once.
+     * narrows, giving NULL out of range) and the strict ANSI variant when the session has ANSI mode on. A DECIMAL
+     * source (DECIMAL32/64/128, the Spark DECIMALs) runs {@code fromDecimal} in non ANSI mode: Spark truncates the
+     * value toward zero and keeps the low bits of the integer (Decimal.toLong, then toInt/toShort/toByte), so an
+     * out of range value wraps (12345678901.9 AS INT is -539222987) where the StarRocks cast returns NULL. In ANSI
+     * mode the DECIMAL source keeps the StarRocks cast, which returns NULL out of range (Spark raises
+     * CAST_OVERFLOW there; not emulated). Any other source keeps the StarRocks cast semantics: the marker becomes
+     * an identity {@code coalesce(source)}, so the enclosing CAST still applies, and a single argument means the
+     * source is evaluated only once. The choice is made here, at analysis time, so a view keeps it.
      */
     private static boolean rewriteCastSource(FunctionCallExpr node, List<Expr> args, Context ctx, String lenient,
-                                             String ansi) {
+                                             String ansi, String fromDecimal) {
         if (args.size() != 1) {
             throw new SemanticException("Spark CAST source marker expects exactly one argument");
         }
-        Expr source = args.get(0);
-        if (source.getType() != null && source.getType().isStringType()) {
-            String name = ctx.session().getSessionVariable().isSparkAnsiEnabled() ? ansi + "_ansi" : lenient;
-            return replace(node, name, args);
+        Type type = args.get(0).getType();
+        boolean ansiEnabled = ctx.session().getSessionVariable().isSparkAnsiEnabled();
+        if (type != null && type.isStringType()) {
+            return replace(node, ansiEnabled ? ansi + "_ansi" : lenient, args);
+        }
+        if (type != null && type.isDecimalV3() && !type.isDecimal256() && !ansiEnabled) {
+            // the backend function returns the target type itself, so the enclosing CAST is an identity
+            return replace(node, fromDecimal, args);
         }
         return replace(node, FunctionSet.COALESCE, args);
     }
 
+    /**
+     * Rewrites the marker of a Spark CAST to a string type, {@code spark_cast_string_source(CAST(x AS STRING))}.
+     * Spark renders a BOOLEAN as {@code true}/{@code false} and a DOUBLE/FLOAT with Java's Double.toString and
+     * Float.toString ({@code 1.0}, {@code 1.0E7}, {@code 4.35E-5}); the StarRocks cast renders {@code 1}/{@code 0}
+     * and the shortest decimal form without an exponent. For those sources the call becomes the Spark backend
+     * function of the source (the StarRocks cast is dropped; a CHAR(n)/VARCHAR(n) target is a plain string in a
+     * Spark CAST, so no length applies). Any other source keeps the StarRocks cast under an identity coalesce of
+     * its string value: the argument of the coalesce is the cast, which has a string type for every source type
+     * (a coalesce of a VARBINARY source itself does not resolve in StarRocks), and a single argument coalesce is
+     * simplified away by the optimizer, so predicate pushdown and pruning see the plain cast.
+     */
+    private static boolean rewriteCastStringSource(FunctionCallExpr node, List<Expr> args) {
+        if (args.size() != 1) {
+            throw new SemanticException("Spark CAST source marker expects exactly one argument");
+        }
+        Expr cast = args.get(0);
+        if (cast instanceof CastExpr) {
+            Expr source = cast.getChild(0);
+            String function = sparkToStringFunction(source.getType());
+            if (function != null) {
+                return replace(node, function, sparkToStringArgs(function, source));
+            }
+        }
+        return replace(node, FunctionSet.COALESCE, args);
+    }
+
+    /** The backend function that renders a value of the type as Spark's string cast does, or null if they agree. */
+    private static String sparkToStringFunction(Type type) {
+        if (type == null) {
+            return null;
+        }
+        if (type.isBoolean()) {
+            return FunctionSet.SPARK_BOOL_TO_STRING;
+        }
+        if (type.isDouble()) {
+            return FunctionSet.SPARK_DOUBLE_TO_STRING;
+        }
+        if (type.isFloat()) {
+            return FunctionSet.SPARK_FLOAT_TO_STRING;
+        }
+        return null;
+    }
+
+    /** The arguments of a spark_*_to_string call: the DOUBLE/FLOAT functions take the constant digit mode. */
+    private static List<Expr> sparkToStringArgs(String function, Expr source) {
+        List<Expr> args = Lists.newArrayList(source);
+        if (!FunctionSet.SPARK_BOOL_TO_STRING.equals(function)) {
+            args.add(new IntLiteral(SPARK_DIGIT_MODE, IntegerType.TINYINT));
+        }
+        return args;
+    }
+
+    /**
+     * A scalar argument in the string form of Spark's implicit string cast: a BOOLEAN, DOUBLE or FLOAT is wrapped
+     * in the Spark backend function (a parameter level rewrite, the argument is used once); any other argument is
+     * returned unchanged and keeps the StarRocks implicit cast.
+     */
+    private static Expr sparkString(Expr arg, Context ctx) {
+        String function = sparkToStringFunction(arg.getType());
+        if (function == null) {
+            return arg;
+        }
+        FunctionCallExpr rendered = fn(function, sparkToStringArgs(function, arg));
+        ctx.analyze(rendered);
+        return rendered;
+    }
+
     /** Replaces the name and the arguments of the call; the call stays the same node. */
     private static boolean replace(FunctionCallExpr node, String name, List<Expr> args) {
         // a null db keeps the name one part, so the analyzed expression renders as if(...) and not as ``.if(...)`:
@@ -244,8 +343,11 @@
         return replace(node, "ifnull", Lists.newArrayList(lengthCall, lit(-1)));
     }
 
-    // concatenation of arrays: concat for strings, array_concat for arrays
-    private static boolean rewriteConcat(FunctionCallExpr node, List<Expr> args) {
+    // concatenation of arrays: concat for strings, array_concat for arrays. In the string form Spark casts a
+    // BOOLEAN, DOUBLE or FLOAT argument to a string with its own rendering (concat('a', true) is 'atrue'), so such
+    // an argument is wrapped in the Spark backend function; the call is renamed to itself, and the second visit
+    // finds only string arguments and leaves it.
+    private static boolean rewriteConcat(FunctionCallExpr node, List<Expr> args, Context ctx) {
         boolean anyArray = false;
         for (Expr arg : args) {
             if (arg.getType().isArrayType()) {
@@ -253,7 +355,14 @@
             }
         }
         if (!anyArray) {
-            return false;
+            List<Expr> rendered = new ArrayList<>(args.size());
+            boolean changed = false;
+            for (Expr arg : args) {
+                Expr spark = sparkString(arg, ctx);
+                changed |= spark != arg;
+                rendered.add(spark);
+            }
+            return changed && replace(node, "concat", rendered);
         }
         for (Expr arg : args) {
             if (!arg.getType().isArrayType() && !arg.getType().isNull()) {
@@ -266,70 +375,109 @@
     // concat_ws(sep, ...) joins every element of every array argument and every non-NULL scalar argument with
     // the separator, skipping NULL elements and contributing nothing for a NULL scalar, a NULL array, an empty
     // array or an array of NULLs only. Spark returns NULL only for a NULL separator: when no element is left the
-    // result is the empty string, and a call with only the separator is the empty string too. StarRocks' native
-    // concat_ws skips a NULL argument but returns NULL when every argument after the separator is NULL, and it
-    // requires at least one such argument; a literal NULL is folded to the empty string before the function runs,
-    // which is why the difference only shows on a column or an expression. array_join has the element semantics,
-    // but it contributes one separator slot for an empty or all-NULL array and returns NULL for a NULL array, so
-    // an array argument becomes array_join only when it has a non-NULL element and NULL otherwise. The native
-    // call is wrapped in coalesce(..., '') to turn an all-NULL result into the empty string. The separator is
-    // tested first because a NULL separator wins even when every argument is NULL too.
+    // result is the empty string, and a call with only the separator is the empty string too. The call becomes
+    //     array_join(array_concat(coalesce(a1, []), [s1, s2], coalesce(a2, []), ...), sep)
+    // array_join skips NULL elements, returns '' for an empty or all-NULL array and NULL for a NULL separator,
+    // which is exactly that rule (measured on the 4.1 build 2026-11-11); an array argument is coalesced to an
+    // empty array because array_concat is NULL as soon as one array is NULL, and consecutive scalar arguments
+    // share one array constructor. Every argument and the separator appear once, so a non-deterministic argument
+    // is evaluated once (N-S3 of the second 2026-11-11 review: the old if/coalesce/array_remove form evaluated an
+    // array three times and the separator twice or more). A scalar goes through Spark's implicit string cast
+    // (BOOLEAN, DOUBLE and FLOAT by the spark_*_to_string functions, N-I7/N-I8); a non-string array is cast to
+    // ARRAY<VARCHAR> with the StarRocks element cast.
     private static boolean rewriteConcatWs(FunctionCallExpr node, List<Expr> args, Context ctx) {
         if (args.isEmpty()) {
             return false;
         }
-        Expr separatorNull = isNull(ctx.copyOf(args.get(0)));
-        ctx.analyze(separatorNull);
-        if (args.size() == 1) {
-            return replace(node, "if", Lists.newArrayList(separatorNull, nul(), str("")));
-        }
         List<Expr> parts = new ArrayList<>();
-        parts.add(ctx.copyOf(args.get(0)));
+        List<Expr> scalars = new ArrayList<>();
         for (int i = 1; i < args.size(); i++) {
-            if (!args.get(i).getType().isArrayType()) {
-                parts.add(ctx.copyOf(args.get(i)));
-                continue;
-            }
-            Expr arrayNull = isNull(ctx.copyOf(args.get(i)));
-            ctx.analyze(arrayNull);
-            FunctionCallExpr nonNullElements = fn("array_remove", ctx.copyOf(args.get(i)), nul());
-            ctx.analyze(nonNullElements);
-            FunctionCallExpr elementCount = fn("array_length", nonNullElements);
-            ctx.analyze(elementCount);
-            Expr empty = cmp(BinaryType.EQ, elementCount, lit(0));
-            ctx.analyze(empty);
-            Expr noElement = or(arrayNull, empty);
-            ctx.analyze(noElement);
-            FunctionCallExpr joined = fn("array_join", ctx.copyOf(args.get(i)), ctx.copyOf(args.get(0)));
-            ctx.analyze(joined);
-            Expr part = iff(noElement, nul(), joined);
-            ctx.analyze(part);
-            parts.add(part);
-        }
-        FunctionCallExpr concatenated = fn("concat_ws", parts);
-        ctx.analyze(concatenated);
-        FunctionCallExpr emptyWhenAllNull = fn("coalesce", concatenated, str(""));
-        ctx.analyze(emptyWhenAllNull);
-        return replace(node, "if", Lists.newArrayList(separatorNull, nul(), emptyWhenAllNull));
+            Expr arg = args.get(i);
+            if (arg.getType().isArrayType()) {
+                addScalarPart(parts, scalars, ctx);
+                parts.add(concatWsArray(arg, ctx));
+            } else {
+                scalars.add(sparkString(arg, ctx));
+            }
+        }
+        addScalarPart(parts, scalars, ctx);
+        Expr elements;
+        if (parts.isEmpty()) {
+            elements = emptyStringArray(ctx);
+        } else if (parts.size() == 1) {
+            elements = parts.get(0);
+        } else {
+            FunctionCallExpr concatenated = fn("array_concat", parts);
+            ctx.analyze(concatenated);
+            elements = concatenated;
+        }
+        return replace(node, "array_join", Lists.newArrayList(elements, concatWsSeparator(args.get(0), ctx)));
+    }
+
+    /** Moves the pending scalar arguments of concat_ws into one ARRAY&lt;VARCHAR&gt; constructor. */
+    private static void addScalarPart(List<Expr> parts, List<Expr> scalars, Context ctx) {
+        if (scalars.isEmpty()) {
+            return;
+        }
+        // the typed constructor casts every element to VARCHAR (ExpressionAnalyzer.visitArrayExpr)
+        ArrayExpr array = new ArrayExpr(new ArrayType(VarcharType.VARCHAR), new ArrayList<>(scalars));
+        ctx.analyze(array);
+        parts.add(array);
+        scalars.clear();
+    }
+
+    /** An array argument of concat_ws as a non-NULL ARRAY&lt;VARCHAR&gt;: a NULL array contributes nothing. */
+    private static Expr concatWsArray(Expr arg, Context ctx) {
+        Expr array = arg;
+        Type itemType = ((ArrayType) arg.getType()).getItemType();
+        if (!itemType.isStringType()) {
+            // Spark casts ARRAY<INT> and the like to ARRAY<STRING> implicitly
+            array = cast(new ArrayType(VarcharType.VARCHAR), arg);
+            ctx.analyze(array);
+        }
+        FunctionCallExpr nonNull = fn(FunctionSet.COALESCE, array, emptyStringArray(ctx));
+        ctx.analyze(nonNull);
+        return nonNull;
+    }
+
+    /** The separator of concat_ws as a string: a BOOLEAN, DOUBLE or FLOAT renders as in Spark, NULL stays NULL. */
+    private static Expr concatWsSeparator(Expr separator, Context ctx) {
+        Expr rendered = sparkString(separator, ctx);
+        if (rendered.getType().isStringType()) {
+            return rendered;
+        }
+        Expr casted = cast(VarcharType.VARCHAR, rendered);
+        ctx.analyze(casted);
+        return casted;
+    }
+
+    private static Expr emptyStringArray(Context ctx) {
+        ArrayExpr empty = new ArrayExpr(null, new ArrayList<>());
+        ctx.analyze(empty);
+        Expr casted = cast(new ArrayType(VarcharType.VARCHAR), empty);
+        ctx.analyze(casted);
+        return casted;
     }
 
     // Spark's pmod is the remainder with the dividend's sign eliminated: r = a % b, replaced by (r + b) % b
-    // when r < 0; a NULL, b NULL or b = 0 is NULL. StarRocks' pmod follows the sign of b (MySQL semantics),
-    // so the call is rebuilt from the MOD and ADD operators and the result is cast to the Spark result type.
-    // For DECIMAL the adjusted value is r + b when b > 0 and r when b < 0: because |r| < |b|, (r + b) % b is
-    // r + b itself in the first case (0 < r + b < b) and r in the second, so the intermediate sum is never
-    // wider than the narrower of the two operands; see pmodDecimalSum when StarRocks' DECIMAL ADD would cap
-    // the precision at 38.
+    // when r < 0; a NULL, b NULL or b = 0 is NULL. StarRocks' pmod follows the sign of b (MySQL semantics), so
+    // the Spark dialect runs spark_pmod, which computes that rule per row. The call used to be rebuilt from the
+    // MOD and ADD operators, which needs each argument four to six times: the analyzer has no let-binding, so a
+    // non-deterministic argument (rand(), uuid()) gave the sign test and the returned value different draws and
+    // the result left [0, b) (N-B1 of the second 2026-11-11 review). The rewrite now only casts each argument once
+    // to its Spark operand type and renames the call. The numeric result type is the common operand type; the
+    // DECIMAL result type (Pmod.resultDecimalType, the Remainder rule) is set by DecimalV3FunctionAnalyzer from
+    // the two operand types, which keep their own precision and scale.
     // A string operand is converted to DOUBLE by Spark's numeric coercion, and any other argument type is a
-    // DATATYPE_MISMATCH in Spark while the native function would silently accept it: LARGEINT has no Spark type
-    // and keeps the native function, see sparkPmodPlan.
+    // DATATYPE_MISMATCH in Spark while the native function would silently accept it: LARGEINT and DECIMAL256
+    // have no Spark type and keep the native function, see sparkPmodPlan.
     private static boolean rewritePmod(FunctionCallExpr node, List<Expr> args, Context ctx) {
         if (args.size() != 2) {
             return false;
         }
         for (Expr arg : args) {
             Type type = sparkPmodArgType(arg);
-            if (type.isLargeint()) {
+            if (type.isLargeint() || type.isDecimal256()) {
                 return false;
             }
             if (!type.isNull() && !type.isStringType() && !isPmodType(type)) {
@@ -341,57 +489,15 @@
         if (plan == null) {
             return false;
         }
-        Type resultType = plan.resultType;
-        // the analyzer has no let-binding, so a deterministic argument is evaluated once per occurrence
-        Expr remainder = arith(ArithmeticExpr.Operator.MOD, pmodOperand(args.get(0), plan.left, plan, ctx),
-                pmodOperand(args.get(1), plan.right, plan, ctx));
-        ctx.analyze(remainder);
-        Expr negative = cmp(BinaryType.LT, ctx.copyOf(remainder), lit(0));
-        ctx.analyze(negative);
-        Expr adjusted;
-        if (plan.left != null) {
-            // DECIMAL: a positive divisor turns r into r + b, a negative one keeps r
-            Expr sum = pmodDecimalSum(remainder, args.get(1), plan, ctx);
-            Expr positiveDivisor = cmp(BinaryType.GT, pmodOperand(args.get(1), plan.right, plan, ctx), lit(0));
-            ctx.analyze(positiveDivisor);
-            Expr adjust = and(negative, positiveDivisor);
-            ctx.analyze(adjust);
-            adjusted = iff(adjust, pmodCast(resultType, sum, ctx),
-                    pmodCast(resultType, ctx.copyOf(remainder), ctx));
-        } else {
-            Expr sum = arith(ArithmeticExpr.Operator.ADD, ctx.copyOf(remainder),
-                    pmodOperand(args.get(1), plan.right, plan, ctx));
-            ctx.analyze(sum);
-            Expr adjustedMod = arith(ArithmeticExpr.Operator.MOD, sum,
-                    pmodOperand(args.get(1), plan.right, plan, ctx));
-            ctx.analyze(adjustedMod);
-            adjusted = iff(negative, pmodCast(resultType, adjustedMod, ctx),
-                    pmodCast(resultType, ctx.copyOf(remainder), ctx));
-        }
-        ctx.analyze(adjusted);
-        // analyze each IS NULL before combining: a compound predicate expects analyzed children
-        Expr dividendNull = isNull(pmodOperand(args.get(0), plan.left, plan, ctx));
-        ctx.analyze(dividendNull);
-        Expr divisorNull = isNull(pmodOperand(args.get(1), plan.right, plan, ctx));
-        ctx.analyze(divisorNull);
-        Expr nullArg = or(dividendNull, divisorNull);
-        ctx.analyze(nullArg);
-        Expr zero = cmp(BinaryType.EQ, pmodOperand(args.get(1), plan.right, plan, ctx), lit(0));
-        ctx.analyze(zero);
-        Expr noResult = or(nullArg, zero);
-        ctx.analyze(noResult);
-        Expr nullTyped = pmodCast(resultType, nul(), ctx);
-        return replace(node, "if", Lists.newArrayList(noResult, nullTyped, adjusted));
-    }
-
-    /** DecimalType.MAX_PRECISION and DecimalType.MINIMUM_ADJUSTED_SCALE in Spark. */
-    private static final int PMOD_MAX_DECIMAL_PRECISION = 38;
-    private static final int PMOD_MINIMUM_ADJUSTED_SCALE = 6;
-    /** The widest StarRocks DECIMAL, DECIMAL256, holds the exact DECIMAL sum r + b of two Spark operands. */
-    private static final int PMOD_EXACT_ADD_PRECISION = 76;
+        // each argument appears exactly once: a non-deterministic argument is drawn once per row
+        Expr dividend = pmodOperand(args.get(0), plan.left, plan, ctx);
+        Expr divisor = pmodOperand(args.get(1), plan.right, plan, ctx);
+        return replace(node, FunctionSet.SPARK_PMOD, Lists.newArrayList(dividend, divisor));
+    }
 
-    /** The Spark result type of a pmod call and, for DECIMAL, the promoted types of its two arguments. */
+    /** The Spark operand types of a pmod call: the common numeric type, or the two promoted DECIMAL types. */
     private static final class PmodPlan {
+        // null for the DECIMAL rewrite, whose result type DecimalV3FunctionAnalyzer derives from the operands
         private final Type resultType;
         // null for the integer and floating point rewrites, where both arguments are cast to the result type
         private final PmodDecimal left;
@@ -456,7 +562,7 @@
             if (leftDecimal == null || rightDecimal == null) {
                 return null;
             }
-            return new PmodPlan(pmodDecimalResultType(leftDecimal, rightDecimal), leftDecimal, rightDecimal);
+            return new PmodPlan(null, leftDecimal, rightDecimal);
         }
         if (left.isBigint() || right.isBigint()) {
             return new PmodPlan(IntegerType.BIGINT, null, null);
@@ -500,65 +606,22 @@
         return null;
     }
 
-    /**
-     * Pmod.resultDecimalType, the Remainder rule: the scale is the wider scale and the precision is the
-     * narrower integer width plus that scale, adjusted with DecimalType.adjustPrecisionScale when needed.
-     */
-    private static Type pmodDecimalResultType(PmodDecimal left, PmodDecimal right) {
-        int scale = Math.max(left.scale, right.scale);
-        int precision = Math.min(left.precision - left.scale, right.precision - right.scale) + scale;
-        if (precision > PMOD_MAX_DECIMAL_PRECISION) {
-            // the rule never exceeds the wider operand precision, so this branch is unreachable in Spark;
-            // it mirrors adjustPrecisionScale for completeness
-            int intDigits = precision - scale;
-            int minScale = Math.min(scale, PMOD_MINIMUM_ADJUSTED_SCALE);
-            scale = Math.max(PMOD_MAX_DECIMAL_PRECISION - intDigits, minScale);
-            precision = PMOD_MAX_DECIMAL_PRECISION;
-        }
-        return TypeFactory.createDecimalV3NarrowestType(precision, scale);
-    }
-
     private static boolean isPmodType(Type type) {
         return isPmodNumeric(type) || type.isDecimalV3();
     }
 
     /**
-     * An independent copy of an argument at its Spark type: the DECIMAL operand type for the DECIMAL rewrite,
-     * the result type for the integer and floating point rewrites.
+     * The argument itself at its Spark type, cast once when the type differs: the DECIMAL operand type for the
+     * DECIMAL rewrite, the result type for the integer and floating point rewrites. The argument is not copied,
+     * it is used once.
      */
     private static Expr pmodOperand(Expr arg, PmodDecimal decimal, PmodPlan plan, Context ctx) {
-        if (decimal == null) {
-            return pmodArg(arg, plan.resultType, ctx);
+        Type type = decimal == null ? plan.resultType
+                : TypeFactory.createDecimalV3NarrowestType(decimal.precision, decimal.scale);
+        if (arg.getType().equals(type)) {
+            return arg;
         }
-        Expr copy = ctx.copyOf(arg);
-        Type type = TypeFactory.createDecimalV3NarrowestType(decimal.precision, decimal.scale);
-        if (copy.getType().equals(type)) {
-            return copy;
-        }
-        return pmodCast(type, copy, ctx);
-    }
-
-    /**
-     * The DECIMAL adjustment r + b. When the sum fits the precision StarRocks' DECIMAL ADD can hold, the sum
-     * fits the declared type and is computed directly. Otherwise the ADD caps the precision at 38 and can
-     * round the value, so the sum is computed in DECIMAL256: casting both operands to decimal(76, max scale)
-     * is exact, and the cast to the Spark result type then reproduces Spark's NULL on overflow.
-     */
-    private static Expr pmodDecimalSum(Expr remainder, Expr divisor, PmodPlan plan, Context ctx) {
-        int sumScale = Math.max(plan.left.scale, plan.right.scale);
-        int maxIntWidth = Math.max(plan.left.precision - plan.left.scale,
-                plan.right.precision - plan.right.scale);
-        Expr sum;
-        if (maxIntWidth + sumScale + 1 <= PMOD_MAX_DECIMAL_PRECISION) {
-            sum = arith(ArithmeticExpr.Operator.ADD, ctx.copyOf(remainder),
-                    pmodOperand(divisor, plan.right, plan, ctx));
-        } else {
-            Type exactType = TypeFactory.createDecimalV3NarrowestType(PMOD_EXACT_ADD_PRECISION, sumScale);
-            sum = arith(ArithmeticExpr.Operator.ADD, pmodCast(exactType, ctx.copyOf(remainder), ctx),
-                    pmodCast(exactType, pmodOperand(divisor, plan.right, plan, ctx), ctx));
-        }
-        ctx.analyze(sum);
-        return sum;
+        return pmodCast(type, arg, ctx);
     }
 
     /**
@@ -579,15 +642,6 @@
         return type.isIntegerType() || type.isFloatingPointType();
     }
 
-    /** An independent copy of an already analyzed argument, cast to the common type when Spark would cast it. */
-    private static Expr pmodArg(Expr arg, Type type, Context ctx) {
-        Expr copy = ctx.copyOf(arg);
-        if (copy.getType().equals(type)) {
-            return copy;
-        }
-        return pmodCast(type, copy, ctx);
-    }
-
     private static Expr pmodCast(Type type, Expr expr, Context ctx) {
         Expr casted = cast(type, expr);
         ctx.analyze(casted);
@@ -795,6 +849,12 @@
             ctx.analyze(widened);
             return replace(node, FunctionSet.COALESCE, Lists.newArrayList(widened));
         }
+        if (type.isLargeint()) {
+            // LARGEINT has no Spark type; like an integral argument it has nothing to round, so it is returned
+            // unchanged as LARGEINT. The StarRocks DOUBLE overload turned a value above 2^63 into BIGINT_MIN
+            // (N-S5 of the second 2026-11-11 review).
+            return replace(node, FunctionSet.COALESCE, args);
+        }
         return false;
     }
 
```

## 附录 B:SparkFunctionAlignmentTest.java 完整 diff

```diff
--- a/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkFunctionAlignmentTest.java
+++ b/fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkFunctionAlignmentTest.java
@@ -14,6 +14,7 @@
 
 package com.starrocks.connector.parser.spark;
 
+import com.starrocks.catalog.FunctionSet;
 import com.starrocks.connector.parser.spark.function.SparkFunctionCatalog;
 import com.starrocks.server.GlobalStateMgr;
 import com.starrocks.sql.analyzer.Analyzer;
@@ -23,25 +24,31 @@
 import com.starrocks.sql.ast.SelectRelation;
 import com.starrocks.sql.ast.StatementBase;
 import com.starrocks.sql.ast.expression.AnalyticExpr;
+import com.starrocks.sql.ast.expression.ArrayExpr;
 import com.starrocks.sql.ast.expression.BinaryPredicate;
 import com.starrocks.sql.ast.expression.CastExpr;
 import com.starrocks.sql.ast.expression.Expr;
 import com.starrocks.sql.ast.expression.FunctionCallExpr;
 import com.starrocks.sql.ast.expression.IntLiteral;
-import com.starrocks.sql.ast.expression.IsNullPredicate;
-import com.starrocks.sql.ast.expression.NullLiteral;
 import com.starrocks.sql.ast.expression.SlotRef;
-import com.starrocks.sql.ast.expression.StringLiteral;
+import com.starrocks.sql.optimizer.rewrite.ConstantFunction;
+import com.starrocks.sql.optimizer.rewrite.ScalarOperatorFunctions;
 import com.starrocks.sql.parser.SqlParser;
 import com.starrocks.type.BooleanType;
 import com.starrocks.type.DateType;
 import com.starrocks.type.FloatType;
 import com.starrocks.type.IntegerType;
-import com.starrocks.type.TypeFactory;
+import com.starrocks.type.ScalarType;
+import com.starrocks.type.Type;
+import org.apache.commons.lang3.StringUtils;
 import org.junit.jupiter.api.Assertions;
 import org.junit.jupiter.api.BeforeAll;
 import org.junit.jupiter.api.Test;
 
+import java.lang.annotation.Annotation;
+import java.lang.reflect.Method;
+import java.util.ArrayList;
+import java.util.List;
 import java.util.Locale;
 
 /**
@@ -71,14 +78,14 @@
     }
 
     @Test
-    public void testPmodIsRebuiltFromTheModOperator() throws Exception {
-        // StarRocks pmod follows the sign of the divisor (MySQL); Spark keeps a negative remainder positive.
-        // The rewrite leaves no pmod call, only the MOD operator and the conditional adjustment.
-        assertPlanNotContains("select pmod(v1, v2) as r from t0", "pmod");
-        assertPlanContains("select pmod(v1, v2) as r from t0", "if(");
+    public void testPmodRunsTheSparkFunction() throws Exception {
+        // StarRocks pmod follows the sign of the divisor (MySQL); Spark keeps a negative remainder positive. The
+        // Spark dialect runs spark_pmod with each argument cast once to its Spark operand type.
+        assertPlanContains("select pmod(v1, v2) as r from t0", "spark_pmod(");
+        assertPlanNotContains("select pmod(v1, v2) as r from t0", "if(", "%");
         // the rewritten name stays unqualified, so a view definition that embeds it can be re-parsed
         Expr rebuilt = output("select pmod(v1, v2) from t0");
-        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
+        Assertions.assertEquals(FunctionSet.SPARK_PMOD, ((FunctionCallExpr) rebuilt).getFunctionName());
         Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
         // A NULL argument becomes NULL in both engines
         Assertions.assertEquals(IntegerType.INT, output("select pmod(null, 3) from t0").getType());
@@ -86,6 +93,21 @@
     }
 
     @Test
+    public void testPmodEvaluatesEachArgumentOnce() throws Exception {
+        // N-B1 of the second 2026-11-11 review: the old MOD/ADD rebuild repeated each argument four to six times,
+        // so the sign test and the returned value of pmod(rand() ..., 7) came from different draws and the result
+        // left [0, 7) (Spark 3.5.2: min 0 / max 6 over 200000 rows; the old rewrite: -6 / 6)
+        for (String sql : new String[] {
+                "select pmod(cast(rand() * 100 as int) - 50, 7) from t0",
+                "select pmod(rand() * 100 - 50, 7) from t0",
+                "select pmod(cast(rand() * 100 as decimal(10, 2)), cast(7 as decimal(3, 1))) from t0"}) {
+            String plan = getFragmentPlan(sql);
+            Assertions.assertTrue(plan.contains("spark_pmod("), plan);
+            Assertions.assertEquals(1, StringUtils.countMatches(plan, "rand("), plan);
+        }
+    }
+
+    @Test
     public void testPmodResultTypesMatchSpark() {
         // measured against Spark 3.5.2: the wider of the two numeric types, without the StarRocks BIGINT
         // promotion of the native pmod
@@ -109,50 +131,51 @@
         Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tc, tf) from tall").getType());
     }
 
+    /**
+     * The Spark DECIMAL(p, s) of a result: spark_pmod returns the width of its resolved overload (DECIMAL128 when
+     * the backend registers only that one), so the precision and scale are compared, not the storage width.
+     */
+    private static void assertDecimal(int precision, int scale, Type type) {
+        Assertions.assertTrue(type.isDecimalV3(), type.toSql());
+        Assertions.assertEquals(precision, ((ScalarType) type).getScalarPrecision(), type.toSql());
+        Assertions.assertEquals(scale, ((ScalarType) type).getScalarScale(), type.toSql());
+    }
+
     @Test
     public void testPmodDecimalResultTypesMatchSpark() {
         // measured against Spark 3.5.2: Pmod.resultDecimalType, the Remainder rule
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(3, 1),
-                output("select pmod(cast(5.5 as decimal(3,1)), cast(2.0 as decimal(3,1))) from t0").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(5, 2),
-                output("select pmod(cast(12.34 as decimal(5,2)), cast(-3.1 as decimal(4,1))) from t0").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
-                output("select pmod(tj, tj) from tall").getType());
+        assertDecimal(3, 1, output("select pmod(cast(5.5 as decimal(3,1)), cast(2.0 as decimal(3,1))) from t0").getType());
+        assertDecimal(5, 2, output("select pmod(cast(12.34 as decimal(5,2)), cast(-3.1 as decimal(4,1))) from t0").getType());
+        assertDecimal(9, 3, output("select pmod(tj, tj) from tall").getType());
         // a non-decimal argument is promoted with DecimalPrecision: a literal uses the digits of its value
         // (an integer literal is a Decimal(1, 0) for 2 and 3, also when it is negative), and an integral
         // expression uses the decimal of its type
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(2, 1),
-                output("select pmod(cast(5.5 as decimal(3,1)), 2) from t0").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(2, 1),
-                output("select pmod(cast(5.5 as decimal(3,1)), -2) from t0").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(3, 1),
-                output("select pmod(cast(5.5 as decimal(3,1)), 2 * 3) from t0").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(4, 3),
-                output("select pmod(tj, 3) from tall").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(6, 3),
-                output("select pmod(tj, cast(2 as tinyint)) from tall").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(8, 3),
-                output("select pmod(tj, tb) from tall").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
-                output("select pmod(tj, tc) from tall").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
-                output("select pmod(tj, td) from tall").getType());
+        assertDecimal(2, 1, output("select pmod(cast(5.5 as decimal(3,1)), 2) from t0").getType());
+        assertDecimal(2, 1, output("select pmod(cast(5.5 as decimal(3,1)), -2) from t0").getType());
+        assertDecimal(3, 1, output("select pmod(cast(5.5 as decimal(3,1)), 2 * 3) from t0").getType());
+        assertDecimal(4, 3, output("select pmod(tj, 3) from tall").getType());
+        assertDecimal(6, 3, output("select pmod(tj, cast(2 as tinyint)) from tall").getType());
+        assertDecimal(8, 3, output("select pmod(tj, tb) from tall").getType());
+        assertDecimal(9, 3, output("select pmod(tj, tc) from tall").getType());
+        assertDecimal(9, 3, output("select pmod(tj, td) from tall").getType());
         // a NULL argument takes the type of the other argument
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(3, 1),
-                output("select pmod(cast(5.5 as decimal(3,1)), cast(null as decimal(3,1))) from t0").getType());
-        Assertions.assertEquals(TypeFactory.createDecimalV3NarrowestType(9, 3),
-                output("select pmod(null, tj) from tall").getType());
+        assertDecimal(3, 1, output("select pmod(cast(5.5 as decimal(3,1)), cast(null as decimal(3,1))) from t0").getType());
+        assertDecimal(9, 3, output("select pmod(null, tj) from tall").getType());
         // a FLOAT or DOUBLE next to a DECIMAL turns the decimal into a DOUBLE
         Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, te) from tall").getType());
         Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, tf) from tall").getType());
     }
 
     @Test
-    public void testPmodDecimalIsRebuiltFromTheModOperator() throws Exception {
-        assertPlanNotContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "pmod");
-        assertPlanContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "if(");
+    public void testPmodDecimalRunsTheSparkFunction() throws Exception {
+        assertPlanContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "spark_pmod(");
+        assertPlanNotContains("select pmod(tj, cast(-3.0 as decimal(9,3))) as r from tall", "if(");
         Expr rebuilt = output("select pmod(tj, cast(-3.0 as decimal(9,3))) from tall");
-        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
+        Assertions.assertEquals(FunctionSet.SPARK_PMOD, ((FunctionCallExpr) rebuilt).getFunctionName());
+        // the decimal(38,0) / decimal(38,20) pair of the old DECIMAL256 sum path: the operands keep their own
+        // types and the result is the Remainder rule, decimal(38,20)
+        assertDecimal(38, 20, output("select pmod(cast(-1.23456789012345678901 as decimal(38,20)), "
+                + "cast(10000000000000000000000000000000000000 as decimal(38,0))) from t0").getType());
         Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
         // LARGEINT has no Spark type and keeps the native function, like the two NULL arguments
         Expr largeint = output("select pmod(tj, cast(5 as largeint)) from tall");
@@ -170,7 +193,7 @@
         Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(tj, '3') from tall").getType());
         Assertions.assertEquals(FloatType.DOUBLE, output("select pmod(null, '3') from t0").getType());
         Expr rebuilt = output("select pmod(5, '3') from t0");
-        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
+        Assertions.assertEquals(FunctionSet.SPARK_PMOD, ((FunctionCallExpr) rebuilt).getFunctionName());
         Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
     }
 
@@ -197,66 +220,53 @@
         });
     }
 
-    @Test
-    public void testConcatWsNullArrayIsEmptyAndNullSeparatorWins() throws Exception {
-        // Spark: a NULL array contributes nothing and a NULL element is skipped; a NULL separator is NULL even
-        // when every argument is NULL too. array_join returns NULL for a NULL array and one separator slot for
-        // an empty or all-NULL array, so each array argument is guarded; a constant case is folded by the
-        // optimizer, so its structure is checked on the analyzed expression only.
-        Expr constantNullArray = output("select concat_ws(',', cast(null as array<string>)) from t0");
-        Assertions.assertEquals("if", ((FunctionCallExpr) constantNullArray).getFunctionName());
-        Assertions.assertTrue(constantNullArray.getType().isStringType());
-        assertPlanContains("select concat_ws(',', c1) from test_array", "if(", "array_join");
-        assertPlanContains("select concat_ws(ta, array(1, 2, 3)) from tall", "if(", "array_join");
-        // an ordinary non-NULL array still runs through array_join
-        assertPlanContains("select concat_ws('-', array(ta, ta)) from tall", "array_join");
-        Expr rebuilt = output("select concat_ws('-', c1) from test_array");
-        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
-        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
+    /** The analyzed call of the first output column, which has to be a function call. */
+    private static FunctionCallExpr outputCall(String sql) {
+        Expr expr = output(sql);
+        Assertions.assertTrue(expr instanceof FunctionCallExpr, AstToStringBuilder.toString(expr));
+        return (FunctionCallExpr) expr;
     }
 
     @Test
-    public void testConcatWsSeveralArraysAndScalars() throws Exception {
-        // Spark flattens every array argument and every non-NULL scalar argument into one list with the
-        // separator in between; each array is guarded on its own so an empty or all-NULL array adds nothing
-        assertPlanContains("select concat_ws('-', c1, array('a', 'b'), 'x', c2) from test_array",
-                "if(", "array_join", "array_remove", "array_length", "concat_ws");
-        assertPlanContains("select concat_ws('-', c1, c2) from test_array", "array_join");
-        Expr nullSeparator = output("select concat_ws(cast(null as string), c1, 'x') from test_array");
-        Assertions.assertEquals("if", ((FunctionCallExpr) nullSeparator).getFunctionName());
-        // the whole call keeps a string result and a view-safe name
-        Assertions.assertTrue(output("select concat_ws('-', c1, c2) from test_array").getType().isStringType());
-        Expr rebuilt = output("select concat_ws('-', c1, 'x', c2) from test_array");
-        Assertions.assertEquals("if", ((FunctionCallExpr) rebuilt).getFunctionName());
-        Assertions.assertNull(((FunctionCallExpr) rebuilt).getDbName());
+    public void testConcatWsJoinsOneArrayOfAllArguments() throws Exception {
+        // Spark: every element of every array and every non-NULL scalar, NULL elements skipped, '' when nothing is
+        // left, NULL only for a NULL separator. array_join over one concatenated array has exactly that rule, so
+        // the call is array_join(array_concat(coalesce(array, []), [scalars...]), sep) and the view-safe name
+        // stays unqualified. Measured values (Spark 3.5.2 and this rewrite on 4.1): concat_ws(',', 'a', '', 'b') is
+        // 'a,,b', concat_ws(',', array('a', null, ''), null, 'x') is 'a,,x', concat_ws(',') and
+        // concat_ws(',', cast(null as array<string>)) are '', concat_ws('-', array(1, 2), 3) is '1-2-3'.
+        FunctionCallExpr mixed = outputCall("select concat_ws('-', c1, array('a', 'b'), 'x', c2) from test_array");
+        Assertions.assertEquals("array_join", mixed.getFunctionName());
+        Assertions.assertNull(mixed.getDbName());
+        Assertions.assertTrue(mixed.getType().isStringType());
+        Assertions.assertEquals("array_concat", ((FunctionCallExpr) mixed.getChild(0)).getFunctionName());
+        String plan = getFragmentPlan("select concat_ws('-', c1, array('a', 'b'), 'x', c2) from test_array");
+        Assertions.assertTrue(plan.contains("array_join("), plan);
+        for (String removed : new String[] {"array_remove", "array_length", "concat_ws", "if("}) {
+            Assertions.assertFalse(plan.contains(removed), removed + " in " + plan);
+        }
+        // only scalars: one array constructor, no array_concat
+        FunctionCallExpr scalars = outputCall("select concat_ws('-', ta, tb) from tall");
+        Assertions.assertEquals("array_join", scalars.getFunctionName());
+        Assertions.assertTrue(scalars.getChild(0) instanceof ArrayExpr, AstToStringBuilder.toString(scalars));
+        // only the separator: array_join of an empty array is ''
+        FunctionCallExpr onlySeparator = outputCall("select concat_ws(',') from t0");
+        Assertions.assertEquals("array_join", onlySeparator.getFunctionName());
+        Assertions.assertTrue(onlySeparator.getType().isStringType());
+        // a NULL separator wins even when every argument is NULL: array_join returns NULL for it
+        FunctionCallExpr nullSeparator =
+                outputCall("select concat_ws(cast(null as string), ta, cast(null as array<string>)) from tall");
+        Assertions.assertEquals("array_join", nullSeparator.getFunctionName());
     }
 
     @Test
-    public void testConcatWsAllNullArgumentsReturnEmptyString() throws Exception {
-        // Spark returns the empty string, not NULL, when no element is left after a non-NULL separator: a NULL
-        // scalar column, an empty or NULL array, or no argument after the separator at all. The native
-        // concat_ws returns NULL at runtime in that case (a literal NULL is folded before the function runs),
-        // so the rewrite wraps it in coalesce(..., '').
-        Expr scalar = output("select concat_ws('-', ta) from tall");
-        Assertions.assertEquals("if", ((FunctionCallExpr) scalar).getFunctionName());
-        Assertions.assertTrue(scalar.getType().isStringType());
-        FunctionCallExpr coalesced = (FunctionCallExpr) scalar.getChild(2);
-        Assertions.assertEquals("coalesce", coalesced.getFunctionName());
-        assertPlanContains("select concat_ws('-', ta, tb) from tall", "coalesce");
-
-        // only the separator: the native function has no such form, while Spark returns the empty string
-        Expr onlySeparator = output("select concat_ws(',') from t0");
-        Assertions.assertEquals("if", ((FunctionCallExpr) onlySeparator).getFunctionName());
-        Assertions.assertTrue(onlySeparator.getType().isStringType());
-        Assertions.assertTrue(onlySeparator.getChild(0) instanceof IsNullPredicate);
-        Assertions.assertEquals("", ((StringLiteral) onlySeparator.getChild(2)).getValue());
-
-        // the separator is still tested first, so a NULL separator wins even when every argument is NULL
-        Expr nullSeparator =
-                output("select concat_ws(cast(null as string), ta, cast(null as array<string>)) from tall");
-        Assertions.assertEquals("if", ((FunctionCallExpr) nullSeparator).getFunctionName());
-        Assertions.assertTrue(nullSeparator.getChild(0) instanceof IsNullPredicate);
-        Assertions.assertTrue(nullSeparator.getChild(1) instanceof NullLiteral);
+    public void testConcatWsEvaluatesEachArgumentOnce() throws Exception {
+        // N-S3 of the second 2026-11-11 review: the old form evaluated an array argument three times and the
+        // separator twice or more, which breaks a non-deterministic argument the same way as N-B1
+        String plan = getFragmentPlan("select concat_ws(cast(rand() as string), split(ta, ','), "
+                + "cast(rand() as string)) from tall");
+        Assertions.assertEquals(1, StringUtils.countMatches(plan, "split("), plan);
+        Assertions.assertEquals(2, StringUtils.countMatches(plan, "rand("), plan);
     }
 
     @Test
@@ -606,4 +616,173 @@
         // NULL is a valid roundOff in Spark (it is cast to BOOLEAN) and yields NULL.
         analyzeSuccess("select months_between('2021-03-01', '2021-01-02', null) from t0");
     }
+
+    @Test
+    public void testBooleanToStringIsTrueFalse() throws Exception {
+        // N-I7 of the second 2026-11-11 review, measured on Spark 3.5.2: cast(true as string) is 'true',
+        // concat('a', true) is 'atrue', concat_ws(',', true, false) is 'true,false' and
+        // concat_ws(',', 1, 2.5, true) is '1,2.5,true'; StarRocks' BOOLEAN cast renders 1/0.
+        assertPlanContains("select cast(tc > 0 as string) from tall", "spark_bool_to_string(");
+        assertPlanContains("select concat('a', tc > 0) from tall", "spark_bool_to_string(");
+        assertPlanContains("select concat_ws(',', tc > 0, tc < 0) from tall", "spark_bool_to_string(");
+        assertPlanContains("select concat_ws(',', 1, 2.5, tc > 0) from tall", "spark_bool_to_string(");
+        assertPlanContains("select (tc > 0) || 'x' from tall", "spark_bool_to_string(");
+        // a constant is folded in the frontend to the Spark text (spark_bool_to_string has a constant function)
+        assertPlanContains("select cast(true as string), cast(false as string) from t0", "'true'", "'false'");
+        assertPlanNotContains("select cast(true as string) from t0", "spark_bool_to_string", "'1'");
+        assertPlanContains("select concat('a', true) from t0", "'atrue'");
+        // TRY_CAST renders the same text
+        assertPlanContains("select try_cast(tc > 0 as string) from tall", "spark_bool_to_string(");
+        // the call node is the backend function itself, so a view stores it
+        FunctionCallExpr cast = outputCall("select cast(tc > 0 as string) from tall");
+        Assertions.assertEquals(FunctionSet.SPARK_BOOL_TO_STRING, cast.getFunctionName());
+        Assertions.assertNull(cast.getDbName());
+        Assertions.assertTrue(cast.getType().isStringType());
+    }
+
+    @Test
+    public void testDoubleToStringUsesJavaFormat() throws Exception {
+        // N-I8: Spark 3.5.2 on Java 17 renders 1.0 / 1.23456789E8 / 2.7077721722573128E18 / 9.999999999999999E22 /
+        // 4.35E-5 / 1.5 for the six expressions below, StarRocks 1 / 123456789 / 2707772172257312800 /
+        // 99999999999999990000000 / 0.0000435 / 1.5. The digit mode argument is the constant JDK17 mode (0).
+        String sql = "select cast(cast(1.0 as double) as string), cast(cast(123456789.0 as double) as string), "
+                + "cast(2707772172257312768D as string), cast(1.0E23D as string), "
+                + "cast(cast(4.35E-5 as double) as string), concat('', 1.5D) from t0";
+        String plan = getFragmentPlan(sql);
+        Assertions.assertEquals(6, StringUtils.countMatches(plan, "spark_double_to_string("), plan);
+        assertPlanContains("select cast(tf as string) from tall", "spark_double_to_string(", ", 0)");
+        assertPlanContains("select cast(te as string) from tall", "spark_float_to_string(", ", 0)");
+        assertPlanContains("select concat('f', te, tf) from tall", "spark_float_to_string(",
+                "spark_double_to_string(");
+        assertPlanContains("select concat_ws('-', tf, te, tc > 0) from tall", "spark_double_to_string(",
+                "spark_float_to_string(", "spark_bool_to_string(");
+        FunctionCallExpr cast = outputCall("select cast(tf as string) from tall");
+        Assertions.assertEquals(FunctionSet.SPARK_DOUBLE_TO_STRING, cast.getFunctionName());
+        Assertions.assertEquals(2, cast.getChildren().size());
+        Assertions.assertEquals(IntegerType.TINYINT, cast.getChild(1).getType());
+        Assertions.assertEquals(0L, ((IntLiteral) cast.getChild(1)).getLongValue());
+    }
+
+    @Test
+    public void testDoubleToStringIsNotFoldedInTheFrontend() throws Exception {
+        // the digits of Double.toString depend on the JVM (Java 8-17 FloatingDecimal, Java 19+ shortest), and the
+        // frontend does not run on the JVM of the Spark cluster: a constant keeps the backend call
+        assertPlanContains("select cast(1.0D as string) from t0", "spark_double_to_string(1.0, 0)");
+        assertPlanContains("select cast(cast(0.1 as float) as string) from t0", "spark_float_to_string(");
+        List<String> folded = new ArrayList<>();
+        for (Method method : ScalarOperatorFunctions.class.getDeclaredMethods()) {
+            for (ConstantFunction function : constantFunctions(method)) {
+                folded.add(function.name().toLowerCase(Locale.ROOT));
+            }
+        }
+        Assertions.assertTrue(folded.contains("upper"), "no constant function found: " + folded);
+        Assertions.assertFalse(folded.contains(FunctionSet.SPARK_DOUBLE_TO_STRING), folded.toString());
+        Assertions.assertFalse(folded.contains(FunctionSet.SPARK_FLOAT_TO_STRING), folded.toString());
+    }
+
+    /** The constant functions a method declares, directly or in the ConstantFunction.List container. */
+    private static List<ConstantFunction> constantFunctions(Method method) throws Exception {
+        List<ConstantFunction> functions = new ArrayList<>();
+        for (Annotation annotation : method.getDeclaredAnnotations()) {
+            if (annotation instanceof ConstantFunction) {
+                functions.add((ConstantFunction) annotation);
+            } else if (annotation.annotationType().getName().equals(ConstantFunction.class.getName() + "$List")) {
+                Method list = annotation.annotationType().getDeclaredMethod("list");
+                list.setAccessible(true);
+                for (ConstantFunction function : (ConstantFunction[]) list.invoke(annotation)) {
+                    functions.add(function);
+                }
+            }
+        }
+        return functions;
+    }
+
+    @Test
+    public void testCastToStringOfOtherTypesKeepsTheStarRocksCast() throws Exception {
+        // any other source keeps the StarRocks cast under an identity coalesce of the cast itself, which has a
+        // string type for every source (a coalesce of a VARBINARY source does not resolve)
+        for (String sql : new String[] {"select cast(tc as string) from tall", "select cast(tj as string) from tall",
+                "select cast(th as string) from tall", "select cast(tk as string) from tall",
+                "select cast(ta as varchar(10)) from tall"}) {
+            FunctionCallExpr marker = outputCall(sql);
+            Assertions.assertEquals(FunctionSet.COALESCE, marker.getFunctionName(), sql);
+            Assertions.assertTrue(marker.getChild(0) instanceof CastExpr, sql);
+            getFragmentPlan(sql);
+        }
+        // the single argument coalesce is simplified away: the plan shows the plain cast
+        assertPlanContains("select cast(tc as string) from tall", "CAST(");
+        assertPlanNotContains("select cast(tc as string) from tall", "coalesce", "spark_");
+        // a string literal source needs no marker
+        Assertions.assertFalse(output("select cast('x' as string) from t0") instanceof FunctionCallExpr);
+    }
+
+    @Test
+    public void testStringCastsKeepTheirMeaningInTheDefaultDialect() {
+        withDefaultDialect(() -> {
+            Expr cast = output("select cast(tf as string) from tall");
+            Assertions.assertTrue(cast instanceof CastExpr, cast.getClass().getSimpleName());
+            Expr concat = output("select concat('a', tf) from tall");
+            Assertions.assertFalse(AstToStringBuilder.toString(concat).contains("spark_"),
+                    AstToStringBuilder.toString(concat));
+        });
+    }
+
+    @Test
+    public void testCastOfDecimalToIntegerWrapsLikeSpark() throws Exception {
+        // N-S4, measured on Spark 3.5.2 (ansi=false): cast(cast('12345678901.9' as decimal(20,1)) as int) is
+        // -539222987, as smallint 7221, as tinyint 53, and cast(cast('99999999999999999999.9' as decimal(21,1))
+        // as bigint) is 7766279631452241919; StarRocks returns NULL for all four
+        assertPlanContains("select cast(tj as int) from tall", "spark_decimal_to_int(");
+        assertPlanContains("select cast(tj as bigint) from tall", "spark_decimal_to_bigint(");
+        assertPlanContains("select cast(tj as smallint) from tall", "spark_decimal_to_smallint(");
+        assertPlanContains("select cast(tj as tinyint) from tall", "spark_decimal_to_tinyint(");
+        assertPlanContains("select cast(cast('12345678901.9' as decimal(20,1)) as int) from t0",
+                "spark_decimal_to_int(");
+        // a DECIMAL literal is a DECIMAL source in Spark as well
+        assertPlanContains("select cast(12345678901.9 as int) from t0", "spark_decimal_to_int(");
+        Assertions.assertEquals(IntegerType.TINYINT, output("select cast(tj as tinyint) from tall").getType());
+        // TRY_CAST and the other sources keep the StarRocks cast
+        assertPlanNotContains("select try_cast(tj as int) from tall", "spark_decimal");
+        assertPlanNotContains("select cast(tf as int) from tall", "spark_decimal");
+        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
+        try {
+            // ANSI mode keeps the StarRocks cast (NULL out of range; Spark raises CAST_OVERFLOW, not emulated)
+            assertPlanNotContains("select cast(tj as int) from tall", "spark_decimal");
+        } finally {
+            connectContext.getSessionVariable().setSparkAnsiEnabled(false);
+        }
+    }
+
+    @Test
+    public void testCeilFloorOfLargeintReturnsTheValue() throws Exception {
+        // N-S5: LARGEINT has no Spark type and nothing to round; the StarRocks DOUBLE overload returned BIGINT_MIN
+        // for 170141183460469231731687303715884105727. The Spark dialect cannot spell LARGEINT, so the column is
+        // created with the default dialect.
+        connectContext.getSessionVariable().setSqlDialect("StarRocks");
+        try {
+            starRocksAssert.withTable("CREATE TABLE `tlargeint` (\n" +
+                    "  `k` int NULL COMMENT \"\",\n" +
+                    "  `l` largeint NULL COMMENT \"\"\n" +
+                    ") ENGINE=OLAP\n" +
+                    "DUPLICATE KEY(`k`)\n" +
+                    "DISTRIBUTED BY HASH(`k`) BUCKETS 1\n" +
+                    "PROPERTIES (\"replication_num\" = \"1\");");
+        } finally {
+            connectContext.getSessionVariable().setSqlDialect("spark");
+        }
+        try {
+            for (String sql : new String[] {"select ceil(l) from tlargeint", "select ceiling(l) from tlargeint",
+                    "select floor(l) from tlargeint"}) {
+                Expr result = output(sql);
+                String text = AstToStringBuilder.toString(result);
+                Assertions.assertEquals(IntegerType.LARGEINT, result.getType(), sql);
+                Assertions.assertFalse(containsDouble(result), sql + " goes through DOUBLE: " + text);
+                Assertions.assertFalse(containsFunction(result, "ceil"), sql + " keeps ceil: " + text);
+                Assertions.assertFalse(containsFunction(result, "floor"), sql + " keeps floor: " + text);
+            }
+            assertPlanNotContains("select ceil(l) from tlargeint", "ceil(", "DOUBLE");
+        } finally {
+            starRocksAssert.dropTable("tlargeint");
+        }
+    }
 }
```

## 附录 C:docs/en diff

```diff
--- a/docs/en/sql-reference/Spark_sql_dialect.md
+++ b/docs/en/sql-reference/Spark_sql_dialect.md
@@ -40,7 +40,7 @@
 - `INSERT OVERWRITE [LOCAL] DIRECTORY`: StarRocks `INSERT INTO FILES(...)` is an unload and has no overwrite (directory cleanup) semantics, and it does not support the TEXTFILE/JSON formats.
 - `TABLESAMPLE` by percentage, `BUCKET`, or bytes. Only `TABLESAMPLE (n ROWS)` is supported.
 - `UPDATE` or `DELETE` with an alias for the target table, any `MERGE INTO` statement (the 4.1 line has no MERGE INTO statement), a column assignment qualified with the target table name such as `SET t.c1 = ...`, and a non-constant `TIMESTAMP AS OF`. StarRocks has no equivalent for these forms, so they are rejected instead of being silently ignored.
-- `session_user()`: Spark 3.5.2 has no such function, so the Spark dialect rejects it (the default StarRocks dialect keeps supporting it). `user()` and `current_user()` are supported in both the keyword and the parenthesized form and return the login identity.
+- `session_user()`: Spark 3.5.2 has no such function, so the Spark dialect rejects it (the default StarRocks dialect keeps supporting it). `user()` and `current_user()` are supported in both the keyword and the parenthesized form and return the bare user name, as Spark does (`current_user()` is `alice`, not `'alice'@'%'`), so a row filter such as `WHERE owner = current_user()` matches. A view stores the call and evaluates it for the user who queries the view.
 - `percentile_approx` and `approx_percentile` as a window function. Spark evaluates `percentile_approx(x, 0.5) OVER (PARTITION BY g)` as a window aggregate, while StarRocks rejects the `OVER` clause with `Function 'spark_percentile_approx(...)' not supported with OVER clause`. Use the aggregate with `GROUP BY` instead.
 - Functions that have no equivalent with the same semantics. The error message includes the reason, for example `hash` and `xxhash64` (Spark uses seed 42 and different type rules), `from_json` / `parse_json` (schema and VARIANT semantics), `sha` / `sha1`, `aggregate` / `reduce`, `zip_with`, `skewness` / `kurtosis` / `mode`, `bit_and` / `bit_or` / `bit_xor`, `regr_*`, `ceil(expr, scale)` / `floor(expr, scale)`, `initcap`, `arrays_overlap`, `arrays_zip`, and the seeded forms `rand(seed)` / `random(seed)` / `randn(seed)`.
 - A function that StarRocks has under the same name but that the dialect does not classify. Analysis fails with an explicit error instead of running the StarRocks function and returning a different result. Every function that Spark 3.5.2 and StarRocks share is classified as rewritten, rejected, proven equivalent, or accepted with a documented difference, so this error means the function was added to one side after this release. The check only covers statements parsed in the Spark dialect: a view or materialized view created in another dialect keeps running unchanged.
@@ -52,13 +52,11 @@
 Where StarRocks has an equivalent but the behavior is not identical, the dialect uses StarRocks semantics and does not change the StarRocks engine:
 
 - **DECIMAL precision and scale**: Spark defaults a bare `DECIMAL` to `DECIMAL(10,0)` and derives intermediate precision and scale with Spark's rules. The dialect uses StarRocks precision, scale, and arithmetic rules, so intermediate types and rounding can differ. The result types of `avg`, `ceil`, and `floor` are the exception: see [Functions with Spark values](#functions-with-spark-values).
-- **Cast leniency**: a non-constant `CAST(string AS INT)` or `CAST(string AS BIGINT)` uses Spark's integer parser: byte-wise whitespace trimming, one optional sign, no scientific notation, and a fractional part truncated toward zero (`'1.5'` becomes `1`, `'1e3'` becomes `NULL`, `'2147483648'` as `INT` becomes `NULL`). The choice between the strict ANSI form and the lenient form is made when the statement is analyzed, so a view keeps the behavior of the session that created it, and the ANSI error text is StarRocks-flavored rather than Spark's `CAST_INVALID_INPUT`. `CAST` to `TINYINT` or `SMALLINT` uses the same Spark parser, so `CAST('1.5' AS TINYINT)` is `1` and `CAST('128' AS TINYINT)` is `NULL`; with `spark_ansi_enabled` the strict parser raises for a fractional or out-of-range value instead. `TRY_CAST` and the implicit coercions added by the analyzer (`'1.5' = 1`) keep StarRocks cast rules (`TRY_CAST('1.5' AS TINYINT)` is `NULL` in both dialects). `spark_ansi_enabled` also maps ANSI mode to the overflow and division-by-zero `sql_mode` bits; Spark's strict ANSI cast behavior is otherwise not emulated. A strict ANSI parse error is raised for the whole chunk, not per row, so it also fails a row whose `CASE` or `IF` branch is not selected: with `spark_ansi_enabled` on, `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end` raises for the row `s = 'abc'`, while Spark returns `-1` and `12` for the input (`'abc'`, `'12'`) because it evaluates the selected branch only. The non-ANSI baseline is unaffected, since the lenient parser returns `NULL` instead of raising. Cast conversions also differ at the numeric boundaries and for non-finite input: `CAST('NaN' AS DOUBLE)`, `CAST('Infinity' AS DOUBLE)`, and `CAST('-Infinity' AS DOUBLE)` are `NULL` in StarRocks and `NaN`/`±Infinity` in Spark; a `DOUBLE` or `FLOAT` outside the `INT`/`BIGINT` range or non-finite is `NULL` in StarRocks and an implementation-defined value in Spark (for example `CAST(1e30 AS INT)` is `NULL` in StarRocks, and Spark returns `2147483647` for the `FLOAT` case); a string cast to `DECIMAL` that exceeds the declared precision returns `NULL` in Spark and a saturated or over-wide value in StarRocks (for example `CAST('92233720368547758070000' AS DECIMAL(20,4))`); and a year-only date string such as `CAST('0042' AS DATE)` is `0042-01-01` in Spark and `NULL` in StarRocks.
+- **Cast leniency**: a non-constant `CAST(string AS INT)` or `CAST(string AS BIGINT)` uses Spark's integer parser: byte-wise whitespace trimming, one optional sign, no scientific notation, and a fractional part truncated toward zero (`'1.5'` becomes `1`, `'1e3'` becomes `NULL`, `'2147483648'` as `INT` becomes `NULL`). The choice between the strict ANSI form and the lenient form is made when the statement is analyzed, so a view keeps the behavior of the session that created it, and the ANSI error text is StarRocks-flavored rather than Spark's `CAST_INVALID_INPUT`. `CAST` to `TINYINT` or `SMALLINT` uses the same Spark parser, so `CAST('1.5' AS TINYINT)` is `1` and `CAST('128' AS TINYINT)` is `NULL`; with `spark_ansi_enabled` the strict parser raises for a fractional or out-of-range value instead. `TRY_CAST` and the implicit coercions added by the analyzer (`'1.5' = 1`) keep StarRocks cast rules (`TRY_CAST('1.5' AS TINYINT)` is `NULL` in both dialects). `spark_ansi_enabled` also maps ANSI mode to the overflow and division-by-zero `sql_mode` bits; Spark's strict ANSI cast behavior is otherwise not emulated. A strict ANSI parse error is raised for the whole chunk, not per row, so it also fails a row whose `CASE` or `IF` branch is not selected: with `spark_ansi_enabled` on, `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end` raises for the row `s = 'abc'`, while Spark returns `-1` and `12` for the input (`'abc'`, `'12'`) because it evaluates the selected branch only. The non-ANSI baseline is unaffected, since the lenient parser returns `NULL` instead of raising. Cast conversions also differ at the numeric boundaries and for non-finite input: `CAST('NaN' AS DOUBLE)`, `CAST('Infinity' AS DOUBLE)`, and `CAST('-Infinity' AS DOUBLE)` are `NULL` in StarRocks and `NaN`/`±Infinity` in Spark; a `DOUBLE` or `FLOAT` outside the `INT`/`BIGINT` range or non-finite is `NULL` in StarRocks and an implementation-defined value in Spark (for example `CAST(1e30 AS INT)` is `NULL` in StarRocks, and Spark returns `2147483647` for the `FLOAT` case); a `DECIMAL` outside the integer range follows Spark without `spark_ansi_enabled` (see [Functions with Spark values](#functions-with-spark-values)), and with `spark_ansi_enabled` it is `NULL` while Spark raises `CAST_OVERFLOW`; a string cast to `DECIMAL` that exceeds the declared precision returns `NULL` in Spark and a saturated or over-wide value in StarRocks (for example `CAST('92233720368547758070000' AS DECIMAL(20,4))`); and a year-only date string such as `CAST('0042' AS DATE)` is `0042-01-01` in Spark and `NULL` in StarRocks.
 - **TIMESTAMP precision and time zone**: `TIMESTAMP`, `TIMESTAMP_LTZ`, and `TIMESTAMP_NTZ` are mapped to `DATETIME`, which has no time zone. Fractional-second precision follows the StarRocks `DATETIME` type rather than Spark's fixed microsecond precision. Conversions that depend on the session time zone use the `time_zone` variable; Spark's timestamp-instant semantics are not preserved.
-- **Unix timestamp conversion before 1970**: the format form of `unix_timestamp` returns the same negative second count as Spark, so `unix_timestamp('1969-12-31 23:59:00', 'yyyy-MM-dd HH:mm:ss')` is `-28860` with `time_zone` set to `Asia/Shanghai` in both dialects. The one-argument form and `from_unixtime` have no instant before 1970-01-01 00:00:00 UTC: with `time_zone` set to `Asia/Shanghai`, `unix_timestamp('1970-01-01 00:00:00')` is `0` in StarRocks and `-28800` in Spark, `unix_timestamp('1960-01-01 00:00:00')` is `0` in StarRocks and `-315648000` in Spark, and `from_unixtime(-28800)` is `NULL` in StarRocks and `1970-01-01 00:00:00` in Spark. Values for instants after 1970 agree.
-- **`upper` and `lower` of a column**: a column argument maps case ASCII-only in the backend, so `upper(s)` for a column value `héllo wörld` returns `HéLLO WöRLD` in StarRocks and `HÉLLO WÖRLD` in Spark. The mapping becomes Unicode, also for a column, when the session enables `lower_upper_support_utf8` (the backend then uses ICU); the variable defaults to `false`. A constant expression is folded in the frontend with Java's Unicode mapping and agrees with Spark (`upper('ß')` is `SS`), so the column and constant paths differ. The same applies to `lcase` and `ucase`, the aliases of `lower` and `upper`.
 - **`abs` of the smallest value**: `abs(INT_MIN)` is `-2147483648` in Spark (it wraps) and `2147483648` in StarRocks (the positive magnitude, possibly widened); the same holds for `BIGINT_MIN`.
 - **`explode` of a NULL array**: `explode(CAST(NULL AS ARRAY<STRING>))` returns zero rows in Spark and raises `table function not support null parameter` in StarRocks.
-- **`pmod` with `LARGEINT` arguments**: Spark has no `LARGEINT` type, so a `LARGEINT` argument runs the native StarRocks function. Every other argument type follows Spark: string arguments go through binary arithmetic, so `pmod(5, '3')` is `2.0` as a `DOUBLE` (and a non-numeric string is `NULL`); a `BOOLEAN`, `DATE`, `DATETIME`, or binary argument is an analysis error, as Spark's `DATATYPE_MISMATCH`; and numeric arguments keep the Spark `DECIMAL` result type and a zero divisor returns `NULL`.
+- **`pmod` with `LARGEINT` or `DECIMAL256` arguments**: Spark has neither type, so such an argument runs the native StarRocks function. Every other argument type follows Spark: string arguments go through binary arithmetic, so `pmod(5, '3')` is `2.0` as a `DOUBLE` (and a non-numeric string is `NULL`); a `BOOLEAN`, `DATE`, `DATETIME`, or binary argument is an analysis error, as Spark's `DATATYPE_MISMATCH`; and numeric arguments keep the Spark `DECIMAL` result type and a zero divisor returns `NULL`.
 - **`hash` and `xxhash64`**: rejected rather than executed with different values, because Spark uses seed 42 and its own type rules.
 - **`array_intersect`**: both dialects return the distinct common elements and keep NULL, but Spark does not define the element order and StarRocks does not preserve the order of the first array.
 - **`get_json_object`**: a nested array or object is returned as re-serialized JSON with a space after `,` and `:`, so `get_json_object('{"a":{"b":[1,2]}}', '$.a')` returns `{"b": [1, 2]}` instead of Spark's `{"b":[1,2]}`. Scalars are returned unchanged.
@@ -71,11 +69,17 @@
 - `collect_list` and `collect_set` (`spark_collect_list`, `spark_collect_set`): NULL values are dropped, and an empty or all-NULL group returns an empty array.
 - `avg` of a `DECIMAL`: the result is `DECIMAL(min(p + 4, 38), min(s + 4, 38))`, rounded once, HALF_UP, in the final division. Other argument types keep the StarRocks aggregate.
 - `avg` and `sum` of a `DECIMAL` overflow to `NULL`: the accumulator is `DECIMAL(min(p + 10, 38), s)`, so a sum that does not fit stays `NULL` through the partial and final aggregation stages, and `avg` is `NULL` when the accumulated sum does not fit that type or the rounded quotient does not fit its result type. `sum` returns `DECIMAL(min(p + 10, 38), s)`; an empty or all-NULL group returns `NULL` for both. A `DOUBLE` sum or average whose exact result exceeds the largest finite value can differ at that boundary: the engines accumulate in a different order, so Spark can overflow to `Infinity` while StarRocks stays at `1.7976931348623157e+308`, and either value changes with the input order; below the boundary the results agree within ordinary floating-point rounding.
-- `ceil` and `floor` of a `DECIMAL`: the result is `DECIMAL(min(p - s + 1, 38), 0)`, or `DECIMAL(p, 0)` when the scale is 0, computed from the argument's own digits instead of through a HALF_EVEN cast. A `DOUBLE` argument runs `spark_ceil_double` / `spark_floor_double`: a `NaN` returns `0` and an out-of-range value saturates to the `BIGINT` boundary, as in Spark. An integral argument is returned unchanged as `BIGINT` without a `DOUBLE` round trip, so `ceil(cast(9007199254740993 as bigint))` keeps every digit and `floor(9223372036854775807)` does not overflow, as in Spark.
+- `ceil` and `floor` of a `DECIMAL`: the result is `DECIMAL(min(p - s + 1, 38), 0)`, or `DECIMAL(p, 0)` when the scale is 0, computed from the argument's own digits instead of through a HALF_EVEN cast. A `DOUBLE` argument runs `spark_ceil_double` / `spark_floor_double`: a `NaN` returns `0` and an out-of-range value saturates to the `BIGINT` boundary, as in Spark. An integral argument is returned unchanged as `BIGINT` without a `DOUBLE` round trip, so `ceil(cast(9007199254740993 as bigint))` keeps every digit and `floor(9223372036854775807)` does not overflow, as in Spark. A `LARGEINT` column, a type Spark does not have, is returned unchanged as `LARGEINT`.
 - `percentile_approx` and `approx_percentile` (`spark_percentile_approx`): runs an exact port of Spark 3.5.2's Greenwald-Khanna summary (the same head buffer, compression threshold, merge deltas, and integer `targetError` arithmetic), and the result types follow Spark: `INT` truncates the quantile toward zero, `DECIMAL` keeps its precision and scale, and `DATE` / `TIMESTAMP` keep their own type. An `ARRAY<DOUBLE>` percentage returns `ARRAY<argument type>`, and an empty percentage array returns `NULL`. The optional third argument is Spark's accuracy (default `10000`, a constant integer in `(0, 2147483647]`), and the relative error is `1 / accuracy`. As in Spark, the percentage must be a constant in `[0, 1]` and must not be `NULL`, a non-numeric and non-date argument is an analysis error, and `DISTINCT` is supported. A `LARGEINT` argument (a type Spark does not have) and `DECIMAL256` keep the native `percentile_approx`. The digest matches Spark's for the same sequence of inserts and merges, but a distributed plan can merge partial states in a different order, so a quantile can still differ within the accuracy bound, as with any approximate aggregate. A `DECIMAL` percentile that does not fit the argument's precision after the conversion back from `DOUBLE` is `NULL`, as in Spark: `percentile_approx(CAST(99999999999999999 AS DECIMAL(17,0)), 0.5)` is `NULL`, and for an `ARRAY` percentage only the overflowing element is `NULL`. The conversion reads the shortest decimal form that round-trips to the `DOUBLE`; Spark reads the form that its JVM's `Double.toString` prints, which on Java 8 through Java 17 can be a longer non-shortest form (JDK-4511638, fixed in Java 19). For a magnitude of at least 2^53 this can change the last restored digit: on Java 8-17 `percentile_approx` of a `DECIMAL(38,0)` value such as `2707772172257312768` returns `2707772172257312800`, while here it returns `2707772172257313000`, the shortest round-trip value that Java 19 and later also use.
 - `sqrt`, `asin`, `acos`, `sin`, `cos`, `tan`, `atan`, `sinh`, `cosh`, `tanh`, `cbrt`, `exp`, `pow` / `power`, `atan2`, `cot`, `log(base, value)`, `log2`, and `sign` / `signum`: the functions keep `NaN` and `±Infinity` as values (`sqrt(-1)` is `NaN`, `exp(710)` is `Infinity`, `cot(0)` is `Infinity`, `log2(0)` and `log2(-1)` are `NULL`, `log(1, 2)` is `Infinity`, `sign(NaN)` is `NaN`), while the StarRocks functions return `NULL` at these boundaries. `ln` and `log10` already agree and stay native.
+- `pmod` (`spark_pmod`): the remainder with the dividend's sign eliminated, `NULL` for a `NULL` argument or a zero divisor, with Spark's result types (the common numeric type, or the `DECIMAL` remainder type). Each argument is evaluated once, so `pmod(hash(uuid()), n)` and `pmod(cast(rand() * 100 as int) - 50, 7)` stay in `[0, n)`.
+- `unix_timestamp` and `to_unix_timestamp` with one argument (`spark_unix_timestamp`), and `from_unixtime` (`spark_from_unixtime`): an instant before 1970-01-01 00:00:00 UTC is a negative second count, as in Spark. With `time_zone` set to `Asia/Shanghai`, `unix_timestamp(cast('1960-06-01 12:00:00' as timestamp))` is `-302472000`, `unix_timestamp(cast('1960-01-01' as date))` is `-315648000`, `unix_timestamp('1969-12-31 23:59:00')` is `-28860`, and `from_unixtime(-28860)` is `1969-12-31 23:59:00`. A string argument is parsed with the default pattern `yyyy-MM-dd HH:mm:ss`, and `from_unixtime` formats with the pattern rules below.
+- `upper`, `ucase`, `lower`, and `lcase` (`spark_upper`, `spark_lower`): the case mapping is Unicode for every value, whatever `lower_upper_support_utf8` is, so `upper(s)` of `héllo wörld` is `HÉLLO WÖRLD` and `upper` of `straße` is `STRASSE`, as in Spark.
+- `CAST(... AS STRING)` and the implicit string conversion of `concat`, `||`, and `concat_ws` (`spark_bool_to_string`, `spark_double_to_string`, `spark_float_to_string`): a `BOOLEAN` is `true` or `false`, and a `DOUBLE` or `FLOAT` is rendered with Java's `Double.toString` / `Float.toString` as on Java 17, the JVM of Spark 3.5: at least one fraction digit and scientific notation outside `[1e-3, 1e7)`, so `cast(1.0D as string)` is `1.0`, `cast(1.0E7D as string)` is `1.0E7`, `cast(4.35E-5D as string)` is `4.35E-5`, and `cast(1.0E23D as string)` is `9.999999999999999E22`. The elements of an `ARRAY<BOOLEAN>`, `ARRAY<DOUBLE>`, or `ARRAY<FLOAT>` argument of `concat_ws` keep the StarRocks rendering.
+- `CAST` of a `DECIMAL` to `TINYINT`, `SMALLINT`, `INT`, or `BIGINT` (`spark_decimal_to_*`): the value is truncated toward zero and an out-of-range value keeps the low bits, as in Spark without ANSI mode, so `CAST(CAST('12345678901.9' AS DECIMAL(20,1)) AS INT)` is `-539222987`. With `spark_ansi_enabled` the StarRocks cast applies (see [Accepted semantic differences](#accepted-semantic-differences)).
+- `concat_ws`: every argument and the separator are evaluated once.
 - `split_part`: an empty delimiter does not split, so a part of `1` or `-1` returns the whole string and any other part returns `''`, and any NULL argument returns NULL. A `0` part number that is a constant is an analysis error, as in Spark. A `0` produced per row returns `NULL` instead of raising Spark's `INVALID_INDEX_OF_ZERO`, because an expression is evaluated over the whole chunk and an error would also fail the rows whose `CASE` or `IF` branch is not selected (`case when n = 0 then 'zero' else split_part('a,b', ',', n) end` over `n` in (`0`, `1`) is `zero` and `a` in Spark and `NULL` and `a` here).
-- `date_format`, `from_unixtime`, `to_date`, `to_timestamp`, `to_unix_timestamp`, and `unix_timestamp` with a format: formats and parses with `java.text.SimpleDateFormat` under the LEGACY parser policy, including the `S` (fraction-of-second digits), `u` / `D` / `F` / `W` / `Y` / `w`, `a` / `h` / `k` / `K`, and `z` / `Z` / `X` pattern letters. The `y` year run follows the same parser: `yy` renders the two-digit year, and every other count N renders exactly N digits, zero padded, so year 2024 with `yyyyy` is `02024`, while year 999 with `yyy`, `yyyy`, and `yyyyyy` gives `999`, `0999`, and `000999`. Parsing consumes the same digit run, so `to_timestamp('000999-02-03', 'yyyyyy-MM-dd')` is `0999-02-03`. For formatting, a constant format that has an exact MySQL equivalent keeps the native function, so partition pruning still applies to `date_format` on a partition column, and a constant format whose year run is exactly 2 or 4 letters keeps the native `date_format` as well, while other year-run lengths run the Spark backend function. Parsing with a format always runs the Spark backend function, because MySQL's `str_to_date` tolerates a value that does not supply every field of the pattern, accepts year 0, and clamps a pre-1970 instant to `0`: `to_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`, `unix_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`, `to_date('2024-01-05 xx', 'yyyy-MM-dd HH')`, `to_timestamp('2024-01-5 10:00', 'yyyy-MM-dd HH:mm:ss')`, and `to_date('0000-01-05', 'yyyy-MM-dd')` are `NULL` in both dialects. When the pattern names the year and the day of month together with a week or day-of-year letter, the day of month decides the date and the other field is only checked against it, as `SimpleDateFormat` does: `to_date('2024-02-29 09', 'yyyy-MM-dd w')`, `to_date('2024-02-29 5', 'yyyy-MM-dd W')`, `to_date('2024-02-29 5', 'yyyy-MM-dd F')`, and `to_date('2024-02-29 060', 'yyyy-MM-dd DDD')` are all `2024-02-29`, while a value that contradicts the date such as `to_date('2024-02-29 200', 'yyyy-MM-dd DDD')` or `to_date('2024-02-29 2', 'yyyy-MM-dd u')` is `NULL`. A pattern that names only the week-year `Y` builds the date from the week fields and ignores the month and day of month: `to_date('2023-12-31', 'Y-MM-dd')` is `2023-01-01`, the first day of week 1 of 2023, and `to_date('2024-02-29', 'Y-MM-dd')` is `2023-12-31`.
+- `date_format`, `from_unixtime`, `to_date`, `to_timestamp`, `to_unix_timestamp`, and `unix_timestamp` with a format: formats and parses with `java.text.SimpleDateFormat` under the LEGACY parser policy, including the `S` (fraction-of-second digits), `u` / `D` / `F` / `W` / `Y` / `w`, `a` / `h` / `k` / `K`, and `z` / `Z` / `X` pattern letters. The `y` year run follows the same parser: `yy` renders the two-digit year, and every other count N renders exactly N digits, zero padded, so year 2024 with `yyyyy` is `02024`, while year 999 with `yyy`, `yyyy`, and `yyyyyy` gives `999`, `0999`, and `000999`. Parsing consumes the same digit run, so `to_timestamp('000999-02-03', 'yyyyyy-MM-dd')` is `0999-02-03`. For `date_format`, a constant format that has an exact MySQL equivalent keeps the native function, so partition pruning still applies to `date_format` on a partition column, and a constant format whose year run is exactly 2 or 4 letters keeps the native `date_format` as well, while other year-run lengths run the Spark backend function. Parsing with a format always runs the Spark backend function, because MySQL's `str_to_date` tolerates a value that does not supply every field of the pattern, accepts year 0, and clamps a pre-1970 instant to `0`: `to_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`, `unix_timestamp('2024-01-05', 'yyyy-MM-dd HH:mm:ss')`, `to_date('2024-01-05 xx', 'yyyy-MM-dd HH')`, `to_timestamp('2024-01-5 10:00', 'yyyy-MM-dd HH:mm:ss')`, and `to_date('0000-01-05', 'yyyy-MM-dd')` are `NULL` in both dialects. When the pattern names the year and the day of month together with a week or day-of-year letter, the day of month decides the date and the other field is only checked against it, as `SimpleDateFormat` does: `to_date('2024-02-29 09', 'yyyy-MM-dd w')`, `to_date('2024-02-29 5', 'yyyy-MM-dd W')`, `to_date('2024-02-29 5', 'yyyy-MM-dd F')`, and `to_date('2024-02-29 060', 'yyyy-MM-dd DDD')` are all `2024-02-29`, while a value that contradicts the date such as `to_date('2024-02-29 200', 'yyyy-MM-dd DDD')` or `to_date('2024-02-29 2', 'yyyy-MM-dd u')` is `NULL`. A pattern that names only the week-year `Y` builds the date from the week fields and ignores the month and day of month: `to_date('2023-12-31', 'Y-MM-dd')` is `2023-01-01`, the first day of week 1 of 2023, and `to_date('2024-02-29', 'Y-MM-dd')` is `2023-12-31`.
 - `to_char` and `to_varchar` of a number: formats with Spark's numeric pattern (`0 9 . D , G $ S MI PR`), and a value that the pattern cannot represent fills every digit position with `#` (for example `##.#`). As in Spark 3.5, only numeric input is accepted: a date, timestamp, or binary argument is an analysis error.
 - `months_between` (`spark_months_between`): counts the whole calendar months between the two timestamps and adds the remaining days and time of day as a fraction of a 31-day month. When both arguments fall on the same day of the month, or both are the last day of their month (February included), the result is a whole number of months. The optional third argument `roundOff` (default `true`) rounds the result to 8 decimal places, and `false` returns the unrounded value. The result is `DOUBLE`, a NULL in any argument returns NULL, and the third argument must be `BOOLEAN`: an integer or a string is an analysis error, as in Spark.
 
```

## 附录 D:csv 改动行号

- `function_status.csv`(CRLF,保持不变):改了第 6、7、8、10、20、29、51、60、64、70、74、85、132 行,完整新行在 `new/tools/spark-compat/golden/function_status.csv`。
- `allowlist.csv`:删除 `cast_d_to_int`(第 4、5 行)、`dt_unix_timestamp_1`(第 29、30 行)、`trim_upper`(第 252、253 行)、`env_user_value`(第 256、257 行),共 8 行。新增 N-I6 的 `err_distinct_unrewritten` 条目(如果加了这个探针)。
