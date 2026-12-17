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

import com.google.common.collect.MapMaker;
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.DecimalLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FloatLiteral;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LargeIntLiteral;
import com.starrocks.sql.ast.expression.LiteralExpr;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.ArrayType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.MapType;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Batch 24 (drafts-p2/batch24-size-constructor.md, audit-b24.md section 13): whether Spark's optimizer folds
 * {@code size(array(...))} / {@code size(map(...))} of a constructor to its element count, decided at analysis time
 * with the real types. Spark 3.5.2 and 4.2.0 have the same rule (ConstantFolding, optimizer/expressions.scala):
 * {@code case Size(c: CreateArray | CreateMap, _) if c.children.forall(hasNoSideEffect)}, where hasNoSideEffect is an
 * attribute, a literal, a CAST in non ANSI mode, or a deterministic NoThrow expression (CreateArray, CreateMap,
 * CreateNamedStruct, the only ones) of such children. When the rule does not apply the constructor is built, and a
 * repeated key raises DUPLICATED_MAP_KEY ({@code size(map(d + 0, 1, d + 0, 2))}, b24_add).
 *
 * <p>The rule sees the elements as Spark's optimizer has them, so this class replays the steps before it, all
 * measured: the CAST the type coercion adds to an element of another type (castIfNotSameType, b24_implicit_*), the
 * literals of the Finish Analysis batch (current_date() and the other ComputeCurrentTime / ReplaceCurrentLike
 * functions, b24_current_date), NullPropagation (a CAST of NULL, the arithmetic of NULL, a coalesce left with one
 * argument; b24_cast_null, b24_coalesce), and, when the size reads a column, the next runs of the batch:
 * ConstantFolding replaces each constant part that evaluates without an error by a literal and SimplifyCasts drops a
 * CAST to the type the value has, then the rule is tried again (b24_values_mixed, b24_arith_const,
 * b24_simplify_cast). A size of constants only is evaluated as a whole when the rule fails, so a repeated key raises
 * (b24_lit_add).
 *
 * <p>The parser keeps a copy of the written constructor ({@link #defer}); the analysis of the size call
 * ({@link #fold}, from SparkDialectHooks#beforeVisit) reads the types of its parts from analyzed copies, while the
 * constructor the query runs is analyzed as usual. What this class does not model is built: a size call without its
 * written constructor (a copy made after the parse), a function call other than the ones above, a CASE or a
 * subquery, a map of constants next to a column, an ANSI conversion that may raise.
 */
public final class SparkConstructorSize {
    /** The written constructor of each deferred size call, copied at parse time. */
    private static final Map<Expr, Expr> WRITTEN = new MapMaker().weakKeys().makeMap();

    /** The cast markers of SparkExprBuilder#castOf, each the child of the CAST it stands for. */
    private static final Set<String> CAST_MARKERS = Set.of("spark_cast_tinyint_source", "spark_cast_smallint_source",
            "spark_cast_int_source", "spark_cast_bigint_source", SparkFunctionRewriter.CAST_STRING_SOURCE_MARKER);
    /** What Spark replaces by a literal before the optimizer (ComputeCurrentTime, ReplaceCurrentLike). */
    private static final Set<String> CURRENT_FUNCTIONS = Set.of("current_date", "curdate", "current_timestamp", "now",
            "localtimestamp", "current_timezone", "current_database", "current_schema", "database", "current_catalog",
            "current_user", "user", "session_user");
    /** NullPropagation removes the NULL arguments of a coalesce (nvl and ifnull are a coalesce in Spark). */
    private static final Set<String> COALESCE_FUNCTIONS = Set.of(FunctionSet.COALESCE, "ifnull", "nvl");
    private static final Set<String> NAMED_STRUCT = Set.of(FunctionSet.NAMED_STRUCT);
    /** The type key of a NULL literal, which takes the type of the others (parse time keys). */
    private static final String NULL_KEY = "null";
    /** The runs of the optimizer batch replayed after the first one. */
    private static final int MORE_RUNS = 3;

    private enum Kind {
        COLUMN, LITERAL, NULL, CAST, ARRAY, MAP, STRUCT, ARITHMETIC, COMPUTED
    }

    /** A part of the constructor as Spark's optimizer sees it. */
    private static final class Node {
        private final Kind kind;
        private final Type type;
        private final List<Node> children;
        /** The written expression: the value of a literal, the operator of an arithmetic; null for a folded part. */
        private final Expr expr;

        private Node(Kind kind, Type type, List<Node> children, Expr expr) {
            this.kind = kind;
            this.type = type;
            this.children = children;
            this.expr = expr;
        }

        private static Node leaf(Kind kind, Type type, Expr expr) {
            return new Node(kind, type, new ArrayList<>(), expr);
        }

        private Node with(List<Node> newChildren) {
            return new Node(kind, type, newChildren, expr);
        }

        /** Reads a column, so Spark does not evaluate it as a constant (a struct field is a COMPUTED SlotRef). */
        private boolean readsColumn() {
            return kind == Kind.COLUMN || expr instanceof SlotRef || children.stream().anyMatch(Node::readsColumn);
        }
    }

    private SparkConstructorSize() {
    }

    /**
     * Parse time: {@code call} is the Spark size call of {@code constructor} (an ArrayExpr or a MapExpr); whether it
     * folds is decided when the call is analyzed. A map with a key that is itself a constructor (an array, a map, a
     * struct) does not analyze in StarRocks ("Map key doesn't support type"), so its size is decided here, on the
     * written elements (see {@link #foldsAsWritten}).
     *
     * @return {@code call}, or the element count when such a size folds
     */
    static Expr defer(Expr call, Expr constructor) {
        if (hasConstructorKey(constructor)) {
            if (!foldsAsWritten(constructor, SparkSemantics.current().ansi())) {
                // built: the analysis rejects the key type (a known difference, audit-b24.md 13.5)
                return call;
            }
            int count = constructor instanceof MapExpr ? constructor.getChildren().size() / 2
                    : constructor.getChildren().size();
            return new IntLiteral(count, IntegerType.INT);
        }
        WRITTEN.put(call, constructor.clone());
        return call;
    }

    // ------------------------------------------------ constructor keys (parse time) ----------------------------------

    /** A map of the tree has a key that is an array(...), map(...) or struct(...) constructor. */
    private static boolean hasConstructorKey(Expr e) {
        if (e instanceof MapExpr) {
            for (int i = 0; i < e.getChildren().size(); i += 2) {
                if (isConstructorExpr(e.getChild(i))) {
                    return true;
                }
            }
        }
        return e.getChildren().stream().anyMatch(SparkConstructorSize::hasConstructorKey);
    }

    private static boolean isConstructorExpr(Expr e) {
        return e instanceof ArrayExpr || e instanceof MapExpr || isFunction(e, NAMED_STRUCT);
    }

    /**
     * Spark's hasNoSideEffect on the written elements, without the analysis: a column of a one part name, a literal,
     * a CAST of NULL, a CAST in non ANSI mode, a constructor of such elements. In ANSI mode a constructor folds only
     * when its elements certainly share one type ({@link #writtenTypeKey}), since the type coercion would add a CAST
     * (b24_struct, b24_nested_arr_key; b24_nested_arr_key_mixed raises in ANSI mode). Anything else is built.
     */
    private static boolean foldsAsWritten(Expr e, boolean ansi) {
        if (e instanceof SlotRef slot) {
            return slot.getSparkFallback() == null && slot.getQualifiedName() != null
                    && slot.getQualifiedName().getParts().size() == 1;
        }
        if (e instanceof LiteralExpr || isWrittenNullCast(e)) {
            return true;
        }
        if (e instanceof CastExpr || isCastMarker(e)) {
            return !ansi && e.getChildren().size() == 1 && foldsAsWritten(e.getChild(0), ansi);
        }
        if (!isConstructorExpr(e) || !e.getChildren().stream().allMatch(child -> foldsAsWritten(child, ansi))) {
            return false;
        }
        return !ansi || writtenTypeKey(e) != null;
    }

    private static boolean isWrittenNullCast(Expr e) {
        return e instanceof CastExpr && (e.getChild(0) instanceof NullLiteral || isWrittenNullCast(e.getChild(0)));
    }

    /**
     * A key equal for two written expressions only if Spark certainly gives them one type: a column is its name, a
     * literal its parsed type (Spark's literal types; one string type), a NULL literal goes with any key, a CAST of
     * NULL is its target type, a constructor the keys of its parts; null when that is not known.
     */
    private static String writtenTypeKey(Expr e) {
        if (e instanceof NullLiteral) {
            return NULL_KEY;
        }
        if (e instanceof SlotRef slot) {
            return "column " + String.join(".", slot.getQualifiedName().getParts()).toLowerCase(Locale.ROOT);
        }
        if (isWrittenNullCast(e)) {
            return literalKey(((CastExpr) e).getTargetTypeDef().getType());
        }
        if (e instanceof DecimalLiteral decimal) {
            BigDecimal value = decimal.getValue();
            return "decimal(" + Math.max(value.precision(), value.scale()) + "," + value.scale() + ")";
        }
        if (e instanceof LiteralExpr) {
            return literalKey(e.getType());
        }
        if (e instanceof ArrayExpr) {
            String element = commonKey(e.getChildren(), 0, 1);
            return element == null ? null : "array<" + element + ">";
        }
        if (e instanceof MapExpr) {
            String key = commonKey(e.getChildren(), 0, 2);
            String value = commonKey(e.getChildren(), 1, 2);
            return key == null || value == null ? null : "map<" + key + "," + value + ">";
        }
        if (isFunction(e, NAMED_STRUCT)) {
            StringBuilder fields = new StringBuilder("struct<");
            for (int i = 0; i + 1 < e.getChildren().size(); i += 2) {
                String field = writtenTypeKey(e.getChild(i + 1));
                if (!(e.getChild(i) instanceof StringLiteral name) || field == null) {
                    return null;
                }
                fields.append(name.getValue()).append(':').append(field).append(',');
            }
            return fields.append('>').toString();
        }
        return null;
    }

    private static String literalKey(Type type) {
        if (type == null) {
            return null;
        }
        return type.isStringType() ? "string" : type.toString();
    }

    /** The key {@code children[from], children[from + step], ...} share (NULL goes with any), null when they differ. */
    private static String commonKey(List<Expr> children, int from, int step) {
        String common = NULL_KEY;
        for (int i = from; i < children.size(); i += step) {
            String key = writtenTypeKey(children.get(i));
            if (key == null) {
                return null;
            }
            if (!key.equals(NULL_KEY)) {
                if (!common.equals(NULL_KEY) && !common.equals(key)) {
                    return null;
                }
                common = key;
            }
        }
        return common;
    }

    /**
     * Analysis time, from SparkDialectHooks#beforeVisit: the element count of a deferred size call that Spark folds,
     * as an analyzed INT literal; null when the constructor is built or the call was not deferred.
     *
     * @param call    the Spark size call, whose children are analyzed and whose own visit has not run
     * @param analyze analyzes an expression in the scope of the call (bottom-up, with the Spark hooks)
     */
    public static Expr fold(FunctionCallExpr call, UnaryOperator<Expr> analyze) {
        Expr written = WRITTEN.get(call);
        SparkSemantics semantics = call.getSparkSemantics();
        if (written == null || semantics == null || !isKnown(written)) {
            return null;
        }
        Node root;
        try {
            root = build(written, analyze);
        } catch (SemanticException e) {
            // a part does not analyze on its own: the constructor is built (the call itself has analyzed)
            return null;
        }
        if (!folds(root, semantics.ansi())) {
            return null;
        }
        int count = written instanceof MapExpr ? written.getChildren().size() / 2 : written.getChildren().size();
        return analyze.apply(new IntLiteral(count, IntegerType.INT));
    }

    private static boolean folds(Node root, boolean ansi) {
        if (hasNoSideEffect(root, ansi)) {
            return true;
        }
        if (!root.readsColumn()) {
            // a size of constants is evaluated as a whole: a repeated key raises (b24_lit_add)
            return false;
        }
        // the size reads a column: the next runs of the batch fold the constant parts and drop identity casts
        Node current = root;
        for (int run = 0; run < MORE_RUNS; run++) {
            Node folded = foldConstants(current, ansi);
            if (folded == null) {
                // Spark evaluates a constant part that may raise (a map of constants, an ANSI overflow): building
                // the constructor evaluates it as well
                return false;
            }
            current = simplifyCasts(folded);
            if (hasNoSideEffect(current, ansi)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------ the written constructor ----------------------------------------

    /** Every part is one this class models; anything else (a CASE, a subquery, an aggregate, a lambda) is built. */
    private static boolean isKnown(Expr e) {
        boolean known = e instanceof SlotRef || e instanceof LiteralExpr || e instanceof CastExpr || isCastMarker(e)
                || e instanceof ArrayExpr || e instanceof MapExpr || isFunction(e, NAMED_STRUCT)
                || e instanceof ArithmeticExpr || isFunction(e, CURRENT_FUNCTIONS) || isFunction(e, COALESCE_FUNCTIONS);
        return known && e.getChildren().stream().allMatch(SparkConstructorSize::isKnown);
    }

    private static Node build(Expr e, UnaryOperator<Expr> analyze) {
        if (e instanceof SlotRef) {
            Expr resolved = analyze.apply(e.clone());
            if (resolved instanceof SlotRef slot
                    && (slot.getUsedStructFieldPos() == null || slot.getUsedStructFieldPos().isEmpty())) {
                return Node.leaf(Kind.COLUMN, resolved.getType(), e);
            }
            if (isFunction(resolved, CURRENT_FUNCTIONS)) {
                // an unparenthesized current_date that is not a column
                return Node.leaf(Kind.LITERAL, resolved.getType(), resolved);
            }
            // a struct field is GetStructField, which is not side effect free (b24_struct_field)
            return Node.leaf(Kind.COMPUTED, resolved.getType(), e);
        }
        if (e instanceof NullLiteral) {
            return Node.leaf(Kind.NULL, e.getType(), e);
        }
        if (e instanceof LiteralExpr || isFunction(e, CURRENT_FUNCTIONS)) {
            return Node.leaf(Kind.LITERAL, analyze.apply(e.clone()).getType(), e);
        }
        if (isCastMarker(e)) {
            return build(e.getChild(0), analyze);
        }
        if (e instanceof CastExpr) {
            Node child = build(e.getChild(0), analyze);
            Type type = analyze.apply(e.clone()).getType();
            // NullPropagation: a CAST of NULL is a NULL literal (b24_cast_null)
            return child.kind == Kind.NULL ? Node.leaf(Kind.NULL, type, e) : new Node(Kind.CAST, type, list(child), e);
        }
        if (isFunction(e, COALESCE_FUNCTIONS)) {
            return coalesce(e, analyze);
        }
        List<Node> children = new ArrayList<>();
        for (Expr child : e.getChildren()) {
            children.add(build(child, analyze));
        }
        Type type = analyze.apply(e.clone()).getType();
        if (e instanceof ArithmeticExpr) {
            // NullPropagation: the arithmetic of a NULL is a NULL literal
            boolean ofNull = children.stream().anyMatch(child -> child.kind == Kind.NULL);
            return ofNull ? Node.leaf(Kind.NULL, type, e) : new Node(Kind.ARITHMETIC, type, children, e);
        }
        if (isFunction(e, NAMED_STRUCT)) {
            return new Node(Kind.STRUCT, type, children, e);
        }
        if (e instanceof ArrayExpr && type instanceof ArrayType array) {
            return new Node(Kind.ARRAY, type, coerce(children, 0, 1, array.getItemType()), e);
        }
        if (e instanceof MapExpr && type instanceof MapType map) {
            List<Node> keys = coerce(children, 0, 2, map.getKeyType());
            List<Node> values = coerce(children, 1, 2, map.getValueType());
            List<Node> pairs = new ArrayList<>();
            for (int i = 0; i < keys.size(); i++) {
                pairs.add(keys.get(i));
                pairs.add(values.get(i));
            }
            return new Node(Kind.MAP, type, pairs, e);
        }
        // an empty array() or map() has nothing to check; any other shape is built
        return children.isEmpty() && (e instanceof ArrayExpr || e instanceof MapExpr)
                ? new Node(Kind.ARRAY, type, children, e) : new Node(Kind.COMPUTED, type, children, e);
    }

    /** NullPropagation: the NULL arguments of a coalesce go, and a coalesce of one argument is that argument. */
    private static Node coalesce(Expr e, UnaryOperator<Expr> analyze) {
        List<Node> args = new ArrayList<>();
        for (Expr child : e.getChildren()) {
            Node arg = build(child, analyze);
            if (arg.kind != Kind.NULL) {
                args.add(arg);
            }
        }
        Type type = analyze.apply(e.clone()).getType();
        if (args.isEmpty()) {
            return Node.leaf(Kind.NULL, type, e);
        }
        return args.size() == 1 ? args.get(0) : new Node(Kind.COMPUTED, type, args, e);
    }

    /**
     * The elements {@code children[from], children[from + step], ...} with the CAST Spark's type coercion adds to an
     * element whose type is not the common type (castIfNotSameType); a CAST of NULL is a NULL literal again.
     */
    private static List<Node> coerce(List<Node> children, int from, int step, Type common) {
        List<Node> result = new ArrayList<>();
        for (int i = from; i < children.size(); i += step) {
            Node child = children.get(i);
            if (sameType(child.type, common)) {
                result.add(child);
            } else if (child.kind == Kind.NULL) {
                result.add(Node.leaf(Kind.NULL, common, child.expr));
            } else {
                result.add(new Node(Kind.CAST, common, list(child), null));
            }
        }
        return result;
    }

    // ------------------------------------------------ Spark's optimizer ----------------------------------------------

    /** ConstantFolding.hasNoSideEffect. */
    private static boolean hasNoSideEffect(Node node, boolean ansi) {
        switch (node.kind) {
            case COLUMN:
            case LITERAL:
            case NULL:
                return true;
            case CAST:
                return !ansi && hasNoSideEffect(node.children.get(0), ansi);
            case ARRAY:
            case MAP:
            case STRUCT:
                return node.children.stream().allMatch(child -> hasNoSideEffect(child, ansi));
            default:
                return false;
        }
    }

    /**
     * One run of ConstantFolding on a size that reads a column: each largest constant part is evaluated and becomes a
     * literal; null when a constant part may raise, since Spark evaluates it (and fails the query if it raises).
     */
    private static Node foldConstants(Node node, boolean ansi) {
        if (node.kind == Kind.LITERAL || node.kind == Kind.NULL) {
            return node;
        }
        if (!node.readsColumn()) {
            return isSafeConstant(node, ansi) ? Node.leaf(Kind.LITERAL, node.type, null) : null;
        }
        List<Node> children = new ArrayList<>();
        for (Node child : node.children) {
            Node folded = foldConstants(child, ansi);
            if (folded == null) {
                return null;
            }
            children.add(folded);
        }
        return node.with(children);
    }

    /** SimplifyCasts: a CAST to the type the value has is dropped. */
    private static Node simplifyCasts(Node node) {
        List<Node> children = new ArrayList<>();
        for (Node child : node.children) {
            children.add(simplifyCasts(child));
        }
        if (node.kind == Kind.CAST && sameType(children.get(0).type, node.type)) {
            return children.get(0);
        }
        return node.with(children);
    }

    /**
     * A constant part that ConstantFolding evaluates without an error. In non ANSI mode the casts and the arithmetic
     * do not raise; in ANSI mode a CAST must widen or its number fit the target, and the arithmetic of numbers is
     * evaluated here (an overflow or a division by zero raises, b24_overflow). A map of constants can raise
     * DUPLICATED_MAP_KEY, so it is not one.
     */
    private static boolean isSafeConstant(Node node, boolean ansi) {
        switch (node.kind) {
            case LITERAL:
            case NULL:
                return true;
            case CAST:
                // an ANSI CAST of a number that fits the target does not raise either (b24_cast_dec_lit)
                return isSafeConstant(node.children.get(0), ansi)
                        && (!ansi || cannotFail(node.children.get(0).type, node.type) || value(node) != null);
            case ARRAY:
            case STRUCT:
                return node.children.stream().allMatch(child -> isSafeConstant(child, ansi));
            case ARITHMETIC:
                return node.children.stream().allMatch(child -> isSafeConstant(child, ansi))
                        && (!ansi || value(node) != null);
            default:
                return false;
        }
    }

    /** A CAST that cannot raise in ANSI mode: to the same type, to a string, or a widening of a number. */
    private static boolean cannotFail(Type source, Type target) {
        if (source == null || target == null) {
            return false;
        }
        if (sameType(source, target) || source.isNull() || target.isStringType()
                || (source.isDate() && target.isDatetime())) {
            return true;
        }
        if (!source.isNumericType() || !target.isNumericType()) {
            return false;
        }
        if (target.isFloatingPointType()) {
            return !source.isDouble() || target.isDouble();
        }
        int sourceDigits = integerDigits(source);
        int targetDigits = integerDigits(target);
        if (sourceDigits < 0 || targetDigits < 0 || sourceDigits > targetDigits) {
            return false;
        }
        return !target.isDecimalV3() || scale(source) <= scale(target);
    }

    /** The digits before the point (Spark's DecimalType.forType for an integer type), -1 for another type. */
    private static int integerDigits(Type type) {
        if (type.isTinyint()) {
            return 3;
        }
        if (type.isSmallint()) {
            return 5;
        }
        if (type.isInt()) {
            return 10;
        }
        if (type.isBigint()) {
            return 20;
        }
        if (type.isLargeint()) {
            return 39;
        }
        if (type.isDecimalV3()) {
            return ((ScalarType) type).getScalarPrecision() - ((ScalarType) type).getScalarScale();
        }
        return -1;
    }

    private static int scale(Type type) {
        return type.isDecimalV3() ? ((ScalarType) type).getScalarScale() : 0;
    }

    /**
     * The value of a constant number as ANSI evaluates it, or null when it raises (an overflow of its type, a
     * division by zero) or is not a number this class computes.
     */
    private static BigDecimal value(Node node) {
        if (node.kind == Kind.LITERAL) {
            return literalValue(node.expr);
        }
        if (node.kind == Kind.CAST) {
            BigDecimal child = value(node.children.get(0));
            return child == null ? null : fitting(child, node.type);
        }
        if (node.kind != Kind.ARITHMETIC || !(node.expr instanceof ArithmeticExpr arithmetic)
                || node.children.size() != 2) {
            return null;
        }
        BigDecimal left = value(node.children.get(0));
        BigDecimal right = value(node.children.get(1));
        if (left == null || right == null) {
            return null;
        }
        BigDecimal result;
        switch (arithmetic.getOp()) {
            case ADD:
                result = left.add(right);
                break;
            case SUBTRACT:
                result = left.subtract(right);
                break;
            case MULTIPLY:
                result = left.multiply(right);
                break;
            case DIVIDE:
                result = right.signum() == 0 ? null : left.divide(right, MathContext.DECIMAL128);
                break;
            case INT_DIVIDE:
                result = right.signum() == 0 ? null : left.divideToIntegralValue(right);
                break;
            case MOD:
                result = right.signum() == 0 ? null : left.remainder(right);
                break;
            default:
                result = null;
                break;
        }
        return result == null ? null : fitting(result, node.type);
    }

    private static BigDecimal literalValue(Expr literal) {
        if (literal instanceof IntLiteral integer) {
            return BigDecimal.valueOf(integer.getValue());
        }
        if (literal instanceof LargeIntLiteral large) {
            return new BigDecimal(large.getValue());
        }
        if (literal instanceof DecimalLiteral decimal) {
            return decimal.getValue();
        }
        if (literal instanceof FloatLiteral floating && Double.isFinite(floating.getValue())) {
            return BigDecimal.valueOf(floating.getValue());
        }
        return null;
    }

    /** The value in {@code type}, or null when ANSI raises an overflow for it. */
    private static BigDecimal fitting(BigDecimal value, Type type) {
        if (type == null) {
            return null;
        }
        if (type.isFloatingPointType()) {
            return value;
        }
        if (type.isDecimalV3()) {
            ScalarType decimal = (ScalarType) type;
            BigDecimal scaled = value.setScale(decimal.getScalarScale(), RoundingMode.HALF_UP);
            int digits = scaled.precision() - scaled.scale();
            return digits > decimal.getScalarPrecision() - decimal.getScalarScale() ? null : scaled;
        }
        if (integerDigits(type) < 0 || value.stripTrailingZeros().scale() > 0) {
            return null;
        }
        int bits = type.isTinyint() ? 8 : type.isSmallint() ? 16 : type.isInt() ? 32 : type.isBigint() ? 64 : 128;
        BigInteger max = BigInteger.ONE.shiftLeft(bits - 1).subtract(BigInteger.ONE);
        BigInteger integer = value.toBigIntegerExact();
        return integer.compareTo(max) > 0 || integer.compareTo(max.negate().subtract(BigInteger.ONE)) < 0
                ? null : value;
    }

    // ------------------------------------------------ helpers --------------------------------------------------------

    /** Spark's DataType equality: one string type, a DECIMAL is its precision and scale. */
    private static boolean sameType(Type a, Type b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.isStringType() && b.isStringType()) {
            return true;
        }
        if (a.isDecimalV3() && b.isDecimalV3()) {
            return ((ScalarType) a).getScalarPrecision() == ((ScalarType) b).getScalarPrecision()
                    && ((ScalarType) a).getScalarScale() == ((ScalarType) b).getScalarScale();
        }
        return a.equals(b);
    }

    private static List<Node> list(Node node) {
        List<Node> result = new ArrayList<>();
        result.add(node);
        return result;
    }

    private static boolean isCastMarker(Expr e) {
        return isFunction(e, CAST_MARKERS) && e.getChildren().size() == 1;
    }

    private static boolean isFunction(Expr e, Set<String> names) {
        return e instanceof FunctionCallExpr call && call.getFunctionName() != null
                && names.contains(call.getFunctionName().toLowerCase(Locale.ROOT));
    }
}
