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

import com.starrocks.connector.parser.spark.SparkTypeNames;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.type.ArrayType;
import com.starrocks.type.MapType;
import com.starrocks.type.Type;

import java.util.Locale;
import java.util.function.Function;

/**
 * Batch 16: the return type of {@code spark_map_from_arrays(ARRAY<k>, ARRAY<v>, version_mode, constant_map)},
 * {@code MAP<k, v>}, registered in {@code PolymorphicFunctionAnalyzer.DEDUCE_RETURN_TYPE_FUNCTIONS} (the ANY_MAP of the
 * signature has nothing to be deduced from otherwise). It backs Spark's {@code map_from_arrays(keys, values)} and
 * Spark's {@code map(k1, v1, ...)} (SparkFunctionRewriter#rewriteSparkMap). Spark's MapFromArrays takes two arrays
 * (MapFromArrays.inputTypes); the parameter that is not an array is reported with Spark's error class.
 */
public final class SparkMapFromArraysDeduce implements Function<Type[], Type> {
    @Override
    public Type apply(Type[] types) {
        if (types.length == 4) {
            for (int i = 0; i < 2; i++) {
                if (!(types[i] instanceof ArrayType)) {
                    String typeName = SparkTypeNames.simpleString(types[i]).toUpperCase(Locale.ROOT);
                    throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "
                            + "\"map_from_arrays\" due to data type mismatch: Parameter %d requires the \"ARRAY\" type, "
                            + "however the argument has the type \"%s\".", i + 1, typeName);
                }
            }
            return new MapType(((ArrayType) types[0]).getItemType(), ((ArrayType) types[1]).getItemType());
        }
        throw new SemanticException("spark_map_from_arrays expects 4 arguments, got %d", types.length);
    }
}
