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

import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.ast.OriginStatement;
import com.starrocks.sql.ast.ParseNode;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.sql.parser.dialect.DialectDowngradePolicy;
import com.starrocks.sql.parser.dialect.SqlDialect;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * The Spark SQL dialect ({@code set sql_dialect = 'spark'}). Statements are parsed by the Spark grammar and
 * translated to StarRocks AST by {@link SparkAstBuilder}. A request that cannot be handled falls back to the
 * StarRocks parser through {@link DialectDowngradePolicy} only if it holds nothing but management statements and
 * queries that only read variables ({@link SparkDowngradeScope}); such a statement keeps
 * {@link ParsedDialect#STARROCKS}. No other query and no write is parsed by the StarRocks parser. The session is not
 * modified while parsing.
 */
public class SparkDialect implements SqlDialect {
    private static final Logger LOG = LogManager.getLogger(SparkDialect.class);

    public static final String NAME = "spark";

    public static final SparkDialect INSTANCE = new SparkDialect();

    private SparkDialect() {
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String displayName() {
        return "Spark";
    }

    @Override
    public List<StatementBase> parse(String sql, SessionVariable sessionVariable) {
        // one snapshot per statement list: the parser, the builders and the function translator read it, and the
        // calls it creates carry it to the analyzer. It is closed on every exit, the downgrade included, so the
        // StarRocks parser that a fallback runs never sees it.
        SparkSemantics semantics = SparkSemantics.of(sessionVariable);
        try (SparkSemantics.Scope ignored = SparkSemantics.enter(semantics)) {
            return parseWithSemantics(sql, sessionVariable);
        } catch (SparkUnsupportedException | ParsingException e) {
            LOG.debug("Spark parse sql [{}] error, cause by {}", sql, e.getMessage());
            // Spark 4.2 syntax that is known and not translated is named, instead of being tried on the StarRocks
            // parser, which reads some of it (QUALIFY, SELECT * EXCEPT) with another meaning
            Spark42UnsupportedSyntax.rejectIfUsed(semantics, sql);
            // only a request of session and management statements without an expression and of variable reads falls
            // back (SparkDowngradeScope): any other query, a write or a definition, alone or with other statements, raises the
            // Spark error, as with enable_dialect_downgrade off
            return DialectDowngradePolicy.rollback(this, sql, sessionVariable, e, SparkDowngradeScope::mayDowngrade,
                    SparkDialect::refusal);
        }
    }

    /**
     * The error of a request the StarRocks parser reads but the downgrade refuses: the Spark parser error, followed by
     * {@link SparkDowngradeScope#STARROCKS_DIALECT_HINT} when every statement is a definition or a session or
     * management statement (never with a query or a write). The class of the error does not change.
     */
    private static RuntimeException refusal(List<StatementBase> statements, RuntimeException sparkError) {
        if (!SparkDowngradeScope.refusalHasHint(statements)) {
            return sparkError;
        }
        String hint = SparkDowngradeScope.STARROCKS_DIALECT_HINT;
        if (sparkError instanceof ParsingException) {
            return ((ParsingException) sparkError).withAppendedHint(hint);
        }
        if (sparkError.getClass() == SparkUnsupportedException.class) {
            SparkUnsupportedException e = new SparkUnsupportedException(sparkError.getMessage() + hint);
            e.setStackTrace(sparkError.getStackTrace());
            return e;
        }
        return sparkError;
    }

    /**
     * Batch 23: the body of a view created in the Spark dialect ({@link SparkViewDefinition#parse}), parsed under the
     * settings the view froze. Never falls back to the StarRocks parser: the text was a Spark query when the view was
     * created, and reading it with another grammar would change its meaning.
     *
     * @return the single statement of the text
     */
    static StatementBase parseViewBody(String sql, SessionVariable sessionVariable) {
        SparkSemantics semantics = SparkSemantics.of(sessionVariable);
        try (SparkSemantics.Scope ignored = SparkSemantics.enter(semantics)) {
            List<StatementBase> statements = INSTANCE.parseWithSemantics(sql, sessionVariable);
            if (statements.size() != 1) {
                throw new SparkUnsupportedException("A view definition must be one query, got " + statements.size()
                        + " statements");
            }
            return statements.get(0);
        }
    }

    private List<StatementBase> parseWithSemantics(String sql, SessionVariable sessionVariable) {
        List<SparkSqlBaseParser.SingleStatementContext> contexts =
                new SparkParser(sessionVariable).parseStatements(sql);
        if (contexts.isEmpty()) {
            // nothing but whitespace or comments, let the StarRocks parser decide
            throw new SparkUnsupportedException("No statement found");
        }
        SparkAstBuilder builder = new SparkAstBuilder(sessionVariable);
        List<StatementBase> statements = new ArrayList<>(contexts.size());
        for (int idx = 0; idx < contexts.size(); ++idx) {
            ParseNode node = builder.visit(contexts.get(idx));
            if (!(node instanceof StatementBase)) {
                throw SparkAstBuilder.unsupported(contexts.get(idx));
            }
            StatementBase statement = (StatementBase) node;
            statement.setOrigStmt(new OriginStatement(sql, idx));
            statement.setParsedDialect(ParsedDialect.SPARK);
            statements.add(statement);
        }
        return statements;
    }
}
