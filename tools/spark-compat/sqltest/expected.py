#!/usr/bin/env python3
"""Expected-file format for the Spark SQLQueryTestSuite replay gate (batch 31, plan section 3).

The expected file is a tab-separated text file with one row per replayed statement:

    file  idx  sha1  occ  category  kind  reason  spark  sr

The key is (file, sha1, occ): `sha1` is the first 12 hex digits of the SHA-1 of the query text and `occ` is the
1-based occurrence of that query text inside the file (identical statements repeat in Spark's golden files). `idx`
is the statement position when the file was generated and is informational only, so an added statement in the golden
file does not invalidate other rows. `kind` is the replay result detail (the mismatch kind, `SET accepted`, or
`skipped:<reason>`). `spark` and `sr` are short summaries; a changed `spark` summary is a golden-file DRIFT.

Triage categories (plan section 1):
    match                       identical to Spark
    fixed:<batch>               fixed by this plan; must match now
    known:<doc anchor>          accepted difference documented in docs/en
    unsupported:<doc anchor>    rejected explicitly and documented
    tool:<reason>               replay-tool limitation
    open:<id>                   confirmed defect scheduled for a round
    blocked:<file>:<idx>        blocked by a failed setup statement (re-checked after fixing it)
    oos:<feature>               out of scope (not gated)
    todo                        only from --update-expected; must not remain in a committed expected file

Check results: PASS, FAIL (a statement got worse or changed mismatch kind), STALE (an expected non-match now
matches; update the expected row to fixed:<batch>), DRIFT (golden file changed: statement added/removed/edited or
Spark output changed).
"""
import hashlib
import os

COLUMNS = ["file", "idx", "sha1", "occ", "category", "kind", "reason", "spark", "sr"]
CATEGORY_PREFIXES = ("match", "fixed:", "known:", "unsupported:", "tool:", "open:", "oos:", "blocked:")


def sha1_12(text):
    return hashlib.sha1(text.encode("utf-8")).hexdigest()[:12]


def sanitize(value, limit=240):
    text = "" if value is None else str(value)
    text = text.replace("\t", " ").replace("\r", " ").replace("\n", " ").strip()
    return text[:limit]


def canonical_kind(rec):
    """The kind stored in the expected file for a replay record."""
    cat = rec.get("category")
    if cat == "skipped":
        return sanitize("skipped:" + str(rec.get("reason") or ""))
    if cat in ("mismatch", "match"):
        return sanitize(rec.get("kind") or "")
    return ""


def spark_summary(rec):
    spark = rec.get("spark")
    if isinstance(spark, list):
        joined = "\n".join(str(x) for x in spark)
        first = spark[0] if spark else ""
        return sanitize(f"rows:{len(spark)}:sha1:{sha1_12(joined)}:first:{first}")
    if spark is None:
        return ""
    return sanitize("error:" + str(spark))


def sr_summary(rec):
    sr = rec.get("sr")
    if isinstance(sr, list):
        joined = "\n".join(str(x) for x in sr)
        first = sr[0] if sr else ""
        return sanitize(f"rows:{len(sr)}:sha1:{sha1_12(joined)}:first:{first}")
    if sr is None:
        return ""
    return sanitize("error:" + str(sr))


def row_key(row):
    return (row["file"], row["sha1"], int(row["occ"]))


def observed_rows(records):
    """One observed-row dict per record, with occurrence numbers per file assigned in idx order."""
    by_file = {}
    for rec in records:
        by_file.setdefault(rec["file"], []).append(rec)
    out = []
    for file in sorted(by_file):
        counts = {}
        for rec in sorted(by_file[file], key=lambda r: r.get("idx", 0)):
            sha = sha1_12(rec["query"])
            counts[sha] = counts.get(sha, 0) + 1
            out.append({
                "file": file,
                "idx": rec.get("idx", 0),
                "sha1": sha,
                "occ": counts[sha],
                "kind": canonical_kind(rec),
                "spark": spark_summary(rec),
                "sr": sr_summary(rec),
            })
    return out


def load_expected(path):
    with open(path, encoding="utf-8") as f:
        lines = [l.rstrip("\n") for l in f if l.strip() != ""]
    if not lines:
        return []
    header = lines[0].split("\t")
    if header != COLUMNS:
        raise ValueError(f"{path}: header is {header!r}, expected {COLUMNS!r}")
    rows = []
    for line in lines[1:]:
        fields = line.split("\t")
        if len(fields) != len(COLUMNS):
            raise ValueError(f"{path}: bad column count in line: {line[:120]!r}")
        row = dict(zip(COLUMNS, fields))
        row["idx"] = int(row["idx"])
        row["occ"] = int(row["occ"])
        rows.append(row)
    return rows


def write_expected(path, rows):
    with open(path, "w", encoding="utf-8") as f:
        f.write("\t".join(COLUMNS) + "\n")
        for row in rows:
            fields = []
            for col in COLUMNS:
                value = row.get(col, 0 if col in ("idx", "occ") else "")
                fields.append(sanitize(value))
            f.write("\t".join(fields) + "\n")


def validate_expected(rows):
    errors = []
    for row in rows:
        cat = row.get("category", "")
        if cat == "todo" or row.get("reason", "") == "todo":
            errors.append(f"{row.get('file')}:{row.get('idx')}: todo entry")
        if not (cat == "match" or any(cat.startswith(p) for p in CATEGORY_PREFIXES[1:])):
            errors.append(f"{row.get('file')}:{row.get('idx')}: unknown category {cat!r}")
        if not row.get("reason"):
            errors.append(f"{row.get('file')}:{row.get('idx')}: empty reason")
        if len(row.get("sha1", "")) != 12 or int(row.get("occ", 0)) < 1:
            errors.append(f"{row.get('file')}:{row.get('idx')}: bad key {row.get('sha1')}/{row.get('occ')}")
    return errors


def _index(records):
    """key -> {category, kind, spark, sr, idx, file, sha1, occ}, with occurrence numbers per file."""
    by_file = {}
    for rec in records:
        by_file.setdefault(rec["file"], []).append(rec)
    out = {}
    for file, recs in by_file.items():
        counts = {}
        for rec in sorted(recs, key=lambda r: r.get("idx", 0)):
            sha = sha1_12(rec["query"])
            counts[sha] = counts.get(sha, 0) + 1
            occ = counts[sha]
            out[(file, sha, occ)] = {
                "file": file, "idx": rec.get("idx", 0), "sha1": sha, "occ": occ,
                "category": rec.get("category", ""), "kind": canonical_kind(rec),
                "spark": spark_summary(rec), "sr": sr_summary(rec),
            }
    return out


def expected_tuple(row):
    cat = row["category"]
    kind = row["kind"]
    if cat == "match" or cat.startswith("fixed:"):
        return ("match", None)
    if cat.startswith("unsupported:"):
        if kind.startswith("skipped:"):
            return ("skipped", kind)
        return ("mismatch", kind) if kind else ("unsupported", "")
    if cat == "known:ctas-type":
        return ("skipped", kind) if kind.startswith("skipped:") else ("mismatch", kind)
    if cat == "known:legacy-interval-display":
        return ("unsupported", "")
    if cat == "known:after-unsupported-conf":
        return ("any", None)
    if cat in ("tool:nondeterministic-limit", "tool:nondeterministic-window-order"):
        return ("any", None)
    if cat.startswith("known:") or cat.startswith("open:"):
        return ("mismatch", kind)
    if cat.startswith("tool:") or cat.startswith("blocked:"):
        return ("skipped", kind) if kind.startswith("skipped:") else ("mismatch", kind)
    if cat.startswith("oos:"):
        return ("oos", None)
    if cat == "todo":
        return ("todo", kind)
    return ("unknown", kind)


def _detail(row, key, actual=None, reason=""):
    d = {"file": row.get("file", key[0]), "idx": row.get("idx", 0), "sha1": key[1], "occ": key[2],
         "expected": f"{row.get('category', '')}/{row.get('kind', '')}", "reason": reason}
    if actual:
        d["actual"] = f"{actual['category']}/{actual['kind']}"
    return d


def check_results(records, expected_rows, selected_files=None):
    obs = _index(records)
    exp = {}
    for row in expected_rows:
        if selected_files is not None and row["file"] not in selected_files:
            continue
        exp[row_key(row)] = row
    obs_view = {k: v for k, v in obs.items() if selected_files is None or v["file"] in selected_files}
    fail, stale, drift = [], [], []
    passed = oos = 0
    for key, row in exp.items():
        actual = obs_view.get(key)
        if actual is None:
            drift.append(_detail(row, key, reason="expected statement missing from golden files"))
            continue
        if row.get("spark", "") != actual["spark"]:
            drift.append(_detail(row, key, actual, reason="golden Spark output changed"))
            continue
        cat = row["category"]
        if cat.startswith("oos:"):
            oos += 1
            continue
        if cat == "todo":
            fail.append(_detail(row, key, actual, reason="todo entry must be classified"))
            continue
        exp_cat, exp_kind = expected_tuple(row)
        if exp_cat == "any":
            passed += 1
        elif exp_cat == "match":
            if actual["category"] == "match":
                passed += 1
            else:
                fail.append(_detail(row, key, actual, reason="expected match but statement got worse"))
        else:
            if actual["category"] == "match":
                stale.append(_detail(row, key, actual, reason="expected non-match now matches; update expected"))
            elif (actual["category"], actual["kind"]) == (exp_cat, exp_kind):
                passed += 1
            else:
                fail.append(_detail(row, key, actual, reason="result kind changed"))
    for key, actual in obs_view.items():
        if key not in exp:
            drift.append({"file": key[0], "idx": actual["idx"], "sha1": key[1], "occ": key[2],
                          "expected": "<missing>", "actual": f"{actual['category']}/{actual['kind']}",
                          "reason": "statement not in expected file"})
    result = "PASS" if not (fail or stale or drift) else "FAIL"
    return {"result": result, "passed": passed, "oos": oos, "fail": fail, "stale": stale, "drift": drift}


def format_check(res):
    lines = [f"CHECK passed={res['passed']} oos={res['oos']} failed={len(res['fail'])} "
             f"stale={len(res['stale'])} drift={len(res['drift'])}"]
    for kind, items in (("FAIL", res["fail"]), ("STALE", res["stale"]), ("DRIFT", res["drift"])):
        for d in items:
            lines.append(f"{kind} {d['file']} idx={d['idx']} sha1={d['sha1']} occ={d['occ']} "
                         f"expected={d['expected']} actual={d.get('actual', '')} :: {d['reason']}")
    lines.append(f"RESULT: {res['result']}")
    return lines


def update_expected_file(path, records):
    rows = load_expected(path) if os.path.exists(path) else []
    have = {row_key(r) for r in rows}
    obs = _index(records)
    added = 0
    for key in sorted(obs):
        if key in have:
            continue
        a = obs[key]
        rows.append({"file": a["file"], "idx": a["idx"], "sha1": a["sha1"], "occ": a["occ"],
                     "category": "todo", "kind": a["kind"], "reason": "todo",
                     "spark": a["spark"], "sr": a["sr"]})
        added += 1
    write_expected(path, rows)
    return added


def prune_expected_file(path, records, selected_files=None):
    rows = load_expected(path)
    obs = _index(records)
    kept = []
    removed = 0
    for row in rows:
        if selected_files is not None and row["file"] not in selected_files:
            kept.append(row)
        elif row_key(row) in obs:
            kept.append(row)
        else:
            removed += 1
    write_expected(path, kept)
    return removed
