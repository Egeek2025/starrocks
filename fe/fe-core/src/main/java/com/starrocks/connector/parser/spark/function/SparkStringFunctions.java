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
import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.ast.expression.ArithmeticExpr;
import com.starrocks.sql.ast.expression.ArrayExpr;
import com.starrocks.sql.ast.expression.BinaryType;
import com.starrocks.sql.ast.expression.BoolLiteral;
import com.starrocks.sql.ast.expression.CaseExpr;
import com.starrocks.sql.ast.expression.CaseWhenClause;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.CollectionElementExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.LikePredicate;
import com.starrocks.sql.ast.expression.MapExpr;
import com.starrocks.sql.ast.expression.NullLiteral;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.type.AnyMapType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.VarcharType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.alias;
import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.and;
import static com.starrocks.connector.parser.spark.function.SparkExprs.arith;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cmp;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constInt;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constStr;
import static com.starrocks.connector.parser.spark.function.SparkExprs.evalMode;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.iff;
import static com.starrocks.connector.parser.spark.function.SparkExprs.isNull;
import static com.starrocks.connector.parser.spark.function.SparkExprs.list;
import static com.starrocks.connector.parser.spark.function.SparkExprs.lit;
import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;
import static com.starrocks.connector.parser.spark.function.SparkExprs.or;
import static com.starrocks.connector.parser.spark.function.SparkExprs.sparkFn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.str;

/**
 * String, regular expression, JSON and URL functions of the Spark adapter, see
 * {@link Spark2SRFunctionCallTransformer}.
 */
final class SparkStringFunctions {
    /** Spark 3.5.2's error for a part number of 0, measured on ansi_an_71 (spark_LEGACY_ansi.jsonl line 128). */
    private static final String INVALID_INDEX_OF_ZERO = "[INVALID_INDEX_OF_ZERO] The index 0 is invalid. An index "
            + "shall be either < 0 or > 0 (the first element has index 1).";

    private SparkStringFunctions() {
    }

    static void registerAll() {
        registerAliases();
        registerSubstringAndTrim();
        registerMisc();
        registerRegexp();
        registerSplit();
    }

    private static void registerAliases() {
        // trap 13 (length) needs the argument type and is rewritten by the analyzer
        alias("len", "char_length");
        alias("octet_length", "length");
        alias("startswith", "starts_with");
        alias("endswith", "ends_with");
        alias("base64", "to_base64");
        alias("unbase64", "from_base64");
        // N-I3 of the second 2026-11-11 review: Spark maps the case with the Java Unicode mapping for every value
        // (UTF8String.toUpperCase/toLowerCase), while the StarRocks column path maps ASCII only unless the session
        // enables lower_upper_support_utf8. A session variable must not decide the semantics of a persisted call,
        // so the Spark dialect runs the backend functions that always map Unicode.
        alias("upper", FunctionSet.SPARK_UPPER);
        alias("ucase", FunctionSet.SPARK_UPPER);
        alias("lower", FunctionSet.SPARK_LOWER);
        alias("lcase", FunctionSet.SPARK_LOWER);
        // regexp_like/rlike are the boolean regexp of Spark; the pattern runs on RE2, so a constant Java-only
        // construct has to be rejected here as well
        for (String name : new String[] {"regexp_like", "rlike", "regexp"}) {
            register(name, c -> {
                if (c.size() != 2) {
                    return null;
                }
                String rejected = checkPattern(c, 1);
                if (rejected != null) {
                    return c.unsupported(rejected);
                }
                return fn("regexp", c.arg(0), c.arg(1));
            });
        }
        // batch 31 P31-60: NULL for anything but a JSON array, a STRING argument (SparkFunctionRewriter
        // #rewriteJsonArrayLength)
        register("json_array_length", c -> c.size() == 1
                ? sparkFn("json_array_length", list(c.arg(0)), c.pos()) : null);
        // batch 31 P31-69: the keys of a JSON object (SparkFunctionRewriter#rewriteJsonObjectKeys)
        register("json_object_keys", c -> c.size() == 1
                ? sparkFn("json_object_keys", list(c.arg(0)), c.pos()) : null);
    }

    /**
     * Batch 31 P31-58 (R4 P0 misc-functions:7,25): Spark's assert_true(x) is NULL when x holds and raises
     * {@code 'false' is not true!} ({@code 'NULL' is not true!} in 4.2.0, {@code 'null'} in 3.5.2, or the message of
     * the two argument form) otherwise,
     * USER_RAISED_EXCEPTION in 4.2.0 (measured); the StarRocks assert_true returned true. The raise is raise_error on
     * a message that is NULL when x holds, which is NULL itself; a bare raise_error call is not folded away.
     */
    private static Expr assertTrue(Call c) {
        String nullText = SparkSemantics.current().isV42() ? "'NULL' is not true!" : "'null' is not true!";
        Expr message = c.size() == 2 ? c.arg(1)
                : iff(isNull(c.copy(0)), str(nullText), str("'false' is not true!"));
        return fn("raise_error", iff(c.arg(0), SparkExprs.cast(VarcharType.VARCHAR, nul()), userRaised(message)));
    }

    /**
     * Batch 31 P31-58 (R4 P1 misc-functions:19,20): Spark's raise_error raises for a NULL message too, with the text
     * {@code null}; 4.2.0 adds the class USER_RAISED_EXCEPTION ({@code [USER_RAISED_EXCEPTION] null SQLSTATE: P0001}).
     * The StarRocks raise_error returned NULL for a NULL message.
     */
    private static Expr userRaised(Expr message) {
        Expr text = fn("coalesce", SparkExprs.cast(VarcharType.VARCHAR, message), str("null"));
        return SparkSemantics.current().isV42()
                ? fn("concat", str("[USER_RAISED_EXCEPTION] "), text, str(" SQLSTATE: P0001")) : text;
    }

    /** An integer literal argument of substring-like functions is INT in the backend. */
    private static Expr asInt(Expr e) {
        Long value = constInt(e);
        return e instanceof IntLiteral ? new IntLiteral(value, IntegerType.INT) : e;
    }

    private static void registerSubstringAndTrim() {
        // trap 12: substring(s, 0, n) starts at the first character in Spark, StarRocks returns ''
        for (String name : new String[] {"substring", "substr"}) {
            register(name, c -> {
                if (c.size() != 2 && c.size() != 3) {
                    return null;
                }
                Long pos = constInt(c.arg(1));
                Expr fixedPos;
                if (pos != null) {
                    fixedPos = lit(pos == 0 ? 1 : pos);
                } else {
                    fixedPos = iff(cmp(BinaryType.EQ, c.arg(1), lit(0)), lit(1), c.copy(1));
                }
                List<Expr> args = new ArrayList<>();
                args.add(c.arg(0));
                args.add(asInt(fixedPos));
                if (c.size() == 3) {
                    args.add(asInt(c.arg(2)));
                }
                return fn("substring", args);
            });
        }
        // Spark's two argument trim functions take the characters first: trim(trimStr, str)
        for (String name : new String[] {"trim", "ltrim", "rtrim"}) {
            register(name, c -> c.size() == 2 ? (isEmptyLiteral(c.arg(0)) ? c.arg(1) : fn(c.name(), c.arg(1), c.arg(0)))
                    : null);
        }
        // the padding argument defaults to a space, and a negative length is an empty string in Spark but NULL in
        // StarRocks
        for (String name : new String[] {"lpad", "rpad"}) {
            register(name, c -> {
                if (c.size() != 2 && c.size() != 3) {
                    return null;
                }
                // batch 31 P31-33 (R2 P0-02/04/13/18): without a pad Spark pads a BINARY with 0x00 bytes
                // (hex(lpad(unhex('aabb'), 5)) is 000000AABB) and a string with spaces; the type is known at analysis
                // only, so the two argument call stays a Spark call that SparkFunctionRewriter completes
                Expr padded = c.size() == 3 ? fn(name, c.arg(0), c.arg(1), c.arg(2))
                        : SparkExprs.sparkFn(name, Lists.newArrayList(c.arg(0), c.arg(1)), c.pos());
                return iff(cmp(BinaryType.LT, c.copy(1), lit(0)), str(""), padded);
            });
        }
        // split_part returns NULL when an argument is NULL in Spark, an empty string in StarRocks; an empty
        // delimiter does not split in Spark, and the part number 0 is an error. All of it is row dependent, so the
        // call runs on the Spark backend function; the call itself has no outer nodes. A constant 0 is rejected
        // here, as Spark does; a 0 computed per row raises INVALID_INDEX_OF_ZERO in the backend in every mode. The
        // call is an always raising function (SparkRaisingFunctions), so a CASE/IF/AND/OR branch that does not
        // select the row keeps it from raising (audit-plan-fixes-c.md C5).
        register("split_part", c -> {
            if (c.size() != 3) {
                return null;
            }
            Long part = constInt(c.arg(2));
            if (part != null && part == 0) {
                // Spark's error here is INVALID_INDEX_OF_ZERO, not an unresolved function (measured ansi_an_71:
                // tools/spark-compat/diff/results/spark_LEGACY_ansi.jsonl line 128). The empty function name makes
                // the reason the whole analyzer message.
                return SparkExprs.unsupported("", INVALID_INDEX_OF_ZERO, c.pos());
            }
            return fn("spark_split_part", c.arg(0), c.arg(1), c.arg(2));
        });
        // substring_index returns NULL when any argument is NULL, and an empty string for an empty delimiter or a
        // zero count; StarRocks returns NULL for the empty delimiter and for the zero count
        register("substring_index", c -> {
            if (c.size() != 3) {
                return null;
            }
            Expr anyNull = or(or(isNull(c.copy(0)), isNull(c.copy(1))), isNull(c.copy(2)));
            Expr emptyOrZero = or(cmp(BinaryType.EQ, c.copy(1), str("")),
                    cmp(BinaryType.EQ, c.copy(2), lit(0)));
            return iff(anyNull, nul(),
                    iff(emptyOrZero, str(""), fn("substring_index", c.arg(0), c.arg(1), c.arg(2))));
        });
        // locate(sub, str) agrees in both dialects; with a position Spark returns 0 when the position is NULL,
        // even when the needle or the string is NULL, while StarRocks returns NULL for a NULL argument
        register("locate", c -> c.size() == 3 ? locateWithStart(c) : null);
        register("bit_length", c -> c.size() == 1
                ? arith(ArithmeticExpr.Operator.MULTIPLY,
                fn("length", c.arg(0)), lit(8)) : null);
        register("btrim", c -> c.size() == 2 && isEmptyLiteral(c.arg(1)) ? c.arg(0)
                : c.size() == 1 || c.size() == 2 ? fn("trim", c.args()) : null);
        register("replace", c -> c.size() == 2 ? fn("replace", c.arg(0), c.arg(1), str("")) : null);
        register("position", c -> c.size() == 3 ? locateWithStart(c) : (c.size() == 2 ? fn("locate", c.args()) : null));
        // batch 28 (B3): the instr call keeps the Spark marker, so its BOOLEAN/FLOAT/DOUBLE operands are cast to STRING
        // as Spark does (SparkFunctionRewriter#rewriteStringOperands): contains(true, 'ru') is true in Spark
        register("contains", c -> c.size() == 2
                ? cmp(BinaryType.GT, SparkExprs.sparkFn("instr", c.args(), c.pos()), lit(0)) : null);
        // elt(n, a, b, ...) is the n-th of the remaining arguments, NULL when out of range; an out of range index
        // raises in ANSI mode and returns NULL in LEGACY mode (contract section 6)
        register("elt", c -> {
            if (c.size() < 2) {
                return null;
            }
            List<Expr> items = c.args().subList(1, c.size());
            CollectionElementExpr element =
                    new CollectionElementExpr(new ArrayExpr(null, items), c.arg(0), false);
            element.setSparkElt(true);
            element.setSparkArrayAccess(SparkSemantics.current().ansi()
                    ? CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_ANSI
                    : CollectionElementExpr.SPARK_ARRAY_ACCESS_ELT_LEGACY);
            return element;
        });
        // chr/char of an ASCII code; other codes are a different byte sequence in StarRocks
        for (String name : new String[] {"chr", "char"}) {
            register(name, c -> {
                Long code = c.size() == 1 ? constInt(c.arg(0)) : null;
                if (code != null && code < 0) {
                    return str("");
                }
                if (code != null && code < 128) {
                    return fn("char", new IntLiteral(code, IntegerType.INT));
                }
                return c.unsupported(c.name() + " is supported for constant codes 0..127 only");
            });
        }
    }

    /**
     * The hex digits of the first argument with a leading 0 when their number is odd, as Spark's Hex.unhex reads them.
     */
    private static Expr evenHexDigits(Call c) {
        return iff(cmp(BinaryType.EQ, arith(ArithmeticExpr.Operator.MOD, fn("length", c.copy(0)), lit(2)), lit(1)),
                fn("concat", str("0"), c.copy(0)), c.copy(0));
    }

    /**
     * Batch 31 P31-47 (R2 P1-05): the strings Spark's to_binary accepts as base64 (UnBase64.isValidBase64 of 3.5.2
     * and 4.2.0): groups of four base64 characters, the last group of two or three characters with or without its
     * padding, whitespace between the characters and before the first one, none after a padding.
     */
    static final String SPARK_BASE64 = "^\\s*(([A-Za-z0-9+/]\\s*){4})*(([A-Za-z0-9+/]\\s*){2}|([A-Za-z0-9+/]\\s*){3}"
            + "|([A-Za-z0-9+/]\\s*){2}==|([A-Za-z0-9+/]\\s*){3}=)?$";

    /** Whether every character of the first argument is a hex digit, see {@link #sparkUnhex}. */
    private static Expr hexDigitsValid(Call c) {
        return cmp(BinaryType.EQ, arith(ArithmeticExpr.Operator.MULTIPLY,
                fn("length", fn("unhex", evenHexDigits(c))), lit(2)), fn("length", evenHexDigits(c)));
    }

    /**
     * Batch 31 P31-47 (R2 P1-05): Spark's to_binary raises CONVERSION_INVALID_INPUT for a malformed hex or base64
     * string in every ANSI setting ({@code to_binary('GG', 'hex')}, {@code to_binary('a', 'base64')}; measured on
     * 3.5.2 and 4.2.0), where StarRocks returned NULL or bytes. The raise is {@code raise_error} on a message that is
     * NULL for a valid or NULL value: {@code CASE WHEN raise_error(...) IS NULL THEN result END} (a CASE, because the
     * result is a VARBINARY, see sparkUnhex).
     */
    private static Expr checkedBinary(Call c, String format, Expr valid, Expr result) {
        Expr message = fn("concat", str("[CONVERSION_INVALID_INPUT] The value '"), c.copy(0), str("' ('" + format
                + "') cannot be converted to \"BINARY\" because it is malformed. Correct the value as per the syntax, "
                + "or change its format. Use `try_to_binary` to tolerate malformed input and return NULL instead."
                + (SparkSemantics.current().isV42() ? " SQLSTATE: 22018" : "")));
        Expr argument = iff(or(isNull(c.copy(0)), valid), SparkExprs.cast(VarcharType.VARCHAR, nul()), message);
        return SparkExprs.caseWhen(isNull(fn("raise_error", argument)), result, nul());
    }

    /**
     * Batch 31 P31-34 (R2 P0-38, P0-09): Spark's unhex reads an odd number of digits with a leading 0
     * ({@code unhex('123')} is 0x0123) and returns NULL for a character that is not a hex digit
     * ({@code unhex('-123')}, {@code unhex(' 12')}); StarRocks returns an empty value for both. A valid string of
     * {@code 2n} digits gives {@code n} bytes, so a shorter result marks an invalid digit:
     * {@code CASE WHEN length(unhex(p)) * 2 = length(p) THEN hex_decode_binary(p) END} with {@code p} the digits
     * made even. The value is a BINARY as in Spark (hex_decode_binary is the VARBINARY form of the native unhex,
     * which returns a VARCHAR), so lpad(unhex('aabb'), 5) pads with 0x00 (P31-33). It is a CASE, not an if: the
     * native if has no VARBINARY signature and resolved to DECIMALV2 ("Not support cast VARBINARY to DECIMALV2").
     */
    private static Expr sparkUnhex(Call c) {
        return SparkExprs.caseWhen(hexDigitsValid(c), fn("hex_decode_binary", evenHexDigits(c)), nul());
    }

    /**
     * Batch 31 P31-35 (R2 P0-26): Spark's ascii is the code point of the first character ({@code ascii('§')} is
     * 167), StarRocks returns its first byte (194). The UTF-8 bytes of the first character, read as a number
     * {@code v} by {@code conv(hex(c), 16, 10)}, are decoded by their count: two bytes are
     * {@code (v >> 8 & 31) * 64 + (v & 63)}, three and four bytes likewise; one byte or none keeps the native ascii.
     */
    private static Expr sparkAscii(Call c) {
        List<CaseWhenClause> clauses = new ArrayList<>();
        for (int bytes = 2; bytes <= 4; bytes++) {
            Expr code = null;
            for (int i = bytes - 1; i >= 0; i--) {
                int mask = i == bytes - 1 ? (bytes == 2 ? 31 : bytes == 3 ? 15 : 7) : 63;
                Expr part = fn("bitand", i == 0 ? utf8Value(c) : fn("bit_shift_right", utf8Value(c), lit(8L * i)),
                        lit(mask));
                Expr shifted = i == 0 ? part : arith(ArithmeticExpr.Operator.MULTIPLY, part, lit(1L << (6 * i)));
                code = code == null ? shifted : arith(ArithmeticExpr.Operator.ADD, code, shifted);
            }
            clauses.add(new CaseWhenClause(cmp(BinaryType.EQ, fn("length", firstChar(c)), lit(bytes)), code));
        }
        CaseExpr decoded = new CaseExpr(null, clauses, fn("ascii", c.arg(0)));
        return SparkExprs.cast(IntegerType.INT, decoded);
    }

    private static Expr firstChar(Call c) {
        return fn("substring", c.copy(0), lit(1), lit(1));
    }

    private static Expr utf8Value(Call c) {
        return SparkExprs.cast(IntegerType.BIGINT, fn("conv", fn("hex", firstChar(c)), lit(16), lit(10)));
    }

    private static void registerMisc() {
        register("assert_true", c -> c.size() == 1 || c.size() == 2 ? assertTrue(c) : null);
        register("raise_error", c -> c.size() == 1 ? fn("raise_error", userRaised(c.arg(0))) : null);
        // batch 31 P31-59 (R4 P0 url-functions:9): Spark's url_encode is java.net.URLEncoder (a space is '+', '*' is
        // kept and '~' is encoded), the StarRocks one RFC 3986 (%20, %2A, ~); the other characters agree (measured
        // with every printable ASCII character on 4.2.0 and on the cluster). An encoded '%' is %25, so the three
        // replacements never meet the encoding of another character.
        register("url_encode", c -> c.size() == 1 ? fn("replace", fn("replace", fn("replace",
                fn("url_encode", c.arg(0)), str("%20"), str("+")), str("%2A"), str("*")), str("~"), str("%7E")) : null);
        register("unhex", c -> c.size() == 1 ? sparkUnhex(c) : null);
        register("ascii", c -> c.size() == 1 ? sparkAscii(c) : null);
        // Spark accepts hex, utf-8 and base64 (case insensitive); StarRocks spells base64 "encode64" and treats
        // every other unknown format as hex
        register("to_binary", c -> {
            if (c.size() == 1) {
                // batch 31 P31-47: the format is hex by default (ToBinary of 3.5.2 and 4.2.0)
                return checkedBinary(c, "HEX", hexDigitsValid(c), fn("to_binary", evenHexDigits(c), str("hex")));
            }
            if (c.size() != 2) {
                return null;
            }
            String format = constStr(c.arg(1));
            if (format == null) {
                return c.unsupported("the format of to_binary must be a constant");
            }
            switch (format.toLowerCase(Locale.ROOT)) {
                case "hex":
                    // batch 31 P31-34 (R2 P0-09/10/11/21): an odd number of digits has a leading 0 in Spark
                    // (to_binary('123', 'hex') is 0x0123), where StarRocks returned an empty value
                    return checkedBinary(c, "HEX", hexDigitsValid(c), fn("to_binary", evenHexDigits(c), str("hex")));
                case "utf-8":
                case "utf8":
                    return fn("to_binary", c.arg(0), str("utf8"));
                case "base64":
                    // batch 31 P31-34 (R2 P0-05): the empty string is the empty BINARY in Spark, NULL in StarRocks;
                    // a CASE, because the native if has no VARBINARY signature (see sparkUnhex)
                    return checkedBinary(c, "BASE64", new LikePredicate(LikePredicate.Operator.REGEXP, c.copy(0),
                            str(SPARK_BASE64)), SparkExprs.caseWhen(cmp(BinaryType.EQ, c.copy(0), str("")),
                            fn("to_binary", str(""), str("utf8")), fn("to_binary", c.arg(0), str("encode64"))));
                default:
                    return c.unsupported("to_binary format '" + format + "' is not supported, Spark accepts hex, "
                            + "utf-8 and base64");
            }
        });
        register("struct", c -> fn("row", c.args()));
        register("map", c -> {
            if (c.size() % 2 != 0) {
                return c.unsupported("map() needs key and value pairs");
            }
            return new MapExpr(AnyMapType.ANY_MAP, c.args(), c.pos());
        });
        // str_to_map(text[, pairDelim[, keyValueDelim]]): the delimiters are regular expressions in Spark
        register("str_to_map", c -> {
            if (c.size() < 1 || c.size() > 3) {
                return null;
            }
            for (int i = 1; i < c.size(); i++) {
                String delimiter = constStr(c.arg(i));
                if (delimiter == null || !SparkRegexSupport.isPlainLiteral(delimiter)) {
                    return c.unsupported("str_to_map delimiters must be constants without regular expression "
                            + "characters");
                }
            }
            Expr pair = c.size() > 1 ? c.arg(1) : str(",");
            Expr keyValue = c.size() > 2 ? c.arg(2) : str(":");
            return fn("str_to_map", c.arg(0), pair, keyValue);
        });
        // parse_url(url, part[, key]): the two argument form runs the Spark backend parser with the eval mode
        // (contract section 1/3); the QUERY part with a key keeps the native extraction. try_parse_url is the TRY
        // form of Spark 4.2 only.
        for (String name : new String[] {"parse_url", "try_parse_url"}) {
            register(name, c -> {
                boolean tryForm = name.startsWith("try_");
                if (tryForm && !SparkSemantics.current().isV42()) {
                    return null;
                }
                if (c.size() == 2) {
                    return fn(FunctionSet.SPARK_PARSE_URL, c.arg(0), c.arg(1),
                            evalMode(SparkSemantics.current(), tryForm));
                }
                if (c.size() != 3) {
                    return null;
                }
                String part = constStr(c.arg(1));
                if (part == null || !part.equalsIgnoreCase("QUERY")) {
                    return c.unsupported(name + " with three arguments is supported for the QUERY part only");
                }
                return fn("url_extract_parameter", c.arg(0), c.arg(2));
            });
        }
    }

    private static void registerRegexp() {
        // trap 11: the group index defaults to 1 in Spark (StarRocks needs it), and the pattern is a Java regex
        for (String name : new String[] {"regexp_extract", "regexp_extract_all"}) {
            register(name, c -> {
                if (c.size() != 2 && c.size() != 3) {
                    return null;
                }
                String rejected = checkPattern(c, 1);
                if (rejected != null) {
                    return c.unsupported(rejected);
                }
                Expr index = c.size() == 3 ? c.arg(2) : lit(1);
                String indexRejected = checkGroupIndex(c, index);
                if (indexRejected != null) {
                    return c.unsupported(indexRejected);
                }
                checkJavaPattern(c);
                if (constStr(c.arg(1)) == null && !(c.arg(1) instanceof NullLiteral)) {
                    return invalidPatternRaises(c, fn(c.name(), c.arg(0), c.arg(1), index),
                            fn(c.name(), c.copy(0), c.copy(1), c.size() == 3 ? c.copy(2) : lit(1)));
                }
                return fn(c.name(), c.arg(0), c.arg(1), index);
            });
        }
        // regexp_substr(str, regexp): the first match, NULL if there is none
        register("regexp_substr", c -> {
            if (c.size() != 2) {
                return null;
            }
            String rejected = checkPattern(c, 1);
            if (rejected != null) {
                return c.unsupported(rejected);
            }
            // Spark implements regexp_substr as nullif(regexp_extract(str, regexp, 0), ''), so an empty match
            // (the pattern x* for example) is NULL as well
            return fn("nullif", fn("regexp_extract", c.copy(0), c.copy(1), lit(0)), str(""));
        });
        // the replacement of Spark has $1 for a group, RE2 has \1
        register("regexp_replace", c -> {
            if (c.size() != 3 && c.size() != 4) {
                return null;
            }
            String rejected = checkPattern(c, 1);
            if (rejected != null) {
                return c.unsupported(rejected);
            }
            String replacement = constStr(c.arg(2));
            if (replacement == null) {
                return c.unsupported("the replacement of regexp_replace must be a constant, Spark and StarRocks "
                        + "write group references differently");
            }
            String translated = SparkRegexSupport.translateReplacement(replacement);
            if (translated == null) {
                return c.unsupported("the replacement '" + replacement + "' of regexp_replace uses a syntax "
                        + "that StarRocks does not have");
            }
            if (c.size() == 3) {
                return fn("regexp_replace", c.copy(0), c.copy(1), str(translated));
            }
            // Spark 3.5 also takes a start position: the replacement applies to the region that starts there
            Long position = constInt(c.arg(3));
            if (position == null || position <= 0) {
                return c.unsupported("the start position of regexp_replace must be a constant positive integer");
            }
            Expr prefix = fn("substr", c.copy(0), lit(1), lit(position - 1));
            Expr suffix = fn("regexp_replace", fn("substr", c.copy(0), lit(position)), c.copy(1), str(translated));
            return fn("concat", prefix, suffix);
        });
    }

    /** The reason why the constant group index cannot be used, or null (Spark raises REGEX_GROUP_INDEX). */
    private static String checkGroupIndex(Call c, Expr index) {
        Long value = constInt(index);
        if (value == null) {
            // a non-constant index is checked by Spark at run time only
            return null;
        }
        String pattern = constStr(c.arg(1));
        if (pattern == null) {
            return null;
        }
        Integer groups = SparkRegexSupport.groupCount(pattern);
        if (groups == null) {
            return null;
        }
        if (value < 0 || value > groups) {
            return c.name() + ": group index " + value + " is outside the range 0.." + groups + " of the pattern \'"
                    + pattern + "\', Spark raises REGEX_GROUP_INDEX";
        }
        return null;
    }

    /** The reason why the constant pattern at the position cannot run in RE2, or null. */
    private static String checkPattern(Call c, int index) {
        String pattern = constStr(c.arg(index));
        if (pattern == null) {
            return null;
        }
        String feature = SparkRegexSupport.findNonRe2Feature(pattern);
        if (feature == null) {
            return null;
        }
        return "the regular expression '" + pattern + "' uses the " + feature
                + " which is a Java feature that StarRocks (RE2) does not support";
    }

    /**
     * Batch 31 P31-65 (R4 P1 regexp-functions:31): a pattern that Java cannot compile is
     * INVALID_PARAMETER_VALUE.PATTERN in Spark ({@code regexp_extract_all('abc', col0, 1)} with col0 '], [', and the
     * constant {@code '('}; measured on 3.5.2 and 4.2.0). A constant pattern is checked here; for a column the
     * StarRocks function returns NULL on an invalid pattern, and NULL only then when the subject and the pattern are
     * not NULL (no match is '' or []), so that NULL raises: {@code CASE WHEN raise_error(if(s IS NULL OR p IS NULL OR
     * f(s, p) IS NOT NULL, NULL, message)) IS NULL THEN f(s, p) END}.
     */
    private static void checkJavaPattern(Call c) {
        String pattern = constStr(c.arg(1));
        if (pattern == null) {
            return;
        }
        try {
            Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            throw new SemanticException(patternMessagePrefix(c.name()) + pattern + patternMessageSuffix());
        }
    }

    private static Expr invalidPatternRaises(Call c, Expr checked, Expr result) {
        Expr fine = or(or(isNull(c.copy(0)), isNull(c.copy(1))), SparkExprs.isNotNull(checked));
        Expr message = fn("concat", str(patternMessagePrefix(c.name())), c.copy(1), str(patternMessageSuffix()));
        Expr raised = fn("raise_error", iff(fine, SparkExprs.cast(VarcharType.VARCHAR, nul()), message));
        return SparkExprs.caseWhen(isNull(raised), result, nul());
    }

    private static String patternMessagePrefix(String name) {
        return "[INVALID_PARAMETER_VALUE.PATTERN] The value of parameter(s) `regexp` in `" + name + "` is invalid: '";
    }

    private static String patternMessageSuffix() {
        return "'." + (SparkSemantics.current().isV42() ? " SQLSTATE: 22023" : "");
    }

    private static void registerSplit() {
        // trap 10: Spark's split takes a regular expression and a limit, StarRocks' split a literal delimiter
        register("split", c -> {
            if (c.size() != 2 && c.size() != 3) {
                return null;
            }
            String rejected = checkPattern(c, 1);
            if (rejected != null) {
                return c.unsupported(rejected);
            }
            Long limit = null;
            if (c.size() == 3) {
                limit = constInt(c.arg(2));
                if (limit == null) {
                    return c.unsupported("the limit of split must be a constant");
                }
            }
            boolean hasLimit = limit != null && limit > 0;
            String pattern = constStr(c.arg(1));
            if (!hasLimit && pattern != null && pattern.isEmpty()) {
                // batch 28 (B4): Spark splits '' into [""] whatever the pattern (string-functions.sql 16, also with the
                // limit -1 or 0), regexp_split of '' by '' is []; a non-empty string is split into its characters by
                // both (the regexp_split of the other patterns below). The string is read twice.
                return iff(cmp(BinaryType.EQ, c.copy(0), str("")), new ArrayExpr(null, Lists.newArrayList(str(""))),
                        fn("regexp_split", c.arg(0), c.arg(1)));
            }
            if (!hasLimit && pattern != null && SparkRegexSupport.isPlainLiteral(pattern)) {
                return fn("split", c.arg(0), c.arg(1));
            }
            if (hasLimit) {
                // an empty regex with a limit differs between the versions (Spark 3.5 returns the first limit
                // characters, Spark 4.2 the first limit - 1 characters and the rest), so the choice is the constant
                // legacy_truncate; it is fixed here, from the snapshot of the statement being parsed
                boolean legacyTruncate = !SparkSemantics.current().isV42();
                return fn(FunctionSet.SPARK_SPLIT, c.arg(0), c.arg(1), new IntLiteral(limit, IntegerType.INT),
                        new BoolLiteral(legacyTruncate));
            }
            return fn("regexp_split", c.arg(0), c.arg(1));
        });
    }

    /**
     * The three argument locate/position of Spark: a NULL start returns 0 even when the needle or the string is
     * NULL, and any other NULL returns NULL, while StarRocks returns NULL for any NULL argument. An empty needle
     * returns 1 in Spark for every start of 1 or more, even past the end of the string, while StarRocks returns
     * the start itself, or 0 past the end. The start is evaluated twice, for the null check and for the position.
     */
    private static Expr locateWithStart(Call c) {
        Expr anyNull = or(isNull(c.copy(0)), isNull(c.copy(1)));
        Expr emptyNeedle = and(cmp(BinaryType.EQ, c.copy(0), str("")),
                cmp(BinaryType.GE, c.copy(2), lit(1)));
        return iff(isNull(c.copy(2)), lit(0),
                iff(anyNull, nul(),
                        iff(emptyNeedle, lit(1), fn("locate", c.arg(0), c.arg(1), c.arg(2)))));
    }

    /**
     * Batch 31 fix11 P31-87 (R5 postgreSQL/strings 122): an empty set of characters trims nothing in Spark (3.5.2 and
     * 4.2.0: {@code btrim(binary('\\000trim\\000'), binary(''))} is the value, {@code ltrim('', 'xx')} too), where the
     * StarRocks trim raised "The second parameter should not be empty string". A literal empty set, also of BINARY,
     * is the value itself; a set that is empty only at run time keeps the StarRocks error.
     */
    private static boolean isEmptyLiteral(Expr chars) {
        if (chars instanceof StringLiteral literal) {
            return literal.getValue().isEmpty();
        }
        return chars instanceof CastExpr cast && cast.getChildren().size() == 1 && isEmptyLiteral(cast.getChild(0));
    }
}
