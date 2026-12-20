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
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LambdaFunctionExpr;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.TypeDef;
import com.starrocks.type.IntegerType;
import com.starrocks.type.VarcharType;

import java.util.List;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.alias;
import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.arith;
import static com.starrocks.connector.parser.spark.function.SparkExprs.bool;
import static com.starrocks.connector.parser.spark.function.SparkExprs.caseWhen;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cast;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cmp;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constInt;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.iff;
import static com.starrocks.connector.parser.spark.function.SparkExprs.isNotNull;
import static com.starrocks.connector.parser.spark.function.SparkExprs.isNull;
import static com.starrocks.connector.parser.spark.function.SparkExprs.lambda;
import static com.starrocks.connector.parser.spark.function.SparkExprs.lit;
import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;
import static com.starrocks.connector.parser.spark.function.SparkExprs.or;
import static com.starrocks.connector.parser.spark.function.SparkExprs.sparkFn;

/**
 * Array, map and higher-order functions of the Spark adapter, see {@link Spark2SRFunctionCallTransformer}.
 */
final class SparkCollectionFunctions {
    private static final String LAMBDA_ARG = "_spark_v";

    private SparkCollectionFunctions() {
    }

    static void registerAll() {
        registerHigherOrder();
        registerSorting();
        registerArrays();
        registerElementAccess();
    }

    private static boolean isLambda(Expr e, int parameters) {
        // the children of a lambda are the body followed by the parameters
        return e instanceof LambdaFunctionExpr && e.getChildren().size() == parameters + 1;
    }

    private static IntLiteral intLit(long value) {
        return new IntLiteral(value, IntegerType.INT);
    }

    /**
     * Batch 31 P31-37 (R2 P0-06/P0-47/P0-48): Spark's array_join casts the elements to STRING, so a BOOLEAN, DOUBLE,
     * FLOAT or TIMESTAMP element is written as Spark writes it ({@code array_join(array(true, false), ', ')} is
     * {@code true, false}, {@code array_join(array(2.0D, 1.0D), ', ')} is {@code 2.0, 1.0}); the native function
     * wrote 1, 0 and 2, 1. Each element goes through the Spark CAST to STRING (the analysis time marker
     * SparkFunctionRewriter#CAST_STRING_SOURCE_MARKER, an identity for a string element) in an array_map.
     */
    private static Expr sparkStringElements(Expr array) {
        return fn("array_map", lambda(LAMBDA_ARG, v -> {
            CastExpr cast = new CastExpr(new TypeDef(VarcharType.VARCHAR), v);
            cast.setDialectContext(SparkSemantics.current());
            return sparkFn(SparkFunctionRewriter.CAST_STRING_SOURCE_MARKER, Lists.newArrayList(cast), v.getPos());
        }), array);
    }

    private static void registerHigherOrder() {
        register("array_join", c -> {
            if (c.size() != 2 && c.size() != 3) {
                return null;
            }
            List<Expr> args = Lists.newArrayList(sparkStringElements(c.arg(0)), c.arg(1));
            if (c.size() == 3) {
                args.add(c.arg(2));
            }
            return fn("array_join", args);
        });
        // trap 18: transform/filter/exists take the array first, the StarRocks functions the lambda first
        register("transform", c -> {
            if (c.size() != 2) {
                return null;
            }
            if (isLambda(c.arg(1), 1)) {
                return fn("array_map", c.arg(1), c.arg(0));
            }
            if (isLambda(c.arg(1), 2)) {
                // transform(arr, (x, i) -> ...): i is the 0-based position
                Expr last = cast(IntegerType.INT, arith(ArithmeticExpr.Operator.SUBTRACT,
                        fn("array_length", c.copy(0)), lit(1)));
                return fn("array_map", c.arg(1), c.arg(0), fn("array_generate", intLit(0), last, intLit(1)));
            }
            return c.unsupported("transform needs a lambda with one or two parameters");
        });
        register("filter", c -> {
            if (c.size() != 2) {
                return null;
            }
            if (isLambda(c.arg(1), 1)) {
                return fn("array_filter", c.arg(0), c.arg(1));
            }
            return c.unsupported("filter needs a lambda with one parameter");
        });
        // fix9 P31-74 (R4 P2): a second argument that is not a lambda is the body of a lambda in Spark, the same for
        // every entry: map_filter(m, true) is m and map_filter(m, false) {} (measured on 3.5.2 and 4.2.0), where the
        // StarRocks map_filter wants an ARRAY of BOOLEAN. It becomes that array, one value per entry; a body that is
        // not a BOOLEAN stays UNEXPECTED_INPUT_TYPE (SparkExpressionAnalysis#checkMapFilterFunction)
        register("map_filter", c -> c.size() == 2 && !(c.arg(1) instanceof LambdaFunctionExpr)
                ? sparkFn("map_filter", Lists.newArrayList(c.arg(0), fn("array_repeat", c.arg(1),
                        fn("map_size", c.copy(0)))), c.pos()) : null);
        register("exists", c -> c.size() == 2 && isLambda(c.arg(1), 1) ? fn("any_match", c.arg(1), c.arg(0)) : null);
        register("forall", c -> c.size() == 2 && isLambda(c.arg(1), 1) ? fn("all_match", c.arg(1), c.arg(0)) : null);
    }

    /** The elements of the array that are not NULL (or the NULLs). */
    private static Expr nonNulls(Expr array) {
        return fn("array_filter", array, lambda(LAMBDA_ARG, v -> isNotNull(v)));
    }

    private static Expr nulls(Expr array) {
        return fn("array_filter", array, lambda(LAMBDA_ARG, v -> isNull(v)));
    }

    private static void registerSorting() {
        // trap 15: array_sort puts NULL last in Spark, first in StarRocks
        register("array_sort", c -> {
            if (c.size() != 1) {
                return null;
            }
            return fn("array_concat", fn("array_sort", nonNulls(c.arg(0))), nulls(c.copy(0)));
        });
        // sort_array(arr[, asc]): NULL first when ascending, last when descending
        register("sort_array", c -> {
            if (c.size() == 1) {
                return fn("array_sort", c.arg(0));
            }
            if (c.size() != 2) {
                return null;
            }
            if (!(c.arg(1) instanceof BoolLiteral)) {
                return c.unsupported("the sort order of sort_array must be a constant");
            }
            if (((BoolLiteral) c.arg(1)).getValue()) {
                return fn("array_sort", c.arg(0));
            }
            return fn("array_concat", fn("reverse", fn("array_sort", nonNulls(c.arg(0)))), nulls(c.copy(0)));
        });
    }

    /**
     * {@code size(array(...))} / {@code size(map(...))} with a constructor argument: the Spark size call, whose fold to
     * the element count the analysis decides with the real types (batch 24, {@link SparkConstructorSize}); null for
     * any other argument.
     */
    private static Expr constructorSize(Spark2SRFunctionCallTransformer.Call c, Expr call) {
        if (c.size() != 1 || (!(c.arg(0) instanceof ArrayExpr) && !(c.arg(0) instanceof MapExpr))) {
            return null;
        }
        return SparkConstructorSize.defer(call, c.arg(0));
    }

    private static void registerArrays() {
        alias("flatten", "array_flatten");
        register("array", c -> new ArrayExpr(null, c.args(), c.pos()));
        register("cardinality", c -> {
            Expr size = sparkFn("size", c.args(), c.pos());
            Expr deferred = constructorSize(c, size);
            return deferred != null ? deferred : size;
        });
        // batch 16, narrowed in batch 24: Spark's ConstantFolding replaces size(array(...)) and size(map(...)) of a
        // constructor of side effect free elements by the number of its elements, without evaluating it:
        // size(map(f, 1, f, 2)) is 2 although the keys repeat, size(map(f + 0, 1, f + 0, 2)) builds the map and
        // raises DUPLICATED_MAP_KEY (3.5.2 and 4.2.0, audit-b24.md). The analysis decides it (SparkConstructorSize);
        // any other size runs the analysis rewrite of size
        register("size", c -> constructorSize(c, c.same()));
        // batch 22 (audit-b22.md): array_union is the distinct elements of the concatenation in both versions; the
        // array_distinct is a Spark call, so a FLOAT/DOUBLE array runs spark_array_distinct (SparkFunctionRewriter)
        register("array_union", c -> c.size() == 2
                ? sparkFn("array_distinct", Lists.newArrayList(fn("array_concat", c.arg(0), c.arg(1))), c.pos())
                : null);
        // trap 19: Spark returns NULL when the value is not found and the array has a NULL element, StarRocks
        // returns false; a NULL array or NULL search value is NULL in both
        register("array_contains", c -> {
            if (c.size() != 2) {
                return null;
            }
            Expr anyNull = or(isNull(c.copy(0)), isNull(c.copy(1)));
            // batch 22: a Spark call, so a FLOAT/DOUBLE element runs spark_array_contains (NaN equals NaN)
            Expr found = sparkFn("array_contains", Lists.newArrayList(c.copy(0), c.copy(1)), c.pos());
            Expr hasNull = cmp(BinaryType.GT, fn("array_length", nulls(c.copy(0))), lit(0));
            return caseWhen(anyNull, nul(), caseWhen(found, bool(true), caseWhen(hasNull, nul(), bool(false))));
        });
        // the position of a NULL search value is NULL in Spark, the position of a NULL element in StarRocks
        register("array_position", c -> c.size() == 2
                ? iff(isNull(c.arg(1)), nul(), sparkFn("array_position", Lists.newArrayList(c.arg(0), c.copy(1)),
                        c.pos())) : null);
        register("array_compact", c -> c.size() == 1
                ? fn("array_filter", c.arg(0), lambda(LAMBDA_ARG, v -> isNotNull(v))) : null);
        register("array_prepend", c -> c.size() == 2
                ? fn("array_concat", new ArrayExpr(null, SparkExprs.list(c.arg(1))), c.arg(0)) : null);
        // batch 31 P31-62: the key type is checked at analysis time (SparkFunctionRewriter#rewriteMapContainsKey),
        // which then runs array_contains(map_keys(m), key)
        register("map_contains_key", c -> c.size() == 2
                ? sparkFn("map_contains_key", Lists.newArrayList(c.arg(0), c.arg(1)), c.pos()) : null);
        // slice(arr, start, length): a negative start counts from the end
        register("slice", c -> {
            if (c.size() != 3) {
                return null;
            }
            Long start = constInt(c.arg(1));
            Long length = constInt(c.arg(2));
            if (length != null && length < 0) {
                // Spark rejects a negative length with "length must be greater than or equal to 0", StarRocks
                // returns an empty array; reject the constant form instead of silently returning []
                return c.unsupported("slice length must be greater than or equal to 0, Spark rejects a negative "
                        + "length");
            }
            if (start != null && start > 0) {
                return fn("array_slice", c.copy(0), c.copy(1), c.copy(2));
            }
            if (start != null && start == 0) {
                return c.unsupported("slice starts at 1, a start of 0 is an error in Spark");
            }
            Expr fromEnd = arith(ArithmeticExpr.Operator.ADD,
                    arith(ArithmeticExpr.Operator.ADD, fn("array_length", c.copy(0)), c.copy(1)), lit(1));
            Expr begin = start != null ? fromEnd
                    : iff(cmp(BinaryType.LT, c.copy(1), lit(0)), fromEnd, c.copy(1));
            // Spark yields an empty array when the computed start is below 1, while array_slice treats a negative
            // start as counting from the end; guard the lower bound explicitly
            Expr empty = fn("array_slice", c.copy(0), lit(1), lit(0));
            return iff(cmp(BinaryType.LT, begin, lit(1)), empty, fn("array_slice", c.copy(0), begin, c.copy(2)));
        });
    }

    private static void registerElementAccess() {
        // trap 8: a negative index counts from the end; the analyzer applies it once it knows the base is an array
        for (String name : new String[] {"element_at", "try_element_at"}) {
            register(name, c -> {
                if (c.size() != 2) {
                    return c.unsupported(c.name() + " expects two arguments");
                }
                CollectionElementExpr element = new CollectionElementExpr(c.arg(0), c.arg(1), false);
                element.setSparkElementAt(true);
                // try_element_at returns NULL on a failed access in both eval modes
                element.setSparkElementAtTry("try_element_at".equals(c.name()));
                return element;
            });
        }
        // get(arr, index) is the 0-based element access
        register("get", c -> {
            if (c.size() != 2) {
                return null;
            }
            CollectionElementExpr element = new CollectionElementExpr(c.arg(0), c.arg(1), false);
            element.setZeroBasedSubscript(true);
            return element;
        });
    }
}
