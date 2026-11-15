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

import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.rewrite.ConstantFunction;

import java.util.Locale;

import static com.starrocks.type.PrimitiveType.BOOLEAN;
import static com.starrocks.type.PrimitiveType.VARCHAR;

/**
 * The frontend constant folding of the Spark dialect functions, registered by {@code ScalarOperatorEvaluator} next to
 * ScalarOperatorFunctions (phase 2 batch 5a, F31). spark_double_to_string/spark_float_to_string must never be added
 * here: their digits follow the JVM of the Spark cluster (SparkFunctionAlignmentTest
 * #testDoubleToStringIsNotFoldedInTheFrontend checks ScalarOperatorFunctions only).
 */
public final class SparkConstantFunctions {
    private SparkConstantFunctions() {
    }

    // Spark's UTF8String.toLowerCase/toUpperCase: the Java Unicode case mapping (Locale.ROOT, the mapping of the
    // en_US default of a Spark cluster), the same mapping the spark_lower/spark_upper backend functions use
    @ConstantFunction(name = "spark_lower", argTypes = {VARCHAR}, returnType = VARCHAR)
    public static ConstantOperator sparkLower(ConstantOperator str) {
        return ConstantOperator.createVarchar(str.getVarchar().toLowerCase(Locale.ROOT));
    }

    @ConstantFunction(name = "spark_upper", argTypes = {VARCHAR}, returnType = VARCHAR)
    public static ConstantOperator sparkUpper(ConstantOperator str) {
        return ConstantOperator.createVarchar(str.getVarchar().toUpperCase(Locale.ROOT));
    }

    // Spark's CAST(BOOLEAN AS STRING). spark_double_to_string/spark_float_to_string are deliberately not folded:
    // their digits follow the JVM of the Spark cluster (the digit mode argument), not the JVM of this frontend.
    @ConstantFunction(name = "spark_bool_to_string", argTypes = {BOOLEAN}, returnType = VARCHAR)
    public static ConstantOperator sparkBoolToString(ConstantOperator value) {
        return ConstantOperator.createVarchar(value.getBoolean() ? "true" : "false");
    }
}
