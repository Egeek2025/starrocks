# Spark 对齐整改 r2:BE 实现草稿(只读起草,未构建、未改仓库)

- 对照:`handbook/plans/active/2026-11-11-spark-alignment-code-review-r2.md`(含 N-I8 第 5–7 条更新版),worktree `sr-worktrees/port41` @ `37dc17ce0cf`
- 起草目录:`/tmp/claude-1026/-home-app-workspaces-onedata-platform/6cae51dc-9fd1-4a7d-b713-b04c174d76e5/scratchpad/drafts/`
  - `be/java_double_to_string.h`、`be/java_double_to_string.cpp`、`be/java_double_to_string_test.cpp`:N-I8/N-S6 的完整文件,可直接拷到 `be/src/util/`、`be/test/util/`
  - `be/harness/`:独立对拍工具(g++ 单独编译草稿文件,不碰仓库构建);`be/sp1.sql`/`sp1.out`、`sp2.sql`/`sp2.out`:Spark 3.5.2 实测原文;`be/bd.jsh`:jshell 脚本
- fn_id:`gensrc/script/functions.py` 当前最大 **400053**(`spark_string_to_smallint_ansi`,全仓 grep `4000[5-9][0-9]` 无其它占用)。本稿分配 **400054–400076**,见文末总表。

## 0. 跨条目约定(实现者先读)

1. **模块分派陷阱**:`gen_functions.py` 按子串把符号分到 `.inc` 模块,`"MathFunctions"` 排第一,任何含 `MathFunctions` 子串的类名(如 `SparkMathFunctions`)都会被塞进 `MathFunctions.inc`。所以本稿**不新建** `spark_math_functions.cpp`,pmod 与 decimal→int 放进 `MathFunctions`(与已有 `spark_ceil`、`spark_sqrt` 一致);bool/double/float→string 放 `SparkStringFunctions`;upper/lower 放 `StringFunctions`;日期放 `SparkDateFunctions`。不需要改 `gen_functions.py`。
2. **红灯的写法**:测试先红必须是"值不对",不能是编译失败。每条先加声明、注册与一个"返回 SR 现状"的桩(例如 `spark_pmod` 桩直接调原生 `mod`、`java_double_to_chars` 桩用 `fmt::format("{}")`),跑出断言失败,再换成本稿实现。
3. DECIMAL 函数的类型契约(交给 FE 起草者):两个参数与返回值**同一 DECIMAL 族**(DECIMAL32/64/128),各自的 precision/scale 可以不同;BE 从参数列读 scale、从 `get_return_type()` 读结果 precision/scale。FE 选族 = max(左 p, 右 p, 结果 p) 对应的族,用 `createDecimalV3Type(族, p, s)` 而不是 `createDecimalV3NarrowestType`。decimal→int 只注册 DECIMAL128 输入(同 `spark_ceil` 先例,FE 无损扩成 DECIMAL128(p,s))。
4. 所有期望值来源见文末"实测清单"。

---

### N-B1 BE 实现草稿(`spark_pmod`)

**修改位置**

- `be/src/exprs/math_functions.h`:`DEFINE_VECTORIZED_FN(spark_hypot);`(约 275 行)之后加声明。
- `be/src/exprs/math_functions.cpp`:
  - 头部 include 补 `column/column_builder.h`、`column/column_viewer.h`(现在没有);
  - `DEFINE_MATH_BINARY_FN_WITH_IMPL(spark_hypot, ...)`(592 行)之后插入实现与显式实例化。
- `gensrc/script/functions.py`:400053 那行之后。
- 测试:新文件 `be/test/exprs/spark_math_functions_test.cpp`;`be/test/CMakeLists.txt` 第 226 行 `./exprs/spark_date_functions_test.cpp` 之后加一行。

**代码**

`math_functions.h`(`spark_hypot` 声明之后):

```cpp
    /**
     * Spark dialect pmod(a, b), Pmod.nullSafeEval in Spark 3.5.2: r = a % b, then (r + b) % b when r < 0.
     * NULL when an argument is NULL or b == 0 (ansi=false). Integers follow Java arithmetic: byte/short are
     * promoted to int, MIN % -1 is 0 and r + b wraps for int/long; FLOAT/DOUBLE use fmod in the argument
     * precision; DECIMAL is exact (int256 at the wider argument scale) and NULL when the result does not fit
     * the return type. Both arguments and the result have the LogicalType `Type`; a DECIMAL argument keeps
     * its own scale (read from the column) and the result takes the return type's precision/scale.
     * @param columns: [Type, Type]
     * @return: Type
     */
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_pmod);
```

`math_functions.cpp`(592 行之后):

```cpp
// ====== Spark dialect pmod (handbook N-B1) ======
// The FE used to expand pmod into MOD/ADD/IF over copies of the arguments, which evaluated a
// non-deterministic argument (rand(), uuid()) several times. One backend call evaluates each argument once.
namespace {

// Java's `%` for int/long: MIN % -1 is 0, while the C++ operation traps.
template <typename T>
T spark_java_remainder(T a, T n) {
    if (n == -1) {
        return 0;
    }
    return a % n;
}

template <LogicalType Type>
bool spark_pmod_value(RunTimeCppType<Type> a, RunTimeCppType<Type> n, RunTimeCppType<Type>* result) {
    using T = RunTimeCppType<Type>;
    if constexpr (Type == TYPE_TINYINT || Type == TYPE_SMALLINT) {
        // Java promotes byte/short to int: r + n cannot wrap, the result is narrowed with toByte/toShort.
        const int32_t a32 = a;
        const int32_t n32 = n;
        if (n32 == 0) {
            return false;
        }
        const int32_t r = a32 % n32; // INT_MIN is out of reach, so this cannot trap
        *result = static_cast<T>(r < 0 ? (r + n32) % n32 : r);
        return true;
    } else if constexpr (Type == TYPE_INT || Type == TYPE_BIGINT) {
        if (n == 0) {
            return false;
        }
        const T r = spark_java_remainder<T>(a, n);
        if (r < 0) {
            // r + n wraps like Java int/long arithmetic: pmod(-2147483647, -2147483648) is 1 in Spark.
            using U = std::make_unsigned_t<T>;
            const T sum = static_cast<T>(static_cast<U>(r) + static_cast<U>(n));
            *result = spark_java_remainder<T>(sum, n);
        } else {
            *result = r;
        }
        return true;
    } else if constexpr (Type == TYPE_FLOAT || Type == TYPE_DOUBLE) {
        // Java's % on float/double is fmod; -0.0 == 0 is also a zero divisor.
        if (n == 0) {
            return false;
        }
        const T r = std::fmod(a, n);
        if (r < 0) {
            const T sum = r + n; // rounded in the argument precision, e.g. -1e-10f + 1f == 1f
            *result = std::fmod(sum, n);
        } else {
            *result = r; // keeps NaN and -0.0
        }
        return true;
    } else {
        static_assert(lt_is_decimal<Type>, "spark_pmod: unsupported type");
        return false;
    }
}

// Exact DECIMAL pmod. Both values are aligned to the wider scale in int256 (at most 38 + 38 digits), so the
// remainder and r + n are exact like Spark's BigDecimal arithmetic. The result is then rescaled to the return
// scale with HALF_UP (Decimal.toPrecision; Spark's Remainder result scale is the wider argument scale, so the
// rescale is a no-op for every type the FE produces) and NULL when it needs more than the return precision.
bool spark_pmod_decimal(int256_t a, int a_scale, int256_t n, int n_scale, int result_precision, int result_scale,
                        int256_t* result) {
    if (n == int256_t(0)) {
        return false;
    }
    const int scale = std::max(a_scale, n_scale);
    a = a * get_scale_factor<int256_t>(scale - a_scale);
    n = n * get_scale_factor<int256_t>(scale - n_scale);
    int256_t r = a % n; // truncated, the sign of a, like BigDecimal.remainder
    if (r < int256_t(0)) {
        r = (r + n) % n;
    }
    if (result_scale > scale) {
        const int shift = result_scale - scale;
        if (shift >= result_precision) {
            if (r != int256_t(0)) {
                return false;
            }
        } else {
            const int256_t bound = get_scale_factor<int256_t>(result_precision - shift);
            if (r >= bound || r <= -bound) {
                return false;
            }
            r = r * get_scale_factor<int256_t>(shift);
        }
    } else if (result_scale < scale) {
        const int256_t divisor = get_scale_factor<int256_t>(scale - result_scale);
        int256_t quotient = r / divisor;
        const int256_t twice_remainder = (r % divisor) * int256_t(2);
        if (twice_remainder >= divisor) {
            quotient = quotient + int256_t(1);
        } else if (twice_remainder <= -divisor) {
            quotient = quotient - int256_t(1);
        }
        r = quotient;
    }
    const int256_t limit = get_scale_factor<int256_t>(result_precision);
    if (r >= limit || r <= -limit) {
        return false;
    }
    *result = r;
    return true;
}

template <LogicalType Type>
int spark_pmod_column_scale(const ColumnPtr& column) {
    const Column* data = column.get();
    if (data->is_constant()) {
        data = down_cast<const ConstColumn*>(data)->data_column().get();
    }
    if (data->is_nullable()) {
        data = down_cast<const NullableColumn*>(data)->data_column().get();
    }
    return down_cast<const RunTimeColumnType<Type>*>(data)->scale();
}

} // namespace

template <LogicalType Type>
StatusOr<ColumnPtr> MathFunctions::spark_pmod(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 2);
    using CppType = RunTimeCppType<Type>;
    if (columns[0]->only_null() || columns[1]->only_null()) {
        return ColumnHelper::create_const_null_column(columns[0]->size());
    }
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);
    ColumnViewer<Type> left(columns[0]);
    ColumnViewer<Type> right(columns[1]);
    if constexpr (lt_is_decimal<Type>) {
        const auto& return_type = context->get_return_type();
        const int left_scale = spark_pmod_column_scale<Type>(columns[0]);
        const int right_scale = spark_pmod_column_scale<Type>(columns[1]);
        ColumnBuilder<Type> builder(num_rows, return_type.precision, return_type.scale);
        for (size_t row = 0; row < num_rows; ++row) {
            if (left.is_null(row) || right.is_null(row)) {
                builder.append_null();
                continue;
            }
            int256_t value;
            if (!spark_pmod_decimal(int256_t(static_cast<int128_t>(left.value(row))), left_scale,
                                    int256_t(static_cast<int128_t>(right.value(row))), right_scale,
                                    return_type.precision, return_type.scale, &value)) {
                builder.append_null();
                continue;
            }
            // |value| < 10^precision of the return family, so the narrowing is exact
            builder.append(static_cast<CppType>(static_cast<int128_t>(value)));
        }
        return builder.build(all_const);
    } else {
        ColumnBuilder<Type> builder(num_rows);
        for (size_t row = 0; row < num_rows; ++row) {
            if (left.is_null(row) || right.is_null(row)) {
                builder.append_null();
                continue;
            }
            CppType value;
            if (!spark_pmod_value<Type>(left.value(row), right.value(row), &value)) {
                builder.append_null();
                continue;
            }
            builder.append(value);
        }
        return builder.build(all_const);
    }
}

template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_BIGINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DOUBLE>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DECIMAL32>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DECIMAL64>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_pmod<TYPE_DECIMAL128>(FunctionContext*, const Columns&);
```

说明:`int256_t` 的 `%`/`/` 是截断语义(`be/src/types/int256.cpp:706-721`),与 `BigDecimal.remainder` 同号;`exp10_int256` 覆盖 0..76(`util/decimal_types.h:100`);`int256_t` 有 `explicit operator int128_t()`(`types/int256.h:178`)。`a` 对齐后最大 10^76 < 2^255,`r + n` 最大 2·10^76 仍在范围内。

**注册**(`functions.py`,400053 之后;同族约定见 §0.3)

```python
    # pmod in the Spark dialect (handbook N-B1): one backend call, each argument evaluated once. The two
    # arguments and the result are the same type; a DECIMAL call uses one DECIMAL family for all three, the
    # precision/scale of each argument and of the result can differ.
    [400054, 'spark_pmod', True, False, 'TINYINT', ['TINYINT', 'TINYINT'], 'MathFunctions::spark_pmod<TYPE_TINYINT>'],
    [400055, 'spark_pmod', True, False, 'SMALLINT', ['SMALLINT', 'SMALLINT'], 'MathFunctions::spark_pmod<TYPE_SMALLINT>'],
    [400056, 'spark_pmod', True, False, 'INT', ['INT', 'INT'], 'MathFunctions::spark_pmod<TYPE_INT>'],
    [400057, 'spark_pmod', True, False, 'BIGINT', ['BIGINT', 'BIGINT'], 'MathFunctions::spark_pmod<TYPE_BIGINT>'],
    [400058, 'spark_pmod', True, False, 'FLOAT', ['FLOAT', 'FLOAT'], 'MathFunctions::spark_pmod<TYPE_FLOAT>'],
    [400059, 'spark_pmod', True, False, 'DOUBLE', ['DOUBLE', 'DOUBLE'], 'MathFunctions::spark_pmod<TYPE_DOUBLE>'],
    [400060, 'spark_pmod', True, False, 'DECIMAL32', ['DECIMAL32', 'DECIMAL32'],
     'MathFunctions::spark_pmod<TYPE_DECIMAL32>'],
    [400061, 'spark_pmod', True, False, 'DECIMAL64', ['DECIMAL64', 'DECIMAL64'],
     'MathFunctions::spark_pmod<TYPE_DECIMAL64>'],
    [400062, 'spark_pmod', True, False, 'DECIMAL128', ['DECIMAL128', 'DECIMAL128'],
     'MathFunctions::spark_pmod<TYPE_DECIMAL128>'],
```

**单测** `be/test/exprs/spark_math_functions_test.cpp`(新文件,N-S4 的用例也放这里,见 N-S4 节)

```cpp
// Copyright 2021-present StarRocks, Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     https://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

#include <gtest/gtest.h>

#include <cmath>
#include <cstdint>
#include <limits>
#include <memory>
#include <optional>
#include <string>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "exprs/function_context.h"
#include "exprs/math_functions.h"
#include "runtime/decimalv3.h"
#include "runtime/types.h"

namespace starrocks {

namespace {

using SparkFn = StatusOr<ColumnPtr> (*)(FunctionContext*, const Columns&);

FunctionContext::TypeDesc type_of(LogicalType type, int precision = 0, int scale = 0) {
    FunctionContext::TypeDesc desc = TypeDescriptor::from_logical_type(type);
    if (precision > 0) {
        desc.precision = precision;
        desc.scale = scale;
    }
    return desc;
}

template <LogicalType Type>
ColumnPtr column_of(const std::vector<std::optional<RunTimeCppType<Type>>>& values) {
    ColumnBuilder<Type> builder(static_cast<int32_t>(values.size()));
    for (const auto& value : values) {
        if (value.has_value()) {
            builder.append(*value);
        } else {
            builder.append_null();
        }
    }
    return builder.build(false);
}

// A DECIMAL column of the family `Type`; std::nullopt is a NULL row.
template <LogicalType Type>
ColumnPtr decimal_column_of(int precision, int scale, const std::vector<std::optional<std::string>>& values) {
    using CppType = RunTimeCppType<Type>;
    ColumnBuilder<Type> builder(static_cast<int32_t>(values.size()), precision, scale);
    for (const auto& value : values) {
        if (!value.has_value()) {
            builder.append_null();
            continue;
        }
        CppType unscaled{};
        const bool overflow =
                DecimalV3Cast::from_string<CppType>(&unscaled, precision, scale, value->data(), value->size());
        EXPECT_FALSE(overflow) << *value;
        builder.append(unscaled);
    }
    return builder.build(false);
}

ColumnPtr call(SparkFn fn, const FunctionContext::TypeDesc& left_type, const FunctionContext::TypeDesc& right_type,
               const FunctionContext::TypeDesc& result_type, ColumnPtr left, ColumnPtr right) {
    std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
            std::vector<FunctionContext::TypeDesc>{left_type, right_type}, result_type));
    Columns columns{std::move(left), std::move(right)};
    auto result = fn(ctx.get(), columns);
    EXPECT_TRUE(result.ok()) << result.status();
    return result.value();
}

template <typename T>
std::optional<T> row_of(const ColumnPtr& column, size_t row) {
    if (column->is_null(row)) {
        return std::nullopt;
    }
    return column->get(row).get<T>();
}

template <LogicalType Type>
std::optional<std::string> decimal_row(const ColumnPtr& column, size_t row, int precision, int scale) {
    using CppType = RunTimeCppType<Type>;
    if (column->is_null(row)) {
        return std::nullopt;
    }
    return DecimalV3Cast::to_string<CppType>(column->get(row).get<CppType>(), precision, scale);
}

template <LogicalType Type>
void expect_integral_pmod(const std::vector<std::optional<RunTimeCppType<Type>>>& a,
                          const std::vector<std::optional<RunTimeCppType<Type>>>& b,
                          const std::vector<std::optional<RunTimeCppType<Type>>>& expected) {
    using CppType = RunTimeCppType<Type>;
    auto result = call(MathFunctions::spark_pmod<Type>, type_of(Type), type_of(Type), type_of(Type),
                       column_of<Type>(a), column_of<Type>(b));
    ASSERT_EQ(expected.size(), result->size());
    for (size_t row = 0; row < expected.size(); ++row) {
        EXPECT_EQ(expected[row], row_of<CppType>(result, row)) << "row " << row;
    }
}

} // namespace

// Expected values: Spark 3.5.2, spark.sql.ansi.enabled=false (scratchpad drafts/be/sp1.out, sp2.out).
TEST(SparkPmodTest, matchesSpark) {
    constexpr int32_t INT_MIN_VALUE = std::numeric_limits<int32_t>::min();
    expect_integral_pmod<TYPE_INT>({-7, 7, -7, 0, INT_MIN_VALUE, -2147483647, 1, std::nullopt},
                                   {3, -3, -3, -3, -1, INT_MIN_VALUE, 0, 3},
                                   {2, 1, -1, 0, 0, 1, std::nullopt, std::nullopt});

    // (-7.5, 2) = 0.5
    auto doubles = call(MathFunctions::spark_pmod<TYPE_DOUBLE>, type_of(TYPE_DOUBLE), type_of(TYPE_DOUBLE),
                        type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({-7.5}), column_of<TYPE_DOUBLE>({2.0}));
    EXPECT_EQ(std::optional<double>(0.5), row_of<double>(doubles, 0));

    // DECIMAL: pmod(-7.25 DECIMAL(3,2), 2.0 DECIMAL(2,1)) = 0.75 DECIMAL(3,2)
    auto small = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 3, 2),
                      type_of(TYPE_DECIMAL32, 2, 1), type_of(TYPE_DECIMAL32, 3, 2),
                      decimal_column_of<TYPE_DECIMAL32>(3, 2, {"-7.25"}),
                      decimal_column_of<TYPE_DECIMAL32>(2, 1, {"2.0"}));
    EXPECT_EQ(std::optional<std::string>("0.75"), (decimal_row<TYPE_DECIMAL32>(small, 0, 3, 2)));

    // DECIMAL(38,0): pmod(-1, 10^38 - 1) = 10^38 - 2
    auto wide = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 0),
                     type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 0),
                     decimal_column_of<TYPE_DECIMAL128>(38, 0, {"-1"}),
                     decimal_column_of<TYPE_DECIMAL128>(38, 0, {"99999999999999999999999999999999999999"}));
    EXPECT_EQ(std::optional<std::string>("99999999999999999999999999999999999998"),
              (decimal_row<TYPE_DECIMAL128>(wide, 0, 38, 0)));
}

// byte/short are promoted to int in Java, int/long wrap in r + n, and MIN % -1 is 0.
TEST(SparkPmodTest, integralTypesFollowJavaArithmetic) {
    expect_integral_pmod<TYPE_TINYINT>({-7, -128, -100}, {3, -1, -128}, {2, 0, -100});
    expect_integral_pmod<TYPE_SMALLINT>({-7, -100}, {3, -32768}, {2, -100});
    constexpr int64_t LONG_MIN_VALUE = std::numeric_limits<int64_t>::min();
    expect_integral_pmod<TYPE_BIGINT>({7, -9223372036854775807LL, LONG_MIN_VALUE}, {-3, LONG_MIN_VALUE, -1},
                                      {1, 1, 0});
}

// fmod in the argument precision; NaN and -0.0 are kept, a zero divisor (also -0.0) is NULL.
TEST(SparkPmodTest, floatingPointKeepsIeeeResults) {
    const double inf = std::numeric_limits<double>::infinity();
    const double nan = std::numeric_limits<double>::quiet_NaN();
    auto doubles = call(MathFunctions::spark_pmod<TYPE_DOUBLE>, type_of(TYPE_DOUBLE), type_of(TYPE_DOUBLE),
                        type_of(TYPE_DOUBLE), column_of<TYPE_DOUBLE>({-1e-20, nan, 5.0, -5.0, 5.0, -0.0, -inf, 5.0}),
                        column_of<TYPE_DOUBLE>({1.0, 2.0, inf, inf, 0.0, 3.0, 3.0, -0.0}));
    EXPECT_EQ(std::optional<double>(0.0), row_of<double>(doubles, 0));
    EXPECT_TRUE(std::isnan(*row_of<double>(doubles, 1)));
    EXPECT_EQ(std::optional<double>(5.0), row_of<double>(doubles, 2));
    EXPECT_TRUE(std::isnan(*row_of<double>(doubles, 3))); // r + n = Infinity, Infinity % Infinity = NaN
    EXPECT_FALSE(row_of<double>(doubles, 4).has_value());
    EXPECT_TRUE(std::signbit(*row_of<double>(doubles, 5))); // -0.0
    EXPECT_TRUE(std::isnan(*row_of<double>(doubles, 6)));
    EXPECT_FALSE(row_of<double>(doubles, 7).has_value());

    auto floats = call(MathFunctions::spark_pmod<TYPE_FLOAT>, type_of(TYPE_FLOAT), type_of(TYPE_FLOAT),
                       type_of(TYPE_FLOAT), column_of<TYPE_FLOAT>({-7.5f, -1e-10f, -1e-10f}),
                       column_of<TYPE_FLOAT>({2.0f, 1.0f, -1.0f}));
    EXPECT_EQ(std::optional<float>(0.5f), row_of<float>(floats, 0));
    // -1e-10f + 1f rounds to 1f in float, so the result is 0, not 0.9999999999
    EXPECT_EQ(std::optional<float>(0.0f), row_of<float>(floats, 1));
    EXPECT_TRUE(std::signbit(*row_of<float>(floats, 2))); // -0.0
}

TEST(SparkPmodTest, decimalScalesAndOverflow) {
    // DECIMAL(3,2) % DECIMAL(2,1): 1.25 and -1.25
    auto signs = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 3, 2),
                      type_of(TYPE_DECIMAL32, 2, 1), type_of(TYPE_DECIMAL32, 3, 2),
                      decimal_column_of<TYPE_DECIMAL32>(3, 2, {"7.25", "-7.25"}),
                      decimal_column_of<TYPE_DECIMAL32>(2, 1, {"-2.0", "-2.0"}));
    EXPECT_EQ(std::optional<std::string>("1.25"), (decimal_row<TYPE_DECIMAL32>(signs, 0, 3, 2)));
    EXPECT_EQ(std::optional<std::string>("-1.25"), (decimal_row<TYPE_DECIMAL32>(signs, 1, 3, 2)));

    // DECIMAL(5,3) % DECIMAL(1,0) -> DECIMAL(4,3): 0.745; DECIMAL(1,0) % DECIMAL(2,1) -> DECIMAL(2,1): 0.5
    auto mixed = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 5, 3),
                      type_of(TYPE_DECIMAL32, 1, 0), type_of(TYPE_DECIMAL32, 4, 3),
                      decimal_column_of<TYPE_DECIMAL32>(5, 3, {"-7.255"}),
                      decimal_column_of<TYPE_DECIMAL32>(1, 0, {"2"}));
    EXPECT_EQ(std::optional<std::string>("0.745"), (decimal_row<TYPE_DECIMAL32>(mixed, 0, 4, 3)));
    auto mixed2 = call(MathFunctions::spark_pmod<TYPE_DECIMAL32>, type_of(TYPE_DECIMAL32, 1, 0),
                       type_of(TYPE_DECIMAL32, 2, 1), type_of(TYPE_DECIMAL32, 2, 1),
                       decimal_column_of<TYPE_DECIMAL32>(1, 0, {"-7"}),
                       decimal_column_of<TYPE_DECIMAL32>(2, 1, {"2.5"}));
    EXPECT_EQ(std::optional<std::string>("0.5"), (decimal_row<TYPE_DECIMAL32>(mixed2, 0, 2, 1)));

    // DECIMAL(10,0): pmod(-5, 3) = 1, pmod(5, 0) = NULL, NULL argument = NULL
    auto mid = call(MathFunctions::spark_pmod<TYPE_DECIMAL64>, type_of(TYPE_DECIMAL64, 10, 0),
                    type_of(TYPE_DECIMAL64, 10, 0), type_of(TYPE_DECIMAL64, 10, 0),
                    decimal_column_of<TYPE_DECIMAL64>(10, 0, {"-5", "5", std::nullopt}),
                    decimal_column_of<TYPE_DECIMAL64>(10, 0, {"3", "0", "3"}));
    EXPECT_EQ(std::optional<std::string>("1"), (decimal_row<TYPE_DECIMAL64>(mid, 0, 10, 0)));
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL64>(mid, 1, 10, 0)).has_value());
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL64>(mid, 2, 10, 0)).has_value());

    // 38 + 38 digits: exact in int256
    auto exact = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 0),
                      type_of(TYPE_DECIMAL128, 38, 38), type_of(TYPE_DECIMAL128, 38, 38),
                      decimal_column_of<TYPE_DECIMAL128>(38, 0, {"12345678901234567890123456789012345678"}),
                      decimal_column_of<TYPE_DECIMAL128>(38, 38, {"0.00000000000000000000000000000000000001"}));
    EXPECT_EQ(std::optional<std::string>("0.00000000000000000000000000000000000000"),
              (decimal_row<TYPE_DECIMAL128>(exact, 0, 38, 38)));
    // r + n needs 75 digits: NULL like Spark's checkDecimalOverflow
    auto overflow = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 38),
                         type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 38),
                         decimal_column_of<TYPE_DECIMAL128>(38, 38, {"-0.00000000000000000000000000000000000001"}),
                         decimal_column_of<TYPE_DECIMAL128>(38, 0, {"12345678901234567890123456789012345678"}));
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL128>(overflow, 0, 38, 38)).has_value());
    auto overflow2 = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 10),
                          type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 10),
                          decimal_column_of<TYPE_DECIMAL128>(38, 10, {"-9999999999999999999999999999.9999999999"}),
                          decimal_column_of<TYPE_DECIMAL128>(38, 0, {"99999999999999999999999999999999999999"}));
    EXPECT_FALSE((decimal_row<TYPE_DECIMAL128>(overflow2, 0, 38, 10)).has_value());
    auto scaled = call(MathFunctions::spark_pmod<TYPE_DECIMAL128>, type_of(TYPE_DECIMAL128, 38, 10),
                       type_of(TYPE_DECIMAL128, 38, 0), type_of(TYPE_DECIMAL128, 38, 10),
                       decimal_column_of<TYPE_DECIMAL128>(38, 10, {"-1"}),
                       decimal_column_of<TYPE_DECIMAL128>(38, 0, {"3"}));
    EXPECT_EQ(std::optional<std::string>("2.0000000000"), (decimal_row<TYPE_DECIMAL128>(scaled, 0, 38, 10)));
}

TEST(SparkPmodTest, constantArgumentsFoldToConstant) {
    auto result = call(MathFunctions::spark_pmod<TYPE_INT>, type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_INT),
                       ColumnHelper::create_const_column<TYPE_INT>(-7, 4),
                       ColumnHelper::create_const_column<TYPE_INT>(3, 4));
    ASSERT_TRUE(result->is_constant());
    ASSERT_EQ(4, result->size());
    EXPECT_EQ(std::optional<int32_t>(2), row_of<int32_t>(result, 3));
    auto nulls = call(MathFunctions::spark_pmod<TYPE_INT>, type_of(TYPE_INT), type_of(TYPE_INT), type_of(TYPE_INT),
                      ColumnHelper::create_const_null_column(4), ColumnHelper::create_const_column<TYPE_INT>(3, 4));
    EXPECT_TRUE(nulls->only_null());
}

} // namespace starrocks
```

`be/test/CMakeLists.txt`(第 226 行后):

```cmake
        ./exprs/spark_math_functions_test.cpp
```

**风险与停下条件**

- `DecimalV3Cast::to_string` 对 scale=38、值 0 的输出格式我按 "0.000…0"(38 个 0)写;若实际是 "0" 或别的,改断言的字面量,不改实现。
- 停下:FE 若做不到"三者同族"(例如结果族比参数窄却不想加 cast),不要在 BE 加跨族重载,回报需求负责人。
- 停下:实测发现 `pmod` 的 DECIMAL 结果 scale 与较宽参数 scale 不同(本地 Spark 没测到这种情况,`pmodDecimalResultType` 注释也说不可达)。
- Spark 的 `Decimal.%` 本身在极端 quotient 位数下理论上可能抛 `ArithmeticException`;本地 `pmod(1.23e37, 1e-38)` 实测返回 0E-38,没有复现。

---

### N-I1 BE 实现草稿(`spark_unix_timestamp` 单参、`spark_from_unixtime`)

**修改位置**

- `be/src/exprs/spark_date_functions.h`:类注释第 24–29 行函数清单补 4 行;类内 `DEFINE_VECTORIZED_FN(unix_timestamp);` 之后加 4 个声明。
- `be/src/exprs/spark_date_functions.cpp`:
  - 匿名命名空间末尾 `compile_constant_pattern`(1422–1428 行)之后加 3 个 helper;
  - `SparkDateFunctions::unix_timestamp`(1560–1600 行)之后加 4 个入口。
- 复用:`session_timezone()`(1409)、`get_pattern()`(299)、`compile_constant_pattern()`(1422)、`format_datetime()`(433)、`to_view()`(1416)。

**代码**

头文件(`DEFINE_VECTORIZED_FN(unix_timestamp);` 之后):

```cpp
    // spark_unix_timestamp(DATETIME) -> BIGINT: the session wall clock as an instant, no clamping before 1970.
    DEFINE_VECTORIZED_FN(unix_timestamp_datetime);
    // spark_unix_timestamp(DATE) -> BIGINT: the start of the day in the session time zone.
    DEFINE_VECTORIZED_FN(unix_timestamp_date);
    // spark_unix_timestamp(VARCHAR) -> BIGINT: the two argument form with 'yyyy-MM-dd HH:mm:ss'.
    DEFINE_VECTORIZED_FN(unix_timestamp_default_format);
    // spark_from_unixtime(BIGINT[, VARCHAR]) -> VARCHAR: negative seconds allowed, default 'yyyy-MM-dd HH:mm:ss'.
    DEFINE_VECTORIZED_FN(from_unixtime);
```

类注释清单补:

```cpp
//   spark_unix_timestamp(DATETIME | DATE | VARCHAR) -> BIGINT
//   spark_from_unixtime(BIGINT[, VARCHAR])  -> VARCHAR
```

`.cpp` 匿名命名空间(`compile_constant_pattern` 之后):

```cpp
// TimestampFormatter.defaultPattern, the pattern of the one argument unix_timestamp/to_unix_timestamp and of
// from_unixtime without a format.
constexpr std::string_view kSparkDefaultTimestampPattern = "yyyy-MM-dd HH:mm:ss";

// The instant Spark associates with a session wall clock TIMESTAMP: ZonedDateTime.ofLocal with no preferred
// offset. In an overlap that is the earlier offset; in a gap the wall clock moves forward by the length of the
// gap, i.e. the pre-transition offset is applied. cctz's civil_lookup::pre is that instant for UNIQUE, SKIPPED
// and REPEATED alike (cctz::convert returns `trans` for SKIPPED, which is the DATE rule below, not this one).
// Asia/Shanghai: 1986-05-04 02:30 (gap) -> 515529000, 1986-09-14 01:30 (overlap) -> 527013000.
int64_t spark_wall_clock_epoch_seconds(const cctz::civil_second& civil, const cctz::time_zone& timezone) {
    return timezone.lookup(civil).pre.time_since_epoch().count();
}

// LocalDate.atStartOfDay(zone): midnight, the end of the gap when midnight is skipped (Asia/Shanghai
// 1940-06-01 starts at 01:00 -> -933667200), the earlier offset when it repeats. That is cctz::convert.
int64_t spark_start_of_day_epoch_seconds(int year, int month, int day, const cctz::time_zone& timezone) {
    return cctz::convert(cctz::civil_second(year, month, day, 0, 0, 0), timezone).time_since_epoch().count();
}

// DATETIME covers the years 1..9999; one day of margin on each side is more than any UTC offset.
constexpr int64_t kMinFromUnixtimeSeconds = -62135596800LL - 86400;
constexpr int64_t kMaxFromUnixtimeSeconds = 253402300799LL + 86400;
```

入口(`SparkDateFunctions::unix_timestamp` 之后):

```cpp
StatusOr<ColumnPtr> SparkDateFunctions::unix_timestamp_datetime(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_unix_timestamp(DATETIME) requires 1 argument");
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_DATETIME> values(columns[0]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);
    ColumnBuilder<TYPE_BIGINT> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        int year = 0;
        int month = 0;
        int day = 0;
        int hour = 0;
        int minute = 0;
        int second = 0;
        int microsecond = 0;
        values.value(row).to_timestamp(&year, &month, &day, &hour, &minute, &second, &microsecond);
        // Spark: Math.floorDiv(micros, MICROS_PER_SECOND). The fraction is non-negative, so it is the epoch second.
        builder.append(spark_wall_clock_epoch_seconds(cctz::civil_second(year, month, day, hour, minute, second),
                                                      timezone));
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::unix_timestamp_date(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_unix_timestamp(DATE) requires 1 argument");
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_DATE> values(columns[0]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);
    ColumnBuilder<TYPE_BIGINT> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        int year = 0;
        int month = 0;
        int day = 0;
        values.value(row).to_date(&year, &month, &day);
        builder.append(spark_start_of_day_epoch_seconds(year, month, day, timezone));
    }
    return builder.build(all_const);
}

StatusOr<ColumnPtr> SparkDateFunctions::unix_timestamp_default_format(FunctionContext* context,
                                                                     const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_unix_timestamp(VARCHAR) requires 1 argument");
    }
    // UnixTimestamp(child) in Spark is UnixTimestamp(child, Literal(defaultPattern)).
    Columns arguments{columns[0], ColumnHelper::create_const_column<TYPE_VARCHAR>(
                                          Slice(kSparkDefaultTimestampPattern.data(),
                                                kSparkDefaultTimestampPattern.size()),
                                          columns[0]->size())};
    return unix_timestamp(context, arguments);
}

// from_unixtime(seconds[, pattern]): the instant rendered in the session time zone with the SimpleDateFormat
// pattern (LEGACY). Negative seconds are ordinary instants (-28860 -> 1969-12-31 23:59:00 in Asia/Shanghai).
// Outside the DATETIME years 1..9999 the result is NULL; Spark prints a 5 digit or BC year there (accepted
// difference, to be documented).
StatusOr<ColumnPtr> SparkDateFunctions::from_unixtime(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1 && columns.size() != 2) {
        return Status::InvalidArgument("spark_from_unixtime requires 1 or 2 arguments");
    }
    Columns arguments = columns;
    if (arguments.size() == 1) {
        arguments.emplace_back(ColumnHelper::create_const_column<TYPE_VARCHAR>(
                Slice(kSparkDefaultTimestampPattern.data(), kSparkDefaultTimestampPattern.size()),
                columns[0]->size()));
    }
    const cctz::time_zone timezone = session_timezone(context);
    ColumnViewer<TYPE_BIGINT> seconds(arguments[0]);
    ColumnViewer<TYPE_VARCHAR> patterns(arguments[1]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(arguments);

    auto constant_pattern = compile_constant_pattern(arguments[1], patterns);
    if (!constant_pattern.ok()) {
        return constant_pattern.status();
    }

    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    std::string text;
    for (size_t row = 0; row < num_rows; ++row) {
        if (seconds.is_null(row) || patterns.is_null(row)) {
            builder.append_null();
            continue;
        }
        std::shared_ptr<const CompiledPattern> pattern = constant_pattern.value();
        if (pattern == nullptr) {
            auto compiled = get_pattern(to_view(patterns.value(row)));
            if (!compiled.ok()) {
                return compiled.status();
            }
            pattern = compiled.value();
        }
        const int64_t epoch_seconds = seconds.value(row);
        if (epoch_seconds < kMinFromUnixtimeSeconds || epoch_seconds > kMaxFromUnixtimeSeconds) {
            builder.append_null();
            continue;
        }
        const cctz::civil_second civil =
                cctz::convert(cctz::time_point<cctz::seconds>(cctz::seconds(epoch_seconds)), timezone);
        if (civil.year() < 1 || civil.year() > 9999) {
            builder.append_null();
            continue;
        }
        const DateTimeValue datetime(TIME_DATETIME, static_cast<int>(civil.year()), civil.month(), civil.day(),
                                     civil.hour(), civil.minute(), civil.second(), 0);
        format_datetime(*pattern, datetime, timezone, &text);
        builder.append(Slice(text.data(), text.size()));
    }
    return builder.build(all_const);
}
```

**注册**

```python
    # unix_timestamp/to_unix_timestamp with one argument and from_unixtime in the Spark dialect (handbook
    # N-I1): no clamping to 0 before 1970 and no NULL for negative seconds; DST follows Java (ofLocal for
    # DATETIME, atStartOfDay for DATE).
    [400063, 'spark_unix_timestamp', True, False, 'BIGINT', ['DATETIME'],
     'SparkDateFunctions::unix_timestamp_datetime'],
    [400064, 'spark_unix_timestamp', True, False, 'BIGINT', ['DATE'], 'SparkDateFunctions::unix_timestamp_date'],
    [400065, 'spark_unix_timestamp', True, False, 'BIGINT', ['VARCHAR'],
     'SparkDateFunctions::unix_timestamp_default_format'],
    [400066, 'spark_from_unixtime', True, False, 'VARCHAR', ['BIGINT'], 'SparkDateFunctions::from_unixtime'],
    [400067, 'spark_from_unixtime', True, False, 'VARCHAR', ['BIGINT', 'VARCHAR'],
     'SparkDateFunctions::from_unixtime'],
```

**单测**(追加到 `be/test/exprs/spark_date_functions_test.cpp` 末尾,沿用 `SparkDateFunctionsTest` fixture,时区 Asia/Shanghai;不需要改 CMakeLists)

先在 fixture 的 helper 区(`unix_timestamp_one` 之后)加:

```cpp
    std::optional<int64_t> unix_of(SparkFn fn, ColumnPtr input) {
        Columns columns;
        columns.emplace_back(std::move(input));
        auto result = fn(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok() || result.value()->is_null(0)) {
            return std::nullopt;
        }
        return result.value()->get(0).get_int64();
    }

    std::optional<std::string> from_unixtime_one(std::optional<int64_t> seconds,
                                                 std::optional<std::string> pattern = std::nullopt) {
        Columns columns;
        auto data = Int64Column::create();
        data->append(seconds.value_or(0));
        if (seconds.has_value()) {
            columns.emplace_back(std::move(data));
        } else {
            auto nulls = NullColumn::create();
            nulls->append(1);
            columns.emplace_back(NullableColumn::create(std::move(data), std::move(nulls)));
        }
        if (pattern.has_value()) {
            columns.emplace_back(constant(string_column({*pattern}), 1));
        }
        auto result = SparkDateFunctions::from_unixtime(ctx(), columns);
        EXPECT_TRUE(result.ok()) << result.status();
        if (!result.ok() || result.value()->is_null(0)) {
            return std::nullopt;
        }
        return string_at(result.value(), 0);
    }
```

并在匿名命名空间加:

```cpp
using SparkFn = StatusOr<ColumnPtr> (*)(FunctionContext*, const Columns&);

ColumnPtr date_column(const std::vector<DateValue>& values) {
    auto data = DateColumn::create();
    for (const auto& value : values) {
        data->append(value);
    }
    return data;
}
```

用例:

```cpp
// Spark 3.5.2, session time zone Asia/Shanghai (drafts/be/sp1.out): no clamping before 1970.
TEST_F(SparkDateFunctionsTest, unixTimestampOfDatetimeBefore1970) {
    EXPECT_EQ(-302472000, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1960, 6, 1, 12)})));
    EXPECT_EQ(-315648000, unix_of(SparkDateFunctions::unix_timestamp_date, date_column({DateValue::create(1960, 1, 1)})));
    EXPECT_EQ(-28860, unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"1969-12-31 23:59:00"})));
    // to_unix_timestamp(TIMESTAMP) is the same function
    EXPECT_EQ(-28860, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1969, 12, 31, 23, 59)})));
}

// Java ZonedDateTime.ofLocal for TIMESTAMP and LocalDate.atStartOfDay for DATE (Asia/Shanghai DST 1940, 1986).
TEST_F(SparkDateFunctionsTest, unixTimestampDaylightSavingFollowsJava) {
    // gap 02:00 -> 03:00: 02:30 means 03:30 CDT
    EXPECT_EQ(515529000, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1986, 5, 4, 2, 30)})));
    // overlap 02:00 -> 01:00: the earlier offset
    EXPECT_EQ(527013000, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1986, 9, 14, 1, 30)})));
    // midnight skipped: the day starts at 01:00
    EXPECT_EQ(-933667200, unix_of(SparkDateFunctions::unix_timestamp_date, date_column({DateValue::create(1940, 6, 1)})));
    EXPECT_EQ(-933665400, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1940, 6, 1, 0, 30)})));
    EXPECT_EQ(515520000, unix_of(SparkDateFunctions::unix_timestamp_date, date_column({DateValue::create(1986, 5, 4)})));
    // the local mean time +08:05:43 before 1901 and the DATETIME range ends
    EXPECT_EQ(-62135625943, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(1, 1, 1)})));
    EXPECT_EQ(253402271999, unix_of(SparkDateFunctions::unix_timestamp_datetime, datetime_column({ts(9999, 12, 31, 23, 59, 59)})));
}

TEST_F(SparkDateFunctionsTest, unixTimestampOneStringArgument) {
    EXPECT_EQ(-28860, unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"1969-12-31 23:59:00.5"})));
    EXPECT_FALSE(unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"bad"})).has_value());
    EXPECT_FALSE(unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"1969-12-31"})).has_value());
    EXPECT_FALSE(unix_of(SparkDateFunctions::unix_timestamp_default_format, string_column({"x"}, {1})).has_value());
}

TEST_F(SparkDateFunctionsTest, fromUnixtimeNegative) {
    EXPECT_EQ("1969-12-31 23:59:00", from_unixtime_one(-28860));
    EXPECT_EQ("1969/12/31 23:59:00", from_unixtime_one(-28860, "yyyy/MM/dd HH:mm:ss"));
    EXPECT_EQ("1970-01-01 08:00:00", from_unixtime_one(0));
    EXPECT_EQ("1970-01-01 07:59:59", from_unixtime_one(-1));
    EXPECT_EQ("1970-01-01 07:59:59.000 +0800", from_unixtime_one(-1, "yyyy-MM-dd HH:mm:ss.SSS Z"));
    EXPECT_EQ("0001-01-01 08:05:43", from_unixtime_one(-62135596800LL));
    EXPECT_EQ("1582-10-15 08:05:43", from_unixtime_one(-12219292800LL));
    EXPECT_EQ("1900-01-01 08:05:43", from_unixtime_one(-2208988800LL));
    EXPECT_EQ("1940-06-01 01:00:00", from_unixtime_one(-933667200LL));
    EXPECT_EQ("1986-05-04 03:00:00 +0900", from_unixtime_one(515527200LL, "yyyy-MM-dd HH:mm:ss Z"));
    EXPECT_EQ("1986-09-14 01:30:00 +0900", from_unixtime_one(527013000LL, "yyyy-MM-dd HH:mm:ss Z"));
    EXPECT_EQ("2026-01-05 13:00:00", from_unixtime_one(1767589200LL, "yyyy-MM-dd HH:mm:ss"));
    EXPECT_FALSE(from_unixtime_one(std::nullopt).has_value());
    // Spark: '10000-01-01 07:59:59'; DATETIME stops at 9999 (accepted difference, see risks)
    EXPECT_FALSE(from_unixtime_one(253402300799LL).has_value());
}

TEST_F(SparkDateFunctionsTest, fromUnixtimeInvalidPatternFails) {
    Columns columns;
    auto data = Int64Column::create();
    data->append(-28860);
    columns.emplace_back(std::move(data));
    columns.emplace_back(constant(string_column({"bad pattern q"}), 1));
    auto result = SparkDateFunctions::from_unixtime(ctx(), columns);
    ASSERT_FALSE(result.ok());
    EXPECT_NE(std::string::npos, result.status().message().find("Illegal pattern character 'b'"))
            << result.status();
}
```

**风险与停下条件**

- **已有缺陷(本条范围外,停下回报)**:VARCHAR 单参形式复用两参实现 `parse_datetime`(1351–1403 行),其无时区分支用 `cctz::convert`。实测(sp2.out 对 SR 9030,`time_zone='Asia/Shanghai'`)两边不同:
  | 输入(`yyyy-MM-dd HH:mm:ss`) | Spark 3.5.2 LEGACY | SR `spark_unix_timestamp` 现状 |
  |---|---|---|
  | `1986-05-04 02:30:00`(缺口) | NULL | 515527200 |
  | `1986-09-14 01:30:00`(重叠) | 527016600(取较晚瞬间) | 527013000 |
  | `1940-06-01 00:30:00`(缺口) | NULL | -933667200 |

  可能的改法:无时区分支对 `SKIPPED` 返回 false,对 `REPEATED` 取 `lookup.post`。这会同时改 `spark_to_timestamp`/`spark_to_date`,需要人确认后另立条目。
- `from_unixtime` 的 `Z`/`X`/`z` 在 DST 重叠的第二个小时会打出较早的偏移:Spark `from_unixtime(527016600,'… Z')` 得 `+0800`,本实现得 `+0900`(`format_datetime` 用墙上时间重算偏移)。只在带时区字母的格式、每年一小时内出现,建议登记为接受项;若要修,需要给 `format_datetime` 加"已知偏移"参数。
- 年份超出 1..9999 时返回 NULL,而 Spark 输出 5 位年或公元前年份。停下:人若要求对齐,需改 `DateTimeValue` 路径。
- 时区数据:测试依赖 BE 的 tzdata 里有 1940、1986 年上海夏令时(9030 实机已确认:`unix_timestamp('1940-06-01 00:30:00')` 得 -933667200)。CI 镜像的 tzdata 若不同,这两条测试会失败;此时改用别的时区(如 `America/New_York`),不要删断言。
- 注意 9030 默认 `time_zone` 是 **Asia/Taipei**,实机对照前先 `set time_zone='Asia/Shanghai'`。

---

### N-I3 BE 实现草稿(`spark_upper` / `spark_lower`)

**修改位置**

- `be/src/exprs/string_functions.h` 第 252 行(`upper_close` 声明)之后加声明;
- `be/src/exprs/string_functions.cpp` 第 2140 行(`StringFunctions::upper` 结束)之后加实现,直接复用同文件 2054–2081 行的 `UTF8StringCaseToggleFunction`(内部走 `validate_ascii_fast`,否则走 ICU `utf8_case_toggle`,1978 行)。

**代码**

```cpp
    // Spark dialect upper/lower (handbook N-I3): always the UTF-8 (ICU) mapping of UTF8String.toUpperCase /
    // toLowerCase, independent of lower_upper_support_utf8, so a Spark view gives the same result in every session.
    DEFINE_VECTORIZED_FN(spark_upper);
    DEFINE_VECTORIZED_FN(spark_lower);
```

```cpp
// Spark dialect upper/lower: no prepare step reads the session; the ICU path is chosen unconditionally
// (the column is still processed with the ASCII fast path when every byte is ASCII).
StatusOr<ColumnPtr> StringFunctions::spark_upper(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 1);
    return VectorizedUnaryFunction<UTF8StringCaseToggleFunction<true>>::evaluate<TYPE_VARCHAR>(columns[0]);
}

StatusOr<ColumnPtr> StringFunctions::spark_lower(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 1);
    return VectorizedUnaryFunction<UTF8StringCaseToggleFunction<false>>::evaluate<TYPE_VARCHAR>(columns[0]);
}
```

**注册**

```python
    # upper/ucase and lower/lcase in the Spark dialect (handbook N-I3): the ICU mapping regardless of
    # lower_upper_support_utf8.
    [400068, 'spark_upper', True, False, 'VARCHAR', ['VARCHAR'], 'StringFunctions::spark_upper'],
    [400069, 'spark_lower', True, False, 'VARCHAR', ['VARCHAR'], 'StringFunctions::spark_lower'],
```

**单测**(追加到 `be/test/exprs/spark_string_functions_test.cpp`;需补 include `exprs/string_functions.h`、`runtime/runtime_state.h`)

```cpp
namespace {
std::vector<std::optional<std::string>> string_rows(const ColumnPtr& column) {
    std::vector<std::optional<std::string>> rows;
    for (size_t row = 0; row < column->size(); ++row) {
        if (column->is_null(row)) {
            rows.emplace_back(std::nullopt);
        } else {
            rows.emplace_back(column->get(row).get_slice().to_string());
        }
    }
    return rows;
}
} // namespace

// Spark 3.5.2 upper/lower over a column (drafts/be/sp1.out, compared as hex). The session variable stays at its
// default (false), under which the StarRocks upper/lower only map ASCII.
TEST_F(SparkStringFunctionsTest, upperLowerUnicodeRegardlessOfSession) {
    auto ctx = make_context(TYPE_VARCHAR);
    RuntimeState state; // lower_upper_support_utf8 is unset
    ctx->set_runtime_state(&state);
    ASSERT_FALSE(state.lower_upper_support_utf8());
    Columns columns{make_string_column({"Bß", "bÄ", "bé", "Bİ", "ΟΔΟΣ", "ﬁx", "abc", "", std::nullopt})};

    auto upper = StringFunctions::spark_upper(ctx.get(), columns);
    ASSERT_TRUE(upper.ok());
    const std::vector<std::optional<std::string>> expected_upper = {
            "BSS", "BÄ", "BÉ", "Bİ", "ΟΔΟΣ", "FIX", "ABC", "", std::nullopt};
    EXPECT_EQ(expected_upper, string_rows(upper.value()));

    auto lower = StringFunctions::spark_lower(ctx.get(), columns);
    ASSERT_TRUE(lower.ok());
    // "bi\xcc\x87" is i + COMBINING DOT ABOVE; the last sigma becomes the final form ς
    const std::vector<std::optional<std::string>> expected_lower = {
            "bß", "bä", "bé", "bi\xcc\x87", "οδος", "ﬁx", "abc", "", std::nullopt};
    EXPECT_EQ(expected_lower, string_rows(lower.value()));
}

TEST_F(SparkStringFunctionsTest, upperLowerMultiCharacterMappings) {
    auto ctx = make_context(TYPE_VARCHAR);
    Columns columns{make_string_column({"ŉ", "ǅ", "ΑΣ ΑΣ"})};
    auto upper = StringFunctions::spark_upper(ctx.get(), columns);
    ASSERT_TRUE(upper.ok());
    const std::vector<std::optional<std::string>> expected_upper = {"\xca\xbcN", "\xc7\x84", "ΑΣ ΑΣ"};
    EXPECT_EQ(expected_upper, string_rows(upper.value()));
    auto lower = StringFunctions::spark_lower(ctx.get(), columns);
    ASSERT_TRUE(lower.ok());
    const std::vector<std::optional<std::string>> expected_lower = {"ŉ", "\xc7\x86", "\xce\xb1\xcf\x82 \xce\xb1\xcf\x82"};
    EXPECT_EQ(expected_lower, string_rows(lower.value()));
}
```

**风险与停下条件**

- 红灯桩:先让 `spark_upper` 走 `StringCaseToggleFunction<true>`(会话为 false 时的现状),断言失败后再换。
- `utf8_case_toggle` 用 `ucasemap_open("", …)`,Spark 用 JVM 默认 Locale 的 `String.toUpperCase()`。两边的默认 locale 都不是 tr/az/lt 时结果一致;部署环境若设置了土耳其语 locale,停下回报。
- 9030 实机(`lower_upper_support_utf8=true`、列值经 BE)对 `ΟΔΟΣ`、`ΑΣ ΑΣ`、`ŉǅ`、`ﬁx` 的十六进制结果与 Spark 逐字节一致(见实测清单);`ICU` 版本变化时重跑这组用例。

---

### N-I4 BE 实现草稿(percentile 的 DECIMAL→DOUBLE)

**修改位置**:`be/src/exprs/agg/spark_percentile_approx.h:184-194` 的 `spark_percentile_value_as_double` decimal 分支;新增 helper 放在它前面。新增 include `<cstdlib>`。仓库 BE 没有 `fast_float`(grep 无结果),用 glibc `strtod`(正确舍入;输入只有数字和 `e`,与 locale 无关)。

**代码**

```cpp
// Spark's BigDecimal.doubleValue: one correctly rounded conversion of the exact decimal value (handbook N-I4).
// unscaled / 10^scale in double rounds twice once unscaled exceeds 2^53 or 10^scale is not a double.
inline double spark_percentile_decimal_to_double(int128_t unscaled, int scale) {
    constexpr int128_t kExactIntegerLimit = int128_t(1) << 53;
    // 10^22 is the largest power of ten that is a double; with both operands exact the IEEE quotient is the
    // correctly rounded value.
    if (unscaled > -kExactIntegerLimit && unscaled < kExactIntegerLimit && scale <= 22) {
        return static_cast<double>(unscaled) / static_cast<double>(spark_percentile_pow10(scale));
    }
    // "<digits>e-<scale>", parsed by strtod, which rounds correctly.
    char buffer[64];
    char* end = buffer + sizeof(buffer);
    char* p = end;
    *--p = '\0';
    char exponent[8];
    const int exponent_length = std::snprintf(exponent, sizeof(exponent), "e-%d", scale);
    p -= exponent_length;
    std::memcpy(p, exponent, exponent_length);
    auto magnitude = unscaled < 0 ? static_cast<uint128_t>(0) - static_cast<uint128_t>(unscaled)
                                  : static_cast<uint128_t>(unscaled);
    do {
        *--p = static_cast<char>('0' + static_cast<int>(magnitude % 10));
        magnitude /= 10;
    } while (magnitude != 0);
    if (unscaled < 0) {
        *--p = '-';
    }
    return std::strtod(p, nullptr);
}
```

decimal 分支替换为:

```cpp
    if constexpr (lt_is_decimal<LT>) {
        const auto* decimal_column = down_cast<const RunTimeColumnType<LT>*>(column);
        return spark_percentile_decimal_to_double(static_cast<int128_t>(decimal_column->get_data()[row]),
                                                  decimal_column->scale());
    }
```

(`uint128_t` 在 BE 里已有 typedef,见 `types/int256.h:125` 的用法;若该头未被包含,改用 `unsigned __int128`。)

**单测**(追加到 `be/test/exprs/agg/spark_percentile_approx_test.cpp`,需 `#include <bit>`)

```cpp
// Java 17: new BigDecimal(s).doubleValue() (drafts/be/bd.jsh). The two step division used to give ...583 and
// ...c0f, one ulp off.
TEST(SparkPercentileApproxTest, decimalToDoubleIsCorrectlyRounded) {
    int128_t a = 0;
    for (char c : std::string("18267439364153446539329363937500726731")) {
        a = a * 10 + (c - '0');
    }
    EXPECT_EQ(0x427a9526c659f584ULL, std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(a, 25)));
    EXPECT_EQ(0x43a718d7fc4b8c10ULL,
              std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(int128_t(83215877045629947615ULL), 2)));
    EXPECT_EQ(0xc3a718d7fc4b8c10ULL,
              std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(-int128_t(83215877045629947615ULL), 2)));
    // the exact fast path
    EXPECT_EQ(0x40c81cd6c8b43958ULL, std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(12345678, 3)));
    EXPECT_EQ(0x380b38fb9daa78e4ULL, std::bit_cast<uint64_t>(spark_percentile_decimal_to_double(1, 38)));
}

// End to end: Spark 3.5.2 percentile_approx over one row (drafts/be/sp1.out). Needs N-I4 and N-S6 together.
TEST(SparkPercentileApproxTest, decimalPercentileMatchesSpark) {
    const auto* func = find_spark_percentile_approx(TYPE_DECIMAL128, TYPE_DECIMAL128);
    ASSERT_NE(nullptr, func);
    struct Case {
        int precision;
        int scale;
        const char* input;
        const char* expected;
    };
    const Case cases[] = {
            {38, 25, "1826743936415.3446539329363937500726731", "1826743936415.3447000000000000000000000"},
            {20, 2, "832158770456299476.15", "832158770456299520.00"},
            {38, 0, "2707772172257312768", "2707772172257312800"},
    };
    for (const auto& c : cases) {
        auto ctx = make_context(TYPE_DECIMAL128, c.precision, c.scale, TYPE_DOUBLE, TYPE_DECIMAL128);
        auto data = Decimal128Column::create(c.precision, c.scale);
        int128_t unscaled = 0;
        ASSERT_FALSE(DecimalV3Cast::from_string<int128_t>(&unscaled, c.precision, c.scale, c.input, strlen(c.input)));
        data->append(unscaled);
        std::vector<ColumnPtr> columns;
        columns.emplace_back(std::move(data));
        columns.emplace_back(make_scalar_percentage(0.5));
        columns.emplace_back(make_accuracy(10000));
        auto result = run_aggregate(func, ctx.get(), columns, Decimal128Column::create(c.precision, c.scale));
        ASSERT_FALSE(result->is_null(0)) << c.input;
        EXPECT_EQ(std::string(c.expected),
                  DecimalV3Cast::to_string<int128_t>(result->get(0).get_int128(), c.precision, c.scale))
                << c.input;
    }
}
```

(需补 include `runtime/decimalv3.h`;`Datum::get_int128` 若不存在,改 `get<int128_t>()`。)

**风险与停下条件**

- `strtod` 依赖 glibc 的正确舍入;若 BE 改链 musl 等别的 libc,停下核对。
- 端到端用例同时依赖 N-S6(`Double.toString` 回转),单独做 N-I4 时第 2、3 行仍会失败,属预期。

---

### N-I7 BE 实现草稿(`spark_bool_to_string`)

**修改位置**:`be/src/exprs/spark_string_functions.h` 类内 `string_to_smallint_ansi` 之后加声明;`.cpp` 末尾(`string_to_smallint_ansi` 定义之后、`} // namespace starrocks` 之前)加实现。

**代码**

```cpp
    // spark_bool_to_string(BOOLEAN) -> VARCHAR: "true"/"false" like Spark's CAST(boolean AS STRING); NULL stays NULL.
    static StatusOr<ColumnPtr> bool_to_string(FunctionContext* context, const Columns& columns);
```

```cpp
StatusOr<ColumnPtr> SparkStringFunctions::bool_to_string(FunctionContext* context, const Columns& columns) {
    DCHECK_EQ(columns.size(), 1);
    ColumnViewer<TYPE_BOOLEAN> viewer(columns[0]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);
    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    static const Slice kTrue("true", 4);
    static const Slice kFalse("false", 5);
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        builder.append(viewer.value(row) ? kTrue : kFalse);
    }
    return builder.build(all_const);
}
```

**注册**

```python
    # BOOLEAN to string in the Spark dialect (handbook N-I7): "true"/"false" instead of 1/0.
    [400070, 'spark_bool_to_string', True, False, 'VARCHAR', ['BOOLEAN'], 'SparkStringFunctions::bool_to_string'],
```

**单测**(追加到 `be/test/exprs/spark_string_functions_test.cpp`)

```cpp
// Spark 3.5.2: cast(true as string) = 'true', cast(cast(null as boolean) as string) = NULL.
TEST_F(SparkStringFunctionsTest, boolToString) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_BOOLEAN> input(3);
    input.append(1);
    input.append(0);
    input.append_null();
    Columns columns{input.build(false)};
    auto result = SparkStringFunctions::bool_to_string(ctx.get(), columns);
    ASSERT_TRUE(result.ok());
    const std::vector<std::optional<std::string>> expected = {"true", "false", std::nullopt};
    EXPECT_EQ(expected, string_rows(result.value()));

    Columns constant{ColumnHelper::create_const_column<TYPE_BOOLEAN>(1, 5)};
    auto folded = SparkStringFunctions::bool_to_string(ctx.get(), constant);
    ASSERT_TRUE(folded.ok());
    ASSERT_TRUE(folded.value()->is_constant());
    EXPECT_EQ("true", folded.value()->get(4).get_slice().to_string());
}
```

**风险与停下条件**:BE 部分简单。FE 侧"其他隐式转字符串入口"清单由 FE 起草者负责。

---

### N-I8 + N-S6 BE 实现草稿(`java_double_to_string`,两层,`digit_mode`)

**修改位置**

- 新文件 `be/src/util/java_double_to_string.h`、`.cpp`:**完整内容见 `drafts/be/java_double_to_string.{h,cpp}`**(约 900 行),直接拷过去。
- `be/src/util/CMakeLists.txt`:第 47 行 `hash_util.hpp` 之后加 `  java_double_to_string.cpp`(`ryu` 已在 `be/CMakeLists.txt:508` 链接,`cast_expr.cpp` 已 `#include <ryu/ryu.h>`)。
- 新文件 `be/test/util/java_double_to_string_test.cpp`:**完整内容见 `drafts/be/java_double_to_string_test.cpp`**;`be/test/CMakeLists.txt` 第 447 行 `./util/hash_util_test.cpp` 之后加 `        ./util/java_double_to_string_test.cpp`。
- `spark_double_to_string`/`spark_float_to_string`:`SparkStringFunctions`。
- percentile 回转:`spark_percentile_approx.h:82-176`。

**结构(对应整改单 N-I8 第 5 条)**

- 位数层 `java_double_digits(value, DigitMode, JavaDecimalDigits*)` / `java_float_digits`:
  - `DigitMode::JDK17 = 0`:逐语句移植 JDK 17.0.17 `FloatingDecimal`(`getBinaryToASCIIConverter`、`dtoa`、`developLongDigits`、`roundup`、`estimateDecExp`、`insignificantDigitsForPow2`)。Java 的 int/long 回绕用 `jadd32/jmul64…` 复现;`estimateDecExp` 的两个乘积放 `volatile` 临时变量,防止 `-ffp-contract=fast`(gnu++20 默认)或 aarch64/AVX-512 的 FMA 融合改变舍入。`FDBigInteger` 换成 40 字的精确无符号大整数:dtoa 只用它做精确整数运算,其 JML `ensures` 把结果定义为精确值,所以任何精确实现位数相同(实测最大 26 字)。
  - `DigitMode::SHORTEST = 1`:调已链接的 Ryu `d2s_buffered_n`/`f2s_buffered_n`,从 SR 补丁版输出(`ryu.patch`:-4..15 定点、整数无 `.0`、`e+XX` 指数)反解出位数和十进制指数,不新写位数算法。另加一条 Java 19+ 规范要求的规则:最短位数只有 1 位时,若正确舍入的 2 位小数能读回同一个值就用它(Java 21 `4.9E-324`,Ryu `5E-324`)。实现是 `snprintf("%.1e")` + `strtod`/`strtof` 回读,约 20 行。
- 格式层 `java_format_decimal_digits`:`getChars` 原样,两种模式共用。
- `parse_digit_mode(int64_t, DigitMode*)`:只接受 0/1,FE 写入的常量就是这两个值。

**对拍结果(真实运行)**

| 模式 | 对照 JVM | 样本 | 结果 |
|---|---|---|---|
| JDK17 double | `/usr/java/jdk-17.0.17` `Double.toString` | 520,914(全位模式随机 30 万、[-1e10,1e10] 10 万、[0,1) 5 万、2^60 内整数 5 万、2^53±2000、次正规 1 万、10^e 网格等) | 逐字节一致 |
| JDK17 float | 同上 `Float.toString` | 403,276 | 逐字节一致 |
| SHORTEST double | `/usr/java/jdk-21.0.9` | 520,914 | 逐字节一致(用 Ryu 替身,见风险) |
| SHORTEST float | 同上 | 403,276 | 逐字节一致(用 Ryu 替身) |

编译选项 `-O2`、`-O3 -mavx2 -mfma`、`-O0 -fsanitize=undefined,address` 三组结果相同,UBSan/ASan 无报告。故障注入:去掉两位规则后 SHORTEST 用例 7 行失败。命令见 `drafts/be/harness/`(`gen.py` 生成样本,`J.java` 跑 Java,`h2.cpp` 跑 C++,`cmp` 比较)。在 Java 17 语料里,有 38,140 个值的 `Double.toString` 比最短串长或末位不同(JDK-4511638)。

**BE 标量函数**(`spark_string_functions.h` 类内):

```cpp
    // spark_double_to_string(DOUBLE, TINYINT digit_mode) / spark_float_to_string(FLOAT, TINYINT digit_mode) ->
    // VARCHAR: java.lang.Double/Float.toString (handbook N-I8). digit_mode is a constant chosen by the FE at
    // analysis time: 0 = Java 8-17 FloatingDecimal digits (Spark 3.5), 1 = Java 19+ shortest digits.
    static StatusOr<ColumnPtr> double_to_string(FunctionContext* context, const Columns& columns);
    static StatusOr<ColumnPtr> float_to_string(FunctionContext* context, const Columns& columns);
```

`.cpp`(include `util/java_double_to_string.h`;匿名命名空间加模板,类外加两个入口):

```cpp
// The digit mode argument has to be a constant, so that a view keeps the digits it was analyzed with.
StatusOr<DigitMode> spark_constant_digit_mode(const ColumnPtr& column, const char* function_name) {
    if (!column->is_constant() || column->only_null()) {
        return Status::InvalidArgument(std::string(function_name) + ": digit_mode must be a non-NULL constant");
    }
    DigitMode mode;
    const int64_t value = ColumnHelper::get_const_value<TYPE_TINYINT>(column);
    if (!parse_digit_mode(value, &mode)) {
        return Status::InvalidArgument(std::string(function_name) + ": unknown digit_mode " + std::to_string(value));
    }
    return mode;
}

template <LogicalType Type>
StatusOr<ColumnPtr> spark_floating_to_string(const Columns& columns, const char* function_name) {
    if (columns.size() != 2) {
        return Status::InvalidArgument(std::string(function_name) + " expects 2 arguments");
    }
    ASSIGN_OR_RETURN(const DigitMode mode, spark_constant_digit_mode(columns[1], function_name));
    ColumnViewer<Type> viewer(columns[0]);
    const size_t num_rows = columns[0]->is_constant() ? 1 : columns[0]->size();
    const bool all_const = columns[0]->is_constant();
    ColumnBuilder<TYPE_VARCHAR> builder(num_rows);
    char buffer[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    for (size_t row = 0; row < num_rows; ++row) {
        if (viewer.is_null(row)) {
            builder.append_null();
            continue;
        }
        size_t length;
        if constexpr (Type == TYPE_DOUBLE) {
            length = java_double_to_chars(viewer.value(row), mode, buffer);
        } else {
            length = java_float_to_chars(viewer.value(row), mode, buffer);
        }
        builder.append(Slice(buffer, length));
    }
    if (all_const) {
        return ConstColumn::create(builder.build(false), columns[0]->size());
    }
    return builder.build(false);
}
```

```cpp
StatusOr<ColumnPtr> SparkStringFunctions::double_to_string(FunctionContext* context, const Columns& columns) {
    return spark_floating_to_string<TYPE_DOUBLE>(columns, "spark_double_to_string");
}

StatusOr<ColumnPtr> SparkStringFunctions::float_to_string(FunctionContext* context, const Columns& columns) {
    return spark_floating_to_string<TYPE_FLOAT>(columns, "spark_float_to_string");
}
```

(`ColumnBuilder::build(true)` 也可做常量包装,但 `num_rows==1` 时它要求所有列都是常量;这里第二列一定是常量,所以手动包一层更直接。若 `ColumnHelper::get_const_value<TYPE_TINYINT>` 对 `ConstColumn(NullableColumn)` 不适用,改用 `ColumnViewer<TYPE_TINYINT>(column).value(0)`。)

**注册**

```python
    # DOUBLE/FLOAT to string in the Spark dialect (handbook N-I8): java.lang.Double/Float.toString. The second
    # argument is the constant digit mode the FE fixes at analysis time (0 = Java 8-17 FloatingDecimal,
    # 1 = Java 19+ shortest); the FE must not constant-fold these calls with its own JVM.
    [400071, 'spark_double_to_string', True, False, 'VARCHAR', ['DOUBLE', 'TINYINT'],
     'SparkStringFunctions::double_to_string'],
    [400072, 'spark_float_to_string', True, False, 'VARCHAR', ['FLOAT', 'TINYINT'],
     'SparkStringFunctions::float_to_string'],
```

**标量函数单测**(追加到 `be/test/exprs/spark_string_functions_test.cpp`)

```cpp
// Spark 3.5.2 on Java 17.0.17 (drafts/be/sp1.out) and Java 21.0.9 Double.toString for the shortest mode.
TEST_F(SparkStringFunctionsTest, doubleToStringFollowsDigitMode) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_DOUBLE> input(7);
    for (double value : {1.0, 123456789.0, 2707772172257312768.0, 1.0E23, 4.35E-5, 1.5}) {
        input.append(value);
    }
    input.append_null();
    ColumnPtr values = input.build(false);

    Columns jdk17{values, ColumnHelper::create_const_column<TYPE_TINYINT>(0, values->size())};
    auto legacy = SparkStringFunctions::double_to_string(ctx.get(), jdk17);
    ASSERT_TRUE(legacy.ok()) << legacy.status();
    const std::vector<std::optional<std::string>> expected_jdk17 = {
            "1.0", "1.23456789E8", "2.7077721722573128E18", "9.999999999999999E22", "4.35E-5", "1.5", std::nullopt};
    EXPECT_EQ(expected_jdk17, string_rows(legacy.value()));

    Columns shortest{values, ColumnHelper::create_const_column<TYPE_TINYINT>(1, values->size())};
    auto modern = SparkStringFunctions::double_to_string(ctx.get(), shortest);
    ASSERT_TRUE(modern.ok()) << modern.status();
    const std::vector<std::optional<std::string>> expected_shortest = {
            "1.0", "1.23456789E8", "2.707772172257313E18", "1.0E23", "4.35E-5", "1.5", std::nullopt};
    EXPECT_EQ(expected_shortest, string_rows(modern.value()));
}

TEST_F(SparkStringFunctionsTest, floatToStringFollowsDigitMode) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_FLOAT> input(3);
    input.append(0.1f);
    input.append(1.0E10f);
    input.append(std::bit_cast<float>(0x00800000U)); // Float.MIN_NORMAL
    ColumnPtr values = input.build(false);
    Columns jdk17{values, ColumnHelper::create_const_column<TYPE_TINYINT>(0, values->size())};
    auto legacy = SparkStringFunctions::float_to_string(ctx.get(), jdk17);
    ASSERT_TRUE(legacy.ok());
    const std::vector<std::optional<std::string>> expected_jdk17 = {"0.1", "1.0E10", "1.17549435E-38"};
    EXPECT_EQ(expected_jdk17, string_rows(legacy.value()));
    Columns shortest{values, ColumnHelper::create_const_column<TYPE_TINYINT>(1, values->size())};
    auto modern = SparkStringFunctions::float_to_string(ctx.get(), shortest);
    ASSERT_TRUE(modern.ok());
    const std::vector<std::optional<std::string>> expected_shortest = {"0.1", "1.0E10", "1.1754944E-38"};
    EXPECT_EQ(expected_shortest, string_rows(modern.value()));
}

TEST_F(SparkStringFunctionsTest, digitModeMustBeAKnownConstant) {
    auto ctx = make_context(TYPE_VARCHAR);
    ColumnBuilder<TYPE_DOUBLE> input(1);
    input.append(1.0);
    ColumnPtr values = input.build(false);
    ColumnBuilder<TYPE_TINYINT> mode_column(1);
    mode_column.append(0);
    Columns not_constant{values, mode_column.build(false)};
    EXPECT_FALSE(SparkStringFunctions::double_to_string(ctx.get(), not_constant).ok());
    Columns unknown{values, ColumnHelper::create_const_column<TYPE_TINYINT>(7, 1)};
    EXPECT_FALSE(SparkStringFunctions::double_to_string(ctx.get(), unknown).ok());
    Columns null_mode{values, ColumnHelper::create_const_null_column(1)};
    EXPECT_FALSE(SparkStringFunctions::double_to_string(ctx.get(), null_mode).ok());
}
```

(该测试文件需补 `#include <bit>`。)

**percentile DOUBLE→DECIMAL 回转(N-S6 + 整改单 N-I8 第 7 条)**

现状:`spark_percentile_decimal_from_double`(`spark_percentile_approx.h:93`)用 `fmt::format("{}", value)`(Dragonbox 最短串)再解析。第 82–84 行注释写"最短串即 `Double.toString`",这只对 Java 19+ 成立。

改法:

1. digit mode 进入聚合状态。`SparkPercentileApproxState` 加字段 `DigitMode digit_mode = DigitMode::JDK17;`(`reset` 里也复位)。FE 在 Spark 方言改写时给 `spark_percentile_approx` 追加第 4 个常量参数 `TINYINT digit_mode`。resolver 是 variadic 注册(`aggregate_resolver_others.cpp:46-53`),BE 不用改注册;FE 的聚合函数签名要加 4 参形式(FE 起草者)。
2. 读取位置:`init_metadata`(update 路径)和 `merge` 里首次 `init_decimal_type` 处都调用下面的 helper,null predicate 只读状态字段:

```cpp
    // The digit mode Decimal(double) uses: the optional constant 4th argument, Java 8-17 when it is absent.
    static DigitMode read_digit_mode(FunctionContext* ctx) {
        if (ctx->get_num_args() <= 3) {
            return DigitMode::JDK17;
        }
        ColumnPtr column = ctx->get_constant_column(3);
        DigitMode mode = DigitMode::JDK17;
        if (column != nullptr && !column->only_null()) {
            const bool known = parse_digit_mode(ColumnHelper::get_data_column(column.get())->get(0).get_int8(), &mode);
            DCHECK(known);
        }
        return mode;
    }
```

   `init_metadata` 末尾加 `state->digit_mode = read_digit_mode(ctx);`;`merge` 的 `if (!agg_state.metadata_ready && has_metadata)` 块里 `init_decimal_type(ctx, &agg_state);` 之后加同一行。`finalize_to_column`、`SparkPercentileApproxNullPred` 和 `spark_percentile_result_datum` 把 `state.digit_mode` 传给下面的函数。
3. 回转函数替换(第 82–176 行整段):

```cpp
// Spark's `Decimal(doubleValue)` is scala.BigDecimal(value), i.e. new java.math.BigDecimal(Double.toString(value)),
// rounded HALF_UP (away from zero) to the requested scale. The digits of Double.toString depend on the JVM that runs
// Spark: Java 8-17 print FloatingDecimal's digits, which are sometimes longer than the shortest round-trip string
// (2707772172257312768 -> 2.7077721722573128E18 -> 2707772172257312800), Java 19+ print the shortest one
// (2.707772172257313E18 -> 2707772172257313000). `mode` is the digit mode the FE fixed at analysis time.
// Stores the unscaled int128 value in `unscaled` and returns whether it fits `precision` digits.
//
// Spark computes `Decimal(value)` and then casts it to the declared DECIMAL(precision, scale), which
// rounds HALF_UP and turns an overflow into NULL (`Decimal.toPrecision(..., nullOnOverflow = true)`).
inline bool spark_percentile_decimal_from_double(double value, int precision, int scale, int128_t* unscaled,
                                                 DigitMode mode = DigitMode::JDK17) {
    if (!std::isfinite(value)) {
        // Spark's BigDecimal(Double.toString(value)) throws for NaN/Infinity; NULL is the closest
        // fixed-width result.
        return false;
    }
    char text[JAVA_DOUBLE_TO_STRING_MAX_LENGTH];
    const size_t text_length = java_double_to_chars(value, mode, text);
    const char* p = text;
    const char* end = text + text_length;
    // ... 原第 100–152 行的解析循环不变(Java 串的指数是大写 'E',原代码已兼容 'e'/'E') ...
    } else {
        const int divisor_power = -power;
        // Double.toString prints at most 19 digits (FloatingDecimal's bound), so `digits` is below 10^19 and a
        // shift by 20 or more places always rounds to zero. (The former bound of 18 assumed 17 digits; Java 17
        // prints 18 for e.g. 2.82879384806159008E17.)
        if (divisor_power >= 20) {
            magnitude = 0;
        } else {
            // ... 原 HALF_UP 除法不变 ...
        }
    }
    // ... 原第 166–175 行不变 ...
}
```

   拷贝时删除 `#include <fmt/format.h>`(该头文件里没有别的 `fmt::` 用法),加 `#include "util/java_double_to_string.h"`。本稿已把完整函数体放进 `drafts/be/harness/pd.cpp` 的 BEGIN/END 段并独立运行验证(输出见实测清单)。

**percentile 回转单测**(替换现有 `decimalConversionMatchesSpark` 的注释并追加):

```cpp
// Spark's `Decimal(double)`: the double is re-read from Double.toString and rounded HALF_UP, then the cast to the
// declared DECIMAL(p, s) turns an overflow into NULL. Expected values: Spark 3.5.2 on Java 17.0.17 for JDK17;
// Java 21.0.9 Double.toString for SHORTEST.
TEST(SparkPercentileApproxTest, decimalConversionFollowsDigitMode) {
    int128_t unscaled = 0;
    EXPECT_TRUE(spark_percentile_decimal_from_double(2707772172257312768.0, 38, 0, &unscaled, DigitMode::JDK17));
    EXPECT_EQ(int128_t(2707772172257312800LL), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(2707772172257312768.0, 38, 0, &unscaled, DigitMode::SHORTEST));
    EXPECT_EQ(int128_t(2707772172257313000LL), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(std::bit_cast<double>(0x43a718d7fc4b8c10ULL), 20, 2, &unscaled,
                                                     DigitMode::JDK17));
    EXPECT_EQ(int128_t(83215877045629952000ULL), unscaled); // 832158770456299520.00
    // 18 printed digits rounding at the 18th place: 6.0E-19 at scale 18 is 0.6e-18 -> 1e-18 (HALF_UP)
    EXPECT_TRUE(spark_percentile_decimal_from_double(6.0E-19, 38, 18, &unscaled, DigitMode::JDK17));
    EXPECT_EQ(int128_t(1), unscaled);
    EXPECT_TRUE(spark_percentile_decimal_from_double(4.9E-19, 38, 18, &unscaled, DigitMode::JDK17));
    EXPECT_EQ(int128_t(0), unscaled);
}
```

**风险与停下条件**

- **SHORTEST 模式没有在真实 Ryu 上对拍**:本机没有 `thirdparty/installed`,对拍用的是 `harness/inc/ryu/ryu.h` 替身(正确舍入的 `%.*e` 最短搜索,加上恰好平分时的邻值尝试,按 `ryu.patch` 版式输出)。实现者必须用 BE 构建里链接的真 Ryu 把 `harness/d.txt`/`f.txt` 对 `d_java21.txt`/`f_java21.txt` 再跑一遍,并当作 L0 证据贴出;不一致就停下回报,不要改两位规则来凑。
- 两位规则是 Java 19+ 规范(`Double.toString` javadoc)的一部分,不在 Ryu 里。没有它,`Double.MIN_VALUE` 等 15 个 double、18 个 float 与 Java 21 不同(Python 模拟实测)。
- `estimateDecExp` 的 `volatile` 不能删。若有人改成 `#pragma STDC FP_CONTRACT OFF`,GCC 会忽略这个 pragma。
- 停下:FE 若决定让 digit mode 读会话或配置而不是解析期常量,不在 BE 适配,回报需求负责人(违反"解析期固化")。
- 停下:FE 给 percentile 加第 4 参有困难时,不要在 BE 退回"从会话读",回报。
- 性能:JDK17 模式在常见值(如 0.1)上走大整数路径,单值约数百 ns 量级(未做基准)。`cast_num_str` 组如果出现明显变慢,再评估。

---

### N-S2 BE 实现草稿(percentile 单值状态的轻量格式)

**修改位置**:`be/src/exprs/agg/spark_percentile_approx.h`:序列化/反序列化 helper(328–371 行)、`merge`(434–452 行)、`convert_to_serialize_format`(507–528 行)。

**格式**

```
完整状态:[int32 percentageCount 或 -1][double percentages...][digest(以 int32 compressThreshold>0 开头)]
单值状态:[int32 percentageCount 或 -1][double percentages...][int32 -2][double relativeError][double value]
```

整改单写的是"-2 后跟 1 个 double";这里多带了 `relativeError`。原因是 `merge` 在接收方尚未初始化时,要用对方的 relative error 构造 digest(现有代码 `other.relative_error()`),否则逐行 merge 与 update 的字节会不同。`compressThreshold` 永远为正(10000 或继承值),所以 -2 不会和完整格式混淆。

**代码**

```cpp
// Marker of the single-value state that convert_to_serialize_format emits for streaming pre-aggregation: in place
// of the digest (whose first field, compressThreshold, is always positive) it carries the relative error and the
// one value, and merge() inserts that value like update() does (handbook N-S2). Merging a full one-value summary
// per row cost O(summary) per row (20 s for 400k rows under force_streaming).
constexpr int32_t SPARK_PERCENTILE_SINGLE_VALUE_MARKER = -2;

inline void spark_percentile_serialize_single_value(const std::vector<double>& percentages, bool has_metadata,
                                                    double relative_error, double value, std::string* buffer) {
    buffer->clear();
    const int32_t percentage_count = has_metadata ? static_cast<int32_t>(percentages.size()) : -1;
    buffer->append(reinterpret_cast<const char*>(&percentage_count), sizeof(percentage_count));
    if (!percentages.empty()) {
        buffer->append(reinterpret_cast<const char*>(percentages.data()), percentages.size() * sizeof(double));
    }
    const int32_t marker = SPARK_PERCENTILE_SINGLE_VALUE_MARKER;
    buffer->append(reinterpret_cast<const char*>(&marker), sizeof(marker));
    buffer->append(reinterpret_cast<const char*>(&relative_error), sizeof(relative_error));
    buffer->append(reinterpret_cast<const char*>(&value), sizeof(value));
}

// A deserialized intermediate state: a full summary, or a single value of a streaming row.
struct SparkPercentileIntermediate {
    std::vector<double> percentages;
    bool has_metadata = false;
    bool single_value = false;
    double relative_error = 0;
    double value = 0;
    SparkQuantileSummaries digest;
};

inline bool spark_percentile_deserialize_intermediate(const Slice& slice, SparkPercentileIntermediate* out) {
    const char* data = slice.data;
    const size_t size = slice.size;
    size_t offset = 0;
    auto read = [&](void* target, size_t n) {
        if (offset + n > size) {
            return false;
        }
        std::memcpy(target, data + offset, n);
        offset += n;
        return true;
    };
    int32_t percentage_count = 0;
    if (!read(&percentage_count, sizeof(percentage_count)) || percentage_count < -1) {
        return false;
    }
    out->percentages.clear();
    out->has_metadata = percentage_count >= 0;
    if (percentage_count > 0) {
        if (offset + static_cast<size_t>(percentage_count) * sizeof(double) > size) {
            return false;
        }
        out->percentages.resize(percentage_count);
        if (!read(out->percentages.data(), percentage_count * sizeof(double))) {
            return false;
        }
    }
    int32_t marker = 0;
    if (offset + sizeof(marker) <= size) {
        std::memcpy(&marker, data + offset, sizeof(marker));
    }
    if (marker == SPARK_PERCENTILE_SINGLE_VALUE_MARKER) {
        offset += sizeof(marker);
        out->single_value = true;
        return read(&out->relative_error, sizeof(out->relative_error)) && read(&out->value, sizeof(out->value));
    }
    out->single_value = false;
    return out->digest.deserialize(data + offset, size - offset);
}
```

保留 `spark_percentile_serialize_state`;`spark_percentile_deserialize_state` 已无调用方(grep 只有本头文件),删除或改为调用上面的函数。

`merge` 替换为:

```cpp
    void merge(FunctionContext* ctx, const Column* column, AggDataPtr __restrict state, size_t row_num) const override {
        const auto* binary_column = down_cast<const BinaryColumn*>(column);
        SparkPercentileIntermediate other;
        if (!spark_percentile_deserialize_intermediate(binary_column->get_slice(row_num), &other)) {
            return;
        }
        auto& agg_state = this->data(state);
        const int64_t prev_memory = agg_state.mem_usage();
        if (!agg_state.metadata_ready && other.has_metadata) {
            agg_state.percentages = std::move(other.percentages);
            agg_state.digest = SparkQuantileSummaries(
                    SparkQuantileSummaries::DEFAULT_COMPRESS_THRESHOLD,
                    other.single_value ? other.relative_error : other.digest.relative_error());
            agg_state.metadata_ready = true;
            init_decimal_type(ctx, &agg_state);
            agg_state.digit_mode = read_digit_mode(ctx); // N-I8: the digit mode of Decimal(double)
        }
        if (other.single_value) {
            // a streaming row: the same insert as update(), in the same order as Spark's per-row update
            agg_state.digest.insert(other.value);
        } else {
            agg_state.digest.merge(other.digest);
        }
        agg_state.finalize_values_ready = false;
        ctx->add_mem_usage(agg_state.mem_usage() - prev_memory);
    }
```

(`read_digit_mode` 与 `digit_mode` 字段见 N-I8 节;两条一起做时这一行只写一次。)

`convert_to_serialize_format` 的循环替换为:

```cpp
        std::string buffer;
        for (size_t i = 0; i < chunk_size; ++i) {
            spark_percentile_serialize_single_value(
                    percentages, has_metadata, relative_error,
                    spark_percentile_value_as_double<LT>(values, constant_child ? 0 : i), &buffer);
            result->append(Slice(buffer));
        }
```

**单测**(追加到 `spark_percentile_approx_test.cpp`)

```cpp
// Streaming pre-aggregation sends one single-value state per row. Merging them has to build the same summary as
// updating with the rows directly: the serialized states are byte for byte equal. accuracy 10 makes the summary
// compress (non-zero deltas), where merging one-value summaries used to give a different digest.
TEST(SparkPercentileApproxTest, streamingRowsMergeLikeUpdates) {
    const auto* func = find_spark_percentile_approx(TYPE_INT, TYPE_INT);
    ASSERT_NE(nullptr, func);
    auto ctx = make_context(TYPE_INT, 0, 0, TYPE_DOUBLE, TYPE_INT);
    Columns constant_columns;
    constant_columns.emplace_back(nullptr);
    constant_columns.emplace_back(make_scalar_percentage(0.5));
    constant_columns.emplace_back(make_accuracy(10));
    ctx->set_constant_columns(std::move(constant_columns));

    std::vector<int32_t> values;
    for (int32_t i = 0; i < 200; ++i) {
        values.push_back((i * 37) % 200);
    }

    // direct updates
    auto updated = ManagedAggrState::create(ctx.get(), func);
    auto columns = int_input(values, make_scalar_percentage(0.5), make_accuracy(10));
    std::vector<const Column*> raw_columns;
    for (const auto& column : columns) {
        raw_columns.push_back(column.get());
    }
    for (size_t row = 0; row < values.size(); ++row) {
        func->update(ctx.get(), raw_columns.data(), updated->state(), row);
    }

    // streaming rows merged one by one
    Columns src;
    src.emplace_back(columns[0]);
    MutableColumnPtr streamed = NullableColumn::create(BinaryColumn::create(), NullColumn::create());
    func->convert_to_serialize_format(ctx.get(), src, values.size(), streamed);
    auto merged = ManagedAggrState::create(ctx.get(), func);
    auto* streamed_nullable = down_cast<NullableColumn*>(streamed.get());
    for (size_t row = 0; row < values.size(); ++row) {
        func->merge(ctx.get(), streamed_nullable->data_column_raw_ptr(), merged->state(), row);
    }

    auto updated_bytes = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), updated->state(), updated_bytes.get());
    auto merged_bytes = BinaryColumn::create();
    func->serialize_to_column(ctx.get(), merged->state(), merged_bytes.get());
    EXPECT_EQ(updated_bytes->get_slice(0).to_string(), merged_bytes->get_slice(0).to_string());

    // and the single-value row itself is the light format: 4 + 8 (percentage) + 4 + 8 + 8 bytes
    EXPECT_EQ(32u, streamed_nullable->data_column()->get(0).get_slice().size);
}
```

**风险与停下条件**

- 红灯:旧 merge 路径下字节应当不同。没有构建,所以没验证"accuracy=10、200 行"一定能让旧路径产生差异;若旧实现碰巧相同,把行数加到 2000 或 accuracy 改为 5 再确认红灯。
- 性能目标(force_streaming 下 40 万行 < 1 秒)要上实机测,单测不覆盖。
- 兼容:新旧 BE 混部时,旧 BE 读到 -2 会解析失败或得到垃圾。功能分支单 BE 环境没有这个问题,上线时 BE 要整体升级;如果需要滚动升级兼容,停下回报。
- 合并顺序:单值 insert 进 head buffer,满 50000 才 flush,与 Spark 的逐行 update 顺序一致。§5 记的 auto/force_streaming 结果不一致问题应随之消失,需要实机复核。

---

### N-S4 BE 实现草稿(`spark_decimal_to_tinyint/smallint/int/bigint`)

**实测结论先行**:整改单 §4 写的示例值 `276447231` 与实测不符。Spark 3.5.2(ansi=false)实测 `cast(cast('12345678901.9' as decimal(20,1)) as int)` = **-539222987**,即 12345678901 的低 32 位(sp1.out)。语义:`Decimal.toLong` 向零截断后取低 64 位(`BigDecimal.longValue`),`toInt/toShort/toByte` 再取低 32/16/8 位。

**修改位置**:`math_functions.h`(紧跟 `spark_pmod` 声明);`math_functions.cpp`(紧跟 `spark_pmod` 实例化)。

**代码**

```cpp
    /**
     * Spark dialect CAST(DECIMAL AS TINYINT/SMALLINT/INT/BIGINT) with spark.sql.ansi.enabled=false (handbook N-S4):
     * truncate towards zero, keep the low 64 bits (Decimal.toLong / BigDecimal.longValue), then the low bits of
     * the target width (Long.toInt/toShort/toByte). The argument is DECIMAL128; `Type` is the result type.
     * @param columns: [DecimalV3Column<int128_t>]
     * @return: Type
     */
    DEFINE_VECTORIZED_FN_TEMPLATE(spark_decimal_to_integral);
```

```cpp
template <LogicalType Type>
StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral(FunctionContext* context, const Columns& columns) {
    static_assert(Type == TYPE_TINYINT || Type == TYPE_SMALLINT || Type == TYPE_INT || Type == TYPE_BIGINT);
    DCHECK_EQ(columns.size(), 1);
    using CppType = RunTimeCppType<Type>;
    using UnsignedType = std::make_unsigned_t<CppType>;
    if (columns[0]->only_null()) {
        return ColumnHelper::create_const_null_column(columns[0]->size());
    }
    const int scale = spark_pmod_column_scale<TYPE_DECIMAL128>(columns[0]);
    const int128_t divisor = get_scale_factor<int128_t>(scale);
    ColumnViewer<TYPE_DECIMAL128> values(columns[0]);
    const auto [all_const, num_rows] = ColumnHelper::num_packed_rows(columns);
    ColumnBuilder<Type> builder(num_rows);
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int128_t truncated = values.value(row) / divisor; // C++ division truncates towards zero
        const auto low64 = static_cast<uint64_t>(static_cast<uint128_t>(truncated));
        builder.append(static_cast<CppType>(static_cast<UnsignedType>(low64)));
    }
    return builder.build(all_const);
}

template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>(FunctionContext*, const Columns&);
```

(`spark_pmod_column_scale` 来自 N-B1 的匿名命名空间;两段放在同一处即可复用。)

**注册**

```python
    # CAST(DECIMAL AS integer) in the Spark dialect with ansi=false (handbook N-S4): truncate, then wrap to the
    # low bits of the target type. The FE widens DECIMAL32/64 to DECIMAL128 (lossless), like spark_ceil.
    [400073, 'spark_decimal_to_tinyint', True, False, 'TINYINT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>'],
    [400074, 'spark_decimal_to_smallint', True, False, 'SMALLINT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>'],
    [400075, 'spark_decimal_to_int', True, False, 'INT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_INT>'],
    [400076, 'spark_decimal_to_bigint', True, False, 'BIGINT', ['DECIMAL128'],
     'MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>'],
```

**单测**(放进 N-B1 的 `spark_math_functions_test.cpp`)

```cpp
// Spark 3.5.2 ansi=false (drafts/be/sp1.out): truncation towards zero, then the low bits of the target type.
TEST(SparkDecimalToIntegralTest, truncatesAndWrapsLikeSpark) {
    auto decimal = [](int precision, int scale, const std::vector<std::optional<std::string>>& values) {
        return decimal_column_of<TYPE_DECIMAL128>(precision, scale, values);
    };
    auto run = [](SparkFn fn, LogicalType result, int precision, int scale, ColumnPtr input) {
        std::unique_ptr<FunctionContext> ctx(FunctionContext::create_test_context(
                std::vector<FunctionContext::TypeDesc>{type_of(TYPE_DECIMAL128, precision, scale)}, type_of(result)));
        Columns columns{std::move(input)};
        auto r = fn(ctx.get(), columns);
        EXPECT_TRUE(r.ok()) << r.status();
        return r.value();
    };

    auto ints = run(MathFunctions::spark_decimal_to_integral<TYPE_INT>, TYPE_INT, 20, 1,
                    decimal(20, 1, {"12345678901.9", "-12345678901.9", "4294967296.7", std::nullopt}));
    EXPECT_EQ(std::optional<int32_t>(-539222987), row_of<int32_t>(ints, 0));
    EXPECT_EQ(std::optional<int32_t>(539222987), row_of<int32_t>(ints, 1));
    EXPECT_EQ(std::optional<int32_t>(0), row_of<int32_t>(ints, 2));
    EXPECT_FALSE(row_of<int32_t>(ints, 3).has_value());

    auto longs = run(MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>, TYPE_BIGINT, 20, 1,
                     decimal(20, 1, {"12345678901.9"}));
    EXPECT_EQ(std::optional<int64_t>(12345678901LL), row_of<int64_t>(longs, 0));
    auto shorts = run(MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>, TYPE_SMALLINT, 20, 1,
                      decimal(20, 1, {"12345678901.9"}));
    EXPECT_EQ(std::optional<int16_t>(7221), row_of<int16_t>(shorts, 0));
    auto bytes = run(MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>, TYPE_TINYINT, 20, 1,
                     decimal(20, 1, {"12345678901.9"}));
    EXPECT_EQ(std::optional<int8_t>(53), row_of<int8_t>(bytes, 0));

    // beyond 64 bits: BigDecimal.longValue keeps the low 64 bits of the two's complement
    auto huge = decimal(38, 0, {"99999999999999999999999999999999999999", "-99999999999999999999999999999999999999"});
    auto huge_long = run(MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>, TYPE_BIGINT, 38, 0, huge);
    EXPECT_EQ(std::optional<int64_t>(687399551400673279LL), row_of<int64_t>(huge_long, 0));
    EXPECT_EQ(std::optional<int64_t>(-687399551400673279LL), row_of<int64_t>(huge_long, 1));
    auto huge_int = run(MathFunctions::spark_decimal_to_integral<TYPE_INT>, TYPE_INT, 38, 0, huge);
    EXPECT_EQ(std::optional<int32_t>(-1), row_of<int32_t>(huge_int, 0));
    auto huge_byte = run(MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>, TYPE_TINYINT, 38, 0, huge);
    EXPECT_EQ(std::optional<int8_t>(1), row_of<int8_t>(huge_byte, 1));
    auto wide_long = run(MathFunctions::spark_decimal_to_integral<TYPE_BIGINT>, TYPE_BIGINT, 21, 1,
                         decimal(21, 1, {"12345678901234567890.5"}));
    EXPECT_EQ(std::optional<int64_t>(-6101065172474983726LL), row_of<int64_t>(wide_long, 0));

    // narrow targets
    auto narrow = run(MathFunctions::spark_decimal_to_integral<TYPE_TINYINT>, TYPE_TINYINT, 5, 2,
                      decimal(5, 2, {"-2.90", "128.50", "-129.99"}));
    EXPECT_EQ(std::optional<int8_t>(-2), row_of<int8_t>(narrow, 0));
    EXPECT_EQ(std::optional<int8_t>(-128), row_of<int8_t>(narrow, 1));
    EXPECT_EQ(std::optional<int8_t>(127), row_of<int8_t>(narrow, 2));
    auto short_edge = run(MathFunctions::spark_decimal_to_integral<TYPE_SMALLINT>, TYPE_SMALLINT, 5, 0,
                          decimal(5, 0, {"32768"}));
    EXPECT_EQ(std::optional<int16_t>(-32768), row_of<int16_t>(short_edge, 0));
    auto int_edge = run(MathFunctions::spark_decimal_to_integral<TYPE_INT>, TYPE_INT, 38, 38,
                        decimal(38, 38, {"0.99999999999999999999999999999999999999"}));
    EXPECT_EQ(std::optional<int32_t>(0), row_of<int32_t>(int_edge, 0));
}
```

**风险与停下条件**

- 停下:§4 的"由人决定是否对齐"仍是"推荐",表格里没有"人已定"。BE 函数可以先备好,FE 改名是否启用等人回复。
- ANSI 开启时保持报错,由 FE 不改写 ANSI 路径实现,BE 不处理。
- 回报时更正整改单 §4 的示例值:276447231 → -539222987。

---

## 总表:fn_id 分配(当前最大 400053)

| fn_id | 名称 | 参数 → 返回 | 条目 |
|---|---|---|---|
| 400054–400062 | spark_pmod | T,T → T(TINYINT…DOUBLE、DECIMAL32/64/128) | N-B1 |
| 400063 | spark_unix_timestamp | DATETIME → BIGINT | N-I1 |
| 400064 | spark_unix_timestamp | DATE → BIGINT | N-I1 |
| 400065 | spark_unix_timestamp | VARCHAR → BIGINT | N-I1 |
| 400066 | spark_from_unixtime | BIGINT → VARCHAR | N-I1 |
| 400067 | spark_from_unixtime | BIGINT, VARCHAR → VARCHAR | N-I1 |
| 400068 | spark_upper | VARCHAR → VARCHAR | N-I3 |
| 400069 | spark_lower | VARCHAR → VARCHAR | N-I3 |
| 400070 | spark_bool_to_string | BOOLEAN → VARCHAR | N-I7 |
| 400071 | spark_double_to_string | DOUBLE, TINYINT → VARCHAR | N-I8 |
| 400072 | spark_float_to_string | FLOAT, TINYINT → VARCHAR | N-I8 |
| 400073–400076 | spark_decimal_to_{tinyint,smallint,int,bigint} | DECIMAL128 → 整数 | N-S4 |

同时把 functions.py 第 1545 行注释里的 `400010-400053` 改为 `400010-400076`。

## 实测清单

**实测得来**

- Spark 3.5.2(ansi=false、LEGACY、Asia/Shanghai),原文在 `drafts/be/sp1.out`、`sp2.out`:pmod 全部用例(含 tinyint/smallint/int/bigint 回绕、float/double 的 NaN/-0.0/Inf、DECIMAL 各 scale、38+38 位、两个溢出 NULL、结果 typeof);unix_timestamp 的 DATETIME/DATE/VARCHAR 各值,1940/1986 夏令时,0001 年与 9999 年;from_unixtime 的负数、LMT +08:05:43、1582-10-15、Z 偏移、非法 pattern 报错;两参 parse 在缺口/重叠上的 NULL/527016600;upper/lower 的十六进制;bool→string;double/float cast 字符串;percentile_approx 三个 DECIMAL 结果;decimal→int/bigint/smallint/tinyint 全部用例。
- jshell / java(JDK 17.0.17):`BigDecimal.doubleValue` 位模式(bd.jsh);`Double.toString`/`Float.toString` 的全部测试向量(V.java),52+2 个 double、22+6 个 float;52 万 double + 40 万 float 对拍语料。
- java(JDK 21.0.9):SHORTEST 模式的全部期望值,以及对应的 52 万/40 万语料;`1.0E23`→`1.0E23`、`2707772172257312768D`→`2.707772172257313E18`,与协调方给的 Spark 4.2.0 + Java 21 结果一致。
- SR 9030 实机:默认 `time_zone` 是 Asia/Taipei;BE tzdata 有 1940/1986 上海夏令时;两参 `spark_unix_timestamp` 在缺口/重叠上的现状值;`lower_upper_support_utf8=true` 时列值大小写映射与 Spark 逐字节一致;percentile `2707772172257312768` 现状得 `2707772172257313000`;decimal→int 现状为 NULL。
- g++ 独立运行:`java_double_to_string` 两种模式的全部对拍和 gtest 草稿(用自制最小 gtest 替身,8 个 TEST 全过,故障注入 7 行失败);pmod 整数/浮点内核、decimal→double、decimal→int 内核,以及 `spark_percentile_decimal_from_double` 新版函数体的全部输出;DECIMAL pmod 算法用 Python 精确算术复算,12 个用例与 Spark 一致。

**没能实测**

- 没有构建 BE,上面所有 gtest(除 java_double_to_string 外)都没在真实 gtest/StarRocks 头文件下编译运行;API 细节(`Datum::get_int128`、`ColumnHelper::get_const_value<TYPE_TINYINT>`、`DecimalV3Cast::to_string` 对 0 的格式、`uint128_t` 是否可见)以 grep 结果为准,文中已标注备选写法。
- SHORTEST 模式没有在真实 Ryu 上对拍(本机没有 thirdparty 产物),用的是替身。
- N-S2 的红灯和 40 万行 < 1 秒的性能目标。
- N-I3 的单测没有在 BE 单测环境跑过;等价的 BE 路径已在 9030 用 `lower_upper_support_utf8=true` 验证。
- percentile 第 4 参(digit_mode)在 merge 阶段 `ctx->get_constant_column(3)` 能否取到,没有验证。取不到时改为把 digit_mode 序列化进中间状态,并停下回报格式变更。
