# 一期期望值(实测原文汇总,2026-11-12)

配置:Spark 3.5.2 + JDK17 / Spark 4.2.0 + JDK21,`ansi=false`、`timeParserPolicy=LEGACY`、session 时区 Asia/Shanghai;SR 为 127.0.0.1:9030 Spark 方言。原始输出:`out-p1v352.txt`、`out-p1v42.txt`、`out-p1sr.txt`,对照 `cmp-p1.txt`;完整报错原文 `out-p1e-v352.txt`、`out-p1e-v42.txt`。编号对应 `p1.sql` 行号。

## V1 时间戳/日期转整数(#1–#6)

| 输入 | 3.5.2 int / bigint / smallint / tinyint | 4.2 | SR 现状 |
|---|---|---|---|
| `timestamp'2300-01-01 00:00:00'` | 1823828608 / 10413763200 / 27264 / -128 | NULL / 10413763200 / NULL / NULL | 551129920 / 23000101000000 / -27840 / 64 |
| `timestamp'1900-01-01 00:00:00'` | 2085949353 / -2209017943 / 4009 / -87 | NULL / -2209017943 / NULL / NULL | -834317504 / 19000101000000 / 21312 / 64 |
| int 边界 `2038-01-19 11:14:07`、`…:08`、`1901-12-14 04:45:52`、`…:51` | 2147483647、-2147483648、-2147483648、2147483647 | 2147483647、NULL、-2147483648、NULL | 均错 |
| tinyint 边界 `1970-01-01 08:02:07`/`08:02:08`;smallint `17:06:07`/`17:06:08` | 127、-128;32767、-32768 | 127、NULL;32767、NULL | 均错 |
| 小数秒 `1969-12-31 23:59:59.5`→int、`1970-01-01 08:00:00.999`→int、`07:59:59.999`→bigint | -28801、0、-1 | 同 3.5 | 均错 |
| `cast(date'2026-01-01' as int)` | NULL | NULL | 20260101 |

规则:秒数 = floorDiv(epoch 微秒, 1e6)(按会话时区解释墙上时间);3.5 取低位截断到目标宽度(`long.toInt/toShort/toByte`);4.2 超出目标范围返回 NULL;bigint 两版都是秒数本身。DATE → 整数两版都是 NULL。
**SR 现状把 DATETIME 当 `yyyyMMddHHmmss` 数字转,bigint 也错,DATE 也错:这是 3.5 的缺陷(r2 N-S7 需扩大到全部整数宽度与 DATE 源)。**

## V2 空分组集(#7–#10)

- `count(*), grouping_id() … where 1=0 group by grouping sets (())`:3.5 `[]`;4.2 `[(0, 0)]`。
- 非空输入 `group by grouping sets (())`:两版 `[(1, 0)]`。
- 4.2 空输入的其他聚合:`count(*)=0, sum=NULL, max=NULL, collect_list=[]`。
- `group by a grouping sets (())`:两版空输入都是 `[]`(不属于"恰好一个 () 且无其他 GROUP BY 表达式",不改写)。SR 现状对该写法报 "must be an aggregate expression",是 3.5 缺口。
- SR 现状不接受无参 `grouping_id()`(r2 N-S8)。

## V3 `!`(#11–#17)

- `2 ! in (1)`、`! between`、`! like`、`! rlike`、`is ! null`:3.5 都返回 1;4.2 报
  `[SYNTAX_DISCONTINUED.BANG_EQUALS_NOT] Support of the clause or keyword: ! has been discontinued in this context. The '!' keyword is only supported as an alias for the prefix operator 'NOT'. Use the 'NOT' keyword instead for infix clauses such as \`NOT LIKE\`, \`NOT IN\`, \`NOT BETWEEN\`, etc. To re-enable the '!' keyword, set "spark.sql.legacy.bangEqualsNot" to "true". SQLSTATE: 42601`
- `!true, !(1=2), !!true`:两版 `false, true, true`。

## V5 嵌套同名 CTE(#18–#20)

- `with t as (select 1 a), u as (with t as (select 2 a) select * from t) select * from u`:3.5 报 `[AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name \`t\` is ambiguous in nested CTE.`;4.2 `2`。
- 内层同名但**未引用**(`… with t as (select 2 a) select 3 b …`):3.5 **同样报错**;4.2 `3`。即 3.5 只要 CTE 定义体内部的 WITH 重定义了外层 CTE 名就报错,与是否引用无关。
- 子查询(非 CTE 定义体)内的 WITH 重名 `select * from (with t as … select * from t)`:两版都是 `2`,不报错。

## V7 CTE 名大小写与 NATURAL JOIN(#21–#22)

- `with t as (select 1 a), T as (select 2 a) select * from t`:3.5 `2`(后定义的生效);4.2 报 `[DUPLICATED_CTE_NAMES] CTE definition can't have duplicate names: \`t\`. SQLSTATE: 42602`。
- `select * from (select 1 A, 2 b) x natural join (select 1 a, 3 c) y`:3.5 `(1,2,1,3)` 4 列(大小写不同未匹配,等同交叉连接);4.2 `(1,2,3)` 3 列(不区分大小写匹配)。
- **SR Spark 方言现状不支持 NATURAL JOIN**(`Unexpected input 'natural'`),3.5 也是缺口。

## V8 新语法(#23–#27,p1e)

- 3.5 报错原文:`[PARSE_SYNTAX_ERROR] Syntax error at or near '<'.`(`5 << 1`)、`… near ':'.`(`1::string`)、`… near '>'.`(`1 |> select 2`)、`… near 'a'.`(`select * except (a) …`)。
- 4.2 移位(结果类型 = 左操作数提升到至少 INT;移位数按 Java 语义取模):`5<<1=10`、`-8>>1=-4`、`-8>>>1=2147483644`、`1<<33=2`、`1<<-1=-2147483648`、`1<<32=1`;`typeof(cast(1 as tinyint)<<1)=int`、`cast(64 as tinyint)<<1=128`;`typeof(1L<<1)=bigint`、`1L<<63=-9223372036854775808`、`1L<<64=1`;`typeof(5<<cast(1 as bigint))=int`;`cast(-8 as smallint)>>>1=2147483644`、`-8L>>>1=9223372036854775804`。
- 函数形式 `shiftleft(5,1)=10`、`shiftright(-8,1)=-4`、`shiftrightunsigned(-8,1)=2147483644`(两版相同);**SR 现状 `shiftrightunsigned(-8,1)=124`,是 3.5 缺陷**(按 TINYINT 做了无符号右移)。
- `::`(4.2):`1::string='1'`、`'1'::int=1`(int)、`'a'::int=NULL`、`'2026-01-01'::date=2026-01-01`、`1.5::int=1`,即与 `CAST` 相同(非 ANSI)。
- 4.2 接受 `1 |> select 2`(=2)与 `select * except (a)`(=2):一期在 4.2 下报"不支持"。

## V9

- `session_user()`:3.5 `[UNRESOLVED_ROUTINE] Cannot resolve function \`session_user\` on search path [\`system\`.\`builtin\`, \`system\`.\`session\`, \`spark_catalog\`.\`default\`].`;4.2 `'app'`(与 `current_user()` 相同)。**无括号 `select session_user`**:3.5 `[UNRESOLVED_COLUMN.WITHOUT_SUGGESTION] … \`session_user\` cannot be resolved.`;4.2 `'app'`。
- `split('abcd','',n)`:3.5 n=1..5 → `[a]`、`[a,b]`、`[a,b,c]`、`[a,b,c,d]`、`[a,b,c,d]`;4.2 → `[abcd]`、`[a,bcd]`、`[a,b,cd]`、`[a,b,c,d]`、`[a,b,c,d]`。n=-1、0 两版 `[a,b,c,d]`;`split('','',2)=['']`;`split('ab','',2)=[a,b]`;非空正则两版相同。SR 现状上述全部内存超限(r2 N-I9)。
- `collect_set` DOUBLE `(NaN,NaN,0.0,-0.0)`:3.5 `[0.0,NaN,NaN]`,4.2 `[0.0,NaN]`;FLOAT 同。数组元素里的 NaN 两版都去重(`size=1`)。
- ±0 的保留值(`cs.sql`,负零用 `-cast(0.0 as double)` 构造):`(-0.0, 0.0)` 3.5 `[-0.0]`(保留首次出现的原值),4.2 `[0.0]`(归一化);单个 `-0.0` 3.5 `[-0.0]`、4.2 `[0.0]`;FLOAT 同。
- 更正:p1.sql 第 34 行的 `cast(-0.0 as float)` 是 DECIMAL 字面量转浮点,得到 +0.0,没有构造出负零;SR 现状 FLOAT 与 DOUBLE 一致,都是 `[0,-0]`(BE 起草 agent 实测,2026-11-12)。
- `Double/Float.toString` 常见值(`0.1+0.2`、`1e16`、`float 0.1`、`1e-5`、`123456789.123`)两版相同;差异只在 r2 N-I8 列出的非最短位数用例。

## V10 字符串字面量里 `''` 的含义(#28–#30,2026-11-12 审查补充)

来源:SPARK-52545(Spark 提交 `c5ed408ee3c`);v4.2.0 `SqlBaseLexer.g4` 的 `STRING_LITERAL` 增加了 `('\'' '\'')` 分支。

| SQL | Spark 3.5.2 | Spark 4.2.0 | SR(spark_version=3.5) | SR(spark_version=4.2,修复后) |
|---|---|---|---|---|
| `select 'a''b', length('a''b')` | `ab`, 2(两个相邻字面量拼接) | `a'b`, 3 | `ab`, 2 | `a'b`, 3 |
| `select 'a' 'b'` | `ab` | `ab`(仍拼接) | `ab` | `ab` |
| `select "a""b"` | `ab` | `a"b` | `ab` | `a"b` |
| `date_format(ts, 'yyyy''T''HH')` | 报 `Illegal pattern character 'T'`(格式串 `yyyyTHH`) | `2024T13`(格式串 `yyyy'T'HH`) | 报错 | `2024T13` |

完整边界清单(31 条:`\` 转义、raw、混合引号、隔空格或注释拼接、开头或结尾的 `''`、LIKE/CAST/VALUES 等位置)见 `../../drafts-p1/review-impl-r3.md` §3.2。SQL 在 `v10.sql`,原始输出在 `out-v10-{s35,sr35,s42,sr42}.txt`(2026-11-12 实测)。要点:4.2 中 raw 字面量 `R'…'` 不认 `''`,和相邻字面量照常拼接(`r'a''b'`=`ab`)。

实现(第 3 轮整改后):`SparkExprBuilder.visitStringLiteral` 在 4.2 下,对**同种引号、位置相邻、且两段都不是 raw 字面量**(首字符都是 `'` 或 `"`)的两段,在接缝处插入一个引号;每段单独走 `unescapeSqlString`,不做整串 `''` 替换。3.5 仍按"相邻字面量拼接"处理。FE 单测 `SparkVersion42ParserTest#testV10StringEscapeMatrix` 覆盖全部 31 条(3.5 与 4.2 两版),harness 探针组 `v10_string_escapes.sql` 两版都跑、不进 allowlist。
