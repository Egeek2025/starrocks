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

import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkConstantFolding;
import com.starrocks.connector.parser.spark.SparkEvalMode;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.DecimalLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FloatLiteral;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LargeIntLiteral;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Set;

/**
 * Batch 15 (batch15-leftovers.md 1.2): the DOUBLE value Spark folds a constant expression to, for the analysis time
 * checks that need the value (the percentage of {@code percentile_cont(p) WITHIN GROUP}: Spark evaluates it in
 * {@code checkInputDataTypes} and reports NULL and values outside [0, 1] there). It walks the analyzed Spark
 * expression: literals, casts, Spark's string to DOUBLE / FLOAT conversion, the four arithmetic operators, the
 * Spark integral and DOUBLE arithmetic ({@code spark_add}, {@code spark_subtract}, {@code spark_multiply},
 * {@code spark_divide}) and the DECIMAL arithmetic of the Spark dialect ({@code spark_decimal_check},
 * {@code spark_decimal_<op>}). An exact
 * value (an integer or DECIMAL) stays a BigDecimal until a node of a floating point type converts it, so
 * {@code 0.5 + 0.6} is 1.1 like Spark's DECIMAL sum, not the DOUBLE sum 1.1000000000000001.
 *
 * <p>Any other shape (another function, a division by zero in ANSI mode, a cast this class does not mirror) gives
 * {@link #UNKNOWN}: the caller keeps the expression and the backend reads the value, as before batch 15.
 */
final class SparkConstantDouble {
    private enum Kind {
        NULL, EXACT, DOUBLE, STRING
    }

    /** The value of an expression this class cannot evaluate. */
    static final SparkConstantDouble UNKNOWN = new SparkConstantDouble(null, null, 0.0, null);
    private static final SparkConstantDouble NULL = new SparkConstantDouble(Kind.NULL, null, 0.0, null);

    /** The names of {@link #call}, kept in sync with its switch. */
    private static final Set<String> EVALUATED_CALLS = Set.of(FunctionSet.SPARK_STRING_TO_DOUBLE,
            "spark_string_to_float", "pi", "e", FunctionSet.SPARK_DECIMAL_CHECK, FunctionSet.SPARK_DECIMAL_DIV_CHECK,
            FunctionSet.SPARK_ADD, FunctionSet.SPARK_SUBTRACT, FunctionSet.SPARK_MULTIPLY, FunctionSet.SPARK_DIVIDE,
            FunctionSet.SPARK_DECIMAL_ADD, FunctionSet.SPARK_DECIMAL_SUBTRACT, FunctionSet.SPARK_DECIMAL_MULTIPLY,
            FunctionSet.SPARK_DECIMAL_DIVIDE);

    private final Kind kind;
    private final BigDecimal exact;
    private final double value;
    private final String string;

    private SparkConstantDouble(Kind kind, BigDecimal exact, double value, String string) {
        this.kind = kind;
        this.exact = exact;
        this.value = value;
        this.string = string;
    }

    private static SparkConstantDouble exact(BigDecimal exact) {
        return new SparkConstantDouble(Kind.EXACT, exact, 0.0, null);
    }

    private static SparkConstantDouble ofDouble(double value) {
        return new SparkConstantDouble(Kind.DOUBLE, null, value, null);
    }

    private static SparkConstantDouble ofString(String string) {
        return new SparkConstantDouble(Kind.STRING, null, 0.0, string);
    }

    boolean isKnown() {
        return kind != null && kind != Kind.STRING;
    }

    boolean isNull() {
        return kind == Kind.NULL;
    }

    /** The DOUBLE value; only for a known, non NULL value. */
    double doubleValue() {
        return kind == Kind.EXACT ? exact.doubleValue() : value;
    }

    /** The exact value of an integer or DECIMAL constant, null for a DOUBLE one. */
    BigDecimal exactValue() {
        return kind == Kind.EXACT ? exact : null;
    }

    /**
     * The DOUBLE value of a constant analyzed expression, a string converted with Spark's string to DOUBLE cast.
     *
     * @param ansi whether an invalid string and a division by zero raise (then the value is UNKNOWN: Spark raises at
     *             analysis time, the backend at run time)
     */
    static SparkConstantDouble ofPercentage(Expr expr, boolean ansi) {
        SparkConstantDouble result = eval(expr, ansi);
        if (result.kind == Kind.STRING) {
            // Spark's implicit cast of a STRING percentage to the DOUBLE input type
            return stringToDouble(result.string, ansi);
        }
        return result;
    }

    private static SparkConstantDouble eval(Expr expr, boolean ansi) {
        SparkConstantDouble raw = evalNode(expr, ansi);
        return raw.kind == null ? UNKNOWN : coerce(raw, expr.getType(), ansi);
    }

    private static SparkConstantDouble evalNode(Expr expr, boolean ansi) {
        if (expr instanceof NullLiteral) {
            return NULL;
        }
        if (expr instanceof StringLiteral) {
            return ofString(((StringLiteral) expr).getValue());
        }
        if (expr instanceof IntLiteral) {
            return exact(BigDecimal.valueOf(((IntLiteral) expr).getLongValue()));
        }
        if (expr instanceof LargeIntLiteral) {
            return exact(new BigDecimal(((LargeIntLiteral) expr).getValue()));
        }
        if (expr instanceof DecimalLiteral) {
            return exact(((DecimalLiteral) expr).getValue());
        }
        if (expr instanceof FloatLiteral) {
            return ofDouble(((FloatLiteral) expr).getDoubleValue());
        }
        if (expr instanceof CastExpr) {
            // the child at its own type, then the coercion to the type of the cast (eval of the caller)
            return eval(expr.getChild(0), ansi);
        }
        if (expr instanceof ArithmeticExpr && expr.getChildren().size() == 2) {
            return arithmetic(((ArithmeticExpr) expr).getOp(), eval(expr.getChild(0), ansi),
                    eval(expr.getChild(1), ansi), ansi);
        }
        if (expr instanceof FunctionCallExpr) {
            return call((FunctionCallExpr) expr, ansi);
        }
        return UNKNOWN;
    }

    private static SparkConstantDouble call(FunctionCallExpr call, boolean ansi) {
        String name = call.getFunctionName() == null ? "" : call.getFunctionName().toLowerCase(Locale.ROOT);
        switch (name) {
            case FunctionSet.SPARK_STRING_TO_DOUBLE:
            case "spark_string_to_float": {
                if (call.getChildren().size() != 2 || !(call.getChild(1) instanceof IntLiteral)) {
                    return UNKNOWN;
                }
                boolean raises = ((IntLiteral) call.getChild(1)).getLongValue() == SparkEvalMode.ANSI.code();
                SparkConstantDouble source = eval(call.getChild(0), ansi);
                if (source.kind == Kind.NULL) {
                    return NULL;
                }
                if (source.kind != Kind.STRING) {
                    return UNKNOWN;
                }
                return stringToDouble(source.string, raises);
            }
            case "pi":
                // batch 28 (B0): Spark's Pi() and EulerNumber() are DOUBLE constants (math.Pi, math.E)
                return call.getChildren().isEmpty() ? ofDouble(Math.PI) : UNKNOWN;
            case "e":
                return call.getChildren().isEmpty() ? ofDouble(Math.E) : UNKNOWN;
            case FunctionSet.SPARK_DECIMAL_CHECK:
            case FunctionSet.SPARK_DECIMAL_DIV_CHECK:
                // the check wraps the native DECIMAL result; a constant that fits is the result itself
                return call.getChildren().isEmpty() ? UNKNOWN : eval(call.getChild(0), ansi);
            case FunctionSet.SPARK_ADD:
                return modeCall(ArithmeticExpr.Operator.ADD, call);
            case FunctionSet.SPARK_SUBTRACT:
                return modeCall(ArithmeticExpr.Operator.SUBTRACT, call);
            case FunctionSet.SPARK_MULTIPLY:
                return modeCall(ArithmeticExpr.Operator.MULTIPLY, call);
            case FunctionSet.SPARK_DIVIDE:
                return modeCall(ArithmeticExpr.Operator.DIVIDE, call);
            case FunctionSet.SPARK_DECIMAL_ADD:
                return decimalCall(ArithmeticExpr.Operator.ADD, call, ansi);
            case FunctionSet.SPARK_DECIMAL_SUBTRACT:
                return decimalCall(ArithmeticExpr.Operator.SUBTRACT, call, ansi);
            case FunctionSet.SPARK_DECIMAL_MULTIPLY:
                return decimalCall(ArithmeticExpr.Operator.MULTIPLY, call, ansi);
            case FunctionSet.SPARK_DECIMAL_DIVIDE:
                return decimalCall(ArithmeticExpr.Operator.DIVIDE, call, ansi);
            default:
                return UNKNOWN;
        }
    }

    /**
     * Batch 28 (B0, audit-b28.md section 0): whether every node of the expression is one {@link #eval} walks (literals,
     * casts, the four arithmetic operators and the calls of {@link #call}). A value that is UNKNOWN although the
     * expression is evaluable is one that raises when the backend computes it (an invalid string or a division by
     * zero in ANSI mode), so the query fails before the aggregate reads it. Any other constant (another function) is
     * computed by the backend into a column that need not be a ConstColumn, which the native percentile aggregates
     * read as one (BE SIGSEGV on percentile_cont(pi() / 2), before the B0 backend fix).
     */
    static boolean evaluable(Expr expr) {
        if (expr instanceof NullLiteral || expr instanceof StringLiteral || expr instanceof IntLiteral
                || expr instanceof LargeIntLiteral || expr instanceof DecimalLiteral || expr instanceof FloatLiteral) {
            return true;
        }
        if (expr instanceof CastExpr || (expr instanceof ArithmeticExpr && expr.getChildren().size() == 2)) {
            return expr.getChildren().stream().allMatch(SparkConstantDouble::evaluable);
        }
        if (expr instanceof FunctionCallExpr) {
            FunctionCallExpr call = (FunctionCallExpr) expr;
            String name = call.getFunctionName() == null ? "" : call.getFunctionName().toLowerCase(Locale.ROOT);
            return EVALUATED_CALLS.contains(name)
                    && call.getChildren().stream().allMatch(SparkConstantDouble::evaluable);
        }
        return false;
    }

    private static SparkConstantDouble decimalCall(ArithmeticExpr.Operator op, FunctionCallExpr call, boolean ansi) {
        if (call.getChildren().size() < 2) {
            return UNKNOWN;
        }
        return arithmetic(op, eval(call.getChild(0), ansi), eval(call.getChild(1), ansi), ansi);
    }

    /**
     * spark_add / spark_subtract / spark_multiply (integral operands) and spark_divide (DOUBLE operands), whose last
     * argument is the TINYINT eval mode; an ANSI division by zero raises, so its value is UNKNOWN.
     */
    private static SparkConstantDouble modeCall(ArithmeticExpr.Operator op, FunctionCallExpr call) {
        if (call.getChildren().size() != 3 || !(call.getChild(2) instanceof IntLiteral)) {
            return UNKNOWN;
        }
        boolean raises = ((IntLiteral) call.getChild(2)).getLongValue() == SparkEvalMode.ANSI.code();
        return arithmetic(op, eval(call.getChild(0), raises), eval(call.getChild(1), raises), raises);
    }

    private static SparkConstantDouble stringToDouble(String text, boolean raises) {
        Double parsed = SparkConstantFolding.sparkStringToDouble(text);
        if (parsed == null) {
            // not a DOUBLE: NULL in LEGACY and TRY; ANSI raises CAST_INVALID_INPUT, which the backend reports
            return raises ? UNKNOWN : NULL;
        }
        return ofDouble(parsed);
    }

    private static SparkConstantDouble arithmetic(ArithmeticExpr.Operator op, SparkConstantDouble left,
                                                  SparkConstantDouble right, boolean ansi) {
        if (!left.isKnown() || !right.isKnown()) {
            return left.kind == Kind.NULL || right.kind == Kind.NULL ? NULL : UNKNOWN;
        }
        if (left.isNull() || right.isNull()) {
            return NULL;
        }
        if (left.kind == Kind.EXACT && right.kind == Kind.EXACT) {
            switch (op) {
                case ADD:
                    return exact(left.exact.add(right.exact));
                case SUBTRACT:
                    return exact(left.exact.subtract(right.exact));
                case MULTIPLY:
                    return exact(left.exact.multiply(right.exact));
                case DIVIDE:
                    if (right.exact.signum() == 0) {
                        return ansi ? UNKNOWN : NULL;
                    }
                    return exact(left.exact.divide(right.exact, MathContext.DECIMAL128));
                default:
                    return UNKNOWN;
            }
        }
        double l = left.doubleValue();
        double r = right.doubleValue();
        switch (op) {
            case ADD:
                return ofDouble(l + r);
            case SUBTRACT:
                return ofDouble(l - r);
            case MULTIPLY:
                return ofDouble(l * r);
            case DIVIDE:
                // Spark's Divide: a zero divisor is NULL (an error in ANSI mode), never an infinity
                if (r == 0.0) {
                    return ansi ? UNKNOWN : NULL;
                }
                return ofDouble(l / r);
            default:
                return UNKNOWN;
        }
    }

    /** The value at the type of the node that produced it. */
    private static SparkConstantDouble coerce(SparkConstantDouble value, Type type, boolean ansi) {
        if (value.kind == Kind.NULL || type == null) {
            return value;
        }
        if (type.isStringType()) {
            return value.kind == Kind.STRING ? value : UNKNOWN;
        }
        if (value.kind == Kind.STRING) {
            if (type.isDouble() || type.isFloat()) {
                SparkConstantDouble parsed = stringToDouble(value.string, ansi);
                return parsed.kind == Kind.DOUBLE && type.isFloat() ? ofDouble((float) parsed.value) : parsed;
            }
            return UNKNOWN;
        }
        if (type.isDouble()) {
            return value.kind == Kind.DOUBLE ? value : ofDouble(value.exact.doubleValue());
        }
        if (type.isFloat()) {
            return ofDouble((float) value.doubleValue());
        }
        if (type.isDecimalV3()) {
            if (value.kind != Kind.EXACT) {
                // Spark's DOUBLE to DECIMAL cast is not mirrored here
                return UNKNOWN;
            }
            ScalarType decimal = (ScalarType) type;
            BigDecimal rounded = value.exact.setScale(decimal.getScalarScale(), RoundingMode.HALF_UP);
            if (rounded.precision() - rounded.scale() > decimal.getScalarPrecision() - decimal.getScalarScale()) {
                // an overflow: NULL in LEGACY, an error in ANSI; the backend decides
                return UNKNOWN;
            }
            return exact(rounded);
        }
        if (type.isIntegerType() || type.isLargeIntType()) {
            if (value.kind != Kind.EXACT || value.exact.stripTrailingZeros().scale() > 0) {
                return UNKNOWN;
            }
            // an integral result outside BIGINT wraps in LEGACY and raises in ANSI: the backend decides
            boolean fits = value.exact.compareTo(BigDecimal.valueOf(Long.MIN_VALUE)) >= 0
                    && value.exact.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) <= 0;
            return fits || type.isLargeIntType() ? value : UNKNOWN;
        }
        return UNKNOWN;
    }
}
