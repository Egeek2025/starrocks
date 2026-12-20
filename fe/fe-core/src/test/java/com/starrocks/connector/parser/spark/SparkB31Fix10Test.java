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

import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.SetOperationRelation;
import com.starrocks.sql.ast.SubqueryRelation;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Batch 31 fix10 (audit-b31-fix10.md, R5 postgreSQL): the special values of DATE/TIMESTAMP literals (P31-76), the
 * DATE literal of Spark's stringToDate (P31-77), the LIKE escape check (P31-78), NULL AND NULL (P31-79), the div
 * function (P31-80) and the div of a DECIMAL (P31-81), first/last over the peers of a RANGE frame (P31-82) and a
 * doubly parenthesized query with ORDER BY and LIMIT (P31-83). Expected behaviour from local runs of Spark 3.5.2 and
 * 4.2.0 with ANSI on and off; the runtime forms were run on the cluster in their StarRocks shape (audit-b31-fix10.md).
 */
public class SparkB31Fix10Test extends SparkTestBase {
    private String savedVersion;
    private String savedAnsi;
    private boolean savedDowngrade;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        savedVersion = connectContext.getSessionVariable().getSparkVersion();
        savedAnsi = connectContext.getSessionVariable().getSparkAnsiEnabledRaw();
        savedDowngrade = connectContext.getSessionVariable().isEnableDialectDowngrade();
        // an invalid literal is a parse error, which the downgrade would hand to the StarRocks parser
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSparkVersion(savedVersion);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw(savedAnsi);
        connectContext.getSessionVariable().setEnableDialectDowngrade(savedDowngrade);
    }

    private static void ansi(boolean on) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(on);
    }

    private static void version(String version) {
        connectContext.getSessionVariable().setSparkVersion(version);
    }

    private static List<Expr> outputs(String sql) {
        QueryRelation relation = ((QueryStatement) analyzeSuccess(sql)).getQueryRelation();
        return ((SelectRelation) relation).getOutputExpression();
    }

    private static String output(String sql, int index) {
        return ExprToSql.toSql(outputs(sql).get(index));
    }

    private static String output(String sql) {
        return output(sql, 0);
    }

    private static void assertContains(String text, String part) {
        Assertions.assertTrue(text.contains(part), text);
    }

    @Test
    public void specialDateTimeValues() {
        assertContains(output("select date 'epoch'"), "1970-01-01");
        assertContains(output("select date ' Epoch UTC '"), "1970-01-01");
        assertContains(output("select timestamp_ntz 'EPOCH'"), "1970-01-01 00:00:00");
        analyzeSuccess("select date 'today', date 'yesterday', date 'tomorrow EST', timestamp 'now', "
                + "timestamp 'today', timestamp 'tomorrow Zulu', timestamp_ltz 'yesterday +08:00'");
        Assertions.assertNotEquals(output("select date 'yesterday'"), output("select date 'tomorrow'"));
        // now takes no zone, and the zone must be one Spark knows
        analyzeFail("select date 'now EST'", "Invalid date or timestamp literal: now EST");
        analyzeFail("select timestamp 'now EST'", "Invalid date or timestamp literal: now EST");
        analyzeFail("select timestamp 'epoch xyz'", "Invalid date or timestamp literal: epoch xyz");
        analyzeFail("select date 'yesterday1'", "Invalid date or timestamp literal: yesterday1");
    }

    @Test
    public void dateLiteralShapes() {
        assertContains(output("select date '2020'"), "2020-01-01");
        assertContains(output("select date '2020-02'"), "2020-02-01");
        assertContains(output("select date '2020-01-01 garbage'"), "2020-01-01");
        assertContains(output("select date '4714-11-24 BC'"), "4714-11-24");
        assertContains(output("select date ' +2020-1-1T99 '"), "2020-01-01");
        for (String invalid : new String[] {"20200101", "2020-01 x", "2020-02-30", "2020-01-01x", "-0044-03-15",
                "+5874897-12-31"}) {
            analyzeFail("select date '" + invalid + "'", "Invalid date or timestamp literal: " + invalid);
        }
    }

    @Test
    public void likeEscapeInTheMiddle() {
        analyzeFail("select 'maca' like 'm%aca' escape '%'", "[INVALID_FORMAT.ESC_IN_THE_MIDDLE] The format is "
                + "invalid: 'm%aca'. The escape character is not allowed to precede 'a'.");
        analyzeFail("select 'maca' not like 'm%aca' escape '%'", "ESC_IN_THE_MIDDLE");
        analyzeFail("select 'abc' like 'abc%' escape '%'", "[INVALID_FORMAT.ESC_AT_THE_END] The format is invalid: "
                + "'abc%'. The escape character is not allowed to end with.");
        // the default escape character is the backslash
        analyzeFail("select 'ab' like 'a\\\\'", "The format is invalid: 'a\\\\'.");
        analyzeFail("select 'a' like any ('a\\\\b', 'a')", "is not allowed to precede 'b'");
        analyzeFail("select 'MACA' ilike 'm%aca' escape '%'", "ESC_IN_THE_MIDDLE");
        analyzeSuccess("select 'ma%a' like 'm%%a' escape '%', 'a_b' like 'a#_b' escape '#', "
                + "'a#b' like 'a##b' escape '#', ta like 'a\\\\%' from tall");
        version("4.2");
        analyzeFail("select 'maca' like 'm%aca' escape '%'", "precede 'a'. SQLSTATE: 42601");
    }

    @Test
    public void andOfTwoNulls() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            List<Expr> outputs = outputs("select (null and null) is null, null or null, null and true");
            Assertions.assertTrue(outputs.get(1).getType().isBoolean(), outputs.get(1).getType().toSql());
            analyzeFail("select null and 1", "BINARY_OP_DIFF_TYPES");
        }
    }

    @Test
    public void divFunction() {
        assertContains(output("select div(7, 2)"), "spark_int_divide");
        Assertions.assertTrue(outputs("select div(tb, 2) from tall").get(0).getType().isBigint());
        analyzeFail("select div(1, 2, 3)", "The `div` requires 2 parameters but the actual number is 3.");
    }

    @Test
    public void divOfADecimal() {
        for (boolean on : new boolean[] {false, true}) {
            ansi(on);
            String sql = "select div(cast(999999999999999999999 as decimal(38, 0)), 1000000000000000000000), "
                    + "70.0 div 70, tj div 2 from tall";
            List<Expr> outputs = outputs(sql);
            for (Expr output : outputs) {
                Assertions.assertTrue(output.getType().isBigint(), output.getType().toSql());
            }
            // the exact quotient of a - a % b, not the native DOUBLE operator
            assertContains(output(sql, 2), "spark_remainder");
        }
    }

    @Test
    public void lastOfThePeers() {
        String peers = "ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING";
        String last = output("select last(tc) over (partition by ta order by tb) from tall");
        assertContains(last, "PARTITION BY");
        assertContains(last, peers);
        assertContains(output("select last_value(tc) over (order by tb range between 1 preceding and current row) "
                + "from tall"), peers);
        assertContains(output("select first(tc) over (order by tb range between current row and unbounded following) "
                + "from tall"), peers);
        // a ROWS frame, IGNORE NULLS and first over the default frame keep the window
        Assertions.assertFalse(output("select last(tc) over (order by tb rows between unbounded preceding and "
                + "current row) from tall").contains(peers));
        Assertions.assertFalse(output("select last(tc) ignore nulls over (order by tb) from tall").contains(peers));
        Assertions.assertFalse(output("select first(tc) over (order by tb) from tall").contains(peers));
    }

    @Test
    public void doubleParenthesesKeepTheLimit() {
        // the SQL printer writes ORDER BY and LIMIT of a QueryStatement only, so the relations are read
        QueryRelation except = ((QueryStatement) analyzeSuccess(
                "select ta from tall except (((select ta from tall order by ta limit 1)))")).getQueryRelation();
        Assertions.assertTrue(except instanceof SetOperationRelation, except.getClass().getName());
        QueryRelation right = unwrap(((SetOperationRelation) except).getRelations().get(1));
        Assertions.assertTrue(right.hasLimit() && right.hasOrderByClause(), right.getClass().getName());
        Assertions.assertEquals(1, right.getLimit().getLimit());
        Relation from = ((SelectRelation) ((QueryStatement) analyzeSuccess(
                "select * from ((select tc from tall order by tc limit 2)) t")).getQueryRelation()).getRelation();
        QueryRelation derived = unwrap((QueryRelation) from);
        Assertions.assertTrue(derived.hasLimit(), derived.getClass().getName());
        Assertions.assertEquals(2, derived.getLimit().getLimit());
    }

    private static QueryRelation unwrap(QueryRelation relation) {
        QueryRelation inner = relation;
        while (inner instanceof SubqueryRelation subquery && !inner.hasLimit()) {
            inner = subquery.getQueryStatement().getQueryRelation();
        }
        return inner;
    }
}
