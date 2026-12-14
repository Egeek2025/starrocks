# 第 17 批审计:harness 加强(视图回读、严格比较、边界值矩阵)

施工说明:`batch17-harness.md`。基线 HEAD `fddfb951863`,集群 200.100.152.126:9030(b16fix2)。本批只改测试工具,
不改 FE/BE、不改 allowlist、不改集群配置;只在 `spark_diff` 库里建删对象(新表 `diff_edges`,临时视图 `b17vc_*`、
`b17st_*`,运行结束已全部删除,`SHOW FULL TABLES` 核对为 0)。证据:`research/evidence-b17/<运行名>/`(每个目录一个
`run.log` 与该次运行的全部原始输出)。

## 1. 结论

| 运行 | 探针 | 结果 | 新差异 |
|---|---|---|---|
| 1.1 视图回读 3.5(`viewcheck-3.5`) | 现有 36 组 1159 条 | pass 882、both_error 202、value 31、type 20、create 18、read 6、skipped 0 | 75 条探针,归 10 类(见 4.1) |
| 1.1 视图回读 4.2(`viewcheck-4.2`) | 同上 | pass 881、both_error 199、value 34、type 21、create 18、read 6、skipped 0 | 79 条探针,同 10 类(4.2 多 `v42_to_char_binary`、`v42_shift_*_types` 等) |
| 1.2 严格比较 3.5(`strict-3.5`) | 现有 36 组 | 常规比较 0 条新失败(只有 2 条既有的 allowlist 漂移,见 6.4);严格:type 9、neg_zero 1、type_unavailable 18 | 10 条探针,归 7 类(见 4.3) |
| 1.2 严格比较 4.2(`strict-4.2`) | 同上 | 与 3.5 完全相同 | 同上 |
| 1.3 矩阵 3.5(`matrix-3.5`,`--strict`) | `matrix_edges` 1680 条 | LEGACY 与 CORRECTED 相同:pass 1502、both_error 80、fail 98;严格:type 78、neg_zero 8 | 98 + 86,归 10 类(见 4.2、4.3) |
| 1.3 矩阵 4.2(`matrix-4.2`,`--strict`) | 同上 | pass 1496、both_error 80、fail 104;严格同 3.5 | 3.5 的全部 + 6 条(4.2 的 DECIMAL(38,0) 取负报错) |

矩阵的"普通模式"就是 `--strict` 运行里的常规比较(`results*.json`、`summary*.md`),严格清单另写在 `strict*.json/md`,
两者互不影响,所以矩阵只跑了 `--strict` 一次(每个版本),没有再单独跑一遍不带 `--strict` 的;见第 6.1 节。

最重要的发现(按影响排序,详见第 4 节):

1. **V6 视图绕过 DISTINCT 守卫,静默错值**:`err_distinct_unrewritten` 直接执行按 N-I6 守卫报错,存成视图后回读返回
   `3, 4`(Spark `2, 3`):`count(DISTINCT)`、`sum(DISTINCT)` 的 DISTINCT 丢了。
2. **V2a 视图里的 BIGINT 字面量回读成 INT,值错**:`shiftrightunsigned(-8L, 1)` 视图里是 `2147483644`(应
   `9223372036854775804`),`1L << 63` 是 `-2147483648`(应 `-9223372036854775808`)。EXPLAIN 证实回读后参数是 `INT,INT`。
3. **M5 `CAST(DATE/TIMESTAMP AS DOUBLE)` 值错**:Spark 分别是 NULL 和纪元秒(`-28800.0`),SR 返回 `19700101`、
   `19700101000000` 这种数字拼接。
4. **V7 视图里的二进制字面量变成字符串**(4.2):`to_char(x'4142', 'hex')` 直接 `4142`,视图里 `34313432`。
5. **V3 DISTINCT 聚合建不了视图**:`spark_sum(DISTINCT ..)`、`spark_avg(DISTINCT ..)`、`spark_percentile_approx(DISTINCT ..)`
   打印后 StarRocks 解析器读不回,`CREATE VIEW` 失败(12 条)。
6. **M1/M2 NaN 比较**:`NaN = NaN` SR 是 false(Spark true);`greatest(NaN, 0)` SR 是 0(Spark NaN)。常量与列都错。
7. **V1 `typeof` 在视图里总是 `varchar`**(28/30 条):EXPLAIN 显示回读后整列是常量 `'varchar'`,连 `typeof(id)` 也是。
8. **V5 视图里 GROUP BY 与 SELECT 的 `%` 打印不一致**:SELECT 打成 `spark_remainder(id, 3, 0)`,GROUP BY 打成
   `(id) % 3`,回读报 "must be an aggregate expression or appear in GROUP BY"(视图建成但查不了)。
9. **V4 FROM 子句缺省的 generator 打印成 `FROM null`**:`SELECT explode(sequence(..)) g` 子查询存视图失败。
10. **M4 SR 接受 Spark 拒绝的类型**:`abs(DATE/TIMESTAMP/BOOLEAN)`、BOOLEAN 的一元负号与 `+ - * / %`,Spark 报
    `DATATYPE_MISMATCH`,SR 返回值(58 条)。

## 2. 改动

全部在 `tools/spark-compat/diff/`:

- `run.py`
  - `--view-check`(1.1):只跑 SR,不跑 Spark、不用 allowlist。每条探针先直接执行(`viewcheck_direct*.jsonl`),再在
    一个 mysql 会话里依次执行 `CREATE VIEW b17vc_<tag>_<crc> AS <探针>`、`DESC`、`SELECT *`、
    `CREATE VIEW <名>__rb AS SELECT * FROM <名>`、`DESC <名>__rb`、两个 `DROP VIEW`,语句之间插标记行
    `SELECT 'B17MARK:<阶段>'`,出错时由最后一个标记判断失败在哪一步(mysql 遇错即停)。比较:
    - 值:直接结果与视图结果按文本比较,多行按多重集比较(所以带 ORDER BY 的探针不用跳过);文本不同但按类型解析
      后相等时标 `text_only`。
    - 列类型:`DESC <名>`(建视图时分析得到的 schema,即直接执行的类型)对 `DESC <名>__rb`(重新解析存储定义后
      的类型,即读视图的人拿到的类型)。选 DESC 而不选 mysql 协议元数据,是因为协议里 TINYINT 与 SMALLINT 都是
      SHORT、DECIMAL 没有精度(审计实测);不选 `typeof`,是因为它本身就是被测对象之一(见 V1)。
    - 状态:`pass`、`both_error`(直接执行与视图同样失败)、`skipped`(不是单条查询:开头不是
      SELECT/WITH/VALUES/FROM/TABLE/`(`,或去掉字符串后含 `;`)、`create`(建视图失败)、`read`(读视图、
      建回读视图或 DESC 失败)、`value`、`type`;探针里有 rand/now/current_* 等非确定函数时标 `nondeterministic`。
    - 视图名带前缀 `b17vc_`;运行开始与结束(含异常退出的 `finally`)都会删掉库里所有 `b17vc_`/`b17st_` 视图,
      中断后的残留下次运行自动清掉;单条探针中途失败时立即补删。
    - 输出 `viewcheck[_4.2].json/.md`、`viewcheck_raw*.jsonl`(每条探针各阶段原始输出)。
  - `--strict`(1.2):在常规比较之后另出清单 `strict[_4.2].json/.md`,不进 allowlist、`--update-allowlist`
    不会写入、不影响退出码。
    - 负零:Spark 侧的 DOUBLE/FLOAT 是 `Double.toString`/`Float.toString` 的文本(`SparkDiff.fmt`),带符号
      (`-0.0`);SR 侧 mysql 打印 `-0`。两侧都解析成 Python float 后用 `copysign` 比符号;数组、struct、map 递归。
    - 列类型:SR 侧对每条有结果的探针 `CREATE VIEW b17st_* AS <探针>; DESC`(同上,DESC 是分析得到的类型),
      用新映射 `sr_type_strict` 转成 Spark catalogString 后逐列对照 Spark schema。映射写在代码里
      (`STRICT_SR_TYPES`):TINYINT/SMALLINT/INT/BIGINT/LARGEINT 各保留本名(原 `sr_type_to_spark` 把
      TINYINT、SMALLINT 都当 int,严格模式不用它),FLOAT、DOUBLE、BOOLEAN、DATE 同名,DATETIME→timestamp,
      VARCHAR/CHAR/STRING→string,VARBINARY/BINARY→binary,DECIMAL/DECIMALV3/DECIMAL32/64/128(p,s)→decimal(p,s),
      `int(11)` 之类的显示宽度去掉,ARRAY/MAP/STRUCT 递归(struct 字段名去反引号、小写),NULL_TYPE→void。
      建不了视图的探针记 `type_unavailable`。
  - 新表 `diff_edges`(1.3 的列):`ensure_tables`/`load_data` 一起建;`--skip-load` 时如果它缺失或行数不对,
    只装这一张表,不重装 diff_t、diff_d38(避免打断别人正在读的表)。装数用 Spark 方言的
    `INSERT ... VALUES (CAST('<text>' AS <type>), ...)`:实测 stream load 与原生 CAST 都把 `'NaN'`、
    `'Infinity'` 变成 NULL,只有方言的 CAST 保留;装完用原生方言读回 `-0`、`nan`、`inf` 核对。
  - `StarRocks.script()`:多语句脚本,出错时保留已输出的行,并保留完整错误文本(原 `query()` 只取最后一行,
    "Failed to parse view ... Its definition is ..." 这种多行错误会被截成半句)。
- `gen_data.py`:`EDGE_COLUMNS`(12 种类型)、`EDGE_ROWS`(10 行:zero、negzero、nan、posinf、neginf、null、max、min、
  empty、tiny)与 `diff_edges.json`(全部存文本)。这是两侧共用的唯一定义,`run.py` 与生成器都从这里读。
- `src/SparkDiff.java`:读 `diff_edges.json`(全字符串 schema),再建临时视图
  `diff_edges AS SELECT id, CAST(c_x AS <type>) ...`,与 SR 用同一套 CAST;文件不存在时跳过。
- 新 `probes/gen_edges.py` 与生成结果 `probes/matrix_edges.sql`(1680 条,见第 3 节)。
- `README.md`:矩阵组、diff_edges 与两个新选项的说明。

验证:`python3 test_allowlist.py` 25 例通过;`sr_type_strict`、`zero_sign_issues` 手工核对(struct/map/array 嵌套、
DECIMAL128、`int(11)`、数组里的 -0.0);小组冒烟(b16_leftovers、math)后再跑全量。

## 3. 用法

```
# 视图回读(SR 会话的 spark_version 取 --spark-version;不跑 Spark)
python3 run.py --view-check --spark-version 3.5 --sr-host H --sr-port 9030 --skip-load [--only ...]
python3 run.py --view-check --spark-version 4.2 ...
# 严格比较(常规比较照旧,另出 strict*.json/md)
python3 run.py --strict --spark-version 3.5 ... 
# 矩阵
cd probes && python3 gen_edges.py      # 重新生成 matrix_edges.sql
python3 run.py --only matrix_edges [--strict] ...
```

矩阵的维度(`gen_edges.py`):12 种类型 × 各自适用的边界值(整数 4 个:0、NULL、max、min;FLOAT/DOUBLE 9 个:
0、-0.0、NaN、±Infinity、NULL、max、min、最小正数;两种 DECIMAL 各 4 个;STRING 7 个:'0'、'-0.0'、'NaN'、
'Infinity'、'-Infinity'、NULL、空串;DATE/TIMESTAMP 4 个:1970-01-01、NULL、9999-12-31、0001-01-01;BOOLEAN 3 个)
= 60 个 (类型, 边界值) × 14 种运算(`-x`、`x + 1`、`x - 1`、`x * -1`、`x / 2`、`x % 3`、`abs`、CAST 到 STRING、
CAST 到 DOUBLE、`x = x`、`x < 零值`、`least(x, 零值)`、`greatest(x, 零值)`、`coalesce(x, 零值)`)× 常量/列 2 份
= **1680 条**。常量是 `CAST('<text>' AS <type>)` 或 `DATE'..'`/`TIMESTAMP'..'`/`true`;列是
`... FROM diff_edges WHERE id = <行>`。tag `me_<类型>_<边界>_<运算>_<const|col>`。

运行耗时(本机到集群,单 run.py 串行):视图回读每版本约 12 分钟,矩阵 `--strict` 每版本约 16 分钟,现有组
`--strict` 每版本约 11 分钟,合计约 80 分钟。全部探针组都跑完,没有用子集。

## 4. 新差异清单(按根因归并)

"初判"三类:真实缺陷 / 已知差异 / 工具误报。"已登记"指 allowlist 或 `docs/en/sql-reference/Spark_sql_dialect.md`
里已有说明。条数是探针数(两版合计时分开写)。

### 4.1 视图回读(1.1)

| # | 根因 | 条数 3.5/4.2 | 代表探针 | 直接执行(SR) | 视图回读(SR) | 初判 |
|---|---|---|---|---|---|---|
| V1 | Spark `typeof` 存进视图后回读成常量 `'varchar'`(EXPLAIN:`10 <-> 'varchar'`;`typeof(id)` 也是) | 28/30 | `ansi_an_02` `select nvl('a',1), typeof(nvl('a',1))`;`p1_now_typeof` | `string`;`timestamp` | `varchar`;`varchar` | 真实缺陷(未登记;文档第 99 行只说了折叠 CAST 的 typeof) |
| V2a | 实参位置的 BIGINT 字面量按文本回读成 INT,**值错**(EXPLAIN:`spark_shift_right_unsigned[(-8, 1); args: INT,INT]`) | 1/3 | `v42_shift_function_forms_bigint` `shiftrightunsigned(-8L, 1)`;4.2 `v42_shift_left_types` `1L << 63`、`v42_shift_right_types` `-8L >>> 1` | `9223372036854775804`;`-9223372036854775808` | `2147483644`;`-2147483648` | 真实缺陷(文档第 98 行说"其他位置的整数字面量保留文本",没覆盖结果类型随实参变的函数) |
| V2b | 同一根因,只有列类型变:实参是窄字面量的运算结果变窄;折叠出的越界常量按值重新定型 | 20/21 | `math_pmod` `pmod(5,3)`;`ansi_an_65` `sequence(1,5,0)`;`ansi_an_42` `2147483647 + 1`;`ansi_err_04` `9223372036854775807L + 1`;`ansi_an_40` `cast(128 as tinyint)`;`cast_s_tinyint_boundary` `cast('-128' as tinyint)` | int;array\<int\>;int;bigint;tinyint;tinyint | tinyint;array\<tinyint\>;bigint;largeint;smallint;smallint(`-32768` smallint→int) | 真实缺陷(同上;值相同,但下游运算的溢出与类型会变) |
| V3 | DISTINCT 聚合的改写函数打印成 `spark_sum(DISTINCT ..)` 等,StarRocks 解析器读不回 | 12/12(其中 `dist_pct_grouped` 同时有 V5 的问题) | `dist_sum_dec` `SELECT sum(DISTINCT d) s FROM diff_t` | 有值 | `CREATE VIEW` 失败:"Failed to parse view ... SELECT spark_sum(DISTINCT `d`, 0)" | 真实缺陷 |
| V4 | 没有 FROM 的 generator(`SELECT explode(sequence(..))`)打印成 `FROM null CROSS JOIN LATERAL unnest(..)` | 2/2 | `math_pmod_rand_int` | 有值 | `CREATE VIEW` 失败 | 真实缺陷 |
| V5 | GROUP BY 里的 `x % 3` 打印成原生 `(x) % 3`,SELECT 里打印成 `spark_remainder(x, 3, 0)`,回读时两者不匹配 | 2/2 | `p1_pc_group` `select id % 3 k, percentile_cont(..) .. group by id % 3` | 有值 | 视图建成,`SELECT *` 报 "must be an aggregate expression or appear in GROUP BY" | 真实缺陷(视图建成后不可查,影响面大于 create 失败) |
| V6 | 视图路径绕过 N-I6 DISTINCT 守卫,DISTINCT 被丢掉 | 1/1 | `err_distinct_unrewritten` `SELECT count(DISTINCT x) c, sum(DISTINCT x) s FROM (SELECT 1 x UNION ALL SELECT 1 UNION ALL SELECT 2) t` | 报错 "Unsupported plan: DISTINCT aggregate .. was not rewritten"(allowlist 已登记,Spark 是 `2, 3`) | **`3, 4`** | 真实缺陷(严重:静默错值;直接执行的差异已登记,视图路径未登记) |
| V7 | 视图里的二进制字面量 `x'4142'` 回读成字符串 `'4142'` | 0/1 | `v42_to_char_binary` `to_char(x'4142','hex')` 等 | `4142, AB, AB, QUI=` | `34313432, 4142, 4142, NDE0Mg==` | 真实缺陷 |
| V8 | 回读视图(视图套视图)失败:自动生成的列名里含反引号(`spark_to_json(CAST(NULL AS struct<`a` int(11)>))`),存储定义引用这个列名时没有转义 | 4/4 | `p0_to_json_null_input`、`p0_mfe_null_entry` | 有值 | 第一层视图可读;`CREATE VIEW .. AS SELECT * FROM <视图>` 失败 | 真实缺陷(低;同时暴露自动列名带内部函数名 `spark_*`) |
| V9 | 自动列名重复,`CREATE VIEW` 报 Duplicate column name | 4/4 | `v42_ts_int_column` `select id, cast(dt as int), ..`(SR 把 `cast(dt as int)` 命名为 `dt`);`v42_date_minus_int` | 有值 | 建视图失败 | `v42_ts_int_column`:列命名差异(低);另 3 条(`v42_date_minus_int`、`v42_date_column_int`、`v42_user_words_function`)按 Spark 的命名规则也会重名,初判工具误报(未在 Spark 上实测建视图) |
| V10 | 两阶段 DOUBLE 求和顺序不定,两次执行差在大数抵消的末位 | 1/1 | `agg_two_phase_dbl` | `-4802352.142857` | `-4802352.151264347`(审计复跑直接执行又得到 `-4802352.178571999`) | 工具误报(常规比较对 aggregates 组用 1e-7 容差;视图回读是文本比较) |

另:`both_error` 中 3.5 与 4.2 的差别(如 `v42_bang_*`、`b16_map_two_keys` 4.2 两侧都报错)是版本语义本身,
不是视图问题;`v42_colon_cast` 在 4.2 归到 V1。没有探针被跳过(现有探针全是单条 SELECT/WITH)。

### 4.2 边界值矩阵,常规比较(1.3)

LEGACY 与 CORRECTED 结果完全相同;常量与列两份结论相同(除注明外)。

| # | 根因 | 条数 3.5/4.2 | 代表探针 | Spark | SR | 初判 |
|---|---|---|---|---|---|---|
| M1 | `NaN = NaN` 为 false | 4/4 | `me_dbl_nan_eq_col` `c_double = c_double`(NaN 行) | `true` | `0` | 真实缺陷(Spark 规定 NaN 等于 NaN) |
| M2 | `greatest(NaN, 0)` 不把 NaN 当最大 | 4/4 | `me_dbl_nan_greatest_const` | `NaN` | `0` | 真实缺陷(`least(NaN,0)=0`、`NaN < 0` 为 false 两边一致) |
| M3 | FLOAT 的 `-x`、`+ 1`、`- 1`、`* -1` 结果是 DOUBLE;只在 FLOAT 极值处值的文本可见 | 16/16(严格模式里同根因 72 条) | `me_fl_max_add_col` | `3.4028235E38`(float) | `3.4028234663852886e+38`(double) | 真实缺陷(类型;值本身是同一个 float) |
| M4 | SR 接受 Spark 拒绝的类型:`abs(DATE/TIMESTAMP/BOOLEAN)`、BOOLEAN 的 `-x` 与 `+ - * / %` | 58/58 | `me_bool_max_add_col` `c_bool + 1`;`me_date_zero_abs_const` | `[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]`;`[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]` | 有值 | 真实缺陷(缺分析期报错;`errors` 组已为 pmod 加过同类拒绝) |
| M5 | `CAST(DATE AS DOUBLE)` 与 `CAST(TIMESTAMP AS DOUBLE)` 用 StarRocks 的数字化日期 | 12/12 | `me_date_zero_castdbl_col`;`me_ts_zero_castdbl_col` | `NULL`;`-28800.0`(纪元秒,上海时区) | `19700101`;`19700101000000` | 真实缺陷(静默错值) |
| M6 | DATE 最大值 + 1 越界 | 2/2 | `me_date_max_add_col` | `+10000-01-01` | `NULL` | 已知差异(DATE 范围 1–9999,同文档第 204 行 `from_unixtime` 的说明;date 本身未单独登记) |
| M7 | DATE 最小值 - 1 | 2/2 | `me_date_min_sub_col` | `0001-12-31` | `0000-12-31` | 工具误报:SparkDiff 用 `java.sql.Date` 的年代年(公元前 1 年显示 0001);SR 的预期格里历 0000 年是对的 |
| M8 | Spark 4.2 对 DECIMAL(38,0) 极值取负/取绝对值报溢出 | 0/6 | `me_d38_max_neg_col` `-(c_dec38)` | 4.2:`[NUMERIC_VALUE_OUT_OF_RANGE] The -1000..0 rounded half up from -1.0E+38 cannot be represented as Decimal(38, 0)`;3.5:`-999..9` | `-999..9`(与 3.5 相同) | 待定:看起来是 Spark 4.2 自身的问题(结果明明可表示),建议需求负责人决定是否跟随;初判已知差异候选 |

矩阵没发现的(值得记录的"一致"):整数溢出回绕、`abs(INT_MIN)`/`abs(BIGINT_MIN)` 回绕
(两侧都是 `-2147483648`,与文档第 201 行"SR 返回正值"的说法不符,见第 6 节)、字符串到 DOUBLE 的 NaN/Infinity、
`CAST(DOUBLE AS STRING)` 的 `-0.0`/`NaN`/`4.9E-324`、DECIMAL 边界、`coalesce`、`x / 2`、`x % 3`。

### 4.3 严格比较(1.2,含矩阵的严格部分)

`normal` 列是同一探针常规比较的结果;严格清单不进 allowlist。3.5 与 4.2 完全相同。

| # | 根因 | 条数 | 代表探针 | Spark | SR | 初判 |
|---|---|---|---|---|---|---|
| S1 | FLOAT 运算结果是 DOUBLE(M3 的同一根因) | 矩阵 72 | `me_fl_zero_add_col` | float | double | 真实缺陷(类型) |
| S2 | 常量 `CAST('0' AS BIGINT)` 的运算结果折叠成 INT(只有值为 0 时) | 矩阵 6 | `me_bi_zero_add_const` `CAST('0' AS BIGINT) + 1` | bigint | int | 真实缺陷(低;非零的 max/min 不受影响,推测折叠后按值重新定型) |
| S3 | 负零丢失:浮点乘以 -1 | 矩阵 3 | `me_dbl_zero_mul_col`、`me_fl_zero_mul_col`、`me_str_zero_mul_col`(`'0' * -1`) | `-0.0` | `0` | 已知差异(文档第 206 行,b16 决定) |
| S4 | 负零丢失:`least(-0.0, 0.0)` | 矩阵 4(FLOAT/DOUBLE × 常量/列) | `me_dbl_negzero_least_col` | `-0.0` | `0` | 真实缺陷(低;Spark 取第一个参数) |
| S5 | 负零丢失:字符串列的一元负号 `-('0')` | 矩阵 1 | `me_str_zero_neg_col` | `-0.0` | `0` | 真实缺陷(低;b16 只把浮点列的一元负号改成 `negative`,字符串先转 DOUBLE 的路径仍走乘法) |
| S6 | 负零丢失:`percentile_cont` 插值结果 | 1 | `p1_pc_double` `percentile_cont(0.3) within group (order by f)` | `-0.0` | `0` | 真实缺陷(低) |
| S7 | 日期部件函数结果类型窄 | 2 | `dt_parts`、`dt_extract`:`year/month/day/hour/..(dt)`、`extract` | int | year smallint,其余 tinyint | 真实缺陷(类型;值一致) |
| S8 | 窗口排名函数结果类型 | 1 | `window_ranks` `row_number()/rank()/dense_rank()` | int | bigint | 真实缺陷(类型) |
| S9 | `grouping(g)` 类型 | 1 | `agg_grouping_sets` | tinyint | bigint | 真实缺陷(类型) |
| S10 | `size(null)` 类型 | 2 | `ansi_an_54`、`ansi_err_35` | int | tinyint | 真实缺陷(低;常量折叠) |
| S11 | NULL 类型:Spark 的 void | 2 | `nullif_null` `nullif(NULL,1)`;`explode_empty` `explode(array())` | void | boolean;int | 工具误报/已知(SR 没有 void 类型,映射表只能把 NULL_TYPE 记成 void,DESC 看不到) |
| S12 | `round('1.25', 1)` 结果类型 | 1 | `ansi_an_34` | double | decimal(38,1) | 已登记(常规比较已在 allowlist,normal=allowlisted) |
| — | type_unavailable(建不了视图,类型取不到) | 18 | 即 V3、V4、V9 的探针 | — | — | 同 V3/V4/V9 |

## 5. 分诊建议(供需求负责人)

- 视图打印器一组(V1、V2a/V2b、V3、V4、V5、V6、V7、V8):都在 b16 的 `SparkViewDefinitions` 打印路径上,
  V6、V2a、V7 是静默错值,建议优先;V2 的修法可能是"字面量在实参位置也按 b16 规则带类型"或"按函数签名决定";
  V6 需要先确认视图回读为什么不走 N-I6 守卫(回读 SQL 是原生方言的 `count(DISTINCT)`?)。
- 计算语义一组(M1、M2、M4、M5、S4–S6):M5 是静默错值,优先;M1/M2 是 NaN 排序/相等规则;M4 是缺少分析期拒绝。
- 类型一组(M3/S1、S2、S7–S10):只影响 `typeof`、视图列类型、下游溢出;适合合并成一批"结果类型对齐"。
- 工具一组(V9 的 3 条、V10、M7、S11):改 harness 即可(V10 对数值列按类型比较;M7 SparkDiff 改用
  `LocalDate`;S11 可在严格映射里把 SR 的 NULL 结果列跳过)。

## 6. 没把握的地方与限制

1. **矩阵的"普通模式"没有单独跑**:我用一次 `--strict` 运行同时拿到常规比较与严格清单(`--strict` 不改常规比较的
   任何逻辑,只在之后多一个清单)。如果需求负责人要求字面意义上的两次运行,可以补跑
   `--only matrix_edges`(约 8 分钟/版本)。
2. **`matrix_edges` 进了默认探针集**:之后任何不带 `--only` 的常规运行都会多出 98/104 条未登记差异(退出码 1)。
   施工说明要求不改 allowlist,所以我没登记;需求负责人分诊后要么登记、要么修,要么决定默认排除这一组。
3. **V9 三条按"Spark 也会重名"判为工具误报**,是按 Spark 的自动命名规则推断(`date - 7` 命名为
   `date_sub(..)`,`7 + date` 与 `date + 7` 都是 `date_add(..)`),没有在 Spark 上实际建视图验证。
4. **M8 判断成 Spark 4.2 自身的问题**,只看了报错文本(4.2 把 `-(99..9)` 算成 `-1.0E+38`),没查 Spark 源码。
5. **V2b 中折叠常量的类型**:`cast(128 as tinyint)`(非 ANSI 回绕为 `-128`)回读成 smallint,推测是负数字面量
   `-128` 被解析成 `-(128)`;没有读 FE 代码确认。
6. **视图回读用 DESC 比类型**:`DESC <视图>__rb` 代表"重新解析存储定义后的类型",依据是 b16 结论"回读的列不按存储
   的 schema 转换"和本批实测(`1.0E20D` 列 NULL 性在回读视图里变了,说明确实重新分析)。如果 FE 以后改成回读时
   按存储 schema 转换,这一列比较会失效(全部 pass),需要改用值比较或 typeof。
7. 文档第 201 行说 `abs(INT_MIN)` SR 返回正值,矩阵里 SR 是 `-2147483648`(与 Spark 一致),文档可能过时;未深究。
8. 两次严格运行都报了 2 条既有的 allowlist 漂移 `v42_natural_join_case`、`v42_natural_join_same_case`:SR 的报错
   文本在 b16fix2 上变短了(`Spark SQL syntax is not supported yet: NATURAL JOIN`),与本批改动无关,没动 allowlist。
9. 工作区里 `drafts-p2/progress-b16.md` 在我开始前就是已修改状态,不是本批改的。

## 7. 提交建议

1. 工具代码:`run.py`、`gen_data.py`、`src/SparkDiff.java`、`README.md`、`probes/gen_edges.py`。
   提交说明如 `[Tool] Spark diff harness: view read-back check, strict comparison, boundary-value matrix (batch 17)`。
2. 探针与证据:`probes/matrix_edges.sql`、`research/evidence-b17/`(6 个运行目录,共约 9 MB)、本文件。
