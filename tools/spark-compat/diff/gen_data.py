#!/usr/bin/env python3
r"""Generate the deterministic differential dataset.

One logical dataset is emitted twice:

  diff_t.json   read by Spark with an explicit schema (JSON keeps "" != NULL)
  diff_t.tsv    stream-loaded into StarRocks (\N is the NULL token)

  diff_d38.json / diff_d38.tsv
                DECIMAL(38,0) values used for accumulator-overflow probes

Spark's CSV reader converts an empty field into NULL no matter which options
are used, so the Spark side must read JSON.  The two files therefore carry the
same values through different encodings.

String rules for the TSV: no tab, no CR/LF, no backslash.  A value that looked
like the NULL token would also be ambiguous, so none is generated.
"""
import argparse
import json
import os
import random

NULL = "\\N"
SEED = 20261110


def ts(y, mo, d, h=0, mi=0, s=0, us=0):
    base = f"{y:04d}-{mo:02d}-{d:02d} {h:02d}:{mi:02d}:{s:02d}"
    return base if us == 0 else f"{base}.{us:06d}"


def check_string(value, where):
    if value is None:
        return
    if not isinstance(value, str):
        return
    if "\t" in value or "\n" in value or "\r" in value:
        raise ValueError(f"tab/newline in {where}: {value!r}")
    if "\\" in value:
        # Stream load interprets backslash escapes; keep the corpus free of
        # them rather than relying on one client's escaping rules.
        raise ValueError(f"backslash in {where}: {value!r}")
    if value == "NULL":
        # The mysql client prints a SQL NULL as the text NULL.  Lower-case
        # "null" is kept so cascaded string handling is still exercised.
        raise ValueError(f"ambiguous NULL string in {where}: {value!r}")


def build_main():
    """~30 edge rows plus 1000 deterministic bulk rows."""
    rows = []
    # columns: id, s, s2, d, f, dt, g
    rows += [
        (1, "", "0", "0.0000", 0.0, ts(2020, 1, 1), 0),
        (2, None, "1", "-0.0001", -0.0, ts(2021, 2, 27, 14, 2, 2), 0),
        (3, "a-b-c", "12", "1.5000", 0.1, ts(2024, 2, 29, 23, 59, 59, 999999), 1),
        (4, "-a-", "1234567890", "-1.5000", 3.141592653589793, ts(2026, 12, 31), 1),
        (5, "a--b", "-12", "99999999999999.9999", 1e308, ts(2021, 9, 6, 12), 2),
        (6, "a--b--c", " 42 ", "-99999999999999.9999", 5e-324, ts(2021, 3, 1, 1, 1, 1, 1), 2),
        (7, "中-文-字", "0042", "0.0005", 123456789012345.0, ts(1970, 1, 1), 3),
        (8, "--", "42x", "2.0005", -123456789012345.0, ts(2000, 2, 29, 12, 30, 45, 500000), 3),
        (9, "-", "", "3.0005", 2.5, ts(2025, 1, 1), 4),
        (10, "", None, "4.0005", -2.5, ts(2025, 12, 31, 23, 59, 59), 4),
        (11, "x", None, None, None, None, 5),
        (12, "abcdef", "9223372036854775807", "1234.5678", 1.7976931348623157e308,
         ts(2037, 12, 31, 23, 59, 59, 999999), 5),
        (13, "a,b", "-9223372036854775808", "-1234.5678", 1e-308, ts(1969, 12, 31, 23, 59, 59), 6),
        (14, "a,b,c", "000", "10.0000", 1e15, ts(2022, 6, 15, 6, 6, 6), 6),
        (15, " padded ", "  ", "0.5000", -1e15, ts(2023, 3, 31), 7),
        (16, "back slash", "N", "1.0000", 0.30000000000000004, ts(2023, 5, 31, 23), 7),
        (17, "trailing ", "1e3", "7.7777", 1.0000000000000002, ts(2021, 1, 3), 8),
        (18, " leading", "1-2-3", "8.8888", 2.0, ts(2021, 1, 10, 12), 8),
        (19, "a1b2", "1-2-3-4-5", "9.9999", -2.0, ts(2020, 12, 31, 23, 59, 59), 9),
        (20, "0", "x-", "0.1234", 0.5, ts(2021, 7, 4, 12), 9),
        (21, "null_value", "+42", "0.9999", 1e-323, ts(2024, 2, 29), 9),
        (22, "héllo wörld", "１２３", "-0.9999", -5e-324, ts(999, 2, 9, 1, 2, 3, 123), 9),
        (23, "日本語", "0000000001", "99999999999.9999", 1e-300, ts(2024, 12, 31, 23, 59, 59, 1), 10),
        (24, "a'b", '"', "-99999999999.9999", -1e308, ts(2024, 1, 1), 10),
        (25, "emoji 😀-x", "42 ", "1.0050", 2.2250738585072014e-308, ts(2024, 3, 1, 0, 0, 0, 999999), None),
        (26, "  ", "N", "-1.0050", -2.2250738585072014e-308, ts(2024, 2, 28, 23, 59, 59, 500000), None),
        (27, "abc-ABC-123", "3.14", "0.0000", 0.0, ts(1970, 1, 1, 8), 10),
        (28, "a-b-c-d-e-f", "0", "-0.0000", -0.0, ts(2038, 1, 19, 3, 14, 7), 10),
    ]

    rnd = random.Random(SEED)
    for i in range(29, 1029):
        s = "k%d-%d" % (i, i % 7)
        s2 = str((i * 37) % 100000)
        d = "%d.%04d" % (((i * 13) % 200000) - 100000, (i * 7) % 10000)
        f = round((((i * 31) % 100000) - 50000) / 7.0, 6)
        dt = ts(2020 + (i % 5), 1 + (i % 12), 1 + (i % 28),
                i % 24, (i * 3) % 60, (i * 7) % 60, (i * 11) % 1000000)
        rows.append((i, s, s2, d, f, dt, i % 10))
    # Keep the generator deterministic even if a future edit removes rnd use.
    _ = rnd.random()
    return rows


def build_d38():
    """DECIMAL(38,0) rows: single, overflow, all-NULL, and empty groups."""
    big = "9" * 37 + "7"  # 9.7e37; two of them overflow DECIMAL(38,0)
    return [
        (1, 1, "90000000000000000000000000000000000000"),
        (2, 2, big),
        (3, 2, big),
        (4, 3, "75000000000000000000000000000000000000"),
        (5, 3, "75000000000000000000000000000000000000"),
        (6, 4, "10000000000000000000000000000000000000"),
        (7, 4, "99999999999999999999999999999999999999"),
        (8, 5, None),
        (9, 5, None),
        (10, 6, "10000000000000000000000000000000000000"),
        (11, 6, "20000000000000000000000000000000000000"),
    ]


# diff_edges: one column per type of the boundary-value matrix (probes/gen_edges.py), one row per kind
# of boundary value.  A cell is NULL where the kind does not apply to the type.  Every value is
# stored as text: both engines build the typed table with CAST('<text>' AS <type>), because
# neither a JSON number nor a stream-load field can carry NaN, the infinities or -0.0 portably.
#   (column, Spark/dialect type used in CAST, StarRocks storage type)
EDGE_COLUMNS = [
    ("c_tinyint", "TINYINT", "TINYINT"),
    ("c_smallint", "SMALLINT", "SMALLINT"),
    ("c_int", "INT", "INT"),
    ("c_bigint", "BIGINT", "BIGINT"),
    ("c_float", "FLOAT", "FLOAT"),
    ("c_double", "DOUBLE", "DOUBLE"),
    ("c_dec10", "DECIMAL(10,2)", "DECIMAL(10,2)"),
    ("c_dec38", "DECIMAL(38,0)", "DECIMAL(38,0)"),
    ("c_string", "STRING", "VARCHAR(65533)"),
    ("c_date", "DATE", "DATE"),
    ("c_ts", "TIMESTAMP", "DATETIME"),
    ("c_bool", "BOOLEAN", "BOOLEAN"),
]
_NINES38 = "9" * 38
#   (id, kind, {column: text})
EDGE_ROWS = [
    (1, "zero", {"c_tinyint": "0", "c_smallint": "0", "c_int": "0", "c_bigint": "0",
                 "c_float": "0.0", "c_double": "0.0", "c_dec10": "0.00", "c_dec38": "0",
                 "c_string": "0", "c_date": "1970-01-01", "c_ts": "1970-01-01 00:00:00",
                 "c_bool": "false"}),
    (2, "negzero", {"c_float": "-0.0", "c_double": "-0.0", "c_string": "-0.0"}),
    (3, "nan", {"c_float": "NaN", "c_double": "NaN", "c_string": "NaN"}),
    (4, "posinf", {"c_float": "Infinity", "c_double": "Infinity", "c_string": "Infinity"}),
    (5, "neginf", {"c_float": "-Infinity", "c_double": "-Infinity", "c_string": "-Infinity"}),
    (6, "null", {}),
    (7, "max", {"c_tinyint": "127", "c_smallint": "32767", "c_int": "2147483647",
                "c_bigint": "9223372036854775807", "c_float": "3.4028235E38",
                "c_double": "1.7976931348623157E308", "c_dec10": "99999999.99",
                "c_dec38": _NINES38, "c_date": "9999-12-31",
                "c_ts": "9999-12-31 23:59:59.999999", "c_bool": "true"}),
    (8, "min", {"c_tinyint": "-128", "c_smallint": "-32768", "c_int": "-2147483648",
                "c_bigint": "-9223372036854775808", "c_float": "-3.4028235E38",
                "c_double": "-1.7976931348623157E308", "c_dec10": "-99999999.99",
                "c_dec38": "-" + _NINES38, "c_date": "0001-01-01",
                "c_ts": "0001-01-01 00:00:00"}),
    (9, "empty", {"c_string": ""}),
    (10, "tiny", {"c_float": "1.4E-45", "c_double": "4.9E-324"}),
]


def build_edges():
    return [dict({"id": ident}, **{name: values.get(name) for name, _, _ in EDGE_COLUMNS})
            for ident, _, values in EDGE_ROWS]


def values_tsv(row):
    out = []
    for v in row:
        if v is None:
            out.append(NULL)
        elif isinstance(v, float):
            # repr round-trips and never uses a locale.
            out.append(repr(v))
        else:
            out.append(str(v))
    return "\t".join(out)


def write_tsv(path, rows, header):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(header + "\n")
        for row in rows:
            f.write(values_tsv(row) + "\n")


def write_json(path, objects):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        for obj in objects:
            f.write(json.dumps(obj, ensure_ascii=False, allow_nan=False) + "\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out-dir", required=True)
    args = parser.parse_args()
    out = args.out_dir
    os.makedirs(out, exist_ok=True)

    main_rows = build_main()
    d38_rows = build_d38()

    for i, row in enumerate(main_rows):
        ident, s, s2, d, f, dt, g = row
        for name, val in (("s", s), ("s2", s2)):
            check_string(val, f"diff_t row {ident} column {name}")

    write_tsv(os.path.join(out, "diff_t.tsv"), main_rows, "id\ts\ts2\td\tf\tdt\tg")
    write_json(os.path.join(out, "diff_t.json"), [
        {"id": ident, "s": s, "s2": s2, "d": d, "f": f, "dt": dt, "g": g}
        for ident, s, s2, d, f, dt, g in main_rows
    ])

    write_tsv(os.path.join(out, "diff_d38.tsv"), d38_rows, "id\tgrp\tv")
    write_json(os.path.join(out, "diff_d38.json"), [
        {"id": ident, "grp": grp, "v": v} for ident, grp, v in d38_rows
    ])

    edge_rows = build_edges()
    write_json(os.path.join(out, "diff_edges.json"), edge_rows)

    print(f"diff_t: {len(main_rows)} rows; diff_d38: {len(d38_rows)} rows; "
          f"diff_edges: {len(edge_rows)} rows -> {out}")


if __name__ == "__main__":
    main()
