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
