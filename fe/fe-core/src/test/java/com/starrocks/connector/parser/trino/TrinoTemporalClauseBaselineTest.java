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

package com.starrocks.connector.parser.trino;

import com.starrocks.sql.analyzer.Analyzer;
import com.starrocks.sql.ast.QueryStatement;
import com.starrocks.sql.ast.SelectRelation;
import com.starrocks.sql.ast.StatementBase;
import com.starrocks.sql.ast.TableRelation;
import com.starrocks.sql.parser.SqlParser;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 batch 5a F18b: the Trino parser sets only the period object of a time travel clause, and the baseline
 * analyzer checks the clause text, so a Trino session does not reject a time travel clause on a native table at the
 * temporal check. The Spark-only extension of the check must not change that. The Spark side is locked by
 * SparkTemporalClauseTest#testNativeTableIsRejectedByTheAnalyzer.
 */
public class TrinoTemporalClauseBaselineTest extends TrinoTestBase {
    @Test
    public void testNativeTableIsNotRejectedAtTheTemporalCheck() {
        String sql = "select * from t0 for version as of 1";
        StatementBase statement = SqlParser.parse(sql, connectContext.getSessionVariable()).get(0);
        TableRelation relation = (TableRelation) ((SelectRelation) ((QueryStatement) statement)
                .getQueryRelation()).getRelation();
        // the precondition of the case: the Trino parser carried the clause as the object only
        Assertions.assertNotNull(relation.getQueryPeriod(), sql);
        Assertions.assertNull(relation.getQueryPeriodString(), sql);
        try {
            Analyzer.analyze(statement, connectContext);
        } catch (Exception e) {
            // whatever else the baseline reports for this statement, it is not the temporal clause check
            Assertions.assertFalse(String.valueOf(e.getMessage()).contains("Unsupported table type for temporal clauses"),
                    e.getMessage());
        }
    }
}
