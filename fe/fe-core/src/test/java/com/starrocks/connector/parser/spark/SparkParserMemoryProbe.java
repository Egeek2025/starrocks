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

import com.starrocks.sql.parser.spark.gen.SparkSqlBaseLexer;
import com.starrocks.sql.parser.spark.gen.SparkSqlBaseParser;

/**
 * Measures the heap retained by the ANTLR automata of the vendored Spark grammar.
 *
 * <p>Runs as its own JVM (see {@link SparkParserMemoryTest}) so that nothing else in the surefire JVM has already
 * loaded the generated classes; a shared JVM would report a delta of zero.
 */
public final class SparkParserMemoryProbe {
    private static final int GC_ROUNDS = 4;
    private static final long GC_PAUSE_MS = 100;

    private SparkParserMemoryProbe() {
    }

    public static void main(String[] args) throws Exception {
        long baseline = usedHeap();
        int lexerStates = SparkSqlBaseLexer._ATN.states.size();
        int lexerDecisions = SparkSqlBaseLexer._ATN.getNumberOfDecisions();
        long afterLexer = usedHeap();
        int parserStates = SparkSqlBaseParser._ATN.states.size();
        int parserDecisions = SparkSqlBaseParser._ATN.getNumberOfDecisions();
        long afterParser = usedHeap();

        System.out.println("ATN|lexerBytes=" + (afterLexer - baseline)
                + "|parserBytes=" + (afterParser - afterLexer)
                + "|totalBytes=" + (afterParser - baseline)
                + "|lexerStates=" + lexerStates
                + "|lexerDecisions=" + lexerDecisions
                + "|parserStates=" + parserStates
                + "|parserDecisions=" + parserDecisions);
    }

    private static long usedHeap() throws InterruptedException {
        for (int i = 0; i < GC_ROUNDS; i++) {
            System.gc();
            Thread.sleep(GC_PAUSE_MS);
        }
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }
}
