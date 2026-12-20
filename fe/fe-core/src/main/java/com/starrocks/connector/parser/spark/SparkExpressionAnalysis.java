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
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LambdaFunctionExpr;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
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
    /** The trailing zeros of the fraction of a StarRocks DATETIME string, see {@link #timestampString}. */
    public static final String TIMESTAMP_FRACTION_ZEROS = "(\\.[0-9]*[1-9])0+$|\\.0+$";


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
            node.setChild(0, sparkCast(node.getChild(0), common.get(), semantics));
            node.setChild(1, sparkCast(node.getChild(1), common.get(), semantics));
            if (common.get().isBinaryType() && allConstant(node)) {
                // batch 31 P31-26 (R2 P0-01/P0-03): BINARY compares byte by byte in Spark (' ' > X'001F' is true,
                // CAST('1' AS BINARY) = '1' is true). The StarRocks constant folding of two VARBINARY constants is
                // wrong (ConstantOperator#compareTo answers -1 for any VARBINARY pair, so X'31' = X'31' folds to
                // false; a column compares right), so a comparison of constants reads hex() of both sides: the order
                // of the upper case hex text is the byte order. Native defect, reported in audit-b31-fix5.md
                node.setChild(0, hexOf(node.getChild(0)));
                node.setChild(1, hexOf(node.getChild(1)));
            }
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
        // batch 31 P31-25 (R2 P1-01): the operands have no common type in Spark, where StarRocks casts one of them
        // (a number or a BOOLEAN with a DATE/TIMESTAMP/BINARY, a DATE/TIMESTAMP with a BINARY, a BOOLEAN with a
        // number for an ordering comparison). Measured on 3.5.2 and 4.2.0 with and without ANSI: CAST(1 AS INT) =
        // DATE, CAST(1 AS BIGINT) < TIMESTAMP, X'01' = CAST(1 AS INT), true = DATE, CAST(1 AS INT) < true
        Family leftFamily = family(left);
        Family rightFamily = family(right);
        boolean sparkMismatch = incompatible(leftFamily, rightFamily, false, semantics.ansi())
                || pair(leftFamily, rightFamily, Family.NUMERIC, Family.BOOLEAN);
        if (sparkMismatch) {
            throw sparkBinaryOpDiffTypes(node, left, right);
        }
    }

    /** InTypeCoercion (TypeCoercionHelper.scala:261-305) casts the value and the list to their wider type. */
    public static void analyzeInPredicate(InPredicate node, SparkSemantics semantics) {
        List<Expr> subqueries = Lists.newArrayList();
        node.collect(arg -> arg instanceof Subquery, subqueries);
        if (!subqueries.isEmpty()) {
            analyzeInSubquery(node, semantics);
            return;
        }
        List<Type> types = node.getChildren().stream().map(Expr::getType).collect(Collectors.toList());
        Optional<Type> common = SparkTypeCoercion.widerCommon(types, semantics.ansi(), semantics.version());
        if (common.isEmpty()) {
            // batch 31 P31-25 (R2 P1-02): Spark's In requires one type; without a wider type it is DATA_DIFF_TYPES
            // (measured: CAST(1 AS INT) IN (true), IN (DATE), X'01' IN ('a') without ANSI, 'a' IN (true) without
            // ANSI). Other pairs keep the StarRocks rule.
            for (int i = 1; i < types.size(); i++) {
                if (incompatible(family(types.get(0)), family(types.get(i)), true, semantics.ansi())) {
                    throw sparkInDataDiffTypes(node, types);
                }
            }
            return;
        }
        boolean hex = common.get().isBinaryType() && allConstant(node);
        for (int i = 0; i < node.getChildren().size(); i++) {
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics));
            if (hex) {
                // batch 31 P31-26: as in a comparison, BINARY values are compared through their hex text
                node.setChild(i, hexOf(node.getChild(i)));
            }
        }
    }

    /**
     * Batch 31 P31-29 (R1/R2 item K): {@code x IN (SELECT c ...)} compares at the wider type of x and c, as a list
     * does (InSubquery of InTypeCoercion): with ANSI a STRING column of the subquery and a number are a BIGINT or a
     * DOUBLE, so {@code 1 IN (SELECT '1.0')} raises CAST_INVALID_INPUT; without ANSI a number and a STRING compare as
     * strings, a DOUBLE written as Spark writes it ({@code CAST(1 AS DOUBLE) IN (SELECT '1')} is false; measured on
     * 4.2.0). The subquery column gets the Spark cast when its query block can take it
     * ({@link SparkSetOperations#castColumn}); otherwise the StarRocks rule stays, as before.
     */
    private static void analyzeInSubquery(InPredicate node, SparkSemantics semantics) {
        if (node.getChildren().size() != 2 || !(node.getChild(1) instanceof Subquery subquery)) {
            return;
        }
        QueryRelation query = subquery.getQueryStatement().getQueryRelation();
        if (query.getRelationFields().size() != 1) {
            return;
        }
        Type left = node.getChild(0).getType();
        Type right = query.getRelationFields().getFieldByIndex(0).getType();
        Optional<Type> common = SparkTypeCoercion.widerCommon(List.of(left, right), semantics.ansi(),
                semantics.version());
        if (common.isEmpty() || (common.get().equals(right) && common.get().equals(left))) {
            return;
        }
        Type target = common.get();
        boolean columnHasTarget = right.equals(target) || (right.isStringType() && target.isStringType());
        if (!columnHasTarget) {
            if (!SparkSetOperations.castColumn(query, 0, target, semantics)) {
                return;
            }
            subquery.setType(target);
        }
        node.setChild(0, sparkCast(node.getChild(0), target, semantics));
    }

    /** The type families of the Spark type checks of P31-25. */
    enum Family { NUMERIC, BOOLEAN, DATE, TIMESTAMP, BINARY, STRING, OTHER }

    static Family family(Type type) {
        if (type == null || type.isNull()) {
            return Family.OTHER;
        }
        if (type.isBoolean()) {
            return Family.BOOLEAN;
        }
        if (type.isNumericType()) {
            return Family.NUMERIC;
        }
        if (type.isDatetime()) {
            return Family.TIMESTAMP;
        }
        if (type.isDate()) {
            return Family.DATE;
        }
        if (type.isBinaryType()) {
            return Family.BINARY;
        }
        if (type.isStringType()) {
            return Family.STRING;
        }
        return Family.OTHER;
    }

    /**
     * Two families that Spark cannot bring to one type in a comparison or an IN list. A BOOLEAN with a number is an
     * IN error in every mode (In has no boolean equality rule); for a comparison the caller decides. Without ANSI a
     * string has no wider type with a BOOLEAN or a BINARY (TypeCoercion.stringPromotion), which only In checks.
     */
    static boolean incompatible(Family a, Family b, boolean in, boolean ansi) {
        if (a == Family.OTHER || b == Family.OTHER || a == b) {
            return false;
        }
        if (in && !ansi && (pair(a, b, Family.STRING, Family.BOOLEAN) || pair(a, b, Family.STRING, Family.BINARY))) {
            return true;
        }
        if (in && pair(a, b, Family.NUMERIC, Family.BOOLEAN)) {
            return true;
        }
        boolean aScalar = a == Family.NUMERIC || a == Family.BOOLEAN;
        boolean bScalar = b == Family.NUMERIC || b == Family.BOOLEAN;
        boolean aTemporal = a == Family.DATE || a == Family.TIMESTAMP;
        boolean bTemporal = b == Family.DATE || b == Family.TIMESTAMP;
        return (aScalar && (bTemporal || b == Family.BINARY)) || (bScalar && (aTemporal || a == Family.BINARY))
                || (aTemporal && b == Family.BINARY) || (bTemporal && a == Family.BINARY);
    }

    private static boolean pair(Family a, Family b, Family x, Family y) {
        return (a == x && b == y) || (a == y && b == x);
    }

    private static boolean allConstant(Expr node) {
        return node.getChildren().stream().allMatch(Expr::isConstant);
    }

    /** hex(value) of a VARBINARY value, resolved (P31-26). */
    private static Expr hexOf(Expr value) {
        FunctionCallExpr hex = new FunctionCallExpr("hex", Lists.newArrayList(value));
        hex.setType(VarcharType.VARCHAR);
        return resolved(hex);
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

    /**
     * The conversion of {@link #sparkCast(Expr, Type, boolean)}, where a BOOLEAN, DOUBLE or FLOAT that becomes a
     * string is rendered as Spark renders it ({@code 1.0}, {@code true}; batch 31 P31-27, R2 P0-06/P0-03: CASE
     * WHEN true THEN CAST(1 AS FLOAT) ELSE '2' END is 1.0, CAST(1 AS FLOAT) IN ('1') is false without ANSI). The
     * StarRocks cast renders 1 and 1/0.
     */
    static Expr sparkCast(Expr child, Type target, SparkSemantics semantics) {
        Type source = child.getType();
        if (target.isStringType() && source != null && source.isDatetime()) {
            return timestampString(child);
        }
        if (target.isStringType() && source != null && !source.isStringType()) {
            String function = source.isBoolean() ? FunctionSet.SPARK_BOOL_TO_STRING
                    : source.isDouble() ? FunctionSet.SPARK_DOUBLE_TO_STRING
                    : source.isFloat() ? FunctionSet.SPARK_FLOAT_TO_STRING : null;
            if (function != null) {
                List<Expr> args = Lists.newArrayList(child);
                if (!source.isBoolean()) {
                    args.add(new IntLiteral(semantics.digitMode().code(), IntegerType.TINYINT));
                }
                FunctionCallExpr rendered = new FunctionCallExpr(function, args);
                rendered.setType(VarcharType.VARCHAR);
                return resolved(rendered);
            }
        }
        return sparkCast(child, target, semantics.ansi());
    }

    /**
     * Batch 31 P31-32 (R2 P0-22/P0-34): the STRING of a TIMESTAMP as Spark writes it, with the trailing zeros of
     * the fraction removed ({@code 1996-09-09 10:11:12.4}; Spark's TimestampFormatter uses the fraction pattern
     * {@code [.SSSSSS]} with optional digits), where the StarRocks cast writes six digits. The StarRocks cast already
     * leaves out a zero fraction, so the expression only removes trailing zeros after the point:
     * {@code regexp_replace(CAST(ts AS STRING), '(\.[0-9]*[1-9])0+$|\.0+$', '\1')}.
     */
    public static Expr timestampString(Expr timestamp) {
        Expr text = timestamp.getType().isStringType() ? timestamp : new CastExpr(VarcharType.VARCHAR, timestamp);
        text.setType(VarcharType.VARCHAR);
        FunctionCallExpr trimmed = new FunctionCallExpr("regexp_replace", Lists.newArrayList(text,
                new StringLiteral(TIMESTAMP_FRACTION_ZEROS), new StringLiteral("\\1")));
        trimmed.setType(VarcharType.VARCHAR);
        return resolved(trimmed);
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
        // batch 31 P31-79 (R5 postgreSQL/aggregates_part2 9, 10): two NULLs are the BOOLEAN NULL, And/Or cast a
        // NullType operand to their input type (ImplicitTypeCasts); (NULL AND NULL) IS NULL is true
        boolean nulls = left.isNull() && right.isNull();
        if (nulls || (common.isPresent() && common.get().isBoolean())) {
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
            case "map_filter":
                checkMapFilterFunction(node);
                return;
            case "spark_from_unixtime":
            case "next_day":
                // batch 31 P31-42 (R2 P1-06): Spark casts a STRING time to BIGINT and a STRING start to DATE,
                // strictly with ANSI (from_unixtime('aa'), next_day('aa', 'MO') raise CAST_INVALID_INPUT; NULL
                // without ANSI); any other argument type is left to the function
                if (!node.getChildren().isEmpty() && node.getChild(0).getType().isStringType()) {
                    Type start = "next_day".equalsIgnoreCase(name) ? DateType.DATE : IntegerType.BIGINT;
                    node.setChild(0, sparkCast(node.getChild(0), start, SparkSemantics.of(node).ansi()));
                }
                return;
            case "left":
            case "right":
            case "lpad":
            case "rpad":
            case "sha2":
                // batch 31 P31-42 (R2 P1-06): Spark casts a STRING length or bit length to INT, strictly with ANSI
                // (left('abcd', 'a') raises CAST_INVALID_INPUT; without ANSI it is NULL, as before)
                if (node.getChildren().size() >= 2 && node.getChild(1).getType().isStringType()) {
                    SparkSemantics semantics = SparkSemantics.of(node);
                    node.setChild(1, sparkCast(node.getChild(1), IntegerType.INT, semantics.ansi()));
                }
                return;
            case "hour":
            case "minute":
            case "second":
                // batch 31 P31-28 (R2 P0-23..25): Spark casts a string argument to TIMESTAMP, so a time of day
                // ('10:11:12') is today at that time and hour('10:11:12') is 10; the StarRocks function read 0
                if (node.getChildren().size() == 1 && node.getChild(0).getType().isStringType()) {
                    SparkSemantics semantics = SparkSemantics.of(node);
                    node.setChild(0, sparkCast(node.getChild(0), DateType.DATETIME, semantics.ansi()));
                }
                return;
            default:
        }
    }

    /**
     * Batch 31 P31-68 (R4 P1 higher-order-functions:58): a second argument of map_filter that is not a lambda is the
     * body of a lambda in Spark, which must be a BOOLEAN: {@code map_filter(map('a', 1), array(true))} is
     * UNEXPECTED_INPUT_TYPE (measured on 3.5.2 and 4.2.0), where the StarRocks map_filter took the array as the filter
     * of the entries.
     */
    private static void checkMapFilterFunction(FunctionCallExpr node) {
        if (node.getChildren().size() != 2 || node.getChild(1) instanceof LambdaFunctionExpr) {
            return;
        }
        Expr filter = node.getChild(1);
        Type type = filter.getType();
        Expr body = filter;
        LambdaFunctionExpr lambdaForm = nativeMapFilterLambda(filter);
        if (lambdaForm != null) {
            // fix8 N36: the analyzer has already turned map_filter(m, (k, v) -> e) into map_filter(m,
            // map_values(map_apply((k, v) -> e, m))) (ExpressionAnalyzer#rewriteHighOrderFunction), so the lambda
            // was written: its body e must be a BOOLEAN; (k, v) -> v of an INT is UNEXPECTED_INPUT_TYPE in Spark
            // ("lambdafunction(...)" has the type "INT"), where StarRocks kept the entries whose value is not 0
            type = type instanceof ArrayType array ? array.getItemType() : null;
            body = lambdaForm.getChild(0);
        } else if (isRepeatedBody(filter)) {
            // fix9 P31-74: map_filter(m, b) of a body b that is not a lambda is map_filter(m, array_repeat(b,
            // map_size(m))) since the parse (SparkCollectionFunctions); b is what Spark checks
            body = filter.getChild(0);
            type = body.getType();
        }
        if (type == null || type.isBoolean() || type.isNull()) {
            return;
        }
        boolean v42 = SparkSemantics.of(node).isV42();
        String lambda = "lambdafunction(" + SparkErrorText.sql(body)
                + ", namedlambdavariable(), namedlambdavariable())";
        throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "
                + "\"map_filter(%s, %s)\" due to data type mismatch: %s requires the \"BOOLEAN\" type, however "
                + "\"%s\" has the type \"%s\".%s",
                SparkErrorText.sql(node.getChild(0)), lambda, v42 ? "The second parameter" : "Parameter 2", lambda,
                sparkTypeName(type), v42 ? " SQLSTATE: 42K09" : "");
    }

    private static boolean isRepeatedBody(Expr filter) {
        return filter instanceof FunctionCallExpr repeat && "array_repeat".equalsIgnoreCase(repeat.getFunctionName())
                && repeat.getChildren().size() == 2 && repeat.getChild(1) instanceof FunctionCallExpr size
                && "map_size".equalsIgnoreCase(size.getFunctionName());
    }

    /** The lambda of the native form map_values(map_apply(lambda, m)) of a written map_filter lambda, or null. */
    private static LambdaFunctionExpr nativeMapFilterLambda(Expr filter) {
        if (filter instanceof FunctionCallExpr values && "map_values".equalsIgnoreCase(values.getFunctionName())
                && values.getChildren().size() == 1 && values.getChild(0) instanceof FunctionCallExpr apply
                && "map_apply".equalsIgnoreCase(apply.getFunctionName()) && !apply.getChildren().isEmpty()
                && apply.getChild(0) instanceof LambdaFunctionExpr lambda) {
            return lambda;
        }
        return null;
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
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics));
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
        node.setChild(1, sparkCast(node.getChild(1), common.get(), semantics));
        node.setChild(2, sparkCast(node.getChild(2), common.get(), semantics));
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
            // batch 31 P31-32: a TIMESTAMP is written as Spark writes it ('$' || TIMESTAMP '... 10:11:12.4')
            node.setChild(i, sparkCast(node.getChild(i), VarcharType.VARCHAR, semantics));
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
        // before the start is cast, so the error shows the start as written
        checkDays(node, semantics);
        if (node.getChild(0).getType().isStringType()) {
            node.setChild(0, sparkCast(node.getChild(0), DateType.DATE, semantics.ansi()));
        }
        if (node.getChild(1).getType().isStringType()) {
            node.setChild(1, sparkCast(node.getChild(1), IntegerType.INT, semantics.ansi()));
        }
    }

    /**
     * Batch 31 P31-54 (R3 P1-01, P1-04): the days of date_add/date_sub are an INT, SMALLINT or TINYINT in Spark
     * (DateAdd.inputTypes, 3.5.2 and 4.2.0): a BIGINT, DECIMAL, DOUBLE, BOOLEAN ... is UNEXPECTED_INPUT_TYPE in every
     * mode ({@code date_add('2011-11-11', 1L)}, {@code 1.0}, {@code 1E1}). A STRING is implicitly cast to INT with
     * ANSI; without ANSI a STRING column is UNEXPECTED_INPUT_TYPE, and a STRING constant is read as an INT by the
     * strict cast at analysis time, SECOND_FUNCTION_ARGUMENT_NOT_INTEGER when it is not one ({@code
     * date_add('2011-11-11', '1.2')}; TypeCoercion's DateAdd rule). The dialect had taken the StarRocks conversions.
     * The rule evaluates the constant and unboxes it, so a STRING NULL constant is 0 days ({@code
     * date_add('2011-11-11', CAST(NULL AS STRING))} is 2011-11-11, measured on both versions).
     */
    private static void checkDays(FunctionCallExpr node, SparkSemantics semantics) {
        Expr days = node.getChild(1);
        Type type = days.getType();
        String function = node.getFunctionName().toLowerCase(Locale.ROOT).equals("days_sub") ? "date_sub" : "date_add";
        if (type.isNull() || type.isTinyint() || type.isSmallint() || type.isInt()) {
            return;
        }
        if (type.isStringType() && semantics.ansi()) {
            return;
        }
        if (type.isStringType() && days instanceof CastExpr cast && cast.getChild(0) instanceof NullLiteral) {
            IntLiteral zero = new IntLiteral(0, IntegerType.INT);
            zero.setDialectContext(days.getDialectContext());
            node.setChild(1, zero);
            return;
        }
        if (type.isStringType() && days instanceof StringLiteral literal) {
            String text = literal.getStringValue().trim();
            try {
                IntLiteral value = new IntLiteral(Integer.parseInt(text), IntegerType.INT);
                value.setDialectContext(days.getDialectContext());
                node.setChild(1, value);
                return;
            } catch (NumberFormatException e) {
                throw new SemanticException("[SECOND_FUNCTION_ARGUMENT_NOT_INTEGER] The second argument of %s function "
                        + "needs to be an integer.%s", function, semantics.isV42() ? " SQLSTATE: 22023" : "");
            }
        }
        boolean v42 = semantics.isV42();
        throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s(%s, %s)\" due to "
                + "data type mismatch: %s requires the (\"INT\" or \"SMALLINT\" or \"TINYINT\") type, however \"%s\" "
                + "has the type \"%s\".%s", function, SparkErrorText.sql(node.getChild(0)), SparkErrorText.sql(days),
                v42 ? "The second parameter" : "Parameter 2", SparkErrorText.sql(days), sparkTypeName(type),
                v42 ? " SQLSTATE: 42K09" : "");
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
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics));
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
            node.setChild(i, sparkCast(node.getChild(i), target, semantics));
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
            node.setChild(i, sparkCast(node.getChild(i), common.get(), semantics));
        }
        if (elseExpr != null) {
            // end was decremented past the ELSE value, so it is the index of that value
            node.setChild(end, sparkCast(elseExpr, common.get(), semantics));
        }
    }

    /** The type name of Spark's data type mismatch messages (the same table as SparkFunctionRewriter). */
    static String sparkTypeName(Type type) {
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

    /** Spark's In of values without one type (P31-25). */
    private static SemanticException sparkInDataDiffTypes(Expr node, List<Type> types) {
        return new SemanticException("[DATATYPE_MISMATCH.DATA_DIFF_TYPES] Cannot resolve \"%s\" due to data "
                + "type mismatch: Input to `in` should all be the same type, but it's [%s].", SparkErrorText.sql(node),
                types.stream().map(t -> "\"" + sparkTypeName(t) + "\"").collect(Collectors.joining(", ")));
    }

    /** The error of the functions whose arguments have no common type (measured: greatest(1,'2')). */
    private static SemanticException sparkDataDiffTypes(Expr node, List<Type> types) {
        return new SemanticException("[DATATYPE_MISMATCH.DATA_DIFF_TYPES] Cannot resolve \"%s\" due to data "
                + "type mismatch: the input types (%s) have no common type.", SparkErrorText.sql(node),
                types.stream().map(SparkExpressionAnalysis::sparkTypeName).collect(Collectors.joining(", ")));
    }
}
