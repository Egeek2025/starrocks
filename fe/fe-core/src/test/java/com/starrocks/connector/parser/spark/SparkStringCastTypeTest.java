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

import com.starrocks.sql.ast.ColumnDef;
import com.starrocks.sql.ast.CreateTableStmt;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 batch 5b WP3: the analysis time fold of an invalid string CAST keeps the target type. Spark types
 * {@code CAST('abc' AS INT)} and {@code TRY_CAST('x' AS INT)} as {@code int} with the value NULL, in both ANSI
 * settings for TRY_CAST and in non ANSI mode for CAST; StarRocks folded them into a NULL_TYPE literal, so
 * {@code typeof} was {@code void} (also for a subquery or view column). Expected values measured on Spark 3.5.2
 * (JDK 17) and 4.2.0 (JDK 21), identical, see {@code drafts-p2/audit-b5b-wp3-typeof.md} section 4.
 */
public class SparkStringCastTypeTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static Expr output(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    /** The constant {@code typeof} folds into: a StringLiteral, or the child of the resolved typeof_internal call. */
    private static String typeOf(String expr, boolean ansi) {
        String sql = "select typeof(" + expr + ") from t0";
        Expr result = output(sql, ansi);
        if (result instanceof StringLiteral) {
            return ((StringLiteral) result).getValue();
        }
        Assertions.assertTrue(result instanceof FunctionCallExpr, sql + " is " + result.getClass().getName());
        Expr child = result.getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, sql + " child: " + child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    /** The analyzed expression is a NULL of the given type: casts over a NULL literal, no Spark call left. */
    private static void assertTypedNull(String expr, boolean ansi, Type type) {
        String sql = "select " + expr + " from t0";
        Expr result = output(sql, ansi);
        Assertions.assertEquals(type, result.getType(), sql + " is " + ExprToSql.toSql(result));
        Expr value = result;
        while (value instanceof CastExpr) {
            value = value.getChild(0);
        }
        Assertions.assertTrue(value instanceof NullLiteral, sql + " is " + ExprToSql.toSql(result));
    }

    private static FunctionCallExpr findFunction(Expr expr, String name) {
        if (expr instanceof FunctionCallExpr && name.equalsIgnoreCase(((FunctionCallExpr) expr).getFunctionName())) {
            return (FunctionCallExpr) expr;
        }
        for (Expr child : expr.getChildren()) {
            FunctionCallExpr found = findFunction(child, name);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Test
    public void testLegacyInvalidIntegralCastKeepsTheTargetType() {
        // Spark 3.5.2 / 4.2.0, spark.sql.ansi.enabled=false: int/bigint/smallint/tinyint, value NULL
        String[][] cases = {
                {"cast('abc' as int)", "int"},
                {"cast('abc' as bigint)", "bigint"},
                {"cast('abc' as smallint)", "smallint"},
                {"cast('abc' as tinyint)", "tinyint"},
                {"cast('99999999999' as int)", "int"},
                {"cast('300' as tinyint)", "tinyint"},
                {"try_cast('x' as int)", "int"},
                {"try_cast('x' as bigint)", "bigint"},
                {"try_cast('x' as smallint)", "smallint"},
                {"try_cast('x' as tinyint)", "tinyint"},
                {"try_cast('99999999999' as int)", "int"},
                {"try_cast('300' as tinyint)", "tinyint"},
                {"try_cast('1.5' as int)", "int"},
        };
        for (String[] c : cases) {
            Assertions.assertEquals(c[1], typeOf(c[0], false), c[0]);
        }
        assertTypedNull("cast('abc' as int)", false, IntegerType.INT);
        assertTypedNull("cast('abc' as bigint)", false, IntegerType.BIGINT);
        assertTypedNull("cast('abc' as smallint)", false, IntegerType.SMALLINT);
        assertTypedNull("cast('abc' as tinyint)", false, IntegerType.TINYINT);
        assertTypedNull("cast('99999999999' as int)", false, IntegerType.INT);
        assertTypedNull("try_cast('x' as int)", false, IntegerType.INT);
        assertTypedNull("try_cast('1.5' as int)", false, IntegerType.INT);
        // the valid and the lenient forms still fold to the value: ' 12 ' is 12 and '1.5' is 1 in non ANSI mode
        Assertions.assertEquals("int", typeOf("cast(' 12 ' as int)", false));
        Assertions.assertEquals("int", typeOf("cast('1.5' as int)", false));
    }

    @Test
    public void testAnsiTryCastKeepsTheTargetType() {
        // Spark ANSI: try_cast('x' as int/bigint/smallint/tinyint) and the out of range / fractional forms are
        // typed NULLs
        String[][] cases = {
                {"try_cast('x' as int)", "int"},
                {"try_cast('x' as bigint)", "bigint"},
                {"try_cast('x' as smallint)", "smallint"},
                {"try_cast('x' as tinyint)", "tinyint"},
                {"try_cast('99999999999' as int)", "int"},
                {"try_cast('1.5' as int)", "int"},
        };
        for (String[] c : cases) {
            Assertions.assertEquals(c[1], typeOf(c[0], true), c[0]);
        }
        assertTypedNull("try_cast('x' as int)", true, IntegerType.INT);
        assertTypedNull("try_cast('99999999999' as int)", true, IntegerType.INT);
    }

    @Test
    public void testAnsiInvalidCastStillRaisesAtEvaluation() {
        // Spark ANSI: select cast('abc' as int) raises CAST_INVALID_INPUT, and typeof(cast('abc' as int)) is int
        // without evaluating it. The fold does not apply: the backend parser stays for the evaluation time raise.
        Expr invalid = output("select cast('abc' as int) from t0", true);
        Assertions.assertNotNull(findFunction(invalid, "spark_string_to_int_ansi"), ExprToSql.toSql(invalid));
        Assertions.assertEquals(IntegerType.INT, invalid.getType(), ExprToSql.toSql(invalid));
        Assertions.assertEquals("int", typeOf("cast('abc' as int)", true));
        Expr tiny = output("select cast('300' as tinyint) from t0", true);
        Assertions.assertNotNull(findFunction(tiny, "spark_string_to_tinyint_ansi"), ExprToSql.toSql(tiny));
    }

    @Test
    public void testOtherTargetTypesOfAnInvalidString() {
        // not folded at parse time; pinned so that a later fold cannot lose the type either
        String[][] cases = {
                {"cast('abc' as double)", "double"},
                {"cast('abc' as float)", "float"},
                {"cast('abc' as decimal(10,2))", "decimal(10,2)"},
                {"cast('x' as date)", "date"},
                {"cast('x' as timestamp)", "timestamp"},
                {"cast('x' as boolean)", "boolean"},
                {"try_cast('x' as double)", "double"},
                {"try_cast('x' as float)", "float"},
                {"try_cast('x' as decimal(10,2))", "decimal(10,2)"},
                {"try_cast('x' as date)", "date"},
                {"try_cast('x' as timestamp)", "timestamp"},
                {"try_cast('x' as boolean)", "boolean"},
                {"cast(null as int)", "int"},
                {"try_cast(null as int)", "int"},
        };
        for (String[] c : cases) {
            Assertions.assertEquals(c[1], typeOf(c[0], false), c[0] + " (non ANSI)");
        }
        Assertions.assertEquals("int", typeOf("cast(null as int)", true));
    }

    @Test
    public void testSubqueryColumnAndCoalesceKeepTheType() {
        // Spark: select typeof(e) from (select cast('abc' as int) e) t is int; coalesce(cast('abc' as int), 7) is int
        Expr sub = output("select typeof(e) from (select cast('abc' as int) e from t0) t", false);
        String subType = sub instanceof StringLiteral ? ((StringLiteral) sub).getValue()
                : ((StringLiteral) sub.getChild(0)).getValue();
        Assertions.assertEquals("int", subType, ExprToSql.toSql(sub));
        Expr trySub = output("select typeof(e) from (select try_cast('abc' as int) e from t0) t", true);
        String trySubType = trySub instanceof StringLiteral ? ((StringLiteral) trySub).getValue()
                : ((StringLiteral) trySub.getChild(0)).getValue();
        Assertions.assertEquals("int", trySubType, ExprToSql.toSql(trySub));
        Assertions.assertEquals("int", typeOf("coalesce(cast('abc' as int), 7)", false));
    }

    @Test
    public void testDefaultOfAFoldedCastIsTheNullDefault() {
        // the folded CAST('abc' AS INT) of a column DEFAULT is still the NULL default (a typed NULL is a CastExpr)
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        StatementBase statement = parseOne("create table spark_wp3_default (a int default cast('abc' as int), "
                + "b int default null) using parquet");
        Assertions.assertTrue(statement instanceof CreateTableStmt, statement.getClass().getName());
        CreateTableStmt create = (CreateTableStmt) statement;
        Assertions.assertSame(ColumnDef.DefaultValueDef.NULL_DEFAULT_VALUE,
                create.getColumnDefs().get(0).getDefaultValueDef());
        Assertions.assertSame(ColumnDef.DefaultValueDef.NULL_DEFAULT_VALUE,
                create.getColumnDefs().get(1).getDefaultValueDef());
    }
}
