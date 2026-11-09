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
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pins the {@code regexp_*} and {@code slice} functions of the Spark dialect against the Spark 3.5.2 source
 * (catalyst expressions {@code RegExpExtract}, {@code RegExpExtractAll}, {@code RegExpSubStr}, {@code RegExpReplace}
 * and {@code Slice}): the alias, the default capture group, the group index check, the replacement syntax
 * translation, the start position, the RE2 compatibility rejection and the slice boundary rules.
 */
public class SparkRegexpSliceAlignmentTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static FunctionCallExpr function(String sql) {
        Expr expr = output(sql);
        Assertions.assertTrue(expr instanceof FunctionCallExpr, sql + " is " + expr.getClass());
        return (FunctionCallExpr) expr;
    }

    private static boolean hasFunction(Expr expr, String name) {
        if (expr instanceof FunctionCallExpr && name.equals(((FunctionCallExpr) expr).getFunctionName())) {
            return true;
        }
        for (Expr child : expr.getChildren()) {
            if (hasFunction(child, name)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void testRegexpLikeIsBooleanRegexp() throws Exception {
        Assertions.assertEquals("regexp", function("select regexp_like('abc', 'b')").getFunctionName());
        Assertions.assertEquals("regexp", function("select rlike('abc', 'b')").getFunctionName());
        assertPlanContains("select regexp_like('abc', 'b')", "regexp");
    }

    @Test
    public void testRegexpExtractDefaultsToGroupOne() throws Exception {
        // Spark: the capture group defaults to 1 when it is not passed
        FunctionCallExpr call = function("select regexp_extract('a1', '(a)(1)')");
        Assertions.assertEquals("regexp_extract", call.getFunctionName());
        Assertions.assertEquals(3, call.getChildren().size());
        Assertions.assertEquals(1, ((IntLiteral) call.getChild(2)).getValue());
    }

    @Test
    public void testRegexpExtractGroupOutOfRangeIsRejected() {
        // Spark raises REGEX_GROUP_INDEX when the index is greater than the group count of the pattern
        analyzeFail("select regexp_extract('a1', '(a)', 2)", "group index 2 is outside the range 0..1");
        analyzeFail("select regexp_extract_all('a1', '(a)', 3)", "group index 3 is outside the range 0..1");
    }

    @Test
    public void testRegexpSubstrIsNullIfOfGroupZero() throws Exception {
        // Spark: regexp_substr = nullif(regexp_extract(str, regexp, 0), ''), so an empty match is NULL too
        assertPlanContains("select regexp_substr('a1b2', '[0-9]')", "regexp_extract");
        analyzeFail("select regexp_substr('abc', '(?=a)')", "look-ahead");
    }

    @Test
    public void testRegexpReplaceTranslatesTheGroupReference() throws Exception {
        // Spark writes a group as $1, RE2 as \1; the replacement must be a constant
        FunctionCallExpr call = function("select regexp_replace('a1', '([a-z])', '$1$1')");
        Assertions.assertEquals("regexp_replace", call.getFunctionName());
        Assertions.assertEquals("\\1\\1", ((StringLiteral) call.getChild(2)).getValue());
        analyzeFail("select regexp_replace('a1', '([a-z])', v1) from t0",
                "the replacement of regexp_replace must be a constant");
    }

    @Test
    public void testRegexpReplaceStartPosition() throws Exception {
        // Spark 3.5 takes an optional positive start position: only the region from there is replaced
        FunctionCallExpr call = function("select regexp_replace('abcabc', 'b', 'x', 3)");
        Assertions.assertEquals("concat", call.getFunctionName());
        Assertions.assertTrue(hasFunction(call, "substr"));
        Assertions.assertTrue(hasFunction(call, "regexp_replace"));
        analyzeFail("select regexp_replace('abc', 'b', 'x', 0)",
                "the start position of regexp_replace must be a constant positive integer");
    }

    @Test
    public void testJavaOnlyRegexFeaturesAreRejected() throws Exception {
        analyzeFail("select regexp_like('abc', '(?=a)')", "look-ahead");
        analyzeFail("select regexp_extract('abc', '\\\\1')", "back-reference");
    }

    @Test
    public void testSlicePositiveStart() throws Exception {
        FunctionCallExpr call = function("select slice(array(1,2,3), 2, 2)");
        Assertions.assertEquals("array_slice", call.getFunctionName());
    }

    @Test
    public void testSliceNegativeStartClampsToEmpty() throws Exception {
        // Spark: slice(array(1,2,3), -5, 2) is [], the computed start is below 1; StarRocks would treat the
        // negative start as counting from the end, so the rewrite guards the lower bound
        FunctionCallExpr call = function("select slice(array(1,2,3), -5, 2)");
        Assertions.assertEquals("if", call.getFunctionName());
        Assertions.assertTrue(hasFunction(call, "array_length"));
        Assertions.assertTrue(hasFunction(call, "array_slice"));
    }

    @Test
    public void testSliceBoundaryErrors() {
        analyzeFail("select slice(array(1,2,3), 0, 2)", "a start of 0 is an error in Spark");
        analyzeFail("select slice(array(1,2,3), 2, -1)", "length must be greater than or equal to 0");
    }
}
