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

import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.optimizer.rewrite.ConstantFunction;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Spark constant functions must never emit spark_double_to_string/spark_float_to_string (phase 2 batch 5a, F31).
 * The digits of Double.toString depend on the JVM, and the frontend does not run on the JVM of the Spark cluster,
 * so those two conversions must always reach the backend. SparkFunctionAlignmentTest checks ScalarOperatorFunctions;
 * this guard covers the class the other Spark constant functions moved to.
 */
public class SparkConstantFunctionsGuardTest {
    @Test
    public void testDoubleToStringIsNotFoldedByTheSparkConstantFunctions() throws Exception {
        List<String> folded = new ArrayList<>();
        for (Method method : SparkConstantFunctions.class.getDeclaredMethods()) {
            for (ConstantFunction function : constantFunctions(method)) {
                folded.add(function.name().toLowerCase(Locale.ROOT));
            }
        }
        Assertions.assertFalse(folded.isEmpty(), "no constant function found in SparkConstantFunctions");
        Assertions.assertFalse(folded.contains(FunctionSet.SPARK_DOUBLE_TO_STRING), folded.toString());
        Assertions.assertFalse(folded.contains(FunctionSet.SPARK_FLOAT_TO_STRING), folded.toString());
    }

    /** The constant functions a method declares, directly or in the ConstantFunction.List container. */
    private static List<ConstantFunction> constantFunctions(Method method) throws Exception {
        List<ConstantFunction> functions = new ArrayList<>();
        for (Annotation annotation : method.getDeclaredAnnotations()) {
            if (annotation instanceof ConstantFunction) {
                functions.add((ConstantFunction) annotation);
            } else if (annotation.annotationType().getName().equals(ConstantFunction.class.getName() + "$List")) {
                Method list = annotation.annotationType().getDeclaredMethod("list");
                list.setAccessible(true);
                for (ConstantFunction function : (ConstantFunction[]) list.invoke(annotation)) {
                    functions.add(function);
                }
            }
        }
        return functions;
    }
}
