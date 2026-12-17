#!/usr/bin/env python3
"""Collect the Spark dialect statements of the existing tests, for GrammarCoverage (audit-b27.md section 2.4).

Sources (each a column of coverage.tsv):
  fe-ut    string literals of the Spark FE unit tests that start like a statement (static extraction: adjacent
           literals joined by + are concatenated; a literal built at run time is missed)
  test-sql the statements of test/sql/test_spark*/T/* written while sql_dialect is spark
  probes   tools/spark-compat/diff/probes/*.sql ("id ||| sql" lines)
  spark-35, spark-42  the queries of SQLQueryTestSuite golden files (--spark35 / --spark42 sql-tests dirs)

Usage: extract_sql.py <tree root> <output file> [--spark35 DIR] [--spark42 DIR] [--spark-files subset:b27|all]
"""
import argparse
import glob
import os
import re
import sys

STATEMENT = re.compile(r"^\s*\(?\s*(select|with|from|values|create|insert|explain|describe|desc|show|set|reset|"
                       r"drop|alter|cache|uncache|clear|refresh|msck|analyze|use|truncate|delete|update|merge|"
                       r"table|add|list|replace)\b", re.I)
JAVA_LITERAL = re.compile(r'"((?:[^"\\\n]|\\.)*)"')
JAVA_ESCAPES = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "'": "'", "\\": "\\", "b": "\b", "f": "\f", "0": "\0"}


def java_strings(text):
    """String expressions of a Java file: runs of literals joined by +, unescaped; text blocks are skipped."""
    out, i = [], 0
    while True:
        m = JAVA_LITERAL.search(text, i)
        if not m:
            return out
        parts = [m.group(1)]
        j = m.end()
        while True:
            n = re.match(r'\s*\+\s*(?://[^\n]*\n\s*)*"((?:[^"\\\n]|\\.)*)"', text[j:])
            if not n:
                break
            parts.append(n.group(1))
            j += n.end()
        raw = "".join(parts)
        out.append(re.sub(r"\\(u[0-9a-fA-F]{4}|.)", lambda e: chr(int(e.group(1)[1:], 16))
                          if e.group(1).startswith("u") else JAVA_ESCAPES.get(e.group(1), e.group(1)), raw))
        i = j


def fe_ut(root):
    files = sorted(glob.glob(os.path.join(root, "fe/fe-core/src/test/java/com/starrocks/connector/parser/spark/**/*.java"),
                             recursive=True))
    for path in files:
        for k, s in enumerate(java_strings(open(path, encoding="utf-8", errors="replace").read())):
            if STATEMENT.match(s) and len(s.split()) >= 2:
                yield os.path.basename(path) + ":" + str(k), s


def split_statements(text):
    """Statements of a SQL script, split at a semicolon outside quotes and comments."""
    out, cur, i, quote = [], [], 0, None
    while i < len(text):
        ch = text[i]
        if quote:
            cur.append(ch)
            if ch == "\\" and i + 1 < len(text):
                cur.append(text[i + 1])
                i += 2
                continue
            if ch == quote:
                quote = None
        elif ch in "'\"`":
            quote = ch
            cur.append(ch)
        elif text.startswith("--", i):
            j = text.find("\n", i)
            i = len(text) if j < 0 else j
            continue
        elif ch == ";":
            out.append("".join(cur).strip())
            cur = []
        else:
            cur.append(ch)
        i += 1
    if "".join(cur).strip():
        out.append("".join(cur).strip())
    return [s for s in out if s]


def test_sql(root):
    for path in sorted(glob.glob(os.path.join(root, "test/sql/test_spark*/T/*"))):
        spark = False
        for k, stmt in enumerate(split_statements(open(path, encoding="utf-8", errors="replace").read())):
            m = re.match(r"^set\s+sql_dialect\s*=\s*'(\w+)'", stmt, re.I)
            if m:
                spark = m.group(1).lower() == "spark"
                continue
            if spark and not re.match(r"^(function|shell|property):", stmt):
                yield os.path.basename(path) + ":" + str(k), stmt


def probes(root):
    for path in sorted(glob.glob(os.path.join(root, "tools/spark-compat/diff/probes/*.sql"))):
        for line in open(path, encoding="utf-8", errors="replace"):
            if "|||" in line and not line.lstrip().startswith("#"):
                pid, sql = line.split("|||", 1)
                yield os.path.basename(path) + ":" + pid.strip(), sql.strip()


def spark_queries(tests_dir, files):
    sys.dont_write_bytecode = True
    sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
    import replay
    results = os.path.join(tests_dir, "results")
    stems = replay.select_files(results, None if files == "all" else files)
    for stem in stems:
        for k, block in enumerate(replay.parse_golden(os.path.join(results, stem + ".sql.out"))):
            if block["query"]:
                yield stem + ":" + str(k), block["query"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("root")
    ap.add_argument("out")
    ap.add_argument("--spark35")
    ap.add_argument("--spark42")
    ap.add_argument("--spark-files", default="subset:b27")
    args = ap.parse_args()
    counts = {}
    with open(args.out, "w", encoding="utf-8") as out:
        def emit(source, items):
            n = 0
            for sid, sql in items:
                sql = sql.strip().rstrip(";").strip()
                if not sql or "@@" in sql:
                    continue
                out.write(f"@@SRC {source} {sid}\n{sql}\n@@END\n")
                n += 1
            counts[source] = n
        emit("fe-ut", fe_ut(args.root))
        emit("test-sql", test_sql(args.root))
        emit("probes", probes(args.root))
        if args.spark35:
            emit("spark-35", spark_queries(args.spark35, args.spark_files))
        if args.spark42:
            emit("spark-42", spark_queries(args.spark42, args.spark_files))
    print(" ".join(f"{k}={v}" for k, v in counts.items()))


if __name__ == "__main__":
    main()
