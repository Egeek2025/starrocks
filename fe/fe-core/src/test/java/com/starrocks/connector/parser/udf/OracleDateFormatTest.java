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

package com.starrocks.connector.parser.udf;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class OracleDateFormatTest {
    @Test
    public void testTable() {
        Assertions.assertEquals("%Y-%m-%d", OracleDateFormat.toMysql("YYYY-MM-DD"));
        Assertions.assertEquals("%Y/%m/%d %H:%i:%s", OracleDateFormat.toMysql("YYYY/MM/DD HH24:MI:SS"));
        Assertions.assertEquals("%d-%b-%y", OracleDateFormat.toMysql("DD-MON-YY"));
        Assertions.assertEquals("%M %d, %Y", OracleDateFormat.toMysql("MONTH DD, YYYY"));
        Assertions.assertEquals("%W %a %j", OracleDateFormat.toMysql("DAY DY DDD"));
        Assertions.assertEquals("%h:%i %s %p", OracleDateFormat.toMysql("HH12:MI SS AM"));
        Assertions.assertEquals("%p", OracleDateFormat.toMysql("PM"));
        Assertions.assertEquals("%Y%m%d", OracleDateFormat.toMysql("YYYYMMDD"));
    }

    @Test
    public void testMaskLettersAreCaseInsensitive() {
        Assertions.assertEquals("%Y-%m-%d %H:%i:%s",
                OracleDateFormat.toMysql("yyyy-mm-dd hh24:mi:ss"));
        Assertions.assertEquals("%d-%b-%y", OracleDateFormat.toMysql("dd-mon-yy"));
    }

    @Test
    public void testQuotedLiteralsArePreserved() {
        // the quotes are Oracle quoting, not output: only the enclosed text is kept
        Assertions.assertEquals("Year: %Y", OracleDateFormat.toMysql("\"Year: \"YYYY"));
        // a literal % must be escaped so that MySQL does not read it as a specifier
        Assertions.assertEquals("100%%%Y", OracleDateFormat.toMysql("\"100%\"YYYY"));
        // text between the elements is copied unchanged
        Assertions.assertEquals("%Y. %m. %d", OracleDateFormat.toMysql("YYYY. MM. DD"));
    }

    @Test
    public void testUnsupportedElementsAreRejected() {
        assertRejected("FMYYYY", "fill mode");
        assertRejected("FXYYYY", "format exact");
        assertRejected("YYYY-MM-DD FF", "fractional seconds");
        assertRejected("YYYY-MM-DD FF3", "fractional seconds");
        assertRejected("YYYY-MM-DD TZH:TZM", "time zone");
        assertRejected("YYYY-MM-DD TZR", "time zone");
        assertRejected("YYYY-MM-DD OF", "time zone offset");
        assertRejected("SSSSS", "seconds of the day");
        assertRejected("RR-MM-DD", "RR");
        assertRejected("RRRR-MM-DD", "RR");
        assertRejected("YYY", "3-digit year");
        assertRejected("D", "day of week");
        assertRejected("J", "Julian");
        assertRejected("Q", "quarter");
        assertRejected("IW", "ISO week");
        assertRejected("AM ABC", "unknown Oracle format element 'ABC'");
        assertRejected("\"unterminated", "unterminated quoted literal");
    }

    private static void assertRejected(String mask, String expectedReason) {
        OracleDateFormat.UnsupportedMaskException exception = Assertions.assertThrows(
                OracleDateFormat.UnsupportedMaskException.class, () -> OracleDateFormat.toMysql(mask));
        Assertions.assertTrue(exception.getMessage().contains(expectedReason),
                "expected reason '" + expectedReason + "' in: " + exception.getMessage());
    }
}
