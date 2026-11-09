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

import com.google.common.base.Strings;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Dialect-independent SQL aliases of the business Hive UDF catalog, rewritten at analysis time.
 *
 * <p>The aliases are additive: they are reached only when a call still has one of the alias names after function
 * resolution has not happened yet, and they target existing StarRocks builtins, so no existing function changes
 * its meaning:
 * <ul>
 *   <li>{@code nvl(a, b)}, {@code gl_nvl(a, b)} - {@code ifnull(a, b)}, keeping the argument types;</li>
 *   <li>{@code to_char(value [, oracle_mask])}, {@code gl_to_char(...)} -
 *   {@code date_format(value, mysql_mask)}, the Oracle mask translated by {@link OracleDateFormat};</li>
 *   <li>{@code to_date(str, oracle_mask)}, {@code gl_to_date(str, oracle_mask)} -
 *   {@code str_to_date(str, mysql_mask)};</li>
 *   <li>{@code gl_to_date(str)} - the existing one-argument {@code to_date(str)}.</li>
 * </ul>
 *
 * <p>The one-argument {@code to_date(str)} is deliberately left untouched: its existing {@code DATETIME}
 * overload already handles string literals through an implicit cast.
 *
 * <p>The rewrite is in place, like the other analysis-time rewrites, so the resulting AST contains the builtin
 * call explicitly and survives re-analysis of a view or materialized view body.
 *
 * <p>When a dialect already defines a function with one of the plain names, that dialect keeps its own semantics:
 * the Spark adapter has no {@code to_char}, and its two argument {@code to_date} takes a Java pattern rather than
 * an Oracle mask. The {@code gl_} names have no native function with the same name, and {@code nvl} has the same
 * two argument null replacement semantics in every dialect, so they are the portable spellings.
 *
 * <p>Oracle's default format for a one-argument {@code TO_CHAR(date)} is {@code DD-MON-YY}; the alias keeps it
 * ({@code %d-%b-%y}) instead of inventing another default. Callers that need an unambiguous date pass an
 * explicit mask, e.g. {@code to_char(d, 'YYYY-MM-DD')}. The month abbreviation follows the MySQL
 * {@code %b}/{@code %M} output of the backend, which is English (for example {@code Aug}).
 *
 * <p>A mask that cannot be translated faithfully is rejected with the reason at analysis time; in particular a
 * mask that is not a string literal constant is rejected, because translation happens at analysis time.
 */
public final class BusinessUdfAliasRewriter {
    public static final String NVL = "nvl";
    public static final String GL_NVL = "gl_nvl";
    public static final String TO_CHAR = "to_char";
    public static final String GL_TO_CHAR = "gl_to_char";
    public static final String TO_DATE = "to_date";
    public static final String GL_TO_DATE = "gl_to_date";

    /** Oracle's default output format for {@code TO_CHAR(date)}, translated to MySQL. */
    private static final String DEFAULT_TO_CHAR_MYSQL_MASK = "%d-%b-%y";

    private BusinessUdfAliasRewriter() {
    }

    /**
     * Rewrites the call in place if it is one of the aliases.
     *
     * @return true if the node was changed, and has to be analyzed again
     */
    public static boolean rewriteInPlace(FunctionCallExpr node) {
        // a database-qualified call is a user defined function, not one of the aliases
        if (!Strings.isNullOrEmpty(node.getDbName())) {
            return false;
        }
        String name = node.getFunctionName().toLowerCase(Locale.ROOT);
        switch (name) {
            case NVL:
            case GL_NVL:
                return rewriteNvl(node, name);
            case TO_CHAR:
            case GL_TO_CHAR:
                return rewriteToChar(node, name);
            case TO_DATE:
            case GL_TO_DATE:
                return rewriteToDate(node, name);
            default:
                return false;
        }
    }

    /**
     * Whether a parse time dialect adapter must leave the call for this analysis-time rewrite instead of
     * translating it itself. Only the business names that do not collide with a native dialect function are
     * bypassed: the plain {@code to_char} and the two argument {@code to_date} keep the dialect's own semantics,
     * because their masks are the patterns of that dialect, not the Oracle format model.
     */
    public static boolean mustReachAnalysis(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return NVL.equals(lower) || GL_NVL.equals(lower)
                || GL_TO_CHAR.equals(lower) || GL_TO_DATE.equals(lower);
    }

    private static boolean rewriteNvl(FunctionCallExpr node, String name) {
        List<Expr> arguments = node.getChildren();
        if (arguments.size() != 2) {
            throw new SemanticException("%s expects exactly 2 arguments, but got %d", name, arguments.size());
        }
        // ifnull keeps the common type of the arguments; nothing is converted to a string
        replace(node, FunctionSet.IFNULL, arguments);
        return true;
    }

    private static boolean rewriteToChar(FunctionCallExpr node, String name) {
        List<Expr> arguments = node.getChildren();
        if (arguments.size() != 1 && arguments.size() != 2) {
            throw new SemanticException("%s expects 1 or 2 arguments, but got %d", name, arguments.size());
        }
        Expr mask = arguments.size() == 2
                ? translateMask(arguments.get(1), name)
                : new StringLiteral(DEFAULT_TO_CHAR_MYSQL_MASK, node.getPos());
        List<Expr> newArguments = new ArrayList<>(2);
        newArguments.add(arguments.get(0));
        newArguments.add(mask);
        replace(node, FunctionSet.DATE_FORMAT, newArguments);
        return true;
    }

    private static boolean rewriteToDate(FunctionCallExpr node, String name) {
        List<Expr> arguments = node.getChildren();
        if (arguments.size() == 2) {
            Expr mask = translateMask(arguments.get(1), name);
            List<Expr> newArguments = new ArrayList<>(2);
            newArguments.add(arguments.get(0));
            newArguments.add(mask);
            replace(node, FunctionSet.STR_TO_DATE, newArguments);
            return true;
        }
        if (GL_TO_DATE.equals(name)) {
            if (arguments.size() != 1) {
                throw new SemanticException("%s expects 1 or 2 arguments, but got %d", name, arguments.size());
            }
            // the one argument form is the existing StarRocks to_date(str)
            replace(node, FunctionSet.TO_DATE, arguments);
            return true;
        }
        // the one argument to_date(str) keeps its current behaviour
        return false;
    }

    /**
     * The MySQL mask of an Oracle mask argument. A {@code NULL} mask stays {@code NULL}: both
     * {@code TO_CHAR(value, NULL)} and {@code TO_DATE(value, NULL)} return NULL in Oracle, and so do
     * {@code date_format} and {@code str_to_date}.
     */
    private static Expr translateMask(Expr maskExpression, String functionName) {
        Expr unwrapped = unwrapConstantString(maskExpression);
        if (unwrapped instanceof NullLiteral) {
            return maskExpression;
        }
        if (!(unwrapped instanceof StringLiteral)) {
            throw new SemanticException("%s: the Oracle format mask must be a constant string literal",
                    functionName);
        }
        try {
            String mysqlMask = OracleDateFormat.toMysql(((StringLiteral) unwrapped).getValue());
            return new StringLiteral(mysqlMask, maskExpression.getPos());
        } catch (OracleDateFormat.UnsupportedMaskException e) {
            throw new SemanticException("%s: %s", functionName, e.getMessage());
        }
    }

    /**
     * A string constant, possibly wrapped in a cast to a string type, as the analyzer recognizes it elsewhere.
     */
    private static Expr unwrapConstantString(Expr expression) {
        if (expression instanceof CastExpr && expression.getType().isStringType()) {
            return unwrapConstantString(expression.getChild(0));
        }
        return expression;
    }

    /** Replaces the name and the arguments of the call; the call stays the same node. */
    private static void replace(FunctionCallExpr node, String name, List<Expr> arguments) {
        // copy before clearChildren: the caller may pass the live child list of the node
        List<Expr> newArguments = new ArrayList<>(arguments);
        node.resetFnName("", name);
        node.setFn(null);
        node.clearChildren();
        node.addChildren(newArguments);
        // the parameters share the list of children, as they do after clone()
        node.getParams().setExprs(node.getChildren());
    }
}
