#!/usr/bin/env python3
"""Differential acceptance harness for the StarRocks Spark SQL dialect.

StarRocks (``SET sql_dialect='spark'``) is compared against a real Apache Spark
(``--spark-version 3.5``: 3.5.2, the default; ``--spark-version 4.2``: 4.2.0)
under two parser policies:

  LEGACY     spark.sql.legacy.timeParserPolicy=LEGACY (production baseline)
  CORRECTED  the Spark 3.5.2 default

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


def preconnect_for(spark_version, ansi=DEFAULT_ANSI):
    """Per-connection prelude; the Spark version and the ansi mode select the dialect semantics.

    The Spark side of the harness uses the same ansi value and timeParserPolicy=LEGACY, so the StarRocks
    session pins both: with ansi=false 4.2 does not turn ANSI on by default, and the default time parser
    policy follows the version.
    """
    return (PRECONNECT + f"SET spark_version='{spark_version}';\n"
            f"SET spark_ansi_enabled={ansi};\n"
            "SET spark_time_parser_policy='LEGACY';\n")


def versioned(name, version, ext, ansi=DEFAULT_ANSI):
    """3.5 keeps the historical file names; other versions get a suffix, ansi=true one more."""
    base = f"{name}{ext}" if version == DEFAULT_SPARK_VERSION else f"{name}_{version}{ext}"
    return base if ansi == DEFAULT_ANSI else base[:-len(ext)] + "_ansi" + ext


def spark_result_name(version, policy, ansi=DEFAULT_ANSI):
    stem = "spark" if version == DEFAULT_SPARK_VERSION else f"spark_{version}"
    name = f"{stem}_{policy}.jsonl"
    return name if ansi == DEFAULT_ANSI else name[:-len(".jsonl")] + "_ansi.jsonl"


def sr_result_name(version, ansi=DEFAULT_ANSI):
    return versioned("starrocks", version, ".jsonl", ansi)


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
                 spark_version=DEFAULT_SPARK_VERSION, ansi=DEFAULT_ANSI):
        self.spark_version = spark_version
        self.ansi = ansi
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
        prelude = preconnect_for(self.spark_version, self.ansi) if dialect else ""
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

def discover_probes(only):
    files = sorted(PROBES_DIR.glob("*.sql"))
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
                p.wait(timeout=900)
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
            p.wait(timeout=900)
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

def execute_sr_probes(sr, groups, out_file):
    probes = list(all_probes(groups))
    log(f"StarRocks: running {len(probes)} probes ...")
    results = {}
    with open(out_file, "w", encoding="utf-8") as handle:
        for index, probe in enumerate(probes, 1):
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
        sql = (f"DROP VIEW IF EXISTS {view};\n"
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
    if policy == "CORRECTED" and group in (
            "date_format_matrix", "date_parse_matrix", "datetime"):
        # SR is expected to implement LEGACY, so a CORRECTED difference is
        # normally owned by Spark's side of the comparison.
        return "spark"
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
            sr_record = sr_results.get(probe["tag"])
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
                    "reason": entry["reason"],
                    "sample": {"problem": f"stale allowlist entry #{entry_index}: "
                                          f"{detail}",
                               "entry": entry["reason"]},
                })
                used.add(entry_key)
    for tag, check in schema_checks.items():
        spark_record = spark_results[policies[0]].get(tag) if policies else None
        expected = parse_struct_schema(
            (spark_record or {}).get("schema"))
        expected_type = expected[0][1] if expected else None
        if "error" in check:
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
        lines.append(f"| {tag} | {check.get('expected')} | "
                     f"{check.get('actual')} | {check['status']} |")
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
    parser.add_argument("--mysql-bin", default="mysql")
    parser.add_argument("--skip-load", action="store_true",
                        help="reuse the existing spark_diff tables")
    parser.add_argument("--update-allowlist", action="store_true",
                        help="append newly seen differences with a TODO reason")
    parser.add_argument("--sequential-spark", action="store_true",
                        help="run the two Spark policies one after another")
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

    sr = StarRocks(args.sr_host, args.sr_port, args.sr_user, DEFAULT_DB,
                   args.mysql_bin, version, ansi)
    sr.wait_ready()
    http_port = args.sr_http_port or fe_http_port(sr, 8030)
    if args.skip_load:
        ensure_data_loaded(sr, work_dir, http_port, args.sr_user)
    else:
        load_data(sr, work_dir, http_port, args.sr_user)

    sr_results_path = results_dir / sr_result_name(version, ansi)
    sr_results = execute_sr_probes(sr, groups, sr_results_path)
    schema_checks = execute_schema_checks(sr, groups)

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
        "starrocks": str(sr_results_path),
        "summary": str(summary_md),
    }
    results_json.write_text(
        json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    write_markdown(report, policies, summary_md)

    print_matrix(report, policies)
    any_failure = print_failures(report, policies)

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
                        sr_results.get(failure["probe"])),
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
