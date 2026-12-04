# 第 5a 批搬家清单 S1:BE 聚合与构建

S1 流水线 2026-11-15 按 HEAD `cfdbe59aff5` 写，上游基线是 `19dcb0cfb24`。`$PLAN = handbook/plans/active/2026-11-12-spark42-alignment/`,`$WT = /home/app/workspaces/starrocks/sr-worktrees/port41`。施工说明见 `batch5a-isolation.md` §1.1、§1.2、§2、§9,钩子契约见 `audit-b5a-hooks.md` §1。

本清单的项:B2b、B3c、B4、B5、B6、G1b、G2b,共 7 项;另外负责 S2 和 WP2 新建的 BE 文件在 CMake 里的登记。

## 0. 通用约定

- 下文的行号都是 HEAD `cfdbe59aff5` 的行号，用 `git show cfdbe59aff5:<path> | cat -n` 可以看到。
- **同一文件内有多处修改时，按本清单给出的顺序做，顺序已经排成从文件底部往上**,所以每一步用的都是 HEAD 行号，不会漂移。
- 新文件的内容用 §8 的生成脚本从 `cfdbe59aff5` 逐字抽取，不要手抄。脚本已在暂存目录里试跑过，抽出的正文和原段一致(机械替换见各项)。
- 新文件写完后跑一次 `clang-format -i <新文件>`,用仓库的 `.clang-format`,`ColumnLimit: 120`。按本清单写出的行都不超过 120 列;clang-format 如果有改动，只能是空白，否则回报。
- 契约核对:S1 没有调用任何钩子。B5 的 `register_spark()` 是 `audit-b5a-hooks.md` §1.2 表中"B5"那一行的写法，和契约一致。§1.1 的 R1–R6 都是 FE 项，和 S1 无关。§1.8 第 2 条"WP2 的 `spark_dialect_hooks.cpp`、`spark_lazy_eval.cpp`、`spark_array_access.cpp` 由实施者登记到 CMake"已在 B2b 落实(登记时机见 B2b)。

## 1. B3c(a 类，S1):collect_set 的浮点去重搬出 `array_agg.h`

**源**:`be/src/exprs/agg/array_agg.h`

- HEAD 683-740 行(58 行)。其中搬走的是 684-738 行:注释、`struct FloatingSetMode`、`floating_set_mode`、`mark_floating_set_duplicates`、`normalize_floating_elements`。683 行 `private:`、739 行空行、740 行 `public:` 三行直接删除。
- 起始锚点(683):`private:`
- 结束锚点(740):`public:`;它的下一行(741)是 `    // V2 support order by`,这一行保留。
- 680-681 行(`is_result_non_nullable`)属于 B3a(c 类),**不动**。

**目标**:新文件 `be/src/exprs/agg/spark_collect_set.h`。header-only,不进 CMake。

> 和施工说明不同(要求需求负责人确认，见 §10 第 1 条):施工说明写的是"搬进 `spark_dialect_kernels.h`"。但这个头文件第 17-19 行注明了它**故意不依赖 StarRocks**,`drafts-p1/be/harness/run.sh` 会用普通 g++ 单独编译它。这三个辅助函数要用 `FunctionContext`、`Column`、`ColumnHelper`、`Buffer` 和 `phmap`,放进去会把 harness 编坏。所以本清单放进新文件 `agg/spark_collect_set.h`,命名空间仍是 `starrocks::spark_kernels`,这个文件再 include `spark_dialect_kernels.h`。

新文件骨架如下(正文由 §8 脚本生成，共 92 行):

```cpp
// Copyright 2021-present StarRocks, Inc. All rights reserved.
// ...(Apache 2.0 头，13 行，和 aggregate_factory.hpp 第 1-13 行逐字相同)

#pragma once

// Spark collect_set over FLOAT/DOUBLE (phase 2 batch 5a, B3c): the dedup mode and the two column helpers that
// ArrayAggAggregateFunctionV2 calls for spark_collect_set. Moved out of agg/array_agg.h; the scalar kernels stay
// in exprs/spark_dialect_kernels.h, which keeps no StarRocks dependency (drafts-p1/be/harness compiles it alone).

#include <cstddef>
#include <cstdint>

#include "column/column.h"
#include "column/column_helper.h"
#include "column/vectorized_fwd.h"
#include "exprs/function_context.h"
#include "exprs/spark_dialect_kernels.h"
#include "gutil/casts.h"
#include "types/logical_type.h"
#include "util/phmap/phmap.h"

namespace starrocks::spark_kernels {

<HEAD 684-690 去掉 4 格缩进:注释 3 行 + struct FloatingSetMode>

template <bool IsSet>
<HEAD 692-708 去掉 4 格缩进;692 行的 "static FloatingSetMode floating_set_mode" 改成 "FloatingSetMode floating_set_mode">
<HEAD 710-738 去掉 4 格缩进;710、725 行开头的 "static void " 改成 "inline void ">

} // namespace starrocks::spark_kernels
```

机械替换(R 规则):

- R-B3c-1:所有行去掉 4 格缩进，因为从类成员变成了命名空间里的函数。
- R-B3c-2:`static FloatingSetMode floating_set_mode(` 改成 `template <bool IsSet>` 加 `FloatingSetMode floating_set_mode(`。函数体里的 `if constexpr (IsSet)` 不变，原来读的是类模板参数，现在读函数模板参数。
- R-B3c-3:`static void mark_floating_set_duplicates(` 和 `static void normalize_floating_elements(` 改成 `inline void ...`。`static ` 和 `inline ` 一样长，续行的对齐不变。
- 函数体里的 `spark_kernels::mark_floating_duplicates`、`spark_kernels::normalize_floating` 不改。在 `starrocks::spark_kernels` 里写限定名照样能解析。

**源处留下什么**(`array_agg.h`,按顺序做):

1. 删除 683-740 行，整段删除。删完后 681 行 `is_result_non_nullable`、682 行空行之后，紧接 `    // V2 support order by`。
2. 592 行
   `            normalize_floating_elements(ctx, elements_col, elements_before);`
   改成
   `            spark_kernels::normalize_floating_elements(ctx, elements_col, elements_before);`
3. 539 行
   `            mark_floating_set_duplicates(ctx, *res, elem_size, floating_mode.dedup_nan, &duplicated_flags);`
   改成下面两行(加上前缀后是 122 列，按 clang-format 折行):
   ```cpp
               spark_kernels::mark_floating_set_duplicates(ctx, *res, elem_size, floating_mode.dedup_nan,
                                                           &duplicated_flags);
   ```
4. 535 行
   `        const FloatingSetMode floating_mode = floating_set_mode(ctx);`
   改成
   `        const spark_kernels::FloatingSetMode floating_mode = spark_kernels::floating_set_mode<IsSet>(ctx);`
5. 27 行 `#include "exprs/spark_dialect_kernels.h"` 删除，在 25 行 `#include "exprs/agg/aggregate.h"` 之后插入 `#include "exprs/agg/spark_collect_set.h"`。按字母序，它位于 `exprs/agg/aggregate.h` 和 `exprs/function_context.h` 之间。`spark_kernels::` 仍然经由新头文件传递可见。

**配套改动**:没有别的了。`array_agg.h` 里 `spark_kernels` 只在这三个辅助函数里用到，HEAD 的 715、719、730、735 行都在被搬走的段里。

**和其他人的交接**:第 3 步让文件多出一行，所以 B3b(审计代理，WP2)的 HEAD 656-664 行在 WP1 之后变成 **657-665 行**(656 行在第 3 步之后)。这一点要告诉审计代理。

**验证**:

```bash
cd $WT
# 1) 新文件里的正文 = HEAD 684-738 去掉缩进并套用 R-B3c-2/3(两边都去掉空行比较)
diff <(git show cfdbe59aff5:be/src/exprs/agg/array_agg.h | sed -n 684,738p | sed 's/^    //; s/^static FloatingSetMode /FloatingSetMode /; s/^static void /inline void /' | grep -v '^$') \
     <(sed -n '/^namespace starrocks::spark_kernels {/,/^} \/\/ namespace/p' be/src/exprs/agg/spark_collect_set.h | sed '1d;$d' | grep -v '^$' | grep -v '^template <bool IsSet>$') && echo B3c-body-OK
# 2) array_agg.h 里已没有这些定义，调用处都带了前缀
git grep -n 'FloatingSetMode\|floating_set_mode\|mark_floating_set_duplicates\|normalize_floating_elements\|spark_dialect_kernels\|spark_collect_set' -- be/src/exprs/agg/array_agg.h
#    期望正好 4 行:第 26 行的 include "exprs/agg/spark_collect_set.h",535、539、593 行(593 就是原来的 592 行);539 的续行里没有这些名字，不会出现
# 3) 相对 HEAD 的改动只有这些
git diff --stat cfdbe59aff5 -- be/src/exprs/agg/array_agg.h      # 期望 5 insertions(+), 62 deletions(-)
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change cfdbe59aff5 -- be/src/exprs/agg/array_agg.h be/src/exprs/agg/spark_collect_set.h
```

## 2. B4(a 类，S1):5 个 `MakeSpark*` 工厂搬出 `aggregate_factory.hpp`

**源**:`be/src/exprs/agg/factory/aggregate_factory.hpp`,有 4 段，每段都是整段删除。按下面的顺序做:

| 步 | HEAD 行 | 起始锚点 | 结束锚点 | 内容 | 去向 |
|---|---|---|---|---|---|
| 1 | 402-409 | `template <typename NestedState, IsAggNullPred<NestedState> AggNullPredType>`(402,就是 `MakeSparkNullableAggregateFunctionVariadic` 定义的那一个;394 行也有同样的文字，那一个属于原生 `MakeNullableAggregateFunctionVariadic`,别删错) | 409 行空行(408 是 `}`) | 类外定义 `AggregateFactory::MakeSparkNullableAggregateFunctionVariadic` | 新文件中的类外定义,402-408 |
| 2 | 190-194 | `    // Spark-only variant: same wrapper, plus a no-NULL batch fast path for the nested Spark aggregate.` | 194 行空行(193 是 `            AggregateFunctionPtr nested_function, AggNullPredType null_pred = AggNullPredType());`) | 声明 `MakeSparkNullableAggregateFunctionVariadic` | 新 struct 的 190-193 |
| 3 | 128-158 | `    // Spark collect_list/collect_set: drop NULL values and always return an array.` | 158 行空行(157 是 `    }`,`MakeSparkPercentileApproxAggregateFunction` 结束) | `MakeSparkCollectAggregateFunctionV2`、`MakeSparkAvgAggregateFunction`、`MakeSparkSumAggregateFunction`、`MakeSparkIntegerSumAggregateFunction`、`MakeSparkPercentileApproxAggregateFunction` | 新 struct 的 128-157 |
| 4 | 53-57 | `#include "exprs/agg/spark_avg.h"` | `#include "exprs/agg/spark_sum.h"` | 5 个 Spark include | 新文件的 include |

删完以后，这个文件应当**和基线 `19dcb0cfb24` 逐字节相同**(B4 就是它在 `19dcb0cfb24..HEAD` 里的全部改动)。

**目标**:新文件 `be/src/exprs/agg/factory/spark_aggregate_factory.hpp`。header-only,不进 CMake。骨架如下(由 §8 生成，共 79 行):

```cpp
// (Apache 2.0 头，13 行，同 aggregate_factory.hpp 第 1-13 行)

#pragma once

#include <utility>

#include "exprs/agg/aggregate.h"
#include "exprs/agg/array_agg.h"
#include "exprs/agg/nullable_aggregate.h"
#include "exprs/agg/spark_avg.h"
#include "exprs/agg/spark_integer_sum.h"
#include "exprs/agg/spark_nullable_aggregate.h"
#include "exprs/agg/spark_percentile_approx.h"
#include "exprs/agg/spark_sum.h"
#include "types/logical_type.h"

namespace starrocks {

// The Spark dialect aggregate factories (phase 2 batch 5a, B4), moved out of AggregateFactory
// (agg/factory/aggregate_factory.hpp). The only user is agg/factory/spark_aggregate_resolver.cpp.
struct SparkAggregateFactory {
<HEAD 128-157 逐字>

<HEAD 190-193 逐字>
};

<HEAD 402-408,其中 403 行的 "AggregateFactory::MakeSpark" 改成 "SparkAggregateFactory::MakeSpark">

} // namespace starrocks
```

机械替换:R-B4-1:`AggregateFactory::MakeSpark` 改成 `SparkAggregateFactory::MakeSpark`。新头文件里只有 403 行这一处;调用方的同名替换见 B5、B6。

**源处留下什么**:四段都整段删除，不留任何行。

**配套改动**:

- 测试不受影响。`spark_avg_test.cpp`、`spark_sum_test.cpp`、`spark_percentile_approx_test.cpp`、`spark_ansi_functions_test.cpp` 都直接 include 各自的 `exprs/agg/spark_*.h`,不经过 `aggregate_factory.hpp`,已用 grep 确认。`be/src` 里用到 `MakeSpark*` 的只有 `aggregate_resolver.hpp` 和 `aggregate_resolver_others.cpp`,这两处都在 B5、B6 里改名。
- `aggregate_factory.cpp` 和其他 `aggregate_resolver_*.cpp` 不用 Spark 的类型，不用改。

**验证**:

```bash
cd $WT
git diff 19dcb0cfb24 -- be/src/exprs/agg/factory/aggregate_factory.hpp       # 期望:空输出(回到基线)
diff <(git show cfdbe59aff5:be/src/exprs/agg/factory/aggregate_factory.hpp | sed -n '128,157p;190,193p;402,408p' | sed 's/AggregateFactory::MakeSpark/SparkAggregateFactory::MakeSpark/' | grep -v '^$') \
     <(sed -n '/^struct SparkAggregateFactory {/,/^} \/\/ namespace starrocks/p' be/src/exprs/agg/factory/spark_aggregate_factory.hpp | sed '1d;$d' | grep -v '^$' | grep -v '^};$') && echo B4-OK
git grep -n 'AggregateFactory::MakeSpark' -- be/src     # 期望：每一处都是 SparkAggregateFactory::MakeSpark
```

## 3. B5(b 类，S1):`add_aggregate_mapping_spark_variadic` 在类里只留声明

**源**:`be/src/exprs/agg/factory/aggregate_resolver.hpp`。按下面的顺序做:

1. **HEAD 194-213 行**。起始锚点(194):`    // Spark-only variant of add_aggregate_mapping_variadic: the nullable wrapper adds a no-NULL batch fast`;结束锚点(213):`    }`,紧接在 212 行 `        }` 之后;214 行是空行，下一行(215)是 `    template <LogicalType ArgLT, LogicalType ResultLT>`。
   - 194-200 行保留，不改，但 196 行要改(见下面的替换文字)。
   - 201 行末尾的 ` {` 改成 `;`。
   - 202-213 行(函数体 11 行和 `}`)整段删除，搬进 B6 的新文件。
   - 194-213 行最终变成下面 8 行(逐字):

```cpp
    // Spark-only variant of add_aggregate_mapping_variadic: the nullable wrapper adds a no-NULL batch fast
    // path for the nested Spark aggregate, so the native wrappers (and every native variadic aggregate that
    // shares them) keep their current execution path. Defined in spark_aggregate_resolver.cpp, its only user.
    template <LogicalType ArgType, LogicalType RetType, class StateType,
              typename SpecificAggFunctionPtr = AggregateFunctionPtr,
              IsAggNullPred<StateType> AggNullPred = AggNonNullPred<StateType>>
    void add_aggregate_mapping_spark_variadic(const std::string& name, bool is_window, SpecificAggFunctionPtr fun,
                                              AggNullPred null_pred = AggNullPred());
```

2. **HEAD 72 行** `    void register_boolean();` 之后插一行:
   `    void register_spark();`

**目标**:函数体搬进 `be/src/exprs/agg/factory/spark_aggregate_resolver.cpp`,放在命名空间开头，任何 Dispatcher 之前(见 B6 的骨架)。类外定义的写法:

```cpp
// Declared in aggregate_resolver.hpp. Defined here because this translation unit is its only user.
template <LogicalType ArgType, LogicalType RetType, class StateType, typename SpecificAggFunctionPtr,
          IsAggNullPred<StateType> AggNullPred>
void AggregateFuncResolver::add_aggregate_mapping_spark_variadic(const std::string& name, bool is_window,
                                                                 SpecificAggFunctionPtr fun, AggNullPred null_pred) {
<HEAD 202-212 去掉 4 格缩进,"AggregateFactory::MakeSpark" 改成 "SparkAggregateFactory::MakeSpark">
}
```

机械替换:

- R-B5-1:类外定义不再写默认模板实参和默认函数实参，约束 `IsAggNullPred<StateType>` 照写。C++ 要求类外定义和类内声明的模板形参表一致，默认值只能写在声明里。
- R-B5-2:去掉 4 格缩进。
- R-B5-3:204、210 行的 `AggregateFactory::MakeSparkNullableAggregateFunctionVariadic` 改成 `SparkAggregateFactory::...`(R-B4-1)。改完最长的一行是 119 列。

**源处留下什么**:就是上面那 8 行声明和 1 行 `register_spark();`。

**配套改动**:没有。这个成员模板只在 `spark_aggregate_resolver.cpp` 这一个 TU 里实例化，HEAD 上的调用方只有 `aggregate_resolver_others.cpp` 的 3 个 Dispatcher,它们也随 B6 一起搬走，所以别的 TU 不会出现未定义符号。

**验证**:

```bash
cd $WT
git diff 19dcb0cfb24 -- be/src/exprs/agg/factory/aggregate_resolver.hpp
# 期望只有两个 hunk:+    void register_spark();,以及上面那 8 行 + 声明(前面是一行空行)
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change cfdbe59aff5 -- be/src/exprs/agg/factory/aggregate_resolver.hpp be/src/exprs/agg/factory/spark_aggregate_resolver.cpp
```

## 4. B6(a 类，S1):Spark 聚合的注册搬出 `aggregate_resolver_others.cpp`

**源**:`be/src/exprs/agg/factory/aggregate_resolver_others.cpp`。按下面的顺序做:

| 步 | HEAD 行 | 起始锚点 | 结束锚点 | 内容 | 源处留下 |
|---|---|---|---|---|---|
| 1 | 217 行之后 | 217:`    add_general_mapping_notnull("dict_merge", false, AggregateFactory::MakeDictMergeAggregateFunction());` | 218:`}` | 插入点 | 在 217 和 218 之间插一行 `    register_spark();` |
| 2 | 184-214 | 184 行空行(上一行 183 是 `                                       AggregateFactory::MakeArrayAggAggregateFunctionV2<ArrayAggWindowStateV2>());`) | 214:`    }`(`SparkIntegerSumDispatcher` 循环结束;下一行 215 是 `    add_general_mapping_notnull("group_concat2", ...`) | collect_list/collect_set 的 4 条注册;avg/sum 的两个循环 | 整段删除 |
| 3 | 114-121 | 114:`    // Spark percentile_approx: an exact Greenwald-Khanna (QuantileSummaries) port. The result type is the` | 121 行空行(上一行 120 是 `    }`;下一行 122 是 `    // percentile_approx(expr, ARRAY<DOUBLE>) -> ARRAY<DOUBLE>`) | spark_percentile_approx 的循环 | 整段删除 |
| 4 | 37-94 | 37:`struct SparkPercentileApproxDispatcher {` | 94 行空行(上一行 93 是 `};`;下一行 95 是 `struct LowCardPercentileDispatcher {`) | 4 个 Dispatcher:`SparkPercentileApproxDispatcher`、`SparkAvgDispatcher`、`SparkSumDispatcher`、`SparkIntegerSumDispatcher` | 整段删除 |

做完以后，这个文件相对基线只多 `register_spark();` 这一行,include 不变。

**目标**:新文件 `be/src/exprs/agg/factory/spark_aggregate_resolver.cpp`,要进 CMake,见 B2b。骨架如下(由 §8 生成，共 146 行):

```cpp
// (Apache 2.0 头,13 行)

// The Spark dialect aggregate registrations (phase 2 batch 5a, B5 and B6), moved out of
// aggregate_resolver_others.cpp and aggregate_resolver.hpp. AggregateFuncResolver::register_others() calls
// register_spark() last; every key registered here is a spark_* name, so the order does not change any lookup.

#include <string>

#include "exprs/agg/factory/aggregate_factory.hpp"
#include "exprs/agg/factory/aggregate_resolver.hpp"
#include "exprs/agg/factory/spark_aggregate_factory.hpp"
#include "types/logical_type.h"
#include "types/logical_type_infra.h"

namespace starrocks {

<B5 的类外定义,见第 3 节>

<HEAD 37-93 逐字,"AggregateFactory::MakeSpark" 改成 "SparkAggregateFactory::MakeSpark">

void AggregateFuncResolver::register_spark() {
<HEAD 114-120 逐字>

<HEAD 185-214 逐字,"AggregateFactory::MakeSpark" 改成 "SparkAggregateFactory::MakeSpark">
}

} // namespace starrocks
```

机械替换:R-B6-1 就是 R-B4-1,出现在 HEAD 的 49、53、67、78、90、193、196、199、202 行。percentile 的那两条注册仍然调用原生的 `add_aggregate_mapping_variadic`,这一点不改。

注册顺序：原来的 `register_others()` 在两个地方分别注册 Spark 项，现在挪到末尾一次注册完。`_infos_mapping` 和 `_general_mapping` 的键都以 `spark_` 开头，和别的键不冲突，`emplace` 的结果不受顺序影响。`track_function` 只用于释放内存。这和施工说明 B6 的判断相同。

**已知瑕疵，原样搬，不改**:114-116 行的注释里写着 "the native DOUBLE + t-digest path above"。搬走以后，"above" 指的位置不再在同一文件里。纯搬家不改文字，登记为 phase2-later(§10 第 4 条)。

**验证**:

```bash
cd $WT
git diff 19dcb0cfb24 -- be/src/exprs/agg/factory/aggregate_resolver_others.cpp   # 期望只有 1 行:+    register_spark();
diff <(git show cfdbe59aff5:be/src/exprs/agg/factory/aggregate_resolver_others.cpp | sed -n '37,93p;114,120p;185,214p' | sed 's/AggregateFactory::MakeSpark/SparkAggregateFactory::MakeSpark/' | grep -v '^$') \
     <(sed -n '/^struct SparkPercentileApproxDispatcher {/,/^} \/\/ namespace starrocks/p' be/src/exprs/agg/factory/spark_aggregate_resolver.cpp | grep -v '^$' | grep -v '^void AggregateFuncResolver::register_spark() {$' | sed '$d' | sed '$d') && echo B6-OK
diff <(git show cfdbe59aff5:be/src/exprs/agg/factory/aggregate_resolver.hpp | sed -n 202,212p | sed 's/^    //; s/AggregateFactory::MakeSpark/SparkAggregateFactory::MakeSpark/') \
     <(sed -n '/^void AggregateFuncResolver::add_aggregate_mapping_spark_variadic/,/^}$/p' be/src/exprs/agg/factory/spark_aggregate_resolver.cpp | sed '1,2d;$d') && echo B5-OK
git grep -n 'Spark' -- be/src/exprs/agg/factory/aggregate_resolver_others.cpp   # 期望：空
```

## 5. B2b(c 类，S1):CMake 登记全部新的 BE 源文件

**源/目标**:`be/src/exprs/CMakeLists.txt`(`set(EXPR_FILES` 列表)。

本批新建的 BE 文件及是否要登记:

| 新文件 | 谁建 | 进 CMake | 哪个提交 |
|---|---|---|---|
| `agg/factory/spark_aggregate_resolver.cpp` | S1(B6) | 是 | 提交 1 |
| `spark_native_math_functions.cpp` | S2(B14,S2 唯一新建的 BE 文件，协调者 2026-11-15 确认) | 是,紧接 HEAD 第 95 行 `spark_math_functions.cpp` 之后 | 提交 1 |
| `spark_dialect_hooks.cpp` | 审计代理(WP2,B12b) | 是 | **提交 2** |
| `spark_lazy_eval.cpp` | 审计代理(WP2,B8-B10) | 是 | **提交 2** |
| `spark_array_access.cpp` | 审计代理(WP2,B7c) | 是 | **提交 2** |
| `agg/factory/spark_aggregate_factory.hpp`、`agg/spark_collect_set.h`、`spark_array_access.h`、`spark_dialect_hooks.h` | — | 否(头文件) | — |
| B17、B18b 的目标 `spark_string_functions.cpp` | S2 | 已登记(HEAD 97 行) | — |

> 登记时机:CMake 遇到不存在的源文件会在配置阶段报 `Cannot find source file`。所以提交 1 只登记前两行;另外三行在 WP2 的 .cpp 落地后，随提交 2 一起登记。如果 S2 最后用的文件名不是 `spark_native_math_functions.cpp`,就按 S2 清单里的名字登记。

按下面的顺序做:

1. HEAD 94-97 行(锚点从 `  spark_date_functions.cpp` 到 `  spark_string_functions.cpp`)换成下面的列表，按字母序;提交 1 先不写带 `[提交 2]` 标记的行:

```cmake
  spark_array_access.cpp                [提交 2]
  spark_date_functions.cpp
  spark_dialect_hooks.cpp               [提交 2]
  spark_lazy_eval.cpp                   [提交 2]
  spark_math_functions.cpp
  spark_native_math_functions.cpp
  spark_number_format_functions.cpp
  spark_string_functions.cpp
```

(方括号只是本清单里的标记，不写进文件;每行都是两格缩进加文件名。)

2. HEAD 34 行 `  agg/factory/aggregate_resolver_window.cpp` 之后插一行:
   `  agg/factory/spark_aggregate_resolver.cpp`

**CMake 的最终行**(两个提交都完成之后，`EXPR_FILES` 里所有 Spark 相关的行):

```cmake
  agg/factory/spark_aggregate_resolver.cpp        # 第 35 行
  ...
  spark_array_access.cpp                          # 第 95-102 行
  spark_date_functions.cpp
  spark_dialect_hooks.cpp
  spark_lazy_eval.cpp
  spark_math_functions.cpp
  spark_native_math_functions.cpp
  spark_number_format_functions.cpp
  spark_string_functions.cpp
```

**验证**:

```bash
cd $WT
git diff -U0 cfdbe59aff5 -- be/src/exprs/CMakeLists.txt      # 提交 1 之后：只有 2 行 +;提交 2 之后：再多 3 行 +
for f in $(git diff -U0 cfdbe59aff5 -- be/src/exprs/CMakeLists.txt | sed -n 's/^+  \(.*\.cpp\)$/\1/p'); do test -f be/src/exprs/$f || echo "MISSING $f"; done
```

## 6. G2b(a 类，S1):`functions.py` 的 Spark 段搬进 `spark_functions.py`

**源**:`gensrc/script/functions.py`

- 搬走 HEAD 1543-1851 行(309 行，共 **147** 条函数;施工说明写的是 156 条，以实数为准)。
- 1542 行(空行)删除。
- 起始锚点(1543):`    # Spark dialect alignment (B plan, see handbook/plans/active/2026-11-09-spark-function-alignment-execution.md).`
- 结束锚点(1851):`     'SparkMathFunctions::cast_decimal<TYPE_DOUBLE>'],`
- 1852 行 `]` 保留。
- 1541 行(glbk 段的最后一行 `     'GlbkFunctions::gl_date_delta_prepare', 'GlbkFunctions::gl_date_delta_close'],`)保留，属于 G2a(d 类)。

**目标**:新文件 `gensrc/script/spark_functions.py`,333 行，文件模式 100644,和 `functions.py` 相同。版式如下:

| 行 | 内容 |
|---|---|
| 1-17 | `functions.py` 的 1-17 行逐字(shebang、encoding、license) |
| 18 | 空行 |
| 19-21 | `# The Spark dialect builtins (phase 2 batch 5a, G2b), moved out of functions.py, which appends this list` / `# to its vectorized_functions. The format and the fn_id rule are the ones of functions.py; the fn_ids are in the` / `# 400000-409999 block reserved for the Spark/Hive compatibility project.` |
| 22 | 空行 |
| 23 | `vectorized_functions = [` |
| 24-332 | HEAD `functions.py` 1543-1851 逐字 |
| 333 | `]` |

**源处留下什么**:`functions.py` 的末尾(从 1541 行之后起)变成下面 5 行:

```python
]

import spark_functions

vectorized_functions += spark_functions.vectorized_functions
```

`gen_functions.py`(`import functions`)是用脚本路径运行的，`sys.path[0]` 就是 `gensrc/script`,所以 `import spark_functions` 能找到。Makefile、`fe/fe-core/pom.xml:1272` 和 `build.gradle.kts:446` 三处调用都是这种方式。`*.pyc` 已被 `.gitignore:2` 忽略。

**配套改动**:G1b(Makefile 的依赖)。`.github/workflows/ci-pipeline.yml:1067` 的路径过滤只列了 `functions.py`。那是上游 CI 文件，本批不改，只在这里登记。

**验证**(在暂存目录里已用这套命令试过:`len` 都是 1120,生成的 29 个文件逐字节相同):

```bash
cd $WT
T=$(mktemp -d)
git archive cfdbe59aff5 gensrc/script | tar -x -C $T            # 改动前的副本
python3 $T/gensrc/script/gen_functions.py --cpp $T/before/cpp --java $T/before/java
python3 gensrc/script/gen_functions.py   --cpp $T/after/cpp  --java $T/after/java
diff -r $T/before $T/after && echo G2b-GEN-SAME                 # 期望 G2b-GEN-SAME(gen_cpp/opcode/*.inc、builtin_functions.cpp、VectorizedBuiltinFunctions.java)
diff <(git show cfdbe59aff5:gensrc/script/functions.py | sed -n 1543,1851p) <(sed -n 24,332p gensrc/script/spark_functions.py) && echo G2b-MOVE-OK
git diff 19dcb0cfb24 -- gensrc/script/functions.py | grep '^[+-]' | grep -v '^+++\|^---' | grep -vi glbk | head
# 期望只剩 glbk 段(G2a)和末尾的 import / += 两行
find gensrc/script -name __pycache__ -prune -exec rm -rf {} +   # 清掉试跑留下的缓存(已被 .gitignore 忽略，可选)
```

## 7. G1b(c 类，S1):Makefile 依赖加上 `spark_functions.py`

**源/目标**:`gensrc/script/Makefile` 第 55 行。

- 原文(行末有一个空格):`${GEN_FUNCTIONS_OUTPUT}: functions.py gen_functions.py `
- 改成(行末空格保留):`${GEN_FUNCTIONS_OUTPUT}: functions.py spark_functions.py gen_functions.py `
- 51-53 行的 3 个 Spark `.inc` 不改。顺带说明:`SparkMathFunctions.inc` 在 HEAD 上就不在输出列表里(`gen_functions.py` 有这个模块)。因为是一次调用生成全部文件，这不影响结果。本批不改，只在这里登记。

**验证**:

```bash
cd $WT
git diff -U0 cfdbe59aff5 -- gensrc/script/Makefile      # 期望 1 行 -、1 行 +
sed -n 55p gensrc/script/Makefile | cat -A               # 期望 ...gen_functions.py $
```

## 8. 新文件生成脚本(实施者照抄执行，只写新文件)

```bash
cd $WT
H=cfdbe59aff5
X=$(mktemp -d)
git show $H:be/src/exprs/agg/array_agg.h > $X/array_agg.h
git show $H:be/src/exprs/agg/factory/aggregate_factory.hpp > $X/factory.hpp
git show $H:be/src/exprs/agg/factory/aggregate_resolver.hpp > $X/resolver.hpp
git show $H:be/src/exprs/agg/factory/aggregate_resolver_others.cpp > $X/others.cpp
git show $H:gensrc/script/functions.py > $X/functions.py
LIC() { sed -n 1,13p $X/factory.hpp; }

# --- B3c: be/src/exprs/agg/spark_collect_set.h
{ LIC; cat <<'EOF'

#pragma once

// Spark collect_set over FLOAT/DOUBLE (phase 2 batch 5a, B3c): the dedup mode and the two column helpers that
// ArrayAggAggregateFunctionV2 calls for spark_collect_set. Moved out of agg/array_agg.h; the scalar kernels stay
// in exprs/spark_dialect_kernels.h, which keeps no StarRocks dependency (drafts-p1/be/harness compiles it alone).

#include <cstddef>
#include <cstdint>

#include "column/column.h"
#include "column/column_helper.h"
#include "column/vectorized_fwd.h"
#include "exprs/function_context.h"
#include "exprs/spark_dialect_kernels.h"
#include "gutil/casts.h"
#include "types/logical_type.h"
#include "util/phmap/phmap.h"

namespace starrocks::spark_kernels {

EOF
sed -n 684,690p $X/array_agg.h | sed 's/^    //'
echo
echo 'template <bool IsSet>'
sed -n 692,708p $X/array_agg.h | sed 's/^    //; s/^static FloatingSetMode floating_set_mode/FloatingSetMode floating_set_mode/'
echo
sed -n 710,738p $X/array_agg.h | sed 's/^    //; s/^static void /inline void /'
echo
echo '} // namespace starrocks::spark_kernels'; } > be/src/exprs/agg/spark_collect_set.h

# --- B4: be/src/exprs/agg/factory/spark_aggregate_factory.hpp
{ LIC; cat <<'EOF'

#pragma once

#include <utility>

#include "exprs/agg/aggregate.h"
#include "exprs/agg/array_agg.h"
#include "exprs/agg/nullable_aggregate.h"
#include "exprs/agg/spark_avg.h"
#include "exprs/agg/spark_integer_sum.h"
#include "exprs/agg/spark_nullable_aggregate.h"
#include "exprs/agg/spark_percentile_approx.h"
#include "exprs/agg/spark_sum.h"
#include "types/logical_type.h"

namespace starrocks {

// The Spark dialect aggregate factories (phase 2 batch 5a, B4), moved out of AggregateFactory
// (agg/factory/aggregate_factory.hpp). The only user is agg/factory/spark_aggregate_resolver.cpp.
struct SparkAggregateFactory {
EOF
sed -n 128,157p $X/factory.hpp
echo
sed -n 190,193p $X/factory.hpp
echo '};'
echo
sed -n 402,408p $X/factory.hpp | sed 's/AggregateFactory::MakeSpark/SparkAggregateFactory::MakeSpark/'
echo
echo '} // namespace starrocks'; } > be/src/exprs/agg/factory/spark_aggregate_factory.hpp

# --- B5 + B6: be/src/exprs/agg/factory/spark_aggregate_resolver.cpp
{ LIC; cat <<'EOF'

// The Spark dialect aggregate registrations (phase 2 batch 5a, B5 and B6), moved out of
// aggregate_resolver_others.cpp and aggregate_resolver.hpp. AggregateFuncResolver::register_others() calls
// register_spark() last; every key registered here is a spark_* name, so the order does not change any lookup.

#include <string>

#include "exprs/agg/factory/aggregate_factory.hpp"
#include "exprs/agg/factory/aggregate_resolver.hpp"
#include "exprs/agg/factory/spark_aggregate_factory.hpp"
#include "types/logical_type.h"
#include "types/logical_type_infra.h"

namespace starrocks {

// Declared in aggregate_resolver.hpp. Defined here because this translation unit is its only user.
template <LogicalType ArgType, LogicalType RetType, class StateType, typename SpecificAggFunctionPtr,
          IsAggNullPred<StateType> AggNullPred>
void AggregateFuncResolver::add_aggregate_mapping_spark_variadic(const std::string& name, bool is_window,
                                                                 SpecificAggFunctionPtr fun, AggNullPred null_pred) {
EOF
sed -n 202,212p $X/resolver.hpp | sed 's/^    //; s/AggregateFactory::MakeSpark/SparkAggregateFactory::MakeSpark/'
echo '}'
echo
sed -n 37,93p $X/others.cpp | sed 's/AggregateFactory::MakeSpark/SparkAggregateFactory::MakeSpark/'
echo
echo 'void AggregateFuncResolver::register_spark() {'
sed -n 114,120p $X/others.cpp
echo
sed -n 185,214p $X/others.cpp | sed 's/AggregateFactory::MakeSpark/SparkAggregateFactory::MakeSpark/'
echo '}'
echo
echo '} // namespace starrocks'; } > be/src/exprs/agg/factory/spark_aggregate_resolver.cpp

# --- G2b: gensrc/script/spark_functions.py 与 functions.py 的新末尾
{ sed -n 1,17p $X/functions.py; echo
  echo '# The Spark dialect builtins (phase 2 batch 5a, G2b), moved out of functions.py, which appends this list'
  echo '# to its vectorized_functions. The format and the fn_id rule are the ones of functions.py; the fn_ids are in the'
  echo '# 400000-409999 block reserved for the Spark/Hive compatibility project.'
  echo; echo 'vectorized_functions = ['; sed -n 1543,1851p $X/functions.py; echo ']'; } > gensrc/script/spark_functions.py
{ sed -n 1,1541p $X/functions.py; echo ']'; echo; echo 'import spark_functions'; echo
  echo 'vectorized_functions += spark_functions.vectorized_functions'; } > gensrc/script/functions.py

wc -l be/src/exprs/agg/spark_collect_set.h be/src/exprs/agg/factory/spark_aggregate_factory.hpp \
      be/src/exprs/agg/factory/spark_aggregate_resolver.cpp gensrc/script/spark_functions.py
# 期望 92 / 79 / 146 / 333
clang-format -i be/src/exprs/agg/spark_collect_set.h be/src/exprs/agg/factory/spark_aggregate_factory.hpp \
                be/src/exprs/agg/factory/spark_aggregate_resolver.cpp
git diff --stat   # clang-format 不应改动上面三个新文件以外的任何东西
```

`functions.py` 用整文件重写，结果就是"删掉 1542-1851 行，再追加 4 行"。生成新文件以后，按 §1–§7 改原生文件里的其余部分(`array_agg.h`、`aggregate_factory.hpp`、`aggregate_resolver.hpp`、`aggregate_resolver_others.cpp`、`CMakeLists.txt`、`Makefile`)。

## 9. 本流水线改动的全部文件

| 文件 | 动作 | 项 |
|---|---|---|
| `be/src/exprs/agg/array_agg.h` | 改 | B3c |
| `be/src/exprs/agg/spark_collect_set.h` | 新建 | B3c |
| `be/src/exprs/agg/factory/aggregate_factory.hpp` | 改(回到基线) | B4 |
| `be/src/exprs/agg/factory/spark_aggregate_factory.hpp` | 新建 | B4 |
| `be/src/exprs/agg/factory/aggregate_resolver.hpp` | 改 | B5 |
| `be/src/exprs/agg/factory/aggregate_resolver_others.cpp` | 改 | B6 |
| `be/src/exprs/agg/factory/spark_aggregate_resolver.cpp` | 新建 | B5、B6 |
| `be/src/exprs/CMakeLists.txt` | 改 | B2b(提交 1:2 行;提交 2:3 行) |
| `gensrc/script/functions.py` | 改 | G2b |
| `gensrc/script/spark_functions.py` | 新建 | G2b |
| `gensrc/script/Makefile` | 改 | G1b |

和其他流水线没有共用文件。只有 `CMakeLists.txt` 会登记 S2、WP2 的文件名;`array_agg.h` 在 WP1 之后还要由审计代理改 B3b,行号见 §1 末尾。

整体检查:

```bash
cd $WT
git diff cfdbe59aff5 -- be/test fe/fe-core/src/test           # 期望：空(门禁 1)
git diff --color-moved=zebra --color-moved-ws=allow-indentation-change cfdbe59aff5 -- \
  be/src/exprs/agg gensrc/script be/src/exprs/CMakeLists.txt
# 未着"移动"色的 +/- 只能是:include 行、register_spark 两行、B5 声明的 ; 和注释一行、
# array_agg.h 三处调用点的前缀、R-B3c-2/3、R-B5-1 的签名行、R-B4-1 改名行、CMake/Makefile 行、新文件的头部和命名空间行
```

## 10. 本流水线做完后单独编译(只写命令，不执行)

BE 改了 `functions.py`,所以生成物要先重新生成。命令在 UT 构建容器里执行，和 `progress-b3.md` 的做法相同:复用 `ut_build_Release`,Unix Makefiles。

```bash
cd $WT
make -C gensrc/script PYTHON=python3 gen_functions                    # 重新生成 gen_cpp/opcode/*.inc(G2b 后内容不变)
cmake --build be/ut_build_Release --target Exprs -j16                 # 新增的源文件会触发 cmake 重新配置;先只编 Exprs 库
cmake --build be/ut_build_Release --target starrocks_test -j16
be/ut_build_Release/test/starrocks_test --gtest_filter='Spark*:*Spark*:AggregateTest*:*ArrayAgg*:*CollectSet*:*CollectList*'
# 部署制品(WP5 才用):cmake --build be/build_Release --target starrocks_be -j16
```

G2b 也会影响 FE 的生成文件 `VectorizedBuiltinFunctions.java`(内容不变)。FE 单独编译用:

```bash
cd $WT/fe && mvn -o -pl fe-core compile -Dcheckstyle.skip
```

## 11. 需要需求负责人决定或对齐的事

1. **B3c 的去向和施工说明不同**:本清单放进新文件 `be/src/exprs/agg/spark_collect_set.h`(命名空间 `starrocks::spark_kernels`),不放进 `spark_dialect_kernels.h`。原因是后者故意不依赖 StarRocks,harness 要用普通 g++ 编译它。请确认，或者另定文件名。
2. **CMake 分两次登记**:WP2 的三个 .cpp(`spark_dialect_hooks.cpp`、`spark_lazy_eval.cpp`、`spark_array_access.cpp`)只能随提交 2 登记，否则提交 1 的 cmake 会失败。S2 的新文件名按 `spark_native_math_functions.cpp` 登记，名字变了请告诉 S1。
3. **B3b 的行号会漂移**:WP1 之后，B3b 位于 `array_agg.h` 的 657-665 行(HEAD 上是 656-664),请转告审计代理。
4. 登记为 phase2-later(纯搬家，不改文字):`spark_aggregate_resolver.cpp` 里 percentile 注释的 "path above" 已经指不到同一文件;`ci-pipeline.yml` 的路径过滤不含 `spark_functions.py`;Makefile 的输出列表本来就缺 `SparkMathFunctions.inc`。
5. 施工说明 G2b 写的"156 条"实数是 147 条，以 147 为准。
6. 待与契约核对的钩子名：无。S1 不调用钩子，`register_spark()` 和 `audit-b5a-hooks.md` §1.2 B5 行一致。
