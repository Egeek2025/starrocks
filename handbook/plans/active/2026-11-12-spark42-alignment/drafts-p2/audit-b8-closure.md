# 第 8 批审计：视图里其余的隐式类型、D4 报错、文档(R1–R3)

审计代理，2026-11-19。基线 HEAD `16fc90a9d73`,集群上是 f1fix。施工说明见 `batch8-closure.md`,期望值见 `b8/spark-expected.md`(Spark 3.5.2 与 4.2.0,ANSI 关和开，4 份输出逐字节相同)。没有编译，没有提交。取证只用 `cycle.sh query`,都是 f1fix 上的只读查询;取证用内联的 `select ... from (select cast(...) ...) t` 子查询代替表 t8,没有建表或建视图，没碰旧视图，也没碰 `spark_string_to_decimal`。存储形式的取证只用了 `EXPLAIN VERBOSE`,不执行，所以不会触到 BE 的通配 DECIMAL。

## 结论先行

| 项 | 结论 |
|---|---|
| R1 根因 | Spark 方言写进表达式的转换几乎都来自同一个工厂 `SparkExprs.cast`,而它造出的是**隐式** CAST(`new CastExpr(Type, Expr)` 默认 `isImplicit = true`)。视图和物化视图的 SQL 不打印隐式 CAST(`AST2StringVisitor.visitCastExpr` 第 1311–1313 行),所以这些 CAST 承载的 Spark 类型在存储定义里全部丢失，重新分析时按原生规则重新定型或重新选重载。第 7 批只改了 DECIMAL `+ - *` 第一种形状的 4 处(`storedCastTo`),本批把其余的全部列出来(1.2 节，共 9 类) |
| R1 修法 | `SparkExprs.cast` 改为造显式 CAST(没有 TypeDef,与 `SparkTypeCoercion.castTo` 相同)。一行改动覆盖 `castTo`、`pmodCast`、`castToInt`、`typedNull`,以及解析期的日期、集合、`conv`、`nullif`、`percentile_approx` 等全部调用点，见 1.3 节选型理由。另外修了两个**直接查询就已经不对**的形状:`round(DECIMAL, d)` 原生是 decimal(38, d),`-DECIMAL` 原生是 (-1) * v 得到的更宽类型 |
| R1 期望值 | v8 的 24 列中，有 21 列在 FE 测试和 test/sql 里按期望值文件断言。e6 `bround`、e23 `ceil(v, 1)`、e24 `floor(v, -1)` 目前 Spark 方言直接报 `[UNRESOLVED_ROUTINE]`,连视图都建不出来，属于新函数支持，写入待决定 D1。其余 19 个不在文件里的形状，断言的是"视图类型 = 同一会话直接查询的类型"(D2) |
| R2(D4) | 三种情况都在 `SparkMaterializedViews` 里报 `SemanticException`,消息写明原因和改法(建异步物化视图，或去掉该属性，或 `set sql_dialect = 'starrocks'`)。原生会话不经过 Spark 解析，行为不变。`refresh_mode = 'auto'` 也一并报错(D3) |
| R3 | docs/en 第 88 行一带写明 D3(`SHOW CREATE` 显示什么)、D4 的三种报错、R1 修了哪些形状以及旧视图要重建;第 135 行补了 round 和一元负号;已知差异表加了 D5 |
| 交付 | 新增 `SparkViewStoredTypeTest`(6 例);`SparkMaterializedViewDialectTest` 加 4 例;新建 `test/sql/test_spark_b8_closure`;新增 `plan-audit/toggle-fixes-g.py`(G1–G6);`cycle.sh` 接入 G 项。toggle 脚本本机自测通过(5.3 节) |

## 1. R1:视图里其余由隐式 CAST 或 rectify 承载的 Spark 类型

### 1.1 机制

- 视图的存储定义是分析后 AST 的 StarRocks SQL。隐式 CAST 只打印子节点(`AST2StringVisitor.java:1310-1314`),显式 CAST 打印成 `CAST(x AS <type.toString()>)`。
- 视图展开和物化视图刷新都用 StarRocks 解析器读这段 SQL,再按原生方言分析。`spark_*` 调用这时没有方言上下文，Spark 重写器不会再跑。唯一还会执行的 Spark 逻辑是 `SparkDecimalFunctions.rectifyFunction`(按函数名触发),它根据**重新分析得到的参数类型**推算返回类型。
- 所以只要某个 Spark 类型只存在于隐式 CAST 里，重新分析时它就会变成原生类型。rectify 定型的函数(`spark_remainder`、`spark_pmod`、`spark_ceil/floor`)也会跟着参数一起偏:rectify 的公式本身没错，错在拿到的参数类型。
- 字面量：存储 SQL 里的 `3` 重新解析后是 TINYINT,Spark 里它是 INT(在 DECIMAL 旁边是 DECIMAL(1,0))。Spark 方言用 `castTo` 给字面量加的那层 CAST 正好也是隐式的，所以同样会丢。

### 1.2 形状清单(代码位置都在 `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/` 下)

"f1fix 表现"一栏标"实测"的，是在 f1fix 上用原生方言 `EXPLAIN VERBOSE` 跑存储形式得到的结果;标"推断"的，是按 1.1 的机制推出来的。

| # | 形状(例) | 承载 Spark 类型的位置 | 存储形式 → 重新分析 | f1fix 表现 |
|---|---|---|---|---|
| S1 | DECIMAL `%`,操作数为整数或字面量:`v % 3`、`v % i` | `function/SparkFunctionRewriter.java` `rewriteDecimalRemainder` 的两个 `castTo(decimal128(...))`(约第 1240 行),返回类型由 `SparkDecimalFunctions.rectifyFunction` 的 SPARK_REMAINDER 分支按参数推算 | `spark_remainder(v, 3, 0)`:参数里有非 DECIMAL,rectify 不进分支，解析到 DOUBLE 重载 | 实测：`spark_remainder[(1.25, 3.0, 0); args: DOUBLE,DOUBLE,TINYINT; result: DOUBLE]`,`v % i` 同样如此。Spark 是 decimal(3,2) / decimal(7,2) |
| S2 | DECIMAL `pmod`,操作数为整数或字面量:`pmod(v, 2)`、`pmod(v, i)` | `rewritePmod` → `pmodOperand` → `pmodCast`(约第 2175 行);rectify 的 SPARK_PMOD 分支 | `spark_pmod(v, 2, 0)` → DOUBLE 重载 | 实测：`spark_pmod[(1.25, 2.0, 0); args: DOUBLE,DOUBLE,TINYINT; result: DOUBLE]` |
| S3 | 整数 `pmod`、`%`、`+ - *`,Spark 结果类型比某个操作数宽:`pmod(h, 1000)`、`h % 1000`、`h + 1`、`h * 1000`(h 为 SMALLINT) | `rewriteAddSubtractMultiply` 的 `castTo(result, …)`(约第 969 行)、`rewriteRemainder` 的整数分支(约第 1045 行)、`pmodCast` | `spark_add(h, 1, 0)` 等按 SMALLINT 重载解析，结果为 SMALLINT(会在 32767 处回绕);Spark 是 INT | 实测：三个函数都是 `args: SMALLINT,SMALLINT,TINYINT; result: SMALLINT` |
| S4 | 整数的 `ceil`/`floor`:`ceil(i)` | `rewriteCeilFloor` 的 `cast(BIGINT, …)`(约第 2551 行) | `coalesce(i)` → INT;Spark 是 BIGINT | 实测：`coalesce(i)` 是 INT 的 slot |
| S5 | 解析期日期函数:`date_add`/`date_sub`/`dateadd`/`date_from_unix_date`、`add_months`、`date(x)`、`timestamp(x)`/`to_timestamp_ntz/ltz`、`trunc`、`date_trunc`、`timestamp_seconds`、`make_date`、`months_between`、`next_day`/`trunc`/`date_trunc` 的类型化 NULL | `function/SparkDateTimeFunctions.java` 第 244、246、254–255、264、269、295、336、355–356、376、378、391、393、426 行的 `cast(...)` | `days_add(d, 1)` → DATETIME,Spark 是 DATE;`date(ts)` 存成 `ts`,类型为 DATETIME,而且值也错，时间部分没去掉;`timestamp_seconds(i)` 存成 `from_unixtime(i)`,是 VARCHAR | 实测：`days_add`、`add_months` 都是 `'2026-…-.. 00:00:00'` 的 DATETIME,`from_unixtime(1)` 是字符串。`date(ts)` 是推断 |
| S6 | 类型化 NULL:`cast(date AS INT)`(LEGACY)、`date + NULL`(4.2)、`typedNull` | `rewriteCastSource` 第 342 行、`typedNull` 约第 1559 行 | `coalesce(NULL)` / `NULL` → NULL 类型(typeof 为 void) | 推断 |
| S7 | 移位、`concat_ws`、`conv`、`nullif`、`percentile_approx`、`sequence`、`transform` 的参数转换 | `SparkFunctionRewriter` 第 670 行(`castToInt`)、1917、1931、1939(concat_ws)、2002(conv 的数字转字符串)、2229–2230(nullif 的 DOUBLE)、2472、2494、2520、2522(percentile_approx)、2614(sequence);`function/SparkCollectionFunctions.java:81`(transform 的下标) | 重新分析时按原生重载与隐式转换处理。`conv(number, …)` 会落到 BIGINT 重载(第 1978 行注释描述的正是这个差异);其余多数在原生侧碰巧得到同一类型 | 推断，逐个值的影响未实测 |
| S8 | `spark_cast_integral`、`spark_cast_decimal`、`spark_decimal_<op>` 的参数加宽 | 第 317、331、465–470、1199–1200 行 | 这几个是钉类型的调用，第 7 批 `SparkPinnedReturnTypes.print` 已经把它们的隐式参数打印成 `CAST(...)` | 已由第 7 批修好;本批改成显式后打印结果不变 |
| S9 | 直接查询就不对:`round(DECIMAL, d)`、一元负号 `-DECIMAL` | `rewriteRound` 对 DECIMAL 不处理，走原生 round;`rewriteUnaryMinus` 对非整数返回 null,走原生 `(-1) * v` | 原生 round 是 DECIMAL128(38, d);`(-1) * v` 的类型更宽 | 实测(Spark 会话直接查):`typeof(round(v, 1))` = decimal(38,1),Spark 是 decimal(7,1)(e5);`typeof(-v)` = decimal(16,2),Spark 是 decimal(7,2)(e8)。值相同 |

还逐个核对过：以下形状在 f1fix 上已经和 Spark 一致，本批没有为它们改代码。

- rectify 定型、但参数本身就是列或显式 CAST 的形状:DECIMAL 与 DECIMAL 的 `%`/`pmod`(e1、e2、e17,两边重新推算的结果相同)、`spark_ceil/floor(DECIMAL)`(e3、e4)、`spark_decimal_check`(第 7 批)、`spark_decimal_divide` 的计数除数(第 6 批，显式)、`spark_sum/avg`(按参数推算)、`spark_to_char`。
- 原生类型本来就和 Spark 相同的：e7 `abs`、e9 `div`、e12–e16(`greatest/least` 走 `SparkTypeCoercion` 的显式 CAST,`if/coalesce/case` 是原生公共类型)。
- 第 7 批已修的：e10、e11、e20–e22。

以上是我在 f1fix 上对 21 列直接查询的实测结果(LEGACY 和 ANSI):除 e5、e8 外，类型和值都与期望值文件一致。

### 1.3 修法与选型理由

- **G1,`SparkExprs.cast` 改为显式**(`function/SparkExprs.java`):`cast.setImplicit(false)`。
  - 理由 1:S1–S7 的根因相同，都是 Spark 方言造的 CAST 是隐式的。逐个调用点改成 `storedCastTo` 要改 40 多处，以后新加的重写还会再犯;改工厂只有一处，新代码默认就对。
  - 理由 2:钉类型只适用于"同一个签名有多个返回类型"的函数(第 7 批 `PINNING_FUNCTIONS`)。S1–S7 的问题出在参数类型或外层 CAST 上，钉类型修不了。rectify 定型的函数只要参数是显式 CAST,重新分析时 rectify 就会得到原来的结果，不需要再加钉子。
  - 理由 3:值不变。没有 TypeDef 的显式 CAST 与隐式 CAST 在分析器里走同一条路(`ExpressionAnalyzer.visitCastExpr` 第 1067 行:`isImplicit() || getTargetTypeDef() == null` 时都取 `getType()`)。到 BE 也是同一个转换;唯一区别是转 CHAR 时截断(`ExprToThrift.java:552`),Spark 方言里没有转 CHAR 的地方。常量折叠时显式 CAST 用 `castToExplicitly`,它只在 NULL 和 CHAR 上与 `castTo` 不同(`ConstantOperator.java:675-686`)。
  - 第 7 批的 `storedCastTo` 保留不动(F7 的撤改字符串依赖它),现在它与 `castTo` 等价。
  - 同时更新了原生文件 `ExpressionAnalyzer.java` 第 1063–1066 行的**注释**("只有 Spark 方言会造这种不带 TypeDef 的显式 CAST"),代码没有改。
- **G2,`round(DECIMAL, d)` 的 Spark 类型**:新增 `SparkFunctionRewriter.castDecimalRound`,在 `SparkDialectHooks.afterVisit` 里调用。只处理 d 为整数常量的情况(Spark 要求 d 可折叠)。类型按 Spark `RoundBase.dataType` 计算:整数位为 p - s + 1;d ≥ 0 时 scale 取 min(s, d);d < 0 时 scale 为 0,精度至少为 -d + 1;精度上限 38。调用外面套一层显式 CAST。值仍是原生 round(HALF_UP),e5 的值与期望值一致。
- **G3,一元负号 `-DECIMAL` 保持操作数类型**:`rewriteUnaryMinus` 对 DECIMAL 改用原生 `negative()`。它是一个声明 DECIMAL32/64/128 的原生函数，在 `DecimalV3FunctionAnalyzer` 里保持参数类型(实测 `negative(v)` 为 `DECIMAL64(7,2)`,`negative(x)` 为 `DECIMAL128(38,10)`),重新分析时同样如此。常量操作数仍用原生乘法(能折叠),再显式转回操作数类型。

### 1.4 没有改的

- 原生方言的行为：没有改。
- 原生优化器文件：没有改。原生文件只动了 `ExpressionAnalyzer` 里的一段注释。
- 没有加新钩子:G2 放在已有的 `afterVisit` 钩子里，没有新增钩子。

## 2. R2(D4):三种情况报错

位置是 `SparkMaterializedViews.adoptSparkQueries`(由 `SparkDialect.parse` 在降级之后调用，也就是第 7 批的入口)。异常类用 `SemanticException`,与 `Spark42UnsupportedSyntax` 保持一致。

| 情况 | 判定 | 消息(节选) |
|---|---|---|
| 同步物化视图 | StarRocks 解析器返回 `CreateMaterializedViewStmt`(既没有 REFRESH 也没有 DISTRIBUTED BY,`AstBuilder.java:2372-2389`) | `A synchronous materialized view is not supported in the Spark dialect: its query would be analyzed with the StarRocks semantics, not the Spark ones. Create an asynchronous materialized view instead (add a REFRESH clause, for example REFRESH DEFERRED MANUAL, and DISTRIBUTED BY), or set sql_dialect = 'starrocks' to create it with the StarRocks semantics.` |
| `refresh_mode` 为 incremental 或 auto | 属性值去掉空白后不区分大小写比较 | `The materialized view property refresh_mode = '<原值>' is not supported in the Spark dialect: the incremental refresh analyzes the query again with the StarRocks semantics, not the Spark ones. Remove the property or use refresh_mode = 'pct', or set sql_dialect = …` |
| Spark 解析不了的查询 | Spark 解析器抛 `ParsingException` 或 `SparkUnsupportedException`;或解析结果不是唯一的一条查询，或是 explain;或找不到查询的起止位置 | `The query of a materialized view created in the Spark dialect is analyzed as Spark SQL, and the Spark parser cannot read it (<原因>). Write the query in Spark SQL, or set sql_dialect = …` |

- 原生会话不走 `SparkDialect.parse`,所以三种情况都和以前一样，FE 测试有断言覆盖。
- `refresh_mode` 是其他值(包括非法值)时照常按 Spark 解析;非法值仍由原生分析器报它原来的错。
- `enable_dialect_downgrade` 为 false 时，这类语句在 Spark 解析阶段就失败，与以前相同，走不到这里。
- 类注释已同步，写明这是 D4,不再静默降级。

## 3. R3:docs/en

`docs/en/sql-reference/Spark_sql_dialect.md`:

- 第 88 行(ANSI mode / Views and materialized views):
  - **D3**:`SHOW CREATE MATERIALIZED VIEW` 显示的是分析后存下的 StarRocks SQL,Spark 函数显示为重写选中的 `spark_*` 函数和 CAST,ANSI 设置是一个常量参数。
  - **D4**:三种情况会报错，并给出改法。
  - **R1**:存储定义会保留哪些 Spark 结果类型(列出全部形状)。旧版本建的视图和物化视图，凡是用到这些形状的都要重建。重建前的表现：`v % 3`/`pmod(v, 2)` 返回 DOUBLE,`ceil(i)` 返回 INT,`date_add(d, 1)` 返回 DATETIME,`round(v, 1)` 返回 DECIMAL(38, 1);第 7 批已写的三种表现保留。
- 第 135 行(DECIMAL precision and scale):例外里补上 `round` of DECIMAL 和一元负号。
- **D5**:已知差异表(Accepted semantic differences)末尾加一条:`select distinct typeof(count(*))` 报 StarRocks 的 DISTINCT 与聚合混用错误，和 `select distinct count(*)` 一样;Spark 返回 1 行。不带 DISTINCT 时与 Spark 一致。

docs/zh 和 docs/ja 没有动。

## 4. 改动清单

| 文件 | 改动 |
|---|---|
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkExprs.java` | G1:`cast` 改为显式，加注释 |
| `…/spark/function/SparkFunctionRewriter.java` | G2:新增 `castDecimalRound`、`constantScale`;G3:`rewriteUnaryMinus` 的 DECIMAL 分支 |
| `…/spark/SparkDialectHooks.java` | `afterVisit` 里调用 `castDecimalRound` |
| `…/spark/SparkMaterializedViews.java` | G4–G6:三种报错、三条消息常量、`incrementalMode`;更新类注释 |
| `fe/fe-core/src/main/java/com/starrocks/sql/analyzer/ExpressionAnalyzer.java` | 只改了第 1063–1066 行的注释 |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/SparkViewStoredTypeTest.java` | 新建，见 5.1 |
| `…/SparkMaterializedViewDialectTest.java` | 新增 4 例和 2 个 import |
| `test/sql/test_spark_b8_closure/{T,R}` | 新建，由 scratchpad 里的 `gen_b8.py` 生成(`python3 -I`) |
| `docs/en/sql-reference/Spark_sql_dialect.md` | 见第 3 节 |
| `$D/plan-audit/toggle-fixes-g.py` | 新建，G1–G6 |
| `$D/cycle/cycle.sh` | PREFIXES 改为 `-[cefg]`;revert 接受 G 项;整体撤改顺序是 off A、C、E、F、G,on G、F、E、A、C;帮助文字已更新 |

本机 sha1 前 12 位:

| 文件 | sha1 |
|---|---|
| `SparkExprs.java` | `7612ed2ef9b4` |
| `SparkFunctionRewriter.java` | `cff53a8b39f1` |
| `SparkDialectHooks.java` | `f0ca9a3c5a98` |
| `SparkMaterializedViews.java` | `e0dbd0dd2949` |
| `ExpressionAnalyzer.java` | `9bebb6629e70` |
| `SparkViewStoredTypeTest.java` | `eb12af379293` |
| `SparkMaterializedViewDialectTest.java` | `00bd10157c3e` |
| `toggle-fixes-g.py` | `2fc62a683600` |
| `cycle.sh` | `7e7593688860` |

## 5. 测试

### 5.1 FE

**`SparkViewStoredTypeTest`(新)**

表 `b8_t(k, v DECIMAL(7,2), w DECIMAL(5,0), i INT, s DECIMAL(3,1), h SMALLINT, d DATE, ts DATETIME)`。

- `testLegacyViewHasTheSparkTypesOfTheExpectedFile`、`testAnsiView…`:
  - v8 的 21 列，期望值文件里的 typeof 原样写在 `V8` 里;
  - 直接查询的 typeof 必须等于文件里的值;
  - 视图在 LEGACY、ANSI 两种会话里读出的 typeof 都必须等于直接查询;
  - 在 Spark、原生两种方言下，视图列的类型、存储定义重新分析后的类型都必须等于直接查询的类型;
  - 视图能出计划。
- `testLegacyViewKeepsTheTypesOfTheImplicitCasts`、`testAnsiView…`:`MORE` 的 19 个形状(S1–S6、S9 的补充),做同样的检查，但只断言视图类型等于直接查询类型，不写死 Spark 值(D2)。
- `testDecimalRoundAndNegationHaveTheSparkTypeInADirectQuery`:e5、e8 的直接查询类型(取自期望值文件)。
- `testNativeDialectKeepsItsTypes`:原生 `round(v, 1)` 仍是 DECIMAL128(38,1),原生 `-v` 不会变成 `negative`。

**`SparkMaterializedViewDialectTest` 新增 4 例**

- `testSparkSessionRejectsASynchronousMaterializedView`:LEGACY、ANSI 两种模式。
- `testSparkSessionRejectsAnIncrementalRefresh`:incremental、INCREMENTAL、auto 三个值都报错;pct 仍按 Spark 分析。
- `testSparkSessionRejectsAQueryTheSparkParserCannotRead`:用 `join [broadcast]`,这是 StarRocks 能解析、Spark 不能解析的写法。
- `testNativeSessionParsesTheThreeFormsAsBefore`。

### 5.2 test/sql `test_spark_b8_closure`

- ANSI 关、开两轮。每轮对 t8 做三件事：直接查 typeof 和值;建视图 v8 / v8a,查 typeof 和值;在原生方言下查值。ANSI 轮还会读 LEGACY 视图 v8。期望值都取自 `b8/spark-expected.md` 的主表。
- **补测段(第 2 版新增)**:
  - 先 `set time_zone = 'Asia/Shanghai'`(与 Spark 的 `spark.sql.session.timeZone` 一致),再建表 t8m(多 h SMALLINT、d DATE、ts DATETIME 三列),数据与文件相同。
  - 在 LEGACY 和 ANSI 下各建一个视图(v8m、v8ma)。每个视图在 LEGACY、ANSI 两种会话里分别查 x1–x19 的 typeof 和值，再在原生方言下查值。期望值都取自文件末尾的"补测"一节。
  - 唯一例外是 x15 的 k=2(`timestamp_seconds(-8)`):StarRocks 返回 NULL,Spark 返回 `1970-01-01 07:59:52`,见 D5。所以 x15 单独用 `where k <> 2` 查 k=1、3;typeof 仍包含 x15。D5 决定修复后，把这个过滤去掉即可。
- R2 三种报错用 `[REGEX]` 匹配。
- 再建一个不带这些选项的异步物化视图 `mv_b8`(取 e1、e5、e8、e17 四列),刷新后查 typeof 和值。期望值来自期望值文件的同一组表达式。
- 生成脚本在 scratchpad 的 `gen_b8.py`,用 `python3 -I` 运行。test/sql 不在同步范围内，但 8.5 之前要在 dev03 上用最新的文件跑。

### 5.3 撤改项和本机自测

| 项 | 撤掉什么 | 应当变红的用例 |
|---|---|---|
| G1 | `SparkExprs.cast` 的 `setImplicit(false)` | `SparkViewStoredTypeTest` 的两个 `…ImplicitCasts`(`v % 3` 读回 DOUBLE,`ceil(i)` 读回 INT,`date_add` 读回 DATETIME);两个 `…ExpectedFile`(e5 的外层 CAST 也来自 `cast`,读回 decimal(38,1)) |
| G2 | `castDecimalRound` 的调用 | 两个 `…ExpectedFile`,以及 `testDecimalRound…`(e5) |
| G3 | `-DECIMAL` 分支 | 同上三例(e8 为 decimal(16,2)) |
| G4 | 同步物化视图的报错 | `testSparkSessionRejectsASynchronousMaterializedView` |
| G5 | incremental / auto 的报错 | `testSparkSessionRejectsAnIncrementalRefresh` |
| G6 | 解析失败时的报错 | `testSparkSessionRejectsAQueryTheSparkParserCannotRead` |

本机自测(不编译):

- G1–G6 逐项 off/on,以及全部 off 两次(验证幂等)再 on:fe/be/gensrc 下所有源文件的 sha1 与基线一致，`REVERTED` 无残留。
- 按 cycle.sh 的顺序整体撤改：off A、C、E、F、G,再 on G、F、E、A、C,sha1 一致。
- 每个撤改状态在语法上都能编译:G1 注释掉一行;G2 把调用换成 null;G3 用 `if (false …)`;G4 换成 `continue`;G5、G6 换成 `return`,而 `query` 在 return 之后才使用。
- `cycle.sh` 的 `bash -n` 通过。

## 6. 风险

- **R-a,显式 CAST 改变 `CastOperator.isImplicit`**(G1,影响面比第 7 批 F7 大):
  - `equalsSelf` 比较 `isImplicit`。同一条 Spark 语句内部的公共子表达式、GROUP BY 与 SELECT 的匹配两边一致，不受影响。
  - 受影响的是 **Spark 查询匹配原生会话建的物化视图**:Spark 查询里的这类 CAST 现在是显式的，原生定义里对应的是隐式 CAST。不过本批涉及的形状，Spark 与原生生成的表达式本来就不一样(`spark_add`、`coalesce(CAST)`、`CAST(days_add …)`),第 6 批 `SparkDecimalSumRollupMvTest` 走的是 `SparkNativeDecimalAggregates` 自己的显式 CAST,不受影响。
  - `ExternalTablePredicateExtractor` 下推到 JDBC/MySQL 外表时，会去掉隐式 CAST,并拒绝部分显式 CAST(第 115、183 行)。Spark 方言查 MySQL 外表、谓词里带日期函数时，可能少下推一些。
  - `ExprUtils.reset`(GROUPING SETS/ROLLUP 的重新分析)以前会剥掉这些隐式 CAST、再按原生规则重新分析(这是一个潜在缺陷),现在会保留。
  - 以上由 8.3 的 `SparkTPCDSPlanTest` 和两轮 wide 确认;run5 会再验证一次计划和性能。
- **R-b,存储 SQL 里新出现的 `CAST(... AS <type>)` 必须能被原生解析器读回**:类型名都由 `ScalarType.toString` 生成。会出现的有 DECIMAL32/64/128(p,s)(第 7 批已验证可读回)、DATE、DATETIME、VARCHAR、ARRAY<…>、INT/BIGINT/DOUBLE,都是可解析的拼写。`castTo` 只会转到具体类型，不会出现通配类型。
- **R-c,输出列名**:`SparkOutputNaming` 在解析树上取名，不受影响。它返回 null 时会回落到原生取名;回落路径上的表达式如果带解析期 CAST,现在会打印出 `CAST(…)`。由 `SparkOutputColumnNameTest` 守住。
- **R-d,G2 的溢出边界**:只有精度达到 38 的上限时才可能溢出。溢出时原生显式 CAST 返回 NULL,Spark 的行为是 LEGACY 返回 NULL、ANSI 报错，两者在 ANSI 下不同。
- **R-e,G3 对常量的处理**:常量仍走原生乘法再转回原类型，可以折叠;非常量用 `negative()`,`ExpressionStatisticCalculator` 能识别它的统计(第 566、1105 行)。

## 7. 待决定

- **D1**:e6 `bround`、e23 `ceil(v, 1)`、e24 `floor(v, -1)` 目前都报 `[UNRESOLVED_ROUTINE] … not supported`(f1fix 实测)。`bround` 需要新的 BE 函数(HALF_EVEN),带 scale 的 `ceil/floor` 需要 Spark 的 RoundCeil/RoundFloor。这是新增函数支持，超出 R1(视图类型)的范围，本批不做。**推荐**:登记为 phase2-later 的独立条目;docs/en 的 Unsupported 节是否补写这三个函数，由需求负责人决定。
- **D2**(第 2 版，已解决):需求负责人用两版 Spark 补测了 19 个形状(`b8/spark-expected.md`"补测"一节,4 份输出逐字节相同),test/sql 已按这份文件加上(5.2 节)。我在 f1fix 上用 `cycle.sh query` 直接查了这 19 个形状(不建视图,`time_zone = 'Asia/Shanghai'`,LEGACY 和 ANSI 两种模式结果相同),核对结果如下:
  - x1–x14、x16:类型和值都与文件一致。
  - x17 `round(v)`、x18 `round(v, -1)`:f1fix 上是 decimal(38,0),文件是 decimal(6,0),值一致。这是本批 G2 已修的形状，文件也验证了 G2 对单参数和负 scale 的类型公式。
  - x19 `-(v * w)`:f1fix 上是 decimal(22,2),文件是 decimal(13,2),值一致。本批 G3 已修。
  - x15 `timestamp_seconds(i)`:类型一致(timestamp)。k=1、3 的值一致;k=2(i = -8)在 f1fix 上是 NULL,Spark 是 `1970-01-01 07:59:52`。这是本批新发现的问题，见 D5。
  
  也就是说,x1–x16 这些形状的直接查询在 f1fix 上本来就对(x15 的负数除外)，本批修的是它们存进视图后的类型;直接查询本身就不对的，只有 x17–x19 和 x15 的负数。FE 测试 `MORE` 仍只断言"视图类型等于直接查询类型"。实施者已经开始 8.1/8.2,按协调者的要求本轮没有改 FE 测试;如果要把文件里的 typeof 写进 `SparkViewStoredTypeTest`,可以放到下一轮。
- **D3**:`refresh_mode = 'auto'` 也报错。理由是 auto 可能选到增量刷新，它与 incremental 有同样的原生分析问题;第 7 批的跳过条件也覆盖了所有非 pct 的值。施工说明只写了 incremental。**推荐**:按现在的做法报错;如果要放行 auto,就撤掉 `incrementalMode` 里的 `"auto"`,并改测试。
- **D4**:S7(移位、`concat_ws`、`conv`、`nullif`、`percentile_approx`、`sequence`、`transform`)在视图里的值是否真的不同，我没有逐个实测。G1 修好之后它们都会保留 Spark 的转换，但没有专门的测试。**推荐**:不单独补测，靠 harness 全量回归。
- **D5**(第 2 版新增，新发现的问题):`timestamp_seconds` 的参数为负数时(1970 年以前),StarRocks 返回 NULL,Spark 返回对应的时间。
  - f1fix 实测:`timestamp_seconds(-8)` 在 Asia/Shanghai 下是 NULL,Spark 是 `1970-01-01 07:59:52`。
  - 原因(按代码推断):Spark 方言把它翻译成 `CAST(from_unixtime(i) AS DATETIME)`(`SparkDateTimeFunctions.java:426`),而原生 `from_unixtime` 对负数返回 NULL。docs/en 的已知差异里只写了 1 到 9999 年以外的情况，没有覆盖 1970 年以前。
  - 这与视图存储无关，直接查询也一样。
  - **推荐**:本批不修，登记为 phase2-later。修法有两种：一是换成能处理负秒数的原生函数(比如 `seconds_add('1970-01-01 00:00:00', i)` 再转到会话时区，需要先确认时区语义);二是新增一个 BE 的 Spark 函数。两种都需要先实测 DST 和小数秒的情况。在此之前，在 docs/en 的已知差异里补一句"负数秒为 NULL"。test/sql 里暂时排除了 x15 的 k=2,修复后把过滤去掉。

## 8. 给实施者的清单(第 8 批，构建名 g1fix)

所有命令都在 dev03 上、工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41` 的 `$PLAN` 目录下执行(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`),只用固定入口。`cycle.sh` 本身在 dev03 上运行，不同步。8.1–8.3 只用 hpdev 的单测容器。

### 8.0 同步范围

12 个文件:

- FE 主代码 5 个:`SparkExprs.java`、`SparkFunctionRewriter.java`、`SparkDialectHooks.java`、`SparkMaterializedViews.java`、`ExpressionAnalyzer.java`(只改了注释);
- FE 测试 2 个:`SparkViewStoredTypeTest.java`(新)、`SparkMaterializedViewDialectTest.java`;
- toggle 脚本 5 个：未跟踪的 `toggle-fixes.py`、`-c`、`-e`、`-f`、`-g`。

BE 没有改动。test/sql 和 docs 不同步。发布包里只有 `fe-core-4.1.jar` 会变。

### 8.1 同步

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 12(与 8.0 一致),SYNC OK
```

### 8.2 先红(撤改即失败)

```bash
./cycle/cycle.sh revert "SparkViewStoredTypeTest,SparkMaterializedViewDialectTest"
# 期望：两个类都 RED,随后 REVERT OK(A、C、E、F、G 全部撤)
./cycle/cycle.sh revert "SparkViewStoredTypeTest" G1
# 期望:RED;两个 …ImplicitCasts 失败(消息里有列名，如 "x1 = v % 3 … read with ansi=…"),
#   两个 …ExpectedFile 在 e5 失败;testDecimalRound… 与 testNativeDialect… 通过
./cycle/cycle.sh revert "SparkViewStoredTypeTest" G2
# 期望:RED;testDecimalRound…(decimal(38,1))和两个 …ExpectedFile(e5 的直接查询)失败;两个 …ImplicitCasts 中 x17、x18 的检查仍通过(两边都是 38 位)
./cycle/cycle.sh revert "SparkViewStoredTypeTest" G3
# 期望:RED;testDecimalRound…(-v 为 decimal(16,2))和两个 …ExpectedFile(e8)失败
./cycle/cycle.sh revert "SparkMaterializedViewDialectTest" G4
# 期望:RED;只有 testSparkSessionRejectsASynchronousMaterializedView 失败(没有抛异常)
./cycle/cycle.sh revert "SparkMaterializedViewDialectTest" G5
# 期望:RED;只有 testSparkSessionRejectsAnIncrementalRefresh 失败
./cycle/cycle.sh revert "SparkMaterializedViewDialectTest" G6
# 期望:RED;只有 testSparkSessionRejectsAQueryTheSparkParserCannotRead 失败
```

任何一步的变红情况和期望不符(该红的没红，或者红在别的断言上),就贴出失败消息，然后停下。

### 8.3 绿与回归

```bash
./cycle/cycle.sh fe-ut "SparkViewStoredTypeTest,SparkMaterializedViewDialectTest,SparkPinnedReturnTypeViewTest,SparkTypeofAggregateTest,SparkNativeDecimalAggregateTest,SparkAnsiViewFreezeTest,SparkDateArithmeticTest,SparkCurrentLikeTest,SparkVersionAlignmentTest,SparkTypeCoercionResultTypeTest,SparkTypeCoercionFunctionTest,SparkDecimalSumRollupMvTest,SparkTPCDSPlanTest,SparkDialectHooksGateTest,SparkSemanticsUsageTest,SparkStatementDdlTest,SparkAnsiArithmeticRewriteTest,SparkStatisticsEquivalentsTest,SparkOutputColumnNameTest,SparkFunctionTest" g1-green
# 期望：全部 0 失败;SparkViewStoredTypeTest 6/0,SparkMaterializedViewDialectTest 9/0,SparkTPCDSPlanTest 7/0
./cycle/cycle.sh fe-ut "**/connector/parser/spark/**/*Test,**/sql/analyzer/**/*Test,**/sql/ast/**/*Test,**/sql/parser/**/*Test,**/sql/plan/*Test" g1-wide-a
# 期望:0 失败
./cycle/cycle.sh fe-ut "**/sql/optimizer/rule/transformation/materialization/**/*Test" g1-wide-b
# 期望:0 失败
./cycle/cycle.sh checkstyle
# 期望:0 violations
```

失败时：如果 `SparkTPCDSPlanTest` 或 wide 里断言计划文本、视图定义文本的用例失败，先看是不是多了 `CAST(`,或者是隐式/显式 CAST 不再相等(风险 R-a、R-b)。贴出两边的文本，然后停下。

本批没有 BE 改动，不跑 be-ut。

### 8.4 构建与部署

```bash
./cycle/cycle.sh build g1fix
# 期望：打印三个 sha 前缀;fe-core-4.1.jar 变了,starrocks_be 和 fe-grammar-spark-4.1.jar 与 f1fix 相同
# 写"待部署确认 g1fix",需求负责人回复"同意部署 g1fix"之后:
./cycle/cycle.sh deploy g1fix
./cycle/cycle.sh status        # 集群上的 fe-core sha 与 stage 一致,FE 的启动时间晚于制品
```

### 8.5 test/sql

`test_spark_b8_closure` 在第 2 版加了补测段(5.2 节)。跑之前确认 dev03 上的 T/R 是最新的(在 dev03 本机跑，不经过 sync)。

```bash
./cycle/cycle.sh sql sql/test_spark_b8_closure
# 期望:Ran 1,OK
./cycle/cycle.sh sql sql/test_spark_b7_fixes
./cycle/cycle.sh sql sql/test_spark_decimal_sum_avg
./cycle/cycle.sh sql sql/test_spark_ansi_view_freeze
# 期望：都是 Ran 1,OK
```

如果失败，附上 `cycle-<用例>.log` 里的差异块，然后停下。常见情况:

- e5 显示 decimal(38,1),或 e8 显示 decimal(16,2):G2/G3 没有生效;
- R2 段的报错消息不匹配(先确认会话里 `enable_dialect_downgrade` 是开着的);
- `mv_b8` 建不出来。

### 8.6 harness 与之后

```bash
/usr/local/devstack/hpdev-scripts/hpd.sh harness
#   期望：四组全量，与第 7 批的基线相比，新增的不一致为 0
```

接下来的 run5、方案 A、拆分提交按 `batch8-closure.md` 第 3 节，以及需求负责人提供的 `tpcds/` 固定入口执行，本清单不展开。建议的拆分(不 push)如下:

1. `[BugFix] Keep the Spark types of the dialect casts, round and unary minus in a stored definition`:G1–G3,包括 `SparkExprs`、`SparkFunctionRewriter`、`SparkDialectHooks`、`ExpressionAnalyzer` 的注释，以及 `SparkViewStoredTypeTest`;
2. `[BugFix] Reject the materialized view forms that a Spark session cannot analyze in the Spark dialect`:G4–G6,包括 `SparkMaterializedViews` 和 `SparkMaterializedViewDialectTest`;
3. `[UT] Add test_spark_b8_closure`;
4. `[Doc] Document the Spark materialized view errors, SHOW CREATE and the stored result types`:docs/en;
5. 审计材料(`toggle-fixes-g.py`、`cycle.sh`、本报告)由需求负责人决定怎么处理。

## 9. 第 3 版:g1-green 的 e16 失败(DECIMAL32 与 DECIMAL64)

### 9.1 现象与根因

- **现象**:`SparkViewStoredTypeTest` 的两个 `…ExpectedFile` 用例在 e16 `case when k = 1 then v else w end` 上失败。直接查询的类型是 DECIMAL64(7,2),视图读回的是 DECIMAL32(7,2);typeof 都是 decimal(7,2),与 Spark 一致。
- **根因**(代码证据):
  - Spark 的 CASE 类型规则(`SparkExpressionAnalysis.analyzeCaseWhenResult`)对 v 和 w 求出公共类型 decimal(7,2)。`SparkTypeCoercion.widerCommon` 生成的是最窄的存储宽度 DECIMAL32(7,2),于是把两个分支都显式 CAST 成 DECIMAL32(7,2),替换为新的子节点。
  - 原生 `ExpressionAnalyzer.visitCaseWhenExpr` 在调用这个钩子之前，已经把 ELSE 子节点存进了局部变量 `elseExpr`(第 1645–1647 行)。钩子之后它求返回类型时用的仍是这个局部变量(`thenTypes.add(elseExpr.getType())`,约第 1686 行),也就是 CAST 之前的 w,类型 DECIMAL32(5,0)。
  - 所以直接查询的类型是原生 `getCompatibleTypeForCaseWhen(DECIMAL32(7,2), DECIMAL32(5,0))` 的结果，即 DECIMAL64(7,2)。存储定义里两个分支都是 `CAST(… AS DECIMAL32(7,2))`,重新分析得到 DECIMAL32(7,2)。
- **与本批无关**:这两个 CAST 来自 `SparkTypeCoercion.castTo`,f1fix 之前就是显式的,G1 没有改变它们。只是本批新测试第一次逐列比较了视图类型和直接查询类型，才暴露出来。

### 9.2 选 (a):断言只比较 Spark 类型

**改法**:`SparkViewStoredTypeTest.assertViewKeepsTheTypes` 改为用新增的 `sparkType(Type)` 比较。DECIMAL 只比较 precision 和 scale,其余类型比较 `toSql()`。在辅助方法的注释里写明了上面的根因。主代码没有改。sha1 前 12 位 `5dff922f51dd`。

**不选 (b) 的理由**:要让两边一致，有两种做法:

- 改原生 `visitCaseWhenExpr`,在钩子之后重新读取 ELSE 子节点。这样直接查询会变成 DECIMAL32,而不是 DECIMAL64;
- 让 `widerCommon` 不再选最窄的存储宽度。

两种都会改变 Spark 方言里**所有** CASE、IF、COALESCE 的结果存储宽度。TPC-DS 里 CASE 很多，计划、聚合类型和物化视图的类型匹配都会跟着变。而 Spark 能看到的类型(precision 和 scale)本来就相同，代价与收益不成比例。

**存储宽度不同的影响**(同一个 p 和 s 下，DECIMAL32/64/128 只是存储宽度不同):

- **值**:不受影响。两种宽度之间的转换是无损的，范围、舍入都由 p 和 s 决定。直接查询里 CASE 是 DECIMAL64,分支是 DECIMAL32,计划期的 ImplicitCastRule 会补上转换;以前就是这样。
- **性能**:可以忽略。视图读回时 CASE 少了这一次加宽，还更窄一点。
- **视图列类型**:`DESC` 和 typeof 都显示 decimal(7,2);视图的 schema 来自重新分析，内部宽度是 DECIMAL32。
- **物化视图列类型**:列类型在 CREATE 时按直接分析的结果确定，是 DECIMAL64(7,2)。刷新时分析存储定义，得到 DECIMAL32(7,2),写入时无损加宽。从 Spark 会话发起的查询改写面对的是 DECIMAL64 列，与直接查询一致。
- 在 UNION 和 JOIN 里与其他列求公共类型时，按 p 和 s 处理，结果不受影响。

### 9.3 待决定(追加)

- **D6**:根因是原生 `visitCaseWhenExpr` 在调用 Spark 钩子之后，仍用 CAST 之前的 ELSE 类型求返回类型。在本例里只影响存储宽度。理论上还有一种情况：如果 Spark 的 CASE 把 ELSE 转成了不同的类型族(例如 ANSI 下字符串转数字),直接查询的返回类型会按原来的 ELSE 类型求，可能和 Spark 不同。
  - f1fix 实测：`case when k = 1 then 1 else '2' end` 在 LEGACY 和 ANSI 下都是 string,Spark 的公共类型在这里本来就是 STRING,所以没有触发;我没有找到会触发的实例。
  - **推荐**:本批不改原生文件，登记为 phase2-later。以后如果要修，在钩子之后加一行 `elseExpr = node.getChild(end)`(原生方言不会进入这个分支，所以不影响原生行为),同时用 Spark 实测确认 CASE、IF、COALESCE 的类型族。

### 9.4 清单要重做的步骤

| 步骤 | 是否重做 | 说明 |
|---|---|---|
| 8.1 同步 | 重做 | 只有 `SparkViewStoredTypeTest.java` 变了 |
| 8.2 先红 | 只重做 G1 | `./cycle/cycle.sh revert "SparkViewStoredTypeTest" G1`。期望 RED:两个 `…ImplicitCasts` 失败(例如 x1 读回 double),两个 `…ExpectedFile` 在 e5 失败(decimal(38,1) 与 decimal(7,1))。G2、G3 在同一个类里，但它们变红的位置是直接查询的 typeof 断言，这次没有改，已跑过的结果仍然有效;没跑过的照原清单跑 |
| 8.3 绿 | 部分重做 | `./cycle/cycle.sh fe-ut "SparkViewStoredTypeTest" g1-green2`,期望 6/0;再跑 `./cycle/cycle.sh checkstyle`。其余 19 个类、wide-a、wide-b 不受影响，不用重跑 |
| 8.4 以后 | 照原清单 | 发布包只含主代码，测试文件不进发布包;如果 g1fix 还没构建，照常构建 |
