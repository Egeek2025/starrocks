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

#pragma once

#include <cstddef>
#include <string>
#include <vector>

#include "exprs/function_context.h"

namespace starrocks {

// One error that FunctionContext::set_error() recorded while a suppression was active.
struct SuppressedFunctionContextError {
    FunctionContext* context = nullptr;
    std::string message;
    bool is_udf = false;
};

// Thread-local state of the active guards. Both are defined here, in the Spark file: the only change in the
// native FunctionContext::set_error() is the one-line hook below, which asks whether a guard is open.
inline thread_local int spark_error_suppression_depth = 0;
inline thread_local std::vector<SuppressedFunctionContextError> spark_suppressed_errors;

// The hook called at the top of FunctionContext::set_error(). Returns true when a guard is open, in which case
// the error has been recorded for that guard instead of being latched on the context (and, through it, on the
// RuntimeState). Returns false otherwise, leaving the native behavior untouched.
inline bool spark_suppress_function_context_error(FunctionContext* context, const char* error_msg, bool is_udf) {
    if (spark_error_suppression_depth <= 0) {
        return false;
    }
    spark_suppressed_errors.push_back({context, std::string(error_msg), is_udf});
    return true;
}

// Speculative evaluation guard (phase 2 batch 4, N26 item 5).
//
// The conditional expressions evaluate eagerly first and fall back to the row-selective (lazy) path when the
// eager attempt reports a row-level Spark error: a row the operator does not select may be responsible, and the
// error must not stay latched on the context or on the RuntimeState. While a guard is alive,
// FunctionContext::set_error() records the message in the thread-local buffer above instead of latching it. The
// caller then either discards the records (it recomputes the chunk lazily, which latches whatever is real) or
// replays them (the eager result is kept, or a genuine error is returned, preserving the previous behavior).
// Guards nest: records replayed by an inner guard enter the buffer of the enclosing one.
class FunctionContextErrorSuppression {
public:
    FunctionContextErrorSuppression() : _start(spark_suppressed_errors.size()) { ++spark_error_suppression_depth; }
    ~FunctionContextErrorSuppression() {
        if (_finished) {
            return;
        }
        --spark_error_suppression_depth;
        spark_suppressed_errors.resize(_start);
    }
    FunctionContextErrorSuppression(const FunctionContextErrorSuppression&) = delete;
    FunctionContextErrorSuppression& operator=(const FunctionContextErrorSuppression&) = delete;

    // Ends the suppression and returns the errors recorded since construction. Call at most once.
    std::vector<SuppressedFunctionContextError> finish() {
        _finished = true;
        --spark_error_suppression_depth;
        std::vector<SuppressedFunctionContextError> recorded(spark_suppressed_errors.begin() + _start,
                                                             spark_suppressed_errors.end());
        spark_suppressed_errors.resize(_start);
        return recorded;
    }

private:
    size_t _start = 0;
    bool _finished = false;
};

// Replays recorded errors through the public set_error(), which respects an enclosing suppression.
inline void replay_suppressed_function_context_errors(const std::vector<SuppressedFunctionContextError>& errors) {
    for (const auto& error : errors) {
        if (error.context != nullptr) {
            error.context->set_error(error.message.c_str(), error.is_udf);
        }
    }
}

} // namespace starrocks
