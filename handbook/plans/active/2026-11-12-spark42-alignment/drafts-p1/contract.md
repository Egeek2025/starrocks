# 一期参考代码:共享契约(四个起草 agent 共用,2026-11-12)

基线:`feature/spark-sql-dialect-4.1` 的 `dfb652d5ecc`(r2 整改已提交)。规格:`../spec-phase1-spark42.md`;期望值:`../research/evidence-p1/expected.md`(以它为准,与规格冲突时按它)。

## C1 `SparkSemantics`(FE-A 实现,其他人只用)

包 `com.starrocks.connector.parser.spark`,final、不可变,`equals/hashCode/toString`。

```java
public enum Version { V3_5("3.5"), V4_2("4.2"); String text(); static Version parse(String) /* 不合法抛 IllegalArgumentException */ }
public enum TimeParserPolicy { LEGACY, CORRECTED, EXCEPTION }
public enum DigitMode { JDK17, SHORTEST }      // 取值与 r2 已实现的 digit_mode 常量对应,FE-A 按现有代码对齐
public static SparkSemantics of(SessionVariable sv);   // 唯一工厂;sv==null → defaults()
public static SparkSemantics defaults();               // 3.5, ansi=false, EXCEPTION, sizeOfNull=true, JDK17, caseSensitive=false
public Version version(); public boolean ansi(); public TimeParserPolicy timeParserPolicy() /* EXCEPTION 视同 CORRECTED 返回 CORRECTED */;
public TimeParserPolicy requestedTimeParserPolicy(); public boolean sizeOfNull(); public DigitMode digitMode(); public boolean caseSensitive();
public boolean isV42();   // version()==V4_2 的便捷方法
// 解析期作用域:SparkDialect.parse 开始时打开,finally 关闭;只供解析期(builder 与 function translator)读
public static Scope enter(SparkSemantics s);           // Scope implements AutoCloseable,可嵌套,close 恢复上一个
public static SparkSemantics current();                // 无作用域时返回 defaults()
```

有效值:`ansi = raw=="default" ? V4_2 : parseBoolean(raw)`;`requestedTimeParserPolicy = raw=="default" ? (V4_2 ? CORRECTED : EXCEPTION) : valueOf(raw)`;`sizeOfNull = rawSizeOfNull && !ansi`;`digitMode = V4_2 ? SHORTEST : JDK17`。

分析期:`FunctionCallExpr` 新增 `SparkSemantics getSparkSemantics()/setSparkSemantics(...)`,`isSparkDialect()` = 非空;原 `setSparkDialect(true)` 调用点改为设置 `SparkSemantics.current()`(由原调用点所在的解析期代码取),拷贝构造与 clone 带上。`SparkFunctionRewriter.Context` 新增 `SparkSemantics semantics()`,由节点上的快照提供。**分析期不得调用 `current()`**。

## C2 会话变量(FE-A)

| 变量 | 类型/默认 | 取值 |
|---|---|---|
| `spark_version` | String `"3.5"` | `3.5`、`4.2`(SetStmtAnalyzer 校验,参照 `materialized_view_rewrite_mode` 的写法) |
| `spark_ansi_enabled` | String `"default"` | `default/true/false` |
| `spark_time_parser_policy` | String `"default"` | `default/LEGACY/CORRECTED/EXCEPTION` |

`SET spark.sql.legacy.timeParserPolicy=X` → `spark_time_parser_policy`;值为 EXCEPTION 时按 `SparkSetStmt` 现有 notice 写法记一条 "treated as CORRECTED"(4.1 没有 SHOW WARNINGS 通道)。

## C3 新 BE 函数(BE 实现,FE-A 映射;fn_id 400077 起)

| fn_id | 名称 | 参数 → 返回 | 语义 |
|---|---|---|---|
| 400077 | `spark_timestamp_to_tinyint` | (DATETIME, BOOLEAN null_on_overflow) → TINYINT | 秒 = 按会话时区解释墙上时间的 epoch 秒,微秒向下取整(floorDiv);flag=false 取低 8 位(Java `(byte)`);flag=true 超范围 NULL |
| 400078 | `spark_timestamp_to_smallint` | (DATETIME, BOOLEAN) → SMALLINT | 同上,16 位 |
| 400079 | `spark_timestamp_to_int` | (DATETIME, BOOLEAN) → INT | 同上,32 位 |
| 400080 | `spark_timestamp_to_bigint` | (DATETIME, BOOLEAN) → BIGINT | 返回秒数,flag 无效 |
| 400081 | `spark_split` | (VARCHAR str, VARCHAR regex, INT limit, BOOLEAN legacy_truncate) → ARRAY<VARCHAR> | Spark `split(str, regex, limit)`;limit<=0 不限;空正则 + limit>0:legacy_truncate=true 取前 limit 个单字符(3.5),false 取前 limit-1 个单字符 + 剩余整体(4.2);regex 必须常量(FE 已校验) |
| 400082–400083 | `spark_shift_left` | (INT, INT) → INT;(BIGINT, INT) → BIGINT | Java `<<`:移位数 `& 31` / `& 63` |
| 400084–400085 | `spark_shift_right` | 同上 | Java `>>` |
| 400086–400087 | `spark_shift_right_unsigned` | 同上 | Java `>>>` |

聚合 `spark_collect_set`:新增可选第 2 个常量参数 `BOOLEAN dedup_nan`(缺省 false,兼容现有 1 参调用);两种模式都把 -0.0 归一为 0.0 后再去重(r2 N-I10);dedup_nan=true 时所有 NaN 视为同一值,结果保留一个 NaN。FLOAT 与 DOUBLE 都要处理。

## C4 FE 映射(FE-A)

- CAST(DATETIME → TINYINT/SMALLINT/INT/BIGINT):用 C3 函数,flag = `isV42()`。源为 DATE:返回类型化 NULL(两版 Spark 都是 NULL)。字面量 `TIMESTAMP '…'` 源也要走(现在字面量不打 marker,需补)。
- `split(str, regex, limit)` 且 limit 为正常量:改用 `spark_split(..., legacy_truncate = !isV42())`;其余路径不变。
- `collect_set(x)`:x 为 DOUBLE/FLOAT 时传第 2 参 `dedup_nan = isV42()`。
- `shiftleft/shiftright/shiftrightunsigned`:两版都改用 C3 的 `spark_shift_*`;TINYINT/SMALLINT 左操作数先转 INT,移位数转 INT。
- `session_user()`、无括号 `session_user`:V4_2 → 与 `current_user` 相同的 `SPARK_CURRENT_USER`;V3_5 → 函数形式报 `[UNRESOLVED_ROUTINE] Cannot resolve function \`session_user\`…`,无括号形式按普通列名解析(现状)。
- 4.2 新增函数名单:V4_2 下报 `Spark 4.2 function is not supported yet: <name>`;V3_5 保持现状。

## C5 解析器(FE-B)

- 只读 `SparkSemantics.current()`(FE-A 提供;FE-B 在自己的 worktree 里先放一个与 C1 签名一致的最小桩类,最终以 FE-A 的为准,合并时删桩)。
- 报 Spark 语义错误一律抛 `com.starrocks.sql.analyzer.SemanticException`(不会被 `SparkDialect.parse` 捕获、不触发方言回退)。语法层的 4.2 "不支持"也用它。
- `<<`、`>>`、`>>>` → C3 的 `spark_shift_*`(构造方式与 FE-A 的 shiftleft 映射一致:通过 function translator 构造 `shiftleft/shiftright/shiftrightunsigned` 调用即可,由 FE-A 的映射接管);`a::T` → 与 `CAST(a AS T)` 完全相同的构造路径。
