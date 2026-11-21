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
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.GroupByClause;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.GroupingFunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;
import com.starrocks.type.IntegerType;
import org.antlr.v4.runtime.tree.ParseTree;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Phase 1 of the Spark 4.2 alignment, parser side (FE-B): the syntax and plan-shape differences between
 * {@code spark_version} 3.5 and 4.2 that are decided while the statement is parsed. The expected texts are the
 * Spark 3.5.2 / 4.2.0 originals recorded in {@code research/evidence-p1/expected.md}. No cluster is needed; every
 * test parses with {@link SparkDialect#parse} directly, with {@code enable_dialect_downgrade} on and off.
 */
public class SparkVersion42ParserTest {
    private static final String V35 = "3.5";
    private static final String V42 = "4.2";

    private static final String BANG_EQUALS_NOT = "[SYNTAX_DISCONTINUED.BANG_EQUALS_NOT] Support of the clause or "
            + "keyword: ! has been discontinued in this context. The '!' keyword is only supported as an alias for "
            + "the prefix operator 'NOT'. Use the 'NOT' keyword instead for infix clauses such as `NOT LIKE`, "
            + "`NOT IN`, `NOT BETWEEN`, etc. To re-enable the '!' keyword, set \"spark.sql.legacy.bangEqualsNot\" "
            + "to \"true\". SQLSTATE: 42601";

    // ------------------------------------------------ helpers ---------------------------------------------------

    private static SessionVariable session(String version, boolean downgrade) {
        SessionVariable sv = new SessionVariable();
        sv.setSqlDialect("spark");
        sv.setSparkVersion(version);
        // phase 1 aligns ansi=false (the production configuration); the default of the variable would turn ANSI on
        // for 4.2 and make the constant fold of 'a'::int an error
        sv.setSparkAnsiEnabled(false);
        sv.setEnableDialectDowngrade(downgrade);
        return sv;
    }

    private static StatementBase parse(String sql, String version, boolean downgrade) {
        return SparkDialect.INSTANCE.parse(sql, session(version, downgrade)).get(0);
    }

    private static SelectRelation select(String sql, String version) {
        StatementBase stmt = parse(sql, version, false);
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
        return (SelectRelation) ((QueryStatement) stmt).getQueryRelation();
    }

    private static Expr item(String sql, String version, int index) {
        return select(sql, version).getSelectList().getItems().get(index).getExpr();
    }

    private static String itemSql(String sql, String version) {
        return ExprToSql.toSql(item(sql, version, 0));
    }

    private static String literalValue(String sql, String version) {
        Expr expr = item(sql, version, 0);
        Assertions.assertTrue(expr instanceof com.starrocks.sql.ast.expression.StringLiteral,
                "expected a string literal, got " + expr.getClass().getName());
        return ((com.starrocks.sql.ast.expression.StringLiteral) expr).getValue();
    }

    /** The BIGINT constant 0 that stands for the grouping_id of no column (a CAST, see the expression builder). */
    private static boolean isBigintZero(Expr expr) {
        return expr instanceof CastExpr && expr.getChild(0) instanceof IntLiteral
                && ((IntLiteral) expr.getChild(0)).getLongValue() == 0
                && IntegerType.BIGINT.equals(((CastExpr) expr).getTargetTypeDef().getType());
    }

    /** The statement is rejected with a {@link SemanticException} that is not turned into a StarRocks fallback. */
    private static void assertRejected(String sql, String version, String expected) {
        for (boolean downgrade : new boolean[] {true, false}) {
            RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                    () -> parse(sql, version, downgrade), sql + " downgrade=" + downgrade);
            Assertions.assertTrue(e instanceof SemanticException,
                    sql + " downgrade=" + downgrade + " threw " + e.getClass() + ": " + e.getMessage());
            Assertions.assertTrue(e.getMessage().contains(expected),
                    sql + " downgrade=" + downgrade + " message: " + e.getMessage());
            Assertions.assertFalse(e.getMessage().contains("StarRocks parser also can not parse"), e.getMessage());
        }
    }

    private static void assertAccepted(String sql, String version) {
        for (boolean downgrade : new boolean[] {true, false}) {
            StatementBase stmt = parse(sql, version, downgrade);
            Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql + " v" + version);
        }
    }

    // ---------------------------------------------- V3: '!' infix ------------------------------------------------

    private static final String[] BANG_INFIX = {
            "select 1 where 2 ! in (1)",
            "select 1 where 2 ! in (select 1)",
            "select 1 where 2 ! between 3 and 4",
            "select 1 where 'a' ! like 'b'",
            "select 1 where 'a' ! ilike 'b'",
            "select 1 where 'a' ! like any ('b', 'c')",
            "select 1 where 'a' ! rlike 'b'",
            "select 1 where 1 is ! null",
            "select 1 where 1 is ! true",
            "select 1 where 1 is ! false",
            "select 1 where 1 is ! unknown",
            "select 1 where 1 is ! distinct from 2",
            "select 2 ! in (1)",
    };

    @Test
    public void testBangInfixIsDiscontinuedInV42() {
        for (String sql : BANG_INFIX) {
            assertRejected(sql, V42, BANG_EQUALS_NOT);
        }
    }

    @Test
    public void testBangInfixStaysNotInV35() {
        for (String sql : BANG_INFIX) {
            assertAccepted(sql, V35);
        }
        InPredicate in = (InPredicate) select("select 1 where 2 ! in (1)", V35).getWhereClause();
        Assertions.assertTrue(in.isNotIn());
    }

    @Test
    public void testBangPrefixAndNotKeywordWorkInBothVersions() {
        for (String version : new String[] {V35, V42}) {
            assertAccepted("select !true, ! (1 = 2), !!true", version);
            Assertions.assertEquals(3, select("select !true, ! (1 = 2), !!true", version)
                    .getSelectList().getItems().size());
            assertAccepted("select 1 where 2 not in (1) and 'a' not like 'b' and 1 is not null "
                    + "and 2 not between 3 and 4 and 'a' not rlike 'b' and 1 is not distinct from 2", version);
        }
        // != is a comparison, not the infix '!'
        assertAccepted("select 1 where 2 != 3", V42);
    }

    // ------------------------------------------- V8: '::' and shifts ---------------------------------------------

    @Test
    public void testNewOperatorsAreSyntaxErrorsInV35() {
        // the text Spark 3.5.2 reports; the token is the first character of the operator
        String[][] cases = {
                {"select 5 << 1", "[PARSE_SYNTAX_ERROR] Syntax error at or near '<'."},
                {"select 5 >> 1", "[PARSE_SYNTAX_ERROR] Syntax error at or near '>'."},
                {"select 5 >>> 1", "[PARSE_SYNTAX_ERROR] Syntax error at or near '>'."},
                {"select 1::string", "[PARSE_SYNTAX_ERROR] Syntax error at or near ':'."},
                {"select v1::int from t0", "[PARSE_SYNTAX_ERROR] Syntax error at or near ':'."},
        };
        for (String[] c : cases) {
            assertRejected(c[0], V35, c[1]);
        }
    }

    @Test
    public void testEmptyInPredicateUsesTheVersionErrorClass() {
        // Spark 4.2.0 names the empty IN predicate, INVALID_SQL_SYNTAX.EMPTY_IN_PREDICATE, with ansi=false and
        // ansi=true (tools/spark-compat/diff/results/spark_4.2_LEGACY.jsonl lines 175-176 and
        // spark_4.2_CORRECTED.jsonl lines 175-176); 3.5.2 reports the generic PARSE_SYNTAX_ERROR
        // (spark_LEGACY.jsonl lines 175-176). The detail after the class stays the parser's own text.
        for (String sql : new String[] {"select null in ()", "select 1 in ()"}) {
            assertSyntaxErrorClass(sql, V35, "[PARSE_SYNTAX_ERROR]");
            assertSyntaxErrorClass(sql, V42, "[INVALID_SQL_SYNTAX]");
        }
    }

    /**
     * Review round 1 (R14): the 4.2 class of an empty IN predicate belongs to that error. A statement whose first
     * syntax error is somewhere else keeps the generic class, as Spark 4.2.0 does (measured:
     * {@code select ,1 from range(1) where 1 in ()} is [PARSE_SYNTAX_ERROR] Syntax error at or near ','). Before
     * the fix any statement that contained {@code in ()} reported INVALID_SQL_SYNTAX on 4.2.
     */
    @Test
    public void testEmptyInPredicateClassIsOnlyForTheEmptyListItself() {
        for (String sql : new String[] {"select ,1 from t0 where 1 in ()", "select 1 +* 2, 1 in ()"}) {
            assertSyntaxErrorClass(sql, V35, "[PARSE_SYNTAX_ERROR]");
            assertSyntaxErrorClass(sql, V42, "[PARSE_SYNTAX_ERROR]");
        }
    }

    /** The dialect's own error carries the class; the downgrade appends the StarRocks parser failure. */
    private static void assertSyntaxErrorClass(String sql, String version, String errorClass) {
        for (boolean downgrade : new boolean[] {false, true}) {
            RuntimeException e = Assertions.assertThrows(RuntimeException.class,
                    () -> parse(sql, version, downgrade), sql + " v" + version + " downgrade=" + downgrade);
            Assertions.assertTrue(e.getMessage().contains(errorClass),
                    sql + " v" + version + " downgrade=" + downgrade + ": " + e.getMessage());
            if (!downgrade) {
                // the raw dialect error is the only text here, so the other version's class must not appear
                String otherClass = "[PARSE_SYNTAX_ERROR]".equals(errorClass)
                        ? "[INVALID_SQL_SYNTAX]" : "[PARSE_SYNTAX_ERROR]";
                Assertions.assertFalse(e.getMessage().contains(otherClass),
                        sql + " v" + version + ": " + e.getMessage());
            }
        }
    }

    @Test
    public void testShiftOperatorsBuildTheFunctionForm() {
        // the operators are the function calls shiftleft / shiftright / shiftrightunsigned, whatever the
        // function translator makes of them
        String[][] pairs = {
                {"select 5 << 1", "select shiftleft(5, 1)"},
                {"select -8 >> 1", "select shiftright(-8, 1)"},
                {"select -8 >>> 1", "select shiftrightunsigned(-8, 1)"},
                {"select 1 << 33", "select shiftleft(1, 33)"},
                {"select cast(1 as tinyint) << 1", "select shiftleft(cast(1 as tinyint), 1)"},
                {"select 1L << 63", "select shiftleft(1L, 63)"},
                {"select v1 << v2 from t0", "select shiftleft(v1, v2) from t0"},
                // precedence: between + - and &
                {"select 1 + 2 << 1", "select shiftleft(1 + 2, 1)"},
                {"select 1 << 2 + 1", "select shiftleft(1, 2 + 1)"},
                {"select 6 & 3 << 1", "select 6 & shiftleft(3, 1)"},
                {"select 1 << 2 << 3", "select shiftleft(shiftleft(1, 2), 3)"},
                {"select 1 << 2 > 3", "select shiftleft(1, 2) > 3"},
        };
        for (String[] p : pairs) {
            Assertions.assertEquals(itemSql(p[1], V42), itemSql(p[0], V42), p[0]);
            assertAccepted(p[0], V42);
        }
    }

    @Test
    public void testShiftRightDoesNotClashWithNestedTypes() {
        // '>>' closes two type argument lists inside a complex type, so it must not become a shift operator
        assertAccepted("select cast(null as array<array<int>>)", V42);
        assertAccepted("select cast(null as map<string, array<int>>), 8 >> 1", V42);
        assertAccepted("select cast(null as struct<a:int,b:map<int,array<int>>>), 8 >>> 1", V42);
        assertAccepted("select cast(null as array<array<array<int>>>), 8 >> 1", V42);
        assertAccepted("select cast(null as array<array<int>>)", V35);
    }

    @Test
    public void testDoubleColonIsCast() {
        String[][] pairs = {
                {"select 1::string", "select cast(1 as string)"},
                {"select '1'::int", "select cast('1' as int)"},
                {"select 'a'::int", "select cast('a' as int)"},
                {"select 1.5::int", "select cast(1.5 as int)"},
                {"select '2026-01-01'::date", "select cast('2026-01-01' as date)"},
                {"select v1::string from t0", "select cast(v1 as string) from t0"},
                {"select v1::int from t0", "select cast(v1 as int) from t0"},
                {"select v1::int::string from t0", "select cast(cast(v1 as int) as string) from t0"},
                {"select (v1 + 1)::bigint from t0", "select cast((v1 + 1) as bigint) from t0"},
                // binds tighter than the arithmetic around it
                {"select 1 + 2::string", "select 1 + cast(2 as string)"},
                {"select -v1::int from t0", "select -cast(v1 as int) from t0"},
                // a negative literal is one literal
                {"select -1::int", "select cast(-1 as int)"},
        };
        for (String[] p : pairs) {
            Assertions.assertEquals(itemSql(p[1], V42), itemSql(p[0], V42), p[0]);
            assertAccepted(p[0], V42);
        }
        // '::' is CAST, never TRY_CAST: both go through the same marker, a TRY_CAST of the same operands would not
        Assertions.assertNotEquals(itemSql("select try_cast(v1 as int) from t0", V42),
                itemSql("select v1::int from t0", V42));
    }

    @Test
    public void testOutputNamesOfNewOperators() {
        // the column names of Spark 4.2.0 (pretty SQL of the analyzed expressions)
        String[][] names = {
                {"select 5 << 1", "(5 << 1)"},
                {"select 5 >> 1", "(5 >> 1)"},
                {"select 5 >>> 1", "(5 >>> 1)"},
                {"select 1 + 2 << 1", "((1 + 2) << 1)"},
                {"select a << 2 from t", "(a << 2)"},
                {"select 1::string", "CAST(1 AS STRING)"},
                {"select '1'::int", "CAST(1 AS INT)"},
                {"select (a + 1)::bigint from t", "CAST((a + 1) AS BIGINT)"},
                // a cast of a column is named like the column, as for CAST
                {"select a::string from t", "a"},
                {"select a::int::string from t", "CAST(CAST(a AS INT) AS STRING)"},
        };
        for (String[] c : names) {
            SparkSqlBaseParser.SingleStatementContext tree =
                    new SparkParser(SparkParseOptions.defaults()).parseStatements(c[0]).get(0);
            SparkSqlBaseParser.NamedExpressionContext item = firstNamedExpression(tree);
            Assertions.assertEquals(c[1], SparkOutputNaming.getOutputName(item.expression()), c[0]);
        }
    }

    private static SparkSqlBaseParser.NamedExpressionContext firstNamedExpression(ParseTree tree) {
        if (tree instanceof SparkSqlBaseParser.NamedExpressionContext) {
            return (SparkSqlBaseParser.NamedExpressionContext) tree;
        }
        for (int i = 0; i < tree.getChildCount(); i++) {
            SparkSqlBaseParser.NamedExpressionContext found = firstNamedExpression(tree.getChild(i));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    // ----------------------------- V8: the 4.2 syntax that is recognized and refused --------------------------------

    private static final String[][] UNSUPPORTED_42 = {
            {"select 1 |> select 2", "|>"},
            {"from (select 1 a) t |> select a", "|>"},
            {"select a from (select 1 a) t qualify row_number() over (order by a) = 1", "QUALIFY"},
            {"select a from (select 1 a) t where a > 0 qualify a = 1", "QUALIFY"},
            {"select * except (a) from (select 1 a, 2 b)", "SELECT * EXCEPT"},
            {"select t.* except (a) from (select 1 a, 2 b) t", "SELECT * EXCEPT"},
            {"select $$abc$$", "$$"},
            {"begin select 1; end", "BEGIN"},
            {"declare x int default 1", "DECLARE"},
            {"call proc1(1)", "CALL"},
            {"execute immediate 'select 1'", "EXECUTE IMMEDIATE"},
            {"select 'a' collate utf8_binary", "COLLATE"},
            // CURRENT_TIME is column first in Spark 4.2 and rejected by the analyzer when there is no column, see
            // SparkCurrentLikeTest
            {"select current_path", "CURRENT_PATH"},
            {"select cast(1 as variant)", "VARIANT"},
            {"select v1:a from t0", "col:path"},
    };

    @Test
    public void testUnsupportedSyntaxOfV42IsNamedAndNotDowngraded() {
        for (String[] c : UNSUPPORTED_42) {
            assertRejected(c[0], V42, "Spark 4.2 syntax is not supported yet: " + c[1]);
        }
    }

    @Test
    public void testUnsupportedSyntaxOfV42KeepsItsOldBehaviorInV35() {
        for (String[] c : UNSUPPORTED_42) {
            if (c[1].equals("CURRENT_PATH")) {
                // plain column references for Spark 3.5, resolved (and rejected) by the analyzer
                continue;
            }
            for (boolean downgrade : new boolean[] {true, false}) {
                try {
                    parse(c[0], V35, downgrade);
                } catch (SemanticException e) {
                    Assertions.fail("3.5 must not report a 4.2 message: " + c[0] + " -> " + e.getMessage());
                } catch (ParsingException | StarRocksPlannerException e) {
                    Assertions.assertFalse(e.getMessage().contains("Spark 4.2"), e.getMessage());
                }
            }
        }
    }

    @Test
    public void testStatementsOfStarRocksStillFallBackInV42() {
        // the recognition runs only for what the Spark parser could not parse, and only names Spark 4.2 syntax
        // (batch 11: a temporary table is translated by the Spark dialect now, SparkTemporaryTableTest)
        StatementBase setGlobal = parse("set global query_timeout = 100", V42, true);
        Assertions.assertEquals(ParsedDialect.STARROCKS, setGlobal.getParsedDialect());
        // BEGIN [WORK] is the StarRocks transaction statement, not a Spark 4.2 compound statement
        Assertions.assertEquals(ParsedDialect.STARROCKS, parse("begin", V42, true).getParsedDialect());
        Assertions.assertEquals(ParsedDialect.STARROCKS, parse("begin work", V42, true).getParsedDialect());
        // a column named like a soft keyword is no QUALIFY
        assertAccepted("select 1 qualify", V42);
        assertAccepted("select 'qualify' from (select 1 a) t", V42);
        assertAccepted("select a as qualify from (select 1 a) t", V42);
    }

    // ------------------------------------------ V2: empty grouping set --------------------------------------------

    private static void assertGlobalAggregate(String sql) {
        SelectRelation relation = select(sql, V42);
        Assertions.assertNull(relation.getGroupByClause(), sql);
        // 3.5 keeps the grouping sets
        GroupByClause kept = select(sql, V35).getGroupByClause();
        Assertions.assertNotNull(kept, sql);
        Assertions.assertEquals(GroupByClause.GroupingType.GROUPING_SETS, kept.getGroupingType());
        Assertions.assertEquals(1, kept.getGroupingSetList().size());
        Assertions.assertTrue(kept.getGroupingSetList().get(0).isEmpty());
    }

    @Test
    public void testSingleEmptyGroupingSetIsAGlobalAggregateInV42() {
        assertGlobalAggregate("select count(*) from t0 where 1 = 0 group by grouping sets (())");
        assertGlobalAggregate("select count(*), sum(v1), max(v1), collect_list(v1) from t0 group by grouping sets (())");
        assertGlobalAggregate("select count(*), grouping_id() from t0 where 1 = 0 group by grouping sets (())");
    }

    @Test
    public void testGroupingIdIsZeroInTheGlobalAggregate() {
        String sql = "select count(*), grouping_id() from t0 where 1 = 0 group by grouping sets (())";
        Assertions.assertTrue(isBigintZero(item(sql, V42, 1)), item(sql, V42, 1).getClass().toString());
        // 3.5 keeps the grouping set, and the grouping_id of no column is 0 as well
        Assertions.assertTrue(isBigintZero(item(sql, V35, 1)));

        // HAVING and ORDER BY see the same constant
        String clauses = "select count(*) c from t0 group by grouping sets (()) "
                + "having grouping_id() = 0 order by grouping_id()";
        SelectRelation relation = select(clauses, V42);
        Assertions.assertNull(relation.getGroupByClause());
        Assertions.assertTrue(isBigintZero(relation.getHavingClause().getChild(0)));
        Assertions.assertTrue(isBigintZero(relation.getOrderBy().get(0).getExpr()));
        SelectRelation kept = select(clauses, V35);
        Assertions.assertNotNull(kept.getGroupByClause());
        Assertions.assertTrue(isBigintZero(kept.getHavingClause().getChild(0)));
        Assertions.assertTrue(isBigintZero(kept.getOrderBy().get(0).getExpr()));
    }

    @Test
    public void testGroupingIdOfNoColumnIsZeroInOtherGroupingSets() {
        for (String version : new String[] {V35, V42}) {
            // two sets: not the global aggregate of 4.2, but still no GROUP BY column
            Assertions.assertTrue(isBigintZero(item("select grouping_id() from t0 group by grouping sets ((), ())",
                    version, 0)), version);
            Assertions.assertNotNull(select("select grouping_id() from t0 group by grouping sets ((), ())", version)
                    .getGroupByClause());
        }
    }

    @Test
    public void testGroupingWithColumnsIsAnErrorInTheGlobalAggregate() {
        assertRejected("select grouping(v1) from t0 group by grouping sets (())", V42,
                "[GROUPING_COLUMN_MISMATCH] Column of grouping (v1) can't be found in grouping columns");
        assertRejected("select grouping_id(v1) from t0 group by grouping sets (())", V42,
                "[GROUPING_ID_COLUMN_MISMATCH] Columns of grouping_id (v1) does not match grouping columns ()");
    }

    @Test
    public void testOtherGroupingSetsAreNotRewritten() {
        String[] sqls = {
                // two sets, even if both are empty
                "select count(*) from t0 group by grouping sets ((), ())",
                "select v1, count(*) from t0 group by grouping sets ((v1), ())",
                "select v1, count(*) from t0 group by rollup(v1)",
                "select v1, count(*) from t0 group by cube(v1)",
                "select v1, count(*) from t0 group by v1 with rollup",
                // another GROUP BY expression next to the empty set
                "select v1, count(*) from t0 group by v1 grouping sets (())",
                "select count(*) from t0 group by v1",
        };
        for (String sql : sqls) {
            Assertions.assertNotNull(select(sql, V42).getGroupByClause(), sql);
            Assertions.assertNotNull(select(sql, V35).getGroupByClause(), sql);
        }
    }

    // ------------------------------------ N-S8: grouping_id() without arguments -----------------------------------

    private static List<String> groupingIdArguments(String sql, String version) {
        GroupingFunctionCallExpr call = (GroupingFunctionCallExpr) item(sql, version, 0);
        return call.getChildren().stream().map(ExprToSql::toSql).collect(Collectors.toList());
    }

    @Test
    public void testGroupingIdWithoutArgumentsTakesAllGroupByColumns() {
        for (String version : new String[] {V35, V42}) {
            String from = " from t0 ";
            Assertions.assertEquals(List.of("v2", "v1"),
                    groupingIdArguments("select grouping_id()" + from + "group by rollup(v2, v1)", version));
            Assertions.assertEquals(List.of("v1", "v2"),
                    groupingIdArguments("select grouping_id()" + from + "group by cube(v1, v2)", version));
            Assertions.assertEquals(List.of("v1"),
                    groupingIdArguments("select grouping_id()" + from + "group by v1 with rollup", version));
            Assertions.assertEquals(List.of("v1", "v2"),
                    groupingIdArguments("select grouping_id()" + from
                            + "group by v1, v2 grouping sets ((v1), (v2))", version));
            // without leading columns: the distinct columns of the sets, in order of appearance
            Assertions.assertEquals(List.of("v2", "v1"),
                    groupingIdArguments("select grouping_id()" + from
                            + "group by grouping sets ((v2), (v1))", version));
            Assertions.assertEquals(List.of("v1", "v2"),
                    groupingIdArguments("select grouping_id()" + from
                            + "group by grouping sets ((v1), (v1, v2), ())", version));
            // an explicit argument list is kept as it is
            Assertions.assertEquals(List.of("v2"),
                    groupingIdArguments("select grouping_id(v2)" + from + "group by rollup(v2, v1)", version));
            // HAVING and ORDER BY too
            SelectRelation relation = select("select v1 from t0 group by rollup(v1) having grouping_id() > 0 "
                    + "order by grouping_id()", version);
            Assertions.assertEquals(List.of("v1"), relation.getOrderBy().get(0).getExpr().getChildren().stream()
                    .map(ExprToSql::toSql).collect(Collectors.toList()));
            Assertions.assertEquals(List.of("v1"), relation.getHavingClause().getChild(0).getChildren().stream()
                    .map(ExprToSql::toSql).collect(Collectors.toList()));
        }
        // without grouping analytics there is nothing to expand, the analyzer reports it
        Assertions.assertTrue(groupingIdArguments("select grouping_id() from t0 group by v1", V35).isEmpty());
        Assertions.assertTrue(groupingIdArguments("select grouping_id() from t0", V42).isEmpty());
    }

    // --------------------------------------------- V5: nested CTE -------------------------------------------------

    private static final String AMBIGUOUS = "[AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `%s` is ambiguous in nested CTE. "
            + "Please set \"spark.sql.legacy.ctePrecedencePolicy\" to \"CORRECTED\" so that name defined in inner "
            + "CTE takes precedence. If set it to \"LEGACY\", outer CTE definitions will take precedence.";

    // {sql, name in the message}
    private static final String[][] NESTED_CTE_CONFLICTS = {
            // the inner WITH starts the body of a CTE definition: referenced or not
            {"with t as (select 1 a), u as (with t as (select 2 a) select * from t) select * from u", "t"},
            {"with t as (select 1 a), u as (with t as (select 2 a) select 3 b) select * from u", "t"},
            {"with t as (select 1 a), u as ((with t as (select 2 a) select * from t)) select * from u", "t"},
            // the name is compared without case, the message has the inner spelling
            {"with t as (select 1 a), u as (with T as (select 2 a) select * from t) select * from u", "T"},
            // not the first definition of the inner WITH
            {"with t as (select 1 a), u as (with v as (select 2), t as (select 3 a) select * from t) select * from u",
                    "t"},
            // an expression subquery starts a query as well
            {"with t as (select 1 a) select (with t as (select 2 a) select * from t)", "t"},
            {"with t as (select 1 a) select * from t where a in (with t as (select 2 a) select * from t)", "t"},
            {"with t as (select 1 a) select * from t where exists (with t as (select 2 a) select * from t)", "t"},
            {"with t as (select 1 a), u as (select (with t as (select 2 a) select * from t) x) select * from u", "t"},
            {"with t as (select 1 a), u as (select * from (select (with t as (select 2 a) select * from t) x)) "
                    + "select * from u", "t"},
            // the outer name was defined earlier in the same WITH
            {"with t as (select 1 a), u as (select 2 b), w as (with u as (select 3) select * from u) select * from w",
                    "u"},
    };

    // the inner WITH is not at the start of a definition body or of an expression subquery
    private static final String[] NESTED_CTE_ALLOWED = {
            "with t as (select 1 a) select * from (with t as (select 2 a) select * from t)",
            "with t as (select 1 a) select * from t where exists (select * from (with t as (select 2 a) select * from t))",
            "with t as (select 1 a) select * from (with u as (select 2 a) select * from u) "
                    + "join (with t as (select 3 a) select * from t) on 1 = 1",
            "with t as (select 1 a), u as ((with t as (select 2 a) select * from t) order by 1) select * from u",
            "with t as (select 1 a), u as ((with t as (select 2 a) select * from t) union all (select 3)) select * from u",
            "with t as (select 1 a) (with t as (select 2 a) select * from t)",
            // the name is not defined outside yet when the body of its own definition is built
            "with u as (select 1 a), t as (with t as (select 2 a) select * from t) select * from t",
            "with t as (with t as (select 2 a) select * from t) select * from t",
            // the outer name is a different one
            "with t as (select 1 a), u as (with v as (select 2 a) select * from v) select * from u",
    };

    @Test
    public void testNestedCteWithTheNameOfAnOuterCteIsAmbiguousInV35() {
        for (String[] c : NESTED_CTE_CONFLICTS) {
            assertRejected(c[0], V35, String.format(AMBIGUOUS, c[1]));
        }
    }

    @Test
    public void testNestedCteTakesTheInnerDefinitionInV42() {
        for (String[] c : NESTED_CTE_CONFLICTS) {
            assertAccepted(c[0], V42);
        }
    }

    @Test
    public void testNestedCteWithoutConflictIsAcceptedInBothVersions() {
        for (String sql : NESTED_CTE_ALLOWED) {
            assertAccepted(sql, V35);
            assertAccepted(sql, V42);
        }
    }

    // ---------------------------------------- V7: CTE names, case ------------------------------------------------

    @Test
    public void testCteNamesThatDifferInCaseAreDuplicatesInV42() {
        String duplicated = "[DUPLICATED_CTE_NAMES] CTE definition can't have duplicate names: `%s`.";
        assertRejected("with t as (select 1 a), T as (select 2 a) select * from t", V42, String.format(duplicated, "t"));
        assertRejected("with `t` as (select 1 a), `T` as (select 2 a) select * from t", V42,
                String.format(duplicated, "t"));
        assertRejected("with t as (select 1 a), t as (select 2 a) select * from t", V42, String.format(duplicated, "t"));
        assertRejected("select * from (with t as (select 1 a), T as (select 2 a) select * from t)", V42,
                String.format(duplicated, "t"));
        assertRejected("with t as (select 1 a), T as (select 2 a), u as (select 3), U as (select 4) select 1", V42,
                "duplicate names: `t`, `u`.");
        // a different name in an inner WITH is fine
        assertAccepted("with t as (select 1 a), u as (with v as (select 2 a) select * from v) select * from u", V42);
    }

    @Test
    public void testCteNamesThatDifferInCaseStayLastWinsInV35() {
        for (boolean downgrade : new boolean[] {true, false}) {
            StatementBase stmt = parse("with t as (select 1 a), T as (select 2 a) select * from t", V35, downgrade);
            Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect());
        }
        // the main query is bound to the later definition
        SelectRelation relation = select("with t as (select 1 a), T as (select 2 a) select * from t", V35);
        Assertions.assertEquals("T", ((com.starrocks.sql.ast.TableRelation) relation.getRelation()).getName().getTbl());
    }

    @Test
    public void testExactlyEqualCteNamesAreDuplicatesInV35() {
        assertRejected("with t as (select 1 a), t as (select 2 a) select * from t", V35,
                "CTE definition can't have duplicate names: 't'.");
        assertRejected("with t as (select 1 a), t as (select 2 a), t as (select 5) select 1", V35,
                "CTE definition can't have duplicate names: 't'.");
        assertRejected("select * from (with t as (select 1 a), t as (select 2 a) select * from t)", V35,
                "CTE definition can't have duplicate names: 't'.");
    }

    // ---------------------------------------------- V10: doubled quotes -------------------------------------------

    @Test
    public void testDoubledQuoteInsideAStringLiteralFollowsTheVersion() {
        // Spark 4.2 (SPARK-52545): '' inside a quoted string is an escaped quote; 3.5 reads it as two adjacent
        // literals that are concatenated, so 'a''b' is a'b in 4.2 but ab in 3.5.
        Assertions.assertEquals("a'b", literalValue("select 'a''b'", V42));
        Assertions.assertEquals("ab", literalValue("select 'a''b'", V35));
        Assertions.assertEquals("a\"b", literalValue("select \"a\"\"b\"", V42));
        Assertions.assertEquals("ab", literalValue("select \"a\"\"b\"", V35));
        // adjacent literals separated by a space are still concatenated in both versions
        Assertions.assertEquals("ab", literalValue("select 'a' 'b'", V42));
        Assertions.assertEquals("ab", literalValue("select 'a' 'b'", V35));
        // a lone escaped quote
        Assertions.assertEquals("'", literalValue("select ''''", V42));
        // backslash escapes are processed before the quoting rule: a\'\'b is a''b in 4.2 (measured on Spark 4.2.0),
        // and the seam of two contiguous literals gets one quote, not a rewrite of the whole text
        Assertions.assertEquals("a''b", literalValue("select 'a\\'\\'b'", V42));
        Assertions.assertEquals("a\\'b", literalValue("select 'a\\\\''b'", V42));
        Assertions.assertEquals("a\"\"b", literalValue("select \"a\\\"\\\"b\"", V42));
        Assertions.assertEquals("a''b", literalValue("select 'a\\'\\'b'", V35));
    }

    // ---------------------------------------------- V10: complete matrix -----------------------------------------

    /** The string literal values of an expression tree, in source order. */
    private static java.util.List<String> stringLiterals(Expr expr) {
        java.util.List<String> values = new java.util.ArrayList<>();
        collectStringLiterals(expr, values);
        return values;
    }

    private static void collectStringLiterals(Expr expr, java.util.List<String> values) {
        if (expr instanceof com.starrocks.sql.ast.expression.StringLiteral) {
            values.add(((com.starrocks.sql.ast.expression.StringLiteral) expr).getValue());
            return;
        }
        for (Expr child : expr.getChildren()) {
            collectStringLiterals(child, values);
        }
    }

    private static void assertStringLiterals(String sql, String version, String... expected) {
        java.util.List<String> actual = stringLiterals(item(sql, version, 0));
        Assertions.assertEquals(java.util.Arrays.asList(expected), actual, sql + " v" + version);
    }

    private static void assertDateLiteral(String sql, String version, String expected) {
        Expr expr = item(sql, version, 0);
        Assertions.assertTrue(expr instanceof com.starrocks.sql.ast.expression.DateLiteral,
                "expected a date literal, got " + expr.getClass().getName());
        Assertions.assertEquals(expected,
                ((com.starrocks.sql.ast.expression.DateLiteral) expr).getStringValue(), sql + " v" + version);
    }

    private static void assertValuesLiteral(String sql, String version, String expected) {
        StatementBase stmt = parse(sql, version, false);
        com.starrocks.sql.ast.ValuesRelation values = (com.starrocks.sql.ast.ValuesRelation)
                ((SelectRelation) ((QueryStatement) stmt).getQueryRelation()).getRelation();
        Expr expr = values.getRow(0).get(0);
        Assertions.assertTrue(expr instanceof com.starrocks.sql.ast.expression.StringLiteral,
                "expected a string literal, got " + expr.getClass().getName());
        Assertions.assertEquals(expected,
                ((com.starrocks.sql.ast.expression.StringLiteral) expr).getValue(), sql + " v" + version);
    }

    private static void assertParseError(String sql, String version) {
        Assertions.assertThrows(RuntimeException.class, () -> parse(sql, version, false), sql + " v" + version);
    }

    /**
     * The complete V10 matrix of research/evidence-p1/v10.sql, measured on Spark 3.5.2 and 4.2.0. The literal rows
     * assert the composed literal value; the expression rows assert the literal values that are fed to the
     * expression. #26 (LIKE/RLIKE) and #30 (date_format) are also covered by the v10 harness probes, which compare
     * the evaluated values on both engines.
     */
    @Test
    public void testV10StringEscapeMatrix() {
        Object[][] literals = {
                {"select 'a''b'", "ab", "a'b"},
                {"select \"a\"\"b\"", "ab", "a\"b"},
                {"select 'a''b''c'", "abc", "a'b'c"},
                {"select ''''", "", "'"},
                {"select '''a'", "a", "'a"},
                {"select 'a'''", "a", "a'"},
                {"select ''''''", "", "''"},
                {"select 'a\\'\\'b'", "a''b", "a''b"},
                {"select 'a\\\\''b'", "a\\b", "a\\'b"},
                {"select \"a\\\"\\\"b\"", "a\"\"b", "a\"\"b"},
                {"select 'a\\'''b'", "a'b", "a''b"},
                {"select 'a' 'b'", "ab", "ab"},
                {"select 'a''b' 'c'", "abc", "a'bc"},
                {"select 'a' ''", "a", "a"},
                {"select 'a'/*c*/'b'", "ab", "ab"},
                {"select 'a'\"b\"", "ab", "ab"},
                {"select \"a\"'b'", "ab", "ab"},
                {"select 'a''\"b'", "a\"b", "a'\"b"},
                {"select \"a\"\"'b\"", "a'b", "a\"'b"},
                {"select r'a''b'", "ab", "ab"},
                {"select 'a'r'b'", "ab", "ab"},
                {"select r'a'r'b'", "ab", "ab"},
                {"select \"a\"r\"b\"", "ab", "ab"},
                {"select r\"a\"\"b\"", "ab", "ab"},
                // forms beyond the review table that the seam rule also decides (measured on both Spark versions)
                {"select r'a''b''c'", "abc", "ab'c"},
                {"select 'a'r'b''c'", "abc", "abc"},
                {"select \"a\"r\"b\"\"c\"", "abc", "abc"},
                {"select 'a''''b'", "ab", "a''b"},
                {"select 'a'/*x*/''/*y*/'b'", "ab", "ab"},
                {"select \"a\"'b'\"c\"", "abc", "abc"},
        };
        for (Object[] row : literals) {
            String sql = (String) row[0];
            assertStringLiterals(sql, V35, (String) row[1]);
            assertStringLiterals(sql, V42, (String) row[2]);
            Assertions.assertEquals(((String) row[2]).length(), stringLiterals(item(sql, V42, 0)).get(0).length(),
                    sql + " length in 4.2");
            Assertions.assertEquals(((String) row[1]).length(), stringLiterals(item(sql, V35, 0)).get(0).length(),
                    sql + " length in 3.5");
        }
        // #25: a raw literal with an escaped backslash at the end is a syntax error in both versions
        assertParseError("select R'a\\\\'b'", V35);
        assertParseError("select R'a\\\\'b'", V42);
        assertParseError("select r'a'''b'", V42);
        // #26: the two operands are it's in both versions (the probe compares the evaluated booleans)
        assertStringLiterals("select 'it''s' like 'it''s'", V35, "its", "its");
        assertStringLiterals("select 'it''s' like 'it''s'", V42, "it's", "it's");
        assertStringLiterals("select 'it''s' rlike 'it''s'", V35, "its", "its");
        assertStringLiterals("select 'it''s' rlike 'it''s'", V42, "it's", "it's");
        // #27: concat
        assertStringLiterals("select concat('it''s', \"x\"\"y\")", V35, "its", "xy");
        assertStringLiterals("select concat('it''s', \"x\"\"y\")", V42, "it's", "x\"y");
        // #28: cast
        assertStringLiterals("select cast('it''s' as string)", V35, "its");
        assertStringLiterals("select cast('it''s' as string)", V42, "it's");
        // #29: values
        assertValuesLiteral("select c from values ('it''s') t(c)", V35, "its");
        assertValuesLiteral("select c from values ('it''s') t(c)", V42, "it's");
        // #30: the date pattern keeps the doubled quote in 4.2 and drops it in 3.5
        assertStringLiterals("select date_format(timestamp'2024-02-29 13:45:56', 'yyyy''T''HH')", V35, "yyyyTHH");
        // 4.2 keeps the literal and the native date_format translation turns it into the MySQL pattern
        assertStringLiterals("select date_format(timestamp'2024-02-29 13:45:56', 'yyyy''T''HH')", V42, "%YT%H");
        // #31: a typed date literal
        assertDateLiteral("select date'2026-01-02'", V35, "2026-01-02");
        assertDateLiteral("select date'2026-01-02'", V42, "2026-01-02");
    }
}
