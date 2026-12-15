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

    // The rounding kernels of batch 9 (R1, batch9-l2-l5.md section 2): spark_decimal_round(DECIMAL128 value, INT scale,
    // TINYINT mode) returns the RoundBase type the rewrite pins on the call; spark_double_round(DOUBLE|FLOAT value,
    // INT scale, TINYINT mode, TINYINT digit_mode) rounds the Java decimal form and keeps the argument type. Neither
    // raises (an out of range DECIMAL is NULL), so neither is a SparkRaisingFunctions entry.
    public static final String SPARK_DECIMAL_ROUND = "spark_decimal_round";
    public static final String SPARK_DOUBLE_ROUND = "spark_double_round";

    // Spark's DECIMAL + - * / checks: a NULL operand may still be a division by zero
    // (spark_decimal_div_check raises DIVIDE_BY_ZERO in ANSI mode even when the native division
    // folded the result to NULL), so the optimizer must not fold the call to NULL with the
    // NULL argument shortcut (measured ansi_an_48/ansi_err_09, 1.0 / 0 and 1.5 / 0)
    public static final ImmutableSet<String> NULL_ARG_NO_FOLD =
            ImmutableSet.of(FunctionSet.SPARK_DECIMAL_CHECK, FunctionSet.SPARK_DECIMAL_DIV_CHECK,
                    // batch 18 (M2, S4): Spark's greatest/least skip a NULL argument, greatest(NULL, 0.0) is 0.0
                    FunctionSet.SPARK_GREATEST, FunctionSet.SPARK_LEAST);

    // The Spark string functions that may be evaluated on the dictionary of a low cardinality column, like the
    // native upper and lower of FunctionSet#couldApplyDictOptimizationFunctions: a deterministic value to value
    // mapping that never raises (audit-plan-impact.md). The V1 rewrite (AddDecodeNodeForDictStringRule) reads the
    // Function flag set from this list, the V2 rewrite (DecodeCollector) reads SparkDialectHooks.
    // spark_split_part (like the native split_part) raises only for a part number of 0; the dictionary rewrite needs
    // the other arguments to be constants, and a constant 0 is rejected when the statement is analyzed
    // (audit-plan-fixes-c.md C5).
    public static final ImmutableSet<String> DICT_OPTIMIZE =
            ImmutableSet.of(FunctionSet.SPARK_UPPER, FunctionSet.SPARK_LOWER, "spark_split_part");

    // The aggregates of SparkAggregateBuiltins are internal targets of the Spark rewrite, so they get no agg_state
    // combinator (_state, _merge, _union, _combine, _if): FunctionSet#UNSUPPORTED_AGG_STATE_FUNCTIONS includes this
    // list. Their pseudo intermediate or return types (ANY_STRUCT, ANY_ELEMENT) cannot be resolved for a combinator:
    // a registered one failed the native call spark_collect_list_state(x) with an IllegalStateException.
    public static final ImmutableSet<String> AGGREGATES_WITHOUT_AGG_STATE =
            ImmutableSet.of(FunctionSet.SPARK_COLLECT_LIST, FunctionSet.SPARK_COLLECT_SET, FunctionSet.SPARK_AVG,
                    FunctionSet.SPARK_SUM, FunctionSet.SPARK_PERCENTILE_APPROX, FunctionSet.SPARK_MAX,
                    FunctionSet.SPARK_MIN);
}
