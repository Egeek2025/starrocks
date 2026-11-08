import sys, json, decimal, datetime, traceback
from pyspark.sql import SparkSession, Row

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
    if isinstance(v, (datetime.datetime,)):
        return {"d": v.isoformat()}
    if isinstance(v, datetime.date):
        return {"d": v.isoformat()}
    if isinstance(v, (bytes, bytearray)):
        return {"s": bytes(v).decode("utf-8", "replace")}
    if isinstance(v, str):
        return {"s": v}
    if isinstance(v, dict):
        return {"st": {str(k): conv(x) for k, x in v.items()}}
    if hasattr(v, "__fields__"):
        return {"st": {str(k): conv(v[k]) for k in v.__fields__}}
    if isinstance(v, (list, tuple)):
        return {"l": [conv(x) for x in v]}
    return {"o": repr(v)}

def main(queries_path, out_path):
    queries = json.load(open(queries_path))
    spark = (SparkSession.builder.master("local[1]").appName("funccmp")
             .config("spark.sql.catalogImplementation", "in-memory")
             .config("spark.sql.session.timeZone", "Asia/Shanghai")
             .config("spark.ui.enabled", "false").getOrCreate())
    spark.sparkContext.setLogLevel("ERROR")
    results = []
    for q in queries:
        rec = {"id": q["id"], "sql": q["sql"]}
        try:
            df = spark.sql(q["sql"])
            rows = df.collect()
            rec["status"] = "ok"
            rec["cols"] = [f.name for f in df.schema.fields]
            rec["rows"] = [[conv(v) for v in row] for row in rows]
        except Exception as e:
            rec["status"] = "error"
            rec["error"] = type(e).__name__ + ": " + str(e).replace("\n", " ")[:500]
        results.append(rec)
    with open(out_path, "w") as f:
        json.dump(results, f, indent=1)
    for r in results:
        print(r["id"], "OK" if r["status"] == "ok" else "ERR", r.get("rows", r.get("error")))
    spark.stop()

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
