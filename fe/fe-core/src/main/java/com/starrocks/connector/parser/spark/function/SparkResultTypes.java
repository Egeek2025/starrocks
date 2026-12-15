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

package com.starrocks.connector.parser.spark.function;

import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.GroupingFunctionCallExpr;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Batch 18 (batch18-semantics-types.md 1.2, audit-b18.md 2.6): the functions whose value the native function computes
 * as Spark does but with another result type. The analyzed call is wrapped in an explicit cast to the Spark type, so
 * {@code typeof}, a view's column, a CTAS column and the overflow of the arithmetic on the result follow Spark
 * (measured on Spark 3.5.2 and 4.2.0, LEGACY and ANSI, probes/b18_semantics.sql):
 * <ul>
 *   <li>S7: {@code year}, {@code month}, {@code day}, {@code dayofmonth}, {@code hour}, {@code minute} and
 *   {@code second} are INT (b18_parts_types; the native year is SMALLINT, the others TINYINT), and so are the
 *   {@code EXTRACT}/{@code date_part} fields that the parser and the native date_part rewrite turn into these calls
 *   (b18_extract_types). {@code year(d) * 1000000} is an INT product that wraps (LEGACY) or raises (ANSI) like
 *   Spark's (b18_parts_overflow), where the SMALLINT/TINYINT operand widened it before. The other date parts
 *   (dayofweek, dayofyear, weekofyear, quarter, weekday) are INT natively.</li>
 *   <li>S8: {@code row_number}, {@code rank}, {@code dense_rank} and {@code ntile} are INT window functions in Spark
 *   (b18_win_types; the native ones are BIGINT); the AnalyticExpr is cast, so {@code row_number() OVER (...) *
 *   2147483647} wraps like Spark (b18_win_overflow). A partition above 2147483647 rows, where Spark's INT counter
 *   wraps, would be NULL here (the native cast of an out of range BIGINT): not reachable in practice.</li>
 *   <li>S9: {@code grouping(col)} is TINYINT in Spark (b18_grouping_types; the native one is BIGINT);
 *   {@code grouping_id} is BIGINT in both.</li>
 * </ul>
 * The cast is the native CastExpr, so a stored definition reads it back with the same type in every session.
 */
public final class SparkResultTypes {
    private static final Set<String> INT_DATE_PARTS = Set.of("year", "month", "day", "dayofmonth", "hour", "minute",
            "second");

    private static final Set<String> INT_WINDOW_FUNCTIONS = Set.of("row_number", "rank", "dense_rank", "ntile");

    private static final String GROUPING = "grouping";

    private static final Set<String> NAMES;

    static {
        Set<String> names = new TreeSet<>(INT_DATE_PARTS);
        names.addAll(INT_WINDOW_FUNCTIONS);
        names.add(GROUPING);
        NAMES = Collections.unmodifiableSet(names);
    }

    private SparkResultTypes() {
    }

    /** The Spark function names whose result type is cast at analysis time (a disposition of their own). */
    public static Set<String> names() {
        return NAMES;
    }

    /**
     * The cast of an analyzed Spark date part call or {@code grouping(col)} to its Spark type.
     *
     * @return the cast, or null when the call is something else or already has the Spark type
     */
    public static Expr castFunction(FunctionCallExpr call, SparkFunctionRewriter.Context ctx) {
        String name = call.getFunctionName() == null ? "" : call.getFunctionName().toLowerCase(Locale.ROOT);
        if (call instanceof GroupingFunctionCallExpr) {
            if (!GROUPING.equals(name) || SparkSemantics.of(call) == null) {
                return null;
            }
            return castTo(IntegerType.TINYINT, call, ctx);
        }
        if (!call.isSparkDialect() || !INT_DATE_PARTS.contains(name) || call.getType() == null
                || !(call.getType().isTinyint() || call.getType().isSmallint())) {
            return null;
        }
        return castTo(IntegerType.INT, call, ctx);
    }

    /**
     * The cast of an analyzed Spark {@code row_number}/{@code rank}/{@code dense_rank}/{@code ntile} window to INT.
     *
     * @return the cast, or null for any other window
     */
    public static Expr castAnalytic(AnalyticExpr analytic, SparkFunctionRewriter.Context ctx) {
        FunctionCallExpr call = analytic.getFnCall();
        String name = call.getFunctionName() == null ? "" : call.getFunctionName().toLowerCase(Locale.ROOT);
        if (!INT_WINDOW_FUNCTIONS.contains(name) || analytic.getType() == null || !analytic.getType().isBigint()) {
            return null;
        }
        return castTo(IntegerType.INT, analytic, ctx);
    }

    private static Expr castTo(Type type, Expr expr, SparkFunctionRewriter.Context ctx) {
        if (type.equals(expr.getType())) {
            return null;
        }
        // explicit, so a view stores it (SparkExprs#cast)
        CastExpr cast = SparkExprs.cast(type, expr);
        ctx.analyze(cast);
        return cast;
    }
}
