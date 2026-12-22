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

    def testPlannerUnsupportedDocsRules(self):
        cases = [
            ("SELECT * FROM tab1 EXCEPT ALL SELECT * FROM tab2", "ERROR Getting analyzing error. Detail message: EXCEPT does not support ALL qualifier."),
            ("SELECT 1 GROUP BY ALL", "ERROR Getting analyzing error. Detail message: Column 'all' cannot be resolved."),
            ("SELECT (SELECT min(c2) FROM t2 WHERE t1.c1 > t2.c1) FROM t1", "ERROR Getting analyzing error. Detail message: Not support Non-EQ correlated predicate in correlated subquery."),
            ("SELECT val, count(val) OVER(ORDER BY val RANGE BETWEEN 1 PRECEDING AND 1 FOLLOWING) FROM t", "ERROR Getting analyzing error. Detail message: RANGE is only supported with both the lower and upper bounds UNBOUNDED or one UNBOUNDED and the other CURRENT ROW."),
            ("SELECT * FROM u JOIN p APPROX NEAREST 1 BY SIMILARITY(p.v, u.v)", "ERROR Getting syntax error. Detail message: [PARSE_SYNTAX_ERROR] Syntax error at or near 'APPROX'"),
        ]
        for q, err in cases:
            r = rec("subquery/x", q, category="mismatch", kind="raises where Spark returns rows", spark=["1"], sr=err)
            row = classify.classify_record(r)
            self.assertTrue(row["category"].startswith("unsupported:docs-unsupported"), (q, row["category"]))

    def testCorrelatedSetOperationFollowsTheSparkVersion(self):
        query = "SELECT * FROM emp WHERE EXISTS (SELECT 1 FROM dept WHERE dept.id = emp.id UNION SELECT 1 FROM bonus)"
        err = ("ERROR Getting analyzing error. Detail message: Correlated subquery with UNION, INTERSECT or EXCEPT is "
               "not supported: SELECT 1.")
        s35 = classify.classify_record(rec(
            "subquery/exists-subquery/exists-joins-and-set-ops", query, category="mismatch",
            kind="error class differs",
            spark="ERROR UNSUPPORTED_SUBQUERY_EXPRESSION_CATEGORY.CORRELATED_COLUMN_NOT_ALLOWED", sr=err))
        self.assertEqual("known:error-class", s35["category"])
        s42 = classify.classify_record(rec(
            "subquery/exists-subquery/exists-joins-and-set-ops", query, category="mismatch",
            kind="raises where Spark returns rows", spark=["1"], sr=err))
        self.assertEqual("unsupported:docs-unsupported", s42["category"])

    def testNullInEmptySubqueryIsKnownOnlyUnderTheLegacyConf(self):
        file = "subquery/in-subquery/in-null-semantics"
        key = "spark.sql.legacy.nullInEmptyListBehavior"

        def run(statements):
            records = []
            for i, (query, spark, sr) in enumerate(statements):
                is_set = query.startswith("set ")
                r = rec(file, query, category="match" if is_set else "mismatch",
                        kind="SET accepted" if is_set else "rows differ", spark=[spark], sr=[sr])
                records.append(dict(r, idx=i))
            return [row["category"] for row in classify.classify_records(records)]

        known, open_ = "known:null-in-empty-subquery", "open:P0"
        legacy = ("set %s = true" % key, "", "")
        in_table = ("select null in (select e from t_empty)", "NULL", "0")
        not_in_view = ("select null not in (select e from v_empty)", "NULL", "1")
        self.assertEqual(["match", known, known], run([legacy, in_table, not_in_view]))
        # without the SET, after SET false, and for another statement or result, the difference stays open
        self.assertEqual([open_], run([in_table]))
        self.assertEqual(["match", "match", open_], run([legacy, ("set %s = false" % key, "", ""), in_table]))
        self.assertEqual(["match", open_], run([legacy, ("select null in (select e from t_empty)", "NULL", "1")]))
        self.assertEqual(["match", open_], run([legacy, ("select null in (select c from t)", "NULL", "0")]))

    def testFix4KnownDifferencesAndUnsupported(self):
        cases = [
            ("grouping_set", "SELECT a, b, c, count(d) FROM t GROUP BY a, b, c GROUPING SETS (())",
             "ERROR Getting analyzing error. Detail message: '`t`.`a`' must be an aggregate expression or appear in GROUP BY clause.",
             "known:grouping-sets-unlisted-column"),
            ("group-analytics", "SELECT a FROM t GROUP BY CUBE(a) HAVING GROUPING(a) = 1",
             "ERROR Getting analyzing error. Detail message: HAVING clause cannot contain grouping.",
             "known:grouping-function-in-having-order-by"),
            ("window", "SELECT first_value(v) FILTER (WHERE c = 'a') OVER (ORDER BY v) FROM t",
             "ERROR Getting analyzing error. Detail message: [UNRESOLVED_ROUTINE] No matching function with signature: first_value_if(int(11), boolean).",
             "known:window-filter-first-last"),
            ("order-by-ordinal", "SELECT a FROM data ORDER BY 2, b",
             "ERROR Getting analyzing error. Detail message: ORDER BY position 2 is not in select list.",
             "unsupported:docs-unsupported"),
        ]
        for file, q, err, cat in cases:
            r = rec(file, q, category="mismatch", kind="raises where Spark returns rows", spark=["1"], sr=err)
            row = classify.classify_record(r)
            self.assertEqual(cat, row["category"], q)
        r = rec("order-by-and-having", "SELECT sum(b) FROM t GROUP BY a ORDER BY a + 1",
                category="mismatch", kind="raises where Spark returns rows", spark=["1"],
                sr="ERROR Getting analyzing error. Detail message: '`t`.`a`' must be an aggregate expression or appear in GROUP BY clause.")
        self.assertEqual("open:P2", classify.classify_record(r)["category"])
        dup = rec("group-by-alias", "SELECT col1 as a, col2 AS a FROM values('a','b') GROUP BY col2, a",
                  category="mismatch", kind="raises where Spark returns rows", spark=["a\tb"],
                  sr="ERROR Getting analyzing error. Detail message: Column 'a' is ambiguous.")
        dup["idx"] = 27
        self.assertEqual("known:duplicate-column-name", classify.classify_record(dup)["category"])
        # ORDER BY reads the FROM clause since P31-97: an ambiguous error there is open again
        other = rec("order-by", "SELECT 1 AS col1, col1 FROM VALUES (10) ORDER BY col1",
                    category="mismatch", kind="raises where Spark returns rows", spark=["1\t10"],
                    sr="ERROR Getting analyzing error. Detail message: Column 'col1' is ambiguous.")
        other["idx"] = 13
        self.assertEqual("open:P2", classify.classify_record(other)["category"])

    def testFix6ResidualKnownAndUnsupported(self):
        cases = [
            ("timestampNTZ/timestamp", "select to_timestamp(1)", "raises where Spark returns rows",
             "ERROR CAST_INVALID_INPUT", ["1969-12-31 16:00:01"], "known:timestamp-ntz-timezone", 1),
            ("timestampNTZ/timestamp-ansi", "select to_timestamp(1)", "runs where Spark raises",
             "ERROR CAST_INVALID_INPUT", ["1969-12-31 16:00:01"], "known:timestamp-ntz-timezone", 36),
            ("timestampNTZ/timestamp", "select to_timestamp(1)", "rows differ",
             ["NULL"], ["1969-12-31 16:00:01"], "known:timestamp-ntz-timezone", 1),
            ("typeCoercion/native/mapZipWith", "SELECT map_zip_with(...) FROM various_maps",
             "raises where Spark returns rows", ["{2:1}"], "ERROR Unknown table 'various_maps'",
             "known:map-key-complex-type", 1),
            ("string-functions", "select encode('hello', 'WINDOWS-1252')", "raises where Spark returns rows",
             ["hello"], "ERROR [INVALID_PARAMETER_VALUE.CHARSET] bad", "known:encode-legacy-charset", 98),
            ("timestampNTZ/datetime-special-ansi", "select make_date(999999, 3, 18)", "raises where Spark returns rows",
             ["+999999-03-18"], "ERROR [DATETIME_FIELD_OUT_OF_BOUNDS]", "known:datetime-year-range", 1),
            ("charvarchar", "MSCK REPAIR TABLE char_part", "raises where Spark returns rows",
             [], "ERROR can not refresh external table", "known:msck-repair", 43),
            ("timestampNTZ/timestamp-ansi", "select timestamp'2011-11-11 11:11:11' - '2011-11-11 11:11:10'",
             "raises where Spark returns rows", ["0 00:00:01.000000000"],
             "ERROR [DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE] Cannot resolve", "unsupported:docs-unsupported", 71),
        ]
        for file, q, kind, spark, sr, cat, idx in cases:
            r = rec(file, q, category="mismatch", kind=kind, spark=spark, sr=sr)
            r["idx"] = idx
            row = classify.classify_record(r)
            self.assertEqual(cat, row["category"], (file, idx, q))

    def testFix10KnownDateAndWindowDifferences(self):
        cases = [
            ("postgreSQL/date", "SELECT date 'yesterday' - date 'today' AS `One day`", "unsupported",
             None, ["-1 days"], "ERROR Getting analyzing error. Detail message: Spark interval result is not supported yet",
             "known:legacy-interval-display", 48),
            ("postgreSQL/date", "SELECT date '5874897-12-31'", "mismatch", "raises where Spark returns rows",
             ["+5874897-12-31"], "ERROR Getting syntax error. Detail message: Invalid date or timestamp literal: 5874897-12-31",
             "known:date-range", 44),
            ("postgreSQL/date", "select make_date(-44, 3, 15)", "mismatch", "raises where Spark returns rows",
             ["-0044-03-15"], "ERROR [DATETIME_FIELD_OUT_OF_BOUNDS] Invalid value for Year: -44",
             "known:date-range", 55),
            ("postgreSQL/window_part1", "SELECT last(ten) OVER (PARTITION BY four), ten, four FROM foo",
             "mismatch", "rows differ", ["4\t0\t0"], ["0\t0\t0"], "known:ties", 18),
        ]
        for file, q, cat, kind, spark, sr, want, idx in cases:
            r = rec(file, q, category=cat, kind=kind, spark=spark, sr=sr)
            r["idx"] = idx
            row = classify.classify_record(r)
            self.assertEqual(want, row["category"], (file, idx, q))

    def testReplayTemporaryViewReferenceIsTool(self):
        r = rec("postgreSQL/create_view", "CREATE VIEW v1_temp AS SELECT * FROM temp_table",
                category="mismatch", kind="runs where Spark raises",
                spark="ERROR INVALID_TEMP_OBJ_REFERENCE", sr=[])
        r["idx"] = 27
        self.assertEqual("tool:temporary-view-reference", classify.classify_record(r)["category"])
        s = rec("postgreSQL/create_view", "CREATE VIEW temp_view_test.v3_temp AS SELECT * FROM temp_table",
                category="skipped", reason="depends on a failed setup statement",
                spark="ERROR INVALID_TEMP_OBJ_REFERENCE", sr=[])
        s["idx"] = 32
        self.assertEqual("tool:temporary-view-reference", classify.classify_record(s)["category"])

    def testFix9Reclassification(self):
        cases = [
            ("percentiles", "SELECT percentile_cont(0.25) WITHIN GROUP (ORDER BY dt) FROM intervals",
             "raises where Spark returns rows", ["0-10\t2-6"],
             "ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s42a_percentiles.intervals'.",
             "unsupported:docs-unsupported", 36),
            ("listagg", "WITH t(col) AS (SELECT listagg(col1) FROM (VALUES (X'DEAD'), (X'BEEF'))) SELECT len(col) FROM t",
             "rows differ", ["4\t1\t1"], ["2\t1\t1"], "known:listagg-binary", 18),
            ("listagg", "WITH t(col) AS (SELECT listagg(col1, X'42') FROM (VALUES (X'DEAD'), (X'BEEF'))) SELECT len(col) FROM t",
             "raises where Spark returns rows", ["5\t1\t1\t1"],
             "ERROR Getting analyzing error. Detail message: group_concat requires separator to be of getType() STRING",
             "known:listagg-binary", 20),
            ("listagg", "SELECT listagg(DISTINCT col, ',') WITHIN GROUP (ORDER BY col) FROM VALUES (cast(1.1 as double))",
             "runs where Spark raises", "ERROR INVALID_WITHIN_GROUP_EXPRESSION.MISMATCH_WITH_DISTINCT_INPUT_UNSAFE_CAST",
             ["1.1,2.2,3.3"], "known:listagg-distinct-unsafe-cast", 48),
            ("listagg", "SELECT listagg(c1) FROM (VALUES (ARRAY('a', 'b'))) AS t(c1)",
             "runs where Spark raises", "ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE", ["[a, b]"], "open:P1", 39),
            ("listagg", "SELECT listagg(DISTINCT cast(col as string), ',') WITHIN GROUP (ORDER BY col) FROM t",
             "raises where Spark returns rows", ["1,2,10,20"],
             "ERROR Getting analyzing error. Detail message: [INVALID_WITHIN_GROUP_EXPRESSION.MISMATCH_WITH_DISTINCT_INPUT] bad",
             "open:P2", 31),
        ]
        for file, q, kind, spark, sr, cat, idx in cases:
            r = rec(file, q, category="mismatch", kind=kind, spark=spark, sr=sr)
            r["idx"] = idx
            row = classify.classify_record(r)
            self.assertEqual(cat, row["category"], (file, idx, q))

    def testFix8ResidualKnownAndUnsupported(self):
        cases = [
            ("binary_basic", "SELECT X'4561736F6E'", "rows differ",
             ["Eason Yao 2018"], ["[69, 97, 115, 111, 110]"], "known:binary-output-style", 1),
            ("datetime-special", "select date'999999-03-18', date'-0001-1-28'", "raises where Spark returns rows",
             ["+999999-03-18\t-0001-01-28"], "ERROR Invalid date or timestamp literal",
             "known:datetime-year-range", 0),
            ("timestampNTZ/datetime-special", "select make_date(999999, 3, 18)",
             "raises where Spark returns rows", ["+999999-03-18"], "ERROR [DATETIME_FIELD_OUT_OF_BOUNDS]",
             "known:datetime-year-range", 1),
            ("datetime-parsing-invalid", "select to_timestamp('294248', 'y')",
             "runs where Spark raises", "ERROR long overflow", ["NULL"], "known:datetime-year-range", 0),
            ("datetime-parsing-legacy", "select to_timestamp('2020-30-365', 'yyyy-dd-DDD')",
             "raises where Spark returns rows", ["2020-12-30 00:00:00"],
             "ERROR [CANNOT_PARSE_TIMESTAMP] Unparseable date", "known:datetime-legacy-parser", 23),
            ("extract", "select extract(year from ts) from t", "raises where Spark returns rows",
             ["2015"], "ERROR Getting analyzing error. Detail message: Unknown table 'sqltest_replay_s35_extract.t'.",
             "unsupported:docs-unsupported", 1),
            ("extract-value-nulltype-single-pass", "SELECT col.a FROM (SELECT null AS col) t",
             "raises where Spark returns rows", ["NULL"],
             "ERROR Getting analyzing error. Detail message: Column '`col`.`a`' cannot be resolved.",
             "known:null-field-access", 0),
            ("extract-value-resolution-edge-cases", "SELECT col.a FROM (SELECT null AS col) t",
             "raises where Spark returns rows", ["NULL"],
             "ERROR Getting analyzing error. Detail message: Column '`col`.`a`' cannot be resolved.",
             "known:null-field-access", 5),
            ("extract-value-resolution-edge-cases",
             "CREATE TABLE t1(col1 STRUCT<a: STRING>, a STRING)", "raises where Spark returns rows",
             [], "ERROR Getting analyzing error. Detail message: Data type of first column cannot be struct<`a` varchar(65533)>.",
             "known:first-column-type", 0),
            ("map", "select map_contains_key(map(1, 'a', 2, 'b'), 5.0)",
             "raises where Spark returns rows", ["false"],
             "ERROR [DATATYPE_MISMATCH.MAP_FUNCTION_DIFF_TYPES] Cannot resolve", "open:P2", 4),
            ("array", "select get(null, 0)", "runs where Spark raises",
             "ERROR DATATYPE_MISMATCH.UNEXPECTED_INPUT_TYPE", ["NULL"], "open:P1", 43),
        ]
        for file, q, kind, spark, sr, cat, idx in cases:
            r = rec(file, q, category="mismatch", kind=kind, spark=spark, sr=sr)
            r["idx"] = idx
            row = classify.classify_record(r)
            self.assertEqual(cat, row["category"], (file, idx, q))

    def testFix5ResidualKnownAndTool(self):
        cases = [
            ("charvarchar", "select c7, c8 from char_tbl4", "rows differ", ["N   "], ["N"], "known:char-padding", 48),
            ("typeCoercion/native/concat", "SELECT array_join(array(9.223372036854776E18), ',')",
             "rows differ", ["[9.223E18]"], ["[9.223e+18]"], "known:complex-float-display", 13),
            ("timestampNTZ/timestamp-ansi", "select to_timestamp('x', 'yyyy')",
             "rows differ", ["2019-10-06 10:11:12.123"], ["2019-10-06 03:11:12.123000"], "known:timestamp-ntz-timezone", 41),
            ("literals", "select '\\n'", "rows differ", ["a"], ["b"], "tool:control-character-output", 31),
            ("string-functions", "select to_binary('  ', 'utf8')",
             "rows differ", [], ["  "], "tool:whitespace-only-output", 155),
            ("literals", "SELECT \"S\"\"par\"\"k\"", "rows differ", ["Spark"], ["S\"par\"k"],
             "known:after-unsupported-conf", 59),
        ]
        for file, q, kind, spark, sr, cat, idx in cases:
            r = rec(file, q, category="mismatch", kind=kind, spark=spark, sr=sr)
            r["idx"] = idx
            row = classify.classify_record(r)
            self.assertEqual(cat, row["category"], (file, idx, q))

    def testN62AcceptedResolutions(self):
        r = rec("join-resolution-edge-cases",
                "SELECT 1 FROM t2 NATURAL JOIN t1 JOIN t2 ON t2.col1 = t1.col1 WHERE t2.col2 = 1",
                category="mismatch", kind="runs where Spark raises", spark="ERROR AMBIGUOUS_REFERENCE", sr=[])
        r["idx"] = 10
        self.assertEqual("known:self-join-unaliased", classify.classify_record(r)["category"])
        r["idx"] = 13
        self.assertEqual("open:P1", classify.classify_record(r)["category"])
        r = rec("order-by-and-having-on-top-of-aggregate-with-join",
                "SELECT SUM(col2) FROM v1 NATURAL JOIN v2 GROUP BY v1.col1 HAVING MAX(v2.col1) > 5 ORDER BY MAX(v2.col1)",
                category="mismatch", kind="runs where Spark raises", spark="ERROR UNRESOLVED_COLUMN.WITH_SUGGESTION",
                sr=["7", "3"])
        r["idx"] = 114
        self.assertEqual("known:order-by-over-having-aggregate", classify.classify_record(r)["category"])
        r = rec("order-by-and-having-on-top-of-aggregate-with-join", "SELECT 1", category="mismatch",
                kind="raises where Spark returns rows", spark=["1"], sr="ERROR Column 'x' cannot be resolved.")
        self.assertNotEqual("known:order-by-over-having-aggregate", classify.classify_record(r)["category"])

    def testFix4AcceptedRegressions(self):
        r = rec("column-resolution-aggregate", "SELECT a AS all, b FROM v1 GROUP BY all",
                category="mismatch", kind="runs where Spark raises", spark="ERROR MISSING_AGGREGATION", sr=["1\t1"])
        r["idx"] = 6
        self.assertEqual("known:group-by-all-alias", classify.classify_record(r)["category"])
        r2 = rec("window", "SELECT sum(val) FILTER (WHERE val > 1) OVER(ORDER BY val_long ROWS BETWEEN 1 PRECEDING AND 1 FOLLOWING) FROM testData",
                 category="mismatch", kind="rows differ", spark=["1"], sr=["2"])
        r2["idx"] = 36
        self.assertEqual("tool:nondeterministic-window-order", classify.classify_record(r2)["category"])

    def testOnlyColumnStatisticsIsNativeOpen(self):
        r = rec("subquery/exists-subquery/exists-joins-and-set-ops",
                "SELECT * FROM emp WHERE EXISTS (SELECT * FROM dept UNION SELECT * FROM emp WHERE dept.dept_id = emp.dept_id)",
                category="mismatch", kind="raises where Spark returns rows", spark=["1"],
                sr="ERROR Getting analyzing error. Detail message: ERROR only found column statistics: {1: dept_id}, but missing ...")
        self.assertEqual("open:native-column-statistics", classify.classify_record(r)["category"])

    def testCorrelatedSetOperationIsDocumentedUnsupported(self):
        r = rec("subquery/exists-subquery/exists-joins-and-set-ops",
                "SELECT * FROM emp WHERE EXISTS (SELECT * FROM dept UNION SELECT * FROM dept WHERE dept.dept_id = emp.dept_id)",
                category="mismatch", kind="raises where Spark returns rows", spark=["1"],
                sr="ERROR Getting analyzing error. Detail message: Correlated subquery with UNION, INTERSECT or EXCEPT "
                   "is not supported: dept_id refers to the outer query.")
        self.assertEqual("unsupported:docs-unsupported", classify.classify_record(r)["category"])

    def testAfterUnsupportedSemanticSetIsKnown(self):
        records = [
            rec("group-by-alias", "set spark.sql.groupByAliases=false", category="unsupported",
                spark=[], sr="ERROR Spark SQL syntax is not supported yet: spark.sql.groupByAliases=false, the Spark dialect always runs with the default true"),
            rec("group-by-alias", "SELECT 1", category="mismatch", kind="rows differ", spark=["1"], sr=["2"]),
            rec("group-by-alias", "SELECT 2", category="match", spark=["2"], sr=["2"]),
        ]
        for i, r in enumerate(records): r["idx"] = i
        rows = classify.classify_records(records)
        self.assertTrue(rows[0]["category"].startswith("unsupported:"))
        self.assertEqual("known:after-unsupported-conf", rows[1]["category"])
        self.assertEqual("known:after-unsupported-conf", rows[2]["category"])

    def testUnorderedLimitIsTool(self):
        r = rec("subquery/in-subquery/in-limit",
                "SELECT * FROM t1 WHERE t1a IN (SELECT t2a FROM t2 WHERE t1d = t2d) LIMIT 2",
                category="match", spark=["1"], sr=["1"])
        self.assertEqual("tool:nondeterministic-limit", classify.classify_record(r)["category"])
        r2 = rec("limit", "SELECT * FROM t ORDER BY a LIMIT 2", category="match", spark=["1"], sr=["1"])
        self.assertEqual("match", classify.classify_record(r2)["category"])

    def testUnverifiableRowOrderIsTool(self):
        r = rec("order-by", "SELECT b FROM testData GROUP BY a, b ORDER BY a", category="mismatch",
                kind="row order (unverifiable key)", spark=["1", "2"], sr=["2", "1"])
        self.assertEqual("tool:order-by-unverifiable-key", classify.classify_record(r)["category"])

    def testConditionalFunctionsCtasIsKnownCtasType(self):
        records = [
            rec("conditional-functions", "CREATE TABLE conditional_t USING PARQUET AS SELECT c1 FROM VALUES(1d)",
                category="mismatch", kind="raises where Spark returns rows", spark=[], sr="ERROR Insert has filtered data"),
            rec("conditional-functions", "select * from conditional_t", category="skipped",
                reason="depends on a failed setup statement", spark=["1"], sr="ERROR Unknown table 'x'"),
        ]
        records[1]["idx"] = 1
        rows = classify.classify_records(records)
        self.assertEqual("known:ctas-type", rows[0]["category"])
        self.assertEqual("known:ctas-type", rows[1]["category"])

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
        pad = rec("array", "select 'x'", category="mismatch", kind="rows differ",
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
