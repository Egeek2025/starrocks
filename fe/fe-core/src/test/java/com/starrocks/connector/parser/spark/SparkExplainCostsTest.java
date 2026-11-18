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

import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * {@code EXPLAIN COSTS}, the StarRocks spelling of Spark's {@code EXPLAIN COST}, is parsed by the Spark grammar
 * (audit-plan-impact.md section 1.2, C6). Before, the statement failed there and the dialect downgrade silently
 * handed it to the StarRocks parser, so a Spark session got the plan of the native functions.
 */
public class SparkExplainCostsTest extends SparkTestBase {

    @Test
    public void testExplainCostsIsParsedBySpark() throws Exception {
        String sql = "explain costs select split(ta, ',', 2) from tall";
        StatementBase stmt = parseOne(sql);
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect(), sql);
        Assertions.assertTrue(stmt.isExplain());
        Assertions.assertEquals(StatementBase.ExplainLevel.COSTS, stmt.getExplainLevel());
        // the Spark plan: split is the Spark function, the native split would have no spark_ prefix
        assertPlanContains(sql, "spark_split");
        Assertions.assertEquals(ParsedDialect.SPARK, parseOne("EXPLAIN Costs select v1 from t0").getParsedDialect());
    }

    @Test
    public void testExplainCostsOfInsertIsParsedBySpark() {
        StatementBase stmt = parseOne("explain costs insert into t0 select * from t1");
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect());
        Assertions.assertEquals(StatementBase.ExplainLevel.COSTS, stmt.getExplainLevel());
    }

    // guard: COSTS stays a valid identifier (non reserved, as COST), in the default and the ANSI keyword mode
    @Test
    public void testCostsIsNotReserved() {
        String sql = "select costs from (select v1 as costs from t0) s";
        Assertions.assertEquals(ParsedDialect.SPARK, parseOne(sql).getParsedDialect(), sql);
        SparkParser ansi = new SparkParser(new SparkParseOptions(false, false, true, false));
        Assertions.assertDoesNotThrow(() -> ansi.parseStatements(sql));
        // guard: the Spark spelling keeps working
        Assertions.assertEquals(StatementBase.ExplainLevel.COSTS,
                parseOne("explain cost select v1 from t0").getExplainLevel());
    }
}
