#!/usr/bin/env python3
"""Tests for expected-file pre-classification and clustering (batch 31 R0 steps 2 and 4)."""
import unittest

import classify


def rec(file, query, category="match", kind=None, spark=None, sr=None, reason=None):
    r = {"file": file, "idx": 0, "query": query, "category": category,
         "spark": [""] if spark is None else spark, "sr": [""] if sr is None else sr}
    if kind is not None:
        r["kind"] = kind
    if reason is not None:
        r["reason"] = reason
    return r


class OosTest(unittest.TestCase):
    def testOutOfScopeFiles(self):
        cases = {
            "udf/udf-count": "udf", "udaf/udaf": "udaf", "udtf/udtf": "udtf",
            "pipe-operators": "pipe-operators", "sql-udf": "sql-udf",
            "sql-udf-name-precedence": "sql-udf", "scripting/randomly_generated_scripts": "scripting",
            "execute-immediate": "execute-immediate", "collations-basic": "collations",
            "variant-field-extractions": "variant", "variant/named-function-arguments": "variant",
            "time": "time", "tuplesketch": "tuplesketch", "thetasketch": "thetasketch",
            "kllquantiles": "kllquantiles", "hll": "hll", "st-functions": "st-functions",
            "sql-session-variables": "sql-session-variables", "cte-recursion": "cte-recursion",
        }
        for name, feature in cases.items():
            self.assertEqual(feature, classify.oos_feature(name), name)
        for name in ("timestamp", "time-bucket", "timezone", "array", "udf_string"):
            self.assertIsNone(classify.oos_feature(name), name)

    def testOosOverridesObservedCategory(self):
        r = rec("udf/udf-count", "select myudf()", category="match")
        row = classify.classify_record(r)
        self.assertEqual("oos:udf", row["category"])
        self.assertTrue(row["reason"])


class CategoryTest(unittest.TestCase):
    def testMatch(self):
        row = classify.classify_record(rec("array", "select 1"))
        self.assertEqual("match", row["category"])

    def testMismatchKinds(self):
        cases = [
            ("rows differ", "open:P0"),
            ("row order", "open:P0"),
            ("runs where Spark raises", "open:P1"),
            ("raises where Spark returns rows", "open:P2"),
            ("error class differs", "known:error-class"),
        ]
        for kind, cat in cases:
            r = rec("array", "select 1", category="mismatch", kind=kind,
                    spark="ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE" if kind == "runs where Spark raises" else [""],
                    sr="ERROR Getting analyzing error. Detail message: bad")
            row = classify.classify_record(r)
            self.assertEqual(cat, row["category"], kind)
            self.assertTrue(row["reason"])

    def testCommandOutputIsKnown(self):
        for q in ("DESC test_change", "describe test_change", "EXPLAIN FORMATTED SELECT 1", "SHOW CREATE TABLE t", "-- c\nSHOW TABLES"):
            r = rec("change-column", q, category="mismatch", kind="rows differ", spark=["a"], sr=["b"])
            row = classify.classify_record(r)
            self.assertEqual("known:command-output", row["category"], q)

    def testStringColumnNumericDisplayIsP0(self):
        r = rec("typeCoercion/native/caseWhenCoercion",
                "SELECT CASE WHEN true THEN cast(1 as float) ELSE cast(2 as string) END FROM t",
                category="mismatch", kind="rows differ", spark=["1.0"], sr=["1"])
        self.assertEqual("open:P0", classify.classify_record(r)["category"])

    def testBlockedSkippedReferencesFailedCreate(self):
        records = [
            rec("f", "create table t(a int)", category="mismatch", kind="raises where Spark returns rows", spark=["x"], sr="ERROR bad"),
            rec("f", "select * from t", category="skipped", reason="depends on a failed setup statement", spark=["1"], sr="ERROR Getting analyzing error. Detail message: Unknown table 'f.t'."),
        ]
        records[1]["idx"] = 1
        rows = classify.classify_records(records)
        self.assertEqual("blocked:f:0", rows[1]["category"])

    def testBlockedRowsDifferByFailedInsert(self):
        records = [
            rec("postgreSQL/int2", "INSERT INTO INT2_TBL VALUES (1)", category="mismatch", kind="raises where Spark returns rows", spark=["x"], sr="ERROR bad"),
            rec("postgreSQL/int2", "SELECT * FROM INT2_TBL", category="mismatch", kind="rows differ", spark=["1"], sr=[]),
        ]
        records[1]["idx"] = 1
        rows = classify.classify_records(records)
        self.assertEqual("blocked:postgreSQL/int2:0", rows[1]["category"])

    def testP2ClusterUsesDetailMessageBody(self):
        a = rec("f", "select 1", category="mismatch", kind="raises where Spark returns rows",
                spark=["1"], sr="ERROR Getting analyzing error from line 1, column 2 to line 1, column 5. Detail message: Column 'x' cannot be resolved.")
        b = rec("f", "select 2", category="mismatch", kind="raises where Spark returns rows",
                spark=["1"], sr="ERROR Getting analyzing error from line 9, column 7 to line 9, column 9. Detail message: Column 'y' cannot be resolved.")
        c = rec("f", "select 3", category="mismatch", kind="raises where Spark returns rows",
                spark=["1"], sr="ERROR Getting analyzing error. Detail message: Unknown table 't'.")
        self.assertEqual(classify.cluster_label(a), classify.cluster_label(b))
        self.assertNotEqual(classify.cluster_label(a), classify.cluster_label(c))

    def testUnsupportedAndSkipped(self):
        u = classify.classify_record(rec("array", "select x", category="unsupported",
                                         spark=["1"], sr="ERROR [UNRESOLVED_ROUTINE] Function foo is not supported"))
        self.assertTrue(u["category"].startswith("unsupported:"))
        s = classify.classify_record(rec("array", "select x", category="skipped",
                                         reason="switches database", spark=["1"], sr=["1"]))
        self.assertEqual("tool:skipped-switches-database", s["category"])
        self.assertEqual("skipped:switches database", s["kind"])

    def testToolCandidateNumericDisplayOnly(self):
        r = rec("typeCoercion/native/caseWhenCoercion", "select 1", category="mismatch",
                kind="rows differ", spark=["1.0"], sr=["1"])
        self.assertTrue(classify.tool_candidate(r))
        row = classify.classify_record(r)
        self.assertEqual("tool:float-or-decimal-display", row["category"])
        pad = rec("charvarchar", "select 'x'", category="mismatch", kind="rows differ",
                  spark=["N  "], sr=["N"])
        self.assertFalse(classify.tool_candidate(pad))
        self.assertEqual("open:P0", classify.classify_record(pad)["category"])

    def testRowKeyUsesOccurrenceForDuplicates(self):
        r1 = rec("array", "select array_insert(array(1, 3, 4), -2, 2)", category="unsupported",
                 sr="ERROR not supported")
        r2 = dict(r1, idx=1)
        rows = classify.classify_records([r1, r2])
        self.assertEqual([1, 2], [r["occ"] for r in rows])


class ClusterTest(unittest.TestCase):
    def testUnsupportedClusterNamesFunction(self):
        r = rec("array", "select sort_array(array('b', 'd'), '1')", category="unsupported",
                spark=["ERROR X"], sr="ERROR Getting analyzing error. Detail message: [UNRESOLVED_ROUTINE] Function sort_array is not supported in the Spark dialect: reason.")
        self.assertIn("sort_array", classify.cluster_label(r))
        r2 = rec("array", "select sort_array(array(1, 2), '1')", category="unsupported",
                 spark=["ERROR X"], sr="ERROR Getting analyzing error. Detail message: [UNRESOLVED_ROUTINE] Function sort_array is not supported in the Spark dialect: other.")
        self.assertEqual(classify.cluster_label(r), classify.cluster_label(r2))

    def testRunWhereSparkRaisesClustersBySparkError(self):
        a = rec("bitwise", "select getbit(11L, -1)", category="mismatch", kind="runs where Spark raises",
                spark="ERROR Invalid bit position: -1 is less than zero", sr=["0"])
        b = rec("bitwise", "select getbit(11L, 64)", category="mismatch", kind="runs where Spark raises",
                spark="ERROR Invalid bit position: 64 is greater than 63", sr=["0"])
        self.assertEqual(classify.cluster_label(a), classify.cluster_label(b))


if __name__ == "__main__":
    unittest.main()
