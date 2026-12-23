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
import com.starrocks.catalog.Function;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.common.AnalysisException;
import com.starrocks.connector.parser.spark.function.SparkAggregatePushDownGuard;
import com.starrocks.connector.parser.spark.function.SparkComplexComparisons;
import com.starrocks.connector.parser.spark.function.SparkConstructorSize;
import com.starrocks.connector.parser.spark.function.SparkExprs;
import com.starrocks.connector.parser.spark.function.SparkFloatingComparisons;
import com.starrocks.connector.parser.spark.function.SparkFunctionAlignment;
import com.starrocks.connector.parser.spark.function.SparkFunctionNames;
import com.starrocks.connector.parser.spark.function.SparkFunctionRewriter;
import com.starrocks.connector.parser.spark.function.SparkNativeDecimalAggregates;
import com.starrocks.connector.parser.spark.function.SparkResultTypes;
import com.starrocks.connector.parser.spark.plan.SparkConjunctGrouping;
import com.starrocks.connector.parser.spark.plan.SparkStatisticsEquivalents;
import com.starrocks.qe.ConnectContext;
import com.starrocks.sql.analyzer.AnalyzeState;
import com.starrocks.sql.analyzer.Field;
import com.starrocks.sql.analyzer.FieldId;
import com.starrocks.sql.analyzer.Scope;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.CreateMaterializedViewStatement;
import com.starrocks.sql.ast.PivotRelation;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.expression.AnalyticExpr;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.BetweenPredicate;
import com.starrocks.sql.ast.expression.BinaryPredicate;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.ExistsPredicate;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprCastFunction;
import com.starrocks.sql.ast.expression.ExprToSql;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LikePredicate;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.ast.expression.SubfieldExpr;
import com.starrocks.sql.ast.expression.TimestampArithmeticExpr;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.sql.optimizer.rule.tree.pdagg.AggregatePushDownContext;
import com.starrocks.sql.plan.ExecPlan;
import com.starrocks.type.ArrayType;
import com.starrocks.type.DateType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.PrimitiveType;
import com.starrocks.type.StructField;
import com.starrocks.type.StructType;
import com.starrocks.type.Type;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The one entry point of the Spark dialect into the native frontend analysis and planning files (phase 2 batch 5a,
 * solution 2). The contract (call sites, inputs and outputs, why the native dialect pays nothing) is
 * {@code handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/audit-b5a-hooks.md} section 1.
 *
 * <p>Rules every hook follows:
 * <ul>
 *   <li>the native caller decides with one field read ({@link #isSparkExpr}, {@link #isSparkCollectionElement},
 *   {@code isSparkDialect()}, {@code getDialectContext() != null}) whether the hook runs at all, and only then builds
 *   the {@link Bridge}; a native statement never reaches a hook body and never allocates a bridge. The one
 *   exception is {@link #groupRaisingConjuncts}, which reads every plan's conjuncts once because it decides on the
 *   expression, not the session (review R6), and changes nothing in a native plan; {@link #keepInConditionalBranch}
 *   is the same kind of exception for the conditionally referenced common subexpression candidates,
 *   {@link #blocksAggregatePushDown} for the aggregate push down candidates (batch 9, L5), and so is
 *   {@link #restorePinnedReturnType} for a CAST of a CAST of a call in a stored definition (batch 7, R3);</li>
 *   <li>the hooks are static (invokestatic) and run at analysis or plan time only, never per row;</li>
 *   <li>the extension points that already exist stay where they are and are not wrapped again:
 *   {@code SparkDialect.INSTANCE} (parsing), {@code SparkConstantFolding.fold}, {@code SparkCaseInsensitiveNames},
 *   {@code SparkSetStmt.beforeExecute}, {@code SparkRaisingFunctions.allowThrowException} of the expression reuse.</li>
 * </ul>
 */
public final class SparkDialectHooks {

    private SparkDialectHooks() {
    }

    /**
     * What a hook needs from the analyzer that calls it. The native {@code ExpressionAnalyzer.Visitor} builds one per
     * gated call (F13k: {@code sparkBridge(scope, bottomUp)} replaces the former {@code sparkRewriteContext}); the
     * native side never builds one for a native expression.
     */
    public interface Bridge {
        ConnectContext session();

        Scope scope();

        /** {@code visitor.visit(node, scope)}: analyzes one node whose children are analyzed. */
        void analyze(Expr node);

        /** {@code Visitor.analyzeTree(node, scope)}: analyzes a tree bottom-up, node by node, without lambdas. */
        void analyzeTree(Expr node);

        /**
         * {@code ExpressionAnalyzer.bottomUpAnalyze(visitor, expr, scope)}, with the child replacement of F13a. Only
         * the bridge built in {@code bottomUpAnalyze} has it; the bridges of the visitor methods throw
         * {@link IllegalStateException}.
         */
        Expr analyzeBottomUp(Expr expr);

        /**
         * The rewrite context for the semantics snapshot of the node being rewritten (never the session state):
         * identical to the former {@code Visitor.sparkRewriteContext(semantics, scope)}.
         */
        default SparkFunctionRewriter.Context rewriteContext(SparkSemantics semantics) {
            Bridge bridge = this;
            return new SparkFunctionRewriter.Context() {
                @Override
                public ConnectContext session() {
                    return bridge.session();
                }

                @Override
                public SparkSemantics semantics() {
                    return semantics;
                }

                @Override
                public void analyze(Expr node) {
                    bridge.analyze(node);
                }

                @Override
                public Expr copyOf(Expr analyzed) {
                    Expr copy = analyzed.clone();
                    bridge.analyzeTree(copy);
                    return copy;
                }
            };
        }
    }

    // ============================================================== ExpressionAnalyzer.bottomUpAnalyze (F13b, F13c)

    /**
     * The gate of {@link #beforeVisit}/{@link #afterVisit}. Every Spark rewrite of the bottom-up analysis keys on the
     * dialect context (ArithmeticExpr, CastExpr, InPredicate, a Spark FunctionCallExpr), on a SlotRef with a Spark
     * fallback, on a zero-based CollectionElementExpr (struct['field']) or on a window function whose call is a Spark
     * call (the AnalyticExpr itself carries no dialect context). A native or Trino expression has none of them: the
     * native parsers never set a dialect context, a fallback or the zero-based flag.
     */
    public static boolean isSparkExpr(Expr expr) {
        return expr.getDialectContext() != null
                || (expr instanceof SlotRef slot && slot.getSparkFallback() != null)
                || (expr instanceof CollectionElementExpr element && element.isZeroBasedSubscript())
                || (expr instanceof AnalyticExpr analytic && analytic.getFnCall().isSparkDialect())
                || (expr instanceof ExistsPredicate exists && existsSemantics(exists) != null);
    }

    /**
     * The snapshot of an EXISTS predicate: its own, or that of its subquery. Batch 31 P31-9: the analyzer pushes a NOT
     * into the predicate (ExprUtils#pushNegationToOperands builds a new ExistsPredicate), and the new node has no
     * dialect context; the subquery keeps the one the Spark parser attached.
     */
    private static SparkSemantics existsSemantics(ExistsPredicate exists) {
        SparkSemantics own = SparkSemantics.of(exists);
        if (own != null) {
            return own;
        }
        if (exists.getChild(0) instanceof com.starrocks.sql.ast.expression.Subquery subquery
                && subquery.getQueryStatement() != null
                && subquery.getQueryStatement().getQueryRelation() != null
                && subquery.getQueryStatement().getQueryRelation().getDialectContext() instanceof SparkSemantics s) {
            return s;
        }
        return null;
    }

    /**
     * The Spark replacements that run instead of the visit. Precondition: {@link #isSparkExpr}.
     *
     * <p>The fallback: Spark resolves an unparenthesized {@code current_user}, {@code user}, {@code current_date},
     * {@code current_timestamp} (and {@code session_user}, {@code current_time} in Spark 4.2) as a column first and
     * as the function only when the attribute does not resolve in its own query (the parser builds an unresolved
     * attribute and the literal function resolution runs for the names it knows; measured on Spark 3.5.2 and 4.2.0:
     * a scalar subquery without FROM in a query whose table has a column current_date is the function, an outer
     * column is not considered). The parser marks the column reference (SlotRef#getSparkFallback); here, where the
     * scope is known, the reference is replaced by a copy of that expression, analyzed, when the fields of the scope
     * have no column of that name. An ambiguous name is not replaced, so the usual path raises as Spark does.
     *
     * @return the analyzed replacement of {@code expr}, or null when the native visit runs as usual
     */
    public static Expr beforeVisit(Expr expr, Scope scope, Bridge bridge) {
        if (expr instanceof SparkStarCall call) {
            // batch 33 P31-103: a star in a clause where Spark does not expand it either
            throw call.notExpanded();
        }
        if (expr instanceof SlotRef slot && slot.getSparkFallback() != null
                && scope.getRelationFields().resolveFields(slot).isEmpty()) {
            // Spark resolves an unparenthesized current_user, current_date, ... as a column first and as the
            // function only when no column of that name resolves (former ExpressionAnalyzer#sparkFallback)
            return bridge.analyzeBottomUp(slot.getSparkFallback().clone());
        }
        if (expr instanceof CastExpr cast && cast.getDialectContext() instanceof SparkSemantics semantics) {
            // batch 31 P31-48 (R2 P1-10): no cast from a scalar to an ARRAY, MAP or STRUCT
            SparkFunctionRewriter.checkScalarToComplex(cast, bridge.rewriteContext(semantics));
            // batch 31 P31-40 (R2 P1-06): a number or a BOOLEAN cast to TIMESTAMP is the seconds since the epoch
            Expr seconds = SparkFunctionRewriter.numberCastToTimestamp(cast, bridge.rewriteContext(semantics));
            if (seconds != null) {
                return seconds;
            }
        }
        if (expr instanceof TimestampArithmeticExpr interval && SparkSemantics.of(interval) != null
                && interval.getFuncName() == null) {
            // batch 31 P31-30 (R2 P1-03): value +/- INTERVAL takes a DATE, a TIMESTAMP or a string in Spark; a number
            // or a BOOLEAN is UNEXPECTED_INPUT_TYPE (measured: CAST(1 AS TINYINT) + INTERVAL 2 DAY), where the
            // StarRocks cast to DATETIME gave NULL
            checkIntervalOperand(interval);
            stringIntervalOperand(interval, bridge);
            Type operand = interval.getChild(0).getType();
            if (operand != null && operand.isDate() && DATE_UNITS.contains(interval.getTimeUnitIdent())) {
                // batch 31 P31-30 (R2 P0-16, P0-31): DATE +/- an INTERVAL of days, weeks, months or years is a DATE in
                // Spark (2017-12-13); the StarRocks function adds to the DATETIME and returned 2017-12-13 00:00:00. The
                // time of day stays midnight, so the cast to DATE is exact. Each unit of a chain is checked on its own:
                // a DATE + INTERVAL '1' DAY + 2 HOURS ends as a TIMESTAMP, as in Spark. The operand type is read here,
                // before the native visit casts it to DATETIME (a DATE literal becomes a DATETIME literal there). The
                // cast is explicit, so the definition of a view keeps it (SparkExprs#cast).
                bridge.analyze(interval);
                CastExpr date = SparkExprs.cast(DateType.DATE, interval);
                bridge.analyze(date);
                return date;
            }
        }
        if (expr instanceof ArithmeticExpr arithmetic && arithmetic.getDialectContext() != null) {
            // Spark: the meaning of +, -, *, / on a DATE or TIMESTAMP depends on the operand types
            Expr dateArithmetic = SparkFunctionRewriter.rewriteArithmetic(arithmetic,
                    bridge.rewriteContext((SparkSemantics) arithmetic.getDialectContext()));
            if (dateArithmetic != null) {
                return dateArithmetic;
            }
        }
        if (expr instanceof CollectionElementExpr element && element.getDialectContext() instanceof SparkSemantics
                && element.getChild(0).getType() instanceof ArrayType array && element.getChild(1).getType() != null
                && element.getChild(1).getType().isNull()) {
            // fix9 P31-75 (R4 P2 array:18,19,37): a NULL position of an ARRAY is NULL in Spark, elt(NULL, '123',
            // '456'), get(array(1, 2, 3), NULL) and array(1, 2)[NULL] (3.5.2 and 4.2.0, ANSI on and off), where
            // StarRocks raised "array subscript must have type integer"; element_at and try_element_at take an INT
            // and raise UNEXPECTED_INPUT_TYPE
            if (element.isSparkElementAt()) {
                boolean v42 = SparkSemantics.of(element).isV42();
                throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"element_at(%s, "
                        + "NULL)\" due to data type mismatch: %s requires the \"INT\" type, however \"NULL\" has the "
                        + "type \"VOID\".%s", SparkErrorText.sql(element.getChild(0)),
                        v42 ? "The second parameter" : "Parameter 2", v42 ? " SQLSTATE: 42K09" : "");
            }
            return bridge.analyzeBottomUp(SparkExprs.cast(array.getItemType(), new NullLiteral()));
        }
        if (expr instanceof CollectionElementExpr element && element.getDialectContext() instanceof SparkSemantics
                semantics && element.getChild(0).getType() != null && element.getChild(0).getType().isNull()) {
            Expr nullSubscript = nullBaseAccess(element, semantics, bridge);
            if (nullSubscript != null) {
                return nullSubscript;
            }
        }
        if (expr instanceof CollectionElementExpr element && isSparkSubscript(element)) {
            // Spark's optimizer turns map(k1, v1, ...)[key] into a CASE and never builds the map (batch 16 follow-up,
            // SparkFunctionRewriter#rewriteMapConstructorLookup); element_at and get keep their own path
            SparkSemantics map = SparkFunctionRewriter.mapConstructorSemantics(element.getChild(0));
            if (map != null) {
                return SparkFunctionRewriter.rewriteMapConstructorLookup(element, bridge.rewriteContext(map));
            }
        }
        if (expr instanceof CastExpr cast && cast.getDialectContext() instanceof SparkSemantics semantics) {
            // Spark CAST(string AS DECIMAL/DATE/TIMESTAMP/DOUBLE/FLOAT/BOOLEAN) runs the Spark error-variant function
            Expr sparkCast = SparkFunctionRewriter.rewriteSparkCast(cast, bridge.rewriteContext(semantics));
            if (sparkCast != null) {
                return sparkCast;
            }
        }
        if (expr instanceof FunctionCallExpr unixtime && unixtime.isSparkDialect()
                && FunctionSet.SPARK_FROM_UNIXTIME.equalsIgnoreCase(unixtime.getFunctionName())) {
            // batch 31 P31-50 (R2 P2-17): a NULL time is NULL whatever a pattern column holds
            SparkFunctionRewriter.guardPatternOfNullTime(unixtime, bridge.rewriteContext(unixtime.getSparkSemantics()));
        }
        if (expr instanceof FunctionCallExpr marker && marker.isSparkDialect()
                && SparkFunctionRewriter.IMPLICIT_CAST_MARKER.equals(marker.getFunctionName())) {
            // batch 31 P31-42 (R2 P1-06): Spark's implicit cast of a STRING argument; the marker is replaced by the
            // value or the conversion, so a non string argument keeps its form
            return SparkFunctionRewriter.implicitCastValue(marker,
                    bridge.rewriteContext(marker.getSparkSemantics()));
        }
        if (expr instanceof FunctionCallExpr call && call.isSparkDialect() && isBinaryIf(call)) {
            // batch 31 P31-44 (R2 P2-05): if(c, a, b) of BINARY values is CASE WHEN c THEN a ELSE b END; the native
            // if has no VARBINARY form and resolved to a DECIMAL one ("Not support cast VARBINARY to DECIMALV2").
            // The CASE carries the semantics, so its values get Spark's coercion (SparkExpressionAnalysis)
            CaseExpr binaryIf = new CaseExpr(null, Lists.newArrayList(new CaseWhenClause(call.getChild(0),
                    call.getChild(1))), call.getChild(2), call.getPos());
            binaryIf.setDialectContext(call.getSparkSemantics());
            bridge.analyze(binaryIf);
            return binaryIf;
        }
        if (expr instanceof FunctionCallExpr call && call.isSparkDialect()) {
            // typeof(<aggregate>) keeps the statement an aggregation; the native visit would fold the argument away
            // before the select analysis collects the aggregates (batch 7, R1)
            Expr typeOf = SparkTypeOf.keepAggregation(call, bridge);
            if (typeOf != null) {
                return typeOf;
            }
            // batch 24: size(array(...)) / size(map(...)) is the element count when Spark's ConstantFolding folds it,
            // decided with the types of the written constructor (SparkConstructorSize)
            Expr constructorSize = SparkConstructorSize.fold(call, bridge::analyzeBottomUp);
            if (constructorSize != null) {
                return constructorSize;
            }
        }
        return null;
    }

    /**
     * The Spark replacements that need the analyzed node. Precondition: {@link #isSparkExpr}, and the visit ran. They
     * need a different root node, so the visitor cannot do them in place; they land as explicit StarRocks AST (a
     * subfield access), so a view definition keeps them. The constant fold of {@code abs}/{@code negate} is here as
     * well: the call is renamed in place to {@code spark_abs}, and only a replacement of the whole node can turn it
     * into the literal the backend would compute. So is the native form of a DECIMAL(p &lt;= 28) sum/avg
     * ({@link SparkNativeDecimalAggregates}): the in place rewrite already renamed the call to spark_sum/spark_avg,
     * and the native aggregate needs a check and a cast around it. A caller that keeps the analyzed node instead of
     * the replacement (PIVOT) keeps the Spark aggregate.
     *
     * @return the replacement, or {@code expr} itself
     */
    public static Expr afterVisit(Expr expr, Scope scope, Bridge bridge) {
        if (expr instanceof SparkFilterCaseExpr && !expr.getChild(0).getType().isBoolean()
                && !expr.getChild(0).getType().isNull()) {
            // batch 31 P31-12 (R1 cluster M): FILTER (WHERE str) is an error in Spark; StarRocks cast it to BOOLEAN
            Expr condition = expr.getChild(0);
            throw new SemanticException(SparkSemantics.of(expr).isV42()
                    ? "[INVALID_AGGREGATE_FILTER.NOT_BOOLEAN] The FILTER expression \"" + ExprToSql.toSql(condition)
                    + "\" in an aggregate function is invalid. Expected a FILTER expression of the BOOLEAN type. "
                    + "SQLSTATE: 42903"
                    : "FILTER expression is not of type boolean. It cannot be used in an aggregate function.",
                    condition.getPos());
        }
        if (expr instanceof ExistsPredicate exists) {
            // batch 31 P31-9 (Q-C): EXISTS of a query that always returns one row
            Expr constant = existsOfOneRow(exists);
            if (constant != null) {
                return constant;
            }
        }
        if (expr instanceof InPredicate in) {
            // Spark's IN stops at the first matching list item (SparkFunctionRewriter#rewriteInPredicate)
            SparkSemantics semantics = SparkSemantics.of(in);
            if (semantics != null) {
                Expr rewritten = SparkFunctionRewriter.rewriteInPredicate(in, bridge.rewriteContext(semantics));
                if (rewritten != null) {
                    return rewritten;
                }
                // batch 18 (M1): NaN finds NaN in a FLOAT/DOUBLE list (SparkFloatingComparisons#rewriteIn)
                Expr floating = SparkFloatingComparisons.rewriteIn(in, bridge.rewriteContext(semantics));
                if (floating != null) {
                    return floating;
                }
                // batch 33 P31-110: an ARRAY or STRUCT with a NULL element finds itself in the list
                Expr complex = SparkComplexComparisons.rewriteIn(in, bridge.rewriteContext(semantics));
                if (complex != null) {
                    return complex;
                }
            }
            return expr;
        }
        if (expr instanceof BinaryPredicate comparison && SparkSemantics.of(comparison) != null) {
            // batch 18 (M1): NaN equals NaN and is the greatest FLOAT/DOUBLE value (SparkFloatingComparisons); batch 33
            // P31-109: NULL elements of ARRAY and STRUCT values are equal and the least value (SparkComplexComparisons)
            Expr floating = SparkFloatingComparisons.rewriteComparison(comparison,
                    bridge.rewriteContext(SparkSemantics.of(comparison)));
            return floating != null ? floating : expr;
        }
        if (expr instanceof BetweenPredicate between && SparkSemantics.of(between) != null) {
            Expr floating = SparkFloatingComparisons.rewriteBetween(between,
                    bridge.rewriteContext(SparkSemantics.of(between)));
            return floating != null ? floating : expr;
        }
        if (expr instanceof CaseExpr caseExpr && SparkSemantics.of(caseExpr) != null) {
            // batch 18 (M1): CASE x WHEN v compares with Spark's EqualTo
            Expr floating = SparkFloatingComparisons.rewriteSimpleCase(caseExpr,
                    bridge.rewriteContext(SparkSemantics.of(caseExpr)));
            return floating != null ? floating : expr;
        }
        if (expr instanceof CollectionElementExpr element) {
            return rewriteStructSubscript(element);
        }
        if (expr instanceof MapExpr map && map.getDialectContext() instanceof SparkSemantics semantics) {
            // Spark's map() raises DUPLICATED_MAP_KEY / NULL_MAP_KEY (batch 16, SparkFunctionRewriter#rewriteSparkMap)
            Expr sparkMap = SparkFunctionRewriter.rewriteSparkMap(map, bridge.rewriteContext(semantics));
            return sparkMap != null ? sparkMap : expr;
        }
        if (expr instanceof FunctionCallExpr call && SparkSemantics.of(call) != null) {
            // batch 18 (S7, S9): year/month/day/hour/minute/second are INT and grouping() is TINYINT in Spark
            Expr typed = SparkResultTypes.castFunction(call, bridge.rewriteContext(SparkSemantics.of(call)));
            if (typed != null) {
                return typed;
            }
        }
        if (expr instanceof FunctionCallExpr call && call.isSparkDialect()) {
            // the constant fold of abs/negate needs a replacement of the whole node
            Expr folded = SparkFunctionRewriter.foldConstantUnaryFunction(call);
            if (folded != null) {
                return folded;
            }
            // round(DECIMAL) has Spark's result type, not the native DECIMAL128(38, d) (batch 8, R1)
            Expr round = SparkFunctionRewriter.castDecimalRound(call, bridge.rewriteContext(call.getSparkSemantics()));
            if (round != null) {
                return round;
            }
            // a DECIMAL(p <= 28) sum/avg runs the native aggregates with the Spark check of the final value (batch 6)
            Expr nativeAggregate = SparkNativeDecimalAggregates.rewriteAggregate(call,
                    bridge.rewriteContext(call.getSparkSemantics()));
            if (nativeAggregate != null) {
                return nativeAggregate;
            }
        }
        if (expr instanceof AnalyticExpr analytic && analytic.getFnCall().isSparkDialect()) {
            // batch 21 (audit-b21.md S2): a FLOAT/DOUBLE partition key is normalized like Spark's window partition
            normalizeFloatingPartitions(analytic, bridge.rewriteContext(analytic.getFnCall().getSparkSemantics()));
            // the same for the window form; the window function itself is visited through its AnalyticExpr
            Expr nativeWindow = SparkNativeDecimalAggregates.rewriteAnalytic(analytic,
                    bridge.rewriteContext(analytic.getFnCall().getSparkSemantics()));
            if (nativeWindow != null) {
                return nativeWindow;
            }
            // batch 18 (S8): row_number/rank/dense_rank/ntile are INT in Spark
            Expr typed = SparkResultTypes.castAnalytic(analytic,
                    bridge.rewriteContext(analytic.getFnCall().getSparkSemantics()));
            if (typed != null) {
                return typed;
            }
        }
        return expr;
    }

    /**
     * Batch 21 (audit-b21.md S2): Spark's NormalizeFloatingNumbers normalizes the PARTITION BY keys of a window: -0.0
     * and 0.0 are one partition, all NaN one partition. The native window sorts the keys (NaN the greatest value since
     * batch 21) and finds the partition ends by comparing them, after a local shuffle by the bytes of the key, so
     * -0.0, 0.0 and NaN were apart or together depending on the degree of parallelism. A partition key of FLOAT/DOUBLE
     * becomes {@code spark_normalize_floating(key)}; the key is not an output, so the select list keeps the value.
     * Batch 33 P31-120 (audit-b33-fix3.md): a partition key of an ARRAY with a FLOAT/DOUBLE in it becomes
     * {@code spark_complex_key(key)}, whose bytes are equal exactly when Spark's normalized values are.
     */
    private static void normalizeFloatingPartitions(AnalyticExpr analytic, SparkFunctionRewriter.Context ctx) {
        List<Expr> partitions = analytic.getPartitionExprs();
        int numArgs = analytic.getFnCall().getChildren().size();
        for (int i = 0; i < partitions.size(); i++) {
            Expr partition = partitions.get(i);
            Type type = partition.getType();
            boolean nested = SparkComplexComparisons.hasFloatingKey(type);
            if (type == null || !type.isFloatingPointType() && !nested || partition.isConstant()
                    || (partition instanceof FunctionCallExpr call
                            && FunctionSet.SPARK_NORMALIZE_FLOATING.equals(call.getFunctionName()))) {
                continue;
            }
            FunctionCallExpr normalized = new FunctionCallExpr(
                    nested ? FunctionSet.SPARK_COMPLEX_KEY : FunctionSet.SPARK_NORMALIZE_FLOATING,
                    Lists.newArrayList(partition));
            ctx.analyze(normalized);
            partitions.set(i, normalized);
            if (numArgs + i < analytic.getChildren().size()) {
                analytic.setChild(numArgs + i, normalized);
            }
        }
    }

    /**
     * An element access whose base is the NULL type (measured on 3.5.2 and 4.2.0, ANSI on and off).
     * <ul>
     *   <li>batch 31 P31-67 (R3 P2-11): Spark 4.2 extracts NULL from a NULL value with the subscript operator
     *   (SELECT col[0], col['key'] FROM (SELECT null AS col) t, and NULL[0], are NULL); 3.5.2 raises
     *   INVALID_EXTRACT_BASE_FIELD_TYPE, as StarRocks raises "cannot subscript type NULL_TYPE".</li>
     *   <li>fix9 P31-71 (N37 array:43-45): get(NULL, i) and element_at(NULL, i) are not that operator but functions
     *   whose first parameter is an ARRAY (or a MAP): UNEXPECTED_INPUT_TYPE in 4.2.0, and for element_at in 3.5.2 too
     *   (get(NULL, 0) fails with a ClassCastException in 3.5.2, which keeps the StarRocks error).</li>
     * </ul>
     *
     * @return the NULL of a 4.2 subscript, or null to leave the access to the analyzer
     */
    private static Expr nullBaseAccess(CollectionElementExpr element, SparkSemantics semantics, Bridge bridge) {
        if (isSparkSubscript(element)) {
            return semantics.isV42() ? bridge.analyzeBottomUp(new NullLiteral()) : null;
        }
        boolean elementAt = element.isSparkElementAt();
        if (!elementAt && !(element.isZeroBasedSubscript() && semantics.isV42())) {
            return null;
        }
        boolean v42 = semantics.isV42();
        String name = elementAt ? (element.isSparkElementAtTry() ? "try_element_at" : "element_at") : "get";
        String base = SparkErrorText.sql(element.getChild(0));
        throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s(%s, %s)\" due to "
                + "data type mismatch: %s requires the %s type, however \"%s\" has the type \"VOID\".%s", name,
                base, SparkErrorText.sql(element.getChild(1)), v42 ? "The first parameter" : "Parameter 1",
                elementAt ? "(\"ARRAY\" or \"MAP\")" : "\"ARRAY\"", base, v42 ? " SQLSTATE: 42K09" : "");
    }

    /** The subscript {@code base[key]} of the Spark parser, not yet analyzed: not element_at, elt or get. */
    private static boolean isSparkSubscript(CollectionElementExpr element) {
        int access = element.getSparkArrayAccess();
        return element.isZeroBasedSubscript() && !element.isSparkElementAt() && !element.isSparkElt()
                && (access == CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_ANSI
                || access == CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_LEGACY);
    }

    /**
     * Spark resolves {@code struct['field']} by name, while StarRocks only allows a map there: the analyzed element
     * access becomes an explicit SubfieldExpr once the base type is known (former
     * ExpressionAnalyzer#rewriteSparkStructSubscript).
     */
    private static Expr rewriteStructSubscript(CollectionElementExpr element) {
        if (!element.isZeroBasedSubscript() || !(element.getChild(1) instanceof StringLiteral)
                || !element.getChild(0).getType().isStructType()) {
            return element;
        }
        StructType structType = (StructType) element.getChild(0).getType();
        StructField field = structType.getField(((StringLiteral) element.getChild(1)).getValue());
        // analyzeCollectionElement raised when the field does not exist
        return new SubfieldExpr(element.getChild(0), field.getType(), List.of(field.getName()), element.getPos());
    }

    // ================================================== ExpressionAnalyzer.Visitor.visitCollectionElementExpr (F13e)

    /**
     * The gate of {@link #analyzeCollectionElement}: the node carries a Spark flag. The native parsers and the
     * Trino parser build CollectionElementExpr with every flag false and kind 0; only the Spark parser and the Spark
     * function builders set them (SparkExprBuilder#visitSubscript, SparkCollectionFunctions element_at/get,
     * SparkStringFunctions elt), and ScalarOperatorToExpr copies a kind the analysis of a Spark node set.
     */
    public static boolean isSparkCollectionElement(CollectionElementExpr node) {
        return node.isZeroBasedSubscript() || node.isSparkElementAt() || node.isSparkElementAtTry()
                || node.isSparkElt() || node.getSparkArrayAccess() != CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE;
    }

    /**
     * The Spark analysis of an element access: the 0-based subscript, element_at, elt, get() and struct['field'].
     * Precondition: {@link #isSparkCollectionElement}. The native method then returns; its own body is the
     * baseline body. This is the HEAD (cfdbe59aff5) body of visitCollectionElementExpr, with
     * {@code visitArithmeticExpr(subscript, scope)} replaced by {@code bridge.analyze(subscript)} (the same virtual
     * target through accept()).
     */
    public static void analyzeCollectionElement(CollectionElementExpr node, Bridge bridge) {
        Expr expr = node.getChild(0);
        Expr subscript = node.getChild(1);
        boolean zeroBased = node.isZeroBasedSubscript();
        boolean sparkElementAt = node.isSparkElementAt();
        boolean sparkElementAtTry = node.isSparkElementAtTry();
        boolean sparkElt = node.isSparkElt();
        int sparkArrayAccess = node.getSparkArrayAccess();
        // get(arr, i) (SparkCollectionFunctions): 0-based, no access kind, not element_at or elt. Analyzed once: the
        // array branch below clears the 0-based flag, and the other bases are rejected (batch 14, G1 and G2)
        boolean sparkGet = zeroBased && !sparkElementAt && !sparkElt
                && sparkArrayAccess == CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE;
        if (sparkGet) {
            SparkSemantics semantics = SparkSemantics.of(node);
            subscript = SparkFunctionRewriter.checkSparkGet(node,
                    bridge.rewriteContext(semantics != null ? semantics : SparkSemantics.defaults()));
        }
        node.setSparkElementAt(false);
        if (expr.getType().isArrayType()) {
            // clear the flag so that analyzing the node again does not shift the subscript twice
            node.setZeroBasedSubscript(false);
            if (!subscript.getType().isNumericType()) {
                throw new SemanticException("array subscript must have type integer", subscript.getPos());
            }
            boolean sparkSubscript = sparkArrayAccess == CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_ANSI
                    || sparkArrayAccess == CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_LEGACY;
            if (sparkElementAt) {
                // element_at: 1-based, a negative index counts from the end, index 0 is an error; the kind selects
                // the error class (contract section 6) and try_element_at returns NULL in both modes
                boolean ansi = SparkSemantics.of(node) != null && SparkSemantics.of(node).ansi();
                node.setSparkArrayAccess(sparkElementAtTry || !ansi
                        ? CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY
                        : CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_ANSI);
            } else if (!sparkElt && !sparkSubscript && !isElementAtOrEltKind(sparkArrayAccess)) {
                // get(): 0-based like Spark, but with the StarRocks out of bounds semantics. An element_at or elt
                // kind that is already set stays: the node is analyzed again (the CTAS insert and the INSERT
                // OVERWRITE planning analyze the analyzed query a second time, and a stored view or materialized
                // view definition restores its kind, restoreStoredArrayAccess) after its element_at flag was
                // cleared, and resetting it made element_at(arr, -1) the 1-based StarRocks access, NULL
                // (sr-fork-review B P0-2)
                node.setSparkArrayAccess(CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
            }
            if (zeroBased && !sparkSubscript) {
                // Spark arrays are 0-based, StarRocks arrays are 1-based
                if (subscript instanceof IntLiteral) {
                    subscript = new IntLiteral(((IntLiteral) subscript).getLongValue() + 1);
                } else {
                    subscript = new ArithmeticExpr(ArithmeticExpr.Operator.ADD, subscript, new IntLiteral(1));
                    bridge.analyze(subscript);
                }
                node.setChild(1, subscript);
            }
            try {
                if (subscript.getType().getPrimitiveType() != PrimitiveType.INT) {
                    ExprCastFunction.castChild(node, IntegerType.INT, 1);
                }
                node.setType(((ArrayType) expr.getType()).getItemType());
            } catch (AnalysisException e) {
                throw new SemanticException(e.getMessage());
            }
        } else if (expr.getType().isMapType()) {
            node.setZeroBasedSubscript(false);
            // a map key has no Spark array access kind
            node.setSparkArrayAccess(CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
            try {
                if (subscript.getType().getPrimitiveType() !=
                        ((MapType) expr.getType()).getKeyType().getPrimitiveType()) {
                    ExprCastFunction.castChild(node, ((MapType) expr.getType()).getKeyType(), 1);
                }
                node.setType(((MapType) expr.getType()).getValueType());
            } catch (AnalysisException e) {
                throw new SemanticException(e.getMessage());
            }
        } else if (expr.getType().isStructType()) {
            // the field access is a SubfieldExpr after analysis, never a Spark array access
            node.setSparkArrayAccess(CollectionElementExpr.SPARK_ARRAY_ACCESS_NONE);
            StructType structType = (StructType) expr.getType();
            if (zeroBased && subscript instanceof StringLiteral) {
                // struct['field'] is a field access by name. The zeroBased flag stays set: afterVisit uses it to
                // replace this node with an explicit SubfieldExpr.
                StructField structField = structType.getField(((StringLiteral) subscript).getValue());
                if (structField == null) {
                    throw new SemanticException(String.format("Struct subfield '%s' cannot be resolved",
                            ((StringLiteral) subscript).getValue()), subscript.getPos());
                }
                node.setType(structField.getType());
                return;
            }
            node.setZeroBasedSubscript(false);
            if (zeroBased) {
                // Spark has no integer subscript on a struct, not even a positive one
                throw new SemanticException("Spark does not support subscripting a STRUCT; "
                        + "use expr.field or expr['field']", subscript.getPos());
            }
            if (!(subscript instanceof IntLiteral)) {
                throw new SemanticException("struct subscript must have integer pos", subscript.getPos());
            }
            long index = ((IntLiteral) subscript).getValue();
            long fieldSize = structType.getFields().size();
            if (fieldSize < Math.abs(index)) {
                throw new SemanticException("the pos is out of struct subfields", subscript.getPos());
            } else if (index == 0) {
                throw new SemanticException("the pos can't set to zero", subscript.getPos());
            }

            index = index > 0 ? index - 1 : fieldSize + index;
            StructField structField = structType.getFields().get((int) index);
            node.setType(structField.getType());
        } else {
            throw new SemanticException("cannot subscript type " + expr.getType()
                    + " because it is not an array or a map or a struct", expr.getPos());
        }
    }

    private static boolean isElementAtOrEltKind(int kind) {
        return kind == CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_ANSI
                || kind == CollectionElementExpr.SPARK_ARRAY_ACCESS_ELEMENT_AT_LEGACY
                || kind == CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_ANSI
                || kind == CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_LEGACY;
    }

    // ================================================== stored array access kind (sr-fork-review B P0-2)

    /**
     * The marker of a Spark array access in the StarRocks SQL of a view or a materialized view definition:
     * {@code base[__spark_array_access(index, kind)]}. The kind ({@code spark_array_access} of TExprNode: a 0-based
     * subscript, element_at or elt, ANSI or LEGACY) decides the index base and the error class in the backend, and
     * a plain {@code base[index]} is read back by the StarRocks parser as the 1-based StarRocks access: {@code arr[0]}
     * of {@code [10, 20, 30]} was NULL through a view, 10 directly. The name is not a function: outside a subscript
     * the call is rejected as an unknown function.
     */
    public static final String ARRAY_ACCESS_MARKER = "__spark_array_access";

    /**
     * The StarRocks SQL of an access that carries a Spark kind, for a stored definition. Precondition (call site gate
     * in {@code AST2SQLVisitor.visitCollectionElementExpr}): {@code node.getSparkArrayAccess() != 0}; the native
     * parsers never set a kind, so a native access prints as before.
     */
    public static String printArrayAccess(CollectionElementExpr node, java.util.function.Function<Expr, String> visit) {
        return visit.apply(node.getChild(0)) + "[" + ARRAY_ACCESS_MARKER + "(" + visit.apply(node.getChild(1)) + ", "
                + node.getSparkArrayAccess() + ")]";
    }

    /**
     * Restores the kind of a stored access ({@link #printArrayAccess}) before its children are analyzed: the index
     * becomes the subscript again and the kind is set, with every Spark parser flag cleared, so the analysis
     * ({@link #analyzeCollectionElement}) keeps the index as it is and the kind decides the access. Call site:
     * {@code ExpressionAnalyzer.bottomUpAnalyze} for a CollectionElementExpr; it changes nothing unless the subscript
     * is the marker call. A marker that is not {@code (index, kind)} with a literal kind of the Spark kinds is
     * rejected, so no other value reaches the backend.
     */
    public static void restoreStoredArrayAccess(CollectionElementExpr node) {
        if (!(node.getChild(1) instanceof FunctionCallExpr call)
                || !ARRAY_ACCESS_MARKER.equalsIgnoreCase(call.getFunctionName())) {
            return;
        }
        if (call.getChildren().size() != 2 || call.getParams().isStar() || call.getParams().isDistinct()
                || !(call.getChild(1) instanceof IntLiteral kindLiteral)) {
            throw new SemanticException(ARRAY_ACCESS_MARKER + " expects an index and a literal access kind",
                    call.getPos());
        }
        long kind = kindLiteral.getValue();
        if (kind < CollectionElementExpr.SPARK_ARRAY_ACCESS_SUBSCRIPT_ANSI
                || kind > CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_LEGACY) {
            throw new SemanticException("invalid " + ARRAY_ACCESS_MARKER + " kind " + kind, call.getPos());
        }
        node.setChild(1, call.getChild(0));
        node.setSparkArrayAccess((int) kind);
        node.setZeroBasedSubscript(false);
        node.setSparkElementAt(false);
        node.setSparkElementAtTry(false);
        node.setSparkElt(false);
    }

    // ================================================== ExpressionAnalyzer.Visitor (F13g, F13j, F13k, F13m, F13n)

    /**
     * Spark's StringRegexExpression implicitly casts both operands to STRING (ImplicitCastInputTypes), so
     * {@code 'abc' like 1} is {@code 'abc' like '1'} and false (measured ansi_an_74); StarRocks otherwise rejects the
     * integer operand. Call site gate: {@code node.getDialectContext() != null}.
     */
    public static void analyzeLike(LikePredicate node, Bridge bridge) {
        SparkSemantics semantics = SparkSemantics.of(node);
        if (semantics == null) {
            return;
        }
        SparkFunctionRewriter.Context rewriteContext = bridge.rewriteContext(semantics);
        node.setChild(0, SparkFunctionRewriter.likeOperand(node.getChild(0), rewriteContext));
        node.setChild(1, SparkFunctionRewriter.likeOperand(node.getChild(1), rewriteContext));
    }

    /**
     * The argument analysis of coalesce/ifnull/if/concat/days_add/days_sub, the in-place rewrite and the alignment
     * check of a Spark call. Precondition (call site gate): {@code node.isSparkDialect()}.
     *
     * @param fnName the visitor's local {@code fnName} (node.getFunctionName() read at the top of visitFunctionCall)
     * @return true when the call was rewritten in place and the caller has to return
     *         {@code visitFunctionCall(node, scope)}; false when the call passed the alignment check and the native
     *         resolution continues
     */
    public static boolean rewriteFunctionCall(FunctionCallExpr node, String fnName, Bridge bridge) {
        // the argument types of coalesce/ifnull/if/concat and of the days_add/days_sub calls the parser builds for
        // date_add/date_sub, before the rewrite that depends on those types
        SparkExpressionAnalysis.analyzeFunctionArguments(node);
        // rewrites that depend on the argument types, in place like the native date_part rewrite; the semantics are
        // the snapshot the parser attached to the call, whatever the session is by now
        if (SparkFunctionRewriter.rewriteInPlace(node, bridge.rewriteContext(node.getSparkSemantics()))) {
            return true;
        }
        // a call that no disposition covers must not silently run the StarRocks function. A rewritten call is
        // revisited by the caller under its target name (spark_* or a StarRocks name with a disposition); a name
        // StarRocks does not have is left to the resolver.
        SparkFunctionAlignment.checkAligned(fnName);
        return false;
    }

    /**
     * Resolves a call whose return type the rewrite pinned (the overloads differ only in it). Precondition (call site
     * gate): {@code node.getSparkPinnedReturnType() != null}.
     *
     * @return the resolved copy with the pinned return type, or null when no overload matches (the caller then
     *         raises "No matching function", as before)
     */
    public static Function resolvePinned(FunctionCallExpr node, String fnName, Type[] argumentTypes) {
        // the ordinary resolution cannot tell the overloads apart and returns the first one identical on the
        // arguments
        Function fn = SparkFunctionResolution.getPinnedFunction(fnName, argumentTypes, node.getSparkPinnedReturnType());
        if (fn != null) {
            fn = fn.copy();
            // the registered signature may carry a wildcard return type (e.g. DECIMAL128 for a DECIMAL target or a
            // variadic element type); the concrete Spark return type is the pinned one
            fn.setRetType(node.getSparkPinnedReturnType());
            // a wildcard DECIMAL argument (spark_cast_integral's DECIMAL128 source) would be rejected by the plan
            // time implicit cast rule; the rewrite already built the concrete DECIMAL argument
            SparkFunctionResolution.bindPinnedDecimalArgs(fn, argumentTypes);
        }
        return fn;
    }

    // ================================================== stored definitions (batch 7, R2 and R3)

    /**
     * The StarRocks SQL of a call whose return type a Spark rewrite pinned, for a view or materialized view
     * definition ({@link SparkPinnedReturnTypes#print}). Precondition (call site gate in
     * {@code AST2StringVisitor.visitFunctionCall}): {@code node.getSparkPinnedReturnType() != null}; a native call
     * never has a pinned type.
     */
    public static String printPinnedCall(FunctionCallExpr node, java.util.function.Function<Expr, String> visit) {
        return SparkPinnedReturnTypes.print(node, visit);
    }

    /**
     * Pins the type of a stored pinned call again when its marker is analyzed ({@link SparkPinnedReturnTypes#restore}).
     * Called from {@code ExpressionAnalyzer.visitCastExpr} for a CAST whose child is a CAST of a call; like
     * {@link #groupRaisingConjuncts} it decides on the expression, because the stored definition is analyzed without
     * a Spark dialect context, and it changes nothing unless the call is one of the Spark functions that pin their
     * return type ({@link SparkPinnedReturnTypes#PINNING_FUNCTIONS}) under the same CAST twice.
     */
    public static void restorePinnedReturnType(CastExpr outer, Type castType) {
        SparkPinnedReturnTypes.restore(outer, castType);
    }

    /**
     * A materialized view created in a Spark session (possible before 2026-11-29) keeps the StarRocks SQL of its
     * analyzed Spark query as the original definition as well. The original definition is the one
     * {@code MaterializedView#initDefineQueryParseNode} parses again (in the StarRocks dialect) for the text based
     * query rewrite and for ADD/DROP COLUMN; the Spark text it would hold otherwise reads as a native query there
     * ({@code avg(v)} the native avg), so a native query of the same text would be answered from the Spark results.
     * Precondition (call site gate in {@code MaterializedViewAnalyzer}): the statement is
     * {@code ParsedDialect.SPARK}.
     */
    public static void freezeMaterializedViewDefinition(CreateMaterializedViewStatement statement) {
        statement.setOriginalViewDefineSql(statement.getInlineViewDef());
    }

    /**
     * Spark's class for a function the catalog does not resolve; a function only a later Spark version has (try_mod,
     * try_to_date) is exactly that on Spark 3.5.2 (tools/spark-compat/diff/results/spark_LEGACY.jsonl lines 178 and
     * 182). Runs on the error path only; returns {@code msg} unchanged for a non-Spark call.
     */
    public static String unresolvedMessage(FunctionCallExpr node, String msg) {
        return node.isSparkDialect() ? "[UNRESOLVED_ROUTINE] " + msg : msg;
    }

    /**
     * The named_struct duplicate field message: Spark creates the struct but rejects any access by that name. Runs on
     * the error path only; returns {@code message} unchanged for a non-Spark call.
     */
    public static String decorateMessage(FunctionCallExpr node, String message) {
        if (!node.isSparkDialect()) {
            return message;
        }
        return message + ". Spark creates the struct but any reference to the duplicate "
                + "field fails with AMBIGUOUS_REFERENCE_TO_FIELDS";
    }

    /**
     * A Spark analytic call whose argument the bottom-up analysis replaced (a Spark CAST becomes a function call)
     * still holds the unanalyzed node; refresh it. An analyzed call keeps its own children. The native dialect never
     * replaces a child during the analysis, and the gate below is false for it.
     */
    public static void beforeAnalytic(AnalyticExpr node) {
        if (node.getFnCall().getFn() == null
                && (SparkSemantics.of(node) != null || node.getFnCall().isSparkDialect())) {
            node.syncWithChildren();
        }
    }

    private static boolean isBinaryIf(FunctionCallExpr call) {
        return "if".equalsIgnoreCase(call.getFunctionName()) && call.getChildren().size() == 3
                && (call.getChild(1).getType().isBinaryType() || call.getChild(2).getType().isBinaryType());
    }

    // the units that keep a DATE a DATE (P31-30)
    private static final Set<String> DATE_UNITS = Set.of("YEAR", "QUARTER", "MONTH", "WEEK", "DAY");

    // the units of Spark's year-month intervals
    private static final Set<String> YEAR_MONTH_UNITS = Set.of("YEAR", "QUARTER", "MONTH");

    /**
     * Batch 31 P31-56 (R3 P1-02, P1-03): a STRING next to an INTERVAL (measured on 3.5.2 and 4.2.0). With a
     * year-month interval Spark has no common type: BINARY_OP_DIFF_TYPES in every mode ({@code INTERVAL '2' YEAR +
     * '3-3'}; the string is a "DOUBLE" in 3.5 without ANSI, a "STRING" otherwise). With a day-time interval the string
     * is Spark's cast to TIMESTAMP, which raises CAST_INVALID_INPUT with ANSI
     * ({@code '4 11:11' - INTERVAL '4 22:12' DAY TO MINUTE}) and is NULL without; the StarRocks cast was NULL in
     * both modes.
     */
    private static void stringIntervalOperand(TimestampArithmeticExpr interval, Bridge bridge) {
        Expr operand = interval.getChild(0);
        if (operand.getType() == null || !operand.getType().isStringType()) {
            return;
        }
        SparkSemantics semantics = SparkSemantics.of(interval);
        String unit = interval.getTimeUnitIdent() == null ? "" : interval.getTimeUnitIdent().toUpperCase(Locale.ROOT);
        if (YEAR_MONTH_UNITS.contains(unit)) {
            String other = !semantics.isV42() && !semantics.ansi() ? "DOUBLE" : "STRING";
            String intervalType = "INTERVAL " + unit;
            throw new SemanticException("[DATATYPE_MISMATCH.BINARY_OP_DIFF_TYPES] Cannot resolve \"%s\" due to data "
                    + "type mismatch: the left and right operands of the binary operator have incompatible types "
                    + "(\"%s\" and \"%s\").%s", SparkErrorText.sql(interval),
                    interval.isIntervalFirst() ? intervalType : other,
                    interval.isIntervalFirst() ? other : intervalType,
                    semantics.isV42() ? " SQLSTATE: 42K09" : "");
        }
        Expr converted = SparkTypeCoercion.castTo(operand, DateType.DATETIME, semantics.ansi());
        if (converted != operand) {
            bridge.analyze(converted);
            interval.setChild(0, converted);
        }
    }

    private static void checkIntervalOperand(TimestampArithmeticExpr interval) {
        Expr operand = interval.getChild(0);
        Type type = operand.getType();
        if (type == null || type.isNull() || type.isStringType() || type.isDateType()) {
            return;
        }
        if (type.isNumericType() || type.isBoolean() || type.isBinaryType() || type.isComplexType()) {
            boolean v42 = SparkSemantics.of(interval).isV42();
            throw new SemanticException("[DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve \"%s\" due to data "
                    + "type mismatch: %s requires the \"(TIMESTAMP OR TIMESTAMP WITHOUT TIME ZONE)\" type, however "
                    + "\"%s\" has the type \"%s\".%s", SparkErrorText.sql(interval),
                    v42 ? "The first parameter" : "Parameter 1", SparkErrorText.sql(operand),
                    SparkExpressionAnalysis.sparkTypeName(type), v42 ? " SQLSTATE: 42K09" : "");
        }
    }

    /**
     * Batch 31 (audit-b31-fix3.md, P31-9, Q-C): {@code EXISTS (SELECT count(*) FROM t2 WHERE t2.c1 = t1.c1)} is true
     * for every row in Spark 4.2.0 (exists-count-bug.sql; 3.5.2 still has the count bug, see the check below): an
     * aggregate without GROUP BY, HAVING, LIMIT 0 or OFFSET returns exactly one row. StarRocks decorrelated it as a
     * semi join on the rows of t2 and lost the outer rows without a match. The subquery is analyzed first (an unknown
     * column still fails), then the predicate becomes TRUE ({@code NOT EXISTS} FALSE). Null when the subquery is not
     * such an aggregate.
     */
    static Expr existsOfOneRow(ExistsPredicate exists) {
        if (!existsSemantics(exists).isV42()) {
            // Spark 3.5.2 keeps the legacy count bug: EXISTS (SELECT count(*) ... correlated) is false for an outer row
            // without a match, as StarRocks already returns (measured, exists-count-bug.sql is a 4.x file)
            return null;
        }
        if (!(exists.getChild(0) instanceof com.starrocks.sql.ast.expression.Subquery subquery)
                || !(subquery.getQueryStatement().getQueryRelation()
                instanceof com.starrocks.sql.ast.SelectRelation select)) {
            return null;
        }
        if (select.getAggregate() == null || select.getAggregate().isEmpty() || select.getGroupByClause() != null
                || (select.getGroupBy() != null && !select.getGroupBy().isEmpty())
                || (select.getHaving() != null && !SparkGroupingClauses.isOneRow(select))) {
            return null;
        }
        if (select.hasLimit() && (select.getLimit().getLimit() == 0 || select.getLimit().getOffset() > 0)) {
            return null;
        }
        return new BoolLiteral(!exists.isNotExists());
    }

    /**
     * Batch 27 Z10/Z11: the DISTRIBUTE BY, subquery SORT BY / CLUSTER BY and repartition hint columns of a Spark query
     * block are analyzed and discarded (SparkDroppedClauses). Called by QueryAnalyzer after the SelectAnalyzer; a
     * block of the StarRocks parser has no dialect context and returns at once.
     */
    public static void analyzeDroppedClauses(com.starrocks.sql.ast.SelectRelation relation, Scope orderScope,
                                             ConnectContext session) {
        if (relation.getDialectContext() instanceof SparkSemantics) {
            SparkDroppedClauses.analyze(relation, orderScope, session);
        }
    }

    /**
     * spark_collect_set(value, dedup_nan): the second argument is a constant BOOLEAN that is not collected
     * (SparkFunctionRewriter#rewriteCollectSet). Former Visitor#isCollectSetWithDedupNan; the name test fails first
     * for every native aggregate.
     */
    public static boolean isCollectSetWithDedupNan(String fnName, int start, FunctionCallExpr node) {
        return fnName.equals(FunctionSet.SPARK_COLLECT_SET) && start == 2 && node.getChildren().size() == 2
                && node.getChild(1) instanceof BoolLiteral;
    }

    // ===================================================================================== QueryAnalyzer (F18e)

    /**
     * An argument after the first of a PIVOT measure, for a Spark call. A constant (the eval_mode of
     * spark_sum/spark_avg, a percentage, the dedup_nan of spark_collect_set) stays as it is. An argument that reads a
     * column, the ordering of max_by(x, y) or the second column of corr(x, y), becomes CASE WHEN whenExpr THEN arg END
     * like the first one: these aggregates skip a row whose argument is NULL, so only the rows of the pivot value
     * count. Spark rewrites every argument of the aggregate the same way.
     *
     * @return the argument, or null for a call of another dialect, which accepts constants only (QueryAnalyzer)
     */
    public static Expr pivotArgument(FunctionCallExpr measure, Expr arg, Expr whenExpr) {
        if (!measure.isSparkDialect()) {
            return null;
        }
        return arg.isConstant() ? arg
                : new CaseExpr(null, Lists.newArrayList(new CaseWhenClause(whenExpr.clone(), arg)), null);
    }

    /**
     * The rewritten DISTINCT measure of a Spark PIVOT is a Spark call for the plan check that rejects a DISTINCT the
     * backend would ignore (SparkDistinctAggChecker). Set after the analysis: its name and arguments are the rewritten
     * ones already, so the analysis must not rewrite them again.
     */
    public static void keepPivotDistinctMarker(FunctionCallExpr measure, FunctionCallExpr rewritten) {
        if (measure.isSparkDialect() && rewritten.isDistinct()) {
            rewritten.setSparkSemantics(measure.getSparkSemantics());
        }
    }

    /**
     * Batch 33 (audit-b33-fix1.md): the names of a Spark query block that need the columns of its FROM clause, the
     * stars among the arguments of a function (P31-103) and the references to an alias that a generator of the SELECT
     * list has as a column too (P31-104). Called by QueryAnalyzer before it rewrites the aliases.
     */
    public static void resolveSelectNames(SelectRelation select, Scope sourceScope) {
        if (select.getDialectContext() instanceof SparkSemantics) {
            SparkStarCall.expandAll(select, sourceScope);
            SparkLateralAliases.resolve(select, sourceScope);
        }
    }

    /**
     * The input columns a Spark PIVOT does not group by; null for another dialect, where QueryAnalyzer goes by the
     * names of {@code PivotRelation#getUsedColumns}. Batch 33 (audit-b33-fix1.md, P31-101): Spark groups by the output
     * of the input without the references of the pivot columns and of the aggregates (3.5.2 Analyzer.scala ResolvePivot,
     * 4.2.0 PivotTransformer.scala), so a column read at any depth counts, as e and s do in {@code sum(e * s)}, where
     * getUsedColumns sees the direct arguments only and split the rows by e and s. The columns are compared by
     * identity: of the columns c of both sides of a join only the one that is read is left out.
     *
     * <p>Called before the group by columns are analyzed: the references of {@code state} are then those of the
     * aggregates, the pivot columns and the pivot values, which are literals.
     */
    public static Set<Field> pivotUsedFields(PivotRelation node, AnalyzeState state, Scope queryScope) {
        if (!(node.getDialectContext() instanceof SparkSemantics)) {
            return null;
        }
        Set<Field> used = Collections.newSetFromMap(new IdentityHashMap<>());
        for (FieldId id : state.getColumnReferences().values()) {
            // a lambda argument and a column of an outer query are fields of another scope
            if (id.getRelationId().equals(queryScope.getRelationId())) {
                used.add(queryScope.getRelationFields().getFieldByIndex(id.getFieldIndex()));
            }
        }
        return used;
    }

    // ======================================================= PlanFragmentBuilder.createPhysicalPlan (F45, solution A)

    /**
     * Regroups the conjuncts of every plan node so that a raising Spark conjunct is evaluated inside one AND with the
     * guards the optimizer ordered before it (batch5a-isolation.md section 3, audit-b5a-conjuncts.md). Called once
     * per plan between createOutputFragment and finalizeFragments.
     *
     * <p>There is no session gate: whether a conjunct raises is read from the expression
     * ({@link SparkRaisingFunctions#containsRaisingFunction(Expr)}, the ANSI eval_mode on the node), so a Spark
     * view analyzed under ANSI keeps the grouping in a LEGACY or StarRocks session (review R6). The StarRocks
     * dialect never produces such a node, so its plans are never changed; the cost there is one walk over the
     * conjunct expressions of the plan.
     */
    public static void groupRaisingConjuncts(ExecPlan plan) {
        SparkConjunctGrouping.apply(plan);
    }

    // =============================================== ScalarOperatorsReuse.collectCommonSubScalarOperators (R6)

    /**
     * Whether a common subexpression candidate whose every occurrence is evaluated conditionally (a later branch of
     * CASE/IF/IFNULL/NULLIF/COALESCE, the right side of AND/OR, a lambda body) must stay in its branches instead of
     * being hoisted into the common map, which the backend evaluates on every row before the outputs.
     *
     * <p>There is no session gate: whether the candidate raises is read from the operator
     * ({@link SparkRaisingFunctions#containsRaisingFunction(ScalarOperator)}: the ANSI eval_mode on the call, the
     * always raising functions, the raising array accesses), so a Spark view analyzed under ANSI keeps its branches
     * in a LEGACY or StarRocks session (review R6, batch5b-T5.md section 1). The session rule
     * ({@code ScalarOperatorsReuse.allowThrowException}) is unchanged and still covers every candidate of a Spark
     * ANSI or MODE_ALLOW_THROW_EXCEPTION statement. The StarRocks dialect never produces such an operator, so the
     * answer is always false there and its plans are unchanged; the cost is one walk over each conditionally
     * referenced common candidate, at plan time only.
     */
    public static boolean keepInConditionalBranch(ScalarOperator candidate) {
        return SparkRaisingFunctions.containsRaisingFunction(candidate);
    }

    // ==================================================== PushDownAggregateCollector.canPushDown (batch 9, L5)

    // ================================================== temporary tables (batch 11, D1165-D1174)

    /**
     * Whether a lookup of the session's temporary tables skips this table name (D1171): the Spark dialect resolves a
     * reference written with a database name ({@code db.t}) to the permanent table only. Called by the two native
     * lookups of the temporary tables, {@code QueryAnalyzer.resolveTable} and {@code MetaUtils.getSessionAwareTable}
     * (which the INSERT/UPDATE/DELETE targets and the DDL/SHOW statements use). Gate: only a Spark builder gives a
     * name the qualified position ({@link SparkTemporaryTables#referencePosition}), so a native name returns false.
     */
    public static boolean skipsTemporaryTable(com.starrocks.catalog.TableName tableName) {
        return SparkTemporaryTables.skipsTemporaryTable(tableName);
    }

    /**
     * The lookup of the session's temporary tables in {@code QueryAnalyzer.resolveTable}: as
     * {@link #skipsTemporaryTable}, and in addition a table reference in the body of a view that a Spark statement
     * expands never resolves to a temporary table, with or without a database name (Q6 of batch 11). Gate: the
     * session's dialect is Spark and a view is being expanded; a native session returns false.
     */
    public static boolean skipsTemporaryTableInQuery(com.starrocks.catalog.TableName tableName,
                                                     ConnectContext session) {
        return SparkTemporaryTables.skipsTemporaryTableInQuery(tableName, session);
    }

    /**
     * D1167/D1168: a Spark DELETE or UPDATE of a temporary table is rejected. Called by DeleteAnalyzer and
     * UpdateAnalyzer once the target is resolved; a statement the StarRocks parser built returns at once.
     */
    public static void checkTemporaryTableWrite(com.starrocks.sql.ast.StatementBase statement,
                                                com.starrocks.catalog.Table table, String operation) {
        SparkTemporaryTables.checkWrite(statement, table, operation);
    }

    /**
     * REPLACE TEMP TABLE: drops the session's table that the statement replaces, right before the native creation
     * (DDLStmtExecutor for the column list form, StmtExecutor.createTableCreatedByCTAS for AS query). Any other
     * statement, a native one included, returns at once.
     */
    public static void dropReplacedTemporaryTable(com.starrocks.sql.ast.CreateTableStmt stmt, ConnectContext context) {
        SparkTemporaryTables.dropReplacedTable(stmt, context);
    }

    /**
     * Whether the aggregate push down below a join of this candidate has to be refused: an aggregate argument or a
     * grouping key would be evaluated below the join, for the rows the join removes, and it can raise
     * ({@link SparkAggregatePushDownGuard}). Spark evaluates them after the join only, so with ANSI on
     * {@code max(cast(s as int))} raised {@code [CAST_INVALID_INPUT]} for a row that the join filters out
     * (batch9-l2-l5.md section 1). The context holds the calls with the projections down to the push down target
     * inlined, and for a CASE/IF argument the branches that the rewriter pushes down.
     *
     * <p>There is no session gate: the answer is read from the operators (the ANSI eval_mode on a call, the always
     * raising functions, the raising array accesses), which the StarRocks dialect never produces, so a native plan is
     * unchanged; the cost is one walk over the arguments and keys of each candidate, at plan time only. The other
     * caller of the collector's helpers, {@code SemiJoinDeduplicateRule}, only adds a DISTINCT aggregate on the
     * scan's output columns (no aggregate call, no expression), so it has nothing to evaluate and needs no hook.
     */
    public static boolean blocksAggregatePushDown(AggregatePushDownContext context) {
        return SparkAggregatePushDownGuard.blocks(context.aggregations.values(), context.groupBys.values());
    }

    // ======================================================= ExpressionStatisticCalculator.visitCall (audit-plan-impact)

    /**
     * The native operator whose statistics estimate a Spark dialect call ({@link SparkStatisticsEquivalents}), or
     * null. The estimate keys on the native function names, so without it a {@code spark_*} call has unknown
     * statistics and the join reorder can pick a many-to-many join (spark-sql-perf q24a/q24b).
     *
     * <p>There is no session gate: the answer is read from the call name, and only a name with the
     * {@code spark_} prefix is looked up, which the StarRocks dialect never produces (the native functions have
     * no such name), so a native plan is unchanged; the cost is one prefix check per estimated call, at plan time
     * only.
     */
    public static ScalarOperator statisticsEquivalent(CallOperator call) {
        return SparkStatisticsEquivalents.of(call);
    }

    // ============================================================= DecodeCollector (low cardinality, audit-plan-impact)

    /**
     * Whether a Spark dialect string function may be evaluated on the dictionary of a low cardinality column, like
     * the native functions of {@code DecodeCollector.LOW_CARD_STRING_FUNCTIONS}: spark_upper and spark_lower
     * (upper/ucase and lower/lcase), a deterministic value to value mapping that never raises, so evaluating it on
     * each dictionary value is the per row result. A function that can raise (an ANSI conversion) is not listed:
     * the dictionary holds values that no surviving row may have.
     *
     * <p>No session gate: the answer is read from the function name; no native function has these names.
     */
    public static boolean isLowCardinalityStringFunction(String fnName) {
        return SparkFunctionNames.DICT_OPTIMIZE.contains(fnName);
    }
}
