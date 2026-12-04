# 第 10 批审计：外表惰性重试读不到懒读列(R1)、外表边界写进文档(R2)

审计代理，2026-11-20。基线 HEAD `ed0583bc69c`(标签 `spark-p2-b9-done`),hpdev 上部署的是 h2fix。施工说明见 `batch10-ext.md`,实测数据见 `research-ext/README.md`。

本批没有编译，没有跑测试，没有提交，也没有登录 hpdev。所有改动都在工作树里。

## 1. 结论

| 项 | 结论 |
|---|---|
| R1 修法 | 只改了 `be/src/exprs/selective_eval.h` 的 `evaluate_on_rows`:块里没有、但 `chunk->missing_column_provider()` 的 `can_provide` 为真的列，也算作"存在";建子块时先 `provide` 出整列，再按 `rows` 收集。`provide` 出错时把 Status 往上返回;返回空列也算错误。其余契约不变：空 `rows` 不求值、不读任何列返回 nullptr、全选走原块快路径。子块不带 provider |
| 原生文件 | 0 行。`selective_eval.h` 是二期新增的文件，只被 Spark 的惰性求值使用(`spark_lazy_eval.cpp`、`spark_dialect_hooks.h`) |
| R1 测试 | 在 `be/test/exprs/spark_selective_eval_test.cpp` 末尾加了 6 例(见 3.2)。4 例在撤改 I1 后变红，2 例撤改前后都绿，用来守住旧行为。不新建测试文件，因为新文件要改 `be/test/CMakeLists.txt` |
| R2 docs/en | "known and accepted"一节里，把"外表边界未测"一条换成实测结论(Parquet 字典过滤，含 B1、B4 的写法和例子);generate_series 一条扩写为"FROM 里的表函数",并写清退回原生解析的范围(3.3)。A3 已修，不写进文档 |
| 撤改 | 新建 `plan-audit/toggle-fixes-i.py`,只有 I1 一项。`cycle.sh` 的 PREFIXES 加了 `-i`,`revert-be` 能接受 I 项 |
| 同步文件数 | **9**:`selective_eval.h`、`spark_selective_eval_test.cpp`,以及 7 个 toggle 脚本(`toggle-fixes.py`、`-c`、`-e`、`-f`、`-g`、`-h`、`-i`) |

## 2. 改动清单

| 文件 | 改了什么 | sha1 前 12 位 |
|---|---|---|
| `be/src/exprs/selective_eval.h` | 合约注释加一条(懒读列由 provider 提供，不是表达式自带的列);`present` 的判定加上 provider;建子块时对懒读列先 `provide`,出错或返回空列都往上返回;加了 `#include <string>` | `8f152253cefd` |
| `be/test/exprs/spark_selective_eval_test.cpp` | 新增 `FakeMissingColumnProvider`、`MockLazySlotRef`、`MockAnsiCastGreaterExpr` 三个替身和 6 个用例;加了 `#include <utility>` | `5e44a9e5e736` |
| `docs/en/sql-reference/Spark_sql_dialect.md` | 见 3.3 | `ecc1f26648b8` |
| `$D/plan-audit/toggle-fixes-i.py`(新) | I1 | `6aa1b8d79549` |
| `$D/cycle/cycle.sh` | PREFIXES 改为 `toggle-fixes(-[cefghi])?\.py$`;`revert-be` 的项名接受 F/H/I,撤改时依次撤 F、H、I,恢复时按 I、H、F 的顺序;帮助文字同步。`bash -n` 通过 | `bafbf0bdafcd` |

docs/zh、docs/ja、`BE/`、`partitioned_db/` 没有动。

## 3. 设计理由

### 3.1 R1 为什么这样改

- **懒读列为什么要算作存在**:parquet 的 GroupReader 把懒读列留在 active chunk 之外，在块上挂 `LazyMaterializationContext` 作为 `MissingColumnProvider`。`ColumnRef::evaluate_checked`(`column_ref.cpp:53`)在块里找不到列时，会向它取列。
  - 急切求值时，整列 s 就是这样取到的，所以 cast 能对整列报错。
  - 惰性重试的 `evaluate_on_rows` 原来只看 `is_slot_exist`,把 s 当成"表达式自带的列"(lambda 参数、提取出来的公共子表达式)。结果:
    - `present` 为空时退回整块求值，原来的报错又出现了，这就是 A3;
    - `present` 里只有 k 时，子块缺 s,报 `slot_id 2 not found`,这就是旁证的那条。
- **按 `rows` 收集，而不是把 provider 挂到子块上**:provider 物化的是整块长度的列，挂到子块上，行数就对不上了。所以先把整列取出，再和块里已有的列一样做 `append_selective`。子块的列全部已物化，不需要 provider。
- **全选时不处理懒读列**:全选时直接在原块上求值,ColumnRef 自己会向原块的 provider 取列，所以不需要另外处理。修复之前，全选也会因为 `present` 为空而提前返回 nullptr,于是调用方又退回整块求值。修复后会走到快路径，结果相同，只少一次多余的求值。
- **`can_provide` 只在判定阶段调用，`provide` 推迟到建子块时**:这样空 `rows` 和全选这两条路径都不会多物化一次列。provider 本身要求幂等(`chunk.h:66`),它的缓存由 `LazyMaterializationContext` 负责。
- **错误处理**:
  - `provide` 返回的错误原样往上返回(`ASSIGN_OR_RETURN`)。它不是行级的 Spark 错误，`evaluate_eager_or_lazy` 也不会再重试。
  - `provide` 返回空列时，报 `InternalError`,不再退回 `get_column_by_slot_id`,否则那里会触发 DCHECK 或抛异常。
  - 另加一条 DCHECK:取出的列要么是常量列，要么行数等于整块行数。
- **影响范围**:只有块里缺列、又挂了 provider 时才走新分支，也就是外表 parquet 的懒读列。内表扫描的块不挂 provider,行为不变。

### 3.2 测试

**替身**
- `FakeMissingColumnProvider`:提供登记过的列，记录 `provide` 的调用次数，可以设成返回错误。
- `MockLazySlotRef`:照 ColumnRef 的取列方式，先找块，再找 provider。和真 ColumnRef 不同的是：两处都没有时，它返回 `slot_id N not found` 错误，而不是像真 ColumnRef 那样走 DCHECK。这样撤改后的红跑表现为断言失败，不会让测试进程直接退出。
- `MockAnsiCastGreaterExpr`:即 `spark_string_to_int_ansi(s) > 1`;有第二个子节点时是 `> k`。遇到非数字字符串报 CAST_INVALID_INPUT。

**用例**(数据仿照 A3:k = 1, 2, 2, 1,懒读的 s = '5', 'abc', '7', '0','abc' 只在 k = 2 的行上)

| 用例 | 断言 | 撤改 I1 后 |
|---|---|---|
| `andOverALazilyReadColumnEvaluatesTheSelectedRows` | 用 `make_and(k = 1, cast(s) > 1)` 求值(会依次走急切求值和惰性重试),不报错，结果是 true、false、false、false | 红(CAST_INVALID_INPUT) |
| `andOverALazilyReadColumnRaisesForASelectedRow` | 选中的行里有 'abc' 时，照常报 CAST_INVALID_INPUT | 绿(撤改前后都绿) |
| `evaluateOnRowsGathersACarriedAndALazilyReadSlot` | `cast(s) > k`,即 present 只含 k 的那种形状;rows {0, 3} 的结果是 true、false;provider 被调用 1 次 | 红(`slot_id 2 not found`) |
| `evaluateOnRowsReturnsTheErrorOfTheProvider` | provider 返回 IOError 时，错误原样返回 | 红(返回的是 nullptr) |
| `evaluateOnRowsFullSelectionUsesTheOriginalChunkAndItsProvider` | 全选走原块，结果有 2 行，provider 被调用 1 次 | 红(提前返回 nullptr) |
| `evaluateOnRowsWithoutAProviderKeepsTheFormerContract` | 没有 provider,或 provider 不能提供该列时，返回 nullptr;空 rows 不调用 provider | 绿(守住旧契约) |

施工说明要的 "provider 为空时的旧行为" 是最后一例;"present 只含 k" 是第 3 例。

### 3.3 R2:docs/en

- **Parquet 字典过滤**(B1、B4):
  - ANSI 下，外表 parquet 的字符串列如果是字典编码，含可报错函数的单列条件会在行组打开时对整份字典求值，字典里有非法值就报错。被另一列条件过滤掉的行、Spark 按页跳过的行，也都包括在内。
  - Spark 报不报错取决于文件布局(行组、页、column index)。
  - 例子用 B1:7 页、带 column index、`'abc'` 只在 k = 2 上的文件，执行 `cast(s as int) > 1 and k = 1`。Spark 4.2 和 3.5 ANSI 都返回 200,StarRocks 报 CAST_INVALID_INPUT;B4(`k <= 1`)的结果相同。
  - 偏差方向写明是 StarRocks 多报错;LEGACY 下与 Spark 一致。这些都来自 README 的实测表。
- **FROM 里的表函数**(FE 代码核实的范围):
  - `SparkRelationBuilder.visitTableValuedFunction` 对任何 `functionTable`(`FILES(...)`、`generate_series(...)` 等)抛 `SparkUnsupportedException`。
  - `SparkDialect.parse` 捕获后调用 `DialectDowngradePolicy.rollback(this, sql, ...)`,而传进去的 `sql` 是整个请求的文本。所以退回的不只是表函数本身，而是整条语句，连同同一请求里的其他语句，全部改由 StarRocks parser 解析，并按 StarRocks 语义执行(`ParsedDialect.STARROCKS`),ANSI 对其中任何部分都不生效。
  - `enable_dialect_downgrade` 默认开;关掉时直接报错。
  - 这和 README 的实测相符：带 FILES 的 A1 不报错，返回 371。
  - 原来的 generate_series 一条并入了这一条。

## 4. 撤改与自测

| 项 | 撤掉什么 | 应变红 |
|---|---|---|
| I1(BE) | `present` 判定里的 provider 条件改成 `false`。新分支不会再走到，代码仍能编译 | 3.2 表中标"红"的 4 例 |

本机自测(不编译):
- 整体撤改 A、C、E、F、G、H、I 再恢复，然后 I1 单独撤两次、恢复两次。
- 全部撤改时有 28 个文件含 REVERTED;恢复后改动文件的 sha1 前后一致，没有 REVERTED 残留。
- I1 的 on 串不是 off 串的子串，脚本里有 assert 检查。

## 5. 风险与遗留

- **R-a 内存**:惰性重试时，懒读列会被物化成整列(和急切求值时一样大),再从中收集选中的行。只有急切求值已经报错的块才会走到这里，代价和急切求值相当。
- **R-b 端到端**:外表的 test/sql 在集群上跑不了(BE 目录没有 Java 库),由需求负责人按 `research-ext/README.md` 临时补库，跑 `sr_run2.sh` 的 21 条。期望 A3 变成 200,其余 20 条与上次相同。
- **R-c `selective_eval.h` 被多处 include**:它是 inline 头文件，改动后，依赖它的 BE 目标都会重新编译，构建时间可能略长。

## 6. 实施者清单(第 10 批，构建名 i1fix)

所有命令都在 dev03 上、工作树 `/home/app/workspaces/starrocks/sr-worktrees/port41` 的 `$PLAN` 目录下执行(`PLAN=handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2`),只用固定入口。任何一步和期望不符，就贴出原文并写 STOP。

### 6.1 sync

```bash
./cycle/cycle.sh sync
./cycle/cycle.sh sync --check
# 期望:files 9(be/src 1、be/test 1、toggle 7),SYNC OK
```

### 6.2 先红

```bash
./cycle/cycle.sh revert-be "SparkSelectiveEvalTest.*" I1
# 期望:REVERT-BE OK;FAILED 的是 andOverALazilyReadColumnEvaluatesTheSelectedRows、
#   evaluateOnRowsGathersACarriedAndALazilyReadSlot、evaluateOnRowsReturnsTheErrorOfTheProvider、
#   evaluateOnRowsFullSelectionUsesTheOriginalChunkAndItsProvider;
#   andOverALazilyReadColumnRaisesForASelectedRow、evaluateOnRowsWithoutAProviderKeepsTheFormerContract 通过
```

### 6.3 be-ut(绿)

```bash
./cycle/cycle.sh be-ut "SparkSelectiveEvalTest.*:SparkConditionalGateTest.*:SparkSplitPartTest.*:SparkArrayAccessTest.*:SparkAnsiPerfPathTest.*:SparkAnsiArithmeticTest.*:SparkRoundingTest.*" i1-be
# 期望:0 FAILED;SparkSelectiveEvalTest 比 h2fix 多 6 例
```

### 6.4 构建、待部署确认、部署

```bash
./cycle/cycle.sh build i1fix
# 期望：打印三个 sha 前缀;只有 starrocks_be 变了,fe-core-4.1.jar 和 fe-grammar-spark-4.1.jar 与 h2fix 相同
# 在 progress-b10.md 写"待部署确认 i1fix",notes-b10 里出现"同意部署 i1fix"之后:
./cycle/cycle.sh deploy i1fix
./cycle/cycle.sh status
# 期望：集群上 be 的 sha 与 stage/i1fix 一致,fe-core 仍是 h2fix 的;BE 进程启动时间晚于制品;贴出 sha 和 PROC 两行
```

### 6.5 test/sql 回归

施工说明里说的"第 3、4 批惰性求值的用例"，仓库里没有按批次命名的目录，用的是覆盖守卫短路的两个用例:`test_spark_ansi_scan_pushdown`(存储层下推与守卫)、`test_spark_split_part`(AND/IF/CASE 守卫)。

```bash
./cycle/cycle.sh sql sql/test_spark_ansi_scan_pushdown
./cycle/cycle.sh sql sql/test_spark_split_part
./cycle/cycle.sh sql sql/test_spark_b9_agg_pushdown
./cycle/cycle.sh sql sql/test_spark_b9_rounding
./cycle/cycle.sh sql sql/test_spark_ansi_view_freeze
# 期望：都是 Ran 1,OK
```

### 6.6 harness 四组

固定入口 `hpd.sh harness`(四组全量)。期望：与第 9 批(h2fix)的基线相比，新增不一致为 0。

### 6.7 拆分提交(不 push)

1. `[BugFix] Read a lazily materialized column in the Spark lazy retry of a conditional`
   - 内容:`be/src/exprs/selective_eval.h`、`be/test/exprs/spark_selective_eval_test.cpp`。
   - 正文：外表 parquet 的懒读列不在块里，而是由块上的 MissingColumnProvider 提供。Spark 方言条件表达式的惰性重试(`evaluate_on_rows`)原来只看块里有没有这一列，结果要么退回整块求值、把未选中行的报错带回来，要么子块里缺列。现在把 provider 能提供的列也算作存在，先物化，再按选中的行收集。
2. `[Doc] Document the Parquet dictionary filter and the table function fallback of the Spark dialect`:只含 `docs/en/sql-reference/Spark_sql_dialect.md`。
3. 审计材料(`toggle-fixes-i.py`、`cycle.sh`、本报告)怎么处理，由需求负责人决定。

外表端到端的 21 条(第 1 节)和是否跑 TPC-DS,由需求负责人决定和执行，不在本清单里。
