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
import com.starrocks.sql.common.StarRocksPlannerException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Spark resolves database and table names case-insensitively (spark.sql.caseSensitive = false). A statement of the
 * StarRocks dialect keeps the exact-match behavior.
 */
public class SparkCaseSensitivityTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("create table `CaseTable` (`Col` int) "
                + "duplicate key(`Col`) distributed by hash(`Col`) buckets 1 "
                + "properties('replication_num'='1');");
    }

    @Test
    public void testTableAndDatabaseNames() throws Exception {
        StatementBase stmt = analyzeSuccess("select v1 from T0");
        Assertions.assertEquals(ParsedDialect.SPARK, stmt.getParsedDialect());
        // the resolved names are written back, so the plan uses the real spelling
        assertPlanContains("select v1 from T0", "TABLE: t0");
        assertPlanContains("select v1 from TEST.T0", "TABLE: t0");
        assertPlanContains("select v1 from spark_catalog.test.t0", "TABLE: t0");
        assertPlanContains("select COL from casetable", "TABLE: CaseTable");
        assertPlanContains("select col from casetable", "TABLE: CaseTable");
    }

    @Test
    public void testColumnNames() throws Exception {
        assertPlanContains("select V1 from t0", "1: v1");
        assertPlanContains("select T0.V1 from t0", "1: v1");
        assertPlanContains("select Col from casetable", "COL");
    }

    @Test
    public void testStarRocksDialectKeepsExactMatch() {
        connectContext.getSessionVariable().setSqlDialect("starrocks");
        try {
            Assertions.assertThrows(StarRocksPlannerException.class, () -> analyzeSuccess("select v1 from T0"));
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }
}
