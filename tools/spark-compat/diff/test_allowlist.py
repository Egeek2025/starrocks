#!/usr/bin/env python3
"""Tests for the strict differential allowlist.

Run with: python3 -m unittest test_allowlist -v
"""
import csv
import json
import tempfile
import unittest
from pathlib import Path

import run as harness


def probe(tag, group="strings"):
    return {"group": group, "tag": tag, "sql": "SELECT 1", "sr_only": False}


def record(rows=None, error=None, schema=None):
    out = {}
    if error is not None:
        out["error"] = error
    else:
        out["rows"] = rows if rows is not None else [["1"]]
    if schema is not None:
        out["schema"] = schema
    return out


def entry(tag, policy="LEGACY", side="sr", spark_expected=None,
          sr_expected=None, reason="known difference"):
    return {
        "probe": tag,
        "policy": policy,
        "side": side,
        "reason": reason,
        "spark_expected": spark_expected,
        "sr_expected": sr_expected,
    }


def report_for(spark, sr, allowlist, policy="LEGACY"):
    return harness.build_report(
        [probe("p1")], [policy], {policy: {"p1": spark}}, {"p1": sr}, {},
        allowlist)


class AllowlistStrictnessTest(unittest.TestCase):
    def testMatchingRecordedValuesAreAllowlisted(self):
        spark = record([["1"]])
        sr = record([["2"]])
        report = report_for(
            spark, sr,
            [entry("p1", spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["2"]]})])
        result = report["groups"]["LEGACY"]
        self.assertEqual(1, result["stats"]["strings"]["allowlisted"])
        self.assertEqual([], result["failures"])

    def testChangedValuesAreAFailure(self):
        spark = record([["1"]])
        sr = record([["3"]])
        report = report_for(
            spark, sr,
            [entry("p1", spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["2"]]})])
        result = report["groups"]["LEGACY"]
        self.assertEqual(0, result["stats"]["strings"]["allowlisted"])
        self.assertEqual(1, len(result["failures"]))
        self.assertEqual("allowlist", result["failures"][0]["side"])

    def testStaleEntryIsAFailure(self):
        spark = record([["1"]])
        sr = record([["1"]])
        report = report_for(
            spark, sr,
            [entry("p1", spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["1"]]})])
        result = report["groups"]["LEGACY"]
        self.assertEqual(1, result["stats"]["strings"]["fail"])
        self.assertEqual("stale", result["failures"][0]["side"])

    def testEntryWithoutRecordedValuesIsAFailure(self):
        spark = record([["1"]])
        sr = record([["2"]])
        report = report_for(spark, sr, [entry("p1")])
        result = report["groups"]["LEGACY"]
        self.assertEqual(0, result["stats"]["strings"]["allowlisted"])
        self.assertEqual(1, len(result["failures"]))

    def testBothErrorProbeMakesTheEntryStale(self):
        spark = record(error="boom")
        sr = record(error="boom")
        report = report_for(
            spark, sr,
            [entry("p1", spark_expected={"error": "boom"},
                   sr_expected={"error": "boom"})])
        result = report["groups"]["LEGACY"]
        self.assertEqual("stale", result["failures"][0]["side"])

    def testEntryForAnotherPolicyDoesNotApply(self):
        spark = record([["1"]])
        sr = record([["1"]])
        report = report_for(
            spark, sr,
            [entry("p1", policy="CORRECTED",
                   spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["1"]]})])
        result = report["groups"]["LEGACY"]
        self.assertEqual([], result["failures"])


class AllowlistFileTest(unittest.TestCase):
    def testExpectedValuesRoundTripThroughCsv(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        with tmp.open("w", encoding="utf-8", newline="") as handle:
            writer = csv.writer(handle)
            writer.writerow([*harness.ALLOWLIST_HEADER])
            writer.writerow(["p1", "LEGACY", "sr", "why",
                             json.dumps({"rows": [["1"]]}),
                             json.dumps({"error": "no"})])
        entries = harness.load_allowlist(tmp)
        self.assertEqual({"rows": [["1"]]}, entries[0]["spark_expected"])
        self.assertEqual({"error": "no"}, entries[0]["sr_expected"])

    def testHeaderCarriesBothSides(self):
        self.assertEqual(
            ["probe", "policy", "side", "reason",
             "spark_expected", "sr_expected"],
            harness.ALLOWLIST_HEADER)

    def testAppendRecordsBothSideValues(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        written = harness.append_allowlist(tmp, [], [{
            "probe": "p1", "policy": "LEGACY", "side": "sr",
            "reason": "why",
            "spark_expected": {"rows": [["1"]]},
            "sr_expected": {"rows": [["2"]]},
        }])
        self.assertEqual(1, written)
        entries = harness.load_allowlist(tmp)
        self.assertEqual({"rows": [["1"]]}, entries[0]["spark_expected"])
        self.assertEqual({"rows": [["2"]]}, entries[0]["sr_expected"])


if __name__ == "__main__":
    unittest.main()
