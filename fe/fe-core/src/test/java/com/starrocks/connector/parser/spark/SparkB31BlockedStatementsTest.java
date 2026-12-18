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
import com.starrocks.sql.ast.CreateTableAsSelectStmt;
import com.starrocks.sql.ast.CreateTableStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.DateLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * Batch 31 (audit-b31-fix1.md): the preparation statements of Spark's own SQL tests (SQLQueryTestSuite) that failed and
 * blocked the statements after them. Expected behaviour measured on Spark 3.5.2 and 4.2.0 (the same in both):
 * <ol>
 *   <li>P31-1, the cast aliases of FunctionRegistry ({@code boolean tinyint smallint int bigint float double decimal
 *   string binary}, with {@code date} and {@code timestamp} already done): {@code float(15.0)} is
 *   {@code CAST(15.0 AS FLOAT)} with the session's eval mode ({@code bigint('abc')} raises CAST_INVALID_INPUT under
 *   ANSI), {@code decimal(x)} is DECIMAL(10, 0); the output column is named like the argument
 *   ({@code float(15.0)} is {@code 15.0}, {@code bigint(trim(x))} is {@code trim(x)}).</li>
 *   <li>P31-2, a TIMESTAMP literal with a zone after the seconds ({@code '1582-06-01 11:33:33.123UTC+080000'},
 *   {@code '... Z'}, {@code '...+08:00'}, {@code '... PST'}, {@code '...Europe/Paris'}) is that instant shown in the
 *   session zone; TIMESTAMP_NTZ drops the zone. A zone after the minutes, or an unknown zone, is INVALID_TYPED_LITERAL.
 *   </li>
 *   <li>P31-3, {@code USING json} and {@code USING csv} of a table in the StarRocks catalog are ignored like
 *   {@code USING parquet}: the table is a native one.</li>
 * </ol>
 */
public class SparkB31BlockedStatementsTest extends SparkTestBase {
    private String savedVersion;
    private String savedAnsi;
    private String savedTimeZone;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        SessionVariable sv = connectContext.getSessionVariable();
        savedVersion = sv.getSparkVersion();
        savedAnsi = sv.getSparkAnsiEnabledRaw();
        savedTimeZone = sv.getTimeZone();
    }

    @AfterEach
    public void restore() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion(savedVersion);
        sv.setSparkAnsiEnabledRaw(savedAnsi);
        sv.setTimeZone(savedTimeZone);
        sv.setSqlDialect("spark");
    }

    private static void session(String version, boolean ansi) {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion(version);
        sv.setSparkAnsiEnabled(ansi);
    }

    private static SelectRelation select(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return (SelectRelation) ((QueryStatement) statement).getQueryRelation();
    }

    private static Expr output(String sql) {
        return select(sql).getOutputExpression().get(0);
    }

    // ------------------------------------------------ P31-1 ----------------------------------------------------

    private static final String[][] ALIASES = {
            {"boolean", "BOOLEAN"}, {"tinyint", "TINYINT"}, {"smallint", "SMALLINT"}, {"int", "INT"},
            {"bigint", "BIGINT"}, {"float", "FLOAT"}, {"double", "DOUBLE"}, {"decimal", "DECIMAL"},
            {"string", "STRING"}, {"binary", "BINARY"}};

    private static final String[] ARGUMENTS = {"15.0", "15", "'  0.0 '", "trim(ta)", "tb", "te", "tf", "tj", "ta"};

    @Test
    public void castAliasIsTheCast() {
        for (String[] version : new String[][] {
                {"3.5", "false"}, {"3.5", "true"}, {"4.2", "true"}, {"4.2", "false"}}) {
            session(version[0], Boolean.parseBoolean(version[1]));
            for (String[] alias : ALIASES) {
                for (String argument : ARGUMENTS) {
                    String what = version[0] + "/" + version[1] + " " + alias[0] + "(" + argument + ")";
                    String castSql = "select cast(" + argument + " as " + alias[1] + ") from tall";
                    String aliasSql = "select " + alias[0] + "(" + argument + ") from tall";
                    Expr expected;
                    try {
                        expected = output(castSql);
                    } catch (RuntimeException e) {
                        // a cast the dialect rejects is rejected in the function form as well
                        Assertions.assertThrows(RuntimeException.class, () -> output(aliasSql), what);
                        continue;
                    }
                    Expr actual = output(aliasSql);
                    Assertions.assertEquals(expected.getType(), actual.getType(), what);
                    Assertions.assertEquals(ExprToSql.toSql(expected), ExprToSql.toSql(actual), what);
                }
            }
        }
    }

    @Test
    public void decimalAliasIsDecimalTenZero() {
        Type decimal10 = output("select cast(1 as decimal(10, 0))").getType();
        Assertions.assertEquals(decimal10, output("select decimal(1)").getType());
        Assertions.assertEquals(decimal10, output("select decimal(1.5)").getType());
        Assertions.assertEquals(decimal10, output("select decimal(tf) from tall").getType());
    }

    @Test
    public void castAliasIsNamedLikeItsArgument() {
        List<String> names = select("select float(15.0), bigint(trim(ta)), double(tf), int(tb + 1), cast(tc as int), "
                + "concat(string(tc), 'x'), date(ta) from tall").getColumnOutputNames();
        Assertions.assertEquals(List.of("15.0", "trim(ta)", "tf", "(tb + 1)", "tc", "concat(tc, x)", "ta"), names);
    }

    @Test
    public void castAliasOfAColumnIsNotAGeneratedAliasOfAView() {
        // Spark: CREATE VIEW v AS SELECT double(c) ... is accepted, SELECT float(1.0) is
        // CREATE_PERMANENT_VIEW_WITHOUT_ALIAS for the expression "1.0" (3.5.2)
        analyzeSuccess("create view v31c as select double(tf), int(t.tb) from tall t");
        analyzeFail("create view v31d as select float(1.0)", "the expression \"1.0\"");
    }

    @Test
    public void castAliasInValuesOfAView() {
        // subquery/in-subquery/in-limit:0, typeCoercion/native/mapZipWith:0 and postgreSQL/int8:1, cut down
        analyzeSuccess("create view v31 as select * from values ('val1a', 6S, 8, 10L, float(15.0), 20D, "
                + "decimal(1), double('  0.0 ')) as t1(a, b, c, d, e, f, g, h)");
        analyzeSuccess("select map(float(1.1), float(2.2)), bigint(trim('  123   ')), boolean('f'), tinyint('0')");
    }

    @Test
    public void otherArgumentCountsAreStillFunctions() {
        analyzeFail("select float(1, 2)", "float");
        analyzeFail("select int()", "int");
    }

    // ------------------------------------------------ P31-2 ----------------------------------------------------

    private static String timestamp(String literal) {
        Expr expr = output("select " + literal);
        Assertions.assertTrue(expr instanceof DateLiteral, literal + " is " + ExprToSql.toSql(expr));
        return ((DateLiteral) expr).getStringValue();
    }

    @Test
    public void timestampLiteralWithAZone() {
        connectContext.getSessionVariable().setTimeZone("America/Los_Angeles");
        for (String version : new String[] {"3.5", "4.2"}) {
            session(version, version.equals("4.2"));
            Assertions.assertEquals("1582-05-31 19:40:35.123000",
                    timestamp("timestamp '1582-06-01 11:33:33.123UTC+080000'"));
            Assertions.assertEquals("1969-12-31 15:00:00",
                    timestamp("timestamp '1970-01-01 00:00:00.000Europe/Paris'"));
            Assertions.assertEquals("2018-11-17 05:33:33.123000", timestamp("timestamp '2018-11-17 13:33:33.123Z'"));
            Assertions.assertEquals("2018-11-17 05:33:33.123000", timestamp("timestamp '2018-11-17 13:33:33.123 Z'"));
            Assertions.assertEquals("2018-11-16 21:33:33", timestamp("timestamp '2018-11-17T13:33:33+08:00'"));
            Assertions.assertEquals("2018-11-16 21:33:33", timestamp("timestamp '2018-11-17 13:33:33 +8:00'"));
            Assertions.assertEquals("2018-11-16 21:33:33", timestamp("timestamp '2018-11-17 13:33:33 GMT+8'"));
            Assertions.assertEquals("2018-11-17 13:33:33", timestamp("timestamp '2018-11-17 13:33:33 PST'"));
            Assertions.assertEquals("2018-11-17 05:33:33", timestamp("timestamp_ltz '2018-11-17 13:33:33 UTC'"));
            Assertions.assertEquals("2018-01-06 19:03:03", timestamp("timestamp '2018-1-7 3:3:3Z'"));
            Assertions.assertEquals("2018-11-17 13:33:33", timestamp("timestamp_ntz '2018-11-17 13:33:33+08:00'"));
            Assertions.assertEquals("2018-11-17 13:33:33", timestamp("timestamp_ntz '2018-11-17T13:33:33Z'"));
            // without a zone nothing changes
            Assertions.assertEquals("2018-11-17 13:33:33.123000", timestamp("timestamp '2018-11-17 13:33:33.123'"));
        }
    }

    @Test
    public void timestampLiteralWithAZoneFollowsTheSessionZone() {
        connectContext.getSessionVariable().setTimeZone("Asia/Shanghai");
        Assertions.assertEquals("2018-11-17 21:33:33.123000", timestamp("timestamp '2018-11-17 13:33:33.123Z'"));
    }

    @Test
    public void timestampLiteralWithAnInvalidZone() {
        connectContext.getSessionVariable().setTimeZone("America/Los_Angeles");
        for (String literal : new String[] {"'2018-11-17 13:33:33 Foo/Bar'", "'2018-11-17 13:33Europe/Paris'",
                "'2018-11-17Europe/Paris'"}) {
            Assertions.assertThrows(RuntimeException.class, () -> parseOne("select timestamp " + literal), literal);
        }
    }

    @Test
    public void viewOverTimestampsWithZones() {
        // datetime-formatting:0, cut down
        connectContext.getSessionVariable().setTimeZone("America/Los_Angeles");
        analyzeSuccess("create view v31ts as select col from values (timestamp '1582-06-01 11:33:33.123UTC+080000'), "
                + "(timestamp '1970-12-31 23:59:59.999Asia/Srednekolymsk'), "
                + "(timestamp '2100-01-01 01:33:33.123America/Los_Angeles') t(col)");
    }

    // ------------------------------------------------ P31-3 ----------------------------------------------------

    @Test
    public void usingJsonOrCsvIsANativeTable() {
        for (String provider : new String[] {"json", "csv", "JSON", "CSV"}) {
            StatementBase create = parseOne("create table t31_" + provider + "(c int) using " + provider);
            Assertions.assertInstanceOf(CreateTableStmt.class, create, provider);
            Map<String, String> properties = ((CreateTableStmt) create).getProperties();
            Assertions.assertTrue(properties == null || !properties.containsKey("file_format"), provider);
            StatementBase ctas = parseOne("create table t31c_" + provider + " using " + provider
                    + " as with s as (select 42 as col) select * from s");
            Assertions.assertInstanceOf(CreateTableAsSelectStmt.class, ctas, provider);
        }
    }

    @Test
    public void otherProvidersAreStillUnsupported() {
        Assertions.assertThrows(RuntimeException.class, () -> parseOne("create table t31x(c int) using text"));
        Assertions.assertThrows(RuntimeException.class, () -> parseOne("create table t31y(c int) using delta"));
    }
}
