#!/usr/bin/env python3
"""Pre-classification and clustering for the Spark SQLQueryTestSuite full replay (batch 31, plan sections 2-4).

It turns replay jsonl records (one per statement) into expected-file rows with a triage category, a kind and a
reason, and prints a cluster report with counts and samples. Categories follow batch31 plan section 1:

    match / fixed:<batch> / known:<anchor> / unsupported:<anchor> / tool:<reason> / open:<id> / oos:<feature>

Out-of-scope files (plan section 2) are marked oos:<feature> for every statement. Rows that differ only in numeric or
timestamp display precision are marked tool:float-or-decimal-display (the classifier reports all such candidates).

Usage:
    python3 classify.py --input s35=b31-assess/full-s35.jsonl.gz --input s42a=... \
        --expected-dir tools/spark-compat/sqltest/expected --report P/b31/R0-clusters.md \
        --p0p1 P/b31/R0-p0p1.tsv
"""
import argparse
import gzip
import json
import math
import os
import re
import sys
from decimal import Decimal, InvalidOperation

import expected

OOS_RULES = [
    (re.compile(r"^udf/"), "udf"),
    (re.compile(r"^udaf/"), "udaf"),
    (re.compile(r"^udtf/"), "udtf"),
    (re.compile(r"^pipe-operators$"), "pipe-operators"),
    (re.compile(r"^sql-udf(?:$|-|/)"), "sql-udf"),
    (re.compile(r"^scripting(?:$|/)"), "scripting"),
    (re.compile(r"^execute-immediate$"), "execute-immediate"),
    (re.compile(r"^collations"), "collations"),
    (re.compile(r"^variant(?:$|-|/)"), "variant"),
    (re.compile(r"^time$"), "time"),
    (re.compile(r"^tuplesketch$"), "tuplesketch"),
    (re.compile(r"^thetasketch$"), "thetasketch"),
    (re.compile(r"^kllquantiles$"), "kllquantiles"),
    (re.compile(r"^hll$"), "hll"),
    (re.compile(r"^st-functions$"), "st-functions"),
    (re.compile(r"^sql-session-variables$"), "sql-session-variables"),
    (re.compile(r"^cte-recursion$"), "cte-recursion"),
]
SKIP_SLUGS = {
    "depends on a failed setup statement": "failed-setup",
    "Spark test UDF": "spark-test-udf",
    "qualified name in DDL/DML": "qualified-ddl-dml",
    "switches database": "switches-database",
    "names a database/catalog": "names-database",
    "temporary function": "temporary-function",
}
TIMESTAMP = re.compile(r"^\d{4}-\d\d-\d\d[ T]\d\d:\d\d:\d\d(\.\d+)?$")
CREATE_RE = re.compile(r"^\s*create\s+(?:or\s+replace\s+)?(?:global\s+)?(?:temporary\s+|temp\s+)?"
                       r"(?:table|view)\s+(?:if\s+not\s+exists\s+)?`?([A-Za-z_][\w.]*)", re.I)
INSERT_RE = re.compile(r"^\s*insert\s+(?:into|overwrite)\s+(?:table\s+)?`?([A-Za-z_][\w.]*)", re.I)


def oos_feature(file):
    name = file
    for prefix in ("ansi/", "nonansi/"):
        if name.startswith(prefix):
            name = name[len(prefix):]
            break
    for pattern, feature in OOS_RULES:
        if pattern.search(name):
            return feature
    return None


def _cell_equivalent(a, b):
    """True when two output cells differ only in numeric or timestamp display precision (not whitespace padding)."""
    if a == b:
        return True
    if TIMESTAMP.match(a) and TIMESTAMP.match(b):
        norm = lambda v: re.sub(r"\.?0+$", "", v)
        return norm(a) == norm(b)
    try:
        if Decimal(a) == Decimal(b):
            return True
    except (InvalidOperation, ValueError):
        pass
    try:
        x, y = float(a), float(b)
        return x == y or math.isclose(x, y, rel_tol=1e-12, abs_tol=0.0)
    except ValueError:
        return False


def tool_candidate(rec):
    spark, sr = rec.get("spark"), rec.get("sr")
    if not isinstance(spark, list) or not isinstance(sr, list) or len(spark) != len(sr):
        return False
    if re.search(r"\b(?:string|varchar|char)\b", rec.get("query", ""), re.I):
        return False
    changed = False
    for srow, rrow in zip(spark, sr):
        sc, rc = srow.split("\t"), rrow.split("\t")
        if len(sc) != len(rc):
            return False
        for a, b in zip(sc, rc):
            if a == b:
                continue
            if not _cell_equivalent(a, b):
                return False
            changed = True
    return changed


def _err_class(text):
    m = re.search(r"\[([A-Z_][A-Z0-9_]*(?:\.[A-Z_][A-Z0-9_]*)*)\]", text)
    return m.group(1) if m else None


def _spark_error_key(spark):
    if isinstance(spark, list):
        spark = " ".join(spark)
    s = str(spark or "").strip()
    if s.startswith("ERROR "):
        s = s[6:]
    m = re.match(r"([A-Z][A-Z0-9_]*(?:\.[A-Z][A-Z0-9_]*)+)", s)
    if m:
        return m.group(1)
    return expected.sanitize(s.split(":", 1)[0], 70)


def _sr_error_text(sr):
    if isinstance(sr, list):
        return " ".join(sr)
    return str(sr or "")


def _norm_text(text):
    text = re.sub(r"'(?:[^'\\]|\\.)*'", "'?'", text)
    text = re.sub(r'"(?:[^"\\]|\\.)*"', '"?"', text)
    text = re.sub(r"\b\d+(?:\.\d+)?\b", "N", text)
    text = re.sub(r"\s+", " ", text).strip()
    return expected.sanitize(text, 90)


def _show_cell(value):
    return expected.sanitize(re.sub(r"\s+", " ", str(value)), 28)


def _first_diff_key(rec):
    spark, sr = rec.get("spark"), rec.get("sr")
    if not isinstance(spark, list) or not isinstance(sr, list):
        return "non-row output"
    for srow, rrow in zip(spark, sr):
        sc, rc = srow.split("\t"), rrow.split("\t")
        if len(sc) != len(rc):
            return f"columns {len(sc)} != {len(rc)}"
        for a, b in zip(sc, rc):
            if a != b:
                return f"{_show_cell(a)} != {_show_cell(b)}"
    if len(spark) != len(sr):
        return f"rows {len(spark)} != {len(sr)}"
    return "rows differ"


PLANNER_DOC_PATTERNS = (
    "except does not support all qualifier",
    "intersect does not support all qualifier",
    "not support the subquery",
    "correlated subquery with union, intersect or except is not supported",
    "not support non-eq correlated predicate",
    "not support exists correlation subquery",
    "unsupported correlated in predicate subquery",
    "not support const value quantified comparison",
    "only support use correlated columns in the where clause",
    "range is only supported with both the lower and upper bounds",
    "non-eq correlated predicate in correlated subquery",
    "order by subquery",
    "subquery in order by",
)


def _planner_docs_unsupported(rec):
    text = _sr_error_text(rec.get("sr")).lower()
    if any(p in text for p in PLANNER_DOC_PATTERNS):
        return True
    if re.search(r"\border by position \d+ is not in select list\b", text):
        return True
    q = rec.get("query", "")
    if re.search(r"\bgroup\s+by\s+all\b", q, re.I):
        return True
    if re.search(r"\bapprox\s+nearest\b", q, re.I) and ("syntax error" in text or "parse_syntax" in text):
        return True
    return False


def _command_output(query):
    s = query.lstrip()
    while True:
        if s.startswith("--"):
            s = s.split("\n", 1)[1] if "\n" in s else ""
        elif s.startswith("/*"):
            s = s.split("*/", 1)[1] if "*/" in s else ""
        else:
            break
        s = s.lstrip()
    m = re.match(r"([A-Za-z]+)", s)
    return m.group(1).upper() if m else ""


def _p2_detail_key(sr):
    text = _sr_error_text(sr)
    m = re.search(r"Detail message:\s*(.*)", text, re.S)
    body = m.group(1) if m else text
    body = body.strip().split("\n")[0]
    body = re.sub(r"`[^`]*`", "?", body)
    body = re.sub(r"'[^']*'", "?", body)
    body = re.sub(r'"[^"]*"', "?", body)
    body = re.sub(r"\b\d+(?:\.\d+)?\b", "N", body)
    body = re.sub(r"\s+", " ", body).strip()
    return expected.sanitize(body, 100)


def _build_blockers(records):
    """(file, idx) -> (blocker_file, blocker_idx, blocker_query) for skipped setup failures and rows emptied by a
    failed INSERT in the same file."""
    by_file = {}
    for rec in records:
        by_file.setdefault(rec["file"], []).append(rec)
    blockers = {}
    for file, recs in by_file.items():
        recs = sorted(recs, key=lambda r: r.get("idx", 0))
        failed_create = []
        failed_insert = {}
        for rec in recs:
            sr = rec.get("sr")
            err = isinstance(sr, str) and sr.startswith("ERROR")
            mc = CREATE_RE.match(rec["query"])
            if mc and (err or rec.get("category") != "match"):
                # a create that errored or was statically skipped did not create its table/view
                failed_create.append((mc.group(1).split(".")[-1].strip("`").lower(), rec["idx"], rec["query"]))
            if err:
                mi = INSERT_RE.match(rec["query"])
                if mi:
                    failed_insert.setdefault(mi.group(1).split(".")[-1].strip("`").lower(),
                                             (file, rec["idx"], rec["query"]))
        for rec in recs:
            idx, query = rec.get("idx", 0), rec["query"]
            sr = _sr_error_text(rec.get("sr"))
            if rec.get("category") == "skipped" and rec.get("reason") == "depends on a failed setup statement":
                name = None
                m = re.search(r"Unknown table '([^']+)'", sr)
                if m:
                    name = m.group(1).split(".")[-1].strip("`").lower()
                if not name:
                    m = re.search(r"Table '?([^'.\s]+)'? is not found", sr, re.I)
                    if m:
                        name = m.group(1).strip("`").lower()
                cand = [fc for fc in failed_create if fc[1] < idx and name and fc[0] == name]
                if not cand:
                    cand = [fc for fc in failed_create if fc[1] < idx
                            and re.search(r"\b" + re.escape(fc[0]) + r"\b", query, re.I)]
                if cand:
                    fc = min(cand, key=lambda x: x[1])
                    blockers[(file, idx)] = (file, fc[1], fc[2])
            elif rec.get("category") == "mismatch" and rec.get("kind") in ("rows differ", "row order"):
                tabs = [x.split(".")[-1].strip("`").lower()
                        for x in re.findall(r"\b(?:from|join)\s+([A-Za-z_][\w.]*)", query, re.I)]
                for tab in tabs:
                    fi = failed_insert.get(tab)
                    if fi and fi[1] < idx:
                        blockers[(file, idx)] = fi
                        break
    return blockers


def cluster_label(rec):
    cat = rec.get("category")
    kind = rec.get("kind")
    if cat == "match":
        return "match"
    if cat == "mismatch":
        if kind == "runs where Spark raises":
            return "spark error: " + _spark_error_key(rec.get("spark"))
        if kind == "error class differs":
            sr_cls = _err_class(_sr_error_text(rec.get("sr"))) or _spark_error_key(rec.get("sr"))
            return "error class: " + _spark_error_key(rec.get("spark")) + " vs " + sr_cls
        if kind in ("rows differ", "row order"):
            return kind + ": " + _first_diff_key(rec)
        if kind == "raises where Spark returns rows":
            return "dialect error: " + _p2_detail_key(rec.get("sr"))
        return "mismatch: " + str(kind)
    if cat == "unsupported":
        return "unsupported: " + unsupported_key(rec.get("sr"))
    if cat == "skipped":
        return "skipped: " + str(rec.get("reason"))
    return str(cat)


def unsupported_key(sr):
    text = _sr_error_text(sr)
    m = re.search(r"Function ([\w.]+) is not supported", text)
    if m:
        return "function " + m.group(1)
    m = re.search(r"not supported yet:?\s*(.*)", text)
    if m:
        return _norm_text(m.group(1))
    m = re.search(r"([A-Za-z_][\w.]*) is not supported", text)
    if m:
        return "feature " + m.group(1)
    return _norm_text(text)


def _mask_sql_text(text):
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.S)
    text = re.sub(r"--[^\n]*", " ", text)
    out, quote = [], None
    i = 0
    while i < len(text):
        ch = text[i]
        if quote:
            out.append(" ")
            if ch == "\\" and quote == "'" and i + 1 < len(text):
                out.append(" ")
                i += 2
                continue
            if ch == quote:
                quote = None
        elif ch in "'\"`":
            quote = ch
            out.append(" ")
        else:
            out.append(ch)
        i += 1
    return "".join(out)


def _top_level_limit_without_order(query):
    masked = _mask_sql_text(query)
    lower = masked.lower()
    depth, has_limit, has_order = 0, False, False
    for i, ch in enumerate(masked):
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif depth == 0:
            if lower.startswith("limit", i) and (i == 0 or not re.match(r"[\w$]", masked[i - 1])) \
                    and (i + 5 >= len(masked) or not re.match(r"[\w$]", masked[i + 5])):
                has_limit = True
            if lower.startswith("order", i) and (i == 0 or not re.match(r"[\w$]", masked[i - 1])) \
                    and re.match(r"order\s+by\b", lower[i:]):
                has_order = True
    return has_limit and not has_order


def _rejected_semantic_set(rec):
    if not rec.get("query", "").strip().lower().startswith("set "):
        return False
    sr = _sr_error_text(rec.get("sr")).lower()
    if "not supported yet" not in sr:
        return False
    q = rec.get("query", "").lower()
    return ("the spark dialect always runs with the default" in sr
            or "cteprecedencepolicy" in q or "cte_precedence_policy" in q)


# Batch 31 fix4: SELECT alias named all or a lateral column alias in GROUP BY ALL runs in the dialect while Spark
# raises MISSING_AGGREGATION / LATERAL_COLUMN_ALIAS_IN_GROUP_BY (docs Known differences).
KNOWN_GROUP_BY_ALL_ALIAS_CASES = {
    ("column-resolution-aggregate", 6),
    ("column-resolution-aggregate", 8),
}
# Batch 31 N62 (audit-b31-native-up.md, item C addendum 3): t2 joined twice without an alias. P31-17 gives the right
# input a generated alias, so t2.col1 reads the left input where Spark reports AMBIGUOUS_REFERENCE (docs Known
# differences, "Rarer forms of the 4.2 extensions"); the qualified USING key t1.col1 resolves since P31-93.
KNOWN_SELF_JOIN_UNALIASED_CASES = {
    ("join-resolution-edge-cases", 10),
    ("join-resolution-edge-cases", 11),
    ("join-resolution-edge-cases", 12),
}
# Batch 31 N62: an ORDER BY on top of HAVING that refers to a column under an aggregate; Spark does not resolve it
# (the comment of the Spark test file), StarRocks runs it (docs Known differences).
KNOWN_ORDER_BY_OVER_HAVING_FILES = {"order-by-and-having-on-top-of-aggregate-with-join"}
# Batch 31 fix4: ROWS window frames over val_long, whose values have ties; the result depends on the peer order,
# which the engines order differently (Spark and StarRocks SQL undefined tie order).
NONDETERMINISTIC_WINDOW_ORDER = {("window", 34), ("window", 36)}


# Batch 31 fix4 (audit-b31-fix4.md section 2): duplicate column names that Spark 4.2 resolves and docs accept as
# Known differences; other ambiguous-column errors stay open:P2.
# Batch 31 R2 fix5 (audit-b31-fix5.md section 3): residual P0 clusters accepted as known/tool after P31-25..37.
TOOL_CONTROL_CHAR_OUTPUT_CASES = {("literals", 31)}
KNOWN_AFTER_CONF_CASES = {("literals", 59), ("literals", 60)}


KNOWN_AMBIGUOUS_DUPLICATES = {
    # ORDER BY over such names reads the FROM clause since P31-97 (order-by 13, having-and-order-by-recursive 26, 28)
    ("group-by-alias", 27),
    ("cte", 50),
    ("union-resolution-edge-cases", 2),
}


# Batch 32: a constant NULL [NOT] IN an empty subquery while spark.sql.legacy.nullInEmptyListBehavior is true. Spark
# folds it to NULL, the dialect always returns false (true for NOT IN). Only these statements, only after that SET,
# and only with exactly these results (docs Known differences).
NULL_IN_EMPTY_CONF = re.compile(r"^set\s+spark\.sql\.legacy\.nullinemptylistbehavior\s*=\s*(\w+)$")
NULL_IN_EMPTY_SUBQUERY = re.compile(r"^select null (not )?in \(select e from [tv]_empty\)$")
NULL_IN_EMPTY_FILE = "subquery/in-subquery/in-null-semantics"


def _is_legacy_null_in_empty(rec):
    m = NULL_IN_EMPTY_SUBQUERY.match(_one_line_query(rec))
    if rec["file"] != NULL_IN_EMPTY_FILE or not m or rec.get("spark") != ["NULL"]:
        return False
    return rec.get("sr") in ((["1"], ["true"]) if m.group(1) else (["0"], ["false"]))


def _one_line_query(rec):
    return re.sub(r"\s+", " ", rec.get("query", "").strip().lower())


def classify_record(rec, obs=None, blocker=None, after_unsupported_conf=False, legacy_null_in_empty=False):
    if obs is None:
        obs = expected.observed_rows([rec])[0]
    row = dict(obs)
    row["category"] = ""
    row["reason"] = ""
    file = rec["file"]
    feature = oos_feature(file)
    if feature:
        row["category"] = "oos:" + feature
        row["reason"] = f"out of scope (batch 31 plan section 2): {feature}"
        row["cluster"] = "oos:" + feature
        return row
    if after_unsupported_conf:
        row["category"] = "known:after-unsupported-conf"
        row["reason"] = "after a rejected semantic SET in the same file; the dialect runs with the default"
        row["cluster"] = "known:after-unsupported-conf"
        return row
    if str(rec.get("spark", "")) == "ERROR INVALID_TEMP_OBJ_REFERENCE":
        row["category"] = "tool:temporary-view-reference"
        row["reason"] = "tool: Spark rejects a permanent view over a temporary view; replay rewrites temporary views as permanent"
        row["cluster"] = "tool:temporary-view-reference"
        return row
    if rec["file"] == "postgreSQL/date" and rec.get("idx") in (48, 49, 50, 51, 52, 53):
        row["category"] = "known:legacy-interval-display"
        row["reason"] = "Spark postgreSQL suite opens legacy intervals and displays date differences as '-1 days'; accepted (docs Known differences)"
        row["cluster"] = "known:legacy-interval-display"
        return row
    if rec["file"] == "postgreSQL/date" and rec.get("idx") in (44, 45, 55):
        row["category"] = "known:date-range"
        row["reason"] = "DATE outside StarRocks' supported range (1..9999): accepted (docs Known differences)"
        row["cluster"] = "known:date-range"
        return row
    if rec["file"] == "postgreSQL/window_part1" and rec.get("idx") in (17, 18) and rec.get("category") == "mismatch":
        row["category"] = "known:ties"
        row["reason"] = "last/first over a frame with peers depends on row order; accepted (docs Known differences)"
        row["cluster"] = "known:ties"
        return row
    if blocker:
        bfile, bidx, bquery = blocker
        if bfile == "conditional-functions" and bidx == 0 and re.match(
                r"^\s*create\s+(?:or\s+replace\s+)?table\b.*\bas\s+select\b", bquery, re.I | re.S):
            row["category"] = "known:ctas-type"
            row["reason"] = "native CTAS converts DOUBLE to DECIMAL(38,9); accepted (docs Known differences)"
            row["cluster"] = "known:ctas-type"
            row["blocker"] = blocker
            return row
        row["category"] = f"blocked:{bfile}:{bidx}"
        row["reason"] = f"blocked by failed setup statement {bfile}:{bidx}"
        row["cluster"] = f"blocked by {bfile}:{bidx}"
        row["blocker"] = blocker
        return row
    cat = rec.get("category")
    kind = rec.get("kind")
    if cat in ("match", "mismatch") and _top_level_limit_without_order(rec.get("query", "")):
        row["category"] = "tool:nondeterministic-limit"
        row["reason"] = "tool: LIMIT without a top-level ORDER BY can return different rows across engines"
        row["cluster"] = "tool:nondeterministic-limit"
        return row
    if cat == "match":
        row["category"] = "match"
        row["reason"] = "matches Spark"
    elif cat == "mismatch":
        if rec["file"] in ("datetime-special", "timestampNTZ/datetime-special"):
            row["category"] = "known:datetime-year-range"
            row["reason"] = "date and timestamp outside years 1..9999: accepted (docs Known differences)"
            row["cluster"] = "known:datetime-year-range"
        elif kind == "error class differs":
            row["category"] = "known:error-class"
            row["reason"] = "P3: error class differs (accepted; docs Known differences)"
        elif kind == "runs where Spark raises":
            if (rec["file"] in ("timestampNTZ/timestamp", "timestampNTZ/timestamp-ansi")
                    and _one_line_query(rec) == "select to_timestamp(1)"):
                row["category"] = "known:timestamp-ntz-timezone"
                row["reason"] = "TIMESTAMP_NTZ session type: to_timestamp(number) differs; accepted (docs Known differences)"
                row["cluster"] = "known:timestamp-ntz-timezone"
            elif rec["file"] == "datetime-parsing-invalid" and "long overflow" in str(rec.get("spark", "")):
                row["category"] = "known:datetime-year-range"
                row["reason"] = "date and timestamp outside years 1..9999 (long overflow): accepted (docs Known differences)"
                row["cluster"] = "known:datetime-year-range"
            elif (rec["file"] == "listagg"
                  and "mismatch_with_distinct_input_unsafe_cast" in str(rec.get("spark", "")).lower()):
                row["category"] = "known:listagg-distinct-unsafe-cast"
                row["reason"] = "listagg(DISTINCT) with DOUBLE/FLOAT/TIMESTAMP: accepted (docs Known differences)"
                row["cluster"] = "known:listagg-distinct-unsafe-cast"
            elif rec["file"] == "listagg" and "x'" in rec.get("query", "").lower():
                row["category"] = "known:listagg-binary"
                row["reason"] = "listagg of a BINARY value keeps it as a string: accepted (docs Known differences)"
                row["cluster"] = "known:listagg-binary"
            elif (rec["file"], rec.get("idx")) in KNOWN_GROUP_BY_ALL_ALIAS_CASES:
                row["category"] = "known:group-by-all-alias"
                row["reason"] = "GROUP BY ALL with a select alias named all or a lateral alias runs: accepted (docs Known differences)"
                row["cluster"] = "known:group-by-all-alias"
            elif (rec["file"], rec.get("idx")) in KNOWN_SELF_JOIN_UNALIASED_CASES:
                row["category"] = "known:self-join-unaliased"
                row["reason"] = ("a table joined with itself without an alias: t.c reads the left input where Spark "
                                 "reports it as ambiguous (docs Known differences)")
                row["cluster"] = "known:self-join-unaliased"
            elif rec["file"] in KNOWN_ORDER_BY_OVER_HAVING_FILES:
                row["category"] = "known:order-by-over-having-aggregate"
                row["reason"] = ("ORDER BY on top of HAVING refers to a column under an aggregate: runs where Spark "
                                 "does not resolve it (docs Known differences)")
                row["cluster"] = "known:order-by-over-having-aggregate"
            else:
                row["category"] = "open:P1"
                row["reason"] = "P1: runs where Spark raises"
        elif kind == "raises where Spark returns rows":
            sr_text = _sr_error_text(rec.get("sr"))
            sr_lower = sr_text.lower()
            if "only found column statistics" in sr_lower:
                row["category"] = "open:native-column-statistics"
                row["reason"] = "native planner error: only found column statistics (see P/b31/open-native.md)"
                row["cluster"] = "open:native-column-statistics"
            elif rec["file"] == "extract" and "unknown table" in sr_lower:
                row["category"] = "unsupported:docs-unsupported"
                row["reason"] = "setup uses INTERVAL value outside date +/- interval (docs Unsupported)"
                row["cluster"] = "unsupported: extract setup interval"
            elif rec["file"] == "percentiles" and "unknown table" in sr_lower:
                row["category"] = "unsupported:docs-unsupported"
                row["reason"] = "setup uses INTERVAL value outside date +/- interval (docs Unsupported)"
                row["cluster"] = "unsupported: percentiles setup interval"
            elif (rec["file"] == "listagg"
                  and ("group_concat requires separator" in sr_lower
                       or "x'" in rec.get("query", "").lower())):
                row["category"] = "known:listagg-binary"
                row["reason"] = "listagg of a BINARY value or delimiter: accepted (docs Known differences)"
                row["cluster"] = "known:listagg-binary"
            elif (rec["file"] == "datetime-parsing-legacy"
                  and "yyyy-dd-ddd" in rec.get("query", "").lower()
                  and "cannot_parse_timestamp" in sr_lower):
                row["category"] = "known:datetime-legacy-parser"
                row["reason"] = "LEGACY yyyy-dd-DDD under ANSI: accepted (docs Known differences)"
                row["cluster"] = "known:datetime-legacy-parser"
            elif ("col`.`a`" in sr_text and "cannot be resolved" in sr_lower
                  and rec["file"] in ("extract-value-nulltype-single-pass", "extract-value-resolution-edge-cases")):
                row["category"] = "known:null-field-access"
                row["reason"] = "field access on a NULL value (4.2): accepted (docs Known differences)"
                row["cluster"] = "known:null-field-access"
            elif (rec["file"] == "extract-value-resolution-edge-cases"
                  and "data type of first column cannot be struct" in sr_lower):
                row["category"] = "known:first-column-type"
                row["reason"] = "the first column of a CREATE TABLE cannot be STRUCT: accepted (docs Known differences)"
                row["cluster"] = "known:first-column-type"
            elif ("must be an aggregate expression or appear in group by clause" in sr_lower
                    and re.search(r"\bgrouping\s+sets\b", rec.get("query", ""), re.I)):
                row["category"] = "known:grouping-sets-unlisted-column"
                row["reason"] = "columns not in any grouping set: accepted (docs Known differences)"
                row["cluster"] = "known:grouping-sets-unlisted-column"
            elif "clause cannot contain grouping" in sr_lower:
                row["category"] = "known:grouping-function-in-having-order-by"
                row["reason"] = "GROUPING/GROUPING_ID outside the select list: accepted (docs Known differences)"
                row["cluster"] = "known:grouping-function-in-having-order-by"
            elif re.search(r"No matching function with signature: (?:first|last)_value_if", sr_text):
                row["category"] = "known:window-filter-first-last"
                row["reason"] = "first_value/last_value with FILTER over a window: accepted (docs Known differences)"
                row["cluster"] = "known:window-filter-first-last"
            elif ((rec["file"], rec.get("idx")) in KNOWN_AMBIGUOUS_DUPLICATES
                    and "is ambiguous" in sr_lower):
                row["category"] = "known:duplicate-column-name"
                row["reason"] = "duplicate column names that Spark 4.2 resolves: accepted (docs Known differences)"
                row["cluster"] = "known:duplicate-column-name"
            elif rec["file"] == "conditional-functions" and rec.get("idx") == 0 and re.match(
                    r"^\s*create\s+(?:or\s+replace\s+)?table\b.*\bas\s+select\b", rec.get("query", ""),
                    re.I | re.S):
                row["category"] = "known:ctas-type"
                row["reason"] = "native CTAS converts DOUBLE to DECIMAL(38,9); accepted (docs Known differences)"
                row["cluster"] = "known:ctas-type"
            elif (rec["file"] in ("timestampNTZ/timestamp", "timestampNTZ/timestamp-ansi")
                    and _one_line_query(rec) == "select to_timestamp(1)"):
                row["category"] = "known:timestamp-ntz-timezone"
                row["reason"] = "TIMESTAMP_NTZ session type: to_timestamp(number) differs; accepted (docs Known differences)"
                row["cluster"] = "known:timestamp-ntz-timezone"
            elif rec["file"] in ("typeCoercion/native/mapZipWith", "typeCoercion/native/mapconcat"):
                row["category"] = "known:map-key-complex-type"
                row["reason"] = "MAP key of ARRAY/MAP/STRUCT is not supported natively: accepted (docs Known differences)"
                row["cluster"] = "known:map-key-complex-type"
            elif (rec["file"] == "string-functions"
                    and ("invalid_parameter_value.charset" in sr_lower
                         or "malformed_character_coding" in sr_lower)):
                row["category"] = "known:encode-legacy-charset"
                row["reason"] = "4.2 legacy javaCharsets/codingErrorAction encode: accepted (docs Known differences)"
                row["cluster"] = "known:encode-legacy-charset"
            elif rec["file"] == "timestampNTZ/datetime-special-ansi":
                row["category"] = "known:datetime-year-range"
                row["reason"] = "date and timestamp outside years 1..9999: accepted (docs Known differences)"
                row["cluster"] = "known:datetime-year-range"
            elif rec["file"] == "charvarchar" and rec.get("query", "").strip().lower().startswith("msck repair table"):
                row["category"] = "known:msck-repair"
                row["reason"] = "MSCK REPAIR TABLE on a StarRocks table: accepted (docs Known differences)"
                row["cluster"] = "known:msck-repair"
            elif (rec["file"] == "timestampNTZ/timestamp-ansi"
                    and "unexpected_input_type" in sr_lower and " - " in rec.get("query", "")):
                row["category"] = "unsupported:docs-unsupported"
                row["reason"] = "timestamp minus string returns an interval (Spark interval result is not supported yet)"
                row["cluster"] = "unsupported: timestamp interval result"
            elif _planner_docs_unsupported(rec):
                row["category"] = "unsupported:docs-unsupported"
                row["reason"] = "planner cannot run it (docs Unsupported): " + _p2_detail_key(rec.get("sr"))
                row["cluster"] = "unsupported: " + _p2_detail_key(rec.get("sr"))
            else:
                row["category"] = "open:P2"
                row["reason"] = "P2: raises where Spark returns rows: " + cluster_label(rec)
        elif kind in ("row order", "row order (unverifiable key)", "rows differ"):
            if _command_output(rec["query"]) in ("DESC", "DESCRIBE", "EXPLAIN", "SHOW"):
                row["category"] = "known:command-output"
                row["reason"] = "command output differs (accepted; docs Known differences)"
            elif kind == "row order (unverifiable key)":
                row["category"] = "tool:order-by-unverifiable-key"
                row["reason"] = "tool: ORDER BY uses a key not in the output; row order cannot be verified"
            elif kind == "row order":
                row["category"] = "open:P0"
                row["reason"] = "P0: row order differs from Spark"
            elif legacy_null_in_empty and _is_legacy_null_in_empty(rec):
                row["category"] = "known:null-in-empty-subquery"
                row["reason"] = ("spark.sql.legacy.nullInEmptyListBehavior=true: a constant NULL [NOT] IN an empty "
                                 "subquery is false/true, not NULL: accepted (docs Known differences)")
                row["cluster"] = "known:null-in-empty-subquery"
            elif (rec["file"], rec.get("idx")) in NONDETERMINISTIC_WINDOW_ORDER:
                row["category"] = "tool:nondeterministic-window-order"
                row["reason"] = "tool: ROWS window frame over a key with ties depends on the peer order"
                row["cluster"] = "tool:nondeterministic-window-order"
            elif (rec["file"], rec.get("idx")) in TOOL_CONTROL_CHAR_OUTPUT_CASES:
                row["category"] = "tool:control-character-output"
                row["reason"] = "tool: values contain literal newline/tab characters; line and column splitting differs"
                row["cluster"] = "tool:control-character-output"
            elif (rec["file"] == "string-functions"
                  and re.match(r"\s*select\s+to_binary\(\s*'\s+'\s*,\s*'utf8'\s*\)\s*$",
                               rec.get("query", ""), re.I)):
                row["category"] = "tool:whitespace-only-output"
                row["reason"] = "tool: the value is only whitespace; both engines return the same space bytes"
                row["cluster"] = "tool:whitespace-only-output"
            elif rec["file"] == "listagg" and "x'" in rec.get("query", "").lower():
                row["category"] = "known:listagg-binary"
                row["reason"] = "listagg of a BINARY value keeps it as a string: accepted (docs Known differences)"
                row["cluster"] = "known:listagg-binary"
            elif rec["file"].startswith("binary"):
                row["category"] = "known:binary-output-style"
                row["reason"] = "BINARY display differs (spark.sql.binaryOutputStyle / hex JSON arrays): accepted (docs Known differences)"
                row["cluster"] = "known:binary-output-style"
            elif rec["file"] == "charvarchar":
                row["category"] = "known:char-padding"
                row["reason"] = "CHAR(n) values are not padded with spaces: accepted (docs Known differences)"
                row["cluster"] = "known:char-padding"
            elif rec["file"] == "timestampNTZ/timestamp-ansi":
                row["category"] = "known:timestamp-ntz-timezone"
                row["reason"] = "TIMESTAMP_NTZ session type and time zone in to_timestamp: accepted (docs Known differences)"
                row["cluster"] = "known:timestamp-ntz-timezone"
            elif (rec["file"] == "timestampNTZ/timestamp"
                  and _one_line_query(rec) == "select to_timestamp(1)"):
                row["category"] = "known:timestamp-ntz-timezone"
                row["reason"] = "TIMESTAMP_NTZ session type: to_timestamp(number) differs; accepted (docs Known differences)"
                row["cluster"] = "known:timestamp-ntz-timezone"
                row["reason"] = "TIMESTAMP_NTZ session type and time zone in to_timestamp: accepted (docs Known differences)"
                row["cluster"] = "known:timestamp-ntz-timezone"
            elif rec["file"] == "typeCoercion/native/concat":
                row["category"] = "known:complex-float-display"
                row["reason"] = "DOUBLE elements of a complex result are shown as E-notation: accepted (docs Known differences)"
                row["cluster"] = "known:complex-float-display"
            elif (rec["file"], rec.get("idx")) in KNOWN_AFTER_CONF_CASES:
                row["category"] = "known:after-unsupported-conf"
                row["reason"] = "after a 4.2 SET the dialect does not apply (consecutiveStringLiterals), default behavior"
                row["cluster"] = "known:after-unsupported-conf"
            elif tool_candidate(rec):
                row["category"] = "tool:float-or-decimal-display"
                row["reason"] = "tool: rows differ only in numeric/timestamp display precision"
            else:
                row["category"] = "open:P0"
                row["reason"] = "P0: result rows differ from Spark"
        else:
            row["category"] = "open:P0"
            row["reason"] = f"P0: mismatch ({kind})"
    elif cat == "unsupported":
        row["category"] = "unsupported:docs-unsupported"
        row["reason"] = "dialect not supported: " + unsupported_key(rec.get("sr"))
    elif cat == "skipped":
        reason = rec.get("reason") or ""
        slug = SKIP_SLUGS.get(reason, re.sub(r"\W+", "-", reason.strip().lower()).strip("-"))
        row["category"] = "tool:skipped-" + slug
        row["reason"] = "replay skipped: " + reason
    else:
        row["category"] = "open:P0"
        row["reason"] = f"unknown replay category {cat}"
    row["cluster"] = cluster_label(rec)
    return row


def classify_records(records):
    obs_by_idx = {(o["file"], o["idx"]): o for o in expected.observed_rows(records)}
    blockers = _build_blockers(records)
    rows = [None] * len(records)
    state = {}
    null_in_empty = {}
    order = sorted(range(len(records)), key=lambda i: (records[i]["file"], records[i].get("idx", 0)))
    for i in order:
        rec = records[i]
        file = rec["file"]
        after = state.get(file, False)
        row = classify_record(rec, obs_by_idx[(file, rec["idx"])], blockers.get((file, rec["idx"])),
                              after_unsupported_conf=after, legacy_null_in_empty=null_in_empty.get(file, False))
        rows[i] = row
        conf = NULL_IN_EMPTY_CONF.match(_one_line_query(rec))
        if conf:
            null_in_empty[file] = conf.group(1) == "true"
        if not after and _rejected_semantic_set(rec):
            state[file] = True
    return rows


def read_records(path):
    opener = gzip.open if path.endswith(".gz") else open
    with opener(path, "rt", encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip()]


def _bucket(row):
    cat = row["category"]
    if cat == "match":
        return "match"
    if cat == "open:P0":
        return "P0"
    if cat == "open:P1":
        return "P1"
    if cat == "open:P2":
        return "P2"
    if cat.startswith("known:"):
        return "P3 known"
    if cat.startswith("unsupported:"):
        return "unsupported"
    if cat.startswith("blocked:"):
        return "blocked"
    if cat.startswith("tool:"):
        return "tool"
    if cat.startswith("oos:"):
        return "oos"
    return "other"


def write_p0p1(path, by_mode):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    cols = ["mode", "file", "idx", "kind", "cluster", "query", "spark", "sr"]
    with open(path, "w", encoding="utf-8") as f:
        f.write("\t".join(cols) + "\n")
        for mode, records in by_mode.items():
            rows = classify_records(records)
            for rec, row in zip(records, rows):
                if row["category"] not in ("open:P0", "open:P1"):
                    continue
                fields = [mode, rec["file"], rec["idx"], rec.get("kind", ""), row.get("cluster", ""),
                          rec["query"], rec.get("spark", ""), rec.get("sr", "")]
                f.write("\t".join(expected.sanitize(str(v), 400) for v in fields) + "\n")


def write_report(path, by_mode):
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    lines = ["# 第 31 批 R0 聚类报告(b30rc1 全量回放)", ""]
    for mode, records in by_mode.items():
        rows = classify_records(records)
        counts = {}
        for row in rows:
            b = _bucket(row)
            counts[b] = counts.get(b, 0) + 1
        in_scope = len(rows) - counts.get("oos", 0)
        lines.append(f"## {mode}")
        lines.append("")
        lines.append(f"total={len(rows)}, in-scope={in_scope}, oos={counts.get('oos', 0)}; "
                     + ", ".join(f"{k}={counts.get(k, 0)}" for k in ("match", "P0", "P1", "P2", "P3 known",
                                                                      "unsupported", "blocked", "tool")))
        lines.append("")
        for bucket in ("P0", "P1", "P2", "P3 known", "unsupported", "blocked", "tool"):
            items = [(row, rec) for row, rec in zip(rows, records) if _bucket(row) == bucket]
            if not items:
                continue
            groups = {}
            for row, rec in items:
                groups.setdefault(row.get("cluster") or row["category"], []).append(rec)
            lines.append(f"### {mode} {bucket} ({len(items)} 条, {len(groups)} 簇)")
            lines.append("")
            lines.append("| 簇 | 数量 | 样本 |")
            lines.append("|---|---|---|")
            for key, recs in sorted(groups.items(), key=lambda kv: (-len(kv[1]), kv[0]))[:20]:
                samples = "; ".join(f"{r['file']}:{r['idx']} `{expected.sanitize(r['query'], 70)}`"
                                    for r in recs[:3])
                if bucket == "blocked":
                    item = next(((row, rec) for row, rec in items if (row.get("cluster") or row["category"]) == key), None)
                    if item and item[0].get("blocker"):
                        b = item[0]["blocker"]
                        samples = f"failed statement `{expected.sanitize(b[2], 90)}`; blocked: {samples}"
                lines.append(f"| {expected.sanitize(key, 100)} | {len(recs)} | {samples} |")
            if len(groups) > 20:
                lines.append(f"| ...其余 {len(groups) - 20} 簇 | {sum(len(v) for k, v in groups.items() if k not in dict(sorted(groups.items(), key=lambda kv: (-len(kv[1]), kv[0]))[:20]))} | |")
            lines.append("")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--input", action="append", default=[], metavar="MODE=PATH", help="replay jsonl(.gz) per mode")
    ap.add_argument("--expected-dir", help="write <dir>/<mode>.tsv expected files")
    ap.add_argument("--report", help="write the markdown cluster report")
    ap.add_argument("--p0p1", help="write the full in-scope P0/P1 list as TSV")
    args = ap.parse_args(argv)
    by_mode = {}
    for spec in args.input:
        mode, _, path = spec.partition("=")
        if not mode or not path:
            sys.exit(f"bad --input {spec!r}, expected MODE=PATH")
        by_mode[mode] = read_records(path)
    if args.expected_dir:
        os.makedirs(args.expected_dir, exist_ok=True)
        for mode, records in by_mode.items():
            rows = classify_records(records)
            errors = expected.validate_expected(rows)
            if errors:
                sys.exit("invalid expected rows for %s: %s" % (mode, errors[:5]))
            expected.write_expected(os.path.join(args.expected_dir, mode + ".tsv"), rows)
            print(f"{mode}: wrote {len(rows)} rows to {os.path.join(args.expected_dir, mode + '.tsv')}")
    if args.report:
        write_report(args.report, by_mode)
        print("wrote", args.report)
    if args.p0p1:
        write_p0p1(args.p0p1, by_mode)
        print("wrote", args.p0p1)
    if not (args.expected_dir or args.report or args.p0p1):
        for mode, records in by_mode.items():
            rows = classify_records(records)
            counts = {}
            for row in rows:
                b = _bucket(row)
                counts[b] = counts.get(b, 0) + 1
            print(mode, len(rows), counts)


if __name__ == "__main__":
    main()
