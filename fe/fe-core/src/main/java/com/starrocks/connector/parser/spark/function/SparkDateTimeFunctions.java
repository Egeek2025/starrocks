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

import com.google.common.collect.ImmutableMap;
import com.starrocks.connector.parser.spark.function.JavaDateTimePatternTranslator.UnsupportedPatternException;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.TypeDef;
import com.starrocks.type.DateType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;
import com.starrocks.type.VarcharType;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cast;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constStr;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.list;
import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;
import static com.starrocks.connector.parser.spark.function.SparkExprs.sparkFn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.str;

/**
 * Date and time functions of the Spark adapter, see {@link Spark2SRFunctionCallTransformer}.
 *
 * <p>Spark writes datetime patterns the Java way ({@code yyyy-MM-dd HH:mm:ss}), StarRocks the MySQL way
 * ({@code %Y-%m-%d %H:%i:%s}). A constant pattern of letters that have an exactly equal MySQL letter keeps the
 * {@code %} translation: {@code date_format} then still matches the shape that
 * {@code SimplifiedDateColumnPredicateRule} uses for partition pruning. Every other pattern, including a pattern
 * that is not a constant, runs on the Spark backend functions {@code spark_date_format}, {@code spark_to_date},
 * {@code spark_to_timestamp} and {@code spark_unix_timestamp}, which implement the Spark 3.5
 * {@code timeParserPolicy=LEGACY} rules.
 */
final class SparkDateTimeFunctions {
    private static final String DEFAULT_PATTERN = "yyyy-MM-dd HH:mm:ss";

    // timestampadd units to the StarRocks function that adds them
    private static final Map<String, String> ADD_FUNCTIONS = ImmutableMap.<String, String>builder()
            .put("year", "years_add").put("quarter", "quarters_add").put("month", "months_add")
            .put("week", "weeks_add").put("day", "days_add").put("hour", "hours_add")
            .put("minute", "minutes_add").put("second", "seconds_add").put("millisecond", "milliseconds_add")
            .put("microsecond", "microseconds_add")
            .build();

    // timestampdiff units to the unit of date_diff
    private static final Map<String, String> DIFF_UNITS = ImmutableMap.<String, String>builder()
            .put("year", "year").put("quarter", "quarter").put("month", "month").put("week", "week")
            .put("day", "day").put("hour", "hour").put("minute", "minute").put("second", "second")
            .put("millisecond", "millisecond")
            .build();

    // Spark spellings of the units of date_trunc and trunc to the unit of StarRocks' date_trunc
    private static final Map<String, String> TRUNC_UNITS = ImmutableMap.<String, String>builder()
            .put("year", "year").put("yyyy", "year").put("yy", "year")
            .put("quarter", "quarter")
            .put("month", "month").put("mon", "month").put("mm", "month")
            .put("week", "week")
            .put("day", "day").put("dd", "day")
            .put("hour", "hour").put("minute", "minute").put("second", "second")
            .put("millisecond", "millisecond").put("microsecond", "microsecond")
            .build();

    // trunc(date, fmt) accepts the units of a date only
    private static final Set<String> TRUNC_DATE_UNITS = Set.of("year", "quarter", "month", "week");

    private static final Map<String, String> DAY_OF_WEEK = ImmutableMap.<String, String>builder()
            .put("su", "Su").put("sun", "Sun").put("sunday", "Sunday")
            .put("mo", "Mo").put("mon", "Mon").put("monday", "Monday")
            .put("tu", "Tu").put("tue", "Tue").put("tuesday", "Tuesday")
            .put("we", "We").put("wed", "Wed").put("wednesday", "Wednesday")
            .put("th", "Th").put("thu", "Thu").put("thursday", "Thursday")
            .put("fr", "Fr").put("fri", "Fri").put("friday", "Friday")
            .put("sa", "Sa").put("sat", "Sat").put("saturday", "Saturday")
            .build();

    private SparkDateTimeFunctions() {
    }

    static void registerAll() {
        registerFormatting();
        registerConversions();
        registerArithmetic();
        registerMonthsBetween();
        registerTruncation();
        registerTimeZones();
        registerEpoch();
        registerCurrentTime();
    }

    private static IntLiteral intLit(long value) {
        return new IntLiteral(value, IntegerType.INT);
    }

    /** The unit named by an argument: a string literal, or the bare keyword (day, hour, ...) as written in Spark. */
    private static String unitOf(Expr e) {
        String text = constStr(e);
        if (text == null && e instanceof SlotRef) {
            SlotRef slot = (SlotRef) e;
            if (slot.getTblNameWithoutAnalyzed() == null) {
                text = slot.getColumnName();
            }
        }
        return text == null ? null : text.toLowerCase(Locale.ROOT);
    }

    /**
     * The MySQL format of an exactly equivalent Java-style pattern, or null when the pattern cannot be translated
     * or contains a fraction of seconds. The caller then maps the call to the Spark backend function.
     */
    private static String exactMysqlFormat(String pattern) {
        try {
            return JavaDateTimePatternTranslator.toMysqlFormatIfPlain(pattern);
        } catch (UnsupportedPatternException e) {
            return null;
        }
    }

    /** The same for a pattern used for parsing; the pattern must also name the year, month and day fields. */
    private static String exactMysqlParseFormat(String pattern) {
        try {
            return JavaDateTimePatternTranslator.toMysqlParseFormatIfExact(pattern);
        } catch (UnsupportedPatternException e) {
            return null;
        }
    }

    /**
     * A DATETIME argument for {@code spark_date_format}. A known DATE or DATETIME is already accepted; anything else,
     * including a string column, is cast explicitly because Spark parses a string with the session time zone.
     */
    private static Expr asDatetime(Expr e) {
        Type type = e.getType();
        // the type is null on an unanalyzed expression, a column of the parse time tree included
        if (type != null && type.isValid() && type.isDateType()) {
            return e;
        }
        return new CastExpr(new TypeDef(DateType.DATETIME), e);
    }

    private static void registerFormatting() {
        // trap 4: Java patterns instead of MySQL formats. The % translation is kept for the exactly equivalent
        // patterns only, so that a partitioned column keeps the normal date_format shape; anything else, including
        // a non-constant pattern, is row dependent and runs on the Spark backend function.
        register("date_format", c -> {
            if (c.size() != 2) {
                return null;
            }
            String pattern = constStr(c.arg(1));
            String mysql = pattern == null ? null : exactMysqlFormat(pattern);
            if (mysql != null) {
                // kept because SimplifiedDateColumnPredicateRule prunes partitions from date_format(t, '%Y...')
                return fn("date_format", c.arg(0), str(mysql));
            }
            return fn("spark_date_format", asDatetime(c.arg(0)), c.arg(1));
        });
        register("from_unixtime", c -> {
            if (c.size() == 1) {
                return fn("from_unixtime", c.arg(0));
            }
            if (c.size() != 2) {
                return null;
            }
            String pattern = constStr(c.arg(1));
            if (DEFAULT_PATTERN.equals(pattern)) {
                return fn("from_unixtime", c.arg(0));
            }
            String mysql = pattern == null ? null : exactMysqlFormat(pattern);
            if (mysql != null) {
                return fn("date_format", cast(DateType.DATETIME, fn("from_unixtime", c.arg(0))), str(mysql));
            }
            return fn("spark_date_format", cast(DateType.DATETIME, fn("from_unixtime", c.arg(0))), c.arg(1));
        });
        for (String name : new String[] {"unix_timestamp", "to_unix_timestamp"}) {
            register(name, c -> {
                if (c.size() == 2) {
                    String pattern = constStr(c.arg(1));
                    String mysql = pattern == null ? null : exactMysqlParseFormat(pattern);
                    if (mysql != null) {
                        return fn("unix_timestamp", c.arg(0), str(mysql));
                    }
                    return fn("spark_unix_timestamp", c.arg(0), c.arg(1));
                }
                return fn("unix_timestamp", c.args());
            });
        }
    }

    private static void registerConversions() {
        register("to_date", c -> {
            if (c.size() == 1) {
                return cast(DateType.DATE, c.arg(0));
            }
            if (c.size() != 2) {
                return null;
            }
            String pattern = constStr(c.arg(1));
            String mysql = pattern == null ? null : exactMysqlParseFormat(pattern);
            if (mysql != null) {
                return cast(DateType.DATE, fn("str_to_date", c.arg(0), str(mysql)));
            }
            return fn("spark_to_date", c.arg(0), c.arg(1));
        });
        for (String name : new String[] {"to_timestamp", "try_to_timestamp"}) {
            register(name, c -> {
                if (c.size() == 1) {
                    return cast(DateType.DATETIME, c.arg(0));
                }
                if (c.size() != 2) {
                    return null;
                }
                String pattern = constStr(c.arg(1));
                String mysql = pattern == null ? null : exactMysqlParseFormat(pattern);
                if (mysql != null) {
                    return fn("str_to_date", c.arg(0), str(mysql));
                }
                return fn("spark_to_timestamp", c.arg(0), c.arg(1));
            });
        }
        for (String name : new String[] {"timestamp", "to_timestamp_ntz", "to_timestamp_ltz"}) {
            register(name, c -> c.size() == 1 ? cast(DateType.DATETIME, c.arg(0)) : null);
        }
        register("date", c -> c.size() == 1 ? cast(DateType.DATE, c.arg(0)) : null);
        register("make_date", c -> {
            if (c.size() != 3) {
                return null;
            }
            Expr text = fn("concat", cast(VarcharType.VARCHAR, c.arg(0)), str("-"),
                    cast(VarcharType.VARCHAR, c.arg(1)), str("-"), cast(VarcharType.VARCHAR, c.arg(2)));
            return cast(DateType.DATE, fn("str_to_date", text, str("%Y-%m-%d")));
        });
    }

    private static void registerArithmetic() {
        // trap 3: date_add/date_sub/add_months return a DATE in Spark and a DATETIME in StarRocks
        register("date_add", c -> c.size() == 2 ? cast(DateType.DATE, fn("days_add", c.arg(0), c.arg(1))) : null);
        register("date_sub", c -> c.size() == 2 ? cast(DateType.DATE, fn("days_sub", c.arg(0), c.arg(1))) : null);
        register("add_months", c -> c.size() == 2
                ? cast(DateType.DATE, fn("add_months", c.arg(0), c.arg(1))) : null);
        for (String name : new String[] {"dateadd", "timestampadd"}) {
            register(name, c -> {
                if (c.size() == 2 && c.name().equals("dateadd")) {
                    return cast(DateType.DATE, fn("days_add", c.arg(0), c.arg(1)));
                }
                if (c.size() != 3) {
                    return null;
                }
                String function = ADD_FUNCTIONS.get(unitOf(c.arg(0)));
                if (function == null) {
                    return c.unsupported("unsupported unit " + unitOf(c.arg(0)));
                }
                return fn(function, c.arg(2), c.arg(1));
            });
        }
        // datediff(end, start) in days; the three argument form datediff(unit, start, end) is timestampdiff
        for (String name : new String[] {"datediff", "date_diff", "timestampdiff"}) {
            register(name, c -> {
                if (c.size() == 2 && !c.name().equals("timestampdiff")) {
                    return fn("datediff", c.arg(0), c.arg(1));
                }
                if (c.size() != 3) {
                    return null;
                }
                String unit = DIFF_UNITS.get(unitOf(c.arg(0)));
                if (unit == null) {
                    return c.unsupported("unsupported unit " + unitOf(c.arg(0)));
                }
                return fn("date_diff", str(unit), c.arg(2), c.arg(1));
            });
        }
        // the day of week is case insensitive in Spark, StarRocks wants Sun/Sunday
        register("next_day", c -> {
            if (c.size() != 2) {
                return null;
            }
            String dow = constStr(c.arg(1));
            if (dow != null) {
                String normalized = DAY_OF_WEEK.get(dow.toLowerCase(Locale.ROOT));
                if (normalized == null) {
                    return cast(DateType.DATE, nul());
                }
                return fn("next_day", c.arg(0), str(normalized));
            }
            return fn("next_day", c.arg(0), fn("initcap", fn("lower", c.arg(1))));
        });
    }

    private static void registerMonthsBetween() {
        // Spark counts whole calendar months between the two dates and adds the remaining days as a fraction
        // of a 31 day month; a pair of last days of month (including February) is a whole number of months.
        // StarRocks has no equivalent, so the call runs the Spark backend function. The third argument is not
        // cast: Spark requires BOOLEAN and rejects a numeric value ("Parameter 3 requires the BOOLEAN type").
        // The call is marked as a Spark call so the analysis time rewrite can enforce that rule, because
        // StarRocks would otherwise implicitly cast an integer or a string to BOOLEAN.
        register("months_between", c -> {
            if (c.size() != 2 && c.size() != 3) {
                return null;
            }
            Expr first = cast(DateType.DATETIME, c.arg(0));
            Expr second = cast(DateType.DATETIME, c.arg(1));
            if (c.size() == 2) {
                return fn("spark_months_between", first, second);
            }
            return sparkFn("spark_months_between", list(first, second, c.arg(2)), c.pos());
        });
    }

    private static void registerTruncation() {
        // date_trunc(unit, ts): the unit has more spellings in Spark, and a DATE argument is a timestamp
        register("date_trunc", c -> {
            if (c.size() != 2) {
                return null;
            }
            String text = constStr(c.arg(0));
            if (text == null) {
                return c.unsupported("the unit of date_trunc must be a constant");
            }
            String unit = TRUNC_UNITS.get(text.toLowerCase(Locale.ROOT));
            if (unit == null) {
                return cast(DateType.DATETIME, nul());
            }
            return fn("date_trunc", str(unit), cast(DateType.DATETIME, c.arg(1)));
        });
        // trap 17: trunc(date, fmt) has the date first, accepts a few units only, and returns a DATE
        register("trunc", c -> {
            if (c.size() != 2) {
                return null;
            }
            String text = constStr(c.arg(1));
            if (text == null) {
                return c.unsupported("the unit of trunc must be a constant");
            }
            String unit = TRUNC_UNITS.get(text.toLowerCase(Locale.ROOT));
            if (unit == null || !TRUNC_DATE_UNITS.contains(unit)) {
                return cast(DateType.DATE, nul());
            }
            return cast(DateType.DATE, fn("date_trunc", str(unit), cast(DateType.DATETIME, c.arg(0))));
        });
    }

    private static void registerTimeZones() {
        register("from_utc_timestamp", c -> c.size() == 2 ? fn("convert_tz", c.arg(0), str("UTC"), c.arg(1)) : null);
        register("to_utc_timestamp", c -> c.size() == 2 ? fn("convert_tz", c.arg(0), c.arg(1), str("UTC")) : null);
        // convert_timezone([sourceTz,] targetTz, ts)
        register("convert_timezone", c -> {
            if (c.size() == 3) {
                return fn("convert_tz", c.arg(2), c.arg(0), c.arg(1));
            }
            if (c.size() == 2) {
                return fn("convert_tz", c.arg(1), fn("current_timezone"), c.arg(0));
            }
            return null;
        });
    }

    private static void registerEpoch() {
        register("date_from_unix_date", c -> c.size() == 1
                ? cast(DateType.DATE, fn("days_add", cast(DateType.DATE, str("1970-01-01")), c.arg(0))) : null);
        register("unix_date", c -> c.size() == 1
                ? fn("datediff", c.arg(0), cast(DateType.DATE, str("1970-01-01"))) : null);
        register("timestamp_seconds", c -> c.size() == 1
                ? cast(DateType.DATETIME, fn("from_unixtime", c.arg(0))) : null);
        register("unix_seconds", c -> c.size() == 1 ? fn("unix_timestamp", c.arg(0)) : null);
    }

    private static void registerCurrentTime() {
        // Spark reads the clock at microsecond precision, StarRocks defaults to seconds; the value is the same
        // wall clock time of the session time zone, see the time zone model in the alignment catalog (D3)
        register("now", c -> c.size() == 0 ? fn("now", intLit(6)) : null);
        register("current_timestamp", c -> c.size() == 0 ? fn("current_timestamp", intLit(6)) : null);
        register("localtimestamp", c -> c.size() == 0 ? fn("now", intLit(6)) : null);
    }
}
