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

import com.starrocks.connector.parser.spark.SparkSemantics.DigitMode;
import com.starrocks.connector.parser.spark.SparkSemantics.TimeParserPolicy;
import com.starrocks.connector.parser.spark.SparkSemantics.Version;
import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.analyzer.SemanticException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The effective values of the Spark semantics snapshot (spec phase 1, S2): version x ANSI x time parser policy x
 * size of NULL, and the parse time scope. A pure unit test: it needs no cluster.
 */
public class SparkSemanticsTest {
    private static SessionVariable session(String version, String ansi, String policy, boolean sizeOfNull) {
        SessionVariable sv = new SessionVariable();
        sv.setSparkVersion(version);
        sv.setSparkAnsiEnabledRaw(ansi);
        sv.setSparkTimeParserPolicy(policy);
        sv.setSparkLegacySizeOfNull(sizeOfNull);
        return sv;
    }

    @Test
    public void testDefaultsAreSpark35() {
        SparkSemantics defaults = SparkSemantics.defaults();
        Assertions.assertEquals(Version.V3_5, defaults.version());
        Assertions.assertFalse(defaults.isV42());
        Assertions.assertFalse(defaults.ansi());
        Assertions.assertEquals(TimeParserPolicy.EXCEPTION, defaults.requestedTimeParserPolicy());
        Assertions.assertEquals(TimeParserPolicy.CORRECTED, defaults.timeParserPolicy());
        Assertions.assertTrue(defaults.sizeOfNull());
        Assertions.assertEquals(DigitMode.JDK17, defaults.digitMode());
        Assertions.assertFalse(defaults.caseSensitive());
        // a null session and a session with the variables left alone both give the defaults
        Assertions.assertEquals(defaults, SparkSemantics.of((SessionVariable) null));
        Assertions.assertEquals(defaults, SparkSemantics.of(new SessionVariable()));
        Assertions.assertEquals(defaults.hashCode(), SparkSemantics.of(new SessionVariable()).hashCode());
    }

    @Test
    public void testVersionDefaultsFollowTheVersion() {
        SparkSemantics v35 = SparkSemantics.of(session("3.5", "default", "default", true));
        Assertions.assertFalse(v35.ansi());
        Assertions.assertEquals(TimeParserPolicy.EXCEPTION, v35.requestedTimeParserPolicy());
        Assertions.assertTrue(v35.sizeOfNull());
        Assertions.assertEquals(DigitMode.JDK17, v35.digitMode());

        SparkSemantics v42 = SparkSemantics.of(session("4.2", "default", "default", true));
        Assertions.assertTrue(v42.isV42());
        Assertions.assertTrue(v42.ansi(), "default follows the version: ANSI is on in Spark 4.2");
        Assertions.assertEquals(TimeParserPolicy.CORRECTED, v42.requestedTimeParserPolicy());
        Assertions.assertFalse(v42.sizeOfNull(), "size of NULL is off whenever ANSI is on");
        Assertions.assertEquals(DigitMode.SHORTEST, v42.digitMode());
    }

    @Test
    public void testAnsiMatrix() {
        for (String version : new String[] {"3.5", "4.2"}) {
            boolean v42 = version.equals("4.2");
            for (String raw : new String[] {"default", "true", "false", "TRUE", "False"}) {
                boolean expected = raw.equalsIgnoreCase("default") ? v42 : Boolean.parseBoolean(raw);
                SparkSemantics semantics = SparkSemantics.of(session(version, raw, "default", true));
                Assertions.assertEquals(expected, semantics.ansi(), version + "/" + raw);
                // the legacy size of NULL needs ANSI off; the variable is only the permission
                Assertions.assertEquals(!expected, semantics.sizeOfNull(), version + "/" + raw);
                Assertions.assertFalse(SparkSemantics.of(session(version, raw, "default", false)).sizeOfNull(),
                        version + "/" + raw + " with the variable off");
            }
        }
        // the ANSI value is independent of the digit mode and of the policy
        SparkSemantics v35Ansi = SparkSemantics.of(session("3.5", "true", "default", true));
        Assertions.assertEquals(DigitMode.JDK17, v35Ansi.digitMode());
        Assertions.assertEquals(TimeParserPolicy.EXCEPTION, v35Ansi.requestedTimeParserPolicy());
    }

    @Test
    public void testTimeParserPolicyMatrix() {
        for (String version : new String[] {"3.5", "4.2"}) {
            boolean v42 = version.equals("4.2");
            Assertions.assertEquals(v42 ? TimeParserPolicy.CORRECTED : TimeParserPolicy.EXCEPTION,
                    SparkSemantics.of(session(version, "default", "default", true)).requestedTimeParserPolicy());
            for (TimeParserPolicy policy : TimeParserPolicy.values()) {
                SparkSemantics semantics = SparkSemantics.of(session(version, "default", policy.name(), true));
                Assertions.assertEquals(policy, semantics.requestedTimeParserPolicy(), version + "/" + policy);
                // EXCEPTION behaves as CORRECTED in phase 1; LEGACY and CORRECTED are what they say
                TimeParserPolicy implemented = policy == TimeParserPolicy.EXCEPTION
                        ? TimeParserPolicy.CORRECTED : policy;
                Assertions.assertEquals(implemented, semantics.timeParserPolicy(), version + "/" + policy);
            }
        }
        // the lower case spelling is accepted by the factory too (a SET_VAR hint skips the SET analyzer)
        Assertions.assertEquals(TimeParserPolicy.LEGACY,
                SparkSemantics.of(session("3.5", "default", "legacy", true)).requestedTimeParserPolicy());
    }

    @Test
    public void testCaseSensitiveIsCopiedFromTheSession() {
        SessionVariable sv = new SessionVariable();
        sv.setSparkCaseSensitive(true);
        Assertions.assertTrue(SparkSemantics.of(sv).caseSensitive());
    }

    @Test
    public void testVersionParse() {
        Assertions.assertEquals(Version.V3_5, Version.parse("3.5"));
        Assertions.assertEquals(Version.V4_2, Version.parse(" 4.2 "));
        Assertions.assertEquals("3.5", Version.V3_5.text());
        Assertions.assertEquals("4.2", Version.V4_2.text());
        for (String bad : new String[] {"4.1", "4", "3.5.2", "", "spark", null}) {
            IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
                    () -> Version.parse(bad), String.valueOf(bad));
            Assertions.assertTrue(e.getMessage().contains("3.5, 4.2"), e.getMessage());
        }
    }

    @Test
    public void testInvalidRawValuesAreSemanticErrors() {
        // reachable only through a path that skips SetStmtAnalyzer (SET_VAR hint, user property)
        Assertions.assertThrows(SemanticException.class,
                () -> SparkSemantics.of(session("5.0", "default", "default", true)));
        Assertions.assertThrows(SemanticException.class,
                () -> SparkSemantics.of(session("3.5", "maybe", "default", true)));
        Assertions.assertThrows(SemanticException.class,
                () -> SparkSemantics.of(session("3.5", "default", "sometimes", true)));
    }

    @Test
    public void testDigitModeCodesAreTheBackendCodes() {
        Assertions.assertEquals(0, DigitMode.JDK17.code());
        Assertions.assertEquals(1, DigitMode.SHORTEST.code());
    }

    @Test
    public void testEqualsDistinguishesEveryField() {
        SparkSemantics base = SparkSemantics.of(session("3.5", "false", "LEGACY", true));
        Assertions.assertEquals(base, SparkSemantics.of(session("3.5", "false", "LEGACY", true)));
        Assertions.assertNotEquals(base, SparkSemantics.of(session("4.2", "false", "LEGACY", true)));
        Assertions.assertNotEquals(base, SparkSemantics.of(session("3.5", "true", "LEGACY", true)));
        Assertions.assertNotEquals(base, SparkSemantics.of(session("3.5", "false", "CORRECTED", true)));
        Assertions.assertNotEquals(base, SparkSemantics.of(session("3.5", "false", "LEGACY", false)));
        SessionVariable caseSensitive = session("3.5", "false", "LEGACY", true);
        caseSensitive.setSparkCaseSensitive(true);
        Assertions.assertNotEquals(base, SparkSemantics.of(caseSensitive));
        Assertions.assertTrue(base.toString().contains("version=3.5"), base.toString());
    }

    @Test
    public void testScopeNestsAndRestores() {
        SparkSemantics v42 = SparkSemantics.of(session("4.2", "default", "default", true));
        SparkSemantics v35Ansi = SparkSemantics.of(session("3.5", "true", "default", true));
        Assertions.assertEquals(SparkSemantics.defaults(), SparkSemantics.current(), "outside any scope");
        try (SparkSemantics.Scope outer = SparkSemantics.enter(v42)) {
            Assertions.assertEquals(v42, SparkSemantics.current());
            try (SparkSemantics.Scope inner = SparkSemantics.enter(v35Ansi)) {
                Assertions.assertEquals(v35Ansi, SparkSemantics.current());
            }
            Assertions.assertEquals(v42, SparkSemantics.current(), "close restores the previous snapshot");
            Assertions.assertNotNull(outer);
        }
        Assertions.assertEquals(SparkSemantics.defaults(), SparkSemantics.current());
    }

    @Test
    public void testScopeClosesOnException() {
        SparkSemantics v42 = SparkSemantics.of(session("4.2", "default", "default", true));
        Assertions.assertThrows(IllegalStateException.class, () -> {
            try (SparkSemantics.Scope ignored = SparkSemantics.enter(v42)) {
                throw new IllegalStateException("boom");
            }
        });
        Assertions.assertEquals(SparkSemantics.defaults(), SparkSemantics.current());
    }

    @Test
    public void testScopeIsPerThread() throws Exception {
        SparkSemantics v42 = SparkSemantics.of(session("4.2", "default", "default", true));
        try (SparkSemantics.Scope ignored = SparkSemantics.enter(v42)) {
            SparkSemantics[] seen = new SparkSemantics[1];
            Thread other = new Thread(() -> seen[0] = SparkSemantics.current());
            other.start();
            other.join();
            Assertions.assertEquals(SparkSemantics.defaults(), seen[0]);
        }
    }

    @Test
    public void testClosingTwiceDoesNotClobberTheOuterScope() {
        SparkSemantics v42 = SparkSemantics.of(session("4.2", "default", "default", true));
        SparkSemantics v35Ansi = SparkSemantics.of(session("3.5", "true", "default", true));
        try (SparkSemantics.Scope outer = SparkSemantics.enter(v42)) {
            SparkSemantics.Scope inner = SparkSemantics.enter(v35Ansi);
            inner.close();
            inner.close();
            Assertions.assertEquals(v42, SparkSemantics.current());
            Assertions.assertNotNull(outer);
        }
    }
}
