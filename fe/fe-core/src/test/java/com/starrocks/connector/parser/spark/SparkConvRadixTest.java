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

import com.starrocks.catalog.Function;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 batch 2 (T2) N16: Spark's {@code conv(num, fromBase, toBase)} takes the radix as an INT
 * (mathExpressions.scala, {@code Conv.inputTypes} = (STRING, INT, INT)), while StarRocks declares only the
 * (BIGINT, TINYINT, TINYINT) and (VARCHAR, TINYINT, TINYINT) overloads. After 3.6 typed an integer literal INT,
 * an INT radix stopped matching the VARCHAR overload exactly and the resolver ran the BIGINT one, so an invalid
 * number such as {@code 'zz'} was parsed as a NULL BIGINT instead of the '0' of the string overload. The Spark
 * dialect now casts both radices to TINYINT, which is the type of every valid radix (2..36).
 *
 * <p>The expected values, measured on Spark 3.5.2 and 4.2.0 with ansi=false and ansi=true (all four identical):
 * {@code conv('zz',10,2)} = '0', {@code conv('ff',16,10)} = '255', {@code conv('-1',10,16)} =
 * 'FFFFFFFFFFFFFFFF', {@code conv('123',10,2)} = '1111011'. The frontend test pins the overload and the cast that
 * make the backend return those values: the backend's conv_string returns '0' for a number it cannot parse and
 * conv_int would return NULL first.
 */
public class SparkConvRadixTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreSession() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        connectContext.getSessionVariable().setSqlDialect("spark");
    }

    private static FunctionCallExpr conv(String sql) {
        return conv(sql, "spark_conv");
    }

    private static FunctionCallExpr conv(String sql, String expectedName) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Expr expr = relation.getOutputExpression().get(0);
        Assertions.assertTrue(expr instanceof FunctionCallExpr, "not a function call: " + expr.getClass());
        FunctionCallExpr call = (FunctionCallExpr) expr;
        Assertions.assertEquals(expectedName, call.getFunctionName().toLowerCase());
        return call;
    }

    /** The resolved overload is the VARCHAR one: the number stays a string and an invalid number is '0'. */
    private static void assertStringOverload(FunctionCallExpr call) {
        Function fn = call.getFn();
        Assertions.assertNotNull(fn, "the call is not resolved");
        Assertions.assertTrue(fn.getArgs()[0].isStringType(),
                "the first argument has the BIGINT overload: " + fn.signatureString());
        Assertions.assertEquals(IntegerType.TINYINT, fn.getArgs()[1], fn.signatureString());
        Assertions.assertEquals(IntegerType.TINYINT, fn.getArgs()[2], fn.signatureString());
    }

    /** The radix is the explicit, printable TINYINT cast of the literal, so a view keeps the Spark meaning. */
    private static void assertRadixCast(FunctionCallExpr call, int index, long value) {
        Expr arg = call.getChild(index);
        Assertions.assertTrue(arg instanceof CastExpr,
                "the radix is not converted: " + arg.getClass().getSimpleName() + " of type " + arg.getType());
        CastExpr cast = (CastExpr) arg;
        Assertions.assertFalse(cast.isImplicit(), "the radix conversion has to be written into the view SQL");
        Assertions.assertEquals(IntegerType.TINYINT, cast.getType());
        Assertions.assertTrue(cast.getChild(0) instanceof IntLiteral,
                "not an integer literal: " + cast.getChild(0).getClass().getSimpleName());
        Assertions.assertEquals(value, ((IntLiteral) cast.getChild(0)).getLongValue());
    }

    private static void assertConv(String number, long fromBase, long toBase, boolean ansi) {
        FunctionCallExpr call = conv("select conv(" + number + ", " + fromBase + ", " + toBase + ")");
        // batch3-T3: spark_conv(value, from_base, to_base, eval_mode)
        Assertions.assertEquals(4, call.getChildren().size());
        assertStringOverload(call);
        assertRadixCast(call, 1, fromBase);
        assertRadixCast(call, 2, toBase);
        Expr mode = call.getChild(3);
        Assertions.assertTrue(mode instanceof IntLiteral, "the eval_mode is not a constant: " + mode);
        // the rewrite keeps the statement's mode, LEGACY 0 and ANSI 1 (contract section 1): Spark's non ANSI
        // conv returns '0' for a number it cannot parse (measured on 3.5.2 and 4.2.0 with ansi=false,
        // tools/spark-compat/diff/results/spark_LEGACY.jsonl line 119, probe ansi_an_62), so the backend has to
        // read mode 0 for that row
        Assertions.assertEquals(ansi ? SparkEvalMode.ANSI.code() : SparkEvalMode.LEGACY.code(),
                ((IntLiteral) mode).getLongValue(), "eval_mode (ansi=" + ansi + ")");
    }

    @Test
    public void testInvalidNumberKeepsTheStringOverload() {
        // Spark: '0' in all four combinations of 3.5.2/4.2.0 and ansi=false/true
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            assertConv("'zz'", 10, 2, ansi);
        }
    }

    @Test
    public void testHexToDecimal() {
        // Spark: '255'
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            assertConv("'ff'", 16, 10, ansi);
        }
    }

    @Test
    public void testDecimalToHexOfANegativeNumber() {
        // Spark: 'FFFFFFFFFFFFFFFF'
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            assertConv("'-1'", 10, 16, ansi);
        }
    }

    @Test
    public void testDecimalToBinary() {
        // Spark: '1111011'
        for (boolean ansi : new boolean[] {false, true}) {
            connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
            assertConv("'123'", 10, 2, ansi);
        }
    }

    @Test
    public void testDefaultDialectIsNotRewritten() {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        FunctionCallExpr call = conv("select conv('zz', 10, 2)", "conv");
        // a StarRocks integer literal is already TINYINT when it fits, so the resolver matches conv_string directly
        Assertions.assertFalse(call.getChild(1) instanceof CastExpr, "the default dialect must not gain a cast");
        Assertions.assertFalse(call.getChild(2) instanceof CastExpr, "the default dialect must not gain a cast");
        assertStringOverload(call);
    }
}
