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

import com.google.common.collect.ImmutableSortedSet;
import com.starrocks.catalog.AggregateFunction;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.function.SparkNativeDecimalAggregates;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The DECIMAL typing of the Spark functions, called from the native {@code DecimalV3FunctionAnalyzer} (phase 2 batch
 * 5a, F12b/F12c). Every entry returns at once for a native function name: the gates are one comparison of the
 * function name ({@code spark_} prefix or an exact Spark name).
 */
public final class SparkDecimalFunctions {
    // Spark ceil/floor mapping (the functions are registered in gensrc/script/functions.py).
    private static final Set<String> SPARK_CEIL_FLOOR_FUNCTIONS =
            new ImmutableSortedSet.Builder<>(String::compareTo)
                    .add("spark_ceil").add("spark_floor").build();

    // Spark's non ANSI DECIMAL to integer cast, N-S4 of the second 2026-11-11 review (registered in
    // gensrc/script/functions.py as DECIMAL128 input and target integer output).
    private static final Set<String> SPARK_DECIMAL_TO_INTEGRAL_FUNCTIONS =
            new ImmutableSortedSet.Builder<>(String::compareTo)
                    .add(FunctionSet.SPARK_DECIMAL_TO_TINYINT).add(FunctionSet.SPARK_DECIMAL_TO_SMALLINT)
                    .add(FunctionSet.SPARK_DECIMAL_TO_INT).add(FunctionSet.SPARK_DECIMAL_TO_BIGINT).build();

    private SparkDecimalFunctions() {
    }

    /**
     * The argument types of spark_to_char before the resolution (former part of
     * {@code DecimalV3FunctionAnalyzer.normalizeDecimalArgTypes}). Returns null for every other function.
     */
    public static Type[] normalizeArgTypes(String fnName, Type[] argTypes) {
        if (FunctionSet.SPARK_TO_CHAR.equals(fnName)) {
            Type[] newArgTypes = Arrays.copyOf(argTypes, argTypes.length);
            Type valueType = newArgTypes[0];
            if (valueType.isDecimalV3() && !valueType.isDecimal256()) {
                // Spark formats with the value's own precision and scale (ToNumberParser.format splits the
                // plain string at the decimal point), so (p, s) is kept and only the width is normalized to
                // DECIMAL128, the same normalization round and spark_ceil/spark_floor use.
                ScalarType decimal = (ScalarType) valueType;
                newArgTypes[0] = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                        decimal.getScalarPrecision(), decimal.getScalarScale());
            } else if (!valueType.isDecimal256() && (valueType.isNull() || valueType.isStringType()
                    || valueType.isNumericType())) {
                // Spark implicitly casts a string or a non-decimal number input to DecimalType.SYSTEM_DEFAULT.
                // DECIMAL256 and every other type are left alone, so the function resolution rejects them,
                // exactly like Spark's Parameter 1 only accepts DECIMAL.
                newArgTypes[0] = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, 38, 18);
            } else if (valueType.isDateType() || valueType.isBinaryType()) {
                // Spark's Parameter 1 only accepts DECIMAL, and DATE/TIMESTAMP/BINARY are not implicitly castable
                throw new SemanticException("spark_to_char does not accept a %s input in Spark 3.5",
                        valueType.isDateType() ? "DATE or TIMESTAMP" : "BINARY");
            }
            return newArgTypes;
        }
        return null;
    }

    /** spark_avg/spark_sum: the aggregates whose DECIMAL return type {@link #rectifyAggReturnType} declares. */
    public static boolean isDecimalAggregate(String fnName) {
        return FunctionSet.SPARK_AVG.equals(fnName) || FunctionSet.SPARK_SUM.equals(fnName);
    }

    /** The Spark result type of avg/sum over a DECIMAL. Precondition: {@link #isDecimalAggregate}. */
    public static Type rectifyAggReturnType(AggregateFunction fn, Type argType) {
        Type returnType = null;
        if (fn.functionName().equals(FunctionSet.SPARK_AVG)) {
            // Spark: DECIMAL(bounded(p + 4, 38), bounded(s + 4, 38)), with the scale never above the
            // precision. The Spark aggregate divides once at this scale in the backend, so the FE only
            // declares the type and does not round (round + cast would round twice).
            int scale = Math.min(((ScalarType) argType).getScalarScale() + 4, 38);
            int precision = Math.min(((ScalarType) argType).getScalarPrecision() + 4, 38);
            precision = Math.max(precision, scale);
            returnType = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, precision, scale);
        } else if (fn.functionName().equals(FunctionSet.SPARK_SUM)) {
            // Spark: sum(DECIMAL(p, s)) is DECIMAL(bounded(p + 10, 38), s). The backend accumulates in
            // int128 with checked adds and returns NULL once the sum does not fit this type.
            int scale = ((ScalarType) argType).getScalarScale();
            int precision = Math.min(((ScalarType) argType).getScalarPrecision() + 10, 38);
            returnType = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, precision, scale);
        }
        return returnType;
    }

    public static boolean isAlwaysDecimal(String fnName) {
        // Spark to_char needs the decimal handling even when the argument is not a DECIMAL yet: Spark
        // implicitly casts a string or a non-decimal number to DECIMAL(38, 18) (see normalizeDecimalArgTypes).
        return FunctionSet.SPARK_TO_CHAR.equals(fnName);
    }

    /** Whether {@link #rectifyFunction} owns the function: every Spark function is named {@code spark_*}. */
    public static boolean handles(String fnName) {
        return fnName.startsWith("spark_");
    }

    /**
     * The Spark branches of {@code DecimalV3FunctionAnalyzer.getDecimalV3Function}: the concrete argument and return
     * types of a resolved Spark DECIMAL function. Returns {@code fn} itself when no branch applies.
     */
    public static Function rectifyFunction(Function fn, String fnName, Type[] argumentTypes) {
        Function newFn = fn;
        if (SPARK_CEIL_FLOOR_FUNCTIONS.contains(fnName) && argumentTypes[0].isDecimalV3()) {
            // Spark ceil/floor(DECIMAL(p, s)) is exact and returns DECIMAL(p - s + 1, 0), except for a scale of
            // zero where the argument type is kept (Ceil/Floor.dataType in Spark). The precision is bounded at
            // 38 like Spark's DecimalType.bounded. Like round, the argument is normalized to DECIMAL128: the
            // backend function reads a DECIMAL128 column and the implicit cast rule inserts the cast.
            ScalarType argType = (ScalarType) argumentTypes[0];
            int scale = argType.getScalarScale();
            int precision = scale == 0 ? argType.getScalarPrecision()
                    : argType.getScalarPrecision() - scale + 1;
            int maxPrecision = PrimitiveType.getMaxPrecisionOfDecimal(PrimitiveType.DECIMAL128);
            Type returnType = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    Math.min(precision, maxPrecision), 0);
            ScalarType commonType = TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    argType.getScalarPrecision(), argType.getScalarScale());
            List<Type> argTypes = Arrays.stream(fn.getArgs())
                    .map(t -> t.isDecimalV3() ? commonType : t)
                    .collect(Collectors.toList());
            newFn = fn.copy();
            newFn.setRetType(returnType);
            newFn.setArgsType(argTypes.toArray(new Type[0]));
        } else if ((FunctionSet.SPARK_DECIMAL_CHECK.equals(fnName)
                || FunctionSet.SPARK_DECIMAL_DIV_CHECK.equals(fnName))
                && argumentTypes.length == 4
                && argumentTypes[0].isDecimalV3() && argumentTypes[1].isDecimalV3()
                && argumentTypes[2].isDecimalV3()) {
            // Spark's DECIMAL + - * / ANSI/TRY check (contract section 4): the FE widens the native arithmetic
            // result and both sources to DECIMAL128 before building the call, and the backend reads the result
            // precision and scale from the return type. The registered signature returns a bare DECIMAL128, so
            // the concrete (p_res, s_res) is taken from the first argument, the wrapped result; the rewriter
            // casts the call back to the narrower Spark node type outside. The DECIMAL arguments are registered as
            // wildcards, so the actual (p, s) of each widened argument has to replace them: the plan time implicit
            // cast rule rejects a wildcard decimal argument outside an aggregate ("Resolved function
            // spark_decimal_check has wildcard decimal as argument type"), which planning a statement with the
            // check (EXPLAIN, or any plan) would otherwise hit.
            ScalarType checkType = (ScalarType) argumentTypes[0];
            newFn = fn.copy();
            newFn.setArgsType(argumentTypes);
            newFn.setRetType(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    checkType.getScalarPrecision(), checkType.getScalarScale()));
        } else if (FunctionSet.SPARK_DECIMAL_DIVIDE.equals(fnName) && argumentTypes.length == 3
                && argumentTypes[0].isDecimalV3() && !argumentTypes[0].isDecimal256()
                && SparkNativeDecimalAggregates.isCountDivisor(argumentTypes[1])) {
            // The Spark avg of a DECIMAL(p <= 28) (batch 6, R2): the checked DECIMAL(p + 10, s) sum divided by the
            // count, which is passed as an explicit CAST to DECIMAL128(19, 0), so the call is typed from its
            // arguments alone: the expression of a view or a materialized view is analyzed again from its SQL, where
            // the return type a rewrite pins is not stored. The backend reads the result precision and scale from
            // the return type and rounds the exact quotient HALF_UP once to the scale s + 4. A DECIMAL division of an
            // expression pins its return type and does not come here.
            ScalarType sumType = (ScalarType) argumentTypes[0];
            newFn = fn.copy();
            newFn.setArgsType(new Type[] {TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    sumType.getScalarPrecision(), sumType.getScalarScale()), argumentTypes[1], argumentTypes[2]});
            newFn.setRetType(SparkNativeDecimalAggregates.averageType(sumType));
        } else if (FunctionSet.SPARK_PMOD.equals(fnName) && argumentTypes.length == 3
                && argumentTypes[0].isDecimalV3() && argumentTypes[1].isDecimalV3()) {
            // Spark pmod of two DECIMALs: the Spark dialect casts each operand once to its Spark operand type
            // (SparkFunctionRewriter.rewritePmod), and the result is Pmod.resultDecimalType, the Remainder rule:
            // the scale is the wider scale and the precision the narrower integer width plus that scale. Both
            // operands are Spark DECIMALs (at most 38 digits), so the precision never exceeds 38. Each operand
            // keeps its own precision and scale (the backend aligns the scales itself), in DECIMAL128: the result
            // can need more digits than a DECIMAL32/64 operand allows (the resolver would otherwise bind the
            // narrowest overload and the wider result would not fit it), so the overload is re-resolved with both
            // arguments normalized to DECIMAL128, the same normalization the ceil/floor branch does.
            ScalarType left = (ScalarType) argumentTypes[0];
            ScalarType right = (ScalarType) argumentTypes[1];
            int scale = Math.max(left.getScalarScale(), right.getScalarScale());
            int precision = Math.min(left.getScalarPrecision() - left.getScalarScale(),
                    right.getScalarPrecision() - right.getScalarScale()) + scale;
            Type[] wideArgs = new Type[] {
                    TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                            left.getScalarPrecision(), left.getScalarScale()),
                    TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                            right.getScalarPrecision(), right.getScalarScale()),
                    argumentTypes[2]};
            Function wide = ExprUtils.getBuiltinFunction(fnName, wideArgs,
                    Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF);
            newFn = wide.copy();
            newFn.setArgsType(wideArgs);
            newFn.setRetType(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, precision, scale));
        } else if (FunctionSet.SPARK_REMAINDER.equals(fnName) && argumentTypes.length == 3
                && argumentTypes[0].isDecimalV3() && argumentTypes[1].isDecimalV3()) {
            // Spark's DECIMAL % (contract section 4): each operand keeps its own precision and scale in
            // DECIMAL128, and the result is DecimalPrecision.decimalAndDecimal (the Remainder rule): the wider
            // scale and the narrower integer width plus that scale.
            ScalarType left = (ScalarType) argumentTypes[0];
            ScalarType right = (ScalarType) argumentTypes[1];
            int scale = Math.max(left.getScalarScale(), right.getScalarScale());
            int precision = Math.min(left.getScalarPrecision() - left.getScalarScale(),
                    right.getScalarPrecision() - right.getScalarScale()) + scale;
            Type[] wideArgs = new Type[] {
                    TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                            left.getScalarPrecision(), left.getScalarScale()),
                    TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                            right.getScalarPrecision(), right.getScalarScale()),
                    argumentTypes[2]};
            Function wide = ExprUtils.getBuiltinFunction(fnName, wideArgs,
                    Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF);
            newFn = wide.copy();
            newFn.setArgsType(wideArgs);
            newFn.setRetType(TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128, precision, scale));
        } else if (FunctionSet.SPARK_CAST_INTEGRAL.equals(fnName) && argumentTypes.length == 2
                && argumentTypes[0].isDecimalV3() && !argumentTypes[0].isDecimal256()) {
            // CAST(DECIMAL AS integer): the source keeps its precision and scale, widened to DECIMAL128 like
            // spark_decimal_to_*, so the signature has no wildcard decimal. The four return types share the
            // signature, so the FE pins the concrete target return type.
            ScalarType argType = (ScalarType) argumentTypes[0];
            Type[] args = new Type[] {TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    argType.getScalarPrecision(), argType.getScalarScale()), argumentTypes[1]};
            Function wide = ExprUtils.getBuiltinFunction(fnName, args,
                    Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF);
            newFn = wide.copy();
            newFn.setArgsType(args);
            newFn.setRetType(fn.getReturnType());
        } else if (SPARK_DECIMAL_TO_INTEGRAL_FUNCTIONS.contains(fnName) && argumentTypes.length == 1
                && argumentTypes[0].isDecimalV3() && !argumentTypes[0].isDecimal256()) {
            // Spark's non ANSI DECIMAL to integer cast (N-S4 of the second 2026-11-11 review): the backend
            // function reads a DECIMAL128 and returns the target integer type. The argument keeps its own
            // precision and scale, normalized to DECIMAL128 so the signature has no wildcard decimal and the
            // implicit cast rule only widens (the same normalization the ceil/floor branch does).
            ScalarType argType = (ScalarType) argumentTypes[0];
            newFn = fn.copy();
            newFn.setArgsType(new Type[] {TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    argType.getScalarPrecision(), argType.getScalarScale())});
        } else if (FunctionSet.SPARK_FORMAT_NUMBER.equals(fnName) && argumentTypes.length == 3
                && argumentTypes[0].isDecimalV3() && !argumentTypes[0].isDecimal256()) {
            // Batch 13: format_number of a DECIMAL is DecimalFormat.format(BigDecimal) of the value's own digits, so
            // the DECIMAL128(p, s) the rewriter cast the value to has to reach the signature (with the wildcard the
            // implicit cast rule would bind DECIMAL(38, 18)); re-resolved like spark_cast_integral, so the DECIMAL128
            // overload is the one bound whatever overload the first resolution picked.
            ScalarType argType = (ScalarType) argumentTypes[0];
            Type[] args = new Type[] {TypeFactory.createDecimalV3Type(PrimitiveType.DECIMAL128,
                    argType.getScalarPrecision(), argType.getScalarScale()), argumentTypes[1], argumentTypes[2]};
            Function wide = ExprUtils.getBuiltinFunction(fnName, args,
                    Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF);
            newFn = (wide != null ? wide : fn).copy();
            newFn.setArgsType(args);
            newFn.setRetType(fn.getReturnType());
        } else if (FunctionSet.SPARK_TO_CHAR.equals(fnName)) {
            // The backend formats with the argument's own precision and scale, so the normalized
            // DECIMAL128(p, s) from normalizeDecimalArgTypes has to reach the function signature: with the
            // wildcard (-1, -1) the implicit cast rule binds the argument to DECIMAL(38, 18) instead.
            newFn = fn.copy();
            newFn.setArgsType(argumentTypes);
        }
        return newFn;
    }
}
