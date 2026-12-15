import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.types.ArrayType;
import org.apache.spark.sql.types.DataType;
import org.apache.spark.sql.types.DateType;
import org.apache.spark.sql.types.Decimal;
import org.apache.spark.sql.types.DecimalType;
import org.apache.spark.sql.types.MapType;
import org.apache.spark.sql.types.StructField;
import org.apache.spark.sql.types.StructType;
import org.apache.spark.sql.types.TimestampType;
import scala.collection.JavaConverters;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs tagged SQL probes against a real Spark (3.5.2 or 4.2.0, whichever is on
 * the classpath; the source compiles unchanged against both) and writes one
 * JSON line per probe.  The harness never tries to make Spark look like StarRocks: it
 * records what Spark actually returns and lets run.py compare the two.
 *
 * Usage: SparkDiff <work-dir> <probe-file-or-dir> <output-file>
 *
 * Environment:
 *   DIFF_POLICY   LEGACY (default in this harness) or CORRECTED
 *
 * The dataset is JSON, not CSV.  Spark's CSV reader converts an empty field to
 * NULL and cannot be told otherwise, which would silently hide every
 * empty-string difference.  The JSON schema is explicit so that empty strings
 * and NULLs stay distinguishable.
 */
public final class SparkDiff {
    private static final String TIME_ZONE = "Asia/Shanghai";
    // uuuu, the proleptic year, not yyyy, the year of the era: the day before 0001-01-01 is the year 0000 of Spark's
    // proleptic Gregorian calendar (and of StarRocks), which yyyy printed as 0001 of the era BC (batch 18, M7:
    // me_date_min_sub_* compared 0001-12-31 with the 0000-12-31 of StarRocks). A year with more than four digits is
    // printed with its sign either way (+10000-01-01).
    private static final DateTimeFormatter TIMESTAMP_OUT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS");
    private static final DateTimeFormatter DATE_OUT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd");

    private SparkDiff() {}

    // ---------------------------------------------------------------- JSON ---

    private static String q(String s) {
        StringBuilder b = new StringBuilder(s.length() + 2);
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
            }
        }
        return b.append('"').toString();
    }

    private static String doubleToken(double d) {
        if (Double.isNaN(d)) {
            return "NaN";
        }
        if (Double.isInfinite(d)) {
            return d > 0 ? "Infinity" : "-Infinity";
        }
        // Double.toString is round-trippable and never uses a locale.
        return Double.toString(d);
    }

    /**
     * The proleptic local date of a java.sql.Date / Timestamp that Spark returns. Spark rebases a value to the hybrid
     * Julian calendar keeping the year, month and day fields, so the fields are right, but toLocalDate() reads the year
     * of the era: the year 0 (1 BC) of Spark's proleptic calendar came out as 0001 (batch 18, M7: me_date_min_sub_*).
     * The BC era is read back as the proleptic year 1 - year.
     */
    private static LocalDate prolepticDate(java.util.Date value) {
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getDefault());
        calendar.setTime(value);
        int year = calendar.get(Calendar.YEAR);
        if (calendar.get(Calendar.ERA) == GregorianCalendar.BC) {
            year = 1 - year;
        }
        return LocalDate.of(year, calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH));
    }

    /** Formats one cell.  The second argument drives struct/array recursion. */
    private static String fmt(Object value, DataType type) {
        if (value == null) {
            return "null";
        }
        if (type instanceof DecimalType) {
            BigDecimal bd;
            if (value instanceof BigDecimal) {
                bd = (BigDecimal) value;
            } else if (value instanceof Decimal) {
                bd = ((Decimal) value).toJavaBigDecimal();
            } else {
                bd = new BigDecimal(value.toString());
            }
            return q(bd.toPlainString());
        }
        if (type instanceof org.apache.spark.sql.types.DoubleType) {
            return q(doubleToken(((Number) value).doubleValue()));
        }
        if (type instanceof org.apache.spark.sql.types.FloatType) {
            // Spark floats compare as 32-bit values; print the shortest exact
            // decimal the float round-trips to.
            float f = ((Number) value).floatValue();
            if (Float.isNaN(f)) {
                return q("NaN");
            }
            if (Float.isInfinite(f)) {
                return q(f > 0 ? "Infinity" : "-Infinity");
            }
            return q(Float.toString(f));
        }
        if (type instanceof TimestampType) {
            LocalDateTime ldt;
            if (value instanceof Timestamp) {
                Timestamp ts = (Timestamp) value;
                ldt = prolepticDate(ts).atTime(ts.getHours(), ts.getMinutes(), ts.getSeconds(), ts.getNanos());
            } else if (value instanceof LocalDateTime) {
                ldt = (LocalDateTime) value;
            } else {
                ldt = LocalDateTime.ofInstant(((java.util.Date) value).toInstant(),
                        ZoneId.of(TIME_ZONE));
            }
            return q(ldt.format(TIMESTAMP_OUT));
        }
        if (type instanceof DateType) {
            LocalDate ld;
            if (value instanceof java.sql.Date) {
                ld = prolepticDate((java.sql.Date) value);
            } else if (value instanceof LocalDate) {
                ld = (LocalDate) value;
            } else if (value instanceof Integer) {
                ld = LocalDate.ofEpochDay((Integer) value);
            } else {
                ld = LocalDate.parse(value.toString());
            }
            return q(ld.format(DATE_OUT));
        }
        if (type instanceof org.apache.spark.sql.types.BinaryType) {
            byte[] bytes = (byte[]) value;
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return q(hex.toString());
        }
        if (type instanceof ArrayType) {
            ArrayType at = (ArrayType) type;
            List<String> parts = new ArrayList<>();
            if (value instanceof scala.collection.Seq) {
                for (Object o : JavaConverters.seqAsJavaList((scala.collection.Seq<?>) value)) {
                    parts.add(fmt(o, at.elementType()));
                }
            } else if (value instanceof Object[]) {
                for (Object o : (Object[]) value) {
                    parts.add(fmt(o, at.elementType()));
                }
            } else {
                parts.add(fmt(value, at.elementType()));
            }
            return "[" + String.join(",", parts) + "]";
        }
        if (type instanceof MapType) {
            MapType mt = (MapType) type;
            Map<String, String> parts = new LinkedHashMap<>();
            scala.collection.Map<?, ?> m = (scala.collection.Map<?, ?>) value;
            for (scala.Tuple2<?, ?> kv : JavaConverters.seqAsJavaList(m.toSeq())) {
                parts.put(String.valueOf(kv._1()), fmt(kv._2(), mt.valueType()));
            }
            return parts.entrySet().stream()
                    .map(e -> q(e.getKey()) + ":" + e.getValue())
                    .collect(Collectors.joining(",", "{", "}"));
        }
        if (type instanceof StructType) {
            StructType st = (StructType) type;
            Row row = (Row) value;
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < st.fields().length; i++) {
                StructField f = st.fields()[i];
                parts.add(q(f.name()) + ":" + fmt(row.get(i), f.dataType()));
            }
            return "{" + String.join(",", parts) + "}";
        }
        return q(value.toString());
    }

    // -------------------------------------------------------------- runner ---

    private static Map<String, String> readProbes(Path file) throws Exception {
        Map<String, String> probes = new LinkedHashMap<>();
        for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String line = raw;
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            if (line.trim().isEmpty() || line.trim().startsWith("#")) {
                continue;
            }
            int sep = line.indexOf("|||");
            if (sep < 0) {
                throw new IllegalArgumentException("probe without ||| in " + file + ": " + line);
            }
            String tag = line.substring(0, sep).trim();
            String sql = line.substring(sep + 3).trim();
            if (tag.isEmpty() || sql.isEmpty()) {
                throw new IllegalArgumentException("empty tag/sql in " + file + ": " + line);
            }
            if (probes.put(tag, sql) != null) {
                throw new IllegalArgumentException("duplicate probe tag: " + tag);
            }
        }
        return probes;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println("Usage: SparkDiff <work-dir> <probe-file-or-dir> <output-file>");
            System.exit(2);
        }
        Path work = Paths.get(args[0]);
        Path probesPath = Paths.get(args[1]);
        Path outFile = Paths.get(args[2]);

        String policy = System.getenv().getOrDefault("DIFF_POLICY", "LEGACY").toUpperCase();
        String ansi = System.getenv().getOrDefault("DIFF_ANSI", "false").toLowerCase();
        if (!ansi.equals("true") && !ansi.equals("false")) {
            throw new IllegalArgumentException("unknown DIFF_ANSI: " + ansi);
        }
        if (!policy.equals("LEGACY") && !policy.equals("CORRECTED") && !policy.equals("EXCEPTION")) {
            throw new IllegalArgumentException("unknown DIFF_POLICY: " + policy);
        }

        // Timestamp.toString() and java.sql.Date.toString() consult the JVM
        // default time zone.  Spark's session uses Asia/Shanghai, so the JVM
        // must too, otherwise the recorded wall clock drifts by eight hours.
        TimeZone.setDefault(TimeZone.getTimeZone(TIME_ZONE));

        SparkSession spark = SparkSession.builder()
                .appName("spark-compat-diff-" + policy)
                .master("local[2]")
                .config("spark.sql.warehouse.dir",
                        System.getenv().getOrDefault(
                                "DIFF_WAREHOUSE", work.resolve("warehouse").toString()))
                .config("spark.ui.enabled", "false")
                .config("spark.driver.host", "127.0.0.1")
                .config("spark.driver.bindAddress", "127.0.0.1")
                .config("spark.sql.session.timeZone", TIME_ZONE)
                .config("spark.sql.ansi.enabled", ansi)
                .config("spark.sql.legacy.timeParserPolicy", policy)
                .config("spark.sql.shuffle.partitions", "2")
                .config("spark.default.parallelism", "2")
                .config("spark.sql.adaptive.enabled", "false")
                .getOrCreate();
        spark.sparkContext().setLogLevel("ERROR");
        // The effective session conf, read back from Spark itself; run.py checks
        // it so a wrong classpath or a changed default (Spark 4 ships
        // ansi.enabled=true) cannot silently change what is being compared.
        System.out.println("SPARKDIFF-CONF {\"spark_version\":" + q(spark.version())
                + ",\"java\":" + q(System.getProperty("java.version"))
                + ",\"ansi\":" + q(spark.conf().get("spark.sql.ansi.enabled"))
                + ",\"policy\":" + q(spark.conf().get("spark.sql.legacy.timeParserPolicy"))
                + ",\"timezone\":" + q(spark.conf().get("spark.sql.session.timeZone")) + "}");

        StructType mainSchema = new StructType()
                .add("id", "int")
                .add("s", "string")
                .add("s2", "string")
                .add("d", "decimal(18,4)")
                .add("f", "double")
                .add("dt", "timestamp")
                .add("g", "int");
        Path dataDir = work.resolve("data");
        spark.read().option("timestampFormat", "yyyy-MM-dd HH:mm:ss[.SSSSSS]")
                .schema(mainSchema)
                .json(dataDir.resolve("diff_t.json").toString())
                .createOrReplaceTempView("diff_t");

        StructType d38Schema = new StructType()
                .add("id", "int")
                .add("grp", "int")
                .add("v", "decimal(38,0)");
        spark.read().schema(d38Schema)
                .json(dataDir.resolve("diff_d38.json").toString())
                .createOrReplaceTempView("diff_d38");

        // diff_edges (boundary-value matrix): every value is stored as text and cast here, the same
        // CAST('<text>' AS <type>) StarRocks uses to fill its table, so NaN, the infinities and -0.0
        // survive the load.  The view reads the file, so its columns are not constants.
        Path edges = dataDir.resolve("diff_edges.json");
        if (Files.isRegularFile(edges)) {
            String[][] edgeColumns = {
                {"c_tinyint", "TINYINT"}, {"c_smallint", "SMALLINT"}, {"c_int", "INT"},
                {"c_bigint", "BIGINT"}, {"c_float", "FLOAT"}, {"c_double", "DOUBLE"},
                {"c_dec10", "DECIMAL(10,2)"}, {"c_dec38", "DECIMAL(38,0)"},
                {"c_string", "STRING"}, {"c_date", "DATE"}, {"c_ts", "TIMESTAMP"},
                {"c_bool", "BOOLEAN"},
            };
            StructType edgeSchema = new StructType().add("id", "int");
            StringBuilder select = new StringBuilder("SELECT id");
            for (String[] column : edgeColumns) {
                edgeSchema = edgeSchema.add(column[0], "string");
                select.append(", CAST(").append(column[0]).append(" AS ").append(column[1])
                        .append(") AS ").append(column[0]);
            }
            spark.read().schema(edgeSchema).json(edges.toString())
                    .createOrReplaceTempView("diff_edges_text");
            spark.sql(select.append(" FROM diff_edges_text").toString())
                    .createOrReplaceTempView("diff_edges");
        }

        List<Path> files;
        if (Files.isDirectory(probesPath)) {
            try (Stream<Path> s = Files.list(probesPath)) {
                files = s.filter(p -> p.toString().endsWith(".sql"))
                        .sorted(Comparator.comparing(Path::toString))
                        .collect(Collectors.toList());
            }
        } else {
            files = List.of(probesPath);
        }

        try (PrintStream out = new PrintStream(new FileOutputStream(outFile.toFile()),
                true, StandardCharsets.UTF_8)) {
            for (Path file : files) {
                String group = file.getFileName().toString().replaceFirst("\\.sql$", "");
                Map<String, String> probes = readProbes(file);
                for (Map.Entry<String, String> e : probes.entrySet()) {
                    String tag = e.getKey();
                    String sql = e.getValue();
                    long started = System.nanoTime();
                    try {
                        Dataset<Row> df = spark.sql(sql);
                        StructType schema = df.schema();
                        List<Row> rows = df.collectAsList();
                        StringBuilder b = new StringBuilder(256);
                        b.append("PROBE {\"group\":").append(q(group))
                                .append(",\"tag\":").append(q(tag))
                                .append(",\"policy\":").append(q(policy))
                                .append(",\"schema\":").append(q(schema.catalogString()))
                                .append(",\"rows\":[");
                        for (int r = 0; r < rows.size(); r++) {
                            if (r > 0) {
                                b.append(',');
                            }
                            b.append('[');
                            Row row = rows.get(r);
                            for (int c = 0; c < row.size(); c++) {
                                if (c > 0) {
                                    b.append(',');
                                }
                                b.append(fmt(row.get(c), schema.fields()[c].dataType()));
                            }
                            b.append(']');
                        }
                        b.append("],\"elapsed_ms\":")
                                .append((System.nanoTime() - started) / 1_000_000L)
                                .append('}');
                        out.println(b);
                    } catch (Throwable t) {
                        String msg = t.getMessage() == null ? t.toString() : t.getMessage();
                        msg = msg.replace('\n', ' ').replace('\r', ' ');
                        out.println("PROBE {\"group\":" + q(group)
                                + ",\"tag\":" + q(tag)
                                + ",\"policy\":" + q(policy)
                                + ",\"error\":" + q(msg)
                                + ",\"elapsed_ms\":"
                                + ((System.nanoTime() - started) / 1_000_000L) + "}");
                    }
                }
            }
        }
        spark.stop();
    }
}
