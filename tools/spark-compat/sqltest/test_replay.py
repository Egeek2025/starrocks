#!/usr/bin/env python3
"""Tests for replay comparison and PostgresSQL-side tool fixes (batch 31 fix7c/fix9)."""
import gzip
import json
import unittest
from pathlib import Path

import classify
import replay


class ErrorClassTest(unittest.TestCase):
    def testLegacyTempClassIsParsed(self):
        msg = "Expr evaluate meet error: [_LEGACY_ERROR_TEMP_2000] Illegal input for day of week: xx.: BE:11001"
        m = replay.ERROR_CLASS.search(msg)
        self.assertIsNotNone(m)
        self.assertEqual("_LEGACY_ERROR_TEMP_2000", m.group(1))
        self.assertEqual("_LEGACY_ERROR_TEMP_2000", classify._err_class(msg))

    def testDottedClassStillParsed(self):
        msg = "Getting analyzing error. Detail message: [DATATYPE_MISMATCH.RANGE_FRAME_INVALID_TYPE] bad."
        self.assertEqual("DATATYPE_MISMATCH.RANGE_FRAME_INVALID_TYPE",
                         replay.ERROR_CLASS.search(msg).group(1))
        self.assertEqual("DATATYPE_MISMATCH.RANGE_FRAME_INVALID_TYPE", classify._err_class(msg))

    def testMatchingErrorClassBeatsNotSupportedWording(self):
        # listagg:48/49 in replay-b31fix11: the SR error message says "not supported for DOUBLE input"
        # but its error class is the same one Spark raises, so the statement matches.
        msg = ('Getting analyzing error. Detail message: '
               '[INVALID_WITHIN_GROUP_EXPRESSION.MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST] '
               'Invalid function `listagg` with WITHIN GROUP. The function `listagg` with DISTINCT and '
               'WITHIN GROUP (ORDER BY) is not supported for "DOUBLE" input.')
        expected = ("AnalysisException",
                    "INVALID_WITHIN_GROUP_EXPRESSION.MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST")
        self.assertTrue(replay.same_error_class(msg, expected))
        self.assertFalse(replay.is_dialect_rejection(msg))
        rejection = ("Getting analyzing error. Detail message: [UNRESOLVED_ROUTINE] "
                     "Function timestampadd is not supported in the Spark dialect: no StarRocks equivalent yet (skip).")
        self.assertTrue(replay.same_error_class(rejection, ("AnalysisException", "UNRESOLVED_ROUTINE")))
        self.assertTrue(replay.is_dialect_rejection(rejection))
        self.assertFalse(replay.is_unsupported(msg, expected))
        self.assertTrue(replay.is_unsupported(rejection, ("AnalysisException", "UNRESOLVED_ROUTINE")))
        self.assertTrue(replay.is_unsupported("Function f is not supported", None))
        self.assertFalse(replay.is_unsupported("Unknown table 't'", None))

    def testPlannerLimitIsComparedWithSpark(self):
        # exists-joins-and-set-ops and in-set-operations after the batch 32 merge: Spark 3.5 raises an error of its
        # own class, Spark 4.2 returns rows. The old text "Not support the subquery!" was compared as well.
        msg = ("Getting analyzing error. Detail message: Correlated subquery with UNION, INTERSECT or EXCEPT is not "
               "supported: SELECT * FROM emp.")
        spark35 = ("AnalysisException", "UNSUPPORTED_SUBQUERY_EXPRESSION_CATEGORY.CORRELATED_COLUMN_NOT_ALLOWED")
        self.assertFalse(replay.is_unsupported(msg, spark35))
        self.assertFalse(replay.same_error_class(msg, spark35))
        self.assertFalse(replay.is_unsupported(msg, None))


class MapOrderTest(unittest.TestCase):
    """higher-order-functions:28 in replay-b31fix7c: same map values printed in different key order."""

    def testMapKeyOrderIsIgnored(self):
        typ = "map<bigint,bigint>"
        self.assertTrue(replay.same_value("{10:5,12:6,8:4}", "{8:4,10:5,12:6}", typ))
        self.assertFalse(replay.same_value("{10:5,12:6,8:4}", "{8:4,10:6,12:6}", typ))

    def testTransformKeysRowsMatch(self):
        spark = ["{10:5,12:6,8:4}", "{2:1,4:2,6:3}"]
        sr = ["{2:1,4:2,6:3}", "{8:4,10:5,12:6}"]
        self.assertTrue(replay.same_rows(spark, sr, ["map<bigint,bigint>"], ordered=False))


class ToolFixTest(unittest.TestCase):
    """T1-T9 in notes-b31.md N40, with samples from replay-b31fix9."""

    def _sample(self, mode, file, idx):
        root = Path(__file__).resolve().parents[3]
        path = (root / "handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/b31"
                / f"replay-b31fix9/{mode}.jsonl.gz")
        with gzip.open(path, "rt", encoding="utf-8") as f:
            for line in f:
                r = json.loads(line)
                if r["file"] == file and r.get("idx") == idx:
                    return r
        self.fail(f"sample {mode} {file}:{idx} not found")

    def testPostgresSessionAnsiAndLegacyInterval(self):
        self.assertEqual(("3.5", "true", ["spark.sql.legacy.intervalEnabled = true"]),
                         replay.session_settings("s35", "postgreSQL/boolean"))
        self.assertEqual(("3.5", "false", []), replay.session_settings("s35", "array"))
        self.assertEqual(("4.2", "true", ["spark.sql.legacy.intervalEnabled = true"]),
                         replay.session_settings("s42", "postgreSQL/boolean"))
        self.assertEqual(("4.2", "true", []), replay.session_settings("s42a", "array"))

    def testPostgresSuiteUdfsAreSkipped(self):
        db = "sqltest_replay_s42a_postgresql_boolean"
        for file, idx in (("postgreSQL/boolean", 47), ("postgreSQL/boolean", 58), ("postgreSQL/case", 32)):
            q = self._sample("s42a", file, idx)["query"]
            self.assertEqual("Spark test UDF", replay.static_skip(q, db), q)

    def testTrailingSpacesAndBackslashAndHash(self):
        # postgreSQL/strings:107 (golden strips trailing spaces)
        self.assertTrue(replay.same_rows(["hi"], ["hi   "], ["string"], False))
        # postgreSQL/strings:3 (mysql batch mode escapes the backslash, and the value ends in a space)
        self.assertTrue(replay.same_rows([r"\x De Ad Be Ef"], [r"\\x De Ad Be Ef "], ["string"], False))
        # postgreSQL/text:13 (Spark golden has #x placeholders for date parts)
        self.assertTrue(replay.same_rows(["1#x#x#hello#true#false#x-03-09"],
                                         ["1#2#3#hello#true#false#2010-03-09"], ["string"], False))

    def testBlockCommentsAreStrippedPreservingNewlines(self):
        q = self._sample("s42a", "postgreSQL/comments", 5)["query"]
        got = replay.strip_comments(q)
        self.assertNotIn("/*", got)
        self.assertNotIn("--", got)
        self.assertIn("\n", got)
        self.assertIn("'deeply nested example' AS sixth", got)

    def testOptimizerHintsAndUnclosedCommentsAreKept(self):
        hint = "SELECT /*+ IDENTIFIER('BROADCAST')(hint_test) */ * FROM hint_test"
        self.assertEqual(hint, replay.strip_comments(hint))
        q = self._sample("s42a", "comments", 10)["query"]
        self.assertEqual(q, replay.strip_comments(q))

    def testTruncateRewritesReplayBaseTable(self):
        tables = {}
        q1, changed = replay.rewrite("CREATE TABLE FLOAT8_TBL(f1 double) USING parquet", "1", tables)
        self.assertTrue(changed)
        self.assertEqual("FLOAT8_TBL__replay_base", tables["float8_tbl"])
        q2, changed = replay.rewrite("TRUNCATE TABLE FLOAT8_TBL", "1", tables)
        self.assertTrue(changed)
        self.assertIn("TRUNCATE TABLE FLOAT8_TBL__replay_base", q2)

    def testTempViewTestQualifiedStatementsAreNotSkipped(self):
        db = "sqltest_replay_s42a_postgresql_create_view"
        for q in ("CREATE SCHEMA temp_view_test",
                  "CREATE TABLE temp_view_test.base_table (a int, id int) using parquet",
                  "USE temp_view_test",
                  "CREATE VIEW temp_view_test.v2 AS SELECT * FROM base_table",
                  "CREATE VIEW aliased_view_4 AS   select * from temp_view_test.tt1     "
                  "where exists (select 1 from tt1 where temp_view_test.tt1.y1 = tt1.f1)",
                  "DROP SCHEMA temp_view_test CASCADE"):
            self.assertIsNone(replay.static_skip(q, db), q)
        self.assertEqual("qualified name in DDL/DML",
                         replay.static_skip("CREATE TABLE other_db.base_table (a int)", db))
        self.assertEqual("qualified name in DDL/DML",
                         replay.static_skip(self._sample("s42a", "describe", 2)["query"], db))


if __name__ == "__main__":
    unittest.main()
