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

#include "exprs/spark_math_functions.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <string>
#include <type_traits>
#include <vector>

#include "column/column_builder.h"
#include "column/column_helper.h"
#include "column/column_viewer.h"
#include "column/const_column.h"
#include "column/nullable_column.h"
#include "column/type_traits.h"
#include "common/compiler_util.h"
#include "common/status.h"
#include "exprs/spark_decimal_cast.h"
#include "exprs/spark_dialect_kernels.h"
#include "exprs/spark_errors.h"
#include "exprs/spark_rounding.h"
#include "gutil/casts.h"
#include "runtime/decimalv3.h"
#include "types/int256.h"
#include "types/large_int_value.h"
#include "util/decimal_types.h"
#include "util/java_double_to_string.h"

namespace starrocks {

namespace {

// Records a Spark error on both the returned Status and the FunctionContext so the scalar call sites that
// check `context->has_error()` see it as well.
Status raise(FunctionContext* context, const std::string& error_class, const std::string& message) {
    Status status = spark_error(error_class, message);
    if (context != nullptr) {
        const std::string text(status.message());
        context->set_error(text.c_str());
    }
    return status;
}

template <LogicalType Type>
constexpr bool is_narrow_integral() {
    return Type == TYPE_TINYINT || Type == TYPE_SMALLINT;
}

template <LogicalType Type>
constexpr int64_t min_of() {
    return static_cast<int64_t>(std::numeric_limits<RunTimeCppType<Type>>::min());
}

template <LogicalType Type>
constexpr int64_t max_of() {
    return static_cast<int64_t>(std::numeric_limits<RunTimeCppType<Type>>::max());
}

// Java narrowing conversion: keep the low bits of the two's complement representation.
template <LogicalType Type>
RunTimeCppType<Type> wrap_integral(int128_t value) {
    using T = RunTimeCppType<Type>;
    using U = std::make_unsigned_t<T>;
    return static_cast<T>(static_cast<U>(static_cast<uint64_t>(value)));
}

template <LogicalType Type>
RunTimeCppType<Type> wrap_decimal(int128_t value) {
    return static_cast<RunTimeCppType<Type>>(value);
}

// The error class Spark uses for an integer overflow: the narrow integer types report a binary arithmetic
// overflow, INT/BIGINT a plain arithmetic overflow.
const char* overflow_class_for(bool narrow) {
    return narrow ? "BINARY_ARITHMETIC_OVERFLOW" : "ARITHMETIC_OVERFLOW";
}

std::string binary_overflow_message(int128_t left, char op, int128_t right) {
    return std::to_string(static_cast<long long>(left)) + " " + op + " " +
           std::to_string(static_cast<long long>(right)) + " caused overflow";
}

enum class BinaryOp { ADD, SUBTRACT, MULTIPLY };

// One argument of the batch fast paths. Three shapes are supported without falling back to the generic
// ColumnViewer loop: a whole data column, a data column with a NULL bitmap, and a scalar read from a constant
// column. `ok` is false for a shape that is not one of these (it should not occur for the types SQL passes
// here, but the generic loop stays as the safety net).
template <LogicalType Type>
struct IntegralArg {
    const RunTimeCppType<Type>* data = nullptr;
    const uint8_t* nulls = nullptr;
    RunTimeCppType<Type> scalar{};
    bool constant = false;
    bool ok = false;
};

template <LogicalType Type>
IntegralArg<Type> make_integral_arg(const ColumnPtr& column) {
    IntegralArg<Type> arg;
    const Column* col = column.get();
    if (col == nullptr) {
        return arg;
    }
    if (col->is_constant()) {
        // An all-NULL constant is handled by the caller before this point.
        arg.scalar = col->get(0).get<RunTimeCppType<Type>>();
        arg.constant = true;
        arg.ok = true;
        return arg;
    }
    if (col->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(col);
        arg.nulls = nullable->has_null() ? nullable->null_column_data().data() : nullptr;
        col = nullable->data_column().get();
        if (col == nullptr || col->is_nullable()) {
            arg.nulls = nullptr;
            return arg;
        }
        if (col->is_constant()) {
            // A constant wrapped in a nullable column: the value is loop-invariant and the NULL bits are the
            // wrapper's (a NULL constant argument is handled by the callers' only_null() shortcut).
            arg.scalar = col->get(0).get<RunTimeCppType<Type>>();
            arg.constant = true;
            arg.ok = true;
            return arg;
        }
    }
    arg.data = down_cast<const RunTimeColumnType<Type>*>(col)->immutable_data().data();
    arg.ok = true;
    return arg;
}

// Result of a NULL argument: every row is NULL, in every eval mode (Spark never evaluates the arithmetic of a
// row where an operand is NULL, so no overflow can be reported).
template <LogicalType Type>
ColumnPtr make_all_null_integral_result(size_t num_rows) {
    auto data = RunTimeColumnType<Type>::create();
    data->resize(num_rows);
    auto nulls = NullColumn::create();
    nulls->resize(num_rows);
    std::memset(nulls->get_data().data(), 1, num_rows);
    return NullableColumn::create(std::move(data), std::move(nulls));
}

// Copies the NULL bitmap of the arguments into the result. The bits are simply OR-ed: a row is NULL as soon
// as one operand is NULL. The value stored for such a row is irrelevant (it is computed from the data column,
// which is fully populated even at NULL positions).
template <LogicalType Type>
void init_result_nulls(const IntegralArg<Type>& left, const IntegralArg<Type>& right, size_t num_rows,
                       NullColumn::MutablePtr* null_column) {
    if (left.nulls == nullptr && right.nulls == nullptr) {
        return;
    }
    auto nulls = NullColumn::create();
    nulls->resize_uninitialized(num_rows);
    uint8_t* dst = nulls->get_data().data();
    if (left.nulls != nullptr && right.nulls != nullptr) {
        const uint8_t* lhs = left.nulls;
        const uint8_t* rhs = right.nulls;
        for (size_t i = 0; i < num_rows; ++i) {
            dst[i] = lhs[i] | rhs[i];
        }
    } else if (left.nulls != nullptr) {
        std::memcpy(dst, left.nulls, num_rows);
    } else {
        std::memcpy(dst, right.nulls, num_rows);
    }
    *null_column = std::move(nulls);
}

// The LEGACY arithmetic of Spark wraps modulo 2^N, which is exactly unsigned arithmetic cast back to the
// signed type: no int128 widening and no per-row range check is needed. The op is a template parameter and the
// constant/column combinations are separate loops, so the inner loop stays branch-free.
// 8/16-bit unsigned types would be promoted to `int` by the usual arithmetic conversions (and 16-bit
// multiplication could overflow `int`), so the arithmetic is done in at least 32 bits; the final narrowing
// keeps the low bits, which is the modulo-2^N result.
template <LogicalType Type>
using wrap_unsigned_t = std::conditional_t<(sizeof(RunTimeCppType<Type>) < sizeof(uint32_t)), uint32_t,
                                           std::make_unsigned_t<RunTimeCppType<Type>>>;

template <BinaryOp op, LogicalType Type>
RunTimeCppType<Type> wrap_binary_op(RunTimeCppType<Type> a, RunTimeCppType<Type> b) {
    using T = RunTimeCppType<Type>;
    using U = wrap_unsigned_t<Type>;
    if constexpr (op == BinaryOp::ADD) {
        return static_cast<T>(static_cast<U>(a) + static_cast<U>(b));
    } else if constexpr (op == BinaryOp::SUBTRACT) {
        return static_cast<T>(static_cast<U>(a) - static_cast<U>(b));
    } else {
        return static_cast<T>(static_cast<U>(a) * static_cast<U>(b));
    }
}

// Does the int64 operation overflow the Spark result type? A narrow result (TINYINT/SMALLINT/INT) cannot
// overflow int64, so the int64 result is additionally range-checked; for BIGINT the builtin already detects
// the only possible overflow. This is the whole per-row work of the checked loop: one operation and one flag,
// no int128 and no range comparison against two int128 bounds.
template <BinaryOp op, LogicalType Type>
bool integral_op_overflowed(RunTimeCppType<Type> a, RunTimeCppType<Type> b, int64_t* result) {
    int64_t value = 0;
    bool overflow = false;
    if constexpr (op == BinaryOp::ADD) {
        overflow = __builtin_add_overflow(static_cast<int64_t>(a), static_cast<int64_t>(b), &value);
    } else if constexpr (op == BinaryOp::SUBTRACT) {
        overflow = __builtin_sub_overflow(static_cast<int64_t>(a), static_cast<int64_t>(b), &value);
    } else {
        overflow = __builtin_mul_overflow(static_cast<int64_t>(a), static_cast<int64_t>(b), &value);
    }
    if constexpr (sizeof(RunTimeCppType<Type>) < sizeof(int64_t)) {
        // Bitwise (not `||`) so the range test stays branch-free inside the tight loop.
        overflow = overflow | (value < min_of<Type>()) | (value > max_of<Type>());
    }
    *result = value;
    return overflow;
}

template <BinaryOp op, LogicalType Type, bool LeftConst, bool RightConst>
void binary_integral_loop_legacy(const IntegralArg<Type>& left, const IntegralArg<Type>& right, size_t num_rows,
                                 RunTimeCppType<Type>* dst) {
    using T = RunTimeCppType<Type>;
    for (size_t i = 0; i < num_rows; ++i) {
        const T a = LeftConst ? left.scalar : left.data[i];
        const T b = RightConst ? right.scalar : right.data[i];
        dst[i] = wrap_binary_op<op, Type>(a, b);
    }
}

// ANSI/TRY, phase 1: the value is written unconditionally (the column is discarded on an ANSI error) and the
// wrapped result is exactly the LEGACY one, so the hot loop only computes the operation and ORs one overflow
// flag. `|=` of a bool is a setcc/or pair, so the loop has no per-row branch; the error message and the TRY
// NULL bits are produced by phase 2, which runs only when the flag is set.
// The per-row kernel of the checked phase 1 (audit-b3-r7 P1). The previous loop widened every row to int64 and
// OR-ed a `bool` built from two int64 comparisons; GCC kept that loop scalar (one row per iteration, ~11
// instructions, no vpadd, see the disassembly in audit-b3-r7-perf.md), while the LEGACY loop next to it is
// vectorized. This kernel returns an overflow word of the lane width instead of a bool, so the reduction is a
// plain bitwise OR that the vectorizer handles:
//   * TINYINT/SMALLINT: the exact result is computed in int32 (no overflow possible, a 16x16 product included);
//     the word is v ^ sign_extend(narrow(v)), non-zero exactly when v does not fit the type.
//   * INT/BIGINT add and subtract: two's-complement wrap plus the classic sign test
//     ((a ^ r) & (b ^ r)) for a + b and ((a ^ b) & (a ^ r)) for a - b; the sign bit of the word is the overflow.
//   * INT multiply: the exact int64 product; the word is v ^ sign_extend(int32(v)).
//   * BIGINT multiply: __builtin_mul_overflow, as before (no vector form; not on a measured path).
// The written value is the wrapped result in every case, i.e. exactly what static_cast<T>(int64 value) wrote
// before, and integral_op_overflowed() (phase 2) still decides the rows exactly, so ANSI/TRY are unchanged.
template <BinaryOp op, LogicalType Type>
struct CheckedBinaryKernel {
    using T = RunTimeCppType<Type>;
    static constexpr bool kNarrow = sizeof(T) < sizeof(int32_t);
    static constexpr bool kSignForm = !kNarrow && op != BinaryOp::MULTIPLY;
    using Flag = std::conditional_t<(kNarrow || (kSignForm && sizeof(T) == sizeof(int32_t))), uint32_t, uint64_t>;

    static ALWAYS_INLINE Flag apply(T a, T b, T* out) {
        if constexpr (kNarrow) {
            const int32_t x = a;
            const int32_t y = b;
            int32_t v = 0;
            if constexpr (op == BinaryOp::ADD) {
                v = x + y;
            } else if constexpr (op == BinaryOp::SUBTRACT) {
                v = x - y;
            } else {
                v = x * y;
            }
            const T r = static_cast<T>(v);
            *out = r;
            return static_cast<Flag>(v ^ static_cast<int32_t>(r));
        } else if constexpr (kSignForm) {
            using U = std::make_unsigned_t<T>;
            const T r = wrap_binary_op<op, Type>(a, b);
            *out = r;
            if constexpr (op == BinaryOp::ADD) {
                return static_cast<Flag>(static_cast<U>((a ^ r) & (b ^ r)));
            } else {
                return static_cast<Flag>(static_cast<U>((a ^ b) & (a ^ r)));
            }
        } else if constexpr (sizeof(T) == sizeof(int32_t)) {
            const int64_t v = static_cast<int64_t>(a) * static_cast<int64_t>(b);
            const T r = static_cast<T>(v);
            *out = r;
            return static_cast<Flag>(v ^ static_cast<int64_t>(r));
        } else {
            int64_t v = 0;
            const bool overflow = __builtin_mul_overflow(static_cast<int64_t>(a), static_cast<int64_t>(b), &v);
            *out = static_cast<T>(v);
            return static_cast<Flag>(overflow);
        }
    }

    static bool overflowed(Flag word) {
        if constexpr (kSignForm) {
            return (word >> (sizeof(Flag) * 8 - 1)) != 0;
        } else {
            return word != 0;
        }
    }
};

template <BinaryOp op, LogicalType Type, bool LeftConst, bool RightConst>
bool binary_integral_loop_checked(const IntegralArg<Type>& left, const IntegralArg<Type>& right, size_t num_rows,
                                  RunTimeCppType<Type>* dst_out) {
    using T = RunTimeCppType<Type>;
    using Kernel = CheckedBinaryKernel<op, Type>;
    // The result column is freshly allocated and never aliases an operand; saying so lets the compiler drop the
    // runtime alias checks in front of the vector loop. The scalars are hoisted for the same reason.
    T* __restrict dst = dst_out;
    const T* __restrict lhs = left.data;
    const T* __restrict rhs = right.data;
    const T left_scalar = left.scalar;
    const T right_scalar = right.scalar;
    typename Kernel::Flag word = 0;
    for (size_t i = 0; i < num_rows; ++i) {
        const T a = LeftConst ? left_scalar : lhs[i];
        const T b = RightConst ? right_scalar : rhs[i];
        T r;
        word |= Kernel::apply(a, b, &r);
        dst[i] = r;
    }
    return Kernel::overflowed(word);
}

// ANSI/TRY, phase 2 (entered only when phase 1 set the overflow flag): locate the offending rows. ANSI reports
// the first one Spark actually evaluates, TRY turns every one of them into NULL. A row that is NULL because of
// an operand is not evaluated by Spark, so it neither raises nor becomes an extra NULL, exactly like the
// per-row implementation this replaces.
template <BinaryOp op, LogicalType Type, bool LeftConst, bool RightConst>
Status binary_integral_handle_overflow(FunctionContext* context, SparkEvalMode mode, const IntegralArg<Type>& left,
                                       const IntegralArg<Type>& right, size_t num_rows, uint8_t* null_out) {
    using T = RunTimeCppType<Type>;
    const bool narrow = is_narrow_integral<Type>();
    const char symbol = op == BinaryOp::ADD ? '+' : (op == BinaryOp::SUBTRACT ? '-' : '*');
    for (size_t i = 0; i < num_rows; ++i) {
        const T a = LeftConst ? left.scalar : left.data[i];
        const T b = RightConst ? right.scalar : right.data[i];
        int64_t value = 0;
        if (!integral_op_overflowed<op, Type>(a, b, &value)) {
            continue;
        }
        if (null_out != nullptr && null_out[i] != 0) {
            continue;
        }
        if (mode == SparkEvalMode::ANSI) {
            return raise(context, overflow_class_for(narrow),
                         narrow ? binary_overflow_message(a, symbol, b) : std::string("overflow"));
        }
        null_out[i] = 1;
    }
    return Status::OK();
}

// LEGACY negate/abs wrap as well (abs(MIN) is MIN), so the same unsigned trick applies.
template <bool is_abs, LogicalType Type>
RunTimeCppType<Type> wrap_unary_op(RunTimeCppType<Type> value) {
    using T = RunTimeCppType<Type>;
    using U = wrap_unsigned_t<Type>;
    if constexpr (!is_abs) {
        return static_cast<T>(static_cast<U>(0) - static_cast<U>(value));
    } else {
        return value < 0 ? static_cast<T>(static_cast<U>(0) - static_cast<U>(value)) : value;
    }
}

template <bool is_abs, LogicalType Type, bool ConstArg>
void unary_integral_loop_legacy(const IntegralArg<Type>& arg, size_t num_rows, RunTimeCppType<Type>* dst) {
    using T = RunTimeCppType<Type>;
    for (size_t i = 0; i < num_rows; ++i) {
        dst[i] = wrap_unary_op<is_abs, Type>(ConstArg ? arg.scalar : arg.data[i]);
    }
}

// ANSI/TRY negate/abs: negating the minimum value of the type is the only overflow (abs included). int64
// sub-overflow catches BIGINT; narrow types are range-checked. Same two-phase shape as the binary loop: phase 1
// computes the wrapped result and only ORs the flag, phase 2 locates the rows.
template <bool is_abs, LogicalType Type, bool ConstArg>
bool unary_integral_loop_checked(const IntegralArg<Type>& arg, size_t num_rows, RunTimeCppType<Type>* dst) {
    using T = RunTimeCppType<Type>;
    bool overflowed = false;
    for (size_t i = 0; i < num_rows; ++i) {
        const T a = ConstArg ? arg.scalar : arg.data[i];
        int64_t value = 0;
        bool overflow = false;
        if constexpr (is_abs) {
            if (a >= 0) {
                value = static_cast<int64_t>(a);
            } else {
                overflow = __builtin_sub_overflow(int64_t{0}, static_cast<int64_t>(a), &value);
            }
        } else {
            overflow = __builtin_sub_overflow(int64_t{0}, static_cast<int64_t>(a), &value);
        }
        if constexpr (sizeof(T) < sizeof(int64_t)) {
            overflow = overflow | (value < min_of<Type>()) | (value > max_of<Type>());
        }
        overflowed |= overflow;
        dst[i] = static_cast<T>(value);
    }
    return overflowed;
}

template <bool is_abs, LogicalType Type, bool ConstArg>
Status unary_integral_handle_overflow(FunctionContext* context, SparkEvalMode mode, const IntegralArg<Type>& arg,
                                      size_t num_rows, uint8_t* null_out) {
    using T = RunTimeCppType<Type>;
    for (size_t i = 0; i < num_rows; ++i) {
        const T a = ConstArg ? arg.scalar : arg.data[i];
        int64_t value = 0;
        bool overflow = false;
        if constexpr (is_abs) {
            if (a >= 0) {
                value = static_cast<int64_t>(a);
            } else {
                overflow = __builtin_sub_overflow(int64_t{0}, static_cast<int64_t>(a), &value);
            }
        } else {
            overflow = __builtin_sub_overflow(int64_t{0}, static_cast<int64_t>(a), &value);
        }
        if constexpr (sizeof(T) < sizeof(int64_t)) {
            overflow = overflow | (value < min_of<Type>()) | (value > max_of<Type>());
        }
        if (!overflow) {
            continue;
        }
        if (null_out != nullptr && null_out[i] != 0) {
            continue;
        }
        if (mode == SparkEvalMode::ANSI) {
            return raise(context, "ARITHMETIC_OVERFLOW", "overflow");
        }
        null_out[i] = 1;
    }
    return Status::OK();
}

template <BinaryOp op, LogicalType Type>
void binary_integral_dispatch_legacy(const IntegralArg<Type>& left, const IntegralArg<Type>& right, size_t num_rows,
                                     RunTimeCppType<Type>* dst) {
    if (left.constant) {
        if (right.constant) {
            binary_integral_loop_legacy<op, Type, true, true>(left, right, num_rows, dst);
        } else {
            binary_integral_loop_legacy<op, Type, true, false>(left, right, num_rows, dst);
        }
    } else if (right.constant) {
        binary_integral_loop_legacy<op, Type, false, true>(left, right, num_rows, dst);
    } else {
        binary_integral_loop_legacy<op, Type, false, false>(left, right, num_rows, dst);
    }
}

template <BinaryOp op, LogicalType Type>
bool binary_integral_dispatch_checked(const IntegralArg<Type>& left, const IntegralArg<Type>& right, size_t num_rows,
                                      RunTimeCppType<Type>* dst) {
    if (left.constant) {
        if (right.constant) {
            return binary_integral_loop_checked<op, Type, true, true>(left, right, num_rows, dst);
        }
        return binary_integral_loop_checked<op, Type, true, false>(left, right, num_rows, dst);
    }
    if (right.constant) {
        return binary_integral_loop_checked<op, Type, false, true>(left, right, num_rows, dst);
    }
    return binary_integral_loop_checked<op, Type, false, false>(left, right, num_rows, dst);
}

template <BinaryOp op, LogicalType Type>
Status binary_integral_dispatch_handle_overflow(FunctionContext* context, SparkEvalMode mode,
                                                const IntegralArg<Type>& left, const IntegralArg<Type>& right,
                                                size_t num_rows, uint8_t* null_out) {
    if (left.constant) {
        if (right.constant) {
            return binary_integral_handle_overflow<op, Type, true, true>(context, mode, left, right, num_rows,
                                                                         null_out);
        }
        return binary_integral_handle_overflow<op, Type, true, false>(context, mode, left, right, num_rows, null_out);
    }
    if (right.constant) {
        return binary_integral_handle_overflow<op, Type, false, true>(context, mode, left, right, num_rows, null_out);
    }
    return binary_integral_handle_overflow<op, Type, false, false>(context, mode, left, right, num_rows, null_out);
}

template <LogicalType Type>
StatusOr<ColumnPtr> binary_integral_batch(FunctionContext* context, SparkEvalMode mode, BinaryOp op,
                                          const IntegralArg<Type>& left, const IntegralArg<Type>& right,
                                          size_t num_rows) {
    auto data_column = RunTimeColumnType<Type>::create();
    // Every element is written below, so the buffer does not need to be zero-filled first.
    data_column->resize_uninitialized(num_rows);
    RunTimeCppType<Type>* dst = data_column->get_data().data();

    // The result is nullable when an operand has NULLs, and for TRY (an overflow row becomes NULL).
    NullColumn::MutablePtr null_column;
    init_result_nulls<Type>(left, right, num_rows, &null_column);
    if (mode == SparkEvalMode::TRY && null_column == nullptr) {
        null_column = NullColumn::create();
        null_column->resize(num_rows);
    }
    uint8_t* null_out = null_column != nullptr ? null_column->get_data().data() : nullptr;

    Status status = Status::OK();
    if (mode == SparkEvalMode::LEGACY) {
        switch (op) {
        case BinaryOp::ADD:
            binary_integral_dispatch_legacy<BinaryOp::ADD, Type>(left, right, num_rows, dst);
            break;
        case BinaryOp::SUBTRACT:
            binary_integral_dispatch_legacy<BinaryOp::SUBTRACT, Type>(left, right, num_rows, dst);
            break;
        case BinaryOp::MULTIPLY:
            binary_integral_dispatch_legacy<BinaryOp::MULTIPLY, Type>(left, right, num_rows, dst);
            break;
        }
    } else {
        // Phase 1 is the tight loop (same shape as LEGACY, one OR-ed overflow flag); phase 2 runs only when a
        // row actually overflowed and builds the ANSI error or the TRY NULL bits.
        bool overflowed = false;
        switch (op) {
        case BinaryOp::ADD:
            overflowed = binary_integral_dispatch_checked<BinaryOp::ADD, Type>(left, right, num_rows, dst);
            break;
        case BinaryOp::SUBTRACT:
            overflowed = binary_integral_dispatch_checked<BinaryOp::SUBTRACT, Type>(left, right, num_rows, dst);
            break;
        case BinaryOp::MULTIPLY:
            overflowed = binary_integral_dispatch_checked<BinaryOp::MULTIPLY, Type>(left, right, num_rows, dst);
            break;
        }
        if (UNLIKELY(overflowed)) {
            switch (op) {
            case BinaryOp::ADD:
                status = binary_integral_dispatch_handle_overflow<BinaryOp::ADD, Type>(context, mode, left, right,
                                                                                       num_rows, null_out);
                break;
            case BinaryOp::SUBTRACT:
                status = binary_integral_dispatch_handle_overflow<BinaryOp::SUBTRACT, Type>(context, mode, left, right,
                                                                                            num_rows, null_out);
                break;
            case BinaryOp::MULTIPLY:
                status = binary_integral_dispatch_handle_overflow<BinaryOp::MULTIPLY, Type>(context, mode, left, right,
                                                                                            num_rows, null_out);
                break;
            }
        }
    }
    if (!status.ok()) {
        return status;
    }
    if (null_column != nullptr) {
        return ColumnPtr(NullableColumn::create(std::move(data_column), std::move(null_column)));
    }
    return ColumnPtr(std::move(data_column));
}

template <LogicalType Type>
StatusOr<ColumnPtr> binary_integral_arithmetic(FunctionContext* context, const Columns& columns, BinaryOp op) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 2));
    const size_t num_rows = columns[0]->size();
    if (num_rows == 0) {
        return ColumnPtr(RunTimeColumnType<Type>::create());
    }
    // An all-NULL operand makes every result row NULL in every mode; the other operand is not evaluated, so
    // no overflow can be raised for those rows (Spark behaves the same way).
    if (columns[0]->only_null() || columns[1]->only_null()) {
        return make_all_null_integral_result<Type>(num_rows);
    }
    IntegralArg<Type> left = make_integral_arg<Type>(columns[0]);
    IntegralArg<Type> right = make_integral_arg<Type>(columns[1]);
    if (left.ok && right.ok) {
        return binary_integral_batch<Type>(context, mode, op, left, right, num_rows);
    }
    // Safety net for a column shape the fast path does not decode (not produced by SQL, kept so behavior is
    // identical to the previous implementation).
    ColumnViewer<Type> left_view(columns[0]);
    ColumnViewer<Type> right_view(columns[1]);
    ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (left_view.is_null(row) || right_view.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int128_t a = static_cast<int128_t>(left_view.value(row));
        const int128_t b = static_cast<int128_t>(right_view.value(row));
        int128_t value = 0;
        switch (op) {
        case BinaryOp::ADD:
            value = a + b;
            break;
        case BinaryOp::SUBTRACT:
            value = a - b;
            break;
        case BinaryOp::MULTIPLY:
            value = a * b;
            break;
        }
        if (value < static_cast<int128_t>(min_of<Type>()) || value > static_cast<int128_t>(max_of<Type>())) {
            if (mode == SparkEvalMode::ANSI) {
                const bool narrow = is_narrow_integral<Type>();
                const char symbol = op == BinaryOp::ADD ? '+' : (op == BinaryOp::SUBTRACT ? '-' : '*');
                return raise(context, overflow_class_for(narrow),
                             narrow ? binary_overflow_message(a, symbol, b) : std::string("overflow"));
            }
            if (mode == SparkEvalMode::TRY) {
                builder.append_null();
                continue;
            }
            builder.append(wrap_integral<Type>(value));
            continue;
        }
        builder.append(static_cast<RunTimeCppType<Type>>(value));
    }
    return builder.build(false);
}

template <bool is_abs, LogicalType Type>
StatusOr<ColumnPtr> unary_integral_batch(FunctionContext* context, SparkEvalMode mode, const IntegralArg<Type>& arg,
                                         size_t num_rows) {
    auto data_column = RunTimeColumnType<Type>::create();
    data_column->resize_uninitialized(num_rows);
    RunTimeCppType<Type>* dst = data_column->get_data().data();

    NullColumn::MutablePtr null_column;
    if (arg.nulls != nullptr) {
        auto nulls = NullColumn::create();
        nulls->resize_uninitialized(num_rows);
        std::memcpy(nulls->get_data().data(), arg.nulls, num_rows);
        null_column = std::move(nulls);
    } else if (mode == SparkEvalMode::TRY) {
        null_column = NullColumn::create();
        null_column->resize(num_rows);
    }
    uint8_t* null_out = null_column != nullptr ? null_column->get_data().data() : nullptr;

    Status status = Status::OK();
    if (mode == SparkEvalMode::LEGACY) {
        if (arg.constant) {
            unary_integral_loop_legacy<is_abs, Type, true>(arg, num_rows, dst);
        } else {
            unary_integral_loop_legacy<is_abs, Type, false>(arg, num_rows, dst);
        }
    } else {
        bool overflowed = arg.constant ? unary_integral_loop_checked<is_abs, Type, true>(arg, num_rows, dst)
                                       : unary_integral_loop_checked<is_abs, Type, false>(arg, num_rows, dst);
        if (UNLIKELY(overflowed)) {
            status = arg.constant ? unary_integral_handle_overflow<is_abs, Type, true>(context, mode, arg, num_rows,
                                                                                        null_out)
                                  : unary_integral_handle_overflow<is_abs, Type, false>(context, mode, arg, num_rows,
                                                                                        null_out);
        }
    }
    if (!status.ok()) {
        return status;
    }
    if (null_column != nullptr) {
        return ColumnPtr(NullableColumn::create(std::move(data_column), std::move(null_column)));
    }
    return ColumnPtr(std::move(data_column));
}

template <LogicalType Type>
StatusOr<ColumnPtr> unary_integral_arithmetic(FunctionContext* context, const Columns& columns, bool is_abs) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    const size_t num_rows = columns[0]->size();
    if (num_rows == 0) {
        return ColumnPtr(RunTimeColumnType<Type>::create());
    }
    // An all-NULL argument makes every result row NULL and is never evaluated, in every mode.
    if (columns[0]->only_null()) {
        return make_all_null_integral_result<Type>(num_rows);
    }
    IntegralArg<Type> arg = make_integral_arg<Type>(columns[0]);
    if (arg.ok) {
        return is_abs ? unary_integral_batch<true, Type>(context, mode, arg, num_rows)
                      : unary_integral_batch<false, Type>(context, mode, arg, num_rows);
    }
    // Safety net for a column shape the fast path does not decode.
    ColumnViewer<Type> value(columns[0]);
    ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (value.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int128_t input = static_cast<int128_t>(value.value(row));
        const int128_t result = is_abs ? (input < 0 ? -input : input) : -input;
        if (result < static_cast<int128_t>(min_of<Type>()) || result > static_cast<int128_t>(max_of<Type>())) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "ARITHMETIC_OVERFLOW", "overflow");
            }
            if (mode == SparkEvalMode::TRY) {
                builder.append_null();
                continue;
            }
            builder.append(wrap_integral<Type>(result));
            continue;
        }
        builder.append(static_cast<RunTimeCppType<Type>>(result));
    }
    return builder.build(false);
}

// Spark `%` for the integral types: the truncated remainder with the sign of the dividend. A zero divisor is
// NULL in LEGACY/TRY and [REMAINDER_BY_ZERO] in ANSI; MIN % -1 is defined as 0 (the only signed remainder whose
// quotient would overflow). This mirrors the per-row implementation below, but writes the result column
// directly, so the hot loop has no ColumnViewer / ColumnBuilder / per-row nullability checks.
template <LogicalType Type, bool LeftConst, bool RightConst>
void remainder_integral_loop(const IntegralArg<Type>& left, const IntegralArg<Type>& right, size_t num_rows,
                             RunTimeCppType<Type>* dst) {
    using T = RunTimeCppType<Type>;
    // Compute in the column's own width: TINYINT/SMALLINT/INT then divide with the 32-bit machine instruction,
    // which is several times cheaper than the 64-bit one (the native `%` operator divides in the same width).
    // The caller guarantees the divisor is neither 0 nor -1, so `a % b` can neither overflow the quotient nor
    // trap.
    const T constant_dividend = LeftConst ? left.scalar : static_cast<T>(0);
    const T constant_divisor = RightConst ? right.scalar : static_cast<T>(0);
    const T* const lhs = left.data;
    const T* const rhs = right.data;
    for (size_t i = 0; i < num_rows; ++i) {
        const T a = LeftConst ? constant_dividend : lhs[i];
        const T b = RightConst ? constant_divisor : rhs[i];
        dst[i] = static_cast<T>(a % b);
    }
}

template <LogicalType Type>
StatusOr<ColumnPtr> integral_remainder_batch(FunctionContext* context, SparkEvalMode mode,
                                             const IntegralArg<Type>& left, const IntegralArg<Type>& right,
                                             size_t num_rows) {
    using T = RunTimeCppType<Type>;
    auto data_column = RunTimeColumnType<Type>::create();
    data_column->resize_uninitialized(num_rows);
    T* dst = data_column->get_data().data();

    // Common case (a literal, non-zero divisor): no per-row zero check is needed, and the result is NULL only
    // where an operand is NULL. A literal -1 is the one spelling that would overflow the signed quotient.
    if (right.constant && right.scalar != static_cast<T>(0)) {
        NullColumn::MutablePtr null_column;
        init_result_nulls<Type>(left, right, num_rows, &null_column);
        if (right.scalar == static_cast<T>(-1)) {
            std::memset(dst, 0, num_rows * sizeof(T));
        } else if (left.constant) {
            remainder_integral_loop<Type, true, true>(left, right, num_rows, dst);
        } else {
            remainder_integral_loop<Type, false, true>(left, right, num_rows, dst);
        }
        if (null_column != nullptr) {
            return ColumnPtr(NullableColumn::create(std::move(data_column), std::move(null_column)));
        }
        return ColumnPtr(std::move(data_column));
    }

    // General case (column divisor, or a literal 0): the divisor is checked per row. LEGACY and TRY turn a zero
    // divisor into NULL, so they always need a writable NULL bitmap; ANSI raises instead and only carries the
    // operand NULL bitmap.
    NullColumn::MutablePtr null_column;
    init_result_nulls<Type>(left, right, num_rows, &null_column);
    if (mode != SparkEvalMode::ANSI && null_column == nullptr) {
        null_column = NullColumn::create();
        null_column->resize(num_rows);
    }
    uint8_t* null_out = null_column != nullptr ? null_column->get_data().data() : nullptr;
    // Loop-invariant operands are hoisted by hand: the destination pointer may alias the argument struct as far
    // as the compiler can tell, and reloading the divisor inside the loop would defeat the strength of the
    // batch path.
    const T constant_dividend = left.constant ? left.scalar : static_cast<T>(0);
    const T constant_divisor = right.constant ? right.scalar : static_cast<T>(0);
    const T* const lhs = left.data;
    const T* const rhs = right.data;
    for (size_t i = 0; i < num_rows; ++i) {
        const T b = right.constant ? constant_divisor : rhs[i];
        if (UNLIKELY(b == static_cast<T>(0))) {
            if (null_out != nullptr && null_out[i] != 0) {
                // A NULL operand means Spark never evaluates the remainder, so it neither raises nor adds a
                // second reason for NULL. The value behind the NULL bit is still written: the column was
                // resized without initialization.
                dst[i] = static_cast<T>(0);
                continue;
            }
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "REMAINDER_BY_ZERO", "Remainder by zero");
            }
            null_out[i] = 1;
            // The data column is filled for every row, including the NULL ones, so the value behind a NULL bit
            // is defined (the batch loops are allowed to compute it, and another operator may read the bytes).
            dst[i] = static_cast<T>(0);
            continue;
        }
        const T a = left.constant ? constant_dividend : lhs[i];
        dst[i] = b == static_cast<T>(-1) ? static_cast<T>(0) : static_cast<T>(a % b);
    }
    if (null_column != nullptr) {
        return ColumnPtr(NullableColumn::create(std::move(data_column), std::move(null_column)));
    }
    return ColumnPtr(std::move(data_column));
}

// `div` for BIGINT columns: the batched version of spark_int_divide. A zero divisor is NULL in LEGACY/TRY and
// [DIVIDE_BY_ZERO] in ANSI; MIN / -1 wraps in LEGACY, is NULL in TRY and [ARITHMETIC_OVERFLOW] in ANSI. The
// per-row generic loop (ColumnViewer + ColumnBuilder) is kept as the fallback for undecodable column shapes.
StatusOr<ColumnPtr> int_divide_batch(FunctionContext* context, SparkEvalMode mode,
                                     const IntegralArg<TYPE_BIGINT>& left, const IntegralArg<TYPE_BIGINT>& right,
                                     size_t num_rows) {
    auto data_column = RunTimeColumnType<TYPE_BIGINT>::create();
    data_column->resize_uninitialized(num_rows);
    int64_t* dst = data_column->get_data().data();

    NullColumn::MutablePtr null_column;
    init_result_nulls<TYPE_BIGINT>(left, right, num_rows, &null_column);
    // LEGACY and TRY turn a zero divisor (and TRY the MIN / -1 overflow) into NULL, so they always need a
    // writable NULL bitmap; ANSI raises and only carries the operand NULL bitmap.
    if (mode != SparkEvalMode::ANSI && null_column == nullptr) {
        null_column = NullColumn::create();
        null_column->resize(num_rows);
    }
    uint8_t* null_out = null_column != nullptr ? null_column->get_data().data() : nullptr;
    constexpr int64_t kMin = std::numeric_limits<int64_t>::min();
    for (size_t i = 0; i < num_rows; ++i) {
        const int64_t b = right.constant ? right.scalar : right.data[i];
        const int64_t a = left.constant ? left.scalar : left.data[i];
        if (UNLIKELY(b == 0 || (b == -1 && a == kMin))) {
            if (null_out != nullptr && null_out[i] != 0) {
                // A NULL operand means Spark does not evaluate the division. The value behind the NULL bit is
                // still written: the column was resized without initialization.
                dst[i] = 0;
                continue;
            }
            if (mode == SparkEvalMode::ANSI) {
                return b == 0 ? raise(context, "DIVIDE_BY_ZERO", "Division by zero")
                              : raise(context, "ARITHMETIC_OVERFLOW", "overflow");
            }
            if (mode == SparkEvalMode::TRY) {
                null_out[i] = 1;
                dst[i] = 0;
            } else if (b == 0) {
                null_out[i] = 1;
                dst[i] = 0;
            } else {
                dst[i] = kMin; // LEGACY: MIN / -1 wraps
            }
            continue;
        }
        dst[i] = a / b;
    }
    if (null_column != nullptr) {
        return ColumnPtr(NullableColumn::create(std::move(data_column), std::move(null_column)));
    }
    return ColumnPtr(std::move(data_column));
}

template <LogicalType Type>
int decimal_column_scale(const ColumnPtr& column) {
    const Column* data = column.get();
    if (data->is_constant()) {
        data = down_cast<const ConstColumn*>(data)->data_column().get();
    }
    if (data->is_nullable()) {
        data = down_cast<const NullableColumn*>(data)->data_column().get();
    }
    return down_cast<const RunTimeColumnType<Type>*>(data)->scale();
}

// Exact DECIMAL remainder: align both operands to the wider scale in int256, take the truncated remainder
// (the sign follows the dividend), then rescale to the return scale with HALF_UP and range check the result.
bool decimal_remainder(int256_t left, int left_scale, int256_t right, int right_scale, int result_precision,
                       int result_scale, int256_t* result) {
    if (right == int256_t(0)) {
        return false;
    }
    const int scale = std::max(left_scale, right_scale);
    left = left * get_scale_factor<int256_t>(scale - left_scale);
    right = right * get_scale_factor<int256_t>(scale - right_scale);
    int256_t remainder = left % right;
    if (result_scale > scale) {
        const int shift = result_scale - scale;
        if (shift >= result_precision) {
            if (remainder != int256_t(0)) {
                return false;
            }
        } else {
            const int256_t bound = get_scale_factor<int256_t>(result_precision - shift);
            if (remainder >= bound || remainder <= -bound) {
                return false;
            }
            remainder = remainder * get_scale_factor<int256_t>(shift);
        }
    } else if (result_scale < scale) {
        const int256_t divisor = get_scale_factor<int256_t>(scale - result_scale);
        int256_t quotient = remainder / divisor;
        const int256_t partial = remainder % divisor;
        // divisor is a power of ten (even), so |partial| * 2 >= divisor is |partial| >= divisor / 2; comparing
        // with the half avoids overflowing the int256 when the scale difference is large.
        if (partial >= divisor / int256_t(2)) {
            quotient = quotient + int256_t(1);
        } else if (partial <= -(divisor / int256_t(2))) {
            quotient = quotient - int256_t(1);
        }
        remainder = quotient;
    }
    const int256_t limit = get_scale_factor<int256_t>(result_precision);
    if (remainder >= limit || remainder <= -limit) {
        return false;
    }
    *result = remainder;
    return true;
}

template <LogicalType Type>
constexpr const char* type_name() {
    if constexpr (Type == TYPE_TINYINT) {
        return "TINYINT";
    } else if constexpr (Type == TYPE_SMALLINT) {
        return "SMALLINT";
    } else if constexpr (Type == TYPE_INT) {
        return "INT";
    } else if constexpr (Type == TYPE_BIGINT) {
        return "BIGINT";
    } else if constexpr (Type == TYPE_DOUBLE) {
        return "DOUBLE";
    } else if constexpr (Type == TYPE_FLOAT) {
        return "FLOAT";
    } else {
        return "DECIMAL";
    }
}

std::string cast_overflow_message(const std::string& value, const char* source, const char* target) {
    std::string message = "The value " + value + " of the type \"" + source + "\" cannot be cast to \"" + target +
                          "\" due to an overflow";
    return message;
}

// A DECIMAL(p, s) stores p unscaled digits, so |unscaled| has to stay below 10^p. The native DECIMAL
// arithmetic only reports the int128 overflow, not this precision overflow: DECIMAL128(38, 0) + 1 yields
// 10^38, which still fits in int128 but cannot be represented as Decimal(38, 0).
bool decimal_out_of_range(int128_t value, int precision) {
    if (precision < 1 || precision > decimal_precision_limit<int128_t>) {
        return false;
    }
    const int128_t limit = get_scale_factor<int128_t>(precision);
    return value >= limit || value <= -limit;
}

std::string decimal_out_of_range_message(int128_t value, int precision, int scale) {
    return LargeIntValue::to_string(value) + " cannot be represented as Decimal(" + std::to_string(precision) +
           ", " + std::to_string(scale) + ")";
}

// Copies |values| into a nullable DECIMAL(p, s) column of the pinned family, setting the rows listed in
// |null_rows| (ascending) to NULL. Used by the LEGACY/TRY paths of the decimal checks, where Spark returns NULL
// for an overflowing row. The family has to be the one the FE pinned as the return type (see
// SparkDecimalColumnBuilder): a DECIMAL128 column under a narrower slot would be read with the slot's element
// width.
ColumnPtr decimal_column_with_nulls(LogicalType type, const ColumnViewer<TYPE_DECIMAL128>& values, size_t num_rows,
                                    const std::vector<uint32_t>& null_rows, int precision, int scale) {
    SparkDecimalColumnBuilder builder(type, num_rows, precision, scale);
    size_t next_null = 0;
    for (size_t row = 0; row < num_rows; ++row) {
        if (next_null < null_rows.size() && null_rows[next_null] == row) {
            builder.append_null();
            ++next_null;
        } else if (values.is_null(row)) {
            builder.append_null();
        } else {
            builder.append(static_cast<int128_t>(values.value(row)));
        }
    }
    return builder.build(false);
}

// Rescales an int128 unscaled value with HALF_UP rounding; false when the rescale overflows int128.
// Everything that depends only on the two scales (the factor, the int128 overflow bounds of a scale-up and the
// half of a scale-down) is computed once per call into a SparkRescalePlan (audit-b3-r7 P2: the previous
// function divided INT128_MAX by the factor on every row, two 128/64 hardware divisions per row and per bound).
struct SparkRescalePlan {
    int shift = 0;
    // shift > 0: value * factor overflows int128 exactly when value > max_value or value < min_value.
    // shift < 0: value / factor rounded HALF_UP, with half = factor / 2.
    int128_t factor = 1;
    int128_t max_value = 0;
    int128_t min_value = 0;
    int128_t half = 0;
    // shift > 38: every non-zero value overflows int128 (10^shift does not fit).
    bool scale_up_overflows = false;
    // shift < -38: |value| < 2^127 < 10^39, so every value rounds to zero.
    bool scale_down_to_zero = false;
};

inline SparkRescalePlan make_spark_rescale_plan(int value_scale, int target_scale) {
    SparkRescalePlan plan;
    plan.shift = target_scale - value_scale;
    if (plan.shift > 0) {
        if (plan.shift > decimal_precision_limit<int128_t>) {
            plan.scale_up_overflows = true;
            return plan;
        }
        plan.factor = get_scale_factor<int128_t>(plan.shift);
        plan.max_value = std::numeric_limits<int128_t>::max() / plan.factor;
        plan.min_value = std::numeric_limits<int128_t>::min() / plan.factor;
    } else if (plan.shift < 0) {
        const int diff = -plan.shift;
        if (diff > decimal_precision_limit<int128_t>) {
            plan.scale_down_to_zero = true;
            return plan;
        }
        plan.factor = get_scale_factor<int128_t>(diff);
        plan.half = plan.factor / 2;
    }
    return plan;
}

// Same result as the per-row rescale it replaces, bit for bit: the bounds are the same quotients, only computed
// once. A scale-up beyond 38 digits is false even for 0, exactly as before.
ALWAYS_INLINE inline bool rescale_spark_decimal_int128(const SparkRescalePlan& plan, int128_t value,
                                                       int128_t* rescaled) {
    if (plan.shift == 0) {
        *rescaled = value;
        return true;
    }
    if (plan.shift > 0) {
        if (plan.scale_up_overflows) {
            return false;
        }
        if ((value > 0 && value > plan.max_value) || (value < 0 && value < plan.min_value)) {
            return false;
        }
        *rescaled = value * plan.factor;
        return true;
    }
    if (plan.scale_down_to_zero) {
        *rescaled = 0;
        return true;
    }
    int128_t quotient = value / plan.factor;
    const int128_t remainder = value - quotient * plan.factor;
    if (remainder >= plan.half) {
        ++quotient;
    } else if (remainder <= -plan.half) {
        --quotient;
    }
    *rescaled = quotient;
    return true;
}

enum class DecimalOp { ADD, SUBTRACT, MULTIPLY, DIVIDE };

// dividend / divisor rounded HALF_UP (away from zero on a tie), the rounding of Spark's Decimal.toPrecision.
// The divisor must not be zero. int256_t divides like the built in integers: the quotient is truncated and the
// remainder takes the sign of the dividend.
int256_t divide_half_up(const int256_t& dividend, const int256_t& divisor) {
    int256_t quotient = dividend / divisor;
    const int256_t remainder = dividend % divisor;
    if (remainder == int256_t(0)) {
        return quotient;
    }
    const int256_t abs_remainder = remainder < int256_t(0) ? -remainder : remainder;
    const int256_t abs_divisor = divisor < int256_t(0) ? -divisor : divisor;
    // 2 * |remainder| >= |divisor|, written without the doubling.
    if (abs_remainder >= abs_divisor - abs_remainder) {
        const bool negative = (dividend < int256_t(0)) != (divisor < int256_t(0));
        quotient = negative ? quotient - int256_t(1) : quotient + int256_t(1);
    }
    return quotient;
}

// What one spark_decimal_<op> call needs besides the row values; all of it depends only on the argument and
// return types, so it is computed once per call.
struct DecimalArithmeticPlan {
    DecimalOp op = DecimalOp::ADD;
    int left_scale = 0;
    int right_scale = 0;
    int result_precision = 0;
    int result_scale = 0;
    // ADD/SUBTRACT: the factors that align both operands to the wider scale.
    int256_t left_factor{1};
    int256_t right_factor{1};
    // ADD/SUBTRACT/MULTIPLY: the scale of the exact result.
    int exact_scale = 0;
    // DIVIDE: left * 10^dividend_shift / (right * 10^divisor_shift) is the quotient at the result scale.
    int dividend_shift = 0;
    int divisor_shift = 0;
    int256_t dividend_factor{1};
    int256_t divisor_factor{1};
    // |left| above this bound overflows the 256 bit dividend; the quotient is then out of range, see below.
    int256_t dividend_limit{0};
    // DIVIDE in 128 bits: usable when |left| <= fast_limit.
    bool fast_divide = false;
    int128_t fast_factor = 1;
    int128_t fast_limit = 0;
    // 10^result_precision, the exclusive bound of the 128-bit quotient.
    int128_t result_limit = 0;
};

bool make_decimal_arithmetic_plan(DecimalOp op, int left_scale, int right_scale, int result_precision,
                                  int result_scale, DecimalArithmeticPlan* plan) {
    constexpr int kMaxScale = decimal_precision_limit<int128_t>;
    if (left_scale < 0 || left_scale > kMaxScale || right_scale < 0 || right_scale > kMaxScale ||
        result_precision < 1 || result_precision > kMaxScale || result_scale < 0 ||
        result_scale > result_precision) {
        return false;
    }
    plan->op = op;
    plan->left_scale = left_scale;
    plan->right_scale = right_scale;
    plan->result_precision = result_precision;
    plan->result_scale = result_scale;
    plan->result_limit = get_scale_factor<int128_t>(result_precision);
    if (op == DecimalOp::ADD || op == DecimalOp::SUBTRACT) {
        plan->exact_scale = std::max(left_scale, right_scale);
        plan->left_factor = get_scale_factor<int256_t>(plan->exact_scale - left_scale);
        plan->right_factor = get_scale_factor<int256_t>(plan->exact_scale - right_scale);
        return true;
    }
    if (op == DecimalOp::MULTIPLY) {
        plan->exact_scale = left_scale + right_scale;
        return true;
    }
    // left / right at the result scale is left * 10^(result_scale + right_scale - left_scale) / right. The
    // exponent is never negative for a Spark result type (its scale is at least left_scale + 1 before the
    // adjustment and at least 38 - left_precision + left_scale - right_scale after it); a negative one is
    // moved to the divisor so that any return type still gives the exact rounded quotient.
    const int shift = result_scale + right_scale - left_scale;
    if (shift >= 0) {
        plan->dividend_shift = shift;
        plan->dividend_factor = get_scale_factor<int256_t>(shift);
        plan->dividend_limit = INT256_MAX / plan->dividend_factor;
        if (shift <= kMaxScale) {
            plan->fast_divide = true;
            plan->fast_factor = get_scale_factor<int128_t>(shift);
            plan->fast_limit = std::numeric_limits<int128_t>::max() / plan->fast_factor;
        }
    } else {
        plan->divisor_shift = -shift;
        plan->divisor_factor = get_scale_factor<int256_t>(-shift);
        plan->dividend_limit = INT256_MAX;
    }
    return true;
}

// Rescales the exact |value| from |value_scale| to the result scale with HALF_UP and checks it against the
// result precision. False when the result cannot be represented as DECIMAL(result_precision, result_scale).
bool fit_decimal_result(int256_t value, int value_scale, int result_precision, int result_scale,
                        int128_t* result) {
    if (result_scale < value_scale) {
        value = divide_half_up(value, get_scale_factor<int256_t>(value_scale - result_scale));
    } else if (result_scale > value_scale) {
        const int shift = result_scale - value_scale;
        if (shift >= result_precision) {
            if (value != int256_t(0)) {
                return false;
            }
        } else {
            const int256_t bound = get_scale_factor<int256_t>(result_precision - shift);
            if (value >= bound || value <= -bound) {
                return false;
            }
            value = value * get_scale_factor<int256_t>(shift);
        }
    }
    const int256_t limit = get_scale_factor<int256_t>(result_precision);
    if (value >= limit || value <= -limit) {
        return false;
    }
    *result = static_cast<int128_t>(value);
    return true;
}

// One row of spark_decimal_add/subtract/multiply. The exact result always fits 256 bits: an aligned operand
// is below 2^127 * 10^38 < 2^254, so a sum or a difference is below 2^255, and a product is below 2^254.
bool decimal_add_subtract_multiply(const DecimalArithmeticPlan& plan, int128_t left, int128_t right,
                                   int128_t* result) {
    int256_t exact;
    if (plan.op == DecimalOp::MULTIPLY) {
        exact = int256_t(left) * int256_t(right);
    } else {
        const int256_t l = int256_t(left) * plan.left_factor;
        const int256_t r = int256_t(right) * plan.right_factor;
        exact = plan.op == DecimalOp::ADD ? l + r : l - r;
    }
    return fit_decimal_result(exact, plan.exact_scale, plan.result_precision, plan.result_scale, result);
}

// 128/64 -> 64 unsigned division with a 64-bit quotient. Precondition: high < divisor (so the quotient fits 64
// bits and x86 divq cannot fault). This is the step libdivide calls libdivide_128_div_64_to_64 and Hacker's
// Delight / Knuth algorithm D performs per digit; on x86-64 it is one divq, elsewhere the compiler's 128-bit
// division (the fallback is exact, only slower).
ALWAYS_INLINE inline uint64_t spark_udiv128by64(uint64_t high, uint64_t low, uint64_t divisor, uint64_t* remainder) {
#if defined(__x86_64__) && defined(__GNUC__)
    uint64_t quotient;
    // clang-format off
    __asm__("divq %[v]" : "=a"(quotient), "=d"(*remainder) : [v] "r"(divisor), "a"(low), "d"(high));
    // clang-format on
    return quotient;
#else
    const uint128_t dividend = (static_cast<uint128_t>(high) << 64) | low;
    const uint64_t quotient = static_cast<uint64_t>(dividend / divisor);
    *remainder = static_cast<uint64_t>(dividend - static_cast<uint128_t>(quotient) * divisor);
    return quotient;
#endif
}

// a / b and a % b in one pass (audit-b3-r7 P3): truncated quotient, remainder with the sign of the dividend,
// bit for bit what the two operators give. Precondition: b != 0 and not (a == INT128_MIN && b == -1); every
// other INT128_MIN operand is handled (the magnitudes are taken in uint128).
// `/` and `%` on int128 are two libgcc calls (__divti3 and __modti3), each repeating the same long division. When
// |b| fits 64 bits, the division here costs one divq when the quotient also fits 64 bits (|a| >> 64 < |b|),
// and one 64/64 division plus one divq otherwise (the quotient of spark_decimal_divide at scale 20 is about
// 10^23, so dec_div takes the second branch). A 128-bit |b| keeps the compiler's division and gets the remainder
// as a - q * b instead of a second call.
ALWAYS_INLINE inline void spark_divmod_int128(int128_t a, int128_t b, int128_t* quotient, int128_t* remainder) {
    const bool a_negative = a < 0;
    const bool b_negative = b < 0;
    const uint128_t ua = a_negative ? uint128_t(0) - static_cast<uint128_t>(a) : static_cast<uint128_t>(a);
    const uint128_t ub = b_negative ? uint128_t(0) - static_cast<uint128_t>(b) : static_cast<uint128_t>(b);
    uint128_t uq = 0;
    uint128_t ur = 0;
    if (LIKELY(static_cast<uint64_t>(ub >> 64) == 0)) {
        const uint64_t divisor = static_cast<uint64_t>(ub);
        const uint64_t a_high = static_cast<uint64_t>(ua >> 64);
        const uint64_t a_low = static_cast<uint64_t>(ua);
        uint64_t r64 = 0;
        if (a_high == 0) {
            const uint64_t q64 = a_low / divisor;
            r64 = a_low - q64 * divisor;
            uq = q64;
        } else if (a_high < divisor) {
            uq = spark_udiv128by64(a_high, a_low, divisor, &r64);
        } else {
            const uint64_t q_high = a_high / divisor;
            const uint64_t r_high = a_high - q_high * divisor;
            const uint64_t q_low = spark_udiv128by64(r_high, a_low, divisor, &r64);
            uq = (static_cast<uint128_t>(q_high) << 64) | q_low;
        }
        ur = r64;
    } else {
        uq = ua / ub;
        ur = ua - uq * ub;
    }
    // Negated in uint128 so that INT128_MIN / 1 (a magnitude of 2^127) does not overflow a signed negation.
    *quotient = static_cast<int128_t>((a_negative != b_negative) ? uint128_t(0) - uq : uq);
    *remainder = static_cast<int128_t>(a_negative ? uint128_t(0) - ur : ur);
}

// One row of spark_decimal_divide; |right| is not zero. Spark divides with BigDecimal at 39 fractional digits,
// rounding down, and then rounds HALF_UP to the result scale (Decimal./ and Decimal.toPrecision). The result
// scale is at most 38, so the digit that decides the HALF_UP rounding is never changed by the first step and
// the result equals the exact quotient rounded HALF_UP once, which is what is computed here.
bool decimal_divide_row(const DecimalArithmeticPlan& plan, int128_t left, int128_t right, int128_t* result) {
    constexpr int128_t kInt128Min = std::numeric_limits<int128_t>::min();
    if (plan.fast_divide && left != kInt128Min && right != kInt128Min) {
        const int128_t abs_left = left < 0 ? -left : left;
        if (abs_left <= plan.fast_limit) {
            const int128_t dividend = left * plan.fast_factor;
            // One long division for both (audit-b3-r7 P3); |dividend| <= INT128_MAX, so never MIN / -1.
            int128_t quotient = 0;
            int128_t remainder = 0;
            spark_divmod_int128(dividend, right, &quotient, &remainder);
            if (remainder != 0) {
                const int128_t abs_remainder = remainder < 0 ? -remainder : remainder;
                const int128_t abs_right = right < 0 ? -right : right;
                if (abs_remainder >= abs_right - abs_remainder) {
                    // |quotient| < |dividend| here (|right| > 1 when there is a remainder), so no overflow.
                    quotient += ((dividend < 0) != (right < 0)) ? -1 : 1;
                }
            }
            if (quotient >= plan.result_limit || quotient <= -plan.result_limit) {
                return false;
            }
            *result = quotient;
            return true;
        }
    }
    int256_t dividend(left);
    int256_t divisor(right);
    if (plan.dividend_shift > 0) {
        // A dividend that overflows 256 bits is above 2^255 > 5.7e76, and |right| < 2^127 < 1.8e38, so the
        // quotient is above 3e38: it cannot fit a result precision of at most 38 digits.
        const int256_t abs_dividend = dividend < int256_t(0) ? -dividend : dividend;
        if (abs_dividend > plan.dividend_limit) {
            return false;
        }
        dividend = dividend * plan.dividend_factor;
    } else if (plan.divisor_shift > 0) {
        // |right| < 2^127 and the factor is at most 10^38 < 2^127: no overflow.
        divisor = divisor * plan.divisor_factor;
    }
    const int256_t quotient = divide_half_up(dividend, divisor);
    const int256_t limit = get_scale_factor<int256_t>(plan.result_precision);
    if (quotient >= limit || quotient <= -limit) {
        return false;
    }
    *result = static_cast<int128_t>(quotient);
    return true;
}

// The whole-column form of spark_decimal_<op> for the DECIMAL128 result family (audit-b3-r7 P3). Per row it does
// exactly what the ColumnViewer loop below does, in the same row order: a row with a NULL operand is NULL and
// not evaluated; a zero divisor is NULL in LEGACY/TRY and [DIVIDE_BY_ZERO] in ANSI; a result outside the return
// precision is NULL in LEGACY/TRY and [NUMERIC_VALUE_OUT_OF_RANGE] in ANSI, raised for the first such row. The
// value behind a NULL row is 0 (the builder appended the default).
template <DecimalOp op>
StatusOr<ColumnPtr> decimal_arithmetic_batch(FunctionContext* context, SparkEvalMode mode,
                                             const DecimalArithmeticPlan& plan,
                                             const IntegralArg<TYPE_DECIMAL128>& left,
                                             const IntegralArg<TYPE_DECIMAL128>& right, size_t num_rows) {
#ifdef BE_TEST
    ++spark_decimal_arithmetic_batch_count();
#endif
    auto data_column = RunTimeColumnType<TYPE_DECIMAL128>::create(plan.result_precision, plan.result_scale);
    data_column->resize_uninitialized(num_rows);
    int128_t* __restrict dst = data_column->get_data().data();
    NullColumn::MutablePtr null_column;
    init_result_nulls<TYPE_DECIMAL128>(left, right, num_rows, &null_column);
    uint8_t* null_out = null_column != nullptr ? null_column->get_data().data() : nullptr;
    auto mark_null = [&](size_t row) {
        if (null_out == nullptr) {
            null_column = NullColumn::create();
            null_column->resize(num_rows);
            null_out = null_column->get_data().data();
        }
        null_out[row] = 1;
        dst[row] = 0;
    };
    const int128_t* lhs = left.data;
    const int128_t* rhs = right.data;
    for (size_t row = 0; row < num_rows; ++row) {
        if (null_out != nullptr && null_out[row] != 0) {
            dst[row] = 0;
            continue;
        }
        const int128_t l = left.constant ? left.scalar : lhs[row];
        const int128_t r = right.constant ? right.scalar : rhs[row];
        int128_t result = 0;
        bool fits = false;
        if constexpr (op == DecimalOp::DIVIDE) {
            if (UNLIKELY(r == 0)) {
                if (mode == SparkEvalMode::ANSI) {
                    return raise(context, "DIVIDE_BY_ZERO", "Division by zero");
                }
                mark_null(row);
                continue;
            }
            fits = decimal_divide_row(plan, l, r, &result);
        } else {
            fits = decimal_add_subtract_multiply(plan, l, r, &result);
        }
        if (UNLIKELY(!fits)) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE",
                             "the result cannot be represented as Decimal(" + std::to_string(plan.result_precision) +
                                     ", " + std::to_string(plan.result_scale) + ")");
            }
            mark_null(row);
            continue;
        }
        dst[row] = result;
    }
    if (null_column != nullptr) {
        return ColumnPtr(NullableColumn::create(std::move(data_column), std::move(null_column)));
    }
    return ColumnPtr(std::move(data_column));
}

StatusOr<ColumnPtr> spark_decimal_arithmetic(FunctionContext* context, const Columns& columns, DecimalOp op) {
    RETURN_IF_ERROR(check_spark_decimal_return_type(context, "spark_decimal_arithmetic"));
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 2));
    const size_t num_rows = columns[0]->size();
    const auto& return_type = context->get_return_type();
    if (columns[0]->only_null() || columns[1]->only_null()) {
        // A NULL operand makes every row NULL, whatever the other operand: Spark does not evaluate the
        // operator, so a zero divisor is not reported either.
        // The result column must use the family the FE pinned as the return type (SparkDecimalColumnBuilder).
        SparkDecimalColumnBuilder builder(return_type.type, num_rows, return_type.precision, return_type.scale);
        for (size_t row = 0; row < num_rows; ++row) {
            builder.append_null();
        }
        return builder.build(false);
    }
    if (return_type.type == TYPE_DECIMAL256) {
        return Status::InternalError("spark decimal arithmetic: the result type must be a Spark DECIMAL");
    }
    DecimalArithmeticPlan plan;
    if (!make_decimal_arithmetic_plan(op, decimal_column_scale<TYPE_DECIMAL128>(columns[0]),
                                      decimal_column_scale<TYPE_DECIMAL128>(columns[1]), return_type.precision,
                                      return_type.scale, &plan)) {
        return Status::InternalError("spark decimal arithmetic: invalid Decimal precision/scale");
    }
    // Whole-column path (audit-b3-r7 P3) for the DECIMAL128 result family: raw operand arrays and a result
    // column written in place, instead of ColumnViewer reads and one ColumnBuilder append per row.
    if (return_type.type == TYPE_DECIMAL128 && num_rows > 0) {
        const IntegralArg<TYPE_DECIMAL128> left_arg = make_integral_arg<TYPE_DECIMAL128>(columns[0]);
        const IntegralArg<TYPE_DECIMAL128> right_arg = make_integral_arg<TYPE_DECIMAL128>(columns[1]);
        if (left_arg.ok && right_arg.ok) {
            switch (op) {
            case DecimalOp::ADD:
                return decimal_arithmetic_batch<DecimalOp::ADD>(context, mode, plan, left_arg, right_arg, num_rows);
            case DecimalOp::SUBTRACT:
                return decimal_arithmetic_batch<DecimalOp::SUBTRACT>(context, mode, plan, left_arg, right_arg,
                                                                     num_rows);
            case DecimalOp::MULTIPLY:
                return decimal_arithmetic_batch<DecimalOp::MULTIPLY>(context, mode, plan, left_arg, right_arg,
                                                                     num_rows);
            case DecimalOp::DIVIDE:
                return decimal_arithmetic_batch<DecimalOp::DIVIDE>(context, mode, plan, left_arg, right_arg,
                                                                   num_rows);
            }
        }
    }
    // The result column must use the family the FE pinned as the return type (SparkDecimalColumnBuilder).
    SparkDecimalColumnBuilder builder(return_type.type, num_rows, return_type.precision, return_type.scale);
    ColumnViewer<TYPE_DECIMAL128> left(columns[0]);
    ColumnViewer<TYPE_DECIMAL128> right(columns[1]);
    for (size_t row = 0; row < num_rows; ++row) {
        if (left.is_null(row) || right.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int128_t l = static_cast<int128_t>(left.value(row));
        const int128_t r = static_cast<int128_t>(right.value(row));
        int128_t result = 0;
        bool fits = false;
        if (op == DecimalOp::DIVIDE) {
            if (r == 0) {
                if (mode == SparkEvalMode::ANSI) {
                    return raise(context, "DIVIDE_BY_ZERO", "Division by zero");
                }
                builder.append_null();
                continue;
            }
            fits = decimal_divide_row(plan, l, r, &result);
        } else {
            fits = decimal_add_subtract_multiply(plan, l, r, &result);
        }
        if (!fits) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE",
                             "the result cannot be represented as Decimal(" +
                                     std::to_string(return_type.precision) + ", " +
                                     std::to_string(return_type.scale) + ")");
            }
            // Spark returns NULL for the overflowing row in both ansi=false and try_* mode.
            builder.append_null();
            continue;
        }
        builder.append(result);
    }
    return builder.build(false);
}

std::string spark_decimal_int128_text(int128_t value, int scale) {
    std::string text = LargeIntValue::to_string(value);
    const bool negative = !text.empty() && text[0] == '-';
    return spark_decimal_text(negative ? text.substr(1) : text, scale, negative);
}

// An explicit numeric -> DECIMAL cast that does not fit DECIMAL(p, s): Spark returns NULL in ansi=false and
// try_cast, and raises NUMERIC_VALUE_OUT_OF_RANGE in ANSI mode.
Status spark_decimal_cast_overflow(FunctionContext* context, SparkEvalMode mode, SparkDecimalColumnBuilder* builder,
                                   const std::string& value_text, int precision, int scale) {
    if (mode == SparkEvalMode::ANSI) {
        return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE",
                     value_text + " cannot be represented as Decimal(" + std::to_string(precision) + ", " +
                             std::to_string(scale) + ")");
    }
    builder->append_null();
    return Status::OK();
}

// Java's Double.toInt / Double.toLong: NaN -> 0, saturation to the int32 / int64 range, otherwise truncation
// toward zero.
int64_t java_to_int32(double value) {
    if (std::isnan(value)) {
        return 0;
    }
    if (value >= static_cast<double>(std::numeric_limits<int32_t>::max())) {
        return std::numeric_limits<int32_t>::max();
    }
    if (value <= static_cast<double>(std::numeric_limits<int32_t>::min())) {
        return std::numeric_limits<int32_t>::min();
    }
    return static_cast<int32_t>(value);
}

int64_t java_to_int64(double value) {
    if (std::isnan(value)) {
        return 0;
    }
    constexpr double kTwoPow63 = 9223372036854775808.0;
    if (value >= kTwoPow63) {
        return std::numeric_limits<int64_t>::max();
    }
    if (value <= -kTwoPow63) {
        return std::numeric_limits<int64_t>::min();
    }
    return static_cast<int64_t>(value);
}

// spark_cast_decimal<BIGINT> over a whole column (audit-b3-r7 P2). Spark's Decimal.changePrecision for an
// integral value v at scale s and precision p requires |v * 10^s| < 10^p. For an integer v that is exactly
// |v| < 10^(p - s), so the range test needs neither a multiplication nor an int128 division; a value in range
// then multiplies without overflow in the computing width (|v * 10^s| < 10^p). The computing width follows the
// target precision: int64 up to 18 digits (the DECIMAL32/64 families), int128 above.
// A row out of range is NULL in LEGACY/TRY; ANSI raises [NUMERIC_VALUE_OUT_OF_RANGE] for the first such row that
// is not NULL, with the text the row-wise path builds ("<v> cannot be represented as Decimal(p, s)").
// Phase 1 writes every row (the value behind a NULL or an out-of-range row is the wrapped product, computed in
// unsigned arithmetic so no signed overflow occurs) and ORs one flag; phase 2 runs only when the flag is set.
// The caller guarantees a non-constant column and precision <= the family limit.
template <LogicalType ResultType>
StatusOr<ColumnPtr> cast_bigint_to_decimal_batch(FunctionContext* context, SparkEvalMode mode,
                                                 const IntegralArg<TYPE_BIGINT>& arg, size_t num_rows, int precision,
                                                 int scale) {
    using CppType = RunTimeCppType<ResultType>;
    constexpr bool kNarrowFamily = sizeof(CppType) <= sizeof(int64_t);
    using Wide = std::conditional_t<kNarrowFamily, int64_t, int128_t>;
    using UWide = std::conditional_t<kNarrowFamily, uint64_t, uint128_t>;
#ifdef BE_TEST
    ++spark_cast_decimal_batch_count();
#endif

    auto data_column = RunTimeColumnType<ResultType>::create(precision, scale);
    data_column->resize_uninitialized(num_rows);
    CppType* __restrict dst = data_column->get_data().data();
    const int64_t* __restrict src = arg.data;
    const uint8_t* nulls = arg.nulls;

    const int integer_digits = precision - scale;
    // |INT64_MIN| < 10^19, so from 19 integer digits on every BIGINT fits (only the int128 family gets there).
    const bool bounded = integer_digits < 19;
    const int64_t bound = bounded ? get_scale_factor<int64_t>(integer_digits) : 0;
    const UWide factor = static_cast<UWide>(get_scale_factor<Wide>(scale));

    uint8_t out_of_range = 0;
    if (bounded) {
        for (size_t i = 0; i < num_rows; ++i) {
            const int64_t v = src[i];
            out_of_range |= static_cast<uint8_t>((v >= bound) | (v <= -bound));
            dst[i] = static_cast<CppType>(static_cast<Wide>(static_cast<UWide>(static_cast<Wide>(v)) * factor));
        }
    } else {
        for (size_t i = 0; i < num_rows; ++i) {
            dst[i] = static_cast<CppType>(static_cast<Wide>(static_cast<UWide>(static_cast<Wide>(src[i])) * factor));
        }
    }

    NullColumn::MutablePtr null_column;
    if (nulls != nullptr) {
        null_column = NullColumn::create();
        null_column->resize_uninitialized(num_rows);
        std::memcpy(null_column->get_data().data(), nulls, num_rows);
    }
    if (UNLIKELY(out_of_range != 0)) {
        for (size_t i = 0; i < num_rows; ++i) {
            if (nulls != nullptr && nulls[i] != 0) {
                continue;
            }
            const int64_t v = src[i];
            if (v < bound && v > -bound) {
                continue;
            }
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE",
                             LargeIntValue::to_string(static_cast<int128_t>(v)) + " cannot be represented as Decimal(" +
                                     std::to_string(precision) + ", " + std::to_string(scale) + ")");
            }
            if (null_column == nullptr) {
                null_column = NullColumn::create();
                null_column->resize(num_rows);
            }
            null_column->get_data()[i] = 1;
            dst[i] = 0;
        }
    }
    if (null_column != nullptr) {
        return ColumnPtr(NullableColumn::create(std::move(data_column), std::move(null_column)));
    }
    return ColumnPtr(std::move(data_column));
}

} // namespace

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_add(FunctionContext* context, const Columns& columns) {
    return binary_integral_arithmetic<Type>(context, columns, BinaryOp::ADD);
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_subtract(FunctionContext* context, const Columns& columns) {
    return binary_integral_arithmetic<Type>(context, columns, BinaryOp::SUBTRACT);
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_multiply(FunctionContext* context, const Columns& columns) {
    return binary_integral_arithmetic<Type>(context, columns, BinaryOp::MULTIPLY);
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_negate(FunctionContext* context, const Columns& columns) {
    return unary_integral_arithmetic<Type>(context, columns, false);
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_abs(FunctionContext* context, const Columns& columns) {
    return unary_integral_arithmetic<Type>(context, columns, true);
}

StatusOr<ColumnPtr> SparkMathFunctions::spark_divide(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 2));
    ColumnViewer<TYPE_DOUBLE> left(columns[0]);
    ColumnViewer<TYPE_DOUBLE> right(columns[1]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<TYPE_DOUBLE> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (left.is_null(row) || right.is_null(row)) {
            builder.append_null();
            continue;
        }
        const double divisor = right.value(row);
        if (divisor == 0.0) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "DIVIDE_BY_ZERO", "Division by zero");
            }
            builder.append_null();
            continue;
        }
        builder.append(left.value(row) / divisor);
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkMathFunctions::spark_int_divide(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 2));
    ColumnViewer<TYPE_BIGINT> left(columns[0]);
    ColumnViewer<TYPE_BIGINT> right(columns[1]);
    const size_t num_rows = columns[0]->size();
    // Batched fast path: write the result column directly instead of going through ColumnViewer/ColumnBuilder
    // (the `case`/`if` expressions above this evaluate both branches over the whole chunk).
    if (num_rows == 0) {
        return ColumnPtr(RunTimeColumnType<TYPE_BIGINT>::create());
    }
    if (columns[0]->only_null() || columns[1]->only_null()) {
        return make_all_null_integral_result<TYPE_BIGINT>(num_rows);
    }
    IntegralArg<TYPE_BIGINT> left_arg = make_integral_arg<TYPE_BIGINT>(columns[0]);
    IntegralArg<TYPE_BIGINT> right_arg = make_integral_arg<TYPE_BIGINT>(columns[1]);
    if (left_arg.ok && right_arg.ok) {
        return int_divide_batch(context, mode, left_arg, right_arg, num_rows);
    }
    ColumnBuilder<TYPE_BIGINT> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (left.is_null(row) || right.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int64_t dividend = left.value(row);
        const int64_t divisor = right.value(row);
        if (divisor == 0) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "DIVIDE_BY_ZERO", "Division by zero");
            }
            builder.append_null();
            continue;
        }
        if (dividend == std::numeric_limits<int64_t>::min() && divisor == -1) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "ARITHMETIC_OVERFLOW", "overflow");
            }
            if (mode == SparkEvalMode::TRY) {
                builder.append_null();
                continue;
            }
            builder.append(std::numeric_limits<int64_t>::min());
            continue;
        }
        builder.append(dividend / divisor);
    }
    return builder.build(false);
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 2));
    ColumnViewer<Type> left(columns[0]);
    ColumnViewer<Type> right(columns[1]);
    const size_t num_rows = columns[0]->size();
    using CppType = RunTimeCppType<Type>;
    if constexpr (lt_is_decimal<Type>) {
        const auto& return_type = context->get_return_type();
        const int left_scale = decimal_column_scale<Type>(columns[0]);
        const int right_scale = decimal_column_scale<Type>(columns[1]);
        // The result column must use the family the FE pinned as the return type (SparkDecimalColumnBuilder).
        SparkDecimalColumnBuilder builder(return_type.type, num_rows, return_type.precision, return_type.scale);
        for (size_t row = 0; row < num_rows; ++row) {
            if (left.is_null(row) || right.is_null(row)) {
                builder.append_null();
                continue;
            }
            int256_t result;
            const int256_t l(static_cast<int128_t>(left.value(row)));
            const int256_t r(static_cast<int128_t>(right.value(row)));
            if (r == int256_t(0)) {
                if (mode == SparkEvalMode::ANSI) {
                    return raise(context, "REMAINDER_BY_ZERO", "Remainder by zero");
                }
                builder.append_null();
                continue;
            }
            if (!decimal_remainder(l, left_scale, r, right_scale, return_type.precision, return_type.scale,
                                   &result)) {
                if (mode == SparkEvalMode::ANSI) {
                    return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE",
                                 "result cannot be represented as Decimal(" +
                                         std::to_string(return_type.precision) + ", " +
                                         std::to_string(return_type.scale) + ")");
                }
                builder.append_null();
                continue;
            }
            if (return_type.type == TYPE_DECIMAL256) {
                builder.append(result);
            } else {
                builder.append(static_cast<int128_t>(result));
            }
        }
        return builder.build(false);
    } else if constexpr (Type == TYPE_FLOAT || Type == TYPE_DOUBLE) {
        ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
        for (size_t row = 0; row < num_rows; ++row) {
            if (left.is_null(row) || right.is_null(row)) {
                builder.append_null();
                continue;
            }
            const CppType divisor = right.value(row);
            if (divisor == 0) {
                if (mode == SparkEvalMode::ANSI) {
                    return raise(context, "REMAINDER_BY_ZERO", "Remainder by zero");
                }
                builder.append_null();
                continue;
            }
            builder.append(static_cast<CppType>(std::fmod(left.value(row), divisor)));
        }
        return builder.build(false);
    } else {
        static_assert(Type == TYPE_TINYINT || Type == TYPE_SMALLINT || Type == TYPE_INT || Type == TYPE_BIGINT,
                      "spark_remainder: unsupported type");
        // Batch fast path: the divisor of `a % literal` is loop-invariant, so it is checked (zero / -1) once
        // instead of per row, and the NULL bitmap is copied straight from the operands.
        if (num_rows == 0) {
            return ColumnPtr(RunTimeColumnType<Type>::create());
        }
        if (columns[0]->only_null() || columns[1]->only_null()) {
            return make_all_null_integral_result<Type>(num_rows);
        }
        IntegralArg<Type> left_arg = make_integral_arg<Type>(columns[0]);
        IntegralArg<Type> right_arg = make_integral_arg<Type>(columns[1]);
        if (left_arg.ok && right_arg.ok) {
            return integral_remainder_batch<Type>(context, mode, left_arg, right_arg, num_rows);
        }
        ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
        for (size_t row = 0; row < num_rows; ++row) {
            if (left.is_null(row) || right.is_null(row)) {
                builder.append_null();
                continue;
            }
            const CppType divisor = right.value(row);
            if (divisor == 0) {
                if (mode == SparkEvalMode::ANSI) {
                    return raise(context, "REMAINDER_BY_ZERO", "Remainder by zero");
                }
                builder.append_null();
                continue;
            }
            if (divisor == static_cast<CppType>(-1)) {
                builder.append(static_cast<CppType>(0));
                continue;
            }
            builder.append(static_cast<CppType>(left.value(row) % divisor));
        }
        return builder.build(false);
    }
}

StatusOr<ColumnPtr> SparkMathFunctions::decimal_check(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 3));
    const auto& return_type = context->get_return_type();
    ColumnViewer<TYPE_DECIMAL128> result(columns[0]);
    ColumnViewer<TYPE_DECIMAL128> left(columns[1]);
    ColumnViewer<TYPE_DECIMAL128> right(columns[2]);
    const size_t num_rows = columns[0]->size();
    std::vector<uint32_t> null_rows;
    for (size_t row = 0; row < num_rows; ++row) {
        // A NULL operand is not an overflow: the arithmetic result is NULL for that reason.
        if (left.is_null(row) || right.is_null(row)) {
            continue;
        }
        // The native arithmetic yields NULL only when the int128 result overflows; a result that still fits
        // in int128 may still be outside the DECIMAL(p, s) range of the arithmetic result type.
        if (!result.is_null(row) &&
            !decimal_out_of_range(static_cast<int128_t>(result.value(row)), return_type.precision)) {
            continue;
        }
        if (mode == SparkEvalMode::ANSI) {
            // The native operator already dropped the overflowing value, so the left operand is the only value
            // left to report in that case; a precision overflow still has its exact result here.
            const int128_t value = result.is_null(row) ? static_cast<int128_t>(left.value(row))
                                                       : static_cast<int128_t>(result.value(row));
            return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE",
                         decimal_out_of_range_message(value, return_type.precision, return_type.scale));
        }
        // Spark returns NULL for the overflowing row in both ansi=false and try_* mode.
        if (!result.is_null(row)) {
            null_rows.push_back(static_cast<uint32_t>(row));
        }
    }
    // The widened native result is a DECIMAL128 column; it can be returned as is only when the FE also pinned
    // DECIMAL128 (the column and the pinned family must agree, see SparkDecimalColumnBuilder).
    if (null_rows.empty() && return_type.type == TYPE_DECIMAL128) {
        return columns[0];
    }
    return decimal_column_with_nulls(return_type.type, result, num_rows, null_rows, return_type.precision,
                                     return_type.scale);
}

StatusOr<ColumnPtr> SparkMathFunctions::decimal_div_check(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 3));
    const auto& return_type = context->get_return_type();
    ColumnViewer<TYPE_DECIMAL128> result(columns[0]);
    ColumnViewer<TYPE_DECIMAL128> left(columns[1]);
    ColumnViewer<TYPE_DECIMAL128> right(columns[2]);
    const size_t num_rows = columns[0]->size();
    std::vector<uint32_t> null_rows;
    for (size_t row = 0; row < num_rows; ++row) {
        // A NULL operand is not a divide-by-zero or an overflow, it just makes the result NULL.
        if (left.is_null(row) || right.is_null(row)) {
            continue;
        }
        if (right.value(row) == 0) {
            // The native DECIMAL division already yields NULL for a zero divisor.
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "DIVIDE_BY_ZERO", "Division by zero");
            }
            continue;
        }
        if (!result.is_null(row) &&
            !decimal_out_of_range(static_cast<int128_t>(result.value(row)), return_type.precision)) {
            continue;
        }
        if (mode == SparkEvalMode::ANSI) {
            const int128_t value = result.is_null(row) ? static_cast<int128_t>(left.value(row))
                                                       : static_cast<int128_t>(result.value(row));
            return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE",
                         decimal_out_of_range_message(value, return_type.precision, return_type.scale));
        }
        if (!result.is_null(row)) {
            null_rows.push_back(static_cast<uint32_t>(row));
        }
    }
    // See decimal_check: the widened native result is DECIMAL128 and only matches the pinned family when the FE
    // pinned DECIMAL128.
    if (null_rows.empty() && return_type.type == TYPE_DECIMAL128) {
        return columns[0];
    }
    return decimal_column_with_nulls(return_type.type, result, num_rows, null_rows, return_type.precision,
                                     return_type.scale);
}

StatusOr<ColumnPtr> SparkMathFunctions::decimal_add(FunctionContext* context, const Columns& columns) {
    return spark_decimal_arithmetic(context, columns, DecimalOp::ADD);
}

StatusOr<ColumnPtr> SparkMathFunctions::decimal_subtract(FunctionContext* context, const Columns& columns) {
    return spark_decimal_arithmetic(context, columns, DecimalOp::SUBTRACT);
}

StatusOr<ColumnPtr> SparkMathFunctions::decimal_multiply(FunctionContext* context, const Columns& columns) {
    return spark_decimal_arithmetic(context, columns, DecimalOp::MULTIPLY);
}

StatusOr<ColumnPtr> SparkMathFunctions::decimal_divide(FunctionContext* context, const Columns& columns) {
    return spark_decimal_arithmetic(context, columns, DecimalOp::DIVIDE);
}

template <LogicalType Type, LogicalType SourceType>
StatusOr<ColumnPtr> SparkMathFunctions::cast_integral(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 1));
    ColumnViewer<SourceType> source(columns[0]);
    const size_t num_rows = columns[0]->size();
    constexpr int64_t target_min = min_of<Type>();
    constexpr int64_t target_max = max_of<Type>();
    const char* source_name = type_name<SourceType>();
    const char* target_name = type_name<Type>();
    ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (source.is_null(row)) {
            builder.append_null();
            continue;
        }
        bool overflow = false;
        std::string text;
        int128_t value = 0;
        if constexpr (SourceType == TYPE_BIGINT) {
            value = static_cast<int128_t>(source.value(row));
            // The overflow test is mode-independent: ANSI raises on it, TRY returns NULL and LEGACY wraps.
            overflow = value < target_min || value > target_max;
            if (overflow) {
                text = std::to_string(static_cast<long long>(value));
            }
        } else if constexpr (SourceType == TYPE_DOUBLE || SourceType == TYPE_FLOAT) {
            const double input = static_cast<double>(source.value(row));
            // Same as above: TRY has to see the overflow to return NULL for that row, so it is not tested
            // against ANSI only.
            if (std::isnan(input)) {
                overflow = true;
            } else if (Type == TYPE_BIGINT) {
                constexpr double kTwoPow63 = 9223372036854775808.0;
                overflow = input > kTwoPow63 || input < -kTwoPow63;
            } else {
                // Spark (DoubleExactNumeric.toInt / castFractionToIntegralTypeCode) tests the truncated value:
                // floor(x) <= MAX && ceil(x) >= MIN. 2147483647.9 and -2147483648.9 therefore still cast
                // (to MAX and MIN); only a value whose integral part leaves the range overflows.
                overflow = std::floor(input) > static_cast<double>(target_max) ||
                           std::ceil(input) < static_cast<double>(target_min);
            }
            if (Type == TYPE_BIGINT) {
                value = static_cast<int128_t>(java_to_int64(input));
            } else {
                value = static_cast<int128_t>(java_to_int32(input));
            }
            if (overflow) {
                text = std::to_string(input);
            }
        } else {
            static_assert(SourceType == TYPE_DECIMAL128, "spark_cast_integral: unsupported source type");
            const int scale = decimal_column_scale<SourceType>(columns[0]);
            value = static_cast<int128_t>(source.value(row));
            if (scale > 0) {
                value = value / get_scale_factor<int128_t>(scale);
            }
            // The overflow test is mode-independent: ANSI raises on it, TRY returns NULL and LEGACY wraps.
            overflow = value < target_min || value > target_max;
            if (overflow) {
                text = std::to_string(static_cast<long long>(value));
            }
        }
        if (overflow) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "CAST_OVERFLOW", cast_overflow_message(text, source_name, target_name));
            }
            if (mode == SparkEvalMode::TRY) {
                builder.append_null();
                continue;
            }
        }
        builder.append(wrap_integral<Type>(value));
    }
    return builder.build(false);
}

// spark_cast_decimal<SourceType>(value, INT precision, INT scale, TINYINT eval_mode) -> DECIMAL128
// The explicit numeric -> DECIMAL cast of Spark (the FE routes the DECIMAL128, BIGINT and DOUBLE sources here;
// p > 38, string and the other sources still use the native cast): the source is rescaled to the target scale
// with HALF_UP and a value outside DECIMAL(p, s) is NULL in LEGACY/TRY and NUMERIC_VALUE_OUT_OF_RANGE in ANSI.
// DECIMAL128 and BIGINT rescale in int128; a DOUBLE goes through its Java decimal form (so 2.675 rounds to
// 2.68 instead of the binary 2.67499999...) and keeps NaN/Infinity NULL.
template <LogicalType SourceType>
StatusOr<ColumnPtr> SparkMathFunctions::cast_decimal(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 3));
    ColumnViewer<TYPE_INT> precision_arg(columns[1]);
    ColumnViewer<TYPE_INT> scale_arg(columns[2]);
    if (precision_arg.is_null(0) || scale_arg.is_null(0)) {
        return Status::InternalError("spark_cast_decimal: the precision and scale arguments must not be NULL");
    }
    const int precision = precision_arg.value(0);
    const int scale = scale_arg.value(0);
    if (precision < 1 || precision > decimal_precision_limit<int128_t> || scale < 0 || scale > precision) {
        return Status::InternalError("spark_cast_decimal: invalid Decimal precision/scale");
    }
    const size_t num_rows = columns[0]->size();
    // The FE overrides the registered DECIMAL128 return type with the cast target DECIMAL(p, s), so the column
    // has to use the target's concrete family (DECIMAL32/64/128), see SparkDecimalColumnBuilder.
    const auto& return_type = context->get_return_type();
    SparkDecimalColumnBuilder builder(return_type.type, num_rows, precision, scale);
    const int128_t limit = get_scale_factor<int128_t>(precision);

    if constexpr (SourceType == TYPE_DECIMAL128) {
        ColumnViewer<TYPE_DECIMAL128> viewer(columns[0]);
        const int value_scale = decimal_column_scale<TYPE_DECIMAL128>(columns[0]);
        // The bounds of the rescale depend only on the two scales (audit-b3-r7 P2).
        const SparkRescalePlan plan = make_spark_rescale_plan(value_scale, scale);
        for (size_t row = 0; row < num_rows; ++row) {
            if (viewer.is_null(row)) {
                builder.append_null();
                continue;
            }
            const int128_t value = static_cast<int128_t>(viewer.value(row));
            int128_t rescaled = 0;
            if (rescale_spark_decimal_int128(plan, value, &rescaled) && rescaled < limit && rescaled > -limit) {
                builder.append(rescaled);
                continue;
            }
            RETURN_IF_ERROR(spark_decimal_cast_overflow(context, mode, &builder,
                                                        spark_decimal_int128_text(value, value_scale), precision,
                                                        scale));
        }
    } else if constexpr (SourceType == TYPE_BIGINT) {
        // Whole-column path (audit-b3-r7 P2): a non-constant column into a DECIMAL32/64/128 slot.
        if (!columns[0]->is_constant() && !columns[0]->only_null()) {
            const IntegralArg<TYPE_BIGINT> arg = make_integral_arg<TYPE_BIGINT>(columns[0]);
            if (arg.ok && !arg.constant) {
                switch (return_type.type) {
                case TYPE_DECIMAL32:
                    if (precision > 9) {
                        break;
                    }
                    return cast_bigint_to_decimal_batch<TYPE_DECIMAL32>(context, mode, arg, num_rows, precision,
                                                                       scale);
                case TYPE_DECIMAL64:
                    if (precision > 18) {
                        break;
                    }
                    return cast_bigint_to_decimal_batch<TYPE_DECIMAL64>(context, mode, arg, num_rows, precision,
                                                                       scale);
                case TYPE_DECIMAL128:
                    if (precision > 38) {
                        break;
                    }
                    return cast_bigint_to_decimal_batch<TYPE_DECIMAL128>(context, mode, arg, num_rows, precision,
                                                                        scale);
                default:
                    break;
                }
            }
        }
        // Row-wise path for a constant argument (and any other shape): same semantics.
        ColumnViewer<TYPE_BIGINT> viewer(columns[0]);
        const SparkRescalePlan plan = make_spark_rescale_plan(0, scale);
        for (size_t row = 0; row < num_rows; ++row) {
            if (viewer.is_null(row)) {
                builder.append_null();
                continue;
            }
            const int128_t value = static_cast<int128_t>(viewer.value(row));
            int128_t rescaled = 0;
            if (rescale_spark_decimal_int128(plan, value, &rescaled) && rescaled < limit && rescaled > -limit) {
                builder.append(rescaled);
                continue;
            }
            RETURN_IF_ERROR(spark_decimal_cast_overflow(context, mode, &builder, LargeIntValue::to_string(value),
                                                        precision, scale));
        }
    } else {
        static_assert(SourceType == TYPE_DOUBLE, "spark_cast_decimal: unsupported source type");
        ColumnViewer<TYPE_DOUBLE> viewer(columns[0]);
        for (size_t row = 0; row < num_rows; ++row) {
            if (viewer.is_null(row)) {
                builder.append_null();
                continue;
            }
            const SparkDecimalText parsed = parse_spark_decimal_text(java_double_to_string(viewer.value(row)));
            if (!parsed.valid) {
                // Spark builds the Decimal from BigDecimal.valueOf(double), which throws for NaN/Infinity and
                // makes the cast NULL in both modes.
                builder.append_null();
                continue;
            }
            const std::string digits = rescale_spark_decimal_digits(parsed.digits, parsed.scale, scale);
            int128_t rescaled = 0;
            if (digits.size() <= static_cast<size_t>(precision) &&
                spark_decimal_digits_to_int128(digits, parsed.negative, &rescaled)) {
                builder.append(rescaled);
                continue;
            }
            RETURN_IF_ERROR(spark_decimal_cast_overflow(context, mode, &builder,
                                                        spark_decimal_text(parsed.digits, parsed.scale, parsed.negative),
                                                        precision, scale));
        }
    }
    return builder.build(false);
}

StatusOr<ColumnPtr> SparkMathFunctions::conv(FunctionContext* context, const Columns& columns) {
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, 3));
    ColumnViewer<TYPE_VARCHAR> value(columns[0]);
    ColumnViewer<TYPE_TINYINT> from_base(columns[1]);
    ColumnViewer<TYPE_TINYINT> to_base(columns[2]);
    const size_t num_rows = columns[0]->size();
    static constexpr char kDigits[] = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    ColumnBuilder<TYPE_VARCHAR> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (value.is_null(row) || from_base.is_null(row) || to_base.is_null(row)) {
            builder.append_null();
            continue;
        }
        const Slice input = value.value(row);
        const int from = from_base.value(row);
        const int to = to_base.value(row);
        // NumberConverter.convert: fromBase and |toBase| both have to be in [Character.MIN_RADIX,
        // Character.MAX_RADIX] = [2, 36]. |toBase| == 1 must be rejected here as well: the digit loop below
        // divides by the base and would never terminate (and run off the buffer) with a base of 1.
        if (from < 2 || from > 36 || to < -36 || to > 36 || (to > -2 && to < 2)) {
            builder.append_null();
            continue;
        }
        size_t begin = 0;
        size_t end = input.size;
        while (begin < end && static_cast<unsigned char>(input.data[begin]) <= 0x20) {
            ++begin;
        }
        while (end > begin && static_cast<unsigned char>(input.data[end - 1]) <= 0x20) {
            --end;
        }
        if (begin == end) {
            builder.append_null();
            continue;
        }
        // Same parsing rules as Spark's NumberConverter: only '-' is a sign (a leading '+' is an invalid
        // digit), a sign without digits is the value 0, and the first invalid digit ends the conversion
        // instead of rejecting it, so "12z" is 12 and "zz" is 0.
        bool negative = false;
        if (input.data[begin] == '-') {
            negative = true;
            ++begin;
        }
        unsigned __int128 accumulated = 0;
        bool overflow = false;
        for (size_t i = begin; i < end; ++i) {
            const unsigned char c = static_cast<unsigned char>(input.data[i]);
            int digit = -1;
            if (c >= '0' && c <= '9') {
                digit = c - '0';
            } else if (c >= 'a' && c <= 'z') {
                digit = c - 'a' + 10;
            } else if (c >= 'A' && c <= 'Z') {
                digit = c - 'A' + 10;
            }
            if (digit < 0 || digit >= from) {
                break;
            }
            accumulated = accumulated * static_cast<unsigned __int128>(from) + static_cast<unsigned __int128>(digit);
            if (accumulated > static_cast<unsigned __int128>(std::numeric_limits<uint64_t>::max())) {
                overflow = true;
                break;
            }
        }
        if (overflow) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "ARITHMETIC_OVERFLOW", "overflow");
            }
            if (mode == SparkEvalMode::TRY) {
                builder.append_null();
                continue;
            }
            accumulated = static_cast<unsigned __int128>(std::numeric_limits<uint64_t>::max());
        }
        // Same post-processing as NumberConverter.convert: a negative input with a positive toBase becomes
        // the two's complement of its unsigned 64-bit value (or -1, i.e. UINT64_MAX, when that value
        // overflowed), and a negative toBase only prints the sign when the value itself is negative.
        uint64_t digits = static_cast<uint64_t>(accumulated);
        if (negative && to > 0) {
            digits = static_cast<int64_t>(digits) < 0 ? std::numeric_limits<uint64_t>::max() : 0 - digits;
        }
        if (to < 0 && static_cast<int64_t>(digits) < 0) {
            digits = 0 - digits;
            negative = true;
        }
        const int base = to < 0 ? -to : to;
        char buffer[80];
        size_t pos = sizeof(buffer);
        if (digits == 0) {
            buffer[--pos] = '0';
        } else {
            while (digits != 0) {
                buffer[--pos] = kDigits[digits % static_cast<uint64_t>(base)];
                digits /= static_cast<uint64_t>(base);
            }
        }
        std::string result;
        if (negative && to < 0) {
            result.push_back('-');
        }
        result.append(buffer + pos, sizeof(buffer) - pos);
        builder.append(Slice(result));
    }
    return builder.build(false);
}

namespace {

// The constant TINYINT rounding mode argument of the batch 9 kernels (spark_rounding.h).
StatusOr<SparkRoundingMode> spark_rounding_mode(const Columns& columns, size_t index, const char* function) {
    if (index >= columns.size() || !columns[index]->is_constant()) {
        return Status::InternalError(std::string(function) + ": the rounding mode argument must be a constant");
    }
    ColumnViewer<TYPE_TINYINT> viewer(columns[index]);
    SparkRoundingMode mode;
    if (viewer.is_null(0) || !parse_spark_rounding_mode(viewer.value(0), &mode)) {
        return Status::InternalError(std::string(function) + ": invalid rounding mode argument");
    }
    return mode;
}

// The Java decimal form of a DOUBLE (Double.toString, the digits of the JVM selected by the digit mode) as
// significant digits without leading zeros (empty for zero), the number of fractional digits and the sign.
struct SparkDoubleDigits {
    std::string digits;
    int64_t scale = 0;
    bool negative = false;
};

SparkDoubleDigits spark_double_digits(double value, DigitMode digit_mode) {
    SparkDoubleDigits out;
    JavaDecimalDigits java;
    java_double_digits(value, digit_mode, &java);
    out.negative = java.negative;
    std::string digits(java.digits, static_cast<size_t>(java.n_digits));
    const size_t first = digits.find_first_not_of('0');
    if (first == std::string::npos) {
        return out;
    }
    // value = 0.d1 d2 ... dn * 10^dec_exponent: n - dec_exponent fractional digits
    out.scale = static_cast<int64_t>(java.n_digits) - java.dec_exponent;
    out.digits = digits.substr(first);
    // trailing zeros of the digit string do not change the value; keep them, the scale accounts for them
    return out;
}

} // namespace

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_round(FunctionContext* context, const Columns& columns) {
    // spark_round(value, scale, eval_mode) is HALF_UP (round); the batch 9 form spark_round(value, scale, mode,
    // eval_mode) takes the rounding mode (bround is HALF_EVEN). The eval_mode stays the last argument.
    const bool with_mode = columns.size() == 4;
    ASSIGN_OR_RETURN(SparkEvalMode mode, spark_eval_mode(context, columns, with_mode ? 3 : 2));
    SparkRoundingMode rounding = SparkRoundingMode::HALF_UP;
    if (with_mode) {
        ASSIGN_OR_RETURN(rounding, spark_rounding_mode(columns, 2, "spark_round"));
    }
    ColumnViewer<Type> value(columns[0]);
    ColumnViewer<TYPE_INT> scale(columns[1]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (value.is_null(row) || scale.is_null(row)) {
            builder.append_null();
            continue;
        }
        const int64_t shift = -static_cast<int64_t>(scale.value(row));
        if (shift <= 0) {
            builder.append(value.value(row));
            continue;
        }
        int128_t rounded = 0;
        if (shift <= 38) {
            const int128_t factor = get_scale_factor<int128_t>(static_cast<int>(shift));
            const int128_t input = static_cast<int128_t>(value.value(row));
            int128_t quotient = input / factor;
            const int128_t remainder = input % factor;
            quotient += spark_rounding_step(quotient, remainder, factor, rounding);
            rounded = quotient * factor;
        }
        if (rounded < static_cast<int128_t>(min_of<Type>()) || rounded > static_cast<int128_t>(max_of<Type>())) {
            if (mode == SparkEvalMode::ANSI) {
                return raise(context, "ARITHMETIC_OVERFLOW", "overflow");
            }
            if (mode == SparkEvalMode::TRY) {
                builder.append_null();
                continue;
            }
            builder.append(wrap_integral<Type>(rounded));
            continue;
        }
        builder.append(static_cast<RunTimeCppType<Type>>(rounded));
    }
    return builder.build(false);
}

// spark_decimal_round(DECIMAL128 value, INT scale, TINYINT mode, TINYINT error_style) -> DECIMAL(p, s) (batch 9,
// R1): Spark's RoundBase of a DECIMAL, i.e. Decimal.toPrecision with the rounding mode, for round, bround and
// ceil/floor with a scale. The FE pins the result type DECIMAL(p, s) (RoundBase.dataType); the value is rounded
// exactly in int128 to the scale argument and written at the result scale: a scale at or above the value's scale
// keeps the value, a negative scale rounds to tens, hundreds, ... The RoundBase type leaves room for the one extra
// integer digit, so only a type bounded at 38 digits can be too narrow; such a result raises in every mode, as in
// Spark (b9/spark-expected.md section 4, T3: ceil/round/bround of the 38 digit 99...9 to -1). The constant error_style
// selects the error of the Spark version: 0 is 3.5.2 [DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision 39
// exceeds max precision 38, 1 is 4.2.0 [NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION] The ... rounded half up from
// ... cannot be represented as Decimal(38, 0). (batch 9 revision, Q3)
StatusOr<ColumnPtr> SparkMathFunctions::spark_decimal_round(FunctionContext* context, const Columns& columns) {
    RETURN_IF_ERROR(check_spark_decimal_return_type(context, "spark_decimal_round"));
    ASSIGN_OR_RETURN(SparkRoundingMode rounding, spark_rounding_mode(columns, 2, "spark_decimal_round"));
    if (columns.size() != 4 || !columns[3]->is_constant()) {
        return Status::InternalError("spark_decimal_round: the error style argument must be a constant");
    }
    ColumnViewer<TYPE_TINYINT> style_arg(columns[3]);
    if (style_arg.is_null(0) || (style_arg.value(0) != 0 && style_arg.value(0) != 1)) {
        return Status::InternalError("spark_decimal_round: invalid error style argument");
    }
    const bool spark42_error = style_arg.value(0) == 1;
    const auto& return_type = context->get_return_type();
    const size_t num_rows = columns[0]->size();
    SparkDecimalColumnBuilder builder(return_type.type, num_rows, return_type.precision, return_type.scale);
    if (columns[0]->only_null()) {
        for (size_t row = 0; row < num_rows; ++row) {
            builder.append_null();
        }
        return builder.build(false);
    }
    ColumnViewer<TYPE_DECIMAL128> value(columns[0]);
    ColumnViewer<TYPE_INT> scale(columns[1]);
    const int64_t value_scale = decimal_column_scale<TYPE_DECIMAL128>(columns[0]);
    const int64_t result_scale = return_type.scale;
    const int128_t limit = get_scale_factor<int128_t>(return_type.precision);
    for (size_t row = 0; row < num_rows; ++row) {
        if (value.is_null(row) || scale.is_null(row)) {
            builder.append_null();
            continue;
        }
        int128_t unscaled = static_cast<int128_t>(value.value(row));
        int64_t current = value_scale;
        // round to the scale argument when it drops digits, then express the value at the result scale
        const int64_t target = scale.value(row);
        if (target < current) {
            unscaled = spark_round_unscaled(unscaled, current - target, rounding);
            current = target;
        }
        if (result_scale < current) {
            // a result type narrower than the scale argument (not a type the FE pins): round once more
            unscaled = spark_round_unscaled(unscaled, current - result_scale, rounding);
            current = result_scale;
        }
        bool fits = true;
        const int64_t up = result_scale - current;
        int128_t result = unscaled;
        if (unscaled != 0 && up > 0) {
            if (up > decimal_precision_limit<int128_t>) {
                fits = false;
            } else {
                fits = !__builtin_mul_overflow(unscaled, get_scale_factor<int128_t>(static_cast<int>(up)), &result);
            }
        }
        if (!fits || result >= limit || result <= -limit) {
            // the rounded value: the digits of `unscaled` followed by `up` zeros, at the result scale
            std::string digits = LargeIntValue::to_string(unscaled);
            const bool negative = !digits.empty() && digits[0] == '-';
            if (negative) {
                digits = digits.substr(1);
            }
            if (up > 0) {
                digits.append(static_cast<size_t>(up), '0');
            }
            const int64_t precision = static_cast<int64_t>(digits.size()) < result_scale + 1
                                              ? result_scale + 1
                                              : static_cast<int64_t>(digits.size());
            if (spark42_error) {
                return raise(context, "NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION",
                             "The " + spark_decimal_text(digits, static_cast<int>(result_scale), negative) +
                                     " rounded half up from " +
                                     spark_decimal_int128_text(static_cast<int128_t>(value.value(row)),
                                                               static_cast<int>(value_scale)) +
                                     " cannot be represented as Decimal(" + std::to_string(return_type.precision) +
                                     ", " + std::to_string(return_type.scale) + ").");
            }
            return raise(context, "DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION",
                         "Decimal precision " + std::to_string(precision) + " exceeds max precision " +
                                 std::to_string(decimal_precision_limit<int128_t>));
        }
        builder.append(result);
    }
    return builder.build(false);
}

// spark_double_round<DOUBLE|FLOAT>(value, INT scale, TINYINT mode, TINYINT digit_mode) -> the argument type (batch 9,
// R1): Spark's RoundBase of a DOUBLE/FLOAT, BigDecimal(value).setScale(scale, mode).toDouble/.toFloat. The decimal
// form is Double.toString of the value (a FLOAT is widened to DOUBLE first, so 1.15f is 1.149999976158142 and rounds
// to 1.1), with the digits of the JVM the digit mode names; NaN and +/-Infinity are returned unchanged. A scale at
// or above the scale of that form keeps the value (the decimal form reads back as the same value); a zero result is
// +0.0, as the BigDecimal has no sign of zero. The text of the rounded value is read back with strtod/strtof
// (correctly rounded; digits and an exponent only, so the locale's decimal point does not matter).
template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_double_round(FunctionContext* context, const Columns& columns) {
    using T = RunTimeCppType<Type>;
    static_assert(Type == TYPE_DOUBLE || Type == TYPE_FLOAT, "spark_double_round: DOUBLE or FLOAT");
    ASSIGN_OR_RETURN(SparkRoundingMode rounding, spark_rounding_mode(columns, 2, "spark_double_round"));
    if (!columns[3]->is_constant()) {
        return Status::InternalError("spark_double_round: the digit mode argument must be a constant");
    }
    ColumnViewer<TYPE_TINYINT> digit_arg(columns[3]);
    DigitMode digit_mode;
    if (digit_arg.is_null(0) || !parse_digit_mode(digit_arg.value(0), &digit_mode)) {
        return Status::InternalError("spark_double_round: invalid digit mode argument");
    }
    ColumnViewer<Type> value(columns[0]);
    ColumnViewer<TYPE_INT> scale(columns[1]);
    const size_t num_rows = columns[0]->size();
    ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (value.is_null(row) || scale.is_null(row)) {
            builder.append_null();
            continue;
        }
        const T input = value.value(row);
        const double widened = static_cast<double>(input);
        if (std::isnan(widened) || std::isinf(widened)) {
            builder.append(input);
            continue;
        }
        const int64_t target = scale.value(row);
        const SparkDoubleDigits parsed = spark_double_digits(widened, digit_mode);
        if (parsed.digits.empty()) {
            builder.append(T(0));
            continue;
        }
        if (target >= parsed.scale) {
            builder.append(input);
            continue;
        }
        const std::string rounded =
                spark_round_decimal_digits(parsed.digits, parsed.scale, target, parsed.negative, rounding);
        if (rounded.empty()) {
            builder.append(T(0));
            continue;
        }
        std::string text;
        if (parsed.negative) {
            text.push_back('-');
        }
        text += rounded;
        text.push_back('e');
        text += std::to_string(-target);
        if constexpr (Type == TYPE_DOUBLE) {
            builder.append(std::strtod(text.c_str(), nullptr));
        } else {
            builder.append(std::strtof(text.c_str(), nullptr));
        }
    }
    return builder.build(false);
}

template StatusOr<ColumnPtr> SparkMathFunctions::spark_add<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_add<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_add<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_add<TYPE_BIGINT>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_subtract<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_subtract<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_subtract<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_subtract<TYPE_BIGINT>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_multiply<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_multiply<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_multiply<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_multiply<TYPE_BIGINT>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_negate<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_negate<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_negate<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_negate<TYPE_BIGINT>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_abs<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_abs<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_abs<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_abs<TYPE_BIGINT>(FunctionContext*, const Columns&);

namespace {

// Spark's ordering of a FLOAT/DOUBLE value (SQLOrderingUtil.compareDoubles/compareFloats): -0.0 equals 0.0, NaN
// equals NaN and is greater than any other value.
template <typename T>
int spark_floating_compare(T x, T y) {
    if (x == y) {
        return 0;
    }
    const bool x_nan = std::isnan(x);
    const bool y_nan = std::isnan(y);
    if (x_nan || y_nan) {
        return x_nan == y_nan ? 0 : (x_nan ? 1 : -1);
    }
    return x < y ? -1 : 1;
}

template <LogicalType Type, bool Greatest>
StatusOr<ColumnPtr> spark_floating_greatest_least(const Columns& columns) {
    static_assert(Type == TYPE_FLOAT || Type == TYPE_DOUBLE, "greatest/least of a FLOAT or a DOUBLE");
    using CppType = RunTimeCppType<Type>;
    if (columns.empty()) {
        return Status::InvalidArgument(Greatest ? "spark_greatest requires at least one argument"
                                                : "spark_least requires at least one argument");
    }
    const size_t num_rows = columns[0]->size();
    std::vector<ColumnViewer<Type>> viewers;
    viewers.reserve(columns.size());
    for (const ColumnPtr& column : columns) {
        viewers.emplace_back(column);
    }
    ColumnBuilder<Type> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        bool found = false;
        CppType best{};
        for (const ColumnViewer<Type>& viewer : viewers) {
            if (viewer.is_null(row)) {
                continue;
            }
            const CppType value = viewer.value(row);
            if (!found) {
                best = value;
                found = true;
                continue;
            }
            const int order = spark_floating_compare(value, best);
            if (Greatest ? order > 0 : order < 0) {
                best = value;
            }
        }
        if (found) {
            builder.append(best);
        } else {
            builder.append_null();
        }
    }
    return builder.build(ColumnHelper::is_all_const(columns));
}

} // namespace

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_greatest(FunctionContext* context, const Columns& columns) {
    return spark_floating_greatest_least<Type, true>(columns);
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_least(FunctionContext* context, const Columns& columns) {
    return spark_floating_greatest_least<Type, false>(columns);
}

StatusOr<ColumnPtr> SparkMathFunctions::spark_double_to_float(FunctionContext* context, const Columns& columns) {
    if (columns.size() != 1) {
        return Status::InvalidArgument("spark_double_to_float requires 1 argument");
    }
    const size_t num_rows = columns[0]->size();
    ColumnViewer<TYPE_DOUBLE> values(columns[0]);
    ColumnBuilder<TYPE_FLOAT> builder(static_cast<int32_t>(num_rows));
    for (size_t row = 0; row < num_rows; ++row) {
        if (values.is_null(row)) {
            builder.append_null();
            continue;
        }
        // Java's d2f: round to nearest even, an out of range value becomes an infinity, NaN stays NaN
        builder.append(static_cast<float>(values.value(row)));
    }
    return builder.build(ColumnHelper::is_all_const(columns));
}

namespace {

// The BIGINT key of a FLOAT/DOUBLE value: the bits of the value widened to DOUBLE (exact, and distinct values stay
// distinct), with every NaN the canonical NaN and, when NormalizeZero, -0.0 as 0.0.
template <bool NormalizeZero, typename T>
int64_t spark_floating_key_bits(T value) {
    double widened = static_cast<double>(value);
    if (std::isnan(widened)) {
        widened = std::numeric_limits<double>::quiet_NaN();
    } else if (NormalizeZero && widened == 0.0) {
        widened = 0.0;
    }
    int64_t bits;
    std::memcpy(&bits, &widened, sizeof(bits));
    return bits;
}

template <LogicalType Type, LogicalType ResultType, typename Fn>
StatusOr<ColumnPtr> spark_floating_unary(const Columns& columns, const char* name, Fn fn) {
    static_assert(Type == TYPE_FLOAT || Type == TYPE_DOUBLE, "a FLOAT or a DOUBLE argument");
    if (columns.size() != 1) {
        return Status::InvalidArgument(std::string(name) + " requires 1 argument");
    }
    const ColumnPtr& input = columns[0];
    const size_t num_rows = input->size();
    if (input->only_null()) {
        return ColumnHelper::create_const_null_column(num_rows);
    }
    if (input->is_constant()) {
        ColumnViewer<Type> viewer(input);
        ColumnBuilder<ResultType> builder(1);
        builder.append(fn(viewer.value(0)));
        return ConstColumn::create(builder.build(false), num_rows);
    }
    // a vectorizable loop over the data column; the null flags of a nullable input are shared, not copied
    const Column* data = ColumnHelper::get_data_column(input.get());
    const auto& values = down_cast<const RunTimeColumnType<Type>*>(data)->immutable_data();
    auto result = RunTimeColumnType<ResultType>::create();
    result->resize_uninitialized(num_rows);
    auto* out = result->get_data().data();
    for (size_t row = 0; row < num_rows; ++row) {
        out[row] = fn(values[row]);
    }
    if (input->is_nullable()) {
        const auto* nullable = down_cast<const NullableColumn*>(input.get());
        return ColumnPtr(NullableColumn::create(std::move(result), NullColumn::create(*nullable->null_column())));
    }
    return ColumnPtr(std::move(result));
}

} // namespace

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_normalize_floating(FunctionContext* context, const Columns& columns) {
    using CppType = RunTimeCppType<Type>;
    return spark_floating_unary<Type, Type>(columns, "spark_normalize_floating",
                                            [](CppType value) { return spark_kernels::normalize_floating(value); });
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_float_key(FunctionContext* context, const Columns& columns) {
    using CppType = RunTimeCppType<Type>;
    return spark_floating_unary<Type, TYPE_BIGINT>(columns, "spark_float_key",
                                                   [](CppType value) { return spark_floating_key_bits<true>(value); });
}

template <LogicalType Type>
StatusOr<ColumnPtr> SparkMathFunctions::spark_float_naaj_key(FunctionContext* context, const Columns& columns) {
    using CppType = RunTimeCppType<Type>;
    return spark_floating_unary<Type, TYPE_BIGINT>(columns, "spark_float_naaj_key",
                                                   [](CppType value) { return spark_floating_key_bits<false>(value); });
}

template StatusOr<ColumnPtr> SparkMathFunctions::spark_normalize_floating<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_normalize_floating<TYPE_DOUBLE>(FunctionContext*,
                                                                                      const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_float_key<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_float_key<TYPE_DOUBLE>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_float_naaj_key<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_float_naaj_key<TYPE_DOUBLE>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_greatest<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_greatest<TYPE_DOUBLE>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_least<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_least<TYPE_DOUBLE>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_BIGINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_DOUBLE>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_DECIMAL32>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_DECIMAL64>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_remainder<TYPE_DECIMAL128>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_BIGINT>(FunctionContext*,
                                                                                         const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_BIGINT>(FunctionContext*,
                                                                                          const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_INT, TYPE_BIGINT>(FunctionContext*,
                                                                                     const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_BIGINT>(FunctionContext*,
                                                                                        const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DOUBLE>(FunctionContext*,
                                                                                         const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_DOUBLE>(FunctionContext*,
                                                                                          const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DOUBLE>(FunctionContext*,
                                                                                     const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_DOUBLE>(FunctionContext*,
                                                                                        const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_FLOAT>(FunctionContext*,
                                                                                        const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_FLOAT>(FunctionContext*,
                                                                                         const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_INT, TYPE_FLOAT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_FLOAT>(FunctionContext*,
                                                                                       const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_TINYINT, TYPE_DECIMAL128>(FunctionContext*,
                                                                                             const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_SMALLINT, TYPE_DECIMAL128>(FunctionContext*,
                                                                                              const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_INT, TYPE_DECIMAL128>(FunctionContext*,
                                                                                         const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_integral<TYPE_BIGINT, TYPE_DECIMAL128>(FunctionContext*,
                                                                                            const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::cast_decimal<TYPE_DECIMAL128>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_decimal<TYPE_BIGINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::cast_decimal<TYPE_DOUBLE>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_round<TYPE_TINYINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_round<TYPE_SMALLINT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_round<TYPE_INT>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_round<TYPE_BIGINT>(FunctionContext*, const Columns&);

template StatusOr<ColumnPtr> SparkMathFunctions::spark_double_round<TYPE_DOUBLE>(FunctionContext*, const Columns&);
template StatusOr<ColumnPtr> SparkMathFunctions::spark_double_round<TYPE_FLOAT>(FunctionContext*, const Columns&);

} // namespace starrocks

#include "gen_cpp/opcode/SparkMathFunctions.inc"
