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

package com.starrocks.sql.plan;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

/**
 * A correlated subquery in the ON clause is applied to the side of the join it refers to. Which side was decided by
 * the field of the join at the index of the correlated column; that index counts the fields of both sides, but a semi
 * or anti join has the fields of its left side only (x LEFT SEMI JOIN y ON x1 = y1 AND EXISTS (... z2 = y2) failed
 * with "Index 3 out of bounds", shown as "Unknown error" once the JVM drops the message of a repeated exception), and
 * a nested join on the left has no alias to compare ("Cannot find field ... in outer scope"). The side is decided by
 * the index: below the number of fields of the left side it is the left one.
 * The subquery must be joined to the side it refers to only: the scans below the join that evaluates its correlation
 * include that side and none of the other one. Columns: t0 v1-v3, t1 v4-v6, t2 v7-v9, t3 v10-v12.
 */
public class SubqueryInSemiAntiJoinOnTest extends PlanTestBase {

    private static final Pattern T0 = Pattern.compile(": v[123][,\\]]");
    private static final Pattern T1 = Pattern.compile(": v[456][,\\]]");
    private static final Pattern T2 = Pattern.compile(": v[789][,\\]]");

    /** The lines of the logical plan below (and including) the first join whose predicates use both columns. */
    private static String joinOf(String plan, String column, String outerColumn) {
        Pattern first = Pattern.compile(": " + column + "\\b");
        Pattern second = Pattern.compile(": " + outerColumn + "\\b");
        String[] lines = plan.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (!line.contains("JOIN (") || !first.matcher(line).find() || !second.matcher(line).find()) {
                continue;
            }
            int indent = line.indexOf(line.trim());
            StringBuilder subtree = new StringBuilder(line).append('\n');
            for (int j = i + 1; j < lines.length && lines[j].indexOf(lines[j].trim()) > indent; j++) {
                subtree.append(lines[j]).append('\n');
            }
            return subtree.toString();
        }
        Assertions.fail("no join on " + column + " and " + outerColumn + ":\n" + plan);
        return null;
    }

    private static boolean scans(String subtree, Pattern table) {
        for (String line : subtree.split("\n")) {
            if (line.contains("SCAN (") && table.matcher(line).find()) {
                return true;
            }
        }
        return false;
    }

    private void assertAppliedTo(String sql, String column, String outerColumn, Pattern side, Pattern other)
            throws Exception {
        String plan = getLogicalFragmentPlan(sql);
        String subtree = joinOf(plan, column, outerColumn);
        Assertions.assertTrue(scans(subtree, side), sql + "\n" + plan);
        Assertions.assertFalse(scans(subtree, other), sql + "\n" + plan);
    }

    @Test
    public void subqueryOfTheRightSideOfASemiOrAntiJoin() throws Exception {
        String[] sqls = {
                // D7, D7b, D8: the right side of a LEFT SEMI/ANTI join is filtered by the subquery
                "select * from t0 left semi join t1 on v1 = v4 and exists (select * from t2 where v8 = v5)",
                "select * from t0 left semi join t1 on v1 = v4 and not exists (select * from t2 where v8 = v5)",
                "select * from t0 left anti join t1 on v1 = v4 and v5 in (select v7 from t2 where v8 = v5)",
                // D3: RIGHT SEMI, the same; D1, D2: RIGHT ANTI keeps the rows of t1, the subquery is a boolean of t1
                "select * from t0 right semi join t1 on v1 = v4 and exists (select * from t2 where v8 = v5)",
                "select * from t0 right anti join t1 on v1 = v4 and exists (select * from t2 where v8 = v5)",
                "select * from t0 right anti join t1 on v1 = v4 and v5 in (select v7 from t2 where v8 = v5)",
        };
        for (String sql : sqls) {
            assertAppliedTo(sql, "v8", "v5", T1, T0);
        }
    }

    @Test
    public void subqueryOfANestedJoinOnTheLeft() throws Exception {
        // the left side is a join without an alias: correlated to t0 below it, or to the right side t2
        assertAppliedTo("select * from t0 join t1 on v1 = v4 left semi join t2 on v1 = v7 "
                + "and exists (select * from t3 where v11 = v2)", "v11", "v2", T0, T2);
        assertAppliedTo("select * from t0 join t1 on v1 = v4 join t2 on v1 = v7 "
                + "and exists (select * from t3 where v11 = v5)", "v11", "v5", T1, T2);
        assertAppliedTo("select * from t0 join t1 on v1 = v4 left semi join t2 on v1 = v7 "
                + "and exists (select * from t3 where v11 = v8)", "v11", "v8", T2, T0);
    }

    @Test
    public void subqueryOfTheLeftSideIsUnchanged() throws Exception {
        assertAppliedTo("select * from t0 left semi join t1 on v1 = v4 and exists (select * from t2 where v8 = v2)",
                "v8", "v2", T0, T1);
        assertAppliedTo("select * from t0 join t1 on v1 = v4 and v2 in (select v7 from t2 where v8 = v3)",
                "v8", "v3", T0, T1);
    }

    /**
     * The subquery is the whole ON condition and filters the input whose rows the join does not keep: no predicate is
     * left, and the join is one ON TRUE of its own type and not a cross join (which lost the rows that an outer join
     * keeps, repeated those of a semi join and gave the opposite of an anti join).
     */
    @Test
    public void subqueryThatIsTheWholeOnCondition() throws Exception {
        String[][] joins = {
                {"left join", "v4", "OUTER JOIN"}, {"right join", "v1", "OUTER JOIN"},
                {"left semi join", "v4", "SEMI JOIN"}, {"left semi join", "v1", "SEMI JOIN"},
                {"right semi join", "v4", "SEMI JOIN"}, {"right semi join", "v1", "SEMI JOIN"},
                {"left anti join", "v4", "ANTI JOIN"}, {"right anti join", "v1", "ANTI JOIN"}};
        // the optimizer may swap the inputs: test_spark_b33_native_join_on_subquery checks which rows are kept
        for (String[] join : joins) {
            for (String on : new String[] {"%s in (select v7 from t2)", "%s not in (select v7 from t2)",
                    "exists (select 1 from t2 where v7 = %s)", "not exists (select 1 from t2 where v7 = %s)",
                    "%1$s in (select v7 from t2) and %1$s not in (select v10 from t3)",
                    "%s in (select v7 from t2) and true"}) {
                String sql = "select * from t0 " + join[0] + " t1 on " + String.format(on, join[1]);
                String plan = getFragmentPlan(sql);
                Pattern joinOp = Pattern.compile("NESTLOOP JOIN\\s+\\|  join op: (LEFT|RIGHT) " + join[2] + "\\b");
                Assertions.assertTrue(joinOp.matcher(plan).find(), sql + "\n" + plan);
                Assertions.assertFalse(plan.contains("CROSS JOIN"), sql + "\n" + plan);
            }
        }
        assertContains(getFragmentPlan("select * from t0 join t1 on v4 in (select v7 from t2)"), "CROSS JOIN");
    }
}
