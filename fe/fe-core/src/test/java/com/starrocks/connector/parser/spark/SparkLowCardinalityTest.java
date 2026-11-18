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

import com.starrocks.common.FeConstants;
import com.starrocks.sql.plan.PlanTestBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The low cardinality dictionary rewrite of the Spark dialect string functions (audit-plan-impact.md): upper/ucase
 * and lower/lcase become spark_upper/spark_lower, which the dictionary rewrite must accept like the native upper and
 * lower (a deterministic value to value mapping that never raises, evaluated by the backend on the dictionary).
 */
public class SparkLowCardinalityTest extends PlanTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        PlanTestBase.beforeClass();
        FeConstants.USE_MOCK_DICT_MANAGER = true;
        connectContext.getSessionVariable().setSqlMode(2);
        connectContext.getSessionVariable().setEnableLowCardinalityOptimize(true);
        connectContext.getSessionVariable().setCboCteReuse(false);
        connectContext.getSessionVariable().setEnableEliminateAgg(false);
        connectContext.getSessionVariable().setEnableRewriteSimpleAggToMetaScan(false);
        FeConstants.runningUnitTest = true;
    }

    @AfterAll
    public static void afterClass() {
        FeConstants.USE_MOCK_DICT_MANAGER = false;
        connectContext.getSessionVariable().setSqlMode(0);
        connectContext.getSessionVariable().setEnableLowCardinalityOptimize(false);
    }

    @AfterEach
    public void resetDialect() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
    }

    private String sparkPlan(String sql) throws Exception {
        connectContext.getSessionVariable().setSqlDialect("spark");
        try {
            return getFragmentPlan(sql);
        } finally {
            connectContext.getSessionVariable().setSqlDialect("StarRocks");
        }
    }

    private void assertUpperLowerUseTheDictionary() throws Exception {
        String nativePlan = getFragmentPlan("select upper(S_ADDRESS) as a, count(*) from supplier group by a");
        Assertions.assertTrue(nativePlan.contains("[upper(<place-holder>)]"), nativePlan);

        String plan = sparkPlan("select upper(S_ADDRESS) as a, count(*) from supplier group by a");
        Assertions.assertTrue(plan.contains("[spark_upper(<place-holder>)]"), plan);
        Assertions.assertTrue(plan.contains(":Decode"), plan);

        plan = sparkPlan("select lcase(S_ADDRESS) as a, count(*) from supplier group by a");
        Assertions.assertTrue(plan.contains("[spark_lower(<place-holder>)]"), plan);
    }

    // spark_split_part with a constant part number (the dictionary rewrite needs the other arguments to be constants,
    // and a constant 0 is rejected by the analysis) never raises, like the native split_part (audit-plan-fixes-c.md C5)
    private void assertSplitPartUsesTheDictionary() throws Exception {
        String nativePlan = getFragmentPlan("select split_part(S_ADDRESS, ',', 2) as a, count(*) from supplier group by a");
        Assertions.assertTrue(nativePlan.contains("split_part(<place-holder>, ',', 2)"), nativePlan);

        String plan = sparkPlan("select split_part(S_ADDRESS, ',', 2) as a, count(*) from supplier group by a");
        Assertions.assertTrue(plan.contains("spark_split_part(<place-holder>, ',', 2)"), plan);
        Assertions.assertTrue(plan.contains(":Decode"), plan);
    }

    @Test
    public void testSplitPartUsesTheDictionaryV1() throws Exception {
        connectContext.getSessionVariable().setUseLowCardinalityOptimizeV2(false);
        assertSplitPartUsesTheDictionary();
    }

    @Test
    public void testSplitPartUsesTheDictionaryV2() throws Exception {
        connectContext.getSessionVariable().setUseLowCardinalityOptimizeV2(true);
        try {
            assertSplitPartUsesTheDictionary();
        } finally {
            connectContext.getSessionVariable().setUseLowCardinalityOptimizeV2(false);
        }
    }

    @Test
    public void testUpperLowerUseTheDictionaryV1() throws Exception {
        // the rewrite of the frontend unit tests (PlanTestNoneDBBase sets low_cardinality_optimize_v2 = false)
        connectContext.getSessionVariable().setUseLowCardinalityOptimizeV2(false);
        assertUpperLowerUseTheDictionary();
    }

    @Test
    public void testUpperLowerUseTheDictionaryV2() throws Exception {
        // the rewrite of a default session (low_cardinality_optimize_v2 = true)
        connectContext.getSessionVariable().setUseLowCardinalityOptimizeV2(true);
        try {
            assertUpperLowerUseTheDictionary();
        } finally {
            connectContext.getSessionVariable().setUseLowCardinalityOptimizeV2(false);
        }
    }
}
