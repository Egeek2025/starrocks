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
