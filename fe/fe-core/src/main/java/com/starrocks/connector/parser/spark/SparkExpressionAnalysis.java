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

import com.google.common.collect.Lists;
import com.starrocks.catalog.Function;
import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.type.ArrayType;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.NullType;
import com.starrocks.type.Type;
import com.starrocks.type.VarcharType;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The Spark type coercion of the expression analysis (phase 2, T2), moved verbatim out of
 * {@code ExpressionAnalyzer.Visitor} in batch 5a (batch5a-isolation.md F13f). The native visitor calls the
 * {@code analyze*} entry points behind its {@code SparkSemantics.of(node) != null} gates (F13d); none of these
 * methods reads the visitor state.
 */
public final class SparkExpressionAnalysis {

    private SparkExpressionAnalysis() {
    }

    /**
     * Spark's arithmetic promotion: the children are already analyzed (bottom up), the promoted operand
     * types are written into the expression and the operator itself is left to {@code getArithmeticFunction}.
     * StringPromotionTypeCoercion.scala:44-53 (ANSI off) casts the string operand to DOUBLE; the ANSI rule
     * (AnsiStringPromotionTypeCoercion.scala:56-60, 92-108) casts both operands to the wider type.
     */
    public static void analyzeArithmetic(ArithmeticExpr node) {
        if (node.getChildren().size() != 2) {
            // a unary operator other than the parsed minus; nothing to promote
            return;
        }
        SparkSemantics semantics = SparkSemantics.of(node);
        if (node.getOp() == ArithmeticExpr.Operator.INT_DIVIDE) {
            // IntegralDivide.dataType is LongType (arithmetic.scala:893): the integral operands are widened to
            // BIGINT, because the StarRocks int_divide(int, int) would otherwise keep the operand width.
            node.setChild(0, sparkCastToBigint(node.getChild(0)));
            node.setChild(1, sparkCastToBigint(node.getChild(1)));
        }
        if (node.isDialectUnaryMinus() && semantics.ansi()) {
            // the parser rewrites -x to (-1) * x; Spark's UnaryMinus casts a string operand to DOUBLE under
            // ANSI (AnsiTypeCoercion.implicitCast: StringType with a NumericType expectation is DOUBLE)
            if (node.getChild(1).getType().isStringType()) {
                node.setChild(1, sparkCast(node.getChild(1), FloatType.DOUBLE, true));
            }
        }
        Type left = node.getChild(0).getType();
        Type right = node.getChild(1).getType();
        Optional<Type> promoted = SparkTypeCoercion.arithmetic(left, right, semantics.ansi());
        if (promoted.isEmpty()) {
            if (!left.isStringType() && !right.isStringType()) {
                // no string operand: the StarRocks arithmetic decides (the integer width and the decimal
                // precision are later packages, phase2-T3 and phase2-later)
                return;
            }
            if (semantics.ansi()) {
                // AnsiStringPromotionTypeCoercion found a common type (STRING for two strings, BOOLEAN for
                // a string and a BOOLEAN) that a NUMERIC arithmetic cannot use.
                Type other = left.isStringType() ? right : left;
                String actual = !other.isStringType() && !other.isNull()
                        ? sparkTypeName(other) : "STRING";
                throw sparkBinaryOpWrongType(node, "(\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or "
                        + "\"INTERVAL YEAR TO MONTH\")", actual);
            }
            throw sparkBinaryOpDiffTypes(node, left, right);
        }
        if (semantics.ansi() && node.isDialectTryArithmetic()) {
            // try_add/try_subtract/try_multiply: Spark promotes inside TryEval, a malformed string is NULL
            // (batch 29, audit-b29.md section 13; SparkTypeCoercion.tryCastTo)
            node.setChild(0, resolved(SparkTypeCoercion.tryCastTo(node.getChild(0), promoted.get())));
            node.setChild(1, resolved(SparkTypeCoercion.tryCastTo(node.getChild(1), promoted.get())));
        } else if (semantics.ansi()) {
            node.setChild(0, sparkCast(node.getChild(0), promoted.get(), true));
            node.setChild(1, sparkCast(node.getChild(1), promoted.get(), true));
        } else {
            // only the string operand is cast, the other one keeps its type as in Spark
            if (left.isStringType()) {
                node.setChild(0, sparkCast(node.getChild(0), FloatType.DOUBLE, false));
            }
            if (right.isStringType()) {
                node.setChild(1, sparkCast(node.getChild(1), FloatType.DOUBLE, false));
            }
        }
    }

    /** Spark casts an integral operand of {@code div} to BIGINT; a string or decimal operand is left alone. */
    private static Expr sparkCastToBigint(Expr child) {
        Type type = child.getType();
        if (type.isIntegerType() && !type.isBigint()) {
            return sparkCast(child, IntegerType.BIGINT, false);
        }
        return child;
    }

    /**
     * Spark's comparison promotion: PromotionStrings casts both sides to the common type
     * (TypeCoercion.scala:336-346, AnsiTypeCoercion.scala:222-232, StringPromotionTypeCoercion.scala:55-63).
     * A BOOLEAN and a number have no common type: without ANSI {@code BooleanEqualityTypeCoercion} casts the
     * BOOLEAN to the number for EqualTo/EqualNullSafe, with ANSI the same comparison is a data type mismatch.
     */
    public static void analyzeComparison(BinaryPredicate node) {
        SparkSemantics semantics = SparkSemantics.of(node);
        Type left = node.getChild(0).getType();
        Type right = node.getChild(1).getType();
        Optional<Type> common = SparkTypeCoercion.comparison(left, right, semantics.ansi());
        if (common.isPresent()) {
            node.setChild(0, sparkCast(node.getChild(0), common.get(), semantics.ansi()));
            node.setChild(1, sparkCast(node.getChild(1), common.get(), semantics.ansi()));
            return;
        }
        boolean leftBoolean = left.isBoolean();
        boolean rightBoolean = right.isBoolean();
        if (leftBoolean != rightBoolean) {
            Type other = leftBoolean ? right : left;
            if (other.isNumericType()) {
                if (semantics.ansi()) {
                    // AnsiTypeCoercion has no boolean equality rule: (true = 1) is BINARY_OP_DIFF_TYPES
                    throw sparkBinaryOpDiffTypes(node, left, right);
                }
                BinaryType op = node.getOp();
                if (op == BinaryType.EQ || op == BinaryType.NE || op == BinaryType.EQ_FOR_NULL) {
                    int booleanIndex = leftBoolean ? 0 : 1;
                    node.setChild(booleanIndex, sparkCast(node.getChild(booleanIndex), other, false));
                    return;
                }
            }
        }
        if (left.isStringType() || right.isStringType()) {
            throw sparkBinaryOpDiffTypes(node, left, right);
        }
    }

    /** InTypeCoercion (TypeCoercionHelper.scala:261-305) casts the value and the list to their wider type. */
    public static void analyzeInPredicate(InPredicate node, SparkSemantics semantics) {
        List<Expr> subqueries = Lists.newArrayList();
        node.collect(arg -> arg instanceof Subquery, subqueries);
        if (!subqueries.isEmpty()) {
            // an IN subquery is resolved by the StarRocks rule
            return;
        }
        List<Type> types = node.getChildren().stream().map(Expr::getType).collect(Collectors.toList());
        Optional<Type> common = SparkTypeCoercion.widerCommon(types, semantics.ansi(), semantics.version());
        if (common.isEmpty()) {
            return;
        }
        for (int i = 0; i < node.getChildren().size(); i++) {
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics.ansi()));
        }
    }

    /**
     * The conversion of {@link SparkTypeCoercion#castTo} with its string functions resolved. The children of
     * the node being visited are already analyzed, so the call the coercion inserts is never visited by this
     * analyzer; its {@code fn} has to be set here because {@code FunctionCallExpr#isAggregateFunction} (run by
     * the select analysis after this) requires it.
     */
    private static Expr sparkCast(Expr child, Type target, boolean ansi) {
        return resolved(SparkTypeCoercion.castTo(child, target, ansi));
    }

    /** Binds the backend functions of the spark_string_to_* calls a conversion added. */
    private static Expr resolved(Expr cast) {
        List<Expr> calls = Lists.newArrayList();
        cast.collect(arg -> arg instanceof FunctionCallExpr, calls);
        for (Expr callExpr : calls) {
            FunctionCallExpr call = (FunctionCallExpr) callExpr;
            if (call.getFn() != null) {
                continue;
            }
            Type[] argumentTypes = call.getChildren().stream().map(Expr::getType).toArray(Type[]::new);
            Function function = ExprUtils.getBuiltinFunction(call.getFunctionName(), argumentTypes,
                    Function.CompareMode.IS_NONSTRICT_SUPERTYPE_OF);
            if (function != null) {
                call.setFn(function);
            }
        }
        return cast;
    }

    /**
     * AND/OR operands must be BOOLEAN. Spark does not promote a number to BOOLEAN in either mode; a string
     * is promoted to BOOLEAN only in ANSI mode (AnsiStringPromotionTypeCoercion.scala:56-60, 92-108).
     */
    public static void analyzeCompoundPredicate(CompoundPredicate node) {
        if (node.getChildren().size() != 2) {
            // NOT, whose operand Spark also requires to be BOOLEAN; out of this package
            return;
        }
        SparkSemantics semantics = SparkSemantics.of(node);
        Type left = node.getChild(0).getType();
        Type right = node.getChild(1).getType();
        Optional<Type> common = SparkTypeCoercion.wider(left, right, semantics.ansi(), semantics.version());
        if (common.isPresent() && common.get().isBoolean()) {
            node.setChild(0, sparkCast(node.getChild(0), BooleanType.BOOLEAN, semantics.ansi()));
            node.setChild(1, sparkCast(node.getChild(1), BooleanType.BOOLEAN, semantics.ansi()));
            return;
        }
        if (left.equals(right) && !left.isBoolean() && !left.isNull()) {
            // Spark's other error class: the operator requires BOOLEAN (measured on "1 and 1")
            throw sparkBinaryOpWrongType(node, "\"BOOLEAN\"", sparkTypeName(left));
        }
        throw sparkBinaryOpDiffTypes(node, left, right);
    }

    /**
     * The Spark argument promotion of the functions whose Spark rule differs from the StarRocks assignment
     * rule: coalesce/ifnull and if (CaseWhenTypeCoercion/IfTypeCoercion), concat (ConcatTypeCoercion), and the
     * days_add/days_sub calls the parser builds for date_add/date_sub (DateTimeOperationsTypeCoercion).
     *
     * <p>Each function is handled exactly once: nvl is renamed to ifnull at parse time, nvl2 becomes an if(),
     * and nullif is rewritten by {@link SparkFunctionRewriter} into an if() which this branch then handles.
     * The CASE expression is a CaseExpr, not a call, and is handled by {@code visitCaseWhenExpr}.
     */
    public static void analyzeFunctionArguments(FunctionCallExpr node) {
        String name = node.getFunctionName();
        if (name == null) {
            return;
        }
        switch (name.toLowerCase(Locale.ROOT)) {
            case "coalesce":
            case "ifnull":
                analyzeSparkCoalesce(node);
                return;
            case "if":
                if (node.getChildren().size() == 3) {
                    analyzeSparkIf(node);
                }
                return;
            case "concat":
                analyzeSparkConcat(node);
                return;
            case "days_add":
            case "days_sub":
                analyzeSparkDateArithmetic(node);
                return;
            case "abs":
                analyzeSparkAbs(node);
                return;
            default:
        }
    }

    /** findWiderCommonType of the arguments (Coalesce/CaseWhenTypeCoercion, TypeCoercionHelper.scala:498-542). */
    private static void analyzeSparkCoalesce(FunctionCallExpr node) {
        SparkSemantics semantics = SparkSemantics.of(node);
        List<Type> types = node.getChildren().stream().map(Expr::getType).collect(Collectors.toList());
        Optional<Type> common = SparkTypeCoercion.widerCommon(types, semantics.ansi(), semantics.version());
        if (common.isEmpty()) {
            throw sparkDataDiffTypes(node, types);
        }
        for (int i = 0; i < node.getChildren().size(); i++) {
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics.ansi()));
        }
    }

    /**
     * Spark's implicit cast of a string argument to the numeric type expected by {@code abs} (DoubleType in
     * AnsiTypeCoercion.implicitCast and in the measured non ANSI result, t2.sql line 18).
     */
    private static void analyzeSparkAbs(FunctionCallExpr node) {
        if (node.getChildren().size() != 1 || !node.getChild(0).getType().isStringType()) {
            return;
        }
        SparkSemantics semantics = SparkSemantics.of(node);
        node.setChild(0, sparkCast(node.getChild(0), FloatType.DOUBLE, semantics.ansi()));
    }

    /** findWiderTypeForTwo of the two branches (IfTypeCoercion, TypeCoercionHelper.scala:521-542). */
    private static void analyzeSparkIf(FunctionCallExpr node) {
        SparkSemantics semantics = SparkSemantics.of(node);
        Type left = node.getChild(1).getType();
        Type right = node.getChild(2).getType();
        Optional<Type> common = SparkTypeCoercion.wider(left, right, semantics.ansi(), semantics.version());
        if (common.isEmpty()) {
            throw sparkDataDiffTypes(node, Lists.newArrayList(left, right));
        }
        node.setChild(1, sparkCast(node.getChild(1), common.get(), semantics.ansi()));
        node.setChild(2, sparkCast(node.getChild(2), common.get(), semantics.ansi()));
    }

    /**
     * ConcatTypeCoercion (TypeCoercionHelper.scala:426-448) casts a non string argument to the string type. An
     * array argument selects the array form the analysis time rewrite builds, and a BOOLEAN/DOUBLE/FLOAT is
     * rendered by that rewrite with Spark's own function, so both are left alone here.
     */
    private static void analyzeSparkConcat(FunctionCallExpr node) {
        for (Expr child : node.getChildren()) {
            if (child.getType().isArrayType()) {
                return;
            }
        }
        SparkSemantics semantics = SparkSemantics.of(node);
        for (int i = 0; i < node.getChildren().size(); i++) {
            Type type = node.getChild(i).getType();
            if (type.isStringType() || type.isBoolean() || type.isFloatingPointType() || type.isNull()
                    || type.isBinaryType()) {
                continue;
            }
            node.setChild(i, sparkCast(node.getChild(i), VarcharType.VARCHAR, semantics.ansi()));
        }
    }

    /**
     * DateTimeOperationsTypeCoercion (TypeCoercionHelper.scala:684-701) casts a string start date to DATE; the
     * days argument is an integer, so a string is implicitly cast to INT as Spark does for a fixed input type.
     */
    private static void analyzeSparkDateArithmetic(FunctionCallExpr node) {
        if (node.getChildren().size() != 2) {
            return;
        }
        SparkSemantics semantics = SparkSemantics.of(node);
        if (node.getChild(0).getType().isStringType()) {
            node.setChild(0, sparkCast(node.getChild(0), DateType.DATE, semantics.ansi()));
        }
        if (node.getChild(1).getType().isStringType()) {
            node.setChild(1, sparkCast(node.getChild(1), IntegerType.INT, semantics.ansi()));
        }
    }

    /**
     * CreateArray (TypeCoercionHelper.scala:137-184) uses findWiderCommonType; the element conversion is
     * written into the expression. The array(...) of the parser is an ArrayExpr, not a call, so this branch is
     * in {@code ExpressionAnalyzer.Visitor#visitArrayExpr}.
     */
    public static void analyzeArray(ArrayExpr node) {
        if (node.getChildren().isEmpty()) {
            node.setType(ArrayType.ARRAY_NULL);
            return;
        }
        SparkSemantics semantics = SparkSemantics.of(node);
        List<Type> types = node.getChildren().stream().map(Expr::getType).collect(Collectors.toList());
        Optional<Type> common = SparkTypeCoercion.widerCommon(types, semantics.ansi(), semantics.version());
        if (common.isEmpty()) {
            throw sparkDataDiffTypes(node, types);
        }
        for (int i = 0; i < node.getChildren().size(); i++) {
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics.ansi()));
        }
        node.setType(new ArrayType(common.get()));
    }

    /** CreateMap (TypeCoercionHelper.scala:137-184): the keys and the values are unified separately. */
    public static void analyzeMap(MapExpr node) {
        if (node.getChildren().isEmpty()) {
            node.setType(new MapType(NullType.NULL, NullType.NULL));
            return;
        }
        SparkSemantics semantics = SparkSemantics.of(node);
        List<Type> keys = Lists.newArrayList();
        List<Type> values = Lists.newArrayList();
        for (int i = 0; i < node.getChildren().size(); i += 2) {
            keys.add(node.getChild(i).getType());
            values.add(node.getChild(i + 1).getType());
        }
        Optional<Type> keyType = SparkTypeCoercion.widerCommon(keys, semantics.ansi(), semantics.version());
        Optional<Type> valueType = SparkTypeCoercion.widerCommon(values, semantics.ansi(), semantics.version());
        if (keyType.isEmpty() || valueType.isEmpty()) {
            throw sparkDataDiffTypes(node,
                    node.getChildren().stream().map(Expr::getType).collect(Collectors.toList()));
        }
        if (!keyType.get().isValidMapKeyType()) {
            throw new SemanticException("Map key doesn't support type: " + keyType.get(), node.getPos());
        }
        for (int i = 0; i < node.getChildren().size(); i++) {
            Type target = (i % 2 == 0) ? keyType.get() : valueType.get();
            node.setChild(i, sparkCast(node.getChild(i), target, semantics.ansi()));
        }
        node.setType(new MapType(keyType.get(), valueType.get()));
    }

    /**
     * CaseWhenTypeCoercion (TypeCoercionHelper.scala:498-519): the THEN values and the ELSE value are unified
     * with findWiderCommonType and every branch gets the conversion. The WHEN conditions keep the StarRocks
     * check in {@code ExpressionAnalyzer.Visitor#visitCaseWhenExpr}.
     */
    public static void analyzeCaseWhenResult(CaseExpr node, int start, int end, Expr elseExpr) {
        SparkSemantics semantics = SparkSemantics.of(node);
        List<Type> types = Lists.newArrayList();
        for (int i = start + 1; i < end; i += 2) {
            types.add(node.getChild(i).getType());
        }
        if (elseExpr != null) {
            types.add(elseExpr.getType());
        }
        Optional<Type> common = SparkTypeCoercion.widerCommon(types, semantics.ansi(), semantics.version());
        if (common.isEmpty()) {
            throw sparkDataDiffTypes(node, types);
        }
        for (int i = start + 1; i < end; i += 2) {
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics.ansi()));
        }
        if (elseExpr != null) {
            // end was decremented past the ELSE value, so it is the index of that value
            node.setChild(end, sparkCast(elseExpr, common.get(), semantics.ansi()));
        }
    }

    /** The type name of Spark's data type mismatch messages (the same table as SparkFunctionRewriter). */
    private static String sparkTypeName(Type type) {
        if (type == null || type.isNull()) {
            return "VOID";
        }
        if (type.isDatetime()) {
            return "TIMESTAMP";
        }
        if (type.isStringType()) {
            return "STRING";
        }
        if (type.isLargeIntType()) {
            return "DECIMAL(38,0)";
        }
        if (type.isDecimalV3()) {
            return type.toSql().toUpperCase(Locale.ROOT).replace(" ", "");
        }
        if (type.isScalarType() && (type.isIntegerType() || type.isFloatingPointType() || type.isBoolean()
                || type.isDate())) {
            return type.getPrimitiveType().name();
        }
        return type.toSql().toUpperCase(Locale.ROOT);
    }

    private static SemanticException sparkBinaryOpDiffTypes(Expr node, Type left, Type right) {
        return new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve \"%s\" due to "
                + "data type mismatch: the left and right operands of the binary operator have incompatible "
                + "types (\"%s\" and \"%s\").", SparkErrorText.sql(node), sparkTypeName(left), sparkTypeName(right));
    }

    private static SemanticException sparkBinaryOpWrongType(Expr node, String required, String actual) {
        return new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Cannot resolve \"%s\" due to "
                + "data type mismatch: the binary operator requires the input type %s, not \"%s\".",
                SparkErrorText.sql(node), required, actual);
    }

    /** The error of the functions whose arguments have no common type (measured: greatest(1,'2')). */
    private static SemanticException sparkDataDiffTypes(Expr node, List<Type> types) {
        return new SemanticException("[DATATYPE_MISMATCH.DATA_DIFF_TYPES] Cannot resolve \"%s\" due to data "
                + "type mismatch: the input types (%s) have no common type.", SparkErrorText.sql(node),
                types.stream().map(SparkExpressionAnalysis::sparkTypeName).collect(Collectors.joining(", ")));
    }
}
