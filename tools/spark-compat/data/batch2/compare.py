import json, math

spark = {r["id"]: r for r in json.load(open("/tmp/func-cmp/spark_results.json"))}
srs = {r["id"]: r for r in json.load(open("/tmp/func-cmp/sr_spark_results.json"))}
srd = {r["id"]: r for r in json.load(open("/tmp/func-cmp/sr_default_results.json"))}

def num(v):
    if v is None: return None
    if "i" in v: return float(v["i"])
    if "f" in v:
        try: return float(v["f"])
        except: return None
    if "dec" in v: return float(v["dec"])
    if "b" in v: return float(v["b"])
    return None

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
    # int/num vs decimal/string numeric handled above; string vs struct = serialization
    return False

def rows_sig(rec):
    return [ [norm_val(v) for v in row] for row in rec.get("rows", []) ]

def eq_records(recA, recB):
    if recA["status"] != recB["status"]:
        return False, "status %s vs %s" % (recA["status"], recB["status"])
    if recA["status"] == "error":
        return True, "both error"
    ra, rb = recA["rows"], recB["rows"]
    if len(ra) != len(rb):
        return False, "rowcount %d vs %d" % (len(ra), len(rb))
    if recA.get("cols") and recB.get("cols") and len(recA["cols"]) != len(recB["cols"]):
        # struct create may serialize to one column either way; still flag colcount
        return False, "colcount %d vs %d (%s vs %s)" % (len(recA["cols"]), len(recB["cols"]), recA["cols"], recB["cols"])
    for i, (x, y) in enumerate(zip(ra, rb)):
        if len(x) != len(y):
            return False, "rowlen at %d: %s vs %s" % (i, x, y)
        for j, (vx, vy) in enumerate(zip(x, y)):
            if not eq_val(vx, vy):
                return False, "cell r%d c%d: %s vs %s" % (i, j, vx, vy)
    return True, "equal"

print("%-24s %-6s %-6s %-6s %s" % ("id", "SPK=SRS", "SPK=SRD", "SRS=SRD", "note"))
for qid in spark:
    a, b, c = spark[qid], srs[qid], srd[qid]
    e1, n1 = eq_records(a, b)
    e2, n2 = eq_records(a, c)
    e3, n3 = eq_records(b, c)
    print("%-24s %-6s %-6s %-6s %s" % (qid, "yes" if e1 else "NO", "yes" if e2 else "NO", "yes" if e3 else "NO",
                                       "" if e1 else "SPKvsSRS: " + n1))
print()
print("=== DETAIL for mismatches (spark vs sr-spark) ===")
for qid in spark:
    a, b, c = spark[qid], srs[qid], srd[qid]
    e1, n1 = eq_records(a, b)
    if not e1:
        print("\n--", qid)
        print("  SQL spark:", a["sql"])
        print("  spark   :", a["status"], a.get("rows", a.get("error")))
        print("  sr spark:", b["status"], b.get("rows", b.get("error")), "cols", b.get("cols"))
        print("  sr dflt :", c["status"], c.get("rows", c.get("error")), "cols", c.get("cols"))
