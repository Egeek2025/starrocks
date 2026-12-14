# Batch 15: leftovers of batches 13 and 14 (2026-12-14).
#
# 14-R1: the output name of percentile_cont WITHIN GROUP without an alias (the schema carries Spark's name).
b15_pc_name_basic ||| select percentile_cont(0.5) within group (order by g) from diff_t where id <= 28
b15_pc_name_desc ||| select percentile_cont(0.25) within group (order by g desc) from diff_t where id <= 28
b15_pc_name_asc_nulls ||| select percentile_cont(0.25) within group (order by g asc nulls first), percentile_cont(0.25) within group (order by g desc nulls last) from diff_t where id <= 28
b15_pc_name_filter ||| select percentile_cont(0.5) within group (order by g) filter (where id % 2 = 0) from diff_t where id <= 28
b15_pc_name_expr ||| select percentile_cont(1 / 4) within group (order by g + 1), percentile_cont(0.5) within group (order by cast(g as double)) from diff_t where id <= 28
b15_pc_name_decimal ||| select percentile_cont(0.50) within group (order by d), percentile_cont(1) within group (order by g) from diff_t where id <= 28
b15_pc_name_group ||| select id % 3, percentile_cont(0.5) within group (order by g) from diff_t where id <= 28 group by id % 3 order by 1
b15_pc_name_nested ||| select round(percentile_cont(0.5) within group (order by g), 1), percentile_cont(0.5) within group (order by g) + 1 from diff_t where id <= 28
b15_pc_name_typeof ||| select typeof(percentile_cont(0.5) within group (order by g)) from diff_t where id <= 28
b15_median_name ||| select median(g), percentile(g, 0.5) from diff_t where id <= 28
#
# 14-R2: a constant percentage that is not a literal is checked at analysis.
b15_pc_range_sum ||| select percentile_cont(0.5 + 0.6) within group (order by g) from diff_t
b15_pc_range_cast ||| select percentile_cont(cast(1.5 as double)) within group (order by g) from diff_t
b15_pc_range_negative ||| select percentile_cont(0 - 0.1) within group (order by g) from diff_t
b15_pc_range_string ||| select percentile_cont('0.5') within group (order by g) from diff_t where id <= 28
b15_pc_range_bad_string ||| select percentile_cont('1.5') within group (order by g) from diff_t
b15_pc_range_ok_expr ||| select percentile_cont(0.2 + 0.3) within group (order by g), percentile_cont(cast(0.25 as double)) within group (order by g desc) from diff_t where id <= 28
b15_pc_range_null_expr ||| select percentile_cont(cast(null as double)) within group (order by g) from diff_t
b15_pc_range_nan ||| select percentile_cont(cast('NaN' as double)) within group (order by g) from diff_t
b15_pc_range_column ||| select percentile_cont(id / 100) within group (order by g) from diff_t
#
# 13-R4: map_from_entries with DOUBLE keys: Spark normalizes -0.0 to 0.0 and treats NaN as equal to NaN.
b15_mfe_nan_dup ||| select map_from_entries(array(struct(cast('NaN' as double), 1), struct(cast('NaN' as double), 2)))
b15_mfe_zero_dup ||| select map_from_entries(array(struct(0.0D, 1), struct(-0.0D, 2)))
b15_mfe_neg_zero_key ||| select map_from_entries(array(struct(-0.0D, 1), struct(1.0D, 2)))
b15_mfe_neg_zero_lookup ||| select map_from_entries(array(struct(-0.0D, 1)))[0.0D], map_from_entries(array(struct(0.0D, 1)))[-0.0D]
b15_mfe_nan_lookup ||| select map_from_entries(array(struct(cast('NaN' as double), 7)))[cast('NaN' as double)]
b15_mfe_float_keys ||| select map_from_entries(array(struct(cast('NaN' as float), 1), struct(cast('NaN' as float), 2)))
b15_mfe_float_zero ||| select map_from_entries(array(struct(cast(0.0 as float), 1), struct(cast(-0.0 as float), 2)))
b15_mfe_map_keys ||| select map_keys(map_from_entries(array(struct(-0.0D, 1)))), cast(map_keys(map_from_entries(array(struct(-0.0D, 1))))[0] as string)
#
# 13-R5: to_json of DOUBLE values inside arrays and structs (a view must keep them DOUBLE).
b15_tj_double_array ||| select to_json(array(1e20D, 0.1D, 1.0D)), to_json(array(cast(1e-7 as double)))
b15_tj_double_struct ||| select to_json(named_struct('a', 1e20D, 'b', 0.1D)), to_json(map('k', 1e20D))
b15_tj_float_array ||| select to_json(array(cast(0.1 as float), cast(1e20 as float)))
b15_tj_decimal_array ||| select to_json(array(1e20BD)), to_json(array(cast(0.1 as decimal(3, 2))))
#
# 13-R4 continued: a true negative zero for FLOAT (cast(-0.0 as float) is a DECIMAL -0.0, which is 0.0), the size of
# the map, the other map builders, and a column key.
b15_mfe_float_neg_zero ||| select map_from_entries(array(struct(cast(0.0D as float), 1), struct(cast(-0.0D as float), 2)))
b15_mfe_zero_size ||| select size(map_from_entries(array(struct(0.0D, 1), struct(-0.0D, 2)))), cast(map_keys(map_from_entries(array(struct(0.0D, 1), struct(-0.0D, 2)))) as string)
b15_mfe_neg_zero_string ||| select cast(map_keys(map_from_entries(array(struct(-0.0D, 1), struct(1.0D, 2)))) as string), cast(map_from_entries(array(struct(-0.0D, 1))) as string)
b15_map_neg_zero ||| select cast(map(-0.0D, 1) as string), cast(map_from_arrays(array(-0.0D), array(1)) as string)
b15_map_zero_dup ||| select size(map(0.0D, 1, -0.0D, 2))
b15_mfe_column_zero ||| select cast(map_from_entries(array(struct(f * 0.0D * -1, 1))) as string) from diff_t where f > 0 and id <= 3 order by id
b15_pc_name_asc_nulls_last ||| select percentile_cont(0.25) within group (order by g asc nulls last), percentile_cont(0.25) within group (order by g desc nulls first) from diff_t where id <= 28
#
# 14-R2 continued: NaN with DESC, a string percentage with DESC, and a NaN from arithmetic.
b15_pc_range_nan_desc ||| select percentile_cont(cast('NaN' as double)) within group (order by g desc), percentile_cont(cast('NaN' as double)) within group (order by g) from diff_t where id <= 28
b15_pc_range_string_desc ||| select percentile_cont('0.25') within group (order by g desc), percentile_cont('0.25') within group (order by g) from diff_t where id <= 28
b15_pc_range_nan_arith ||| select percentile_cont(cast('Infinity' as double) * 0) within group (order by g) from diff_t where id <= 28
b15_pc_range_inf ||| select percentile_cont(cast('Infinity' as double)) within group (order by g) from diff_t
#
# 13-R4 continued (requirement owner, after the n1fix test/sql): the FLOAT negative zero measured directly.
b15_mfe_float_neg_zero_size ||| select size(map_from_entries(array(struct(cast(0.0D as float), 1), struct(cast(-0.0D as float), 2))))
b15_float_neg_zero_string ||| select cast(cast(-0.0D as float) as string), cast(map_keys(map_from_entries(array(struct(cast(-0.0D as float), 1))))[0] as string)
