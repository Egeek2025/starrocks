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

import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.function.Spark42NewFunctions;
import com.starrocks.connector.parser.spark.function.SparkFunctionAlignment;
import com.starrocks.qe.SessionVariable;
import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InformationFunction;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The version differences of the Spark dialect that phase 1 fixes in the rewritten SQL (spec phase 1, S4: V1, V6,
 * V8 shifts, V9a-V9d) and the snapshot design behind them: what a statement is rewritten to depends on the Spark
 * semantics it was parsed under, never on the session that analyzes it, so a view keeps the version it was created
 * with. The expected values come from handbook research/evidence-p1/expected.md (measured on Spark 3.5.2 and 4.2.0
 * with ansi=false, timeParserPolicy=LEGACY); the backend functions are tested by the backend tests, here only the
 * function names and the constant arguments are pinned. The 4.2 sessions set spark_ansi_enabled=false as the
 * production configuration does (the default of the variable follows the version, and ANSI is phase 2).
 */
public class SparkVersionAlignmentTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreSession() {
        SessionVariable sv = connectContext.getSessionVariable();
        sv.setSparkVersion("3.5");
        sv.setSparkAnsiEnabledRaw("default");
        sv.setSparkTimeParserPolicy("default");
        sv.setSqlDialect("spark");
    }

    private static void useVersion(String version) {
        connectContext.getSessionVariable().setSparkVersion(version);
        // phase 1 aligns ansi=false; the default of the variable would turn ANSI on for 4.2
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw("false");
    }

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    /** The first call of the function in the tree, null if there is none. */
    private static FunctionCallExpr find(Expr expr, String function) {
        if (expr instanceof FunctionCallExpr
                && ((FunctionCallExpr) expr).getFunctionName().equalsIgnoreCase(function)) {
            return (FunctionCallExpr) expr;
        }
        for (Expr child : expr.getChildren()) {
            FunctionCallExpr found = find(child, function);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static boolean flag(FunctionCallExpr call, int index) {
        Expr argument = call.getChild(index);
        Assertions.assertTrue(argument instanceof BoolLiteral,
                "argument " + index + " of " + call.getFunctionName() + " is " + argument.getClass().getSimpleName());
        return ((BoolLiteral) argument).getValue();
    }

    private static CreateViewStmt createView(String name, String select) throws Exception {
        // starRocksAssert.withView parses with the StarRocks grammar only, so the statement is parsed with the
        // session dialect (Spark) and handed to the metastore the way withView does
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    // ------------------------------------------------ V1 timestamp to integer ------------------------------------

    @Test
    public void testTimestampToIntegerCastIsTheBackendFunctionWithTheVersionFlag() {
        String[][] targets = {
                {"tinyint", FunctionSet.SPARK_TIMESTAMP_TO_TINYINT},
                {"smallint", FunctionSet.SPARK_TIMESTAMP_TO_SMALLINT},
                {"int", FunctionSet.SPARK_TIMESTAMP_TO_INT}, {"bigint", FunctionSet.SPARK_TIMESTAMP_TO_BIGINT}};
        Type[] types = {IntegerType.TINYINT, IntegerType.SMALLINT, IntegerType.INT, IntegerType.BIGINT};
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            boolean nullOnOverflow = version.equals("4.2");
            for (int i = 0; i < targets.length; i++) {
                for (String source : new String[] {"th", "timestamp'2300-01-01 00:00:00'",
                        "cast('1900-01-01 00:00:00' as timestamp)"}) {
                    String sql = "select cast(" + source + " as " + targets[i][0] + ") from tall";
                    Expr result = output(sql);
                    FunctionCallExpr call = find(result, targets[i][1]);
                    Assertions.assertNotNull(call, version + ": " + sql + " -> " + AstToStringBuilder.toString(result));
                    Assertions.assertEquals(2, call.getChildren().size(), sql);
                    Assertions.assertEquals(nullOnOverflow, flag(call, 1), version + ": " + sql);
                    Assertions.assertEquals(types[i], result.getType(), sql);
                }
            }
        }
    }

    @Test
    public void testTimestampToIntegerIsNotTheNumberOfTheDigits() throws Exception {
        // the StarRocks cast of a DATETIME to an integer is the number yyyyMMddHHmmss (23000101000000 for bigint),
        // which is wrong in both Spark versions (bigint 10413763200 for timestamp'2300-01-01 00:00:00')
        assertPlanContains("select cast(th as bigint) from tall", "spark_timestamp_to_bigint(");
        assertPlanContains("select cast(th as int) from tall", "spark_timestamp_to_int(");
        assertPlanContains("select cast(timestamp'2300-01-01 00:00:00' as smallint) from tall",
                "spark_timestamp_to_smallint(");
    }

    @Test
    public void testDateToIntegerIsNullInBothVersions() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String source : new String[] {"ti", "date'2026-01-01'"}) {
                for (String target : new String[] {"tinyint", "smallint", "int", "bigint"}) {
                    String sql = "select cast(" + source + " as " + target + ") from tall";
                    Expr result = output(sql);
                    String text = AstToStringBuilder.toString(result);
                    Assertions.assertNull(find(result, FunctionSet.SPARK_TIMESTAMP_TO_INT), version + ": " + text);
                    Assertions.assertNull(find(result, FunctionSet.SPARK_TIMESTAMP_TO_BIGINT), version + ": " + text);
                    Assertions.assertTrue(text.toUpperCase().contains("NULL"), version + ": " + sql + " -> " + text);
                    Assertions.assertFalse(text.contains("20260101"), text);
                }
            }
        }
    }

    @Test
    public void testOtherIntegerCastsAreUnchanged() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            // a numeric source keeps the StarRocks cast, a DECIMAL source keeps the N-S4 function (non ANSI)
            assertPlanNotContains("select cast(td as int) from tall", "spark_timestamp");
            assertPlanContains("select cast(tj as int) from tall", "spark_decimal_to_int(");
            assertPlanContains("select cast(ta as int) from tall", "spark_string_to_int");
        }
        // batch 18 (M5): TRY_CAST(TIMESTAMP AS INT) is the epoch seconds as well, NULL on overflow (spark_timestamp_*)
        useVersion("3.5");
        assertPlanContains("select try_cast(th as int) from tall", "spark_timestamp");
    }

    // ------------------------------------------------ V6 digits of Double.toString -------------------------------

    @Test
    public void testDoubleToStringDigitModeFollowsTheVersion() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            int expected = version.equals("4.2") ? 1 : 0;
            for (String column : new String[] {"tf", "te"}) {
                Expr result = output("select cast(" + column + " as string) from tall");
                FunctionCallExpr call = find(result, column.equals("tf")
                        ? FunctionSet.SPARK_DOUBLE_TO_STRING : FunctionSet.SPARK_FLOAT_TO_STRING);
                Assertions.assertNotNull(call, AstToStringBuilder.toString(result));
                Assertions.assertEquals(expected, ((IntLiteral) call.getChild(1)).getLongValue(), version + column);
            }
            // the implicit string cast of concat takes the same mode
            FunctionCallExpr concat = find(output("select concat('a', tf) from tall"),
                    FunctionSet.SPARK_DOUBLE_TO_STRING);
            Assertions.assertNotNull(concat);
            Assertions.assertEquals(expected, ((IntLiteral) concat.getChild(1)).getLongValue());
        }
    }

    // ------------------------------------------------ V8 shiftleft / shiftright / shiftrightunsigned --------------

    @Test
    public void testShiftFunctionsAreTheSparkBackendFunctionsInBothVersions() {
        String[][] names = { {"shiftleft", FunctionSet.SPARK_SHIFT_LEFT}, {"shiftright", FunctionSet.SPARK_SHIFT_RIGHT},
                {"shiftrightunsigned", FunctionSet.SPARK_SHIFT_RIGHT_UNSIGNED}};
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String[] name : names) {
                // INT value, INT amount: INT
                Expr intShift = output("select " + name[0] + "(5, 1) from tall");
                Assertions.assertNotNull(find(intShift, name[1]), AstToStringBuilder.toString(intShift));
                Assertions.assertEquals(IntegerType.INT, intShift.getType(), name[0]);
                // the narrower integer types are INT in Spark, so the result is INT (typeof(tinyint << 1) = int)
                Assertions.assertEquals(IntegerType.INT,
                        output("select " + name[0] + "(cast(1 as tinyint), 1) from tall").getType(), name[0]);
                Assertions.assertEquals(IntegerType.INT,
                        output("select " + name[0] + "(cast(1 as smallint), 1) from tall").getType(), name[0]);
                Assertions.assertEquals(IntegerType.INT, output("select " + name[0] + "(tb, 1) from tall").getType());
                Assertions.assertEquals(IntegerType.INT, output("select " + name[0] + "(tc, 1) from tall").getType());
                // BIGINT value: BIGINT; the amount of a BIGINT amount is an INT (typeof(5 << cast(1 as bigint)) = int)
                Assertions.assertEquals(IntegerType.BIGINT,
                        output("select " + name[0] + "(1L, 1) from tall").getType());
                Assertions.assertEquals(IntegerType.BIGINT,
                        output("select " + name[0] + "(td, 1) from tall").getType());
                Assertions.assertEquals(IntegerType.INT,
                        output("select " + name[0] + "(5, cast(1 as bigint)) from tall").getType(), name[0]);
                FunctionCallExpr bigAmount = find(output("select " + name[0] + "(td, td) from tall"), name[1]);
                Assertions.assertNotNull(bigAmount);
                Assertions.assertEquals(IntegerType.INT, bigAmount.getChild(1).getType());
            }
        }
    }

    @Test
    public void testShiftNeverRunsTheStarRocksBitShift() throws Exception {
        // bit_shift_right_logical(-8 as tinyint, 1) is 124 in StarRocks, 2147483644 in Spark
        assertPlanNotContains("select shiftrightunsigned(cast(-8 as tinyint), 1) from tall", "bit_shift");
        assertPlanContains("select shiftrightunsigned(cast(-8 as tinyint), 1) from tall",
                "spark_shift_right_unsigned(");
        // the wrong arity is not a shift call at all
        analyzeFail("select shiftleft(1) from tall", "shiftleft");
    }

    // ------------------------------------------------ V9a split ---------------------------------------------------

    @Test
    public void testSplitWithAPositiveLimitCarriesLegacyTruncate() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            boolean legacyTruncate = version.equals("3.5");
            for (String sql : new String[] {"select split(ta, '', 2) from tall", "select split(ta, ',', 3) from tall",
                    "select split(ta, '[,;]', 1) from tall"}) {
                Expr result = output(sql);
                FunctionCallExpr call = find(result, FunctionSet.SPARK_SPLIT);
                Assertions.assertNotNull(call, version + ": " + sql + " -> " + AstToStringBuilder.toString(result));
                Assertions.assertEquals(4, call.getChildren().size(), sql);
                Assertions.assertEquals(legacyTruncate, flag(call, 3), version + ": " + sql);
                Assertions.assertTrue(call.getChild(2) instanceof IntLiteral, sql);
                Assertions.assertTrue(result.getType().isArrayType(), sql);
            }
        }
    }

    @Test
    public void testSplitWithoutALimitKeepsTheCurrentPath() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            // limit <= 0 is no limit in Spark, the two versions agree
            for (String sql : new String[] {"select split(ta, ',') from tall", "select split(ta, ',', 0) from tall",
                    "select split(ta, ',', -1) from tall", "select split(ta, '[,;]') from tall"}) {
                Assertions.assertNull(find(output(sql), FunctionSet.SPARK_SPLIT), version + ": " + sql);
            }
            // the limit has to be a constant
            analyzeFail("select split(ta, ',', tc) from tall", "limit of split must be a constant");
        }
    }

    // ------------------------------------------------ V9b collect_set ---------------------------------------------

    @Test
    public void testCollectSetOfFloatingPointCarriesDedupNan() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            boolean dedupNan = version.equals("4.2");
            for (String column : new String[] {"tf", "te"}) {
                Expr result = output("select collect_set(" + column + ") from tall");
                FunctionCallExpr call = find(result, FunctionSet.SPARK_COLLECT_SET);
                Assertions.assertNotNull(call, AstToStringBuilder.toString(result));
                Assertions.assertEquals(2, call.getChildren().size(), version + column);
                Assertions.assertEquals(dedupNan, flag(call, 1), version + column);
                Assertions.assertTrue(result.getType().isArrayType());
            }
        }
    }

    @Test
    public void testCollectSetOfOtherTypesIsUnchanged() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String column : new String[] {"v1", "tj", "ta", "th"}) {
                String table = column.startsWith("v") ? "t0" : "tall";
                FunctionCallExpr call = find(output("select collect_set(" + column + ") from " + table),
                        FunctionSet.SPARK_COLLECT_SET);
                Assertions.assertNotNull(call, column);
                Assertions.assertEquals(1, call.getChildren().size(), version + column);
            }
            // collect_list has nothing to decide
            FunctionCallExpr list = find(output("select collect_list(tf) from tall"), "spark_collect_list");
            Assertions.assertNotNull(list);
            Assertions.assertEquals(1, list.getChildren().size());
        }
    }

    @Test
    public void testCollectSetOfFloatingPointPlans() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            assertPlanContains("select collect_set(tf) from tall", "spark_collect_set");
            assertPlanContains("select ta, collect_set(tf) from tall group by ta", "spark_collect_set");
            assertPlanContains("select collect_set(tf) filter (where tc > 0) from tall", "spark_collect_set");
        }
    }

    // ------------------------------------------------ V9c session_user ---------------------------------------------

    private static InformationFunction informationFunction(String sql) {
        Expr expr = output(sql);
        Assertions.assertTrue(expr instanceof InformationFunction, sql + " is " + expr.getClass().getName());
        return (InformationFunction) expr;
    }

    @Test
    public void testSessionUserInSpark42IsTheBareUserName() {
        useVersion("4.2");
        for (String sql : new String[] {"select session_user()", "select session_user", "select SESSION_USER",
                "select Session_User()", "select current_user()"}) {
            InformationFunction function = informationFunction(sql);
            Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), function.getFuncType(), sql);
            Assertions.assertEquals("root", function.getStrValue(), sql);
        }
        // the same node as current_user, also inside an expression
        Assertions.assertEquals(informationFunction("select current_user()").getFuncType(),
                informationFunction("select session_user()").getFuncType());
    }

    @Test
    public void testSessionUserInSpark35IsNotAFunctionNorAKeyword() {
        useVersion("3.5");
        analyzeFail("select session_user()", "No matching function");
        // without parentheses it is an ordinary column name in Spark 3.5 (UNRESOLVED_COLUMN), also a quoted one
        analyzeFail("select session_user", "session_user");
        analyzeFail("select session_user from (select 1 a) t", "session_user");
        analyzeFail("select `session_user` from (select 1 a) t", "session_user");
        // and a column of that name is the column
        Assertions.assertTrue(output("select session_user from (select 'col' as session_user) t") instanceof SlotRef);
    }

    @Test
    public void testSessionUserFunctionFormIsAlwaysTheFunctionInSpark42() {
        useVersion("4.2");
        // Spark 4.2.0: select session_user() from (select 'col' as session_user) t is the user, not 'col'
        InformationFunction function =
                informationFunction("select session_user() from (select 'col' as session_user) t");
        Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), function.getFuncType());
        analyzeFail("select session_user(1)", "No matching function");
    }

    // ------------------------------------------------ current_user / user / session_user: column first -----------

    private static List<String> outputNames(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return ((QueryStatement) statement).getQueryRelation().getColumnOutputNames();
    }

    @Test
    public void testUnparenthesizedUserWordsAreAColumnWhenThereIsOne() {
        // measured on Spark 3.5.2 and 4.2.0 (research/evidence-p1/su.sql): the column wins, in both versions
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String word : new String[] {"current_user", "user", "CURRENT_USER", "User"}) {
                String sql = "select " + word + " from (select 'col' as " + word.toLowerCase() + ") t";
                Assertions.assertTrue(output(sql) instanceof SlotRef, version + ": " + sql);
                Assertions.assertEquals(List.of(word), outputNames(sql), version + ": " + sql);
            }
            // a quoted word is the same unresolved attribute
            Assertions.assertTrue(output("select `current_user` from (select 'col' as current_user) t")
                    instanceof SlotRef);
            // two columns of that name in the joined relations: the ambiguity is not hidden by the function
            analyzeFail("select current_user from (select 'c1' as current_user) t "
                    + "join (select 2 b, 'col2' as current_user) u on true", "ambiguous");
            // one of the joined relations has it: that column
            Assertions.assertTrue(output("select current_user from (select 1 a) t "
                    + "join (select 2 b, 'col2' as current_user) u on true") instanceof SlotRef);
            // everywhere an expression can be: WHERE, GROUP BY, the alias form
            SelectRelation where = (SelectRelation) ((QueryStatement) analyzeSuccess(
                    "select a from (select 1 a, 'col' as current_user) t where current_user = 'col'"))
                    .getQueryRelation();
            Assertions.assertTrue(where.getPredicate().getChild(0) instanceof SlotRef,
                    AstToStringBuilder.toString(where.getPredicate()));
            SelectRelation group = (SelectRelation) ((QueryStatement) analyzeSuccess(
                    "select count(*) from (select 1 a, 'col' as current_user) t group by current_user"))
                    .getQueryRelation();
            Assertions.assertTrue(group.getGroupBy().get(0) instanceof SlotRef);
            Assertions.assertTrue(output("select current_user as c from (select 'col' as current_user) t")
                    instanceof SlotRef);
            analyzeSuccess("select a from (select 1 a, 'col' as current_user) t order by current_user");
        }
    }

    @Test
    public void testUnparenthesizedUserWordsAreTheFunctionWhenThereIsNoColumn() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String word : new String[] {"current_user", "user", "`current_user`", "`user`"}) {
                String sql = "select " + word + " from (select 1 a) t";
                InformationFunction function = informationFunction(sql);
                Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), function.getFuncType(), sql);
                Assertions.assertEquals("root", function.getStrValue(), sql);
                // the result of the function is named like the function
                Assertions.assertEquals(List.of("current_user()"), outputNames(sql), sql);
            }
            // no FROM at all
            informationFunction("select current_user");
            informationFunction("select user");
            // a table with other columns
            informationFunction("select user from tall");
            // the parenthesized form is the function even when a column has the name
            InformationFunction call =
                    informationFunction("select current_user() from (select 'col' as current_user) t");
            Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), call.getFuncType());
            informationFunction("select user() from (select 'col' as user) t");
            // only the columns of the query count: the scalar subquery has none, the column of the outer query is
            // not looked at (Spark 3.5.2 and 4.2.0 return the function for this query)
            Expr subquery = output("select (select current_user) from (select 'col' as current_user) t");
            Assertions.assertTrue(subquery instanceof Subquery, subquery.getClass().getSimpleName());
            Expr inner = ((SelectRelation) ((Subquery) subquery).getQueryStatement().getQueryRelation())
                    .getOutputExpression().get(0);
            Assertions.assertTrue(inner instanceof InformationFunction, inner.getClass().getSimpleName());
        }
    }

    @Test
    public void testSessionUserFallsBackLikeCurrentUserInSpark42() {
        useVersion("4.2");
        // measured on Spark 4.2.0: the column wins, the function is the fallback (quoted or not)
        for (String word : new String[] {"session_user", "SESSION_USER"}) {
            String sql = "select " + word + " from (select 'col' as session_user) t";
            Assertions.assertTrue(output(sql) instanceof SlotRef, sql);
            Assertions.assertEquals(List.of(word), outputNames(sql), sql);
        }
        Assertions.assertTrue(output("select `session_user` from (select 'col' as session_user) t")
                instanceof SlotRef);
        Assertions.assertTrue(output("select t.session_user, session_user from (select 'col' as session_user) t")
                instanceof SlotRef);
        for (String word : new String[] {"session_user", "`session_user`"}) {
            String sql = "select " + word + " from (select 1 a) t";
            Assertions.assertEquals(FunctionSet.SPARK_CURRENT_USER.toUpperCase(),
                    informationFunction(sql).getFuncType(), sql);
            Assertions.assertEquals(List.of("current_user()"), outputNames(sql), sql);
        }
        // a qualified name is a column reference only
        analyzeFail("select tall.session_user from tall", "session_user");
    }

    @Test
    public void testUserFallbackKeepsTheUserOfTheViewQuery() throws Exception {
        // the view text stores the information function when there is no column, and the column when there is one
        useVersion("4.2");
        CreateViewStmt noColumn =
                createView("v_spark_p1_user_fn", "select current_user as u, session_user as s from tall");
        Assertions.assertTrue(noColumn.getInlineViewDef().toUpperCase().contains("SPARK_CURRENT_USER()"),
                noColumn.getInlineViewDef());
        CreateViewStmt withColumn = createView("v_spark_p1_user_col",
                "select current_user as u from (select 'col' as current_user) t");
        Assertions.assertFalse(withColumn.getInlineViewDef().toUpperCase().contains("SPARK_CURRENT_USER"),
                withColumn.getInlineViewDef());
    }

    // ------------------------------------------------ shift operands --------------------------------------------

    /** The operand i of the spark_shift call of the first output expression. */
    private static Expr shiftOperand(String sql, String function, int i) {
        FunctionCallExpr call = find(output(sql), function);
        Assertions.assertNotNull(call, sql);
        return call.getChild(i);
    }

    @Test
    public void testShiftOperandsOfOtherNumericTypesAreCastToInt() {
        // measured on Spark 3.5.2 and 4.2.0 (ansi=false): shiftleft(1.5, 1) = 2 and shiftleft(1, 1.5) = 2, int,
        // shiftleft('2', 1) = 4, shiftleft(1, '3') = 8, shiftleft(cast(1 as bigint), 1.5) = 2 (bigint)
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            String shiftLeft = FunctionSet.SPARK_SHIFT_LEFT;
            for (String value : new String[] {"1.5", "cast(1.5 as double)", "cast(1.5 as float)", "'2'", "tj", "tf",
                    "te", "ta", "tb"}) {
                String sql = "select shiftleft(" + value + ", 1) from tall";
                Expr result = output(sql);
                Assertions.assertEquals(IntegerType.INT, result.getType(), version + ": " + sql);
                Assertions.assertEquals(IntegerType.INT, shiftOperand(sql, shiftLeft, 0).getType(), sql);
            }
            for (String amount : new String[] {"1.5", "cast(2.9 as double)", "'3'", "tj", "tf", "ta", "tb", "td"}) {
                String sql = "select shiftleft(1, " + amount + ") from tall";
                Assertions.assertEquals(IntegerType.INT, output(sql).getType(), version + ": " + sql);
                Assertions.assertEquals(IntegerType.INT, shiftOperand(sql, shiftLeft, 1).getType(), sql);
            }
            // a BIGINT value stays BIGINT whatever the amount is
            Expr bigint = output("select shiftleft(cast(1 as bigint), 1.5) from tall");
            Assertions.assertEquals(IntegerType.BIGINT, bigint.getType());
            Assertions.assertEquals(IntegerType.BIGINT, output("select shiftright(td, ta) from tall").getType());
            // NULL operands keep the INT result (shiftleft(cast(null as double), 1) is NULL, int)
            Assertions.assertEquals(IntegerType.INT, output("select shiftleft(null, 1) from tall").getType());
            Assertions.assertEquals(IntegerType.INT, output("select shiftleft(1, null) from tall").getType());
        }
    }

    @Test
    public void testShiftOperandConversionIsTheCastOfTheDialect() throws Exception {
        useVersion("3.5");
        // a string and a DECIMAL operand go through the Spark integer cast, like CAST(x AS INT)
        assertPlanContains("select shiftleft(ta, 1) from tall", "spark_string_to_int(", "spark_shift_left(");
        assertPlanContains("select shiftleft(tj, 1) from tall", "spark_decimal_to_int(", "spark_shift_left(");
        assertPlanContains("select shiftleft(1, ta) from tall", "spark_string_to_int(");
        // the amount of a BIGINT is only its low bits: no cast that could overflow to NULL
        assertPlanContains("select shiftleft(1, td) from tall", "td & 63", "spark_shift_left(");
        assertPlanNotContains("select shiftleft(1, td) from tall", "spark_cast");
        // ANSI mode keeps the strict string parser, as the cast does
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        assertPlanContains("select shiftleft(ta, 1) from tall", "spark_string_to_int_ansi(");
    }

    @Test
    public void testShiftOperandsOfOtherTypesAreAnalysisErrors() {
        // measured: BOOLEAN, DATE, TIMESTAMP, binary and ARRAY operands are DATATYPE_MISMATCH errors in Spark
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            for (String operand : new String[] {"true", "date'2026-01-01'", "timestamp'2026-01-01 00:00:00'", "th",
                    "ti", "cast(ta as binary)", "array(1)"}) {
                analyzeFail("select shiftleft(" + operand + ", 1) from tall", "Parameter 1 of function shiftleft");
                analyzeFail("select shiftright(1, " + operand + ") from tall", "Parameter 2 of function shiftright");
            }
        }
    }

    // ------------------------------------------------ V9d functions of Spark 4.2 only -----------------------------

    @Test
    public void testSpark42FunctionsAreRejectedInSpark42() {
        useVersion("4.2");
        for (String sql : new String[] {"select dayname(th) from tall", "select monthname(th) from tall",
                "select zeroifnull(tc) from tall", "select nullifzero(tc) from tall",
                "select vector_sum(tf) from tall", "select kll_sketch_agg_double(tf) from tall"}) {
            // listagg left this list in batch 31 (P31-73): it is a supported Spark 4.2 function now
            String name = sql.substring("select ".length(), sql.indexOf('('));
            SemanticException e = Assertions.assertThrows(SemanticException.class, () -> parseOne(sql), sql);
            Assertions.assertTrue(e.getMessage().contains("Spark 4.2 function is not supported yet: " + name),
                    e.getMessage());
        }
    }

    @Test
    public void testSpark42FunctionErrorIsNotRescuedByTheStarRocksParser() {
        // a SemanticException is not a dialect error: with the downgrade on, the StarRocks parser must not get the
        // statement (it would run its own dayname)
        useVersion("4.2");
        connectContext.getSessionVariable().setEnableDialectDowngrade(true);
        Assertions.assertThrows(SemanticException.class, () -> parseOne("select dayname(th) from tall"));
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
        try {
            Assertions.assertThrows(SemanticException.class, () -> parseOne("select dayname(th) from tall"));
        } finally {
            connectContext.getSessionVariable().setEnableDialectDowngrade(true);
        }
    }

    @Test
    public void testSpark42FunctionsAreUntouchedInSpark35() {
        useVersion("3.5");
        for (String sql : new String[] {"select dayname(th) from tall", "select zeroifnull(tc) from tall",
                "select vector_sum(tf) from tall"}) {
            try {
                parseOne(sql);
                analyzeSuccess(sql);
            } catch (RuntimeException e) {
                // the name is unresolved or StarRocks resolves it: either way it is not the 4.2 message
                Assertions.assertFalse(e.getMessage().contains("Spark 4.2 function"), e.getMessage());
            }
        }
    }

    @Test
    public void testFunctionsWithARuleKeepTheirRuleInSpark42() {
        useVersion("4.2");
        // try_mod is an alias of mod and current_time has a rejection reason; the 4.2 list does not override them
        parseOne("select try_mod(tc, 3) from tall");
        parseOne("select current_time() from tall");
        analyzeFail("select current_time() from tall", "is not supported in the Spark dialect");
    }

    @Test
    public void testSpark42NewFunctionList() {
        Assertions.assertEquals(Spark42NewFunctions.COUNT, Spark42NewFunctions.names().size());
        Assertions.assertEquals(135, Spark42NewFunctions.names().size(),
                "R2-functions-grammar.md A1: 133 names and 3 table valued functions, minus session_user");
        Assertions.assertFalse(Spark42NewFunctions.isNewFunction("session_user"), "implemented for Spark 4.2");
        Assertions.assertTrue(Spark42NewFunctions.isNewFunction("percentile_cont"));
        Assertions.assertTrue(Spark42NewFunctions.isNewFunction("DAYNAME"));
        Assertions.assertFalse(Spark42NewFunctions.isNewFunction("abs"));
        Assertions.assertFalse(Spark42NewFunctions.isNewFunction(null));
        for (String name : Spark42NewFunctions.names()) {
            Assertions.assertEquals(name.toLowerCase(), name);
            Assertions.assertTrue(name.matches("[a-z0-9_]+|<<|>>|>>>"), name);
        }
        // the names are new: Spark 3.5.2 has none of them, except the operator-like between
        TreeSet<String> shared = new TreeSet<>(SparkFunctionAlignment.sparkFunctionNames());
        shared.retainAll(Spark42NewFunctions.names());
        Assertions.assertEquals(new TreeSet<>(List.of("between")), shared);
    }

    // ------------------------------------------------ the snapshot design ----------------------------------------

    @Test
    public void testCallsCarryTheSnapshotOfTheStatement() {
        for (String version : new String[] {"3.5", "4.2"}) {
            useVersion(version);
            // batch 16: size(array(1)) of a constructor is the literal 1 now (Spark folds it), so a call argument
            StatementBase statement = parseOne("select abs(v1), size(array_distinct(array(1))) from t0");
            SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
            SparkSemantics expected = SparkSemantics.of(connectContext.getSessionVariable());
            for (int i = 0; i < 2; i++) {
                Expr expr = relation.getSelectList().getItems().get(i).getExpr();
                Assertions.assertTrue(expr instanceof FunctionCallExpr, expr.getClass().getSimpleName());
                FunctionCallExpr call = (FunctionCallExpr) expr;
                Assertions.assertTrue(call.isSparkDialect());
                Assertions.assertEquals(expected, call.getSparkSemantics());
                // a copy keeps the snapshot
                Assertions.assertEquals(expected, ((FunctionCallExpr) call.clone()).getSparkSemantics());
            }
        }
        // the parse time scope is closed: nothing leaks to the next parse on the thread
        Assertions.assertEquals(SparkSemantics.defaults(), SparkSemantics.current());
    }

    @Test
    public void testStarRocksDialectCallsCarryNoSnapshot() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            StatementBase statement = parseOne("select abs(v1) from t0");
            SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
            FunctionCallExpr call = (FunctionCallExpr) relation.getSelectList().getItems().get(0).getExpr();
            Assertions.assertFalse(call.isSparkDialect());
            Assertions.assertNull(call.getSparkSemantics());
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @Test
    public void testAnalysisReadsTheSnapshotNotTheSession() {
        // parsed as 3.5, analyzed after the session moved to 4.2: the rewrite is the 3.5 one (and the reverse)
        for (String[] versions : new String[][] { {"3.5", "4.2"}, {"4.2", "3.5"}}) {
            useVersion(versions[0]);
            StatementBase statement = parseOne(
                    "select cast(th as int), split(ta, '', 2), collect_set(tf) from tall group by th, ta");
            useVersion(versions[1]);
            Analyzer.analyze(statement, connectContext);
            SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
            boolean parsedAs42 = versions[0].equals("4.2");
            Assertions.assertEquals(parsedAs42,
                    flag(find(relation.getOutputExpression().get(0), FunctionSet.SPARK_TIMESTAMP_TO_INT), 1),
                    versions[0] + " -> " + versions[1]);
            Assertions.assertEquals(!parsedAs42,
                    flag(find(relation.getOutputExpression().get(1), FunctionSet.SPARK_SPLIT), 3));
            Assertions.assertEquals(parsedAs42,
                    flag(find(relation.getOutputExpression().get(2), FunctionSet.SPARK_COLLECT_SET), 1));
        }
    }

    @Test
    public void testSnapshotDecidesAnsiAndSizeOfNullAtAnalysis() {
        // size(NULL) is -1 only while the legacy flag holds and ANSI is off: the snapshot says which
        useVersion("3.5");
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw("false");
        StatementBase legacy = parseOne("select size(cast(null as array<int>)) from tall");
        connectContext.getSessionVariable().setSparkAnsiEnabledRaw("true");
        Analyzer.analyze(legacy, connectContext);
        Assertions.assertTrue(AstToStringBuilder.toString(((SelectRelation) ((QueryStatement) legacy)
                .getQueryRelation()).getOutputExpression().get(0)).contains("-1"));
    }

    // ------------------------------------------------ views keep the version ---------------------------------------

    private static final Pattern TIMESTAMP_FLAG = Pattern.compile("spark_timestamp_to_int\\([^()]*,\\s*(true|false)\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPLIT_FLAG = Pattern.compile("spark_split\\([^()]*,\\s*(true|false)\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern COLLECT_FLAG = Pattern.compile("spark_collect_set\\([^()]*,\\s*(true|false)\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DIGIT_MODE = Pattern.compile("spark_double_to_string\\([^()]*,\\s*(\\d)\\)",
            Pattern.CASE_INSENSITIVE);

    private static String flagIn(Pattern pattern, String definition) {
        java.util.regex.Matcher matcher = pattern.matcher(definition);
        Assertions.assertTrue(matcher.find(), pattern + " not found in " + definition);
        return matcher.group(1).toLowerCase();
    }

    private void assertViewKeepsTheVersion(String createdIn, String queriedIn, String name) throws Exception {
        useVersion(createdIn);
        boolean created42 = createdIn.equals("4.2");
        CreateViewStmt view = createView(name, "select cast(th as int) as c, split(ta, '', 2) as s, "
                + "cast(tf as string) as d, collect_set(tf) as cs from tall group by th, ta, tf");
        String definition = view.getInlineViewDef();
        Assertions.assertEquals(String.valueOf(created42), flagIn(TIMESTAMP_FLAG, definition), definition);
        Assertions.assertEquals(String.valueOf(!created42), flagIn(SPLIT_FLAG, definition), definition);
        Assertions.assertEquals(created42 ? "1" : "0", flagIn(DIGIT_MODE, definition), definition);
        // the aggregate is in the view only when the group by does not hide it; check it where it is visible
        if (definition.toLowerCase().contains("spark_collect_set(")) {
            Assertions.assertEquals(String.valueOf(created42), flagIn(COLLECT_FLAG, definition), definition);
        }

        // query the view from a session of the other version, once in the default dialect (the view body is
        // StarRocks SQL, parsed without a snapshot) and once in the Spark dialect
        useVersion(queriedIn);
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            assertPlanContains("select c, s, d from " + name, "spark_timestamp_to_int", "spark_split",
                    "spark_double_to_string");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
        assertPlanContains("select c, s, d from " + name, "spark_timestamp_to_int", "spark_split",
                "spark_double_to_string");
    }

    @Test
    public void testViewCreatedIn35KeepsThe35RewriteWhenQueriedIn42() throws Exception {
        assertViewKeepsTheVersion("3.5", "4.2", "v_spark_p1_from35");
    }

    @Test
    public void testViewCreatedIn42KeepsThe42RewriteWhenQueriedIn35() throws Exception {
        assertViewKeepsTheVersion("4.2", "3.5", "v_spark_p1_from42");
    }

    @Test
    public void testAllCastsAreRewrittenOnceInAView() throws Exception {
        // the stored text has to parse again as StarRocks SQL: no marker function may survive
        useVersion("4.2");
        CreateViewStmt view = createView("v_spark_p1_markers",
                "select cast(th as bigint) a, cast(ti as int) b, shiftleft(tc, 1) c, "
                        + "shiftrightunsigned(td, 1) d from tall");
        String definition = view.getInlineViewDef().toLowerCase();
        Assertions.assertFalse(definition.contains("spark_cast_"), definition);
        Assertions.assertFalse(definition.contains("shiftleft"), definition);
        Assertions.assertTrue(definition.contains("spark_shift_left("), definition);
        Assertions.assertTrue(definition.contains("spark_shift_right_unsigned("), definition);
        Assertions.assertTrue(definition.contains("spark_timestamp_to_bigint("), definition);
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            assertPlanContains("select a, b, c, d from v_spark_p1_markers", "spark_shift_left");
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }
}
