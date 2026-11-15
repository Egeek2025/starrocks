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

package com.starrocks.connector.parser.spark.plan;

import com.starrocks.sql.common.ErrorType;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.optimizer.operator.scalar.ArrayOperator;
import com.starrocks.sql.optimizer.operator.scalar.CastOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;

import java.util.List;
import java.util.function.DoubleConsumer;

/**
 * The plan validation of the arguments of spark_percentile_approx, called by {@code TypeChecker} for the
 * SPARK_PERCENTILE_APPROX case (phase 2 batch 5a, F42a).
 */
public final class SparkPercentileApproxChecks {
    // the message prefix of TypeChecker (TypeChecker.PREFIX), so the messages stay byte-identical
    private static final String PREFIX = "Type check failed.";

    private SparkPercentileApproxChecks() {
    }

    /**
     * Check the Spark percentile_approx arguments: a constant percentage between 0 and 1, a constant array
     * of such values, or a constant accuracy. An empty array is valid and yields NULL for every group,
     * unlike the StarRocks percentile_approx, whose array must not be empty.
     */
    public static void check(List<ScalarOperator> arguments, DoubleConsumer validatePercentileValue) {
        checkSparkPercentileParameter(arguments.get(1), validatePercentileValue);
        if (arguments.size() == 3) {
            checkSparkAccuracyParameter(arguments.get(2));
        }
    }

    private static void checkSparkPercentileParameter(ScalarOperator percentileArg,
                                                      DoubleConsumer validatePercentileValue) {
        if (!percentileArg.isConstant()) {
            throw new StarRocksPlannerException(
                    String.format("%s percentile_approx requires a constant percentage in the Spark dialect, "
                            + "but got: %s", PREFIX, percentileArg),
                    ErrorType.USER_ERROR);
        }

        ScalarOperator arg = percentileArg;
        if (arg instanceof CastOperator && arg.getChild(0) instanceof ArrayOperator) {
            // a constant array is folded element by element, except an empty one, which keeps the cast
            // that adapts its element type
            arg = arg.getChild(0);
        }
        if (arg instanceof ArrayOperator) {
            List<ScalarOperator> elements = ((ArrayOperator) arg).getChildren();
            for (int i = 0; i < elements.size(); i++) {
                ScalarOperator element = elements.get(i);
                if (!(element instanceof ConstantOperator) || ((ConstantOperator) element).isNull()) {
                    throw new StarRocksPlannerException(
                            String.format("%s percentile_approx requires ARRAY<DOUBLE> as the percentage in "
                                    + "the Spark dialect, but element[%s] is %s", PREFIX, i, element),
                            ErrorType.USER_ERROR);
                }
                validatePercentileValue.accept(((ConstantOperator) element).getDouble());
            }
            // an empty array is valid: every group yields NULL
            return;
        }
        if (!(arg instanceof ConstantOperator)) {
            throw new StarRocksPlannerException(
                    String.format("%s percentile_approx requires a constant percentage in the Spark dialect, "
                            + "but got: %s", PREFIX, percentileArg),
                    ErrorType.USER_ERROR);
        }
        ConstantOperator constant = (ConstantOperator) arg;
        if (constant.isNull()) {
            // Spark evaluates the percentage and rejects a NULL with UNEXPECTED_NULL (percentage)
            throw new StarRocksPlannerException(
                    String.format("%s percentile_approx percentage must not be NULL in the Spark dialect",
                            PREFIX),
                    ErrorType.USER_ERROR);
        }
        validatePercentileValue.accept(constant.getDouble());
    }

    private static void checkSparkAccuracyParameter(ScalarOperator accuracyArg) {
        if (!accuracyArg.isConstant() || !(accuracyArg instanceof ConstantOperator)) {
            throw new StarRocksPlannerException(
                    String.format("%s percentile_approx requires a constant accuracy in the Spark dialect, "
                            + "but got: %s", PREFIX, accuracyArg),
                    ErrorType.USER_ERROR);
        }
        ConstantOperator accuracy = (ConstantOperator) accuracyArg;
        if (accuracy.isNull()) {
            throw new StarRocksPlannerException(
                    String.format("%s percentile_approx accuracy must not be NULL in the Spark dialect",
                            PREFIX),
                    ErrorType.USER_ERROR);
        }
        if (!accuracy.getType().isIntegerType()) {
            throw new StarRocksPlannerException(
                    String.format("%s percentile_approx requires the INTEGRAL type for the accuracy in the "
                            + "Spark dialect, but got: %s", PREFIX, accuracy.getType()),
                    ErrorType.USER_ERROR);
        }
        long value = accuracy.getBigint();
        if (value <= 0 || value > Integer.MAX_VALUE) {
            throw new StarRocksPlannerException(
                    String.format("%s percentile_approx accuracy must be in (0, 2147483647] in the Spark "
                            + "dialect, but got: %s", PREFIX, value),
                    ErrorType.USER_ERROR);
        }
    }
}
