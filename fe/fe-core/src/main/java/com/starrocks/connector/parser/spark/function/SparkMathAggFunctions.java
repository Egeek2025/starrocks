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

package com.starrocks.connector.parser.spark.function;

import com.google.common.collect.Lists;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.Call;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FloatLiteral;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.InformationFunction;
import com.starrocks.sql.ast.expression.IsNullPredicate;

import java.util.ArrayList;
import java.util.List;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.alias;
import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.arith;
import static com.starrocks.connector.parser.spark.function.SparkExprs.bool;
import static com.starrocks.connector.parser.spark.function.SparkExprs.caseWhen;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cmp;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constInt;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.iff;
import static com.starrocks.connector.parser.spark.function.SparkExprs.isNotNull;
import static com.starrocks.connector.parser.spark.function.SparkExprs.list;
import static com.starrocks.connector.parser.spark.function.SparkExprs.lit;
import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;
import static com.starrocks.connector.parser.spark.function.SparkExprs.sparkFn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.str;

/**
 * Math, conditional, aggregate and miscellaneous functions of the Spark adapter, see
 * {@link Spark2SRFunctionCallTransformer}.
 */
final class SparkMathAggFunctions {
    private SparkMathAggFunctions() {
    }

    static void registerAll() {
        registerAliases();
        registerConditional();
        registerMath();
        registerAggregates();
        registerCollectingAggregates();
        registerRuntimeConcepts();
    }

    private static void registerAliases() {
        // trap 1: Spark stddev/std/variance are the sample versions, StarRocks' are the population versions
        alias("stddev", "stddev_samp");
        alias("std", "stddev_samp");
        alias("variance", "var_samp");
        alias("nvl", "ifnull");
        alias("mean", "avg");
        // try_sum/try_avg are the TRY forms of the aggregates: the analysis rewrite appends eval_mode TRY, so the
        // name only has to reach it (the sparkTryForm flag tells it apart from the raising call).
        register("try_sum", c -> tryAggregate(c, "sum"));
        register("try_avg", c -> tryAggregate(c, "avg"));
        // batch 28 (B1, audit-b28.md): bool_or/some/any and bool_and/every keep their Spark name until analysis, where
        // the argument type is known (SparkFunctionRewriter#rewriteBooleanAggregate): the native bool_or returned
        // false for a group without a non-NULL value, Spark returns NULL, and a non BOOLEAN argument is a Spark error.
        // The call stays a FunctionCallExpr, so the window form (OVER) is built like any other aggregate.
        for (String name : new String[] {"bool_or", "any", "some", "bool_and", "every"}) {
            register(name, Call::same);
        }
        alias("approx_percentile", "percentile_approx");
        // typeof is the StarRocks function of the same name; the analyzer folds it to a constant, and its name
        // comes from SparkTypeNames for a Spark dialect node
        alias("typeof", "typeof");
        // batch 24 (audit-b24.md 13.14): Spark's array_size is Size(child, legacySizeOfNull = false), so the size of an
        // array(...) constructor folds only as size() does (SparkConstructorSize); any other argument is array_length
        register("array_size", c -> c.size() == 1 && c.arg(0) instanceof ArrayExpr
                ? SparkConstructorSize.defer(SparkExprs.sparkFn("size", c.args(), c.pos()), c.arg(0))
                : Spark2SRFunctionCallTransformer.rename(c, "array_length"));
    }

    /** try_sum/try_avg: the aggregate of the name, flagged so the analyzer appends eval_mode TRY. */
    private static Expr tryAggregate(Call c, String starRocksName) {
        FunctionCallExpr renamed = new FunctionCallExpr(starRocksName, c.raw().getParams(), c.pos());
        renamed.setIgnoreNulls(c.raw().getIgnoreNulls());
        renamed.setSparkSemantics(SparkSemantics.current());
        renamed.setSparkTryForm(true);
        return renamed;
    }

    private static void registerConditional() {
        // nvl2(a, b, c) -> if(a is not null, b, c); the inner null check is built here, so it takes the snapshot
        // of the statement itself (SparkAstBuilder#visit stamps only the returned call)
        register("nvl2", c -> c.size() == 3
                ? iff(SparkExprs.sparkSnapshot(isNotNull(c.arg(0))), c.arg(1), c.arg(2)) : null);
        register("isnull", c -> c.size() == 1 ? new IsNullPredicate(c.arg(0), false) : null);
        register("isnotnull", c -> c.size() == 1 ? new IsNullPredicate(c.arg(0), true) : null);
        // equal_null(a, b) is the null safe equality
        register("equal_null", c -> c.size() == 2 ? cmp(BinaryType.EQ_FOR_NULL, c.arg(0), c.arg(1)) : null);
        // greatest/least keep their Spark names until analysis, where SparkFunctionRewriter#rewriteGreatestLeast
        // builds array_max/array_min over an ArrayExpr it creates. Rewriting them here would erase the difference
        // from a user written array_max(array(..)), whose array argument uses CreateArray's findWiderCommonType.
        // decode(expr, search, result, ..., default): the Oracle style decode with a null safe comparison; the
        // two argument decode(binary, charset) has no equivalent
        register("decode", c -> {
            if (c.size() < 3) {
                return c.unsupported("decode(binary, charset) is not supported, only the "
                        + "decode(expr, search, result, ...) form is");
            }
            List<CaseWhenClause> whens = new ArrayList<>();
            int i = 1;
            for (; i + 1 < c.size(); i += 2) {
                whens.add(new CaseWhenClause(
                        cmp(BinaryType.EQ_FOR_NULL, c.copy(0), c.arg(i)), c.arg(i + 1)));
            }
            Expr otherwise = i < c.size() ? c.arg(i) : null;
            return new CaseExpr(null, whens, otherwise);
        });
    }

    private static Expr tryArith(ArithmeticExpr.Operator op, Call c) {
        ArithmeticExpr expr = arith(op, c.arg(0), c.arg(1));
        expr.setDialectTryArithmetic(true);
        return expr;
    }

    private static void registerMath() {
        // shiftleft/shiftright/shiftrightunsigned (and the <<, >>, >>> operators of Spark 4.2, which the parser
        // builds as these calls): Java shifts on an INT or a BIGINT value and an INT amount, the result has the type
        // of the value. The operand types are known at analysis time only, SparkFunctionRewriter turns the call into
        // spark_shift_*. The StarRocks bit_shift_* functions differ (BIGINT amount, a TINYINT stays a TINYINT, no
        // modulo of the amount), which is the 124 that bit_shift_right_logical(-8, 1) returned for a TINYINT.
        for (String name : new String[] {"shiftleft", "shiftright", "shiftrightunsigned"}) {
            register(name, c -> c.size() == 2 ? SparkExprs.sparkFn(name, c.args(), c.pos()) : null);
        }
        // sign(NaN) is NaN in Spark and 0 in StarRocks; the result is DOUBLE in both (StarRocks returns FLOAT)
        register("signum", c -> c.size() == 1 ? fn("spark_sign", c.arg(0)) : null);
        register("sign", c -> c.size() == 1 ? fn("spark_sign", c.arg(0)) : null);
        register("try_divide", c -> c.size() == 2
                ? tryArith(ArithmeticExpr.Operator.DIVIDE, c) : null);
        // the TRY forms of the arithmetic operators: the analyzer picks the TRY eval mode of the spark_* function
        register("try_add", c -> c.size() == 2 ? tryArith(ArithmeticExpr.Operator.ADD, c) : null);
        register("try_subtract", c -> c.size() == 2 ? tryArith(ArithmeticExpr.Operator.SUBTRACT, c) : null);
        register("try_multiply", c -> c.size() == 2 ? tryArith(ArithmeticExpr.Operator.MULTIPLY, c) : null);
        // batch 28 (B5, audit-b28.md): mod(a, b) is Spark's Remainder, the % operator (operators.sql 56): the native
        // mod returned NULL for a zero divisor where Spark 4.2 ANSI raises REMAINDER_BY_ZERO, and kept the native types
        register("mod", c -> c.size() == 2 ? arith(ArithmeticExpr.Operator.MOD, c.arg(0), c.arg(1)) : null);
        // batch 31 P31-80 (R5 postgreSQL/numeric 560..566): div(a, b) is the div operator (IntegralDivide)
        register("div", c -> c.size() == 2 ? arith(ArithmeticExpr.Operator.INT_DIVIDE, c.arg(0), c.arg(1))
                : SparkP1Functions.wrongNumArgs(c, 2));
        // try_mod is a Spark 4.2 function; in 3.5 the name must not resolve through an alias of mod
        register("try_mod", c -> c.size() == 2 && SparkSemantics.current().isV42()
                ? tryArith(ArithmeticExpr.Operator.MOD, c) : null);
        // trap 16 is the return type of round(double), handled by the analyzer; so is the two argument
        // ceil/ceiling/floor (scale), Spark's RoundCeil/RoundFloor (batch 9, SparkFunctionRewriter#rewriteCeilFloor)

        // D1: Spark 3.5 (ansi=false) keeps NaN and +/-Infinity as values, while the StarRocks functions turn
        // them into NULL at the function boundary. The spark_* functions are the same implementations without
        // that check; the FE maps the name only for a Spark dialect statement, the default dialect keeps the
        // StarRocks name. ln/log10 are already aligned (only NaN/Infinity inputs differ from Spark, and they
        // propagate there too, so no mapping is needed).
        for (String name : new String[] {"sqrt", "asin", "acos", "exp", "cot", "log2", "sin", "cos", "tan",
                "atan", "sinh", "cosh", "tanh", "cbrt"}) {
            register(name, c -> c.size() == 1 ? fn("spark_" + name, c.args()) : null);
        }
        register("pow", c -> c.size() == 2 ? fn("spark_pow", c.args()) : null);
        register("power", c -> c.size() == 2 ? fn("spark_pow", c.args()) : null);
        register("atan2", c -> c.size() == 2 ? fn("spark_atan2", c.args()) : null);
        // the two argument log is the one that differs (base 1 is +Infinity and a NaN value is kept in Spark);
        // the one argument log is ln and already agrees
        register("log", c -> c.size() == 2 ? fn("spark_log", c.args()) : null);

        // Spark-only composite names: the backend runs the Spark 3.5.2 formula (D1), an expression built from
        // the StarRocks functions would apply their NaN/Infinity exit checks and lose the precision of expm1 /
        // log1p near zero.
        for (String name : new String[] {"acosh", "asinh", "atanh", "expm1", "log1p", "sec", "csc"}) {
            register(name, c -> c.size() == 1 ? fn("spark_" + name, c.args()) : null);
        }
        register("hypot", c -> c.size() == 2 ? fn("spark_hypot", c.args()) : null);
        // bit_get(x, pos): the bit at the position, counted from the least significant bit
        // batch 31 P31-61: the range of the position depends on the type of the value, known at analysis time
        // (SparkFunctionRewriter#rewriteBitGet)
        for (String name : new String[] {"bit_get", "getbit"}) {
            register(name, c -> c.size() == 2 ? sparkFn(SparkFunctionRewriter.BIT_GET_MARKER,
                    list(c.arg(0), c.arg(1), str(name)), c.pos()) : null);
        }
        // StarRocks seeds its own generator, so a seeded Spark sequence cannot be reproduced; the unseeded form is
        // the same pseudo random double in [0, 1)
        for (String name : new String[] {"rand", "random"}) {
            register(name, c -> {
                if (c.size() == 0) {
                    return null;
                }
                return c.unsupported(name + "(seed) is not supported: StarRocks seeds its own random generator, so "
                        + "the seeded sequence does not match Spark");
            });
        }
        // Box-Muller; the result is not reproducible with a seed, so randn(seed) is rejected
        register("randn", c -> {
            if (c.size() != 0) {
                return c.unsupported("randn(seed) is not reproducible in StarRocks");
            }
            return arith(ArithmeticExpr.Operator.MULTIPLY,
                    fn("sqrt", arith(ArithmeticExpr.Operator.MULTIPLY, lit(-2), fn("ln", fn("rand")))),
                    fn("cos", arith(ArithmeticExpr.Operator.MULTIPLY,
                            arith(ArithmeticExpr.Operator.MULTIPLY, lit(2), fn("pi")), fn("rand"))));
        });
        // isnan(NULL) is false; NaN is the only double that differs from itself
        register("isnan", c -> c.size() == 1
                ? fn("ifnull", cmp(BinaryType.NE, c.arg(0), c.copy(0)), bool(false)) : null);
        register("nanvl", c -> c.size() == 2
                ? iff(fn("ifnull", cmp(BinaryType.NE, c.arg(0), c.copy(0)), bool(false)), c.arg(1), c.copy(0)) : null);
    }

    private static void registerAggregates() {
        // count_if(cond), max_by, min_by, bool_or, corr, covar_*, stddev_pop, var_pop: same name, same meaning
        // Spark count(a, b, ...) counts the rows where every argument is not NULL
        register("count", c -> {
            if (c.isDistinct() || c.size() <= 1) {
                return null;
            }
            Expr allNotNull = isNotNull(c.copy(0));
            for (int i = 1; i < c.size(); i++) {
                allNotNull = SparkExprs.and(allNotNull, isNotNull(c.copy(i)));
            }
            return fn("count", iff(allNotNull, lit(1), nul()));
        });
        register("approx_count_distinct", c -> {
            // the relative standard deviation of Spark's HyperLogLog++ has no equivalent, it is dropped
            if (c.size() == 2) {
                return fn("approx_count_distinct", c.arg(0));
            }
            return null;
        });
        // Spark's percentile_approx/approx_percentile is rewritten at analysis time, where the argument types are
        // known: it becomes spark_percentile_approx (an exact port of Spark's QuantileSummaries) when the child
        // has a Spark type, and stays the native percentile_approx for the types Spark does not have. The
        // accuracy argument must reach analysis, so no parse time rule drops it.
        register("percentile", c -> {
            if (c.size() == 2 && !(c.arg(1) instanceof ArrayExpr)) {
                // batch 28 (B0, audit-b28.md section 0): Spark's Percentile folds the percentage at analysis time and
                // checks its range there (VALUE_OUT_OF_RANGE); PercentileCont is Percentile itself. The call takes the
                // analysis of percentile_cont WITHIN GROUP, so a constant expression is folded and a percentage that
                // cannot be folded never reaches the native aggregate as a computed column (BE SIGSEGV on
                // percentile(x, pi() / 2)); the native call used to receive the expression as it was.
                return SparkP1Functions.percentileContWithinGroup(c.arg(0), c.arg(1), false, null, null, c.pos());
            }
            return c.unsupported("percentile with a frequency or an array of percentages is not supported");
        });
        register("median", c -> c.size() == 1 ? fn("percentile_cont", c.arg(0), new FloatLiteral(0.5D)) : null);
        register("regr_count", c -> c.size() == 2 ? fn("count", iff(
                SparkExprs.and(isNotNull(c.arg(0)), isNotNull(c.arg(1))), lit(1), nul())) : null);
        register("regr_avgx", c -> c.size() == 2 ? fn("avg", iff(
                SparkExprs.and(isNotNull(c.arg(0)), isNotNull(c.arg(1))), c.copy(1), nul())) : null);
        register("regr_avgy", c -> c.size() == 2 ? fn("avg", iff(
                SparkExprs.and(isNotNull(c.arg(0)), isNotNull(c.arg(1))), c.copy(0), nul())) : null);

        // lag/lead tolerate the offset 0 and a negative offset in Spark, StarRocks requires a positive constant
        register("lag", SparkMathAggFunctions::offsetWindow);
        register("lead", SparkMathAggFunctions::offsetWindow);

        // first/last/first_value/last_value: an aggregate or a window function, which the call does not say until
        // the analyzer sees the OVER clause. The ignore-nulls argument becomes the flag the window function uses.
        // batch 28 (B7): any_value is Spark's First (AnyValue is RuntimeReplaceable by First(child, ignoreNulls))
        for (String name : new String[] {"first", "last", "first_value", "last_value", "any_value"}) {
            register(name, c -> {
                if (c.size() == 2) {
                    if (!(c.arg(1) instanceof BoolLiteral)) {
                        return c.unsupported(c.name() + " with a non-constant ignoreNulls argument");
                    }
                    FunctionCallExpr call = SparkExprs.sparkFn(c.name(), Lists.newArrayList(c.arg(0)), c.pos());
                    call.setIgnoreNulls(((BoolLiteral) c.arg(1)).getValue());
                    return call;
                }
                return null;
            });
        }
    }

    /**
     * lag/lead with a literal integer offset: offset 0 is the current row, and a negative offset is the other
     * function with the positive offset. A positive or non-literal offset is left as it is: the starrocks
     * analyzer rejects a non-literal offset, as Spark also needs a literal.
     *
     * <p>A negative offset is parsed as the multiplication {@code -1 * k}, see {@link SparkExprs#constInt}.
     */
    private static Expr offsetWindow(Call c) {
        if (c.size() < 2 || c.size() > 3) {
            return null;
        }
        Long offset = constInt(c.arg(1));
        if (offset == null || offset > 0) {
            return null;
        }
        if (offset == 0) {
            // the current row, the default value and IGNORE NULLS do not change it
            return c.arg(0);
        }
        List<Expr> args = new ArrayList<>();
        args.add(c.arg(0));
        args.add(lit(-offset));
        if (c.size() == 3) {
            args.add(c.arg(2));
        }
        FunctionCallExpr call = fn(c.name().equals("lag") ? "lead" : "lag", args);
        call.setIgnoreNulls(c.raw().getIgnoreNulls());
        return call;
    }

    private static void registerCollectingAggregates() {
        // trap 6: Spark's collect_list/collect_set/array_agg all drop NULL inputs
        register("collect_list", c -> collect(c, false));
        register("array_agg", c -> collect(c, false));
        register("collect_set", c -> collect(c, true));
        // an aggregate FILTER clause arrives as <agg>_if(args..., condition)
        register("collect_list_if", c -> collectIf(c, false));
        register("collect_set_if", c -> collectIf(c, true));
        // array_agg is Spark's alias of collect_list: its FILTER drops the rejected rows as well (the native
        // array_agg_if kept a NULL element for each of them, sr-fork-review C-01 / N-3)
        register("array_agg_if", c -> collectIf(c, false));
    }

    private static Expr collect(Call c, boolean distinct) {
        if (c.size() != 1) {
            return c.unsupported(c.name() + " expects exactly one argument");
        }
        return collectResult(c, c.arg(0), distinct || c.isDistinct());
    }

    private static Expr collectIf(Call c, boolean distinct) {
        if (c.size() != 2) {
            return c.unsupported(c.name() + " expects an argument and a filter");
        }
        // FILTER (WHERE cond) keeps the rows the condition accepts. The condition becomes a CASE whose ELSE is
        // NULL; spark_collect_list/spark_collect_set drop NULL inputs, so the rejected rows disappear.
        return collectResult(c, caseWhen(c.arg(1), c.arg(0), nul()), distinct || c.isDistinct());
    }

    /**
     * Spark drops NULL from collect_list/collect_set and returns an empty array for an empty group (an empty
     * input, or a group whose values are all NULL). Both behaviours are implemented natively by the
     * spark_collect_list/spark_collect_set aggregates, so a single aggregate call is enough: one pass over the
     * input, no array_remove pass and no coalesce around the result.
     */
    private static Expr collectResult(Call c, Expr value, boolean distinct) {
        if (distinct) {
            // marked as a Spark call: the analyzer adds the NaN handling of the version (dedup_nan) for DOUBLE and
            // FLOAT, see SparkFunctionRewriter#rewriteCollectSet
            return SparkExprs.sparkFn(FunctionSet.SPARK_COLLECT_SET, Lists.newArrayList(value), c.pos());
        }
        return fn("spark_collect_list", value);
    }

    private static void registerRuntimeConcepts() {
        // Spark runtime concepts without a StarRocks counterpart: partitions and input files
        register("spark_partition_id", c -> lit(0));
        register("input_file_name", c -> str(""));
        register("input_file_block_start", c -> lit(-1));
        register("input_file_block_length", c -> lit(-1));
        register("current_database", c -> new InformationFunction("DATABASE", c.pos()));
        register("current_schema", c -> new InformationFunction("DATABASE", c.pos()));
        register("current_catalog", c -> new InformationFunction("CATALOG", c.pos()));
        // StarRocks implements database() as an information function rather than a builtin, so the Spark
        // grammar builds a plain function call that the analyzer cannot resolve. The name is a StarRocks-only
        // function (Spark 3.5 has current_database only) and every mysql client runs SELECT DATABASE() after
        // USE, so it must keep working in a Spark session.
        register("database", c -> c.size() == 0 ? new InformationFunction("DATABASE", c.pos()) : null);
        // The same holds for the current-user names: the bare CURRENT_USER/USER keywords are handled by
        // SparkExprBuilder.visitCurrentLike, but the parenthesized spelling arrives here as a plain function
        // call and would otherwise fail to resolve. Use the same information functions as the keyword form so
        // that both spellings agree. A call with an argument is left as written, so the resolver reports it
        // instead of silently resolving it as the zero argument information function. session_user is not a
        // Spark 3.5.2 function (it fails as an unresolved routine), so it is registered for Spark 4.2 only, below.
        // Spark returns the bare user name ("app"), the StarRocks USER/CURRENT_USER the MySQL form
        // 'user'@'host', which a row filter such as current_user() = 'alice' never matches (N-I2 of the second
        // 2026-11-11 review): both names run SPARK_CURRENT_USER, folded at analysis to the user the statement
        // runs as.
        register("user", c -> c.size() == 0
                ? new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), c.pos()) : null);
        register("current_user", c -> c.size() == 0
                ? new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), c.pos()) : null);
        // session_user() is a Spark 4.0 function, the same CurrentUser expression as current_user(); Spark 3.5 has no
        // such function, so the call stays unregistered there and fails as an unresolved routine. The callback runs
        // at parse time, so the snapshot of the statement being parsed decides. The unparenthesized form is a column
        // when the query has one of that name, see SparkExprBuilder#visitColumnReference.
        register("session_user", c -> c.size() == 0 && SparkSemantics.current().isV42()
                ? new InformationFunction(FunctionSet.SPARK_CURRENT_USER.toUpperCase(), c.pos()) : null);
    }
}
