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

import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.InformationFunction;
import com.starrocks.type.VarcharType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pins the current-user information functions of the Spark dialect: {@code user()} and {@code current_user()} are
 * written as plain function calls by the Spark grammar, while StarRocks resolves the unparenthesized keywords to an
 * {@link InformationFunction}. Both spellings must produce the same node, and a call with an argument must stay an
 * analysis error like Spark's arity error. {@code session_user} is not a Spark 3.5.2 function, so the Spark dialect
 * keeps rejecting it while the default StarRocks dialect still supports it.
 */
public class SparkInformationFunctionAlignmentTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
    }

    private static Expr output(String sql) {
        StatementBase statement = analyzeSuccess(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return relation.getOutputExpression().get(0);
    }

    private static InformationFunction informationFunction(String sql) {
        Expr expr = output(sql);
        Assertions.assertTrue(expr instanceof InformationFunction,
                sql + " is " + expr.getClass().getName());
        return (InformationFunction) expr;
    }

    private static void withDefaultDialect(Runnable action) {
        connectContext.getSessionVariable().setSqlDialect("StarRocks");
        try {
            action.run();
        } finally {
            connectContext.getSessionVariable().setSqlDialect("spark");
        }
    }

    @Test
    public void testParenthesizedNamesAreInformationFunctions() {
        InformationFunction user = informationFunction("select user()");
        Assertions.assertEquals(FunctionSet.USER.toUpperCase(), user.getFuncType());
        Assertions.assertEquals(VarcharType.VARCHAR, user.getType());

        InformationFunction currentUser = informationFunction("select current_user()");
        Assertions.assertEquals(FunctionSet.CURRENT_USER.toUpperCase(), currentUser.getFuncType());
        Assertions.assertEquals(VarcharType.VARCHAR, currentUser.getType());
    }

    @Test
    public void testParenthesizedAndKeywordFormsAgree() {
        // visitCurrentLike handles the bare CURRENT_USER and USER keywords; the rule maps the parenthesized
        // spelling to the same information function so the two cannot drift apart.
        Assertions.assertEquals(informationFunction("select current_user").getFuncType(),
                informationFunction("select current_user()").getFuncType());
        Assertions.assertEquals(informationFunction("select user").getFuncType(),
                informationFunction("select user()").getFuncType());
    }

    @Test
    public void testDefaultDialectStillWorks() {
        withDefaultDialect(() -> {
            Assertions.assertEquals(FunctionSet.USER.toUpperCase(),
                    informationFunction("select user()").getFuncType());
            Assertions.assertEquals(FunctionSet.CURRENT_USER.toUpperCase(),
                    informationFunction("select current_user()").getFuncType());
            Assertions.assertEquals(FunctionSet.SESSION_USER.toUpperCase(),
                    informationFunction("select session_user()").getFuncType());
            // the bare keyword spelling of the default dialect is unchanged as well
            Assertions.assertEquals(FunctionSet.CURRENT_USER.toUpperCase(),
                    informationFunction("select current_user").getFuncType());
        });
    }

    @Test
    public void testSessionUserIsNotASparkFunction() {
        // Spark 3.5.2 has no session_user: the call is an unresolved routine, so the Spark dialect must keep
        // failing it even though the default StarRocks dialect supports the name (see testDefaultDialectStillWorks).
        analyzeFail("select session_user()", "No matching function");
    }

    @Test
    public void testCallWithArgumentIsAnError() {
        // Spark raises its arity error for the niladic user/current_user; the call must not silently resolve.
        analyzeFail("select user(1)", "No matching function");
        analyzeFail("select current_user(1)", "No matching function");
    }
}
