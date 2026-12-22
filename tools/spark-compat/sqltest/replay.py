#!/usr/bin/env python3
"""Replay Spark's own SQLQueryTestSuite cases (sql-tests/results/*.sql.out) on the StarRocks Spark dialect.

Batch 27 (handbook/plans/active/2026-11-12-spark42-alignment/drafts-p2/audit-b27.md section 2). Each `-- !query`
block of a golden file is sent to StarRocks, in the order of the file, inside a database of its own that is dropped
afterwards, and the result is compared with the golden output:

  match        same rows (or the same error class), see `compare`
  mismatch     different rows, a different error class, an error where Spark returns rows or rows where Spark
               raises an error (the last one is the "runs where Spark raises" kind of batch 26/27)
  unsupported  StarRocks raises "Spark SQL syntax is not supported yet" (or "not supported") for it
  skipped      not sent: unsafe outside the scratch database, a Spark test fixture StarRocks cannot have (UDF
               classes, temporary functions, ...), or it failed only because an earlier setup statement failed

Nothing but the mysql command line client and the Python 3 standard library is needed; it never uses run.py and
never starts Spark. Only the scratch database `<prefix>_<file>` is written, it is dropped with FORCE at the end
(--keep-db keeps it for debugging).

Usage (dev03, from the tree root):

  # assessment only, no StarRocks: statement counts and static skip reasons of the selected files
  python3 tools/spark-compat/sqltest/replay.py --tests <sql-tests dir> --stats

  # replay a subset, Spark 3.5 non-ANSI golden files against spark_version 3.5, ansi off
  python3 tools/spark-compat/sqltest/replay.py --tests <spark-3.5.2>/sql/core/src/test/resources/sql-tests \
      --mode s35 --files limit,window,group-by,array,map,cast --host 200.100.152.126 --out /tmp/replay-s35

  # Spark 4.2 golden files are ANSI (results/), the non-ANSI ones are results/nonansi/ (--mode s42)
  python3 tools/spark-compat/sqltest/replay.py --tests <spark-4.2.0>/sql/core/src/test/resources/sql-tests \
      --mode s42a --files subset:b27 --host 200.100.152.126 --out /tmp/replay-s42a

--mode picks the golden directory and the session: s35 = results/ with spark_version 3.5 and ANSI off, s35a =
results/ansi/ with ANSI on, s42a = results/ (4.2 is ANSI by default), s42 = results/nonansi/. --files takes file
stems relative to that directory (subquery/in-subquery/in-basic works), a glob (window*) or subset:b27 (the subset
of audit-b27.md). --out writes <out>.jsonl (one line per query) and <out>.summary.tsv.
"""
import argparse
import fnmatch
import json
import math
import os
import re
import subprocess
import sys
from decimal import Decimal, InvalidOperation

import expected

# the files audit-b27.md section 2.3 replays: the clauses and functions the dialect covers
SUBSET_B27 = [
    "limit", "window", "group-by", "group-by-ordinal", "order-by-ordinal", "order-by-nulls-ordering", "having",
    "array", "map", "struct", "cast", "try_cast", "null-handling", "null-propagation", "operators", "math",
    "string-functions", "like-all", "like-any", "inline-table", "union", "except", "except-all", "intersect-all",
    "cte", "pivot", "tablesample-negative", "count", "subquery/in-subquery/in-basic",
    "subquery/exists-subquery/exists-basic", "subquery/scalar-subquery/scalar-subquery-predicate",
    "higher-order-functions", "interval", "date", "timestamp", "literals", "comparator", "bitwise",
    "percentiles", "grouping_set", "group-analytics", "natural-join", "inner-join", "outer-join", "using-join",
    "cross-join", "decimalArithmeticOperations", "predicate-functions", "conditional-functions",
]

MODES = {
    "s35": ("", "3.5", "false"),
    "s35a": ("ansi", "3.5", "true"),
    "s42": ("nonansi", "4.2", "false"),
    "s42a": ("", "4.2", "true"),
}


def session_settings(mode, stem):
    """(spark_version, spark_ansi_enabled, extra SET lines for this file).

    Spark's SQLQueryTestSuite runs the postgreSQL/ directory with ANSI and legacy intervals on in both versions,
    independent of the mode's golden directory; no other directory gets these overrides."""
    _, version, ansi = MODES[mode]
    extra = []
    if stem.startswith("postgreSQL/"):
        ansi = "true"
        extra.append("spark.sql.legacy.intervalEnabled = true")
    return version, ansi, extra


# statements that could reach past the scratch database, or Spark test fixtures with no StarRocks counterpart
UNSAFE = [
    (re.compile(r"^\s*(use|set\s+catalog|set\s+schema|set\s+namespace)\b", re.I), "switches database"),
    (re.compile(r"\b(database|schema|namespace|catalog)\b", re.I), "names a database/catalog"),
    (re.compile(r"^\s*(add|list)\s+(jar|file|archive)", re.I), "resource command"),
    (re.compile(r"\bcreate\s+(or\s+replace\s+)?(temporary\s+)?function\b", re.I), "temporary function"),
    (re.compile(r"\b(booleq|boolne|vol)\s*\(", re.I), "Spark test UDF"),
    (re.compile(r"\b(udf|udaf|udtf)\s*\(", re.I), "Spark test UDF"),
    (re.compile(r"\bload\s+data\b", re.I), "LOAD DATA"),
    (re.compile(r"\bset\s+(global|persist)\b", re.I), "global variable"),
]
DDL_DML = re.compile(r"^\s*(create|drop|alter|insert|truncate|delete|update|merge|msck|refresh|analyze|cache|"
                     r"uncache|replace)\b", re.I)
QUALIFIED = re.compile(r"(?<![\w'`\"])`?[A-Za-z_][\w]*`?\.`?[A-Za-z_][\w]*`?(?=\s*(\(|\s|$|,|;))")
SUITE_SCHEMAS = ("temp_view_test", "testviewschm2")
TEMP_VIEW_TEST_STMT = re.compile(
    r"^\s*(?:create\s+(?:schema|database)\s+(?:if\s+not\s+exists\s+)?(?:temp_view_test|testviewschm2)"
    r"|drop\s+(?:schema|database)\s+(?:if\s+exists\s+)?(?:temp_view_test|testviewschm2)(?:\s+cascade)?"
    r"|use\s+(?:temp_view_test|testviewschm2))\b", re.I)
TEMP_VIEW = re.compile(r"\bcreate\s+(or\s+replace\s+)?(global\s+)?temp(orary)?\s+view\b", re.I)
UNSUPPORTED = re.compile(r"not supported", re.I)
# A limit of the StarRocks planner, not a rejection of the dialect: Spark 3.5 rejects the statement as well and Spark
# 4.2 returns rows, so the record compares the two outcomes (classify.py PLANNER_DOC_PATTERNS names the 4.2 rows).
PLANNER_LIMIT = re.compile(r"Correlated subquery with UNION, INTERSECT or EXCEPT is not supported", re.I)
ERROR_CLASS = re.compile(r"\[([A-Z_][A-Z0-9_]*(?:\.[A-Z_][A-Z0-9_]*)*)\]")
NOT_FOUND = re.compile(r"Unknown table|not found|cannot be found|cannot be resolved|does not exist", re.I)


def same_error_class(msg, expected_error):
    """True when the SR error message carries the error class Spark's golden error has."""
    if not expected_error:
        return False
    m = ERROR_CLASS.search(msg)
    return m is not None and (m.group(1) == expected_error[1]
                              or expected_error[1].startswith(m.group(1) + "."))


def is_dialect_rejection(msg):
    """True for the dialect's own 'not supported in the Spark dialect' rejections."""
    low = msg.lower()
    return "spark dialect" in low or "not supported yet" in low


def is_unsupported(msg, expected_error):
    """True when the SR error says that a feature is missing, rather than being an error to compare with Spark's."""
    if not UNSUPPORTED.search(msg) or PLANNER_LIMIT.search(msg):
        return False
    return is_dialect_rejection(msg) or not same_error_class(msg, expected_error)


def parse_golden(path):
    """The -- !query blocks of a .sql.out file: query, schema, output lines."""
    blocks, cur, section = [], None, None
    with open(path, encoding="utf-8", errors="replace", newline="") as f:
        content = f.read()
    # split only on '\n': a value in Spark's golden output can contain a raw '\r' or '\n'
    for line in content.split("\n"):
        if line == "-- !query":
            cur = {"query": [], "schema": [], "output": []}
            blocks.append(cur)
            section = "query"
        elif line == "-- !query schema":
            section = "schema"
        elif line == "-- !query output":
            section = "output"
        elif cur is not None:
            cur[section].append(line)
    for b in blocks:
        b["query"] = "\n".join(b["query"]).strip()
        b["schema"] = "\n".join(b["schema"]).strip()
        while b["output"] and b["output"][-1] == "":
            b["output"].pop()
    return blocks


def strip_comments(text):
    """Remove SQL comments outside quoted strings, keeping newlines so a line comment cannot hide later lines."""
    out, i, n = [], 0, len(text)
    while i < n:
        c = text[i]
        if c in "'\"`":
            q = c
            out.append(c)
            i += 1
            while i < n:
                out.append(text[i])
                if text[i] == "\\" and q == "'" and i + 1 < n:
                    out.append(text[i + 1])
                    i += 2
                    continue
                if text[i] == q:
                    i += 1
                    break
                i += 1
            continue
        if c == "-" and i + 1 < n and text[i + 1] == "-":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if c == "/" and i + 1 < n and text[i + 1] == "*":
            if i + 2 < n and text[i + 2] == "+":
                j = text.find("*/", i + 3)
                if j < 0:
                    return text
                out.append(text[i:j + 2])
                i = j + 2
                continue
            depth, i = 1, i + 2
            while i < n and depth:
                if text[i] == "/" and i + 1 < n and text[i + 1] == "*":
                    depth += 1
                    i += 2
                    continue
                if text[i] == "*" and i + 1 < n and text[i + 1] == "/":
                    depth -= 1
                    i += 2
                    continue
                if text[i] == "\n":
                    out.append("\n")
                i += 1
            if depth:
                return text
            continue
        out.append(c)
        i += 1
    return "".join(out)


def spark_error(output):
    """(exception, error class or first message line) when the golden output is an error, else None."""
    if not output or not re.match(r"^[a-z][\w]*(\.[\w$]+)+(Exception|Error)\b", output[0]):
        return None
    text = "\n".join(output[1:])
    m = re.search(r'"errorClass"\s*:\s*"([^"]+)"', text)
    if m:
        return output[0], m.group(1)
    m = ERROR_CLASS.search(text)
    return output[0], m.group(1) if m else (output[1] if len(output) > 1 else "")


PRIMITIVE = re.compile(r"(interval (year|month|day|hour|minute|second)( to (year|month|day|hour|minute|second))?|"
                       r"interval|boolean|tinyint|smallint|bigint|int|float|double|string|binary|date|timestamp_ntz|"
                       r"timestamp_ltz|timestamp|void|decimal\(\d+,\d+\)|varchar\(\d+\)|char\(\d+\)|"
                       r"variant|null)", re.I)


def parse_type(text, i):
    """The end of the Spark type that starts at text[i] (a schema string of SQLQueryTestSuite), or -1."""
    low = text.lower()
    for head, kind in (("array<", "array"), ("map<", "map"), ("struct<", "struct")):
        if low.startswith(head, i):
            j = i + len(head)
            if kind == "array":
                j = parse_type(text, j)
            elif kind == "map":
                j = parse_type(text, j)
                if j < 0 or text[j] != ",":
                    return -1
                j = parse_type(text, j + 1)
            else:
                while j >= 0 and j < len(text) and text[j] != ">":
                    j = field_end(text, j)
                    if j >= 0 and j < len(text) and text[j] == ",":
                        j += 1
            return j + 1 if 0 <= j < len(text) and text[j] == ">" else -1
    m = PRIMITIVE.match(text, i)
    return m.end() if m else -1


def field_end(text, i):
    """name:type starting at i: the first ':' after which a type parses and is followed by ',' or '>'."""
    k = text.find(":", i)
    while k >= 0:
        j = parse_type(text, k + 1)
        if j >= 0 and (j == len(text) or text[j] in ",>"):
            return j
        k = text.find(":", k + 1)
    return -1


def column_types(schema):
    if not schema.startswith("struct<") or not schema.endswith(">"):
        return []
    types, i = [], len("struct<")
    while i < len(schema) - 1:
        j = field_end(schema, i)
        if j < 0:
            return []
        k = schema.find(":", i)
        while k >= 0 and parse_type(schema, k + 1) != j:
            k = schema.find(":", k + 1)
        types.append(schema[k + 1:j].lower())
        i = j + 1 if j < len(schema) and schema[j] == "," else j
        if schema[j:] == ">":
            break
    return types


def unescape(value):
    """The mysql client prints \\, a tab, a newline, a carriage return and NUL escaped in batch mode."""
    return re.sub(r"\\(.)", lambda m: {"n": "\n", "r": "\r", "t": "\t", "0": "\0", "\\": "\\"}.get(
        m.group(1), m.group(0)), value)


def _norm_hash(text):
    return re.sub(r"#\d+", "#x", text)


def same_raw_output(spark_rows, sr_rows):
    """Golden output text comparison for rows whose strings contain newlines: Spark's golden file holds the raw
    row text, so a value newline breaks the line into fragments that must be joined back with a newline."""
    exp = "\n".join(_norm_hash(x.rstrip(" ")) for x in spark_rows)
    act = "\n".join(_norm_hash("\t".join(unescape(v) for v in row.rstrip(" ").split("\t"))) for row in sr_rows)
    return exp == act


SPECIAL = {"nan": "nan", "infinity": "inf", "inf": "inf", "-infinity": "-inf", "-inf": "-inf"}


def sort_map_entries(text):
    """Sort the key:value entries of each {...} map, so key display order does not decide equality."""
    def skip_quoted(s, i):
        q = s[i]
        i += 1
        while i < len(s):
            if s[i] == "\\":
                i += 2
                continue
            if s[i] == q:
                return i + 1
            i += 1
        return i
    out, i = [], 0
    while i < len(text):
        ch = text[i]
        if ch in "'\"":
            j = skip_quoted(text, i)
            out.append(text[i:j])
            i = j
            continue
        if ch != "{":
            out.append(ch)
            i += 1
            continue
        depth, j = 0, i
        while j < len(text):
            c = text[j]
            if c in "'\"":
                j = skip_quoted(text, j)
                continue
            if c == "{":
                depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    break
            j += 1
        if j >= len(text):
            out.append(text[i:])
            break
        inner = text[i + 1:j]
        parts, cur, dep, k = [], [], 0, 0
        while k < len(inner):
            c = inner[k]
            if c in "'\"":
                k2 = skip_quoted(inner, k)
                cur.append(inner[k:k2])
                k = k2
                continue
            if c in "{([":
                dep += 1
            elif c in "})]":
                dep -= 1
            if c == "," and dep == 0:
                parts.append("".join(cur).strip())
                cur = []
            else:
                cur.append(c)
            k += 1
        if cur or parts:
            parts.append("".join(cur).strip())
        parts = sorted(sort_map_entries(p) for p in parts)
        out.append("{" + ",".join(parts) + "}")
        i = j + 1
    return "".join(out)


def same_value(spark, sr, typ):
    if spark == sr:
        return True
    if spark == "NULL" or sr == "NULL":
        return False
    if typ == "boolean":
        return {"1": "true", "0": "false"}.get(sr, sr) == spark
    if typ in ("double", "float") or typ.startswith("decimal") or typ in ("bigint", "int", "smallint", "tinyint"):
        a, b = SPECIAL.get(spark.lower()), SPECIAL.get(sr.lower())
        if a or b:
            return a == b
        try:
            if typ in ("double", "float"):
                x, y = float(spark), float(sr)
                tol = 1e-6 if typ == "float" else 1e-12
                return x == y or math.isclose(x, y, rel_tol=tol, abs_tol=0.0)
            return Decimal(spark) == Decimal(sr)
        except (ValueError, InvalidOperation):
            return False
    if typ.startswith("timestamp"):
        norm = lambda v: re.sub(r"\.?0+$", "", v) if "." in v else v
        return norm(spark) == norm(sr)
    if typ.startswith(("array", "map", "struct")):
        def squash(v):
            if typ.startswith("map<") or (typ.startswith("array<") and "map<" in typ):
                v = sort_map_entries(v)
            v = re.sub(r"\s+", "", v).replace("NaN", "nan").replace("Infinity", "inf")
            v = re.sub(r'"(\d{4}-\d\d-\d\d(\d\d:\d\d:\d\d(\.\d+)?)?)"', r"\1", v)
            v = re.sub(r"(?<![\w.])(-?\d+)\.0(?![\d])", r"\1", v)
            return v.replace(":true", ":1").replace(":false", ":0").replace("[true", "[1").replace("[false", "[0")\
                .replace(",true", ",1").replace(",false", ",0")
        return squash(spark) == squash(sr)
    return False


def same_rows(spark_rows, sr_rows, types, ordered):
    if len(spark_rows) != len(sr_rows):
        return False
    def row_eq(a, b):
        ca = [_norm_hash(x) for x in a.rstrip(" ").split("\t")]
        cb = [_norm_hash(unescape(v)) for v in b.rstrip(" ").split("\t")]
        if len(ca) != len(cb):
            return False
        return all(same_value(x, y, types[i] if i < len(types) else "") for i, (x, y) in enumerate(zip(ca, cb)))
    if ordered:
        return all(row_eq(a, b) for a, b in zip(spark_rows, sr_rows))
    rest = list(sr_rows)
    for a in spark_rows:
        for i, b in enumerate(rest):
            if row_eq(a, b):
                del rest[i]
                break
        else:
            return False
    return True


def top_level_order_by(query):
    """An ORDER BY outside parentheses: Spark's golden output keeps that order, any other output is sorted."""
    text = re.sub(r"'(?:[^'\\]|\\.)*'", "''", query)
    depth = 0
    for i, ch in enumerate(text):
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif depth == 0 and re.match(r"order\s+by\b", text[i:i + 12], re.I) and (i == 0 or not text[i - 1].isalnum()):
            return True
    return False


def terminate_statement(query):
    """Append the terminator on a new line so a trailing `--` comment does not comment it out."""
    return query.rstrip().rstrip(";") + "\n;"


def result_lines(section):
    """The output lines of a query section; an empty line is an empty string row (mysql -B), not padding."""
    return list(section)


def _mask_literals(text):
    out, quote, i = [], None, 0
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


def column_names(schema):
    if not schema.startswith("struct<") or not schema.endswith(">"):
        return []
    names, i = [], len("struct<")
    while i < len(schema) - 1:
        j = field_end(schema, i)
        if j < 0:
            return []
        k = schema.find(":", i)
        while k >= 0 and parse_type(schema, k + 1) != j:
            k = schema.find(":", k + 1)
        if k < 0:
            return []
        names.append(schema[i:k].strip().strip("`").lower())
        i = j + 1 if j < len(schema) and schema[j] == "," else j
        if schema[j:] == ">":
            break
    return names


def order_by_indices(query, schema):
    """Output column indices of a top-level ORDER BY made only of output ordinals/names, else None."""
    masked = _mask_literals(query)
    depth, start = 0, None
    i = 0
    while i < len(masked):
        ch = masked[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif depth == 0 and masked[i:i + 2].lower() == "or" and (i == 0 or not re.match(r"[\w$]", masked[i - 1])):
            m = re.match(r"order\s+by\b", masked[i:], re.I)
            if m:
                start = i + m.end()
                break
        i += 1
    if start is None:
        return None
    depth, end = 0, len(masked)
    i = start
    while i < len(masked):
        ch = masked[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif depth == 0:
            m = re.match(r"(?:limit|offset|fetch|window|union|except|intersect)\b", masked[i:], re.I)
            if m and (i == 0 or not re.match(r"[\w$]", masked[i - 1])):
                end = i
                break
        i += 1
    clause = query[start:end]
    names = column_names(schema)
    keys = []
    for item in _split_top_level(clause):
        s = re.sub(r"\s+nulls\s+(?:first|last)\s*$", "", item.strip(), flags=re.I)
        s = re.sub(r"\s+(?:asc|desc)\s*$", "", s, flags=re.I).strip()
        if re.fullmatch(r"\d+", s):
            n = int(s)
            if not 1 <= n <= len(names):
                return None
            keys.append(n - 1)
        else:
            name = s.strip("`").lower()
            if name not in names:
                return None
            keys.append(names.index(name))
    return keys or None


def _row_key(row, keys, types, is_sr):
    cells = [unescape(v) for v in row.split("\t")] if is_sr else row.split("\t")
    return [(types[k] if k < len(types) else "", cells[k] if k < len(cells) else "") for k in keys]


def _key_equal(a, b):
    return len(a) == len(b) and all(same_value(x, y, t) for (t, x), (_, y) in zip(a, b))


def _key_segments(rows, keys, types, is_sr):
    segs, cur_rows, prev = [], [], None
    for row in rows:
        key = _row_key(row, keys, types, is_sr)
        if cur_rows and not _key_equal(prev, key):
            segs.append((prev, cur_rows))
            cur_rows = []
        if not cur_rows:
            prev = key
        cur_rows.append(row)
    if cur_rows:
        segs.append((prev, cur_rows))
    return segs


def same_ordered_segments(spark_rows, sr_rows, types, keys):
    """ORDER BY comparison: rows with equal sort keys (all output columns) may be in any order within a segment."""
    if not keys or len(spark_rows) != len(sr_rows):
        return False
    sg = _key_segments(spark_rows, keys, types, False)
    rg = _key_segments(sr_rows, keys, types, True)
    if len(sg) != len(rg):
        return False
    for (sk, srows), (rk, rrows) in zip(sg, rg):
        if not _key_equal(sk, rk):
            return False
        if not same_rows(srows, rrows, types, False):
            return False
    return True


def static_skip(query, db):
    if TEMP_VIEW_TEST_STMT.match(query):
        return None
    for pattern, reason in UNSAFE:
        if pattern.search(query):
            return reason
    if DDL_DML.match(query):
        body = re.sub(r"'(?:[^'\\]|\\.)*'|\"(?:[^\"\\]|\\.)*\"", "''", query)
        suite_query = any(s in query.lower() for s in SUITE_SCHEMAS)
        for m in QUALIFIED.finditer(body):
            name = m.group(0).strip("`").lower()
            if name.startswith(db.lower() + ".") or any(name.startswith(s + ".") for s in SUITE_SCHEMAS):
                continue
            if suite_query and m.start() > 0 and body[m.start() - 1] == ".":
                continue
            return "qualified name in DDL/DML"
    return None


CREATE_TABLE = re.compile(r"^\s*create\s+(or\s+replace\s+)?table\b", re.I)
CTAS_BODY = re.compile(r"\bas\s*(\(|select\b|with\b|from\b|values\b|table\b)", re.I)
CREATE_TABLE_COLS = re.compile(r"^\s*create\s+(?:or\s+replace\s+)?table\s+(?:if\s+not\s+exists\s+)?"
                               r"`?([A-Za-z_][\w]*)`?\s*\(", re.I)
FIRST_COL_BAD = re.compile(r"^\s*(?:float|double|real|map\s*<|array\s*<)", re.I)
INSERT_TARGET = re.compile(r"^(\s*insert\s+(?:into|overwrite)\s+(?:table\s+)?)`?([A-Za-z_][\w]*)`?"
                           r"(\s*(?:\([^)]*\))?)(\s+values\b)(.*)$", re.I | re.S)
DROP_TABLE = re.compile(r"^\s*drop\s+table\s+(if\s+exists\s+)?`?([A-Za-z_][\w]*)`?\s*;?\s*$", re.I)
TRUNCATE_TABLE = re.compile(r"^(\s*truncate\s+(?:table\s+)?)`?([A-Za-z_][\w]*)`?(\s*;?\s*)$", re.I | re.S)
ALLOW_ALIAS = "spark_allow_auto_generated_alias_for_view"


def _split_top_level(text, sep=","):
    parts, cur, depth, quote = [], [], 0, None
    for ch in text:
        if quote:
            cur.append(ch)
            if ch == quote:
                quote = None
        elif ch in "'\"`":
            quote = ch
            cur.append(ch)
        elif ch in "(<":
            depth += 1
            cur.append(ch)
        elif ch in ")>":
            depth = max(0, depth - 1)
            cur.append(ch)
        elif ch == sep and depth == 0:
            parts.append("".join(cur))
            cur = []
        else:
            cur.append(ch)
    if cur:
        parts.append("".join(cur))
    return [p.strip() for p in parts if p.strip()]


def _col_name(defn):
    s = defn.strip()
    if s.startswith("`"):
        j = s.find("`", 1)
        return s[:j + 1] if j > 0 else s.split()[0]
    return re.split(r"\s+", s, maxsplit=1)[0]


def _create_table_columns(query):
    """(name, defs, names, types, rest) of CREATE TABLE name (...), or None."""
    m = CREATE_TABLE_COLS.match(query)
    if not m:
        return None
    open_idx = m.end() - 1
    depth, quote, close_idx = 0, None, None
    for i in range(open_idx, len(query)):
        ch = query[i]
        if quote:
            if ch == quote:
                quote = None
        elif ch in "'\"`":
            quote = ch
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                close_idx = i
                break
    if close_idx is None:
        return None
    defs = _split_top_level(query[open_idx + 1:close_idx])
    names, types = [], []
    for d in defs:
        nm = _col_name(d)
        names.append(nm)
        types.append(d[len(nm):].strip())
    return m.group(1), defs, names, types, query[close_idx + 1:]


def _add_replication(sql, replication_num):
    if replication_num and CREATE_TABLE.match(sql) and not re.search(r"\btblproperties\b", sql, re.I):
        props = f" TBLPROPERTIES ('replication_num' = '{replication_num}') "
        body = sql.rstrip().rstrip(";")
        m = CTAS_BODY.search(body)
        return body[:m.start()] + props + body[m.start():] if m else body + props
    return sql


def _prefix_values_tuples(text, prefix):
    out, depth, quote = [], 0, None
    for ch in text:
        out.append(ch)
        if quote:
            if ch == quote:
                quote = None
        elif ch in "'\"`":
            quote = ch
        elif ch == "(":
            if depth == 0:
                out.append(prefix)
            depth += 1
        elif ch == ")":
            depth = max(0, depth - 1)
    return "".join(out)


def _rewrite_insert(query, tables):
    m = INSERT_TARGET.match(query)
    if not m:
        return None
    prefix, name, collist, values_kw, rest = m.groups()
    base = tables.get(name.lower())
    if not base:
        return None
    collist = collist.strip()
    if collist:
        inner = collist[1:-1].strip()
        new_collist = f" (__replay_id, {inner})" if inner else " (__replay_id)"
    else:
        new_collist = ""
    return f"{prefix}{base}{new_collist}{values_kw}{_prefix_values_tuples(rest, '0, ')}"


def rewrite(query, replication_num, replay_tables=None):
    """Temporary views become permanent views of the scratch database, wrapped by
    spark_allow_auto_generated_alias_for_view (Spark temporary views do not check generated aliases). A CREATE TABLE
    whose first column cannot be an OLAP key (FLOAT/DOUBLE/REAL/MAP/ARRAY) becomes a base table with a leading
    __replay_id BIGINT column plus a view with the original name and columns; INSERTs target the base table with a
    leading 0 id. A normal new table gets replication_num (a test cluster has fewer backends than the default 3)."""
    changed = False
    rewritten = query
    if TEMP_VIEW.search(rewritten):
        rewritten = TEMP_VIEW.sub(lambda m: "CREATE OR REPLACE VIEW" if m.group(1) else "CREATE VIEW", rewritten)
        rewritten = (f"set {ALLOW_ALIAS} = true; " + rewritten.strip().rstrip(";")
                     + f"; set {ALLOW_ALIAS} = false")
        changed = True
    elif CREATE_TABLE.match(rewritten):
        parsed = _create_table_columns(rewritten)
        if parsed and parsed[3] and FIRST_COL_BAD.match(parsed[3][0]):
            name, defs, names, _, rest = parsed
            base = name + "__replay_base"
            base_ddl = _add_replication(f"CREATE TABLE {base} (__replay_id BIGINT, {', '.join(defs)}){rest}",
                                        replication_num)
            view_ddl = f"CREATE VIEW {name} AS SELECT {', '.join(names)} FROM {base}"
            rewritten = base_ddl + "; " + view_ddl
            if replay_tables is not None:
                replay_tables[name.lower()] = base
            changed = True
        else:
            new_sql = _add_replication(rewritten, replication_num)
            changed = new_sql != rewritten
            rewritten = new_sql
    if not changed and replay_tables:
        dm = DROP_TABLE.match(rewritten)
        if dm and dm.group(2).lower() in replay_tables:
            name = dm.group(2)
            base = replay_tables[name.lower()]
            rewritten = f"DROP VIEW IF EXISTS {name}; DROP TABLE IF EXISTS {base}"
            changed = True
        else:
            tm = TRUNCATE_TABLE.match(rewritten)
            if tm and tm.group(2).lower() in replay_tables:
                rewritten = f"{tm.group(1)}{replay_tables[tm.group(2).lower()]}{tm.group(3)}"
                changed = True
            else:
                ins = _rewrite_insert(rewritten, replay_tables)
                if ins:
                    rewritten = ins
                    changed = True
    return rewritten, changed


def file_settings(inputs_path):
    """--SET k=v lines of the input file (the golden file was produced with them)."""
    sets = []
    if os.path.exists(inputs_path):
        with open(inputs_path, encoding="utf-8", errors="replace") as f:
            for line in f:
                m = re.match(r"^--SET\s+(.*)$", line.strip())
                if m:
                    sets.extend(s.strip() for s in m.group(1).split(",") if "=" in s)
    return sets


def mysql(args, script, timeout):
    cmd = ["mysql", "-h", args.host, "-P", str(args.port), "-u", args.user, "-n", "--force", "-N", "-B"]
    if args.password:
        cmd.append("-p" + args.password)
    p = subprocess.run(cmd, input=script, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8",
                       errors="replace", timeout=timeout)
    return p.stdout


def setup_tables(db, data_dir, text):
    """The tables SQLQueryTestSuite.createTestTables makes, in the scratch database. StarRocks (native dialect) DDL:
    a table cannot start with an ARRAY or MAP column, so arraydata and mapdata are views over a table with an id."""
    props = "properties ('replication_num' = '1')"
    stmts = [
        f"create table {db}.testdata (`key` int, `value` string) duplicate key(`key`) distributed by hash(`key`) "
        f"buckets 1 {props}",
        f"insert into {db}.testdata values " + ", ".join(f"({i}, '{i}')" for i in range(1, 101)),
        f"create table {db}.arraydata_t (id int, arraycol array<int>, nestedarraycol array<array<int>>) "
        f"duplicate key(id) distributed by hash(id) buckets 1 {props}",
        f"insert into {db}.arraydata_t values (1, [1, 2, 3], [[1, 2, 3]]), (2, [2, 3, 4], [[2, 3, 4]])",
        f"create view {db}.arraydata as select arraycol, nestedarraycol from {db}.arraydata_t",
        f"create table {db}.mapdata_t (id int, mapcol map<int, string>) duplicate key(id) distributed by hash(id) "
        f"buckets 1 {props}",
        f"insert into {db}.mapdata_t values (1, map{{1:'a1', 2:'b1', 3:'c1', 4:'d1', 5:'e1'}}), "
        f"(2, map{{1:'a2', 2:'b2', 3:'c2', 4:'d2'}}), (3, map{{1:'a3', 2:'b3', 3:'c3'}}), (4, map{{1:'a4', 2:'b4'}}), "
        f"(5, map{{1:'a5'}})",
        f"create view {db}.mapdata as select mapcol from {db}.mapdata_t",
    ]
    tenk_cols = ("unique1 int, unique2 int, two int, four int, ten int, twenty int, hundred int, thousand int, "
                 "twothousand int, fivethous int, tenthous int, odd int, even int, stringu1 string, "
                 "stringu2 string, string4 string")
    loads = [("aggtest", "agg.data", "a int, b float"), ("onek", "onek.data", tenk_cols),
             ("tenk1", "tenk.data", tenk_cols)]
    for table, data, cols in loads:
        path = os.path.join(data_dir or "", data)
        if not data_dir or not os.path.exists(path) or not re.search(r"\b%s\b" % table, text, re.I):
            continue
        kinds = [c.split()[1] for c in cols.split(", ")]
        first = cols.split()[0]
        stmts.append(f"create table {db}.{table} ({cols}) duplicate key({first}) distributed by hash({first}) "
                     f"buckets 1 {props}")
        rows = []
        with open(path) as f:
            for line in f:
                vals = line.rstrip("\n").split("\t")
                rows.append("(" + ", ".join("NULL" if v == "\\N" else (v if k != "string" else
                            "'" + v.replace("'", "''") + "'") for v, k in zip(vals, kinds)) + ")")
        for i in range(0, len(rows), 1000):
            stmts.append(f"insert into {db}.{table} values " + ", ".join(rows[i:i + 1000]))
    return stmts


def run_file(args, stem, golden, inputs, mode):
    version, ansi, extra_settings = session_settings(mode, stem)
    db = re.sub(r"\W", "_", f"{args.db_prefix}_{stem}").lower()[:60]
    blocks = parse_golden(golden)
    queries = [strip_comments(b["query"]) for b in blocks]
    suite_schemas = [s for s in SUITE_SCHEMAS if any(s in q.lower() for q in queries)]
    init = ["set sql_dialect = 'starrocks'", f"drop database if exists {db} force", f"create database {db}",
            f"use {db}", f"set query_timeout = {args.query_timeout}",
            # SparkFunSuite fixes the JVM time zone of every golden file
            "set time_zone = 'America/Los_Angeles'"]
    if suite_schemas:
        init[1:1] = [f"drop database if exists {s} force" for s in suite_schemas]
    text = " ".join(queries)
    init += setup_tables(db, args.data_dir, text) if not args.no_tables else []
    init += ["set sql_dialect = 'spark'", f"set spark_version = '{version}'", f"set spark_ansi_enabled = {ansi}"]
    init += ["set " + s for s in file_settings(inputs)]
    if stem.startswith("postgreSQL/"):
        init.append("set spark_ansi_enabled = true")
    init += ["set " + s for s in extra_settings]
    script = [s + ";" for s in init] + ["select '@@INIT';"]
    plan = []
    replay_tables = {}
    for i, b in enumerate(blocks):
        query_text = queries[i]
        reason = static_skip(query_text, db)
        query, rewritten = rewrite(query_text, args.replication_num, replay_tables if reason is None else None)
        plan.append((reason, query, rewritten))
        if reason is None:
            script.append(f"select '@@Q{i}';")
            script.append(terminate_statement(query))
    script.append("select '@@END';")
    try:
        out = mysql(args, "\n".join(script) + "\n", args.timeout)
    finally:
        if not args.keep_db:
            cleanup = f"set sql_dialect = 'starrocks'; use {db}; drop database if exists {db} force;"
            for s in suite_schemas:
                cleanup += f" drop database if exists {s} force;"
            mysql(args, cleanup + "\n", 120)
    sections, cur = {}, "PRE"
    for line in out.split("\n"):
        m = re.match(r"^@@(INIT|END|Q\d+)$", line)
        if m:
            cur = m.group(1)
            sections[cur] = []
        else:
            sections.setdefault(cur, []).append(line)
    init_errors = [l for l in sections.get("PRE", []) if l.startswith("ERROR")]
    results, failed_setup = [], set()
    for i, b in enumerate(blocks):
        reason, query, rewritten = plan[i]
        rec = {"file": stem, "idx": i, "query": b["query"], "rewritten": rewritten}
        expected_error = spark_error(b["output"])
        rec["spark"] = ("ERROR " + expected_error[1]) if expected_error else b["output"][:20]
        if reason:
            rec.update(category="skipped", reason=reason)
            results.append(rec)
            continue
        lines = result_lines(sections.get(f"Q{i}", []))
        errors = [l for l in lines if re.match(r"^ERROR \d+ \(\w+\)", l)]
        if errors:
            msg = re.sub(r"^ERROR \d+ \(\w+\)( at line \d+)?: ", "", errors[-1])
            rec["sr"] = "ERROR " + msg[:400]
            ddl = re.match(r"^\s*create\b.*?\b(view|table)\s+(if\s+not\s+exists\s+)?`?(\w+)", query, re.I | re.S)
            if ddl and not expected_error:
                failed_setup.add(ddl.group(3).lower())
            if is_unsupported(msg, expected_error):
                rec["category"] = "unsupported"
            elif NOT_FOUND.search(msg) and any(re.search(r"\b%s\b" % re.escape(n), query, re.I)
                                               for n in failed_setup):
                rec.update(category="skipped", reason="depends on a failed setup statement")
            elif expected_error:
                same = same_error_class(msg, expected_error)
                rec["category"] = "match" if same else "mismatch"
                rec["kind"] = None if same else "error class differs"
            else:
                rec.update(category="mismatch", kind="raises where Spark returns rows")
        else:
            rec["sr"] = lines[:20]
            if re.match(r"^\s*(set|reset)\b", b["query"], re.I) and not expected_error:
                # Spark echoes the key and value; StarRocks maps or ignores the key (SparkConfMapper)
                rec.update(category="match", kind="SET accepted")
            elif expected_error:
                rec.update(category="mismatch", kind="runs where Spark raises")
            else:
                ordered = top_level_order_by(query)
                types = column_types(b["schema"])
                if same_rows(b["output"], lines, types, ordered):
                    rec["category"] = "match"
                elif same_raw_output(b["output"], lines):
                    rec["category"] = "match"
                elif ordered:
                    keys = order_by_indices(query, b["schema"])
                    if keys is not None and same_ordered_segments(b["output"], lines, types, keys):
                        rec["category"] = "match"
                    elif same_rows(b["output"], lines, types, False):
                        if keys is None:
                            rec.update(category="mismatch", kind="row order (unverifiable key)")
                        else:
                            rec.update(category="mismatch", kind="row order")
                    else:
                        rec.update(category="mismatch", kind="rows differ")
                else:
                    rec.update(category="mismatch", kind="rows differ")
        results.append(rec)
    return results, init_errors


def select_files(results_dir, spec):
    all_stems = []
    for root, _, files in os.walk(results_dir):
        rel = os.path.relpath(root, results_dir)
        for f in files:
            if f.endswith(".sql.out"):
                stem = f[:-len(".sql.out")]
                all_stems.append(stem if rel == "." else os.path.join(rel, stem))
    if spec is None:
        return sorted(s for s in all_stems if os.sep not in s or True)
    wanted = []
    for part in spec.split(","):
        part = part.strip()
        names = SUBSET_B27 if part == "subset:b27" else [part]
        for name in names:
            wanted.extend(sorted(s for s in all_stems if fnmatch.fnmatch(s, name)))
    return list(dict.fromkeys(wanted))


def stats(args, results_dir, inputs_dir, stems):
    total = {"files": 0, "queries": 0, "errors": 0, "temp_views": 0, "skipped": 0}
    reasons = {}
    for stem in stems:
        blocks = parse_golden(os.path.join(results_dir, stem + ".sql.out"))
        total["files"] += 1
        total["queries"] += len(blocks)
        for b in blocks:
            if spark_error(b["output"]):
                total["errors"] += 1
            if TEMP_VIEW.search(b["query"]):
                total["temp_views"] += 1
            r = static_skip(b["query"], "scratch")
            if r:
                total["skipped"] += 1
                reasons[r] = reasons.get(r, 0) + 1
    print("\t".join(f"{k}={v}" for k, v in total.items()))
    for r, n in sorted(reasons.items(), key=lambda x: -x[1]):
        print(f"skip\t{r}\t{n}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--tests", required=True, help="the sql-tests directory (inputs/ and results/)")
    ap.add_argument("--data-dir", help="test-data/postgresql of the same Spark source (aggtest, onek, tenk1)")
    ap.add_argument("--mode", default="s35", choices=sorted(MODES))
    ap.add_argument("--files", help="comma separated stems, globs or subset:b27; default every file")
    ap.add_argument("--stats", action="store_true", help="count only, no StarRocks")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=9030)
    ap.add_argument("--user", default="root")
    ap.add_argument("--password", default="")
    ap.add_argument("--db-prefix", default="sqltest_replay")
    ap.add_argument("--keep-db", action="store_true")
    ap.add_argument("--replication-num", default="1", help="added to CREATE TABLE; empty to leave it out")
    ap.add_argument("--no-tables", action="store_true", help="do not create testdata/arraydata/mapdata/...")
    ap.add_argument("--timeout", type=int, default=900, help="seconds per file")
    ap.add_argument("--query-timeout", type=int, default=60, help="query_timeout of the session, seconds")
    ap.add_argument("--out", help="output prefix: <out>.jsonl and <out>.summary.tsv")
    act = ap.add_mutually_exclusive_group()
    act.add_argument("--check", metavar="EXPECTED_TSV",
                     help="compare the run with an expected file; print PASS/FAIL/STALE/DRIFT and RESULT: PASS|FAIL")
    act.add_argument("--update-expected", metavar="EXPECTED_TSV",
                     help="append statements not in the expected file as category todo")
    act.add_argument("--prune-expected", metavar="EXPECTED_TSV",
                     help="remove rows whose statement is no longer in the golden files")
    args = ap.parse_args()
    sub = MODES[args.mode][0]
    results_dir = os.path.join(args.tests, "results", sub)
    inputs_dir = os.path.join(args.tests, "inputs", sub)
    if args.data_dir is None:
        guess = os.path.join(os.path.dirname(os.path.abspath(args.tests)), "test-data", "postgresql")
        args.data_dir = guess if os.path.isdir(guess) else None
    stems = [s for s in select_files(results_dir, args.files) if not s.startswith(("ansi/", "nonansi/"))
             or sub]
    if args.stats:
        stats(args, results_dir, inputs_dir, stems)
        return
    jsonl = open(args.out + ".jsonl", "w") if args.out else None
    summary = []
    totals = {"match": 0, "mismatch": 0, "unsupported": 0, "skipped": 0}
    all_results = []
    for stem in stems:
        golden = os.path.join(results_dir, stem + ".sql.out")
        inputs = os.path.join(inputs_dir, stem + ".sql")
        try:
            results, init_errors = run_file(args, stem, golden, inputs, args.mode)
        except subprocess.TimeoutExpired:
            print(f"{stem}\tTIMEOUT", file=sys.stderr)
            summary.append((stem, "TIMEOUT"))
            continue
        all_results.extend(results)
        counts = {k: sum(1 for r in results if r["category"] == k) for k in totals}
        for k in totals:
            totals[k] += counts[k]
        if init_errors:
            print(f"{stem}\tsetup errors: {init_errors[:3]}", file=sys.stderr)
        line = "\t".join([stem] + [str(counts[k]) for k in totals])
        print(line, flush=True)
        summary.append(tuple(line.split("\t")))
        if jsonl:
            for r in results:
                jsonl.write(json.dumps(r, ensure_ascii=False) + "\n")
    sent = totals["match"] + totals["mismatch"] + totals["unsupported"]
    all_queries = sent + totals["skipped"]
    tail = (f"TOTAL\t{totals['match']}\t{totals['mismatch']}\t{totals['unsupported']}\t{totals['skipped']}\t"
            f"match/sent={totals['match'] / max(sent, 1):.1%}\tmatch/all={totals['match'] / max(all_queries, 1):.1%}")
    print(tail)
    if args.out:
        with open(args.out + ".summary.tsv", "w") as f:
            f.write("file\tmatch\tmismatch\tunsupported\tskipped\n")
            for row in summary:
                f.write("\t".join(row) + "\n")
            f.write(tail + "\n")
    if args.check or args.update_expected or args.prune_expected:
        selected = set(stems)
        if args.check:
            if not os.path.exists(args.check):
                print(f"FAIL expected file does not exist: {args.check}")
                print("RESULT: FAIL")
                sys.exit(1)
            rows = expected.load_expected(args.check)
            res = expected.check_results(all_results, rows, selected_files=selected)
            for line in expected.format_check(res):
                print(line)
            if res["result"] != "PASS":
                sys.exit(1)
        elif args.update_expected:
            n = expected.update_expected_file(args.update_expected, all_results)
            print(f"UPDATED {n} new statements as todo in {args.update_expected}")
        elif args.prune_expected:
            n = expected.prune_expected_file(args.prune_expected, all_results, selected_files=selected)
            print(f"PRUNED {n} statements from {args.prune_expected}")


if __name__ == "__main__":
    main()
