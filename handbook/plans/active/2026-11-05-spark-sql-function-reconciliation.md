# Phase 2 function semantics reconciliation

- Status: active
- Last Updated: 2026-11-07

Source: `func_mapping.csv` in the design branch `docs/spark-sql-compat-design`
(`handbook/plans/active/2026-11-05-spark-sql-compat/func_mapping.csv`, 479 Spark 3.5.2 functions/operators), the
Spark function adapter in
`fe/fe-core/src/main/java/com/starrocks/connector/parser/spark/function/`, `gensrc/script/functions.py`, the StarRocks
BE sources, and empirical results from Spark 3.5.2 (`/opt/cluster/spark/oss-3.5.2`, `spark-sql --master 'local[1]'`).

Governing rule: StarRocks capabilities are the boundary. A function is rewritten onto an existing StarRocks function
when that is cheap and exact, rejected with a reason when the result would silently differ, and accepted with
StarRocks semantics only when the remaining difference is recorded here and pinned by a test.

## Classification of the 479 rows

| class | total | handled by adapter | rejected (catalog) | query builder (generator) | accepted fall-through | excluded from the function guard |
|---|---|---|---|---|---|---|
| A | 145 | 8 | 0 | 0 | 127 | 10 |
| B | 95 | 61 | 13 | 0 | 10 | 11 |
| C | 68 | 46 | 0 | 4 | 6 | 12 |
| D | 164 | 35 | 115 | 4 | 0 | 10 |
| E | 7 | 4 | 3 | 0 | 0 | 0 |

"Handled" means a `register`/`alias` rule in the parse-time transformer or a `case` branch in the analysis-time
`SparkFunctionRewriter`. "Rejected" means `SparkFunctionCatalog` (class D/E generated from the CSV, class B from
`EXTRA`). "Excluded" means an operator, a cast, or a symbol (`+ - * / = > >= < <= || cast`); these are accepted and
documented, not rewritten, because the project rules forbid changing arithmetic/cast behavior.

The 34 class-B rows that are **not** handled by an adapter rule (the "fall-throughs", the focus of this phase) split
into 13 rejections, 10 accepted-and-pinned rows, and 11 excluded operator/cast/symbol rows. The 61 handled class-B
rows are listed in section 3.

Known fall-throughs outside class B, not changed by this phase (recorded for completeness): class C `div`,
`date_part`, `datepart`, `json_object_keys`, `listagg`, `string_agg`; class E `collation`, `collations` are actually
catalogued, and D/E non-function rows are handled by the generator lists.

## 1. Class B fall-throughs: rejected with a reason

These are in `EXTRA` in `tools/spark-compat/gen_function_catalog.py` and in the generated
`SparkFunctionCatalog.java`. Each difference was observed on Spark 3.5.2 and checked against the StarRocks BE
implementation; a rewrite would not be exact.

| function | CSV strategy | observed difference | disposition |
|---|---|---|---|
| `initcap` | test | Spark `initcap('a-b c_d  eF')` = `A-b C_d  Ef` (capitalizes only after whitespace, lowercases after `-`/`_`). StarRocks `StringFunctions::initcap` capitalizes after any non-alphanumeric: `A-B C_D  EF`. | reject |
| `arrays_overlap` | test | Spark returns NULL when there is no common non-NULL element and either array has a NULL (`arrays_overlap(array(1,null),array(2))` = NULL; `array(null),array(1)` = NULL; `array(),array(null)` = false; `array(null),array(null)` = NULL). StarRocks returns false in those NULL cases. | reject |
| `arrays_zip` | test | Spark struct field names are `0`, `1`, ...; StarRocks names them `col1`, `col2`, ... (`ArrayFunctions::arrays_zip`). Values/padding agree, field names do not. | reject |
| `get_json_object` | test against Spark corpus; fall back to `json_query` | Spark returns object/array values as compact JSON (`{"b":1}`, `[1,2]`). StarRocks casts the JSON value with `singleLinePrettyPrint=true` and returns `{"b": 1}` / `[1, 2]`, so string equality and downstream parsing differ. Path subset also differs (`$['a']` unsupported in Spark 3.5.2). | reject |
| `hash` | new BE fn | Murmur3 seed 42, different type rules; already rejected before this phase. | reject |
| `xxhash64` | new BE fn | seed 42/type rules differ; already rejected. | reject |
| `aes_encrypt` / `aes_decrypt` | BE/UDF | StarRocks defaults to AES-128-ECB, Spark to AES-GCM; already rejected. | reject |
| `bitmap_count` | incompatible formats | Spark bitmap vs StarRocks BITMAP; already rejected. | reject |
| `approx_top_k`, `parse_json`, `variant_get`, `to_json` | mapping | Spark struct/VARIANT concepts; already rejected. | reject |

`rand(seed)` / `random(seed)` were considered for this bucket but are **rewritten** (section 2): the arity check is
local and the unseeded form is compatible, so only the seeded form is rejected, with the reason "StarRocks seeds its
own random generator, so the seeded sequence does not match Spark". (StarRocks `rand_seed` does seed its own
`std::mt19937`; it is not an ignored argument, it is a different generator from Spark's.)

## 2. Class B fall-throughs: rewritten

All of these are parse-time rules in the Spark function adapter (they run only for Spark-dialect statements; see
section 5). Tests are in `SparkFunctionSemanticsTest`.

| function | Spark 3.5.2 behavior | rewrite | notes |
|---|---|---|---|
| `rand(seed)`, `random(seed)` | seeded sequence is deterministic and repeatable (`rand(42)` = `random(42)`) | 0 args: unchanged; 1+ args: reject with a clear reason | keeps `rand()`/`random()` working |
| `count(a, b, ...)` | counts rows where every argument is non-NULL: `count(1,null)` = 0, `count(1,2)` = 1 | `count(if(a is not null and b is not null, 1, null))` | `count(a)` and `count(distinct ...)` unchanged |
| `array_contains(arr, v)` | NULL array or NULL `v` -> NULL; value not found and array contains NULL -> NULL; found -> true; else false | `CASE WHEN arr IS NULL OR v IS NULL THEN NULL WHEN array_contains(arr, v) THEN TRUE WHEN array_length(array_filter(arr, x -> x IS NULL)) > 0 THEN NULL ELSE FALSE END` | exact; uses the existing `nulls()` lambda helper |
| `array_position(arr, v)` | NULL search value -> NULL (0 when absent); 1-based when found | `if(v IS NULL, NULL, array_position(arr, v))` | exact |
| `split_part(s, delim, part)` | NULL in any argument -> NULL; part 0 is an error; empty delimiter -> `''`; otherwise literal delimiter, negative part from the end | `if(s IS NULL OR delim IS NULL OR part IS NULL, NULL, split_part(s, delim, part))`; reject a constant part 0 and a constant empty delimiter | non-constant part 0/empty delimiter still fall through (recorded below) |
| `lpad(s, len[, pad])` | `pad` defaults to a space; negative `len` -> `''`; `len` 0 -> `''`; pad truncated/repeated | `if(len < 0, '', lpad(s, len, pad_or_space))` | StarRocks has only the 3-argument signature |
| `rpad(s, len[, pad])` | mirror of `lpad` | `if(len < 0, '', rpad(s, len, pad_or_space))` | same |
| `to_binary(s, fmt)` | formats `hex`, `utf-8`, `utf8`, `base64` accepted case-insensitively; other formats are an analysis error | map `hex`->`hex`, `utf-8`/`utf8`->`utf8`, `base64`->`encode64`; reject a non-constant format and any other constant format | StarRocks treats unknown formats as hex, so the explicit rejection is required |

## 3. Class B rows already handled (61)

New in this phase (9): `rand`, `random`, `count`, `lpad`, `rpad`, `split_part`, `to_binary`, `array_contains`,
`array_position`.

Already handled by the adapter before this phase (52): `greatest`, `least`, `ceil`, `ceiling`, `floor`, `round`,
`str_to_map`, `approx_count_distinct`, `first`, `first_value`, `last`, `last_value`, `percentile_approx`, `stddev`,
`std`, `variance`, `collect_list`, `array_agg`, `collect_set`, `char`, `decode`, `length`, `ltrim`, `regexp_extract`,
`regexp_extract_all`, `regexp_replace`, `replace`, `rtrim`, `split`, `substr`, `substring`, `trim`, `parse_url`,
`add_months`, `date_add`, `dateadd`, `date_format`, `date_sub`, `from_unixtime`, `next_day`, `to_date`, `to_timestamp`,
`trunc`, `date_trunc`, `unix_timestamp`, `array_sort`, `element_at`, `size`, `slice`, `sort_array`, `concat`.

## 4. Class B accepted-and-pinned (10)

These fall through to the StarRocks function of the same name. The remaining difference is intentional and pinned by
`SparkFunctionSemanticsTest.testAcceptedFunctionsKeepStarRocksSemantics`.

| function | remaining difference | evidence |
|---|---|---|
| `hex` | none for the common inputs: integer -> uppercase hex (`hex(255)` = `FF`, `hex(-1)` = `FFFFFFFFFFFFFFFF`), string -> uppercase bytes (`hex('abc')` = `616263`), binary -> `hex(X'0102AB')` = `0102AB`; StarRocks uses uppercase and raw bytes too | Spark 3.5.2 + `MathFunctions::hex_int`/`hex_string` |
| `sum` | integer sum is BIGINT in both; DECIMAL precision/scale and overflow rules differ | accepted with the arithmetic operators; changing decimal behavior is out of scope |
| `array_intersect` | both return distinct common elements and keep NULL; StarRocks order is not the first-array order (`array_intersect(array(3,1,2),array(2,3,1))` = `[3,1,2]` in Spark), and Spark does not define the order | BE `ArrayFunctions::array_intersect`; pinned only as "accepted" |
| `last_day` | both return the last day of the month as DATE (`last_day('2024-02-15')` = `2024-02-29`) | Spark 3.5.2 + `TimeFunctions::last_day` |
| `weekofyear` | both use ISO-8601 weeks (`weekofyear('2023-01-01')` = 52, `2024-01-01` = 1) | Spark 3.5.2 + `date::get_week_of_year` |
| `version` | returns the StarRocks version string, not the Spark one; documented dialect behavior | product decision |
| `current_timestamp` | StarRocks DATETIME has second precision, Spark TIMESTAMP microsecond precision (`2026-11-07 15:59:17.869637`) | documented; timestamp behavior is out of scope |
| `extract` | the Spark AST builder maps EXTRACT to year()/dayofweek()/...; the supported fields agree with Spark (`2024-05-06` -> year 2024, dayofweek 2), and a field it cannot map (for example `dow`) is rejected loudly | parser, not the function adapter |
| `like` | parser predicate; default escape is a backslash in both | parser, not the function adapter |
| `percentile_cont`, `percentile_disc` | Spark's ordered-set `WITHIN GROUP (ORDER BY ...)` syntax is not in the StarRocks grammar, so it fails to parse loudly instead of running with a different result | parser |

## 5. Parse-time vs analysis-time

`SparkFunctionCallTranslator.translate` runs at parse time and calls the new rules only for Spark-dialect statements
(`SparkExprBuilder`), because all statements of a Spark-dialect session go through the Spark translator. Calls it does
not cover are marked with `setSparkDialect(true)`. `ExpressionAnalyzer` invokes `SparkFunctionRewriter.rewriteInPlace`
only for nodes with that flag. The new rules are parse-time (they need only names, arity and constant arguments); the
existing type-aware rewrites (`size`, `length`, `round`, `concat`, `first/last`, `sequence`) stay analysis-time. No
behavior is changed for the MySQL/StarRocks dialect.

## 6. Generator guard

`tools/spark-compat/gen_function_catalog.py` now:

* has an explicit `ACCEPTED_FALLTHROUGH` map (name -> reason) for the 11 class-B names that are accepted unchanged;
* fails generation when a class-B name is neither implemented by an adapter rule nor in `EXTRA`, nor in
  `ACCEPTED_FALLTHROUGH` (before writing any output);
* recognizes `case "name":` switch branches of `SparkFunctionRewriter` and `new String[] { ... }` groups (space
  optional) when computing the implemented set, so a function already handled by the rewriter/alias groups is not
  falsely reported as an unhandled class-B function;
* regenerated `SparkFunctionCatalog.java`; the only output change is the four new rejections (`arrays_overlap`,
  `arrays_zip`, `get_json_object`, `initcap`). The output is idempotent.

## 7. Product decisions / unresolved

1. `get_json_object` is rejected wholesale, although scalar extraction (`$.a` -> `x`) would match. Allowing it
   requires either a path/type analysis or a compact-JSON output mode in the BE; both are product decisions.
2. `array_intersect` is accepted with a different element order (Spark does not define the order). If callers compare
   arrays textually a rejection or a first-array-order rewrite (BE work) is needed.
3. `initcap`, `arrays_overlap` and `arrays_zip` are rejected although rewrites are conceivable; they are not cheap and
   exact on the current function set (word boundary/charset, NULL/empty rules, struct field names).
4. Decimal arithmetic, `sum(DECIMAL)` and `cast` remain accepted-and-documented; the task forbids changing
   decimal/cast behavior. Operators `+ - * / = > >= < <=` and `||` are class B but are excluded from this rewrite
   phase and documented here.
5. `split_part` with a non-constant part number 0 or a non-constant empty delimiter still falls through; Spark makes
   the former an analysis error only for literals, and the latter needs the runtime value. If the runtime value is 0
   or the delimiter is empty, StarRocks' behavior still differs; recording this as a known limitation.
