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
import com.starrocks.catalog.FunctionSet;
import com.starrocks.connector.parser.spark.SparkExprBuilder;
import com.starrocks.connector.parser.spark.SparkSemantics;
import com.starrocks.connector.parser.spark.function.JavaDateTimePatternTranslator.UnsupportedPatternException;
import com.starrocks.sql.ast.expression.CastExpr;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.InPredicate;
import com.starrocks.sql.ast.expression.IntLiteral;
import com.starrocks.sql.ast.expression.SlotRef;
import com.starrocks.sql.ast.expression.TypeDef;
import com.starrocks.sql.parser.NodePosition;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.type.DateType;
import com.starrocks.type.IntegerType;
import com.starrocks.type.Type;
import com.starrocks.type.VarcharType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.starrocks.connector.parser.spark.function.Spark2SRFunctionCallTransformer.register;
import static com.starrocks.connector.parser.spark.function.SparkExprs.cast;
import static com.starrocks.connector.parser.spark.function.SparkExprs.constStr;
import static com.starrocks.connector.parser.spark.function.SparkExprs.evalMode;
import static com.starrocks.connector.parser.spark.function.SparkExprs.fn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.iff;
import static com.starrocks.connector.parser.spark.function.SparkExprs.isNull;
import static com.starrocks.connector.parser.spark.function.SparkExprs.list;
import static com.starrocks.connector.parser.spark.function.SparkExprs.nul;
import static com.starrocks.connector.parser.spark.function.SparkExprs.or;
import static com.starrocks.connector.parser.spark.function.SparkExprs.sparkFn;
import static com.starrocks.connector.parser.spark.function.SparkExprs.str;

/**
 * Date and time functions of the Spark adapter, see {@link Spark2SRFunctionCallTransformer}.
 *
 * <p>Spark writes datetime patterns the Java way ({@code yyyy-MM-dd HH:mm:ss}), StarRocks the MySQL way
 * ({@code %Y-%m-%d %H:%i:%s}). Formatting keeps the {@code %} translation for a constant pattern of letters that
 * have an exactly equal MySQL letter: {@code date_format} then still matches the shape that
 * {@code SimplifiedDateColumnPredicateRule} uses for partition pruning. Every other formatting pattern, including
 * a pattern that is not a constant, runs on {@code spark_date_format}.
 *
 * <p>Parsing never uses the translation: {@code str_to_date} and {@code unix_timestamp(str, fmt)} tolerate a value
 * that does not supply every field of the pattern, and they accept year 0 and clamp a pre-1970 result to the
 * epoch, while Spark's LEGACY parser returns NULL for the first two and a negative epoch for the third. Every
 * {@code to_date}, {@code to_timestamp}, {@code try_to_timestamp}, {@code unix_timestamp} and
 * {@code to_unix_timestamp} call with a pattern therefore runs on {@code spark_to_date},
 * {@code spark_to_timestamp} or {@code spark_unix_timestamp}, which implement the Spark 3.5
 * {@code timeParserPolicy=LEGACY} rules, or, with the policy argument of {@link #patternPolicy} (batch 29), Spark's
 * default DateTimeFormatter rules.
 *
 * <p>The epoch conversions have no instant before 1970 in StarRocks: the one argument {@code unix_timestamp}
 * clamps it to 0 and {@code from_unixtime} returns NULL for a negative value, while Spark returns the negative
 * second count and the pre-1970 wall time. The one argument {@code unix_timestamp}/{@code to_unix_timestamp}
 * therefore runs on {@code spark_unix_timestamp} as well (its DATETIME, DATE and VARCHAR overloads), and every
 * {@code from_unixtime} call runs on {@code spark_from_unixtime}, which formats with the
 * {@code spark_date_format} rules.
 */
final class SparkDateTimeFunctions {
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

    /**
     * Batch 18 (S7): Spark's date_part with a second unit (SECOND, S, SEC, SECONDS, SECS; DatePart.parseExtractField)
     * is SecondWithFraction, a DECIMAL(8, 6) with the fraction of the second ({@code date_part('second', ts)} of
     * 23:59:59.5 is 59.500000, b18_extract_second_frac), as EXTRACT(SECOND FROM ts) is: both become the analysis
     * time marker {@link SparkFunctionRewriter#EXTRACT_SECOND_MARKER}. Every other unit keeps the native date_part,
     * which the analyzer turns into year(), month(), ... (their INT type is SparkResultTypes).
     */
    private static final Set<String> SECOND_UNITS = Set.of("second", "s", "sec", "seconds", "secs");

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
        registerDateParts();
    }

    // batch 18 (S7): date_part('second', x), see SECOND_UNITS
    private static void registerDateParts() {
        register("date_part", c -> {
            if (c.size() != 2) {
                return null;
            }
            String unit = constStr(c.arg(0));
            if (unit == null || !SECOND_UNITS.contains(unit.trim().toLowerCase(Locale.ROOT))) {
                return null;
            }
            return sparkFn(SparkFunctionRewriter.EXTRACT_SECOND_MARKER, list(c.arg(1)), c.pos());
        });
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

    /**
     * Batch 29 (audit-b29.md): the constant TINYINT time parser policy argument of the pattern functions, or null
     * under LEGACY, which keeps the SimpleDateFormat semantics of the backend functions. 1 is CORRECTED, 2 EXCEPTION,
     * plus 4 for Spark 4.2 (its error classes, and the JDK 21 meaning of the pattern letter F). The policy is the one
     * the session requested ({@code default}: EXCEPTION for 3.5, CORRECTED for 4.2), so EXCEPTION is not folded into
     * CORRECTED here: the backend raises Spark's INCONSISTENT_BEHAVIOR_CROSS_VERSION for it.
     */
    static IntLiteral patternPolicy(SparkSemantics semantics) {
        if (semantics == null) {
            return null;
        }
        int code;
        switch (semantics.requestedTimeParserPolicy()) {
            case CORRECTED:
                code = 1;
                break;
            case EXCEPTION:
                code = 2;
                break;
            default:
                return null;
        }
        return new IntLiteral(semantics.isV42() ? code + 4 : code, IntegerType.TINYINT);
    }

    /**
     * The arguments of spark_to_date, spark_to_timestamp and spark_unix_timestamp with a pattern: (value, pattern,
     * eval_mode) under LEGACY, (value, pattern, policy, eval_mode) otherwise. The eval_mode stays the last argument,
     * where SparkRaisingFunctions and the backend read it.
     */
    private static List<Expr> parsingArgs(Expr value, Expr pattern, SparkSemantics semantics, boolean tryForm) {
        IntLiteral policy = patternPolicy(semantics);
        IntLiteral mode = evalMode(semantics, tryForm);
        return policy == null ? list(value, pattern, mode) : list(value, pattern, policy, mode);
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
            if ("".equals(pattern)) {
                // batch 31 P31-57 (R3 P0-01): the empty pattern formats to the empty string in Spark (3.5.2, 4.2.0),
                // NULL for a NULL value; the StarRocks date_format returned NULL
                return iff(isNull(asDatetime(c.arg(0))), cast(VarcharType.VARCHAR, nul()), str(""));
            }
            String mysql = pattern == null ? null : exactMysqlFormat(pattern);
            if (mysql != null) {
                // kept because SimplifiedDateColumnPredicateRule prunes partitions from date_format(t, '%Y...')
                return fn("date_format", c.arg(0), str(mysql));
            }
            IntLiteral policy = patternPolicy(SparkSemantics.current());
            return policy == null ? fn("spark_date_format", asDatetime(c.arg(0)), c.arg(1))
                    : fn("spark_date_format", asDatetime(c.arg(0)), c.arg(1), policy);
        });
        // N-I1 of the second 2026-11-11 review: the native from_unixtime returns NULL for a negative epoch, and
        // the old % translation formatted the native result, so it was wrong for the same values. Every form runs
        // on the Spark backend function; the one argument form uses the default pattern yyyy-MM-dd HH:mm:ss.
        // batch 29: a format follows the session's time parser policy; the one argument form uses the default pattern,
        // which formats the same under every policy
        register("from_unixtime", c -> {
            // batch 31 P31-42: a STRING time is Spark's cast to BIGINT (strict with ANSI), added at analysis time
            // (SparkExpressionAnalysis#analyzeFunctionArguments), when the type is known
            if (c.size() == 1) {
                return fn(FunctionSet.SPARK_FROM_UNIXTIME, c.args());
            }
            if (c.size() != 2) {
                return null;
            }
            // batch 31 P31-50: a NULL time with a pattern column is guarded at analysis time
            // (SparkFunctionRewriter#guardPatternOfNullTime from SparkDialectHooks#beforeVisit)
            Expr time = c.arg(0);
            Expr pattern = c.arg(1);
            IntLiteral policy = patternPolicy(SparkSemantics.current());
            return policy == null ? fn(FunctionSet.SPARK_FROM_UNIXTIME, time, pattern)
                    : fn(FunctionSet.SPARK_FROM_UNIXTIME, time, pattern, policy);
        });
        // the one and two argument forms are Spark conversions with a pre-1970 instant; the zero argument form is
        // the current time, which the native function already returns
        for (String name : new String[] {"unix_timestamp", "to_unix_timestamp"}) {
            register(name, c -> {
                if (c.size() == 2) {
                    // contract section 2: the pattern form is (value, format, eval_mode)
                    return fn(FunctionSet.SPARK_UNIX_TIMESTAMP,
                            parsingArgs(c.arg(0), c.arg(1), SparkSemantics.current(), false));
                }
                if (c.size() == 1) {
                    // the type is unknown here: a string adds the eval_mode argument at analysis time, a DATE or
                    // DATETIME uses the mode free overload
                    return sparkFn(FunctionSet.SPARK_UNIX_TIMESTAMP, c.args(), c.pos());
                }
                return fn("unix_timestamp", c.args());
            });
        }
    }

    private static void registerConversions() {
        // contract section 11: the one argument form is the Spark default date parsing (the same parser as a cast),
        // the two argument form uses the pattern. Both take the eval_mode constant, so the backend never reads a
        // spark_* variable.
        register("to_date", c -> {
            if (c.size() == 1) {
                return fn("spark_string_to_date", c.arg(0), evalMode(SparkSemantics.current(), false));
            }
            if (c.size() != 2) {
                return null;
            }
            return fn("spark_to_date", parsingArgs(c.arg(0), c.arg(1), SparkSemantics.current(), false));
        });
        // try_to_date is a Spark 4.2 function
        register("try_to_date", c -> {
            if (!SparkSemantics.current().isV42()) {
                return null;
            }
            if (c.size() == 1) {
                return fn("spark_string_to_date", c.arg(0), evalMode(SparkSemantics.current(), true));
            }
            if (c.size() != 2) {
                return null;
            }
            return fn("spark_to_date", parsingArgs(c.arg(0), c.arg(1), SparkSemantics.current(), true));
        });
        for (String name : new String[] {"to_timestamp", "try_to_timestamp"}) {
            register(name, c -> {
                boolean tryForm = name.startsWith("try_");
                if (c.size() == 1) {
                    // batch 31 P31-36: a number is seconds since the epoch (try_to_timestamp(1)); the type is known at
                    // analysis only (SparkFunctionRewriter#rewriteSecondsMarker)
                    return sparkFn(SparkFunctionRewriter.SECONDS_TO_TIMESTAMP_MARKER,
                            list(c.arg(0), evalMode(SparkSemantics.current(), tryForm)), c.pos());
                }
                if (c.size() != 2) {
                    return null;
                }
                return fn("spark_to_timestamp", parsingArgs(c.arg(0), c.arg(1), SparkSemantics.current(), tryForm));
            });
        }
        for (String name : new String[] {"timestamp", "to_timestamp_ntz", "to_timestamp_ltz"}) {
            register(name, c -> {
                if (c.size() == 1) {
                    return cast(DateType.DATETIME, c.arg(0));
                }
                // batch 31 P31-66 (R3 P2-09, P2-10): the pattern form parses as to_timestamp does (3.5.2 and 4.2.0:
                // to_timestamp_ltz('2016-12-31', 'yyyy-MM-dd') is 2016-12-31 00:00:00, a value that does not parse is
                // NULL without ANSI and CANNOT_PARSE_TIMESTAMP with); the result has no time zone, as every
                // TIMESTAMP of the dialect
                if (c.size() == 2 && !name.equals("timestamp")) {
                    return fn("spark_to_timestamp", parsingArgs(c.arg(0), c.arg(1), SparkSemantics.current(), false));
                }
                return null;
            });
        }
        register("date", c -> c.size() == 1 ? cast(DateType.DATE, c.arg(0)) : null);
        register("make_date", c -> {
            if (c.size() != 3) {
                return null;
            }
            // contract section 1: spark_make_date(INT, INT, INT, eval_mode); LEGACY returns NULL for an invalid
            // date, ANSI raises
            return fn(FunctionSet.SPARK_MAKE_DATE,
                    cast(IntegerType.INT, c.arg(0)), cast(IntegerType.INT, c.arg(1)),
                    cast(IntegerType.INT, c.arg(2)), evalMode(SparkSemantics.current(), false));
        });
    }

    /**
     * Spark's date_add(date, days) as a StarRocks expression; also what {@code date + n} becomes once the analysis
     * knows an operand is a DATE (SparkFunctionRewriter#rewriteArithmetic).
     */
    static Expr dateAdd(Expr date, Expr days) {
        return cast(DateType.DATE, fn("days_add", date, days));
    }

    /** Spark's date_sub(date, days), see {@link #dateAdd}. */
    static Expr dateSub(Expr date, Expr days) {
        return cast(DateType.DATE, fn("days_sub", date, days));
    }

    /**
     * The parse time form of {@link #dateAdd}: the returned CAST is stamped by {@code SparkAstBuilder#visit}, the
     * inner days_add is not, so it takes the statement snapshot here. The analyzer needs it to apply Spark's
     * DateTimeOperationsTypeCoercion to a string date.
     */
    private static Expr parseDateAdd(Expr date, Expr days) {
        CastExpr call = (CastExpr) dateAdd(date, days);
        SparkExprs.sparkSnapshot(call.getChild(0));
        return call;
    }

    /** The parse time form of {@link #dateSub}, see {@link #parseDateAdd}. */
    private static Expr parseDateSub(Expr date, Expr days) {
        CastExpr call = (CastExpr) dateSub(date, days);
        SparkExprs.sparkSnapshot(call.getChild(0));
        return call;
    }

    private static void registerArithmetic() {
        // trap 3: date_add/date_sub/add_months return a DATE in Spark and a DATETIME in StarRocks
        register("date_add", c -> c.size() == 2 ? parseDateAdd(c.arg(0), c.arg(1)) : null);
        register("date_sub", c -> c.size() == 2 ? parseDateSub(c.arg(0), c.arg(1)) : null);
        register("add_months", c -> c.size() == 2
                ? cast(DateType.DATE, fn("add_months", c.arg(0), c.arg(1))) : null);
        for (String name : new String[] {"dateadd", "timestampadd"}) {
            register(name, c -> {
                if (c.size() == 2 && c.name().equals("dateadd")) {
                    return parseDateAdd(c.arg(0), c.arg(1));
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
        // batch 31 P31-46 (R2 P2-04): timediff(unit, start, end) of Spark 4.2 is timestampdiff; the unit is a bare
        // word (read here as a column name), a quoted unit is Spark's parse error. Spark 3.5 has no timediff.
        register("timediff", c -> {
            if (!SparkSemantics.current().isV42() || c.size() != 3) {
                return null;
            }
            if (constStr(c.arg(0)) != null) {
                throw new ParsingException(SparkExprBuilder.invalidDatetimeUnit("timediff",
                        "'" + constStr(c.arg(0)) + "'"), c.pos());
            }
            String unit = unitOf(c.arg(0));
            Expr difference = unit == null ? null : SparkExprs.timestampDiff(unit, c.arg(1), c.arg(2));
            return difference != null ? difference : c.unsupported("timediff with the unit " + unit);
        });
        // the day of week is case insensitive in Spark, StarRocks wants Sun/Sunday
        register("next_day", c -> {
            if (c.size() != 2) {
                return null;
            }
            String dow = constStr(c.arg(1));
            boolean ansi = SparkSemantics.current().ansi();
            if (dow != null) {
                String normalized = DAY_OF_WEEK.get(dow.toLowerCase(Locale.ROOT));
                if (normalized == null) {
                    // batch 31 P31-55: with ANSI an unknown day raises for a row whose start is not NULL
                    return ansi ? illegalDayOfWeek(c.arg(0), c.copy(1), null, c.pos()) : cast(DateType.DATE, nul());
                }
                // batch 31 P31-42: a STRING start is Spark's cast to DATE (strict with ANSI), added at analysis
                // time (SparkExpressionAnalysis#analyzeFunctionArguments)
                return fn("next_day", c.arg(0), str(normalized));
            }
            // a Spark call, so the analysis casts a STRING start (P31-42) also inside the ANSI check below
            Expr call = sparkFn("next_day", list(c.arg(0), fn("initcap", fn("lower", c.arg(1)))), c.pos());
            // batch 31 P31-55: the StarRocks next_day raises for a day it does not know, where Spark is NULL without
            // ANSI. The backend evaluates every branch of a CASE on every row, so the unknown day is replaced by Mon
            // in the call and its result is NULL: CASE WHEN known THEN next_day(start, if(day IS NULL OR known, day,
            // 'Mon')) END (measured on the cluster). With ANSI the call itself follows the raise: a CASE with a NULL
            // branch would be folded with the raise to NULL for a constant day, a view column 'aa' included (fix7c,
            // R2 s42a stringCastAndExpressions:24), and the rows that do not raise have a known or a NULL day
            Expr day = iff(or(isNull(c.copy(1)), knownDay(c.copy(1))), call.getChild(1), str("Mon"));
            call.setChild(1, day);
            Expr known = SparkExprs.caseWhen(knownDay(c.copy(1)), call, cast(DateType.DATE, nul()));
            return ansi ? illegalDayOfWeek(c.copy(0), c.copy(1), call.clone(), c.pos()) : known;
        });
    }

    /**
     * Batch 31 P31-55 (R3 P1-06, P1-07): with ANSI, next_day of a day of the week that Spark does not know raises
     * ILLEGAL_DAY_OF_WEEK in 4.2.0 and _LEGACY_ERROR_TEMP_2000 in 3.5.2 ({@code next_day('2015-07-23', 'xx')},
     * also {@code 'MO '}); a NULL start or day is NULL (measured). Without ANSI it is NULL, as before. The raise is
     * {@code raise_error} on a message that is NULL for a known day: {@code CASE WHEN raise_error(...) IS NULL THEN
     * next_day(...) END}. {@code call} is null for a constant unknown day: the value is then next_day of the start and
     * a known day, NULL on every row that does not raise (a NULL start). A NULL value would let the optimizer fold
     * the CASE, with its raise, to NULL (b31fix7 sql-record: the constant form returned NULL with ANSI).
     */
    private static Expr illegalDayOfWeek(Expr start, Expr day, Expr call, NodePosition pos) {
        boolean v42 = SparkSemantics.current().isV42();
        Expr fine = or(or(isNull(start), isNull(day.clone())), knownDay(day));
        Expr message = fn("concat", str(v42 ? "[ILLEGAL_DAY_OF_WEEK] Illegal input for day of week: "
                : "[_LEGACY_ERROR_TEMP_2000] Illegal input for day of week: "), day.clone(),
                str(v42 ? ". SQLSTATE: 22009" : ". If necessary set \"spark.sql.ansi.enabled\" to false to bypass "
                        + "this error."));
        Expr argument = iff(fine, cast(VarcharType.VARCHAR, nul()), message);
        Expr value = call == null ? sparkFn("next_day", list(start.clone(), str("Mon")), pos) : call;
        return SparkExprs.caseWhen(isNull(fn("raise_error", argument)), value, cast(DateType.DATE, nul()));
    }

    /** {@code lower(day) IN (...)}: the days of the week that Spark's next_day knows, in any case. */
    private static Expr knownDay(Expr day) {
        List<Expr> names = new ArrayList<>();
        for (String name : DAY_OF_WEEK.keySet()) {
            names.add(str(name));
        }
        return new InPredicate(fn("lower", day), names, false);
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
            // batch 31 P31-42: a STRING date is Spark's cast to DATE (strict with ANSI)
            return cast(DateType.DATE, fn("date_trunc", str(unit),
                    cast(DateType.DATETIME, SparkFunctionRewriter.implicitCast(c.arg(0), "date"))));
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

    /**
     * The {@code DATE'1970-01-01'} both epoch functions use: the cast and its literal are built here and are not
     * visited by the parser, so each takes the statement snapshot where it is built.
     */
    private static Expr epochDate() {
        return SparkExprs.sparkSnapshot(cast(DateType.DATE,
                SparkExprs.sparkSnapshot(str("1970-01-01"))));
    }

    private static void registerEpoch() {
        register("date_from_unix_date", c -> c.size() == 1
                ? parseDateAdd(epochDate(), c.arg(0)) : null);
        register("unix_date", c -> c.size() == 1 ? fn("datediff", c.arg(0), epochDate()) : null);
        // batch 31 P31-36: the fraction and the seconds before 1970 (SparkFunctionRewriter#rewriteSecondsMarker)
        register("timestamp_seconds", c -> c.size() == 1
                ? sparkFn(SparkFunctionRewriter.SECONDS_TO_TIMESTAMP_MARKER, list(c.arg(0)), c.pos()) : null);
        register("unix_seconds", c -> c.size() == 1 ? fn("unix_timestamp", c.arg(0)) : null);
    }

    private static void registerCurrentTime() {
        // Spark reads the clock at microsecond precision, StarRocks defaults to seconds; the value is the same
        // wall clock time of the session time zone, see the time zone model in the alignment catalog (D3). Spark takes
        // no argument: now(1) is WRONG_NUM_ARGS in Spark (batch 14), the native now(1) would run otherwise
        register("now", c -> c.size() == 0 ? fn("now", intLit(6)) : SparkP1Functions.wrongNumArgs(c, 0));
        register("current_timestamp", c -> c.size() == 0 ? fn("current_timestamp", intLit(6))
                : SparkP1Functions.wrongNumArgs(c, 0));
        register("localtimestamp", c -> c.size() == 0 ? fn("now", intLit(6)) : SparkP1Functions.wrongNumArgs(c, 0));
    }
}
