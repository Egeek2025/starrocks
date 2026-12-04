// pq-convert.scala: env TABLES=a,b  RAWDIR  PQDIR  SCHEMA(file from cols.py) COUNTS(output file).
// Reads the transformed dsdgen text (| separated, \N = NULL, UTF-8) with the tpcds.sql schema and writes Parquet,
// then re-reads the Parquet and appends "table<TAB>rows" to COUNTS. Same source text as the StarRocks load.
import org.apache.spark.sql.types._
import java.io.{FileWriter, PrintWriter}
val tabs = sys.env("TABLES").split(",").toSeq
val schemaLines = scala.io.Source.fromFile(sys.env("SCHEMA")).getLines().map(_.split("\t")).toSeq
def stype(s: String): DataType = s match {
  case "int" => IntegerType
  case "string" => StringType
  case "date" => DateType
  case d if d.startsWith("decimal") => { val Array(p, sc) = d.stripPrefix("decimal(").stripSuffix(")").split(","); DecimalType(p.trim.toInt, sc.trim.toInt) }
}
val out = new PrintWriter(new FileWriter(sys.env("COUNTS"), true))
try {
  for (t <- tabs) {
    val schema = StructType(schemaLines.filter(_(0) == t).map(a => StructField(a(1), stype(a(2)), true)))
    val df = spark.read.option("sep", "|").option("nullValue", "\\N").option("mode", "FAILFAST").schema(schema)
      .csv(new java.io.File(sys.env("RAWDIR")).listFiles.filter(_.getName.matches(t + "(_[0-9]+_" + sys.env("PARALLEL") + ")?\\.dat")).map(_.getPath).sorted: _*)
    df.write.mode("overwrite").parquet(sys.env("PQDIR") + "/" + t)
    val n = spark.read.parquet(sys.env("PQDIR") + "/" + t).count()
    out.println(t + "\t" + n); out.flush()
    println("PQ_DONE " + t + " " + n)
  }
} catch { case e: Throwable => e.printStackTrace(); out.close(); sys.exit(1) }
out.close(); sys.exit(0)
