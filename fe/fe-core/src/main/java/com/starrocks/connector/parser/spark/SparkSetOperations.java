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

import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.RelationFields;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.ExceptRelation;
import com.starrocks.sql.ast.IntersectRelation;
import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.SetOperationRelation;
import com.starrocks.sql.ast.ValuesRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.type.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Batch 31 (audit-b31-fix5.md, P31-29; R1 item K, R2 P1-04 and P0-30): Spark's WidenSetOperationTypes. Each column
 * of a UNION/INTERSECT/EXCEPT gets the wider type of the columns of its operands (findWiderTypeForTwo, folded from
 * the first operand), and an operand whose column has another type is cast with Spark's cast:
 * <ul>
 *   <li>with ANSI a STRING and a number are a BIGINT or a DOUBLE, so a STRING that is not a number raises
 *   CAST_INVALID_INPUT ({@code SELECT 'str' UNION ALL SELECT 1}); the StarRocks plan cast it to NULL;</li>
 *   <li>without ANSI a FLOAT/DOUBLE/BOOLEAN with a STRING is a STRING written as Spark writes it ({@code 2.0},
 *   {@code true}); the StarRocks cast wrote {@code 2}, {@code 1};</li>
 *   <li>a column without a wider type is INCOMPATIBLE_COLUMN_TYPE ({@code SELECT CAST(1 AS TINYINT) UNION SELECT
 *   true}); StarRocks found a common type.</li>
 * </ul>
 * {@code QueryAnalyzer#analyzeSetOperation} calls {@link #coerce} once every operand is analyzed. Only an operand
 * that is a query block or a VALUES list is rewritten (its output expression gets the cast, and the type of its
 * output field follows, so the plan adds no StarRocks cast); any other operand keeps the StarRocks cast.
 */
public final class SparkSetOperations {
    private SparkSetOperations() {
    }

    /**
     * Gives each column of a Spark set operation the Spark wider type, see the class comment.
     *
     * @param outputTypes the column types StarRocks computed, replaced by the Spark types where the operands were
     *                    rewritten
     */
    public static void coerce(SetOperationRelation node, Type[] outputTypes) {
        if (!(node.getDialectContext() instanceof SparkSemantics semantics)) {
            return;
        }
        List<QueryRelation> operands = node.getRelations();
        for (int column = 0; column < outputTypes.length; column++) {
            Type wider = fieldType(operands.get(0), column);
            for (int i = 1; i < operands.size() && wider != null; i++) {
                Type next = fieldType(operands.get(i), column);
                if (next == null) {
                    wider = null;
                    break;
                }
                Optional<Type> common = SparkTypeCoercion.wider(wider, next, semantics.ansi(), semantics.version());
                if (common.isEmpty()) {
                    if (SparkExpressionAnalysis.family(wider) != SparkExpressionAnalysis.Family.OTHER
                            && SparkExpressionAnalysis.family(next) != SparkExpressionAnalysis.Family.OTHER) {
                        throw incompatible(node, column, i, wider, next, semantics.isV42());
                    }
                    wider = null;
                    break;
                }
                wider = common.get();
            }
            if (wider == null) {
                continue;
            }
            boolean rewritten = false;
            for (QueryRelation operand : operands) {
                rewritten |= castColumn(operand, column, wider, semantics);
            }
            if (rewritten) {
                outputTypes[column] = wider;
            }
        }
    }

    /**
     * Called where StarRocks finds no common type of a column: Spark's INCOMPATIBLE_COLUMN_TYPE when Spark has no
     * wider type either (the operand types are those StarRocks folded so far). Nothing for a StarRocks statement.
     */
    public static void checkWider(SetOperationRelation node, int column, int operand, Type first, Type other) {
        if (node.getDialectContext() instanceof SparkSemantics semantics
                && SparkTypeCoercion.wider(first, other, semantics.ansi(), semantics.version()).isEmpty()
                && SparkExpressionAnalysis.family(first) != SparkExpressionAnalysis.Family.OTHER
                && SparkExpressionAnalysis.family(other) != SparkExpressionAnalysis.Family.OTHER) {
            throw incompatible(node, column, operand, first, other, semantics.isV42());
        }
    }

    private static Type fieldType(QueryRelation operand, int column) {
        if (operand.getScope().getRelationFields().size() <= column) {
            return null;
        }
        return operand.getScope().getRelationFields().getFieldByIndex(column).getType();
    }

    /** Whether Spark's cast of the column differs from the StarRocks one: a string source, or a rendered target. */
    private static boolean needsSparkCast(Type source, Type target) {
        if (source.equals(target) || source.isNull()) {
            return false;
        }
        if (source.isStringType()) {
            return !target.isStringType();
        }
        return target.isStringType() && (source.isBoolean() || source.isFloatingPointType() || source.isDatetime());
    }

    /**
     * Casts a column of a query block or VALUES list with Spark's cast where it differs from the StarRocks cast.
     *
     * @return true if the operand was rewritten and its column has the target type; false if the column needs no
     *         Spark cast (the StarRocks cast stays) or the operand is not a query block or a VALUES list
     */
    static boolean castColumn(QueryRelation operand, int column, Type target, SparkSemantics semantics) {
        Field field = operand.getScope().getRelationFields().getFieldByIndex(column);
        if (!needsSparkCast(field.getType(), target)) {
            return false;
        }
        if (operand instanceof SelectRelation select && select.getOutputExpression() != null
                && select.getOutputExpression().size() > column) {
            // the analyzed output list is immutable (SelectAnalyzer builds it with ImmutableList): a copy replaces it
            List<Expr> outputs = new ArrayList<>(select.getOutputExpression());
            outputs.set(column, SparkExpressionAnalysis.sparkCast(outputs.get(column), target, semantics));
            select.setOutputExpr(outputs);
            retype(operand, column, target);
            return true;
        }
        if (operand instanceof ValuesRelation values && !values.getRows().isEmpty()) {
            // the row lists may be immutable as well; the list of rows is the relation's own ArrayList
            List<List<Expr>> rows = values.getRows();
            for (int i = 0; i < rows.size(); i++) {
                List<Expr> row = new ArrayList<>(rows.get(i));
                row.set(column, SparkExpressionAnalysis.sparkCast(row.get(column), target, semantics));
                rows.set(i, row);
            }
            retype(operand, column, target);
            return true;
        }
        return false;
    }

    /**
     * Gives the operand a scope whose field has the new type. The field is copied: a SELECT * shares the fields of
     * its source relation, whose type must not change.
     */
    private static void retype(QueryRelation operand, int column, Type target) {
        Scope old = operand.getScope();
        List<Field> fields = new ArrayList<>(old.getRelationFields().getAllFields());
        Field retyped = new Field(fields.get(column));
        retyped.setType(target);
        fields.set(column, retyped);
        Scope scope = new Scope(old.getRelationId(), new RelationFields(fields));
        scope.setParent(old.getParent());
        operand.setScope(scope);
    }

    private static SemanticException incompatible(SetOperationRelation node, int column, int operand, Type first,
                                                  Type other, boolean v42) {
        String operator = node instanceof ExceptRelation ? "EXCEPT"
                : node instanceof IntersectRelation ? "INTERSECT" : "UNION";
        return new SemanticException("[INCOMPATIBLE_COLUMN_TYPE] %s can only be performed on inputs with compatible "
                + "column types. The %s column of the %s table is \"%s\" type which is not compatible with \"%s\" at "
                + "the same column of the first table. Hint: Further types coercion may be needed.%s",
                operator, ordinal(column + 1), ordinal(operand + 1), SparkExpressionAnalysis.sparkTypeName(other),
                SparkExpressionAnalysis.sparkTypeName(first), v42 ? " SQLSTATE: 42825" : "");
    }

    private static String ordinal(int n) {
        String[] names = {"zeroth", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth",
            "ninth", "tenth"};
        if (n < names.length) {
            return names[n];
        }
        int mod100 = n % 100;
        String[] suffixes = {"th", "st", "nd", "rd", "th", "th", "th", "th", "th", "th"};
        String suffix = mod100 >= 11 && mod100 <= 13 ? "th" : suffixes[n % 10];
        return (n + suffix).toLowerCase(Locale.ROOT);
    }
}
