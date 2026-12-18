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
    m = re.search(r"\[([A-Z][A-Z0-9_]*(?:\.[A-Z][A-Z0-9_]*)*)\]", text)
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


def classify_record(rec, obs=None, blocker=None):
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
    if blocker:
        bfile, bidx, bquery = blocker
        row["category"] = f"blocked:{bfile}:{bidx}"
        row["reason"] = f"blocked by failed setup statement {bfile}:{bidx}"
        row["cluster"] = f"blocked by {bfile}:{bidx}"
        row["blocker"] = blocker
        return row
    cat = rec.get("category")
    kind = rec.get("kind")
    if cat == "match":
        row["category"] = "match"
        row["reason"] = "matches Spark"
    elif cat == "mismatch":
        if kind == "error class differs":
            row["category"] = "known:error-class"
            row["reason"] = "P3: error class differs (accepted; docs Known differences)"
        elif kind == "runs where Spark raises":
            row["category"] = "open:P1"
            row["reason"] = "P1: runs where Spark raises"
        elif kind == "raises where Spark returns rows":
            row["category"] = "open:P2"
            row["reason"] = "P2: raises where Spark returns rows: " + cluster_label(rec)
        elif kind in ("row order", "rows differ"):
            if _command_output(rec["query"]) in ("DESC", "DESCRIBE", "EXPLAIN", "SHOW"):
                row["category"] = "known:command-output"
                row["reason"] = "command output differs (accepted; docs Known differences)"
            elif kind == "row order":
                row["category"] = "open:P0"
                row["reason"] = "P0: row order differs from Spark"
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
    return [classify_record(r, obs_by_idx[(r["file"], r["idx"])], blockers.get((r["file"], r["idx"])))
            for r in records]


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
