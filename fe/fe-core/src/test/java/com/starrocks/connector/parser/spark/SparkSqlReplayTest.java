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
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * Checks the corpus replay used to decide which production SQL the dialect handles.
 */
public class SparkSqlReplayTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static SessionVariable sparkSession() {
        SessionVariable sessionVariable = new SessionVariable();
        sessionVariable.setSqlDialect("spark");
        sessionVariable.setEnableDialectDowngrade(true);
        return sessionVariable;
    }

    @Test
    public void classifyEachOutcome() {
        SessionVariable sessionVariable = sparkSession();

        Assertions.assertEquals(SparkSqlReplay.Outcome.TRANSLATED,
                SparkSqlReplay.classify("SELECT v1 FROM t0", sessionVariable).getOutcome());

        // the Spark grammar does not know SHOW PROC, the StarRocks parser does
        SparkSqlReplay.Result downgraded = SparkSqlReplay.classify("SHOW PROC '/frontends'", sessionVariable);
        Assertions.assertEquals(SparkSqlReplay.Outcome.DOWNGRADED, downgraded.getOutcome(), downgraded.getDetail());

        // TRANSFORM is a Spark rule that the dialect refuses with a reason
        SparkSqlReplay.Result rejected = SparkSqlReplay.classify(
                "SELECT TRANSFORM(v1) USING 'cat' FROM t0", sessionVariable);
        Assertions.assertEquals(SparkSqlReplay.Outcome.REJECTED, rejected.getOutcome(), rejected.getDetail());
        Assertions.assertNotNull(rejected.getDetail());
    }

    @Test
    public void summarizeCountsEveryOutcome() {
        SessionVariable sessionVariable = sparkSession();
        List<String> lines = List.of(
                "",
                "-- a comment",
                "SELECT v1 FROM t0",
                "SHOW PROC '/frontends'",
                "SELECT TRANSFORM(v1) USING 'cat' FROM t0");
        List<SparkSqlReplay.Result> results = SparkSqlReplay.replay(lines, sessionVariable);
        Assertions.assertEquals(3, results.size(), "blank lines and comments are skipped");

        Map<SparkSqlReplay.Outcome, Integer> summary = SparkSqlReplay.summarize(results);
        Assertions.assertEquals(1, summary.get(SparkSqlReplay.Outcome.TRANSLATED));
        Assertions.assertEquals(1, summary.get(SparkSqlReplay.Outcome.DOWNGRADED));
        Assertions.assertEquals(1, summary.get(SparkSqlReplay.Outcome.REJECTED));
        Assertions.assertEquals(0, summary.get(SparkSqlReplay.Outcome.ERROR));
    }
}
