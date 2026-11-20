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

import com.google.common.collect.ImmutableSet;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.function.SparkFunctionNames;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.Type;

import java.util.Set;

/**
 * The return type a Spark rewrite pins ({@code FunctionCallExpr#getSparkPinnedReturnType}) in the SQL of a view or a
 * materialized view (phase 2 batch 7, R3 of batch7-fixes.md).
 *
 * <p>The pinned type is what tells apart the overloads that differ only in the return type ({@code
 * spark_cast_integral}) and what gives the concrete DECIMAL(p, s) of the functions registered with a bare DECIMAL128
 * return; the backend reads the result type from it. The stored definition is the StarRocks SQL of the analyzed
 * query, analyzed again by the StarRocks analyzer, and the pinned type was not part of that SQL: a stored
 * {@code spark_decimal_divide} raised "Resolved function spark_decimal_divide has wildcard decimal as argument type",
 * a stored {@code spark_cast_integral} resolved to its TINYINT overload (300 cast to INT read back as 44), and a
 * stored {@code spark_string_to_decimal} kept the wildcard DECIMAL128 return type (audit-b7-fixes.md section 3).
 *
 * <p>The functions that pin their return type ({@link #PINNING_FUNCTIONS}; the rewrites that call
 * {@code setSparkPinnedReturnType}): {@code spark_cast_integral} (SparkFunctionRewriter#replaceSparkCastIntegral),
 * {@code spark_cast_decimal} (SparkFunctionRewriter#decimalCastFunction), {@code spark_string_to_decimal}
 * (SparkTypeCoercion#stringCast) and {@code spark_decimal_add/subtract/multiply/divide}
 * (SparkFunctionRewriter#sparkDecimalFunction), {@code spark_decimal_round}
 * (SparkFunctionRewriter#replaceDecimalRound, batch 9: bround and ceil/floor with a scale), and
 * {@code spark_double_round} (SparkFunctionRewriter#replaceDoubleRound, batch 9: its DOUBLE and FLOAT overloads differ
 * in the first argument only, and the stored scale literal reads back as a TINYINT, which no overload has, so
 * without the pin a FLOAT call resolved to the DOUBLE overload listed first).
 *
 * <ul>
 *   <li>{@link #print}: a pinned call is written as {@code CAST(CAST(f(args) AS T) AS T)}, T the pinned type. The
 *   same CAST twice is the marker of a pinned call: a cast the user or the Spark coercion wrote is a single one,
 *   so it is never taken for a pinned type. The arguments are written with the types the first analysis gave them:
 *   an implicit CAST of an argument (the DECIMAL128 widening of an operand, the BIGINT source of an integer cast),
 *   which the StarRocks SQL leaves out, is written as an explicit CAST, and an integer literal that is not a TINYINT
 *   (the precision and scale of spark_cast_decimal) is cast to its type, because the StarRocks parser types a short
 *   integer literal TINYINT.</li>
 *   <li>{@link #restore}: the analysis of the outer CAST of that marker pins its type on the call again and resolves
 *   the call as the first analysis did (SparkDialectHooks#resolvePinned): the arguments have the same types, so the
 *   same overload with the same concrete return type is chosen. The casts are of the call's own type, and the plan
 *   time cast reduction removes them.</li>
 * </ul>
 * A view stored before batch 7 has no marker and keeps its behavior.
 */
public final class SparkPinnedReturnTypes {
    /** The Spark functions whose rewrite pins the return type (see the class comment). */
    public static final Set<String> PINNING_FUNCTIONS = ImmutableSet.of(
            FunctionSet.SPARK_CAST_INTEGRAL, FunctionSet.SPARK_CAST_DECIMAL, FunctionSet.SPARK_STRING_TO_DECIMAL,
            FunctionSet.SPARK_DECIMAL_ADD, FunctionSet.SPARK_DECIMAL_SUBTRACT, FunctionSet.SPARK_DECIMAL_MULTIPLY,
            FunctionSet.SPARK_DECIMAL_DIVIDE, SparkFunctionNames.SPARK_DECIMAL_ROUND,
            SparkFunctionNames.SPARK_DOUBLE_ROUND);

    private SparkPinnedReturnTypes() {
    }

    /** The StarRocks SQL of a pinned call. Precondition: {@code call.getSparkPinnedReturnType() != null}. */
    public static String print(FunctionCallExpr call, java.util.function.Function<Expr, String> visit) {
        StringBuilder body = new StringBuilder(call.getFunctionName()).append('(');
        for (int i = 0; i < call.getChildren().size(); i++) {
            if (i > 0) {
                body.append(", ");
            }
            body.append(argument(call.getChild(i), visit));
        }
        body.append(')');
        String type = call.getSparkPinnedReturnType().toString();
        return "CAST(CAST(" + body + " AS " + type + ") AS " + type + ")";
    }

    private static String argument(Expr argument, java.util.function.Function<Expr, String> visit) {
        Type type = argument.getType();
        if (argument instanceof CastExpr && ((CastExpr) argument).isImplicit() && isSpelled(type)) {
            return "CAST((" + visit.apply(argument.getChild(0)) + ") AS " + type + ")";
        }
        if (argument instanceof IntLiteral && isSpelled(type) && !type.isTinyint()) {
            return "CAST(" + visit.apply(argument) + " AS " + type + ")";
        }
        return visit.apply(argument);
    }

    /** A scalar type whose name the StarRocks parser reads back as the same type. */
    private static boolean isSpelled(Type type) {
        return type != null && type.isScalarType() && !type.isWildcardDecimal() && !type.isWildcardVarchar()
                && !type.isWildcardChar() && !type.isDecimal256();
    }

    /**
     * Pins the type of the marker {@code CAST(CAST(f(args) AS T) AS T)} on {@code f} again. {@code outer} is analyzed
     * up to its own type ({@code castType}); its child is a CastExpr whose child is a call. Anything else is left
     * alone.
     */
    public static void restore(CastExpr outer, Type castType) {
        CastExpr inner = (CastExpr) outer.getChild(0);
        if (outer.isImplicit() || inner.isImplicit() || castType == null || !castType.equals(inner.getType())
                || castType.isDecimal256()) {
            return;
        }
        FunctionCallExpr call = (FunctionCallExpr) inner.getChild(0);
        if (call.getSparkPinnedReturnType() != null || call.getFn() == null
                || !PINNING_FUNCTIONS.contains(call.getFunctionName())) {
            return;
        }
        Type[] argumentTypes = call.getChildren().stream().map(Expr::getType).toArray(Type[]::new);
        call.setSparkPinnedReturnType(castType);
        Function fn = SparkDialectHooks.resolvePinned(call, call.getFunctionName(), argumentTypes);
        if (fn == null) {
            call.setSparkPinnedReturnType(null);
            return;
        }
        call.setFn(fn);
        call.setType(fn.getReturnType());
    }
}
