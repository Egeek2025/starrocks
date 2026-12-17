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
import com.starrocks.sql.ast.CreateTableStmt;
import com.starrocks.sql.ast.GroupByClause;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.type.ArrayType;
import com.starrocks.type.StringType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Batch 27: constants in clauses (audit-b27.md section 1). Each test names its revert item of toggle-fixes-z.py; the
 * expected texts are the Spark 3.5.2 / 4.2.0 originals measured in audit-b27.md section 1.3.
 */
public class SparkB27ClauseParamsTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    /** The target type of the first CAST in the first select item, as parsed (before any analysis rewrite). */
    private static Type castTargetType(String sql) {
        QueryStatement statement = (QueryStatement) parseOne(sql);
        Expr item = ((SelectRelation) statement.getQueryRelation()).getSelectList().getItems().get(0).getExpr();
        CastExpr cast = firstCast(item);
        Assertions.assertNotNull(cast, sql);
        return cast.getTargetTypeDef().getType();
    }

    private static CastExpr firstCast(Expr expr) {
        if (expr instanceof CastExpr) {
            return (CastExpr) expr;
        }
        for (Expr child : expr.getChildren()) {
            CastExpr cast = firstCast(child);
            if (cast != null) {
                return cast;
            }
        }
        return null;
    }

    /** Z1: TABLESAMPLE (n ROWS) is a Limit in Spark; -1 was the StarRocks "no limit" and returned every row. */
    @Test
    public void testTableSampleRowsIsCheckedLikeALimit() throws Exception {
        analyzeFail("select count(*) from t0 tablesample (-1 rows)", "[INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE] The "
                + "limit like expression \"-1\" is invalid. The limit expression must be equal to or greater than 0, "
                + "but got -1.");
        analyzeFail("select count(*) from t0 tablesample (2147483648 rows)", "[INVALID_LIMIT_LIKE_EXPRESSION.DATA_TYPE] "
                + "The limit like expression \"2147483648\" is invalid. The limit expression must be integer type, but "
                + "got \"BIGINT\".");
        analyzeFail("select count(*) from t0 tablesample (1L rows)", "must be integer type, but got \"BIGINT\".");
        analyzeFail("select count(*) from t0 tablesample (3S rows)", "must be integer type, but got \"SMALLINT\".");
        // a valid count and 0 keep working
        Assertions.assertTrue(getFragmentPlan("select v1 from t0 tablesample (2 rows)").contains("limit: 2"));
        analyzeSuccess("select count(*) from t0 tablesample (0 rows)");
    }

    /** Z2: only an INT literal is a position; 1L, 1S and 2147483648 are constants in Spark's ORDER BY / GROUP BY. */
    @Test
    public void testIntegerLiteralOfAnotherTypeIsNotAPosition() throws Exception {
        // Spark: 5 (one group of the constant); StarRocks took 1L as the position of count(*)
        analyzeSuccess("select count(*) from t0 group by 1L");
        analyzeSuccess("select count(*) from t0 group by 1Y");
        // Spark sorts by the constant, StarRocks reported "ORDER BY position 2147483648 is not in select list"
        analyzeSuccess("select v1 from t0 order by 2147483648");
        // Spark sorts by v2 only; StarRocks sorted by v1 first
        String plan = getFragmentPlan("select v1, v2 from t0 order by 1L, v2 desc");
        Assertions.assertFalse(plan.contains("v1 ASC"), plan);
        Assertions.assertTrue(plan.contains("v2 DESC"), plan);
        // an INT literal stays a position
        analyzeFail("select v1 from t0 order by 2", "ORDER BY position 2 is not in select list");
        analyzeFail("select v1 from t0 group by 0", "position 0 is not in select list");
    }

    /** Z3: a ROWS frame offset must be an INT; 2147483648 PRECEDING and 1L PRECEDING ran. */
    @Test
    public void testRowsFrameOffsetMustBeAnInt() {
        analyzeFail("select v1, sum(v2) over (order by v1 rows between 2147483648 preceding and current row) from t0",
                "[DATATYPE_MISMATCH.SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE] Cannot resolve \"ROWS BETWEEN 2147483648 "
                        + "PRECEDING AND CURRENT ROW\" due to data type mismatch: The data type of the lower bound "
                        + "\"BIGINT\" does not match the expected data type \"INT\".");
        analyzeFail("select v1, sum(v2) over (order by v1 rows 1L preceding) from t0",
                "The data type of the lower bound \"BIGINT\" does not match the expected data type \"INT\".");
        analyzeFail("select v1, sum(v2) over (order by v1 rows between current row and 1S following) from t0",
                "The data type of the upper bound \"SMALLINT\" does not match the expected data type \"INT\".");
        // an INT offset, and a BIGINT offset of a RANGE frame, are not affected
        analyzeSuccess("select v1, sum(v2) over (order by v1 rows between 1 preceding and 2 following) from t0");
    }

    /** Z4: the fields after the first of INTERVAL 'x' a TO b have Spark's ranges; '1-13' YEAR TO MONTH ran. */
    @Test
    public void testUnitToUnitIntervalFieldsHaveSparkRanges() {
        analyzeFail("select date'2024-01-01' + interval '1-13' year to month", "Error parsing interval year-month "
                + "string: requirement failed: month 13 outside range [0, 11].");
        analyzeFail("select timestamp'2024-01-01 00:00:00' + interval '1 25:00:00' day to second",
                "requirement failed: hour 25 outside range [0, 23].");
        analyzeFail("select timestamp'2024-01-01 00:00:00' + interval '25:61' hour to minute",
                "requirement failed: minute 61 outside range [0, 59].");
        analyzeFail("select timestamp'2024-01-01 00:00:00' + interval '10:70' minute to second",
                "requirement failed: second 70 outside range [0, 59].");
        // the first field has no such range
        analyzeSuccess("select timestamp'2024-01-01 00:00:00' + interval '25:59' hour to minute");
        analyzeSuccess("select date'2024-01-01' + interval '3-11' year to month");
        connectContext.getSessionVariable().setSparkVersion("4.2");
        try {
            analyzeFail("select date'2024-01-01' + interval '1-13' year to month",
                    "[INVALID_INTERVAL_FORMAT.INTERVAL_PARSING] Error parsing '1-13' to interval.");
        } finally {
            connectContext.getSessionVariable().setSparkVersion("3.5");
        }
    }

    /** Z5: CAST to CHAR(n) or VARCHAR(n) is a cast to STRING in Spark; CAST('abcdef' AS CHAR(3)) was 'abc'. */
    @Test
    public void testCastToCharOrVarcharIsACastToString() {
        // the analysis and the plan are those of CAST(x AS STRING), covered by the existing cast tests
        Type string = TypeFactory.createVarcharType(StringType.DEFAULT_STRING_LENGTH);
        Assertions.assertEquals(string, castTargetType("select cast(ta as char(3)) from tall"));
        Assertions.assertEquals(string, castTargetType("select cast('abcdef' as varchar(3))"));
        Assertions.assertEquals(string, castTargetType("select try_cast(tc as char(0)) from tall"));
        Assertions.assertEquals(new ArrayType(string), castTargetType("select cast(array('ab') as array<char(1)>)"));
    }

    /** Z6: DECIMAL(0, s) holds only zero in Spark; StarRocks widened it to DECIMAL(1, 0). */
    @Test
    public void testDecimalOfPrecisionZeroIsUnsupported() {
        analyzeFail("select cast(1 as decimal(0, 0))", "DECIMAL with precision 0");
        analyzeSuccess("select cast(1 as decimal(1, 0))");
    }

    /** Z7: INTO n BUCKETS needs 0 < n <= 100000; INTO 0 BUCKETS made a table that chooses its own bucket count. */
    @Test
    public void testBucketCountIsCheckedAsSparkDoes() {
        SparkStatementTestUtils.assertRejected("create table b27_t1 (id int) using parquet clustered by (id) "
                + "into 0 buckets", "Number of buckets should be greater than 0 but less than or equal to "
                + "bucketing.maxBuckets (`100000`). Got `0`.");
        SparkStatementTestUtils.assertRejected("create table b27_t1 (id int) using parquet clustered by (id) "
                + "into 100001 buckets", "Got `100001`.");
        CreateTableStmt stmt = (CreateTableStmt) parseOne("create table b27_t1 (id int) using parquet "
                + "clustered by (id) into 100000 buckets");
        Assertions.assertEquals(100000, stmt.getDistributionDesc().getBuckets());
    }

    // ------------------------------------------- batch 27 additions (audit-b27.md section 7) ------------------------

    private static GroupByClause groupByOf(String sql) {
        QueryStatement statement = (QueryStatement) parseOne(sql);
        return ((SelectRelation) statement.getQueryRelation()).getGroupByClause();
    }

    private static List<Expr> groupingExprs(GroupByClause groupBy) {
        List<Expr> all = new ArrayList<>();
        if (groupBy.getGroupingSetList() != null) {
            groupBy.getGroupingSetList().forEach(all::addAll);
        }
        if (groupBy.getGroupingExprs() != null) {
            all.addAll(groupBy.getGroupingExprs());
        }
        return all;
    }

    private static void inVersion(String version, Runnable check) {
        SessionVariable sv = connectContext.getSessionVariable();
        String old = sv.getSparkVersion();
        sv.setSparkVersion(version);
        try {
            check.run();
        } finally {
            sv.setSparkVersion(old);
        }
    }

    /** Z8: an INT literal in ROLLUP/CUBE/GROUPING SETS is a select list position; StarRocks grouped by the constant. */
    @Test
    public void testPositionsInGroupingAnalyticsAreSelectItems() throws Exception {
        for (String sql : new String[] {
                "select v1, v2, count(*) from t0 group by grouping sets((1), (v2), (v1, 2))",
                "select v1, v2, count(*) from t0 group by cube(1, 2)",
                "select v1, v2, count(*) from t0 group by rollup(1, v2)",
                "select v1, v2, count(*) from t0 group by 1, 2 with cube"}) {
            List<Expr> exprs = groupingExprs(groupByOf(sql));
            Assertions.assertFalse(exprs.isEmpty(), sql);
            for (Expr expr : exprs) {
                Assertions.assertTrue(expr instanceof SlotRef, sql + ": " + expr);
            }
            analyzeSuccess(sql);
        }
        // the same plan as the columns themselves
        Assertions.assertEquals(getFragmentPlan("select v1, v2, count(*) from t0 group by grouping sets((v1), (v2))"),
                getFragmentPlan("select v1, v2, count(*) from t0 group by grouping sets((1), (2))"));
        analyzeFail("select v1, v2, count(*) from t0 group by cube(1, 4)", "[GROUP_BY_POS_OUT_OF_RANGE] GROUP BY "
                + "position 4 is not in select list (valid range is [1, 3]).");
        analyzeFail("select v1, v2, count(*) from t0 group by rollup(-1, 2)", "GROUP BY position -1 is not in select "
                + "list (valid range is [1, 3]).");
        analyzeFail("select * from t0 group by cube(1)", "GROUP BY position in ROLLUP/CUBE/GROUPING SETS");
        // a plain GROUP BY keeps the StarRocks position handling
        Assertions.assertTrue(groupingExprs(groupByOf("select v1, count(*) from t0 group by 1")).get(0)
                instanceof IntLiteral);
    }

    /** Z9: DECIMAL with a precision above 38 is Spark's parse error; StarRocks made a DECIMAL256. */
    @Test
    public void testDecimalPrecisionAboveThirtyEightIsSparkError() {
        analyzeFail("select cast(1 as decimal(39, 0))", "[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision "
                + "39 exceeds max precision 38.");
        analyzeFail("select cast(v1 as decimal(50, 10)) from t0", "Decimal precision 50 exceeds max precision 38.");
        SparkStatementTestUtils.assertRejected("create table b27_t2 (a decimal(39, 0)) using parquet",
                "Decimal precision 39 exceeds max precision 38.");
        analyzeSuccess("select cast(1 as decimal(38, 0)), cast(1 as decimal(38, 38))");
    }

    /** Z10: DISTRIBUTE BY and the SORT BY / CLUSTER BY of a subquery are resolved; an unknown column ran. */
    @Test
    public void testDroppedOrganizationIsResolved() throws Exception {
        analyzeFail("select v1 from t0 distribute by nosuch", "nosuch");
        analyzeFail("select count(*) from (select v1 from t0 sort by nosuch) x", "nosuch");
        analyzeFail("select count(*) from (select v1 from t0 cluster by nosuch) x", "nosuch");
        analyzeFail("select count(*) from (select v1 from t0 distribute by nosuch sort by v1) x", "nosuch");
        // Spark resolves them against the select list and FROM (measured: distribute by a column that is not
        // selected, by an alias, by an expression)
        analyzeSuccess("select v1 from t0 distribute by v2");
        analyzeSuccess("select v1 as k from t0 distribute by k");
        analyzeSuccess("select v1 from t0 distribute by v1 + 1");
        analyzeSuccess("select count(*) from (select v1 from t0 sort by v2) x");
        // nothing reaches the plan
        Assertions.assertFalse(getFragmentPlan("select x.v1 from (select v1 from t0 sort by v2) x").contains("SORT"));
    }

    /** Z11: the parameters of REPARTITION, COALESCE, REPARTITION_BY_RANGE and REBALANCE; they were ignored. */
    @Test
    public void testRepartitionHintParametersAreChecked() {
        analyzeFail("select /*+ REPARTITION(-1) */ v1 from t0", "requirement failed: Number of partitions (-1) must be "
                + "positive.");
        analyzeFail("select /*+ REBALANCE(0, v1) */ v1 from t0", "Number of partitions (0) must be positive.");
        analyzeFail("select /*+ COALESCE(v1) */ v1 from t0", "COALESCE Hint expects a partition number as a "
                + "parameter.");
        analyzeFail("select /*+ REPARTITION(1.5) */ v1 from t0", "REPARTITION Hint parameter should include columns, "
                + "but 1.5 found.");
        inVersion("4.2", () -> analyzeFail("select /*+ REPARTITION(1.5) */ v1 from t0", "REPARTITION Hint parameters "
                + "should include an optional integral partitionNum and/or columns, but \"1.5\" can not be recognized "
                + "as either partitionNum or columns."));
        analyzeFail("select /*+ REPARTITION(3, nosuch) */ v1 from t0", "nosuch");
        analyzeFail("select /*+ REPARTITION_BY_RANGE(nosuch) */ v1 from t0", "nosuch");
        analyzeFail("select /*+ REBALANCE(nosuch) */ v1 from t0", "nosuch");
        // columns of FROM, a qualified column and a partition number alone are valid; other hints are not checked
        analyzeSuccess("select /*+ REPARTITION(3, v2), REPARTITION_BY_RANGE(t0.v1), COALESCE(2) */ v1 from t0");
        analyzeSuccess("select /*+ REBALANCE, BROADCAST(nosuch) */ v1 from t0");
    }

    /** Z12: the window functions of Spark need an ordered window; StarRocks ran them on an unordered one. */
    @Test
    public void testWindowFunctionsNeedAnOrderedWindow() {
        analyzeFail("select row_number() over (partition by v2) from t0", "Window function row_number() requires window "
                + "to be ordered, please add ORDER BY clause. For example SELECT row_number()(value_expr) OVER "
                + "(PARTITION BY window_partition ORDER BY window_ordering) from table.");
        analyzeFail("select ntile(2) over () from t0", "Window function ntile(2) requires window to be ordered");
        analyzeFail("select lead(v1) over () from t0", "Window function lead(v1, 1, null) requires window");
        analyzeFail("select rank() over w from t0 window w as (partition by v2)", "Window function rank() requires");
        inVersion("4.2", () -> analyzeFail("select rank() over () from t0", "[WINDOW_FUNCTION_FRAME_NOT_ORDERED] "
                + "Window function rank requires the window to be ordered. You need to add an ORDER BY clause. For "
                + "example: SELECT RANK() OVER (PARTITION BY window_partition ORDER BY window_ordering) FROM table."));
        // aggregates and first_value/last_value need no ORDER BY
        analyzeSuccess("select first_value(v1) over (), last_value(v1) over (), sum(v1) over (partition by v2), "
                + "count(*) over () from t0");
        analyzeSuccess("select row_number() over (partition by v2 order by v1), lag(v1, 2, 0) over (order by v1) from t0");
    }

    /** Z13: SET of a key that changes the semantics is accepted at its Spark default only; other values were ignored. */
    @Test
    public void testSemanticConfigurationKeysOutsideTheDefaultAreUnsupported() {
        String[][] cases = {
                {"spark.sql.groupByOrdinal", "false", "true"},
                {"spark.sql.orderByOrdinal", "false", "true"},
                {"spark.sql.groupByAliases", "false", "true"},
                {"spark.sql.legacy.setopsPrecedence.enabled", "true", "false"},
                {"spark.sql.decimalOperations.allowPrecisionLoss", "false", "true"},
                {"spark.sql.legacy.parser.havingWithoutGroupByAsWhere", "true", "false"},
                {"spark.sql.legacy.allowParameterlessCount", "true", "false"}};
        SessionVariable sv = connectContext.getSessionVariable();
        for (String[] c : cases) {
            String set = "set " + c[0] + " = " + c[1];
            SparkStatementTestUtils.assertRejected(set, "Spark SQL syntax is not supported yet: " + c[0] + "=" + c[1]
                    + ", the Spark dialect always runs with the default " + c[2]);
            // with the downgrade on, the StarRocks parser cannot read the statement, so the Spark error is raised
            Assertions.assertTrue(sv.isEnableDialectDowngrade());
            RuntimeException e = Assertions.assertThrows(RuntimeException.class, () -> SqlParser.parse(set, sv), set);
            Assertions.assertTrue(e.getMessage().contains("the Spark dialect always runs with the default"),
                    e.getMessage());
            // the default is accepted
            parseOne("set " + c[0] + " = " + c[2]);
        }
    }
}
