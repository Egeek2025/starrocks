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

import com.starrocks.sql.analyzer.AstToStringBuilder;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pins the rewritten text of the Spark date format and number format functions. A constant formatting pattern of
 * exactly equivalent letters keeps the MySQL % format (for partition pruning); every other formatting pattern and
 * every parsing pattern is rewritten to a spark_* backend function.
 */
public class SparkDateTimeFormatAlignmentTest extends SparkTestBase {
    @BeforeAll
    public static void beforeClass() throws Exception {
        SparkTestBase.beforeClass();
        // batch 29: the expected texts pin the LEGACY (SimpleDateFormat) functions; the default policy of Spark
        // (EXCEPTION for 3.5, CORRECTED for 4.2) adds a policy argument, see SparkB29DatetimePatternsTest
        connectContext.getSessionVariable().setSparkTimeParserPolicy("LEGACY");
    }

    /** The first output expression after the parse time rewrite, as SQL text. */
    private static String rewritten(String sql) {
        StatementBase statement = parseOne(sql);
        SelectRelation relation = (SelectRelation) ((QueryStatement) statement).getQueryRelation();
        return AstToStringBuilder.toString(relation.getSelectList().getItems().get(0).getExpr());
    }

    @Test
    public void testDateFormatFractionUsesSparkFunction() {
        // S is the number of milliseconds padded to the requested digits in Spark LEGACY, so the %f translation
        // (microseconds cut to a length) is not equivalent; the whole pattern moves to the backend function
        Assertions.assertEquals(
                "spark_date_format(CAST(th AS DATETIME), 'yyyy-MM-dd HH:mm:ss.SSSSSS')",
                rewritten("select date_format(th, 'yyyy-MM-dd HH:mm:ss.SSSSSS') from tall"));
    }

    @Test
    public void testDateFormatColumnPatternUsesSparkFunction() {
        // a non-constant pattern is row dependent, which the old adapter rejected
        Assertions.assertEquals(
                "spark_date_format(CAST(th AS DATETIME), ta)",
                rewritten("select date_format(th, ta) from tall"));
        // a string column is cast to DATETIME, because Spark parses it with the session time zone; a fraction
        // keeps this call on the backend function rather than on the exact MySQL translation
        Assertions.assertEquals(
                "spark_date_format(CAST(ta AS DATETIME), 'yyyy-MM-dd HH:mm:ss.SSS')",
                rewritten("select date_format(ta, 'yyyy-MM-dd HH:mm:ss.SSS') from tall"));
    }

    @Test
    public void testDateFormatPurePatternKeepsMysqlFormat() {
        // only the exactly equivalent letters keep the MySQL format: the partition pruning rule matches this shape
        Assertions.assertEquals(
                "date_format(th, '%Y-%m-%d %H:%i:%s')",
                rewritten("select date_format(th, 'yyyy-MM-dd HH:mm:ss') from tall"));
        Assertions.assertEquals(
                "date_format(th, '%Y%m%d')",
                rewritten("select date_format(th, 'yyyyMMdd') from tall"));
    }

    @Test
    public void testDateFormatNonStandardYearRunUsesSparkFunction() {
        // MySQL %Y always renders four digits, while Spark renders a year run of any other length with exactly
        // that many digits: 'yyyyy' of 2024 is 02024, 'yyy' of 999 is 999 and 'yyyyyy' of 999 is 000999, so only
        // 'yy' and 'yyyy' can keep the MySQL format
        Assertions.assertEquals(
                "spark_date_format(CAST(th AS DATETIME), 'yyyyy')",
                rewritten("select date_format(th, 'yyyyy') from tall"));
        Assertions.assertEquals(
                "spark_date_format(CAST(th AS DATETIME), 'yyyyyy')",
                rewritten("select date_format(th, 'yyyyyy') from tall"));
        Assertions.assertEquals(
                "spark_date_format(CAST(th AS DATETIME), 'yyy')",
                rewritten("select date_format(th, 'yyy') from tall"));
        // a single y is not %Y either: %Y would left-pad year 999 to 0999 while Spark prints 999
        Assertions.assertEquals(
                "spark_date_format(CAST(th AS DATETIME), 'y')",
                rewritten("select date_format(th, 'y') from tall"));
        // controls: the two exactly equivalent year runs still keep the MySQL format for partition pruning
        Assertions.assertEquals(
                "date_format(th, '%Y')",
                rewritten("select date_format(th, 'yyyy') from tall"));
        Assertions.assertEquals(
                "date_format(th, '%y')",
                rewritten("select date_format(th, 'yy') from tall"));
    }

    @Test
    public void testParsingAlwaysUsesTheSparkBackend() {
        // Under timeParserPolicy=LEGACY Spark parses an explicit pattern with SimpleDateFormat, which needs the
        // value to supply every field of the pattern and rejects year 0, so these five expressions are NULL in
        // Spark. MySQL's str_to_date tolerates the shorter value, accepts year 0 and clamps a pre-1970 instant to
        // 0, so no pattern is safe for the % translation. The results are pinned by
        // be/test/exprs/spark_date_functions_test.cpp.
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss', 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss') from tall"));
        Assertions.assertEquals(
                "spark_unix_timestamp(ta, 'yyyy-MM-dd HH:mm:ss', 0)",
                rewritten("select unix_timestamp(ta, 'yyyy-MM-dd HH:mm:ss') from tall"));
        Assertions.assertEquals(
                "spark_to_date(ta, 'yyyy-MM-dd HH', 0)",
                rewritten("select to_date(ta, 'yyyy-MM-dd HH') from tall"));
        Assertions.assertEquals(
                "spark_to_date(ta, 'yyyy-MM-dd', 0)",
                rewritten("select to_date(ta, 'yyyy-MM-dd') from tall"));
        // try_to_timestamp returns NULL for unparseable input under every ANSI setting, so it carries the TRY
        // eval_mode (2): measured on Spark 3.5.2 and 4.2.0 with ANSI on, try_to_timestamp('x') is NULL
        // (research/evidence-p2/out-t3b-35-true.txt and out-t3b-42-true.txt line 9, both files have a one line
        // header), while the non try form raises CANNOT_PARSE_TIMESTAMP
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyyy-MM-dd', 2)",
                rewritten("select try_to_timestamp(ta, 'yyyy-MM-dd') from tall"));
        Assertions.assertEquals(
                "spark_unix_timestamp(ta, 'yyyy-MM-dd', 0)",
                rewritten("select to_unix_timestamp(ta, 'yyyy-MM-dd') from tall"));
    }

    @Test
    public void testToTimestampNonStandardYearRunUsesSparkFunction() {
        // the same holds for parsing, whatever the year run length is
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyyyy-MM-dd', 0)",
                rewritten("select to_timestamp(ta, 'yyyyy-MM-dd') from tall"));
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyyyyy-MM-dd', 0)",
                rewritten("select to_timestamp(ta, 'yyyyyy-MM-dd') from tall"));
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyy-MM-dd', 0)",
                rewritten("select to_timestamp(ta, 'yyy-MM-dd') from tall"));
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyyy-MM-dd', 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd') from tall"));
    }

    @Test
    public void testToDateTwoArgumentUsesSparkFunction() {
        // mm is the minute in Spark, and the missing month defaults to January; MySQL str_to_date returns NULL,
        // so this pattern needs the backend parser
        Assertions.assertEquals(
                "spark_to_date(ta, 'yyyy-mm-dd', 0)",
                rewritten("select to_date(ta, 'yyyy-mm-dd') from tall"));
        // even a complete date pattern needs the Spark parser, because str_to_date tolerates a value that does
        // not supply every field and accepts year 0, where Spark returns NULL
        Assertions.assertEquals(
                "spark_to_date(ta, 'yyyy-MM-dd', 0)",
                rewritten("select to_date(ta, 'yyyy-MM-dd') from tall"));
        // a non-constant pattern is accepted
        Assertions.assertEquals(
                "spark_to_date(ta, ta, 0)",
                rewritten("select to_date(ta, ta) from tall"));
    }

    @Test
    public void testToDateParsingLettersThatAcceptDifferentInputGoToTheBackend() {
        // a two-digit year has different pivots: SimpleDateFormat maps 46-99 to 19xx, MySQL %y maps 00-69 to 20xx
        Assertions.assertEquals(
                "spark_to_date(ta, 'yy-MM-dd', 0)",
                rewritten("select to_date(ta, 'yy-MM-dd') from tall"));
        // SimpleDateFormat accepts a short or a long month and day name with either letter count, MySQL only
        // one form per letter
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'MMMM d, yyyy', 0)",
                rewritten("select to_timestamp(ta, 'MMMM d, yyyy') from tall"));
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'MMM d, yyyy', 0)",
                rewritten("select to_timestamp(ta, 'MMM d, yyyy') from tall"));
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'E, yyyy-MM-dd', 0)",
                rewritten("select to_timestamp(ta, 'E, yyyy-MM-dd') from tall"));
    }

    @Test
    public void testToTimestampTwoArgumentUsesSparkFunction() {
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss.SSSSSS', 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss.SSSSSS') from tall"));
        Assertions.assertEquals(
                "spark_to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss', 0)",
                rewritten("select to_timestamp(ta, 'yyyy-MM-dd HH:mm:ss') from tall"));
        // the try form keeps the TRY eval_mode with a non constant pattern as well (same measurement:
        // out-t3b-35-true.txt and out-t3b-42-true.txt line 9)
        Assertions.assertEquals(
                "spark_to_timestamp(ta, ta, 2)",
                rewritten("select try_to_timestamp(ta, ta) from tall"));
    }

    @Test
    public void testUnixTimestampPatternUsesSparkFunction() {
        Assertions.assertEquals(
                "spark_unix_timestamp(ta, ta, 0)",
                rewritten("select unix_timestamp(ta, ta) from tall"));
        Assertions.assertEquals(
                "spark_unix_timestamp(ta, 'yyyy-MM-dd', 0)",
                rewritten("select to_unix_timestamp(ta, 'yyyy-MM-dd') from tall"));
    }

    @Test
    public void testToCharUsesSparkFunctionWithDecimalCast() {
        // Spark's input type is DecimalType, so a double literal is explicitly cast to DECIMAL(38, 18)
        Assertions.assertEquals(
                "spark_to_char(CAST(1.5 AS DECIMAL128(38,18)), '9,999.99')",
                rewritten("select to_char(1.5E0, '9,999.99') from tall"));
        // a DECIMAL literal and a DECIMAL argument keep their own precision and scale; the function signature
        // widens them, so no explicit cast is written
        Assertions.assertEquals(
                "spark_to_char(1234.5, '9,999.99')",
                rewritten("select to_char(1234.5, '9,999.99') from tall"));
        Assertions.assertEquals(
                "spark_to_char(tj, '9,999.99')",
                rewritten("select to_char(tj, '9,999.99') from tall"));
        // Spark requires the format to be foldable (DATATYPE_MISMATCH.NON_FOLDABLE_INPUT): a pattern column is
        // rejected instead of formatted per row
        analyzeFail("select to_char(1234.5, ta) from tall", "requires a constant format string");
        // a foldable pattern that is not a literal is accepted, as Spark folds it before checking the format
        Assertions.assertEquals(
                "spark_to_char(1234.5, concat('9', '9'))",
                rewritten("select to_char(1234.5, concat('9', '9')) from tall"));
    }

    @Test
    public void testToVarcharIsAnAliasOfToChar() {
        Assertions.assertEquals(
                "spark_to_char(CAST(12 AS DECIMAL128(38,18)), '000')",
                rewritten("select to_varchar(12, '000') from tall"));
    }

    @Test
    public void testOneArgUnixTimestampUsesSparkFunction() throws Exception {
        // N-I1 of the second 2026-11-11 review, measured with time_zone Asia/Shanghai: Spark 3.5.2 returns
        // -302472000, -315648000, -28860 and -28860 for the four conversions below and '1969-12-31 23:59:00' for
        // from_unixtime(-28860); the native one argument unix_timestamp clamps to 0 and from_unixtime is NULL.
        Assertions.assertEquals(
                "spark_unix_timestamp(CAST('1960-06-01 12:00:00' AS DATETIME))",
                rewritten("select unix_timestamp(cast('1960-06-01 12:00:00' as timestamp)) from tall"));
        Assertions.assertEquals(
                "spark_unix_timestamp(CAST('1960-01-01' AS DATE))",
                rewritten("select unix_timestamp(cast('1960-01-01' as date)) from tall"));
        Assertions.assertEquals(
                "spark_unix_timestamp('1969-12-31 23:59:00')",
                rewritten("select unix_timestamp('1969-12-31 23:59:00') from tall"));
        Assertions.assertEquals(
                "spark_unix_timestamp(th)",
                rewritten("select to_unix_timestamp(th) from tall"));
        Assertions.assertEquals("spark_from_unixtime(-28860)", rewritten("select from_unixtime(-28860) from tall"));
        // the DATETIME, DATE and VARCHAR overloads all resolve
        assertPlanContains("select unix_timestamp(th), unix_timestamp(ti), unix_timestamp(ta) from tall",
                "spark_unix_timestamp(");
        assertPlanContains("select from_unixtime(td) from tall", "spark_from_unixtime(");
        // the zero argument form is the current time and stays native
        Assertions.assertEquals("unix_timestamp()", rewritten("select unix_timestamp() from tall"));
    }

    @Test
    public void testFromUnixtimeWithPatternUsesSparkFunction() {
        // the old % translation formatted the native from_unixtime, which is NULL for a negative epoch, so every
        // pattern goes to the backend function (Spark: from_unixtime(-28860, 'yyyy-MM-dd') is '1969-12-31')
        Assertions.assertEquals("spark_from_unixtime(td, 'yyyy-MM-dd')",
                rewritten("select from_unixtime(td, 'yyyy-MM-dd') from tall"));
        Assertions.assertEquals("spark_from_unixtime(td, 'yyyy-MM-dd HH:mm:ss')",
                rewritten("select from_unixtime(td, 'yyyy-MM-dd HH:mm:ss') from tall"));
        Assertions.assertEquals("spark_from_unixtime(td, ta)", rewritten("select from_unixtime(td, ta) from tall"));
    }
}
