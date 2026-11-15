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

package com.starrocks.sql.parser;

import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.utframe.UtFrameUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * D2 of the phase 2 batch 5a: the internal SQL helper parses StarRocks text with the StarRocks parser in a Spark
 * session and behaves exactly like {@link SqlParser#parse(String, com.starrocks.qe.SessionVariable)} otherwise.
 */
public class SqlParserInternalTest {
    // Trino rejects it with "mismatched input '3'" (TrinoDialectDowngradeTest), StarRocks parses it
    private static final String STARROCKS_ONLY = "select date_add('2010-11-30 23:59:59', INTERVAL 3 DAY)";

    private ConnectContext context;

    @BeforeEach
    public void setUp() {
        context = UtFrameUtils.createDefaultCtx();
        context.setThreadLocalInfo();
    }

    @AfterEach
    public void tearDown() {
        context.setRelationAliasCaseInSensitive(false);
        ConnectContext.remove();
    }

    private StatementBase parseInternal(String sql) {
        context.setRelationAliasCaseInSensitive(false);
        List<StatementBase> statements = SqlParser.parseInternal(sql, context.getSessionVariable());
        Assertions.assertFalse(statements.isEmpty());
        return statements.get(0);
    }

    private StatementBase parse(String sql) {
        context.setRelationAliasCaseInSensitive(false);
        List<StatementBase> statements = SqlParser.parse(sql, context.getSessionVariable());
        Assertions.assertFalse(statements.isEmpty());
        return statements.get(0);
    }

    @Test
    public void testTrinoSqlGoesThroughTheTrinoParserInBothEntryPoints() {
        context.getSessionVariable().setSqlDialect("trino");
        parse("select 1");
        Assertions.assertTrue(context.isRelationAliasCaseInsensitive(),
                "parse must use the Trino parser and set the Trino alias flag");
        parseInternal("select 1");
        Assertions.assertTrue(context.isRelationAliasCaseInsensitive(),
                "parseInternal must use the Trino parser like parse");
    }

    @Test
    public void testTrinoDowngradesInBothEntryPoints() {
        context.getSessionVariable().setSqlDialect("trino");
        context.getSessionVariable().setEnableDialectDowngrade(true);
        Assertions.assertNotNull(parse(STARROCKS_ONLY));
        Assertions.assertFalse(context.isRelationAliasCaseInsensitive(),
                "parse must fall back to the StarRocks parser and reset the Trino alias flag");
        Assertions.assertNotNull(parseInternal(STARROCKS_ONLY));
        Assertions.assertFalse(context.isRelationAliasCaseInsensitive(),
                "parseInternal must fall back to the StarRocks parser like parse");
    }

    @Test
    public void testTrinoWithoutDowngradeThrowsTheSameExceptionInBothEntryPoints() {
        context.getSessionVariable().setSqlDialect("trino");
        context.getSessionVariable().setEnableDialectDowngrade(false);
        Class<? extends Throwable> parseFailure = Assertions.assertThrows(Throwable.class,
                () -> parse(STARROCKS_ONLY)).getClass();
        Class<? extends Throwable> internalFailure = Assertions.assertThrows(Throwable.class,
                () -> parseInternal(STARROCKS_ONLY)).getClass();
        Assertions.assertEquals(parseFailure, internalFailure);
    }

    @Test
    public void testSparkSessionParsesInternalSqlWithTheStarRocksParser() {
        context.getSessionVariable().setSqlDialect("spark");
        Assertions.assertEquals(ParsedDialect.SPARK, parse("select 1").getParsedDialect(),
                "parse uses the Spark parser in a Spark session");
        Assertions.assertEquals(ParsedDialect.STARROCKS, parseInternal("select 1").getParsedDialect(),
                "parseInternal parses internal SQL with the StarRocks parser in a Spark session");
    }

    @Test
    public void testDefaultSessionUsesTheStarRocksParserInBothEntryPoints() {
        Assertions.assertEquals(ParsedDialect.STARROCKS, parse("select 1").getParsedDialect());
        Assertions.assertEquals(ParsedDialect.STARROCKS, parseInternal("select 1").getParsedDialect());
    }
}
