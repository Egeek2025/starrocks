# 第 15 批施工说明：修第 13、14 批遗留项，并修 percentile_cont 的 NaN 致 BE 崩溃

需求负责人 2026-12-14 写。基线是 HEAD `6ae0d2fbbe0`(第 14 批三个提交之后),集群当前部署 m1fix。构建名用 `n1fix`。

## 0 已定事项

- 人原话:"P1不做了，修遗留问题"。人从遗留清单里选了四项:"14 批 R1 列名""14 批 R2 p 越界""13 批 R4/R5 小差异"
  "撤改脚本 F2/J5 锚点"。
- 需求负责人实测 R2 时发现一个缺陷，一并修(第 1.5 节 B1):Spark 方言下 `percentile_cont(cast('NaN' as double))
  WITHIN GROUP (...)` 会让 BE 段错误退出。这是缺陷修复，不是新功能。
- 期望值以本机 Spark 3.5.2 / 4.2.0 实测为准(LEGACY、ansi=false、Asia/Shanghai):探针
  `tools/spark-compat/diff/probes/b15_leftovers.sql`(42 条),输出 `../research/evidence-b15/spark-{3.5,4.2}-LEGACY.txt`。
  harness 的 Spark 侧会把 map 收成 Python dict,键 `0.0` 和 `-0.0` 会合并成一个，所以 map 的形状以 `size(...)`
  和 `cast(... as string)` 这两类探针为准。
- 文档：英文 `docs/en/sql-reference/Spark_sql_dialect.md` 跟着改;中、日文发版时再补。

## 1 实测结论与要求

### 1.1 14-R1:percentile_cont WITHIN GROUP 无别名时的列名

现状(m1fix):`percentile_cont(x, 0.5, FALSE)`,即内部三参数形式。Spark 两版本相同:

| 写法 | Spark 列名 |
|---|---|
| `percentile_cont(0.5) within group (order by g)` | `percentile_cont(0.5) WITHIN GROUP (ORDER BY g)` |
| `... (order by g desc)` | `percentile_cont(0.25) WITHIN GROUP (ORDER BY g DESC)` |
| `asc nulls first`、`asc nulls last` | 都是 `... (ORDER BY g)`:**不显示 NULLS 和 ASC** |
| `desc nulls last`、`desc nulls first` | 都是 `... (ORDER BY g DESC)` |
| `filter (where id % 2 = 0)` | `percentile_cont(0.5) WITHIN GROUP (ORDER BY g) FILTER (WHERE ((id % 2) = 0))` |
| `percentile_cont(1 / 4) ... (order by g + 1)` | `percentile_cont((1 / 4)) WITHIN GROUP (ORDER BY (g + 1))` |
| `percentile_cont(0.50) ...(order by d)`、`percentile_cont(1)` | `percentile_cont(0.50) ...`、`percentile_cont(1) ...`(字面量原文) |
| `percentile_cont('0.25') ...` | `percentile_cont(0.25) ...`(字符串去引号，同现有规则) |
| 嵌套 `round(percentile_cont(...), 1)`、`percentile_cont(...) + 1` | 内层同上，外层按现有规则 |
| `percentile(g, 0.5)` | `percentile(g, 0.5, 1)`(Spark 补默认频率 1;现状 `percentile(g, 0.5)`) |

要求：在 `SparkOutputNaming` 里为 percentile 语法(`SparkSqlBaseParser.PercentileContext`)出列名;`percentile`
两参数时补 `, 1`(同 `percentile_approx` 补默认精度的写法)。`percentile_disc` 和带 OVER 的写法本来就报错，不用管。

### 1.2 14-R2:percentage 的分析期检查

Spark 两版本行为相同(4.2 的报错文案多 `SQLSTATE: 42K09`,`NON_FOLDABLE` 里 `percentage` 带反引号，现有代码已区分):

| 探针 | percentage | Spark | m1fix 现状 |
|---|---|---|---|
| range_sum | `0.5 + 0.6` | VALUE_OUT_OF_RANGE,`"percentile_cont(g, (0.5 + 0.6))"`,`current value = 1.1D` | BE 报 `Percentile rate must be between 0 and 1` |
| range_cast | `cast(1.5 as double)` | 同上,`CAST(1.5 AS DOUBLE)`,`1.5D` | 同上 |
| range_negative | `0 - 0.1` | 同上,`(0 - 0.1)`,`-0.1D` | 同上 |
| range_inf | `cast('Infinity' as double)` | 同上,`current value = Infinity`(**没有 D**) | 未测 |
| range_ok_expr | `0.2 + 0.3`;`cast(0.25 as double)` 配 DESC | 6.0、9.0 | 已一致 |
| range_string | `'0.5'` | 接受，按 DOUBLE,6.0 | **分析期报** UNEXPECTED_INPUT_TYPE |
| range_string_desc | `'0.25'` 配 DESC / ASC | 9.0 / 3.0 | 同上，报错 |
| range_bad_string | `'1.5'` | VALUE_OUT_OF_RANGE,`"percentile_cont(g, 1.5)"`,`1.5D` | 报 UNEXPECTED_INPUT_TYPE |
| range_null_expr | `cast(null as double)` | UNEXPECTED_NULL,`"percentile_cont(g, CAST(NULL AS DOUBLE))"` | **返回 NULL** |
| range_nan | `cast('NaN' as double)` | 0.0(ASC 取第一个元素) | **BE 崩溃**(B1) |
| range_nan_desc | 同上配 DESC / ASC | 10.0 / 0.0(DESC 取最大) | 同上 |
| range_nan_arith | `cast('Infinity' as double) * 0` | 0.0 | 同上 |
| range_column | `id / 100` | NON_FOLDABLE_INPUT | 已一致 |

要求(只改 FE 的 `rewritePercentileContWithinGroup` 及相关):

1. 常量 percentage 在 FE 求出 DOUBLE 值(字面量、常量表达式、字符串常量都算;字符串按 Spark 的 string→double 规则)。
   求值的办法由审计选;求不出时退回现状(由 BE 检查)并在审计报告里说明哪些形状会退回。
2. 求出 NULL:报 UNEXPECTED_NULL(文案已有，`sqlOf` 用原文)。
3. 求出 NaN:**不报错**,按 Spark 取该排序方向上的第一个元素：传给原生函数的 rate 固定为 0.0(ASC)或 1.0(DESC 时
   原本是 `1 - p`,这里直接给 1.0)。
4. 越界(含 ±Infinity):报 VALUE_OUT_OF_RANGE。`current value` 用 Spark 的写法：有限值是 `Double.toString` 加 `D`,
   无穷是 `Infinity`/`-Infinity` 不加 D(以实测为准)。`sqlOf` 的写法照探针：字符串 `'1.5'` 显示为 `1.5`。
5. 字符串常量 percentage 不再报 UNEXPECTED_INPUT_TYPE,按上面规则处理;非常量的字符串仍是 NON_FOLDABLE。
6. 视图：传给原生函数的 rate 仍是带显式 CAST 的 DOUBLE 字面量(第 14 批的 `storedTypedCastTo`),视图回读值不变。

### 1.3 13-R4:map_from_entries 的 DOUBLE/FLOAT 键里的 -0.0

两版本不同。下表只列 `-0.0` 相关(NaN 判重、NaN 查找两版本和 SR 现状都已一致):

| 探针 | Spark 3.5 | Spark 4.2 | m1fix 现状(两版本相同) |
|---|---|---|---|
| zero_size:`(0.0D,1),(-0.0D,2)` 的 size 与 keys | 2,`[0.0, -0.0]` | DUPLICATED_MAP_KEY,`Duplicate map key -0.0` | `{0:1,-0:2}`,即 3.5 的行为 |
| neg_zero_string:`(-0.0D,1),(1.0D,2)` | `[-0.0, 1.0]`,`{-0.0 -> 1}` | `[0.0, 1.0]`,`{0.0 -> 1}` | `-0` 保留 |
| map_keys:单个 `-0.0D` 键 | `-0.0` | `0.0` | `-0.0` |
| float_neg_zero:`cast(0.0D as float)`、`cast(-0.0D as float)` | `{0.0: 2}`(harness 合并显示，实为两个键) | DUPLICATED_MAP_KEY,`-0.0` | 未测 |
| column_zero:列算出的 -0.0 | `{-0.0 -> 1}` | `{0.0 -> 1}` | 未测 |
| `map(-0.0D, 1)`、`map_from_arrays`、`map(0.0D,1,-0.0D,2)` | 都保留 -0.0,size 2 | `map(-0.0D,1)` 得 0.0,`map_from_arrays` 保留 -0.0,`map(0.0,1,-0.0,2)` size 2 | **不在本批范围**(不是 map_from_entries) |

注：`float_zero` 探针里 `cast(-0.0 as float)` 的 `-0.0` 是 DECIMAL,没有负零，两版本都判重;不代表 FLOAT 负零的行为。

要求:BE `spark_map_from_entries` 在 **4.2** 时把 DOUBLE、FLOAT 键里的 -0.0 规范成 0.0 后再判重和存储;报重复时
文案里的键是**规范前**的原值(实测 `-0.0`)。3.5 保持现状。版本怎么传到 BE 由审计定(参考第 13 批 collect_set 的
`dedup_nan` 常量参数做法);要保证视图回读后版本信息不丢。

### 1.4 13-R5:视图里 to_json 的 DOUBLE 字面量

实测(m1fix,3.5 会话，临时库 `b15_probe`,已删):

```
create view v15 as select to_json(array(1e20D, 0.1D, 1.0D)) a, to_json(named_struct('a', 1e20D, 'b', 0.1D)) b,
  to_json(array(cast(0.1 as float))) c, to_json(map('k', 1e20D)) d, to_json(array(cast(1e-7 as double))) e;
select * from v15;
-- a [1.0E20,0.1,1.0]   b {"a":100000000000000000000,"b":0.1}   c [0.1]   d {"k":1.0E20}   e [1.0E-7]
```

直接查询时 b 是 `{"a":1.0E20,"b":0.1}`(与 Spark 一致)。只有 `named_struct` 里的 DOUBLE 字面量回读成了 DECIMAL,
数组和 map 正常。要求：查清根因，修到视图回读与直接查询一致;修法要覆盖 struct 里所有会变类型的字面量，不只针对
to_json(to_json 只是让差异显形)。若根因在第 13 批之外的通用路径、修法会波及别的函数，先在审计报告里写明影响面。

### 1.5 B1(缺陷):NaN percentage 让 BE 段错误

复现(m1fix,Spark 方言 3.5):

```
select percentile_cont(cast('NaN' as double)) within group (order by g)
from (select 1 as g union all select 5 union all select 10) t;
```

BE 日志:`SIGSEGV ... PercentileContDiscAggregateFunction<(LogicalType)11, int>::update`,BE 进程退出，需求负责人用
`cycle.sh deploy m1fix` 重启恢复。原因：`be/src/exprs/agg/percentile_cont.h` 的 `init_state_if_needed` 用
`rate_value < 0 || rate_value > 1` 检查,NaN 两个比较都为假，被当成合法值存下。两处(数值类型、字符串类型的特化)。

原生方言下 `cast('nan' as double)` 是 NULL,常规写法构造不出 NaN;但 BE 不能因任何输入崩溃。要求:

1. BE:两处检查改为能拦住 NaN(如 `!(rate_value >= 0 && rate_value <= 1)`),报原有错误文案。顺带检查同文件及
   `percentile_disc`、`percentile_approx` 等同类函数有没有同样的写法，有就一起修，在报告里列出。
2. FE:Spark 方言按 1.2 第 3 条把 NaN 变成 0.0/1.0,不把 NaN 传给 BE。
3. 补 BE gtest:NaN rate 报错、不崩溃。

### 1.6 撤改脚本 F2/J5 锚点

`plan-audit/toggle-fixes-f.py` 的 F2(`SparkDialect.java`)和 `toggle-fixes-j.py` 的 J5(`QueryAnalyzer.java`)锚点在
HEAD 已不存在，全量撤改链(`toggle-fixes.py ... -l`)在基线上就失败。要求：查明这两处的代码后来被谁改成什么样，
更新锚点，使全量链在本批基线上 off→on 往返无差异。若对应修复已被后来的提交整体替换、没有可撤的点，就删掉该项并在
报告里写明依据。本项只改工具，不改产品代码。

## 2 测试(先写，撤改后必须变红)

- FE 单测：列名(1.1 每行至少一例，含 FILTER、DESC NULLS、嵌套、`percentile` 补 1);percentage(1.2 每行，含视图里
  DESC + 字符串常量的回读);map_from_entries 的 4.2 参数在视图回读后仍在;R5 视图回读(用 FE 能断言的形式，如回读后
  字面量类型仍是 DOUBLE)。
- BE gtest:map_from_entries 3.5/4.2 的 -0.0(常量、列、FLOAT、判重文案);percentile_cont NaN rate 不崩溃。
- test/sql 新建 `test_spark_b15_leftovers`:覆盖 1.2、1.3、1.4 的端到端结果(R 文件由实施者在集群上跑出，需求负责人
  对照探针核对)。
- harness:`b15_leftovers` 组 3.5、4.2 各跑一次;回归组 `p1_functions`、`p0_functions`、`complex`、`json`。
  探针与 Spark 结果已在第 0 节的位置。实施者不改 allowlist:`b15_map_*` 两条(1.3 表最后一行，不在范围)和
  harness 合并 map 键造成的显示差异(若出现)由需求负责人核对后登记。
- 撤改项按第 14 批的做法每项一个 toggle(构建名 n1fix,脚本 `toggle-fixes-n.py`),包括 BE 项。

## 3 分工与顺序

- 审计代理：读本说明与 evidence,写全部代码、测试、test/sql 的 T 文件、toggle-fixes-n.py,写 `audit-b15.md`
  (第 10 节为实施者清单，格式同 audit-b14)。不编译、不提交。
- 实施者：按 audit-b15 第 10 节跑 cycle.sh(sync、be-ut、fe-ut、revert、checkstyle、build、deploy n1fix、test/sql、
  harness),写 `progress-b15.md`。部署按 notes 里人的默认放行直接做。
- 需求负责人：审查、补 allowlist、放行拆分提交。
