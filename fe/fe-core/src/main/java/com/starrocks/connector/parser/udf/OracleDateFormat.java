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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Translates an Oracle date format mask (the mask of {@code TO_CHAR}/{@code TO_DATE}) to the MySQL date format
 * mask used by StarRocks {@code date_format}/{@code str_to_date}.
 *
 * <p>The same mask elements are used in both directions. Formatting ({@code TO_CHAR -> date_format}) emits the
 * value described by the element; parsing ({@code TO_DATE -> str_to_date}) reads the value described by the
 * element. Elements whose meaning differs between the two directions are still translated to the matching MySQL
 * element, because MySQL uses the same specifier for both directions:
 * <ul>
 *   <li>{@code HH} and {@code HH12} are the 12-hour clock, usually together with {@code AM}/{@code PM}
 *   ({@code %h} + {@code %p}); {@code HH24} is the 24-hour clock ({@code %H});</li>
 *   <li>{@code DY}/{@code DAY} are weekday names; MySQL {@code %a}/{@code %W} can format them, while the
 *   reverse direction (parsing a weekday name) is not meaningful;</li>
 *   <li>{@code MONTH} is the full month name ({@code %M}), {@code MON} the abbreviated one ({@code %b}).</li>
 * </ul>
 *
 * <p>Oracle elements without a faithful MySQL equivalent are rejected instead of being silently mistranslated:
 * fill mode ({@code FM}) and format exact ({@code FX}) modifiers, fractional seconds ({@code FF}), all time zone
 * masks, {@code RR}/{@code RRRR} (its century rule differs from {@code YY}), {@code DDD} is supported but
 * {@code D}/{@code J}/{@code Q}/{@code WW}/{@code IW}/{@code W} are not, and so on. Any letter sequence that is
 * not a known element is rejected as well, so a mask is never partially translated.
 *
 * <p>Text enclosed in double quotes is literal output/input in Oracle; the quotes are removed and the enclosed
 * text is copied to the MySQL mask with any {@code %} escaped as {@code %%}, so it stays literal in MySQL.
 */
public final class OracleDateFormat {
    /** Thrown when an Oracle mask cannot be translated without changing its meaning. */
    public static final class UnsupportedMaskException extends RuntimeException {
        public UnsupportedMaskException(String message) {
            super(message);
        }
    }

    private static final class Element {
        private final String oracle;
        private final String mysql;
        private final String unsupportedReason;

        private Element(String oracle, String mysql, String unsupportedReason) {
            this.oracle = oracle;
            this.mysql = mysql;
            this.unsupportedReason = unsupportedReason;
        }

        private static Element supported(String oracle, String mysql) {
            return new Element(oracle, mysql, null);
        }

        private static Element unsupported(String oracle, String reason) {
            return new Element(oracle, null, reason);
        }
    }

    private static final List<Element> ELEMENTS = new ArrayList<>();

    static {
        // The supported elements of the translation table.
        ELEMENTS.add(Element.supported("MONTH", "%M"));
        ELEMENTS.add(Element.supported("HH24", "%H"));
        ELEMENTS.add(Element.supported("YYYY", "%Y"));
        ELEMENTS.add(Element.supported("HH12", "%h"));
        ELEMENTS.add(Element.supported("A.M.", "%p"));
        ELEMENTS.add(Element.supported("P.M.", "%p"));
        ELEMENTS.add(Element.supported("DDD", "%j"));
        ELEMENTS.add(Element.supported("MON", "%b"));
        ELEMENTS.add(Element.supported("DAY", "%W"));
        ELEMENTS.add(Element.supported("DY", "%a"));
        ELEMENTS.add(Element.supported("YY", "%y"));
        ELEMENTS.add(Element.supported("MM", "%m"));
        ELEMENTS.add(Element.supported("DD", "%d"));
        ELEMENTS.add(Element.supported("HH", "%h"));
        ELEMENTS.add(Element.supported("MI", "%i"));
        ELEMENTS.add(Element.supported("SS", "%s"));
        ELEMENTS.add(Element.supported("AM", "%p"));
        ELEMENTS.add(Element.supported("PM", "%p"));

        // The elements that are rejected with a reason. Longer elements are matched first, so e.g. FF1 is
        // rejected as a whole instead of being read as FF followed by the literal 1.
        ELEMENTS.add(Element.unsupported("FM", "the fill mode modifier FM has no MySQL equivalent"));
        ELEMENTS.add(Element.unsupported("FX", "the format exact modifier FX has no MySQL equivalent"));
        ELEMENTS.add(Element.unsupported("FF", "fractional seconds (FF) are not supported"));
        for (int digit = 1; digit <= 9; digit++) {
            ELEMENTS.add(Element.unsupported("FF" + digit,
                    "fractional seconds (FF) are not supported"));
        }
        ELEMENTS.add(Element.unsupported("TZH", "time zone masks (TZH) are not supported"));
        ELEMENTS.add(Element.unsupported("TZM", "time zone masks (TZM) are not supported"));
        ELEMENTS.add(Element.unsupported("TZR", "time zone masks (TZR) are not supported"));
        ELEMENTS.add(Element.unsupported("TZD", "time zone masks (TZD) are not supported"));
        ELEMENTS.add(Element.unsupported("TZ", "time zone masks (TZ) are not supported"));
        ELEMENTS.add(Element.unsupported("OF", "the time zone offset OF is not supported"));
        ELEMENTS.add(Element.unsupported("SSSSS", "seconds of the day (SSSSS) are not supported"));
        ELEMENTS.add(Element.unsupported("RRRR", "the RR year element is not supported because its century rule "
                + "differs from YY"));
        ELEMENTS.add(Element.unsupported("RR", "the RR year element is not supported because its century rule "
                + "differs from YY"));
        ELEMENTS.add(Element.unsupported("SYYYY", "the signed year element SYYYY is not supported"));
        ELEMENTS.add(Element.unsupported("YYYYY", "the 5-digit year element YYYYY is not supported"));
        ELEMENTS.add(Element.unsupported("YYY", "the 3-digit year element YYY is not supported"));
        ELEMENTS.add(Element.unsupported("YEAR", "the spelled-out year element YEAR is not supported"));
        ELEMENTS.add(Element.unsupported("SYEAR", "the spelled-out signed year element SYEAR is not supported"));
        ELEMENTS.add(Element.unsupported("IYYY", "the ISO year element IYYY is not supported"));
        ELEMENTS.add(Element.unsupported("IY", "the ISO year element IY is not supported"));
        ELEMENTS.add(Element.unsupported("I", "the ISO year element I is not supported"));
        ELEMENTS.add(Element.unsupported("Y", "the 1-digit year element Y is not supported"));
        ELEMENTS.add(Element.unsupported("EEEE", "the spelled-out year element EEEE is not supported"));
        ELEMENTS.add(Element.unsupported("SCC", "the signed century element SCC is not supported"));
        ELEMENTS.add(Element.unsupported("CC", "the century element CC is not supported"));
        ELEMENTS.add(Element.unsupported("WW", "the week of year element WW is not supported"));
        ELEMENTS.add(Element.unsupported("IW", "the ISO week element IW is not supported"));
        ELEMENTS.add(Element.unsupported("W", "the week of month element W is not supported"));
        ELEMENTS.add(Element.unsupported("D", "the day of week number D is not supported"));
        ELEMENTS.add(Element.unsupported("J", "the Julian day element J is not supported"));
        ELEMENTS.add(Element.unsupported("Q", "the quarter element Q is not supported"));
        ELEMENTS.add(Element.unsupported("RN", "the Roman numeral element RN is not supported"));
        ELEMENTS.add(Element.unsupported("BC", "the era element BC is not supported"));
        ELEMENTS.add(Element.unsupported("AD", "the era element AD is not supported"));
        ELEMENTS.add(Element.unsupported("B.C.", "the era element B.C. is not supported"));
        ELEMENTS.add(Element.unsupported("A.D.", "the era element A.D. is not supported"));
        ELEMENTS.add(Element.unsupported("U", "the week of year element U is not supported"));
        ELEMENTS.add(Element.unsupported("X", "the local radix element X is not supported"));

        // Longest first, so an element is never split into a shorter element and a stray literal.
        ELEMENTS.sort(Comparator.comparingInt((Element element) -> element.oracle.length()).reversed());
    }

    private OracleDateFormat() {
    }

    /**
     * Translates an Oracle mask to a MySQL mask.
     *
     * @throws UnsupportedMaskException when the mask contains an element that cannot be translated faithfully
     */
    public static String toMysql(String oracleMask) {
        StringBuilder result = new StringBuilder(oracleMask.length());
        int index = 0;
        while (index < oracleMask.length()) {
            char current = oracleMask.charAt(index);
            if (current == '"') {
                int end = oracleMask.indexOf('"', index + 1);
                if (end < 0) {
                    throw unsupported("unterminated quoted literal", oracleMask);
                }
                appendLiteral(result, oracleMask.substring(index + 1, end));
                index = end + 1;
            } else if (isAsciiLetter(current)) {
                Element element = matchAt(oracleMask, index);
                if (element == null) {
                    throw unsupported("unknown Oracle format element '" + unknownRunAt(oracleMask, index) + "'",
                            oracleMask);
                }
                if (element.mysql == null) {
                    throw unsupported(element.unsupportedReason, oracleMask);
                }
                result.append(element.mysql);
                index += element.oracle.length();
            } else {
                appendLiteral(result, String.valueOf(current));
                index++;
            }
        }
        return result.toString();
    }

    private static Element matchAt(String mask, int index) {
        for (Element element : ELEMENTS) {
            if (mask.regionMatches(true, index, element.oracle, 0, element.oracle.length())) {
                return element;
            }
        }
        return null;
    }

    private static String unknownRunAt(String mask, int index) {
        int end = index;
        while (end < mask.length()) {
            char current = mask.charAt(end);
            if (!isAsciiLetter(current) && !Character.isDigit(current)) {
                break;
            }
            end++;
        }
        return mask.substring(index, end).toUpperCase(Locale.ROOT);
    }

    private static boolean isAsciiLetter(char value) {
        return (value >= 'a' && value <= 'z') || (value >= 'A' && value <= 'Z');
    }

    private static void appendLiteral(StringBuilder result, String literal) {
        for (int i = 0; i < literal.length(); i++) {
            char value = literal.charAt(i);
            if (value == '%') {
                // MySQL date_format/str_to_date read % as the start of a specifier
                result.append("%%");
            } else {
                result.append(value);
            }
        }
    }

    private static UnsupportedMaskException unsupported(String reason, String mask) {
        return new UnsupportedMaskException("Oracle date format mask '" + mask + "' cannot be translated: "
                + reason);
    }
}
