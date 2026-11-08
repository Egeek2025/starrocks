import sys, json, decimal, datetime
import pymysql

def conv(v):
    if v is None:
        return None
    if isinstance(v, bool):
        return {"b": v}
    if isinstance(v, int):
        return {"i": v}
    if isinstance(v, float):
        return {"f": repr(v)}
    if isinstance(v, decimal.Decimal):
        return {"dec": str(v)}
    if isinstance(v, datetime.datetime):
        return {"d": v.isoformat()}
    if isinstance(v, datetime.date):
        return {"d": v.isoformat()}
    if isinstance(v, (bytes, bytearray)):
        return {"s": bytes(v).decode("utf-8", "replace")}
    if isinstance(v, str):
        return {"s": v}
    if isinstance(v, (list, tuple)):
        return {"l": [conv(x) for x in v]}
    return {"o": repr(v)}

def run(dialect, queries, out_path):
    c = pymysql.connect(host="127.0.0.1", port=9030, user="root", password="", charset="utf8mb4")
    cur = c.cursor()
    if dialect:
        cur.execute("SET sql_dialect='spark'")
    results = []
    for q in queries:
        rec = {"id": q["id"], "sql": q["sql"]}
        try:
            cur.execute(q["sql"])
            rows = cur.fetchall()
            rec["status"] = "ok"
            rec["cols"] = [d[0] for d in cur.description] if cur.description else []
            rec["rows"] = [[conv(v) for v in row] for row in rows]
        except Exception as e:
            rec["status"] = "error"
            rec["error"] = type(e).__name__ + ": " + str(e).replace("\n", " ")[:500]
        results.append(rec)
    c.close()
    with open(out_path, "w") as f:
        json.dump(results, f, indent=1)
    for r in results:
        print(r["id"], "OK" if r["status"] == "ok" else "ERR", r.get("rows", r.get("error")))

if __name__ == "__main__":
    dialect = sys.argv[1] == "spark"
    queries = json.load(open(sys.argv[2]))
    run(dialect, queries, sys.argv[3])
