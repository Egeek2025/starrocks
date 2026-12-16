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

import com.google.common.base.Strings;
import com.google.gson.annotations.SerializedName;
import com.starrocks.catalog.TableName;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.analyzer.AnalyzerUtils;
import com.starrocks.sql.ast.AstTraverser;
import com.starrocks.sql.ast.CTERelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.common.ErrorType;
import com.starrocks.sql.common.StarRocksPlannerException;

import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Batch 23 (batch23-views.md, audit-b23.md, approach B): the definition of a view created in the Spark dialect, read
 * back with the Spark dialect.
 *
 * <p>A view keeps its {@code inlineViewDef}, the StarRocks SQL of the analyzed query ({@link SparkViewDefinitions}),
 * but that text loses whatever the Spark analysis does outside the AST (planner normalizations, the DISTINCT guard,
 * literal types, typeof, ...). So a view created in the Spark dialect also stores the Spark text the user wrote,
 * the Spark settings it was created with and the catalog and database of the session, as Spark does
 * ({@code viewText}, {@code view.sqlConfig.*}, {@code view.catalogAndNamespace}); {@code View#getQueryStatement} parses
 * that text with the Spark parser under the frozen settings, so the view is analyzed as its query was, in every
 * session and dialect. The parser attaches the snapshot to every node it builds ({@link SparkSemantics#of(
 * com.starrocks.sql.ast.expression.Expr)}), so the analysis needs nothing from the session.
 *
 * <p>Persisted with the view (GSON key {@code sv} of {@code View}) and in the edit log of ALTER VIEW (key
 * {@code sparkView} of {@code AlterViewInfo}). A view without it (created before batch 23 or in another dialect) is
 * read as before. An older frontend ignores the unknown key and reads {@code inlineViewDef}.
 */
public final class SparkViewDefinition {
    // the Spark text of the query, as written (not redacted: it is parsed again)
    @SerializedName(value = "sql")
    private String sql;
    // the frozen SparkSemantics: spark_version, the effective ANSI mode, the requested time parser policy, the
    // effective size(NULL) rule and case sensitivity
    @SerializedName(value = "version")
    private String version;
    @SerializedName(value = "ansi")
    private boolean ansi;
    @SerializedName(value = "timeParserPolicy")
    private String timeParserPolicy;
    @SerializedName(value = "sizeOfNull")
    private boolean sizeOfNull;
    @SerializedName(value = "caseSensitive")
    private boolean caseSensitive;
    // the catalog spark_catalog stood for (spark_default_catalog)
    @SerializedName(value = "defaultCatalog")
    private String defaultCatalog;
    // the current catalog and database of the session that created the view, for the names the text leaves open
    @SerializedName(value = "catalog")
    private String catalog;
    @SerializedName(value = "database")
    private String database;

    public SparkViewDefinition() {
        // for GSON
    }

    /**
     * The settings of a statement being parsed: called by the Spark builder of CREATE VIEW, where the snapshot of the
     * statement is the current one. The text and the names are added by the analysis ({@link #withBody}).
     */
    static SparkViewDefinition ofStatement(SparkSemantics semantics, String defaultCatalog) {
        SparkViewDefinition definition = new SparkViewDefinition();
        definition.version = semantics.version().text();
        definition.ansi = semantics.ansi();
        definition.timeParserPolicy = semantics.requestedTimeParserPolicy().name();
        definition.sizeOfNull = semantics.sizeOfNull();
        definition.caseSensitive = semantics.caseSensitive();
        definition.defaultCatalog = defaultCatalog;
        return definition;
    }

    /** A copy with the text of the query and the catalog and database of the session (ViewAnalyzer). */
    public SparkViewDefinition withBody(String sql, String catalog, String database) {
        SparkViewDefinition definition = copy();
        definition.sql = sql;
        definition.catalog = catalog;
        definition.database = database;
        return definition;
    }

    private SparkViewDefinition copy() {
        SparkViewDefinition definition = new SparkViewDefinition();
        definition.sql = sql;
        definition.version = version;
        definition.ansi = ansi;
        definition.timeParserPolicy = timeParserPolicy;
        definition.sizeOfNull = sizeOfNull;
        definition.caseSensitive = caseSensitive;
        definition.defaultCatalog = defaultCatalog;
        definition.catalog = catalog;
        definition.database = database;
        return definition;
    }

    public String getSql() {
        return sql;
    }

    public String getCatalog() {
        return catalog;
    }

    public String getDatabase() {
        return database;
    }

    /** The catalog spark_catalog stood for when the view was created. */
    String defaultCatalogName() {
        return defaultCatalog;
    }

    /** Whether database and table names of the body are case-sensitive (spark_case_sensitive when it was created). */
    public boolean isCaseSensitive() {
        return caseSensitive;
    }

    /** The session variables that give back the frozen settings when the Spark parser reads them. */
    SessionVariable sessionVariable() {
        SessionVariable sessionVariable = new SessionVariable();
        sessionVariable.setSqlDialect(SparkDialect.NAME);
        sessionVariable.setSparkVersion(version);
        sessionVariable.setSparkAnsiEnabled(ansi);
        sessionVariable.setSparkTimeParserPolicy(timeParserPolicy);
        // the effective value is the variable and ANSI off, so the effective value set back gives itself
        sessionVariable.setSparkLegacySizeOfNull(sizeOfNull);
        sessionVariable.setSparkCaseSensitive(caseSensitive);
        sessionVariable.setSparkDefaultCatalog(defaultCatalog);
        return sessionVariable;
    }

    /**
     * Parses the text with the Spark parser under the frozen settings (no downgrade to the StarRocks parser) and
     * completes the table names the text leaves open with the catalog and database of the session that created the
     * view, as {@code ConnectorView#formatRelations} does for the views of other engines. CTE references stay as
     * they are.
     *
     * @throws StarRocksPlannerException if the text is not one query
     */
    public QueryStatement parse(String viewName) {
        StatementBase statement;
        try {
            statement = SparkDialect.parseViewBody(sql, sessionVariable());
        } catch (RuntimeException e) {
            throw new StarRocksPlannerException(String.format(
                    "Failed to parse the Spark definition of view %s: %s", viewName, e.getMessage()),
                    ErrorType.INTERNAL_ERROR);
        }
        if (!(statement instanceof QueryStatement)) {
            throw new StarRocksPlannerException(String.format("View definition of %s is not a query statement",
                    viewName), ErrorType.INTERNAL_ERROR);
        }
        QueryStatement query = (QueryStatement) statement;
        qualifyTableNames(query);
        return query;
    }

    private void qualifyTableNames(QueryStatement query) {
        Set<String> cteNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        new AstTraverser<Void, Void>() {
            @Override
            public Void visitCTE(CTERelation node, Void context) {
                cteNames.add(node.getName());
                return super.visitCTE(node, context);
            }
        }.visit(query);
        for (TableRelation relation : AnalyzerUtils.collectTableRelations(query)) {
            TableName name = relation.getName();
            if (name == null) {
                continue;
            }
            if (Strings.isNullOrEmpty(name.getCatalog()) && Strings.isNullOrEmpty(name.getDb())
                    && cteNames.contains(name.getTbl())) {
                continue;
            }
            if (Strings.isNullOrEmpty(name.getCatalog()) && !Strings.isNullOrEmpty(catalog)) {
                name.setCatalog(catalog);
            }
            if (Strings.isNullOrEmpty(name.getDb()) && !Strings.isNullOrEmpty(database)) {
                name.setDb(database);
            }
        }
    }

    /** Everything the parse depends on, for the caches that compare definitions (PreResolvedViewBodies). */
    public String key() {
        return String.join("\u0001", String.valueOf(sql), String.valueOf(version), String.valueOf(ansi),
                String.valueOf(timeParserPolicy), String.valueOf(sizeOfNull), String.valueOf(caseSensitive),
                String.valueOf(defaultCatalog), String.valueOf(catalog), String.valueOf(database));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SparkViewDefinition && key().equals(((SparkViewDefinition) o).key());
    }

    @Override
    public int hashCode() {
        return Objects.hash(key());
    }

    @Override
    public String toString() {
        return "SparkViewDefinition{version=" + version + ", ansi=" + ansi + ", timeParserPolicy="
                + timeParserPolicy + ", sizeOfNull=" + sizeOfNull + ", caseSensitive=" + caseSensitive
                + ", defaultCatalog=" + defaultCatalog + ", catalog=" + catalog + ", database=" + database
                + ", sql=" + (sql == null ? null : sql.length() + " chars") + "}";
    }
}
