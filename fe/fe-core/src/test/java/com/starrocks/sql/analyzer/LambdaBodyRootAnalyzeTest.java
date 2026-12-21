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

package com.starrocks.sql.analyzer;

import com.starrocks.connector.parser.spark.SparkTestBase;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.LambdaFunctionExpr;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ExpressionAnalyzer.Visitor#visitLambdaFunctionExpr analyzes the body of a lambda and must keep the expression the
 * analysis returns: a rewrite may replace the root of the body (the bottom-up analysis returns the replacement), and
 * a lost replacement left the body unanalyzed, so transform(...) had the type ARRAY<INVALID_TYPE> and failed in the
 * backend ("Vectorized engine does not support the operator"). The only rewrite of this line that replaces a root
 * is the one of a Spark dialect expression (an integral y + 1 becomes spark_add), so the statement is parsed in that
 * dialect; the parser's identity coalesce around a lambda body, which works around the defect, is taken off before
 * the analysis.
 */
public class LambdaBodyRootAnalyzeTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static Expr analyzeWithBareBody(String sql) {
        StatementBase statement = parseOne(sql);
        SelectRelation select = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        List<LambdaFunctionExpr> lambdas = new ArrayList<>();
        select.getSelectList().getItems().get(0).getExpr().collect(LambdaFunctionExpr.class, lambdas);
        Assertions.assertEquals(1, lambdas.size(), sql);
        LambdaFunctionExpr lambda = lambdas.get(0);
        if (lambda.getChild(0) instanceof FunctionCallExpr wrapper && "coalesce".equalsIgnoreCase(
                wrapper.getFunctionName()) && wrapper.getChildren().size() == 1) {
            lambda.setChild(0, wrapper.getChild(0));
        }
        Analyzer.analyze(statement, connectContext);
        return select.getOutputExpression().get(0);
    }

    @Test
    public void replacedRootOfALambdaBodyIsKept() {
        Expr transform = analyzeWithBareBody("select transform(array(32, 97), y -> y + 1)");
        String type = transform.getType().toSql().toUpperCase(Locale.ROOT);
        Assertions.assertFalse(type.contains("INVALID"), type);
        Assertions.assertTrue(ExprToSql.toSql(transform).contains("spark_add"), ExprToSql.toSql(transform));
    }

    @Test
    public void bodyThatIsNotReplacedIsUnchanged() {
        Expr filter = analyzeWithBareBody("select filter(array(1, 2, 3), y -> y > 1)");
        Assertions.assertTrue(filter.getType().isArrayType(), filter.getType().toSql());
        Assertions.assertFalse(filter.getType().toSql().toUpperCase(Locale.ROOT).contains("INVALID"));
    }
}
