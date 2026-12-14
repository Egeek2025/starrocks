# Spark dialect differential summary

Generated: 2026-12-14T23:48:20.806271+00:00
Spark version: 4.2, ansi: false
Probes: 1159

## Per-group matrix

| group | LEGACY | CORRECTED |
|---|---|---|
| accept_documented | PASS (pass 2, allow 3, both-error 0) | PASS (pass 2, allow 3, both-error 0) |
| aggregates | PASS (pass 52, allow 0, both-error 0) | PASS (pass 52, allow 0, both-error 0) |
| ansi_coercion | PASS (pass 63, allow 7, both-error 4) | PASS (pass 63, allow 7, both-error 4) |
| ansi_errors | PASS (pass 55, allow 1, both-error 3) | PASS (pass 55, allow 1, both-error 3) |
| ansi_short_circuit | PASS (pass 28, allow 0, both-error 0) | PASS (pass 28, allow 0, both-error 0) |
| b15_leftovers | PASS (pass 29, allow 1, both-error 14) | PASS (pass 29, allow 1, both-error 14) |
| b16_leftovers | PASS (pass 39, allow 6, both-error 18) | PASS (pass 39, allow 6, both-error 18) |
| cast | PASS (pass 23, allow 1, both-error 0) | PASS (pass 23, allow 1, both-error 0) |
| cast_bool_str | PASS (pass 2, allow 0, both-error 0) | PASS (pass 2, allow 0, both-error 0) |
| cast_num_str | PASS (pass 4, allow 0, both-error 0) | PASS (pass 4, allow 0, both-error 0) |
| collect | PASS (pass 8, allow 0, both-error 0) | PASS (pass 8, allow 0, both-error 0) |
| complex | PASS (pass 14, allow 2, both-error 0) | PASS (pass 14, allow 2, both-error 0) |
| conditional | PASS (pass 8, allow 0, both-error 0) | PASS (pass 8, allow 0, both-error 0) |
| date_format_matrix | PASS (pass 109, allow 26, both-error 33) | PASS (pass 46, allow 101, both-error 21) |
| date_parse_matrix | PASS (pass 135, allow 0, both-error 33) | PASS (pass 42, allow 97, both-error 29) |
| datetime | PASS (pass 58, allow 7, both-error 0) | PASS (pass 51, allow 14, both-error 0) |
| distinct | PASS (pass 14, allow 2, both-error 0) | PASS (pass 14, allow 2, both-error 0) |
| environment | PASS (pass 6, allow 0, both-error 0) | PASS (pass 6, allow 0, both-error 0) |
| errors | PASS (pass 0, allow 1, both-error 16) | PASS (pass 0, allow 1, both-error 16) |
| json | PASS (pass 2, allow 3, both-error 0) | PASS (pass 2, allow 3, both-error 0) |
| math | PASS (pass 30, allow 0, both-error 0) | PASS (pass 30, allow 0, both-error 0) |
| p0_functions | PASS (pass 47, allow 1, both-error 13) | PASS (pass 47, allow 1, both-error 13) |
| p1_functions | PASS (pass 25, allow 8, both-error 10) | PASS (pass 25, allow 8, both-error 10) |
| regexp | PASS (pass 10, allow 0, both-error 1) | PASS (pass 10, allow 0, both-error 1) |
| reject | PASS (pass 0, allow 2, both-error 2) | PASS (pass 0, allow 2, both-error 2) |
| sr_only | PASS (pass 0, allow 0, both-error 0, info 5) | PASS (pass 0, allow 0, both-error 0, info 5) |
| strings | PASS (pass 36, allow 0, both-error 1) | PASS (pass 36, allow 0, both-error 1) |
| v10_string_escapes | PASS (pass 36, allow 0, both-error 1) | PASS (pass 36, allow 0, both-error 1) |
| v42_bang | PASS (pass 2, allow 0, both-error 8) | PASS (pass 2, allow 0, both-error 8) |
| v42_cte | **FAIL** (pass 3, allow 0, both-error 3) | **FAIL** (pass 3, allow 0, both-error 3) |
| v42_date_arithmetic | PASS (pass 6, allow 4, both-error 8) | PASS (pass 6, allow 4, both-error 8) |
| v42_functions | PASS (pass 21, allow 0, both-error 1) | PASS (pass 21, allow 0, both-error 1) |
| v42_grouping_sets | PASS (pass 12, allow 1, both-error 1) | PASS (pass 12, allow 1, both-error 1) |
| v42_syntax | PASS (pass 11, allow 2, both-error 1) | PASS (pass 11, allow 2, both-error 1) |
| v42_timestamp_int | PASS (pass 8, allow 0, both-error 0) | PASS (pass 8, allow 0, both-error 0) |
| window | PASS (pass 5, allow 0, both-error 0) | PASS (pass 5, allow 0, both-error 0) |

## Schema checks

| probe | expected | actual | status |
|---|---|---|---|
| schema_approx_percentile_array | array<int> | array<int> | pass |
| schema_approx_percentile_date | date | date | pass |
| schema_approx_percentile_str | double | double | pass |
| schema_approx_percentile_ts | timestamp | timestamp | pass |
| schema_avg_dbl | double | double | pass |
| schema_avg_dec | decimal(22,8) | decimal(22,8) | pass |
| schema_ceil_dec | decimal(15,0) | decimal(15,0) | pass |
| schema_ceil_int | bigint | bigint | pass |
| schema_date_trunc | timestamp | timestamp | pass |
| schema_floor_dec | decimal(15,0) | decimal(15,0) | pass |
| schema_median | double | double | pass |
| schema_percentile | double | double | pass |
| schema_percentile_approx | int | int | pass |
| schema_percentile_approx_dec | decimal(18,4) | decimal(18,4) | pass |
| schema_pmod_dec | decimal(3,1) | decimal(3,1) | pass |
| schema_pmod_string | double | double | pass |
| schema_rand | double | double | pass |
| schema_sign | double | double | pass |
| schema_sum_dbl | double | double | pass |
| schema_sum_dec | decimal(28,4) | decimal(28,4) | pass |
| schema_trunc | date | date | pass |

## Non-allowlisted differences [LEGACY]

| probe | group | side | sample |
|---|---|---|---|
| v42_natural_join_case | v42_cte | allowlist | `{"problem": "allowlist entry no longer matches the recorded values (review the values and the code path that changed)", "entry": "NATURAL JOIN is not supported by the Spark dialect (3.5 gap, spec section 7.5); Spark returns joined rows (the Spark 4.2 result text differs from 3.5)", "drift": {"starrocks": {"expected": {"error": "ERROR 1064 (HY000) at line N: Spark parser parse sql error: [com.starrocks.connector.parser.spark.SparkUnsupportedException: Spark SQL syntax is not supported yet: NATURA` |
| v42_natural_join_same_case | v42_cte | allowlist | `{"problem": "allowlist entry no longer matches the recorded values (review the values and the code path that changed)", "entry": "NATURAL JOIN is not supported by the Spark dialect (3.5 gap, spec section 7.5); Spark returns joined rows", "drift": {"starrocks": {"expected": {"error": "ERROR 1064 (HY000) at line N: Spark parser parse sql error: [com.starrocks.connector.parser.spark.SparkUnsupportedException: Spark SQL syntax is not supported yet: NATURAL JOIN], and StarRocks parser also can not pa` |

### Allowlisted differences [LEGACY]

| probe | side | reason |
|---|---|---|
| doc_get_json_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| doc_json_tuple_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| doc_version | sr | version() intentionally reports the engine's own version string (the Spark 4.2 result text differs from 3.5) |
| ansi_an_29 | spark | phase2-T3: Spark requires an integer second argument of date_add and fails on '1.5' (SECOND_FUNCTION_ARGUMENT_NOT_INTEGER), StarRocks casts the string to INT and truncates it to 1 |
| ansi_an_34 | sr | phase2-later: decimal precision: Spark's round(string, n) returns DOUBLE after the implicit string-to-DOUBLE argument cast, StarRocks' round(string, n) returns DECIMAL(38,1) |
| ansi_an_61 | sr | pre-existing: make_timestamp is not supported in the Spark dialect (no StarRocks equivalent yet), so the ANSI corpus probe differs from Spark's NULL; phase 2 does not change it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_an_65 | spark | phase2-later: sequence with step 0 raises in Spark, StarRocks returns an empty array |
| ansi_an_68 | sr | phase2-T3: try_to_number is not implemented in the dialect yet (Spark returns NULL) (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_an_72 | sr | pre-existing: from_json with a schema string is rejected by the Spark dialect (documented reject), so the ANSI corpus probe differs from Spark's {a:null}; phase 2 does not change it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_an_73 | sr | phase2-T3: the out-of-range regexp_extract group raises INVALID_PARAMETER_VALUE in Spark, StarRocks raises its own analysis error without the class (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_err_50 | sr | pre-existing: try_to_number / try_parse_url / try_make_timestamp are not implemented in the dialect (their base functions to_number and make_timestamp are missing too); Spark 4.2 returns NULL, batch 3 keeps the rejection and the gap is reported in the batch-3 summary |
| b15_mfe_neg_zero_key | sr | display only: StarRocks prints a DOUBLE map key without the fraction (-0, 1) and the harness does not parse the StarRocks map text; the keys are the same (-0.0 in 3.5, 0.0 in 4.2), checked through map_keys in test/sql test_spark_b15_leftovers (batch 15, batch15-leftovers.md 1.3) |
| b16_nz_mul | sr | a DOUBLE/FLOAT product of a zero is +0.0 in StarRocks: the native multiplication returns 0 for a zero operand; Spark keeps the IEEE sign (-0.0). Accepted for performance (batch 16: a Spark-sign multiply was 12.8% slower on 2.88e8 rows, the requirement owner's 10% limit; unary minus is aligned). Documented in Spark_sql_dialect.md (batch16-leftovers.md 1.1, audit-b16.md 4.1) |
| b16_nz_mul_pos | sr | a DOUBLE/FLOAT product of a zero is +0.0 in StarRocks: the native multiplication returns 0 for a zero operand; Spark keeps the IEEE sign (-0.0). Accepted for performance (batch 16: a Spark-sign multiply was 12.8% slower on 2.88e8 rows, the requirement owner's 10% limit; unary minus is aligned). Documented in Spark_sql_dialect.md (batch16-leftovers.md 1.1, audit-b16.md 4.1) |
| b16_nz_float | sr | a DOUBLE/FLOAT product of a zero is +0.0 in StarRocks: the native multiplication returns 0 for a zero operand; Spark keeps the IEEE sign (-0.0). Accepted for performance (batch 16: a Spark-sign multiply was 12.8% slower on 2.88e8 rows, the requirement owner's 10% limit; unary minus is aligned). Documented in Spark_sql_dialect.md (batch16-leftovers.md 1.1, audit-b16.md 4.1) |
| b16_cs_interval | sr | StarRocks has no INTERVAL type, so an array of intervals cannot be cast to STRING (batch 16, audit-b16.md section 7 item 4) |
| b16_mget_nan_col | sr | map(...)[k] of a constructor is a CASE as in Spark, but the dialect = is false for NaN = NaN while Spark's EqualTo matches NaN: accepted, the NaN equality of the dialect is a separate topic (batch 16, audit-b16.md section 7, 4.5) |
| b16_mget_subquery | sr | Spark simplifies map(...)[k] also through a subquery column after merging the projection and never builds the map; StarRocks rewrites only the direct subscript, so the subquery builds the map and raises DUPLICATED_MAP_KEY: accepted, documented (batch 16, audit-b16.md section 7, 4.5) |
| cast_s2_decimal | sr | String-to-DECIMAL overflow returns NULL in Spark but StarRocks saturates at the BIGINT maximum before scaling (known cast gap) |
| decode_spark_form | sr | The dialect implements Oracle decode(expr, search, result, ...); Spark's decode(binary, charset) form is explicitly rejected (documented Spark-dialect difference) (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| explode_null_array | sr | StarRocks rejects a NULL array argument to explode; Spark returns zero rows |
| fmt_E_1 | sr | Spark LEGACY SimpleDateFormat uses the hybrid Julian/Gregorian calendar (year 999 is a Julian date); StarRocks uses the proleptic Gregorian calendar |
| fmt_E_2 | sr | Spark LEGACY SimpleDateFormat uses the hybrid Julian/Gregorian calendar (year 999 is a Julian date); StarRocks uses the proleptic Gregorian calendar |
| fmt_E_3 | sr | Spark LEGACY SimpleDateFormat uses the hybrid Julian/Gregorian calendar (year 999 is a Julian date); StarRocks uses the proleptic Gregorian calendar |
| fmt_E_4 | sr | Spark LEGACY SimpleDateFormat uses the hybrid Julian/Gregorian calendar (year 999 is a Julian date); StarRocks uses the proleptic Gregorian calendar |
| fmt_E_5 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_E_6 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_z_1 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT zone and 'z' prints 'LMT'; Spark prints 'CST'. The other rows of this probe agree. |
| fmt_z_2 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT zone and 'z' prints 'LMT'; Spark prints 'CST'. The other rows of this probe agree. |
| fmt_z_3 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT zone and 'z' prints 'LMT'; Spark prints 'CST'. The other rows of this probe agree. |
| fmt_z_4 | sr | Spark renders a 'z' run of 4+ as the long zone name ('China Standard Time'); StarRocks renders the abbreviation ('CST', and the historical 'LMT' for year 999). |
| fmt_z_5 | sr | StarRocks implements LEGACY date-pattern semantics; Spark CORRECTED rejects the over-long 'z' run. |
| fmt_z_6 | sr | StarRocks implements LEGACY date-pattern semantics; Spark CORRECTED rejects the over-long 'z' run. |
| fmt_Z_1 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT offset and prints +0805; Spark prints +0800. The other rows of this probe agree. |
| fmt_Z_2 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT offset and prints +0805; Spark prints +0800. The other rows of this probe agree. |
| fmt_Z_3 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT offset and prints +0805; Spark prints +0800. The other rows of this probe agree. |
| fmt_Z_4 | sr | Spark CORRECTED renders a 'Z' run of 4+ as 'GMT+HH:MM' (GMT+08:05:43 for year 999 Asia/Shanghai); StarRocks renders the LEGACY '+HHMM' shape. |
| fmt_Z_5 | sr | Spark CORRECTED renders a 'Z' run of 4+ as 'GMT+HH:MM' (GMT+08:05:43 for year 999 Asia/Shanghai); StarRocks renders the LEGACY '+HHMM' shape. |
| fmt_Z_6 | sr | StarRocks implements LEGACY date-pattern semantics; Spark CORRECTED rejects the over-long 'Z' run. |
| fmt_X_2 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT offset and prints +0805; Spark prints +0800. The other rows of this probe agree. |
| fmt_X_3 | sr | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT offset and 'XXX' prints +08:05; Spark prints +08:00. The other rows of this probe agree. |
| fmt_u_1 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_u_2 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_u_3 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_u_4 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_u_5 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_u_6 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| dt_unix_timestamp_1 | sr | StarRocks converts wall time through its cctz database; every row agrees with Spark except id 22 (0999-02-09, pre-1582 LMT, Asia/Shanghai +08:05:43), where the historical offset leaves a one-second gap (Spark -30638415819, StarRocks -30638415820) |
| pre1582_day_0999 | sr | Spark LEGACY derives the weekday from the hybrid Julian calendar: date_format(0999-02-09,'E') is Thu in Spark and Sat in StarRocks (proleptic Gregorian); 'D' agrees. |
| pre1582_legacy_0999 | sr | Spark LEGACY derives the LEGACY-only week letters from the hybrid Julian calendar: 'u' is 4 in Spark and 6 in StarRocks for 0999-02-09; 'w', 'W' and 'F' agree. |
| pre1582_day_before | sr | Spark LEGACY treats 1582-10-04 as a Julian date: 'E' is Thu in Spark and Mon in StarRocks (proleptic Gregorian); 'D' agrees. |
| pre1582_legacy_before | sr | Spark LEGACY treats 1582-10-04 as a Julian date: 'w' is 40 vs 41, 'W' is 1 vs 2 and 'u' is 4 vs 1 in StarRocks (proleptic Gregorian); 'F' agrees. |
| pre1582_day_after | sr | 1582-10-15 is the Gregorian cutover: date_format(...,'D') is 278 in Spark LEGACY and 288 in StarRocks (proleptic Gregorian); 'E' agrees. |
| pre1582_legacy_after | sr | Spark LEGACY renders 1582-10-15 as 'w' 40, 'W' 1, 'F' 1; StarRocks (proleptic Gregorian) renders 42, 3, 3; 'u' agrees. |
| err_distinct_unrewritten | sr | N-I6 guard: a Spark-dialect DISTINCT aggregate that no rule rewrote is rejected instead of returning the aggregate of the duplicate values |
| dist_double_signed_zero | sr | StarRocks hashes DISTINCT DOUBLE values bit-exactly, so +0.0 and -0.0 are two distinct values while Spark treats them as one; count(DISTINCT) of (0.0, -0.0, 1.0) is 3 instead of 2 and the avg and sum denominator follows the count (avg is 1/3 instead of 1/2) |
| err_session_user | sr | The login user name differs between the engines (StarRocks root, Spark app); the 4.2 session_user value is engine specific |
| json_get_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| json_get_object_path | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| json_tuple_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| p0_to_json_options | sr | to_json with an options map is rejected in the Spark dialect (batch 13, batch13-p0-functions.md 2.1: options are not supported) |
| p1_now_typeof | sr | StarRocks has no TIMESTAMP_NTZ type: localtimestamp() is a DATETIME, typeof is timestamp where Spark says timestamp_ntz (documented accepted difference, batch 14 N1) |
| p1_pc_window | sr | percentile_cont WITHIN GROUP with OVER is rejected in the Spark dialect; Spark evaluates it over the whole partition (documented, batch 14 P2) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pc_disc | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_median_window | sr | median(x) OVER (...) is rejected: the native percentile_cont is not an analytic function; Spark evaluates it over the whole partition (documented with P2, batch 14; SR text from research/evidence-p1fn/sr-l1fix4, unchanged by batch 14) |
| p1_pd_points | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pd_desc | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pd_types | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pd_even | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| reject_reflect | sr | Function is on the documented reject list: Spark implements it, the StarRocks Spark dialect intentionally rejects it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| reject_schema_of_json | sr | Function is on the documented reject list: Spark implements it, the StarRocks Spark dialect intentionally rejects it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| v42_date_minus_date_interval | sr | Spark returns an interval for date/timestamp arithmetic; the dialect reports 'Spark interval result is not supported yet' (spec phases 1, known limitation) |
| v42_timestamp_minus_timestamp_interval | sr | Spark returns an interval for date/timestamp arithmetic; the dialect reports 'Spark interval result is not supported yet' (spec phases 1, known limitation) |
| v42_date_minus_timestamp_interval | sr | Spark returns an interval for date/timestamp arithmetic; the dialect reports 'Spark interval result is not supported yet' (spec phases 1, known limitation) |
| v42_date_plus_null | sr | date plus or minus an untyped NULL literal: Spark 4.2 returns NULL values, StarRocks reports the interval error (phase 1 accepted difference; 3.5 errors on both sides) |
| v42_gs_key_plus_empty_set | sr | `group by a grouping sets (())` with a grouping key is not supported (3.5 gap, spec section 7.5); Spark returns no rows |
| v42_pipe_operator | sr | The |> operator is Spark 4.2 syntax that the dialect reports as not supported yet (Q1718); Spark evaluates it |
| v42_select_except | sr | SELECT * EXCEPT is Spark 4.2 syntax that the dialect reports as not supported yet (Q1718); Spark evaluates it |

## Non-allowlisted differences [CORRECTED]

| probe | group | side | sample |
|---|---|---|---|
| v42_natural_join_case | v42_cte | allowlist | `{"problem": "allowlist entry no longer matches the recorded values (review the values and the code path that changed)", "entry": "NATURAL JOIN is not supported by the Spark dialect (3.5 gap, spec section 7.5); Spark returns joined rows (the Spark 4.2 result text differs from 3.5)", "drift": {"starrocks": {"expected": {"error": "ERROR 1064 (HY000) at line N: Spark parser parse sql error: [com.starrocks.connector.parser.spark.SparkUnsupportedException: Spark SQL syntax is not supported yet: NATURA` |
| v42_natural_join_same_case | v42_cte | allowlist | `{"problem": "allowlist entry no longer matches the recorded values (review the values and the code path that changed)", "entry": "NATURAL JOIN is not supported by the Spark dialect (3.5 gap, spec section 7.5); Spark returns joined rows", "drift": {"starrocks": {"expected": {"error": "ERROR 1064 (HY000) at line N: Spark parser parse sql error: [com.starrocks.connector.parser.spark.SparkUnsupportedException: Spark SQL syntax is not supported yet: NATURAL JOIN], and StarRocks parser also can not pa` |

### Allowlisted differences [CORRECTED]

| probe | side | reason |
|---|---|---|
| doc_get_json_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| doc_json_tuple_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| doc_version | sr | version() intentionally reports the engine's own version string (the Spark 4.2 result text differs from 3.5) |
| ansi_an_29 | spark | phase2-T3: Spark requires an integer second argument of date_add and fails on '1.5' (SECOND_FUNCTION_ARGUMENT_NOT_INTEGER), StarRocks casts the string to INT and truncates it to 1 |
| ansi_an_34 | sr | phase2-later: decimal precision: Spark's round(string, n) returns DOUBLE after the implicit string-to-DOUBLE argument cast, StarRocks' round(string, n) returns DECIMAL(38,1) |
| ansi_an_61 | sr | pre-existing: make_timestamp is not supported in the Spark dialect (no StarRocks equivalent yet), so the ANSI corpus probe differs from Spark's NULL; phase 2 does not change it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_an_65 | spark | phase2-later: sequence with step 0 raises in Spark, StarRocks returns an empty array |
| ansi_an_68 | sr | phase2-T3: try_to_number is not implemented in the dialect yet (Spark returns NULL) (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_an_72 | sr | pre-existing: from_json with a schema string is rejected by the Spark dialect (documented reject), so the ANSI corpus probe differs from Spark's {a:null}; phase 2 does not change it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_an_73 | sr | phase2-T3: the out-of-range regexp_extract group raises INVALID_PARAMETER_VALUE in Spark, StarRocks raises its own analysis error without the class (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| ansi_err_50 | sr | pre-existing: try_to_number / try_parse_url / try_make_timestamp are not implemented in the dialect (their base functions to_number and make_timestamp are missing too); Spark 4.2 returns NULL, batch 3 keeps the rejection and the gap is reported in the batch-3 summary |
| b15_mfe_neg_zero_key | sr | display only: StarRocks prints a DOUBLE map key without the fraction (-0, 1) and the harness does not parse the StarRocks map text; the keys are the same (-0.0 in 3.5, 0.0 in 4.2), checked through map_keys in test/sql test_spark_b15_leftovers (batch 15, batch15-leftovers.md 1.3) |
| b16_nz_mul | sr | a DOUBLE/FLOAT product of a zero is +0.0 in StarRocks: the native multiplication returns 0 for a zero operand; Spark keeps the IEEE sign (-0.0). Accepted for performance (batch 16: a Spark-sign multiply was 12.8% slower on 2.88e8 rows, the requirement owner's 10% limit; unary minus is aligned). Documented in Spark_sql_dialect.md (batch16-leftovers.md 1.1, audit-b16.md 4.1) |
| b16_nz_mul_pos | sr | a DOUBLE/FLOAT product of a zero is +0.0 in StarRocks: the native multiplication returns 0 for a zero operand; Spark keeps the IEEE sign (-0.0). Accepted for performance (batch 16: a Spark-sign multiply was 12.8% slower on 2.88e8 rows, the requirement owner's 10% limit; unary minus is aligned). Documented in Spark_sql_dialect.md (batch16-leftovers.md 1.1, audit-b16.md 4.1) |
| b16_nz_float | sr | a DOUBLE/FLOAT product of a zero is +0.0 in StarRocks: the native multiplication returns 0 for a zero operand; Spark keeps the IEEE sign (-0.0). Accepted for performance (batch 16: a Spark-sign multiply was 12.8% slower on 2.88e8 rows, the requirement owner's 10% limit; unary minus is aligned). Documented in Spark_sql_dialect.md (batch16-leftovers.md 1.1, audit-b16.md 4.1) |
| b16_cs_interval | sr | StarRocks has no INTERVAL type, so an array of intervals cannot be cast to STRING (batch 16, audit-b16.md section 7 item 4) |
| b16_mget_nan_col | sr | map(...)[k] of a constructor is a CASE as in Spark, but the dialect = is false for NaN = NaN while Spark's EqualTo matches NaN: accepted, the NaN equality of the dialect is a separate topic (batch 16, audit-b16.md section 7, 4.5) |
| b16_mget_subquery | sr | Spark simplifies map(...)[k] also through a subquery column after merging the projection and never builds the map; StarRocks rewrites only the direct subscript, so the subquery builds the map and raises DUPLICATED_MAP_KEY: accepted, documented (batch 16, audit-b16.md section 7, 4.5) |
| cast_s2_decimal | sr | String-to-DECIMAL overflow returns NULL in Spark but StarRocks saturates at the BIGINT maximum before scaling (known cast gap) |
| decode_spark_form | sr | The dialect implements Oracle decode(expr, search, result, ...); Spark's decode(binary, charset) form is explicitly rejected (documented Spark-dialect difference) (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| explode_null_array | sr | StarRocks rejects a NULL array argument to explode; Spark returns zero rows |
| fmt_G_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_G_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_G_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_M_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_M_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_L_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_L_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_d_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_d_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_d_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_d_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_D_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_D_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_D_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_E_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_E_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_w_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_w_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_w_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_w_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_w_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_w_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_W_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_W_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_W_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_W_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_W_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_W_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_F_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_F_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_F_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_F_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_F_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_a_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_a_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_a_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_a_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_a_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_h_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_h_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_h_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_h_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_H_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_H_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_H_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_H_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_k_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_k_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_k_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_k_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_K_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_K_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_K_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_K_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_m_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_m_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_m_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_m_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_S_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_S_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_S_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_S_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_S_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_s_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_s_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_s_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_s_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_Q_1 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_Q_2 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_Q_3 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_Q_4 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_q_1 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_q_2 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_q_3 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_q_4 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_z_1 | spark | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT zone and 'z' prints 'LMT'; Spark prints 'CST'. The other rows of this probe agree. |
| fmt_z_2 | spark | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT zone and 'z' prints 'LMT'; Spark prints 'CST'. The other rows of this probe agree. |
| fmt_z_3 | spark | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT zone and 'z' prints 'LMT'; Spark prints 'CST'. The other rows of this probe agree. |
| fmt_z_4 | spark | Spark renders a 'z' run of 4+ as the long zone name ('China Standard Time'); StarRocks renders the abbreviation ('CST', and the historical 'LMT' for year 999). |
| fmt_z_5 | spark | StarRocks implements LEGACY date-pattern semantics; Spark CORRECTED rejects the over-long 'z' run. (the Spark 4.2 result text differs from 3.5) |
| fmt_z_6 | spark | StarRocks implements LEGACY date-pattern semantics; Spark CORRECTED rejects the over-long 'z' run. (the Spark 4.2 result text differs from 3.5) |
| fmt_Z_4 | spark | Spark CORRECTED renders a 'Z' run of 4+ as 'GMT+HH:MM' (GMT+08:05:43 for year 999 Asia/Shanghai); StarRocks renders the LEGACY '+HHMM' shape. |
| fmt_Z_5 | spark | Spark CORRECTED renders a 'Z' run of 4+ as 'GMT+HH:MM' (GMT+08:05:43 for year 999 Asia/Shanghai); StarRocks renders the LEGACY '+HHMM' shape. |
| fmt_Z_6 | spark | StarRocks implements LEGACY date-pattern semantics; Spark CORRECTED rejects the over-long 'Z' run. (the Spark 4.2 result text differs from 3.5) |
| fmt_X_1 | spark | For year 999 in Asia/Shanghai, StarRocks resolves the historical LMT offset and 'X' prints +0805; Spark prints +08. The other rows of this probe agree. |
| fmt_X_4 | sr | StarRocks rejects an ISO 8601 offset pattern with 4 X letters ('invalid ISO 8601 format'); Spark CORRECTED renders the offset with seconds (+080543 for year 999 Asia/Shanghai). |
| fmt_X_5 | sr | StarRocks rejects an ISO 8601 offset pattern with 5 X letters ('invalid ISO 8601 format'); Spark CORRECTED renders the offset with seconds (+08:05:43 for year 999 Asia/Shanghai). |
| fmt_O_1 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_O_4 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| fmt_u_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_u_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_u_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_u_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_u_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_u_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_Y_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_Y_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_Y_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_Y_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_Y_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| fmt_Y_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_G_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_G_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_G_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_M_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_M_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_L_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_L_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_d_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_d_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_d_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_d_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_D_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_D_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_D_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_E_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_E_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_E_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_E_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_E_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_E_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_w_1 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_w_2 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_w_3 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_w_4 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_w_5 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_w_6 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_W_1 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_W_2 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_W_3 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_W_4 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_W_5 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_W_6 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_F_1 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_F_2 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_F_3 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_F_4 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_F_5 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_F_6 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_a_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_a_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_a_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_a_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_a_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_h_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_h_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_h_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_h_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_H_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_H_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_H_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_H_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_k_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_k_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_k_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_k_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_K_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_K_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_K_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_K_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_m_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_m_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_m_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_m_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_S_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_S_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_S_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_S_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_S_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_s_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_s_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_s_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_s_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_z_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_z_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_z_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_z_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_z_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_z_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_Z_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_Z_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_Z_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_X_4 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_X_5 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_O_1 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_O_4 | sr | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| parse_u_1 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_u_2 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_u_3 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_u_4 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_u_5 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_u_6 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| parse_Y_1 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_Y_2 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_Y_3 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_Y_4 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_Y_5 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| parse_Y_6 | spark | Spark CORRECTED rejects the LEGACY-only week and day-of-week-in-month letters Y, W, w and F; StarRocks follows LEGACY and parses them (the Spark 4.2 result text differs from 3.5) |
| dt_date_format_common | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| dt_unix_timestamp_1 | spark | StarRocks converts wall time through its cctz database; every row agrees with Spark except id 22 (0999-02-09, pre-1582 LMT, Asia/Shanghai +08:05:43), where the historical offset leaves a one-second gap (Spark -30638415819, StarRocks -30638415820) |
| dtf_to_date_S | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| dtf_unix_S | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy |
| ycount_yyyyyyy_2024 | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| ycount_parse_yyyyyyy | spark | StarRocks implements LEGACY date-pattern semantics; CORRECTED is the Spark default policy (the Spark 4.2 result text differs from 3.5) |
| i2_review_date_year_zero | spark | StarRocks parses with the LEGACY SimpleDateFormat, which rejects the year 0000; CORRECTED's DateTimeFormatter resolves it to 0001-01-05 |
| pre1582_legacy_0999 | spark | Spark LEGACY derives the LEGACY-only week letters from the hybrid Julian calendar: 'u' is 4 in Spark and 6 in StarRocks for 0999-02-09; 'w', 'W' and 'F' agree. (the Spark 4.2 result text differs from 3.5) |
| pre1582_legacy_before | spark | Spark LEGACY treats 1582-10-04 as a Julian date: 'w' is 40 vs 41, 'W' is 1 vs 2 and 'u' is 4 vs 1 in StarRocks (proleptic Gregorian); 'F' agrees. (the Spark 4.2 result text differs from 3.5) |
| pre1582_legacy_after | spark | Spark LEGACY renders 1582-10-15 as 'w' 40, 'W' 1, 'F' 1; StarRocks (proleptic Gregorian) renders 42, 3, 3; 'u' agrees. (the Spark 4.2 result text differs from 3.5) |
| dt_dst_spring_forward | spark | Spark CORRECTED shifts the 1986-05-04 02:30 gap time forward by an hour (03:30, +0900); StarRocks follows the LEGACY SimpleDateFormat rule and returns NULL |
| dt_dst_fall_back | spark | Spark CORRECTED resolves the 1986-09-14 01:30 fall-back overlap with the earlier +0900 offset; StarRocks keeps the LEGACY standard +0800 offset, one hour apart |
| dt_dst_fall_back_format | spark | Spark CORRECTED formats the repeated 1986-09-14 01:30 wall time with the earlier +0900/CDT offset; StarRocks prints the LEGACY standard +0800/CST |
| dt_dst_1940 | spark | Spark CORRECTED shifts the 1940-06-01 00:30 gap time forward by an hour (01:30); StarRocks follows the LEGACY SimpleDateFormat rule and returns NULL |
| err_distinct_unrewritten | sr | N-I6 guard: a Spark-dialect DISTINCT aggregate that no rule rewrote is rejected instead of returning the aggregate of the duplicate values |
| dist_double_signed_zero | sr | StarRocks hashes DISTINCT DOUBLE values bit-exactly, so +0.0 and -0.0 are two distinct values while Spark treats them as one; count(DISTINCT) of (0.0, -0.0, 1.0) is 3 instead of 2 and the avg and sum denominator follows the count (avg is 1/3 instead of 1/2) |
| err_session_user | sr | The login user name differs between the engines (StarRocks root, Spark app); the 4.2 session_user value is engine specific |
| json_get_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| json_get_object_path | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| json_tuple_nested | sr | StarRocks re-serializes nested arrays/objects with a space after ',' and ':'; Spark returns the compact JSON text |
| p0_to_json_options | sr | to_json with an options map is rejected in the Spark dialect (batch 13, batch13-p0-functions.md 2.1: options are not supported) |
| p1_now_typeof | sr | StarRocks has no TIMESTAMP_NTZ type: localtimestamp() is a DATETIME, typeof is timestamp where Spark says timestamp_ntz (documented accepted difference, batch 14 N1) |
| p1_pc_window | sr | percentile_cont WITHIN GROUP with OVER is rejected in the Spark dialect; Spark evaluates it over the whole partition (documented, batch 14 P2) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pc_disc | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_median_window | sr | median(x) OVER (...) is rejected: the native percentile_cont is not an analytic function; Spark evaluates it over the whole partition (documented with P2, batch 14; SR text from research/evidence-p1fn/sr-l1fix4, unchanged by batch 14) |
| p1_pd_points | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pd_desc | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pd_types | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| p1_pd_even | sr | percentile_disc WITHIN GROUP is rejected in the Spark dialect: Spark's discrete percentile differs from the native percentile_disc (p1_pd_even: Spark 2.0, native 3; documented, batch 14 D8) (batch 14, batch14-p1-functions.md 3; SR side recorded after the m1fix harness run) |
| reject_reflect | sr | Function is on the documented reject list: Spark implements it, the StarRocks Spark dialect intentionally rejects it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| reject_schema_of_json | sr | Function is on the documented reject list: Spark implements it, the StarRocks Spark dialect intentionally rejects it (2026-11-13: the error text now carries the [UNRESOLVED_ROUTINE] class) |
| v42_date_minus_date_interval | sr | Spark returns an interval for date/timestamp arithmetic; the dialect reports 'Spark interval result is not supported yet' (spec phases 1, known limitation) |
| v42_timestamp_minus_timestamp_interval | sr | Spark returns an interval for date/timestamp arithmetic; the dialect reports 'Spark interval result is not supported yet' (spec phases 1, known limitation) |
| v42_date_minus_timestamp_interval | sr | Spark returns an interval for date/timestamp arithmetic; the dialect reports 'Spark interval result is not supported yet' (spec phases 1, known limitation) |
| v42_date_plus_null | sr | date plus or minus an untyped NULL literal: Spark 4.2 returns NULL values, StarRocks reports the interval error (phase 1 accepted difference; 3.5 errors on both sides) |
| v42_gs_key_plus_empty_set | sr | `group by a grouping sets (())` with a grouping key is not supported (3.5 gap, spec section 7.5); Spark returns no rows |
| v42_pipe_operator | sr | The |> operator is Spark 4.2 syntax that the dialect reports as not supported yet (Q1718); Spark evaluates it |
| v42_select_except | sr | SELECT * EXCEPT is Spark 4.2 syntax that the dialect reports as not supported yet (Q1718); Spark evaluates it |
