# 一期参考代码合并与集成说明(tool + be + FE-A + FE-B + 本轮修正)

- 日期:2026-11-12;基线 `dfb652d5ecc`;合并工作树 `scratchpad/p1-all`(未提交)。
- 产物:`p1-all.patch`(`git add -A` 后 `git diff --cached dfb652d5ecc`,65 个文件,+5520/-483,已在干净的 `dfb652d5ecc` 上 `git apply --check` 通过)、本文件。
- 各部分的细节仍以 `fe-a/notes.md`、`fe-b/notes.md`、`be/notes.md`、`tool/notes.md` 为准;本文件只记合并、集成测试和本轮三项修正。

## 1. 合并处理

1. `SparkSemantics.java`:取 FE-A 的版本,FE-B 的桩不要。FE-B 桩里用到的方法(`Version`、`of`、`defaults`、`version`、`isV42`、`enter`/`Scope`、`current`)FE-A 的类全有,**不需要补方法**。
2. `SparkDialect.parse`:FE-A 的 `try (Scope) { … } catch (SparkUnsupportedException | ParsingException e)` 加 FE-B 在 catch 里、`rollback` 之前的 `Spark42UnsupportedSyntax.rejectIfUsed(semantics, sql)`。Scope 在 catch 执行前已关闭,`rejectIfUsed` 只用传入的 `semantics`,没问题。
3. 集成暴露的一个不兼容:FE-B 的解析层测试按"4.2 的 ANSI 是关"写的(桩只建模版本),与 FE-A 的 `spark_ansi_enabled=default` 跟随版本(4.2 → ANSI 开)冲突,`'a'::int` 在常量折叠时按 ANSI 报错。已把 `SparkVersion42ParserTest` 的会话 helper 改成显式 `setSparkAnsiEnabled(false)`(与生产配置一致),代码不动。计划层测试没受影响。
4. `functions.py` 400081 改为 BE 版本:`True, True`,`'StringFunctions::spark_split', 'StringFunctions::regexp_extract_prepare', 'StringFunctions::regexp_close'`。11 行与 `be/functions.py.lines.txt` 逐行比对完全一致(脚本比较,无差异);C++ 符号与 `be.patch` 实际声明核对:`SparkDateFunctions::timestamp_to_integral<TYPE_*>`(`DEFINE_VECTORIZED_FN_TEMPLATE`,.cpp 里四个显式实例化)、`StringFunctions::spark_split`(`DEFINE_VECTORIZED_FN`)、`MathFunctions::spark_shift_{left,right,right_unsigned}<TYPE_INT|TYPE_BIGINT>`(`DEFINE_VECTORIZED_FN_TEMPLATE` + 六个显式实例化)、`regexp_extract_prepare`/`regexp_close` 已存在,一致。
5. 工具侧(`tools/spark-compat/diff`)在 `v42_functions.sql` 追加 10 条探针(见第 3、4 节),`v42_syntax.sql` 追加 1 条。探针只用单行语句,与既有格式一致,没有跑 harness(需要 SR 新构建)。

## 2. 编译与测试

### 2.1 做法(没有整仓构建)

- ANTLR 4.9.3 重新生成语法:`org.antlr.v4.Tool -visitor -no-listener -package com.starrocks.sql.parser.spark.gen`(工具链在本地 maven 仓库),`javac` 编译 363 个生成类(无错无警告)放最前面的 classpath。
- `gen_functions.py --java` 用合并后的 `functions.py` 生成 `VectorizedBuiltinFunctions`,与改动的 FE 源文件一起 `javac -proc:none` 编译(classpath:生成的语法类 + port41 已有的 surefire 依赖清单 + port41 `target/classes`,合并后改动的类在前覆盖)。主源码与改动的测试源码都**零错误**。
- 测试用自己的 JUnit launcher(jmockit agent,`-Duser.timezone=Asia/Shanghai`)在同一 JVM 里跑。没有跑 checkstyle 与 BE 编译;BE 的验证状态见 `be/notes.md` §0(宿主机对拍已跑,BE 编译与 gtest 没跑)。

### 2.2 结果(合并后,含本轮修正)

```
Spark 方言全部测试类(connector/parser/spark 下全部 *Test,除 Memory/Throughput/Replay 与 Insert,
  含 function/SparkFunctionAlignmentGuardTest、FE-A 的 SparkSemanticsTest/SparkSemanticsUsageTest/
  SparkVersionAlignmentTest、FE-B 的 SparkVersion42ParserTest/SparkVersion42PlanTest)+ DistinctAggGuardTest
  387 tests found / 387 successful / 0 failed
SparkStatementInsertTest(单独跑,同一 JVM 跑会因 mock BE 进黑名单而失败,与补丁无关)
  10 / 10
```

第一次集成运行(本轮修正之前)是 390 个里 387 通过,失败 3 个:`SparkVersion42ParserTest.testDoubleColonIsCast`(上面第 3 点)和 Insert 的两个(上面说的 JVM 共享问题)。

### 2.3 撤改证明(本轮新增测试能失败)

| 撤改 | 失败的测试 |
|---|---|
| 回退检查恒为"没有这一列"(永远是函数) | `testUnparenthesizedUserWordsAreAColumnWhenThereIsOne`、`testSessionUserFallsBackLikeCurrentUserInSpark42`、`testUserFallbackKeepsTheUserOfTheViewQuery` |
| 回退检查把外层查询的列也算上(`tryResolveField`) | `testUnparenthesizedUserWordsAreTheFunctionWhenThereIsNoColumn`(标量子查询那条) |
| 移位操作数只做 CAST(旧映射) | `testShiftOperandConversionIsTheCastOfTheDialect`、`testShiftOperandsOfOtherTypesAreAnalysisErrors` |

## 3. session_user 修正(`current_user`/`user`/`session_user`:列优先)

### 3.1 实测(Spark 3.5.2 与 4.2.0,ansi=false;`s42/pa_su.sql`,原文在 scratchpad `s42/pa_su_352.out`、`pa_su_42.out`)

| 查询 | 3.5.2 | 4.2.0 |
|---|---|---|
| `select session_user from (select 'col' as session_user) t` | `col` | `col` |
| `select user from (select 'col' as user) t`、`select current_user from (select 'col' as current_user) t` | `col` | `col` |
| `select current_user, user from (select 1 a) t` | `app, app` | 同 |
| `select session_user from (select 1 a) t` | `UNRESOLVED_COLUMN.WITH_SUGGESTION` | `app` |
| `` select `current_user` from (select 1 a) t ``(带反引号) | `app` | `app` |
| `select current_user() / user() / session_user() from (select 'col' as <同名>) t` | 函数 `app`(`session_user()` 在 3.5 是 `UNRESOLVED_ROUTINE`) | `app` |
| `where current_user = 'col'`、`order by current_user`、`group by current_user`(表里有同名列) | 列 | 列 |
| `select (select current_user) from (select 'col' as current_user) t` | **函数 `app`**(外层的列不算) | 同 |
| 两个关联各有同名列 `select current_user from … t join … u` | `AMBIGUOUS_REFERENCE` | 同 |
| 只有一个关联有同名列 | 该列 | 同 |

结论:这是 Spark `LiteralFunctionResolution`:AstBuilder 在非 ANSI 关键字模式(`spark.sql.ansi.enforceReservedKeywords` 关)下把 `current_user`/`user`(4.2 还有 `session_user`)读成 `UnresolvedAttribute`,**只在本查询的列解析不到时**才回退为函数;名字带反引号也一样;3.5 的函数表里没有 `session_user`。上一轮我按"4.2 里 `session_user` 是关键字所以一律函数"是错的,已更正。

### 3.2 SR 现状(127.0.0.1:9030,Spark 方言,未加我的补丁的构建)

- `select current_user / user from (select 'col' as current_user / user) t` → **`root`**(函数,**错**,应为 `col`);`where current_user = 'col'` 无行(应有行);`select current_user as c from (…'col' as current_user…)` → `root`;大小写不同、join 里的同名列同样被函数吞掉。
- `` select `current_user` from (select 1 a) t `` → 报 `Column 'current_user' cannot be resolved`(应为函数)。
- `select session_user from (select 'col' as session_user) t` → `col`(3.5 正确,SR 现状没有 session_user 关键字);`select session_user() …` → `No matching function`(3.5 正确)。
- 同样的缺陷还有 **`current_date`、`current_timestamp`**:`select current_date from (select 'col' as current_date) t` 在 Spark 两版都是 `col`,SR 现状返回当天日期(同上,列被函数吞掉)。本轮未改,见第 6 节。

### 3.3 实现(`p1-all.patch` 里,行为在 3.5 与 4.2 一致,只有 `session_user` 受版本影响)

- `SlotRef` 加字段 `sparkFallbackFunction`(信息函数类型名,拷贝构造带上,不进 equals)。
- 解析期:`SparkExprBuilder.visitCurrentLike` 的 `CURRENT_USER`/`USER` 与 `visitColumnReference` 里的单段标识符 `current_user`/`user`(带不带反引号都算)、以及 **仅 V4_2** 的 `session_user`,生成带 `SPARK_CURRENT_USER` 标记的 `SlotRef`。3.5 下 `session_user` 是普通列。带括号的函数形式不变(`session_user()` 注册规则仍然 V4_2 才有)。
- 分析期:`ExpressionAnalyzer.bottomUpAnalyze` 在分析带标记的 `SlotRef` 前,检查**当前作用域自己的字段**(`scope.getRelationFields().resolveFields`,不走父作用域,对应上表"外层的列不算")里有没有这个名字:有(包括有多个,交给原路径报 ambiguous)→ 按列分析;没有 → 换成已分析的 `InformationFunction(SPARK_CURRENT_USER)`(替换节点走现成的"返回值替换"机制,调用方本来就要用返回值)。视图里存的是信息函数(查询时按查询用户求值)或列,不是常量。
- 列名:`SparkRelationBuilder` 对带标记的 `SlotRef` 不再设 `SparkOutputNaming` 的名字;`SelectAnalyzer` 在无别名、分析后换成了函数时命名为 `current_user()`,否则是列名(与 Spark 一致)。嵌套在别的表达式里的 `current_user` 仍按函数渲染名字(`SparkOutputNaming` 不变,是最常见的情况)。
- 测试(`SparkVersionAlignmentTest`,两版都跑):列优先(含大小写、反引号、join 的歧义与单侧、WHERE、GROUP BY、别名)、无列时是函数且名为 `current_user()`、带括号总是函数、标量子查询不看外层、`session_user` 在 4.2 同样的规则而 3.5 下是列/UNRESOLVED_COLUMN、视图定义文本(无列时含 `SPARK_CURRENT_USER()`,有列时不含)。
- 局限:lambda 体内的这个词不走 `bottomUpAnalyze` 的这条路(`x -> x + current_user`),仍按列分析失败;`current_user` 作为 `order by` 里的别名引用等边缘情形只测了上面列出的。

## 4. 移位操作数

### 4.1 实测(Spark 3.5.2 与 4.2.0 一致;`s42/pa_shift.sql`、`pa_shift2.sql`)

- 左操作数 INT/BIGINT 保持;其余转 INT:`shiftleft(1.5, 1)`=2、`shiftleft(1, 1.5)`=2、`shiftleft(cast(1.5 as double), 1)`=2、float 同、`shiftleft('2', 1)`=4、`shiftleft(1, '3')`=8(类型都是 int);`shiftright(-8.7, 1)`=-4、`shiftrightunsigned(-8.7, 1)`=2147483644;`shiftleft('x', 1)`=NULL;NULL(任何类型)→ NULL,int;`shiftleft(cast(1 as bigint), 1.5)`=2(bigint);4.2 的运算符:`1.5 << 1, 1 << 1.5, 1.5 >> 1, 1.5 >>> 1` = `2, 2, 0, 0`,`'2' << 1, cast(3.9 as double) << 1` = `4, 6`(3.5 没有运算符)。
- 转 INT 的规则就是非 ANSI 的 CAST:DECIMAL 取低 32 位(`shiftleft(cast(12345678901.9 as decimal(20,1)), 1)`=-1078445974,`cast(1e20 as decimal(21,0))`→-970981376);DOUBLE/FLOAT 截断且**饱和**、NaN 为 0、±Infinity 饱和(`shiftleft(cast(3000000000 as double), 1)`=-2,`1e20`→-2,`-1e20`→0,`nan`→0);BIGINT 移位数先取低 32 位(`shiftleft(1, 3000000000L)`=1,`shiftleft(1, 4294967297L)`=2,`shiftleft(1, -4294967295L)`=2,与取低 6 位等价)。
- BOOLEAN、DATE、TIMESTAMP、binary、ARRAY 操作数(值或移位数)是 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`。

### 4.2 实现(`SparkFunctionRewriter.rewriteShift` / `sparkIntOperand`)

- 值:BIGINT 保持;INT 保持;TINYINT/SMALLINT/NULL → `CAST(.. AS INT)`;字符串、DECIMAL、DOUBLE、FLOAT、LARGEINT → **方言的 `CAST(x AS INT)` marker**(`spark_cast_int_source`,即字符串走 `spark_string_to_int`(ANSI 开则 `_ansi`)、DECIMAL 走 `spark_decimal_to_int`(取低位)、其余走 StarRocks 的 CAST),所以移位与显式 CAST 一致;其他类型抛 `SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Parameter 1 of function shiftleft requires the INT or BIGINT type, however the argument has the type …")`(移位数是 `…requires the INT type`)。
- 移位数:同上;BIGINT 移位数不 CAST(会溢出成 NULL),改成 `CAST(amount & 63 AS INT)`(计划里是 `td & 63`)——BE 对 INT 取 `& 31`、对 BIGINT 取 `& 63`,低位不变,结果与 Spark 的"先取低 32 位"相同。
- **已知差距(未处理)**:DOUBLE/FLOAT 的饱和与 NaN 为 0——方言现有的 `CAST(double AS INT)` 本身没有对齐(StarRocks 溢出给 NULL),所以 `shiftleft(1e20, 1)` 在 SR 里是 NULL 而 Spark 是 -2。若要对齐,应该修 CAST(double → 整数),移位自动跟随。
- 测试:`testShiftOperandsOfOtherNumericTypesAreCastToInt`(两版,值与移位数各类型的结果类型与操作数类型)、`testShiftOperandConversionIsTheCastOfTheDialect`(计划里是 `spark_string_to_int`、`spark_decimal_to_int`、`td & 63`、ANSI 下 `_ansi`)、`testShiftOperandsOfOtherTypesAreAnalysisErrors`;工具侧探针 `v42_shift_operand_cast` 等 4 条 + 运算符一条。

## 5. 评审时请注意

1. `FunctionCallExpr` 里 `setSparkSemantics` 的 10 个解析期调用点只用 `SparkSemantics.current()`;分析期没有一处读 `current()`(`SparkSemanticsUsageTest` 守护,合并后通过)。FE-B 在解析期读 `current()` 的地方(`SparkExprBuilder`、`SparkRelationBuilder`)正是守护允许的。
2. 新加的 `SlotRef.sparkFallbackFunction` 是 fe-core 里 `SlotRef` 的字段(`SlotRef` 在 fe-core 不在 fe-parser),不影响 fe-parser 模块。
3. `spark_ansi_enabled` 默认跟随版本(4.2 → ANSI 开)的影响在 `fe-a/notes.md` 第 3 节;集成中再次碰到(上面第 1 节第 3 点),建议平台随 `spark_version='4.2'` 一起设 `spark_ansi_enabled=false`。

## 6. 仍未决的问题

1. (已在第 7 节做完)**`current_date`、`current_timestamp`(及 4.2 的 `current_time`)同样是"列优先"**(实测 Spark 两版 `select current_date from (select 'col' as current_date) t` 为 `col`,SR 现状返回日期),本轮只按任务范围改了用户三词。把标记泛化为"回退表达式"(`SlotRef` 持有一个待克隆的 `Expr`,分析期换入)即可,约 20 行,但会让每个 `select current_date` 都走这条路径(命名、分区裁剪、视图文本都要回归),需要你确认是否做。
2. BE 编译与 gtest 仍未跑(见 `be/notes.md` §0);`spark_collect_set` 的常量第 2 参数在聚合上下文里的读取方式 BE 写手已按 `get_constant_column(1)` 实现,FE 侧的分析器改动(参数个数检查、中间态)已在合并后的 FE 测试里走到规划,没有执行阶段验证。
3. FE-B 的 Q1–Q5(3.5 下 `<<`/`::` 的异常类型、4.2 下 QUALIFY/EXCEPT 不再回退、3.5 相同 CTE 重名报错、`|>` token 文本、V2 无聚合时的行数)原样保留,见 `fe-b/notes.md` 第 7 节。
4. DOUBLE/FLOAT → INT 的饱和/NaN(第 4.2 节"已知差距")归属 CAST 对齐,需要拍板是否纳入一期。
5. 4.2 默认 ANSI 开带来的差异(`size(NULL)`、常量折叠 CAST 报错)只做了"测试显式关 ANSI",平台侧设置待定。
6. lambda 体内的 `current_user` 等边缘情形未覆盖(第 3.3 节)。

## 7. 追加:`current_date`、`current_timestamp`、`current_time` 列优先(回退表达式泛化)

### 7.1 实测(Spark 3.5.2 与 4.2.0,ansi=false;`s42/pa_cd2.sql`、`pa_names.sql`,原文在 scratchpad `s42/pa_cd2_352.out`、`pa_cd2_42.out`、`pa_names_*.out`)

| 查询 | 3.5.2 | 4.2.0 |
|---|---|---|
| `select current_date from (select 'col' as current_date) t`,`current_timestamp` 同 | `col` | `col` |
| 无同名列 `select current_date from (select 1 a) t`;`` `current_date` ``、`CURRENT_DATE` | 函数(date)| 同 |
| 同上 `current_timestamp` | 函数(timestamp) | 同 |
| `current_date()` / `current_timestamp()` 且有同名列 | 函数 | 函数 |
| `t.current_date`(有该列 / 无该列) | 列 / `UNRESOLVED_COLUMN` | 同 |
| `select (select current_date) from (select 'col' as current_date) t` | **函数**(外层的列不算) | 同 |
| 两个关联各有同名列 / 只有一个关联有 | `AMBIGUOUS_REFERENCE` / 该列 | 同 |
| `where current_date = 'col'`、`order by`、`group by`(有同名列) | 列 | 列 |
| `select current_time from (select 'col' as current_time) t` | `col` | `col` |
| `select current_time from (select 1 a) t`,带反引号同 | `UNRESOLVED_COLUMN`(3.5 没有这个函数) | 函数,类型 `time(6)` |
| `current_time()` | `UNRESOLVED_ROUTINE` | 函数(time(6)) |

结果列名(`df.columns`,两版一致):无同名列时 `current_date()`、`current_timestamp()`(4.2 的 `current_time` 为 `current_time(6)`),带不带括号、写 `` ` `` 或大写都一样;有同名列时是**查询里写的拼写**(`select CURRENT_DATE from (select 'col' as current_date) t` 的列名是 `CURRENT_DATE`)。嵌套在表达式里按函数渲染:`current_date + 1`、`date_add(current_date, 1)` 都是 `date_add(current_date(), 1)`。

SR 现状(未加补丁的构建,127.0.0.1:9030):`current_date`/`current_timestamp` 无论有无同名列都是函数(`select current_date from (select 'col' as current_date) t` 返回日期,`where current_date = 'col'` 无行)。

### 7.2 实现

- `SlotRef` 的回退标记泛化:`sparkFallbackFunction`(字符串)换成 `sparkFallback`(待克隆的**未分析表达式**)加 `sparkFallbackName`(结果列名)。
- 解析期统一由 `SparkExprBuilder.literalFunctionOrColumn(word, pos)` 生成:`visitCurrentLike`(无引号的 `CURRENT_DATE`、`CURRENT_TIMESTAMP`、`CURRENT_USER`、`USER`)和 `visitColumnReference`(同名的带反引号写法,以及 4.2 的 `session_user`、`current_time`)都走它。回退表达式:`current_date`/`current_timestamp` 是带括号写法经 `functionTranslator.translate` 得到的那个调用(与带括号写法逐字一致,所以分析、常量折叠、分区裁剪、视图文本都和以前一样);用户三词是 `InformationFunction(SPARK_CURRENT_USER)`;4.2 的 `current_time` 是"不支持"标记(无同名列时报 `Spark 4.2 syntax is not supported yet: CURRENT_TIME`,TIME 类型一期不支持)。3.5 下 `current_time`、`session_user` 返回 null,按普通列。
- 分析期:`ExpressionAnalyzer.bottomUpAnalyze` 对带标记的 `SlotRef`,若当前作用域自己的字段(不含外层)里没有该名字,就把引用换成回退表达式的副本并分析;有则走原路径(多个同名由原路径报 ambiguous)。`SelectAnalyzer` 对无别名的选择项,换成函数后用 `getSparkFallbackName()` 命名(`current_date()` 等),否则用列名。`SparkRelationBuilder` 对带标记的选择项不再用 `SparkOutputNaming` 的名字(嵌套在别的表达式里仍按函数渲染)。
- FE-B 的 `visitColumnReference` 对 4.2 `current_time` 的解析期拦截:现在 4.2 的 `current_time`(带不带反引号)先走 `literalFunctionOrColumn`,不再到达那段拦截;那段只剩 `current_path`(Spark 4.2 里它始终是函数,不在列优先的名单里),仍在解析期报不支持。`Spark42UnsupportedSyntax` 的标记表(失败路径上的识别)不变,与新逻辑不冲突(新逻辑下语句解析成功,走不到那里)。`SparkVersion42ParserTest` 的 `UNSUPPORTED_42` 去掉 `select current_time`(它只测解析层),改由 `SparkCurrentLikeTest` 在分析层测。
- `SparkFunctionRewriter.unsupported`:函数名为空时,原因即完整报错文本(这样报错是 `Spark 4.2 syntax is not supported yet: CURRENT_TIME`,而不是 "Function … is not supported in the Spark dialect: …")。

### 7.3 测试(`SparkCurrentLikeTest`,11 个)

红(实现前):4 个失败——列优先(两版)、函数回退及命名(反引号的 `current_date` 与列名)、`current_time`、视图保留列;其余 7 个是不退化的护栏(带括号写法、分区裁剪、视图文本等)在实现前后都绿。绿(实现后):11/11;Spark 方言全部测试类加 `DistinctAggGuardTest` 398/398,`SparkStatementInsertTest` 单独 10/10。

覆盖:列优先(含大小写拼写作为列名、反引号、别名、join 单侧与歧义、WHERE/GROUP BY/ORDER BY)、无列时是函数且名为 `current_date()`/`current_timestamp()`、带括号总是函数、子查询不看外层、`t.current_date`、`current_time`(4.2 列优先/无列报不支持/带反引号/带括号形式;3.5 普通列且报错里没有 "Spark 4.2";`current_path` 仍在解析期)、计划(`where dt = current_date` 的计划与 `current_date()` 的逐字相同,`partitions=1/3`,谓词是折叠后的常量;`date_add(current_date, 1)`、`cast(current_timestamp as date)`、select 项、BETWEEN 都与带括号写法相同)、视图(`CREATE VIEW` 的定义文本与带括号写法相同,再以 StarRocks 方言查视图的计划相同;有同名列的视图保留列)。

**改动前后 EXPLAIN 对比**:用一个临时测试(不进补丁)对分区表 `tdate`(3 个范围分区)的 8 条查询(`dt = current_date`、`current_date()`、`current_date - 7`、`date_add(current_date, 1)`、`cast(current_timestamp as date) = dt`、select 项、BETWEEN)、两条 `CREATE VIEW`(带括号与不带)的定义文本、分析后的 AST 与列名,在改动前后各转储一次,去掉时钟与 tablet id 后 `diff` **完全相同**(partitions=1/3、2/3 不变,谓词仍是 `'2026-11-12'` 常量,视图文本均为 `SELECT current_date() AS d, current_timestamp(6) AS t, (current_date()) + 1 AS n …`)。

撤改证明:回退检查恒为"没有这一列" → `testTheColumnWinsWhenTheQueryHasOne`、`testCurrentTimeIsAColumnFirstInSpark42AndUnsupportedOtherwise`、`testViewOfTheColumnKeepsTheColumn` 失败;回退检查把外层的列也算上 → `testOnlyTheColumnsOfTheQueryItselfCount` 失败;`current_time` 在 4.2 不带标记 → `testCurrentTimeIsAColumnFirstInSpark42AndUnsupportedOtherwise` 失败。

### 7.4 仍存在的

- lambda 体内的这些词不走这条替换(同第 3.3 节)。
- 既有的 `current_date - 7`(DATE 减整数)被 SR 当成数字运算(`CAST(dt AS DOUBLE) >= 2.0261105E7`,不裁剪分区),与本改动无关,改动前后相同;已在第 8 节修复。
- `current_time()`(带括号)在 4.2 仍走 `SparkFunctionCatalog` 的拒绝原因(分析期报 "is not supported in the Spark dialect"),文本与无括号形式不同;两者都明确报"不支持"。

## 8. 追加:日期与整数的加减(并入一期,人定)

### 8.1 Spark 实测矩阵(3.5.2 与 4.2.0,ansi=false、LEGACY;`s42/pa_dm.sql`、`pa_dm2.sql`、`pa_dm3.sql`,原文在 scratchpad `s42/pa_dm*_352.out`、`pa_dm*_42.out`)

结果列名取 `df.columns`。`date` 指 DATE,`ts` 指 TIMESTAMP,列与常量两种写法结果相同。

| 表达式 | 结果 | 类型 | 列名(无别名) |
|---|---|---|---|
| `date ± n`,n 为 TINYINT/SMALLINT/INT(含 `-7`、列、`CAST`) | 日期 | date | `date_sub(DATE '2026-11-12', 7)` / `date_add(…)`;列是 `date_sub(dt, 7)` |
| `n + date` | 日期 | date | `date_add(date, n)`(交换律,操作数换回) |
| `date ± CAST(NULL AS INT)`,`CAST(NULL AS DATE) ± 1` | NULL | date | `date_sub(…)`/`date_add(…)` |
| 嵌套 `date - 7 - 3`、`1 + date + 2`、`7 + (date - 7)`、比较 | 日期 | date | `date_sub(date_sub(DATE '…', 7), 3)` 等(内层也是函数名) |
| `date ± BIGINT/DECIMAL/DOUBLE/FLOAT/BOOLEAN`、`date ± '7'`/`'7.5'`/`'abc'`/`'2026-11-01'` | 错误 `DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE`:`Cannot resolve "date_sub(date, x)" … Parameter 2 requires the ("INT" or "SMALLINT" or "TINYINT") type, however "x" has the type …`,字符串的类型写 `DOUBLE`;4.2 措辞为 `The second parameter requires …` | — | — |
| `date + date`、`date + ts`、`ts + date` | 同上,函数是 `date_add(date, 另一个)`,类型 `DATE`/`TIMESTAMP` | — | — |
| `7 - date`、`BIGINT/DOUBLE - date` | 错误 `UNEXPECTED_INPUT_TYPE`:`Parameter 1 requires the "DATE" type, however "7" has the type "INT"` | — | — |
| `date - date`、`date - ts`、`ts - date`、`ts - ts`、`NULL - date`、`NULL - ts`、`ts - NULL`、`'7' - date`、`'2026-11-01' - date` | interval(`date - date` 为 `interval day`,含 ts 的为 `interval day to second`) | interval | `(a - b)` |
| `ts + 7`、`7 + ts`、`ts + 7.5`、`BIGINT + ts` | 错误 `BINARY_OP_DIFF_TYPES`:`incompatible types ("TIMESTAMP" and "INT")` | — | — |
| `ts - 7`、`ts - '7'`、`ts - CAST(NULL AS INT)` | 错误 `UNEXPECTED_INPUT_TYPE`:`Parameter 2 requires the "(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)" type`;`7 - ts` 是 `Parameter 1 …` | — | — |
| `ts + ts` | 错误 `BINARY_OP_WRONG_TYPE` | — | — |
| `date * 2`、`/`、`%`、`div`、`& 1`、`ts * 2`、`date / ts`、`date * NULL` | 错误 `BINARY_OP_DIFF_TYPES`(`date * date` 为 `BINARY_OP_WRONG_TYPE`);`-date`、`-ts` 为 `UNEXPECTED_INPUT_TYPE` | — | — |
| 字符串列 `d + 1`(值是日期串) | NULL,类型 double(与日期无关,不受影响) | double | `(d + 1)` |
| `date - INTERVAL 7 day`、`date + INTERVAL 1 month` | 日期(方言已有的 `INTERVAL` 字面量路径,不在本改动内) | date | — |

**两版差异**:只有措辞(`Parameter 2 requires` ↔ `The second parameter requires`)和**未定型的 `NULL` 字面量**:3.5 里 `date ± NULL` 是 `date_add/date_sub(date, NULL)`(date),4.2 里 `date + NULL`、`NULL + date` 是 `timestamp` 的 NULL,`date - NULL` 是 interval;`ts + NULL`、`NULL + ts` 3.5 报 `BINARY_OP_DIFF_TYPES`("VOID"),4.2 是 `timestamp` NULL;`ts - NULL`、`NULL - ts`、`NULL - date` 两版都是 interval。溢出(`date + 2147483647`)是 Spark 运行期异常,不是分析错误,方言不处理。

SR 原状(127.0.0.1:9030):`date'2026-11-12' - 7`=20261105.0、`+ 7`=20261119.0、`- date'2026-11-01'`=11.0;`current_date - 7` 同错,谓词是 `CAST(dt AS DOUBLE) >= 2.0261105E7`,`partitions=3/3`。

### 8.2 实现与取舍

- **标记在 `ArithmeticExpr` 上,不在计划里**:Spark 方言的 `+ - * / % div`(含 `-x` 的 `-1 * x`)在解析期由 `SparkExprBuilder.sparkArithmetic` 打标记——`ArithmeticExpr` 加一个不透明字段 `dialectContext`(放 `SparkSemantics`;`ArithmeticExpr` 在 fe-parser,不能引用 fe-core 的类,所以字段类型是 `Object`),拷贝构造带上,不进 `equals`/`hashCode`,不影响 CSE 与 SQL 文本。位运算与移位、`||`、`INTERVAL` 路径不打标。
- **分析期只对有标记的节点做类型判断**:`ExpressionAnalyzer.bottomUpAnalyze` 在子节点分析完、`visitor.visit` 之前,对有标记的 `ArithmeticExpr` 调 `SparkFunctionRewriter.rewriteArithmetic`。没有 DATE/TIMESTAMP 操作数时返回 null,走原来的分析路径,**节点与计划完全不变**(见 8.3 的对比);有则返回替换节点(根节点替换的机制已有,用于 struct 下标与 `current_user` 回退)。取舍:不在 `visitArithmeticExpr` 里判断,因为那里已经按 StarRocks 的规则给操作数加隐式转换;不在解析期猜类型,因为列类型要分析期才知道;不给所有 Spark 算术都包一层函数,因为那会改变所有算术的计划与视图文本。
- **复用现有映射**:`SparkDateTimeFunctions.dateAdd/dateSub`(原 `date_add`/`date_sub` 规则里的模板,抽成包内静态方法,规则改为调用它们),所以 `dt - 7` 与 `date_sub(dt, 7)` 分析后逐字相同(测试断言)。
- **类型判定表**:见 8.1;实现在 `rewriteDateAdd`/`rewriteDateSubtract`/`rewriteArithmetic`。错误文本取 Spark 实测原文的错误类和参数句,按版本分措辞;表达式用 SR 的 SQL 文本写(`CAST(7 AS BIGINT)`、``` `test`.`tdm`.`dt` ```),类型名换成 Spark 的(`BIGINT`、`DECIMAL(10,0)`、字符串在日期加减里写 `DOUBLE`)。interval 形式统一报 `Spark interval result is not supported yet: <表达式 SQL>`,没有静默数字。
- **列名**:Spark 对重写后的日期加减命名为函数形式。`SparkOutputNaming.getAdditiveOperands` 在解析期取顶层 `a + b`/`a - b` 的两个操作数渲染文本存进 `SelectListItem`;分析期重写时在原 `ArithmeticExpr` 上记下函数名和是否交换了操作数(`n + date`),`SelectAnalyzer` 据此命名为 `date_sub(dt, 7)`、`date_add(dt, 7)`。**局限**:只处理顶层;嵌套的内层(`dt - 7 - 3`)Spark 命名为 `date_sub(date_sub(dt, 7), 3)`,草稿命名为 `date_sub((dt - 7), 3)`(以 `date_sub(` 开头,测试只断言这个);表达式里更深处的名字不影响结果值。
- **视图**:分析后的 AST 已是 `CAST(days_sub(dt, 7) AS DATE)`,`SHOW CREATE VIEW`/`getInlineViewDef` 里是函数(与 `date_sub` 写法建的视图定义逐字相同,测试断言),视图用 StarRocks 方言重新解析,不再依赖版本。因为 4.2 的 `date + NULL` 与 3.5 不同,视图里 3.5 建的含 `days_add(`,4.2 建的是 `CAST(NULL AS DATETIME)`,各自固化。

### 8.3 测试(`SparkDateArithmeticTest`,12 个)与证明

- 覆盖:`date ± TINYINT/SMALLINT/INT/列/负数/CAST`、`n + date`、嵌套、`CAST(NULL AS INT)`,两版的 `date_add/date_sub` 等价(AST 文本与函数写法逐字相同);列名;未定型 NULL 的版本差异;`date ±` BIGINT/DECIMAL/DOUBLE/FLOAT/字符串/BOOLEAN/DATE/TIMESTAMP 的错误类、函数名、措辞与 `has the type`(两版、两种操作数顺序);`n - date`、`ts ± n`、`ts + ts` 的错误;`* / % div` 与取负的错误;interval 形式(`date - date`、`date - ts`、`ts - date`、`ts - ts`、`NULL - date/ts`、`ts - NULL`、`'7' - date`、`s - dt`)报名;非日期算术仍是 `ArithmeticExpr`;分区裁剪;视图。
- **红**:把分析钩子关掉(即改前的行为,只剩解析期标记)跑:12 个里 11 个失败,通过的 1 个是"非日期算术不变"的护栏。**绿**:12/12;Spark 方言全部测试类加 `DistinctAggGuardTest` 410/410,`SparkStatementInsertTest` 单独 10/10。
- **撤改**:把 `date - date` 的 interval 报错改成返回 null(落回数字) → `testIntervalResultsAreRejectedByName` 失败;`date_add`/`date_sub` 对调 → 5 个失败;`n + date` 不交换操作数 → 5 个失败。
- **EXPLAIN 前后对比(非日期算术逐字不变)**:临时测试(不进补丁)在分区表上转储 15 条查询(`v + 1`、`v - 2`、`v * 3`、`v / 4`、`v % 5`、`-v`、`w - v * 2`、CSE 式的 `v + 1 + 1`、`d + 1`、`s + 1`(字符串)、位运算、`sum(v + w) group by v - 1 having …`、带 `year(dt) + 1`/`datediff(…) + 1` 的日期函数、`dt = date_sub(current_date, 7)`、`1 + 2` 常量、子查询里的 `a + b`)和两条 `CREATE VIEW` 的定义文本,钩子关闭与开启各转储一次,去掉 tablet id 后 `diff` **完全相同**。
- **分区裁剪**:`dt >= current_date - 7`:改前 `PREDICATES: CAST(1: dt AS DOUBLE) >= 2.0261105E7`,`partitions=3/3`;改后 `PREDICATES: 1: dt >= '2026-11-05'`,`partitions=2/3`;`where dt = current_date - 7` 改后 `PREDICATES: 1: dt = '2026-11-05'`,`partitions=1/3`。测试断言这些计划与 `date_sub(current_date, 7)`、`1 + current_date` 与 `date_add(current_date, 1)` 的计划逐字相同。

### 8.4 仍存在的

- 嵌套日期表达式的无别名列名只有最外层是函数形式(见 8.2)。
- 日期加减的整数溢出(`date + 2147483647`)是 Spark 的运行期异常,SR 的 `days_add` 返回 NULL,不处理。
- `date_add(date, x)` 函数写法本身不做第二个参数的类型检查(规则里只是模板),`date_add(d, 7.5)` 在 SR 里不报错而 Spark 报 `DATATYPE_MISMATCH`;只有运算符写法按 Spark 报错。要补的话在 `date_add`/`date_sub` 的分析期改写里加同样的参数类型检查。
- lambda 体内的日期算术不走这条分析钩子(与第 3.3 节同一局限)。
- 工具侧新增探针文件 `tools/spark-compat/diff/probes/v42_date_arithmetic.sql`(18 条,含错误与 interval 形式),未跑 harness。
