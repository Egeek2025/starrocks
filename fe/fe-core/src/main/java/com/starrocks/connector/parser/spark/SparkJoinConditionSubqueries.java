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
 * Batch 31 (audit-b31-fix3.md, P31-8): an IN, EXISTS or NOT EXISTS subquery in the ON condition of a LEFT SEMI or LEFT
 * ANTI join that refers to the right side. The StarRocks planner fails on it with "Unknown error"
 * (subquery/exists-subquery/exists-in-join-condition:21,22,25,26), so the Spark dialect rejects it with a clear
 * message.
 * A subquery that refers to the side an outer or anti join keeps was rejected here too; the native planner keeps
 * those rows since P31-90 (RelationTransformer#parseJoinOnPredicate), so it is planned. Called by
 * {@code QueryAnalyzer#visitJoin} after the analysis of the ON condition.
 */
public final class SparkJoinConditionSubqueries {
    private SparkJoinConditionSubqueries() {
    }

    public static void check(JoinRelation join, Expr on, Scope left, Scope right) {
        if (on == null || !(join.getDialectContext() instanceof SparkSemantics)) {
            return;
        }
        JoinOperator op = join.getJoinOp();
        if (!op.isLeftSemiJoin() && !op.isLeftAntiJoin()) {
            return;
        }
        Set<String> rightAliases = new HashSet<>();
        addAliases(right, rightAliases);
        for (Expr conjunct : AnalyzerUtils.extractConjuncts(on)) {
            Subquery subquery;
            if (conjunct instanceof InPredicate && conjunct.getChild(1) instanceof Subquery) {
                subquery = (Subquery) conjunct.getChild(1);
            } else if (conjunct instanceof ExistsPredicate && !((ExistsPredicate) conjunct).isNotExists()) {
                subquery = (Subquery) conjunct.getChild(0);
            } else {
                subquery = notExists(conjunct);
            }
            if (subquery == null) {
                continue;
            }
            InnerAliases inner = new InnerAliases();
            inner.visit(subquery.getQueryStatement());
            if (refersTo(conjunct, rightAliases, inner.aliases)) {
                throw new SemanticException("Spark SQL syntax is not supported yet: a subquery in the ON condition "
                        + "of " + op + " that refers to the right side (the StarRocks planner cannot plan it)",
                        conjunct.getPos());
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
