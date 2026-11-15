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
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.DateType;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Date and timestamp arithmetic of the Spark dialect: {@code date + 7} is {@code date_add}, {@code date - date} is an
 * interval, and the forms Spark rejects are rejected. StarRocks computed with the number the date converts to
 * ({@code date'2026-11-12' - 7} was 20261105.0). The expected values and error classes were measured on Spark 3.5.2
 * and 4.2.0 with ansi=false (scratchpad {@code s42/pa_dm.sql}, {@code pa_dm2.sql}, {@code pa_dm3.sql}; the matrix is
 * in integration-notes.md of the phase 1 drafts).
 */
public class SparkDateArithmeticTest extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `tdm` (\n  `dt` date NOT NULL,\n  `v` int NULL,\n  `w` bigint NULL,\n"
                + "  `s` varchar(20) NULL,\n  `d` decimal(10,2) NULL,\n  `f` double NULL,\n  `ts` datetime NULL,\n"
                + "  `ti` tinyint NULL,\n  `si` smallint NULL,\n  `dt2` date NULL\n) ENGINE=OLAP\n"
                + "DUPLICATE KEY(`dt`)\nPARTITION BY RANGE(`dt`)\n"
                + "(PARTITION p1 VALUES [(\"2025-01-01\"), (\"2026-01-01\")), "
                + "PARTITION p2 VALUES [(\"2026-01-01\"), (\"2027-01-01\")), "
                + "PARTITION p3 VALUES [(\"2027-01-01\"), (\"2028-01-01\")))\n"
                + "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\nPROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void restoreSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion("3.5");
        sv.setSparkAnsiEnabledRaw("default");
        sv.setSqlDialect("spark");
    }

    private static void useVersion(String version) {
        connectContext.getSessionVariable().setSparkVersion(version);
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw("false");
    }

    private static SelectRelation relation(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return (SelectRelation) ((QueryStatement) statement).getQueryRelation();
    }

    private static Expr output(String sql) {
        return relation(sql).getOutputExpression().get(0);
    }

    private static String text(String sql) {
        return AstToStringBuilder.toString(output(sql));
    }

    private static List<String> names(String sql) {
        return relation(sql).getColumnOutputNames();
    }

    /** The message of the analysis error of the statement. */
    private static String failure(String sql) {
        try {
            analyzeSuccess(sql);
        } catch (RuntimeException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected an analysis error: " + sql);
    }

    private static void assertDateCall(String sql, String function) {
        Expr result = output(sql);
        Assertions.assertTrue(result instanceof CastExpr, sql + " is " + result.getClass().getSimpleName());
        Assertions.assertEquals(DateType.DATE, result.getType(), sql);
        Assertions.assertTrue(result.getChild(0) instanceof FunctionCallExpr, sql);
        FunctionCallExpr call = (FunctionCallExpr) result.getChild(0);
        Assertions.assertEquals(function, call.getFunctionName(), sql);
        Assertions.assertTrue(call.getChild(0).getType().isDate(), "the date is the first argument: " + sql);
    }

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    private static String plan(String sql) throws Exception {
        return getFragmentPlan(sql).replaceAll("tabletList=[0-9,]+", "tabletList=X");
    }

    // ------------------------------------------------ the forms that are a date ---------------------------------

    @Test
    public void testDatePlusAndMinusSmallIntegersIsDateAddAndDateSub() {
        for (String version : VERSIONS) {
            useVersion(version);
            for (String n : new String[] {"7", "-7", "cast(7 as tinyint)", "cast(7 as smallint)", "cast(7 as int)",
                    "ti", "si", "v"}) {
                String sub = "select dt - " + n + " from tdm";
                String add = "select dt + " + n + " from tdm";
                String swapped = "select " + n + " + dt from tdm";
                assertDateCall(sub, "days_sub");
                assertDateCall(add, "days_add");
                assertDateCall(swapped, "days_add");
                // the same analyzed query as the function written out
                Assertions.assertEquals(text("select date_sub(dt, " + n + ") from tdm"), text(sub), version + sub);
                Assertions.assertEquals(text("select date_add(dt, " + n + ") from tdm"), text(add), version + add);
                Assertions.assertEquals(text("select date_add(dt, " + n + ") from tdm"), text(swapped),
                        version + swapped);
            }
            assertDateCall("select date'2026-11-12' - 7", "days_sub");
            assertDateCall("select 7 + date'2026-11-12'", "days_add");
            assertDateCall("select cast('2026-11-12' as date) + 1", "days_add");
            // nested: each operator is decided by its own operand types
            assertDateCall("select dt - 7 - 3 from tdm", "days_sub");
            assertDateCall("select 1 + dt + 2 from tdm", "days_add");
            assertDateCall("select 7 + (dt - 7) from tdm", "days_add");
            // a NULL of a type is an INT, the result is a DATE NULL
            assertDateCall("select dt - cast(null as int) from tdm", "days_sub");
            assertDateCall("select cast(null as date) + 1 from tdm", "days_add");
        }
    }

    @Test
    public void testResultColumnNamesAreThoseOfSpark() {
        for (String version : VERSIONS) {
            useVersion(version);
            Assertions.assertEquals(List.of("date_sub(dt, 7)"), names("select dt - 7 from tdm"));
            Assertions.assertEquals(List.of("date_add(dt, 7)"), names("select dt + 7 from tdm"));
            // the operands are swapped like the function is
            Assertions.assertEquals(List.of("date_add(dt, 7)"), names("select 7 + dt from tdm"));
            Assertions.assertEquals(List.of("date_add(dt, v)", "date_sub(dt, v)"),
                    names("select dt + v, dt - v from tdm"));
            Assertions.assertEquals(List.of("date_sub(DATE '2026-11-12', 7)"), names("select date'2026-11-12' - 7"));
            Assertions.assertEquals(List.of("date_sub(dt, 7)"), names("select (dt - 7) from tdm"));
            // an alias is the name
            Assertions.assertEquals(List.of("x", "y"), names("select dt - 7 as x, 7 + dt y from tdm"));
            // no date: the operator keeps its name
            Assertions.assertEquals(List.of("(v - 7)", "(v + 1)", "(1 + 2)"),
                    names("select v - 7, v + 1, 1 + 2 from tdm"));
            // a nested date operator is named by the function at its top level (Spark names the inner one too)
            Assertions.assertTrue(names("select dt - 7 - 3 from tdm").get(0).startsWith("date_sub("));
        }
    }

    @Test
    public void testNullOperandOfNoTypeDependsOnTheVersion() {
        useVersion("3.5");
        // 3.5: the NULL is an INT
        assertDateCall("select dt - null from tdm", "days_sub");
        assertDateCall("select dt + null from tdm", "days_add");
        assertDateCall("select null + dt from tdm", "days_add");
        useVersion("4.2");
        // 4.2: date + NULL is a TIMESTAMP NULL and date - NULL an interval
        Assertions.assertTrue(output("select dt + null from tdm").getType().isDatetime());
        Assertions.assertTrue(output("select null + dt from tdm").getType().isDatetime());
        Assertions.assertTrue(failure("select dt - null from tdm")
                .contains("Spark interval result is not supported yet"));
        // a typed NULL is an INT in both
        assertDateCall("select dt - cast(null as int) from tdm", "days_sub");
    }

    // ------------------------------------------------ the forms Spark rejects -------------------------------------

    @Test
    public void testDateWithOtherNumbersAndStringsIsTheErrorOfDateAdd() {
        for (String version : VERSIONS) {
            useVersion(version);
            boolean v42 = version.equals("4.2");
            String parameter = v42 ? "The second parameter requires" : "Parameter 2 requires";
            String[][] operands = { {"cast(7 as bigint)", "BIGINT"}, {"cast(7 as decimal(10,0))", "DECIMAL(10,0)"},
                    {"cast(7.5 as decimal(10,1))", "DECIMAL(10,1)"}, {"cast(7 as double)", "DOUBLE"},
                    {"cast(7 as float)", "FLOAT"}, {"'7'", "DOUBLE"}, {"'7.5'", "DOUBLE"}, {"'abc'", "DOUBLE"},
                    {"true", "BOOLEAN"}, {"w", "BIGINT"}, {"d", "DECIMAL(10,2)"}, {"f", "DOUBLE"}, {"s", "DOUBLE"},
                    {"dt2", "DATE"}, {"ts", "TIMESTAMP"}};
            for (String[] operand : operands) {
                for (boolean subtract : new boolean[] {false, true}) {
                    if (subtract && (operand[1].equals("DATE") || operand[1].equals("TIMESTAMP"))) {
                        continue; // an interval, below
                    }
                    String function = subtract ? "date_sub" : "date_add";
                    String sql = "select dt " + (subtract ? "-" : "+") + " " + operand[0] + " from tdm";
                    String message = failure(sql);
                    Assertions.assertTrue(message.contains("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]"),
                            version + ": " + sql + " -> " + message);
                    Assertions.assertTrue(message.contains(function + "("), version + ": " + sql + " -> " + message);
                    Assertions.assertTrue(message.contains(parameter + " the (\"INT\" or \"SMALLINT\" or \"TINYINT\") "
                            + "type"), version + ": " + sql + " -> " + message);
                    Assertions.assertTrue(message.contains("has the type \"" + operand[1] + "\""),
                            version + ": " + sql + " -> " + message);
                }
                if (!operand[1].equals("TIMESTAMP")) {
                    // the number first: the same error of date_add
                    String swapped = failure("select " + operand[0] + " + dt from tdm");
                    Assertions.assertTrue(swapped.contains("date_add("), swapped);
                    Assertions.assertTrue(swapped.contains("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]"), swapped);
                }
            }
        }
    }

    @Test
    public void testNumberMinusDateAndTimestampWithNumbersAreErrors() {
        for (String version : VERSIONS) {
            useVersion(version);
            String first = version.equals("4.2") ? "The first parameter requires" : "Parameter 1 requires";
            String second = version.equals("4.2") ? "The second parameter requires" : "Parameter 2 requires";
            for (String number : new String[] {"7", "cast(7 as bigint)", "cast(7.5 as double)", "v", "w", "f"}) {
                String message = failure("select " + number + " - dt from tdm");
                Assertions.assertTrue(message.contains("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]")
                        && message.contains(first + " the \"DATE\" type"), message);
                String timestamp = failure("select ts - " + number + " from tdm");
                Assertions.assertTrue(timestamp.contains("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]")
                        && timestamp.contains(second + " the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type"),
                        timestamp);
                String reversed = failure("select " + number + " - ts from tdm");
                Assertions.assertTrue(reversed.contains(first + " the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\""),
                        reversed);
                String plus = failure("select ts + " + number + " from tdm");
                Assertions.assertTrue(plus.contains("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]")
                        && plus.contains("incompatible types (\"TIMESTAMP\" and"), plus);
                Assertions.assertTrue(failure("select " + number + " + ts from tdm")
                        .contains("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]"));
            }
            String sum = failure("select ts + ts from tdm");
            Assertions.assertTrue(sum.contains("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]"), sum);
        }
    }

    @Test
    public void testMultiplicativeOperatorsOnDatesAreErrors() {
        for (String version : VERSIONS) {
            useVersion(version);
            for (String op : new String[] {"*", "/", "%", "div"}) {
                for (String date : new String[] {"dt", "ts", "date'2026-11-12'"}) {
                    String message = failure("select " + date + " " + op + " 2 from tdm");
                    Assertions.assertTrue(message.contains("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]"),
                            op + " " + date + " -> " + message);
                    Assertions.assertTrue(failure("select 2 " + op + " " + date + " from tdm")
                            .contains("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]"));
                }
            }
            Assertions.assertTrue(failure("select dt * dt2 from tdm")
                    .contains("[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE]"));
            Assertions.assertTrue(failure("select dt / ts from tdm")
                    .contains("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]"));
            // the negation is 0 - x in Spark's AST for a date and an error as well; measured on Spark 3.5.2 and
            // 4.2.0 (ansi=false): [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "(- DATE '2026-01-01')"
            // ... Parameter 1 / The first parameter requires the ("NUMERIC" or "INTERVAL DAY TO SECOND" or
            // "INTERVAL YEAR TO MONTH" or "INTERVAL") type
            Assertions.assertTrue(failure("select -dt from tdm").contains(
                    "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]"));
            Assertions.assertTrue(failure("select -ts from tdm").contains(
                    "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE]"));
        }
    }

    // ------------------------------------------------ intervals -------------------------------------------------

    @Test
    public void testIntervalResultsAreRejectedByName() {
        for (String version : VERSIONS) {
            useVersion(version);
            for (String sql : new String[] {"select dt - dt2 from tdm", "select date'2026-11-12' - date'2026-11-01'",
                    "select dt - ts from tdm", "select ts - dt from tdm", "select ts - ts from tdm",
                    "select timestamp'2026-11-12 10:20:30.5' - timestamp'2026-11-12 10:20:30.5'",
                    "select null - dt from tdm", "select null - ts from tdm", "select ts - null from tdm",
                    "select '7' - dt from tdm", "select s - dt from tdm", "select (dt - dt2) from tdm"}) {
                String message = failure(sql);
                Assertions.assertTrue(message.contains("Spark interval result is not supported yet: "),
                        version + ": " + sql + " -> " + message);
            }
            // the expression is in the message
            Assertions.assertTrue(failure("select dt - dt2 from tdm").contains("dt2"));
        }
    }

    @Test
    public void testTimestampPlusNullIsAnErrorInSpark35AndANullInSpark42() {
        useVersion("3.5");
        Assertions.assertTrue(failure("select ts + null from tdm")
                .contains("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]"));
        Assertions.assertTrue(failure("select null + ts from tdm")
                .contains("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES]"));
        useVersion("4.2");
        Assertions.assertTrue(output("select ts + null from tdm").getType().isDatetime());
        Assertions.assertTrue(output("select null + ts from tdm").getType().isDatetime());
    }

    // ------------------------------------------------ nothing else changes ---------------------------------------

    @Test
    public void testOtherArithmeticKeepsTheSparkRewrite() {
        for (String version : VERSIONS) {
            useVersion(version);
            // batch 3 (T3): the integral arithmetic runs on the Spark backend functions (the native operator
            // widens INT + INT to BIGINT and does not wrap), so it is a function call, not an ArithmeticExpr
            for (String sql : new String[] {"select v + 1 from tdm", "select v - w from tdm", "select v / 2 from tdm",
                    "select v % 2 from tdm", "select -v from tdm", "select w - v * 2 from tdm"}) {
                Expr result = output(sql);
                Assertions.assertTrue(result instanceof FunctionCallExpr,
                        sql + " is " + result.getClass().getSimpleName());
            }
            // batch 3 (T3): two integer constants fold to the constant Spark itself computes: 1 + 2 is the INT 3
            // (fresh Spark 3.5.2 and 4.2.0 probe: value 3, typeof int)
            Expr folded = output("select 1 + 2 from tdm");
            Assertions.assertTrue(folded instanceof IntLiteral, "is " + folded.getClass().getSimpleName());
            Assertions.assertEquals(3L, ((IntLiteral) folded).getLongValue());
            // the type itself is Spark's INT; StarRocks renders that type as "int(11)" in toSql(), so compare the
            // type and not the rendering
            Assertions.assertEquals(IntegerType.INT, folded.getType());
            // a DECIMAL next to a floating point operand, and a string arithmetic, keep the native operator: the
            // Spark promotion only writes the converted operands (a string operand becomes spark_string_to_double)
            for (String sql : new String[] {"select d * f from tdm", "select s + 1 from tdm",
                    "select '1' + 1 from tdm"}) {
                Expr result = output(sql);
                Assertions.assertTrue(result instanceof ArithmeticExpr,
                        sql + " is " + result.getClass().getSimpleName());
            }
            // functions of dates are not arithmetic
            analyzeSuccess("select datediff(dt, dt2) + 1, year(dt) - 1, unix_timestamp(ts) - 1 from tdm");
            analyzeSuccess("select dt from tdm where v - 1 > 0");
        }
    }

    // ------------------------------------------------ plans and views -------------------------------------------

    @Test
    public void testPartitionsAreStillPrunedForDateArithmetic() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            String bare = plan("select v from tdm where dt = current_date - 7");
            Assertions.assertEquals(plan("select v from tdm where dt = date_sub(current_date, 7)"), bare, version);
            Assertions.assertEquals(plan("select v from tdm where dt = date_sub(current_date(), 7)"), bare, version);
            Assertions.assertTrue(bare.contains("partitions=1/3"), bare);
            Assertions.assertTrue(bare.matches("(?s).*PREDICATES: 1: dt = '\\d{4}-\\d\\d-\\d\\d'.*"), bare);
            Assertions.assertEquals(plan("select v from tdm where dt >= date_sub(current_date, 30)"),
                    plan("select v from tdm where dt >= current_date - 30"), version);
            Assertions.assertEquals(plan("select v from tdm where dt <= date_add(current_date, 1)"),
                    plan("select v from tdm where dt <= 1 + current_date"), version);
            Assertions.assertEquals(
                    plan("select v from tdm where dt between date_sub(current_date, 3) and current_date"),
                    plan("select v from tdm where dt between current_date - 3 and current_date"), version);
            Assertions.assertEquals(plan("select date_sub(dt, 7), date_add(dt, 1) from tdm"),
                    plan("select dt - 7, dt + 1 from tdm"), version);
        }
    }

    @Test
    public void testViewDefinitionHoldsTheRewrittenFunctions() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            String suffix = version.replace(".", "");
            CreateViewStmt arithmetic = createView("v_dm_op" + suffix,
                    "select dt - 7 as a, 7 + dt as b, dt + v as c, v - 1 as d from tdm");
            CreateViewStmt functions = createView("v_dm_fn" + suffix,
                    "select date_sub(dt, 7) as a, date_add(dt, 7) as b, date_add(dt, v) as c, v - 1 as d from tdm");
            Assertions.assertEquals(functions.getInlineViewDef(), arithmetic.getInlineViewDef());
            String definition = arithmetic.getInlineViewDef().toLowerCase();
            Assertions.assertTrue(definition.contains("days_sub(") && definition.contains("days_add("), definition);
            connectContext.getSessionVariable().setSqlDialect("StarRocks");
            try {
                Assertions.assertEquals(plan("select a, b, c, d from v_dm_fn" + suffix),
                        plan("select a, b, c, d from v_dm_op" + suffix));
            } finally {
                connectContext.getSessionVariable().setSqlDialect("spark");
            }
        }
    }

    @Test
    public void testViewKeepsTheVersionOfItsCreation() throws Exception {
        // the rewritten text has no version left in it: the 3.5 view of date + NULL has a DATE, the 4.2 one a TIMESTAMP
        useVersion("3.5");
        CreateViewStmt v35 = createView("v_dm_null35", "select dt + null as a from tdm");
        useVersion("4.2");
        CreateViewStmt v42 = createView("v_dm_null42", "select dt + null as a from tdm");
        Assertions.assertTrue(v35.getInlineViewDef().toLowerCase().contains("days_add("), v35.getInlineViewDef());
        Assertions.assertFalse(v42.getInlineViewDef().toLowerCase().contains("days_add("), v42.getInlineViewDef());
    }
}
