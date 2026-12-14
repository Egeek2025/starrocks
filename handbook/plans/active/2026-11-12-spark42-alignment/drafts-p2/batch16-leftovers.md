# 第 16 批施工说明：修第 15 批发现的新遗留

需求负责人 2026-12-14 写。基线是 HEAD `fb241a5635b`(第 15 批收尾之后),集群当前部署 n1fix2。构建名用 `p1fix`。

## 0 已定事项

- 人原话:"修新遗留"。指第 15 批登记的四条：算术运算丢负零、视图里顶层字面量的类型、ARRAY/MAP/STRUCT 转 STRING、
  `map()`/`map_from_arrays` 的 -0.0。
- 需求负责人实测时，发现第 4 条背后还有一个更大的差异，一并纳入本批(1.3):Spark 方言下的 `map()` 和
  `map_from_arrays` 遇到重复键时,Spark 报 `DUPLICATED_MAP_KEY`,SR 静默保留后一个值。
- 期望值以本机 Spark 3.5.2 / 4.2.0 实测为准(LEGACY、ansi=false):探针 `tools/spark-compat/diff/probes/b16_leftovers.sql`
  (32 条),Spark 输出 `../research/evidence-b16/spark-{3.5,4.2}-LEGACY.txt`,n1fix2 上 SR 与 Spark 的对比
  `../research/evidence-b16/diff-n1fix2-{3.5,4.2}.txt`(需求负责人本机连集群跑),视图实测
  `../research/evidence-b16/sr-n1fix2-view-literals.txt`。
- 文档：英文 `docs/en/sql-reference/Spark_sql_dialect.md` 跟着改;中、日文发版时再补。

## 1 实测结论与要求

### 1.1 算术运算里的 DOUBLE/FLOAT 负零

diff_t 的 f 列:id 1 是 0.0,id 2 是 -0.0。两版本相同:

| 探针 | 表达式(id) | Spark | n1fix2 |
|---|---|---|---|
| nz_mul | `f * -1`、`f * -1.0D`、`-1 * f`、`f * 0.0D * -1`(1) | 都是 -0.0 | `f * -1` 等得 0.0 |
| nz_mul_pos | `f * 0.0D * -1`、`(-f) * 0`、`f * -0.0D`(3,f=0.1) | 都是 -0.0 | 0.0 |
| nz_neg | `-f`、`-(-f)`、`negative(f)`、`0 - f`(1) | -0.0、0.0、-0.0、0.0 | `-f` 得 0.0 |
| nz_div | `f / -1`、`f / -2.0D`、`(-f) / 3`(1) | 都是 -0.0 | `(-f) / 3` 得 0.0 |
| nz_float | `cast(f as float) * -1`、`-cast(f as float)`(1) | -0.0 | 0.0 |
| nz_stored、nz_neg_of_neg、nz_round、nz_const、nz_decimal、nz_sum | — | — | 已一致 |

diff 文件只列出每个探针的第一处差异，同一探针里其余列请审计自己核对。要求：查清根因(猜测：一元负号被改写成
`0 - x`,或 BE 的乘法、取负有特殊处理),修到与 Spark 一致(IEEE 754:`-0.0` 只由取负、乘除负数等产生,
`0 - x` 仍为 +0.0)。若根因在原生代码、修复会影响原生方言，在报告里写明影响面并给推荐;原生方言的结果按 IEEE 改正
可以接受(第 15 批 ConstantOperator 先例)。

### 1.2 视图里顶层字面量的类型(第 13 批 R5 的通用情况)

实测(n1fix2,3.5 会话):`create view v16 as select 1e20D a, 0.1D b, -0.0D c, 1 d, date'2026-01-02' e,
timestamp'2026-01-02 03:04:05' f, 1.5BD g, 100000000000L h, 10Y i, 10S j, 1.5F k, 'x' l, true m,
coalesce(1e20D, 0D) n, if(true, 1e20D, 0D) o, case when true then 0.1D end p, abs(-0.0D) q, array(1e20D)[0] r, 1.0 s`

| 列 | 直接查询的类型(= Spark) | 从视图读出的类型 |
|---|---|---|
| a、b、c(DOUBLE 字面量) | double | decimal(21,0)、decimal(1,1)、decimal(1,1);`1e20D` 读出 `100000000000000000000`,`-0.0D` 读出 `0.0` |
| d(INT) | int | tinyint |
| e、f(DATE、TIMESTAMP) | date、timestamp | **string** |
| j(SMALLINT `10S`) | smallint | tinyint |
| k(FLOAT `1.5F`) | float | decimal(2,1) |
| n、o、p(函数和 CASE 里的 DOUBLE) | double | decimal |
| q(`abs(-0.0D)`) | double | decimal(1,1) |
| g、h、i、l、m、r、s | — | 已一致(数组里的元素带类型) |

要求：在 Spark 方言里建视图(以及物化视图、CTAS 这类会存定义的语句，审计核对还有哪些)时，存下来的定义里每个
字面量回读后的类型要与分析时一致。第 15 批只修了 struct/named_struct 的字段(`keepStructLiteralTypes`),本批改成
通用修法，并覆盖第 15 批的情况(第 15 批的代码能删就删)。修法由审计选(如在打印视图定义时给类型会变的字面量加显式
CAST),要求:
- 不改原生方言建的视图;
- 已经存在的旧视图(定义已经丢了类型)无法自动修复，在文档里写明;
- 视图回读后，计划和结果与直接查询一致;写测试覆盖上表每一类。

### 1.3 `map()` 和 `map_from_arrays`:重复键与 -0.0

| 探针 | Spark 3.5 | Spark 4.2 | n1fix2(两版本) |
|---|---|---|---|
| map_int_dup:`map(1, 'a', 1, 'b')` | DUPLICATED_MAP_KEY,键 `1` | 同左 | `{1:"b"}`(静默保留后一个) |
| mfa_int_dup:`map_from_arrays(array(1, 1), array('a', 'b'))` | 同上 | 同上 | `{1:"b"}` |
| map_column_dup:`map(g, 'a', 0, 'b')`(g=0) | 运行期 DUPLICATED_MAP_KEY,键 `0` | 同左 | `{0:"b"}` |
| map_literal_key:`map_keys(map(-0.0D, 1))[0]`;`size(map(0.0D,1,-0.0D,2))`;`size(map(-0.0D,1,0.0D,2))` | -0.0;2;2 | **0.0**;2;2 | -0.0;1;1 |
| map_column_key(f=-0.0):`map_keys(map(f,1))[0]`;`size(map(f,1,0.0D,2))`;`size(map(0.0D,1,f,2))` | -0.0;2;2 | -0.0;2;2 | -0.0;1;1 |
| mfa_literal_key:`map_from_arrays(array(-0.0D), array(1))` 的键;`size(map_from_arrays(array(0.0D,-0.0D), ...))` | -0.0;2 | **DUPLICATED_MAP_KEY,键 -0.0** | -0.0;2 |
| mfa_column_key(f=-0.0) | -0.0;2 | **DUPLICATED_MAP_KEY,键 0.0** | -0.0;2 |
| map_lookup:`map(-0.0D,1)[0.0D]` 等 | 1、1、7 | 同左 | 已一致 |
| map_float | 2;-0.0 | 2;**0.0** | 1;-0.0 |

规则归纳(以实测为准):
- 两个版本的 `map()`、`map_from_arrays` 遇到重复键都报 DUPLICATED_MAP_KEY(mapKeyDedupPolicy=EXCEPTION),
  报出的键是后出现的那个，按原值打印。第 13 批 `spark_map_from_entries` 已经有同样的判重和报错，请复用。
- 3.5:两个函数都不规范化 -0.0,0.0 与 -0.0 是两个键。
- 4.2:`map_from_arrays` 与第 15 批的 `map_from_entries` 相同，先规范化(-0.0 变 0.0)再判重，报错时打印原值。
  `map()` 对列来的 -0.0 不规范化，且 0.0 与 -0.0 算两个键;只有字面量 `map(-0.0D, 1)` 的键读出 0.0
  (map_float 也是)。审计查一下 Spark 4.2 的 `map()` 为什么只有字面量会规范化：能按规则对齐就对齐，规则不清楚就
  记为已知差异，写进文档。
- NULL 键:Spark 报 NULL_MAP_KEY(第 13 批已测过 map_from_entries);`map()`、`map_from_arrays` 由审计补探针确认后照做。
- 只改 Spark 方言;原生方言的 `map()` 去重行为不动。

### 1.4 ARRAY、MAP、STRUCT 转 STRING

Spark 两个版本的输出相同，下面的格式取自探针;n1fix2 上全部报 `Invalid type cast from array<...> to varchar`:

- ARRAY:`[1, 2, 3]`;NULL 元素写 `null`;空数组 `[]`;字符串不加引号(`[a, b c, , null]`)。
- MAP:`{a -> 1, b -> 2}`;NULL 值写 `null`;空 map `{}`。
- STRUCT:只写值，不写字段名，`{1, x}`、`{1, null}`;嵌套 `{{2.5}}`。
- 元素按各自类型转 STRING 的规则：DOUBLE 用 Spark 的写法(`1.0E20`、`-0.0`、`NaN`),DECIMAL 保留标度(`1.50`),
  DATE 写 `2026-01-02`,TIMESTAMP 写 `2026-01-02 03:04:05`,BOOLEAN 写 `true`。
- 嵌套任意层：`[[1, 2], [3]]`、`[{a -> 1}]`、`[{1}]`。
- 整个值为 NULL 时结果是 NULL;可以用在 `concat` 等表达式里。

要求:Spark 方言下支持这三种类型转 STRING,元素的 DOUBLE、FLOAT、DECIMAL 格式与现有的标量转 STRING 一致(含
3.5、4.2 的数字模式差异，若存在)。实现方式由审计选(BE 新函数，或 FE 组合现有函数),在报告里说明理由、性能和
视图回读的影响。审计补探针，覆盖 BINARY、INTERVAL 等可能不同的元素类型，并在报告里列出。

## 2 测试(先写，撤改后必须变红)

- FE 单测、BE gtest 覆盖 1.1 到 1.4 的每类场景;视图回读覆盖 1.2 表中每类字面量，以及 1.3、1.4 的函数在视图里的情况。
- test/sql 新建 `test_spark_b16_leftovers`,R 由实施者跑出，需求负责人核对。
- harness:`b16_leftovers` 组 3.5、4.2 各跑一次;回归组 `b15_leftovers`、`p1_functions`、`p0_functions`、`complex`、
  `json`、`cast`、`math`。
- 撤改按惯例每项一个 toggle(`toggle-fixes-p.py`,构建名 p1fix)。

## 3 分工与顺序

- 审计代理：读本说明与 evidence,写全部代码、测试、test/sql 的 T 文件、toggle-fixes-p.py,写 `audit-b16.md`
  (第 10 节为实施者清单，格式同 audit-b15)。不编译、不提交。
- 实施者：按 audit-b16 第 10 节跑 cycle.sh,写 `progress-b16.md`;部署按默认放行直接做。
- 需求负责人：审查、补 allowlist、放行拆分提交。
