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

import com.starrocks.catalog.Function;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.CreateViewStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Phase 2 batch 13 (batch13-p0-functions.md): {@code to_json}, {@code format_number}, {@code encode} and
 * {@code map_from_entries} run on the backend functions {@code spark_*} in the Spark dialect, with the version mode
 * of the statement as a constant TINYINT (0 = Spark 3.5, 1 = Spark 4.2). Every test runs for both versions.
 *
 * <p>The error texts are the measured Spark outputs of tools/spark-compat/diff/probes/p0_functions.sql
 * (handbook/plans/active/2026-11-12-spark42-alignment/research/evidence-p0/spark-{3.5.2,4.2.0}-LEGACY.txt):
 * {@code to_json(1)} is [DATATYPE_MISMATCH.INVALID_JSON_SCHEMA] "... must be a struct, an array or a map." (3.5) /
 * "... a struct, an array, a map or a variant." (4.2); {@code format_number('1234.5', 1)} is
 * [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] "Parameter 1 requires the "NUMERIC" type" (3.5) / "The first parameter
 * requires ..." (4.2); {@code map_from_entries(array(1, 2))} is [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] "... requires
 * the "ARRAY" of pair "STRUCT" type". The values themselves are checked by the backend tests and test/sql
 * test_spark_b13_p0_functions.
 */
public class SparkP0FunctionsTest extends SparkTestBase {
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

    private static int expectedMode(String version) {
        return "4.2".equals(version) ? 1 : 0;
    }

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static FunctionCallExpr call(String sql, String expectedName, int expectedArgs) {
        Expr expr = output(sql);
        Assertions.assertTrue(expr instanceof FunctionCallExpr, sql + ": not a function call but " + expr);
        FunctionCallExpr call = (FunctionCallExpr) expr;
        Assertions.assertEquals(expectedName, call.getFunctionName().toLowerCase(), sql);
        Assertions.assertEquals(expectedArgs, call.getChildren().size(), sql + ": " + call.getChildren());
        Assertions.assertNotNull(call.getFn(), sql + ": the call is not resolved");
        return call;
    }

    /** The last argument is the constant TINYINT version mode of the statement's Spark version. */
    private static void assertVersionMode(FunctionCallExpr call, String version) {
        Expr mode = call.getChild(call.getChildren().size() - 1);
        Assertions.assertTrue(mode instanceof IntLiteral, "the version mode is not a literal: " + mode);
        Assertions.assertEquals(IntegerType.TINYINT, mode.getType());
        Assertions.assertEquals(expectedMode(version), ((IntLiteral) mode).getLongValue(), "spark_version " + version);
    }

    private static void assertDecimal128(Type type, int precision, int scale, String what) {
        Assertions.assertTrue(type.isDecimalV3(), what + " is " + type);
        Assertions.assertEquals(PrimitiveType.DECIMAL128, type.getPrimitiveType(), what + " is " + type);
        Assertions.assertEquals(precision, ((ScalarType) type).getScalarPrecision(), what + " is " + type);
        Assertions.assertEquals(scale, ((ScalarType) type).getScalarScale(), what + " is " + type);
    }

    // ------------------------------------------------ to_json ------------------------------------------------

    @Test
    public void testToJsonRunsTheSparkFunctionWithTheVersionMode() {
        for (String version : VERSIONS) {
            useVersion(version);
            for (String input : new String[] {"named_struct('a', 1, 'b', 'x')", "map('k1', 1, 'k2', 2)",
                    "array(1, 2, cast(null as int))", "array(named_struct('x', 1.5D))"}) {
                FunctionCallExpr toJson = call("select to_json(" + input + ")", "spark_to_json", 2);
                assertVersionMode(toJson, version);
                Assertions.assertTrue(toJson.getType().isStringType(), input + ": " + toJson.getType());
                Type argument = toJson.getFn().getArgs()[0];
                Assertions.assertTrue(argument.isStructType() || argument.isMapType() || argument.isArrayType(),
                        input + ": the signature argument is " + argument);
            }
        }
    }

    @Test
    public void testToJsonOptionsAreRejected() {
        for (String version : VERSIONS) {
            useVersion(version);
            // Spark applies the options (p0_to_json_options: {"ts":"2026/01/02"}); the dialect refuses them
            analyzeFail("select to_json(named_struct('ts', timestamp'2026-01-02 03:04:05'), "
                    + "map('timestampFormat', 'yyyy/MM/dd'))", "to_json options are not supported in the Spark dialect");
        }
    }

    @Test
    public void testToJsonOfAScalarIsTheSparkError() {
        useVersion("3.5");
        analyzeFail("select to_json(1)", "[DATATYPE_MISMATCH.INVALID_JSON_SCHEMA] Cannot resolve \"to_json(1)\" due "
                + "to data type mismatch: Input schema \"INT\" must be a struct, an array or a map.");
        useVersion("4.2");
        analyzeFail("select to_json(1)", "Input schema \"INT\" must be a struct, an array, a map or a variant.");
        analyzeFail("select to_json('x')", "[DATATYPE_MISMATCH.INVALID_JSON_SCHEMA]");
    }

    @Test
    public void testToJsonIsNotFoldedInTheFrontend() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            // the text depends on the Java digits of the version and on the session time zone
            assertPlanContains("select to_json(named_struct('d', 0.1D, 'ts', timestamp'2026-01-02 03:04:05'))",
                    "spark_to_json(");
        }
    }

    // --------------------------------------------- format_number ---------------------------------------------

    @Test
    public void testFormatNumberCastsTheValueToTheSparkFormatType() {
        for (String version : VERSIONS) {
            useVersion(version);
            // integers: DecimalFormat.format(long)
            for (String value : new String[] {"cast(-7 as tinyint)", "cast(30000 as smallint)", "1000000",
                    "9223372036854775807L"}) {
                FunctionCallExpr fmt = call("select format_number(" + value + ", 0)", "spark_format_number", 3);
                Assertions.assertEquals(IntegerType.BIGINT, fmt.getChild(0).getType(), value);
                Assertions.assertEquals(IntegerType.BIGINT, fmt.getFn().getArgs()[0], value);
                assertVersionMode(fmt, version);
            }
            // FLOAT: kept FLOAT, the backend widens it exactly (a FLOAT constant cast to DOUBLE is folded to 0.1)
            for (String value : new String[] {"cast(1.1 as float)", "cast(0.1 as float)", "te"}) {
                FunctionCallExpr fmt = call("select format_number(" + value + ", 3) from tall", "spark_format_number",
                        3);
                Assertions.assertTrue(fmt.getChild(0).getType().isFloat(), value + ": " + fmt.getChild(0).getType());
                Assertions.assertTrue(fmt.getFn().getArgs()[0].isFloat(), value + ": " + fmt.getFn().signatureString());
                assertVersionMode(fmt, version);
            }
            // DOUBLE: format(double); an untyped NULL is a DOUBLE
            for (String value : new String[] {"2.5D", "cast(null as double)", "null"}) {
                FunctionCallExpr fmt = call("select format_number(" + value + ", 3)", "spark_format_number", 3);
                Assertions.assertTrue(fmt.getChild(0).getType().isDouble(), value + ": " + fmt.getChild(0).getType());
                Assertions.assertTrue(fmt.getFn().getArgs()[0].isDouble(), value + ": " + fmt.getFn().signatureString());
                assertVersionMode(fmt, version);
            }
            // DECIMAL: format(BigDecimal) of the value's own digits, DECIMAL128 with the same precision and scale
            FunctionCallExpr literal = call("select format_number(cast(1.10 as decimal(10,2)), 1)",
                    "spark_format_number", 3);
            assertDecimal128(literal.getChild(0).getType(), 10, 2, "the value of decimal(10,2)");
            assertDecimal128(literal.getFn().getArgs()[0], 10, 2, "the signature of decimal(10,2)");
            FunctionCallExpr column = call("select format_number(tj, 2) from tall", "spark_format_number", 3);
            assertDecimal128(column.getChild(0).getType(), 9, 3, "the value of the decimal(9,3) column");
            assertDecimal128(column.getFn().getArgs()[0], 9, 3, "the signature of the decimal(9,3) column");
            Assertions.assertTrue(column.getChild(0) instanceof CastExpr
                    && !((CastExpr) column.getChild(0)).isImplicit(), "the DECIMAL widening is written into the SQL");
            FunctionCallExpr wide = call("select format_number(cast(12345678901234567890123456789.12345678 as "
                    + "decimal(38,8)), 3)", "spark_format_number", 3);
            assertDecimal128(wide.getFn().getArgs()[0], 38, 8, "the signature of decimal(38,8)");
        }
    }

    @Test
    public void testFormatNumberTakesAnIntOrAPattern() {
        for (String version : VERSIONS) {
            useVersion(version);
            FunctionCallExpr pattern = call("select format_number(12345.6789D, '##.##')", "spark_format_number", 3);
            Assertions.assertTrue(pattern.getChild(1).getType().isVarchar(), pattern.getChild(1).getType().toString());
            Assertions.assertTrue(pattern.getFn().getArgs()[1].isVarchar(), pattern.getFn().signatureString());
            for (String decimals : new String[] {"2", "cast(2 as smallint)", "cast(2 as tinyint)", "null",
                    "cast(null as int)"}) {
                FunctionCallExpr fmt = call("select format_number(12.5D, " + decimals + ")", "spark_format_number", 3);
                Assertions.assertEquals(IntegerType.INT, fmt.getChild(1).getType(), decimals);
                Assertions.assertEquals(IntegerType.INT, fmt.getFn().getArgs()[1], decimals);
            }
            FunctionCallExpr column = call("select format_number(tf, ta) from tall", "spark_format_number", 3);
            Assertions.assertTrue(column.getFn().getArgs()[1].isVarchar(), column.getFn().signatureString());
        }
    }

    @Test
    public void testFormatNumberRejectsANonNumericValue() {
        useVersion("3.5");
        analyzeFail("select format_number('1234.5', 1)", "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve "
                + "\"format_number(");
        analyzeFail("select format_number('1234.5', 1)", "due to data type mismatch: Parameter 1 requires the "
                + "\"NUMERIC\" type, however ");
        analyzeFail("select format_number('1234.5', 1)", "has the type \"STRING\".");
        analyzeFail("select format_number(true, 1)", "Parameter 1 requires the \"NUMERIC\" type");
        analyzeFail("select format_number(date'2026-01-01', 1)", "Parameter 1 requires the \"NUMERIC\" type");
        analyzeFail("select format_number(1.5D, true)", "Parameter 2 requires the (\"INT\" or \"STRING\") type");
        // a BIGINT or DECIMAL d is DATATYPE_MISMATCH in Spark (format_number(1234.5678, 2L) and (.., 2.7), measured on
        // 3.5.2 and 4.2.0, research/evidence-p0)
        analyzeFail("select format_number(1.5D, cast(2 as bigint))",
                "Parameter 2 requires the (\"INT\" or \"STRING\") type");
        analyzeFail("select format_number(1.5D, 2.7)", "Parameter 2 requires the (\"INT\" or \"STRING\") type");
        useVersion("4.2");
        analyzeFail("select format_number('1234.5', 1)", "The first parameter requires the \"NUMERIC\" type");
        analyzeFail("select format_number(1.5D, 1.5D)", "The second parameter requires the (\"INT\" or \"STRING\") type");
    }

    /**
     * A view stores the StarRocks SQL of the call and reads it back in the StarRocks parser: the literal arguments keep
     * their types (on l1fix2 {@code format_number(0.1D, 2)} in a view bound the DECIMAL overload with a TINYINT d and
     * the backend raised "spark_format_number expects an INT or VARCHAR second argument").
     */
    @Test
    public void testFormatNumberInAViewKeepsTheArgumentTypes() throws Exception {
        useVersion("3.5");
        String[] names = {"f", "g", "h", "p"};
        String select = "select format_number(0.1D, 2) f, format_number(cast(0.1 as float), 10) g, "
                + "format_number(7, 1) h, format_number(1.005D, '0.00') p";
        CreateViewStmt view = (CreateViewStmt) SqlParser.parse("create view b13_fmt_view as " + select,
                connectContext.getSessionVariable()).get(0);
        Analyzer.analyze(view, connectContext);
        String definition = view.getInlineViewDef();
        for (String dialect : new String[] {"spark", "StarRocks"}) {
            connectContext.getSessionVariable().setSqlDialect(dialect);
            StatementBase stored = SqlParser.parseInternal(definition, connectContext.getSessionVariable()).get(0);
            Analyzer.analyze(stored, connectContext);
            List<Expr> outputs = ((SelectRelation) ((QueryStatement) stored).getQueryRelation()).getOutputExpression();
            Type[][] expected = new Type[][] {
                    new Type[] {FloatType.DOUBLE, IntegerType.INT},
                    new Type[] {FloatType.FLOAT, IntegerType.INT},
                    new Type[] {IntegerType.BIGINT, IntegerType.INT},
                    new Type[] {FloatType.DOUBLE, null}};
            for (int i = 0; i < names.length; i++) {
                String what = names[i] + " read back in the " + dialect + " dialect: " + definition;
                Assertions.assertTrue(outputs.get(i) instanceof FunctionCallExpr, what);
                FunctionCallExpr fmt = (FunctionCallExpr) outputs.get(i);
                Assertions.assertEquals("spark_format_number", fmt.getFunctionName().toLowerCase(), what);
                Assertions.assertEquals(expected[i][0], fmt.getChild(0).getType(), what);
                Assertions.assertEquals(expected[i][0], fmt.getFn().getArgs()[0], what);
                if (expected[i][1] != null) {
                    Assertions.assertEquals(expected[i][1], fmt.getChild(1).getType(), what);
                    Assertions.assertEquals(expected[i][1], fmt.getFn().getArgs()[1], what);
                } else {
                    Assertions.assertTrue(fmt.getChild(1).getType().isVarchar(), what);
                }
                assertVersionMode(fmt, "3.5");
            }
        }
    }

    @Test
    public void testFormatNumberIsNotFoldedInTheFrontend() throws Exception {
        for (String version : VERSIONS) {
            useVersion(version);
            assertPlanContains("select format_number(0.1D, 20)", "spark_format_number(");
        }
    }

    // ------------------------------------------------ encode -------------------------------------------------

    @Test
    public void testEncodeRunsTheSparkFunctionWithTheVersionMode() {
        for (String version : VERSIONS) {
            useVersion(version);
            FunctionCallExpr encode = call("select encode('abc', 'utf-8')", "spark_encode", 3);
            assertVersionMode(encode, version);
            Assertions.assertTrue(encode.getType().isBinaryType(), encode.getType().toString());
            // encode(12, 'utf-8') is 3132 in Spark: the number is cast to a string
            FunctionCallExpr number = call("select encode(12, 'utf-8')", "spark_encode", 3);
            Assertions.assertTrue(number.getFn().getArgs()[0].isStringType(), number.getFn().signatureString());
            FunctionCallExpr column = call("select encode(ta, ta) from tall", "spark_encode", 3);
            assertVersionMode(column, version);
        }
    }

    // ------------------------------------------- map_from_entries --------------------------------------------

    @Test
    public void testMapFromEntriesDeducesTheMapType() {
        for (String version : VERSIONS) {
            useVersion(version);
            FunctionCallExpr named = call("select map_from_entries(array(named_struct('k', 'x', 'v', 1), "
                    + "named_struct('k', 'y', 'v', 2)))", "spark_map_from_entries", 1);
            Assertions.assertTrue(named.getType() instanceof MapType, named.getType().toString());
            MapType map = (MapType) named.getType();
            Assertions.assertTrue(map.getKeyType().isStringType(), map.toString());
            Assertions.assertTrue(map.getValueType().isIntegerType(), map.toString());

            FunctionCallExpr positional = call("select map_from_entries(array(struct(1, array(1, 2))))",
                    "spark_map_from_entries", 1);
            MapType nested = (MapType) positional.getType();
            Assertions.assertTrue(nested.getKeyType().isIntegerType(), nested.toString());
            Assertions.assertTrue(nested.getValueType().isArrayType(), nested.toString());
        }
    }

    @Test
    public void testMapFromEntriesRejectsAnArrayThatIsNotOfPairs() {
        for (String version : VERSIONS) {
            useVersion(version);
            analyzeFail("select map_from_entries(array(1, 2))",
                    "[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"map_from_entries\" due to data type "
                            + "mismatch: Parameter 1 requires the \"ARRAY\" of pair \"STRUCT\" type");
            analyzeFail("select map_from_entries(array(struct(1, 2, 3)))",
                    "requires the \"ARRAY\" of pair \"STRUCT\" type");
            // not an array at all: no signature of spark_map_from_entries matches
            analyzeFail("select map_from_entries(named_struct('k', 1, 'v', 2))", "map_from_entries");
        }
    }

    // ------------------------------------------- the default dialect -------------------------------------------

    @Test
    public void testTheDefaultDialectKeepsItsFunctions() {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        Expr toJson = output("select to_json(named_struct('a', 1))");
        Assertions.assertTrue(toJson instanceof FunctionCallExpr, toJson.toString());
        Assertions.assertEquals("to_json", ((FunctionCallExpr) toJson).getFunctionName().toLowerCase());
        Assertions.assertTrue(toJson.getType().isJsonType(), "the StarRocks to_json returns JSON: " + toJson.getType());
        Function fn = ((FunctionCallExpr) toJson).getFn();
        Assertions.assertEquals(1, fn.getNumArgs(), fn.signatureString());
    }
}
