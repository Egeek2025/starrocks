# Batch 18: computation semantics and result types (batch18-semantics-types.md, audit-b18.md). diff_edges rows:
# 1 zero, 2 negzero, 3 nan, 4 posinf, 5 neginf, 6 null, 7 max, 8 min, 9 empty, 10 tiny (gen_data.py EDGE_ROWS).
#
# A. M1: NaN in comparisons (Spark: NaN = NaN, NaN is greater than any other value).
b18_nan_cmp_col ||| select c_double = c_double, c_double <=> c_double, c_double != c_double, c_double < c_double, c_double <= c_double, c_double > c_double, c_double >= c_double from diff_edges where id = 3
b18_nan_cmp_const_rhs ||| select c_double > 1.0D, c_double >= 1.0D, c_double < 1.0D, c_double <= 1.0D, c_double = 1.0D, c_double != 1.0D, c_double <=> 1.0D from diff_edges where id = 3
b18_nan_cmp_const_lhs ||| select 1.0D < c_double, 1.0D <= c_double, 1.0D > c_double, 1.0D >= c_double, 1.0D = c_double from diff_edges where id = 3
b18_nan_cmp_nan_const ||| select c_double = cast('NaN' as double), c_double < cast('NaN' as double), c_double <= cast('NaN' as double), c_double > cast('NaN' as double), cast('NaN' as double) > c_double, id from diff_edges where id in (1, 3, 6) order by id
b18_nan_cmp_two_consts ||| select cast('NaN' as double) = cast('NaN' as double), cast('NaN' as double) > 1.0D, 1.0D < cast('NaN' as double), cast('NaN' as double) <=> cast('NaN' as double), cast('NaN' as double) != cast('NaN' as double), cast('NaN' as double) >= cast('NaN' as double)
b18_nan_cmp_rows ||| select id, c_double < c_float, c_double = c_float, c_double > c_float, c_double <=> c_float from diff_edges order by id
b18_nan_cmp_float ||| select c_float = c_float, c_float > 1.0F, c_float < c_float, c_float <=> c_float, c_float != c_float from diff_edges where id = 3
b18_nan_cmp_null ||| select cast(null as double) = c_double, c_double <=> cast(null as double), cast(null as double) <= c_double, c_double < cast(null as double) from diff_edges where id = 3
b18_nan_cmp_string ||| select c_string = 'NaN', c_double = c_string, c_double > c_string from diff_edges where id = 3
b18_nan_in ||| select c_double in (cast('NaN' as double), 1.0D), c_double not in (cast('NaN' as double)) from diff_edges where id = 3
b18_nan_in_consts ||| select c_double in (1.0D, 2.0D), c_double in (c_double, 1.0D), c_double in (c_float) from diff_edges where id = 3
b18_in_cast_item ||| select c_double in (cast('1.5' as double), 0.0D), id from diff_edges where id <= 2 order by id
b18_nan_between ||| select c_double between 0.0D and cast('NaN' as double), c_double between 0.0D and 1.0D from diff_edges where id = 3
b18_nan_where_eq ||| select id from diff_edges where c_double = c_double order by id
b18_nan_where_gt ||| select id from diff_edges where c_double > 0.0D order by id
b18_nan_where_self_gt ||| select id from diff_edges where c_double >= c_float order by id
b18_nan_case ||| select id, case when c_double = cast('NaN' as double) then 'nan' else 'other' end from diff_edges where id <= 3 order by id
b18_nan_nullif ||| select nullif(c_double, cast('NaN' as double)) is null from diff_edges where id = 3
b18_nan_order_asc ||| select id, c_double from diff_edges order by c_double, id
b18_nan_order_desc ||| select id, c_double from diff_edges order by c_double desc, id
b18_nan_group ||| select cast(c_double as string) k, count(*) from (select c_double from diff_edges union all select c_double from diff_edges) t group by c_double order by k
b18_nan_distinct ||| select count(distinct c_double), count(distinct cast(c_double as string)) from (select c_double from diff_edges union all select c_double from diff_edges) t
b18_nan_join ||| select a.id, b.id from diff_edges a join diff_edges b on a.c_double = b.c_double order by a.id, b.id
b18_nan_minmax ||| select max(c_double), min(c_double), max(c_float), min(c_float) from diff_edges
b18_nan_minmax_small ||| select max(c_double), min(c_double) from diff_edges where id in (1, 3)
b18_nan_sort_array ||| select sort_array(array(1.0D, cast('NaN' as double), -1.0D)), array_max(array(1.0D, cast('NaN' as double))), array_min(array(cast('NaN' as double), 1.0D))
#
# B. M2, S4: greatest/least (Spark: NaN is the greatest, a tie keeps the first argument).
b18_gl_nan ||| select greatest(c_double, 0.0D), greatest(0.0D, c_double), least(c_double, 0.0D), least(0.0D, c_double) from diff_edges where id = 3
b18_gl_nan_three ||| select greatest(1.0D, cast('NaN' as double), 2.0D), least(1.0D, cast('NaN' as double), 2.0D), greatest(cast(null as double), cast('NaN' as double)), least(cast(null as double), cast('NaN' as double))
b18_gl_zero ||| select cast(least(-0.0D, 0.0D) as string), cast(least(0.0D, -0.0D) as string), cast(greatest(-0.0D, 0.0D) as string), cast(greatest(0.0D, -0.0D) as string)
b18_gl_zero_col ||| select cast(least(c_double, 0.0D) as string), cast(least(0.0D, c_double) as string), cast(greatest(c_double, 0.0D) as string), cast(greatest(0.0D, c_double) as string) from diff_edges where id = 2
b18_gl_float ||| select greatest(c_float, 0.0F), least(c_float, 0.0F), cast(least(-0.0F, 0.0F) as string), typeof(greatest(c_float, 0.0F)) from diff_edges where id = 3
b18_gl_rows ||| select id, greatest(c_double, 1.0D), least(c_double, 1.0D) from diff_edges order by id
b18_gl_mixed ||| select greatest(c_float, c_double), least(c_int, c_double), typeof(greatest(c_float, c_double)) from diff_edges where id = 3
#
# C. M4: types Spark rejects.
b18_rej_bool_add ||| select c_bool + 1 from diff_edges where id = 1
b18_rej_bool_add_rev ||| select 1 + c_bool from diff_edges where id = 1
b18_rej_bool_bool ||| select c_bool + c_bool from diff_edges where id = 1
b18_rej_bool_sub_bool ||| select true - false
b18_rej_bool_mul ||| select c_bool * 2 from diff_edges where id = 1
b18_rej_bool_div ||| select c_bool / 2 from diff_edges where id = 1
b18_rej_bool_div_bool ||| select true / true
b18_rej_bool_mod ||| select c_bool % 2 from diff_edges where id = 1
b18_rej_bool_mod_bool ||| select true % true
b18_rej_bool_intdiv ||| select c_bool div 2 from diff_edges where id = 1
b18_rej_bool_dec ||| select c_bool + 1.5 from diff_edges where id = 1
b18_rej_bool_dbl ||| select c_bool * 1.5D from diff_edges where id = 1
b18_rej_bool_str ||| select c_bool + '1' from diff_edges where id = 1
b18_rej_bool_null ||| select c_bool + null from diff_edges where id = 1
b18_rej_bool_neg ||| select -c_bool from diff_edges where id = 1
b18_rej_bool_neg_const ||| select -true
b18_rej_bool_pos ||| select +c_bool from diff_edges where id = 1
b18_rej_bool_positive ||| select positive(c_bool) from diff_edges where id = 1
b18_rej_bool_negative ||| select negative(c_bool) from diff_edges where id = 1
b18_rej_abs_bool ||| select abs(c_bool) from diff_edges where id = 1
b18_rej_abs_date ||| select abs(c_date) from diff_edges where id = 1
b18_rej_abs_date_const ||| select abs(date'2026-01-01')
b18_rej_abs_ts ||| select abs(c_ts) from diff_edges where id = 1
b18_rej_abs_str ||| select abs(c_string), abs('-1.5') from diff_edges where id = 1
b18_rej_abs_null ||| select abs(null), typeof(abs(null))
b18_rej_try_bool ||| select try_add(c_bool, 1) from diff_edges where id = 1
#
# D. M5: CAST of a DATE or a TIMESTAMP to a number.
b18_cast_date_num ||| select cast(c_date as double), cast(c_date as float), cast(c_date as decimal(10, 2)), cast(c_date as int), cast(c_date as bigint), cast(c_date as tinyint) from diff_edges where id = 1
b18_cast_date_bool ||| select cast(c_date as boolean), cast(date'2026-01-01' as boolean) from diff_edges where id = 1
b18_cast_date_const ||| select cast(date'2026-01-01' as double), cast(date'2026-01-01' as decimal(20, 2)), cast(date'2026-01-01' as float)
b18_cast_ts_dbl ||| select id, cast(c_ts as double), cast(c_ts as float), cast(c_ts as bigint) from diff_edges order by id
b18_cast_ts_frac ||| select cast(timestamp'1970-01-01 08:00:00.5' as double), cast(timestamp'1969-12-31 23:59:59.999999' as double), cast(timestamp'2026-01-02 03:04:05.123456' as double), cast(timestamp'2026-01-02 03:04:05.123456' as float)
b18_cast_ts_dec ||| select cast(timestamp'2026-01-02 03:04:05.123456' as decimal(20, 6)), cast(timestamp'2026-01-02 03:04:05.125' as decimal(20, 2)), cast(timestamp'2026-01-02 03:04:05' as decimal(5, 2)), cast(timestamp'1970-01-01 08:00:00' as decimal(10, 0))
b18_cast_ts_dec_col ||| select id, cast(c_ts as decimal(20, 3)), cast(c_ts as decimal(38, 6)) from diff_edges order by id
b18_cast_ts_bool ||| select cast(timestamp'1970-01-01 08:00:00' as boolean), cast(timestamp'1970-01-01 08:00:00.000001' as boolean), cast(c_ts as boolean) from diff_edges where id = 1
b18_cast_ts_dst ||| select cast(timestamp'1986-05-04 02:30:00' as double), cast(timestamp'1940-06-01 00:30:00.25' as double)
b18_cast_ts_typeof ||| select typeof(cast(c_ts as double)), typeof(cast(c_date as double)) from diff_edges where id = 1
b18_try_cast_mixed ||| select try_cast(c_ts as double), try_cast(c_date as double) from diff_edges where id = 1
#
# E. S5: the unary minus of a string keeps the sign of a zero.
b18_neg_str_col ||| select cast(-c_string as string), typeof(-c_string) from diff_edges where id = 1
b18_neg_str_rows ||| select id, cast(-c_string as string) from diff_edges where id <= 5 order by id
b18_neg_str_const ||| select cast(-('0') as string), cast(-('-0.0') as string), cast(-('1.5') as string)
#
# F. M3/S1: the arithmetic of a FLOAT keeps FLOAT.
b18_fl_types ||| select typeof(-c_float), typeof(c_float + 1), typeof(c_float - 1), typeof(c_float * 2), typeof(c_float / 2), typeof(c_float % 2), typeof(c_float + c_float), typeof(c_float + 1L), typeof(c_float + 1.5), typeof(c_float + c_double), typeof(c_float + '1'), typeof(abs(c_float)) from diff_edges where id = 1
b18_fl_types_more ||| select typeof(c_float + c_tinyint), typeof(c_float * c_bigint), typeof(c_float - c_dec10), typeof(pmod(c_float, 2)) from diff_edges where id = 1
b18_fl_max ||| select c_float + 1, c_float * 2, c_float - 1, -c_float, c_float / 0.5F, c_float * 1.5F from diff_edges where id = 7
b18_fl_values ||| select id, c_float + 1, c_float * 3, c_float / 3, c_float % 0.7F from diff_edges order by id
b18_fl_const ||| select cast(1.1 as float) + cast(2.2 as float), typeof(cast(1.1 as float) + cast(2.2 as float)), cast(3.4e38 as float) * cast(2 as float), cast(0.1 as float) * 3
b18_fl_neg_zero ||| select cast(-c_float as string), cast(c_float * -1 as string) from diff_edges where id = 1
b18_fl_try ||| select try_add(c_float, 1), typeof(try_add(c_float, 1)), try_multiply(c_float, 2), typeof(try_divide(c_float, 2)) from diff_edges where id = 7
#
# G. S2: CAST('0' AS BIGINT) in arithmetic.
b18_bi_zero ||| select typeof(cast('0' as bigint) + 1), typeof(cast('5' as bigint) + 1), typeof(cast('0' as bigint) * 2), typeof(-cast('0' as bigint)), typeof(cast(0 as bigint) + 1), typeof(cast('0' as smallint) + cast('0' as smallint)), typeof(cast('0' as tinyint) + 1)
b18_bi_zero_val ||| select cast('0' as bigint) + 2147483647, cast('0' as bigint) + 9223372036854775807, cast('0' as int) + 2147483647
#
# H. S7: date part functions are INT.
b18_parts_types ||| select typeof(year(c_ts)), typeof(month(c_ts)), typeof(day(c_ts)), typeof(dayofmonth(c_ts)), typeof(hour(c_ts)), typeof(minute(c_ts)), typeof(second(c_ts)), typeof(dayofweek(c_ts)), typeof(dayofyear(c_ts)), typeof(weekofyear(c_ts)), typeof(quarter(c_ts)), typeof(weekday(c_ts)) from diff_edges where id = 1
b18_parts_date_types ||| select typeof(year(c_date)), typeof(month(c_date)), typeof(day(c_date)), typeof(quarter(c_date)), typeof(dayofweek(c_date)), typeof(hour(c_date)) from diff_edges where id = 1
b18_extract_types ||| select typeof(extract(year from c_ts)), typeof(extract(month from c_ts)), typeof(extract(day from c_ts)), typeof(extract(hour from c_ts)), typeof(extract(minute from c_ts)), typeof(extract(second from c_ts)), typeof(extract(week from c_ts)), typeof(extract(quarter from c_ts)) from diff_edges where id = 1
b18_extract_dow ||| select typeof(extract(dow from c_ts)), typeof(extract(doy from c_ts)), extract(dow from c_ts) from diff_edges where id = 1
b18_extract_values ||| select id, extract(year from c_ts), extract(second from c_ts), extract(hour from c_date) from diff_edges where id in (1, 7, 8) order by id
b18_date_part_types ||| select typeof(date_part('year', c_ts)), typeof(date_part('second', c_ts)), typeof(date_part('month', c_date)) from diff_edges where id = 1
b18_datepart_types ||| select typeof(datepart('month', c_ts)) from diff_edges where id = 1
b18_parts_overflow ||| select year(c_date) * 1000000, month(c_date) * 2147483647, hour(c_ts) * 2147483647, year(c_date) + 2147483647 from diff_edges where id = 7
b18_parts_values ||| select id, year(c_date), month(c_ts), second(c_ts), extract(year from c_date), dayofweek(c_date) from diff_edges order by id
#
# I. S8: window ranking functions are INT.
b18_win_types ||| select typeof(row_number() over (order by id)), typeof(rank() over (order by id)), typeof(dense_rank() over (order by id)), typeof(ntile(2) over (order by id)), typeof(percent_rank() over (order by id)), typeof(cume_dist() over (order by id)), typeof(count(*) over (order by id)), typeof(lag(id) over (order by id)) from diff_edges where id = 1
b18_win_overflow ||| select row_number() over (order by id) * 2147483647, rank() over (order by id) + 2147483647 from diff_edges where id <= 2 order by id
b18_win_values ||| select id, row_number() over (order by id), rank() over (order by c_bool), dense_rank() over (order by c_bool), ntile(3) over (order by id) from diff_edges order by id
#
# J. S9: grouping() is TINYINT, grouping_id() BIGINT.
b18_grouping_types ||| select typeof(grouping(c_bool)), typeof(grouping_id()), typeof(grouping_id(c_bool, c_int)) from diff_edges group by cube(c_bool, c_int) limit 1
b18_grouping_values ||| select c_bool, grouping(c_bool) g, grouping_id() gid, grouping(c_bool) + 127 s from diff_edges group by rollup(c_bool) order by g, c_bool
#
# K. S10: size() is INT.
b18_size_types ||| select typeof(size(null)), typeof(size(array(1))), typeof(cardinality(null)), typeof(size(map(1, 2))), typeof(size(array_distinct(array(1)))), typeof(array_size(array(1)))
b18_size_values ||| select size(null), size(null) + 2147483647, cardinality(cast(null as array<int>))
#
# L. Follow-up probes (audit-b18.md 3).
b18_gl_zero_col2 ||| select cast(greatest(0.0D, c_double) as string), cast(greatest(0.0D, c_double, 0.0D) as string), cast(least(0.0D, c_double) as string), cast(greatest(c_double + 0.0D, 0.0D) as string) from diff_edges where id = 2
b18_gl_zero_col3 ||| select id, cast(greatest(c_double, -c_double) as string), cast(least(c_double, -c_double) as string), cast(greatest(-c_double, c_double) as string) from diff_edges where id in (1, 2) order by id
b18_nan_array_max ||| select array_max(array(c_double, 1.0D)), array_min(array(c_double, 1.0D)), array_max(array(1.0D, c_double)), array_min(array(1.0D, c_double)) from diff_edges where id = 3
b18_nan_where_ne ||| select id from diff_edges where c_double != c_double order by id
b18_nan_case_simple ||| select case c_double when cast('NaN' as double) then 'nan' else 'other' end from diff_edges where id = 3
b18_nan_join_and ||| select a.id, b.id from diff_edges a join diff_edges b on a.c_double = b.c_double and a.id = b.id order by a.id
b18_nan_exists ||| select id from diff_edges t where exists (select 1 from diff_edges s where s.c_double = t.c_double and s.id = t.id) order by id
b18_nan_float_int ||| select c_float > 1, c_float = c_int, c_double >= c_bigint from diff_edges where id = 3
b18_try_cast_ts ||| select try_cast(c_ts as double), try_cast(c_ts as decimal(20, 2)) from diff_edges where id = 1
b18_try_cast_date ||| select try_cast(c_date as double) from diff_edges where id = 1
b18_try_cast_date_int ||| select try_cast(c_date as int) from diff_edges where id = 1
b18_cast_dbl_float ||| select cast(c_double as float), cast(c_double * 0.5D as float) from diff_edges where id = 7
b18_extract_second_frac ||| select extract(second from timestamp'2026-01-02 03:04:05.123456'), date_part('second', timestamp'1969-12-31 23:59:59.5'), second(timestamp'2026-01-02 03:04:05.5'), extract(second from date'2026-01-02')
b18_fl_mod_types ||| select typeof(c_float % 2), typeof(c_float % c_float), typeof(c_float % 2.5D), c_float % 2 from diff_edges where id = 1
