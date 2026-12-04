# Spark 方言函数对齐施工方案(B 方案)

- Status: draft(2026-11-09,已按评审修订;评审意见见本文末"修订记录")。catalog 的 §2.4/§2.4a/§5/§6 已按本文件回写。
- 上游:`2026-11-09-spark-function-alignment-catalog.md`(413 个名字的处置码)。本文件只讲"怎么施工",不重复名单。
- 结论先行:P0 共 7 项。`locate`、`now` 族纯 FE;`split_part`、`avg(DECIMAL)`、`ceil/floor(DECIMAL)` 是 FE 映射加 BE `spark_*`;`date_format` 族与 `to_char` 族各是一组 FE 映射加 BE 函数。日期格式与解析的基线是 **Spark 3.5.2 + `timeParserPolicy=LEGACY` + ansi=false**。类型类 6 项纯 FE(可选);NaN/Inf 分两级,第一级 20 个 `spark_*`(已实现);时区不改代码,走配置约定。

## 0. 决策记录(2026-11-09)

| 决策 | 选择 | 理由 |
|---|---|---|
| 环境约束 | 无历史 SQL,但存在非 Spark 方言的会话 | 默认方言、BI 工具、MySQL 客户端要保持 SR 语义 |
| 实现路线 | **B:方言级实现**,不改全局函数实现 | A(改原名实现)会让所有方言一起变成 Spark 语义 |
| 函数注册 | 原名**保留注册**;FE 表达不了的才新增 `spark_*` 并做名字映射 | 注册表是全局的,没有方言维度;撤掉原名等于废掉默认方言 |
| 绑定时机 | "按 Spark 语义"在 **Spark 方言的解析期或分析期**绑定到调用节点(`FunctionCallExpr.sparkDialect`,按节点而非会话),持久化文本里写的就是改写后的名字;**禁止**在 BE 运行期按会话 `sql_dialect` 切换同名函数 | 视图、物化视图、生成列存的是分析后的 SR 文本,会被任何方言的会话查询;运行期切换会让同一对象得出两种结果 |
| 对齐基线 | **先 Spark 3.5.2(ansi=false),再 4.2** | 人定 2026-11-09 |
| `timeParserPolicy` | **LEGACY**(生产取值,人确认 2026-11-09) | 日期格式与解析按 `java.text.SimpleDateFormat`;实测 3.5.2 与 4.2(ansi=false)在 LEGACY 下结果逐条相同 |
| 业务别名 `nvl`/`to_char`/`to_date` | **保留** 6e1c4ca 的默认方言 Oracle 写法;Spark 方言内一律按 Spark | 人定 2026-11-09。实测:Oracle 写法只在默认方言生效,Spark 方言下 `to_date` 已按 Java 模式解析,`to_char` 拒绝 |
| `ceil/floor(DECIMAL)` | `spark_ceil` / `spark_floor` | FE 两种写法都不可用(见 §2.5) |
| `avg(DECIMAL)` | `spark_avg`(BE 聚合) | FE 外层加 round 是两次舍入,值不同(见 §2.4) |
| `split_part` | `spark_split_part`(BE) | FE 用 `if`+`raise_error` 会必然报错(见 §2.2) |
| NaN/Inf | 做第一级(函数出口),第二级(排序/比较/分组)按业务 | 第一级成本可控,第二级动公共路径 |
| 时区 | 不改代码,部署约定 + 显式拒绝 | SR 没有 TIMESTAMP_LTZ 类型,属于类型系统缺口 |

**判定规则**(此后所有同名差异按此归类):

1. FE 能精确表达,且不改变子表达式的求值次数、不引入近似、不依赖 BE `if`/`case` 分支求值顺序的,走 FE 改写(R1 解析期 / R2 分析期)。R2 只能原地改名、改参数(`SparkFunctionRewriter.java:116-118`),不能在节点外层加壳。
2. FE 表达不了的(逐行数值结果、聚合内部语义、需要逐行报错),走 `spark_*` BE 函数 + FE 名字映射,原函数保留。
3. 类型系统级差异(TIMESTAMP_LTZ、DECIMAL 中间精度),显式拒绝或记为接受项,不允许静默不同。

## 1. 全量分层

| 差异类型 | 机制 | 本次涉及 |
|---|---|---|
| NULL / 参数边界 / 表达式形状 / 返回类型 | FE 改写 | `locate`、`position`、`now` 族、类型类 6 项 |
| 逐行数值结果 / 逐行报错 | `spark_*` BE | `split_part`、`ceil/floor(DECIMAL)`、`date_format` 族、`to_char` 族、NaN/Inf 第一级 |
| 聚合内部语义 | `spark_*` 聚合 | `avg(DECIMAL)`;已有 `spark_collect_list/set` |
| 类型系统 | 接受项 / 显式拒绝 | TIMESTAMP_LTZ、时区名称字母 |

## 2. P0 施工单(7 项)

### 2.1 `locate` / `position` 3 参

- 差异【实测 3.5.2 与 4.2 一致】:Spark 的 `start` 为 NULL 时返回 **0**,即使 needle/str 也是 NULL;SR 返回 NULL。空 needle 不是差异:Spark 在 `pos ≥ 1` 时总返回 1(`UTF8String.indexOf` 对空串直接返回 0),`pos ≤ 0` 时返回 0,SR 当前结果相同。
- 层:**FE 解析期改写**(`SparkStringFunctions.java:165-180` 已有 1/2 参包装)。
- 形状:`if(pos IS NULL, 0, locate(sub, str, pos))`。常量折叠后只剩一个分支。
- 注意:`pos` 为非常量时求值两次(`IS NULL` 与定位各一次)。`pos` 一般是常量或列;若评审要求严格单次求值,改走 BE。
- 测试:`locate(NULL,NULL,NULL)=0`、`locate('b','abc',NULL)=0`、`locate('',NULL,1)=NULL`、`locate('b','abc',0)=0`、`locate('b','abc',2)=2`、`locate('','abc',5)=1`、`locate('','abc',0)=0`;常量与列两种输入。

### 2.2 `split_part`

- 差异【实测 3.5.2 与 4.2 一致】:空分隔符 Spark **不切分**,part=±1 返回整串,其余返回 `''`;`part=0` 在运行期报错;任一参数为 NULL 返回 NULL(含空分隔符且 part 为 NULL)。SR 当前对空分隔符和 part=0 只处理常量并拒绝,拒绝文案"returns an empty string in Spark"与实测不符;列值为空串或 0 时静默走 SR 语义。
- 为什么不在 FE 做:SR 的 `VectorizedIfExpr` 总会求值 then 分支(`be/src/exprs/condition_expr.cpp:230-240`),`raise_error` 只要输入非 NULL 就抛异常(`string_functions.cpp:5050-5060`)。【实测】`if(g=0, raise_error('boom'), 'ok')` 在没有任何 `g=0` 的行时也报错;分支对调后,只要有一行 `g` 为 NULL 就报错。另外,`if(abs(part)=1, str, '')` 在 part 为 NULL 时返回 `''`,而 Spark 返回 NULL。严格说不是完全做不到——`if(part=0, raise_error(if(part=0,'msg',NULL)), split_part(...))` 只会在 `part=0` 的行抛错;但它依赖 then 分支总被求值的顺序、`part` 要求值 3 次、NULL part 还要再包一层,按判定规则 1 判为 FE 不可用。
- 层:**BE `spark_split_part(VARCHAR, VARCHAR, INT)` + FE 解析期改名**。逐行处理:NULL → NULL;空 delim → `abs(part)=1` 时返回 str,否则返回 `''`;其余同 SR `split_part`(负 part 从尾部计)。常量 `part=0` 在解析期直接报错。
- **运行期 `part=0` 返回 NULL(2026-11-11 代码评审 B2 修正,替换原"逐行报 Spark 同义错误"的设计)**。原设计的"逐行报错"和 CASE/IF 保护不能同时满足:BE 的 `VectorizedCaseExpr` 对整列求值所有分支(`be/src/exprs/case_expr.cpp:317/334/341`),任一未选中分支抛异常都会让整条查询失败,而 Spark 是按行惰性求值:【实测】`select case when n=0 then 'zero' else split_part('a,b', ',', n) end from (select 0 n union all select 1) t` 在 Spark 返回 `zero`/`a`,旧实现报 `[INVALID_INDEX_OF_ZERO]`。判定规则 1 要求不依赖 BE 分支求值顺序,因此改为运行期返回 NULL。常量 0 仍按 Spark 在分析期报错(`SparkStringFunctions.register("split_part", …)` 的 `constInt(c.arg(2))` 检查)。非常量 0 返回 NULL 而与 Spark 不同,登记为**接受项**,已写入 `docs/en/sql-reference/Spark_sql_dialect.md`(`function_status.csv` 没有 `split_part` 行——该函数不在 top20 清单内,`split` 行是另一个函数——因此 CSV 无对应行可改)。
- 测试:`split_part('a,b','',1)='a,b'`、`('a,b','',-1)='a,b'`、`('a,b','',2)=''`、`('a,b',',',NULL)=NULL`、`('a,b','',NULL)=NULL`、`('a,b',',',5)=''`、常量 `('a,b',',',0)` 分析期报错;列输入:有 0 行时该行返回 NULL、其余行正常(不报错)、列 delim 为空串时按不切分处理。

### 2.3 `now` / `current_timestamp` / `localtimestamp`

- 差异:Spark 是微秒精度,SR 是秒精度。`TimeFunctions::now` 已支持 0..6 精度(`functions.py:544-545`),取的是 `state->timestamp_us()`,同一查询内值相同;FE 折叠也有 INT 重载(`ScalarOperatorFunctions.java:909`)。
- 层:**FE 解析期改名**(`SparkDateTimeFunctions.java`):`now()` / `current_timestamp()` 改成 SR 的 `now(6)`;`localtimestamp` 同样处理(它是语法形式,parser 归一后走同一处)。
- 残留:仍返回 `DATETIME`(没有 TIMESTAMP_LTZ 类型),显示值与会话时区一致即可;见 §6。
- 测试:结果带 6 位小数;同一查询里多次调用的值相同;`current_timestamp`、`localtimestamp` 同。

### 2.4 `avg(DECIMAL)`

- 差异:Spark 返回 `DECIMAL(bounded(p+4,s+4))`,中间按大 scale 除、最终 HALF_UP;SR 的 scale 是 `s+6 / 12 / s`(`DecimalV3FunctionAnalyzer.java:756-770`),BE 在 `decimal_div_integer` 里已经按这个 scale 做过一次 HALF_UP 的 `div_round`(`arithmetic_operation.h:430-441`、`decimalv3.h:93-105`)。
- 为什么不在 FE 外层套 `round` 加 `CAST`:
  - 两次舍入。【实测】DECIMAL(10,2),101 行,总和 0.50:Spark 3.5.2 与 4.2 都返回 `0.004950`;SR `avg` 得 `0.00495050`,`cast(round(avg,6) as decimal(14,6))` 得 **`0.004951`**。
  - s≥8 时,SR 的 12 位不超过 s+4,没有多余位来决定舍入方向,差的是有效数字。
  - R2 只能原地改写,外层加壳做不到;窗口 avg 挂在分析函数节点下,改名会破坏聚合与窗口的识别。
- 层:**BE 聚合 `spark_avg`(仅 DECIMAL32/64/128)+ FE 分析期改名**(与 `spark_collect_list` 同一套机制)。
  - BE:复用 avg 的状态(sum、count)与 update/merge;finalize 直接用 sum/count 按 `min(s+4,38)` 位 HALF_UP **只除一次**。`agg/distinct.h:835` 的 `avg(DISTINCT)` 路径同步修改。
  - FE:返回类型 `DECIMAL(min(p+4,38), min(s+4,38))`;仅当实参是 DECIMAL 时把 `avg` 改名为 `spark_avg`,整数/浮点保持原名(两边都是 DOUBLE)。覆盖普通聚合、`DISTINCT`、窗口。
  - FE 返回类型落点:`spark_avg` 需要在 `DecimalV3FunctionAnalyzer` 里加**专门分支**。现有的 avg 尺度逻辑按函数名匹配(`AVG` 在 `DECIMAL_AGG_FUNCTION_WIDER_TYPE` 里),`spark_avg` 不会命中,会落到注册时的默认 DECIMAL128。
  - 物化视图改写:`spark_avg` 不参与现有 avg 的 rollup 改写,先记为接受项(Spark 方言建的物化视图不能用 avg 改写)。
- 测试:`avg(DECIMAL(10,2))` 类型 `DECIMAL(14,6)`;上面 101 行用例得 `0.004950`;`DECIMAL(20,8)` 三行 1/0/0 得 `0.333333333333`、类型 `DECIMAL(24,12)`;s=8、s=12 的边界;`DISTINCT` 与窗口;BE UT 覆盖三种 DECIMAL 宽度。

### 2.5 `ceil` / `floor(DECIMAL)`

- 差异:Spark 返回 `DECIMAL(p-s+1,0)`,精确;SR 只有 `DOUBLE → BIGINT` 重载,DECIMAL 隐式转成 DOUBLE(`functions.py:66-75`、`PrimitiveType.java:177-181`),大数会丢精度或溢出。
- 为什么 FE 做不了:
  - `CAST(x AS DECIMAL(p-s+1,0))` 是 **HALF_EVEN 舍入**,不是截断(`decimal_cast_expr.h:104-109`),直接用结果是错的;
  - 用 `truncate(x,0)` 拼 `CASE WHEN x > truncate(x,0) THEN 1 ELSE 0 END`,子表达式要**求值 2-3 次**,`ceil(rand())` 的语义被改。
- 层:**FE 分析期映射 + BE 新函数**。
  - BE:`gensrc/script/functions.py` 新增 `spark_ceil` / `spark_floor` 的 DECIMAL32/64/128 重载,实现复用 `MathFunctions::decimal_round` 的规则:ceil 用 `ROUND_CEILING`,floor 用 `ROUND_FLOOR`。
  - FE 返回类型:`DecimalV3FunctionAnalyzer` 加分支,返回 `DECIMAL(p-s+1, 0)`(照 `DECIMAL_ROUND_FUNCTIONS` 的写法,`DecimalV3FunctionAnalyzer.java:543-552`)。
  - FE 映射:插入点就是 `ExpressionAnalyzer.java:1241` 的 R2 钩子。它在子节点分析之后、`getAnalyzedFunction` 与隐式 CAST 之前,能看到 DECIMAL 实参。仅当实参是 DECIMAL 时把 `ceil`/`floor` 改名;DOUBLE/整数保持原名(Spark 的 `ceil(double)` 也是 BIGINT)。
  - 2 参 `ceil/floor(x, scale)`(catalog P1-3):【实测】Spark 中 `ceil(DECIMAL(6,3), 1)` 返回 `decimal(5,1)` 的 `2.4`;BE 新函数可以顺带提供 2 参重载(scale 必须是常量),本批可选。
- 测试:`ceil(999999999999999999999.99)` 精确;`ceil(-2.3)=-2`(类型 `decimal(5,0)`)、`ceil(2.3)=3`、`ceil(2.0)=2`;`ceil(DOUBLE)` 仍是 BIGINT;BE UT 覆盖三种 DECIMAL 宽度。

### 2.6 `date_format` 族(格式化)与日期解析族

**基线**:Spark 3.5.2,`timeParserPolicy=LEGACY`,即 `java.text.SimpleDateFormat`(格式化走 `FastDateFormat`,解析 `setLenient(false)` + `parse(String)`)。用例在评审者的 `scratchpad/spark-local/lg.sql`。

【实测】LEGACY 下 Spark 与 SR Spark 方言的现状对照(3.5.2 与 4.2 ansi=false 结果逐条相同):

| 用例 | Spark LEGACY | SR Spark 方言现状 | 判定 |
|---|---|---|---|
| `date_format('2026-12-29','YYYY-ww')` | `2027-01` | 拒绝 | 补 |
| `date_format(d,'u')` / `'D F W'` / `'a h k K'` | `1` / `5 1 2` / `PM 1 13 1` | 拒绝 | 补 |
| `date_format(ts,'z XXX Z')` | `CST +08:00 +0800` | 拒绝 | 补(按会话时区,见下) |
| `date_format(ts(.123456),'…ss.SSSSSS')` | **`.000123`**(S 是毫秒数,按位数补零) | `.123456` | **静默不同** |
| `date_format(ts, concat('yyyy','MM'))`、列格式串 | 正常,逐行 | 拒绝("must be a constant") | 补 |
| `date_format(ts,'Q')` | 报错 | 拒绝 | 一致 |
| `from_unixtime(0,'YYYY-MM-dd u')` | `1970-01-01 4` | 拒绝 | 补 |
| `to_date('2026-03-05','yyyy-mm-dd')` | **`2026-01-05`**(mm 是分钟,缺月份取 1 月) | NULL | **静默不同** |
| `to_timestamp('….123456','…ss.SSSSSS')` | **NULL** | 能解析 | **静默不同** |
| `to_date('2026-01-05abc','yyyy-MM-dd')`、`'2026-1-5'` | 2026-01-05 | 同 | 一致 |
| `to_date('2026-13-01',…)`、`'2026-02-30'`、`'bad'` | NULL | NULL | 一致 |

施工:

- **BE `spark_date_format(DATETIME, VARCHAR)`**:按 SimpleDateFormat 的格式化规则实现,字母 G y Y M L w W D d F E u a H k K h m s S z Z X 以及引号转义;`S` 是毫秒数按位数补零;文本用 Locale.US;周相关字母(Y w W u)按 Spark LEGACY 实测的周规则(周一起、`minimalDaysInFirstWeek` 按 Locale.US 的 SimpleDateFormat 默认,实现前用 golden 定死)。不识别的字母(Q 等)报 Spark 同义错误。常量格式串在 `prepare` 里编译一次;列格式串逐行编译并缓存最近一个。
  - 时区字母:SR 的 DATETIME 视为会话时区下的墙上时间,偏移类(X Z)用 `state->timezone_obj()` 计算;`z` 输出时区缩写,实测 Asia/Shanghai 为 `CST`;cctz 与 Java 的缩写对其他时区可能不同,golden 只覆盖部署约定的时区,其他时区记为接受项。
- **BE 解析族 `spark_to_date(VARCHAR, VARCHAR)`、`spark_to_timestamp`、`spark_unix_timestamp`**(带格式串的 `to_date` / `to_timestamp` / `unix_timestamp` / `to_unix_timestamp` / `date_format` 之外需要解析的位置):按 SimpleDateFormat 非宽松解析,从头解析、忽略尾部多余字符,数字字段位数宽松;缺失字段取 1970-01-01 00:00:00;`S` 按毫秒数解析;失败返回 NULL(ansi=false)。
- **FE 映射**(`SparkDateTimeFunctions.java` 现有的 Java→`%` 翻译):**格式化**在格式串是常量、且只含能精确等价的字母(yyyy MM dd HH mm ss 及分隔符/引号)时**保留现有 `%` 翻译**,以继续命中 `SimplifiedDateColumnPredicateRule` 的分区裁剪;其余情况(含 S Y w W u D F E a h k K z Z X、非字面量格式串)映射到 `spark_date_format`。**解析一律走 `spark_to_date` / `spark_to_timestamp` / `spark_unix_timestamp`,不做 `%` 翻译**。(2026-11-11 代码评审 I2/I3 修正:原设计"可精确翻译的常量格式保留 `%`"不成立,`str_to_date` / `unix_timestamp(str,fmt)` 允许值不覆盖格式的全部字段、接受 0 年、把 1970 年以前的瞬时钳成 0,而 Spark 分别返回 NULL / NULL / 负秒数。`JavaDateTimePatternTranslator.toMysqlParseFormatIfExact` 已删除。)
- 第一参数类型:SR 的 `date_format` 只收 DATETIME/DATE,不接受 VARCHAR;Spark 会把字符串隐式转 TIMESTAMP(按会话时区)。FE 映射到 `spark_date_format` 时必须显式补 `CAST(x AS DATETIME)`(解析族同理)。
- 默认方言的 `date_format` / `str_to_date` / 6e1c4ca 的 Oracle `to_date` 不变。
- 不在本条:1 参 `to_date('2026-01-05abc')`(Spark NULL,SR 2026-01-05)属于字符串→日期 CAST,归 Batch 2。
- 4.2 阶段:LEGACY 规则不变;只在 ANSI 开启时把"失败返回 NULL"改为报错(见 §9)。

### 2.7 `to_char` 族(数字格式化)

- 差异【实测 3.5.2 与 4.2 一致】:`to_char(1234.5,'9,999.99')`→`1,234.50`;`to_char(12,'000')`→`012`;`to_char(-12.3,'999.99MI')`→` 12.30-`;`to_char(1234.5,'$99,999.9')`→`$ 1,234.5`;位数不够→`##`;格式串非常量报 NON_FOLDABLE_INPUT;3.5.2 中日期/二进制输入报错(只收 DECIMAL)。SR Spark 方言当前一律拒绝。
- 层:**BE `spark_to_char(DECIMAL, VARCHAR)` + FE 解析期改名**。实现 Spark 的 `ToNumberParser` 格式(0 9 . D , G $ S MI PR);整数/浮点先隐式转 DECIMAL;格式串必须是常量,FE 校验并在 BE `prepare` 里编译。`to_varchar` 同义,一并映射。
- 同批建议:`to_number` / `try_to_number` 共用同一个格式解析器(catalog 当前为拒绝),成本小。
- 3.5.2 阶段:日期/二进制输入继续拒绝(与 Spark 3.5 一致)。
- 4.2 阶段:`to_char(日期/时间戳, fmt)` → `spark_date_format`;`to_char(binary, 'hex'|'base64'|'utf-8')` → `hex` / `base64` / CAST。这些在 3.5 报错,因此按超集实现不影响 3.5 的结果。
- 默认方言的 Oracle `to_char` 不变。
- 测试:上面的实测值逐条作为 golden;列格式串报错;DOUBLE/整数输入。

## 3. 类型类 6 项(可选,P1)

`sum(DECIMAL)`、`abs(整数)`、`array_position`、`grouping`、`percentile_approx`、`unhex`:值在 Spark 范围内一致,只差声明类型。

- 层:**FE 分析期**,不新增 BE 函数。注意 R2 只能原地改写,外层套 CAST 需要先给 R2 补"替换父节点子表达式"的能力,或改成解析期 R1;实现前先确认插入点。
- `sum(DECIMAL)` → `CAST(sum AS DECIMAL(min(p+10,38), s))`;`grouping` → `CAST AS TINYINT`;`array_position` → `CAST AS BIGINT`;`abs`/`percentile_approx`/`unhex` 按 catalog §2.6。
- 例外:`abs(整数)` 在最小值上的行为,Spark 3.5 ansi=false 是回绕,4.2 默认 ANSI 是报错。建议保留 SR 的真值并记录,4.2 阶段按 ANSI 开关再定。
- 每项 0.2-0.5d;收益低,按 D2 决定。

## 4. D1:NaN / Inf

**问题**:Spark 把 `NaN`/`±Inf` 当成值;SR 在函数出口统一改成 NULL(`math_functions.cpp` 的 `*_NAN_CHECK_*` / `*_INF_NAN_CHECK_*` 宏),另含非有限值输入的传播。差异不在格式,而在 `IS NULL`/`COALESCE`/聚合/排序整条链路。

**实测修正**:旧版把 `sqrt`/`asin`/`sin` 等一大片函数记为"NaN/Inf→NULL",其中一部分是探针假象——SR 的 `CAST('NaN' AS DOUBLE)` / `CAST('Infinity' AS DOUBLE)` 返回 NULL。改用算术产生的 NaN(`1e308*10 - 1e308*10`)和 ±Inf(`1e308*10`)重测后,真实差异收敛为 20 个 `spark_*`。

**第一级(已实现,2026-11-10,选项 A)**:为不带检查的实现注册 `spark_*`,FE 只在 Spark 方言下映射;默认方言不变。
- BE:`gensrc/script/functions.py` 新增 fn_id 400018-400037;`be/src/exprs/math_functions.{h,cpp}` 复用同一实现、去掉出口检查。
- 20 个函数:`spark_sqrt`、`spark_asin`、`spark_acos`、`spark_sin`、`spark_cos`、`spark_tan`、`spark_atan`、`spark_sinh`、`spark_cosh`、`spark_tanh`、`spark_cbrt`、`spark_exp`、`spark_pow`(`pow`/`power`)、`spark_atan2`、`spark_cot`、`spark_log2`、`spark_log`(2 参)、`spark_sign`(`sign`/`signum`)、`spark_ceil_double`、`spark_floor_double`。
- FE:`SparkMathAggFunctions.registerMath` 解析期改名;`SparkFunctionRewriter.rewriteCeilFloor` 分析期按参数类型把 FLOAT/DOUBLE 的 `ceil`/`floor` 改成 `spark_*_double`(整数、DECIMAL 保持原处理)。
- Spark 3.5.2(ansi=false)实测值:`sqrt(-1)`/`asin(2)`/`acos(2)` = NaN;`sin`/`cos`/`tan`/`atan`/`sinh`/`cosh`/`tanh`/`cbrt`(NaN) = NaN,`sin(Inf)` = NaN;`exp(710)` = Inf,`exp(NaN)` = NaN,`exp(-Inf)` = 0;`cot(0)` = Inf,`cot(Inf)` = NaN;`log2(0)`/`log2(-1)` = NULL,`log2(NaN)` = NaN,`log2(Inf)` = Inf;`log(1,2)` = Inf,`log(2,NaN)` = NaN,`log(2,0)` = NULL;`pow(0,-1)` = Inf,`pow(NaN,2)` = NaN,`pow(Inf,2)` = Inf;`atan2(NaN,1)` = NaN;`sign(NaN)` = NaN,`sign(Inf)` = 1;`ceil/floor(NaN)` = 0,`ceil(1e300)` = `INT64_MAX`,`floor(-1e300)` = `INT64_MIN`,`ceil(Inf)` = `INT64_MAX`,`ceil(-Inf)` = `INT64_MIN`。
- `ln`/`log10` 实测已一致(非正参数为 NULL,NaN/Inf 传播),不新增映射。
- 验证:BE `VecMathFunctionsTest.SparkUnaryMathKeepsNanAndInfinity`、`SparkBinaryMathKeepsNanAndInfinity`、`SparkLogAndCeilFloor` 通过;FE 同名覆盖 192 = `spark_*` 29 + 改写 57 + 拒绝 9 + 等价 88 + 接受 9;FE Spark 测试包 24 个类 237 个用例中首轮仅 2 个期望需更新(已修),修正后重跑的 3 个类 19 个用例通过。
- e2e(生产树重建集群):Spark 方言下边界值查询与 Spark 3.5.2 逐项一致(NaN/±Inf 保持为值,含 `log2(0)`=NULL、`sign(NaN)`=NaN、`ceil(1e300)`=`INT64_MAX`、`floor(-1e300)`=`INT64_MIN`);默认方言同一批查询回到原 SR 行为(NaN/Inf 为 NULL、`log2(0)`=-Inf、`sign(NaN)`=0、`ceil`/`floor` 越界饱和为 `INT64_MIN`);`EXPLAIN` 在 Spark 方言含 `spark_sqrt`/`spark_ceil_double`,默认方言 0 次。视图安全:默认方言建的 `ceil(cast(1.5 as double))` 视图在 Spark 会话查询返回 2 且计划里 `spark_*` 0 次,同一表达式直接写在 Spark 会话里则映射 2 次。
- 组合式 Spark 独有数学函数已实现(2026-11-10):`acosh`/`asinh`/`atanh`/`expm1`/`log1p`/`sec`/`csc`/`hypot` 改为 BE 直接执行 Spark 3.5.2 公式(`mathExpressions.scala@v3.5.2`),不再返回 NULL。BE 在 `gensrc/script/functions.py` 注册 fn_id 400038-400045(`spark_acosh`…`spark_hypot`),实现位于 `be/src/exprs/math_functions.{h,cpp}`;FE 仅在 Spark 方言下解析期改名(`SparkMathAggFunctions`)。代表值:`acosh(0.5)`=NaN、`asinh(-Inf)`=-Inf、`atanh(±1)`=±Inf、`atanh(2)`=NaN、`expm1(NaN/+Inf/710)`=NaN/Inf/Inf、`expm1(1e-20)`/`log1p(1e-20)`=1e-20(不为 0)、`sec(NaN/+Inf)`=NaN、`csc(0)`=+Inf、`hypot(Inf,NaN)`=+Inf,`log1p(x<=-1)`=NULL(与 Spark 的 `UnaryLogExpression` 一致)。验证:BE `VecMathFunctionsTest.Spark*` 4/4(新增 `SparkCompositeMathUsesTheSparkFormula`),FE `SparkFunctionAlignmentTest` 9/9(新增 `testCompositeMathFunctionsRunTheSparkFormula`)、`SparkFunctionDispositionTest` 1/1,同名覆盖计数仍为 192 = 29/57/9/88/9。e2e(2026-11-10,生产树重建并重启 9030 集群):`EXPLAIN` 显示 8 个调用全部落在 `spark_acosh`…`spark_hypot`;Spark 方言下与 Spark 3.5.2 逐项一致(`acosh(0.5)`/`acosh(NaN)`=NaN、`acosh(Inf)`=Inf、`asinh(-Inf)`=-Inf、`atanh(±1)`=±Inf、`atanh(2)`=NaN、`expm1(±Inf)`=Inf、`expm1(710)`=Inf、`expm1(1e-20)`=1e-20、`log1p(-2)`/`log1p(-1)`=NULL、`sec(NaN/Inf)`=NaN、`csc(0)`=Inf、`hypot(Inf,NaN)`=Inf)。非有限输入用 `sqrt(-1)`/`exp(710)`/`-exp(710)` 构造,因为 SR 的 `CAST('NaN'/'Infinity' AS DOUBLE)` 返回 NULL;客户端把 NaN/Inf 显示为 `nan`/`inf`,Spark 显示 `NaN`/`Infinity`,值相同。默认方言未新增这些名字(如 `atanh(double)` 仍不存在),原有行为不变。

**仍未做**:
- 结果类型已复核(2026-11-10,`DESCRIBE` 对照):Spark 3.5.2 的 `sign` 对所有参数类型返回 DOUBLE,整数参数的 `ceil`/`floor` 返回 BIGINT,`ceil(1.5)`(DECIMAL(2,1) 字面量)为 `DECIMAL(2,0)`、`ceil(DECIMAL(10,2))` 为 `DECIMAL(9,0)`;Spark 方言(`spark_sign`/`spark_ceil`/`spark_ceil_double`)逐项相同,不构成差异。默认方言的 `sign`(FLOAT)和 DECIMAL `ceil`/`floor`(BIGINT)保持 StarRocks 自身行为,不在对齐范围。
**第二级(按业务决定,默认不做)**:即使函数返回 NaN,Spark 里 `NaN = NaN` 为真、NaN 大于所有数、分组时 NaN 归一,而 SR 的比较用 `<`,没有这套语义。要做,需要在计划期加标志(FE 已知方言),改排序 `nulls_first/nan_first`、比较、分组键归一化:5-8 天 + 全量回归,风险在公共路径。业务不产生 NaN/Inf 时不做,记为接受项。

## 5. 防静默偏差(B 方案的关键护栏)

B 的结构性风险:漏映射等于静默走 SR 语义。

1. **覆盖测试(先做)**:枚举 `FunctionSet` 中与 Spark 同名的函数,断言每个名字恰好落在 `已改写 / 证明等价的白名单 / 显式拒绝 / spark_* 映射` 之一;新增或改名的函数会让测试失败。
2. **运行期保险**:只对 `isSparkDialect()` 为真的 `FunctionCallExpr` 节点检查,**不按会话 `sql_dialect` 判断**。同名函数既无改写也不在白名单时**直接报错**"该函数在 Spark 方言下未对齐",不静默执行;错误文案带上 catalog 的处置码。补用例:默认方言建视图(含同名函数),Spark 会话查询,不报错、结果不变。
3. **golden 对照**:`tools/spark-compat/golden/`,Spark 3.5.2(LEGACY、ansi=false)与 `sql_dialect='spark'` 两侧比对;`SparkSqlReplay` 回放真实语料。

## 6. D3:时区

**根因是类型**:Spark 3.5 的 `TIMESTAMP` 是 TIMESTAMP_LTZ,`TIMESTAMP_NTZ` 才是墙上时间;SR 只有 `DATETIME`(`PrimitiveType.java:57`),不区分 LTZ/NTZ。`now()` 已按会话时区取墙上时间(`time_functions.cpp:419-460`)。

**不改代码,部署约定**:

1. SR 的 `time_zone` 与 Spark 的 `spark.sql.session.timeZone` 设为同一值。
2. 两边时区相同、且时区无 DST 时,LTZ 与 DATETIME 的显示值相同;不要求 Spark 侧改用 `TIMESTAMP_NTZ`(存量 Hive 表按 LTZ 读,不现实)。
3. Asia/Shanghai 在 1986–1991 年有夏令时,"DST 缺口/重叠为零"只对 1992 年以后的值成立。

**记录为接受项**:跨时区 / DST 场景的 LTZ 语义;时区名称类字母的非部署时区缩写。`to_utc_timestamp`/`from_utc_timestamp`/`convert_timezone` 已 R1 改写,不在本条。

## 7. 验收

- 每个 P0:FE 单测断言改写后的 AST 形状 + golden 断言值/NULL/返回类型(常量与列两种输入)。
- BE 新函数(`spark_split_part`、`spark_avg`、`spark_ceil/floor`、`spark_date_format`、解析族、`spark_to_char`):BE UT(常量/列、NULL、边界)+ e2e。
- 验收线(沿用 catalog):413 个名字 100% 有处置码;207 个同名每个至少一条 golden;所有 `X` 有可读原因;`-` 的"静默不同"必须被 D1-D6 的接受项显式覆盖。
- **对默认方言的影响:全部为"无"**。每个 PR 需声明这一点,并附一条"默认方言建视图、Spark 会话查询"的用例。
- 可观测影响:新增的 `spark_*` 是全局内置函数,会出现在**所有方言**的 `SHOW FUNCTIONS` 里(`ShowExecutor.java:1223-1270` 不按 `isUserVisible` 过滤,该标志只参与函数复制);文档标注为内部函数。

## 8. 排期

| 顺序 | 内容 | 层 | 估时 |
|---|---|---|---|
| 0 | 覆盖测试骨架 + 运行期保险(按节点) | FE | 1d |
| 1 | `locate`/`position` 3 参 | FE | 0.5d |
| 2 | `now` 族精度 | FE | 0.5d |
| 3 | `ceil/floor(DECIMAL)`(BE 管线样板) | FE+BE | 1.5d |
| 4 | `split_part` | FE+BE | 1d |
| 5 | `avg(DECIMAL)` | FE+BE 聚合 | 1.5-2d |
| 6 | `date_format` 族 + 解析族(LEGACY) | FE+BE | 3-4d |
| 7 | `to_char` 族(+ `to_number`/`try_to_number` 可选) | FE+BE | 1.5-2d |
| 8 | D1 NaN/Inf 第一级 | FE+BE | 2-3d |
| 9 | 类型类 6 项(按 D2) | FE | 0.2-0.5d/项 |

核心链路约 11-13 人日(第 0-7 项),第 8 项单独排。4.2 阶段另排(§9)。

## 9. 4.2 阶段(3.5.2 完成后)

- 【实测】LEGACY 下 3.5.2 与 4.2(ansi=false)结果逐条相同;4.2 默认 ANSI 开启后,非法输入报错而非返回 NULL(`to_date('bad',…)`、`unix_timestamp('2026-13-01',…)` 等),另有 `nvl('a',1)` 类型推导、`decode` 返回类型等差异。
- "3.5 报错、4.2 有值"的(`to_char` 日期/二进制)直接按超集实现。
- **4.2 阶段之前必须解决(人确认 2026-11-11)**:B3,即 ANSI 字符串转整数在 CASE/IF 未选中分支也报错(整块报错)。4.2 默认 ANSI,这条在 4.2 下会成为常见的错误失败。推荐方案:BE 条件表达式在 Spark 方言节点上,对子树含"会报错表达式"(ANSI cast、`raise_error`、`spark_split_part` 等)的分支按行选择求值(先算条件,只对选中行构造子 chunk 求值,再按位置散回),其余分支保持整块求值。同时可把运行期 `split_part(…,0)` 由 NULL 改回与 Spark 一致的报错,消除 B2 的接受项。详见 `2026-11-11-spark-alignment-code-review-r2.md` §4。
- **生产 Spark 4.2 运行在 Java 21(人确认 2026-11-11)**:`Double.toString`/`Float.toString` 在 Java 19+ 输出最短往返位数,4.2 阶段 DOUBLE/FLOAT 转字符串与 percentile 回转改用 `digit_mode = SHORTEST`(3.5.2 阶段为 `JDK17`),由 FE 在解析期写入常量。详见 `2026-11-11-spark-alignment-code-review-r2.md` N-I8。
- 值不同的,用一个**解析期读取**的 ANSI/版本开关,把选择固化进改写结果(换函数名或加常量参数),禁止运行期读会话变量。开关设计到本阶段再定。

## 10. 待确认

1. 类型类 6 项做不做(D2);`abs(整数)` 是否保留 SR 的真值。
2. D1 第二级(NaN 排序/比较/分组)是否需要。
3. 时区是否接受"统一时区"的部署约定(不引入 LTZ 类型)。
4. `locate` 改写中 `pos` 被求值两次是否可接受;不接受则改走 BE。
5. `spark_avg` 不参与物化视图 avg 改写是否可接受。

## 11. 不在范围

- A 方案(全局改原名实现)。
- 给 SR 增加 TIMESTAMP_LTZ 类型。
- Spark 独有的 206 个函数(既定规则不新增)。
- `spark_string_to_int` / `spark_string_to_bigint`(仍是独立的设计问题)。
- 字符串→日期/数字的 CAST 语义(Batch 2)。

## 修订记录

2026-11-09 评审(onedata unified-udf 需求负责人会话,Opus 5.5;评审原文在 `handbook/plans/active/2026-11-09-spark-function-alignment-research/review-spark-alignment-execution.md`、`to-char-date-format-alignment.md`(2026-11-12 从 onedata 仓库迁入)):

- §2.1 删除空 needle 分支:原方案"`1 < pos ≤ len` 返回 pos"与实测不符,照做会引入缺陷。
- §2.2 改为 BE `spark_split_part`:FE 的 `if`+`raise_error` 会让查询必然报错,NULL part 处理也不对。
- §2.4 改为 BE 聚合 `spark_avg`:外层 round 是两次舍入(实测 0.004951 vs Spark 0.004950),而且 R2 不能外层加壳。
- §5.2 运行期保险改为按节点判定。
- §2.5 插入点定为 `ExpressionAnalyzer.java:1241`;补充 2 参形式。
- 新增 §2.6、§2.7、§9;基线定为 3.5.2 + LEGACY + ansi=false,先 3.5.2 再 4.2;保留默认方言 Oracle 别名。
- §6 时区去掉"Spark 侧改用 TIMESTAMP_NTZ"的要求,补 1986–1991 年夏令时说明。

2026-11-09 评审补充(实现方核对代码后加入):

- §2.2 措辞修正:FE 并非绝对做不到,而是依赖 `if` 分支求值顺序、`part` 求值 3 次,按判定规则 1 判为不可用。
- §2.4 补 `spark_avg` 的返回类型落点(`DecimalV3FunctionAnalyzer` 需专门分支,不会被现有 avg 名字匹配覆盖)。
- §2.6 补 `date_format` 第一参数的 VARCHAR→DATETIME 显式 CAST。
- §7 补新增 `spark_*` 在 `SHOW FUNCTIONS` 中全局可见的可观测影响。

## 12. 施工状态(2026-11-10)

P0 的 7 项全部落地。FE 层与 BE 层的分工(BE 函数全部为新增注册,原名保留,默认方言行为不变):

| 条目 | FE 层 | BE 函数 |
|---|---|---|
| §2.1 `locate`/`position` 3 参 | 解析期 `if(pos IS NULL, 0, ...)` | - |
| §2.2 `split_part` | 解析期改名(常量 part=0 直接报错) | `spark_split_part` |
| §2.3 `now` 族精度 | 解析期改为 `now(6)` | - |
| §2.4 `avg(DECIMAL)` | 分析期改名 + 返回类型 `DECIMAL(min(p+4,38),min(s+4,38))` + 参数加宽到 `DECIMAL128(38,s)` | `spark_avg`(聚合) |
| §2.5 `ceil`/`floor(DECIMAL)` | 分析期改名 + 返回类型 `DECIMAL(min(p-s+1,38),0)` | `spark_ceil`/`spark_floor` |
| §2.6 格式化族 | 常量且精确等价才保留 `%` 形式,其余(含列格式串、`S`)改名 | `spark_date_format` |
| §2.6 解析族 | 同上,另要求 y/M/d 齐全且不含 `yy`/`MMM`/`MMMM`/`E` | `spark_to_date`/`spark_to_timestamp`/`spark_unix_timestamp` |
| §2.7 `to_char` 族 | 解析期改名 + 参数规范化(DECIMAL 保 p/s,其它数值/字符串按 Spark 隐式转 `DECIMAL(38,18)`,日期/二进制报错) | `spark_to_char` |

验证证据(期望值全部由本机 Spark 3.5.2 + LEGACY + `Asia/Shanghai` + ansi=false 实测):

- **FE**:`com.starrocks.connector.parser.spark.*Test` 共 24 个类 / 236 个测试,全部通过。首轮唯一的失败是增量编译复用了编辑前的 `.class`,重新编译后 `SparkDateTimeFormatAlignmentTest` 9/9 通过。另新增 `SparkFunctionAlignmentTest.testViewKeepsTheStarRocksSemanticsWhenQueriedInASparkSession`:视图按存储的 SQL 文本在默认方言下重新解析,因此默认方言建的视图在 Spark 会话里查询仍走原生 `ceil`/`avg`,而同一会话直接写的调用走 `spark_*`。同名覆盖测试 `SparkFunctionDispositionTest` 见 §5.1 条目。
- **BE**:`starrocks_test --gtest_filter=SparkAvgAggregateTest.*:SparkCeilFloorTest.*:SparkDateFunctionsTest.*:SparkNumberFormatTest.*:SparkSplitPartTest.*` 共 48 个测试,全部通过。
- **e2e**:重建 BE(`strings starrocks_be` 可见全部 9 个 `spark_*`)与 FE jar 后重启集群,`/tmp/e2e_spark.sql` 的 8 组差分查询与本机 Spark 3.5.2 实测值逐项相同:`avg(DECIMAL(10,2))`=0.166667、`avg(DECIMAL(20,8))`=0.333333333333、`ceil/floor`=2/1、`split_part`=(b, abc, '', c)、`date_format`=(2027-01, `1 5 1 2`, `13:00:00.000123`)、解析族=(2026-01-05, 2026-01-05 13:00:00, NULL, NULL)、`to_char`=(`1,234.50`, `012`, ` 12.30-`)、`unix_timestamp`=1767589200。补充的 `yy`/`MMM`/`S` 解析用例也一致(`yy`→2026-01-05/2005-01-05,`SSS`→1767589200,`SSSSSS`→NULL,`Jan 5, 2026`→2026-01-05)。`EXPLAIN` 确认 9 个 `spark_*` 都留在计划里由 BE 执行,默认方言计划中 `spark_` 出现 0 次。
- **e2e(列输入,磁盘扩容后)**:建 `t_spark`(4 行,含 NULL、多种 DECIMAL 宽度、空串、毫秒时间戳、格式串列)后,9 组列查询与 Spark 同数据逐项一致:`avg` 按 id = 0.500000/1.000000000000 等,整列 `avg(dec8)` = 1.166666666667,`ceil/floor` = 1/0、0/0、3/2、NULL,`split_part` = b/abc/空串/NULL(含空分隔符 ±1 与 ±3),`date_format` 常量格式串 = (2026-02, `1 5 1 2`, 13:00:00.000123)/(2027-01, `2 363 5 5`, …)/(1970-01, `4 1 1 1`, …),列格式串 = (`2026-01-05 13:00:00`, `Dec 29, 2026`, `1970-01-01`, NULL),解析族列 = (`2026-01-05`, `2026-01-05 13:00:00`)/(`2026-01-05`, `2026-01-05 00:00:00`)/NULL/NULL,`to_char` 列 = (`    0.50`, `1.00000000`) 等,`unix_timestamp` 列 = (1767589200, NULL, NULL, NULL)。唯一差异是十进制零的显示形式(Spark 客户端显示 `0E-12`,SR 显示 `0.000000000000`),值相同。
- **e2e 暴露的第二个 bug(已修)**:`USE db` 在 Spark 会话里会把 mysql 客户端连接打断,因为 StarRocks 把 `database()` 实现为 `InformationFunction` 而非内置函数,Spark 语法解析出的普通调用无法解析(`No matching function: database()`),而客户端在 `USE` 之后必发 `SELECT DATABASE()`。修法:给方言映射补 `database`(仅 0 参),StarRocks-only 名称按规则保留;`SparkFunctionSemanticsTest` 新增用例,FE 全量 **236** 个测试通过。
- **e2e 暴露的语义边界**:`CAST(x AS DATETIME)` 是 StarRocks 类型名,Spark 解析器不接受,整条语句按 `enable_dialect_downgrade` 回退到 StarRocks 解析器,因而不走 Spark 函数改写(实测同一表达式 `AS TIMESTAMP` 得到 Spark 值,`AS DATETIME` 得到 `date_format` 的字面量格式串)。三种语言的方言文档已在该段落补充"用 Spark 类型名"的说明。
- **D1 第一级(2026-11-10)**:20 个 `spark_*` 已实现并接入 Spark 方言(BE fn_id 400018-400037,FE 解析期 `SparkMathAggFunctions` + 分析期 `SparkFunctionRewriter`),默认方言不变;详见 §4。BE 3 个 `VecMathFunctionsTest.Spark*` 用例通过;FE Spark 测试包 24 个类 237 个用例中,首轮仅 2 个期望需按新行为更新(已修),修正后重跑的 3 个类 19 个用例通过,覆盖计数 192 = 29/57/9/88/9;e2e 已用生产树重建 BE(`make starrocks_be` 0 error)与 FE jar 重启 9030 集群验证:Spark 方言边界值与 Spark 3.5.2 逐项一致、默认方言回到原 SR 行为、默认方言建的视图在 Spark 会话仍走原生函数(详见 §4)。仍未做:§5.2 运行期保险。
- **D1 组合式数学函数(2026-11-10)**:`acosh`/`asinh`/`atanh`/`expm1`/`log1p`/`sec`/`csc`/`hypot` 已实现;BE fn_id 400038-400045(`gensrc/script/functions.py`,实现见 `be/src/exprs/math_functions.{h,cpp}`)按 Spark 3.5.2 公式返回 NaN/±Inf/定义域结果(`acosh(0.5)`=NaN、`atanh(±1)`=±Inf、`expm1(710)`=Inf、`expm1(1e-20)`=1e-20、`sec(NaN)`=NaN、`csc(0)`=Inf、`hypot(Inf,NaN)`=Inf、`log1p(x<=-1)`=NULL),FE 仅在 Spark 方言下解析期改名(`SparkMathAggFunctions`);验证:BE `VecMathFunctionsTest.Spark*` 4/4(新增 `SparkCompositeMathUsesTheSparkFormula`)、FE `SparkFunctionAlignmentTest` 9/9(新增 `testCompositeMathFunctionsRunTheSparkFormula`)与 `SparkFunctionDispositionTest` 1/1,覆盖计数仍为 192 = 29/57/9/88/9。e2e(生产树重建、9030 集群):`EXPLAIN` 含全部 8 个 `spark_*`,Spark 方言结果与 Spark 3.5.2 逐项一致(含 NaN/±Inf/定义域边界,见 §4),默认方言行为不变。
- **`months_between` 对齐(2026-11-10)**:新增 BE 标量 `spark_months_between`(`be/src/exprs/spark_date_functions.{h,cpp}`,fn_id 400046/400047,2 参/3 参共用同一符号),按 Spark 3.5.2 `DateTimeUtils.monthsBetween` 实现:`year*12+month` 求整月差;两边 day 相同或都是各自月末(含闰年 2 月)时返回整数月;否则把 `(day1-day2)*86400 + 当日秒差` 按 31 天月折算(微秒按 `MICROSECONDS.toSeconds` 截断丢弃),`roundOff` 默认 true 时按 Java `Math.round` 语义 `floor(diff*1e8+0.5)/1e8` 舍入到 8 位,false 返回未舍入值;任一参数 NULL 返回 NULL。FE 解析期把 `months_between(a,b[,c])` 改写为 `spark_months_between(CAST(a AS DATETIME), CAST(b AS DATETIME)[, c])`,第三参不 cast;由于 StarRocks 会把数值/字符串隐式转 BOOLEAN,分析期 `SparkFunctionRewriter` 校验第三参必须是 BOOLEAN 或 NULL,否则按 Spark 报错;`SparkFunctionCatalog` 移除该拒绝项。`months_between` 在本行不是 StarRocks 内置函数,属 Spark 独有名(同 `to_char`/`to_varchar`),不计入 192 个同名函数的五类分区,分区仍为 192 = 29/57/9/88/9。验证:BE `SparkDateFunctionsTest` 15/15(新增 5 个用例)、FE 23/23(Alignment 10/10、Disposition 1/1、Semantics 12/12);e2e(生产树重建、9030 集群)5 组查询与 Spark 3.5.2 逐项一致:`mb_basic`=`1.96774194 / 2.0 / 2.0 / -1.96774194 / 1.967741935483871`、`mb_dates`=`1.96774194 / 1.0 / 1.0 / 13.0 / 0.48387097`、`mb_nulls`=全 NULL、`mb_cols`=`1.98185484 / 1.9818548387096775`、`mb_cols_last`=`1.0 / 1.0`;`EXPLAIN` 含 `spark_months_between`,第三参传 `0` 报 `Parameter 3 of function months_between requires the BOOLEAN type`(与 Spark 的 DATATYPE_MISMATCH 一致);默认方言无此函数的行为不变。
- **`cast` 列数据(Batch 2)对齐(2026-11-10)**:解析期 `SparkExprBuilder.visitCast` 对非常量、非 `TRY_CAST` 的 `CAST(x AS INT/BIGINT)` 打标记(`spark_cast_int_source`/`spark_cast_bigint_source`),分析期 `SparkFunctionRewriter.rewriteCastSource` 按源类型改写:字符串源 → `spark_string_to_int`/`spark_string_to_bigint`(ANSI 开启时 `_ansi` 变体,fn_id 400048-400051),其他源 → 单参 `coalesce(source)` 恒等包装以保留外层 CAST 语义且只求值一次;改写结果是显式函数调用,随视图定义持久化,不按会话门控,ANSI 选择在分析期固化。BE `spark_string_functions.{h,cpp}` 的解析器按 Spark `UTF8String.toInt/toLong` 实现(trim 0x00-0x20/0x7F、可选正负号、单个小数点向零截断、拒绝科学计数法、负累积+宽类型检测溢出;ANSI 严格形式拒绝小数并置错误)。Spark 3.5.2 实测:`'1.5'`=1、`'.5'`=0、`'1.'`=1、`'1e3'`=NULL、`'2147483648'`(INT)=NULL、`'9223372036854775808'`(BIGINT)=NULL、`'  -12.75 '`=-12、`'abc'`=NULL;ANSI 开时非法值报错、严格形式合法值(`'42'`/`' 42 '`)仍解析。验证:BE `SparkStringFunctionsTest` 5/5(35 个实测行 + BIGINT/ANSI),FE 联合回归 111/111(Alignment 14、Guard 6、Disposition 1、Semantics 12、SparkParser 12、ParserTest 66);e2e(生产树重建、9030 集群,与 Spark 3.5.2 逐项对照)`cast_col_int`=`1 / NULL / -12 / NULL / 0 / 1 / NULL / -1`、`cast_col_bigint`=`2147483648 / -2147483649 / 9223372036854775807 / NULL / 1`、`cast_col_nonstr`=`1 / 5` 全部一致;`EXPLAIN` 含 `spark_string_to_int`;ANSI 开时 `cast('1e3' as int)` 报 `Spark ANSI mode: invalid value '1e3' for CAST AS INT`;Spark 方言建的视图在默认方言查询仍走 `spark_string_to_int`;默认方言 `cast('1.5' as int)` 仍为 NULL。已记录残留:`TINYINT`/`SMALLINT` 目标(Spark `cast('1.5' as tinyint)`=1、SR=NULL)与分析器插入的隐式转换;`TRY_CAST` 实测两边一致。**【2026-11-11 代码评审 B3,已知差异】ANSI 严格解析的报错是整批(chunk)级的**:`VectorizedCaseExpr` 对整列求值所有分支(`be/src/exprs/case_expr.cpp:317/334/341`),`spark_string_to_*_ansi` 返回 `Status::InvalidArgument` 会让整条查询失败,因此 `case when s rlike '^[0-9]+$' then cast(s as int) else -1 end` 在 ANSI 下遇 `'abc'` 仍报错,而 Spark 按行惰性求值返回 `-1`、`12`。BE 没有"值真正被使用才报错"的延迟机制(`FunctionContext::set_error` 的记录经 `Aggregator::check_has_error` 等仍是查询级致命),要做到需改向量化执行引擎的分支求值,故不做 hack。ansi=false 基线不受影响;差异已写入 `docs/en/sql-reference/Spark_sql_dialect.md` 的 Cast leniency 条目与 `function_status.csv` 的 `cast` 行。**4.2(ANSI 默认开启)前必须解决。**
- **§5.2 运行期保险(2026-11-10)**:新增生产类 `SparkFunctionAlignment`(证明等价白名单 88、接受项 9、Spark 3.5.2 函数名单 424 条从测试资源迁到 `fe/fe-core/src/main/resources/spark/`),`ExpressionAnalyzer.visitFunctionCall` 在既有 Spark 改写之后检查 `isSparkDialect()` 节点:名字在 Spark 名单、StarRocks 有同名内置、且没有任何处置(改写/拒绝/等价/接受)时抛 `SemanticException` 并带 catalog 原因;`spark_*` 目标、StarRocks 不存在的名字、窗口/聚合直通名短路;只看解析期标记,不看会话变量,因此默认方言创建的视图/物化视图不受影响。验证:`SparkFunctionAlignmentGuardTest` 6/6(192 个同名函数全覆盖、合成未分类名报错、catalog 原因拼装、`json_object_keys` 仍报 No matching function、默认方言 `ceil` 视图在 Spark 会话返回 2 且计划无 `spark_*`);FE 联合回归 111/111;e2e:`aes_encrypt` 报 catalog 原因、`json_object_keys` 报 No matching function、默认方言建的 `ceil(1.5)` 视图在 Spark 会话返回 2。分类分区仍为 192 = 29/57/9/88/9。
- **DECIMAL avg/sum 溢出对齐(2026-11-10)**:新增 BE 聚合 `spark_avg`(`be/src/exprs/agg/spark_avg.h`)/`spark_sum`(`be/src/exprs/agg/spark_sum.h`),state 为 25 字节 `int128 sum + int64 count + uint8 overflowed`;累加按 `|sum| >= 10^min(p+10,38)` 与 int128 溢出检查,命中后置粘性标志并随两阶段合并传递;avg 先 `sum/count` 再乘 `10^(result_scale-arg_scale)`(checked multiply),HALF_UP 到 `min(s+4,38)`,装不进 `DECIMAL(min(p+4,38),min(s+4,38))` 时返回 NULL;空组/全 NULL 返回 NULL,count 用于区分空 partial state 与 sum=0。FE 在 `DecimalV3FunctionAnalyzer` 给 `spark_avg` 返回 `DECIMAL(min(p+4,38),min(s+4,38))`、`spark_sum` 返回 `DECIMAL(min(p+10,38),s)`,`SplitAggregateRule` 排除两阶段 distinct 改写,`ALWAYS_NULLABLE_RESULT_AGG_FUNCS` 登记。验证:BE `SparkAvgAggregateTest` 16/16、`SparkSumAggregateTest` 12/12(合计 6 个套件 69 个用例通过),FE 37/37;e2e(生产树重建、9030 集群)与 Spark 3.5.2 逐项一致:`avg(DECIMAL(10,2))`=0.166667 且类型 `decimal(14,6)`、`avg(单行 9e37)`/`avg(两行 9e37)`/`avg(两行 7.5e37)`=NULL、`avg(两行 1e30)`=1000000000000000000000000000000.0000、`sum(单行 9e37)`=90000000000000000000000000000000000000(类型 `decimal(38,0)`)、`sum(两行 9e37)`=NULL、`sum(10^38-1)`=原值、空组 NULL;默认方言同数据回到原 SR 行为(`avg`=0.16666667、类型 `decimal(38,8)`,`ceil` 仍为 BIGINT)。

实现期核对后对方案的修正:

- **§2.6 周规则**:`Y`/`w`/`W` 按 `java.util.Calendar` 的 Locale.US 默认(周日起、`minimalDaysInFirstWeek=1`),不是原文的"周一起"。实测 2026-12-29 的 `YYYY-ww` = `2027-01`。
- **§2.6 `z`**:cctz 只提供缩写,`zzzz` 也输出缩写(Java 输出长名)。部署时区实测 `CST`,与 Spark 一致;其它时区记为接受项。
- **§2.6 `S`**:是毫秒字段按字母个数补零,`...123456` 在 `ss.SSSSSS` 下输出 `.000123`,因此不得走 MySQL `%f`。
- **§2.6 "精确等价"集合收窄**:解析方向遇到 `yy`(二位年份 pivot 不同)、`MMM`/`MMMM`(SimpleDateFormat 短名长名都接受,MySQL `%b`/`%M` 各只认一种)、`E`(同理)一律改走 `spark_*`;格式化方向不受影响。
- **§2.6 带偏移的解析**:`Z`/`X` 按输入里的偏移算瞬时;`unix_timestamp('1970-01-01 16:00:00 +0800','... Z')` = `28800`,`+0000` 同为 `28800`,与 Spark 实测一致。
- **§2.7 `to_char` 只收数值**:日期/时间戳/二进制在 3.5.2 报错(已实测),本阶段保持拒绝;`DECIMAL256` 显式拒绝。溢出不是固定 `##`,而是按格式的数字位逐个输出 `#`(如 `'99.9'` → `##.#`);常量 NULL 格式串短路成 const NULL。
- **§2.4 定宽**:`spark_avg` 先除后定标(`sum/count`,再乘 `10^(to-from)`),`to = min(s+4,38)`,HALF_UP 除一次;乘法用 `__builtin_mul_overflow` 检查,避免大 sum、小 avg 时溢出。
- **§5.1 枚举测试已补**:`SparkFunctionDispositionTest` 把本机 Spark 3.5.2 `SHOW FUNCTIONS` 生成的 424 个函数名(资源 `fe/fe-core/src/main/resources/spark/spark_3_5_2_function_names.txt`,2026-11-10 由测试资源移入生产资源供 §5.2 运行期保险复用)与 FE `FunctionSet` 的内置函数求交,断言 192 个同名函数每个恰好落在五类之一:**`spark_*` 映射 29、改写 57**(解析期 `Spark2SRFunctionCallTransformer` + 分析期 `SparkFunctionRewriter`,后者的名字集合由新增的 `rewrittenNames()` 暴露)、**显式拒绝 9**、**证明等价白名单 88**(catalog 2.1)、**已记录接受项 9**;计数由测试打印并断言分区的和等于 192。D1 的 20 个数学函数已从接受项移入 `spark_*` 映射,只剩 `ln`/`log10`(实测已一致,暂留待 fuzz 确认);接受项桶存放方案已记录但不宣称等价的差异:2.6 的窄类型(`sum`/`abs`)、2.4 #24 探针(`any_value`/`max_by`/`min_by`/`map_entries`)、#10 JSON 文本(`get_json_object`)、#19 版本(`version`)。测试同时断言五类两两不相交、声明集合必须存在于本分支、每个 `spark_*` 目标都是内置函数,因此新增或改名的同名函数不归类会让测试失败。名单口径:语料/映射表反推的名单混入了 Spark 3.5.2 不存在的 MySQL 名(如 `dayname`/`monthname`),只能以 Spark 自身的 `SHOW FUNCTIONS` 为准;`to_char`/`to_varchar`/`to_timestamp`/`collect_list`/`collect_set` 在本行不是 StarRocks 内置函数,属 Spark 独有名,不计入同名交集。
