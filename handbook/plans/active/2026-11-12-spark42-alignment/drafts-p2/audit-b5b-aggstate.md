# 第 5b 批审计:AggStateCombinatorTest 的 6 个 IllegalStateException

审计代理 2026-11-18 在工作树 `port41`(分支 `feature/spark-sql-dialect-4.1`,HEAD `86116f0b415`,带 5b 未提交改动)上改。只动了 FE 的 3 个主代码文件和 1 个新测试文件;没有提交、没有部署;5b 的其他未提交改动没有碰。

## 1. 根因

- **触发的函数**:只有 `spark_collect_list` 和 `spark_collect_set` 会抛 IllegalStateException。它们注册在 `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkAggregateBuiltins.java:64-69`,签名是 `(ANY_ELEMENT) -> ANY_ARRAY`,中间类型是 `ANY_STRUCT`。
- **注册路径**:`FunctionSet.java:1403` 的 `SparkAggregateBuiltins.register(this::addBuiltin)` 选中的是 `addBuiltin(AggregateFunction)`(`FunctionSet.java:1334`)。只要 `AggStateUtils.isSupportedAggStateFunction` 返回 true(`AggStateUtils.java:79`;改动前 5 个 spark_ 聚合都返回 true),就会注册 `_state/_state_union/_state_merge/_union/_merge/_combine/_if` 共 7 个组合子。5 个聚合一共注册了 35 个组合子(红输出里有完整清单)。
- **失败点**:`spark_collect_list_state` 的返回类型是中间类型 `ANY_STRUCT`(`StateFunctionCombinator.java:53`),参数是 `ANY_ELEMENT`。多态解析只会把 `ANY_ARRAY`/`ANY_ELEMENT` 推导成具体类型，推不出 `ANY_STRUCT`,于是落到 `PolymorphicFunctionAnalyzer.java:497` 的 `Preconditions.checkState(fn instanceof TableFunction || !retType.isPseudoType())`。原生的 `array_agg` 能通过，是因为 `PolymorphicFunctionAnalyzer.java:314` 给 `array_agg_state` 单独登记了推导函数;spark_ 的两个聚合没有。`_union` 和 `_combine` 也是同样的原因。
- **6 个用例为什么都失败**:它们都遍历全部内建聚合，对每个"支持 agg_state"的函数先查 `xxx_state`(`AggStateCombinatorTest.java:154`)或 `xxx_combine`(`:1261`),遇到 spark_collect_list/set 就抛异常。
- **逐个探测的结果**(临时探针，已删除，见 §3.1):`spark_avg`、`spark_sum`、`spark_percentile_approx` 的 `_state`/`_combine` 能解析成 VARBINARY,不抛异常;但它们同样是 Spark 改写专用的内部函数，不应当暴露 agg_state。
- **引入时间**:不是 5b 引入的。从 `5ca7f793718 [Feature] Implement native Spark collect_list and collect_set aggregates` 起就有;`2507953ccfb`(5a 搬迁)原样保留了这个行为，类注释里写的"combinators are registered as before"就是这个意思。
- **对原生方言的影响**(红输出已证实):原生会话执行 `select spark_collect_list_state(v1) from t0` 时，分析阶段抛 IllegalStateException;`CREATE TABLE ... (s spark_collect_list(bigint))` 这样的 agg_state 列可以建成功。

## 2. 改法

原则:Spark 自己的代码定义名单，原生代码复用现成的 `FunctionSet.UNSUPPORTED_AGG_STATE_FUNCTIONS` 机制。这样 `isSupportedAggStateFunction` 返回 false,注册时不再生成组合子;AstBuilder 建 agg_state 列时的名单检查(`AstBuilder.java:9713`)也随之生效。

| 文件 | 改动 |
|---|---|
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkFunctionNames.java` | 新增 `AGGREGATES_WITHOUT_AGG_STATE`,含 `SPARK_COLLECT_LIST/SET`、`SPARK_AVG`、`SPARK_SUM`、`SPARK_PERCENTILE_APPROX`,附注释(+8 行) |
| `fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java` | `UNSUPPORTED_AGG_STATE_FUNCTIONS` 的 builder 末尾加一行注释和 `.addAll(SparkFunctionNames.AGGREGATES_WITHOUT_AGG_STATE)`(原生文件 +2 行，import 已经有了) |
| `fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/SparkAggregateBuiltins.java` | 只改类注释:不再写"注册组合子",改为说明新注册的聚合必须列进上面的名单 |
| `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/function/SparkAggregateNoAggStateTest.java` | 新测试，5 条用例，见 §3 |

```diff
--- a/fe/fe-core/src/main/java/com/starrocks/catalog/FunctionSet.java
@@ -1041,6 +1041,8 @@
                     .add(MAP_AGG)
                     .add(SUM_MAP)
+                    // internal aggregates of the Spark dialect rewriting
+                    .addAll(SparkFunctionNames.AGGREGATES_WITHOUT_AGG_STATE)
                     .build();
```

另一种只改 Spark 文件的写法也考虑过：把 `register` 的参数改成 `Consumer<Function>`,让 `this::addBuiltin` 改选 `addBuiltin(Function)`。没有采用，原因有两个:(1)方法引用选哪个重载是隐式的，读 FunctionSet 的人看不出来;(2)`isSupportedAggStateFunction` 仍然返回 true,`AggStateCombinatorTest` 去查 `spark_collect_list_state` 会拿到 null,`assertNotNull` 仍然失败，agg_state 列也照样能建。

**依赖检查**:`rg "spark_[a-z_]*_(state|merge|union|combine|if)\b" fe/ be/src test/sql` 只命中 BE 的 `spark_percentile_serialize_state`(C++ 函数名，与此无关)。5b 和其他 Spark 代码都不依赖这些组合子。`AggStateUtils` 现场构造组合子的路径(MV 改写、`AggStateRewriteEquivalent`)只处理名字带后缀、且用户显式写出的函数，spark_ 聚合不会进入这些路径。

## 3. 测试

本机没有 thrift 和 `python`,原命令跑不起来。本次实跑用的是只在本机生效的替身，仓库内容没有改：
- `$PATH` 里放了一个假的 `thrift` 脚本：它把 `sr-worktrees/align-adapter/fe/fe-core/target/generated-sources/thrift` 的生成代码拷到 `-out` 目录。`gensrc/thrift` 和本分支只差 `Exprs.thrift` 的 field 61 `spark_array_access`,所以在拷来的 `TExprNode.java` 里手工补了这个字段和 `setSpark_array_access`(**只有 setter,不参与序列化**)。
- `python` 指向 `python3`。

替身只影响本机的测试制品，不能用来打包。跑完我已删除 `fe/fe-core/target`。另外,fe-core 的 `auto-clean` 绑在 initialize 阶段(`fe-core/pom.xml:1362`),我第一次跑 mvn 时它清掉了工作树里原有的 `fe/fe-core/target`(包括旧的 surefire-reports)。这是 mvn 的正常行为，只涉及本机构建产物。

### 3.1 红

修复前(只加了名单常量，没有接入 FunctionSet),`-Dtest=AggStateCombinatorTest`:

```
[ERROR] Tests run: 23, Failures: 0, Errors: 6, Skipped: 1, Time elapsed: 12.82 s <<< FAILURE! -- in com.starrocks.catalog.combinator.AggStateCombinatorTest
[ERROR]   AggStateCombinatorTest.testFunctionAnalyzeCombineCombinator:1277->getAggStateCombineFunc:1261 » IllegalState
[ERROR]   AggStateCombinatorTest.testFunctionAnalyzeStateMergeCombinator:1329->getAggStateFunc:154 » IllegalState
[ERROR]   AggStateCombinatorTest.testFunctionAnalyzeStateUnionCombinator:1296->getAggStateFunc:154 » IllegalState
[ERROR]   AggStateCombinatorTest.testFunctionAnalyzerMergeCombinator:439->getAggStateFunc:154 » IllegalState
[ERROR]   AggStateCombinatorTest.testFunctionAnalyzerStateCombinator:388->getAggStateFunc:154 » IllegalState
[ERROR]   AggStateCombinatorTest.testFunctionAnalyzerUnionCombinator:406->getAggStateFunc:154 » IllegalState
java.lang.IllegalStateException
	at com.google.common.base.Preconditions.checkState(Preconditions.java:519)
	at com.starrocks.sql.analyzer.PolymorphicFunctionAnalyzer.generatePolymorphicFunction(PolymorphicFunctionAnalyzer.java:497)
	at com.starrocks.catalog.FunctionSet.matchPolymorphicFunction(FunctionSet.java:1248)
```

临时探针(已删除)对每个 spark_ 重载解析 6 种组合子，摘录如下:

```
PROBE spark_collect_list([PseudoType.AnyType]) ret=PseudoType.AnyArrayType inter=PseudoType.AnyStructType _state -> IllegalStateException null
PROBE spark_collect_list([PseudoType.AnyType]) ret=PseudoType.AnyArrayType inter=PseudoType.AnyStructType _union -> IllegalStateException null
PROBE spark_collect_list([PseudoType.AnyType]) ret=PseudoType.AnyArrayType inter=PseudoType.AnyStructType _combine -> IllegalStateException null
PROBE spark_collect_set([PseudoType.AnyType]) ... _state / _union / _combine -> IllegalStateException null
PROBE spark_percentile_approx([PseudoType.AnyType, DOUBLE]) ret=PseudoType.AnyType inter=VARBINARY _state -> ok ret=VARBINARY
PROBE spark_sum([BIGINT, TINYINT]) ret=BIGINT inter=VARBINARY _state -> ok ret=VARBINARY
PROBE spark_avg([DECIMAL32, TINYINT]) ret=DECIMAL128 inter=VARBINARY _combine -> ok ret=VARBINARY
```

新测试的"撤改即失败"证明：从 FunctionSet 删掉那 2 行，其余不变，`-Dtest=SparkAggregateNoAggStateTest`:

```
[ERROR] Tests run: 5, Failures: 4, Errors: 0, Skipped: 0, Time elapsed: 5.083 s <<< FAILURE! -- in com.starrocks.connector.parser.spark.function.SparkAggregateNoAggStateTest
[ERROR]   SparkAggregateNoAggStateTest.testAggStateColumnOfASparkAggregateIsRejected:130 spark_collect_list(bigint) ==> Expected java.lang.Exception to be thrown, but nothing was thrown.
[ERROR]   SparkAggregateNoAggStateTest.testNativeCallOfACombinatorIsAPlainAnalysisError:115->assertNoMatchingFunction:107 select spark_collect_list_state(v1) from t0 -> java.lang.IllegalStateException ==> Unexpected type ==> expected: <com.starrocks.sql.analyzer.SemanticException> but was: <java.lang.IllegalStateException>
[ERROR]   SparkAggregateNoAggStateTest.testNoCombinatorIsRegistered:102 agg_state combinators of Spark aggregates: [spark_collect_list_state, spark_collect_list_state_union, spark_collect_list_state_merge, spark_collect_list_union, spark_collect_list_merge, spark_collect_list_if, spark_collect_list_combine, spark_collect_set_state, ... spark_percentile_approx_combine] ==> expected: <true> but was: <false>
[ERROR]   SparkAggregateNoAggStateTest.testSparkAggregatesAreNotAggStateFunctions:83 spark_collect_list[PseudoType.AnyType] ==> expected: <false> but was: <true>
```

第 5 条 `testEveryRegisteredSparkAggregateIsListed` 在撤改后仍然通过。它是守卫：以后 `SparkAggregateBuiltins` 新增聚合却没有列进名单时，它会失败。

### 3.2 绿

修复后，`-Dtest='AggStateCombinatorTest,**/connector/parser/spark/**/*Test'`(checkstyle 未跳过，已通过):58 个测试类、638 条用例，只有 1 条失败。失败的是新测试里 agg_state 列那条：断言写成了 "is not supported yet",实际报错走的是 `AstBuilder.java:9714` 的名单分支，文案是 "AggStateType function spark_collect_list is not supported"。改正断言后重跑:

```
[WARNING] Tests run: 23, Failures: 0, Errors: 0, Skipped: 1, Time elapsed: 13.20 s -- in com.starrocks.catalog.combinator.AggStateCombinatorTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.919 s -- in com.starrocks.connector.parser.spark.function.SparkAggregateNoAggStateTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 6.276 s -- in com.starrocks.connector.parser.spark.function.SparkFunctionAlignmentGuardTest
[WARNING] Tests run: 34, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

Spark 目录下的其余 57 个类(含 `SparkFunctionAlignmentTest`、`SparkPercentileApproxAlignmentTest`、`SparkDistinctAggregationTest`、`SparkFunctionTest` 等)在第一轮绿里全部通过。测试代码里不存在 `SparkAggregate*Test` 或 `*CollectList*Test`;用到 collect_list 的测试是 `SparkFunctionAlignmentTest`、`SparkVersionAlignmentTest`、`SparkFunctionTest`,都在这一轮里。

### 3.3 锁定的行为(`SparkAggregateNoAggStateTest`,原生方言 `sql_dialect=starrocks`)

1. `SparkAggregateBuiltins` 注册的聚合名集合等于 `AGGREGATES_WITHOUT_AGG_STATE`。
2. 每个重载的 `isSupportedAggStateFunction(_, false/true)` 都返回 false。
3. 内建函数表里没有任何 spark_ 聚合的 7 种后缀组合子，聚合本身仍然注册着。
4. 原生会话调用 `spark_collect_list_state(v1)`、`spark_collect_set_union(spark_collect_set_state(v1))`、`spark_percentile_approx_merge(spark_percentile_approx_state(v3, 0.5))`、`spark_sum_state(v1, 0)`、`spark_avg_if(v2, 0, v1 > 0)`,全部报 `SemanticException`,文案是 "No matching function with signature: <函数名>",不再是 IllegalStateException。
5. 建 `spark_collect_list(bigint)` 或 `spark_sum(bigint, tinyint)` 的 agg_state 列时报 "AggStateType function <名> is not supported"。

## 4. 风险

- **原生 FunctionSet 多了 2 行**。这是对隔离原则的最小让步：复用现成的不支持名单，名单内容放在 Spark 文件里。它会让原生的 `AggStateCombinatorTest`、`AstBuilder` 和注册路径都按"不支持"处理这 5 个名字。
- **静态初始化顺序**:`FunctionSet` 的静态字段读 `SparkFunctionNames`,后者只引用 `FunctionSet.SPARK_*` 这些编译期常量(会被内联),不存在循环初始化。实跑已验证。
- **升级兼容**:如果已有集群在本分支的旧版本上建过 `agg_state<spark_*>` 列或用了 `spark_*_state` 的物化视图，升级后这些对象会因为函数解析不到而失效。这种对象只可能由手工 SQL 建出来(Spark 方言不会生成),而且 collect_list/set 那两个建出来本来就用不了。是否需要在发布说明里提一句，交给需求负责人决定。
- **本机实跑用了替身**(§3 开头)。`TExprNode` 不序列化 `spark_array_access`,但本次跑的用例都不经过 BE。以 hpdev 上用真 thrift 跑的结果为准。
- 工作树里还有我没碰过的新改动：本次开始时 `git status` 里没有 `docs/en/sql-reference/Spark_sql_dialect.md` 和 `fe/fe-core/src/test/java/com/starrocks/analysis/AlterTableOperationStmtTest.java`,结束时它们变成了已修改，应该是其他会话在同时改。

## 5. 给实施者的命令

在 hpdev 上(真 thrift):

```bash
./hpd.sh sync
./hpd.sh test-fe "AggStateCombinatorTest,SparkAggregateNoAggStateTest,SparkFunctionAlignmentGuardTest"
./hpd.sh test-fe "**/connector/parser/spark/**/*Test"     # Spark 方言回归
# 之后按原计划跑 FE 全量单测，确认 AggStateCombinatorTest 不再出现在失败清单里
```

等价的本机命令(有 thrift 时):

```bash
cd fe && JAVA_HOME=/usr/java/jdk-17.0.17 mvn -o -B -pl fe-core test \
  -Dtest='AggStateCombinatorTest,SparkAggregateNoAggStateTest,**/connector/parser/spark/**/*Test' \
  -Dsurefire.failIfNoSpecifiedTests=false
```
