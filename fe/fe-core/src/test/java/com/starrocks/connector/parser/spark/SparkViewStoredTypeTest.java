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
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

/**
 * Phase 2 batch 8, R1 (batch8-closure.md, audit-b8-closure.md section 1): a Spark view keeps the Spark type of every
 * column when its stored definition is analyzed again. The stored SQL leaves an implicit cast out
 * (AST2StringVisitor.visitCastExpr), and before the fix the Spark dialect carried Spark types in implicit casts: the
 * DECIMAL operands of {@code %} and {@code pmod} next to an integer, the BIGINT of {@code ceil(i)}, the result
 * type of an integer {@code + - * %}, the DATE of {@code date_add}, ... (on f1fix, the stored forms
 * {@code spark_remainder(v, 3, 0)} and {@code spark_pmod(v, 2, 0)} resolve to the DOUBLE overloads in the native
 * dialect). Two shapes were not Spark's in a direct query either: {@code round(DECIMAL, d)} (decimal(38, d)) and
 * {@code -DECIMAL} (the wider type of the native (-1) * v).
 *
 * <p>The expected types of {@link #V8} are b8/spark-expected.md (Spark 3.5.2 and 4.2.0, ANSI off and on: the four
 * outputs are identical). The shapes of {@link #MORE} are not in that file: their view type is checked against the
 * direct query of the same session, which earlier batches aligned with Spark.
 */
public class SparkViewStoredTypeTest extends SparkTestBase {

    // column, Spark expression, typeof in Spark (b8/spark-expected.md; e6 bround, e23 ceil(v, 1) and e24 floor(v, -1)
    // are not supported by the Spark dialect and are left out, audit-b8-closure.md section 7)
    private static final String[][] V8 = {
            {"e1", "v % w", "decimal(7,2)"},
            {"e2", "pmod(v, w)", "decimal(7,2)"},
            {"e3", "ceil(v)", "decimal(6,0)"},
            {"e4", "floor(v)", "decimal(6,0)"},
            {"e5", "round(v, 1)", "decimal(7,1)"},
            {"e7", "abs(v)", "decimal(7,2)"},
            {"e8", "-v", "decimal(7,2)"},
            {"e9", "v div w", "bigint"},
            {"e10", "try_divide(v, w)", "decimal(13,8)"},
            {"e11", "try_multiply(v, w)", "decimal(13,2)"},
            {"e12", "greatest(v, s)", "decimal(7,2)"},
            {"e13", "least(v, s)", "decimal(7,2)"},
            {"e14", "if(k > 1, v, s)", "decimal(7,2)"},
            {"e15", "coalesce(v, s)", "decimal(7,2)"},
            {"e16", "case when k = 1 then v else w end", "decimal(7,2)"},
            {"e17", "v % s", "decimal(4,2)"},
            {"e18", "pmod(i, 3)", "int"},
            {"e19", "i % 3", "int"},
            {"e20", "v + s", "decimal(8,2)"},
            {"e21", "v - w", "decimal(8,2)"},
            {"e22", "try_add(v, s)", "decimal(8,2)"},
    };

    // column, Spark expression: the shapes whose Spark type only an implicit cast carried (audit-b8-closure.md 1.2)
    private static final String[][] MORE = {
            {"x1", "v % 3"},
            {"x2", "v % i"},
            {"x3", "pmod(v, 2)"},
            {"x4", "pmod(v, i)"},
            {"x5", "ceil(i)"},
            {"x6", "floor(i)"},
            {"x7", "h + 1"},
            {"x8", "h % 1000"},
            {"x9", "pmod(h, 1000)"},
            {"x10", "h * 1000"},
            {"x11", "date_add(d, 1)"},
            {"x12", "date_sub(d, 1)"},
            {"x13", "add_months(d, 1)"},
            {"x14", "date(ts)"},
            {"x15", "timestamp_seconds(i)"},
            {"x16", "trunc(ts, 'MM')"},
            {"x17", "round(v)"},
            {"x18", "round(v, -1)"},
            {"x19", "-(v * w)"},
    };

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `b8_t` (\n"
                + "  `k` int NULL,\n"
                + "  `v` decimal(7, 2) NULL,\n"
                + "  `w` decimal(5, 0) NULL,\n"
                + "  `i` int NULL,\n"
                + "  `s` decimal(3, 1) NULL,\n"
                + "  `h` smallint NULL,\n"
                + "  `d` date NULL,\n"
                + "  `ts` datetime NULL\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`k`)\n"
                + "DISTRIBUTED BY HASH(`k`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static void useSpark(boolean ansi) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
    }

    private static String body(String[][] columns) {
        StringBuilder sb = new StringBuilder("select k");
        for (String[] column : columns) {
            sb.append(", ").append(column[1]).append(' ').append(column[0]);
        }
        return sb.append(" from b8_t").toString();
    }

    private static CreateViewStmt createView(String name, String select) throws Exception {
        CreateViewStmt createView = (CreateViewStmt) SqlParser.parse("CREATE VIEW " + name + " AS " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(createView, connectContext);
        GlobalStateMgr.getCurrentState().getLocalMetastore().createView(createView);
        return createView;
    }

    private static List<Expr> outputs(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    /** The stored definition, parsed by the StarRocks parser as View#getQueryStatement does, and analyzed. */
    private static List<Expr> analyzedDefinition(String definition) {
        StatementBase statement = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(statement, connectContext);
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    private static String typeofOf(String sql) {
        Expr expr = outputs(sql).get(0);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Assertions.assertTrue(expr instanceof FunctionCallExpr, ExprToSql.toSql(expr));
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, ExprToSql.toSql(expr));
        return ((StringLiteral) child).getValue();
    }

    /**
     * The type as Spark sees it: a DECIMAL is its precision and scale, without the StarRocks storage width
     * (DECIMAL32/64/128), which typeof does not show either. The width can differ between the direct query and the
     * stored definition without a Spark difference: the native CASE takes its type from the ELSE value as it was
     * before the Spark coercion cast it (ExpressionAnalyzer.visitCaseWhenExpr keeps the local elseExpr), so
     * {@code case when k = 1 then v else w end} is a DECIMAL64(7,2) in the direct query and, with the stored casts
     * to DECIMAL32(7,2), a DECIMAL32(7,2) read back (g1-green, e16; audit-b8-closure.md section 9).
     */
    private static String sparkType(Type type) {
        if (type.isDecimalV3()) {
            ScalarType decimal = (ScalarType) type;
            return "decimal(" + decimal.getScalarPrecision() + "," + decimal.getScalarScale() + ")";
        }
        return type.toSql();
    }

    /**
     * Creates the view in a Spark session with the given ANSI setting, then checks every column: its typeof read in
     * a LEGACY and an ANSI session, its type in the Spark and the StarRocks dialect, the type of the stored definition
     * analyzed again, and that the view plans (a wildcard DECIMAL raises there).
     *
     * @param expected the Spark typeof of each column, or null to compare with the direct query of the creating
     *                 session
     */
    private static void assertViewKeepsTheTypes(String name, String[][] columns, boolean expected, boolean createdAnsi)
            throws Exception {
        useSpark(createdAnsi);
        String[] direct = new String[columns.length];
        for (int c = 0; c < columns.length; c++) {
            direct[c] = typeofOf("select typeof(" + columns[c][1] + ") from b8_t");
            if (expected) {
                // the direct query is Spark's already: the view must keep it
                Assertions.assertEquals(columns[c][2], direct[c], columns[c][0] + " = " + columns[c][1]
                        + " in a direct query (ansi=" + createdAnsi + ")");
            }
        }
        List<Expr> directExprs = outputs(body(columns));
        CreateViewStmt view = createView(name, body(columns));
        String definition = view.getInlineViewDef();
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            for (int c = 0; c < columns.length; c++) {
                Assertions.assertEquals(direct[c], typeofOf("select typeof(" + columns[c][0] + ") from " + name),
                        columns[c][0] + " = " + columns[c][1] + " (view created with ansi=" + createdAnsi
                                + ", read with ansi=" + ansi + "): " + definition);
            }
        }
        for (String dialect : new String[] {"spark", "StarRocks"}) {
            connectContext.getSessionVariable().setSqlDialect(dialect);
            List<Expr> read = outputs("select * from " + name);
            List<Expr> stored = analyzedDefinition(definition);
            Assertions.assertEquals(directExprs.size(), read.size());
            Assertions.assertEquals(directExprs.size(), stored.size());
            for (int i = 1; i < directExprs.size(); i++) {
                String column = columns[i - 1][0] + " = " + columns[i - 1][1] + " in the " + dialect + " dialect";
                String type = sparkType(directExprs.get(i).getType());
                Assertions.assertEquals(type, sparkType(read.get(i).getType()), column + ": " + definition);
                Assertions.assertEquals(type, sparkType(stored.get(i).getType()),
                        column + ": " + ExprToSql.toSql(stored.get(i)));
            }
            getFragmentPlan("select * from " + name);
        }
    }

    @Test
    public void testLegacyViewHasTheSparkTypesOfTheExpectedFile() throws Exception {
        assertViewKeepsTheTypes("v_b8_legacy", V8, true, false);
    }

    @Test
    public void testAnsiViewHasTheSparkTypesOfTheExpectedFile() throws Exception {
        assertViewKeepsTheTypes("v_b8_ansi", V8, true, true);
    }

    @Test
    public void testLegacyViewKeepsTheTypesOfTheImplicitCasts() throws Exception {
        assertViewKeepsTheTypes("v_b8_more_legacy", MORE, false, false);
    }

    @Test
    public void testAnsiViewKeepsTheTypesOfTheImplicitCasts() throws Exception {
        assertViewKeepsTheTypes("v_b8_more_ansi", MORE, false, true);
    }

    @Test
    public void testDecimalRoundAndNegationHaveTheSparkTypeInADirectQuery() {
        for (boolean ansi : new boolean[] {false, true}) {
            useSpark(ansi);
            // b8/spark-expected.md e5 and e8 (on f1fix: decimal(38,1) and decimal(16,2))
            Assertions.assertEquals("decimal(7,1)", typeofOf("select typeof(round(v, 1)) from b8_t"));
            Assertions.assertEquals("decimal(7,2)", typeofOf("select typeof(-v) from b8_t"));
        }
    }

    @Test
    public void testNativeDialectKeepsItsTypes() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        // the native round of a DECIMAL is DECIMAL128(38, d), and the native unary minus keeps the native multiply
        List<Expr> exprs = outputs("select round(v, 1), -v from b8_t");
        Assertions.assertEquals("DECIMAL128(38,1)", exprs.get(0).getType().toString());
        Assertions.assertFalse(ExprToSql.toSql(exprs.get(1)).toLowerCase(Locale.ROOT).contains("negative"),
                ExprToSql.toSql(exprs.get(1)));
    }
}
