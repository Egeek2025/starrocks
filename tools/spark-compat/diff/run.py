#!/usr/bin/env python3
"""Differential acceptance harness for the StarRocks Spark SQL dialect.

StarRocks (``SET sql_dialect='spark'``) is compared against a real Apache Spark
(``--spark-version 3.5``: 3.5.2, the default; ``--spark-version 4.2``: 4.2.0)
under two parser policies:

  LEGACY     spark.sql.legacy.timeParserPolicy=LEGACY
  CORRECTED  the Spark 4.2 default (3.5 defaults to EXCEPTION, which formats and parses the same way)

Batch 29: StarRocks runs once per policy as well (SET spark_time_parser_policy='<policy>' in every
session), and each Spark policy run is compared with the StarRocks run of the same policy. Only the
probes whose SQL can depend on the policy (the date pattern functions, see POLICY_DEPENDENT) are run
again for the second policy; the others take the result of the first run.

A probe passes only when StarRocks matches Spark under the policy being
compared.  Expected differences must be listed in allowlist.csv, keyed by
(probe, version, policy, side), together with the observed value of both sides; an
entry is accepted only while those values still match, and an entry whose
probe no longer differs is a stale failure.  Anything else is a failure and
makes the run exit 1.

Usage:
  python3 run.py
  python3 run.py --policies LEGACY
  python3 run.py --only aggregates,datetime
  python3 run.py --only 'v42_*'        # globs are accepted
  python3 run.py --spark-version 4.2   # Spark 4.2.0 + JDK 21, SR gets spark_version='4.2'
  python3 run.py --spark-only --spark-version 4.2 --only 'v42_*'   # no StarRocks at all
  python3 run.py --sr-host 127.0.0.1 --sr-port 9030
  python3 run.py --skip-load
  python3 run.py --update-allowlist   # writes TODO entries; review them!
  python3 run.py --prune-allowlist    # deletes the entries this run reports as stale
  python3 run.py --view-check --spark-version 4.2   # SR only: view read-back vs direct result
  python3 run.py --strict             # plus -0.0 sign and column-type checks (separate list)

The harness never modifies StarRocks sources and never restarts anything.
"""
import argparse
import csv
import fnmatch
import json
import math
import os
import re
import shutil
import subprocess
import sys
import time
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
from pathlib import Path

DIFF_DIR = Path(__file__).resolve().parent
PROBES_DIR = DIFF_DIR / "probes"
DEFAULT_DB = "spark_diff"
DEFAULT_ANSI = "false"
ANSI_VALUES = ("false", "true")

POLICIES = ("LEGACY", "CORRECTED")
SPARK_VERSIONS = ("3.5", "4.2")
DEFAULT_SPARK_VERSION = "3.5"
# 3.5: classpath from the offline maven repository and java/javac from PATH,
# exactly as before.  4.2: the installed distribution plus its own JDK.
SPARK_PROFILES = {
    "3.5": {"jar": "spark-sql_2.12-3.5.2.jar", "home": None, "java_home": None,
            "prefix": "3.5."},
    "4.2": {"jar": "spark-sql_2.13-4.2.0.jar",
            "home": "/opt/cluster/spark/oss-4.2.0",
            "java_home": "/usr/java/jdk-21.0.9", "prefix": "4.2."},
}
PRECONNECT = (
    "SET enable_profile=false;\n"
    "SET sql_dialect='spark';\n"
    "SET time_zone='Asia/Shanghai';\n"
)


def preconnect_for(spark_version, ansi=DEFAULT_ANSI, policy="LEGACY"):
    """Per-connection prelude; the Spark version, the ansi mode and the time parser policy select the dialect
    semantics.

    The Spark side of the harness runs with the same ansi value and with each timeParserPolicy, so the StarRocks
    session pins both: with ansi=false 4.2 does not turn ANSI on by default, and the default time parser policy
    follows the version (batch 29: StarRocks implements LEGACY, CORRECTED and EXCEPTION).
    """
    return (PRECONNECT + f"SET spark_version='{spark_version}';\n"
            f"SET spark_ansi_enabled={ansi};\n"
            f"SET spark_time_parser_policy='{policy}';\n")


def versioned(name, version, ext, ansi=DEFAULT_ANSI):
    """3.5 keeps the historical file names; other versions get a suffix, ansi=true one more."""
    base = f"{name}{ext}" if version == DEFAULT_SPARK_VERSION else f"{name}_{version}{ext}"
    return base if ansi == DEFAULT_ANSI else base[:-len(ext)] + "_ansi" + ext


def spark_result_name(version, policy, ansi=DEFAULT_ANSI):
    stem = "spark" if version == DEFAULT_SPARK_VERSION else f"spark_{version}"
    name = f"{stem}_{policy}.jsonl"
    return name if ansi == DEFAULT_ANSI else name[:-len(".jsonl")] + "_ansi.jsonl"


def sr_result_name(version, ansi=DEFAULT_ANSI, policy="LEGACY"):
    """LEGACY keeps the historical name; the StarRocks run of another policy adds the policy."""
    stem = "starrocks" if policy == "LEGACY" else f"starrocks_{policy}"
    return versioned(stem, version, ".jsonl", ansi)


# Batch 29: the probes whose StarRocks result can depend on spark_time_parser_policy, i.e. that call a date
# pattern function (formatting or parsing with a pattern, to_char of a date). Every other probe gives the same
# StarRocks result under every policy, so it runs once.
POLICY_DEPENDENT = re.compile(
    r"\b(date_format|from_unixtime|to_date|to_timestamp|try_to_date|try_to_timestamp|unix_timestamp|"
    r"to_unix_timestamp|to_char|to_varchar|date_parse_matrix|date_format_matrix)\b", re.IGNORECASE)


class SrResultsByPolicy(dict):
    """The StarRocks results of one run per policy: {policy: {tag: record}}."""


def sr_for(sr_results, policy):
    """The StarRocks results compared with the Spark run of `policy` (a flat dict is used for every policy)."""
    if isinstance(sr_results, SrResultsByPolicy):
        return sr_results[policy]
    return sr_results


def spark_profile(version, spark_home, java_home):
    if version not in SPARK_PROFILES:
        raise HarnessError(f"unknown --spark-version {version!r}; "
                           f"expected one of {', '.join(SPARK_VERSIONS)}")
    profile = dict(SPARK_PROFILES[version])
    if spark_home:
        profile["home"] = spark_home
    if java_home:
        profile["java_home"] = java_home
    return profile
CONN_ERROR_TOKENS = (
    "can't connect", "cannot connect", "lost connection", "connection refused",
    "server has gone away", "error 2002", "error 2003", "error 2006", "error 2013",
    "broken pipe", "gone away",
)
JAVA_OPENS = [
    "--add-exports", "java.base/sun.nio.ch=ALL-UNNAMED",
    "--add-exports", "java.base/sun.util.calendar=ALL-UNNAMED",
    "--add-opens", "java.base/java.nio=ALL-UNNAMED",
    "--add-opens", "java.base/java.lang=ALL-UNNAMED",
    "--add-opens", "java.base/java.util=ALL-UNNAMED",
    "--add-opens", "java.base/java.util.concurrent=ALL-UNNAMED",
    "--add-opens", "java.base/java.lang.invoke=ALL-UNNAMED",
    "--add-opens", "java.base/java.lang.reflect=ALL-UNNAMED",
    "--add-opens", "java.base/java.io=ALL-UNNAMED",
    "--add-opens", "java.base/java.net=ALL-UNNAMED",
    "--add-opens", "java.base/java.text=ALL-UNNAMED",
    "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED",
]


class HarnessError(RuntimeError):
    pass


def log(message=""):
    print(message, flush=True)


def run(cmd, *, cwd=None, input_text=None, timeout=300, env=None):
    merged = os.environ.copy()
    if env:
        merged.update(env)
    return subprocess.run(
        cmd, cwd=str(cwd) if cwd else None, input=input_text, text=True,
        capture_output=True, timeout=timeout, env=merged,
    )


# ---------------------------------------------------------------------------
# StarRocks client (mysql CLI; the harness must not depend on Python drivers)
# ---------------------------------------------------------------------------

def is_conn_error(text):
    low = (text or "").lower()
    return any(token in low for token in CONN_ERROR_TOKENS)


class StarRocks:
    def __init__(self, host, port, user, database, mysql_bin="mysql",
                 spark_version=DEFAULT_SPARK_VERSION, ansi=DEFAULT_ANSI, policy="LEGACY"):
        self.spark_version = spark_version
        self.ansi = ansi
        self.policy = policy
        self.host = host
        self.port = str(port)
        self.user = user
        self.database = database
        self.mysql_bin = mysql_bin
        self.attempts = 5
        self.delays = [2, 5, 15, 30, 60]  # ~112s over five attempts

    def _cmd(self, database=None):
        cmd = [self.mysql_bin, "-h", self.host, "-P", self.port, "-u", self.user,
               "-N", "--raw", "--batch", "--default-character-set=utf8mb4"]
        db = database if database is not None else self.database
        if db:
            cmd += ["-D", db]
        return cmd

    def query(self, sql, *, database=None, dialect=True, timeout=120):
        prelude = preconnect_for(self.spark_version, self.ansi, self.policy) if dialect else ""
        text = prelude + sql.rstrip(";") + ";\n"
        last = None
        for attempt in range(self.attempts):
            p = run(self._cmd(database), input_text=text, timeout=timeout)
            if p.returncode == 0:
                rows = parse_mysql_rows(p.stdout)
                return rows, None
            err = last_line(p.stderr) or last_line(p.stdout) or "mysql failed"
            last = err
            if is_conn_error(p.stderr + p.stdout) and attempt + 1 < self.attempts:
                wait = self.delays[min(attempt, len(self.delays) - 1)]
                log(f"  [sr] connection error, retrying in {wait}s: {err[:120]}")
                time.sleep(wait)
                continue
            return None, err
        return None, last

    def script(self, sql, *, timeout=120):
        """Run a multi-statement script in a dialect session; keep the output printed before an error.

        mysql stops at the first failing statement, so a caller that prints marker rows between the
        statements learns which one failed. Returns (rows, error).
        """
        text = preconnect_for(self.spark_version, self.ansi, self.policy) + sql.rstrip().rstrip(";") + ";\n"
        last = None
        for attempt in range(self.attempts):
            p = run(self._cmd(), input_text=text, timeout=timeout)
            rows = parse_mysql_rows(p.stdout)
            if p.returncode == 0:
                return rows, None
            # An error can span several lines (a statement echoed back by the analyzer); keep it all.
            err = " ".join(line.strip() for line in (p.stderr or "").splitlines()
                           if line.strip())[:4000] or "mysql failed"
            last = err
            if is_conn_error(p.stderr) and attempt + 1 < self.attempts:
                wait = self.delays[min(attempt, len(self.delays) - 1)]
                log(f"  [sr] connection error, retrying in {wait}s: {err[:120]}")
                time.sleep(wait)
                continue
            return rows, err
        return [], last

    def execute(self, sql, *, database=None, dialect=False, timeout=300):
        _, err = self.query(sql, database=database, dialect=dialect, timeout=timeout)
        if err:
            raise HarnessError(f"StarRocks statement failed: {err}\nSQL: {sql[:400]}")
        return True

    def wait_ready(self):
        log(f"StarRocks: connecting to {self.host}:{self.port} ...")
        rows, err = self.query("SELECT 1", dialect=False)
        if err:
            raise HarnessError(
                f"StarRocks is not reachable at {self.host}:{self.port} after retries: {err}")
        log("StarRocks: ready")


def parse_mysql_rows(stdout):
    rows = []
    for raw in stdout.splitlines():
        if raw.endswith("\r"):
            raw = raw[:-1]
        if raw == "":
            rows.append([""])
            continue
        rows.append([None if value == "NULL" else value for value in raw.split("\t")])
    return rows


def last_line(text):
    lines = [line.strip() for line in (text or "").splitlines() if line.strip()]
    return lines[-1] if lines else ""


# ---------------------------------------------------------------------------
# Probe discovery
# ---------------------------------------------------------------------------

# Groups that run only when --only names them. matrix_edges (batch 17) was opt-in until batch 18 fixed or listed its
# differences; it runs by default now.
OPT_IN_GROUPS = ()

# Seconds one Spark policy run may take: a default run includes matrix_edges (1680 probes) since batch 18, which
# takes Spark 4.2 past the earlier 900 s.
SPARK_RUN_TIMEOUT = 2700


def discover_probes(only):
    files = sorted(PROBES_DIR.glob("*.sql"))
    if not only:
        files = [path for path in files if path.stem not in OPT_IN_GROUPS]
    if only:
        # Items are group names or shell globs (``v42_*``).
        wanted = [item.strip() for item in only.split(",") if item.strip()]
        unknown = [item for item in wanted
                   if not any(fnmatch.fnmatchcase(path.stem, item) for path in files)]
        if unknown:
            raise HarnessError("unknown probe group(s): " + ", ".join(sorted(unknown)))
        files = [path for path in files
                 if any(fnmatch.fnmatchcase(path.stem, item) for item in wanted)]
    groups = []
    seen_tags = {}
    for path in files:
        sr_only = False
        probes = []
        for raw in path.read_text(encoding="utf-8").splitlines():
            line = raw.rstrip("\r")
            if line.strip().startswith("#"):
                if "SR_ONLY" in line:
                    sr_only = True
                continue
            if not line.strip():
                continue
            if "|||" not in line:
                raise HarnessError(f"probe without ||| in {path}: {line}")
            tag, sql = line.split("|||", 1)
            tag, sql = tag.strip(), sql.strip()
            if not tag or not sql:
                raise HarnessError(f"empty tag or SQL in {path}: {line}")
            if tag in seen_tags:
                raise HarnessError(
                    f"duplicate probe tag {tag!r} in {path} and {seen_tags[tag]}")
            seen_tags[tag] = str(path)
            probes.append({"group": path.stem, "tag": tag, "sql": sql})
        groups.append({"group": path.stem, "path": path, "sr_only": sr_only,
                       "probes": probes})
    return groups


def all_probes(groups):
    for group in groups:
        for probe in group["probes"]:
            probe["group"] = group["group"]
            probe["sr_only"] = group["sr_only"]
            yield probe


# ---------------------------------------------------------------------------
# Dataset and tables
# ---------------------------------------------------------------------------

def ensure_dataset(work_dir):
    out = work_dir / "data"
    script = DIFF_DIR / "gen_data.py"
    p = run([sys.executable, "-I", str(script), "--out-dir", str(out)], timeout=120)
    if p.returncode != 0:
        raise HarnessError("gen_data.py failed:\n" + p.stderr)
    log(f"Dataset: {out}")


def count_rows(sr, table):
    rows, err = sr.query(f"SELECT count(*) FROM {DEFAULT_DB}.{table}", dialect=False)
    if err:
        return None
    try:
        return int(rows[0][0])
    except (IndexError, TypeError, ValueError):
        return None


def ensure_tables(sr):
    log(f"StarRocks: creating database {DEFAULT_DB} and tables ...")
    sr.execute(f"CREATE DATABASE IF NOT EXISTS {DEFAULT_DB}")
    sr.execute(f"DROP TABLE IF EXISTS {DEFAULT_DB}.diff_t")
    sr.execute(
        f"CREATE TABLE {DEFAULT_DB}.diff_t (\n"
        "  id INT NOT NULL,\n"
        "  s VARCHAR(65533) NULL,\n"
        "  s2 VARCHAR(65533) NULL,\n"
        "  d DECIMAL(18,4) NULL,\n"
        "  f DOUBLE NULL,\n"
        "  dt DATETIME NULL,\n"
        "  g INT NULL\n"
        ") ENGINE=OLAP\n"
        "DUPLICATE KEY(id)\n"
        "DISTRIBUTED BY HASH(id) BUCKETS 1\n"
        'PROPERTIES ("replication_num" = "1")')
    sr.execute(f"DROP TABLE IF EXISTS {DEFAULT_DB}.diff_d38")
    sr.execute(
        f"CREATE TABLE {DEFAULT_DB}.diff_d38 (\n"
        "  id INT NOT NULL,\n"
        "  grp INT NULL,\n"
        "  v DECIMAL(38,0) NULL\n"
        ") ENGINE=OLAP\n"
        "DUPLICATE KEY(id)\n"
        "DISTRIBUTED BY HASH(id) BUCKETS 1\n"
        'PROPERTIES ("replication_num" = "1")')


EDGE_TABLE = "diff_edges"


def edge_columns():
    """(column, dialect CAST type, StarRocks storage type) from gen_data.py (the single definition)."""
    import importlib.util
    spec = importlib.util.spec_from_file_location("sparkdiff_gen_data", DIFF_DIR / "gen_data.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.EDGE_COLUMNS


def create_edge_table(sr):
    columns = edge_columns()
    sr.execute(f"DROP TABLE IF EXISTS {DEFAULT_DB}.{EDGE_TABLE}")
    body = ",\n".join(f"  {name} {storage} NULL" for name, _, storage in columns)
    sr.execute(
        f"CREATE TABLE {DEFAULT_DB}.{EDGE_TABLE} (\n"
        "  id INT NOT NULL,\n" + body + "\n"
        ") ENGINE=OLAP\n"
        "DUPLICATE KEY(id)\n"
        "DISTRIBUTED BY HASH(id) BUCKETS 1\n"
        'PROPERTIES ("replication_num" = "1")')


def sql_text_literal(text):
    return "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'"


def load_edge_table(sr, work_dir):
    """Fill diff_edges with CAST('<text>' AS <type>) under the Spark dialect.

    Neither stream load nor a native CAST turns 'NaN' or 'Infinity' into a DOUBLE (both give NULL), so the
    rows are inserted through the dialect's CAST, the same expression the Spark side uses for its view.
    The load is checked below by reading the values back as text with the native dialect.
    """
    columns = edge_columns()
    rows = [json.loads(line) for line in
            (work_dir / "data" / f"{EDGE_TABLE}.json").read_text(encoding="utf-8").splitlines()
            if line.strip()]
    values = []
    for row in rows:
        cells = [str(int(row["id"]))]
        for name, cast_type, _ in columns:
            text = row.get(name)
            cells.append("NULL" if text is None
                         else f"CAST({sql_text_literal(text)} AS {cast_type})")
        values.append("(" + ", ".join(cells) + ")")
    create_edge_table(sr)
    names = ", ".join(["id"] + [name for name, _, _ in columns])
    sr.execute(f"INSERT INTO {DEFAULT_DB}.{EDGE_TABLE} ({names}) VALUES " + ",\n".join(values),
               dialect=True)
    check, err = sr.query(
        f"SELECT id, CAST(c_double AS VARCHAR), CAST(c_float AS VARCHAR) "
        f"FROM {DEFAULT_DB}.{EDGE_TABLE} WHERE id IN (2, 3, 4) ORDER BY id", dialect=False)
    if err or [row[1] for row in check or []] != ["-0", "nan", "inf"]:
        raise HarnessError(f"{DEFAULT_DB}.{EDGE_TABLE} did not keep -0.0/NaN/Infinity: "
                           f"{err or check}")
    actual = count_rows(sr, EDGE_TABLE)
    if actual != len(rows):
        raise HarnessError(f"{DEFAULT_DB}.{EDGE_TABLE} has {actual} rows after load, "
                           f"expected {len(rows)}")
    log(f"StarRocks: {EDGE_TABLE} loaded ({actual} rows)")


def edge_row_count(work_dir):
    path = work_dir / "data" / f"{EDGE_TABLE}.json"
    return sum(1 for line in path.read_text(encoding="utf-8").splitlines() if line.strip())


def fe_http_port(sr, fallback):
    rows, err = sr.query("SHOW FRONTENDS", database=None, dialect=False)
    if err or not rows:
        return fallback
    for row in rows:
        if len(row) > 4 and row[4] and str(row[4]).isdigit():
            port = int(row[4])
            if port not in (9030, 9020, 9010):
                return port
    return fallback


def stream_load(sr, table, tsv_path, http_port, user):
    label = f"sparkdiff_{table}_{int(time.time() * 1000)}"
    headers = [
        "-H", "format:csv",
        "-H", r"column_separator:\t",
        "-H", r"row_delimiter:\n",
        "-H", "skip_header:1",
        "-H", "strict_mode:false",
        "-H", "max_filter_ratio:0",
        "-H", "Expect:",
        "-H", f"label:{label}",
    ]
    endpoints = [
        f"http://{sr.host}:{http_port}/api/{DEFAULT_DB}/{table}/_stream_load",
        f"http://{sr.host}:8040/api/{DEFAULT_DB}/{table}/_stream_load",
    ]
    last = "no endpoint tried"
    for attempt in range(sr.attempts):
        for url in endpoints:
            # The stream-load handler is registered for PUT only; using POST
            # yields a 501 "Not implemented" from the FE and a 404 from the BE.
            cmd = ["curl", "-sS", "--max-time", "120", "--location-trusted",
                   "-u", f"{user}:", *headers, "-T", str(tsv_path), url]
            p = run(cmd, timeout=180)
            body = (p.stdout or "").strip()
            if p.returncode == 0 and body:
                try:
                    response = json.loads(body)
                except json.JSONDecodeError:
                    response = None
                if response and response.get("Status") == "Success":
                    return response
                if response and "Already Exists" in str(response.get("Status", "")):
                    return response
                last = body[:400]
            else:
                last = (p.stderr or body or "curl failed").strip()[:400]
        if attempt + 1 < sr.attempts:
            wait = sr.delays[min(attempt, len(sr.delays) - 1)]
            log(f"  [sr] stream load retry in {wait}s: {last[:160]}")
            time.sleep(wait)
    raise HarnessError(f"stream load into {table} failed: {last}")


def ensure_data_loaded(sr, work_dir, http_port, user):
    expected = {"diff_t": 1028, "diff_d38": 11}
    for table, count in expected.items():
        actual = count_rows(sr, table)
        if actual != count:
            raise HarnessError(
                f"{DEFAULT_DB}.{table} has {actual} rows, expected {count} "
                "(run without --skip-load to load the dataset)")
    # diff_edges is small and only read by the boundary-value matrix: load it on its own when it is
    # missing, so adding it does not force a reload of diff_t/diff_d38 that other runs may be reading.
    if count_rows(sr, EDGE_TABLE) != edge_row_count(work_dir):
        log(f"StarRocks: {EDGE_TABLE} missing or stale, loading only that table ...")
        load_edge_table(sr, work_dir)
    log("StarRocks: data already loaded")


def load_data(sr, work_dir, http_port, user):
    ensure_tables(sr)
    for table, count in (("diff_t", 1028), ("diff_d38", 11)):
        tsv = work_dir / "data" / f"{table}.tsv"
        log(f"StarRocks: stream load {table} ...")
        response = stream_load(sr, table, tsv, http_port, user)
        log(f"  loaded {response.get('NumberLoadedRows')} rows in "
            f"{response.get('LoadTimeMs')} ms")
        actual = count_rows(sr, table)
        if actual != count:
            raise HarnessError(
                f"{DEFAULT_DB}.{table} has {actual} rows after load, expected {count}")
    load_edge_table(sr, work_dir)


# ---------------------------------------------------------------------------
# Spark build and execution
# ---------------------------------------------------------------------------

def maven_candidates():
    found = []
    env_mvn = os.environ.get("SPARKDIFF_MVN")
    if env_mvn:
        found.append(env_mvn)
    which = shutil.which("mvn")
    if which:
        found.append(which)
    for pattern in ("/usr/local/devstack/maven/apache-maven-3.8.6/bin/mvn",
                    "/usr/local/devstack/maven/apache-maven-3.6.3/bin/mvn",
                    "/usr/local/devstack/maven/apache-maven-3.9.4/bin/mvn",
                    "/usr/local/devstack/maven/apache-maven-3.9.16/bin/mvn"):
        if os.path.exists(pattern):
            found.append(pattern)
    found.extend(sorted(str(p) for p in Path("/usr/local/devstack/maven").glob(
        "apache-maven-*/bin/mvn")))
    seen, unique = set(), []
    for path in found:
        if path not in seen and os.path.exists(path):
            seen.add(path)
            unique.append(path)
    if not unique:
        raise HarnessError(
            "maven not found; set SPARKDIFF_MVN to an mvn executable")
    return unique


def maven_repository():
    for candidate in (os.environ.get("SPARKDIFF_MAVEN_REPO"),
                      "/usr/local/devstack/maven/repository",
                      str(Path.home() / ".m2" / "repository")):
        if candidate and Path(candidate).is_dir():
            return candidate
    raise HarnessError("offline maven repository not found; "
                       "set SPARKDIFF_MAVEN_REPO")


def build_classpath(work_dir, profile=None):
    profile = profile or SPARK_PROFILES[DEFAULT_SPARK_VERSION]
    jar = profile["jar"]
    if profile["home"]:
        # A Spark distribution: its jars/ directory is the whole classpath
        # (java and javac expand the trailing wildcard themselves).
        jars = Path(profile["home"]) / "jars"
        if not (jars / jar).is_file():
            raise HarnessError(f"{jars / jar} not found; check --spark-home")
        return f"{jars}/*"
    cp_file = work_dir / "spark_cp.txt"
    if cp_file.is_file() and jar in cp_file.read_text():
        return cp_file.read_text().strip()
    repo = maven_repository()
    pom = DIFF_DIR / "pom.xml"
    log("Spark: resolving the classpath offline with maven ...")
    errors = []
    for mvn in maven_candidates():
        for variant in (["-llr"], ["-Dmaven.legacyLocalRepo=true"], []):
            if cp_file.exists():
                cp_file.unlink()
            cmd = [mvn, "-o", "-q", *variant,
                   f"-Dmaven.repo.local={repo}",
                   "dependency:build-classpath",
                   f"-Dmdep.outputFile={cp_file}"]
            try:
                p = run(cmd, cwd=DIFF_DIR, timeout=300)
            except subprocess.TimeoutExpired:
                errors.append(f"{mvn} {' '.join(variant)}: timeout")
                continue
            if (p.returncode == 0 and cp_file.is_file()
                    and jar in cp_file.read_text()):
                log(f"Spark: classpath resolved with {mvn} {' '.join(variant)}")
                return cp_file.read_text().strip()
            errors.append(f"{mvn} {' '.join(variant)}: {last_line(p.stderr)}")
    raise HarnessError("could not resolve the Spark classpath offline:\n" +
                       "\n".join(errors[-8:]))


def java_tool(profile, name):
    """java/javac from the profile's JDK, or from PATH when it names none."""
    if profile.get("java_home"):
        path = Path(profile["java_home"]) / "bin" / name
        if not path.is_file():
            raise HarnessError(f"{path} not found; check --java-home")
        return str(path)
    return name


def build_spark_runner(work_dir, classpath, profile=None, version=DEFAULT_SPARK_VERSION):
    profile = profile or SPARK_PROFILES[DEFAULT_SPARK_VERSION]
    # One class directory per Spark version: the classes are compiled against
    # (and, for 4.2, by a newer JDK than) the jars they run with.
    classes = work_dir / ("classes" if version == DEFAULT_SPARK_VERSION
                          else f"classes_{version}")
    classes.mkdir(parents=True, exist_ok=True)
    source = DIFF_DIR / "src" / "SparkDiff.java"
    target = classes / "SparkDiff.class"
    if target.is_file() and target.stat().st_mtime >= source.stat().st_mtime:
        return classes
    log("Spark: compiling SparkDiff.java ...")
    p = run([java_tool(profile, "javac"), "-encoding", "UTF-8", "-proc:none",
             "-cp", classpath, "-d", str(classes), str(source)], timeout=180)
    if p.returncode != 0:
        raise HarnessError("javac failed:\n" + p.stderr)
    return classes


def spark_command(classes, classpath, work_dir, probes_path, out_file, policy,
                  profile=None):
    profile = profile or SPARK_PROFILES[DEFAULT_SPARK_VERSION]
    return [
        java_tool(profile, "java"),
        "-Duser.timezone=Asia/Shanghai",
        "-Dfile.encoding=UTF-8",
        *JAVA_OPENS,
        "-cp", f"{classes}:{classpath}",
        "SparkDiff", str(work_dir), str(probes_path), str(out_file),
    ]


def selected_probe_dir(work_dir, groups, version=DEFAULT_SPARK_VERSION):
    selected = work_dir / ("selected_probes" if version == DEFAULT_SPARK_VERSION
                           else f"selected_probes_{version}")
    if selected.exists():
        shutil.rmtree(selected)
    selected.mkdir(parents=True)
    for group in groups:
        if not group["sr_only"]:
            shutil.copy2(group["path"], selected / group["path"].name)
    return selected


def spark_log_name(version, policy, ansi=DEFAULT_ANSI):
    stem = "spark" if version == DEFAULT_SPARK_VERSION else f"spark_{version}"
    name = f"{stem}_{policy}.log"
    return name if ansi == DEFAULT_ANSI else name[:-len(".log")] + "_ansi.log"


def check_spark_conf(log_file, version, policy, ansi=DEFAULT_ANSI):
    """SparkDiff prints the effective session conf; verify what actually ran.

    Guards against a wrong classpath (a 3.5 run on 4.2 jars or vice versa) and
    against the 4.2 default ``spark.sql.ansi.enabled=true`` leaking in.
    """
    conf = None
    for line in log_file.read_text(errors="replace").splitlines():
        if line.startswith("SPARKDIFF-CONF "):
            conf = json.loads(line[len("SPARKDIFF-CONF "):])
            break
    if conf is None:
        raise HarnessError(f"{log_file} has no SPARKDIFF-CONF line")
    prefix = SPARK_PROFILES[version]["prefix"]
    problems = []
    if not str(conf.get("spark_version", "")).startswith(prefix):
        problems.append(f"spark_version {conf.get('spark_version')!r} does not start with {prefix!r}")
    if conf.get("ansi") != ansi:
        problems.append(f"spark.sql.ansi.enabled is {conf.get('ansi')!r}, expected {ansi!r}")
    if conf.get("policy") != policy:
        problems.append(f"timeParserPolicy is {conf.get('policy')!r}, expected {policy!r}")
    if conf.get("timezone") != "Asia/Shanghai":
        problems.append(f"session time zone is {conf.get('timezone')!r}")
    if problems:
        raise HarnessError(f"Spark [{version}/{policy}] effective conf mismatch: "
                           + "; ".join(problems))
    return conf


def run_spark(work_dir, results_dir, groups, policies, sequential,
              version=DEFAULT_SPARK_VERSION, spark_home=None, java_home=None,
              ansi=DEFAULT_ANSI):
    profile = spark_profile(version, spark_home, java_home)
    classpath = build_classpath(work_dir, profile)
    classes = build_spark_runner(work_dir, classpath, profile, version)
    probes_path = selected_probe_dir(work_dir, groups, version)
    log(f"Spark {version}: {profile['home'] or 'maven classpath'}, "
        f"java {profile['java_home'] or 'from PATH'}")
    warehouse = "warehouse" if version == DEFAULT_SPARK_VERSION else f"warehouse_{version}"
    processes = {}
    outputs = {}
    for policy in policies:
        out_file = results_dir / spark_result_name(version, policy, ansi)
        log_file = results_dir / spark_log_name(version, policy, ansi)
        env = {
            "DIFF_POLICY": policy,
            "DIFF_ANSI": ansi,
            "DIFF_WAREHOUSE": str(work_dir / f"{warehouse}_{policy}"),
        }
        if profile["java_home"]:
            env["JAVA_HOME"] = profile["java_home"]
        cmd = spark_command(classes, classpath, work_dir, probes_path,
                            out_file, policy, profile)
        if sequential:
            log(f"Spark [{policy}]: running probes ...")
            with open(log_file, "w", encoding="utf-8") as log_handle:
                p = subprocess.Popen(cmd, stdout=log_handle, stderr=log_handle,
                                     env={**os.environ, **env})
                processes[policy] = p
                p.wait(timeout=SPARK_RUN_TIMEOUT)
                outputs[policy] = (p, log_file)
        else:
            log_handle = open(log_file, "w", encoding="utf-8")
            outputs[policy] = (None, log_file, log_handle)
            processes[policy] = subprocess.Popen(
                cmd, stdout=log_handle, stderr=log_handle,
                env={**os.environ, **env})
    if not sequential:
        log(f"Spark: running {len(policies)} policies in parallel ...")
        for policy, p in processes.items():
            p.wait(timeout=SPARK_RUN_TIMEOUT)
        for policy, (_, log_file, log_handle) in outputs.items():
            log_handle.close()
    for policy, p in processes.items():
        if p.returncode != 0:
            log_file = results_dir / spark_log_name(version, policy)
            tail = "\n".join(log_file.read_text(errors="replace").splitlines()[-20:])
            raise HarnessError(f"Spark [{policy}] failed (exit {p.returncode}):\n{tail}")
    for policy in policies:
        conf = check_spark_conf(results_dir / spark_log_name(version, policy, ansi),
                                version, policy, ansi)
        log(f"Spark [{policy}]: {conf['spark_version']} java {conf['java']} "
            f"ansi={conf['ansi']} timeParserPolicy={conf['policy']} tz={conf['timezone']}")
    return {policy: results_dir / spark_result_name(version, policy, ansi)
            for policy in policies}


# ---------------------------------------------------------------------------
# StarRocks probe execution and schema checks
# ---------------------------------------------------------------------------

def execute_sr_probes(sr, groups, out_file, reuse=None):
    """Run every probe in the session policy of `sr`. With `reuse` (the results of another policy), a probe that
    cannot depend on the policy (POLICY_DEPENDENT) takes its recorded result instead of running again."""
    probes = list(all_probes(groups))
    rerun = [probe for probe in probes
             if reuse is None or POLICY_DEPENDENT.search(probe["sql"]) or POLICY_DEPENDENT.search(probe["group"])
             or probe["tag"] not in reuse]
    log(f"StarRocks [{sr.policy}]: running {len(rerun)} of {len(probes)} probes ...")
    rerun_tags = {probe["tag"] for probe in rerun}
    results = {}
    with open(out_file, "w", encoding="utf-8") as handle:
        for index, probe in enumerate(probes, 1):
            if probe["tag"] not in rerun_tags:
                record = reuse[probe["tag"]]
                results[probe["tag"]] = record
                handle.write(json.dumps(record, ensure_ascii=False) + "\n")
                continue
            rows, err = sr.query(probe["sql"])
            record = {"group": probe["group"], "tag": probe["tag"],
                      "sr_only": probe["sr_only"]}
            if err:
                record["error"] = err
            else:
                record["rows"] = rows
            results[probe["tag"]] = record
            handle.write(json.dumps(record, ensure_ascii=False) + "\n")
            if index % 100 == 0:
                log(f"  ... {index}/{len(probes)}")
    return results


def execute_schema_checks(sr, groups):
    checks = {}
    for probe in all_probes(groups):
        if not probe["tag"].startswith("schema_") or probe["sr_only"]:
            continue
        view = f"{DEFAULT_DB}.{probe['tag']}__v"
        sql = (f"{ALLOW_GENERATED_ALIASES};\n"
               f"DROP VIEW IF EXISTS {view};\n"
               f"CREATE VIEW {view} AS {probe['sql'].rstrip(';')};\n"
               f"DESC {view}")
        rows, err = sr.query(sql)
        if err:
            checks[probe["tag"]] = {"error": err}
        else:
            fields = []
            for row in rows or []:
                if len(row) >= 2:
                    fields.append({"name": row[0], "type": row[1]})
            checks[probe["tag"]] = {"fields": fields}
    return checks


# ---------------------------------------------------------------------------
# View read-back (--view-check) and StarRocks result types (--strict)
# ---------------------------------------------------------------------------

VIEW_PREFIX = "b17vc_"        # --view-check: <prefix><tag> and <prefix><tag>__rb
# Batch 23: a view created in the Spark dialect rejects a column name Spark generated, as Spark does
# (CREATE_PERMANENT_VIEW_WITHOUT_ALIAS); the probes are mostly unaliased, so the harness views turn on the legacy
# switch, Spark's spark.sql.legacy.allowAutoGeneratedAliasForView
ALLOW_GENERATED_ALIASES = "SET spark_allow_auto_generated_alias_for_view = true"
TYPE_VIEW_PREFIX = "b17st_"   # --strict: one view per probe for DESC
HARNESS_VIEW_PREFIXES = (VIEW_PREFIX, TYPE_VIEW_PREFIX)
MARK = "B17MARK:"
_QUERY_HEAD = re.compile(r"^\s*(?:\(|(?:SELECT|WITH|VALUES|FROM|TABLE)\b)", re.I)
_STRING_LITERAL = re.compile(r"'(?:[^'\\]|\\.)*'|\"(?:[^\"\\]|\\.)*\"|`[^`]*`")
# Functions whose value changes between two executions; a read-back difference in a probe that uses
# them is expected.
_NONDETERMINISTIC = re.compile(
    r"\b(?:rand|randn|random|uuid|shuffle|now|current_timestamp|current_date|localtimestamp|"
    r"unix_timestamp\s*\(\s*\)|curdate|sysdate|monotonically_increasing_id|spark_partition_id|"
    r"input_file_name|current_user|session_user|user|current_database|current_schema|"
    r"current_catalog)\b", re.I)


def harness_view_name(prefix, tag):
    import zlib
    clean = re.sub(r"[^0-9A-Za-z_]", "_", tag)[:80]
    return f"{prefix}{clean}_{zlib.crc32(tag.encode('utf-8')) & 0xffffff:06x}"


def view_skip_reason(sql):
    """Why a probe cannot be stored as a view, or None.

    A probe is a single query; anything else (SET, DDL, DML, SHOW, EXPLAIN, several statements) is
    skipped.  Row order is not a reason: the read-back is compared as a multiset.
    """
    body = sql.strip().rstrip(";").strip()
    if not _QUERY_HEAD.match(body):
        return "not a query"
    if ";" in _STRING_LITERAL.sub("''", body):
        return "several statements"
    return None


def drop_harness_views(sr, prefixes=HARNESS_VIEW_PREFIXES):
    """Drop every view this harness creates (also the leftovers of an interrupted run)."""
    rows, err = sr.query(f"SHOW FULL TABLES FROM {DEFAULT_DB}", dialect=False)
    if err:
        log(f"  [sr] could not list views for cleanup: {err}")
        return 0
    names = [row[0] for row in rows or []
             if len(row) > 1 and row[1] == "VIEW" and row[0].startswith(prefixes)]
    # A read-back view selects from its base view, so drop it first.
    names.sort(key=lambda name: (not name.endswith("__rb"), name))
    for start in range(0, len(names), 50):
        chunk = names[start:start + 50]
        sr.query(";\n".join(f"DROP VIEW IF EXISTS {DEFAULT_DB}.`{name}`" for name in chunk),
                 dialect=False)
    if names:
        log(f"StarRocks: dropped {len(names)} harness view(s)")
    return len(names)


def split_marked(rows):
    """Split a marked script's output into {stage: rows}; also return the last stage reached."""
    sections, current = {}, None
    for row in rows or []:
        if len(row) == 1 and row[0] and row[0].startswith(MARK):
            current = row[0][len(MARK):]
            sections[current] = []
            continue
        if current is not None:
            sections[current].append(row)
    return sections, current


def desc_fields(rows):
    return [{"name": row[0], "type": row[1]} for row in rows or [] if len(row) >= 2]


def view_check_script(sql, view):
    base = f"{DEFAULT_DB}.{view}"
    readback = f"{DEFAULT_DB}.{view}__rb"
    statements = [
        ALLOW_GENERATED_ALIASES,
        f"DROP VIEW IF EXISTS {readback}", f"DROP VIEW IF EXISTS {base}",
        f"SELECT '{MARK}create'", f"CREATE VIEW {base} AS {sql.strip().rstrip(';')}",
        f"SELECT '{MARK}desc'", f"DESC {base}",
        f"SELECT '{MARK}read'", f"SELECT * FROM {base}",
        # The read-back view re-parses the stored definition, so its DESC shows the types a reader of
        # the view gets (the base view's DESC shows the schema stored when it was created).
        f"SELECT '{MARK}create_rb'", f"CREATE VIEW {readback} AS SELECT * FROM {base}",
        f"SELECT '{MARK}desc_rb'", f"DESC {readback}",
        f"SELECT '{MARK}drop'", f"DROP VIEW {readback}", f"DROP VIEW {base}",
        f"SELECT '{MARK}end'",
    ]
    return ";\n".join(statements)


def rows_key(rows):
    """Rows as a comparable value: one row keeps its order, several are a multiset."""
    rows = rows or []
    if len(rows) <= 1:
        return rows
    return sorted(rows, key=lambda row: json.dumps(row, ensure_ascii=False))


def values_equal_loosely(left_rows, right_rows, fields, rel_tol=1e-9):
    """Whether two SR text results are equal once parsed by type (a text-only difference).

    rel_tol is the relative tolerance of a DOUBLE/FLOAT cell: batch 18 (V10) passes the tolerance of the regular
    comparison of the probe's group, so a two-phase DOUBLE sum whose order differs between two executions (the last
    digits of agg_two_phase_dbl) is equal, as it is in the regular comparison.
    """
    if len(left_rows) != len(right_rows):
        return False
    types = [sr_type_to_spark(field["type"]) for field in fields]
    for left, right in zip(rows_key(left_rows), rows_key(right_rows)):
        if len(left) != len(right):
            return False
        for index, (a, b) in enumerate(zip(left, right)):
            typ = types[index] if index < len(types) else "string"
            if not same_normalized(normalize_value(a, typ), normalize_value(b, typ), typ, False, rel_tol):
                return False
    return True


def view_check_rel_tol(group):
    """The relative DOUBLE tolerance of a group, the one of the regular comparison (compare_rows)."""
    return 1e-7 if group in ("aggregates", "window") else 1e-9


def classify_view_check(probe, direct, sections, stage, err):
    """Compare one probe's direct StarRocks result with its view read-back.

    Problem kinds: create (CREATE VIEW failed), read (SELECT from the view or the read-back view
    failed), value (rows differ), type (the read-back types differ from the stored schema).
    """
    item = {"group": probe["group"], "probe": probe["tag"], "sql": probe["sql"]}
    if _NONDETERMINISTIC.search(probe["sql"]):
        item["nondeterministic"] = True
    direct_error = (direct or {}).get("error") if direct else "missing direct result"
    direct_rows = (direct or {}).get("rows")
    problems = []
    if err is not None and stage is None:
        item.update(status="harness", error=err)
        return item
    if err is not None and stage == "create":
        if direct_error:
            item.update(status="both_error", direct_error=direct_error, view_error=err)
        else:
            item.update(status="create", error=err, direct_rows=direct_rows)
        return item
    fields = desc_fields(sections.get("desc"))
    item["desc"] = fields
    if "read" in sections and not (err is not None and stage == "read"):
        view_rows = sections["read"]
        if direct_error:
            problems.append({"kind": "value", "direct_error": direct_error,
                             "view_rows": view_rows[:20]})
        elif rows_key(direct_rows) != rows_key(view_rows):
            if values_equal_loosely(direct_rows or [], view_rows, fields,
                                    view_check_rel_tol(probe["group"])):
                # batch 18 (V10): the numeric columns are equal by type (a DOUBLE sum in another order, a
                # different text of the same value); recorded, not a problem
                item["text_only"] = True
            else:
                problems.append({"kind": "value",
                                 "text_only": False,
                                 "direct_rows": (direct_rows or [])[:20],
                                 "view_rows": view_rows[:20],
                                 "direct_rowcount": len(direct_rows or []),
                                 "view_rowcount": len(view_rows)})
    elif err is not None and stage in ("desc", "read"):
        if direct_error and stage == "read":
            item.update(status="both_error", direct_error=direct_error, view_error=err)
            return item
        problems.append({"kind": "read", "stage": stage, "error": err,
                         "direct_rows": (direct_rows or [])[:20]})
    if err is not None and stage in ("create_rb", "desc_rb"):
        problems.append({"kind": "read", "stage": stage, "error": err})
    if "desc_rb" in sections and not (err is not None and stage == "desc_rb"):
        readback = desc_fields(sections["desc_rb"])
        diffs = []
        for index in range(max(len(fields), len(readback))):
            stored = fields[index] if index < len(fields) else None
            read = readback[index] if index < len(readback) else None
            if (stored or {}).get("type", "").lower() != (read or {}).get("type", "").lower():
                diffs.append({"column": (stored or read)["name"],
                              "stored": (stored or {}).get("type"),
                              "readback": (read or {}).get("type")})
        if diffs:
            problems.append({"kind": "type", "columns": diffs})
    if err is not None and stage in ("drop", "end"):
        problems.append({"kind": "read", "stage": stage, "error": err})
    if problems:
        item["status"] = problems[0]["kind"]
        item["problems"] = problems
    else:
        item["status"] = "pass"
    return item


VIEW_CHECK_KINDS = ("create", "read", "value", "type")


def run_view_check(sr, groups, results_dir, version, ansi):
    probes = list(all_probes(groups))
    direct = execute_sr_probes(
        sr, groups, results_dir / versioned("viewcheck_direct", version, ".jsonl", ansi))
    log(f"StarRocks: view read-back of {len(probes)} probes ...")
    items = []
    raw_path = results_dir / versioned("viewcheck_raw", version, ".jsonl", ansi)
    with open(raw_path, "w", encoding="utf-8") as raw:
        for index, probe in enumerate(probes, 1):
            reason = view_skip_reason(probe["sql"])
            if reason:
                items.append({"group": probe["group"], "probe": probe["tag"],
                              "status": "skipped", "reason": reason})
                continue
            view = harness_view_name(VIEW_PREFIX, probe["tag"])
            rows, err = sr.script(view_check_script(probe["sql"], view))
            sections, stage = split_marked(rows)
            if err is not None:
                # The script stopped before its DROP statements.
                sr.query(f"DROP VIEW IF EXISTS {DEFAULT_DB}.{view}__rb;\n"
                         f"DROP VIEW IF EXISTS {DEFAULT_DB}.{view}", dialect=False)
            raw.write(json.dumps({"probe": probe["tag"], "stage": stage, "error": err,
                                  "sections": sections}, ensure_ascii=False) + "\n")
            items.append(classify_view_check(probe, direct.get(probe["tag"]), sections, stage,
                                             err))
            if index % 100 == 0:
                log(f"  ... {index}/{len(probes)}")
    counts = {}
    for item in items:
        counts[item["status"]] = counts.get(item["status"], 0) + 1
    report = {"generated_at": datetime.now(timezone.utc).isoformat(),
              "mode": "view-check", "spark_version": version, "ansi": ansi,
              "probe_count": len(probes), "counts": counts, "items": items}
    json_path = results_dir / versioned("viewcheck", version, ".json", ansi)
    json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n",
                         encoding="utf-8")
    md_path = results_dir / versioned("viewcheck", version, ".md", ansi)
    lines = ["# View read-back check", "",
             f"Generated: {report['generated_at']}",
             f"StarRocks session: spark_version={version}, ansi={ansi}",
             f"Probes: {len(probes)}", "",
             "| status | count |", "|---|---|"]
    for status in ("pass", "both_error", "skipped", *VIEW_CHECK_KINDS, "harness"):
        lines.append(f"| {status} | {counts.get(status, 0)} |")
    for kind in (*VIEW_CHECK_KINDS, "harness", "skipped"):
        selected = [item for item in items if item["status"] == kind]
        lines += ["", f"## {kind} ({len(selected)})", ""]
        if not selected:
            lines.append("None.")
            continue
        lines += ["| probe | group | detail |", "|---|---|---|"]
        for item in selected:
            detail = item.get("problems") or item.get("error") or item.get("reason")
            text = json.dumps(detail, ensure_ascii=False).replace("|", "\\|")
            flag = " (nondeterministic)" if item.get("nondeterministic") else ""
            lines.append(f"| {item['probe']}{flag} | {item['group']} | `{text[:600]}` |")
    md_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    log("")
    log("View read-back summary: " + ", ".join(f"{k} {v}" for k, v in sorted(counts.items())))
    for item in items:
        if item["status"] in (*VIEW_CHECK_KINDS, "harness"):
            detail = item.get("problems") or item.get("error")
            log(f"[VIEW {item['status'].upper()}] {item['probe']}  "
                + json.dumps(detail, ensure_ascii=False)[:400])
    log(f"Results: {json_path}")
    log(f"Summary: {md_path}")
    return report


def execute_type_probes(sr, groups, sr_results):
    """--strict: the StarRocks column types of every probe that returned rows (CREATE VIEW + DESC).

    The DESC of a freshly created view is the schema the analyzer derived for the query, i.e. the
    types of a direct execution; the mysql protocol metadata cannot tell TINYINT from SMALLINT and
    carries no DECIMAL precision, so it is not used.
    """
    types = {}
    probes = [probe for probe in all_probes(groups)
              if not probe["sr_only"] and "rows" in (sr_results.get(probe["tag"]) or {})]
    log(f"StarRocks: result types of {len(probes)} probes (--strict) ...")
    for index, probe in enumerate(probes, 1):
        reason = view_skip_reason(probe["sql"])
        if reason:
            types[probe["tag"]] = {"error": f"skipped: {reason}"}
            continue
        view = f"{DEFAULT_DB}.{harness_view_name(TYPE_VIEW_PREFIX, probe['tag'])}"
        script = ";\n".join([
            ALLOW_GENERATED_ALIASES,
            f"DROP VIEW IF EXISTS {view}",
            f"CREATE VIEW {view} AS {probe['sql'].strip().rstrip(';')}",
            f"SELECT '{MARK}desc'", f"DESC {view}",
            f"SELECT '{MARK}drop'", f"DROP VIEW {view}"])
        rows, err = sr.script(script)
        sections, stage = split_marked(rows)
        if err is not None:
            sr.query(f"DROP VIEW IF EXISTS {view}", dialect=False)
        if "desc" in sections and stage != "desc":
            types[probe["tag"]] = {"fields": desc_fields(sections["desc"])}
        else:
            types[probe["tag"]] = {"error": err or "no DESC output"}
        if index % 200 == 0:
            log(f"  ... {index}/{len(probes)}")
    return types


# ---------------------------------------------------------------------------
# Result loading and normalization
# ---------------------------------------------------------------------------

def load_spark_results(path):
    results = {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        if not raw.startswith("PROBE "):
            continue
        record = json.loads(raw[len("PROBE "):])
        results[record["tag"]] = record
    return results


def _top_level_separators(text, separator):
    """Indexes of the separators outside quotes and brackets.

    The field names Spark prints are SQL expressions, so they can contain a comparison (``>``), a parenthesis
    and a quoted TIMESTAMP literal. A ``<`` only opens a type bracket when it follows a name.
    """
    positions, depth, angle, quoted = [], 0, 0, False
    for index, ch in enumerate(text):
        if ch == "'":
            quoted = not quoted
            continue
        if quoted:
            continue
        if ch in "([":
            depth += 1
        elif ch in ")]":
            depth = max(depth - 1, 0)
        elif ch == "<" and index and (text[index - 1].isalnum() or text[index - 1] in "._"):
            angle += 1
        elif ch == ">" and angle:
            angle -= 1
        elif ch == separator and depth == 0 and angle == 0:
            positions.append(index)
    return positions


def split_top(text, separator=","):
    parts, start = [], 0
    for index in _top_level_separators(text, separator):
        parts.append(text[start:index])
        start = index + 1
    parts.append(text[start:])
    return [part.strip() for part in parts]


def split_name_and_type(item):
    """Split a struct field at its last top-level colon.

    Spark prints the projection expression as the field name, so the name can contain colons (a TIMESTAMP
    literal keeps its time); a nested type keeps its own colons inside angle brackets. Only a colon outside
    quotes and brackets separates the name from the type.
    """
    positions = _top_level_separators(item, ":")
    if not positions:
        return item.strip(), ""
    last = positions[-1]
    return item[:last].strip(), item[last + 1:].strip()


def parse_struct_schema(catalog):
    if not catalog or not catalog.startswith("struct<"):
        return []
    body = catalog[len("struct<"):]
    if body.endswith(">"):
        body = body[:-1]
    fields = []
    for item in split_top(body):
        if not item:
            continue
        name, type_name = split_name_and_type(item)
        fields.append((name, type_name.lower().replace(" ", "")))
    return fields


def sr_type_to_spark(type_name):
    text = (type_name or "").strip()
    low = text.lower().replace(" ", "")
    match = re.match(r"^(?:decimalv3|decimal)\((\d+),(\d+)\)$", low)
    if match:
        return f"decimal({match.group(1)},{match.group(2)})"
    simple = {
        "int": "int", "integer": "int", "bigint": "bigint",
        "largeint": "decimal(38,0)", "smallint": "int", "tinyint": "int",
        "double": "double", "float": "float", "boolean": "boolean",
        "date": "date", "datetime": "timestamp",
        "string": "string", "varchar": "string", "char": "string",
        "binary": "binary", "varbinary": "binary", "json": "string",
    }
    match = re.match(r"^(?:varchar|char)\(\d+\)$", low)
    if match:
        return "string"
    if low.startswith("array<") and low.endswith(">"):
        return "array<" + sr_type_to_spark(text[text.find("<") + 1:-1]) + ">"
    return simple.get(low, low)


# --strict: StarRocks DESC type -> Spark catalogString.  Unlike sr_type_to_spark (the lenient mapping of
# the schema_ probes) TINYINT, SMALLINT and LARGEINT keep their own names, so a narrower or wider
# integer type is a difference.
STRICT_SR_TYPES = {
    "tinyint": "tinyint", "smallint": "smallint", "int": "int", "integer": "int",
    "bigint": "bigint", "largeint": "largeint",
    "float": "float", "double": "double", "boolean": "boolean",
    "date": "date", "datetime": "timestamp",
    "string": "string", "varchar": "string", "char": "string",
    "binary": "binary", "varbinary": "binary", "json": "json",
    "null_type": "void", "null": "void",
}


def sr_type_strict(type_name):
    text = (type_name or "").strip()
    low = text.lower()
    compact = low.replace(" ", "")
    match = re.match(r"^decimal(?:v3|32|64|128|256)?\((\d+),(\d+)\)$", compact)
    if match:
        return f"decimal({match.group(1)},{match.group(2)})"
    match = re.match(r"^(tinyint|smallint|int|integer|bigint|largeint)\(\d+\)$", compact)
    if match:
        return STRICT_SR_TYPES[match.group(1)]
    if re.match(r"^(?:varchar|char|varbinary|binary)\(\d+\)$", compact):
        return "binary" if "binary" in compact else "string"
    for prefix in ("array", "map", "struct"):
        if low.startswith(prefix + "<") and low.endswith(">"):
            inner = text[len(prefix) + 1:-1]
            parts = split_top(inner)
            if prefix == "array":
                return f"array<{sr_type_strict(inner)}>"
            if prefix == "map":
                return f"map<{','.join(sr_type_strict(part) for part in parts)}>"
            fields = []
            for part in parts:
                field = re.match(r"^\s*(`[^`]*`|\S+)\s+(.*)$", part)
                if not field:
                    fields.append(part.strip().lower())
                    continue
                fields.append(field.group(1).strip("`").lower() + ":"
                              + sr_type_strict(field.group(2)))
            return f"struct<{','.join(fields)}>"
    return STRICT_SR_TYPES.get(compact, compact)


def spark_type_strict(type_name):
    """Spark catalogString in the form sr_type_strict produces (lower case, no spaces, no backticks)."""
    return (type_name or "").lower().replace(" ", "").replace("`", "")


def strict_types_match(spark_type, sr_type):
    """Whether a Spark column type and the strict StarRocks type agree.

    Batch 18 (S11): StarRocks has no NULL type for a column. A column that Spark types void (nullif(NULL, 1),
    explode(array())) is typed by StarRocks from the other operand (boolean, int, ...), which DESC shows, so a void
    anywhere in the Spark type matches any StarRocks type in that place; the value comparison checks the NULLs.
    """
    if spark_type == sr_type:
        return True
    if spark_type is None or sr_type is None or "void" not in spark_type:
        return False
    pattern = "^" + ".+?".join(re.escape(part) for part in spark_type.split("void")) + "$"
    return re.match(pattern, sr_type) is not None


def zero_sign_issues(left, right, path="", limit=5):
    """Cells where both values are a floating zero of different sign (normalize_value output)."""
    issues = []
    if isinstance(left, float) and isinstance(right, float):
        if left == 0.0 and right == 0.0 and math.copysign(1.0, left) != math.copysign(1.0, right):
            issues.append(path or "value")
    elif isinstance(left, tuple) and isinstance(right, tuple) and len(left) == len(right):
        for index, (a, b) in enumerate(zip(left, right)):
            issues += zero_sign_issues(a, b, f"{path}[{index}]", limit)
            if len(issues) >= limit:
                break
    return issues[:limit]


def strict_findings(probe, spark_record, sr_record, sr_types):
    """--strict checks of one probe: the sign of floating zeros and the column types."""
    findings = []
    if not spark_record or not sr_record or "rows" not in spark_record or "rows" not in sr_record:
        return findings
    fields = parse_struct_schema(spark_record.get("schema"))
    spark_rows = spark_record.get("rows") or []
    sr_rows = sr_record.get("rows") or []
    if len(spark_rows) == len(sr_rows):
        cells = []
        for row_index, (spark_row, sr_row) in enumerate(zip(spark_rows, sr_rows)):
            if len(spark_row) != len(sr_row):
                break
            for col_index, (a, b) in enumerate(zip(spark_row, sr_row)):
                typ = fields[col_index][1] if col_index < len(fields) else "string"
                for where in zero_sign_issues(normalize_value(a, typ), normalize_value(b, typ)):
                    cells.append({"row": row_index,
                                  "column": fields[col_index][0] if col_index < len(fields)
                                  else str(col_index),
                                  "at": where, "spark": cell_text(a), "starrocks": cell_text(b)})
        if cells:
            findings.append({"kind": "neg_zero", "cells": cells[:5], "count": len(cells)})
    types = (sr_types or {}).get(probe["tag"]) or {}
    if "fields" in types:
        sr_fields = types["fields"]
        diffs = []
        for index in range(max(len(fields), len(sr_fields))):
            spark_type = spark_type_strict(fields[index][1]) if index < len(fields) else None
            raw = sr_fields[index]["type"] if index < len(sr_fields) else None
            sr_type = sr_type_strict(raw) if raw is not None else None
            if not strict_types_match(spark_type, sr_type):
                diffs.append({"column": fields[index][0] if index < len(fields)
                              else sr_fields[index]["name"],
                              "spark": spark_type, "starrocks": sr_type, "starrocks_raw": raw})
        if diffs:
            findings.append({"kind": "type", "columns": diffs})
    elif types:
        findings.append({"kind": "type_unavailable", "error": types.get("error")})
    return findings


def build_strict_report(probes, policies, spark_results, sr_results, sr_types, report,
                        version, ansi):
    """The --strict findings, separate from the allowlisted comparison (they never enter it)."""
    normal = {}
    for policy in policies:
        for failure in report["groups"][policy]["failures"]:
            normal[(policy, failure["probe"])] = "fail"
        for allowed in report["groups"][policy]["allowlisted"]:
            normal[(policy, allowed["probe"])] = "allowlisted"
    merged = {}
    for policy in policies:
        for probe in probes:
            if probe["sr_only"]:
                continue
            for finding in strict_findings(probe, spark_results[policy].get(probe["tag"]),
                                           sr_for(sr_results, policy).get(probe["tag"]), sr_types):
                key = (probe["tag"], json.dumps(finding, sort_keys=True, ensure_ascii=False))
                entry = merged.setdefault(key, {
                    "group": probe["group"], "probe": probe["tag"], "sql": probe["sql"],
                    "policies": [], "normal": {}, **finding})
                entry["policies"].append(policy)
                entry["normal"][policy] = normal.get((policy, probe["tag"]), "pass")
    findings = list(merged.values())
    counts = {}
    for finding in findings:
        counts[finding["kind"]] = counts.get(finding["kind"], 0) + 1
    return {"generated_at": datetime.now(timezone.utc).isoformat(), "mode": "strict",
            "spark_version": version, "ansi": ansi, "policies": list(policies),
            "probe_count": len(probes), "counts": counts, "findings": findings}


def write_strict_markdown(strict, path):
    lines = ["# Strict comparison (sign of floating zeros, column types)", "",
             f"Generated: {strict['generated_at']}",
             f"Spark version: {strict['spark_version']}, ansi: {strict['ansi']}, "
             f"policies: {', '.join(strict['policies'])}",
             "Not covered by the allowlist; `normal` is the outcome of the regular comparison.", "",
             "| kind | count |", "|---|---|"]
    for kind, count in sorted(strict["counts"].items()):
        lines.append(f"| {kind} | {count} |")
    for kind in ("neg_zero", "type", "type_unavailable"):
        selected = [f for f in strict["findings"] if f["kind"] == kind]
        lines += ["", f"## {kind} ({len(selected)})", ""]
        if not selected:
            lines.append("None.")
            continue
        lines += ["| probe | group | policies | normal | detail |", "|---|---|---|---|---|"]
        for finding in selected:
            detail = {k: v for k, v in finding.items()
                      if k in ("cells", "count", "columns", "error")}
            text = json.dumps(detail, ensure_ascii=False).replace("|", "\\|")
            normal = ",".join(sorted(set(finding["normal"].values())))
            lines.append(f"| {finding['probe']} | {finding['group']} | "
                         f"{','.join(finding['policies'])} | {normal} | `{text[:600]}` |")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def parse_float_token(value):
    text = str(value).strip().lower()
    if text in ("nan", "nan.0", "+nan", "-nan"):
        return float("nan")
    if text in ("inf", "infinity", "+inf", "+infinity", "inf.0"):
        return float("inf")
    if text in ("-inf", "-infinity", "-inf.0"):
        return float("-inf")
    try:
        return float(text)
    except ValueError:
        return None


DATE_RE = re.compile(r"^(\d{1,6})-(\d{2})-(\d{2})")
TS_RE = re.compile(
    r"^(\d{1,6})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?")


def normalize_timestamp(value):
    text = str(value).strip().strip('"')
    match = TS_RE.match(text)
    if not match:
        date_match = DATE_RE.match(text)
        if date_match:
            year, month, day = (int(x) for x in date_match.groups())
            return (year, month, day, 0, 0, 0, 0)
        return ("unparsed", text)
    year, month, day, hour, minute, second = (int(x) for x in match.groups()[:6])
    fraction = match.group(7) or ""
    micros = int((fraction + "000000")[:6]) if fraction else 0
    return (year, month, day, hour, minute, second, micros)


def normalize_date(value):
    text = str(value).strip().strip('"')
    match = DATE_RE.match(text)
    if not match:
        return text
    return "%04d-%02d-%02d" % tuple(int(x) for x in match.groups())


def to_text(value):
    if isinstance(value, str):
        return value
    if isinstance(value, bool):
        return "true" if value else "false"
    return str(value)


def parse_array_text(text):
    text = text.strip()
    try:
        # Keep numeric tokens as their source text: parsing them as Python
        # floats would round 99999999999999.9999 to 100000000000000.0 before
        # the decimal comparison ever runs.
        parsed = json.loads(text, parse_float=str, parse_int=str)
        if isinstance(parsed, list):
            return parsed
    except json.JSONDecodeError:
        pass
    if not (text.startswith("[") and text.endswith("]")):
        return [text]
    inner = text[1:-1].strip()
    if not inner:
        return []
    parts, current, depth, quoted = [], [], 0, False
    for ch in inner:
        if ch == '"':
            quoted = not quoted
        elif not quoted and ch in "[{":
            depth += 1
        elif not quoted and ch in "]}":
            depth -= 1
        elif ch == "," and depth == 0 and not quoted:
            parts.append("".join(current).strip())
            current = []
            continue
        current.append(ch)
    parts.append("".join(current).strip())
    return [unquote_token(part) for part in parts]


def unquote_token(text):
    text = text.strip()
    if len(text) >= 2 and text[0] == '"' and text[-1] == '"':
        try:
            return json.loads(text)
        except json.JSONDecodeError:
            return text[1:-1]
    return text


def parse_object_text(text):
    text = text.strip()
    try:
        parsed = json.loads(text, parse_float=str, parse_int=str)
        if isinstance(parsed, dict):
            return parsed
    except json.JSONDecodeError:
        pass
    return None


def normalize_value(value, type_name):
    typ = (type_name or "").lower().replace(" ", "")
    if value is None:
        return None
    if typ in ("string", "varchar", "char", "text"):
        return to_text(value)
    if typ in ("int", "integer", "bigint", "smallint", "tinyint"):
        try:
            return int(str(value).strip().strip('"'))
        except ValueError:
            return ("unparsed", str(value))
    if typ.startswith("decimal"):
        try:
            return Decimal(str(value).strip().strip('"'))
        except InvalidOperation:
            return ("unparsed", str(value))
    if typ in ("double", "float"):
        number = parse_float_token(value)
        return number if number is not None else ("unparsed", str(value))
    if typ == "boolean":
        text = str(value).strip().lower().strip('"')
        if text in ("true", "1"):
            return True
        if text in ("false", "0"):
            return False
        return ("unparsed", text)
    if typ == "date":
        return normalize_date(value)
    if typ.startswith("timestamp"):
        return normalize_timestamp(value)
    if typ.startswith("array<"):
        element = typ[len("array<"):-1] if typ.endswith(">") else "string"
        items = value if isinstance(value, list) else parse_array_text(str(value))
        return tuple(normalize_value(item, element) for item in items)
    if typ.startswith("struct<"):
        fields = dict(parse_struct_schema("struct<" + typ[len("struct<"):]))
        obj = value if isinstance(value, dict) else parse_object_text(str(value))
        if obj is None:
            return to_text(value)
        return tuple(sorted((name, normalize_value(obj.get(name), ftype))
                            for name, ftype in fields.items()))
    if typ.startswith("map<"):
        obj = value if isinstance(value, dict) else parse_object_text(str(value))
        if obj is None:
            return to_text(value)
        key_type, _, value_type = typ[len("map<"):-1].partition(",")
        return tuple(sorted(
            (normalize_value(k, key_type), normalize_value(v, value_type))
            for k, v in obj.items()))
    return to_text(value)


def same_normalized(left, right, type_name, multiset, rel_tol=1e-9):
    if left is None or right is None:
        return left is None and right is None
    typ = (type_name or "").lower().replace(" ", "")
    if typ in ("double", "float"):
        if isinstance(left, float) and isinstance(right, float):
            if math.isnan(left) or math.isnan(right):
                return math.isnan(left) and math.isnan(right)
            if math.isinf(left) or math.isinf(right):
                return left == right
            if left == right:
                return True
            return abs(left - right) <= rel_tol * max(1.0, abs(left), abs(right))
        return left == right
    if typ.startswith("array<"):
        if not isinstance(left, tuple) or not isinstance(right, tuple):
            return left == right
        element = typ[len("array<"):-1]
        if multiset:
            # Decimal('1.0') and Decimal('1.00') are equal but their reprs are
            # not, so a multiset must be matched element-wise rather than by
            # sorted repr.
            remaining = list(right)
            for item in left:
                for index, candidate in enumerate(remaining):
                    if same_normalized(item, candidate, element, False, rel_tol):
                        del remaining[index]
                        break
                else:
                    return False
            return not remaining
        if len(left) != len(right):
            return False
        return all(same_normalized(a, b, element, False, rel_tol)
                   for a, b in zip(left, right))
    return left == right


def cell_text(value, limit=120):
    text = repr(value)
    return text if len(text) <= limit else text[:limit] + "..."


_ERROR_CLASS = re.compile(r"\[([A-Z][A-Z0-9_]*(?:\.[A-Z0-9_]+)*)\]")


def error_class(message):
    """The first bracketed Spark error class, truncated at its first segment.

    Spark appends a sub-class (NUMERIC_VALUE_OUT_OF_RANGE.WITH_SUGGESTION); the harness compares the first
    segment because that part is the stable rule name. None when the message has no class.
    """
    if not message:
        return None
    match = _ERROR_CLASS.search(message)
    if not match:
        return None
    return match.group(1).split(".")[0]


def compare_probe(probe, policy, spark_record, sr_record):
    tag = probe["tag"]
    group = probe["group"]
    spark_error = spark_record.get("error") if spark_record else "missing Spark result"
    sr_error = sr_record.get("error") if sr_record else "missing StarRocks result"
    if spark_error and sr_error:
        spark_class = error_class(spark_error)
        sr_class = error_class(sr_error)
        mismatch = spark_class != sr_class
        if group.startswith("ansi_") and spark_class is not None and mismatch:
            # the ansi_ groups verify the error of the rule, so a missing or different class is a difference
            return {"status": "diff", "side": "sr",
                    "sample": {"spark_error_class": spark_class,
                               "sr_error_class": sr_class,
                               "spark_error": spark_error,
                               "sr_error": sr_error}}
        return {"status": "both_error", "spark_error": spark_error,
                "sr_error": sr_error, "class_mismatch": mismatch}
    if spark_error:
        return {"status": "diff", "side": "spark",
                "sample": {"spark_error": spark_error,
                           "sr_rows": (sr_record or {}).get("rows")}}
    if sr_error:
        return {"status": "diff", "side": "sr",
                "sample": {"spark_rows": spark_record.get("rows"),
                           "sr_error": sr_error}}
    spark_rows = spark_record.get("rows") or []
    sr_rows = sr_record.get("rows") or []
    if len(spark_rows) != len(sr_rows):
        return {"status": "diff", "side": default_side(group, policy),
                "sample": {"spark_rowcount": len(spark_rows),
                           "sr_rowcount": len(sr_rows)}}
    fields = parse_struct_schema(spark_record.get("schema"))
    if not fields and spark_rows:
        fields = [(f"c{i}", "string") for i in range(len(spark_rows[0]))]
    multiset = group == "collect"
    # Two-phase DOUBLE aggregation does not fix the summation order, so the
    # two engines can disagree in the last few ULPs when large values cancel.
    rel_tol = 1e-7 if group in ("aggregates", "window") else 1e-9
    for row_index, (spark_row, sr_row) in enumerate(zip(spark_rows, sr_rows)):
        if len(spark_row) != len(sr_row):
            return {"status": "diff", "side": default_side(group, policy),
                    "sample": {"row": row_index,
                               "spark_width": len(spark_row),
                               "sr_width": len(sr_row)}}
        for col_index, (spark_cell, sr_cell) in enumerate(zip(spark_row, sr_row)):
            type_name = fields[col_index][1] if col_index < len(fields) else "string"
            left = normalize_value(spark_cell, type_name)
            right = normalize_value(sr_cell, type_name)
            if not same_normalized(left, right, type_name, multiset, rel_tol):
                return {
                    "status": "diff",
                    "side": default_side(group, policy),
                    "sample": {
                        "row": row_index,
                        "column": fields[col_index][0]
                        if col_index < len(fields) else str(col_index),
                        "type": type_name,
                        "spark": cell_text(spark_cell),
                        "starrocks": cell_text(sr_cell),
                    },
                }
    return {"status": "pass"}


def default_side(group, policy):
    # Batch 29: StarRocks runs every policy itself (CORRECTED and EXCEPTION are DateTimeFormatter patterns), so a
    # difference under CORRECTED is StarRocks' side as well. Before, StarRocks ran LEGACY only and a CORRECTED
    # difference of the date groups was recorded on side "spark".
    return "sr"


# ---------------------------------------------------------------------------
# Allowlist
# ---------------------------------------------------------------------------

ALLOWLIST_HEADER = ["probe", "version", "ansi", "policy", "side", "reason",
                    "spark_expected", "sr_expected"]
ANY = ("*", "any")


def parse_expected(text):
    """Decode one recorded side outcome; None when the cell is empty."""
    text = (text or "").strip()
    if not text:
        return None
    try:
        value = json.loads(text)
        if isinstance(value, dict) and "error" in value:
            value["error"] = normalize_error(value["error"])
        return value
    except json.JSONDecodeError:
        # Keep the raw value so the drift check reports it instead of hiding it.
        return {"__unparsed__": text}


def load_allowlist(path):
    if not path.is_file():
        return []
    entries = []
    with path.open(encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        # A file from before the version column was recorded against 3.5, and one from before the ansi column
        # against ansi=false.
        fields = reader.fieldnames or []
        legacy_version = "" if "version" in fields else DEFAULT_SPARK_VERSION
        legacy_ansi = "" if "ansi" in fields else DEFAULT_ANSI
        for row in reader:
            if not row or not row.get("probe"):
                continue
            version = row.get("version")
            version = legacy_version if version is None else version.strip()
            ansi = row.get("ansi")
            ansi = legacy_ansi if ansi is None else ansi.strip()
            entries.append({
                "probe": row["probe"].strip(),
                "version": version or "*",
                "ansi": ansi or "*",
                "policy": (row.get("policy") or "*").strip() or "*",
                "side": (row.get("side") or "*").strip() or "*",
                "reason": (row.get("reason") or "").strip(),
                "spark_expected": parse_expected(row.get("spark_expected")),
                "sr_expected": parse_expected(row.get("sr_expected")),
            })
    return entries


def allowlist_matches(entries, tag, policy, side=None,
                      version=DEFAULT_SPARK_VERSION, ansi=DEFAULT_ANSI):
    """All entries covering this probe under this policy and Spark version.

    ``side`` narrows the result to the side that owns the difference; pass
    None to find every entry so stale entries on the other side are reported.
    """
    matched = []
    for entry in entries:
        if not fnmatch.fnmatchcase(tag, entry["probe"]):
            continue
        if entry["version"] not in (*ANY, version):
            continue
        if entry.get("ansi", DEFAULT_ANSI) not in (*ANY, ansi):
            continue
        if entry["policy"] not in ("*", "any", policy):
            continue
        if side is not None and entry["side"] not in ("*", "any", side):
            continue
        matched.append(entry)
    return matched


# The StarRocks prelude adds SET statements, so the "at line N" of a mysql error moves with the
# number of prelude lines. Compare and record the failures without the line number.
_LINE_NUMBER = re.compile(r"at line \d+")
# Spark analysis errors embed expression ids that change between sessions, so
# the same error text never repeats verbatim.
_EXPRESSION_ID = re.compile(r"#[0-9]+")
# Backend ids are per-cluster (BE:<id> in an error), so the same error text differs
# between a local cluster and a remote one.
_BE_ID = re.compile(r"BE:\d+")
_BE_BRACKET_ID = re.compile(r"backend \[id=\d+\]")
# --sr-db gives runs that overlap in time their own database (spark_diff_35, spark_diff_42);
# errors that name a column carry it, so record and compare them under the default name.
_RUN_DB = re.compile(r"\bspark_diff_\d+\b")
# A stage failure reports the task, stage and TID numbers of that run.
# The executor host name is the node the harness ran on, so it differs between machines.
_EXECUTOR_HOST = re.compile(r"\([^()]*? executor driver\)")
_STAGE_IDS = [
    (re.compile(r"Task \d+(?:\.\d+)? in stage \d+\.\d+"), "Task N in stage N.N"),
    (re.compile(r"stage \d+\.\d+"), "stage N.N"),
    (re.compile(r"TID \d+"), "TID N"),
]


def normalize_error(text):
    text = _EXPRESSION_ID.sub("#N", _LINE_NUMBER.sub("at line N", text))
    text = _BE_ID.sub("BE:N", text)
    text = _BE_BRACKET_ID.sub("backend [id=N]", text)
    text = _RUN_DB.sub("spark_diff", text)
    text = _EXECUTOR_HOST.sub("(executor driver)", text)
    for pattern, replacement in _STAGE_IDS:
        text = pattern.sub(replacement, text)
    return text


def side_outcome(record):
    """The comparable result of one side of a probe."""
    if not record:
        return {"error": "missing result"}
    error = record.get("error")
    if error:
        return {"error": normalize_error(error)}
    outcome = {"rows": record.get("rows") or []}
    schema = record.get("schema")
    if schema:
        outcome["schema"] = schema
    return outcome


def allowlist_drift(entry, spark_record, sr_record):
    """Return None when the recorded values still describe this run."""
    problems = {}
    if entry["spark_expected"] is None or entry["sr_expected"] is None:
        return {"problem": "allowlist entry has no recorded expected values",
                "spark_expected": entry["spark_expected"],
                "sr_expected": entry["sr_expected"]}
    actual_spark = side_outcome(spark_record)
    actual_sr = side_outcome(sr_record)
    if actual_spark != entry["spark_expected"]:
        problems["spark"] = {"expected": entry["spark_expected"],
                             "actual": actual_spark}
    if actual_sr != entry["sr_expected"]:
        problems["starrocks"] = {"expected": entry["sr_expected"],
                                 "actual": actual_sr}
    return problems or None


def prune_allowlist(path, indices):
    """Delete the entries at `indices` (positions in load_allowlist order) from the file; the other lines, the
    header and their order are kept byte for byte. Returns the deleted (probe, version, ansi, policy, side)."""
    if not indices or not path.is_file():
        return []
    wanted = set(indices)
    lines = path.read_text(encoding="utf-8").splitlines(keepends=True)
    kept = [lines[0]]
    deleted = []
    position = 0
    # one physical line per entry: the writer never puts a newline inside a cell (json.dumps escapes them)
    for line in lines[1:]:
        row = next(csv.reader([line]), [])
        if not row or not row[0].strip():
            kept.append(line)
            continue
        if position in wanted:
            deleted.append(tuple(cell.strip() for cell in row[:5]))
        else:
            kept.append(line)
        position += 1
    path.write_text("".join(kept), encoding="utf-8")
    return deleted


def append_allowlist(path, entries, additions):
    if path.is_file() and path.stat().st_size:
        header = path.read_text(encoding="utf-8").splitlines()[0]
        if header != ",".join(ALLOWLIST_HEADER):
            raise HarnessError(
                f"{path} does not have the ansi column; "
                "run migrate_allowlist_ansi.py first")
    existing = {(e["probe"], e["version"], e["ansi"], e["policy"], e["side"])
                for e in entries}
    new_rows = []
    for item in additions:
        key = (item["probe"], item["version"], item.get("ansi", DEFAULT_ANSI),
               item["policy"], item["side"])
        if key in existing:
            continue
        existing.add(key)
        new_rows.append(item)
    if not new_rows:
        return 0
    write_header = not path.is_file() or path.stat().st_size == 0
    with path.open("a", encoding="utf-8", newline="") as handle:
        writer = csv.writer(handle, lineterminator="\n")
        if write_header:
            writer.writerow(ALLOWLIST_HEADER)
        for item in new_rows:
            writer.writerow([
                item["probe"], item["version"], item.get("ansi", DEFAULT_ANSI),
                item["policy"], item["side"],
                item["reason"],
                json.dumps(item.get("spark_expected"), ensure_ascii=False,
                           sort_keys=True)
                if item.get("spark_expected") is not None else "",
                json.dumps(item.get("sr_expected"), ensure_ascii=False,
                           sort_keys=True)
                if item.get("sr_expected") is not None else "",
            ])
    return len(new_rows)


# ---------------------------------------------------------------------------
# Reporting
# ---------------------------------------------------------------------------

def build_report(probes, policies, spark_results, sr_results, schema_checks,
                 allowlist, version=DEFAULT_SPARK_VERSION, ansi=DEFAULT_ANSI):
    report = {"generated_at": datetime.now(timezone.utc).isoformat(),
              "spark_version": version, "ansi": ansi,
              "policies": list(policies), "probe_count": len(probes),
              "groups": {}, "schema": {}}
    tag_groups = {probe["tag"]: probe["group"] for probe in probes}
    used = set()
    outcomes = {}
    for policy in policies:
        per_group = {}
        failures = []
        allowed = []
        spark = spark_results[policy]
        for probe in probes:
            group = probe["group"]
            stats = per_group.setdefault(group, {
                "pass": 0, "fail": 0, "allowlisted": 0,
                "both_error": 0, "info": 0, "class_mismatch": 0})
            if probe["sr_only"]:
                stats["info"] += 1
                continue
            spark_record = spark.get(probe["tag"])
            sr_record = sr_for(sr_results, policy).get(probe["tag"])
            outcome = compare_probe(probe, policy, spark_record, sr_record)
            outcomes[(policy, probe["tag"])] = outcome
            status = outcome["status"]
            if status == "pass":
                stats["pass"] += 1
            elif status == "both_error":
                stats["both_error"] += 1
                if outcome.get("class_mismatch"):
                    stats["class_mismatch"] += 1
            elif status == "diff":
                matched = allowlist_matches(allowlist, probe["tag"], policy,
                                            outcome.get("side", "sr"), version,
                                            ansi)
                reason = matched[0]["reason"] if matched else None
                if matched:
                    # The entry owns this difference even if its recorded
                    # values are stale, so the post-pass below must not also
                    # report it as an entry that no longer applies.
                    used.add((id(matched[0]), policy))
                    drift = allowlist_drift(matched[0], spark_record,
                                            sr_record)
                else:
                    drift = None
                if matched and drift is None:
                    stats["allowlisted"] += 1
                    allowed.append({
                        "group": group, "probe": probe["tag"],
                        "policy": policy, "side": outcome.get("side"),
                        "reason": reason, "sample": outcome.get("sample"),
                    })
                else:
                    stats["fail"] += 1
                    failure = {
                        "group": group, "probe": probe["tag"],
                        "policy": policy, "side": outcome.get("side"),
                        "sample": outcome.get("sample"),
                    }
                    if matched:
                        failure["side"] = "allowlist"
                        failure["reason"] = reason
                        failure["sample"] = {
                            "problem": "allowlist entry no longer matches the "
                                       "recorded values (review the values and "
                                       "the code path that changed)",
                            "entry": reason,
                            "drift": drift,
                            "observed": outcome.get("sample"),
                        }
                    failures.append(failure)
            else:
                stats["fail"] += 1
                failures.append({"group": group, "probe": probe["tag"],
                                 "policy": policy, "side": "harness",
                                 "sample": outcome})
        report["groups"][policy] = {"stats": per_group,
                                    "failures": failures,
                                    "allowlisted": allowed}
    # A matched entry whose probe no longer differs (or only differs on the
    # other side) is stale: it would silently accept a future regression.
    used_by_compare = set(used)
    stale_policies = {}
    for entry_index, entry in enumerate(allowlist):
        if entry["side"] == "schema":
            # Schema-only entries are consumed by the schema check above; the
            # value-probe comparison cannot judge them.
            continue
        if entry["version"] not in (*ANY, version):
            continue
        if entry.get("ansi", DEFAULT_ANSI) not in (*ANY, ansi):
            continue
        for policy in policies:
            if entry["policy"] not in ("*", "any", policy):
                continue
            tags = [probe["tag"] for probe in probes
                    if not probe["sr_only"]
                    and fnmatch.fnmatchcase(probe["tag"], entry["probe"])]
            for tag in tags:
                outcome = outcomes.get((policy, tag))
                if outcome is None:
                    continue
                entry_key = (id(entry), policy)
                if entry_key in used:
                    continue
                if outcome["status"] == "diff":
                    detail = (f"the probe now differs on side "
                              f"{outcome.get('side')}, not on side "
                              f"{entry['side']}")
                elif outcome["status"] == "both_error":
                    detail = "both sides now error"
                elif outcome["status"] == "pass":
                    detail = "the two sides are now equal"
                else:
                    continue
                group = tag_groups.get(tag, "?")
                report["groups"][policy]["stats"].setdefault(
                    group, {"pass": 0, "fail": 0, "allowlisted": 0,
                            "both_error": 0, "info": 0, "class_mismatch": 0})["fail"] += 1
                report["groups"][policy]["failures"].append({
                    "group": group, "probe": tag, "policy": policy,
                    "side": "stale",
                    "entry_index": entry_index,
                    "reason": entry["reason"],
                    "sample": {"problem": f"stale allowlist entry #{entry_index}: "
                                          f"{detail}",
                               "entry": entry["reason"]},
                })
                used.add(entry_key)
                stale_policies.setdefault(entry_index, set()).add(policy)
    # --prune-allowlist (batch 29) deletes an entry only when it is stale under every policy of this run it covers
    # and no comparison of this run used it
    report["stale_entries"] = sorted(
        index for index, stale in stale_policies.items()
        if {policy for policy in policies if allowlist[index]["policy"] in ("*", "any", policy)} <= stale
        and not any((id(allowlist[index]), policy) in used_by_compare for policy in policies))
    for tag, check in schema_checks.items():
        spark_record = spark_results[policies[0]].get(tag) if policies else None
        expected = parse_struct_schema(
            (spark_record or {}).get("schema"))
        expected_type = expected[0][1] if expected else None
        if "error" in check:
            spark_error = (spark_record or {}).get("error") if policies else None
            if spark_error:
                # N28: both engines error -> the schema probe agrees even when
                # the error classes differ; one side alone is still a failure.
                note = (f"both sides error (Spark: {str(spark_error)[:160]}; "
                        f"StarRocks: {str(check['error'])[:160]})")
                report["schema"][tag] = {"status": "pass", "note": note,
                                         "expected": expected_type}
            else:
                report["schema"][tag] = {"status": "fail", "error": check["error"],
                                         "expected": expected_type}
            continue
        actual_types = [sr_type_to_spark(field["type"]) for field in check["fields"]]
        actual_type = actual_types[0] if actual_types else None
        status = "pass" if actual_type == expected_type else "fail"
        entry = {"status": status, "expected": expected_type,
                 "actual": actual_type, "actual_raw": check["fields"]}
        if status == "fail":
            for policy in policies:
                # A probe whose value comparison fails on one side can still be
                # a known schema gap. Such an entry uses the dedicated
                # ``schema`` side so the value-probe stale check ignores it.
                matched = allowlist_matches(allowlist, tag, policy, "schema", version, ansi)
                if not matched:
                    matched = allowlist_matches(allowlist, tag, policy, "sr", version, ansi)
                if not matched:
                    continue
                drift = {}
                if matched[0]["spark_expected"] not in (None, expected_type):
                    drift["spark"] = {"expected": matched[0]["spark_expected"],
                                      "actual": expected_type}
                if matched[0]["sr_expected"] not in (None, actual_type):
                    drift["starrocks"] = {"expected": matched[0]["sr_expected"],
                                          "actual": actual_type}
                if drift:
                    entry["drift"] = True
                    entry["sample"] = {
                        "problem": "allowlist entry no longer matches the "
                                   "recorded schema types",
                        "entry": matched[0]["reason"], "drift": drift}
                    continue
                used.add((id(matched[0]), policy))
                entry["status"] = "allowlisted"
                entry["reason"] = matched[0]["reason"]
                break
        report["schema"][tag] = entry
    return report


def print_matrix(report, policies):
    groups = sorted({group for policy in policies
                     for group in report["groups"][policy]["stats"]})
    log("")
    log("Per-group PASS/FAIL matrix")
    log("-" * 78)
    header = f"{'group':28s}" + "".join(f"{policy:>22s}" for policy in policies)
    log(header)
    for group in groups:
        cells = []
        for policy in policies:
            stats = report["groups"][policy]["stats"][group]
            abnormal = stats["fail"]
            cells.append(
                f"{'PASS' if abnormal == 0 else 'FAIL':>6s} "
                f"p{stats['pass']} a{stats['allowlisted']} "
                f"e{stats['both_error']}" + (f" i{stats['info']}" if stats["info"] else ""))
        log(f"{group:28s}" + "".join(f"{cell:>22s}" for cell in cells))
    log("-" * 78)
    schema_failures = sum(1 for check in report["schema"].values()
                          if check["status"] == "fail")
    schema_pass = sum(1 for check in report["schema"].values()
                      if check["status"] == "pass")
    schema_allow = sum(1 for check in report["schema"].values()
                       if check["status"] == "allowlisted")
    log(f"schema checks: {schema_pass} pass, {schema_allow} allowlisted, "
        f"{schema_failures} fail")
    for tag, check in sorted(report["schema"].items()):
        if check["status"] == "fail":
            log(f"  [SCHEMA FAIL] {tag}: expected {check.get('expected')} "
                f"actual {check.get('actual')} {check.get('error', '')}")
        elif check.get("note"):
            log(f"  [SCHEMA BOTH ERROR] {tag}: {check['note']}")


def print_failures(report, policies):
    any_failure = False
    for policy in policies:
        failures = report["groups"][policy]["failures"]
        if not failures:
            continue
        any_failure = True
        log("")
        log("=" * 78)
        log(f"NON-ALLOWLISTED DIFFERENCES [{policy}]  ({len(failures)})")
        log("=" * 78)
        for failure in failures:
            log(f"[FAIL] {failure['probe']}  group={failure['group']} "
                f"side={failure['side']}")
            sample = failure.get("sample")
            if sample:
                log("       " + json.dumps(sample, ensure_ascii=False)[:900])
    for tag, check in sorted(report["schema"].items()):
        if check["status"] == "fail":
            any_failure = True
            log(f"[SCHEMA FAIL] {tag}: expected {check.get('expected')} "
                f"actual {check.get('actual')} {check.get('error', '')}")
    return any_failure


def print_spark_only(probes, spark_results, policies):
    """--spark-only: show what Spark returned, one block per policy."""
    for policy in policies:
        log("")
        log("=" * 78)
        log(f"SPARK RESULTS [{policy}]  ({len(probes)} probes)")
        log("=" * 78)
        for probe in probes:
            if probe["sr_only"]:
                continue
            record = spark_results[policy].get(probe["tag"])
            if record is None:
                log(f"{probe['tag']:36s} MISSING")
            elif "error" in record:
                log(f"{probe['tag']:36s} ERR  {record['error'][:300]}")
            else:
                log(f"{probe['tag']:36s} OK   {record.get('schema')}  "
                    f"{json.dumps(record.get('rows'), ensure_ascii=False)[:300]}")
    log("")
    log("RESULT: spark-only run finished (nothing compared)")


def write_markdown(report, policies, path):
    lines = ["# Spark dialect differential summary", "",
             f"Generated: {report['generated_at']}",
             f"Spark version: {report.get('spark_version', DEFAULT_SPARK_VERSION)}, "
             f"ansi: {report.get('ansi', DEFAULT_ANSI)}",
             f"Probes: {report['probe_count']}", ""]
    lines += ["## Per-group matrix", "",
              "| group | " + " | ".join(policies) + " |",
              "|---|" + "|".join(["---"] * len(policies)) + "|"]
    groups = sorted({group for policy in policies
                     for group in report["groups"][policy]["stats"]})
    for group in groups:
        cells = []
        for policy in policies:
            stats = report["groups"][policy]["stats"][group]
            state = "PASS" if stats["fail"] == 0 else "**FAIL**"
            cells.append(
                f"{state} (pass {stats['pass']}, allow {stats['allowlisted']}, "
                f"both-error {stats['both_error']}"
                + (f", info {stats['info']}" if stats["info"] else "") + ")")
        lines.append(f"| {group} | " + " | ".join(cells) + " |")
    lines += ["", "## Schema checks", "",
              "| probe | expected | actual | status |", "|---|---|---|---|"]
    for tag, check in sorted(report["schema"].items()):
        status = check["status"]
        if check.get("note"):
            status += f" ({check['note']})"
        lines.append(f"| {tag} | {check.get('expected')} | "
                     f"{check.get('actual')} | {status} |")
    for policy in policies:
        failures = report["groups"][policy]["failures"]
        lines += ["", f"## Non-allowlisted differences [{policy}]", ""]
        if not failures:
            lines.append("None.")
            continue
        lines += ["| probe | group | side | sample |", "|---|---|---|---|"]
        for failure in failures:
            sample = json.dumps(failure.get("sample"), ensure_ascii=False)
            sample = sample.replace("|", "\\|")
            lines.append(f"| {failure['probe']} | {failure['group']} | "
                         f"{failure['side']} | `{sample[:500]}` |")
        lines += ["", f"### Allowlisted differences [{policy}]", ""]
        allowed = report["groups"][policy]["allowlisted"]
        if not allowed:
            lines.append("None.")
        else:
            lines += ["| probe | side | reason |", "|---|---|---|"]
            for item in allowed:
                lines.append(f"| {item['probe']} | {item['side']} | "
                             f"{item['reason']} |")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def main(argv=None):
    global DEFAULT_DB
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--ansi", default=DEFAULT_ANSI, choices=ANSI_VALUES,
                        help="Spark ANSI mode on both sides (default: %(default)s); "
                             "ansi=true writes _ansi result files")
    parser.add_argument("--policies", default="LEGACY,CORRECTED",
                        help="comma-separated policies (default: both)")
    parser.add_argument("--only", default="",
                        help="comma-separated probe groups or globs (e.g. 'v42_*')")
    parser.add_argument("--spark-version", default=DEFAULT_SPARK_VERSION,
                        choices=SPARK_VERSIONS,
                        help="Spark version to compare against; also sets "
                             "spark_version on every StarRocks session "
                             "(default: %(default)s)")
    parser.add_argument("--spark-home", default=None,
                        help="Spark distribution (uses its jars/ as classpath); "
                             "default: oss-4.2.0 for 4.2, maven classpath for 3.5")
    parser.add_argument("--java-home", default=None,
                        help="JDK for compiling/running SparkDiff; default: "
                             "jdk-21.0.9 for 4.2, java/javac from PATH for 3.5")
    parser.add_argument("--spark-only", action="store_true",
                        help="run only the Spark side and print its results; "
                             "StarRocks is not contacted, nothing is compared")
    parser.add_argument("--sr-host", default="127.0.0.1")
    parser.add_argument("--sr-port", default=9030, type=int)
    parser.add_argument("--sr-user", default="root")
    parser.add_argument("--sr-http-port", default=None, type=int,
                        help="FE HTTP port; auto-detected from SHOW FRONTENDS")
    parser.add_argument("--sr-db", default=DEFAULT_DB,
                        help="StarRocks database for the harness tables and views; give runs that "
                             "overlap in time different databases (each load drops and recreates them)")
    parser.add_argument("--mysql-bin", default="mysql")
    parser.add_argument("--skip-load", action="store_true",
                        help="reuse the existing tables in --sr-db")
    parser.add_argument("--update-allowlist", action="store_true",
                        help="append newly seen differences with a TODO reason")
    parser.add_argument("--prune-allowlist", action="store_true",
                        help="delete the allowlist entries this run reports as stale (under every policy of "
                             "the run they cover); drifted entries are left for a manual decision")
    parser.add_argument("--sequential-spark", action="store_true",
                        help="run the two Spark policies one after another")
    parser.add_argument("--view-check", action="store_true",
                        help="StarRocks only: store every probe as a view, read it back and compare "
                             "values and column types with the direct result (Spark is not run, "
                             "the allowlist is not used)")
    parser.add_argument("--strict", action="store_true",
                        help="also report floating zeros of different sign and column type "
                             "differences (separate list, never written to the allowlist)")
    parser.add_argument("--work-dir", default=str(DIFF_DIR / "work"))
    parser.add_argument("--results-dir", default=str(DIFF_DIR / "results"))
    args = parser.parse_args(argv)

    policies = [item.strip().upper() for item in args.policies.split(",") if item.strip()]
    for policy in policies:
        if policy not in POLICIES:
            raise HarnessError(f"unknown policy {policy}")
    work_dir = Path(args.work_dir)
    results_dir = Path(args.results_dir)
    work_dir.mkdir(parents=True, exist_ok=True)
    results_dir.mkdir(parents=True, exist_ok=True)

    version = args.spark_version
    ansi = args.ansi
    groups = discover_probes(args.only)
    probes = list(all_probes(groups))
    log(f"Probes: {len(probes)} in {len(groups)} groups "
        f"(Spark {version}, ansi={ansi}, policies: {', '.join(policies)})")

    ensure_dataset(work_dir)

    if args.spark_only:
        spark_paths = run_spark(work_dir, results_dir, groups, policies,
                                args.sequential_spark, version,
                                args.spark_home, args.java_home, ansi)
        print_spark_only(probes, {policy: load_spark_results(path)
                                  for policy, path in spark_paths.items()},
                         policies)
        return 0

    if not re.fullmatch(r"[a-z][a-z0-9_]*", args.sr_db):
        raise SystemExit(f"--sr-db must be a lowercase identifier: {args.sr_db!r}")
    DEFAULT_DB = args.sr_db
    sr = StarRocks(args.sr_host, args.sr_port, args.sr_user, DEFAULT_DB,
                   args.mysql_bin, version, ansi, policies[0] if policies else "LEGACY")
    sr.wait_ready()
    http_port = args.sr_http_port or fe_http_port(sr, 8030)
    if args.skip_load:
        ensure_data_loaded(sr, work_dir, http_port, args.sr_user)
    else:
        load_data(sr, work_dir, http_port, args.sr_user)

    if args.view_check:
        drop_harness_views(sr)
        try:
            run_view_check(sr, groups, results_dir, version, ansi)
        finally:
            drop_harness_views(sr)
        log("RESULT: view read-back check finished (informational)")
        return 0

    # batch 29: one StarRocks run per policy, in the session policy of that run; the probes that cannot depend on
    # the policy reuse the first run
    sr_results = SrResultsByPolicy()
    sr_results_paths = {}
    for policy in policies:
        sr.policy = policy
        sr_results_paths[policy] = results_dir / sr_result_name(version, ansi, policy)
        sr_results[policy] = execute_sr_probes(
            sr, groups, sr_results_paths[policy],
            None if policy == policies[0] else sr_results[policies[0]])
    sr.policy = policies[0]
    schema_checks = execute_schema_checks(sr, groups)
    sr_types = None
    if args.strict:
        drop_harness_views(sr, (TYPE_VIEW_PREFIX,))
        try:
            sr_types = execute_type_probes(sr, groups, sr_results[policies[0]])
        finally:
            drop_harness_views(sr, (TYPE_VIEW_PREFIX,))

    spark_paths = run_spark(work_dir, results_dir, groups, policies,
                            args.sequential_spark, version,
                            args.spark_home, args.java_home, ansi)
    spark_results = {policy: load_spark_results(path)
                     for policy, path in spark_paths.items()}

    allowlist_path = DIFF_DIR / "allowlist.csv"
    allowlist = load_allowlist(allowlist_path)
    report = build_report(probes, policies, spark_results, sr_results,
                          schema_checks, allowlist, version, ansi)
    results_json = results_dir / versioned("results", version, ".json", ansi)
    summary_md = results_dir / versioned("summary", version, ".md", ansi)
    report["results_files"] = {
        "spark": {policy: str(path) for policy, path in spark_paths.items()},
        "starrocks": {policy: str(path) for policy, path in sr_results_paths.items()},
        "summary": str(summary_md),
    }
    results_json.write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    write_markdown(report, policies, summary_md)

    print_matrix(report, policies)
    any_failure = print_failures(report, policies)

    if args.strict:
        strict = build_strict_report(probes, policies, spark_results, sr_results, sr_types,
                                     report, version, ansi)
        strict_json = results_dir / versioned("strict", version, ".json", ansi)
        strict_md = results_dir / versioned("strict", version, ".md", ansi)
        strict_json.write_text(json.dumps(strict, ensure_ascii=False, indent=2) + "\n",
                               encoding="utf-8")
        write_strict_markdown(strict, strict_md)
        log("")
        log("STRICT findings (not in the allowlist, do not change the result): "
            + (", ".join(f"{k} {v}" for k, v in sorted(strict["counts"].items())) or "none"))
        for finding in strict["findings"]:
            if finding["kind"] == "type_unavailable":
                continue
            detail = finding.get("cells") or finding.get("columns")
            log(f"[STRICT {finding['kind']}] {finding['probe']} "
                f"({','.join(finding['policies'])}, normal "
                f"{','.join(sorted(set(finding['normal'].values())))}) "
                + json.dumps(detail, ensure_ascii=False)[:300])
        log(f"Strict: {strict_md}")

    if args.update_allowlist:
        additions = []
        for policy in policies:
            for failure in report["groups"][policy]["failures"]:
                if failure["side"] not in ("spark", "sr"):
                    # Drift, stale entries and harness errors need a manual
                    # decision; appending a new entry would hide them.
                    continue
                additions.append({
                    "probe": failure["probe"], "version": version,
                    "ansi": ansi,
                    "policy": policy,
                    "side": failure["side"] or "sr",
                    "reason": "TODO: verify and justify",
                    "spark_expected": side_outcome(
                        spark_results[policy].get(failure["probe"])),
                    "sr_expected": side_outcome(
                        sr_results[policy].get(failure["probe"])),
                })
            for tag, check in report["schema"].items():
                if check["status"] == "fail":
                    additions.append({
                        "probe": tag, "version": version, "ansi": ansi,
                        "policy": policy,
                        "side": "sr",
                        "reason": "TODO: verify and justify schema difference",
                        "spark_expected": check.get("expected"),
                        "sr_expected": check.get("actual"),
                    })
        written = append_allowlist(allowlist_path, allowlist, additions)
        log("")
        log(f"Allowlist updated with {written} new TODO entr"
            f"{'y' if written == 1 else 'ies'}: {allowlist_path}")
        log("Review every TODO entry before relying on this run.")

    if args.prune_allowlist:
        deleted = prune_allowlist(allowlist_path, report.get("stale_entries", []))
        log("")
        log(f"Allowlist pruned: {len(deleted)} stale entr{'y' if len(deleted) == 1 else 'ies'} deleted "
            f"from {allowlist_path}")
        for key in deleted:
            log("  - " + ",".join(key))
        pruned = set(report.get("stale_entries", []))
        for policy in policies:
            report["groups"][policy]["failures"] = [
                failure for failure in report["groups"][policy]["failures"]
                if not (failure["side"] == "stale" and failure.get("entry_index") in pruned)]

    log("")
    log(f"Results: {results_json}")
    log(f"Summary: {summary_md}")
    manual = [failure for policy in policies
              for failure in report["groups"][policy]["failures"]
              if failure["side"] in ("allowlist", "stale", "harness")]
    manual += [check for check in report["schema"].values()
               if check.get("drift")]
    if manual:
        log(f"RESULT: FAIL ({len(manual)} drifted/stale/harness failures need a "
            f"manual decision; --update-allowlist cannot absorb them)")
        return 1
    if any_failure and not args.update_allowlist:
        log("RESULT: FAIL (non-allowlisted differences above)")
        return 1
    if any_failure:
        log("RESULT: differences were written to the allowlist as TODO (review them)")
        return 0
    log("RESULT: PASS")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except HarnessError as exc:
        log(f"HARNESS ERROR: {exc}")
        sys.exit(2)
    except KeyboardInterrupt:
        log("interrupted")
        sys.exit(130)
