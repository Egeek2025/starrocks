// spark-ref.scala: run the 103 Spark SQL TPC-DS queries once on Parquet, in spark-shell (the same source runs on
// Spark 3.5.2 / Scala 2.12 and Spark 4.2.0 / Scala 2.13).  env: PQDIR QDIR OUTDIR ANSI(true|false) QTIMEOUT(seconds)
// Writes OUTDIR/<q>.tsv (rows in the mysql client's batch format: NULL, \t \n \\ escaped) and OUTDIR/status.tsv:
// query<TAB>seconds<TAB>status<TAB>rows.
import java.io.{File, PrintWriter, BufferedWriter, FileWriter}
import scala.concurrent.{Await, Future, ExecutionContext}
import scala.concurrent.duration._
val pq = sys.env("PQDIR"); val qdir = sys.env("QDIR"); val outd = sys.env("OUTDIR")
val qtimeout = sys.env.getOrElse("QTIMEOUT", "3600").toInt
new File(outd).mkdirs()
spark.conf.set("spark.sql.ansi.enabled", sys.env("ANSI"))
println("ANSI=" + spark.conf.get("spark.sql.ansi.enabled") + " SPARK=" + spark.version)
for (d <- new File(pq).listFiles.filter(_.isDirectory)) spark.read.parquet(d.getPath).createOrReplaceTempView(d.getName)
def esc(s: String): String = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\u0000", "\\0")
val status = new PrintWriter(new FileWriter(outd + "/status.tsv", true))
implicit val ec: ExecutionContext = ExecutionContext.global
val files = new File(qdir).listFiles.filter(f => f.getName.matches("q.*\\.sql")).sortBy(_.getName)
for (f <- files) {
  val name = f.getName.stripSuffix(".sql")
  val sql = scala.io.Source.fromFile(f).mkString.trim.stripSuffix(";")
  val t0 = System.nanoTime()
  var st = "ok"; var n = 0L
  val tmp = new File(outd + "/" + name + ".tsv.part")
  try {
    val fut = Future {
      spark.sparkContext.setJobGroup("q-" + name, name, true)
      val w = new BufferedWriter(new FileWriter(tmp))
      try {
        val it = spark.sql(sql).toLocalIterator()
        while (it.hasNext) {
          val r = it.next()
          val sb = new StringBuilder
          var i = 0
          while (i < r.length) { if (i > 0) sb.append('\t'); sb.append(if (r.isNullAt(i)) "NULL" else esc(r.get(i).toString)); i += 1 }
          w.write(sb.toString); w.write("\n"); n += 1
        }
      } finally w.close()
    }
    try Await.result(fut, qtimeout.seconds)
    catch { case _: java.util.concurrent.TimeoutException => spark.sparkContext.cancelJobGroup("q-" + name); throw new RuntimeException("TIMEOUT after " + qtimeout + "s") }
    tmp.renameTo(new File(outd + "/" + name + ".tsv"))
  } catch { case e: Throwable =>
    val m = (e.getClass.getSimpleName + ": " + String.valueOf(e.getMessage)).replace("\t", " ").replace("\n", " ")
    st = "ERR " + m.take(300); tmp.delete()
  }
  status.println(name + "\t" + "%.3f".format((System.nanoTime() - t0) / 1e9) + "\t" + st + "\t" + n); status.flush()
  println("QDONE " + name + " " + st.take(60))
}
status.close(); println("ALL_DONE"); sys.exit(0)
