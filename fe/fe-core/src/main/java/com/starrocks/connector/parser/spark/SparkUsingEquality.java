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

import com.starrocks.connector.parser.spark.function.SparkComplexComparisons;
import com.starrocks.connector.parser.spark.plan.SparkFloatingKeys;
import com.starrocks.sql.analyzer.ResolvedField;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FieldReference;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.type.Type;

/**
 * Batch 33 P31-122 (audit-b33-fix3.md): the equality {@code left.c = right.c} that the analyzer makes of a column of a
 * USING or NATURAL join of the Spark dialect, when the column holds a FLOAT/DOUBLE or is a STRUCT. The analyzer makes it
 * without a dialect, so it compared the native keys: -0.0 did not match 0.0 and NaN did not match NaN, where the same
 * join with ON did (batch 21). It is an EqualTo of Spark; the class tells the rewrite
 * ({@code SparkFloatingComparisons#rewriteComparison}) that the operands belong to the two sides of a join, which it
 * could not see of two subqueries without an alias. Any other column keeps the native predicate and plan.
 *
 * <p>FULL JOIN USING has no predicate in the analyzer, see {@code SparkFloatingKeys#usingEquality}.
 */
public final class SparkUsingEquality extends BinaryPredicate {
    private SparkUsingEquality(Expr left, Expr right, SparkSemantics semantics) {
        super(BinaryType.EQ, left, right);
        setDialectContext(semantics);
    }

    private SparkUsingEquality(SparkUsingEquality other) {
        super(other);
    }

    @Override
    public Expr clone() {
        return new SparkUsingEquality(this);
    }

    /**
     * Marks the equalities of a USING condition that need a Spark key.
     *
     * @param usingEqual the condition of {@code QueryAnalyzer#analyzeJoinUsing}: an equality per column, joined by AND
     */
    public static Expr mark(JoinRelation join, Expr usingEqual, Scope left, Scope right) {
        return join.getDialectContext() instanceof SparkSemantics semantics
                ? mark(usingEqual, semantics, left, right) : usingEqual;
    }

    private static Expr mark(Expr expr, SparkSemantics semantics, Scope left, Scope right) {
        if (expr instanceof CompoundPredicate) {
            for (int i = 0; i < expr.getChildren().size(); i++) {
                expr.setChild(i, mark(expr.getChild(i), semantics, left, right));
            }
            return expr;
        }
        SlotRef column = new SlotRef(null, ((SlotRef) expr.getChild(0)).getColName());
        ResolvedField leftField = left.resolveField(column);
        ResolvedField rightField = right.resolveField(column);
        Type leftType = leftField.getField().getType();
        Type rightType = rightField.getField().getType();
        if (isStruct(leftType) && isStruct(rightType) && leftField.getScope() == left && rightField.getScope() == right) {
            // a STRUCT column resolves by its name only (Field#canResolve: a.b may be a field of the column a), which is
            // ambiguous in the scope of both sides; its position is not
            return new SparkUsingEquality(new FieldReference(leftField.getRelationFieldIndex(), null),
                    new FieldReference(left.getRelationFields().size() + rightField.getRelationFieldIndex(), null),
                    semantics);
        }
        if (SparkFloatingKeys.isFloatingKey(leftType) || SparkFloatingKeys.isFloatingKey(rightType)) {
            return new SparkUsingEquality(expr.getChild(0), expr.getChild(1), semantics);
        }
        return expr;
    }

    private static boolean isStruct(Type type) {
        return type.isStructType() && SparkComplexComparisons.isComparable(type);
    }
}
