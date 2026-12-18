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

import com.starrocks.catalog.TableName;
import com.starrocks.sql.analyzer.AnalyzerUtils;
import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.AstTraverser;
import com.starrocks.sql.ast.JoinOperator;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.ParseNode;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.ExistsPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Batch 31 (audit-b31-fix3.md, P31-8, Q-B): a subquery in the ON condition of an outer or anti join that refers to
 * the side whose rows the join keeps. The StarRocks planner turns such an {@code x IN (subquery)},
 * {@code x NOT IN (subquery)} or {@code EXISTS (subquery)} conjunct into a semi or anti join of that input, which
 * drops rows the outer join has to keep: {@code s1 LEFT JOIN s2 ON s1.id = s2.id AND s1.id IN (SELECT id FROM s3)}
 * returned 2 rows instead of 5 in both dialects (R1 cluster B, a native defect reported separately). The Spark
 * dialect rejects these conjuncts instead of returning other rows. Measured as correct and therefore kept: a
 * subquery that refers to the other side only, {@code NOT EXISTS}, a subquery under OR, an inner join and a LEFT SEMI
 * join (subquery/exists-subquery/exists-in-join-condition, subquery/in-subquery/in-subquery-in-join-condition).
 * Called by {@code QueryAnalyzer#visitJoin} after the analysis of the ON condition.
 */
public final class SparkJoinConditionSubqueries {
    private SparkJoinConditionSubqueries() {
    }

    public static void check(JoinRelation join, Expr on, Scope left, Scope right) {
        if (on == null || !(join.getDialectContext() instanceof SparkSemantics)) {
            return;
        }
        JoinOperator op = join.getJoinOp();
        boolean leftKept = op.isLeftOuterJoin() || op.isLeftAntiJoin() || op.isFullOuterJoin();
        boolean rightKept = op.isRightOuterJoin() || op.isFullOuterJoin();
        // a LEFT SEMI/ANTI join whose subquery refers to the right side fails in the planner ("Unknown error",
        // exists-in-join-condition:21,22,25,26), NOT EXISTS included
        boolean semiRight = op.isLeftSemiJoin() || op.isLeftAntiJoin();
        if (!leftKept && !rightKept && !semiRight) {
            return;
        }
        Set<String> kept = new HashSet<>();
        if (leftKept) {
            addAliases(left, kept);
        }
        if (rightKept) {
            addAliases(right, kept);
        }
        Set<String> semiRightAliases = new HashSet<>();
        if (semiRight) {
            addAliases(right, semiRightAliases);
        }
        for (Expr conjunct : AnalyzerUtils.extractConjuncts(on)) {
            Subquery subquery = null;
            boolean refersToKept = false;
            if (conjunct instanceof InPredicate && conjunct.getChild(1) instanceof Subquery) {
                subquery = (Subquery) conjunct.getChild(1);
                refersToKept = refersTo(conjunct.getChild(0), kept, Set.of());
            } else if (conjunct instanceof ExistsPredicate && !((ExistsPredicate) conjunct).isNotExists()) {
                subquery = (Subquery) conjunct.getChild(0);
            }
            boolean negated = false;
            if (subquery == null && semiRight && notExists(conjunct) != null) {
                // NOT EXISTS is planned correctly on the kept side (exists-in-join-condition:24), only the right side
                // of a semi or anti join fails
                subquery = notExists(conjunct);
                negated = true;
            }
            if (subquery == null) {
                continue;
            }
            if (!refersToKept && !negated) {
                InnerAliases inner = new InnerAliases();
                inner.visit(subquery.getQueryStatement());
                refersToKept = refersTo(subquery, kept, inner.aliases);
            }
            if (refersToKept) {
                throw new SemanticException("Spark SQL syntax is not supported yet: a subquery in the ON condition of "
                        + op + " that refers to the rows the join keeps (StarRocks would filter those rows before "
                        + "the join)", conjunct.getPos());
            }
            if (semiRight) {
                InnerAliases inner = new InnerAliases();
                inner.visit(subquery.getQueryStatement());
                if (refersTo(conjunct, semiRightAliases, inner.aliases)) {
                    throw new SemanticException("Spark SQL syntax is not supported yet: a subquery in the ON condition "
                            + "of " + op + " that refers to the right side (the StarRocks planner cannot plan it)",
                            conjunct.getPos());
                }
            }
        }
    }

    /** The subquery of {@code NOT EXISTS (...)} in either form, or null. */
    private static Subquery notExists(Expr conjunct) {
        if (conjunct instanceof ExistsPredicate && ((ExistsPredicate) conjunct).isNotExists()) {
            return (Subquery) conjunct.getChild(0);
        }
        if (conjunct instanceof CompoundPredicate
                && ((CompoundPredicate) conjunct).getOp() == CompoundPredicate.Operator.NOT
                && conjunct.getChild(0) instanceof ExistsPredicate) {
            return (Subquery) conjunct.getChild(0).getChild(0);
        }
        return null;
    }

    private static void addAliases(Scope scope, Set<String> aliases) {
        for (Field field : scope.getRelationFields().getAllFields()) {
            TableName alias = field.getRelationAlias();
            if (alias != null && alias.getTbl() != null) {
                aliases.add(alias.getTbl().toLowerCase(Locale.ROOT));
            }
        }
    }

    /** Whether a column of the expression (or of a subquery in it) belongs to a relation of {@code kept}. */
    private static boolean refersTo(ParseNode node, Set<String> kept, Set<String> inner) {
        boolean[] found = new boolean[1];
        new AstTraverser<Void, Void>() {
            @Override
            public Void visitSlot(SlotRef slot, Void context) {
                // after the analysis: the alias of the relation the column was resolved in
                TableName table = slot.getTblName();
                if (table != null && table.getTbl() != null) {
                    String name = table.getTbl().toLowerCase(Locale.ROOT);
                    if (kept.contains(name) && !inner.contains(name)) {
                        found[0] = true;
                    }
                }
                return null;
            }
        }.visit(node);
        return found[0];
    }

    /** The aliases of the relations the subquery itself reads, at any depth. */
    private static final class InnerAliases extends AstTraverser<Void, Void> {
        private final Set<String> aliases = new HashSet<>();

        @Override
        public Void visit(ParseNode node, Void context) {
            if (node instanceof Relation) {
                TableName name = ((Relation) node).getResolveTableName();
                if (name != null && name.getTbl() != null) {
                    aliases.add(name.getTbl().toLowerCase(Locale.ROOT));
                }
            }
            return super.visit(node, context);
        }
    }
}
