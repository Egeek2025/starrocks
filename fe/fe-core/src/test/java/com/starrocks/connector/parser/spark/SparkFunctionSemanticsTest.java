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

import com.starrocks.connector.parser.spark.function.SparkFunctionCatalog;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pins the class B functions of the Spark dialect: the functions whose StarRocks counterpart of the same name has a
 * different result. Every entry is either rewritten onto existing StarRocks functions, rejected with a reason, or
 * accepted with the remaining difference written in the reconciliation report.
 */
public class SparkFunctionSemanticsTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static Expr analyzedItem(String sql) {
        StatementBase stmt = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) stmt).getQueryRelation();
        return relation.getSelectList().getItems().get(0).getExpr();
    }

    private static void assertDecimalType(Type type, int precision, int scale) {
        Assertions.assertTrue(type.isDecimalV3(), type.toSql());
        Assertions.assertEquals(precision, type.getPrecision(), type.toSql());
        Assertions.assertEquals(scale, ((ScalarType) type).getScalarScale(), type.toSql());
    }

    private static void withDefaultDialect(Runnable action) {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            action.run();
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @Test
    public void testDatabaseKeepsWorkingInASparkSession() throws Exception {
        // database() is a StarRocks-only function (Spark 3.5 has current_database only) implemented as an
        // information function, which the Spark grammar would build as an unresolvable plain call. Every mysql
        // client sends SELECT DATABASE() after USE, so the name must survive the dialect.
        analyzeSuccess("select database()");
        analyzeSuccess("select current_database()");
        // with an argument it is not the information function, and an unknown function stays rejected
        analyzeFail("select database(1)", "database");
    }

    @Test
    public void testSeededRandomIsRejected() throws Exception {
        // StarRocks rand() has no seed: the unseeded form is the same double, the seeded sequence cannot be repeated
        analyzeFail("select rand(1)", "rand(seed)");
        analyzeFail("select random(42)", "random(seed)");
        analyzeSuccess("select rand()");
        analyzeSuccess("select random()");
    }

    @Test
    public void testCountOfSeveralArguments() throws Exception {
        // Spark count(a, b) counts the rows where both are not NULL, StarRocks count(a, b) is not a function
        assertPlanContains("select count(v1, v2) from t0", "count", "if(");
        assertPlanContains("select count(v1, v2, v3) from t0", "count", "if(");
        analyzeSuccess("select count(v1) from t0");
        analyzeSuccess("select count(distinct v1, v2) from t0");
    }

    @Test
    public void testArrayContainsNullSemantics() throws Exception {
        // Spark: NULL array or NULL value -> NULL; not found and the array has a NULL -> NULL; else false
        assertPlanContains("select array_contains(c2, 1) from test_array", "array_contains", "array_filter");
        analyzeSuccess("select array_contains(c2, null) from test_array");
        analyzeSuccess("select array_contains(cast(null as array<int>), 1) from test_array");
        // a NULL search value finds the NULL element in StarRocks, Spark returns NULL
        analyzeSuccess("select array_position(c2, null) from test_array");
        assertPlanContains("select array_position(c2, 1) from test_array", "array_position");
    }

    @Test
    public void testPaddingFunctions() throws Exception {
        // the missing padding defaults to a space, and a negative length is an empty string in Spark
        assertPlanContains("select lpad(ta, tc) from tall", "lpad", "if(");
        assertPlanContains("select rpad(ta, tc, 'xy') from tall", "rpad", "if(");
        analyzeSuccess("select lpad(ta, -1, 'x') from tall");
        analyzeSuccess("select rpad(ta, 0, 'x') from tall");
    }

    @Test
    public void testSplitPartBoundaries() throws Exception {
        // a part number of 0 is Spark's [INVALID_INDEX_OF_ZERO] (measured ansi_an_71,
        // tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 128); the function is still rejected, only
        // the error class is Spark's
        analyzeFail("select split_part(ta, ',', 0) from tall", "[INVALID_INDEX_OF_ZERO]");
        // a part number computed per row is not rejected: the backend returns NULL for a row whose part is 0
        // rather than failing the whole query, since an unselected CASE/IF branch would fail with it
        assertPlanContains("select split_part(ta, ',', tc) from tall", "spark_split_part");
        // NULL arguments and an empty delimiter are handled by the backend function: Spark returns NULL for a
        // NULL argument and does not split on an empty delimiter, while StarRocks returns an empty string
        assertPlanContains("select split_part(ta, ',', 2) from tall", "spark_split_part");
        assertPlanContains("select split_part(ta, '', 2) from tall", "spark_split_part");
        analyzeSuccess("select split_part(ta, ',', -1) from tall");
    }

    @Test
    public void testToBinaryFormats() throws Exception {
        assertPlanContains("select to_binary(ta, 'hex') from tall", "hex");
        assertPlanContains("select to_binary(ta, 'utf-8') from tall", "utf8");
        assertPlanContains("select to_binary(ta, 'UTF8') from tall", "utf8");
        assertPlanContains("select to_binary(ta, 'base64') from tall", "encode64");
        analyzeSuccess("select to_binary(ta) from tall");
        analyzeFail("select to_binary(ta, 'bogus') from tall", "to_binary format");
    }

    @Test
    public void testFunctionsRejectedForASilentDifference() throws Exception {
        // capitalizes after '-' and '_' in StarRocks, only after whitespace in Spark
        analyzeFail("select initcap(ta) from tall", "whitespace");
        // no common element plus a NULL element is NULL in Spark, false in StarRocks
        analyzeFail("select arrays_overlap(c2, c2) from test_array", "NULL");
        // the struct field names differ: 0, 1, ... in Spark, col1, col2, ... in StarRocks
        analyzeFail("select arrays_zip(c2, c2) from test_array", "col1");
    }

    @Test
    public void testGetJsonObjectIsPassedThrough() throws Exception {
        // scalar values agree; a nested object or array is re-serialized with spaces in StarRocks, which is
        // accepted and documented rather than rejecting a function called 162,458 times (plan item #20)
        Assertions.assertFalse(SparkFunctionCatalog.isUnsupported("get_json_object"));
        assertPlanContains("select get_json_object(ta, '$.a') from tall", "get_json_object");
    }

    @Test
    public void testAcceptedFunctionsKeepStarRocksSemantics() throws Exception {
        // hex of an integer, a string and a binary is the same uppercase byte string in both dialects
        assertPlanContains("select hex(v1) from t0", "hex");
        analyzeSuccess("select hex(ta), hex(tk) from tall");
        // distinct common elements, NULL kept; the order is not defined by Spark
        assertPlanContains("select array_intersect(c2, c2) from test_array", "array_intersect");
        // ISO week and the last day of the month agree
        assertPlanContains("select last_day(th), weekofyear(th) from tall", "last_day", "weekofyear");
        // the version string is the StarRocks one, which is the documented behavior of the dialect
        analyzeSuccess("select version()");
        analyzeSuccess("select current_timestamp()");
        // integer sum is BIGINT in both; only the DECIMAL precision and overflow rules differ
        analyzeSuccess("select sum(v1) from t0");
        analyzeSuccess("select sum(tj) from tall");
        // EXTRACT, LIKE and CAST are parser predicates/operators, recorded as accepted
        analyzeSuccess("select extract(year from th) from tall");
        analyzeSuccess("select ta like 'a%' from tall");
        analyzeSuccess("select cast(ta as int) from tall");
    }

    @Test
    public void testAvgDecimalUsesSparkScale() throws Exception {
        // Spark derives decimal(p + 4, s + 4) from avg(decimal(p, s)): decimal(9, 3) -> decimal(13, 7)
        Expr avg = analyzedItem("select avg(tj) from tall");
        assertDecimalType(avg.getType(), 13, 7);
        // a DECIMAL average divides once at the Spark scale and is not a round + cast around the StarRocks avg (that
        // would round twice): since batch 6 the exact native sum is divided by the count once, HALF_UP at s + 4
        Assertions.assertTrue(avg instanceof FunctionCallExpr, avg.getClass().getSimpleName());
        Assertions.assertEquals("spark_decimal_divide", ((FunctionCallExpr) avg).getFunctionName());

        assertDecimalType(analyzedItem("select avg(distinct tj) from tall").getType(), 13, 7);
        assertDecimalType(analyzedItem("select avg(tj) over () from tall").getType(), 13, 7);

        // the measured Spark value of avg(1, 1, 2 decimal(10, 2)) is 1.333333: scale 6, precision 14
        String unionSql = "select avg(v) from (select cast(1 as decimal(10, 2)) v union all "
                + "select cast(1 as decimal(10, 2)) union all select cast(2 as decimal(10, 2))) t";
        assertDecimalType(analyzedItem(unionSql).getType(), 14, 6);
        assertPlanContains(unionSql, "spark_decimal_divide");
    }

    @Test
    public void testDefaultDialectAvgDecimalIsUnchanged() {
        withDefaultDialect(() -> {
            // the default dialect keeps the StarRocks divide scale, s + 6
            Expr avg = analyzedItem("select avg(tj) from tall");
            assertDecimalType(avg.getType(), 38, 9);
            Assertions.assertTrue(avg instanceof FunctionCallExpr, avg.getClass().getSimpleName());
        });
    }
}
