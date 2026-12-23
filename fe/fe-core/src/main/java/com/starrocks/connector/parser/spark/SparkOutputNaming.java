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

import com.starrocks.sql.ast.SelectListItem;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Computes the result-set column name Spark 3.5 gives to an unaliased select item.
 *
 * <p>Spark derives the name with {@code AstBuilder.toPrettySQL}, which runs on the analyzed expression tree:
 * attributes become their bare name, string literals lose their quotes, numeric literals keep Spark's text, and
 * every operator or function is rendered with the {@code sql} of its expression class. The translation to the
 * StarRocks AST happens before analysis, so this class mirrors that pretty printing directly on the Spark parse
 * tree instead.
 *
 * <p>Only what can be rendered faithfully is returned; an unsupported construct yields {@code null} and the caller
 * keeps the previous behavior. The method never throws.
 */
public final class SparkOutputNaming {
    private SparkOutputNaming() {
    }

    // batch 31 P31-1: the cast aliases of Spark's FunctionRegistry (castAlias), named like their argument
    private static final Set<String> CAST_ALIASES = Set.of("boolean", "tinyint", "smallint", "int", "bigint", "float",
            "double", "decimal", "date", "timestamp", "binary", "string");
    // batch 33 P31-103: the mark of a star among the arguments in a name, STAR_OPEN, the parts of its table name with
    // STAR_DOT between them, STAR_CLOSE; the analysis puts the names of the columns there (expandStars). Private use
    // characters, so that no text of a statement looks like one.
    private static final char STAR_OPEN = (char) 0xE000;
    private static final char STAR_DOT = (char) 0xE001;
    private static final char STAR_CLOSE = (char) 0xE002;
    // the functions whose name shows more arguments than were written, which the number of columns decides
    private static final Set<String> DEFAULTED_ARGUMENT_FUNCTIONS = Set.of("round", "bround", "ceil", "floor", "substr",
            "substring", "log", "percentile_approx", "percentile", "lag", "lead");
    // Spark names these functions with an upper case pretty name in their sql representation.
    private static final Set<String> UPPER_CASE_FUNCTIONS = Set.of(
            "atan2", "cbrt", "ceil", "cos", "degrees", "exp", "floor", "hypot", "log10", "log2",
            "power", "radians", "signum", "sin", "sqrt", "tan",
            "rank", "dense_rank", "percent_rank");

    // Window functions whose window frame is fixed by the function itself instead of the window definition.
    private static final Set<String> ROW_FRAME_FUNCTIONS = Set.of(
            "row_number", "rank", "dense_rank", "percent_rank", "ntile");

    /**
     * The column name Spark gives this select item expression, or {@code null} when it cannot be rendered.
     */
    public static String getOutputName(SparkSqlBaseParser.ExpressionContext ctx) {
        if (ctx == null) {
            return null;
        }
        try {
            return renderSelectItem(ctx);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * The rendered operands (left, right) of a top level {@code a + b} or {@code a - b}, or {@code null} if the
     * select item is something else. When the analysis finds a DATE operand, Spark names the item
     * {@code date_add(date, n)} / {@code date_sub(date, n)} instead of {@code (a + b)}, built from these.
     */
    public static String[] getAdditiveOperands(SparkSqlBaseParser.ExpressionContext ctx) {
        if (ctx == null) {
            return null;
        }
        try {
            ParseTree node = skipWrappers(ctx);
            while (node instanceof SparkSqlBaseParser.ParenthesizedExpressionContext) {
                node = skipWrappers(((SparkSqlBaseParser.ParenthesizedExpressionContext) node).expression());
            }
            if (!(node instanceof SparkSqlBaseParser.ArithmeticBinaryContext)) {
                return null;
            }
            SparkSqlBaseParser.ArithmeticBinaryContext binary = (SparkSqlBaseParser.ArithmeticBinaryContext) node;
            int type = binary.operator.getType();
            if (type != SparkSqlBaseLexer.PLUS && type != SparkSqlBaseLexer.MINUS) {
                return null;
            }
            String left = render(binary.left);
            String right = render(binary.right);
            return left == null || right == null ? null : new String[] {left, right};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Batch 15: the Spark text of an expression as Spark prints it in an error message (toSQLExpr of the analyzed
     * expression, which renders like a column name: {@code (0.5 + 0.6)}, {@code CAST(NULL AS DOUBLE)}, a string
     * literal without its quotes), or {@code null} when it cannot be rendered. Never throws.
     */
    public static String renderExpression(ParseTree tree) {
        if (tree == null) {
            return null;
        }
        try {
            return render(tree);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------- select item ---------------------------------------------------

    /**
     * The name of a whole select item. It differs from the plain rendering in one place: Spark aliases a top
     * level cast of a named expression (a column) with the name of its child, so {@code CAST(c AS t)} is named
     * like {@code c}.
     */
    private static String renderSelectItem(ParseTree tree) {
        ParseTree node = skipWrappers(tree);
        if (node instanceof SparkSqlBaseParser.ParenthesizedExpressionContext) {
            return renderSelectItem(((SparkSqlBaseParser.ParenthesizedExpressionContext) node).expression());
        }
        if (node instanceof SparkSqlBaseParser.CastContext) {
            String name = attributeName(((SparkSqlBaseParser.CastContext) node).expression());
            if (name != null) {
                return name;
            }
        }
        if (node instanceof SparkSqlBaseParser.CastByColonContext) {
            String name = attributeName(((SparkSqlBaseParser.CastByColonContext) node).primaryExpression());
            if (name != null) {
                return name;
            }
        }
        return render(node);
    }

    /**
     * The bare name of a column reference, with any qualifier dropped, like Spark's analyzed attribute name.
     */
    private static String attributeName(ParseTree tree) {
        ParseTree node = skipWrappers(tree);
        if (node instanceof SparkSqlBaseParser.ParenthesizedExpressionContext) {
            return attributeName(((SparkSqlBaseParser.ParenthesizedExpressionContext) node).expression());
        }
        if (node instanceof SparkSqlBaseParser.ColumnReferenceContext) {
            return SparkParserUtils.identifier(((SparkSqlBaseParser.ColumnReferenceContext) node).identifier());
        }
        if (node instanceof SparkSqlBaseParser.DereferenceContext) {
            // a.b is either table.column or a struct field: both keep the last name in an output column name
            return SparkParserUtils.identifier(((SparkSqlBaseParser.DereferenceContext) node).fieldName);
        }
        return null;
    }

    // ------------------------------------------- expressions ---------------------------------------------------

    private static String render(ParseTree tree) {
        ParseTree node = skipWrappers(tree);
        if (node instanceof SparkSqlBaseParser.BooleanExpressionContext) {
            return renderBoolean((SparkSqlBaseParser.BooleanExpressionContext) node);
        }
        if (node instanceof SparkSqlBaseParser.ValueExpressionContext) {
            return renderValue((SparkSqlBaseParser.ValueExpressionContext) node);
        }
        if (node instanceof SparkSqlBaseParser.PrimaryExpressionContext) {
            return renderPrimary((SparkSqlBaseParser.PrimaryExpressionContext) node);
        }
        return null;
    }

    /**
     * Removes only the single-child rules that carry no syntax of their own. It deliberately stops at the first
     * alternative that has a meaning, unlike {@link SparkParserUtils#unwrapSingleChild}.
     */
    private static ParseTree skipWrappers(ParseTree tree) {
        ParseTree node = tree;
        while (true) {
            if (node instanceof SparkSqlBaseParser.ExpressionContext) {
                node = ((SparkSqlBaseParser.ExpressionContext) node).booleanExpression();
            } else if (node instanceof SparkSqlBaseParser.PredicatedContext
                    && ((SparkSqlBaseParser.PredicatedContext) node).predicate() == null) {
                node = ((SparkSqlBaseParser.PredicatedContext) node).valueExpression();
            } else if (node instanceof SparkSqlBaseParser.ValueExpressionDefaultContext) {
                node = ((SparkSqlBaseParser.ValueExpressionDefaultContext) node).primaryExpression();
            } else {
                return node;
            }
        }
    }

    private static String renderBoolean(SparkSqlBaseParser.BooleanExpressionContext ctx) {
        if (ctx instanceof SparkSqlBaseParser.LogicalNotContext) {
            String child = render(((SparkSqlBaseParser.LogicalNotContext) ctx).booleanExpression());
            return child == null ? null : "(NOT " + child + ")";
        }
        if (ctx instanceof SparkSqlBaseParser.LogicalBinaryContext) {
            SparkSqlBaseParser.LogicalBinaryContext binary = (SparkSqlBaseParser.LogicalBinaryContext) ctx;
            String left = render(binary.left);
            String right = render(binary.right);
            if (left == null || right == null) {
                return null;
            }
            String operator = binary.operator.getType() == SparkSqlBaseLexer.AND ? "AND" : "OR";
            return "(" + left + " " + operator + " " + right + ")";
        }
        if (ctx instanceof SparkSqlBaseParser.PredicatedContext) {
            return renderPredicated((SparkSqlBaseParser.PredicatedContext) ctx);
        }
        // EXISTS and subquery predicates have no stable pretty form here
        return null;
    }

    private static String renderPredicated(SparkSqlBaseParser.PredicatedContext ctx) {
        String value = render(ctx.valueExpression());
        SparkSqlBaseParser.PredicateContext predicate = ctx.predicate();
        if (predicate == null) {
            return value;
        }
        if (value == null) {
            return null;
        }
        boolean not = predicate.NOT() != null;
        switch (predicate.kind.getType()) {
            case SparkSqlBaseLexer.BETWEEN: {
                String lower = render(predicate.lower);
                String upper = render(predicate.upper);
                if (lower == null || upper == null) {
                    return null;
                }
                String range = "((" + value + " >= " + lower + ") AND (" + value + " <= " + upper + "))";
                return not ? "(NOT " + range + ")" : range;
            }
            case SparkSqlBaseLexer.IN: {
                if (predicate.query() != null) {
                    return null;
                }
                List<String> items = new ArrayList<>();
                for (SparkSqlBaseParser.ExpressionContext item : predicate.expression()) {
                    String rendered = render(item);
                    if (rendered == null) {
                        return null;
                    }
                    items.add(rendered);
                }
                String in = "(" + value + " IN (" + String.join(", ", items) + "))";
                return not ? "(NOT " + in + ")" : in;
            }
            case SparkSqlBaseLexer.RLIKE: {
                String pattern = render(predicate.pattern);
                if (pattern == null) {
                    return null;
                }
                String rlike = "RLIKE(" + value + ", " + pattern + ")";
                return not ? "(NOT " + rlike + ")" : rlike;
            }
            case SparkSqlBaseLexer.LIKE:
            case SparkSqlBaseLexer.ILIKE: {
                if (predicate.quantifier != null) {
                    return null;
                }
                // Spark drops the ESCAPE clause from the name of a LIKE
                String pattern = render(predicate.pattern);
                if (pattern == null) {
                    return null;
                }
                String like = predicate.kind.getType() == SparkSqlBaseLexer.ILIKE
                        ? "ilike(" + value + ", " + pattern + ")"
                        : value + " LIKE " + pattern;
                return not ? "(NOT " + like + ")" : like;
            }
            case SparkSqlBaseLexer.NULL:
                return "(" + value + (not ? " IS NOT NULL)" : " IS NULL)");
            case SparkSqlBaseLexer.TRUE:
            case SparkSqlBaseLexer.FALSE: {
                String literal = predicate.kind.getType() == SparkSqlBaseLexer.TRUE ? "true" : "false";
                String equal = "(" + value + " <=> " + literal + ")";
                return not ? "(NOT " + equal + ")" : equal;
            }
            case SparkSqlBaseLexer.UNKNOWN: {
                String unknown = "(" + value + " IS UNKNOWN)";
                return not ? "(NOT " + unknown + ")" : unknown;
            }
            case SparkSqlBaseLexer.DISTINCT: {
                String right = render(predicate.right);
                if (right == null) {
                    return null;
                }
                String equal = "(" + value + " <=> " + right + ")";
                return not ? equal : "(NOT " + equal + ")";
            }
            default:
                return null;
        }
    }

    private static String renderValue(SparkSqlBaseParser.ValueExpressionContext ctx) {
        if (ctx instanceof SparkSqlBaseParser.ArithmeticUnaryContext) {
            SparkSqlBaseParser.ArithmeticUnaryContext unary = (SparkSqlBaseParser.ArithmeticUnaryContext) ctx;
            String child = render(unary.valueExpression());
            if (child == null) {
                return null;
            }
            switch (unary.operator.getType()) {
                case SparkSqlBaseLexer.MINUS:
                    return "(- " + child + ")";
                case SparkSqlBaseLexer.PLUS:
                    return "(+ " + child + ")";
                case SparkSqlBaseLexer.TILDE:
                    return "~" + child;
                default:
                    return null;
            }
        }
        if (ctx instanceof SparkSqlBaseParser.ArithmeticBinaryContext) {
            SparkSqlBaseParser.ArithmeticBinaryContext binary = (SparkSqlBaseParser.ArithmeticBinaryContext) ctx;
            String left = render(binary.left);
            String right = render(binary.right);
            if (left == null || right == null) {
                return null;
            }
            if (binary.operator.getType() == SparkSqlBaseLexer.CONCAT_PIPE) {
                return "concat(" + left + ", " + right + ")";
            }
            String operator;
            switch (binary.operator.getType()) {
                case SparkSqlBaseLexer.PLUS:
                    operator = "+";
                    break;
                case SparkSqlBaseLexer.MINUS:
                    operator = "-";
                    break;
                case SparkSqlBaseLexer.ASTERISK:
                    operator = "*";
                    break;
                case SparkSqlBaseLexer.SLASH:
                    operator = "/";
                    break;
                case SparkSqlBaseLexer.PERCENT:
                    operator = "%";
                    break;
                case SparkSqlBaseLexer.DIV:
                    operator = "div";
                    break;
                case SparkSqlBaseLexer.AMPERSAND:
                    operator = "&";
                    break;
                case SparkSqlBaseLexer.HAT:
                    operator = "^";
                    break;
                case SparkSqlBaseLexer.PIPE:
                    operator = "|";
                    break;
                default:
                    return null;
            }
            return "(" + left + " " + operator + " " + right + ")";
        }
        if (ctx instanceof SparkSqlBaseParser.ShiftExpressionContext) {
            // Spark 4.2: (a << b), (a >> b), (a >>> b)
            SparkSqlBaseParser.ShiftExpressionContext shift = (SparkSqlBaseParser.ShiftExpressionContext) ctx;
            String left = render(shift.left);
            String right = render(shift.right);
            if (left == null || right == null) {
                return null;
            }
            return "(" + left + " " + shift.shiftOperator().getText() + " " + right + ")";
        }
        if (ctx instanceof SparkSqlBaseParser.ComparisonContext) {
            SparkSqlBaseParser.ComparisonContext comparison = (SparkSqlBaseParser.ComparisonContext) ctx;
            String left = render(comparison.left);
            String right = render(comparison.right);
            if (left == null || right == null) {
                return null;
            }
            switch (comparison.comparisonOperator().getStart().getType()) {
                case SparkSqlBaseLexer.EQ:
                    return "(" + left + " = " + right + ")";
                case SparkSqlBaseLexer.NSEQ:
                    return "(" + left + " <=> " + right + ")";
                case SparkSqlBaseLexer.NEQ:
                case SparkSqlBaseLexer.NEQJ:
                    return "(NOT (" + left + " = " + right + "))";
                case SparkSqlBaseLexer.LT:
                    return "(" + left + " < " + right + ")";
                case SparkSqlBaseLexer.LTE:
                    return "(" + left + " <= " + right + ")";
                case SparkSqlBaseLexer.GT:
                    return "(" + left + " > " + right + ")";
                case SparkSqlBaseLexer.GTE:
                    return "(" + left + " >= " + right + ")";
                default:
                    return null;
            }
        }
        return null;
    }

    // -------------------------------------------- primaries ----------------------------------------------------

    private static String renderPrimary(SparkSqlBaseParser.PrimaryExpressionContext ctx) {
        if (ctx instanceof SparkSqlBaseParser.ColumnReferenceContext) {
            return SparkParserUtils.identifier(((SparkSqlBaseParser.ColumnReferenceContext) ctx).identifier());
        }
        if (ctx instanceof SparkSqlBaseParser.DereferenceContext) {
            return SparkParserUtils.identifier(((SparkSqlBaseParser.DereferenceContext) ctx).fieldName);
        }
        if (ctx instanceof SparkSqlBaseParser.ParenthesizedExpressionContext) {
            return render(((SparkSqlBaseParser.ParenthesizedExpressionContext) ctx).expression());
        }
        if (ctx instanceof SparkSqlBaseParser.CurrentLikeContext) {
            return renderCurrentLike((SparkSqlBaseParser.CurrentLikeContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.CastContext) {
            return renderCast((SparkSqlBaseParser.CastContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.CastByColonContext) {
            // Spark 4.2: a::t is named like CAST(a AS t)
            SparkSqlBaseParser.CastByColonContext cast = (SparkSqlBaseParser.CastByColonContext) ctx;
            String child = render(cast.primaryExpression());
            String type = renderType(cast.dataType());
            return child == null || type == null ? null : "CAST(" + child + " AS " + type + ")";
        }
        if (ctx instanceof SparkSqlBaseParser.SearchedCaseContext) {
            return renderSearchedCase((SparkSqlBaseParser.SearchedCaseContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.SimpleCaseContext) {
            return renderSimpleCase((SparkSqlBaseParser.SimpleCaseContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.StructContext) {
            return renderStruct((SparkSqlBaseParser.StructContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.ConstantDefaultContext) {
            return renderConstant(((SparkSqlBaseParser.ConstantDefaultContext) ctx).constant());
        }
        if (ctx instanceof SparkSqlBaseParser.FunctionCallContext) {
            return renderFunctionCall((SparkSqlBaseParser.FunctionCallContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.SubstringContext) {
            return renderSubstring((SparkSqlBaseParser.SubstringContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.TrimContext) {
            return renderTrim((SparkSqlBaseParser.TrimContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.ExtractContext) {
            return renderExtract((SparkSqlBaseParser.ExtractContext) ctx);
        }
        if (ctx instanceof SparkSqlBaseParser.PercentileContext) {
            return renderPercentile((SparkSqlBaseParser.PercentileContext) ctx);
        }
        return null;
    }

    private static String renderCurrentLike(SparkSqlBaseParser.CurrentLikeContext ctx) {
        switch (ctx.name.getType()) {
            case SparkSqlBaseLexer.CURRENT_DATE:
                return "current_date()";
            case SparkSqlBaseLexer.CURRENT_TIMESTAMP:
                return "current_timestamp()";
            default:
                // CURRENT_USER and USER
                return "current_user()";
        }
    }

    private static String renderCast(SparkSqlBaseParser.CastContext ctx) {
        String child = render(ctx.expression());
        String type = renderType(ctx.dataType());
        if (child == null || type == null) {
            return null;
        }
        String name = ctx.name.getType() == SparkSqlBaseLexer.TRY_CAST ? "TRY_CAST" : "CAST";
        return name + "(" + child + " AS " + type + ")";
    }

    private static String renderSearchedCase(SparkSqlBaseParser.SearchedCaseContext ctx) {
        StringBuilder builder = new StringBuilder("CASE");
        if (!appendWhenClauses(builder, ctx.whenClause())) {
            return null;
        }
        String elseValue = ctx.elseExpression == null ? null : render(ctx.elseExpression);
        if (ctx.elseExpression != null && elseValue == null) {
            return null;
        }
        if (elseValue != null) {
            builder.append(" ELSE ").append(elseValue);
        }
        return builder.append(" END").toString();
    }

    private static String renderSimpleCase(SparkSqlBaseParser.SimpleCaseContext ctx) {
        String value = render(ctx.value);
        if (value == null) {
            return null;
        }
        StringBuilder builder = new StringBuilder("CASE");
        for (SparkSqlBaseParser.WhenClauseContext clause : ctx.whenClause()) {
            String condition = render(clause.condition);
            String result = render(clause.result);
            if (condition == null || result == null) {
                return null;
            }
            builder.append(" WHEN (").append(value).append(" = ").append(condition).append(") THEN ")
                    .append(result);
        }
        String elseValue = ctx.elseExpression == null ? null : render(ctx.elseExpression);
        if (ctx.elseExpression != null && elseValue == null) {
            return null;
        }
        if (elseValue != null) {
            builder.append(" ELSE ").append(elseValue);
        }
        return builder.append(" END").toString();
    }

    private static boolean appendWhenClauses(StringBuilder builder,
                                             List<SparkSqlBaseParser.WhenClauseContext> clauses) {
        for (SparkSqlBaseParser.WhenClauseContext clause : clauses) {
            String condition = render(clause.condition);
            String result = render(clause.result);
            if (condition == null || result == null) {
                return false;
            }
            builder.append(" WHEN ").append(condition).append(" THEN ").append(result);
        }
        return true;
    }

    private static String renderStruct(SparkSqlBaseParser.StructContext ctx) {
        if (ctx.argument.isEmpty()) {
            return null;
        }
        List<String> fields = new ArrayList<>();
        for (SparkSqlBaseParser.NamedExpressionContext argument : ctx.argument) {
            String value = render(argument.expression());
            if (value == null) {
                return null;
            }
            if (argument.name == null) {
                fields.add(value);
            } else {
                fields.add(value + " AS " + SparkParserUtils.identifier(argument.name));
            }
        }
        return "struct(" + String.join(", ", fields) + ")";
    }

    private static String renderSubstring(SparkSqlBaseParser.SubstringContext ctx) {
        String str = render(ctx.str);
        String pos = render(ctx.pos);
        if (str == null || pos == null) {
            return null;
        }
        // Spark always shows the length; without one it is the maximum integer
        String len = ctx.len == null ? "2147483647" : render(ctx.len);
        if (len == null) {
            return null;
        }
        // Spark names the standard FROM form "substring", the comma form keeps the spelling it was called with
        String name = ctx.FROM() != null
                ? "substring" : ctx.getChild(0).getText().toLowerCase(Locale.ROOT);
        return name + "(" + str + ", " + pos + ", " + len + ")";
    }

    private static String renderTrim(SparkSqlBaseParser.TrimContext ctx) {
        String src = render(ctx.srcStr);
        if (src == null) {
            return null;
        }
        String trim = ctx.trimStr == null ? null : render(ctx.trimStr);
        if (ctx.trimStr != null && trim == null) {
            return null;
        }
        if (trim != null) {
            String direction = "BOTH";
            if (ctx.trimOption != null && ctx.trimOption.getType() != SparkSqlBaseLexer.BOTH) {
                direction = ctx.trimOption.getType() == SparkSqlBaseLexer.LEADING ? "LEADING" : "TRAILING";
            }
            return "TRIM(" + direction + " " + trim + " FROM " + src + ")";
        }
        if (ctx.trimOption == null || ctx.trimOption.getType() == SparkSqlBaseLexer.BOTH) {
            return "trim(" + src + ")";
        }
        return (ctx.trimOption.getType() == SparkSqlBaseLexer.LEADING ? "ltrim(" : "rtrim(") + src + ")";
    }

    private static String renderExtract(SparkSqlBaseParser.ExtractContext ctx) {
        String source = render(ctx.source);
        if (source == null) {
            return null;
        }
        return "extract(" + SparkParserUtils.identifier(ctx.field).toLowerCase(Locale.ROOT) + " FROM " + source + ")";
    }

    /**
     * Batch 15 (batch15-leftovers.md 1.1): {@code percentile_cont(0.5) WITHIN GROUP (ORDER BY g)}, the name of
     * Spark's PercentileCont in a WITHIN GROUP (measured on 3.5.2 and 4.2.0, b15_pc_name_*): the percentage as written
     * (a string without its quotes), the ordering shown only for DESC, NULLS FIRST / LAST never, and a FILTER clause
     * after it. percentile_disc and the OVER form are rejected by the parser, so they have no name.
     */
    private static String renderPercentile(SparkSqlBaseParser.PercentileContext ctx) {
        if (ctx.name.getType() != SparkSqlBaseLexer.PERCENTILE_CONT || ctx.windowSpec() != null) {
            return null;
        }
        String percentage = render(ctx.percentage);
        SparkSqlBaseParser.SortItemContext item = ctx.sortItem();
        String value = render(item.expression());
        if (percentage == null || value == null) {
            return null;
        }
        boolean descending = item.ordering != null && item.ordering.getType() == SparkSqlBaseLexer.DESC;
        String name = "percentile_cont(" + percentage + ") WITHIN GROUP (ORDER BY " + value
                + (descending ? " DESC" : "") + ")";
        if (ctx.where != null) {
            String condition = render(ctx.where);
            if (condition == null) {
                return null;
            }
            name = name + " FILTER (WHERE " + condition + ")";
        }
        return name;
    }

    // -------------------------------------------- functions ----------------------------------------------------

    /**
     * Batch 31 P31-1: whether the call is one of Spark's cast aliases ({@code float(x)}, {@code bigint(x)}, ...,
     * {@code date(x)}) with a single positional argument, which Spark resolves to a Cast.
     */
    static boolean isCastAlias(SparkSqlBaseParser.FunctionCallContext ctx) {
        String rawName = functionName(ctx.functionName());
        return rawName != null && CAST_ALIASES.contains(rawName) && ctx.argument.size() == 1
                && ctx.windowSpec() == null && ctx.where == null && ctx.setQuantifier() == null
                && ctx.nullsOption == null && ctx.argument.get(0).namedArgumentExpression() == null;
    }

    private static String renderFunctionCall(SparkSqlBaseParser.FunctionCallContext ctx) {
        String rawName = functionName(ctx.functionName());
        if (rawName == null) {
            return null;
        }
        if (isCastAlias(ctx)) {
            // batch 31 P31-1: a cast alias is a Cast, which Spark names like its argument: float(15.0) is 15.0,
            // bigint(trim(x)) is trim(x), date(c) is c (3.5.2 and 4.2.0)
            return render(ctx.argument.get(0).expression());
        }
        // the two argument ceil/floor is Spark's RoundCeil/RoundFloor, named in lower case (batch 9, b9/raw-t/hdr.txt)
        boolean roundCeilFloor = (rawName.equals("ceil") || rawName.equals("floor")) && ctx.argument.size() == 2;
        String name = UPPER_CASE_FUNCTIONS.contains(rawName) && !roundCeilFloor
                ? rawName.toUpperCase(Locale.ROOT) : rawName;
        if (rawName.equals("rlike")) {
            name = "RLIKE";
        }
        if (rawName.equals("user")) {
            name = "current_user";
        }
        if (rawName.equals("if")) {
            name = "IF";
        }

        boolean distinct = ctx.setQuantifier() != null && ctx.setQuantifier().DISTINCT() != null;
        List<String> args = new ArrayList<>();
        for (SparkSqlBaseParser.FunctionArgumentContext argument : ctx.argument) {
            if (argument.namedArgumentExpression() != null) {
                return null;
            }
            ParseTree inner = skipWrappers(argument.expression());
            if (inner instanceof SparkSqlBaseParser.StarContext star) {
                if (rawName.equals("count") && !distinct && star.qualifiedName() == null && ctx.argument.size() == 1) {
                    // Spark rewrites count(*) to count(1)
                    args.add("1");
                    continue;
                }
                if (DEFAULTED_ARGUMENT_FUNCTIONS.contains(rawName)) {
                    return null;
                }
                args.add(starMark(star));
                continue;
            }
            String rendered = render(argument.expression());
            if (rendered == null) {
                return null;
            }
            args.add(rendered);
        }
        if ((rawName.equals("round") || rawName.equals("bround")) && args.size() == 1) {
            // Spark shows the default scale
            args.add("0");
        }
        if ((rawName.equals("substr") || rawName.equals("substring")) && args.size() == 2) {
            // Spark shows the default length of the two argument form
            args.add("2147483647");
        }
        if (rawName.equals("log")) {
            name = "LOG";
            if (args.size() == 1) {
                // the one argument form is rewritten with the default base in the name Spark shows
                args.add(0, "E()");
            }
        }
        if (rawName.equals("percentile_approx") && args.size() == 2) {
            // Spark shows the default accuracy
            args.add("10000");
        }
        if (rawName.equals("percentile") && args.size() == 2) {
            // Spark shows the default frequency (batch 15, b15_median_name: percentile(g, 0.5, 1))
            args.add("1");
        }
        if (rawName.equals("lag") || rawName.equals("lead")) {
            // Spark always shows the offset and the default value of the offset functions
            if (args.size() == 1) {
                args.add("1");
                args.add("NULL");
            } else if (args.size() == 2) {
                args.add("NULL");
            }
        }
        String call = name + "(" + (distinct ? "DISTINCT " : "") + String.join(", ", args) + ")";
        if (rawName.equals("if")) {
            call = "(" + call + ")";
        }
        if (ctx.where != null) {
            String condition = render(ctx.where);
            if (condition == null) {
                return null;
            }
            call = call + " FILTER (WHERE " + condition + ")";
        }
        if (ctx.nullsOption != null) {
            // the ignore-nulls form has no name this renderer reproduces faithfully
            return null;
        }
        if (ctx.windowSpec() == null) {
            return call;
        }
        String window = renderWindowSpec(ctx.windowSpec(), rawName, args);
        return window == null ? null : call + " OVER " + window;
    }

    private static String starMark(SparkSqlBaseParser.StarContext star) {
        List<String> parts = new ArrayList<>();
        if (star.qualifiedName() != null) {
            for (SparkSqlBaseParser.IdentifierContext part : star.qualifiedName().identifier()) {
                parts.add(SparkParserUtils.identifier(part));
            }
        }
        return STAR_OPEN + String.join(String.valueOf(STAR_DOT), parts) + STAR_CLOSE;
    }

    /**
     * Batch 33 P31-103: the name with the columns in place of every star argument, {@code array(c1, c2)} for
     * {@code array(*)}. The function gives the text for the parts of a star's table name, none for a bare star.
     */
    static String expandStars(String name, Function<List<String>, String> columns) {
        if (name == null || name.indexOf(STAR_OPEN) < 0) {
            return name;
        }
        StringBuilder result = new StringBuilder();
        int from = 0;
        for (int open = name.indexOf(STAR_OPEN); open >= 0; open = name.indexOf(STAR_OPEN, from)) {
            int close = name.indexOf(STAR_CLOSE, open);
            String table = name.substring(open + 1, close);
            result.append(name, from, open)
                    .append(columns.apply(table.isEmpty() ? List.of() : List.of(table.split(String.valueOf(STAR_DOT)))));
            from = close + 1;
        }
        return result.append(name.substring(from)).toString();
    }

    /**
     * The lowercase name Spark uses for a function, the same normalization as {@code SparkExprBuilder}.
     */
    private static String functionName(SparkSqlBaseParser.FunctionNameContext ctx) {
        if (ctx.qualifiedName() == null) {
            if (ctx.IDENTIFIER_KW() != null && ctx.expression() != null) {
                return null;
            }
            return ctx.getText().toLowerCase(Locale.ROOT);
        }
        List<String> parts = new ArrayList<>();
        for (SparkSqlBaseParser.IdentifierContext part : ctx.qualifiedName().identifier()) {
            parts.add(SparkParserUtils.identifier(part));
        }
        return String.join(".", parts).toLowerCase(Locale.ROOT);
    }

    private static String renderWindowSpec(SparkSqlBaseParser.WindowSpecContext spec, String function,
                                           List<String> functionArgs) {
        if (!(spec instanceof SparkSqlBaseParser.WindowDefContext)) {
            // a named window reference needs the WINDOW clause, which is not resolved here
            return null;
        }
        SparkSqlBaseParser.WindowDefContext def = (SparkSqlBaseParser.WindowDefContext) spec;
        if (def.CLUSTER() != null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        if (!def.partition.isEmpty()) {
            List<String> partition = new ArrayList<>();
            for (SparkSqlBaseParser.ExpressionContext expression : def.partition) {
                String rendered = render(expression);
                if (rendered == null) {
                    return null;
                }
                partition.add(rendered);
            }
            parts.add("PARTITION BY " + String.join(", ", partition));
        }
        boolean ordered = !def.sortItem().isEmpty();
        if (ordered) {
            List<String> order = new ArrayList<>();
            for (SparkSqlBaseParser.SortItemContext item : def.sortItem()) {
                String rendered = renderSortItem(item);
                if (rendered == null) {
                    return null;
                }
                order.add(rendered);
            }
            parts.add("ORDER BY " + String.join(", ", order));
        }
        String frame;
        if (def.windowFrame() != null) {
            frame = renderWindowFrame(def.windowFrame());
        } else {
            frame = defaultWindowFrame(function, functionArgs, ordered);
        }
        if (frame == null) {
            return null;
        }
        parts.add(frame);
        return "(" + String.join(" ", parts) + ")";
    }

    private static String renderSortItem(SparkSqlBaseParser.SortItemContext ctx) {
        String expression = render(ctx.expression());
        if (expression == null) {
            return null;
        }
        boolean asc = ctx.DESC() == null;
        boolean nullsFirst = ctx.nullOrder == null ? asc : ctx.FIRST() != null;
        return expression + (asc ? " ASC" : " DESC") + (nullsFirst ? " NULLS FIRST" : " NULLS LAST");
    }

    private static String renderWindowFrame(SparkSqlBaseParser.WindowFrameContext ctx) {
        String start = renderFrameBound(ctx.start);
        String end = ctx.end == null ? "CURRENT ROW" : renderFrameBound(ctx.end);
        if (start == null || end == null) {
            return null;
        }
        String type = ctx.frameType.getType() == SparkSqlBaseLexer.RANGE ? "RANGE" : "ROWS";
        return type + " BETWEEN " + start + " AND " + end;
    }

    private static String renderFrameBound(SparkSqlBaseParser.FrameBoundContext ctx) {
        boolean preceding = ctx.boundType.getType() == SparkSqlBaseLexer.PRECEDING;
        if (ctx.UNBOUNDED() != null) {
            return preceding ? "UNBOUNDED PRECEDING" : "UNBOUNDED FOLLOWING";
        }
        if (ctx.CURRENT() != null) {
            return "CURRENT ROW";
        }
        String value = render(ctx.expression());
        if (value == null) {
            return null;
        }
        return value + (preceding ? " PRECEDING" : " FOLLOWING");
    }

    /**
     * The frame Spark inserts when the window definition does not have one.
     */
    private static String defaultWindowFrame(String function, List<String> functionArgs, boolean ordered) {
        if (function.equals("lag") || function.equals("lead")) {
            String offset = functionArgs.size() > 1 ? functionArgs.get(1) : "1";
            long value;
            try {
                value = Long.parseLong(offset);
            } catch (NumberFormatException e) {
                return null;
            }
            if (function.equals("lag")) {
                value = -value;
            }
            return "ROWS BETWEEN " + value + " FOLLOWING AND " + value + " FOLLOWING";
        }
        if (ROW_FRAME_FUNCTIONS.contains(function)) {
            return "ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW";
        }
        if (function.equals("cume_dist")) {
            return "RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW";
        }
        return ordered ? "RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW"
                : "ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING";
    }

    // --------------------------------------------- literals ----------------------------------------------------

    private static String renderConstant(SparkSqlBaseParser.ConstantContext ctx) {
        if (ctx instanceof SparkSqlBaseParser.NullLiteralContext) {
            return "NULL";
        }
        if (ctx instanceof SparkSqlBaseParser.BooleanLiteralContext) {
            return ((SparkSqlBaseParser.BooleanLiteralContext) ctx).booleanValue().TRUE() != null ? "true" : "false";
        }
        if (ctx instanceof SparkSqlBaseParser.StringLiteralContext) {
            StringBuilder value = new StringBuilder();
            for (SparkSqlBaseParser.StringLitContext part : ((SparkSqlBaseParser.StringLiteralContext) ctx).stringLit()) {
                value.append(SparkParserUtils.stringLit(part));
            }
            return value.toString();
        }
        if (ctx instanceof SparkSqlBaseParser.NumericLiteralContext) {
            return renderNumber(((SparkSqlBaseParser.NumericLiteralContext) ctx).number());
        }
        if (ctx instanceof SparkSqlBaseParser.TypeConstructorContext) {
            return renderTypeConstructor((SparkSqlBaseParser.TypeConstructorContext) ctx);
        }
        // parameters, intervals and other forms have no stable name here
        return null;
    }

    private static String renderNumber(SparkSqlBaseParser.NumberContext ctx) {
        String text;
        if (ctx instanceof SparkSqlBaseParser.IntegerLiteralContext) {
            text = ctx.getText();
        } else if (ctx instanceof SparkSqlBaseParser.BigIntLiteralContext) {
            text = stripSuffix(ctx.getText(), 1);
        } else if (ctx instanceof SparkSqlBaseParser.SmallIntLiteralContext
                || ctx instanceof SparkSqlBaseParser.TinyIntLiteralContext
                || ctx instanceof SparkSqlBaseParser.DoubleLiteralContext
                || ctx instanceof SparkSqlBaseParser.FloatLiteralContext) {
            text = stripSuffix(ctx.getText(), 1);
            if (ctx instanceof SparkSqlBaseParser.DoubleLiteralContext) {
                return Double.toString(Double.parseDouble(text));
            }
            if (ctx instanceof SparkSqlBaseParser.FloatLiteralContext) {
                return Float.toString(Float.parseFloat(text));
            }
        } else if (ctx instanceof SparkSqlBaseParser.BigDecimalLiteralContext) {
            text = stripSuffix(ctx.getText(), 2);
        } else if (ctx instanceof SparkSqlBaseParser.ExponentLiteralContext) {
            return Double.toString(Double.parseDouble(ctx.getText()));
        } else if (ctx instanceof SparkSqlBaseParser.DecimalLiteralContext
                || ctx instanceof SparkSqlBaseParser.LegacyDecimalLiteralContext) {
            text = ctx.getText();
        } else {
            return null;
        }
        try {
            return new BigDecimal(text).toString();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String stripSuffix(String text, int length) {
        return text.substring(0, text.length() - length);
    }

    private static String renderTypeConstructor(SparkSqlBaseParser.TypeConstructorContext ctx) {
        String value = SparkParserUtils.stringLit(ctx.stringLit());
        switch (ctx.literalType().getStart().getType()) {
            case SparkSqlBaseLexer.DATE:
                return "DATE '" + value + "'";
            case SparkSqlBaseLexer.TIMESTAMP:
            case SparkSqlBaseLexer.TIMESTAMP_LTZ:
                return "TIMESTAMP '" + value + "'";
            case SparkSqlBaseLexer.TIMESTAMP_NTZ:
                return "TIMESTAMP_NTZ '" + value + "'";
            case SparkSqlBaseLexer.BINARY_HEX:
                return "X'" + value + "'";
            default:
                return null;
        }
    }

    // ---------------------------------------------- types ------------------------------------------------------

    /**
     * The Spark spelling of a cast target type.
     */
    private static String renderType(SparkSqlBaseParser.DataTypeContext ctx) {
        if (!(ctx instanceof SparkSqlBaseParser.PrimitiveDataTypeContext)) {
            return null;
        }
        SparkSqlBaseParser.PrimitiveDataTypeContext primitive = (SparkSqlBaseParser.PrimitiveDataTypeContext) ctx;
        List<Integer> params = new ArrayList<>();
        for (TerminalNode node : primitive.INTEGER_VALUE()) {
            params.add(Integer.parseInt(node.getText()));
        }
        int first = params.isEmpty() ? -1 : params.get(0);
        int second = params.size() < 2 ? -1 : params.get(1);
        switch (primitive.type().getStart().getType()) {
            case SparkSqlBaseLexer.BOOLEAN:
                return "BOOLEAN";
            case SparkSqlBaseLexer.TINYINT:
            case SparkSqlBaseLexer.BYTE:
                return "TINYINT";
            case SparkSqlBaseLexer.SMALLINT:
            case SparkSqlBaseLexer.SHORT:
                return "SMALLINT";
            case SparkSqlBaseLexer.INT:
            case SparkSqlBaseLexer.INTEGER:
                return "INT";
            case SparkSqlBaseLexer.BIGINT:
            case SparkSqlBaseLexer.LONG:
                return "BIGINT";
            case SparkSqlBaseLexer.FLOAT:
            case SparkSqlBaseLexer.REAL:
                return "FLOAT";
            case SparkSqlBaseLexer.DOUBLE:
                return "DOUBLE";
            case SparkSqlBaseLexer.DATE:
                return "DATE";
            case SparkSqlBaseLexer.TIMESTAMP:
            case SparkSqlBaseLexer.TIMESTAMP_LTZ:
                return "TIMESTAMP";
            case SparkSqlBaseLexer.TIMESTAMP_NTZ:
                return "TIMESTAMP_NTZ";
            case SparkSqlBaseLexer.STRING:
                return "STRING";
            case SparkSqlBaseLexer.CHAR:
            case SparkSqlBaseLexer.CHARACTER:
            case SparkSqlBaseLexer.VARCHAR:
                // char and varchar are host types, the analyzed expression keeps only STRING
                return "STRING";
            case SparkSqlBaseLexer.BINARY:
                return "BINARY";
            case SparkSqlBaseLexer.DECIMAL:
            case SparkSqlBaseLexer.DEC:
            case SparkSqlBaseLexer.NUMERIC:
                return "DECIMAL(" + (first < 0 ? 10 : first) + "," + (second < 0 ? 0 : second) + ")";
            case SparkSqlBaseLexer.VOID:
                return "VOID";
            default:
                return null;
        }
    }

    /**
     * The name of a select item whose root a Spark rewrite replaced (former part of {@code SelectAnalyzer}): date + 7
     * became date_add, and an unresolved column fell back to a function. Returns {@code name} otherwise.
     */
    public static String selectItemName(SelectListItem item, Expr originalExpr, SlotRef fallbackSlot, String name) {
        if (originalExpr instanceof ArithmeticExpr && item.getAlias() == null
                && ((ArithmeticExpr) originalExpr).getDialectRewrite() != null
                && item.getOutputNameOperands() != null) {
            // date + 7 became date_add: Spark names the item after the function it is
            ArithmeticExpr arithmetic = (ArithmeticExpr) originalExpr;
            String[] operands = item.getOutputNameOperands();
            boolean swapped = arithmetic.isDialectRewriteSwapped();
            name = arithmetic.getDialectRewrite() + "(" + operands[swapped ? 1 : 0] + ", "
                    + operands[swapped ? 0 : 1] + ")";
        }
        if (fallbackSlot != null && !(item.getExpr() instanceof SlotRef)) {
            // no column of that name: Spark names the result of the function, e.g. current_date()
            name = fallbackSlot.getSparkFallbackName();
        }
        return name;
    }
}
