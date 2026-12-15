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
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprUtils;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;

import java.util.List;

/**
 * Batch 21 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch21-float-hash-group.md, audit-b21.md
 * S2, S3): the FLOAT/DOUBLE keys of Spark's NormalizeFloatingNumbers in the plan of a Spark dialect statement.
 *
 * <p>Spark normalizes the key of a join, an aggregate (GROUP BY, DISTINCT, the set operations, which Spark plans as
 * aggregates and semi/anti joins) and a window partition before it hashes or compares it: -0.0 becomes 0.0 and every
 * NaN one NaN, and the keys compare equal when the normalized values are equal (NaN equals NaN). The native hash
 * tables compare the bytes of a GROUP BY, DISTINCT and set operation key (-0.0 and 0.0 two groups, NaN patterns apart)
 * and the hash join and the sets compare with the IEEE == (NaN never matches). The plan therefore gives those keys
 * {@code spark_normalize_floating(x)}, whose bytes are equal exactly when Spark's keys are, where the value is also
 * the output (a group key, a DISTINCT or set operation column: Spark outputs the normalized 0.0 as well), and
 * {@code spark_float_key(x)}, the BIGINT bits of the normalized value, where only the equality matters (the IN
 * subquery). The NOT IN subquery uses {@code spark_float_naaj_key(x)}: Spark's null aware anti join compares the
 * bytes of the value with only NaN canonical, so 0.0 NOT IN (-0.0) is true there (measured on Spark 3.5.2 and 4.2.0,
 * audit-b21.md section 3).
 *
 * <p>A query block or set operation is Spark when the Spark parser built it ({@link Relation#getDialectContext()});
 * the body of a view is read back by the StarRocks parser and keeps the native keys (audit-b21.md, open question).
 * The join keys and the window partition keys are rewritten at analysis time instead, where the expression carries
 * its dialect (SparkFloatingComparisons, SparkDialectHooks#afterVisit), so a view keeps them.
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

    /** {@code spark_normalize_floating(value)}: -0.0 is 0.0, every NaN the canonical NaN, the type of the value. */
    public static CallOperator normalize(ScalarOperator value) {
        return call(FunctionSet.SPARK_NORMALIZE_FLOATING, value.getType(), value);
    }

    /**
     * The BIGINT key of a value: {@code spark_float_key} (-0.0 is 0.0, NaN one value) or, for the NOT IN subquery,
     * {@code spark_float_naaj_key} (NaN one value, -0.0 apart from 0.0).
     */
    public static CallOperator key(ScalarOperator value, boolean nullAwareAntiJoin) {
        return call(nullAwareAntiJoin ? FunctionSet.SPARK_FLOAT_NAAJ_KEY : FunctionSet.SPARK_FLOAT_KEY,
                IntegerType.BIGINT, value);
    }

    private static CallOperator call(String name, Type returnType, ScalarOperator value) {
        Function fn = ExprUtils.getBuiltinFunction(name, new Type[] {value.getType()},
                Function.CompareMode.IS_IDENTICAL);
        Preconditions.checkState(fn != null, "%s(%s) is not registered", name, value.getType());
        return new CallOperator(name, returnType, Lists.newArrayList(value), fn);
    }
}
