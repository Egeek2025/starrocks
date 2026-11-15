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

import com.starrocks.catalog.Database;
import com.starrocks.catalog.Table;
import com.starrocks.catalog.TableName;
import com.starrocks.qe.ConnectContext;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QualifiedName;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRef;

import java.util.Arrays;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Database and table names of a Spark statement are case-insensitive ({@code spark.sql.caseSensitive=false}).
 *
 * <p>The policy, applied in {@code MetadataMgr.getDb/getTable} so that every lookup of the analyzer and of the
 * planner lock collection sees the same object:
 * <ol>
 *   <li>the exact name wins, so objects that differ only by case keep working as they do in the default dialect;</li>
 *   <li>otherwise the names that are equal ignoring case are looked for: one match is the object, several matches
 *   are an ambiguity error, never a silent choice;</li>
 *   <li>the analyzer writes the real names back into the {@link TableName} of the relation, so the privilege check,
 *   the audit log and the dependencies of views use the names of the metadata and not the spelling of the query.</li>
 * </ol>
 *
 * <p>The fallback is active only while a statement parsed by the Spark dialect is analyzed or planned, see
 * {@link #bind}; the parser never changes a name, so objects created with mixed case stay reachable.
 */
public final class SparkCaseInsensitiveNames {
    private SparkCaseInsensitiveNames() {
    }

    /** Restores the session when closed. */
    public static final class Scope implements AutoCloseable {
        private static final Scope NOOP = new Scope(null, false, false, false, false);

        private final ConnectContext context;
        private final boolean restoreNames;
        private final boolean previous;
        private final boolean restoreAlias;
        private final boolean previousAlias;

        private Scope(ConnectContext context, boolean restoreNames, boolean previous, boolean restoreAlias,
                      boolean previousAlias) {
            this.context = context;
            this.restoreNames = restoreNames;
            this.previous = previous;
            this.restoreAlias = restoreAlias;
            this.previousAlias = previousAlias;
        }

        @Override
        public void close() {
            if (context == null) {
                return;
            }
            if (restoreNames) {
                context.setMetadataNameCaseInsensitive(previous);
            }
            if (restoreAlias) {
                context.setRelationAliasCaseInSensitive(previousAlias);
            }
        }
    }

    /**
     * Turns the case-insensitive lookup on for a statement parsed by the Spark dialect, until the scope is closed.
     * Other statements, a session with {@code spark_case_sensitive = true} and a missing session leave things alone.
     */
    public static Scope bind(ConnectContext context, StatementBase statement) {
        // This is the one place that has no call node to carry a snapshot (the metadata lookup is a session level
        // switch), so it computes the semantics of the session; SparkSemanticsUsageTest lists it as the exception.
        if (context == null || statement == null || statement.getParsedDialect() != ParsedDialect.SPARK
                || SparkSemantics.of(context.getSessionVariable()).caseSensitive()) {
            return Scope.NOOP;
        }
        boolean previous = context.isMetadataNameCaseInsensitive();
        context.setMetadataNameCaseInsensitive(true);
        return new Scope(context, true, previous, false, false);
    }


    /**
     * The binding of {@code Analyzer.analyze}: for a statement parsed by the Spark dialect, relation aliases are
     * case-insensitive, and database and table names fall back to other cases as in {@link #bind}. The parser does
     * not touch the session, so both flags are bound here from the dialect that parsed the statement and restored
     * when the scope is closed. Statements of other dialects keep whatever the session already has (the Trino dialect
     * sets the alias flag while parsing).
     */
    public static Scope bindAnalysis(ConnectContext context, StatementBase statement) {
        if (context == null || statement.getParsedDialect() != ParsedDialect.SPARK) {
            return Scope.NOOP;
        }
        boolean bindNames = !SparkSemantics.of(context.getSessionVariable()).caseSensitive();
        boolean previousNames = context.isMetadataNameCaseInsensitive();
        boolean previousAlias = context.isRelationAliasCaseInsensitive();
        context.setRelationAliasCaseInSensitive(true);
        if (bindNames) {
            context.setMetadataNameCaseInsensitive(true);
        }
        return new Scope(context, bindNames, previousNames, true, previousAlias);
    }

    /** Whether lookups for the session (the given one, or the one of the thread) fall back to other cases. */
    public static boolean isEnabled(ConnectContext context) {
        ConnectContext session = context != null ? context : ConnectContext.get();
        return session != null && session.isMetadataNameCaseInsensitive();
    }

    /**
     * The name among the candidates that equals the name ignoring case: null if there is none, an error if there are
     * several. The caller has tried the exact name already.
     *
     * @param kind "database" or "table", for the message
     * @param container the database of a table, for the message; may be null
     */
    public static String pick(String kind, String name, Collection<String> candidates, String container) {
        Set<String> matches = new TreeSet<>();
        for (String candidate : candidates) {
            if (candidate != null && candidate.equalsIgnoreCase(name)) {
                matches.add(candidate);
            }
        }
        if (matches.isEmpty()) {
            return null;
        }
        if (matches.size() > 1) {
            throw new SemanticException("Ambiguous %s name '%s'%s: it matches %s, use the exact spelling", kind, name,
                    container == null ? "" : " in database '" + container + "'", matches);
        }
        return matches.iterator().next();
    }

    /**
     * The database whose name equals {@code dbName} ignoring case, for {@code MetadataMgr#getDb} after the exact lookup
     * missed: null when there is none, or when the only match is spelled exactly like {@code dbName}.
     *
     * @param dbNames the names of the databases of the catalog
     * @param exactDb the exact lookup of a database by name
     */
    public static <D> D resolveDb(String dbName, Supplier<? extends Collection<String>> dbNames,
                                  Function<String, D> exactDb) {
        // Spark dialect: the exact name wins, a name that differs by case is the fallback
        String resolved = pick("database", dbName, dbNames.get(), null);
        if (resolved != null && !resolved.equals(dbName)) {
            return exactDb.apply(resolved);
        }
        return null;
    }

    /**
     * The table whose database and table names equal the given ones ignoring case, for {@code MetadataMgr#getTable}
     * after the exact lookup missed; null when there is none.
     */
    public static <T> T resolveTable(String dbName, String tblName, Predicate<String> dbExists,
                                     Supplier<? extends Collection<String>> dbNames,
                                     Function<String, ? extends Collection<String>> tableNames,
                                     BiFunction<String, String, T> exactTable) {
        // Spark dialect: the exact names win, names that differ by case are the fallback
        String realDb = dbExists.test(dbName)
                ? dbName : pick("database", dbName, dbNames.get(), null);
        if (realDb != null) {
            String realTable = pick("table", tblName,
                    tableNames.apply(realDb), realDb);
            if (realTable != null && (!realDb.equals(dbName) || !realTable.equals(tblName))) {
                return exactTable.apply(realDb, realTable);
            }
        }
        return null;
    }

    /**
     * Writes the names of the resolved objects into the name of the relation. Only a spelling that differs by case
     * is replaced; the database is the real one of the metadata when known.
     *
     * @param database the name of the database in the metadata, null to ask the table
     */
    public static void writeBack(TableName name, String database, Table table) {
        if (name == null || table == null) {
            return;
        }
        String realDb = database;
        if (realDb == null) {
            try {
                realDb = table.getCatalogDBName();
            } catch (RuntimeException e) {
                // a table of the internal catalog does not know its database; the name is already real
                realDb = null;
            }
        }
        if (realDb != null && name.getDb() != null && realDb.equalsIgnoreCase(name.getDb())
                && !realDb.equals(name.getDb())) {
            name.setDb(realDb);
        }
        String realTable = table.getName();
        if (realTable != null && name.getTbl() != null && realTable.equalsIgnoreCase(name.getTbl())
                && !realTable.equals(name.getTbl())) {
            name.setTbl(realTable);
        }
    }

    /**
     * The target of an INSERT with the names of the metadata (database and table differing only by case), so the
     * privilege check goes by the real names (former {@code InsertAnalyzer#canonicalTargetRef}). Returns {@code ref}
     * when the spelling is already the real one.
     */
    public static TableRef canonicalTargetRef(ConnectContext session, TableRef ref, Table table) {
        Database database = GlobalStateMgr.getCurrentState().getMetadataMgr()
                .getDb(session, ref.getCatalogName(), ref.getDbName());
        String db = database != null ? database.getFullName() : ref.getDbName();
        String tbl = table.getName() != null && table.getName().equalsIgnoreCase(ref.getTableName())
                ? table.getName() : ref.getTableName();
        if (db.equals(ref.getDbName()) && tbl.equals(ref.getTableName())) {
            return ref;
        }
        String alias = ref.hasExplicitAlias() ? ref.getExplicitAlias() : null;
        return new TableRef(QualifiedName.of(Arrays.asList(ref.getCatalogName(), db, tbl), ref.getPos()),
                ref.getPartitionRef(), alias, ref.getPos());
    }
}
