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

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The function adapter of the Spark dialect: the functions of Spark whose StarRocks counterpart of the same name
 * has a different meaning (design 03 section 1.1), and the parse time renames and templates around them.
 */
public class SparkFunctionTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @Test
    public void testSampleStatistics() throws Exception {
        // trap 1: stddev/variance are the sample versions in Spark, the population versions in StarRocks
        assertPlanContains("select stddev(v1) from t0", "stddev_samp");
        assertPlanContains("select std(v1) from t0", "stddev_samp");
        assertPlanContains("select variance(v1) from t0", "var_samp");
        // the explicit population functions keep their meaning
        assertPlanContains("select stddev_pop(v1), var_pop(v1) from t0", "stddev_pop");
        // function names are case-insensitive
        assertPlanContains("select STDDEV(v1) from t0", "stddev_samp");
    }

    @Test
    public void testStringFunctions() throws Exception {
        // trap 2: || concatenates strings in Spark
        assertPlanContains("select ta || 'x' from tall", "concat");
        // trap 13: length counts characters in Spark, bytes in StarRocks
        assertPlanContains("select length(ta) from tall", "char_length");
        // the bytes of a binary are the same in both dialects
        assertPlanContains("select length(tk) from tall", "length");
        // trap 12: a start position of 0 is the first character in Spark
        assertPlanContains("select substring(ta, 0, 2) from tall", "substring", ", 1, 2)");
        // trap 10: the delimiter of split is a regular expression, the limit keeps the first parts
        assertPlanContains("select split(ta, ',', 2) from tall", "spark_split");
        assertPlanContains("select split(ta, ',') from tall", "split");
        assertPlanContains("select regexp_extract(ta, 'a(b)', 1) from tall", "regexp_extract");
        assertPlanContains("select regexp_replace(ta, 'a(b)', '$1') from tall", "regexp_replace");
        // trim(trimStr, str) takes the characters first
        assertPlanContains("select trim('x', ta) from tall", "trim");
        assertPlanContains("select trim(ta) from tall", "trim");
    }

    @Test
    public void testDateFunctions() throws Exception {
        // trap 3: date_add/date_sub return a DATE in Spark, a DATETIME in StarRocks
        assertPlanContains("select date_add(ti, 1) from tall", "days_add", "CAST");
        assertPlanContains("select date_sub(ti, 1) from tall", "days_sub", "CAST");
        assertPlanContains("select add_months(ti, 1) from tall", "add_months", "CAST");
        // trap 4: the pattern of date_format is a Java pattern; formatting keeps the % translation when it is
        // exactly equivalent, while parsing always runs the Spark backend parser
        assertPlanContains("select date_format(th, 'yyyy-MM-dd HH:mm:ss') from tall", "%Y-%m-%d %H:%i:%s");
        assertPlanContains("select to_date(ta, 'yyyy-MM-dd') from tall", "spark_to_date", "yyyy-MM-dd");
        assertPlanContains("select unix_timestamp(ta, 'yyyy-MM-dd') from tall", "spark_unix_timestamp",
                "yyyy-MM-dd");
        assertPlanContains("select from_unixtime(v1, 'yyyy') from t0", "spark_from_unixtime", "yyyy");
        // trap 17: trunc(date, format) is date_trunc(format, date)
        assertPlanContains("select trunc(ti, 'month') from tall", "date_trunc", "month");
        assertPlanContains("select date_trunc('day', th) from tall", "date_trunc");
    }

    @Test
    public void testCollectionFunctions() throws Exception {
        // trap 9: size(NULL) is -1; a map has a size too
        assertPlanContains("select size(c2) from test_array", "array_length");
        assertPlanContains("select size(c1) from test_map", "map_size");
        assertPlanContains("select size(null) from t0", "-1");
        // ANSI mode turns legacy.sizeOfNull off, so size(NULL) is NULL with the INT type (measured ansi_an_54 and
        // ansi_err_35, tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl lines 111 and 166) where StarRocks
        // rejected the NULL argument
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        try {
            String plan = getFragmentPlan("select size(null) from t0");
            Assertions.assertFalse(plan.contains("ifnull"), "size(NULL) is not -1 in ANSI mode:\n" + plan);
        } finally {
            connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        }
        // trap 8: a negative index counts from the end; since batch 3 element_at is the native collection element
        // access (the access kind carries Spark's negative index rule), so the plan keeps the index
        assertPlanContains("select element_at(c2, -1) from test_array", "c2[-1]");
        // trap 15: array_sort puts NULL last
        assertPlanContains("select array_sort(c1) from test_array", "array_filter");
        // trap 18: the lambda of transform/filter/exists comes second in Spark, first in StarRocks
        assertPlanContains("select transform(c2, x -> x + 1) from test_array", "array_map");
        assertPlanContains("select filter(c2, x -> x > 1) from test_array", "array_filter");
        assertPlanContains("select exists(c2, x -> x > 1) from test_array", "any_match");
        // trap 6: collect_list/collect_set drop NULL and return [] for an empty group; the native aggregates
        // implement both behaviours directly, without array_remove/coalesce or the _if combinator
        assertPlanContains("select collect_list(v1) from t0", "spark_collect_list");
        assertPlanNotContains("select collect_list(v1) from t0", "array_agg", "array_remove", "coalesce");
        assertPlanContains("select collect_set(v1) from t0", "spark_collect_set");
        assertPlanNotContains("select collect_set(v1) from t0", "array_agg", "array_remove", "coalesce");
        // array concatenation by ||
        assertPlanContains("select c2 || c2 from test_array", "array_concat");
    }

    @Test
    public void testMathFunctions() throws Exception {
        // trap 5: greatest/least skip NULL, the array functions skip NULL elements
        assertPlanContains("select greatest(v1, v2) from t0", "array_max");
        assertPlanContains("select least(v1, v2) from t0", "array_min");
        // trap 16: round(DOUBLE) returns a DOUBLE in Spark; batch 9 rounds its decimal form HALF_UP (mode 0)
        assertPlanContains("select round(tf) from tall", "spark_double_round(", ", 0, 0, ");
        assertPlanContains("select signum(tf) from tall", "sign");
    }

    @Test
    public void testUnsupportedFunctionsGiveTheReason() {
        // trap 14: the seed and the type rules of the hash functions differ, the values would be silently wrong
        analyzeFail("select hash(v1) from t0", "Murmur3");
        analyzeFail("select xxhash64(v1) from t0", "seed 42");
    }
}
