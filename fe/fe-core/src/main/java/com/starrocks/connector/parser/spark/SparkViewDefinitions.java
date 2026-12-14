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
import com.starrocks.sql.ast.GroupByClause;
import com.starrocks.sql.ast.OrderByElement;
import com.starrocks.sql.ast.PivotRelation;
import com.starrocks.sql.ast.PivotValue;
import com.starrocks.sql.ast.SelectListItem;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.DateLiteral;
import com.starrocks.sql.ast.expression.DecimalLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FloatLiteral;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.formatter.AST2SQLVisitor;
import com.starrocks.sql.formatter.FormatOptions;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Batch 16 (batch16-leftovers.md 1.2): the SQL that a view created in the Spark dialect stores.
 *
 * <p>A view stores the StarRocks SQL of its analyzed query and the StarRocks parser reads it back, in every dialect.
 * A literal is printed without its type, and the StarRocks parser types it again by its text: the DOUBLE
 * {@code 1e20D} prints {@code 1.0E20} and reads back as a DECIMAL(21,0) ({@code AstBuilder.visitDoubleValue}),
 * {@code 0.1D} as DECIMAL(1,1), {@code -0.0D} loses its sign, the FLOAT {@code 1.5F} reads back as DECIMAL(2,1), the
 * INT {@code 1} and the SMALLINT {@code 10S} as TINYINT, a DATE or TIMESTAMP literal as a STRING
 * ({@code research/evidence-b16/sr-n1fix2-view-literals.txt}). Spark types the literal of a view as it typed the
 * query, so here the literals whose type would change are printed with it:
 * <ul>
 *   <li>a FLOAT or DOUBLE literal as {@code CAST('<Java text>' AS DOUBLE|FLOAT)}: the string conversion is exact and
 *   keeps -0.0, the decimal text of the number would not;</li>
 *   <li>a DATE or DATETIME literal as the typed literal {@code DATE '...'} / {@code DATETIME '...'}, still a
 *   literal;</li>
 *   <li>a DECIMAL literal whose precision or scale the text does not give back as {@code CAST(... AS DECIMAL(p,s))};
 *   </li>
 *   <li>an integer literal whose type its value does not give back ({@code IntLiteral} types a value by its range)
 *   as {@code CAST(... AS INT|SMALLINT|BIGINT)}, only where its type is the type of a value of the view: a select
 *   item, the THEN/ELSE of a CASE, the arguments of if/ifnull/nvl/coalesce/nullif/greatest/least that make the
 *   result, the field values of a named_struct, recursively. Elsewhere the type of an integer literal is decided by
 *   its use, and a number may have to stay a bare literal (an ordinal, a frame or an interval amount, the offset of
 *   lag, the scale of round).</li>
 * </ul>
 * An ORDER BY or GROUP BY item and a PIVOT value are never changed (an ordinal, a literal of the grammar). The batch
 * 15 rule for the struct fields (keepStructLiteralTypes) is part of this one now. A view created before batch 16 kept
 * the SQL it was given; it is not changed (docs/en Spark_sql_dialect.md).
 */
public final class SparkViewDefinitions {
    // the functions whose result type is the common type of the listed arguments (-1: every argument)
    private static final Set<String> VALUE_FUNCTIONS = ImmutableSet.of(
            "if", "ifnull", "nvl", "coalesce", "nullif", "greatest", "least", "named_struct");

    private SparkViewDefinitions() {
    }

    /**
     * The definition of a view (CREATE VIEW, ALTER VIEW in {@code ViewAnalyzer}) created from a statement the Spark
     * parser read, with the options of {@code AstToSQLBuilder.toSQL} ({@code withCredential}: of
     * {@code toSQLWithCredential}). Precondition (call site gate): the statement is {@code ParsedDialect.SPARK}; the
     * native dialect keeps {@code AstToSQLBuilder}. A Spark session cannot create a materialized view (the definition
     * statements are not downgraded), so the materialized view analysis is not changed.
     */
    public static String toSql(StatementBase statement, boolean withCredential) {
        // the options of AstToSQLBuilder.toSQL / toSQLWithCredential
        FormatOptions options = FormatOptions.allEnable().setColumnSimplifyTableName(false).setEnableDigest(false);
        if (withCredential) {
            options.setHideCredential(false);
        }
        return new TypedLiteralVisitor(options).visit(statement);
    }

    static final class TypedLiteralVisitor extends AST2SQLVisitor {
        // the integer literals in a value position, which print their type
        private final Set<Expr> typedIntegers = Collections.newSetFromMap(new IdentityHashMap<>());
        // the literals that keep their text: ORDER BY / GROUP BY items, PIVOT values
        private final Set<Expr> kept = Collections.newSetFromMap(new IdentityHashMap<>());

        TypedLiteralVisitor(FormatOptions options) {
            this.options = options;
        }

        @Override
        public String visitSelect(SelectRelation stmt, Void context) {
            for (SelectListItem item : stmt.getSelectList().getItems()) {
                if (item.getExpr() != null) {
                    markValue(item.getExpr());
                }
            }
            if (stmt.getOutputExpression() != null) {
                for (Expr output : stmt.getOutputExpression()) {
                    markValue(output);
                }
            }
            return super.visitSelect(stmt, context);
        }

        @Override
        public String visitFunctionCall(FunctionCallExpr node, Void context) {
            if (functionName(node).equals("named_struct")) {
                // a field value of a struct is a value wherever the struct is (batch 15, 13-R5)
                markValue(node);
            }
            return super.visitFunctionCall(node, context);
        }

        @Override
        public String visitOrderByElement(OrderByElement node, Void context) {
            keep(node.getExpr());
            return super.visitOrderByElement(node, context);
        }

        @Override
        public String visitGroupByClause(GroupByClause node, Void context) {
            if (node.getOriGroupingExprs() != null) {
                node.getOriGroupingExprs().forEach(this::keep);
            }
            if (node.getGroupingSetList() != null) {
                node.getGroupingSetList().forEach(set -> set.forEach(this::keep));
            }
            return super.visitGroupByClause(node, context);
        }

        @Override
        public String visitPivotRelation(PivotRelation node, Void context) {
            for (PivotValue value : node.getPivotValues()) {
                value.getExprs().forEach(this::keep);
            }
            return super.visitPivotRelation(node, context);
        }

        @Override
        public String visitLiteral(LiteralExpr node, Void context) {
            String text = super.visitLiteral(node, context);
            if (options.isEnableDigest() || kept.contains(node)) {
                return text;
            }
            String typed = typedLiteral(node, typedIntegers.contains(node));
            return typed != null ? typed : text;
        }

        private void keep(Expr expr) {
            if (expr instanceof LiteralExpr) {
                kept.add(expr);
            }
        }

        // the integer literals whose type is the type of a value: the expression itself, the results of a CASE and
        // of the value functions, the field values of a struct
        private void markValue(Expr expr) {
            if (expr instanceof IntLiteral) {
                typedIntegers.add(expr);
            } else if (expr instanceof CaseExpr caseExpr) {
                List<Expr> children = caseExpr.getChildren();
                int start = caseExpr.hasCaseExpr() ? 1 : 0;
                int end = caseExpr.hasElseExpr() ? children.size() - 1 : children.size();
                for (int i = start + 1; i < end; i += 2) {
                    markValue(children.get(i));
                }
                if (caseExpr.hasElseExpr()) {
                    markValue(children.get(children.size() - 1));
                }
            } else if (expr instanceof FunctionCallExpr call && VALUE_FUNCTIONS.contains(functionName(call))) {
                for (int i : valueArguments(functionName(call), call.getChildren().size())) {
                    markValue(call.getChild(i));
                }
            }
        }

        private static List<Integer> valueArguments(String function, int count) {
            List<Integer> positions = new ArrayList<>();
            switch (function) {
                case "if":
                    for (int i = 1; i < count; i++) {
                        positions.add(i);
                    }
                    break;
                case "nullif":
                    if (count > 0) {
                        positions.add(0);
                    }
                    break;
                case "named_struct":
                    for (int i = 1; i < count; i += 2) {
                        positions.add(i);
                    }
                    break;
                default:
                    for (int i = 0; i < count; i++) {
                        positions.add(i);
                    }
            }
            return positions;
        }

        private static String functionName(FunctionCallExpr call) {
            return call.getFunctionName() == null ? "" : call.getFunctionName().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * The typed text of a literal whose StarRocks parse would have another type, or null when the plain text reads
     * back with the type the literal has.
     */
    static String typedLiteral(LiteralExpr literal, boolean typedInteger) {
        Type type = literal.getType();
        if (type == null) {
            return null;
        }
        if (literal instanceof FloatLiteral floatLiteral) {
            double value = floatLiteral.getValue();
            if (type.isFloat()) {
                return "CAST('" + Float.toString((float) value) + "' AS FLOAT)";
            }
            if (type.isDouble()) {
                return "CAST('" + Double.toString(value) + "' AS DOUBLE)";
            }
            return null;
        }
        if (literal instanceof DateLiteral date) {
            if (type.isDate()) {
                return "DATE '" + date.getStringValue() + "'";
            }
            if (type.isDatetime()) {
                return "DATETIME '" + date.getStringValue() + "'";
            }
            return null;
        }
        if (literal instanceof DecimalLiteral decimal && type.isDecimalV3() && type instanceof ScalarType scalar) {
            Type reparsed = new DecimalLiteral(decimal.getValue()).getType();
            if (reparsed instanceof ScalarType parsed && reparsed.isDecimalV3()
                    && parsed.getScalarPrecision() == scalar.getScalarPrecision()
                    && parsed.getScalarScale() == scalar.getScalarScale()) {
                return null;
            }
            return "CAST(" + decimal.getValue().toPlainString() + " AS DECIMAL(" + scalar.getScalarPrecision() + ","
                    + scalar.getScalarScale() + "))";
        }
        if (literal instanceof IntLiteral integer && typedInteger) {
            Type reparsed = new IntLiteral(integer.getValue()).getType();
            if (reparsed.equals(type)) {
                return null;
            }
            String name = type.isTinyint() ? "TINYINT" : type.isSmallint() ? "SMALLINT" : type.isInt() ? "INT"
                    : type.isBigint() ? "BIGINT" : null;
            return name == null ? null : "CAST(" + integer.getValue() + " AS " + name + ")";
        }
        return null;
    }
}
