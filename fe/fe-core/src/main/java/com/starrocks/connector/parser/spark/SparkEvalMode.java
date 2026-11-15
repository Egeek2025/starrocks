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

package com.starrocks.connector.parser.spark;

/**
 * Phase 2 batch 3 (T3): the {@code eval_mode} constant of the Spark error-variant functions. It is the last
 * argument of every {@code spark_*} function the analyzer generates for arithmetic, casts, the aggregates and the
 * {@code try_*} family ({@code be/src/exprs/spark_errors.h} has the same values).
 *
 * <p>The value is written into the analyzed expression, so a view keeps the semantics of the session that created
 * it and the backend never reads a {@code spark_*} variable.
 */
public enum SparkEvalMode {
    /** Spark's non-ANSI behaviour: wrap on overflow, NULL on an invalid cast or a division by zero. */
    LEGACY(0),
    /** Spark's ANSI behaviour: raise the error class of the function. */
    ANSI(1),
    /** The {@code try_*} behaviour: NULL for the row that raises. */
    TRY(2);

    private final int code;

    SparkEvalMode(int code) {
        this.code = code;
    }

    /** The TINYINT value of the last function argument. */
    public int code() {
        return code;
    }
}
