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

import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.ParsingException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 batch 2 (T2) 3.6: a Spark dialect integer literal is typed like Spark's parser
 * (AstBuilder.scala {@code visitIntegerLiteral}): INT when it fits an int, BIGINT when it fits a long, otherwise a
 * DECIMAL with the literal's own precision, and an error above decimal(38,0). The L/S/Y suffixes keep their type.
 *
 * <p>The expected types are the Spark 4.2.0 measurements: {@code typeof(1)} is int (out-t2-42-false.txt line 5 and
 * line 7), {@code typeof(array(1,2))} is array<int> (line 11, measured through Spark's own struct/map forms). The
 * literal change must not change partition pruning, so the EXPLAIN assertions compare the selected partitions.
 */
public class SparkTypeCoercionLiteralTest extends SparkTestBase {

    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        starRocksAssert.withTable("CREATE TABLE `tlit_dt` (\n  `dt` date NOT NULL,\n  `v` int NULL\n)"
                + " ENGINE=OLAP\nDUPLICATE KEY(`dt`)\nPARTITION BY RANGE(`dt`)\n"
                + "(PARTITION p1 VALUES [(\"2025-01-01\"), (\"2026-01-01\")), "
                + "PARTITION p2 VALUES [(\"2026-01-01\"), (\"2027-01-01\")), "
                + "PARTITION p3 VALUES [(\"2027-01-01\"), (\"2028-01-01\")))\n"
                + "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\nPROPERTIES (\"replication_num\" = \"1\");");
        // an INT key: dt = 20260101 is an INT comparison, so the literal type is what the range pruning reads
        starRocksAssert.withTable("CREATE TABLE `tlit_i` (\n  `dt` int NOT NULL,\n  `v` int NULL\n)"
                + " ENGINE=OLAP\nDUPLICATE KEY(`dt`)\nPARTITION BY RANGE(`dt`)\n"
                + "(PARTITION p1 VALUES [(\"0\"), (\"20260101\")), "
                + "PARTITION p2 VALUES [(\"20260101\"), (\"20260102\")), "
                + "PARTITION p3 VALUES [(\"20260102\"), (\"2147483647\")))\n"
                + "DISTRIBUTED BY HASH(`dt`) BUCKETS 1\nPROPERTIES (\"replication_num\" = \"1\");");
    }

    @AfterEach
    public void restoreAnsi() {
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
    }

    private static String typeof(String sql, boolean ansi) {
        connectContext.getSessionVariable().setSparkAnsiEnabled(ansi);
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        Expr expr = relation.getOutputExpression().get(0);
        if (expr instanceof StringLiteral) {
            return ((StringLiteral) expr).getValue();
        }
        Expr child = ((FunctionCallExpr) expr).getChild(0);
        Assertions.assertTrue(child instanceof StringLiteral, sql + " child: " + child.getClass().getName());
        return ((StringLiteral) child).getValue();
    }

    private static void assertTypeof(String expected, String sql, boolean ansi) {
        Assertions.assertEquals(expected, typeof("select typeof(" + sql + ")", ansi),
                sql + " (ansi=" + ansi + ")");
    }

    @Test
    public void testIntegerLiteralTypeInBothModes() {
        for (boolean ansi : new boolean[] {false, true}) {
            // Spark 4.2.0: typeof(1) is int (out-t2-42-false.txt line 5)
            assertTypeof("int", "1", ansi);
            assertTypeof("int", "0", ansi);
            assertTypeof("int", "127", ansi);
            assertTypeof("int", "32767", ansi);
            assertTypeof("int", "2147483647", ansi);
            // above INT and inside BIGINT
            assertTypeof("bigint", "2147483648", ansi);
            assertTypeof("bigint", "9223372036854775807", ansi);
            // above BIGINT: a decimal with the literal's precision and scale 0
            assertTypeof("decimal(19,0)", "9223372036854775808", ansi);
            assertTypeof("decimal(20,0)", "12345678901234567890", ansi);
            assertTypeof("decimal(38,0)", "12345678901234567890123456789012345678", ansi);
        }
    }

    @Test
    public void testSuffixedLiteralsKeepTheirType() {
        for (boolean ansi : new boolean[] {false, true}) {
            assertTypeof("bigint", "1L", ansi);
            assertTypeof("smallint", "1S", ansi);
            assertTypeof("tinyint", "1Y", ansi);
            assertTypeof("tinyint", "127Y", ansi);
        }
    }

    @Test
    public void testIntegerLiteralInsideCompositeTypes() {
        for (boolean ansi : new boolean[] {false, true}) {
            assertTypeof("array<int>", "array(1, 2)", ansi);
            assertTypeof("map<string,int>", "map('a', 1)", ansi);
            assertTypeof("struct<a:int,b:string>", "named_struct('a', 1, 'b', 'x')", ansi);
            assertTypeof("array<map<string,array<int>>>", "array(map('a', array(1)))", ansi);
            // the Spark decimal of INT and decimal(2,1) is decimal(11,1); of BIGINT and decimal(2,1) decimal(21,1)
            assertTypeof("decimal(11,1)", "case when true then 1 else 1.5 end", ansi);
            assertTypeof("decimal(21,1)", "case when true then 1L else 1.5 end", ansi);
            assertTypeof("decimal(21,1)", "coalesce(1, 2L, 1.5)", ansi);
        }
    }

    @Test
    public void testIntegerLiteralAboveTheMaximumDecimalPrecision() {
        String literal = "123456789012345678901234567890123456789";
        connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        // the Spark parse error is handed to the dialect downgrade; turn it off to see the Spark error itself
        connectContext.getSessionVariable().setEnableDialectDowngrade(false);
        try {
            ParsingException error =
                    Assertions.assertThrows(ParsingException.class, () -> parseOne("select " + literal));
            Assertions.assertTrue(error.getMessage().contains("exceeds max precision 38"), error.getMessage());
        } finally {
            connectContext.getSessionVariable().setEnableDialectDowngrade(true);
        }
    }

    @Test
    public void testPartitionPruningAndConstantFolding() throws Exception {
        // an INT key with an INT literal: the range pruning still selects one partition
        String literal = getFragmentPlan("select * from tlit_i where dt = 20260101");
        Assertions.assertTrue(literal.contains("partitions=1/3"), literal);
        // batch3-T3: a Spark + of two integer constants folds to the constant Spark itself computes
        // (20260101 + 0 is the INT 20260101 in both modes, fresh Spark 3.5.2/4.2.0 probe), so the predicate is
        // constant before the range pruning and the partition list is the same as for the literal
        String arithmetic = getFragmentPlan("select * from tlit_i where dt = 20260101 + 0");
        Assertions.assertFalse(arithmetic.contains("spark_add"), arithmetic);
        Assertions.assertTrue(arithmetic.contains("partitions=1/3"), arithmetic);
        // batch3-T3 ANSI counter-example: an overflowing sum must NOT fold, the plan keeps spark_add(..., 1) and
        // the backend raises ARITHMETIC_OVERFLOW when it evaluates the predicate (measured on Spark 3.5.2 and
        // 4.2.0, research/evidence-p2/out-t3-35-true.txt line 2, that file starts with a one line header); the FE
        // neither raises the overflow itself nor folds it to NULL, and the unpruned scan reads every partition
        connectContext.getSessionVariable().setSparkAnsiEnabled(true);
        try {
            String ansiOverflow = getFragmentPlan("select * from tlit_i where dt = 2147483647 + 1");
            Assertions.assertTrue(ansiOverflow.contains("spark_add"), ansiOverflow);
            Assertions.assertTrue(ansiOverflow.contains("partitions="), ansiOverflow);
        } finally {
            connectContext.getSessionVariable().setSparkAnsiEnabled(false);
        }
        // 20260101 is in p2, 20260102 in p3
        String inList = getFragmentPlan("select * from tlit_i where dt in (20260101, 20260102)");
        Assertions.assertTrue(inList.contains("partitions=2/3"), inList);
        // an out-of-INT literal is a BIGINT; the plan must still be built with the pruning step
        String wide = getFragmentPlan("select * from tlit_i where dt = 2147483648");
        Assertions.assertTrue(wide.contains("partitions="), wide);
        // a date expression with an integer literal still reaches the partition pruning as a day expression
        String dateArithmetic = getFragmentPlan("select * from tlit_dt where dt = current_date - 7");
        Assertions.assertTrue(dateArithmetic.contains("partitions="), dateArithmetic);
    }

    @Test
    public void testDefaultDialectIsUnchanged() {
        String dialect = connectContext.getSessionVariable().getSqlDialect();
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            // the Spark literal typing and the Spark coercion are dialect scoped: the StarRocks parser still types
            // an integer literal as TINYINT and keeps its own result types for the same SQL
            assertTypeof("tinyint", "1", false);
            assertTypeof("decimal32(2, 1)", "1.5", false);
            assertTypeof("double", "'1' + 1", false);
            assertTypeof("varchar", "nvl('1', 1)", false);
        } finally {
            connectContext.getSessionVariable().setSqlDialect(dialect);
        }
    }
}
