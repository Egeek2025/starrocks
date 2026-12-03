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

package com.starrocks.authorization;

import com.google.common.base.Strings;
import com.starrocks.catalog.Column;
import com.starrocks.catalog.TableName;
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.AnalyzerUtils;
import com.starrocks.sql.analyzer.Authorizer;
import com.starrocks.sql.ast.AstTraverser;
import com.starrocks.sql.ast.CTERelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectList;
import com.starrocks.sql.ast.SelectListItem;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.ast.ViewRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.parser.NodePosition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class SecurityPolicyRewriteRule {
    public static void markRelationsForRewrite(StatementBase statement) {
        new AstTraverser<Void, Void>() {
            @Override
            public Void visitRelation(Relation relation, Void context) {
                relation.setNeedRewrittenByPolicy(true);
                return null;
            }
        }.visit(statement);
    }

    public static QueryStatement buildView(ConnectContext context, Relation relation, TableName tableName) {
        if (relation instanceof TableRelation && ((TableRelation) relation).isSyncMVQuery()) {
            return null;
        }

        List<Column> columns;
        if (relation instanceof ViewRelation) {
            ViewRelation viewRelation = (ViewRelation) relation;
            columns = viewRelation.getView().getBaseSchema();
        } else if (relation instanceof TableRelation) {
            TableRelation tableRelation = (TableRelation) relation;
            columns = tableRelation.getTable().getBaseSchema();
        } else {
            return null;
        }

        List<Column> validColumns = columns.stream().filter(c -> !c.getType().isUnknown()).collect(Collectors.toList());
        Map<String, Expr> maskingExprMap = Authorizer.getColumnMaskingPolicy(context, tableName, validColumns);
        Expr rowAccessExpr = Authorizer.getRowAccessPolicy(context, tableName);
        if ((maskingExprMap == null || maskingExprMap.isEmpty()) && rowAccessExpr == null) {
            return null;
        }

        List<SelectListItem> selectListItemList = new ArrayList<>();
        for (Column column : validColumns) {
            String columnName = column.getName();
            if (maskingExprMap != null && maskingExprMap.containsKey(columnName)) {
                Expr maskingExpr = maskingExprMap.get(columnName);
                qualifyTablesOfPolicy(maskingExpr, tableName);
                selectListItemList.add(new SelectListItem(maskingExpr, columnName, NodePosition.ZERO));
                Map<TableName, Relation> allTablesRelations = AnalyzerUtils.collectAllTableAndViewRelations(maskingExpr);
                allTablesRelations.values().forEach(r -> r.setCreateByPolicyRewritten(true));
            } else {
                selectListItemList.add(new SelectListItem(new SlotRef(tableName, columnName), columnName, NodePosition.ZERO));
            }
        }

        if (rowAccessExpr != null) {
            qualifyTablesOfPolicy(rowAccessExpr, tableName);
            Map<TableName, Relation> allTablesRelations = AnalyzerUtils.collectAllTableAndViewRelations(rowAccessExpr);
            allTablesRelations.values().forEach(r -> r.setCreateByPolicyRewritten(true));
        }

        // Eliminate the effects of aliases
        // `select v1 from tbl t` is rewritten as `select t.v1 from (select tbl.v1 from tbl) t`
        // If the influence of alias is not eliminated, it will cause tbl.v1 resolve error.
        if (relation.getAlias() != null) {
            relation.setAlias(null);
        }

        SelectRelation selectRelation = new SelectRelation(new SelectList(selectListItemList, false),
                relation, rowAccessExpr, null, null);
        selectRelation.setOrderBy(Collections.emptyList());
        selectRelation.setSecurityPolicyRewrite(true);
        selectRelation.setPolicyGuardedTable(tableName);
        return new QueryStatement(selectRelation);
    }

    /**
     * A table a policy names without a catalog or database is one of the guarded table's catalog and database, not
     * of the session's current ones: the user the policy restricts must not choose it by switching database. A name
     * a with clause of the policy itself declares is a CTE reference and stays as written.
     */
    private static void qualifyTablesOfPolicy(Expr policyExpr, TableName guarded) {
        if (policyExpr == null || Strings.isNullOrEmpty(guarded.getCatalog()) || Strings.isNullOrEmpty(guarded.getDb())) {
            return;
        }
        PolicyTableNames names = new PolicyTableNames();
        names.visit(policyExpr);
        for (TableRelation relation : names.tables) {
            TableName name = relation.getName();
            if (name == null || Strings.isNullOrEmpty(name.getTbl())) {
                continue;
            }
            boolean unqualified = Strings.isNullOrEmpty(name.getDb());
            if (unqualified && names.cteNames.contains(name.getTbl())) {
                continue;
            }
            if (Strings.isNullOrEmpty(name.getCatalog())) {
                name.setCatalog(guarded.getCatalog());
            }
            if (unqualified) {
                name.setDb(guarded.getDb());
            }
        }
    }

    private static class PolicyTableNames extends AstTraverser<Void, Void> {
        private final Set<String> cteNames = new HashSet<>();
        private final List<TableRelation> tables = new ArrayList<>();

        @Override
        public Void visitCTE(CTERelation node, Void context) {
            cteNames.add(node.getName());
            return super.visitCTE(node, context);
        }

        @Override
        public Void visitTable(TableRelation node, Void context) {
            tables.add(node);
            return null;
        }
    }
}
