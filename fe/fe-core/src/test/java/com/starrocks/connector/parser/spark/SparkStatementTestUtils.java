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
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.Assertions;

import java.util.List;

/**
 * Helpers of the tests of the statements of the Spark dialect.
 */
final class SparkStatementTestUtils {
    private SparkStatementTestUtils() {
    }

    /**
     * The Spark dialect rejects the statement with the reason in the message. The downgrade is turned off so that a
     * statement the StarRocks parser accepts is not silently parsed by it instead.
     */
    static void assertRejected(String sql, String expectedMessage) {
        SparkTestBase.connectContext.getSessionVariable().setEnableDialectDowngrade(false);
        try {
            RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                    () -> SqlParser.parse(sql, SparkTestBase.connectContext.getSessionVariable()), sql);
            Assertions.assertTrue(e.getMessage().contains(expectedMessage), e.getMessage());
        } finally {
            SparkTestBase.connectContext.getSessionVariable().setEnableDialectDowngrade(true);
        }
    }

    /**
     * Parses the statement, which must not be handled by the Spark dialect but by the StarRocks parser.
     */
    static StatementBase parseDowngraded(String sql) {
        StatementBase stmt = SparkTestBase.parseOne(sql);
        Assertions.assertEquals(ParsedDialect.STARROCKS, stmt.getParsedDialect(), sql);
        return stmt;
    }

    /**
     * A query or a write that the Spark parser cannot read (or a request that holds one) is not handed to the
     * StarRocks parser: with {@code enable_dialect_downgrade} on it fails with the error of the Spark parser, the same
     * class and message as with the downgrade off (sr-dialect-downgrade: the StarRocks parser would run it with the
     * StarRocks semantics, {@code ||} as OR, 1-based subscripts, byte lengths).
     */
    static RuntimeException assertNotDowngraded(String sql) {
        SessionVariable sessionVariable = SparkTestBase.connectContext.getSessionVariable();
        boolean downgrade = sessionVariable.isEnableDialectDowngrade();
        try {
            sessionVariable.setEnableDialectDowngrade(false);
            RuntimeException sparkError = Assertions.assertThrows(RuntimeException.class,
                    () -> SqlParser.parse(sql, sessionVariable),
                    "precondition: the Spark parser cannot read " + sql);
            sessionVariable.setEnableDialectDowngrade(true);
            RuntimeException error = Assertions.assertThrows(RuntimeException.class,
                    () -> SqlParser.parse(sql, sessionVariable),
                    "a query or write was downgraded to the StarRocks parser: " + sql);
            Assertions.assertEquals(sparkError.getClass(), error.getClass(),
                    sql + ": expected the Spark parser error [" + sparkError.getMessage() + "], got ["
                            + error.getMessage() + "]");
            Assertions.assertEquals(sparkError.getMessage(), error.getMessage(),
                    sql + ": the error must be the one of the Spark parser");
            return error;
        } finally {
            sessionVariable.setEnableDialectDowngrade(downgrade);
        }
    }

    /**
     * A definition in the StarRocks syntax, or a session or management statement with an expression, that the Spark
     * parser cannot read is not handed to the StarRocks parser either: with {@code enable_dialect_downgrade} on it
     * fails with the error of the Spark parser, the same class and the same text followed by the hint to run it with
     * sql_dialect = 'starrocks' (SparkDowngradeScope#STARROCKS_DIALECT_HINT); with the downgrade off the error is the
     * Spark parser one, without the hint.
     */
    static RuntimeException assertRefusedWithHint(String sql) {
        SessionVariable sessionVariable = SparkTestBase.connectContext.getSessionVariable();
        boolean downgrade = sessionVariable.isEnableDialectDowngrade();
        try {
            sessionVariable.setEnableDialectDowngrade(false);
            RuntimeException sparkError = Assertions.assertThrows(RuntimeException.class,
                    () -> SqlParser.parse(sql, sessionVariable),
                    "precondition: the Spark parser cannot read " + sql);
            Assertions.assertFalse(sparkError.getMessage().contains(SparkDowngradeScope.STARROCKS_DIALECT_HINT),
                    sql + ": the downgrade is off, no hint: " + sparkError.getMessage());
            sessionVariable.setEnableDialectDowngrade(true);
            RuntimeException error = Assertions.assertThrows(RuntimeException.class,
                    () -> SqlParser.parse(sql, sessionVariable),
                    "a definition was downgraded to the StarRocks parser: " + sql);
            Assertions.assertEquals(sparkError.getClass(), error.getClass(),
                    sql + ": expected the Spark parser error [" + sparkError.getMessage() + "], got ["
                            + error.getMessage() + "]");
            Assertions.assertEquals(sparkError.getMessage() + SparkDowngradeScope.STARROCKS_DIALECT_HINT,
                    error.getMessage(), sql + ": the Spark parser error followed by the hint");
            return error;
        } finally {
            sessionVariable.setEnableDialectDowngrade(downgrade);
        }
    }

    /**
     * A request of management statements that the Spark parser cannot read still falls back to the StarRocks parser
     * with {@code enable_dialect_downgrade} on (and, as before, fails without it).
     */
    static List<StatementBase> assertStillDowngraded(String sql) {
        SessionVariable sessionVariable = SparkTestBase.connectContext.getSessionVariable();
        boolean downgrade = sessionVariable.isEnableDialectDowngrade();
        try {
            sessionVariable.setEnableDialectDowngrade(false);
            Assertions.assertThrows(RuntimeException.class, () -> SqlParser.parse(sql, sessionVariable),
                    "precondition: the Spark parser cannot read " + sql);
            sessionVariable.setEnableDialectDowngrade(true);
            List<StatementBase> statements = SqlParser.parse(sql, sessionVariable);
            Assertions.assertFalse(statements.isEmpty(), sql);
            for (StatementBase statement : statements) {
                Assertions.assertEquals(ParsedDialect.STARROCKS, statement.getParsedDialect(),
                        sql + ": " + statement.getClass().getSimpleName());
            }
            return statements;
        } finally {
            sessionVariable.setEnableDialectDowngrade(downgrade);
        }
    }
}
