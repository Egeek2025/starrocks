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
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Keeps the Spark semantics snapshot the only reader of the spark_* session variables (spec phase 1, S2 item 3). A
 * Spark dialect behavior that reads the session directly would change when the session changes between the time the
 * statement is written and the time it is analyzed, and would make a view drift from the semantics it was created
 * with. Three rules, applied to the sources with the comments removed:
 *
 * <ol>
 *   <li>the raw getters of the variables are called by {@code SparkSemantics} only;</li>
 *   <li>{@code SparkSemantics.of(SessionVariable)} is called only by the parser entry points that start a statement
 *   ({@code SparkDialect}, {@code SparkAstBuilder}), by {@code SparkCaseInsensitiveNames}, which has no call node
 *   to carry a snapshot (the metadata lookup is a switch of the session), and by {@code SparkRaisingFunctions},
 *   which is a pure constant table of function names: only {@code skipConditionalReuse(SessionVariable)} touches a
 *   snapshot, it receives the session as a parameter and never reads the thread state (the optimizer has no call
 *   node to carry one, and the session it passes is the statement's, the same snapshot the parser took);
 *   {@code SparkSemantics.of(Expr)} is the analysis time accessor and may be called anywhere;</li>
 *   <li>the analysis time code never calls {@code SparkSemantics.current()}: it reads the snapshot of the node.</li>
 * </ol>
 */
public class SparkSemanticsUsageTest {
    private static final String[] RAW_GETTERS = {"getSparkAnsiEnabledRaw", "getSparkVersion",
            "getSparkTimeParserPolicy", "getSparkLegacySizeOfNullRaw", "isSparkCaseSensitive"};

    // rule 1: SparkSemantics.java is the only caller of the raw getters (SessionVariable defines them)
    private static final Set<String> RAW_GETTER_CALLERS = Set.of("SparkSemantics.java", "SessionVariable.java");

    // rule 2: where a snapshot may be computed from a session
    private static final Set<String> OF_CALLERS = Set.of("SparkSemantics.java", "SparkDialect.java",
            "SparkAstBuilder.java", "SparkCaseInsensitiveNames.java", "SparkRaisingFunctions.java");

    // rule 3: analysis time code, which must not read the snapshot of the thread
    private static final Set<String> ANALYSIS_TIME = Set.of("SparkFunctionRewriter.java", "ExpressionAnalyzer.java",
            "FunctionAnalyzer.java", "SparkFunctionAlignment.java", "DecimalV3FunctionAnalyzer.java",
            "SparkTypeCoercion.java");

    private static final Pattern BLOCK_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern LINE_COMMENT = Pattern.compile("//[^\\n]*");

    private static Path sourceRoot() {
        Path root = Paths.get(System.getProperty("user.dir"), "src", "main", "java");
        Assumptions.assumeTrue(Files.isDirectory(root), "sources not found: " + root);
        return root;
    }

    private static String code(Path file) throws IOException {
        String content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        content = BLOCK_COMMENT.matcher(content).replaceAll(" ");
        return LINE_COMMENT.matcher(content).replaceAll(" ");
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(f -> f.toString().endsWith(".java")).collect(Collectors.toList());
        }
    }

    @Test
    public void testOnlySparkSemanticsReadsTheRawVariables() throws IOException {
        Path root = sourceRoot();
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(root)) {
            if (RAW_GETTER_CALLERS.contains(file.getFileName().toString())) {
                continue;
            }
            String code = code(file);
            for (String getter : RAW_GETTERS) {
                if (code.contains(getter + "(")) {
                    violations.add(root.relativize(file) + " calls " + getter);
                }
            }
        }
        Assertions.assertTrue(violations.isEmpty(),
                "read the spark_* variables through SparkSemantics (the snapshot of the statement): " + violations);
    }

    @Test
    public void testSnapshotIsComputedOnlyWhereAStatementStarts() throws IOException {
        Path root = sourceRoot();
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(root)) {
            if (OF_CALLERS.contains(file.getFileName().toString())) {
                continue;
            }
            if (Pattern.compile("SparkSemantics\\s*\\.\\s*of\\s*\\(\\s*[^)]*(?i:session|sessionVariable|context)"
                    + "|SparkSemantics\\s*\\.\\s*of\\s*\\(\\s*sv\\b").matcher(code(file)).find()) {
                violations.add(root.relativize(file).toString());
            }
        }
        Assertions.assertTrue(violations.isEmpty(),
                "SparkSemantics.of(session) is for the parser entry points: " + violations);
    }

    @Test
    public void testAnalysisTimeCodeNeverReadsTheThreadSnapshot() throws IOException {
        Path root = sourceRoot();
        List<String> violations = new ArrayList<>();
        int checked = 0;
        for (Path file : javaFiles(root)) {
            if (!ANALYSIS_TIME.contains(file.getFileName().toString())) {
                continue;
            }
            checked++;
            if (Pattern.compile("SparkSemantics\\s*\\.\\s*current\\s*\\(").matcher(code(file)).find()) {
                violations.add(root.relativize(file).toString());
            }
        }
        Assertions.assertEquals(ANALYSIS_TIME.size(), checked, "an analysis time file moved: update the list");
        Assertions.assertTrue(violations.isEmpty(),
                "analysis time code reads the snapshot of the call node (getSparkSemantics), never current(): "
                        + violations);
    }

    @Test
    public void testNoClassOutsideTheSparkPackageHoldsTheOldDialectFlag() throws IOException {
        // FunctionCallExpr keeps the snapshot, not a flag: setSparkDialect(boolean) on an expression is gone
        Path root = sourceRoot();
        Pattern oldSetter = Pattern.compile("\\.setSparkDialect\\s*\\(\\s*(true|false)\\s*\\)");
        List<String> violations = new ArrayList<>();
        for (Path file : javaFiles(root)) {
            String name = file.getFileName().toString();
            // CallOperator keeps a plain boolean, set from FunctionCallExpr#isSparkDialect
            if (name.equals("CallOperator.java") || name.equals("SqlToScalarOperatorTranslator.java")) {
                continue;
            }
            if (oldSetter.matcher(code(file)).find()) {
                violations.add(root.relativize(file).toString());
            }
        }
        Assertions.assertTrue(violations.isEmpty(), "use setSparkSemantics: " + violations);
    }
}
