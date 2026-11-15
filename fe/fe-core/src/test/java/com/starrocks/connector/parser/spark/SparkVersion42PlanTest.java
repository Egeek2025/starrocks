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

import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Phase 1 of the Spark 4.2 alignment, FE-B: the statements the parser builds for {@code spark_version = 4.2} go
 * through the analyzer and the planner. {@link SparkVersion42ParserTest} covers the parse results.
 */
public class SparkVersion42PlanTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSparkVersion("3.5");
        connectContext.getSessionVariable().setEnableDialectDowngrade(true);
    }

    @Test
    public void testSingleEmptyGroupingSetPlansAsGlobalAggregate() throws Exception {
        String sql = "select count(*), sum(v1), grouping_id() from t0 where v1 = 0 group by grouping sets (())";
        connectContext.getSessionVariable().setSparkVersion("3.5");
        assertPlanContains(sql, "REPEAT");

        connectContext.getSessionVariable().setSparkVersion("4.2");
        assertPlanNotContains(sql, "REPEAT");
        // N26: spark_version = 4.2 with the default spark_ansi_enabled resolves to ANSI on (SparkSemantics.ansi,
        // the Spark 4.0 default), so the integral sum is the ANSI one and runs spark_sum. On 3.5 the default is
        // LEGACY, whose sum wraps a Java long like the native int64 accumulation (Sum.scala 3.5.2 lines 74-92)
        // and keeps the native sum.
        assertPlanContains(sql, "AGGREGATE", "output: count(*), spark_sum(");
        // HAVING and ORDER BY on the constant grouping_id
        assertPlanNotContains("select count(*) from t0 group by grouping sets (()) having grouping_id() = 0 "
                + "order by grouping_id()", "REPEAT");
        // the other shapes are still grouping sets
        assertPlanContains("select count(*) from t0 group by grouping sets ((), ())", "REPEAT");
        assertPlanContains("select v1, count(*) from t0 group by grouping sets ((v1), ())", "REPEAT");
    }

    @Test
    public void testGroupingIdWithoutArgumentsPlans() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            connectContext.getSessionVariable().setSparkVersion(version);
            String plan = getFragmentPlan("select v1, v2, grouping_id() from t0 group by rollup(v1, v2)");
            Assertions.assertTrue(plan.contains("REPEAT"), plan);
            analyzeSuccess("select v1, grouping_id() from t0 group by cube(v1, v2)");
        }
    }

    @Test
    public void testNewOperatorsAnalyze() throws Exception {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        analyzeSuccess("select v1::string, v2::int::string, 5 << 1, v1 >> 1, v1 >>> 1 from t0");
        analyzeSuccess("select cast(null as array<array<bigint>>), v1 >> 1 from t0");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        analyzeFail("select v1::string from t0", "[PARSE_SYNTAX_ERROR] Syntax error at or near ':'");
        analyzeFail("select v1 << 1 from t0", "[PARSE_SYNTAX_ERROR] Syntax error at or near '<'");
    }

    @Test
    public void testNestedCteResolvesToTheInnerDefinitionInV42() throws Exception {
        String sql = "with t as (select 1 a), u as (with t as (select 2 a) select * from t) select * from u";
        connectContext.getSessionVariable().setSparkVersion("4.2");
        analyzeSuccess(sql);
        connectContext.getSessionVariable().setSparkVersion("3.5");
        analyzeFail(sql, "[AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `t` is ambiguous in nested CTE");
        analyzeSuccess("with t as (select 1 a) select * from (with t as (select 2 a) select * from t)");
    }

    @Test
    public void testToCharAcceptsDateAndBinaryInV42() throws Exception {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        analyzeSuccess("select to_char(th, 'yyyy-MM-dd HH:mm:ss'), to_char(ti, 'yyyy-MM-dd') from tall");
        analyzeSuccess("select to_char(tk, 'hex'), to_char(tk, 'base64'), to_char(tk, 'utf-8') from tall");
        analyzeSuccess("select to_char(tj, '99.9') from tall");
        assertPlanContains("select to_char(th, 'yyyy-MM-dd') from tall", "spark_date_format");
        assertPlanContains("select to_char(tk, 'hex') from tall", "hex(");
        assertPlanContains("select to_char(tk, 'base64') from tall", "to_base64(");
        // 3.5 keeps the rejection
        connectContext.getSessionVariable().setSparkVersion("3.5");
        analyzeFail("select to_char(th, 'yyyy-MM-dd') from tall", "does not accept a DATE or TIMESTAMP");
        analyzeFail("select to_char(tk, 'hex') from tall", "does not accept a BINARY");
        connectContext.getSessionVariable().setSparkVersion("4.2");
        analyzeFail("select to_char(tk, 'decimal') from tall", "requires 'hex', 'base64' or 'utf-8'");
    }

    @Test
    public void testToCharAcceptsLiteralDateAndBinaryInV42() throws Exception {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        analyzeSuccess("select to_char(date'2026-01-02', 'yyyy/MM/dd')");
        assertPlanContains("select to_char(date'2026-01-02', 'yyyy/MM/dd')", "spark_date_format");
        analyzeSuccess("select to_char(x'4142', 'hex'), to_char(x'4142', 'utf-8'), to_char(x'4142', 'UTF-8')");
        assertPlanContains("select to_char(x'4142', 'hex')", "hex(");
        assertPlanContains("select to_char(x'4142', 'utf-8')", "from_binary");
        connectContext.getSessionVariable().setSparkVersion("3.5");
        analyzeFail("select to_char(date'2026-01-02', 'yyyy/MM/dd')", "does not accept a DATE or TIMESTAMP");
        analyzeFail("select to_char(x'4142', 'hex')", "does not accept a BINARY");
    }

    // ------------------------------------------------ T0: typeof ------------------------------------------------

    /** The constant the analyzer folds typeof(..) into: the StringLiteral the typeof_internal call carries. */
    private static String analyzedTypeof(String sql, String version) throws Exception {
        connectContext.getSessionVariable().setSparkVersion(version);
        StatementBase stmt = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) stmt).getQueryRelation();
        Expr expr = relation.getOutputExpression().get(0);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        // the analyzer keeps the call name and resolves it to typeof_internal; only the child literal matters
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, sql + " child: " + child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    @Test
    public void testTypeofNamesInSparkDialect() throws Exception {
        for (String version : new String[] {"3.5", "4.2"}) {
            Assertions.assertEquals("tinyint", analyzedTypeof("select typeof(cast(1 as tinyint))", version));
            Assertions.assertEquals("smallint", analyzedTypeof("select typeof(cast(1 as smallint))", version));
            // batch2-T2 3.6: a Spark dialect integer literal is typed by Spark's rule, INT when it fits an int
            Assertions.assertEquals("int", analyzedTypeof("select typeof(1)", version));
            Assertions.assertEquals("bigint", analyzedTypeof("select typeof(1L)", version));
            Assertions.assertEquals("float", analyzedTypeof("select typeof(cast(1 as float))", version));
            Assertions.assertEquals("double", analyzedTypeof("select typeof(1.0D)", version));
            Assertions.assertEquals("decimal(2,1)", analyzedTypeof("select typeof(1.5)", version));
            Assertions.assertEquals("decimal(38,10)",
                    analyzedTypeof("select typeof(cast(1 as decimal(38,10)))", version));
            Assertions.assertEquals("string", analyzedTypeof("select typeof('a')", version));
            Assertions.assertEquals("binary", analyzedTypeof("select typeof(x'01')", version));
            Assertions.assertEquals("boolean", analyzedTypeof("select typeof(true)", version));
            Assertions.assertEquals("date", analyzedTypeof("select typeof(date'2026-01-01')", version));
            Assertions.assertEquals("timestamp",
                    analyzedTypeof("select typeof(timestamp'2026-01-01 00:00:00')", version));
            Assertions.assertEquals("void", analyzedTypeof("select typeof(null)", version));
            // batch2-T2 3.6: the element types follow the Spark integer literal type (INT for 1)
            Assertions.assertEquals("array<int>", analyzedTypeof("select typeof(array(1, 2))", version));
            Assertions.assertEquals("map<string,int>", analyzedTypeof("select typeof(map('a', 1))", version));
            Assertions.assertEquals("struct<a:int,b:string>",
                    analyzedTypeof("select typeof(named_struct('a', 1, 'b', 'x'))", version));
            Assertions.assertEquals("array<map<string,array<int>>>",
                    analyzedTypeof("select typeof(array(map('a', array(1))))", version));
        }
    }

    @Test
    public void testTypeofSeesTheShiftResultTypes() throws Exception {
        Assertions.assertEquals("int", analyzedTypeof("select typeof(cast(1 as tinyint) << 1)", "4.2"));
        Assertions.assertEquals("bigint", analyzedTypeof("select typeof(1L << 1)", "4.2"));
        Assertions.assertEquals("int", analyzedTypeof("select typeof(5 << cast(1 as bigint))", "4.2"));
        Assertions.assertEquals("int", analyzedTypeof("select typeof('1'::int)", "4.2"));
        // typeof only reads the type of the argument
        Assertions.assertEquals("double", analyzedTypeof("select typeof(rand())", "4.2"));
    }

    @Test
    public void testDefaultDialectTypeofKeepsTheStarRocksName() throws Exception {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            Assertions.assertEquals("tinyint", analyzedTypeof("select typeof(1)", "3.5"));
            Assertions.assertEquals("varchar", analyzedTypeof("select typeof(cast('a' as varchar(3)))", "3.5"));
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }
}
