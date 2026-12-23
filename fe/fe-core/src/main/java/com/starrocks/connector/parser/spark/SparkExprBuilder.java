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

import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.catalog.TableName;
import com.starrocks.common.util.DateUtils;
import com.starrocks.common.util.TimeUtils;
import com.starrocks.connector.parser.spark.function.SparkExprs;
import com.starrocks.connector.parser.spark.function.SparkFunctionCallTranslator;
import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
import com.starrocks.connector.parser.spark.function.SparkP1Functions;
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.OrderByElement;
import com.starrocks.sql.ast.ParseNode;
import com.starrocks.sql.ast.QualifiedName;
import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.UnitIdentifier;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.AnalyticWindow;
import com.starrocks.sql.ast.expression.AnalyticWindowBoundary;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BetweenPredicate;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.CompoundPredicate;
import com.starrocks.sql.ast.expression.DateLiteral;
import com.starrocks.sql.ast.expression.DecimalLiteral;
import com.starrocks.sql.ast.expression.ExistsPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FloatLiteral;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.FunctionParams;
import com.starrocks.sql.ast.expression.GroupingFunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.InformationFunction;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.IntervalLiteral;
import com.starrocks.sql.ast.expression.IsNullPredicate;
import com.starrocks.sql.ast.expression.LambdaArgument;
import com.starrocks.sql.ast.expression.LambdaFunctionExpr;
import com.starrocks.sql.ast.expression.LikePredicate;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.NamedArgument;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.ast.expression.SubfieldExpr;
import com.starrocks.sql.ast.expression.Subquery;
import com.starrocks.sql.ast.expression.TimestampArithmeticExpr;
import com.starrocks.sql.ast.expression.TypeDef;
import com.starrocks.sql.ast.expression.VarBinaryLiteral;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParserBaseVisitor;
import com.starrocks.type.AnyMapType;
import com.starrocks.type.ArrayType;
import com.starrocks.type.BooleanType;
import com.starrocks.type.DateType;
import com.starrocks.type.FloatType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.NullType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.StringType;
import com.starrocks.type.StructField;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;
import com.starrocks.type.TypeFactory;
import com.starrocks.type.VarbinaryType;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.starrocks.connector.parser.spark.SparkAstBuilder.unsupported;
import static com.starrocks.connector.parser.spark.SparkParserUtils.pos;

/**
 * Builds expressions: column references, literals, operators, predicates, CASE, CAST with Spark type names,
 * function calls (including DISTINCT aggregates, FILTER and window functions), subquery expressions and EXISTS.
 *
 * <p>Every function call goes through {@link SparkFunctionCallTranslator}, except the constructors array(...) and
 * map(...), which are the StarRocks array and map expressions, and struct(...), which is named_struct with the Spark
 * field names. Window references ({@code OVER w}) are resolved against the WINDOW clause of the enclosing query.
 * INTERVAL literals exist only as an operand of {@code +} or {@code -} next to a date or timestamp, and become a
 * chain of {@link TimestampArithmeticExpr}, one per unit. TRY_CAST is a CAST: StarRocks returns NULL when a cast
 * fails.
 *
 * <p>Not covered yet (they throw {@link SparkUnsupportedException}): other uses of INTERVAL, the first/last forms
 * (#first, #last; #any_value is covered since batch 28), overlay/percentile/timestampadd forms (timestampdiff since
 * batch 31),
 * parameters markers.
 */
public class SparkExprBuilder extends SparkSqlBaseParserBaseVisitor<ParseNode> {
    private static final Set<String> EXTRACT_FIELDS = Set.of("year", "quarter", "month", "week", "day", "dayofmonth",
            "dayofweek", "dayofyear", "hour", "minute", "second");

    // batch 31 P31-2: a TIMESTAMP literal with a zone after the seconds (or their fraction), see #parseTimestamp
    private static final Pattern ZONED_TIMESTAMP = Pattern.compile(
            "([+-]?\\d{4,}-\\d{1,2}-\\d{1,2}[ T]\\d{1,2}:\\d{1,2}:\\d{1,2}(?:\\.\\d*)?)\\s*([^\\d\\s.].*)");
    // batch 31 P31-77: a DATE literal of Spark's stringToDate, see #parseDate
    private static final Pattern SPARK_DATE = Pattern.compile(
            "([+-]?)(\\d{4,7})(?:-(\\d{1,2})(?:-(\\d{1,2})(?:[ T].*)?)?)?", Pattern.DOTALL);
    // batch 31 P31-76: the special values of a DATE or TIMESTAMP literal, see #specialDateTimeValue
    private static final Set<String> SPECIAL_DATETIME_VALUES = Set.of("epoch", "now", "today", "yesterday",
            "tomorrow");
    private static final BigInteger INT_MIN = BigInteger.valueOf(Integer.MIN_VALUE);
    private static final BigInteger INT_MAX = BigInteger.valueOf(Integer.MAX_VALUE);
    private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    // The aggregates whose FILTER (WHERE cond) becomes CASE WHEN cond THEN value END around the first argument
    // (sr-fork-review C-01): each ignores a NULL value, so the rows the condition rejects do not count, and its Spark
    // rule reads that argument once (no copy that would evaluate the CASE twice). count only with one argument;
    // count(*) keeps count_if(cond). percentile_approx: the percentage and the accuracy are constants.
    private static final Set<String> FILTER_AS_CASE_AGGREGATES = Set.of(
            "avg", "mean", "sum", "try_sum", "try_avg", "count", "min", "max",
            "stddev", "std", "stddev_samp", "stddev_pop", "variance", "var_samp", "var_pop",
            "bool_or", "any", "some", "bool_and", "every", "percentile_approx");
    // The aggregates whose FILTER (WHERE cond) becomes CASE WHEN cond THEN ordering END around the second argument
    private static final Set<String> MAX_MIN_BY = Set.of("max_by", "min_by");
    // Spark: lag/lead are window functions whatever the offset (error class WINDOW_FUNCTION_WITHOUT_OVER_CLAUSE)
    // Spark's WindowFunction implementations (windowExpressions.scala), which need an ordered window
    private static final Set<String> ORDERED_WINDOW_FUNCTIONS = Set.of("row_number", "rank", "dense_rank",
            "percent_rank", "cume_dist", "ntile", "lead", "lag", "nth_value");
    // the ones Spark 4.2 prints in upper case (their sql is the pretty name in upper case)
    private static final Set<String> UPPER_CASE_WINDOW_FUNCTIONS = Set.of("rank", "dense_rank", "percent_rank");
    private static final String WINDOW_FUNCTION_WITHOUT_OVER =
            "[WINDOW_FUNCTION_WITHOUT_OVER_CLAUSE] Window function \"%s\" requires an OVER clause.";
    private static final String FUNCTION_WITH_UNSUPPORTED_SYNTAX =
            "[INVALID_SQL_SYNTAX.FUNCTION_WITH_UNSUPPORTED_SYNTAX] Invalid SQL syntax: The function `%s` does not "
                    + "support %s.";
    // Spark 3.5.2 and 4.2.0 (count.sql 16, measured b28 J1)
    private static final String COUNT_WITHOUT_ARGUMENTS = "[WRONG_NUM_ARGS.WITH_SUGGESTION] The `count` requires  >= 1 "
            + "parameters but the actual number is 0. If you have to call this function with 0 parameters, set the "
            + "legacy configuration \"spark.sql.legacy.allowParameterlessCount\" to \"true\".";
    private static final String CANNOT_SPECIFY_WINDOW_FRAME = "Cannot specify window frame for %s function.";
    private static final String WINDOW_FUNCTION_AND_FRAME_MISMATCH = "[WINDOW_FUNCTION_AND_FRAME_MISMATCH] %s "
            + "function can only be evaluated in an ordered row-based window frame with a single offset.";
    // Spark's maximum DECIMAL precision (DecimalType.MAX_PRECISION)
    private static final int MAX_DECIMAL_PRECISION = 38;

    private final SparkAstBuilder root;
    private final SparkFunctionCallTranslator functionTranslator;
    // Spark folds a valid constant string cast to an integer at parse time; an invalid or out-of-range ANSI
    // literal keeps the backend parser, which raises when it is evaluated. The snapshot is the one of the
    // statement being parsed.
    private final SparkSemantics semantics;

    public SparkExprBuilder(SparkAstBuilder root) {
        this(root, SparkFunctionCallTranslator.INSTANCE);
    }

    public SparkExprBuilder(SparkAstBuilder root, SparkFunctionCallTranslator functionTranslator) {
        this(root, functionTranslator, SparkSemantics.defaults());
    }

    public SparkExprBuilder(SparkAstBuilder root, SparkFunctionCallTranslator functionTranslator,
                            SparkSemantics semantics) {
        this.root = root;
        this.functionTranslator = functionTranslator;
        this.semantics = semantics;
    }

    private Expr expr(ParseTree tree) {
        return root.visit(tree, Expr.class);
    }

    private List<Expr> exprs(List<? extends ParseTree> trees) {
        List<Expr> result = new ArrayList<>(trees.size());
        for (ParseTree tree : trees) {
            result.add(expr(tree));
        }
        return result;
    }

    // ---------------------------------------- boolean expressions ----------------------------------------------

    @Override
    public ParseNode visitLogicalNot(SparkSqlBaseParser.LogicalNotContext ctx) {
        return new CompoundPredicate(CompoundPredicate.Operator.NOT, expr(ctx.booleanExpression()), null, pos(ctx));
    }

    @Override
    public ParseNode visitExists(SparkSqlBaseParser.ExistsContext ctx) {
        QueryRelation query = root.visit(ctx.query(), QueryRelation.class);
        return new ExistsPredicate(new Subquery(new QueryStatement(query)), false, pos(ctx));
    }

    @Override
    public ParseNode visitLogicalBinary(SparkSqlBaseParser.LogicalBinaryContext ctx) {
        CompoundPredicate.Operator op = ctx.operator.getType() == SparkSqlBaseLexer.AND
                ? CompoundPredicate.Operator.AND : CompoundPredicate.Operator.OR;
        return new CompoundPredicate(op, expr(ctx.left), expr(ctx.right), pos(ctx));
    }

    @Override
    public ParseNode visitPredicated(SparkSqlBaseParser.PredicatedContext ctx) {
        Expr value = expr(ctx.valueExpression());
        SparkSqlBaseParser.PredicateContext predicate = ctx.predicate();
        if (predicate == null) {
            return value;
        }
        NodePosition pos = pos(ctx);
        boolean not = predicate.NOT() != null;
        if (not) {
            rejectInfixBang(predicate.NOT());
        }
        switch (predicate.kind.getType()) {
            case SparkSqlBaseLexer.BETWEEN:
                return new BetweenPredicate(value, expr(predicate.lower), expr(predicate.upper), not, pos);
            case SparkSqlBaseLexer.IN: {
                // Spark evaluates the list lazily and stops at the first match; the mark lets the analyzer rewrite
                // an ANSI list that holds a raising conversion (SparkFunctionRewriter#rewriteInPredicate). A
                // nested predicate is not stamped by SparkAstBuilder, so the snapshot is set here.
                InPredicate inPredicate;
                if (predicate.query() != null) {
                    QueryRelation query = root.visit(predicate.query(), QueryRelation.class);
                    inPredicate = new InPredicate(value, new Subquery(new QueryStatement(query)), not, pos);
                } else {
                    inPredicate = new InPredicate(value, exprs(predicate.expression()), not, pos);
                }
                inPredicate.setDialectContext(semantics);
                return inPredicate;
            }
            case SparkSqlBaseLexer.RLIKE: {
                // Spark's LIKE/RLIKE implicitly casts both operands to STRING (StringRegexExpression extends
                // ImplicitCastInputTypes); the mark lets the analyzer insert that conversion, see
                // ExpressionAnalyzer#visitLikePredicate.
                LikePredicate rlike = new LikePredicate(LikePredicate.Operator.REGEXP, value,
                        expr(predicate.pattern), pos);
                rlike.setDialectContext(semantics);
                return negateIf(not, rlike, pos);
            }
            case SparkSqlBaseLexer.LIKE:
            case SparkSqlBaseLexer.ILIKE:
                return buildLike(predicate, value, not, pos);
            case SparkSqlBaseLexer.NULL:
                return new IsNullPredicate(value, not, pos);
            case SparkSqlBaseLexer.TRUE:
                return negateIf(not, new BinaryPredicate(BinaryType.EQ_FOR_NULL, value, new BoolLiteral(true), pos),
                        pos);
            case SparkSqlBaseLexer.FALSE:
                return negateIf(not, new BinaryPredicate(BinaryType.EQ_FOR_NULL, value, new BoolLiteral(false), pos),
                        pos);
            case SparkSqlBaseLexer.UNKNOWN:
                return new IsNullPredicate(value, not, pos);
            case SparkSqlBaseLexer.DISTINCT:
                // IS [NOT] DISTINCT FROM is the negation of the null safe equality
                return negateIf(!not, new BinaryPredicate(BinaryType.EQ_FOR_NULL, value, expr(predicate.right), pos),
                        pos);
            default:
                throw unsupported(predicate);
        }
    }

    // The text of Spark 4.2.0 for the discontinued infix '!' (SYNTAX_DISCONTINUED.BANG_EQUALS_NOT).
    private static final String BANG_EQUALS_NOT = "[SYNTAX_DISCONTINUED.BANG_EQUALS_NOT] Support of the clause or "
            + "keyword: ! has been discontinued in this context. The '!' keyword is only supported as an alias for "
            + "the prefix operator 'NOT'. Use the 'NOT' keyword instead for infix clauses such as `NOT LIKE`, "
            + "`NOT IN`, `NOT BETWEEN`, etc. To re-enable the '!' keyword, set \"spark.sql.legacy.bangEqualsNot\" "
            + "to \"true\". SQLSTATE: 42601";

    /**
     * The 3.5 grammar reads '!' as another spelling of NOT, so {@code a ! in (...)} parses. Spark 4.2 keeps '!' as the
     * prefix operator only and refuses it in the infix forms BETWEEN, IN, LIKE, ILIKE, RLIKE, IS NULL, IS TRUE /
     * FALSE / UNKNOWN and IS DISTINCT FROM. The prefix form is {@code visitLogicalNot} and is not affected. The error
     * is a SemanticException, which the dialect does not hand over to the StarRocks parser.
     */
    private static void rejectInfixBang(TerminalNode not) {
        if ("!".equals(not.getSymbol().getText()) && SparkSemantics.current().isV42()) {
            throw new SemanticException(BANG_EQUALS_NOT, pos(not.getSymbol()));
        }
    }

    private Expr buildLike(SparkSqlBaseParser.PredicateContext predicate, Expr value, boolean not, NodePosition pos) {
        boolean ilike = predicate.kind.getType() == SparkSqlBaseLexer.ILIKE;
        if (predicate.quantifier != null) {
            // LIKE ANY (p1, p2) is (value LIKE p1 OR value LIKE p2), LIKE ALL is the conjunction. NOT negates each
            // LIKE before they are combined (Spark AstBuilder.invertIfNotDefined, NotLikeAny/NotLikeAll): NOT LIKE ANY
            // holds when some pattern does not match, NOT LIKE ALL when none matches
            if (predicate.expression().isEmpty()) {
                throw unsupported("LIKE ANY/SOME/ALL without patterns");
            }
            boolean all = predicate.quantifier.getType() == SparkSqlBaseLexer.ALL;
            Expr combined = null;
            for (SparkSqlBaseParser.ExpressionContext patternCtx : predicate.expression()) {
                Expr pattern = expr(patternCtx);
                if (pattern instanceof StringLiteral literal) {
                    checkLikePattern(literal.getValue(), '\\', predicate);
                }
                Expr like = negateIf(not,
                        like(combined == null ? value : value.clone(), pattern, ilike, pos), pos);
                combined = combined == null ? like : new CompoundPredicate(
                        all ? CompoundPredicate.Operator.AND : CompoundPredicate.Operator.OR, combined, like, pos);
            }
            return combined;
        }
        Expr pattern = expr(predicate.pattern);
        if (predicate.escapeChar != null) {
            pattern = escapePattern(pattern, SparkParserUtils.stringLit(predicate.escapeChar), predicate);
        } else if (pattern instanceof StringLiteral literal) {
            checkLikePattern(literal.getValue(), '\\', predicate);
        }
        return negateIf(not, like(value, pattern, ilike, pos), pos);
    }

    private Expr like(Expr value, Expr pattern, boolean ilike, NodePosition pos) {
        if (ilike) {
            // ilike(a, b) is like(lower(a), lower(b))
            return new FunctionCallExpr(FunctionSet.LIKE, Lists.newArrayList(
                    new FunctionCallExpr(FunctionSet.LOWER, Lists.newArrayList(value)),
                    new FunctionCallExpr(FunctionSet.LOWER, Lists.newArrayList(pattern))), pos);
        }
        // Spark implicitly casts both operands to STRING (see the RLIKE branch of visitPredicated)
        LikePredicate like = new LikePredicate(LikePredicate.Operator.LIKE, value, pattern, pos);
        like.setDialectContext(semantics);
        return like;
    }

    /**
     * LIKE ... ESCAPE 'c': StarRocks only knows the backslash as escape character, so a literal pattern is
     * rewritten: "c%", "c_" and "cc" become "\%", "\_" and "c", and a literal backslash is doubled.
     */
    private static Expr escapePattern(Expr pattern, String escape, ParserRuleContext ctx) {
        if (escape.length() != 1) {
            throw new ParsingException("Invalid escape string: the escape string must have only one character",
                    pos(ctx));
        }
        if (!(pattern instanceof StringLiteral)) {
            throw unsupported("LIKE ... ESCAPE with a pattern that is not a string literal");
        }
        char escapeChar = escape.charAt(0);
        String text = ((StringLiteral) pattern).getValue();
        checkLikePattern(text, escapeChar, ctx);
        if (escapeChar == '\\') {
            return pattern;
        }
        StringBuilder rewritten = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == escapeChar && i + 1 < text.length()) {
                char next = text.charAt(++i);
                if (next == '%' || next == '_') {
                    rewritten.append('\\').append(next);
                } else if (next == '\\') {
                    rewritten.append("\\\\");
                } else {
                    rewritten.append(next);
                }
            } else if (c == '\\') {
                rewritten.append("\\\\");
            } else {
                rewritten.append(c);
            }
        }
        return new StringLiteral(rewritten.toString(), pattern.getPos());
    }

    /**
     * Batch 31 P31-78 (R5 postgreSQL/strings 54..61): Spark's StringUtils.escapeLikeRegex (3.5.2 and 4.2.0) allows the
     * escape character only before {@code _}, {@code %} or itself, and not as the last character; otherwise a literal
     * pattern fails the analysis with INVALID_FORMAT.ESC_IN_THE_MIDDLE or ESC_AT_THE_END. The default escape character
     * is the backslash ({@code 'a\\b'} fails as well). StarRocks takes the character after the escape as itself.
     */
    private static void checkLikePattern(String pattern, char escapeChar, ParserRuleContext ctx) {
        for (int i = 0; i < pattern.length(); i++) {
            if (pattern.charAt(i) != escapeChar) {
                continue;
            }
            if (i + 1 == pattern.length()) {
                throw invalidLikePattern("ESC_AT_THE_END", pattern, "The escape character is not allowed to end with.",
                        ctx);
            }
            char next = pattern.charAt(++i);
            if (next != '_' && next != '%' && next != escapeChar) {
                throw invalidLikePattern("ESC_IN_THE_MIDDLE", pattern,
                        "The escape character is not allowed to precede '" + next + "'.", ctx);
            }
        }
    }

    private static SemanticException invalidLikePattern(String subclass, String pattern, String detail,
                                                        ParserRuleContext ctx) {
        // the format is Spark's toSQLValue of the pattern: quoted, a backslash and a quote escaped
        String format = "'" + pattern.replace("\\", "\\\\").replace("'", "\\'") + "'";
        return new SemanticException("[INVALID_FORMAT." + subclass + "] The format is invalid: " + format + ". "
                + detail + (SparkSemantics.current().isV42() ? " SQLSTATE: 42601" : ""), pos(ctx));
    }

    private static Expr negateIf(boolean negate, Expr expr, NodePosition pos) {
        return negate ? new CompoundPredicate(CompoundPredicate.Operator.NOT, expr, null, pos) : expr;
    }

    // ---------------------------------------- value expressions ------------------------------------------------

    @Override
    public ParseNode visitArithmeticUnary(SparkSqlBaseParser.ArithmeticUnaryContext ctx) {
        Expr child = expr(ctx.valueExpression());
        NodePosition pos = pos(ctx);
        switch (ctx.operator.getType()) {
            case SparkSqlBaseLexer.MINUS:
                ArithmeticExpr negate =
                        new ArithmeticExpr(ArithmeticExpr.Operator.MULTIPLY, new IntLiteral(-1), child, pos);
                negate.setDialectUnaryMinus(true);
                return sparkArithmetic(negate);
            case SparkSqlBaseLexer.PLUS:
                return unaryPlus(child, pos);
            default:
                return new ArithmeticExpr(ArithmeticExpr.Operator.BITNOT, child, null, pos);
        }
    }

    /**
     * Batch 31 P31-31 (R2 P1-03): Spark's UnaryPositive takes a number or an interval; {@code +DATE '1999-01-01'},
     * {@code +TIMESTAMP '...'}, {@code +map(1, 2)}, {@code +array(1, 2)}, {@code +named_struct(...)}, {@code +X'1'} and
     * {@code +true} are UNEXPECTED_INPUT_TYPE (literals.sql of 3.5.2 and 4.2.0), where the dialect dropped the sign.
     * For those literal and constructor forms the sign becomes the Spark call {@code positive(x)}, whose operand
     * check raises at analysis (SparkFunctionRewriter#rewriteNegativePositive); any other operand keeps the sign
     * dropped, as before (a column of such a type is a known difference).
     */
    private static Expr unaryPlus(Expr child, NodePosition pos) {
        boolean rejected = child instanceof DateLiteral || child instanceof BoolLiteral
                || child instanceof VarBinaryLiteral || child instanceof MapExpr || child instanceof ArrayExpr
                || (child instanceof FunctionCallExpr call
                && Set.of("named_struct", "struct", "row").contains(call.getFunctionName().toLowerCase(Locale.ROOT)));
        return rejected ? SparkExprs.sparkFn("positive", Lists.newArrayList(child), pos) : child;
    }

    @Override
    public ParseNode visitArithmeticBinary(SparkSqlBaseParser.ArithmeticBinaryContext ctx) {
        Expr left = expr(ctx.left);
        Expr right = expr(ctx.right);
        NodePosition pos = pos(ctx);
        if (left instanceof SparkInterval || right instanceof SparkInterval) {
            return buildIntervalArithmetic(ctx, left, right, pos);
        }
        ArithmeticExpr.Operator op;
        switch (ctx.operator.getType()) {
            case SparkSqlBaseLexer.ASTERISK:
                op = ArithmeticExpr.Operator.MULTIPLY;
                break;
            case SparkSqlBaseLexer.SLASH:
                op = ArithmeticExpr.Operator.DIVIDE;
                break;
            case SparkSqlBaseLexer.PERCENT:
                op = ArithmeticExpr.Operator.MOD;
                break;
            case SparkSqlBaseLexer.DIV:
                op = ArithmeticExpr.Operator.INT_DIVIDE;
                break;
            case SparkSqlBaseLexer.PLUS:
                op = ArithmeticExpr.Operator.ADD;
                break;
            case SparkSqlBaseLexer.MINUS:
                op = ArithmeticExpr.Operator.SUBTRACT;
                break;
            case SparkSqlBaseLexer.AMPERSAND:
                op = ArithmeticExpr.Operator.BITAND;
                break;
            case SparkSqlBaseLexer.HAT:
                op = ArithmeticExpr.Operator.BITXOR;
                break;
            case SparkSqlBaseLexer.PIPE:
                op = ArithmeticExpr.Operator.BITOR;
                break;
            case SparkSqlBaseLexer.CONCAT_PIPE:
                // string concatenation; array concatenation by || is not translated yet
                return functionTranslator.translate(new FunctionCallExpr("concat",
                        Lists.newArrayList(left, right), pos));
            default:
                throw unsupported(ctx);
        }
        return sparkArithmetic(new ArithmeticExpr(op, left, right, pos));
    }

    /**
     * Marks the arithmetic operators whose meaning depends on the operand types in Spark: {@code date + 7} is
     * {@code date_add}, {@code date - date} is an interval, and a DATE or TIMESTAMP in {@code *}, {@code /},
     * {@code %}, {@code div} is an error, where StarRocks computes with the number the date converts to. The
     * analyzer, which knows the types, rewrites or rejects them (SparkFunctionRewriter#rewriteArithmetic); the
     * mark carries the Spark semantics of the statement. The bit operators are left alone.
     */
    private static ArithmeticExpr sparkArithmetic(ArithmeticExpr arithmetic) {
        switch (arithmetic.getOp()) {
            case ADD:
            case SUBTRACT:
            case MULTIPLY:
            case DIVIDE:
            case MOD:
            case INT_DIVIDE:
                arithmetic.setDialectContext(SparkSemantics.current());
                break;
            default:
                break;
        }
        return arithmetic;
    }

    /**
     * {@code a << b}, {@code a >> b}, {@code a >>> b} (Spark 4.2): the calls shiftleft, shiftright and
     * shiftrightunsigned, which go through the function translator like the functions written out. Under Spark 3.5
     * the operators do not exist; the parse succeeds here only because the grammar knows the tokens, and the error is
     * the one Spark 3.5 gives for the first character of the operator.
     */
    @Override
    public ParseNode visitShiftExpression(SparkSqlBaseParser.ShiftExpressionContext ctx) {
        Token operator = ctx.shiftOperator().getStart();
        if (!SparkSemantics.current().isV42()) {
            throw syntaxErrorOfSpark35(operator);
        }
        String function;
        switch (operator.getType()) {
            case SparkSqlBaseLexer.SHIFT_LEFT:
                function = "shiftleft";
                break;
            case SparkSqlBaseLexer.SHIFT_RIGHT:
                function = "shiftright";
                break;
            default:
                function = "shiftrightunsigned";
                break;
        }
        return functionTranslator.translate(new FunctionCallExpr(function,
                Lists.newArrayList(expr(ctx.left), expr(ctx.right)), pos(ctx)));
    }

    /**
     * What Spark 3.5.2 reports for syntax that only exists since 4.2: the first character of the token. It is a
     * SemanticException because no other parser could read the statement, so a downgrade would only bury the message.
     */
    private static SemanticException syntaxErrorOfSpark35(Token token) {
        return new SemanticException("[PARSE_SYNTAX_ERROR] Syntax error at or near '" + token.getText().charAt(0)
                + "'", pos(token));
    }

    @Override
    public ParseNode visitComparison(SparkSqlBaseParser.ComparisonContext ctx) {
        BinaryType op;
        switch (ctx.comparisonOperator().getStart().getType()) {
            case SparkSqlBaseLexer.EQ:
                op = BinaryType.EQ;
                break;
            case SparkSqlBaseLexer.NEQ:
            case SparkSqlBaseLexer.NEQJ:
                op = BinaryType.NE;
                break;
            case SparkSqlBaseLexer.LT:
                op = BinaryType.LT;
                break;
            case SparkSqlBaseLexer.LTE:
                op = BinaryType.LE;
                break;
            case SparkSqlBaseLexer.GT:
                op = BinaryType.GT;
                break;
            case SparkSqlBaseLexer.GTE:
                op = BinaryType.GE;
                break;
            default:
                op = BinaryType.EQ_FOR_NULL;
                break;
        }
        return new BinaryPredicate(op, expr(ctx.left), expr(ctx.right), pos(ctx));
    }

    // ---------------------------------------------- intervals --------------------------------------------------

    /**
     * One unit of an interval: the StarRocks time unit and the amount, which can be negative.
     */
    private static final class IntervalPart {
        private final String unit;
        private final long amount;

        private IntervalPart(String unit, long amount) {
            this.unit = unit;
            this.amount = amount;
        }
    }

    /**
     * A Spark interval literal, like INTERVAL 1 DAY 2 HOURS. It is only built to be consumed by the
     * {@code +}/{@code -} next to it, which turns it into a chain of {@link TimestampArithmeticExpr}.
     */
    private static final class SparkInterval extends IntervalLiteral {
        private final List<IntervalPart> parts;

        private SparkInterval(List<IntervalPart> parts, NodePosition pos) {
            super(new IntLiteral(parts.get(0).amount), new UnitIdentifier(parts.get(0).unit), pos);
            this.parts = parts;
        }

        @Override
        public Expr clone() {
            return new SparkInterval(parts, getPos());
        }
    }

    // year-month and day-time units of "INTERVAL 'value' <from> TO <to>", in order, and the separator that follows
    private static final List<String> YEAR_MONTH_UNITS = List.of("YEAR", "MONTH");
    private static final List<String> DAY_TIME_UNITS = List.of("DAY", "HOUR", "MINUTE", "SECOND");
    private static final List<String> DAY_TIME_SEPARATORS = List.of(" ", ":", ":");

    @Override
    public ParseNode visitIntervalLiteral(SparkSqlBaseParser.IntervalLiteralContext ctx) {
        if (!isIntervalOperand(ctx)) {
            throw unsupported("INTERVAL value outside of date +/- interval");
        }
        List<IntervalPart> parts = new ArrayList<>();
        SparkSqlBaseParser.IntervalContext interval = ctx.interval();
        if (interval.errorCapturingMultiUnitsInterval() != null) {
            SparkSqlBaseParser.ErrorCapturingMultiUnitsIntervalContext multi =
                    interval.errorCapturingMultiUnitsInterval();
            if (multi.unitToUnitInterval() != null) {
                throw unsupported(ctx);
            }
            SparkSqlBaseParser.MultiUnitsIntervalContext body = multi.body;
            for (int i = 0; i < body.intervalValue().size(); i++) {
                addIntervalPart(parts, unitName(body.unit.get(i)), intervalNumber(body.intervalValue(i)), ctx);
            }
        } else {
            SparkSqlBaseParser.ErrorCapturingUnitToUnitIntervalContext single =
                    interval.errorCapturingUnitToUnitInterval();
            if (single.error1 != null || single.error2 != null) {
                throw unsupported(ctx);
            }
            parts.addAll(unitToUnitParts(single.body, ctx));
        }
        return new SparkInterval(parts, pos(ctx));
    }

    /**
     * An interval is supported as operand of a + or - only: constant -> primary -> value expression -> binary.
     */
    private static boolean isIntervalOperand(SparkSqlBaseParser.IntervalLiteralContext ctx) {
        ParserRuleContext primary = ctx.getParent();
        ParserRuleContext value = primary == null ? null : primary.getParent();
        ParserRuleContext binary = value == null ? null : value.getParent();
        if (!(primary instanceof SparkSqlBaseParser.ConstantDefaultContext)
                || !(value instanceof SparkSqlBaseParser.ValueExpressionDefaultContext)
                || !(binary instanceof SparkSqlBaseParser.ArithmeticBinaryContext)) {
            return false;
        }
        int op = ((SparkSqlBaseParser.ArithmeticBinaryContext) binary).operator.getType();
        return op == SparkSqlBaseLexer.PLUS || op == SparkSqlBaseLexer.MINUS;
    }

    private Expr buildIntervalArithmetic(SparkSqlBaseParser.ArithmeticBinaryContext ctx, Expr left, Expr right,
                                         NodePosition pos) {
        boolean add = ctx.operator.getType() == SparkSqlBaseLexer.PLUS;
        if (left instanceof SparkInterval && right instanceof SparkInterval) {
            throw unsupported("arithmetic between two INTERVAL values");
        }
        if (left instanceof SparkInterval && !add) {
            throw unsupported("INTERVAL - value");
        }
        SparkInterval interval = (SparkInterval) (left instanceof SparkInterval ? left : right);
        Expr result = left instanceof SparkInterval ? right : left;
        ArithmeticExpr.Operator op = add ? ArithmeticExpr.Operator.ADD : ArithmeticExpr.Operator.SUBTRACT;
        for (IntervalPart part : interval.parts) {
            // batch 31 P31-30: every unit of the chain carries the statement semantics, so the analysis checks the
            // operand and keeps a DATE a DATE (SparkDialectHooks#beforeVisit)
            result = SparkExprs.sparkSnapshot(
                    new TimestampArithmeticExpr(op, result, new IntLiteral(part.amount), part.unit, false, pos));
        }
        return result;
    }

    private static String unitName(ParserRuleContext unit) {
        // MONTHS -> MONTH
        String name = unit.getText().toUpperCase(Locale.ROOT);
        return name.endsWith("S") ? name.substring(0, name.length() - 1) : name;
    }

    private static BigDecimal intervalNumber(SparkSqlBaseParser.IntervalValueContext value) {
        String text;
        if (value.INTEGER_VALUE() != null) {
            text = value.INTEGER_VALUE().getText();
        } else if (value.DECIMAL_VALUE() != null) {
            text = value.DECIMAL_VALUE().getText();
        } else {
            text = SparkParserUtils.stringLit(value.stringLit()).trim();
        }
        try {
            BigDecimal number = new BigDecimal(text);
            return value.MINUS() != null ? number.negate() : number;
        } catch (NumberFormatException e) {
            throw unsupported("INTERVAL value " + text);
        }
    }

    /**
     * Adds an amount of a Spark interval unit, converted to the units StarRocks can add.
     */
    private static void addIntervalPart(List<IntervalPart> parts, String unit, BigDecimal amount,
                                        ParserRuleContext ctx) {
        try {
            switch (unit) {
                case "YEAR":
                case "MONTH":
                case "WEEK":
                case "DAY":
                case "HOUR":
                case "MINUTE":
                    parts.add(intervalPart(unit, amount.longValueExact(), ctx));
                    return;
                case "SECOND":
                    if (amount.stripTrailingZeros().scale() <= 0) {
                        parts.add(intervalPart(unit, amount.longValueExact(), ctx));
                    } else {
                        parts.add(intervalPart("MICROSECOND", amount.movePointRight(6).longValueExact(), ctx));
                    }
                    return;
                case "MILLISECOND":
                    parts.add(intervalPart("MICROSECOND", amount.movePointRight(3).longValueExact(), ctx));
                    return;
                case "MICROSECOND":
                    parts.add(intervalPart("MICROSECOND", amount.longValueExact(), ctx));
                    return;
                case "NANOSECOND":
                    parts.add(intervalPart("MICROSECOND", amount.movePointLeft(3).longValueExact(), ctx));
                    return;
                default:
                    throw unsupported(ctx);
            }
        } catch (ArithmeticException e) {
            throw unsupported("INTERVAL amount " + amount.toPlainString() + " " + unit);
        }
    }

    private static IntervalPart intervalPart(String unit, long amount, ParserRuleContext ctx) {
        if (amount > Integer.MAX_VALUE || amount < Integer.MIN_VALUE) {
            throw unsupported("INTERVAL amount out of range: " + amount + " " + unit);
        }
        return new IntervalPart(unit, amount);
    }

    /**
     * INTERVAL '1-2' YEAR TO MONTH, INTERVAL '1 02:03:04.5' DAY TO SECOND, INTERVAL '10:20' HOUR TO MINUTE, ...
     */
    private static List<IntervalPart> unitToUnitParts(SparkSqlBaseParser.UnitToUnitIntervalContext ctx,
                                                      ParserRuleContext errorCtx) {
        String from = unitName(ctx.from);
        String to = unitName(ctx.to);
        List<String> units = YEAR_MONTH_UNITS.contains(from) ? YEAR_MONTH_UNITS : DAY_TIME_UNITS;
        int first = units.indexOf(from);
        int last = units.indexOf(to);
        if (first < 0 || last <= first) {
            throw unsupported(errorCtx);
        }
        StringBuilder regex = new StringBuilder("^([+-])?");
        for (int i = first; i <= last; i++) {
            regex.append("(\\d+)");
            if (i < last) {
                regex.append(Pattern.quote(units == YEAR_MONTH_UNITS ? "-" : DAY_TIME_SEPARATORS.get(i)));
            }
        }
        if (to.equals("SECOND")) {
            regex.append("(?:\\.(\\d{1,9}))?");
        }
        regex.append("$");
        String text = ctx.value.stringLit() == null ? null : SparkParserUtils.stringLit(ctx.value.stringLit()).trim();
        Matcher matcher = text == null ? null : Pattern.compile(regex.toString()).matcher(text);
        if (matcher == null || !matcher.matches()) {
            throw unsupported("INTERVAL value " + text + " for " + from + " TO " + to);
        }
        boolean negative = "-".equals(matcher.group(1)) != (ctx.value.MINUS() != null);
        checkIntervalFields(matcher, units, first, last, text, errorCtx);
        List<IntervalPart> parts = new ArrayList<>();
        for (int i = first; i <= last; i++) {
            long amount = Long.parseLong(matcher.group(i - first + 2));
            addIntervalPart(parts, units.get(i), BigDecimal.valueOf(negative ? -amount : amount), errorCtx);
        }
        int fractionGroup = last - first + 3;
        if (to.equals("SECOND") && matcher.group(fractionGroup) != null) {
            String fraction = (matcher.group(fractionGroup) + "000000000").substring(0, 9);
            long nanos = Long.parseLong(fraction);
            if (nanos % 1000 != 0) {
                throw unsupported("INTERVAL with nanoseconds");
            }
            parts.add(intervalPart("MICROSECOND", negative ? -nanos / 1000 : nanos / 1000, errorCtx));
        }
        return parts;
    }

    /**
     * Every field after the first of INTERVAL 'value' from TO to has a range in Spark (IntervalUtils.toYMInterval and
     * castDayTimeStringToInterval, 3.5.2 and 4.2.0): month 0-11, hour 0-23, minute and second 0-59. StarRocks would
     * carry the excess into the next unit, so INTERVAL '1-13' YEAR TO MONTH added 2 years 1 month (batch 27 Z4).
     */
    private static void checkIntervalFields(Matcher matcher, List<String> units, int first, int last, String text,
                                            ParserRuleContext errorCtx) {
        for (int i = first + 1; i <= last; i++) {
            String unit = units.get(i);
            long value = Long.parseLong(matcher.group(i - first + 2));
            long max = unit.equals("MONTH") ? 11 : unit.equals("HOUR") ? 23 : 59;
            if (value > max) {
                String reason = "requirement failed: " + unit.toLowerCase(Locale.ROOT) + " " + value
                        + " outside range [0, " + max + "]";
                if (!unit.equals("MONTH")) {
                    throw new ParsingException(reason + ".", pos(errorCtx));
                }
                throw new ParsingException(SparkSemantics.current().isV42()
                        ? "[INVALID_INTERVAL_FORMAT.INTERVAL_PARSING] Error parsing '" + text + "' to interval. Please "
                        + "ensure that the value provided is in a valid format for defining an interval. You can "
                        + "reference the documentation for the correct format. Error parsing interval year-month "
                        + "string."
                        : "Error parsing interval year-month string: " + reason + ".", pos(errorCtx));
            }
        }
    }

    // -------------------------------------- primary expressions ------------------------------------------------

    @Override
    public ParseNode visitColumnReference(SparkSqlBaseParser.ColumnReferenceContext ctx) {
        String word = SparkParserUtils.identifier(ctx.identifier());
        SlotRef literalFunction = literalFunctionOrColumn(word, pos(ctx));
        if (literalFunction != null) {
            return literalFunction;
        }
        String name = word;
        SparkAstBuilder.AggregationScope aggregation = root.aggregationScope();
        if (name.equalsIgnoreCase("grouping__id") && aggregation != null && aggregation.clause() != null
                && SparkGroupingClauses.hasGroupingAnalytics(aggregation.clause())) {
            // batch 31 P31-14: the Hive virtual column grouping__id of ROLLUP, CUBE and GROUPING SETS is
            // grouping_id() (VirtualColumn.hiveGroupingIdName, 3.5.2 and 4.2.0; group-analytics.sql)
            return groupingCall("grouping_id", new ArrayList<>(), pos(ctx), ctx);
        }
        if (ctx.identifier().getStart().getType() != SparkSqlBaseLexer.BACKQUOTED_IDENTIFIER
                && Spark42UnsupportedSyntax.isCurrentLike42(name) && SparkSemantics.current().isV42()) {
            // CURRENT_PATH is an expression of its own in Spark 4.2, not a column (CURRENT_TIME is column first, see
            // literalFunctionOrColumn)
            throw Spark42UnsupportedSyntax.unsupported(name.toUpperCase(Locale.ROOT));
        }
        return new SlotRef(QualifiedName.of(List.of(name), pos(ctx)));
    }

    @Override
    public ParseNode visitDereference(SparkSqlBaseParser.DereferenceContext ctx) {
        Expr base = expr(ctx.base);
        String field = SparkParserUtils.identifier(ctx.fieldName);
        if (base instanceof SlotRef) {
            List<String> parts = new ArrayList<>(((SlotRef) base).getQualifiedName().getParts());
            parts.add(field);
            return new SlotRef(QualifiedName.of(parts, pos(ctx)));
        } else if (base instanceof SubfieldExpr) {
            SubfieldExpr subfield = (SubfieldExpr) base;
            List<String> names = new ArrayList<>(subfield.getFieldNames());
            names.add(field);
            return new SubfieldExpr(subfield.getChild(0), names, pos(ctx));
        }
        return new SubfieldExpr(base, List.of(field), pos(ctx));
    }

    @Override
    public ParseNode visitSubscript(SparkSqlBaseParser.SubscriptContext ctx) {
        // Spark arrays are 0-based. The base type is unknown here, so the analyzer keeps the index when the base
        // turns out to be an array (the back end then selects the ANSI or LEGACY error class of contract section 6)
        // and leaves maps alone. The kind is the statement snapshot, so a view keeps it.
        CollectionElementExpr element = new CollectionElementExpr(expr(ctx.value), expr(ctx.index), false);
        element.setZeroBasedSubscript(true);
        element.setSparkArrayAccess(semantics.ansi()
                ? CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_ANSI
                : CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_LEGACY);
        return element;
    }

    /**
     * Batch 31 P31-22: whether FILTER of an aggregate over a window takes the CASE form; false without a window. Spark
     * 3.5.2 raises "Window aggregate function with filter predicate is not supported yet." for any aggregate.
     */
    private boolean windowFilterAsCase(SparkSqlBaseParser.FunctionCallContext ctx, String name) {
        if (ctx.windowSpec() == null || name.equals("lag") || name.equals("lead")) {
            // lag/lead with FILTER: FUNCTION_WITH_UNSUPPORTED_SYNTAX below, in both versions
            return false;
        }
        if (!semantics.isV42()) {
            throw new SemanticException("Window aggregate function with filter predicate is not supported yet.",
                    pos(ctx));
        }
        return true;
    }

    @Override
    public ParseNode visitParenthesizedExpression(SparkSqlBaseParser.ParenthesizedExpressionContext ctx) {
        return root.visit(ctx.expression());
    }

    @Override
    public ParseNode visitSubqueryExpression(SparkSqlBaseParser.SubqueryExpressionContext ctx) {
        QueryRelation query = root.visit(ctx.query(), QueryRelation.class);
        return new Subquery(new QueryStatement(query), pos(ctx));
    }

    @Override
    public ParseNode visitCurrentLike(SparkSqlBaseParser.CurrentLikeContext ctx) {
        // CURRENT_DATE, CURRENT_TIMESTAMP, CURRENT_USER and USER, without parentheses: a column when the query has
        // one of that name and the function otherwise (Spark builds an unresolved attribute and falls back to the
        // function), which only the analyzer can tell, see literalFunctionOrColumn
        return literalFunctionOrColumn(ctx.name.getText(), pos(ctx));
    }

    /**
     * An unparenthesized {@code current_date}, {@code current_timestamp}, {@code current_user}, {@code user} and, in
     * Spark 4.2, {@code session_user} and {@code current_time}: the column reference of that name, carrying the
     * expression the analyzer puts in its place when the query has no such column (Spark's
     * LiteralFunctionResolution, identical in 3.5.2 and 4.2.0, also for a quoted name; the parenthesized form is
     * always the function). The fallback is what the parenthesized form translates to, so the analyzed query is the
     * one of the function form.
     *
     * <p>CURRENT_USER and USER are the Spark variant of the user function, which returns the bare user name, while
     * the StarRocks USER and CURRENT_USER return the MySQL form 'user'@'host' (N-I2 of the second 2026-11-11 review).
     * Spark 4.2 returns a TIME(6) for current_time, which the dialect does not have.
     *
     * @return null if the word is none of these in the Spark version of the statement
     */
    private SlotRef literalFunctionOrColumn(String word, NodePosition pos) {
        Expr fallback;
        String resultName;
        switch (word.toLowerCase(Locale.ROOT)) {
            case "current_date":
                fallback = functionTranslator.translate(new FunctionCallExpr("current_date", new ArrayList<>(), pos));
                resultName = "current_date()";
                break;
            case "current_timestamp":
                fallback = functionTranslator.translate(
                        new FunctionCallExpr("current_timestamp", new ArrayList<>(), pos));
                resultName = "current_timestamp()";
                break;
            case "current_user":
            case "user":
                fallback = new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), pos);
                resultName = "current_user()";
                break;
            case "session_user":
                if (!semantics.isV42()) {
                    return null;
                }
                fallback = new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), pos);
                resultName = "current_user()";
                break;
            case "current_time":
                if (!semantics.isV42()) {
                    return null;
                }
                fallback = SparkExprs.unsupported("", Spark42UnsupportedSyntax.PREFIX + "CURRENT_TIME", pos);
                resultName = "current_time(6)";
                break;
            default:
                return null;
        }
        SlotRef slot = new SlotRef(QualifiedName.of(List.of(word), pos));
        slot.setSparkFallback(fallback, resultName);
        return slot;
    }

    @Override
    public ParseNode visitSearchedCase(SparkSqlBaseParser.SearchedCaseContext ctx) {
        return new CaseExpr(null, whenClauses(ctx.whenClause()),
                ctx.elseExpression == null ? null : expr(ctx.elseExpression), pos(ctx));
    }

    @Override
    public ParseNode visitSimpleCase(SparkSqlBaseParser.SimpleCaseContext ctx) {
        return new CaseExpr(expr(ctx.value), whenClauses(ctx.whenClause()),
                ctx.elseExpression == null ? null : expr(ctx.elseExpression), pos(ctx));
    }

    private List<CaseWhenClause> whenClauses(List<SparkSqlBaseParser.WhenClauseContext> clauses) {
        List<CaseWhenClause> result = new ArrayList<>();
        for (SparkSqlBaseParser.WhenClauseContext clause : clauses) {
            result.add(new CaseWhenClause(expr(clause.condition), expr(clause.result), pos(clause)));
        }
        return result;
    }

    @Override
    public ParseNode visitCast(SparkSqlBaseParser.CastContext ctx) {
        return castOf(ctx, castTargetType(ctx.dataType()), expr(ctx.expression()),
                ctx.name.getType() == SparkSqlBaseLexer.TRY_CAST);
    }

    /**
     * Batch 31 (audit-b31-fix1.md, P31-1): the one argument functions that Spark's FunctionRegistry registers as cast
     * aliases (SPARK-16730, {@code castAlias}, 3.5.2 and 4.2.0): {@code float(15.0)} is {@code CAST(15.0 AS FLOAT)},
     * evaluated like CAST in the session's mode ({@code bigint('abc')} raises CAST_INVALID_INPUT under ANSI), and
     * {@code decimal(x)} is DECIMAL(10, 0). {@code date} and {@code timestamp} were already plain casts
     * (SparkDateTimeFunctions). The SQL tests build their fixtures with them (subquery/*, typeCoercion/native/*,
     * postgreSQL/int8 ...). Null for any other name.
     */
    private static Type castAliasType(String name) {
        switch (name) {
            case "boolean":
                return BooleanType.BOOLEAN;
            case "tinyint":
                return IntegerType.TINYINT;
            case "smallint":
                return IntegerType.SMALLINT;
            case "int":
                return IntegerType.INT;
            case "bigint":
                return IntegerType.BIGINT;
            case "float":
                return FloatType.FLOAT;
            case "double":
                return FloatType.DOUBLE;
            case "decimal":
                return TypeFactory.createUnifiedDecimalType(10, 0);
            case "string":
                return TypeFactory.createVarcharType(StringType.DEFAULT_STRING_LENGTH);
            case "binary":
                return VarbinaryType.VARBINARY;
            default:
                return null;
        }
    }

    /**
     * The target type of CAST, TRY_CAST and {@code ::}: Spark casts to CHAR(n) and VARCHAR(n) as to STRING, also
     * inside ARRAY, MAP and STRUCT (AstBuilder.visitCast, CharVarcharUtils.replaceCharVarcharWithStringForCast;
     * 3.5.2 and 4.2.0 without spark.sql.preserveCharVarcharTypeInfo). Batch 27 Z5: CAST('abcdef' AS CHAR(3)) was
     * 'abc' and CAST('a' AS CHAR(0)) the empty string, Spark keeps 'abcdef' and 'a'.
     */
    private Type castTargetType(SparkSqlBaseParser.DataTypeContext ctx) {
        return charVarcharAsString(toType(ctx));
    }

    private static Type charVarcharAsString(Type type) {
        if (type.isArrayType()) {
            return new ArrayType(charVarcharAsString(((ArrayType) type).getItemType()));
        }
        if (type.isMapType()) {
            MapType map = (MapType) type;
            return new MapType(charVarcharAsString(map.getKeyType()), charVarcharAsString(map.getValueType()));
        }
        if (type.isStructType()) {
            ArrayList<StructField> fields = new ArrayList<>();
            for (StructField field : ((StructType) type).getFields()) {
                fields.add(new StructField(field.getName(), charVarcharAsString(field.getType())));
            }
            return new StructType(fields);
        }
        if (type.isChar() || type.isVarchar()) {
            return TypeFactory.createVarcharType(StringType.DEFAULT_STRING_LENGTH);
        }
        return type;
    }

    /**
     * {@code value::type} (Spark 4.2) is {@code CAST(value AS type)}, built by the same path as CAST (never TRY_CAST).
     * Under Spark 3.5 the token does not exist, see {@link #visitShiftExpression}.
     */
    @Override
    public ParseNode visitCastByColon(SparkSqlBaseParser.CastByColonContext ctx) {
        if (!SparkSemantics.current().isV42()) {
            throw syntaxErrorOfSpark35(ctx.DOUBLE_COLON().getSymbol());
        }
        return castOf(ctx, castTargetType(ctx.dataType()), expr(ctx.primaryExpression()), false);
    }

    private ParseNode castOf(ParserRuleContext ctx, Type targetType, Expr value, boolean tryCast) {
        if (value instanceof StringLiteral && isSparkStringParsedIntegral(targetType.getPrimitiveType())) {
            // TRY_CAST always parses the strict integer form, while CAST parses the lenient form in non ANSI mode
            // and the strict form in ANSI mode. A malformed or out of range value is NULL in non ANSI mode and in
            // TRY_CAST, so it is folded here; an ANSI CAST has to raise like Spark does (CAST_INVALID_INPUT,
            // measured on ansi_an_35/36 and ansi_err_17/18 in tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl
            // lines 92, 93, 148 and 149), and a parse time raise would report it even for a conditional branch Spark
            // never evaluates (ansi_an_07). So only a valid ANSI constant is folded, and anything else keeps the
            // backend parser, which raises at evaluation time with the Spark error class.
            boolean ansiEnabled = semantics.ansi();
            ParseNode folded = foldStringCast(((StringLiteral) value).getValue(), targetType, ansiEnabled || tryCast,
                    pos(ctx));
            if (!(folded instanceof NullLiteral)) {
                return folded;
            }
            if (!ansiEnabled || tryCast) {
                // The folded NULL keeps the target type: Spark types CAST('abc' AS INT) and TRY_CAST('x' AS INT)
                // as int (typeof is int on 3.5.2 and 4.2.0, audit-b5b-wp3-typeof.md), so does a view or a subquery
                // column over it. A bare NULL literal would be NULL_TYPE (typeof void).
                return new CastExpr(new TypeDef(targetType), (Expr) folded, pos(ctx));
            }
            String marker = castSourceMarker(targetType.getPrimitiveType());
            FunctionCallExpr source = new FunctionCallExpr(marker, Lists.newArrayList(value), pos(ctx));
            source.setSparkSemantics(SparkSemantics.current());
            return new CastExpr(new TypeDef(targetType), source, pos(ctx));
        }
        // A DECIMAL literal is marked as well: CAST(12345678901.9 AS INT) wraps in Spark like a DECIMAL column (N-S4).
        // So is a DATE or TIMESTAMP literal: the integer of a timestamp is its epoch seconds and the one of a date
        // is NULL, like for a column, which is decided by SparkFunctionRewriter once the type is known. An integer
        // or floating point literal is marked too (N10 17:56): Spark evaluates the cast itself, so
        // CAST(300 AS TINYINT) is 44 and CAST(3e10 AS INT) is 2147483647 in non ANSI mode
        // (out-t3-35-false.txt lines 24-25) and raises CAST_OVERFLOW in ANSI mode (out-t3-35-true.txt lines 25-26,
        // that file has a one line header); the analysis time fold computes the non ANSI value in the frontend and
        // keeps the call for the ANSI raise. A NULL or BOOLEAN literal keeps the native cast.
        boolean markedSource = !(value instanceof LiteralExpr) || value instanceof DecimalLiteral
                || value instanceof DateLiteral || value instanceof IntLiteral || value instanceof FloatLiteral;
        if (!tryCast && markedSource && isSparkStringParsedIntegral(targetType.getPrimitiveType())) {
            // A non-constant source needs the Spark parser at runtime: the source type is not known until analysis,
            // so the call is only marked here and rewritten by SparkFunctionRewriter once the types are known.
            String marker = castSourceMarker(targetType.getPrimitiveType());
            FunctionCallExpr source = new FunctionCallExpr(marker, Lists.newArrayList(value), pos(ctx));
            source.setSparkSemantics(SparkSemantics.current());
            return new CastExpr(new TypeDef(targetType), source, pos(ctx));
        }
        CastExpr cast = new CastExpr(new TypeDef(targetType), value, pos(ctx));
        cast.setTryCast(tryCast);
        if (targetType.isStringType() && !(value instanceof StringLiteral) && !(value instanceof NullLiteral)) {
            // Spark renders a BOOLEAN as true/false and a DOUBLE/FLOAT with Java's toString (N-I7, N-I8), for
            // CAST and TRY_CAST alike. The source type is known at analysis time only, so the cast is wrapped in a
            // marker that SparkFunctionRewriter turns into the Spark backend function or into an identity coalesce.
            // Batch 16 (1.4): the cast itself carries the semantics as well, so the analysis sees it before the native
            // visit rejects an ARRAY, MAP or STRUCT source (SparkFunctionRewriter.rewriteSparkCast)
            cast.setDialectContext(SparkSemantics.current());
            FunctionCallExpr marker = new FunctionCallExpr(SparkFunctionRewriter.CAST_STRING_SOURCE_MARKER,
                    Lists.newArrayList(cast), pos(ctx));
            marker.setSparkSemantics(SparkSemantics.current());
            return marker;
        }
        return cast;
    }

    /**
     * Spark casts a constant string to an integer by trimming the string and truncating a fractional part towards
     * zero; scientific notation is rejected. The result is the value itself (a constant, so it can be folded here).
     * In ANSI mode, and for TRY_CAST in either mode, only the strict integer form is accepted; the lenient form
     * ({@code '1.5'}) is malformed there. An invalid or out-of-range string gives NULL: an ANSI CAST keeps the
     * backend parser for that value, see {@link #castOf}. Only the constant form is folded; a non-constant source
     * is rewritten at analysis time to one of the {@code spark_string_to_*} functions, see {@link #visitCast}.
     */
    private ParseNode foldStringCast(String value, Type targetType, boolean strictFormat, NodePosition pos) {
        String text = value.trim();
        int length = text.length();
        int index = 0;
        boolean negative = false;
        if (index < length && (text.charAt(index) == '+' || text.charAt(index) == '-')) {
            negative = text.charAt(index) == '-';
            index++;
        }
        int integerStart = index;
        while (index < length && isAsciiDigit(text.charAt(index))) {
            index++;
        }
        String integerPart = text.substring(integerStart, index);
        boolean hasFraction = false;
        if (!strictFormat && index < length && text.charAt(index) == '.') {
            // the fractional part is dropped, so the cast truncates towards zero
            hasFraction = true;
            index++;
            while (index < length && isAsciiDigit(text.charAt(index))) {
                index++;
            }
        }
        // an empty integer part is valid only for a fractional value such as '.5' (or a lone '.'), which is 0
        boolean valid = index == length && !(integerPart.isEmpty() && !hasFraction);
        if (valid && integerPart.isEmpty()) {
            integerPart = "0";
        }
        if (!valid) {
            // scientific notation or any other character is not an integer
            return new NullLiteral(pos);
        }
        BigInteger number = new BigInteger(integerPart);
        if (negative) {
            number = number.negate();
        }
        BigInteger min;
        BigInteger max;
        switch (targetType.getPrimitiveType()) {
            case TINYINT:
                min = BigInteger.valueOf(Byte.MIN_VALUE);
                max = BigInteger.valueOf(Byte.MAX_VALUE);
                break;
            case SMALLINT:
                min = BigInteger.valueOf(Short.MIN_VALUE);
                max = BigInteger.valueOf(Short.MAX_VALUE);
                break;
            case INT:
                min = BigInteger.valueOf(Integer.MIN_VALUE);
                max = BigInteger.valueOf(Integer.MAX_VALUE);
                break;
            default:
                min = BigInteger.valueOf(Long.MIN_VALUE);
                max = BigInteger.valueOf(Long.MAX_VALUE);
                break;
        }
        if (number.compareTo(min) < 0 || number.compareTo(max) > 0) {
            return new NullLiteral(pos);
        }
        // batch 18 (S2): the folded value of CAST(string AS integral) is a constant expression of the target type, not
        // an integer literal that Spark types by its value: CAST('0' AS BIGINT) + 1 is a BIGINT sum (b18_bi_zero), where
        // the bare literal 0 would make it an INT one (SparkFunctionRewriter#sparkIntegralType)
        return new IntLiteral(number.longValue(), targetType).asFoldedConstant();
    }

    /** The integer targets whose string form Spark parses with UTF8String.toInt/toLong/toByte/toShort. */
    private static boolean isSparkStringParsedIntegral(PrimitiveType type) {
        return type == PrimitiveType.TINYINT || type == PrimitiveType.SMALLINT
                || type == PrimitiveType.INT || type == PrimitiveType.BIGINT;
    }

    /** The parse time marker of an unanalyzable {@code CAST(source AS TINYINT/SMALLINT/INT/BIGINT)}. */
    private static String castSourceMarker(PrimitiveType type) {
        switch (type) {
            case TINYINT:
                return "spark_cast_tinyint_source";
            case SMALLINT:
                return "spark_cast_smallint_source";
            case INT:
                return "spark_cast_int_source";
            default:
                return "spark_cast_bigint_source";
        }
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /**
     * struct(a, b AS c, 1 + 2) is named_struct('a', a, 'c', b, 'col3', 1 + 2): Spark names the fields after the
     * alias or the column, or colN (1-based position) for other expressions.
     */
    @Override
    public ParseNode visitStruct(SparkSqlBaseParser.StructContext ctx) {
        List<Expr> args = new ArrayList<>();
        int position = 0;
        for (SparkSqlBaseParser.NamedExpressionContext named : ctx.argument) {
            position++;
            if (named.identifierList() != null) {
                throw unsupported("multiple aliases in struct()");
            }
            Expr value = expr(named.expression());
            String name;
            if (named.name != null) {
                name = SparkParserUtils.identifier(named.name);
            } else if (value instanceof SlotRef) {
                List<String> parts = ((SlotRef) value).getQualifiedName().getParts();
                name = parts.get(parts.size() - 1);
            } else if (value instanceof SubfieldExpr) {
                List<String> fields = ((SubfieldExpr) value).getFieldNames();
                name = fields.get(fields.size() - 1);
            } else {
                name = "col" + position;
            }
            args.add(new StringLiteral(name));
            args.add(value);
        }
        if (args.isEmpty()) {
            throw unsupported("struct() without fields");
        }
        FunctionCallExpr call = new FunctionCallExpr(FunctionSet.NAMED_STRUCT, args, pos(ctx));
        // the analyzer reports the duplicate field name of a Spark struct with the Spark specific message
        call.setSparkSemantics(SparkSemantics.current());
        return call;
    }

    @Override
    public ParseNode visitLambda(SparkSqlBaseParser.LambdaContext ctx) {
        List<Expr> arguments = new ArrayList<>();
        // the body is the first child, followed by the argument declarations
        arguments.add(expr(ctx.expression()));
        for (SparkSqlBaseParser.IdentifierContext identifier : ctx.identifier()) {
            arguments.add(new LambdaArgument(SparkParserUtils.identifier(identifier)));
        }
        return new LambdaFunctionExpr(arguments, pos(ctx));
    }

    @Override
    public ParseNode visitSubstring(SparkSqlBaseParser.SubstringContext ctx) {
        List<Expr> args = new ArrayList<>();
        args.add(expr(ctx.str));
        args.add(expr(ctx.pos));
        if (ctx.len != null) {
            args.add(expr(ctx.len));
        }
        return functionTranslator.translate(new FunctionCallExpr("substring", args, pos(ctx)));
    }

    @Override
    public ParseNode visitExtract(SparkSqlBaseParser.ExtractContext ctx) {
        String field = SparkParserUtils.identifier(ctx.field).toLowerCase();
        if (!EXTRACT_FIELDS.contains(field)) {
            throw unsupported("EXTRACT(" + field + " FROM ...)");
        }
        if (field.equals("second")) {
            // batch 18 (S7): Spark's EXTRACT(SECOND FROM x) is a DECIMAL(8, 6) with the fraction of the second, where
            // second(x) is the INT (b18_extract_second_frac); the analysis builds it from the source's type
            return SparkExprs.sparkFn(SparkFunctionRewriter.EXTRACT_SECOND_MARKER,
                    Lists.newArrayList(expr(ctx.source)), pos(ctx));
        }
        return functionTranslator.translate(
                new FunctionCallExpr(field, Lists.newArrayList(expr(ctx.source)), pos(ctx)));
    }

    @Override
    public ParseNode visitTrim(SparkSqlBaseParser.TrimContext ctx) {
        if (ctx.trimStr != null) {
            throw unsupported("TRIM with a trim string");
        }
        String name = "trim";
        if (ctx.trimOption != null) {
            if (ctx.trimOption.getType() == SparkSqlBaseLexer.LEADING) {
                name = "ltrim";
            } else if (ctx.trimOption.getType() == SparkSqlBaseLexer.TRAILING) {
                name = "rtrim";
            }
        }
        return functionTranslator.translate(new FunctionCallExpr(name, Lists.newArrayList(expr(ctx.srcStr)),
                pos(ctx)));
    }

    @Override
    public ParseNode visitPosition(SparkSqlBaseParser.PositionContext ctx) {
        return functionTranslator.translate(new FunctionCallExpr("instr",
                Lists.newArrayList(expr(ctx.str), expr(ctx.substr)), pos(ctx)));
    }

    // ---------------------------------------------- functions --------------------------------------------------

    /**
     * The BIGINT constant 0. It is a CAST of a literal on purpose: an integer literal in ORDER BY is a position in
     * StarRocks, while Spark orders by the value.
     */
    private static Expr groupingIdOfNoColumn() {
        return new CastExpr(new TypeDef(IntegerType.BIGINT), new IntLiteral(0));
    }

    /**
     * grouping(col...) and grouping_id(col...). Two things depend on the GROUP BY of the enclosing query
     * specification, see {@link SparkAstBuilder.AggregationScope}:
     * <ul>
     *   <li>{@code grouping_id()} without arguments is the grouping_id of all GROUP BY columns, in both Spark
     *   versions; the columns are built again from the GROUP BY clause, and with no column at all it is the
     *   constant 0.</li>
     *   <li>Under Spark 4.2 {@code GROUP BY GROUPING SETS (())} is a global aggregate whose grouping_id is the
     *   constant 0 (BIGINT); with columns, grouping and grouping_id are errors, as no GROUP BY column exists.</li>
     * </ul>
     */
    private Expr groupingCall(String name, List<Expr> args, NodePosition pos, ParserRuleContext ctx) {
        SparkAstBuilder.AggregationScope scope = root.aggregationScope();
        if (scope == null || scope.clause() == null) {
            return new GroupingFunctionCallExpr(name, args, pos);
        }
        boolean groupingId = name.equals("grouping_id");
        if (scope.isGlobalAggregate()) {
            if (groupingId && args.isEmpty()) {
                return groupingIdOfNoColumn();
            }
            if (!args.isEmpty()) {
                String columns = args.stream().map(ExprToSql::toSql).collect(Collectors.joining(", "));
                throw new SemanticException(groupingId
                        ? "[GROUPING_ID_COLUMN_MISMATCH] Columns of grouping_id (" + columns
                        + ") does not match grouping columns (). SQLSTATE: 42803"
                        : "[GROUPING_COLUMN_MISMATCH] Column of grouping (" + columns
                        + ") can't be found in grouping columns . SQLSTATE: 42803", pos);
            }
        }
        if (groupingId && args.isEmpty() && SparkGroupingClauses.hasGroupingAnalytics(scope.clause())) {
            List<SparkSqlBaseParser.ExpressionContext> columns = SparkGroupingClauses.groupingColumns(scope.clause());
            if (columns.isEmpty()) {
                if (inHavingOrOrderBy(ctx) && !SparkGroupingClauses.isSingleEmptyGroupingSet(scope.clause())) {
                    // batch 31 P31-11 (R1 cluster J): GROUPING SETS ((), ()) has no grouping column, and Spark
                    // resolves grouping_id() of HAVING and ORDER BY only against one (ResolveGroupingAnalytics, 3.5.2
                    // and 4.2.0); in the select list it is 0. A single GROUPING SETS (()) is 0 there too (measured
                    // on 3.5.2 and 4.2.0: HAVING grouping_id() = 0 ORDER BY grouping_id() returns the row)
                    throw new SemanticException("[UNSUPPORTED_GROUPING_EXPRESSION] grouping()/grouping_id() can only "
                            + "be used with GroupingSets/Cube/Rollup." + (SparkSemantics.current().isV42()
                            ? " SQLSTATE: 42K0E" : ""), pos);
                }
                // GROUPING SETS ((), ...): no column, so the grouping_id of no columns
                return groupingIdOfNoColumn();
            }
            args = exprs(columns);
        }
        return new GroupingFunctionCallExpr(name, args, pos);
    }

    /** Whether the call is in the HAVING clause or the ORDER BY of its query specification. */
    private static boolean inHavingOrOrderBy(ParserRuleContext ctx) {
        for (ParserRuleContext node = ctx; node != null; node = node.getParent()) {
            if (node instanceof SparkSqlBaseParser.HavingClauseContext
                    || node instanceof SparkSqlBaseParser.SortItemContext) {
                return true;
            }
            if (node instanceof SparkSqlBaseParser.QuerySpecificationContext
                    || node instanceof SparkSqlBaseParser.NamedExpressionContext) {
                return false;
            }
        }
        return false;
    }

    /**
     * Batch 28 (B8, audit-b28.md section 2.9): {@code any_value(x [IGNORE NULLS])} without OVER, which the grammar
     * parses as its own alternative (#any_value) before the function call, so it was SparkUnsupportedException (the
     * class javadoc listed it as not covered). Spark's AnyValue is First(x, ignoreNulls): the call goes through the
     * function adapter like any_value(x) written with OVER or a second argument (functionCall), so the aggregate is the
     * native any_value and IGNORE NULLS stays rejected for the aggregate (SparkFunctionRewriter#rewriteAnyValue).
     */
    @Override
    public ParseNode visitAny_value(SparkSqlBaseParser.Any_valueContext ctx) {
        FunctionCallExpr call = new FunctionCallExpr("any_value",
                new FunctionParams(false, Lists.newArrayList(expr(ctx.expression()))), pos(ctx));
        if (ctx.IGNORE() != null) {
            call.setIgnoreNulls(true);
        }
        return functionTranslator.translate(call);
    }

    @Override
    public ParseNode visitFunctionCall(SparkSqlBaseParser.FunctionCallContext ctx) {
        String name = functionName(ctx.functionName());
        NodePosition pos = pos(ctx);
        boolean distinct = ctx.setQuantifier() != null && ctx.setQuantifier().DISTINCT() != null;

        List<Expr> args = new ArrayList<>();
        List<SparkStarCall.Star> stars = new ArrayList<>();
        for (SparkSqlBaseParser.FunctionArgumentContext arg : ctx.argument) {
            if (arg.namedArgumentExpression() != null) {
                SparkSqlBaseParser.NamedArgumentExpressionContext named = arg.namedArgumentExpression();
                args.add(new NamedArgument(SparkParserUtils.identifier(named.key), expr(named.value)));
                continue;
            }
            ParseTree inner = SparkParserUtils.unwrapSingleChild(arg.expression());
            if (inner instanceof SparkSqlBaseParser.StarContext) {
                SparkSqlBaseParser.StarContext starCtx = (SparkSqlBaseParser.StarContext) inner;
                TableName table = starCtx.qualifiedName() == null ? null : SparkRelationBuilder.toTableName(
                        starCtx.qualifiedName().identifier().stream().map(SparkParserUtils::identifier)
                                .collect(Collectors.toList()), pos(starCtx));
                stars.add(new SparkStarCall.Star(args.size() + stars.size(), table));
            } else {
                args.add(expr(arg.expression()));
            }
        }
        // count(*) counts the rows; any other star stands for its columns
        boolean star = !stars.isEmpty() && name.equals(FunctionSet.COUNT) && !distinct && ctx.argument.size() == 1
                && stars.get(0).table() == null;
        if (!stars.isEmpty() && !star) {
            return starCall(ctx, name, distinct, args, stars);
        }

        if (ctx.windowSpec() == null && ctx.where == null && !distinct && !star) {
            Expr built = castOrConstructor(ctx, name, args);
            if (built != null) {
                return built;
            }
        }

        if (ctx.windowSpec() == null && (name.equals("grouping") || name.equals("grouping_id"))) {
            return groupingCall(name, args, pos, ctx);
        }

        if (name.equals(FunctionSet.COUNT) && !star && args.isEmpty()) {
            // batch 28 (B6): Spark's count() is WRONG_NUM_ARGS (spark.sql.legacy.allowParameterlessCount is false);
            // StarRocks read it as count(*)
            throw new SemanticException(COUNT_WITHOUT_ARGUMENTS, pos);
        }
        if (!ctx.withinGroup.isEmpty() || LISTAGG_NAMES.contains(name)) {
            Expr listagg = listaggCall(ctx, name, args, distinct || star, pos);
            if (listagg != null) {
                return listagg;
            }
        }
        FunctionCallExpr call;
        if (ctx.where != null) {
            if (distinct) {
                throw unsupported("DISTINCT aggregate with FILTER");
            }
            Expr condition = expr(ctx.where);
            // batch 31 P31-22: an aggregate with FILTER over a window. Spark 3.5.2 rejects it; Spark 4.2.0 runs it,
            // and the CASE forms below are exact for the aggregates that ignore a NULL value (sum(v) FILTER (WHERE
            // v > 1) OVER (ORDER BY v): NULL, 2, 5). Others keep the combinator, which takes no OVER clause.
            boolean caseInWindow = windowFilterAsCase(ctx, name);
            if (!star && (ctx.windowSpec() == null || caseInWindow) && FILTER_AS_CASE_AGGREGATES.contains(name)
                    && args.size() >= 1
                    && !(args.get(0) instanceof NamedArgument)
                    && (!name.equals(FunctionSet.COUNT) || args.size() == 1)) {
                // An aggregate that ignores a NULL input reads FILTER (WHERE cond) as its value argument
                // CASE WHEN cond THEN value END: the call keeps its name, so the Spark rules of the name apply
                // (sr-fork-review C-01: stddev_if was the native population stddev). The value and the condition stay
                // one expression each, evaluated once per row, and the backend evaluates the value lazily, only on the
                // rows the condition accepts, when it can raise.
                List<Expr> filtered = new ArrayList<>(args);
                // batch 31 P31-12: SparkFilterCaseExpr, whose condition the analysis requires to be a BOOLEAN
                filtered.set(0, SparkExprs.sparkSnapshot(new SparkFilterCaseExpr(condition, args.get(0), pos)));
                call = new FunctionCallExpr(name, new FunctionParams(false, filtered), pos);
            } else if (!star && (ctx.windowSpec() == null || caseInWindow) && MAX_MIN_BY.contains(name)
                    && args.size() == 2
                    && !(args.get(1) instanceof NamedArgument)) {
                // max_by/min_by skip a row whose ordering is NULL (Spark MaxMinBy, and the native max_by), so FILTER
                // (WHERE cond) becomes CASE WHEN cond THEN ordering END and the value is left as it is. The native
                // combinator max_by_if merges the condition into the value instead, so a rejected row still competed
                // with its ordering and won with a NULL value (sr-fork-review NF-1).
                List<Expr> filtered = new ArrayList<>(args);
                filtered.set(1, SparkExprs.sparkSnapshot(new SparkFilterCaseExpr(condition, args.get(1), pos)));
                call = new FunctionCallExpr(name, new FunctionParams(false, filtered), pos);
            } else if (star && caseInWindow && name.equals(FunctionSet.COUNT)) {
                // count(*) FILTER (WHERE cond) OVER (...) counts the rows of CASE WHEN cond THEN 1 END
                Expr one = SparkExprs.sparkSnapshot(new SparkFilterCaseExpr(condition, new IntLiteral(1), pos));
                call = new FunctionCallExpr(name, new FunctionParams(false, Lists.newArrayList(one)), pos);
            } else if (star) {
                if (!name.equals(FunctionSet.COUNT)) {
                    throw unsupported(ctx);
                }
                call = new FunctionCallExpr(FunctionSet.COUNT + FunctionSet.AGG_STATE_IF_SUFFIX,
                        new FunctionParams(false, Lists.newArrayList(condition), null, false, null), pos);
            } else {
                // any other aggregate keeps the combinator "<agg>_if(args..., condition)": a NULL sensitive one
                // (first/last/any_value, max_by/min_by, ...) would change its result with a CASE argument, and
                // collect_list/collect_set have their own _if rules
                args.add(condition);
                call = new FunctionCallExpr(name + FunctionSet.AGG_STATE_IF_SUFFIX, new FunctionParams(false, args),
                        pos);
            }
        } else if (star) {
            call = new FunctionCallExpr(name, FunctionParams.createStarParam(), pos);
        } else {
            call = new FunctionCallExpr(name, new FunctionParams(distinct, args), pos);
        }
        if (ctx.nullsOption != null && ctx.nullsOption.getType() == SparkSqlBaseLexer.IGNORE) {
            call.setIgnoreNulls(true);
        }

        if ((name.equals("lag") || name.equals("lead")) && ctx.where != null) {
            // Spark FunctionResolution: an offset window function takes no FILTER clause
            throw new SemanticException(String.format(FUNCTION_WITH_UNSUPPORTED_SYNTAX, name, "FILTER CLAUSE"), pos);
        }
        if (isCurrentRowOffset(name, args)) {
            // lag/lead(x, 0[, default]) is x of the current row: the default and IGNORE NULLS do not change it. It is
            // first_value(x) over a frame of the current row only, so the window keeps its partitions and ordering and
            // is analyzed like any other (an aggregate argument stays the aggregate of the group: the translation of
            // the call returned x, and an x that is a function call was turned into a window function itself,
            // sr-fork-review C N-1)
            if (ctx.windowSpec() == null) {
                throw new SemanticException(String.format(WINDOW_FUNCTION_WITHOUT_OVER, name), pos);
            }
            return currentRowValue(name, args.get(0), ctx.windowSpec(), pos);
        }
        if (ctx.windowSpec() != null && ORDERED_WINDOW_FUNCTIONS.contains(name)) {
            checkWindowOrdered(ctx, name, pos);
        }
        Expr translated = functionTranslator.translate(call);
        if (ctx.windowSpec() == null) {
            return translated;
        }
        if (!(translated instanceof FunctionCallExpr)) {
            throw unsupported("window function " + name);
        }
        return buildOver((FunctionCallExpr) translated, ctx.windowSpec(), pos);
    }

    /** A cast alias (float(x)), array(...) or map(...) without FILTER, OVER or DISTINCT; null for another function. */
    private Expr castOrConstructor(SparkSqlBaseParser.FunctionCallContext ctx, String name, List<Expr> args) {
        if (ctx.nullsOption == null && args.size() == 1 && !(args.get(0) instanceof NamedArgument)) {
            Type aliasType = castAliasType(name);
            if (aliasType != null) {
                // batch 31 P31-1: the cast aliases of Spark's FunctionRegistry are CAST in the function form
                return (Expr) castOf(ctx, aliasType, args.get(0), false);
            }
        }
        if (name.equals("array")) {
            return new ArrayExpr(null, args, pos(ctx));
        }
        if (name.equals("map")) {
            if (args.size() % 2 != 0) {
                throw new ParsingException("map expects an even number of arguments (key/value pairs), got "
                        + args.size(), pos(ctx));
            }
            return new MapExpr(AnyMapType.ANY_MAP, args, pos(ctx));
        }
        return null;
    }

    /**
     * Batch 33 (audit-b33-fix1.md, P31-103): a call with a star among its arguments, other than {@code count(*)}. The
     * analysis builds the call once the columns are known ({@link SparkStarCall}). The forms whose clauses this
     * builder reads together with the arguments are not covered.
     */
    private Expr starCall(SparkSqlBaseParser.FunctionCallContext ctx, String name, boolean distinct, List<Expr> args,
                          List<SparkStarCall.Star> stars) {
        if (ctx.windowSpec() != null || ctx.where != null || ctx.nullsOption != null || !ctx.withinGroup.isEmpty()
                || LISTAGG_NAMES.contains(name) || name.equals("grouping") || name.equals("grouping_id")
                || args.stream().anyMatch(arg -> arg instanceof NamedArgument)) {
            throw unsupported(ctx);
        }
        return new SparkStarCall(name, distinct, args, stars, columns -> {
            Expr built = distinct ? null : castOrConstructor(ctx, name, columns);
            if (built != null) {
                return built;
            }
            if (name.equals(FunctionSet.COUNT) && columns.isEmpty()) {
                throw new SemanticException(COUNT_WITHOUT_ARGUMENTS, pos(ctx));
            }
            return functionTranslator.translate(
                    new FunctionCallExpr(name, new FunctionParams(distinct, columns), pos(ctx)));
        }, pos(ctx));
    }

    /**
     * Batch 14 (batch14-p1-functions.md 2.1): {@code percentile_cont(p) WITHIN GROUP (ORDER BY x [ASC|DESC] [NULLS
     * FIRST|LAST]) [FILTER (WHERE cond)]}. Only the value, the percentage and the direction are kept here; the types
     * are checked and the native {@code percentile_cont(CAST(x AS DOUBLE), p')} is built at analysis time, where the
     * type of x and whether p is a constant are known ({@link SparkP1Functions#percentileContWithinGroup}). NULLS
     * FIRST/LAST does not change Spark's result ({@code p1_pc_nulls_last}), and FILTER becomes CASE WHEN cond THEN x
     * END like the other aggregates that ignore a NULL value. The window form ({@code OVER}) and
     * {@code percentile_disc} are rejected with a SemanticException, which is not handed to the StarRocks parser.
     */
    @Override
    public ParseNode visitPercentile(SparkSqlBaseParser.PercentileContext ctx) {
        NodePosition pos = pos(ctx);
        boolean disc = ctx.name.getType() == SparkSqlBaseLexer.PERCENTILE_DISC;
        if (disc) {
            throw new SemanticException(SparkP1Functions.percentileDiscMessage(), pos);
        }
        if (ctx.windowSpec() != null) {
            throw new SemanticException(SparkP1Functions.withinGroupOverMessage(), pos);
        }
        Expr percentage = expr(ctx.percentage);
        SparkSqlBaseParser.SortItemContext item = ctx.sortItem();
        Expr value = expr(item.expression());
        boolean descending = item.ordering != null && item.ordering.getType() == SparkSqlBaseLexer.DESC;
        if (ctx.where != null) {
            Expr condition = expr(ctx.where);
            value = SparkExprs.sparkSnapshot(new CaseExpr(null,
                    Lists.newArrayList(new CaseWhenClause(condition, value)), null, pos));
        }
        // batch 15: the Spark text of the two arguments for the analysis time errors ("percentile_cont(g, 1.5)")
        return SparkP1Functions.percentileContWithinGroup(value, percentage, descending,
                SparkOutputNaming.renderExpression(item.expression()),
                SparkOutputNaming.renderExpression(ctx.percentage), pos);
    }

    private static final Set<String> LISTAGG_NAMES = Set.of("listagg", "string_agg");

    /**
     * fix9 P31-73 (R4 P2 listagg:2..38, mode:13..27): Spark 4.2's {@code listagg(expr [, delimiter]) [WITHIN GROUP
     * (ORDER BY ...)]} and its alias string_agg (measured on 4.2.0): the values cast to STRING (true,false;
     * 1.0E10 for a DOUBLE) joined by the constant delimiter ('' by default and for NULL), NULL values skipped, NULL for
     * no value; DISTINCT needs the ordering to be the argument (INVALID_WITHIN_GROUP_EXPRESSION.
     * MISMATCH_WITH_DISTINCT_INPUT); a delimiter that is not constant is NON_FOLDABLE_INPUT. It is the StarRocks
     * {@code group_concat(expr ORDER BY ... SEPARATOR delimiter)}, which has the same NULL rules (measured on the
     * cluster). Spark 3.5.2 has no listagg and no WITHIN GROUP for a function (PARSE_SYNTAX_ERROR). Not available: the
     * OVER form (group_concat is no window function), FILTER, and mode() WITHIN GROUP (StarRocks has no mode).
     *
     * @return the group_concat, or null for a call that is not listagg and has no WITHIN GROUP
     */
    private Expr listaggCall(SparkSqlBaseParser.FunctionCallContext ctx, String name, List<Expr> args, boolean distinct,
                             NodePosition pos) {
        boolean v42 = SparkSemantics.current().isV42();
        if (!v42) {
            if (ctx.withinGroup.isEmpty()) {
                return null;
            }
            throw new ParsingException("[PARSE_SYNTAX_ERROR] Syntax error at or near '('.", pos);
        }
        if (!LISTAGG_NAMES.contains(name)) {
            if (name.equals("mode")) {
                throw unsupported("mode() WITHIN GROUP");
            }
            throw new SemanticException("[INVALID_SQL_SYNTAX.FUNCTION_WITH_UNSUPPORTED_SYNTAX] Invalid SQL syntax: The "
                    + "function `" + name + "` does not support WITHIN GROUP (ORDER BY ...). SQLSTATE: 42000", pos);
        }
        if (ctx.windowSpec() != null) {
            throw unsupported(name + " with OVER");
        }
        if (ctx.where != null) {
            throw unsupported(name + " with FILTER");
        }
        if (args.isEmpty() || args.size() > 2 || args.stream().anyMatch(arg -> arg instanceof NamedArgument)) {
            throw new SemanticException("[WRONG_NUM_ARGS.WITHOUT_SUGGESTION] The `" + name + "` requires [1, 2] "
                    + "parameters but the actual number is " + args.size() + ". Please, refer to "
                    + "'https://spark.apache.org/docs/latest/sql-ref-functions.html' for a fix. SQLSTATE: 42605", pos);
        }
        Expr delimiter = args.size() == 2 ? args.get(1) : new StringLiteral("");
        if (delimiter instanceof NullLiteral) {
            delimiter = new StringLiteral("");
        } else if (!(delimiter instanceof LiteralExpr)) {
            throw new SemanticException("[DATATYPE_MISMATCH.NON_FOLDABLE_INPUT] Cannot resolve \"" + name + "("
                    + SparkErrorText.sql(args.get(0)) + ", " + SparkErrorText.sql(delimiter) + ")\" due to data type "
                    + "mismatch: the input `delimiter` should be a foldable \"STRING\" expression; however, got \""
                    + SparkErrorText.sql(delimiter) + "\". SQLSTATE: 42K09", pos);
        }
        List<OrderByElement> orderBy = new ArrayList<>();
        for (SparkSqlBaseParser.SortItemContext item : ctx.withinGroup) {
            orderBy.add(root.visit(item, OrderByElement.class));
        }
        if (distinct && !orderBy.isEmpty()) {
            String argument = SparkParserUtils.originalText(ctx.argument.get(0));
            List<String> keys = new ArrayList<>();
            for (SparkSqlBaseParser.SortItemContext item : ctx.withinGroup) {
                keys.add(SparkParserUtils.originalText(item.expression()));
            }
            boolean picked = keys.size() == 1
                    && (keys.get(0).equalsIgnoreCase(argument) || isStringCastOf(argument, keys.get(0)));
            if (!picked) {
                throw new SemanticException("[INVALID_WITHIN_GROUP_EXPRESSION.MISMATCH_WITH_DISTINCT_INPUT] Invalid "
                        + "function `" + name + "` with WITHIN GROUP. The function is invoked with DISTINCT and WITHIN "
                        + "GROUP but expressions \"" + argument + "\" and \"" + String.join("\", \"", keys)
                        + "\" do not match. The WITHIN GROUP ordering expression must be picked from the function "
                        + "inputs. SQLSTATE: 42K0K", pos);
            }
        }
        // the Spark text of the call in an input type error: the delimiter as its value, NULL when there is none
        String call = name + "(" + SparkErrorText.sql(args.get(0)) + ", " + (args.size() == 2
                && args.get(1) instanceof StringLiteral literal ? literal.getValue() : "NULL") + ")";
        Expr distinctOrderKey = distinct && orderBy.size() == 1 ? orderBy.get(0).getExpr().clone() : null;
        // a constant ordering key orders nothing (ORDER BY 1 is not a position here)
        orderBy.removeIf(item -> item.getExpr() instanceof LiteralExpr);
        Expr input = SparkFunctionRewriter.listaggInput(args.get(0), call, distinctOrderKey);
        Expr value = (Expr) castOf(ctx, TypeFactory.createVarcharType(StringType.DEFAULT_STRING_LENGTH), input,
                false);
        List<Expr> exprs = Lists.newArrayList(value, delimiter);
        orderBy.forEach(item -> exprs.add(item.getExpr()));
        return new FunctionCallExpr(FunctionSet.GROUP_CONCAT, new FunctionParams(distinct, exprs, orderBy), pos);
    }

    // CAST(<key> AS STRING) or CAST(<key> AS BINARY), as written; see #isStringCastOf
    private static final Pattern STRING_CAST =
            Pattern.compile("(?is)\\s*cast\\s*\\((.*)\\s+as\\s+(string|binary)\\s*\\)\\s*");

    /**
     * Batch 31 fix11 P31-84 (N41, R4 s42a listagg:31): {@code listagg(DISTINCT CAST(col AS STRING)) WITHIN GROUP
     * (ORDER BY col)} is allowed in Spark 4.2.0 (spark.sql.listagg.allowDistinctCastWithOrder.enabled, true by
     * default): the argument is the cast to STRING or BINARY of the order key, so each distinct value has one order
     * value (ListAgg#checkOrderValueDeterminism; {@code 1,2,10,20} for 10, 1, 2, 20, 2). The StarRocks group_concat
     * deduplicates the value and sorts by the key (measured on the cluster). A FLOAT or DOUBLE key is the unsafe cast
     * error at analysis (SparkFunctionRewriter#listaggValue). A cast to another type, CAST(col AS INT), stays
     * MISMATCH_WITH_DISTINCT_INPUT.
     */
    private static boolean isStringCastOf(String argument, String key) {
        Matcher cast = STRING_CAST.matcher(argument);
        return cast.matches() && cast.group(1).trim().equalsIgnoreCase(key.trim());
    }

    /**
     * The window functions of Spark (WindowFunction: the rank-like functions, ntile, lead, lag and nth_value) need an
     * ordered window; ResolveWindowOrder raises without ORDER BY (3.5.2 _LEGACY_ERROR_TEMP_1037, 4.2.0
     * WINDOW_FUNCTION_FRAME_NOT_ORDERED). StarRocks runs them on an unordered window (batch 27 Z12). The function in
     * the message is Spark's text for a call without a column; a column is printed as written (Spark prints its
     * expression id or the qualified name). A window CLUSTER BY is rejected by buildOver.
     */
    private void checkWindowOrdered(SparkSqlBaseParser.FunctionCallContext ctx, String name, NodePosition pos) {
        SparkSqlBaseParser.WindowDefContext def = resolveWindow(ctx.windowSpec(), new HashSet<>());
        if (!def.sortItem().isEmpty() || def.CLUSTER() != null) {
            return;
        }
        boolean v42 = SparkSemantics.current().isV42();
        List<String> args = new ArrayList<>();
        for (SparkSqlBaseParser.FunctionArgumentContext arg : ctx.argument) {
            String rendered = arg.expression() == null ? null : SparkOutputNaming.renderExpression(arg.expression());
            args.add(rendered != null ? rendered : SparkParserUtils.originalText(arg));
        }
        if (name.equals("lead") || name.equals("lag")) {
            if (args.size() < 2) {
                args.add("1");
            }
            if (args.size() < 3) {
                args.add(v42 ? "NULL" : "null");
            }
            if (name.equals("lag") && !v42) {
                // Spark 3.5 keeps the offset of lag negated
                args.set(1, args.get(1).matches("\\d+") ? "-" + args.get(1) : "(- " + args.get(1) + ")");
            }
        } else if (name.equals("nth_value") && !v42) {
            args.add(String.valueOf(ctx.nullsOption != null && ctx.nullsOption.getType() == SparkSqlBaseLexer.IGNORE));
        }
        String call = (v42 && UPPER_CASE_WINDOW_FUNCTIONS.contains(name) ? name.toUpperCase(Locale.ROOT) : name)
                + "(" + String.join(", ", args) + ")";
        throw new SemanticException(v42
                ? "[WINDOW_FUNCTION_FRAME_NOT_ORDERED] Window function " + name + " requires the window to be ordered. "
                + "You need to add an ORDER BY clause. For example: SELECT " + call + " OVER (PARTITION BY "
                + "window_partition ORDER BY window_ordering) FROM table."
                : "Window function " + call + " requires window to be ordered, please add ORDER BY clause. For "
                + "example SELECT " + call + "(value_expr) OVER (PARTITION BY window_partition ORDER BY "
                + "window_ordering) from table.", pos);
    }

    /** lag/lead(x, 0) OVER (spec): Spark WindowResolution requires an ordered window and no frame of its own. */
    private AnalyticExpr currentRowValue(String name, Expr value, SparkSqlBaseParser.WindowSpecContext spec,
                                         NodePosition pos) {
        SparkSqlBaseParser.WindowDefContext def = resolveWindow(spec, new HashSet<>());
        if (def.windowFrame() != null) {
            throw new SemanticException(String.format(CANNOT_SPECIFY_WINDOW_FRAME, name), pos);
        }
        if (def.sortItem().isEmpty()) {
            throw new SemanticException(String.format(WINDOW_FUNCTION_AND_FRAME_MISMATCH, name), pos);
        }
        if (def.CLUSTER() != null) {
            throw unsupported("window CLUSTER BY");
        }
        FunctionCallExpr firstValue = new FunctionCallExpr(FunctionSet.FIRST_VALUE,
                new FunctionParams(false, Lists.newArrayList(value)), pos);
        firstValue.setIsAnalyticFnCall(true);
        List<OrderByElement> orderBy = new ArrayList<>();
        for (SparkSqlBaseParser.SortItemContext item : def.sortItem()) {
            orderBy.add(root.visit(item, OrderByElement.class));
        }
        AnalyticWindow currentRow = new AnalyticWindow(AnalyticWindow.Type.ROWS,
                new AnalyticWindowBoundary(AnalyticWindowBoundary.BoundaryType.CURRENT_ROW, null),
                new AnalyticWindowBoundary(AnalyticWindowBoundary.BoundaryType.CURRENT_ROW, null), pos);
        return new AnalyticExpr(firstValue, exprs(def.partition), orderBy, currentRow, List.of(), pos);
    }

    private static boolean isCurrentRowOffset(String name, List<Expr> args) {
        if (!name.equals("lag") && !name.equals("lead")) {
            return false;
        }
        if (args.size() < 2 || args.size() > 3 || args.get(1) instanceof NamedArgument) {
            return false;
        }
        Long offset = SparkExprs.constInt(args.get(1));
        return offset != null && offset == 0;
    }

    private static String functionName(SparkSqlBaseParser.FunctionNameContext ctx) {
        if (ctx.qualifiedName() == null) {
            if (ctx.IDENTIFIER_KW() != null && ctx.expression() != null) {
                throw unsupported("IDENTIFIER(...) function name");
            }
            // IDENTIFIER, FILTER, LEFT and RIGHT used as function names
            return ctx.getText().toLowerCase();
        }
        List<String> parts = new ArrayList<>();
        for (SparkSqlBaseParser.IdentifierContext part : ctx.qualifiedName().identifier()) {
            parts.add(SparkParserUtils.identifier(part));
        }
        return String.join(".", parts).toLowerCase();
    }

    private AnalyticExpr buildOver(FunctionCallExpr call, SparkSqlBaseParser.WindowSpecContext spec, NodePosition pos) {
        SparkSqlBaseParser.WindowDefContext def = resolveWindow(spec, new HashSet<>());
        if (def.CLUSTER() != null) {
            throw unsupported("window CLUSTER BY");
        }
        call.setIsAnalyticFnCall(true);
        List<Expr> partitions = exprs(def.partition);
        List<OrderByElement> orderBy = new ArrayList<>();
        for (SparkSqlBaseParser.SortItemContext item : def.sortItem()) {
            orderBy.add(root.visit(item, OrderByElement.class));
        }
        AnalyticWindow frame = def.windowFrame() == null ? null : buildFrame(def.windowFrame());
        // batch 31 P31-45 (R2 P2-01): Spark accepts a constant partition or order key (PARTITION BY 1 ORDER BY
        // CAST(1 AS INT)), where StarRocks rejects it. A constant partition key does not split the rows, so it is
        // dropped. Constant order keys make every row a peer: with the default frame or a RANGE frame that holds the
        // current row the frame of an aggregate is then the whole partition, which is the window without the order
        // and the frame; other functions and frames keep them (and the StarRocks error).
        partitions.removeIf(SparkExprBuilder::isConstantWindowKey);
        if (!orderBy.isEmpty() && orderBy.stream().allMatch(item -> isConstantWindowKey(item.getExpr()))
                && holdsEveryPeer(frame)
                && !ORDER_DEPENDENT_WINDOW_FUNCTIONS.contains(call.getFunctionName().toLowerCase(Locale.ROOT))
                && constantRangeFrameChecked(orderBy, frame, pos)) {
            orderBy.clear();
            frame = null;
        }
        if (!orderBy.isEmpty() && endsAtPeer(call, frame)) {
            // batch 31 P31-82: the value of a peer row, see #endsAtPeer
            orderBy.stream().filter(item -> !isConstantWindowKey(item.getExpr()))
                    .forEach(item -> partitions.add(item.getExpr().clone()));
            frame = new AnalyticWindow(AnalyticWindow.Type.ROWS,
                    new AnalyticWindowBoundary(AnalyticWindowBoundary.BoundaryType.UNBOUNDED_PRECEDING, null),
                    new AnalyticWindowBoundary(AnalyticWindowBoundary.BoundaryType.UNBOUNDED_FOLLOWING, null), pos);
        }
        return new AnalyticExpr(call, partitions, orderBy, frame, List.of(), pos);
    }

    /**
     * Batch 31 P31-82 (R5 postgreSQL/window_part1 17): StarRocks evaluates first_value/last_value over a RANGE frame
     * as the ROWS frame with the same bounds (WindowTransformer), so {@code last(x) OVER (ORDER BY k)}, whose default
     * frame is RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW, was x of the current row instead of x of the last
     * peer, and peers got different values. When the end of the frame is the current row of a RANGE frame, last is
     * the value of the last peer; when its start is, first is the value of the first peer. The peers of a row are the
     * rows of the partition with the same order keys: the window partitioned by the order keys as well, over the whole
     * partition, has the same value. Not with IGNORE NULLS, where the value may come from before the peers.
     */
    private static boolean endsAtPeer(FunctionCallExpr call, AnalyticWindow frame) {
        String name = call.getFunctionName().toLowerCase(Locale.ROOT);
        boolean last = name.equals("last") || name.equals("last_value");
        boolean first = name.equals("first") || name.equals("first_value");
        if ((!last && !first) || call.getChildren().size() != 1 || call.getIgnoreNulls()) {
            return false;
        }
        if (frame == null) {
            return last;
        }
        if (frame.getType() != AnalyticWindow.Type.RANGE) {
            return false;
        }
        AnalyticWindowBoundary bound = last ? frame.getRightBoundary() : frame.getLeftBoundary();
        return bound == null ? last : bound.getBoundaryType() == AnalyticWindowBoundary.BoundaryType.CURRENT_ROW;
    }

    /**
     * Batch 31 P31-53 (R2 windowFrameCoercion 20..23): Spark checks a RANGE frame with value bounds against the order
     * key before the frame is evaluated, so dropping a constant order key must not skip the check (measured on 3.5.2
     * and 4.2.0, the classes do not depend on the version but on ANSI): a STRING or BOOLEAN key with a number offset
     * is SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE, a BINARY key too without ANSI and an integer offset, otherwise
     * RANGE_FRAME_INVALID_TYPE (fix7c, R2 s42a windowFrameCoercion:21); a TIMESTAMP key with a number offset and a
     * DATE key with a non integral offset are RANGE_FRAME_INVALID_TYPE, and several order keys
     * are RANGE_FRAME_MULTI_ORDER. A number key, a DATE key with an integer offset and a frame without value bounds
     * pass.
     *
     * @return true when the order keys can be dropped; false when the type of a key or an offset is not known here
     */
    private static boolean constantRangeFrameChecked(List<OrderByElement> orderBy, AnalyticWindow frame,
                                                     NodePosition pos) {
        if (frame == null) {
            return true;
        }
        AnalyticWindowBoundary lower = frame.getLeftBoundary();
        AnalyticWindowBoundary upper = frame.getRightBoundary();
        boolean lowerValue = lower.getBoundaryType().isOffset();
        boolean upperValue = upper != null && upper.getBoundaryType().isOffset();
        if (!lowerValue && !upperValue) {
            return true;
        }
        boolean v42 = SparkSemantics.current().isV42();
        boolean ansi = SparkSemantics.current().ansi();
        String suffix = v42 ? " SQLSTATE: 42K09" : "";
        if (orderBy.size() > 1) {
            throw new SemanticException("[DATATYPE_MISMATCH.RANGE_FRAME_MULTI_ORDER] Cannot resolve the window "
                    + "specification due to data type mismatch: A range window frame with value boundaries cannot be "
                    + "used in a window specification with multiple order by expressions." + suffix, pos);
        }
        Type key = constantKeyType(orderBy.get(0).getExpr());
        if (key == null) {
            return false;
        }
        String frameSql = "RANGE BETWEEN " + boundSql(lower) + " AND "
                + (upper == null ? "CURRENT ROW" : boundSql(upper));
        for (AnalyticWindowBoundary bound : new AnalyticWindowBoundary[] {lower, upper}) {
            if (bound == null || !bound.getBoundaryType().isOffset()) {
                continue;
            }
            Type offset = bound.getExpr() == null ? null : bound.getExpr().getType();
            if (offset == null || !offset.isNumericType()) {
                // an INTERVAL or an unknown offset: not checked here, the key stays
                return false;
            }
            // WindowFrameCoercion casts the offset to the key type when Cast.canCast allows it (ANSI: the ANSI
            // rules), and the cast offset is then not NUMERIC; an offset that cannot be cast keeps its type and does
            // not fit the key (measured, 3.5.2 = 4.2.0): an integer casts to BINARY without ANSI only
            String keyName = SparkExpressionAnalysis.sparkTypeName(key);
            boolean castToKey = key.isStringType() || key.isBoolean()
                    || (key.isBinaryType() && !ansi && offset.isIntegerType());
            if (castToKey) {
                throw new SemanticException("[DATATYPE_MISMATCH.SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE] Cannot resolve "
                        + "\"" + frameSql + "\" due to data type mismatch: The data type of the "
                        + (bound == lower ? "lower" : "upper") + " bound \"" + keyName
                        + "\" does not match the expected data type (\"NUMERIC\" or \"INTERVAL DAY TO SECOND\" or "
                        + "\"INTERVAL YEAR TO MONTH\" or \"INTERVAL\")." + suffix, pos);
            }
            boolean invalid = key.isBinaryType() || key.isDatetime() || (key.isDate() && !offset.isIntegerType());
            if (invalid) {
                throw new SemanticException("[DATATYPE_MISMATCH.RANGE_FRAME_INVALID_TYPE] Cannot resolve the window "
                        + "specification due to data type mismatch: The data type \""
                        + keyName + "\" used in the order specification does not " + (v42 ? "support" : "match")
                        + " the data type \"" + SparkExpressionAnalysis.sparkTypeName(offset)
                        + "\" which is used in the range frame." + suffix, pos);
            }
            if (!key.isNumericType() && !key.isDate()) {
                return false;
            }
        }
        return true;
    }

    /** The type of a constant order key ({@link #isConstantWindowKey}) as written, or null when it is not known. */
    private static Type constantKeyType(Expr key) {
        if (key instanceof CastExpr cast && cast.getTargetTypeDef() != null) {
            return cast.getTargetTypeDef().getType();
        }
        if (key instanceof LiteralExpr) {
            return key.getType();
        }
        if (key instanceof FunctionCallExpr marker && marker.getChildren().size() == 1) {
            // the parse time cast markers (CAST(1 AS STRING) is the string source marker around the cast)
            return constantKeyType(marker.getChild(0));
        }
        return null;
    }

    /** The default frame, or a RANGE frame from a bound before or at the current row to one at or after it. */
    private static boolean holdsEveryPeer(AnalyticWindow frame) {
        if (frame == null) {
            return true;
        }
        AnalyticWindowBoundary right = frame.getRightBoundary();
        return frame.getType() == AnalyticWindow.Type.RANGE && !frame.getLeftBoundary().getBoundaryType().isFollowing()
                && (right == null || !right.getBoundaryType().isPreceding());
    }

    // window functions whose value depends on the order of the rows (not only on the frame), see #buildOver
    private static final Set<String> ORDER_DEPENDENT_WINDOW_FUNCTIONS = Set.of("row_number", "rank", "dense_rank",
            "percent_rank", "cume_dist", "ntile", "lag", "lead", "nth_value", "first_value", "last_value", "first",
            "last");

    /**
     * A literal, or casts of a literal (with the parse time cast markers): a key that is the same for every row. A
     * column, a subquery or any other function keeps the key.
     */
    private static boolean isConstantWindowKey(Expr key) {
        if (key instanceof LiteralExpr) {
            return true;
        }
        if (key instanceof CastExpr) {
            return isConstantWindowKey(key.getChild(0));
        }
        if (key instanceof FunctionCallExpr marker && marker.getChildren().size() == 1
                && marker.getFunctionName() != null && marker.getFunctionName().startsWith("spark_cast_")) {
            return isConstantWindowKey(key.getChild(0));
        }
        return false;
    }

    /**
     * Batch 31 P31-46 (R2 P2-04): {@code timestampdiff(unit, start, end)}, {@code datediff(unit, start, end)} and
     * {@code date_diff(unit, start, end)}; see {@link SparkExprs#timestampDiff}. A quoted unit is Spark's parse error.
     */
    @Override
    public ParseNode visitTimestampdiff(SparkSqlBaseParser.TimestampdiffContext ctx) {
        String function = ctx.name.getText().toLowerCase(Locale.ROOT);
        if (ctx.invalidUnit != null) {
            throw new ParsingException(invalidDatetimeUnit(function, ctx.invalidUnit.getText()), pos(ctx));
        }
        Expr start = expr(ctx.startTimestamp);
        Expr end = expr(ctx.endTimestamp);
        Expr difference = SparkExprs.timestampDiff(ctx.unit.getText(), start, end);
        if (difference == null) {
            throw unsupported("timestampdiff with the unit " + ctx.unit.getText());
        }
        return difference;
    }

    /** Spark's error of a quoted unit of timestampdiff/timediff (INVALID_PARAMETER_VALUE.DATETIME_UNIT). */
    public static String invalidDatetimeUnit(String function, String unit) {
        return "[INVALID_PARAMETER_VALUE.DATETIME_UNIT] The value of parameter(s) `unit` in `" + function
                + "` is invalid: expects one of the units without quotes YEAR, QUARTER, MONTH, WEEK, DAY, DAYOFYEAR, "
                + "HOUR, MINUTE, SECOND, MILLISECOND, MICROSECOND, but got the string literal " + unit + ".";
    }

    /**
     * The definition of a window specification: itself, or for a reference the definition in the WINDOW clause
     * of the innermost enclosing query that declares that name. StarRocks has no named windows, so the definition
     * is inlined (and built again) for every use.
     */
    private SparkSqlBaseParser.WindowDefContext resolveWindow(SparkSqlBaseParser.WindowSpecContext spec,
                                                              Set<String> visiting) {
        if (spec instanceof SparkSqlBaseParser.WindowDefContext) {
            return (SparkSqlBaseParser.WindowDefContext) spec;
        }
        SparkSqlBaseParser.WindowRefContext ref = (SparkSqlBaseParser.WindowRefContext) spec;
        String name = SparkParserUtils.identifier(ref.name);
        if (!visiting.add(name.toLowerCase(Locale.ROOT))) {
            throw new ParsingException("Window " + name + " is defined in terms of itself", pos(ref));
        }
        for (ParserRuleContext scope = ref.getParent(); scope != null; scope = scope.getParent()) {
            SparkSqlBaseParser.WindowClauseContext clause = null;
            if (scope instanceof SparkSqlBaseParser.RegularQuerySpecificationContext) {
                clause = ((SparkSqlBaseParser.RegularQuerySpecificationContext) scope).windowClause();
            } else if (scope instanceof SparkSqlBaseParser.FromStatementBodyContext) {
                clause = ((SparkSqlBaseParser.FromStatementBodyContext) scope).windowClause();
            } else if (scope instanceof SparkSqlBaseParser.QueryContext) {
                clause = ((SparkSqlBaseParser.QueryContext) scope).queryOrganization().windowClause();
            }
            if (clause == null) {
                continue;
            }
            for (SparkSqlBaseParser.NamedWindowContext named : clause.namedWindow()) {
                if (SparkParserUtils.identifier(named.name).equalsIgnoreCase(name)) {
                    return resolveWindow(named.windowSpec(), visiting);
                }
            }
        }
        throw new ParsingException("Window specification " + name + " is not defined in the WINDOW clause",
                pos(ref));
    }

    private AnalyticWindow buildFrame(SparkSqlBaseParser.WindowFrameContext ctx) {
        AnalyticWindow.Type type = ctx.frameType.getType() == SparkSqlBaseLexer.RANGE
                ? AnalyticWindow.Type.RANGE : AnalyticWindow.Type.ROWS;
        AnalyticWindowBoundary start = buildBoundary(ctx.start);
        AnalyticWindowBoundary end = ctx.end == null ? null : buildBoundary(ctx.end);
        if (type == AnalyticWindow.Type.ROWS) {
            checkRowsBound(ctx, start, end, start, "lower");
            checkRowsBound(ctx, start, end, end, "upper");
        }
        if (end != null) {
            return new AnalyticWindow(type, start, end, pos(ctx));
        }
        return new AnalyticWindow(type, start, pos(ctx));
    }

    /**
     * A ROWS frame offset must be of type INT in Spark (SpecifiedWindowFrame.checkInputDataTypes, 3.5.2 and 4.2.0).
     * StarRocks takes any integer, so ROWS BETWEEN 2147483648 PRECEDING or 1L PRECEDING ran (batch 27 Z3). Only an
     * integer literal of another integer type is reported here; a DECIMAL, NULL or column offset keeps the StarRocks
     * analysis error.
     */
    private static void checkRowsBound(SparkSqlBaseParser.WindowFrameContext ctx, AnalyticWindowBoundary start,
                                       AnalyticWindowBoundary end, AnalyticWindowBoundary bound, String which) {
        if (bound == null || !(bound.getExpr() instanceof IntLiteral) || bound.getExpr().getType().isInt()) {
            return;
        }
        Type type = bound.getExpr().getType();
        String typeName = type.isBigint() ? "BIGINT" : type.isSmallint() ? "SMALLINT" : type.isTinyint() ? "TINYINT"
                : type.toSql().toUpperCase(Locale.ROOT);
        throw new SemanticException("[DATATYPE_MISMATCH.SPECIFIED_WINDOW_FRAME_UNACCEPTED_TYPE] Cannot resolve \"ROWS "
                + "BETWEEN " + boundSql(start) + " AND " + (end == null ? "CURRENT ROW" : boundSql(end))
                + "\" due to data type mismatch: The data type of the " + which + " bound \""
                + typeName + "\" does not match the expected data type \"INT\".", pos(ctx));
    }

    private static String boundSql(AnalyticWindowBoundary bound) {
        switch (bound.getBoundaryType()) {
            case UNBOUNDED_PRECEDING:
                return "UNBOUNDED PRECEDING";
            case UNBOUNDED_FOLLOWING:
                return "UNBOUNDED FOLLOWING";
            case CURRENT_ROW:
                return "CURRENT ROW";
            case PRECEDING:
                return SparkErrorText.sql(bound.getExpr()) + " PRECEDING";
            default:
                return SparkErrorText.sql(bound.getExpr()) + " FOLLOWING";
        }
    }

    private AnalyticWindowBoundary buildBoundary(SparkSqlBaseParser.FrameBoundContext ctx) {
        if (ctx.UNBOUNDED() != null) {
            return new AnalyticWindowBoundary(ctx.boundType.getType() == SparkSqlBaseLexer.PRECEDING
                    ? AnalyticWindowBoundary.BoundaryType.UNBOUNDED_PRECEDING
                    : AnalyticWindowBoundary.BoundaryType.UNBOUNDED_FOLLOWING, null);
        }
        if (ctx.CURRENT() != null) {
            return new AnalyticWindowBoundary(AnalyticWindowBoundary.BoundaryType.CURRENT_ROW, null);
        }
        return new AnalyticWindowBoundary(ctx.boundType.getType() == SparkSqlBaseLexer.PRECEDING
                ? AnalyticWindowBoundary.BoundaryType.PRECEDING
                : AnalyticWindowBoundary.BoundaryType.FOLLOWING, expr(ctx.expression()));
    }

    // ---------------------------------------------- literals ---------------------------------------------------

    @Override
    public ParseNode visitNullLiteral(SparkSqlBaseParser.NullLiteralContext ctx) {
        return new NullLiteral(pos(ctx));
    }

    @Override
    public ParseNode visitBooleanLiteral(SparkSqlBaseParser.BooleanLiteralContext ctx) {
        return new BoolLiteral(ctx.booleanValue().TRUE() != null, pos(ctx));
    }

    @Override
    public ParseNode visitStringLiteral(SparkSqlBaseParser.StringLiteralContext ctx) {
        // SPARK-52545: in Spark 4.2, '' inside a quoted string is an escaped quote, while 3.5 reads it as two
        // adjacent literals. The lexer stops a literal at the first quote, so a doubled quote shows up as two
        // contiguous parts of the same quote kind; each part is unescaped on its own and the seam gets one quote.
        StringBuilder value = new StringBuilder();
        List<SparkSqlBaseParser.StringLitContext> parts = ctx.stringLit();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0 && SparkSemantics.current().isV42()) {
                Token previous = parts.get(i - 1).getStop();
                Token current = parts.get(i).getStart();
                boolean sameKind = previous.getType() == current.getType();
                boolean contiguous = previous.getStopIndex() + 1 == current.getStartIndex();
                // a raw literal (R'...') starts with R and never takes an escaped quote; Spark 4.2 only treats
                // '' as an escaped quote when both parts are ordinary quoted literals of the same kind
                boolean bothQuoted = isQuoted(previous) && isQuoted(current);
                if (sameKind && contiguous && bothQuoted) {
                    value.append(current.getText().charAt(0));
                }
            }
            value.append(SparkParserUtils.stringLit(parts.get(i)));
        }
        return new StringLiteral(value.toString(), pos(ctx));
    }

    private static boolean isQuoted(Token token) {
        String text = token.getText();
        return !text.isEmpty() && (text.charAt(0) == '\'' || text.charAt(0) == '"');
    }

    @Override
    public ParseNode visitTypeConstructor(SparkSqlBaseParser.TypeConstructorContext ctx) {
        NodePosition pos = pos(ctx);
        String value = SparkParserUtils.stringLit(ctx.stringLit());
        SparkSqlBaseParser.LiteralTypeContext type = ctx.literalType();
        switch (type.getStart().getType()) {
            case SparkSqlBaseLexer.DATE:
                return new DateLiteral(parseDate(value, pos), DateType.DATE);
            case SparkSqlBaseLexer.TIMESTAMP:
            case SparkSqlBaseLexer.TIMESTAMP_LTZ:
                return new DateLiteral(parseTimestamp(value, true, pos), DateType.DATETIME);
            case SparkSqlBaseLexer.TIMESTAMP_NTZ:
                return new DateLiteral(parseTimestamp(value, false, pos), DateType.DATETIME);
            case SparkSqlBaseLexer.BINARY_HEX:
                return new VarBinaryLiteral(value, pos);
            default:
                throw unsupported(ctx);
        }
    }

    /**
     * Batch 31 (audit-b31-fix1.md, P31-2): a TIMESTAMP literal may end with a zone after the seconds or their fraction
     * (DateTimeUtils.parseTimestampString of 3.5.2 and 4.2.0): {@code '1582-06-01 11:33:33.123UTC+080000'},
     * {@code '... Z'}, {@code '...+08:00'}, {@code '... +8:00'}, {@code '... GMT+8'}, {@code '... PST'},
     * {@code '...Europe/Paris'}. The literal (TIMESTAMP, which is TIMESTAMP_LTZ, and TIMESTAMP_LTZ) is that instant, a
     * DATETIME in the session zone; TIMESTAMP_NTZ keeps the wall clock and drops the zone. A zone after the hours or
     * the minutes, or one java.time does not know, is an invalid literal, as in Spark. Without a zone nothing changes.
     * The datetime-formatting tests build their fixture with such literals (29 statements per golden file).
     */
    private static LocalDateTime parseTimestamp(String value, boolean withLocalTimeZone, NodePosition pos) {
        String specialValue = specialDateTimeValue(value);
        if (specialValue != null) {
            ZonedDateTime start = statementStart();
            switch (specialValue) {
                case "epoch":
                    return withLocalTimeZone ? Instant.EPOCH.atZone(start.getZone()).toLocalDateTime()
                            : LocalDateTime.of(1970, 1, 1, 0, 0);
                case "now":
                    return start.toLocalDateTime();
                default:
                    return specialDate(specialValue, start).atStartOfDay();
            }
        }
        Matcher zoned = ZONED_TIMESTAMP.matcher(value.trim());
        if (!zoned.matches()) {
            return parseDateTime(value, pos);
        }
        LocalDateTime wallClock = parseDateTime(zoned.group(1).replace('T', ' '), pos);
        ZoneId zone;
        try {
            zone = sparkZoneId(zoned.group(2));
        } catch (DateTimeException e) {
            throw new ParsingException("Invalid date or timestamp literal: " + value, pos);
        }
        if (!withLocalTimeZone) {
            return wallClock;
        }
        return ZonedDateTime.of(wallClock, zone).withZoneSameInstant(TimeUtils.getTimeZone().toZoneId())
                .toLocalDateTime();
    }

    /**
     * Batch 31 P31-77 (R5 postgreSQL/date): a DATE literal as Spark's DateTimeUtils.stringToDate reads it (3.5.2 and
     * 4.2.0): the value without the ASCII whitespace and control characters around it, an optional sign, a year of 4
     * to 7 digits, then optionally {@code -[m]m} and {@code -[d]d}; after the day a space or a {@code T} ends the date
     * and the rest is ignored ({@code date '2020-01-01 garbage'} and {@code date '4714-11-24 BC'} are the day).
     * {@code date '2020'} is 2020-01-01 and {@code date '2020-02'} 2020-02-01. Anything else, a day that does not
     * exist, and a year StarRocks cannot hold (a negative one, or above 9999, which Spark has) is an invalid literal.
     * The special values (P31-76) come first.
     */
    private static LocalDateTime parseDate(String value, NodePosition pos) {
        String special = specialDateTimeValue(value);
        if (special != null) {
            return specialDate(special, statementStart()).atStartOfDay();
        }
        Matcher date = SPARK_DATE.matcher(value.trim());
        if (date.matches() && !"-".equals(date.group(1)) && date.group(2).length() <= 4) {
            try {
                return LocalDate.of(Integer.parseInt(date.group(2)),
                        date.group(3) == null ? 1 : Integer.parseInt(date.group(3)),
                        date.group(4) == null ? 1 : Integer.parseInt(date.group(4))).atStartOfDay();
            } catch (DateTimeException e) {
                // not a day, as for Spark
            }
        }
        throw new ParsingException("Invalid date or timestamp literal: " + value, pos);
    }

    /**
     * Batch 31 P31-76 (R5 postgreSQL/date, timestamp): the special values of a DATE or TIMESTAMP literal (Spark's
     * DateTimeUtils.getSpecialDateValue/getSpecialTimestampValue, 3.5.2 and 4.2.0): {@code epoch}, {@code now},
     * {@code today}, {@code yesterday}, {@code tomorrow} in any case and with whitespace around. A zone may follow
     * after whitespace ({@code 'tomorrow EST'}); it must be a zone Spark knows but is not used, the value is the one of
     * the session zone. {@code now} takes no zone. The value is that of the start of the statement, the time of
     * {@code current_date()} and {@code current_timestamp()}; Spark also takes it at the analysis of the statement.
     *
     * @return the special value in lower case, or null
     */
    private static String specialDateTimeValue(String value) {
        String[] parts = value.trim().split("\\s+", 2);
        String special = parts[0].toLowerCase(Locale.ROOT);
        if (!SPECIAL_DATETIME_VALUES.contains(special)) {
            return null;
        }
        if (parts.length == 1) {
            return special;
        }
        if (special.equals("now")) {
            return null;
        }
        try {
            sparkZoneId(parts[1]);
            return special;
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static LocalDate specialDate(String special, ZonedDateTime start) {
        switch (special) {
            case "epoch":
                return LocalDate.of(1970, 1, 1);
            case "yesterday":
                return start.toLocalDate().minusDays(1);
            case "tomorrow":
                return start.toLocalDate().plusDays(1);
            default:
                return start.toLocalDate();
        }
    }

    /** The start of the statement in the session zone (ConnectContext, as now() and curdate() fold it). */
    private static ZonedDateTime statementStart() {
        ConnectContext session = ConnectContext.get();
        Instant start = session == null ? Instant.now() : session.getStartTimeInstant();
        return start.truncatedTo(ChronoUnit.MICROS).atZone(TimeUtils.getTimeZone().toZoneId());
    }

    /** Spark's DateTimeUtils.getZoneId: (+|-)h:mm and (+|-)hh:m were accepted before Spark 3.0. */
    private static ZoneId sparkZoneId(String zone) {
        return ZoneId.of(zone.trim().replaceFirst("(\\+|\\-)(\\d):", "$10$2:")
                .replaceFirst("(\\+|\\-)(\\d\\d):(\\d)$", "$1$2:0$3"), ZoneId.SHORT_IDS);
    }

    private static LocalDateTime parseDateTime(String value, NodePosition pos) {
        try {
            return DateUtils.parseStrictDateTime(value.trim());
        } catch (RuntimeException e) {
            throw new ParsingException("Invalid date or timestamp literal: " + value, pos);
        }
    }

    @Override
    public ParseNode visitIntegerLiteral(SparkSqlBaseParser.IntegerLiteralContext ctx) {
        return integer(ctx.getText(), pos(ctx));
    }

    /**
     * Spark's integer literal type (AstBuilder.scala {@code visitIntegerLiteral}): INT when the value fits an int,
     * BIGINT when it fits a long, otherwise a DECIMAL with the literal's own precision. Above decimal(38,0) Spark
     * fails the parse with DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION.
     */
    private static Expr integer(String text, NodePosition pos) {
        BigInteger value = new BigInteger(text);
        if (value.compareTo(INT_MIN) >= 0 && value.compareTo(INT_MAX) <= 0) {
            return integerLiteral(value.longValue(), IntegerType.INT, pos);
        }
        if (value.compareTo(LONG_MIN) >= 0 && value.compareTo(LONG_MAX) <= 0) {
            return integerLiteral(value.longValue(), IntegerType.BIGINT, pos);
        }
        String digits = value.abs().toString();
        if (digits.length() > MAX_DECIMAL_PRECISION) {
            throw new ParsingException("[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision "
                    + digits.length() + " exceeds max precision " + MAX_DECIMAL_PRECISION, pos);
        }
        return new DecimalLiteral(value.toString(), pos);
    }

    /** {@code IntLiteral(long, Type)} drops the position, so the width based type is replaced after the init. */
    private static Expr integerLiteral(long value, Type type, NodePosition pos) {
        IntLiteral literal = new IntLiteral(value, pos);
        literal.setType(type);
        return literal;
    }

    @Override
    public ParseNode visitBigIntLiteral(SparkSqlBaseParser.BigIntLiteralContext ctx) {
        return typedInteger(ctx.getText(), 1, IntegerType.BIGINT, pos(ctx));
    }

    @Override
    public ParseNode visitSmallIntLiteral(SparkSqlBaseParser.SmallIntLiteralContext ctx) {
        return typedInteger(ctx.getText(), 1, IntegerType.SMALLINT, pos(ctx));
    }

    @Override
    public ParseNode visitTinyIntLiteral(SparkSqlBaseParser.TinyIntLiteralContext ctx) {
        return typedInteger(ctx.getText(), 1, IntegerType.TINYINT, pos(ctx));
    }

    private static Expr typedInteger(String text, int suffixLength, Type type, NodePosition pos) {
        try {
            return new IntLiteral(Long.parseLong(text.substring(0, text.length() - suffixLength)), type);
        } catch (NumberFormatException | ArithmeticException e) {
            throw new ParsingException("Invalid numeric literal: " + text, pos);
        }
    }

    @Override
    public ParseNode visitDecimalLiteral(SparkSqlBaseParser.DecimalLiteralContext ctx) {
        return decimal(ctx.getText(), false, pos(ctx));
    }

    @Override
    public ParseNode visitLegacyDecimalLiteral(SparkSqlBaseParser.LegacyDecimalLiteralContext ctx) {
        return decimal(ctx.getText(), false, pos(ctx));
    }

    @Override
    public ParseNode visitBigDecimalLiteral(SparkSqlBaseParser.BigDecimalLiteralContext ctx) {
        String text = ctx.getText();
        return decimal(text.substring(0, text.length() - 2), true, pos(ctx));
    }

    /**
     * Batch 31 P31-39 (R2 P1-07, P1-12): a decimal literal is Spark's {@code Literal(BigDecimal)}, whose DECIMAL type
     * has the precision {@code max(precision, scale)}; above 38 the parse fails with
     * DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION in 3.5.2 and 4.2.0 ({@code 1234567890123456789012345678901234567890.0}
     * is precision 41, {@code 1.20E-38BD} precision 40), where the dialect wrote a DOUBLE. Spark 3.5 reports a BD
     * literal as the parse error _LEGACY_ERROR_TEMP_0061 around the same message (literals.sql.out of 3.5.2).
     */
    private static Expr decimal(String text, boolean bigDecimalSuffix, NodePosition pos) {
        BigDecimal decimal;
        try {
            decimal = new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new ParsingException("Invalid numeric literal: " + text, pos);
        }
        int digits = decimal.scale() >= 0 ? Math.max(decimal.precision(), decimal.scale())
                : decimal.precision() - decimal.scale();
        if (digits > MAX_DECIMAL_PRECISION) {
            String message = "[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision " + digits
                    + " exceeds max precision " + MAX_DECIMAL_PRECISION + ".";
            boolean legacy = bigDecimalSuffix && !SparkSemantics.current().isV42();
            throw new ParsingException(legacy ? "[_LEGACY_ERROR_TEMP_0061] " + message : message, pos);
        }
        return new DecimalLiteral(decimal, pos);
    }

    /**
     * Batch 31 P31-39 (R2 P1-08): a FLOAT or DOUBLE literal outside the range of its type is
     * INVALID_NUMERIC_LITERAL_RANGE in Spark ({@code -3.4028235E39f}, {@code 3.4028235E38f}, {@code 1E309},
     * {@code 1.7976931348623157E309d}; 3.5.2 and 4.2.0), where the dialect read an infinity. Spark compares the exact
     * value with {@code BigDecimal(Float.MaxValue.toDouble)} / {@code BigDecimal(Double.MaxValue)}.
     */
    private static double checkedFloating(String text, boolean isFloat, NodePosition pos) {
        double bound = isFloat ? (double) Float.MAX_VALUE : Double.MAX_VALUE;
        BigDecimal max = new BigDecimal(Double.toString(bound));
        BigDecimal value;
        try {
            value = new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new ParsingException("Invalid numeric literal: " + text, pos);
        }
        if (value.abs().compareTo(max) > 0) {
            throw new ParsingException("[INVALID_NUMERIC_LITERAL_RANGE] Numeric literal " + text + " is outside the "
                    + "valid range for " + (isFloat ? "float" : "double") + " with minimum value of " + max.negate()
                    + " and maximum value of " + max + ". Please adjust the value accordingly."
                    + (SparkSemantics.current().isV42() ? " SQLSTATE: 22003" : ""), pos);
        }
        return Double.parseDouble(text);
    }

    @Override
    public ParseNode visitExponentLiteral(SparkSqlBaseParser.ExponentLiteralContext ctx) {
        // Spark's exponent literal is a DOUBLE (typeof(1e-1) is double on 3.5.2 and 4.2.0); the FloatLiteral
        // constructor would type 1e-1 as FLOAT because 0.1f prints like 0.1, which made 1e-1 * 3 a FLOAT product
        // and, once a FLOAT constant converts with its FLOAT value, 1e-1 + 0D 0.10000000149011612 (batch 29,
        // audit-b29.md section 13)
        checkedFloating(ctx.getText(), false, pos(ctx));
        return doubleLiteral(Double.parseDouble(ctx.getText()), pos(ctx));
    }

    private static FloatLiteral doubleLiteral(double value, NodePosition pos) {
        FloatLiteral literal = new FloatLiteral(value, pos);
        literal.setType(FloatType.DOUBLE);
        return literal;
    }

    @Override
    public ParseNode visitDoubleLiteral(SparkSqlBaseParser.DoubleLiteralContext ctx) {
        String text = ctx.getText();
        return new FloatLiteral(checkedFloating(text.substring(0, text.length() - 1), false, pos(ctx)),
                FloatType.DOUBLE);
    }

    @Override
    public ParseNode visitFloatLiteral(SparkSqlBaseParser.FloatLiteralContext ctx) {
        String text = ctx.getText();
        return new FloatLiteral(checkedFloating(text.substring(0, text.length() - 1), true, pos(ctx)),
                FloatType.FLOAT);
    }

    // ----------------------------------------------- types -----------------------------------------------------

    /**
     * Maps a Spark data type to the StarRocks type: STRING becomes VARCHAR(65533), BINARY becomes VARBINARY and
     * TIMESTAMP becomes DATETIME.
     */
    public Type toType(SparkSqlBaseParser.DataTypeContext ctx) {
        if (ctx instanceof SparkSqlBaseParser.ComplexDataTypeContext) {
            SparkSqlBaseParser.ComplexDataTypeContext complex = (SparkSqlBaseParser.ComplexDataTypeContext) ctx;
            switch (complex.complex.getType()) {
                case SparkSqlBaseLexer.ARRAY:
                    return new ArrayType(toType(complex.dataType(0)));
                case SparkSqlBaseLexer.MAP:
                    return new MapType(toType(complex.dataType(0)), toType(complex.dataType(1)));
                default:
                    return toStructType(complex);
            }
        }
        if (!(ctx instanceof SparkSqlBaseParser.PrimitiveDataTypeContext)) {
            // INTERVAL types
            throw unsupported(ctx);
        }
        SparkSqlBaseParser.PrimitiveDataTypeContext primitive = (SparkSqlBaseParser.PrimitiveDataTypeContext) ctx;
        List<TerminalNode> params = primitive.INTEGER_VALUE();
        int first = params.isEmpty() ? -1 : Integer.parseInt(params.get(0).getText());
        int second = params.size() < 2 ? -1 : Integer.parseInt(params.get(1).getText());
        Token type = primitive.type().getStart();
        switch (type.getType()) {
            case SparkSqlBaseLexer.BOOLEAN:
                return BooleanType.BOOLEAN;
            case SparkSqlBaseLexer.TINYINT:
            case SparkSqlBaseLexer.BYTE:
                return IntegerType.TINYINT;
            case SparkSqlBaseLexer.SMALLINT:
            case SparkSqlBaseLexer.SHORT:
                return IntegerType.SMALLINT;
            case SparkSqlBaseLexer.INT:
            case SparkSqlBaseLexer.INTEGER:
                return IntegerType.INT;
            case SparkSqlBaseLexer.BIGINT:
            case SparkSqlBaseLexer.LONG:
                return IntegerType.BIGINT;
            case SparkSqlBaseLexer.FLOAT:
            case SparkSqlBaseLexer.REAL:
                return FloatType.FLOAT;
            case SparkSqlBaseLexer.DOUBLE:
                return FloatType.DOUBLE;
            case SparkSqlBaseLexer.DATE:
                return DateType.DATE;
            case SparkSqlBaseLexer.TIMESTAMP:
            case SparkSqlBaseLexer.TIMESTAMP_LTZ:
            case SparkSqlBaseLexer.TIMESTAMP_NTZ:
                return DateType.DATETIME;
            case SparkSqlBaseLexer.STRING:
                return TypeFactory.createVarcharType(StringType.DEFAULT_STRING_LENGTH);
            case SparkSqlBaseLexer.CHAR:
            case SparkSqlBaseLexer.CHARACTER:
                requireLength(first, "CHAR", ctx);
                return TypeFactory.createCharType(first);
            case SparkSqlBaseLexer.VARCHAR:
                requireLength(first, "VARCHAR", ctx);
                return TypeFactory.createVarcharType(first);
            case SparkSqlBaseLexer.BINARY:
                return VarbinaryType.VARBINARY;
            case SparkSqlBaseLexer.DECIMAL:
            case SparkSqlBaseLexer.DEC:
            case SparkSqlBaseLexer.NUMERIC:
                // Spark: DECIMAL is DECIMAL(10, 0)
                return decimalType(first < 0 ? 10 : first, second < 0 ? 0 : second, ctx);
            case SparkSqlBaseLexer.VOID:
                return NullType.NULL;
            default:
                throw unsupported("data type " + type.getText());
        }
    }

    /**
     * DECIMAL(0, s) is a type of its own in Spark: it holds only zero, CAST(1 AS DECIMAL(0, 0)) is NULL (or the ANSI
     * NUMERIC_VALUE_OUT_OF_RANGE). StarRocks widens it to DECIMAL(1, 0), which gave 1 (batch 27 Z6), so it is
     * unsupported. A precision above 38 is Spark's parse error (DecimalType, 3.5.2 and 4.2.0); StarRocks made a
     * DECIMAL256 of it (batch 27 Z9).
     */
    private static Type decimalType(int precision, int scale, ParserRuleContext ctx) {
        if (precision > MAX_DECIMAL_PRECISION) {
            throw new ParsingException("[DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION] Decimal precision " + precision
                    + " exceeds max precision " + MAX_DECIMAL_PRECISION + ".", pos(ctx));
        }
        if (precision == 0) {
            throw unsupported("DECIMAL with precision 0");
        }
        return TypeFactory.createUnifiedDecimalType(precision, scale);
    }

    private static void requireLength(int length, String type, ParserRuleContext ctx) {
        if (length < 0) {
            throw new ParsingException("DataType " + type + " requires a length parameter", pos(ctx));
        }
    }

    private Type toStructType(SparkSqlBaseParser.ComplexDataTypeContext ctx) {
        ArrayList<StructField> fields = new ArrayList<>();
        if (ctx.complexColTypeList() != null) {
            for (SparkSqlBaseParser.ComplexColTypeContext field : ctx.complexColTypeList().complexColType()) {
                fields.add(new StructField(SparkParserUtils.identifier(field.identifier()),
                        toType(field.dataType())));
            }
        }
        return new StructType(fields);
    }
}
