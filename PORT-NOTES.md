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

The C++ native implementation is intentionally not part of this branch: no `be/src/exprs/glbk_*`,
no `gensrc/script/functions.py` registration, no `test/sql/test_glbk_functions`, and no
`contrib/glbk-hive-udf-compat/native/`. The e2e harness defaults to
`mirror.gcr.io/starrocks/allin1-ubuntu:4.1.7` and can be pointed at 4.0.17 with `SR_IMAGE`.
