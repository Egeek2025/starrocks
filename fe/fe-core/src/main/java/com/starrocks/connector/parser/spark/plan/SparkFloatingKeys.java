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

import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.function.SparkComplexComparisons;
import com.starrocks.sql.analyzer.AnalyzerUtils;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.common.TypeManager;
import com.starrocks.sql.optimizer.operator.scalar.BinaryPredicateOperator;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.CastOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;
import com.starrocks.type.VarcharType;

import java.util.List;

/**
 * Batch 21 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch21-float-hash-group.md, audit-b21.md
 * S2, S3) and batch 33 (audit-b33-fix3.md): the FLOAT/DOUBLE keys of Spark's NormalizeFloatingNumbers in the plan of a
 * Spark dialect statement.
 *
 * <p>Spark normalizes the key of a join, an aggregate (GROUP BY, DISTINCT, the set operations, which Spark plans as
 * aggregates and semi/anti joins) and a window partition before it hashes or compares it: -0.0 becomes 0.0 and every
 * NaN one NaN, and the keys compare equal when the normalized values are equal (NaN equals NaN). The native hash
 * tables compare the bytes of a GROUP BY, DISTINCT and set operation key (-0.0 and 0.0 two groups, NaN patterns apart)
 * and the hash join and the sets compare with the IEEE == (NaN never matches). The plan therefore gives those keys
 * {@code spark_normalize_floating(x)}, whose bytes are equal exactly when Spark's keys are, where the value is also
 * the output (a group key, a DISTINCT or set operation column: Spark outputs the normalized 0.0 as well), and
 * {@code spark_float_key(x)}, the BIGINT bits of the normalized value, where only the equality matters (the IN
 * subquery). Spark's null aware anti join, which is the NOT IN subquery that is a conjunct of a WHERE, HAVING or ON,
 * has no correlation and does not have a constant on the left, uses {@code spark_float_naaj_key(x)}: it compares the
 * bytes of the value with only NaN canonical, so 0.0 NOT IN (-0.0) is true there. Every other NOT IN subquery compares
 * with the = of Spark, as IN does (measured on Spark 3.5.2 and 4.2.0, audit-b21.md section 3, audit-b33-fix4.md).
 *
 * <p>NormalizeFloatingNumbers looks into ARRAY and STRUCT values, whose native keys are their bytes as well. Such a key
 * is {@code spark_complex_normalize(x)}, the value with the numbers inside it normalized, where it is also the output,
 * and {@code spark_complex_key(x)} (batch 33 P31-109) where only the equality matters. The null aware anti join keeps
 * the native comparison of such values, which has the result of Spark. A value without a FLOAT/DOUBLE in it, and one with a
 * MAP, which Spark cannot compare, keep the native key and plan.
 *
 * <p>A query block, a set operation or a join is Spark when the Spark parser built it
 * ({@link Relation#getDialectContext()}); a view of the Spark dialect is read back from its Spark text and is Spark in
 * every session (batch 23). The keys of an ON condition, of USING and of a window partition are rewritten at analysis
 * time instead, where the expression carries its dialect (SparkFloatingComparisons, SparkUsingEquality,
 * SparkDialectHooks#afterVisit); only the keys of FULL JOIN USING, which the analyzer has no predicate for, are built
 * here ({@link #usingEquality}).
 */
public final class SparkFloatingKeys {
    private SparkFloatingKeys() {
    }

    /** Whether the Spark parser built the relation. */
    public static boolean isSpark(Relation relation) {
        return relation != null && relation.getDialectContext() instanceof SparkSemantics;
    }

    /** Whether one of the expressions comes from the Spark parser. */
    public static boolean anySpark(List<? extends Expr> exprs) {
        for (Expr expr : exprs) {
            if (SparkSemantics.of(expr) != null) {
                return true;
            }
        }
        return false;
    }

    public static boolean isFloating(Type type) {
        return type != null && type.isFloatingPointType();
    }

    /** Whether a key of the type is normalized: a FLOAT/DOUBLE, or an ARRAY or STRUCT that Spark orders with one in it. */
    public static boolean isFloatingKey(Type type) {
        return isFloating(type) || SparkComplexComparisons.hasFloatingKey(type);
    }

    /**
     * The value with -0.0 as 0.0 and every NaN as the canonical NaN, of the type of the value:
     * {@code spark_normalize_floating(value)}, or {@code spark_complex_normalize(value)} for an ARRAY or STRUCT.
     */
    public static CallOperator normalize(ScalarOperator value) {
        return call(isFloating(value.getType()) ? FunctionSet.SPARK_NORMALIZE_FLOATING
                : FunctionSet.SPARK_COMPLEX_NORMALIZE, value.getType(), value);
    }

    /**
     * The type at which the values of an IN subquery need a key, or null when the native comparison is right already.
     *
     * <p>IN is a semi join, whose keys Spark normalizes at their common type, also when only one side is a FLOAT/DOUBLE
     * (-0.0 IN (0) is true). The null aware anti join compares the values: only two FLOAT/DOUBLE sides need a key
     * there, for NaN.
     */
    public static Type inSubqueryKeyType(Type value, Type list, boolean nullAwareAntiJoin) {
        if (nullAwareAntiJoin && !(isFloating(value) && isFloating(list))) {
            return null;
        }
        return keyType(value, list, TypeManager.getCompatibleTypeForBetweenAndIn(List.of(value, list), false));
    }

    /**
     * The equality of a column of FULL JOIN USING, which {@code RelationTransformer} builds: of the keys when the Spark
     * parser built the join and a FLOAT/DOUBLE is compared, else of the columns. The output is the coalesce of the
     * columns, not of the keys, as in Spark.
     */
    public static ScalarOperator usingEquality(JoinRelation join, ScalarOperator left, ScalarOperator right) {
        Type type = !isSpark(join) ? null : keyType(left.getType(), right.getType(),
                TypeManager.getCompatibleTypeForBinary(false, left.getType(), right.getType()));
        return type == null ? new BinaryPredicateOperator(BinaryType.EQ, left, right)
                : new BinaryPredicateOperator(BinaryType.EQ, key(left, type, false), key(right, type, false));
    }

    /** The common type the native comparison has when a FLOAT/DOUBLE is compared at it, else null. */
    private static Type keyType(Type left, Type right, Type common) {
        return left.isComplexType() == right.isComplexType() && (isFloatingKey(left) || isFloatingKey(right))
                && isFloatingKey(common) ? common : null;
    }

    /**
     * The key of a value compared at the type: two keys are equal exactly when Spark's keys are. The BIGINT
     * {@code spark_float_key} (-0.0 is 0.0, NaN one value), for the null aware anti join {@code spark_float_naaj_key} (NaN
     * one value, -0.0 apart from 0.0), and the VARCHAR {@code spark_complex_key} of an ARRAY or STRUCT.
     */
    public static CallOperator key(ScalarOperator value, Type type, boolean nullAwareAntiJoin) {
        // the key of a FLOAT is the one of its DOUBLE value
        boolean hasType = type.matchesType(value.getType()) || isFloating(type) && isFloating(value.getType());
        ScalarOperator operand = hasType ? value : new CastOperator(type, value, true);
        if (!isFloating(type)) {
            return call(FunctionSet.SPARK_COMPLEX_KEY, VarcharType.VARCHAR, operand);
        }
        return call(nullAwareAntiJoin ? FunctionSet.SPARK_FLOAT_NAAJ_KEY : FunctionSet.SPARK_FLOAT_KEY,
                IntegerType.BIGINT, operand);
    }

    private static CallOperator call(String name, Type returnType, ScalarOperator value) {
        // a field of an untyped NULL has the type of the function argument that the analyzer resolves for it
        Type[] argument = AnalyzerUtils.replaceNullTypes2Booleans(new Type[] {value.getType()});
        Function fn = ExprUtils.getBuiltinFunction(name, argument, Function.CompareMode.IS_IDENTICAL);
        Preconditions.checkState(fn != null, "%s(%s) is not registered", name, value.getType());
        return new CallOperator(name, returnType, Lists.newArrayList(value), fn);
    }
}
