"""Generates test/sql/test_spark_b9_{agg_pushdown,rounding}/{T,R}. Run with python3 -I <this> <worktree> <raw dir>.

Every result row is taken from the Spark output files of b9/raw (x-35-false.txt for LEGACY, x-42-true.txt for ANSI)
and of b9/raw-t, the supplementary run of spark-expected.md section 4 (y-35-false.txt, y-42-true.txt, read from the
sibling directory raw-t of <raw dir>), NULL written as None; nothing is computed here. The pushdown values are
research-l2-l5 p1/p2/p3 (README 2.1) and raw-t t2-t5. An error row is a [REGEX] of the error class; the class is
checked against the raw ERR line where Spark printed it (4.2.0 printed an empty line for the 38 digit overflow and both
versions for NON_FOLDABLE_INPUT: those classes are the lead's measurement, audit-b9.md Q3/Q4).
"""
import os
import sys

WT, RAW = sys.argv[1], sys.argv[2]


def read_raw(name):
    out = {}
    cur = None
    for line in open(os.path.join(RAW, name)).read().splitlines():
        if line.startswith("g") and ".sql " in line:
            g, rest = line.split(" ", 1)
            status, _, first = rest.partition(" ")
            cur = g[:-4]
            out[cur] = [status, [first] if status == "OK" else [first]]
        else:
            out[cur][1].append(line)
    return out


RAW_T = os.path.join(os.path.dirname(os.path.abspath(RAW)), "raw-t")


def read_raw_t(name):
    out = {}
    for line in open(os.path.join(RAW_T, name)).read().splitlines():
        if line.startswith("t") and ".sql " in line:
            t, rest = line.split(" ", 1)
            status, _, first = rest.partition(" ")
            out[t[:-4]] = [status, [first]]
    return out


T_LEG = read_raw_t("y-35-false.txt")
T_ANSI = read_raw_t("y-42-true.txt")
T_ALL = [read_raw_t(n) for n in ("y-35-false.txt", "y-35-true.txt", "y-42-false.txt", "y-42-true.txt")]


def t_rows(raw, t):
    status, lines = raw[t]
    assert status == "OK", (t, status)
    return [l.replace("NULL", "None") for l in lines]


def t_err(t, v42, error_class):
    """The [REGEX] of an error every run raised; the 3.5.2 lines print the class when Spark gave one."""
    assert all(r[t][0] == "ERR" for r in T_ALL), t
    printed = [r[t][1][0] for r in T_ALL[:2]] if not v42 else [r[t][1][0] for r in T_ALL[2:]]
    assert all(error_class in line or line == "" for line in printed), (t, printed)
    return ["[REGEX].*" + error_class + ".*"]


LEG = read_raw("x-35-false.txt")
ANSI = read_raw("x-42-true.txt")
ANSI35 = read_raw("x-35-true.txt")
LEG42 = read_raw("x-42-false.txt")


def rows_checked(raw, g):
    return rows(raw, g)


def rows(raw, g):
    status, lines = raw[g]
    assert status == "OK", (g, status)
    return [l.replace("NULL", "None") for l in lines]


class Case:
    def __init__(self, name, header):
        self.name = name
        self.t = ["-- name: " + name] + header
        self.r = ["-- name: " + name]

    def stmt(self, sql, result=None):
        self.t.append(sql)
        self.r.append(sql)
        self.r.append("-- result:")
        if result:
            self.r.extend(result)
        self.r.append("-- !result")

    def comment(self, text):
        self.t.append("-- " + text)

    def write(self):
        for kind, lines in (("T", self.t), ("R", self.r)):
            d = os.path.join(WT, "test/sql", self.name, kind)
            os.makedirs(d, exist_ok=True)
            open(os.path.join(d, self.name), "w").write("\n".join(lines) + "\n")


# ------------------------------------------------------------------ 9a
c = Case("test_spark_b9_agg_pushdown", [
    "-- Phase 2 batch 9, 9a (batch9-l2-l5.md section 1, audit-b9.md): with the aggregate push down forced and the",
    "-- runtime filters off, an aggregate whose argument can raise stays above the join in ANSI mode, so the 'x' row",
    "-- that the join removes is never cast. Expected values: Spark 4.2.0 ANSI, research-l2-l5 p1 (1, 5), p2 (1, 6);",
    "-- p3 (a raising WHERE conjunct) raises in Spark as well.",
])
c.stmt("set sql_dialect = 'starrocks';")
c.stmt('CREATE TABLE b9f (k INT, s VARCHAR(10)) ENGINE=OLAP DUPLICATE KEY(k) DISTRIBUTED BY HASH(k) BUCKETS 3 '
       'PROPERTIES("replication_num"="1");')
c.stmt('CREATE TABLE b9d (k INT) ENGINE=OLAP DUPLICATE KEY(k) DISTRIBUTED BY HASH(k) BUCKETS 3 '
       'PROPERTIES("replication_num"="1");')
c.stmt("INSERT INTO b9f VALUES (1, '5'), (2, 'x');")
c.stmt("INSERT INTO b9d VALUES (1);")
c.stmt("set cbo_push_down_aggregate_mode = 1;")
c.stmt("set runtime_join_filter_push_down_limit = 0;")
c.stmt("set enable_global_runtime_filter = false;")
c.stmt("set sql_dialect = 'spark';")
c.stmt("set spark_version = '4.2';")
c.stmt("set spark_ansi_enabled = true;")
c.stmt("select d.k, max(cast(f.s as int)) from b9f f join b9d d on f.k = d.k group by d.k;", ["1\t5"])
c.stmt("select d.k, max(f.k + cast(f.s as int)) from b9f f join b9d d on f.k = d.k group by d.k;", ["1\t6"])
c.stmt("select d.k, max(f.s) from b9f f join b9d d on f.k = d.k where cast(f.s as int) > 0 group by d.k;",
       ["[REGEX].*CAST_INVALID_INPUT.*"])
c.comment("spark-expected.md section 4 T2 (raw-t t2-t5): a WHERE on the grouping side, min, and a raising branch of")
c.comment("CASE/IF keep the cast above the join as well")
c.stmt("select d.k, max(cast(f.s as int)) from b9f f join b9d d on f.k = d.k where d.k > 0 group by d.k;",
       t_rows(T_ANSI, "t2"))
c.stmt("select d.k, min(cast(f.s as int)) from b9f f join b9d d on f.k = d.k group by d.k;", t_rows(T_ANSI, "t3"))
c.stmt("select d.k, max(case when f.k > 0 then cast(f.s as int) else f.k end) from b9f f join b9d d on f.k = d.k "
       "group by d.k;", t_rows(T_ANSI, "t4"))
c.stmt("select d.k, max(if(f.k > 0, cast(f.s as int), f.k)) from b9f f join b9d d on f.k = d.k group by d.k;",
       t_rows(T_ANSI, "t5"))
c.stmt("set sql_dialect = 'starrocks';")
c.stmt("set cbo_push_down_aggregate_mode = 0;")
c.stmt("drop table b9d;")
c.stmt("drop table b9f;")
c.write()

# ------------------------------------------------------------------ 9b
c = Case("test_spark_b9_rounding", [
    "-- Phase 2 batch 9, 9b (batch9-l2-l5.md section 2, audit-b9.md): bround, ceil/floor/ceiling with a scale, and",
    "-- round of a DOUBLE/FLOAT on the decimal form. Every expected value is b9/raw (Spark 3.5.2 with ANSI off for the",
    "-- LEGACY round, Spark 4.2.0 with ANSI on for the ANSI round; the four outputs agree except the overflow errors).",
    "-- The queries are b9/raw/g1-g18.sql; a DOUBLE/FLOAT result is selected as cast(... as string), the Spark text of",
    "-- the value (Double.toString), which is what the Spark output shows. The view columns are the same expressions.",
    "-- The supplementary cases are b9/raw-t/t1-t21.sql (spark-expected.md section 4): a result outside 38 digits",
    "-- raises in LEGACY and ANSI, DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION in 3.5.2 and NUMERIC_VALUE_OUT_OF_RANGE in",
    "-- 4.2.0; a NULL round/bround scale is a NULL; a column scale of bround is DATATYPE_MISMATCH.NON_FOLDABLE_INPUT.",
])
c.stmt("set sql_dialect = 'starrocks';")
c.stmt('CREATE TABLE t9 (k INT, v DECIMAL(7, 2), i INT, b TINYINT, l BIGINT, d DOUBLE, f FLOAT) ENGINE=OLAP '
       'DUPLICATE KEY(k) DISTRIBUTED BY HASH(k) BUCKETS 3 PROPERTIES("replication_num"="1");')
c.stmt("INSERT INTO t9 VALUES (1, 1.25, 25, 25, 35, 0.285, 0.285), (2, -2.75, -35, -15, -25, 2.675, 1.15), "
       "(3, 0.05, 0, 0, 123456789, -0.125, -2.5), (4, NULL, NULL, NULL, NULL, NULL, NULL);")
c.stmt("set sql_dialect = 'spark';")

Q = [
    ("g1", "select k, bround(v,1), bround(v,0), bround(v,-1), bround(v), typeof(bround(v,1)), typeof(bround(v,-1)), "
           "typeof(bround(v)) from t9 order by k;"),
    ("g2", "select k, bround(i,-1), bround(b,-1), bround(l,-1), bround(i), typeof(bround(i,-1)), typeof(bround(b,-1)), "
           "typeof(bround(l,-1)) from t9 order by k;"),
    ("g3", "select k, cast(bround(d,2) as string), cast(bround(f,1) as string), cast(bround(d) as string), "
           "cast(bround(d,-1) as string), typeof(bround(d,2)), typeof(bround(f,1)) from t9 order by k;"),
    ("g4", "select k, cast(round(d,2) as string), cast(round(f,1) as string), cast(round(d,0) as string), "
           "cast(round(d,-1) as string), cast(round(d) as string), typeof(round(d,2)), typeof(round(f,1)) "
           "from t9 order by k;"),
    ("g5", "select k, ceil(v,1), floor(v,1), ceil(v,-1), floor(v,-1), ceil(v,3), typeof(ceil(v,1)), "
           "typeof(floor(v,-1)), typeof(ceil(v,3)) from t9 order by k;"),
    ("g6", "select k, ceil(i,-1), floor(b,-1), ceil(l,1), floor(l,-2), ceil(i,0), typeof(ceil(i,-1)), "
           "typeof(floor(b,-1)), typeof(ceil(l,1)), typeof(ceil(i,0)) from t9 order by k;"),
    ("g7", "select k, ceil(d,2), floor(d,-1), ceil(f,1), floor(f,0), typeof(ceil(d,2)), typeof(floor(d,-1)), "
           "typeof(ceil(f,1)) from t9 order by k;"),
    ("g8", "select ceiling(cast(1.234 as decimal(7,3)), 2), typeof(ceiling(cast(1.234 as decimal(7,3)), 2));"),
    ("g9", "select bround(cast(2147483647 as int), -1);"),
    ("g10", "select round(cast(125 as tinyint), -1);"),
    ("g11", "select bround(cast(125 as tinyint), -1), bround(cast(127 as tinyint), -2);"),
    ("g12", "select bround(cast(127 as tinyint), -1);"),
    ("g13", "select ceil(cast(1e300 as double), 2);"),
    ("g14", "select ceil(cast('NaN' as double), 1), floor(cast('Infinity' as double), 1);"),
    ("g15", "select cast(bround(cast('NaN' as double), 1) as string), cast(round(cast('Infinity' as double), 2) as "
            "string), cast(bround(cast('-Infinity' as float), 1) as string);"),
    ("g16", "select k, ceil(v, k) from t9;"),
    ("g17", "select ceil(cast(9.5 as decimal(38,1)), 0), typeof(ceil(cast(9.5 as decimal(38,1)), 0)), "
            "floor(cast(-99999999999999999999999999999999999.5 as decimal(36,1)), -2), "
            "typeof(floor(cast(-99999999999999999999999999999999999.5 as decimal(36,1)), -2));"),
    ("g18", "select bround(cast(1.25 as decimal(38,2)), 1), typeof(bround(cast(1.25 as decimal(38,2)), 1)), "
            "round(cast(9.95 as decimal(38,2)), 1), typeof(round(cast(9.95 as decimal(38,2)), 1));"),
]
# raw-t (spark-expected.md section 4): the Spark SQL of tN.sql on the table t9; a DOUBLE result is selected as
# cast(... as string) (the Spark text), and t21's view t9b is an inline subquery
BIG = "cast(99999999999999999999999999999999999999 as decimal(38,0))"
TQ = [
    ("t1", "select typeof(floor(f, 0)), typeof(bround(v, 0)), typeof(bround(i)), typeof(bround(b)), "
           "typeof(bround(l,-1)) from t9 limit 1;"),
    ("t6", "select ceil(" + BIG + ", -1);"),
    ("t7", "select typeof(ceil(" + BIG + ", -1));"),
    ("t8", "select round(" + BIG + ", -1), typeof(round(" + BIG + ", -1));"),
    ("t9", "select bround(cast(99999999999999999999999999999999999995 as decimal(38,0)), -1);"),
    ("t10", "select floor(cast(-9.99 as decimal(38,2)), 0), typeof(floor(cast(-9.99 as decimal(38,2)), 0));"),
    ("t11", "select bround(v, k) from t9;"),
    ("t12", "select bround(1.25, null);"),
    ("t13", "select cast(round(2.5d, null) as string), typeof(round(2.5d, null));"),
    ("t14", "select ceil('1.5', 1), typeof(ceil('1.5', 1));"),
    ("t15", "select ceil(null, 1), typeof(ceil(null, 1));"),
    ("t16", "select floor(cast(15 as smallint), -1), typeof(floor(cast(15 as smallint), -1));"),
    ("t17", "select ceil(1.5, 2147483647), typeof(ceil(1.5, 2147483647));"),
    ("t18", "select cast(round(2.5d, -400) as string), cast(bround(1.0E23d, -22) as string), "
            "cast(round(1.0E23d, -22) as string);"),
    ("t19", "select cast(round(2.0E-3d, 3) as string), cast(round(1.0E23d, -22) as string), cast(2.0E-3d as string), "
            "cast(1.0E23d as string), cast(round(5.0E-324d, 330) as string), cast(4.35d as string), "
            "cast(round(4.35d,1) as string), cast(round(1.005d, 2) as string), cast(round(9.995d, 2) as string), "
            "cast(round(8.41d, 1) as string);"),
    ("t20", "select cast(2.0E-3d as string), cast(1.0E23d as string), cast(2.0E-3d * 1 as string), "
            "cast(round(1.0E-5d * 3, 5) as string), cast(1.0E-5d * 3 as string), cast(round(0.1d + 0.2d, 16) as "
            "string), cast(0.1d+0.2d as string), cast(round(100.0d/3, 14) as string);"),
    ("t21", "select ceil(v, 1), floor(v, -1), bround(v, 1), bround(v) from (select cast(1.25 as decimal(7,2)) v) t9b;"),
]
# (3.5.2 class, 4.2.0 class)
OVERFLOW = ("DECIMAL_PRECISION_EXCEEDS_MAX_PRECISION", "NUMERIC_VALUE_OUT_OF_RANGE.WITHOUT_SUGGESTION")
TERR = {
    "t6": OVERFLOW,
    "t8": OVERFLOW,
    "t9": OVERFLOW,
    "t11": ("DATATYPE_MISMATCH.NON_FOLDABLE_INPUT", "DATATYPE_MISMATCH.NON_FOLDABLE_INPUT"),
}
ERR = {
    ("g9", True): "[REGEX].*ARITHMETIC_OVERFLOW.*",
    ("g10", True): "[REGEX].*ARITHMETIC_OVERFLOW.*",
    ("g12", True): "[REGEX].*ARITHMETIC_OVERFLOW.*",
    ("g13", True): "[REGEX].*NUMERIC_VALUE_OUT_OF_RANGE.*",
    ("g16", False): "[REGEX].*NON_FOLDABLE_ARGUMENT.*",
    ("g16", True): "[REGEX].*NON_FOLDABLE_ARGUMENT.*",
}
# the raw ERR lines that the regex stands for (checked, not copied)
for (g, ansi), regex in ERR.items():
    name = regex.split(".*")[1]
    # both Spark versions raise; the error class is printed by one of them at least (3.5 prints no class for
    # NON_FOLDABLE, 4.2 printed an empty line for the g13 error)
    pair = (ANSI, ANSI35) if ansi else (LEG, LEG42)
    assert all(r[g][0] == "ERR" for r in pair), (g, ansi)
    assert any(name in r[g][1][0] for r in pair), (g, ansi, [r[g] for r in pair])

# the view: the same expressions, values in the order of the queries above (g1 col 1, g2 col 1, g3 col 1, g4 col 1,
# g5 col 4, g7 col 1)
VIEW = "k, bround(v, 1) e1, bround(i, -1) e2, bround(d, 2) e3, round(d, 2) e4, floor(v, -1) e5, ceil(d, 2) e7"
VIEW_COLS = [("g1", 1), ("g2", 1), ("g3", 1), ("g4", 1), ("g5", 4), ("g7", 1)]


def view_rows(raw):
    cols = {g: [r.split("\t") for r in rows(raw, g)] for g, _ in VIEW_COLS}
    out = []
    for i in range(4):
        out.append("\t".join([cols["g1"][i][0]] + [cols[g][i][j] for g, j in VIEW_COLS]))
    return out


def view_types(raw):
    # typeof(bround(v,1)) g1 col 5, typeof(bround(i,-1)) g2 col 5, typeof(bround(d,2)) g3 col 5,
    # typeof(round(d,2)) g4 col 6, typeof(floor(v,-1)) g5 col 7, typeof(ceil(d,2)) g7 col 5
    first = {g: rows(raw, g)[0].split("\t") for g in ("g1", "g2", "g3", "g4", "g5", "g7")}
    return ["\t".join([first["g1"][5], first["g2"][5], first["g3"][5], first["g4"][6], first["g5"][7],
                       first["g7"][5]])]


VIEW_READ = "select k, e1, e2, cast(e3 as string), cast(e4 as string), e5, e7 from {} order by k;"
VIEW_TYPEOF = ("select typeof(e1), typeof(e2), typeof(e3), typeof(e4), typeof(e5), typeof(e7) from {} "
               "limit 1;")

for ansi, raw, version, view in ((False, LEG, "3.5", "v9"), (True, ANSI, "4.2", "v9a")):
    c.comment(("ANSI" if ansi else "LEGACY") + " (Spark " + version + "): b9/raw/x-" +
              ("42-true" if ansi else "35-false") + ".txt")
    c.stmt("set spark_version = '" + version + "';")
    c.stmt("set spark_ansi_enabled = " + ("true" if ansi else "false") + ";")
    for g, sql in Q:
        if (g, ansi) in ERR:
            c.stmt(sql, [ERR[(g, ansi)]])
        else:
            c.stmt(sql, rows(raw, g))
    c.stmt("select ceil(1.5, null);", ["[REGEX].*NON_FOLDABLE_ARGUMENT.*"])
    traw = T_ANSI if ansi else T_LEG
    c.comment("spark-expected.md section 4 (raw-t, T1 and T3-T7)")
    for t, sql in TQ:
        if t in TERR:
            c.stmt(sql, t_err(t, ansi, TERR[t][1] if ansi else TERR[t][0]))
        else:
            c.stmt(sql, t_rows(traw, t))
    c.stmt("create view " + view + " as select " + VIEW + " from t9;")
for view in ("v9", "v9a"):
    for ansi, raw, version in ((False, LEG, "3.5"), (True, ANSI, "4.2")):
        c.comment("the view " + view + " read with ANSI " + ("on" if ansi else "off"))
        c.stmt("set spark_version = '" + version + "';")
        c.stmt("set spark_ansi_enabled = " + ("true" if ansi else "false") + ";")
        c.stmt(VIEW_TYPEOF.format(view), view_types(raw))
        c.stmt(VIEW_READ.format(view), view_rows(raw))
c.stmt("set sql_dialect = 'starrocks';")
c.stmt("drop view v9a;")
c.stmt("drop view v9;")
c.stmt("drop table t9;")
c.write()
print("ok")
