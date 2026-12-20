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
          sr_expected=None, reason="known difference", version="3.5"):
    return {
        "probe": tag,
        "version": version,
        "policy": policy,
        "side": side,
        "reason": reason,
        "spark_expected": spark_expected,
        "sr_expected": sr_expected,
    }


def report_for(spark, sr, allowlist, policy="LEGACY", version="3.5"):
    return harness.build_report(
        [probe("p1")], [policy], {policy: {"p1": spark}}, {"p1": sr}, {},
        allowlist, version=version)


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
            writer.writerow(["p1", "3.5", "false", "LEGACY", "sr", "why",
                             json.dumps({"rows": [["1"]]}),
                             json.dumps({"error": "no"})])
        entries = harness.load_allowlist(tmp)
        self.assertEqual({"rows": [["1"]]}, entries[0]["spark_expected"])
        self.assertEqual({"error": "no"}, entries[0]["sr_expected"])

    def testHeaderCarriesBothSides(self):
        self.assertEqual(
            ["probe", "version", "ansi", "policy", "side", "reason",
             "spark_expected", "sr_expected"],
            harness.ALLOWLIST_HEADER)

    def testAppendRecordsBothSideValues(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        written = harness.append_allowlist(tmp, [], [{
            "probe": "p1", "version": "4.2", "ansi": "false",
            "policy": "LEGACY", "side": "sr",
            "reason": "why",
            "spark_expected": {"rows": [["1"]]},
            "sr_expected": {"rows": [["2"]]},
        }])
        self.assertEqual(1, written)
        entries = harness.load_allowlist(tmp)
        self.assertEqual({"rows": [["1"]]}, entries[0]["spark_expected"])
        self.assertEqual({"rows": [["2"]]}, entries[0]["sr_expected"])
        self.assertEqual("4.2", entries[0]["version"])


class AllowlistVersionTest(unittest.TestCase):
    """The version column keys an entry to the Spark version it was recorded on."""

    def testEntryForAnotherVersionDoesNotApply(self):
        # Recorded on 3.5; a 4.2 run must neither use it nor call it stale.
        spark = record([["1"]])
        sr = record([["1"]])
        report = report_for(
            spark, sr,
            [entry("p1", version="3.5", spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["2"]]})],
            version="4.2")
        self.assertEqual([], report["groups"]["LEGACY"]["failures"])

    def testEntryForAnotherVersionDoesNotAllowADifference(self):
        spark = record([["1"]])
        sr = record([["2"]])
        report = report_for(
            spark, sr,
            [entry("p1", version="3.5", spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["2"]]})],
            version="4.2")
        result = report["groups"]["LEGACY"]
        self.assertEqual(0, result["stats"]["strings"]["allowlisted"])
        self.assertEqual(1, len(result["failures"]))
        self.assertEqual("sr", result["failures"][0]["side"])

    def testMatchingVersionIsAllowlisted(self):
        spark = record([["1"]])
        sr = record([["2"]])
        report = report_for(
            spark, sr,
            [entry("p1", version="4.2", spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["2"]]})],
            version="4.2")
        result = report["groups"]["LEGACY"]
        self.assertEqual(1, result["stats"]["strings"]["allowlisted"])
        self.assertEqual([], result["failures"])

    def testWildcardVersionAppliesToBoth(self):
        spark = record([["1"]])
        sr = record([["2"]])
        allow = [entry("p1", version="*", spark_expected={"rows": [["1"]]},
                       sr_expected={"rows": [["2"]]})]
        for version in ("3.5", "4.2"):
            report = report_for(spark, sr, allow, version=version)
            result = report["groups"]["LEGACY"]
            self.assertEqual(1, result["stats"]["strings"]["allowlisted"], version)
            self.assertEqual([], result["failures"], version)

    def testWildcardVersionEntryIsStaleWhereSidesAgree(self):
        spark = record([["1"]])
        sr = record([["1"]])
        report = report_for(
            spark, sr,
            [entry("p1", version="*", spark_expected={"rows": [["1"]]},
                   sr_expected={"rows": [["1"]]})],
            version="4.2")
        self.assertEqual("stale",
                         report["groups"]["LEGACY"]["failures"][0]["side"])

    def testMatchesHelperFiltersByVersion(self):
        entries = [entry("p1", version="3.5"), entry("p1", version="4.2"),
                   entry("p1", version="*")]
        got = harness.allowlist_matches(entries, "p1", "LEGACY", None, "4.2")
        self.assertEqual(["4.2", "*"], [e["version"] for e in got])

    def testLoadTreatsEmptyCellAsWildcard(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        tmp.write_text("probe,version,policy,side,reason,spark_expected,sr_expected\n"
                       "p1,,LEGACY,sr,why,,\n", encoding="utf-8")
        self.assertEqual("*", harness.load_allowlist(tmp)[0]["version"])

    def testLoadTreatsMissingColumnAsLegacy35(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        tmp.write_text("probe,policy,side,reason,spark_expected,sr_expected\n"
                       "p1,LEGACY,sr,why,,\n", encoding="utf-8")
        self.assertEqual("3.5", harness.load_allowlist(tmp)[0]["version"])

    def testAppendDoesNotDedupeAcrossVersions(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        base = {"probe": "p1", "policy": "LEGACY", "side": "sr", "reason": "why",
                "spark_expected": {"rows": [["1"]]},
                "sr_expected": {"rows": [["2"]]}}
        written = harness.append_allowlist(tmp, [], [
            {**base, "version": "3.5"}, {**base, "version": "4.2"},
            {**base, "version": "4.2"}])
        self.assertEqual(2, written)
        self.assertEqual(["3.5", "4.2"],
                         [e["version"] for e in harness.load_allowlist(tmp)])


class MigrationTest(unittest.TestCase):
    def testMigrationInsertsVersionAfterProbe(self):
        import migrate_allowlist_version as migrate
        old = ("probe,policy,side,reason,spark_expected,sr_expected\n"
               "p1,LEGACY,sr,\"why, with comma\",\"{\"\"rows\"\": []}\",\n")
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        tmp.write_text(old, encoding="utf-8")
        self.assertTrue(migrate.migrate(tmp))
        text = tmp.read_text(encoding="utf-8")
        self.assertTrue(text.startswith(
            "probe,version,policy,side,reason,spark_expected,sr_expected\n"
            "p1,3.5,LEGACY,sr,"))
        entries = harness.load_allowlist(tmp)
        self.assertEqual("3.5", entries[0]["version"])
        self.assertEqual("why, with comma", entries[0]["reason"])
        self.assertEqual({"rows": []}, entries[0]["spark_expected"])

    def testMigrationIsIdempotent(self):
        import migrate_allowlist_version as migrate
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        tmp.write_text("probe,policy,side,reason,spark_expected,sr_expected\n"
                       "p1,LEGACY,sr,why,,\n", encoding="utf-8")
        self.assertTrue(migrate.migrate(tmp))
        first = tmp.read_text(encoding="utf-8")
        self.assertFalse(migrate.migrate(tmp))
        self.assertEqual(first, tmp.read_text(encoding="utf-8"))

    def testCheckedInAllowlistIsMigrated(self):
        entries = harness.load_allowlist(harness.DIFF_DIR / "allowlist.csv")
        self.assertTrue(entries)
        # 3.5 rows were migrated in place; the 4.2 baseline registers its own known limitations
        self.assertEqual({"3.5", "4.2"}, {e["version"] for e in entries})
        header = (harness.DIFF_DIR / "allowlist.csv").read_text(
            encoding="utf-8").splitlines()[0]
        self.assertEqual(",".join(harness.ALLOWLIST_HEADER), header)


class CliHelpersTest(unittest.TestCase):
    def testResultNamesKeepLegacyNamesFor35(self):
        self.assertEqual("spark_LEGACY.jsonl",
                         harness.spark_result_name("3.5", "LEGACY"))
        self.assertEqual("starrocks.jsonl", harness.sr_result_name("3.5"))
        self.assertEqual("spark_4.2_LEGACY.jsonl",
                         harness.spark_result_name("4.2", "LEGACY"))
        self.assertEqual("starrocks_4.2.jsonl", harness.sr_result_name("4.2"))

    def testPreconnectSetsSparkVersion(self):
        self.assertIn("SET spark_version='4.2';", harness.preconnect_for("4.2"))
        self.assertIn("SET spark_version='3.5';", harness.preconnect_for("3.5"))
        self.assertIn("SET sql_dialect='spark';", harness.preconnect_for("4.2"))

    def testSparkProfile(self):
        p42 = harness.spark_profile("4.2", None, None)
        self.assertEqual("/opt/cluster/spark/oss-4.2.0", p42["home"])
        self.assertEqual("/usr/java/jdk-21.0.9", p42["java_home"])
        self.assertTrue(p42["jar"].startswith("spark-sql_2.13-4.2"))
        p35 = harness.spark_profile("3.5", None, None)
        self.assertIsNone(p35["home"])           # classpath still comes from maven
        self.assertIsNone(p35["java_home"])      # java/javac from PATH, as before
        self.assertEqual("spark-sql_2.12-3.5.2.jar", p35["jar"])
        custom = harness.spark_profile("4.2", "/x/spark", "/x/jdk")
        self.assertEqual(("/x/spark", "/x/jdk"),
                         (custom["home"], custom["java_home"]))
        with self.assertRaises(harness.HarnessError):
            harness.spark_profile("9.9", None, None)

    def testOnlyAcceptsGlobs(self):
        groups = harness.discover_probes("date_*")
        self.assertEqual({"date_format_matrix", "date_parse_matrix"},
                         {g["group"] for g in groups})
        with self.assertRaises(harness.HarnessError):
            harness.discover_probes("no_such_group_*")
        # exact names (the old behaviour) still work
        self.assertEqual(["json"], [g["group"] for g in harness.discover_probes("json")])


if __name__ == "__main__":
    unittest.main()


class AnsiDimensionTest(unittest.TestCase):
    """The ansi column keys an entry to the ANSI mode it was recorded in."""

    def _entry(self, **kwargs):
        entry = {"probe": "p1", "version": "3.5", "ansi": "false",
                 "policy": "LEGACY", "side": "sr", "reason": "why",
                 "spark_expected": None, "sr_expected": None}
        entry.update(kwargs)
        return entry

    def testEntryForAnotherAnsiModeDoesNotApply(self):
        entries = [self._entry()]
        self.assertTrue(harness.allowlist_matches(
            entries, "p1", "LEGACY", "sr", "3.5", "false"))
        self.assertFalse(harness.allowlist_matches(
            entries, "p1", "LEGACY", "sr", "3.5", "true"))

    def testStarAnsiMatchesBothModes(self):
        entries = [self._entry(ansi="*")]
        for ansi in ("false", "true"):
            self.assertTrue(harness.allowlist_matches(
                entries, "p1", "LEGACY", "sr", "3.5", ansi))

    def testLegacyFileWithoutAnsiColumnMeansFalse(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        with tmp.open("w", encoding="utf-8", newline="") as handle:
            writer = csv.writer(handle)
            writer.writerow(["probe", "version", "policy", "side", "reason",
                             "spark_expected", "sr_expected"])
            writer.writerow(["p1", "3.5", "LEGACY", "sr", "why", "", ""])
        entries = harness.load_allowlist(tmp)
        self.assertEqual("false", entries[0]["ansi"])

    def testMigrationAddsTheColumnOnce(self):
        import migrate_allowlist_ansi
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        with tmp.open("w", encoding="utf-8", newline="") as handle:
            writer = csv.writer(handle)
            writer.writerow(["probe", "version", "policy", "side", "reason",
                             "spark_expected", "sr_expected"])
            writer.writerow(["p1", "3.5", "LEGACY", "sr", "why", "{}", "{}"])
        self.assertTrue(migrate_allowlist_ansi.migrate(tmp))
        entries = harness.load_allowlist(tmp)
        self.assertEqual("false", entries[0]["ansi"])
        self.assertEqual("p1", entries[0]["probe"])
        # idempotent
        self.assertFalse(migrate_allowlist_ansi.migrate(tmp))


class ErrorClassTest(unittest.TestCase):
    """Spark error classes: the first segment is the rule, the rest are sub-classes."""

    def testFirstSegment(self):
        message = "[NUMERIC_VALUE_OUT_OF_RANGE.WITH_SUGGESTION] the value is out of range"
        self.assertEqual("NUMERIC_VALUE_OUT_OF_RANGE", harness.error_class(message))

    def testSubclassAndPlainClassAgree(self):
        a = harness.error_class("[NUMERIC_VALUE_OUT_OF_RANGE.WITH_SUGGESTION] x")
        b = harness.error_class("[NUMERIC_VALUE_OUT_OF_RANGE] x")
        self.assertEqual(a, b)

    def testNoClass(self):
        self.assertIsNone(harness.error_class("Getting analyzing error somewhere"))
        self.assertIsNone(harness.error_class(None))

    def testFirstBracketWins(self):
        message = "[DIVIDE_BY_ZERO] [SECOND_CLASS] two brackets"
        self.assertEqual("DIVIDE_BY_ZERO", harness.error_class(message))

    def testAnsiGroupComparesTheClassAndOtherGroupsStayLenient(self):
        spark = {"error": "[CAST_OVERFLOW] out of range"}
        sr = {"error": "invalid value for cast"}
        strict = harness.compare_probe(
            {"tag": "ansi_x", "group": "ansi_coercion"}, "LEGACY", spark, sr)
        self.assertEqual("diff", strict["status"])
        lenient = harness.compare_probe(
            {"tag": "cast_x", "group": "cast"}, "LEGACY", spark, sr)
        self.assertEqual("both_error", lenient["status"])
        self.assertTrue(lenient["class_mismatch"])

    def testAnsiGroupPassesWhenBothHaveTheSameClass(self):
        spark = {"error": "[DIVIDE_BY_ZERO] division by zero"}
        sr = {"error": "ERROR 1064: [DIVIDE_BY_ZERO.WITH_SUGGESTION] division by zero"}
        outcome = harness.compare_probe(
            {"tag": "ansi_x", "group": "ansi_short_circuit"}, "LEGACY", spark, sr)
        self.assertEqual("both_error", outcome["status"])
        self.assertFalse(outcome["class_mismatch"])


class ErrorNormalizationTest(unittest.TestCase):
    """Recorded errors carry the backend id and the executor host of the run that
    captured them, so the same error never repeats verbatim on another cluster.
    Both samples below are verbatim captures (`allowlist.csv`, `results/`)."""

    SR_TEXT = "Illegal pattern character 'O': BE:10128"
    SPARK_TEXT = (
        "Lost task 0.0 in stage 1273.0 (TID 1595) (dev03.ws.com executor driver): "
        "org.apache.spark.SparkArithmeticException: [CAST_OVERFLOW] The value "
        "TIMESTAMP '2020-01-01 00:00:00'")

    def testBackendIdIsNormalized(self):
        self.assertEqual("Illegal pattern character 'O': BE:N",
                         harness.normalize_error(self.SR_TEXT))
        self.assertEqual(harness.normalize_error(self.SR_TEXT),
                         harness.normalize_error("Illegal pattern character 'O': BE:10002"))

    def testExecutorHostIsNormalized(self):
        moved = self.SPARK_TEXT.replace("dev03.ws.com", "gpu-a10-node01")
        self.assertIn("(executor driver)", harness.normalize_error(moved))
        self.assertEqual(harness.normalize_error(self.SPARK_TEXT),
                         harness.normalize_error(moved))

    # cycle.sh harness 在 hpdev 对照容器的独立集群上跑:BE id 不同，库名带版本(--sr-db spark_diff_35)
    ENCODE_TEXT = ("ERROR 1064 (HY000) at line 9: encode: the charset GBK is not supported in the Spark dialect, "
                   "which supports only UTF-8, US-ASCII, ISO-8859-1, UTF-16, UTF-16BE, UTF-16LE and UTF-32 "
                   "backend [id=10001] [")
    MEDIAN_TEXT = ("ERROR 1064 (HY000) at line 9: Getting analyzing error. Detail message: Function "
                   "'percentile_cont(`spark_diff_35`.`diff_t`.`g`, 0.5)' not supported with OVER clause..")

    def testBackendBracketIdIsNormalized(self):
        self.assertEqual(harness.normalize_error(self.ENCODE_TEXT),
                         harness.normalize_error(self.ENCODE_TEXT.replace("[id=10001]", "[id=11001]")))

    def testPerVersionDatabaseIsNormalized(self):
        self.assertEqual(harness.normalize_error(self.MEDIAN_TEXT.replace("spark_diff_35", "spark_diff")),
                         harness.normalize_error(self.MEDIAN_TEXT))
        self.assertEqual(harness.normalize_error(self.MEDIAN_TEXT.replace("spark_diff_35", "spark_diff_42")),
                         harness.normalize_error(self.MEDIAN_TEXT))
        self.assertNotEqual(harness.normalize_error(self.MEDIAN_TEXT),
                            harness.normalize_error(self.MEDIAN_TEXT.replace("diff_t", "diff_d38")))

    def testDifferentMessagesStayDifferent(self):
        self.assertNotEqual(
            harness.normalize_error(self.SR_TEXT),
            harness.normalize_error("Illegal pattern character 'Q': BE:10128"))
        self.assertNotEqual(
            harness.normalize_error(self.SPARK_TEXT),
            harness.normalize_error(self.SPARK_TEXT.replace(
                "[CAST_OVERFLOW]", "[DIVIDE_BY_ZERO]")))


class PolicyRunTest(unittest.TestCase):
    """Batch 29: StarRocks runs once per time parser policy and is compared with Spark of the same policy."""

    def testPreconnectSetsThePolicy(self):
        self.assertIn("SET spark_time_parser_policy='LEGACY';", harness.preconnect_for("3.5"))
        self.assertIn("SET spark_time_parser_policy='CORRECTED';",
                      harness.preconnect_for("4.2", "true", "CORRECTED"))

    def testResultNamesPerPolicy(self):
        self.assertEqual("starrocks.jsonl", harness.sr_result_name("3.5", "false", "LEGACY"))
        self.assertEqual("starrocks_CORRECTED.jsonl", harness.sr_result_name("3.5", "false", "CORRECTED"))
        self.assertEqual("starrocks_CORRECTED_4.2_ansi.jsonl",
                         harness.sr_result_name("4.2", "true", "CORRECTED"))

    def testEachPolicyComparesItsOwnStarRocksRun(self):
        policies = ["LEGACY", "CORRECTED"]
        spark = {"LEGACY": {"p1": record([["1"]])}, "CORRECTED": {"p1": record([["2"]])}}
        sr = harness.SrResultsByPolicy(LEGACY={"p1": record([["1"]])}, CORRECTED={"p1": record([["2"]])})
        report = harness.build_report([probe("p1", "datetime")], policies, spark, sr, {}, [])
        for policy in policies:
            self.assertEqual([], report["groups"][policy]["failures"], policy)
            self.assertEqual(1, report["groups"][policy]["stats"]["datetime"]["pass"])

    def testCorrectedDifferenceIsStarRocksSide(self):
        spark = {"CORRECTED": {"p1": record([["2"]])}}
        sr = harness.SrResultsByPolicy(CORRECTED={"p1": record([["1"]])})
        report = harness.build_report([probe("p1", "datetime")], ["CORRECTED"], spark, sr, {}, [])
        self.assertEqual("sr", report["groups"]["CORRECTED"]["failures"][0]["side"])

    def testPolicyDependentProbes(self):
        self.assertTrue(harness.POLICY_DEPENDENT.search("select to_timestamp('x', 'yyyy') v"))
        self.assertTrue(harness.POLICY_DEPENDENT.search("SELECT DATE_FORMAT(ts, 'S') v"))
        self.assertFalse(harness.POLICY_DEPENDENT.search("select cast('2024-01-01' as timestamp) v"))
        self.assertFalse(harness.POLICY_DEPENDENT.search("select unix_date(d) v"))

    def testPruneDeletesOnlyEntriesStaleUnderEveryCoveredPolicy(self):
        tmp = Path(tempfile.mkdtemp()) / "allowlist.csv"
        rows = [
            # stale under CORRECTED (the old spark-side entry of a date probe that now passes)
            ["p1", "3.5", "false", "CORRECTED", "spark", "old", json.dumps({"rows": [["2"]]}),
             json.dumps({"rows": [["1"]]})],
            # still used under LEGACY
            ["p2", "3.5", "false", "LEGACY", "sr", "kept", json.dumps({"rows": [["1"]]}),
             json.dumps({"rows": [["9"]]})],
            # a wildcard policy entry used under LEGACY and stale under CORRECTED: kept
            ["p3", "3.5", "false", "*", "sr", "mixed", json.dumps({"rows": [["1"]]}),
             json.dumps({"rows": [["9"]]})],
        ]
        with tmp.open("w", encoding="utf-8", newline="") as handle:
            writer = csv.writer(handle, lineterminator="\n")
            writer.writerow(harness.ALLOWLIST_HEADER)
            writer.writerows(rows)
        allowlist = harness.load_allowlist(tmp)
        policies = ["LEGACY", "CORRECTED"]
        spark = {"LEGACY": {"p1": record([["1"]]), "p2": record([["1"]]), "p3": record([["1"]])},
                 "CORRECTED": {"p1": record([["2"]]), "p2": record([["1"]]), "p3": record([["1"]])}}
        sr = harness.SrResultsByPolicy(
            LEGACY={"p1": record([["1"]]), "p2": record([["9"]]), "p3": record([["9"]])},
            CORRECTED={"p1": record([["2"]]), "p2": record([["9"]]), "p3": record([["1"]])})
        probes = [probe("p1", "datetime"), probe("p2"), probe("p3")]
        report = harness.build_report(probes, policies, spark, sr, {}, allowlist)
        self.assertEqual([0], report["stale_entries"])
        deleted = harness.prune_allowlist(tmp, report["stale_entries"])
        self.assertEqual([("p1", "3.5", "false", "CORRECTED", "spark")], deleted)
        self.assertEqual(["p2", "p3"], [entry["probe"] for entry in harness.load_allowlist(tmp)])

class SchemaCheckBothErrorTest(unittest.TestCase):
    """N28: a schema check passes when Spark and StarRocks both raise an error; one side alone is a fail."""

    def _report(self, spark, sr_result, schema_check):
        probes = [probe("schema_pmod_string", group="math")]
        return harness.build_report(
            probes, ["LEGACY"], {"LEGACY": {"schema_pmod_string": spark}},
            {"schema_pmod_string": sr_result},
            {"schema_pmod_string": schema_check}, [], version="3.5", ansi="true")

    def testBothSidesErrorPasses(self):
        spark = record(error="[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Spark")
        sr = record(error="[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] StarRocks")
        report = self._report(spark, sr, {"error": sr["error"]})
        check = report["schema"]["schema_pmod_string"]
        self.assertEqual("pass", check["status"])
        self.assertIn("both sides error", check["note"])

    def testOnlySparkErrorFails(self):
        spark = record(error="[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] Spark")
        sr = record(rows=[["2"]])
        report = self._report(spark, sr, {"fields": [{"name": "x", "type": "double"}]})
        self.assertEqual("fail", report["schema"]["schema_pmod_string"]["status"])

    def testOnlyStarRocksErrorFails(self):
        spark = record(rows=[["2"]], schema="struct<x:double>")
        sr = record(error="[DATATYPE_MISMATCH.BINARY_OP_WRONG_TYPE] StarRocks")
        report = self._report(spark, sr, {"error": sr["error"]})
        self.assertEqual("fail", report["schema"]["schema_pmod_string"]["status"])
