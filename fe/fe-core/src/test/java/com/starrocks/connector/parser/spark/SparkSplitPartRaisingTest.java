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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * spark_split_part raises INVALID_INDEX_OF_ZERO for a part number of 0 computed per row, in every mode, as Spark 3.5.2
 * and 4.2.0 do (audit-plan-fixes-c.md C5). It is an always raising function (SparkRaisingFunctions, the backend's
 * kSparkAlwaysRaisingFunctions), so its conjunct is grouped with the guards before it and it stays in its
 * conditional branch, in LEGACY as in ANSI. A constant part number cannot raise (a constant 0 is rejected by the
 * analysis), so that call keeps the plan it had.
 */
public class SparkSplitPartRaisingTest extends SparkTestBase {

    // the SELECT node of a VALUES list: the guard and the raising conjunct are in one conjunct list, as in
    // SparkAnsiConjunctGroupingTest#testValuesFilterIsGrouped
    private static final String VALUES = "select s from values ('a,b', 0), ('a,b', 1) as t(s, n) ";
    private static final String GROUPED = "(?s).*\\(\\d+: n != 0\\) AND \\(spark_split_part\\(.*";

    @AfterEach
    public void resetAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    @Test
    public void testRuntimePartNumberIsGroupedWithItsGuard() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            String sql = VALUES + "where n <> 0 and split_part(s, ',', n) = 'a'";
            String plan = getFragmentPlan(sql);
            Assertions.assertTrue(plan.matches(GROUPED), "ansi=" + ansi + " " + sql + "\n" + plan);
        }
    }

    @Test
    public void testRuntimePartNumberStaysInItsBranch() throws Exception {
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            String sql = "select if(tc = 0, 'z', concat(split_part(ta, ',', tc), split_part(ta, ',', tc))) from tall";
            String plan = getFragmentPlan(sql);
            Assertions.assertFalse(plan.contains("common expressions"), "ansi=" + ansi + " " + sql + "\n" + plan);
        }
    }

    // guard: a constant part number cannot raise, so the call is not grouped and is still reused (LEGACY)
    @Test
    public void testConstantPartNumberKeepsThePlan() throws Exception {
        String sql = VALUES + "where n <> 0 and split_part(s, ',', 2) = 'a'";
        String plan = getFragmentPlan(sql);
        Assertions.assertFalse(plan.contains(") AND ("), sql + "\n" + plan);
        sql = "select if(tc = 0, 'z', concat(split_part(ta, ',', 2), split_part(ta, ',', 2))) from tall";
        plan = getFragmentPlan(sql);
        Assertions.assertTrue(plan.contains("common expressions"), sql + "\n" + plan);
        // a NULL part number is a NULL row
        sql = VALUES + "where n <> 0 and split_part(s, ',', cast(null as int)) = 'a'";
        plan = getFragmentPlan(sql);
        Assertions.assertFalse(plan.contains(") AND ("), sql + "\n" + plan);
    }

    // guard: the constant 0 is still rejected when the statement is analyzed
    @Test
    public void testConstantZeroIsRejected() {
        analyzeFail("select split_part(ta, ',', 0) from tall", "[INVALID_INDEX_OF_ZERO]");
    }
}
