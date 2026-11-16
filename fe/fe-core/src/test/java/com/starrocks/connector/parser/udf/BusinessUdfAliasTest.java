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

package com.starrocks.connector.parser.udf;

import com.starrocks.qe.ConnectContext;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.parser.SqlParser;
import com.starrocks.sql.plan.PlanTestBase;
import com.starrocks.type.DateType;
import com.starrocks.type.IntegerType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * The dialect-independent business UDF aliases: the rewritten builtin and the translated mask, under the default
 * dialect and under the Spark dialect.
 */
public class BusinessUdfAliasTest extends PlanTestBase {
    @Test
    public void testNvlKeepsArgumentTypes() throws Exception {
        Expr expr = analyzeExpression("select nvl(1, 2)");
        Assertions.assertEquals("ifnull", ((FunctionCallExpr) expr).getFunctionName());
        Assertions.assertTrue(expr.getType().isIntegerType(),
                "nvl must not convert the arguments to string, got " + expr.getType().toSql());

        Expr glExpr = analyzeExpression("select gl_nvl(1, 2)");
        Assertions.assertEquals("ifnull", ((FunctionCallExpr) glExpr).getFunctionName());
        Assertions.assertTrue(glExpr.getType().isIntegerType());
    }

    @Test
    public void testToCharTranslatesTheOracleMask() throws Exception {
        FunctionCallExpr expr = (FunctionCallExpr) analyzeExpression(
                "select to_char('2017-08-11 12:34:56', 'YYYY-MM-DD HH24:MI:SS')");
        Assertions.assertEquals("date_format", expr.getFunctionName());
        Assertions.assertEquals("%Y-%m-%d %H:%i:%s", ((StringLiteral) expr.getChild(1)).getValue());

        FunctionCallExpr glExpr = (FunctionCallExpr) analyzeExpression(
                "select gl_to_char('2017-08-11', 'DD-MON-YYYY')");
        Assertions.assertEquals("date_format", glExpr.getFunctionName());
        Assertions.assertEquals("%d-%b-%Y", ((StringLiteral) glExpr.getChild(1)).getValue());
    }

    @Test
    public void testToCharOneArgumentUsesTheOracleDefault() throws Exception {
        FunctionCallExpr expr = (FunctionCallExpr) analyzeExpression("select to_char('2017-08-11')");
        Assertions.assertEquals("date_format", expr.getFunctionName());
        Assertions.assertEquals("%d-%b-%y", ((StringLiteral) expr.getChild(1)).getValue());
    }

    @Test
    public void testToDateTranslatesTheOracleMask() throws Exception {
        FunctionCallExpr expr = (FunctionCallExpr) analyzeExpression(
                "select to_date('2017-08-11', 'YYYY-MM-DD')");
        Assertions.assertEquals("str_to_date", expr.getFunctionName());
        Assertions.assertEquals("%Y-%m-%d", ((StringLiteral) expr.getChild(1)).getValue());

        FunctionCallExpr glExpr = (FunctionCallExpr) analyzeExpression(
                "select gl_to_date('2017-08-11', 'YYYY-MM-DD')");
        Assertions.assertEquals("str_to_date", glExpr.getFunctionName());
        Assertions.assertEquals("%Y-%m-%d", ((StringLiteral) glExpr.getChild(1)).getValue());
    }

    @Test
    public void testOneArgumentToDateKeepsItsBehaviour() throws Exception {
        // the one argument form is the existing StarRocks to_date, not the alias
        FunctionCallExpr expr = (FunctionCallExpr) analyzeExpression("select to_date('2017-08-11')");
        Assertions.assertEquals("to_date", expr.getFunctionName());
        Assertions.assertTrue(expr.getType().equals(DateType.DATE));

        // gl_to_date(str) is the alias of the one argument to_date(str)
        FunctionCallExpr glExpr = (FunctionCallExpr) analyzeExpression("select gl_to_date('2017-08-11')");
        Assertions.assertEquals("to_date", glExpr.getFunctionName());
        Assertions.assertTrue(glExpr.getType().equals(DateType.DATE));
    }

    @Test
    public void testUnsupportedMaskIsRejectedWithTheReason() {
        SemanticException exception = Assertions.assertThrows(SemanticException.class,
                () -> analyzeExpression("select to_date('2017-08-11', 'FMYYYY-MM-DD')"));
        Assertions.assertTrue(exception.getMessage().contains("fill mode"),
                "unexpected message: " + exception.getMessage());

        SemanticException fractional = Assertions.assertThrows(SemanticException.class,
                () -> analyzeExpression("select to_char('2017-08-11', 'YYYY-MM-DD FF3')"));
        Assertions.assertTrue(fractional.getMessage().contains("fractional seconds"),
                "unexpected message: " + fractional.getMessage());
    }

    @Test
    public void testNonConstantMaskIsRejected() {
        SemanticException exception = Assertions.assertThrows(SemanticException.class,
                () -> analyzeExpression("select to_date('2017-08-11', concat('YYYY', '-MM-DD'))"));
        Assertions.assertTrue(exception.getMessage().contains("constant string literal"),
                "unexpected message: " + exception.getMessage());
    }

    @Test
    public void testAliasesRewriteTheSameAndLetTheTypeFollowTheDialect() throws Exception {
        // The aliases rewrite to the same function in every dialect, and the value is the same: nvl(1, 2) is 1
        // on the deployed cluster in both dialects. The type follows the dialect: Spark keeps INT, the default
        // dialect keeps the argument type TINYINT (phase 2 batch 5a, review N10).
        Expr sparkNvl = analyzeExpression("select nvl(1, 2)", "spark");
        Assertions.assertEquals("ifnull", ((FunctionCallExpr) sparkNvl).getFunctionName());
        Assertions.assertEquals(IntegerType.INT, sparkNvl.getType());

        Expr defaultNvl = analyzeExpression("select nvl(1, 2)");
        Assertions.assertEquals("ifnull", ((FunctionCallExpr) defaultNvl).getFunctionName());
        Assertions.assertEquals(IntegerType.TINYINT, defaultNvl.getType());

        for (String sql : List.of("select gl_nvl(1, 2)",
                "select gl_to_char('2017-08-11', 'YYYY-MM-DD')",
                "select gl_to_date('2017-08-11', 'YYYY-MM-DD')",
                "select gl_to_date('2017-08-11')")) {
            Assertions.assertEquals(((FunctionCallExpr) analyzeExpression(sql)).getFunctionName(),
                    ((FunctionCallExpr) analyzeExpression(sql, "spark")).getFunctionName(),
                    "the alias must rewrite to the same function in every dialect for: " + sql);
        }
    }

    @Test
    public void testSparkPlainToDateKeepsTheSparkPattern() throws Exception {
        // The Spark dialect keeps the Java pattern and calls spark_to_date; the value is 2017-08-11 and the type
        // is DATE, verified on the deployed cluster. The Oracle alias would produce str_to_date('%Y-%m-%d')
        // instead, so the function name and the untouched pattern prove which translation ran (review N10).
        Expr expr = analyzeExpression("select to_date('2017-08-11', 'yyyy-MM-dd')", "spark");
        FunctionCallExpr call = (FunctionCallExpr) expr;
        Assertions.assertEquals("spark_to_date", call.getFunctionName());
        Assertions.assertEquals(DateType.DATE, expr.getType());
        Assertions.assertEquals("yyyy-MM-dd", ((StringLiteral) call.getChild(1)).getValue());

        // A fraction of seconds proves that the Spark path kept the pattern verbatim: the Oracle mask would
        // reject it.
        Expr withFraction = analyzeExpression(
                "select to_date('2017-08-11 12:34:56.123', 'yyyy-MM-dd HH:mm:ss.SSS')", "spark");
        FunctionCallExpr fractionCall = (FunctionCallExpr) withFraction;
        Assertions.assertEquals("spark_to_date", fractionCall.getFunctionName());
        Assertions.assertEquals("yyyy-MM-dd HH:mm:ss.SSS",
                ((StringLiteral) fractionCall.getChild(1)).getValue());
    }

    @Test
    public void testSparkPlainToCharIsRejected() throws Exception {
        // Spark 3.5.2 and 4.2.0 both reject this to_char: the mask has no number digit for the year. StarRocks
        // keeps the call as spark_to_char (neither the Oracle alias nor a folded literal) and raises
        // INVALID_FORMAT.WRONG_NUM_DIGIT at run time; on the deployed cluster:
        //   SET sql_dialect='spark'; select to_char('2017-08-11','YYYY-MM-DD');
        //   -> [INVALID_FORMAT.WRONG_NUM_DIGIT] The format is invalid: 'YYYY-MM-DD'
        Expr expr = analyzeExpression("select to_char('2017-08-11', 'YYYY-MM-DD')", "spark");
        Assertions.assertEquals("spark_to_char", ((FunctionCallExpr) expr).getFunctionName());
        Assertions.assertFalse(expr instanceof StringLiteral, "the invalid mask must not be folded: " + expr);
    }

    @Test
    public void testSparkGlAliasesStillUseTheOracleMask() throws Exception {
        FunctionCallExpr expr = (FunctionCallExpr) analyzeExpression(
                "select gl_to_date('2017-08-11', 'YYYY-MM-DD')", "spark");
        Assertions.assertEquals("str_to_date", expr.getFunctionName());
        Assertions.assertEquals("%Y-%m-%d", ((StringLiteral) expr.getChild(1)).getValue());
    }

    @Test
    public void testDefaultDialectUsesTheOracleMask() throws Exception {
        FunctionCallExpr toDate = (FunctionCallExpr) analyzeExpression(
                "select to_date('2017-08-11', 'YYYY-MM-DD')");
        Assertions.assertEquals("str_to_date", toDate.getFunctionName());
        Assertions.assertEquals("%Y-%m-%d", ((StringLiteral) toDate.getChild(1)).getValue());

        FunctionCallExpr toChar = (FunctionCallExpr) analyzeExpression(
                "select to_char('2017-08-11', 'YYYY-MM-DD')");
        Assertions.assertEquals("date_format", toChar.getFunctionName());
        Assertions.assertEquals("%Y-%m-%d", ((StringLiteral) toChar.getChild(1)).getValue());
    }

    private Expr analyzeExpression(String sql) throws Exception {
        return analyzeExpression(sql, "mysql");
    }

    private Expr analyzeExpression(String sql, String dialect) throws Exception {
        ConnectContext context = connectContext;
        SessionVariable sessionVariable = context.getSessionVariable();
        String originalDialect = sessionVariable.getSqlDialect();
        try {
            sessionVariable.setSqlDialect(dialect);
            StatementBase statement = SqlParser.parse(sql, sessionVariable).get(0);
            Analyzer.analyze(statement, context);
            Assertions.assertTrue(statement instanceof QueryStatement, "expected a query: " + sql);
            return ((SelectRelation) ((QueryStatement) statement).getQueryRelation()).getOutputExpression().get(0);
        } finally {
            sessionVariable.setSqlDialect(originalDialect);
        }
    }
}
