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

package com.starrocks.connector.parser.spark.function;

import com.google.common.collect.ImmutableSet;
import com.starrocks.catalog.FunctionSet;

/**
 * Name lists of the Spark dialect functions that native frontend code consults (phase 2 batch 5a, F4b).
 */
public final class SparkFunctionNames {
    private SparkFunctionNames() {
    }

    // Spark's DECIMAL + - * / checks: a NULL operand may still be a division by zero
    // (spark_decimal_div_check raises DIVIDE_BY_ZERO in ANSI mode even when the native division
    // folded the result to NULL), so the optimizer must not fold the call to NULL with the
    // NULL argument shortcut (measured ansi_an_48/ansi_err_09, 1.0 / 0 and 1.5 / 0)
    public static final ImmutableSet<String> NULL_ARG_NO_FOLD =
            ImmutableSet.of(FunctionSet.SPARK_DECIMAL_CHECK, FunctionSet.SPARK_DECIMAL_DIV_CHECK);
}
