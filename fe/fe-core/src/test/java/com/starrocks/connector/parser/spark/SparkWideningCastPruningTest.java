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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A widening integral CAST cannot overflow, so the Spark dialect keeps the native CAST for it
 * (audit-plan-impact.md): {@code cast(int_col as bigint) = 5} prunes partitions and reaches the scan as
 * {@code int_col = 5}, like the native dialect. A narrowing cast keeps spark_cast_integral (the LEGACY wrap has no
 * range preimage, see SparkFunctionAlignmentTest#testCastOfANonStringColumnKeepsPredicatePushdownButNotPruning).
 */
public class SparkWideningCastPruningTest extends SparkTestBase {

    @BeforeAll
    public static void createTable() throws Exception {
        starRocksAssert.withTable("CREATE TABLE `tpart_int` (\n"
                + "  `p` int NOT NULL COMMENT \"\",\n"
                + "  `k` smallint NULL COMMENT \"\"\n"
                + ") ENGINE=OLAP\n"
                + "DUPLICATE KEY(`p`)\n"
                + "PARTITION BY RANGE(`p`)\n"
                + "(PARTITION p1 VALUES [(\"-100\"), (\"0\")), PARTITION p2 VALUES [(\"0\"), (\"100\")))\n"
                + "DISTRIBUTED BY HASH(`p`) BUCKETS 1\n"
                + "PROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterAll
    public static void dropTable() throws Exception {
        starRocksAssert.dropTable("tpart_int");
    }

    private static void assertWideningPrunes(boolean ansi) throws Exception {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        try {
            for (String sql : new String[] {"select * from tpart_int where cast(p as bigint) = 5",
                    "select * from tpart_int where cast(p as int) = 5",
                    "select * from tpart_int where cast(k as int) = 5 and p = 5"}) {
                String plan = getFragmentPlan(sql);
                Assertions.assertFalse(plan.contains("spark_cast_integral"), sql + "\n" + plan);
                Assertions.assertTrue(plan.contains("partitions=1/2"), sql + "\n" + plan);
            }
            String plan = getFragmentPlan("select * from tpart_int where cast(p as bigint) = 5");
            Assertions.assertTrue(plan.matches("(?s).*PREDICATES: \\d+: p = 5\n.*"), plan);
        } finally {
            connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        }
    }

    @Test
    public void testWideningCastKeepsPruningLegacy() throws Exception {
        assertWideningPrunes(false);
    }

    @Test
    public void testWideningCastKeepsPruningAnsi() throws Exception {
        assertWideningPrunes(true);
    }

    @Test
    public void testNarrowingCastKeepsTheSparkCast() throws Exception {
        String plan = getFragmentPlan("select * from tpart_int where cast(p as smallint) = 5");
        Assertions.assertTrue(plan.contains("spark_cast_integral"), plan);
    }
}
