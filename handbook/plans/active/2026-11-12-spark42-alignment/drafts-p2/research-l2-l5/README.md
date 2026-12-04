# 后续项 L2、L5 的分析与方案(方案讨论，需求负责人，2026-11-20)

- 人的原话:"尚未支持的函数:bround、带 scale 的 ceil/floor ,ANSI 下 min/max 下推后，会对被 join 过滤掉的行提前求值，分析解决这几个问题，给出方案"。
- 本文只做事实调研和方案对比，不发拷问;人选定方案后，再按施工说明的格式拆批。
- 实测原文都在本目录:
  - `q.sql`、`s21.sql` 和 `res-{35,42}-{false,true}.txt` 是真 Spark 的实测;
  - `p1–p4.sql` 是 L5 在真 Spark 上的对照。
- 真 Spark 的运行环境：本机 `/opt/cluster/spark/oss-3.5.2`(JDK 17)、`oss-4.2.0`(JDK 21),`spark-sql --master local[1]`,`ansi.enabled` 取 true、false 两种。

## 1 L2:bround、ceil/floor(expr, scale)

### 1.1 现状(hpdev 集群 g1fix,Spark 会话)

| 语句 | 现在的结果 |
|---|---|
| `bround(2.5bd, 0)` | `[UNRESOLVED_ROUTINE] Function bround is not supported ...`(`SparkFunctionCatalog` 里登记为不支持) |
| `ceil(1.234bd, 2)`、`floor(1.234d, 2)` | `[UNRESOLVED_ROUTINE] ... ceil(expr, scale) is not supported`(`SparkMathAggFunctions` 第 156–158 行显式拒绝) |
| `round(0.285d, 2)` | **0.28,Spark 是 0.29(新发现的既有差异)**。`round(2.675d,2)`、`round(1.15d,1)` 两边相同 |

最后一行是这次顺带查到的。现在 `round(DOUBLE, d)` 走的是原生 round,按二进制浮点舍入：0.285 的二进制值是 0.28499999…,所以舍成了 0.28。Spark 是按 `Double.toString` 的十进制表示(`BigDecimal(d)` / `BigDecimal.valueOf`)舍入的。

### 1.2 Spark 的语义(实测,3.5.2 与 4.2.0 逐行相同,ANSI 开关只影响溢出)

**bround**(规则同 round,只是舍入方式是 HALF_EVEN):

- **返回类型**:和 round 一样。
  - DECIMAL(7,2) 带 d=1 → decimal(7,1);d=-1 或不带 d → decimal(6,0)。
  - 整数保持原类型(int、tinyint)。
  - double 仍是 double。
- **取值**:
  - `bround(2.5)=2`、`bround(3.5)=4`、`bround(-2.5)=-2`、`bround(1.25,1)=1.2`、`bround(1.35,1)=1.4`、`bround(125,-1)=120`;
  - double 也按十进制表示取偶:`bround(0.285d,2)=0.28`,而 `round(0.285d,2)=0.29`;`bround(2.675d,2)=2.68`;
  - NaN、Infinity 原样返回;`bround(1e300d,2)` 返回原值，`bround(1e-300d,2)` 返回 0.0。
- **整数溢出**:`bround(2147483647,-1)` 在 LEGACY 下回绕成 -2147483646,在 ANSI 下报 `[ARITHMETIC_OVERFLOW]`;`round(cast(125 as tinyint),-1)` 同样如此。

**ceil/floor(expr, scale)**(Spark 3.3 起的 `RoundCeil`/`RoundFloor`):

- **输入**:先隐式转成 DECIMAL。int 转 (10,0)、tinyint 转 (3,0)、bigint 转 (20,0)、double 转 (30,15)。
- **返回类型**:按 `RoundBase` 的规则得出的 DECIMAL。
  - `ceil(DECIMAL(7,2),1)` → decimal(7,1);`floor(DECIMAL(7,2),-1)` → decimal(6,0)。
  - scale 大于原 scale 时类型不变：`ceil(DECIMAL(7,2),5)` → decimal(8,2),值是 1.25。
  - `ceil(1.234d,2)` → decimal(18,2);`ceil(125,-1)` → decimal(11,0);`ceil(bigint,1)` → decimal(21,0)。
  - 只要带了 scale 就是 DECIMAL:`ceil(125, 0)` 也是 decimal(11,0)。
- **取值**:
  - `ceil(1.234,2)=1.24`、`floor(-1.234,2)=-1.24`、`ceil(125.5,-1)=130`;
  - `ceil(9223372036854775807,-1)=9223372036854775810`,不会溢出;
  - `ceil(cast(12.5 as decimal(4,1)),-5)=100000`。
- **double 超出 decimal(30,15)**(例如 1e300):LEGACY 返回 NULL;ANSI 报 `[NUMERIC_VALUE_OUT_OF_RANGE]`,这是转 DECIMAL 时报的错。NaN 在两种模式下都返回 NULL。
- **scale 的限制**:必须是可折叠的非 NULL INT,否则报 `[NON_FOLDABLE_ARGUMENT]`;`ceil(x, null)` 也报这个错。

### 1.3 方案对比

| | **方案 A:新增一个 BE 舍入内核(倾向)** | 方案 B:FE 用现有函数拼 |
|---|---|---|
| 做法 | 见下方说明 | 见下方说明 |
| 正确性 | 和 Spark 逐位一致;double 按十进制表示舍入，还能顺带修正 1.1 节的 round(double) 差异 | 中间结果在 p 接近 38 时会溢出;double 的十进制表示问题解决不了;整数 bround 的回绕和溢出拼不出来 |
| 改动量 | FE 加 BE,新增函数 ID,需要构建和部署 | 只改 FE,不用重新部署 BE |
| 性能 | 一次函数调用 | 一行要求值 3–5 个函数 |
| 隔离(5a 规则) | 全部放在 Spark 包和 `spark_*` 文件里，原生文件 0 行 | 同左 |

方案 A 的做法:

- 在 `spark_native_math_functions.cpp` 里，把已有的 `spark_decimal_round_one<ceiling>` 模板推广成带舍入方式(HALF_UP、HALF_EVEN、CEILING、FLOOR)的版本，注册三个函数:
  - `spark_decimal_round(DECIMAL128, INT, TINYINT mode)`;
  - `spark_double_round(DOUBLE, INT, mode)`:先取最短十进制表示，再按 mode 舍入;
  - 已有的整数 `spark_round` 加一个 mode 参数。
- FE 一侧:
  - `bround` 映射到这三个函数;
  - `ceil/floor(x, s)` 先把 x 按 Spark 规则转成 DECIMAL,再调 `spark_decimal_round`(mode 取 CEILING 或 FLOOR);
  - 返回类型和 `castDecimalRound` 一样，用显式 CAST 钉住，这样视图里也能存下来;
  - scale 不可折叠时，报 `NON_FOLDABLE_ARGUMENT`。

方案 B 的做法:

- `ceil(v,s)` 写成 `spark_ceil(v·10^s)/10^s` 再加 CAST;
- `bround` 写成"判断是否恰好是 .5,再判奇偶"的 CASE 表达式;
- 整数和 double 尽量复用现有函数。

**倾向方案 A**。方案 B 有三类边界拼不对：精度接近 38 时溢出、double 的十进制表示、整数 bround 的回绕;而且 A 能顺带修掉已有的 round(double) 差异。

**要人定的一点**:要不要把 `round(DOUBLE, d)` 也改到新内核上。改了以后和 Spark 一致(0.285 → 0.29),但这会改变现有 round 的结果。我倾向一起改，并写进 docs/en。

## 2 L5:ANSI 下 min/max 下推，对 join 会过滤掉的行提前求值

### 2.1 复现(hpdev 集群 g1fix,探测库 `r1_probe`,用完已删)

数据:`f(k, s)` 有 (1,'5')、(2,'x') 两行;`d(k)` 只有 (1)。join 之后只剩 k=1 这一行。

| 查询(Spark 4.2 ANSI) | 默认设置 | 强制下推(`cbo_push_down_aggregate_mode=1`)并关掉运行时过滤器 | 真 Spark 4.2 ANSI |
|---|---|---|---|
| `max(cast(f.s as int)) ... group by d.k` | 1, 5 | **`[CAST_INVALID_INPUT] 'x'`** | 1, 5 |
| `min(cast(f.s as int))` | — | **报同样的错** | — |
| `max(f.k + cast(f.s as int))` | — | **报同样的错** | 1, 6 |
| `sum(cast(f.s as int))` | — | 1, 5(spark_sum 不在下推白名单里) | — |
| `cast(f.s as int)` 作 GROUP BY 键 | — | 5, 1(没有下推) | — |
| `where cast(f.s as int) > 0` | — | 报错 | **也报错**:Spark 自己会把这个谓词推到 join 之下，两边一致，不算缺陷 |
| LEGACY 下的 `max(cast(...))` | — | 1, 5 | — |

`explain` 的计划显示,`max(spark_string_to_int_ansi(s))` 被放到了 join 之下的 `2:AGGREGATE`。

**触发条件**:

- 聚合下推的默认值是 0(auto,按统计决定),所以默认设置下也可能下推。
- 运行时过滤器能挡住一部分情况，但不能保证：build 侧太大时不生成过滤器，多层 join 时过滤器也可能推不下去。
- 所以这不是只在强制下推时才会出现的问题。

**根因**:

- 原生 `PushDownAggregateCollector.WHITE_FNS` 里有 max、min,下推时会把参数的投影一起移到 join 之下。
- 第 6 批已经给 sum/avg 的原生改写加了 P4 守卫，但 min/max 本来就在白名单里，没有这道守卫。

### 2.2 方案对比

| | **方案 A:在原生下推的判定里加一行钩子(倾向)** | 方案 B:Spark 方言把这类 min/max 换成不可下推的名字 |
|---|---|---|
| 做法 | 见下方说明 | 参数里含可报错函数时，把 min/max 改名为 `spark_min`/`spark_max`(不在白名单里) |
| 覆盖面 | min、max,以及以后加进白名单的任何聚合;`SemiJoinDeduplicateRule` 也用这个收集器，一并覆盖 | 只覆盖 min、max |
| 代价 | 原生文件多一行钩子，符合 5a 的"原生文件只留注册行和一行钩子";只有含可报错参数的 Spark ANSI 查询失去这次下推 | BE 要给每种类型注册新聚合;物化视图改写、rollup、min/max 统计都会失效;视图里存的是新名字 |
| 测试 | FE 计划测试(强制下推时，计划里的聚合不在 join 之下)、集群复现用例转成 test/sql、撤改即失败 | 同左，另加 BE 测试 |

方案 A 的做法:

- 在 `canPushDown` 判断白名单之后，加一行 `SparkDialectHooks.blocksAggregatePushDown(context)`。
- 钩子用已有的 `SparkRaisingFunctions.containsRaisingFunction(ScalarOperator)`(第 4 批的运算符级清单),检查要下推的聚合参数和分组键里有没有可能报错的函数;有就不下推。
- 原生语句里不会出现 `spark_*` 可报错函数，所以原生计划不变。

**倾向方案 A**。改动小，覆盖面大，原生语义也不变。

- 实现前要先确认一点:`canPushDown` 拿到的聚合参数是不是已经把投影内联了。第一步按"测试先行"写计划测试，就能看出来;如果没有内联，就在收集器重写投影的地方检查。
- 方案 A 落地后，第 6 批 sum/avg 的 P4 守卫可以考虑统一到这个钩子上，但不在本项范围内。

## 3 建议的拆分(人确认方案后再写施工说明)

| 批 | 内容 | 依赖 | 估计 |
|---|---|---|---|
| 9a | L5 方案 A:FE 加一行钩子，计划测试、test/sql、撤改即失败 | — | 小，只改 FE,部署一次 FE |
| 9b | L2 方案 A:BE 舍入内核、FE 映射 bround 和 ceil/floor(x,s)、视图固化、docs/en;是否改 round(double) 按人的决定 | — | 中，FE 和 BE 都要构建和部署 |

两批互不依赖，可以由同一个实施者顺序做，也可以并行。
