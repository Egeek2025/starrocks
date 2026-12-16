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

import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.formatter.ExprExplainVisitor;
import com.starrocks.sql.formatter.FormatOptions;

/**
 * Batch 23 (notes-b18.md N6, audit-b23.md 2.10): the text of an expression in a Spark dialect analysis error, the way
 * Spark prints it in "Cannot resolve "..." due to data type mismatch" ({@code toSQLExpr}, i.e. {@code toPrettySQL}):
 * a column is its bare name (the analyzed column of {@code ExprToSql.toSql} carries the database and table,
 * {@code `db`.`t18v`.`b` + 1}), a binary arithmetic or comparison is in parentheses ({@code (b + 1)}), a BOOLEAN
 * literal is lower case ({@code (true / true)}). Everything else prints as {@code ExprToSql.toSql} does; the function
 * names are the ones of the analyzed call.
 */
public final class SparkErrorText extends ExprExplainVisitor {
    private SparkErrorText() {
        super(FormatOptions.allEnable().setEnableDigest(false));
    }

    public static String sql(Expr expr) {
        return expr.accept(new SparkErrorText(), null);
    }

    @Override
    public String visitSlot(SlotRef node, Void context) {
        if (!node.isFromLambda() && node.getColName() != null) {
            return node.getColName();
        }
        return super.visitSlot(node, context);
    }

    @Override
    public String visitArithmeticExpr(ArithmeticExpr node, Void context) {
        if (node.getChildren().size() == 1) {
            return "(" + node.getOp().toString() + " " + node.getChild(0).accept(this, context) + ")";
        }
        return "(" + node.getChild(0).accept(this, context) + " " + node.getOp().toString() + " "
                + node.getChild(1).accept(this, context) + ")";
    }

    @Override
    public String visitBinaryPredicate(BinaryPredicate node, Void context) {
        return "(" + node.getChild(0).accept(this, context) + " " + node.getOp().toString() + " "
                + node.getChild(1).accept(this, context) + ")";
    }

    @Override
    public String visitBoolLiteral(BoolLiteral node, Void context) {
        return node.getValue() ? "true" : "false";
    }
}
