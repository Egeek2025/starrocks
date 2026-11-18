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
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

/**
 * spark_decimal_check / spark_decimal_div_check with a NULL operand (audit-plan-impact.md, the outer join of
 * q1/q30/q32/q81/q92): the backend skips a row whose left or right operand is NULL (no error in any mode,
 * be/src/exprs/spark_math_functions.cpp decimal_check and decimal_div_check), so the call folds to NULL; a NULL
 * value with two non NULL operands is an overflow or a zero divisor and must stay a call (NULL_ARG_NO_FOLD).
 */
public class SparkDecimalCheckNullFoldTest {
    private static final Type DEC = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 6);
    private static final ConstantOperator ANSI = ConstantOperator.createTinyInt((byte) 1);

    private static ConstantOperator dec(String v) {
        return ConstantOperator.createDecimal(new BigDecimal(v), DEC);
    }

    private static ScalarOperator fold(String name, ScalarOperator... args) {
        return SparkConstantFolding.fold(new CallOperator(name, DEC, List.of(args)));
    }

    @Test
    public void testNullOperandFoldsToNull() {
        for (String name : List.of(FunctionSet.SPARK_DECIMAL_CHECK, FunctionSet.SPARK_DECIMAL_DIV_CHECK)) {
            ScalarOperator left = fold(name, ConstantOperator.createNull(DEC), ConstantOperator.createNull(DEC),
                    dec("1.2"), ANSI);
            Assertions.assertNotNull(left, name);
            Assertions.assertTrue(((ConstantOperator) left).isNull(), name);
            Assertions.assertEquals(DEC, left.getType());
            ScalarOperator right = fold(name, ConstantOperator.createNull(DEC), dec("1.5"),
                    ConstantOperator.createNull(DEC), ANSI);
            Assertions.assertTrue(right instanceof ConstantOperator && ((ConstantOperator) right).isNull(), name);
        }
    }

    @Test
    public void testNullValueWithOperandsStaysACall() {
        // 1.5 / 0: the native division is NULL, the check raises DIVIDE_BY_ZERO in ANSI mode
        Assertions.assertNull(fold(FunctionSet.SPARK_DECIMAL_DIV_CHECK, ConstantOperator.createNull(DEC),
                dec("1.5"), dec("0"), ANSI));
        // an int128 overflow of the native operator: NULL value, both operands present
        Assertions.assertNull(fold(FunctionSet.SPARK_DECIMAL_CHECK, ConstantOperator.createNull(DEC),
                dec("1.5"), dec("2"), ANSI));
    }
}
