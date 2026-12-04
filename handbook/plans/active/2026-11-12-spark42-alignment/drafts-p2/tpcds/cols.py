#!/usr/bin/env python3
"""cols.py <tpcds.sql> cols <table>   -> comma list of the columns in dsdgen file order
   cols.py <tpcds.sql> schema        -> table<TAB>column<TAB>spark type, every table except dbgen_version
Types for Spark: integer->int, char/varchar->string, decimal(p,s) and date unchanged."""
import re, sys
txt = open(sys.argv[1]).read()
txt = "\n".join(l for l in txt.splitlines() if not l.strip().startswith("--"))
tabs = {}
for m in re.finditer(r"create table\s+(\w+)\s*\((.*?)\)\s*;", txt, re.I | re.S):
    cols = []
    for line in m.group(2).splitlines():
        line = line.strip().rstrip(",")
        if not line or line.lower().startswith("primary key"):
            continue
        parts = line.split(None, 1)
        typ = re.sub(r"\s*not null\s*", "", parts[1], flags=re.I).strip()
        cols.append((parts[0], typ))
    tabs[m.group(1)] = cols
def spark(t):
    t = t.lower().replace(" ", "")
    if t == "integer": return "int"
    if t.startswith("char") or t.startswith("varchar"): return "string"
    return t
if sys.argv[2] == "cols":
    print(",".join(c for c, _ in tabs[sys.argv[3]]))
else:
    for t, cs in tabs.items():
        if t == "dbgen_version": continue
        for c, ty in cs: print(f"{t}\t{c}\t{spark(ty)}")
