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

import com.starrocks.qe.SqlModeHelper;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.FloatType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 2 batch 3 (T3), the {@code try_*} family. In Spark a {@code try_*} function is the TRY form of the
 * corresponding raising function: the analyzer rewrites it to the same {@code spark_*} function with
 * {@code eval_mode = 2}. The set of names is versioned ({@code research/evidence-p2/out-t3b-35-*.txt} versus
 * {@code out-t3b-42-true.txt}):
 * <ul>
 *   <li>3.5 already has try_add, try_subtract, try_multiply, try_divide, try_sum, try_avg, try_element_at,
 *   try_to_number and try_to_timestamp;</li>
 *   <li>4.2 adds try_mod, try_parse_url and try_to_date. A 3.5 statement keeps them
 *   unsupported (the exact message is not fixed by the batch or the contract).</li>
 * </ul>
 * N4 keeps {@code try_to_number} and {@code try_make_timestamp} out of this batch: their base functions
 * ({@code to_number}, {@code make_timestamp}) are not supported in the Spark dialect either, so a try variant
 * has no meaning yet. Both stay rejected in 3.5 and 4.2 and are registered as a pre-existing gap in the harness.
 * The contract (/tmp/t3-contract.md sections 12, 13) records that decision.
 * The functions no longer depend on the sql_mode division-by-zero bit (N-S9), so setting the bit must not change
 * the rewrite.
 */
public class SparkTryFunctionVersionTest extends SparkTestBase {

    private long savedSqlMode;

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @BeforeEach
    public void save() {
        savedSqlMode = connectContext.getSessionVariable().getSqlMode();
    }

    @AfterEach
    public void restore() {
        connectContext.getSessionVariable().setSparkVersion("3.5");
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        connectContext.getSessionVariable().setSqlMode(savedSqlMode);
    }

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static FunctionCallExpr findFunction(Expr root, String name) {
        if (root instanceof FunctionCallExpr && name.equalsIgnoreCase(((FunctionCallExpr) root).getFunctionName())) {
            return (FunctionCallExpr) root;
        }
        for (Expr child : root.getChildren()) {
            FunctionCallExpr found = findFunction(child, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static long evalMode(FunctionCallExpr call) {
        Expr mode = call.getChild(call.getChildren().size() - 1);
        while (mode instanceof CastExpr) {
            mode = mode.getChild(0);
        }
        Assertions.assertTrue(mode instanceof IntLiteral,
                "the last argument of " + call.getFunctionName() + " is not a constant: "
                        + mode.getClass().getName());
        return ((IntLiteral) mode).getLongValue();
    }

    private static void assertTryRewrite(String sql, String function) {
        Expr expr = output(sql);
        FunctionCallExpr call = findFunction(expr, function);
        Assertions.assertNotNull(call, sql + " did not become " + function + ": " + ExprToSql.toSql(expr));
        Assertions.assertEquals(SparkEvalMode.TRY.code(), evalMode(call), sql + " must use eval_mode TRY");
    }

    @Test
    public void testThirtyFiveTryFunctionsAreSupported() {
        connectContext.getSessionVariable().setSparkVersion("3.5");
        assertTryRewrite("select try_add(v1, v2) from t0", "spark_add");
        assertTryRewrite("select try_subtract(v1, v2) from t0", "spark_subtract");
        assertTryRewrite("select try_multiply(v1, v2) from t0", "spark_multiply");
        assertTryRewrite("select try_divide(v1, v2) from t0", "spark_divide");
        assertTryRewrite("select try_sum(v1) from t0", "spark_sum");
        // a DECIMAL of more than 28 digits keeps spark_avg; up to 28 digits the TRY mode is on the native sum /
        // count division (batch 6)
        assertTryRewrite("select try_avg(cast(tj as decimal(30, 3))) from tall", "spark_avg");
        assertTryRewrite("select try_avg(tj) from tall", "spark_decimal_divide");
        // the contract (section 2) gives spark_to_timestamp the (value, format, eval_mode) signature
        assertTryRewrite("select try_to_timestamp('x', 'yyyy-MM-dd HH:mm:ss') from t0", "spark_to_timestamp");
    }

    @Test
    public void testTryAvgNeverRaises() {
        // batch3-T3 §1.12 and contract section 5: an integer avg never raises and has no spark_avg overload, so an
        // integer try_avg stays the native avg; the DECIMAL one is asserted by testThirtyFiveTryFunctionsAreSupported
        for (boolean ansi : new boolean[] {true, false}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            Expr avg = output("select try_avg(v1) from t0");
            Assertions.assertEquals(FloatType.DOUBLE, avg.getType(), "ansi=" + ansi);
        }
    }

    @Test
    public void testTryElementAtIsNotOutOfBoundsChecked() {
        // try_element_at is the TRY form: an invalid index is NULL in both modes
        Expr expr = output("select try_element_at(array(1, 2), 5) from t0");
        List<CollectionElementExpr> elements = new ArrayList<>();
        collectElements(expr, elements);
        Assertions.assertEquals(1, elements.size());
        Assertions.assertFalse(elements.get(0).isCheckIsOutOfBounds());
        // contract section 6: try_element_at uses the LEGACY element_at kind, index 0 still raises
        Assertions.assertEquals(CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY,
                elements.get(0).getSparkArrayAccess());
    }

    private static void collectElements(Expr expr, List<CollectionElementExpr> out) {
        if (expr instanceof CollectionElementExpr) {
            out.add((CollectionElementExpr) expr);
        }
        for (Expr child : expr.getChildren()) {
            collectElements(child, out);
        }
    }

    /**
     * A statement must not silently apply a function the batch keeps unsupported. The exact rejection text is not
     * fixed by the batch or the contract, so only the failure itself is asserted here (currently {@code try_mod}
     * resolves through its {@code mod} alias even in 3.5, which this test rejects).
     */
    private static void assertUnsupported(String sql) {
        Assertions.assertThrows(RuntimeException.class, () -> analyzeSuccess(sql), sql);
    }

    @Test
    public void testFortyTwoOnlyFunctionsAreAbsentInThirtyFive() {
        connectContext.getSessionVariable().setSparkVersion("3.5");
        assertUnsupported("select try_mod(5, 0) from t0");
        assertUnsupported("select try_parse_url('http://a b', 'HOST') from t0");
        assertUnsupported("select try_make_timestamp(2026, 13, 1, 0, 0, 0) from t0");
        assertUnsupported("select try_to_date('2026-01-01', 'yyyy-MM-dd') from t0");
    }

    @Test
    public void testFortyTwoAddsTheNewTryFunctions() {
        connectContext.getSessionVariable().setSparkVersion("4.2");
        assertTryRewrite("select try_mod(5, 0) from t0", "spark_remainder");
        assertTryRewrite("select try_parse_url('http://a b', 'HOST') from t0", "spark_parse_url");
        assertTryRewrite("select try_to_date('2026-01-01', 'yyyy-MM-dd') from t0", "spark_to_date");
    }

    @Test
    public void testTryToNumberAndTryMakeTimestampStayRejected() {
        // N4: both are out of this batch, in both versions, and are registered as a pre-existing harness gap
        for (String version : new String[] {"3.5", "4.2"}) {
            connectContext.getSessionVariable().setSparkVersion(version);
            assertUnsupported("select try_to_number('12', '99') from t0");
            assertUnsupported("select try_make_timestamp(2026, 1, 1, 0, 0, 0) from t0");
        }
    }

    @Test
    public void testTryDivideAndTryModIgnoreTheSqlModeDivisionBit() {
        // N-S9: the old try_divide was an ArithmeticExpr and the old try_mod an alias of mod, so both followed
        // sql_mode's ERROR_FOR_DIVISION_BY_ZERO. The rewrite must not depend on that bit.
        connectContext.getSessionVariable().setSparkVersion("4.2");
        connectContext.getSessionVariable().setSqlMode(SqlModeHelper.MODE_ERROR_FOR_DIVISION_BY_ZERO
                | SqlModeHelper.MODE_ERROR_IF_OVERFLOW);
        assertTryRewrite("select try_divide(v1, v2) from t0", "spark_divide");
        assertTryRewrite("select try_mod(v1, v2) from t0", "spark_remainder");
        // and with ANSI mode on the TRY form still returns NULL instead of raising
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        assertTryRewrite("select try_divide(v1, v2) from t0", "spark_divide");
        assertTryRewrite("select try_mod(v1, v2) from t0", "spark_remainder");
    }
}
