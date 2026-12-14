# Batch 16: the leftovers found by batch 15 (2026-12-14). diff_t: f is 0.0 (id 1), -0.0 (id 2), 0.1 (id 3), pi (id 4).
#
# A. the sign of a DOUBLE negative zero through arithmetic (shown with cast(... as string), which keeps the sign).
b16_nz_stored ||| select id, cast(f as string) from diff_t where id <= 2 order by id
b16_nz_mul ||| select cast(f * -1 as string), cast(f * -1.0D as string), cast(-1 * f as string), cast(f * 0.0D * -1 as string) from diff_t where id = 1
b16_nz_mul_pos ||| select cast(f * 0.0D * -1 as string), cast((-f) * 0 as string), cast(f * -0.0D as string) from diff_t where id = 3
b16_nz_neg ||| select cast(-f as string), cast(-(-f) as string), cast(negative(f) as string), cast(0 - f as string) from diff_t where id = 1
b16_nz_neg_of_neg ||| select cast(-f as string), cast(abs(f) as string), cast(f + 0.0D as string), cast(f - 0.0D as string) from diff_t where id = 2
b16_nz_div ||| select cast(f / -1 as string), cast(f / -2.0D as string), cast(-f / 3 as string) from diff_t where id = 1
b16_nz_round ||| select cast(round(-0.4D * f, 0) as string), cast(round(f * -0.1D, 0) as string) from diff_t where id = 3
b16_nz_const ||| select cast(-0.0D * 1 as string), cast(0.0D * -1 as string), cast(-(0.0D) as string), cast(0.0D / -1 as string)
b16_nz_float ||| select cast(cast(f as float) * -1 as string), cast(-cast(f as float) as string) from diff_t where id = 1
b16_nz_decimal ||| select cast(d * -1 as string), cast(-d as string) from diff_t where id = 1
b16_nz_sum ||| select cast(sum(f) as string), cast(min(f) as string), cast(max(f) as string) from diff_t where id = 2
#
# B. CAST of an ARRAY, a MAP or a STRUCT to STRING.
b16_cs_array_int ||| select cast(array(1, 2, 3) as string), cast(array(1, cast(null as int)) as string), cast(array() as string)
b16_cs_array_double ||| select cast(array(1.0D, -0.0D, 0.1D, 1e20D, cast('NaN' as double)) as string)
b16_cs_array_string ||| select cast(array('a', 'b c', '', cast(null as string)) as string)
b16_cs_array_decimal ||| select cast(array(1.50BD, cast(0 as decimal(10, 2))) as string), cast(array(cast(1.5 as float)) as string)
b16_cs_array_bool_date ||| select cast(array(true, false) as string), cast(array(date'2026-01-02') as string), cast(array(timestamp'2026-01-02 03:04:05') as string)
b16_cs_array_nested ||| select cast(array(array(1, 2), array(3)) as string), cast(array(map('a', 1)) as string), cast(array(named_struct('x', 1)) as string)
b16_cs_map ||| select cast(map('a', 1, 'b', 2) as string), cast(map(1, 'x') as string), cast(map('k', cast(null as int)) as string)
b16_cs_map_empty ||| select cast(map() as string), cast(map(1.5D, array(1)) as string)
b16_cs_struct ||| select cast(named_struct('a', 1, 'b', 'x') as string), cast(struct(1, cast(null as string)) as string), cast(named_struct('a', named_struct('b', 2.5D)) as string)
b16_cs_column ||| select id, cast(array(id, g) as string), cast(map(s2, g) as string), cast(named_struct('f', f) as string) from diff_t where id in (1, 2, 3) order by id
b16_cs_null ||| select cast(cast(null as array<int>) as string), cast(cast(null as map<string, int>) as string)
b16_cs_concat ||| select concat('x', cast(array(1) as string)), length(cast(map('a', 1) as string))
#
# C. map() and map_from_arrays with a -0.0 key (map_from_entries is batch 15).
b16_map_literal_key ||| select cast(map_keys(map(-0.0D, 1))[0] as string), size(map(0.0D, 1, -0.0D, 2)), size(map(-0.0D, 1, 0.0D, 2))
b16_map_column_key ||| select cast(map_keys(map(f, 1))[0] as string), size(map(f, 1, 0.0D, 2)), size(map(0.0D, 1, f, 2)) from diff_t where id = 2
b16_mfa_literal_key ||| select cast(map_keys(map_from_arrays(array(-0.0D), array(1)))[0] as string), size(map_from_arrays(array(0.0D, -0.0D), array(1, 2)))
b16_mfa_column_key ||| select cast(map_keys(map_from_arrays(array(f), array(1)))[0] as string), size(map_from_arrays(array(f, 0.0D), array(1, 2))) from diff_t where id = 2
b16_map_lookup ||| select map(-0.0D, 1)[0.0D], map(0.0D, 1)[-0.0D], map_from_arrays(array(-0.0D), array(7))[0.0D]
b16_map_float ||| select size(map(cast(0.0D as float), 1, cast(-0.0D as float), 2)), cast(map_keys(map(cast(-0.0D as float), 1))[0] as string)
b16_map_int_dup ||| select map(1, 'a', 1, 'b')
b16_mfa_int_dup ||| select map_from_arrays(array(1, 1), array('a', 'b'))
b16_map_column_dup ||| select map(g, 'a', 0, 'b') from diff_t where id = 1
#
# D. Added by the batch 16 audit (audit-b16.md 4): NULL keys, map_from_arrays NULL arrays and lengths, the key text and
# the stored key of -0.0, size() of a constructor (Spark's optimizer counts the elements and builds nothing), and more
# element types of the CAST to STRING (a DECIMAL is BigDecimal.toString, a BINARY its bytes, an INTERVAL has no
# StarRocks type).
b16_map_null_key ||| select map(cast(null as int), 1)
b16_map_null_key_column ||| select map(case when id = 1 then null else id end, 1) from diff_t where id = 1
b16_mfa_null_key ||| select map_from_arrays(array(1, cast(null as int)), array(1, 2))
b16_mfa_null_arrays ||| select map_from_arrays(cast(null as array<int>), array(1)), map_from_arrays(array(1), cast(null as array<int>))
b16_mfa_length ||| select map_from_arrays(array(1, 2), array('a'))
b16_mfa_nan_dup ||| select map_from_arrays(array(cast('NaN' as double), cast('NaN' as double)), array(1, 2))
b16_mfa_single_key ||| select cast(map_keys(map_from_arrays(array(-0.0D), array(1)))[0] as string), cast(map_keys(map_from_arrays(array(f), array(1)))[0] as string) from diff_t where id = 2
b16_map_mixed_key ||| select cast(map_keys(map(-0.0D, id))[0] as string) from diff_t where id = 1
b16_map_two_keys ||| select cast(map_keys(map(0.0D, 1, -0.0D, 2)) as string)
b16_size_constructor ||| select size(map(f, 1, f, 2)), size(map(g, 'a', 0, 'b')), cardinality(map(cast(null as int), 1)), size(array(f, f)) from diff_t where id = 2
b16_cs_decimal_text ||| select cast(array(cast(0 as decimal(10,8))) as string), cast(named_struct('a', cast(0.0000001 as decimal(20,10))) as string)
b16_cs_binary ||| select cast(array(cast('ab' as binary)) as string), cast(map('k', cast('ab' as binary)) as string)
b16_cs_more ||| select cast(array(timestamp'2026-01-02 03:04:05.123') as string), cast(array(cast(null as array<int>), array(1)) as string), cast(map(1, named_struct('a', cast(null as int))) as string)
b16_cs_interval ||| select cast(array(interval 1 day) as string)
#
# E. Added by the batch 16 follow-up (audit-b16.md 4.5): the lookup of a map(...) constructor. Spark's optimizer
# (SimplifyExtractValueOps) turns map(k1, v1, ...)[key] into CaseKeyWhen(key, k1, v1, ...) without building the map,
# so a repeated or NULL key of a column does not raise. Which value a repeated key gives, NULL and -0.0 lookups, NaN,
# element_at / try_element_at, a lookup through a subquery, and the constant-keys form that is folded first.
b16_mget_dup_col ||| select map(g, 'a', 0, 'b')[0], map(g, 'a', 0, 'b')[g], map(0, 'a', g, 'b')[0] from diff_t where id = 1
b16_mget_dup_miss ||| select map(g, 'a', 0, 'b')[1], map(g, 'a', 0, 'b')[cast(null as int)] from diff_t where id = 1
b16_mget_null_key_col ||| select map(case when id = 1 then null else id end, 'a', 1, 'b')[1], map(case when id = 1 then null else id end, 'a')[cast(null as int)] from diff_t where id = 1
b16_mget_neg_zero_col ||| select map(f, 'a', 0.0D, 'b')[0.0D], map(f, 'a')[0.0D], map(0.0D, 'a', f, 'b')[-0.0D] from diff_t where id = 2
b16_mget_nan_col ||| select map(f / 0.0D, 'a', cast('NaN' as double), 'b')[cast('NaN' as double)] from diff_t where id = 1
b16_mget_const_dup ||| select map(1, 'a', 1, 'b')[1]
b16_mget_const_null ||| select map(cast(null as int), 'a')[1]
b16_mget_element_at ||| select element_at(map(g, 'a', 0, 'b'), 0) from diff_t where id = 1
b16_mget_try_element_at ||| select try_element_at(map(g, 'a', 0, 'b'), 0) from diff_t where id = 1
b16_mget_element_at_null_key ||| select element_at(map(case when id = 1 then null else id end, 'a'), 1) from diff_t where id = 1
b16_mget_subquery ||| select m[0] from (select map(g, 'a', 0, 'b') m from diff_t where id = 1) t
b16_mget_nested ||| select map(g, map(g, 1, 0, 2), 0, map(0, 3))[0][0] from diff_t where id = 1
b16_mget_rows ||| select id, map(g, 'a', 0, 'b', 1, 'c')[g] from diff_t where id <= 3 order by id
b16_mget_type ||| select typeof(map(g, 1, 0, 2.5D)[0]), map(g, 1, 0, 2.5D)[0] from diff_t where id = 1
b16_mget_const_keys_col_value ||| select map(1, g, 1, id)[1], map(0, 'a', 0, s2)[0] from diff_t where id = 1
b16_mget_const_map_col_lookup ||| select map(1, 'a', 1, 'b')[g] from diff_t where id = 1
b16_mget_view_like ||| select coalesce(map(g, 'a', 0, 'b')[0], 'none'), map(g, 'a', 0, 'b')[0] is null from diff_t where id = 1
