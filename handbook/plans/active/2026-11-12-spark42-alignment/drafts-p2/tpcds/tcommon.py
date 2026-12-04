"""Result-set comparison shared by 07-report.py. A result file holds the rows as the mysql client (-N --batch) or
spark-ref.scala wrote them: tab separated, NULL spelled NULL, \\t \\n \\\\ escaped.

Normalisation (written into the report):
  - a field equal to NULL or \\N is the NULL value (the spelling of NULL does not matter);
  - trailing spaces of a field are removed (CHAR(n) padding);
  - the rows are compared as a multiset (sorted): the order of rows is not compared;
  - a field that reads as a number (integer, decimal, scientific) is compared as a number with a relative tolerance of
    NUM_TOL (config.sh, 1e-9: |a-b| <= NUM_TOL * max(1,|a|,|b|)), so 5 = 5.00 = 5.0E0 and double sums that differ in the last bits are equal;
    every other field is compared as text.
Categories: same (identical after NULL/space normalisation), tol (equal only through the numeric rule), DIFF.
"""
import collections, os, re
NUM = re.compile(r"^[-+]?(\d+(\.\d*)?|\.\d+)([eE][-+]?\d+)?$")
TOL = float(os.environ.get("NUM_TOL", "1e-9"))

def load(path):
    if not os.path.exists(path):
        return None
    txt = open(path).read()
    return [l.split("\t") for l in txt.split("\n")[:-1]] if txt else []

def norm(row):
    out = []
    for x in row:
        x = x.rstrip(" ")
        out.append(None if x in ("NULL", "\\N") else x)
    return out

def isnum(x):
    return x is not None and NUM.match(x) is not None

def num_eq(a, b):
    fa, fb = float(a), float(b)
    return abs(fa - fb) <= TOL * max(1.0, abs(fa), abs(fb))

def compare(a, b):
    """a, b: lists of rows (or None for an error). Returns (category, detail)."""
    if a is None or b is None:
        return ("both-error", "") if a is None and b is None else ("DIFF", "one side failed")
    na, nb = [norm(r) for r in a], [norm(r) for r in b]
    if len(na) != len(nb):
        return "DIFF", f"rows {len(na)} vs {len(nb)}"
    ka = sorted(tuple("" if x is None else "\0" + x for x in r) for r in na)
    kb = sorted(tuple("" if x is None else "\0" + x for x in r) for r in nb)
    if ka == kb:
        return "same", ""
    # group by the non-numeric fields (None and text), compare the numeric vectors of every group
    def groups(rows):
        g = collections.defaultdict(list)
        for r in rows:
            key = tuple(("N" if x is None else ("#" if isnum(x) else x)) for x in r)
            g[key].append([float(x) if isnum(x) else None for x in r])
        return g
    ga, gb = groups(na), groups(nb)
    bad = 0; sample = ""
    for key in set(ga) | set(gb):
        ra, rb = ga.get(key, []), gb.get(key, [])
        if len(ra) != len(rb):
            bad += abs(len(ra) - len(rb)); sample = sample or f"group {key[:4]}.. {len(ra)} vs {len(rb)} rows"; continue
        ra.sort(key=lambda v: [round(x, 6) if x is not None else 0 for x in v])
        rb.sort(key=lambda v: [round(x, 6) if x is not None else 0 for x in v])
        for u, w in zip(ra, rb):
            for x, y in zip(u, w):
                if x is not None and not (abs(x - y) <= TOL * max(1.0, abs(x), abs(y))):
                    bad += 1; sample = sample or f"{x!r} vs {y!r} in a row of group {key[:4]}.."; break
    return ("tol", "") if bad == 0 else ("DIFF", f"{bad} rows differ; e.g. {sample}")
