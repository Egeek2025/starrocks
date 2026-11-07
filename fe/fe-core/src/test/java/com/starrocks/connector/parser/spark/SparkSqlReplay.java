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

import com.starrocks.qe.SessionVariable;
import com.starrocks.sql.ast.ParsedDialect;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.common.StarRocksPlannerException;
import com.starrocks.sql.parser.SqlParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Parses a corpus of SQL statements with the Spark dialect and reports, per statement, which parser handled it.
 *
 * <p>This answers the release question "how much of our production SQL does the dialect actually translate". Run it
 * with a file that holds one statement per line (blank lines and lines starting with {@code --} or {@code #} are
 * skipped):
 *
 * <pre>
 * java -cp &lt;test classpath&gt; com.starrocks.connector.parser.spark.SparkSqlReplay path/to/statements.sql
 * </pre>
 *
 * <p>Parsing only: no metadata is resolved, so a statement that reaches the Spark parser is reported as translated
 * even if a later analysis would reject its functions or tables.
 */
public final class SparkSqlReplay {
    /**
     * What happened to one statement.
     */
    public enum Outcome {
        /** parsed by the Spark grammar and translated to a StarRocks statement */
        TRANSLATED,
        /** the Spark dialect could not handle it and the StarRocks parser accepted it */
        DOWNGRADED,
        /** neither parser could handle it, or the dialect rejected it with a reason */
        REJECTED,
        /** an unexpected error while parsing */
        ERROR
    }

    /**
     * The outcome of one statement, with the reason for a rejection or an error.
     */
    public static final class Result {
        private final String sql;
        private final Outcome outcome;
        private final String detail;

        Result(String sql, Outcome outcome, String detail) {
            this.sql = sql;
            this.outcome = outcome;
            this.detail = detail;
        }

        public String getSql() {
            return sql;
        }

        public Outcome getOutcome() {
            return outcome;
        }

        public String getDetail() {
            return detail;
        }
    }

    private SparkSqlReplay() {
    }

    public static Result classify(String sql, SessionVariable sessionVariable) {
        try {
            List<StatementBase> statements = SqlParser.parse(sql, sessionVariable);
            if (statements.isEmpty()) {
                return new Result(sql, Outcome.ERROR, "no statement");
            }
            ParsedDialect dialect = statements.get(0).getParsedDialect();
            return new Result(sql, dialect == ParsedDialect.SPARK ? Outcome.TRANSLATED : Outcome.DOWNGRADED,
                    dialect.name());
        } catch (SparkUnsupportedException e) {
            return new Result(sql, Outcome.REJECTED, e.getMessage());
        } catch (StarRocksPlannerException e) {
            return new Result(sql, Outcome.REJECTED, e.getMessage());
        } catch (RuntimeException e) {
            return new Result(sql, Outcome.ERROR, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    public static List<Result> replay(List<String> lines, SessionVariable sessionVariable) {
        List<Result> results = new ArrayList<>(lines.size());
        for (String line : lines) {
            String sql = line.trim();
            if (sql.isEmpty() || sql.startsWith("--") || sql.startsWith("#")) {
                continue;
            }
            results.add(classify(sql, sessionVariable));
        }
        return results;
    }

    public static Map<Outcome, Integer> summarize(List<Result> results) {
        Map<Outcome, Integer> counts = new EnumMap<>(Outcome.class);
        for (Outcome outcome : Outcome.values()) {
            counts.put(outcome, 0);
        }
        for (Result result : results) {
            counts.merge(result.getOutcome(), 1, Integer::sum);
        }
        return counts;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("usage: SparkSqlReplay <file with one statement per line>");
            System.exit(2);
        }
        SessionVariable sessionVariable = new SessionVariable();
        sessionVariable.setSqlDialect("spark");
        sessionVariable.setEnableDialectDowngrade(true);

        List<Result> results = replay(Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8), sessionVariable);
        for (Result result : results) {
            System.out.println(result.getOutcome() + "\t" + result.getSql()
                    + (result.getDetail() == null ? "" : "\t" + result.getDetail()));
        }
        System.out.println();
        int total = results.size();
        for (Map.Entry<Outcome, Integer> entry : summarize(results).entrySet()) {
            System.out.printf("%-10s %5d  %5.1f%%%n", entry.getKey(), entry.getValue(),
                    total == 0 ? 0.0 : 100.0 * entry.getValue() / total);
        }
        System.out.println("total      " + total);
    }
}
