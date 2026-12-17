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

import com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.atn.PredictionMode;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.tree.ErrorNode;
import org.antlr.v4.runtime.tree.ParseTreeListener;
import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Grammar coverage of the Spark dialect grammar (batch 27, audit-b27.md section 2.4): which parser rules and which
 * labeled alternatives (#label in SparkSqlBaseParser.g4) the statements of the inputs reach. Parse only, nothing is
 * executed. Input: the file written by extract_sql.py, blocks of "@@SRC source id" + statement + "@@END".
 * Output: coverage.tsv (kind, name, hits per source) and a summary on stdout. Statements that do not parse are
 * counted per source and not walked (the error recovery would mark rules the statement does not use).
 */
public class GrammarCoverage {
    private static final class Fail extends RuntimeException {
        Fail(String message) {
            super(message, null, false, false);
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println("usage: GrammarCoverage <statements file> <output dir>");
            System.exit(2);
        }
        List<String> lines = Files.readAllLines(Paths.get(args[0]), StandardCharsets.UTF_8);
        String[] ruleNames = SparkSqlBaseParser.ruleNames;
        // labeled alternatives: the nested contexts whose superclass is a rule context, not ParserRuleContext
        Map<String, String> labelToRule = new TreeMap<>();
        for (Class<?> nested : SparkSqlBaseParser.class.getDeclaredClasses()) {
            Class<?> parent = nested.getSuperclass();
            if (parent != null && parent != ParserRuleContext.class
                    && ParserRuleContext.class.isAssignableFrom(parent)) {
                labelToRule.put(strip(nested.getSimpleName()), strip(parent.getSimpleName()));
            }
        }
        TreeSet<String> sources = new TreeSet<>();
        Map<String, Map<String, Integer>> ruleHits = new TreeMap<>();
        Map<String, Map<String, Integer>> labelHits = new TreeMap<>();
        Map<String, int[]> parsed = new TreeMap<>();
        List<String> failures = new ArrayList<>();
        String source = null;
        String id = null;
        StringBuilder sql = new StringBuilder();
        for (String line : lines) {
            if (line.startsWith("@@SRC ")) {
                String[] parts = line.substring(6).split(" ", 2);
                source = parts[0];
                id = parts.length > 1 ? parts[1] : "";
                sql.setLength(0);
                continue;
            }
            if (!line.equals("@@END")) {
                sql.append(line).append('\n');
                continue;
            }
            sources.add(source);
            int[] counts = parsed.computeIfAbsent(source, k -> new int[2]);
            final String src = source;
            try {
                ParserRuleContext tree = parse(sql.toString());
                counts[0]++;
                ParseTreeWalker.DEFAULT.walk(new ParseTreeListener() {
                    @Override
                    public void enterEveryRule(ParserRuleContext ctx) {
                        String rule = ruleNames[ctx.getRuleIndex()];
                        ruleHits.computeIfAbsent(rule, k -> new TreeMap<>()).merge(src, 1, Integer::sum);
                        String label = strip(ctx.getClass().getSimpleName());
                        if (labelToRule.containsKey(label)) {
                            labelHits.computeIfAbsent(label, k -> new TreeMap<>()).merge(src, 1, Integer::sum);
                        }
                    }

                    @Override
                    public void exitEveryRule(ParserRuleContext ctx) {
                    }

                    @Override
                    public void visitTerminal(TerminalNode node) {
                    }

                    @Override
                    public void visitErrorNode(ErrorNode node) {
                    }
                }, tree);
            } catch (Fail e) {
                counts[1]++;
                failures.add(source + "\t" + id + "\t" + e.getMessage());
            }
        }
        Files.createDirectories(Paths.get(args[1]));
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(Paths.get(args[1], "coverage.tsv")))) {
            out.println("kind\tname\trule\ttotal\t" + String.join("\t", sources));
            for (String rule : ruleNames) {
                write(out, "rule", rule, rule, ruleHits.get(rule), sources);
            }
            for (Map.Entry<String, String> e : labelToRule.entrySet()) {
                write(out, "alt", e.getKey(), e.getValue(), labelHits.get(e.getKey()), sources);
            }
        }
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(Paths.get(args[1], "parse-failures.tsv")))) {
            failures.forEach(out::println);
        }
        for (Map.Entry<String, int[]> e : parsed.entrySet()) {
            System.out.printf("source %s: parsed %d, failed %d%n", e.getKey(), e.getValue()[0], e.getValue()[1]);
        }
        long rulesHit = java.util.Arrays.stream(ruleNames).filter(ruleHits::containsKey).count();
        long altsHit = labelToRule.keySet().stream().filter(labelHits::containsKey).count();
        System.out.printf("rules: %d of %d reached (%.1f%%)%n", rulesHit, ruleNames.length,
                100.0 * rulesHit / ruleNames.length);
        System.out.printf("labeled alternatives: %d of %d reached (%.1f%%)%n", altsHit, labelToRule.size(),
                100.0 * altsHit / labelToRule.size());
        for (String source2 : sources) {
            long r = java.util.Arrays.stream(ruleNames)
                    .filter(rule -> ruleHits.containsKey(rule) && ruleHits.get(rule).containsKey(source2)).count();
            long a = labelToRule.keySet().stream()
                    .filter(l -> labelHits.containsKey(l) && labelHits.get(l).containsKey(source2)).count();
            System.out.printf("  %s alone: rules %d, alternatives %d%n", source2, r, a);
        }
    }

    private static void write(PrintWriter out, String kind, String name, String rule, Map<String, Integer> hits,
                              TreeSet<String> sources) {
        int total = hits == null ? 0 : hits.values().stream().mapToInt(Integer::intValue).sum();
        StringBuilder line = new StringBuilder(kind + "\t" + name + "\t" + rule + "\t" + total);
        for (String source : sources) {
            line.append('\t').append(hits == null ? 0 : hits.getOrDefault(source, 0));
        }
        out.println(line);
    }

    private static String strip(String contextClass) {
        String name = contextClass.endsWith("Context")
                ? contextClass.substring(0, contextClass.length() - "Context".length()) : contextClass;
        return name.isEmpty() ? name : name.substring(0, 1).toLowerCase(Locale.ROOT) + name.substring(1);
    }

    /** The lexer sees upper case, the tokens keep the text (com.starrocks.sql.parser.CaseInsensitiveStream). */
    private static final class UpperCase implements CharStream {
        private final CharStream in;

        UpperCase(CharStream in) {
            this.in = in;
        }

        @Override
        public String getText(Interval interval) {
            return in.getText(interval);
        }

        @Override
        public void consume() {
            in.consume();
        }

        @Override
        public int LA(int i) {
            int c = in.LA(i);
            return c <= 0 ? c : Character.toUpperCase(c);
        }

        @Override
        public int mark() {
            return in.mark();
        }

        @Override
        public void release(int marker) {
            in.release(marker);
        }

        @Override
        public int index() {
            return in.index();
        }

        @Override
        public void seek(int index) {
            in.seek(index);
        }

        @Override
        public int size() {
            return in.size();
        }

        @Override
        public String getSourceName() {
            return in.getSourceName();
        }
    }

    /** SLL first, LL on failure, as the dialect's SparkParser does; any syntax error fails the statement. */
    private static ParserRuleContext parse(String sql) {
        BaseErrorListener fail = new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line,
                                    int charPositionInLine, String msg, RecognitionException e) {
                throw new Fail(line + ":" + charPositionInLine + " " + msg);
            }
        };
        SparkSqlBaseLexer lexer = new SparkSqlBaseLexer(new UpperCase(CharStreams.fromString(sql)));
        lexer.removeErrorListeners();
        lexer.addErrorListener(fail);
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        SparkSqlBaseParser parser = new SparkSqlBaseParser(tokens);
        parser.removeErrorListeners();
        parser.addErrorListener(fail);
        parser.getInterpreter().setPredictionMode(PredictionMode.SLL);
        try {
            return parser.singleStatement();
        } catch (Fail e) {
            tokens.seek(0);
            parser.reset();
            parser.getInterpreter().setPredictionMode(PredictionMode.LL);
            return parser.singleStatement();
        }
    }
}
