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

import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.AnalyzeState;
import com.starrocks.sql.analyzer.ExpressionAnalyzer;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.Expr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Batch 27 Z10/Z11: expressions of Spark clauses that the dialect does not plan but Spark resolves. DISTRIBUTE BY,
 * SORT BY and CLUSTER BY of a subquery and the columns of the REPARTITION, REPARTITION_BY_RANGE and REBALANCE hints
 * change only the partitioning or the order within a partition, so the plan drops them; Spark still resolves them
 * against the query block (a column of the select list or of FROM, measured on 3.5.2 and 4.2.0), and a column that
 * does not exist is an error there. The parser keeps them per query block here; the analyzer of the block analyzes
 * a copy of each in the ORDER BY scope of the block and discards it (QueryAnalyzer, one hook line after the
 * SelectAnalyzer). Nothing reaches the plan.
 *
 * <p>The map holds the block weakly: an entry lives as long as the AST of its statement. A block that an analysis
 * rule copies loses its entry, which skips only the check.
 */
public final class SparkDroppedClauses {
    private static final Map<SelectRelation, List<Expr>> DROPPED = Collections.synchronizedMap(new WeakHashMap<>());

    private SparkDroppedClauses() {
    }

    static void attach(SelectRelation relation, List<Expr> expressions) {
        if (expressions.isEmpty()) {
            return;
        }
        DROPPED.merge(relation, new ArrayList<>(expressions), (old, added) -> {
            List<Expr> all = new ArrayList<>(old);
            all.addAll(added);
            return all;
        });
    }

    static List<Expr> of(SelectRelation relation) {
        List<Expr> expressions = DROPPED.get(relation);
        return expressions == null ? List.of() : expressions;
    }

    /**
     * Analyzes a copy of every dropped expression of the block in its ORDER BY scope (the select list, then FROM);
     * an unknown column raises the analysis error of any other clause. A fresh AnalyzeState keeps the block's own
     * analysis untouched.
     */
    static void analyze(SelectRelation relation, Scope orderScope, ConnectContext session) {
        for (Expr expression : of(relation)) {
            ExpressionAnalyzer.analyzeExpression(expression.clone(), new AnalyzeState(), orderScope, session);
        }
    }
}
