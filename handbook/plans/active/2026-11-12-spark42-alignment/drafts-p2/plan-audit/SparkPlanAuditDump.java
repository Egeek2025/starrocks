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

package com.starrocks.sql.plan;

import com.starrocks.qe.SessionVariable;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

/**
 * Plan audit harness (not a regression test, never committed): dumps the COSTS explain of every spark-sql-perf
 * TPC-DS query in three sessions (native, Spark 3.5 LEGACY, Spark 4.2 ANSI) with the TPC-DS 1T mock statistics.
 * Copied into fe-core/src/test/java/com/starrocks/sql/plan by run-ut-dump.sh and removed afterwards.
 * -Dplan.audit.sql=<dir of q*.sql> -Dplan.audit.out=<output dir>
 */
public class SparkPlanAuditDump extends TPCDS1TTestBase {

    @Test
    public void dump() throws Exception {
        Path sqlDir = Paths.get(System.getProperty("plan.audit.sql"));
        Path out = Paths.get(System.getProperty("plan.audit.out"));
        String[] modes = {"native", "legacy", "ansi"};
        for (String m : modes) {
            Files.createDirectories(out.resolve(m));
        }
        File[] files = sqlDir.toFile().listFiles((d, n) -> n.startsWith("q") && n.endsWith(".sql"));
        Arrays.sort(files);
        SessionVariable sv = connectContext.getSessionVariable();
        for (File f : files) {
            String sql = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^--.*$", "").trim();
            if (sql.endsWith(";")) {
                sql = sql.substring(0, sql.length() - 1);
            }
            String q = f.getName().replace(".sql", "");
            for (String m : modes) {
                String text;
                try {
                    if (m.equals("native")) {
                        sv.setSqlDialect("StarRocks");
                    } else if (m.equals("legacy")) {
                        sv.setSqlDialect("spark");
                        sv.setSparkVersion("3.5");
                        sv.setSparkAnsiEnabled(false);
                    } else {
                        sv.setSqlDialect("spark");
                        sv.setSparkVersion("4.2");
                        sv.setSparkAnsiEnabled(true);
                    }
                    text = getCostExplain(sql);
                } catch (Throwable t) {
                    text = "ERROR: " + t;
                } finally {
                    sv.setSqlDialect("StarRocks");
                }
                Files.write(out.resolve(m).resolve(q + ".txt"), text.getBytes(StandardCharsets.UTF_8));
            }
        }
    }
}
