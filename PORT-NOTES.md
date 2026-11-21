# Port notes: Spark SQL dialect on the 4.1 line

This branch ports the Spark SQL dialect from `main` (`feature/spark-sql-dialect`) to the
4.1 release line.

## Local build dependency

The 4.1 branch pins `<staros.version>4.1.6</staros.version>`, which is not present in the local
offline Maven repository used for verification. Local compilation and tests were therefore run with:

```
-Dstaros.version=4.3-rc1
```

The locally available 4.3-rc1 `staros` jars are an API superset of 4.1.6, so they compile the same
dialect code. This override is for local verification only; production CI keeps the pinned 4.1.6
version and is unaffected.

## Differences relative to the main implementation

- The dialect registry refactor (`SqlDialectRegistry`, `StarRocksDialect`, `TrinoDialect`) was not
  ported. `SqlParser.parse` keeps its inline Trino branch and gains a single `spark` branch that
  calls `SparkDialect.INSTANCE.parse(...)`.
- `SqlParser.parseWithStarRocksDialect` was made public so `DialectDowngradePolicy` can call it.
- `MERGE INTO` is not ported: the 4.1 line has no `MergeIntoStmt`/`MergeWhen*` AST. The Spark
  parser recognizes the syntax but rejects it with an explicit unsupported error. `UPDATE` and
  `DELETE` are ported unchanged.
- The 4.1 line has no `QueryWarning` class, no `ConnectContext` warning buffer, and no
  `SHOW WARNINGS` statement. Notices that `main` attaches to a statement (ignored `spark.*`
  configuration keys, `ADD JAR` / `ADD FILE` / `LIST JAR`) are logged through Log4j instead. The
  tests assert the statements' `getNotices()` list rather than query warnings.
- The 4.1 AST has fewer constructor parameters than `main`. The copied Spark builders were adapted
  to the 4.1 signatures:
  - `CTERelation` has no `CTEMaterializationHint`; the hint Spark would derive is not represented.
  - `CreateViewStmt` has no `securityExplicit` parameter; the Spark builder passes the security
    value directly.
  - `AnalyticExpr` has no skew column/value parameters; windows are built without them.
  - `NamedArgument` has no `NodePosition` parameter; named arguments are built without a position.
- `Config.enable_virtual_columns` does not exist on the 4.1 line, so the test base class does not
  disable it (it is disabled or absent by default).
- The 4.1 engine does not support `RANGE` window frames with offset boundaries (`RANGE BETWEEN 1
  PRECEDING AND 1 FOLLOWING`). The Spark dialect still translates them, and the analyzer rejects the
  statement with the existing `RANGE is only supported with both the lower and upper bounds
  UNBOUNDED...` message. On `main` these frames are supported, so the column-name test that asserted
  their output name was replaced by a test that pins the rejection.
- The 4.1 `QueryAnalyzer` only recognized the text form of a temporal clause. It now checks the
  translated `QueryPeriod` object too (`hasTemporalClause`), so `VERSION AS OF` / `TIMESTAMP AS OF`
  on a non-temporal table (and on a CTE or a view) is rejected as on `main`.

## UDF alignment module (Java and SQL UDF only)

`contrib/glbk-hive-udf-compat/` carries the glbk Hive date UDF alignment: the fixed-semantics
`gl_*` Java UDFs, the bug-compatible `gl_*_hive` set used during migration, and the 4.1+ SQL UDF
variant, together with their differential tests, sample corpora, e2e harness and benchmarks.
The module has 117 unit tests and builds a Java 8 (`release 8`) UDF jar, below the class version
the FE accepts.

The first port of this branch shipped the Java and SQL UDF forms only. The C++ native
implementations were added afterwards (see "Native builtins" below). The e2e harness defaults to
`mirror.gcr.io/starrocks/allin1-ubuntu:4.1.7` and can be pointed at 4.0.17 with `SR_IMAGE`.

## Native builtins (added 2026-11-08)

The six scalar glbk functions are also available as native builtins:
`be/src/exprs/glbk_date_core.{h,cpp}` (algorithm, standard library only),
`be/src/exprs/glbk_functions.{h,cpp}` (column/NULL/constant-argument binding), registered in
`gensrc/script/functions.py` with fn_ids `400001-400006` and a `GlbkFunctions` module in
`gen_functions.py` / `Makefile` / `EXPR_FILES`.

- They need **no registration**: the FE builds them from `functions.py`, the BE links them.
- Builtins are resolved before UDFs, so a same-named `gl_*` Java UDF is shadowed; drop the UDFs
  before shipping the builtins.
- `gl_now` stays a Java UDF (it depends on the BE JVM time zone).
- `contrib/glbk-hive-udf-compat/native/` (the Java-oracle differential suite) is included; a
  QUICK run matched 227,588 cases with 0 mismatches.

**Measured on the self-built 4.1 package, 1,048,576 rows, min of 3 runs after a warm-up:**

| function | native builtin | Java UDF (`_java` alias) | speed-up |
|---|---|---|---|
| `gl_date_format(d,'yyyyMMdd')` | 0.064 s | 0.769 s | **18.9x** |
| `gl_date_delta(d,'d=+1')` | 0.111 s | 0.945 s | **10.8x** |
| `gl_date_diff(d,'20100101','day')` | 0.107 s | 0.544 s | **6.4x** |

The scan-only baseline (`count(d)`) is 0.025 s.

**Verification:** the native builtins pass `be/test/exprs/glbk_functions_test.cpp`
(`GlbkFunctionsTest` 11/11) and `test/sql/test_glbk_functions` (7 tests, OK). The BE unit test
needed two 4.1 adaptations in the test source (the main-line include `base/testutil/assert.h`
became `testutil/assert.h`, and `types/type_descriptor.h` became `runtime/types.h` for
`TypeDescriptor`). In this sandbox the full `starrocks_test` binary could not be linked because
several unrelated test objects were truncated during a disk-full build; the suite was therefore
linked into a reduced binary (only `test_main.cpp.o`, `glbk_functions_test.cpp.o` and
`build_version.cc.o` plus the library list of the standard link command), which needs
`JAVA_HOME`, `LD_LIBRARY_PATH` (thirdparty lib/lib64/jemalloc and the JVM server dir) and
`UDF_RUNTIME_DIR` at runtime. On CI the standard `run-be-ut.sh` path is expected to work.

**NULL arguments:** by default the FE folds a builtin call with a NULL constant argument to NULL
(`ScalarOperatorEvaluator.evaluate`), while a Java UDF receives the NULL because it is opaque.
The glbk functions validate their own parameters (a NULL offset is a no-op, a NULL
format/dtype/interval is a parameter error), so the six names were added to
`FunctionSet.notAlwaysNullResultWithNullParamFunctions`. With that, the native builtins match the
Java UDF on the complete `samples.csv` (214/214) and on `test/sql/test_glbk_functions`
(`python3 run.py -d sql/test_glbk_functions/R/test_glbk_functions -v`: 7 tests, OK).

## Spark collect aggregates (added 2026-11-09)

`spark_collect_list` / `spark_collect_set` reuse `ArrayAggAggregateFunctionV2` in
`be/src/exprs/agg/array_agg.h` with two extra template parameters: `SkipNull` drops NULL values
(empty and all-NULL groups produce `[]`) and `IsSet` adds the dedup that Spark's `collect_set`
implies. Three 4.1-specific points to keep in mind when porting further aggregates:

- **Function-level `DISTINCT` does not reach the BE.** The FE `is_distinct` flag on the analyzed
  function is not carried into the aggregate call context (`ctx->get_is_distinct()` stays false),
  so a dedup that is implicit in the function (as in `collect_set`) must be keyed off a template
  parameter or the function name, as `array_agg_distinct` does with a separate BE function.
- **`is_result_non_nullable()` changes the analyzer's result column.** `Analytor` builds a
  non-nullable output column for a window aggregate that declares it, while `result_column` passed
  to `get_values()` is still nullable; appending it as if it were an `ArrayColumn` reads the NULL
  mask as array data. Append the unwrapped data column when `dst` is non-nullable.
- **`[1,2,3]` is not Spark syntax.** The Spark parser rejects it, the statement falls back to the
  StarRocks parser under the existing downgrade policy, and a statement parsed that way does not
  pass through the Spark rewrite rules. Spark-dialect SQL and tests must use `array(1,2,3)`.

## Spark function alignment backend functions (added 2026-11-10)

Backend functions carry the Spark rules that a StarRocks expression cannot reproduce:
`spark_avg` / `spark_sum` (aggregates, `be/src/exprs/agg/spark_{avg,sum}.h`), the eight composite
math functions `spark_acosh` … `spark_hypot` (`be/src/exprs/math_functions.{h,cpp}`),
`spark_ceil` / `spark_floor`, `spark_split_part`, `spark_date_format` / `spark_to_date` /
`spark_to_timestamp` / `spark_unix_timestamp` / `spark_months_between`
(`be/src/exprs/spark_date_functions.{h,cpp}`) and `spark_to_char`
(`be/src/exprs/spark_number_format_functions.{h,cpp}`). The FE maps the Spark name
to the backend function in the parse-time or analysis-time rewrite, and the default dialect keeps
every original name.

Points that cost time when extending this set:

- **A new `*.inc` module needs three registrations.** `gen_functions.py` maps each function to an
  `.inc` file by matching the `fn` symbol against a hardcoded module list; an unknown module fails
  the generator (`KeyError: 'Unknown'`). Add the module name to that list, add the `.inc` to
  `GEN_FUNCTIONS_OUTPUT` in `gensrc/script/Makefile`, and `#include` the generated `.inc` at the
  bottom of the implementing `.cpp` (after the closing namespace brace).
- **A `DECIMAL128(-1,-1)` catalog signature resolves to the argument's own type only if the FE
  rebinds it.** The wildcard matches any DECIMAL width, but the resolved `Function` keeps the
  wildcard arguments, and the implicit cast rule then binds the argument to `DECIMAL(38,18)`.
  `spark_to_char` formats with the argument's own precision and scale, so
  `DecimalV3FunctionAnalyzer` copies the function and calls `setArgsType(argumentTypes)` (the same
  shape as `SPARK_CEIL_FLOOR_FUNCTIONS`).
- **`spark_avg` widens the argument in the FE, not the BE.** `rectifyAggregationFunction` widens a
  `DECIMAL(p,s)` input to `DECIMAL128(38,s)`, so the backend reads the original scale from
  `get_arg_type(0)->scale`, scales the sum by `10^(to-from)` and divides once, HALF_UP, at
  `min(s+4,38)`.
- **`spark_avg` / `spark_sum` implement Spark's DECIMAL overflow checks.** Spark's sum buffer is
  `DECIMAL(min(p+10,38), s)`; the buffer write nulls a sum that does not fit, so `sum` of two
  `DECIMAL(38,0)` values of `7.5e37` is NULL. Both aggregates check every add against
  `|sum| >= 10^min(p+10,38)` and against int128 overflow, set a sticky overflow flag, and carry the
  flag plus a row count through the two-phase boundary in the 25-byte state (`int128 sum + int64
  count + uint8 overflowed`), so a partial stage that overflowed cannot contribute its meaningless
  sum and an empty partial stage is distinguishable from a zero sum. `spark_avg` divides before
  scaling (`sum/count`, then `10^(result_scale-arg_scale)` with a checked multiply), rounds HALF_UP
  at `min(s+4,38)`, and returns NULL unless the quotient fits
  `DECIMAL(min(p+4,38), min(s+4,38))`; empty and all-NULL groups are NULL for both aggregates.
  Spark 3.5.2 agrees end to end after the production rebuild: `avg(DECIMAL(10,2))` is 0.166667 as
  `decimal(14,6)`; `avg` of one `9e37`, two `9e37` and two `7.5e37` is NULL; `avg` of two `1e30` is
  `1000000000000000000000000000000.0000`; `sum` of one `9e37` is
  `90000000000000000000000000000000000000` as `decimal(38,0)`, two `9e37` is NULL, and
  `10^38-1` is kept. The default dialect keeps StarRocks behavior: `avg(DECIMAL(10,2))` is
  0.16666667 as `decimal(38,8)` and DECIMAL `ceil` is still BIGINT.
- **`spark_months_between` needs an analysis-time guard for its third argument.** Spark's
  `roundOff` is BOOLEAN only (a numeric argument is `DATATYPE_MISMATCH`), but StarRocks casts any
  BASIC type to BOOLEAN implicitly, so the parse-time rule leaves the third argument uncast and
  `SparkFunctionRewriter.checkMonthsBetweenRoundOff` rejects a non-BOOLEAN, non-NULL type with
  Spark's message. The two arities are two `functions.py` entries (400046/400047) that share one
  C++ symbol. Java's `Math.round` used by Spark is `floor(x + 0.5)`, not "half away from zero", so
  a negative half rounds toward +Infinity; the implementation uses the same expression. Spark
  also truncates the microseconds through `MICROSECONDS.toSeconds`, so they never contribute to
  the fraction. The last-day rule is evaluated per argument: both days equal, or both at month
  end (February included), gives an integer result. Spark 3.5.2 agrees end to end after the
  production rebuild: `('2021-03-01','2021-01-02')` is 1.96774194, `roundOff=false` is
  1.967741935483871, `('2021-03-31','2021-01-31')` is 2.0, `('2021-03-31','2020-02-29')` is 13.0,
  `('2021-01-15','2020-12-31')` is 0.48387097, and a NULL in any argument is NULL. The default
  dialect still has no `months_between`.
- **A Spark `CAST` is not a `FunctionCallExpr`, so the cast rule needs a marker.** Spark's
  parse-time adapter sees the target type (and the ANSI flag) but not the source type, which is
  only known after analysis. A non-constant, non-`TRY_CAST` `CAST(x AS INT/BIGINT)` is therefore
  built as a throw-away call named `spark_cast_int_source` / `spark_cast_bigint_source` marked as
  a Spark node, and `SparkFunctionRewriter.rewriteCastSource` replaces the marker with
  `spark_string_to_int` / `spark_string_to_bigint` (or `_ansi` variants) once the source type is
  known; a non-string source becomes the identity `coalesce(source)`, so the enclosing `CAST`
  still runs and the source is evaluated once. The function call is an ordinary StarRocks AST
  node, so it survives in a view definition; the ANSI choice is baked in at analysis time and is
  not re-decided when the view is queried later. The backend parser (`spark_string_functions.cpp`)
  mirrors `UTF8String.toInt/toLong`: trim `0x00-0x20`/`0x7F`, one optional sign, one decimal
  separator with the fraction truncated toward zero, no scientific notation, and negative
  accumulation in a wider type so `INT_MIN` fits and overflow is detected (Spark 3.5.2 measured
  `'1.5'`=1, `'.5'`=0, `'1.'`=1, `'1e3'`=NULL, `'2147483648'`(INT)=NULL, `'9223372036854775808'`
  (BIGINT)=NULL, `'  -12.75\t'`=-12). Residual: `TINYINT`/`SMALLINT` targets and the implicit
  coercion the analyzer inserts (`'1.5' = 1`) still use StarRocks rules; `TRY_CAST` measured equal
  in both engines. Use `try_cast`, never `cast` in Spark, when writing the e2e probes.
- **The Spark alignment guard reads a checked-in Spark function name list.** The runtime check
  (`SparkFunctionAlignment`) needs to know which names Spark has, and the adapter registries
  cannot tell an unmentioned name, so `spark_3_5_2_function_names.txt` (424 names) moved from the
  test resources to `fe/fe-core/src/main/resources/spark/` and loads once. A name is rejected only
  when it is in that list, StarRocks resolves a builtin of the same name, and no disposition
  covers it; `spark_*` targets, names StarRocks does not have, and window/aggregate pass-through
  names short-circuit. The check runs on the parse-time `isSparkDialect()` marker, never on the
  session variable, so views stay safe. When moving the aligned sets out of
  `SparkFunctionDispositionTest`, keep the test's partition assertion: it prints
  `192 (spark_*: 29, rewrite: 57, reject: 9, equivalent: 88, accepted: 9)` and asserts the sum.
- **`build.sh --be` does not build `be_test`** (`-DMAKE_TEST=OFF`). Backend unit tests must be
  built in `be/ut_build_Release`, and a direct `make` there needs `source ./env.sh` first for the
  cmake reconfigure to find `STARROCKS_GCC_HOME`.
- **Use the `starrocks/dev-env-ubuntu:4.1.7` image for backend builds.** `:latest` carries protoc
  3.16, Python 3.12, fmt v10 and ninja, none of which match a `build_Release` / `ut_build_Release`
  cache created with 4.1.7 (protoc 3.14, Python 3.10, fmt v8, Unix Makefiles); the mismatch fails
  as a protoc version `#error` and a cmake generator error.
- **Never point two concurrent docker builds at one log file.** Two clients redirecting to the same
  path write at independent offsets and corrupt the log.
- **A build log that reports `fmt::v10` came from a different thirdparty than the 4.1.7 image.**
  The image installs fmt 8.1.1 at `/var/local/thirdparty`; a compile error in
  `fmt::v10::basic_format_context` therefore means the container saw another thirdparty (for
  example a mounted one). Check an existing object with `strings <obj> | grep -o 'fmt::v[0-9]*'`
  before deciding whether a build directory is reusable.
- **Running `starrocks_test` by hand needs the `run-be-ut.sh` environment.** Outside the script the
  binary fails with `libjvm.so` / `libjemalloc.so.2` missing or with
  `Invalid default value of config 'local_library_dir'`. The minimum is: export every `UPPER_CASE`
  setting of `conf/be_test.conf` (the values reference `$UDF_RUNTIME_DIR` and `$LOG_DIR`, so `eval`
  them), set `UDF_RUNTIME_DIR=$STARROCKS_HOME/lib/udf-runtime`, and put
  `$STARROCKS_THIRDPARTY/installed/{jemalloc/lib-shared,lib64,llvm/lib}`, the build dir's `.so`
  directories, and `$JAVA_HOME/lib{,/server}` on `LD_LIBRARY_PATH`.
- **Spark's `unix_timestamp` with a zone letter returns the instant, not a session-local value.**
  `unix_timestamp('1970-01-01 16:00:00 +0800', 'yyyy-MM-dd HH:mm:ss Z')` is `28800` and the same
  input at `+0000` is also `28800`, because Spark parses to an instant and then converts it back to
  epoch seconds; there is no second timezone shift. The parse family (`spark_to_date` /
  `spark_to_timestamp`) keeps the local wall-clock value instead.
- **`mvn test` deletes `fe-core/target` and the packaged jar.** `fe/fe-core/pom.xml` binds
  `maven-clean-plugin` to the `initialize` phase (`auto-clean`), so every lifecycle run wipes
  `target/` first. Any `mvn test` after `mvn package` removes `target/fe-core-4.1.jar`; package
  last, then copy the jar.
- **`database()` needs an explicit mapping in the Spark dialect.** StarRocks implements `database()` as an
  `InformationFunction`, not as a builtin, so the Spark grammar builds a plain `FunctionCallExpr` that the
  analyzer cannot resolve (`No matching function with signature: database()`). Every mysql client sends
  `SELECT DATABASE()` after `USE`, so a Spark session was dropped from the client's point of view. Spark 3.5
  has `current_database()` only, so `database()` is kept as a StarRocks-only name:
  `register("database", c -> c.size() == 0 ? new InformationFunction("DATABASE", c.pos()) : null)`.
- **A StarRocks type name in a Spark-dialect statement silently downgrades the whole statement.** The
  Spark parser rejects `DATETIME` (Spark has `TIMESTAMP`/`DATE`), and `DialectDowngradePolicy` re-parses
  the statement with the StarRocks parser, which does not apply the Spark function rules. Measured:
  `date_format(CAST('2026-12-29 10:00:00' AS TIMESTAMP), 'YYYY-ww')` is `2027-01` through
  `spark_date_format`, while the same call with `AS DATETIME` returns the pattern text through the
  native `date_format`. `SHOW FUNCTIONS` lists user defined functions only, so a builtin such as
  `spark_date_format` is visible through `EXPLAIN` and the query profile, not there.
- **`to_char` with a constant NULL format is a constant NULL.** `ColumnHelper::is_all_const` alone
  is not enough (the value argument is often a column), so the function short-circuits on a constant
  NULL format and returns `create_const_null_column(size)` without compiling a pattern; Spark treats
  the foldable NULL format as a NULL literal.
- **A Spark function name list must come from Spark itself.** The SQL corpus and the function mapping
  table mix in MySQL names that Spark 3.5.2 does not have (`dayname` and `monthname` do not resolve
  there), so the coverage test uses names generated by `SHOW FUNCTIONS` on the local Spark 3.5.2
  (420 function names, operators excluded), checked in at
  `fe/fe-core/src/test/resources/spark/spark_3_5_2_function_names.txt`.
  `SparkFunctionDispositionTest` intersects that list with the `FunctionSet` builtins: 192 shared
  names, each in exactly one of `spark_*` mapping (28), a parse or analysis rewrite (57), a catalog
  rejection (9), the proven equivalent list (88) or the documented accepted set (10). The accepted
  set holds only the differences the plan records instead of fixing (the measured D1 residue of
  `ln`/`log10`, the narrower Spark types of `sum`/`abs`, the pending probes of catalog 2.4 #24, the
  re-serialized `get_json_object` text and `version`), so a new shared name has to be classified
  explicitly.
  Several names that look shared are not builtins of this line: `to_char`, `to_varchar`,
  `to_timestamp`, `collect_list` and `collect_set` are Spark-only names, while `current_user`,
  `user`, `session_user`, `ilike`, `transform_keys` and `transform_values` are resolved without a
  `FunctionSet` entry.
- **`CAST('NaN' AS DOUBLE)` and `CAST('Infinity' AS DOUBLE)` are NULL in StarRocks.** Probing the
  NaN/Infinity differences with those casts reports a difference for functions that actually
  propagate non-finite values; use arithmetic (`1e308*10` is `inf`, `1e308*10 - 1e308*10` is `nan`)
  to produce the probe input. Re-measured that way, the D1 first level is 20 `spark_*` functions
  (fn_ids 400018-400037 in `gensrc/script/functions.py`, implementations without the exit checks in
  `be/src/exprs/math_functions.cpp`): `sqrt`, `asin`, `acos`, `sin`, `cos`, `tan`, `atan`, `sinh`,
  `cosh`, `tanh`, `cbrt`, `exp`, `pow`/`power`, `atan2`, `cot`, `log2`, two-argument `log`,
  `sign`/`signum`, and `ceil`/`floor` of a FLOAT/DOUBLE argument. The FE maps them only for a Spark
  dialect call (parse time for the unary/binary names, analysis time for `ceil`/`floor`, which
  depends on the argument type), so the default dialect keeps the StarRocks NULL behavior.
  `ln`/`log10` already agree and are not remapped. Tests: `VecMathFunctionsTest.Spark*` in
  `be/test/exprs/math_functions_test.cpp` and the FE disposition/alignment tests. Verified end to
  end after rebuilding the production BE and FE jars and restarting the cluster: the Spark dialect
  returns the Spark 3.5.2 boundary values, the default dialect returns the previous StarRocks values,
  and a view created in the default dialect keeps the native functions when queried from a Spark
  session. The composite Spark-only rewrites (`acosh`/`asinh`/`atanh`/`expm1`/`log1p`/`sec`/`csc`/
  `hypot`, fn_ids 400038-400045) are now implemented: the BE runs the Spark 3.5.2 formula
  (`be/src/exprs/math_functions.cpp`) and the FE maps them only in the Spark dialect
  (`SparkMathAggFunctions`), so the NaN/Infinity and domain-boundary results match Spark
  (`log1p(x <= -1)` is NULL). Tests: `VecMathFunctionsTest.Spark*` (including
  `SparkCompositeMathUsesTheSparkFormula`) and
  `SparkFunctionAlignmentTest.testCompositeMathFunctionsRunTheSparkFormula`. Verified end to end
  after the production rebuild: `EXPLAIN` shows `spark_acosh` … `spark_hypot`, and every case
  matches Spark 3.5.2 (`acosh(0.5)` is NaN, `asinh(-Inf)` is `-Inf`, `atanh(2)` is NaN,
  `expm1(1e-20)` is `1e-20`, `log1p(-2)` is NULL, `sec(NaN)` is NaN, `csc(0)` is `Inf`,
  `hypot(Inf,NaN)` is `Inf`). Feed non-finite inputs with `sqrt(-1)` / `exp(710)` / `-exp(710)`:
  `CAST('NaN' AS DOUBLE)` and `CAST('Infinity' AS DOUBLE)` are NULL in StarRocks, and the client
  prints the values as `nan` / `inf` where Spark prints `NaN` / `Infinity`. Still open: the `NaN`
  comparison/ordering/grouping semantics (D1 level 2).

## od runtime collector plugin (added 2026-11-21)

`contrib/od-runtime-collector/` is a StarRocks FE plugin for OneData (spec: onedata-platform
`.scratch/engine-run-metrics/spec.md` C1/C2, decisions D1177-D1206). It will carry the od execution entry
(a gRPC service, `proto/od/runtime/v1/od_exec.proto`, the single source of that protocol), runtime sampling and the
Kafka runtime events. Stage 12.0 is the skeleton: an `AuditPlugin` that loads and checks its configuration
(`od-runtime-collector.conf`, or the file named by `OD_RUNTIME_COLLECTOR_CONF`) and logs that it started; it takes no
event and opens no port yet.

- **The plugin does not change fe-core** (D1191). The EXECUTE AS EXTERNAL USER statement it uses comes from separate
  FE patches (next section), applied as their own commits. The module is not part of the FE reactor: its own `pom.xml` compiles against the
  jars of the FE it is installed into (`starrocks.fe.lib`, default `output/fe/lib` of this tree), as system-scope
  dependencies that are not packaged.
- gRPC (`grpc-netty-shaded`), protobuf, Guava and kafka-clients are bundled and relocated under
  `com.onedata.sr.collector.shaded` (D1180), because the plugin class loader asks the FE class loader first and the
  FE has its own versions of all of them. The JNI compression libraries of kafka-clients are not bundled (they cannot be
  relocated); the FE's copies are used.
- FE internals are read only through `FeInternals` (D1179), so that differences between 4.1.7 and this line stay in
  one class.
- Build, tests and installation go through the fixed entry `cycle.sh`: `plugin-deps`, `plugin-ut`, `plugin-revert`,
  `plugin-build <name>` (zip with `plugin.properties`, the default configuration and the shaded jar), and
  `plugin-install <name>` / `plugin-uninstall` (only after "同意安装 <name>"). The plugin is not installed while TPC-DS runs.
- The protocol registration `proto/od/runtime/v1/PROTOCOL` (version and sha256) must match the proto file and
  `OdExecProtocol`; a contract test checks it, and the Kyuubi copy registers the same values (D1190, D1192).

## EXECUTE AS EXTERNAL USER patches (added 2026-11-21)

The od execution entry impersonates with `EXECUTE AS EXTERNAL USER `u` WITH NO REVERT` only (C1, D1208); this line
carries the four FE patches that add that statement for directory users, so the plugin does not switch forms by FE
version. What the patches do is documented with them; this section records only where they come from and how they
are kept in step.

- **Source.** onedata-platform `deploy/dev/starrocks/patches/` (its `README.md` is authoritative, decisions D1151,
  D1152). The patches are the raw `git format-patch` output of the branch `feature/execute-as-external-4.1` in
  `~/workspaces/starrocks/sr-worktrees/exec-as-external`. They are applied here unchanged with `git am`, one commit
  each; nothing is edited by hand on this line.

  | Patch | sha256 |
  |---|---|
  | `0001-Enhancement-Support-EXECUTE-AS-EXTERNAL-USER-for-dir.patch` | `8f0ce9c081ff6c3c51185282f76ac059ccedd05663353724c8355e872c135ad7` |
  | `0002-Enhancement-EXECUTE-AS-EXTERNAL-USER-must-be-vouched.patch` | `18553f095da8cb6cf6d87a98fef39db55358b28f5d136c52c32261153d6c9b47` |
  | `0003-Enhancement-existsInDirectory-an-empty-reply-is-not-.patch` | `de86a521da0f6fa019e925e76b14792b71fbb701f60cb5ffe995676ca0fa950b` |
  | `0004-Enhancement-EXECUTE-AS-EXTERNAL-USER-exact-directory.patch` | `e6f79cf5aec8be2b1d31b99316a828677952299751b110e125a7eb9a28d99680` |

- **Relation to 4.1.7.** The patches are based on the StarRocks tag 4.1.7, the version of the development cluster
  images (where they are built into `fe-core`, `fe-parser` and `fe-grammar`). This line is not 4.1.7: the same four
  files are replayed onto it with `git am --3way`; they applied cleanly on `0dc9fc8bdf5`. The 4.1.7 set stays the
  single source: a change to a patch is made on the source branch, re-exported there and then replayed here, never
  edited in the commits of this line.
- **Replay** (when this line is rebased onto a new upstream, or when the 4.1.7 set changes):
  1. Check the four files against the sha256 above (or against the updated table of the platform `README.md`, then
     update this table too).
  2. `git am --3way 0001-*.patch 0002-*.patch 0003-*.patch 0004-*.patch` on top of this line; resolve conflicts with
     `git am --continue` only. If upstream already has an equivalent, drop that patch instead of forcing it, and note
     it here.
  3. Build and run the six test classes below through the fixed entry `cycle.sh`; all must pass. The counts are the
     4.1.7 baseline: a new upstream may add or remove cases, but no case may fail.

     | Test class | 4.1.7 baseline |
     |---|---|
     | `ExecuteAsStmtTest` | 10 |
     | `ExecuteAsExecutorTest` | 16 |
     | `LDAPMemberOfDirectoryTest` | 25 |
     | `LDAPAuthProviderTest` | 25 |
     | `PrivilegeCheckerTest` | 73 |
     | `SecurityIntegrationPermissionTest` | 17 |

  4. Then the plugin: `plugin-ut` and `plugin-build`, because the plugin compiles against `output/fe/lib` of this tree.
- **Clusters without a directory.** Patch 0002 is a directory guard: without an LDAP security integration every
  `EXECUTE AS EXTERNAL USER` is rejected and the session keeps its identity. The hpdev cluster has none, so there the
  od entry can only show the rejection; the K0 probe has a K0-only switch for the identity-independent samples
  (`od.k0.probe.run_as_service_user_for`, see the plugin configuration), which SR1 removes.
