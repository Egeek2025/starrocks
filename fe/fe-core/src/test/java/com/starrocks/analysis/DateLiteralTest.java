// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License.  You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.

package com.starrocks.analysis;

import com.starrocks.common.AnalysisException;
import com.starrocks.common.util.DateUtils;
import com.starrocks.sql.ast.expression.DateLiteral;
import com.starrocks.sql.ast.expression.Expr;
import com.starrocks.sql.ast.expression.ExprCastFunction;
import com.starrocks.sql.parser.ParsingException;
import com.starrocks.type.DateType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class DateLiteralTest {

    @Test
    public void TwoDigitYear() {
        boolean hasException = false;
        try {
            DateLiteral literal = createDateLiteral("1997-10-07", DateType.DATE);
            Assertions.assertEquals(1997, literal.getYear());

            DateLiteral literal2 = createDateLiteral("97-10-07", DateType.DATE);
            Assertions.assertEquals(1997, literal2.getYear());

            DateLiteral literal3 = createDateLiteral("0097-10-07", DateType.DATE);
            Assertions.assertEquals(97, literal3.getYear());

            DateLiteral literal4 = createDateLiteral("99-10-07", DateType.DATE);
            Assertions.assertEquals(1999, literal4.getYear());

            DateLiteral literal5 = createDateLiteral("70-10-07", DateType.DATE);
            Assertions.assertEquals(1970, literal5.getYear());

            DateLiteral literal6 = createDateLiteral("69-10-07", DateType.DATE);
            Assertions.assertEquals(2069, literal6.getYear());

            DateLiteral literal7 = createDateLiteral("00-10-07", DateType.DATE);
            Assertions.assertEquals(2000, literal7.getYear());

        } catch (ParsingException e) {
            e.printStackTrace();
            hasException = true;
        }
        Assertions.assertFalse(hasException);
    }

    @Test
    public void uncheckedCastTo() {
        boolean hasException = false;
        try {
            DateLiteral literal = createDateLiteral("1997-10-07", DateType.DATE);
            Expr castToExpr = ExprCastFunction.uncheckedCastTo(literal, DateType.DATETIME);
            Assertions.assertTrue(castToExpr instanceof DateLiteral);
            Assertions.assertEquals(castToExpr.getType(), DateType.DATETIME);

            DateLiteral literal2 = createDateLiteral("1997-10-07 12:23:23", DateType.DATETIME);
            Expr castToExpr2 = ExprCastFunction.uncheckedCastTo(literal2, DateType.DATETIME);
            Assertions.assertTrue(castToExpr2 instanceof DateLiteral);
        } catch (AnalysisException e) {
            e.printStackTrace();
            hasException = true;
        }
        Assertions.assertFalse(hasException);
    }

    /**
     * Two DATETIME literals a microsecond apart are different (batch 18, audit-b18.md 11.1): the comparison through the
     * DOUBLE yyyyMMddHHmmss.ffffff could not tell them apart, so a query that selected both got one value twice.
     */
    @Test
    public void testCompareKeepsMicroseconds() {
        DateLiteral second = createDateLiteral("1970-01-01 08:00:00", DateType.DATETIME);
        DateLiteral micro = createDateLiteral("1970-01-01 08:00:00.000001", DateType.DATETIME);
        DateLiteral late = createDateLiteral("2026-12-31 23:59:59.999999", DateType.DATETIME);
        DateLiteral lateLess = createDateLiteral("2026-12-31 23:59:59.999998", DateType.DATETIME);
        Assertions.assertTrue(second.compareLiteral(micro) < 0);
        Assertions.assertTrue(micro.compareLiteral(second) > 0);
        Assertions.assertTrue(lateLess.compareLiteral(late) < 0);
        Assertions.assertNotEquals(second, micro);
        Assertions.assertEquals(0, micro.compareLiteral(createDateLiteral("1970-01-01 08:00:00.000001",
                DateType.DATETIME)));
        // a DATE and the DATETIME of its midnight stay equal, as before
        Assertions.assertEquals(0, createDateLiteral("2026-01-02", DateType.DATE)
                .compareLiteral(createDateLiteral("2026-01-02 00:00:00", DateType.DATETIME)));
    }

    private DateLiteral createDateLiteral(String value, DateType type) throws ParsingException {
        try {
            return new DateLiteral(DateUtils.parseStrictDateTime(value), type);
        } catch (RuntimeException e) {
            throw new ParsingException("Invalid date literal: " + value, e);
        }
    }
}
