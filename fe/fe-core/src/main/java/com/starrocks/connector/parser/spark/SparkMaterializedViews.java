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

import com.starrocks.common.util.PropertyAnalyzer;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateMaterializedViewStatement;
import com.starrocks.sql.ast.CreateMaterializedViewStmt;
import com.starrocks.sql.ast.ParseNode;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code CREATE MATERIALIZED VIEW} in a Spark dialect session (phase 2 batch 7, R2 of batch7-fixes.md).
 *
 * <p>The Spark grammar has no materialized view, so the statement is handed to the StarRocks parser
 * ({@code DialectDowngradePolicy}); before batch 7 its query was then a StarRocks query and the materialized view
 * ran the native semantics ({@code avg} of a DECIMAL(7,2) with 8 fractional digits instead of Spark's 6,
 * audit-b6-sum.md R-11). The StarRocks parser keeps reading the DDL options (columns, partitioning, distribution,
 * refresh scheme, properties); only the text after {@code AS}, which the StarRocks parser located
 * ({@code getQueryStartIndex}/{@code getQueryStopIndex}), is parsed again by the Spark parser, with the semantics
 * snapshot of the statement (the ANSI setting of the moment the view is created). The analysis of a Spark query
 * fixes the Spark rewrite into the expressions, and the definition the materialized view stores is the StarRocks SQL
 * of that analyzed query, so a refresh and the query rewrite run it whatever the session is: the freezing of the
 * views of batch 5b (docs/en Spark_sql_dialect.md, ANSI mode).
 *
 * <p>The statement is marked {@link ParsedDialect#SPARK}, as a Spark {@code CREATE VIEW} is: the analysis resolves
 * the names case-insensitively, and the materialized view analysis stores the StarRocks SQL as the original
 * definition as well ({@link SparkDialectHooks#freezeMaterializedViewDefinition}).
 *
 * <p>Rejected with an error that names the reason and the way out (batch 8, R2, decision D4 of batch8-closure.md):
 * a synchronous materialized view (a rollup index, whose analysis accepts only the native aggregates), the
 * {@code refresh_mode} {@code incremental} and {@code auto} (the incremental rewrite analyzes the query AST a second
 * time, with the StarRocks semantics; {@code auto} can choose it), and a query the Spark parser cannot read. Before
 * batch 8 these kept the StarRocks query silently, so a Spark session created a materialized view with the native
 * semantics. A native session is not affected: it does not parse with the Spark dialect.
 */
public final class SparkMaterializedViews {
    private static final String NATIVE_WAY_OUT =
            "set sql_dialect = 'starrocks' to create it with the StarRocks semantics";

    static final String SYNC_MV_MESSAGE = "A synchronous materialized view is not supported in the Spark dialect: its "
            + "query would be analyzed with the StarRocks semantics, not the Spark ones. Create an asynchronous "
            + "materialized view instead (add a REFRESH clause, for example REFRESH DEFERRED MANUAL, and "
            + "DISTRIBUTED BY), or " + NATIVE_WAY_OUT + ".";

    static final String INCREMENTAL_MV_MESSAGE = "The materialized view property refresh_mode = '%s' is not supported "
            + "in the Spark dialect: the incremental refresh analyzes the query again with the StarRocks semantics, "
            + "not the Spark ones. Remove the property or use refresh_mode = 'pct', or " + NATIVE_WAY_OUT + ".";

    static final String UNPARSED_QUERY_MESSAGE = "The query of a materialized view created in the Spark dialect is "
            + "analyzed as Spark SQL, and the Spark parser cannot read it (%s). Write the query in Spark SQL, or "
            + NATIVE_WAY_OUT + ".";

    private SparkMaterializedViews() {
    }

    /**
     * The statements the StarRocks parser returned for a Spark session statement, with the query of each
     * asynchronous {@code CREATE MATERIALIZED VIEW} replaced by its Spark parse.
     *
     * @param sql the text both parsers read; the query indexes of the statements point into it
     */
    public static List<StatementBase> adoptSparkQueries(String sql, List<StatementBase> statements,
                                                        SparkSemantics semantics, SessionVariable sessionVariable) {
        for (StatementBase statement : statements) {
            if (statement instanceof CreateMaterializedViewStmt) {
                throw new SemanticException(SYNC_MV_MESSAGE);
            }
            if (statement instanceof CreateMaterializedViewStatement createMv) {
                adoptSparkQuery(sql, createMv, semantics, sessionVariable);
            }
        }
        return statements;
    }

    private static void adoptSparkQuery(String sql, CreateMaterializedViewStatement statement,
                                        SparkSemantics semantics, SessionVariable sessionVariable) {
        String mode = incrementalMode(statement.getProperties());
        if (mode != null) {
            throw new SemanticException(INCREMENTAL_MV_MESSAGE, mode);
        }
        int start = statement.getQueryStartIndex();
        int stop = statement.getQueryStopIndex();
        if (start < 0 || stop > sql.length() || start >= stop) {
            throw new SemanticException(UNPARSED_QUERY_MESSAGE, "the query of the statement was not found");
        }
        QueryStatement query;
        try (SparkSemantics.Scope ignored = SparkSemantics.enter(semantics)) {
            List<SparkSqlBaseParser.SingleStatementContext> contexts =
                    new SparkParser(sessionVariable).parseStatements(sql.substring(start, stop));
            if (contexts.size() != 1) {
                throw new SemanticException(UNPARSED_QUERY_MESSAGE, "it is not one query");
            }
            ParseNode node = new SparkAstBuilder(sessionVariable).visit(contexts.get(0));
            if (!(node instanceof QueryStatement) || ((QueryStatement) node).isExplain()) {
                throw new SemanticException(UNPARSED_QUERY_MESSAGE, "it is not a query");
            }
            query = (QueryStatement) node;
        } catch (SparkUnsupportedException | ParsingException e) {
            throw new SemanticException(UNPARSED_QUERY_MESSAGE, e.getMessage());
        }
        statement.setQueryStatement(query);
        statement.setParsedDialect(ParsedDialect.SPARK);
    }

    /** The {@code refresh_mode} that runs the incremental rewrite ({@code incremental}, {@code auto}), or null. */
    private static String incrementalMode(Map<String, String> properties) {
        if (properties == null) {
            return null;
        }
        String mode = properties.get(PropertyAnalyzer.PROPERTIES_MV_REFRESH_MODE);
        if (mode == null) {
            return null;
        }
        String normalized = mode.trim().toLowerCase(Locale.ROOT);
        return "incremental".equals(normalized) || "auto".equals(normalized) ? mode : null;
    }
}
