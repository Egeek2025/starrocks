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

import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.Call;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.NodePosition;

import java.util.List;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.sparkFn;

/**
 * Phase 2 batch 14 (batch14-p1-functions.md): the parse time part of {@code percentile_cont(p) WITHIN GROUP (ORDER BY
 * x)}, of the function forms {@code percentile_cont(...)} / {@code percentile_disc(...)}, and of the argument count
 * of {@code now}, {@code current_timestamp} and {@code localtimestamp}. The analysis time part (the type checks of
 * the WITHIN GROUP form and of {@code get}) is in {@link SparkFunctionRewriter}.
 *
 * <p>The expected values and error texts are the measured Spark 3.5.2 and 4.2.0 outputs of
 * {@code tools/spark-compat/diff/probes/p1_functions.sql} (research/evidence-p1fn, LEGACY, ansi=false). A Spark 4.2
 * text is written without its trailing {@code SQLSTATE: ...} and both without {@code ; line 1 pos 7}, as the earlier
 * batches do (format_number, batch 13).
 */
public final class SparkP1Functions {
    private static final String FUNCTIONS_URL = "https://spark.apache.org/docs/latest/sql-ref-functions.html";

    private SparkP1Functions() {
    }

    static void registerAll() {
        // only the names the user writes: percentile(x, p) and median(x) build the native percentile_cont call
        // themselves (SparkMathAggFunctions) and are not translated a second time
        register(FunctionSet.PERCENTILE_CONT, SparkP1Functions::functionForm);
        register(FunctionSet.PERCENTILE_DISC, SparkP1Functions::functionForm);
    }

    /**
     * The function form {@code percentile_cont(g, 0.5)} / {@code percentile_disc(g, 0.5)}: Spark 3.5 has no function
     * of these names ({@code p1_pc_function_form}, {@code p1_pd_function_form}: UNRESOLVED_ROUTINE) and Spark 4.2
     * registers them with the percentage as the only argument, the value coming from WITHIN GROUP (WRONG_NUM_ARGS).
     * A SemanticException is not a dialect error, so the statement is not handed to the StarRocks parser, whose
     * percentile_cont(x, p) would run.
     */
    private static Expr functionForm(Call c) {
        throw new SemanticException(functionFormMessage(c.name(), c.size(), SparkSemantics.current().isV42()),
                c.pos());
    }

    static String functionFormMessage(String name, int arguments, boolean v42) {
        if (!v42) {
            return "[UNRESOLVED_ROUTINE] Cannot resolve function `" + name + "` on search path [`system`.`builtin`, "
                    + "`system`.`session`, `spark_catalog`.`default`].";
        }
        if (arguments != 1) {
            return wrongNumArgsMessage(name, 1, arguments);
        }
        // not measured: the one argument form without WITHIN GROUP (audit-b14.md, section 7)
        return "[INVALID_WITHIN_GROUP_EXPRESSION.WITHIN_GROUP_MISSING] Invalid function `" + name + "` with WITHIN "
                + "GROUP. The function requires WITHIN GROUP (ORDER BY ...) in the Spark dialect.";
    }

    /**
     * {@code now(1)}, {@code current_timestamp(1)}, {@code localtimestamp(1)}: Spark takes no argument
     * ({@code p1_now_args}, {@code p1_now_args_others}, {@code p1_localtimestamp_args}, the same text in 3.5 and 4.2).
     * The native {@code now(p)} with a precision would run otherwise.
     */
    static Expr wrongNumArgs(Call c, int expected) {
        throw new SemanticException(wrongNumArgsMessage(c.name(), expected, c.size()), c.pos());
    }

    static String wrongNumArgsMessage(String name, int expected, int actual) {
        return "[WRONG_NUM_ARGS.WITHOUT_SUGGESTION] The `" + name + "` requires " + expected + " parameters but the "
                + "actual number is " + actual + ". Please, refer to '" + FUNCTIONS_URL + "' for a fix.";
    }

    /**
     * {@code percentile_cont(p) WITHIN GROUP (ORDER BY x [DESC])}: the Spark call {@code percentile_cont(x, p, desc)}
     * with a constant BOOLEAN third argument. The analysis checks the types and replaces it with the native
     * {@code percentile_cont(CAST(x AS DOUBLE), p')}, see {@link SparkFunctionRewriter}. The third argument tells it
     * apart from the native two argument call that percentile(x, p) and median(x) build; the function form a user
     * writes never reaches the analysis ({@link #functionForm}).
     *
     * <p>Batch 15: when the Spark texts of x and p are known ({@code SparkOutputNaming.renderExpression}), they follow
     * as two STRING constants, {@code percentile_cont(x, p, desc, 'x text', 'p text')}, for the analysis errors, which
     * print the expressions as Spark does ({@code percentile_cont(g, (0.5 + 0.6))}); the native call has none of them.
     */
    public static Expr percentileContWithinGroup(Expr value, Expr percentage, boolean descending, String valueText,
                                                 String percentageText, NodePosition pos) {
        List<Expr> args = Lists.newArrayList(value, percentage, new BoolLiteral(descending));
        if (valueText != null && percentageText != null) {
            args.add(new StringLiteral(valueText));
            args.add(new StringLiteral(percentageText));
        }
        return sparkFn(FunctionSet.PERCENTILE_CONT, args, pos);
    }

    /** {@code percentile_cont(p) WITHIN GROUP (...) OVER (...)}: Spark's frame is the whole partition. */
    public static String withinGroupOverMessage() {
        return "percentile_cont(p) WITHIN GROUP (ORDER BY x) with OVER is not supported in the Spark dialect; "
                + "compute it with GROUP BY and join the result back";
    }

    /**
     * {@code percentile_disc(p) WITHIN GROUP (...)}: Spark takes the first value whose cumulative distribution reaches
     * p and returns a DOUBLE; the native percentile_disc picks another value ({@code p1_pd_even}: Spark 2.0, native 3).
     */
    public static String percentileDiscMessage() {
        return "percentile_disc(p) WITHIN GROUP (ORDER BY x) is not supported in the Spark dialect: Spark's discrete "
                + "percentile differs from the native percentile_disc";
    }
}
