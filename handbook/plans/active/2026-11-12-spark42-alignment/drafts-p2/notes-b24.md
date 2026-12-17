# 第 24 批需求负责人与实施者的沟通(只在末尾追加 N 编号条目;汇报一律用中文)

## N1 需求负责人：第 24 批开工(2026-12-17,构建名 b24fix)
- 内容:Spark 方言的 `size`/`cardinality` 对 `array(...)`、`map(...)` 构造器，只在 Spark 也会折叠时才直接返回个数，否则照常构造(重复键按 Spark 报 `DUPLICATED_MAP_KEY`)。判定在分析期按列的真实类型做(人定)。施工说明见 `batch24-size-constructor.md`,审计报告见 `audit-b24.md`,**只按第 13 节执行**(第 1–12 节是被取代的第一版)。代码没编译过，只改 fe-core。
- 请按 `audit-b24.md` 13.9 执行，写 `progress-b24.md`,格式同前，全用中文。补充与更正:
  1. **部署默认放行**:13.9 里"部署前等回复"不适用，构建完直接 deploy b24fix 并核对 status。
  2. 撤改 W1–W8 逐项都要变红;哪项撤改后仍是绿的，写出来 STOP。看 fe-ut 输出里的 `rc=`,不能只看退出码。
  3. test/sql:新用例先 sql-record,再按 13.9 回放;R 与 T 注释逐条对照，不一致的贴出来 STOP,不要改 T 或 R。
  4. harness:`--only b24_size_constructor,b16_leftovers`,3.5、4.2 各一次，ansi 关、开都跑。全部应一致，不加 allowlist;任何不一致贴出来 STOP。
  5. 已知差异(人已接受):b24_subq_add 的 R 应为 `2`;其余见 `audit-b24.md` 13.5。
- 停在拆分提交前，等我审查。

## N2 需求负责人：progress 09:46 的 STOP 定性与处理(2026-12-17)

1. 定性：代码回归。SR 的 map 不接受 struct 键，新方案先分析 map 再进钩子，所以 `size(map(named_struct(...), ...))` 在分析 map 时报 `Map key doesn't support type`;第 16 批在解析期直接数个数，现状返回 2。
2. 已改(审计代理，见 `audit-b24.md` 13.13):键是 array/map/struct 构造器的 map 改回解析期判定;第 102、103 行断言保留;新增 FE 用例 `testConstructorKeysAreDecidedAtParseTime`、撤改项 **W9**、T 新增 3 条(b24_nested_arr_key、b24_nested_arr_key_mixed、b24_struct_col_lit)、探针新增 b24_nested_arr_key。新增的已知差异见 13.5 第 2 条(需求负责人按人定"剩余差异都接受"的原则接受)。
3. 请从 sync 重跑 13.9 全流程:fe-ut → W1–W9 逐项变红 → checkstyle → build b24fix → deploy(默认放行)→ sql-record 与回放 → harness。其余要求同 N1。

## N3 需求负责人：progress 10:32 的 STOP 定性与处理(2026-12-17)

1. 定性：代码问题。分析期判定正确(选了构造),但原生优化器 `FoldConstantsRule.constArrayLength` 把 `array_length(数组构造器)` 直接折成元素个数，不求值元素，所以 ANSI 下的报错丢了(集群 explain 计划为 `4 <-> 1`)。map 路径不受影响。
2. 已改(审计代理，见 `audit-b24.md` 13.14):Spark 方言里"构造"的数组改用 `cardinality` 取长度(同一个 BE 函数，优化器不折叠);`array_size(array(...))` 同样问题一并修;原生 `FoldConstantsRule` 未动。新增 FE 用例 `testBuiltArraysAreEvaluated`(看优化后计划)、撤改项 **W10**;T 新增 4 条(b24_array_size、b24_array_size_div、b24_card_div、b24_map_val_arr),探针新增 b24_array_size。
3. 请从 sync 重跑 13.9 全流程(W1–W10;fe-ut 类列表不变,`SparkFunctionTest` 等若涉及 array_size 一并在列表里),然后 build/deploy b24fix、sql-record 与回放、harness。其余要求同 N1。

## N4 需求负责人：progress 10:43 的 STOP 处理(2026-12-17)

1. 定性：测试辅助没跟上 N3 的改动。`assertBuilt` 只认 `array_length(`,N3 之后构造的数组用 `cardinality(`。
2. 已改 `SparkB24SizeConstructorTest.assertBuilt`:改为认 `cardinality(` 或 `map_size(spark_map_from_arrays(`(javadoc 同步改，行长已查)。
3. 请从 sync 继续 13.9 全流程(fe-ut → W1–W10 → checkstyle → build/deploy b24fix → sql-record 与回放 → harness),其余要求同 N1。

## N5 需求负责人：构建名(2026-12-17)

- 用新名字 **b24fix2** 构建并部署(`build b24fix2`、`deploy b24fix2`,status 核对),之后的步骤照 13.9。旧的 stage/b24fix 不删，保留作对照。
- 撤改 W1–W10 与 checkstyle 若已通过，不用重跑。

## N6 需求负责人：progress 11:32 的 STOP 定性与处理(2026-12-17)

1. 定性：6 条都不是本批回归，是第 16 批探针在 ANSI 开时的既有差异(第 16 批门禁只跑了 ansi=false,ANSI 下从没跑过 b16_leftovers)。本批只改 size/cardinality/array_size 的路径，这 6 条都不经过它们。
   - b16_nz_mul、b16_nz_mul_pos、b16_nz_float、b16_cs_interval、b16_mget_subquery:allowlist 里已有 ansi=false 的 4 行，原因相同(负零乘法为性能接受、INTERVAL 不支持、子查询列的 map 下标)。
   - b16_cs_decimal_text:ansi=false 一致，ANSI 下 DECIMAL 文本是 `0E-8`,属既有的 ANSI 差异，记为遗留，本批不修。
2. 请补 allowlist(3.5、4.2 各跑一次 `run.py --only b16_leftovers --ansi true --update-allowlist`,参数照你 11:32 那次):
   - `git diff allowlist.csv` 只应新增这 6 个探针 × 两版 × LEGACY/CORRECTED,共 24 行，多出别的行就 STOP;
   - 前 5 个探针的 reason 照抄各自 ansi=false 行的 reason;
   - b16_cs_decimal_text 的 reason 写:`in ANSI mode StarRocks prints a zero DECIMAL in an array or struct cast to STRING as 0E-8, Spark as 0.00000000: a pre-existing ANSI difference found in batch 24, not fixed there (follow-up)`;
   - 补完后两版 ansi=true 各再跑一次不带 `--update-allowlist`,应全部 PASS。
3. allowlist 进拆分提交的第 2 个提交(`[UT] ...`)。然后停在拆分提交前，等我审查。

## N7 需求负责人：审查通过，按 4 个提交拆分(2026-12-17)

1. 审查结论：progress 11:37 的结果认可。allowlist 只新增 24 行(6 探针 × 两版 × LEGACY/CORRECTED,ansi=true),无删除;W1–W10 全部变红;b24fix2 上 test/sql、harness 两版 × ANSI 关/开全过。
2. **注意**:第 25 批的审计代理正在同一工作树里改 BE 存储层文件(可能还会往 cycle.sh 追加 X 项、改 docs/en)。所以每个提交都用**显式路径** `git add <文件>`,不要 `git add -A`/`-u`;提交前 `git diff --cached --stat` 核对只有下表文件。若 cycle.sh 或 docs/en 的 diff 里出现 X 项或与 size/cardinality/array_size 无关的内容，STOP 报告，不要提交。
3. 按 `audit-b24.md` 13.10 拆，13.14 新增的文件并入第 1 个提交:
   1. `[BugFix] Spark dialect: size of an array/map constructor folds only when Spark folds it (FE)`:SparkConstructorSize.java、SparkCollectionFunctions.java、SparkDialectHooks.java、SparkFunctionRewriter.java、SparkMathAggFunctions.java、SparkB24SizeConstructorTest.java、golden/function_status.csv
   2. `[UT] SQL test and harness probes for the size of a Spark constructor`:test/sql/test_spark_b24_size_constructor(T 与 R)、probes/b24_size_constructor.sql、diff/allowlist.csv
   3. `[Doc] Spark dialect: when the size of a constructor is folded`:docs/en/sql-reference/Spark_sql_dialect.md
   4. `[Doc] Record the batch 24 audit material`:toggle-fixes-w.py、cycle.sh、audit-b24.md、progress-b24.md
   提交说明末尾署名写 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`。不 push。
4. 完成后在 progress 里列出 4 个提交的哈希和文件数。
