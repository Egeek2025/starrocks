# R1：Spark 3.5 → 4.2 SQL 迁移行为变更清单（方言层视角）

来源：`git -C /home/app/workspaces/spark show v4.2.0:docs/sql-migration-guide.md`（行号即该文件行号）。
配置默认值：`v4.2.0:sql/catalyst/src/main/scala/org/apache/spark/sql/internal/SQLConf.scala`（导出副本 `SQLConf-4.2.0.scala`，行号一致）与 `v3.5.2:` 同路径（`SQLConf-3.5.2.scala`），常量键解析自 `sql/api/.../SqlApiConfHelper.scala`。
方法：只读，未 checkout，未改任何文件。配置默认值由脚本解析 `buildConf(...)` 定义块得到，并对解析结果人工复核。
范围：迁移指南中 3.5→4.0、4.0→4.1、4.1→4.2 三节共 50 条（3.5.3→3.5.4 及更早小节不在范围内）。

"相关性"列是按"把 Spark SQL 文本翻译后在 StarRocks 上执行"判断的，属于调查者的初步分类，未在 StarRocks 上实测。

## 一、迁移指南条目（M1–M50）

列：编号 | 小节 | 指南行 | 要点 | 恢复旧行为的配置（4.2.0 默认） | 分类 | 方言层相关性与理由

### 3.5 → 4.0（指南 47–87 行）

| 编号 | 指南行 | 要点 | 恢复配置（4.2.0 默认） | 分类 | 相关性 · 理由 |
|---|---|---|---|---|---|
| M1 | 47 | `spark.sql.ansi.enabled` 默认开启（ANSI 语义：运行时报错而非返回 null） | `spark.sql.ansi.enabled=false` 或环境变量 `SPARK_ANSI_SQL_MODE=false`（默认 true，见 SQLConf.scala:5180–5189） | ANSI 相关 | 相关 · 决定 cast、越界、非法输入的报错或返回 null，翻译语义必须按 ANSI 对齐 |
| M2 | 48 | 无 `USING`/`STORED AS` 的 `CREATE TABLE` 由 `spark.sql.sources.default` 决定 provider，而非 Hive | `spark.sql.legacy.createHiveTableByDefault=true` 或环境变量 `SPARK_SQL_LEGACY_CREATE_HIVE_TABLE=true`（4.2 默认为 false，见 SQLConf.scala:6524） | DDL-DML | 相关 · 决定建表格式（parquet 与 hive），翻译 DDL 时 provider 不同，目标表语义不同 |
| M3 | 49 | `create_map`、`map_from_arrays`、`map_from_entries`、`map_concat` 插入时把 key 的 -0.0 归一化为 0.0 | `spark.sql.legacy.disableMapKeyNormalization=true`（默认 false，SQLConf.scala:5061） | 函数语义 | 相关（弱） · 仅当查询对 -0.0 与 0.0 作为 map key 有区分时结果不同 |
| M4 | 50 | `spark.sql.maxSinglePartitionBytes` 默认由 `Long.MaxValue` 改为 `128m` | 设为 `9223372036854775807`（4.2 默认 "128m"，SQLConf.scala:933） | 其他 | 不相关 · 只影响物理计划分区 |
| M5 | 51 | 读 SQL 表时改用 `spark.sql.files.ignoreCorruptFiles` / `ignoreMissingFiles`，不再读 core 的 `spark.files.*` | 无专门开关（两者默认均为 false，SQLConf.scala:2745） | 数据源与文件格式 | 不相关 · 数据源读取配置 |
| M6 | 52 | 读表遇 `AccessControlException`、`BlockMissingException` 即使开了 ignoreCorruptFiles 也直接失败 | 无 | 数据源与文件格式 | 不相关 · HDFS 读取异常 |
| M7 | 53 | `spark.sql.hive.metastore` 不再支持 Hive 2.0.0 之前版本 | 无 | 其他 | 不相关 · Hive metastore 版本支持 |
| M8 | 54 | 移除 `hive-llap-common` 依赖 | 无（手动把 jar 加入 classpath） | 其他 | 不相关 · 依赖打包 |
| M9 | 55 | `spark.sql.parquet.compression.codec` 不再支持 `lz4raw`，改用 `lz4_raw` | 无 | 数据源与文件格式 | 不相关 · Parquet 写入编解码 |
| M10 | 56 | 非 ANSI 模式下 timestamp 转 byte/short/int 溢出时返回 null，不再回绕 | 无专门开关（随 ANSI 关闭生效） | 类型推导与隐式转换 | 相关 · cast 溢出语义，StarRocks 的溢出行为需另行核对 |
| M11 | 57 | `encode()`/`decode()` 只支持 US-ASCII、ISO-8859-1、UTF-8、UTF-16BE/LE、UTF-16、UTF-32 | `spark.sql.legacy.javaCharsets=true`（默认 false，SQLConf.scala:7087） | 函数语义 | 相关 · 可用字符集集合收窄，翻译层需限制或映射 |
| M12 | 58 | `encode()`/`decode()` 遇不可映射字符报 `MALFORMED_CHARACTER_CODING`，3.5 时为乱码替换 | `spark.sql.legacy.codingErrorAction=true`（默认 false，SQLConf.scala:7097） | 函数语义 | 相关 · 非法字节的结果从乱码变为报错，StarRocks 行为需核对 |
| M13 | 59–64 | 带 `spark.sql.legacy` 前缀的 datetime rebase 配置被删除，改用 `spark.sql.parquet.*` / `spark.sql.avro.*` 新键（5 个子条目） | 新键：`spark.sql.parquet.int96RebaseModeInWrite`、`...datetimeRebaseModeInWrite`、`...int96RebaseModeInRead`、`spark.sql.avro.datetimeRebaseModeInWrite`、`...InRead`（4.2 默认均为 CORRECTED，见 SQLConf.scala:6344/6356/6371/6401/6413） | 数据源与文件格式 | 不相关 · 文件读写 rebase |
| M14 | 65 | `spark.sql.orc.compression.codec` 默认由 snappy 改为 zstd | `spark.sql.orc.compression.codec=snappy`（4.2 默认 "zstd"，SQLConf.scala:1785） | 数据源与文件格式 | 不相关 · ORC 写入压缩 |
| M15 | 66 | `spark.sql.legacy.allowZeroIndexInFormatString` 废弃，`format_string` 应改用 1 基索引（`1$`、`2$`…） | 无需恢复；开关本身默认 false（SQLConf.scala:3692） | 函数语义 | 相关 · 翻译 `format_string` 时索引基准不同 |
| M16 | 67 | Postgres JDBC 读 `TIMESTAMP WITH TIME ZONE` 固定为 TimestampType（不再受 `preferTimestampNTZ` 影响） | `spark.sql.legacy.postgres.datetimeMapping.enabled=true`（默认 false，SQLConf.scala:6139） | 数据源与文件格式 | 不相关 · JDBC 数据源映射 |
| M17 | 68 | Postgres JDBC 写 TimestampType 为 `TIMESTAMP WITH TIME ZONE` | 同 M16（`spark.sql.legacy.postgres.datetimeMapping.enabled`，默认 false） | 数据源与文件格式 | 不相关 · JDBC 写入映射 |
| M18 | 69 | MySQL JDBC 读 TIMESTAMP 固定为 TimestampType | `spark.sql.legacy.mysql.timestampNTZMapping.enabled=true`（默认 false，SQLConf.scala:6103） | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M19 | 70 | MySQL 读 SMALLINT 为 ShortType；MEDIUMINT UNSIGNED 读为 IntegerType | 无开关，指南建议 cast | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M20 | 71 | MySQL 读 FLOAT 为 FloatType（原为 DoubleType） | 无开关，指南建议 cast | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M21 | 72 | MySQL 读 BIT(n>1) 为 BinaryType（原为 LongType） | `spark.sql.legacy.mysql.bitArrayMapping.enabled=true`（默认 false，SQLConf.scala:6095） | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M22 | 73 | MySQL 写 ShortType 为 SMALLINT（原为 INTEGER） | 无开关，指南建议先转 IntegerType | 数据源与文件格式 | 不相关 · JDBC 写入 |
| M23 | 74 | MySQL 写 TimestampNTZType 为 DATETIME（原为 TIMESTAMP） | `spark.sql.legacy.mysql.timestampNTZMapping.enabled=true`（默认 false，SQLConf.scala:6103） | 数据源与文件格式 | 不相关 · JDBC 写入 |
| M24 | 75 | Oracle 写 TimestampType 为 `TIMESTAMP WITH LOCAL TIME ZONE` | `spark.sql.legacy.oracle.timestampMapping.enabled=true`（默认 false，SQLConf.scala:6114） | 数据源与文件格式 | 不相关 · JDBC 写入 |
| M25 | 76 | MsSQL 读 TINYINT 为 ShortType（原为 IntegerType） | `spark.sql.legacy.mssqlserver.numericMapping.enabled=true`（默认 false，SQLConf.scala:6078） | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M26 | 77 | MsSQL 读 DATETIMEOFFSET 为 TimestampType（原为 StringType） | `spark.sql.legacy.mssqlserver.datetimeoffsetMapping.enabled=true`（默认 false，SQLConf.scala:6086） | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M27 | 78 | DB2 读 SMALLINT 为 ShortType（原为 IntegerType） | `spark.sql.legacy.db2.numericMapping.enabled=true`（默认 false，SQLConf.scala:6123） | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M28 | 79 | DB2 写 BooleanType 为 BOOLEAN（原为 CHAR(1)） | `spark.sql.legacy.db2.booleanMapping.enabled=true`（默认 false，SQLConf.scala:6131） | 数据源与文件格式 | 不相关 · JDBC 写入 |
| M29 | 80 | `spark.sql.legacy.ctePrecedencePolicy` 默认由 EXCEPTION 改为 CORRECTED：内层 CTE 同名定义优先，不再报错 | 指南未写恢复值（按 3.5 默认推断为 EXCEPTION；4.2 默认 CORRECTED，SQLConf.scala:5948） | 解析与语法 | 相关 · 嵌套 WITH 同名 CTE 的解析优先级，翻译层若依赖 Spark 语义需对齐 |
| M30 | 81 | `spark.sql.legacy.timeParserPolicy` 默认由 EXCEPTION 改为 CORRECTED：ANSI 下解析失败报 `CANNOT_PARSE_TIMESTAMP`，非 ANSI 返回 NULL | 指南未写恢复值（4.2 默认 CORRECTED，SQLConf.scala:6004） | 日期时间 | 相关 · 日期解析失败的结果（NULL 或报错）与格式模式，直接影响日期翻译 |
| M31 | 82 | `!` 不再作为 `NOT` 的非前缀写法：`expr ! IN (...)`、`expr ! BETWEEN ...`、`col ! NULL` 报语法错误 | `spark.sql.legacy.bangEqualsNot=true`（默认 false，SQLConf.scala:7117） | 解析与语法 | 相关 · 翻译层若接受 `!` 作为 NOT 会与 Spark 4.2 行为不一致；输入里出现这些写法在 4.2 会直接报错 |
| M32 | 83 | 视图默认容忍查询列类型变化并用 cast 补偿（`spark.sql.legacy.viewSchemaCompensation`） | `spark.sql.legacy.viewSchemaCompensation=false`（4.2 默认 true，SQLConf.scala:2373） | 视图与元数据 | 不相关 · 视图由 Spark 目录管理的 schema 补偿；仅当翻译层展开视图定义时才相关 |
| M33 | 84 | 视图可通过 `spark.sql.legacy.viewSchemaBindingMode` 控制对底层查询变化的响应；关闭后 `DESCRIBE EXTENDED`/`SHOW CREATE TABLE` 不再输出该子句 | `spark.sql.legacy.viewSchemaBindingMode=false`（4.2 默认 true，SQLConf.scala:2365） | 视图与元数据 | 不相关 · 视图元数据展示，不影响 SELECT 文本翻译 |
| M34 | 85 | Storage-Partitioned Join 的 `spark.sql.sources.v2.bucketing.pushPartValues.enabled` 默认改为 true | `spark.sql.sources.v2.bucketing.pushPartValues.enabled=false`（4.2 默认 true，SQLConf.scala:2160） | 数据源与文件格式 | 不相关 · V2 数据源分区联接 |
| M35 | 86 | `sentences` 在 `language` 非空且 `country` 为空时改用 `Locale(language)`，不再固定 `Locale.US` | 无开关 | 函数语义 | 相关（弱） · 分句结果随 locale 变化；StarRocks 是否有对应函数需另查 |
| M36 | 87 | 读文件源表时尊重查询选项（如分隔符），此前首次计划缓存后忽略后续选项 | `spark.sql.legacy.readFileSourceTableCacheIgnoreOptions=true`（4.2 默认 false，SQLConf.scala:6559） | 数据源与文件格式 | 不相关 · 文件源读取 |

### 4.0 → 4.1（指南 42–43 行）

| 编号 | 指南行 | 要点 | 恢复配置（4.2.0 默认） | 分类 | 相关性 · 理由 |
|---|---|---|---|---|---|
| M37 | 42 | Parquet 读取：所有请求字段都缺失时，不再假定 struct 整体为 null，改为读取文件中存在的额外字段判断 nullness | `spark.sql.legacy.parquet.returnNullStructIfAllFieldsMissing=true`（4.2 默认 false，SQLConf.scala:1681） | 数据源与文件格式 | 不相关 · Parquet 读取 |
| M38 | 43 | Thrift Server 的 GetColumns 返回 1 基 ORDINAL_POSITION（原为 0 基） | `spark.sql.legacy.hive.thriftServer.useZeroBasedColumnOrdinalPosition=true`（4.2 默认 false，定义于 `sql/hive/src/main/scala/org/apache/spark/sql/hive/HiveUtils.scala:232–237`） | 视图与元数据 | 不相关 · Thrift 元数据接口，不是 SQL 文本 |

### 4.1 → 4.2（指南 27–38 行）

| 编号 | 指南行 | 要点 | 恢复配置（4.2.0 默认） | 分类 | 相关性 · 理由 |
|---|---|---|---|---|---|
| M39 | 27 | Shuffle 默认开启 order-independent checksum；校验不一致时回滚并重跑下游 stage，无法回滚则作业失败 | `spark.sql.shuffle.orderIndependentChecksum.enabled=false` 与 `spark.sql.shuffle.orderIndependentChecksum.enableFullRetryOnMismatch=false`（两者 4.2 默认 true，SQLConf.scala:1008 / 1023） | 其他 | 不相关 · 执行层 shuffle 容错 |
| M40 | 28 | Derby JDBC 数据源支持被废弃 | 无 | 数据源与文件格式 | 不相关 · JDBC 数据源 |
| M41 | 29 | `CustomTaskMetric` 新增默认方法 `mergeWith`，非可加指标的连接器需覆盖 | 无（API 变更） | 数据源与文件格式 | 不相关 · 数据源连接器 API |
| M42 | 30 | 虚拟 `system` catalog 新增 `system.builtin`、`system.session`；2 段引用 `builtin.func()`、`session.func()` 改为先查 system 再查当前 catalog 的 mini-path，持久 schema 同名时可能被遮蔽 | `spark.sql.legacy.persistentCatalogFirst=true`（4.2 默认 false，SQLConf.scala:2482） | 解析与语法 | 相关 · 2 段函数名的解析顺序，翻译层对 `builtin.`/`session.` 前缀的映射需区分 |
| M43 | 31 | `CREATE/DROP TEMPORARY VIEW|FUNCTION` 允许 `session`、`system.session` 限定符；其他限定符报 `INVALID_TEMP_OBJ_QUALIFIER` | 无 | DDL-DML | 相关（弱） · 仅当翻译层处理 Spark 临时对象 DDL 时相关 |
| M44 | 32 | 新增 SQL 标准 `PATH` 特性：`SET PATH`、`current_path()`、基于 path 的未限定名解析；`spark.sql.path.enabled`（默认 false）、`spark.sql.defaultPath`（默认 ""）；未启用时 `SET PATH` 报 `UNSUPPORTED_FEATURE.SET_PATH_WHEN_DISABLED` | 特性为 opt-in，无需恢复；默认 `spark.sql.path.enabled=false`（SQLConf.scala:2493），`spark.sql.defaultPath=""`（SQLConf.scala:2503） | 解析与语法 | 相关（弱） · 未限定名解析与 `SET PATH` 语句的处理 |
| M45 | 33 | 同一 `WITH` 内 CTE 名按大小写不敏感检测（解析期），大小写冲突报 `DUPLICATED_CTE_NAMES`，与 `spark.sql.caseSensitive` 无关 | 无（始终大小写不敏感） | 解析与语法 | 相关 · 翻译输出若保留此类 WITH，Spark 4.2 侧解析期报错 |
| M46 | 34 | `NATURAL JOIN` 求公共列时遵循 `spark.sql.caseSensitive`，大小写不同的列名可能改变连接键与结果 | 随 `spark.sql.caseSensitive`（默认 false，SQLConf.scala:1384） | 解析与语法 | 相关 · 连接键选择与结果，翻译层若展开 NATURAL JOIN 需按同一大小写规则 |
| M47 | 35 | SQL UDF 的参数名与无参内置函数（`current_user`、`current_date`、`current_time`、`current_timestamp`、`user`、`session_user`、`grouping__id`）同名时，函数体中的裸引用解析为内置函数而非参数 | `spark.sql.legacy.allowUdfParameterToShadowParameterlessFunction=true`（4.2 默认 false，SQLConf.scala:3662） | 函数语义 | 相关（弱） · 仅在翻译 SQL UDF 体时相关 |
| M48 | 36 | `SET CATALOG <name>` 对裸名先按会话变量解析，存在则用其值作为 catalog 名；否则按字面 catalog 名 | 无；用字符串字面量 `SET CATALOG 'name'` 强制字面解释 | 解析与语法 | 相关（弱） · 翻译 `SET CATALOG` 时需区分变量与字面名 |
| M49 | 37 | `Observation.get` 在收集指标出错时抛出异常，不再静默返回空结果 | 无 | 其他 | 不相关 · DataFrame/Observation API |
| M50 | 38 | `GROUP BY GROUPING SETS (())`（及空 `CUBE()`、`ROLLUP()`）视为总计，对空输入返回一行（此前返回零行） | `spark.sql.analyzer.lowerEmptyGroupingSetToGlobalAggregate.enabled=false`（4.2 默认 true，SQLConf.scala:319） | 函数语义 | 相关 · 空输入聚合的行数语义，StarRocks 对应行为需核对 |

## 二、SQLConf 已有配置默认值变化（3.5.2 → 4.2.0）

列：配置名 | 3.5.2 默认（定义行） | 4.2.0 默认（定义行） | 性质 | 迁移指南

性质标记：真实 = 生效值改变；等价 = 生效值相同，仅写法不同；环境 = 默认取决于环境变量；fallback = 默认经 fallbackConf 派生。

### 2a 真实变化（21 项）

| 配置名 | 3.5.2 默认 | 4.2.0 默认 | 指南 |
|---|---|---|---|
| spark.sql.ansi.enabled | `sys.env.get("SPARK_ANSI_SQL_MODE").contains("true")` 即 false（3198/3207） | `!sys.env.get("SPARK_ANSI_SQL_MODE").contains("false")` 即 true（5180/5189） | M1 |
| spark.sql.legacy.createHiveTableByDefault | true（4152） | `sys.env.get("SPARK_SQL_LEGACY_CREATE_HIVE_TABLE").contains("true")` 即 false（6524） | M2 |
| spark.sql.maxSinglePartitionBytes | Long.MaxValue（554） | "128m"（933） | M4 |
| spark.sql.orc.compression.codec | "snappy"（1194） | "zstd"（1785） | M14 |
| spark.sql.legacy.ctePrecedencePolicy | EXCEPTION（3793） | CORRECTED（5948） | M29 |
| spark.sql.legacy.timeParserPolicy | EXCEPTION（定义 3805） | CORRECTED（定义 6004） | M30 |
| spark.sql.sources.v2.bucketing.pushPartValues.enabled | false（1493） | true（2160） | M34 |
| spark.sql.legacy.nullInEmptyListBehavior | true（4337） | 无默认值，`createOptional`（6748–6756；注释称默认随 ANSI 决定，见 6745–6746） | 未出现 |
| spark.sql.optimizer.canChangeCachedPlanOutputPartitioning | true（1536） | false（2301） | 未出现 |
| spark.sql.session.localRelationCacheThreshold | 64*1024*1024（定义 4378，默认 4384） | 1024*1024（定义 6828，默认 6834） | 未出现 |
| spark.sql.sources.v2.bucketing.enabled | false（1483） | true（2150） | 未出现 |
| spark.sql.execution.arrow.enabled | false（2810） | true（4399） | 未出现 |
| spark.sql.execution.pandas.convertToArrowArraySafely | false（2977） | true（4874） | 未出现 |
| spark.sql.execution.pythonUDF.arrow.enabled | false（2951） | true（4775） | 未出现 |
| spark.sql.execution.pythonUDTF.arrow.enabled | false（2959） | true（4821） | 未出现 |
| spark.sql.avro.datetimeRebaseModeInRead | EXCEPTION（4047） | CORRECTED（6413） | M13 只写键改名，未写默认值变化 |
| spark.sql.avro.datetimeRebaseModeInWrite | EXCEPTION（4032） | CORRECTED（6401） | 同上 |
| spark.sql.parquet.datetimeRebaseModeInRead | EXCEPTION（4013） | CORRECTED（6384） | 同上 |
| spark.sql.parquet.datetimeRebaseModeInWrite | EXCEPTION（3979） | CORRECTED（6356） | 同上 |
| spark.sql.parquet.int96RebaseModeInRead | EXCEPTION（3997） | CORRECTED（6371） | 同上 |
| spark.sql.parquet.int96RebaseModeInWrite | EXCEPTION（3964） | CORRECTED（6344） | 同上 |

（以上 21 项中，前 6 项与 M 条目直接对应；`spark.sql.legacy.nullInEmptyListBehavior` 的默认值被删除，4.2 中行为由 ANSI 决定。）

### 2b fallback 派生（生效值未变）

| 配置名 | 3.5.2 默认 | 4.2.0 默认 | 说明 |
|---|---|---|---|
| spark.sql.columnVector.offheap.enabled | false（514） | fallbackConf → `spark.memory.offHeap.enabled`，默认 false（SQLConf.scala:894；core `internal/config/package.scala:466–472`） | 生效值未变 |
| spark.sql.thriftServer.interruptOnCancel | true（1412） | fallbackConf → `spark.sql.execution.interruptOnCancel`，默认 true（SQLConf.scala:2005；定义 1983–1987） | 生效值未变 |

### 2c 环境相关（生产环境无变化）

| 配置名 | 3.5.2 默认 | 4.2.0 默认 | 说明 |
|---|---|---|---|
| spark.sql.planChangeValidation | false（320） | `Utils.isTesting`（625） | 生产为 false，测试为 true |

### 2d 等价（仅写法变化，生效值相同）

| 配置名 | 3.5.2 | 4.2.0 | 说明 |
|---|---|---|---|
| spark.sql.adaptive.logLevel | "debug"（669） | Level.DEBUG（1085） | 等价 |
| spark.sql.planChangeLog.level | "trace"（291） | Level.TRACE（599） | 等价 |
| spark.sql.codegen.factoryMode | FALLBACK.toString（1688） | FALLBACK（2607） | 等价 |
| spark.sql.error.messageFormat | PRETTY.toString（4347） | PRETTY（6796） | 等价 |
| spark.sql.hive.caseSensitiveInferenceMode | NEVER_INFER.toString（1346） | NEVER_INFER（1929） | 等价 |
| spark.sql.mapKeyDedupPolicy | EXCEPTION.toString（3775） | EXCEPTION（5932） | 等价 |
| spark.sql.parquet.outputTimestampType | INT96.toString（990） | INT96（1542） | 等价 |
| spark.sql.sources.partitionOverwriteMode | STATIC.toString（3155） | STATIC（5089） | 等价 |
| spark.sql.storeAssignmentPolicy | ANSI.toString（3178） | ANSI（5152） | 等价 |
| spark.sql.streaming.stateStore.compression.codec | "lz4"（1951） | CompressionCodec.LZ4（3268） | 等价 |
| spark.sql.timestampType | TIMESTAMP_LTZ.toString（3700） | TIMESTAMP_LTZ（5853） | 等价 |
| spark.sql.avro.deflate.level | Deflater.DEFAULT_COMPRESSION（3507） | CodecFactory.DEFAULT_DEFLATE_LEVEL（5628） | 表面不同，两者取值是否相同未在仓库内核实（Avro 常量未查） |

### 2e 已删除的配置（3.5.2 有、4.2.0 无）

- spark.sql.hive.verifyPartitionPath（3.5.2 定义 1263，默认 false）
- spark.sql.optimizer.runtimeFilter.semiJoinReduction.enabled（3.5.2 定义 373，默认 false）

## 三、相关条目统计

- 相关（含弱相关）：19 条：M1、M2、M3、M10、M11、M12、M15、M29、M30、M31、M35、M42、M43、M44、M45、M46、M47、M48、M50。
- 不相关：31 条。
- 按分类（全部 50 条）：ANSI 相关 1；函数语义 7；类型推导与隐式转换 1；日期时间 1；解析与语法 7；视图与元数据 3；DDL-DML 2；数据源与文件格式 23；其他 5。合计 50。
- 按分类（相关 19 条）：ANSI 相关 1（M1）；函数语义 7（M3、M11、M12、M15、M35、M47、M50）；类型推导与隐式转换 1（M10）；日期时间 1（M30）；解析与语法 7（M29、M31、M42、M44、M45、M46、M48）；DDL-DML 2（M2、M43）；视图与元数据 0；数据源与文件格式 0；其他 0。合计 19。

## 四、对方言层影响最大的 10 条

1. M1：ANSI 默认开启，cast、越界、非法输入改为报错，翻译语义需按 ANSI 对齐。
2. M30：`timeParserPolicy` 默认 CORRECTED，ANSI 下解析失败报 `CANNOT_PARSE_TIMESTAMP`，非 ANSI 返回 NULL。
3. M10：非 ANSI 下 timestamp 转 int 类型溢出返回 NULL 而非回绕。
4. M50：`GROUP BY GROUPING SETS (())` 对空输入返回一行。
5. M2：无 USING 的 `CREATE TABLE` 默认 provider 由 Hive 改为 parquet。
6. M46：`NATURAL JOIN` 公共列判定遵循 `spark.sql.caseSensitive`。
7. M29：嵌套 WITH 同名 CTE 内层优先，不再报错。
8. M31：`!` 不再可作为非前缀 NOT，`expr ! IN (...)` 等写法报语法错误。
9. M12：`encode`/`decode` 遇不可映射字符报错（`MALFORMED_CHARACTER_CODING`），不再输出乱码。
10. M42：2 段函数名 `builtin.f()`、`session.f()` 先查 system 命名空间，再查当前 catalog。

备选：M11（encode/decode 字符集收窄）、M15（format_string 索引基准）、M45（大小写冲突 CTE 名解析期报错）。

## 五、未决与注意

- M29、M30 指南未写恢复值，上表"恢复"列只给出 4.2 默认；旧值（EXCEPTION/LEGACY）属推断，需人确认。
- 2a 中 Rebase 相关 6 项的默认值变化，指南只写了键改名（M13），未直接写默认值变化，结论来自 SQLConf 解析。
- 2a 里 `spark.sql.execution.arrow.enabled`、`pandas.convertToArrowArraySafely`、`pythonUDF/UDTF.arrow.enabled`、`bucketing.enabled`、`canChangeCachedPlanOutputPartitioning`、`localRelationCacheThreshold` 共 8 项，指南未出现，但按定义属于真实默认值改变。
- `spark.sql.legacy.createHiveTableByDefault` 与 `spark.sql.ansi.enabled` 的 4.2 默认取决于环境变量 `SPARK_SQL_LEGACY_CREATE_HIVE_TABLE`、`SPARK_ANSI_SQL_MODE`，部署环境若设置了这些变量，实际默认值不同。
- 解析器对 4.2 中 8 个 `= {` 块形式的定义（4.1 新增的 pipelines 与 `useLegacyXMLParser`）未解析，但它们在 3.5.2 中不存在，不影响 2 节的对比结果。
- 相关性判断是调查者按"翻译后在 StarRocks 执行"的场景给出的初步分类，未在 StarRocks 上验证；StarRocks 侧行为（M10、M12、M50、M45、M31 等）均需另查。
- 迁移指南中 3.5.3→3.5.4 及更早小节未纳入。
