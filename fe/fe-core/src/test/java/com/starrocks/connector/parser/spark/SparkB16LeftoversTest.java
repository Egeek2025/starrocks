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

import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.rewrite.ScalarOperatorFunctions;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.ArrayType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Phase 2 batch 16 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/batch16-leftovers.md, audit-b16.md):
 * the leftovers of batch 15, in the Spark dialect only. The expected values are the measured Spark 3.5.2 and 4.2.0
 * outputs of tools/spark-compat/diff/probes/b16_leftovers.sql (research/evidence-b16/spark-{3.5,4.2}-LEGACY.txt); the
 * values themselves are checked by the backend tests and test/sql test_spark_b16_leftovers, here the analysis.
 * <ul>
 *   <li>1.1 a FLOAT/DOUBLE -x runs negative() (the native (-1) * x turns a zero into +0.0); a FLOAT/DOUBLE product
 *   keeps the native multiplication (second round, audit-b16.md 4.1);</li>
 *   <li>1.2 a view created in the Spark dialect stores its literals with their types (SparkViewDefinitions);</li>
 *   <li>1.3 map() and map_from_arrays run spark_map_from_arrays with the key checks; size(map(...)) and
 *   size(array(...)) of a constructor are the element count, as Spark's optimizer makes them;</li>
 *   <li>1.4 a CAST of an ARRAY, MAP or STRUCT to STRING runs spark_complex_to_string.</li>
 * </ul>
 */
public class SparkB16LeftoversTest extends SparkTestBase {
    private static final String[] VERSIONS = {"3.5", "4.2"};

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void resetSession() {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion("3.5");
    }

    private static void useVersion(String version) {
        connectContext.getSessionVariable().setSqlDialect("spark");
        connectContext.getSessionVariable().setSparkVersion(version);
    }

    private static List<Expr> outputs(StatementBase statement) {
        return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression();
    }

    private static Expr output(String sql) {
        return outputs(analyzeSuccess(sql)).get(0);
    }

    private static List<FunctionCallExpr> calls(Expr root, String name) {
        List<Expr> found = new ArrayList<>();
        root.collectAll((Expr e) -> e instanceof FunctionCallExpr
                && name.equals(((FunctionCallExpr) e).getFunctionName().toLowerCase(Locale.ROOT)), found);
        List<FunctionCallExpr> result = new ArrayList<>();
        found.forEach(e -> result.add((FunctionCallExpr) e));
        return result;
    }

    private static FunctionCallExpr onlyCall(Expr root, String name, String what) {
        List<FunctionCallExpr> found = calls(root, name);
        Assertions.assertEquals(1, found.size(), what + ": " + name + " in " + ExprToSql.toSql(root));
        Assertions.assertNotNull(found.get(0).getFn(), what + ": " + name + " is not resolved");
        return found.get(0);
    }

    private static int versionMode(String version) {
        return "4.2".equals(version) ? 1 : 0;
    }

    // ------------------------------------------------ 1.1 negative zero ------------------------------------------------

    /**
     * b16_nz_neg, b16_nz_neg_of_neg, b16_nz_float: Spark's UnaryMinus negates, so {@code -f} of a 0.0 column is -0.0;
     * the native {@code (-1) * f} is +0.0. The negation runs the native negative(DOUBLE) and keeps the DOUBLE type
     * the native operator had (a FLOAT operand is widened as before).
     *
     * <p>The guard of the second round (audit-b16.md 4.1): a FLOAT/DOUBLE product of a column keeps the native
     * multiplication. Its +0.0 for {@code f * -1} of a 0.0 column is a documented difference (b16_nz_mul is -0.0 in
     * Spark): the IEEE spark_multiply of the first round made a 288M row query 12.8% slower.
     */
    @Test
    public void testFloatingNegationKeepsTheSignAndProductsStayNative() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            for (String sql : new String[] {"select tf * -1 from tall", "select -1 * tf from tall",
                    "select tf * -1.0D from tall", "select tf * -0.0D from tall", "select te * -1 from tall",
                    "select cast(tf as float) * -1 from tall", "select tf * te from tall", "select tc * tf from tall",
                    "select tf * 0.0D * -1 from tall"}) {
                Expr expr = output(sql);
                // batch 18 (M3/S1): a FLOAT times an INT is a FLOAT product in Spark without ANSI (the default of 3.5),
                // a DOUBLE one with ANSI (the default of 4.2); the product itself stays the native multiplication
                boolean floatProduct = sql.contains("te * -1") || sql.contains("as float) * -1");
                Assertions.assertEquals(floatProduct && "3.5".equals(version) ? FloatType.FLOAT : FloatType.DOUBLE,
                        expr.getType(), version + " " + sql);
                Assertions.assertTrue(calls(expr, "spark_multiply").isEmpty(), version + " " + sql + ": "
                        + ExprToSql.toSql(expr));
                List<Expr> products = new ArrayList<>();
                expr.collectAll((Expr e) -> e instanceof ArithmeticExpr
                        && ((ArithmeticExpr) e).getOp() == ArithmeticExpr.Operator.MULTIPLY, products);
                Assertions.assertFalse(products.isEmpty(), sql + ": " + ExprToSql.toSql(expr));
            }
            // (-f) * 0 and (-f) / 3: the negation is negative(), the product native, the division spark_divide
            Expr product = output("select (-tf) * 0 from tall");
            onlyCall(product, "negative", "(-f) * 0");
            Assertions.assertTrue(calls(product, "spark_multiply").isEmpty(), ExprToSql.toSql(product));
            Expr quotient = output("select (-tf) / 3 from tall");
            onlyCall(quotient, "negative", "(-f) / 3");
            onlyCall(quotient, "spark_divide", "(-f) / 3");
            for (String sql : new String[] {"select -tf from tall", "select -te from tall", "select -(-tf) from tall"}) {
                Expr expr = output(sql);
                // batch 18 (M3/S1): -te is the FLOAT negation, narrowed by spark_double_to_float
                Assertions.assertEquals(sql.contains("-te") ? FloatType.FLOAT : FloatType.DOUBLE, expr.getType(), sql);
                Assertions.assertFalse(calls(expr, "negative").isEmpty(), sql + ": " + ExprToSql.toSql(expr));
                Assertions.assertTrue(calls(expr, "spark_multiply").isEmpty(), sql);
            }
            String plan = getFragmentPlan("select tf * -1, -tf from tall");
            Assertions.assertTrue(plan.contains("negative("), plan);
            Assertions.assertFalse(plan.contains("spark_multiply("), plan);
        }
    }

    /** The guards: integral, DECIMAL and constant products keep their own paths. */
    @Test
    public void testOtherProductsKeepTheirPaths() {
        for (String version : VERSIONS) {
            useVersion(version);
            // two constants: the planner folds the native product with the sign (b16_nz_const)
            Expr constant = output("select 0.0D * -1");
            Assertions.assertTrue(constant instanceof ArithmeticExpr, ExprToSql.toSql(constant));
            // a negated constant is folded before the rewrite or keeps the (-1) * c the planner folds: no call
            Expr negated = output("select -0.0D");
            Assertions.assertTrue(calls(negated, "negative").isEmpty() && calls(negated, "spark_multiply").isEmpty(),
                    ExprToSql.toSql(negated));
            Assertions.assertEquals(FloatType.DOUBLE, negated.getType(), ExprToSql.toSql(negated));
            // an integral product is the INT spark_multiply of batch 3
            FunctionCallExpr integral = onlyCall(output("select tc * 2 from tall"), "spark_multiply", "tc * 2");
            Assertions.assertEquals(IntegerType.INT, integral.getType());
            // a DECIMAL product keeps the DECIMAL path (b16_nz_decimal agrees already)
            Assertions.assertTrue(output("select tj * -1 from tall").getType().isDecimalV3());
            Assertions.assertTrue(calls(output("select -tj from tall"), "spark_multiply").isEmpty());
            // an integral negation is spark_negate
            onlyCall(output("select -tc from tall"), "spark_negate", "-tc");
        }
    }

    /**
     * A product of two constants keeps the native operator, which the planner folds with the IEEE product of
     * ScalarOperatorFunctions.multiplyDouble (b16_nz_const: 0.0D * -1 is -0.0 in Spark). The guard of that fold.
     */
    @Test
    public void testConstantFloatingProductFoldsWithTheSign() {
        ConstantOperator negativeZero = ScalarOperatorFunctions.multiplyDouble(ConstantOperator.createDouble(0.0D),
                ConstantOperator.createDouble(-1.0D));
        Assertions.assertEquals(Double.doubleToRawLongBits(-0.0D), Double.doubleToRawLongBits(negativeZero.getDouble()));
        ConstantOperator positiveZero = ScalarOperatorFunctions.multiplyDouble(ConstantOperator.createDouble(-0.0D),
                ConstantOperator.createDouble(-2.0D));
        Assertions.assertEquals(0L, Double.doubleToRawLongBits(positiveZero.getDouble()));
        for (String version : VERSIONS) {
            useVersion(version);
            Expr constant = output("select 0.0D * -1");
            Assertions.assertTrue(constant instanceof ArithmeticExpr, ExprToSql.toSql(constant));
        }
    }

    // ------------------------------------------------ 1.4 complex CAST to STRING ------------------------------------

    /**
     * b16_cs_*: Spark casts an ARRAY, a MAP or a STRUCT to STRING ("[1, 2, 3]", "{a -> 1}", "{1, x}"); the native cast
     * rejects it ("Invalid type cast from array&lt;int(11)&gt; to varchar(65533)"). The cast runs
     * spark_complex_to_string(x, version_mode), VARCHAR, also nested, from a column, as TRY_CAST and in concat.
     */
    @Test
    public void testComplexCastToStringRunsTheSparkFunction() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            for (String sql : new String[] {"select cast(array(1, 2, 3) as string)",
                    "select cast(array(1.0D, -0.0D, 1e20D) as string)", "select cast(map('a', 1, 'b', 2) as string)",
                    "select cast(named_struct('a', 1, 'b', 'x') as string)",
                    "select cast(array(array(1, 2), array(3)) as string)",
                    "select cast(array(map('a', 1)) as string)", "select cast(array(named_struct('x', 1)) as string)",
                    "select cast(array(tc, tg) as string) from tall", "select cast(map(ta, tf) as string) from tall",
                    "select cast(named_struct('f', tf) as string) from tall",
                    "select cast(cast(null as array<int>) as string)", "select try_cast(array(1) as string)",
                    "select cast(array(1) as varchar(3))",
                    "select concat('x', cast(array(1) as string))"}) {
                Expr expr = output(sql);
                Assertions.assertTrue(expr.getType().isStringType(), sql + " is " + expr.getType());
                FunctionCallExpr call = onlyCall(expr, "spark_complex_to_string", version + " " + sql);
                Assertions.assertEquals(2, call.getChildren().size(), sql);
                Expr mode = call.getChild(1);
                Assertions.assertTrue(mode instanceof IntLiteral, sql);
                Assertions.assertEquals(versionMode(version), ((IntLiteral) mode).getLongValue(), sql);
                Assertions.assertEquals(IntegerType.TINYINT, mode.getType(), sql);
            }
            assertPlanContains("select cast(array(tf) as string) from tall", "spark_complex_to_string(");
            // the scalar casts keep their functions
            Assertions.assertTrue(calls(output("select cast(1.5D as string)"), "spark_complex_to_string").isEmpty());
            onlyCall(output("select cast(tf as string) from tall"), "spark_double_to_string", "cast(tf as string)");
        }
    }

    /** The default dialect keeps the native cast, which rejects the complex source. */
    @Test
    public void testTheDefaultDialectKeepsTheNativeComplexCast() {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            analyzeSuccess("select cast([1, 2] as string)");
            Assertions.fail("the native cast of an array to a string is expected to fail");
        } catch (Exception e) {
            Assertions.assertTrue(e.getMessage().contains("Invalid type cast"), e.getMessage());
        }
    }

    // ------------------------------------------------ 1.3 map() and map_from_arrays ------------------------------------

    /**
     * b16_map_int_dup, b16_mfa_int_dup, b16_map_column_dup: Spark's map() and map_from_arrays raise DUPLICATED_MAP_KEY
     * at the later key (and NULL_MAP_KEY), the native constructor and map_from_arrays keep the last value. Both run
     * spark_map_from_arrays(ARRAY<k>, ARRAY<v>, version_mode, constant_map); constant_map is true only for a map() of
     * constants (Spark 4.2 folds it with its -0.0 keys normalized, b16_map_literal_key).
     */
    @Test
    public void testMapAndMapFromArraysRunTheSparkFunction() {
        for (String version : VERSIONS) {
            useVersion(version);
            assertSparkMap("select map(1, 'a', 1, 'b')", version, true, IntegerType.INT);
            assertSparkMap("select map(-0.0D, 1)", version, true, FloatType.DOUBLE);
            assertSparkMap("select map(tc, 'a', 0, 'b') from tall", version, false, IntegerType.INT);
            assertSparkMap("select map(tf, 1, 0.0D, 2) from tall", version, false, FloatType.DOUBLE);
            assertSparkMap("select map(-0.0D, tc) from tall", version, false, FloatType.DOUBLE);
            assertSparkMap("select map_from_arrays(array(1, 1), array('a', 'b'))", version, false, IntegerType.INT);
            assertSparkMap("select map_from_arrays(array(tf), array(1)) from tall", version, false, FloatType.DOUBLE);
            // the constructor keeps the native key and value types, written as the types of the two arrays
            FunctionCallExpr call = onlyCall(output("select map('a', 1, 'b', 2)"), "spark_map_from_arrays", "map");
            Assertions.assertTrue(call.getChild(0) instanceof ArrayExpr);
            Assertions.assertTrue(call.getChild(1) instanceof ArrayExpr);
            Assertions.assertEquals(2, call.getChild(0).getChildren().size());
            // an empty map has no key to check
            Assertions.assertTrue(output("select map()") instanceof MapExpr);
            // nested and under map functions
            Assertions.assertEquals(2, calls(output("select map(1, map(2, 3))"), "spark_map_from_arrays").size());
            Assertions.assertTrue(output("select map_keys(map(-0.0D, 1))").getType() instanceof ArrayType);
        }
    }

    /**
     * Spark's optimizer (SimplifyExtractValueOps) turns the subscript of a map(...) constructor with a non-constant
     * key or value into CaseKeyWhen and builds no map: map(g, 'a', 0, 'b')[0] is 'a' for g = 0, a NULL key of a
     * column matches nothing, and 3.5.2 and 4.2.0 agree (b16_mget_*, audit-b16.md 4.5). A map of constants is folded
     * first and raises, element_at / try_element_at, map_from_arrays and a map read through a subquery column build
     * the map (b16_mget_const_*, b16_mget_element_at, b16_mget_try_element_at; b16_mget_subquery is a documented
     * difference).
     */
    @Test
    public void testTheLookupOfAConstructorIsACase() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            for (String sql : new String[] {"select map(tc, 'a', 0, 'b')[0] from tall",
                    "select map(0, 'a', tc, 'b')[tc] from tall", "select map(tf, 'a', 0.0D, 'b')[-0.0D] from tall",
                    "select map(1, tc, 1, 2)[1] from tall"}) {
                Expr expr = output(sql);
                Assertions.assertTrue(expr instanceof CaseExpr, version + " " + sql + ": " + ExprToSql.toSql(expr));
                Assertions.assertTrue(calls(expr, "spark_map_from_arrays").isEmpty(), sql);
                // two WHEN / THEN pairs and the typed NULL of ELSE
                Assertions.assertFalse(((CaseExpr) expr).hasCaseExpr(), sql);
                Assertions.assertEquals(5, expr.getChildren().size(), sql);
            }
            Assertions.assertEquals(FloatType.DOUBLE, output("select map(tc, 1, 0, 2.5D)[0] from tall").getType());
            // the lookup key gets the key type of the map: the comparisons are BIGINT
            Expr widened = output("select map(cast(tc as bigint), 'a')[1] from tall");
            Assertions.assertTrue(widened instanceof CaseExpr, ExprToSql.toSql(widened));
            Assertions.assertEquals(IntegerType.BIGINT, widened.getChild(0).getChild(0).getType());
            // the forms that build the map
            for (String sql : new String[] {"select map(1, 'a', 1, 'b')[tc] from tall",
                    "select map(1, 'a', 1, 'b')[1]",
                    "select element_at(map(tc, 'a', 0, 'b'), 0) from tall",
                    "select try_element_at(map(tc, 'a', 0, 'b'), 0) from tall",
                    "select map_from_arrays(array(tc, 0), array('a', 'b'))[0] from tall",
                    "select m[0] from (select map(tc, 'a', 0, 'b') m from tall) t"}) {
                Expr expr = output(sql);
                Assertions.assertFalse(expr instanceof CaseExpr, version + " " + sql + ": " + ExprToSql.toSql(expr));
                if (!sql.contains("from (")) {
                    Assertions.assertEquals(1, calls(expr, "spark_map_from_arrays").size(), sql);
                }
            }
            // a nested constructor: the outer lookup is a CASE whose values are the inner maps, which are built
            Expr nested = output("select map(tc, map(tc, 1, 0, 2), 0, map(0, 3))[0][0] from tall");
            Assertions.assertTrue(nested.getChild(0) instanceof CaseExpr, ExprToSql.toSql(nested));
            Assertions.assertEquals(2, calls(nested, "spark_map_from_arrays").size(), ExprToSql.toSql(nested));
            // a view stores the CASE and reads it back in every session
            String definition = viewDefinition("create view b16_mget_" + version.replace(".", "")
                    + " as select map(tc, 'a', 0, 'b')[0] v from tall");
            Assertions.assertFalse(definition.contains("spark_map_from_arrays"), definition);
            Assertions.assertTrue(definition.contains("CASE"), definition);
            for (String reader : new String[] {"3.5", "4.2", "StarRocks"}) {
                Assertions.assertTrue(readBack(definition, reader).get(0).getType().isStringType(), reader);
            }
            useVersion(version);
        }
    }

    private static void assertSparkMap(String sql, String version, boolean constant, Type keyType) {
        Expr expr = output(sql);
        FunctionCallExpr call = onlyCall(expr, "spark_map_from_arrays", version + " " + sql);
        Assertions.assertEquals(4, call.getChildren().size(), sql);
        Assertions.assertTrue(call.getType() instanceof MapType, sql + " is " + call.getType());
        Assertions.assertEquals(keyType, ((MapType) call.getType()).getKeyType(), sql);
        Expr mode = call.getChild(2);
        Assertions.assertTrue(mode instanceof IntLiteral, sql);
        Assertions.assertEquals(versionMode(version), ((IntLiteral) mode).getLongValue(), sql);
        Assertions.assertTrue(call.getChild(3) instanceof BoolLiteral, sql);
        Assertions.assertEquals(constant, ((BoolLiteral) call.getChild(3)).getValue(), sql);
    }

    /**
     * Spark's optimizer replaces size() / cardinality() of an array(...) or map(...) constructor by its element count
     * without building it: size(map(f, 1, f, 2)) is 2 although the key repeats, size(map(cast(null as int), 1)) is 1
     * (scratch probes of audit-b16.md 4.3, 3.5.2 and 4.2.0). size() of any other value is the call of batch 5.
     */
    @Test
    public void testSizeOfAConstructorIsTheElementCount() {
        for (String version : VERSIONS) {
            useVersion(version);
            String[][] cases = { {"select size(map(tf, 1, tf, 2)) from tall", "2"},
                    {"select size(map(0.0D, 1, -0.0D, 2))", "2"}, {"select cardinality(map(1, 'a', 1, 'b'))", "2"},
                    {"select size(map(cast(null as int), 1))", "1"}, {"select size(array(tc, tc, tc)) from tall", "3"},
                    {"select size(array())", "0"} };
            for (String[] c : cases) {
                Expr expr = output(c[0]);
                Assertions.assertTrue(expr instanceof IntLiteral, c[0] + ": " + ExprToSql.toSql(expr));
                Assertions.assertEquals(Long.parseLong(c[1]), ((IntLiteral) expr).getLongValue(), c[0]);
                Assertions.assertEquals(IntegerType.INT, expr.getType(), c[0]);
            }
            Assertions.assertFalse(output("select size(map_from_arrays(array(1), array(2)))") instanceof IntLiteral);
            Assertions.assertFalse(output("select size(c2) from test_array") instanceof IntLiteral);
        }
    }

    /** The default dialect keeps the native map constructor and map_from_arrays. */
    @Test
    public void testTheDefaultDialectKeepsTheNativeMap() {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        Assertions.assertTrue(output("select map(1, 'a', 1, 'b')") instanceof MapExpr);
        Expr fromArrays = output("select map_from_arrays([1, 1], ['a', 'b'])");
        Assertions.assertFalse(calls(fromArrays, "map_from_arrays").isEmpty(), ExprToSql.toSql(fromArrays));
        Assertions.assertTrue(calls(fromArrays, "spark_map_from_arrays").isEmpty());
    }

    // ------------------------------------------------ 1.2 literals of a view ------------------------------------------

    // the select of research/evidence-b16/sr-n1fix2-view-literals.txt, one column per literal kind of the table in 1.2
    private static final String VIEW_SELECT = "select 1e20D a, 0.1D b, -0.0D c, 1 d, date'2026-01-02' e, "
            + "timestamp'2026-01-02 03:04:05' f, 1.5BD g, 100000000000L h, 10Y i, 10S j, 1.5F k, 'x' l, true m, "
            + "coalesce(1e20D, 0D) n, if(true, 1e20D, 0D) o, case when true then 0.1D end p, abs(-0.0D) q, "
            + "array(1e20D)[0] r, 1.0 s, if(true, 1, 2) t, case when true then 10S else 20S end u, "
            + "named_struct('i', 1, 'x', 1e20D, 'dt', date'2026-01-02') v, timestamp'2026-01-02 03:04:05.123' w, "
            + "coalesce(1, 2) x";

    /**
     * 1.2: every column of a view created in the Spark dialect reads back with the type of the query, in a Spark 3.5,
     * a Spark 4.2 and a StarRocks session; on n1fix2 the DOUBLE columns read back as DECIMAL, the INT and SMALLINT as
     * TINYINT, the FLOAT as DECIMAL(2,1), the DATE and TIMESTAMP as STRING.
     */
    @Test
    public void testViewLiteralsKeepTheirTypes() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            List<Expr> direct = outputs(analyzeSuccess(VIEW_SELECT));
            String definition = viewDefinition("create view b16_literals as " + VIEW_SELECT);
            Assertions.assertTrue(definition.contains("CAST('1.0E20' AS DOUBLE)"), definition);
            Assertions.assertTrue(definition.contains("CAST('0.0' AS DOUBLE)"), definition);
            Assertions.assertTrue(definition.contains("CAST('1.5' AS FLOAT)"), definition);
            Assertions.assertTrue(definition.contains("CAST(1 AS INT)"), definition);
            Assertions.assertTrue(definition.contains("CAST(10 AS SMALLINT)"), definition);
            Assertions.assertTrue(definition.contains("DATE '2026-01-02'"), definition);
            Assertions.assertTrue(definition.contains("DATETIME '2026-01-02 03:04:05'"), definition);
            for (String reader : new String[] {"3.5", "4.2", "StarRocks"}) {
                List<Expr> read = readBack(definition, reader);
                Assertions.assertEquals(direct.size(), read.size(), definition);
                for (int i = 0; i < direct.size(); i++) {
                    String what = "column " + i + " created in " + version + ", read in " + reader + ": " + definition;
                    if (direct.get(i).getType().isStringType()) {
                        // a string literal reads back as a string (the length of the VARCHAR may differ)
                        Assertions.assertTrue(read.get(i).getType().isStringType(), what);
                    } else {
                        Assertions.assertEquals(direct.get(i).getType(), read.get(i).getType(), what);
                    }
                }
                Assertions.assertEquals(FloatType.DOUBLE, read.get(0).getType());
                Assertions.assertEquals(IntegerType.INT, read.get(3).getType());
                Assertions.assertEquals(DateType.DATE, read.get(4).getType());
                Assertions.assertEquals(DateType.DATETIME, read.get(5).getType());
                Assertions.assertEquals(IntegerType.SMALLINT, read.get(9).getType());
                Assertions.assertEquals(FloatType.FLOAT, read.get(10).getType());
                Assertions.assertEquals(IntegerType.INT, read.get(19).getType());
                StructType struct = (StructType) read.get(21).getType();
                Assertions.assertEquals(IntegerType.INT, struct.getField(0).getType(), definition);
                Assertions.assertEquals(FloatType.DOUBLE, struct.getField(1).getType(), definition);
                Assertions.assertEquals(DateType.DATE, struct.getField(2).getType(), definition);
            }
            useVersion(version);
        }
    }

    /**
     * The literals that must stay literals are printed as they were: the ordinals of GROUP BY / ORDER BY and the
     * integer arguments of a function (the scale of round, the offset of lag); the views read back.
     */
    @Test
    public void testViewKeepsOrdinalsAndIntegerArguments() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            String grouped = viewDefinition("create view b16_ordinals as select tc, round(tf, 2) r, count(*) n "
                    + "from tall group by 1, 2 order by 1");
            Assertions.assertFalse(grouped.contains("GROUP BY CAST("), grouped);
            Assertions.assertFalse(grouped.contains("ORDER BY CAST("), grouped);
            String window = viewDefinition("create view b16_window as select tc, lag(tc, 1) over (order by tc) l "
                    + "from tall");
            for (String reader : new String[] {"3.5", "StarRocks"}) {
                Assertions.assertEquals(3, readBack(grouped, reader).size(), grouped);
                Assertions.assertEquals(2, readBack(window, reader).size(), window);
            }
            useVersion(version);
        }
    }

    /**
     * The functions of this batch in a view read back with their version mode and their types: negative,
     * spark_map_from_arrays and spark_complex_to_string; the FLOAT/DOUBLE product stays the native one.
     */
    @Test
    public void testBatchFunctionsInAView() throws Exception {
        String select = "select tf * -1 a, -tf b, map(tf, 1, 0.0D, 2) c, map(-0.0D, 1) d, "
                + "map_from_arrays(array(tf), array(1)) e, cast(array(tf, 1e20D) as string) f, "
                + "cast(map('k', tf) as string) g from tall";
        for (String version : VERSIONS) {
            useVersion(version);
            List<Expr> direct = outputs(analyzeSuccess(select));
            String definition = viewDefinition("create view b16_functions as " + select);
            for (String reader : new String[] {"3.5", "4.2", "StarRocks"}) {
                List<Expr> read = readBack(definition, reader);
                String what = "created in " + version + ", read in " + reader + ": " + definition;
                for (int i = 0; i < direct.size(); i++) {
                    Assertions.assertEquals(direct.get(i).getType(), read.get(i).getType(), what + " column " + i);
                }
                Assertions.assertTrue(calls(read.get(0), "spark_multiply").isEmpty(), what);
                onlyCall(read.get(1), "negative", what);
                for (int i = 2; i <= 4; i++) {
                    FunctionCallExpr map = onlyCall(read.get(i), "spark_map_from_arrays", what);
                    Assertions.assertEquals(versionMode(version), ((IntLiteral) map.getChild(2)).getLongValue(), what);
                    Assertions.assertEquals(i == 3, ((BoolLiteral) map.getChild(3)).getValue(), what + " column " + i);
                }
                for (int i = 5; i <= 6; i++) {
                    FunctionCallExpr string = onlyCall(read.get(i), "spark_complex_to_string", what);
                    Assertions.assertEquals(versionMode(version), ((IntLiteral) string.getChild(1)).getLongValue(), what);
                }
            }
            useVersion(version);
        }
    }

    /** A view created in the default dialect keeps the native SQL: no literal is typed. */
    @Test
    public void testTheDefaultDialectViewKeepsItsText() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        String definition = viewDefinition("create view b16_native as select 1.5e0 a, 1 b, date'2026-01-02' c");
        Assertions.assertFalse(definition.contains("CAST("), definition);
        Assertions.assertFalse(definition.contains("DATE '"), definition);
    }

    private static String viewDefinition(String createView) throws Exception {
        CreateViewStmt view = (CreateViewStmt) SqlParser.parse(createView, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(view, connectContext);
        return view.getInlineViewDef();
    }

    private static List<Expr> readBack(String definition, String reader) {
        if (reader.equals("StarRocks")) {
            connectContext.getSessionVariable().setSqlDialect("StarRocks");
        } else {
            useVersion(reader);
        }
        StatementBase stored = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(stored, connectContext);
        return outputs(stored);
    }
}
