// Copyright 2026 OneData. Licensed under the Apache License, Version 2.0.

package com.onedata.sr.collector;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ProfileDigest.walk on real FE profiles (audit-b12 10.11; profile-samples/, copied unchanged, sha256 checked). The
 * indented text the FE prints (RuntimeProfile.prettyPrint: "Name:" lines, "- Counter: value" lines) is read back into
 * the Node tree the plugin walks; nothing is built by hand. It pins the walk and its operator pattern to the FE's
 * real names: K61 (the pattern without negative plan node ids) turns it red, so do K40 and K41. Q-V1-2: the Summary
 * "Query State" decides whether a profile is final (K62); the Running profile here is not a captured one but the
 * captured t0 with that one line changed ({@link #running()}).
 */
public class ProfileDigestRealSamplesTest {
    static final String FINAL = "profile-samples/01a201c2-74c3-7c00-bf91-7c5b7bd5e867-t0.txt";
    static final String V1 = "profile-samples/01a201aa-9686-74bd-a276-9b77df2c7966.txt";
    static final String EMPTY = "profile-samples/01a201c3-1162-72d8-9dd0-db005c0146f9-short.txt";

    // --------------------------------------------------------------------------------- the indented text, read back

    static final class TextNode implements ProfileDigest.Node {
        final String name;
        final int indent;
        final Map<String, Long> counters = new LinkedHashMap<>();
        final Map<String, String> infos = new LinkedHashMap<>();
        final List<ProfileDigest.Node> children = new ArrayList<>();

        TextNode(String name, int indent) {
            this.name = name;
            this.indent = indent;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Long counter(String key) {
            return counters.get(key);
        }

        @Override
        public String info(String key) {
            return infos.get(key);
        }

        @Override
        public List<ProfileDigest.Node> children() {
            return children;
        }
    }

    /**
     * The tree of a prettyPrint text, null when it has no node (the FE had no profile content). A node line is
     * "Name:" (the name is RuntimeProfile.getName, prettyPrint adds the colon); a counter line "- Key: value" belongs
     * to the innermost node above it with a smaller indent.
     */
    static TextNode parse(String text) {
        TextNode root = null;
        Deque<TextNode> open = new ArrayDeque<>();
        for (String line : text.split("\n", -1)) {
            String s = line.trim();
            if (s.isEmpty()) {
                continue;
            }
            int indent = line.indexOf(s.charAt(0));
            while (!open.isEmpty() && open.peek().indent >= indent) {
                open.pop();
            }
            if (s.startsWith("- ")) {
                int colon = s.indexOf(": ");
                if (colon > 0 && !open.isEmpty()) {
                    open.peek().infos.put(s.substring(2, colon), s.substring(colon + 2));
                    Long v = value(s.substring(colon + 2));
                    if (v != null) {
                        open.peek().counters.put(s.substring(2, colon), v);
                    }
                }
                continue;
            }
            Assertions.assertTrue(s.endsWith(":"), "a node line ends with ':': " + s);
            TextNode n = new TextNode(s.substring(0, s.length() - 1), indent);
            if (open.isEmpty()) {
                Assertions.assertNull(root, "one root");
                root = n;
            } else {
                open.peek().children.add(n);
            }
            open.push(n);
        }
        return root;
    }

    private static final Pattern EXACT = Pattern.compile("\\((-?\\d+)\\)$");
    private static final Pattern TIME = Pattern.compile("(?:(\\d+)h)?(?:(\\d+)m(?!s))?(?:(\\d+(?:\\.\\d+)?)s)?"
            + "(?:(\\d+(?:\\.\\d+)?)ms)?(?:(\\d+(?:\\.\\d+)?)us)?(?:(\\d+(?:\\.\\d+)?)ns)?");
    private static final Pattern BYTES = Pattern.compile("(-?\\d+(?:\\.\\d+)?) (B|KB|MB|GB|TB)");

    /** A counter as the FE prints it: "2.000B (2000000000)", "1", "10s534ms", "75.006us", "359.898 KB". */
    static Long value(String v) {
        Matcher m = EXACT.matcher(v);
        if (m.find()) {
            return Long.parseLong(m.group(1));
        }
        if (v.matches("-?\\d+")) {
            return Long.parseLong(v);
        }
        m = TIME.matcher(v);
        if (!v.isEmpty() && m.matches()) {
            double ns = num(m.group(1)) * 3600e9 + num(m.group(2)) * 60e9 + num(m.group(3)) * 1e9
                    + num(m.group(4)) * 1e6 + num(m.group(5)) * 1e3 + num(m.group(6));
            return Math.round(ns);
        }
        m = BYTES.matcher(v);
        if (m.matches()) {
            int unit = List.of("B", "KB", "MB", "GB", "TB").indexOf(m.group(2));
            return Math.round(Double.parseDouble(m.group(1)) * Math.pow(1024, unit));
        }
        return null;
    }

    private static double num(String s) {
        return s == null ? 0 : Double.parseDouble(s);
    }

    static String text(String resource) throws IOException {
        return String.join("\n", TestJson.lines(resource)) + "\n";
    }

    static final String FINISHED_LINE = "     - Query State: Finished\n";
    static final String RUNNING_LINE = "     - Query State: Running\n";

    /**
     * NOT a captured profile: the captured t0 (FINAL) with its one "Query State: Finished" line (line 8) changed to
     * Running, everything else as captured. It stands for a running profile (StmtExecutor.buildTopLevelProfile writes
     * QueryState.toProfileString, "Running" until the query is finished) without its other, still partial, values.
     */
    static String running() throws IOException {
        String t = text(FINAL);
        Assertions.assertEquals(1, t.split(Pattern.quote(FINISHED_LINE), -1).length - 1, "one Query State line");
        Assertions.assertEquals(FINISHED_LINE, t.split("\n", -1)[7] + "\n", "it is line 8");
        return t.replace(FINISHED_LINE, RUNNING_LINE);
    }

    static ProfileDigest finalDigest() throws IOException {
        return ProfileDigest.walk(parse(text(FINAL)));
    }

    static ProfileDigest runningDigest() throws IOException {
        return ProfileDigest.walk(parse(running()));
    }

    private static int operatorLines(String text) {
        int n = 0;
        for (String l : text.split("\n")) {
            if (l.contains("(plan_node_id=")) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------------------------------------- the tests

    @Test
    public void testTheSamplesAreTheCapturedFiles() throws Exception {
        Assertions.assertEquals("4baf39e82919005123143951650d10ea201e87f5238c9416a2905540248e34b3",
                TestJson.sha256(FINAL));
        Assertions.assertEquals("0c5cc23d6bfc0a878f2431bee808aa5fc5def34f6b97f579bc37aa1d7d2db346",
                TestJson.sha256(V1));
        Assertions.assertEquals("01ba4719c80b6fe911b091a7c05124b64eeece964e09c058ef8f9805daca546b",
                TestJson.sha256(EMPTY));
    }

    @Test
    public void testTheFinalProfileOfTheLongQuery() throws Exception {
        // 01a201c2: 8 operator lines in 2 pipelines, 6 plan nodes (C2 nodeId = planNodeId; the sink and source of
        // node 4, RESULT_SINK and CHUNK_ACCUMULATE of node -1 are one each)
        String t = text(FINAL);
        Assertions.assertEquals(8, operatorLines(t));
        ProfileDigest d = ProfileDigest.walk(parse(t));
        Assertions.assertEquals(6, d.totalOperators());
        long[][] want = {{4, 10_534_075_006L, 1}, {2, 3_366_000_000L, 2_000_000_000L},
            {3, 1_081_000_000L, 2_000_000_000L}, {-1, 181_642, 1}, {0, 31_690, 1}, {1, 18_969, 1}};
        String[] names = {"AGGREGATE_BLOCKING", "TABLE_FUNCTION", "PROJECT", "RESULT_SINK", "UNION_CONST_SOURCE",
            "PROJECT"};
        for (int i = 0; i < want.length; i++) {
            ProfileDigest.Operator o = d.operators.get(i);
            Assertions.assertEquals(want[i][0], o.nodeId, "node of #" + i);
            Assertions.assertEquals(names[i], o.name, "name of #" + i);
            Assertions.assertEquals(want[i][1], o.timeNs, "time of #" + i);   // sorted by time
            Assertions.assertEquals(want[i][2], o.outputRows, "rows of #" + i);
        }
        Assertions.assertEquals(368_536L, d.peakMemoryBytes);                 // QueryPeakMemoryUsagePerNode 359.898 KB
        Assertions.assertEquals("Finished", d.queryState);
        Assertions.assertTrue(ProfileDigest.ready(d), "final");
        Assertions.assertSame(d, ProfileDigest.usable(d), "ready");
    }

    @Test
    public void testARunningProfileIsNotReady() throws Exception {
        // K62. Derived, not captured: t0 with "Query State: Finished" changed to Running (see running())
        ProfileDigest d = runningDigest();
        Assertions.assertEquals("Running", d.queryState);
        Assertions.assertEquals(6, d.totalOperators(), "it has its operators all the same");
        Assertions.assertFalse(ProfileDigest.ready(d), "Running: not the final profile");
        Assertions.assertNull(ProfileDigest.usable(d));
    }

    @Test
    public void testARealRunningProfile() throws Exception {
        // 10.12: a running profile as captured (running/A-t20-profile.txt, query A of 10.12.2 at 20 s, sha256 in
        // RuntimeProgressSamplesTest): the FE writes Query State Running into it, so the walk reads Running; it has
        // its 5 plan nodes (7 operator lines) and is not ready
        String t = text(RuntimeProgressSamplesTest.DIR + "A-t20-profile.txt");
        Assertions.assertEquals(7, operatorLines(t));
        ProfileDigest d = ProfileDigest.walk(parse(t));
        Assertions.assertEquals("Running", d.queryState);
        Assertions.assertEquals(5, d.totalOperators());
        Assertions.assertFalse(ProfileDigest.ready(d));
    }

    @Test
    public void testTheV1LongQuery() throws Exception {
        // 01a201aa: 7 operator lines, 5 plan nodes
        String t = text(V1);
        Assertions.assertEquals(7, operatorLines(t));
        ProfileDigest d = ProfileDigest.walk(parse(t));
        Assertions.assertEquals(5, d.totalOperators());
        long[] ids = {2, 3, -1, 0, 1};
        for (int i = 0; i < ids.length; i++) {
            Assertions.assertEquals(ids[i], d.operators.get(i).nodeId, "node of #" + i);
        }
        Assertions.assertEquals("AGGREGATE_BLOCKING", d.operators.get(1).name);
        Assertions.assertEquals(512_304_467L, d.operators.get(1).timeNs);
        Assertions.assertEquals(269_056L, d.peakMemoryBytes);                 // 262.750 KB
        Assertions.assertEquals("Finished", d.queryState);
        Assertions.assertTrue(ProfileDigest.ready(d));
    }

    @Test
    public void testAProfileWithoutContent() throws Exception {
        // select 1 (01a201c3): the FE gave one newline. As text there is no tree; on the FE the element has no
        // content and FeInternals.profile returns null; a tree without operators (only "Query:") is not usable
        // either. Both are "not ready": the collector looks up again (12 times, 1 s apart) and then sends
        // profileAvailable=false (RuntimeCollectorTest.testWithoutAProfileOnlyTheMetricsGoAfterTheRetries and
        // .testAProfileThatStaysEmptyIsNotAvailable), GetProfile answers profile_available=false.
        Assertions.assertEquals("\n", text(EMPTY));
        Assertions.assertNull(parse(text(EMPTY)));
        ProfileDigest bare = ProfileDigest.walk(parse("Query:\n  Summary:\n     - Query State: Finished\n"));
        Assertions.assertEquals(0, bare.totalOperators());
        Assertions.assertNull(ProfileDigest.usable(bare));
    }
}
