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
import com.starrocks.catalog.TableName;
import com.starrocks.qe.ConnectContext;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.analyzer.RelationId;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CTERelation;
import com.starrocks.sql.ast.ExceptRelation;
import com.starrocks.sql.ast.GroupByClause;
import com.starrocks.sql.ast.IntersectRelation;
import com.starrocks.sql.ast.JoinOperator;
import com.starrocks.sql.ast.JoinRelation;
import com.starrocks.sql.ast.NormalizedTableFunctionRelation;
import com.starrocks.sql.ast.OrderByElement;
import com.starrocks.sql.ast.ParseNode;
import com.starrocks.sql.ast.PivotAggregation;
import com.starrocks.sql.ast.PivotRelation;
import com.starrocks.sql.ast.PivotValue;
import com.starrocks.sql.ast.QualifiedName;
import com.starrocks.sql.ast.QueryRelation;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.Relation;
import com.starrocks.sql.ast.SelectList;
import com.starrocks.sql.ast.SelectListItem;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.SetQualifier;
import com.starrocks.sql.ast.SubqueryRelation;
import com.starrocks.sql.ast.TableFunctionRelation;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.ast.UnionRelation;
import com.starrocks.sql.ast.ValuesRelation;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.FunctionParams;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LimitElement;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.ast.expression.TypeDef;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParserBaseVisitor;
import com.starrocks.type.BooleanType;
import com.starrocks.type.IntegerType;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.starrocks.connector.parser.spark.SparkAstBuilder.unsupported;
import static com.starrocks.connector.parser.spark.SparkParserUtils.pos;

/**
 * Builds queries: CTE, set operations, SELECT, FROM, joins, subqueries, GROUP BY, ORDER BY and LIMIT.
 *
 * <p>Supported: single tables and aliases (with column alias lists), subqueries in FROM, VALUES,
 * INNER/LEFT/RIGHT/FULL/CROSS/LEFT SEMI/LEFT ANTI joins with ON or USING, UNION/INTERSECT/EXCEPT [ALL],
 * GROUP BY including ROLLUP/CUBE/GROUPING SETS, and these Spark specific constructs:
 * <ul>
 *   <li>LATERAL VIEW [OUTER] explode/posexplode/explode_outer/posexplode_outer/json_tuple/stack, chained, with
 *   column aliases; and a generator in the SELECT list (at most one), which becomes a lateral view. All of them are
 *   a lateral join with {@code unnest}; explode of a map is expanded by the analyzer, see {@link SparkGenerators}.</li>
 *   <li>Named WINDOW clauses are resolved where the window is used, see {@link SparkExprBuilder}.</li>
 *   <li>SORT BY / CLUSTER BY of the outermost query become ORDER BY, DISTRIBUTE BY is ignored, and all three are
 *   dropped in subqueries.</li>
 *   <li>PIVOT, as the StarRocks pivot clause. TABLESAMPLE (n ROWS) as a LIMIT.</li>
 *   <li>Join hints BROADCAST/BROADCASTJOIN/MAPJOIN and SHUFFLE_HASH on the right table of a join; other hints are
 *   performance hints and ignored.</li>
 *   <li>Time travel [FOR] (SYSTEM_)VERSION/TIME AS OF, as the table's query period, see {@link SparkTemporalClause}.</li>
 * </ul>
 * Not covered (they throw {@link SparkUnsupportedException}): inline, TRANSFORM, UNPIVOT, TABLESAMPLE by PERCENT,
 * BUCKET or bytes, table valued functions, NATURAL joins, LATERAL subqueries, combining ORDER BY with
 * SORT BY or CLUSTER BY.
 */
public class SparkRelationBuilder extends SparkSqlBaseParserBaseVisitor<ParseNode> {
    private final SparkAstBuilder root;
    private final SparkCatalogNames catalogs;
    // CTE names visible while building a query: lower case name -> spelling at the definition. Spark resolves
    // CTE names case-insensitively, the StarRocks analyzer case-sensitively.
    private final Deque<Map<String, String>> cteScopes = new ArrayDeque<>();
    private int generatedAliasId = 0;
    // nesting depth of the query being built: only the outermost query keeps its SORT BY / CLUSTER BY
    private int queryDepth = 0;

    /** The limit of an OFFSET without LIMIT, see {@link #buildLimit}. */
    static final long OFFSET_ONLY_LIMIT = Long.MAX_VALUE / 4;

    /**
     * The errors of Spark's CheckAnalysis#checkLimitLikeClause and of a LIMIT and OFFSET that sum above the largest
     * int, measured on Spark 3.5.2 and 4.2.0 (audit-b26.md section 1): the StarRocks plan read LIMIT -1 as no limit
     * and returned every row, and kept a limit or an offset above the largest int.
     */
    private static final String LIMIT_LIKE_DATA_TYPE = "[INVALID_LIMIT_LIKE_EXPRESSION.DATA_TYPE] The limit like "
            + "expression \"%d\" is invalid. The %s expression must be integer type, but got \"%s\".";
    private static final String LIMIT_LIKE_IS_NEGATIVE = "[INVALID_LIMIT_LIKE_EXPRESSION.IS_NEGATIVE] The limit like "
            + "expression \"%d\" is invalid. The %s expression must be equal to or greater than 0, but got %d.";
    // Spark 3.5.2 / 4.2.0 GROUP_BY_POS_OUT_OF_RANGE (without the 4.2 SQLSTATE, like the other Spark errors)
    private static final String GROUP_BY_POS_OUT_OF_RANGE = "[GROUP_BY_POS_OUT_OF_RANGE] GROUP BY position %d is not "
            + "in select list (valid range is [1, %d]).";
    private static final Set<String> REPARTITION_HINTS =
            Set.of("REPARTITION", "COALESCE", "REPARTITION_BY_RANGE", "REBALANCE");
    private static final String SUM_OF_LIMIT_AND_OFFSET = "[SUM_OF_LIMIT_AND_OFFSET_EXCEEDS_MAX_INT] The sum of the "
            + "LIMIT clause and the OFFSET clause must not be greater than the maximum 32-bit integer value "
            + "(2,147,483,647) but found limit = %d, offset = %d.";

    private static final Set<String> GENERATORS = Set.of("explode", "explode_outer", "posexplode",
            "posexplode_outer", "json_tuple", "stack");
    private static final Pattern JSON_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    public SparkRelationBuilder(SparkAstBuilder root, SessionVariable sessionVariable) {
        this.root = root;
        this.catalogs = new SparkCatalogNames(sessionVariable);
    }

    // ------------------------------------------------ query -----------------------------------------------------

    @Override
    public ParseNode visitQuery(SparkSqlBaseParser.QueryContext ctx) {
        Map<String, String> scope = new HashMap<>();
        cteScopes.push(scope);
        boolean outermost = queryDepth == 0;
        queryDepth++;
        try {
            List<CTERelation> ctes = new ArrayList<>();
            SparkSqlBaseParser.CtesContext with = ctx.ctes();
            if (with == null && outermost) {
                // batch 31 fix11 P31-86: the WITH clause in front of the INSERT whose query this is
                with = root.takeOuterCtes();
            }
            if (with != null) {
                checkCteNames(ctx, with);
                for (SparkSqlBaseParser.NamedQueryContext namedQuery : with.namedQuery()) {
                    ctes.add(buildCte(namedQuery, scope));
                }
            }

            QueryRelation relation = root.visit(ctx.queryTerm(), QueryRelation.class);
            SparkSqlBaseParser.QueryOrganizationContext org = ctx.queryOrganization();
            // the ORDER BY of a plain SELECT sees its GROUP BY, like the select list does
            SparkSqlBaseParser.AggregationClauseContext aggregation =
                    SparkGroupingClauses.aggregationOf(ctx.queryTerm());
            root.pushAggregationScope(aggregation, isGlobalAggregate(aggregation));
            List<OrderByElement> orderBy;
            List<Expr> dropped;
            try {
                orderBy = buildOrderBy(org, outermost);
                dropped = droppedOrganization(org, outermost);
            } finally {
                root.popAggregationScope();
            }
            // a named WINDOW clause needs no handling here: a window reference looks its definition up
            LimitElement limit = buildLimit(org);

            boolean hasOrganization = !orderBy.isEmpty() || limit != null;
            if ((hasOrganization && (relation.hasOrderByClause() || relation.hasLimit()))
                    || (!ctes.isEmpty() && relation.hasWithClause())) {
                // the query term is a parenthesized query that already has its own clauses
                relation = wrapInSelectStar(relation);
            }
            // batch 31 P31-83 (R5 postgreSQL/union 51): a query term in parentheses that holds a query with its own
            // ORDER BY or LIMIT and nothing around it, ((SELECT ... ORDER BY q LIMIT 1)), keeps them; they were reset
            if (hasOrganization || !(relation.hasOrderByClause() || relation.hasLimit())) {
                relation.setOrderBy(orderBy);
                relation.setLimit(limit);
            }
            ctes.forEach(relation::addCTERelation);
            if (relation instanceof SelectRelation) {
                SparkDroppedClauses.attach((SelectRelation) relation, dropped);
            }
            return relation;
        } finally {
            queryDepth--;
            cteScopes.pop();
        }
    }

    // ---------------------------------------------- CTE names ----------------------------------------------------

    // Spark 3.5.2 AMBIGUOUS_ALIAS_IN_NESTED_CTE (error-classes.json) with spark.sql.legacy.ctePrecedencePolicy at its
    // default, EXCEPTION
    private static final String AMBIGUOUS_ALIAS_IN_NESTED_CTE = "[AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `%s` is "
            + "ambiguous in nested CTE. Please set \"spark.sql.legacy.ctePrecedencePolicy\" to \"CORRECTED\" so "
            + "that name defined in inner CTE takes precedence. If set it to \"LEGACY\", outer CTE definitions will "
            + "take precedence. See 'https://spark.apache.org/docs/3.5.2/sql-migration-guide.html#query-engine'";
    // Spark 4.2.0 (error-conditions.json), with spark.sql.legacy.ctePrecedencePolicy set to EXCEPTION (batch 31)
    private static final String AMBIGUOUS_ALIAS_IN_NESTED_CTE_42 = "[AMBIGUOUS_ALIAS_IN_NESTED_CTE] Name `%s` is "
            + "ambiguous in nested CTE. Please set \"spark.sql.legacy.ctePrecedencePolicy\" to \"CORRECTED\" so "
            + "that name defined in inner CTE takes precedence. If set it to \"LEGACY\", outer CTE definitions will "
            + "take precedence. See 'https://spark.apache.org/docs/latest/sql-migration-guide.html#query-engine'. "
            + "SQLSTATE: 42KD0";

    /**
     * The checks Spark makes on the names of a WITH clause. All errors are SemanticExceptions: the StarRocks parser
     * would accept these statements with another meaning, so they must not be downgraded.
     * <ul>
     *   <li>Duplicate names (parser, {@code AstBuilder.withCTE}): Spark 3.5 compares the names as written, Spark 4.2
     *   without case, so {@code WITH t AS (...), T AS (...)} is DUPLICATED_CTE_NAMES only under 4.2 (3.5 lets the later
     *   definition win, which {@code cteScopes} implements).</li>
     *   <li>Nested names (Spark 3.5 analyzer, {@code CTESubstitution.assertNoNameConflictsInCTE}): a WITH that starts
     *   the body of a CTE definition or an expression subquery must not define a name that an outer CTE already
     *   defines, referenced or not. A WITH in a derived table of FROM, below a set operation or an ORDER BY is not
     *   checked. Spark 4.2 lets the inner definition take precedence. Both follow spark.sql.legacy.ctePrecedencePolicy
     *   (batch 31, {@link #raisesOnNestedCteNames}).</li>
     * </ul>
     */
    private void checkCteNames(SparkSqlBaseParser.QueryContext ctx, SparkSqlBaseParser.CtesContext with) {
        boolean v42 = SparkSemantics.current().isV42();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SparkSqlBaseParser.NamedQueryContext namedQuery : with.namedQuery()) {
            String name = SparkParserUtils.identifier(namedQuery.name);
            counts.merge(v42 ? name.toLowerCase(Locale.ROOT) : name, 1, Integer::sum);
        }
        List<String> duplicates = new ArrayList<>();
        counts.forEach((name, count) -> {
            if (count > 1) {
                duplicates.add(name);
            }
        });
        if (!duplicates.isEmpty()) {
            String names;
            String message;
            if (v42) {
                names = duplicates.stream().map(n -> "`" + n + "`").collect(Collectors.joining(", "));
                message = "[DUPLICATED_CTE_NAMES] CTE definition can't have duplicate names: " + names
                        + ". SQLSTATE: 42602";
            } else {
                names = duplicates.stream().map(n -> "'" + n + "'").collect(Collectors.joining(", "));
                message = "CTE definition can't have duplicate names: " + names;
            }
            throw new SemanticException(message, pos(with));
        }
        if (!raisesOnNestedCteNames(v42) || !startsQuery(ctx)) {
            return;
        }
        for (SparkSqlBaseParser.NamedQueryContext namedQuery : with.namedQuery()) {
            String name = SparkParserUtils.identifier(namedQuery.name);
            if (isDefinedOutside(name.toLowerCase(Locale.ROOT))) {
                throw new SemanticException(String.format(v42 ? AMBIGUOUS_ALIAS_IN_NESTED_CTE_42
                        : AMBIGUOUS_ALIAS_IN_NESTED_CTE, name), pos(namedQuery));
            }
        }
    }

    /**
     * Batch 31 (audit-b31-fix2.md, P31-6): spark.sql.legacy.ctePrecedencePolicy, the session variable
     * spark_cte_precedence_policy. EXCEPTION makes the check of nested names; CORRECTED lets the inner definition take
     * precedence. The default follows the version: EXCEPTION in 3.5.2, CORRECTED in 4.2.0. LEGACY (the outer
     * definition takes precedence) is not supported: the SET is refused (SparkConfMapper).
     */
    private static boolean raisesOnNestedCteNames(boolean v42) {
        ConnectContext context = ConnectContext.get();
        String policy = context == null ? "default" : context.getSessionVariable().getSparkCtePrecedencePolicy();
        if (policy == null || policy.equalsIgnoreCase("default")) {
            return !v42;
        }
        return policy.equalsIgnoreCase("EXCEPTION");
    }

    /**
     * Whether the query is where Spark starts a query for the check of nested names: the body of a CTE definition
     * or an expression subquery, looking through parentheses that hold nothing but the query.
     */
    private static boolean startsQuery(SparkSqlBaseParser.QueryContext query) {
        ParserRuleContext parent = query.getParent();
        if (parent instanceof SparkSqlBaseParser.NamedQueryContext
                || parent instanceof SparkSqlBaseParser.ExistsContext
                || parent instanceof SparkSqlBaseParser.SubqueryExpressionContext
                || parent instanceof SparkSqlBaseParser.PredicateContext) {
            return true;
        }
        if (parent instanceof SparkSqlBaseParser.SubqueryContext) {
            // query -> queryTerm -> queryPrimary -> ( query )
            ParserRuleContext term = parent.getParent();
            ParserRuleContext outer = term == null ? null : term.getParent();
            if (term instanceof SparkSqlBaseParser.QueryTermDefaultContext
                    && outer instanceof SparkSqlBaseParser.QueryContext) {
                SparkSqlBaseParser.QueryContext enclosing = (SparkSqlBaseParser.QueryContext) outer;
                return enclosing.ctes() == null && enclosing.queryOrganization().getChildCount() == 0
                        && startsQuery(enclosing);
            }
        }
        return false;
    }

    /**
     * Whether an enclosing query defines the CTE name (lower case) so far: its earlier definitions of the same WITH
     * count, the definitions of the query under construction do not.
     */
    private boolean isDefinedOutside(String lowerName) {
        boolean own = true;
        for (Map<String, String> scope : cteScopes) {
            if (own) {
                own = false;
                continue;
            }
            if (scope.containsKey(lowerName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * ORDER BY, or in the outermost query the ordering that SORT BY / CLUSTER BY ask for. Those sort within each
     * partition, a total order is a valid result of it; DISTRIBUTE BY only affects the partitioning and is ignored.
     * In a subquery the order is not observable and dropped.
     */
    private List<OrderByElement> buildOrderBy(SparkSqlBaseParser.QueryOrganizationContext org, boolean outermost) {
        boolean hasLocalOrder = !org.clusterBy.isEmpty() || !org.sort.isEmpty();
        if (!org.order.isEmpty() && hasLocalOrder) {
            throw unsupported("combination of ORDER BY with SORT BY / CLUSTER BY");
        }
        if (!org.clusterBy.isEmpty() && (!org.sort.isEmpty() || !org.distributeBy.isEmpty())) {
            throw unsupported("combination of CLUSTER BY with SORT BY / DISTRIBUTE BY");
        }
        List<OrderByElement> orderBy = new ArrayList<>();
        if (!org.order.isEmpty()) {
            for (SparkSqlBaseParser.SortItemContext item : org.order) {
                orderBy.add(root.visit(item, OrderByElement.class));
            }
        } else if (outermost && !org.sort.isEmpty()) {
            for (SparkSqlBaseParser.SortItemContext item : org.sort) {
                orderBy.add(root.visit(item, OrderByElement.class));
            }
        } else if (outermost && !org.clusterBy.isEmpty()) {
            for (SparkSqlBaseParser.ExpressionContext item : org.clusterBy) {
                // ascending, nulls first: the Spark default
                orderBy.add(new OrderByElement(notAnOrdinal(root.visit(item, Expr.class)), true, true, pos(item)));
            }
        }
        return orderBy;
    }

    private CTERelation buildCte(SparkSqlBaseParser.NamedQueryContext ctx, Map<String, String> scope) {
        String name = SparkParserUtils.identifier(ctx.name);
        QueryRelation query = root.visit(ctx.query(), QueryRelation.class);
        List<String> columnNames = ctx.columnAliases == null ? null : SparkParserUtils.identifierSeq(ctx.columnAliases);
        // the name becomes visible after its own body: Spark has no recursive CTE
        scope.put(name.toLowerCase(), name);
        // The 4.1 line has no CTE materialization hint, so the hint that Spark would derive is not represented.
        return new CTERelation(RelationId.of(query).hashCode(), name, columnNames, new QueryStatement(query),
                false, true, pos(ctx));
    }

    /**
     * The expressions of the clauses that change only the partitioning or the order within a partition and are
     * dropped from the plan: DISTRIBUTE BY, and in a subquery SORT BY and CLUSTER BY (buildOrderBy). Spark resolves
     * them, so a column that does not exist is UNRESOLVED_COLUMN there; they are analyzed and discarded
     * (SparkDroppedClauses, batch 27 Z10). The expressions of a set operation are not checked.
     */
    private List<Expr> droppedOrganization(SparkSqlBaseParser.QueryOrganizationContext org, boolean outermost) {
        List<Expr> dropped = new ArrayList<>();
        for (SparkSqlBaseParser.ExpressionContext item : org.distributeBy) {
            dropped.add(root.visit(item, Expr.class));
        }
        if (!outermost) {
            for (SparkSqlBaseParser.SortItemContext item : org.sort) {
                dropped.add(root.visit(item.expression(), Expr.class));
            }
            for (SparkSqlBaseParser.ExpressionContext item : org.clusterBy) {
                dropped.add(root.visit(item, Expr.class));
            }
        }
        return dropped;
    }

    private LimitElement buildLimit(SparkSqlBaseParser.QueryOrganizationContext org) {
        long limit = LimitElement.NO_LIMIT.getLimit();
        long offset = 0;
        boolean present = false;
        if (org.limit != null) {
            limit = limitLikeValue(org.limit, "LIMIT", "limit");
            present = true;
        }
        if (org.offset != null) {
            offset = limitLikeValue(org.offset, "OFFSET", "offset");
            present = true;
        }
        if (org.limit != null && org.offset != null && limit + offset > Integer.MAX_VALUE) {
            throw new SemanticException(String.format(SUM_OF_LIMIT_AND_OFFSET, limit, offset), pos(org));
        }
        if (offset > 0 && limit == LimitElement.NO_LIMIT.getLimit()) {
            // OFFSET without LIMIT (Spark 3.4 and later) keeps every row after the first n. The StarRocks plan has no
            // "no limit" with an offset: LIMIT -1 marks no limit, so the offset was dropped and every row returned
            // (sr-fork-review B P0-3). A finite limit that no table reaches keeps the offset in the plan. It is far
            // below Long.MAX_VALUE because the optimizer adds limits and offsets (SplitLimitRule, SplitTopNRule,
            // MergeLimitWithLimitRule add a nested limit to the offsets of the outer queries); no step of the
            // backend reserves memory by the limit (the TopN keeps min(limit, rows) rows).
            limit = OFFSET_ONLY_LIMIT;
        }
        return present ? new LimitElement(offset, limit, pos(org)) : null;
    }

    /**
     * The value of a LIMIT, OFFSET or TABLESAMPLE (n ROWS): an INT literal that is not negative, as Spark's
     * CheckAnalysis requires (TABLESAMPLE (n ROWS) is a Limit there, so its errors name the limit expression). A
     * BIGINT, SMALLINT or TINYINT literal (2147483648, 1L, 1S, 1Y) is the DATA_TYPE error; an expression that is not
     * an integer literal stays unsupported (Spark folds 2 + 3, raises an error for the others).
     *
     * @param clause the clause named by the unsupported error
     * @param name   the expression named by the Spark error: limit or offset
     */
    private long limitLikeValue(SparkSqlBaseParser.ExpressionContext ctx, String clause, String name) {
        Expr expr = root.visit(ctx, Expr.class);
        if (expr instanceof LiteralExpr && ((LiteralExpr) expr).getType().isIntegerType()) {
            LiteralExpr literal = (LiteralExpr) expr;
            long value = literal.getLongValue();
            if (!literal.getType().isInt()) {
                String type = literal.getType().isBigint() ? "BIGINT"
                        : literal.getType().isSmallint() ? "SMALLINT"
                        : literal.getType().isTinyint() ? "TINYINT" : literal.getType().toSql();
                throw new SemanticException(String.format(LIMIT_LIKE_DATA_TYPE, value, name, type), pos(ctx));
            }
            if (value < 0) {
                throw new SemanticException(String.format(LIMIT_LIKE_IS_NEGATIVE, value, name, value), pos(ctx));
            }
            return value;
        }
        throw unsupported(clause + " with a non-literal value");
    }

    private QueryRelation wrapInSelectStar(QueryRelation inner) {
        SubqueryRelation subquery = new SubqueryRelation(new QueryStatement(inner));
        subquery.setAlias(new TableName(null, nextGeneratedAlias()));
        List<SelectListItem> items = new ArrayList<>();
        items.add(new SelectListItem((TableName) null, NodePosition.ZERO, new ArrayList<>()));
        return new SelectRelation(new SelectList(items, false), subquery, null, null, null);
    }

    private String nextGeneratedAlias() {
        return nextGeneratedAlias("__spark_subquery_");
    }

    private String nextGeneratedAlias(String prefix) {
        return prefix + generatedAliasId++;
    }

    @Override
    public ParseNode visitSubquery(SparkSqlBaseParser.SubqueryContext ctx) {
        return root.visit(ctx.query(), QueryRelation.class);
    }

    @Override
    public ParseNode visitSetOperation(SparkSqlBaseParser.SetOperationContext ctx) {
        QueryRelation left = root.visit(ctx.left, QueryRelation.class);
        QueryRelation right = root.visit(ctx.right, QueryRelation.class);
        // batch 31 P31-18: an operand with its own WITH ((WITH cte AS (...) SELECT ...) UNION ALL (...)) keeps its
        // CTEs only as a subquery: the StarRocks analyzer reads the WITH of a set operation, not of its operands
        // ("Unknown table cte", cte.sql:39 of 3.5.2 and 4.2.0)
        if (left.hasWithClause()) {
            left = wrapInSelectStar(left);
        }
        if (right.hasWithClause()) {
            right = wrapInSelectStar(right);
        }
        boolean distinct = ctx.setQuantifier() == null || ctx.setQuantifier().ALL() == null;
        SetQualifier qualifier = distinct ? SetQualifier.DISTINCT : SetQualifier.ALL;
        NodePosition pos = pos(ctx);
        // a left operand with its own ORDER BY/LIMIT/WITH is a parenthesized query and must not be merged
        boolean mergeable = !left.hasOrderByClause() && !left.hasLimit() && !left.hasWithClause();
        switch (ctx.operator.getType()) {
            case com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer.UNION:
                if (mergeable && left instanceof UnionRelation && ((UnionRelation) left).getQualifier() == qualifier) {
                    ((UnionRelation) left).addRelation(right);
                    return left;
                }
                return new UnionRelation(new ArrayList<>(List.of(left, right)), qualifier, pos);
            case com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer.INTERSECT:
                if (mergeable && left instanceof IntersectRelation
                        && ((IntersectRelation) left).getQualifier() == qualifier) {
                    ((IntersectRelation) left).addRelation(right);
                    return left;
                }
                return new IntersectRelation(new ArrayList<>(List.of(left, right)), qualifier, pos);
            default:
                // EXCEPT and MINUS
                if (mergeable && left instanceof ExceptRelation
                        && ((ExceptRelation) left).getQualifier() == qualifier) {
                    ((ExceptRelation) left).addRelation(right);
                    return left;
                }
                return new ExceptRelation(new ArrayList<>(List.of(left, right)), qualifier, pos);
        }
    }

    @Override
    public ParseNode visitTransformQuerySpecification(SparkSqlBaseParser.TransformQuerySpecificationContext ctx) {
        throw unsupported("TRANSFORM ... USING");
    }

    @Override
    public ParseNode visitRegularQuerySpecification(SparkSqlBaseParser.RegularQuerySpecificationContext ctx) {
        SparkSqlBaseParser.AggregationClauseContext aggregation = ctx.aggregationClause();
        root.pushAggregationScope(aggregation, isGlobalAggregate(aggregation));
        try {
            return buildRegularQuerySpecification(ctx);
        } finally {
            root.popAggregationScope();
        }
    }

    /**
     * Spark 4.2 plans {@code GROUP BY GROUPING SETS (())} as a global aggregate (one row even for an empty input),
     * Spark 3.5 as a grouping set that gives no row for an empty input.
     */
    private static boolean isGlobalAggregate(SparkSqlBaseParser.AggregationClauseContext aggregation) {
        return SparkSemantics.current().isV42() && SparkGroupingClauses.isSingleEmptyGroupingSet(aggregation);
    }

    private ParseNode buildRegularQuerySpecification(SparkSqlBaseParser.RegularQuerySpecificationContext ctx) {
        SparkSqlBaseParser.SelectClauseContext select = ctx.selectClause();
        boolean distinct = select.setQuantifier() != null && select.setQuantifier().DISTINCT() != null;

        Relation from;
        if (ctx.fromClause() == null) {
            if (!ctx.lateralView().isEmpty()) {
                throw unsupported("LATERAL VIEW without FROM");
            }
            from = ValuesRelation.newDualRelation();
        } else {
            from = buildFrom(ctx.fromClause());
        }
        for (SparkSqlBaseParser.LateralViewContext lateralView : ctx.lateralView()) {
            from = buildLateralView(from, lateralView);
        }

        List<SelectListItem> items = new ArrayList<>();
        boolean hasGenerator = false;
        boolean hasStar = false;
        for (SparkSqlBaseParser.NamedExpressionContext named : select.namedExpressionSeq().namedExpression()) {
            SparkSqlBaseParser.FunctionCallContext generator = asGenerator(named);
            if (generator == null) {
                hasStar |= isUnqualifiedStar(named);
                items.add(buildSelectItem(named));
                continue;
            }
            if (hasGenerator) {
                throw unsupported("more than one generator in the SELECT list");
            }
            hasGenerator = true;
            // the generator becomes a lateral view, and its columns are selected where the generator was
            String alias = nextGeneratedAlias("__spark_generator_");
            from = buildSelectGenerator(from, generator, named, alias);
            items.add(new SparkLateralAliases.GeneratorItem(new TableName(null, alias),
                    named.name == null ? null : SparkParserUtils.identifier(named.name), pos(named)));
        }
        if (hasGenerator && hasStar) {
            throw unsupported("* together with a generator in the SELECT list");
        }
        applyJoinHints(from, select.hints);
        List<Expr> hintColumns = repartitionHintColumns(select.hints);

        Expr where = ctx.whereClause() == null ? null
                : root.visit(ctx.whereClause().booleanExpression(), Expr.class);
        GroupByClause groupBy = ctx.aggregationClause() == null ? null
                : buildGroupBy(ctx.aggregationClause(), items);
        Expr having = ctx.havingClause() == null ? null
                : havingCondition(root.visit(ctx.havingClause().booleanExpression(), Expr.class));
        if (hasGenerator && (SparkStarCall.isIn(where) || items.stream().anyMatch(i -> SparkStarCall.isIn(i.getExpr())))) {
            // batch 33 P31-103: the columns of the generator would be among those of the star
            throw unsupported("* as a function argument together with a generator in the SELECT list");
        }
        // batch 33 P31-102: HAVING without GROUP BY is a global aggregate; without FROM and WHERE there is one row to
        // begin with, and with an aggregate function the block is one already
        if (having != null && groupBy == null && (ctx.fromClause() != null || where != null)
                && !SparkGroupingClauses.hasAggregate(having)
                && items.stream().noneMatch(i -> SparkGroupingClauses.hasAggregate(i.getExpr()))) {
            if (hasGenerator) {
                throw unsupported("HAVING without GROUP BY together with a generator in the SELECT list");
            }
            having = SparkGroupingClauses.havingOfGlobalAggregate(having);
            // one row at most, and StarRocks takes no DISTINCT next to an aggregate without GROUP BY
            distinct = false;
        }
        // batch 33 P31-105: empty grouping sets are an aggregate as well, also without an aggregate function
        boolean oneRow = false;
        if ((isGlobalAggregate(ctx.aggregationClause()) || SparkGroupingClauses.hasOnlyEmptySets(groupBy))
                && !SparkGroupingClauses.hasAggregate(having)
                && items.stream().noneMatch(i -> SparkGroupingClauses.hasAggregate(i.getExpr()))) {
            if (hasGenerator) {
                throw unsupported("GROUPING SETS (()) together with a generator in the SELECT list");
            }
            if (distinct && groupBy != null && groupBy.getGroupingSetList().size() > 1) {
                if (items.stream().anyMatch(i -> i.getExpr() != null && i.getExpr().contains(AnalyticExpr.class))) {
                    throw unsupported("SELECT DISTINCT of a window function with GROUPING SETS ((), ())");
                }
                // every empty set gives the same row, DISTINCT leaves one of them
                groupBy = new GroupByClause(List.of(new ArrayList<Expr>()), GroupByClause.GroupingType.GROUPING_SETS,
                        groupBy.getPos());
            }
            distinct = false;
            oneRow = having == null && groupBy == null;
            having = SparkGroupingClauses.havingOfGlobalAggregate(having);
        }
        if (having != null && SparkGroupingClauses.isOnlyEmptyGroupingSets(ctx.aggregationClause())) {
            SparkGroupingClauses.markHavingOfEmptySets(having, SparkSemantics.current().isV42());
        }
        SelectRelation relation =
                new SelectRelation(new SelectList(items, distinct), from, where, groupBy, having, pos(ctx));
        if (oneRow) {
            SparkGroupingClauses.markOneRow(relation);
        }
        SparkDroppedClauses.attach(relation, hintColumns);
        return relation;
    }

    /** Whether the FROM tree holds an unaliased table of that name (P31-17). */
    private static boolean hasUnaliasedTable(Relation relation, String name) {
        if (relation instanceof TableRelation table) {
            return relation.getAlias() == null && table.getName().toString().equalsIgnoreCase(name);
        }
        if (relation instanceof JoinRelation join) {
            return hasUnaliasedTable(join.getLeft(), name) || hasUnaliasedTable(join.getRight(), name);
        }
        return false;
    }

    /**
     * Batch 31 (audit-b31-fix4.md, P31-16): Spark accepts a numeric HAVING condition and keeps the groups where it is
     * not zero ({@code HAVING SUM(v) + 1}, {@code HAVING SUM(v)}; having.sql of 4.2.0, measured on 3.5.2 and 4.2.0 with
     * and without ANSI); StarRocks raised "HAVING clause must evaluate to a boolean". A condition whose root is an
     * arithmetic or a function call is cast to BOOLEAN (a no-op for a BOOLEAN value); a predicate, which may hold a
     * subquery, is left as it is. A grouped column ({@code HAVING k}) stays an error, as in Spark
     * (DATATYPE_MISMATCH.FILTER_NOT_BOOLEAN). Known gap: a numeric function of grouped columns only
     * ({@code HAVING abs(k)}) is accepted here and an error in Spark.
     */
    private static Expr havingCondition(Expr having) {
        if (having instanceof ArithmeticExpr || having instanceof FunctionCallExpr) {
            return new CastExpr(new TypeDef(BooleanType.BOOLEAN), having, having.getPos());
        }
        return having;
    }

    private static boolean isUnqualifiedStar(SparkSqlBaseParser.NamedExpressionContext ctx) {
        ParseTree inner = SparkParserUtils.unwrapSingleChild(ctx.expression());
        return inner instanceof SparkSqlBaseParser.StarContext
                && ((SparkSqlBaseParser.StarContext) inner).qualifiedName() == null;
    }

    // ------------------------------------------- generators ----------------------------------------------------

    /**
     * A generator is built for LATERAL VIEW or for a generator in the SELECT list: a table function plus the
     * information whether rows without output are kept (outer).
     */
    private static final class Generator {
        private final TableFunctionRelation function;
        private final boolean outer;

        private Generator(TableFunctionRelation function, boolean outer) {
            this.function = function;
            this.outer = outer;
        }
    }

    private Relation buildLateralView(Relation left, SparkSqlBaseParser.LateralViewContext ctx) {
        List<Expr> args = new ArrayList<>();
        for (SparkSqlBaseParser.ExpressionContext arg : ctx.expression()) {
            args.add(root.visit(arg, Expr.class));
        }
        List<String> columns = null;
        if (!ctx.colName.isEmpty()) {
            columns = new ArrayList<>();
            for (SparkSqlBaseParser.IdentifierContext column : ctx.colName) {
                columns.add(SparkParserUtils.identifier(column));
            }
        }
        List<String> nameParts = new ArrayList<>();
        for (SparkSqlBaseParser.IdentifierContext part : ctx.qualifiedName().identifier()) {
            nameParts.add(SparkParserUtils.identifier(part));
        }
        String name = String.join(".", nameParts).toLowerCase(Locale.ROOT);
        Generator generator = buildGenerator(name, args, columns, pos(ctx));
        generator.function.setAlias(new TableName(null, SparkParserUtils.identifier(ctx.tblName)));
        return lateralJoin(left, generator, ctx.OUTER() != null, pos(ctx));
    }

    /**
     * A generator in the SELECT list: {@code SELECT explode(a) AS x, b FROM t} is the same as
     * {@code SELECT x, b FROM t LATERAL VIEW explode(a) alias AS x}.
     */
    private Relation buildSelectGenerator(Relation left, SparkSqlBaseParser.FunctionCallContext call,
                                          SparkSqlBaseParser.NamedExpressionContext named, String alias) {
        List<Expr> args = new ArrayList<>();
        for (SparkSqlBaseParser.FunctionArgumentContext arg : call.argument) {
            if (arg.expression() == null) {
                throw unsupported("named argument of a generator");
            }
            args.add(root.visit(arg.expression(), Expr.class));
        }
        if (args.stream().anyMatch(SparkStarCall::isIn)) {
            // the generator is part of the FROM clause here, whose expressions take no star
            throw unsupported("* in an argument of a generator in the SELECT list");
        }
        List<String> columns = null;
        if (named.name != null) {
            columns = List.of(SparkParserUtils.identifier(named.name));
        } else if (named.identifierList() != null) {
            columns = SparkParserUtils.identifierSeq(named.identifierList());
        }
        Generator generator = buildGenerator(generatorName(call), args, columns, pos(call));
        generator.function.setAlias(new TableName(null, alias));
        return lateralJoin(left, generator, false, pos(named));
    }

    private static Relation lateralJoin(Relation left, Generator generator, boolean outerKeyword, NodePosition pos) {
        if (generator.outer || outerKeyword) {
            // supported by the analyzer for unnest only, and only as ON true
            return new JoinRelation(JoinOperator.LEFT_OUTER_JOIN, left, generator.function, new BoolLiteral(true),
                    true, pos);
        }
        return new JoinRelation(JoinOperator.CROSS_JOIN, left, generator.function, null, true, pos);
    }

    private static String generatorName(SparkSqlBaseParser.FunctionCallContext ctx) {
        SparkSqlBaseParser.FunctionNameContext name = ctx.functionName();
        if (name.qualifiedName() == null || name.qualifiedName().identifier().size() != 1) {
            return null;
        }
        return SparkParserUtils.identifier(name.qualifiedName().identifier(0)).toLowerCase(Locale.ROOT);
    }

    /**
     * The function call of a select item when it is a generator, otherwise null.
     */
    private static SparkSqlBaseParser.FunctionCallContext asGenerator(SparkSqlBaseParser.NamedExpressionContext ctx) {
        ParseTree inner = SparkParserUtils.unwrapSingleChild(ctx.expression());
        if (!(inner instanceof SparkSqlBaseParser.FunctionCallContext)) {
            return null;
        }
        SparkSqlBaseParser.FunctionCallContext call = (SparkSqlBaseParser.FunctionCallContext) inner;
        String name = generatorName(call);
        if (name == null || !GENERATORS.contains(name) || call.windowSpec() != null || call.where != null) {
            return null;
        }
        return call;
    }

    /**
     * Translates a Spark generator to a table function over {@code unnest}. Everything but explode and posexplode
     * is built from arrays of the values, so that unnest of several arrays yields them as columns:
     * <ul>
     *   <li>json_tuple(js, 'a', 'b'): unnest([get_json_string(js, '$.a')], [get_json_string(js, '$.b')])</li>
     *   <li>stack(n, v1, ..., vk): unnest([v1, v3, ...], [v2, v4, ...]) with one array per output column, padded
     *   with NULL</li>
     * </ul>
     */
    private Generator buildGenerator(String name, List<Expr> args, List<String> columnNames, NodePosition pos) {
        if (name == null || !GENERATORS.contains(name)) {
            throw unsupported("generator " + name);
        }
        TableFunctionRelation function;
        boolean outer = name.endsWith("_outer");
        switch (name) {
            case "explode":
            case "explode_outer":
            case "posexplode":
            case "posexplode_outer":
                if (args.size() != 1) {
                    throw new ParsingException(name + " expects exactly one argument", pos);
                }
                function = new TableFunctionRelation(FunctionSet.UNNEST, new FunctionParams(false, args), pos);
                function.setSparkGenerator(name.startsWith("pos") ? TableFunctionRelation.SparkGenerator.POSEXPLODE
                        : TableFunctionRelation.SparkGenerator.EXPLODE);
                function.setColumnOutputNames(columnNames);
                break;
            case "json_tuple":
                function = buildJsonTuple(args, columnNames, pos);
                break;
            default:
                function = buildStack(args, columnNames, pos);
                break;
        }
        return new Generator(function, outer);
    }

    private TableFunctionRelation buildJsonTuple(List<Expr> args, List<String> columnNames, NodePosition pos) {
        if (args.size() < 2) {
            throw new ParsingException("json_tuple requires at least two arguments", pos);
        }
        List<Expr> arrays = new ArrayList<>();
        List<String> defaultNames = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            Expr key = args.get(i);
            if (!(key instanceof StringLiteral) || !JSON_KEY.matcher(((StringLiteral) key).getValue()).matches()) {
                throw unsupported("json_tuple with a field name that is not a simple string literal");
            }
            Expr json = i == 1 ? args.get(0) : args.get(0).clone();
            Expr value = new FunctionCallExpr("get_json_string", new ArrayList<>(List.of(json,
                    new StringLiteral("$." + ((StringLiteral) key).getValue()))), pos);
            arrays.add(new ArrayExpr(null, new ArrayList<>(List.of(value)), pos));
            defaultNames.add("c" + (i - 1));
        }
        TableFunctionRelation function = new TableFunctionRelation(FunctionSet.UNNEST,
                new FunctionParams(false, arrays), pos);
        function.setColumnOutputNames(columnNames != null ? columnNames : defaultNames);
        return function;
    }

    private TableFunctionRelation buildStack(List<Expr> args, List<String> columnNames, NodePosition pos) {
        if (args.size() < 2 || !(args.get(0) instanceof IntLiteral) || ((IntLiteral) args.get(0)).getValue() < 1) {
            throw unsupported("stack without a constant positive row count and at least one value");
        }
        int rows = (int) ((IntLiteral) args.get(0)).getValue();
        int values = args.size() - 1;
        int columns = (values + rows - 1) / rows;
        List<Expr> arrays = new ArrayList<>();
        List<String> defaultNames = new ArrayList<>();
        for (int column = 0; column < columns; column++) {
            List<Expr> items = new ArrayList<>();
            for (int row = 0; row < rows; row++) {
                int index = row * columns + column;
                items.add(index < values ? args.get(index + 1) : new NullLiteral(pos));
            }
            arrays.add(new ArrayExpr(null, items, pos));
            defaultNames.add("col" + column);
        }
        TableFunctionRelation function = new TableFunctionRelation(FunctionSet.UNNEST,
                new FunctionParams(false, arrays), pos);
        function.setColumnOutputNames(columnNames != null ? columnNames : defaultNames);
        return function;
    }

    // ----------------------------------------------- hints -----------------------------------------------------

    /**
     * BROADCAST / BROADCASTJOIN / MAPJOIN (table) and SHUFFLE_HASH (table) become the join hint of the join that
     * has the table as its right input. Hints change the plan, never the result, so everything that cannot be
     * expressed (the table is the left input, the join type does not allow it, MERGE, REPARTITION, COALESCE, ...)
     * is ignored.
     */
    private void applyJoinHints(Relation from, List<SparkSqlBaseParser.HintContext> hints) {
        for (SparkSqlBaseParser.HintContext hint : hints) {
            for (SparkSqlBaseParser.HintStatementContext statement : hint.hintStatements) {
                String name = SparkParserUtils.identifier(statement.hintName).toUpperCase(Locale.ROOT);
                String joinHint;
                switch (name) {
                    case "BROADCAST":
                    case "BROADCASTJOIN":
                    case "MAPJOIN":
                        joinHint = "BROADCAST";
                        break;
                    case "SHUFFLE_HASH":
                        joinHint = "SHUFFLE";
                        break;
                    default:
                        continue;
                }
                for (SparkSqlBaseParser.PrimaryExpressionContext parameter : statement.parameters) {
                    String text = parameter.getText().toLowerCase(Locale.ROOT);
                    applyJoinHint(from, text.substring(text.lastIndexOf('.') + 1).replace("`", ""), joinHint);
                }
            }
        }
    }

    /**
     * REPARTITION, COALESCE, REPARTITION_BY_RANGE and REBALANCE change only the partitioning and are not planned, but
     * Spark checks their parameters (ResolveHints.ResolveCoalesceHints, 3.5.2 and 4.2.0): an optional INT partition
     * number first, which must be positive (Repartition / RepartitionByExpression require it), then column names only;
     * COALESCE takes the number alone. The columns are returned to be analyzed and discarded (SparkDroppedClauses,
     * batch 27 Z11). Spark 4.2 reads a string parameter as a column name.
     */
    private List<Expr> repartitionHintColumns(List<SparkSqlBaseParser.HintContext> hints) {
        List<Expr> columns = new ArrayList<>();
        boolean v42 = SparkSemantics.current().isV42();
        for (SparkSqlBaseParser.HintContext hint : hints) {
            for (SparkSqlBaseParser.HintStatementContext statement : hint.hintStatements) {
                String name = SparkParserUtils.identifier(statement.hintName).toUpperCase(Locale.ROOT);
                if (!REPARTITION_HINTS.contains(name)) {
                    continue;
                }
                List<Expr> parameters = new ArrayList<>();
                for (SparkSqlBaseParser.PrimaryExpressionContext parameter : statement.parameters) {
                    parameters.add(root.visit(parameter, Expr.class));
                }
                int first = 0;
                if (!parameters.isEmpty() && parameters.get(0) instanceof IntLiteral
                        && parameters.get(0).getType().isInt()) {
                    long partitions = ((IntLiteral) parameters.get(0)).getLongValue();
                    if (partitions <= 0) {
                        throw new SemanticException("requirement failed: Number of partitions (" + partitions
                                + ") must be positive.", pos(statement));
                    }
                    first = 1;
                }
                if (name.equals("COALESCE")) {
                    if (first == 0 || parameters.size() != 1) {
                        throw new SemanticException(name + " Hint expects a partition number as a parameter.",
                                pos(statement));
                    }
                    continue;
                }
                List<String> invalid = new ArrayList<>();
                for (int i = first; i < parameters.size(); i++) {
                    Expr parameter = parameters.get(i);
                    if (parameter instanceof SlotRef) {
                        columns.add(parameter);
                    } else if (v42 && parameter instanceof StringLiteral) {
                        columns.add(new SlotRef(null, ((StringLiteral) parameter).getValue()));
                    } else {
                        String text = parameter instanceof LiteralExpr ? ((LiteralExpr) parameter).getStringValue()
                                : SparkParserUtils.originalText(statement.parameters.get(i));
                        invalid.add(v42 ? "\"" + text + "\"" : text);
                    }
                }
                if (!invalid.isEmpty()) {
                    throw new SemanticException(name + (v42
                            ? " Hint parameters should include an optional integral partitionNum and/or columns, but "
                            + String.join(", ", invalid) + " can not be recognized as either partitionNum or columns."
                            : " Hint parameter should include columns, but " + String.join(", ", invalid) + " found."),
                            pos(statement));
                }
            }
        }
        return columns;
    }

    private void applyJoinHint(Relation relation, String tableName, String joinHint) {
        if (!(relation instanceof JoinRelation)) {
            return;
        }
        JoinRelation join = (JoinRelation) relation;
        if (join.getJoinHint().isEmpty() && tableName.equals(resolveName(join.getRight()))
                && joinAllowsHint(join, joinHint)) {
            join.setJoinHint(joinHint);
        }
        applyJoinHint(join.getLeft(), tableName, joinHint);
    }

    private static String resolveName(Relation relation) {
        if (relation instanceof TableRelation) {
            TableRelation table = (TableRelation) relation;
            return (table.getAlias() != null ? table.getAlias().getTbl() : table.getName().getTbl())
                    .toLowerCase(Locale.ROOT);
        }
        if (relation instanceof SubqueryRelation && relation.getAlias() != null) {
            return relation.getAlias().getTbl().toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private static boolean joinAllowsHint(JoinRelation join, String joinHint) {
        JoinOperator op = join.getJoinOp();
        if (joinHint.equals("BROADCAST")) {
            return op != JoinOperator.RIGHT_OUTER_JOIN && op != JoinOperator.FULL_OUTER_JOIN
                    && op != JoinOperator.RIGHT_SEMI_JOIN && op != JoinOperator.RIGHT_ANTI_JOIN;
        }
        return op != JoinOperator.CROSS_JOIN && (join.getOnPredicate() != null || join.getUsingColNames() != null);
    }

    private SelectListItem buildSelectItem(SparkSqlBaseParser.NamedExpressionContext ctx) {
        if (ctx.identifierList() != null) {
            throw unsupported("multiple aliases in SELECT list");
        }
        ParseTree inner = SparkParserUtils.unwrapSingleChild(ctx.expression());
        if (inner instanceof SparkSqlBaseParser.StarContext) {
            SparkSqlBaseParser.StarContext star = (SparkSqlBaseParser.StarContext) inner;
            if (ctx.name != null) {
                throw unsupported("alias of *");
            }
            TableName table = null;
            if (star.qualifiedName() != null) {
                List<String> parts = new ArrayList<>();
                for (SparkSqlBaseParser.IdentifierContext id : star.qualifiedName().identifier()) {
                    parts.add(SparkParserUtils.identifier(id));
                }
                table = toTableName(parts, pos(star));
            }
            return new SelectListItem(table, pos(ctx), new ArrayList<>());
        }
        Expr expr = root.visit(ctx.expression(), Expr.class);
        if (ctx.name == null) {
            // Spark derives the column name of an unaliased item from the parse tree, not from the translated AST
            // a bare current_date/current_user/... is named after the column or after the function, which the
            // analyzer decides (SelectAnalyzer)
            boolean userOrColumn = expr instanceof SlotRef && ((SlotRef) expr).getSparkFallback() != null;
            SelectListItem item = new SelectListItem(expr, null,
                    userOrColumn ? null : SparkOutputNaming.getOutputName(ctx.expression()), pos(ctx));
            if (expr instanceof ArithmeticExpr) {
                // date + n and n + date are date_add in Spark, and named so, which only the analysis can tell
                item.setOutputNameOperands(SparkOutputNaming.getAdditiveOperands(ctx.expression()));
            }
            item.setSparkGeneratedAlias(generatesAlias(ctx.expression()));
            return item;
        }
        return new SelectListItem(expr, SparkParserUtils.identifier(ctx.name), pos(ctx));
    }

    /**
     * Batch 23: whether Spark names the unaliased item with a generated alias (ResolveAliases marks it
     * {@code __autoGeneratedAlias}), which CREATE VIEW rejects as CREATE_PERMANENT_VIEW_WITHOUT_ALIAS
     * (SparkViewAliases). Measured on Spark 3.5.2 and 4.2.0 (audit-b23.md): a column, a qualified column or a field of
     * a struct ({@code t.id}, {@code s.a}), a subscript ({@code m['k']}, {@code arr[0]}), a literal and a CAST of a
     * column keep a name of their own; anything else, a CAST of another expression included, is generated. A bare
     * {@code current_date} / {@code current_user} is marked generated (the function's name) and only the analysis
     * knows whether it is a column of the query (SparkViewAliases). A CAST of a struct field
     * ({@code cast(s.a as string)}) is generated in Spark, but the parser cannot tell it from a CAST of a qualified
     * column ({@code cast(t.id as string)}): both count as a column here.
     */
    private static boolean generatesAlias(SparkSqlBaseParser.ExpressionContext expression) {
        ParseTree inner = primary(expression);
        if (isNamed(inner) || inner instanceof SparkSqlBaseParser.SubscriptContext
                || inner instanceof SparkSqlBaseParser.ConstantDefaultContext) {
            return false;
        }
        if (inner instanceof SparkSqlBaseParser.CastContext) {
            return !isNamed(primary(((SparkSqlBaseParser.CastContext) inner).expression()));
        }
        if (inner instanceof SparkSqlBaseParser.CastByColonContext) {
            return !isNamed(primary(((SparkSqlBaseParser.CastByColonContext) inner).primaryExpression()));
        }
        if (inner instanceof SparkSqlBaseParser.FunctionCallContext
                && SparkOutputNaming.isCastAlias((SparkSqlBaseParser.FunctionCallContext) inner)) {
            // batch 31 P31-1: a cast alias is a Cast: double(c) keeps the name c, float(1.0) is generated
            return !isNamed(primary(((SparkSqlBaseParser.FunctionCallContext) inner).argument.get(0).expression()));
        }
        return true;
    }

    private static boolean isNamed(ParseTree tree) {
        return tree instanceof SparkSqlBaseParser.ColumnReferenceContext
                || tree instanceof SparkSqlBaseParser.DereferenceContext;
    }

    /**
     * The primary expression an item is made of: the single-child rule chain (expression, predicated,
     * valueExpressionDefault, ...) and parentheses are skipped, and the walk stops at the first alternative that
     * decides the name. SparkParserUtils#unwrapSingleChild would walk on into the identifier of a column reference
     * (columnReference has the single child identifier), so it cannot be used here.
     */
    private static ParseTree primary(ParseTree tree) {
        ParseTree current = tree;
        while (true) {
            if (current instanceof SparkSqlBaseParser.ParenthesizedExpressionContext) {
                current = ((SparkSqlBaseParser.ParenthesizedExpressionContext) current).expression();
                continue;
            }
            if (isNamed(current) || current instanceof SparkSqlBaseParser.SubscriptContext
                    || current instanceof SparkSqlBaseParser.ConstantDefaultContext
                    || current instanceof SparkSqlBaseParser.CurrentLikeContext
                    || current instanceof SparkSqlBaseParser.CastContext
                    || current instanceof SparkSqlBaseParser.CastByColonContext) {
                return current;
            }
            if (current.getChildCount() == 1 && current.getChild(0) instanceof ParserRuleContext) {
                current = current.getChild(0);
                continue;
            }
            return current;
        }
    }

    // ---------------------------------------------- group by ---------------------------------------------------

    private GroupByClause buildGroupBy(SparkSqlBaseParser.AggregationClauseContext ctx, List<SelectListItem> items) {
        if (isGlobalAggregate(ctx)) {
            // an aggregate without GROUP BY; grouping_id() was replaced by the constant 0 where it was built
            return null;
        }
        NodePosition pos = pos(ctx);
        if (!ctx.groupingExpressionsWithGroupingAnalytics.isEmpty()) {
            List<SparkSqlBaseParser.GroupByClauseContext> elements = ctx.groupingExpressionsWithGroupingAnalytics;
            boolean hasAnalytics = elements.stream().anyMatch(e -> e.groupingAnalytics() != null);
            if (!hasAnalytics) {
                ArrayList<Expr> exprs = new ArrayList<>();
                for (SparkSqlBaseParser.GroupByClauseContext element : elements) {
                    exprs.add(notAnOrdinal(root.visit(element.expression(), Expr.class)));
                }
                return new GroupByClause(exprs, GroupByClause.GroupingType.GROUP_BY, pos);
            }
            if (elements.size() > 1) {
                throw unsupported("GROUP BY combining plain expressions with ROLLUP/CUBE/GROUPING SETS");
            }
            return buildGroupingAnalytics(elements.get(0).groupingAnalytics(), items, pos);
        }

        ArrayList<Expr> exprs = new ArrayList<>();
        for (SparkSqlBaseParser.ExpressionContext expr : ctx.groupingExpressions) {
            Expr built = root.visit(expr, Expr.class);
            exprs.add(ctx.kind == null ? notAnOrdinal(built) : groupingPosition(built, items));
        }
        if (ctx.kind == null) {
            return new GroupByClause(exprs, GroupByClause.GroupingType.GROUP_BY, pos);
        }
        switch (ctx.kind.getType()) {
            case com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer.ROLLUP:
                return new GroupByClause(exprs, GroupByClause.GroupingType.ROLLUP, pos);
            case com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer.CUBE:
                return new GroupByClause(exprs, GroupByClause.GroupingType.CUBE, pos);
            default:
                // GROUP BY a, b GROUPING SETS ((a), (b)): the sets are what matters
                List<ArrayList<Expr>> sets = new ArrayList<>();
                for (SparkSqlBaseParser.GroupingSetContext set : ctx.groupingSet()) {
                    sets.add(groupingSetExprs(set, items));
                }
                SparkGroupingClauses.unifyCommutative(sets);
                return new GroupByClause(sets, GroupByClause.GroupingType.GROUPING_SETS, pos);
        }
    }

    private GroupByClause buildGroupingAnalytics(SparkSqlBaseParser.GroupingAnalyticsContext ctx,
                                                 List<SelectListItem> items, NodePosition pos) {
        if (ctx.ROLLUP() != null || ctx.CUBE() != null) {
            ArrayList<Expr> exprs = new ArrayList<>();
            for (SparkSqlBaseParser.GroupingSetContext set : ctx.groupingSet()) {
                ArrayList<Expr> setExprs = groupingSetExprs(set, items);
                if (setExprs.size() != 1) {
                    throw unsupported("composite column in ROLLUP/CUBE");
                }
                exprs.add(setExprs.get(0));
            }
            SparkGroupingClauses.unifyCommutative(List.of(exprs));
            return new GroupByClause(exprs,
                    ctx.ROLLUP() != null ? GroupByClause.GroupingType.ROLLUP : GroupByClause.GroupingType.CUBE, pos);
        }
        List<ArrayList<Expr>> sets = new ArrayList<>();
        for (SparkSqlBaseParser.GroupingElementContext element : ctx.groupingElement()) {
            if (element.groupingSet() == null) {
                throw unsupported("nested ROLLUP/CUBE in GROUPING SETS");
            }
            sets.add(groupingSetExprs(element.groupingSet(), items));
        }
        SparkGroupingClauses.unifyCommutative(sets);
        return new GroupByClause(sets, GroupByClause.GroupingType.GROUPING_SETS, pos);
    }

    private ArrayList<Expr> groupingSetExprs(SparkSqlBaseParser.GroupingSetContext ctx, List<SelectListItem> items) {
        ArrayList<Expr> exprs = new ArrayList<>();
        for (SparkSqlBaseParser.ExpressionContext expr : ctx.expression()) {
            exprs.add(groupingPosition(root.visit(expr, Expr.class), items));
        }
        return exprs;
    }

    /**
     * An INT literal in ROLLUP, CUBE, GROUPING SETS or GROUP BY ... WITH ROLLUP/CUBE is a position of the select list
     * in Spark, like in a plain GROUP BY (SubstituteUnresolvedOrdinals substitutes the children of BaseGroupingSets,
     * ResolveOrdinalInOrderByAndGroupBy resolves them, 3.5.2 and 4.2.0). The StarRocks analyzer resolves positions
     * only in a plain GROUP BY and took them as constants here, which grouped by nothing (batch 27 Z8). The position is
     * replaced by a copy of the select item; a select item that is itself an INT literal stays a constant, as in
     * Spark. A position of a SELECT * cannot be counted here and is unsupported.
     */
    private static Expr groupingPosition(Expr expr, List<SelectListItem> items) {
        if (!(expr instanceof IntLiteral) || !expr.getType().isInt()) {
            return notAnOrdinal(expr);
        }
        long index = ((IntLiteral) expr).getLongValue();
        if (items.stream().anyMatch(SelectListItem::isStar)) {
            throw unsupported("GROUP BY position in ROLLUP/CUBE/GROUPING SETS together with * in the SELECT list");
        }
        if (index < 1 || index > items.size()) {
            throw new SemanticException(String.format(GROUP_BY_POS_OUT_OF_RANGE, index, items.size()), expr.getPos());
        }
        return items.get((int) index - 1).getExpr().clone();
    }

    // ----------------------------------------------- order by --------------------------------------------------

    @Override
    public ParseNode visitSortItem(SparkSqlBaseParser.SortItemContext ctx) {
        boolean asc = ctx.DESC() == null;
        // Spark: NULLS FIRST is the default for ASC and NULLS LAST for DESC
        boolean nullsFirst = ctx.nullOrder == null ? asc : ctx.FIRST() != null;
        return new OrderByElement(notAnOrdinal(root.visit(ctx.expression(), Expr.class)), asc, nullsFirst, pos(ctx));
    }

    /**
     * Only an INT literal is a position in Spark's ORDER BY and GROUP BY (SubstituteUnresolvedOrdinals matches
     * IntegerLiteral); a BIGINT, SMALLINT or TINYINT literal (1L, 1S, 1Y, 2147483648) is a constant there. The
     * StarRocks analyzer takes every integer literal as a position, so such a literal is wrapped in a cast to its own
     * type (batch 27 Z2: ORDER BY 1L, id DESC sorted by the first column, GROUP BY 1L was rejected).
     */
    static Expr notAnOrdinal(Expr expr) {
        if (expr instanceof IntLiteral && !expr.getType().isInt()) {
            return new CastExpr(new TypeDef(expr.getType()), expr, expr.getPos());
        }
        return expr;
    }

    // ----------------------------------------------- from ------------------------------------------------------

    private Relation buildFrom(SparkSqlBaseParser.FromClauseContext ctx) {
        if (ctx.unpivotClause() != null) {
            throw unsupported("UNPIVOT");
        }
        Relation result = null;
        for (SparkSqlBaseParser.RelationContext relation : ctx.relation()) {
            Relation next = root.visit(relation, Relation.class);
            result = result == null ? next : new JoinRelation(null, result, next, null, false);
        }
        for (SparkSqlBaseParser.LateralViewContext lateralView : ctx.lateralView()) {
            result = buildLateralView(result, lateralView);
        }
        if (ctx.pivotClause() != null) {
            result = buildPivot(result, ctx.pivotClause());
        }
        return result;
    }

    /**
     * PIVOT (agg [AS a], ... FOR col IN (value [AS v], ...)) is the StarRocks pivot clause. The values have to be
     * literals.
     */
    private Relation buildPivot(Relation input, SparkSqlBaseParser.PivotClauseContext ctx) {
        List<PivotAggregation> aggregations = new ArrayList<>();
        for (SparkSqlBaseParser.NamedExpressionContext named : ctx.aggregates.namedExpression()) {
            Expr aggregate = root.visit(named.expression(), Expr.class);
            if (!(aggregate instanceof FunctionCallExpr) || named.identifierList() != null) {
                throw unsupported("PIVOT aggregate that is not a function call");
            }
            String alias = named.name == null ? null : SparkParserUtils.identifier(named.name);
            aggregations.add(new PivotAggregation((FunctionCallExpr) aggregate, alias, pos(named)));
        }

        List<SlotRef> columns = new ArrayList<>();
        for (SparkSqlBaseParser.IdentifierContext identifier : ctx.pivotColumn().identifiers) {
            columns.add(new SlotRef(QualifiedName.of(List.of(SparkParserUtils.identifier(identifier)), pos(ctx))));
        }

        List<PivotValue> values = new ArrayList<>();
        for (SparkSqlBaseParser.PivotValueContext value : ctx.pivotValues) {
            List<LiteralExpr> literals = new ArrayList<>();
            ParseTree inner = SparkParserUtils.unwrapSingleChild(value.expression());
            List<SparkSqlBaseParser.ExpressionContext> parts = new ArrayList<>();
            if (inner instanceof SparkSqlBaseParser.RowConstructorContext) {
                for (SparkSqlBaseParser.NamedExpressionContext item
                        : ((SparkSqlBaseParser.RowConstructorContext) inner).namedExpression()) {
                    parts.add(item.expression());
                }
            } else {
                parts.add(value.expression());
            }
            for (SparkSqlBaseParser.ExpressionContext part : parts) {
                Expr literal = root.visit(part, Expr.class);
                if (!(literal instanceof LiteralExpr)) {
                    throw unsupported("PIVOT value that is not a literal");
                }
                literals.add((LiteralExpr) literal);
            }
            String alias = value.identifier() == null ? null : SparkParserUtils.identifier(value.identifier());
            if (alias == null && literals.size() == 1 && literals.get(0) instanceof StringLiteral) {
                // Spark names the column after the string, without quotes
                alias = ((StringLiteral) literals.get(0)).getValue();
            }
            if (literals.size() != columns.size()) {
                throw new ParsingException("The number of PIVOT values does not match the number of PIVOT columns",
                        pos(value));
            }
            values.add(new PivotValue(literals, alias, pos(value)));
        }
        PivotRelation pivot = new PivotRelation(input, aggregations, columns, values, pos(ctx));
        // the PIVOT of a FROM clause and an inner one of a relation are not returned by a visit, which would mark them
        pivot.setDialectContext(SparkSemantics.current());
        return pivot;
    }

    @Override
    public ParseNode visitRelation(SparkSqlBaseParser.RelationContext ctx) {
        if (ctx.LATERAL() != null) {
            throw unsupported("LATERAL");
        }
        Relation left = root.visit(ctx.relationPrimary(), Relation.class);
        for (SparkSqlBaseParser.RelationExtensionContext extension : ctx.relationExtension()) {
            if (extension.pivotClause() != null) {
                left = buildPivot(left, extension.pivotClause());
            } else if (extension.joinRelation() != null) {
                left = buildJoin(left, extension.joinRelation());
            } else {
                throw unsupported("UNPIVOT");
            }
        }
        return left;
    }

    private Relation buildJoin(Relation left, SparkSqlBaseParser.JoinRelationContext ctx) {
        boolean natural = ctx.NATURAL() != null;
        if (ctx.LATERAL() != null) {
            throw unsupported("LATERAL join");
        }
        Relation right = root.visit(ctx.right, Relation.class);
        SparkSqlBaseParser.JoinTypeContext type = ctx.joinType();
        SparkSqlBaseParser.JoinCriteriaContext criteria = ctx.joinCriteria();

        JoinOperator op;
        if (natural && type.CROSS() != null) {
            throw new ParsingException("[INCOMPATIBLE_JOIN_TYPES] The join types NATURAL and CROSS are incompatible.",
                    pos(ctx));
        }
        if (type.CROSS() != null) {
            op = criteria == null ? JoinOperator.CROSS_JOIN : JoinOperator.INNER_JOIN;
        } else if (type.SEMI() != null) {
            op = JoinOperator.LEFT_SEMI_JOIN;
        } else if (type.ANTI() != null) {
            op = JoinOperator.LEFT_ANTI_JOIN;
        } else if (type.LEFT() != null) {
            op = JoinOperator.LEFT_OUTER_JOIN;
        } else if (type.RIGHT() != null) {
            op = JoinOperator.RIGHT_OUTER_JOIN;
        } else if (type.FULL() != null) {
            op = JoinOperator.FULL_OUTER_JOIN;
        } else {
            // plain JOIN / INNER JOIN; without a condition Spark treats it as a cross join
            op = criteria == null && !natural ? JoinOperator.CROSS_JOIN : JoinOperator.INNER_JOIN;
        }

        Expr predicate = null;
        List<String> usingColumns = null;
        if (natural) {
            if (op == JoinOperator.LEFT_SEMI_JOIN || op == JoinOperator.LEFT_ANTI_JOIN) {
                // Spark 3.5.2 and 4.2.0: requirement failed (IllegalArgumentException), no error class
                throw new ParsingException("requirement failed: Unsupported natural join type "
                        + (op == JoinOperator.LEFT_SEMI_JOIN ? "LeftSemi" : "LeftAnti"), pos(ctx));
            }
            // batch 31 P31-5 (Q2): USING the columns both sides have, filled in where the analysis knows them
            usingColumns = new SparkNaturalJoin.Columns();
        } else if (criteria != null) {
            if (criteria.ON() != null) {
                predicate = root.visit(criteria.booleanExpression(), Expr.class);
            } else {
                usingColumns = SparkParserUtils.identifierSeq(criteria.identifierList());
            }
        } else if (op == JoinOperator.LEFT_SEMI_JOIN || op == JoinOperator.LEFT_ANTI_JOIN
                || op == JoinOperator.LEFT_OUTER_JOIN || op == JoinOperator.RIGHT_OUTER_JOIN
                || op == JoinOperator.FULL_OUTER_JOIN) {
            // batch 31 P31-13: Spark joins without a condition as ON TRUE (t1 FULL OUTER JOIN empty_table keeps the
            // rows of t1, t1 LEFT SEMI JOIN t2 is t1 when t2 has a row; join-empty-relation.sql, 3.5.2 and 4.2.0)
            predicate = new BoolLiteral(true);
        }
        if (right instanceof TableRelation table && right.getAlias() == null
                && hasUnaliasedTable(left, table.getName().toString())) {
            // batch 31 P31-17: Spark joins a table with itself without aliases (t JOIN t [JOIN t],
            // join-empty-relation.sql:17,18); StarRocks raised "Not unique table/alias". The right input gets a
            // generated alias, so a qualified reference t.c reads the left input (Spark reports it as ambiguous)
            right.setAlias(new TableName(null, nextGeneratedAlias("__spark_self_join_")));
        }
        JoinRelation join = new JoinRelation(op, left, right, predicate, false, pos(ctx));
        join.setUsingColNames(usingColumns);
        // batch 33 P31-125: a visit marks only the relation it returns, the outermost join of a FROM clause; the USING
        // keys and the names of a NATURAL join are Spark's in an inner join as well
        join.setDialectContext(SparkSemantics.current());
        return join;
    }

    @Override
    public ParseNode visitTableName(SparkSqlBaseParser.TableNameContext ctx) {
        SparkSqlBaseParser.TableAliasContext aliasCtx = ctx.tableAlias();
        if (ctx.identifierReference().multipartIdentifier() == null) {
            throw unsupported("IDENTIFIER(...) table reference");
        }
        List<String> parts = SparkParserUtils.multipartIdentifier(ctx.identifierReference().multipartIdentifier());
        if (parts.size() == 1) {
            // keep the spelling of the CTE definition, the analyzer matches CTE names case-sensitively
            for (Map<String, String> scope : cteScopes) {
                String declared = scope.get(parts.get(0).toLowerCase());
                if (declared != null) {
                    parts = List.of(declared);
                    break;
                }
            }
        }
        // a reference written with a database never resolves to a temporary table (batch 11, D1171)
        NodePosition namePos = SparkTemporaryTables.referencePosition(parts.size(), pos(ctx));
        // spark_catalog is the catalog of the session, it is not a StarRocks catalog name
        parts = catalogs.qualify(parts);
        TableRelation relation = new TableRelation(toTableName(parts, namePos), null, new ArrayList<>(),
                new ArrayList<>(), pos(ctx));
        if (ctx.temporalClause() != null) {
            // the analyzer decides whether the table can time travel and rejects native tables with its own message
            relation.setQueryPeriod(SparkTemporalClause.translate(ctx.temporalClause(), root));
        }
        String alias = aliasCtx.strictIdentifier() == null ? null
                : SparkParserUtils.identifier(aliasCtx.strictIdentifier());
        if (ctx.sample() == null && aliasCtx.identifierList() == null) {
            if (alias != null) {
                relation.setAlias(new TableName(null, alias));
            }
            return relation;
        }
        // TABLESAMPLE or a column alias list: (SELECT * FROM t [LIMIT n]) alias (c1, c2, ...)
        SelectRelation select = selectStar(relation);
        if (ctx.sample() != null) {
            select.setLimit(sampleLimit(ctx.sample()));
        }
        SubqueryRelation subquery = new SubqueryRelation(new QueryStatement(select));
        subquery.setAlias(new TableName(null, alias != null ? alias : parts.get(parts.size() - 1)));
        if (aliasCtx.identifierList() != null) {
            subquery.setColumnOutputNames(SparkParserUtils.identifierSeq(aliasCtx.identifierList()));
        }
        return subquery;
    }

    /**
     * TABLESAMPLE (n ROWS) keeps at most n rows, and n is checked like a LIMIT (batch 27 Z1: -1 was the StarRocks "no
     * limit" and returned every row). The other methods sample randomly and cannot be reproduced.
     */
    private LimitElement sampleLimit(SparkSqlBaseParser.SampleContext ctx) {
        if (!(ctx.sampleMethod() instanceof SparkSqlBaseParser.SampleByRowsContext)) {
            throw unsupported("TABLESAMPLE by PERCENT, BUCKET or bytes");
        }
        SparkSqlBaseParser.SampleByRowsContext rows = (SparkSqlBaseParser.SampleByRowsContext) ctx.sampleMethod();
        return new LimitElement(0, limitLikeValue(rows.expression(), "TABLESAMPLE", "limit"), pos(ctx));
    }

    private static SelectRelation selectStar(Relation from) {
        List<SelectListItem> items = new ArrayList<>();
        items.add(new SelectListItem((TableName) null, NodePosition.ZERO, new ArrayList<>()));
        return new SelectRelation(new SelectList(items, false), from, null, null, null);
    }

    @Override
    public ParseNode visitAliasedQuery(SparkSqlBaseParser.AliasedQueryContext ctx) {
        QueryRelation query = root.visit(ctx.query(), QueryRelation.class);
        SubqueryRelation subquery = new SubqueryRelation(new QueryStatement(query));
        SparkSqlBaseParser.TableAliasContext aliasCtx = ctx.tableAlias();
        String alias = aliasCtx.strictIdentifier() == null ? nextGeneratedAlias()
                : SparkParserUtils.identifier(aliasCtx.strictIdentifier());
        subquery.setAlias(new TableName(null, alias));
        if (aliasCtx.identifierList() != null) {
            subquery.setColumnOutputNames(SparkParserUtils.identifierSeq(aliasCtx.identifierList()));
        }
        if (ctx.sample() == null) {
            return subquery;
        }
        // the sample is taken after the column aliases are applied
        SelectRelation select = selectStar(subquery);
        select.setLimit(sampleLimit(ctx.sample()));
        SubqueryRelation sampled = new SubqueryRelation(new QueryStatement(select));
        sampled.setAlias(new TableName(null, alias));
        return sampled;
    }

    @Override
    public ParseNode visitAliasedRelation(SparkSqlBaseParser.AliasedRelationContext ctx) {
        if (ctx.sample() != null) {
            throw unsupported("TABLESAMPLE of a parenthesized relation");
        }
        if (ctx.tableAlias().strictIdentifier() != null) {
            throw unsupported("alias of a parenthesized relation");
        }
        return root.visit(ctx.relation());
    }

    @Override
    public ParseNode visitTableValuedFunction(SparkSqlBaseParser.TableValuedFunctionContext ctx) {
        SparkSqlBaseParser.FunctionTableContext function = ctx.functionTable();
        if (function.funcName.getText().equalsIgnoreCase("range")) {
            return buildRange(function);
        }
        throw unsupported("table valued function " + function.funcName.getText());
    }

    /**
     * Batch 31 (audit-b31-fix2.md, P31-4, Q2): the table valued function {@code range([start, ]end[, step[,
     * numPartitions]])} of Spark 3.5.2 and 4.2.0: one BIGINT column {@code id} with start, start + step, ... up to
     * end, end excluded (step 1 and start 0 by default; numPartitions changes nothing but the plan). The arguments
     * are cast to BIGINT ({@code range(6 + cos(3))} is 0..4). It becomes the StarRocks table function
     * {@code generate_series(start, end -/+ 1, step)}, whose end is included. A step of 0 fails, as in Spark
     * (FAILED_FUNCTION_CALL there, "step size cannot equal zero" here); a NULL argument is Spark's
     * UNEXPECTED_INPUT_TYPE. An alias may rename the column: {@code range(0, 2) t(i)}.
     */
    private Relation buildRange(SparkSqlBaseParser.FunctionTableContext ctx) {
        NodePosition pos = pos(ctx);
        List<Expr> args = new ArrayList<>();
        for (SparkSqlBaseParser.FunctionTableArgumentContext argument : ctx.functionTableArgument()) {
            SparkSqlBaseParser.FunctionArgumentContext value = argument.functionArgument();
            if (value == null || value.namedArgumentExpression() != null) {
                throw unsupported("range with a TABLE or named argument");
            }
            Expr expr = root.visit(value.expression(), Expr.class);
            if (expr instanceof NullLiteral) {
                throw new ParsingException("[UNEXPECTED_INPUT_TYPE] Parameter " + (args.size() + 1) + " requires the "
                        + "\"BIGINT\" type, however \"NULL\" has the type \"VOID\".", pos(value));
            }
            args.add(expr);
        }
        if (args.isEmpty() || args.size() > 4) {
            throw new ParsingException("[WRONG_NUM_ARGS.WITHOUT_SUGGESTION] The `range` requires [1, 2, 3, 4] "
                    + "parameters but the actual number is " + args.size() + ".", pos);
        }
        Expr start = args.size() == 1 ? new IntLiteral(0, pos) : args.get(0);
        Expr end = args.size() == 1 ? args.get(0) : args.get(1);
        Expr step = args.size() >= 3 ? args.get(2) : new IntLiteral(1, pos);
        Expr lastIncluded = new CaseExpr(null, new ArrayList<>(List.of(new CaseWhenClause(
                new BinaryPredicate(BinaryType.GT, toBigint(step.clone()), new IntLiteral(0, pos)),
                new ArithmeticExpr(ArithmeticExpr.Operator.SUBTRACT, toBigint(end.clone()), new IntLiteral(1, pos))))),
                new ArithmeticExpr(ArithmeticExpr.Operator.ADD, toBigint(end), new IntLiteral(1, pos)), pos);
        TableFunctionRelation series = new TableFunctionRelation("generate_series", new FunctionParams(false,
                new ArrayList<>(List.of(toBigint(start), lastIncluded, toBigint(step)))), pos);
        SparkSqlBaseParser.TableAliasContext alias = ctx.tableAlias();
        List<String> columns = List.of("id");
        if (alias.identifierList() != null) {
            columns = SparkParserUtils.identifierSeq(alias.identifierList());
            if (columns.size() != 1) {
                throw new ParsingException("[NUM_TABLE_VALUE_ALIASES_MISMATCH] Number of given aliases does not match "
                        + "number of output columns. Function name: range; number of aliases: " + columns.size()
                        + "; number of output columns: 1.", pos(alias));
            }
        }
        series.setColumnOutputNames(new ArrayList<>(columns));
        if (alias.strictIdentifier() != null) {
            series.setAlias(new TableName(null, SparkParserUtils.identifier(alias.strictIdentifier())));
        }
        // The analyzer takes a table function only on the right of a lateral join ("Table function must be used with
        // lateral join" for FROM range(5)): a lateral cross join with a one-row relation whose scope is the one of the
        // function (the shape the native parser builds for TABLE(f(...)) alias;
        // measured on the cluster with TABLE(generate_series(...)) a(id) JOIN ... b(id) ON a.id = b.id)
        return new NormalizedTableFunctionRelation(series);
    }

    private static Expr toBigint(Expr expr) {
        return new CastExpr(new TypeDef(IntegerType.BIGINT), expr);
    }

    @Override
    public ParseNode visitInlineTable(SparkSqlBaseParser.InlineTableContext ctx) {
        List<List<Expr>> rows = new ArrayList<>();
        for (SparkSqlBaseParser.ExpressionContext rowCtx : ctx.expression()) {
            List<Expr> row = new ArrayList<>();
            ParseTree inner = SparkParserUtils.unwrapSingleChild(rowCtx);
            if (inner instanceof SparkSqlBaseParser.RowConstructorContext) {
                for (SparkSqlBaseParser.NamedExpressionContext item
                        : ((SparkSqlBaseParser.RowConstructorContext) inner).namedExpression()) {
                    row.add(root.visit(item.expression(), Expr.class));
                }
            } else {
                row.add(root.visit(rowCtx, Expr.class));
            }
            if (!rows.isEmpty() && rows.get(0).size() != row.size()) {
                throw new ParsingException("VALUES rows must have the same number of columns", pos(rowCtx));
            }
            rows.add(row);
        }
        SparkSqlBaseParser.TableAliasContext aliasCtx = ctx.tableAlias();
        List<String> names = new ArrayList<>();
        if (aliasCtx.identifierList() != null) {
            names.addAll(SparkParserUtils.identifierSeq(aliasCtx.identifierList()));
            if (names.size() != rows.get(0).size()) {
                throw new ParsingException("The number of column aliases does not match the VALUES columns",
                        pos(ctx));
            }
        } else {
            for (int i = 1; i <= rows.get(0).size(); i++) {
                names.add("col" + i);
            }
        }
        ValuesRelation values = new ValuesRelation(rows, names, pos(ctx));
        if (aliasCtx.strictIdentifier() != null) {
            values.setAlias(new TableName(null, SparkParserUtils.identifier(aliasCtx.strictIdentifier())));
        }
        return values;
    }

    @Override
    public ParseNode visitInlineTableDefault1(SparkSqlBaseParser.InlineTableDefault1Context ctx) {
        return root.visit(ctx.inlineTable());
    }

    @Override
    public ParseNode visitInlineTableDefault2(SparkSqlBaseParser.InlineTableDefault2Context ctx) {
        Relation values = root.visit(ctx.inlineTable(), Relation.class);
        if (values.getAlias() == null) {
            // batch 31 P31-19: StarRocks resolves a STRUCT column (and its fields) only through a relation alias,
            // so a struct column of an unaliased VALUES in FROM could not be named at all (order-by.sql:5,6 and
            // having-and-order-by-recursive-type-name-resolution.sql:24,25 of 4.2.0, "Column 'col1' cannot be
            // resolved"). Spark names the columns of its inline table without a qualifier; the generated alias
            // cannot be written in a query. An INSERT source (inlineTableDefault1) keeps no alias.
            values.setAlias(new TableName(null, nextGeneratedAlias("__spark_values_")));
        }
        return values;
    }

    // ----------------------------------------------- helpers ---------------------------------------------------

    static TableName toTableName(List<String> parts, NodePosition pos) {
        switch (parts.size()) {
            case 1:
                return new TableName(null, null, parts.get(0), pos);
            case 2:
                return new TableName(null, parts.get(0), parts.get(1), pos);
            case 3:
                return new TableName(parts.get(0), parts.get(1), parts.get(2), pos);
            default:
                throw unsupported("table name with " + parts.size() + " parts: " + String.join(".", parts));
        }
    }
}
