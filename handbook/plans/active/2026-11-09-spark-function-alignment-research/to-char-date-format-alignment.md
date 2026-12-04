# to_char / date_format 在 Spark 方言的对齐方案(2026-11-09,方案讨论)

人的口径(2026-11-09):业务别名 nvl/to_char/to_date 保留;对齐基线先 Spark 3.5.2、再 4.2。
证据:【实测】本机 Spark 3.5.2(ansi=false)/ 4.2.0(ansi=true),空 conf,即 timeParserPolicy=EXCEPTION;用例 `scratchpad/spark-local/tc.sql`;SR 为测试实例 127.0.0.1:9030。

## 0. 现状更正

6e1c4ca 的 Oracle 写法**实际只在默认方言生效**。【实测】Spark 方言下:`to_date(s, fmt)` 走 Java 模式(`'yyyy-MM-dd HH:mm'` 正确);`to_char` 一律拒绝;`nvl` 两种方言结果相同。"保留"即维持现状:默认方言用 Oracle,Spark 方言用 Spark。

## 1. date_format

| 情形 | Spark 3.5.2 / 4.2【实测】 | SR Spark 方言现状 |
|---|---|---|
| 常量、可翻译(yyyy MM dd HH mm ss SSS E a h…) | 正常 | 翻译成 `%` 后调用 SR date_format,正确 |
| 非字面量格式串(`concat('yyyy','MM')`、列值) | 正常,逐行 | **拒绝**("must be a constant") |
| `YYYY`、`ww`、`u` | **两版都报 SparkUpgradeException**(EXCEPTION 策略) | 拒绝,与 Spark 一致 |
| 时区 `XXX`→`+08:00`,`z`→`CST` | 正常 | 拒绝 |
| `Q`、`qqq`、`LLL` | `1 Q1 Jan` | `%` 表达不了 |

方案:
- 新增 BE `spark_date_format(DATETIME, VARCHAR)`,按 Spark 3.x DateTimeFormatter 的字母表实现,用 Locale.US 文本。Spark 拒绝的字母(Y w W u e c 等)按同样口径报错。常量格式串只编译一次,列格式串逐行缓存。
- 映射在 Spark 方言解析/分析期完成:常量格式串且全部字母能精确翻译的,**保留现有 `%` 翻译**;其余映射到 `spark_date_format`。保留翻译是因为 `SimplifiedDateColumnPredicateRule` 能把 `date_format(dt,'%Y%m%d')='…'` 改写成分区裁剪。用 golden 用例保证两条路径在可翻译集合上输出相同。
- 时区字母:SR 的 DATETIME 就是会话时区下的墙上时间。偏移类字母(X x Z O)用 `state->timezone_obj()` 计算,在 D3 约定(两边时区相同)下与 Spark 一致。名称类(z、zzzz、V)第一期继续拒绝。
- 默认方言的 date_format 不变。
- 4.2 阶段:格式规则不变;差异只在非法字符串输入(3.5 返回 NULL,4.2 ANSI 报错)。这属于字符串→时间 CAST 的通用策略,不单独处理 date_format。

## 2. to_char

| 输入 | Spark 3.5.2【实测】 | Spark 4.2【实测】 | SR Spark 方言现状 |
|---|---|---|---|
| 数字 + 常量 fmt | `to_char(1234.5,'9,999.99')`→`1,234.50`;`'000'`→`012`;`'999.99MI'`→` 12.30-`;溢出→`##` | 同 3.5 | 拒绝 |
| 数字 + 列 fmt | 报错(NON_FOLDABLE_INPUT) | 同 | 拒绝,与 Spark 一致 |
| 日期/时间戳 | **报错**(只收 DECIMAL) | 等同 date_format | 拒绝 |
| 二进制 + `hex`/`base64`/`utf-8` | 报错 | `'4142'` 等 | 拒绝 |

方案:
- 3.5.2 阶段:新增 BE `spark_to_char(DECIMAL, VARCHAR 常量)`,实现 Spark 的 ToNumberParser 格式(0 9 . D , G $ S MI PR,位数不够输出 `#`)。整数/浮点先隐式转 DECIMAL;格式串必须是常量,在 FE 校验并预编译。`to_varchar` 是同义词,一并映射。`to_number`/`try_to_number` 共用同一个格式解析器,建议同批做,成本很小。
- 日期/二进制输入在 3.5.2 阶段继续拒绝,与 Spark 3.5 一致。
- 4.2 阶段:`to_char(日期/时间戳, fmt)` → `spark_date_format`;`to_char(binary, 'hex'|'base64'|'utf-8')` → `hex`/`base64`/CAST。这些在 3.5 是报错,因此不影响 3.5 的结果。
- 默认方言的 Oracle 别名不变。

## 3. 两个版本共存

- 只是"3.5 报错、4.2 有值"的差异(to_char 日期/二进制),直接按 4.2 的超集实现。
- 值不同的差异(非法输入 NULL 还是报错、`nvl('a',1)` 的类型、`decode` 返回类型),需要一个版本开关。开关必须在解析期读取,并固化进改写结果(换不同的函数名或加参数),否则持久化的视图会因查询会话不同而得出不同结果。这一条到 4.2 阶段再定。

## 4. 生产为 LEGACY(人确认 2026-11-09):基线改为 SimpleDateFormat

§1 中"按 DateTimeFormatter 实现、Y/w/u 报错"的说法作废,以本节为准。用例在 `scratchpad/spark-local/lg.sql`,结果在 `lg-v352.txt`、`lg-v42.txt`(ansi=true)、`lg-v42f.txt`(ansi=false)。

【实测】LEGACY 下,3.5.2 与 4.2(ansi=false)的结果**逐条相同**;4.2 开 ANSI 后只多了"非法输入报错"。所以两个版本的差异基本归结为 ANSI。

| 用例 | Spark LEGACY | SR Spark 方言现状 | 判定 |
|---|---|---|---|
| `date_format('2026-12-29','YYYY-ww')` | `2027-01` | 拒绝 | 补:周年、周序号 |
| `date_format(d,'u')` / `'D F W'` / `'a h k K'` | `1` / `5 1 2` / `PM 1 13 1` | 拒绝 | 补 |
| `'z XXX Z'` | `CST +08:00 +0800` | 拒绝 | 补(按会话时区) |
| `'…ss.SSSSSS'`(值 .123456) | **`.000123`**(S 表示毫秒数,按位数补零) | `.123456` | **静默不同**,必须改 |
| `'Q'` | 报错 | 拒绝 | 一致 |
| `to_date('2026-03-05','yyyy-mm-dd')` | **`2026-01-05`**(mm 是分钟,缺月份取 1 月) | NULL | 静默不同,按 Spark 对齐 |
| `to_date('2026-01-05abc','yyyy-MM-dd')`、`'2026-1-5'` | 2026-01-05(尾部忽略,位数宽松) | 同 | 一致 |
| `to_date('2026-13-01', …)`、`'2026-02-30'` | NULL(非宽松) | NULL | 一致 |
| `to_timestamp('….123456','…ss.SSSSSS')` | **NULL** | 能解析 | 静默不同 |
| `to_date('2026-01-05abc')`(1 参) | NULL(CAST 语义) | 2026-01-05 | 静默不同;属于字符串→日期 CAST,归 Batch 2 |
| `from_unixtime(0,'YYYY-MM-dd u')` | `1970-01-01 4` | 拒绝 | 补 |

方案调整:
- `spark_date_format`(以及 `from_unixtime` 带格式串)按 `java.text.SimpleDateFormat` 的格式化规则实现:字母 G y Y M L w W D d F E u a H k K h m s S z Z X;`S` 是毫秒数按位数补零;文本用 Locale.US。不识别的字母(Q 等)按 Spark 的口径报错。
- 解析类(`to_date`/`to_timestamp`/`unix_timestamp`/`to_unix_timestamp` 带格式串)新增 `spark_parse_datetime` 一族,按 SimpleDateFormat 的 `setLenient(false)` 加 `parse(String)` 实现:从头解析、忽略尾部;缺失的字段从 1970-01-01 00:00:00 取;`S` 按毫秒数解析。
- `%` 快速路径只保留能精确等价的字母(yyyy MM dd HH mm ss,以及解析时的同组字母);含 S、Y、w、u、z 等的一律走 `spark_*`。golden 用例对照 LEGACY 实测值。
- 版本:3.5.2 阶段按 ansi=false 实现。到 4.2 阶段,格式规则不变,只需在解析期按 ANSI 开关选择"非法输入返回 NULL"还是"报错"。§3 的版本开关因此可以收窄为一个 ANSI 开关。
