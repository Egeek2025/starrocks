# View read-back check

Generated: 2026-12-14T22:53:17.880113+00:00
StarRocks session: spark_version=4.2, ansi=false
Probes: 1159

| status | count |
|---|---|
| pass | 881 |
| both_error | 199 |
| skipped | 0 |
| create | 18 |
| read | 6 |
| value | 34 |
| type | 21 |
| harness | 0 |

## create (18)

| probe | group | detail |
|---|---|---|
| agg_approx_percentile_distinct | aggregates | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_agg_approx_percentile_distinct_92e0e9. Its definition is: SELECT spark_percentile_approx(DISTINCT `spark_diff`.`diff_t`.`g`, CAST(0.5 AS DOUBLE)) AS `v` FROM `spark_diff`.`diff_t` WHERE `spark_diff`.`diff_t`.`id` <= 28"` |
| dist_sum_dec | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_sum_dec_6342bd. Its definition is: SELECT spark_sum(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `s` FROM `spark_diff`.`diff_t`"` |
| dist_avg_dec | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_avg_dec_06a555. Its definition is: SELECT spark_avg(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `a` FROM `spark_diff`.`diff_t`"` |
| dist_mixed_dec | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_mixed_dec_99d9b0. Its definition is: SELECT count(DISTINCT `spark_diff`.`diff_t`.`d`) AS `c`, spark_sum(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `s`, spark_avg(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `a` FROM `spark_diff`.`diff_t`"` |
| dist_grouped_dec | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_grouped_dec_70d6f0. Its definition is: SELECT coalesce(`spark_diff`.`diff_t`.`g`, CAST(-1 AS INT)) AS `k`, spark_sum(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `s`, spark_avg(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `a` FROM `spark_diff`.`diff_t` GROUP BY `spark_diff`.`diff_t`.`g` ORDER BY coalesce(`spark_diff`.`diff_t`.`g`, -1) ASC NULLS FIRST"` |
| dist_grouped_mixed | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_grouped_mixed_359c28. Its definition is: SELECT coalesce(`spark_diff`.`diff_t`.`g`, CAST(-1 AS INT)) AS `k`, count(DISTINCT `spark_diff`.`diff_t`.`d`) AS `c`, spark_sum(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `s`, spark_avg(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `a` FROM `spark_diff`.`diff_t` GROUP BY `spark_diff`.`diff_t`.`g` ORDER BY coalesce(`spark_diff`.`diff_t`.`g`, -1) ASC NULLS FIRST"` |
| dist_cast_dec | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_cast_dec_8c3505. Its definition is: SELECT count(DISTINCT CAST(CAST(spark_cast_decimal(CAST(`spark_diff`.`diff_t`.`g` AS BIGINT), CAST(10 AS INT), CAST(2 AS INT), 0) AS DECIMAL64(10,2)) AS DECIMAL64(10,2))) AS `c`, spark_sum(DISTINCT CAST(CAST(spark_cast_decimal(CAST(`spark_diff`.`diff_t`.`g` AS BIGINT), CAST(10 AS INT), CAST(2 AS INT), 0) AS DECIMAL64(10,2)) AS DECIMAL64(10,2)), 0) AS `s`, spark_avg(DISTINCT CAST(CAST(spa"` |
| dist_d38 | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_d38_90e0d8. Its definition is: SELECT spark_sum(DISTINCT `spark_diff`.`diff_d38`.`v`, 0) AS `s`, spark_avg(DISTINCT `spark_diff`.`diff_d38`.`v`, 0) AS `a` FROM `spark_diff`.`diff_d38` WHERE `spark_diff`.`diff_d38`.`grp` = 1"` |
| dist_null | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_null_dd81be. Its definition is: SELECT spark_sum(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `s`, spark_avg(DISTINCT `spark_diff`.`diff_t`.`d`, 0) AS `a`, count(DISTINCT `spark_diff`.`diff_t`.`d`) AS `c` FROM `spark_diff`.`diff_t` WHERE `spark_diff`.`diff_t`.`id` = 11"` |
| dist_pct | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_pct_6ebb9b. Its definition is: SELECT spark_percentile_approx(DISTINCT `spark_diff`.`diff_t`.`g`, CAST(0.5 AS DOUBLE)) AS `a`, spark_percentile_approx(DISTINCT `spark_diff`.`diff_t`.`g`, CAST((ARRAY<DECIMAL32(2,2)>[0.25, CAST(0.5 AS DECIMAL32(2,2)), 0.75]) AS ARRAY<DOUBLE>), CAST(100 AS BIGINT)) AS `b` FROM `spark_diff`.`diff_t`"` |
| dist_pct_grouped | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_pct_grouped_4c3f7b. Its definition is: SELECT spark_remainder(coalesce(`spark_diff`.`diff_t`.`g`, -1), 3, 0) AS `k`, spark_percentile_approx(DISTINCT `spark_diff`.`diff_t`.`d`, CAST(0.5 AS DOUBLE)) AS `p` FROM `spark_diff`.`diff_t` GROUP BY (coalesce(`spark_diff`.`diff_t`.`g`, -1)) % 3 ORDER BY `k` ASC NULLS FIRST"` |
| dist_pct_dup | distinct | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_dist_pct_dup_881fda. Its definition is: SELECT spark_percentile_approx(DISTINCT `t`.`x`, CAST(0.5 AS DOUBLE)) AS `p` FROM (SELECT CAST(1 AS INT) AS `x` UNION ALL SELECT CAST(1 AS INT) AS `1` UNION ALL SELECT CAST(2 AS INT) AS `2` UNION ALL SELECT CAST(2 AS INT) AS `2` UNION ALL SELECT CAST(3 AS INT) AS `3` UNION ALL SELECT CAST(3 AS INT) AS `3` UNION ALL SELECT CAST(100 AS INT) AS `100` UNION ALL SELECT CAST(100 AS INT) AS `100"` |
| math_pmod_rand_int (nondeterministic) | math | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_math_pmod_rand_int_037657. Its definition is: SELECT ((min(`t2`.`p`)) >= 0) AND ((max(`t2`.`p`)) < 7) AS `v` FROM (SELECT spark_pmod(spark_subtract(CAST((CAST(CAST(spark_cast_integral((rand()) * 100, 0) AS INT) AS INT)) AS INT), 50, 0), 7, 0) AS `p` FROM (SELECT `__spark_generator_0`.`g` FROM null CROSS JOIN LATERAL unnest(array_generate(1, 200000, CAST((if(1 <= 200000, 1, -1)) AS INT))) __spark_generator_0(`g`) ) `t`) `t2`"` |
| math_pmod_rand_dbl (nondeterministic) | math | `"ERROR 1064 (HY000) at line 10: failed to check inline view def StarRocksException: Failed to parse view: b17vc_math_pmod_rand_dbl_02325e. Its definition is: SELECT ((min(`t2`.`p`)) >= 0) AND ((max(`t2`.`p`)) < 7) AS `v` FROM (SELECT spark_pmod(((rand()) * 100) - 50, CAST(7 AS DOUBLE), 0) AS `p` FROM (SELECT `__spark_generator_0`.`g` FROM null CROSS JOIN LATERAL unnest(array_generate(1, 200000, CAST((if(1 <= 200000, 1, -1)) AS INT))) __spark_generator_0(`g`) ) `t`) `t2`"` |
| v42_date_minus_int | v42_date_arithmetic | `"ERROR 1064 (HY000) at line 10: Getting analyzing error. Detail message: Duplicate column name 'date_add(DATE '2026-11-12', 7)'."` |
| v42_date_column_int | v42_date_arithmetic | `"ERROR 1064 (HY000) at line 10: Getting analyzing error. Detail message: Duplicate column name 'date_add(dt, n)'."` |
| v42_user_words_function (nondeterministic) | v42_functions | `"ERROR 1064 (HY000) at line 10: Getting analyzing error. Detail message: Duplicate column name 'typeof(current_user())'."` |
| v42_ts_int_column | v42_timestamp_int | `"ERROR 1064 (HY000) at line 10: Getting analyzing error. Detail message: Duplicate column name 'dt'."` |

## read (6)

| probe | group | detail |
|---|---|---|
| b15_pc_name_group | b15_leftovers | `[{"kind": "read", "stage": "read", "error": "ERROR 1064 (HY000) at line 14: Getting analyzing error. Detail message: View spark_diff.b17vc_b15_pc_name_group_eb175f references invalid table(s) or column(s) or function(s) or definer/invoker of view lack rights to use them: Getting analyzing error from line 1, column 7 to line 1, column 55. Detail message: 'spark_remainder(`spark_diff`.`diff_t`.`id`, 3, 0)' must be an aggregate expression or appear in GROUP BY clause.. SemanticException: Getting analyzing error from line 1, column 7 to line 1, column 55. Detail message: 'spark_remain", "direct_ro` |
| p0_to_json_null_input | p0_functions | `[{"kind": "read", "stage": "create_rb", "error": "ERROR 1064 (HY000) at line 16: failed to check inline view def StarRocksException: Failed to parse view: b17vc_p0_to_json_null_input_31e467__rb. Its definition is: SELECT `spark_diff`.`b17vc_p0_to_json_null_input_31e467`.`spark_to_json(CAST(NULL AS struct<`a` int(11)>))`, `spark_diff`.`b17vc_p0_to_json_null_input_31e467`.`spark_to_json(CAST(NULL AS ARRAY<INT>))`, `spark_diff`.`b17vc_p0_to_json_null_input_31e467`.`spark_to_json(CAST(NULL AS MAP<VARCHAR(65533),INT>))` FROM `spark_diff`.`b17vc_p0_to_json_null_input_31e467`"}]` |
| p0_mfe_null_entry | p0_functions | `[{"kind": "read", "stage": "create_rb", "error": "ERROR 1064 (HY000) at line 16: failed to check inline view def StarRocksException: Failed to parse view: b17vc_p0_mfe_null_entry_4764fa__rb. Its definition is: SELECT `spark_diff`.`b17vc_p0_mfe_null_entry_4764fa`.`(spark_map_from_entries([named_struct('col1', 1, 'col2', 'a'), CAST(NULL AS struct<`col1` int(11), `col2` varchar(65533)>)], 1)) IS NULL` FROM `spark_diff`.`b17vc_p0_mfe_null_entry_4764fa`"}]` |
| p0_mfe_null_array | p0_functions | `[{"kind": "read", "stage": "create_rb", "error": "ERROR 1064 (HY000) at line 16: failed to check inline view def StarRocksException: Failed to parse view: b17vc_p0_mfe_null_array_6a173d__rb. Its definition is: SELECT `spark_diff`.`b17vc_p0_mfe_null_array_6a173d`.`(spark_map_from_entries(CAST(NULL AS ARRAY<struct<`a` int(11), `b` int(11)>>), 1)) IS NULL` FROM `spark_diff`.`b17vc_p0_mfe_null_array_6a173d`"}]` |
| p0_mfe_empty | p0_functions | `[{"kind": "read", "stage": "create_rb", "error": "ERROR 1064 (HY000) at line 16: failed to check inline view def StarRocksException: Failed to parse view: b17vc_p0_mfe_empty_f10d34__rb. Its definition is: SELECT `spark_diff`.`b17vc_p0_mfe_empty_f10d34`.`size(spark_map_from_entries(CAST(([]) AS ARRAY<struct<`a` int(11), `b` int(11)>>), 1))` FROM `spark_diff`.`b17vc_p0_mfe_empty_f10d34`"}]` |
| p1_pc_group | p1_functions | `[{"kind": "read", "stage": "read", "error": "ERROR 1064 (HY000) at line 14: Getting analyzing error. Detail message: View spark_diff.b17vc_p1_pc_group_4b4aac references invalid table(s) or column(s) or function(s) or definer/invoker of view lack rights to use them: Getting analyzing error from line 1, column 7 to line 1, column 55. Detail message: 'spark_remainder(`spark_diff`.`diff_t`.`id`, 3, 0)' must be an aggregate expression or appear in GROUP BY clause.. SemanticException: Getting analyzing error from line 1, column 7 to line 1, column 55. Detail message: 'spark_remainder(`s", "direct_ro` |

## value (34)

| probe | group | detail |
|---|---|---|
| agg_two_phase_dbl | aggregates | `[{"kind": "value", "text_only": false, "direct_rows": [["-4802352.151264346", "-400196.01260536216"]], "view_rows": [["-4802352.125", "-400196.0104166667"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_02 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["a", "string"]], "view_rows": [["a", "varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_03 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["string", "1"]], "view_rows": [["varchar", "1"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_04 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["string", "x"]], "view_rows": [["varchar", "x"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_05 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["string", "x"]], "view_rows": [["varchar", "x"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_06 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["string", "x"]], "view_rows": [["varchar", "x"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_07 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["int", "1"]], "view_rows": [["varchar", "1"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_08 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["array<string>"]], "view_rows": [["varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_09 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["map<string,string>"]], "view_rows": [["varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_12 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["double", "2.0"]], "view_rows": [["varchar", "2.0"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_13 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["double", "2.5"]], "view_rows": [["varchar", "2.5"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_15 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["string", "1a"]], "view_rows": [["varchar", "1a"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_16 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["boolean", "1"]], "view_rows": [["varchar", "1"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_18 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["boolean", "0"]], "view_rows": [["varchar", "0"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_20 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["boolean"]], "view_rows": [["varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_24 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["string", "23"]], "view_rows": [["varchar", "23"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_25 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["int", "3"]], "view_rows": [["varchar", "3"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_26 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["string", "1.5"]], "view_rows": [["varchar", "1.5"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_27 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["date", "2026-01-02"]], "view_rows": [["varchar", "2026-01-02"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_33 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["double", "1"]], "view_rows": [["varchar", "1"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_34 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["decimal(38,1)", "1.3"]], "view_rows": [["varchar", "1.3"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_an_69 | ansi_coercion | `[{"kind": "value", "text_only": false, "direct_rows": [["double", "bigint"]], "view_rows": [["varchar", "varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| ansi_err_52 | ansi_errors | `[{"kind": "value", "text_only": false, "direct_rows": [["int", "tinyint"]], "view_rows": [["varchar", "varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| b16_mget_type | b16_leftovers | `[{"kind": "value", "text_only": false, "direct_rows": [["double", "1"]], "view_rows": [["varchar", "1"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| err_distinct_unrewritten | distinct | `[{"kind": "value", "direct_error": "ERROR 1064 (HY000) at line 7: Unsupported plan: DISTINCT aggregate count(distinct 7: expr) was not rewritten, and the backend would aggregate the duplicate values", "view_rows": [["3", "4"]]}]` |
| p1_get_typeof | p1_functions | `[{"kind": "value", "text_only": false, "direct_rows": [["int", "double", "decimal(10,2)"]], "view_rows": [["varchar", "varchar", "varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| p1_now_typeof (nondeterministic) | p1_functions | `[{"kind": "value", "text_only": false, "direct_rows": [["timestamp", "timestamp", "timestamp"]], "view_rows": [["varchar", "varchar", "varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| p1_now_arith (nondeterministic) | p1_functions | `[{"kind": "value", "text_only": false, "direct_rows": [["1", "timestamp", "timestamp"]], "view_rows": [["1", "varchar", "varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| v42_date_current_date (nondeterministic) | v42_date_arithmetic | `[{"kind": "value", "text_only": false, "direct_rows": [["1", "date"]], "view_rows": [["1", "varchar"]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| v42_to_char_binary | v42_functions | `[{"kind": "value", "text_only": false, "direct_rows": [["4142", "AB", "AB", "QUI="]], "view_rows": [["34313432", "4142", "4142", "NDE0Mg=="]], "direct_rowcount": 1, "view_rowcount": 1}]` |
| v42_shift_left_types | v42_syntax | `[{"kind": "value", "text_only": false, "direct_rows": [["int", "128", "bigint", "-9223372036854775808", "1"]], "view_rows": [["varchar", "128", "varchar", "-2147483648", "1"]], "direct_rowcount": 1, "view_rowcount": 1}, {"kind": "type", "columns": [{"column": "(1 << 63)", "stored": "bigint", "readback": "int"}, {"column": "(1 << 64)", "stored": "bigint", "readback": "int"}]}]` |
| v42_shift_right_types | v42_syntax | `[{"kind": "value", "text_only": false, "direct_rows": [["int", "2147483644", "9223372036854775804"]], "view_rows": [["varchar", "2147483644", "2147483644"]], "direct_rowcount": 1, "view_rowcount": 1}, {"kind": "type", "columns": [{"column": "(-8 >>> 1)", "stored": "bigint", "readback": "int"}]}]` |
| v42_shift_function_forms_bigint | v42_syntax | `[{"kind": "value", "text_only": false, "direct_rows": [["10", "-4", "9223372036854775804", "2147483644"]], "view_rows": [["10", "-4", "2147483644", "2147483644"]], "direct_rowcount": 1, "view_rowcount": 1}, {"kind": "type", "columns": [{"column": "shiftleft(5, 1)", "stored": "bigint", "readback": "int"}, {"column": "shiftright(-8, 1)", "stored": "bigint", "readback": "int"}, {"column": "shiftrightunsigned(-8, 1)", "stored": "bigint", "readback": "int"}]}]` |
| v42_colon_cast | v42_syntax | `[{"kind": "value", "text_only": false, "direct_rows": [["1", "1", "int", null, "2026-01-01", "1"]], "view_rows": [["1", "1", "varchar", null, "2026-01-01", "1"]], "direct_rowcount": 1, "view_rowcount": 1}]` |

## type (21)

| probe | group | detail |
|---|---|---|
| ansi_an_40 | ansi_coercion | `[{"kind": "type", "columns": [{"column": "CAST(128 AS TINYINT)", "stored": "tinyint", "readback": "smallint"}]}]` |
| ansi_an_42 | ansi_coercion | `[{"kind": "type", "columns": [{"column": "(2147483647 + 1)", "stored": "int", "readback": "bigint"}]}]` |
| ansi_an_44 | ansi_coercion | `[{"kind": "type", "columns": [{"column": "(- -2147483648)", "stored": "int", "readback": "bigint"}]}]` |
| ansi_an_45 | ansi_coercion | `[{"kind": "type", "columns": [{"column": "abs(-2147483648)", "stored": "int", "readback": "bigint"}]}]` |
| ansi_an_46 | ansi_coercion | `[{"kind": "type", "columns": [{"column": "(5 % 0)", "stored": "int", "readback": "tinyint"}, {"column": "pmod(5, 0)", "stored": "int", "readback": "tinyint"}]}]` |
| ansi_an_65 | ansi_coercion | `[{"kind": "type", "columns": [{"column": "sequence(1, 5, 0)", "stored": "array<int>", "readback": "array<tinyint>"}]}]` |
| ansi_err_01 | ansi_errors | `[{"kind": "type", "columns": [{"column": "(2147483647 + 1)", "stored": "int", "readback": "bigint"}]}]` |
| ansi_err_04 | ansi_errors | `[{"kind": "type", "columns": [{"column": "(9223372036854775807 + 1)", "stored": "bigint", "readback": "largeint"}]}]` |
| ansi_err_05 | ansi_errors | `[{"kind": "type", "columns": [{"column": "(- -2147483648)", "stored": "int", "readback": "bigint"}]}]` |
| ansi_err_06 | ansi_errors | `[{"kind": "type", "columns": [{"column": "abs(-2147483648)", "stored": "int", "readback": "bigint"}]}]` |
| ansi_err_07 | ansi_errors | `[{"kind": "type", "columns": [{"column": "(CAST(127 AS TINYINT) + CAST(1 AS TINYINT))", "stored": "tinyint", "readback": "smallint"}]}]` |
| ansi_err_12 | ansi_errors | `[{"kind": "type", "columns": [{"column": "(5 % 0)", "stored": "int", "readback": "tinyint"}]}]` |
| ansi_err_13 | ansi_errors | `[{"kind": "type", "columns": [{"column": "pmod(5, 0)", "stored": "int", "readback": "tinyint"}]}]` |
| ansi_err_47 | ansi_errors | `[{"kind": "type", "columns": [{"column": "try_mod(5, 0)", "stored": "int", "readback": "tinyint"}]}]` |
| ansi_err_d02 | ansi_errors | `[{"kind": "type", "columns": [{"column": "CAST(-128.9 AS TINYINT)", "stored": "tinyint", "readback": "smallint"}]}]` |
| ansi_err_d03 | ansi_errors | `[{"kind": "type", "columns": [{"column": "CAST(128.0 AS TINYINT)", "stored": "tinyint", "readback": "smallint"}]}]` |
| ansi_sc_27 | ansi_short_circuit | `[{"kind": "type", "columns": [{"column": "x", "stored": "int", "readback": "tinyint"}]}]` |
| ansi_sc_28 | ansi_short_circuit | `[{"kind": "type", "columns": [{"column": "x", "stored": "int", "readback": "tinyint"}]}]` |
| cast_s_tinyint_boundary | cast | `[{"kind": "type", "columns": [{"column": "b", "stored": "tinyint", "readback": "smallint"}, {"column": "d", "stored": "smallint", "readback": "int"}]}]` |
| math_pmod | math | `[{"kind": "type", "columns": [{"column": "a", "stored": "int", "readback": "tinyint"}, {"column": "b", "stored": "int", "readback": "tinyint"}, {"column": "c", "stored": "int", "readback": "tinyint"}]}]` |
| math_pmod_nulls | math | `[{"kind": "type", "columns": [{"column": "d", "stored": "int", "readback": "tinyint"}]}]` |

## harness (0)

None.

## skipped (0)

None.
