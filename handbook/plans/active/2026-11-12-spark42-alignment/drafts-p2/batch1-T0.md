# 二期第 1 批:T0(typeof 与 harness 的 ansi 维度)

需求负责人 2026-11-12 按 HEAD `3e81995c7c7` 核对。本文记作 `$PLAN = handbook/plans/active/2026-11-12-spark42-alignment/`。期望值都是 Spark 3.5.2(JDK17)与 4.2.0(JDK21)的实测原文，在 `$PLAN/research/evidence-p2/`。

## 1. 范围

1. Spark 方言支持 `typeof`(FE)。
2. harness 加 `--ansi true|false`,allowlist 加 `ansi` 列，报错时比对错误类(工具)。
3. 探针：恢复一期删掉的 7 条 `typeof` 探针;`research/ansi-probe/an.sql`(74 条)、`sc.sql`(8 条)转成探针组(工具)。

不做:T1(删 `applyAnsiSqlMode`,挪到第 3 批，见 `README.md`)、任何类型推导或报错语义的修改。`typeof` 暴露出来的类型差异只登记，不修。

## 2. typeof(FE)

### 2.1 现状(已核实)

- Spark 方言拒绝 `typeof`:`connector/parser/spark/function/SparkFunctionCatalog.java` 第 288 行，原因是 "no StarRocks equivalent yet (FE constant-fold (analyzer))"。这个文件由 `tools/spark-compat/gen_function_catalog.py` 生成，不能手改;适配器里有规则的函数会自动从清单里去掉。
- SR 原生已有 `typeof` 的常量折叠:`sql/analyzer/FunctionAnalyzer.java` 第 1005–1016 行把调用改成 `typeof_internal`,并把参数换成 `new StringLiteral(originType.toTypeString())`;之后由 `ScalarOperatorFunctions.java` 第 1763 行的 `@ConstantFunction typeof_internal` 折叠。参数不求值(`typeof(rand())` 也只取类型)。
- Spark 方言的调用节点带快照:`FunctionCallExpr#isSparkDialect()`(`sparkSemantics != null`,第 84 行)。

### 2.2 做法

1. 在 `Spark2SRFunctionCallTransformer` 的规则里给 `typeof` 加直通规则：映射到 SR 的 `typeof`,参数不变，节点保留 Spark 快照。规则放哪个分组文件，照现有直通函数的写法。然后用 `gen_function_catalog.py` 重新生成 `SparkFunctionCatalog.java`,用法见脚本头注释。`SparkFunctionAlignment` 如果有需要登记的清单，一并登记。
2. 新建 `connector/parser/spark/SparkTypeNames.java`,提供 `static String simpleString(Type t)`,把 SR 类型映射成 Spark 的 `simpleString`,规则见 §2.3。
3. `FunctionAnalyzer` 的 typeof 分支：节点 `isSparkDialect()` 时用 `SparkTypeNames.simpleString(originType)`,否则保持 `originType.toTypeString()`。默认方言的行为不变(用户故事 25)。

### 2.3 类型名映射(期望来自 `out-ty-s42.txt`、`out-ty-s35.txt`、`out-ty2-*.txt`,两版 Spark 完全相同)

| SR 类型 | Spark `typeof` | Spark 实测例子 |
|---|---|---|
| TINYINT / SMALLINT / INT / BIGINT | `tinyint` / `smallint` / `int` / `bigint` | `typeof(cast(1 as tinyint))`=`tinyint`,`typeof(1)`=`int`,`typeof(1L)`=`bigint` |
| FLOAT / DOUBLE | `float` / `double` | `typeof(1.0D)`=`double`,`typeof(rand())`=`double` |
| DECIMALV2 / DECIMAL32/64/128(p,s) | `decimal(p,s)`(无空格) | `typeof(1.5)`=`decimal(2,1)`,`typeof(cast(1 as decimal(38,10)))`=`decimal(38,10)` |
| CHAR(n) / VARCHAR(n) / STRING | `string` | `typeof(cast('a' as varchar(3)))`=`string`,`char(3)` 也是 `string` |
| VARBINARY | `binary` | `typeof(x'01')`=`binary` |
| BOOLEAN | `boolean` | |
| DATE / DATETIME | `date` / `timestamp` | `timestamp_ntz` 字面量 Spark 为 `timestamp_ntz`,SR 映射成 DATETIME 后显示 `timestamp`,登记为差异 |
| NULL_TYPE | `void` | `typeof(null)`=`void`,`typeof(array(null))`=`array<void>`,`typeof(nvl(null,null))`=`void`,`typeof(cast(null as int))`=`int` |
| ARRAY\<T\> | `array<T>` | `typeof(array(1,2))`=`array<int>`,`typeof(array())`=`array<void>` |
| MAP\<K,V\> | `map<K,V>`(逗号后无空格) | `typeof(map('a',1))`=`map<string,int>`,`typeof(map())`=`map<void,void>` |
| STRUCT | `struct<name:T,...>` | `named_struct('a',1,'b','x')`→`struct<a:int,b:string>`,`struct(1,'x')`→`struct<col1:int,col2:string>`,`array(named_struct('a',cast(1 as decimal(5,2))))`→`array<struct<a:decimal(5,2)>>` |
| 其他(LARGEINT、JSON、TIME、HLL、BITMAP 等) | SR 类型名小写，如 `largeint`、`json` | Spark 没有对应类型，原样显示，差异一眼可见 |

嵌套类型递归映射。STRUCT 的字段名用 SR 类型里的字段名。如果 SR 匿名 struct 的字段名不是 `col1`、`col2`,登记为差异，不在这里改。interval:Spark 是 `interval day`、`interval month` 等,SR Spark 方言不支持 interval,不处理。

### 2.4 测试(先红：现在调用 `typeof` 报 "Function typeof is not supported in the Spark dialect")

- `SparkTypeNamesTest`:按 §2.3 每一行构造 SR 类型，断言映射结果，嵌套类型至少覆盖 `array<map<string,array<int>>>`(Spark 实测原文)。
- SQL 级 FE 测试(沿用 `SparkVersion42ParserTest` 或 `SparkFunctionSemanticsTest` 的写法):分析后 `typeof(...)` 折叠成常量，覆盖：
  - §2.3 中 SR Spark 方言能构造的字面量(`ty.sql` 的写法);
  - 一期只在单测里测的结果类型:`typeof(cast(1 as tinyint) << 1)`=`int`、`typeof(1L << 1)`=`bigint`、`typeof(5 << cast(1 as bigint))`=`int`、`typeof('1'::int)`=`int`(来源 `../research/evidence-p1/expected.md` V8);
  - `typeof(rand())` 不求值。
- 默认方言回归:`sql_dialect='StarRocks'` 下 `typeof(1)` 仍是原来的 `int(11)` 这类写法(先在改动前实测，记下原值再断言)。

## 3. harness 的 ansi 维度(工具)

### 3.1 现状(已核实，`tools/spark-compat/diff/run.py`)

- `preconnect_for`(第 68 行)固定 `SET spark_ansi_enabled=false`;`check_spark_conf`(第 547–571 行)要求 Spark 侧 `ansi == "false"`。Spark 侧配置怎么传给 `SparkDiff.java`,看 `spark_command`(第 517 行)和 `run_spark` 里的环境变量 `DIFF_*`。
- 结果文件名由 `spark_result_name(version, policy)`、`sr_result_name(version)` 决定(第 85–92 行)。
- allowlist 的键是 `(probe, version, policy, side)`(第 1014 行 `ALLOWLIST_HEADER`、第 1060 行 `allowlist_matches`)。`migrate_allowlist_version.py` 是加 `version` 列时用的一次性脚本。
- 两侧都报错时 `compare_probe` 返回 `both_error`(第 952 行),不比对错误内容。

### 3.2 做法

1. **参数**:`run.py --ansi {false,true}`,默认 `false`。
   - Spark 侧设 `spark.sql.ansi.enabled=<v>`,`check_spark_conf` 改成核对传入的值。
   - SR 侧在 `preconnect_for` 里 `SET spark_ansi_enabled=<v>`。
   - 结果文件名和日志名加 ansi 维度。`ansi=false` 的文件名保持现状，这样已有的结果、README 里的命令都不受影响。
   - 汇总行写明 `ansi=<v>`。
2. **allowlist 加 `ansi` 列**(放在 `version` 后面):
   - 新增 `migrate_allowlist_ansi.py`,写法照 `migrate_allowlist_version.py`:给所有现有行补 `false`,脚本幂等。
   - `load_allowlist`、`allowlist_matches`、`append_allowlist` 按 `ansi` 过滤，取值 `false` / `true` / `*`。
   - 表头不对时给出提示，和 version 列的做法一致。
3. **比对错误类**:
   - 用正则 `\[([A-Z][A-Z0-9_]*(?:\.[A-Z0-9_]+)*)\]` 从两侧消息里抽第一个错误类，只比第一段(`NUMERIC_VALUE_OUT_OF_RANGE.WITH_SUGGESTION` 和 `NUMERIC_VALUE_OUT_OF_RANGE` 算相同)。
   - **探针组名以 `ansi_` 开头时严格比对**:Spark 有错误类而 SR 没有，或者两侧第一段不同，都判为 `diff`(side 为 `sr`)。
   - **其他组保持现状**:仍判为 `both_error`,两侧错误类不同的条数记进汇总的一个新计数，例如 `class_mismatch`,不判失败。这样已有的 793 条探针结果不变。
   - 这是需求负责人定的取舍，可以推翻。如果你认为应当全部严格比对，先列出会因此失败的条数，回报后再改。
4. **`test_allowlist.py` 补单测**:迁移脚本(含幂等)、ansi 过滤(含 `*`)、错误类抽取(带子类、没有类、消息里有多个方括号)、严格与宽松两种判定。

## 4. 探针(工具)

1. **恢复一期删掉的 7 条**(原文在 `$PLAN/drafts-p1/p1-all.patch` 第 8043、8046、8060、8091、8140、8141、8151 行)。按标签放回原来的组:
   - `v42_date_minus_int`、`v42_date_current_date`、`v42_date_plus_null`
   - `v42_user_words_function`
   - `v42_shift_left_types`、`v42_shift_right_types`
   - `v42_colon_cast`

   `v42_date_plus_null` 已登记为已知差异(一期 `date ± NULL`),它的 typeof 差异照同样的理由登记。其余 6 条应当 PASS。不 PASS 就停下回报，可能是 `typeof` 或一期的实现有问题。
2. **`ansi-probe` 转成探针组**:
   - 新建 `probes/ansi_coercion.sql`(`an.sql` 74 条，标签 `ansi_an_01`…`ansi_an_74`)和 `probes/ansi_short_circuit.sql`(`sc.sql` 8 条,`ansi_sc_01`…)。SQL 原样照抄;多行结果没有 ORDER BY 的，补上 ORDER BY,并在行尾注释里写明。
   - `sc.sql` 依赖的表或数据，照 `sc-sr.sql` 改写成能在 harness 数据集上运行的形式。改写后两版 Spark 的结果都要和 `out-*` 原文一致，不一致就回报。
   - 期望值不手写，由 harness 两侧实测;`research/ansi-probe/cmp-an.txt` 是需求负责人当时的对照，用来核对。

## 5. 门禁与验收

1. FE:`com.starrocks.connector.parser.spark.*` 全量通过;§2.4 的测试先红后绿，贴出输出。
2. 工具:`python3 -m unittest test_allowlist` 通过，新测试先红后绿。
3. 重新部署 FE(只改了 FE)**前先告诉人，等人回复后再部署**;部署后核对 jar 与 FE 进程启动时间。
4. harness `ansi=false` 是门禁:`--spark-version 3.5` 与 `4.2` 全量 PASS。
   - 新探针在 `ansi=false` 下的差异，逐条登记 allowlist。理由以 `phase2-T2:`(类型推导)、`phase2-T3:`(报错)、`phase2-T4:`(短路)开头，写清是哪条规则不同。后面几批修好后，这些条目会因过期被删掉。
   - 不属于这三类的差异，停下回报。
   - **不要直接 `--update-allowlist`**。
5. harness `ansi=true` 是基线，不是门禁：两版各跑一次全量，不登记 allowlist。汇报里给出两个数字：按组统计的失败条数，以及 `ansi_*` 组里按错误类统计的不一致条数。这份基线就是第 2–4 批的待办。
6. 提交：在分支上追加 `[Feature] Support typeof in the Spark dialect`、`[Tool] Add the ANSI dimension to the Spark diff harness` 两个提交，探针并入工具提交。说明引用 `$PLAN`,不 push,一期提交不改写。

## 6. 完成汇报

- HEAD 与新增提交;每项先红后绿的输出。
- FE 全量、`test_allowlist` 的结果。
- harness 四组运行的结果:`3.5/4.2 × ansi=false/true`。前两组是门禁，后两组是基线。
- 新登记的 allowlist 条目，按 `phase2-T2/T3/T4` 分组计数，各附 3 条例子。
- `typeof` 暴露出的类型差异清单。
- 偏离本文的地方及原因;未决问题。
