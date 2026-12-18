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

import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.expression.BoolLiteral;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * Batch 31 (audit-b31-fix2.md, P31-5, Q2): Spark's NATURAL JOIN is a USING join on the columns that both sides
 * have (Analyzer.commonNaturalJoinProcessing, 3.5.2 and 4.2.0), in the order of the left side. The names are
 * compared as written ({@code intersect} of the names: {@code k} and {@code K} are two columns, measured on both
 * versions). NATURAL SEMI/ANTI and NATURAL CROSS are errors in Spark and in the parser. The parser cannot know the
 * columns, so it leaves an empty {@link Columns} list as the USING list of the join, and the analysis of the join
 * fills it in once the scopes of both sides are known ({@code QueryAnalyzer#visitJoin} calls {@link #resolve} before
 * it reads the USING list). Without a common column the join has no condition: a cross product, or ON TRUE for an
 * outer join, as in Spark.
 */
public final class SparkNaturalJoin {
    private SparkNaturalJoin() {
    }

    /** The USING list of a NATURAL join, empty until {@link #resolve} fills it in. */
    public static final class Columns extends ArrayList<String> {
    }

    /**
     * Fills in the USING list of a NATURAL join; does nothing for any other join.
     */
    public static void resolve(JoinRelation join, Scope left, Scope right) {
        if (!(join.getUsingColNames() instanceof Columns)) {
            return;
        }
        Columns columns = (Columns) join.getUsingColNames();
        columns.clear();
        Set<String> rightNames = new HashSet<>();
        for (Field field : right.getRelationFields().getAllFields()) {
            if (field.getName() != null && field.isVisible()) {
                rightNames.add(field.getName());
            }
        }
        for (Field field : left.getRelationFields().getAllFields()) {
            String name = field.getName();
            if (name != null && field.isVisible() && rightNames.contains(name) && !columns.contains(name)) {
                columns.add(name);
            }
        }
        if (columns.isEmpty()) {
            join.setUsingColNames(null);
            if (join.getOnPredicate() == null && !join.getJoinOp().isCrossJoin()) {
                join.setOnPredicate(new BoolLiteral(true));
            }
        }
    }
}
