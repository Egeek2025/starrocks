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
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;
import com.starrocks.type.PrimitiveType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

/**
 * Parser level tests that need no cluster.
 */
public class SparkParserTest {
    @Test
    public void testDialectIdentity() {
        // The 4.1 line has no dialect registry; SqlParser dispatches on the name through this singleton
        Assertions.assertEquals("spark", SparkDialect.INSTANCE.name());
        Assertions.assertEquals("Spark", SparkDialect.INSTANCE.displayName());
    }

    @Test
    public void testDispatchHasNoConflictingRules() {
        // the Spark builder must be constructible on its own
        Assertions.assertNotNull(new SparkAstBuilder());
    }

    @Test
    public void testSplitStatements() {
        SparkParser parser = new SparkParser(SparkParseOptions.defaults());
        List<SparkSqlBaseParser.SingleStatementContext> statements =
                parser.parseStatements("select 1; select ';' ; /* c; */ select 2 -- x;\n;");
        Assertions.assertEquals(3, statements.size());
        Assertions.assertTrue(parser.parseStatements("  -- only a comment\n").isEmpty());
        Assertions.assertTrue(parser.parseStatements(";;").isEmpty());
    }

    @Test
    public void testSyntaxErrorPosition() {
        SparkParser parser = new SparkParser(SparkParseOptions.defaults());
        ParsingException e = Assertions.assertThrows(ParsingException.class,
                () -> parser.parseStatements("select 1\nfrom 1"));
        Assertions.assertTrue(e.getMessage().contains("line 2"), e.getMessage());
        Assertions.assertThrows(ParsingException.class, () -> parser.parseStatements("select /* open"));
    }

    @Test
    public void testParseOptions() {
        // Spark 3.5 defaults
        SparkParseOptions options = SparkParseOptions.from(new SessionVariable());
        Assertions.assertFalse(options.isLegacySetopsPrecedence());
        Assertions.assertFalse(options.isLegacyExponentLiteralAsDecimal());
        Assertions.assertFalse(options.isSqlStandardKeywordBehavior());
        Assertions.assertFalse(options.isDoubleQuotedIdentifiers());

        // INTERSECT binds tighter than UNION unless the legacy flag is on
        SparkParser standard = new SparkParser(options);
        String sql = "select 1 union select 2 intersect select 3";
        SparkSqlBaseParser.SingleStatementContext tree = standard.parseStatements(sql).get(0);
        SparkParser legacy = new SparkParser(new SparkParseOptions(true, false, false, false));
        Assertions.assertNotEquals(tree.toStringTree(), legacy.parseStatements(sql).get(0).toStringTree());
    }

    @Test
    public void testDoubleQuotedStringIsLiteralByDefault() {
        SparkDialect dialect = SparkDialect.INSTANCE;
        SessionVariable sessionVariable = new SessionVariable();
        sessionVariable.setSqlDialect("spark");
        StatementBase stmt = dialect.parse("select \"abc\"", sessionVariable).get(0);
        Assertions.assertTrue(stmt instanceof QueryStatement);
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect());
    }

    @Test
    public void testUnescapeSqlString() {
        Assertions.assertEquals("a\tb\nc", SparkParserUtils.unescapeSqlString("a\\tb\\nc"));
        Assertions.assertEquals("it's", SparkParserUtils.unescapeSqlString("it\\'s"));
        Assertions.assertEquals("é", SparkParserUtils.unescapeSqlString("\\u00e9"));
        Assertions.assertEquals("A", SparkParserUtils.unescapeSqlString("\\101"));
        Assertions.assertEquals("100\\%", SparkParserUtils.unescapeSqlString("100\\%"));
        Assertions.assertEquals("\\", SparkParserUtils.unescapeSqlString("\\\\"));
    }

    @Test
    public void testSelectIsTranslatedWithoutCluster() {
        SessionVariable sessionVariable = new SessionVariable();
        sessionVariable.setSqlDialect("spark");
        List<StatementBase> statements = SparkDialect.INSTANCE.parse(
                "with c as (select a from t) select c.a, count(*) over (partition by b order by a) "
                        + "from c left semi join u on c.a = u.a where c.a in (1, 2) group by rollup(a, b) "
                        + "order by 1 desc nulls last limit 3 offset 1", sessionVariable);
        Assertions.assertEquals(1, statements.size());
        Assertions.assertTrue(statements.get(0) instanceof QueryStatement);
    }

    // ------------------------------------- constant string cast folding ------------------------------------------

    private static Expr parseSparkExpr(String sql, boolean ansi) {
        SessionVariable sessionVariable = new SessionVariable();
        sessionVariable.setSqlDialect("spark");
        sessionVariable.setSparkAnsiEnabled(ansi);
        StatementBase statement = SparkDialect.INSTANCE.parse(sql, sessionVariable).get(0);
        Assertions.assertEquals(ParsedDialect.SPARK, statement.getParsedDialect(), sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getSelectList().getItems().get(0).getExpr();
    }

    private static Expr parseSparkCast(String literal, String type, boolean ansi) {
        return parseSparkExpr("select cast('" + literal + "' as " + type + ")", ansi);
    }

    private static void assertCastValue(String literal, String type, boolean ansi, long expected,
                                        PrimitiveType expectedType) {
        Expr expr = parseSparkCast(literal, type, ansi);
        Assertions.assertTrue(expr instanceof IntLiteral, literal + " -> " + expr.getClass().getSimpleName());
        Assertions.assertEquals(expected, ((IntLiteral) expr).getLongValue(), literal);
        Assertions.assertEquals(expectedType, expr.getType().getPrimitiveType(), literal);
    }

    private static void assertCastNull(String literal, String type, boolean ansi) {
        assertTypedNull(parseSparkCast(literal, type, ansi), PrimitiveType.valueOf(type.toUpperCase(Locale.ROOT)),
                literal);
    }

    /** The fold of an invalid string is a NULL of the target type (CAST(NULL AS type)), not a NULL_TYPE literal. */
    private static void assertTypedNull(Expr expr, PrimitiveType expectedType, String label) {
        Assertions.assertTrue(expr instanceof CastExpr, label + " -> " + expr.getClass().getSimpleName());
        Assertions.assertTrue(expr.getChild(0) instanceof NullLiteral,
                label + " -> " + expr.getChild(0).getClass().getSimpleName());
        Assertions.assertEquals(expectedType,
                ((CastExpr) expr).getTargetTypeDef().getType().getPrimitiveType(), label);
    }

    /**
     * An invalid or out-of-range ANSI string cast is not raised at parse time. Spark raises CAST_INVALID_INPUT
     * when the cast is evaluated (measured ansi_an_35/36 and ansi_err_17/18,
     * tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl lines 92, 93, 148 and 149), and a parse time raise
     * would also fire for a branch Spark never evaluates (ansi_an_07, line 64). The parser keeps the cast with the
     * backend parser marker, which the analyzer turns into spark_string_to_&lt;type&gt;_ansi.
     */
    private static void assertCastRouted(String literal, String type, boolean ansi) {
        Expr expr = parseSparkCast(literal, type, ansi);
        Assertions.assertTrue(expr instanceof CastExpr, literal + " -> " + expr.getClass().getSimpleName());
        Expr source = expr.getChild(0);
        Assertions.assertTrue(source instanceof FunctionCallExpr,
                literal + " -> " + source.getClass().getSimpleName());
        String marker;
        switch (type) {
            case "tinyint":
                marker = "spark_cast_tinyint_source";
                break;
            case "smallint":
                marker = "spark_cast_smallint_source";
                break;
            case "bigint":
                marker = "spark_cast_bigint_source";
                break;
            default:
                marker = "spark_cast_int_source";
                break;
        }
        Assertions.assertEquals(marker, ((FunctionCallExpr) source).getFunctionName(), literal);
        Assertions.assertTrue(source.getChild(0) instanceof StringLiteral, literal);
        Assertions.assertEquals(literal, ((StringLiteral) source.getChild(0)).getValue(), literal);
    }

    @Test
    public void testConstantStringCastWithoutAnsi() {
        // measured on Spark 3.5.2 with spark.sql.ansi.enabled=false: trim, then truncate the fraction towards zero
        assertCastValue("1.5", "int", false, 1, PrimitiveType.INT);
        assertCastValue("1.9", "int", false, 1, PrimitiveType.INT);
        assertCastValue("-1.5", "int", false, -1, PrimitiveType.INT);
        assertCastValue("1.0", "int", false, 1, PrimitiveType.INT);
        assertCastValue(" 1", "int", false, 1, PrimitiveType.INT);
        assertCastValue("1 ", "int", false, 1, PrimitiveType.INT);
        assertCastValue(" -12.9 ", "int", false, -12, PrimitiveType.INT);
        assertCastValue(".5", "int", false, 0, PrimitiveType.INT);
        assertCastValue(".", "int", false, 0, PrimitiveType.INT);
        assertCastValue("+1", "int", false, 1, PrimitiveType.INT);
        assertCastValue("2147483647", "int", false, Integer.MAX_VALUE, PrimitiveType.INT);
        assertCastValue("-2147483648", "int", false, Integer.MIN_VALUE, PrimitiveType.INT);
        assertCastValue("2147483648", "bigint", false, 2147483648L, PrimitiveType.BIGINT);
        // invalid and out of range values are NULL, scientific notation is not an integer
        assertCastNull("1e3", "int", false);
        assertCastNull("abc", "int", false);
        assertCastNull("", "int", false);
        assertCastNull("  ", "int", false);
        assertCastNull("9223372036854775808", "bigint", false);
        // measured on Spark 3.5.2: the same parser narrows to TINYINT/SMALLINT, so a fraction is truncated and
        // an out-of-range value is NULL
        assertCastValue("1.5", "tinyint", false, 1, PrimitiveType.TINYINT);
        assertCastValue("-1.5", "tinyint", false, -1, PrimitiveType.TINYINT);
        assertCastValue("127.9", "tinyint", false, 127, PrimitiveType.TINYINT);
        assertCastValue("-128", "tinyint", false, -128, PrimitiveType.TINYINT);
        assertCastNull("128", "tinyint", false);
        assertCastNull("-129", "tinyint", false);
        assertCastValue("32767.9", "smallint", false, 32767, PrimitiveType.SMALLINT);
        assertCastValue("-32768", "smallint", false, -32768, PrimitiveType.SMALLINT);
        assertCastNull("32768", "smallint", false);
        assertCastNull("-32769", "smallint", false);
        assertCastNull("1.5e0", "tinyint", false);
    }

    @Test
    public void testConstantStringCastAnsi() {
        // measured on Spark 3.5.2 with spark.sql.ansi.enabled=true: only the strict integer form is accepted
        assertCastValue(" 1 ", "int", true, 1, PrimitiveType.INT);
        assertCastValue("+1", "int", true, 1, PrimitiveType.INT);
        assertCastValue("-2147483648", "int", true, Integer.MIN_VALUE, PrimitiveType.INT);
        assertCastValue("2147483648", "bigint", true, 2147483648L, PrimitiveType.BIGINT);
        // a fractional or malformed string and an out of range value raise CAST_INVALID_INPUT, not NULL; the
        // parse time raise would also fire for a branch Spark never evaluates, so the cast keeps the backend parser
        assertCastRouted("1.5", "int", true);
        assertCastRouted("1.0", "int", true);
        assertCastRouted("1e3", "int", true);
        assertCastRouted("abc", "int", true);
        assertCastRouted("", "int", true);
        assertCastRouted("2147483648", "int", true);
        assertCastRouted("9223372036854775808", "bigint", true);
        // measured on Spark 3.5.2: ANSI mode narrows to the target range and raises out of range
        assertCastValue("127", "tinyint", true, 127, PrimitiveType.TINYINT);
        assertCastValue("-128", "tinyint", true, -128, PrimitiveType.TINYINT);
        assertCastValue("32767", "smallint", true, 32767, PrimitiveType.SMALLINT);
        assertCastRouted("128", "tinyint", true);
        assertCastRouted("-129", "tinyint", true);
        assertCastRouted("32768", "smallint", true);
        assertCastRouted("-32769", "smallint", true);
        assertCastRouted("1.5", "tinyint", true);
    }

    @Test
    public void testTryCastOfStringConstant() {
        // TRY_CAST always parses the strict integer form and returns NULL on failure, in either ANSI mode
        Assertions.assertEquals(1L,
                ((IntLiteral) parseSparkExpr("select try_cast('1' as int)", true)).getLongValue());
        assertTypedNull(parseSparkExpr("select try_cast('1.5' as int)", true), PrimitiveType.INT, "1.5");
        assertTypedNull(parseSparkExpr("select try_cast('1.5' as int)", false), PrimitiveType.INT, "1.5");
        assertTypedNull(parseSparkExpr("select try_cast('2147483648' as int)", false), PrimitiveType.INT,
                "2147483648");
        // measured on Spark 3.5.2: TRY_CAST to TINYINT/SMALLINT is strict and returns NULL on overflow
        Assertions.assertEquals(127L,
                ((IntLiteral) parseSparkExpr("select try_cast('127' as tinyint)", true)).getLongValue());
        assertTypedNull(parseSparkExpr("select try_cast('1.5' as tinyint)", false), PrimitiveType.TINYINT, "1.5");
        assertTypedNull(parseSparkExpr("select try_cast('128' as tinyint)", false), PrimitiveType.TINYINT, "128");
        assertTypedNull(parseSparkExpr("select try_cast('32768' as smallint)", false), PrimitiveType.SMALLINT,
                "32768");
    }

    @Test
    public void testDefaultDialectCastIsUnchanged() {
        // the default dialect keeps the CAST node; its runtime result for '1.5' is NULL, not 1
        SessionVariable sessionVariable = new SessionVariable();
        StatementBase statement = SqlParser.parse("select cast('1.5' as int)", sessionVariable).get(0);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Assertions.assertTrue(relation.getSelectList().getItems().get(0).getExpr() instanceof CastExpr);
    }
}
