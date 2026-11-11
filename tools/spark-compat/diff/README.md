# Spark SQL dialect differential acceptance harness

This directory compares the StarRocks Spark SQL dialect (`SET sql_dialect='spark'`)
against a real **Apache Spark 3.5.2** and reports, per probe and per parser
policy, whether StarRocks matches Spark.

Two policies are always evaluated separately:

| policy | Spark setting | meaning |
|---|---|---|
| `LEGACY` | `spark.sql.legacy.timeParserPolicy=LEGACY` | the production baseline StarRocks targets |
| `CORRECTED` | `spark.sql.legacy.timeParserPolicy=CORRECTED` | the Spark 3.5.2 default |

A probe passes only when StarRocks matches Spark **under the policy being
compared**. The same probe can therefore pass under `LEGACY` and be
allowlisted under `CORRECTED` (or vice versa).

The harness never builds or restarts StarRocks, never edits FE/BE sources, and
never touches an existing database other than the dedicated `spark_diff`
database it creates.

## Layout

```
tools/spark-compat/diff/
  README.md               this file
  pom.xml                 Spark 3.5.2 dependency-only project (offline classpath)
  src/SparkDiff.java      Spark runner; one JSON line per probe
  gen_data.py             deterministic dataset (JSON for Spark, TSV for StarRocks)
  probes/                 one file per group; lines are "tag ||| SQL"
  probes/gen_matrix.py    generator for the date letter x count matrices
  run.py                  orchestrator, comparison, reporting
  allowlist.csv           expected differences and their recorded side values
  work/                   generated data, compiled classes, classpath (gitignored)
  results/                results.json, summary.md, raw spark/starrocks output
```

## Requirements

* StarRocks FE reachable at `127.0.0.1:9030` (user `root`, no password) and a
  live BE. The stream load uses the FE HTTP port discovered from
  `SHOW FRONTENDS` and falls back to the BE webservice port `8040`.
* `mysql` client, `curl`, Python 3, JDK 17 (`java`, `javac`).
* Maven and a populated offline repository (default
  `/usr/local/devstack/maven/repository`). Maven 3.8.6 is preferred because it
  supports `-llr` (legacy local repo); 3.9 works when the repository metadata
  is complete. Override with `SPARKDIFF_MVN` and `SPARKDIFF_MAVEN_REPO`.
* About 1.5 minutes for a full two-policy run after the first Spark classpath
  resolution and warm-up.

The harness uses Maven only for Spark dependency resolution. It does not run
any StarRocks build.

## Running

```bash
cd tools/spark-compat/diff
python3 run.py                       # both policies, all groups
python3 run.py --policies LEGACY     # one policy
python3 run.py --only aggregates,datetime
python3 run.py --skip-load           # reuse the spark_diff tables
python3 run.py --sr-host 127.0.0.1 --sr-port 9030
```

Useful environment variables: `SPARKDIFF_MVN`, `SPARKDIFF_MAVEN_REPO`.

The run always:

1. regenerates the deterministic dataset with `gen_data.py`;
2. creates `spark_diff`, drops/recreates `diff_t` and `diff_d38`, and
   stream-loads the TSV files with `PUT` (`_stream_load` is a PUT handler);
3. runs all probes on StarRocks with
   `enable_profile=false`, `sql_dialect='spark'`, `time_zone='Asia/Shanghai'`;
4. resolves the Spark classpath offline, compiles `SparkDiff.java` if needed,
   and runs it once per policy (`local[2]`, same timezone, `ansi=false`);
5. compares, prints the per-group PASS/FAIL matrix and every non-allowlisted
   difference, writes `results/results.json` and `results/summary.md`.

Exit code is `0` only when every non-info probe passes or is allowlisted.
An allowlist entry is accepted only while both sides still produce the values
recorded in it; drifted values and entries whose probes no longer differ are
failures (see [Allowlist](#allowlist)). `--update-allowlist` appends newly
seen differences with a `TODO` reason and their measured values, and exits
`0`; those entries are **not** silently trusted and must be reviewed.

StarRocks connections are retried up to five times over about two minutes, so
a concurrent FE restart does not fail the harness.

## Probe format and coverage

`probes/*.sql` contains one probe per line:

```
tag ||| SELECT ...
```

`#` comments are ignored. Tags are globally unique. Groups and their intent:

* `strings`, `conditional`, `regexp` — aligned FE functions and pass-through
  functions, values across the dataset, NULL inputs, empty strings, unicode,
  `sort_array`/`array_sort`, and the single- and multi-array `concat_ws` forms.
* `cast` — string to int/bigint/decimal/double/date/timestamp, numeric casts,
  overflow, invalid values, NaN/Infinity strings, ansi=false.
* `aggregates` — sum/avg on DECIMAL and DOUBLE, variance/stddev families,
  median/percentile/percentile_approx, grouping sets, grouped/ungrouped,
  two-phase, empty, all-NULL, DECIMAL(38,0) overflow, and result schemas via
  `schema_*` probes (`CREATE VIEW ... AS <query>; DESC` on StarRocks, Spark
  catalog schema on the Spark side).
* `collect` — collect_list/collect_set NULL handling and ordering; the
  comparator compares the `collect` group as a multiset.
* `math` — sqrt/NaN/Infinity arithmetic, trig, log family, ceil/floor on
  DECIMAL and DOUBLE, rounding, schemas.
* `window` — lag/lead, defaults, ranks, window sums, first_value.
* `complex` — named_struct, explode/posexplode, slice, split_part, locate,
  substring_index.
* `datetime` — date_format/to_date/to_timestamp/unix_timestamp/from_unixtime,
  date arithmetic, trunc/date_trunc/date_diff, months_between, format
  families, and explicit y-run counts.
* `date_format_matrix`, `date_parse_matrix` — every letter in
  `G y M L d D E e c w W F a h H k K m s S Q q z Z X O u Y` at counts 1..6,
  over five edge timestamps; generated by `probes/gen_matrix.py`.
* `json` — aligned get_json_object/json_tuple forms.
* `reject` — every `disposition=reject` function. Valid Spark calls document
  that StarRocks rejects them; invalid-argument calls check error parity.
* `accept_documented` — get_json_object, abs, json_tuple, version.
* `errors` — analysis/runtime errors that must occur on both engines,
  including pmod operands Spark rejects (BOOLEAN, DATE, BINARY).
* `environment` — user/current_user/session_user, current_database,
  current_date and rand. Values that carry the engine's identity (the login
  user, the catalog database) are checked for resolution only; the
  deterministic properties (non-NULL, date equality, rand range) are compared.
* `sr_only` — queries with no Spark 3.5.2 equivalent (`date_delta`, Oracle
  form of `decode`). They run on StarRocks only and are reported as info.

The dataset (`gen_data.py`, seed 20261110) has 1028 rows: 28 edge rows (NULLs,
empty string, unicode, min/max DECIMAL(18,4), `1e308`, `5e-324`, leap day,
1970 and 2037 timestamps, year 0999, negative/zero values, duplicate grouping
keys) plus 1000 bulk rows, and 11 rows in `diff_d38` for DECIMAL(38,0)
overflow tests. JSON is used for Spark because Spark's CSV reader maps an empty
field to NULL; the TSV uses `\N` for NULL and the generator rejects tabs,
newlines and backslashes in values.

## Comparison rules

* NULL is equal only to NULL.
* `DECIMAL` is compared exactly as `decimal.Decimal` (the raw text is
  preserved; unquoted JSON numbers are parsed with `parse_float=str`).
* `DOUBLE`/`FLOAT`: NaN equals NaN, Infinity equals Infinity, otherwise a
  relative tolerance of `1e-9` (`1e-7` for the `aggregates`/`window` groups,
  because two-phase summation order is not fixed). A relative epsilon prevents
  large finite values from being compared as equal for trivial reasons.
* Timestamps/dates are canonicalized to `yyyy-MM-dd HH:mm:ss.SSSSSS` /
  `yyyy-MM-dd`; both engines use `Asia/Shanghai`.
* Arrays and structs are compared element-wise; the `collect` group is a
  multiset.
* Probes that error on both engines count as `e` (error parity), not as
  failures. Probes that error on one engine only are differences.

`SparkDiff` formats doubles with `NaN`/`Infinity`/`-Infinity` tokens and
decimals with `toPlainString`, and emits timestamps from `LocalDateTime`, so
the comparison does not depend on JVM `Date`/`Timestamp` locale formatting.

## Allowlist

`allowlist.csv` has the columns

```
probe,policy,side,reason,spark_expected,sr_expected
```

`probe` is a tag; `policy` is `LEGACY`, `CORRECTED`, or `*`; `side` is `sr`,
`spark`, or `*`. Matching supports shell globs on `probe`. A difference is
accepted only when an entry with the same probe, policy and side exists, and
the reason is printed in `results/summary.md`. Anything else is a failure.

The last two columns pin the observed result of **both** sides: the Spark
result (rows plus the Spark schema) and the StarRocks result (rows, or the
error text for a rejected call), each as a JSON object. For a `schema_*`
probe the two columns hold the compared types instead. An entry is accepted
only while the live results equal the recorded values. This makes the
allowlist an assertion, not a mute button:

* a probe that matches an entry whose `spark_expected`/`sr_expected` no longer
  match the live result **fails** with a drift report;
* a probe that matches an entry but now produces identical results on both
  sides (or differs on the other side, or now errors on both sides) **fails**
  as a stale entry, so the entry must be removed;
* an entry with an empty expected column **fails** when it matches.

Run `python3 -m unittest test_allowlist -v` to exercise the strictness logic
itself. `--update-allowlist` appends new differences together with their
measured values; it never rewrites the values of an existing entry, so a
deployment that changes a side's output surfaces as drift for review rather
than being absorbed automatically.

Entries are seeded only with differences that were actually observed and
classified:

* **LEGACY date-pattern gaps** — Spark `LEGACY` uses the hybrid
  Julian/Gregorian calendar while StarRocks uses the proleptic Gregorian
  calendar, so dates around the 1582-10-15 cutover differ in `E`/`u`/`w`/`W`/
  `F`/`D` (for example 1582-10-15 is `w` 40 and `D` 278 in Spark but 42 and
  288 in StarRocks); historical `Asia/Shanghai` offsets (`LMT`, `+0805`) and
  long zone names (`z` of 4+, `ZZZZ` in CORRECTED) are rendered differently.
* **CORRECTED-only differences** — StarRocks implements LEGACY
  SimpleDateFormat semantics. Therefore `S` is a millisecond count, week-based
  letters (`Y W w u e c`) and `Q q O` are rejected where LEGACY rejects them,
  and over-long styles are accepted where LEGACY accepts them. These are
  allowlisted solely under `CORRECTED` with the reason "StarRocks implements
  LEGACY date-pattern semantics; CORRECTED is the Spark default policy".
  They are not allowed under `LEGACY`.
* **Native gaps outside the spark_* rewrite** — `cast('NaN'/'Infinity' AS
  DOUBLE)` returns NULL, `concat_ws` with a NULL array returns NULL, DECIMAL
  division has scale 10 instead of 14, DECIMAL/DOUBLE to integer overflow
  returns NULL instead of wrapping/saturating, year-only strings cast to
  dates, `pmod` sign, pre-1970 `unix_timestamp`, NULL input to `explode`,
  ASCII-only `upper`/`lower`, `abs(INT_MIN)` wrap, and JSON re-serialization
  whitespace. These are real gaps to fix later, not harness regressions.
  DOUBLE overflow itself (single-stage and two-phase) matches Spark and is
  covered by `agg_double_overflow`; only summation order differs, which the
  aggregate tolerance accounts for.
* **Reject list and accepted-documented functions** — the five reject
  functions are intentionally unsupported (valid Spark calls differ, invalid
  calls have error parity); `get_json_object`, `json_tuple`, `abs` and
  `version()` differences are documented/accepted.

Do not add a broad glob to silence a failure. Prefer the exact tag, and state
a reason that explains the semantics, not just "expected".

## Coverage boundaries

* `date_delta` (the `gl_date_delta` external-contract alias) and Oracle
  `decode` have no Spark 3.5.2 counterpart; they are SR-only informational
  probes. Spark's binary `decode` is intentionally rejected by the dialect.
* `decode` is covered on both sides: the Oracle
  `decode(expr, search, result, ...)` form is SR-only (Spark 3.5.2 has no such
  form), while the differential `decode_spark_form` probe shows that the
  dialect explicitly rejects Spark's `decode(binary, charset)` form.
* `external_contract` and `pending_audit` functions from
  `golden/function_status.csv` are out of scope.
* Table functions are covered only through the aligned `explode`/
  `posexplode` probes; other table functions are out of scope.
* `DATETIME` is not Spark syntax. Queries using `cast(... AS DATETIME)` fall
  back to the StarRocks parser and do not get the Spark pattern rewrite; probes
  use `timestamp`/strings instead. This is why the y-run checks use
  `cast(... AS TIMESTAMP)` or column values.
* The concurrent FE fix for y-run formatting was verified through the Spark
  parser path (`date_format('2024-02-29 13:45:56','yyyyy')` → `02024`,
  `'yyy'` of 0999 → `999`); all y-count probes pass under `LEGACY`.

## Risks and limitations

* The FE/BE under test is a live development build and may be restarted by
  other work. Connections and stream loads retry, but results from different
  runs can legitimately move while a fix is in flight.
* The allowlist is scoped to the exact observed tags. Adding probes or
  changing the dataset can surface new differences, which is intentional.
* `--update-allowlist` writes `TODO` reasons. A run that used it is not a
  clean acceptance run until every TODO has been reviewed.
* Double aggregate sums are order-sensitive; the `aggregates`/`window`
  tolerance is looser than the rest of the harness. The deterministic
  `agg_double_overflow` probe pins the overflow behavior separately.
* Stream load requires `PUT`; using `POST` returns 501/404. The harness uses
  the discovered FE HTTP port and falls back to BE `8040`.
