# StarRocks Spark 方言对齐 Spark 4.2:版本开关详细设计(2026-11-12)

- 性质:方案已由人选定方向(不新开方言,单一 `sql_dialect='spark'` + 解析期版本开关),本文是详细设计与拷问底稿。拷问状态见 `../grill-state.md`(Q1712 起)。
- 证据标记:【源码】本地 Spark 仓库 `/home/app/workspaces/spark` 的 v3.5.2 / v4.2.0 标签(只用 `git show`,未 checkout);【SR】StarRocks 分支 `sr-worktrees/port41`(feature/spark-sql-dialect-4.1);【实测】本机 Spark 3.5.2 / 4.2.0 与测试 SR 127.0.0.1:9030。
- 原始调查:`evidence-v42/R1-migration.md`(迁移指南 50 条 + SQLConf 默认值)、R2(函数注册与语法,见 §3.4)、R3(SR 现状,要点收在 §2)。实测用例与输出:`evidence-v42/cases.sql`、`out-v352.txt`、`out-v42prod.txt`、`out-v42def.txt`、`out-sr.txt`。

## 1. 结论先行

1. **不需要新方言。** 3.5.2 与 4.2 的差异分三类,只有第一类是"版本本身"的差异,而且很窄;第二、三类在 3.5.2 里也存在,只是默认值不同,本来就要由开关表达。
   - A 类 版本差异(两版同为 ansi=false、LEGACY):【实测】30 条探针里只有 5 条不同(时间戳转整数溢出、`GROUPING SETS (())` 空输入、`!` 语法、encode/decode 字符集、嵌套同名 CTE),外加 JDK 21 的 `Double.toString` 位数。
   - B 类 ANSI 差异:4.2 默认 `spark.sql.ansi.enabled=true`。不只是"非法输入报错",**还换了一套隐式类型转换规则**:【实测】`nvl('a',1)` 类型由 string 变 bigint 并报错,`decode(2,1,'x',2,3)` 由 string 变 bigint,`array(1,'a')` 由 `array<string>` 变 `array<bigint>`,`1 = '1.5'` 由 true 变报错,`size(null)` 由 -1 变 NULL。
   - C 类 时间解析策略:4.2 默认 `timeParserPolicy=CORRECTED`(3.5.2 默认 EXCEPTION;本机生产配置两版都显式设 LEGACY)。
2. **工作量的大头取决于生产 4.2 的配置**:若生产 4.2 仍设 `ansi=false` + LEGACY(与 3.5.2 生产一致),4.2 对齐只需做 A 类,约 1–2 周;若生产 4.2 用默认 ANSI,还要实现 ANSI 类型转换规则与全量报错语义,并先解决 B3(CASE 中报错),是一个与 3.5 对齐同量级的项目。**已定(Q1712,人 2026-11-12):第一期按关 ANSI + LEGACY 对齐,ANSI 第二期单独立项。**
3. 机制:每条语句在解析开始时从会话变量取一次快照 `SparkSemantics`,之后所有改写只读快照、并把选择固化进改写结果(函数名或常量参数)。视图存的是改写后的 SR SQL【SR】,因此视图天然保持建视图时的版本语义,不需要在元数据里记录版本。

## 2. 现状事实(SR 与平台)

| # | 事实 | 证据 |
|---|---|---|
| F1 | `spark_version` 已定义,默认 `"3.5"`,**没有任何读取点**,也不能通过 `SET spark.*` 设置 | 【SR】`SessionVariable.java:925,2939-2940,5477`;`SparkConfMapper` 无版本键 |
| F2 | `spark_ansi_enabled` 在解析期(`SparkExprBuilder.java:705`)与分析期(`SparkFunctionRewriter.java:229`,ANSI 时函数名加 `_ansi`)读取,另在 SET 执行后改 sql_mode 的溢出、除零位(`SparkConfMapper.java:212-217`) | 【SR】 |
| F3 | BE 不读任何 `spark_*` 变量,只读 `sql_dialect`;所有 Spark 语义在 FE 决定 | 【SR】`InternalService.thrift:326`、`runtime_state.h:557` |
| F4 | 视图:存 `inlineViewDef` = 分析改写后的 SR SQL + 会话 sqlMode;查询时一律按 StarRocks 方言重解析;元数据不记方言与会话变量。物化视图同理(Spark 原文解析失败时回退到改写后的文本) | 【SR】`ViewAnalyzer.java:76-93`、`LocalMetastore.java:5047-5057`、`View.java:109-128`、`MaterializedView.java:3448-3470` |
| F5 | `spark_legacy_size_of_null` 只看自身,不随 ANSI;Spark 的有效值是 `sizeOfNull && !ansi` | 【SR】`SparkFunctionRewriter.java:327`;【源码】两版 `SQLConf.legacySizeOfNull` |
| F6 | `spark_partition_overwrite_mode`、`spark_unsupported_behavior` 只写不读 | 【SR】 |
| F7 | 会话变量的下发途径:`SET`(含 `SET spark.sql.ansi.enabled=...` 映射)、用户属性 `ALTER USER ... SET PROPERTIES ("session.<var>"=...)`;JDBC 连接属性不生效 | 【SR】`SparkStatementBuilder.java:592-616`、`UserProperty.java:95-103`、`MysqlAuthPacket.java:126-137` |
| F8 | (平台,本设计不处理)平台 `od_starrocks` 引擎定义只做 `EXECUTE AS`,**没有设 `sql_dialect`**,平台用户现在跑的是默认方言;Kyuubi 会话白名单含 `spark.sql.ansi.enabled`,不含 `sql_dialect`/`spark_*`;Kyuubi JDBC 引擎是否把客户端 conf 转成 SR 的 SET,仓库内无证据 | 平台 `engine-definitions.properties:19,250-267` |
| F9 | 本机生产 Spark 配置(3.5.2 与 `spark_config`):`timeParserPolicy=LEGACY`、`storeAssignmentPolicy=LEGACY`、`createHiveTableByDefault=false`,未设 ANSI;`oss-4.2.0/conf` 没有这几项 | 本机 `/opt/cluster/spark/*/conf/spark-defaults.conf` |
| F10 | 生产 4.2 跑 JDK 21(人定 2026-11-11) | 交接单 r2 §4 |

## 3. 差异全景

### 3.1 实测对照(30 条探针,`cases.sql`)

配置:352 = Spark 3.5.2 + JDK17,ansi=false,LEGACY;42p = 4.2.0 + JDK21,ansi=false,LEGACY(假定的"生产口径");42d = 4.2.0 + JDK21,默认 ansi=true,CORRECTED。

| 探针 | 352 | 42p | 42d | SR 现状(Spark 方言) | 类 |
|---|---|---|---|---|---|
| `cast(timestamp'2300-01-01' as int)` | 1823828608(回绕) | NULL | CAST_OVERFLOW | 551129920 | A(M10) |
| `count(*) … where false group by grouping sets (())` | 0 行 | 1 行 `0` | 1 行 `0` | 0 行 | A(M50) |
| `select 1 where 2 ! in (1)` | 1 | 语法错误 | 语法错误 | 1 | A(M31) |
| `encode('中','latin1')` | `?` | INVALID_PARAMETER_VALUE.CHARSET | 同左 | 不支持 | A(M11) |
| `decode(unhex('E4B8'),'utf-8')` | `�` | MALFORMED_CHARACTER_CODING | 同左 | 不支持 | A(M12) |
| 嵌套同名 CTE `with t…, u as (with t…)` | AMBIGUOUS_ALIAS_IN_NESTED_CTE | 2 | 2 | 2 | A(M29) |
| `nvl('a',1)` / 类型 | `a` / string | 同 352 | CAST_INVALID_INPUT / bigint | `a` | B |
| `decode(2,1,'x',2,3)` | `'3'` string | 同 352 | `3` bigint | `3` | B |
| `array(1,'a')` 类型 | `array<string>` | 同 352 | `array<bigint>` | — | B |
| `1 = '1.5'`、`'1' > 0.5` | true、true | 同 352 | CAST_INVALID_INPUT | — | B |
| `cast('abc' as int)` | NULL | NULL | CAST_INVALID_INPUT | NULL | B |
| `1/0` | NULL | NULL | DIVIDE_BY_ZERO | NULL | B |
| `cast(2147483648 as int)` | -2147483648 | 同 | CAST_OVERFLOW | NULL | B(SR 另有 3.5 差异) |
| `abs(-2147483648)`、`2147483647+1` | 回绕 | 同 | ARITHMETIC_OVERFLOW | 2147483648 | B(SR 另有 3.5 差异) |
| `element_at(array(1,2),5)`、`array(1,2)[5]` | NULL | NULL | INVALID_ARRAY_INDEX… | NULL | B |
| `size(null)` | -1 | -1 | NULL | -1 | B(F5) |
| `sum(bigint_max + 0)` 溢出 | -2 | -2 | ARITHMETIC_OVERFLOW | 不支持该写法 | B |
| `to_date('2026-13-01','yyyy-MM-dd')` | NULL | NULL | CANNOT_PARSE_TIMESTAMP | NULL | B+C |
| `date_format(…,'YYYY-ww')` | `2027-01` | 同 | INCONSISTENT_BEHAVIOR_CROSS_VERSION | `2027-01` | C |
| 其余 9 条(`format_string('%0$s')`、`to_date(…'yyyy-mm-dd')`、`map[2]`、`cast('yes' as boolean)`、`try_cast`、`typeof(10/3)`、DECIMAL 除法类型、`substring/split/lpad`) | 三列相同 | | | | — |

### 3.2 迁移指南(R1)

50 条中与方言层相关 19 条。A 类已实测的 5 条之外,还要处理:
- M2 无 `USING` 的 `CREATE TABLE` 默认 parquet(生产 3.5.2 已设 `createHiveTableByDefault=false`,两版一致,无需处理)。
- M42–M48(4.2 新增 system.builtin / session 命名空间、SQL PATH、`CREATE TEMPORARY` 限定符、SET CATALOG 先查会话变量、SQL UDF 参数遮蔽)多为 4.2 新语法或 SR 不支持的特性:按"拒绝并给出明确错误"处理即可。
- M45 CTE 名大小写冲突报 DUPLICATED_CTE_NAMES、M46 NATURAL JOIN 遵循 caseSensitive:小改动,按版本分支。
- M30 4.2 默认 CORRECTED;M3、M35 弱相关,先不做。

SQLConf 默认值真实变化 21 项,与方言层相关的只有 `ansi.enabled`、`timeParserPolicy`、`ctePrecedencePolicy`、`createHiveTableByDefault`,以及 `legacy.nullInEmptyListBehavior`(4.2 改为 Optional,需看 R2/源码确认对 `x IN ()` 的影响)。

### 3.3 JDK 位数

见交接单 r2 N-I8:3.5.2 用 `digit_mode=JDK17`,4.2 用 `SHORTEST`。

### 3.4 函数与语法(R2 + 实测,2026-11-12)

原始结果:`evidence-v42/R2-functions-grammar.md`;补测用例 `c2.sql`,输出 `out-c2v352.txt`、`out-c2v42p.txt`(两版均 ansi=false、LEGACY)。

**函数注册表**【源码】:4.2 新增 136 个名字(含 `session_user`、`between`、TIME 系列、`percentile_cont/disc`、`st_*`、`vector_*`、`kll_*`、`theta_*`、`tuple_*`、VARIANT 系列等),删除 0 个;22 个同名函数换了注册方式,多数只是 builder 化。csv 的 131 个已分类函数里,只有 `percentile_cont` 与新增重合;`session_user` 在 4.0 起存在。

**高用量函数的语义变化**(csv 用量前 30 逐个看 diff,再实测):

| 函数 | 3.5.2 | 4.2(ansi=false) | SR 现状(Spark 方言) | 结论 |
|---|---|---|---|---|
| `split('abcd','',2)`(空正则 + 正 limit) | `['a','b']` | `['a','bcd']`(`legacy.truncateForEmptyRegexSplit` 默认 false) | **BE 报内存超限**(try consume 128 TB,其他 limit 值正常) | 版本差异 V9a;SR 另有 3.5 缺陷,已补进交接单 r2 N-I9 |
| `collect_set` 对 NaN、±0.0 | NaN 不去重,±0.0 去重:`[0.0,NaN,NaN]` | NaN 也去重:`[0.0,NaN]` | `CAST('NaN' AS DOUBLE)` 得 NULL,无法构造;±0.0 未去重 `[0,-0]` | 版本差异 V9b;SR 的 ±0.0 是 3.5 缺陷,已补进 r2 N-I10 |
| `session_user()` | 不存在 | 返回用户名 | 拒绝 | V9c:4.2 下映射到 `spark_current_user` |
| `round` 边界(DECIMAL 进位、HALF_UP、负 scale) | 两版相同 | | 与 Spark 一致 | 无差异 |
| `md5`、`sha2`、`IN`/`NOT IN` 空子查询、字符串转 DATE/TIMESTAMP 宽松解析 | 两版相同 | | (时间戳带尾部垃圾 `'…12:00:00abc'`:Spark NULL,SR 解析成功,属 3.5 已知的 CAST 差异) | 无版本差异 |
| `cast`、`unix_timestamp`、`to_date`、`concat_ws`、`regexp_replace` 等 | 非 ANSI 结果不变;变化在 ANSI 报错文本、collation 感知的类型来源、新类型(VARIANT/TIME/GEO)的可转换矩阵 | | | 无值差异 |

**语法**【源码 + 实测】:4.2 新增 token `!`(作前缀 NOT)、`<<` `>>` `>>>`、`|>`、`::`;新增 98 个关键字(ANSI 保留的只有 CALL、COLLATION、COLLATIONS、CURRENT_PATH、CURRENT_SCHEMA、EXECUTE、RECURSIVE、SQL 8 个,且 `enforceReservedKeywords` 默认 false);新增结构包括管道语法、SQL 脚本(BEGIN…END、DECLARE、IF/WHILE/LOOP…)、CALL / EXECUTE IMMEDIATE、物化视图与流表、约束与 IDENTITY 列、`SELECT * EXCEPT`、`QUALIFY`、`COLLATE`、`col:path`、VARIANT/TIME/GEOGRAPHY/GEOMETRY 类型、`$$…$$` 字符串。实测 `5 << 1`、`1::string`:3.5 语法错,4.2 正常;SR Spark 方言目前语法错(= 3.5)。

## 4. 设计

### 4.1 开关模型

| 会话变量 | 取值 | 默认 | 说明 |
|---|---|---|---|
| `spark_version` | `3.5` / `4.2` | `3.5` | 已存在(F1),加取值校验;不接受其他值。 |
| `spark_ansi_enabled` | `default` / `true` / `false` | `default` | 由布尔改为三态;`default` 时有效值 = (version == 4.2)。`SET spark.sql.ansi.enabled=…` 仍写这个变量。兼容:旧值 `true/false` 原样有效。 |
| `spark_time_parser_policy`(新增) | `default` / `LEGACY` / `CORRECTED` / `EXCEPTION` | `default` | `default` 时有效值:3.5 → EXCEPTION、4.2 → CORRECTED(按 Spark 默认)。`SET spark.sql.legacy.timeParserPolicy=…` 映射到此。现有代码按 LEGACY 实现格式化/解析族,CORRECTED 与 EXCEPTION 的支持面见 Q1715。 |
| `spark_legacy_size_of_null` | 现状 | `true` | 有效值改为 `sizeOfNull && !ansi`(F5,同时修正 3.5 下 ANSI 开启时的现有偏差)。 |

有效值的计算只在一个地方做(4.2 节的快照),避免"变量默认值跟随版本"散落各处。

### 4.2 语义快照 `SparkSemantics`

- 新类 `connector/parser/spark/SparkSemantics`(不可变):`version`、`ansi`、`timeParserPolicy`、`sizeOfNull`、`digitMode`、`caseSensitive`(复用现有)。
- 构造点:`SparkDialect.parse` 开始时 `SparkSemantics.of(sessionVariable)` 计算一次有效值,挂到 `SparkAstBuilder` 和语句对象上;分析期的 `SparkFunctionRewriter` 从语句(或 `ConnectContext` 上的当前语句)取同一个快照,**不再直接读 `SessionVariable`**。
- 规则:任何因版本或开关不同而不同的结果,都必须在改写时固化成**不同的函数名或常量参数**,不得留到 BE 运行期再按变量判断(BE 也读不到,F3)。这与现有 `_ansi` 后缀、`digit_mode` 常量是同一做法。
- 守护测试:新增 `SparkSemanticsUsageTest`,用源码扫描断言 `connector/parser/spark/**` 与 `SparkFunctionRewriter` 中除 `SparkSemantics.of` 外不再出现 `getSparkAnsiEnabled`/`getSparkVersion` 等 getter 调用。

### 4.3 视图与物化视图

- 不改元数据格式(F4):视图体是改写后的 SR SQL,版本选择已经固化在函数名/常量参数里。
- 需要验证的两点:(1)A 类里属于"计划行为"而非函数的差异(M50 空分组集、M29 CTE),在视图体里能否体现——它们若在解析/分析期就被改写成不同的 SR 形状,则同样固化;(2)查询方会话 `spark_version=4.2` 查询一个 3.5 建的视图,结果必须仍是 3.5 语义。两条都写成 FE 测试。

### 4.4 A 类逐条实现

| 编号 | 4.2 行为 | 实现 | 层 |
|---|---|---|---|
| V1(M10) | 非 ANSI 时间戳转整数溢出 → NULL(3.5 回绕) | `rewriteCast` 按 version 选 `spark_timestamp_to_int`(3.5,回绕)/`spark_timestamp_to_int_null`(4.2)。顺带修 SR 现状 551129920 与 3.5 的差异。 | FE+BE |
| V2(M50) | `GROUP BY GROUPING SETS (())` 空输入返回 1 行 | SR 现状 0 行(=3.5)。4.2 下把只含空分组集的 `GROUPING SETS (())` 改写成无 GROUP BY 的全局聚合(全局聚合在空输入上本就返回 1 行)。【实测 2026-11-12,`ansi-probe/gs.sql`,输出 `out-gs352/gs42/gs-sr.txt`】空输入下:只有**恰好一个**空分组集 `GROUPING SETS (())` 时 4.2 返回 1 行;`((),())`、`((a),())`、`((a),(b),())`、`ROLLUP`、`CUBE` 在 3.5、4.2、SR 上都是 0 行。因此只改写"恰好一个 `()`"这一种,其余不动。另:`grouping_id()` 无参数 Spark 两版都接受,SR 报 "GROUPING functions required at least one parameters",是 3.5 缺口,补进 r2 N-S8。 | FE 解析期 |
| V3(M31) | `!` 只作前缀 NOT;`a ! IN`、`! BETWEEN`、`! LIKE`、`IS ! NULL` 报语法错 | Spark 方言语法层按 version 拒绝 | FE 解析器 |
| V4(M11/M12) | encode/decode 只接受标准字符集,遇非法字节报错 | SR 目前不支持 encode/decode(拒绝)。保持拒绝,两版一致;若后续实现,按版本分支。 | — |
| V5(M29) | 嵌套同名 CTE 内层优先(CORRECTED);3.5 报 AMBIGUOUS | SR 现状 = 4.2。3.5 下补一个解析期检查报错,对齐 3.5;4.2 放行。 | FE 解析期 |
| V6 | `Double/Float.toString` 位数 | `digit_mode`:3.5 → JDK17,4.2 → SHORTEST | FE 常量 |
| V7(M45/M46) | CTE 名大小写冲突报错;NATURAL JOIN 遵循 caseSensitive | 按 version 分支(SR 现有 `spark_case_sensitive` 只允许 false) | FE |
| V8(M42–M48、新语法) | 4.2 新增命名空间、SQL PATH、管道语法等 | 3.5 下按语法错误拒绝(与 Spark 3.5 一致);4.2 下能直译的直译,不能的给明确的"不支持"错误 | FE 解析器 |
| V9a | `split` 空正则 + 正 limit:3.5 截断成单字符、4.2 保留剩余 | `spark_split` 加常量参数 `legacy_truncate`(3.5 → true,4.2 → false) | FE+BE |
| V9b | `collect_set` 对 NaN 去重(4.2) | `spark_collect_set` 加常量参数 `dedup_nan`;同时修 ±0.0(3.5 缺陷) | FE+BE |
| V9c | `session_user()` 4.2 可用 | 4.2 下映射到 `spark_current_user`;3.5 下保持拒绝 | FE |
| V9d | 4.2 新增的其余 135 个函数 | 见 Q1717 | — |

### 4.5 B 类(ANSI)的范围

- 已有:字符串转整数的 ANSI 解析器(`_ansi` 后缀)、溢出与除零的 sql_mode 位。
- 缺口(实测):ANSI 类型转换规则(`nvl`、`decode`、`coalesce`、`array`/`map` 构造、字符串与数字比较、`CASE` 分支类型统一等全部按 Spark `AnsiTypeCoercion`);数组/map 下标越界报错;`size(null)`;`sum`/`avg` 溢出报错;时间解析失败报错;以及 B3(CASE 未选中分支也报错)。
- 若 Q1712 选"生产 4.2 关 ANSI",本节整体延后;只修 F5 的 `size(null)` 联动,因为它在 3.5 开 ANSI 时就已经是偏差。

### 4.6 配置下发(只考虑 SR 本身;平台集成不在本设计范围,人定 2026-11-12)

- `SET spark_version='4.2'`;`SET spark.sql.ansi.enabled=…`、`SET spark.sql.legacy.timeParserPolicy=…` 经 `SparkConfMapper` 映射到对应变量。Spark 没有"版本"conf,所以版本不接受 `spark.*` 形式。
- 也可用 SR 用户属性 `session.spark_version` 等(F7)设默认值,这是 SR 现有能力,不需新做。

### 4.7 差分测试

- harness 加版本维度:`--spark-version 3.5|4.2`,分别对照 `oss-3.5.2`(JDK17)与 `oss-4.2.0`(JDK21),Spark 侧 conf 取生产口径(Q1712/Q1713 定)。
- allowlist 的键加版本列;同一条差异在两版的处置可以不同。
- 视图固化测试:3.5 建视图、4.2 会话查询;反之亦然。

### 4.8 实施顺序与工作量(按"生产 4.2 关 ANSI + LEGACY"估)

1. `SparkSemantics` 快照 + 三态 ANSI + `spark_time_parser_policy` + 守护测试:2 天。
2. harness 版本维度 + 4.2 基线跑一遍,补全 V9 清单:2 天。
3. V1–V8:4–6 天。
4. 视图固化测试与文档:1 天。

合计约 2 周;若 Q1712 选默认 ANSI,另加 §4.5 的 ANSI 项目(需单独估,含 B3)。

## 5. 风险

- R1:已知函数层的版本差异只有 V9a–V9c;4.2 新增的 135 个函数与新语法若要支持,工作量另计(Q1717、Q1718)。
- R2:ANSI 类型转换规则与 SR 的隐式转换差别大,若生产 4.2 开 ANSI,大量现有 3.5 改写需要第二套形状。
- R3:快照替代直接读变量要改所有读取点(F2 共 4 处),漏改会导致视图语义随会话漂移;靠守护测试兜底。

## 6. 拷问结论(2026-11-12 人答"按推荐")

| Q | 结论 |
|---|---|
| Q1712 | 第一期关 ANSI;§4.5 整体延后,只修 F5 的 size(null) 联动 |
| Q1713 | 生产 4.2 用 LEGACY;harness 4.2 侧 conf = ansi=false + LEGACY |
| Q1714 | §4.1 方案 a,有效值只在 §4.2 快照里算 |
| Q1715 | LEGACY 完整;CORRECTED 维持现状;EXCEPTION 按 CORRECTED 处理并警告 |
| Q1716 | 只含 `()` 时改写为全局聚合;混合分组集实测后再定 |
| Q1717 | 新增函数报"不支持";`session_user` 映射为只返回用户名 |
| Q1718 | 4.2 只支持 `::`、`<<` `>>` `>>>`;其余报"不支持";3.5 一律语法错误 |
| Q1719 | V1/V3/V5/V7/V9a–c 按版本区分,解析期固化;3.5 补 V5 报错 |
| Q1720 | 视图保持建视图时的版本语义;补两条 FE 测试 |
| Q1721 | r2 整改与 3.5 拆分提交后同分支另起阶段;顺序见 §4.8 |

拷问状态见 `../grill-state.md`。
