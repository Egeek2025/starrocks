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
import com.starrocks.common.util.TimeUtils;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.FunctionCallExpr;
import com.starrocks.sql.ast.expression.StringLiteral;
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;
import com.starrocks.type.ScalarType;
import com.starrocks.type.Type;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The frontend fold of the Spark string conversions of a constant: {@code spark_string_to_int/bigint} and their
 * {@code _ansi} forms, and {@code spark_string_to_double/float/decimal/date/timestamp/boolean(value, eval_mode)}.
 * These are what a string constant becomes in a comparison ({@code dt = '2026-01-01'}), in an explicit
 * {@code CAST('...' AS ...)} and in the one argument {@code to_date} / {@code to_timestamp}.
 *
 * <p>Without the fold the predicate reaches the storage layer as a function call, and partition pruning, zone
 * maps and the prefix index, which all need a literal, are lost. The fold runs on the lowered operators
 * ({@code ScalarOperatorEvaluator}), so the analyzed expression, and with it the SQL a view stores, keeps the
 * call.
 *
 * <p>Every parser here is a port of the backend function of the same name
 * ({@code be/src/exprs/spark_string_functions.cpp}), which in turn follows Spark: the frontend and the backend
 * must give the same value for the same string. Where that cannot be guaranteed from here the constant is left
 * to the backend: a non finite DOUBLE, a negative zero, a timestamp with a zone or without a date, a wall clock
 * inside a daylight saving gap of the session zone, and the year 0.
 *
 * <p>A constant that does not parse is NULL in the LEGACY and TRY modes, so it folds to a typed NULL; in ANSI
 * mode it has to raise when (and only when) it is evaluated, so the call is kept and the backend raises.
 */
public final class SparkConstantFolding {
    private static final String PREFIX = "spark_string_to_";

    /** Cast.processFloatingPointSpecialLiterals, the literals Spark accepts when Java rejects the text. */
    private static final Set<String> FLOATING_SPECIAL_LITERALS =
            Set.of("inf", "+inf", "infinity", "+infinity", "-inf", "-infinity", "nan");

    private static final Set<String> TRUE_STRINGS = Set.of("t", "true", "y", "yes", "1");
    private static final Set<String> FALSE_STRINGS = Set.of("f", "false", "n", "no", "0");

    /** The string is not a value of the target type: NULL, or an error in ANSI mode. */
    private static final Conversion INVALID = new Conversion(Outcome.INVALID, null);
    /** The string is a value of the target type that only the backend computes. */
    private static final Conversion BACKEND = new Conversion(Outcome.BACKEND, null);
    /** Not a conversion this class knows: nothing can be said about the call. */
    private static final Conversion UNKNOWN = new Conversion(Outcome.UNKNOWN, null);

    private enum Outcome {
        CONSTANT, BACKEND, INVALID, UNKNOWN
    }

    private static final class Conversion {
        private final Outcome outcome;
        private final ConstantOperator constant;

        private Conversion(Outcome outcome, ConstantOperator constant) {
            this.outcome = outcome;
            this.constant = constant;
        }
    }

    private static Conversion constant(ConstantOperator value) {
        return new Conversion(Outcome.CONSTANT, value);
    }

    private SparkConstantFolding() {
    }

    /**
     * Folds a Spark string conversion whose arguments are constants, a DECIMAL check with a NULL operand
     * ({@link #foldDecimalCheck}), or a Spark datetime formatting or parsing of constants
     * ({@link SparkDateTimeFolding}).
     *
     * @return the constant, or null when the call is not such a conversion or has to stay a call (the value is
     *         computed by the backend, or the string is invalid and the mode is ANSI)
     */
    public static ScalarOperator fold(CallOperator call) {
        String function = call.getFnName();
        if (function == null) {
            return null;
        }
        String name = function.toLowerCase(Locale.ROOT);
        if (FunctionSet.SPARK_DECIMAL_CHECK.equals(name) || FunctionSet.SPARK_DECIMAL_DIV_CHECK.equals(name)) {
            return foldDecimalCheck(call);
        }
        // spark_from_unixtime, spark_date_format and spark_to_date of constants (audit-plan-impact.md C1)
        ScalarOperator datetime = SparkDateTimeFolding.fold(name, call);
        if (datetime != null) {
            return datetime;
        }
        if (!name.startsWith(PREFIX)) {
            return null;
        }
        List<ScalarOperator> arguments = call.getArguments();
        if (arguments.isEmpty() || !(arguments.get(0) instanceof ConstantOperator)) {
            return null;
        }
        ConstantOperator source = (ConstantOperator) arguments.get(0);
        if (source.isNull() || !source.getType().isStringType()) {
            return null;
        }
        Boolean raises = raisesOnInvalidInput(name, arguments);
        if (raises == null) {
            return null;
        }
        Conversion conversion = convert(name, source.getVarchar(), call.getType());
        switch (conversion.outcome) {
            case CONSTANT:
                return conversion.constant;
            case INVALID:
                return raises ? null : ConstantOperator.createNull(call.getType());
            default:
                return null;
        }
    }

    /**
     * spark_decimal_check / spark_decimal_div_check(value, left, right, eval_mode) with constant arguments. They are
     * excluded from the NULL argument shortcut of the evaluator (SparkFunctionNames.NULL_ARG_NO_FOLD) because a
     * NULL value next to two non NULL operands is an overflow or a zero divisor, which raises in ANSI mode. A NULL
     * left or right operand is not: the backend skips the row (no error in any mode) and the native arithmetic
     * result is NULL (be/src/exprs/spark_math_functions.cpp, decimal_check and decimal_div_check), so the call is
     * NULL. Folding it keeps the null rejection of the optimizer working ({@code Utils.canEliminateNull}): a
     * correlated {@code x > avg(y) * 1.2} turns the left outer join of the decorrelated subquery into an inner join
     * as in the native dialect (spark-sql-perf q1, q30, q32, q81, q92; audit-plan-impact.md).
     *
     * @return a typed NULL when an operand is a NULL constant, otherwise null (the call stays)
     */
    private static ScalarOperator foldDecimalCheck(CallOperator call) {
        List<ScalarOperator> arguments = call.getArguments();
        if (arguments.size() != 4) {
            return null;
        }
        for (int i = 1; i <= 2; i++) {
            ScalarOperator operand = arguments.get(i);
            if (operand instanceof ConstantOperator && ((ConstantOperator) operand).isNull()) {
                return ConstantOperator.createNull(call.getType());
            }
        }
        return null;
    }

    /**
     * Whether the analyzed call is a Spark string conversion of a string literal that is a value of the target
     * type, so that the call cannot raise whatever its mode. The lazy IN rewrite uses it: a list of valid
     * constants needs no lazy evaluation.
     */
    public static boolean neverRaises(FunctionCallExpr call) {
        String function = call.getFunctionName();
        if (function == null || call.getChildren().isEmpty()) {
            return false;
        }
        String name = function.toLowerCase(Locale.ROOT);
        Expr source = call.getChild(0);
        if (!name.startsWith(PREFIX) || !(source instanceof StringLiteral) || call.getType() == null) {
            return false;
        }
        Outcome outcome = convert(name, ((StringLiteral) source).getValue(), call.getType()).outcome;
        return outcome == Outcome.CONSTANT || outcome == Outcome.BACKEND;
    }

    /**
     * Whether an invalid string makes the call raise: the {@code _ansi} forms always, the forms without a mode
     * never, and the others when their constant eval_mode is ANSI. Null when the mode cannot be read.
     */
    private static Boolean raisesOnInvalidInput(String name, List<ScalarOperator> arguments) {
        if (name.endsWith("_ansi")) {
            return arguments.size() == 1 ? Boolean.TRUE : null;
        }
        if (name.equals("spark_string_to_int") || name.equals("spark_string_to_bigint")) {
            return arguments.size() == 1 ? Boolean.FALSE : null;
        }
        if (arguments.size() != 2 || !(arguments.get(1) instanceof ConstantOperator)) {
            return null;
        }
        ConstantOperator mode = (ConstantOperator) arguments.get(1);
        if (mode.isNull() || !mode.getType().isTinyint() || !(mode.getValue() instanceof Number)) {
            return null;
        }
        int code = ((Number) mode.getValue()).intValue();
        if (code == SparkEvalMode.ANSI.code()) {
            return Boolean.TRUE;
        }
        if (code == SparkEvalMode.LEGACY.code() || code == SparkEvalMode.TRY.code()) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static Conversion convert(String name, String value, Type type) {
        try {
            switch (name) {
                case "spark_string_to_int":
                    return type.isInt() ? integral(value, true, type) : UNKNOWN;
                case "spark_string_to_bigint":
                    return type.isBigint() ? integral(value, true, type) : UNKNOWN;
                case "spark_string_to_int_ansi":
                    return type.isInt() ? integral(value, false, type) : UNKNOWN;
                case "spark_string_to_bigint_ansi":
                    return type.isBigint() ? integral(value, false, type) : UNKNOWN;
                case "spark_string_to_tinyint_ansi":
                    return type.isTinyint() ? integral(value, false, type) : UNKNOWN;
                case "spark_string_to_smallint_ansi":
                    return type.isSmallint() ? integral(value, false, type) : UNKNOWN;
                case "spark_string_to_double":
                    return type.isDouble() ? floating(value, false) : UNKNOWN;
                case "spark_string_to_float":
                    return type.isFloat() ? floating(value, true) : UNKNOWN;
                case "spark_string_to_decimal":
                    return decimal(value, type);
                case "spark_string_to_date":
                    return type.isDate() ? date(value) : UNKNOWN;
                case "spark_string_to_timestamp":
                    return type.isDatetime() ? timestamp(value) : UNKNOWN;
                case "spark_string_to_boolean":
                    return type.isBoolean() ? bool(value) : UNKNOWN;
                default:
                    return UNKNOWN;
            }
        } catch (RuntimeException e) {
            // a value the constant classes reject: the backend decides
            return UNKNOWN;
        }
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isHexDigit(char c) {
        return isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    /** UTF8String.trimAll: the characters up to U+0020 and U+007F at both ends (is_spark_trimmable). */
    private static String sparkTrim(String value) {
        int begin = 0;
        int end = value.length();
        while (begin < end && isSparkTrimmable(value.charAt(begin))) {
            begin++;
        }
        while (end > begin && isSparkTrimmable(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(begin, end);
    }

    private static boolean isSparkTrimmable(char c) {
        return c <= 0x20 || c == 0x7f;
    }

    /** The ASCII letters in lower case; every other character is kept, like the backend comparison. */
    private static String asciiLower(String value) {
        StringBuilder lower = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            lower.append(c >= 'A' && c <= 'Z' ? (char) (c - 'A' + 'a') : c);
        }
        return lower.toString();
    }

    // ---------------------------------------------------------------- TINYINT / SMALLINT / INT / BIGINT

    /**
     * parse_spark_integral (UTF8String.toInt/toLong): an optional sign and digits; the lenient form also takes a
     * fractional part, which is dropped. A value outside the target range is invalid.
     */
    private static Conversion integral(String value, boolean lenient, Type type) {
        String text = sparkTrim(value);
        if (text.isEmpty()) {
            return INVALID;
        }
        int pos = 0;
        boolean negative = text.charAt(0) == '-';
        if (negative || text.charAt(0) == '+') {
            if (text.length() == 1) {
                return INVALID;
            }
            pos = 1;
        }
        int digitsStart = pos;
        while (pos < text.length() && isDigit(text.charAt(pos))) {
            pos++;
        }
        String digits = text.substring(digitsStart, pos);
        if (pos < text.length()) {
            if (!lenient || text.charAt(pos) != '.') {
                return INVALID;
            }
            for (int i = pos + 1; i < text.length(); i++) {
                if (!isDigit(text.charAt(i))) {
                    return INVALID;
                }
            }
        }
        BigInteger number = digits.isEmpty() ? BigInteger.ZERO : new BigInteger(digits);
        if (negative) {
            number = number.negate();
        }
        if (type.isTinyint()) {
            return inRange(number, Byte.MIN_VALUE, Byte.MAX_VALUE)
                    ? constant(ConstantOperator.createTinyInt(number.byteValue())) : INVALID;
        }
        if (type.isSmallint()) {
            return inRange(number, Short.MIN_VALUE, Short.MAX_VALUE)
                    ? constant(ConstantOperator.createSmallInt(number.shortValue())) : INVALID;
        }
        if (type.isInt()) {
            return inRange(number, Integer.MIN_VALUE, Integer.MAX_VALUE)
                    ? constant(ConstantOperator.createInt(number.intValue())) : INVALID;
        }
        return inRange(number, Long.MIN_VALUE, Long.MAX_VALUE)
                ? constant(ConstantOperator.createBigint(number.longValue())) : INVALID;
    }

    private static boolean inRange(BigInteger number, long min, long max) {
        return number.compareTo(BigInteger.valueOf(min)) >= 0 && number.compareTo(BigInteger.valueOf(max)) <= 0;
    }

    // ---------------------------------------------------------------- DOUBLE / FLOAT

    /**
     * parse_spark_floating: Java's Double.parseDouble / Float.parseFloat on the trimmed string, then Spark's own
     * literals. The grammar is checked by {@link #javaFloatingNumberEnd}, the same function as the backend's
     * classify_java_floating, and the number is converted by the JDK, which rounds like strtod / strtof.
     */
    private static Conversion floating(String value, boolean isFloat) {
        String text = value.trim();
        if (text.isEmpty()) {
            return INVALID;
        }
        boolean negative = text.charAt(0) == '-';
        String body = negative || text.charAt(0) == '+' ? text.substring(1) : text;
        if (body.equals("NaN") || body.equals("Infinity")) {
            return BACKEND;
        }
        int end = javaFloatingNumberEnd(body);
        if (end < 0) {
            return FLOATING_SPECIAL_LITERALS.contains(asciiLower(text)) ? BACKEND : INVALID;
        }
        String number = body.substring(0, end);
        double parsed = isFloat ? Float.parseFloat(number) : Double.parseDouble(number);
        if (Double.isNaN(parsed) || Double.isInfinite(parsed) || (parsed == 0.0 && negative)) {
            // an overflow is +/-Infinity, and -0.0 has no constant form here
            return BACKEND;
        }
        double signed = negative ? -parsed : parsed;
        return constant(isFloat ? ConstantOperator.createFloat(signed) : ConstantOperator.createDouble(signed));
    }

    /**
     * Batch 15: the DOUBLE value of Spark's string to DOUBLE cast, the non finite values included, for the analysis
     * time checks that need the value itself and not a constant operator (the percentage of percentile_cont WITHIN
     * GROUP: {@code '0.5'}, {@code CAST('NaN' AS DOUBLE)}, {@code CAST('Infinity' AS DOUBLE)}). The same grammar as
     * {@link #floating}: Java's parseDouble on the trimmed string, then Cast.processFloatingPointSpecialLiterals.
     *
     * @return the value, or null when the string is not a DOUBLE (NULL in LEGACY, an error in ANSI)
     */
    public static Double sparkStringToDouble(String value) {
        String text = value.trim();
        if (text.isEmpty()) {
            return null;
        }
        boolean negative = text.charAt(0) == '-';
        String body = negative || text.charAt(0) == '+' ? text.substring(1) : text;
        if (body.equals("NaN")) {
            return Double.NaN;
        }
        if (body.equals("Infinity")) {
            return negative ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        int end = javaFloatingNumberEnd(body);
        if (end < 0) {
            String lower = asciiLower(text);
            if (!FLOATING_SPECIAL_LITERALS.contains(lower)) {
                return null;
            }
            if (lower.equals("nan")) {
                return Double.NaN;
            }
            return lower.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        double parsed = Double.parseDouble(body.substring(0, end));
        return negative ? -parsed : parsed;
    }

    /**
     * The end of the number of a Java floating point literal without its sign, which must be followed by nothing
     * or by one of the suffixes f, F, d and D; -1 when the text is not such a literal.
     * <pre>
     *   Decimal: Digits [ "." [Digits] ] [Exponent]  |  "." Digits [Exponent]      Exponent: (e|E) [+-] Digits
     *   Hex:     0(x|X) [HexDigits] [ "." [HexDigits] ] (p|P) [+-] Digits, with at least one hexadecimal digit
     * </pre>
     */
    private static int javaFloatingNumberEnd(String text) {
        int length = text.length();
        int pos = 0;
        boolean foundDigit = false;
        if (length >= 2 && text.charAt(0) == '0' && (text.charAt(1) == 'x' || text.charAt(1) == 'X')) {
            pos = 2;
            while (pos < length && isHexDigit(text.charAt(pos))) {
                foundDigit = true;
                pos++;
            }
            if (pos < length && text.charAt(pos) == '.') {
                pos++;
                while (pos < length && isHexDigit(text.charAt(pos))) {
                    foundDigit = true;
                    pos++;
                }
            }
            if (!foundDigit || pos == length || (text.charAt(pos) != 'p' && text.charAt(pos) != 'P')) {
                return -1;
            }
            pos = exponentEnd(text, pos + 1);
            if (pos < 0) {
                return -1;
            }
        } else {
            while (pos < length && isDigit(text.charAt(pos))) {
                foundDigit = true;
                pos++;
            }
            if (pos < length && text.charAt(pos) == '.') {
                pos++;
                while (pos < length && isDigit(text.charAt(pos))) {
                    foundDigit = true;
                    pos++;
                }
            }
            if (!foundDigit) {
                return -1;
            }
            if (pos < length && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
                pos = exponentEnd(text, pos + 1);
                if (pos < 0) {
                    return -1;
                }
            }
        }
        int end = pos;
        if (pos < length && "fFdD".indexOf(text.charAt(pos)) >= 0) {
            pos++;
        }
        return pos == length ? end : -1;
    }

    /** The end of {@code [+-] Digits} starting at pos, or -1 when there is no digit. */
    private static int exponentEnd(String text, int start) {
        int pos = start;
        if (pos < text.length() && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) {
            pos++;
        }
        int digits = pos;
        while (pos < text.length() && isDigit(text.charAt(pos))) {
            pos++;
        }
        return pos == digits ? -1 : pos;
    }

    // ---------------------------------------------------------------- DECIMAL

    /**
     * string_to_decimal: parse_spark_decimal_text on the trimmed string (a sign, digits with at most one dot and
     * an exponent of at most 400), HALF_UP to the target scale, and the check against the target precision.
     */
    private static Conversion decimal(String value, Type type) {
        if (!type.isDecimalV3() || type.isDecimal256()) {
            return UNKNOWN;
        }
        ScalarType target = (ScalarType) type;
        int precision = target.getScalarPrecision();
        int scale = target.getScalarScale();
        if (precision < 1 || precision > 38 || scale < 0 || scale > precision) {
            return UNKNOWN;
        }
        String text = value.trim();
        int length = text.length();
        int pos = 0;
        boolean negative = false;
        if (pos < length && (text.charAt(pos) == '-' || text.charAt(pos) == '+')) {
            negative = text.charAt(pos) == '-';
            pos++;
        }
        StringBuilder digits = new StringBuilder();
        int digitScale = 0;
        boolean foundDot = false;
        for (; pos < length; pos++) {
            char c = text.charAt(pos);
            if (isDigit(c)) {
                digits.append(c);
                if (foundDot) {
                    digitScale++;
                }
            } else if (c == '.' && !foundDot) {
                foundDot = true;
            } else if ((c == 'e' || c == 'E') && digits.length() > 0) {
                break;
            } else {
                return INVALID;
            }
        }
        if (digits.length() == 0) {
            return INVALID;
        }
        int exponent = 0;
        if (pos < length) {
            pos++;
            boolean negativeExponent = false;
            if (pos < length && (text.charAt(pos) == '-' || text.charAt(pos) == '+')) {
                negativeExponent = text.charAt(pos) == '-';
                pos++;
            }
            if (pos == length) {
                return INVALID;
            }
            for (; pos < length; pos++) {
                char c = text.charAt(pos);
                if (!isDigit(c)) {
                    return INVALID;
                }
                exponent = exponent * 10 + (c - '0');
                if (exponent > 400) {
                    return INVALID;
                }
            }
            if (negativeExponent) {
                exponent = -exponent;
            }
        }
        BigDecimal exact = new BigDecimal(new BigInteger(digits.toString()), digitScale - exponent);
        BigDecimal rounded = exact.setScale(scale, RoundingMode.HALF_UP);
        if (rounded.signum() != 0 && rounded.unscaledValue().toString().length() > precision) {
            return INVALID;
        }
        return constant(ConstantOperator.createDecimal(negative ? rounded.negate() : rounded, type));
    }

    // ---------------------------------------------------------------- BOOLEAN

    private static Conversion bool(String value) {
        String text = asciiLower(value.trim());
        if (TRUE_STRINGS.contains(text)) {
            return constant(ConstantOperator.createBoolean(true));
        }
        if (FALSE_STRINGS.contains(text)) {
            return constant(ConstantOperator.createBoolean(false));
        }
        return INVALID;
    }

    // ---------------------------------------------------------------- DATE

    private static boolean validDateDigits(int segment, int digits) {
        return segment == 0 ? (digits >= 4 && digits <= 7) : (digits > 0 && digits <= 2);
    }

    /** date::check for the years 1 to 9999, where the StarRocks and the Java calendars agree. */
    private static boolean validDate(long year, int month, int day) {
        return year >= 1 && year <= 9999 && month >= 1 && month <= 12 && day >= 1
                && day <= YearMonth.of((int) year, month).lengthOfMonth();
    }

    /**
     * The year 0, which the backend stores and this class leaves to it: 0000-02-29 is not a date there
     * (date::check has no leap day in the year 0).
     */
    private static boolean validDateOfYearZero(int month, int day) {
        return month >= 1 && month <= 12 && day >= 1 && day <= YearMonth.of(2001, month).lengthOfMonth();
    }

    /** parse_spark_date (SparkDateTimeUtils.stringToDate). */
    private static Conversion date(String value) {
        String text = sparkTrim(value);
        int end = text.length();
        if (end == 0) {
            return INVALID;
        }
        int j = 0;
        int sign = 1;
        if (text.charAt(0) == '-' || text.charAt(0) == '+') {
            sign = text.charAt(0) == '-' ? -1 : 1;
            j = 1;
        }
        int[] segments = {1, 1, 1};
        int i = 0;
        int current = 0;
        int digits = 0;
        while (j < end && !(text.charAt(j) == ' ' || text.charAt(j) == 'T')) {
            char b = text.charAt(j);
            if (i < 2 && b == '-') {
                if (!validDateDigits(i, digits)) {
                    return INVALID;
                }
                segments[i] = current;
                current = 0;
                digits = 0;
                i++;
            } else {
                if (!isDigit(b)) {
                    return INVALID;
                }
                digits++;
                if (digits > 7) {
                    return INVALID;
                }
                current = current * 10 + (b - '0');
            }
            j++;
        }
        if (!validDateDigits(i, digits)) {
            return INVALID;
        }
        if (i < 2 && j < end) {
            return INVALID;
        }
        segments[i] = current;
        long year = (long) sign * segments[0];
        if (year == 0) {
            return validDateOfYearZero(segments[1], segments[2]) ? BACKEND : INVALID;
        }
        if (!validDate(year, segments[1], segments[2])) {
            return INVALID;
        }
        return constant(ConstantOperator.createDate(
                LocalDateTime.of((int) year, segments[1], segments[2], 0, 0, 0)));
    }

    // ---------------------------------------------------------------- TIMESTAMP

    private static boolean validTimestampDigits(int segment, int digits) {
        if (segment == 6) {
            return true;
        }
        if (segment == 0) {
            return digits >= 4 && digits <= 6;
        }
        if (segment == 7) {
            return digits <= 2;
        }
        return digits > 0 && digits <= 2;
    }

    /**
     * parse_spark_timestamp (SparkDateTimeUtils.parseTimestampString and stringToTimestamp) for a string with a
     * date and without a zone, whose value is its own wall clock unless that falls into a daylight saving gap of
     * the session zone. The other valid forms depend on a zone or on the current date and stay in the backend.
     */
    private static Conversion timestamp(String value) {
        // Spark tests the first byte of the untrimmed string for the 'T' of a time without a date
        if (!value.isEmpty() && value.charAt(0) == 'T') {
            return UNKNOWN;
        }
        String text = sparkTrim(value);
        int end = text.length();
        if (end == 0) {
            return INVALID;
        }
        int j = 0;
        int yearSign = 0;
        if (text.charAt(0) == '-' || text.charAt(0) == '+') {
            yearSign = text.charAt(0) == '-' ? -1 : 1;
            j = 1;
        }
        int[] segments = {1, 1, 1, 0, 0, 0, 0, 0, 0};
        int i = 0;
        int current = 0;
        int digits = 0;
        int fractionDigits = 0;
        while (j < end) {
            char b = text.charAt(j);
            if (!isDigit(b)) {
                if (i < 2) {
                    if (b != '-') {
                        // "12:34:56", a time without a date, or an invalid character
                        return UNKNOWN;
                    }
                } else if (i == 2) {
                    if (b != ' ' && b != 'T') {
                        return INVALID;
                    }
                } else if (i == 3 || i == 4) {
                    if (b != ':') {
                        // a zone is only read after the seconds: '2020-01-01 10:00+01:00' is NULL in the backend
                        // and in Spark (measured), not a zone left to the backend
                        return INVALID;
                    }
                } else if (i == 5) {
                    if (b != '.') {
                        // the rest of the string is a zone
                        return UNKNOWN;
                    }
                } else {
                    // a zone after the fraction
                    return UNKNOWN;
                }
                if (!validTimestampDigits(i, digits)) {
                    return INVALID;
                }
                segments[i] = current;
                current = 0;
                digits = 0;
                i++;
            } else {
                if (i == 6) {
                    fractionDigits++;
                    if (digits < 6) {
                        current = current * 10 + (b - '0');
                    }
                } else {
                    if (digits >= 6) {
                        return INVALID;
                    }
                    current = current * 10 + (b - '0');
                }
                digits++;
            }
            j++;
        }
        if (!validTimestampDigits(i, digits)) {
            return INVALID;
        }
        segments[i] = current;
        while (fractionDigits < 6) {
            segments[6] *= 10;
            fractionDigits++;
        }
        long year = (long) (yearSign == 0 ? 1 : yearSign) * segments[0];
        if (segments[3] > 23 || segments[4] > 59 || segments[5] > 59) {
            return INVALID;
        }
        if (year == 0) {
            return validDateOfYearZero(segments[1], segments[2]) ? BACKEND : INVALID;
        }
        if (!validDate(year, segments[1], segments[2])) {
            return INVALID;
        }
        LocalDateTime wallClock = LocalDateTime.of((int) year, segments[1], segments[2], segments[3], segments[4],
                segments[5], segments[6] * 1000);
        ZoneId zone = TimeUtils.getTimeZone().toZoneId();
        if (zone.getRules().getValidOffsets(wallClock).isEmpty()) {
            // inside a gap: Spark (ZonedDateTime.of) moves the wall clock forward, the backend computes it
            return BACKEND;
        }
        return constant(ConstantOperator.createDatetime(wallClock));
    }
}
