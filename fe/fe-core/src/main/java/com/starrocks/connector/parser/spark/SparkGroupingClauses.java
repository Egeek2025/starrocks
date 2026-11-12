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

import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads the shape of a GROUP BY clause from the parse tree. The expression builder needs two facts before the clause
 * itself is built (the SELECT list comes first): whether it is the single empty grouping set that Spark 4.2 plans as
 * a global aggregate, and which columns a {@code grouping_id()} without arguments stands for.
 */
final class SparkGroupingClauses {
    private SparkGroupingClauses() {
    }

    /**
     * {@code GROUP BY GROUPING SETS (())}: exactly one GROUPING SETS, which holds exactly one set, which is empty,
     * and no other GROUP BY expression.
     */
    static boolean isSingleEmptyGroupingSet(SparkSqlBaseParser.AggregationClauseContext ctx) {
        if (ctx == null || ctx.groupingExpressionsWithGroupingAnalytics.size() != 1) {
            return false;
        }
        SparkSqlBaseParser.GroupingAnalyticsContext analytics =
                ctx.groupingExpressionsWithGroupingAnalytics.get(0).groupingAnalytics();
        if (analytics == null || analytics.ROLLUP() != null || analytics.CUBE() != null
                || analytics.groupingElement().size() != 1) {
            return false;
        }
        SparkSqlBaseParser.GroupingSetContext set = analytics.groupingElement(0).groupingSet();
        return set != null && set.LEFT_PAREN() != null && set.expression().isEmpty();
    }

    /**
     * Whether the clause has ROLLUP, CUBE or GROUPING SETS in any spelling.
     */
    static boolean hasGroupingAnalytics(SparkSqlBaseParser.AggregationClauseContext ctx) {
        if (ctx == null) {
            return false;
        }
        if (ctx.groupingExpressionsWithGroupingAnalytics.isEmpty()) {
            return ctx.kind != null;
        }
        return ctx.groupingExpressionsWithGroupingAnalytics.stream().anyMatch(e -> e.groupingAnalytics() != null);
    }

    /**
     * The GROUP BY columns of a clause with ROLLUP, CUBE or GROUPING SETS, in order: the expressions written before
     * WITH ROLLUP / WITH CUBE / GROUPING SETS, or else the distinct expressions of the sets in order of appearance.
     * Spark 3.5 and 4.2 both define {@code grouping_id()} as {@code grouping_id} of these columns. Empty when the
     * clause is a plain GROUP BY, where {@code grouping_id()} is an error.
     */
    static List<SparkSqlBaseParser.ExpressionContext> groupingColumns(
            SparkSqlBaseParser.AggregationClauseContext ctx) {
        List<SparkSqlBaseParser.ExpressionContext> columns = new ArrayList<>();
        if (ctx == null) {
            return columns;
        }
        if (ctx.groupingExpressionsWithGroupingAnalytics.isEmpty()) {
            // GROUP BY a, b [WITH ROLLUP | WITH CUBE | GROUPING SETS (...)]
            if (ctx.kind != null) {
                columns.addAll(ctx.groupingExpressions);
            }
            return columns;
        }
        if (ctx.groupingExpressionsWithGroupingAnalytics.size() != 1
                || ctx.groupingExpressionsWithGroupingAnalytics.get(0).groupingAnalytics() == null) {
            return columns;
        }
        SparkSqlBaseParser.GroupingAnalyticsContext analytics =
                ctx.groupingExpressionsWithGroupingAnalytics.get(0).groupingAnalytics();
        Set<String> seen = new HashSet<>();
        if (analytics.ROLLUP() != null || analytics.CUBE() != null) {
            for (SparkSqlBaseParser.GroupingSetContext set : analytics.groupingSet()) {
                addDistinct(columns, seen, set);
            }
            return columns;
        }
        for (SparkSqlBaseParser.GroupingElementContext element : analytics.groupingElement()) {
            if (element.groupingSet() == null) {
                // a nested ROLLUP / CUBE is not supported by the builder, which reports it
                return new ArrayList<>();
            }
            addDistinct(columns, seen, element.groupingSet());
        }
        return columns;
    }

    private static void addDistinct(List<SparkSqlBaseParser.ExpressionContext> columns, Set<String> seen,
                                    SparkSqlBaseParser.GroupingSetContext set) {
        for (SparkSqlBaseParser.ExpressionContext expression : set.expression()) {
            // the same column twice is one column; the text without case and blanks stands for the expression
            String key = SparkParserUtils.originalText(expression).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            if (seen.add(key)) {
                columns.add(expression);
            }
        }
    }

    /**
     * The GROUP BY clause of the query term when it is a plain SELECT, null for set operations, parentheses, FROM
     * statements and everything else.
     */
    static SparkSqlBaseParser.AggregationClauseContext aggregationOf(SparkSqlBaseParser.QueryTermContext term) {
        if (!(term instanceof SparkSqlBaseParser.QueryTermDefaultContext)) {
            return null;
        }
        SparkSqlBaseParser.QueryPrimaryContext primary =
                ((SparkSqlBaseParser.QueryTermDefaultContext) term).queryPrimary();
        if (!(primary instanceof SparkSqlBaseParser.QueryPrimaryDefaultContext)) {
            return null;
        }
        SparkSqlBaseParser.QuerySpecificationContext spec =
                ((SparkSqlBaseParser.QueryPrimaryDefaultContext) primary).querySpecification();
        return spec instanceof SparkSqlBaseParser.RegularQuerySpecificationContext
                ? ((SparkSqlBaseParser.RegularQuerySpecificationContext) spec).aggregationClause() : null;
    }
}
