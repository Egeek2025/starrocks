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
import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.RelationFields;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.SelectListItem;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.LambdaArgument;
import com.starrocks.sql.ast.expression.LambdaFunctionExpr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.parser.NodePosition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Batch 33 (audit-b33-fix1.md, P31-104): a name of the SELECT list that is both an earlier alias and a column of the
 * generator of the same list, {@code SELECT 5 AS pos, posexplode(a) AS (pos, val), pos * 10}.
 *
 * <p>Spark (3.5.2 and 4.2.0, ColumnResolutionHelper#resolveLateralColumnAlias, and ExtractGenerator, which runs later)
 * looks a name up in this order: a column of the FROM clause; an alias of an item to the left, where the single alias
 * of a generator ({@code explode(a) AS x}) counts and a list of names ({@code AS (x)}, {@code AS (pos, val)}) does not,
 * and two of them are AMBIGUOUS_LATERAL_COLUMN_ALIAS; a column of the generator, wherever it stands in the list. The
 * parser turns the generator into a lateral view, whose columns are columns of the FROM clause for the analyzer and won
 * over the alias. Only the names of generator columns are looked up here, any other goes through the alias rewriting of
 * QueryAnalyzer as before.
 */
final class SparkLateralAliases {
    private SparkLateralAliases() {
    }

    /** The item of a generator: the star of its lateral view, and its alias when it was written with a single one. */
    static final class GeneratorItem extends SelectListItem {
        private final String singleAlias;

        GeneratorItem(TableName view, String singleAlias, NodePosition pos) {
            super(view, pos, new ArrayList<>());
            this.singleAlias = singleAlias;
        }

        private GeneratorItem(GeneratorItem other) {
            super(other);
            this.singleAlias = other.singleAlias;
        }

        @Override
        public SelectListItem clone() {
            return new GeneratorItem(this);
        }
    }

    static void resolve(SelectRelation select, Scope sourceScope) {
        for (SelectListItem item : select.getSelectList().getItems()) {
            if (item instanceof GeneratorItem) {
                new Resolver(sourceScope.getRelationFields(), item.getTblName()).resolve(select);
                return;
            }
        }
    }

    private static final class Resolver {
        private final RelationFields fields;
        private final Set<Field> generatorFields;
        // the names of the generator that no other column of FROM has, in lower case
        private final Set<String> generated = new HashSet<>();
        // the items to the left by alias, in lower case
        private final Map<String, List<SelectListItem>> aliases = new HashMap<>();

        private Resolver(RelationFields fields, TableName view) {
            this.fields = fields;
            this.generatorFields = new HashSet<>(fields.resolveFieldsWithPrefix(view));
            generatorFields.forEach(field -> generated.add(key(field.getName())));
            fields.getAllFields().stream().filter(field -> !generatorFields.contains(field) && field.getName() != null)
                    .forEach(field -> generated.remove(key(field.getName())));
        }

        private void resolve(SelectRelation select) {
            for (SelectListItem item : select.getSelectList().getItems()) {
                if (!item.isStar()) {
                    item.setExpr(rewrite(item.getExpr(), Set.of(), false));
                }
                String alias = item instanceof GeneratorItem generator ? generator.singleAlias : item.getAlias();
                if (alias != null) {
                    aliases.computeIfAbsent(key(alias), name -> new ArrayList<>()).add(item);
                }
            }
        }

        private Expr rewrite(Expr expr, Set<String> lambdaArguments, boolean inWindow) {
            if (expr instanceof SlotRef slot) {
                return lookUp(slot, lambdaArguments, inWindow);
            }
            if (expr instanceof Subquery) {
                // its names are resolved in a scope of their own
                return expr;
            }
            Set<String> hidden = lambdaArguments;
            if (expr instanceof LambdaFunctionExpr) {
                hidden = new HashSet<>(lambdaArguments);
                for (Expr child : expr.getChildren()) {
                    if (child instanceof LambdaArgument argument) {
                        hidden.add(key(argument.getName()));
                    }
                }
            }
            for (int i = 0; i < expr.getChildren().size(); i++) {
                expr.setChild(i, rewrite(expr.getChild(i), hidden, inWindow || expr instanceof AnalyticExpr));
            }
            return expr;
        }

        private Expr lookUp(SlotRef slot, Set<String> lambdaArguments, boolean inWindow) {
            List<String> parts = slot.getQualifiedName() == null ? List.of(slot.getColumnName())
                    : slot.getQualifiedName().getParts();
            String name = key(parts.get(0));
            List<SelectListItem> matches = aliases.get(name);
            if (matches == null || !generated.contains(name) || lambdaArguments.contains(name)
                    || (parts.size() > 1 && !generatorFields.containsAll(fields.resolveFields(slot)))) {
                return slot;
            }
            boolean v42 = SparkSemantics.of(slot) != null && SparkSemantics.of(slot).isV42();
            if (matches.size() > 1) {
                throw new SemanticException("[AMBIGUOUS_LATERAL_COLUMN_ALIAS] Lateral column alias `" + parts.get(0)
                        + "` is ambiguous and has " + matches.size() + " matches." + (v42 ? " SQLSTATE: 42702" : ""),
                        slot.getPos());
            }
            if (matches.get(0) instanceof GeneratorItem) {
                return slot;
            }
            if (inWindow) {
                throw new SemanticException("[UNSUPPORTED_FEATURE.LATERAL_COLUMN_ALIAS_IN_WINDOW] The feature is not "
                        + "supported: Referencing a lateral column alias `" + parts.get(0) + "` in window expression."
                        + (v42 ? " SQLSTATE: 0A000" : ""), slot.getPos());
            }
            // the expression itself, not a copy, as the alias rewriting of QueryAnalyzer does
            Expr value = matches.get(0).getExpr();
            return parts.size() == 1 ? value
                    : SparkClauseNames.subfield(value, parts.subList(1, parts.size()), slot);
        }

        private static String key(String name) {
            return name.toLowerCase(Locale.ROOT);
        }
    }
}
