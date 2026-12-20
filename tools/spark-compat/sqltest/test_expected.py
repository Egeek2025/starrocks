#!/usr/bin/env python3
"""Tests for the replay expected-file format and the --check/--update-expected/--prune-expected logic.

Run with: python3 -m unittest test_expected -v   (from tools/spark-compat/sqltest)
The samples reproduce real records of b31-assess/full-s35.jsonl.gz (batch 30 release gate, audit-b27 section 2).
"""
import os
import tempfile
import unittest

import expected


def record(file="array", idx=0, query="select 1", category="match", kind=None, spark=None,
           sr=None, reason=None):
    r = {"file": file, "idx": idx, "query": query, "category": category}
    if kind is not None:
        r["kind"] = kind
    if spark is not None:
        r["spark"] = spark
    if sr is not None:
        r["sr"] = sr
    if reason is not None:
        r["reason"] = reason
    return r


def expected_row(obs, category, kind=None, reason="reason", spark=None, sr=None):
    row = dict(obs)
    row["category"] = category
    row["kind"] = obs["kind"] if kind is None else kind
    row["reason"] = reason
    if spark is not None:
        row["spark"] = spark
    if sr is not None:
        row["sr"] = sr
    return row


def rows_for(records, category="match", reason="matches Spark"):
    return [expected_row(o, category, reason=reason) for o in expected.observed_rows(records)]


class ExpectedFormatTest(unittest.TestCase):
    def test_sha1IsTwelveHexChars(self):
        self.assertEqual(12, len(expected.sha1_12("select 1")))
        self.assertRegex(expected.sha1_12("select 1"), r"^[0-9a-f]{12}$")

    def testSummariesHaveNoTabsOrNewlines(self):
        rec = record(spark=["a\tb", "c\nd"], sr=["x\ty\nz"])
        row = expected.observed_rows([rec])[0]
        for field in ("spark", "sr"):
            self.assertNotIn("\t", row[field])
            self.assertNotIn("\n", row[field])

    def testRoundTrip(self):
        records = [
            record(query="select 1", spark=["1"], sr=["1"]),
            record(idx=1, query="select 'a\tb'", spark=["ERROR DATATYPE_MISMATCH"], sr="ERROR x"),
        ]
        rows = rows_for(records)
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "s35.tsv")
            expected.write_expected(path, rows)
            back = expected.load_expected(path)
        self.assertEqual(len(rows), len(back))
        for a, b in zip(rows, back):
            for col in expected.COLUMNS:
                self.assertEqual(a[col], b[col], col)

    def testDuplicateQueryUsesOccurrenceInKey(self):
        q = "select array_insert(array(1, 3, 4), -2, 2)"  # repeated in Spark array.sql.out
        records = [record(idx=42, query=q, category="unsupported", spark=["ERROR X"], sr="ERROR not supported"),
                   record(idx=51, query=q, category="unsupported", spark=["ERROR X"], sr="ERROR not supported")]
        rows = expected.observed_rows(records)
        self.assertEqual([1, 2], [r["occ"] for r in rows])
        self.assertEqual(rows[0]["sha1"], rows[1]["sha1"])
        self.assertNotEqual(expected.row_key(rows[0]), expected.row_key(rows[1]))

    def testGoldenSummaryChangesDetectsDrift(self):
        a = record(query="select 1", spark=["1"], sr=["1"])
        b = record(query="select 1", spark=["2"], sr=["1"])
        self.assertNotEqual(expected.spark_summary(a), expected.spark_summary(b))


class CheckTest(unittest.TestCase):
    def check(self, got, exp):
        return expected.check_results(got, exp)

    def testPassWhenEverythingMatches(self):
        got = [record(spark=["1"], sr=["1"])]
        res = self.check(got, rows_for(got))
        self.assertEqual("PASS", res["result"])
        self.assertEqual([], res["fail"])
        self.assertEqual([], res["stale"])
        self.assertEqual([], res["drift"])

    def testFailWhenMatchBecomesMismatch(self):
        base = [record(spark=["1"], sr=["1"])]
        exp = rows_for(base)
        got = [record(category="mismatch", kind="rows differ", spark=["1"], sr=["2"])]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        self.assertEqual(1, len(res["fail"]))
        self.assertEqual([], res["stale"])

    def testFailWhenMismatchKindChanges(self):
        base = [record(category="mismatch", kind="rows differ", spark=["1"], sr=["2"])]
        exp = [expected_row(expected.observed_rows(base)[0], "open:P0", reason="P0")]
        got = [record(category="mismatch", kind="error class differs", spark=["1"], sr="ERROR X")]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        self.assertEqual(1, len(res["fail"]))

    def testStaleWhenExpectedMismatchBecomesMatch(self):
        base = [record(category="mismatch", kind="rows differ", spark=["1"], sr=["2"])]
        exp = [expected_row(expected.observed_rows(base)[0], "open:P0", reason="P0")]
        got = [record(category="match", spark=["1"], sr=["1"])]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        self.assertEqual(1, len(res["stale"]))
        self.assertEqual([], res["fail"])

    def testDriftWhenGoldenOutputChanges(self):
        base = [record(spark=["1"], sr=["1"])]
        exp = rows_for(base)
        got = [record(spark=["2"], sr=["2"])]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        self.assertEqual(1, len(res["drift"]))
        self.assertEqual([], res["fail"])
        self.assertEqual([], res["stale"])

    def testDriftWhenNewStatementAppears(self):
        base = [record(query="select 1", spark=["1"], sr=["1"])]
        exp = rows_for(base)
        got = base + [record(idx=1, query="select 2", spark=["2"], sr=["2"])]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        self.assertEqual(1, len(res["drift"]))

    def testDriftWhenExpectedStatementDisappears(self):
        base = [record(query="select 1", spark=["1"], sr=["1"])]
        exp = rows_for(base)
        got = [record(idx=1, query="select 2", spark=["2"], sr=["2"])]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        # missing old key and new key are both reported
        self.assertEqual(2, len(res["drift"]))

    def testDuplicateOccurrenceIsCheckedIndependently(self):
        q = "select array_insert(array(1, 3, 4), -2, 2)"
        base = [record(idx=42, query=q, category="unsupported", spark=[], sr="ERROR not supported"),
                record(idx=51, query=q, category="unsupported", spark=[], sr="ERROR not supported")]
        exp = rows_for(base, category="unsupported:docs")
        got = [base[0], record(idx=51, query=q, category="match", spark=[], sr=[])]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        self.assertEqual(1, len(res["stale"]))

    def testKnownErrorClassMatchesMismatchKind(self):
        base = [record(query="select array_size(map('a', 1))", category="mismatch",
                       kind="error class differs", spark="ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE",
                       sr="ERROR something else")]
        exp = [expected_row(expected.observed_rows(base)[0], "known:error-class", reason="error class differs")]
        res = self.check(base, exp)
        self.assertEqual("PASS", res["result"])

    def testOosIsIgnored(self):
        base = [record(file="udf/udf-count", query="select myudf()", spark=["1"], sr=["1"])]
        exp = [expected_row(expected.observed_rows(base)[0], "oos:udf", reason="out of scope")]
        got = [record(file="udf/udf-count", query="select myudf()", category="unsupported",
                      spark=["1"], sr="ERROR not supported")]
        res = self.check(got, exp)
        self.assertEqual("PASS", res["result"])
        self.assertEqual(1, res["oos"])

    def testFilesSubsetIgnoresOtherExpectedRows(self):
        a = record(file="a", query="select 1", spark=["1"], sr=["1"])
        b = record(file="b", query="select 2", spark=["2"], sr=["2"])
        exp = rows_for([a, b])
        res = expected.check_results([a], exp, selected_files={"a"})
        self.assertEqual("PASS", res["result"])

    def testTodoCategoryIsRejected(self):
        got = [record(spark=["1"], sr=["1"])]
        exp = [expected_row(expected.observed_rows(got)[0], "todo", reason="todo")]
        res = self.check(got, exp)
        self.assertEqual("FAIL", res["result"])
        errors = expected.validate_expected(exp)
        self.assertTrue(any("todo" in e for e in errors))
    def testKnownCtasTypeCoversMismatchAndSkipped(self):
        m = [record(query="CREATE TABLE conditional_t USING PARQUET AS SELECT 1d", category="mismatch",
                    kind="raises where Spark returns rows", spark=["1"], sr="ERROR Insert has filtered data")]
        exp = [expected_row(expected.observed_rows(m)[0], "known:ctas-type", reason="native CTAS")]
        self.assertEqual("PASS", expected.check_results(m, exp)["result"])
        sk = [record(query="select * from conditional_t", category="skipped",
                     reason="depends on a failed setup statement", spark=["1"], sr="ERROR Unknown table")]
        exp2 = [expected_row(expected.observed_rows(sk)[0], "known:ctas-type", reason="native CTAS")]
        self.assertEqual("PASS", expected.check_results(sk, exp2)["result"])

    def testKnownLegacyIntervalDisplayCoversUnsupported(self):
        rec = record(query="SELECT date 'yesterday' - date 'today'", category="unsupported",
                     spark=["-1 days"], sr="ERROR Getting analyzing error. Detail message: Spark interval result is not supported yet")
        exp = [expected_row(expected.observed_rows([rec])[0], "known:legacy-interval-display", reason="legacy interval")]
        self.assertEqual("PASS", expected.check_results([rec], exp)["result"])

    def testKnownAfterUnsupportedConfAcceptsAnyResult(self):
        for rec in (
            record(query="select 1", category="mismatch", kind="rows differ", spark=["1"], sr=["2"]),
            record(query="select 1", category="match", spark=["1"], sr=["1"]),
            record(query="select 1", category="unsupported", spark=["1"], sr="ERROR not supported"),
        ):
            exp = [expected_row(expected.observed_rows([rec])[0], "known:after-unsupported-conf", reason="after SET")]
            self.assertEqual("PASS", expected.check_results([rec], exp)["result"])

    def testUnsupportedDocsWithMismatchKindMatches(self):
        got = [record(query="SELECT val, sum(v) OVER (ORDER BY val RANGE BETWEEN 1 PRECEDING AND 1 FOLLOWING)",
                      category="mismatch", kind="raises where Spark returns rows", spark=["1"],
                      sr="ERROR Getting analyzing error. Detail message: RANGE is only supported ...")]
        exp = [expected_row(expected.observed_rows(got)[0], "unsupported:docs-unsupported", reason="docs")]
        res = expected.check_results(got, exp)
        self.assertEqual("PASS", res["result"])

    def testToolNondeterministicLimitAcceptsAnyResult(self):
        for rec in (
            record(query="SELECT * FROM t WHERE a IN (SELECT a FROM s) LIMIT 2", category="match", spark=["1"], sr=["1"]),
            record(query="SELECT * FROM t WHERE a IN (SELECT a FROM s) LIMIT 2", category="mismatch",
                   kind="rows differ", spark=["1"], sr=["2"]),
        ):
            exp = [expected_row(expected.observed_rows([rec])[0], "tool:nondeterministic-limit", reason="limit")]
            self.assertEqual("PASS", expected.check_results([rec], exp)["result"])

    def testToolNondeterministicWindowOrderAcceptsAnyResult(self):
        rec = record(query="SELECT sum(val) OVER (ORDER BY val_long ROWS BETWEEN 1 PRECEDING AND 1 FOLLOWING)",
                     category="match", spark=["1"], sr=["1"])
        exp = [expected_row(expected.observed_rows([rec])[0], "tool:nondeterministic-window-order", reason="ties")]
        self.assertEqual("PASS", expected.check_results([rec], exp)["result"])


class BlockedCategoryTest(unittest.TestCase):
    def testBlockedSkippedRowMatches(self):
        got = [record(query="select * from v", category="skipped", reason="depends on a failed setup statement",
                      spark=["1"], sr="ERROR Unknown table 'v'")]
        exp = [expected_row(expected.observed_rows(got)[0], "blocked:f:1", reason="blocked by f:1")]
        res = expected.check_results(got, exp)
        self.assertEqual("PASS", res["result"])

    def testBlockedMismatchRowMatches(self):
        got = [record(query="select * from t", category="mismatch", kind="rows differ", spark=["1"], sr=[])]
        exp = [expected_row(expected.observed_rows(got)[0], "blocked:f:1", reason="blocked by f:1")]
        res = expected.check_results(got, exp)
        self.assertEqual("PASS", res["result"])
        self.assertEqual([], expected.validate_expected(exp))


class UpdatePruneTest(unittest.TestCase):
    def testUpdateOnlyAppendsNewStatementsAsTodo(self):
        old = [record(query="select 1", spark=["1"], sr=["1"])]
        exp = rows_for(old)
        new = old + [record(idx=1, query="select 2", spark=["2"], sr=["2"])]
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "e.tsv")
            expected.write_expected(path, exp)
            n = expected.update_expected_file(path, new)
            rows = expected.load_expected(path)
        self.assertEqual(1, n)
        self.assertEqual(2, len(rows))
        self.assertEqual("match", rows[0]["category"])
        self.assertEqual("todo", rows[1]["category"])
        self.assertEqual("todo", rows[1]["reason"])
        self.assertEqual(expected.sha1_12("select 2"), rows[1]["sha1"])

    def testPruneRemovesMissingKeysAndKeepsOthers(self):
        a = record(file="a", query="select 1", spark=["1"], sr=["1"])
        b = record(file="b", query="select 2", spark=["2"], sr=["2"])
        exp = rows_for([a, b])
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "e.tsv")
            expected.write_expected(path, exp)
            n = expected.prune_expected_file(path, [a])
            rows = expected.load_expected(path)
        self.assertEqual(1, n)
        self.assertEqual(["a"], [r["file"] for r in rows])


class ReplayToolTest(unittest.TestCase):
    def testParseGoldenKeepsRawCarriageReturnAndNewline(self):
        import replay
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "x.sql.out")
            with open(path, "wb") as f:
                f.write(b"-- !query\nselect 'a\\r\\nb' as s\n-- !query schema\nstruct<s:string>\n"
                        b"-- !query output\na\rb\nc\n")
            blocks = replay.parse_golden(path)
        self.assertEqual(1, len(blocks))
        self.assertEqual(["a\rb", "c"], blocks[0]["output"])

    def testRawOutputMatchesMultilineString(self):
        import replay
        self.assertTrue(replay.same_raw_output(["a\r", "b"], ["a\\r\\nb"]))
        self.assertFalse(replay.same_raw_output(["a\r", "b"], ["a\\r\\nd"]))

    def testTerminalStatementPutsSemicolonOnNewLine(self):
        import replay
        self.assertEqual("select 1 -- c\n;", replay.terminate_statement("select 1 -- c"))
        self.assertEqual("select 1\n;", replay.terminate_statement("select 1;"))

    def testResultLinesKeepEmptyStringRow(self):
        import replay
        self.assertEqual([""], replay.result_lines([""]))
        self.assertEqual(["a", "", "b"], replay.result_lines(["a", "", "b"]))

    def testOrderKeysAndSegmentsWithinEqualKeys(self):
        import replay
        schema = "struct<a:string,b:string,c:int>"
        self.assertEqual([0, 2], replay.order_by_indices("select * from t order by a nulls last, c desc", schema))
        self.assertIsNone(replay.order_by_indices("select a from t order by b + 1", schema))
        spark = ["x\t1\t5", "x\t2\t5", "y\t1\t6"]
        sr = ["x\t2\t5", "x\t1\t5", "y\t1\t6"]
        types = ["string", "string", "int"]
        self.assertTrue(replay.same_ordered_segments(spark, sr, types, [0, 2]))
        bad = ["x\t1\t6", "x\t2\t5", "y\t1\t6"]
        self.assertFalse(replay.same_ordered_segments(spark, bad, types, [0, 2]))

    def testRewriteFirstColumnFloatDoubleMapArray(self):
        import replay
        tables = {}
        for ddl, table, first_type in (
            ("CREATE TABLE FLOAT8_TBL(f1 double) USING parquet", "FLOAT8_TBL", "double"),
            ("CREATE TABLE t (a float, b int) USING parquet", "t", "float"),
            ("create table x(xm map<int, int>, x2 int) using parquet", "x", "map<int, int>"),
            ("CREATE TABLE y(arr ARRAY<INT>) USING PARQUET", "y", "ARRAY<INT>"),
        ):
            out, changed = replay.rewrite(ddl, "1", tables)
            self.assertTrue(changed, ddl)
            self.assertIn("__replay_id BIGINT", out)
            self.assertIn(table + "__replay_base", out)
            self.assertIn("CREATE VIEW " + table + " AS SELECT", out)
            self.assertNotIn("__replay_id", out.split("CREATE VIEW ")[1])
            self.assertIn(first_type, out)
        out, changed = replay.rewrite("CREATE TABLE ok(a INT, b DOUBLE) USING parquet", "1", {})
        self.assertNotIn("__replay_id", out)
        self.assertNotIn("CREATE VIEW", out)

    def testRewriteInsertIntoReplayedTablePrependsId(self):
        import replay
        tables = {}
        replay.rewrite("create table x(xm map<int, int>, x2 int) using parquet", "1", tables)
        out, changed = replay.rewrite("insert into x values (map(1, 2), 3), (map(1, 4), 5)", "1", tables)
        self.assertTrue(changed)
        self.assertIn("x__replay_base", out)
        self.assertIn("(0, map(1, 2), 3)", out)
        self.assertIn("(0, map(1, 4), 5)", out)
        out, changed = replay.rewrite("INSERT INTO x (xm, x2) VALUES (map(1, 2), 3)", "1", tables)
        self.assertTrue(changed)
        self.assertIn("(__replay_id, xm, x2)", out)
        self.assertIn("(0, map(1, 2), 3)", out)

    def testRewriteTemporaryViewSetsAllowAutoGeneratedAlias(self):
        import replay
        out, changed = replay.rewrite(
            "CREATE TEMPORARY VIEW null_view(a, b) AS SELECT CAST(null AS int), CAST(null as int)", "1")
        self.assertTrue(changed)
        self.assertIn("set spark_allow_auto_generated_alias_for_view = true", out)
        self.assertIn("CREATE VIEW null_view(a, b) AS SELECT", out)
        self.assertIn("set spark_allow_auto_generated_alias_for_view = false", out)

    def testRealAssessSamplePassesCheck(self):
        import gzip
        import json
        from pathlib import Path
        root = Path(__file__).resolve().parents[3]
        path = root / "handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/b31-assess/full-s35.jsonl.gz"
        if not path.exists():
            self.skipTest("b31-assess not available")
        records = []
        with gzip.open(path, "rt", encoding="utf-8") as f:
            for i, line in enumerate(f):
                if i >= 300:
                    break
                records.append(json.loads(line))
        exp = []
        for obs in expected.observed_rows(records):
            raw = next(r for r in records if r["file"] == obs["file"] and r["idx"] == obs["idx"])
            cat, kind = raw["category"], obs["kind"]
            if cat == "match":
                label = "match"
            elif cat == "unsupported":
                label = "unsupported:docs"
            elif cat == "skipped":
                label = "tool:skip"
            elif kind == "error class differs":
                label = "known:error-class"
            elif kind == "rows differ":
                label = "open:P0"
            elif kind == "row order":
                label = "open:P0"
            elif kind == "runs where Spark raises":
                label = "open:P1"
            else:
                label = "open:P2"
            row = dict(obs)
            row.update(category=label, reason="test")
            exp.append(row)
        res = expected.check_results(records, exp)
        self.assertEqual("PASS", res["result"])


if __name__ == "__main__":
    unittest.main()
