import sys, os, shutil
home, ansi, tag, cases = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
base = os.path.abspath(f"run-{tag}-ansi{ansi}")
shutil.rmtree(base, ignore_errors=True); os.makedirs(base)
from pyspark.sql import SparkSession
spark = (SparkSession.builder.master("local[2]").appName("probe")
  .config("spark.sql.session.timeZone","Asia/Shanghai").config("spark.sql.ansi.enabled", ansi)
  .config("spark.sql.legacy.timeParserPolicy", os.environ.get("TPP","LEGACY"))
  .config("spark.ui.enabled","false").config("spark.driver.bindAddress","127.0.0.1").config("spark.driver.host","127.0.0.1")
  .config("spark.sql.warehouse.dir", base+"/wh").getOrCreate())
spark.sparkContext.setLogLevel("ERROR")
print("SPARK", spark.version, "ansi", ansi)
for sql in [l.strip() for l in open(cases) if l.strip() and not l.startswith('--')]:
    try:
        df = spark.sql(sql); r = df.collect()
        types=",".join(f.dataType.simpleString() for f in df.schema.fields)
        print(f"OK  | {sql} | {types} | {[tuple(x) for x in r][:20]!r}")
    except Exception as e:
        print(f"ERR | {sql} | {type(e).__name__}: {" ".join(str(e).split())[:400]}")
