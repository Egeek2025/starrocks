# FE-A 参考实现说明(一期:会话变量、语义快照、C4 映射)

- 日期:2026-11-12;基线 `dfb652d5ecc`;补丁 `fe-a.patch`(`git diff`,新文件已 `git add -N`,26 个文件,+1847/-101)。
- 契约:`contract.md` C1、C2、C4 与 C3 的 FE 侧;期望值取 `research/evidence-p1/expected.md`。没有改 `contract.md`。
- 补丁已在干净的 `dfb652d5ecc` 上 `git apply --check` 通过。
- 实施人员照抄时:补丁里的测试是随代码一起写的,先把测试单独应用并确认红(见第 5 节),再应用实现。

## 1. 改了什么

### 1.1 C2 会话变量

| 文件 | 改动 |
|---|---|
| `qe/SessionVariable.java` | `spark_ansi_enabled` 从 `boolean` 改 `String`(默认 `"default"`);新增 `spark_time_parser_policy`(默认 `"default"`);getter 改名:`getSparkAnsiEnabledRaw()`、`getSparkTimeParserPolicy()`、`getSparkLegacySizeOfNullRaw()`(`isSparkAnsiEnabled`/`isSparkLegacySizeOfNull` 删除)。保留 `setSparkAnsiEnabled(boolean)`(写 `"true"/"false"`)给既有测试,另加 `setSparkAnsiEnabledRaw(String)`。`getSparkVersion`、`isSparkCaseSensitive` 名字不变 |
| `sql/analyzer/SetStmtAnalyzer.java` | 三个变量的取值校验,写法参照 `materialized_view_rewrite_mode`,并把值规范化后回写 `resolvedExpression`(版本原样、ansi 小写、策略大写,`default` 小写)。错误文本:`spark_version must be one of 3.5, 4.2, got '…'` 等 |
| `qe/SparkConfMapper.java` | `spark.sql.legacy.timeparserpolicy` 从 ABSORBED 正则里拿掉,加 `variableOf` 映射和 `set` 分支(校验取值,写大写);值为 EXCEPTION 时附一条 notice `…EXCEPTION is treated as CORRECTED…`(由 `SparkSetStmt.beforeExecute` 写 FE 日志,4.1 没有 SHOW WARNINGS)。直接 `SET spark_time_parser_policy='exception'` 也给同一条 notice。`RESET` 走原有 `variableOf` 路径,自动恢复 `default` |

`SET spark.sql.*` 映射出的变量**会**经过 `SetStmtAnalyzer`(`Analyzer.java:486` 对整个 `SetStmt` 调用,`SparkSetStmt` 是它的子类),所以映射处只为"错误文本更贴近 Spark"另做了一次取值校验,不是必需。用户属性 `session.spark_version`(`PropertyAnalyzer.java:2081`)也经过它。SET_VAR hint 不经过,所以 `SparkSemantics.of` 对非法值抛 `SemanticException`(见 1.2)。

### 1.2 C1 `SparkSemantics`

- 新文件 `connector/parser/spark/SparkSemantics.java`,按契约实现:`Version`/`TimeParserPolicy`/`DigitMode`(带 `code()`,0/1,对应 BE 的 `DigitMode`)、`of(sv)`、`defaults()`、`enter()`/`Scope`/`current()`(ThreadLocal 栈,`close()` 幂等,可嵌套)、`equals/hashCode/toString`。
- `of` 是唯一读原始变量的地方。非法原始值抛 `SemanticException`(不是 `IllegalArgumentException`:`Version.parse` 按契约抛 IAE,`of` 把它转成用户可读的 `SemanticException`)。
- `SparkDialect.parse`:`try (Scope s = enter(of(sv)))` 包住解析;降级回退(`DialectDowngradePolicy.rollback`)在 `catch` 里,此时 Scope 已关闭,StarRocks 解析器不会看到快照。
- `SparkAstBuilder(SessionVariable)` 自己再算一次 `of(sv)` 传给 `SparkExprBuilder`(构造参数 `boolean ansiEnabled` 改成 `SparkSemantics`),`foldStringCast` 用 `semantics.ansi()`。测试里 `new SparkAstBuilder()`(无会话)得到 defaults。
- `FunctionCallExpr`:`boolean sparkDialect` 换成 `SparkSemantics sparkSemantics`;`isSparkDialect()` = 非空;`getSparkSemantics/setSparkSemantics`;拷贝构造与 `clone` 带上;不进 `equals()`。`CallOperator` 的布尔不动。
- 10 个 `setSparkDialect(true)` 调用点全部改为 `setSparkSemantics(SparkSemantics.current())`——它们都在解析期执行(`SparkExprs.sparkFn/unsupported`、`Spark2SRFunctionCallTransformer.same()/rename()`、`SparkFunctionCallTranslator`、`SparkExprBuilder` 的三处 marker)。分析期新建的节点(`fn(...)`)本来就不是 Spark 调用,不需要快照。
- `SparkFunctionRewriter.Context.semantics()`;`ExpressionAnalyzer.sparkRewriteContext(SparkSemantics, Scope)` 由 `node.getSparkSemantics()` 提供。**`CollectionElementExpr`(`element_at`)的改写没有快照节点**,传 `SparkSemantics.defaults()`(这条改写与版本无关,代码里有注释)。
- 改读快照的地方:`rewriteCastSource` 的 `ansi`(`ctx.semantics().ansi()`)、`rewriteSize` 的 legacy(`ctx.semantics().sizeOfNull()`)、`sparkToStringArgs` 的 digit_mode(`ctx.semantics().digitMode().code()`)。`DIGIT_MODE_JDK17/SHORTEST` 两个 public 常量保留,值取自枚举。`SPARK_DIGIT_MODE` 删除。
- `SparkCaseInsensitiveNames.bind`:`SparkSemantics.of(context.getSessionVariable()).caseSensitive()`,守护测试里列为白名单(只此一处加 `SparkAstBuilder`/`SparkDialect`)。
- 没有做:`SparkParseOptions` 加 `version` 字段(FE-B 的语法门控要用,规格 S2 第 2 条;不在我的范围内,FE-B 需要时读 `SparkSemantics.current().version()` 即可);解析期对 EXCEPTION 加警告(契约 C2 只要求 SET 时记日志;4.1 没有 SHOW WARNINGS 通道);`warnExceptionPolicy()`(契约里没有)。

### 1.3 C4 映射

| 项 | 实现 |
|---|---|
| CAST DATETIME/DATE → 整数 | `SparkExprBuilder.visitCast`:marker 的触发条件加上 `DateLiteral`(字面量 `TIMESTAMP '…'`、`DATE '…'` 以前不打 marker)。`SparkFunctionRewriter.rewriteCastSource`(多了 `fromTimestamp`、`targetType` 两个参数):DATETIME 源 → `spark_timestamp_to_<type>(src, BOOL isV42)`;DATE 源 → `coalesce(CAST(NULL AS <type>))`(外层 CAST 变成恒等);其余分支不变。`FunctionSet` 加 4 个常量 |
| `split(str, regex, limit)` | `SparkStringFunctions.registerSplit`:limit 为正常量 → `spark_split(str, regex, limit INT, BOOLEAN legacy_truncate = !isV42)`(解析期读 `current()`);无 limit/limit<=0 仍是 `split` 或 `regexp_split`。`FunctionSet.SPARK_SPLIT` |
| `collect_set(x)` | `SparkMathAggFunctions.collectResult`:set 路径改用 `sparkFn("spark_collect_set", x)`(带快照);`SparkFunctionRewriter` 新增 `spark_collect_set` 分支:x 是 DOUBLE/FLOAT 且只有 1 个参数 → 追加 `BOOLEAN dedup_nan = isV42`。**FE 分析器必须配合**:`ExpressionAnalyzer`(collect_set 的参数个数检查 `start != 1` 放行"2 个参数且第 2 个是 BoolLiteral"),`FunctionAnalyzer.getArrayAggGroupConcatIntermediateType`(中间态 struct 只含第一个参数,"状态序列化格式不变")。没有新增 `FunctionSet` 的 2 参签名:注册的那条签名本来就是 varargs,而且按第一个参数类型查找,多注册没有作用 |
| shiftleft/right/rightunsigned | 三个 `alias(..., "bit_shift_*")` 删除,改为解析期规则 `sparkFn(name, args)`(两个参数);`SparkFunctionRewriter.rewriteShift`:左操作数 BIGINT 保持,其余类型 CAST 成 INT;移位数 CAST 成 INT;改名为 `spark_shift_left/right/right_unsigned`。FE-B 的 `<<` `>>` `>>>` 构造 `shiftleft(...)` 调用即可接管 |
| `session_user()` | `SparkMathAggFunctions` 注册 `session_user`:`size()==0 && SparkSemantics.current().isV42()` → `InformationFunction(SPARK_CURRENT_USER)`,否则返回 null(3.5 下仍然是 "No matching function") |
| 无括号 `session_user` | `SparkExprBuilder.visitColumnReference`:V4_2 且未加反引号的单段标识符 `session_user`(不区分大小写)→ 同一个 `InformationFunction`。取舍见第 3 节 |
| 4.2 新增函数名单 | 新文件 `function/Spark42NewFunctions.java`(135 个名字 = R2 表 A1 的 133 个 + 3 个表值函数 − `session_user`;含 `<<` `>>` `>>>` 与虚拟运算符 `between`,保持与 R2 条数一致,它们不会作为函数名出现)。`SparkFunctionCallTranslator.translate`:规则和 `SparkFunctionCatalog` 之后、打 Spark 标记之前,V4_2 且名字在名单里 → 抛 `SemanticException("Spark 4.2 function is not supported yet: <name>")`(解析期,不是 `SparkUnsupportedException`,所以不触发方言回退,不会静默跑 StarRocks 同名函数)。已有规则或已有拒绝原因的名字(`try_mod`、`current_time`、`approx_top_k` 等)保持原样 |
| `gensrc/script/functions.py` | 400077–400087 共 11 行。**C++ 符号名是我拟的占位**,必须和 BE 写手对齐:`SparkDateFunctions::timestamp_to_integral<TYPE_{TINYINT,SMALLINT,INT,BIGINT}>`、`SparkStringFunctions::split`、`MathFunctions::spark_shift_{left,right,right_unsigned}<TYPE_{INT,BIGINT}>`。`spark_split` 没写 prepare/close(如果 BE 要预编译常量正则,按 `regexp_split` 的写法补 `StringFunctions::regexp_extract_prepare/regexp_close` 一类) |

## 2. 其他受影响的既有测试

- `SparkCommandMiscTest`、`SparkCommandSetTest`:`isSparkAnsiEnabled()`/`isSparkLegacySizeOfNull()` 改读新 getter 或 `SparkSemantics.of(sv).ansi()`;`@AfterEach` 把三个变量恢复为 `default`/`3.5`。
- `SparkFunctionTest`:`split(ta, ',', 2)` 的计划从 `regexp_split` 变为 `spark_split`。
- 没有改动的既有测试:`SparkFunctionAlignmentTest` 里 `setSparkAnsiEnabled(true/false)` 走保留的 boolean 重载,行为与原来一致(`false` 之后变量值是 `"false"` 而不是 `"default"`,3.5 下等价)。

## 3. 取舍与没做的

1. **无括号 `session_user`**:任务书提示先看 `LiteralFunctionResolution`(它只在列解析不到时才回退为函数)。实际读 Spark 4.2 的语法发现,`SESSION_USER` 是 `currentLike` 关键字(`SqlBaseParser.g4` 第 1326 行,与 `CURRENT_USER`、`USER` 同组),在解析阶段就是函数;`LiteralFunctionResolution` 的那个表项是兜底。所以不需要在解析期知道列是否存在:V4_2 下未加反引号的单段 `session_user` 一律是函数,即使表里有同名列(ANTLR 取第一个备选 `currentLike`)。**没有在真实 Spark 上实测"表里有 session_user 列"的场景**,建议差分探针补一条。反引号写法和带限定符(`t.session_user`)仍是列。
2. **`spark_collect_set` 的 BE 接口**:第 2 个参数是聚合函数的"普通参数",FE 的 `isAscOrder` 为空,BE 的 `array_agg.h` 不能把它当作 ORDER BY 列;状态(中间类型)里没有它,必须在 `init` 时从常量列读取。如果 BE 一侧的 aggregate context 拿不到常量参数,FE 这边要改成别的传法(例如用函数名区分 `spark_collect_set_nan`)——请 BE 写手确认。我这边的 FE 测试(`testCollectSetOfFloatingPointPlans`)跑到了规划(含 GROUP BY、FILTER),通过了,但没有执行阶段。
3. **ANSI 的 `default` 跟随版本**:4.2 会话不显式设 `spark_ansi_enabled` 时 ANSI 有效值是 true,此时 `cast('abc' as int)` 常量折叠按 ANSI 报错、`size(NULL)` 不再是 -1(`sizeOfNull = 变量 && !ansi`)。一期只保证 `ansi=false`,所以我的 4.2 测试都显式设 `spark_ansi_enabled=false`(`useVersion` 辅助方法)。这是规格的决定,不是缺陷,但规格用户故事 1 的"SET spark_version='4.2' 后结果与 Spark 4.2 一致"实际要求同时设 `spark_ansi_enabled=false`,**建议平台侧一并设置并写进用户文档**。
4. **`SET spark_ansi_enabled = 1/0/on/off`**:原 boolean 变量接受,现在被拒绝(只接受 `default/true/false`,不区分大小写)。规格就是这样定的,既有用法只有 true/false。
5. **`TRY_CAST(timestamp AS int)`** 没有改(`tryCast` 不进 marker),仍是 StarRocks 的 `yyyyMMddHHmmss` 数值。Spark 3.5 的 try_cast 溢出返回 NULL,4.2 同;范围外,需要的话在 `visitCast` 里对 `tryCast && DateLiteral/…` 也打 marker,flag 固定 true。
6. **3.5 下 4.2 新函数**:保持现状——名字若 StarRocks 也有(如 `dayname`、`zeroifnull`),会静默跑 StarRocks 的实现,而 Spark 3.5 是 UNRESOLVED_ROUTINE。这是 `SparkFunctionAlignment` 只覆盖"3.5 名字表"的已有缺口,不是本期引入的;如要补,在 `Spark42NewFunctions` 名字上给 V3_5 也加一个"函数不存在"的拒绝。
7. 用户 story 22 的"解析时警告"没做(见 1.2)。
8. `percentile_cont` 在名单里(R2 A1 里有)。方言目前不支持 `WITHIN GROUP`(解析抛 `SparkUnsupportedException` 走回退),所以 V4_2 下只有普通调用形式 `percentile_cont(x, 0.5)` 会命中"4.2 函数暂不支持"——那个形式在 Spark 4.2 里本来就是非法的。

## 4. 实施时要注意

- **FE 注册表是生成的**:`functions.py` 的行改了以后要重新生成 `VectorizedBuiltinFunctions`(构建里的 `gen_functions.py --java`);我在本地用同一个脚本生成并编译后跑通了测试。
- **BE 先于联调**:`spark_timestamp_to_*`、`spark_split`、`spark_shift_*` 在 BE 没有实现前 FE 单测仍然全绿(只到分析/规划),但任何实际执行都会失败。
- `Spark2SRFunctionCallTransformer.register` 对重复名字抛异常:`shiftleft/shiftright/shiftrightunsigned` 现在是 `register(...)` 而不是 `alias(...)`,不要再保留旧的 alias 行。
- `SparkFunctionRewriter.REWRITTEN_NAMES` 与 `rewriteInPlace` 的 switch 要同步(已加 `spark_collect_set`、`shiftleft`、`shiftright`、`shiftrightunsigned`);`SparkFunctionDispositionTest` 靠它证明分区。
- 守护测试 `SparkSemanticsUsageTest` 去掉注释后做源码扫描,三条规则:原始 getter 只在 `SparkSemantics`(和定义它们的 `SessionVariable`)里调用;`SparkSemantics.of(` 只在 `SparkDialect`、`SparkAstBuilder`、`SparkCaseInsensitiveNames`;分析期文件(`SparkFunctionRewriter`、`ExpressionAnalyzer`、`FunctionAnalyzer`、`SparkFunctionAlignment`、`DecimalV3FunctionAnalyzer`)不得调用 `SparkSemantics.current()`。新加分析期文件时更新 `ANALYSIS_TIME`。
- FE-B 的最小桩 `SparkSemantics` 合并时删除,以本补丁的为准;`current()` 只在解析期用。

## 5. 测试:场景、红、绿

新增/修改的测试(都在 `fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/`):

| 类 | 场景 |
|---|---|
| `SparkSemanticsTest`(纯单测) | 默认值、版本×ANSI×策略×sizeOfNull 有效值矩阵、`of(null)`==`defaults()`、非法原始值、`Version.parse`、`DigitMode` 码、`equals` 逐字段、Scope 嵌套/异常关闭/线程隔离/重复 close |
| `SparkSemanticsUsageTest`(纯单测,扫源码) | 上节三条规则 + 旧 `setSparkDialect(boolean)` 不再出现 |
| `SparkCommandSetTest` 增补 | `spark_version` 合法/非法值(含 `4.2` 无引号)、`spark_ansi_enabled` 三态与大小写规范化、默认值跟随版本、`spark.sql.legacy.timeParserPolicy` 映射/大小写/`RESET`/非法值、EXCEPTION 的 notice(两种写法)、旧写法 `SET spark_ansi_enabled=true` 有效 |
| `SparkVersionAlignmentTest`(集群) | V1:四种整数×三种 DATETIME 源(列、字面量、CAST 出来的)在 3.5/4.2 下的函数名、flag、结果类型;DATE 源 NULL;其他整数 CAST 不变。V6:DOUBLE/FLOAT 转字符串与 concat 的 digit_mode 0/1。V8:shift 三个函数的结果类型(INT/BIGINT、TINYINT/SMALLINT 提升、BIGINT 移位数)。V9a:`split` 正 limit 带 `legacy_truncate`,无 limit/limit<=0 不变,非常量 limit 报错。V9b:DOUBLE/FLOAT `collect_set` 带 `dedup_nan`,其他类型 1 个参数,含规划。V9c:`session_user()`/`session_user`/大小写、3.5 下报错、反引号与限定符仍是列。V9d:7 个 4.2 函数在 4.2 报 "Spark 4.2 function is not supported yet: <name>"、开关降级时也不被 StarRocks 解析器吞掉、3.5 不受影响、已有规则的名字不受影响、名单 135 条且与 3.5 名字表只交 `between`。快照:调用节点带快照、克隆保留、StarRocks 方言无快照、**解析后改会话再分析仍用解析时的快照**(两个方向)、ANSI 变化不影响已解析语句。视图双向固化:3.5 建/4.2 查、4.2 建/3.5 查,检查视图定义文本里的 flag 与 digit_mode,并用 StarRocks 方言和 Spark 方言各查一次;marker 函数不得残留在视图定义里 |

红(先写测试):补丁里的测试在基线 `dfb652d5ecc` 上**编译不过**(`SparkSemantics`、`getSparkAnsiEnabledRaw`、`FunctionSet.SPARK_TIMESTAMP_TO_INT` 等 API 不存在),不是环境问题。另外用"撤改"证明测试能失败(只改实现,不动测试):

| 撤改 | 失败的测试 |
|---|---|
| `rewriteCastSource` 的 flag 固定 `false` | `testTimestampToIntegerCastIsTheBackendFunctionWithTheVersionFlag`:`4.2: select cast(th as tinyint) from tall ==> expected: <true> but was: <false>`;`testViewCreatedIn42KeepsThe42RewriteWhenQueriedIn35`;`testAnalysisReadsTheSnapshotNotTheSession`(`expected: <false> but was: <true>`) |
| `legacyTruncate` 固定 `true` | `testSplitWithAPositiveLimitCarriesLegacyTruncate`:`4.2: select split(ta, '', 2) from tall ==> expected: <false> but was: <true>` |
| 分析器改读会话(`SparkSemantics.of(session.getSessionVariable())` 代替节点快照) | `testSnapshotDecidesAnsiAndSizeOfNullAtAnalysis`、`testAnalysisReadsTheSnapshotNotTheSession`;守护测试 `testSnapshotIsComputedOnlyWhereAStatementStarts`:`SparkSemantics.of(session) is for the parser entry points: [com/starrocks/sql/analyzer/ExpressionAnalyzer.java]` |

撤改组共 6 个失败(31 个里),恢复后重跑:

绿(本地,不是 maven;见下):

```
SparkVersionAlignmentTest + SparkSemanticsUsageTest + SparkSemanticsTest + SparkCommandSetTest
  64 tests found / 64 successful / 0 failed
Spark 方言全部测试类(含 function/ 下的)+ DistinctAggGuardTest
  363 tests found / 361 successful / 2 failed
  失败的两个是 SparkStatementInsertTest.testInsertAnalyzeAndPlan / testExplainInsert,原因 "Tablet lost replicas ... BeReplicaSize:0":
  同一 JVM 里前面的测试类让 mock BE 进了黑名单(RPC 连不上 8001);该类单独跑 10/10 通过。与本补丁无关。
SessionVariableTest 10/10、AnalyzeSetVariableTest 12/12 通过。
```

运行方式:无法构建整个 FE,所以用 `javac -proc:none` 只编译改动文件(classpath 用 port41 已有的 `target/classes`、surefire 报告里的依赖清单、本地用同一个 `gen_functions.py` 生成并编译的 `VectorizedBuiltinFunctions`),再用 JUnit launcher 在一个 JVM 里加 jmockit agent 跑(`-javaagent:…jmockit-1.49.4.jar -Duser.timezone=Asia/Shanghai`)。没有跑 checkstyle;改动行最长 120 列以内,import 无未使用项,顺序按字典序。**实施时仍要用正式构建 `./run-fe-ut.sh` 跑一遍**。

## 6. 契约上的问题

1. C4 `collect_set` 写"增加第 2 个常量参数"——FE 侧实际要改两处分析器(参数个数检查、中间态类型),契约没提,BE 写手需要知道"第 2 个参数不是 ORDER BY 列且不进状态"。
2. C3 没有给 C++ 符号名,`functions.py` 里的符号是我拟的(见 1.3)。
3. C1 说"`DigitMode` 取值与 r2 已实现的 digit_mode 常量对应",r2 在 FE 里的常量是 `SparkFunctionRewriter.DIGIT_MODE_JDK17/SHORTEST`(0/1),已对齐并保留这两个常量。

## 7. 未决问题

1. 平台侧是否随 `spark_version='4.2'` 一起设 `spark_ansi_enabled=false`(见第 3 节第 3 条)?
2. `spark_collect_set` 的常量第 2 参数 BE 是否能按"普通参数+init 读常量"实现(第 3 节第 2 条)?不行的话需要 FE 换传法。
3. 4.2 下"表里有名为 session_user 的列"的行为(第 3 节第 1 条)需要一条差分探针确认。
4. 3.5 下 4.2 新函数是否也要明确拒绝(第 3 节第 6 条)?
