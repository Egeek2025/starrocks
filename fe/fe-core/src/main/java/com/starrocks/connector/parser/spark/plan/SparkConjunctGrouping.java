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

package com.starrocks.connector.parser.spark.plan;

import com.starrocks.connector.parser.spark.SparkRaisingFunctions;
import com.starrocks.planner.FileTableScanNode;
import com.starrocks.planner.HdfsScanNode;
import com.starrocks.planner.HudiScanNode;
import com.starrocks.planner.KuduScanNode;
import com.starrocks.planner.NestLoopJoinNode;
import com.starrocks.planner.PaimonScanNode;
import com.starrocks.planner.PlanFragment;
import com.starrocks.planner.PlanNode;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.sql.plan.HDFSScanNodePredicates;
import com.starrocks.type.BooleanType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Keeps a raising Spark conjunct inside one AND expression with the guards ordered before it, on every plan node
 * (phase 2 batch 5a, solution A: {@code batch5a-isolation.md} section 3, {@code audit-b5a-conjuncts.md}).
 *
 * <p>The backend evaluates every conjunct of a node over the whole chunk ({@code ExecNode::eval_conjuncts}, and
 * {@code eval_conjuncts_into_filter} in the file readers), so {@code x <> 0} and {@code 10 div x > 1} as two
 * conjuncts compute the division on the row where {@code x = 0} and raise DIVIDE_BY_ZERO; Spark evaluates the right
 * side of AND only on the rows its left side keeps. Inside one AND expression the backend's Spark lazy evaluation
 * gives the Spark order. The pass runs once on the translated plan, after every visit method has filled the
 * conjuncts and before {@code finalizeFragments}, so it covers every node type at one place.
 *
 * <p>Whether a conjunct raises is decided on the expression ({@link SparkRaisingFunctions#containsRaisingFunction}:
 * the ANSI {@code eval_mode} the node carries, the always raising functions, the raising array accesses), not on
 * the session: a plan of the StarRocks dialect has no such node, so it is never changed, and a Spark view analyzed
 * under ANSI keeps its protection in any session (review R6).
 */
public final class SparkConjunctGrouping {

    private SparkConjunctGrouping() {
    }

    /** Regroups the conjuncts of every plan node of every fragment, in place. */
    public static void apply(ExecPlan plan) {
        // an ExchangeNode keeps the root of its input fragment as a child, so a node is reachable from two
        // fragments; regrouping a list twice would copy the guards twice, hence the identity sets
        Set<PlanNode> visitedNodes = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<List<Expr>> visitedLists = Collections.newSetFromMap(new IdentityHashMap<>());
        for (PlanFragment fragment : plan.getFragments()) {
            visit(fragment.getPlanRoot(), visitedNodes, visitedLists);
        }
    }

    private static void visit(PlanNode node, Set<PlanNode> visitedNodes, Set<List<Expr>> visitedLists) {
        if (node == null || !visitedNodes.add(node)) {
            return;
        }
        if (!hasRuntimeFilterOnConjuncts(node)) {
            regroupInPlace(node.getConjuncts(), visitedLists);
        }
        HDFSScanNodePredicates scanPredicates = nonPartitionPredicates(node);
        if (scanPredicates != null) {
            regroupInPlace(scanPredicates.getNonPartitionConjuncts(), visitedLists);
        }
        for (PlanNode child : node.getChildren()) {
            visit(child, visitedNodes, visitedLists);
        }
    }

    /**
     * A nested loop join builds its runtime filters from {@code join_conjuncts ++ conjuncts} by position
     * ({@code RuntimeFilterDescription.exprOrder}, read back by {@code CrossJoinNode::rewrite_runtime_filter}), and
     * the positions are fixed when the join is translated. Regrouping would move them, so such a join keeps its
     * conjuncts (a known gap, {@code audit-b5a-conjuncts.md} section 5).
     */
    private static boolean hasRuntimeFilterOnConjuncts(PlanNode node) {
        return node instanceof NestLoopJoinNode && !((NestLoopJoinNode) node).getBuildRuntimeFilters().isEmpty();
    }

    /**
     * The scans whose {@code toThrift} sends {@code nonPartitionConjuncts} to the backend in place of the node
     * conjuncts ({@code HdfsScanNode.setNonPartitionConjunctsToThrift}).
     */
    private static HDFSScanNodePredicates nonPartitionPredicates(PlanNode node) {
        if (node instanceof HdfsScanNode) {
            return ((HdfsScanNode) node).getScanNodePredicates();
        }
        if (node instanceof HudiScanNode) {
            return ((HudiScanNode) node).getScanNodePredicates();
        }
        if (node instanceof FileTableScanNode) {
            return ((FileTableScanNode) node).getScanNodePredicates();
        }
        if (node instanceof KuduScanNode) {
            return ((KuduScanNode) node).getScanNodePredicates();
        }
        if (node instanceof PaimonScanNode) {
            return ((PaimonScanNode) node).getScanNodePredicates();
        }
        return null;
    }

    private static void regroupInPlace(List<Expr> conjuncts, Set<List<Expr>> visitedLists) {
        if (conjuncts == null || conjuncts.isEmpty() || !visitedLists.add(conjuncts)) {
            return;
        }
        List<Expr> regrouped = regroup(conjuncts);
        if (regrouped != conjuncts) {
            conjuncts.clear();
            conjuncts.addAll(regrouped);
        }
    }

    /**
     * The conjuncts {@code c[0..n-1]}, in the optimizer's order, regrouped. With {@code first} and {@code last}
     * the positions of the first and the last raising conjunct, the result is
     * {@code [copy(c0), ..., copy(c[first-1]), c0 AND ... AND c[last], c[last+1], ..., c[n-1]]}:
     * <ul>
     *   <li>the AND chain starts at {@code c0} and keeps the order, left associative, so the backend still evaluates
     *   {@code c0} first on every row, and a raising conjunct only on the rows every conjunct before it keeps;</li>
     *   <li>only the conjuncts before the first raising one are copied (they raise nothing): their copies still
     *   reach the storage predicates, the zone map and the remote pushdown. A conjunct between two raising ones is
     *   not copied, because dropping a row on it early would hide the error Spark raises on that row;</li>
     *   <li>the conjuncts after the last raising one stay independent.</li>
     * </ul>
     * Returns the same list when nothing changes: no raising conjunct, or only {@code c0} raises.
     */
    public static List<Expr> regroup(List<Expr> conjuncts) {
        int first = -1;
        int last = -1;
        for (int i = 0; i < conjuncts.size(); i++) {
            if (SparkRaisingFunctions.containsRaisingFunction(conjuncts.get(i))) {
                if (first < 0) {
                    first = i;
                }
                last = i;
            }
        }
        if (last <= 0) {
            return conjuncts;
        }
        List<Expr> result = new ArrayList<>(conjuncts.size() - last + first);
        for (int i = 0; i < first; i++) {
            result.add(conjuncts.get(i).clone());
        }
        Expr grouped = conjuncts.get(0);
        for (int i = 1; i <= last; i++) {
            CompoundPredicate and = new CompoundPredicate(CompoundPredicate.Operator.AND, grouped, conjuncts.get(i));
            and.setType(BooleanType.BOOLEAN);
            grouped = and;
        }
        result.add(grouped);
        result.addAll(conjuncts.subList(last + 1, conjuncts.size()));
        return result;
    }
}
