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

import com.starrocks.sql.analyzer.SemanticException;
import com.starrocks.sql.parser.CaseInsensitiveStream;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.Token;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;

/**
 * Names the Spark 4.2 syntax that the Spark dialect does not translate. The grammar (Spark 3.5 plus the 4.2
 * additions of phase 1: {@code ::}, the shift operators and the {@code |>} token) cannot parse it, so the parser
 * fails with a generic syntax error that {@code SparkDialect} would hand to the StarRocks parser. For
 * {@code spark_version = 4.2} the failed statement is scanned for the markers below first, and a hit becomes a
 * {@link SemanticException}, which the dialect never downgrades: "Spark 4.2 syntax is not supported yet: <name>".
 *
 * <p>The list is the syntax that Spark 4.2.0 added over 3.5.2 and that phase 1 leaves out, from
 * {@code SqlBaseLexer.g4} / {@code SqlBaseParser.g4} of v4.2.0 and {@code research/evidence-v42/R2-functions-grammar.md}:
 * pipe syntax, QUALIFY, SELECT * EXCEPT, dollar-quoted strings, SQL scripting (BEGIN ... END, DECLARE), CALL,
 * EXECUTE IMMEDIATE, COLLATE, CURRENT_TIME, CURRENT_PATH, the VARIANT / TIME / GEOMETRY / GEOGRAPHY types and the
 * semi-structured extraction {@code col:path}. Each marker is a pattern over the default channel tokens, with its
 * name; the scan is a heuristic that runs only for a statement the parser has already rejected.
 */
final class Spark42UnsupportedSyntax {
    static final String PREFIX = "Spark 4.2 syntax is not supported yet: ";

    /**
     * One marker: its name, and a test whether the pattern starts at token {@code i}.
     */
    private static final class Marker {
        private final String name;
        private final BiPredicate<List<Token>, Integer> startsAt;

        private Marker(String name, BiPredicate<List<Token>, Integer> startsAt) {
            this.name = name;
            this.startsAt = startsAt;
        }
    }

    // Order is the order of the report when a statement uses several.
    private static final Marker[] MARKERS = {
            // pipe syntax: FROM t |> SELECT a (v4.2.0 SqlBaseLexer.g4 OPERATOR_PIPE)
            new Marker("|>", (t, i) -> type(t, i) == SparkSqlBaseLexer.OPERATOR_PIPE),
            // QUALIFY is an identifier for the Spark 3.5 grammar, so it is read as the alias of the relation before it
            new Marker("QUALIFY", (t, i) -> softKeywordAfterRelation(t, i, "QUALIFY")),
            // star EXCEPT clause (v4.2.0 SqlBaseParser.g4 exceptClause)
            new Marker("SELECT * EXCEPT", (t, i) -> type(t, i) == SparkSqlBaseLexer.ASTERISK
                    && type(t, i + 1) == SparkSqlBaseLexer.EXCEPT),
            // dollar-quoted string literal: the 3.5 lexer reads every $ as UNRECOGNIZED
            new Marker("$$", (t, i) -> isDollar(t, i) && isDollar(t, i + 1)
                    && t.get(i).getStopIndex() + 1 == t.get(i + 1).getStartIndex()),
            // SQL scripting. BEGIN alone and BEGIN WORK are the StarRocks transaction statement
            new Marker("BEGIN", (t, i) -> startOfStatement(t, i) && is(t, i, "BEGIN") && i + 1 < t.size()
                    && type(t, i + 1) != SparkSqlBaseLexer.SEMICOLON && !is(t, i + 1, "WORK")),
            new Marker("DECLARE", (t, i) -> startOfStatement(t, i) && is(t, i, "DECLARE")),
            new Marker("CALL", (t, i) -> startOfStatement(t, i) && is(t, i, "CALL")),
            new Marker("EXECUTE IMMEDIATE", (t, i) -> is(t, i, "EXECUTE") && is(t, i + 1, "IMMEDIATE")),
            // collation of an expression or of a column (v4.2.0 collateClause)
            new Marker("COLLATE", (t, i) -> is(t, i, "COLLATE") && i > 0 && type(t, i - 1) != SparkSqlBaseLexer.DOT
                    && i + 1 < t.size()),
            // current-like primary expressions that 3.5 reads as a column
            new Marker("CURRENT_TIME", (t, i) -> isUnquoted(t, i, "CURRENT_TIME")),
            new Marker("CURRENT_PATH", (t, i) -> isUnquoted(t, i, "CURRENT_PATH")),
            // types
            new Marker("VARIANT", (t, i) -> isTypeName(t, i, "VARIANT")),
            new Marker("TIME", (t, i) -> isTypeName(t, i, "TIME")),
            new Marker("GEOMETRY", (t, i) -> isTypeName(t, i, "GEOMETRY")),
            new Marker("GEOGRAPHY", (t, i) -> isTypeName(t, i, "GEOGRAPHY")),
            // semi-structured extraction (v4.2.0 semiStructuredExtract): col:path, col:path.field, col:['key']
            new Marker("col:path", (t, i) -> type(t, i) == SparkSqlBaseLexer.COLON && i > 0
                    && isOneOf(type(t, i - 1), SparkSqlBaseLexer.IDENTIFIER, SparkSqlBaseLexer.BACKQUOTED_IDENTIFIER,
                    SparkSqlBaseLexer.RIGHT_PAREN, SparkSqlBaseLexer.RIGHT_BRACKET)
                    && isOneOf(type(t, i + 1), SparkSqlBaseLexer.IDENTIFIER, SparkSqlBaseLexer.BACKQUOTED_IDENTIFIER,
                    SparkSqlBaseLexer.LEFT_BRACKET)),
    };

    private Spark42UnsupportedSyntax() {
    }

    /**
     * Throws the "not supported" error if the statement text uses 4.2 syntax of the list, does nothing otherwise
     * and for every other Spark version.
     */
    static void rejectIfUsed(SparkSemantics semantics, String sql) {
        if (!semantics.isV42()) {
            return;
        }
        String name = find(sql);
        if (name != null) {
            throw unsupported(name);
        }
    }

    static SemanticException unsupported(String name) {
        return new SemanticException(PREFIX + name);
    }

    /**
     * CURRENT_TIME and CURRENT_PATH are primary expressions in Spark 4.2 and plain column references in the 3.5
     * grammar; the expression builder asks this for an unquoted column reference.
     */
    static boolean isCurrentLike42(String name) {
        return "current_time".equalsIgnoreCase(name) || "current_path".equalsIgnoreCase(name);
    }

    /**
     * The name of the first marker found in the text, in the order of {@link #MARKERS}, or null.
     */
    static String find(String sql) {
        List<Token> tokens = tokens(sql);
        if (tokens == null) {
            return null;
        }
        for (Marker marker : MARKERS) {
            for (int i = 0; i < tokens.size(); i++) {
                if (marker.startsAt.test(tokens, i)) {
                    return marker.name;
                }
            }
        }
        return null;
    }

    /**
     * The tokens of the default channel; strings and comments are single tokens or hidden, so nothing inside them
     * matches. The lexer recovers from errors silently here, a failure to tokenize ends the scan.
     */
    private static List<Token> tokens(String sql) {
        try {
            SparkSqlBaseLexer lexer = new SparkSqlBaseLexer(new CaseInsensitiveStream(CharStreams.fromString(sql)));
            lexer.removeErrorListeners();
            List<Token> tokens = new ArrayList<>();
            for (Token token = lexer.nextToken(); token.getType() != Token.EOF; token = lexer.nextToken()) {
                if (token.getChannel() == Token.DEFAULT_CHANNEL) {
                    tokens.add(token);
                }
            }
            return tokens;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int type(List<Token> t, int i) {
        return i >= 0 && i < t.size() ? t.get(i).getType() : Token.INVALID_TYPE;
    }

    private static boolean is(List<Token> t, int i, String word) {
        return i >= 0 && i < t.size() && t.get(i).getText() != null
                && t.get(i).getText().toUpperCase(Locale.ROOT).equals(word);
    }

    private static boolean isOneOf(int type, int... types) {
        for (int candidate : types) {
            if (type == candidate) {
                return true;
            }
        }
        return false;
    }

    private static boolean startOfStatement(List<Token> t, int i) {
        return i == 0 || type(t, i - 1) == SparkSqlBaseLexer.SEMICOLON;
    }

    private static boolean isDollar(List<Token> t, int i) {
        return type(t, i) == SparkSqlBaseLexer.UNRECOGNIZED && "$".equals(t.get(i).getText());
    }

    private static boolean isUnquoted(List<Token> t, int i, String word) {
        // the word is an IDENTIFIER, or a keyword of the 3.5 grammar that is allowed as a name (CURRENT_TIME)
        return type(t, i) != SparkSqlBaseLexer.BACKQUOTED_IDENTIFIER && is(t, i, word)
                && type(t, i - 1) != SparkSqlBaseLexer.DOT;
    }

    private static boolean isTypeName(List<Token> t, int i, String word) {
        return is(t, i, word) && (type(t, i - 1) == SparkSqlBaseLexer.AS
                || type(t, i - 1) == SparkSqlBaseLexer.DOUBLE_COLON);
    }

    /**
     * An unquoted word that follows something that ends a relation or an expression and is followed by something
     * that starts one, i.e. it is in the place of a clause keyword.
     */
    private static boolean softKeywordAfterRelation(List<Token> t, int i, String word) {
        if (!isUnquoted(t, i, word) || i == 0 || i + 1 >= t.size()) {
            return false;
        }
        return !isOneOf(type(t, i - 1), SparkSqlBaseLexer.AS, SparkSqlBaseLexer.COMMA, SparkSqlBaseLexer.LEFT_PAREN,
                SparkSqlBaseLexer.SELECT, SparkSqlBaseLexer.SEMICOLON)
                && !isOneOf(type(t, i + 1), SparkSqlBaseLexer.COMMA, SparkSqlBaseLexer.RIGHT_PAREN,
                SparkSqlBaseLexer.SEMICOLON);
    }
}
