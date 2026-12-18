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

import com.google.common.collect.Lists;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.parser.NodePosition;

/**
 * Batch 31 (audit-b31-fix3.md, P31-12, R1 cluster M): {@code CASE WHEN condition THEN value END}, the argument that
 * {@code agg(value) FILTER (WHERE condition)} becomes. It is a CaseExpr in every respect; the class only tells the
 * analysis (SparkDialectHooks#afterVisit) that the condition came from a FILTER clause, which Spark requires to be a
 * BOOLEAN: {@code sum(x) FILTER (WHERE str)} is INVALID_AGGREGATE_FILTER.NOT_BOOLEAN in 4.2.0 and "FILTER expression
 * is not of type boolean" in 3.5.2, where StarRocks cast the string to BOOLEAN.
 */
public class SparkFilterCaseExpr extends CaseExpr {
    public SparkFilterCaseExpr(Expr condition, Expr value, NodePosition pos) {
        super(null, Lists.newArrayList(new CaseWhenClause(condition, value)), null, pos);
    }

    private SparkFilterCaseExpr(SparkFilterCaseExpr other) {
        super(other);
    }

    @Override
    public Expr clone() {
        return new SparkFilterCaseExpr(this);
    }
}
