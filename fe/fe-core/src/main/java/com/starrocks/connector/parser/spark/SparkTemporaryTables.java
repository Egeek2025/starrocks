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

import com.starrocks.catalog.Table;
import com.starrocks.catalog.TableName;
import com.starrocks.common.Config;
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.AstTraverser;
import com.starrocks.sql.ast.ColumnDef;
import com.starrocks.sql.ast.CreateTableStmt;
import com.starrocks.sql.ast.CreateTemporaryTableStmt;
import com.starrocks.sql.ast.DropTemporaryTableStmt;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRef;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;

import java.util.List;

/**
 * The temporary tables of Databricks in the Spark dialect (phase 2 batch 11, D1165-D1174): {@code CREATE
 * TEMP|TEMPORARY TABLE} (a column list, {@code AS query}, {@code AS VALUES ... AS v(cols)}), {@code [CREATE OR]
 * REPLACE TEMP TABLE} and {@code DROP TEMP TABLE} are translated to the native session temporary tables
 * ({@link CreateTemporaryTableStmt}, the temporary CTAS, {@link DropTemporaryTableStmt}) under Spark 3.5 and 4.2
 * alike (D1174). The statement is never downgraded to the StarRocks parser: a clause Databricks rejects, or a part
 * the Spark dialect does not translate, is a {@link SemanticException} naming it.
 *
 * <ul>
 *   <li>Clauses (D1166): USING, LOCATION, PARTITIONED BY, CLUSTER BY, CLUSTERED BY, OPTIONS, TBLPROPERTIES, and the
 *   Hive clauses SKEWED BY, ROW FORMAT and STORED AS are rejected, as is a qualified name: a temporary table
 *   belongs to the session, not to a database.</li>
 *   <li>REPLACE: the temporary table is visible to its session only, so a replace is "drop the session's table of
 *   that name, then create": {@link ReplaceTemporaryTableStmt} is analyzed as a CREATE ... IF NOT EXISTS (an
 *   existing table of the session is no error at analysis time) and {@link #dropReplacedTable} drops the old table
 *   right before the native creation runs, for the plain statement and for the CTAS. Not atomic: a failing
 *   creation leaves no table. {@code REPLACE} without {@code CREATE OR} requires the table to exist.</li>
 *   <li>Name resolution (D1171): a table reference written with a database name ({@code db.t},
 *   {@code spark_catalog.db.t}) never resolves to a temporary table. The Spark builders give such a reference a
 *   {@link QualifiedReferencePosition}, which the TableName and TableRef copies keep (the analyzers build their
 *   TableName from the reference's position), and the two native lookups of the session's temporary tables skip
 *   it ({@link #skipsTemporaryTable}). The native parsers never build that position, so a native statement is
 *   unchanged. In a Spark session, no reference in the body of a view resolves to a temporary table either, with
 *   or without a database name ({@link #skipsTemporaryTableInQuery}).</li>
 *   <li>DML (D1167, D1168): DELETE and UPDATE of a temporary table are rejected in a Spark statement
 *   ({@link #checkWrite}); MERGE INTO is not supported by the dialect at all.</li>
 * </ul>
 */
public final class SparkTemporaryTables {
    private SparkTemporaryTables() {
    }

    /** How a REPLACE TEMP TABLE treats an existing table of the session. */
    public enum Replace {
        /** {@code CREATE OR REPLACE TEMP TABLE}: replaces the table if it exists, creates it otherwise. */
        CREATE_OR_REPLACE,
        /** {@code REPLACE TEMP TABLE}: the table must exist. */
        REPLACE
    }

    /**
     * The position of a table reference written with a database name. It is the position of the reference itself
     * (same line and columns), so error messages are unchanged; only its class carries the qualification.
     */
    public static final class QualifiedReferencePosition extends NodePosition {
        private static final long serialVersionUID = 1L;

        QualifiedReferencePosition(NodePosition pos) {
            super(pos.getLine(), pos.getCol(), pos.getEndLine(), pos.getEndCol());
        }
    }

    /** A CREATE [OR REPLACE] TEMP TABLE that replaces the session's table of the same name (see the class comment). */
    public static final class ReplaceTemporaryTableStmt extends CreateTemporaryTableStmt {
        private final Replace replace;
        // the query of REPLACE ... AS query, the same instance the CTAS analyzes; null for a column list
        private QueryStatement query;

        ReplaceTemporaryTableStmt(TableRef tableRef, List<ColumnDef> columns, String comment, Replace replace,
                                  NodePosition pos) {
            // IF NOT EXISTS: an existing table of the session is replaced at execution, not an analysis error
            super(true, false, tableRef, columns, null, "", null, null, null, null, null, null, comment, null, null,
                    pos);
            this.replace = replace;
        }

        public Replace getReplace() {
            return replace;
        }

        public QueryStatement getQuery() {
            return query;
        }

        void setQuery(QueryStatement query) {
            this.query = query;
        }
    }

    /**
     * The position a Spark builder gives a table reference of {@code partCount} parts, as written by the user
     * (before the catalog mapping): a qualified reference gets a {@link QualifiedReferencePosition}.
     */
    public static NodePosition referencePosition(int partCount, NodePosition pos) {
        return partCount > 1 ? new QualifiedReferencePosition(pos) : pos;
    }

    /** Whether a table lookup skips the session's temporary tables: the reference was written with a database. */
    public static boolean skipsTemporaryTable(TableName tableName) {
        return tableName != null && tableName.getPos() instanceof QualifiedReferencePosition;
    }

    /**
     * The query lookup ({@code QueryAnalyzer.resolveTable}): a qualified reference as above, and every reference in
     * the body of a view that a Spark statement expands (Q6 of batch 11: never a temporary table). A view stores its
     * SQL and is re-parsed without the qualified position, so the rule goes by the expansion itself: the session's path of
     * the views being expanded ({@link ConnectContext#getViewExpansionPath}, which {@code QueryAnalyzer.visitView}
     * fills while it analyzes a body, nested views and subqueries included) is not empty. A view created in either
     * dialect is covered; a native session keeps the native rule (the temporary table first, in a view body too).
     */
    public static boolean skipsTemporaryTableInQuery(TableName tableName, ConnectContext session) {
        return skipsTemporaryTable(tableName) || inSparkViewBody(session);
    }

    static boolean inSparkViewBody(ConnectContext session) {
        return session != null && SparkDialect.NAME.equalsIgnoreCase(session.getSessionVariable().getSqlDialect())
                && !session.getViewExpansionPath().isEmpty();
    }

    // ------------------------------------------------------------------------------------------ the builder side

    /** The native switch of the temporary tables applies to the Spark statements as well. */
    static void checkEnabled() {
        if (!Config.enable_experimental_temporary_table) {
            throw new SemanticException("The feature is disabled by FE config: enable_experimental_temporary_table, "
                    + "the temporary tables are not available");
        }
    }

    /** D1166: the clauses Databricks rejects for a temporary table, and a qualified name. */
    static void rejectClauses(String statement, List<String> nameParts, boolean external, boolean using,
                              SparkSqlBaseParser.CreateTableClausesContext clauses) {
        if (nameParts.size() > 1) {
            throw new SemanticException("%s does not take a database name: %s. A temporary table belongs to the "
                    + "session; write the table name only", statement, String.join(".", nameParts));
        }
        if (external) {
            rejectClause(statement, "EXTERNAL");
        }
        if (using) {
            rejectClause(statement, "USING");
        }
        if (clauses == null) {
            return;
        }
        if (!clauses.locationSpec().isEmpty()) {
            rejectClause(statement, "LOCATION");
        }
        if (clauses.partitioning != null) {
            rejectClause(statement, "PARTITIONED BY");
        }
        if (!clauses.clusterBySpec().isEmpty()) {
            rejectClause(statement, "CLUSTER BY");
        }
        if (!clauses.bucketSpec().isEmpty()) {
            rejectClause(statement, "CLUSTERED BY");
        }
        if (clauses.options != null) {
            rejectClause(statement, "OPTIONS");
        }
        if (clauses.tableProps != null) {
            rejectClause(statement, "TBLPROPERTIES");
        }
        if (!clauses.skewSpec().isEmpty()) {
            rejectClause(statement, "SKEWED BY");
        }
        if (!clauses.rowFormat().isEmpty()) {
            rejectClause(statement, "ROW FORMAT");
        }
        if (!clauses.createFileFormat().isEmpty()) {
            rejectClause(statement, "STORED AS");
        }
    }

    private static void rejectClause(String statement, String clause) {
        throw new SemanticException("%s does not support %s: a temporary table is a session table of StarRocks, "
                + "remove the %s clause", statement, clause, clause);
    }

    /** D1165: IF NOT EXISTS and REPLACE contradict each other. */
    static SemanticException ifNotExistsWithReplace(String statement) {
        return new SemanticException("%s cannot be used with IF NOT EXISTS: REPLACE always creates the table",
                statement);
    }

    /**
     * A part of a temporary table statement that the Spark dialect does not translate (a generated column, an
     * unsupported construct in the query): the statement is not downgraded to the StarRocks parser, which would
     * read neither TEMP nor the Spark query, so the reason is reported as it is.
     */
    static SemanticException notTranslated(String statement, RuntimeException e) {
        return new SemanticException("%s is not supported: %s", statement, e.getMessage());
    }

    static CreateTemporaryTableStmt createStmt(boolean ifNotExists, TableRef tableRef, List<ColumnDef> columns,
                                               String comment, Replace replace, NodePosition pos) {
        if (replace != null) {
            return new ReplaceTemporaryTableStmt(tableRef, columns, comment, replace, pos);
        }
        return new CreateTemporaryTableStmt(ifNotExists, false, tableRef, columns, null, "", null, null, null, null,
                null, null, comment, null, null, pos);
    }

    /** REPLACE ... AS query: the replacement keeps its query, which is checked before the old table is dropped. */
    static void attachQuery(CreateTemporaryTableStmt create, QueryStatement query) {
        if (create instanceof ReplaceTemporaryTableStmt) {
            ((ReplaceTemporaryTableStmt) create).setQuery(query);
        }
    }

    /** DROP TEMP|TEMPORARY TABLE [IF EXISTS] t; a qualified name is rejected as for CREATE. */
    static DropTemporaryTableStmt dropStmt(boolean ifExists, List<String> nameParts, TableRef tableRef,
                                           boolean purge) {
        checkEnabled();
        rejectClauses("DROP TEMPORARY TABLE", nameParts, false, false, null);
        return new DropTemporaryTableStmt(ifExists, tableRef, purge);
    }

    // ------------------------------------------------------------------------------------- the analyzer side

    /**
     * D1167/D1168: a Spark DELETE or UPDATE of a temporary table is rejected, as in Databricks (DELETE FROM a
     * temporary table is not supported there; UPDATE is, but not here: the temporary table of the Spark dialect is
     * no primary key table). A native statement keeps the native behavior.
     */
    public static void checkWrite(StatementBase statement, Table table, String operation) {
        if (statement == null || statement.getParsedDialect() != ParsedDialect.SPARK || table == null
                || !table.isTemporaryTable()) {
            return;
        }
        if ("DELETE".equals(operation)) {
            throw new SemanticException("DELETE is not supported for the temporary table %s in the Spark dialect: "
                    + "re-create the table with the rows to keep instead, for example CREATE OR REPLACE TEMP TABLE "
                    + "%s AS SELECT * FROM <a copy> WHERE NOT (<condition>)", table.getName(), table.getName());
        }
        throw new SemanticException("%s is not supported for the temporary table %s in the Spark dialect: "
                + "re-create the table with CREATE OR REPLACE TEMP TABLE ... AS SELECT instead", operation,
                table.getName());
    }

    // ------------------------------------------------------------------------------------- the executor side

    /**
     * Drops the session's table that a {@link ReplaceTemporaryTableStmt} replaces, right before the native creation.
     * CREATE OR REPLACE ignores a missing table; REPLACE requires it. Precondition (call site gate): none, any other
     * statement returns at once.
     */
    public static void dropReplacedTable(CreateTableStmt stmt, ConnectContext context) {
        if (!(stmt instanceof ReplaceTemporaryTableStmt)) {
            return;
        }
        ReplaceTemporaryTableStmt replace = (ReplaceTemporaryTableStmt) stmt;
        if (replace.getQuery() != null) {
            rejectSelfReference(replace);
        }
        DropTemporaryTableStmt drop = new DropTemporaryTableStmt(
                replace.getReplace() == Replace.CREATE_OR_REPLACE, replace.getTableRef(), true);
        drop.setSessionId(context.getSessionId());
        context.getGlobalStateMgr().getMetadataMgr().dropTemporaryTable(drop);
    }

    /**
     * Q4 of batch 11: a REPLACE whose query reads the temporary table it replaces is rejected before anything is
     * dropped. The old table would be dropped before the query runs, and the query would read the dropped table: no
     * error, an empty table, the rows lost. Databricks supports the statement; here it is a known difference.
     *
     * <p>Checked here, right before the drop, and not while the statement is translated: only the analyzed query
     * knows what a name resolves to (a CTE of the same name, a qualified reference and a view body are not the
     * temporary table, D1171 and Q6). The query is the instance the CTAS analyzed, so every table relation of it,
     * in subqueries and CTE bodies too, carries its resolved table. A temporary table that a Spark query resolves is
     * written without a database, so it is in the current database, as the replaced table is: the name decides.
     */
    static void rejectSelfReference(ReplaceTemporaryTableStmt replace) {
        String name = replace.getTableName();
        boolean[] found = {false};
        new AstTraverser<Void, Void>() {
            @Override
            public Void visitTable(TableRelation node, Void context) {
                Table table = node.getTable();
                if (table != null && table.isTemporaryTable() && table.getName().equalsIgnoreCase(name)) {
                    found[0] = true;
                }
                return null;
            }
        }.visit(replace.getQuery());
        if (found[0]) {
            throw new SemanticException("%s cannot read the temporary table it replaces: %s. The query of a REPLACE "
                    + "must not reference the replaced temporary table itself; copy its rows to another temporary "
                    + "table first", replace.getReplace() == Replace.CREATE_OR_REPLACE
                    ? "CREATE OR REPLACE TEMPORARY TABLE" : "REPLACE TEMPORARY TABLE", name);
        }
    }
}
