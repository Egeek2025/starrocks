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
import com.starrocks.connector.parser.spark.function.SparkExprs;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.ast.expression.TypeDef;
import com.starrocks.type.DateType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.StringType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;

/**
 * Number format functions of the Spark adapter, see {@link Spark2SRFunctionCallTransformer}.
 *
 * <p>{@code to_char(expr, fmt)} and its alias {@code to_varchar(expr, fmt)} are Spark-only names, and they mean
 * something different from the Oracle format model of the business aliases in the default dialect. The Spark dialect
 * therefore runs them on the backend function {@code spark_to_char(DECIMAL, VARCHAR)} and leaves the default
 * dialect's {@code to_char} untouched.
 *
 * <p>Spark's input type is {@code DecimalType}: a non-decimal numeric argument is implicitly cast to
 * {@code DECIMAL(38, 18)} (Spark's {@code DecimalType.SYSTEM_DEFAULT}), while a DECIMAL argument keeps its own
 * precision and scale. Spark 3.5 rejects DATE/TIMESTAMP and BINARY inputs, which is kept here.
 */
final class SparkNumberFormatFunctions {
    /** Spark's implicit cast target for a non-decimal numeric input of to_char. */
    private static final ScalarType SPARK_DECIMAL =
            TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 18);

    private SparkNumberFormatFunctions() {
    }

    static void registerAll() {
        register("to_char", SparkNumberFormatFunctions::toChar);
        register("to_varchar", SparkNumberFormatFunctions::toChar);
    }

    private static Expr toChar(Call c) {
        if (c.size() != 2) {
            // a call left as it is would be rewritten as the Oracle to_char alias by the analyzer
            return c.unsupported(c.name() + " expects exactly 2 arguments in the Spark dialect");
        }
        Expr value = c.arg(0);
        Type type = value.getType();
        // the type is null on an unanalyzed expression, a column of the parse time tree included; the function
        // signature of spark_to_char rejects or widens the argument after the analysis
        boolean known = type != null && type.isValid();
        boolean v42 = SparkSemantics.current().isV42();
        if (known && type.isDateType() && !v42) {
            // 4.2 accepts a DATE/TIMESTAMP; the call is kept and rewritten at analysis (SparkFunctionRewriter)
            return c.unsupported(c.name() + " does not accept a DATE or TIMESTAMP input in Spark 3.5");
        }
        if (known && type.isBinaryType() && !v42) {
            return c.unsupported(c.name() + " does not accept a BINARY input in Spark 3.5");
        }
        if (known && (type.isStringType()
                || (type.isNumericType() && !type.isDecimalV3() && !type.isDecimalV2()))) {
            // Spark's input type is DecimalType: a string or a non-decimal number is implicitly cast to
            // DECIMAL(38, 18) (DecimalType.SYSTEM_DEFAULT); a DECIMAL argument keeps its own precision and
            // scale, and the analyzer normalizes a value whose type is not known here
            value = new CastExpr(new TypeDef(SPARK_DECIMAL), value);
        }
        Expr pattern = c.arg(1);
        if (!pattern.isConstant()) {
            // Spark requires the format to be foldable (DATATYPE_MISMATCH.NON_FOLDABLE_INPUT), so a format that
            // depends on the row is rejected at analysis, not formatted per row
            return c.unsupported(c.name() + " requires a constant format string in Spark 3.5");
        }
        // keep the Spark marker: the analysis time rewrite of to_char (4.2 date and binary inputs) is selected
        // by node.isSparkDialect()
        return SparkExprs.sparkFn(FunctionSet.SPARK_TO_CHAR, Lists.newArrayList(value, pattern), c.pos());
    }
}
