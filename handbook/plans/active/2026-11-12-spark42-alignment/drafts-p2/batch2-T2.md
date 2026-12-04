# 二期第 2 批:T2(Spark 类型推导)

需求负责人 2026-11-13 按 HEAD `9fa16a27d59` 核对(第 1 批整改的 fixup 只动 import,不影响下面的行号)。`$PLAN = handbook/plans/active/2026-11-12-spark42-alignment/`。

期望值都是实测原文，在 `$PLAN/research/evidence-p2/`:
- `t2.sql` 共 24 条，在 Spark 3.5.2、4.2.0 上各跑了 `ansi=false/true`,结果是 `out-t2-{35,42}-{false,true}.txt`。**3.5 与 4.2 在两种 ANSI 设置下结果都相同。**
- SR 现状:`out-t2-sr42-{false,true}.txt`。
- 第 1 批的 `ansi_coercion` 探针(74 条)和 allowlist 里的 `phase2-T2:` 条目(40 行)。

Spark 规则的源码在 `/home/app/workspaces/spark`(有 tag `v4.2.0`),用 `git show v4.2.0:<path>` 读。

## 1. 范围

**做**:Spark 方言表达式按 Spark 的 `TypeCoercion`(关 ANSI)或 `AnsiTypeCoercion`(开 ANSI)决定操作数的公共类型，插入会被写进视图 SQL 的显式转换。覆盖:
- 二元算术;
- 比较;
- `IN`;
- `AND`、`OR` 的操作数;
- `CASE`、`IF`、`COALESCE`、`NVL`/`IFNULL`、`NVL2`、`NULLIF`;
- `array`、`map`、`named_struct`/`struct` 构造;
- `greatest`、`least`;
- `concat`;
- `date_add`、`date_sub` 的字符串参数;
- BOOLEAN 等值;
- `div`、`%` 的结果类型;
- 整数字面量的类型。

**不做**(会归到别的批或登记):
- **报错**:ANSI 下非法字符串转数字等应当报错，本批只做到类型正确、选对 cast 函数。转 BIGINT、INT 已有 `_ansi` 版，会照常报错，但报错文本不在本批统一。转 DOUBLE、DECIMAL、DATE、BOOLEAN 等的报错变体在第 3 批。
- **整数宽度**:Spark 里 `int + int` 结果是 `int`(溢出回绕),SR 会扩宽成 `bigint`。改这一点需要第 3 批的 `spark_add` 等函数。本批不改，差异登记为 `phase2-T3:`。
- **DECIMAL 结果精度**:例如 `1.5*2.25`,Spark 是 `decimal(6,3)`,SR 是 `decimal(5,3)`;`1.5/2` 是 `decimal(7,6)` 对比 `decimal(38,7)`。这是 Spark `DecimalPrecision` 的规则，规格没有列入二期。本批不改，差异改登记为 `phase2-later: decimal precision`,二期结束时交人决定。
- 函数参数的隐式转换只做上面列出的几个函数，其余按规格 §6 不做。

## 2. 前置事实(researcher 已核对，行号是 HEAD 的)

- `Expr` 在 **fe-parser**(`fe/fe-parser/.../sql/ast/expression/Expr.java:36`),它不能依赖 fe-core 的 `SparkSemantics`;而 `SparkSemantics` 自己又依赖 fe-core 的 `SessionVariable`、`SemanticException`。
- 快照现在有两套机制:
  - `FunctionCallExpr`(fe-core)上的 `sparkSemantics` 字段，在第 74、85–95、208、230 行;
  - `ArithmeticExpr`(fe-parser)上的 `private Object dialectContext`,在第 55–59、97–102 行，由 `SparkExprBuilder.java:398–416` 的 `sparkArithmetic` 在第 409 行设置。
- 设置快照的地方**没有统一出口**,散在 9 处:`SparkExprBuilder` 第 874、884、1031 行;`SparkFunctionCallTranslator` 第 59、75 行;`SparkExprs` 第 71、77、85 行;`Spark2SRFunctionCallTransformer` 第 97、136 行;`SparkFunctionRewriter` 第 422 行。`SparkAstBuilder.visit`(第 145–151 行)只负责分发。
- `ExpressionAnalyzer` 各方法的行号:
  - `visitCompoundPredicate` 833、`visitBinaryPredicate` 868、`visitArithmeticExpr` 889、`visitInPredicate` 924、`visitCastExpr` 1118、`visitFunctionCall` 1139、`visitCaseWhenExpr` 1704。
  - Spark 改写入口在 1226–1228 行;算术改写在 460 行。
- 隐式 CAST 打印时会被省略:`AST2StringVisitor.visitCastExpr` 第 1309–1318 行，条件是 `isImplicit()` 为 true。`CastExpr(Type, Expr)` 构造出来的是隐式的(第 45 行),`CastExpr(TypeDef, Expr)` 是显式的(第 68 行);也可以用 `setImplicit(false)`(第 96 行)改成显式。
- 已有的转换函数(`functions.py` 第 1600–1613 行):
  - `spark_string_to_int`、`spark_string_to_bigint` 有宽松版和 `_ansi` 版;
  - `spark_string_to_tinyint_ansi`、`spark_string_to_smallint_ansi` 只有 `_ansi` 版，宽松版用 `spark_string_to_int` 加外层 CAST;
  - **没有** `spark_string_to_double/float/decimal/date/timestamp/boolean`。
- 现状为什么错:
  - **算术**:`getNumResultType`(第 2358–2370 行)把 VARCHAR 一律当 DOUBLE。
  - **等值比较**:`TypeManager.getCompatibleTypeForBinary`(第 270 行)和 `getEquivalenceBaseType`(第 336–353 行)对"字符串与数字"按字符串比较。
  - **nvl、coalesce、if、array**:最终都走 `TypeManager.getAssignmentCompatibleType`(第 642 行),从第 668 行起只要有一边是字符串就取 VARCHAR。
  - **整数字面量**:`IntLiteral.init`(fe-parser 第 148–158 行)按值域选类型，所以 `1` 是 TINYINT;`SparkExprBuilder.integer`(第 1383–1392 行)直接用它。
- 守则测试 `SparkSemanticsUsageTest` 第 52–60、124–135 行：分析期的类不得调用 `SparkSemantics.current(`,只能从节点上取快照。新增的分析期类要加进 `ANALYSIS_TIME` 名单。
- Spark 规则所在的源码(v4.2.0,目录 `sql/catalyst/src/main/scala/org/apache/spark/sql/catalyst/analysis/`):
  - `TypeCoercion.scala`:`findTightestCommonType` 从第 76 行起，`stringPromotion` 112–119,`findCommonTypeForBinaryComparison` 138–166,`findWiderTypeForTwo` 168–173,`findWiderCommonType` 175–186,`implicitCast` 188 起，`PromoteStrings` 336,`BooleanEquality` 348。
  - `AnsiTypeCoercion.scala`:`findTightestCommonType` 101 起，`findWiderTypeForTwo` 143–148,`findWiderCommonType` 150–156(直接左折叠),`implicitCast` 158 起，`PromoteStrings` 222。
  - `AnsiStringPromotionTypeCoercion.scala`:`apply` 56–88,`findWiderTypeForString` 92–108。
  - `TypeCoercionHelper.scala`:`findTypeForComplex` 137,`findWiderTypeForDecimal` 186,`findWiderTypeWithoutStringPromotion` 205–221,`InTypeCoercion` 261,`ConcatTypeCoercion` 426,`CaseWhenTypeCoercion` 498,`IfTypeCoercion` 521,`ImplicitTypeCoercion` 544,`DateTimeOperationsTypeCoercion` 684。
  - `StringPromotionTypeCoercion.scala` 48–52;`BooleanEqualityTypeCoercion.scala` 从第 41 行起。

## 3. 做法

### 3.1 快照挂到 Expr 上(需求负责人定的取舍，可推翻)

规格 §4 给了两个选项："把 `SparkSemantics` 移到 fe-parser"或者"定义接口"。这里选第三种，也是最小的改法：把 `ArithmeticExpr` 已有的不透明字段**上移到 `Expr`**。
- 在 `Expr` 上加 `private Object dialectContext`,带 getter/setter;`Expr(Expr other)` 拷贝构造要带上这个字段;`ArithmeticExpr` 自己的那份字段删掉，改用基类的。
- `FunctionCallExpr` 的 `sparkSemantics` 字段改成读写基类的 `dialectContext`。`isSparkDialect`、`getSparkSemantics`、`setSparkSemantics` 这几个方法签名不变，调用方不用改。
- 在 fe-core 加静态方法 `SparkSemantics.of(Expr e)`:当 `dialectContext` 是 `SparkSemantics` 时返回它，否则返回 null。以后都通过它取快照。
- **统一设置**:在 `SparkAstBuilder.visit` 分发之后，如果返回的是 `Expr`,且 `dialectContext` 还是 null,就设成 `SparkSemantics.current()`。这是解析期，守则允许调用 `current()`。原来那 9 处显式设置保留，因为分析期改写新建的节点不经过 `visit`。
- `equals` 和 `hashCode` 不比较这个字段，和 `FunctionCallExpr` 现在的做法一样。

如果你认为抽接口更好，写进进度的"需要决定"再改。

### 3.2 新建 `connector/parser/spark/SparkTypeCoercion.java`

```java
static Optional<Type> wider(Type a, Type b, boolean ansi);            // findWiderTypeForTwo
static Optional<Type> widerCommon(List<Type> ts, boolean ansi);       // findWiderCommonType;非 ANSI 先按是否含字符串分区再折叠
static Optional<Type> widerWithoutStringPromotion(List<Type> ts);     // greatest/least 用
static Optional<Type> comparison(Type a, Type b, boolean ansi);       // findCommonTypeForBinaryComparison / ANSI 的 BinaryOperator 分支
static Expr castTo(Expr e, Type target, boolean ansi);                // 生成可打印的转换,见 3.3
```

- 每个分支在注释里标出对应的 Spark 源码行号。规则按源码逐条实现，期望值以实测为准。源码和实测对不上时，以实测为准，并把这一处写进汇报。
- Spark 类型对应到 SR:`IntegerType` 对应 INT,`LongType` 对应 BIGINT,`StringType` 对应 VARCHAR(`ScalarType.createDefaultCatalogString` 一类的默认长度),`DecimalType` 对应 DECIMAL128/DECIMALV3(p,s),`TimestampType` 对应 DATETIME。
- Spark 里 `DecimalType.forType(IntegerType)` 是 `decimal(10,0)`,`LongType` 是 `decimal(20,0)`,`ByteType` 是 `decimal(3,0)`,`ShortType` 是 `decimal(5,0)`。实测 `case when … then 1 else 1.5 end` 的结果是 `decimal(11,1)`,就由此而来。
- 把 `SparkTypeCoercion.java` 加进 `SparkSemanticsUsageTest.ANALYSIS_TIME`;它只接收 `ansi` 参数，不读会话。

### 3.3 `castTo` 的形状(视图 SQL 里要能看到这个转换)

| 源 → 目标 | 生成的表达式 |
|---|---|
| 与目标相同 | 原样返回 |
| 字符串 → INT/BIGINT | `spark_string_to_int/bigint(e)`;ANSI 用 `_ansi` 版 |
| 字符串 → TINYINT/SMALLINT | 非 ANSI:`CAST(spark_string_to_int(e) AS <t>)`,显式 CAST;ANSI:`spark_string_to_<t>_ansi(e)` |
| 字符串 → DOUBLE/FLOAT/DECIMAL/DATE/DATETIME/BOOLEAN | 本批用显式 `CastExpr`(`setImplicit(false)`)。第 3 批会换成 `spark_string_to_<t>(e, eval_mode)` |
| 其他 | 显式 `CastExpr`,`setImplicit(false)` |

新建出来的节点要设 `dialectContext`,值取原节点的快照。

### 3.4 接入 `ExpressionAnalyzer`

在下列方法开头加 Spark 分支，条件是 `SparkSemantics.of(node) != null`:
- 算术(889);
- 比较(868);
- `IN`(924);
- `CASE`(1704);
- `AND`/`OR`(833),操作数转 BOOLEAN;
- 函数(在 1226 的 Spark 改写之前):`coalesce`、`nvl`/`ifnull`、`nvl2`、`nullif`、`if`、`greatest`、`least`、`array`、`map`、`named_struct`/`struct`、`concat`、`date_add`/`date_sub`。

分支的做法：先分析子节点，算出目标类型，对每个子节点调用 `castTo` 并 `setChild`,再交回原有逻辑。这时类型已经一致，原有逻辑不会再插隐式转换。

**注意**:
- `nvl` 现在会被改名为 `ifnull`(`SparkMathAggFunctions.java:73`),`if` 已经在 `SparkFunctionRewriter` 里被改写(第 154 行)。判断要放在改名或改写之前，或者在改写后的节点上做，两种都可以，但每个函数只处理一次。
- 找不到公共类型时，报和 Spark 同类的错:
  - `[DATATYPE_MISMATCH.DATA_DIFF_TYPES]`:greatest、least、array、coalesce 等;
  - `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]`:比较和算术。
  实测的例子:`greatest(1, '2')` 在两版、两种 ANSI 设置下都报 `DATA_DIFF_TYPES`。

### 3.5 BOOLEAN 等值

非 ANSI 按 `BooleanEqualityTypeCoercion`:
- `true = 1` 为 true,`true = 0` 为 false;
- `true = 2`、`true = 1.5` 为 false;
- 字面量 1、0 之外的数值都按 Spark 源码处理。

ANSI 下 `true = 1`、`true = 1.5` 报 `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]`。

`true = 'true'` 在两种设置下都是 true;SR 现在得到 NULL,也要修。

### 3.6 整数字面量(需求负责人定的取舍，可推翻)

Spark 方言的整数字面量按 Spark 规则定类型:
- 在 INT 范围内是 INT;
- 超出 INT、在 BIGINT 范围内是 BIGINT;
- 再大是 DECIMAL(n,0);
- `L`、`S`、`Y` 后缀照旧。

在 `SparkExprBuilder.integer`(1383–1392)里生成类型明确的字面量，比如 `new IntLiteral(v, IntegerType.INT)` 这一类构造;具体用哪个 API,以 fe-parser 里实际有的为准。

这一改会影响很多 `typeof` 的结果，以及 DECIMAL 公共类型的精度，这正是本批要的效果。代价是现有测试里断言 `tinyint` 的地方都要改，第 1 批标了 `phase2-T2` 注释的那些断言要翻过来。要特别回归分区裁剪和常量折叠(`dt = 20260101` 这类写法),用 `EXPLAIN` 证明裁剪结果不变。

### 3.7 其他结果类型(实测值都在 `t2.sql`)

- `div` 结果一律 BIGINT(`1 div 2` 是 `bigint`)。
- `%`:`5 % 2` 是 `int`(字面量是 INT 之后自然满足);`'5' % 2` 关 ANSI 是 `double`,开 ANSI 是 `bigint`。
- 一元负、`abs` 作用在字符串上，两种设置下都是 `double`:`-'1'`、`abs('-1')`。
- `date_add('2026-01-01', '1')` 两种设置下都是 `date` `2026-01-02`;SR 现在报错。
- `date'2026-01-01' + '1'` 两种设置下都报 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`,保持报错即可。

## 4. 测试(先红后绿)

- `SparkTypeCoercionTest`:规则表测试。每条用例的期望取自 `out-t2-*.txt` 和 `research/ansi-probe/cmp-an.txt` 中 42f、42t 两列的 typeof;源码里有例子的规则再补一条。非 ANSI 和 ANSI 两套都要测。
- SQL 级 FE 测试：分析后的类型，以及显式转换已经固化，用 `EXPLAIN` 或打印出的 SQL 来证明。
- 视图测试：在 ANSI 会话里 `create view v as select nvl('1',1) c`,然后到关 ANSI 的会话查 `typeof(c)`,仍是 `bigint`;`SHOW CREATE VIEW` 里能看到转换。反过来也测一遍：在关 ANSI 的会话建视图，到 ANSI 会话查，仍是 `string`。
- 默认方言回归:`sql_dialect='StarRocks'` 下所有行为不变，挑 `'1'+1`、`nvl('1',1)`、`typeof(1)` 断言原值。
- `SparkSemanticsUsageTest` 通过。

## 5. 门禁与验收

1. FE:`com.starrocks.connector.parser.spark.*` 全量通过，**构建不带 `-Dcheckstyle.skip`**,并贴出 checkstyle 通过的输出。另外跑一次 `com.starrocks.sql.analyzer.*`、`com.starrocks.sql.plan.*` 中与类型推导相关的回归，至少覆盖 `ExpressionAnalyzer`、`TypeManager` 的测试类，证明默认方言没有受影响。
2. 部署 FE 前在进度里写"待部署确认",等 notes 里的回复。
3. **harness `ansi=false`**:3.5 和 4.2 全量 PASS。
   - `phase2-T2:` 条目应当因过期而全部删掉。
   - 删不掉的，按原因改标成 `phase2-T3:`(整数宽度、报错)或 `phase2-later: decimal precision`,每条写明原因。
   - 因整数字面量改成 INT 而新冒出来的差异，逐条看：属于整数宽度的登记为 `phase2-T3:`,其他的停下回报。
4. **harness `ansi=true`**:不是门禁，但要比第 1 批的基线少：3.5 LEGACY 161、CORRECTED 328;4.2 LEGACY 167、CORRECTED 333。`ansi_coercion` 里只看类型、不涉及报错的探针要全部 PASS。汇报里按组给出新的失败数，并列出剩下的 `ansi_coercion` 失败是哪一类(T3、T4 还是 later)。
5. 提交：追加 `[Feature] Align the Spark dialect type coercion to Spark (non-ANSI and ANSI)`,单测随功能放在同一个提交里;探针和 allowlist 的改动另起一个 `[Tool]` 提交。不 push,前面的提交不改写。

## 6. 完成汇报

- HEAD 与新增提交;每项先红后绿的输出。
- §3.1、§3.6 两个取舍有没有照做，有偏离的说明原因。
- FE 与回归测试结果;checkstyle 输出。
- 四组 harness 的结果和失败数，与基线对比。
- allowlist 的变化：删掉多少条，改标多少条，新增多少条，按前缀分别计数。
- 源码与实测不一致的地方;范围外发现的缺陷;未决问题。
