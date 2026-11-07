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

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Guards the heap cost of loading the vendored Spark grammar.
 *
 * <p>The Spark lexer and parser are generated from the Apache Spark 3.5 grammar and their ANTLR automata are built
 * when the classes are first loaded, which happens on the first Spark-dialect statement of a frontend. The automata
 * are static and stay in the heap for the lifetime of the process, so their size is a permanent cost of enabling the
 * dialect. This test runs the measurement in a fresh JVM and only fails when the cost grows past a wide ceiling.
 */
public class SparkParserMemoryTest {
    // the measured cost is reported in the test output; the assertion only catches a large regression
    private static final long MAX_TOTAL_BYTES = 512L * 1024 * 1024;

    @Test
    public void grammarAutomataFitInTheHeap() throws Exception {
        List<String> metrics = readProbeLine(runProbe());
        long total = Long.parseLong(metric(metrics, "totalBytes"));
        System.out.println("Spark grammar automata: " + String.join(", ", metrics));
        Assertions.assertTrue(total > 0, "expected a positive heap delta, got " + metrics);
        Assertions.assertTrue(total < MAX_TOTAL_BYTES,
                "the Spark grammar automata retain " + total + " bytes, above the " + MAX_TOTAL_BYTES + " ceiling");
    }

    private static List<String> runProbe() throws Exception {
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        ProcessBuilder builder = new ProcessBuilder(java, "-Xmx1g", "-cp", System.getProperty("java.class.path"),
                SparkParserMemoryProbe.class.getName());
        builder.redirectErrorStream(true);
        Process process = builder.start();
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        }
        Assertions.assertEquals(0, process.waitFor(), "the probe failed: " + lines);
        return lines;
    }

    private static List<String> readProbeLine(List<String> output) {
        for (String line : output) {
            if (line.startsWith("ATN|")) {
                List<String> metrics = new ArrayList<>();
                for (String part : line.substring("ATN|".length()).split("\\|")) {
                    metrics.add(part);
                }
                return metrics;
            }
        }
        Assertions.fail("the probe printed no ATN line: " + output);
        return null;
    }

    private static String metric(List<String> metrics, String name) {
        return metrics.stream().filter(m -> m.startsWith(name + "=")).map(m -> m.substring(name.length() + 1))
                .findFirst().orElseThrow(() -> new AssertionError("no " + name + " in " + metrics));
    }
}
