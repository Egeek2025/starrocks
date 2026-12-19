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
 * have (Analyzer.commonNaturalJoinProcessing, 3.5.2 and 4.2.0), in the order of the left side. Spark 3.5.2 compares
 * the names as written ({@code A} and {@code a} are two columns); Spark 4.2.0 compares them with the resolver of
 * spark.sql.caseSensitive, false in the dialect, so {@code A} and {@code a} are one column named as on the left
 * (batch 31 P31-24: hpdev harness probe v42_natural_join_case and local runs of both versions, {@code select * from
 * (select 1 A, 2 b) x natural join (select 1 a, 3 c) y} is {@code A b a c} in 3.5.2 and {@code A b c} in 4.2.0).
 * NATURAL SEMI/ANTI and NATURAL CROSS are errors in Spark and in the parser. The parser cannot know the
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
        boolean ignoreCase = join.getDialectContext() instanceof SparkSemantics semantics && semantics.isV42();
        Set<String> rightNames = new HashSet<>();
        for (Field field : right.getRelationFields().getAllFields()) {
            if (field.getName() != null && field.isVisible()) {
                rightNames.add(ignoreCase ? field.getName().toLowerCase() : field.getName());
            }
        }
        Set<String> taken = new HashSet<>();
        for (Field field : left.getRelationFields().getAllFields()) {
            String name = field.getName();
            String key = name == null ? null : ignoreCase ? name.toLowerCase() : name;
            if (name != null && field.isVisible() && rightNames.contains(key) && taken.add(key)) {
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
