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

import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.Call;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.IntegerType;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.sparkFn;

/**
 * Phase 2 batch 13 (batch13-p0-functions.md): the Spark functions {@code to_json}, {@code format_number},
 * {@code encode} and {@code map_from_entries} run on the backend functions {@code spark_to_json},
 * {@code spark_format_number}, {@code spark_encode} and {@code spark_map_from_entries}, in the Spark dialect only. The
 * default dialect keeps its own {@code to_json} (the JSON type) and has none of the other three names.
 *
 * <p>The expected values are the measured Spark 3.5.2 and 4.2.0 outputs of
 * {@code tools/spark-compat/diff/probes/p0_functions.sql} (research/evidence-p0). The functions whose result depends
 * on the Java runtime of the Spark version take its version mode as a constant last argument (0 = Spark 3.5 on Java
 * 17, 1 = Spark 4.2 on Java 21, {@link SparkSemantics#digitMode()}): {@code encode} here, from the parse time snapshot;
 * {@code to_json} and {@code format_number} in {@link SparkFunctionRewriter}, which also checks and casts their
 * argument types once they are known. A view keeps the mode it was created with.
 */
final class SparkP0Functions {
    private SparkP0Functions() {
    }

    static void registerAll() {
        register("to_json", SparkP0Functions::toJson);
        register("format_number", SparkP0Functions::formatNumber);
        register("encode", SparkP0Functions::encode);
        register("map_from_entries", SparkP0Functions::mapFromEntries);
        register("map_from_arrays", SparkP0Functions::mapFromArrays);
    }

    /** The constant version mode argument of the statement being parsed. */
    static IntLiteral versionMode(SparkSemantics semantics) {
        return new IntLiteral(semantics.digitMode().code(), IntegerType.TINYINT);
    }

    // to_json(struct | map | array): the analysis checks the type and appends the version mode
    private static Expr toJson(Call c) {
        if (c.size() == 2) {
            // Spark's options map (timestampFormat, ignoreNullFields, ...) changes the text, so it is refused rather
            // than ignored
            return c.unsupported("to_json options are not supported in the Spark dialect");
        }
        if (c.size() != 1) {
            return c.unsupported("to_json expects 1 or 2 arguments");
        }
        return sparkFn(FunctionSet.SPARK_TO_JSON, Lists.newArrayList(c.arg(0)), c.pos());
    }

    // format_number(x, d | pattern): the analysis casts both arguments and appends the version mode
    private static Expr formatNumber(Call c) {
        if (c.size() != 2) {
            return c.unsupported("format_number expects 2 arguments");
        }
        return sparkFn(FunctionSet.SPARK_FORMAT_NUMBER, Lists.newArrayList(c.arg(0), c.arg(1)), c.pos());
    }

    // encode(str, charset): the string argument is implicitly cast to VARCHAR by the function resolution, as Spark
    // casts it (encode(12, 'utf-8') is 3132 in both)
    private static Expr encode(Call c) {
        if (c.size() != 2) {
            return c.unsupported("encode expects 2 arguments");
        }
        return fn(FunctionSet.SPARK_ENCODE, c.arg(0), c.arg(1), versionMode(SparkSemantics.current()));
    }

    // map_from_entries(array<struct<k, v>>): the return type MAP<k, v> is deduced by SparkMapFromEntriesDeduce. Batch 15
    // (batch15-leftovers.md 1.3): the version mode follows, because Spark 4.2 normalizes a -0.0 key of a FLOAT or
    // DOUBLE map to 0.0 and Spark 3.5 keeps it (b15_mfe_zero_size, b15_mfe_neg_zero_string); a view keeps the mode it
    // was created with, and a view of batch 13, without it, runs the 3.5 rule
    private static Expr mapFromEntries(Call c) {
        if (c.size() != 1) {
            return c.unsupported("map_from_entries expects 1 argument");
        }
        return fn(FunctionSet.SPARK_MAP_FROM_ENTRIES, c.arg(0), versionMode(SparkSemantics.current()));
    }

    // map_from_arrays(keys, values): batch 16 (batch16-leftovers.md 1.3). The native map_from_arrays keeps the last of
    // a repeated key and accepts a NULL key; Spark raises DUPLICATED_MAP_KEY (b16_mfa_int_dup) and NULL_MAP_KEY. The
    // backend function shares the key checks of map_from_entries and takes the version mode (Spark 4.2 compares a -0.0
    // key as 0.0, b16_mfa_literal_key) and false: the keys are kept as written (SparkMapFromArraysDeduce types it)
    private static Expr mapFromArrays(Call c) {
        if (c.size() != 2) {
            return c.unsupported("map_from_arrays expects 2 arguments");
        }
        return fn(FunctionSet.SPARK_MAP_FROM_ARRAYS, c.arg(0), c.arg(1), versionMode(SparkSemantics.current()),
                new BoolLiteral(false));
    }
}
