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
import com.starrocks.type.StructType;
import com.starrocks.type.Type;

import java.util.Locale;
import java.util.function.Function;

/**
 * Batch 13: the return type of {@code spark_map_from_entries(ARRAY<STRUCT<k, v>>)}, {@code MAP<k, v>}, registered in
 * {@code PolymorphicFunctionAnalyzer.DEDUCE_RETURN_TYPE_FUNCTIONS} (the ANY_MAP of the signature has nothing to be
 * deduced from otherwise). Spark's MapFromEntries takes an array of a struct of exactly two fields, whatever their
 * names, and rejects anything else with DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE (measured on 3.5.2 and 4.2.0:
 * {@code map_from_entries(array(1, 2))} and {@code map_from_entries(array(struct(1, 2, 3)))}, research/evidence-p0).
 * The message is the Spark 3.5 text ("Parameter 1"); the analyzer has no Spark version here, and 4.2 differs only in
 * the words before "requires" ("The first parameter").
 */
public final class SparkMapFromEntriesDeduce implements Function<Type[], Type> {
    @Override
    public Type apply(Type[] types) {
        // the constant version mode of batch 15 may follow the array; a view of batch 13 has the array alone
        Type input = types.length == 1 || types.length == 2 ? types[0] : null;
        if (input instanceof ArrayType && ((ArrayType) input).getItemType() instanceof StructType) {
            StructType entry = (StructType) ((ArrayType) input).getItemType();
            if (entry.getFields().size() == 2) {
                return new MapType(entry.getField(0).getType(), entry.getField(1).getType());
            }
        }
        String typeName = input == null ? "UNKNOWN" : SparkTypeNames.simpleString(input).toUpperCase(Locale.ROOT);
        throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"map_from_entries\" due "
                + "to data type mismatch: Parameter 1 requires the \"ARRAY\" of pair \"STRUCT\" type, however the "
                + "argument has the type \"%s\".", typeName);
    }
}
