# 第 24 批调查与实现:size(array/map 构造器) 只在 Spark 会折叠时才折叠

审计代理 2026-12-17 写。施工说明 `batch24-size-constructor.md` 第 3、4 节(调查 + 实现一次完成)。

**现行方案见第 13 节(分析期按真实类型判断，人定见施工说明第 6 节、提交 `8b7f9a5c68d`)。** 第 1–12 节是第一版(解析期判定)
的调查与实现记录，保留为历史:第 2、3 节的 Spark 实测与源码仍然有效;第 4–11 节的解析期判定表、已知差异 D1–D7、改动明细、
实施者清单与人定事项已被第 13 节取代，实施者只按第 13 节执行。
树 `sr-worktrees/port41`,分支 `feature/spark-sql-dialect-4.1`,基线 HEAD `0d3d24f0a83`。没有编译，没有提交，没有碰 hpdev,
没有 push;集群只读，只在临时库 `b24tmp` 建过表，用完已 `drop database b24tmp force`(`show databases like 'b24tmp'` 为空)。

证据来源:
- 本机 Spark 3.5.2(JDK 17)与 4.2.0(JDK 21)`spark-sql --master local[2] -S -f`,附录 A 的命令加
  `--conf spark.driver.host=127.0.0.1 --conf spark.driver.bindAddress=127.0.0.1`(本机负载高时不加会丢心跳卡住),外加
  `timeout 600`。数据是本地 parquet 表(`create table ... using parquet as select ...`),不是 VALUES 视图(见附录 B)。
  每个版本分别跑 `spark.sql.ansi.enabled=false/true`。
- 集群 200.100.152.126:9030:临时库 `b24tmp`,表结构与 T 文件的 `t24` 相同;现状(HEAD 上的第 16 批代码)逐条跑过。
- Spark 源码:3.5.2 用 `onedata-worktrees/spark-src-3.5.2`,4.2.0 用 `spark-oss-base` 的 tag `v4.2.0`(`git show v4.2.0:...`)。
- 标 **[实测]** 是跑出来的,**[代码]** 是读源码,**[推断]** 没有直接证据,**未实测** 是依赖本批新代码、本机测不了的期望。

## 1 结论摘要

1. Spark 3.5.2 与 4.2.0 规则相同 **[代码]**:`ConstantFolding` 里 `case Size(c: CreateArray|CreateMap, _) if
   c.children.forall(hasNoSideEffect)`;`hasNoSideEffect` = Attribute、Literal、非 ANSI 的 Cast(子节点也满足)、确定性的
   `NoThrow`(子节点也满足)。实现 `NoThrow` 的只有 `CreateArray`、`CreateMap`、`CreateNamedStruct` 三个。
2. 实测还发现两条施工说明没写到、会改变结果的 Spark 行为 **[实测]**:
   - `NullPropagation` 在 `ConstantFolding` 之前把 `CAST(NULL AS t)`(含类型转换加的)变成字面量，所以 ANSI 下
     `size(map(cast(null as int), 1))` 仍是 1,`size(map(d, 1, null, 2))` 仍是 2。
   - 规则不成立时，若整个 size 是常量，就整体求值(重复键报错);若读到列,`ConstantFolding` 先把常量子式算成字面量，
     批次的下一轮再试规则。所以 ANSI 下 `size(map(d, 1, d, 2.0))` 是 2(值上的 CAST 落在常量上，被算掉了),而
     `size(map(1, 'a', 1L, 'b'))` 报 `DUPLICATED_MAP_KEY`(全常量，整体求值)。`explain extended` 证据见第 2.3 节。
3. SR 现状(第 16 批):所有构造器都折叠，表 2.1 里 Spark 报错的 18 类在 SR 全返回个数 **[实测]**。
4. 不折叠时 SR 现有路径已经对:`select map(d + 0, 1, d + 0, 2)` 现状就报
   `[DUPLICATED_MAP_KEY] Duplicate map key 0.0 was found, ...`,与 Spark 文本一致 **[实测]**;所以 size 不折叠后走
   `spark_map_from_arrays` 自然报错，不需要改报错路径。
5. 修法：新类 `SparkConstructorSize`,在解析期按 Spark 规则判定;解析期不知道列类型，凡判断不了的一律不折叠。剩下 6 类已知差异
   (第 6 节),其中两类会让现有 harness 探针在 ANSI 下变成不一致(第 6 节 D1、D7),需人定是否接受或再做分析期判定(第 11 节)。

## 2 Spark 两版本实测

### 2.1 T 文件里的查询(t24 一行:d 0.0、i 0、l 0、s 'a'、f 0.0、st {a: 0})

两版本结果完全相同，下表一行代表 3.5.2 与 4.2.0 **[实测]**(原始输出在会话 scratchpad `o3_35.raw`、`o3_42.raw`,不入库)。
"DUP x" 即 `[DUPLICATED_MAP_KEY] Duplicate map key x`。

| 探针 | 查询 | ansi=false | ansi=true |
|---|---|---|---|
| b24_col | `size(map(d,1,d,2)), cardinality(map(d,1,d,2)), size(array(d,d,d))` | 2 2 3 | 2 2 3 |
| b24_add | `size(map(d + 0, 1, d + 0, 2))` | DUP 0.0 | DUP 0.0 |
| b24_card_add | `cardinality(map(d + 0, 1, d + 0, 2))` | DUP 0.0 | DUP 0.0 |
| b24_neg_col | `size(map(-d, 1, -d, 2))` | DUP -0.0 | DUP -0.0 |
| b24_abs | `size(map(abs(i), 1, abs(i), 2))` | DUP 0 | DUP 0 |
| b24_nested_arr_map | `size(array(map(d, 1, d, 2)))` | 1 | 1 |
| b24_nested_arr_map_add | `size(array(map(d + 0, 1, d + 0, 2)))` | DUP 0.0 | DUP 0.0 |
| b24_lit | `size(map(1,'a',1,'b')), size(array(map(1,1,1,2))), size(map(cast(null as int),1)), size(map(-1,'a',-1,'b'))` | 2 1 1 2 | 2 1 1 2 |
| b24_lit_add | `size(map(1 + 1, 'a', 2, 'b'))` | DUP 2 | DUP 2 |
| b24_struct | `size(map(named_struct('a', d),1,named_struct('a', d),2)), size(map(struct(d),1,struct(d),2))` | 2 2 | 2 2 |
| b24_null_key | `size(map(d, 1, null, 2))` | 2 | 2 |
| b24_arr | `size(array(d + 0, d))` | 2 | 2 |
| b24_values_mixed | `size(map(d, 1, d, 2.0))` | 2 | 2 |
| b24_struct_field | `size(map(st.a, 1, st.a, 2))` | DUP 0 | DUP 0 |
| b24_casts(只 legacy) | `cast(i as double)`、`map(i,1,l,2)`、`map(i,1,0.0D,2)`、`map(f,1,d,2)`、`map(1,'a',1L,'b')`、`map(1.0,'a',1.00,'b')`、`array(cast(s as int))`、`array(i / 0)` | 2 2 2 2 2 2 1 1 | — |
| b24_explicit_cast | `size(map(cast(i as double), 1, d, 2))` | (同上 2) | DUP 0.0 |
| b24_implicit_int_bigint | `size(map(i, 1, l, 2))` | 2 | DUP 0 |
| b24_implicit_int_double_lit | `size(map(i, 1, 0.0D, 2))` | 2 | DUP 0.0 |
| b24_float_double | `size(map(f, 1, d, 2))` | 2 | DUP 0.0 |
| b24_lit_int_bigint | `size(map(1, 'a', 1L, 'b'))` | 2 | DUP 1 |
| b24_lit_dec | `size(map(1.0, 'a', 1.00, 'b'))` | 2 | DUP 1.00 |
| b24_arr_cast_str | `size(array(cast(s as int)))` | 1 | CAST_INVALID_INPUT |
| b24_arr_div | `size(array(i / 0))` | 1 | DIVIDE_BY_ZERO |
| b24_col_lit | `size(map(i, 'a', 0, 'b'))` | 2 | 2 |
| b24_arith_const | `size(map(d, 1, d, 1 + 1))` | 2 | 2 |
| b24_qualified | `size(map(t24.d, 1, t24.d, 2))` | 2 | 2 |
| b24_subq_add | `size(map(z, 1, 0.0D, 2)) from (select d + 0 z ...)` | DUP 0.0 | DUP 0.0 |
| b24_coalesce | `size(map(coalesce(d), 1, coalesce(d), 2))` | 2 | 2 |
| b24_col_negzero_lit(只 4.2 ANSI 段) | `size(map(d, 1, -0.0D, 2))` | — | 2 |

### 2.2 其余实测(探针 p01–p45 与补测，两版本相同)

| 查询 | ansi=false | ansi=true | 说明 |
|---|---|---|---|
| `size(map(current_date(),1,current_date(),2))` | 2 | 2 | ComputeCurrentTime 在折叠前换成字面量 |
| `size(array(rand()))` | 1 | 1 | 非确定，照常建 |
| `size(map(i, 1, cast(null as int), 2))` | 2 | 2 | NullPropagation |
| `size(map(try_cast(i as double), 1, d, 2))` | 2 | DUP 0.0 | try_cast 也是 Cast |
| `size(map(double(i), 1, d, 2))` | 2 | DUP 0.0 | |
| `size(map(dc, 1, 1.5, 2))`(dc DECIMAL(18,4)=1.5) | 2 | 2 | 常量上的 CAST 先算掉 |
| `size(map(array(d),1,array(d),2))` | 2 | 2 | |
| `size(map(array(i),1,array(l),2))` | 2 | DUP | 列上有 CAST |
| `size(map(sm, 'a', 0, 'b'))`(sm SMALLINT) | 2 | DUP 0 | 与 INT 列对照：列被加 CAST |
| `size(map(d, 1, d, 2147483647 + 1))` | 2 | ARITHMETIC_OVERFLOW | ANSI 常量子式先求值，溢出即报错 |
| `size(array(1 + 1, 2))` | — | 2 | |
| `size(map(1, 'a', 1.0, 'b'))` | — | DUP | 全常量、类型不同 |
| `size(map(d, 1, d, 2L))`、`(d, 1, d, 1.5D)` | — | 2、2 | |
| `size(map(d, i, d, l))` | — | DUP | 值列 INT/BIGINT,列被加 CAST |
| `size(map(i, 'a', null, 'b'))` | — | 2 | |
| `size(map(i, 'a', l, 'b', cast(null as bigint), 'c'))` | — | DUP | |

### 2.3 计划证据(3.5.2,ANSI,`explain extended select size(map(d, 1, d, 2.0)) from pq`)

```
== Analyzed Logical Plan ==
Project [size(map(d#18, cast(1 as decimal(11,1)), d#18, cast(2.0 as decimal(11,1))), false) AS ...]
== Optimized Logical Plan ==
Project [2 AS size(map(d, 1, d, 2.0))#25]
```

分析后的计划里值上有 CAST(ANSI 下不算无副作用),优化后仍是常量 2:第一轮 `ConstantFolding` 走 `case other =>
other.mapChildren(constantFolding)` 把 `cast(1 as decimal)` 算成字面量，第二轮 `Size` 规则成立。

## 3 Spark 规则与源码位置

- 3.5.2:`sql/catalyst/src/main/scala/org/apache/spark/sql/catalyst/optimizer/expressions.scala` 第 52–58 行
  `hasNoSideEffect`,第 71–74 行两条 `Size` 规则;第 76–91 行先整体 `foldable` 求值、否则 `mapChildren` 递归。
- 4.2.0(tag `v4.2.0`):同文件第 55–61 行、第 87–90 行;`tryFold` 第 63–74 行，非条件分支里的异常照常抛出;
  `case other` 递归后若变成 foldable 再 `tryFold`。
- `NoThrow`:`expressions/complexTypeCreator.scala`,3.5.2 第 48 行定义,`CreateArray` 第 63 行、`CreateMap` 第 185 行、
  `CreateNamedStruct` 第 437 行;4.2.0 第 51、66、190、450 行。两个版本的 catalyst 里没有别的 `NoThrow` 实现(全树 rg)。
- `NullPropagation`(`Cast` 是 `NullIntolerant`,子节点是 NULL 字面量即换成 NULL 字面量)与 `CollapseProject` 排在
  `ConstantFolding` 之前，同在 operator optimization 批次 **[代码]**(行号未逐一核对，结论以 2.1、2.2 实测为准)。

## 4 SR 侧判定表(`SparkConstructorSize`,解析期)(第一版，已被第 13 节取代)

解析期拿到的是 Spark AST 翻译后的 SR 表达式，没有类型。规则分两步：先按原样判定;不成立且构造器里有列引用时，把"安全常量"
当字面量再判定一次(对应 Spark 第二轮)。

| SR 表达式 | 原样判定 | 第二轮(含列时) | 对应 Spark |
|---|---|---|---|
| `SlotRef`,单段名、不是 current_date 之类的回退名 | 是 | 是 | Attribute |
| `SlotRef`,多段名(`t.c` 或 `s.f`) | 否 | 否 | Attribute 或 GetStructField,解析期分不清 |
| `SlotRef` 带回退(不带括号的 current_date 等) | 否 | 否 | 拿不准 |
| `LiteralExpr`(含 `-1`、`-0.0D`、`date'…'`,语法里负号属于字面量) | 是 | 是 | Literal |
| `CastExpr` 套 `NullLiteral`(可嵌套) | 是 | 是 | NullPropagation 后的 Literal |
| `CastExpr` / `spark_cast_*_source` / `spark_cast_string_source` 标记(含 try_cast) | 非 ANSI:看子节点;ANSI:否 | 同左 | Cast |
| `ArrayExpr`、`MapExpr`、`named_struct`(含 `struct(...)`) | 看全部子节点;ANSI 另做类型键检查 | 同左;不含列的 `map` 常量为否(求值可能报重复键) | CreateArray/CreateMap/CreateNamedStruct |
| `ArithmeticExpr`(含一元负号) | 否 | 非 ANSI 且子节点全是安全常量时是 | 非 ANSI 算术不抛错;ANSI 可能溢出 |
| 其他 `FunctionCallExpr`(abs、coalesce、current_date()、rand…)、CASE、子查询等 | 否 | 否 | 拿不准一律不折叠 |

ANSI 下的类型键检查(代替 Spark 类型转换加不加 CAST 的判断):数组元素、map 的键、map 的值三组，各组成员的"类型键"必须相同。
类型键：列 = 列名;字面量 = 解析期类型(解析器已按 Spark 定字面量类型;DECIMAL 按 Spark 的 precision/scale;字符串统一为 string);
`NULL` 字面量与任何键相容;`CAST(NULL AS t)` = t;构造器 = 各部分的键。第二轮里安全常量的键是"常量",只与"常量"相容，
与列不相容(常量可能把列的类型拉宽，使列被加 CAST,见 2.2 的 SMALLINT 对照)。

## 5 SR 侧：现状实测与新代码期望(第一版，已被第 13 节取代)

现状(HEAD `0d3d24f0a83` 集群，两版本、两种 ANSI)**[实测]**:T 文件里所有 size 行都返回个数(2、1、3 等),包括 Spark 报错的
b24_add、b24_neg_col、b24_abs、b24_nested_arr_map_add、b24_lit_add、b24_struct_field、b24_subq_add,以及 ANSI 下的
b24_explicit_cast 等 8 行;原生对照行 `cardinality(map{d + 0: 1, d + 0: 2}), cardinality(map{d: 1, d: 2})` 是 `1 1`。

新代码下的期望(**全部未实测**,实施者录 R 后逐条核对):
- 判定为折叠的行：与 Spark 相同的个数(SR 现状已返回这些个数，所以值本身已实测，只有"仍然折叠"这一点未实测)。
- 判定为构造的行：报错文本以 SR 现状对 `map(...)` 本身的实测为准，键的写法与 Spark 相同:
  `map(d + 0, 1, d + 0, 2)` → `[DUPLICATED_MAP_KEY] Duplicate map key 0.0 was found, ...`;`map(-d, …)` → `-0.0`;
  `map(abs(i), …)`、`map(i, 1, l, 2)` → `0`;`map(1, 'a', 1L, 'b')` → `1`;`map(1.0, 'a', 1.00, 'b')` → `1.00`;
  `map(d, 1, null, 2)` → `[NULL_MAP_KEY] Cannot use null as map key.`(只在不折叠时出现，本批 T 里它折叠);
  ANSI 下 `array(i / 0)` → `[DIVIDE_BY_ZERO] Division by zero`,`array(cast(s as int))` →
  `[CAST_INVALID_INPUT] The value 'a' of the type "STRING" cannot be cast to "INT" because it is malformed`。
  `size(map(st.a, …))`、`size(map(coalesce(d), …))` 的报错文本 SR 没有单独实测(推断为 `Duplicate map key 0`、`0.0`)。

## 6 已知差异(SR 构造并报错、Spark 返回个数，除 D5 外)(第一版，已被第 13 节取代)

| 编号 | 情形 | 例子 | 模式 | 影响现有探针 |
|---|---|---|---|---|
| D1 | 列旁边有不同或未知类型的元素(解析期不知道列类型) | `size(map(i, 'a', 0, 'b'))`,Spark 对 INT 列是 2、对 SMALLINT 列报错 | ANSI | **b16_size_constructor**(两版本 ANSI),b24_col_lit |
| D2 | ANSI 下列旁边的常量算术(可能溢出，没当成安全常量) | `size(map(d, 1, d, 1 + 1))` | ANSI | b24_arith_const |
| D3 | 多段列名 `t.c` | `size(map(t24.d, 1, t24.d, 2))` | 两种 | b24_qualified |
| D4 | Spark 在折叠前改写掉的函数 | `current_date()`、`coalesce(d)`、不带括号的 current_date | 两种 | T 里 b24_coalesce;current_date 的报错文本含当天日期，不进 T |
| D5 | 子查询或视图的列被 Spark 的 CollapseProject 并进来(反方向:Spark 报错,SR 返回个数) | `size(map(z, 1, 0.0D, 2)) from (select d + 0 z ...)` | 两种 | b24_subq_add |
| D6 | ANSI 下 `-0.0D` 与 DOUBLE 列(4.2 构造时 -0.0 与 0.0 是同一个键) | `size(map(d, 1, -0.0D, 2))` | 4.2 ANSI | T 的 b24_col_negzero_lit |
| D7 | 同 D1:`size(map(f, 1, 0.0D, 2))` 在 4.2 ANSI 构造时 -0.0 与 0.0 重复 | b16 的 `size(map(f, 1, 0.0D, 2))`(id = 2) | 4.2 ANSI | **b16_map_column_key**(4.2 ANSI) |

D1–D4、D6、D7 都是"不折叠方向",结果只在键重复或为 NULL 时不同，且是报错而不是静默错值;D5 是静默返回个数，与第 16 批遗留的
`b16_mget_subquery`(已在 allowlist)同根。

## 7 改动明细(第一版，已被第 13 节取代)

| 文件 | 项 | 内容 |
|---|---|---|
| `fe/.../spark/function/SparkConstructorSize.java`(新) | W1–W5 | `folds(arg, ansi)`:原样判定，不成立且含列时第二轮(W3);`hasNoSideEffect`(ANSI 类型键检查 W2);`isSafeConstant`;`isNullCast`(W4);`typeKey`/`commonKey`(NULL 相容 W5);`CAST_MARKERS` |
| `fe/.../spark/function/SparkCollectionFunctions.java` | W1 | `constructorSize` 只在 `SparkConstructorSize.folds` 为真时返回个数，否则返回 null(size 走原 Spark 调用、cardinality 走 `sparkFn("size")`);注释更新;加 `SparkSemantics` import |
| `fe/.../spark/SparkB24SizeConstructorTest.java`(新) | — | 5 条(第 8 节) |
| `test/sql/test_spark_b24_size_constructor/T`(新) | — | 3.5/4.2 × ansi 关/开四段，共 95 条 Spark 查询 + 原生对照 1 条;R 由实施者录 |
| `tools/spark-compat/diff/probes/b24_size_constructor.sql`(新) | — | 23 条 `b24_*`,diff_t id = 1(f 0.0、g 0,集群已核对) |
| `plan-audit/toggle-fixes-w.py`(新) | — | W1–W5,只有前端项 |
| `cycle/cycle.sh` | — | `revert` 认 W 项(正则、witems、off/on 各一行),同步前缀加 `w`,注释两行 |
| `docs/en/sql-reference/Spark_sql_dialect.md` | — | map 一段里 size/cardinality 的说明改为折叠条件，并列出已知差异 |

没有改:`SparkB16LeftoversTest`(它的 6 条在新规则下仍折叠，逐条核对过，见第 8 节)、`function_status.csv`(size 行的说明仍写
"constructor is its element count",只是说明文字，留给需求负责人决定是否顺手改)。

## 8 测试(第一版，已被第 13 节取代)

| 层 | 用例 | 覆盖 |
|---|---|---|
| FE | `testSideEffectFreeElementsFold` | 列、cardinality、字面量、负数字面量、日期字面量、`CAST(NULL)`、NULL 键、嵌套构造器、struct、空数组;两版本 × ANSI 关/开 |
| FE | `testComputedElementsBuildTheConstructor` | `+`、一元负号、函数、嵌套计算、全常量计算、rand、多段名;断言输出不是字面量且含 `array_length(` 或 `map_size(spark_map_from_arrays(` |
| FE | `testCastsFoldOutsideAnsiOnly` | 显式 CAST、try_cast、字符串转 INT 的标记、无效字符串常量 |
| FE | `testAnsiImplicitCasts` | INT/BIGINT 列、INT 列与 DOUBLE 常量、FLOAT/DOUBLE 列、INT/BIGINT 常量、DECIMAL 常量;`map(tf, 1, tf, 2.0)` 第二轮折叠 |
| FE | `testAnsiColumnNextToAConstantIsBuilt` | 已知差异 D1、D2 钉住现状 |
| test/sql | `test_spark_b24_size_constructor` | 端到端，期望是本机 Spark 实测 |
| harness | `b24_size_constructor.sql` | 两版本、legacy/ansi |

已有测试受影响处(读代码判断，未跑):
- `SparkB16LeftoversTest.testSizeOfAConstructorIsTheElementCount`:4.2 默认 ANSI 开;`map(tf,1,tf,2)` 同列、`map(0.0D,1,-0.0D,2)`
  同为 DOUBLE、`map(1,'a',1,'b')` 同为 INT、`map(cast(null as int),1)` 是 CAST(NULL)、`array(tc,tc,tc)`、`array()`,都仍折叠。
- `SparkVersionAlignmentTest`(`size(array(1))`)、`SparkOutputColumnNameTest`(`size(array(1, 2))`)、b18 的
  `typeof(size(array(1)))`/`typeof(size(map(1, 2)))`:字面量，仍折叠。
- `test_spark_b16_leftovers`:只跑 ansi 关，结果不变。
- harness ANSI:`b16_size_constructor`(两版本)与 `b16_map_column_key`(4.2)会变成不一致(D1、D7),按第 11 节人定处理。

## 9 实施者清单(第 24 批，构建名 b24fix)(第一版，已被第 13 节取代)

基线 HEAD `0d3d24f0a83`,改动见第 7 节。命令都在 dev03 上执行，目录为 `$PLAN`,只用固定入口。任何一步与期望不符，贴出原文并 STOP。

### 9.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。同步前缀内变化的文件:fe/ 3 个(SparkCollectionFunctions、新 SparkConstructorSize、新 SparkB24SizeConstructorTest)、
# toggle-fixes-w.py 1 个
```

### 9.2 fe-ut(绿)

```bash
./cycle/cycle.sh fe-ut "SparkB24SizeConstructorTest,SparkB16LeftoversTest,SparkVersionAlignmentTest,SparkOutputColumnNameTest,SparkB22ArraySetsTest,SparkFunctionSemanticsTest,SparkFunctionTest" b24-fe-green
# 期望：全部通过。不存在的类名从列表里去掉，不要替换
# STOP:编译失败(贴前 30 行，不要自己改代码);任何失败
```

### 9.3 revert(先红)

```bash
./cycle/cycle.sh revert SparkB24SizeConstructorTest W1
./cycle/cycle.sh revert SparkB24SizeConstructorTest W2
./cycle/cycle.sh revert SparkB24SizeConstructorTest W3
./cycle/cycle.sh revert SparkB24SizeConstructorTest W4
./cycle/cycle.sh revert SparkB24SizeConstructorTest W5
# 期望：每条都是 RED;各项预期变红的方法见 toggle-fixes-w.py 文档串
# STOP:NOT RED;REVERTED 残留;toggle 失败
```

### 9.4 checkstyle

```bash
./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations
```

### 9.5 构建与部署

```bash
./cycle/cycle.sh build b24fix
# 期望：三个 sha 前缀;只有 fe-core 有变化(没有 BE 改动)
```

部署前先告诉需求负责人，等回复"同意部署 b24fix"后再:

```bash
./cycle/cycle.sh deploy b24fix
./cycle/cycle.sh status
# 期望：集群 sha 与 stage/b24fix 一致，进程启动时间晚于制品时间
```

### 9.6 test/sql 与 harness

```bash
./cycle/cycle.sh sql-record sql/test_spark_b24_size_constructor
./cycle/cycle.sh sql sql/test_spark_b24_size_constructor
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b22_array_sets
```

核对要求:
- 新用例：逐条把 R 和 T 注释里的期望对照。"error X" 对应 R 里的 `[X]`;"known difference: SR …" 的条目按 SR 一侧核对。
  不一致的条目不要改 T,也不要改 R,贴出来 STOP。
  - 原生对照末行应为 `1 1`。
  - 4.2 ANSI 段末尾的 b24_col_negzero_lit 应报 `Duplicate map key -0.0`(已知差异 D6)。
- 其余用例应通过。
- harness:按第 21 批的做法跑 `b24_size_constructor.sql` 与 `b16_leftovers.sql`,两个版本、legacy/ansi 都要跑。
  - legacy:`b24_qualified`、`b24_subq_add` 预期不一致(D3、D5),其余 `b24_*` 应一致。
  - ansi:另有 `b24_col_lit`、`b24_arith_const`(D1、D2)和 `b16_size_constructor`(两版本,D1)、`b16_map_column_key`(只 4.2,D7)
    预期不一致。按第 11 节人定的结果处理;人定之前不要加 allowlist 行，贴出不一致清单 STOP。

### 9.7 停在拆分提交之前

写 `progress-b24.md`,等需求负责人审查放行。

## 10 拆分提交建议(第一版，已被第 13 节取代)

1. `[BugFix] Spark dialect: size of an array/map constructor folds only when Spark folds it (FE)`:
   `SparkConstructorSize.java`、`SparkCollectionFunctions.java`、`SparkB24SizeConstructorTest.java`。
2. `[UT] SQL test and harness probes for the size of a Spark constructor`:`test/sql/test_spark_b24_size_constructor`、
   `b24_size_constructor.sql`、allowlist 行(若人定加)。
3. `[Doc] Spark dialect: when the size of a constructor is folded`:`Spark_sql_dialect.md`。
4. 审计材料:`toggle-fixes-w.py`、`cycle.sh`、本报告。

## 11 需人定(第一版，已被第 13 节取代)

1. **ANSI 下"列旁边有常量"(D1、D7)怎么办**。现做法(推荐先接受):解析期不知道列类型，按"拿不准不折叠"构造，结果只在键重复或为
   NULL 时变成报错;代价是 harness 的 `b16_size_constructor`(3.5/4.2 ANSI)、`b16_map_column_key`(4.2 ANSI)要加 allowlist 行。
   另一方案：在分析期补判，在 `SparkExpressionAnalysis.analyzeMap/analyzeArray` 知道类型后记录"列上是否被加了 CAST",再由 size
   的分析期改写决定折叠;能消掉 D1、D6、D7,但要在构造器被改写成 `spark_map_from_arrays` 之前把结论带过去，改动面大，本批没做。
2. 其余已知差异(D2–D5)是否按第 6 节写进文档并加 allowlist 行接受(文档已按接受写好)。

## 12 自查(第一版，已被第 13 节取代)

- Java:三个文件无未用 import,import 顺序为 `com.starrocks.*`、空行、`java.*`(测试类为 `com.starrocks.*`、`org.junit.*`、空行、
  `java.*`),行长都不超过 120(awk 检查),新类只有一个类级 javadoc,方法 javadoc 不重复。没有编译过。
- `toggle-fixes-w.py`:全量 off/on 往返、逐项 off/on 往返后 `SparkConstructorSize.java` 的 sha256 不变;重复 off/on 跳过;无 REVERTED 残留。
  没有为"ANSI 下 CAST 不算无副作用"单设一项：在 ANSI 下 CAST 的类型键未知,W2 也会让它构造，单撤这一处不会变红。
- `bash -n cycle.sh` 通过。
- T 文件只有 `--` 注释、`set`、建表、插入、查询、删表行;T 里每条 Spark 查询都在本机 3.5.2 与 4.2.0 上按 T 的分段跑过
  (表换成同值的 parquet 表),结果与注释一致(第 2.1 节)。
- 探针文件的查询与 T 同形，只是表换成 diff_t id = 1(f 0.0、g 0),探针本身没有在 Spark 上跑(harness 在本机会卡在 Spark 启动)。


## 13 现行方案：分析期按真实类型判断(2026-12-17 返工，人定见施工说明第 6 节)

审计代理在第一版的工作树改动上返工。没有编译，没有提交，没有碰 hpdev;集群只在临时库 `b24tmp` 建表实测，用完已
`drop database b24tmp force`(`show databases like 'b24tmp'` 为空)。

### 13.1 挂点和理由

- **解析期**(`SparkCollectionFunctions` 的 `size`、`cardinality` 规则):参数是 `array(...)`/`map(...)` 构造器时，照常返回 Spark
  的 `size` 调用，同时 `SparkConstructorSize.defer(call, 构造器)` 把**写下的构造器复制一份**,存进按调用对象索引的弱键表(与
  `SparkFunctionRewriter.MAP_CONSTRUCTORS` 同法)。不再在解析期折叠。
- **分析期**(`SparkDialectHooks.beforeVisit` 里 Spark 函数调用那一段，紧跟 `typeof` 的处理之后):`SparkConstructorSize.fold(call,
  bridge::analyzeBottomUp)`。这时 size 的子节点已分析完、size 自己的 visit 还没跑;查到写下的构造器，就用 bridge 在同一作用域里
  分析它各部分的**副本**,拿到列的真实类型、列名是否解析成列(还是结构体字段、还是不带括号的 current_date)、函数的类型，然后
  按 Spark 的步骤判定;折叠时返回已分析的 INT 字面量替换整个调用，否则返回 null,走原有的 `rewriteSize`
  (`map_size(spark_map_from_arrays(...))` / `array_length`),重复键照现有路径报错。
- 理由:
  1. Spark 方言专属：钩子只在 `isSparkExpr` 为真的 Spark 调用上跑，原生方言既不会进 `defer`,也不会进这个钩子;没有改任何原生文件
     (`SparkDialectHooks` 本来就是 Spark 包里的钩子集中处，第 5a 批的约定)。
  2. 为什么不直接看分析后的构造器：分析后 map 已改写成 `spark_map_from_arrays`,显式 CAST 也已改写成十几种 `spark_string_to_*`、
     `spark_cast_integral`、`coalesce` 标记等形态，常量 CAST 还可能已折成字面量，分不清"写的是什么"。所以结构取写下的副本，类型取
     分析结果，两者合起来才能照 Spark 的规则判定。
  3. 为什么不在 `analyzeMap/analyzeArray` 判定：那时还不知道父节点是不是 size,而且 map 随后被替换成新调用，结论要跨节点传递。
- 退路：调用在解析之后被复制过(弱键表查不到)、构造器里有本类不认识的部分(CASE、子查询、聚合、lambda、其他函数)、或某部分的
  副本单独分析失败，都返回 null,即构造。构造与 Spark 只在"Spark 折叠、而构造会因重复键或 NULL 键报错"时不同，而且是报错而不是
  静默错值。

### 13.2 判定步骤(照 Spark 3.5.2/4.2.0 的顺序)

1. **建模**(写下的构造器 → Spark 优化器看到的样子):
   - 列：副本分析后是不带结构体字段路径的 `SlotRef` → 列(Attribute);带路径(`s.f`)→ 计算(GetStructField);`t.c` 解析成列。
   - 字面量;`CAST(NULL AS t)`、含 NULL 的算术 → NULL 字面量(NullPropagation);`coalesce/ifnull/nvl` 去掉 NULL 参数后只剩一个
     → 就是那个参数(NullPropagation);`current_date()`、`curdate()`、`current_timestamp()`、`now()`、`localtimestamp`、
     `current_timezone`、`current_user` 等 → 字面量(Finish Analysis 的 ComputeCurrentTime / ReplaceCurrentLike);不带括号的
     current_date 解析成函数时同样。
   - 显式 CAST(含 try_cast、`::`、解析期的 cast 标记)→ CAST 节点，类型取副本分析结果。
   - 构造器：取副本分析后的公共类型(数组元素、map 键、map 值三组);成员类型与公共类型不同(Spark 的 DataType 相等：字符串只有
     一种，DECIMAL 比 precision/scale)就套一个隐式 CAST(castIfNotSameType);NULL 成员套 CAST 后仍是 NULL 字面量。
2. **第一轮**:`hasNoSideEffect` — 列、字面量、NULL 是;CAST 只在非 ANSI 下且子节点满足;array/map/struct 看全部子节点;其余否。
   成立 → 折叠。
3. 不成立且**不读列** → Spark 把整个 size 当常量求值，重复键报错 → 构造(b24_lit_add、b24_lit_int_bigint)。
4. 不成立且**读列** → 模拟批次的后续轮次(最多 3 轮):
   - ConstantFolding:每个最大的常量子式求值成字面量。安全常量 = 字面量、NULL、常量的 array/struct;非 ANSI 下常量的 CAST 与
     算术也安全;ANSI 下 CAST 须是扩宽(同类型、转字符串、DATE→DATETIME、数值扩宽)或其值落在目标类型内，算术按 BigDecimal
     精确求值，整型越界、DECIMAL 超精度、除以零都算会报错。常量的 map 可能重复键，不安全。遇到不安全的常量子式，Spark 会求值它
     (报错就让查询失败),本类直接判"构造",构造时 SR 同样求值它(实测 ANSI 溢出报 `ARITHMETIC_OVERFLOW`,常量 map 报
     `DUPLICATED_MAP_KEY 1`,与 Spark 同类)。
   - SimplifyCasts:去掉"目标类型等于值类型"的 CAST(ANSI 下 `cast(d as double)` 之后成立，b24_simplify_cast)。
   - 再判 `hasNoSideEffect`,成立 → 折叠。

### 13.3 SR 侧判定表(分析期)

| 情形 | 例子 | 非 ANSI | ANSI | Spark 实测 |
|---|---|---|---|---|
| 列、同类型字面量、构造器嵌套 | `map(d,1,d,2)`、`map(i,'a',0,'b')`、`array(map(d,1,d,2))` | 折叠 | 折叠 | 2 / 2 / 1 |
| 多段列名 | `map(t24.d,1,t24.d,2)` | 折叠 | 折叠 | 2 |
| 结构体字段 | `map(st.a,1,st.a,2)` | 构造 | 构造 | DUP 0 |
| 列与 NULL 字面量 / `d + null` | `map(d,1,null,2)`、`map(d + null,1,0.0D,2)` | 折叠 | 折叠 | 2 |
| `coalesce(d)`、`coalesce(d, null)`、`nvl(d, null)` | | 折叠 | 折叠 | 2 |
| `current_date()`、`now()`、不带括号的 current_date | | 折叠 | 折叠 | 2 |
| 计算(+、一元负号、函数、CASE) | `map(d+0,…)`、`map(-d,…)`、`map(abs(i),…)` | 构造 | 构造 | DUP |
| 显式 CAST 改变类型 | `map(cast(i as double),1,d,2)` | 折叠 | 构造 | 2 / DUP 0.0 |
| 显式 CAST 不改变类型 | `map(cast(d as double),1,d,2)` | 折叠 | 折叠(SimplifyCasts) | 2 / 2 |
| 隐式 CAST 落在列上 | `map(i,1,l,2)`、`map(sm,'a',0,'b')`、`map(f,1,d,2)`、`map(i,1,0.0D,2)` | 折叠 | 构造 | 2 / DUP |
| 隐式 CAST 只落在常量上 | `map(d,1,d,2.0)`、`map(d,1,-0.0D,2)`(同为 DOUBLE,无 CAST) | 折叠 | 折叠 | 2 |
| 列旁的常量算术 / 常量 CAST | `map(d,1,d,1+1)`、`map(d,1,d,cast(1 as decimal(5,1)))` | 折叠 | 折叠 | 2 |
| 列旁会报错的常量 | `map(d,1,d,2147483647+1)` | 折叠 | 构造 | 2 / ARITHMETIC_OVERFLOW |
| 列旁的常量 map | `map(d, map(1+0,1,1,2))` | 构造 | 构造 | DUP 1 |
| 只有常量、类型不同 | `map(1,'a',1L,'b')`、`map(1.0,'a',1.00,'b')` | 折叠 | 构造 | 2 / DUP |
| 只有常量且要计算 | `map(1+1,'a',2,'b')` | 构造 | 构造 | DUP 2 |
| map 的键是构造器(struct/array/map),**解析期判定**(W9) | `map(struct(d),1,struct(d),2)`、`map(array(d),1,array(d),2)` | 折叠 | 折叠 | 2 / 2 |
| 同上，键的类型不一定相同或含计算 | `map(array(i),1,array(l),2)`、`map(named_struct('a',i),1,named_struct('a',0),2)`、`map(named_struct('a',d+0),…)` | 折叠 / 折叠 / 构造 | 构造 | 2,2,DUP / DUP,2,DUP |

### 13.4 第一版已知差异的处理

| 第一版编号 | 情形 | 现在 |
|---|---|---|
| D1、D7 | ANSI 下列旁边有常量(`b16_size_constructor` 的 `map(g,'a',0,'b')`、`b16_map_column_key` 的 `map(f,1,0.0D,2)`) | 消掉：按真实类型判断，同类型不加 CAST,折叠 |
| D2 | ANSI 下列旁的常量算术 | 消掉：精确求值，不溢出就折叠，溢出就构造(与 Spark 一样报错) |
| D3 | 多段列名 | 消掉：分析期知道 `t.c` 是列、`s.f` 是结构体字段 |
| D4 | current_date()、coalesce(d)、不带括号的 current_date | 消掉 |
| D6 | 4.2 ANSI 下 DOUBLE 列与 `-0.0D` | 消掉(同类型不加 CAST) |
| D5 | 子查询/视图的列被 CollapseProject 并入 | **仍是已知差异**(第 13.5 节) |

### 13.5 剩余差异

1. **D5**:子查询或视图里的计算列被 Spark 的 CollapseProject 并进 size(只用一次或廉价时并入),Spark 按并入后的表达式判定;
   SR 在分析期看到的是子查询的输出列，按列折叠。`size(map(z, 1, 0.0D, 2)) from (select d + 0 z ...)`:Spark 报
   `DUPLICATED_MAP_KEY 0.0`,SR 返回 2(静默，方向与其余差异相反;与已接受的 `b16_mget_subquery` 同根)。要做到需要在分析期把
   子查询输出列追到定义并照 CollapseProject 的条件(确定性、使用次数、是否廉价)判定，本批不做。T 的 b24_subq_add 记录它;harness
   探针里不放，免得加 allowlist。
2. **构造器作键的 map(第 13.13 节)**:SR 不支持复杂类型作 map 键，分析 map 就报 `Map key doesn't support type`,所以这类 size
   改在解析期按写下的元素判定。判不了(ANSI 下列旁边有常量、或键里有计算)时构造，报这个错，而 Spark 返回个数或报
   `DUPLICATED_MAP_KEY`:`map(named_struct('a',i),1,named_struct('a',0),2)` ANSI 下 Spark 是 2;`map(array(i),1,array(l),2)` ANSI 下
   Spark 报 DUP;`map(named_struct('a',d+0),…)` 两种模式 Spark 都报 DUP。复杂类型的**列**作键(如结构体列 `st`)解析期看不出类型，
   分析时同样报这个错(第 16 批解析期折叠时返回个数)。
3. 只在构造一侧多出的小差异(都是"Spark 折叠、SR 构造",只在键重复或为 NULL 时变成报错):列旁边能被 Spark 常量折叠掉的其他函数
   (如 `abs(-1)`、两个参数都非 NULL 的 `coalesce(1, 2)`);ANSI 下字符串常量的 CAST(值是否合法本类不判);lambda 里的 size(高阶
   函数的分析不走 bottomUp 钩子);解析之后被复制的 size 调用。其余 Spark 在 ConstantFolding 前后跑的规则(如 FoldablePropagation
   把子查询的常量列传进来)同属第 1 条一类，没有逐条模拟。

### 13.6 改动明细(相对基线 `0d3d24f0a83`)

| 文件 | 项 | 内容 |
|---|---|---|
| `fe/.../spark/function/SparkConstructorSize.java`(新) | W1–W9 | `defer`(解析期存写下的构造器副本)、`fold`(分析期判定)、`build`(建模，含 NullPropagation、coalesce、current 函数、隐式 CAST)、`hasNoSideEffect`、`foldConstants`、`simplifyCasts`、`isSafeConstant`、`cannotFail`、`value`(ANSI 精确求值) |
| `fe/.../spark/function/SparkCollectionFunctions.java` | — | `size`/`cardinality` 遇到构造器时调用 `SparkConstructorSize.defer`,不再解析期折叠;注释更新 |
| `fe/.../spark/SparkDialectHooks.java` | — | `beforeVisit` 的 Spark 函数调用段加 3 行：调 `SparkConstructorSize.fold`;加 import |
| `fe/.../spark/SparkB24SizeConstructorTest.java`(新) | — | 5 条(13.7) |
| `test/sql/test_spark_b24_size_constructor/T`(新) | — | 四段，共 144 条 Spark 查询 + 原生对照 1 条;t24 加了 `sm SMALLINT`;R 由实施者录 |
| `tools/spark-compat/diff/probes/b24_size_constructor.sql`(新) | — | 32 条，全部应一致，不需要 allowlist |
| `tools/spark-compat/golden/function_status.csv` | — | size 行:batch 改为 `16+24`,说明改为折叠条件与分析期判定，证据加上 b24 的探针、单测、test/sql(保留 CRLF,只动这一行) |
| `plan-audit/toggle-fixes-w.py`(新) | — | W1–W10,只有前端项 |
| `fe/.../spark/function/SparkFunctionRewriter.java` | W10 | `rewriteSize`:参数是 `ArrayExpr` 时用 `cardinality` 取长度(第 13.14 节) |
| `fe/.../spark/function/SparkMathAggFunctions.java` | W10 | `array_size` 的参数是 `array(...)` 时走 size 的构造器路径，否则仍是 `array_length` |
| `cycle/cycle.sh` | — | `revert` 认 W 项，同步前缀加 `w`,注释 |
| `docs/en/sql-reference/Spark_sql_dialect.md` | — | map 一段里 size/cardinality 的说明改为分析期的折叠条件，已知差异只剩子查询列一条 |

`gen_function_catalog.py` 没有 size 行的说明文字;它扫描 `register("…")`、`case "…"` 与 `new String[] {…}`,新类里的名字集合用
`Set.of(...)`,不会被当成适配器函数名，生成结果不变。`SparkB16LeftoversTest` 不用改：它的 6 条在新规则下两版本、默认 ANSI 都仍
折叠(逐条推过:同列、同为 DOUBLE、同为 INT、CAST(NULL)、`array(tc,tc,tc)`、`array()`)。

### 13.7 FE 单测(`SparkB24SizeConstructorTest`)

| 用例 | 覆盖 | 撤改项 |
|---|---|---|
| `testSideEffectFreeElementsFold` | 列、cardinality、字面量、负数、日期、`CAST(NULL)`、NULL 键、嵌套、struct、空数组、`tall.tf`、`coalesce(tf)`/`coalesce(tf, null)`、`current_date()`;两版本 × ANSI 关/开 | W4、W5、W6 |
| `testComputedElementsBuildTheConstructor` | `+`、一元负号、函数、嵌套计算、全常量计算、rand、CASE | W1 |
| `testCastsFoldOutsideAnsiOnly` | 显式 CAST、try_cast、字符串转 INT;ANSI 下 `cast(tf as double)` 经 SimplifyCasts 折叠 | W1、W3 |
| `testAnsiImplicitCasts` | INT/BIGINT 列、INT 列与 DOUBLE 常量、FLOAT/DOUBLE 列、SMALLINT 列与 INT 字面量、两种类型的常量;INT 列与 INT 字面量、DOUBLE 列与 -0.0D 折叠 | W1、W2 |
| `testConstantPartsNextToAColumn` | `map(tf,1,tf,2.0)`、`1 + 1`、`cast(1 as decimal(5, 1))` 折叠;ANSI 溢出构造、非 ANSI 折叠;常量 map 构造 | W1、W3、W7、W8 |
| `testConstructorKeysAreDecidedAtParseTime` | array/struct 作键两种模式折叠;非 ANSI 下 `array(tc)`/`array(td)`、struct 列与字面量折叠;ANSI 下两者报 `Map key doesn't support type` | W9 |
| (同上)`testSideEffectFreeElementsFold` 的 struct 键两行 | `map(named_struct('a', tf),…)`、`map(struct(tf),…)` | W9 |
| `testBuiltArraysAreEvaluated` | ANSI 下 `size/cardinality/array_size(array(tc / 0))`、`size(array(cast(ta as int)))` 的计划里是 `cardinality(` 而不是 `array_length(`;非 ANSI 的 `size(array(cast(ta as int)))`、`size(array(tc, tc))`、`array_size(array(tc, tc))` 的计划里两者都没有(常量) | W10 |

### 13.8 实测与未实测

- **实测(Spark)**:T 的 124 条(第一轮返工时) Spark 查询按 T 的分段在本机 3.5.2 与 4.2.0 上全部跑过(同值 parquet 表),逐条与注释比对，0 处不符。
  另补测 38 条(simplify_cast、coalesce/nvl、current_date/now、常量 map、NULL 算术、CASE、SMALLINT、溢出、常量 CAST 等),结果
  都与 13.3 的模型一致。探针与 T 同形，只是表换成 diff_t id = 1;探针本身没有在 Spark 上跑(本机不用 run.py)。
- **实测(SR 现状，不依赖新代码)**:构造路径的报错。在两版本、两种 ANSI 下实测 `map(...)` 本身:`map(d+0,…)`、`map(-d,…)`、
  `map(abs(i),…)`、`map(i,1,l,2)`、`map(cast(i as bigint),1,l,2)`、`map(sm,'a',0,'b')`、`map(st.a,…)`、`map(cast(i as double),1,d,2)`、
  `map(d, map(1+0,1,1,2))` 都报 `[DUPLICATED_MAP_KEY] Duplicate map key …`,键的写法与 Spark 相同。ANSI 下 `map(d,1,d,2147483647+1)`
  报 `[ARITHMETIC_OVERFLOW]`,`array(i/0)` 报 `[DIVIDE_BY_ZERO]`,`array(cast(s as int))` 报 `[CAST_INVALID_INPUT]`。子查询那条(D5)
  现状就是 2。原生对照 `cardinality(map{d + 0: 1, d + 0: 2}), cardinality(map{d: 1, d: 2})` 是 `1 1`。
- **未实测**:新代码的一切(没有编译、没有跑单测、没有部署)。具体是：哪些行折叠、哪些行构造(按 13.3 推定);折叠行输出的个数
  (现状已返回这些个数);构造行的报错文本(按上面 `map(...)` 本身的实测推定);b16 两个探针在 ANSI 下保持一致(推定，依据同上)。

### 13.9 实施者清单(构建名 b24fix)

命令都在 dev03 上执行，目录为 `$PLAN`,只用固定入口。任何一步与期望不符，贴出原文并 STOP。

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:SYNC OK。同步前缀内变化的文件:fe/ 4 个(SparkCollectionFunctions、SparkDialectHooks、新 SparkConstructorSize、
# 新 SparkB24SizeConstructorTest)、toggle-fixes-w.py 1 个

./cycle/cycle.sh fe-ut "SparkB24SizeConstructorTest,SparkB16LeftoversTest,SparkVersionAlignmentTest,SparkOutputColumnNameTest,SparkFunctionDispositionTest,SparkB22ArraySetsTest,SparkFunctionSemanticsTest,SparkFunctionTest" b24-fe-green
# 期望：全部通过(SparkFunctionDispositionTest 读 function_status.csv;SparkB24 的 testBuiltArraysAreEvaluated 看计划)。不存在的类名从列表里去掉，不要替换
# STOP:编译失败(贴前 30 行，不要自己改代码);任何失败

./cycle/cycle.sh revert SparkB24SizeConstructorTest W1
./cycle/cycle.sh revert SparkB24SizeConstructorTest W2
./cycle/cycle.sh revert SparkB24SizeConstructorTest W3
./cycle/cycle.sh revert SparkB24SizeConstructorTest W4
./cycle/cycle.sh revert SparkB24SizeConstructorTest W5
./cycle/cycle.sh revert SparkB24SizeConstructorTest W6
./cycle/cycle.sh revert SparkB24SizeConstructorTest W7
./cycle/cycle.sh revert SparkB24SizeConstructorTest W8
./cycle/cycle.sh revert SparkB24SizeConstructorTest W9
./cycle/cycle.sh revert SparkB24SizeConstructorTest W10
# 期望：每条都是 RED;各项预期变红的方法见 toggle-fixes-w.py 文档串

./cycle/cycle.sh checkstyle
# 期望:rc=0,0 violations

./cycle/cycle.sh build b24fix
# 期望：只有 fe-core 有变化
```

部署前告诉需求负责人，等回复"同意部署 b24fix"后再 `./cycle/cycle.sh deploy b24fix`、`./cycle/cycle.sh status`(集群 sha 与
stage/b24fix 一致，进程启动时间晚于制品时间)。然后:

```bash
./cycle/cycle.sh sql-record sql/test_spark_b24_size_constructor
./cycle/cycle.sh sql sql/test_spark_b24_size_constructor
./cycle/cycle.sh sql sql/test_spark_b16_leftovers
./cycle/cycle.sh sql sql/test_spark_b15_leftovers
./cycle/cycle.sh sql sql/test_spark_b18_semantics
./cycle/cycle.sh sql sql/test_spark_b22_array_sets
```

核对要求:
- 新用例：逐条把 R 和 T 注释对照。"error X" 对应 R 里的 `[X]`;b24_subq_add 的 R 应是 `2`(已知差异);原生对照末行应为 `1 1`。
  不一致的条目不要改 T,也不要改 R,贴出来 STOP。
- 其余用例应通过。
- harness:按第 21 批的做法跑 `b24_size_constructor.sql` 与 `b16_leftovers.sql`,两个版本、legacy/ansi 都要跑。全部应一致，
  不加 allowlist 行;`b16_size_constructor`、`b16_map_column_key` 在 ANSI 下也必须一致。任何不一致贴出来 STOP。
- 停在拆分提交之前，写 `progress-b24.md`,等需求负责人审查放行。

### 13.10 拆分提交建议

1. `[BugFix] Spark dialect: size of an array/map constructor folds only when Spark folds it (FE)`:`SparkConstructorSize.java`、
   `SparkCollectionFunctions.java`、`SparkDialectHooks.java`、`SparkB24SizeConstructorTest.java`、`function_status.csv`。
2. `[UT] SQL test and harness probes for the size of a Spark constructor`:`test/sql/test_spark_b24_size_constructor`、
   `b24_size_constructor.sql`。
3. `[Doc] Spark dialect: when the size of a constructor is folded`:`Spark_sql_dialect.md`。
4. 审计材料:`toggle-fixes-w.py`、`cycle.sh`、本报告。

### 13.11 自查

- Java:四个文件无未用 import(`SparkCollectionFunctions` 去掉了第一版加的 `SparkSemantics`,`IntLiteral`/`IntegerType` 仍由
  `intLit` 使用);import 顺序 `com.google`、`com.starrocks.*`、空行、`java.*`;行长都不超过 120(awk 检查);新类只有一个类级
  javadoc,方法 javadoc 不重复;switch 都有 default。没有编译过。
- `toggle-fixes-w.py`:全量 off/on 往返、W1–W9 逐项往返后 `SparkConstructorSize.java` 的 sha256 不变;重复 off/on 跳过;无 REVERTED
  残留。列名解析(多段名、结构体字段)是分析器本身的结果，没有单独的撤改项。
- `bash -n cycle.sh` 通过。`function_status.csv` 仍是 132 行 CRLF,只改了 size 一行。
- T 只有 `--` 注释、set、建表、插入、查询、删表行。

### 13.12 需人定

1. **D5 是否接受为已知差异**(推荐接受，文档已按接受写好):子查询/视图的计算列被 CollapseProject 并入后 Spark 报错、SR 返回个数。
   做到需要在分析期追溯子查询输出列并模拟 CollapseProject 的并入条件，改动面大。
2. 13.5 第 2 条的小差异是否一并接受(都是"SR 构造、Spark 折叠",只在键重复或为 NULL 时报错)。

### 13.13 构造器作键的 map(2026-12-17 第二次返工，需求负责人定)

实施会话 fe-ut 停在 `testSideEffectFreeElementsFold` 第 102、103 行:`size(map(named_struct('a', tf), 1, named_struct('a', tf), 2))`
报 `Map key doesn't support type`。SR 的 map 分析(`SparkExpressionAnalysis.analyzeMap` 的 `isValidMapKeyType`)不接受复杂类型的键，
而分析期方案要先分析 size 的子节点(这个 map),第 16 批的解析期折叠不分析它。需求负责人不接受这处回归，定为最小修复:

- 挂点:`SparkConstructorSize.defer`(解析期)。构造器树里某个 map 的键本身是 `array(...)`、`map(...)` 或 `struct(...)`/`named_struct(...)`
  时，不进分析期，按写下的元素判定(`foldsAsWritten`,即第一版的规则):单段列名、字面量、`CAST(NULL)`、非 ANSI 的 CAST、这些元素的
  构造器 → 折叠;ANSI 下另要求各组(数组元素、map 键、map 值)写下的类型键相同(列名、字面量的解析类型、NULL 相容、构造器递归)。
  不成立就原样返回 size 调用，分析时报 `Map key doesn't support type`(已知差异,13.5 第 2 条)。
- Spark 实测(3.5.2、4.2.0 相同):`map(named_struct('a',d),…)`、`map(struct(d),…)`、`map(array(d),1,array(d),2)` 两种模式都是 2;
  `map(array(i),1,array(l),2)` 非 ANSI 2、ANSI DUP;`map(named_struct('a',i),1,named_struct('a',0),2)` 两种模式都是 2;
  `map(named_struct('a',d+0),…)` 两种模式 DUP;`map(named_struct('a',cast(i as double)),1,named_struct('a',d),2)` 非 ANSI 2、ANSI DUP。
  SR 新代码下这些行的结果未实测(按规则推定:前三条折叠;`array(i)/array(l)` 与 struct 列加字面量非 ANSI 折叠、ANSI 报不支持;
  `d+0` 报不支持;cast 那条非 ANSI 折叠、ANSI 报不支持)。
- 撤改项 W9:`if (hasConstructorKey(constructor))` 改为 `if (false && ...)`,这类 size 回到分析期，变红的是
  `testSideEffectFreeElementsFold`(struct 键两行分析失败)和新用例 `testConstructorKeysAreDecidedAtParseTime`。
- T 新增 b24_nested_arr_key(两种模式 2)、b24_nested_arr_key_mixed、b24_struct_col_lit(非 ANSI 2;ANSI 段写成已知差异);探针新增
  b24_nested_arr_key(两种模式都应一致)。T 共 136 条 Spark 查询，新增行都已在本机 Spark 两版本实测。
- 自查:`SparkConstructorSize` 新增 `StringLiteral` import,无未用 import,行长不超过 120;W1–W9 全量与逐项往返 sha256 不变;
  `bash -n cycle.sh` 通过(注释改为 W1-W9)。

### 13.14 构造的数组被原生优化器折掉(2026-12-17 第三次返工)

实施会话 test/sql 停在 ANSI 段:`size(array(cast(s as int)))`、`size(array(i / 0))` 在 b24fix 上返回 1,T 期望 `CAST_INVALID_INPUT`、
`DIVIDE_BY_ZERO`。需求负责人已定性：分析期判定正确(选了构造),但 `rewriteSize` 生成的 `array_length(<数组构造器>)` 被原生
`FoldConstantsRule#constArrayLength` 折成元素个数(参数是 `ArrayOperator` 或 CAST 包着的 `ArrayOperator` 就直接取个数，不求值元素)。

- 修法(只动 Spark 文件，原生语义不变):`SparkFunctionRewriter#rewriteSize` 在参数是 `ArrayExpr`(即 Spark 判定要构造的数组构造器)时改用
  `cardinality`。`cardinality(ANY_ARRAY)` 与 `array_length` 是同一个 BE 函数(`ArrayFunctions::array_length`,functions.py 170101),
  `FoldConstantsRule` 对 `cardinality` 只做"有 NULL 参数就返回 NULL",不取个数，`ScalarOperatorFunctions` 也没有它的常量实现。参数是
  列等其他数组时仍用 `array_length`,不影响原生的子字段裁剪(`PruneSubfieldRule` 两者都认)。
- 集群实测(临时库，原生方言，用完已 drop):`explain verbose select array_length([i, i + 1])` 的 Project 是 `9 <-> 2`,
  `cardinality([i, i + 1])` 保留调用;`select array_length([spark_string_to_int_ansi(s)])` 返回 1,`select cardinality([...])` 报
  `[CAST_INVALID_INPUT] ...: BE:11001`,说明 BE 真的求值了元素。
- 顺带排查的其他路径:
  - `cardinality(...)`:Spark 方言里就是 size,同上修好。
  - `array_size(...)`:原是 `alias("array_size", "array_length")`,同样被折。Spark 的 array_size 是 `Size(child, legacySizeOfNull =
    false)`,折叠规则相同(实测 ANSI 下 `array_size(array(i / 0))` 报 `DIVIDE_BY_ZERO`,`array_size(array(d, d))` 是 2)。改为：参数是
    `array(...)` 时走 size 的构造器路径(`SparkConstructorSize.defer`),否则仍是 `array_length`。构造器不会是 NULL,所以 legacy 的
    `ifnull(..., -1)` 不改变结果。
  - map 的值或键里的数组、数组里套数组:外层是 `map_size(spark_map_from_arrays(...))` 或 `cardinality(...)`,内层数组作为值被 BE 求值，
    不会被取个数(实测 ANSI 下 Spark `size(map(1, array(i / 0)))` 报 `DIVIDE_BY_ZERO`,T 加了这一行)。
  - 其他 Spark 改写里用到的 `array_length`(transform 的下标、array_contains 的 NULL 规则、slice):数组本身同时被别的调用求值，
    元素的报错不会丢。
- 撤改项 W10:`rewriteSize` 的 `args.get(0) instanceof ArrayExpr` 前加 `false &&`,`array_size` 规则前加 `false &&`。变红:
  `testBuiltArraysAreEvaluated`(计划里出现 `array_length(`、没有 `cardinality(`)。
- T 新增 b24_array_size(非 ANSI `2 1`)、b24_array_size_div、b24_card_div、b24_map_val_arr(ANSI 下都报 `DIVIDE_BY_ZERO`),探针新增
  b24_array_size;Spark 两版本实测一致。新代码下 SR 的结果未实测(按上面的集群实测推定)。
- 自查：新增与改动的行无超过 120 列;没有新增 import(`FunctionSet`、`ArrayExpr` 在两个文件里都已有);W1–W10 全量与逐项往返后三个
  文件的 sha256 不变;`bash -n cycle.sh` 通过(注释改为 W1-W10)。

## 附录 A 命令

```
JAVA_HOME=/usr/java/jdk-17.0.17 timeout 600 /opt/cluster/spark/oss-3.5.2/bin/spark-sql --master 'local[2]' \
  --conf spark.ui.enabled=false --conf spark.driver.host=127.0.0.1 --conf spark.driver.bindAddress=127.0.0.1 \
  --hiveconf hive.cli.errors.ignore=true -S -f <文件>
```

4.2 用 `jdk-21.0.9` 与 `oss-4.2.0`。两个 spark-sql 不能在同一目录并行(共用 derby metastore 会锁住);每个版本一个工作目录，串行跑。

## 附录 B 为什么不用 VALUES

audit-b22 第 12 节已记:对 `VALUES` 临时视图查询时 `ConvertToLocalRelation` 在优化期按解释执行求值，结果与真实表不同。本批全部用
parquet 表。
