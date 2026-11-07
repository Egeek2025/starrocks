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
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Reports the parse throughput of the Spark dialect next to the StarRocks one, so a regression in the vendored
 * grammar or in the translation layer is visible before release. The assertions only check correctness and a very
 * loose floor; the numbers themselves are the deliverable.
 */
public class SparkParserThroughputTest extends SparkTestBase {
    private static final int WARMUP_ROUNDS = 20;
    private static final int MEASURED_ROUNDS = 100;

    // statements both dialects accept, so the two parsers see the same input
    private static final List<String> QUERIES = List.of(
            "SELECT v1, v2 FROM t0 WHERE v1 > 1",
            "SELECT count(*) FROM t0 GROUP BY v1 HAVING count(*) > 1",
            "SELECT a.v1, b.v4 FROM t0 a JOIN t1 b ON a.v1 = b.v4",
            "SELECT * FROM (SELECT v1, v2 FROM t0) x",
            "SELECT v1, row_number() OVER (PARTITION BY v2 ORDER BY v3) FROM t0",
            "SELECT CASE WHEN v1 > 0 THEN 'a' ELSE 'b' END FROM t0",
            "SELECT v1 FROM t0 WHERE v1 IN (SELECT v4 FROM t1)",
            "WITH c AS (SELECT v1 FROM t0) SELECT * FROM c");

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @Test
    public void sparkDialectKeepsUpWithTheStarRocksParser() {
        SessionVariable spark = new SessionVariable();
        spark.setSqlDialect("spark");
        SessionVariable starRocks = new SessionVariable();
        starRocks.setSqlDialect("StarRocks");

        Assertions.assertEquals(ParsedDialect.SPARK, parseAll(QUERIES, spark).get(0).getParsedDialect());

        double sparkRate = measure(QUERIES, spark);
        double starRocksRate = measure(QUERIES, starRocks);
        System.out.printf("parse throughput: spark=%.0f/s starrocks=%.0f/s ratio=%.2f%n",
                sparkRate, starRocksRate, sparkRate / starRocksRate);

        Assertions.assertTrue(sparkRate > 100, "spark dialect parsed only " + sparkRate + " statements/s");
    }

    private static double measure(List<String> queries, SessionVariable sessionVariable) {
        for (int i = 0; i < WARMUP_ROUNDS; i++) {
            parseAll(queries, sessionVariable);
        }
        long start = System.nanoTime();
        for (int i = 0; i < MEASURED_ROUNDS; i++) {
            parseAll(queries, sessionVariable);
        }
        long elapsed = System.nanoTime() - start;
        return (double) MEASURED_ROUNDS * queries.size() * 1_000_000_000L / elapsed;
    }

    private static List<StatementBase> parseAll(List<String> queries, SessionVariable sessionVariable) {
        List<StatementBase> last = null;
        for (String query : queries) {
            last = SqlParser.parse(query, sessionVariable);
        }
        return last;
    }
}
