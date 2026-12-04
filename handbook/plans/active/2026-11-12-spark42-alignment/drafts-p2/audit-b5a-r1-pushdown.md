# 第 5a 批整改 r1:R1-1 报错合取项不进存储层下推(审计代理)

审计代理 2026-11-17 按 HEAD `1a7470c1fb9` 写。依据:`review-b5a-r1.md`(R1-1)、`batch5a-isolation.md` §3.3–3.6、§9(D1 保留、D2、D3 宽松)、`audit-b5a-hooks.md`(§1.2 钩子约定、§4 门控)、`audit-b5a-conjuncts.md`(解法 A)。

本次只改了下面几处，没有编译整个 BE,没有部署，没有提交。为了核对代码能编译，在容器 `sr-port41-be-build` 里用 `compile_commands.json` 的原命令加 `-fsyntax-only -o /dev/null` 检查了两个 TU(`be/src/exec/olap_scan_prepare.cpp`、新测试文件),都通过，没有产出任何目标文件。红绿由实施者跑。

| 文件 | 状态 |
|---|---|
| `be/src/exprs/spark_dialect_hooks.h` | 改。`:31` 加 `#include <algorithm>`;`:213-283` 新增一节:`keep_out_of_storage_pushdown(const Expr&)`(`:233`)和 RAII 类 `StoragePushdownKeepOut`(`:249`) |
| `be/src/exec/olap_scan_prepare.cpp` | 改(原生文件，只加钩子)。`:28` include;`:275-276` 注释 + 构造钩子对象;`:291` `spark_keep_out.restore();`。共 4 行 |
| `be/test/exec/spark_scan_pushdown_test.cpp` | 新建,378 行,`SparkScanPushdownTest` 15 条 |
| `be/test/CMakeLists.txt:156` | 登记新测试(紧跟 `olap_scan_prepare_test.cpp`) |
| `test/sql/test_spark_ansi_scan_pushdown/{T,R}/test_spark_ansi_scan_pushdown` | 新建，内表 SQL 用例(T、R 内容相同) |

现有测试一条没改;`docs/zh`、`docs/ja`、未跟踪的 `BE/`、handbook 里别人的改动都没碰。

## 1. 根因核实(HEAD 行号)

### 1.1 OLAP 上 R1-1 的完整路径

FE 发来的合取项(review 里的计划):`c0 = a != 0`(守卫副本),`c1 = (a != 0) AND (spark_int_divide(10, a, 1) > 1)`(合并项)。

1. `ChunkPredicateBuilder::parse_conjuncts`(`olap_scan_prepare.cpp:273`)先 `normalize_expressions`(274),`c0` 由 `normalize_not_in_or_not_equal_predicate`(927 起，NE 分支)规范化成 `a NOT IN (0)`,`_normalized_exprs[0]=1`。`c1` 的根是 COMPOUND_PRED,各个 `normalize_*` 都不认它。
2. `enable_column_expr_predicate`(会话变量默认 true,经 `olap_scan_context.cpp:131-146` 传入)为真，调 `build_column_expr_predicates`(1341)。它用 `root_expr->get_slot_ids(&slot_ids)` 取列，要求 `slot_ids.size() == 1`。`Expr::get_slot_ids`(`expr.cpp:713-721`)对每个 `ColumnRef` 都 `push_back`,**不去重**,所以 `c1` 里 `a` 出现两次,size=2,整条 `c1` 不会成为列表达式谓词。
3. `_normalize_compound_predicates`(304)对没规范化的 `c1` 调 `_normalize_compound_predicate`(342):COMPOUND_AND 时建子 builder `ChunkPredicateBuilder<BoxedExpr, AND>`,把 `c1` 的**两个子项各自**作为合取项交给它(344-346)。
4. 子 builder 的 `parse_conjuncts`:`a != 0` 规范化;`spark_int_divide(10, a, 1) > 1` 只有一列 → `build_column_expr_predicates` 把它做成 `ColumnExprPredicate`(1356 单列判断,1381-1383 登记,经 `BoxedExpr::expr_context` 复制、prepare、open)。两个子项都规范化了，子 builder 返回 true(292),父 builder 把 `c1` 标为已规范化(334)。
5. 结果:`get_not_push_down_conjuncts`(1537-1545)里没有 `c1`,扫描后不再求值合并项;报错项变成存储层谓词树 AND 节点下的一个 `ColumnExprPredicate`。
6. 存储层求值:`ColumnExprPredicate::evaluate`(`storage/column_expr_predicate.cpp:95-142`)把**整列**放进一个临时 chunk 求值(`evaluate_and` 也是先对整段 `evaluate` 再与 selection 相与，148-156),不看同一列上 `a NOT IN (0)` 的结果，所以 a=0 那行算到了除法，报 `DIVIDE_BY_ZERO`。

`set enable_column_expr_predicate=false` 时第 4 步不做，子 builder 有一项没规范化，返回 false,`c1` 留在 not_push_down,扫描后由惰性 AND 求值——和 review 的观察一致。

review 的根因结论成立;补充两点:整条合并项本身因为 `get_slot_ids` 不去重而不走单列下推，真正把报错项送下去的是第 3 步的拆分;`ColumnExprPredicate` 不受同列其他谓词约束是因为它对整列求值。

### 1.2 zone map

`ColumnExprPredicate::zone_map_filter`(174-204)只在 `_monotonic` 时用 min/max(和 null)造 3 行求值;求值报错时返回 true(保留这个 zone),不会把错误抛出。所以 zone map 不会直接造成误报。但它会在 ANSI 函数上用 min/max 值求值;是否在 FunctionContext 里留下错误状态、影响后面对真实数据的求值，没有核实(本修复后报错项不再进存储层，这个问题不存在了)。

### 1.3 其他用 ChunkPredicateBuilder 的路径

`grep -rn ScanConjunctsManager be/src`:

| 调用方 | 用法 | 结论 |
|---|---|---|
| `exec/pipeline/scan/olap_scan_context.cpp:136-157`、`exec/olap_scan_node.cpp:540-551,694` | OLAP:谓词树进存储层;not_push_down 在 `olap_chunk_source.cpp:836-839` 用 `ExecNode::eval_conjuncts` 求值 | 本缺陷所在，修复覆盖 |
| `connector/lake_connector.cpp:103-116,362,741` | 存算分离内表，同上 | 同一个 builder,修复覆盖 |
| `exec/hdfs_scanner/hdfs_scanner.cpp:243-267` | Hive/Iceberg 等外表,`enable_column_expr_predicate = true` 写死,`is_olap_scan = false`;谓词树只用于统计信息过滤(行组 min/max、bloom、字典等，注释见 `_get_column_predicates`),数据行仍由全部合取项求值 | 合并项原来也会被拆开，报错项作为 `ColumnExprPredicate` 进行组统计/字典过滤;修复后合并项整条不进谓词树，守卫副本照常参与行组裁剪。行级结果原来就对(5a 外表用例已验证),修复只去掉了统计/字典层对报错项的求值 |

builder 内部还有两处自己建子 builder:`normalized_rf_with_null`(748 起)和 `normalize_join_runtime_filter` 的 IN 带 NULL 分支(839 起),它们的表达式都是运行时过滤器生成的比较/IN,不含报错函数，不受影响。

### 1.4 OR、IN、单个报错项

- **OR**:`a = 0 or 10 div a > 1` 是一个合取项。`pred_tree_params.enable_or` 打开时(会话的 OR 下推开关)走第 3 步的 OR 分支，子项拆开，报错项成为 `ColumnExprPredicate` 对整列求值;a=0 行被求值 → 报错。Spark 的 OR 短路，a=0 时 `true`,不报错。**和 R1-1 同类缺陷**,修复覆盖。`enable_or` 关闭时整条留在 not_push_down,原来就对。
- **IN**:`10 div a in (1, 5)` 的左边不是 slot,`normalize_in_*` 不认;单列，会成为列表达式谓词。它和下一条的情形相同。
- **单个报错项不在 AND 里**(`where 10 div a > 1`):原来是单列 `ColumnExprPredicate`。没有守卫时 Spark 对每个读到的行都求值，所以"存储层对读到的整列求值"本身和 Spark 一致;不一致只出现在存储层先于其他条件求值的情形:
  - 同列或别的列上，排在它后面、在 FE 解法 A 里保持独立的非报错项(规则 4,`c[last+1..]`)会被规范化成存储谓词。在 SR 里两者都在存储层，谁先过滤取决于存储层的列顺序与延迟物化;
  - 主键表删除向量、删除谓词过滤掉的行，存储谓词是否先于它们求值，没有核实。
  
  按任务要求，单个报错项现在也整条留在 not_push_down,由扫描后求值;"存储层在其他条件之前或在 zone map 上求值报错函数"这类路径一律不存在。需要说明的是：留在扫描后求值时，存储层已经按其他下推条件(包括规则 4 的尾部非报错项)去掉了行，所以 `10 div a > 1 and b > 3` 这种报错项在前的写法，内表上被 `b > 3` 去掉的行不会报错，而 Spark 的 Filter 会先算 `10 div a`。这是解法 A 规则 4 已登记的边界(progress-b5a"本批遗留"第 1 条,5b 写进 docs/en),本修复不改变它。
- **CASE/IF 整条**(`case when a = 0 then false else 10 div a > 1 end`):原来单列，会成为 `ColumnExprPredicate`,存储层用 `ExprContext::evaluate` 求值，里面的 CASE 仍走惰性钩子，行结果正确;修复后也整条留在 not_push_down(may_raise 覆盖子树)。

## 2. 修复

### 2.1 做法

`may_raise_error()` 由 `compute_may_raise_error` 自下而上传播(`spark_dialect_hooks.cpp:29-34`,子节点可能报错则父节点也可能报错),所以只要看每个合取项的根:根为真，整条不进任何存储层下推;根为假，它的子树里没有报错项，拆给子 builder 也安全。

具体：在 `parse_conjuncts` 开头构造 `spark_hooks::StoragePushdownKeepOut`。它把"标志为 0 且 `keep_out_of_storage_pushdown(*root)` 为真"的合取项在 `_normalized_exprs` 里临时标成 2(`kKeptOut`)。builder 的每一步(`normalize_in_or_equal_predicate` 两个版本、`normalize_binary_predicate`、`normalize_not_in_or_not_equal_predicate`、`normalize_is_null_predicate`、`normalize_join_runtime_filter` 的 IN 循环、`build_column_expr_predicates`、`_normalize_compound_predicates`)开头都是 `if (_normalized_exprs[i]) continue;`,于是全部跳过它:不成为列谓词、不进扫描键、不成为 `ColumnExprPredicate`、不拆给子 builder。`_normalize_compound_predicates` 之后 `restore()` 把标记清回 0,再计算返回值;析构也调 `restore()`,所以中途 `RETURN_IF_ERROR`/EOF 返回时不会留下标记。

清回 0 以后:
- 根 builder:`is_pred_normalized(i)` 为假，合取项进 `get_not_push_down_conjuncts`,扫描后由 `ExecNode::eval_conjuncts` 求值，惰性 AND/OR/CASE 保持 Spark 短路;
- 非根 builder:`normalized && !SIMD::contain_zero(_normalized_exprs)` 为假，父节点不下推这个复合谓词。

守卫副本 `a != 0` 是独立的、不含报错函数的合取项，照常规范化(zone map、短键、bitmap、bloom 不损失)。分区裁剪在 FE 完成，不受影响。

标记值选 2 的原因:`SIMD::contain_nonzero` 只认 1(simd.h:243-245 的注释),标记不会被 `_normalize_compound_predicates` 第一行的计数当成"已规范化";而所有 `if (_normalized_exprs[i])` 都把它当作非 0 跳过。各步只会把 0 改成 1,不会改动非 0 的标志;`_normalize_compound_predicates` 超限回退时只清它自己标过的复合项下标。`restore()` 只清仍为 2 的位置。

### 2.2 原生方言

- 原生表达式的 `may_raise_error()` 恒为 false(`compute_may_raise_error` 只认 Spark 函数名;D1 已登记用户在 StarRocks 方言里显式写 `spark_int_divide(a, b, 1)` 的例外，同 `audit-b5a-conjuncts.md` §1.2),什么都不标,`_marked` 为空、不分配,`restore()` 空循环，后面执行的是基线代码，结果逐字节相同。
- 开销：每次 `parse_conjuncts` 对每个合取项一次 `may_raise_error()`(虚调用 + `call_once` 快路径，见 audit-b5a-hooks §4.1 第 1 条)。`parse_conjuncts` 只在扫描准备时调用(OLAP 每个扫描上下文一次;外表每个 scanner 一次),不在 chunk 或行循环里。和 §4 的"每个 chunk 一次"不是一个量级，不需要门控字节。
- 原生文件 `olap_scan_prepare.cpp` 只多 4 行:include、注释、构造、`restore()`。判断和标记逻辑都在 `spark_dialect_hooks.h`。

### 2.3 和建议签名的差别

任务建议的 `spark_hooks::keep_out_of_storage_pushdown(const Expr&)` 照写(`:233`)。另加 RAII 类，是因为 builder 有 8 处各自的循环，逐处加判断会在原生文件里多出 8 处钩子;用标志位让它们自然跳过，原生侧只需要一个构造和一个 `restore()`。

## 3. 测试

### 3.1 BE UT:`be/test/exec/spark_scan_pushdown_test.cpp`

用真实的 thrift 树建表达式:`spark_int_divide`(fid 400109,`gensrc/script/spark_functions.py:219`)的 FUNCTION_CALL,第三个参数是 TINYINT 字面量 eval_mode。每个场景跑两遍:ANSI(1,会报错，应留出)和 LEGACY(0,同一函数、同一形状，不会报错)。LEGACY 是对照：证明未改的 builder 确实会把这种形状下推，所以 ANSI 的断言在修复前一定是红的;对照在修复前后都应该是绿的。slot 用 BIGINT(FE 实际是 `CAST(a AS BIGINT)`,builder 看到的形状一样：函数下面只有一个 slot)。

| 用例 | 断言 | 修复前 |
|---|---|---|
| `guardIsPushedDownAndTheMergedRaisingAndIsKeptOut` | `[a != 0, (a != 0) AND (div > 1)]`:守卫已规范化，合并项未规范化 | 红(合并项被拆开下推) |
| `controlTheLegacyMergedAndIsStillPushedDown` | LEGACY 下两条都规范化 | 绿 |
| `mergedRaisingAndIsInTheNotPushDownConjuncts` | `ScanConjunctsManager::get_not_push_down_conjuncts` 恰好返回合并项 | 红(列表为空) |
| `nestedMergedRaisingAndIsKeptOut` | `((b <= 3) AND (a != 0)) AND (div > 1)` 未规范化 | 红 |
| `controlTheLegacyNestedMergedAndIsStillPushedDown` | LEGACY 下规范化 | 绿 |
| `singleRaisingItemIsNotAColumnExprPredicate` | `div > 1` 单独一项未规范化 | 红(成为列表达式谓词) |
| `controlTheLegacySingleItemIsAColumnExprPredicate` | LEGACY 下规范化 | 绿 |
| `raisingOrIsKeptOut` | `(a = 0) OR (div > 1)`(`enable_or=true`)未规范化 | 红 |
| `controlTheLegacyOrIsStillPushedDown` | LEGACY 下规范化 | 绿 |
| `keptOutWithoutColumnExprPredicatesToo` | 关掉列表达式下推，守卫仍规范化，合并项和单项都未规范化 | 绿(特征用例，锁住 workaround 路径不变) |
| `childBuilderWithAKeptOutChildIsNotFullyNormalized` | 非根 builder,`[a != 0, div > 1]`:返回 false,守卫已规范化，报错项未规范化 | 红 |
| `controlTheLegacyChildBuilderIsFullyNormalized` | LEGACY 非根 builder 返回 true | 绿 |
| `keepOutMarksOnlyRaisingConjunctsAndRestoresThem` | 直接测 `StoragePushdownKeepOut`:只标"标志为 0 且会报错"的项;已为 1 的不动;`restore()` 幂等;析构清标记;全是原生项时不标 | 编译不过(类不存在),属于新代码的单测 |

每条 ANSI 用例先 `ASSERT_TRUE(may_raise(i))`,LEGACY 先 `ASSERT_FALSE`,夹具不对时在前置断言上失败，不会被误读成修复问题。若某条对照在未改代码上就红，说明夹具和真实路径不符，先停下回报，不要改断言。

### 3.2 撤改即失败

编译后在新代码上临时改一处，跑 `--gtest_filter="SparkScanPushdownTest*"`,贴出红的输出，恢复后用 `git diff` 确认没有残留。失败都应是断言不符，不是编译错误:

1. **去掉钩子**:把 `olap_scan_prepare.cpp:276` 改成 `// spark_hooks::StoragePushdownKeepOut ...` 并把 `:291` 一并注释掉(否则编不过)。红:`guardIsPushedDown…`、`mergedRaisingAndIsInTheNotPushDownConjuncts`、`nestedMergedRaising…`、`singleRaisingItem…`、`raisingOrIsKeptOut`、`childBuilderWithAKeptOutChild…` 共 6 条;对照和 `keepOutMarks…` 仍绿。这一项同时就是"恢复成修复前"的复现。
2. **判断恒假**:`spark_dialect_hooks.h:234` 改成 `return false;`。红：上面 6 条 + `keepOutMarks…`(计数为 0)。证明判断确实经过这个钩子。
3. **去掉提前清标记**:只删 `olap_scan_prepare.cpp:291` 的 `spark_keep_out.restore();`。红:`childBuilderWithAKeptOutChildIsNotFullyNormalized`(返回 true)。根 builder 的用例仍绿(析构在返回后清标记)。
4. **析构不清标记**:把 `~StoragePushdownKeepOut() { restore(); }` 改成空函数体。红:`keepOutMarks…` 第二段("an early return…")。

### 3.3 内表 SQL:`test/sql/test_spark_ansi_scan_pushdown`

Spark 方言 + `spark_ansi_enabled = true`,表 `r5a(id INT, a INT NULL, s STRING NULL)`,行 (1,0,'x')、(2,5,'7')、(3,2,'abc')、(4,NULL,'9'):

| SQL | 期望 | 期望值来源 | 修复前 |
|---|---|---|---|
| `where a <> 0 and 10 div a > 1` | 2、3 | Spark 4.2.0 / 3.5.2 实测(review-b5a-r1) | `DIVIDE_BY_ZERO` |
| `where id <= 3 and a <> 0 and 10 div a > 1` | 2、3 | Spark 语义推出;review 里 SR 修复前也返回 2、3 | 2、3 |
| `where a = 0 or 10 div a > 1` | 1、2、3 | Spark 语义推出(OR 短路;a 为 NULL 时 NULL,滤掉) | 会话打开 OR 下推时应为 `DIVIDE_BY_ZERO`,未实测 |
| `where case when a = 0 then false else 10 div a > 1 end` | 2、3 | Spark 语义推出 | 2、3(CASE 惰性) |
| `where a = 0 and 10 div a > 1` | `[REGEX].*DIVIDE_BY_ZERO.*` | Spark 两版都报错(VALUES 上 review 已验证 SR 同样报错) | 报错 |

后 4 条的期望值没有在 Spark 上跑过，**实施者部署后用 Spark 4.2 和 3.5 各跑一次**(和 review 同样的建表与数据)核对;不一致时以 Spark 为准，回报再改，不要直接改 R 文件。错误一条用 `[REGEX]`,因为错误原文里带后端 ID 等会变的部分。SQL 测试框架的错误格式以 `test/sql` 其他 R 文件为准，若 `[REGEX]` 需要整行匹配 `E: (...)`,改成 `[REGEX]E: .*DIVIDE_BY_ZERO.*`。

## 4. 给实施者的命令

编译和新 UT(容器 `sr-port41-be-build`,沿用 §2.5 的增量 UT 目录;新文件已在 CMake 登记,`run-be-ut.sh` 会重跑 cmake):

```bash
cd /home/app/workspaces/starrocks/sr-worktrees/port41
BUILD_TYPE=Release ./run-be-ut.sh -j 32 \
  --gtest_filter="SparkScanPushdownTest*:ChunkPredicateBuilderTest*:ConjunctiveTestFixture*" \
  2>&1 | tee /tmp/b5a-r1-pushdown-be.log
```

§2.5 过滤器(回归，`Spark*` 已包含新用例):

```bash
BUILD_TYPE=Release ./run-be-ut.sh -j 32 \
  --gtest_filter="Spark*:SparkSelectiveEvalTest*:VectorizedCaseExprTest*:VectorizedCompoundPredicateTest*:NgramBloomFilterNotPredicateTest*:VectorizedConditionExprTest*:VectorizedCoalesceExprTest*:ArrayElementExprTest*:MathFunctions*:StringFunctions*:AggregateTest*:RegexpSplit*:ChunkPredicateBuilderTest*:ConjunctiveTestFixture*" \
  2>&1 | tee /tmp/b5a-r1-pushdown-s25.log
```

外表谓词树也经过这个 builder,建议加跑 parquet 读取器用例(它们用 `ScanConjunctsManager`,原生表达式，结果必须不变):

```bash
cd be/ut_build_Release/test
./starrocks_test --gtest_filter="FileReaderTest*" 2>&1 | tee /tmp/b5a-r1-pushdown-parquet.log
```

必须同时贴出:
- `git diff 1a7470c1fb9 -- be/src` 只有 `exprs/spark_dialect_hooks.h` 和 `exec/olap_scan_prepare.cpp`(后者 4 行);
- `git diff 1a7470c1fb9 -- be/test` 只有新增的 `exec/spark_scan_pushdown_test.cpp` 和 `CMakeLists.txt` 的 1 行;
- 3.2 的 4 项撤改各自的红输出。

部署后(先"待部署确认"):
1. 复现 review 的 4 条 SQL(`zz_tmp.r5a`):第 1 条应返回 2、3;另外 3 条结果不变。再加 `set enable_column_expr_predicate=false` 重跑第 1 条，结果相同。
2. 跑 `test/sql/test_spark_ansi_scan_pushdown`(按本机 sql-tester 的用法，例如 `cd test && python3 run.py -d sql/test_spark_ansi_scan_pushdown -v`,以 test 目录的 README 为准)。
3. 守卫仍下推的运行期证据：同一条 SQL 开 `enable_profile`,`OLAP_SCAN` 的 `PushdownPredicates` 不少于 1,`NonPushdownPredicates` 为 1(合并项)。
4. harness 四组(3.5/4.2 × ansi false/true,和 progress-b5a N20 同样的跑法),和 5a 基线逐条一致(954 探针)。harness 的探针多在 VALUES 上，本修复只影响扫描节点，预期没有差异;有差异时先贴出探针 ID 和计划，不要更新 allowlist。

## 5. 风险，与第 3 批结论

1. **内表性能**:Spark ANSI 下含报错函数的合并项从存储层的 `ColumnExprPredicate` 改到扫描后求值。对需要读的行，两边都是整列求值，代价相近;损失的是这类合取项的 zone map(只在单调时才用)和延迟物化里"先用它过滤再读其他列"。守卫副本照常下推。原生方言和 Spark LEGACY 不受影响。§5.1 第 3 条的 14 格性能门禁里，原生格不会变;ANSI 格里如果有"单列守卫 + 报错项"的 WHERE,可能有小幅变化，建议在下一轮 c6 测量时把它当成新基线，而不是回归。
2. **第 3 批结论**:
   - review-b3-r1 在 `spark_t3_perf.big` 上实测 `a <> 0 and 10 div a > 1` 不报错(计数 500)。当时的计划已经是合并项 `(a != 0) AND (...)`(`batch5a-isolation.md` §3.1 引用的 `extractConjunctsForOlapScan`),按 1.1 的路径同样会被拆开下推;那次没有报错，说明是否报错取决于存储层的数据布局和求值顺序(没有在本次核实具体原因，`big` 现在读不了)。所以第 3 批"内表短路正确"的结论**依赖数据**,修复后才与数据无关。第 3 批的语义结论(harness 探针、VALUES、投影)和原生性能结论不受影响;建议在第 3 批的完成汇报或 5b 的边界里补一句"R1-1 在 5a r1 修复，之前内表单列守卫在部分数据上会报错"。
   - 第 3 批 ANSI 内表的性能格若含这类 WHERE,数字来自修复前的下推路径，见第 1 条。
3. **外表**:`hdfs_scanner` 的谓词树只用于统计/字典过滤，合并项退出以后，行组裁剪只靠守卫副本，行结果不变。外表上 `conjunct_ctxs_by_slot`(按列的单列合取项，parquet 字典过滤和逐列先过滤)不经过本 builder,它们拿到的是完整的合并项或单个报错项，求值仍走惰性钩子;单个报错项在全局字典或 parquet 字典上求值时，可能对本次扫描不会读到的值报错。这是外表的另一条路径，不在 R1-1 范围内，建议登记 phase2-later,不在本次改。
4. **内表全局低基数字典**:not_push_down 里的单列字符串合取项会被改写成在字典值上预先求值(`DictOptimizeParser`)。报错项若是单列字符串的转换(例如 ANSI 的 `cast(s as int)`),可能对字典里有、但本次扫描读不到的值报错。修复前它在存储层;`build_column_expr_predicates` 对字符串列在 `allow_throw_exception` 时已经跳过(HEAD 1372),说明上游也认为这条路径对会抛错的表达式不安全。本次没有核实 Spark 会话是否设置了 `allow_throw_exception`、字典改写是否看 `may_raise_error`,建议实施者部署后用 `s <> 'abc' and cast(s as int) > 1`(低基数字典开、ANSI)抽测一次;如有问题另立缺陷，不阻塞本次提交。
5. **范围**:修复只看合取项的根;`may_raise_error` 的传播是这个做法的前提(`spark_dialect_hooks.cpp:30-34`)。将来如果某种 Spark 表达式覆盖 `may_raise_error()` 而不包含子节点(现有的覆盖只有 `ArrayElementExpr`,它用 `|| Expr::may_raise_error()` 带上了子节点),要同步检查这里。

## 6. 建议提交说明

```
[BugFix] Keep the raising Spark conjuncts out of the storage predicate pushdown

Under the Spark ANSI dialect the FE keeps a guard and the raising items it
protects in one merged AND (and copies the guard in front). On OLAP and lake
tables the BE ChunkPredicateBuilder split that AND into a child builder and
pushed a single-column raising child down as a ColumnExprPredicate, which the
storage evaluates over every row read, outside its guard: `where a <> 0 and
10 div a > 1` raised DIVIDE_BY_ZERO where Spark returns the rows.

A conjunct whose root may_raise_error() is now kept out of every storage
pushdown (column predicates, scan keys, column expression predicates and the
compound split) and stays a not-push-down conjunct evaluated after the scan
by the lazy conditional operators. The decision enters through
spark_hooks::keep_out_of_storage_pushdown(); the native builder only adds the
hook object, and native expressions never raise, so nothing changes for them.
The guard copies are still pushed down.
```
