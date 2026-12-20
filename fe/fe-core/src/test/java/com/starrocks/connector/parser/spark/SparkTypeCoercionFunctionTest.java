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

import com.starrocks.server.GlobalStateMgr;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 batch 2 (T2): the arguments of the Spark dialect functions that Spark unifies with its own type coercion
 * ({@code coalesce}, {@code nvl}/{@code ifnull}, {@code nvl2}, {@code nullif}, {@code if}, {@code case when},
 * {@code greatest}/{@code least}, {@code array}, {@code map}, {@code concat}, {@code date_add}/{@code date_sub}).
 * The expected types are the Spark 4.2.0 measurements of
 * {@code research/evidence-p2/out-t2-42-{false,true}.txt} (3.5 and 4.2 agree) and the probes in
 * {@code research/ansi-coercion/cmp-an.txt}; the rules are the line by line port in {@link SparkTypeCoercion}.
 *
 * <p>batch2-T2 3.6 types an integer literal like Spark (INT for 1), so the decimal widths below are the Spark
 * ones without forcing an explicit {@code CAST(.. AS INT)}.
 */
public class SparkTypeCoercionFunctionTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static Expr analyzed(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getSelectList().getItems().get(0).getExpr();
    }

    /** The type name the analyzer folds typeof(..) into: the StringLiteral the call carries. */
    private static String typeof(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Expr expr = relation.getOutputExpression().get(0);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, sql + " child: " + child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    private static List<Expr> tree(Expr root) {
        List<Expr> nodes = new ArrayList<>();
        collect(root, nodes);
        return nodes;
    }

    private static void collect(Expr expr, List<Expr> out) {
        out.add(expr);
        for (Expr child : expr.getChildren()) {
            collect(child, out);
        }
    }

    /**
     * The Spark conversion is written into the expression: an explicit CAST for a non string source, or one of
     * the batch 3 {@code spark_string_to_*} functions for a string source (which replaced the explicit cast).
     */
    private static boolean hasExplicitCast(Expr expr) {
        return tree(expr).stream().anyMatch(node ->
                (node instanceof CastExpr && !((CastExpr) node).isImplicit())
                        || (node instanceof FunctionCallExpr
                        && ((FunctionCallExpr) node).getFunctionName().startsWith("spark_string_to_")));
    }

    private static boolean hasFunction(Expr expr, String name) {
        return tree(expr).stream().anyMatch(node -> node instanceof FunctionCallExpr
                && name.equals(((FunctionCallExpr) node).getFunctionName()));
    }

    private static void assertTypeof(String expected, String sql, boolean ansi) {
        Assertions.assertEquals(expected, typeof("select typeof(" + sql + ")", ansi),
                sql + " (ansi=" + ansi + ")");
    }

    private static void assertHasExplicitCast(String sql, boolean ansi) {
        Expr expr = analyzed(sql, ansi);
        Assertions.assertTrue(hasExplicitCast(expr),
                "expected the Spark conversion in the analyzed expression: " + ExprToSql.toSql(expr));
    }

    private static void assertHasFunction(String sql, boolean ansi, String function) {
        Expr expr = analyzed(sql, ansi);
        Assertions.assertTrue(hasFunction(expr, function),
                "expected " + function + " in the analyzed expression: " + ExprToSql.toSql(expr));
    }

    private static void assertAnalyzeFails(String sql, boolean ansi, String expectedMessage) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        try {
            analyzeSuccess(sql);
            Assertions.fail("miss an exception for: " + sql + " (ansi=" + ansi + ")");
        } catch (SemanticException e) {
            Assertions.assertTrue(e.getMessage().contains(expectedMessage),
                    "expected " + expectedMessage + " but got: " + e.getMessage());
        }
    }

    // ------------------------------------------------ coalesce / nvl / ifnull

    @Test
    public void testNonAnsiCoalesceAndNvl() {
        // Coalesce (TypeCoercionHelper.scala:498-519) takes the non ANSI wider common type: a string wins over a
        // number (TypeCoercion.scala:112-119). t2.sql line 8: typeof(nvl('1',1)) and typeof(coalesce('1',2)) are
        // string.
        assertTypeof("string", "nvl('1', 1)", false);
        assertTypeof("string", "nvl(1, '1')", false);
        assertTypeof("string", "coalesce('1', 2)", false);
        // the measured type of coalesce(1, 2L, 1.5) is decimal(21,1)
        assertTypeof("decimal(21,1)", "coalesce(1, 2L, 1.5)", false);
        // the conversion is written into the expression (an implicit cast is not printed in a view)
        assertHasExplicitCast("select nvl(1, '1')", false);
        assertHasExplicitCast("select coalesce(1, 2L, 1.5)", false);
    }

    @Test
    public void testAnsiCoalesceAndNvl() {
        // ansi=true: the common type of a string and an integer is BIGINT (AnsiStringPromotionTypeCoercion.scala:
        // 92-108). t2.sql line 8: typeof(nvl('1',1)), typeof(nvl(1,'1')) and typeof(coalesce('1',2)) are bigint.
        assertTypeof("bigint", "nvl('1', 1)", true);
        assertTypeof("bigint", "nvl(1, '1')", true);
        assertTypeof("bigint", "coalesce('1', 2)", true);
        assertTypeof("decimal(21,1)", "coalesce(1, 2L, 1.5)", true);
        assertHasFunction("select nvl('1', 1)", true, "spark_string_to_bigint_ansi");
        assertHasFunction("select coalesce('1', 2)", true, "spark_string_to_bigint_ansi");
    }

    // ------------------------------------------------ if / case when / nvl2

    @Test
    public void testNonAnsiIfCaseAndNvl2() {
        // IfTypeCoercion (TypeCoercionHelper.scala:521-542) takes the wider type of the two branches. t2.sql line 9:
        // typeof(if(true,'1',2)), typeof(case when true then '1' else 2 end) and typeof(nvl2(null,'1',2)) are
        // string.
        assertTypeof("string", "if(true, '1', 2)", false);
        assertTypeof("string", "case when true then '1' else 2 end", false);
        assertTypeof("string", "nvl2(null, '1', 2)", false);
    }

    @Test
    public void testAnsiIfCaseAndNvl2() {
        // ansi=true: the string and the integer unify to BIGINT.
        assertTypeof("bigint", "if(true, '1', 2)", true);
        assertTypeof("bigint", "case when true then '1' else 2 end", true);
        assertTypeof("bigint", "nvl2(null, '1', 2)", true);
        assertHasFunction("select if(true, '1', 2)", true, "spark_string_to_bigint_ansi");
        assertHasFunction("select case when true then '1' else 2 end", true, "spark_string_to_bigint_ansi");
        assertHasFunction("select nvl2(null, '1', 2)", true, "spark_string_to_bigint_ansi");
    }

    @Test
    public void testCaseWhenNumericBranches() {
        // The Spark decimal of INT and decimal(2,1) is decimal(11,1); of BIGINT and decimal(2,1) it is
        // decimal(21,1). The literals are Spark typed since 3.6, so 1 is the INT branch.
        assertTypeof("decimal(11,1)", "case when true then 1 else 1.5 end", false);
        assertTypeof("decimal(11,1)", "case when true then 1 else 1.5 end", true);
        assertTypeof("decimal(21,1)", "case when true then 1L else 1.5 end", false);
        assertTypeof("decimal(21,1)", "case when true then 1L else 1.5 end", true);
        assertTypeof("int", "case when true then 1 else null end", false);
        assertTypeof("int", "case when true then 1 else null end", true);
        assertHasExplicitCast("select case when true then 1L else 1.5 end", false);
    }

    @Test
    public void testNullifKeepsTheLeftType() {
        // NullIf (nullExpressions.scala:173-193) is if(left = right, null, left): only the comparison is unified,
        // the result keeps the type of the left argument. t2.sql line 9: typeof(nullif('1',1)) is string in both
        // modes.
        assertTypeof("string", "nullif('1', 1)", false);
        assertTypeof("string", "nullif('1', 1)", true);
    }

    // ------------------------------------------------ greatest / least

    @Test
    public void testGreatestLeastRejectAString() {
        // Greatest/Least use findWiderTypeWithoutStringPromotion (TypeCoercionHelper.scala:205-221): a string does
        // not take part in the promotion, so a mixed call is a data type mismatch. t2.sql line 11 measured
        // [DATATYPE_MISMATCH.DATA_DIFF_TYPES] on 3.5.2 and 4.2.0 in both modes.
        assertAnalyzeFails("select greatest(1, '2')", false, "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
        assertAnalyzeFails("select greatest(1, '2')", true, "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
        assertAnalyzeFails("select least(1, '2')", false, "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
        assertAnalyzeFails("select least(1, '2')", true, "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
        assertAnalyzeFails("select greatest(date'2026-01-01', '2026-01-02')", false,
                "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
        assertAnalyzeFails("select greatest(date'2026-01-01', '2026-01-02')", true,
                "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
    }

    @Test
    public void testGreatestLeastWidenNumerics() {
        // decimal(10,0) (INT) and decimal(2,1) widen to decimal(11,1) in both modes.
        assertTypeof("decimal(11,1)", "least(cast(1 as int), 2.5)", false);
        assertTypeof("decimal(11,1)", "least(cast(1 as int), 2.5)", true);
        // the ANSI findTightestCommonType widens an integral and a FLOAT to DOUBLE; non ANSI keeps the FLOAT
        // (measured on 3.5.2 and 4.2.0: typeof(greatest(1, cast(1.5 as float))))
        assertTypeof("float", "greatest(1L, cast(1.5 as float))", false);
        assertTypeof("double", "greatest(1L, cast(1.5 as float))", true);
        assertHasExplicitCast("select least(cast(1 as int), 2.5)", false);
    }

    // ------------------------------------------------ array / map

    @Test
    public void testNonAnsiArrayAndMap() {
        // CreateArray/CreateMap use findWiderCommonType (TypeCoercionHelper.scala:137-184). t2.sql line 10:
        // typeof(array(1,'1')) is array<string>, typeof(map(1,'a',2L,'b')) is map<bigint,string>.
        assertTypeof("array<string>", "array(1, '1')", false);
        assertTypeof("array<decimal(21,1)>", "array(1, 2L, 1.5)", false);
        assertTypeof("array<double>", "array(1, 1.5D)", false);
        assertTypeof("map<bigint,string>", "map(1, 'a', 2L, 'b')", false);
        assertTypeof("array<string>", "array(date'2026-01-01', '2026-01-02')", false);
        // cmp-an.txt line 9: map(1,'a','b',2) is map<string,string> without ANSI
        assertTypeof("map<string,string>", "map(1, 'a', 'b', 2)", false);
        assertHasExplicitCast("select array(1, '1')", false);
        assertHasExplicitCast("select map(1, 'a', 2L, 'b')", false);
    }

    @Test
    public void testAnsiArrayAndMap() {
        // ansi=true: string + integer is BIGINT, string + DATE is DATE.
        assertTypeof("array<bigint>", "array(1, '1')", true);
        assertTypeof("array<decimal(21,1)>", "array(1, 2L, 1.5)", true);
        assertTypeof("array<double>", "array(1, 1.5D)", true);
        assertTypeof("map<bigint,string>", "map(1, 'a', 2L, 'b')", true);
        assertTypeof("array<date>", "array(date'2026-01-01', '2026-01-02')", true);
        // cmp-an.txt line 9: map(1,'a','b',2) is map<bigint,bigint> with ANSI
        assertTypeof("map<bigint,bigint>", "map(1, 'a', 'b', 2)", true);
        assertHasFunction("select array(1, '1')", true, "spark_string_to_bigint_ansi");
        // map(1,'a',2L,'b'): the keys unify to BIGINT (an explicit cast of the INT key, nothing to parse for
        // the BIGINT one), the values are already strings. The string keys of map(1,'a','b',2) are the ones that
        // need the ANSI conversion.
        assertHasExplicitCast("select map(1, 'a', 2L, 'b')", true);
        assertHasFunction("select map(1, 'a', 'b', 2)", true, "spark_string_to_bigint_ansi");
    }

    @Test
    public void testUserWrittenArrayMaxIsNotGreatest() {
        // N7: greatest/least are not translated at parse time, so a user written array_max/array_min keeps the
        // CreateArray rule (findWiderCommonType), which does promote the string. Measured on 3.5.2 and 4.2.0
        // (/tmp/t2probe/n7-3.5.2-false.txt, /tmp/t2probe/n7-4.2.0-false.txt): without ANSI the element type is
        // string, array_max(array(1,'2')) is '2' and array_min(array(1,'2')) is '1'; array_max(array(1,'2','10'))
        // is '2' because the INT 1 is compared as the string '1'.
        assertTypeof("string", "array_max(array(1, '2'))", false);
        assertTypeof("string", "array_min(array(1, '2'))", false);
        assertTypeof("string", "array_max(array(1, '2', '10'))", false);
        assertHasExplicitCast("select array_max(array(1, '2'))", false);
    }

    @Test
    public void testUserWrittenArrayMaxAnsiIsNotGreatest() {
        // Measured on 3.5.2 and 4.2.0 (/tmp/t2probe/n7-3.5.2-true.txt, /tmp/t2probe/n7-4.2.0-true.txt): with ANSI
        // the string and the integer unify to BIGINT, the values are 2 and 1, and the maximum of
        // array(1,'2','10') is 10.
        assertTypeof("bigint", "array_max(array(1, '2'))", true);
        assertTypeof("bigint", "array_min(array(1, '2'))", true);
        assertTypeof("bigint", "array_max(array(1, '2', '10'))", true);
        assertHasFunction("select array_max(array(1, '2'))", true, "spark_string_to_bigint_ansi");
    }

    @Test
    public void testArrayWithoutACommonType() {
        // an INT and a BOOLEAN have no common type in either mode (findWiderTypeForTwo: no tightest type, no
        // decimal, no string promotion, no complex type).
        assertAnalyzeFails("select array(1, true)", false, "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
        assertAnalyzeFails("select array(1, true)", true, "[DATATYPE_MISMATCH.DATA_DIFF_TYPES]");
    }

    // ------------------------------------------------ concat

    @Test
    public void testConcatCastsToTheStringType() {
        // ConcatTypeCoercion (TypeCoercionHelper.scala:426-448) casts a non string argument to the string type.
        // t2.sql line 12: typeof(concat(1,2)) and typeof(concat('a',1,true)) are string, concat(1,2) is '12'.
        assertTypeof("string", "concat(1, 2)", false);
        assertTypeof("string", "concat(1, 2)", true);
        assertTypeof("string", "concat('a', 1, true)", false);
        assertTypeof("string", "concat('a', 1, true)", true);
        assertTypeof("string", "concat('a', date'2026-01-01')", false);
        assertTypeof("string", "concat('a', date'2026-01-01')", true);
        assertHasExplicitCast("select concat(1, 2)", false);
        assertHasExplicitCast("select concat(1, 2)", true);
        // a BOOLEAN is rendered by the Spark backend function, not by the StarRocks cast
        assertHasFunction("select concat('a', 1, true)", false, "spark_bool_to_string");
    }

    // ------------------------------------------------ date_add / date_sub

    @Test
    public void testDateAddAndDateSubStringArguments() {
        // DateTimeOperationsTypeCoercion (TypeCoercionHelper.scala:684-701) casts a string start date to DATE; the
        // days argument is an integer and a string is implicitly cast. t2.sql line 13: both forms are a date and
        // date_add('2026-01-01','1') is 2026-01-02 in both modes.
        assertTypeof("date", "date_add('2026-01-01', 1)", false);
        assertTypeof("date", "date_add('2026-01-01', 1)", true);
        assertTypeof("date", "date_add('2026-01-01', '1')", false);
        assertTypeof("date", "date_add('2026-01-01', '1')", true);
        assertTypeof("date", "date_sub('2026-01-01', '1')", false);
        assertTypeof("date", "date_sub('2026-01-01', '1')", true);
        assertHasExplicitCast("select date_add('2026-01-01', '1')", false);
        // batch 31 P31-54 (audit-b31-fix7.md): without ANSI Spark's DateAdd rule reads a STRING constant as an INT at
        // analysis time (date_add('2011-11-11', '1.2') is SECOND_FUNCTION_ARGUMENT_NOT_INTEGER, measured on 3.5.2 and
        // 4.2.0), so the days are the INT literal 1 and no runtime conversion is left
        Expr days = analyzed("select date_add('2026-01-01', '1')", false);
        Assertions.assertFalse(hasFunction(days, "spark_string_to_int"), ExprToSql.toSql(days));
        assertHasFunction("select date_add('2026-01-01', '1')", true, "spark_string_to_int_ansi");
    }

    // ------------------------------------------------ view

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    @Test
    public void testViewKeepsTheAnsiCoercion() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        CreateViewStmt view = createView("v_t2_ansi", "select nvl('1', 1) c");
        String definition = view.getInlineViewDef().toLowerCase(Locale.ROOT);
        // the conversion Spark inserts is part of the stored definition, so the view keeps the bigint result
        Assertions.assertTrue(definition.contains("spark_string_to_bigint_ansi"), definition);
        Assertions.assertTrue(definition.contains("cast"), definition);
        // a session without ANSI still reads a bigint: the conversion is already in the view body
        Assertions.assertEquals("bigint", typeof("select typeof(c) from v_t2_ansi", false));
        Assertions.assertEquals("bigint", typeof("select typeof(c) from v_t2_ansi", true));
    }

    @Test
    public void testViewKeepsTheNonAnsiCoercion() throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        CreateViewStmt view = createView("v_t2_nonansi", "select nvl('1', 1) c");
        String definition = view.getInlineViewDef().toLowerCase(Locale.ROOT);
        // the non ANSI rule keeps the string and casts the number; nothing of the ANSI rule may appear
        Assertions.assertTrue(definition.contains("cast"), definition);
        Assertions.assertFalse(definition.contains("spark_string_to_bigint_ansi"), definition);
        // a session with ANSI still reads a string
        Assertions.assertEquals("string", typeof("select typeof(c) from v_t2_nonansi", false));
        Assertions.assertEquals("string", typeof("select typeof(c) from v_t2_nonansi", true));
    }
}
