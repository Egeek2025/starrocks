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

import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.ast.QueryPeriod;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;

import java.math.BigInteger;

import static com.starrocks.connector.parser.spark.SparkAstBuilder.unsupported;
import static com.starrocks.connector.parser.spark.SparkParserUtils.pos;

/**
 * Maps the Spark time-travel clause of a table reference onto the StarRocks {@link QueryPeriod} that the
 * StarRocks parser builds for {@code FOR (VERSION|TIMESTAMP|SYSTEM_TIME) AS OF}.
 *
 * <p>Spark has exactly two forms here:
 * <ul>
 *   <li>{@code [FOR] (SYSTEM_)VERSION AS OF <int|string>} becomes {@link QueryPeriod.PeriodType#VERSION};</li>
 *   <li>{@code [FOR] (SYSTEM_)TIME AS OF <valueExpression>} becomes {@link QueryPeriod.PeriodType#TIMESTAMP}.</li>
 * </ul>
 * StarRocks resolves a query period to a {@code ConstantOperator} (see {@code QueryPeriodResolver}), which only a
 * literal does, so a non-literal timestamp expression is rejected instead of being passed on to fail later with a
 * less specific analyzer error. Whether the table supports time travel at all (Iceberg, Paimon, ...) is left to the
 * analyzer, which rejects native tables with its own message.
 */
public final class SparkTemporalClause {
    private SparkTemporalClause() {
    }

    static QueryPeriod translate(SparkSqlBaseParser.TemporalClauseContext ctx, SparkAstBuilder root) {
        if (ctx.VERSION() != null || ctx.SYSTEM_VERSION() != null) {
            return new QueryPeriod(QueryPeriod.PeriodType.VERSION, versionValue(ctx.version()));
        }
        return new QueryPeriod(QueryPeriod.PeriodType.TIMESTAMP, timestampValue(ctx, root));
    }

    /**
     * The Spark grammar of {@code VERSION AS OF} only has an integer snapshot id or a string tag/branch name.
     */
    private static Expr versionValue(SparkSqlBaseParser.VersionContext ctx) {
        NodePosition pos = pos(ctx);
        if (ctx.INTEGER_VALUE() == null) {
            return new StringLiteral(SparkParserUtils.stringLit(ctx.stringLit()), pos);
        }
        String text = ctx.INTEGER_VALUE().getText();
        BigInteger value = new BigInteger(text);
        if (value.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw unsupported("VERSION AS OF " + text + " outside the 64-bit snapshot id range; use a snapshot id "
                    + "that fits in BIGINT or a tag/branch name");
        }
        return new IntLiteral(value.longValue(), pos);
    }

    /**
     * StarRocks keeps the timestamp as an expression but resolves it to a constant during analysis, which only a
     * literal satisfies; {@code current_timestamp()} or a column reference cannot be carried.
     */
    private static Expr timestampValue(SparkSqlBaseParser.TemporalClauseContext ctx, SparkAstBuilder root) {
        if (ctx.timestamp == null) {
            throw unsupported("time travel TIMESTAMP AS OF without a value");
        }
        Expr value = root.visit(ctx.timestamp, Expr.class);
        if (!(value instanceof LiteralExpr)) {
            throw unsupported("time travel TIMESTAMP AS OF with a non-constant expression ["
                    + SparkParserUtils.abbreviate(SparkParserUtils.originalText(ctx.timestamp)) + "]; StarRocks "
                    + "requires a constant, use a literal such as TIMESTAMP AS OF TIMESTAMP '2024-01-01 00:00:00'");
        }
        return value;
    }

    /**
     * The analyzer's temporal clause check on a table (QueryAnalyzer, F18b): the Spark parser sets only the period
     * object, so in a Spark session the object counts as a temporal clause too. Every other session keeps the baseline
     * check on the clause text: the Trino parser also sets only the object, and the baseline lets that through.
     */
    public static boolean isSparkPeriod(TableRelation relation, ConnectContext session) {
        return relation.getQueryPeriod() != null && session != null
                && SparkDialect.NAME.equalsIgnoreCase(session.getSessionVariable().getSqlDialect());
    }
}
