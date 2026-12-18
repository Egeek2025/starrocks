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
import com.starrocks.sql.optimizer.operator.scalar.CallOperator;
import com.starrocks.sql.optimizer.operator.scalar.ConstantOperator;
import com.starrocks.sql.optimizer.operator.scalar.ScalarOperator;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * The frontend fold of the Spark datetime formatting and parsing of constants: {@code spark_from_unixtime(seconds[,
 * pattern])}, {@code spark_date_format(datetime, pattern)} and {@code spark_to_date(string, pattern, eval_mode)}
 * (audit-plan-impact.md C1). Without it {@code dt = from_unixtime(1700000000, 'yyyyMMdd')} reaches the scan as a
 * function call, and the partition pruning, the zone maps and the prefix index, which need a literal, are lost: a
 * table partitioned by day is scanned in full.
 *
 * <p>Batch 29: the optional time parser policy argument does not change what is folded: the folded patterns format,
 * and an exact rendering of them parses, alike under SimpleDateFormat and DateTimeFormatter.
 *
 * <p>Only what gives one answer in the backend ({@code be/src/exprs/spark_date_functions.cpp}, SimpleDateFormat
 * rules), in Spark 3.5.2 and in Spark 4.2.0 (LEGACY and CORRECTED time parser policies, ANSI on and off) is folded;
 * everything else returns null and is left to the backend:
 * <ul>
 *   <li>the pattern is made of the fixed width fields {@code yyyy MM dd HH mm ss} and the separators
 *       {@code - / : . _} and the space. Any other letter, a quote, or a field of another width is not folded;</li>
 *   <li>the year is 1900..9999: before the Gregorian cutover the LEGACY calendar is the hybrid Julian one, and after
 *       9999 the backend returns NULL while Spark prints a five digit year;</li>
 *   <li>a parsed string is the exact rendering of the pattern (every digit present, no sign, no trailing text) and a
 *       valid date and time: the lenient widths, the trailing text and the invalid dates are where the LEGACY and
 *       CORRECTED parsers, and the LEGACY and ANSI modes, disagree. A wall clock that is not exactly one instant of
 *       the session zone (a daylight saving gap or overlap) is not folded either.</li>
 * </ul>
 * The zone is the session zone ({@link TimeUtils#getTimeZone()}), the zone the backend reads from the query options
 * and the one {@link SparkConstantFolding} uses for the timestamp strings.
 */
final class SparkDateTimeFolding {
    static final int MIN_YEAR = 1900;
    static final int MAX_YEAR = 9999;
    /** Far outside the years 1900..9999, so that Instant.ofEpochSecond never throws. */
    private static final long MAX_ABS_SECONDS = 400_000_000_000L;
    private static final String DEFAULT_PATTERN = "yyyy-MM-dd HH:mm:ss";
    private static final String SEPARATORS = "-/:._ ";

    private enum Field {
        YEAR('y', 4), MONTH('M', 2), DAY('d', 2), HOUR('H', 2), MINUTE('m', 2), SECOND('s', 2);

        private final char letter;
        private final int width;

        Field(char letter, int width) {
            this.letter = letter;
            this.width = width;
        }

        static Field of(char letter, int count) {
            for (Field field : values()) {
                if (field.letter == letter && field.width == count) {
                    return field;
                }
            }
            return null;
        }
    }

    /** A pattern piece: a field, or a literal separator character. */
    private static final class Piece {
        private final Field field;
        private final char literal;

        private Piece(Field field, char literal) {
            this.field = field;
            this.literal = literal;
        }
    }

    private SparkDateTimeFolding() {
    }

    /**
     * @param name the lowercase function name
     * @return the constant, or null when the call is not one of the three functions or has to stay a call
     */
    static ScalarOperator fold(String name, CallOperator call) {
        switch (name) {
            case FunctionSet.SPARK_FROM_UNIXTIME:
                return foldFromUnixtime(call);
            case "spark_date_format":
                return foldDateFormat(call);
            case "spark_to_date":
                return foldToDate(call);
            default:
                return null;
        }
    }

    private static ConstantOperator constantArgument(CallOperator call, int index) {
        ScalarOperator argument = call.getArguments().get(index);
        if (!(argument instanceof ConstantOperator) || ((ConstantOperator) argument).isNull()) {
            return null;
        }
        return (ConstantOperator) argument;
    }

    private static String stringArgument(CallOperator call, int index) {
        ConstantOperator constant = constantArgument(call, index);
        return constant == null || !constant.getType().isStringType() ? null : constant.getVarchar();
    }

    private static ScalarOperator foldFromUnixtime(CallOperator call) {
        int size = call.getArguments().size();
        // batch 29: a third argument is the constant time parser policy, which does not change the folded patterns
        if ((size != 1 && size != 2 && !(size == 3 && constantArgument(call, 2) != null))
                || !call.getType().isStringType()) {
            return null;
        }
        ConstantOperator seconds = constantArgument(call, 0);
        if (seconds == null || !seconds.getType().isBigint()) {
            return null;
        }
        String pattern = size == 1 ? DEFAULT_PATTERN : stringArgument(call, 1);
        List<Piece> pieces = compile(pattern);
        long value = seconds.getBigint();
        if (pieces == null || Math.abs(value) > MAX_ABS_SECONDS) {
            return null;
        }
        LocalDateTime wallClock = LocalDateTime.ofInstant(Instant.ofEpochSecond(value), zone());
        return format(pieces, wallClock);
    }

    private static ScalarOperator foldDateFormat(CallOperator call) {
        int size = call.getArguments().size();
        if ((size != 2 && !(size == 3 && constantArgument(call, 2) != null)) || !call.getType().isStringType()) {
            return null;
        }
        ConstantOperator datetime = constantArgument(call, 0);
        if (datetime == null || !datetime.getType().isDatetime()) {
            return null;
        }
        List<Piece> pieces = compile(stringArgument(call, 1));
        if (pieces == null) {
            return null;
        }
        return format(pieces, datetime.getDatetime());
    }

    private static ScalarOperator foldToDate(CallOperator call) {
        int size = call.getArguments().size();
        if ((size != 2 && size != 3 && size != 4) || !call.getType().isDate()) {
            return null;
        }
        // the eval_mode only decides what an invalid string gives, and an invalid string is not folded; it still has
        // to be a constant so that nothing about the call is row dependent. The same holds for the time parser
        // policy before it (batch 29): an exact rendering of a folded pattern parses alike under every policy
        for (int i = 2; i < size; i++) {
            if (constantArgument(call, i) == null) {
                return null;
            }
        }
        String value = stringArgument(call, 0);
        List<Piece> pieces = compile(stringArgument(call, 1));
        if (value == null || pieces == null || !hasEachDateFieldOnce(pieces)) {
            return null;
        }
        int[] fields = parseExact(pieces, value);
        if (fields == null) {
            return null;
        }
        LocalDateTime wallClock = LocalDateTime.of(fields[0], fields[1], fields[2], fields[3], fields[4], fields[5]);
        // SimpleDateFormat parses to an instant of the session zone, Spark then takes its date: a wall clock that is
        // not exactly one instant can move (a gap) or is ambiguous (an overlap), so it is left to the backend
        if (zone().getRules().getValidOffsets(wallClock).size() != 1) {
            return null;
        }
        return ConstantOperator.createDate(wallClock.toLocalDate().atStartOfDay());
    }

    private static ZoneId zone() {
        return TimeUtils.getTimeZone().toZoneId();
    }

    /** The pieces of a pattern, or null when the pattern has anything but the fixed width fields and separators. */
    private static List<Piece> compile(String pattern) {
        if (pattern == null || pattern.isEmpty()) {
            return null;
        }
        List<Piece> pieces = new ArrayList<>();
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i);
            if (SEPARATORS.indexOf(c) >= 0) {
                pieces.add(new Piece(null, c));
                i++;
                continue;
            }
            int end = i;
            while (end < pattern.length() && pattern.charAt(end) == c) {
                end++;
            }
            Field field = Field.of(c, end - i);
            if (field == null) {
                return null;
            }
            pieces.add(new Piece(field, c));
            i = end;
        }
        return pieces;
    }

    private static ScalarOperator format(List<Piece> pieces, LocalDateTime wallClock) {
        if (wallClock.getYear() < MIN_YEAR || wallClock.getYear() > MAX_YEAR) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (Piece piece : pieces) {
            if (piece.field == null) {
                out.append(piece.literal);
                continue;
            }
            int value;
            switch (piece.field) {
                case YEAR:
                    value = wallClock.getYear();
                    break;
                case MONTH:
                    value = wallClock.getMonthValue();
                    break;
                case DAY:
                    value = wallClock.getDayOfMonth();
                    break;
                case HOUR:
                    value = wallClock.getHour();
                    break;
                case MINUTE:
                    value = wallClock.getMinute();
                    break;
                default:
                    value = wallClock.getSecond();
                    break;
            }
            String digits = Integer.toString(value);
            for (int pad = digits.length(); pad < piece.field.width; pad++) {
                out.append('0');
            }
            out.append(digits);
        }
        return ConstantOperator.createVarchar(out.toString());
    }

    /** A parsing pattern names the year, the month and the day once each, and a time field at most once. */
    private static boolean hasEachDateFieldOnce(List<Piece> pieces) {
        int[] counts = new int[Field.values().length];
        for (Piece piece : pieces) {
            if (piece.field != null) {
                counts[piece.field.ordinal()]++;
            }
        }
        for (Field field : Field.values()) {
            int count = counts[field.ordinal()];
            boolean dateField = field == Field.YEAR || field == Field.MONTH || field == Field.DAY;
            if (dateField ? count != 1 : count > 1) {
                return false;
            }
        }
        return true;
    }

    /**
     * The year, month, day, hour, minute and second of a string that is exactly the rendering of the pattern and a
     * valid date and time in the years 1900..9999, or null.
     */
    private static int[] parseExact(List<Piece> pieces, String value) {
        int[] fields = {0, 0, 0, 0, 0, 0};
        int position = 0;
        for (Piece piece : pieces) {
            if (piece.field == null) {
                if (position >= value.length() || value.charAt(position) != piece.literal) {
                    return null;
                }
                position++;
                continue;
            }
            int end = position + piece.field.width;
            if (end > value.length()) {
                return null;
            }
            int number = 0;
            for (int i = position; i < end; i++) {
                char c = value.charAt(i);
                if (c < '0' || c > '9') {
                    return null;
                }
                number = number * 10 + (c - '0');
            }
            fields[piece.field.ordinal()] = number;
            position = end;
        }
        if (position != value.length()) {
            return null;
        }
        int year = fields[0];
        int month = fields[1];
        int day = fields[2];
        if (year < MIN_YEAR || year > MAX_YEAR || month < 1 || month > 12 || day < 1
                || day > YearMonth.of(year, month).lengthOfMonth()) {
            return null;
        }
        if (fields[3] > 23 || fields[4] > 59 || fields[5] > 59) {
            return null;
        }
        return fields;
    }
}
