import json, math, sys

tag = sys.argv[1] if len(sys.argv) > 1 else ""
spark = {r["id"]: r for r in json.load(open("/tmp/func-cmp/spark_results%s.json" % tag))}
srs = {r["id"]: r for r in json.load(open("/tmp/func-cmp/sr_spark_results%s.json" % tag))}
srd = {r["id"]: r for r in json.load(open("/tmp/func-cmp/sr_default_results%s.json" % tag))}

def norm_val(v):
    if v is None: return None
    if "dec" in v:
        try: return ("n", float(v["dec"]))
        except: return ("raw", str(v))
    if "f" in v:
        s = v["f"]
        try: return ("n", float(s))
        except: return ("raw", s)
    if "i" in v: return ("n", float(v["i"]))
    if "b" in v: return ("n", float(v["b"]))
    if "s" in v: return ("s", v["s"])
    if "d" in v: return ("d", v["d"])
    if "l" in v: return ("l", [norm_val(x) for x in v["l"]])
    if "st" in v: return ("st", {k: norm_val(x) for k, x in v["st"].items()})
    return ("raw", str(v))

def eq_val(a, b):
    a, b = norm_val(a), norm_val(b)
    if a is None or b is None: return a is b
    if a[0] == "n" and b[0] == "n":
        x, y = a[1], b[1]
        if math.isnan(x) and math.isnan(y): return True
        if math.isinf(x) or math.isinf(y): return x == y
        return math.isclose(x, y, rel_tol=1e-12, abs_tol=1e-15)
    if a[0] == b[0]:
        if a[0] == "l":
            return len(a[1]) == len(b[1]) and all(eq_val(x, y) for x, y in zip(a[1], b[1]))
        if a[0] == "st":
            return a[1].keys() == b[1].keys() and all(eq_val(a[1][k], b[1][k]) for k in a[1])
        return a[1] == b[1]
    return False

def eq_records(recA, recB):
    if recA["status"] != recB["status"]:
        return False, "status %s vs %s" % (recA["status"], recB["status"])
    if recA["status"] == "error":
        return True, "both error"
    ra, rb = recA["rows"], recB["rows"]
    if len(ra) != len(rb):
        return False, "rowcount %d vs %d" % (len(ra), len(rb))
    if len(recA.get("cols") or []) != len(recB.get("cols") or []):
        return False, "colcount %s vs %s" % (recA.get("cols"), recB.get("cols"))
    for i, (x, y) in enumerate(zip(ra, rb)):
        if len(x) != len(y):
            return False, "rowlen at %d: %s vs %s" % (i, x, y)
        for j, (vx, vy) in enumerate(zip(x, y)):
            if not eq_val(vx, vy):
                return False, "cell r%d c%d: %s vs %s" % (i, j, vx, vy)
    return True, "equal"

for qid in spark:
    a, b, c = spark[qid], srs[qid], srd[qid]
    e1, n1 = eq_records(a, b)
    e2, n2 = eq_records(a, c)
    if not e1 or not e2:
        print("%-22s SPKvsSRS=%-3s SPKvsSRD=%-3s | %s" % (qid, "same" if e1 else "DIFF", "same" if e2 else "DIFF", n1 if not e1 else n2))
        print("   SQL  :", a["sql"])
        print("   spark:", a["status"], a.get("rows", a.get("error")))
        print("   sr-sp:", b["status"], b.get("rows", b.get("error")))
        print("   sr-df:", c["status"], c.get("rows", c.get("error")))
print("\n(only differences printed; total queries = %d)" % len(spark))
